package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.ui.PanelFixtures;
import io.github.noncontextual.playerecho.ui.PanelCell;
import io.github.noncontextual.playerecho.ui.PanelFlow;
import io.github.noncontextual.playerecho.ui.PresetDetails;
import io.github.noncontextual.playerecho.ui.StanceFlow;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderDispatcher;
import io.github.noncontextual.playerecho.army.SquadSelectors;
import io.github.noncontextual.playerecho.army.SquadScope;
import io.github.noncontextual.playerecho.brain.core.Ceremony;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 编队属性页的页面跳转（docs/design/stance_v3.md §10，L-103；作者 11-08 晚：单选页点了就往下走、只有多属性设置页有确认格）：
 * 每个流程打开 → 点 → 到哪一页、草稿记了什么、最后一步之前什么都不发，不开服务器钉住（StanceFlow 是面板用的同一个状态机）
 */
class StanceFlowTest {
    private static final SquadScope SQ3 = SquadScope.of(3), SQ2 = SquadScope.of(2);
    private static final UUID A = UUID.fromString("00000000-0000-0000-0000-00000000000a"), B = UUID.fromString("00000000-0000-0000-0000-00000000000b");

    private static List<String> texts(List<PanelCell.Line> lines) {
        return lines.stream().map(PanelFixtures::text).toList();
    }

    private static StanceFlow open(StanceFlow.Top top) {
        return new StanceFlow(top, StanceFlow.Draft.defaults("active"));
    }

    @Test
    void posturePresetKeepsFacingModeButResolvesTargetsAgain() {
        var f = open(StanceFlow.Top.POSTURE);
        f.facePlayer(A, "old");
        var saved = f.posturePreset();
        assertEquals(java.util.Set.of("facing"), saved.keySet());
        assertEquals(java.util.List.of("已保存操作", "水平：朝某玩家", "其余项保持编队原值"),
                texts(PresetDetails.posture(saved,f.draft())));
        assertTrue(f.loadPosturePreset(saved));
        assertNull(f.draft().keys.facePlayer());
        assertFalse(f.ok().ok());
        f.facePlayer(B, "new");
        assertTrue(f.ok().ok());

        var block = open(StanceFlow.Top.POSTURE);
        block.facing(Ceremony.Facing.BLOCK);
        block.faceBlock(1, 2, 3);
        assertTrue(block.loadPosturePreset(block.posturePreset()));
        assertEquals(Ceremony.Facing.BLOCK, block.draft().keys.facing());
        assertNull(block.draft().keys.faceBlock());
    }

    private static LeaderDispatcher.Action only(StanceFlow.Step s) {
        assertEquals(1, s.send().size(), "one command: " + s.send());
        return s.send().getFirst();
    }

    /** 每一步都还没发命令（只有选编队页的最后一步发） */
    private static StanceFlow.Step quiet(StanceFlow.Step s) {
        assertTrue(s.send().isEmpty(), "nothing applied before the last step: " + s.send());
        return s;
    }

    @Test void onlyPostureIsAMultiPropertyPage() {
        for (StanceFlow.Top t : StanceFlow.Top.values()) assertEquals(t != StanceFlow.Top.POSTURE, PanelFixtures.single(t), t.name());
        for (StanceFlow.Top t : List.of(StanceFlow.Top.STANCE, StanceFlow.Top.PRESET, StanceFlow.Top.INSTANT)) {
            StanceFlow f = open(t);
            assertEquals(StanceFlow.Page.TOP, f.page(), t + " opens on its option page (11-08 晚：even with one option)");
            assertFalse(quiet(f.ok()).ok(), t + ": a single-choice page has no confirm cell");
        }
    }

