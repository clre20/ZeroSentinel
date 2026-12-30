package clre20.zeroSentinel.check;

import clre20.zeroSentinel.ZeroSentinel;
import clre20.zeroSentinel.sim.BlockSource;
import clre20.zeroSentinel.sim.PlayerSim;
import clre20.zeroSentinel.world.BlockShapes;
import clre20.zeroSentinel.world.ClientWorld;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;

/**
 * 移動模擬（第 2 階段 2b，只記錄偏差）：每個 tick 結束時用 {@link PlayerSim} 預測位置，與客戶端回報的位置比對。
 * 全部在該玩家的網路執行緒。
 */
final class MovementCheck {

    /** 1.21.5（協議 770，經 ViaBackwards）起才模擬；1.21.x 用 PlayerSim.v121 */
    static final int PROTOCOL_1_21_11 = 774;
    /** 1.21.5（協議 770）～1.21.10 也用 1.21.11 的物理（差異見 PlayerSim.protocol121） */
    static final int PROTOCOL_1_21_5 = 770;
    private static final int MIN_PROTOCOL = PROTOCOL_1_21_5;
    /** 偏差小於這個值算吻合（位置直接對齊客戶端） */
    private static final double MATCH = 1.0E-5;
    private static final int RESYNC_MAX = 60;

    private final ZeroSentinel plugin;

    MovementCheck(ZeroSentinel plugin) {
        this.plugin = plugin;
    }

    private static boolean eligible(PlayerData d) {
        return !d.bedrock() && d.protocol() >= MIN_PROTOCOL;
    }

    // ---------------- 客戶端 → 伺服器 ----------------

    void onClient(PacketReceiveEvent event, PacketType.Play.Client type, PlayerData d) {
        MovementState m = d.movement();
        switch (type) {
            case PLAYER_INPUT -> {
                var w = new com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientPlayerInput(event);
                PlayerSim.Input in = m.input;
                in.forward = w.isForward();
                in.backward = w.isBackward();
                in.left = w.isLeft();
                in.right = w.isRight();
                in.jump = w.isJump();
                in.shift = w.isShift();
                in.sprint = w.isSprint();
            }
            case ENTITY_ACTION -> {
                var ea = new com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientEntityAction(event);
                var a = ea.getAction();
                switch (a) {
                    case START_JUMPING_WITH_HORSE -> {
                        // 放開跳躍鍵：PlayerRideableJumping.getPlayerJumpPendingScale，下一個 tick 起跳
                        int amount = Math.max(0, ea.getJumpBoost());
                        m.horseJumpNext = amount >= 90 ? 1.0F : 0.4F + 0.4F * amount / 90.0F;
                    }
                    case START_SPRINTING -> m.sprinting = true;
                    case STOP_SPRINTING -> m.sprinting = false;
                    case START_FLYING_WITH_ELYTRA -> m.sim.fallFlying = true; // 客戶端送出前已自己開始滑翔
                    default -> {
                    }
                }
            }
            case PLAYER_POSITION, PLAYER_POSITION_AND_ROTATION, PLAYER_ROTATION, PLAYER_FLYING -> {
                var w = new com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientPlayerFlying(event);
                if (w.hasPositionChanged() && !PacketRule.invalidPosition(w.getLocation().getX(), w.getLocation().getY(), w.getLocation().getZ())) {
                    var loc = w.getLocation();
                    m.hasPos = true;
                    m.rx = loc.getX();
                    m.ry = loc.getY();
                    m.rz = loc.getZ();
                }
                if (w.hasRotationChanged() && !PacketRule.invalidRotation(w.getLocation().getYaw(), w.getLocation().getPitch())) {
                    m.input.yaw = w.getLocation().getYaw();
                    m.input.pitch = w.getLocation().getPitch();
                }
                m.clientOnGround = w.isOnGround();
            }
            case VEHICLE_MOVE -> {
                var w = new com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientVehicleMove(event);
                var p = w.getPosition();
                if (PacketRule.invalidPosition(p.getX(), p.getY(), p.getZ()) || !Float.isFinite(w.getYaw())) {
                    // 異常的坐騎位置：這個 tick 不比對（伺服器本身也會拒絕）
                    m.vehHas = false;
                    m.horseSynced = false;
                    m.boatSynced = false;
                    break;
                }
                m.vehHas = true;
                // 伺服器不會把玩家控制的坐騎位置送回給玩家：用回報的位置更新實體追蹤（下車後判斷旁邊有沒有實體）
                if (d.entities().riding()) {
                    d.entities().moveAbsolute(d.entities().ridingId(), p.getX(), p.getY(), p.getZ(), System.nanoTime());
                }
                m.vehX = p.getX();
                m.vehY = p.getY();
                m.vehZ = p.getZ();
                m.vehYaw = w.getYaw();
            }
            case TELEPORT_CONFIRM -> {
                int id = new com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientTeleportConfirm(event).getTeleportId();
                if (id == m.lastTeleportId) {
                    m.teleportsPending = 0;
                    // 只套用一次（重複的確認不再把模擬拉回傳送點）
                    m.lastTeleportId = Integer.MIN_VALUE;
                    if (MovementEngine.applyTeleport(m)) {
                        // 傳送的位置與速度已套用到模擬，下一個 tick 照常比對
                        break;
                    }
                }
                m.teleportConfirmed = true;
            }
            case USE_ITEM -> {
                if (m.itemUseTicks <= 0) {
                    m.useStartTick = m.tickCount;
                    var hand = new com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientUseItem(event).getHand();
                    m.usingRiptide = hand == com.github.retrooper.packetevents.protocol.player.InteractionHand.OFF_HAND
                            ? m.riptideOffhand : m.riptideHotbar[m.heldSlot];
                }
                m.itemUseTicks = 200;
            }
            case HELD_ITEM_CHANGE -> {
                int slot = new com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientHeldItemChange(event).getSlot();
                if (slot >= 0 && slot < 9) {
                    m.heldSlot = slot;
                }
                m.itemUseTicks = Math.min(m.itemUseTicks, 2);
            }
            case PLAYER_DIGGING -> {
                var a = new com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientPlayerDigging(event).getAction();
                if (a == com.github.retrooper.packetevents.protocol.player.DiggingAction.RELEASE_USE_ITEM) {
                    // 激流三叉戟：手上是激流三叉戟、蓄力至少 10 tick、在水中或下雨時放開 → 客戶端自己往視角方向衝刺並旋轉 20 tick（先不判定）
                    if (m.usingRiptide && m.itemUseTicks > 0 && m.tickCount - m.useStartTick >= 10 && (m.sim.inWater || raining(d))) {
                        m.riptideTicks = 25;
                    }
                    m.itemUseTicks = Math.min(m.itemUseTicks, 2);
                }
            }
            case PLAYER_ABILITIES -> m.clientFlying =
                    new com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientPlayerAbilities(event).isFlying();
            default -> {
            }
        }
    }

