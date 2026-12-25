package clre20.zeroSentinel.perf;

import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;

/**
 * 量測各段封包處理的耗時（/zs perf）。
 * <ul>
 *     <li>每個區段都計次；耗時只抽樣（每條執行緒每 16 次量 1 次），量測本身的成本約為每封包數奈秒。</li>
 *     <li>不保存任何玩家或封包資料，只有固定數量的計數器。</li>
 * </ul>
 */
public final class PerfStats {

    /** 量測區段 */
    public enum Section {
        RECORD_IN("record-in"),
        RECORD_OUT("record-out"),
        CLIENT_REPORT("client-report"),
        CHECK_IN("check-in"),
        CHECK_OUT("check-out"),
        TRANSACTION("transaction");

        private final String key;

        Section(String key) {
            this.key = key;
        }

        public String key() {
            return key;
        }
    }

    private static final int SAMPLE_MASK = 15;
    private static final int N = Section.values().length;
    public static final PerfStats INSTANCE = new PerfStats();

    private final LongAdder[] calls = new LongAdder[N];
    private final LongAdder[] samples = new LongAdder[N];
    private final LongAdder[] totalNanos = new LongAdder[N];
    private final AtomicLong[] maxNanos = new AtomicLong[N];
    private final ThreadLocal<int[]> counters = ThreadLocal.withInitial(() -> new int[N]);
    private volatile long sinceNanos = System.nanoTime();
    private volatile boolean enabled = true;

    private PerfStats() {
        for (int i = 0; i < N; i++) {
            calls[i] = new LongAdder();
            samples[i] = new LongAdder();
            totalNanos[i] = new LongAdder();
            maxNanos[i] = new AtomicLong();
        }
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public boolean enabled() {
        return enabled;
    }

    /** 區段開始；回傳 0 代表這次不量測 */
    public long start(Section s) {
        if (!enabled) {
            return 0;
        }
        int i = s.ordinal();
        calls[i].increment();
        int[] c = counters.get();
        if ((++c[i] & SAMPLE_MASK) != 0) {
            return 0;
        }
        return System.nanoTime();
    }

    public void end(Section s, long startNanos) {
        if (startNanos == 0) {
            return;
        }
        long d = System.nanoTime() - startNanos;
        int i = s.ordinal();
        samples[i].increment();
        totalNanos[i].add(d);
        AtomicLong m = maxNanos[i];
        long cur;
        while (d > (cur = m.get()) && !m.compareAndSet(cur, d)) {
            // 重試
        }
    }

    public void reset() {
        for (int i = 0; i < N; i++) {
            calls[i].reset();
            samples[i].reset();
            totalNanos[i].reset();
            maxNanos[i].set(0);
        }
        sinceNanos = System.nanoTime();
    }

    /** 一個區段的統計 */
    public record Row(Section section, long calls, double avgMicros, double maxMicros, double perSecond,
                      double cpuPercent) {
    }

    public Row[] snapshot() {
        double elapsedSec = Math.max(1e-3, (System.nanoTime() - sinceNanos) / 1e9);
        Row[] rows = new Row[N];
        for (Section s : Section.values()) {
            int i = s.ordinal();
            long c = calls[i].sum();
            long n = samples[i].sum();
            double avgNs = n == 0 ? 0 : (double) totalNanos[i].sum() / n;
            rows[i] = new Row(s, c, avgNs / 1000.0, maxNanos[i].get() / 1000.0, c / elapsedSec,
                    c * avgNs / (elapsedSec * 1e9) * 100.0);
        }
        return rows;
    }

    public double elapsedSeconds() {
        return (System.nanoTime() - sinceNanos) / 1e9;
    }
}
