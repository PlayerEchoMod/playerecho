package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.ui.PanelFixtures;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.ui.ActiveTargets;
import io.github.noncontextual.playerecho.ui.KitPanel;
import io.github.noncontextual.playerecho.ui.LeaderChoices;
import io.github.noncontextual.playerecho.ui.MobOrbitalPanel;
import io.github.noncontextual.playerecho.ui.PanelClick;
import io.github.noncontextual.playerecho.ui.PanelTitle;
import io.github.noncontextual.playerecho.ui.SpecialItemsPanel;
import io.github.noncontextual.playerecho.ui.SquadPanel;
import io.github.noncontextual.playerecho.ui.StanceFlow;
import io.github.noncontextual.playerecho.ui.StrikePanel;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.Squad;
import io.github.noncontextual.playerecho.unit.UnitRank;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import net.minecraft.world.inventory.ClickType;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 箱子面板守则（design/panel_rules.md，作者 11-07）的排版与点法：6 行大箱子、编队属性页按内容定行数（守则 10 的例外，stance_v3 §7）、
 * 返回 = 最后一行第一格、翻页 = 最后一行中间两格、确认 = 最后一行最后一格（守则 7）、主面板布局（stance_v3 §7）、一套点法（守则 2，PanelClick）、兵种顺序
 */
class PanelLayoutTest {
    private static List<String> titles() {
        List<String> out = new java.util.ArrayList<>();
        for (var f : PanelTitle.class.getDeclaredFields())
            if (java.lang.reflect.Modifier.isStatic(f.getModifiers()) && f.getType() == String.class)
                try {
                    f.setAccessible(true);
                    out.add((String) f.get(null));
                } catch (IllegalAccessException e) {
                    throw new IllegalStateException(e);
                }
        return out;
    }

    /** R16（作者 11-08）：标题只写这一页做的操作；做什么、对谁写在确认格的说明里 */
    @Test void squadTitlesNameOnlyTheOperation() {
        SquadPanel.Ui u = new SquadPanel.Ui();
        assertEquals("管理编队", SquadPanel.title(SquadPanel.View.ASSIGN, SquadPanel.Mode.BROWSE, u));
        u.mover = "gt_a";
        assertEquals("换队", SquadPanel.title(SquadPanel.View.ASSIGN, SquadPanel.Mode.MOVE, u), "no bot name in the title");
        assertEquals("选择编队", SquadPanel.title(SquadPanel.View.ASSIGN, SquadPanel.Mode.PICK, u));
        for (String action : List.of("交战姿态", "移动命令", "仪态", "预设", "即时指令", "送回待命区", "遣散", "隐身投送", "地狱门出兵", "搭路方块")) {
            u.pending = new SquadPanel.Pending("stance3", "", action);
            assertEquals("选择编队", SquadPanel.title(SquadPanel.View.ASSIGN, SquadPanel.Mode.PICK, u), action + ": no task / （未确认） in the title");
        }
        u.pending = new SquadPanel.Pending("pearl", "", "绑定珍珠投送竿");
        assertEquals("绑定编队", SquadPanel.title(SquadPanel.View.ASSIGN, SquadPanel.Mode.PICK, u));
        assertEquals("合并编队", SquadPanel.title(SquadPanel.View.ASSIGN, SquadPanel.Mode.MERGE, u));
        u.squad = 7;
        assertEquals("管理编队成员", SquadPanel.title(SquadPanel.View.MEMBERS, SquadPanel.Mode.BROWSE, u), "no squad number in the title");
        assertTrue(Arrays.stream(SquadPanel.Mode.values()).noneMatch(m -> m.name().equals("FOLLOW")), "跟谁 is a sub-property page of 移动命令 now (stance_v3 §10)");
        // 选编队页最后一格写真行为（stance_v3 §10）；没给 =「应用到编队」
        assertEquals("应用到编队", SquadPanel.action(new SquadPanel.Pending("block", "", "搭路方块")));
        assertEquals("执行", SquadPanel.action(new SquadPanel.Pending("stance3", "instant", "即时指令", x -> {}, null, "执行")));
    }