    /** 一個 tick 結束 */
    void onTickEnd(PlayerData d, long now) {
        MovementState m = d.movement();
        try {
            tick(d, m, now);
        } finally {
            MovementEngine.endTick(m);
        }
    }

    private void tick(PlayerData d, MovementState m, long now) {
        if (!eligible(d)) {
            skip(m, "bedrock-legacy");
            return;
        }
        ClientWorld world = d.worldOrNull();
        if (world == null || !BlockShapes.loaded()) {
            skip(m, "unloaded");
            return;
        }
        if (m.dimensionDirty) {
            // 維度變了：地獄的岩漿流得比較快（只在重生 / 換世界後讀一次）
            org.bukkit.entity.Player p = org.bukkit.Bukkit.getPlayer(d.uuid());
            if (p != null) {
                m.sim.fastLava = p.getWorld().getEnvironment() == org.bukkit.World.Environment.NETHER;
                m.dimensionDirty = false;
            }
        }
        if (m.exemptTicks > 0) {
            m.exemptTicks--;
            skip(m, MovementState.REASONS[m.exemptReason]);
            return;
        }
        if (now < d.exemptUntilNanos()) {
            m.teleportConfirmed = false;
            skip(m, "teleport");
            return;
        }
        var tracker = d.entities();
        // 騎乘中：坐騎的位置跟玩家的傳送確認無關（不回應傳送也不能因此跳過坐騎的比對）
        if (!tracker.riding() && (m.teleportsPending > 0 || m.teleportConfirmed)) {
            m.teleportConfirmed = false;
            skip(m, "teleport");
            return;
        }
        if (d.transaction().mayCreative() || m.clientFlying) {
            skip(m, m.clientFlying ? "flying" : "creative");
            return;
        }
        if (tracker.riding()) {
            m.teleportConfirmed = false;
            // 玩家本身的模擬在騎乘期間沒有更新：下車後要重新同步
            m.synced = false;
            skip(m, "riding");
            if (tracker.isBoat(tracker.ridingId()) && m.vehHas) {
                boat(d, m, world, tracker, now);
                m.horseSynced = false;
            } else if (tracker.isHorse(tracker.ridingId()) && m.vehHas) {
                horse(d, m, world, tracker, now);
                m.boatSynced = false;
            } else {
                m.boatSynced = false;
                m.horseSynced = false;
            }
            return;
        }
        m.boatSynced = false;
        m.horseSynced = false;
        m.horseJumpNext = 0.0F;
        if (!m.synced) {
            MovementEngine.skip(m, "not-synced");
            return;
        }
        PlayerSim s = m.sim;
        int near = tracker.pushers(s.x, s.y, s.z, 0.3 * s.scale, 1.8 * s.scale, pushSince(d), PUSH_SLACK,
                Integer.MIN_VALUE, m.pushSigns, 8);
        m.pushDebugOn = plugin.getConfigManager().isMovementDebug();
        double off = MovementEngine.simulate(m, world::get, near, tracker.lastPushLimit);
        if (m.pushDebug != null) {
            if (plugin.getConfigManager().isMovementDebug()) {
                plugin.getLogger().info("[移動除錯] " + d.name() + " " + m.pushDebug);
            }
            m.pushDebug = null;
        }
        judge(d, m, now);
        if (off >= 1.0E-3 && plugin.getConfigManager().isMovementDebug() && d.movementDebugAllowed(System.nanoTime())) {
            plugin.getLogger().info("[移動除錯] " + d.name() + " " + m.lastBig + " " + tracker.nearestInfo(s.x, s.y, s.z, Integer.MIN_VALUE));
            if (off >= 0.05) {
                // 除錯：偏差大時自動錄製（含之前 10 秒與世界快照），供離線重跑
                java.util.UUID uuid = d.uuid();
                clre20.zeroSentinel.util.Sync.run(plugin, () -> plugin.getRecordingManager().startManual(uuid, 5));
            }
        }
    }

