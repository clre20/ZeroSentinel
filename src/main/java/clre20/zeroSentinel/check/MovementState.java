package clre20.zeroSentinel.check;

import clre20.zeroSentinel.sim.PlayerSim;

/**
 * 每位玩家的移動模擬狀態與統計（只在該玩家的網路執行緒使用；統計讀取可在其他執行緒，數值可能略舊）。
 * 2b 階段只記錄偏差，不做任何判定。
 */
public final class MovementState {

    // 伺服器送來、還沒被客戶端確認的變更（游泳旗標、姿勢、屬性、效果），客戶端回應之後的 PING 時套用（最多 64 筆，超過就直接套用最舊的）
    private final long[] pendSeq = new long[64];
    @SuppressWarnings("unchecked")
    private final java.util.function.Consumer<PlayerSim>[] pendAction = new java.util.function.Consumer[64];
    private int pendCount;

    public synchronized void queue(long seq, java.util.function.Consumer<PlayerSim> action) {
        if (pendCount == pendSeq.length) {
            pendAction[0].accept(sim);
            System.arraycopy(pendSeq, 1, pendSeq, 0, pendCount - 1);
            System.arraycopy(pendAction, 1, pendAction, 0, pendCount - 1);
            pendCount--;
        }
        pendSeq[pendCount] = seq;
        pendAction[pendCount] = action;
        pendCount++;
    }

    public synchronized void queueMetadata(long seq, int swimming, int fallFlying, int pose) {
        queue(seq, s -> {
            if (swimming >= 0) {
                s.swimming = swimming == 1;
            }
            if (fallFlying >= 0) {
                s.fallFlying = fallFlying == 1;
            }
            if (pose >= 0 && pose <= PlayerSim.POSE_FALL_FLYING) {
                s.pose = pose;
            }
        });
    }

    /** 客戶端回應了序號 ackSeq 的 PING：之前送出的變更都已套用 */
    public synchronized void applyPending(long ackSeq) {
        int n = 0;
        while (n < pendCount && pendSeq[n] <= ackSeq) {
            pendAction[n].accept(sim);
            pendAction[n] = null;
            n++;
        }
        if (n > 0) {
            serverVelTicks = 3;
            System.arraycopy(pendSeq, n, pendSeq, 0, pendCount - n);
            System.arraycopy(pendAction, n, pendAction, 0, pendCount - n);
            for (int i = pendCount - n; i < pendCount; i++) {
                pendAction[i] = null;
            }
            pendCount -= n;
        }
    }

    /** 把所有還沒確認的變更套用到指定的模擬（不移除；試「客戶端已經套用」的情況用） */
    public synchronized void peekApply(PlayerSim target) {
        for (int i = 0; i < pendCount; i++) {
            pendAction[i].accept(target);
        }
    }

    /** 確定客戶端已經套用：全部套用到模擬並移除 */
    public synchronized void applyAll() {
        for (int i = 0; i < pendCount; i++) {
            pendAction[i].accept(sim);
            pendAction[i] = null;
        }
        pendCount = 0;
    }

    /** 有還沒確認的變更（這段期間客戶端可能已套用，也可能還沒） */
    public synchronized boolean hasPending() {
        return pendCount > 0;
    }

    /** 最後一次送出的傳送（ClientboundPlayerPositionPacket） */
    public double tpX, tpY, tpZ, tpDX, tpDY, tpDZ;
    public float tpYaw, tpPitch;
    public int tpRelative;

    // 煙火：已出生的煙火實體 ID（最多 16 個），與是否綁在玩家身上
    private final int[] rocketIds = new int[16];
    private final boolean[] rocketAttached = new boolean[16];
    private int rocketCount;

    public synchronized void rocketSpawned(int id) {
        if (rocketCount == rocketIds.length) {
            System.arraycopy(rocketIds, 1, rocketIds, 0, rocketCount - 1);
            System.arraycopy(rocketAttached, 1, rocketAttached, 0, rocketCount - 1);
            rocketCount--;
        }
        rocketIds[rocketCount] = id;
        rocketAttached[rocketCount] = false;
        rocketCount++;
    }

    public synchronized boolean isRocket(int id) {
        for (int i = 0; i < rocketCount; i++) {
            if (rocketIds[i] == id) {
                return true;
            }
        }
        return false;
    }

    /** 煙火綁到玩家身上：客戶端確認後開始推進 */
    public synchronized void rocketAttached(int id, long seq) {
        for (int i = 0; i < rocketCount; i++) {
            if (rocketIds[i] == id && !rocketAttached[i]) {
                rocketAttached[i] = true;
                queue(seq, s -> s.fireworks++);
            }
        }
    }

    /** 實體移除；是綁著的煙火時回傳 true（客戶端確認後停止推進） */
    public synchronized boolean rocketRemoved(int id, long seq) {
        for (int i = 0; i < rocketCount; i++) {
            if (rocketIds[i] == id) {
                boolean attached = rocketAttached[i];
                System.arraycopy(rocketIds, i + 1, rocketIds, i, rocketCount - i - 1);
                System.arraycopy(rocketAttached, i + 1, rocketAttached, i, rocketCount - i - 1);
                rocketCount--;
                if (attached) {
                    queue(seq, s -> s.fireworks = Math.max(0, s.fireworks - 1));
                }
                return attached;
            }
        }
        return false;
    }

