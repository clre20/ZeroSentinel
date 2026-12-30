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
    /** 會推擠玩家的實體（生物、船、礦車…；掉落物、投射物、展示實體等不會） */
    boolean pushes = true;
    /** 坐在哪個實體上（passenger 為 true 時有效） */
    int vehicle;
    /** 船或竹筏 */
    boolean boat;
    /** 只用來算推擠（尺寸會變），不檢查 Reach */
    boolean noReach;
    /** 實體種類（除錯用；共用字串常數） */
    String type;
    /** 推擠時碰撞箱向外擴大多少（船、礦車找要推的實體時各擴大 0.2） */
    float pushInflate;
    /** 馬類（馬、驢、騾、骷髏馬、殭屍馬）：玩家控制時模擬 */
    boolean horse;
    /** 豬（胡蘿蔔釣竿控制） */
    boolean pig;
    /** 熾足獸（扭曲蕈釣竿控制） */
    boolean strider;
    /** 快樂惡魂（成年） */
    boolean ghast;
    /** 駱駝：台階高度屬性、最後一次姿勢變更（負數 = 坐下）與收到的時間 */
    boolean camel;
    double stepHeight = 1.0;
    long camelPose;
    long camelPoseNanos;
    double flyingSpeed = 0.05;
    /** 馬類的屬性（伺服器送出的最新值） */
    double moveSpeed = 0.225, jumpStrength = 0.7, gravity = 0.08;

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
