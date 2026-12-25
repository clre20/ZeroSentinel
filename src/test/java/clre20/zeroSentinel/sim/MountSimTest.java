package clre20.zeroSentinel.sim;

import clre20.zeroSentinel.world.BlockShapes;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** 坐騎（2e）：馬類、豬、快樂惡魂的基本數值 */
class MountSimTest {

    @BeforeAll
    static void table() {
        BlockShapes.setForTest(new double[][]{{}, {0, 0, 0, 1, 1, 1}}, new int[2]);
    }

    private static BlockSource flat(int wallZ) {
        return (x, y, z) -> y <= 63 || (y == 64 && z >= wallZ) ? 1 : 0;
    }

    private static PlayerSim mount(int type, double w, double h) {
        PlayerSim s = new PlayerSim();
        s.mount = true;
        s.mountType = type;
        s.mountWidth = w;
        s.mountHeight = h;
        s.stepHeight = 1.0F;
        s.x = 0.5;
        s.y = 64;
        s.z = 0.5;
        s.onGround = true;
        return s;
    }

    private static double steadyStep(PlayerSim s, PlayerSim.Input in, BlockSource w) {
        double last = s.z, step = 0;
        for (int t = 0; t < 200; t++) {
            assertTrue(s.tickMount(w, in, false), s.exemptReason);
            step = s.z - last;
            last = s.z;
        }
        return step;
    }

    @Test
    void horseSpeedMatchesAttribute() {
        PlayerSim s = mount(1, 1.3964844, 1.6);
        s.movementSpeed = 0.225;
        PlayerSim.Input in = new PlayerSim.Input();
        in.forward = true;
        // 原版：每秒約 速度屬性 × 43.17 格
        assertEquals(0.225 * 43.17 / 20.0, steadyStep(s, in, flat(1000)), 1e-3);
        assertEquals(64.0, s.y, 1e-9);
    }

    @Test
    void horseJumpUsesPendingScale() {
        PlayerSim s = mount(1, 1.3964844, 1.6);
        s.jumpStrength = 0.7;
        s.mountJumpPending = 1.0F;
        PlayerSim.Input in = new PlayerSim.Input();
        assertTrue(s.tickMount(flat(1000), in, false), s.exemptReason);
        assertEquals(64.0 + 0.7F, s.y, 1e-6);
        assertEquals(0.0F, s.mountJumpPending);
    }

    @Test
    void horseStepsUpOneBlock() {
        PlayerSim s = mount(1, 1.3964844, 1.6);
        PlayerSim.Input in = new PlayerSim.Input();
        in.forward = true;
        BlockSource w = flat(3);
        for (int t = 0; t < 40; t++) {
            assertTrue(s.tickMount(w, in, false), s.exemptReason);
        }
        assertEquals(65.0, s.y, 1e-9);
        assertTrue(s.z > 3.0);
    }

    @Test
    void horseRearingStopsInput() {
        PlayerSim s = mount(1, 1.3964844, 1.6);
        PlayerSim.Input in = new PlayerSim.Input();
        in.forward = true;
        assertTrue(s.tickMount(flat(1000), in, true), s.exemptReason);
        assertEquals(0.5, s.z, 1e-12);
    }

    @Test
    void pigWalksForwardAndBoosts() {
        PlayerSim s = mount(2, 0.9, 0.9);
        s.movementSpeed = 0.25;
        PlayerSim.Input in = new PlayerSim.Input();
        assertEquals(0.25 * 0.225 / (1.0 - 0.6F * 0.91F), steadyStep(s, in, flat(1000)), 1e-4);
        s.boosting = true;
        s.boostTime = 0;
        s.boostTotal = 200;
        double before = s.z;
        for (int t = 0; t < 100; t++) {
            assertTrue(s.tickMount(flat(1000), in, false), s.exemptReason);
        }
        assertTrue((s.z - before) / 100 > 0.2, "加速後應該比較快");
    }

    @Test
    void happyGhastFliesForward() {
        PlayerSim s = mount(3, 4.0, 4.0);
        s.y = 80;
        s.onGround = false;
        s.flyingSpeed = 0.05;
        PlayerSim.Input in = new PlayerSim.Input();
        in.forward = true;
        double step = steadyStep(s, in, flat(1000));
        float speed = 0.05F * 5.0F / 3.0F;
        assertEquals(3.9F * 0.05 * speed / (1.0 - 0.91F), step, 1e-5);
        assertEquals(80.0, s.y, 1e-9);
    }

    @Test
    void camelDashAndSprintBonus() {
        PlayerSim s = mount(4, 1.7, 2.375);
        s.movementSpeed = 0.09;
        s.jumpStrength = 0.42;
        s.stepHeight = 1.5F;
        PlayerSim.Input in = new PlayerSim.Input();
        s.mountJumpPending = 1.0F;
        assertTrue(s.tickMount(flat(1000), in, false), s.exemptReason);
        // 往朝向（yaw 0 = +Z）衝：22.2222 × 0.09 ≈ 2 格，往上 1.4285 × 0.42
        assertEquals(22.2222F * 0.09, s.z - 0.5, 1e-6);
        assertEquals(64.0 + 1.4285F * 0.42F, s.y, 1e-4);
        assertEquals(54, s.dashCooldown);
        // 冷卻中疾跑沒有加速；冷卻結束才有
        PlayerSim a = mount(4, 1.7, 2.375), b = mount(4, 1.7, 2.375);
        a.movementSpeed = b.movementSpeed = 0.09;
        b.dashCooldown = 30;
        in.forward = true;
        in.sprinting = true;
        assertTrue(a.tickMount(flat(1000), in, false));
        assertTrue(b.tickMount(flat(1000), in, false));
        assertEquals((0.09F + 0.1F) * 0.98F, a.z - 0.5, 1e-6);
        assertEquals(0.09F * 0.98F, b.z - 0.5, 1e-6);
    }

    @Test
    void resyncDetectsGround() {
        PlayerSim s = mount(1, 1.3964844, 1.6);
        s.onGround = false;
        assertTrue(s.mountResync(flat(1000), 0.5, 64.0, 0.5, 0.2, 0, 0, true));
        assertTrue(s.onGround, "站在地面上");
        // 重新同步後的下一個 tick 仍在地面（垂直速度要是原版在地面時的值）
        assertTrue(s.tickMount(flat(1000), new PlayerSim.Input(), false), s.exemptReason);
        assertTrue(s.onGround, "下一個 tick 仍在地面");
        assertTrue(s.mountResync(flat(1000), 0.5, 64.5, 0.5, 0.2, 0, 0, true));
        assertFalse(s.onGround, "離地 0.5 格");
    }
}