    /**
     * 判定（2f，experimental：只通知）：偏差 ≥ min-offset 的 tick 累積到緩衝（每 tick 乘上 decay），
     * 超過 buffer-limit 就建立事件並通知管理員（alert-interval-seconds 內最多一次）。
     */
    private void judge(PlayerData d, MovementState m, long now) {
        var c = plugin.getConfigManager();
        if (!c.isMovementCheckEnabled()) {
            return;
        }
        m.buffer *= c.getMovementDecay();
        double off = m.judged;
        if (off != off || off < c.getMovementMinOffset()) {
            return;
        }
        m.buffer += Math.min(off, 3.0);
        m.bufferTicks++;
        if (off > m.bufferMax) {
            m.bufferMax = off;
        }
        if (c.isMovementSetbackEnabled() && m.buffer >= c.getMovementSetbackBuffer()) {
            setback(d, m, now);
        }
        if (m.buffer < c.getMovementBufferLimit()) {
            return;
        }
        int count = d.movementAlerts.hit(now, m.bufferMax, c.getMovementAlertIntervalSeconds() * 1_000_000_000L);
        m.buffer = 0;
        if (count > 0) {
            int ticks = m.bufferTicks;
            double max = d.movementAlerts.takeMax();
            m.bufferTicks = 0;
            m.bufferMax = 0;
            java.util.UUID uuid = d.uuid();
            String name = d.name();
            clre20.zeroSentinel.util.Sync.run(plugin, () -> plugin.getPunishmentManager().combatAlert("Movement", "alerts.movement", uuid, name,
                    "count", String.valueOf(ticks), "offset", String.format("%.3f", max)));
        }
    }

    /**
     * 2f 回拉（預設關閉）：緩衝超過 setback.buffer 時，把玩家傳送回最後一個完全吻合的位置。
     * 傳送會讓模擬等客戶端確認後重新同步，不會因為回拉本身造成連鎖誤判；冷卻時間內不重複回拉。
     * 吻合位置太舊（max-age-seconds）或離目前位置太遠（max-distance）時只通知、不回拉。
     */
    private void setback(PlayerData d, MovementState m, long now) {
        var c = plugin.getConfigManager();
        long nanos = System.nanoTime();
        if (!m.goodValid || nanos - m.setbackNanos < c.getMovementSetbackCooldownMs() * 1_000_000L
                || nanos - m.goodNanos > c.getMovementSetbackMaxAgeSeconds() * 1_000_000_000L) {
            return;
        }
        double gx = m.goodX, gy = m.goodY, gz = m.goodZ;
        double dx = gx - m.rx, dy = gy - m.ry, dz = gz - m.rz;
        double maxDist = c.getMovementSetbackMaxDistance();
        if (dx * dx + dy * dy + dz * dz > maxDist * maxDist) {
            return;
        }
        m.setbackNanos = nanos;
        m.setbacks++;
        java.util.UUID uuid = d.uuid();
        boolean debug = c.isMovementDebug();
        String name = d.name();
        clre20.zeroSentinel.util.Sync.run(plugin, () -> {
            org.bukkit.entity.Player p = plugin.getServer().getPlayer(uuid);
            if (p == null || !p.isOnline() || p.isDead() || p.isInsideVehicle()) {
                return;
            }
            org.bukkit.Location cur = p.getLocation();
            org.bukkit.Location to = new org.bukkit.Location(cur.getWorld(), gx, gy, gz, cur.getYaw(), cur.getPitch());
            if (cur.distanceSquared(to) > maxDist * maxDist) {
                return;
            }
            p.teleport(to, org.bukkit.event.player.PlayerTeleportEvent.TeleportCause.PLUGIN);
            if (debug) {
                plugin.getLogger().info(String.format("[移動除錯] %s 回拉到 (%.3f, %.3f, %.3f)", name, gx, gy, gz));
            }
        });
    }

    /**
     * 玩家控制的船（2e）：每個 tick 用上一個 tick 的按鍵模擬船，與 VEHICLE_MOVE 回報的位置比對。
     * 第一次 / 伺服器移動船 / 不能判定之後重新同步（位置用回報、速度用位移估計），前 3 個 tick 不判定。
     */
    private void boat(PlayerData d, MovementState m, ClientWorld world, clre20.zeroSentinel.check.reach.EntityTracker tracker, long now) {
        clre20.zeroSentinel.sim.BoatSim b = m.boatSim;
        boolean left = m.boatLeft, right = m.boatRight, up = m.boatUp, down = m.boatDown;
        m.boatLeft = m.input.left;
        m.boatRight = m.input.right;
        m.boatUp = m.input.forward;
        m.boatDown = m.input.backward;
        m.judged = Double.NaN;
        if (!m.boatSynced || tracker.anyNear(b.x, b.y, b.z, 2.5, tracker.ridingId())) {
            boatResync(m, m.boatSynced ? "entity-near" : m.serverVehicleMoves > 0 ? "server-move" : null);
            m.serverVehicleMoves = 0;
            m.boatPrevX = m.vehX;
            m.boatPrevY = m.vehY;
            m.boatPrevZ = m.vehZ;
            return;
        }
        m.boatCandidate.copyFrom(b);
        if (!m.boatCandidate.tick(world::get, left, right, up, down)) {
            boatResync(m, m.boatCandidate.exemptReason);
            m.boatPrevX = m.vehX;
            m.boatPrevY = m.vehY;
            m.boatPrevZ = m.vehZ;
            return;
        }
        double dx = m.boatCandidate.x - m.vehX, dy = m.boatCandidate.y - m.vehY, dz = m.boatCandidate.z - m.vehZ;
        double off = Math.sqrt(dx * dx + dy * dy + dz * dz);
        b.copyFrom(m.boatCandidate);
        b.x = m.vehX;
        b.y = m.vehY;
        b.z = m.vehZ;
        b.yaw = m.vehYaw;
        if (m.boatWarmup > 0) {
            m.boatWarmup--;
        } else {
            m.record(off);
            m.judged = off;
            if (off >= 1.0E-3) {
                m.lastBig = String.format("船 %.6f 預測(%.4f,%.4f,%.4f) 回報(%.4f,%.4f,%.4f) 速度(%.4f,%.4f,%.4f) 狀態 %d 按鍵 %s%s%s%s",
                        off, m.boatCandidate.x, m.boatCandidate.y, m.boatCandidate.z, m.vehX, m.vehY, m.vehZ,
                        m.boatCandidate.vx, m.boatCandidate.vy, m.boatCandidate.vz, m.boatCandidate.status,
                        up ? "W" : "", left ? "A" : "", down ? "S" : "", right ? "D" : "");
                if (plugin.getConfigManager().isMovementDebug() && d.movementDebugAllowed(System.nanoTime())) {
                    plugin.getLogger().info("[移動除錯] " + d.name() + " " + m.lastBig);
                }
            }
        }
        if (off > 0.01) {
            boatResync(m, null);
            m.boatWarmup = 1;
        }
        m.boatPrevX = m.vehX;
        m.boatPrevY = m.vehY;
        m.boatPrevZ = m.vehZ;
        judge(d, m, now);
    }

