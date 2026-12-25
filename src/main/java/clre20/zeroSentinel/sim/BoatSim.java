package clre20.zeroSentinel.sim;

import clre20.zeroSentinel.world.BlockShapes;

/**
 * 玩家控制的船（含竹筏）一個 tick 的移動（移植自原版 AbstractBoat.tick：getStatus、水流推力、floatBoat、controlBoat、Entity.move）。
 * 不處理（呼叫端排除，見 {@link #exemptReason}）：區塊未載入、蜘蛛網 / 泡泡柱 / 細雪 / 蜂蜜 / 黏液塊等特殊方塊。
 */
public final class BoatSim {

    public static final int IN_WATER = 0, UNDER_WATER = 1, UNDER_FLOWING_WATER = 2, ON_LAND = 3, IN_AIR = 4;
    private static final double WIDTH = 1.375, HEIGHT = 0.5625;

    public double x, y, z;
    public double vx, vy, vz;
    public float yaw;
    public float deltaRotation;
    public int status = IN_AIR, oldStatus = IN_AIR;
    public double waterLevel;
    public float landFriction;
    public double lastYd;
    public boolean onGround;
    public boolean horizontalCollision;
    /** 地獄岩漿流速較快 */
    public boolean fastLava;

    public String exemptReason;

    private final Collider collider = new Collider();
    private final double[] box = new double[6];
    private final double[] out = new double[3];
    private final double[] flowOut = new double[3];

    public void copyFrom(BoatSim o) {
        x = o.x;
        y = o.y;
        z = o.z;
        vx = o.vx;
        vy = o.vy;
        vz = o.vz;
        yaw = o.yaw;
        deltaRotation = o.deltaRotation;
        status = o.status;
        oldStatus = o.oldStatus;
        waterLevel = o.waterLevel;
        landFriction = o.landFriction;
        lastYd = o.lastYd;
        onGround = o.onGround;
        horizontalCollision = o.horizontalCollision;
        fastLava = o.fastLava;
    }

    private void makeBox(double[] b, double px, double py, double pz) {
        double hw = WIDTH / 2.0;
        b[0] = px - hw;
        b[1] = py;
        b[2] = pz - hw;
        b[3] = px + hw;
        b[4] = py + HEIGHT;
        b[5] = pz + hw;
    }

    private boolean exempt(String reason) {
        exemptReason = reason;
        return false;
    }

    /** 一個 tick；按鍵是上一個 tick 的（原版在乘客 tick 之後才把按鍵交給船） */
    public boolean tick(BlockSource world, boolean left, boolean right, boolean up, boolean down) {
        exemptReason = null;
        makeBox(box, x, y, z);
        int special = BlockShapes.FLAG_WEB | BlockShapes.FLAG_BERRY | BlockShapes.FLAG_HONEY | BlockShapes.FLAG_BUBBLE
                | BlockShapes.FLAG_POWDER_SNOW | BlockShapes.FLAG_SLIME | BlockShapes.FLAG_SPECIAL | BlockShapes.FLAG_DYNAMIC
                | BlockShapes.FLAG_SCAFFOLDING;
        for (int bx = SimMath.floor(box[0]) - 1; bx <= SimMath.floor(box[3]) + 1; bx++) {
            for (int by = SimMath.floor(box[1]) - 1; by <= SimMath.floor(box[4]) + 1; by++) {
                for (int bz = SimMath.floor(box[2]) - 1; bz <= SimMath.floor(box[5]) + 1; bz++) {
                    int id = world.block(bx, by, bz);
                    if (id < 0) {
                        return exempt("unloaded");
                    }
                    if (id > 0 && (BlockShapes.flags(id) & special) != 0) {
                        return exempt("special-block");
                    }
                }
            }
        }
        oldStatus = status;
        status = getStatus(world);
        // Entity.baseTick：水流推力（非玩家：方向正規化）
        if (!current(world)) {
            return false;
        }
        floatBoat(world);
        controlBoat(left, right, up, down);
        return move(world);
    }

    // ---------- 狀態 ----------

    private int getStatus(BlockSource world) {
        int under = isUnderwater(world);
        if (under >= 0) {
            makeBox(box, x, y, z);
            waterLevel = box[4];
            return under;
        }
        if (checkInWater(world)) {
            return IN_WATER;
        }
        float friction = groundFriction(world);
        if (friction > 0.0F) {
            landFriction = friction;
            return ON_LAND;
        }
        return IN_AIR;
    }

