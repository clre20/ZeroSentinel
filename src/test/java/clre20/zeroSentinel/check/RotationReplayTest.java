package clre20.zeroSentinel.check;

import clre20.zeroSentinel.record.RecordEntry;
import clre20.zeroSentinel.record.RecordingReader;
import com.github.retrooper.packetevents.protocol.ConnectionState;
import com.github.retrooper.packetevents.protocol.PacketSide;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.packettype.PacketTypeCommon;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

/**
 * 視角規則（duplicate-rotation）用題庫的正常錄製試跑（-Dzs.corpus=題庫資料夾）。
 * 錄製檔沒有玩家自己的實體 ID，騎乘用「每個 tick 都送視角」或有 VEHICLE_MOVE 判斷。
 */
class RotationReplayTest {

    static int[] replay(Path file, StringBuilder log) throws Exception {
        try (RecordingReader r = new RecordingReader(file)) {
            int protocol = r.header().clientProtocol();
            if (r.header().bedrock() || protocol < 775) {
                return null;
            }
            ClientVersion cv = ClientVersion.getById(protocol);
            PacketCheckState s = new PacketCheckState();
            int dup = 0, wrap = 0, rots = 0;
            boolean rotThisTick = false;
            int rotStreak = 0;
            long lastVehicle = Long.MIN_VALUE / 2;
            RecordEntry e;
            while ((e = r.next()) != null) {
                if (e.payload() == null || e.direction() == RecordEntry.META) {
                    continue;
                }
                long t = 1_000_000_000_000L + e.timeMicros() * 1000L;
                boolean c2s = e.direction() == RecordEntry.CLIENT_TO_SERVER;
                PacketTypeCommon type = PacketType.getById(c2s ? PacketSide.CLIENT : PacketSide.SERVER, ConnectionState.PLAY, cv, e.packetId());
                ByteBuffer b = ByteBuffer.wrap(e.payload());
                if (!c2s) {
                    if (type == PacketType.Play.Server.PLAYER_POSITION_AND_LOOK) {
                        s.onTeleportSent(MovementReplay.varint(b));
                    } else if (type == PacketType.Play.Server.PLAYER_ROTATION || type == PacketType.Play.Server.FACE_PLAYER) {
                        s.exemptRotation(t + 1_000_000_000L);
                    }
                    continue;
                }
                if (type == PacketType.Play.Client.TELEPORT_CONFIRM) {
                    s.onTeleportConfirm(MovementReplay.varint(b));
                } else if (type == PacketType.Play.Client.VEHICLE_MOVE) {
                    lastVehicle = t;
                } else if (type == PacketType.Play.Client.CLIENT_TICK_END) {
                    rotStreak = rotThisTick ? rotStreak + 1 : 0;
                    rotThisTick = false;
                } else if (type == PacketType.Play.Client.PLAYER_ROTATION || type == PacketType.Play.Client.PLAYER_POSITION_AND_ROTATION) {
                    if (type == PacketType.Play.Client.PLAYER_POSITION_AND_ROTATION) {
                        b.position(24);
                    }
                    float yaw = b.getFloat(), pitch = b.getFloat();
                    rots++;
                    // 騎乘：每個 tick 都送視角（連續 3 個 tick 以上），或 1 秒內有坐騎移動
                    boolean riding = rotStreak >= 2 || t - lastVehicle < 1_000_000_000L;
                    if (riding) {
                        s.exemptRotation(t + 1_000_000_000L);
                    }
                    PacketRule rule = s.onRotation(yaw, pitch, t, riding);
                    rotThisTick = true;
                    if (rule == PacketRule.DUPLICATE_ROTATION) {
                        dup++;
                        log.append(String.format("  %s 重複 %.3f/%.3f @%.2fs%n", file.getFileName(), yaw, pitch, e.timeMicros() / 1e6));
                    }
                }
            }
            return new int[]{dup, wrap, rots};
        }
    }

    @Test
    void dumpAround() throws Exception {
        String f = System.getProperty("zs.dump");
        Assumptions.assumeTrue(f != null, "略過");
        double at = Double.parseDouble(System.getProperty("zs.at", "0"));
        try (RecordingReader r = new RecordingReader(Path.of(f))) {
            ClientVersion cv = ClientVersion.getById(r.header().clientProtocol());
            RecordEntry e;
            while ((e = r.next()) != null) {
                double ts = e.timeMicros() / 1e6;
                if (e.direction() == RecordEntry.META || Math.abs(ts - at) > 1.5) {
                    continue;
                }
                boolean c2s = e.direction() == RecordEntry.CLIENT_TO_SERVER;
                PacketTypeCommon type = PacketType.getById(c2s ? PacketSide.CLIENT : PacketSide.SERVER, ConnectionState.PLAY, cv, e.packetId());
                String extra = "";
                if (e.payload() != null && (type == PacketType.Play.Client.PLAYER_ROTATION || type == PacketType.Play.Client.PLAYER_POSITION_AND_ROTATION)) {
                    ByteBuffer b = ByteBuffer.wrap(e.payload());
                    if (type == PacketType.Play.Client.PLAYER_POSITION_AND_ROTATION) {
                        b.position(24);
                    }
                    extra = String.format(" %.3f/%.3f", b.getFloat(), b.getFloat());
                }
                if (type == PacketType.Play.Server.ENTITY_RELATIVE_MOVE || type == PacketType.Play.Server.ENTITY_HEAD_LOOK
                        || type == PacketType.Play.Server.ENTITY_ROTATION || type == PacketType.Play.Server.ENTITY_RELATIVE_MOVE_AND_ROTATION
                        || type == PacketType.Play.Server.ENTITY_VELOCITY || type == PacketType.Play.Server.ENTITY_POSITION_SYNC) {
                    continue;
                }
                System.out.printf("%.3f %s %s%s%n", ts, c2s ? "C" : "S", type == null ? "id" + e.packetId() : type, extra);
            }
        }
    }

    @Test
    void legitCorpus() throws Exception {
        String root = System.getProperty("zs.corpus");
        Assumptions.assumeTrue(root != null && Files.isDirectory(Path.of(root, "legit")), "未指定題庫，略過");
        List<Path> files;
        try (Stream<Path> s = Files.walk(Path.of(root, "legit"))) {
            files = s.filter(p -> p.toString().endsWith(".zsr.gz")).sorted().toList();
        }
        int checked = 0, dup = 0, wrap = 0, rots = 0, flaggedFiles = 0;
        StringBuilder log = new StringBuilder();
        for (Path f : files) {
            int[] res = replay(f, log);
            if (res == null) {
                continue;
            }
            checked++;
            dup += res[0];
            wrap += res[1];
            rots += res[2];
            if (res[0] + res[1] > 0) {
                flaggedFiles++;
            }
        }
        System.out.println("[rotation] 檢查 " + checked + " 份、視角封包 " + rots + "：重複 " + dup + "、跳動 " + wrap + "（" + flaggedFiles + " 份）");
        System.out.print(log.length() > 4000 ? log.substring(0, 4000) : log);
    }
}
