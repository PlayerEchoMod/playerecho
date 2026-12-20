package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.ArmyFixtures;
import io.github.noncontextual.playerecho.ui.PanelFixtures;
import io.github.noncontextual.playerecho.army.Players;
import io.github.noncontextual.playerecho.unit.Position;
import io.github.noncontextual.playerecho.ui.StrikeTemplatePage;
import io.github.noncontextual.playerecho.ui.LeaderChoices;
import io.github.noncontextual.playerecho.ui.PanelClick;
import io.github.noncontextual.playerecho.ui.SquadPanel;
import io.github.noncontextual.playerecho.ui.StrikePanel;
import io.github.noncontextual.playerecho.ui.StrikeDrafts;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderArmyFile;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.StagedBots;
import io.github.noncontextual.playerecho.army.Dismissal;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.army.Squad;
import io.github.noncontextual.playerecho.army.SquadOps;
import io.github.noncontextual.playerecho.army.SquadTemplates;
import io.github.noncontextual.playerecho.army.Tokens;
import io.github.noncontextual.playerecho.deploy.NullStrike;
import io.github.noncontextual.playerecho.deploy.Staging;
import io.github.noncontextual.playerecho.deploy.StrikeSettings;
import io.github.noncontextual.playerecho.unit.LeaderDraws;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.unit.UnitCap;
import io.github.noncontextual.playerecho.unit.UnitOrders;
import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.world.WorldState;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/** 编队模板第一刀的验收（design/squad_templates.md §11，AC-TPL-1…8 与 AC-TPL-9 的命令部分） */
public class SquadTemplateGameTests {
    private static final TroopFixture S = TroopFixture.SOLDIER, G = TroopFixture.GENERAL, C = TroopFixture.COMMANDER;
    private static final int LEFT = 0, RIGHT = 1;

    @GameTest(environment = "fakesoldiers-gametest:ac_kit_era_pinned_spawn", structure = "fakesoldiers-gametest:arena", maxTicks = 500)
    public void ac_kit_era_pinned_spawn(GameTestHelper ctx) {
        var selected = new GtFixtures.Account("SargeLAW", "preset:person:SargeLAW.missions");
        var server = ctx.getLevel().getServer();
        var law = LeaderArmy.of("law");
        String key = selected.nick().toLowerCase(java.util.Locale.ROOT);
        long[] began = {-1};
        LeaderPanelGameTests.run(ctx, "gt_era_pin", (leader, tick) -> {
            boolean done = true;
            try {
                // 前面批次留下的 LettuceK 召唤占着 SargeLAW 这个固定名：先撤掉，等名字空出来再开始
                if (tick == 0) io.github.noncontextual.playerecho.boss.BossSummons.removeAll(server);
                if (began[0] < 0) {
                    if (BotSpawning.nameTaken(server, selected.nick())) {
                        ctx.assertTrue(tick < 150, "a leftover SargeLAW never logged off");
                        done = false;
                        return false;
                    }
                    began[0] = tick;
                    leader.getInventory().clearContent();
                    var claim = Tokens.claim(leader, law, false, false);
                    ctx.assertTrue(claim.done(), "claim LAW for the template editor");
                    leader.getInventory().setItem(0, claim.token());
                    StrikePanel.select(leader, law);
                    StrikeTemplatePage.openTemplateList(leader);
                    int emptyTemplate = GtFixtures.menuSlot(leader, "空模板");
                    ctx.assertTrue(emptyTemplate >= 0, "template list offers an empty template");
                    GtFixtures.click(leader, emptyTemplate);
                    // 模板行按这一行当前的 Bot 命名（lettucek.json 里 SargeLAW 行是 preset:person:SargeLAW.bot）
                    int slot = GtFixtures.menuSlot(leader, Players.bot(leader.getUUID(), "preset:person:SargeLAW.bot").name());
                    ctx.assertTrue(slot >= 0, "template lists the SargeLAW account: " + leader.containerMenu.slots.stream().map(c -> c.getItem().getHoverName().getString()).filter(n -> !n.isBlank()).toList());
                    GtFixtures.click(leader, slot, RIGHT);
                    GtFixtures.chooseBotRef(ctx, leader, selected.bot());
                    var template = SquadTemplates.of(leader.getUUID(), "law").getFirst();
                    ctx.assertTrue(selected.row().equals(template.account(selected.slot())), "template saves the exact Bot on the LAW account");
                    var bound = LeaderOrderGameTests.say(leader, "playerecho squad law new " + template.name() + " 7");
                    ctx.assertTrue(bound.result() == 1, "bind template: " + bound.text());
                    var generated = LeaderOrderGameTests.say(leader, "playerecho army law stage fill 7");
                    ctx.assertTrue(generated.result() == 1, "generate template: " + generated.text());
                }
                var unit = NullArmy.units().get(key);
                var body = unit == null ? null : server.getPlayerList().getPlayer(unit.id);
                ctx.assertTrue(tick - began[0] < 200, "the template person never came online");
                if (body == null) {
                    done = false;
                    return false;
                }
                var kit = Kits.effective(server, selected.kit());
                int books = kit.stream().filter(stack -> stack.is(Items.WRITABLE_BOOK)).mapToInt(ItemStack::getCount).sum();
                int received = Kits.snapshot(body).stream().filter(stack -> stack.is(Items.WRITABLE_BOOK)).mapToInt(ItemStack::getCount).sum();
                var seat = unit.spec.placement();
                ctx.assertTrue(LeaderArmy.ofUnit(unit) == law && law.squadOf(key) == 7
                        && seat.matches(selected.row(), selected.bot(), leader.getUUID(), false) && seat.address().squad() == 7
                        && selected.slot().equals(seat.address().row()) && TroopFixture.of(unit) == TroopFixture.execution(law.faction, seat)
                        && selected.kit().equals(unit.equipment.kit(body)), "LAW position, selected Bot and pinned equipment: army " + LeaderArmy.ofUnit(unit).faction
                        + " squad " + law.squadOf(key) + " seat " + seat + " troop " + TroopFixture.of(unit) + "/" + TroopFixture.execution(law.faction, seat)
                        + " kit " + unit.equipment.kit(body) + " want " + selected.kit());
                ctx.assertTrue(books > 0 && received == books, "the pinned era's books were issued: " + received + " / " + books);
                return true;
            } finally {
                if (done) {
                    Dismissal.dismissAll(server, law);
                    for (Squad sq : law.squads) if (sq.template != null && leader.getUUID().equals(sq.template.owner())) sq.template = null;
                    SquadTemplates.of(leader.getUUID(), "law").clear();
                }
            }
        });
    }

    // ---------------- 夹具 ----------------

    /** 按顺序跑的步骤：每步每 tick 调一次（参数 = 这一步已过的 tick），返回 true 进入下一步；超过 limit tick 判失败 */
    static final class Steps {
        interface Step {
            boolean run(ServerPlayer p, long dt);
        }

        private final List<String> names = new ArrayList<>();
        private final List<Integer> limits = new ArrayList<>();
        private final List<Step> steps = new ArrayList<>();
        private int i;
        private long start = -1;

        Steps then(String name, int limit, Step f) {
            names.add(name);
            limits.add(limit);
            steps.add(f);
            return this;
        }

        Steps once(String name, Consumer<ServerPlayer> f) {
            return then(name, 2, (p, dt) -> {
                f.accept(p);
                return true;
            });
        }

        Steps idle(int ticks) {
            return then("wait " + ticks, ticks + 2, (p, dt) -> dt >= ticks);
        }

        boolean run(GameTestHelper ctx, ServerPlayer p, long t) {
            if (i >= steps.size()) return true;
            if (start < 0) start = t;
            if (steps.get(i).run(p, t - start)) {
                i++;
                start = -1;
                return i >= steps.size();
            }
            if (t - start > limits.get(i)) throw SoldierGameTests.error(ctx, "AC-TPL step '%s' timed out after %d ticks", names.get(i), limits.get(i));
            return false;
        }
    }

    /** 一支有领袖的军队（LeaderOrderGameTests.army），结束或失败时把末地待命的兵、人物、模板与上限一并清掉 */
    static void run(GameTestHelper ctx, long seed, String lead, TroopFixture[] ranks, Steps steps) {
        MinecraftServer server = ctx.getLevel().getServer();
        SquadTemplates.clear();
        LeaderOrderGameTests.army(ctx, seed, lead, ranks, (p, t) -> {
            try {
                boolean done = steps.run(ctx, p, t);
                if (done) tidy(server);
                return done;
            } catch (RuntimeException | AssertionError e) {
                tidy(server);
                throw e;
            }
        });
    }

    static void tidy(MinecraftServer server) {
        Dismissal.dismissAll(server);
        Dismissal.dismissFighters(server);
        SquadTemplates.clear();
        if (UnitCap.get() != UnitCap.MAX) UnitCap.set(UnitCap.MAX);
    }

    static LeaderArmy army() {
        return LeaderArmy.nul();
    }

    static Squad sq(int n) {
        return army().squads[n];
    }

    /** 第 n 队的成员名（含人物、待命冻结的） */
    static List<String> in(int n) {
        List<String> l = new ArrayList<>();
        for (Map.Entry<String, Integer> e : army().members.entrySet()) if (e.getValue() == n) l.add(e.getKey());
        return l;
    }

    /** 只统计该军兵种位置，执行同一 rank 的外援另计。 */
    static List<String> ranked(int n, TroopFixture k) {
        List<String> l = new ArrayList<>();
        for (Map.Entry<String, BotUnit> e : NullArmy.units().entrySet())
            if (LeaderArmy.ofUnit(e.getValue()) == army() && GtFixtures.defaultTroop(e.getValue(), k) && army().squadOf(e.getKey()) == n && army().members.containsKey(e.getKey())) l.add(e.getKey());
        return l;
    }

    private static void draft(ServerPlayer player, Position... rows) {
        var settings = NullStrike.settings(player, army());
        settings.clearGeneration();
        settings.positions.addAll(List.of(rows));
    }

    private static java.util.Set<String> lives(int squad) {
        return in(squad).stream().map(StagedBots::life).collect(java.util.stream.Collectors.toSet());
    }

    private static void assertAccount(GameTestHelper ctx, GtFixtures.Account account, String life, int squad) {
        var unit = NullArmy.units().get(account.nick().toLowerCase(java.util.Locale.ROOT));
        ctx.assertTrue(unit != null && TroopFixture.of(unit) == null && unit.incarnation.equals(life)
                && unit.spec.placement().matches(account.row(), account.bot(), null, false)
                && LeaderArmy.ofUnit(unit) == army() && army().squadOf(account.nick()) == squad,
                account.bot() + " should retain life " + life + " in squad " + squad);
    }

    /** 全部生成的都已上线（NULL、人物与重锤手都没有待上线的） */
    static boolean settled() {
        return ArmyFixtures.pending() == 0 && ArmyFixtures.pendingFighters() == 0;
    }

