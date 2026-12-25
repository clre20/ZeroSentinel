package clre20.zeroSentinel.check.reach;

/**
 * 每位玩家的戰鬥判定狀態（只在該玩家的網路執行緒使用）：
 * 最近兩個回報位置、目前視角、這個 tick 內待判定的攻擊（Hitboxes），以及封包順序（Post）。
 */
public final class CombatState {

    /** 一個 tick 內最多保留幾次待判定的攻擊（多的不判定） */
    public static final int MAX_PENDING = 4;
    /** 站立、潛行、游泳 / 趴下的眼睛高度 */
    private static final double[] EYE_HEIGHTS = {1.62, 1.27, 0.4};
    /** 攻擊當下到 tick 結束之間視角的插值取樣點 */
    private static final double[] ROT_STEPS = {0.0, 0.25, 0.5, 0.75, 1.0};

    // 視角
    private float yaw, pitch;
    private boolean hasRotation;

    // 最近兩個回報位置（0 = 最新）
    private double x0, y0, z0, x1, y1, z1;
    private int positions;

    // 待判定的攻擊
    private int pending;
    private final double[][] boxes = new double[MAX_PENDING][EntityTracker.MAX_BOXES * 6];
    private final int[] boxCount = new int[MAX_PENDING];
    private final float[] yawAt = new float[MAX_PENDING];
    private final float[] pitchAt = new float[MAX_PENDING];
    private final double[] ax0 = new double[MAX_PENDING], ay0 = new double[MAX_PENDING], az0 = new double[MAX_PENDING];
    private final double[] ax1 = new double[MAX_PENDING], ay1 = new double[MAX_PENDING], az1 = new double[MAX_PENDING];

    // 封包順序
    private boolean moved;
    private boolean skipNextMove;

    public void onRotation(float yaw, float pitch) {
        this.yaw = yaw;
        this.pitch = pitch;
        hasRotation = true;
    }

    public void onPosition(double x, double y, double z) {
        x1 = x0;
        y1 = y0;
        z1 = z0;
        x0 = x;
        y0 = y;
        z0 = z;
        if (positions < 2) {
            positions++;
        }
    }

    /** 伺服器傳送後，位置的前後關係不再連續 */
    public void resetPositions() {
        positions = 0;
    }

    /**
     * 準備記錄一次攻擊：回傳要寫入碰撞箱的陣列，不能判定時回傳 null。
     * 寫完後呼叫 {@link #commitAttack(int)}。
     */
    public double[] attackBuffer() {
        if (!hasRotation || positions < 1 || pending >= MAX_PENDING) {
            return null;
        }
        return boxes[pending];
    }

    public void commitAttack(int count) {
        int i = pending;
        boxCount[i] = count;
        yawAt[i] = yaw;
        pitchAt[i] = pitch;
        ax0[i] = x0;
        ay0[i] = y0;
        az0[i] = z0;
        if (positions >= 2) {
            ax1[i] = x1;
            ay1[i] = y1;
            az1[i] = z1;
        } else {
            ax1[i] = x0;
            ay1[i] = y0;
            az1[i] = z0;
        }
        pending++;
    }

    public int pending() {
        return pending;
    }

    public void clearPending() {
        pending = 0;
    }

    /**
     * 第 i 次攻擊：視角在「攻擊當下」到「目前（tick 結束）」之間的任何角度、眼睛在最近兩個位置、
     * 三種眼睛高度，只要有一條視線打中任一個可能的碰撞箱（向外放寬 expand）就算合法。
     */
    public boolean hits(int i, double expand) {
        int n = boxCount[i];
        double[] b = boxes[i];
        float y0r = yawAt[i], p0r = pitchAt[i];
        double dYaw = wrap(yaw - y0r);
        double dPitch = pitch - p0r;
        for (double t : ROT_STEPS) {
            double yr = Math.toRadians(y0r + dYaw * t);
            double pr = Math.toRadians(p0r + dPitch * t);
            double cp = Math.cos(pr);
            double dx = -Math.sin(yr) * cp, dy = -Math.sin(pr), dz = Math.cos(yr) * cp;
            for (int pos = 0; pos < 2; pos++) {
                double ex = pos == 0 ? ax0[i] : ax1[i];
                double ey = pos == 0 ? ay0[i] : ay1[i];
                double ez = pos == 0 ? az0[i] : az1[i];
                for (double h : EYE_HEIGHTS) {
                    for (int k = 0; k < n; k++) {
                        if (ray(b, k * 6, expand, ex, ey + h, ez, dx, dy, dz)) {
                            return true;
                        }
                    }
                }
            }
        }
        return false;
    }

