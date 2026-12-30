package clre20.zeroSentinel.check.reach;

import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;

/**
 * 單一玩家客戶端看得到的實體（只追蹤有收錄尺寸的實體）。不依賴 Bukkit 與 PacketEvents，可用錄製檔回放測試。
 * 只在該玩家的 netty 執行緒使用；玩家離線時整個物件一起丟掉。
 */
public final class EntityTracker {

    /** 上限：避免伺服器送出大量實體時記憶體無限增加（超過就不再追蹤新實體） */
    static final int MAX_ENTITIES = 2048;

    private final Int2ObjectOpenHashMap<TrackedEntity> entities = new Int2ObjectOpenHashMap<>();
    /** 玩家自己的實體 ID（不追蹤自己） */
    private volatile int selfId = Integer.MIN_VALUE;
    /** 玩家正坐在哪個實體上（0 = 沒有） */
    private int riding;
    /** 玩家的互動距離屬性被改過（不是預設 3.0 或有修飾）：不檢查 */
    private boolean customReach;

    public void setSelf(int id) {
        this.selfId = id;
    }

    public boolean riding() {
        return riding != 0;
    }

    /** 正在坐的實體 ID（0 = 沒有） */
    public int ridingId() {
        return riding;
    }

    /** 是不是有追蹤的船 / 竹筏 */
    public boolean isBoat(int id) {
        TrackedEntity e = entities.get(id);
        return e != null && e.boat;
    }

    /** 是不是有追蹤、大小正常（scale 1）的馬類 */
    public boolean isHorse(int id) {
        return mountType(id) != 0;
    }

    /** 可模擬的坐騎種類：0 = 不是、1 = 馬類、2 = 豬（大小正常、scale 1） */
    public int mountType(int id) {
        TrackedEntity e = entities.get(id);
        if (e == null || e.scale != 1.0) {
            return 0;
        }
        return e.horse ? 1 : e.pig ? 2 : e.ghast ? 3 : e.camel ? 4 : e.strider ? 5 : 0;
    }

    /** 馬類的寬、高、移動速度、跳躍力、重力（沒有追蹤時回傳 false） */
    public boolean horseInfo(int id, double[] out) {
        TrackedEntity e = entities.get(id);
        if (e == null || !(e.horse || e.pig || e.ghast || e.camel || e.strider)) {
            return false;
        }
        out[0] = e.width;
        out[1] = e.height;
        out[2] = e.moveSpeed;
        out[3] = e.jumpStrength;
        out[4] = e.gravity;
        out[5] = e.flyingSpeed;
        out[6] = e.stepHeight;
        return true;
    }

    /** 駱駝的姿勢變更（LAST_POSE_CHANGE_TICK；負數 = 坐下） */
    public void camelPose(int id, long value, long now) {
        TrackedEntity e = entities.get(id);
        if (e != null && e.camel) {
            e.camelPose = value;
            e.camelPoseNanos = now;
        }
    }

    /** 駱駝的姿勢：0 = 站著、1 = 坐著（伺服器最後送的）、2 = 剛變更過（3.5 秒內，可能還在動畫中） */
    public int camelPoseState(int id, long now) {
        TrackedEntity e = entities.get(id);
        if (e == null || !e.camel) {
            return 0;
        }
        if (now - e.camelPoseNanos < 3_500_000_000L) {
            return 2;
        }
        return e.camelPose < 0 ? 1 : 0;
    }

    /** 坐騎的屬性變更（0 = 移動速度、1 = 跳躍力、2 = 重力、3 = 飛行速度、4 = 台階高度） */
    public void horseAttribute(int id, int which, double value) {
        TrackedEntity e = entities.get(id);
        if (e == null || !(e.horse || e.pig || e.ghast || e.camel || e.strider) || value != value) {
            return;
        }
        switch (which) {
            case 0 -> e.moveSpeed = value;
            case 1 -> e.jumpStrength = value;
            case 3 -> e.flyingSpeed = value;
            case 4 -> e.stepHeight = value;
            default -> e.gravity = value;
        }
    }

