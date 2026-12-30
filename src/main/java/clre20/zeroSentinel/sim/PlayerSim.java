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
    public static final int POSE_STANDING = 0, POSE_CROUCHING = 1, POSE_SWIMMING = 2, POSE_FALL_FLYING = 3;
    /** 鞘翅滑翔中（共用旗標 7；客戶端自己開始，停止要等伺服器送來） */
    public boolean fallFlying;
    /** 綁在玩家身上的煙火數量（每個在玩家移動之後各推一次） */
    public int fireworks;
    /** 上一個 tick 結束時的姿勢（站立 1.8、潛行 1.5、游泳 / 爬行 0.6） */
    public int pose;
    /** 游泳狀態（Entity.isSwimming，客戶端每個 tick 自己計算） */
    public boolean swimming;
    /** 這個 tick 的潛行鍵（碰撞情境的 isDescending） */
    boolean curShift;
    /** 穿著皮革靴（可站在細雪上） */
    public boolean leatherBoots;
    /** 上一個 tick 在細雪裡（穿皮革靴時可以像梯子一樣往上） */
    public boolean wasInPowderSnow;
    private boolean inPowderSnow;
    /** 上一個 tick 的跳躍鍵 */
    public boolean prevJump;
    /** 上一個 tick 的疾跑狀態（updateSwimming 在 aiStep 之前，用的是上一個 tick 的值） */
    public boolean prevSprinting;
    /** 上一次液體檢查的結果：眼睛在水裡 */
    public boolean eyeInWater;
    /** 這個 tick 的液體狀態（baseTick 計算） */
    public boolean inWater, inLava;
    public double waterHeight, lavaHeight;
    /** 上一個 tick 的潛行鍵（決定這個 tick 是否減速） */
    public boolean prevShift;
    /** 腳下支撐的方塊 */
    public boolean hasSupport;
    public int supportX, supportY, supportZ;
    public boolean onGroundNoBlocks;
    /** 卡在方塊裡的速度倍率（蜘蛛網、甜莓叢），下一次移動時套用；0 = 沒有 */
    public double stuckX, stuckY, stuckZ;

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
    public boolean weaving;
    /** 實體反彈係數屬性（bounciness） */
    public double bounciness = 0.0;
    /** 水中移動效率屬性（深海漫遊） */
    public float waterMovementEfficiency = 0.0F;
    public boolean dolphinsGrace;
    /** 岩漿流得快的維度（地獄） */
    public boolean fastLava;

    // ---------- 坐騎（馬類：馬、驢、騾、骷髏馬、殭屍馬） ----------
    /** 這個模擬代表玩家控制的馬類（不是玩家本身）：碰撞箱用坐騎的大小，移動照 AbstractHorse / LivingEntity.travelRidden */
    public boolean mount;
    /**
     * 1.21.5～1.21.11 客戶端（經 ViaBackwards）：照 1.21.11 的物理。
     * 跟 26.3 的差異：地面加速一律乘 0.216 / 摩擦³、撞擊後反彈（史萊姆 / 床各自處理）、
     * 液體高度從碰撞箱縮小 0.001 後的底部算起、很小的水流也會推、眼睛是否在水裡的判斷。
     */
    public boolean v121;
    /**
     * 1.21.x 客戶端的協議版本（v121 時才有意義）：773 = 1.21.9 / 1.21.10，772 = 1.21.7 / 1.21.8，771 = 1.21.6，770 = 1.21.5。
     * 772 以前：位移不到 1 格時只檢查終點碰撞箱裡的方塊（沒有「掃過但不精確」），沿移動軸分段的順序依實際位移決定。
     */
    public int protocol121 = 774;

    /** 這個客戶端版本沒有的方塊（ViaBackwards 會換成別的方塊給客戶端） */
    boolean newBlock(int flags) {
        return (flags & clre20.zeroSentinel.world.BlockShapes.FLAG_NEW_IN_26) != 0
                || protocol121 < 773 && (flags & clre20.zeroSentinel.world.BlockShapes.FLAG_NEW_IN_1219) != 0
                || protocol121 < 771 && (flags & clre20.zeroSentinel.world.BlockShapes.FLAG_NEW_IN_1216) != 0;
    }
    /** 坐騎種類：1 = 馬類、2 = 豬（胡蘿蔔釣竿）、3 = 快樂惡魂（挽具）、4 = 駱駝、5 = 熾足獸（扭曲蕈釣竿） */
    public int mountType = 1;
    /** 快樂惡魂：飛行速度屬性、自己的朝向（每個 tick 往玩家視角轉 8%） */
    public double flyingSpeed = 0.05;
    public float mountYaw;
    /** 馬類：後腳站立（共用旗標 32，客戶端起跳時自己站 20 tick，伺服器也會同步）、剩餘 tick、站立中仍可滑動 */
    public boolean standing;
    public int standCounter;
    public boolean allowStandSliding;
    /** 駱駝：衝刺冷卻（tick；0 才能衝刺、疾跑才有加速） */
    public int dashCooldown;
    /** 熾足獸：受凍（不在岩漿裡或上面），速度屬性 −34%、騎乘速度 × 0.35（否則 × 0.55） */
    public boolean suffocating;
    /** 豬的加速（ItemBasedSteering）：加速中、已經過的 tick、總長度（伺服器同步） */
    public boolean boosting;
    public int boostTime, boostTotal;
    public double mountWidth = 1.3964844, mountHeight = 1.6;
    /** 跳躍蓄力（playerJumpPendingScale），下一個在地面的 tick 起跳 */
    public float mountJumpPending;

    private final Collider collider = new Collider(this);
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
        public float pitch;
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
        pose = o.pose;
        swimming = o.swimming;
        fallFlying = o.fallFlying;
        fireworks = o.fireworks;
        prevSprinting = o.prevSprinting;
        prevJump = o.prevJump;
        leatherBoots = o.leatherBoots;
        wasInPowderSnow = o.wasInPowderSnow;
        eyeInWater = o.eyeInWater;
        inWater = o.inWater;
        inLava = o.inLava;
        waterHeight = o.waterHeight;
        lavaHeight = o.lavaHeight;
        waterMovementEfficiency = o.waterMovementEfficiency;
        dolphinsGrace = o.dolphinsGrace;
        fastLava = o.fastLava;
        prevShift = o.prevShift;
        hasSupport = o.hasSupport;
        supportX = o.supportX;
        supportY = o.supportY;
        supportZ = o.supportZ;
        onGroundNoBlocks = o.onGroundNoBlocks;
        stuckX = o.stuckX;
        stuckY = o.stuckY;
        stuckZ = o.stuckZ;
        weaving = o.weaving;
        bounciness = o.bounciness;
        v121 = o.v121;
        protocol121 = o.protocol121;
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
        mount = o.mount;
        mountWidth = o.mountWidth;
        mountHeight = o.mountHeight;
        mountJumpPending = o.mountJumpPending;
        mountType = o.mountType;
        flyingSpeed = o.flyingSpeed;
        mountYaw = o.mountYaw;
        dashCooldown = o.dashCooldown;
        suffocating = o.suffocating;
        standing = o.standing;
        standCounter = o.standCounter;
        allowStandSliding = o.allowStandSliding;
        boosting = o.boosting;
        boostTime = o.boostTime;
        boostTotal = o.boostTotal;
    }

    private double width() {
        return mount ? mountWidth : 0.6 * scale;
    }

    private double height(int p) {
        if (mount) {
            return mountHeight;
        }
        return (p == POSE_SWIMMING || p == POSE_FALL_FLYING ? 0.6 : p == POSE_CROUCHING ? 1.5 : 1.8) * scale;
    }

    private double eyeHeight(int p) {
        return (p == POSE_SWIMMING || p == POSE_FALL_FLYING ? 0.4F : p == POSE_CROUCHING ? 1.27F : 1.62F) * scale;
    }

    private void makeBox(double[] b, double px, double py, double pz, int crouch) {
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
        movedThisTick = false;
        curShift = in.shift;
        inPowderSnow = false;
        tickStartX = x;
        tickStartY = y;
        tickStartZ = z;
        // ---- 環境檢查：液體、攀爬、特殊方塊 ----
        makeBox(box, x, y, z, pose);
        collider.gather(world, box[0] - 1.0, box[1] - 1.0, box[2] - 1.0, box[3] + 1.0, box[4] + 1.0, box[5] + 1.0);
        if ((collider.status & Collider.UNKNOWN) != 0) {
            return exempt("unloaded");
        }
        if ((collider.status & Collider.SPECIAL) != 0) {
            return exempt("special-block");
        }
        if (touchesFlag(world, BlockShapes.FLAG_SPECIAL, 1.0)) {
            return exempt("special-block");
        }

        // 卡在方塊裡（原版會把玩家推出來）
        makeBox(box, x, y, z, pose);
        collider.gather(world, box[0], box[1], box[2], box[3], box[4], box[5]);
        if (!collider.noCollision(box[0] + 1.0E-7, box[1] + 1.0E-7, box[2] + 1.0E-7, box[3] - 1.0E-7, box[4] - 1.0E-7, box[5] - 1.0E-7)) {
            return exempt("inside-block");
        }

        // ---- Entity.baseTick：液體（眼睛在水裡用上一次的結果） ----
        boolean wasEyeInWater = eyeInWater;
        if (!updateFluids(world)) {
            return false;
        }
        if (trace) {
            System.out.printf("[trace] fluids water %.6f lava %.6f eye %s->%s v after current (%.6f,%.6f,%.6f) onGround %s pose %d%n",
                    waterHeight, lavaHeight, wasEyeInWater, eyeInWater, vx, vy, vz, onGround, pose);
        }
        if (inWater) {
            fallDistance = 0.0;
        }
        // updateSwimming（疾跑狀態是上一個 tick 的）
        if (swimming) {
            swimming = prevSprinting && inWater;
        } else {
            int feet = world.block(SimMath.floor(x), SimMath.floor(y), SimMath.floor(z));
            swimming = prevSprinting && wasEyeInWater && inWater && feet > 0
                    && (BlockShapes.fluid(feet) & BlockShapes.FL_TYPE_MASK) == BlockShapes.FL_WATER;
        }
        if (inLava) {
            fallDistance *= 0.5;
        }

        // ---- LocalPlayer.aiStep：潛行減速用上一個 tick 的潛行鍵 ----
        boolean crouching = !swimming && canFit(world, POSE_CROUCHING) && (prevShift || !canFit(world, POSE_STANDING));
        boolean movingSlowly = crouching || (pose == POSE_SWIMMING && !inWater);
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

        if (inWater && in.shift) {
            vy += -0.04F; // goDownInWater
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
        double fluidJumpThreshold = eyeHeight(pose) < 0.4 ? 0.0 : 0.4;
        if (in.jump) {
            double fluidHeight = inLava ? lavaHeight : waterHeight;
            boolean inWaterAndHasFluidHeight = inWater && fluidHeight > 0.0;
            if (!inWaterAndHasFluidHeight || onGround && !(fluidHeight > fluidJumpThreshold)) {
                if (!inLava || onGround && lavaHeight <= fluidJumpThreshold) {
                    if ((onGround || inWaterAndHasFluidHeight && fluidHeight <= fluidJumpThreshold) && noJumpDelay == 0) {
                        jumpFromGround(world, in);
                        noJumpDelay = 10;
                    }
                } else {
                    vy += 0.04F; // jumpInLiquid(LAVA)
                }
            } else {
                vy += 0.04F; // jumpInLiquid(WATER)
            }
        } else {
            noJumpDelay = 0;
        }

        // LivingEntity.aiStep：緩降 / 飄浮效果每個 tick 歸零摔落距離（細雪的「掉落中」碰撞形狀看這個）
        if (slowFalling || levitationAmplifier >= 0) {
            fallDistance = 0.0;
        }
        // ---- Player.travel：游泳時依視角上下 ----
        if (swimming) {
            double lookY = -SimMath.sin(in.pitch * (float) (Math.PI / 180.0));
            double multiplier = lookY < -0.2 ? 0.085 : 0.06;
            int head = world.block(SimMath.floor(x), SimMath.floor(y + 1.0 - 0.1), SimMath.floor(z));
            if (lookY <= 0.0 || in.jump || (head > 0 && (BlockShapes.fluid(head) & BlockShapes.FL_TYPE_MASK) != 0)) {
                vy = vy + (lookY - vy) * multiplier;
            }
        }
        if (inWater || inLava) {
            if (!travelInFluid(world, in, mx, mz, fluidJumpThreshold)) {
                return false;
            }
            if (!checkInsideBlocks(world, in)) {
                return false;
            }
            endTick(world, in);
            return true;
        }

        if (fallFlying) {
            // LivingEntity.aiStep：updateFallFlying（客戶端只有 checkFallDistanceAccumulation）
            if (vy > -0.5 && fallDistance > 1.0) {
                fallDistance = 1.0;
            }
            if (!onClimbable(world)) {
                updateFallFlyingMovement(in);
                if (!move(world, in)) {
                    return false;
                }
                if (!checkInsideBlocks(world, in)) {
                    return false;
                }
                endTick(world, in);
                return true;
            }
            // 碰到梯子：這個 tick 照一般空中移動，並停止滑翔
            fallFlying = false;
        }
        double startX = x, startY = y, startZ = z;
        // ---- travelInAir ----
        float speed = (float) (movementSpeed * (in.sprinting ? 1.3 : 1.0));
        int belowId = blockBelowAffectingMovement(world);
        if (belowId < 0) {
            return exempt("unloaded");
        }
        float blockFriction = onGround ? SimMath.clamp(1.0F - (1.0F - BlockShapes.friction(belowId)) * frictionModifier, 0.0F, 1.0F) : 1.0F;
        float moveSpeed = onGround
                ? (blockFriction > 0.6 || v121 ? speed * (0.21600002F / (blockFriction * blockFriction * blockFriction)) : speed)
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
        boolean climbing = onClimbable(world);
        if (climbing) {
            // handleOnClimbable
            fallDistance = 0.0;
            vx = Math.max(-0.15F, Math.min(0.15F, vx));
            vz = Math.max(-0.15F, Math.min(0.15F, vz));
            vy = Math.max(vy, -0.15F);
            int ib = inBlock(world);
            if (vy < 0.0 && in.shift && !(ib > 0 && (BlockShapes.flags(ib) & BlockShapes.FLAG_SCAFFOLDING) != 0)) {
                vy = 0.0;
            }
        }
        if (!move(world, in)) {
            return false;
        }
        // 攀爬往上的 0.2 只改回傳的移動量；緩降的「下降中」看的是實體本身的速度（移動後、改成 0.2 之前）
        double deltaY = vy;
        if ((horizontalCollision || in.jump) && (onClimbable(world) || wasInPowderSnow && leatherBoots)) {
            vy = 0.2;
        }
        double movementY = vy;
        if (levitationAmplifier >= 0) {
            movementY += (0.05 * (levitationAmplifier + 1) - vy) * 0.2;
        } else {
            boolean falling = deltaY <= 0.0;
            movementY -= falling && slowFalling ? Math.min(gravity, 0.01) : gravity;
        }
        float airDrag = SimMath.clamp(1.0F - (1.0F - 0.91F) * airDragModifier, 0.0F, 1.0F);
        float friction = blockFriction * airDrag;
        float verticalFriction = SimMath.clamp(1.0F - (1.0F - 0.98F) * airDragModifier, 0.0F, 1.0F);
        vx = vx * friction;
        vy = movementY * verticalFriction;
        vz = vz * friction;

        // ---- applyEffectsFromBlocks：站在黏液塊上變慢；進入蜘蛛網 / 甜莓叢 ----
        if (onGround) {
            int effect = onPosBlock(world, 0.2F);
            if (effect > 0 && (BlockShapes.flags(effect) & BlockShapes.FLAG_SLIME) != 0) {
                double absDeltaY = Math.abs(vy);
                if (absDeltaY < 0.1 && !in.shift) {
                    double scale = 0.4 + absDeltaY * 0.2;
                    vx *= scale;
                    vz *= scale;
                }
            }
        }
        if (!checkInsideBlocks(world, in)) {
            return false;
        }

        endTick(world, in);
        return true;
    }

    /**
     * 馬類坐騎的一個 tick（LivingEntity.aiStep → travelRidden → AbstractHorse.tickRidden / getRiddenInput、travelInAir）。
     * {@code in} 的按鍵要是玩家「上一個 tick」的（坐騎在乘客之前 tick），視角是這個 tick 的。
     * {@code zeroInput} = 馬在用後腳站立（不能移動）。液體、攀爬不判定。
     */
    public boolean tickMount(BlockSource world, Input in, boolean zeroInput) {
        exemptReason = null;
        movedThisTick = false;
        curShift = false;
        inPowderSnow = false;
        tickStartX = x;
        tickStartY = y;
        tickStartZ = z;
        if (mountType == 5) {
            // Strider.tick：在 super.tick 之前依目前位置判定受凍（STRIDER_WARM_BLOCKS = 岩漿）
            int inside = world.block(SimMath.floor(x), SimMath.floor(y), SimMath.floor(z));
            int on = onPosBlock(world, 0.2F);
            if (inside < 0 || on < 0) {
                return exempt("unloaded");
            }
            boolean warm = fluidType(inside) == BlockShapes.FL_LAVA || fluidType(on) == BlockShapes.FL_LAVA || lavaHeight > 0.0;
            suffocating = !warm;
        }
        pose = POSE_STANDING;
        makeBox(box, x, y, z, pose);
        collider.gather(world, box[0] - 1.0, box[1] - 1.0, box[2] - 1.0, box[3] + 1.0, box[4] + 1.0, box[5] + 1.0);
        if ((collider.status & Collider.UNKNOWN) != 0) {
            return exempt("unloaded");
        }
        if ((collider.status & Collider.SPECIAL) != 0 || touchesFlag(world, BlockShapes.FLAG_SPECIAL, 1.0)) {
            return exempt("special-block");
        }
        makeBox(box, x, y, z, pose);
        collider.gather(world, box[0], box[1], box[2], box[3], box[4], box[5]);
        if (!collider.noCollision(box[0] + 1.0E-7, box[1] + 1.0E-7, box[2] + 1.0E-7, box[3] - 1.0E-7, box[4] - 1.0E-7, box[5] - 1.0E-7)) {
            return exempt("inside-block");
        }
        if (!updateFluids(world)) {
            return false;
        }
        // 熾足獸可以站在岩漿上（canStandOnFluid），在岩漿裡也照一般方式移動
        if (inWater || inLava && mountType != 5) {
            return exempt("fluid");
        }
        if (onClimbable(world)) {
            return exempt("climbable");
        }
        // 玩家的 xxa / zza（LocalPlayer.aiStep：正規化、×0.98、方形移動修正）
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
        if (mx * mx + mz * mz != 0.0F) {
            mx *= 0.98F;
            mz *= 0.98F;
            if (in.itemUseMultiplier != 1.0F) {
                mx *= in.itemUseMultiplier;
                mz *= in.itemUseMultiplier;
            }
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
        // LivingEntity.aiStep（非玩家：每個軸分開歸零）
        if (noJumpDelay > 0) {
            noJumpDelay--;
        }
        if (Math.abs(vx) < 0.003) {
            vx = 0.0;
        }
        if (Math.abs(vz) < 0.003) {
            vz = 0.0;
        }
        if (Math.abs(vy) < 0.003) {
            vy = 0.0;
        }
        if (mountType == 3) {
            return ghastTravel(world, in, mx, mz);
        }
        if (slowFalling || levitationAmplifier >= 0) {
            fallDistance = 0.0;
        }
        // getRiddenInput
        double ix, iz;
        if (mountType == 2 || mountType == 5) {
            // Pig / Strider：一直往前；tickRidden 先推進加速計時
            ix = 0.0;
            iz = 1.0;
            if (boosting && boostTime++ > boostTotal) {
                boosting = false;
            }
        } else if (onGround && mountJumpPending == 0.0F && (zeroInput || standing && !allowStandSliding)) {
            ix = 0.0;
            iz = 0.0;
        } else {
            float sideways = mx * 0.5F;
            float forward = mz;
            if (forward <= 0.0F) {
                forward *= 0.25F;
            }
            ix = sideways;
            iz = forward;
        }
        // tickRidden：駱駝衝刺（Camel.executeRidersJump：往朝向衝、冷卻 55 tick）
        if (onGround && mountType == 4) {
            if (mountJumpPending > 0.0F) {
                float amount = mountJumpPending;
                double jumpMomentum = (float) jumpStrength * 1.0F * blockJumpFactor(world)
                        + (jumpBoostAmplifier >= 0 ? 0.1F * (jumpBoostAmplifier + 1.0F) : 0.0F);
                // getLookAngle（駱駝的俯仰角 = 玩家 × 0.5）× (1, 0, 1)，正規化
                float xr = in.pitch * 0.5F * (float) (Math.PI / 180.0);
                float yr = -in.yaw * (float) (Math.PI / 180.0);
                float yCos = SimMath.cos(yr), ySin = SimMath.sin(yr), xCos = SimMath.cos(xr);
                double lx = ySin * xCos, lz = yCos * xCos;
                double ll = Math.sqrt(lx * lx + lz * lz);
                if (ll < 1.0E-5F) {
                    lx = 0.0;
                    lz = 0.0;
                } else {
                    lx /= ll;
                    lz /= ll;
                }
                double sc = 22.2222F * amount * movementSpeed * blockSpeedFactor(world);
                vx += lx * sc;
                vy += 1.4285F * amount * jumpMomentum;
                vz += lz * sc;
                dashCooldown = 55;
            }
            mountJumpPending = 0.0F;
        }
        // tickRidden：起跳（馬類）
        if (onGround && mountType == 1) {
            if (mountJumpPending > 0.0F) {
                float amount = mountJumpPending;
                double impulse = (float) jumpStrength * amount * blockJumpFactor(world)
                        + (jumpBoostAmplifier >= 0 ? 0.1F * (jumpBoostAmplifier + 1.0F) : 0.0F);
                vy = impulse;
                if (iz > 0.0) {
                    float sin = SimMath.sin(in.yaw * (float) (Math.PI / 180.0));
                    float cos = SimMath.cos(in.yaw * (float) (Math.PI / 180.0));
                    vx += -0.4F * sin * amount;
                    vz += 0.4F * cos * amount;
                }
            }
            mountJumpPending = 0.0F;
        }
        // travelInAir（getRiddenSpeed = 移動速度屬性；空中 = 速度 × 0.1）
        float boostFactor = boosting ? 1.0F + 1.15F * SimMath.sin((float) boostTime / boostTotal * (float) Math.PI) : 1.0F;
        float speed = mountType == 5
                // Strider.getRiddenSpeed：速度屬性（受凍時 −34%）× (受凍 0.35 / 0.55) × 加速倍率
                ? (float) (movementSpeed * (suffocating ? 1.0 + (double) -0.34F : 1.0) * (suffocating ? 0.35F : 0.55F) * boostFactor)
                : mountType == 4
                ? (float) movementSpeed + (in.sprinting && dashCooldown == 0 ? 0.1F : 0.0F)
                : mountType == 2
                ? (float) (movementSpeed * 0.225 * (boosting ? 1.0F + 1.15F * SimMath.sin((float) boostTime / boostTotal * (float) Math.PI) : 1.0F))
                : (float) movementSpeed;
        int belowId = blockBelowAffectingMovement(world);
        if (belowId < 0) {
            return exempt("unloaded");
        }
        float blockFriction = onGround ? SimMath.clamp(1.0F - (1.0F - BlockShapes.friction(belowId)) * frictionModifier, 0.0F, 1.0F) : 1.0F;
        float moveSpeed = onGround
                ? (blockFriction > 0.6 || v121 ? speed * (0.21600002F / (blockFriction * blockFriction * blockFriction)) : speed)
                : speed * 0.1F;
        moveRelative(ix, iz, moveSpeed, in.yaw);
        Input noShift = MOUNT_INPUT;
        if (!move(world, noShift)) {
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
        if (onGround) {
            int effect = onPosBlock(world, 0.2F);
            if (effect > 0 && (BlockShapes.flags(effect) & BlockShapes.FLAG_SLIME) != 0) {
                double absDeltaY = Math.abs(vy);
                if (absDeltaY < 0.1) {
                    double sc = 0.4 + absDeltaY * 0.2;
                    vx *= sc;
                    vz *= sc;
                }
            }
        }
        if (!checkInsideBlocks(world, noShift)) {
            return false;
        }
        wasInPowderSnow = inPowderSnow;
        // Strider.floatStrider：在岩漿裡時，站在岩漿面上就算在地面，否則往上浮
        if (mountType == 5 && inLava) {
            int bx = SimMath.floor(x), by = SimMath.floor(y), bz = SimMath.floor(z);
            int above = world.block(bx, by + 1, bz);
            if (above < 0) {
                return exempt("unloaded");
            }
            if (y > by + 0.5 - 1.0E-5F && fluidType(above) != BlockShapes.FL_LAVA) {
                onGround = true;
            } else {
                vx = vx * 0.5;
                vy = vy * 0.5 + 0.05;
                vz = vz * 0.5;
            }
        }
        // Camel.tick：移動之後冷卻 -1
        if (mountType == 4 && dashCooldown > 0) {
            dashCooldown--;
        }
        // AbstractHorse.tick：站立計時、沒在站立時不能再滑動
        if (mountType == 1) {
            if (standCounter > 0 && --standCounter <= 0) {
                standing = false;
                standCounter = 0;
            }
            if (!standing) {
                allowStandSliding = false;
            }
        }
        return true;
    }

    private static final Input MOUNT_INPUT = new Input();

    /** HappyGhast：getRiddenInput（往視角方向飛、跳躍鍵往上）、tickRidden（朝向慢慢轉）、travelFlying（×0.91，沒有重力） */
    private boolean ghastTravel(BlockSource world, Input in, float xxa, float zza) {
        float strafe = xxa;
        float forward = 0.0F;
        float up = 0.0F;
        if (zza != 0.0F) {
            float forwardLook = SimMath.cos(in.pitch * (float) (Math.PI / 180.0));
            float upLook = -SimMath.sin(in.pitch * (float) (Math.PI / 180.0));
            if (zza < 0.0F) {
                forwardLook *= -0.5F;
                upLook *= -0.5F;
            }
            up = upLook;
            forward = forwardLook;
        }
        if (in.jump) {
            up += 0.5F;
        }
        double sc = 3.9F * flyingSpeed;
        double ix = strafe * sc, iy = up * sc, iz = forward * sc;
        float diff = wrapDegrees(in.yaw - mountYaw);
        mountYaw += diff * 0.08F;
        float speed = (float) flyingSpeed * 5.0F / 3.0F;
        // Entity.moveRelative（含 Y）
        double lenSq = ix * ix + iy * iy + iz * iz;
        if (!(lenSq < 1.0E-7)) {
            if (lenSq > 1.0) {
                double l = Math.sqrt(lenSq);
                ix /= l;
                iy /= l;
                iz /= l;
            }
            ix *= speed;
            iy *= speed;
            iz *= speed;
            float sin = SimMath.sin(mountYaw * (float) (Math.PI / 180.0));
            float cos = SimMath.cos(mountYaw * (float) (Math.PI / 180.0));
            vx += ix * cos - iz * sin;
            vy += iy;
            vz += iz * cos + ix * sin;
        }
        if (!move(world, MOUNT_INPUT)) {
            return false;
        }
        vx *= 0.91F;
        vy *= 0.91F;
        vz *= 0.91F;
        if (!checkInsideBlocks(world, MOUNT_INPUT)) {
            return false;
        }
        wasInPowderSnow = inPowderSnow;
        return true;
    }

    /** Mth.wrapDegrees(float) */
    static float wrapDegrees(float degrees) {
        float f = degrees % 360.0F;
        if (f >= 180.0F) {
            f -= 360.0F;
        }
        if (f < -180.0F) {
            f += 360.0F;
        }
        return f;
    }

    /**
     * 坐騎重新同步：位置用回報的，在地面與否看腳下，速度用上一個 tick 的位移估計（est = false 時歸零）。
     * 回傳 false 表示區塊沒載入。
     */
    public boolean mountResync(BlockSource world, double nx, double ny, double nz, double ddx, double ddy, double ddz, boolean est) {
        x = nx;
        y = ny;
        z = nz;
        pose = POSE_STANDING;
        stuckX = stuckY = stuckZ = 0;
        horizontalCollision = false;
        hasSupport = false;
        makeBox(box, x, y, z, pose);
        collider.gather(world, box[0], box[1] - 0.01, box[2], box[3], box[1], box[5]);
        if ((collider.status & Collider.UNKNOWN) != 0) {
            return false;
        }
        onGround = !collider.noCollision(box[0] + 1.0E-7, box[1] - 1.0E-3, box[2] + 1.0E-7, box[3] - 1.0E-7, box[1] - 1.0E-7, box[5] - 1.0E-7);
        if (est && mountType == 3) {
            vx = ddx * 0.91F;
            vy = ddy * 0.91F;
            vz = ddz * 0.91F;
        } else if (est) {
            int below = blockBelowAffectingMovement(world);
            float f = (onGround && below > 0 ? BlockShapes.friction(below) : 1.0F) * 0.91F;
            vx = ddx * f;
            vz = ddz * f;
            // 在地面時原版每個 tick 結束的垂直速度是 (0 − 重力) × 0.98，下一次移動才會碰到地面、保持在地面
            vy = onGround ? -gravity * 0.98F : (ddy - gravity) * 0.98F;
        } else {
            vx = vz = 0.0;
            vy = onGround && mountType != 3 ? -gravity * 0.98F : 0.0;
        }
        return true;
    }

    /** tick 結束：Player.updatePlayerPose，之後是綁著的煙火實體的 tick（FireworkRocketEntity：鞘翅飛行時推進） */
    private void endTick(BlockSource world, Input in) {
        endTickPose(world, in);
        if (fallFlying && fireworks > 0) {
            float xRot = in.pitch * (float) (Math.PI / 180.0);
            float yRot = -in.yaw * (float) (Math.PI / 180.0);
            float yCos = SimMath.cos(yRot), ySin = SimMath.sin(yRot), xCos = SimMath.cos(xRot), xSin = SimMath.sin(xRot);
            double lx = ySin * xCos, ly = -xSin, lz = yCos * xCos;
            for (int i = 0; i < fireworks; i++) {
                vx += lx * 0.1 + (lx * 1.5 - vx) * 0.5;
                vy += ly * 0.1 + (ly * 1.5 - vy) * 0.5;
                vz += lz * 0.1 + (lz * 1.5 - vz) * 0.5;
            }
        }
    }

    private void endTickPose(BlockSource world, Input in) {
        prevShift = in.shift;
        prevJump = in.jump;
        wasInPowderSnow = inPowderSnow;
        prevSprinting = in.sprinting;
        if (canFit(world, POSE_SWIMMING)) {
            int desired = swimming ? POSE_SWIMMING : fallFlying ? POSE_FALL_FLYING : in.shift ? POSE_CROUCHING : POSE_STANDING;
            if (canFit(world, desired)) {
                pose = desired;
            } else if (canFit(world, POSE_CROUCHING)) {
                pose = POSE_CROUCHING;
            } else {
                pose = POSE_SWIMMING;
            }
        }
    }

    /** LivingEntity.updateFallFlyingMovement */
    private void updateFallFlyingMovement(Input in) {
        float xRot = in.pitch * (float) (Math.PI / 180.0);
        float yRot = -in.yaw * (float) (Math.PI / 180.0);
        float yCos = SimMath.cos(yRot), ySin = SimMath.sin(yRot), xCos = SimMath.cos(xRot), xSin = SimMath.sin(xRot);
        double lx = ySin * xCos, ly = -xSin, lz = yCos * xCos;
        float leanAngle = in.pitch * (float) (Math.PI / 180.0);
        double lookHor = Math.sqrt(lx * lx + lz * lz);
        double moveHor = Math.sqrt(vx * vx + vz * vz);
        double g = vy <= 0.0 && slowFalling ? Math.min(gravity, 0.01) : gravity;
        double lift = Math.cos(leanAngle);
        lift = lift * lift;
        double mx = vx, my = vy + g * (-1.0 + lift * 0.75), mz = vz;
        if (my < 0.0 && lookHor > 0.0) {
            double convert = my * -0.1 * lift;
            mx += lx * convert / lookHor;
            my += convert;
            mz += lz * convert / lookHor;
        }
        if (leanAngle < 0.0F && lookHor > 0.0) {
            double convert = moveHor * -SimMath.sin(leanAngle) * 0.04;
            mx += -lx * convert / lookHor;
            my += convert * 3.2;
            mz += -lz * convert / lookHor;
        }
        if (lookHor > 0.0) {
            mx += (lx / lookHor * moveHor - mx) * 0.1;
            mz += (lz / lookHor * moveHor - mz) * 0.1;
        }
        vx = mx * 0.99F;
        vy = my * 0.98F;
        vz = mz * 0.99F;
    }

    /** LivingEntity.travelInFluid（水 / 岩漿） */
    private boolean travelInFluid(BlockSource world, Input in, float mx, float mz, double fluidJumpThreshold) {
        boolean isFalling = vy <= 0.0;
        double oldY = y;
        double baseGravity = isFalling && slowFalling ? Math.min(gravity, 0.01) : gravity;
        if (inWater) {
            float slowDown = in.sprinting ? 0.9F : 0.8F;
            float speed = 0.02F;
            float waterWalker = waterMovementEfficiency;
            if (!onGround) {
                waterWalker *= 0.5F;
            }
            if (waterWalker > 0.0F) {
                slowDown += (0.54600006F - slowDown) * waterWalker;
                float attrSpeed = (float) (movementSpeed * (in.sprinting ? 1.3 : 1.0));
                speed += (attrSpeed - speed) * waterWalker;
            }
            if (dolphinsGrace) {
                slowDown = 0.96F;
            }
            moveRelative(mx, mz, speed, in.yaw);
            if (!move(world, in)) {
                return false;
            }
            double nx = vx, ny = vy, nz = vz;
            if (horizontalCollision && onClimbable(world)) {
                ny = 0.2;
            }
            nx *= slowDown;
            ny *= 0.8F;
            nz *= slowDown;
            vx = nx;
            vz = nz;
            vy = fluidFallingAdjusted(baseGravity, isFalling, ny, in.sprinting);
        } else {
            moveRelative(mx, mz, 0.02F, in.yaw);
            if (!move(world, in)) {
                return false;
            }
            if (lavaHeight <= fluidJumpThreshold) {
                vx *= 0.5;
                vy *= 0.8F;
                vz *= 0.5;
                vy = fluidFallingAdjusted(baseGravity, isFalling, vy, in.sprinting);
            } else {
                vx *= 0.5;
                vy *= 0.5;
                vz *= 0.5;
            }
            if (baseGravity != 0.0) {
                vy += -baseGravity / 4.0;
            }
        }
        // jumpOutOfFluid
        if (horizontalCollision) {
            makeBox(box, x, y, z, pose);
            double ox = vx, oy = vy + 0.6F - y + oldY, oz = vz;
            double minX = box[0] + ox, minY = box[1] + oy, minZ = box[2] + oz;
            double maxX = box[3] + ox, maxY = box[4] + oy, maxZ = box[5] + oz;
            collider.gather(world, minX, minY, minZ, maxX, maxY, maxZ);
            if ((collider.status & Collider.UNKNOWN) != 0) {
                return exempt("unloaded");
            }
            if (collider.noCollision(minX, minY, minZ, maxX, maxY, maxZ) && !containsAnyLiquid(world, minX, minY, minZ, maxX, maxY, maxZ)) {
                vy = 0.3F;
            }
        }
        return true;
    }

    private double fluidFallingAdjusted(double baseGravity, boolean isFalling, double my, boolean sprinting) {
        if (baseGravity != 0.0 && !sprinting) {
            if (isFalling && Math.abs(my - 0.005) >= 0.003 && Math.abs(my - baseGravity / 16.0) < 0.003) {
                return -0.003;
            }
            return my - baseGravity / 16.0;
        }
        return my;
    }

    /** Entity.moveRelative */
    private void moveRelative(double ix, double iz, float moveSpeed, float yaw) {
        double lenSq = ix * ix + iz * iz;
        if (lenSq >= 1.0E-7) {
            if (lenSq > 1.0) {
                double l = Math.sqrt(lenSq);
                ix /= l;
                iz /= l;
            }
            ix *= moveSpeed;
            iz *= moveSpeed;
            float sin = SimMath.sin(yaw * (float) (Math.PI / 180.0));
            float cos = SimMath.cos(yaw * (float) (Math.PI / 180.0));
            vx += ix * cos - iz * sin;
            vz += iz * cos + ix * sin;
        }
    }

    private static boolean containsAnyLiquid(BlockSource world, double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
        int x0 = SimMath.floor(minX), x1 = (int) Math.ceil(maxX) - 1;
        int y0 = SimMath.floor(minY), y1 = (int) Math.ceil(maxY) - 1;
        int z0 = SimMath.floor(minZ), z1 = (int) Math.ceil(maxZ) - 1;
        for (int bx = x0; bx <= x1; bx++) {
            for (int by = y0; by <= y1; by++) {
                for (int bz = z0; bz <= z1; bz++) {
                    int id = world.block(bx, by, bz);
                    if (id > 0 && (BlockShapes.fluid(id) & BlockShapes.FL_TYPE_MASK) != 0) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    // ---------- 液體（EntityFluidInteraction） ----------

    static int fluidType(int id) {
        return id > 0 ? BlockShapes.fluid(id) & BlockShapes.FL_TYPE_MASK : 0;
    }

    private static float ownHeight(int id) {
        return id > 0 ? ((BlockShapes.fluid(id) >> BlockShapes.FL_AMOUNT_SHIFT) & 15) / 9.0F : 0.0F;
    }

    /** FluidState.getHeight：上方是同種液體時為 1 */
    static float fluidHeightAt(BlockSource world, int id, int bx, int by, int bz) {
        int type = fluidType(id);
        if (type != 0 && fluidType(world.block(bx, by + 1, bz)) == type) {
            return 1.0F;
        }
        return ownHeight(id);
    }

    /**
     * Entity.baseTick 的液體判定：液體高度、眼睛是否在水裡、水流推力（直接加到速度）。
     * 範圍內有未載入的方塊時回傳 false。
     */
    private boolean updateFluids(BlockSource world) {
        return updateFluids(world, false);
    }

    /** waterOnly：1.21.11 LivingEntity.checkFallDamage 的 updateInWaterStateAndDoWaterCurrentPushing（只更新水、只推水流，岩漿與眼睛狀態不變） */
    private boolean updateFluids(BlockSource world, boolean waterOnly) {
        makeBox(box, x, y, z, pose);
        double minX = box[0] + 0.001, minY = box[1] + 0.001, minZ = box[2] + 0.001;
        double maxX = box[3] - 0.001, maxY = box[4] - 0.001, maxZ = box[5] - 0.001;
        int x0 = SimMath.floor(minX), y0 = SimMath.floor(minY), z0 = SimMath.floor(minZ);
        int x1 = (int) Math.ceil(maxX) - 1, y1 = (int) Math.ceil(maxY) - 1, z1 = (int) Math.ceil(maxZ) - 1;
        // 1.21.11 Entity.updateFluidHeightAndDoFluidPushing：高度從縮小 0.001 後的底部算
        double entityY = v121 ? minY : box[1];
        int eyeBlockX = SimMath.floor(x), eyeBlockZ = SimMath.floor(z);
        double eyeY = y + eyeHeight(pose);
        double wHeight = 0.0, lHeight = 0.0;
        boolean eyeWater = false;
        // 水流（每種液體各一組累加）
        double wcx = 0, wcy = 0, wcz = 0, wch = 0;
        int wcn = 0;
        double lcx = 0, lcy = 0, lcz = 0, lch = 0;
        int lcn = 0;
        for (int bx = x0; bx <= x1; bx++) {
            for (int by = y0; by <= y1; by++) {
                for (int bz = z0; bz <= z1; bz++) {
                    int id = world.block(bx, by, bz);
                    if (id < 0) {
                        return exempt("unloaded");
                    }
                    int type = fluidType(id);
                    if (type == 0) {
                        continue;
                    }
                    double fluidBottom = by;
                    double fluidTop = fluidBottom + fluidHeightAt(world, id, bx, by, bz);
                    if (fluidTop < minY) {
                        continue;
                    }
                    if (type == BlockShapes.FL_WATER && bx == eyeBlockX && bz == eyeBlockZ && eyeY >= fluidBottom) {
                        double camTop = fluidBottom + heightForCamera(world, id, bx, by, bz);
                        if (eyeY <= camTop) {
                            eyeWater = true;
                        }
                    }
                    double h;
                    if (type == BlockShapes.FL_WATER) {
                        wHeight = Math.max(fluidTop - entityY, wHeight);
                        h = wHeight;
                    } else {
                        lHeight = Math.max(fluidTop - entityY, lHeight);
                        h = lHeight;
                    }
                    if (!flow(world, id, bx, by, bz, flowOut)) {
                        return exempt("unloaded");
                    }
                    double fx = flowOut[0], fy = flowOut[1], fz = flowOut[2];
                    if (trace) {
                        StringBuilder nb = new StringBuilder();
                        for (int d = 0; d < 4; d++) {
                            int nid = world.block(bx + DIR_X[d], by, bz + DIR_Z[d]);
                            nb.append(" n").append(d).append('=').append(Integer.toHexString(BlockShapes.fluid(nid)));
                        }
                        System.out.printf("[trace]   fluid %d,%d,%d data %s flow (%.4f,%.4f,%.4f)%s%n", bx, by, bz,
                                Integer.toHexString(BlockShapes.fluid(id)), fx, fy, fz, nb);
                    }
                    if (type == BlockShapes.FL_WATER) {
                        wch = Math.max(h, wch);
                        if (wch < 0.4) {
                            fx *= wch;
                            fy *= wch;
                            fz *= wch;
                        }
                        wcx += fx;
                        wcy += fy;
                        wcz += fz;
                        wcn++;
                    } else {
                        lch = Math.max(h, lch);
                        if (lch < 0.4) {
                            fx *= lch;
                            fy *= lch;
                            fz *= lch;
                        }
                        lcx += fx;
                        lcy += fy;
                        lcz += fz;
                        lcn++;
                    }
                }
            }
        }
        waterHeight = wHeight;
        inWater = wHeight > 0.0;
        if (waterOnly) {
            if (inWater) {
                applyCurrent(wcx, wcy, wcz, wcn, 0.014);
            }
            return true;
        }
        lavaHeight = lHeight;
        inLava = lHeight > 0.0;
        eyeInWater = v121 ? eyeInWater121(world) : eyeWater;
        if (inWater) {
            applyCurrent(wcx, wcy, wcz, wcn, 0.014);
        }
        if (inLava) {
            applyCurrent(lcx, lcy, lcz, lcn, fastLava ? 0.007 : 0.0023333333333333335);
        }
        return true;
    }

    private final double[] flowOut = new double[3];

    /** 1.21.11 Entity.updateFluidOnEyes：眼睛所在方塊的液體高度 > 眼睛高度 */
    private boolean eyeInWater121(BlockSource world) {
        double eyeY = y + eyeHeight(pose);
        int bx = SimMath.floor(x), by = SimMath.floor(eyeY), bz = SimMath.floor(z);
        int id = world.block(bx, by, bz);
        if (id < 0 || fluidType(id) != BlockShapes.FL_WATER) {
            return false;
        }
        return by + fluidHeightAt(world, id, bx, by, bz) > eyeY;
    }

    private void applyCurrent(double ax, double ay, double az, int count, double scale) {
        // 26.3：累加的水流長度平方 < 1e-5 不推；1.21.11：只要不是 0 就推
        if (count == 0 || (v121 ? ax == 0.0 && ay == 0.0 && az == 0.0 : ax * ax + ay * ay + az * az < 1.0E-5F)) {
            return;
        }
        double ix, iy, iz;
        if (mount) {
            // 非玩家：方向正規化（同 BoatSim）
            double len = Math.sqrt(ax * ax + ay * ay + az * az);
            ix = ax / len;
            iy = ay / len;
            iz = az / len;
        } else {
            ix = ax * (1.0 / count);
            iy = ay * (1.0 / count);
            iz = az * (1.0 / count);
        }
        ix *= scale;
        iy *= scale;
        iz *= scale;
        if (Math.abs(vx) < 0.003 && Math.abs(vz) < 0.003) {
            double len = Math.sqrt(ix * ix + iy * iy + iz * iz);
            if (len < 0.0045000000000000005) {
                // normalize().scale(0.0045)
                if (len < 1.0E-5F) {
                    ix = 0;
                    iy = 0;
                    iz = 0;
                } else {
                    ix = ix / len * 0.0045000000000000005;
                    iy = iy / len * 0.0045000000000000005;
                    iz = iz / len * 0.0045000000000000005;
                }
            }
        }
        vx += ix;
        vy += iy;
        vz += iz;
    }

    /** FluidState.getHeightForCamera：液體源頭且上方方塊底面完整時為 1 */
    private static float heightForCamera(BlockSource world, int id, int bx, int by, int bz) {
        if ((BlockShapes.fluid(id) & BlockShapes.FL_SOURCE) != 0) {
            int above = world.block(bx, by + 1, bz);
            if (above > 0 && (BlockShapes.fluid(above) & BlockShapes.FL_STURDY_DOWN) != 0) {
                return 1.0F;
            }
        }
        return fluidHeightAt(world, id, bx, by, bz);
    }

    private static final int[] DIR_X = {0, 0, -1, 1};
    private static final int[] DIR_Z = {-1, 1, 0, 0};

    /** FlowingFluid.getFlow（結果已正規化）；鄰近方塊未載入時回傳 false */
    static boolean flow(BlockSource world, int id, int bx, int by, int bz, double[] out) {
        int type = fluidType(id);
        float own = ownHeight(id);
        double flowX = 0.0, flowZ = 0.0;
        // Direction.Plane.HORIZONTAL 的順序：北、東、南、西
        for (int k = 0; k < 4; k++) {
            int d = HORIZONTAL_ORDER[k];
            int nx = bx + DIR_X[d], nz = bz + DIR_Z[d];
            int nid = world.block(nx, by, nz);
            if (nid < 0) {
                return false;
            }
            int ntype = fluidType(nid);
            if (ntype != 0 && ntype != type) {
                continue;
            }
            float neighborHeight = ownHeight(nid);
            float distance = 0.0F;
            if (ntype == 0) {
                neighborHeight = 0.0F;
            }
            if (neighborHeight == 0.0F) {
                if ((BlockShapes.fluid(nid) & BlockShapes.FL_BLOCKS_FLOW) == 0) {
                    int bid = world.block(nx, by - 1, nz);
                    if (bid < 0) {
                        return false;
                    }
                    int btype = fluidType(bid);
                    if (btype == 0 || btype == type) {
                        float below = btype == 0 ? 0.0F : ownHeight(bid);
                        if (below > 0.0F) {
                            distance = own - (below - 0.8888889F);
                        }
                    }
                }
            } else if (neighborHeight > 0.0F) {
                distance = own - neighborHeight;
            }
            if (distance != 0.0F) {
                flowX += DIR_X[d] * distance;
                flowZ += DIR_Z[d] * distance;
            }
        }
        double fx = flowX, fy = 0.0, fz = flowZ;
        if ((BlockShapes.fluid(id) & BlockShapes.FL_FALLING) != 0) {
            for (int k = 0; k < 4; k++) {
                int d = HORIZONTAL_ORDER[k];
                int nx = bx + DIR_X[d], nz = bz + DIR_Z[d];
                int a = world.block(nx, by, nz), b = world.block(nx, by + 1, nz);
                if (a < 0 || b < 0) {
                    return false;
                }
                if (solidFace(a, d, type) || solidFace(b, d, type)) {
                    double len = Math.sqrt(fx * fx + fz * fz);
                    if (len < 1.0E-5F) {
                        fx = 0;
                        fz = 0;
                    } else {
                        fx /= len;
                        fz /= len;
                    }
                    fy = -6.0;
                    break;
                }
            }
        }
        double len = Math.sqrt(fx * fx + fy * fy + fz * fz);
        if (len < 1.0E-5F) {
            out[0] = 0;
            out[1] = 0;
            out[2] = 0;
        } else {
            out[0] = fx / len;
            out[1] = fy / len;
            out[2] = fz / len;
        }
        return true;
    }

    /** 0 北 1 南 2 西 3 東；Direction.Plane.HORIZONTAL = 北、東、南、西 */
    private static final int[] HORIZONTAL_ORDER = {0, 3, 1, 2};

    /** FlowingFluid.isSolidFace（水平方向） */
    private static boolean solidFace(int id, int d, int type) {
        if (id <= 0) {
            return false;
        }
        int f = BlockShapes.fluid(id);
        if ((f & BlockShapes.FL_TYPE_MASK) == type) {
            return false;
        }
        if ((f & BlockShapes.FL_ICE) != 0) {
            return false;
        }
        return (f & (BlockShapes.FL_STURDY_NORTH << d)) != 0;
    }

    private boolean exempt(String reason) {
        exemptReason = reason;
        return false;
    }

    /** 玩家碰撞箱（向外 margin 格）範圍內有沒有指定旗標的方塊 */
    private boolean touchesFlag(BlockSource world, int flag, double margin) {
        makeBox(box, x, y, z, pose);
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
    private boolean canFit(BlockSource world, int crouch) {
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

    /** LivingEntity.onClimbable：腳所在的方塊（這個 tick 第一次查詢時的位置）可攀爬，或是下方有同方向梯子的打開活板門 */
    private boolean onClimbable(BlockSource world) {
        int id = inBlock(world);
        if (id <= 0) {
            return false;
        }
        int f = BlockShapes.flags(id);
        if ((f & BlockShapes.FLAG_CLIMBABLE) != 0) {
            return true;
        }
        if ((f & BlockShapes.FLAG_OPEN_TRAPDOOR) != 0) {
            int below = world.block(SimMath.floor(x), SimMath.floor(y) - 1, SimMath.floor(z));
            return below > 0 && (BlockShapes.flags(below) & BlockShapes.FLAG_LADDER) != 0
                    && facing(BlockShapes.name(below)).equals(facing(BlockShapes.name(id)));
        }
        return false;
    }

    private static String facing(String name) {
        int i = name.indexOf("facing=");
        if (i < 0) {
            return "";
        }
        int j = i + 7;
        while (j < name.length() && Character.isLetter(name.charAt(j))) {
            j++;
        }
        return name.substring(i + 7, j);
    }

    /**
     * 原版 getOnPos(offset) 位置的方塊：有支撐方塊時用它的 x / z，y 用 floor(y - offset)；
     * 但 offset ≤ 0.5 時支撐方塊是柵欄、或支撐方塊是牆 / 柵欄門，就用支撐方塊本身。
     */
    private int onPosBlock(BlockSource world, float offset) {
        if (hasSupport) {
            if (!(offset > 1.0E-5F)) {
                return world.block(supportX, supportY, supportZ);
            }
            int sid = world.block(supportX, supportY, supportZ);
            boolean fenceLike = sid > 0 && (BlockShapes.flags(sid) & BlockShapes.FLAG_FENCE_LIKE) != 0;
            String name = fenceLike ? BlockShapes.name(sid) : "";
            boolean fence = fenceLike && !name.contains("wall}") && !name.contains("fence_gate}");
            boolean wallOrGate = fenceLike && !fence;
            if ((!(offset <= 0.5) || !fence) && !wallOrGate) {
                return world.block(supportX, SimMath.floor(y - offset), supportZ);
            }
            return sid;
        }
        return world.block(SimMath.floor(x), SimMath.floor(y - offset), SimMath.floor(z));
    }

    // ---------- 進入方塊（Entity.checkInsideBlocks） ----------

    /** 這個 tick 的移動紀錄（Entity.move 記錄的 Movement；沒有時用 tick 開頭與結尾的位置） */
    private boolean movedThisTick;
    private double moveFromX, moveFromY, moveFromZ, moveRX, moveRY, moveRZ, moveDX, moveDY, moveDZ;
    private double tickStartX, tickStartY, tickStartZ;
    /** 已處理過的方塊（同一個 tick 每個方塊只觸發一次） */
    private long[] visited = new long[32];
    private int visitedCount;

    /** Entity.getInBlockState：腳所在的方塊（原版會快取，但方塊座標一變就清掉，等同每次查目前位置） */
    private int inBlock(BlockSource world) {
        return world.block(SimMath.floor(x), SimMath.floor(y), SimMath.floor(z));
    }

    private static long cellKey(int bx, int by, int bz) {
        return ((long) (bx & 0x3FFFFFF) << 38) | ((long) (bz & 0x3FFFFFF) << 12) | (by & 0xFFF);
    }

    private boolean visit(long key) {
        for (int i = 0; i < visitedCount; i++) {
            if (visited[i] == key) {
                return false;
            }
        }
        if (visitedCount == visited.length) {
            visited = java.util.Arrays.copyOf(visited, visitedCount * 2);
        }
        visited[visitedCount++] = key;
        return true;
    }

    /**
     * Entity.applyEffectsFromBlocks 的 checkInsideBlocks 部分：沿著這個 tick 的移動（依軸分段）找出碰到的方塊，
     * 依序觸發蜘蛛網、甜莓叢、蜂蜜塊、泡泡柱、細雪的效果。
     */
    private boolean checkInsideBlocks(BlockSource world, Input in) {
        visitedCount = 0;
        if (movedThisTick && moveRX * moveRX + moveRY * moveRY + moveRZ * moveRZ > 0.0) {
            double px = moveFromX, py = moveFromY, pz = moveFromZ;
            // Direction.axisStepOrder：Y 先，|x| < |z| 時 Z 先於 X（1.21.9 起依原本想移動的量；1.21.8 以前依實際位移）
            boolean zFirst = v121 && protocol121 < 773 ? Math.abs(moveRX) < Math.abs(moveRZ) : Math.abs(moveDX) < Math.abs(moveDZ);
            for (int k = 0; k < 3; k++) {
                int axis = k == 0 ? 1 : (k == 1 ? (zFirst ? 2 : 0) : (zFirst ? 0 : 2));
                double mv = axis == 0 ? moveRX : axis == 1 ? moveRY : moveRZ;
                if (mv != 0.0) {
                    double tx = px + (axis == 0 ? mv : 0), ty = py + (axis == 1 ? mv : 0), tz = pz + (axis == 2 ? mv : 0);
                    if (!insideSegment(world, in, px, py, pz, tx, ty, tz)) {
                        return false;
                    }
                    px = tx;
                    py = ty;
                    pz = tz;
                }
            }
            // 移動後位置跟記錄的終點不同（不會發生）時原版會補一段，這裡略過
        } else if (movedThisTick) {
            // 有記錄移動但實際位移是 0：整段（起點 = 終點）檢查
            if (!insideSegment(world, in, moveFromX, moveFromY, moveFromZ, x, y, z)) {
                return false;
            }
        } else {
            if (!insideSegment(world, in, tickStartX, tickStartY, tickStartZ, x, y, z)) {
                return false;
            }
        }
        return true;
    }

    private boolean insideSegment(BlockSource world, Input in, double fx, double fy, double fz, double tx, double ty, double tz) {
        double hw = width() / 2.0, h = height(pose);
        double e = 1.0E-5F;
        // 目標位置的碰撞箱內縮 1.0E-5
        double tMinX = tx - hw + e, tMinY = ty + e, tMinZ = tz - hw + e;
        double tMaxX = tx + hw - e, tMaxY = ty + h - e, tMaxZ = tz + hw - e;
        double ddx = tx - fx, ddy = ty - fy, ddz = tz - fz;
        double lenSq = ddx * ddx + ddy * ddy + ddz * ddz;
        boolean movedFar = lenSq > 0.9999900000002526 * 0.9999900000002526;
        double minX = tMinX, minY = tMinY, minZ = tMinZ, maxX = tMaxX, maxY = tMaxY, maxZ = tMaxZ;
        // BlockGetter.forEachBlockIntersectedBetween：位移太短時只看終點的碰撞箱。
        // 1.21.9 起門檻是 1e-5（其餘沿路掃過，掃過但終點沒碰到的方塊算「不精確」）；1.21.8 以前門檻是 0.99999
        float tiny = v121 && protocol121 < 773 ? 0.99999F : 1.0E-5F;
        if (!(lenSq < (double) (tiny * tiny))) {
            // 沿單一軸移動：起點與終點碰撞箱之間的範圍
            minX = Math.min(tMinX, tMinX - ddx);
            minY = Math.min(tMinY, tMinY - ddy);
            minZ = Math.min(tMinZ, tMinZ - ddz);
            maxX = Math.max(tMaxX, tMaxX - ddx);
            maxY = Math.max(tMaxY, tMaxY - ddy);
            maxZ = Math.max(tMaxZ, tMaxZ - ddz);
        }
        int x0 = SimMath.floor(minX), x1 = SimMath.floor(maxX);
        int y0 = SimMath.floor(minY), y1 = SimMath.floor(maxY);
        int z0 = SimMath.floor(minZ), z1 = SimMath.floor(maxZ);
        if ((long) (x1 - x0 + 1) * (y1 - y0 + 1) * (z1 - z0 + 1) > 4096) {
            // 異常大的移動：不判定
            return exempt("unloaded");
        }
        // 依移動方向的順序處理（起點那一側先）
        int sx = ddx < 0 ? -1 : 1, sy = ddy < 0 ? -1 : 1, sz = ddz < 0 ? -1 : 1;
        for (int ix = 0; ix <= x1 - x0; ix++) {
            int bx = sx > 0 ? x0 + ix : x1 - ix;
            for (int iy = 0; iy <= y1 - y0; iy++) {
                int by = sy > 0 ? y0 + iy : y1 - iy;
                for (int iz = 0; iz <= z1 - z0; iz++) {
                    int bz = sz > 0 ? z0 + iz : z1 - iz;
                    int id = world.block(bx, by, bz);
                    if (id < 0) {
                        return exempt("unloaded");
                    }
                    if (id == 0) {
                        continue;
                    }
                    int f = BlockShapes.flags(id);
                    if ((f & BlockShapes.FLAG_AIR) != 0) {
                        continue;
                    }
                    if ((f & (BlockShapes.FLAG_WEB | BlockShapes.FLAG_BERRY | BlockShapes.FLAG_HONEY | BlockShapes.FLAG_BUBBLE
                            | BlockShapes.FLAG_POWDER_SNOW)) == 0) {
                        continue;
                    }
                    if ((f & BlockShapes.FLAG_POWDER_SNOW) != 0 && !powderInside(world, id, bx, by, bz, fx, fy, fz, ddx, ddy, ddz)) {
                        continue;
                    }
                    if (!visit(cellKey(bx, by, bz))) {
                        continue;
                    }
                    boolean precise = movedFar || (tMinX < bx + 1 && tMaxX > bx && tMinY < by + 1 && tMaxY > by && tMinZ < bz + 1 && tMaxZ > bz);
                    entityInside(world, in, id, f, bx, by, bz, precise);
                }
            }
        }
        return true;
    }

    /** 細雪：getEntityInsideCollisionShape（碰撞箱，空的時候當整格）與 collidedWithShapeMovingFrom */
    private boolean powderInside(BlockSource world, int id, int bx, int by, int bz, double fx, double fy, double fz,
                                 double ddx, double ddy, double ddz) {
        double[] shape = collider.contextShapeNow(id, by);
        if (shape.length == 0 || Collider.isFull(shape)) {
            return true;
        }
        double hw = width() / 2.0, h = height(pose);
        // AABB.collidedAlongVector：以起點碰撞箱中心沿移動方向的線段，對形狀外擴半個碰撞箱
        double cx = fx, cy = fy + h / 2.0, cz = fz;
        for (int i = 0; i < shape.length; i += 6) {
            double minX = shape[i] + bx - (hw - 1.0E-7), maxX = shape[i + 3] + bx + (hw - 1.0E-7);
            double minY = shape[i + 1] + by - (h / 2.0 - 1.0E-7), maxY = shape[i + 4] + by + (h / 2.0 - 1.0E-7);
            double minZ = shape[i + 2] + bz - (hw - 1.0E-7), maxZ = shape[i + 5] + bz + (hw - 1.0E-7);
            if (segmentHits(minX, minY, minZ, maxX, maxY, maxZ, cx, cy, cz, cx + ddx, cy + ddy, cz + ddz)) {
                return true;
            }
        }
        return false;
    }

    /** 線段（from→to）是否碰到盒子（端點在內，或線段穿過）——Slab 法 */
    private static boolean segmentHits(double minX, double minY, double minZ, double maxX, double maxY, double maxZ,
                                       double ax, double ay, double az, double bx, double by, double bz) {
        if (contains(minX, minY, minZ, maxX, maxY, maxZ, ax, ay, az) || contains(minX, minY, minZ, maxX, maxY, maxZ, bx, by, bz)) {
            return true;
        }
        double t0 = 0.0, t1 = 1.0;
        double[] a = {ax, ay, az}, d = {bx - ax, by - ay, bz - az}, lo = {minX, minY, minZ}, hi = {maxX, maxY, maxZ};
        for (int k = 0; k < 3; k++) {
            if (Math.abs(d[k]) < 1.0E-12) {
                if (a[k] < lo[k] || a[k] > hi[k]) {
                    return false;
                }
            } else {
                double u = (lo[k] - a[k]) / d[k], v = (hi[k] - a[k]) / d[k];
                if (u > v) {
                    double tmp = u;
                    u = v;
                    v = tmp;
                }
                t0 = Math.max(t0, u);
                t1 = Math.min(t1, v);
                if (t0 > t1) {
                    return false;
                }
            }
        }
        return true;
    }

    private static boolean contains(double minX, double minY, double minZ, double maxX, double maxY, double maxZ, double x, double y, double z) {
        return x >= minX && x < maxX && y >= minY && y < maxY && z >= minZ && z < maxZ;
    }

    private void entityInside(BlockSource world, Input in, int id, int f, int bx, int by, int bz, boolean precise) {
        if (trace) {
            System.out.printf("[trace]   inside %d,%d,%d %s precise %s v(%.6f,%.6f,%.6f)%n", bx, by, bz, BlockShapes.name(id), precise, vx, vy, vz);
        }
        if ((f & BlockShapes.FLAG_WEB) != 0) {
            fallDistance = 0.0;
            stuckX = weaving ? 0.5 : 0.25;
            stuckY = weaving ? 0.25 : 0.05F;
            stuckZ = weaving ? 0.5 : 0.25;
        } else if ((f & BlockShapes.FLAG_BERRY) != 0) {
            fallDistance = 0.0;
            stuckX = 0.8F;
            stuckY = 0.75;
            stuckZ = 0.8F;
        } else if ((f & BlockShapes.FLAG_POWDER_SNOW) != 0) {
            inPowderSnow = true;
            int ib = inBlock(world);
            if (ib > 0 && (BlockShapes.flags(ib) & BlockShapes.FLAG_POWDER_SNOW) != 0) {
                fallDistance = 0.0;
                stuckX = 0.9F;
                stuckY = 1.5;
                stuckZ = 0.9F;
            }
        } else if ((f & BlockShapes.FLAG_HONEY) != 0) {
            // HoneyBlock.isSlidingDown / doSlideMovement
            if (!onGround && !(y > by + 0.9375 - 1.0E-7)) {
                double oldDy = vy / 0.98F + 0.08;
                if (!(oldDy >= -0.08)) {
                    double ddx = Math.abs(bx + 0.5 - x), ddz = Math.abs(bz + 0.5 - z);
                    double overlap = 0.4375 + (float) width() / 2.0F;
                    if (ddx + 1.0E-7 > overlap || ddz + 1.0E-7 > overlap) {
                        if (oldDy < -0.13) {
                            double factor = -0.05 / oldDy;
                            vx *= factor;
                            vz *= factor;
                        }
                        vy = (-0.05 - 0.08) * 0.98F;
                        fallDistance = 0.0;
                    }
                }
            }
        } else if ((f & BlockShapes.FLAG_BUBBLE) != 0) {
            if (precise) {
                int above = world.block(bx, by + 1, bz);
                double[] sh = above >= 0 ? BlockShapes.shape(above) : null;
                boolean nothingAbove = above >= 0 && sh != null && sh.length == 0 && (BlockShapes.fluid(above) & BlockShapes.FL_TYPE_MASK) == 0;
                boolean drag = (f & BlockShapes.FLAG_BUBBLE_DRAG) != 0;
                if (nothingAbove) {
                    vy = drag ? Math.max(-0.9, vy - 0.03) : Math.min(1.8, vy + 0.1);
                } else {
                    vy = drag ? Math.max(-0.3, vy - 0.03) : Math.min(0.7, vy + 0.06);
                }
            }
        }
    }

    /** getOnPos(0.500001F) */
    private int blockBelowAffectingMovement(BlockSource world) {
        return onPosBlock(world, 0.500001F);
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
        // 腳在水方塊或泡泡柱裡時不看下方方塊（水底的靈魂沙不會減速）
        if (here > 0 && (BlockShapes.flags(here) & (BlockShapes.FLAG_WATER_BLOCK | BlockShapes.FLAG_BUBBLE)) != 0) {
            return h;
        }
        if (h == 1.0) {
            int below = blockBelowAffectingMovement(world);
            return below > 0 ? BlockShapes.speedFactor(below) : 1.0F;
        }
        return h;
    }

    /** Entity.move(SELF, 目前速度)：邊緣後退、碰撞與台階、更新位置與碰撞旗標、速度倍率 */
    private boolean move(BlockSource world, Input in) {
        double dx = vx, dy = vy, dz = vz;
        if (stuckX * stuckX + stuckY * stuckY + stuckZ * stuckZ > 1.0E-7) {
            dx *= stuckX;
            dy *= stuckY;
            dz *= stuckZ;
            stuckX = 0;
            stuckY = 0;
            stuckZ = 0;
            vx = 0;
            vy = 0;
            vz = 0;
        }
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
        makeBox(box, x, y, z, pose);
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
                    x, y, z, onGround, pose, dx, dy, dz, rx, ry, rz, sb);
        }
        double movLenSq = rx * rx + ry * ry + rz * rz;
        if (movLenSq > 1.0E-7 || (dx * dx + dy * dy + dz * dz) - movLenSq < 1.0E-7) {
            movedThisTick = true;
            moveFromX = x;
            moveFromY = y;
            moveFromZ = z;
            moveRX = rx;
            moveRY = ry;
            moveRZ = rz;
            moveDX = dx;
            moveDY = dy;
            moveDZ = dz;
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
        if (mount && mountType == 3) {
            // HappyGhast.checkFallDamage 是空的：移動完不判定液體、不累積墜落距離
        } else if (mount && mountType == 5 && inLava) {
            // Strider.checkFallDamage：在岩漿裡只重設墜落距離，不呼叫 LivingEntity.checkFallDamage（移動完不再判定液體、不再推一次岩漿流）
            fallDistance = 0.0;
        } else {
            // LivingEntity.checkFallDamage：不在水裡時移動完重新判定液體（26.3 含岩漿流；1.21.x 只有水）
            if (!inWater) {
                if (!updateFluids(world, v121)) {
                    return false;
                }
                if (inWater) {
                    fallDistance = 0.0;
                }
            }
            // fall distance
            if (onGround) {
                fallDistance = 0.0;
            } else if (ry < 0.0) {
                if (!inWater) {
                    fallDistance -= ry;
                }
            }
        }
        if (v121) {
            // 1.21.11 Entity.move：水平撞到就把該軸速度歸零；垂直移動被擋下時呼叫腳下方塊的 updateEntityMovementAfterFallOn
            if (horizontalCollision) {
                if (xCollision) {
                    vx = 0.0;
                }
                if (zCollision) {
                    vz = 0.0;
                }
            }
            if (dy != ry) {
                int effect = onPosBlock(world, 0.2F);
                float bounce = effect > 0 ? BlockShapes.bounce(effect) : 0.0F;
                if (bounce > 0.0F && !in.shift) {
                    // SlimeBlock / BedBlock.bounceUp（玩家是 LivingEntity，係數 1.0）
                    if (vy < 0.0) {
                        vy = -vy * (double) bounce;
                    }
                } else {
                    vy = 0.0;
                }
            }
        } else
        // restituteMovementAfterCollisions
        if ((Math.abs(dy) > 0.0 && verticalCollision) || horizontalCollision) {
            boolean suppress = in.shift;
            double restitution = suppress ? 0.0 : bounciness;
            double cx = vx, cy = vy, cz = vz;
            double nx = cx, ny = cy, nz = cz;
            if (xCollision) {
                nx = -cx * restitution;
            }
            if (zCollision) {
                nz = -cz * restitution;
            }
            if (verticalCollision) {
                double effGravity = cy <= 0.0 && slowFalling ? Math.min(gravity, 0.01) : gravity;
                if (verticalCollisionBelow) {
                    int effect = onPosBlock(world, 0.2F);
                    int ef = effect > 0 ? BlockShapes.flags(effect) : 0;
                    restitution = !(-cy <= effGravity) && !suppress && (ef & BlockShapes.FLAG_SUPPRESS_BOUNCE) == 0
                            ? Math.max(restitution, effect > 0 ? BlockShapes.bounce(effect) : 0.0F) : 0.0;
                }
                double gravityCompensation, effectiveDrag;
                if (restitution > 0.0) {
                    double portion = ry / cy;
                    gravityCompensation = portion * effGravity;
                    float airDrag = SimMath.clamp(1.0F - (1.0F - 0.98F) * airDragModifier, 0.0F, 1.0F);
                    effectiveDrag = 1.0 + portion * (airDrag - 1.0);
                } else {
                    gravityCompensation = 0.0;
                    effectiveDrag = 1.0;
                }
                ny = (gravityCompensation - cy) * effectiveDrag * restitution;
            }
            vx = nx;
            vy = ny;
            vz = nz;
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
        makeBox(box, x, y, z, pose);
        double minX = box[0] + 1.0E-7 + dx, minY = box[1] - minHeight - 1.0E-7, minZ = box[2] + 1.0E-7 + dz;
        double maxX = box[3] - 1.0E-7 + dx, maxY = box[1], maxZ = box[5] - 1.0E-7 + dz;
        collider.gather(world, minX, minY, minZ, maxX, maxY, maxZ);
        return collider.noCollision(minX, minY, minZ, maxX, maxY, maxZ);
    }

    /** Entity.checkSupportingBlock */
    private void checkSupportingBlock(BlockSource world, double mx, double mz) {
        if (onGround) {
            makeBox(box, x, y, z, pose);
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
