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
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 用 1.2.x 起的錄製檔（含 transaction PING / PONG）回放 Timer 判定。題庫：-Dzs.corpus=&lt;資料夾&gt;/timer/。
 * 回放不套用伺服器停頓的豁免，比正式環境更嚴格。
 */
class TimerReplayTest {

    private static final long DRIFT = 1_000_000_000L;
    private static final int TICK_END_PROTOCOL = 768;

    record Result(boolean checked, int flags, int ticks, double firstFlagSeconds) {
    }

    /**
     * @param extraEvery 0 = 原樣；N = 每 N 個 tick 多插入一個（模擬 (N+1)/N 倍速）
     */
    static Result replay(Path file, int extraEvery) throws Exception {
        try (RecordingReader reader = new RecordingReader(file)) {
            boolean bedrock = reader.header().bedrock();
            int protocol = reader.header().clientProtocol();
            if (bedrock || protocol < TICK_END_PROTOCOL) {
                return new Result(false, 0, 0, -1);
            }
            TimerState timer = new TimerState();
            Map<Integer, Long> sent = new HashMap<>();
            int flags = 0;
            int ticks = 0;
            double first = -1;
            RecordEntry e;
            while ((e = reader.next()) != null) {
                long t = 1_000_000_000_000L + e.timeMicros() * 1000L;
                if (e.direction() == RecordEntry.META) {
                    continue;
                }
                PacketSide side = e.direction() == RecordEntry.CLIENT_TO_SERVER ? PacketSide.CLIENT : PacketSide.SERVER;
                PacketTypeCommon type = PacketType.getById(side, ConnectionState.PLAY, ClientVersion.V_26_3, e.packetId());
                if (type == PacketType.Play.Server.PING && e.payload() != null && e.payload().length >= 4) {
                    sent.put(ByteBuffer.wrap(e.payload()).getInt(), t);
                } else if (type == PacketType.Play.Client.PONG && e.payload() != null && e.payload().length >= 4) {
                    Long s = sent.remove(ByteBuffer.wrap(e.payload()).getInt());
                    if (s != null) {
                        timer.onClock(s);
                    }
                } else if (type == PacketType.Play.Client.CLIENT_TICK_END) {
                    int n = extraEvery > 0 && ticks % extraEvery == 0 ? 2 : 1;
                    for (int i = 0; i < n; i++) {
                        if (timer.onTick(t, DRIFT)) {
                            flags++;
                            if (first < 0) {
                                first = e.timeMicros() / 1e6;
                            }
                        }
                    }
                    ticks++;
                }
            }
            return new Result(true, flags, ticks, first);
        }
    }

    private static List<Path> files() throws Exception {
        String root = System.getProperty("zs.corpus");
        Assumptions.assumeTrue(root != null && Files.isDirectory(Path.of(root, "timer")), "未指定題庫，略過");
        try (Stream<Path> s = Files.list(Path.of(root, "timer"))) {
            return s.filter(p -> p.toString().endsWith(".zsr.gz")).sorted().toList();
        }
    }

    @Test
    void legitNeverFlags() throws Exception {
        int checked = 0;
        int skipped = 0;
        for (Path f : files()) {
            Result r = replay(f, 0);
            if (!r.checked()) {
                skipped++;
                continue;
            }
            checked++;
            assertEquals(0, r.flags(), "誤判：" + f.getFileName());
        }
        assertTrue(checked > 0);
        System.out.println("[timer-legit] 檢查 " + checked + " 份 0 誤判（基岩版 / 舊版客戶端略過 " + skipped + " 份）");
    }

    @Test
    void speedIsCaught() throws Exception {
        int[][] cases = {{10, 0}, {5, 0}, {3, 0}, {2, 0}}; // 1.1、1.2、1.33、1.5 倍速（錄製檔多為 15 秒）
        for (int[] c : cases) {
            int caught = 0;
            int total = 0;
            double worst = 0;
            for (Path f : files()) {
                Result r = replay(f, c[0]);
                if (!r.checked() || r.ticks() < 200) {
                    continue;
                }
                total++;
                if (r.flags() > 0) {
                    caught++;
                    worst = Math.max(worst, r.firstFlagSeconds());
                }
            }
            String speed = String.format("%.1f", (c[0] + 1) / (double) c[0]);
            System.out.println("[timer-cheat] " + speed + " 倍速：" + caught + "/" + total + " 份抓到，最慢 " + Math.round(worst) + " 秒");
            if (c[0] <= 3) {
                assertEquals(total, caught, speed + " 倍速沒有全部抓到");
            }
        }
    }
}
