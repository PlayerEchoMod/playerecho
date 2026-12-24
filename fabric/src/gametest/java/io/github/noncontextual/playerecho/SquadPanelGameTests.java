package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import io.github.noncontextual.playerecho.army.ArmyFixtures;
import io.github.noncontextual.playerecho.army.OrderFixtures;
import io.github.noncontextual.playerecho.ui.PanelFixtures;
import io.github.noncontextual.playerecho.unit.Position;
import io.github.noncontextual.playerecho.ui.LeaderChoices;
import io.github.noncontextual.playerecho.ui.PanelFlow;
import io.github.noncontextual.playerecho.ui.PanelClick;
import io.github.noncontextual.playerecho.ui.SquadPanel;
import io.github.noncontextual.playerecho.ui.StrikePanel;
import io.github.noncontextual.playerecho.ui.StrikeDrafts;
import io.github.noncontextual.playerecho.army.LeaderDispatcher;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.Squad;
import io.github.noncontextual.playerecho.army.SquadScope;
import io.github.noncontextual.playerecho.army.SquadTemplates;
import io.github.noncontextual.playerecho.deploy.NullStrike;
import io.github.noncontextual.playerecho.unit.LeaderDraws;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.unit.UnitOrders;
import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.SoloBots;
import io.github.noncontextual.playerecho.world.SkinCards;
import io.github.noncontextual.playerecho.access.Perm;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.TextColor;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import static io.github.noncontextual.playerecho.SquadTemplateGameTests.Steps;
import static io.github.noncontextual.playerecho.SquadTemplateGameTests.army;
import static io.github.noncontextual.playerecho.SquadTemplateGameTests.in;
import static io.github.noncontextual.playerecho.SquadTemplateGameTests.no;
import static io.github.noncontextual.playerecho.SquadTemplateGameTests.ok;
import static io.github.noncontextual.playerecho.SquadTemplateGameTests.run;
import static io.github.noncontextual.playerecho.SquadTemplateGameTests.sq;
import io.github.noncontextual.playerecho.SquadTemplateGameTests.Steps;

/** 菜单第 2 版：统一列表、队内换队、命令选择、两种建队，以及原有跟随链回归。 */
public class SquadPanelGameTests {
    private static final TroopFixture S = TroopFixture.SOLDIER, G = TroopFixture.GENERAL;

    // ---------------- 夹具 ----------------

    static SquadPanel sp(GameTestHelper ctx, ServerPlayer p) {
        ctx.assertTrue(p.containerMenu instanceof SquadPanel, "no squad screen open: " + p.containerMenu);
        return (SquadPanel) p.containerMenu;
    }

    /** 点一格；之后若还是编队界面返回它，否则 null */
    static SquadPanel tap(GameTestHelper ctx, ServerPlayer p, int slot) {
        sp(ctx, p).clicked(slot, 0, ClickType.PICKUP, p);
        return p.containerMenu instanceof SquadPanel s ? s : null;
    }

    /** 主面板点一个控件（编队、遣散） */
    static SquadPanel main(GameTestHelper ctx, ServerPlayer p, StrikePanel.Control c) {
        StrikePanel.open(p);
        ((StrikePanel) p.containerMenu).clicked(PanelFixtures.slot(StrikePanel.View.MAIN, c), 0, ClickType.PICKUP, p);
        return sp(ctx, p);
    }

    /** 主面板 → 移动命令页 → 选 order（跟随 = 跟谁页勾首领）→「下一步：选编队」：返回选编队页（stance_v3 §7、§10） */
    static SquadPanel move(GameTestHelper ctx, ServerPlayer p, String order) {
        StrikePanel.open(p);
        PanelGameTests.movePicker(p, order);
        return sp(ctx, p);
    }

    /** 子属性页（LeaderChoices）里名字是 name（或「name：…」，已勾的带「✔ 」）的格；没有为 -1 */
    static int choice(ServerPlayer p, String name) {
        if (!(p.containerMenu instanceof LeaderChoices c)) return -1;
        for (int i = 0; i < c.backSlot(); i++) {
            String n = nm(c.getSlot(i).getItem());
            if (n.startsWith("✔ ")) n = n.substring(2);
            if (n.equals(name) || n.startsWith(name + "：")) return i;
        }
        return -1;
    }

    /** 子属性页点一个选项（只打勾，或进下一层） */
    static void pickChoice(GameTestHelper ctx, ServerPlayer p, String name) {
        int i = choice(p, name);
        ctx.assertTrue(i >= 0, "no choice " + name + " on " + p.containerMenu);
        p.containerMenu.clicked(i, 0, ClickType.PICKUP, p);
    }

    /** 移动命令页 → 跟随 → 跟谁页（单选，作者 11-08 晚）：某编队 → 点第 n 队 = 直接进选编队页 */
    static void followSquadDraft(GameTestHelper ctx, ServerPlayer p, int n) {
        ctx.assertTrue(p.containerMenu instanceof LeaderChoices who && PanelFixtures.rows(who) == 2, "跟随 opens the 2-row 跟谁 page: " + p.containerMenu);
        pickChoice(ctx, p, "某编队");
        pickChoice(ctx, p, "第 " + n + " 队");
        ctx.assertTrue(p.containerMenu instanceof SquadPanel sq && PanelFixtures.mode(sq) == SquadPanel.Mode.PICK, "clicking a squad goes straight to the squad picker: " + p.containerMenu);
    }

    static ItemStack at(SquadPanel h, int slot) {
        return h.getSlot(slot).getItem();
    }

    static String nm(ItemStack s) {
        Component t = s.get(DataComponents.CUSTOM_NAME);
        return t == null ? "" : t.getString();
    }

    static String lo(ItemStack s) {
        var l = LoreAsserts.raw(s);
        StringBuilder b = new StringBuilder();
        if (l != null) for (Component t : l.lines()) b.append(t.getString()).append('\n');
        return b.toString();
    }

    static int headOf(SquadPanel h, String name) {
        for (int i = 0; i < SquadPanel.HEADS; i++) if (name.equalsIgnoreCase(PanelFixtures.head(h, i))) return i;
        return -1;
    }

    static List<String> log() {
        return new ArrayList<>(GtEvents.LOG);
    }

    static String key(String n) {
        return n.toLowerCase(Locale.ROOT);
    }

    static String display(GameTestHelper ctx, String key) {
        BotUnit u = NullArmy.units().get(key);
        ServerPlayer q = u == null ? null : ctx.getLevel().getServer().getPlayerList().getPlayer(u.id);
        return q == null ? key : q.getName().getString();
    }

