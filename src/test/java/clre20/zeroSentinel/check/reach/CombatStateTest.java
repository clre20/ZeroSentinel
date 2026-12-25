package clre20.zeroSentinel.check.reach;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CombatStateTest {

    private static final long MS = 1_000_000L;

    /** 玩家在原點，殭屍在 +z 3 格（yaw 0 = 看向 +z） */
    private static CombatState attackAt(float yaw, float pitch, float yawAfter) {
        EntityTracker t = new EntityTracker();
        t.spawn(1, "minecraft:zombie", 0.0, 64, 3.0, 0);
        CombatState cs = new CombatState();
        cs.onPosition(0.0, 64, 0.0);
        cs.onRotation(yaw, pitch);
        double[] buf = cs.attackBuffer();
        assertNotNull(buf);
        cs.commitAttack(t.boxes(1, 100 * MS, 0.0, buf));
        cs.onRotation(yawAfter, pitch);
        return cs;
    }

    @Test
    void lookingAtTargetHits() {
        assertTrue(attackAt(0f, 10f, 0f).hits(0, 0.1));
    }

    @Test
    void lookingAwayMisses() {
        assertFalse(attackAt(180f, 0f, 180f).hits(0, 0.1));
        assertFalse(attackAt(90f, 0f, 90f).hits(0, 0.1));
    }

    @Test
    void rotationDuringTickCounts() {
        // 攻擊當下看向旁邊，同一個 tick 的視角轉到目標：插值範圍內打中就合法
        assertTrue(attackAt(60f, 10f, 0f).hits(0, 0.1));
        // 跨過 ±180 的最短轉向
        assertTrue(attackAt(-170f, 10f, 0f).hits(0, 0.1));
    }

    @Test
    void edgeWithExpand() {
        // 殭屍半寬 0.3：看向 x=0.35 的方向只有放寬後才打中
        double yaw = -Math.toDegrees(Math.atan2(0.35, 3.0)); // -sin(yaw) = 0.35/3 方向
        assertFalse(attackAt((float) yaw, 0f, (float) yaw).hits(0, 0.0));
        assertTrue(attackAt((float) yaw, 0f, (float) yaw).hits(0, 0.1));
    }

    @Test
    void pendingLimitAndPost() {
        CombatState cs = new CombatState();
        assertNull(cs.attackBuffer(), "還沒有視角與位置");
        cs.onPosition(0, 64, 0);
        cs.onRotation(0, 0);
        for (int i = 0; i < CombatState.MAX_PENDING; i++) {
            assertNotNull(cs.attackBuffer());
            cs.commitAttack(0);
        }
        assertNull(cs.attackBuffer());
        cs.clearPending();
        assertEquals(0, cs.pending());

        assertFalse(cs.isPost());
        cs.onMove(false);
        assertTrue(cs.isPost());
        cs.onTickEnd(0);
        assertFalse(cs.isPost());
        cs.onTeleportConfirm();
        cs.onMove(true);   // 回應傳送的位置封包不算 tick 內的移動
        assertFalse(cs.isPost());
        cs.onMove(false);
        assertTrue(cs.isPost());
    }
}
