package clre20.zeroSentinel.check;

import clre20.zeroSentinel.ZeroSentinel;
import clre20.zeroSentinel.config.ConfigManager;
import clre20.zeroSentinel.perf.PerfStats;
import clre20.zeroSentinel.util.Sync;
import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketListener;
import com.github.retrooper.packetevents.event.PacketListenerCommon;
import com.github.retrooper.packetevents.event.PacketListenerPriority;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.netty.buffer.ByteBufHelper;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.packettype.PacketTypeCommon;
import com.github.retrooper.packetevents.protocol.player.User;
import com.github.retrooper.packetevents.protocol.world.Location;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientAttack;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientEditBook;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientEntityAction;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientHeldItemChange;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientInteractEntity;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientNameItem;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientPlayerAbilities;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientPlayerFlying;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientPong;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientTabComplete;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientTeleportConfirm;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientUpdateSign;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerPlayerAbilities;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerPlayerPositionAndLook;

import java.util.List;
import java.util.UUID;

/**
 * 封包層檢查（防崩服與異常封包）＋ transaction 的 PONG 接收與伺服器狀態追蹤。
 * <ul>
 *     <li>接收：LOW 優先度（需要時取消封包）；只解析少數類型，其他封包立即返回。</li>
 *     <li>送出：MONITOR 優先度，只讀取伺服器送出的權限與傳送。</li>
 *     <li>解析封包後一律把讀取位置還原，不影響錄製與其他插件。</li>
 *     <li>回報經節流後才切回主執行緒，惡意大量送出異常封包也不會塞爆主執行緒。</li>
 * </ul>
 */
public final class PacketCheckListener {

    private static final int CHANNEL_OVERHEAD = 260;

    private final ZeroSentinel plugin;
    private final PlayerDataManager players;
    private final TransactionManager transactions;
    private PacketListenerCommon receive;
    private PacketListenerCommon send;

    public PacketCheckListener(ZeroSentinel plugin, PlayerDataManager players, TransactionManager transactions) {
        this.movementCheck = new MovementCheck(plugin);
        this.plugin = plugin;
        this.players = players;
        this.transactions = transactions;
    }

    public void register() {
        receive = PacketEvents.getAPI().getEventManager().registerListener(new PacketListener() {
            @Override
            public void onPacketReceive(PacketReceiveEvent event) {
                handleReceive(event);
            }
        }, PacketListenerPriority.LOW);
        send = PacketEvents.getAPI().getEventManager().registerListener(new PacketListener() {
            @Override
            public void onPacketSend(PacketSendEvent event) {
                handleSend(event);
            }
        }, PacketListenerPriority.MONITOR);
    }

    public void unregister() {
        if (receive != null) {
            PacketEvents.getAPI().getEventManager().unregisterListener(receive);
        }
        if (send != null) {
            PacketEvents.getAPI().getEventManager().unregisterListener(send);
        }
    }

    private PlayerData data(User user) {
        if (user == null) {
            return null;
        }
        UUID uuid = user.getUUID();
        return uuid == null ? null : players.get(uuid);
    }

    // ---------------- 接收 ----------------

    private void handleReceive(PacketReceiveEvent event) {
        long perf = PerfStats.INSTANCE.start(PerfStats.Section.CHECK_IN);
        try {
            handleReceive0(event);
        } finally {
            PerfStats.INSTANCE.end(PerfStats.Section.CHECK_IN, perf);
        }
    }