    /** 這個 tick 拿來判定的偏差（NaN = 不判定）；由 MovementEngine.simulate 設定 */
    public double judged = Double.NaN;
    /** 違規緩衝：每個 tick ×decay 再加上偏差，超過上限就通知 */
    double buffer;
    int bufferTicks;
    double bufferMax;

    // 船（2e）
    public final clre20.zeroSentinel.sim.BoatSim boatSim = new clre20.zeroSentinel.sim.BoatSim();
    final clre20.zeroSentinel.sim.BoatSim boatCandidate = new clre20.zeroSentinel.sim.BoatSim();
    public boolean boatSynced;
    int boatWarmup;
    boolean boatLeft, boatRight, boatUp, boatDown;
    /** 這個 tick 客戶端回報的坐騎位置（VEHICLE_MOVE） */
    /** 玩家控制的馬類（2e）：模擬、候選（一般 / 後腳站立 / 使用物品）、上一個 tick 的按鍵、下一個 tick 的跳躍蓄力 */
    public final clre20.zeroSentinel.sim.PlayerSim horseSim = new clre20.zeroSentinel.sim.PlayerSim();
    final clre20.zeroSentinel.sim.PlayerSim horseCandidate = new clre20.zeroSentinel.sim.PlayerSim();
    final clre20.zeroSentinel.sim.PlayerSim horseBest = new clre20.zeroSentinel.sim.PlayerSim();
    final clre20.zeroSentinel.sim.PlayerSim.Input horseIn = new clre20.zeroSentinel.sim.PlayerSim.Input();
    public boolean horseSynced;
    int horseWarmup;
    boolean horsePrevUsing;
    float horseJumpNext;
    /** 豬的加速同步（等客戶端回應 PING 才開始）：序號（-1 = 沒有）、總長度 */
    long mountBoostSeq = -1;
    int mountBoostTotal;
    final double[] horseInfo = new double[7];
    /** 駱駝的衝刺旗標同步（伺服器送出；客戶端回應後若冷卻為 0 會重設成 55） */
    long mountDashSeq = -1;
    /** 伺服器移動 / 推動坐騎的次數（重新同步的原因） */
    int serverVehicleMoves;
    /** 伺服器送出坐騎的速度（等 PING 確認才套用）：序號（-1 = 沒有）、速度 */
    long mountVelSeq = -1;
    double mountVelX, mountVelY, mountVelZ;
    /** 推擠玩家 / 坐騎的實體方向（每個實體 X、Z 兩個正負號，見 EntityTracker.pushers） */
    /** 除錯：這個 tick 的推擠計算結果 */
    String pushDebug;
    /** 最後一個完全吻合的 tick 的位置（回拉的目的地；傳送後失效） */
    double goodX, goodY, goodZ;
    long goodNanos;
    boolean goodValid;
    /** 上一次回拉的時間 */
    long setbackNanos = Long.MIN_VALUE / 2;
    /** 回拉次數（統計） */
    int setbacks;
    /** 開啟移動除錯時才產生 pushDebug（避免每個 tick 建立字串） */
    boolean pushDebugOn;
    /** 前一個 tick 不能確定的推擠可能留下的速度（每軸） */
    double pushCarry;
    /** 剛套用伺服器送來的變更（速度封包等）後還剩幾個 tick 用寬鬆的推擠上限 */
    int serverVelTicks;
    final byte[] pushSigns = new byte[16];
    /** 駱駝：伺服器說坐著時，客戶端自己站起來的 tick（-1 = 還沒） */
    long camelLocalStand = -1;
    /** 伺服器送出坐騎的站立旗標（等客戶端回應 PING 才套用）：序號（-1 = 沒有）、值 */
    long mountStandSeq = -1;
    boolean mountStandValue;
    public boolean vehHas;
    public double vehX, vehY, vehZ, boatPrevX, boatPrevY, boatPrevZ;
    public float vehYaw;

    /** tick 計數（endTick 遞增） */
    public long tickCount;
    /** 開始使用物品的 tick */
    public long useStartTick;
    /** 快捷欄（0～8）與副手是不是激流三叉戟、目前手持的格子、正在使用的是不是激流三叉戟 */
    public final boolean[] riptideHotbar = new boolean[9];
    public boolean riptideOffhand;
    public int heldSlot;
    public boolean usingRiptide;
    /** 激流後還剩幾個 tick 有偏差時不判定 */
    public int riptideTicks;

    /** 換維度後要重新讀取維度設定（岩漿流速） */
    public volatile boolean dimensionDirty = true;


    /** 偏差分級：&lt;1e-6、&lt;1e-4、&lt;1e-3、&lt;0.01、&lt;0.1、≥0.1 */
    public static final double[] BUCKETS = {1.0E-6, 1.0E-4, 1.0E-3, 0.01, 0.1};
    /** 不判定的原因 */
    public static final String[] REASONS = {"unloaded", "special-block", "fluid", "climbable", "inside-block", "bounce",
            "flying", "riding", "elytra", "entity-near", "velocity", "teleport", "attributes", "effects", "not-synced",
            "resync", "bedrock-legacy", "creative", "riptide", "camel-pose", "server-move"};

    public final PlayerSim sim = new PlayerSim();
    final PlayerSim candidate = new PlayerSim();
    final PlayerSim best = new PlayerSim();
    /** 推擠不能確定時沿用的狀態（加上推擠後模擬的結果） */
    final PlayerSim pushFallback = new PlayerSim();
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
