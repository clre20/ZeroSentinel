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

    private static volatile double[][] shapes = new double[0][];
    private static volatile byte[] flags = new byte[0];
    private static volatile String[] names = new String[0];
    /** 每個狀態的方塊屬性：摩擦、速度倍率、跳躍倍率、反彈係數 */
    private static volatile float[] friction = new float[0];
    private static volatile float[] speedFactor = new float[0];
    private static volatile float[] jumpFactor = new float[0];
    private static volatile float[] bounce = new float[0];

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
            Class<?> fenceGateCls = Class.forName("net.minecraft.world.level.block.FenceGateBlock");
            Field[] f = {aabbCls.getField("minX"), aabbCls.getField("minY"), aabbCls.getField("minZ"),
                    aabbCls.getField("maxX"), aabbCls.getField("maxY"), aabbCls.getField("maxZ")};

            int n = (Integer) size.invoke(registry);
            double[][] s = new double[n][];
            byte[] fl = new byte[n];
            String[] nm = new String[n];
            float[] fr = new float[n], sp = new float[n], jp = new float[n], bo = new float[n];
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
                byte flag = 0;
                if ((Boolean) isAir.invoke(state)) {
                    flag |= FLAG_AIR;
                }
                if (!(Boolean) fluidEmpty.invoke(fluidState.invoke(state))) {
                    flag |= FLAG_FLUID;
                }
                if (isDynamic(name)) {
                    flag |= FLAG_DYNAMIC;
                    dynamic++;
                }
                if ((Boolean) isTag.invoke(state, tagClimbable)) {
                    flag |= FLAG_CLIMBABLE;
                }
                Object block = getBlock.invoke(state);
                if ((Boolean) isTag.invoke(state, tagFences) || (Boolean) isTag.invoke(state, tagWalls) || fenceGateCls.isInstance(block)) {
                    flag |= FLAG_FENCE_LIKE;
                }
                if (isSpecial(name)) {
                    flag |= FLAG_SPECIAL;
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
            shapes = s;
            flags = fl;
            names = nm;
            friction = fr;
            speedFactor = sp;
            jumpFactor = jp;
            bounce = bo;
            log.info("[BlockShapes] " + n + " block states, " + (dedupe.size() + 1) + " distinct shapes, " + dynamic + " context-dependent");
            return true;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            log.warning("[BlockShapes] cannot read block shapes from the server, movement simulation disabled: " + e);
            return false;
        }
    }

    /** 跟周圍 / 實體有關的方塊（以名稱判斷，方塊名稱跨版本穩定） */
    private static boolean isDynamic(String name) {
        return name.startsWith("Block{minecraft:scaffolding}") || name.startsWith("Block{minecraft:powder_snow}")
                || name.startsWith("Block{minecraft:bubble_column}") || name.contains("shulker_box")
                || name.startsWith("Block{minecraft:moving_piston}") || name.startsWith("Block{minecraft:piston_head}")
                || name.startsWith("Block{minecraft:big_dripleaf}");
    }

    /** 進入時會改變移動的方塊（以名稱判斷） */
    private static boolean isSpecial(String name) {
        return name.startsWith("Block{minecraft:cobweb}") || name.startsWith("Block{minecraft:sweet_berry_bush}")
                || name.startsWith("Block{minecraft:powder_snow}") || name.startsWith("Block{minecraft:bubble_column}")
                || name.startsWith("Block{minecraft:honey_block}") || name.startsWith("Block{minecraft:scaffolding}")
                || name.contains("portal}") || name.startsWith("Block{minecraft:end_gateway}");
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
        byte[] f = flags;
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
    static void setAll(double[][] s, byte[] f, String[] n, float[] fr, float[] sp, float[] jp, float[] bo) {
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
    }

    /** 測試用：直接設定表 */
    public static void setForTest(double[][] s, byte[] f) {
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
