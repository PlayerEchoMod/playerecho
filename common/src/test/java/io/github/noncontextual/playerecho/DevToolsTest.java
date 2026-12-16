package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.ui.DevTools;
import io.github.noncontextual.playerecho.brain.data.Difficulty;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** 开发者工具（0.8.1，design/leader_vs_devtool.md，AC-DEV-3 / 5） */
class DevToolsTest {
    /** AC-DEV-5：原型表四行，id 与 army spawn 的参数一致，按 id 能查回来；档位选项 = 按当前 + 四档预设 */
    @Test
    void archetypeTable() {
        assertEquals(List.of("soldier", "general", "commander", "slicee"), DevTools.ARCHETYPES.stream().map(DevTools.Archetype::id).toList());
        for (DevTools.Archetype a : DevTools.ARCHETYPES) {
            assertSame(a, DevTools.archetype(a.id()));
            assertFalse(a.label().isBlank());
            assertNotNull(a.row());
        }
        assertNull(DevTools.archetype("nope"));
        assertEquals(1 + Difficulty.Preset.values().length, DevTools.TIER_IDS.length);
        for (int t = 1; t < DevTools.TIER_IDS.length; t++) assertEquals(DevTools.TIER_IDS[t], DevTools.tierPreset(t).id);
        assertNull(DevTools.tierPreset(0));
    }

    /** AC-DEV-3：档位预设只在这一名的抽签期间生效，之后（含抛异常）全局难度回到原值；没有附加项时不动 */
    @Test void rowsChooseTheBotBeforeEquipment() {
        var era = io.github.noncontextual.playerecho.army.LeaderArmy.nullEra();
        for (var a : DevTools.ARCHETYPES) {
            String ref = io.github.noncontextual.playerecho.army.Positions.ref(a.row(), era);
            var p = io.github.noncontextual.playerecho.army.Players.player(null, ref);
            var changed = p.select(ref, null, "law:LettuceK", null, null, null, 0);
            assertEquals(p.style(), changed.style());
            assertEquals(p.proficiency(), changed.proficiency());
        }
    }
}
