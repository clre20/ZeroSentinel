package clre20.zeroSentinel.check.reach;

import java.util.HashMap;
import java.util.Map;

/**
 * 實體碰撞箱尺寸（原版成年體型，寬 × 高）。只收錄尺寸固定、常被攻擊的實體；
 * 沒有收錄的（史萊姆等尺寸會變的、多段身體的、展示用實體）一律不檢查 Reach。
 * 幼年體型較小，用成年尺寸判定只會更寬鬆。
 */
public final class EntitySizes {

    private static final Map<String, float[]> SIZES = new HashMap<>();

    static {
        put(0.6f, 1.8f, "player", "blaze", "stray", "skeleton", "bogged");
        put(0.6f, 1.95f, "zombie", "husk", "drowned", "zombie_villager", "villager", "wandering_trader", "pillager",
                "vindicator", "evoker", "illusioner", "witch", "piglin", "piglin_brute", "zombified_piglin", "creaking");
        put(0.6f, 1.7f, "creeper");
        put(0.7f, 2.4f, "wither_skeleton");
        put(0.6f, 2.9f, "enderman");
        put(1.4f, 0.9f, "spider");
        put(0.7f, 0.5f, "cave_spider");
        put(0.9f, 1.4f, "cow", "mooshroom");
        put(0.9f, 0.9f, "pig");
        put(0.9f, 1.3f, "sheep", "goat");
        put(0.4f, 0.7f, "chicken");
        put(0.6f, 0.85f, "wolf");
        put(0.6f, 0.7f, "cat", "ocelot", "fox");
        put(0.49f, 0.6f, "rabbit");
        put(1.3964844f, 1.6f, "horse", "skeleton_horse", "zombie_horse");
        put(1.3964844f, 1.5f, "donkey");
        put(1.3964844f, 1.6f, "mule");
        put(0.9f, 1.87f, "llama", "trader_llama");
        put(1.4f, 2.7f, "iron_golem");
        put(0.7f, 1.9f, "snow_golem");
        put(4.0f, 4.0f, "ghast", "happy_ghast");
        put(0.85f, 0.85f, "guardian");
        put(1.9975f, 1.9975f, "elder_guardian");
        put(0.7f, 0.6f, "bee");
        put(0.75f, 0.42f, "axolotl");
        put(0.5f, 0.5f, "frog");
        put(1.2f, 0.4f, "turtle");
        put(1.4f, 1.4f, "polar_bear");
        put(1.3f, 1.25f, "panda");
        put(1.3964844f, 1.4f, "hoglin", "zoglin");
        put(0.9f, 1.7f, "strider");
        put(1.95f, 2.2f, "ravager");
        put(0.4f, 0.8f, "vex");
        put(0.4f, 0.3f, "silverfish", "endermite");
        put(1.0f, 1.0f, "shulker");
        put(0.9f, 2.9f, "warden");
        put(1.7f, 2.375f, "camel");
        put(1.9f, 1.75f, "sniffer");
        put(0.7f, 0.65f, "armadillo");
        put(0.6f, 1.77f, "breeze");
        put(0.35f, 0.6f, "allay");
        put(0.5f, 0.9f, "parrot", "bat");
        put(0.9f, 0.6f, "dolphin");
        put(0.8f, 0.8f, "squid", "glow_squid");
        put(0.5f, 0.3f, "cod");
        put(0.7f, 0.4f, "salmon");
        put(0.7f, 0.7f, "pufferfish");
        put(0.5f, 0.4f, "tropical_fish");
        put(0.9f, 0.6f, "nautilus", "zombie_nautilus");
        put(0.5f, 1.975f, "armor_stand");
        put(0.49f, 0.98f, "copper_golem");
        put(1.7f, 2.375f, "camel_husk");
        put(0.6f, 1.99f, "parched");
        put(0.6f, 1.8f, "mannequin");
        put(3.6f, 12.0f, "giant");
        put(0.9f, 3.5f, "wither");
        put(0.4f, 0.3f, "tadpole");
        for (String wood : new String[]{"oak", "spruce", "birch", "jungle", "acacia", "cherry", "dark_oak", "pale_oak", "mangrove", "poplar"}) {
            put(1.375f, 0.5625f, wood + "_boat", wood + "_chest_boat");
        }
        put(1.375f, 0.5625f, "bamboo_raft", "bamboo_chest_raft");
    }

    private static void put(float w, float h, String... names) {
        for (String n : names) {
            SIZES.put("minecraft:" + n, new float[]{w, h});
        }
    }

    /**
     * 尺寸會變的實體（只用來算推擠，不檢查 Reach）：取常見的最大尺寸，推擠只會算得更寬鬆。
     * 幻翼 0.9 × 0.5 × (1 + 0.15 × size)，取 size 4；史萊姆 / 岩漿立方怪 0.52 × size，取 size 4；
     * 硫磺立方 0.49 × 0.49，比照史萊姆取 4 倍；礦車固定 0.98 × 0.7。
     */
    private static final Map<String, float[]> PUSH_ONLY = new HashMap<>();

    static {
        PUSH_ONLY.put("minecraft:phantom", new float[]{0.9f * 1.6f, 0.5f * 1.6f});
        PUSH_ONLY.put("minecraft:slime", new float[]{2.08f, 2.08f});
        PUSH_ONLY.put("minecraft:magma_cube", new float[]{2.08f, 2.08f});
        PUSH_ONLY.put("minecraft:sulfur_cube", new float[]{1.96f, 1.96f});
        PUSH_ONLY.put("minecraft:cushion", new float[]{1.0f, 0.25f});
        for (String m : new String[]{"minecart", "chest_minecart", "command_block_minecart", "furnace_minecart", "hopper_minecart",
                "spawner_minecart", "tnt_minecart"}) {
            PUSH_ONLY.put("minecraft:" + m, new float[]{0.98f, 0.7f});
        }
    }

    /** @return {寬, 高}；沒有收錄時回傳 null（不檢查） */
    public static float[] of(String key) {
        return key == null ? null : SIZES.get(key);
    }

    /** 只用來算推擠的尺寸（尺寸會變、或不檢查 Reach 的實體）；沒有收錄時回傳 null */
    public static float[] pushOnly(String key) {
        return key == null ? null : PUSH_ONLY.get(key);
    }

    private EntitySizes() {
    }
}
