package clre20.zeroSentinel.sim;

import clre20.zeroSentinel.world.BlockShapes;

/**
 * 26.x 玩家在地面 / 空中的一個 tick 移動（移植自原版 LocalPlayer.aiStep、LivingEntity.aiStep / travelInAir、
 * Entity.move / collide、Player.maybeBackOffFromEdge）。浮點數的 float / double 轉換都照原版，結果應該逐位相同。
 * <p>
 * 不處理（呼叫端要先排除，見 {@link #exemptReason}）：液體、攀爬、特殊方塊、飛行、鞘翅、坐騎、外力（擊退等）。
 */
public final class PlayerSim {

    // ---------- 狀態（上一個 tick 結束時） ----------
    public double x, y, z;
    public double vx, vy, vz;
    public boolean onGround;
    public boolean horizontalCollision;
    public double fallDistance;
    public int noJumpDelay;
    /** 上一個 tick 結束時的姿勢是潛行（碰撞箱高 1.5） */
    public boolean crouchPose;
    /** 上一個 tick 的潛行鍵（決定這個 tick 是否減速） */
    public boolean prevShift;
    /** 腳下支撐的方塊 */
    public boolean hasSupport;
    public int supportX, supportY, supportZ;
    public boolean onGroundNoBlocks;

    // ---------- 屬性與效果 ----------
    public double movementSpeed = 0.1;   // 不含疾跑修正
    public double jumpStrength = 0.42;
    public double gravity = 0.08;
    public float stepHeight = 0.6F;
    public float sneakingSpeed = 0.3F;
    public float frictionModifier = 1.0F;
    public float airDragModifier = 1.0F;
    public double scale = 1.0;
    public float movementEfficiency = 0.0F;
    public int jumpBoostAmplifier = -1;
    public boolean slowFalling;
    public int levitationAmplifier = -1;

    private final Collider collider = new Collider();
    private final double[] box = new double[6];
    private final double[] area = new double[6];
    private final double[] out = new double[3];
    private final float[] stepHeights = new float[16];
    private final int[] support = new int[3];

    /** 除錯用（只在離線分析時開啟）：印出每次移動的碰撞細節 */
    public static boolean trace;

    /** 上一次 tick 的結果原因（不能判定時） */
    public String exemptReason;

    // ---------- 一個 tick 的輸入 ----------
    public static final class Input {
        public boolean forward, backward, left, right, jump, shift, sprint;
        /** 這個 tick 的疾跑狀態（客戶端回報） */
        public boolean sprinting;
        public float yaw;
        /** 正在使用物品（吃東西、拉弓、舉盾…）的移動倍率；1 = 沒有使用 */
        public float itemUseMultiplier = 1.0F;
    }

    public void copyFrom(PlayerSim o) {
        x = o.x;
        y = o.y;
        z = o.z;
        vx = o.vx;
        vy = o.vy;
        vz = o.vz;
        onGround = o.onGround;
        horizontalCollision = o.horizontalCollision;
        fallDistance = o.fallDistance;
        noJumpDelay = o.noJumpDelay;
        crouchPose = o.crouchPose;
        prevShift = o.prevShift;
        hasSupport = o.hasSupport;
        supportX = o.supportX;
        supportY = o.supportY;
        supportZ = o.supportZ;
        onGroundNoBlocks = o.onGroundNoBlocks;
        movementSpeed = o.movementSpeed;
        jumpStrength = o.jumpStrength;
        gravity = o.gravity;
        stepHeight = o.stepHeight;
        sneakingSpeed = o.sneakingSpeed;
        frictionModifier = o.frictionModifier;
        airDragModifier = o.airDragModifier;
        scale = o.scale;
        movementEfficiency = o.movementEfficiency;
        jumpBoostAmplifier = o.jumpBoostAmplifier;
        slowFalling = o.slowFalling;
        levitationAmplifier = o.levitationAmplifier;
    }

    private double width() {
        return 0.6 * scale;
    }

    private double height(boolean crouch) {
        return (crouch ? 1.5 : 1.8) * scale;
    }

    private void makeBox(double[] b, double px, double py, double pz, boolean crouch) {
        double hw = width() / 2.0;
        b[0] = px - hw;
        b[1] = py;
        b[2] = pz - hw;
        b[3] = px + hw;
        b[4] = py + height(crouch);
        b[5] = pz + hw;
    }

