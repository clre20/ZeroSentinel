package clre20.zeroSentinel.check;

/**
 * 封包層檢查規則。所有規則都已用正常玩家的錄製（1.20～26.3、基岩版）試跑，0 次觸發。
 * <ul>
 *     <li>{@code crash = true}：防崩服 / 漏洞類，基岩版也檢查；{@code cancel = true} 時會取消封包（設定可關）。</li>
 *     <li>{@code crash = false}：異常封包類（原版客戶端不可能送出），基岩版預設不檢查。</li>
 * </ul>
 * 1.2.0～1.3.x 全部只通知管理員。1.4.0 起依 {@link Action}（設定 checks.packets.actions 可改）：
 * 防崩服類踢出、異常封包類警告扣信用、duplicate-sprint 只通知（曾出現 1 次原因不明的觸發）。
 */
public enum PacketRule {
    INVALID_POSITION("invalid-position", true, false, Action.KICK),
    INVALID_ROTATION("invalid-rotation", false, false, Action.WARN),
    INVALID_SLOT("invalid-slot", true, true, Action.KICK),
    DUPLICATE_SPRINT("duplicate-sprint", false, false, Action.ALERT),
    /** 視角封包的角度跟上一個完全相同（原版只在視角有變時才送；騎乘時每 tick 都送，不判定）；1.18.0 起，只通知 */
    DUPLICATE_ROTATION("duplicate-rotation", false, false, Action.ALERT),
    INVALID_TELEPORT_CONFIRM("invalid-teleport-confirm", false, false, Action.WARN),
    ILLEGAL_FLIGHT("illegal-flight", false, false, Action.WARN),
    ILLEGAL_CREATIVE("illegal-creative", false, true, Action.WARN),
    SELF_INTERACT("self-interact", false, true, Action.WARN),
    OVERSIZED_NAME("oversized-name", true, true, Action.KICK),
    OVERSIZED_TAB_COMPLETE("oversized-tab-complete", true, true, Action.KICK),
    OVERSIZED_PAYLOAD("oversized-payload", true, true, Action.KICK),
    OVERSIZED_BOOK("oversized-book", true, true, Action.KICK),
    OVERSIZED_SIGN("oversized-sign", true, true, Action.KICK);

    /** 觸發後的處理 */
    public enum Action {
        /** 只建立事件、錄製、通知管理員 */
        ALERT,
        /** 另外警告玩家並扣信用，不會因次數踢出（信用扣到門檻仍會踢出並拒絕進服） */
        WARN,
        /** 警告、扣信用，累積到次數踢出 */
        KICK;

        public static Action parse(String s, Action def) {
            if (s == null) {
                return def;
            }
            for (Action a : values()) {
                if (a.name().equalsIgnoreCase(s.trim())) {
                    return a;
                }
            }
            return def;
        }
    }

    private final String key;
    private final boolean crash;
    private final boolean cancel;
    private final Action defaultAction;

    PacketRule(String key, boolean crash, boolean cancel, Action defaultAction) {
        this.key = key;
        this.crash = crash;
        this.cancel = cancel;
        this.defaultAction = defaultAction;
    }

    public Action defaultAction() {
        return defaultAction;
    }

    /** 設定檔與訊息檔使用的 key */
    public String key() {
        return key;
    }

    public boolean crash() {
        return crash;
    }

    /** 觸發時是否取消封包（還要看設定 checks.packets.cancel） */
    public boolean cancel() {
        return cancel;
    }

    /** 事件分類名稱 */
    public String category() {
        return "Packet-" + key;
    }

    // ---------------- 無狀態判斷 ----------------

    /** 世界座標上限（原版世界邊界最大 2.9999984E7） */
    static final double MAX_XZ = 3.0E7;
    static final double MAX_Y = 2.0E7;

    static boolean invalidPosition(double x, double y, double z) {
        return !Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)
                || Math.abs(x) > MAX_XZ || Math.abs(z) > MAX_XZ || Math.abs(y) > MAX_Y;
    }

    /** 原版客戶端的 pitch 一定在 -90～90 之間 */
    static boolean invalidRotation(float yaw, float pitch) {
        return !Float.isFinite(yaw) || !Float.isFinite(pitch) || pitch > 90.0f || pitch < -90.0f;
    }

    static boolean invalidSlot(int slot) {
        return slot < 0 || slot > 8;
    }
}