    private static int at(StrikePanel.Control[] l, StrikePanel.Control c) {
        int found = -1;
        for (int i = 0; i < l.length; i++)
            if (l[i] == c) {
                assertEquals(-1, found, c + " placed twice");
                found = i;
            }
        assertTrue(found >= 0, c + " not placed");
        return found;
    }

    private static void contiguous(String what, int... cells) {
        for (int i = 1; i < cells.length; i++) assertEquals(cells[i - 1] + 1, cells[i], what + " not in order / contiguous: " + Arrays.toString(cells));
    }

    @Test void noAutomaticRevealDurationControl() {
        assertTrue(Arrays.stream(StrikePanel.Control.values()).noneMatch(c -> c.name().equals("STEALTH_DELAY")));
    }

    /** 随身门 12-10 下线：第三行只剩关门顺序与关门间隔 */
    @Test void closeRowHasNoCarryGate() {
        StrikePanel.Control[] layout = PanelFixtures.layout(StrikePanel.View.PORTAL);
        assertEquals(2, at(layout, StrikePanel.Control.CLOSE_ORDER) / 9);
        assertEquals(2, at(layout, StrikePanel.Control.CLOSE_INTERVAL) / 9);
        assertTrue(java.util.Arrays.stream(StrikePanel.Control.values()).noneMatch(c -> c.name().equals("CARRY_GATE")));
    }

    /**
     * 守则 10（作者 11-07「最好全都用大箱子」）：6 行大箱子；例外（stance_v3 §7，作者 11-07「自适应箱子行数，不然会比较难看」）：编队的属性页与它们的子属性 / 确认页
     * 按内容定行数 = 内容行 + 1 行导航；主面板、选编队页、kit 列表、长列表照旧 6 行
     */
    @Test void rowsAreLargeChestsExceptTheAdaptiveSquadPages() {
        for (StrikePanel.View v : StrikePanel.View.values()) {
            StrikePanel.Control[] l = PanelFixtures.layout(v);
            assertEquals(v.rows * 9, l.length, v + " layout size");
            if (v.top() == null) {
                assertEquals(6, v.rows, v + " is a large chest");
                continue;
            }
            int lastContent = -1;
            for (int i = 0; i < v.back(); i++) if (l[i] != null) lastContent = i / 9;
            if (v != StrikePanel.View.POSTURE) assertEquals(lastContent + 2, v.rows, v + ": content rows + 1 navigation row");
            assertTrue(v.rows <= 6);
        }
        assertEquals(2, StrikePanel.View.STANCE.rows, "交战姿态页 2 行 (stance_v3 §8.9)");
        assertEquals(2, StrikePanel.View.MOVE.rows);
        assertEquals(6, StrikePanel.View.POSTURE.rows, "仪态 preset gallery keeps navigation on row six");
        for (int slot = 27; slot < 36; slot++) assertEquals(StrikePanel.Control.PS_PRESET, PanelFixtures.layout(StrikePanel.View.POSTURE)[slot]);
        assertEquals(2, StrikePanel.View.PRESET.rows);
        assertEquals(2, StrikePanel.View.INSTANT.rows);
        for (SquadPanel.View v : SquadPanel.View.values()) assertEquals(6, v.rows, v + " rows");
        assertEquals(6, PanelClick.ROWS);
        assertEquals(54, PanelClick.SIZE);
        // 子属性页：内容行 + 1；放不下 5 行时 6 行翻页
        assertEquals(2, PanelClick.rowsFor(0));
        assertEquals(2, PanelClick.rowsFor(3));
        assertEquals(2, PanelClick.rowsFor(9));
        assertEquals(3, PanelClick.rowsFor(10));
        assertEquals(4, PanelClick.rowsFor(21), "主手物品：21 kinds -> 3 rows + navigation");
        assertEquals(6, PanelClick.rowsFor(45));
        assertEquals(6, PanelClick.rowsFor(46), "overflow pages at 6 rows");
        for (int rows = 1; rows <= 6; rows++) {
            assertEquals((rows - 1) * 9, PanelClick.back(rows), "back = last row first cell");
            assertEquals(rows * 9 - 1, PanelClick.confirm(rows), "confirm = last row last cell");
        }
    }

