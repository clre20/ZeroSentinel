package clre20.zeroSentinel.check.reach;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

/** 統計正常玩家攻擊時的距離分佈（不做斷言，只印出來校準門檻） */
class ReachCalibrationTest {

    @Test
    void distribution() throws Exception {
        String root = System.getProperty("zs.corpus");
        Assumptions.assumeTrue(root != null && Files.isDirectory(Path.of(root, "legit")), "未指定題庫，略過");
        List<Path> files;
        try (Stream<Path> s = Files.list(Path.of(root, "legit"))) {
            files = s.filter(p -> p.toString().endsWith(".zsr.gz")).sorted().toList();
        }
        List<Double> ds = new ArrayList<>();
        int nan = 0, filesWithAttacks = 0;
        String worst = "";
        double worstD = 0;
        for (Path f : files) {
            List<ReachReplay.Attack> a = ReachReplay.replay(f, 0.0, 0);
            if (a == null || a.isEmpty()) {
                continue;
            }
            filesWithAttacks++;
            for (ReachReplay.Attack x : a) {
                if (Double.isNaN(x.distance())) {
                    nan++;
                } else {
                    ds.add(x.distance());
                    if (x.distance() > worstD) {
                        worstD = x.distance();
                        worst = f.getFileName() + " @" + String.format("%.1f", x.timeSec()) + "s target " + x.target();
                    }
                }
            }
        }
        ds.sort(null);
        int n = ds.size();
        System.out.printf("[reach-calib] 檔案 %d、攻擊 %d（無法判定 %d）%n", filesWithAttacks, n + nan, nan);
        if (n > 0) {
            System.out.printf("[reach-calib] 距離 p50=%.3f p90=%.3f p99=%.3f max=%.3f（%s）%n",
                    ds.get(n / 2), ds.get(n * 9 / 10), ds.get(Math.min(n - 1, n * 99 / 100)), ds.get(n - 1), worst);
        }
    }
}
