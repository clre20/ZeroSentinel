package clre20.zeroSentinel.check;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TimerStateTest {

    private static final long MS = 1_000_000L;
    private static final long DRIFT = 1000 * MS;

    @Test
    void noFloorNoFlag() {
        TimerState t = new TimerState();
        for (int i = 0; i < 1000; i++) {
            assertFalse(t.onTick(0, DRIFT)); // 時間完全不前進也不判定：還沒收到任何 PING 回應
        }
    }

    @Test
    void normalSpeedNeverFlags() {
        TimerState t = new TimerState();
        long now = 10_000 * MS;
        t.onClock(now - 80 * MS);
        for (int i = 0; i < 20 * 600; i++) { // 10 分鐘
            now += 50 * MS + (i % 7 == 0 ? 9 * MS : -1 * MS); // 加入抖動
            if (i % 20 == 0) {
                t.onClock(now - 80 * MS);
            }
            assertFalse(t.onTick(now, DRIFT), "tick " + i);
        }
    }

    @Test
    void burstAfterLagIsNotSpeed() {
        TimerState t = new TimerState();
        long now = 10_000 * MS;
        t.onClock(now - 50 * MS);
        for (int i = 0; i < 100; i++) {
            now += 50 * MS;
            if (i % 20 == 0) {
                t.onClock(now - 50 * MS);
            }
            assertFalse(t.onTick(now, DRIFT));
        }
        // 網路卡住 3 秒：期間客戶端產生的 60 個 tick 和 PING 回應一起湧入
        long frozenAt = now;
        now += 3000 * MS;
        for (int i = 0; i < 60; i++) {
            if (i % 20 == 0) {
                t.onClock(frozenAt + i * 50 * MS - 50 * MS);
            }
            assertFalse(t.onTick(now, DRIFT), "burst " + i);
        }
    }

    @Test
    void speedIsCaught() {
        TimerState t = new TimerState();
        long now = 10_000 * MS;
        int flags = 0;
        long firstFlagMs = -1;
        for (int i = 0; i < 20 * 60; i++) {
            now += 50 * MS * 10 / 11; // 1.1 倍速
            if (i % 22 == 0) {
                t.onClock(now - 100 * MS);
            }
            if (t.onTick(now, DRIFT)) {
                flags++;
                if (firstFlagMs < 0) {
                    firstFlagMs = i * 50L * 10 / 11;
                }
            }
        }
        assertTrue(flags > 30, "flags " + flags);
        assertTrue(firstFlagMs < 20_000, "first flag at " + firstFlagMs + " ms");
    }

    /** 2026-12-04 UniProDP：客戶端卡 4 秒，恢復時先回應所有 PING（下限跳到最新），再一口氣補跑 tick */
    @Test
    void catchUpAfterClientFreezeIsNotSpeed() {
        TimerState t = new TimerState();
        long now = 10_000 * MS;
        for (int i = 0; i < 200; i++) {
            now += 50 * MS;
            if (i % 20 == 0) {
                t.onClock(now - 60 * MS);
            }
            assertFalse(t.onTick(now, DRIFT));
        }
        long freezeStart = now;
        now += 4000 * MS; // 卡住 4 秒：沒有 tick、PING 沒回應
        t.onClock(now - 100 * MS); // 恢復時一次回應所有 PING，最新一個是 100 毫秒前送出的
        for (int i = 0; i < 10; i++) { // 原版最多補跑 10 個 tick，幾乎同時送達
            assertFalse(t.onTick(now + i * MS, DRIFT), "catch-up " + i);
        }
        for (int i = 0; i < 400; i++) { // 之後恢復正常速度，再加 20% 抖動
            now += (i % 2 == 0 ? 40 : 60) * MS;
            if (i % 20 == 0) {
                t.onClock(now - 60 * MS);
            }
            assertFalse(t.onTick(now, DRIFT), "after " + i);
        }
        assertTrue(freezeStart > 0);
    }

    @Test
    void resetStartsFromFloor() {
        TimerState t = new TimerState();
        long now = 10_000 * MS;
        t.onClock(now);
        for (int i = 0; i < 20; i++) {
            t.onTick(now, DRIFT); // 同一瞬間送 20 個（1 秒）：第 21 個才會超過
        }
        assertTrue(t.onTick(now, DRIFT));
        t.reset();
        assertFalse(t.onTick(now, DRIFT));
    }
}
