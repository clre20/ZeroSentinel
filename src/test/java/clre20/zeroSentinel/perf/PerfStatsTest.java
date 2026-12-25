package clre20.zeroSentinel.perf;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PerfStatsTest {

    @Test
    void countsAndSamples() {
        PerfStats p = PerfStats.INSTANCE;
        p.setEnabled(true);
        p.reset();
        for (int i = 0; i < 1600; i++) {
            long t = p.start(PerfStats.Section.CHECK_IN);
            p.end(PerfStats.Section.CHECK_IN, t);
        }
        PerfStats.Row r = p.snapshot()[PerfStats.Section.CHECK_IN.ordinal()];
        assertEquals(1600, r.calls());
        assertTrue(r.avgMicros() >= 0);
        p.setEnabled(false);
        assertEquals(0, p.start(PerfStats.Section.CHECK_IN));
        p.setEnabled(true);
        p.reset();
        assertEquals(0, p.snapshot()[PerfStats.Section.CHECK_IN.ordinal()].calls());
    }
}
