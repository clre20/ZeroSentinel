package clre20.zeroSentinel.check;

import clre20.zeroSentinel.record.RecordEntry;
import clre20.zeroSentinel.record.RecordingReader;
import clre20.zeroSentinel.sim.BlockSource;
import clre20.zeroSentinel.world.WorldSnapshot;
import com.github.retrooper.packetevents.protocol.ConnectionState;
import com.github.retrooper.packetevents.protocol.PacketSide;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.packettype.PacketTypeCommon;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;

import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.function.Consumer;

/** 用錄製檔（含世界快照）重跑移動模擬（測試 / 分析用） */
final class MovementReplay {

    private MovementReplay() {
    }

    static int varint(ByteBuffer b) {
        int v = 0, s = 0;
        byte x;
        do {
            x = b.get();
            v |= (x & 0x7F) << s;
            s += 7;
        } while ((x & 0x80) != 0 && s < 35);
        return v;
    }

    private static final String[] ATTRIBUTES = {"air_drag_modifier", "armor", "armor_toughness", "attack_damage", "attack_knockback",
            "attack_speed", "below_name_distance", "block_break_speed", "block_interaction_range", "bounciness", "burning_time",
            "camera_distance", "explosion_knockback_resistance", "entity_interaction_range", "fall_damage_multiplier", "flying_speed",
            "follow_range", "friction_modifier", "gravity", "jump_strength", "knockback_resistance", "luck", "max_absorption", "max_health",
            "mining_efficiency", "movement_efficiency", "movement_speed", "name_tag_distance", "oxygen_bonus", "safe_fall_distance", "scale",
            "sneaking_speed", "spawn_reinforcements", "step_height", "submerged_mining_speed", "sweeping_damage_ratio", "tempt_range",
            "water_movement_efficiency", "waypoint_transmit_range", "waypoint_receive_range"};

    /** 解析 UPDATE_ATTRIBUTES（26.3 格式）成套用到模擬的動作 */
    /** 錄製檔沒有記錄玩家自己的實體 ID：以第一個「移動速度基礎值 0.1」的屬性封包判斷（測試環境只有一位玩家） */
    static int selfId = -1;

    static java.util.function.Consumer<clre20.zeroSentinel.sim.PlayerSim> parseAttributes(ByteBuffer b) {
        int eid = varint(b);
        int n = varint(b);
        java.util.List<java.util.function.Consumer<clre20.zeroSentinel.sim.PlayerSim>> acts = new java.util.ArrayList<>();
        for (int i = 0; i < n; i++) {
            int id = varint(b);
            double base = b.getDouble();
            int mc = varint(b);
            double add = 0, mulBase = 0, mulTotal = 1;
            String name = id >= 0 && id < ATTRIBUTES.length ? ATTRIBUTES[id] : "?";
            for (int k = 0; k < mc; k++) {
                byte[] str = new byte[varint(b)];
                b.get(str);
                String mid = new String(str, java.nio.charset.StandardCharsets.UTF_8);
                double amount = b.getDouble();
                int op = varint(b);
                if (op == 0) {
                    add += amount;
                } else if (op == 1) {
                    mulBase += amount;
                } else if (!(name.equals("movement_speed") && mid.equals("minecraft:sprinting"))) {
                    mulTotal *= 1.0 + amount;
                }
            }
            double v = base + add;
            double value = (v + v * mulBase) * mulTotal;
            if (selfId < 0 && name.equals("movement_speed") && base == 0.10000000149011612) {
                selfId = eid;
            }
            if (System.getProperty("zs.attrdebug") != null) {
                System.out.println("[attr] " + id + " " + name + " base " + base + " -> " + value + " mods " + mc);
            }
            switch (name) {
                case "movement_speed" -> acts.add(s -> s.movementSpeed = value);
                case "jump_strength" -> acts.add(s -> s.jumpStrength = value);
                case "gravity" -> acts.add(s -> s.gravity = value);
                case "step_height" -> acts.add(s -> s.stepHeight = (float) value);
                case "sneaking_speed" -> acts.add(s -> s.sneakingSpeed = (float) value);
                case "friction_modifier" -> acts.add(s -> s.frictionModifier = (float) value);
                case "air_drag_modifier" -> acts.add(s -> s.airDragModifier = (float) value);
                case "scale" -> acts.add(s -> s.scale = value);
                case "movement_efficiency" -> acts.add(s -> s.movementEfficiency = (float) value);
                case "water_movement_efficiency" -> acts.add(s -> s.waterMovementEfficiency = (float) value);
                case "bounciness" -> acts.add(s -> s.bounciness = value);
                default -> {
                }
            }
        }
        if (acts.isEmpty() || eid != selfId) {
            return null;
        }
        return s -> acts.forEach(a -> a.accept(s));
    }

