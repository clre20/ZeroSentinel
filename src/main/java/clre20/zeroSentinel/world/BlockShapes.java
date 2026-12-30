package clre20.zeroSentinel.world;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Logger;

/**
 * 方塊狀態 ID → 碰撞箱表。插件啟動時從伺服器自己的方塊狀態表產生（26.x 起伺服器不再混淆，直接用原版名稱反射），
 * 伺服器升級版本時不需要手動更新。
 * <p>
 * 每個狀態一組 double[]，每 6 個值一個碰撞箱（minX, minY, minZ, maxX, maxY, maxZ，方塊內 0～1 的座標）；
 * 沒有碰撞箱的狀態是長度 0 的陣列。相同的碰撞箱共用同一個陣列。
 * 讀取（{@link #shape(int)}）可在任何執行緒；建表只在啟動時於主執行緒進行一次。
 */
public final class BlockShapes {

    private static final double[] EMPTY = new double[0];
    private static final double[] FULL = {0, 0, 0, 1, 1, 1};

    /** 跟周圍或實體有關、不能只看狀態的方塊（模擬時另外處理） */
    public static final int FLAG_DYNAMIC = 1;
    /** 空氣類 */
    public static final int FLAG_AIR = 2;
    /** 含液體（水、岩漿、含水方塊） */
    public static final int FLAG_FLUID = 4;
    /** 可攀爬（梯子、藤蔓、鷹架…，BlockTags.CLIMBABLE） */
    public static final int FLAG_CLIMBABLE = 8;
    /** 柵欄、牆、柵欄門（站在上面時「腳下方塊」的判定不同） */
    public static final int FLAG_FENCE_LIKE = 16;
    /** 進入時會改變移動的方塊（蜘蛛網、甜莓叢、細雪、泡泡柱、蜂蜜塊、鷹架…），模擬時不判定 */
    public static final int FLAG_SPECIAL = 32;
    /** 蜘蛛網（進入後下一個 tick 移動 × (0.25, 0.05, 0.25)） */
    public static final int FLAG_WEB = 64;
    /** 甜莓叢（× (0.8, 0.75, 0.8)） */
    public static final int FLAG_BERRY = 128;
    /** 黏液塊（站在上面時水平速度變慢） */
    public static final int FLAG_SLIME = 256;
    /** BlockTags.SUPPRESSES_BOUNCE（落在上面不反彈） */
    public static final int FLAG_SUPPRESS_BOUNCE = 512;
    /** 打開的活板門（下方是梯子時可攀爬） */
    public static final int FLAG_OPEN_TRAPDOOR = 1024;
    /** 鷹架 */
    public static final int FLAG_SCAFFOLDING = 2048;
    /** 蜂蜜塊（貼牆下滑） */
    public static final int FLAG_HONEY = 4096;
    /** 泡泡柱 */
    public static final int FLAG_BUBBLE = 8192;
    /** 泡泡柱往下拉（岩漿塊產生的） */
    public static final int FLAG_BUBBLE_DRAG = 16384;
    /** 細雪 */
    public static final int FLAG_POWDER_SNOW = 32768;
    /** 梯子 */
    public static final int FLAG_LADDER = 65536;
    /** 水方塊本身（不含含水方塊） */
    public static final int FLAG_WATER_BLOCK = 131072;
    /** 26.1 起才有的方塊（硫磺、朱砂、白楊木…）：1.21.x 客戶端看到的是 ViaBackwards 換成的其他方塊 */
    public static final int FLAG_NEW_IN_26 = 262144;
    /** 1.21.9 起才有的方塊（層架、銅箱、銅魔像雕像、銅火把 / 鎖鏈 / 欄杆 / 燈籠、氧化避雷針…） */
    public static final int FLAG_NEW_IN_1219 = 524288;
    /** 1.21.6 起才有的方塊（乾燥惡魂） */
    public static final int FLAG_NEW_IN_1216 = 1048576;