    private void handleReceive0(PacketReceiveEvent event) {
        PacketTypeCommon type = event.getPacketType();
        if (!(type instanceof PacketType.Play.Client client)) {
            return;
        }
        switch (client) {
            case PONG, CLIENT_TICK_END, PLAYER_POSITION, PLAYER_POSITION_AND_ROTATION, PLAYER_ROTATION, HELD_ITEM_CHANGE,
                 ENTITY_ACTION, TELEPORT_CONFIRM, PLAYER_ABILITIES, CREATIVE_INVENTORY_ACTION, ATTACK,
                 INTERACT_ENTITY, NAME_ITEM, TAB_COMPLETE, PLUGIN_MESSAGE, EDIT_BOOK, UPDATE_SIGN,
                 PLAYER_FLYING, VEHICLE_MOVE, ANIMATION, PUNCH, PLAYER_DIGGING, USE_ITEM, PLAYER_INPUT,
                 PLAYER_BLOCK_PLACEMENT -> {
                // 需要檢查的類型
            }
            default -> {
                return;
            }
        }
        PlayerData d = data(event.getUser());
        if (d == null) {
            return;
        }
        ConfigManager c = plugin.getConfigManager();
        Object buf = event.getByteBuf();
        int readerIndex = buf != null ? ByteBufHelper.readerIndex(buf) : 0;
        try {
            if (client == PacketType.Play.Client.PONG) {
                int id = new WrapperPlayClientPong(event).getId();
                if (TransactionState.isOurs(id)) {
                    long seq = d.transaction().onPong(id, System.nanoTime());
                    if (seq >= 0) {
                        d.timer().onClock(d.transaction().lastAckSentNanos());
                        if (c.isMovementEnabled()) {
                            movementCheck.onAck(d, seq);
                        }
                    }
                    // 自己送出的 PING 的回應，不需要交給伺服器
                    event.setCancelled(true);
                }
                return;
            }
            if (client == PacketType.Play.Client.CLIENT_TICK_END) {
                long now = System.nanoTime();
                transactionTimeout(d, c, now);
                timer(d, c);
                hitboxes(d, c, now);
                d.combat().onTickEnd(now);
                if (c.isMovementEnabled()) {
                    movementCheck.onTickEnd(d, now);
                }
                return;
            }
            if (client == PacketType.Play.Client.PLAYER_DIGGING || client == PacketType.Play.Client.PLAYER_BLOCK_PLACEMENT) {
                predictBlocks(event, client, d, buf, readerIndex);
            }
            if (c.isMovementEnabled() && MOVE_CLIENT.contains(client)) {
                movementCheck.onClient(event, client, d);
                ByteBufHelper.readerIndex(buf, readerIndex);
            }
            combat(event, client, d, c, buf, readerIndex);
            if (!c.isPacketChecksEnabled()) {
                return;
            }
            switch (client) {
                case PLAYER_POSITION, PLAYER_POSITION_AND_ROTATION, PLAYER_ROTATION -> {
                    WrapperPlayClientPlayerFlying w = new WrapperPlayClientPlayerFlying(event);
                    Location loc = w.getLocation();
                    if (w.hasPositionChanged() && PacketRule.invalidPosition(loc.getX(), loc.getY(), loc.getZ())) {
                        flag(event, d, PacketRule.INVALID_POSITION, "");
                    }
                    if (w.hasRotationChanged() && PacketRule.invalidRotation(loc.getYaw(), loc.getPitch())) {
                        flag(event, d, PacketRule.INVALID_ROTATION, String.format("%.1f", loc.getPitch()));
                    } else if (w.hasRotationChanged()) {
                        // 視角規則只檢查原生送 tick end 的 Java 客戶端（1.21.2+），騎乘中每 tick 都會送視角，不判定
                        boolean riding = d.entities().riding();
                        long now = System.nanoTime();
                        if (riding) {
                            d.packets().exemptRotation(now + 1_000_000_000L);
                        }
                        boolean exempt = riding || d.bedrock() || d.protocol() > 0 && d.protocol() < TICK_END_PROTOCOL
                                || now < d.exemptUntilNanos();
                        PacketRule r = d.packets().onRotation(loc.getYaw(), loc.getPitch(), now, exempt);
                        if (r != null) {
                            flag(event, d, r, String.format("%.3f / %.3f", loc.getYaw(), loc.getPitch()));
                        }
                    }
                }
                case HELD_ITEM_CHANGE -> {
                    int slot = new WrapperPlayClientHeldItemChange(event).getSlot();
                    PacketRule r = d.packets().onHeldSlot(slot);
                    if (r != null) {
                        flag(event, d, r, String.valueOf(slot));
                    }
                }
                case ENTITY_ACTION -> {
                    WrapperPlayClientEntityAction.Action a = new WrapperPlayClientEntityAction(event).getAction();
                    if (a == WrapperPlayClientEntityAction.Action.START_SPRINTING
                            || a == WrapperPlayClientEntityAction.Action.STOP_SPRINTING) {
                        PacketRule r = d.packets().onSprint(a == WrapperPlayClientEntityAction.Action.START_SPRINTING);
                        if (r != null) {
                            flag(event, d, r, "");
                        }
                    }
                }
                case TELEPORT_CONFIRM -> {
                    int id = new WrapperPlayClientTeleportConfirm(event).getTeleportId();
                    PacketRule r = d.packets().onTeleportConfirm(id);
                    if (r != null) {
                        flag(event, d, r, String.valueOf(id));
                    }
                }
                case PLAYER_ABILITIES -> {
                    if (new WrapperPlayClientPlayerAbilities(event).isFlying() && !d.transaction().mayFly()) {
                        flag(event, d, PacketRule.ILLEGAL_FLIGHT, "");
                    }
                }
                case CREATIVE_INVENTORY_ACTION -> {
                    if (!d.transaction().mayCreative()) {
                        flag(event, d, PacketRule.ILLEGAL_CREATIVE, "");
                    }
                }
                case ATTACK -> {
                    if (new WrapperPlayClientAttack(event).getEntityId() == d.entityId()) {
                        flag(event, d, PacketRule.SELF_INTERACT, "");
                    }
                }
                case INTERACT_ENTITY -> {
                    if (new WrapperPlayClientInteractEntity(event).getEntityId() == d.entityId()) {
                        flag(event, d, PacketRule.SELF_INTERACT, "");
                    }
                }
                case NAME_ITEM -> {
                    String name = new WrapperPlayClientNameItem(event).getItemName();
                    if (name != null && name.length() > c.getLimitNameItem()) {
                        flag(event, d, PacketRule.OVERSIZED_NAME, String.valueOf(name.length()));
                    }
                }
                case TAB_COMPLETE -> {
                    String text = new WrapperPlayClientTabComplete(event).getText();
                    if (text != null && text.length() > c.getLimitTabComplete()) {
                        flag(event, d, PacketRule.OVERSIZED_TAB_COMPLETE, String.valueOf(text.length()));
                    }
                }
                case PLUGIN_MESSAGE -> {
                    // 可讀長度包含頻道名稱（最多約 260 bytes），上限設定只算內容
                    int size = buf != null ? ByteBufHelper.readableBytes(buf) : 0;
                    if (size > c.getLimitPluginMessage() + CHANNEL_OVERHEAD) {
                        flag(event, d, PacketRule.OVERSIZED_PAYLOAD, String.valueOf(size));
                    }
                }
                case EDIT_BOOK -> {
                    WrapperPlayClientEditBook w = new WrapperPlayClientEditBook(event);
                    List<String> pages = w.getPages();
                    String title = w.getTitle();
                    boolean bad = pages != null && pages.size() > c.getLimitBookPages();
                    if (!bad && pages != null) {
                        for (String p : pages) {
                            if (p != null && p.length() > c.getLimitBookPageChars()) {
                                bad = true;
                                break;
                            }
                        }
                    }
                    if (!bad && title != null && title.length() > c.getLimitBookTitle()) {
                        bad = true;
                    }
                    if (bad) {
                        flag(event, d, PacketRule.OVERSIZED_BOOK, String.valueOf(pages == null ? 0 : pages.size()));
                    }
                }
                case UPDATE_SIGN -> {
                    String[] lines = new WrapperPlayClientUpdateSign(event).getTextLines();
                    if (lines != null) {
                        for (String l : lines) {
                            if (l != null && l.length() > c.getLimitSignLine()) {
                                flag(event, d, PacketRule.OVERSIZED_SIGN, String.valueOf(l.length()));
                                break;
                            }
                        }
                    }
                }
                default -> {
                    // 不會到這裡
                }
            }
        } catch (RuntimeException e) {
            // 無法解析的封包交給伺服器原本的處理（伺服器會自行拒絕格式錯誤的封包）
        } finally {
            if (buf != null) {
                ByteBufHelper.readerIndex(buf, readerIndex);
            }
        }
    }

    private static final int TIMEOUT_TICKS = 100;

    /** 1.21.2 起原生支援 CLIENT_TICK_END 的協議版本 */
    private static final int TICK_END_PROTOCOL = 768;

