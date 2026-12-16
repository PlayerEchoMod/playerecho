package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.ui.PanelFixtures;
import io.github.noncontextual.playerecho.ui.PanelClick;
import io.github.noncontextual.playerecho.ui.PanelSpec;
import io.github.noncontextual.playerecho.ui.StanceFlow;
import io.github.noncontextual.playerecho.ui.StrikePanel;
import io.github.noncontextual.playerecho.army.LeaderOrderSpec;
import io.github.noncontextual.playerecho.brain.core.Ceremony;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 编队的属性页（docs/design/stance_v3.md §7，作者 11-07）：交战姿态 / 移动命令 / 仪态 / 预设 / 即时指令页的格位、仪态三组（装备 · 朝向 · 动作）、
 * 每个子属性进子页、俯仰的档序、说明表齐全
 */
class CeremonyPanelEditTest {
    /** 仪态页前三行放属性，第四行放预设；恢复默认在最后一行（R15）。 */
    @Test void postureGroupsOneEntryPerSubProperty() {
        var l = PanelFixtures.layout(StrikePanel.View.POSTURE);
        assertEquals(List.of(StrikePanel.Control.PS_MAIN, StrikePanel.Control.PS_OFF, StrikePanel.Control.PS_LEFT, StrikePanel.Control.PS_RIGHT, StrikePanel.Control.PS_ARMOR),
                Arrays.asList(l).subList(0, 5), "装备");
        assertEquals(List.of(StrikePanel.Control.PS_FACING, StrikePanel.Control.PS_PITCH), Arrays.asList(l).subList(9, 11), "朝向");
        assertEquals(List.of(StrikePanel.Control.PS_JUMP, StrikePanel.Control.PS_CROUCH), Arrays.asList(l).subList(18, 20), "动作");
        assertEquals(PanelClick.SIZE, l.length, "仪态预设 uses a six-row panel");
        assertEquals(27, StrikePanel.PS_PRESET_ROW, "仪态预设 starts at row four");
        for (int slot = 27; slot < 36; slot++) assertEquals(StrikePanel.Control.PS_PRESET, l[slot]);
        assertEquals(StrikePanel.Control.RESET, l[46], "恢复默认 right of 返回 in the bottom row");
        assertEquals(StrikePanel.Control.BACK, l[45]);
        assertEquals(StrikePanel.Control.STEP, l[53]);
        assertEquals(StanceFlow.POSTURE_FIELDS, StrikePanel.PS_FIELDS.values().stream().toList(), "cell → draft field in page order");
        for (var c : StrikePanel.PS_FIELDS.keySet()) {
            assertNotNull(PanelFixtures.of(c), "tooltip spec for " + c);
            assertEquals(PanelClick.Kind.ENTRY, StrikePanel.kind(c), c + " opens its sub-property page");
        }
    }

    /**
     * 交战姿态页：四个选项 主动 · 被动 · 停火 · 首要目标；移动命令页：坚守原地 · 驻扎 · 跟随 · 巡逻 · 自由活动（作者 11-07 的顺序）；
     * 作者 11-08 晚：单选页没有确认格、没有恢复默认，最后一行只有返回
     */
    @Test void stanceAndMovePagesFollowTheOwnerOrder() {
        var s = PanelFixtures.layout(StrikePanel.View.STANCE);
        LeaderOrderSpec spec = LeaderOrderSpec.get();
        assertEquals(List.of("active", "passive", "ceasefire"), spec.stances.stream().map(LeaderOrderSpec.Option::id).toList());
        assertEquals(List.of("主动交战", "被动交战", "停火"), spec.stances.stream().map(LeaderOrderSpec.Option::label).toList());
        for (int i = 0; i < 3; i++) assertEquals(StrikePanel.Control.ST_OPTION, s[i]);
        assertEquals(3, StrikePanel.ST_PRIMARY_CELL, "首要目标 is the fourth option");
        assertEquals(StrikePanel.Control.ST_PRIMARY, s[StrikePanel.ST_PRIMARY_CELL]);
        assertEquals(StrikePanel.Control.BACK, s[9]);
        for (var v : List.of(StrikePanel.View.STANCE, StrikePanel.View.MOVE, StrikePanel.View.PRESET, StrikePanel.View.INSTANT)) {
            var l = Arrays.asList(PanelFixtures.layout(v));
            assertFalse(l.contains(StrikePanel.Control.STEP) || l.contains(StrikePanel.Control.RESET), v + ": single choice, no confirm / reset cell");
        }
        var m = PanelFixtures.layout(StrikePanel.View.MOVE);
        assertEquals(List.of("stand", "hold", "follow", "patrol", "free"), spec.orders.stream().map(LeaderOrderSpec.Option::id).toList());
        assertEquals(List.of("坚守原地", "驻扎", "跟随我", "巡逻", "自由活动"), spec.orders.stream().map(LeaderOrderSpec.Option::label).toList());
        for (int i = 0; i < 5; i++) assertEquals(StrikePanel.Control.MV_OPTION, m[i]);
        assertEquals(StrikePanel.Control.PRESET_OPT, PanelFixtures.layout(StrikePanel.View.PRESET)[0], "预设：隐身行军");
        assertEquals(StrikePanel.Control.PRESET_OPT, PanelFixtures.layout(StrikePanel.View.PRESET)[1], "预设：恢复战备");
        assertEquals(StrikePanel.Control.SPLASH_OPT, PanelFixtures.layout(StrikePanel.View.INSTANT)[0], "即时指令：喷隐身");
        for (var v : StrikePanel.View.values()) {
            if (v.top() == null) continue;
            for (var c : PanelFixtures.layout(v)) if (c != null) assertNotNull(PanelSpec.table(v).get(c), v + " " + c);
        }
        assertEquals(PanelClick.Kind.OPTION, StrikePanel.kind(StrikePanel.Control.ST_OPTION));
        assertEquals(PanelClick.Kind.ACTION, StrikePanel.kind(StrikePanel.Control.STEP));
    }

    /** 俯仰子页的档：不管 → 平视 → 抬头 15…90 → 低头 90…15（每格 15°），一档一个选项 */
    @Test void pitchOptions() {
        List<Integer> all = Arrays.stream(io.github.noncontextual.playerecho.ui.StrikeOrderPage.PITCHES).boxed().toList();
        assertEquals(List.of(Ceremony.NO_PITCH, 0, 15, 30, 45, 60, 75, 90, -90, -75, -60, -45, -30, -15), all);
        assertEquals(3, PanelClick.rowsFor(all.size()), "14 options: two content rows + navigation");
        assertEquals("低头 30°", Ceremony.pitchLabel(-30));
    }

    /** 左右键互斥：同一草稿里设了一个，另一个回到无，命令只发按着的那个 */
    @Test void keysAreMutuallyExclusive() {
        StanceFlow f = new StanceFlow(StanceFlow.Top.POSTURE, StanceFlow.Draft.defaults("active"));
        f.enter(StanceFlow.Page.SUB, StanceFlow.Field.LEFT);
        f.left(Ceremony.Press.TAP);
        f.done();
        f.enter(StanceFlow.Page.SUB, StanceFlow.Field.RIGHT);
        f.right(Ceremony.Press.HOLD);
        f.done();
        assertEquals(Ceremony.Press.NONE, f.draft().keys.left());
        assertEquals(List.of("right", "hold"), f.draft().keyPairs());
        assertEquals(List.of("右键动作：长按"), f.summary().stream().map(PanelFixtures::text).toList());
    }
}
