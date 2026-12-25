package clre20.zeroSentinel.check.reach;

import clre20.zeroSentinel.record.RecordEntry;
import clre20.zeroSentinel.record.RecordingReader;
import com.github.retrooper.packetevents.protocol.ConnectionState;
import com.github.retrooper.packetevents.protocol.PacketSide;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.packettype.PacketTypeCommon;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;

import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 以錄製檔重現 Reach 判定（26.3 / 協議 777 的封包格式，手動解碼必要欄位）。
 * 與插件使用同一個 {@link EntityTracker}。
 */
final class ReachReplay {

    record Attack(double timeSec, int target, double distance) {
    }

    /** 26.3 實體種類 ID → 名稱（由原版伺服器 --reports 產生的 registries.json） */
    static final Map<Integer, String> ENTITY_TYPES = new HashMap<>();

    static {
        try (var in = ReachReplay.class.getResourceAsStream("/entity_types_777.txt")) {
            for (String line : new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8).split("\n")) {
                String[] f = line.trim().split(" ");
                if (f.length == 2) {
                    ENTITY_TYPES.put(Integer.parseInt(f[0]), f[1]);
                }
            }
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** 分析用：-Dzs.bootstrap=true 時，錄製前就存在的實體在第一次收到絕對位置時補上（當成玩家大小） */
    static final boolean BOOTSTRAP = Boolean.getBoolean("zs.bootstrap");
    static final java.util.Map<String, Integer> REASONS = new java.util.concurrent.ConcurrentHashMap<>();
    static final double EYE_LOW = 0.4;
    static final double EYE_HIGH = 1.62;
    static final long TELEPORT_GRACE_NANOS = 2_000_000_000L;

    /** extraReach：模擬作弊時把玩家位置往後推（遠離目標）的距離，0 = 原樣 */
    static List<Attack> replay(Path file, double expand, double pushBack) throws Exception {
        return replay(file, expand, pushBack, null, 0.1);
    }

    /** hitStats：[0] Hitboxes 可判定次數、[1] 沒打中次數；hitExpand：Hitboxes 碰撞箱放寬 */
    static List<Attack> replay(Path file, double expand, double pushBack, int[] hitStats, double hitExpand) throws Exception {
        List<Attack> out = new ArrayList<>();
        try (RecordingReader r = new RecordingReader(file)) {
            if (r.header().bedrock() || r.header().clientProtocol() < 768) {
                return null;
            }
            EntityTracker tracker = new EntityTracker();
            Map<Integer, Long> pings = new HashMap<>();
            long floor = Long.MIN_VALUE;
            boolean hasPos = false;
            double px = 0, py = 0, pz = 0;
            long lastTeleport = Long.MIN_VALUE / 2;
            CombatState cs = new CombatState();
            RecordEntry e;
            while ((e = r.next()) != null) {
                long t = 1_000_000_000_000L + e.timeMicros() * 1000L;
                byte[] p = e.payload();
                if (p == null) {
                    continue;
                }
                boolean c2s = e.direction() == RecordEntry.CLIENT_TO_SERVER;
                PacketTypeCommon type = PacketType.getById(c2s ? PacketSide.CLIENT : PacketSide.SERVER,
                        ConnectionState.PLAY, ClientVersion.V_26_3, e.packetId());
                ByteBuffer b = ByteBuffer.wrap(p);
                try {
                    if (!c2s) {
                        if (type == PacketType.Play.Server.PING) {
                            pings.put(b.getInt(), t);
                        } else if (type == PacketType.Play.Server.SPAWN_ENTITY) {
                            int id = varint(b);
                            b.position(b.position() + 16);
                            int typeId = varint(b);
                            String key = ENTITY_TYPES.get(typeId);
                            tracker.spawn(id, key, b.getDouble(), b.getDouble(), b.getDouble(), t);
                        } else if (type == PacketType.Play.Server.ENTITY_RELATIVE_MOVE
                                || type == PacketType.Play.Server.ENTITY_RELATIVE_MOVE_AND_ROTATION) {
                            // 26.3：varint 段數（0 = 一段，3 個 short）；> 0 = 分段，每段 varint tick ＋ 3 個 short（逐段相對）
                            int id = varint(b);
                            int steps = varint(b);
                            if (steps == 0) {
                                tracker.moveRelative(id, b.getShort() / 4096.0, b.getShort() / 4096.0, b.getShort() / 4096.0, t);
                            } else {
                                for (int i = 0; i < steps; i++) {
                                    varint(b);
                                    tracker.moveRelative(id, b.getShort() / 4096.0, b.getShort() / 4096.0, b.getShort() / 4096.0, t);
                                }
                            }
                        } else if (type == PacketType.Play.Server.ENTITY_POSITION_SYNC) {
                            // 26.3：位置改為「移動路徑」——0 = linear（一個位置），1 = stepped（多個位置＋tick 偏移）
                            int id = varint(b);
                            int pathType = varint(b);
                            if (BOOTSTRAP && tracker.center(id) == null && pathType == 0) {
                                // 分析用：錄製開始前就出生的實體，第一次收到絕對位置時當成玩家大小
                                int p0 = b.position();
                                tracker.spawn(id, "minecraft:player", b.getDouble(), b.getDouble(), b.getDouble(), t);
                                b.position(p0);
                            }
                            if (pathType == 0) {
                                tracker.moveAbsolute(id, b.getDouble(), b.getDouble(), b.getDouble(), t);
                            } else if (pathType == 1) {
                                int n = varint(b);
                                for (int i = 0; i < n; i++) {
                                    tracker.moveAbsolute(id, b.getDouble(), b.getDouble(), b.getDouble(), t);
                                    varint(b);
                                }
                            }
                        } else if (type == PacketType.Play.Server.ENTITY_TELEPORT) {
                            int id = varint(b);
                            double x = b.getDouble(), y = b.getDouble(), z = b.getDouble();
                            b.position(b.position() + 24 + 8); // 速度 3×double、yaw/pitch
                            int flags = b.getInt();
                            tracker.teleport(id, x, y, z, (flags & 1) != 0, (flags & 2) != 0, (flags & 4) != 0, t);
                        } else if (type == PacketType.Play.Server.DESTROY_ENTITIES) {
                            int n = varint(b);
                            for (int i = 0; i < n; i++) {
                                tracker.remove(varint(b));
                            }
                        } else if (type == PacketType.Play.Server.SET_PASSENGERS) {
                            int vehicle = varint(b);
                            int n = varint(b);
                            int[] ids = new int[n];
                            for (int i = 0; i < n; i++) {
                                ids[i] = varint(b);
                            }
                            tracker.passengers(vehicle, ids);
                        } else if (type == PacketType.Play.Server.RESPAWN) {
                            tracker.clear();
                            hasPos = false;
                        } else if (type == PacketType.Play.Server.PLAYER_POSITION_AND_LOOK) {
                            lastTeleport = t;
                            cs.resetPositions();
                        }
                    } else {
                        if (type == PacketType.Play.Client.PONG) {
                            Long s = pings.remove(b.getInt());
                            if (s != null && s > floor) {
                                floor = s;
                            }
                        } else if (type == PacketType.Play.Client.PLAYER_POSITION
                                || type == PacketType.Play.Client.PLAYER_POSITION_AND_ROTATION) {
                            px = b.getDouble();
                            py = b.getDouble();
                            pz = b.getDouble();
                            hasPos = true;
                            cs.onPosition(px, py, pz);
                            if (type == PacketType.Play.Client.PLAYER_POSITION_AND_ROTATION) {
                                cs.onRotation(b.getFloat(), b.getFloat());
                            }
                        } else if (type == PacketType.Play.Client.PLAYER_ROTATION) {
                            cs.onRotation(b.getFloat(), b.getFloat());
                        } else if (type == PacketType.Play.Client.CLIENT_TICK_END) {
                            int n = cs.pending();
                            for (int i = 0; i < n && hitStats != null; i++) {
                                hitStats[0]++;
                                if (!cs.hits(i, hitExpand)) {
                                    hitStats[1]++;
                                    System.out.printf("[hitbox-miss] %s @%.3fs%n", file.getFileName(), e.timeMicros() / 1e6);
                                }
                            }
                            cs.clearPending();
                        } else if (type == PacketType.Play.Client.ATTACK) {
                            int target = varint(b);
                            if (!hasPos) { REASONS.merge("noPos", 1, Integer::sum); continue; }
                            if (floor == Long.MIN_VALUE) { REASONS.merge("noFloor", 1, Integer::sum); continue; }
                            if (t - lastTeleport < TELEPORT_GRACE_NANOS) { REASONS.merge("teleport", 1, Integer::sum); continue; }
                            if (tracker.center(target) == null) { REASONS.merge("unknown", 1, Integer::sum); }
                            double ex = px, ez = pz;
                            if (pushBack > 0) {
                                // 模擬 Reach 作弊：攻擊者實際站得比回報的位置更遠（把回報位置往遠離目標的方向推）
                                double[] c = tracker.center(target);
                                if (c != null) {
                                    double dx = px - c[0], dz = pz - c[2];
                                    double len = Math.max(1e-6, Math.sqrt(dx * dx + dz * dz));
                                    ex += dx / len * pushBack;
                                    ez += dz / len * pushBack;
                                }
                            }
                            double d = tracker.distance(target, floor, ex, py + EYE_LOW, py + EYE_HIGH, ez, expand);
                            double[] buf = cs.attackBuffer();
                            if (buf != null && pushBack == 0) {
                                int n = tracker.boxes(target, floor, expand, buf);
                                if (n > 0) {
                                    cs.commitAttack(n);
                                }
                            }
                            out.add(new Attack(e.timeMicros() / 1e6, target, d));
                        }
                    }
                } catch (RuntimeException ignored) {
                    // 格式不符的封包略過
                }
            }
        }
        return out;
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

    private ReachReplay() {
    }
}