    public boolean customReach() {
        return customReach;
    }

    public void setCustomReach(boolean custom) {
        this.customReach = custom;
    }

    public void spawn(int id, String typeKey, double x, double y, double z, long now) {
        if (id == selfId) {
            return;
        }
        float[] size = EntitySizes.of(typeKey);
        boolean noReach = false;
        if (size == null) {
            size = EntitySizes.pushOnly(typeKey);
            noReach = true;
        }
        if (size == null) {
            entities.remove(id);
            return;
        }
        if (entities.size() >= MAX_ENTITIES && !entities.containsKey(id)) {
            return;
        }
        TrackedEntity e = new TrackedEntity(size[0], size[1]);
        e.boat = typeKey.endsWith("_boat") || typeKey.endsWith("_raft");
        e.pushes = !NON_PUSHERS.contains(typeKey);
        e.noReach = noReach;
        e.type = typeKey.intern();
        e.pushInflate = e.boat || typeKey.endsWith("minecart") ? 0.2F : 0.0F;
        e.horse = switch (typeKey) {
            case "minecraft:horse", "minecraft:donkey", "minecraft:mule", "minecraft:skeleton_horse", "minecraft:zombie_horse" -> true;
            default -> false;
        };
        e.pig = typeKey.equals("minecraft:pig");
        e.ghast = typeKey.equals("minecraft:happy_ghast");
        e.strider = typeKey.equals("minecraft:strider");
        if (e.strider) {
            e.moveSpeed = 0.175;
        }
        e.camel = typeKey.equals("minecraft:camel");
        if (e.camel) {
            e.moveSpeed = 0.09;
            e.jumpStrength = 0.42;
            e.stepHeight = 1.5;
            e.camelPoseNanos = now;
        }
        if (e.pig) {
            e.moveSpeed = 0.25;
        }
        e.add(x, y, z, now);
        entities.put(id, e);
    }

    public void moveRelative(int id, double dx, double dy, double dz, long now) {
        TrackedEntity e = entities.get(id);
        if (e != null && e.hasPosition()) {
            e.add(e.lastX() + dx, e.lastY() + dy, e.lastZ() + dz, now);
        }
    }

    public void moveAbsolute(int id, double x, double y, double z, long now) {
        TrackedEntity e = entities.get(id);
        if (e != null) {
            e.add(x, y, z, now);
        }
    }

    /** 帶相對旗標的傳送（1.21.2 起）：各軸是否為相對值 */
    public void teleport(int id, double x, double y, double z, boolean relX, boolean relY, boolean relZ, long now) {
        TrackedEntity e = entities.get(id);
        if (e == null) {
            return;
        }
        if ((relX || relY || relZ) && !e.hasPosition()) {
            return;
        }
        double nx = relX ? e.lastX() + x : x;
        double ny = relY ? e.lastY() + y : y;
        double nz = relZ ? e.lastZ() + z : z;
        e.add(nx, ny, nz, now);
    }

    public void remove(int id) {
        entities.remove(id);
        if (riding == id) {
            riding = 0;
        }
    }

    public void clear() {
        entities.clear();
        riding = 0;
    }

    /** 坐騎關係：這些實體坐在 vehicle 上 */
    public void passengers(int vehicle, int[] passengerIds) {
        boolean self = false;
        // 之前坐在這個坐騎上、這次不在名單內的：已經下來了
        for (TrackedEntity e : entities.values()) {
            if (e.passenger && e.vehicle == vehicle) {
                e.passenger = false;
            }
        }
        for (int p : passengerIds) {
            if (p == selfId) {
                self = true;
            }
            TrackedEntity e = entities.get(p);
            if (e != null) {
                e.passenger = true;
                e.vehicle = vehicle;
            }
        }
        if (self) {
            riding = vehicle;
        } else if (riding == vehicle) {
            riding = 0;
        }
    }

    public void scale(int id, double scale) {
        TrackedEntity e = entities.get(id);
        if (e != null) {
            e.scale = scale;
        }
    }

