package clre20.zeroSentinel.sim;

import clre20.zeroSentinel.world.BlockShapes;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** 液體物理的基本行為（與原版公式比對） */
class FluidSimTest {

    private static final int WATER = 2;

    /** 0 = 空氣、1 = 完整方塊、2 = 水源 */
    @BeforeEach
    void table() {
        int water = BlockShapes.FL_WATER | (8 << BlockShapes.FL_AMOUNT_SHIFT) | BlockShapes.FL_SOURCE;
        int[] flags = {BlockShapes.FLAG_AIR, 0, BlockShapes.FLAG_FLUID};
        BlockShapes.setForTest(new double[][]{{}, {0, 0, 0, 1, 1, 1}, {}}, flags,
                new int[]{0, BlockShapes.FL_STURDY_NORTH | BlockShapes.FL_STURDY_SOUTH | BlockShapes.FL_STURDY_WEST
                        | BlockShapes.FL_STURDY_EAST | BlockShapes.FL_STURDY_DOWN, water});
    }

    /** y ≤ 63 地面，64～70 整片靜水 */
    private static int pool(int x, int y, int z) {
        return y <= 63 ? 1 : y <= 70 ? WATER : 0;
    }

    @Test
    void sinksSlowlyInStillWater() {
        PlayerSim s = new PlayerSim();
        s.x = 0.5;
        s.y = 66;
        s.z = 0.5;
        PlayerSim.Input in = new PlayerSim.Input();
        double vy = 0.0, y = 66.0;
        for (int t = 0; t < 40; t++) {
            assertTrue(s.tick(FluidSimTest::pool, in), s.exemptReason);
            // 原版 travelInWater：先移動，再 ×0.8，最後 getFluidFallingAdjustedMovement（重力 / 16）
            y += Math.abs(vy) < 0.003 ? 0.0 : vy;
            double my = (Math.abs(vy) < 0.003 ? 0.0 : vy) * 0.8F;
            boolean falling = (Math.abs(vy) < 0.003 ? 0.0 : vy) <= 0.0;
            vy = falling && Math.abs(my - 0.005) >= 0.003 && Math.abs(my - 0.005) < 0.003 ? -0.003 : my - 0.005;
            assertEquals(y, s.y, 1e-9, "tick " + t);
            assertEquals(vy, s.vy, 1e-9, "tick " + t);
        }
        assertTrue(s.inWater);
        assertTrue(s.waterHeight > 1.0);
        // 終端速度 0.025 格 / tick
        assertEquals(-0.025, s.vy, 1e-3);
    }

    @Test
    void jumpKeySwimsUp() {
        PlayerSim s = new PlayerSim();
        s.x = 0.5;
        s.y = 66;
        s.z = 0.5;
        PlayerSim.Input in = new PlayerSim.Input();
        in.jump = true;
        double startY = s.y;
        for (int t = 0; t < 20; t++) {
            assertTrue(s.tick(FluidSimTest::pool, in), s.exemptReason);
        }
        assertTrue(s.y > startY + 0.5, "按住跳躍應該往上游");
    }
}
