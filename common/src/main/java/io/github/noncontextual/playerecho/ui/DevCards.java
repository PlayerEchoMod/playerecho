package io.github.noncontextual.playerecho.ui;

import io.github.noncontextual.playerecho.kits.FactionDefs;

/** generation_1206 G5d：Dev 生成页的卡格布局（第几格 = 草稿里第几张卡，kit 在前、编成在后）；「添加卡」在 NULL 外援格的位置，卡从段首依次排、跳过它 */
final class DevCards {
    static final int ROWS = 4, ADD = 8, MAX = ROWS * 9 - 1;

    private DevCards() {}

    static boolean of(StrikePanel.Section sec) {
        return FactionDefs.personalArmy(sec.army().faction);
    }

    static int cell(StrikePanel.Section sec, int i) {
        return sec.base() + (i < ADD ? i : i + 1);
    }

    static int index(StrikePanel.Section sec, int slot) {
        int off = slot - sec.base();
        return off < ADD ? off : off - 1;
    }

    /** Dev 段填卡格与「添加卡」，返回 true；其他段在同一格放外援，返回 false（再按兵种表排） */
    static boolean layout(StrikePanel.Control[] l, StrikePanel.Section sec) {
        if (!of(sec)) {
            l[sec.base() + ADD] = StrikePanel.Control.AUXILIARIES;
            return false;
        }
        for (int i = 0; i < MAX; i++) l[cell(sec, i)] = StrikePanel.Control.CARD;
        l[sec.base() + ADD] = StrikePanel.Control.ADD_CARD;
        return true;
    }
}