    static ServerPlayer player(GameTestHelper ctx, String key) {
        BotUnit u = NullArmy.units().get(key);
        return u == null ? null : ctx.getLevel().getServer().getPlayerList().getPlayer(u.id);
    }
    private static SquadPanel squad(GameTestHelper ctx, ServerPlayer p, SquadPanel h, int n) {
        int slot = PanelFixtures.squadCellIndex(h, n);
        ctx.assertTrue(slot >= 0, "squad missing " + n);
        return tap(ctx, p, slot);
    }
    private static SquadPanel newTeam(GameTestHelper ctx, ServerPlayer p) {
        SquadPanel h = main(ctx, p, StrikePanel.Control.SQUADS);
        int slot = -1;
        for (int i = 0; i < SquadPanel.HEADS; i++) if (nm(at(h, i)).equals("＋ 新建编队")) slot = i;
        ctx.assertTrue(slot >= 0, "new team missing");
        return tap(ctx, p, slot);
    }

    /** 队内点头像逐兵换队，拒绝错误兵种池；成功后回来源队，池返回仍记手动放入。 */
    @GameTest(environment = "fakesoldiers-gametest:ac_cmd_34", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1200)
    public void ac_cmd_34_assign_screen(GameTestHelper ctx) {
        String[] moving = new String[1];
        Vec3[] where = new Vec3[1];
        run(ctx, 34034, "gt_sq34_lead", new TroopFixture[]{S, S, S, G}, new Steps()
                .idle(10)
                .once("move one", p -> {
                    List<String> soldiers = in(Squad.POOL_SOLDIER);
                    moving[0] = key(soldiers.get(0));
                    ok(ctx, p, "squad assign " + soldiers.get(1) + " 5");
                    where[0] = player(ctx, moving[0]).position();
                    ok(ctx, p, String.format(Locale.ROOT, "army order area %.6f %.6f %.6f @5", where[0].x, where[0].y, where[0].z));
                    SquadPanel h = main(ctx, p, StrikePanel.Control.SQUADS);
                    ctx.assertTrue(PanelFixtures.view(h) == SquadPanel.View.ASSIGN && PanelFixtures.mode(h) == SquadPanel.Mode.BROWSE && h.getRowCount() == 6, "AC-CMD-34 list");
                    h = squad(ctx, p, h, Squad.POOL_SOLDIER);
                    ctx.assertTrue(PanelFixtures.view(h) == SquadPanel.View.MEMBERS && PanelFixtures.head(h, 0) != null, "AC-CMD-34 members");
                    h = tap(ctx, p, headOf(h, moving[0]));
                    ctx.assertTrue(PanelFixtures.mode(h) == SquadPanel.Mode.MOVE, "AC-CMD-34 move mode");
                    GtEvents.logging = true; GtEvents.LOG.clear();
                    Component unavailable = LoreAsserts.raw(at(h, PanelFixtures.squadCellIndex(h, Squad.POOL_SOLDIER))).lines().getFirst();
                    // 守则 15
                    ctx.assertTrue(unavailable.getString().equals("不可用：已在这一队") && LoreAsserts.unavailableStyled(unavailable),
                            "AC-CMD-34 own pool keeps the grey-label yellow unavailable hint: " + unavailable);
                    h = squad(ctx, p, h, Squad.POOL_SOLDIER);
                    ctx.assertTrue(GtEvents.LOG.isEmpty() && !army().placed.contains(moving[0]), "AC-CMD-34 no-op pool must not mark placed");
                    ItemStack rejected = at(h, PanelFixtures.squadCellIndex(h, Squad.POOL_GENERAL));
                    ctx.assertTrue(nm(rejected).contains("不可放入") && lo(rejected).contains("不是它的未编队位置"), "AC-CMD-34 rejection text");
                    h = squad(ctx, p, h, Squad.POOL_GENERAL);
                    ctx.assertTrue(GtEvents.LOG.isEmpty() && PanelFixtures.mode(h) == SquadPanel.Mode.MOVE, "AC-CMD-34 rejected pool dispatched");
                    h = squad(ctx, p, h, 5);
                    ctx.assertTrue(army().squadOf(moving[0]) == 5 && log().equals(List.of("null assign " + display(ctx, moving[0]) + " 5")), "AC-CMD-34 assign " + log());
                    ctx.assertTrue(PanelFixtures.view(h) == SquadPanel.View.MEMBERS && SquadPanel.ui(p).squad == Squad.POOL_SOLDIER, "AC-CMD-34 return source");
                    p.closeContainer();
                })
                .then("hold slot sampled", 40, (p, dt) -> {
                    UnitOrders.Pts pts = army().points.get(moving[0]);
                    return pts != null && pts.slot != null && LeaderOrderGameTests.v(pts.slot).distanceTo(where[0]) < 3;
                })
                .once("return pool", p -> {
                    SquadPanel h = main(ctx, p, StrikePanel.Control.SQUADS);
                    h = squad(ctx, p, h, 5);
                    h = tap(ctx, p, headOf(h, moving[0]));
                    h = squad(ctx, p, h, Squad.POOL_SOLDIER);
                    ctx.assertTrue(army().squadOf(moving[0]) == Squad.POOL_SOLDIER && army().placed.contains(moving[0]), "AC-CMD-34 pool return");
                    p.closeContainer();
                }));
    }