    /** 解析 ENTITY_METADATA 的旗標（index 0）與姿勢（index 6）；回傳 {游泳 -1/0/1, 姿勢 -1/0/1/2/3} 或 null */
    static int[] parseMeta(ByteBuffer b) {
        if (varint(b) != selfId) {
            return null;
        }
        int swim = -1, pose = -1;
        while (b.hasRemaining()) {
            int index = b.get() & 0xFF;
            if (index == 0xFF) {
                break;
            }
            int type = varint(b);
            if (type == 0) {
                byte v = b.get();
                if (index == 0) {
                    swim = ((v & 0x10) != 0 ? 1 : 0) | ((v & 0x80) != 0 ? 2 : 0);
                }
            } else if (type == 1 || type == 19) {
                varint(b);
            } else if (type == 3) {
                b.getFloat();
            } else if (type == 8) {
                b.get();
            } else if (type == 20) {
                int p = varint(b);
                if (index == 6) {
                    pose = p == 0 ? 0 : p == 5 ? 1 : p == 3 ? 2 : p == 1 ? 3 : 4;
                }
            } else {
                break;
            }
        }
        return swim >= 0 || pose >= 0 ? new int[]{swim, pose} : null;
    }

    /**
     * @param onTick 每個 tick 結束後回呼（偏差，NaN = 不判定），可為 null
     * @return 狀態（統計在裡面）；錄製檔沒有世界快照時回傳 null
     */
    static MovementState replay(Path file, Consumer<double[]> onTick) throws Exception {
        WorldSnapshot.Decoded world = null;
        // 先找快照（錄製檔裡快照在之前 10 秒的紀錄之後）
        try (RecordingReader r = new RecordingReader(file)) {
            RecordEntry e;
            while ((e = r.next()) != null) {
                if (e.direction() == RecordEntry.META && e.packetId() == RecordEntry.META_WORLD_SNAPSHOT) {
                    world = WorldSnapshot.decode(e.payload());
                    break;
                }
            }
        }
        if (world == null) {
            return null;
        }
        WorldSnapshot.Decoded w = world;
        BlockSource src = w::get;
        MovementState m = new MovementState();
        selfId = -1;
        try (RecordingReader r = new RecordingReader(file)) {
            ClientVersion cv = ClientVersion.getById(r.header().clientProtocol());
            int teleportPending = 0;
            // 伺服器送來的自己的游泳 / 姿勢：等之後的 PING 被回應才套用（測試環境只有一位玩家，不分實體 ID）
            java.util.ArrayList<int[]> pendingMeta = new java.util.ArrayList<>();
            java.util.ArrayList<java.util.function.Consumer<clre20.zeroSentinel.sim.PlayerSim>> pendingAttr = new java.util.ArrayList<>();
            java.util.ArrayList<Integer> pendingAttrPing = new java.util.ArrayList<>();
            boolean teleportConfirmed = false;
            RecordEntry e;
            while ((e = r.next()) != null) {
                if (e.payload() == null || e.direction() == RecordEntry.META) {
                    continue;
                }
                boolean c2s = e.direction() == RecordEntry.CLIENT_TO_SERVER;
                PacketTypeCommon t = PacketType.getById(c2s ? PacketSide.CLIENT : PacketSide.SERVER, ConnectionState.PLAY, cv, e.packetId());
                ByteBuffer b = ByteBuffer.wrap(e.payload());
                if (!c2s) {
                    if (t == PacketType.Play.Server.ENTITY_METADATA) {
                        int[] meta = parseMeta(b);
                        if (meta != null) {
                            pendingMeta.add(new int[]{meta[0], meta[1], Integer.MIN_VALUE});
                        }
                        continue;
                    }
                    if (t == PacketType.Play.Server.UPDATE_ATTRIBUTES) {
                        java.util.function.Consumer<clre20.zeroSentinel.sim.PlayerSim> a = parseAttributes(b);
                        if (a != null) {
                            pendingAttr.add(a);
                            pendingAttrPing.add(Integer.MIN_VALUE);
                        }
                        continue;
                    }
                    if (t == PacketType.Play.Server.PING) {
                        for (int i = 0; i < pendingAttrPing.size(); i++) {
                            if (pendingAttrPing.get(i) == Integer.MIN_VALUE) {
                                pendingAttrPing.set(i, b.getInt(0));
                            }
                        }
                        int id = b.getInt();
                        for (int[] pm : pendingMeta) {
                            if (pm[2] == Integer.MIN_VALUE) {
                                pm[2] = id;
                            }
                        }
                        continue;
                    }
                    if (t == PacketType.Play.Server.PLAYER_POSITION_AND_LOOK) {
                        teleportPending++;
                        // 26.3：id、位置、速度、yaw、pitch、相對旗標
                        m.lastTeleportId = varint(b);
                        m.tpX = b.getDouble();
                        m.tpY = b.getDouble();
                        m.tpZ = b.getDouble();
                        m.tpDX = b.getDouble();
                        m.tpDY = b.getDouble();
                        m.tpDZ = b.getDouble();
                        m.tpYaw = b.getFloat();
                        m.tpPitch = b.getFloat();
                        m.tpRelative = b.getInt();
                    } else if (t == PacketType.Play.Server.ENTITY_VELOCITY || t == PacketType.Play.Server.EXPLOSION) {
                        m.velocityPending = true;
                    }
                    continue;
                }
                if (t == PacketType.Play.Client.PONG) {
                    int id = b.getInt();
                    int lastA = pendingAttrPing.lastIndexOf(id);
                    for (int i = 0; i <= lastA; i++) {
                        pendingAttr.remove(0).accept(m.sim);
                        pendingAttrPing.remove(0);
                    }
                    int last = -1;
                    for (int i = 0; i < pendingMeta.size(); i++) {
                        if (pendingMeta.get(i)[2] == id) {
                            last = i;
                        }
                    }
                    for (int i = 0; i <= last; i++) {
                        int[] pm = pendingMeta.get(0);
                        pendingMeta.remove(0);
                        if (pm[0] >= 0) {
                            m.sim.swimming = (pm[0] & 1) == 1;
                            m.sim.fallFlying = (pm[0] & 2) == 2;
                        }
                        if (pm[1] >= 0 && pm[1] <= 3) {
                            m.sim.pose = pm[1];
                        }
                    }
                } else if (t == PacketType.Play.Client.PLAYER_INPUT) {
                    int f = b.get() & 0xFF;
                    m.input.forward = (f & 1) != 0;
                    m.input.backward = (f & 2) != 0;
                    m.input.left = (f & 4) != 0;
                    m.input.right = (f & 8) != 0;
                    m.input.jump = (f & 16) != 0;
                    m.input.shift = (f & 32) != 0;
                    m.input.sprint = (f & 64) != 0;
                } else if (t == PacketType.Play.Client.ENTITY_ACTION) {
                    varint(b);
                    int action = varint(b);
                    if (action == 1) {
                        m.sprinting = true;
                    } else if (action == 6) {
                        m.sim.fallFlying = true;
                    } else if (action == 2) {
                        m.sprinting = false;
                    }
                } else if (t == PacketType.Play.Client.TELEPORT_CONFIRM) {
                    int id = varint(b);
                    teleportPending = Math.max(0, teleportPending - 1);
                    if (id == m.lastTeleportId && System.getProperty("zs.oldtp") == null) {
                        teleportPending = 0;
                        if (MovementEngine.applyTeleport(m)) {
                            continue;
                        }
                    }
                    teleportConfirmed = true;
                } else if (t == PacketType.Play.Client.PLAYER_POSITION || t == PacketType.Play.Client.PLAYER_POSITION_AND_ROTATION) {
                    m.hasPos = true;
                    m.rx = b.getDouble();
                    m.ry = b.getDouble();
                    m.rz = b.getDouble();
                    if (t == PacketType.Play.Client.PLAYER_POSITION_AND_ROTATION) {
                        m.input.yaw = b.getFloat();
                        m.input.pitch = b.getFloat();
                    }
                    m.clientOnGround = (b.get() & 1) != 0;
                } else if (t == PacketType.Play.Client.PLAYER_ROTATION) {
                    m.input.yaw = b.getFloat();
                    m.input.pitch = b.getFloat();
                    m.clientOnGround = (b.get() & 1) != 0;
                } else if (t == PacketType.Play.Client.PLAYER_FLYING) {
                    m.clientOnGround = (b.get() & 1) != 0;
                } else if (t == PacketType.Play.Client.USE_ITEM) {
                    m.itemUseTicks = 200;
                } else if (t == PacketType.Play.Client.CLIENT_TICK_END) {
                    double off = Double.NaN;
                    if (teleportPending > 0 || teleportConfirmed || m.velocityPending) {
                        teleportConfirmed = false;
                        m.velocityPending = false;
                        MovementEngine.skip(m, "teleport");
                    } else if (!m.synced) {
                        MovementEngine.skip(m, "not-synced");
                    } else {
                        double ts = e.timeMicros() / 1e6;
                        String w2 = System.getProperty("zs.window");
                        if (w2 != null) {
                            double a = Double.parseDouble(w2.split("-")[0]), bb = Double.parseDouble(w2.split("-")[1]);
                            clre20.zeroSentinel.sim.PlayerSim.trace = ts >= a && ts <= bb;
                            if (clre20.zeroSentinel.sim.PlayerSim.trace) {
                                System.out.printf("[trace] ---- t=%.3f keys %s%s%s%s%s%s sprint %s yaw %.2f reported %s (%.5f,%.5f,%.5f) vel(%.5f,%.5f,%.5f)%n", ts,
                                        m.input.forward ? "W" : "", m.input.left ? "A" : "", m.input.backward ? "S" : "", m.input.right ? "D" : "",
                                        m.input.jump ? "J" : "", m.input.shift ? "Sh" : "", m.sprinting, m.input.yaw, m.hasPos, m.rx, m.ry, m.rz,
                                        m.sim.vx, m.sim.vy, m.sim.vz);
                            }
                        }
                        off = MovementEngine.simulate(m, src, false);
                    }
                    if (onTick != null) {
                        onTick.accept(new double[]{e.timeMicros() / 1e6, off, m.sim.x, m.sim.y, m.sim.z,
                                m.sim.vx, m.sim.vy, m.sim.vz, m.hasPos ? m.rx : Double.NaN, m.ry, m.rz,
                                m.sim.inWater ? 1 : 0, m.sim.waterHeight, m.sim.onGround ? 1 : 0, m.sim.swimming ? 1 : 0, m.sim.pose,
                                m.input.yaw, m.input.pitch});
                    }
                    MovementEngine.endTick(m);
                }
            }
        }
        return m;
    }
}
