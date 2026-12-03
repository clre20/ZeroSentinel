package clre20.zeroSentinel.check;

/**
 * Timer（加速）檢查的狀態。不依賴 Bukkit 與 PacketEvents，可單獨用錄製檔回放測試。
 * <p>
 * 原理：客戶端每個遊戲 tick 結束都會送一個 CLIENT_TICK_END（26.x 與 1.21.2 起）。把每個 tick 當成 50 毫秒累加成
 * 「客戶端時間」，客戶端時間不可能超過伺服器收到封包的時間；超過就代表遊戲跑得比正常快。
 * <ul>
 *     <li>客戶端時間的下限是「最後一個被回應的 PING 的送出時間 − 容許值」：網路或伺服器停頓時封包會一次湧入，
 *     但 PING 的回應也在同一條連線上依序抵達，下限只會推進到客戶端確實處理過的時間點，所以湧入不會被當成加速。</li>
 *     <li>還沒收到任何 PING 回應時不判定。</li>
 *     <li>每次判定違規就把那 50 毫秒退回，持續加速時每個多出來的 tick 各算一次。</li>
 * </ul>
 * 只在該玩家的 netty 執行緒使用，不需同步。
 */
public final class TimerState {

    private static final long TICK_NANOS = 50_000_000L;

    private long clockFloor = Long.MIN_VALUE;
    private boolean hasFloor;
    private long virtual;
    private boolean started;

    /** 收到 PING 回應：客戶端已處理到這個 PING 的送出時間 */
    public void onClock(long sentNanos) {
        if (!hasFloor || sentNanos > clockFloor) {
            clockFloor = sentNanos;
            hasFloor = true;
        }
    }

    /**
     * 收到一個 tick 結束封包。
     *
     * @return true = 這個 tick 比真實時間快（違規）
     */
    public boolean onTick(long nowNanos, long driftNanos) {
        if (!hasFloor) {
            return false;
        }
        long floor = clockFloor - driftNanos;
        if (!started) {
            virtual = floor;
            started = true;
        }
        virtual += TICK_NANOS;
        boolean flag = virtual > nowNanos;
        if (flag) {
            virtual -= TICK_NANOS;
        }
        if (virtual < floor) {
            virtual = floor;
        }
        return flag;
    }

    /** 豁免期間（進服、切換世界、伺服器停頓）：重新從下限開始累計 */
    public void reset() {
        started = false;
    }
}