    /** 攻擊者眼睛高度範圍（趴下 / 游泳 0.4 ～ 站立 1.62），取最近的一點 */
    private static final double EYE_LOW = 0.4;
    private static final double EYE_HIGH = 1.62;
    /** 被伺服器傳送後幾秒內不檢查 Reach（客戶端位置還沒更新） */
    private static final long TELEPORT_GRACE_NANOS = 2_000_000_000L;
    private static final long SECOND = 1_000_000_000L;
    private final MovementCheck movementCheck;
    /** 上一個 tick 結束到攻擊超過這個時間就不判定（原版 50ms 一個 tick；更久代表客戶端卡頓或遊戲沒在跑） */
    private static final long STALE_TICK_NANOS = 200_000_000L;

    /** 戰鬥相關：位置、視角、封包順序、攻擊 */
    private void combat(PacketReceiveEvent event, PacketType.Play.Client client, PlayerData d, ConfigManager c,
                        Object buf, int readerIndex) {
        boolean reach = c.isReachEnabled();
        boolean hitboxes = c.isHitboxesEnabled();
        boolean post = c.isPostEnabled() && !d.bedrock()
                && (d.protocol() <= 0 || d.protocol() >= TICK_END_PROTOCOL || c.isPostLegacy());
        if (!reach && !hitboxes && !post) {
            return;
        }
        var cs = d.combat();
        switch (client) {
            case PLAYER_POSITION, PLAYER_POSITION_AND_ROTATION, PLAYER_ROTATION, PLAYER_FLYING -> {
                if (post) {
                    cs.onMove(client == PacketType.Play.Client.PLAYER_POSITION_AND_ROTATION);
                }
                if ((reach || hitboxes) && client != PacketType.Play.Client.PLAYER_FLYING) {
                    WrapperPlayClientPlayerFlying w = new WrapperPlayClientPlayerFlying(event);
                    Location loc = w.getLocation();
                    if (w.hasPositionChanged()) {
                        d.setReportedPosition(loc.getX(), loc.getY(), loc.getZ());
                    }
                    if (w.hasRotationChanged()) {
                        cs.onRotation(loc.getYaw(), loc.getPitch());
                    }
                    ByteBufHelper.readerIndex(buf, readerIndex);
                }
            }
            case VEHICLE_MOVE -> {
                if (post) {
                    cs.onMove(false);
                }
            }
            case TELEPORT_CONFIRM -> {
                if (post) {
                    cs.onTeleportConfirm();
                }
            }
            case ATTACK, INTERACT_ENTITY, ANIMATION, PUNCH, PLAYER_DIGGING, USE_ITEM, PLAYER_INPUT, ENTITY_ACTION -> {
                if (post && cs.isPost()) {
                    post(d, c, client);
                }
                if ((reach || hitboxes) && client == PacketType.Play.Client.ATTACK) {
                    attack(d, c, new WrapperPlayClientAttack(event).getEntityId());
                    ByteBufHelper.readerIndex(buf, readerIndex);
                }
            }
            default -> {
                // 其他封包與戰鬥判定無關
            }
        }
    }

    /**
     * 攻擊：Reach（攻擊者眼睛到目標碰撞箱的最短距離）與 Hitboxes（等到 tick 結束、知道這個 tick 的視角後再判定）。
     * 只要有一項無法確定（實體沒追蹤、紀錄不夠舊、坐騎、創造模式、互動距離被改過、剛被傳送…）就不判定。
     */
    private void attack(PlayerData d, ConfigManager c, int target) {
        boolean bedrock = d.bedrock();
        if (bedrock ? !c.isBedrockReachEnabled()
                : d.protocol() > 0 && d.protocol() < TICK_END_PROTOCOL && !c.isReachLegacy()) {
            return;
        }
        long now = System.nanoTime();
        d.markAttack(now);
        if (now < d.exemptUntilNanos() || plugin.getLagMonitor().inGrace(now)) {
            return;
        }
        if (!d.hasReportedPosition() || now - d.lastTeleportSentNanos() < TELEPORT_GRACE_NANOS
                || d.lastTeleportSentNanos() > d.reportedPositionNanos()) {
            return;
        }
        var tracker = d.entities();
        if (tracker.riding() || tracker.customReach() || d.transaction().mayCreative()) {
            return;
        }
        long floor = d.transaction().lastAckSentNanos();
        if (floor == 0) {
            return;
        }
        if (!bedrock && now - d.combat().lastTickEndNanos() > STALE_TICK_NANOS) {
            // 客戶端超過 200ms 沒有送 tick 結束：剛卡頓過或遊戲沒在跑，回報的位置與視角可能是舊的，不判定（沒在跑卻攻擊交給客戶端回報異常檢查）
            return;
        }
        if (bedrock) {
            // 基岩版的 PING 由 Geyser 轉換，回應時間不代表客戶端已經顯示新位置：再往前放寬
            floor -= c.getBedrockReachExtraMs() * 1_000_000L;
        }
        var cs = d.combat();
        double[] buffer = !bedrock && c.isHitboxesEnabled() ? cs.attackBuffer() : null;
        double[] boxes = buffer != null ? buffer : d.scratchBoxes();
        int n = tracker.boxes(target, floor, c.getReachHitboxExpand(), boxes);
        if (n <= 0) {
            return;
        }
        if (buffer != null) {
            cs.commitAttack(n);
        }
        if (!c.isReachEnabled()) {
            return;
        }
        double ex = d.reportedX(), ez = d.reportedZ();
        double ey0 = d.reportedY() + EYE_LOW, ey1 = d.reportedY() + EYE_HIGH;
        double dist = Double.MAX_VALUE;
        for (int k = 0; k < n; k++) {
            int o = k * 6;
            double v = clre20.zeroSentinel.check.reach.EntityTracker.boxDistance(boxes[o], boxes[o + 1], boxes[o + 2],
                    boxes[o + 3], boxes[o + 4], boxes[o + 5], ex, ey0, ey1, ez);
            if (v < dist) {
                dist = v;
            }
        }
        double max = bedrock ? c.getBedrockReachMaxDistance() : c.getReachMaxDistance();
        if (dist <= max) {
            return;
        }
        AlertThrottle throttle = bedrock ? d.bedrockReachAlerts : d.reachAlerts;
        int count = throttle.hit(now, dist, c.getReachAlertIntervalSeconds() * SECOND);
        if (count > 0) {
            UUID uuid = d.uuid();
            String name = d.name();
            double farthest = throttle.takeMax();
            Sync.run(plugin, () -> plugin.getPunishmentManager().reachAlert(uuid, name, count, farthest, bedrock));
        }
    }

