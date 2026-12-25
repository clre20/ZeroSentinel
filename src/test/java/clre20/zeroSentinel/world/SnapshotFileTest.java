package clre20.zeroSentinel.world;

import clre20.zeroSentinel.record.RecordEntry;
import clre20.zeroSentinel.record.RecordingReader;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;

/** 分析用：-Dzs.snapshot=<錄製檔>，列出世界快照內容 */
class SnapshotFileTest {
    @Test
    void read() throws Exception {
        String f = System.getProperty("zs.snapshot");
        Assumptions.assumeTrue(f != null);
        try (RecordingReader r = new RecordingReader(Path.of(f))) {
            RecordEntry e;
            while ((e = r.next()) != null) {
                if (e.direction() == RecordEntry.META && e.packetId() == RecordEntry.META_WORLD_SNAPSHOT) {
                    WorldSnapshot.Decoded d = WorldSnapshot.decode(e.payload());
                    System.out.printf("[snap] at %.3fs bytes %d center %d,%d r %d sections %d..%d%n", e.timeMicros() / 1e6,
                            e.payload().length, d.cx, d.cz, d.radius, d.sectionMin, d.sectionMin + d.sections - 1);
                    for (int y = 198; y <= 202; y++) {
                        StringBuilder sb = new StringBuilder();
                        for (int x = 994; x <= 1016; x++) {
                            int id = d.get(x, y, 1000);
                            sb.append(id == 0 ? '.' : id < 0 ? '?' : '#');
                        }
                        System.out.println("[snap] y" + y + " " + sb);
                    }
                }
            }
        }
    }
}
