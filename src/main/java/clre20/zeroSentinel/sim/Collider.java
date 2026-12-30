package clre20.zeroSentinel.sim;

import clre20.zeroSentinel.world.BlockShapes;

/**
 * 方塊碰撞（移植自原版 Entity.collide / Shapes.collide / VoxelShape.collideX）。
 * 收集查詢範圍內的方塊碰撞箱到可重用的陣列，依方塊分組（原版是每個方塊一個 VoxelShape）。
 * 一個玩家一份，只在該玩家的網路執行緒使用。
 */
public final class Collider {

    /** 範圍內有區塊沒載入 */
    public static final int UNKNOWN = 1;
    /** 範圍內有跟周圍有關的方塊（鷹架、細雪…）或進入時會改變移動的方塊 */
    public static final int SPECIAL = 2;

    private static final double EPS = 1.0E-7;

    double[] boxes = new double[6 * 64];
    /** 每個方塊（shape）的碰撞箱結束位置（boxes 的碰撞箱索引） */
    int[] groupEnd = new int[64];
    /** 每個方塊的座標與狀態 ID */
    int[] groupX = new int[64], groupY = new int[64], groupZ = new int[64], groupId = new int[64];
    int boxCount;
    int groupCount;
    /** 最近一次 gather 的狀況（UNKNOWN / SPECIAL 位元） */
    public int status;

    // ---- 碰撞情境（EntityCollisionContext）：鷹架、細雪的碰撞箱跟實體位置有關 ----
    /** 實體腳底高度（建立情境時的 getY） */
    public double ctxBottom;
    /** 正在往下（潛行鍵） */
    public boolean ctxDescending;
    public double ctxFallDistance;
    /** 穿著皮革靴（可以站在細雪上） */
    public boolean ctxLeatherBoots;
    /** 情境來源（每次查詢時讀取它目前的位置、潛行、掉落距離） */
    private final PlayerSim owner;

    public Collider() {
        this(null);
    }

    public Collider(PlayerSim owner) {
        this.owner = owner;
    }

    /** 熾足獸：岩漿源頭方塊上方可以站（LiquidBlock.getCollisionShape 的 STABLE_SHAPE，高 0.5） */
    private boolean ctxStandOnLava;
    private static final double[] LAVA_STABLE = {0, 0, 0, 1, 0.5, 1};

    private void readContext() {
        if (owner != null) {
            ctxBottom = owner.y;
            ctxDescending = owner.curShift;
            ctxFallDistance = owner.fallDistance;
            ctxLeatherBoots = owner.leatherBoots;
            ctxStandOnLava = owner.mount && owner.mountType == 5;
        }
    }

    /** 以目前情境計算某個鷹架 / 細雪的碰撞箱 */
    public double[] contextShapeNow(int id, int by) {
        readContext();
        return contextShape(id, BlockShapes.flags(id), by);
    }

    public static boolean isFull(double[] shape) {
        return shape == FULL;
    }

