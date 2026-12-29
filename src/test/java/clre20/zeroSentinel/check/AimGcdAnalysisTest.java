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
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

/** 分析用：正常玩家的視角變化量是否都是滑鼠靈敏度步進的整數倍（-Dzs.corpus） */
class AimGcdAnalysisTest {

    /** 回傳 {步進, 吻合比例, 樣本數}；樣本不足回傳 null */
    static double[] analyze(List<Double> deltas) {
        if (deltas.size() < 40) {
            return null;
        }
        List<Double> abs = new ArrayList<>();
        for (double d : deltas) {
            abs.add(Math.abs(d));
        }
        abs.sort(Double::compare);
        double bestStep = 0, bestFrac = 0;
        // 候選步進：最小的幾個變化量除以 1～8
        for (int i = 0; i < Math.min(6, abs.size()); i++) {
            for (int k = 1; k <= 8; k++) {
                double step = abs.get(i) / k;
                if (step < 0.0009) {
                    continue;
                }
                int ok = 0;
                for (double d : abs) {
                    double q = d / step;
                    if (Math.abs(q - Math.rint(q)) < 0.02 + 1e-4 * q) {
                        ok++;
                    }
                }
                double frac = ok / (double) abs.size();
                // 同樣吻合時取大的步進（小步進什麼都吻合）
                if (frac > bestFrac + 0.01 || (Math.abs(frac - bestFrac) <= 0.01 && step > bestStep)) {
                    bestFrac = frac;
                    bestStep = step;
                }
            }
        }
        return new double[]{bestStep, bestFrac, abs.size()};
    }

    /** 每秒揮手（ANIMATION）/ 攻擊次數的最大值分布 */
    @Test
    void clicks() throws Exception {
        String root = System.getProperty("zs.corpus");
        Assumptions.assumeTrue(root != null && Files.isDirectory(Path.of(root, "legit")), "未指定題庫，略過");
        List<Path> files;
        try (Stream<Path> s = Files.walk(Path.of(root, "legit"))) {
            files = s.filter(p -> p.toString().endsWith(".zsr.gz")).sorted().toList();
        }
        StringBuilder out = new StringBuilder();
        int[] hist = new int[8];
        for (Path f : files) {
            try (RecordingReader r = new RecordingReader(f)) {
                int protocol = r.header().clientProtocol();
                if (r.header().bedrock() || protocol < 775) {
                    continue;
                }
                ClientVersion cv = ClientVersion.getById(protocol);
                java.util.ArrayDeque<Long> swings = new java.util.ArrayDeque<>();
                int maxSwing = 0, attacks = 0;
                RecordEntry e;
                while ((e = r.next()) != null) {
                    if (e.direction() != RecordEntry.CLIENT_TO_SERVER) {
                        continue;
                    }
                    PacketTypeCommon type = PacketType.getById(PacketSide.CLIENT, ConnectionState.PLAY, cv, e.packetId());
                    long t = e.timeMicros();
                    if (type == PacketType.Play.Client.ANIMATION) {
                        swings.add(t);
                        while (t - swings.peekFirst() > 1_000_000) {
                            swings.pollFirst();
                        }
                        maxSwing = Math.max(maxSwing, swings.size());
                    } else if (type == PacketType.Play.Client.INTERACT_ENTITY) {
                        attacks++;
                    }
                }
                hist[Math.min(7, maxSwing / 5)]++;
                if (maxSwing >= 15) {
                    out.append(String.format("  %s 最高每秒揮手 %d、攻擊 %d%n", f.getFileName(), maxSwing, attacks));
                }
            }
        }
        System.out.println("[clicks] 最高每秒揮手分布（每 5 次一格）：" + java.util.Arrays.toString(hist));
        System.out.print(out);
    }

    @Test
    void corpus() throws Exception {
        String root = System.getProperty("zs.corpus");
        Assumptions.assumeTrue(root != null && Files.isDirectory(Path.of(root, "legit")), "未指定題庫，略過");
        List<Path> files;
        try (Stream<Path> s = Files.walk(Path.of(root, "legit"))) {
            files = s.filter(p -> p.toString().endsWith(".zsr.gz")).sorted().toList();
        }
        int[] hist = new int[11];
        int n = 0;
        StringBuilder low = new StringBuilder();
        for (Path f : files) {
            try (RecordingReader r = new RecordingReader(f)) {
                int protocol = r.header().clientProtocol();
                if (r.header().bedrock() || protocol < 775) {
                    continue;
                }
                ClientVersion cv = ClientVersion.getById(protocol);
                List<Double> yaw = new ArrayList<>();
                float ly = Float.NaN;
                boolean skip = true;
                RecordEntry e;
                while ((e = r.next()) != null) {
                    if (e.payload() == null || e.direction() == RecordEntry.META) {
                        continue;
                    }
                    boolean c2s = e.direction() == RecordEntry.CLIENT_TO_SERVER;
                    PacketTypeCommon type = PacketType.getById(c2s ? PacketSide.CLIENT : PacketSide.SERVER, ConnectionState.PLAY, cv, e.packetId());
                    if (!c2s) {
                        if (type == PacketType.Play.Server.PLAYER_POSITION_AND_LOOK || type == PacketType.Play.Server.SET_PASSENGERS) {
                            skip = true;
                        }
                        continue;
                    }
                    if (type == PacketType.Play.Client.PLAYER_ROTATION || type == PacketType.Play.Client.PLAYER_POSITION_AND_ROTATION) {
                        ByteBuffer b = ByteBuffer.wrap(e.payload());
                        if (type == PacketType.Play.Client.PLAYER_POSITION_AND_ROTATION) {
                            b.position(24);
                        }
                        float y = b.getFloat();
                        if (!skip && !Float.isNaN(ly)) {
                            double d = y - ly;
                            if (d != 0 && Math.abs(d) < 40) {
                                yaw.add(d);
                            }
                        }
                        skip = false;
                        ly = y;
                    }
                }
                double[] a = analyze(yaw);
                if (a == null) {
                    continue;
                }
                n++;
                hist[(int) Math.floor(a[1] * 10)]++;
                if (a[1] < 0.9) {
                    low.append(String.format("  %s 步進 %.5f 吻合 %.2f（%d）%n", f.getFileName(), a[0], a[1], (int) a[2]));
                }
            }
        }
        System.out.println("[aim-gcd] " + n + " 份，吻合比例分布（0.0～1.0，每 0.1 一格）：" + java.util.Arrays.toString(hist));
        System.out.print(low.length() > 3000 ? low.substring(0, 3000) : low);
    }
}