    private static volatile double[][] shapes = new double[0][];
    private static volatile int[] flags = new int[0];
    private static volatile String[] names = new String[0];
    /** 每個狀態的方塊屬性：摩擦、速度倍率、跳躍倍率、反彈係數 */
    private static volatile float[] friction = new float[0];
    private static volatile float[] speedFactor = new float[0];
    private static volatile float[] jumpFactor = new float[0];
    private static volatile float[] bounce = new float[0];
    /** 跟實體有關的碰撞箱（鷹架穩定 / 不穩定底部、細雪下落中） */
    private static volatile double[] scaffoldStable = {0, 0.875, 0, 1, 1, 1};
    private static volatile double[] scaffoldUnstableBottom = {0, 0, 0, 1, 0.125, 1};
    private static volatile double[] powderFalling = {0, 0, 0, 1, 0.8999999761581421, 1};

    public static double[] scaffoldingStable() {
        return scaffoldStable;
    }

    public static double[] scaffoldingUnstableBottom() {
        return scaffoldUnstableBottom;
    }

    public static double[] powderSnowFalling() {
        return powderFalling;
    }

    static void setContextShapes(double[] stable, double[] unstableBottom, double[] falling) {
        if (stable.length > 0) {
            scaffoldStable = stable;
        }
        if (unstableBottom.length > 0) {
            scaffoldUnstableBottom = unstableBottom;
        }
        if (falling.length > 0) {
            powderFalling = falling;
        }
    }

    /** 每個狀態的液體與面資料，見 {@link #fluid(int)} */
    private static volatile int[] fluid = new int[0];

    /** fluid()：液體種類（0 無、1 水、2 岩漿） */
    public static final int FL_TYPE_MASK = 3;
    public static final int FL_WATER = 1;
    public static final int FL_LAVA = 2;
    /** fluid()：液體量（0～8）位移 */
    public static final int FL_AMOUNT_SHIFT = 2;
    public static final int FL_FALLING = 1 << 6;
    public static final int FL_SOURCE = 1 << 7;
    /** fluid()：四個水平面是否「完整支撐面」（isFaceSturdy，北南西東） */
    public static final int FL_STURDY_NORTH = 1 << 8;
    public static final int FL_STURDY_SOUTH = 1 << 9;
    public static final int FL_STURDY_WEST = 1 << 10;
    public static final int FL_STURDY_EAST = 1 << 11;
    public static final int FL_STURDY_DOWN = 1 << 12;
    /** BlockTags.BLOCKS_FLUID_FLOW */
    public static final int FL_BLOCKS_FLOW = 1 << 13;
    /** 冰（IceBlock：冰、霜冰），液體流向判定時不算實心面 */
    public static final int FL_ICE = 1 << 14;

    private BlockShapes() {
    }