    static String kind(int n) {
        return SquadTemplates.kind(sq(n), SquadOps.roster(army()));
    }

    static LeaderOrderGameTests.Said say(ServerPlayer p, String c) {
        return LeaderOrderGameTests.say(p, "playerecho " + c);
    }

    static LeaderOrderGameTests.Said ok(GameTestHelper ctx, ServerPlayer p, String c) {
        LeaderOrderGameTests.Said s = say(p, c);
        ctx.assertTrue(s.result() == 1, "AC-TPL: leader " + c + " failed: " + s.text());
        return s;
    }

    static void no(GameTestHelper ctx, ServerPlayer p, String c, String expect) {
        LeaderOrderGameTests.Said s = say(p, c);
        ctx.assertTrue(s.result() == 0 && s.text().contains(expect), "AC-TPL: leader " + c + " should be refused with '" + expect + "': " + s.result() + " " + s.text());
    }

    /** 把末地待命的兵与人物全部派到 rel（同 StrikeJob.sendOne 出门那一下） */
    static void release(GameTestHelper ctx, Vec3 rel) {
        MinecraftServer server = ctx.getLevel().getServer();
        Vec3 at = ctx.absoluteVec(rel);
        for (TroopFixture k : TroopFixture.values())
            for (String n : ArmyFixtures.staged(k)) BotSpawning.release(server, n, ctx.getLevel(), at, 0f, null);
        for (String n : ArmyFixtures.stagedFighters()) BotSpawning.release(server, n, ctx.getLevel(), at, 0f, null);
        // 人物 Bot 不是兵种（TroopFixture.of 为 null），上面两条都不列
        for (String n : ArmyFixtures.staged(null)) BotSpawning.release(server, n, ctx.getLevel(), at, 0f, null);
    }

    static void kill(GameTestHelper ctx, List<String> names) {
        for (String n : names) CritFixGameTests.kill(ctx, n);
    }

    static ServerPlayer player(GameTestHelper ctx, String name) {
        return ctx.getLevel().getServer().getPlayerList().getPlayerByName(name);
    }

    static String name(StrikePanel h, StrikePanel.Control c) {
        Component t = h.getSlot(PanelFixtures.slot(h.view(), c)).getItem().get(DataComponents.CUSTOM_NAME);
        return t == null ? "" : t.getString();
    }

    static String name(ItemStack s) {
        Component t = s.get(DataComponents.CUSTOM_NAME);
        return t == null ? "" : t.getString();
    }

