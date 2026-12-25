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
import java.util.ArrayDeque;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 正常玩家在送出 tick 結束封包時，最舊的未回應 PING 最多已經等了多久（PING 未回應檢查的誤判風險）。
 * 題庫：-Dzs.corpus=&lt;資料夾&gt;/timer/（1.2.x 起的錄製，含 PING / PONG）。
 */
class TransactionTimeoutReplayTest {

    @Test
    void legitPendingAgeStaysShort() throws Exception {
        String root = System.getProperty("zs.corpus");
        Assumptions.assumeTrue(root != null && Files.isDirectory(Path.of(root, "timer")), "未指定題庫，略過");
        List<Path> files;
        try (Stream<Path> s = Files.list(Path.of(root, "timer"))) {
            files = s.filter(p -> p.toString().endsWith(".zsr.gz")).sorted().toList();
        }
        double worst = 0;
        String worstFile = "";
        int checked = 0;
        for (Path f : files) {
            try (RecordingReader reader = new RecordingReader(f)) {
                if (reader.header().bedrock() || reader.header().clientProtocol() < 768) {
                    continue;
                }
                checked++;
                // 依序送出的 PING（ID、送出時間）；PONG 依序回應，收到某個 ID 代表它之前的都已處理
                ArrayDeque<long[]> pending = new ArrayDeque<>();
                RecordEntry e;
                while ((e = reader.next()) != null) {
                    long t = e.timeMicros();
                    if (e.direction() == RecordEntry.META) {
                    continue;
                }
                PacketSide side = e.direction() == RecordEntry.CLIENT_TO_SERVER ? PacketSide.CLIENT : PacketSide.SERVER;
                    PacketTypeCommon type = PacketType.getById(side, ConnectionState.PLAY, ClientVersion.V_26_3, e.packetId());
                    if (type == PacketType.Play.Server.PING && e.payload() != null && e.payload().length >= 4) {
                        pending.add(new long[]{ByteBuffer.wrap(e.payload()).getInt(), t});
                    } else if (type == PacketType.Play.Client.PONG && e.payload() != null && e.payload().length >= 4) {
                        int id = ByteBuffer.wrap(e.payload()).getInt();
                        if (pending.stream().anyMatch(p -> p[0] == id)) {
                            while (!pending.isEmpty()) {
                                long[] p = pending.poll();
                                if (p[0] == id) {
                                    break;
                                }
                            }
                        }
                    } else if (type == PacketType.Play.Client.CLIENT_TICK_END && !pending.isEmpty()) {
                        double age = (t - pending.peek()[1]) / 1e6;
                        if (age > worst) {
                            worst = age;
                            worstFile = f.getFileName().toString();
                        }
                    }
                }
            }
        }
        System.out.printf("[transaction-timeout] 檢查 %d 份，正常玩家送 tick 時最舊的未回應 PING 最多等了 %.2f 秒（%s）%n",
                checked, worst, worstFile);
        assertTrue(checked > 0);
        // 預設門檻 30 秒，要求至少 3 倍餘裕
        assertTrue(worst < 10.0, "最舊的未回應 PING 等了 " + worst + " 秒：" + worstFile);
    }
}
