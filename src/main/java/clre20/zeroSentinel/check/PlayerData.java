package clre20.zeroSentinel.check;

import java.util.UUID;

/**
 * 單一玩家的檢查狀態。
 * <ul>
 *     <li>volatile 欄位由 netty 執行緒寫入（收到封包時），主執行緒讀取。</li>
 *     <li>其他欄位只在主執行緒使用。</li>
 * </ul>
 * 只存 UUID 與數值，不持有 Player 物件。
 */
public final class PlayerData {

    private final UUID uuid;
    private final String name;
    private final boolean bedrock;
    private final int protocol;
    private final long joinNanos;

    /** 最後一次收到移動 / tick 結束類封包的時間 */
    volatile long lastMoveNanos;
    /** 最後一次收到任何封包的時間 */
    volatile long lastAnyNanos;
    /** 最後一次收到「需要遊戲主程式」的封包（聊天、指令、點擊、攻擊…）的時間；卡住的客戶端送不出這類封包 */
    volatile long lastActiveNanos = Long.MIN_VALUE / 2;
    /** 這個時間之前不檢查（進服、切換世界、重生） */
    volatile long exemptUntilNanos;
    /** 客戶端已回報載入完成（1.21.4 起的 PLAYER_LOADED，或已送過移動封包） */
    volatile boolean loaded;
    /** 這次連線是否送過任何移動 / tick 結束類封包 */
    volatile boolean movedOnce;

    /** PING / PONG 狀態 */
    private final TransactionState transaction = new TransactionState();
    /** 封包檢查狀態（netty 執行緒） */
    private final PacketCheckState packets = new PacketCheckState();
    /** PacketEvents 的 User（只用來送 PING；玩家離線時整個 PlayerData 移除） */
    /** Reach：客戶端看得到的實體（netty 執行緒） */
    private final clre20.zeroSentinel.check.reach.EntityTracker entities = new clre20.zeroSentinel.check.reach.EntityTracker();
    private double reportedX, reportedY, reportedZ;
    private boolean hasReportedPosition;
    private long reportedPositionNanos;
    private long lastTeleportSentNanos = Long.MIN_VALUE / 2;
    private final clre20.zeroSentinel.check.reach.CombatState combat = new clre20.zeroSentinel.check.reach.CombatState();
    final AlertThrottle reachAlerts = new AlertThrottle();
    final AlertThrottle bedrockReachAlerts = new AlertThrottle();
    final AlertThrottle hitboxAlerts = new AlertThrottle();
    final AlertThrottle movementAlerts = new AlertThrottle();
    final AlertThrottle postAlerts = new AlertThrottle();

    public clre20.zeroSentinel.check.reach.EntityTracker entities() {
        return entities;
    }

    void setReportedPosition(double x, double y, double z) {
        reportedX = x;
        reportedY = y;
        reportedZ = z;
        hasReportedPosition = true;
        reportedPositionNanos = System.nanoTime();
        combat.onPosition(x, y, z);
    }

    boolean hasReportedPosition() {
        return hasReportedPosition;
    }

    long reportedPositionNanos() {
        return reportedPositionNanos;
    }

    double reportedX() {
        return reportedX;
    }

    double reportedY() {
        return reportedY;
    }

    double reportedZ() {
        return reportedZ;
    }

    long lastTeleportSentNanos() {
        return lastTeleportSentNanos;
    }

    void setLastTeleportSentNanos(long t) {
        lastTeleportSentNanos = t;
    }

    /** Reach 判定用的暫存碰撞箱（Hitboxes 關閉或基岩版時） */
    private final double[] scratchBoxes = new double[clre20.zeroSentinel.check.reach.EntityTracker.MAX_BOXES * 6];

    double[] scratchBoxes() {
        return scratchBoxes;
    }

    /** 世界副本（netty 執行緒；第一次用到時建立，離線隨 PlayerData 釋放） */
    private clre20.zeroSentinel.world.ClientWorld world;

    public clre20.zeroSentinel.world.ClientWorld world(int maxChunks) {
        if (world == null) {
            world = new clre20.zeroSentinel.world.ClientWorld(maxChunks);
        }
        return world;
    }

    /** 可能還沒建立（null） */
    public clre20.zeroSentinel.world.ClientWorld worldOrNull() {
        return world;
    }

    /** 移動模擬（netty 執行緒；第一次用到時建立） */
    private MovementState movement;
    private long movementDebugNanos = Long.MIN_VALUE / 2;

    public MovementState movement() {
        if (movement == null) {
            MovementState m = new MovementState();
                        // 1.21.5～1.21.11（協議 770～774，經 ViaBackwards）用 1.21.11 的物理，再依版本調整
            boolean v121 = protocol >= MovementCheck.PROTOCOL_1_21_5 && protocol <= MovementCheck.PROTOCOL_1_21_11;
            m.sim.v121 = v121;
            m.horseSim.v121 = v121;
            m.sim.protocol121 = protocol;
            m.horseSim.protocol121 = protocol;
            movement = m;
        }
        return movement;
    }

