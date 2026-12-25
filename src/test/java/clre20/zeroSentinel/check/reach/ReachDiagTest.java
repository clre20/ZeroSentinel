package clre20.zeroSentinel.check.reach;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

/** 分析用：-Dzs.diag=<資料夾> -Dzs.bootstrap=true，列出 Reach 分布與 Hitboxes 沒打中的攻擊 */
class ReachDiagTest {
    @Test
    void diag() throws Exception {
        String dir = System.getProperty("zs.diag");
        Assumptions.assumeTrue(dir != null);
        List<Double> ds = new ArrayList<>();
        int[] hit = new int[2];
        int files = 0;
        try (Stream<Path> s = Files.walk(Path.of(dir))) {
            for (Path f : s.filter(p -> p.toString().endsWith(".zsr.gz")).sorted().toList()) {
                List<ReachReplay.Attack> list = ReachReplay.replay(f, 0.0, 0, hit, 0.1);
                if (list == null) continue;
                files++;
                for (ReachReplay.Attack a : list) {
                    if (!Double.isNaN(a.distance())) {
                        ds.add(a.distance());
                        if (a.distance() > 3.0) System.out.printf("[diag-far] %s %s%n", f.getFileName(), a);
                    }
                }
            }
        }
        ds.sort(null);
        System.out.println("[diag] reasons " + ReachReplay.REASONS);
        System.out.printf("[diag] files %d reach n=%d p50=%.3f p99=%.3f max=%.3f hitbox %d/%d miss%n", files, ds.size(),
                ds.isEmpty() ? 0 : ds.get(ds.size() / 2), ds.isEmpty() ? 0 : ds.get((int) (ds.size() * 0.99)),
                ds.isEmpty() ? 0 : ds.get(ds.size() - 1), hit[1], hit[0]);
    }
}
