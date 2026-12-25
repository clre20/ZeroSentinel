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
        try (RecordingReader r = new RecordingReader(file)) {
            ClientVersion cv = ClientVersion.getById(r.header().clientProtocol());
            int teleportPending = 0;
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
                    if (t == PacketType.Play.Server.PLAYER_POSITION_AND_LOOK) {
                        teleportPending++;
                    } else if (t == PacketType.Play.Server.ENTITY_VELOCITY || t == PacketType.Play.Server.EXPLOSION) {
                        m.velocityPending = true;
                    }
                    continue;
                }
                if (t == PacketType.Play.Client.PLAYER_INPUT) {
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
                    } else if (action == 2) {
                        m.sprinting = false;
                    }
                } else if (t == PacketType.Play.Client.TELEPORT_CONFIRM) {
                    teleportPending = Math.max(0, teleportPending - 1);
                    teleportConfirmed = true;
                } else if (t == PacketType.Play.Client.PLAYER_POSITION || t == PacketType.Play.Client.PLAYER_POSITION_AND_ROTATION) {
                    m.hasPos = true;
                    m.rx = b.getDouble();
                    m.ry = b.getDouble();
                    m.rz = b.getDouble();
                    if (t == PacketType.Play.Client.PLAYER_POSITION_AND_ROTATION) {
                        m.input.yaw = b.getFloat();
                        b.getFloat();
                    }
                    m.clientOnGround = (b.get() & 1) != 0;
                } else if (t == PacketType.Play.Client.PLAYER_ROTATION) {
                    m.input.yaw = b.getFloat();
                    b.getFloat();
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
                        onTick.accept(new double[]{e.timeMicros() / 1e6, off, m.sim.x, m.sim.y, m.sim.z});
                    }
                    MovementEngine.endTick(m);
                }
            }
        }
        return m;
    }
}