    /**
     * 玩家控制的馬類（2e）：照 AbstractHorse 模擬，按鍵用上一個 tick 的（坐騎在乘客之前 tick），
     * 跳躍蓄力（放開跳躍鍵時送出）在下一個 tick 起跳。候選：一般、後腳站立（不能移動）、使用物品（×0.2）。
     */
    private void horse(PlayerData d, MovementState m, ClientWorld world, clre20.zeroSentinel.check.reach.EntityTracker tracker, long now) {
        PlayerSim h = m.horseSim;
        PlayerSim.Input in = m.horseIn;
        boolean prevUsing = m.horsePrevUsing;
        m.horsePrevUsing = m.itemUseTicks > 0;
        m.judged = Double.NaN;
        int id = tracker.ridingId();
        double[] info = m.horseInfo;
        boolean ok = tracker.horseInfo(id, info);
        int type = tracker.mountType(id);
        // 馬類 / 豬 / 駱駝的朝向 = 坐騎 tick 時玩家的朝向 = 回報的坐騎朝向；快樂惡魂往玩家視角慢慢轉，要用玩家的朝向
        in.yaw = type == 3 ? m.input.yaw : m.vehYaw;
        in.pitch = m.input.pitch;
        if (ok) {
            h.mount = true;
            h.mountType = type;
            h.mountWidth = info[0];
            h.mountHeight = info[1];
            h.movementSpeed = info[2];
            h.jumpStrength = info[3];
            h.gravity = info[4];
            h.flyingSpeed = info[5];
            // LivingEntity.maxUpStep：玩家控制時至少 1 格（馬的屬性也是 1.0）
            h.stepHeight = (float) Math.max(1.0, info[6]);
        }
        String reason = null;
        String pre = "";
        boolean judge = false;
        double off = 0;
        if (!ok) {
            reason = "unloaded";
        } else if (!m.horseSynced) {
            reason = m.serverVehicleMoves > 0 ? "server-move" : "";
            m.serverVehicleMoves = 0;
        } else if (type == 4 && camelBusy(m, tracker.camelPoseState(id, System.nanoTime()), in.forward)) {
            reason = "camel-pose";
        } else {
            int near = tracker.pushers(h.x, h.y, h.z, h.mountWidth / 2.0, h.mountHeight, pushSince(d), PUSH_SLACK, id, m.pushSigns, 8);
            pre = h.standing + "/" + h.standCounter + "/" + h.allowStandSliding + " 蓄力 " + h.mountJumpPending + " 地面 " + h.onGround;
            double best = Double.POSITIVE_INFINITY;
            boolean boostPending = m.mountBoostSeq >= 0;
            boolean bestBoost = false;
            boolean bestStand = false;
            int bestV = 0;
            // 馬類：一般 / 後腳站立 / 使用物品；豬：一般 / 加速已開始（還沒回應 PING 時）
            boolean standPending = type == 1 && m.mountStandSeq >= 0;
            // 馬類 / 駱駝：0 一般、1 強制不能移動、2 使用物品、3 站立旗標已套用（還沒回應 PING 時）
            int variants = type == 2 || type == 5 ? (boostPending ? 2 : 1) : type == 3 ? (prevUsing ? 2 : 1) : standPending ? 4 : prevUsing ? 3 : 2;
            boolean horseLike = type == 1 || type == 4;
            boolean velPending = m.mountVelSeq >= 0;
            boolean bestVel = false;
            for (int vv = 0; vv < (velPending ? 2 : 1) * variants; vv++) {
                int v = vv % variants;
                boolean velApplied = vv >= variants;
                m.horseCandidate.copyFrom(h);
                if (velApplied) {
                    setVel(m.horseCandidate, m);
                }
                in.itemUseMultiplier = (horseLike && v == 2) || (type == 3 && v == 1) ? 0.2F : 1.0F;
                if ((type == 2 || type == 5) && v == 1) {
                    startBoost(m.horseCandidate, m.mountBoostTotal);
                }
                if (horseLike && v == 2 && !prevUsing) {
                    continue;
                }
                boolean standApplied = standPending && v == 3;
                if (standApplied) {
                    m.horseCandidate.standing = m.mountStandValue;
                }
                if (!m.horseCandidate.tickMount(world::get, in, horseLike && v == 1)) {
                    reason = m.horseCandidate.exemptReason;
                    break;
                }
                double dx = m.horseCandidate.x - m.vehX, dy = m.horseCandidate.y - m.vehY, dz = m.horseCandidate.z - m.vehZ;
                double o = Math.sqrt(dx * dx + dy * dy + dz * dz);
                if (o < best) {
                    best = o;
                    bestV = v;
                    bestVel = velApplied;
                    bestBoost = (type == 2 || type == 5) && v == 1;
                    bestStand = standApplied;
                    m.horseBest.copyFrom(m.horseCandidate);
                }
                if (o < 1.0E-6) {
                    break;
                }
            }
            if (reason == null && near > 0 && best > 1.0E-6) {
                // 實體推擠（同玩家）：水平差距在上限內時當成這個 tick 開始時多了一個水平速度再模擬一次
                double dx = m.vehX - m.horseBest.x, dy = m.vehY - m.horseBest.y, dz = m.vehZ - m.horseBest.z;
                if (MovementEngine.pushPossible(dx, dz, near, m.pushSigns)) {
                    m.horseCandidate.copyFrom(h);
                    if (bestVel) {
                        setVel(m.horseCandidate, m);
                    }
                    in.itemUseMultiplier = (horseLike && bestV == 2) || (type == 3 && bestV == 1) ? 0.2F : 1.0F;
                    if (bestBoost) {
                        startBoost(m.horseCandidate, m.mountBoostTotal);
                    }
                    if (bestStand) {
                        m.horseCandidate.standing = m.mountStandValue;
                    }
                    m.horseCandidate.vx += dx;
                    m.horseCandidate.vz += dz;
                    boolean explained = false;
                    if (m.horseCandidate.tickMount(world::get, in, horseLike && bestV == 1)) {
                        double ex = m.horseCandidate.x - m.vehX, ey = m.horseCandidate.y - m.vehY, ez = m.horseCandidate.z - m.vehZ;
                        double o = Math.sqrt(ex * ex + ey * ey + ez * ez);
                        if (o <= 1.0E-6) {
                            best = o;
                            m.horseBest.copyFrom(m.horseCandidate);
                            explained = true;
                        }
                    }
                    if (!explained && Math.abs(dy) <= 0.01) {
                        reason = "entity-near";
                    }
                }
            }
            in.itemUseMultiplier = 1.0F;
            if (reason == null) {
                off = best;
                judge = true;
                if (bestBoost) {
                    m.mountBoostSeq = -1;
                }
                if (bestStand) {
                    m.mountStandSeq = -1;
                }
                if (bestVel) {
                    m.mountVelSeq = -1;
                }
            }
        }
        if (judge) {
            float pendingAfter = m.horseBest.mountJumpPending;
            h.copyFrom(m.horseBest);
            h.x = m.vehX;
            h.y = m.vehY;
            h.z = m.vehZ;
            h.mountYaw = m.vehYaw;
            h.mountJumpPending = pendingAfter;
            if (m.horseWarmup > 0) {
                m.horseWarmup--;
            } else {
                m.record(off);
                m.judged = off;
                if (off >= 1.0E-3) {
                    m.lastBig = String.format((type == 2 ? "豬" : type == 3 ? "快樂惡魂" : type == 4 ? "駱駝" : type == 5 ? "熾足獸" : "馬") + " %.6f 預測(%.4f,%.4f,%.4f) 回報(%.4f,%.4f,%.4f) 速度(%.4f,%.4f,%.4f) 地面 %s 按鍵 %s%s%s%s",
                            off, m.horseBest.x, m.horseBest.y, m.horseBest.z, m.vehX, m.vehY, m.vehZ,
                            m.horseBest.vx, m.horseBest.vy, m.horseBest.vz, m.horseBest.onGround,
                            in.forward ? "W" : "", in.left ? "A" : "", in.backward ? "S" : "", in.right ? "D" : "")
                            + " 前 " + pre + " 站立待確認 " + (m.mountStandSeq >= 0 ? String.valueOf(m.mountStandValue) : "-");
                    if (plugin.getConfigManager().isMovementDebug() && d.movementDebugAllowed(System.nanoTime())) {
                        plugin.getLogger().info("[移動除錯] " + d.name() + " " + m.lastBig);
                    }
                }
            }
            if (off > 0.01) {
                // 偏差太大：位置已拉回回報的；速度保留模擬的（照原版物理收斂，不用位移重新估計，
                // 否則像熾足獸在岩漿裡上浮這種速度關係特殊的情況會一直估錯、一直偏差）。
                // 暖身只給 1 tick（一直偏差的作弊每 2 個 tick 仍會被判定一次）
                m.horseWarmup = 1;
            }
        } else if (ok) {
            horseResync(m, world, reason == null || reason.isEmpty() ? null : reason);
        } else {
            m.reasons[MovementState.reason("unloaded")]++;
            m.horseSynced = false;
        }
        // 這個 tick 的按鍵給下一個 tick 用；放開跳躍鍵的蓄力在下一個 tick 起跳
        in.forward = m.input.forward;
        in.backward = m.input.backward;
        in.left = m.input.left;
        in.right = m.input.right;
        in.jump = m.input.jump;
        in.sprinting = m.sprinting;
        if (m.horseJumpNext > 0.0F) {
            // 駱駝：Camel.onPlayerJump 只在冷卻結束且在地面時接受
            if (type != 4 || (h.dashCooldown <= 0 && h.onGround)) {
                h.mountJumpPending = m.horseJumpNext;
                if (type == 1) {
                    // AbstractHorse.onPlayerJump：可以邊站立邊滑動，客戶端自己後腳站立 20 tick
                    h.allowStandSliding = true;
                    h.standing = true;
                    h.standCounter = 20;
                }
            }
            m.horseJumpNext = 0.0F;
        }
        m.boatPrevX = m.vehX;
        m.boatPrevY = m.vehY;
        m.boatPrevZ = m.vehZ;
        if (judge) {
            judge(d, m, now);
        }
    }

