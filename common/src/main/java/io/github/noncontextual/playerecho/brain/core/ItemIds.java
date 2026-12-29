package io.github.noncontextual.playerecho.brain.core;

/**
 * 大脑里物品 id 与物品类别选择器（快照背包按它们查，Snapshot.Inv.slotOf）的唯一来源（AG1128 R4，D-T6）。
 * 「minecraft:」是原版物品 id；「#」开头是宿主判类后写进快照的类别（判类本身在 brain/mech/ItemCaps，宿主侧）。
 * 新的物品 id 加在这里，不在技能里另写常量（ArchitectureGuardTest.itemIdLiteralsOnlyInItemIds）。
 */
public final class ItemIds {
    public static final String SHIELD = "minecraft:shield", TOTEM = "minecraft:totem_of_undying", PEARL = "minecraft:ender_pearl",
            WIND = "minecraft:wind_charge", BREEZE_ROD = "minecraft:breeze_rod", WATER_BUCKET = "minecraft:water_bucket", BUCKET = "minecraft:bucket", ELYTRA = "minecraft:elytra",
            ROCKET = "minecraft:firework_rocket", GOLDEN_APPLE = "minecraft:golden_apple", ENCHANTED_APPLE = "minecraft:enchanted_golden_apple",
            BOW = "minecraft:bow", ARROW = "minecraft:arrow", CROSSBOW = "minecraft:crossbow", COBWEB = "minecraft:cobweb", SHEARS = "minecraft:shears",
            EXP_BOTTLE = "minecraft:experience_bottle", TRIDENT = "minecraft:trident", CHORUS_FRUIT = "minecraft:chorus_fruit",
            RAIL = "minecraft:rail", TNT_CART = "minecraft:tnt_minecart", FLINT = "minecraft:flint_and_steel";
    /** 宿主判类写进快照的类别 */
    public static final String SWORD = "#sword", AXE = "#axe", SPEAR = "#spear", LUNGE = "#lunge", MACE = "#mace", HEAL = "#heal", HEAL_ENCHANTED = "#heal.enchanted", FOOD = "#food",
            BLOCK = "#block", GLIDER = "#glider", FLIGHT_ROCKET = "#flightFirework", SPLASH_INVIS = "#splashInvisibility",
            FLAME_BOW = "#flameBow", CART_CROSSBOW = "#cartCrossbow", LOADED_CART_CROSSBOW = "#loadedCartCrossbow",
            SLOWFALL_ARROW = "#slowFallArrow", BLAST_ROCKET = "#blastRocket";
    /** 带烟火之星的烟花本身（弩的弹药，ItemCaps.combatFirework）；BLAST_ROCKET 还算上装着它的弩 */
    public static final String STAR_ROCKET = "#starRocket";

    private ItemIds() {}
}