    /** 军队状态页的逐队卡片 */
    static String status(GameTestHelper ctx, ServerPlayer p) {
        StrikePanel.open(p);
        // 信息格 Shift + 左键 = 各编队状态（作者 11-15「分开，信息格切换」后左键换军队）
        GtFixtures.panel(ctx, p).clicked(PanelFixtures.slot(StrikePanel.View.MAIN, StrikePanel.Control.STATUS), 0, ClickType.QUICK_MOVE, p);
        ctx.assertTrue(p.containerMenu instanceof LeaderChoices, "army status opens the card list");
        var page = (LeaderChoices) p.containerMenu;
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < page.backSlot(); i++) {
            ItemStack card = page.getSlot(i).getItem();
            if (card.is(net.minecraft.world.item.Items.BLACK_STAINED_GLASS_PANE)) continue;
            s.append(card.getHoverName().getString()).append('\n');
            String detail = LoreAsserts.text(card);
            for (String line : detail.split("\n"))
                ctx.assertTrue(!line.contains("，") && !line.contains("；") && !line.contains("、"), "status line packs several facts: " + line);
            s.append(detail);
        }
        p.closeContainer();
        return s.toString();
    }

    /** 编队成员都听到了第 n 队的当前状态（出门 / 换编队那一 tick 直接读） */
    static boolean heardCurrent(int n) {
        for (String name : in(n)) {
            BotUnit u = NullArmy.units().get(name);
            if (u == null) continue;
            if (u.heardSquad != n || u.orderHeard != sq(n).state) return false;
        }
        return true;
    }

    static final TroopFixture[] NONE = {};

    // ---------------- AC-TPL-1 ----------------

    /**
     * 模板建立与绑定：兵设置格 5、18–25 为空；template set → 分配界面模板管理格 → 模板管理格 0 名字；格 1 左 / 右键改士兵数；格 4 改 Wraith 数（改士兵不丢 Wraith）；格 5 左键切人物；格 26 回分配界面；_slicee 不在场时 squad new → 第 1 队绑定（rev3 起第 1–27 队初始都空）、
     * 待命 8 名都预定第 1 队；出门那一 tick 读第 1 队当前指令；被绑定的模板不能删；合计 0、兵种 &gt;50、不在人物表的 id、改名撞名被拒
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_tpl_1", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1500)
    public void ac_tpl_1_template_and_bind(GameTestHelper ctx) {
        run(ctx, 31001, "gt_tpl1_lead", NONE, new Steps()
                .once("set + panel", p -> {
                    ok(ctx, p, GtFixtures.template("突击组", Position.bot(io.github.noncontextual.playerecho.army.TroopFixture.of("null", "soldier").bot, 5), Position.bot(io.github.noncontextual.playerecho.army.TroopFixture.of("null", "general").bot, 1), Position.bot(io.github.noncontextual.playerecho.army.TroopFixture.of("null", "commander").bot, 1), GtFixtures.SLICEE.row()));
                    // 兵设置只管出兵（作者 11-01）：兵种与设置之间的格 5、第 3 行返回以外的格在布局里为空、画出来是填充玻璃（panel_layout_pass §3）
                    StrikePanel.openView(p, StrikePanel.View.ARMY);
                    StrikePanel army = GtFixtures.panel(ctx, p);
                    StrikePanel.Control[] al = PanelFixtures.layout(StrikePanel.View.ARMY);
                    // 「_________」人物开关接在兵种格后面（生成页第 2 行，design/panel_rules.md 守则 10 换成 6 行大箱子后的格位，L-103）
                    ctx.assertTrue(GtFixtures.menuSlot(p, "_________") == GtFixtures.menuSlot(p, "_slicee") + 1,
                            "AC-TPL-1: 生成 page underscore toggle follows _slicee: " + java.util.Arrays.toString(al));
                    for (int c : new int[]{20, 21, 22, 23, 25})
                        ctx.assertTrue(al[c] == null && army.getSlot(c).getItem().is(net.minecraft.world.item.Items.BLACK_STAINED_GLASS_PANE), "AC-TPL-1: 兵设置 cell " + c + " not empty: " + al[c]);
                    // 分配界面模板管理格 → 模板管理子面板
                    SquadPanel.openAssign(p);
                    ctx.assertTrue(p.containerMenu instanceof SquadPanel, "AC-TPL-1: assign screen did not open: " + p.containerMenu);
                    SquadPanel sp = (SquadPanel) p.containerMenu;
                    String mgr = LoreAsserts.text(sp.getSlot(SquadPanel.TPL_MGR).getItem());
                    ctx.assertTrue(name(sp.getSlot(SquadPanel.TPL_MGR).getItem()).equals("模板设置") && mgr.contains("闲散 Bot 补缺：开\n"), "AC-TPL-1: cell " + SquadPanel.TPL_MGR + " " + mgr);
                    sp.clicked(SquadPanel.TPL_MGR, LEFT, ClickType.PICKUP, p);
                    ctx.assertTrue(p.containerMenu instanceof LeaderChoices, "AC-TPL-1: template list");
                    p.containerMenu.clicked(GtFixtures.choice(p, 0), LEFT, ClickType.PICKUP, p);
                    StrikePanel h = GtFixtures.panel(ctx, p);
                    ctx.assertTrue(h.view() == StrikePanel.View.TEMPLATES && h.getRowCount() == 6, "AC-TPL-1: template editor (large chest, rule 10) opened " + h.view());
                    ctx.assertTrue(name(h, StrikePanel.Control.TPL_PICK).equals("模板") && "突击组".equals(LoreAsserts.current(h.getSlot(PanelFixtures.slot(StrikePanel.View.TEMPLATES, StrikePanel.Control.TPL_PICK)).getItem())), "AC-TPL-1: cell 0 " + name(h, StrikePanel.Control.TPL_PICK) + " / " + LoreAsserts.text(h, StrikePanel.Control.TPL_PICK));
                    h = GtFixtures.click(ctx, p, StrikePanel.Control.TPL_SOLDIERS, LEFT);
                    ctx.assertTrue(name(h, StrikePanel.Control.TPL_SOLDIERS).equals("NULL 士兵") && "6".equals(LoreAsserts.current(h.getSlot(PanelFixtures.slot(StrikePanel.View.TEMPLATES, StrikePanel.Control.TPL_SOLDIERS)).getItem())) && SquadTemplates.find(p.getUUID(), "null", "突击组").count(io.github.noncontextual.playerecho.army.TroopFixture.SOLDIER.bot) == 6,
                            "AC-TPL-1: cell 1 left " + name(h, StrikePanel.Control.TPL_SOLDIERS));
                    h = GtFixtures.click(ctx, p, StrikePanel.Control.TPL_SOLDIERS, RIGHT);
                    ctx.assertTrue(name(h, StrikePanel.Control.TPL_SOLDIERS).equals("NULL 士兵") && "5".equals(LoreAsserts.current(h.getSlot(PanelFixtures.slot(StrikePanel.View.TEMPLATES, StrikePanel.Control.TPL_SOLDIERS)).getItem())), "AC-TPL-1: cell 1 right " + name(h, StrikePanel.Control.TPL_SOLDIERS));
                    h = GtFixtures.click(ctx, p, StrikePanel.Control.TPL_WRAITHS, LEFT);
                    ctx.assertTrue(name(h, StrikePanel.Control.TPL_WRAITHS).equals(TroopFixture.WRAITH.label) && "1".equals(LoreAsserts.current(h.getSlot(PanelFixtures.slot(StrikePanel.View.TEMPLATES, StrikePanel.Control.TPL_WRAITHS)).getItem())) && SquadTemplates.find(p.getUUID(), "null", "突击组").count(io.github.noncontextual.playerecho.army.TroopFixture.WRAITH.bot) == 1,
                            "AC-TPL-1: cell 4 left " + name(h, StrikePanel.Control.TPL_WRAITHS));
                    h = GtFixtures.click(ctx, p, StrikePanel.Control.TPL_SOLDIERS, LEFT);
                    ctx.assertTrue(SquadTemplates.find(p.getUUID(), "null", "突击组").count(io.github.noncontextual.playerecho.army.TroopFixture.WRAITH.bot) == 1, "AC-TPL-1: soldier edit dropped the wraith count");
                    h = GtFixtures.click(ctx, p, StrikePanel.Control.TPL_SOLDIERS, RIGHT);
                    h = GtFixtures.click(ctx, p, StrikePanel.Control.TPL_WRAITHS, RIGHT);
                    ctx.assertTrue(name(h, StrikePanel.Control.TPL_WRAITHS).equals(TroopFixture.WRAITH.label) && "0".equals(LoreAsserts.current(h.getSlot(PanelFixtures.slot(StrikePanel.View.TEMPLATES, StrikePanel.Control.TPL_WRAITHS)).getItem())), "AC-TPL-1: cell 4 right " + name(h, StrikePanel.Control.TPL_WRAITHS));
                    // 左键移除位置，右键从 Bot 目录重新指定。
                    h = GtFixtures.click(ctx, p, StrikePanel.Control.TPL_POSITION, LEFT);
                    ctx.assertTrue(name(h, StrikePanel.Control.TPL_POSITION).equals("_slicee")
                            && LoreAsserts.text(h.getSlot(PanelFixtures.slot(StrikePanel.View.TEMPLATES, StrikePanel.Control.TPL_POSITION)).getItem()).contains("模板：未加入"),
                            "AC-TPL-1: person cell " + name(h, StrikePanel.Control.TPL_POSITION));
                    h.clicked(PanelFixtures.slot(StrikePanel.View.TEMPLATES, StrikePanel.Control.TPL_POSITION), RIGHT, ClickType.PICKUP, p);
                    ctx.assertTrue(p.containerMenu instanceof io.github.noncontextual.playerecho.ui.BotPanel, "AC-TPL-1: position opens Bot selection");
                    GtFixtures.chooseBotRef(ctx, p, GtFixtures.SLICEE.bot());
                    h = GtFixtures.panel(ctx, p);
                    ctx.assertTrue(name(h, StrikePanel.Control.TPL_POSITION).equals("✔ _slicee")
                            && LoreAsserts.text(h.getSlot(PanelFixtures.slot(StrikePanel.View.TEMPLATES, StrikePanel.Control.TPL_POSITION)).getItem()).contains("模板：1 名"),
                            "AC-TPL-1: selecting a Bot restores the row " + name(h, StrikePanel.Control.TPL_POSITION));
                    ctx.assertTrue(SquadTemplates.find(p.getUUID(), "null", "突击组").positions().equals(List.of(
                            Position.bot(io.github.noncontextual.playerecho.army.TroopFixture.of("null", "soldier").bot, 5), Position.bot(io.github.noncontextual.playerecho.army.TroopFixture.of("null", "general").bot, 1), Position.bot(io.github.noncontextual.playerecho.army.TroopFixture.of("null", "commander").bot, 1),
                            GtFixtures.SLICEE.row())), "AC-TPL-1: command and editor preserve the ordered positions");
                    ItemStack idle = h.getSlot(PanelFixtures.slot(StrikePanel.View.TEMPLATES, StrikePanel.Control.IDLEFILL)).getItem();
                    ctx.assertTrue(name(idle).equals("闲散 Bot 补缺") && "开".equals(LoreAsserts.current(idle)), "AC-TPL-7: cell 13 " + LoreAsserts.dump(idle)); // 守则 16 的 2B
                    h.clicked(PanelFixtures.slot(StrikePanel.View.TEMPLATES, StrikePanel.Control.BACK), LEFT, ClickType.PICKUP, p);
                    ctx.assertTrue(p.containerMenu instanceof LeaderChoices, "AC-TPL-1: back to template list");
                    p.containerMenu.clicked(PanelClick.BACK, LEFT, ClickType.PICKUP, p);
                    ctx.assertTrue(p.containerMenu instanceof SquadPanel s2 && PanelFixtures.view(s2) == SquadPanel.View.ASSIGN, "AC-TPL-1: cell 26 went to " + p.containerMenu);
                    p.closeContainer();
                    ctx.assertTrue(!ArmyFixtures.presentSpec(GtFixtures.SLICEE.nick()), "AC-TPL-1: _slicee already present");
                    // 编队命令只占号绑定、从池里调（池空）；生成走生成命令 army stage fill（作者 11-08）
                    LeaderOrderGameTests.Said s = ok(ctx, p, "squad new 突击组");
                    ctx.assertTrue(s.text().contains("第 1 队 突击组：人数 0/8") && s.text().contains(SquadOps.GO_GENERATE) && Staging.count() == 0, "AC-TPL-1: squad new reply " + s.text());
                    s = ok(ctx, p, "army stage fill 1");
                    ctx.assertTrue(s.text().contains("填入缺额：待命 8 名"), "AC-TPL-1: stage fill reply " + s.text());
                    ctx.assertTrue(sq(1).template != null && sq(1).template.tpl().name().equals("突击组") && Staging.count() == 8, "AC-TPL-1: squad 1 " + sq(1).template + " staged " + Staging.count());
                })
                .then("online", 600, (p, dt) -> settled() && in(1).size() == 8)
                .once("check + release", p -> {
                    ctx.assertTrue(ranked(1, S).size() == 5 && ranked(1, G).size() == 1 && ranked(1, C).size() == 1 && in(1).contains("_slicee"), "AC-TPL-1: squad 1 " + in(1));
                    ctx.assertTrue(lives(1).size() == 8 && !lives(1).contains(null), "AC-TPL-1: one life per filled place");
                    for (String name : in(1)) {
                        var seat = StagedBots.placement(name);
                        var address = seat.address();
                        ctx.assertTrue(address.squad() == 1 && "突击组".equals(address.template())
                                && address.row().equals(seat.account() == null ? seat.bot() : seat.account()),
                                "template row for " + name + ": " + address);
                    }
                    ok(ctx, p, "army order area ~ ~ ~ @1");
                    release(ctx, new Vec3(40.5, 1, 30.5));
                })
                .then("heard", 20, (p, dt) -> {
                    if (dt == 19) for (String name : in(1)) {
                        BotUnit u = NullArmy.units().get(name);
                        if (u != null && (u.heardSquad != 1 || u.orderHeard != sq(1).state))
                            SoldierGameTests.log("AC-TPL-1 not heard: %s squad=%d heard=%s current=%s standalone=%s held=%s online=%s", name, u.heardSquad, u.orderHeard, sq(1).state, u.standalone(),
                                    u.command.held(), p.level().getServer().getPlayerList().getPlayer(u.id) != null);
                    }
                    return dt >= 3 && heardCurrent(1);
                })
                .once("delete + refusals", p -> {
                    for (String n : in(1)) {
                        BotUnit u = NullArmy.units().get(n);
                        if (u != null) ctx.assertTrue(u.orderHeard.order().type().equals("hold"), "AC-TPL-1: " + n + " reads " + u.orderHeard);
                    }
                    no(ctx, p, "squad template delete 突击组", "仍绑定 第 1 队");
                    ok(ctx, p, GtFixtures.template("乙", Position.bot(io.github.noncontextual.playerecho.army.TroopFixture.of("null", "soldier").bot, 1)));
                    no(ctx, p, "squad template rename 乙 突击组", "已有模板");
                    no(ctx, p, GtFixtures.template("零"), "合计至少 1");
                    no(ctx, p, GtFixtures.template("多", Position.bot(io.github.noncontextual.playerecho.army.TroopFixture.of("null", "soldier").bot, SquadTemplates.MAX_COUNT), Position.bot(io.github.noncontextual.playerecho.army.TroopFixture.of("null", "general").bot, 1)), "位置无效");
                    no(ctx, p, GtFixtures.template("怪", Position.bot(io.github.noncontextual.playerecho.army.TroopFixture.of("null", "soldier").bot, 1), Position.bot("preset:nobody", 1)), "positions[preset:nobody].bot 无效");
                    SoldierGameTests.log("AC-TPL-1 pass: 兵设置 8/18-26 empty, assign 52 -> 模板管理 cells 0/1/4/5/13/26, squad new -> squad 1 bound with no generation, stage fill -> 8 staged (incl. _slicee), released units read squad 1, delete/dup/0/over-cap/bad id refused");
                }));
    }

    // ---------------- AC-TPL-2 ----------------

    /**
     * ①无自建模板时逐兵落进自己兵种的池（AC-TPL-10，状态格逐池写人数）；②闲散兵补缺关，U「士兵 2」在第 5 队、T「指挥官 1、将军 1、士兵 5」在第 7 队（缺额从池里调），
     * 士兵阵亡后普通生成 8 士兵，补齐后 5:2 / 7:5 / 池 4；③同一 tick 两次补充兵力（编队命令，只从池里调、不生成，作者 11-08）：从池里调 2 名，第二次「模板队都满员」。
     * 11-02 起池里待命的兵也可调（GenerationDraft 同口径），原「待命的池成员不被调」一条作废
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_tpl_2", structure = "fakesoldiers-gametest:arena_open", maxTicks = 2400)
    public void ac_tpl_2_fill_order(GameTestHelper ctx) {
        TroopFixture[] wave = new TroopFixture[13];
        java.util.Arrays.fill(wave, 0, 10, S);
        wave[10] = G;
        wave[11] = G;
        wave[12] = C;
        String[] stagedPool = {null};
        int[] countBefore = {0};
        run(ctx, 31002, "gt_tpl2_lead", wave, new Steps()
                .idle(10)
                .once("① pools", p -> {
                    int[] count = new int[Squad.COUNT];
                    for (Map.Entry<String, BotUnit> e : NullArmy.units().entrySet()) {
                        int no = army().squadOf(e.getKey());
                        count[no]++;
                        ctx.assertTrue(no == TroopFixture.pool(TroopFixture.of(e.getValue())), "AC-TPL-2 ①: " + e.getKey() + " " + TroopFixture.of(e.getValue()) + " in squad " + no);
                    }
                    ctx.assertTrue(count[Squad.POOL_SOLDIER] == 10 && count[Squad.POOL_GENERAL] == 2 && count[Squad.POOL_COMMANDER] == 1, "AC-TPL-2 ①: " + java.util.Arrays.toString(count));
                    String st = status(ctx, p);
                    ctx.assertTrue(st.contains("未编队：NULL 士兵\n人数：10\n") && st.contains("未编队：NULL 将军\n人数：2\n") && st.contains("未编队：NULL 指挥官\n人数：1\n") && !st.contains("第 1 队"), "AC-TPL-10: status " + st);
                    ok(ctx, p, "config idlefill off");
                    ok(ctx, p, GtFixtures.template("U", Position.bot(io.github.noncontextual.playerecho.army.TroopFixture.of("null", "soldier").bot, 2)));
                    ok(ctx, p, GtFixtures.template("T", Position.bot(io.github.noncontextual.playerecho.army.TroopFixture.of("null", "soldier").bot, 5), Position.bot(io.github.noncontextual.playerecho.army.TroopFixture.of("null", "general").bot, 1), Position.bot(io.github.noncontextual.playerecho.army.TroopFixture.of("null", "commander").bot, 1)));
                    LeaderOrderGameTests.Said u = ok(ctx, p, "squad new U 5");
                    ctx.assertTrue(u.text().contains("从未编队调 2 名") && Staging.count() == 0, "AC-TPL-12: squad new did not pull from the pool: " + u.text());
                    ok(ctx, p, "squad new T 7");
                })
                .then("pulled", 100, (p, dt) -> settled() && ranked(5, S).size() == 2 && ranked(7, S).size() == 5 && ranked(7, G).size() == 1 && ranked(7, C).size() == 1)
                .once("kill soldiers of 5 and 7", p -> {
                    ctx.assertTrue(ranked(Squad.POOL_SOLDIER, S).size() == 3, "AC-TPL-2: soldier pool " + ranked(Squad.POOL_SOLDIER, S).size());
                    kill(ctx, ranked(5, S));
                    kill(ctx, ranked(7, S));
                })
                .then("dead", 200, (p, dt) -> ranked(5, S).isEmpty() && ranked(7, S).isEmpty())
                .once("② stage 8", p -> {
                    ctx.assertTrue(kind(7).contains("缺 NULL 士兵 5") && kind(5).contains("缺 NULL 士兵 2"), "AC-TPL-2 ②: " + kind(5) + " / " + kind(7));
                    draft(p, Position.bot(S.bot, 8));
                    ok(ctx, p, "army stage");
                    var result = ok(ctx, p, "army reinforce");
                    ctx.assertTrue(result.text().contains("从未编队调 7 名"), "AC-TPL-2: fill both rows from the pool " + result.text());
                })
                .then("online 2", 600, (p, dt) -> settled() && ranked(5, S).size() + ranked(7, S).size() + ranked(Squad.POOL_SOLDIER, S).size() == 11)
                .once("② check, ③ kill 2", p -> {
                    ctx.assertTrue(ranked(5, S).size() == 2 && ranked(7, S).size() == 5 && ranked(Squad.POOL_SOLDIER, S).size() == 4,
                            "AC-TPL-2 ②: squads 5/7/pool soldiers " + ranked(5, S).size() + "/" + ranked(7, S).size() + "/" + ranked(Squad.POOL_SOLDIER, S).size());
                    for (String n : ranked(Squad.POOL_SOLDIER, S)) if (BrainProbe.of(NullArmy.units().get(n)).legacy("command.held()",Boolean.class)) stagedPool[0] = n;
                    ctx.assertTrue(stagedPool[0] != null, "AC-TPL-2: no staged soldier in the pool");
                    kill(ctx, ranked(7, S).subList(0, 2));
                })
                .then("dead 2", 200, (p, dt) -> ranked(7, S).size() == 3)
                .once("③ reinforce twice", p -> {
                    int before = Staging.count();
                    countBefore[0] = NullArmy.count();
                    var pool = lives(Squad.POOL_SOLDIER);
                    var beforeLives = lives(7);
                    LeaderOrderGameTests.Said first = ok(ctx, p, "army reinforce");
                    LeaderOrderGameTests.Said second = ok(ctx, p, "army reinforce");
                    ctx.assertTrue(Staging.count() == before && NullArmy.count() == countBefore[0] && ranked(7, S).size() == 5 && first.text().contains("从未编队调 2 名"),
                            "AC-TPL-2 ③ / AC-TPL-12: reinforce should pull 2 pool soldiers without generating: staged " + (Staging.count() - before) + ", squad 7 " + ranked(7, S).size() + " " + first.text());
                    ctx.assertTrue(second.text().contains("模板队都满员"), "AC-TPL-2 ③: second reply " + second.text());
                    var pulled = lives(7);
                    pulled.removeAll(beforeLives);
                    ctx.assertTrue(pulled.size() == 2 && pool.containsAll(pulled), "AC-TPL-2: two distinct pool lives");
                    SoldierGameTests.log("AC-TPL-2 pass: ① pools 10/2/1; ② 8 soldiers -> squads 5:2 7:5 pool:4; ③ reinforce pulled 2 pool soldiers, generated none");
                }));
    }

    // ---------------- AC-TPL-3 ----------------

    /**
     * 阵亡后补兵：建队（池空，只绑定）→ 生成命令 army stage fill 7 补满 8 名；6/8 + 缺 士兵 2 → 普通生成 4 名，补齐时 2 进第 7 队 2 进未编队：士兵；
     * 再死 2 名 → 补充兵力（编队命令，只从池里调，作者 11-08）调回池里那 2 名、不生成；全员阵亡后绑定、姿态、指令都在，显示 0/8
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_tpl_3", structure = "fakesoldiers-gametest:arena_open", maxTicks = 2600)
    public void ac_tpl_3_refill(GameTestHelper ctx) {
        run(ctx, 31003, "gt_tpl3_lead", NONE, new Steps()
                .once("squad new 7", p -> {
                    army().idlefill = false;
                    ok(ctx, p, GtFixtures.template("突击组", Position.bot(io.github.noncontextual.playerecho.army.TroopFixture.of("null", "soldier").bot, 5), Position.bot(io.github.noncontextual.playerecho.army.TroopFixture.of("null", "general").bot, 1), Position.bot(io.github.noncontextual.playerecho.army.TroopFixture.of("null", "commander").bot, 1), GtFixtures.SLICEE.row()));
                    LeaderOrderGameTests.Said s = ok(ctx, p, "squad new 突击组 7");
                    ctx.assertTrue(Staging.count() == 0 && s.text().contains(SquadOps.GO_GENERATE), "AC-TPL-3: squad new generated " + Staging.count() + " " + s.text());
                    ok(ctx, p, "army stage fill 7");
                })
                .then("online", 600, (p, dt) -> settled() && in(7).size() == 8)
                .once("kill 2", p -> kill(ctx, ranked(7, S).subList(0, 2)))
                .then("dead", 200, (p, dt) -> ranked(7, S).size() == 3)
                .once("status + stage 4", p -> {
                    String st = status(ctx, p);
                    ctx.assertTrue(st.contains("第 7 队\n模板：突击组\n人数：6/8\n缺额：NULL 士兵 2\n"), "AC-TPL-3: status " + st);
                    draft(p, Position.bot(S.bot, 4));
                    ok(ctx, p, "army stage");
                    ok(ctx, p, "army reinforce");
                })
                .then("online 2", 600, (p, dt) -> settled() && ranked(7, S).size() + ranked(Squad.POOL_SOLDIER, S).size() == 7)
                .once("check, kill 2 again", p -> {
                    ctx.assertTrue(ranked(7, S).size() == 5 && ranked(Squad.POOL_SOLDIER, S).size() == 2, "AC-TPL-3: 4 soldiers -> squad 7 " + ranked(7, S).size() + ", pool " + ranked(Squad.POOL_SOLDIER, S).size());
                    kill(ctx, ranked(7, S).subList(0, 2));
                })
                .then("dead 2", 200, (p, dt) -> ranked(7, S).size() == 3)
                .once("reinforce", p -> {
                    int before = Staging.count(), units = NullArmy.count();
                    var expected = lives(7);
                    expected.addAll(lives(Squad.POOL_SOLDIER));
                    LeaderOrderGameTests.Said r = ok(ctx, p, "army reinforce");
                    ctx.assertTrue(expected.size() == 8 && lives(7).equals(expected), "AC-TPL-3: retain each survivor and both pool lives");
                    ctx.assertTrue(Staging.count() == before && NullArmy.count() == units && r.text().contains("从未编队调 2 名"), "AC-TPL-3: reinforce generated or did not pull: " + r.text());
                })
                .then("online 3", 600, (p, dt) -> settled() && ranked(7, S).size() == 5)
                .once("orders, wipe", p -> {
                    ctx.assertTrue(ranked(Squad.POOL_SOLDIER, S).isEmpty(), "AC-TPL-3: reinforce left the pool soldiers " + ranked(Squad.POOL_SOLDIER, S));
                    ok(ctx, p, "army stance passive @7");
                    ok(ctx, p, "army order area ~ ~ ~ @7");
                    kill(ctx, in(7));
                })
                .then("wiped", 300, (p, dt) -> in(7).isEmpty() && settled())
                .once("kept", p -> {
                    ctx.assertTrue(sq(7).template != null && sq(7).template.tpl().name().equals("突击组"), "AC-TPL-3: binding lost " + sq(7).template);
                    ctx.assertTrue(sq(7).state.stance().equals("passive") && sq(7).state.order().type().equals("hold"), "AC-TPL-3: state reset " + sq(7).state);
                    ctx.assertTrue(kind(7).startsWith("模板：突击组 0/8"), "AC-TPL-3: " + kind(7));
                    SoldierGameTests.log("AC-TPL-3 pass: squad new binds only, stage fill 8, 6/8 shortfall shown, 4 soldiers -> 2 + 2, reinforce pulled the 2 pool soldiers without generating, wiped squad keeps binding/stance/order: %s", kind(7));
                }));
    }

    // ---------------- AC-TPL-4 ----------------

    /** 手动队死完就没、挪空也没：①死 1 名不补；死完 → 撤销（主动交战 + 跟随我）+ 动作栏提示，之后生成不落进来；②逐个 assign … 0 放回池，最后一名走的那一 tick 撤销 */
    @GameTest(environment = "fakesoldiers-gametest:ac_tpl_4", structure = "fakesoldiers-gametest:arena_open", maxTicks = 2000)
    public void ac_tpl_4_manual_squad(GameTestHelper ctx) {
        List<String> trio = new ArrayList<>();
        int[] bar = {0};
        run(ctx, 31004, "gt_tpl4_lead", new TroopFixture[]{S, S, S}, new Steps()
                .idle(10)
                .once("assign to 9", p -> {
                    trio.addAll(in(Squad.POOL_SOLDIER));
                    for (String n : trio) ok(ctx, p, "squad assign " + n + " 9");
                    ctx.assertTrue(in(9).size() == 3 && kind(9).equals("手动 3 人"), "AC-TPL-4: " + in(9) + " " + kind(9));
                    String st = status(ctx, p);
                    ctx.assertTrue(st.contains("第 9 队\n模板：手动\n人数：3\n"), "AC-TPL-4: status " + st);
                    ok(ctx, p, "army stance passive @9");
                    ok(ctx, p, "army order area ~ ~ ~ @9");
                    CritFixGameTests.kill(ctx, trio.get(0));
                })
                .then("one dead", 200, (p, dt) -> in(9).size() == 2 && dt >= 40)
                .once("③ no refill, kill rest", p -> {
                    ctx.assertTrue(NullArmy.count() == 2 && Staging.count() == 0, "AC-TPL-4 ③: manual squad refilled (count " + NullArmy.count() + ", staged " + Staging.count() + ")");
                    ctx.assertTrue(sq(9).state.stance().equals("passive"), "AC-TPL-4: squad 9 reset while 2 left");
                    bar[0] = GtEvents.notifications.size();
                    kill(ctx, in(9));
                })
                .then("① emptied", 200, (p, dt) -> in(9).isEmpty() && dt >= 5)
                .once("① dissolved, respawn", p -> {
                    ctx.assertTrue(sq(9).state.stance().equals("active") && sq(9).state.order().type().equals("follow") && sq(9).state.temp() == null, "AC-TPL-4 ①: " + sq(9).state);
                    for (String n : trio) ctx.assertTrue(!army().points.containsKey(n), "AC-TPL-4 ①: hold point kept for " + n);
                    ctx.assertTrue(LeaderOrderGameTests.bar(bar[0]).contains("第 9 队（手动）已空，编队撤销"), "AC-TPL-4 ①: bar " + LeaderOrderGameTests.bar(bar[0]));
                    trio.clear();
                    for (int i = 0; i < 3; i++) SoldierGameTests.spawn(ctx, new Vec3(38.5 + i, 1, 26.5), 0f, S, p.getUUID());
                })
                .then("respawned", 600, (p, dt) -> settled() && in(Squad.POOL_SOLDIER).size() == 3)
                .once("② rebuild then move out", p -> {
                    ctx.assertTrue(in(9).isEmpty(), "AC-TPL-4 ①: a new soldier landed in dissolved squad 9");
                    trio.addAll(in(Squad.POOL_SOLDIER));
                    for (String n : trio) ok(ctx, p, "squad assign " + n + " 9");
                    ok(ctx, p, "army stance passive @9");
                    ok(ctx, p, "squad assign " + trio.get(0) + " 0");
                    ok(ctx, p, "squad assign " + trio.get(1) + " 0");
                    ctx.assertTrue(sq(9).state.stance().equals("passive"), "AC-TPL-4 ②: dissolved with one member left");
                    bar[0] = GtEvents.notifications.size();
                    ok(ctx, p, "squad assign " + trio.get(2) + " 0");
                    ctx.assertTrue(sq(9).state.stance().equals("active") && in(9).isEmpty(), "AC-TPL-4 ②: last move-out did not dissolve " + sq(9).state);
                    ctx.assertTrue(LeaderOrderGameTests.bar(bar[0]).contains("第 9 队（手动）已空，编队撤销"), "AC-TPL-4 ②: bar " + LeaderOrderGameTests.bar(bar[0]));
                    SoldierGameTests.log("AC-TPL-4 pass: manual squad 9 not refilled, dissolved when killed out and when moved out");
                }));
    }

    // ---------------- AC-TPL-5 ----------------

    /** 模板队补人物、不重复；在别队只显示不挪；手动队永不补；重锤手上限缺额；只有人物的队收命令时提示 */
    @GameTest(environment = "fakesoldiers-gametest:ac_tpl_5", structure = "fakesoldiers-gametest:arena_open", maxTicks = 4000)
    public void ac_tpl_5_person_slots(GameTestHelper ctx) {
        String sl = GtFixtures.SLICEE.nick();
        String[] life = {null};
        String[] a = {null};
        java.util.UUID[] id = {null};
        run(ctx, 31005, "gt_tpl5_lead", new TroopFixture[]{S, S}, new Steps()
                .idle(10)
                .once("squad new 7", p -> {
                    ok(ctx, p, GtFixtures.template("突击组", Position.bot(io.github.noncontextual.playerecho.army.TroopFixture.of("null", "soldier").bot, 1), GtFixtures.SLICEE.row()));
                    ok(ctx, p, "squad new 突击组 7");
                    ok(ctx, p, "army stage fill 7");
                    a[0] = in(Squad.POOL_SOLDIER).get(0);
                })
                .then("online", 600, (p, dt) -> settled() && in(7).size() == 2 && in(7).contains(sl))
                .once("release, ① kill _slicee", p -> {
                    release(ctx, new Vec3(40.5, 1, 30.5));
                    CritFixGameTests.kill(ctx, sl);
                })
                .then("① gone", 200, (p, dt) -> !ArmyFixtures.presentSpec(sl) && !army().members.containsKey(sl))
                .once("① reinforce", p -> {
                    ctx.assertTrue(kind(7).contains("缺：_slicee（补兵时生成）"), "AC-TPL-5 ①: " + kind(7));
                    LeaderOrderGameTests.Said s = ok(ctx, p, "army reinforce");
                    ctx.assertTrue(!ArmyFixtures.presentSpec(sl) && s.text().contains(SquadOps.GO_GENERATE), "AC-TPL-5 ①: squad reinforce must not generate _slicee: " + s.text());
                    s = ok(ctx, p, "army stage fill");
                    ctx.assertTrue(NullArmy.personCount() == 1 && ArmyFixtures.presentSpec(sl), "AC-TPL-5 ①: stage fill did not stage _slicee: " + s.text());
                })
                .then("① online", 600, (p, dt) -> settled() && army().squadOf(sl) == 7 && army().members.containsKey(sl))
                .once("② unassigned -> assigned", p -> {
                    release(ctx, new Vec3(40.5, 1, 30.5));
                    id[0] = player(ctx, sl).getUUID();
                    life[0] = StagedBots.life(sl);
                    ok(ctx, p, "squad assign " + sl + " 0");
                    ctx.assertTrue(army().squadOf(sl) == Squad.personPool("slicee"), "AC-TPL-5 ② / AC-TPL-11: assign to 0 should put _slicee into 未编队：slicee");
                    ok(ctx, p, "army reinforce");
                    ctx.assertTrue(army().squadOf(sl) == 7 && NullArmy.personCount() == 1 && player(ctx, sl).getUUID().equals(id[0]), "AC-TPL-5 ②: _slicee in squad " + army().squadOf(sl) + ", fighters " + NullArmy.personCount());
                    assertAccount(ctx, GtFixtures.SLICEE, life[0], 7);
                    // ③ 在手动第 9 队：不生成、不挪
                    ok(ctx, p, "squad assign " + a[0] + " 9");
                    ok(ctx, p, "squad assign " + sl + " 9");
                    int before = Staging.count();
                    ok(ctx, p, "army reinforce");
                    ctx.assertTrue(army().squadOf(sl) == 9 && Staging.count() == before && NullArmy.personCount() == 1, "AC-TPL-5 ③: _slicee moved or spawned (squad " + army().squadOf(sl) + ")");
                    assertAccount(ctx, GtFixtures.SLICEE, life[0], 9);
                    ctx.assertTrue(kind(7).contains("_slicee 在第 9 队") && kind(7).startsWith("模板：突击组 1/2"), "AC-TPL-5 ③: " + kind(7));
                    // ⑦ 只有人物的队：军队的 _slicee 走 NULL 兵路径（TODO 4z2e 做完），回执没有「待 4z2e」，人物进编队命令的成员枚举
                    ok(ctx, p, "squad assign " + a[0] + " 0");
                    LeaderOrderGameTests.Said f = ok(ctx, p, "army order follow @9");
                    ctx.assertTrue(!f.text().contains("4z2e"), "AC-TPL-5 ⑦: " + f.text());
                    ctx.assertTrue(army().membersOf(ctx.getLevel().getServer(), 9).stream().anyMatch(m -> m.name().equals(sl)) && army().squadOf(sl) == 9,
                            "AC-TPL-5 ⑦: army _slicee not enumerated as a squad member");
                    ok(ctx, p, "squad assign " + a[0] + " 9");
                    CritFixGameTests.kill(ctx, sl);
                })
                .then("⑤ gone", 200, (p, dt) -> !ArmyFixtures.presentSpec(sl) && !army().members.containsKey(sl))
                .once("⑤ manual never refilled", p -> {
                    ctx.assertTrue(kind(9).contains("缺：_slicee（不补充）"), "AC-TPL-5 ⑤: " + kind(9));
                    ok(ctx, p, "army stage fill");
                })
                .then("⑤ online", 600, (p, dt) -> settled() && army().members.containsKey(sl))
                .once("⑤ check, ④ prep", p -> {
                    ctx.assertTrue(army().squadOf(sl) == 7, "AC-TPL-5 ⑤: new _slicee went to squad " + army().squadOf(sl));
                    draft(p, GtFixtures.SLICEE.row());
                    CritFixGameTests.kill(ctx, sl);
                })
                .then("④ gone", 200, (p, dt) -> !ArmyFixtures.presentSpec(sl) && !army().members.containsKey(sl))
                .once("④ stage then reinforce", p -> {
                    ok(ctx, p, "army stage");
                    ctx.assertTrue(NullArmy.personCount() == 1, "AC-TPL-5 ④: stage did not stage _slicee");
                    life[0] = StagedBots.pendingLife(sl);
                    LeaderOrderGameTests.Said r = ok(ctx, p, "army stage fill");
                    ctx.assertTrue(NullArmy.personCount() == 1, "AC-TPL-5 ④: stage fill staged a second _slicee: " + r.text());
                })
                .then("④ online", 600, (p, dt) -> settled() && army().members.containsKey(sl))
                .once("④ check, ⑥ fill the cap", p -> {
                    ctx.assertTrue(army().squadOf(sl) == 7 && NullArmy.personCount() == 1, "AC-TPL-5 ④: _slicee squad " + army().squadOf(sl) + ", fighters " + NullArmy.personCount());
                    assertAccount(ctx, GtFixtures.SLICEE, life[0], 7);
                    CritFixGameTests.kill(ctx, sl);
                })
                .then("⑥ gone", 200, (p, dt) -> !ArmyFixtures.presentSpec(sl))
                .once("⑥ 12 maces", p -> {
                    for (int i = 0; i < NullArmy.MAX_FIGHTERS; i++)
                        ctx.assertTrue(GtFixtures.fighter(ctx.getLevel(), ctx.absoluteVec(new Vec3(20.5 + i, 1, 60.5)),
                                "gt_tpl_mace" + i, null, false), "queue independent Bot " + i);
                    ctx.assertTrue(NullArmy.personCount() == NullArmy.MAX_FIGHTERS, "AC-TPL-5 ⑥: fighters " + NullArmy.personCount());
                    LeaderOrderGameTests.Said r = ok(ctx, p, "army stage fill");
                    ctx.assertTrue(NullArmy.personCount() == 12 && BotSpawning.personalRoom(army()) == 0
                            && !ArmyFixtures.presentSpec(sl) && r.text().contains(shortage("7/slicee", sl, 1, "fighter_cap", 12)), "AC-TPL-5 ⑥: " + r.text());
                })
                .then("⑥ maces online", 600, (p, dt) -> settled())
                .once("done", p -> SoldierGameTests.log("AC-TPL-5 pass: ①–⑦ (respawn into template squad, assign from unassigned, show-not-move, manual never refilled, no duplicate with the slicee toggle, cap shortfall, person-only note)")));
    }

    private static String shortage(String row, String label, int missing, String limit, int cap) {
        var reason = Component.translatable("playerecho.generation." + limit, cap);
        return Component.translatable("playerecho.generation.shortage", row, label, missing, reason).getString();
    }

    // ---------------- AC-TPL-6 ----------------

    /** 上限 10，已有 5 名。按位置顺序先分配指挥官和将军，士兵行只得 3/5，另有外援 1 名。放宽后恰补 2 名。 */
    @GameTest(environment = "fakesoldiers-gametest:ac_tpl_6", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1600)
    public void ac_tpl_6_cap_shortfall(GameTestHelper ctx) {
        // 上线前失败会先清掉 PENDING，刚登录的固定名角色就无法随队遣散。保留原始回执，等上线后再验文案。
        String[] receipt = {null};
        run(ctx, 31006, "gt_tpl6_lead", new TroopFixture[]{S, S, S, S, S}, new Steps()
                .idle(10)
                .once("cap 10, squad new", p -> {
                    // 场上 5 名都亲手放进池，不被建队调走（按设计的数：上限 10、已有 5、少生成 2）
                    for (String n : in(Squad.POOL_SOLDIER)) ok(ctx, p, "squad assign " + n + " 0");
                    UnitCap.set(10);
                    ok(ctx, p, GtFixtures.template("突击组", Position.bot(C.bot, 1), Position.bot(G.bot, 1),
                            Position.bot(S.bot, 5), GtFixtures.SLICEE.row()));
                    ok(ctx, p, "squad new 突击组");
                    receipt[0] = ok(ctx, p, "army stage fill 1").text();
                    var gaps = SquadTemplates.vacancies(sq(1), SquadOps.roster(army()));
                    ctx.assertTrue(NullArmy.count() == 10 && gaps.size() == 2 && gaps.stream().allMatch(gap -> S.key.equals(gap.row().id())),
                            "AC-TPL-6: " + receipt[0] + " " + gaps);
                    ctx.assertTrue(Staging.count() == 6 && kind(1).startsWith("模板：突击组 6/8"), "AC-TPL-6: staged " + Staging.count() + " " + kind(1));
                })
                .then("online", 600, (p, dt) -> settled() && in(1).size() == 6)
                .once("raise cap, reinforce", p -> {
                    ctx.assertTrue(receipt[0].contains("待命 6 名") && receipt[0].contains(shortage("1/soldier", S.label, 2, "unit_cap", 10)),
                            "AC-TPL-6: " + receipt[0]);
                    ctx.assertTrue(ranked(1, C).size() == 1 && ranked(1, G).size() == 1 && ranked(1, S).size() == 3 && in(1).contains("_slicee"), "AC-TPL-6: " + in(1));
                    ctx.assertTrue(ranked(1, S).stream().map(n -> StagedBots.placement(n).address().index()).sorted().toList()
                            .equals(List.of(0, 1, 2)), "AC-TPL-6: first three indices of the soldier row");
                    UnitCap.set(UnitCap.MAX);
                    int before = Staging.count();
                    ok(ctx, p, "army stage fill");
                    ctx.assertTrue(Staging.count() - before == 2, "AC-TPL-6: stage fill staged " + (Staging.count() - before));
                })
                .then("online 2", 600, (p, dt) -> settled() && ranked(1, S).size() == 5)
                .once("done", p -> SoldierGameTests.log("AC-TPL-6 pass: cap 10 -> 6 staged + shortfall 2 soldiers; reinforce after raising the cap staged exactly 2")));
    }

    // ---------------- AC-TPL-7 ----------------

    /**
     * 闲散兵补缺（AC-TPL-7 / AC-TPL-12）：第 7 队缺士兵 1、将军 1，未编队：士兵里两名空闲士兵距第 7 队中心 8 格与 20 格、未编队：将军一名 12 格：开关关 200 tick 无人移动；
     * 开 60 tick 内 8 格那名士兵与那名将军进第 7 队（各回各的兵种，不跨种类）、读第 7 队当前状态、动作栏有提示，20 格那名留下；leader assign 亲手放入池的（4 格）不被吸走；
     * 未编队：slicee 里的 _slicee 不被吸走
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_tpl_7", structure = "fakesoldiers-gametest:arena_open", maxTicks = 2000)
    public void ac_tpl_7_idle_fill(GameTestHelper ctx) {
        String sl = GtFixtures.SLICEE.nick();
        List<String> f = new ArrayList<>();
        String[] r = {null, null};
        int[] bar = {0};
        Vec3 centre = new Vec3(40.5, 1, 50.5);
        run(ctx, 31007, "gt_tpl7_lead", new TroopFixture[]{S, S, S, S, S, G, G}, new Steps()
                .idle(10)
                .once("squad new 7", p -> {
                    ok(ctx, p, "config idlefill off");
                    ok(ctx, p, GtFixtures.template("T", Position.bot(io.github.noncontextual.playerecho.army.TroopFixture.of("null", "soldier").bot, 2), Position.bot(io.github.noncontextual.playerecho.army.TroopFixture.of("null", "general").bot, 1), GtFixtures.SLICEE.row()));
                    ok(ctx, p, "squad new T 7");
                    ok(ctx, p, "army stage fill 7");
                })
                .then("online", 600, (p, dt) -> settled() && in(7).size() == 4)
                .once("arrange", p -> {
                    release(ctx, centre);
                    List<String> two = ranked(7, S);
                    r[0] = two.get(0);
                    CritFixGameTests.kill(ctx, two.get(1));
                    CritFixGameTests.kill(ctx, ranked(7, G).get(0));
                    army().move(sl, Squad.personPool("slicee"));
                    f.addAll(ranked(Squad.POOL_SOLDIER, S));
                    r[1] = ranked(Squad.POOL_GENERAL, G).get(0);
                    ok(ctx, p, "squad assign " + f.get(2) + " 0");
                    Object[][] at = {{r[0], 0}, {f.get(0), 8}, {f.get(1), 20}, {f.get(2), 4}, {sl, 2}, {r[1], -12}};
                    for (Object[] o : at) {
                        Vec3 v = ctx.absoluteVec(centre.add((Integer) o[1], 0, 0));
                        player(ctx, (String) o[0]).teleportTo(v.x, v.y, v.z);
                    }
                })
                .then("placed", 40, (p, dt) -> dt >= 2 && ranked(7, S).size() == 1 && ranked(7, G).isEmpty())
                .once("hold in place", p -> {
                    // 池与第 7 队都原地驻扎（无目的地的驻扎：每兵按此刻位置采点），距离在测试期间不变
                    for (int n : Squad.POOLS) sq(n).set(new UnitOrders.State("active", new UnitOrders.Order("hold", null, null, 900), null));
                    sq(7).set(new UnitOrders.State("passive", new UnitOrders.Order("hold", null, null, 901), null));
                })
                .then("off 200", 210, (p, dt) -> {
                    ctx.assertTrue(army().squadOf(f.get(0)) == Squad.POOL_SOLDIER && army().squadOf(f.get(1)) == Squad.POOL_SOLDIER && army().squadOf(r[1]) == Squad.POOL_GENERAL,
                            "AC-TPL-7: moved while idlefill off");
                    return dt >= 200;
                })
                .once("on", p -> {
                    bar[0] = GtEvents.notifications.size();
                    ok(ctx, p, "config idlefill on");
                })
                .then("absorbed", 60, (p, dt) -> army().squadOf(f.get(0)) == 7 && army().squadOf(r[1]) == 7)
                .once("check", p -> {
                    String nm = f.get(0);
                    ctx.assertTrue(army().squadOf(f.get(1)) == Squad.POOL_SOLDIER && army().squadOf(f.get(2)) == Squad.POOL_SOLDIER && army().squadOf(sl) == Squad.personPool("slicee"),
                            "AC-TPL-7: 20-block / placed / _slicee moved: " + army().squadOf(f.get(1)) + " " + army().squadOf(f.get(2)) + " " + army().squadOf(sl));
                    ctx.assertTrue(ranked(7, S).size() == 2 && ranked(7, G).size() == 1, "AC-TPL-12: squad 7 " + in(7));
                    ctx.assertTrue(LeaderOrderGameTests.bar(bar[0]).contains("闲散 Bot 补缺：" + nm + " → 第 7 队"), "AC-TPL-7: bar " + LeaderOrderGameTests.bar(bar[0]));
                })
                .then("reads squad 7", 10, (p, dt) -> dt >= 2 && heardCurrent(7))
                .then("stays", 70, (p, dt) -> {
                    ctx.assertTrue(army().squadOf(f.get(1)) == Squad.POOL_SOLDIER && army().squadOf(sl) == Squad.personPool("slicee"), "AC-TPL-7: full squad 7 absorbed more");
                    return dt >= 60;
                })
                .once("done", p -> SoldierGameTests.log("AC-TPL-7 / 12 pass: off 200 ticks no move; on -> nearest soldier (8 blocks) and the general joined squad 7 from their own pools and read its state; 20-block, placed and _slicee stayed")));
    }

    // ---------------- AC-TPL-8 ----------------

    /** 持久化：写出读回后第 7 队绑定照旧；重启（待命兵清掉）后缺额照算、补充兵力恰补满，不留幽灵预定 */
    @GameTest(environment = "fakesoldiers-gametest:ac_tpl_8", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1600)
    public void ac_tpl_8_persistence(GameTestHelper ctx) {
        com.google.gson.JsonObject root = new com.google.gson.JsonObject();
        run(ctx, 31008, "gt_tpl8_lead", NONE, new Steps()
                .once("squad new 7", p -> {
                    ok(ctx, p, GtFixtures.template("突击组", Position.bot(io.github.noncontextual.playerecho.army.TroopFixture.of("null", "soldier").bot, 2), GtFixtures.SLICEE.row()));
                    ok(ctx, p, "squad new 突击组 7");
                    ok(ctx, p, "army stage fill 7");
                })
                .then("online", 600, (p, dt) -> settled() && in(7).size() == 3)
                .once("restart", p -> {
                    // 经 WorldState 写盘那一条路（leaderOrders + leaderTemplates 一起进 playerecho.json 的根）
                    WorldState.save();
                    ctx.assertTrue(WorldState.root().has(SquadTemplates.KEY) && WorldState.root().has(LeaderArmy.KEY), "AC-TPL-8: WorldState.save did not write leaderTemplates / leaderOrders");
                    for (var e : WorldState.root().entrySet()) root.add(e.getKey(), e.getValue().deepCopy());
                    MinecraftServer server = ctx.getLevel().getServer();
                    Dismissal.dismissAll(server);
                    Dismissal.dismissFighters(server);
                    com.google.gson.JsonObject read = com.google.gson.JsonParser.parseString(root.toString()).getAsJsonObject();
                    LeaderArmyFile.load(read);
                    SquadTemplates.clear();
                    SquadTemplates.load(read);
                })
                .then("swept", 60, (p, dt) -> dt >= 25 && in(7).isEmpty())
                .once("refill", p -> {
                    ctx.assertTrue(sq(7).template != null && sq(7).template.tpl().name().equals("突击组") && kind(7).startsWith("模板：突击组 0/3"), "AC-TPL-8: " + sq(7).template + " " + kind(7));
                    ctx.assertTrue(SquadTemplates.find(p.getUUID(), "null", "突击组").positions().equals(
                            List.of(Position.bot(S.bot, 2), GtFixtures.SLICEE.row())), "AC-TPL-8: positions survive store/load");
                    ok(ctx, p, "army stage fill");
                    ctx.assertTrue(Staging.count() == 3, "AC-TPL-8: stage fill after restart staged " + Staging.count());
                })
                .then("online 2", 600, (p, dt) -> settled() && in(7).size() == 3)
                .once("done", p -> SoldierGameTests.log("AC-TPL-8 pass: binding and template survive a store/load, shortfall recomputed after units are cleared, reinforce staged exactly 3")));
    }

    // ---------------- AC-TPL-9（命令部分） ----------------

    /** 同一支军队用 squad new 建第 4 队（模板）、用 assign 建第 9 队（手动）：同一条 order area @4,9 两队都收到；状态卡片标题只写队号，第 4 队键值「模板：突击组」，第 9 队「模板：手动」 */
    @GameTest(environment = "fakesoldiers-gametest:ac_tpl_9", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1600)
    public void ac_tpl_9_both_ways(GameTestHelper ctx) {
        run(ctx, 31009, "gt_tpl9_lead", new TroopFixture[]{S, S}, new Steps()
                .idle(10)
                .once("build both", p -> {
                    ok(ctx, p, GtFixtures.template("突击组", Position.bot(io.github.noncontextual.playerecho.army.TroopFixture.of("null", "soldier").bot, 1)));
                    ok(ctx, p, "squad new 突击组 4");
                    ok(ctx, p, "squad assign " + in(Squad.POOL_SOLDIER).get(0) + " 9");
                })
                .then("online", 600, (p, dt) -> settled() && in(4).size() == 1)
                .once("order both", p -> {
                    release(ctx, new Vec3(40.5, 1, 30.5));
                    ok(ctx, p, "army order area ~ ~ ~ @4,9");
                    String st = status(ctx, p);
                    ctx.assertTrue(st.contains("第 4 队\n模板：突击组\n人数：1/1\n") && st.contains("第 9 队\n模板：手动\n人数：1\n"), "AC-TPL-9: status " + st);
                    ctx.assertTrue(sq(4).state.order().type().equals("hold") && sq(9).state.order().type().equals("hold"), "AC-TPL-9: " + sq(4).state + " / " + sq(9).state);
                })
                .then("heard", LeaderDraws.HEAR_MAX + 20, (p, dt) -> {
                    for (int n : new int[]{4, 9})
                        for (String name : in(n)) {
                            BotUnit u = NullArmy.units().get(name);
                            if (u == null || u.orderHeard == null || !u.orderHeard.order().type().equals("hold")) return false;
                        }
                    return true;
                })
                .once("done", p -> SoldierGameTests.log("AC-TPL-9 pass (commands): template squad 4 and manual squad 9 both took order area @4,9")));
    }

    // ---------------- AC-TPL-11 ----------------

    /** 没有模板人物位时，生成的 _slicee 归入未编队：slicee；状态格显示队名与人数，独立命令只改这一个队。 */
    @GameTest(environment = "fakesoldiers-gametest:ac_tpl_11", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1200)
    public void ac_tpl_11_person_pool(GameTestHelper ctx) {
        run(ctx, 31011, "gt_tpl11_lead", NONE, new Steps()
                .once("stage", p -> {
                    draft(p, GtFixtures.SLICEE.row(), Position.bot(S.bot, 1), Position.bot(G.bot, 1));
                    ok(ctx, p, "army stage");
                })
                .then("online", 600, (p, dt) -> settled() && army().members.containsKey("_slicee") && in(Squad.POOL_SOLDIER).size() == 1)
                .once("check", p -> {
                    int slicee = Squad.personPool("slicee"), underscore = Squad.personPool("underscore");
                    assertAccount(ctx, GtFixtures.SLICEE, StagedBots.life(GtFixtures.SLICEE.nick()), slicee);
                    ctx.assertTrue(army().squadOf("_slicee") == slicee && in(slicee).equals(List.of("_slicee")) && in(Squad.POOL_GENERAL).size() == 1,
                            "AC-TPL-11: _slicee in " + army().squadOf("_slicee"));
                    String st = status(ctx, p);
                    ctx.assertTrue(st.contains("未编队：_slicee\n人数：1\n") && st.contains("未编队：NULL 士兵\n人数：1\n") && st.contains("未编队：NULL 将军\n人数：1\n"), "AC-TPL-11: status " + st);
                    UnitOrders.State other = sq(underscore).state, generic = sq(Squad.POOL_SOLDIER).state;
                    ok(ctx, p, "army stance passive @0slicee");
                    ctx.assertTrue(sq(slicee).state.stance().equals("passive") && sq(underscore).state.equals(other) && sq(Squad.POOL_SOLDIER).state.equals(generic),
                            "AC-TPL-11: the person command changes only _slicee's squad");
                    var wrongArmy = LeaderArmy.of("law");
                    Integer stale = wrongArmy.members.put("_slicee", 1);
                    try {
                        ctx.assertTrue(!SquadOps.assign(wrongArmy, "_slicee", 2).ok() && wrongArmy.squadOf("_slicee") == 1
                                && army().squadOf("_slicee") == slicee, "AC-TPL-11: a stale row in another army does not permit reassignment");
                    } finally {
                        if (stale == null) wrongArmy.members.remove("_slicee");
                        else wrongArmy.members.put("_slicee", stale);
                    }
                    SoldierGameTests.log("AC-TPL-11 pass: unclaimed _slicee -> 未编队：slicee; soldier / general -> their pools");
                }));
    }

    // ---------------- AC-TPL-13 ----------------

    /**
     * 解散回各自的池：第 9 队（士兵 2、将军 1、_slicee）disband → 各回未编队：士兵 / 将军 / 人物单人队，第 9 队空、默认；解散模板队清掉绑定；assign 将军 0 → 未编队：将军
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_tpl_13", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1500)
    public void ac_tpl_13_disband_to_pools(GameTestHelper ctx) {
        String sl = GtFixtures.SLICEE.nick();
        List<String> s9 = new ArrayList<>();
        String[] g = {null};
        run(ctx, 31013, "gt_tpl13_lead", new TroopFixture[]{S, S, S, G}, new Steps()
                .once("stage slicee", p -> {
                    draft(p, GtFixtures.SLICEE.row());
                    ok(ctx, p, "army stage");
                })
                .then("online", 600, (p, dt) -> settled() && army().members.containsKey(sl) && in(Squad.POOL_SOLDIER).size() == 3)
                .once("build 9, disband", p -> {
                    release(ctx, new Vec3(40.5, 1, 30.5));
                    s9.addAll(in(Squad.POOL_SOLDIER).subList(0, 2));
                    g[0] = in(Squad.POOL_GENERAL).get(0);
                    for (String n : s9) ok(ctx, p, "squad assign " + n + " 9");
                    ok(ctx, p, "squad assign " + g[0] + " 9");
                    ok(ctx, p, "squad assign " + sl + " 9");
                    ok(ctx, p, "army stance passive @9");
                    LeaderOrderGameTests.Said d = ok(ctx, p, "squad disband 9");
                    for (String n : s9) ctx.assertTrue(army().squadOf(n) == Squad.POOL_SOLDIER, "AC-TPL-13: soldier " + n + " -> " + army().squadOf(n));
                    ctx.assertTrue(army().squadOf(g[0]) == Squad.POOL_GENERAL && army().squadOf(sl) == Squad.personPool("slicee"), "AC-TPL-13: general / _slicee -> " + army().squadOf(g[0]) + " / " + army().squadOf(sl));
                    ctx.assertTrue(in(9).isEmpty() && sq(9).state.stance().equals("active") && d.text().contains("已解散 第 9 队"), "AC-TPL-13: squad 9 " + sq(9).state + " " + d.text());
                    // 模板队解散：绑定清掉，成员回池
                    ok(ctx, p, GtFixtures.template("X", Position.bot(io.github.noncontextual.playerecho.army.TroopFixture.of("null", "soldier").bot, 1)));
                    ok(ctx, p, "squad new X 5");
                    ctx.assertTrue(sq(5).template != null && ranked(5, S).size() == 1, "AC-TPL-13: squad 5 " + in(5));
                    String x = ranked(5, S).get(0);
                    ok(ctx, p, "squad disband 5");
                    ctx.assertTrue(sq(5).template == null && army().squadOf(x) == Squad.POOL_SOLDIER, "AC-TPL-13: template squad disband " + sq(5).template + " " + army().squadOf(x));
                    // 放进未编队 = 自己种类的池
                    ok(ctx, p, "squad assign " + g[0] + " 4");
                    ok(ctx, p, "squad assign " + g[0] + " 0");
                    ctx.assertTrue(army().squadOf(g[0]) == Squad.POOL_GENERAL, "AC-TPL-13: assign general 0 -> " + army().squadOf(g[0]));
                    no(ctx, p, "squad disband 0", "只能解散第 1–27 队");
                    SoldierGameTests.log("AC-TPL-13 pass: disband returns soldiers / general / _slicee to their pools, clears a template binding; assign 0 stays within the rank");
                }));
    }

    // ---------------- AC-TPL-16 ----------------

    /** 生成页 → 填入缺额（底行，范围 = 全部模板队，作者 11-08 起编队界面不再进生成）；返回生成页句柄 */
    private static StrikePanel fillOnGeneration(GameTestHelper ctx, ServerPlayer p) {
        StrikePanel.openFeature(p, StrikePanel.View.ARMY);
        StrikePanel g = GtFixtures.click(ctx, p, StrikePanel.Control.REINFORCE, LEFT);
        // 生成页是设置 + 确认页（panel_rules 守则 3、6）：缺额填进草稿，确认生成才写进设置
        ctx.assertTrue(g.view() == StrikePanel.View.ARMY && StrikeDrafts.draftSettings(p).fillScope == 0, "AC-TPL-16: fill scope " + StrikeDrafts.draftSettings(p).fillScope);
        return g;
    }

    /** 成员页里名字为 name 的格（缺额格），没有为 −1 */
    static int cellNamed(SquadPanel h, String name) {
        for (int i = 0; i < SquadPanel.HEADS; i++) if (h.getSlot(i).getItem().getHoverName().getString().equals(name)) return i;
        return -1;
    }

    private static boolean lit(ServerPlayer player) {
        return GtFixtures.menuItem(player, GtFixtures.UNDERSCORE.nick()).hasFoil();
    }

    private static long underscores(GameTestHelper ctx) {
        return ctx.getLevel().getServer().getPlayerList().getPlayers().stream().filter(q -> q.getName().getString().equalsIgnoreCase(GtFixtures.UNDERSCORE.nick())).count();
    }

    /**
     * 群里报的流程（0.8.7-preview.1）：填入缺额 → 点亮 _________ → 确认生成，_________ 没出来、没有任何提示。11-08 起填入缺额只在生成页（范围 = 全部模板队），编队界面的缺额格只从池里调：
     * ①第 3 队只有士兵行，补齐页不能追加外援。另行生成 _________，无人占用该账号时进入对应池。
     * ②第 2 队绑定模板乙（士兵 1 + _________）：成员页点「缺 _________」→ 从人物单人队调进第 2 队、不生成；士兵池空 → 动作栏「池里没有可调的兵，去生成界面补兵」；
     * 再到生成页填入缺额：_________ 已在第 2 队，不点亮，只补士兵 1；上线后全服恰 1 名。
     * ③第 4 队也缺 _________ 时，命令和面板都报告已在第 2 队，面板只补第 4 队的士兵。
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_tpl_16", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1600)
    public void ac_tpl_16_fill_underscore(GameTestHelper ctx) {
        String us = GtFixtures.UNDERSCORE.nick();
        int[] from = {0};
        String[] life = {null};
        run(ctx, 31016, "gt_tpl16_lead", NONE, new Steps()
                .idle(10)
                .once("① no slot: fill, then stage the separate account", p -> {
                    army().idlefill = false;
                    ok(ctx, p, GtFixtures.template("甲", Position.bot(io.github.noncontextual.playerecho.army.TroopFixture.of("null", "soldier").bot, 1)));
                    ok(ctx, p, GtFixtures.template("乙", Position.bot(io.github.noncontextual.playerecho.army.TroopFixture.of("null", "soldier").bot, 1), GtFixtures.UNDERSCORE.row()));
                    List<SquadTemplates.Template> ts = SquadTemplates.of(p.getUUID(), "null");
                    ctx.assertTrue(ts.size() == 2 && ts.get(1).accounts().contains("underscore"), "AC-TPL-16: template slot 2 " + ts);
                    ctx.assertTrue(underscores(ctx) == 0 && !ArmyFixtures.presentSpec(us), "AC-TPL-16: fixture needs no underscore");
                    sq(3).template = new Squad.Binding(p.getUUID(), ts.get(0));
                    fillOnGeneration(ctx, p);
                    ctx.assertTrue(StrikeDrafts.draftSettings(p).quantity("3/soldier") == 1 && !lit(p) && StrikeDrafts.draftSettings(p).count(TroopFixture.SOLDIER.bot) == 1, "AC-TPL-16 ①: fill of a slotless template must not light the underscore");
                    from[0] = GtEvents.notifications.size();
                    GtFixtures.click(p, GtFixtures.menuSlot(p, us));
                    String hint = LeaderOrderGameTests.bar(from[0]);
                    ctx.assertTrue(hint.contains(Component.translatable("playerecho.generation.no_vacancy", us).getString()), "AC-TPL-16 ①: " + hint);
                    ctx.assertTrue(!lit(p) && StrikeDrafts.draftSettings(p).positions.stream().noneMatch(row -> row.aux() != null)
                            && NullStrike.settings(p).quantity("underscore") == 0, "AC-TPL-16 ①: no auxiliary vacancy in the target");
                    from[0] = GtEvents.notifications.size();
                    GtFixtures.click(ctx, p, StrikePanel.Control.STAGE_RUN, LEFT);
                    String bar = LeaderOrderGameTests.bar(from[0]);
                    ctx.assertTrue(bar.contains("新增 1 名") && !bar.contains("未生成") && !ArmyFixtures.presentSpec(us),
                            "AC-TPL-16 ①: only the requested soldier " + bar);
                    StrikePanel.openFeature(p, StrikePanel.View.ARMY);
                    GtFixtures.click(ctx, p, StrikePanel.Control.CLEAR_GENERATION, LEFT);
                    GtFixtures.click(p, GtFixtures.menuSlot(p, us));
                    ctx.assertTrue(lit(p) && StrikeDrafts.draftSettings(p).positions.contains(GtFixtures.UNDERSCORE.row()),
                            "AC-TPL-16 ①: select the free account on the generation page");
                    GtFixtures.press(ctx, p, StrikePanel.Control.STAGE_RUN, LEFT);
                    life[0] = StagedBots.pendingLife(us);
                    ctx.assertTrue(life[0] != null && Integer.valueOf(Squad.personPool("underscore")).equals(SquadOps.roster(army()).person.get("underscore"))
                            && Staging.count() == 2, "AC-TPL-16 ①: two lives across both requests, the auxiliary in its pool");
                })
                .then("① soldier and underscore online", 600, (p, dt) -> settled() && ranked(3, S).size() == 1 && army().members.containsKey(us) && army().squadOf(us) == Squad.personPool("underscore"))
                .once("② gap cell pulls from the pool, then fill soldier", p -> {
                    assertAccount(ctx, GtFixtures.UNDERSCORE, life[0], Squad.personPool("underscore"));
                    sq(2).template = new Squad.Binding(p.getUUID(), SquadTemplates.of(p.getUUID(), "null").get(1));
                    SquadPanel.openMembers(p, 2);
                    SquadPanel h = (SquadPanel) p.containerMenu;
                    int cell = cellNamed(h, "缺 " + us), soldierCell = cellNamed(h, "缺 士兵");
                    ctx.assertTrue(cell >= 0 && soldierCell >= 0, "AC-TPL-16 ②: gap cells " + cell + " / " + soldierCell);
                    int units = NullArmy.count(), staged = Staging.count();
                    from[0] = GtEvents.notifications.size();
                    h.clicked(cell, LEFT, ClickType.PICKUP, p);
                    String bar = LeaderOrderGameTests.bar(from[0]);
                    assertAccount(ctx, GtFixtures.UNDERSCORE, life[0], 2);
                    ctx.assertTrue(army().squadOf(us) == 2 && NullArmy.count() == units && Staging.count() == staged && bar.contains(SquadOps.GO_GENERATE),
                            "AC-TPL-16 ②: gap cell must pull the underscore from the pool and generate nothing: squad " + army().squadOf(us) + " bar " + bar);
                    ctx.assertTrue(p.containerMenu instanceof SquadPanel, "AC-TPL-16 ②: the squad screen must not open generation");
                    from[0] = GtEvents.notifications.size();
                    ((SquadPanel) p.containerMenu).clicked(cellNamed((SquadPanel) p.containerMenu, "缺 士兵"), LEFT, ClickType.PICKUP, p);
                    bar = LeaderOrderGameTests.bar(from[0]);
                    ctx.assertTrue(bar.contains(SquadOps.GO_GENERATE) && !bar.contains("从未编队调") && NullArmy.count() == units && p.containerMenu instanceof SquadPanel,
                            "AC-TPL-16 ②: empty soldier pool must only say go to generation: " + bar);
                    fillOnGeneration(ctx, p);
                    StrikeSettings s = StrikeDrafts.draftSettings(p);
                    ctx.assertTrue(!(s.quantity("underscore") > 0) && !lit(p) && s.quantity("2/soldier") == 1 && s.count(TroopFixture.SOLDIER.bot) == 1, "AC-TPL-16 ②: present underscore must not be lit again: underscore " + (s.quantity("underscore") > 0) + " soldiers " + s.count(TroopFixture.SOLDIER.bot));
                    from[0] = GtEvents.notifications.size();
                    GtFixtures.click(ctx, p, StrikePanel.Control.STAGE_RUN, LEFT);
                    bar = LeaderOrderGameTests.bar(from[0]);
                    ctx.assertTrue(bar.contains("新增 1 名") && !bar.contains("未生成"), "AC-TPL-16 ②: bar " + bar);
                })
                .then("② soldier online in squad 2", 600, (p, dt) -> settled() && ranked(2, S).size() == 1 && player(ctx, us) != null)
                .once("② check, ③ elsewhere", p -> {
                    BotUnit u = NullArmy.unitOf(player(ctx, us));
                    assertAccount(ctx, GtFixtures.UNDERSCORE, life[0], 2);
                    ctx.assertTrue(u != null && army().squadOf(us) == 2 && ranked(2, S).size() == 1 && underscores(ctx) == 1,
                            "AC-TPL-16 ②: underscore squad " + army().squadOf(us) + " spec " + (u == null ? null : u.spec) + " count " + underscores(ctx));
                    ctx.assertTrue(kind(2).startsWith("模板：乙 2/2"), "AC-TPL-16 ②: " + kind(2));
                    sq(4).template = new Squad.Binding(p.getUUID(), SquadTemplates.of(p.getUUID(), "null").get(1));
                    String occupied = Component.translatable("playerecho.generation.in_squad", us, 2).getString();
                    var elsewhere = ok(ctx, p, "army reinforce @4");
                    ctx.assertTrue(elsewhere.text().contains(occupied), "AC-TPL-16 ③: " + elsewhere.text());
                    fillOnGeneration(ctx, p);
                    ctx.assertTrue(!(StrikeDrafts.draftSettings(p).quantity("underscore") > 0) && !lit(p) && StrikeDrafts.draftSettings(p).quantity("4/soldier") == 1 && StrikeDrafts.draftSettings(p).count(TroopFixture.SOLDIER.bot) == 1, "AC-TPL-16 ③: underscore in squad 2 must not be lit for squad 4");

                    from[0] = GtEvents.notifications.size();
                    GtFixtures.click(p, GtFixtures.menuSlot(p, us));
                    String hint = LeaderOrderGameTests.bar(from[0]);
                    ctx.assertTrue(hint.contains(occupied), "AC-TPL-16 ③: " + hint);
                    ctx.assertTrue(!lit(p) && StrikeDrafts.draftSettings(p).positions.stream().noneMatch(row -> row.aux() != null),
                            "AC-TPL-16 ③: an occupied fixed name cannot be added");
                    from[0] = GtEvents.notifications.size();
                    GtFixtures.click(ctx, p, StrikePanel.Control.STAGE_RUN, LEFT);
                    String bar = LeaderOrderGameTests.bar(from[0]);
                    ctx.assertTrue(bar.contains("新增 1 名"), "AC-TPL-16 ③: bar " + bar);
                    ctx.assertTrue(army().squadOf(us) == 2 && underscores(ctx) == 1 && StagedBots.pendingLife(us) == null, "AC-TPL-16 ③: underscore moved or duplicated");
                })
                .then("③ settled", 600, (p, dt) -> settled() && ranked(4, S).size() == 1)
                .once("done", p -> {
                    assertAccount(ctx, GtFixtures.UNDERSCORE, life[0], 2);
                    ctx.assertTrue(army().squadOf(us) == 2 && underscores(ctx) == 1, "AC-TPL-16 ③: underscore after settle " + army().squadOf(us));
                    SoldierGameTests.log("AC-TPL-16 pass: fill only targets vacancies, a separate request stages the auxiliary in its pool; squad gap cells pull from pools only and say go to generation when empty; generation-page fill does not duplicate; elsewhere reported, not moved");
                }));
    }
}