    /** 推擠判斷的位置放寬（客戶端插值、座標精度） */
    private static final double PUSH_SLACK = 0.35;

    /** 客戶端現在看到的實體位置最舊可能是多久以前送出的：延遲 + 插值（3 tick）+ 餘裕，最多 1.5 秒 */
    private static long pushSince(PlayerData d) {
        long ping = d.transaction().pingMs();
        long lag = Math.min(1500L, (ping < 0 ? 300L : ping) + 300L);
        return System.nanoTime() - lag * 1_000_000L;
    }

    /**
     * 駱駝不能移動的期間（坐著、站起來 / 坐下的動畫中）：伺服器說坐著時，客戶端在玩家往前時會自己站起來
     * （Camel.tickRidden，動畫 52 tick），之後就照常模擬；不能只等伺服器的姿勢更新，否則一直坐著就一直不判定。
     */
    private static boolean camelBusy(MovementState m, int state, boolean forward) {
        if (state == 2) {
            m.camelLocalStand = -1;
            m.mountVelSeq = -1;
            return true;
        }
        if (state == 0) {
            m.camelLocalStand = -1;
            return false;
        }
        if (m.camelLocalStand < 0) {
            if (forward) {
                m.camelLocalStand = m.tickCount;
            }
            return true;
        }
        return m.tickCount - m.camelLocalStand < 56;
    }

