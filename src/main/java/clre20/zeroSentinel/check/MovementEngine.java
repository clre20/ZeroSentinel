package clre20.zeroSentinel.check;

import clre20.zeroSentinel.sim.BlockSource;
import clre20.zeroSentinel.sim.PlayerSim;

/**
 * 移動模擬的核心（與封包格式無關，插件與錄製檔回放共用）：
 * 每個 tick 結束時用 {@link PlayerSim} 預測位置，與客戶端回報比對並記錄偏差。
 */
public final class MovementEngine {

    /** 偏差小於這個值算吻合 */
    static final double MATCH = 1.0E-5;
    static final int RESYNC_MAX = 60;

    private MovementEngine() {
    }

    /** 每個實體每 tick 每軸最多推動的速度（Entity.push：每軸 0.05，玩家自己與對方各推一次，共 0.1；留 20% 餘裕） */
    static final double PUSH_PER_AXIS = 0.12;

    /** 偏差小於這個值的位置可以當回拉目的地 */
    static final double GOOD_OFFSET = 1.0E-3;

    /**
     * 水平差距 (dx, dz) 能不能是 n 個實體推出來的：每軸不超過 0.12 × n（原版 0.1，留 20% 餘裕）；
     * （可選）所有實體都在同一側時（signs 的正負號一致且都確定），推擠方向一定朝另一側。
     */
    static boolean pushPossible(double dx, double dz, int n, byte[] signs) {
        double limit = PUSH_PER_AXIS * n + 1.0E-4;
        if (n <= 0 || Math.abs(dx) > limit || Math.abs(dz) > limit) {
            return false;
        }
        // 方向檢查（同一側的實體只能往另一側推）實測不可靠：客戶端插值後的實體位置跟追蹤到的位置可能差到另一側，
        // 方向錯判會變成誤判，所以只在 PUSH_DIRECTION_CHECK 開啟時使用（預設關閉）
        return !PUSH_DIRECTION_CHECK || axisOk(dx, n, signs, 0) && axisOk(dz, n, signs, 1);
    }

    static boolean PUSH_DIRECTION_CHECK = false;

    /**
     * 玩家推擠上限的餘裕：羊圍欄實測（3,643 tick）吻合的推擠最多到理論上限的 95%，
     * 偶爾有一個 tick 到 105%（客戶端實體 tick 順序改變時，兩次推擠落在同一個 tick），留 25%。
     */
    static final double PUSH_MARGIN = 1.25;

    /**
     * 玩家的水平差距 (dx, dz) 能不能是實體推出來的：每軸不超過 limit（EntityTracker.lastPushLimit，各實體 0.05 × √dd 的加總）
     * × 1.25，再加上前一個 tick 不能確定的推擠留下的速度（carry）。
     * 客戶端只有其他實體的 tick 會推本地玩家（EntitySelector.pushableBy），所以每個實體每 tick 只推一次。
     */
    static boolean pushPossible(double dx, double dz, int n, double limit, double carry, byte[] signs) {
        double l = limit * PUSH_MARGIN + carry + 1.0E-4;
        if (n <= 0 || Math.abs(dx) > l || Math.abs(dz) > l) {
            return false;
        }
        return !PUSH_DIRECTION_CHECK || axisOk(dx, n, signs, 0) && axisOk(dz, n, signs, 1);
    }

    private static boolean axisOk(double d, int n, byte[] signs, int axis) {
        int m = Math.min(n, signs.length / 2);
        if (m < n) {
            return true;
        }
        int sign = signs[axis];
        if (sign == 0) {
            return true;
        }
        for (int i = 1; i < m; i++) {
            if (signs[2 * i + axis] != sign) {
                return true;
            }
        }
        return d * sign >= -1.0E-4;
    }

    /**
     * 模擬這個 tick 並比對。回傳偏差（不判定時回傳 NaN）。呼叫前要先處理過傳送、坐騎等外部條件。
     * entityNear = 碰撞箱可能重疊、會推擠玩家的實體數量（方向在 m.pushSigns）：偏差只在水平方向、且在推擠上限與方向內時，
     * 把差距當成上一個 tick 結束時的推擠再模擬一次，吻合就照常判定（偏差 0），不能確定才不判定。
     */
    public static double simulate(MovementState m, BlockSource src, int entityNear) {
        return simulate(m, src, entityNear, PUSH_PER_AXIS * entityNear / PUSH_MARGIN);
    }