    @Test void stanceOptionGoesStraightToTheSquadPicker() {
        StanceFlow f = open(StanceFlow.Top.STANCE);
        assertEquals(StanceFlow.Page.SQUADS, quiet(f.stance("passive")).to(), "click 被动 → 选编队页");
        assertEquals("passive", f.draft().stance);
        assertEquals("应用到编队", f.finalLabel());
        assertEquals(StanceFlow.Page.TOP, quiet(f.back()).to(), "back from the squad picker = the option page");
        assertEquals("active", f.draft().stance, "back undoes the click");
        assertFalse(f.changed());
        f.stance("ceasefire");
        assertFalse(f.apply(SquadScope.NONE).ok(), "no squad picked");
        StanceFlow.Step s = f.apply(SQ3);
        assertEquals(StanceFlow.Page.MAIN, s.to(), "the last step returns to the main panel");
        var a = only(s);
        assertEquals("stance", a.path());
        assertEquals(List.of("ceasefire"), a.args(), "one thing per flow: no target command");
        assertEquals(SquadSelectors.selector(LeaderArmy.ROOT_KEYED, SQ3), a.selector());
    }

    @Test void stanceBackFromTheTopPageLeavesTheFlow() {
        assertEquals(StanceFlow.Page.MAIN, open(StanceFlow.Top.STANCE).back().to(), "back on the top page = main panel");
    }

    @Test void primaryTargetsMultiSelectThenSquads() {
        StanceFlow f = open(StanceFlow.Top.STANCE);
        assertEquals(StanceFlow.Page.PRIMARY, quiet(f.enter(StanceFlow.Page.PRIMARY)).to());
        f.primary(A, "alice");
        assertEquals(StanceFlow.Page.TOP, f.back().to(), "back = discard the ticks");
        assertTrue(f.draft().primary.isEmpty());
        assertFalse(f.changed());
        f.enter(StanceFlow.Page.PRIMARY);
        f.primary(A, "alice");
        f.primary(B, "bob");
        f.primary(A, "alice");
        f.primary(A, "alice");
        assertEquals(StanceFlow.Page.PRIMARY, f.page(), "ticking stays on the heads page");
        assertEquals(StanceFlow.Page.SQUADS, quiet(f.ok()).to(), "下一步：选编队");
        assertEquals(StanceFlow.Page.PRIMARY, f.back().to(), "back from the picker keeps the ticks");
        assertEquals(Map.of(B, "bob", A, "alice"), f.draft().primary);
        f.ok();
        var a = only(f.apply(SQ3));
        assertEquals("target", a.path());
        assertEquals(List.of("set", B.toString(), A.toString()), a.args(), "multi-select, in the order ticked; the stance itself is not sent");
        // 清空 / 一个都没勾 = target clear
        StanceFlow g = new StanceFlow(StanceFlow.Top.STANCE, new StanceFlow.Draft("passive", Map.of(A, "alice"), "follow", null, Ceremony.Equip.DEFAULT, Ceremony.DEFAULT));
        g.enter(StanceFlow.Page.PRIMARY);
        assertEquals(Map.of(A, "alice"), g.draft().primary, "the heads page opens with the real targets ticked");
        g.primaryClear();
        g.ok();
        assertEquals(List.of("clear"), only(g.apply(SQ3)).args());
    }

    @Test void moveStandGoesStraightToTheSquadPicker() {
        StanceFlow f = open(StanceFlow.Top.MOVE);
        assertEquals(StanceFlow.Page.SQUADS, quiet(f.area(0)).to(), "坚守原地 → 选编队页");
        assertEquals("应用到编队", f.finalLabel());
        var a = only(f.apply(SQ3));
        assertEquals("order", a.path());
        assertEquals(List.of("area", "0"), a.args(), "坚守原地：squads only, no destination");
    }