    private static boolean isWater(int id) {
        return id > 0 && (BlockShapes.fluid(id) & BlockShapes.FL_TYPE_MASK) == BlockShapes.FL_WATER;
    }

    private int isUnderwater(BlockSource world) {
        makeBox(box, x, y, z);
        double maxY = box[4] + 0.001;
        int x0 = SimMath.floor(box[0]), x1 = (int) Math.ceil(box[3]);
        int y0 = SimMath.floor(box[4]), y1 = (int) Math.ceil(maxY);
        int z0 = SimMath.floor(box[2]), z1 = (int) Math.ceil(box[5]);
        boolean under = false;
        for (int bx = x0; bx < x1; bx++) {
            for (int by = y0; by < y1; by++) {
                for (int bz = z0; bz < z1; bz++) {
                    int id = world.block(bx, by, bz);
                    if (isWater(id) && maxY < by + PlayerSim.fluidHeightAt(world, id, bx, by, bz)) {
                        if ((BlockShapes.fluid(id) & BlockShapes.FL_SOURCE) == 0) {
                            return UNDER_FLOWING_WATER;
                        }
                        under = true;
                    }
                }
            }
        }
        return under ? UNDER_WATER : -1;
    }

    private boolean checkInWater(BlockSource world) {
        makeBox(box, x, y, z);
        int x0 = SimMath.floor(box[0]), x1 = (int) Math.ceil(box[3]);
        int y0 = SimMath.floor(box[1]), y1 = (int) Math.ceil(box[1] + 0.001);
        int z0 = SimMath.floor(box[2]), z1 = (int) Math.ceil(box[5]);
        boolean in = false;
        waterLevel = -Double.MAX_VALUE;
        for (int bx = x0; bx < x1; bx++) {
            for (int by = y0; by < y1; by++) {
                for (int bz = z0; bz < z1; bz++) {
                    int id = world.block(bx, by, bz);
                    if (isWater(id)) {
                        float height = by + PlayerSim.fluidHeightAt(world, id, bx, by, bz);
                        waterLevel = Math.max((double) height, waterLevel);
                        in |= box[1] < height;
                    }
                }
            }
        }
        return in;
    }

    /** AbstractBoat.getGroundFriction：船底下 0.001 的薄層碰到的方塊平均摩擦（睡蓮除外） */
    private float groundFriction(BlockSource world) {
        makeBox(box, x, y, z);
        double minX = box[0], minY = box[1] - 0.001, minZ = box[2], maxX = box[3], maxY = box[1], maxZ = box[5];
        int x0 = SimMath.floor(minX) - 1, x1 = (int) Math.ceil(maxX) + 1;
        int y0 = SimMath.floor(minY) - 1, y1 = (int) Math.ceil(maxY) + 1;
        int z0 = SimMath.floor(minZ) - 1, z1 = (int) Math.ceil(maxZ) + 1;
        float friction = 0.0F;
        int count = 0;
        for (int bx = x0; bx < x1; bx++) {
            for (int bz = z0; bz < z1; bz++) {
                int edges = (bx != x0 && bx != x1 - 1 ? 0 : 1) + (bz != z0 && bz != z1 - 1 ? 0 : 1);
                if (edges == 2) {
                    continue;
                }
                for (int by = y0; by < y1; by++) {
                    if (edges > 0 && (by == y0 || by == y1 - 1)) {
                        continue;
                    }
                    int id = world.block(bx, by, bz);
                    if (id <= 0 || BlockShapes.name(id).startsWith("Block{minecraft:lily_pad}")) {
                        continue;
                    }
                    double[] sh = BlockShapes.shape(id);
                    if (sh == null) {
                        continue;
                    }
                    for (int i = 0; i < sh.length; i += 6) {
                        if (sh[i] + bx < maxX && sh[i + 3] + bx > minX && sh[i + 1] + by < maxY && sh[i + 4] + by > minY
                                && sh[i + 2] + bz < maxZ && sh[i + 5] + bz > minZ) {
                            friction += BlockShapes.friction(id);
                            count++;
                            break;
                        }
                    }
                }
            }
        }
        return friction / count;
    }