    /**
     * 收集與查詢範圍相交的方塊碰撞箱（原版 BlockCollisions：範圍外擴 1 格找方塊，再只留跟範圍相交的形狀）。
     */
    public void gather(BlockSource world, double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
        boxCount = 0;
        groupCount = 0;
        status = 0;
        readContext();
        // 座標不是有限值或超出世界範圍（異常封包）：不判定，也避免整數溢位造成超大迴圈
        if (!(Math.abs(minX) < 3.0E7 && Math.abs(maxX) < 3.0E7 && Math.abs(minZ) < 3.0E7 && Math.abs(maxZ) < 3.0E7
                && Math.abs(minY) < 1.0E5 && Math.abs(maxY) < 1.0E5)) {
            status |= UNKNOWN;
            return;
        }
        int x0 = SimMath.floor(minX - EPS) - 1, x1 = SimMath.floor(maxX + EPS) + 1;
        int y0 = SimMath.floor(minY - EPS) - 1, y1 = SimMath.floor(maxY + EPS) + 1;
        int z0 = SimMath.floor(minZ - EPS) - 1, z1 = SimMath.floor(maxZ + EPS) + 1;
        if ((long) (x1 - x0 + 1) * (y1 - y0 + 1) * (z1 - z0 + 1) > 4096) {
            // 異常大的範圍（例如瞬移幾十格）：不判定
            status |= UNKNOWN;
            return;
        }
        for (int x = x0; x <= x1; x++) {
            for (int z = z0; z <= z1; z++) {
                for (int y = y0; y <= y1; y++) {
                    int id = world.block(x, y, z);
                    if (id < 0) {
                        status |= UNKNOWN;
                        continue;
                    }
                    if (id == 0) {
                        continue;
                    }
                    double[] shape = BlockShapes.shape(id);
                    if (shape == null) {
                        status |= UNKNOWN;
                        continue;
                    }
                    int cf = BlockShapes.flags(id);
                    if ((cf & (BlockShapes.FLAG_SCAFFOLDING | BlockShapes.FLAG_POWDER_SNOW)) != 0) {
                        shape = contextShape(id, cf, y);
                    } else if (ctxStandOnLava && shape.length == 0) {
                        int fl = BlockShapes.fluid(id);
                        if ((fl & BlockShapes.FL_TYPE_MASK) == BlockShapes.FL_LAVA && (fl & BlockShapes.FL_SOURCE) != 0
                                && ctxBottom > y + 0.5 - 1.0E-5F) {
                            int above = world.block(x, y + 1, z);
                            if (above < 0) {
                                status |= UNKNOWN;
                                continue;
                            }
                            if ((BlockShapes.fluid(above) & BlockShapes.FL_TYPE_MASK) != BlockShapes.FL_LAVA) {
                                shape = LAVA_STABLE;
                            }
                        }
                    }
                    if (shape.length == 0) {
                        continue;
                    }
                    int f = BlockShapes.flags(id);
                    boolean hit = false;
                    for (int i = 0; i < shape.length; i += 6) {
                        if (shape[i] + x < maxX && shape[i + 3] + x > minX && shape[i + 1] + y < maxY && shape[i + 4] + y > minY
                                && shape[i + 2] + z < maxZ && shape[i + 5] + z > minZ) {
                            hit = true;
                            break;
                        }
                    }
                    if (!hit) {
                        continue;
                    }
                    if ((f & (BlockShapes.FLAG_DYNAMIC | BlockShapes.FLAG_SPECIAL)) != 0
                            && (f & (BlockShapes.FLAG_SCAFFOLDING | BlockShapes.FLAG_POWDER_SNOW)) == 0
                            || owner != null && owner.v121 && owner.newBlock(f)) {
                        status |= SPECIAL;
                    }
                    ensure(boxCount + shape.length / 6);
                    for (int i = 0; i < shape.length; i += 6) {
                        int o = boxCount * 6;
                        boxes[o] = shape[i] + x;
                        boxes[o + 1] = shape[i + 1] + y;
                        boxes[o + 2] = shape[i + 2] + z;
                        boxes[o + 3] = shape[i + 3] + x;
                        boxes[o + 4] = shape[i + 4] + y;
                        boxes[o + 5] = shape[i + 5] + z;
                        boxCount++;
                    }
                    if (groupCount == groupEnd.length) {
                        int n = groupCount * 2;
                        groupEnd = java.util.Arrays.copyOf(groupEnd, n);
                        groupX = java.util.Arrays.copyOf(groupX, n);
                        groupY = java.util.Arrays.copyOf(groupY, n);
                        groupZ = java.util.Arrays.copyOf(groupZ, n);
                        groupId = java.util.Arrays.copyOf(groupId, n);
                    }
                    groupX[groupCount] = x;
                    groupY[groupCount] = y;
                    groupZ[groupCount] = z;
                    groupId[groupCount] = id;
                    groupEnd[groupCount++] = boxCount;
                }
            }
        }
    }

    private static final double[] EMPTY = new double[0];
    private static final double[] FULL = {0, 0, 0, 1, 1, 1};

