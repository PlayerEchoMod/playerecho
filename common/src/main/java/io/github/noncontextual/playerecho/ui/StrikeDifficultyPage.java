package io.github.noncontextual.playerecho.ui;

import io.github.noncontextual.playerecho.army.Proficiencies;

import io.github.noncontextual.playerecho.army.LeaderNotify;

import net.minecraft.ChatFormatting;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;

public final class StrikeDifficultyPage extends StrikePanel {
    StrikeDifficultyPage(int id, Inventory inv, ServerPlayer viewer, int page) {
        super(id, inv, viewer, View.DIFFICULTY, page);
    }

    @Override
    boolean clickPage(int slot, Control c, PanelClick.Click click) {
        if (c != Control.DIFF_PICK) return false;
        var all = io.github.noncontextual.playerecho.brain.data.Difficulty.Preset.values();
        int i = groupIndex(c, slot);
        if (i >= 0 && i < all.length) LeaderNotify.actionBar(viewer, UxSettings.setDifficulty(all[i]));
        return false;
    }

    @Override
    void renderPage() {
        var cur = io.github.noncontextual.playerecho.brain.data.Difficulty.current();
        Item[] icons = diffIcons();
        var all = io.github.noncontextual.playerecho.brain.data.Difficulty.Preset.values();
        for (int i = 0; i < all.length; i++) {
            var p = all[i];
            boolean on = p == cur;
            put(i, cell(icons[i], (on ? "✔ " : "") + p.label, on ? ChatFormatting.GREEN : ChatFormatting.YELLOW).glint(on)
                    .intro(levels(p)).intro(p == io.github.noncontextual.playerecho.brain.data.Difficulty.Preset.HACKER ? "只影响之后生成的 Bot，连固定等级的也算" : SCOPE));
        }
    }

    /** 难度只平移按分布抽的基础等级（Proficiencies.base：base 是分布时才看难度，没写 base 或写死数字的不看） */
    static final String SCOPE = "只影响之后生成的 Bot，固定等级的不变";

    private static final String[] STRENGTH = {"弱", "中等", "强"};

    /** 之后生成的 Bot 里各等级占多少；p[i] 是内部档 i + 1 的概率，占 0 的不写 */
    public static String levels(io.github.noncontextual.playerecho.brain.data.Difficulty.Preset p) {
        if (p == io.github.noncontextual.playerecho.brain.data.Difficulty.Preset.HACKER) return "全部 " + Proficiencies.label(0) + "，比 T1 还强";
        var parts = new java.util.ArrayList<String>();
        for (int i = p.p.length - 1; i >= 0; i--) {
            if (p.p[i] >= 1) return "全部 " + label(i);
            if (p.p[i] > 0) parts.add(UxSettings.pct(p.p[i]) + " " + label(i));
        }
        return String.join("，", parts);
    }

    private static String label(int i) {
        return Proficiencies.label(Proficiencies.levelOf(i + 1)) + "（" + STRENGTH[i] + "）";
    }

    static Item[] diffIcons() {
        return new Item[]{Items.WOODEN_SWORD, Items.IRON_SWORD, Items.DIAMOND_SWORD, Items.NETHERITE_SWORD, Items.NETHER_STAR, Items.COMMAND_BLOCK};
    }
}
