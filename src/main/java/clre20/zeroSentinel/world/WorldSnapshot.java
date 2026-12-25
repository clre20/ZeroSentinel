package clre20.zeroSentinel.world;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

/**
 * 世界快照：錄製開始時把玩家周圍的方塊寫進錄製檔，讓錄製檔可以離線重跑移動模擬。
 * <p>
 * 格式（版本 1）：byte 版本、int 中心區塊 x、z、byte 半徑、int 最低區段、byte 區段數，
 * 之後每個區塊柱：bool 是否已載入；已載入時每個區段：varint 調色盤數量 n（0 = 全空氣），
 * n 個 varint 方塊狀態 ID，n > 1 時 4096 個索引（n ≤ 256 用 1 byte，否則 2 byte），順序 y→z→x。
 * 錄製檔整體會再 gzip，重複的區段壓縮後很小。
 */
public final class WorldSnapshot {

    public static final int VERSION = 1;
    /** 最多寫入的資料量（避免異常情況寫出超大的快照） */
    private static final int MAX_BYTES = 4 * 1024 * 1024;

    private WorldSnapshot() {
    }

    /**
     * 以 (cx, cz) 為中心、半徑 radius 個區塊，y 從 sectionMin 起 sections 個區段。只在該玩家的網路執行緒呼叫。
     *
     * @return 快照；超過大小上限時回傳 null
     */
    public static byte[] encode(ClientWorld world, int cx, int cz, int radius, int sectionMin, int sections) {
        try {
            ByteArrayOutputStream bout = new ByteArrayOutputStream(64 * 1024);
            DataOutputStream out = new DataOutputStream(bout);
            out.writeByte(VERSION);
            out.writeInt(cx);
            out.writeInt(cz);
            out.writeByte(radius);
            out.writeInt(sectionMin);
            out.writeByte(sections);
            int[] ids = new int[4096];
            Map<Integer, Integer> palette = new HashMap<>();
            int[] order = new int[4096];
            for (int x = cx - radius; x <= cx + radius; x++) {
                for (int z = cz - radius; z <= cz + radius; z++) {
                    boolean loaded = world.isLoaded(x << 4, z << 4);
                    out.writeBoolean(loaded);
                    if (!loaded) {
                        continue;
                    }
                    for (int s = 0; s < sections; s++) {
                        int baseY = (sectionMin + s) << 4;
                        palette.clear();
                        int n = 0;
                        int i = 0;
                        for (int y = 0; y < 16; y++) {
                            for (int lz = 0; lz < 16; lz++) {
                                for (int lx = 0; lx < 16; lx++) {
                                    int id = world.get((x << 4) + lx, baseY + y, (z << 4) + lz);
                                    if (id < 0) {
                                        id = 0;
                                    }
                                    ids[i++] = id;
                                    if (!palette.containsKey(id)) {
                                        palette.put(id, n);
                                        order[n++] = id;
                                    }
                                }
                            }
                        }
                        if (n == 1 && order[0] == 0) {
                            writeVarInt(out, 0);
                            continue;
                        }
                        writeVarInt(out, n);
                        for (int k = 0; k < n; k++) {
                            writeVarInt(out, order[k]);
                        }
                        if (n > 1) {
                            for (int k = 0; k < 4096; k++) {
                                int idx = palette.get(ids[k]);
                                if (n <= 256) {
                                    out.writeByte(idx);
                                } else {
                                    out.writeShort(idx);
                                }
                            }
                        }
                        if (bout.size() > MAX_BYTES) {
                            return null;
                        }
                    }
                }
            }
            out.flush();
            return bout.toByteArray();
        } catch (IOException e) {
            return null;
        }
    }

    /** 解出的快照（回放用） */
    public static final class Decoded {
        public final int cx, cz, radius, sectionMin, sections;
        private final Map<Long, int[]> sectionsByKey = new HashMap<>();
        private final java.util.Set<Long> loaded = new java.util.HashSet<>();

        Decoded(int cx, int cz, int radius, int sectionMin, int sections) {
            this.cx = cx;
            this.cz = cz;
            this.radius = radius;
            this.sectionMin = sectionMin;
            this.sections = sections;
        }

        private static long key(int x, int z) {
            return ((long) x << 32) | (z & 0xFFFFFFFFL);
        }

        /** 方塊；不在快照範圍或區塊未載入回傳 {@link ClientWorld#UNKNOWN} */
        public int get(int x, int y, int z) {
            int chx = x >> 4, chz = z >> 4;
            if (!loaded.contains(key(chx, chz))) {
                return ClientWorld.UNKNOWN;
            }
            int s = (y >> 4) - sectionMin;
            if (s < 0 || s >= sections) {
                return ClientWorld.UNKNOWN;
            }
            int[] arr = sectionsByKey.get(key(chx, chz) * 64 + s);
            if (arr == null) {
                return 0;
            }
            return arr[((y & 15) << 8) | ((z & 15) << 4) | (x & 15)];
        }
    }

    public static Decoded decode(byte[] data) throws IOException {
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(data));
        int version = in.readUnsignedByte();
        if (version != VERSION) {
            throw new IOException("不支援的快照版本：" + version);
        }
        Decoded d = new Decoded(in.readInt(), in.readInt(), in.readUnsignedByte(), in.readInt(), in.readUnsignedByte());
        for (int x = d.cx - d.radius; x <= d.cx + d.radius; x++) {
            for (int z = d.cz - d.radius; z <= d.cz + d.radius; z++) {
                if (!in.readBoolean()) {
                    continue;
                }
                d.loaded.add(Decoded.key(x, z));
                for (int s = 0; s < d.sections; s++) {
                    int n = readVarInt(in);
                    if (n == 0) {
                        continue;
                    }
                    int[] palette = new int[n];
                    for (int k = 0; k < n; k++) {
                        palette[k] = readVarInt(in);
                    }
                    int[] arr = new int[4096];
                    if (n == 1) {
                        java.util.Arrays.fill(arr, palette[0]);
                    } else {
                        for (int k = 0; k < 4096; k++) {
                            arr[k] = palette[n <= 256 ? in.readUnsignedByte() : in.readUnsignedShort()];
                        }
                    }
                    d.sectionsByKey.put(Decoded.key(x, z) * 64 + s, arr);
                }
            }
        }
        return d;
    }

    private static void writeVarInt(DataOutputStream out, int v) throws IOException {
        while ((v & ~0x7F) != 0) {
            out.writeByte((v & 0x7F) | 0x80);
            v >>>= 7;
        }
        out.writeByte(v);
    }

    private static int readVarInt(DataInputStream in) throws IOException {
        int v = 0, shift = 0, b;
        do {
            b = in.readUnsignedByte();
            v |= (b & 0x7F) << shift;
            shift += 7;
        } while ((b & 0x80) != 0 && shift < 35);
        return v;
    }
}