    /** tick 結束：判定這個 tick 內的攻擊視線是否打中目標 */
    private void hitboxes(PlayerData d, ConfigManager c, long now) {
        var cs = d.combat();
        int n = cs.pending();
        if (n == 0) {
            return;
        }
        int misses = 0;
        if (c.isHitboxesEnabled()) {
            double expand = c.getHitboxesExpand();
            for (int i = 0; i < n; i++) {
                if (!cs.hits(i, expand)) {
                    misses++;
                    if (c.isHitboxesDebug() && cs.debugAllowed(now)) {
                        plugin.getLogger().info("[Hitboxes 除錯] " + d.name() + " " + cs.describe(i));
                    }
                }
            }
        }
        cs.clearPending();
        if (misses == 0) {
            return;
        }
        int count = 0;
        for (int i = 0; i < misses; i++) {
            count += d.hitboxAlerts.hit(now, 0, c.getHitboxesAlertIntervalSeconds() * SECOND);
        }
        if (count > 0) {
            UUID uuid = d.uuid();
            String name = d.name();
            int total = count;
            Sync.run(plugin, () -> plugin.getPunishmentManager().combatAlert("Hitboxes", "alerts.hitboxes", uuid, name,
                    "count", String.valueOf(total)));
        }
    }

    /** 封包順序：tick 內的操作封包出現在這個 tick 的移動封包之後（原版一定在之前） */
    private void post(PlayerData d, ConfigManager c, PacketType.Play.Client client) {
        long now = System.nanoTime();
        if (now < d.exemptUntilNanos() || plugin.getLagMonitor().inGrace(now)) {
            return;
        }
        int count = d.postAlerts.hit(now, 0, c.getPostAlertIntervalSeconds() * SECOND);
        if (count > 0) {
            UUID uuid = d.uuid();
            String name = d.name();
            String packet = client.getName();
            Sync.run(plugin, () -> plugin.getPunishmentManager().combatAlert("PacketOrder", "alerts.packet-order", uuid, name,
                    "count", String.valueOf(count), "packet", packet));
        }
    }

    /**
     * PING 未回應：客戶端還在送 tick 結束封包（遊戲主程式在跑），卻很久沒有回應 PING。
     * 原版客戶端每個 tick 都會處理收到的封包，正常情況下 PING 一定在下一個 tick 內回應；
     * 故意不回 PING 會讓 Timer 的時鐘下限停住，等於關掉 Timer 檢查。
     */
    private void transactionTimeout(PlayerData d, ConfigManager c, long now) {
        if (!c.isTransactionTimeoutEnabled() || d.bedrock()) {
            return;
        }
        if (d.protocol() > 0 && d.protocol() < TICK_END_PROTOCOL && !c.isTransactionTimeoutLegacy()) {
            return;
        }
        if (now < d.exemptUntilNanos() || plugin.getLagMonitor().inGrace(now)) {
            return;
        }
        long oldest = d.transaction().oldestPendingNanos();
        long age = oldest < 0 ? 0 : now - oldest;
        if (age <= c.getTransactionTimeoutSeconds() * 1_000_000_000L) {
            d.ttTicksOver = 0;
            return;
        }
        // 客戶端長時間卡住剛恢復時，可能先送幾個 tick 才回 PING：要連續 100 個 tick（約 5 秒）都沒回才判定
        if (++d.ttTicksOver < TIMEOUT_TICKS) {
            return;
        }
        int count = d.transactionTimeoutReport(now, c.getTransactionTimeoutAlertIntervalSeconds() * 1_000_000_000L);
        if (count > 0) {
            UUID uuid = d.uuid();
            String name = d.name();
            long seconds = age / 1_000_000_000L;
            Sync.run(plugin, () -> plugin.getPunishmentManager().transactionTimeoutAlert(uuid, name, seconds));
        }
    }

    private void timer(PlayerData d, ConfigManager c) {
        if (!c.isTimerEnabled()) {
            return;
        }
        if (d.bedrock() && !c.isTimerBedrock()) {
            return;
        }
        // 舊版客戶端的 tick 結束封包是 ViaBackwards 依移動封包補出來的，時間不準
        if (!d.bedrock() && d.protocol() > 0 && d.protocol() < TICK_END_PROTOCOL && !c.isTimerLegacy()) {
            return;
        }
        long now = System.nanoTime();
        if (now < d.exemptUntilNanos() || plugin.getLagMonitor().inGrace(now)) {
            d.timer().reset();
            return;
        }
        if (d.timer().onTick(now, c.getTimerDriftMs() * 1_000_000L)) {
            int count = d.timerReport(now, c.getTimerAlertIntervalSeconds() * 1_000_000_000L);
            if (count > 0) {
                UUID uuid = d.uuid();
                String name = d.name();
                Sync.run(plugin, () -> plugin.getPunishmentManager().timerAlert(uuid, name, count));
            }
        }
    }

    /** 會處罰的規則：每秒最多回報一次，讓連續觸發能盡快累積到踢出 */
    private static final long PUNISH_REPORT_NANOS = 1_000_000_000L;

    private void flag(PacketReceiveEvent event, PlayerData d, PacketRule rule, String detail) {
        ConfigManager c = plugin.getConfigManager();
        if (!rule.crash() && d.bedrock() && !c.isPacketChecksBedrock()) {
            return;
        }
        if (c.isPacketRuleDisabled(rule)) {
            return;
        }
        if (rule.cancel() && c.isPacketChecksCancel()) {
            event.setCancelled(true);
        }
        PacketRule.Action action = c.getPacketAction(rule);
        // 基岩版的封包由 Geyser 產生，觸發多半是轉換問題：封包照樣取消，但只通知不處罰
        if (d.bedrock()) {
            action = PacketRule.Action.ALERT;
        }
        long interval = action == PacketRule.Action.KICK ? PUNISH_REPORT_NANOS
                : c.getPacketAlertIntervalSeconds() * 1_000_000_000L;
        int count = d.packets().report(rule, System.nanoTime(), interval);
        if (count > 0) {
            UUID uuid = d.uuid();
            String name = d.name();
            PacketRule.Action a = action;
            Sync.run(plugin, () -> plugin.getPunishmentManager().packetViolation(uuid, name, rule, a, count, detail));
        }
    }

