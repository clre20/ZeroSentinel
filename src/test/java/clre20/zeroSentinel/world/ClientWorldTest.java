package clre20.zeroSentinel.world;

import com.github.retrooper.packetevents.protocol.world.chunk.BaseChunk;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ClientWorldTest {

    @Test
    void setGetUnloadAndSnapshot() throws Exception {
        ClientWorld w = new ClientWorld(100);
        assertEquals(ClientWorld.UNKNOWN, w.get(0, 64, 0));
        w.load(0, 0, new BaseChunk[24], -64);
        w.load(-1, 0, new BaseChunk[24], -64);
        assertEquals(0, w.get(5, 64, 5), "空區段是空氣");
        w.set(5, 64, 5, 1);
        w.set(-3, -60, 7, 42);
        w.set(5, 400, 5, 9);   // 超出世界高度：忽略
        assertEquals(1, w.get(5, 64, 5));
        assertEquals(42, w.get(-3, -60, 7));
        assertEquals(0, w.get(5, 400, 5));
        assertEquals(ClientWorld.UNKNOWN, w.get(40, 64, 0));

        byte[] snap = WorldSnapshot.encode(w, 0, 0, 1, (64 >> 4) - 2, 5);
        assertNotNull(snap);
        WorldSnapshot.Decoded d = WorldSnapshot.decode(snap);
        assertEquals(1, d.get(5, 64, 5));
        assertEquals(0, d.get(6, 64, 5));
        assertEquals(ClientWorld.UNKNOWN, d.get(20, 64, 5), "快照範圍內但沒載入的區塊");
        assertEquals(ClientWorld.UNKNOWN, d.get(5, -60, 5), "快照高度範圍外");

        w.unload(0, 0);
        assertEquals(ClientWorld.UNKNOWN, w.get(5, 64, 5));
        w.clear();
        assertEquals(0, w.columnCount());
    }

    @Test
    void maxColumns() {
        ClientWorld w = new ClientWorld(2);
        w.load(0, 0, new BaseChunk[1], 0);
        w.load(1, 0, new BaseChunk[1], 0);
        w.load(2, 0, new BaseChunk[1], 0);
        assertTrue(w.overflow());
        assertEquals(2, w.columnCount());
        assertEquals(ClientWorld.UNKNOWN, w.get(32, 0, 0));
    }

    @Test
    void predictions() {
        ClientWorld w = new ClientWorld(10);
        w.predict(1, 64, 1, 5);
        w.predict(-2, -60, 3, 6);
        assertTrue(w.isPredicted(1, 64, 1));
        assertTrue(w.isPredicted(-2, -60, 3));
        assertFalse(w.isPredicted(1, 65, 1));
        w.acknowledge(5);
        assertFalse(w.isPredicted(1, 64, 1));
        assertTrue(w.isPredicted(-2, -60, 3));
        for (int i = 0; i < 100; i++) {
            w.predict(i, 0, 0, 10 + i);
        }
        assertEquals(64, w.predictionCount());
        w.acknowledge(1000);
        assertEquals(0, w.predictionCount());
    }
}
