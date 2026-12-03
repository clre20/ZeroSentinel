package clre20.zeroSentinel.check;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TimerStateTest {

    private static final long MS = 1_000_000L;
    private static final long DRIFT = 300 * MS;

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
        assertTrue(flags > 50, "flags " + flags);
        assertTrue(firstFlagMs < 10_000, "first flag at " + firstFlagMs + " ms");
    }

    @Test
    void resetStartsFromFloor() {
        TimerState t = new TimerState();
        long now = 10_000 * MS;
        t.onClock(now);
        for (int i = 0; i < 6; i++) {
            t.onTick(now, DRIFT); // 300 毫秒內送了 6 個：到第 7 個才會超過
        }
        assertTrue(t.onTick(now, DRIFT));
        t.reset();
        assertFalse(t.onTick(now, DRIFT));
    }
}