    /**
     * 模擬一個 tick。回傳 false 表示這個 tick 不能判定（原因在 {@link #exemptReason}），狀態不保證正確。
     */
    public boolean tick(BlockSource world, Input in) {
        exemptReason = null;
        // ---- 環境檢查：液體、攀爬、特殊方塊 ----
        makeBox(box, x, y, z, crouchPose);
        collider.gather(world, box[0] - 1.0, box[1] - 1.0, box[2] - 1.0, box[3] + 1.0, box[4] + 1.0, box[5] + 1.0);
        if ((collider.status & Collider.UNKNOWN) != 0) {
            return exempt("unloaded");
        }
        if ((collider.status & Collider.SPECIAL) != 0) {
            return exempt("special-block");
        }
        if (touchesFlag(world, BlockShapes.FLAG_FLUID | BlockShapes.FLAG_SPECIAL, 1.0)) {
            return exempt("fluid");
        }
        int feet = world.block(SimMath.floor(x), SimMath.floor(y), SimMath.floor(z));
        if (feet >= 0 && (BlockShapes.flags(feet) & BlockShapes.FLAG_CLIMBABLE) != 0) {
            return exempt("climbable");
        }
        // 卡在方塊裡（原版會把玩家推出來）
        makeBox(box, x, y, z, crouchPose);
        collider.gather(world, box[0], box[1], box[2], box[3], box[4], box[5]);
        if (!collider.noCollision(box[0] + 1.0E-7, box[1] + 1.0E-7, box[2] + 1.0E-7, box[3] - 1.0E-7, box[4] - 1.0E-7, box[5] - 1.0E-7)) {
            return exempt("inside-block");
        }

        // ---- LocalPlayer.aiStep：潛行減速用上一個 tick 的潛行鍵 ----
        boolean movingSlowly = prevShift || !canFit(world, false);
        // 輸入向量（KeyboardInput）：正規化（斜走不會比較快）
        float forwardImpulse = in.forward == in.backward ? 0.0F : (in.forward ? 1.0F : -1.0F);
        float leftImpulse = in.left == in.right ? 0.0F : (in.left ? 1.0F : -1.0F);
        float mx = leftImpulse, mz = forwardImpulse;
        float len = (float) Math.sqrt(mx * mx + mz * mz);
        if (len < 1.0E-4F) {
            mx = 0.0F;
            mz = 0.0F;
        } else {
            mx = mx / len;
            mz = mz / len;
        }
        // modifyInput
        if (mx * mx + mz * mz != 0.0F) {
            mx *= 0.98F;
            mz *= 0.98F;
            if (in.itemUseMultiplier != 1.0F) {
                mx *= in.itemUseMultiplier;
                mz *= in.itemUseMultiplier;
            }
            if (movingSlowly) {
                mx *= sneakingSpeed;
                mz *= sneakingSpeed;
            }
            // modifyInputSpeedForSquareMovement
            float l = (float) Math.sqrt(mx * mx + mz * mz);
            if (l > 0.0F) {
                float dx = mx * (1.0F / l), dz = mz * (1.0F / l);
                float ax = Math.abs(dx), az = Math.abs(dz);
                float tan = az > ax ? ax / az : az / ax;
                float dist = (float) Math.sqrt(1.0F + tan * tan);
                float ml = Math.min(l * dist, 1.0F);
                mx = dx * ml;
                mz = dz * ml;
            }
        }

        // ---- LivingEntity.aiStep ----
        if (noJumpDelay > 0) {
            noJumpDelay--;
        }
        if (vx * vx + vz * vz < 9.0E-6) {
            vx = 0.0;
            vz = 0.0;
        }
        if (Math.abs(vy) < 0.003) {
            vy = 0.0;
        }
        if (in.jump) {
            if (onGround && noJumpDelay == 0) {
                jumpFromGround(world, in);
                noJumpDelay = 10;
            }
        } else {
            noJumpDelay = 0;
        }

        // ---- travelInAir ----
        float speed = (float) (movementSpeed * (in.sprinting ? 1.3 : 1.0));
        int belowId = blockBelowAffectingMovement(world);
        if (belowId < 0) {
            return exempt("unloaded");
        }
        float blockFriction = onGround ? SimMath.clamp(1.0F - (1.0F - BlockShapes.friction(belowId)) * frictionModifier, 0.0F, 1.0F) : 1.0F;
        float moveSpeed = onGround
                ? (blockFriction > 0.6 ? speed * (0.21600002F / (blockFriction * blockFriction * blockFriction)) : speed)
                : (in.sprinting ? 0.025999999F : 0.02F);
        // moveRelative
        double ix = mx, iz = mz;
        double lenSq = ix * ix + iz * iz;
        if (lenSq >= 1.0E-7) {
            if (lenSq > 1.0) {
                double l = Math.sqrt(lenSq);
                ix /= l;
                iz /= l;
            }
            ix *= moveSpeed;
            iz *= moveSpeed;
            float sin = SimMath.sin(in.yaw * (float) (Math.PI / 180.0));
            float cos = SimMath.cos(in.yaw * (float) (Math.PI / 180.0));
            vx += ix * cos - iz * sin;
            vz += iz * cos + ix * sin;
        }
        if (!move(world, in)) {
            return false;
        }
        double movementY = vy;
        if (levitationAmplifier >= 0) {
            movementY += (0.05 * (levitationAmplifier + 1) - vy) * 0.2;
        } else {
            boolean falling = vy <= 0.0;
            movementY -= falling && slowFalling ? Math.min(gravity, 0.01) : gravity;
        }
        float airDrag = SimMath.clamp(1.0F - (1.0F - 0.91F) * airDragModifier, 0.0F, 1.0F);
        float friction = blockFriction * airDrag;
        float verticalFriction = SimMath.clamp(1.0F - (1.0F - 0.98F) * airDragModifier, 0.0F, 1.0F);
        vx = vx * friction;
        vy = movementY * verticalFriction;
        vz = vz * friction;

        // ---- tick 結束：姿勢 ----
        prevShift = in.shift;
        if (in.shift) {
            crouchPose = true;
        } else if (canFit(world, false)) {
            crouchPose = false;
        } else {
            crouchPose = true;
        }
        return true;
    }