    private static void horseResync(MovementState m, ClientWorld world, String reason) {
        if (reason != null) {
            m.reasons[MovementState.reason(reason)]++;
        }
        PlayerSim h = m.horseSim;
        double ddx = m.vehX - m.boatPrevX, ddy = m.vehY - m.boatPrevY, ddz = m.vehZ - m.boatPrevZ;
        boolean est = m.horseSynced && ddx * ddx + ddy * ddy + ddz * ddz < 16.0;
        float pending = h.mountJumpPending;
        if (!h.mountResync(world::get, m.vehX, m.vehY, m.vehZ, ddx, ddy, ddz, est)) {
            if (reason == null) {
                m.reasons[MovementState.reason("unloaded")]++;
            }
            m.horseSynced = false;
            return;
        }
        h.mountJumpPending = m.horseSynced ? pending : 0.0F;
        if (!m.horseSynced) {
            h.dashCooldown = 0;
            h.standing = false;
            h.standCounter = 0;
            h.allowStandSliding = false;
            m.mountStandSeq = -1;
            m.camelLocalStand = -1;
        }
        h.mountYaw = m.vehYaw;
        h.fastLava = m.sim.fastLava;
        m.horseSynced = true;
        m.horseWarmup = 3;
    }

    private static void boatResync(MovementState m, String reason) {
        if (reason != null) {
            m.reasons[MovementState.reason(reason)]++;
        }
        clre20.zeroSentinel.sim.BoatSim b = m.boatSim;
        if (m.boatSynced) {
            double ddx = m.vehX - m.boatPrevX, ddy = m.vehY - m.boatPrevY, ddz = m.vehZ - m.boatPrevZ;
            if (ddx * ddx + ddy * ddy + ddz * ddz < 16.0) {
                b.vx = ddx * 0.9F;
                b.vy = ddy;
                b.vz = ddz * 0.9F;
            } else {
                b.vx = 0;
                b.vy = 0;
                b.vz = 0;
            }
        } else {
            b.vx = 0;
            b.vy = 0;
            b.vz = 0;
            b.deltaRotation = 0;
            b.status = clre20.zeroSentinel.sim.BoatSim.IN_AIR;
        }
        b.x = m.vehX;
        b.y = m.vehY;
        b.z = m.vehZ;
        b.yaw = m.vehYaw;
        b.fastLava = m.sim.fastLava;
        m.boatSynced = true;
        m.boatWarmup = 3;
    }

    /** 玩家所在世界正在下雨（激流用；只在放開使用物品時讀一次） */
    private static boolean raining(PlayerData d) {
        org.bukkit.entity.Player p = org.bukkit.Bukkit.getPlayer(d.uuid());
        return p != null && p.getWorld().hasStorm();
    }

    private static void skip(MovementState m, String reason) {
        MovementEngine.skip(m, reason);
    }

    // ---------------- 伺服器 → 客戶端（玩家自己） ----------------