    /** 同一列表排序、文字选中、头像完整说明，模板兵种不符及满员拒绝零分发。 */
    @GameTest(environment = "fakesoldiers-gametest:ac_cmd_33", structure = "fakesoldiers-gametest:arena_open", maxTicks = 800)
    public void ac_cmd_33_colour_independent(GameTestHelper ctx) {
        run(ctx, 33033, "gt_sq33_lead", new TroopFixture[]{S, S, G}, new Steps().idle(10).once("screens", p -> {
            army().idlefill = false;
            List<String> ss = in(Squad.POOL_SOLDIER);
            String general = in(Squad.POOL_GENERAL).get(0);
            ok(ctx, p, "squad assign " + ss.get(1) + " 3");
            ok(ctx, p, GtFixtures.template("测试队", Position.bot(io.github.noncontextual.playerecho.army.TroopFixture.of("null", "soldier").bot, 1)));
            sq(7).template = new Squad.Binding(p.getUUID(), SquadTemplates.find(p.getUUID(), "null", "测试队"));
            StrikePanel.openFeature(p, StrikePanel.View.ARMY);
            StrikePanel generation = (StrikePanel) p.containerMenu;
            int roleSlot = GtFixtures.menuSlot(p, GtFixtures.UNDERSCORE.nick());
            ctx.assertTrue(roleSlot >= 0 && roleSlot < PanelFixtures.cells(generation).length && PanelFixtures.cells(generation)[roleSlot] == StrikePanel.Control.POSITION, "the underscore position is on the generation page");
            ItemStack role = generation.getSlot(roleSlot).getItem();
            ctx.assertTrue(role.is(Items.PLAYER_HEAD) && nm(role).equals(GtFixtures.UNDERSCORE.nick())
                    && LoreAsserts.left(role) != null && LoreAsserts.right(role) != null && "0 名".equals(LoreAsserts.kv(role, "生成数量")), "generation uses the canonical role name and moves the count into lore: " + LoreAsserts.dump(role));
            generation.clicked(roleSlot, 0, ClickType.PICKUP, p);
            role = generation.getSlot(roleSlot).getItem();
            assertSelectedTitle(ctx, role, GtFixtures.UNDERSCORE.nick());
            ctx.assertTrue("1 名".equals(LoreAsserts.kv(role, "生成数量")), "generation updates the count in lore: " + LoreAsserts.dump(role));
            SquadPanel h = main(ctx, p, StrikePanel.Control.SQUADS);
            int slicee = Squad.personPool("slicee"), underscore = Squad.personPool("underscore");
            int troopPools = TroopFixture.roster("null").length;
            ctx.assertTrue(PanelFixtures.squadCellIndex(h, Squad.POOL_SOLDIER) == 0 && PanelFixtures.squadCellIndex(h, Squad.SPECIAL) == -1
                    && PanelFixtures.squadCellIndex(h, slicee) == troopPools && PanelFixtures.squadCellIndex(h, underscore) == troopPools + 1
                    && PanelFixtures.squadCellIndex(h, Squad.AUXILIARIES) == -1
                    && PanelFixtures.squadCellIndex(h, 7) == troopPools + 2 && PanelFixtures.squadCellIndex(h, 3) == troopPools + 3, "AC-CMD-33 order");
            ctx.assertTrue(at(h, PanelFixtures.squadCellIndex(h, 7)).getCount() == 7 && at(h, PanelFixtures.squadCellIndex(h, 3)).getCount() == 3,
                    "AC-CMD-33 numbered squads still show their squad numbers");
            ItemStack pool = at(h, PanelFixtures.squadCellIndex(h, Squad.POOL_GENERAL));
            ctx.assertTrue(nm(pool).equals("未编队：NULL 将军") && lo(pool).lines().filter(l -> l.startsWith("人数：")).count() == 1
                    && !lo(pool).contains("兵种 ") && !lo(pool).contains("将军 ×"), "AC-CMD-33 pool repeats identity or count: " + lo(pool));
            h = squad(ctx, p, h, Squad.POOL_GENERAL);
            int head = headOf(h, general);
            String lore = lo(at(h, head));
            // 守则 16
            for (String field : List.of("兵种：", "血量：", "所在编队：", "正在做：", "距离："))
                ctx.assertTrue(lore.contains(field), "AC-CMD-33 missing " + field + " in " + lore);
            ctx.assertTrue(LoreAsserts.left(at(h, head)) != null && LoreAsserts.left(at(h, head)).startsWith("换队"), "AC-CMD-33 missing the 换队 click in " + lore);
            // kit 与熟练度等级只给管理员看（panel_tidy_1115 #23–27）
            ctx.assertTrue(Perm.op(p) == (lore.contains("Kit：") && lore.contains("熟练度等级：")), "AC-CMD-33 kit / tier lines follow operator rights: " + lore);
            ctx.assertTrue(!lore.contains("名字 "), "member name repeated under title");
            h = tap(ctx, p, head);
            ctx.assertTrue(at(h, PanelFixtures.squadCellIndex(h, 7)).is(Items.GRAY_STAINED_GLASS_PANE), "AC-CMD-33 wrong rank not disabled");
            GtEvents.logging = true; GtEvents.LOG.clear();
            h = squad(ctx, p, h, 7);
            ctx.assertTrue(GtEvents.LOG.isEmpty() && army().squadOf(general) == Squad.POOL_GENERAL, "AC-CMD-33 wrong rank accepted");
            h = main(ctx, p, StrikePanel.Control.SQUADS);
            h = squad(ctx, p, h, 3);
            h = tap(ctx, p, headOf(h, ss.get(1)));
            h = squad(ctx, p, h, 7);
            ctx.assertTrue(army().squadOf(ss.get(1)) == 7, "AC-CMD-33 template valid move");
            h = main(ctx, p, StrikePanel.Control.SQUADS);
            h = squad(ctx, p, h, Squad.POOL_SOLDIER);
            h = tap(ctx, p, headOf(h, ss.get(0)));
            ItemStack full = at(h, PanelFixtures.squadCellIndex(h, 7));
            ctx.assertTrue(nm(full).startsWith("不可放入：第 7 队") && !nm(full).contains("已满")
                    && lo(full).lines().filter(l -> l.equals("不可用：已满")).count() == 1, "AC-CMD-33 full reason repeated or missing");
            GtEvents.LOG.clear();
            h = squad(ctx, p, h, 7);
            ctx.assertTrue(GtEvents.LOG.isEmpty(), "AC-CMD-33 full dispatched");
            h = move(ctx, p, "hold");
            // 外援账号队只在该外援在军中或有成员时列出（0d441a29），这里没有外援
            for (int n : Squad.POOLS)
                if (Squad.isAuxiliaryPool(n)) ctx.assertTrue(PanelFixtures.squadCellIndex(h, n) == -1, "AC-CMD-33 unused auxiliary squad listed: " + n);
                else ctx.assertTrue(at(h, PanelFixtures.squadCellIndex(h, n)).getCount() == 1, "AC-CMD-33 every unassigned squad shows a single item: " + n);
            for (int n : List.of(slicee, underscore)) {
                var person = Squad.poolPerson(n);
                ItemStack headStack = at(h, PanelFixtures.squadCellIndex(h, n));
                var profile = headStack.get(DataComponents.PROFILE);
                ctx.assertTrue(headStack.is(Items.PLAYER_HEAD) && headStack.getCount() == 1 && nm(headStack).equals("未编队：" + person.name())
                        && profile != null,
                        "AC-CMD-33 person squad card has its own head: " + person.id() + " " + headStack);
                var look = SoloBots.skin(person.spec().skin());
                ctx.assertTrue(look != null, "the position previews a known skin");
                var expected = SkinCards.get().apply(new com.mojang.authlib.GameProfile(p.getUUID(), "Preview"), look);
                ctx.assertTrue(expected.properties().get("textures").equals(profile.partialProfile().properties().get("textures"))
                        && ArmyFixtures.nullSkin(expected) == ArmyFixtures.nullSkin(profile.partialProfile()),
                        "AC-CMD-33 person squad card keeps its skin source: " + person.id());
            }
            h = squad(ctx, p, h, slicee);
            ctx.assertTrue(SquadPanel.ui(p).squads.equals(Set.of(slicee)) && SquadPanel.selector(SquadPanel.ui(p))[1].equals("0slicee"),
                    "AC-CMD-33 only _slicee's squad selected");
            assertSelectedTitle(ctx, at(h, PanelFixtures.squadCellIndex(h, slicee)), "未编队：_slicee");
            h = squad(ctx, p, h, underscore);
            h = squad(ctx, p, h, slicee);
            ctx.assertTrue(SquadPanel.ui(p).squads.equals(Set.of(underscore)) && SquadPanel.selector(SquadPanel.ui(p))[1].equals("0underscore"),
                    "AC-CMD-33 only underscore's squad selected");
            assertSelectedTitle(ctx, at(h, PanelFixtures.squadCellIndex(h, underscore)), "未编队：" + GtFixtures.UNDERSCORE.nick());
            h = squad(ctx, p, h, underscore);
            h = squad(ctx, p, h, 7);
            ItemStack selected = at(h, PanelFixtures.squadCellIndex(h, 7));
            ctx.assertTrue(selected.getOrDefault(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, false), "AC-CMD-33 selection needs glint");
            assertSelectedTitle(ctx, selected, "第 7 队");
            String card = lo(selected);
            // 点击说明在第一行，卡片逐项列状态。
            ctx.assertTrue(card.contains("分类：模板队\n模板：测试队\n人数：1/1\n") && "测试队".equals(LoreAsserts.kv(selected, "模板"))
                    && card.contains("\n交战姿态：") && card.contains("\n首要目标：") && card.contains("\n移动命令：")
                    && card.contains("\n仪态：默认") && card.contains("\n搭路方块：")
                    && !card.contains("\n命令：") && !card.contains("仪态 装备：") && !card.contains("仪态 朝向：")
                    && !card.contains("\n姿态：") && !card.contains("指令：") && !card.contains("士兵 ×")
                    && card.lines().filter(l -> l.startsWith("人数：")).count() == 1
                    && card.lines().filter(l -> l.startsWith("距离：")).count() == 1 && !card.contains("维度：")
                    && "取消选中".equals(LoreAsserts.left(selected)), "AC-CMD-33 redundant card lore: " + card);
            for (Component line : LoreAsserts.raw(selected).lines()) {
                if (line.getString().isEmpty() || line.getString().startsWith("▶ ")) continue;
                ctx.assertTrue(!line.getStyle().isItalic() && net.minecraft.network.chat.TextColor.fromLegacyFormat(net.minecraft.ChatFormatting.GRAY).equals(line.getStyle().getColor()),
                        "AC-CMD-33 card keys must use nonitalic gray text: " + line);
                if (line.getString().contains(": ")) ctx.assertTrue(line.getSiblings().size() == 1
                        && net.minecraft.network.chat.TextColor.fromLegacyFormat(net.minecraft.ChatFormatting.WHITE).equals(line.getSiblings().getFirst().getStyle().getColor()),
                        "AC-CMD-33 only the card value is highlighted: " + line);
            }
            p.closeContainer();
        }));
    }