    @Test void followPicksWhoThenSquads() {
        StanceFlow g = open(StanceFlow.Top.MOVE);
        assertEquals(StanceFlow.Page.FOLLOW, quiet(g.enter(StanceFlow.Page.FOLLOW)).to(), "跟随 opens 跟谁");
        assertEquals(StanceFlow.Page.FOLLOW_SQUAD, quiet(g.enter(StanceFlow.Page.FOLLOW_SQUAD)).to(), "某个编队 → squad page");
        assertFalse(g.changed(), "nothing recorded yet");
        assertEquals(StanceFlow.Page.SQUADS, quiet(g.followSquad(5)).to(), "click a squad → 选编队页");
        assertEquals("跟随首领 → 跟随第 5 队", PanelFixtures.change(g, StanceFlow.Field.MOVE));
        assertFalse(g.apply(SquadScope.of(5)).ok(), "a squad cannot follow itself");
        assertEquals(StanceFlow.Page.FOLLOW_SQUAD, g.back().to(), "back from the picker = the squad page");
        assertEquals(StanceFlow.Page.FOLLOW, g.back().to());
        assertEquals(StanceFlow.Page.TOP, g.back().to());
        assertFalse(g.changed(), "backing out undoes the pick");
        g.enter(StanceFlow.Page.FOLLOW);
        g.enter(StanceFlow.Page.FOLLOW_SQUAD);
        g.followSquad(5);
        assertEquals(List.of("follow", "5"), only(g.apply(SQ2)).args());

        StanceFlow h = open(StanceFlow.Top.MOVE);
        h.enter(StanceFlow.Page.FOLLOW);
        assertEquals(StanceFlow.Page.FOLLOW_PLAYER, h.enter(StanceFlow.Page.FOLLOW_PLAYER).to(), "某个玩家 → heads");
        assertEquals(StanceFlow.Page.SQUADS, quiet(h.followPlayer(A, "alice")).to());
        assertEquals(List.of("follow", "player", "alice"), only(h.apply(SQ2)).args());

        StanceFlow k = open(StanceFlow.Top.MOVE);
        k.enter(StanceFlow.Page.FOLLOW);
        assertEquals(StanceFlow.Page.SQUADS, quiet(k.followLeader()).to(), "首领 → 选编队页");
        assertEquals(List.of("follow"), only(k.apply(SQ2)).args(), "跟随首领 = order follow");

        StanceFlow r = new StanceFlow(StanceFlow.Top.MOVE, open(StanceFlow.Top.MOVE).base, StanceFlow.Page.FOLLOW);
        r.enter(StanceFlow.Page.FOLLOW_RADIUS);
        assertEquals(StanceFlow.Page.FOLLOW, quiet(r.followRadius(16)).to(), "半径选完回跟谁页");
        r.enter(StanceFlow.Page.FOLLOW_PLAYER);
        r.followPlayer(A, "alice");
        assertEquals(List.of("follow", "player", "alice", "radius", "16"), only(r.apply(SQ2)).args());
    }

    @Test void moveWorldCommandsPickSquadsThenCloseIntoTheWorld() {
        for (String id : List.of("hold", "free", "patrol")) {
            StanceFlow f = open(StanceFlow.Top.MOVE);
            assertEquals(StanceFlow.Page.SQUADS, quiet(switch (id) { case "hold" -> f.area(4); case "free" -> f.area(16); default -> f.patrol(16); }).to(), id + " → 选编队页");
            boolean route = id.equals("patrol");
            assertEquals(route ? PanelFlow.NEXT_ROUTE : PanelFlow.NEXT_DEST, f.finalLabel(), id + " is a 下一步 into the world");
            StanceFlow.Step s = f.apply(SQ3);
            assertEquals(StanceFlow.Page.WORLD, s.to());
            assertTrue(s.send().isEmpty(), "the command goes out when the point / route is picked");
            assertEquals(route ? "route" : "pos", s.pick());
            assertEquals(id, s.order());
            assertTrue(PanelFixtures.change(f, StanceFlow.Field.MOVE).endsWith("，半径 " + (id.equals("hold") ? 4 : 16) + " 格"), id + " keeps its radius");
        }
    }