    // ---------------- 送出 ----------------

    private void handleSend(PacketSendEvent event) {
        long perf = PerfStats.INSTANCE.start(PerfStats.Section.CHECK_OUT);
        try {
            handleSend0(event);
        } finally {
            PerfStats.INSTANCE.end(PerfStats.Section.CHECK_OUT, perf);
        }
    }

    private void handleSend0(PacketSendEvent event) {
        PacketTypeCommon type = event.getPacketType();
        if (type == PacketType.Play.Server.PLAYER_ROTATION || type == PacketType.Play.Server.FACE_PLAYER) {
            // 伺服器直接設定玩家視角：延遲時間內的視角封包不判定
            PlayerData rd = data(event.getUser());
            if (rd != null) {
                long ping = rd.transaction().pingMs();
                long lag = Math.min(3000L, (ping < 0 ? 500L : ping) + 500L);
                rd.packets().exemptRotation(System.nanoTime() + lag * 1_000_000L);
            }
            return;
        }
        var c = plugin.getConfigManager();
        boolean entity = ENTITY_PACKETS.contains(type) && c.isReachEnabled();
        boolean world = WORLD_PACKETS.contains(type) && c.isWorldEnabled() && clre20.zeroSentinel.world.BlockShapes.loaded();
        boolean move = MOVE_SERVER.contains(type) && c.isMovementEnabled();
        if (!entity && !world && !move && type != PacketType.Play.Server.PLAYER_ABILITIES
                && type != PacketType.Play.Server.PLAYER_POSITION_AND_LOOK) {
            return;
        }
        PlayerData d = data(event.getUser());
        if (d == null) {
            return;
        }
        Object buf = event.getByteBuf();
        int readerIndex = buf != null ? ByteBufHelper.readerIndex(buf) : 0;
        try {
            if (entity || world || move) {
                if (move) {
                    trackMovement(event, (PacketType.Play.Server) type, d);
                    if (buf != null) {
                        ByteBufHelper.readerIndex(buf, readerIndex);
                    }
                }
                if (world) {
                    trackWorld(event, (PacketType.Play.Server) type, d);
                    if (buf != null) {
                        ByteBufHelper.readerIndex(buf, readerIndex);
                    }
                }
                if (entity) {
                    trackEntity(event, (PacketType.Play.Server) type, d);
                }
            } else if (type == PacketType.Play.Server.PLAYER_ABILITIES) {
                WrapperPlayServerPlayerAbilities w = new WrapperPlayServerPlayerAbilities(event);
                d.transaction().serverAbilities(w.isFlightAllowed(), w.isInCreativeMode());
                // 緊接著送一個 PING：客戶端回應它，就代表已收到新的權限
                event.getTasksAfterSend().add(() -> transactions.send(d));
            } else {
                WrapperPlayServerPlayerPositionAndLook tw = new WrapperPlayServerPlayerPositionAndLook(event);
                int teleportId = tw.getTeleportId();
                d.packets().onTeleportSent(teleportId);
                d.setLastTeleportSentNanos(System.nanoTime());
                d.combat().resetPositions();
                if (plugin.getConfigManager().isMovementEnabled()) {
                    movementCheck.onTeleport(d, teleportId, tw);
                }
            }
        } catch (RuntimeException ignored) {
            // 無法解析時不影響送出
        } finally {
            if (buf != null) {
                ByteBufHelper.readerIndex(buf, readerIndex);
            }
        }
    }

    private static final java.util.Set<PacketTypeCommon> MOVE_CLIENT = java.util.Set.of(
            PacketType.Play.Client.PLAYER_INPUT, PacketType.Play.Client.ENTITY_ACTION,
            PacketType.Play.Client.PLAYER_POSITION, PacketType.Play.Client.PLAYER_POSITION_AND_ROTATION,
            PacketType.Play.Client.PLAYER_ROTATION, PacketType.Play.Client.PLAYER_FLYING, PacketType.Play.Client.USE_ITEM,
            PacketType.Play.Client.HELD_ITEM_CHANGE, PacketType.Play.Client.PLAYER_DIGGING, PacketType.Play.Client.PLAYER_ABILITIES,
            PacketType.Play.Client.TELEPORT_CONFIRM, PacketType.Play.Client.VEHICLE_MOVE);

    private static final java.util.Set<PacketTypeCommon> MOVE_SERVER = java.util.Set.of(
            PacketType.Play.Server.UPDATE_ATTRIBUTES, PacketType.Play.Server.ENTITY_EFFECT,
            PacketType.Play.Server.REMOVE_ENTITY_EFFECT, PacketType.Play.Server.ENTITY_VELOCITY,
            PacketType.Play.Server.EXPLOSION, PacketType.Play.Server.RESPAWN, PacketType.Play.Server.JOIN_GAME,
            PacketType.Play.Server.ENTITY_METADATA, PacketType.Play.Server.SET_SLOT, PacketType.Play.Server.WINDOW_ITEMS,
            PacketType.Play.Server.SET_PLAYER_INVENTORY, PacketType.Play.Server.SPAWN_ENTITY, PacketType.Play.Server.DESTROY_ENTITIES,
            PacketType.Play.Server.HELD_ITEM_CHANGE, PacketType.Play.Server.VEHICLE_MOVE);

    private static boolean isRiptide(com.github.retrooper.packetevents.protocol.item.ItemStack it) {
        return it != null && it.getType() == com.github.retrooper.packetevents.protocol.item.type.ItemTypes.TRIDENT
                && it.getEnchantmentLevel(com.github.retrooper.packetevents.protocol.item.enchantment.type.EnchantmentTypes.RIPTIDE) > 0;
    }

    private static boolean isLeatherBoots(com.github.retrooper.packetevents.protocol.item.ItemStack it) {
        return it != null && it.getType() == com.github.retrooper.packetevents.protocol.item.type.ItemTypes.LEATHER_BOOTS;
    }

