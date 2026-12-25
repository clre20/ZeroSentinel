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

    /** 26.1（協議 775）起才模擬 */
    private static final int MIN_PROTOCOL = 775;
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
                var a = new com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientEntityAction(event).getAction();
                switch (a) {
                    case START_SPRINTING -> m.sprinting = true;
                    case STOP_SPRINTING -> m.sprinting = false;
                    case START_FLYING_WITH_ELYTRA -> m.fallFlying = true;
                    default -> {
                    }
                }
            }
            case PLAYER_POSITION, PLAYER_POSITION_AND_ROTATION, PLAYER_ROTATION, PLAYER_FLYING -> {
                var w = new com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientPlayerFlying(event);
                if (w.hasPositionChanged()) {
                    var loc = w.getLocation();
                    m.hasPos = true;
                    m.rx = loc.getX();
                    m.ry = loc.getY();
                    m.rz = loc.getZ();
                }
                if (w.hasRotationChanged()) {
                    m.input.yaw = w.getLocation().getYaw();
                }
                m.clientOnGround = w.isOnGround();
            }
            case TELEPORT_CONFIRM -> {
                int id = new com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientTeleportConfirm(event).getTeleportId();
                if (id == m.lastTeleportId) {
                    m.teleportsPending = 0;
                }
                m.teleportConfirmed = true;
            }
            case USE_ITEM -> m.itemUseTicks = 200;
            case HELD_ITEM_CHANGE -> m.itemUseTicks = Math.min(m.itemUseTicks, 2);
            case PLAYER_DIGGING -> {
                var a = new com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientPlayerDigging(event).getAction();
                if (a == com.github.retrooper.packetevents.protocol.player.DiggingAction.RELEASE_USE_ITEM) {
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
        if (m.exemptTicks > 0) {
            m.exemptTicks--;
            skip(m, MovementState.REASONS[m.exemptReason]);
            return;
        }
        if (m.velocityPending) {
            m.velocityPending = false;
            skip(m, "velocity");
            return;
        }
        if (now < d.exemptUntilNanos() || m.teleportsPending > 0 || m.teleportConfirmed) {
            m.teleportConfirmed = false;
            skip(m, "teleport");
            return;
        }
        if (d.transaction().mayCreative() || m.clientFlying) {
            skip(m, m.clientFlying ? "flying" : "creative");
            return;
        }
        var tracker = d.entities();
        if (tracker.riding()) {
            skip(m, "riding");
            return;
        }
        if (m.fallFlying) {
            if (m.clientOnGround) {
                m.fallFlying = false;
            }
            skip(m, "elytra");
            return;
        }
        if (!m.synced) {
            MovementEngine.skip(m, "not-synced");
            return;
        }
        PlayerSim s = m.sim;
        boolean near = tracker.anyNear(s.x, s.y, s.z, 1.5);
        double off = MovementEngine.simulate(m, world::get, near);
        if (off >= 1.0E-3 && plugin.getConfigManager().isMovementDebug() && d.movementDebugAllowed(System.nanoTime())) {
            plugin.getLogger().info("[移動除錯] " + d.name() + " " + m.lastBig);
            if (off >= 0.05) {
                // 除錯：偏差大時自動錄製（含之前 10 秒與世界快照），供離線重跑
                java.util.UUID uuid = d.uuid();
                clre20.zeroSentinel.util.Sync.run(plugin, () -> plugin.getRecordingManager().startManual(uuid, 5));
            }
        }
    }

    private static void skip(MovementState m, String reason) {
        MovementEngine.skip(m, reason);
    }

    // ---------------- 伺服器 → 客戶端（玩家自己） ----------------

    /** 自己的屬性變更：之後幾個 tick 不判定（客戶端何時套用不確定），並更新模擬用的屬性 */
    void onAttributes(PlayerData d, com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerUpdateAttributes w) {
        MovementState m = d.movement();
        PlayerSim s = m.sim;
        boolean changed = false;
        for (var prop : w.getProperties()) {
            String key = prop.getAttribute().getName().toString();
            double value = attributeValue(prop, key.equals("minecraft:movement_speed"));
            switch (key) {
                case "minecraft:movement_speed" -> changed |= set(s, 0, value);
                case "minecraft:jump_strength" -> changed |= set(s, 1, value);
                case "minecraft:gravity" -> changed |= set(s, 2, value);
                case "minecraft:step_height" -> changed |= set(s, 3, value);
                case "minecraft:sneaking_speed" -> changed |= set(s, 4, value);
                case "minecraft:friction_modifier" -> changed |= set(s, 5, value);
                case "minecraft:air_drag_modifier" -> changed |= set(s, 6, value);
                case "minecraft:scale" -> changed |= set(s, 7, value);
                case "minecraft:movement_efficiency" -> changed |= set(s, 8, value);
                default -> {
                }
            }
        }
        if (changed) {
            m.exemptTicks = Math.max(m.exemptTicks, 20);
            m.exemptReason = MovementState.reason("attributes");
        }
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
            default -> s.movementEfficiency;
        };
        if (old == v) {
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
            default -> s.movementEfficiency = (float) v;
        }
        return true;
    }

    /** 原版 AttributeInstance.calculateValue（去掉疾跑修正，模擬時自己乘） */
    private static double attributeValue(com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerUpdateAttributes.Property prop,
                                         boolean skipSprint) {
        double base = prop.getValue();
        double add = 0;
        for (var mod : prop.getModifiers()) {
            if (mod.getOperation() == com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerUpdateAttributes.PropertyModifier.Operation.ADDITION) {
                add += mod.getAmount();
            }
        }
        double v = base + add;
        double result = v;
        for (var mod : prop.getModifiers()) {
            if (mod.getOperation() == com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerUpdateAttributes.PropertyModifier.Operation.MULTIPLY_BASE) {
                result += v * mod.getAmount();
            }
        }
        for (var mod : prop.getModifiers()) {
            if (mod.getOperation() == com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerUpdateAttributes.PropertyModifier.Operation.MULTIPLY_TOTAL) {
                if (skipSprint && mod.getName().toString().equals("minecraft:sprinting")) {
                    continue;
                }
                result *= 1.0 + mod.getAmount();
            }
        }
        return result;
    }

    /** 自己的效果變更 */
    void onEffect(PlayerData d, String effect, int amplifier, boolean add) {
        MovementState m = d.movement();
        PlayerSim s = m.sim;
        switch (effect) {
            case "minecraft:jump_boost" -> s.jumpBoostAmplifier = add ? amplifier : -1;
            case "minecraft:slow_falling" -> s.slowFalling = add;
            case "minecraft:levitation" -> s.levitationAmplifier = add ? amplifier : -1;
            default -> {
                return;
            }
        }
        m.exemptTicks = Math.max(m.exemptTicks, 20);
        m.exemptReason = MovementState.reason("effects");
    }

    /** 自己被設定速度（擊退、爆炸等）：2d 之前先不判定 */
    void onVelocity(PlayerData d) {
        d.movement().velocityPending = true;
        MovementState m = d.movement();
        m.exemptTicks = Math.max(m.exemptTicks, 10);
        m.exemptReason = MovementState.reason("velocity");
    }

    void onTeleport(PlayerData d, int teleportId) {
        MovementState m = d.movement();
        m.teleportsPending = 1;
        m.lastTeleportId = teleportId;
    }

    void onRespawn(PlayerData d) {
        MovementState m = d.movement();
        m.synced = false;
        m.fallFlying = false;
        m.clientFlying = false;
        m.sprinting = false;
    }
}