    /** ScaffoldingBlock / PowderSnowBlock.getCollisionShape */
    private double[] contextShape(int id, int f, int by) {
        float eps = 1.0E-5F;
        if ((f & BlockShapes.FLAG_SCAFFOLDING) != 0) {
            if (ctxBottom > by + 1.0 - eps && !ctxDescending) {
                return BlockShapes.scaffoldingStable();
            }
            String name = BlockShapes.name(id);
            if (!name.contains("distance=0") && name.contains("bottom=true") && ctxBottom > by + 0.0 - eps) {
                return BlockShapes.scaffoldingUnstableBottom();
            }
            return EMPTY;
        }
        if (ctxFallDistance > 2.5) {
            return BlockShapes.powderSnowFalling();
        }
        if (ctxLeatherBoots && ctxBottom > by + 1.0 - eps && !ctxDescending) {
            return FULL;
        }
        return EMPTY;
    }

    private void ensure(int n) {
        if (n * 6 > boxes.length) {
            boxes = java.util.Arrays.copyOf(boxes, Math.max(n * 6, boxes.length * 2));
        }
    }

    public boolean isEmpty() {
        return boxCount == 0;
    }

    /** 範圍內沒有任何碰撞箱與給定的 AABB 相交（原版 noCollision，只看方塊） */
    public boolean noCollision(double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
        for (int k = 0; k < boxCount; k++) {
            int o = k * 6;
            if (boxes[o] < maxX && boxes[o + 3] > minX && boxes[o + 1] < maxY && boxes[o + 4] > minY
                    && boxes[o + 2] < maxZ && boxes[o + 5] > minZ) {
                return false;
            }
        }
        return true;
    }

    /**
     * 原版 Shapes.collide：沿 axis（0 = X、1 = Y、2 = Z）移動 distance，被碰撞箱擋住時縮短。
     * box = {minX, minY, minZ, maxX, maxY, maxZ}。
     */
    public double collide(int axis, double[] box, double distance) {
        int b = axis == 0 ? 1 : 0;
        int c = axis == 2 ? 1 : 2;
        int start = 0;
        for (int g = 0; g < groupCount; g++) {
            if (Math.abs(distance) < EPS) {
                return 0.0;
            }
            int end = groupEnd[g];
            for (int k = start; k < end; k++) {
                int o = k * 6;
                // 另外兩軸要重疊（含原版的 1.0E-7 容差）
                if (!(boxes[o + 3 + b] > box[b] + EPS && boxes[o + b] <= box[3 + b] - EPS
                        && boxes[o + 3 + c] > box[c] + EPS && boxes[o + c] <= box[3 + c] - EPS)) {
                    continue;
                }
                if (distance > 0.0) {
                    if (boxes[o + axis] > box[3 + axis] - EPS) {
                        double nd = boxes[o + axis] - box[3 + axis];
                        if (nd >= -EPS) {
                            distance = Math.min(distance, nd);
                        }
                    }
                } else if (distance < 0.0) {
                    if (boxes[o + 3 + axis] <= box[axis] + EPS) {
                        double nd = boxes[o + 3 + axis] - box[axis];
                        if (nd <= EPS) {
                            distance = Math.max(distance, nd);
                        }
                    }
                }
            }
            start = end;
        }
        return distance;
    }

    /**
     * 原版 collideWithShapes：先 Y，再依水平移動量大的軸先處理（|x| &lt; |z| 時 Z 先）。
     * 結果寫入 out[0..2]。box 不會被修改。
     */
    public void collideWithShapes(double mx, double my, double mz, double[] box, double[] out) {
        if (boxCount == 0) {
            out[0] = mx;
            out[1] = my;
            out[2] = mz;
            return;
        }
        double rx = 0, ry = 0, rz = 0;
        double[] moved = tmp;
        if (my != 0.0) {
            ry = collide(1, box, my);
        }
        boolean zFirst = Math.abs(mx) < Math.abs(mz);
        for (int step = 0; step < 2; step++) {
            boolean doZ = zFirst == (step == 0);
            double m = doZ ? mz : mx;
            if (m == 0.0) {
                continue;
            }
            moved[0] = box[0] + rx;
            moved[1] = box[1] + ry;
            moved[2] = box[2] + rz;
            moved[3] = box[3] + rx;
            moved[4] = box[4] + ry;
            moved[5] = box[5] + rz;
            if (doZ) {
                rz = collide(2, moved, m);
            } else {
                rx = collide(0, moved, m);
            }
        }
        out[0] = rx;
        out[1] = ry;
        out[2] = rz;
    }