    /** 守则 7：返回 = 最后一行第一格（顶层页没有），确认 = 最后一行最后一格，翻页 = 最后一行中间两格 */
    @Test void navigationSlotsAreFixed() {
        assertEquals(45, PanelClick.BACK);
        assertEquals(53, PanelClick.CONFIRM);
        assertEquals(48, PanelClick.PREV);
        assertEquals(50, PanelClick.NEXT);
        for (StrikePanel.View v : StrikePanel.View.values()) {
            StrikePanel.Control[] l = PanelFixtures.layout(v);
            if (v == StrikePanel.View.MAIN || v == StrikePanel.View.DEV) {
                assertFalse(Arrays.asList(l).contains(StrikePanel.Control.BACK), v + " is a top page: no back");
                continue;
            }
            assertEquals(v.back(), at(l, StrikePanel.Control.BACK), v + " back");
        }
        StrikePanel.Control[] confirms = {StrikePanel.Control.GATE_RUN, StrikePanel.Control.STAGE_RUN, StrikePanel.Control.DEPLOY_RUN, StrikePanel.Control.CANNON_FIRE, StrikePanel.Control.TNT_FIRE};
        StrikePanel.View[] features = {StrikePanel.View.PORTAL, StrikePanel.View.ARMY, StrikePanel.View.DEPLOYMENT, StrikePanel.View.CANNON, StrikePanel.View.TNT};
        for (int i = 0; i < features.length; i++) {
            assertTrue(features[i].feature(), features[i] + " is a settings + confirm page");
            assertFalse(features[i].screenTitle().contains("（未确认）"), "R16: " + features[i]);
            assertEquals(53, at(PanelFixtures.layout(features[i]), confirms[i]), features[i] + " confirm");
            assertNotNull(PanelFixtures.layout(features[i])[0], features[i] + ": content starts on the first row, no leading empty row (owner 11-08 evening)");
        }
        // 编队的属性页：只有仪态是多属性设置页，确认格 =「下一步：选编队」在最后一行最后一格；其余单选、没有确认格（作者 11-08 晚）
        for (StrikePanel.View v : StrikePanel.View.values()) {
            if (v.top() == null) continue;
            assertTrue(v.feature(), v + " is a flow page");
            assertFalse(v.screenTitle().contains("（未确认）"), "R16: " + v);
            if (v == StrikePanel.View.POSTURE) assertEquals(v.confirm(), at(PanelFixtures.layout(v), StrikePanel.Control.STEP), v + " 下一步 at the last cell");
            else assertNull(PanelFixtures.layout(v)[v.confirm()], v + ": no confirm cell");
            assertNotNull(PanelFixtures.layout(v)[0], v + ": content starts on the first row");
            assertEquals(v, StrikePanel.View.of(v.top()));
            assertEquals(v.top().label, v.title);
        }
        for (StrikePanel.View v : StrikePanel.View.values())
            if (!Arrays.asList(features).contains(v) && v.top() == null) assertFalse(v.feature(), v + " is a settings page");
        assertTrue(Arrays.stream(StrikePanel.View.values()).noneMatch(v -> v.name().equals("TARGETS") || v.name().equals("ACTIONS")),
                "攻击目标 page -> 交战姿态 · 首要目标, 动作 page -> 即时指令 (stance_v3 §7)");

        assertEquals(45, SquadPanel.BACK6);
        assertEquals(53, SquadPanel.CONFIRM);
        assertEquals(48, SquadPanel.PREV);
        assertEquals(50, SquadPanel.NEXT);
        assertEquals(48, KitPanel.PREV);
        assertEquals(50, KitPanel.NEXT);
        assertEquals(45, SpecialItemsPanel.BACK);
    }