    /** 移動模擬：玩家自己的屬性、效果、速度、重生 */
    private void trackMovement(PacketSendEvent event, PacketType.Play.Server type, PlayerData d) {
        switch (type) {
            case UPDATE_ATTRIBUTES -> {
                var w = new com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerUpdateAttributes(event);
                if (w.getEntityId() == d.entityId()) {
                    movementCheck.onAttributes(d, w, d.transaction().peekNextSeq());
                    event.getTasksAfterSend().add(() -> transactions.send(d));
                }
            }
            case ENTITY_EFFECT -> {
                var w = new com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityEffect(event);
                if (w.getEntityId() == d.entityId()) {
                    movementCheck.onEffect(d, w.getPotionType().getName().toString(), w.getEffectAmplifier(), true, d.transaction().peekNextSeq());
                    event.getTasksAfterSend().add(() -> transactions.send(d));
                }
            }
            case REMOVE_ENTITY_EFFECT -> {
                var w = new com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerRemoveEntityEffect(event);
                if (w.getEntityId() == d.entityId()) {
                    movementCheck.onEffect(d, w.getPotionType().getName().toString(), 0, false, d.transaction().peekNextSeq());
                    event.getTasksAfterSend().add(() -> transactions.send(d));
                }
            }
            case ENTITY_VELOCITY -> {
                var w = new com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityVelocity(event);
                if (w.getEntityId() != d.entityId() && w.getEntityId() == d.entities().ridingId()) {
                    if (d.entities().mountType(w.getEntityId()) != 0) {
                        // 模擬的坐騎（馬類、豬、快樂惡魂、駱駝、熾足獸）：客戶端收到就直接設定速度（lerpMotion），等 PING 確認才套用
                        var v = w.getVelocity();
                        movementCheck.onMountVelocity(d, v.getX(), v.getY(), v.getZ(), d.transaction().peekNextSeq());
                        event.getTasksAfterSend().add(() -> transactions.send(d));
                    } else {
                        // 船：下一個 tick 重新同步
                        movementCheck.onVehicleMoveSent(d);
                    }
                }
                if (w.getEntityId() == d.entityId()) {
                    var v = w.getVelocity();
                    movementCheck.onVelocity(d, v.getX(), v.getY(), v.getZ(), d.transaction().peekNextSeq());
                    event.getTasksAfterSend().add(() -> transactions.send(d));
                }
            }
            case EXPLOSION -> {
                var kb = new com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerExplosion(event).getKnockback();
                if (kb != null) {
                    movementCheck.onExplosionPush(d, kb.getX(), kb.getY(), kb.getZ(), d.transaction().peekNextSeq());
                    event.getTasksAfterSend().add(() -> transactions.send(d));
                }
            }
            case RESPAWN, JOIN_GAME -> movementCheck.onRespawn(d);
            case SET_SLOT -> {
                // 玩家背包（視窗 0）第 8 格是腳部裝備：皮革靴可以站在細雪上
                var w = new com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSetSlot(event);
                if (w.getWindowId() == 0 && w.getSlot() == 8) {
                    d.movement().sim.leatherBoots = isLeatherBoots(w.getItem());
                } else if (w.getWindowId() == 0 && w.getSlot() >= 36 && w.getSlot() <= 44) {
                    d.movement().riptideHotbar[w.getSlot() - 36] = isRiptide(w.getItem());
                } else if (w.getWindowId() == 0 && w.getSlot() == 45) {
                    d.movement().riptideOffhand = isRiptide(w.getItem());
                }
            }
            case WINDOW_ITEMS -> {
                var w = new com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerWindowItems(event);
                var items = w.getItems();
                if (w.getWindowId() == 0 && items.size() > 8) {
                    MovementState m = d.movement();
                    m.sim.leatherBoots = isLeatherBoots(items.get(8));
                    for (int i = 0; i < 9 && 36 + i < items.size(); i++) {
                        m.riptideHotbar[i] = isRiptide(items.get(36 + i));
                    }
                    if (items.size() > 45) {
                        m.riptideOffhand = isRiptide(items.get(45));
                    }
                }
            }
            case SET_PLAYER_INVENTORY -> {
                var w = new com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSetPlayerInventory(event);
                if (w.getSlot() == 36) {
                    d.movement().sim.leatherBoots = isLeatherBoots(w.getStack());
                } else if (w.getSlot() >= 0 && w.getSlot() < 9) {
                    d.movement().riptideHotbar[w.getSlot()] = isRiptide(w.getStack());
                } else if (w.getSlot() == 40) {
                    d.movement().riptideOffhand = isRiptide(w.getStack());
                }
            }
            case VEHICLE_MOVE -> movementCheck.onVehicleMoveSent(d);
            case HELD_ITEM_CHANGE -> {
                int slot = new com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerHeldItemChange(event).getSlot();
                if (slot >= 0 && slot < 9) {
                    d.movement().heldSlot = slot;
                }
            }
            case SPAWN_ENTITY -> {
                var w = new com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSpawnEntity(event);
                if (w.getEntityType() == com.github.retrooper.packetevents.protocol.entity.type.EntityTypes.FIREWORK_ROCKET) {
                    d.movement().rocketSpawned(w.getEntityId());
                }
            }
            case DESTROY_ENTITIES -> {
                MovementState m = d.movementOrNull();
                if (m == null) {
                    return;
                }
                boolean any = false;
                long seq = d.transaction().peekNextSeq();
                for (int id : new com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerDestroyEntities(event).getEntityIds()) {
                    any |= m.rocketRemoved(id, seq);
                }
                if (any) {
                    event.getTasksAfterSend().add(() -> transactions.send(d));
                }
            }
            case ENTITY_METADATA -> {
                var w = new com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityMetadata(event);
                if (w.getEntityId() != d.entityId()) {
                    // 綁在玩家身上的煙火（index 9 = 綁定的實體 ID）：鞘翅飛行時每 tick 推進
                    MovementState m = d.movementOrNull();
                    if (m != null && m.isRocket(w.getEntityId())) {
                        for (var e : w.getEntityMetadata()) {
                            if (e.getIndex() == 9 && e.getValue() instanceof java.util.Optional<?> o && o.isPresent() && o.get() instanceof Integer target
                                    && target == d.entityId()) {
                                m.rocketAttached(w.getEntityId(), d.transaction().peekNextSeq());
                                event.getTasksAfterSend().add(() -> transactions.send(d));
                            }
                        }
                    }
                    // 駱駝：姿勢變更（index 20，Long）；玩家坐的駱駝：衝刺旗標（index 19）
                    if (d.entities().mountType(w.getEntityId()) == 4) {
                        boolean ridden = w.getEntityId() == d.entities().ridingId();
                        for (var e : w.getEntityMetadata()) {
                            if (e.getIndex() == 20 && e.getValue() instanceof Long pose) {
                                d.entities().camelPose(w.getEntityId(), pose, System.nanoTime());
                            } else if (ridden && e.getIndex() == 19 && e.getValue() instanceof Boolean) {
                                movementCheck.onMountDash(d, d.transaction().peekNextSeq());
                                event.getTasksAfterSend().add(() -> transactions.send(d));
                            }
                        }
                    }
                    // 玩家坐的馬類：旗標（index 18，站立 = 32）
                    if (w.getEntityId() == d.entities().ridingId() && d.entities().mountType(w.getEntityId()) == 1) {
                        for (var e : w.getEntityMetadata()) {
                            if (e.getIndex() == 18 && e.getValue() instanceof Byte flags) {
                                movementCheck.onMountFlags(d, (flags & 32) != 0, d.transaction().peekNextSeq());
                                event.getTasksAfterSend().add(() -> transactions.send(d));
                            }
                        }
                    }
                    // 玩家坐的豬：加速時間（index 18）
                    if (w.getEntityId() == d.entities().ridingId()
                            && (d.entities().mountType(w.getEntityId()) == 2 || d.entities().mountType(w.getEntityId()) == 5)) {
                        for (var e : w.getEntityMetadata()) {
                            if (e.getIndex() == 18 && e.getValue() instanceof Integer total) {
                                movementCheck.onMountBoost(d, total, d.transaction().peekNextSeq());
                                event.getTasksAfterSend().add(() -> transactions.send(d));
                            }
                        }
                    }
                    return;
                }
                // 客戶端會套用伺服器送來的自己的游泳旗標與姿勢（覆蓋自己算的），要等它處理完才生效
                int swimming = -1, fallFlying = -1, pose = -1;
                for (var e : w.getEntityMetadata()) {
                    if (e.getIndex() == 0 && e.getValue() instanceof Byte b) {
                        swimming = (b & 0x10) != 0 ? 1 : 0;
                        fallFlying = (b & 0x80) != 0 ? 1 : 0;
                    } else if (e.getIndex() == 6 && e.getValue() instanceof com.github.retrooper.packetevents.protocol.entity.pose.EntityPose ep) {
                        pose = switch (ep) {
                            case STANDING -> clre20.zeroSentinel.sim.PlayerSim.POSE_STANDING;
                            case CROUCHING -> clre20.zeroSentinel.sim.PlayerSim.POSE_CROUCHING;
                            case SWIMMING -> clre20.zeroSentinel.sim.PlayerSim.POSE_SWIMMING;
                            case FALL_FLYING -> clre20.zeroSentinel.sim.PlayerSim.POSE_FALL_FLYING;
                            default -> 3;
                        };
                    }
                }
                if (swimming >= 0 || pose >= 0) {
                    movementCheck.onSelfMetadata(d, swimming, fallFlying, pose, d.transaction().peekNextSeq());
                    event.getTasksAfterSend().add(() -> transactions.send(d));
                }
            }
            default -> {
            }
        }
    }

