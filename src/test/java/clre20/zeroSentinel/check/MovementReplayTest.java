package clre20.zeroSentinel.check;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;

/** 分析用：-Dzs.move=<錄製檔或資料夾>；需要伺服器的方塊表（-Dzs.shapes=<匯出檔>） */
class MovementReplayTest {
    @Test
    void replay() throws Exception {
        String p = System.getProperty("zs.move");
        String shapes = System.getProperty("zs.shapes");
        Assumptions.assumeTrue(p != null && shapes != null);
        clre20.zeroSentinel.world.BlockShapesIO.load(Path.of(shapes));
        String window = System.getProperty("zs.window");
        double t0 = window == null ? -1 : Double.parseDouble(window.split("-")[0]);
        double t1 = window == null ? -1 : Double.parseDouble(window.split("-")[1]);
        String dump = System.getProperty("zs.dump");
        java.io.PrintWriter dw = dump == null ? null : new java.io.PrintWriter(Files.newBufferedWriter(Path.of(dump)));
        try (Stream<Path> s = Files.walk(Path.of(p))) {
            for (Path f : s.filter(x -> x.toString().endsWith(".zsr.gz")).sorted().toList()) {
                MovementState m = MovementReplay.replay(f, t -> {
                    clre20.zeroSentinel.sim.PlayerSim.trace = false;
                    if (dw != null) {
                        StringBuilder sb = new StringBuilder();
                        for (double v : t) {
                            sb.append(v).append(' ');
                        }
                        dw.println(sb.toString().trim());
                    }
                    if (!Double.isNaN(t[1]) && t[1] >= 1.0E-3) {
                        System.out.printf("[move] %s @%.3f offset %.6f pos(%.4f,%.4f,%.4f)%n", f.getFileName(), t[0], t[1], t[2], t[3], t[4]);
                    }
                });
                if (dw != null) {
                    dw.flush();
                }
                System.out.println("[move] " + f.getFileName() + " " + (m == null ? "沒有世界快照" : m.summary() + " | " + m.lastBig()));
            }
        }
    }
}
