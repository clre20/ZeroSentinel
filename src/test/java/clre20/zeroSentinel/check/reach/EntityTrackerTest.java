package clre20.zeroSentinel.check.reach;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class EntityTrackerTest {

    private static final long MS = 1_000_000L;
    private static final String ZOMBIE = "minecraft:zombie";

    /** 眼睛 y 範圍：腳底 + 0.4 ～ 1.62 */
    private static double dist(EntityTracker t, int id, long floor, double x, double y, double z) {
        return t.distance(id, floor, x, y + 0.4, y + 1.62, z, 0.0);
    }

    @Test
    void basicDistance() {
        EntityTracker t = new EntityTracker();
        t.spawn(1, ZOMBIE, 10, 64, 0, 0);
        // 殭屍寬 0.6：碰撞箱 x 9.7～10.3；玩家在 x=6.7、同高度 → 3.0
        assertEquals(3.0, dist(t, 1, 100 * MS, 6.7, 64, 0), 1e-5);
        assertTrue(Double.isNaN(dist(t, 2, 100 * MS, 6.7, 64, 0)), "沒有追蹤的實體不判定");
    }

    @Test
    void unknownTypeIgnored() {
        EntityTracker t = new EntityTracker();
        t.spawn(1, "minecraft:slime", 10, 64, 0, 0);
        assertTrue(Double.isNaN(dist(t, 1, 100 * MS, 0, 64, 0)));
        t.spawn(2, "minecraft:item_frame", 10, 64, 0, 0);
        assertTrue(Double.isNaN(dist(t, 2, 100 * MS, 0, 64, 0)));
    }

    @Test
    void positionsAfterFloorAndInterpolationCount() {
        EntityTracker t = new EntityTracker();
        t.spawn(1, ZOMBIE, 10, 64, 0, 0);
        t.moveRelative(1, 2, 0, 0, 200 * MS);   // x=12
        t.moveRelative(1, 2, 0, 0, 400 * MS);   // x=14
        // 客戶端只確認到 100ms：可能還看到 x=10、12、14 以及之間的插值 → 最近是 x=10 的碰撞箱
        assertEquals(3.0, dist(t, 1, 100 * MS, 6.7, 64, 0), 1e-5);
        // 客戶端確認到 450ms：一定已收到 x=14，但可能還在 12→14 的插值中 → 最近是 x=12 那一端
        assertEquals(5.0, dist(t, 1, 450 * MS, 6.7, 64, 0), 1e-5);
    }

    @Test
    void historyTooShortIsUndetermined() {
        EntityTracker t = new EntityTracker();
        t.spawn(1, ZOMBIE, 0, 64, 0, 1000 * MS);
        for (int i = 1; i <= 40; i++) {
            t.moveRelative(1, 0.1, 0, 0, (1000 + i * 50) * MS);
        }
        // 確認點早於所有紀錄（紀錄只保留 32 筆）→ 無法判定
        assertTrue(Double.isNaN(dist(t, 1, 500 * MS, 0, 64, 0)));
        // 確認點在紀錄範圍內 → 可以判定
        assertFalse(Double.isNaN(dist(t, 1, 2900 * MS, 0, 64, 0)));
    }

    @Test
    void teleportRelativeAndAbsolute() {
        EntityTracker t = new EntityTracker();
        t.spawn(1, ZOMBIE, 0, 64, 0, 0);
        t.teleport(1, 5, 0, 0, true, true, true, 100 * MS);   // 相對 → x=5
        t.teleport(1, 20, 64, 0, false, false, false, 200 * MS); // 絕對 → x=20
        assertEquals(20.0, t.center(1)[0], 1e-5);
        t.teleport(1, -1, 0, 0, true, false, false, 300 * MS);  // 只有 x 相對
        assertEquals(19.0, t.center(1)[0], 1e-5);
    }

    @Test
    void passengersRidingScaleAndRemove() {
        EntityTracker t = new EntityTracker();
        t.setSelf(99);
        t.spawn(99, "minecraft:player", 0, 64, 0, 0);
        assertTrue(Double.isNaN(dist(t, 99, 100 * MS, 0, 64, 0)), "不追蹤自己");
        t.spawn(1, ZOMBIE, 10, 64, 0, 0);
        t.spawn(2, "minecraft:horse", 20, 64, 0, 0);
        t.passengers(2, new int[]{1});
        assertTrue(Double.isNaN(dist(t, 1, 100 * MS, 6.7, 64, 0)), "坐在坐騎上的目標不判定");
        t.passengers(2, new int[]{99});
        assertTrue(t.riding());
        t.passengers(2, new int[]{});
        assertFalse(t.riding());
        t.spawn(3, ZOMBIE, 10, 64, 0, 0);
        t.scale(3, 2.0);   // 寬 1.2 → 碰撞箱 x 9.4～10.6
        assertEquals(2.7, dist(t, 3, 100 * MS, 6.7, 64, 0), 1e-5);
        t.scale(3, Double.NaN);
        assertTrue(Double.isNaN(dist(t, 3, 100 * MS, 6.7, 64, 0)));
        t.remove(3);
        assertTrue(Double.isNaN(dist(t, 3, 100 * MS, 6.7, 64, 0)));
    }

    @Test
    void verticalEyeRange() {
        EntityTracker t = new EntityTracker();
        t.spawn(1, ZOMBIE, 0, 70, 0, 0); // 碰撞箱 y 70～71.95
        // 玩家腳底 y=66：眼睛最高 67.62，到箱底 70 的垂直距離 2.38
        assertEquals(2.38, dist(t, 1, 100 * MS, 0, 66, 0), 1e-5);
    }
}