    /** 從伺服器載入；失敗時回傳 false（移動模擬會停用，不影響其他檢查） */
    public static boolean load(Logger log) {
        try {
            Class<?> blockCls = Class.forName("net.minecraft.world.level.block.Block");
            Object registry = blockCls.getField("BLOCK_STATE_REGISTRY").get(null);
            Method size = registry.getClass().getMethod("size");
            Method byId = registry.getClass().getMethod("byId", int.class);
            Object emptyGetter = Class.forName("net.minecraft.world.level.EmptyBlockGetter").getField("INSTANCE").get(null);
            Class<?> getterCls = Class.forName("net.minecraft.world.level.BlockGetter");
            Class<?> posCls = Class.forName("net.minecraft.core.BlockPos");
            Object zero = posCls.getField("ZERO").get(null);
            Class<?> stateCls = Class.forName("net.minecraft.world.level.block.state.BlockState");
            Method collision = stateCls.getMethod("getCollisionShape", getterCls, posCls);
            Method isAir = stateCls.getMethod("isAir");
            Method fluidState = stateCls.getMethod("getFluidState");
            Method fluidEmpty = fluidState.getReturnType().getMethod("isEmpty");
            Class<?> voxelCls = Class.forName("net.minecraft.world.phys.shapes.VoxelShape");
            Method toAabbs = voxelCls.getMethod("toAabbs");
            Class<?> aabbCls = Class.forName("net.minecraft.world.phys.AABB");
            Method getBlock = stateCls.getMethod("getBlock");
            Method mFriction = blockCls.getMethod("getFriction");
            Method mSpeed = blockCls.getMethod("getSpeedFactor");
            Method mJump = blockCls.getMethod("getJumpFactor");
            Method mBounce = blockCls.getMethod("getBounceRestitution");
            Class<?> tagKeyCls = Class.forName("net.minecraft.tags.TagKey");
            Method isTag = stateCls.getMethod("is", tagKeyCls);
            Class<?> tagsCls = Class.forName("net.minecraft.tags.BlockTags");
            Object tagClimbable = tagsCls.getField("CLIMBABLE").get(null);
            Object tagFences = tagsCls.getField("FENCES").get(null);
            Object tagWalls = tagsCls.getField("WALLS").get(null);
            Object tagSuppressBounce = tagsCls.getField("SUPPRESSES_BOUNCE").get(null);
            Class<?> fenceGateCls = Class.forName("net.minecraft.world.level.block.FenceGateBlock");
            Object tagBlocksFlow = tagsCls.getField("BLOCKS_FLUID_FLOW").get(null);
            Class<?> iceCls = Class.forName("net.minecraft.world.level.block.IceBlock");
            Class<?> dirCls = Class.forName("net.minecraft.core.Direction");
            Method sturdy = stateCls.getMethod("isFaceSturdy", getterCls, posCls, dirCls);
            Object[] dirs = {dirCls.getField("NORTH").get(null), dirCls.getField("SOUTH").get(null),
                    dirCls.getField("WEST").get(null), dirCls.getField("EAST").get(null), dirCls.getField("DOWN").get(null)};
            Class<?> fluidStateCls = fluidState.getReturnType();
            Method fluidAmount = fluidStateCls.getMethod("getAmount");
            Method fluidSource = fluidStateCls.getMethod("isSource");
            Method fluidIs = fluidStateCls.getMethod("is", tagKeyCls);
            Class<?> fluidTagsCls = Class.forName("net.minecraft.tags.FluidTags");
            Object tagWater = fluidTagsCls.getField("WATER").get(null);
            Object tagLava = fluidTagsCls.getField("LAVA").get(null);
            Field[] f = {aabbCls.getField("minX"), aabbCls.getField("minY"), aabbCls.getField("minZ"),
                    aabbCls.getField("maxX"), aabbCls.getField("maxY"), aabbCls.getField("maxZ")};

            int n = (Integer) size.invoke(registry);
            double[][] s = new double[n][];
            int[] fl = new int[n];
            String[] nm = new String[n];
            float[] fr = new float[n], sp = new float[n], jp = new float[n], bo = new float[n];
            int[] fd = new int[n];
            Map<String, double[]> dedupe = new HashMap<>();
            int dynamic = 0;
            for (int id = 0; id < n; id++) {
                Object state = byId.invoke(registry, id);
                if (state == null) {
                    s[id] = EMPTY;
                    continue;
                }
                String name = state.toString();
                nm[id] = name;
                int flag = 0;
                if ((Boolean) isAir.invoke(state)) {
                    flag |= FLAG_AIR;
                }
                Object fs = fluidState.invoke(state);
                int fdata = 0;
                if (!(Boolean) fluidEmpty.invoke(fs)) {
                    flag |= FLAG_FLUID;
                    if ((Boolean) fluidIs.invoke(fs, tagWater)) {
                        fdata |= FL_WATER;
                    } else if ((Boolean) fluidIs.invoke(fs, tagLava)) {
                        fdata |= FL_LAVA;
                    }
                    fdata |= Math.min(8, Math.max(0, (Integer) fluidAmount.invoke(fs))) << FL_AMOUNT_SHIFT;
                    if ((Boolean) fluidSource.invoke(fs)) {
                        fdata |= FL_SOURCE;
                    }
                    if (fs.toString().contains("falling=true")) {
                        fdata |= FL_FALLING;
                    }
                }
                for (int d = 0; d < 5; d++) {
                    if ((Boolean) sturdy.invoke(state, emptyGetter, zero, dirs[d])) {
                        fdata |= FL_STURDY_NORTH << d;
                    }
                }
                if ((Boolean) isTag.invoke(state, tagBlocksFlow)) {
                    fdata |= FL_BLOCKS_FLOW;
                }
                if (isDynamic(name)) {
                    flag |= FLAG_DYNAMIC;
                    dynamic++;
                }
                if (isNewIn26(name)) {
                    flag |= FLAG_NEW_IN_26;
                }
                if (isNewIn1219(name)) {
                    flag |= FLAG_NEW_IN_1219;
                }
                if (name.contains("dried_ghast")) {
                    flag |= FLAG_NEW_IN_1216;
                }
                if ((Boolean) isTag.invoke(state, tagClimbable)) {
                    flag |= FLAG_CLIMBABLE;
                }
                Object block = getBlock.invoke(state);
                if (iceCls.isInstance(block)) {
                    fdata |= FL_ICE;
                }
                fd[id] = fdata;
                if ((Boolean) isTag.invoke(state, tagFences) || (Boolean) isTag.invoke(state, tagWalls) || fenceGateCls.isInstance(block)) {
                    flag |= FLAG_FENCE_LIKE;
                }
                if (isSpecial(name)) {
                    flag |= FLAG_SPECIAL;
                }
                if (name.startsWith("Block{minecraft:cobweb}")) {
                    flag |= FLAG_WEB;
                } else if (name.startsWith("Block{minecraft:sweet_berry_bush}")) {
                    flag |= FLAG_BERRY;
                } else if (name.startsWith("Block{minecraft:slime_block}")) {
                    flag |= FLAG_SLIME;
                } else if (name.startsWith("Block{minecraft:scaffolding}")) {
                    flag |= FLAG_SCAFFOLDING;
                } else if (name.startsWith("Block{minecraft:honey_block}")) {
                    flag |= FLAG_HONEY;
                } else if (name.startsWith("Block{minecraft:bubble_column}")) {
                    flag |= FLAG_BUBBLE;
                    if (name.contains("drag=true")) {
                        flag |= FLAG_BUBBLE_DRAG;
                    }
                } else if (name.startsWith("Block{minecraft:powder_snow}")) {
                    flag |= FLAG_POWDER_SNOW;
                } else if (name.startsWith("Block{minecraft:ladder}")) {
                    flag |= FLAG_LADDER;
                } else if (name.startsWith("Block{minecraft:water}")) {
                    flag |= FLAG_WATER_BLOCK;
                }
                if (name.contains("trapdoor}") && name.contains("open=true")) {
                    flag |= FLAG_OPEN_TRAPDOOR;
                }
                if ((Boolean) isTag.invoke(state, tagSuppressBounce)) {
                    flag |= FLAG_SUPPRESS_BOUNCE;
                }
                fl[id] = flag;
                fr[id] = (Float) mFriction.invoke(block);
                sp[id] = (Float) mSpeed.invoke(block);
                jp[id] = (Float) mJump.invoke(block);
                bo[id] = (Float) mBounce.invoke(block);
                List<?> boxes = (List<?>) toAabbs.invoke(collision.invoke(state, emptyGetter, zero));
                if (boxes.isEmpty()) {
                    s[id] = EMPTY;
                    continue;
                }
                double[] arr = new double[boxes.size() * 6];
                for (int i = 0; i < boxes.size(); i++) {
                    for (int k = 0; k < 6; k++) {
                        arr[i * 6 + k] = f[k].getDouble(boxes.get(i));
                    }
                }
                if (Arrays.equals(arr, FULL)) {
                    s[id] = FULL;
                } else {
                    s[id] = dedupe.computeIfAbsent(Arrays.toString(arr), k -> arr);
                }
            }
            scaffoldStable = staticShape("net.minecraft.world.level.block.ScaffoldingBlock", "SHAPE_STABLE", toAabbs, f, scaffoldStable);
            scaffoldUnstableBottom = staticShape("net.minecraft.world.level.block.ScaffoldingBlock", "SHAPE_UNSTABLE_BOTTOM", toAabbs, f, scaffoldUnstableBottom);
            powderFalling = staticShape("net.minecraft.world.level.block.PowderSnowBlock", "FALLING_COLLISION_SHAPE", toAabbs, f, powderFalling);
            shapes = s;
            flags = fl;
            names = nm;
            friction = fr;
            speedFactor = sp;
            jumpFactor = jp;
            bounce = bo;
            fluid = fd;
            log.info("[BlockShapes] " + n + " block states, " + (dedupe.size() + 1) + " distinct shapes, " + dynamic + " context-dependent");
            return true;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            log.warning("[BlockShapes] cannot read block shapes from the server, movement simulation disabled: " + e);
            return false;
        }
    }