    /** 主面板第 1 行排列生成、出兵、送回待命区、遣散、编队和信息。 */
    @Test void mainPanelLayoutMatchesTheOwnerGrid() {
        var m = PanelFixtures.layout(StrikePanel.View.MAIN);
        StrikePanel.Control[] row1 = {StrikePanel.Control.STAGE, StrikePanel.Control.DEPLOY, StrikePanel.Control.RETURN_STAGE, StrikePanel.Control.WITHDRAW,
                null, null, null, StrikePanel.Control.SQUADS, StrikePanel.Control.STATUS};
        // 作者 11-12「tnt 矿车排在地狱门右边好了」：地狱门 · TNT 矿车轰炸 · 生物轨道炮 · 凋零轨道炮 · 滞留图腾
        StrikePanel.Control[] row2 = {StrikePanel.Control.GATE, StrikePanel.Control.TNT, StrikePanel.Control.MOB_ORBITAL, StrikePanel.Control.CANNON,
                StrikePanel.Control.TOTEM_RECALL, null, null, null, null};
        StrikePanel.Control[] row3 = {null, null, null, null, null, null, null, null, null};
        StrikePanel.Control[] row4 = {StrikePanel.Control.STANCE, StrikePanel.Control.POSTURE, StrikePanel.Control.INSTANT, StrikePanel.Control.PRESET, null, null, null, null, null};
        StrikePanel.Control[] row5 = {StrikePanel.Control.MOVE_STAND, StrikePanel.Control.MOVE_HOLD, StrikePanel.Control.MOVE_FOLLOW, StrikePanel.Control.MOVE_PATROL, StrikePanel.Control.MOVE_FREE, null, null, null, null};
        StrikePanel.Control[] row6 = {StrikePanel.Control.ENGAGE, StrikePanel.Control.BLOCKS, StrikePanel.Control.ARMY_TERRAIN, null, null, null, null, null, StrikePanel.Control.PATROL_PARTICLES};
        StrikePanel.Control[][] rows = {row1, row2, row3, row4, row5, row6};
        for (int r = 0; r < 6; r++) assertArrayEquals(rows[r], Arrays.copyOfRange(m, r * 9, r * 9 + 9), "main row " + (r + 1));
        assertEquals(StrikePanel.STANCE_CELL, at(m, StrikePanel.Control.STANCE));
        assertEquals(36, at(m, StrikePanel.Control.MOVE_STAND));
        // 光效、死亡音效、计分板队伍搬进开发者面板（panel_tidy_1115 #10、#12）
        var dev = Arrays.asList(PanelFixtures.layout(StrikePanel.View.DEV));
        for (var c : List.of(StrikePanel.Control.SPOKE, StrikePanel.Control.SOUND, StrikePanel.Control.LEADER, StrikePanel.Control.DEV_RECALL)) {
            assertFalse(Arrays.asList(m).contains(c), c + " left the main panel");
            assertTrue(dev.contains(c), c + " is on the dev panel");
        }
        assertFalse(Arrays.asList(m).contains(StrikePanel.Control.MOVE));
        assertEquals(StrikePanel.POSTURE_CELL, at(m, StrikePanel.Control.POSTURE));
        assertEquals(StrikePanel.PRESET_CELL, at(m, StrikePanel.Control.PRESET));
        assertEquals(StrikePanel.INSTANT_CELL, at(m, StrikePanel.Control.INSTANT));
        assertEquals(StrikePanel.ENGAGE_CELL, at(m, StrikePanel.Control.ENGAGE));
        assertEquals(StrikePanel.BLOCKS_CELL, at(m, StrikePanel.Control.BLOCKS));
        assertEquals(StrikePanel.TERRAIN_CELL, at(m, StrikePanel.Control.ARMY_TERRAIN));
        assertEquals(StrikePanel.CANNON_CELL, at(m, StrikePanel.Control.CANNON));
        assertEquals(StrikePanel.CANNON_CELL + 1, at(m, StrikePanel.Control.TOTEM_RECALL));
        assertEquals(StrikePanel.GATE_CELL + 1, at(m, StrikePanel.Control.TNT));
        assertEquals(StrikePanel.MOB_ORBITAL_CELL, at(m, StrikePanel.Control.MOB_ORBITAL));
        assertEquals(StrikePanel.SQUADS_CELL, at(m, StrikePanel.Control.SQUADS));
        for (String gone : List.of("FOLLOW", "HOLD_PICK", "FREE_PICK", "PATROL", "ATTACK_PICK", "ACTIONS"))
            assertTrue(Arrays.stream(StrikePanel.Control.values()).noneMatch(c -> c.name().equals(gone)), gone + " merged into 移动命令 / 交战姿态 / 即时指令");
        assertEquals("凋零轨道炮", StrikePanel.View.CANNON.title, "owner 11-07 name");
        assertEquals("地狱门", StrikePanel.View.PORTAL.title, "传送门设置 merged into the 地狱门 page");
    }

