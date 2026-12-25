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

    /**
     * 模擬這個 tick 並比對。回傳偏差（不判定時回傳 NaN）。呼叫前要先處理過傳送、坐騎等外部條件。
     */
    public static double simulate(MovementState m, BlockSource src, boolean entityNear) {
        PlayerSim s = m.sim;
        if (entityNear) {
            skip(m, "entity-near");
            return Double.NaN;
        }
        m.input.sprinting = m.sprinting;
        double bestOffset = Double.MAX_VALUE;
        String reason = null;
        int variants = m.itemUseTicks > 0 ? 2 : 1;
        for (int v = 0; v < variants; v++) {
            m.candidate.copyFrom(s);
            m.input.itemUseMultiplier = v == 0 ? 1.0F : 0.2F;
            if (!m.candidate.tick(src, m.input)) {
                reason = m.candidate.exemptReason;
                break;
            }
            double off = offset(m, m.candidate);
            if (off < bestOffset) {
                bestOffset = off;
                m.best.copyFrom(m.candidate);
            }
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
        if (m.resyncTicks > 0) {
            m.resyncCompared++;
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
        if (bestOffset > MATCH) {
            if (bestOffset >= 1.0E-3) {
                m.lastBig = String.format("%.6f 預測(%.4f,%.4f,%.4f) 回報(%.4f,%.4f,%.4f) 速度(%.4f,%.4f,%.4f) 地面 %s/%s 按鍵 %s%s%s%s%s%s 疾跑 %s",
                        bestOffset, m.best.x, m.best.y, m.best.z, m.rx, m.ry, m.rz, m.best.vx, m.best.vy, m.best.vz,
                        m.best.onGround, m.clientOnGround, m.input.forward ? "W" : "", m.input.left ? "A" : "", m.input.backward ? "S" : "",
                        m.input.right ? "D" : "", m.input.jump ? "J" : "", m.input.shift ? "Sh" : "", m.sprinting);
            }
            if (bestOffset > 0.01) {
                resync(m, null);
            }
        }
        return bestOffset;
    }

    /** 這個 tick 結束後的收尾（記下客戶端最後回報的位置等）；不論有沒有模擬都要呼叫 */
    public static void endTick(MovementState m) {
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
            double ddx = m.rx - s.x, ddy = m.ry - s.y, ddz = m.rz - s.z;
            if (m.synced && ddx * ddx + ddy * ddy + ddz * ddz < 4.0) {
                // 速度估計：這個 tick 的位移乘上摩擦（地面 0.546、空中 0.91），垂直方向照重力
                double f = m.clientOnGround ? 0.546 : 0.91;
                s.vx = ddx * f;
                s.vz = ddz * f;
                s.vy = m.clientOnGround ? -0.0784 : (ddy - 0.08) * 0.98;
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
            s.crouchPose = m.input.shift;
            m.synced = true;
            m.resyncTicks = RESYNC_MAX;
            m.convergedTicks = 0;
        }
    }
}