    private long lastDebugNanos = Long.MIN_VALUE / 2;

    /** 除錯輸出每位玩家每秒最多一次，避免被刻意刷攻擊塞滿後台 */
    public boolean debugAllowed(long nowNanos) {
        if (nowNanos - lastDebugNanos < 1_000_000_000L) {
            return false;
        }
        lastDebugNanos = nowNanos;
        return true;
    }

    /** 除錯用：第 i 次攻擊的判定資料 */
    public String describe(int i) {
        StringBuilder sb = new StringBuilder(160);
        sb.append(String.format("yaw %.1f→%.1f pitch %.1f→%.1f eye (%.2f,%.2f,%.2f)/(%.2f,%.2f,%.2f) boxes %d",
                yawAt[i], yaw, pitchAt[i], pitch, ax0[i], ay0[i], az0[i], ax1[i], ay1[i], az1[i], boxCount[i]));
        double[] b = boxes[i];
        for (int k = 0; k < Math.min(boxCount[i], 3); k++) {
            int o = k * 6;
            sb.append(String.format(" [%.2f,%.2f,%.2f～%.2f,%.2f,%.2f]", b[o], b[o + 1], b[o + 2], b[o + 3], b[o + 4], b[o + 5]));
        }
        return sb.toString();
    }

    private static double wrap(double a) {
        a %= 360.0;
        if (a >= 180.0) {
            a -= 360.0;
        } else if (a < -180.0) {
            a += 360.0;
        }
        return a;
    }

    /** 射線與（放寬後的）碰撞箱是否相交（起點在箱內也算） */
    static boolean ray(double[] b, int o, double e, double ox, double oy, double oz, double dx, double dy, double dz) {
        double tMin = 0, tMax = Double.MAX_VALUE;
        for (int axis = 0; axis < 3; axis++) {
            double origin = axis == 0 ? ox : axis == 1 ? oy : oz;
            double dir = axis == 0 ? dx : axis == 1 ? dy : dz;
            double min = b[o + axis] - e, max = b[o + 3 + axis] + e;
            if (Math.abs(dir) < 1e-12) {
                if (origin < min || origin > max) {
                    return false;
                }
            } else {
                double t1 = (min - origin) / dir, t2 = (max - origin) / dir;
                if (t1 > t2) {
                    double tmp = t1;
                    t1 = t2;
                    t2 = tmp;
                }
                if (t1 > tMin) {
                    tMin = t1;
                }
                if (t2 < tMax) {
                    tMax = t2;
                }
                if (tMin > tMax) {
                    return false;
                }
            }
        }
        return true;
    }

    // ---------- 封包順序（Post） ----------

    private long lastTickEndNanos = Long.MIN_VALUE / 2;

    /** tick 結束 */
    public void onTickEnd(long nowNanos) {
        moved = false;
        lastTickEndNanos = nowNanos;
    }

    public long lastTickEndNanos() {
        return lastTickEndNanos;
    }

    /** 傳送確認：客戶端緊接著在封包處理階段（不是 tick 內）回報新位置 */
    public void onTeleportConfirm() {
        skipNextMove = true;
    }

    /** 移動類封包；回應傳送的那一個不算 tick 內的移動 */
    public void onMove(boolean positionAndRotation) {
        if (skipNextMove && positionAndRotation) {
            skipNextMove = false;
            return;
        }
        moved = true;
    }

    /** tick 內的操作封包：已經送過這個 tick 的移動封包就是順序錯誤 */
    public boolean isPost() {
        return moved;
    }
}