    /** 守则 2：一套点法 */
    @Test void oneClickScheme() {
        var P = ClickType.PICKUP;
        var Q = ClickType.QUICK_MOVE;
        var S = ClickType.SWAP;
        // kit 格（R4′，作者 11-08 回到 0.8.9）：左键领取、右键编辑背包、Shift + 右键编辑末影箱
        assertFalse(PanelClick.of(PanelClick.Kind.EDITABLE, 0, P, false).right());
        assertTrue(PanelClick.of(PanelClick.Kind.EDITABLE, 1, P, false).right());
        assertFalse(PanelClick.of(PanelClick.Kind.EDITABLE, 1, P, false).shift());
        assertTrue(PanelClick.of(PanelClick.Kind.EDITABLE, 1, Q, false).shift(), "shift-right = ender chest");
        for (PanelClick.Kind k : new PanelClick.Kind[]{PanelClick.Kind.ACTION, PanelClick.Kind.ENTRY, PanelClick.Kind.OPTION, PanelClick.Kind.INFO}) {
            assertNull(PanelClick.of(k, 1, P, false), k + ": right does nothing (owner)");
            assertNull(PanelClick.of(k, 1, Q, false), k + ": shift-right does nothing");
            assertNotNull(PanelClick.of(k, 0, P, false), k + ": left");
            assertNotNull(PanelClick.of(k, 0, Q, false), k + ": shift-left = left");
            assertNull(PanelClick.of(k, 2, S, false), k + ": number keys do nothing");
        }
        assertEquals(-1, PanelClick.of(PanelClick.Kind.STATE, 1, P, false).dir(), "state: right = previous value");
        assertEquals(1, PanelClick.of(PanelClick.Kind.STATE, 0, P, false).dir());
        assertEquals(-1, PanelClick.of(PanelClick.Kind.COUNT, 1, P, false).step(), "count: right −1");
        assertEquals(10, PanelClick.of(PanelClick.Kind.COUNT, 0, Q, false).step(), "count: shift ±10");
        assertEquals(-10, PanelClick.of(PanelClick.Kind.COUNT, 1, P, true).step(), "sneaking counts as shift");
        assertNull(PanelClick.of(PanelClick.Kind.COUNT, 2, S, false), "number keys only on headcount cells");
        assertEquals(300, PanelClick.of(PanelClick.Kind.HEADCOUNT, 2, S, false).key(), "key 3 = 300 (owner 11-07)");
        assertNull(PanelClick.of(PanelClick.Kind.HEADCOUNT, 7, S, false), "only keys 1–7");
        assertNull(PanelClick.of(PanelClick.Kind.STATE, 0, ClickType.PICKUP_ALL, false));
        assertEquals(List.of("▶ 左键点击 - 下一个", "▶ 右键点击 - 上一个"), PanelFixtures.cycle());
        assertEquals(List.of("▶ 左键点击 - 打开"), PanelFixtures.hints(PanelClick.Kind.ENTRY, "打开", "x"));
        assertEquals(List.of("▶ 左键点击 - 选编队", "▶ 右键点击 - 编辑参数"), PanelFixtures.hints(PanelClick.Kind.EDITABLE, "选编队", "编辑参数"));
        for (var control : StrikePanel.MOVEMENT_CONTROLS) assertEquals(PanelClick.Kind.ENTRY, StrikePanel.kind(control));
        assertEquals(PanelClick.Kind.ENTRY, StrikePanel.kind(StrikePanel.Control.BLOCKS));
        assertEquals(PanelClick.Kind.ENTRY, StrikePanel.kind(StrikePanel.Control.TOTEM_RECALL));
        for (StrikePanel.Control c : StrikePanel.COUNT_CELLS) assertEquals(PanelClick.Kind.HEADCOUNT, StrikePanel.kind(c), c + " takes number keys");
        assertEquals(PanelClick.Kind.STATE, StrikePanel.kind(StrikePanel.Control.SPOKE));
        assertEquals(PanelClick.Kind.ENTRY, StrikePanel.kind(StrikePanel.Control.ARMY_TERRAIN), "地形破坏 is a per-squad flow since 11-08, not a state toggle");
        for (var control : List.of(StrikePanel.Control.GATE, StrikePanel.Control.STAGE, StrikePanel.Control.CANNON))
            assertEquals(PanelClick.Kind.EDITABLE, StrikePanel.kind(control), "left acts, right edits");
        assertFalse(Arrays.asList(PanelFixtures.layout(StrikePanel.View.MAIN)).contains(StrikePanel.Control.QUICK_CEASEFIRE));
        // 作者 11-15 晚「分开，信息格切换」：信息格左键切军队、右键开关自动化（EDITABLE），Shift+左键开军队状态页
        assertEquals(PanelClick.Kind.EDITABLE, StrikePanel.kind(StrikePanel.Control.STATUS), "info cell: left switches armies, right toggles automation");
    }

