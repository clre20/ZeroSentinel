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

    private static final int VERSION = 3;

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
                out.writeInt(BlockShapes.flags(id));
                out.writeFloat(BlockShapes.friction(id));
                out.writeFloat(BlockShapes.speedFactor(id));
                out.writeFloat(BlockShapes.jumpFactor(id));
                out.writeFloat(BlockShapes.bounce(id));
                out.writeInt(BlockShapes.fluid(id));
                double[] s = BlockShapes.shape(id);
                out.writeShort(s.length);
                for (double v : s) {
                    out.writeDouble(v);
                }
            }
            for (double[] s : new double[][]{BlockShapes.scaffoldingStable(), BlockShapes.scaffoldingUnstableBottom(), BlockShapes.powderSnowFalling()}) {
                out.writeShort(s.length);
                for (double v : s) {
                    out.writeDouble(v);
                }
            }
        }
    }

    public static void load(Path file) throws IOException {
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(new GZIPInputStream(Files.newInputStream(file))))) {
            int version = in.readInt();
            if (version != VERSION && version != 2) {
                throw new IOException("不支援的方塊表版本");
            }
            int n = in.readInt();
            double[][] shapes = new double[n][];
            int[] flags = new int[n];
            String[] names = new String[n];
            float[] fr = new float[n], sp = new float[n], jp = new float[n], bo = new float[n];
            int[] fd = new int[n];
            for (int id = 0; id < n; id++) {
                names[id] = in.readUTF();
                flags[id] = in.readInt();
                fr[id] = in.readFloat();
                sp[id] = in.readFloat();
                jp[id] = in.readFloat();
                bo[id] = in.readFloat();
                fd[id] = version >= 3 ? in.readInt() : 0;
                double[] s = new double[in.readShort()];
                for (int k = 0; k < s.length; k++) {
                    s[k] = in.readDouble();
                }
                shapes[id] = s;
            }
            BlockShapes.setAll(shapes, flags, names, fr, sp, jp, bo, fd);
            if (version >= 3) {
                double[][] extra = new double[3][];
                for (int k = 0; k < 3; k++) {
                    extra[k] = new double[in.readShort()];
                    for (int i = 0; i < extra[k].length; i++) {
                        extra[k][i] = in.readDouble();
                    }
                }
                BlockShapes.setContextShapes(extra[0], extra[1], extra[2]);
            }
        }
    }
}