    public static double simulate(MovementState m, BlockSource src, int entityNear, double pushLimit) {
        PlayerSim s = m.sim;
        double carry = m.pushCarry;
        m.pushCarry = 0.0;
        if (m.serverVelTicks > 0) {
            m.serverVelTicks--;
        }
        m.judged = Double.NaN;
        m.input.sprinting = m.sprinting;
        double bestOffset = Double.MAX_VALUE;
        String reason = null;
        int variants = m.itemUseTicks > 0 ? 2 : 1;
        // 伺服器送出、還沒確認的變更（擊退、屬性…）：客戶端可能已經在這個 tick 前套用，兩種都試
        boolean pending = m.hasPending();
        boolean bestUsedPending = false;
        int bestVariant = 0;
        for (int p = 0; p < (pending ? 2 : 1) && reason == null; p++) {
            for (int v = 0; v < variants; v++) {
                m.candidate.copyFrom(s);
                if (p == 1) {
                    m.peekApply(m.candidate);
                }
                m.input.itemUseMultiplier = v == 0 ? 1.0F : 0.2F;
                if (!m.candidate.tick(src, m.input)) {
                    if (p == 0) {
                        reason = m.candidate.exemptReason;
                    }
                    break;
                }
                double off = offset(m, m.candidate);
                if (off < bestOffset) {
                    bestOffset = off;
                    bestUsedPending = p == 1;
                    bestVariant = v;
                    m.best.copyFrom(m.candidate);
                }
            }
            if (p == 0 && bestOffset <= MATCH) {
                break;
            }
        }
        if (entityNear > 0 && pending | m.serverVelTicks > 0) {
            // 伺服器端的推擠會把伺服器算的速度送給玩家（速度封包），客戶端套用速度與推擠的先後無法確定：
            // 速度封包還沒確認或剛套用的 3 個 tick 內，改用 1.16.0 的寬鬆上限（每個實體每軸 0.12）
            pushLimit = Math.max(pushLimit, PUSH_PER_AXIS * entityNear / PUSH_MARGIN);
        }
        if (entityNear > 0 && reason == null && bestOffset > MATCH) {
            // 實體推擠：推擠在上一個 tick 結束時加到速度上，等於這個 tick 開始時的速度多了一個水平向量
            double dx = m.rx - m.best.x, dy = m.ry - m.best.y, dz = m.rz - m.best.z;
            boolean pushable = m.hasPos && pushPossible(dx, dz, entityNear, pushLimit, carry, m.pushSigns);
            boolean explained = false;
            boolean ticked = false;
            // 伺服器設定的速度（還沒確認）跟推擠的先後不確定：有待確認的變更時，套用與不套用兩種都試
            for (int p = 0; !explained && p < (pending && m.hasPos ? 2 : 1); p++) {
                boolean usePending = p == 0 ? bestUsedPending : !bestUsedPending;
                double px = dx, pz = dz;
                if (p == 1) {
                    // 另一種變體的差距要另外算（不推擠時模擬到哪裡）
                    m.candidate.copyFrom(s);
                    if (usePending) {
                        m.peekApply(m.candidate);
                    }
                    m.input.itemUseMultiplier = bestVariant == 0 ? 1.0F : 0.2F;
                    if (!m.candidate.tick(src, m.input)) {
                        break;
                    }
                    px = m.rx - m.candidate.x;
                    pz = m.rz - m.candidate.z;
                    if (Math.abs(m.ry - m.candidate.y) > 0.01 || !pushPossible(px, pz, entityNear, pushLimit, carry, m.pushSigns)) {
                        break;
                    }
                } else if (!pushable) {
                    continue;
                }
                m.candidate.copyFrom(s);
                if (usePending) {
                    m.peekApply(m.candidate);
                }
                m.candidate.vx += px;
                m.candidate.vz += pz;
                m.input.itemUseMultiplier = bestVariant == 0 ? 1.0F : 0.2F;
                if (m.candidate.tick(src, m.input)) {
                    double off = offset(m, m.candidate);
                    if (!ticked || off <= MATCH) {
                        m.pushFallback.copyFrom(m.candidate);
                    }
                    ticked = true;
                    if (off <= MATCH) {
                        bestOffset = off;
                        bestUsedPending = usePending;
                        m.best.copyFrom(m.candidate);
                        explained = true;
                    }
                }
            }
            if (m.pushDebugOn) {
                m.pushDebug = String.format("推擠 n=%d dx=%.4f dz=%.4f dy=%.4f 上限 %.4f+%.4f %s", entityNear, dx, dz, dy,
                        pushLimit * PUSH_MARGIN, carry, explained ? "吻合" : pushable ? "不判定" : m.hasPos ? "超出" : "沒有位置");
            }
            if (!explained && (pushable && Math.abs(dy) <= 0.01 || !m.hasPos)) {
                // 水平差距在推擠範圍內但模擬不出來（例如推擠中又撞牆）：不判定；垂直方向對不上（推擠不會）照常判定
                m.input.itemUseMultiplier = 1.0F;
                skip(m, "entity-near");
                // 推擠多半還是發生了：速度用加上差距後模擬的結果，剩下的誤差（最多差距的 91%，地面摩擦）留給下一個 tick
                s.copyFrom(pushable && ticked ? m.pushFallback : m.best);
                // 沒有回報位置（客戶端這個 tick 幾乎沒動）：推擠多大不知道，下一個 tick 多容許一次推擠上限（最多累積 4 次）
                m.pushCarry = pushable ? Math.max(Math.abs(dx), Math.abs(dz)) * 0.91 : Math.min(pushLimit * PUSH_MARGIN + carry, pushLimit * PUSH_MARGIN * 4);
                if (m.hasPos) {
                    s.x = m.rx;
                    s.y = m.ry;
                    s.z = m.rz;
                }
                return Double.NaN;
            }
        }
        if (bestUsedPending && reason == null) {
            // 客戶端已經套用了（PING 的回應還在路上）：之後不再重複套用
            m.applyAll();
            m.serverVelTicks = 3;
        }
        m.input.itemUseMultiplier = 1.0F;
        if (reason != null) {
            skip(m, reason);
            return Double.NaN;
        }
        s.copyFrom(m.best);
        if (m.hasPos) {
            s.x = m.rx;
            s.y = m.ry;
            s.z = m.rz;
        }
        if (m.riptideTicks > 0 && bestOffset > MATCH) {
            // 激流衝刺 / 旋轉中：不判定並重新同步
            resync(m, "riptide");
            return Double.NaN;
        }
        if (m.resyncTicks > 0) {
            m.resyncCompared++;
            // 重新同步後的前幾個 tick 速度是估計的；之後仍明顯不符（> 0.1）才算進判定
            m.judged = RESYNC_MAX - m.resyncTicks >= 3 ? bestOffset : Double.NaN;
            m.resyncTicks--;
            m.convergedTicks = bestOffset < 1.0E-7 ? m.convergedTicks + 1 : 0;
            if (m.convergedTicks >= 3) {
                m.resyncTicks = 0;
            }
            if (bestOffset > 0.5) {
                resync(m, "resync");
            }
            return Double.NaN;
        }
        m.record(bestOffset);
        m.judged = bestOffset;
        if (bestOffset < GOOD_OFFSET && m.hasPos) {
            // 回拉的目的地：最後一個吻合的位置（偏差小於 0.001，跟判定的 min-offset 預設值相同）
            m.goodX = s.x;
            m.goodY = s.y;
            m.goodZ = s.z;
            m.goodNanos = System.nanoTime();
            m.goodValid = true;
        }
        if (bestOffset > MATCH) {
            if (bestOffset >= 1.0E-3) {
                m.lastBig = String.format("%.6f 預測(%.4f,%.4f,%.4f) 回報(%.4f,%.4f,%.4f) 速度(%.4f,%.4f,%.4f) 地面 %s/%s 按鍵 %s%s%s%s%s%s 疾跑 %s",
                        bestOffset, m.best.x, m.best.y, m.best.z, m.rx, m.ry, m.rz, m.best.vx, m.best.vy, m.best.vz,
                        m.best.onGround, m.clientOnGround, m.input.forward ? "W" : "", m.input.left ? "A" : "", m.input.backward ? "S" : "",
                        m.input.right ? "D" : "", m.input.jump ? "J" : "", m.input.shift ? "Sh" : "", m.sprinting)
                        + (entityNear > 0 ? " 旁邊實體 " + entityNear : "");
            }
            if (bestOffset > 0.01) {
                resync(m, null);
            }
        }
        return bestOffset;
    }