    private final double[] tmp = new double[6];

    /**
     * 原版 collectCandidateStepUpHeights：每個方塊形狀的 Y 座標邊界（由小到大），相對高度在 0～maxStep 之間、
     * 不等於 skip 的都列入；回傳排序後不重複的高度數量（寫入 out）。
     */
    public int stepHeights(double boxMinY, float maxStep, float skip, float[] out) {
        int n = 0;
        int start = 0;
        double[] ys = ysTmp;
        for (int g = 0; g < groupCount; g++) {
            int end = groupEnd[g];
            // 這個形狀的 Y 座標（排序、去重）
            int m = 0;
            for (int k = start; k < end; k++) {
                if (m + 2 > ys.length) {
                    ys = ysTmp = java.util.Arrays.copyOf(ys, ys.length * 2);
                }
                ys[m++] = boxes[k * 6 + 1];
                ys[m++] = boxes[k * 6 + 4];
            }
            java.util.Arrays.sort(ys, 0, m);
            double last = Double.NaN;
            for (int i = 0; i < m; i++) {
                double coord = ys[i];
                if (coord == last) {
                    continue;
                }
                last = coord;
                float rel = (float) (coord - boxMinY);
                if (rel < 0.0F || rel == skip) {
                    continue;
                }
                if (rel > maxStep) {
                    break;
                }
                boolean dup = false;
                for (int j = 0; j < n; j++) {
                    if (out[j] == rel) {
                        dup = true;
                        break;
                    }
                }
                if (!dup && n < out.length) {
                    out[n++] = rel;
                }
            }
            start = end;
        }
        java.util.Arrays.sort(out, 0, n);
        return n;
    }

    private double[] ysTmp = new double[32];

    /**
     * 原版 findSupportingBlock：與 area 相交的方塊中，方塊中心離 (px, py, pz) 最近的那個；寫入 out，沒有回傳 false。
     */
    public boolean supportingBlock(double[] area, double px, double py, double pz, int[] out) {
        boolean found = false;
        double best = Double.MAX_VALUE;
        int bx = 0, by = 0, bz = 0;
        int start = 0;
        for (int g = 0; g < groupCount; g++) {
            int end = groupEnd[g];
            boolean hit = false;
            int cx = 0, cy = 0, cz = 0;
            for (int k = start; k < end; k++) {
                int o = k * 6;
                if (boxes[o] < area[3] && boxes[o + 3] > area[0] && boxes[o + 1] < area[4] && boxes[o + 4] > area[1]
                        && boxes[o + 2] < area[5] && boxes[o + 5] > area[2]) {
                    hit = true;
                }
            }
            if (hit) {
                cx = groupX[g];
                cy = groupY[g];
                cz = groupZ[g];
                double dx = cx + 0.5 - px, dy = cy + 0.5 - py, dz = cz + 0.5 - pz;
                double dist = dx * dx + dy * dy + dz * dz;
                if (dist < best || dist == best && found && compare(bx, by, bz, cx, cy, cz) < 0) {
                    best = dist;
                    bx = cx;
                    by = cy;
                    bz = cz;
                    found = true;
                }
            }
            start = end;
        }
        if (found) {
            out[0] = bx;
            out[1] = by;
            out[2] = bz;
        }
        return found;
    }

    /** Vec3i.compareTo：先比 y，再 z，再 x */
    private static int compare(int ax, int ay, int az, int bx, int by, int bz) {
        if (ay != by) {
            return ay - by;
        }
        if (az != bz) {
            return az - bz;
        }
        return ax - bx;
    }
}
