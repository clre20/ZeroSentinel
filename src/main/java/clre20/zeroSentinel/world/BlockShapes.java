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

    private static volatile double[][] shapes = new double[0][];
    private static volatile byte[] flags = new byte[0];
    private static volatile String[] names = new String[0];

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
            Field[] f = {aabbCls.getField("minX"), aabbCls.getField("minY"), aabbCls.getField("minZ"),
                    aabbCls.getField("maxX"), aabbCls.getField("maxY"), aabbCls.getField("maxZ")};

            int n = (Integer) size.invoke(registry);
            double[][] s = new double[n][];
            byte[] fl = new byte[n];
            String[] nm = new String[n];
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
                fl[id] = flag;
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

    /** 測試用：直接設定表 */
    static void setForTest(double[][] s, byte[] f) {
        shapes = s;
        flags = f;
        names = new String[s.length];
    }
}
