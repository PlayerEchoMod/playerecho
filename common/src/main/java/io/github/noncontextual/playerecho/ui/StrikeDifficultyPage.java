package io.github.noncontextual.playerecho.ui;

import io.github.noncontextual.playerecho.army.LeaderNotify;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.unit.BotUnit;

import net.minecraft.ChatFormatting;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;

final class StrikeDifficultyPage extends StrikePanel {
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
            put(i, cell(icons[i], (on ? "✔ " : "") + p.label + "（" + p.id + "）", on ? ChatFormatting.GREEN : ChatFormatting.YELLOW).glint(on)
                    .intro("档 1 / 2 / 3 = " + UxSettings.pct(p.p[0]) + " / " + UxSettings.pct(p.p[1]) + " / " + UxSettings.pct(p.p[2])));
        }
        int t3 = 0, n = 0;
        for (BotUnit u : NullArmy.soldiers()) {
            n++;
            if (u.habits.profile().num("tier.base", 0) >= 3) t3++;
        }
        for (int t = 1; t <= 3; t++)
            put(9 + t - 1, cell(Items.PAPER, "档 " + t + (t == 3 ? "（完全体）" : ""), ChatFormatting.AQUA)
                    .intro(t == 3 ? "在场 Bot 底子档 3：" + t3 + " / " + n : "按当前预设"));
    }

    static Item[] diffIcons() {
        return new Item[]{Items.WOODEN_SWORD, Items.IRON_SWORD, Items.DIAMOND_SWORD, Items.NETHERITE_SWORD, Items.NETHER_STAR};
    }
}
