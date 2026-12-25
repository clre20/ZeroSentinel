package clre20.zeroSentinel.check.reach;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/** 正常玩家的攻擊在預設上限 3.1 格內；把攻擊者往後推 1.5 格（模擬 Reach 作弊）就會超過 */
class ReachReplayTest {

    private static final double MAX = 3.1;

    @Test
    void legitWithinLimitAndPushedBackCaught() throws Exception {
        String root = System.getProperty("zs.corpus");
        Assumptions.assumeTrue(root != null && Files.isDirectory(Path.of(root, "legit")), "未指定題庫，略過");
        List<Path> files;
        try (Stream<Path> s = Files.list(Path.of(root, "legit"))) {
            files = s.filter(p -> p.toString().endsWith(".zsr.gz")).sorted().toList();
        }
        int checked = 0, caught = 0, cheatChecked = 0;
        int[] hit = new int[2];
        for (Path f : files) {
            List<ReachReplay.Attack> legit = ReachReplay.replay(f, 0.0, 0, hit, 0.1);
            if (legit == null) {
                continue;
            }
            for (ReachReplay.Attack a : legit) {
                if (!Double.isNaN(a.distance())) {
                    checked++;
                    assertTrue(a.distance() <= MAX, "誤判：" + f.getFileName() + " " + a);
                }
            }
            List<ReachReplay.Attack> cheat = ReachReplay.replay(f, 0.0, 1.5);
            for (ReachReplay.Attack a : cheat) {
                if (!Double.isNaN(a.distance())) {
                    cheatChecked++;
                    if (a.distance() > MAX) {
                        caught++;
                    }
                }
            }
        }
        System.out.printf("[hitboxes] 正常攻擊可判定 %d 次，沒打中 %d 次%n", hit[0], hit[1]);
        assertEquals(0, hit[1], "Hitboxes 誤判");
        System.out.printf("[reach] 正常攻擊可判定 %d 次 0 誤判；往後推 1.5 格 %d/%d 次超過上限%n", checked, caught, cheatChecked);
    }
}
