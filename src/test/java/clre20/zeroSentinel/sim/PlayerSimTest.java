package clre20.zeroSentinel.sim;

import clre20.zeroSentinel.world.BlockShapes;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PlayerSimTest {

    /** 0 = 空氣、1 = 完整方塊、2 = 半磚（下半） */
    @BeforeAll
    static void table() {
        BlockShapes.setForTest(new double[][]{{}, {0, 0, 0, 1, 1, 1}, {0, 0, 0, 1, 0.5, 1}}, new int[3]);
    }

    /** y = 63 以下是地面；可另外放方塊 */
    private static BlockSource flat(int[][] extra) {
        return (x, y, z) -> {
            if (extra != null) {
                for (int[] e : extra) {
                    if (e[0] == x && e[1] == y && e[2] == z) {
                        return e[3];
                    }
                }
            }
            return y <= 63 ? 1 : 0;
        };
    }

    private static PlayerSim standing() {
        PlayerSim s = new PlayerSim();
        s.x = 0.5;
        s.y = 64;
        s.z = 0.5;
        s.onGround = true;
        return s;
    }

    @Test
    void walkSpeedReachesVanillaValue() {
        PlayerSim s = standing();
        PlayerSim.Input in = new PlayerSim.Input();
        in.forward = true;
        BlockSource w = flat(null);
        double lastZ = s.z;
        double step = 0;
        for (int t = 0; t < 60; t++) {
            assertTrue(s.tick(w, in), s.exemptReason);
            step = s.z - lastZ;
            lastZ = s.z;
        }
        // 原版步行約 4.317 格 / 秒 = 0.21585 格 / tick
        assertEquals(0.21585, step, 2e-4);
        assertEquals(64.0, s.y, 1e-9);
        assertTrue(s.onGround);
    }

    @Test
    void v121GroundAccelerationMatchesOnNormalBlocks() {
        // 1.21.11：地面加速一律 speed × 0.21600002 / 摩擦³；26.3 在摩擦 ≤ 0.6 時直接用 speed。
        // 0.6F³ 在 float 剛好是 0.21600002F，所以一般方塊兩版結果完全相同（原版沒有摩擦 < 0.6 的方塊）
        PlayerSim a = standing(), b = standing();
        b.v121 = true;
        PlayerSim.Input in = new PlayerSim.Input();
        in.forward = true;
        BlockSource w = flat(null);
        for (int t = 0; t < 5; t++) {
            assertTrue(a.tick(w, in));
            assertTrue(b.tick(w, in));
        }
        assertEquals(0.21600002F, 0.6F * 0.6F * 0.6F);
        assertEquals(a.z, b.z, 0.0);
    }

    @Test
    void sprintJumpAndLand() {
        PlayerSim s = standing();
        PlayerSim.Input in = new PlayerSim.Input();
        in.forward = true;
        in.sprinting = true;
        BlockSource w = flat(null);
        for (int t = 0; t < 30; t++) {
            assertTrue(s.tick(w, in));
        }
        in.jump = true;
        assertTrue(s.tick(w, in));
        assertFalse(s.onGround);
        assertEquals(64.0 + 0.42, s.y, 1e-6, "跳躍第一個 tick 上升 0.42");
        in.jump = false;
        int air = 1;
        while (!s.onGround && air < 40) {
            assertTrue(s.tick(w, in));
            air++;
        }
        assertEquals(12, air, "原版跳躍滯空 12 tick");
        assertEquals(64.0, s.y, 1e-9);
    }

    @Test
    void stepUpSlabAndBlockedByWall() {
        PlayerSim s = standing();
        PlayerSim.Input in = new PlayerSim.Input();
        in.forward = true;
        // 前方 z = 2 有半磚，z = 5 有兩格高的牆
        BlockSource w = flat(new int[][]{{0, 64, 2, 2}, {0, 64, 5, 1}, {0, 65, 5, 1}});
        boolean stepped = false;
        for (int t = 0; t < 40; t++) {
            assertTrue(s.tick(w, in));
            if (s.y > 64.4) {
                stepped = true;
            }
        }
        assertTrue(stepped, "應該自動踏上半磚");
        assertEquals(4.7, s.z, 1e-6, "被牆擋住（碰撞箱半寬 0.3）");
    }

    @Test
    void sneakDoesNotFallOffEdge() {
        PlayerSim s = standing();
        PlayerSim.Input in = new PlayerSim.Input();
        in.forward = true;
        in.shift = true;
        s.prevShift = true;
        s.pose = PlayerSim.POSE_CROUCHING;
        // 只有 z ≤ 3 有地面
        BlockSource w = (x, y, z) -> y <= 63 && z <= 3 ? 1 : 0;
        for (int t = 0; t < 80; t++) {
            assertTrue(s.tick(w, in));
        }
        assertEquals(64.0, s.y, 1e-9, "潛行不會掉下去");
        assertTrue(s.z < 4.3 && s.z > 3.5, "停在邊緣：" + s.z);
    }
}
