package io.github.noncontextual.playerecho.ui;

import io.github.noncontextual.playerecho.army.BotSelection;
import io.github.noncontextual.playerecho.army.SoloBots;
import io.github.noncontextual.playerecho.kits.KitRefs;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** BOT1213（design/bot_command_1213.md §1）：生成选项里坐标的读法、批量站位 */
class BotCommandsTest {
    @Test
    void coordsReadAbsoluteAndRelative() {
        Vec3 here = new Vec3(10, 64, -5);
        assertEquals(new Vec3(13, 64, -5), io.github.noncontextual.playerecho.army.BotSelection.coords(here, List.of("~3", "~", "~")));
        assertEquals(new Vec3(1.5, 70, 2), io.github.noncontextual.playerecho.army.BotSelection.coords(here, List.of("1.5", "70", "2")));
        assertNull(io.github.noncontextual.playerecho.army.BotSelection.coords(here, List.of("~", "~")));
        assertNull(io.github.noncontextual.playerecho.army.BotSelection.coords(here, List.of("a", "1", "2")));
    }

    @Test
    void wordsKeepATrailingBlankForCompletion() {
        assertEquals(List.of("kit", "mctiers", ""), io.github.noncontextual.playerecho.army.BotSelection.words("kit mctiers "));
        assertEquals(List.of(), io.github.noncontextual.playerecho.army.BotSelection.words("  "));
    }

    @Test
    void batchRingSpreadsAroundTheCentre() {
        Vec3 c = new Vec3(0, 64, 0);
        assertEquals(c, SoloBots.ring(c, 0, 1));
        for (int n : new int[]{2, 5, 30})
            for (int i = 0; i < n; i++) {
                Vec3 p = SoloBots.ring(c, i, n);
                assertEquals(64, p.y);
                assertEquals(Math.max(2, n / 3.0), Math.hypot(p.x, p.z), 1e-9);
            }
    }

    private static List<String> suggest(String typed, List<String> keys) {
        return BotSelection.suggest(BotSelection.words(typed), keys, t -> List.of());
    }

    @Test
    void optionNamesCanBeValues() {
        assertTrue(suggest("tag team ", BotSelection.OPTIONS).contains("team"));
        assertTrue(suggest("kit tier 2 ", BotSelection.OPTIONS).contains("tier"));
        assertFalse(suggest("kit tier ", BotSelection.OPTIONS).contains("1"));
        assertTrue(suggest("kit tier 2 tier ", BotSelection.OPTIONS).contains("1"));
        assertFalse(suggest("kit eras null ", BotSelection.OPTIONS).contains("team"));
        assertTrue(suggest("kit eras null default ", BotSelection.OPTIONS).contains("team"));
    }

    /** 生成选项补全（bot spawn / dev spar 共用）：选项后补它的值，写过的选项不再补 */
    @Test
    void selectionSuggestsValuesAfterEachOption() {
        List<String> kit = suggest("kit ", BotSelection.OPTIONS);
        assertTrue(kit.contains("sword") && kit.contains("mctiers"), kit.toString());
        assertFalse(kit.contains(BotSelection.TIER), "only values right after an option: " + kit);
        assertEquals(List.of("0", "1", "2", "3", "4", "5"), suggest("tier ", BotSelection.OPTIONS));
        List<String> next = suggest("player preset:null:soldier kit sword ", BotSelection.OPTIONS);
        assertFalse(next.contains(BotSelection.PLAYER) || next.contains(BotSelection.KIT), next.toString());
        assertTrue(next.contains(BotSelection.TIER), next.toString());
        assertEquals(BotSelection.PLAYER, suggest("", List.of(BotSelection.PLAYER, BotSelection.KIT)).getFirst());
        assertEquals("mctiers:sword.standard", KitRefs.resolve(null, List.of("sword")).id());
    }

    @Test
    void ffaFlagIsZeroArgAndNotRepeatedInSuggestions() {
        assertTrue(BotSelection.OPTIONS.contains(BotSelection.FFA));
        List<String> afterFfa = suggest("kit sword ffa ", BotSelection.OPTIONS);
        assertFalse(afterFfa.contains(BotSelection.FFA), afterFfa.toString());
        assertTrue(afterFfa.contains(BotSelection.TIER), afterFfa.toString());
        assertTrue(afterFfa.contains(BotSelection.TEAM), afterFfa.toString());
    }
}
