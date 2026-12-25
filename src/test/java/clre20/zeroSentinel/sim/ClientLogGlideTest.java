package clre20.zeroSentinel.sim;

import clre20.zeroSentinel.world.BlockShapes;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

/** 分析用：-Dzs.clientlog=<zsbot-state.log>，在空中（全部空氣）用客戶端記錄的狀態逐 tick 驗證鞘翅滑翔 */
class ClientLogGlideTest {
    @Test
    void glide() throws Exception {
        String p = System.getProperty("zs.clientlog");
        Assumptions.assumeTrue(p != null);
        BlockShapes.setForTest(new double[][]{{}}, new int[]{BlockShapes.FLAG_AIR});
        Map<Integer, double[]> rows = new HashMap<>();
        for (String line : Files.readAllLines(Path.of(p))) {
            String[] f = line.split(" ");
            if (f.length < 10 || !line.contains("pose=FALL_FLYING")) {
                continue;
            }
            double yaw = 0, pitch = 0;
            for (String kv : f) {
                if (kv.startsWith("yaw=")) yaw = Double.parseDouble(kv.substring(4));
                if (kv.startsWith("pitch=")) pitch = Double.parseDouble(kv.substring(6));
            }
            rows.put(Integer.parseInt(f[1]), new double[]{Double.parseDouble(f[2]), Double.parseDouble(f[3]), Double.parseDouble(f[4]),
                    Double.parseDouble(f[5]), Double.parseDouble(f[6]), Double.parseDouble(f[7]), yaw, pitch});
        }
        int n = 0, bad = 0;
        for (var e : rows.entrySet()) {
            double[] a = e.getValue(), b = rows.get(e.getKey() + 1);
            if (b == null) {
                continue;
            }
            PlayerSim s = new PlayerSim();
            s.x = a[0];
            s.y = a[1];
            s.z = a[2];
            s.vx = a[3];
            s.vy = a[4];
            s.vz = a[5];
            s.fallFlying = true;
            s.pose = PlayerSim.POSE_FALL_FLYING;
            PlayerSim.Input in = new PlayerSim.Input();
            in.yaw = (float) b[6];
            in.pitch = (float) b[7];
            if (!s.tick((x, y, z) -> 0, in)) {
                continue;
            }
            n++;
            double err = Math.max(Math.abs(s.x - b[0]), Math.max(Math.abs(s.y - b[1]), Math.abs(s.z - b[2])));
            double verr = Math.max(Math.abs(s.vx - b[3]), Math.max(Math.abs(s.vy - b[4]), Math.abs(s.vz - b[5])));
            if (err > 1e-6 || verr > 1e-6) {
                bad++;
                if (bad < 15) {
                    System.out.printf("[glide] tick %d pos err %.6f vel err %.6f sim v(%.6f,%.6f,%.6f) cli v(%.6f,%.6f,%.6f) pitch %.2f%n",
                            e.getKey() + 1, err, verr, s.vx, s.vy, s.vz, b[3], b[4], b[5], b[7]);
                }
            }
        }
        System.out.println("[glide] pairs " + n + " bad " + bad);
    }
}