    @Test
    void unitOrderEverywhere() {
        StrikePanel.Control[] a = PanelFixtures.layout(StrikePanel.View.ARMY);
        contiguous("生成", at(a, StrikePanel.Control.SOLDIERS), at(a, StrikePanel.Control.GENERALS), at(a, StrikePanel.Control.COMMANDERS),
                at(a, StrikePanel.Control.WRAITHS), Arrays.asList(a).indexOf(StrikePanel.Control.POSITION), java.util.Arrays.asList(a).lastIndexOf(StrikePanel.Control.POSITION));
        StrikePanel.Control[] t = PanelFixtures.layout(StrikePanel.View.TEMPLATES);
        contiguous("模板管理", at(t, StrikePanel.Control.TPL_SOLDIERS), at(t, StrikePanel.Control.TPL_GENERALS), at(t, StrikePanel.Control.TPL_COMMANDERS),
                at(t, StrikePanel.Control.TPL_WRAITHS));

        List<UnitRank> ranks = Squad.POOL_LIST.stream().filter(pool -> !Squad.isAuxiliaryPool(pool.no())).map(Squad.Pool::rank).toList();
        assertEquals(Arrays.asList(NullArmy.Rank.SOLDIER, NullArmy.Rank.GENERAL, NullArmy.Rank.COMMANDER, NullArmy.Rank.WRAITH,
                NullArmy.Rank.byKey(LeaderArmy.ROOT_KEYED, "wraith_spear"), NullArmy.Rank.byKey(LeaderArmy.ROOT_KEYED, "wraith_cart"), null, null), ranks, "native pool display order");
        assertTrue(Squad.POOL_LIST.subList(ranks.size(), Squad.POOL_LIST.size()).stream().allMatch(pool -> Squad.isAuxiliaryPool(pool.no())),
                "auxiliary accounts follow native pools");
        var pages = SquadPanel.pickLayout(Squad.POOLS.length, 0);
        assertTrue(pages.size() > 1, "all pools need more than one list page");
        int[] poolCells = pages.stream().flatMapToInt(Arrays::stream).filter(i -> i != SquadPanel.CELL_EMPTY).toArray();
        assertEquals(Squad.POOLS.length, poolCells.length);
        contiguous("选编队池格", poolCells);
        assertArrayEquals(new UnitRank[]{NullArmy.Rank.SOLDIER, NullArmy.Rank.GENERAL, NullArmy.Rank.COMMANDER, NullArmy.Rank.WRAITH}, StrikePanel.LORE_ORDER);
        // 选编队页没有摘要格，列表从 0 号格起（R17，作者 11-08）
        assertEquals(0, poolCells[0]);
    }