    /** 讀取方塊類別裡的靜態 VoxelShape；讀不到時用預設值 */
    private static double[] staticShape(String cls, String field, Method toAabbs, Field[] f, double[] fallback) {
        try {
            Field fd = Class.forName(cls).getDeclaredField(field);
            fd.setAccessible(true);
            List<?> boxes = (List<?>) toAabbs.invoke(fd.get(null));
            double[] arr = new double[boxes.size() * 6];
            for (int i = 0; i < boxes.size(); i++) {
                for (int k = 0; k < 6; k++) {
                    arr[i * 6 + k] = f[k].getDouble(boxes.get(i));
                }
            }
            return arr.length == 0 ? fallback : arr;
        } catch (ReflectiveOperationException | RuntimeException e) {
            return fallback;
        }
    }

    /** 跟周圍 / 實體有關的方塊（以名稱判斷，方塊名稱跨版本穩定） */
    private static boolean isDynamic(String name) {
        return name.contains("shulker_box")
                || name.startsWith("Block{minecraft:moving_piston}") || name.startsWith("Block{minecraft:piston_head}")
                || name.startsWith("Block{minecraft:big_dripleaf}");
    }

    /** 進入時會改變移動的方塊（以名稱判斷） */
    private static boolean isSpecial(String name) {
        return name.contains("portal}") || name.startsWith("Block{minecraft:end_gateway}");
    }

