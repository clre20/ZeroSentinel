package clre20.zeroSentinel.world;

import com.github.retrooper.packetevents.protocol.world.chunk.BaseChunk;
import com.github.retrooper.packetevents.protocol.world.chunk.impl.v_1_18.Chunk_v1_18;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;

/**
 * 每位玩家的「客戶端看到的方塊世界」：只存客戶端已載入的區塊，區段沿用網路的調色盤格式（全空氣區段不佔空間）。
 * 只在該玩家的網路執行緒使用。方塊值為伺服器的全域方塊狀態 ID。
 */
public final class ClientWorld {

    /** 區塊還沒載入（或已卸載）：不能判定 */
    public static final int UNKNOWN = -1;

    /**
     * 原本是空氣、後來才放了方塊的區段（例如在天空蓋東西）：用簡單的 short 陣列，第一次寫入才配置。
     * 這種區段很少，不需要調色盤壓縮。
     */
    private static final class SparseSection {
        short[] ids;

        int get(int i) {
            return ids == null ? 0 : ids[i];
        }

        void set(int i, int id) {
            if (ids == null) {
                if (id == 0) {
                    return;
                }
                ids = new short[4096];
            }
            ids[i] = (short) id;
        }
    }

    private static final class Column {
        /** BaseChunk（區塊資料送來的）或 SparseSection 或 null（空氣） */
        final Object[] sections;
        final int minSection;

        Column(Object[] sections, int minSection) {
            this.sections = sections;
            this.minSection = minSection;
        }
    }

    private final Long2ObjectOpenHashMap<Column> columns = new Long2ObjectOpenHashMap<>();
    private final int maxColumns;
    private boolean overflow;

    public ClientWorld(int maxColumns) {
        this.maxColumns = maxColumns;
    }

    private static long key(int cx, int cz) {
        return ((long) cx << 32) | (cz & 0xFFFFFFFFL);
    }

    /** 載入區塊柱；sections[0] 是 minY 所在的區段 */
    public void load(int cx, int cz, BaseChunk[] sections, int minY) {
        if (columns.size() >= maxColumns && !columns.containsKey(key(cx, cz))) {
            // 超過上限：不再收新的區塊（那些區塊會是 UNKNOWN，不判定）
            overflow = true;
            return;
        }
        columns.put(key(cx, cz), new Column(java.util.Arrays.copyOf(sections, sections.length, Object[].class), minY >> 4));
    }

    public void unload(int cx, int cz) {
        columns.remove(key(cx, cz));
    }

    /** 重生 / 換維度：客戶端會重建整個世界 */
    public void clear() {
        columns.clear();
        predictions = 0;
        overflow = false;
    }

    public boolean isLoaded(int x, int z) {
        return columns.containsKey(key(x >> 4, z >> 4));
    }

    /** 方塊狀態 ID；區塊沒載入回傳 {@link #UNKNOWN}；高度超出世界範圍回傳 0（空氣） */
    public int get(int x, int y, int z) {
        Column c = columns.get(key(x >> 4, z >> 4));
        if (c == null) {
            return UNKNOWN;
        }
        int si = (y >> 4) - c.minSection;
        if (si < 0 || si >= c.sections.length) {
            return 0;
        }
        Object s = c.sections[si];
        if (s instanceof BaseChunk b) {
            return b.getBlockId(x & 15, y & 15, z & 15);
        }
        if (s instanceof SparseSection sp) {
            return sp.get(((y & 15) << 8) | ((z & 15) << 4) | (x & 15));
        }
        return 0;
    }

    /** 方塊變更；區塊沒載入時忽略（原版客戶端也會忽略） */
    public void set(int x, int y, int z, int stateId) {
        Column c = columns.get(key(x >> 4, z >> 4));
        if (c == null) {
            return;
        }
        int si = (y >> 4) - c.minSection;
        if (si < 0 || si >= c.sections.length) {
            return;
        }
        Object s = c.sections[si];
        if (s instanceof BaseChunk b) {
            b.set(x & 15, y & 15, z & 15, stateId);
            return;
        }
        SparseSection sp;
        if (s instanceof SparseSection existing) {
            sp = existing;
        } else {
            if (stateId == 0) {
                return;
            }
            sp = new SparseSection();
            c.sections[si] = sp;
        }
        sp.set(((y & 15) << 8) | ((z & 15) << 4) | (x & 15), stateId);
    }

    // ---------- 方塊預測 ----------
    // 26.x 客戶端挖 / 放方塊時先自己改世界，伺服器之後以 ACKNOWLEDGE_BLOCK_CHANGES（序號）確認，
    // 確認前客戶端看到的可能是預測的方塊，也可能是伺服器的：這些位置在模擬時新舊都要算合法。

    private static final int MAX_PREDICTIONS = 64;
    private final long[] predictedPos = new long[MAX_PREDICTIONS];
    private final int[] predictedSeq = new int[MAX_PREDICTIONS];
    private int predictions;

    private static long pos(int x, int y, int z) {
        return ((long) (x & 0x3FFFFFF) << 38) | ((long) (z & 0x3FFFFFF) << 12) | (y & 0xFFF);
    }

    /** 客戶端可能預測改變了 (x, y, z)，序號 seq */
    public void predict(int x, int y, int z, int seq) {
        if (predictions == MAX_PREDICTIONS) {
            // 滿了：丟掉最舊的（實際上客戶端很快就會收到確認，正常不會累積這麼多）
            System.arraycopy(predictedPos, 1, predictedPos, 0, MAX_PREDICTIONS - 1);
            System.arraycopy(predictedSeq, 1, predictedSeq, 0, MAX_PREDICTIONS - 1);
            predictions--;
        }
        predictedPos[predictions] = pos(x, y, z);
        predictedSeq[predictions] = seq;
        predictions++;
    }

    /** 伺服器確認到序號 seq（含）為止的預測 */
    public void acknowledge(int seq) {
        int k = 0;
        for (int i = 0; i < predictions; i++) {
            if (predictedSeq[i] > seq) {
                predictedPos[k] = predictedPos[i];
                predictedSeq[k] = predictedSeq[i];
                k++;
            }
        }
        predictions = k;
    }

    /** 這個位置還有未確認的預測 */
    public boolean isPredicted(int x, int y, int z) {
        if (predictions == 0) {
            return false;
        }
        long p = pos(x, y, z);
        for (int i = 0; i < predictions; i++) {
            if (predictedPos[i] == p) {
                return true;
            }
        }
        return false;
    }

    public int predictionCount() {
        return predictions;
    }

    public int columnCount() {
        return columns.size();
    }

    public boolean overflow() {
        return overflow;
    }

    /** 粗估記憶體（位元組）：每個非空區段的打包陣列＋調色盤＋物件開銷 */
    public long estimateBytes() {
        long bytes = 0;
        for (Column c : columns.values()) {
            bytes += 64 + 8L * c.sections.length;
            for (Object s : c.sections) {
                if (s instanceof SparseSection sp) {
                    bytes += 32 + (sp.ids == null ? 0 : 8192);
                } else if (s instanceof Chunk_v1_18 ch && !ch.isEmpty()) {
                    var data = ch.getChunkData();
                    bytes += 96;
                    if (data != null && data.storage != null) {
                        bytes += 16 + 8L * data.storage.getData().length;
                    }
                    var biome = ch.getBiomeData();
                    if (biome != null && biome.storage != null) {
                        bytes += 16 + 8L * biome.storage.getData().length;
                    }
                } else if (s != null) {
                    bytes += 96;
                }
            }
        }
        return bytes;
    }
}
