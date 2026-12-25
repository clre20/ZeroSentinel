package clre20.zeroSentinel.check;

import clre20.zeroSentinel.sim.PlayerSim;

/**
 * 每位玩家的移動模擬狀態與統計（只在該玩家的網路執行緒使用；統計讀取可在其他執行緒，數值可能略舊）。
 * 2b 階段只記錄偏差，不做任何判定。
 */
public final class MovementState {

    /** 偏差分級：&lt;1e-6、&lt;1e-4、&lt;1e-3、&lt;0.01、&lt;0.1、≥0.1 */
    public static final double[] BUCKETS = {1.0E-6, 1.0E-4, 1.0E-3, 0.01, 0.1};
    /** 不判定的原因 */
    public static final String[] REASONS = {"unloaded", "special-block", "fluid", "climbable", "inside-block", "bounce",
            "flying", "riding", "elytra", "entity-near", "velocity", "teleport", "attributes", "effects", "not-synced",
            "resync", "bedrock-legacy", "creative"};

    public final PlayerSim sim = new PlayerSim();
    final PlayerSim candidate = new PlayerSim();
    final PlayerSim best = new PlayerSim();
    public final PlayerSim.Input input = new PlayerSim.Input();

    public boolean synced;
    /** 剛重新同步：偏差另外統計，直到連續幾個 tick 幾乎為 0（速度收斂） */
    int resyncTicks;
    int convergedTicks;
    /** 接下來幾個 tick 不判定（屬性 / 效果剛變更等） */
    int exemptTicks;
    int exemptReason;

    // 這個 tick 收到的
    public boolean hasPos;
    public double rx, ry, rz;
    public boolean clientOnGround;
    // 客戶端最後一次回報的位置（客戶端位置變化小於 2.0E-4 時不送）
    double sentX, sentY, sentZ;
    boolean hasSent;
    int ticksSinceSent;

    public boolean sprinting;
    boolean fallFlying;
    boolean clientFlying;
    /** 可能正在使用物品（之後幾個 tick 同時試「有減速」與「沒減速」） */
    public int itemUseTicks;
    boolean velocityPending;
    /** 伺服器送出、客戶端還沒確認的傳送數量；確認後那個 tick 的位置是傳送目的地 */
    int teleportsPending;
    int lastTeleportId;
    boolean teleportConfirmed;

    // 統計
    final long[] buckets = new long[BUCKETS.length + 1];
    final long[] reasons = new long[REASONS.length];
    long simulated;
    long resyncCompared;
    double maxOffset;
    String lastBig = "";

    static int reason(String r) {
        for (int i = 0; i < REASONS.length; i++) {
            if (REASONS[i].equals(r)) {
                return i;
            }
        }
        return 0;
    }

    void record(double offset) {
        simulated++;
        int i = 0;
        while (i < BUCKETS.length && offset >= BUCKETS[i]) {
            i++;
        }
        buckets[i]++;
        if (offset > maxOffset) {
            maxOffset = offset;
        }
    }

    public void reset() {
        java.util.Arrays.fill(buckets, 0);
        java.util.Arrays.fill(reasons, 0);
        simulated = 0;
        resyncCompared = 0;
        maxOffset = 0;
        lastBig = "";
    }

    /** 給除錯指令用的一行統計 */
    public String summary() {
        StringBuilder sb = new StringBuilder(256);
        sb.append("比對 ").append(simulated).append(" tick，偏差分布");
        String[] labels = {"<1e-6", "<1e-4", "<1e-3", "<0.01", "<0.1", "≥0.1"};
        for (int i = 0; i < buckets.length; i++) {
            sb.append(' ').append(labels[i]).append(':').append(buckets[i]);
        }
        sb.append(String.format("，最大 %.6f；重新同步中比對 %d；不判定", maxOffset, resyncCompared));
        for (int i = 0; i < reasons.length; i++) {
            if (reasons[i] > 0) {
                sb.append(' ').append(REASONS[i]).append(':').append(reasons[i]);
            }
        }
        return sb.toString();
    }

    public String lastBig() {
        return lastBig;
    }
}