    public static float friction(int stateId) {
        float[] f = friction;
        return stateId >= 0 && stateId < f.length ? f[stateId] : 0.6f;
    }

    public static float speedFactor(int stateId) {
        float[] f = speedFactor;
        return stateId >= 0 && stateId < f.length ? f[stateId] : 1.0f;
    }

    public static float jumpFactor(int stateId) {
        float[] f = jumpFactor;
        return stateId >= 0 && stateId < f.length ? f[stateId] : 1.0f;
    }

    public static float bounce(int stateId) {
        float[] f = bounce;
        return stateId >= 0 && stateId < f.length ? f[stateId] : 0.0f;
    }

    /** 液體與面資料（FL_* 位元）；超出範圍回傳 0 */
    public static int fluid(int stateId) {
        int[] f = fluid;
        return stateId >= 0 && stateId < f.length ? f[stateId] : 0;
    }

    /** 26.1～26.3 新增、1.21.11 沒有的方塊（比對兩版 Blocks 得出） */
    static boolean isNewIn26(String name) {
        return name.contains("sulfur") || name.contains("cinnabar") || name.contains("poplar")
                || name.contains("golden_dandelion") || name.contains("red_shrub") || name.contains("shelf_mushroom")
                || name.contains("straw_bed");
    }

    /** 1.21.9～1.21.11 新增、1.21.8 沒有的方塊（比對兩版 Blocks 得出；銅的變體用名稱判斷） */
    static boolean isNewIn1219(String name) {
        return name.contains("_shelf") || name.contains("copper_chest") || name.contains("copper_golem_statue")
                || name.contains("copper_torch") || name.contains("copper_wall_torch") || name.contains("copper_bars")
                || name.contains("copper_chain") || name.contains("copper_lantern")
                || name.contains("_lightning_rod") && !name.contains("{minecraft:lightning_rod}");
    }