    /** 最新位置的中心（測試與除錯用）；沒有追蹤時回傳 null */
    public double[] center(int id) {
        TrackedEntity e = entities.get(id);
        if (e == null || !e.hasPosition()) {
            return null;
        }
        return new double[]{e.lastX(), e.lastY() + e.height / 2.0, e.lastZ()};
    }

    public int size() {
        return entities.size();
    }

    /**
     * 攻擊者眼睛到目標碰撞箱的最短距離（考慮客戶端可能看到的所有位置與插值）。
     *
     * @param floorNanos 最後一個被回應的 PING 的送出時間：在它之前送出的位置客戶端一定已收到
     * @param eyeY0      眼睛最低高度（腳底 + 0.4）
     * @param eyeY1      眼睛最高高度（腳底 + 1.62）
     * @param expand     碰撞箱向外放寬
     * @return 最短距離；無法確定時回傳 NaN（不判定）
     */
    public double distance(int id, long floorNanos, double eyeX, double eyeY0, double eyeY1, double eyeZ, double expand) {
        TrackedEntity e = entities.get(id);
        if (e == null || e.passenger || e.noReach || Double.isNaN(e.scale) || !e.hasPosition()) {
            return Double.NaN;
        }
        double hw = e.width * e.scale / 2.0 + expand;
        double h = e.height * e.scale;
        double best = Double.MAX_VALUE;
        boolean reachedFloor = false;
        int n = e.count();
        for (int i = 0; i < n; i++) {
            int idx = e.index(i);
            // 這一筆與前一筆之間是插值範圍（客戶端可能停在兩者之間的任何位置）
            double x0 = e.x(idx), y0 = e.y(idx), z0 = e.z(idx);
            double x1 = x0, y1 = y0, z1 = z0;
            if (i + 1 < n) {
                int prev = e.index(i + 1);
                x1 = e.x(prev);
                y1 = e.y(prev);
                z1 = e.z(prev);
            }
            double d = boxDistance(Math.min(x0, x1) - hw, Math.min(y0, y1) - expand, Math.min(z0, z1) - hw,
                    Math.max(x0, x1) + hw, Math.max(y0, y1) + h + expand, Math.max(z0, z1) + hw,
                    eyeX, eyeY0, eyeY1, eyeZ);
            if (d < best) {
                best = d;
            }
            if (e.time(idx) <= floorNanos) {
                // 客戶端一定已經收到這一筆，更舊的不可能再看到（插值範圍已包含上一筆）
                reachedFloor = true;
                break;
            }
        }
        if (!reachedFloor && n == TrackedEntity.HISTORY) {
            // 紀錄不夠舊，無法涵蓋客戶端可能看到的位置
            return Double.NaN;
        }
        return best;
    }

    /** boxes() 一次最多輸出的碰撞箱數量 */
    public static final int MAX_BOXES = TrackedEntity.HISTORY;

    /**
     * 客戶端在 floorNanos 之後可能看到的所有碰撞箱（每筆紀錄與前一筆之間的插值範圍各一個），
     * 每個碰撞箱 6 個值（minX, minY, minZ, maxX, maxY, maxZ）寫入 out。
     * 回傳碰撞箱數量；無法確定時回傳 -1。
     */
    public int boxes(int id, long floorNanos, double expand, double[] out) {
        TrackedEntity e = entities.get(id);
        if (e == null || e.passenger || e.noReach || Double.isNaN(e.scale) || !e.hasPosition()) {
            return -1;
        }
        double hw = e.width * e.scale / 2.0 + expand;
        double h = e.height * e.scale;
        int n = e.count();
        int k = 0;
        for (int i = 0; i < n; i++) {
            int idx = e.index(i);
            double x0 = e.x(idx), y0 = e.y(idx), z0 = e.z(idx);
            double x1 = x0, y1 = y0, z1 = z0;
            if (i + 1 < n) {
                int prev = e.index(i + 1);
                x1 = e.x(prev);
                y1 = e.y(prev);
                z1 = e.z(prev);
            }
            int o = k * 6;
            out[o] = Math.min(x0, x1) - hw;
            out[o + 1] = Math.min(y0, y1) - expand;
            out[o + 2] = Math.min(z0, z1) - hw;
            out[o + 3] = Math.max(x0, x1) + hw;
            out[o + 4] = Math.max(y0, y1) + h + expand;
            out[o + 5] = Math.max(z0, z1) + hw;
            k++;
            if (e.time(idx) <= floorNanos) {
                return k;
            }
        }
        return n == TrackedEntity.HISTORY ? -1 : k;
    }