    /**
     * 客戶端確認了最後一次傳送：照原版 PositionMoveRotation.calculateAbsolute 把位置、速度、視角設定到模擬
     * （客戶端處理傳送封包時就套用，下一個 tick 從這裡開始移動）。有旋轉速度（ROTATE_DELTA）或還沒同步過時回傳 false（改成不判定）。
     */
    public static boolean applyTeleport(MovementState m) {
        int rel = m.tpRelative;
        if ((rel & 256) != 0) {
            return false;
        }
        m.synced = true;
        PlayerSim s = m.sim;
        s.x = ((rel & 1) != 0 ? s.x : 0.0) + m.tpX;
        s.y = ((rel & 2) != 0 ? s.y : 0.0) + m.tpY;
        s.z = ((rel & 4) != 0 ? s.z : 0.0) + m.tpZ;
        m.input.yaw = ((rel & 8) != 0 ? m.input.yaw : 0.0F) + m.tpYaw;
        m.input.pitch = Math.max(-90.0F, Math.min(90.0F, ((rel & 16) != 0 ? m.input.pitch : 0.0F) + m.tpPitch));
        s.vx = (rel & 32) != 0 ? s.vx + m.tpDX : m.tpDX;
        s.vy = (rel & 64) != 0 ? s.vy + m.tpDY : m.tpDY;
        s.vz = (rel & 128) != 0 ? s.vz + m.tpDZ : m.tpDZ;
        m.resyncTicks = 0;
        m.convergedTicks = 0;
        // 傳送後舊的吻合位置不能再當回拉目的地
        m.goodValid = false;
        return true;
    }