    public static boolean loaded() {
        return shapes.length > 0;
    }

    public static int size() {
        return shapes.length;
    }

    /** 狀態的碰撞箱；ID 超出範圍時回傳 null（不能判定） */
    public static double[] shape(int stateId) {
        double[][] s = shapes;
        return stateId >= 0 && stateId < s.length ? s[stateId] : null;
    }

    /** 完整 1×1×1 實心方塊（不含液體、不含跟周圍有關的方塊） */
    public static boolean isFullSolid(int stateId) {
        return shape(stateId) == FULL && (flags(stateId) & (FLAG_FLUID | FLAG_DYNAMIC)) == 0;
    }

    public static int flags(int stateId) {
        int[] f = flags;
        return stateId >= 0 && stateId < f.length ? f[stateId] : 0;
    }

    public static String name(int stateId) {
        String[] n = names;
        return stateId >= 0 && stateId < n.length && n[stateId] != null ? n[stateId] : "#" + stateId;
    }

    private static volatile Method craftGetState;
    private static volatile Method blockGetId;

    /** 伺服器方塊的全域狀態 ID（主執行緒；除錯比對用）；無法取得時回傳 -3 */
    public static int serverStateId(org.bukkit.block.data.BlockData data) {
        try {
            Method gs = craftGetState;
            if (gs == null) {
                gs = data.getClass().getMethod("getState");
                craftGetState = gs;
            }
            Object state = gs.invoke(data);
            Method gid = blockGetId;
            if (gid == null) {
                Class<?> blockCls = Class.forName("net.minecraft.world.level.block.Block");
                gid = blockCls.getMethod("getId", Class.forName("net.minecraft.world.level.block.state.BlockState"));
                blockGetId = gid;
            }
            return (Integer) gid.invoke(null, state);
        } catch (ReflectiveOperationException | RuntimeException e) {
            return -3;
        }
    }

    /** 匯入用：直接設定整張表 */
    static void setAll(double[][] s, int[] f, String[] n, float[] fr, float[] sp, float[] jp, float[] bo, int[] fd) {
        // FULL 共用同一個陣列（isFullSolid 用 == 比對）
        for (int i = 0; i < s.length; i++) {
            if (java.util.Arrays.equals(s[i], FULL)) {
                s[i] = FULL;
            } else if (s[i].length == 0) {
                s[i] = EMPTY;
            }
        }
        shapes = s;
        flags = f;
        names = n;
        friction = fr;
        speedFactor = sp;
        jumpFactor = jp;
        bounce = bo;
        fluid = fd;
    }

    /** 測試用：直接設定表 */
    public static void setForTest(double[][] s, int[] f) {
        setForTest(s, f, new int[s.length]);
    }

    /** 測試用：連同液體資料一起設定 */
    public static void setForTest(double[][] s, int[] f, int[] fd) {
        fluid = fd;
        shapes = s;
        flags = f;
        names = new String[s.length];
        friction = new float[s.length];
        speedFactor = new float[s.length];
        jumpFactor = new float[s.length];
        bounce = new float[s.length];
        java.util.Arrays.fill(friction, 0.6f);
        java.util.Arrays.fill(speedFactor, 1.0f);
        java.util.Arrays.fill(jumpFactor, 1.0f);
    }
}