    /** AbstractBoat.getWaterLevelAbove */
    private float waterLevelAbove(BlockSource world) {
        makeBox(box, x, y, z);
        int minX = SimMath.floor(box[0]), maxX = (int) Math.ceil(box[3]);
        int minY = SimMath.floor(box[4]), maxY = (int) Math.ceil(box[4] - lastYd);
        int minZ = SimMath.floor(box[2]), maxZ = (int) Math.ceil(box[5]);
        int py = minY;
        for (int by = minY; by < maxY; by++) {
            py = by;
            float h = 0.0F;
            boolean full = false;
            for (int bx = minX; bx < maxX && !full; bx++) {
                for (int bz = minZ; bz < maxZ; bz++) {
                    int id = world.block(bx, by, bz);
                    if (isWater(id)) {
                        h = Math.max(h, PlayerSim.fluidHeightAt(world, id, bx, by, bz));
                    }
                    if (h >= 1.0F) {
                        full = true;
                        break;
                    }
                }
            }
            if (!full && h < 1.0F) {
                return py + h;
            }
        }
        return maxY + 1;
    }

    // ---------- 水流 ----------

    private boolean current(BlockSource world) {
        makeBox(box, x, y, z);
        double minX = box[0] + 0.001, minY = box[1] + 0.001, minZ = box[2] + 0.001;
        double maxX = box[3] - 0.001, maxY = box[4] - 0.001, maxZ = box[5] - 0.001;
        int x0 = SimMath.floor(minX), y0 = SimMath.floor(minY), z0 = SimMath.floor(minZ);
        int x1 = (int) Math.ceil(maxX) - 1, y1 = (int) Math.ceil(maxY) - 1, z1 = (int) Math.ceil(maxZ) - 1;
        double entityY = box[1];
        double wh = 0, lh = 0, wch = 0, lch = 0;
        double wx = 0, wy = 0, wz = 0, lx = 0, ly = 0, lz = 0;
        int wn = 0, ln = 0;
        for (int bx = x0; bx <= x1; bx++) {
            for (int by = y0; by <= y1; by++) {
                for (int bz = z0; bz <= z1; bz++) {
                    int id = world.block(bx, by, bz);
                    int type = PlayerSim.fluidType(id);
                    if (type == 0) {
                        continue;
                    }
                    double top = by + PlayerSim.fluidHeightAt(world, id, bx, by, bz);
                    if (top < minY) {
                        continue;
                    }
                    if (!PlayerSim.flow(world, id, bx, by, bz, flowOut)) {
                        return exempt("unloaded");
                    }
                    double fx = flowOut[0], fy = flowOut[1], fz = flowOut[2];
                    if (type == BlockShapes.FL_WATER) {
                        wh = Math.max(top - entityY, wh);
                        wch = Math.max(wh, wch);
                        if (wch < 0.4) {
                            fx *= wch;
                            fy *= wch;
                            fz *= wch;
                        }
                        wx += fx;
                        wy += fy;
                        wz += fz;
                        wn++;
                    } else {
                        lh = Math.max(top - entityY, lh);
                        lch = Math.max(lh, lch);
                        if (lch < 0.4) {
                            fx *= lch;
                            fy *= lch;
                            fz *= lch;
                        }
                        lx += fx;
                        ly += fy;
                        lz += fz;
                        ln++;
                    }
                }
            }
        }
        if (wh > 0.0) {
            applyCurrent(wx, wy, wz, wn, 0.014);
        }
        if (lh > 0.0) {
            applyCurrent(lx, ly, lz, ln, fastLava ? 0.007 : 0.0023333333333333335);
        }
        return true;
    }

    private void applyCurrent(double ax, double ay, double az, int count, double scale) {
        double lenSq = ax * ax + ay * ay + az * az;
        if (count == 0 || lenSq < 1.0E-5F) {
            return;
        }
        double len = Math.sqrt(lenSq);
        double ix = ax / len * scale, iy = ay / len * scale, iz = az / len * scale;
        if (Math.abs(vx) < 0.003 && Math.abs(vz) < 0.003) {
            double il = Math.sqrt(ix * ix + iy * iy + iz * iz);
            if (il < 0.0045000000000000005) {
                ix = ix / il * 0.0045000000000000005;
                iy = iy / il * 0.0045000000000000005;
                iz = iz / il * 0.0045000000000000005;
            }
        }
        vx += ix;
        vy += iy;
        vz += iz;
    }

    // ---------- 漂浮與控制 ----------