    /** 這個 tick 結束後的收尾（記下客戶端最後回報的位置等）；不論有沒有模擬都要呼叫 */
    public static void endTick(MovementState m) {
        m.tickCount++;
        if (m.riptideTicks > 0) {
            m.riptideTicks--;
        }
        if (m.hasPos) {
            m.sentX = m.rx;
            m.sentY = m.ry;
            m.sentZ = m.rz;
            m.hasSent = true;
            m.ticksSinceSent = 0;
        } else {
            m.ticksSinceSent++;
        }
        m.hasPos = false;
        m.vehHas = false;
        if (m.itemUseTicks > 0) {
            m.itemUseTicks--;
        }
    }

    /** 偏差：有回報位置時是距離；沒回報時，預測位置離上次回報超過 2.0E-4（客戶端應該要送）的部分 */
    static double offset(MovementState m, PlayerSim c) {
        if (m.hasPos) {
            double dx = c.x - m.rx, dy = c.y - m.ry, dz = c.z - m.rz;
            return Math.sqrt(dx * dx + dy * dy + dz * dz);
        }
        if (!m.hasSent || m.ticksSinceSent >= 19) {
            return 0.0;
        }
        double dx = c.x - m.sentX, dy = c.y - m.sentY, dz = c.z - m.sentZ;
        double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
        return Math.max(0.0, dist - 2.0E-4);
    }

    /** 這個 tick 不判定：狀態改用客戶端回報的位置，速度用位移估計，之後幾個 tick 另外統計 */
    public static void skip(MovementState m, String reason) {
        m.reasons[MovementState.reason(reason)]++;
        resync(m, null);
    }

    static void resync(MovementState m, String reason) {
        if (reason != null) {
            m.reasons[MovementState.reason(reason)]++;
        }
        PlayerSim s = m.sim;
        if (m.hasPos) {
            // 位移以上一個 tick 回報的位置計算（模擬狀態的位置可能已經換成這個 tick 的回報）
            double px = m.hasSent ? m.sentX : s.x, py = m.hasSent ? m.sentY : s.y, pz = m.hasSent ? m.sentZ : s.z;
            double ddx = m.rx - px, ddy = m.ry - py, ddz = m.rz - pz;
            if (m.synced && ddx * ddx + ddy * ddy + ddz * ddz < 4.0) {
                // 速度估計：這個 tick 的位移套上移動後的摩擦 / 重力（依上一個 tick 的環境）
                if (s.inWater) {
                    double f = m.input.sprinting ? 0.9F : 0.8F;
                    s.vx = ddx * f;
                    s.vz = ddz * f;
                    s.vy = ddy * 0.8F - 0.005;
                } else if (s.inLava) {
                    s.vx = ddx * 0.5;
                    s.vz = ddz * 0.5;
                    s.vy = ddy * 0.5 - 0.02;
                } else if (s.fallFlying) {
                    s.vx = ddx * 0.99F;
                    s.vz = ddz * 0.99F;
                    s.vy = ddy * 0.98F;
                } else {
                    double f = m.clientOnGround ? 0.546 : 0.91;
                    s.vx = ddx * f;
                    s.vz = ddz * f;
                    s.vy = m.clientOnGround ? -0.0784 : (ddy - 0.08) * 0.98;
                }
            } else {
                s.vx = 0;
                s.vy = 0;
                s.vz = 0;
            }
            s.x = m.rx;
            s.y = m.ry;
            s.z = m.rz;
            s.onGround = m.clientOnGround;
            s.fallDistance = 0;
            s.hasSupport = false;
            s.prevShift = m.input.shift;
            if (m.input.shift) {
                s.pose = PlayerSim.POSE_CROUCHING;
            } else if (s.pose == PlayerSim.POSE_CROUCHING) {
                s.pose = PlayerSim.POSE_STANDING;
            }
            s.prevSprinting = m.input.sprinting;
            s.prevJump = m.input.jump;
            m.synced = true;
            m.resyncTicks = RESYNC_MAX;
            m.convergedTicks = 0;
        }
    }
}