    /** 眼睛（垂直線段 eyeY0～eyeY1）到碰撞箱的最短距離 */
    public static double boxDistance(double minX, double minY, double minZ, double maxX, double maxY, double maxZ,
                              double ex, double ey0, double ey1, double ez) {
        double dx = Math.max(0, Math.max(minX - ex, ex - maxX));
        double dz = Math.max(0, Math.max(minZ - ez, ez - maxZ));
        double dy = Math.max(0, Math.max(minY - ey1, ey0 - maxY));
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    /** 有沒有任何追蹤中的實體（最新位置）在 (x, y, z) 水平 r 格、垂直 3 格內（移動模擬：推擠 / 碰撞） */
    public boolean anyNear(double x, double y, double z, double r) {
        return anyNear(x, y, z, r, Integer.MIN_VALUE);
    }

    /** 範圍內有沒有其他實體（排除 exclude，例如自己坐的船）；r 再加上對方的半寬（大型實體的碰撞箱比較寬） */
    public boolean anyNear(double x, double y, double z, double r, int exclude) {
        return countNear(x, y, z, r, exclude, 1) > 0;
    }

    /** 不會推擠玩家的實體類型（isPushable 為 false，或不是生物 / 船 / 礦車） */
    private static final java.util.Set<String> NON_PUSHERS = java.util.Set.of(
            "minecraft:item", "minecraft:experience_orb", "minecraft:arrow", "minecraft:spectral_arrow", "minecraft:trident",
            "minecraft:snowball", "minecraft:egg", "minecraft:ender_pearl", "minecraft:eye_of_ender", "minecraft:fireball",
            "minecraft:small_fireball", "minecraft:dragon_fireball", "minecraft:wither_skull", "minecraft:potion",
            "minecraft:splash_potion", "minecraft:lingering_potion", "minecraft:experience_bottle", "minecraft:item_frame",
            "minecraft:glow_item_frame", "minecraft:painting", "minecraft:leash_knot", "minecraft:falling_block", "minecraft:tnt",
            "minecraft:firework_rocket", "minecraft:area_effect_cloud", "minecraft:marker", "minecraft:block_display",
            "minecraft:item_display", "minecraft:text_display", "minecraft:interaction", "minecraft:armor_stand",
            "minecraft:end_crystal", "minecraft:evoker_fangs", "minecraft:llama_spit", "minecraft:shulker_bullet",
            "minecraft:wind_charge", "minecraft:breeze_wind_charge", "minecraft:lightning_bolt", "minecraft:ominous_item_spawner",
            "minecraft:fishing_bobber");

    /** Entity.push 的 0.05F */
    private static final double PUSH_SPEED = 0.05F;

    /** 上一次 pushers() 數到的實體每 tick 每軸最多能把玩家推多快（各實體加總） */
    public double lastPushLimit;

    /**
     * 可能推到這個碰撞箱的實體數量（Entity.push 只在碰撞箱重疊時發生）。
     * 客戶端看到的是插值後、比較舊的位置，所以 since 之後的每個位置（加上 since 當時的位置）都算，再放寬 slack。
     * signs 每個實體寫入兩個值：(自己 − 實體) 在 X、Z 的正負號（位置不確定時為 0），推擠方向就是這個方向。
     * 各實體的推擠上限加總寫到 lastPushLimit。
     */
    public int pushers(double x, double y, double z, double halfWidth, double height, long since, double slack,
                       int exclude, byte[] signs, int max) {
        int n = 0;
        lastPushLimit = 0.0;
        for (var en : entities.int2ObjectEntrySet()) {
            TrackedEntity e = en.getValue();
            if (en.getIntKey() == exclude || !e.hasPosition() || e.passenger || !e.pushes) {
                continue;
            }
            double s = e.scale == e.scale ? Math.min(e.scale, 16.0) : 16.0;
            double hs = halfWidth + e.width * s / 2.0 + e.pushInflate;
            double rx = hs + slack;
            boolean overlap = false;
            int sx = 0, sz = 0;
            boolean first = true;
            int count = e.count();
            for (int i = 0; i < count; i++) {
                int idx = e.index(i);
                double ex = e.x(idx), ey = e.y(idx), ez = e.z(idx);
                if (Math.abs(ex - x) < rx && Math.abs(ez - z) < rx
                        && ey < y + height + slack && ey + e.height * s > y - slack) {
                    overlap = true;
                }
                // 差距小於 slack 的軸：客戶端插值後的位置可能在另一側，方向不確定
                int cx = x - ex > slack ? 1 : x - ex < -slack ? -1 : 0;
                int cz = z - ez > slack ? 1 : z - ez < -slack ? -1 : 0;
                if (first) {
                    sx = cx;
                    sz = cz;
                    first = false;
                } else {
                    if (cx != sx) {
                        sx = 0;
                    }
                    if (cz != sz) {
                        sz = 0;
                    }
                }
                // 比 since 還舊的位置只算一個（since 當時客戶端可能還看到它）
                if (e.time(idx) < since) {
                    break;
                }
            }
            if (overlap) {
                // Entity.push：中心距離較大那一軸 dd（重疊時 < hs）推 0.05 × dd / √dd = 0.05 × √dd，dd ≥ 1 時最多 0.05
                lastPushLimit += PUSH_SPEED * Math.sqrt(Math.min(1.0, hs));
                if (signs != null && 2 * n + 1 < signs.length) {
                    signs[2 * n] = (byte) sx;
                    signs[2 * n + 1] = (byte) sz;
                }
                if (++n >= max) {
                    return n;
                }
            }
        }
        return n;
    }

    /** 除錯：最近的實體（種類、最新位置與水平距離） */
    public String nearestInfo(double x, double y, double z, int exclude) {
        TrackedEntity best = null;
        double bd = Double.MAX_VALUE;
        int bid = 0;
        for (var en : entities.int2ObjectEntrySet()) {
            TrackedEntity e = en.getValue();
            if (en.getIntKey() == exclude || !e.hasPosition()) {
                continue;
            }
            int idx = e.index(0);
            double dx = e.x(idx) - x, dz = e.z(idx) - z;
            double dd = dx * dx + dz * dz;
            if (dd < bd) {
                bd = dd;
                best = e;
                bid = en.getIntKey();
            }
        }
        if (best == null) {
            return "最近實體 無";
        }
        int idx = best.index(0);
        return String.format("最近實體 #%d %s (%.3f,%.3f,%.3f) 距離 %.3f 推人 %s 乘客 %s", bid, best.type, best.x(idx), best.y(idx), best.z(idx),
                Math.sqrt(bd), best.pushes, best.passenger);
    }

    /** 範圍內的其他實體數量（最多數到 max） */
    public int countNear(double x, double y, double z, double r, int exclude, int max) {
        int n = 0;
        for (var en : entities.int2ObjectEntrySet()) {
            TrackedEntity e = en.getValue();
            if (en.getIntKey() == exclude || !e.hasPosition() || e.passenger) {
                continue;
            }
            int idx = e.index(0);
            double dx = e.x(idx) - x, dz = e.z(idx) - z, dy = e.y(idx) - y;
            double s = e.scale == e.scale ? Math.min(e.scale, 16.0) : 16.0;
            double rr = r + e.width * s / 2.0;
            if (dx * dx + dz * dz <= rr * rr && Math.abs(dy) <= 3.0 + e.height * s) {
                if (++n >= max) {
                    return n;
                }
            }
        }
        return n;
    }
}