    /** R16（作者 11-08）：每一页的标题只写操作，没有数字（数量 / 页码 / 队号）、没有「（未确认）」、没有「名词：状态」 */
    @Test void titlesNameOnlyTheOperation() {
        List<String> titles = new java.util.ArrayList<>(titles());
        for (StrikePanel.View v : StrikePanel.View.values()) titles.add(v.screenTitle());
        for (StanceFlow.Field f : StanceFlow.POSTURE_FIELDS) titles.add(PanelTitle.posture(f));
        for (SquadPanel.View v : SquadPanel.View.values())
            for (SquadPanel.Mode m : SquadPanel.Mode.values()) titles.add(SquadPanel.title(v, m, new SquadPanel.Ui()));
        assertTrue(titles.size() > 40);
        for (String t : titles) {
            assertFalse(t.isBlank());
            assertFalse(t.contains(PanelClick.UNCONFIRMED), t);
            assertFalse(t.chars().anyMatch(Character::isDigit), "no counts / page numbers / squad numbers: " + t);
            assertFalse(t.contains("：") || t.contains(":") || t.contains("（") || t.contains("·") || t.contains("→"), "no state / explanation: " + t);
        }
        assertEquals("领取 kit", PanelTitle.KITS);
        assertEquals("选择搭路方块", PanelTitle.BLOCK);
        assertEquals("选择地形破坏", PanelTitle.TERRAIN);
        assertEquals("设置交战姿态", StrikePanel.View.STANCE.screenTitle());
        assertEquals("绑定钓竿", PanelTitle.PEARL_RODS);
    }

    /** WCSTOP1213：凋零轨道炮页的「停止打击」与 TNT 页的停止同一格、同是动作格；WCTARGET1213：单位列表页有自己的标题 */
    @Test void ordnanceStopsShareTheirCell() {
        assertEquals(PanelFixtures.slot(StrikePanel.View.TNT, StrikePanel.Control.TNT_STOP), PanelFixtures.slot(StrikePanel.View.CANNON, StrikePanel.Control.CANNON_STOP));
        assertEquals(PanelFixtures.home(StrikePanel.Control.CANNON_STOP), StrikePanel.View.CANNON);
        assertTrue(titles().contains(PanelTitle.CANNON_UNIT));
    }

    /** R15（作者 11-08）：整页操作放最后一行；R14、R17：没有分区标签格、摘要格 */
    @Test void wholePageOperationsSitInTheBottomRow() {
        for (StrikePanel.View v : StrikePanel.View.values()) {
            StrikePanel.Control[] l = PanelFixtures.layout(v);
            for (int i = 0; i < l.length; i++)
                if (l[i] == StrikePanel.Control.RESET || l[i] == StrikePanel.Control.CLEAR_GENERATION || l[i] == StrikePanel.Control.REINFORCE)
                    assertTrue(i > v.back() && i < v.confirm(), v + " " + l[i] + " at " + i + " must be in the bottom row between back and confirm");
        }
        assertEquals(46, StrikePanel.CLEAR_GENERATION_CELL);
        assertEquals(47, StrikePanel.REINFORCE_CELL, "生成页 填入缺额 is a whole-page operation (R15, 作者 11-08), not on paging");
        assertEquals(StrikePanel.View.POSTURE.back() + 1, StrikePanel.resetCell(StrikePanel.View.POSTURE));
        assertEquals(0, MobOrbitalPanel.SLOT_SPECIES, "生物轨道炮 content starts on the first row");
        assertEquals(1, MobOrbitalPanel.SLOT_POTIONS);
        assertTrue(MobOrbitalPanel.SLOT_CLEAR > PanelClick.BACK && MobOrbitalPanel.SLOT_CLEAR < PanelClick.CONFIRM, "生物轨道炮 清空 in the bottom row");
        // 补稿 1115 §8.3：生物蛋之前是敌人表的三格（地图队伍、别的军队、指定玩家）；全选 / 全不选仍在底行
        assertEquals(3, ActiveTargets.HEAD, "交战设置 全选 / 全不选 moved to the bottom row");
        assertEquals(46, LeaderChoices.footerSlot(6, false, 0));
        assertEquals(47, LeaderChoices.footerSlot(6, true, 1));
        assertEquals(51, LeaderChoices.footerSlot(6, true, 2), "paging keeps the middle cells");
        assertEquals(-1, LeaderChoices.footerSlot(6, true, 4), "only four bottom-row cells while paging");
        assertEquals(MobOrbitalPanel.SLOT_CLEAR, LeaderChoices.footerSlot(6, false, 0));
        assertEquals(10, LeaderChoices.footerSlot(2, false, 0));
        assertTrue(Arrays.stream(StrikePanel.Control.values()).noneMatch(c -> c.name().equals("SUMMARY") || c.name().equals("PS_LABEL")), "R14 / R17");
    }

