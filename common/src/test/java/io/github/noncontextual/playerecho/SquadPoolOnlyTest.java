package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.RosterFixtures;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.SquadOps;
import io.github.noncontextual.playerecho.kits.FactionDefs;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 编队只管编队（作者 11-08）：只调池的补兵把池里没有的记成缺额、不记成「生成失败 / 上限」。SquadOps 本身要 NullArmy（离不开游戏），
 * 端到端的「池里没有 → 不生成、提示去生成界面」在 GameTest ac_tpl_16_fill_underscore ②
 */
class SquadPoolOnlyTest {
    @Test
    void poolOnlyGapsAreReportedAsPlainShortfall() {
        SquadOps.Fill f = new SquadOps.Fill("null");
        f.gap[TroopFixture.SOLDIER.ordinal()] = 2;
        f.gapPerson.add("_slicee");
        assertTrue(f.gaps());
        assertFalse(RosterFixtures.nothing(f), "a gap is something to report");
        assertEquals(List.of("缺 _slicee", "缺 " + TroopFixture.SOLDIER.label + " 2"), f.shortages());
        assertEquals(0, f.spawned, "pool-only fill never counts a spawn");
    }

    @Test
    void noGapNoNoise() {
        SquadOps.Fill f = new SquadOps.Fill("null");
        assertFalse(f.gaps());
        assertTrue(RosterFixtures.nothing(f));
        assertEquals(List.of(), f.shortages());
        assertEquals("池里没有可调的 Bot，去生成界面补兵", SquadOps.GO_GENERATE);  // 作者 11-17「别用 "兵"」：泛称改 Bot
    }
}