    private void floatBoat(BlockSource world) {
        double vspeed = -0.04;
        double buoyancy = 0.0;
        float invFriction = 0.05F;
        if (oldStatus == IN_AIR && status != IN_AIR && status != ON_LAND) {
            waterLevel = y + HEIGHT;
            double targetY = waterLevelAbove(world) - HEIGHT + 0.101;
            makeBox(box, x, targetY, z);
            collider.gather(world, box[0], box[1], box[2], box[3], box[4], box[5]);
            if (collider.noCollision(box[0], box[1], box[2], box[3], box[4], box[5])) {
                y = targetY;
                vy = 0.0;
                lastYd = 0.0;
            }
            status = IN_WATER;
            return;
        }
        if (status == IN_WATER) {
            buoyancy = (waterLevel - y) / HEIGHT;
            invFriction = 0.9F;
        } else if (status == UNDER_FLOWING_WATER) {
            vspeed = -7.0E-4;
            invFriction = 0.9F;
        } else if (status == UNDER_WATER) {
            buoyancy = 0.01F;
            invFriction = 0.45F;
        } else if (status == IN_AIR) {
            invFriction = 0.9F;
        } else if (status == ON_LAND) {
            invFriction = landFriction;
            landFriction /= 2.0F;
        }
        vx = vx * invFriction;
        vy = vy + vspeed;
        vz = vz * invFriction;
        deltaRotation *= invFriction;
        if (buoyancy > 0.0) {
            vy = (vy + buoyancy * (0.04 / 0.65)) * 0.75;
        }
    }

    private void controlBoat(boolean left, boolean right, boolean up, boolean down) {
        float acceleration = 0.0F;
        if (left) {
            deltaRotation--;
        }
        if (right) {
            deltaRotation++;
        }
        if (right != left && !up && !down) {
            acceleration += 0.005F;
        }
        yaw = yaw + deltaRotation;
        if (up) {
            acceleration += 0.04F;
        }
        if (down) {
            acceleration -= 0.005F;
        }
        vx += SimMath.sin(-yaw * (float) (Math.PI / 180.0)) * acceleration;
        vz += SimMath.cos(yaw * (float) (Math.PI / 180.0)) * acceleration;
    }

    // ---------- Entity.move（非玩家：沒有邊緣後退、台階 0） ----------

    private boolean move(BlockSource world) {
        double dx = vx, dy = vy, dz = vz;
        makeBox(box, x, y, z);
        double rx = dx, ry = dy, rz = dz;
        if (dx * dx + dy * dy + dz * dz != 0.0) {
            collider.gather(world, box[0] + Math.min(dx, 0), box[1] + Math.min(dy, 0), box[2] + Math.min(dz, 0),
                    box[3] + Math.max(dx, 0), box[4] + Math.max(dy, 0), box[5] + Math.max(dz, 0));
            if ((collider.status & Collider.UNKNOWN) != 0) {
                return exempt("unloaded");
            }
            collider.collideWithShapes(dx, dy, dz, box, out);
            rx = out[0];
            ry = out[1];
            rz = out[2];
        }
        double movLenSq = rx * rx + ry * ry + rz * rz;
        if (movLenSq > 1.0E-7 || (dx * dx + dy * dy + dz * dz) - movLenSq < 1.0E-7) {
            x += rx;
            y += ry;
            z += rz;
        }
        boolean xCollision = !SimMath.equal(dx, rx);
        boolean zCollision = !SimMath.equal(dz, rz);
        horizontalCollision = xCollision || zCollision;
        boolean verticalCollision = dy != ry;
        onGround = verticalCollision && dy < 0.0;
        // AbstractBoat.checkFallDamage
        lastYd = vy;
        // restituteMovementAfterCollisions（船的反彈係數 0；黏液塊已排除）
        if ((Math.abs(dy) > 0.0 && verticalCollision) || horizontalCollision) {
            if (xCollision) {
                vx = -vx * 0.0;
            }
            if (zCollision) {
                vz = -vz * 0.0;
            }
            if (verticalCollision) {
                vy = (0.0 - vy) * 1.0 * 0.0;
            }
        }
        float f = blockSpeedFactor(world);
        vx *= f;
        vz *= f;
        return true;
    }

    private float blockSpeedFactor(BlockSource world) {
        int here = world.block(SimMath.floor(x), SimMath.floor(y), SimMath.floor(z));
        float h = here > 0 ? BlockShapes.speedFactor(here) : 1.0F;
        if (here > 0 && (BlockShapes.flags(here) & (BlockShapes.FLAG_WATER_BLOCK | BlockShapes.FLAG_BUBBLE)) != 0) {
            return h;
        }
        if (h == 1.0) {
            int below = world.block(SimMath.floor(x), SimMath.floor(y - 0.500001F), SimMath.floor(z));
            return below > 0 ? BlockShapes.speedFactor(below) : 1.0F;
        }
        return h;
    }
}