    private static final java.util.Set<PacketTypeCommon> WORLD_PACKETS = java.util.Set.of(
            PacketType.Play.Server.CHUNK_DATA,
            PacketType.Play.Server.UNLOAD_CHUNK,
            PacketType.Play.Server.BLOCK_CHANGE,
            PacketType.Play.Server.MULTI_BLOCK_CHANGE,
            PacketType.Play.Server.ACKNOWLEDGE_BLOCK_CHANGES,
            PacketType.Play.Server.RESPAWN,
            PacketType.Play.Server.JOIN_GAME);

    /** 世界副本（只在該玩家的 netty 執行緒）：區塊載入 / 卸載、方塊變更、重生換維度 */
    private void trackWorld(PacketSendEvent event, PacketType.Play.Server type, PlayerData d) {
        var world = d.world(plugin.getConfigManager().getWorldMaxChunks());
        switch (type) {
            case CHUNK_DATA -> {
                var column = new com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerChunkData(event).getColumn();
                world.load(column.getX(), column.getZ(), column.getChunks(), event.getUser().getMinWorldHeight());
            }
            case UNLOAD_CHUNK -> {
                var w = new com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerUnloadChunk(event);
                world.unload(w.getChunkX(), w.getChunkZ());
            }
            case BLOCK_CHANGE -> {
                var w = new com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerBlockChange(event);
                var p = w.getBlockPosition();
                world.set(p.getX(), p.getY(), p.getZ(), w.getBlockId());
            }
            case MULTI_BLOCK_CHANGE -> {
                for (var b : new com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerMultiBlockChange(event).getBlocks()) {
                    world.set(b.getX(), b.getY(), b.getZ(), b.getBlockId());
                }
            }
            case ACKNOWLEDGE_BLOCK_CHANGES -> world.acknowledge(
                    new com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerAcknowledgeBlockChanges(event).getSequence());
            case RESPAWN, JOIN_GAME -> world.clear();
            default -> {
                // 不會到這裡
            }
        }
    }

    /** 玩家挖 / 放方塊：客戶端會先預測，記下未確認的位置（世界副本） */
    private void predictBlocks(PacketReceiveEvent event, PacketType.Play.Client client, PlayerData d, Object buf, int readerIndex) {
        var c = plugin.getConfigManager();
        if (!c.isWorldEnabled() || !clre20.zeroSentinel.world.BlockShapes.loaded()) {
            return;
        }
        var world = d.world(c.getWorldMaxChunks());
        if (client == PacketType.Play.Client.PLAYER_DIGGING) {
            var w = new com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientPlayerDigging(event);
            var a = w.getAction();
            if (a == com.github.retrooper.packetevents.protocol.player.DiggingAction.START_DIGGING
                    || a == com.github.retrooper.packetevents.protocol.player.DiggingAction.FINISHED_DIGGING) {
                var p = w.getBlockPosition();
                world.predict(p.getX(), p.getY(), p.getZ(), w.getSequence());
            }
        } else {
            var w = new com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientPlayerBlockPlacement(event);
            var p = w.getBlockPosition();
            var f = w.getFace();
            world.predict(p.getX(), p.getY(), p.getZ(), w.getSequence());
            if (f != null) {
                world.predict(p.getX() + f.getModX(), p.getY() + f.getModY(), p.getZ() + f.getModZ(), w.getSequence());
            }
        }
        ByteBufHelper.readerIndex(buf, readerIndex);
    }