    public MovementState movementOrNull() {
        return movement;
    }

    /** 移動除錯輸出每位玩家每秒最多 5 行 */
    boolean movementDebugAllowed(long nowNanos) {
        if (nowNanos - movementDebugNanos < 200_000_000L) {
            return false;
        }
        movementDebugNanos = nowNanos;
        return true;
    }

    /** 最後一次攻擊的時間（網路執行緒寫入、transaction 執行緒讀取） */
    private volatile long lastAttackNanos = Long.MIN_VALUE / 2;

    long lastAttackNanos() {
        return lastAttackNanos;
    }

    void markAttack(long nowNanos) {
        lastAttackNanos = nowNanos;
    }

    public clre20.zeroSentinel.check.reach.CombatState combat() {
        return combat;
    }

    /** 封包規則的違規次數（主執行緒） */
    public final int[] packetVl = new int[PacketRule.values().length];
    public final long[] packetVlLastMillis = new long[PacketRule.values().length];

    /** Timer 檢查（netty 執行緒） */
    private final TimerState timer = new TimerState();
    private long timerReportNanos = Long.MIN_VALUE / 2;
    private int timerPending;

    private volatile Object peUser;
    /** 玩家自己的實體 ID */
    private volatile int entityId = Integer.MIN_VALUE;

    // ---- 主執行緒 ----
    int clientReportVl;
    /** 已因客戶端無回應被踢出（避免同一次連線重複處理） */
    boolean frozenKicked;
    long clientReportLastFlagNanos = Long.MIN_VALUE / 2;
    long clientReportLastViolationMillis;

    public PlayerData(UUID uuid, String name, boolean bedrock, int protocol, long nowNanos, long graceNanos) {
        this.uuid = uuid;
        this.name = name;
        this.bedrock = bedrock;
        this.protocol = protocol;
        this.joinNanos = nowNanos;
        this.lastMoveNanos = nowNanos;
        this.lastAnyNanos = nowNanos;
        this.exemptUntilNanos = nowNanos + graceNanos;
    }

    public UUID uuid() {
        return uuid;
    }

    public String name() {
        return name;
    }

    public boolean bedrock() {
        return bedrock;
    }

    public int protocol() {
        return protocol;
    }

    public long joinNanos() {
        return joinNanos;
    }

    public boolean loaded() {
        return loaded;
    }

    public long lastMoveNanos() {
        return lastMoveNanos;
    }

    public long lastAnyNanos() {
        return lastAnyNanos;
    }

    public TransactionState transaction() {
        return transaction;
    }

    public PacketCheckState packets() {
        return packets;
    }

    public TimerState timer() {
        return timer;
    }

    /** Timer 回報節流（netty 執行緒）：interval 內只回報一次，期間次數累加 */
    int timerReport(long nowNanos, long intervalNanos) {
        timerPending++;
        if (nowNanos - timerReportNanos < intervalNanos) {
            return 0;
        }
        timerReportNanos = nowNanos;
        int n = timerPending;
        timerPending = 0;
        return n;
    }

    private long ttReportNanos = Long.MIN_VALUE / 2;
    /** PING 未回應期間連續收到的 tick 數（netty 執行緒） */
    int ttTicksOver;
    private int ttPending;

    /** PING 未回應的回報節流（netty 執行緒） */
    int transactionTimeoutReport(long nowNanos, long intervalNanos) {
        ttPending++;
        if (nowNanos - ttReportNanos < intervalNanos) {
            return 0;
        }
        ttReportNanos = nowNanos;
        int n = ttPending;
        ttPending = 0;
        return n;
    }

    public long exemptUntilNanos() {
        return exemptUntilNanos;
    }

    public Object peUser() {
        return peUser;
    }

    public void setPeUser(Object user) {
        this.peUser = user;
    }

    public int entityId() {
        return entityId;
    }

    public void setEntityId(int id) {
        this.entityId = id;
        entities.setSelf(id);
    }

    public void exemptFor(long nowNanos, long graceNanos) {
        exemptUntilNanos = Math.max(exemptUntilNanos, nowNanos + graceNanos);
    }

    public long lastActiveNanos() {
        return lastActiveNanos;
    }

    /** 封包更新（netty 執行緒） */
    void onPacket(long nowNanos, boolean movement, boolean loadedPacket) {
        onPacket(nowNanos, movement, loadedPacket, false);
    }

    /** 封包更新（netty 執行緒） */
    void onPacket(long nowNanos, boolean movement, boolean loadedPacket, boolean active) {
        lastAnyNanos = nowNanos;
        if (active) {
            lastActiveNanos = nowNanos;
        }
        if (movement) {
            lastMoveNanos = nowNanos;
            loaded = true;
            movedOnce = true;
        }
        if (loadedPacket) {
            loaded = true;
        }
    }
}
