package clre20.zeroSentinel.check.reach;

/**
 * 一個被追蹤的實體：伺服器最近送出的位置（環形紀錄，含送出時間）。
 * 只在該玩家的 netty 執行緒使用。
 */
final class TrackedEntity {

    static final int HISTORY = 32;

    final float width;
    final float height;
    /** 尺寸倍率（scale 屬性）；NaN = 無法確定，不檢查 */
    double scale = 1.0;
    /** 坐在其他實體上：位置由坐騎決定，不檢查 */
    boolean passenger;

    private final double[] xs = new double[HISTORY];
    private final double[] ys = new double[HISTORY];
    private final double[] zs = new double[HISTORY];
    private final long[] times = new long[HISTORY];
    private int count;
    private int head = -1;

    TrackedEntity(float width, float height) {
        this.width = width;
        this.height = height;
    }

    void add(double x, double y, double z, long now) {
        head = (head + 1) % HISTORY;
        xs[head] = x;
        ys[head] = y;
        zs[head] = z;
        times[head] = now;
        if (count < HISTORY) {
            count++;
        }
    }

    boolean hasPosition() {
        return count > 0;
    }

    double lastX() {
        return xs[head];
    }

    double lastY() {
        return ys[head];
    }

    double lastZ() {
        return zs[head];
    }

    int count() {
        return count;
    }

    /** 第 i 新的位置（0 = 最新） */
    int index(int i) {
        return ((head - i) % HISTORY + HISTORY) % HISTORY;
    }

    double x(int idx) {
        return xs[idx];
    }

    double y(int idx) {
        return ys[idx];
    }

    double z(int idx) {
        return zs[idx];
    }

    long time(int idx) {
        return times[idx];
    }
}