    private static final java.util.Set<PacketTypeCommon> ENTITY_PACKETS = java.util.Set.of(
            PacketType.Play.Server.SPAWN_ENTITY,
            PacketType.Play.Server.ENTITY_RELATIVE_MOVE,
            PacketType.Play.Server.ENTITY_RELATIVE_MOVE_AND_ROTATION,
            PacketType.Play.Server.ENTITY_TELEPORT,
            PacketType.Play.Server.ENTITY_POSITION_SYNC,
            PacketType.Play.Server.DESTROY_ENTITIES,
            PacketType.Play.Server.SET_PASSENGERS,
            PacketType.Play.Server.UPDATE_ATTRIBUTES,
            PacketType.Play.Server.RESPAWN,
            PacketType.Play.Server.JOIN_GAME);

    private static final String ATTR_SCALE = "minecraft:scale";
    private static final String ATTR_REACH = "minecraft:entity_interaction_range";

    /**
     * 相對移動。26.3 起可能是「分段位移」：每一段都是客戶端會經過的位置（例如跳躍的弧線），逐段記錄；
     * 只記起點與終點會漏掉中間較高 / 較遠的位置。
     */
    private static void moveRelative(clre20.zeroSentinel.check.reach.EntityTracker tracker, int id,
                                     com.github.retrooper.packetevents.protocol.vector.vecdelta.VecDelta delta,
                                     double dx, double dy, double dz, long now) {
        if (delta instanceof com.github.retrooper.packetevents.protocol.vector.vecdelta.SteppedVecDelta stepped
                && stepped.getStepCount() > 0) {
            for (var step : stepped.steps()) {
                tracker.moveRelative(id, step.dx(), step.dy(), step.dz(), now);
            }
        } else {
            tracker.moveRelative(id, dx, dy, dz, now);
        }
    }

    /** 追蹤客戶端看得到的實體（只在該玩家的 netty 執行緒） */
    private void trackEntity(PacketSendEvent event, PacketType.Play.Server type, PlayerData d) {
        var tracker = d.entities();
        long now = System.nanoTime();
        switch (type) {
            case VEHICLE_MOVE -> movementCheck.onVehicleMoveSent(d);
            case HELD_ITEM_CHANGE -> {
                int slot = new com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerHeldItemChange(event).getSlot();
                if (slot >= 0 && slot < 9) {
                    d.movement().heldSlot = slot;
                }
            }
            case SPAWN_ENTITY -> {
                var w = new com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSpawnEntity(event);
                var pos = w.getPosition();
                tracker.spawn(w.getEntityId(), w.getEntityType().getName().toString(), pos.getX(), pos.getY(), pos.getZ(), now);
            }
            case ENTITY_RELATIVE_MOVE -> {
                var w = new com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityRelativeMove(event);
                moveRelative(tracker, w.getEntityId(), w.getDelta(), w.getDeltaX(), w.getDeltaY(), w.getDeltaZ(), now);
            }
            case ENTITY_RELATIVE_MOVE_AND_ROTATION -> {
                var w = new com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityRelativeMoveAndRotation(event);
                moveRelative(tracker, w.getEntityId(), w.getDelta(), w.getDeltaX(), w.getDeltaY(), w.getDeltaZ(), now);
            }
            case ENTITY_TELEPORT -> {
                var w = new com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityTeleport(event);
                var pos = w.getPosition();
                var f = w.getRelativeFlags();
                tracker.teleport(w.getEntityId(), pos.getX(), pos.getY(), pos.getZ(),
                        f.has(com.github.retrooper.packetevents.protocol.teleport.RelativeFlag.X),
                        f.has(com.github.retrooper.packetevents.protocol.teleport.RelativeFlag.Y),
                        f.has(com.github.retrooper.packetevents.protocol.teleport.RelativeFlag.Z), now);
            }
            case ENTITY_POSITION_SYNC -> {
                var w = new com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityPositionSync(event);
                var path = w.getPosition();
                if (path instanceof com.github.retrooper.packetevents.protocol.vector.positionpath.SteppedPositionPath stepped) {
                    // 26.3：分段路徑，每一段都是客戶端可能看到的位置
                    for (var step : stepped.getSteps()) {
                        tracker.moveAbsolute(w.getId(), step.x(), step.y(), step.z(), now);
                    }
                } else if (path != null) {
                    var pos = path.getEndPosition();
                    tracker.moveAbsolute(w.getId(), pos.getX(), pos.getY(), pos.getZ(), now);
                } else {
                    var pos = w.getValues().getPosition();
                    tracker.moveAbsolute(w.getId(), pos.getX(), pos.getY(), pos.getZ(), now);
                }
            }
            case DESTROY_ENTITIES -> {
                for (int id : new com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerDestroyEntities(event).getEntityIds()) {
                    tracker.remove(id);
                }
            }
            case SET_PASSENGERS -> {
                var w = new com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSetPassengers(event);
                tracker.passengers(w.getEntityId(), w.getPassengers());
            }
            case UPDATE_ATTRIBUTES -> {
                var w = new com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerUpdateAttributes(event);
                boolean self = w.getEntityId() == d.entityId();
                for (var prop : w.getProperties()) {
                    String key = prop.getAttribute().getName().toString();
                    boolean plain = prop.getModifiers().isEmpty();
                    if (self && ATTR_REACH.equals(key)) {
                        tracker.setCustomReach(!plain || Math.abs(prop.getValue() - 3.0) > 1e-6);
                    } else if (!self && ATTR_SCALE.equals(key)) {
                        tracker.scale(w.getEntityId(), plain ? prop.getValue() : Double.NaN);
                    } else if (!self) {
                        int which = switch (key) {
                            case "minecraft:movement_speed" -> 0;
                            case "minecraft:jump_strength" -> 1;
                            case "minecraft:gravity" -> 2;
                            case "minecraft:flying_speed" -> 3;
                            case "minecraft:step_height" -> 4;
                            default -> -1;
                        };
                        if (which >= 0) {
                            tracker.horseAttribute(w.getEntityId(), which, MovementCheck.attributeValue(prop, "minecraft:suffocating"));
                        }
                    }
                }
            }
            case RESPAWN, JOIN_GAME -> tracker.clear();
            default -> {
                // 不會到這裡
            }
        }
    }
}