    @Test void postureSubPropertiesRecordAndReturn() {
        StanceFlow f = open(StanceFlow.Top.POSTURE);
        assertEquals(StanceFlow.Page.SUB, f.enter(StanceFlow.Page.SUB, StanceFlow.Field.MAIN).to());
        assertEquals(StanceFlow.Field.MAIN, f.field());
        f.main(Ceremony.Hold.SWORD);
        assertEquals(StanceFlow.Page.TOP, quiet(f.done()).to(), "click an option = record it and return to 仪态");
        assertEquals(Ceremony.Hold.SWORD, f.draft().equip.main());
        f.enter(StanceFlow.Page.SUB, StanceFlow.Field.OFF);
        assertEquals(StanceFlow.Page.TOP, f.back().to());
        assertFalse(f.draft().touched.contains(StanceFlow.Field.OFF), "back = not recorded");
        f.enter(StanceFlow.Page.SUB, StanceFlow.Field.LEFT);
        f.left(Ceremony.Press.HOLD);
        f.done();
        f.enter(StanceFlow.Page.SUB, StanceFlow.Field.RIGHT);
        f.right(Ceremony.Press.HOLD);
        f.done();
        assertEquals(Ceremony.Press.NONE, f.draft().keys.left(), "left and right keys are mutually exclusive");
        f.enter(StanceFlow.Page.SUB, StanceFlow.Field.FACING);
        assertEquals(StanceFlow.Page.FACING_PLAYER, f.enter(StanceFlow.Page.FACING_PLAYER).to(), "朝某玩家 → heads");
        assertEquals(StanceFlow.Page.SUB, f.back().to(), "back from the heads = the 水平 page");
        f.enter(StanceFlow.Page.FACING_PLAYER);
        f.facePlayer(A, "alice");
        assertEquals(StanceFlow.Page.TOP, f.done().to(), "a head records and returns straight to 仪态");
        assertNull(f.field());
        f.enter(StanceFlow.Page.SUB, StanceFlow.Field.PITCH);
        f.pitch(-30);
        f.done();
        assertEquals(StanceFlow.Page.SQUADS, quiet(f.ok()).to(), "仪态 keeps 下一步：选编队");
        assertEquals(StanceFlow.Page.TOP, f.back().to());
        assertEquals(-30, f.draft().keys.pitch(), "the 仪态 draft survives going back from the picker");
        f.ok();
        var a = only(f.apply(SQ3));
        assertEquals("ceremony", a.path());
        assertEquals(List.of("posture", SquadSelectors.squadsToken(SQ3), "main", "sword", "right", "hold", "facing", "player", "facePlayer", A.toString(),
                "facePlayerName", "alice", "pitch", "-30"), a.args(), "one ceremony posture with only the changed sub-properties, in page order");
    }

    @Test void postureNextIsGreyedWithoutChanges() {
        StanceFlow f = open(StanceFlow.Top.POSTURE);
        assertFalse(f.ok().ok());
        assertEquals(StanceFlow.Page.TOP, f.page());
    }

    @Test void postureFacingBlockNeedsTheCrosshairAtApply() {
        StanceFlow f = open(StanceFlow.Top.POSTURE);
        f.enter(StanceFlow.Page.SUB, StanceFlow.Field.FACING);
        f.facing(Ceremony.Facing.BLOCK);
        f.done();
        f.ok();
        assertFalse(f.apply(SQ3).ok(), "朝指针方块 without a block under the crosshair stays on the squad picker");
        f.faceBlock(1, 64, -2);
        assertEquals(List.of("posture", SquadSelectors.squadsToken(SQ3), "facing", "block", "faceBlock", "1,64,-2"), only(f.apply(SQ3)).args());
    }

    @Test void postureResetTouchesEveryField() {
        StanceFlow f = new StanceFlow(StanceFlow.Top.POSTURE, new StanceFlow.Draft("active", Map.of(), "follow", null,
                new Ceremony.Equip(true, Ceremony.Hold.BOW, Ceremony.Hold.SHIELD), Ceremony.DEFAULT.withRight(Ceremony.Press.HOLD).withCrouch(Ceremony.Crouch.TAP)));
        f.reset();
        f.ok();
        var args = only(f.apply(SQ3)).args();
        assertEquals(List.of("posture", SquadSelectors.squadsToken(SQ3), "main", "default", "off", "default", "left", "none", "right", "none", "armor", "on",
                "facing", "default", "pitch", "default", "jump", "default", "crouch", "default",
                "formation", "keep", "spacing", "2", "columns", "0"), args);
    }