    private static void assertSelectedTitle(GameTestHelper ctx, ItemStack stack, String name) {
        Component title = stack.get(DataComponents.CUSTOM_NAME);
        ctx.assertTrue(title != null && title.getString().equals("✔ " + name)
                && TextColor.fromLegacyFormat(ChatFormatting.GREEN).equals(title.getStyle().getColor())
                && title.getSiblings().isEmpty(),
                "AC-CMD-33 selected title uses one green line: " + title);
    }

    /** 目标队不是按编号最小自动选；合并模板按兵种过滤，未转入者保留来源，解散成员各回池。 */
    @GameTest(environment = "fakesoldiers-gametest:ac_cmd_39", structure = "fakesoldiers-gametest:arena_open", maxTicks = 800)
    public void ac_cmd_39_disband_merge_screen(GameTestHelper ctx) {
        run(ctx, 39039, "gt_sq39_lead", new TroopFixture[]{S, S, S, G}, new Steps().idle(10).once("merge and disband", p -> {
            army().idlefill = false;
            List<String> ss = in(Squad.POOL_SOLDIER);
            String g = in(Squad.POOL_GENERAL).get(0);
            ok(ctx, p, "squad assign " + ss.get(0) + " 2");
            ok(ctx, p, "squad assign " + g + " 2");
            ok(ctx, p, "squad assign " + ss.get(1) + " 6");
            ok(ctx, p, GtFixtures.template("只收士兵", Position.bot(io.github.noncontextual.playerecho.army.TroopFixture.of("null", "soldier").bot, 2)));
            sq(6).template = new Squad.Binding(p.getUUID(), SquadTemplates.find(p.getUUID(), "null", "只收士兵"));
            ok(ctx, p, "army order area ~ ~ ~ @6");
            SquadPanel h = main(ctx, p, StrikePanel.Control.SQUADS);
            h = squad(ctx, p, h, 2);
            h = tap(ctx, p, SquadPanel.MERGE_BTN);
            ctx.assertTrue(PanelFixtures.mode(h) == SquadPanel.Mode.MERGE, "AC-CMD-39 target mode");
            h = squad(ctx, p, h, 6);
            ctx.assertTrue(army().squadOf(ss.get(0)) == 6 && army().squadOf(g) == 2 && sq(6).state.order().type().equals("hold"), "AC-CMD-39 merge filter/state");
            ctx.assertTrue(PanelFixtures.view(h) == SquadPanel.View.MEMBERS && SquadPanel.ui(p).squad == 2, "AC-CMD-39 source retained");
            ctx.assertTrue(nm(at(h, SquadPanel.DISBAND_BTN)).equals("解散编队")
                    && lo(at(h, SquadPanel.DISBAND_BTN)).contains("回到各兵种池"), "AC-REPLAY-4: disband scope unclear");
            h = tap(ctx, p, SquadPanel.DISBAND_BTN);
            ctx.assertTrue(army().squadOf(g) == Squad.POOL_GENERAL && sq(2).template == null && sq(2).state.order().type().equals("follow"), "AC-CMD-39 disband");
            ctx.assertTrue(PanelFixtures.view(h) == SquadPanel.View.ASSIGN && PanelFixtures.squadCellIndex(h, 2) == -1, "AC-CMD-39 empty slot hidden");
            no(ctx, p, "squad merge 0s,0g", "未编队不当目标");
            no(ctx, p, "squad merge 3", "至少选两个");
            no(ctx, p, "squad disband 0", "只能解散第 1–27 队");
            p.closeContainer();
        }));
    }

