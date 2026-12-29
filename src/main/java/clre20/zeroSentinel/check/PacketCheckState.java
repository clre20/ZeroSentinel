package clre20.zeroSentinel.check;

/**
 * 單一玩家的封包檢查狀態（只在該玩家的 netty 執行緒使用，不需同步）。
 * 不依賴 Bukkit 與 PacketEvents，可單獨測試。
 */
public final class PacketCheckState {

    private static final int TELEPORT_RING = 16;

    /** -1 = 未知、0 = 沒在疾跑、1 = 疾跑中 */
    private int sprinting = -1;
    private final int[] teleportIds = new int[TELEPORT_RING];
    private int teleportCount;
    private int maxTeleportId = Integer.MIN_VALUE;

    private final long[] lastReportNanos = new long[PacketRule.values().length];
    private final int[] pendingCounts = new int[PacketRule.values().length];

    public PacketCheckState() {
        java.util.Arrays.fill(lastReportNanos, Long.MIN_VALUE / 2);
    }

    /**
     * 客戶端切換手持格。重複送出同一格不判定：MiniHUD、Tweakeroo、Litematica 等合法模組都會這樣做（2026-11-26 回饋分析）。
     */
    PacketRule onHeldSlot(int slot) {
        return PacketRule.invalidSlot(slot) ? PacketRule.INVALID_SLOT : null;
    }

    /** 客戶端開始 / 停止疾跑 */
    PacketRule onSprint(boolean start) {
        int now = start ? 1 : 0;
        boolean dup = sprinting == now;
        sprinting = now;
        return dup ? PacketRule.DUPLICATE_SPRINT : null;
    }

    private float lastYaw, lastPitch;
    private boolean hasRotation;
    /** 下一個視角封包不判定（確認傳送後客戶端會回報一次位置與視角，可能跟上一次相同） */
    private boolean skipNextRotation = true;
    /** 這個時間之前的視角封包不判定（伺服器剛設定過視角、剛下坐騎） */
    private long rotationExemptUntil;

    /** 伺服器設定玩家視角（傳送、/rotate、面向某處）或玩家上下坐騎：lag 時間內不判定，之後的第一個也不判定 */
    void exemptRotation(long until) {
        if (until - rotationExemptUntil > 0) {
            rotationExemptUntil = until;
        }
        skipNextRotation = true;
    }

    /**
     * 客戶端回報視角。exempt = 呼叫端判斷不檢查（基岩版、舊版客戶端、騎乘中），角度仍會記錄。
     */
    PacketRule onRotation(float yaw, float pitch, long now, boolean exempt) {
        PacketRule r = null;
        if (!exempt && hasRotation && !skipNextRotation && now - rotationExemptUntil > 0) {
            // 不檢查「視角大幅跳動」：Tweakeroo 等合法模組放方塊時會先送一個指定方向的視角再送回原本的（正式服錄製實測）
            if (yaw == lastYaw && pitch == lastPitch) {
                r = PacketRule.DUPLICATE_ROTATION;
            }
        }
        skipNextRotation = false;
        lastYaw = yaw;
        lastPitch = pitch;
        hasRotation = true;
        return r;
    }

    /** 伺服器送出傳送 */
    void onTeleportSent(int id) {
        teleportIds[teleportCount++ % TELEPORT_RING] = id;
        if (id > maxTeleportId) {
            maxTeleportId = id;
        }
    }

    /**
     * 客戶端確認傳送：確認一個比伺服器送過的都還新的 ID 是不可能的（較舊、已不在紀錄中的 ID 不判定）。
     */
    PacketRule onTeleportConfirm(int id) {
        skipNextRotation = true;
        if (teleportCount == 0) {
            return null;
        }
        int n = Math.min(teleportCount, TELEPORT_RING);
        for (int i = 0; i < n; i++) {
            if (teleportIds[i] == id) {
                return null;
            }
        }
        return id > maxTeleportId ? PacketRule.INVALID_TELEPORT_CONFIRM : null;
    }

    /**
     * 回報節流：同一規則在 interval 內只回報一次，期間的次數累加到下一次回報。
     *
     * @return 這次要回報的累計次數；0 = 這次不回報
     */
    int report(PacketRule rule, long nowNanos, long intervalNanos) {
        int i = rule.ordinal();
        pendingCounts[i]++;
        if (nowNanos - lastReportNanos[i] < intervalNanos) {
            return 0;
        }
        lastReportNanos[i] = nowNanos;
        int count = pendingCounts[i];
        pendingCounts[i] = 0;
        return count;
    }
}
