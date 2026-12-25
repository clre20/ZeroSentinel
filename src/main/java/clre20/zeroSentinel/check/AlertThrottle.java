package clre20.zeroSentinel.check;

/**
 * 通知節流：interval 內只回報一次，期間的次數與最大數值累計到下一次回報。
 * 每位玩家每種檢查一份，只在該玩家的網路執行緒使用。
 */
final class AlertThrottle {

    private long lastNanos = Long.MIN_VALUE / 2;
    private int pending;
    private double max;

    /** 記一次違規；到了該回報的時間就回傳累計次數（並清空），否則回傳 0 */
    int hit(long nowNanos, double value, long intervalNanos) {
        pending++;
        if (value > max) {
            max = value;
        }
        if (nowNanos - lastNanos < intervalNanos) {
            return 0;
        }
        lastNanos = nowNanos;
        int n = pending;
        pending = 0;
        return n;
    }

    /** 取出並清空累計的最大數值（hit 回傳 > 0 之後呼叫） */
    double takeMax() {
        double m = max;
        max = 0;
        return m;
    }
}