    private boolean exempt(String reason) {
        exemptReason = reason;
        return false;
    }

    /** 玩家碰撞箱（向外 margin 格）範圍內有沒有指定旗標的方塊 */
    private boolean touchesFlag(BlockSource world, int flag, double margin) {
        makeBox(box, x, y, z, crouchPose);
        int x0 = SimMath.floor(box[0] - margin), x1 = SimMath.floor(box[3] + margin);
        int y0 = SimMath.floor(box[1] - margin), y1 = SimMath.floor(box[4] + margin);
        int z0 = SimMath.floor(box[2] - margin), z1 = SimMath.floor(box[5] + margin);
        for (int bx = x0; bx <= x1; bx++) {
            for (int by = y0; by <= y1; by++) {
                for (int bz = z0; bz <= z1; bz++) {
                    int id = world.block(bx, by, bz);
                    if (id > 0 && (BlockShapes.flags(id) & flag) != 0) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /** 站立（crouch = false）或潛行姿勢放得下（原版 canPlayerFitWithinBlocksAndEntitiesWhen，只看方塊） */
    private boolean canFit(BlockSource world, boolean crouch) {
        double[] b = area;
        makeBox(b, x, y, z, crouch);
        collider.gather(world, b[0] + 1.0E-7, b[1] + 1.0E-7, b[2] + 1.0E-7, b[3] - 1.0E-7, b[4] - 1.0E-7, b[5] - 1.0E-7);
        return collider.noCollision(b[0] + 1.0E-7, b[1] + 1.0E-7, b[2] + 1.0E-7, b[3] - 1.0E-7, b[4] - 1.0E-7, b[5] - 1.0E-7);
    }

    private void jumpFromGround(BlockSource world, Input in) {
        float jumpPower = (float) jumpStrength * 1.0F * blockJumpFactor(world)
                + (jumpBoostAmplifier >= 0 ? 0.1F * (jumpBoostAmplifier + 1.0F) : 0.0F);
        if (!(jumpPower <= 1.0E-5F)) {
            vy = Math.max(jumpPower, vy);
            if (in.sprinting) {
                float angle = in.yaw * (float) (Math.PI / 180.0);
                vx += -SimMath.sin(angle) * 0.2;
                vz += SimMath.cos(angle) * 0.2;
            }
        }
    }

    /** getOnPos(0.500001F)：有支撐方塊時用它的 x / z（柵欄類例外） */
    private int blockBelowAffectingMovement(BlockSource world) {
        int bx, by, bz;
        if (hasSupport) {
            int sid = world.block(supportX, supportY, supportZ);
            if (sid >= 0 && (BlockShapes.flags(sid) & BlockShapes.FLAG_FENCE_LIKE) != 0) {
                bx = supportX;
                by = supportY;
                bz = supportZ;
            } else {
                bx = supportX;
                by = SimMath.floor(y - 0.500001F);
                bz = supportZ;
            }
        } else {
            bx = SimMath.floor(x);
            by = SimMath.floor(y - 0.500001F);
            bz = SimMath.floor(z);
        }
        return world.block(bx, by, bz);
    }

    private float blockJumpFactor(BlockSource world) {
        int here = world.block(SimMath.floor(x), SimMath.floor(y), SimMath.floor(z));
        float h = here > 0 ? BlockShapes.jumpFactor(here) : 1.0F;
        int below = blockBelowAffectingMovement(world);
        float b = below > 0 ? BlockShapes.jumpFactor(below) : 1.0F;
        return h == 1.0 ? b : h;
    }

    private float blockSpeedFactor(BlockSource world) {
        int here = world.block(SimMath.floor(x), SimMath.floor(y), SimMath.floor(z));
        float h = here > 0 ? BlockShapes.speedFactor(here) : 1.0F;
        if (h == 1.0) {
            int below = blockBelowAffectingMovement(world);
            return below > 0 ? BlockShapes.speedFactor(below) : 1.0F;
        }
        return h;
    }

    /** Entity.move(SELF, 目前速度)：邊緣後退、碰撞與台階、更新位置與碰撞旗標、速度倍率 */
    private boolean move(BlockSource world, Input in) {
        double dx = vx, dy = vy, dz = vz;
        // ---- maybeBackOffFromEdge ----
        if (!(dy > 0.0) && in.shift && isAboveGround(world)) {
            double stepX = Math.signum(dx) * 0.05;
            double stepZ = Math.signum(dz) * 0.05;
            while (dx != 0.0 && canFallAtLeast(world, dx, 0.0, stepHeight)) {
                if (Math.abs(dx) <= 0.05) {
                    dx = 0.0;
                    break;
                }
                dx -= stepX;
            }
            while (dz != 0.0 && canFallAtLeast(world, 0.0, dz, stepHeight)) {
                if (Math.abs(dz) <= 0.05) {
                    dz = 0.0;
                    break;
                }
                dz -= stepZ;
            }
            while (dx != 0.0 && dz != 0.0 && canFallAtLeast(world, dx, dz, stepHeight)) {
                if (Math.abs(dx) <= 0.05) {
                    dx = 0.0;
                } else {
                    dx -= stepX;
                }
                if (Math.abs(dz) <= 0.05) {
                    dz = 0.0;
                } else {
                    dz -= stepZ;
                }
            }
        }
        // ---- collide ----
        makeBox(box, x, y, z, crouchPose);
        double rx, ry, rz;
        if (dx * dx + dy * dy + dz * dz == 0.0) {
            rx = dx;
            ry = dy;
            rz = dz;
        } else {
            gatherExpanded(world, box, dx, dy, dz, 0.0);
            if ((collider.status & Collider.UNKNOWN) != 0) {
                return exempt("unloaded");
            }
            collider.collideWithShapes(dx, dy, dz, box, out);
            rx = out[0];
            ry = out[1];
            rz = out[2];
        }
        boolean xCol = dx != rx, yCol = dy != ry, zCol = dz != rz;
        boolean onGroundAfter = yCol && dy < 0.0;
        if (stepHeight > 0.0F && (onGroundAfter || onGround) && (xCol || zCol)) {
            double[] g = area;
            System.arraycopy(box, 0, g, 0, 6);
            if (onGroundAfter) {
                g[1] += ry;
                g[4] += ry;
            }
            // stepUpAABB = grounded.expandTowards(dx, stepHeight, dz)（沒落地時再往下 1.0E-5F）
            double sMinX = g[0] + Math.min(dx, 0), sMaxX = g[3] + Math.max(dx, 0);
            double sMinZ = g[2] + Math.min(dz, 0), sMaxZ = g[5] + Math.max(dz, 0);
            double sMinY = g[1], sMaxY = g[4] + stepHeight;
            if (!onGroundAfter) {
                sMinY += -1.0E-5F;
            }
            collider.gather(world, sMinX, sMinY, sMinZ, sMaxX, sMaxY, sMaxZ);
            if ((collider.status & Collider.UNKNOWN) != 0) {
                return exempt("unloaded");
            }
            int n = collider.stepHeights(g[1], stepHeight, (float) ry, stepHeights);
            if (trace) {
                StringBuilder sb = new StringBuilder("[trace] step candidates");
                for (int i = 0; i < n; i++) {
                    sb.append(' ').append(stepHeights[i]);
                }
                sb.append(" | blocks:");
                for (int gi = 0; gi < collider.groupCount; gi++) {
                    sb.append(' ').append(collider.groupX[gi]).append(',').append(collider.groupY[gi]).append(',').append(collider.groupZ[gi])
                            .append('=').append(BlockShapes.name(collider.groupId[gi]));
                }
                System.out.println(sb);
            }
            double best = rx * rx + rz * rz;
            for (int i = 0; i < n; i++) {
                collider.collideWithShapes(dx, stepHeights[i], dz, g, out);
                if (out[0] * out[0] + out[2] * out[2] > best) {
                    double distanceToGround = box[1] - g[1];
                    rx = out[0];
                    ry = out[1] - distanceToGround;
                    rz = out[2];
                    break;
                }
            }
        }
        if (trace) {
            StringBuilder sb = new StringBuilder();
            for (int gi = 0; gi < collider.groupCount; gi++) {
                sb.append(' ').append(collider.groupX[gi]).append(',').append(collider.groupY[gi]).append(',').append(collider.groupZ[gi])
                        .append('=').append(BlockShapes.name(collider.groupId[gi]));
            }
            System.out.printf("[trace] start(%.5f,%.5f,%.5f) onGround %s crouch %s delta(%.5f,%.5f,%.5f) -> (%.5f,%.5f,%.5f) blocks%s%n",
                    x, y, z, onGround, crouchPose, dx, dy, dz, rx, ry, rz, sb);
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
        boolean verticalCollisionBelow = verticalCollision && dy < 0.0;
        onGround = verticalCollisionBelow;
        checkSupportingBlock(world, rx, rz);
        // fall distance
        if (onGround) {
            fallDistance = 0.0;
        } else if (ry < 0.0) {
            fallDistance -= ry;
        }
        // restituteMovementAfterCollisions（反彈方塊已在 tick 開頭排除，restitution = 0）
        if ((Math.abs(dy) > 0.0 && verticalCollision) || horizontalCollision) {
            int below = world.block(SimMath.floor(x), SimMath.floor(y - 0.2F), SimMath.floor(z));
            if (below > 0 && BlockShapes.bounce(below) > 0.0F) {
                return exempt("bounce");
            }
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
        float base = blockSpeedFactor(world);
        float sf = base + movementEfficiency * (1.0F - base);
        vx *= sf;
        vz *= sf;
        return true;
    }

    private void gatherExpanded(BlockSource world, double[] b, double dx, double dy, double dz, double extraUp) {
        collider.gather(world, b[0] + Math.min(dx, 0), b[1] + Math.min(dy, 0), b[2] + Math.min(dz, 0),
                b[3] + Math.max(dx, 0), b[4] + Math.max(dy, 0) + extraUp, b[5] + Math.max(dz, 0));
    }

    private boolean isAboveGround(BlockSource world) {
        return onGround || fallDistance < stepHeight && !canFallAtLeast(world, 0.0, 0.0, stepHeight - fallDistance);
    }

    private boolean canFallAtLeast(BlockSource world, double dx, double dz, double minHeight) {
        makeBox(box, x, y, z, crouchPose);
        double minX = box[0] + 1.0E-7 + dx, minY = box[1] - minHeight - 1.0E-7, minZ = box[2] + 1.0E-7 + dz;
        double maxX = box[3] - 1.0E-7 + dx, maxY = box[1], maxZ = box[5] - 1.0E-7 + dz;
        collider.gather(world, minX, minY, minZ, maxX, maxY, maxZ);
        return collider.noCollision(minX, minY, minZ, maxX, maxY, maxZ);
    }

    /** Entity.checkSupportingBlock */
    private void checkSupportingBlock(BlockSource world, double mx, double mz) {
        if (onGround) {
            makeBox(box, x, y, z, crouchPose);
            double[] a = area;
            a[0] = box[0];
            a[1] = box[1] - 1.0E-6;
            a[2] = box[2];
            a[3] = box[3];
            a[4] = box[1];
            a[5] = box[5];
            collider.gather(world, a[0], a[1], a[2], a[3], a[4], a[5]);
            boolean found = collider.supportingBlock(a, x, y, z, support);
            if (found || onGroundNoBlocks) {
                setSupport(found);
            } else {
                a[0] -= mx;
                a[3] -= mx;
                a[2] -= mz;
                a[5] -= mz;
                collider.gather(world, a[0], a[1], a[2], a[3], a[4], a[5]);
                found = collider.supportingBlock(a, x, y, z, support);
                setSupport(found);
            }
            onGroundNoBlocks = !found;
        } else {
            onGroundNoBlocks = false;
            hasSupport = false;
        }
    }

    private void setSupport(boolean found) {
        hasSupport = found;
        if (found) {
            supportX = support[0];
            supportY = support[1];
            supportZ = support[2];
        }
    }
}