    /** 空选确认零分发，三个便捷按钮准确，第一次进不预选；驻扎选点与交战姿态仍只作用所选队；再进同一命令预选上次确认的编队（守则 5）。 */
    @GameTest(environment = "fakesoldiers-gametest:ac_cmd_45", structure = "fakesoldiers-gametest:arena_open", maxTicks = 800)
    public void ac_cmd_45_pick_squads(GameTestHelper ctx) {
        run(ctx, 45045, "gt_sq45_lead", new TroopFixture[]{S, S, S}, new Steps().idle(10)
                .once("pick", p -> {
                    List<String> s = in(Squad.POOL_SOLDIER);
                    ok(ctx, p, "squad assign " + s.get(0) + " 2");
                    ok(ctx, p, "squad assign " + s.get(1) + " 5");
                    ok(ctx, p, "squad assign " + s.get(2) + " 3");
                    OrderFixtures.restoreGroup(p, new LeaderDispatcher.Group("null", "2,5"));
                    GtEvents.logging = true; GtEvents.LOG.clear();
                    SquadPanel h = move(ctx, p, "hold");
                    ctx.assertTrue(nm(at(h, SquadPanel.CONFIRM)).startsWith(PanelFlow.NEXT_DEST), "AC-CMD-45 驻扎's last step goes to the world: " + nm(at(h, SquadPanel.CONFIRM)));
                    ctx.assertTrue(SquadPanel.ui(p).squads.isEmpty() && !SquadPanel.ui(p).owned && at(h, SquadPanel.CONFIRM).is(Items.GRAY_STAINED_GLASS_PANE), "AC-CMD-45 default empty");
                    h = tap(ctx, p, SquadPanel.CONFIRM);
                    ctx.assertTrue(GtEvents.LOG.isEmpty() && PanelFixtures.mode(h) == SquadPanel.Mode.PICK, "AC-CMD-45 empty dispatched");
                    h = tap(ctx, p, SquadPanel.OWNED_ALL);
                    ctx.assertTrue(SquadPanel.ui(p).owned && SquadPanel.ui(p).squads.containsAll(Set.of(2, 3, 5, Squad.POOL_SOLDIER)), "AC-CMD-45 all");
                    h = tap(ctx, p, SquadPanel.POOLS_ONLY);
                    var nativePools = java.util.Arrays.stream(Squad.POOLS).filter(n -> !Squad.isAuxiliaryPool(n)).boxed()
                            .collect(java.util.stream.Collectors.toSet());
                    ctx.assertTrue(!SquadPanel.ui(p).owned && SquadPanel.ui(p).squads.equals(nativePools), "AC-CMD-45 pools only");
                    h = tap(ctx, p, SquadPanel.CLEAR);
                    ctx.assertTrue(!SquadPanel.ui(p).owned && SquadPanel.ui(p).squads.isEmpty(), "AC-CMD-45 clear");
                    h = squad(ctx, p, h, 2); h = squad(ctx, p, h, 5);
                    h = tap(ctx, p, SquadPanel.CONFIRM);
                    ctx.assertTrue(h == null && OrderFixtures.pick(p) != null && GtEvents.LOG.isEmpty(), "AC-CMD-45 enter pick");
                })
                .then("pick block", 200, (p, dt) -> {
                    if (dt < 6 || dt % 6 != 0) return false;
                    Vec3[] to = {new Vec3(30.5, 0.99, 40.5), new Vec3(55.5, 0.99, 10.5), new Vec3(25.5, 0.99, 8.5), new Vec3(58.5, 0.99, 35.5)};
                    LeaderOrderGameTests.look(p, ctx.absoluteVec(to[(int)(dt / 6) % to.length]));
                    LeaderOrderGameTests.swing(p);
                    return !GtEvents.LOG.isEmpty();
                })
                .once("check hold and stance", p -> {
                    ctx.assertTrue(log().size() == 1 && log().get(0).startsWith("null order area ") && log().get(0).endsWith(" @2,5"), "AC-CMD-45 hold dispatch " + log());
                    ctx.assertTrue(sq(2).state.order().type().equals("hold") && sq(5).state.order().type().equals("hold") && sq(3).state.order().type().equals("follow"), "AC-CMD-45 hold subset");
                    // panel_rules 守则 5：选编队那层记住上次的选择（取代原来的「重进不预选」，L-103）
                    SquadPanel again = move(ctx, p, "hold");
                    ctx.assertTrue(SquadPanel.ui(p).squads.equals(Set.of(2, 5)) && !SquadPanel.ui(p).owned && !at(again, SquadPanel.CONFIRM).is(Items.GRAY_STAINED_GLASS_PANE),
                            "AC-CMD-45 the picker remembers the last 驻扎 selection: " + SquadPanel.ui(p).squads);
                    // R12 / R17（作者 11-08）：没有摘要格（列表从 0 号格起），要应用的项与「已选 N 队」写在确认格的说明里
                    String confirmLore = String.join(" | ", LoreAsserts.raw(at(again, SquadPanel.CONFIRM)).lines().stream().map(t -> t.getString()).toList());
                    ItemStack confirm = at(again, SquadPanel.CONFIRM);
                    ctx.assertTrue(PanelFixtures.squadCellIndex(again, Squad.POOLS[0]) == 0 && "区域，半径 4 格".equals(LoreAsserts.kv(confirm, "移动命令")) && "2 队".equals(LoreAsserts.kv(confirm, "已选")),
                            "AC-CMD-45 the list starts at slot 0 and the confirm cell says what + how many: " + confirmLore);
                    // 选编队页返回 = 上一层（选半径），再返回 = 主面板
                    tap(ctx, p, SquadPanel.BACK6);
                    ctx.assertTrue(!(p.containerMenu instanceof SquadPanel), "AC-CMD-45 squad picker back leaves the picker");
                    p.containerMenu.clicked(p.containerMenu.slots.size() - 45, 0, net.minecraft.world.inventory.ClickType.PICKUP, p);
                    ctx.assertTrue(p.containerMenu instanceof StrikePanel back && back.view() == StrikePanel.View.MAIN, "AC-CMD-45 back twice goes to the main panel");
                    GtEvents.LOG.clear();
                    // 全军切交战姿态：交战姿态页 → 下一步 → 全选 → 应用到编队，执行完回主面板（stance_v3 §10）
                    PanelGameTests.stance(p, "passive");
                    ctx.assertTrue(p.containerMenu instanceof StrikePanel h2 && h2.view() == StrikePanel.View.MAIN && sq(3).state.stance().equals("passive") && sq(2).state.stance().equals("passive"),
                            "AC-CMD-45 the 交战姿态 page switches the entire army");
                    GtEvents.LOG.clear();
                    move(ctx, p, "follow");
                    tap(ctx, p, SquadPanel.BACK6);
                    ctx.assertTrue(p.containerMenu instanceof LeaderChoices && GtEvents.LOG.isEmpty(), "AC-CMD-45 back = the 跟谁 page");
                    p.closeContainer();
                }));
    }