    /** 自己的屬性變更：客戶端回應之後的 PING 時套用到模擬（呼叫端負責緊接著送出 PING） */
    void onAttributes(PlayerData d, com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerUpdateAttributes w, long seq) {
        MovementState m = d.movement();
        int n = 0;
        int[] which = new int[11];
        double[] values = new double[11];
        for (var prop : w.getProperties()) {
            String key = prop.getAttribute().getName().toString();
            double value = attributeValue(prop, key.equals("minecraft:movement_speed"));
            int k = switch (key) {
                case "minecraft:movement_speed" -> 0;
                case "minecraft:jump_strength" -> 1;
                case "minecraft:gravity" -> 2;
                case "minecraft:step_height" -> 3;
                case "minecraft:sneaking_speed" -> 4;
                case "minecraft:friction_modifier" -> 5;
                case "minecraft:air_drag_modifier" -> 6;
                case "minecraft:scale" -> 7;
                case "minecraft:movement_efficiency" -> 8;
                case "minecraft:water_movement_efficiency" -> 9;
                case "minecraft:bounciness" -> 10;
                default -> -1;
            };
            if (k >= 0 && n < which.length) {
                which[n] = k;
                values[n] = value;
                n++;
            }
        }
        if (n == 0) {
            return;
        }
        int count = n;
        m.queue(seq, s -> {
            for (int i = 0; i < count; i++) {
                set(s, which[i], values[i]);
            }
        });
    }

    private static boolean set(PlayerSim s, int which, double v) {
        double old = switch (which) {
            case 0 -> s.movementSpeed;
            case 1 -> s.jumpStrength;
            case 2 -> s.gravity;
            case 3 -> s.stepHeight;
            case 4 -> s.sneakingSpeed;
            case 5 -> s.frictionModifier;
            case 6 -> s.airDragModifier;
            case 7 -> s.scale;
            case 9 -> s.waterMovementEfficiency;
            case 10 -> s.bounciness;
            default -> s.movementEfficiency;
        };
        if (old == v) {
            return false;
        }
        if (s.v121 && (which == 5 || which == 6 || which == 10)) {
            // 摩擦、空氣阻力、反彈係數是 26.1 新增的屬性，1.21.x 客戶端沒有（ViaBackwards 不會送）
            return false;
        }
        switch (which) {
            case 0 -> s.movementSpeed = v;
            case 1 -> s.jumpStrength = v;
            case 2 -> s.gravity = v;
            case 3 -> s.stepHeight = (float) v;
            case 4 -> s.sneakingSpeed = (float) v;
            case 5 -> s.frictionModifier = (float) v;
            case 6 -> s.airDragModifier = (float) v;
            case 7 -> s.scale = v;
            case 9 -> s.waterMovementEfficiency = (float) v;
            case 10 -> s.bounciness = v;
            default -> s.movementEfficiency = (float) v;
        }
        return true;
    }

    /** 原版 AttributeInstance.calculateValue（去掉疾跑修正，模擬時自己乘） */
    static double attributeValue(com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerUpdateAttributes.Property prop,
                                         boolean skipSprint) {
        return attributeValue(prop, skipSprint ? "minecraft:sprinting" : null);
    }

    /** 屬性值（略過指定名稱的修飾；客戶端會自己加上的修飾，例如疾跑、熾足獸受凍） */
    static double attributeValue(com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerUpdateAttributes.Property prop,
                                 String skip) {
        double base = prop.getValue();
        double add = 0;
        for (var mod : prop.getModifiers()) {
            if (mod.getOperation() == com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerUpdateAttributes.PropertyModifier.Operation.ADDITION
                    && (skip == null || !mod.getName().toString().equals(skip))) {
                add += mod.getAmount();
            }
        }
        double v = base + add;
        double result = v;
        for (var mod : prop.getModifiers()) {
            if (mod.getOperation() == com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerUpdateAttributes.PropertyModifier.Operation.MULTIPLY_BASE
                    && (skip == null || !mod.getName().toString().equals(skip))) {
                result += v * mod.getAmount();
            }
        }
        for (var mod : prop.getModifiers()) {
            if (mod.getOperation() == com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerUpdateAttributes.PropertyModifier.Operation.MULTIPLY_TOTAL) {
                if (skip != null && mod.getName().toString().equals(skip)) {
                    continue;
                }
                result *= 1.0 + mod.getAmount();
            }
        }
        return result;
    }

    /** 自己的效果變更：客戶端回應之後的 PING 時套用 */
    void onEffect(PlayerData d, String effect, int amplifier, boolean add, long seq) {
        MovementState m = d.movement();
        java.util.function.Consumer<PlayerSim> action = switch (effect) {
            case "minecraft:jump_boost" -> s -> s.jumpBoostAmplifier = add ? amplifier : -1;
            case "minecraft:slow_falling" -> s -> s.slowFalling = add;
            case "minecraft:levitation" -> s -> s.levitationAmplifier = add ? amplifier : -1;
            case "minecraft:dolphins_grace" -> s -> s.dolphinsGrace = add;
            case "minecraft:weaving" -> s -> s.weaving = add;
            default -> null;
        };
        if (action != null) {
            m.queue(seq, action);
        }
    }

