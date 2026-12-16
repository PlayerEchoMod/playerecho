package io.github.noncontextual.playerecho.brain.control;

/** design/item_categories.md §3.1 */
public final class HotbarLayout {
    public static final int DEFAULT_BLOCK_SLOT = 4;
    /** 物品类别（宿主按能力分：剑 / 斧 / 锤 / 矛 / 金苹果 / 图腾 / 方块 / 珍珠 / 风弹 / 食物 / 挖掘工具 / 弩 / 烟花 / 盾 / 其他 / 空） */
    public enum Cat { SWORD, AXE, MACE, SPEAR, APPLE, TOTEM, BLOCKS, PEARL, WIND, FOOD, TOOL, CROSSBOW, FIREWORK, SHIELD, OTHER, EMPTY }

    private HotbarLayout() {}
}