    @Test
    void poolNumbersUnchanged() {

        assertEquals(0, Squad.SPECIAL);
        assertEquals(28, Squad.pool(NullArmy.Rank.SOLDIER));
        assertEquals(29, Squad.pool(NullArmy.Rank.GENERAL));
        assertEquals(30, Squad.pool(NullArmy.Rank.COMMANDER));
        assertEquals(31, Squad.pool(NullArmy.Rank.WRAITH));
        assertFalse(Squad.exists("null", Squad.SPECIAL));
        assertEquals(31, Squad.poolOf(LeaderArmy.ROOT_KEYED, "0w"));
        assertEquals(36, Squad.personPool("slicee"));
        assertEquals(37, Squad.personPool("underscore"));
        assertEquals(38, Squad.personPool("Deputy_Ace"));
        assertEquals("slicee", Squad.poolPerson(36).id());
    }

    @Test void behaviorControlsAreOnMainAndSeparateFromDev() {
        assertEquals(StrikePanel.View.MAIN, PanelFixtures.home(StrikePanel.Control.INSTANT));
        assertEquals(StrikePanel.View.STANCE, PanelFixtures.home(StrikePanel.Control.ST_PRIMARY));
        assertEquals(StrikePanel.View.POSTURE, PanelFixtures.home(StrikePanel.Control.PS_MAIN));
        assertEquals(StrikePanel.View.PRESET, PanelFixtures.home(StrikePanel.Control.PRESET_OPT));
        assertEquals(StrikePanel.View.INSTANT, PanelFixtures.home(StrikePanel.Control.SPLASH_OPT));
        assertEquals(StrikePanel.View.CANNON, PanelFixtures.home(StrikePanel.Control.CANNON_COUNT));
        assertEquals(StrikePanel.View.PORTAL, PanelFixtures.home(StrikePanel.Control.SHAPE));
        for (var view : new StrikePanel.View[]{StrikePanel.View.ARMY, StrikePanel.View.DEPLOYMENT, StrikePanel.View.DEV})
            assertFalse(Arrays.asList(PanelFixtures.layout(view)).contains(StrikePanel.Control.INSTANT));
        assertTrue(Arrays.stream(StrikePanel.Control.values()).noneMatch(c -> c.name().equals("FORMATION")));
        // 作者 11-17「我看二元开关不应该设置成两个呀，重新整理一下 dev 面板！」：配置进「性能、诊断与存档」一行；「敌对队伍不应该是首领面板的吗」删掉敌对行后它在第 5 行（panel_rules 守则 14）
        assertEquals(StrikePanel.Control.CONFIG_SCOPE, PanelFixtures.layout(StrikePanel.View.DEV)[38]);
        assertEquals(StrikePanel.Control.CREDITS, PanelFixtures.layout(StrikePanel.View.DEV)[StrikePanel.CREDITS_CELL], "credits book on the dev page (owner 11-07)");
        assertTrue(Arrays.stream(StrikePanel.Control.values()).noneMatch(c -> c.name().equals("TERRAIN")));
        assertTrue(Arrays.stream(StrikePanel.Control.values()).noneMatch(c -> c.name().equals("HOSTILITY")));
    }
}