    /** 自己被設定速度（擊退、爆炸等）：2d 之前先不判定 */
    /** 自己被設定速度（擊退等，ClientboundSetEntityMotionPacket：直接設定）；客戶端回應之後的 PING 時套用 */
    void onVelocity(PlayerData d, double x, double y, double z, long seq) {
        if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) {
            return;
        }
        if (plugin.getConfigManager().isMovementDebug()) {
            plugin.getLogger().info(String.format("[移動除錯] %s 速度封包 (%.4f,%.4f,%.4f) seq %d", d.name(), x, y, z, seq));
        }
        d.movement().queue(seq, s -> {
            s.vx = x;
            s.vy = y;
            s.vz = z;
        });
    }

    /** 爆炸的擊退（pushFromExplosion：加到目前速度） */
    void onExplosionPush(PlayerData d, double x, double y, double z, long seq) {
        if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) {
            return;
        }
        if (plugin.getConfigManager().isMovementDebug()) {
            plugin.getLogger().info(String.format("[移動除錯] %s 爆炸擊退 (%.4f,%.4f,%.4f) seq %d", d.name(), x, y, z, seq));
        }
        d.movement().queue(seq, s -> {
            s.vx += x;
            s.vy += y;
            s.vz += z;
        });
    }

    void onTeleport(PlayerData d, int teleportId, com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerPlayerPositionAndLook w) {
        MovementState m = d.movement();
        m.teleportsPending = 1;
        m.lastTeleportId = teleportId;
        m.tpX = w.getX();
        m.tpY = w.getY();
        m.tpZ = w.getZ();
        var dm = w.getDeltaMovement();
        m.tpDX = dm == null ? 0 : dm.getX();
        m.tpDY = dm == null ? 0 : dm.getY();
        m.tpDZ = dm == null ? 0 : dm.getZ();
        m.tpYaw = w.getYaw();
        m.tpPitch = w.getPitch();
        m.tpRelative = w.getRelativeFlags().getFullMask();
    }

    /** 伺服器送出玩家自己的游泳旗標 / 姿勢（-1 = 沒有這項）；客戶端回應之後的 PING 時套用 */
    void onSelfMetadata(PlayerData d, int swimming, int fallFlying, int pose, long seq) {
        d.movement().queueMetadata(seq, swimming, fallFlying, pose);
    }

    /** 伺服器移動了玩家坐的船：下一個 tick 重新同步 */
    void onVehicleMoveSent(PlayerData d) {
        MovementState m = d.movementOrNull();
        if (m != null) {
            if (m.boatSynced || m.horseSynced) {
                m.serverVehicleMoves++;
            }
            m.boatSynced = false;
            m.horseSynced = false;
        }
    }

    /** 客戶端回應了序號 seq 的 PING */
    void onAck(PlayerData d, long seq) {
        MovementState m = d.movementOrNull();
        if (m != null) {
            m.applyPending(seq);
            if (m.mountVelSeq >= 0 && seq >= m.mountVelSeq) {
                setVel(m.horseSim, m);
                m.mountVelSeq = -1;
            }
            if (m.mountStandSeq >= 0 && seq >= m.mountStandSeq) {
                m.horseSim.standing = m.mountStandValue;
                m.mountStandSeq = -1;
            }
            if (m.mountDashSeq >= 0 && seq >= m.mountDashSeq) {
                // Camel.onSyncedDataUpdated(DASH)：冷卻為 0 時重設成 55
                if (m.horseSim.dashCooldown == 0) {
                    m.horseSim.dashCooldown = 55;
                }
                m.mountDashSeq = -1;
            }
            if (m.mountBoostSeq >= 0 && seq >= m.mountBoostSeq) {
                startBoost(m.horseSim, m.mountBoostTotal);
                m.mountBoostSeq = -1;
            }
        }
    }

    /** ItemBasedSteering.onSynced */
    private static void startBoost(PlayerSim s, int total) {
        s.boosting = true;
        s.boostTime = 0;
        s.boostTotal = total;
    }

    private static void setVel(PlayerSim s, MovementState m) {
        s.vx = m.mountVelX;
        s.vy = m.mountVelY;
        s.vz = m.mountVelZ;
    }

    /** 伺服器送出玩家坐的坐騎的速度：客戶端回應之後的 PING 時套用（呼叫端負責緊接著送出 PING） */
    void onMountVelocity(PlayerData d, double vx, double vy, double vz, long seq) {
        MovementState m = d.movement();
        if (m.mountVelSeq >= 0) {
            // 前一次還沒回應：先套用（之後的會蓋過）
            setVel(m.horseSim, m);
        }
        m.mountVelSeq = seq;
        m.mountVelX = vx;
        m.mountVelY = vy;
        m.mountVelZ = vz;
    }

    /** 伺服器送出玩家坐的馬的旗標（站立 = 32）：客戶端回應之後的 PING 時套用（呼叫端負責緊接著送出 PING） */
    void onMountFlags(PlayerData d, boolean standing, long seq) {
        MovementState m = d.movement();
        if (m.mountStandSeq >= 0) {
            m.horseSim.standing = m.mountStandValue;
        }
        m.mountStandSeq = seq;
        m.mountStandValue = standing;
    }

    /** 伺服器送出玩家坐的駱駝的衝刺旗標：客戶端回應之後的 PING 時套用（呼叫端負責緊接著送出 PING） */
    void onMountDash(PlayerData d, long seq) {
        d.movement().mountDashSeq = seq;
    }

    /** 伺服器送出玩家坐的豬的加速時間：客戶端回應之後的 PING 時開始加速（呼叫端負責緊接著送出 PING） */
    void onMountBoost(PlayerData d, int total, long seq) {
        MovementState m = d.movement();
        if (m.mountBoostSeq >= 0) {
            // 前一次還沒回應：先套用（誤差交給重新同步）
            startBoost(m.horseSim, m.mountBoostTotal);
        }
        m.mountBoostSeq = seq;
        m.mountBoostTotal = Math.max(1, total);
    }

    void onRespawn(PlayerData d) {
        MovementState m = d.movement();
        m.synced = false;
        m.sim.fallFlying = false;
        m.clientFlying = false;
        m.sprinting = false;
        m.dimensionDirty = true;
    }
}