    // ---------------- AC-CMD-40 ----------------

    /**
     * 跟随第 N 队：锚点 = 第 1 队编队中心（POINT）；领袖走开后第 1 队跟领袖、第 2 队跟第 1 队；成环 / 自环 / 空编队被拒；面板：移动命令 → 跟随 → 跟谁（首领 / 某编队）→ 选编队 → 应用；
     * 第 1 队全员阵亡 → 第 2 队改回跟随我并通知；领袖独自过门的出门记录不给跟随编队的兵用
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_cmd_40", structure = "fakesoldiers-gametest:arena_open", maxTicks = 2400)
    public void ac_cmd_40_follow_squad(GameTestHelper ctx) {
        List<String> s = new ArrayList<>();
        int[] from = {0};
        run(ctx, 40040, "gt_sq40_lead", new TroopFixture[]{S, S, S, S, S}, new Steps()
                .idle(10)
                .once("setup", p -> {
                    s.addAll(in(Squad.POOL_SOLDIER));
                    ok(ctx, p, "squad assign " + s.get(0) + " 1");
                    ok(ctx, p, "squad assign " + s.get(1) + " 1");
                    ok(ctx, p, "squad assign " + s.get(2) + " 2");
                    ok(ctx, p, "squad assign " + s.get(3) + " 2");
                    ok(ctx, p, "squad assign " + s.get(4) + " 3");
                    ok(ctx, p, "army order follow 1 @2");
                    ctx.assertTrue(sq(2).following() == 1 && sq(1).following() == 0, "AC-CMD-40: follow " + sq(2).state);
                    // ② 成环、自环、空编队
                    no(ctx, p, "army order follow 2 @1", "第 2 队已经（间接）跟随第 1 队，不能互相跟随");
                    ok(ctx, p, "army order follow 2 @3");
                    int seq = sq(1).seq;
                    no(ctx, p, "army order follow 3 @1", "第 3 队已经（间接）跟随第 1 队，不能互相跟随");
                    no(ctx, p, "army order follow 1 @1", "不能跟随自己");
                    no(ctx, p, "army order follow 7 @1", "第 7 队是空的");
                    ctx.assertTrue(sq(1).seq == seq && sq(1).following() == 0, "AC-CMD-40 ②: refused changed squad 1 " + sq(1).state);
                    ok(ctx, p, "army order follow @3");
                })
                .then("anchor", LeaderDraws.HEAR_MAX + 40, (p, dt) -> {
                    for (int i = 2; i < 4; i++) {
                        BotUnit u = NullArmy.units().get(key(s.get(i)));
                        if (u == null || BrainProbe.of(u).legacy("view",io.github.noncontextual.playerecho.brain.core.OrderView.class) == null || BrainProbe.of(u).legacy("view.anchor()",io.github.noncontextual.playerecho.brain.core.OrderView.Anchor.class) != io.github.noncontextual.playerecho.brain.core.OrderView.Anchor.POINT || u.anchor == null) return false;
                    }
                    BotUnit u = NullArmy.units().get(key(s.get(2)));
                    UnitOrders.Pt c = sq(1).centreNow.get(WorldScope.id(p));
                    if (c == null) return false;
                    ctx.assertTrue(Math.abs(u.anchor.pos().x() - c.x()) < 1e-9 && Math.abs(u.anchor.pos().z() - c.z()) < 1e-9 || sq(1).centreTick != ctx.getLevel().getServer().getTickCount(),
                            "AC-CMD-40 ①: anchor " + u.anchor.pos() + " vs centre " + c);
                    // 中心 = 第 1 队成员（都在地面）的平均位置，误差只来自这一 tick 内的移动
                    Vec3 a = player(ctx, key(s.get(0))).position(), b = player(ctx, key(s.get(1))).position();
                    // 一名在跳（不在地面）时中心只算另一名
                    double d = Math.min(Math.hypot((a.x + b.x) / 2 - c.x(), (a.z + b.z) / 2 - c.z()), Math.min(Math.hypot(a.x - c.x(), a.z - c.z()), Math.hypot(b.x - c.x(), b.z - c.z())));
                    ctx.assertTrue(d < 1.0, "AC-CMD-40 ①: centre " + c + " vs " + a + " " + b);
                    ctx.assertTrue(u.portalLead() == null, "AC-CMD-40 ④: squad follower has portal lead " + u.portalLead());
                    return true;
                })
                .once("leader walks off", p -> p.teleportTo(p.getX(), p.getY(), p.getZ() + 30))
                .then("follow chain", 600, (p, dt) -> {
                    Vec3 l = p.position();
                    for (int i = 0; i < 2; i++) if (LeaderOrderGameTests.horiz(player(ctx, key(s.get(i))).position(), l) > 8) return false;
                    UnitOrders.Pt c = sq(1).centreNow.get(WorldScope.id(p));
                    if (c == null) return false;
                    for (int i = 2; i < 4; i++) if (LeaderOrderGameTests.horiz(player(ctx, key(s.get(i))).position(), LeaderOrderGameTests.v(c)) > 12) return false;
                    return true;
                })
                .once("panel two steps", p -> {
                    GtEvents.logging = true;
                    OrderFixtures.restoreGroup(p, new LeaderDispatcher.Group("null", "2"));
                    GtEvents.LOG.clear();
                    // 跟随第 2 队 → 只选第 2 队 → 应用：自己跟随自己被拒、留在选编队页、什么都不发
                    StrikePanel.open(p);
                    p.containerMenu.clicked(PanelFixtures.slot(StrikePanel.View.MAIN, StrikePanel.Control.MOVE_FOLLOW), 0, ClickType.PICKUP, p);
                    followSquadDraft(ctx, p, 2);
                    SquadPanel h = sp(ctx, p);
                    h = tap(ctx, p, SquadPanel.CLEAR);
                    h = squad(ctx, p, h, 2);
                    ctx.assertTrue(nm(at(h, SquadPanel.CONFIRM)).equals(PanelFlow.APPLY), "AC-CMD-40 ⑤: " + nm(at(h, SquadPanel.CONFIRM)));
                    h = tap(ctx, p, SquadPanel.CONFIRM);
                    ctx.assertTrue(h != null && PanelFixtures.mode(h) == SquadPanel.Mode.PICK && GtEvents.LOG.isEmpty(), "AC-CMD-40: a squad cannot follow itself " + log());
                    // 返回 = 退一步：选编队页 → 跟随某编队页 → 跟谁页 → 首领 = 进选编队页：第 2 队已按上次的选择选好（守则 5）→ 应用 = 跟随我
                    tap(ctx, p, SquadPanel.BACK6);
                    ctx.assertTrue(p.containerMenu instanceof LeaderChoices, "AC-CMD-40 ⑤: picker back goes to the 跟随某编队 page: " + p.containerMenu);
                    p.containerMenu.clicked(((LeaderChoices) p.containerMenu).backSlot(), 0, ClickType.PICKUP, p);
                    pickChoice(ctx, p, "首领");
                    ctx.assertTrue(SquadPanel.ui(p).squads.equals(Set.of(2)), "AC-CMD-40 ⑤: the picker remembers the last pick " + SquadPanel.ui(p).squads);
                    tap(ctx, p, SquadPanel.CONFIRM);
                    ctx.assertTrue(log().equals(List.of("null order follow @2")) && sq(2).following() == 0, "AC-CMD-40 ⑤: follow me " + log());
                    ctx.assertTrue(p.containerMenu instanceof StrikePanel m && m.view() == StrikePanel.View.MAIN, "AC-CMD-40 ⑤: 应用到编队 returns to the main panel");
                    GtEvents.LOG.clear();
                    p.containerMenu.clicked(PanelFixtures.slot(StrikePanel.View.MAIN, StrikePanel.Control.MOVE_FOLLOW), 0, ClickType.PICKUP, p);
                    followSquadDraft(ctx, p, 1);
                    tap(ctx, p, SquadPanel.CONFIRM);
                    ctx.assertTrue(log().equals(List.of("null order follow 1 @2")) && sq(2).following() == 1, "AC-CMD-40 ⑤: follow 1 " + log());
                    ctx.assertTrue(p.containerMenu instanceof StrikePanel, "AC-CMD-40 ⑤: not back on main " + p.containerMenu);
                    p.closeContainer();
                    from[0] = GtEvents.notifications.size();
                    SquadTemplateGameTests.kill(ctx, List.of(key(s.get(0)), key(s.get(1))));
                })
                .then("target emptied", 100, (p, dt) -> {
                    if (!in(1).isEmpty()) return false;
                    ctx.assertTrue(sq(2).following() == 0 && sq(2).state.order().type().equals("follow"), "AC-CMD-40 ③: squad 2 " + sq(2).state);
                    ctx.assertTrue(LeaderOrderGameTests.bar(from[0]).contains("第 1 队已空，第 2 队改为跟随你"), "AC-CMD-40 ③: bar " + LeaderOrderGameTests.bar(from[0]));
                    return true;
                })
                .once("done", p -> SoldierGameTests.log("AC-CMD-40 pass: anchor = squad 1 grounded centre (POINT), chain follows after leader moves 30, cycle / self / empty refused, panel two-step, emptied target -> follow me + notice")));
    }

    /** 两种建队入口都从列表末尾进入；模板建队只绑定并从池里调（11-08 起不进生成页），普通队多选头像建到最小空编号。 */
    @GameTest(environment = "fakesoldiers-gametest:ac_tpl_9b", structure = "fakesoldiers-gametest:arena_open", maxTicks = 800)
    public void ac_tpl_9b_screen(GameTestHelper ctx) {
        run(ctx, 31091, "gt_tpl9b_lead", new TroopFixture[]{S, S, S}, new Steps().idle(10).once("new squads", p -> {
            army().idlefill = false;
            ok(ctx, p, GtFixtures.template("突击组", Position.bot(io.github.noncontextual.playerecho.army.TroopFixture.of("null", "soldier").bot, 1)));
            GtEvents.logging = true; GtEvents.LOG.clear();
            SquadPanel h = newTeam(ctx, p);
            ctx.assertTrue(PanelFixtures.view(h) == SquadPanel.View.NEW, "AC-TPL-9 new type choice");
            h = tap(ctx, p, 0);
            ctx.assertTrue(PanelFixtures.view(h) == SquadPanel.View.TEMPLATES && nm(at(h, 0)).equals("模板：突击组"), "AC-TPL-9 templates");
            h.clicked(0, 0, ClickType.PICKUP, p);
            // 编队只管编队（作者 11-08）：模板建队只占号、绑定、从池里调合适的兵，不进生成页
            ctx.assertTrue(sq(1).template != null && in(1).size() == 1 && log().equals(List.of("null squad new 突击组 1")), "template squad binds and pulls from the pool " + log());
            ctx.assertTrue(p.containerMenu instanceof SquadPanel m && PanelFixtures.view(m) == SquadPanel.View.MEMBERS && SquadPanel.ui(p).squad == 1, "template squad opens its members, not generation");
            ctx.assertTrue(NullStrike.settings(p).fillScope == -1 && StrikeDrafts.draftSettings(p).fillScope == -1, "no generation draft from the squad screen");
            h = (SquadPanel) p.containerMenu;
            for (int slot = SquadPanel.HEADS; slot < 54; slot++)
                ctx.assertTrue(!nm(at(h, slot)).equals("填入缺额"), "members page has no generate entry at " + slot);

            SquadPanel.openMembers(p, 1);
            List<String> rest = new ArrayList<>(in(Squad.POOL_SOLDIER));
            h = newTeam(ctx, p); h = tap(ctx, p, 1);
            ctx.assertTrue(PanelFixtures.view(h) == SquadPanel.View.NORMAL && at(h, SquadPanel.CONFIRM).is(Items.GRAY_STAINED_GLASS_PANE), "AC-TPL-9 normal empty");
            h = tap(ctx, p, headOf(h, rest.get(0))); h = tap(ctx, p, headOf(h, rest.get(1)));
            ctx.assertTrue(SquadPanel.ui(p).picked.size() == 2, "AC-TPL-9 normal multi-select");
            GtEvents.LOG.clear();
            h = tap(ctx, p, SquadPanel.CONFIRM);
            ctx.assertTrue(sq(2).template == null && in(2).size() == 2 && log().size() == 2, "AC-TPL-9 normal new " + log());
            ctx.assertTrue(PanelFixtures.view(h) == SquadPanel.View.MEMBERS && SquadPanel.ui(p).squad == 2 && SquadPanel.ui(p).picked.isEmpty(), "AC-TPL-9 normal members");
            h = tap(ctx, p, SquadPanel.BACK6);
            ctx.assertTrue(PanelFixtures.mode(h) == SquadPanel.Mode.BROWSE && PanelFixtures.squadCellIndex(h, 2) == PanelFixtures.squadCellIndex(h, 1) + 1, "AC-TPL-9 list grouping");
            sq(1).template = new Squad.Binding(p.getUUID(), new SquadTemplates.Template("分页", java.util.List.of(Position.bot(io.github.noncontextual.playerecho.army.TroopFixture.of("null", "soldier").bot, 50))));
            h = squad(ctx, p, h, 1);
            ctx.assertTrue(h.pages() == 2 && PanelFixtures.head(h, 0) != null, "AC-TPL-9 member pagination");
            ItemStack firstHead = at(h, 0).copy();
            h.clicked(0, 0, ClickType.SWAP, p);
            ctx.assertTrue(h.getCarried().isEmpty() && ItemStack.isSameItemSameComponents(firstHead, at(h, 0))
                    && h.quickMoveStack(p, 0).isEmpty(), "AC-TPL-9 cannot take heads");
            h = tap(ctx, p, SquadPanel.NEXT);
            ctx.assertTrue(nm(at(h, 0)).equals("缺 NULL 士兵") && PanelFixtures.head(h, 0) == null, "AC-TPL-9 missing slots page: " + nm(at(h, 0)));
            h = tap(ctx, p, SquadPanel.PREV);
            ctx.assertTrue(PanelFixtures.head(h, 0) != null, "AC-TPL-9 previous page");
            h = tap(ctx, p, SquadPanel.BACK6);
            for (int n = 3; n <= Squad.NUMBERED; n++) sq(n).template = new Squad.Binding(p.getUUID(), new SquadTemplates.Template("满", java.util.List.of(Position.bot(io.github.noncontextual.playerecho.army.TroopFixture.of("null", "soldier").bot, 1))));
            h.refresh();
            int newSlot = PanelFixtures.squadCellIndex(h, -2);
            ctx.assertTrue(at(h, newSlot).is(Items.GRAY_STAINED_GLASS_PANE) && lo(at(h, newSlot)).startsWith(StrikePanel.unavailable(SquadPanel.NO_NUMBER)), "AC-TPL-9 no free number");  // 守则 15（作者 11-17）：原因在第一行、与点击动作栏同一句
            GtEvents.LOG.clear();
            h = tap(ctx, p, newSlot);
            ctx.assertTrue(PanelFixtures.view(h) == SquadPanel.View.ASSIGN && GtEvents.LOG.isEmpty(), "AC-TPL-9 disabled new click");
            var added = new ArrayList<String>();
            for (int n : Squad.poolNos(army().faction)) {
                String account = Squad.auxiliaryAccount(n);
                if (account == null) continue;
                String key = account.toLowerCase(Locale.ROOT);
                if (army().members.putIfAbsent(key, n) == null) added.add(key);
            }
            try {
                var picked = new java.util.concurrent.atomic.AtomicReference<SquadPanel.Picked>();
                SquadPanel.openPick(p, new SquadPanel.Pending("page-test", "", "核对编队分页", picked::set, null), Set.of(), false);
                h = sp(ctx, p);
                int auxiliary = Squad.auxiliaryPool("Wemmbu");
                // 编号最大的外援单人队（导入账号排在最后，ysr 已不在 Bot 目录里）
                int imported = java.util.Arrays.stream(Squad.poolNos(army().faction)).filter(Squad::isAuxiliaryPool).max().orElse(-1);
                int pages = Math.ceilDiv(Squad.POOLS.length + Squad.NUMBERED, SquadPanel.HEADS);
                int card = PanelFixtures.squadCellIndex(h, auxiliary);
                ctx.assertTrue(auxiliary > 63 && h.pages() == pages && pages > 2 && card >= 0
                        && nm(at(h, SquadPanel.PAGE_LABEL)).equals(io.github.noncontextual.playerecho.ui.PanelClick.pageLabel(0, pages).getString()), "the first page shows an old auxiliary above slot 63");
                ctx.assertTrue(at(h, card).is(Items.PLAYER_HEAD) && lo(at(h, card)).contains("分类：人物（外援）"), "auxiliary account card uses its avatar");
                h = tap(ctx, p, card);
                for (int page = 2; page <= pages; page++) {
                    h = tap(ctx, p, SquadPanel.NEXT);
                    ctx.assertTrue(nm(at(h, SquadPanel.PAGE_LABEL)).equals(io.github.noncontextual.playerecho.ui.PanelClick.pageLabel(page - 1, pages).getString()), "page indicator follows the navigation");
                    if (PanelFixtures.squadCellIndex(h, imported) >= 0) h = squad(ctx, p, h, imported);
                }
                h = squad(ctx, p, h, Squad.NUMBERED);
                h = tap(ctx, p, SquadPanel.NEXT);
                ctx.assertTrue(nm(at(h, PanelFixtures.squadCellIndex(h, auxiliary))).startsWith("✔ "), "first-page pick survives selecting squads on later pages");
                tap(ctx, p, SquadPanel.CONFIRM);
                ctx.assertTrue(imported > auxiliary && picked.get() != null && picked.get().scope().equals(SquadScope.of(Set.of(auxiliary, imported, Squad.NUMBERED))),
                        "confirm keeps cross-page picks including the last imported squad slot: imported " + imported + ", picked " + picked.get());
            } finally {
                added.forEach(army().members::remove);
            }
            p.closeContainer();
        }));
    }
}
