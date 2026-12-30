package clre20.zeroSentinel.check;

import clre20.zeroSentinel.check.reach.EntityTracker;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** 實體推擠的判斷（1.16.0；1.19.0 依實體寬度算上限） */
class PushTest {

    @Test
    void limitIsPerAxisPerEntity() {
        byte[] signs = new byte[16];
        assertTrue(MovementEngine.pushPossible(0.1, -0.1, 1, signs));
        assertFalse(MovementEngine.pushPossible(0.13, 0.0, 1, signs));
        assertTrue(MovementEngine.pushPossible(0.13, 0.0, 2, signs));
        assertFalse(MovementEngine.pushPossible(0.05, 0.0, 0, signs));
    }

    @Test
    void perEntityLimitFollowsWidth() {
        EntityTracker t = new EntityTracker();
        long now = System.nanoTime();
        t.spawn(1, "minecraft:sheep", 0.5, 64, 0.5, now);
        byte[] signs = new byte[16];
        assertEquals(1, t.pushers(1.0, 64, 0.5, 0.3, 1.8, now - 1_000_000_000L, 0.35, Integer.MIN_VALUE, signs, 8));
        // 玩家 0.6 + 羊 0.9：中心距離最多 0.75，推擠最多 0.05 × √0.75
        assertEquals(0.05F * Math.sqrt(0.75), t.lastPushLimit, 1.0E-9);
        double lim = t.lastPushLimit;
        assertTrue(MovementEngine.pushPossible(0.05, 0.0, 1, lim, 0.0, signs));
        assertFalse(MovementEngine.pushPossible(0.07, 0.0, 1, lim, 0.0, signs), "1.16.0 的 0.12 會放過");
        assertTrue(MovementEngine.pushPossible(0.07, 0.0, 1, lim, 0.03, signs), "前一個 tick 留下的速度");
        // 船找推擠對象時擴大 0.2：中心距離可以超過 1，上限 0.05
        t.spawn(2, "minecraft:oak_boat", 5.5, 64, 0.5, now);
        assertEquals(1, t.pushers(6.6, 64, 0.5, 0.3, 1.8, now - 1_000_000_000L, 0.0, Integer.MIN_VALUE, signs, 8));
        assertEquals(0.05F, t.lastPushLimit, 1.0E-9);
    }

    @Test
    void variableSizeMobsArePushersButNotReachTargets() {
        EntityTracker t = new EntityTracker();
        long now = System.nanoTime();
        t.spawn(5, "minecraft:phantom", 0.5, 64.5, 0.5, now);
        byte[] signs = new byte[16];
        assertEquals(1, t.pushers(1.2, 64, 0.5, 0.3, 1.8, now - 1_000_000_000L, 0.2, Integer.MIN_VALUE, signs, 8), "幻翼會推人");
        assertTrue(Double.isNaN(t.distance(5, now, 1.2, 64.4, 65.6, 0.5, 0.0)), "尺寸會變，不檢查 Reach");
    }

    @Test
    void directionMustPointAwayFromAllPushersOnOneSide() {
        MovementEngine.PUSH_DIRECTION_CHECK = true;
        byte[] signs = new byte[16];
        // 實體都在玩家的 -X 側（玩家 − 實體 > 0）：只能被往 +X 推
        signs[0] = 1;
        signs[2] = 1;
        assertTrue(MovementEngine.pushPossible(0.05, 0.0, 2, signs));
        assertFalse(MovementEngine.pushPossible(-0.05, 0.0, 2, signs));
        // 兩側都有：不限制方向
        signs[2] = -1;
        assertTrue(MovementEngine.pushPossible(-0.05, 0.0, 2, signs));
        MovementEngine.PUSH_DIRECTION_CHECK = false;
    }

    @Test
    void onlyOverlappingPushersCount() {
        EntityTracker t = new EntityTracker();
        long now = System.nanoTime();
        t.spawn(1, "minecraft:sheep", 0.5, 64, 0.5, now);
        t.spawn(2, "minecraft:sheep", 3.0, 64, 0.5, now);
        t.spawn(3, "minecraft:item", 0.5, 64, 0.5, now);
        byte[] signs = new byte[16];
        assertEquals(1, t.pushers(1.2, 64, 0.5, 0.3, 1.8, now - 1_000_000_000L, 0.2, Integer.MIN_VALUE, signs, 8));
        assertEquals(1, signs[0], "羊在玩家的 -X 側");
        assertEquals(0, t.pushers(1.2, 70, 0.5, 0.3, 1.8, now - 1_000_000_000L, 0.2, Integer.MIN_VALUE, signs, 8));
    }
}
