package clre20.zeroSentinel.world;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/** 方塊表匯出 / 匯入（離線重跑錄製檔時使用，伺服器上的方塊表由 /zs debug shapes 匯出） */
public final class BlockShapesIO {

    private static final int VERSION = 1;

    private BlockShapesIO() {
    }

    public static void save(Path file) throws IOException {
        Files.createDirectories(file.getParent());
        try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(new GZIPOutputStream(Files.newOutputStream(file))))) {
            int n = BlockShapes.size();
            out.writeInt(VERSION);
            out.writeInt(n);
            for (int id = 0; id < n; id++) {
                out.writeUTF(BlockShapes.name(id));
                out.writeByte(BlockShapes.flags(id));
                out.writeFloat(BlockShapes.friction(id));
                out.writeFloat(BlockShapes.speedFactor(id));
                out.writeFloat(BlockShapes.jumpFactor(id));
                out.writeFloat(BlockShapes.bounce(id));
                double[] s = BlockShapes.shape(id);
                out.writeShort(s.length);
                for (double v : s) {
                    out.writeDouble(v);
                }
            }
        }
    }

    public static void load(Path file) throws IOException {
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(new GZIPInputStream(Files.newInputStream(file))))) {
            if (in.readInt() != VERSION) {
                throw new IOException("不支援的方塊表版本");
            }
            int n = in.readInt();
            double[][] shapes = new double[n][];
            byte[] flags = new byte[n];
            String[] names = new String[n];
            float[] fr = new float[n], sp = new float[n], jp = new float[n], bo = new float[n];
            for (int id = 0; id < n; id++) {
                names[id] = in.readUTF();
                flags[id] = in.readByte();
                fr[id] = in.readFloat();
                sp[id] = in.readFloat();
                jp[id] = in.readFloat();
                bo[id] = in.readFloat();
                double[] s = new double[in.readShort()];
                for (int k = 0; k < s.length; k++) {
                    s[k] = in.readDouble();
                }
                shapes[id] = s;
            }
            BlockShapes.setAll(shapes, flags, names, fr, sp, jp, bo);
        }
    }
}