    /** 作者 11-08 晚：预设 / 即时指令即使只有一个选项也出列表页，点选项 → 选编队页 */
    @Test void presetAndInstantListThenSquads() {
        StanceFlow p = open(StanceFlow.Top.PRESET);
        assertNull(p.draft().preset);
        assertEquals(StanceFlow.Page.SQUADS, quiet(p.preset(StanceFlow.Preset.STEALTH)).to(), "隐身行军 opens squad selection");
        assertEquals("应用到编队", p.finalLabel());
        assertEquals(List.of("action", "stealth", SquadSelectors.squadsToken(SQ3)), only(p.apply(SQ3)).args());
        assertEquals(StanceFlow.Page.TOP, p.back().to());
        assertNull(p.draft().preset);
        assertEquals(StanceFlow.Page.SQUADS, quiet(p.preset(StanceFlow.Preset.READY)).to());
        assertEquals(List.of("预设：恢复战备", "盔甲：穿", "主手：照常", "副手：照常"), texts(p.summary()));
        assertEquals(List.of("posture", SquadSelectors.squadsToken(SQ3), "armor", "on", "main", "default", "off", "default"), only(p.apply(SQ3)).args());

        StanceFlow i = open(StanceFlow.Top.INSTANT);
        assertEquals(StanceFlow.Page.SQUADS, quiet(i.instant()).to(), "click 喷隐身 → 选编队页");
        assertEquals("执行", i.finalLabel(), "即时指令 runs once: the last step says 执行");
        assertEquals(StanceFlow.Page.TOP, i.back().to(), "back from the picker = the list page");
        assertFalse(i.draft().instant);
        assertEquals(StanceFlow.Page.MAIN, i.back().to());
        StanceFlow j = open(StanceFlow.Top.INSTANT);
        j.instant();
        StanceFlow.Step s = j.apply(SQ3);
        assertEquals(StanceFlow.Page.MAIN, s.to());
        assertEquals(List.of("action", "splash", SquadSelectors.squadsToken(SQ3)), only(s).args());
    }

    @Test void openingReadsTheRealStateOfTheRememberedSquad() {
        StanceFlow.Draft base = new StanceFlow.Draft("ceasefire", Map.of(A, "alice"), "patrol", null, new Ceremony.Equip(false, Ceremony.Hold.SWORD, Ceremony.Hold.DEFAULT),
                Ceremony.DEFAULT.withFacing(Ceremony.Facing.LEADER));
        StanceFlow f = new StanceFlow(StanceFlow.Top.POSTURE, base);
        assertEquals("剑", f.draft().value(StanceFlow.Field.MAIN));
        assertEquals("朝首领", f.draft().value(StanceFlow.Field.FACING));
        assertNull(PanelFixtures.change(f, StanceFlow.Field.MAIN), "unchanged rows have no 原值 → 新值");
        assertFalse(f.changed());
        f.enter(StanceFlow.Page.SUB, StanceFlow.Field.MAIN);
        f.main(Ceremony.Hold.BOW);
        f.done();
        assertEquals("剑 → 弓", PanelFixtures.change(f, StanceFlow.Field.MAIN));
        assertEquals("剑", f.base.value(StanceFlow.Field.MAIN), "the base stays the real state");
        assertEquals(List.of("主手物品：弓"), texts(f.summary()));
    }

    @Test void fieldsBelongToTheirAxisPage() {
        assertEquals(java.util.EnumSet.of(StanceFlow.Field.STANCE, StanceFlow.Field.PRIMARY), StanceFlow.Top.STANCE.fields());
        assertEquals(java.util.EnumSet.of(StanceFlow.Field.MOVE), StanceFlow.Top.MOVE.fields());
        assertEquals(12, StanceFlow.Top.POSTURE.fields().size());
        assertEquals(List.of("主手物品", "副手物品", "左键动作", "右键动作", "盔甲", "水平", "俯仰", "跳", "蹲", "仪态阵型", "站位间距", "每排人数"),
                StanceFlow.POSTURE_FIELDS.stream().map(x -> x.label).toList(), "仪态 groups: 装备 · 朝向 · 动作 (owner 11-07)");
    }
}
