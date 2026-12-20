package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.ui.SpecialItemsCatalog;
import io.github.noncontextual.playerecho.ui.SpecialItemsPanel;
import io.github.noncontextual.playerecho.world.WorldState;

/** 特殊物品第 1 页功能项的格位：阵营信物和号角随阵营数增减（12-04 为 5 个阵营），按目录条目的说明查，不写死。NULL 信物固定第一项（SpecialItemsPanel.TOTEM） */
final class SpecialSlots {
    private SpecialSlots() {}

    static int orbital() { return of("珍珠投送钓竿"); }
    static int horn() { return of("NULL 想象号角"); }
    static int fish() { return of("成年鲑鱼"); }
    static int dev() { return of("开发者工具"); }

    /** TOKBANNER1213 */
    static int token(String army) {
        var entries = SpecialItemsCatalog.build(WorldState.server());
        for (int i = 0; i < entries.size() && i < SpecialItemsPanel.PER_PAGE; i++)
            if (army.equals(entries.get(i).token())) return io.github.noncontextual.playerecho.ui.PanelClick.cell(i);
        throw new IllegalStateException("special items page 1 has no token for " + army);
    }

    private static int of(String note) {
        var entries = SpecialItemsCatalog.build(WorldState.server());
        for (int i = 0; i < entries.size() && i < SpecialItemsPanel.PER_PAGE; i++)
            if (entries.get(i).note().startsWith(note)) return io.github.noncontextual.playerecho.ui.PanelClick.cell(i);
        throw new IllegalStateException("special items page 1 has no entry starting with " + note);
    }
}
