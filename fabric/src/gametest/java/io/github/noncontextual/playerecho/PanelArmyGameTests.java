package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.OrderFixtures;
import io.github.noncontextual.playerecho.deploy.DeploymentFixtures;
import io.github.noncontextual.playerecho.ui.PanelFixtures;
import io.github.noncontextual.playerecho.army.GtArmies;
import io.github.noncontextual.playerecho.unit.Position;
import io.github.noncontextual.playerecho.ui.ActiveTargets;
import io.github.noncontextual.playerecho.ui.LeaderChoices;
import io.github.noncontextual.playerecho.ui.PanelClick;
import io.github.noncontextual.playerecho.ui.PanelPresets;
import io.github.noncontextual.playerecho.ui.PanelTitle;
import io.github.noncontextual.playerecho.ui.SquadPanel;
import io.github.noncontextual.playerecho.ui.StrikeInteractions;
import io.github.noncontextual.playerecho.ui.StrikePanel;
import io.github.noncontextual.playerecho.ui.StrikeDrafts;
import io.github.noncontextual.playerecho.ui.UxOps;
import io.github.noncontextual.playerecho.ui.UxSettings;
import io.github.noncontextual.playerecho.army.ArmyKits;
import io.github.noncontextual.playerecho.army.GenerationDraft;
import io.github.noncontextual.playerecho.army.HornControl;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderClick;
import io.github.noncontextual.playerecho.army.LeaderDispatcher;
import io.github.noncontextual.playerecho.army.LeaderNotify;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.StagedBots;
import io.github.noncontextual.playerecho.army.Dismissal;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.army.Tokens;
import io.github.noncontextual.playerecho.deploy.DeploymentClaims;
import io.github.noncontextual.playerecho.deploy.NullStrike;
import io.github.noncontextual.playerecho.deploy.PearlRecord;
import io.github.noncontextual.playerecho.deploy.Staging;
import io.github.noncontextual.playerecho.deploy.StealthDeployment;
import io.github.noncontextual.playerecho.deploy.StrikeJob;
import io.github.noncontextual.playerecho.deploy.StrikeStore;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.kits.ArmyToolItem;
import io.github.noncontextual.playerecho.kits.EquipmentEscrow;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.kits.SpokeSupplies;
import io.github.noncontextual.playerecho.world.TargetKind;
import io.github.noncontextual.playerecho.world.WorldState;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 面板与手势（design/army_model.md S4）：面板带着军队打开，格子按阵营数据出，带几件信物时第 1 行有信物格，主手的信物是指挥棒
 *（图腾右键、盾潜行 + 右键），工具带军队标记只对自己那支起作用，信物失效时开着的面板拒绝。
 * 每个测试里的对照组 = 同一场景里只差一个条件的另一组（设计 §7 的规矩，不留运行时开关）
 */
public class PanelArmyGameTests {
    private static void end(GameTestHelper ctx, List<String> soldiers, List<String> armies, String... players) {
        MinecraftServer server = ctx.getLevel().getServer();
        if (NullStrike.job != null) DeploymentFixtures.abort();
        for (String id : armies) {
            LeaderArmy a = LeaderArmy.byId(id);
            if (a != null) StealthDeployment.disbanded(server, a.faction);
        }
        StealthDeployment.disbanded(server, LeaderArmy.nul().faction);
        Dismissal.dismissWhere(server, q -> soldiers.contains(q.getName().getString().toLowerCase(Locale.ROOT)));
        for (String id : armies) {
            LeaderArmy a = LeaderArmy.byId(id);
            if (a != null) Dismissal.dismissAll(server, a);
        }
        for (String p : players) {
            var q = server.getPlayerList().getPlayerByName(p);
            if (q != null) io.github.noncontextual.playerecho.army.GtArmies.releaseHolder(q.getUUID());
            CritFixGameTests.kill(ctx, p);
        }
        for (String id : armies) io.github.noncontextual.playerecho.army.GtArmies.forget(id);
    }

    private static ItemStack at(StrikePanel panel, int slot) {
        return panel.getSlot(slot).getItem();
    }

    private static boolean filler(StrikePanel panel, int slot) {
        return at(panel, slot).is(Items.BLACK_STAINED_GLASS_PANE);
    }

    private static boolean grey(StrikePanel panel, int slot) {
        return at(panel, slot).is(Items.GRAY_STAINED_GLASS_PANE);
    }

    private static String name(StrikePanel panel, int slot) {
        return at(panel, slot).getHoverName().getString();
    }

    private static int cell(StrikePanel panel, StrikePanel.Control c) {
        return Arrays.asList(PanelFixtures.cells(panel)).indexOf(c);
    }

    /**
     * S4.2：格子按阵营数据出。只有地狱门的测试阵营 gt_gate：主面板第 2 行只有地狱门，其它能力的位置既不是能力格也不是灰格，第 6 行没有光效和音效；
     * 出兵页没有投送方式、竿 / 号角、回收装备三格，生成页没有 Wraith 和两个人物格。NULL / JamatoP 的 TNT、生物轨道炮是灰格并带一行原因。
     * 对照：NULL / Spoke 排出来的 54 格与固定布局逐格相同，同一批格子都画着
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_panel_faction_cells", structure = "fakesoldiers-gametest:arena", maxTicks = 200)
    public void theMainPanelShowsOnlyTheCellsItsFactionHas(GameTestHelper ctx) {
        String id = "gt_gate";
        LeaderPanelGameTests.run(ctx, "gt_cells_a", (leader, tick) -> {
            if (tick < 3) return false;
            var server = ctx.getLevel().getServer();
            LeaderArmy a = LeaderArmy.nul();
            String era = a.preset().id();
            try {
                ctx.assertTrue("spokeishere".equals(era), "fixture: the NULL army starts with its SpokeIsHere leader, got " + era);
                // 对照：NULL / Spoke
                StrikePanel.open(leader);
                StrikePanel p = GtFixtures.panel(ctx, leader, "NULL");
                StrikePanel.Control[] fixed = PanelFixtures.layout(StrikePanel.View.MAIN), spoke = fixed.clone();
                // 普通 NULL 军没有 JamatoP Boss 编队待遇，开发者开关默认关。
                spoke[StrikePanel.TOTEM_RECALL_CELL] = null;
                ctx.assertTrue(p.army() == a && Arrays.equals(PanelFixtures.cells(p), spoke), "control: the NULL / Spoke main panel is the fixed layout without the lingering totem: " + Arrays.toString(PanelFixtures.cells(p)));
                for (int i = 0; i < 54; i++)
                    ctx.assertTrue((spoke[i] == null) == filler(p, i) && !grey(p, i), "control: NULL / Spoke cell " + i + " (" + spoke[i] + ") is drawn exactly where the layout has a control: " + name(p, i));
                ctx.assertTrue(StrikePanel.mainTitle(a).equals("NULL SpokeIsHere " + PanelTitle.LEADER), "the title names the faction and the leader: " + StrikePanel.mainTitle(a));
                int gate = StrikePanel.GATE_CELL, tnt = StrikePanel.TNT_CELL, mob = StrikePanel.MOB_ORBITAL_CELL, cannon = StrikePanel.CANNON_CELL, recall = StrikePanel.TOTEM_RECALL_CELL;
                int particles = PanelFixtures.slot(StrikePanel.View.MAIN, StrikePanel.Control.PATROL_PARTICLES);
                // NULL / JamatoP：这支军队另一位领袖的信物有、这位的没有 → 灰格加一行原因；位置不动
                ctx.assertTrue(a.changePreset(server, "jamatop"), "fixture: the NULL army switches to JamatoP");
                StrikePanel.open(leader);
                p = GtFixtures.panel(ctx, leader, "NULL / JamatoP");
                ctx.assertTrue(Arrays.equals(PanelFixtures.cells(p), fixed), "JamatoP includes recall without the Spoke developer switch: " + Arrays.toString(PanelFixtures.cells(p)));
                ctx.assertTrue(grey(p, tnt) && LoreAsserts.text(at(p, tnt)).contains("JamatoP 的信物：没有") && grey(p, mob) && LoreAsserts.text(at(p, mob)).contains("JamatoP 的信物：没有"),
                        "NULL / JamatoP: TNT and the mob orbital are grey cells with the one-line reason: " + LoreAsserts.dump(at(p, tnt)) + " / " + LoreAsserts.dump(at(p, mob)));
                ctx.assertTrue(!grey(p, gate) && !filler(p, gate) && !grey(p, cannon) && !filler(p, cannon) && !filler(p, recall) && !grey(p, recall),
                        "NULL / JamatoP: gate, cannon and recall are available");
                ctx.assertTrue(StrikePanel.mainTitle(a).equals("NULL JamatoP " + PanelTitle.LEADER), "the title follows the leader: " + StrikePanel.mainTitle(a));
                ctx.assertTrue(a.changePreset(server, "spokeishere"), "fixture: back to SpokeIsHere");
                // 只有地狱门的阵营
                LeaderArmy g = LeaderArmy.of(id);
                StrikePanel.open(leader, g);
                p = GtFixtures.panel(ctx, leader, "gate-only faction");
                ctx.assertTrue(p.army() == g && PanelFixtures.cells(p)[gate] == StrikePanel.Control.GATE && !filler(p, gate) && !grey(p, gate), "the gate-only faction has the gate in the first cell of row 2");
                for (int i = gate + 1; i < StrikePanel.STANCE_CELL; i++)
                    ctx.assertTrue(PanelFixtures.cells(p)[i] == null && filler(p, i), "row 2 cell " + i + " is neither an ability nor a grey cell for a faction that never has it: " + PanelFixtures.cells(p)[i] + " " + name(p, i));
                ctx.assertTrue(PanelFixtures.cells(p)[particles] == StrikePanel.Control.PATROL_PARTICLES && !filler(p, particles), "the patrol particles cell stays where it was");
                for (StrikePanel.Control c : new StrikePanel.Control[]{StrikePanel.Control.STAGE, StrikePanel.Control.DEPLOY, StrikePanel.Control.WITHDRAW, StrikePanel.Control.SQUADS,
                        StrikePanel.Control.STANCE, StrikePanel.Control.MOVE_FOLLOW, StrikePanel.Control.ENGAGE, StrikePanel.Control.BLOCKS, StrikePanel.Control.ARMY_TERRAIN,
                        StrikePanel.Control.STATUS})
                    ctx.assertTrue(cell(p, c) == PanelFixtures.slot(StrikePanel.View.MAIN, c) && !filler(p, cell(p, c)), "the common cell " + c + " keeps its place");
                ctx.assertTrue(StrikePanel.mainTitle(g).equals("GT 门军 " + PanelTitle.LEADER), "an army with one leader does not write the leader in the title: " + StrikePanel.mainTitle(g));
                // 出兵页、生成页：这个阵营没有的不画；对照 = NULL 的同一页
                int transport = PanelFixtures.slot(StrikePanel.View.DEPLOYMENT, StrikePanel.Control.TRANSPORT), rod = PanelFixtures.slot(StrikePanel.View.DEPLOYMENT, StrikePanel.Control.DEPLOY_ROD),
                        recovery = PanelFixtures.slot(StrikePanel.View.DEPLOYMENT, StrikePanel.Control.EQUIPMENT_RECOVERY), mode = PanelFixtures.slot(StrikePanel.View.DEPLOYMENT, StrikePanel.Control.DEPLOY_MODE);
                int wraith = PanelFixtures.slot(StrikePanel.View.ARMY, StrikePanel.Control.WRAITHS);
                int soldiers = PanelFixtures.slot(StrikePanel.View.ARMY, StrikePanel.Control.SOLDIERS);
                StrikePanel.openFeature(leader, StrikePanel.View.DEPLOYMENT);
                p = GtFixtures.panel(ctx, leader, "gate-only deployment page");
                ctx.assertTrue(p.army() == g && filler(p, transport) && filler(p, rod) && filler(p, recovery) && !filler(p, mode),
                        "the gate-only faction's deployment page has no transport, rod / horn or recovery cell, and keeps the cadence cell");
                StrikePanel.openFeature(leader, StrikePanel.View.ARMY);
                p = GtFixtures.panel(ctx, leader, "gate-only generation page");
                ctx.assertTrue(filler(p, wraith) && Arrays.stream(PanelFixtures.cells(p)).noneMatch(c -> c == StrikePanel.Control.POSITION) && !filler(p, soldiers),
                        "the gate-only faction's generation page has no Wraith and no person cells");
                StrikePanel.open(leader, a);
                StrikePanel.openFeature(leader, StrikePanel.View.DEPLOYMENT);
                p = GtFixtures.panel(ctx, leader, "NULL deployment page");
                ctx.assertTrue(p.army() == a && !filler(p, transport) && !filler(p, rod) && !filler(p, recovery), "control: the NULL deployment page draws all three");
                StrikePanel.openFeature(leader, StrikePanel.View.ARMY);
                p = GtFixtures.panel(ctx, leader, "NULL generation page");
                ctx.assertTrue(!filler(p, wraith) && GtFixtures.menuSlot(leader, GtFixtures.SLICEE.nick()) >= 0
                        && GtFixtures.menuSlot(leader, GtFixtures.UNDERSCORE.nick()) >= 0, "control: the NULL generation page draws Wraith and both persons");
                // 行动也按数据：这个阵营没有的能力，命令被拒；NULL 的同一条被接受到参数检查
                var no = LeaderDispatcher.dispatch(new LeaderDispatcher.Issuer(server.createCommandSourceStack(), leader, true), LeaderDispatcher.Action.of(id, "faction", "spokeNight", "on"));
                ctx.assertTrue(!no.ok() && no.text().contains("没有这个能力"), "the gate-only faction refuses an ability it does not declare: " + no.text());
                ctx.assertTrue(LeaderDispatcher.declared(id, "gate") && LeaderDispatcher.declared(id, "stage") && !LeaderDispatcher.declared(id, "tnt") && !LeaderDispatcher.declared(id, "cannon")
                        && LeaderDispatcher.declared("null", "tnt") && LeaderDispatcher.declared("null", "cannon") && LeaderDispatcher.declared("null", "spokeNight"),
                        "what an army can do is read from its faction file");
                leader.closeContainer();
                end(ctx, List.of(), List.of(id));
                return true;
            } catch (RuntimeException failed) {
                if (!"spokeishere".equals(a.preset().id())) a.changePreset(server, "spokeishere");
                end(ctx, List.of(), List.of(id));
                throw failed;
            }
        });
    }

    /**
     * 一个面板管身上所有信物（docs/design/panel_tidy_1115.md「主面板布局」，作者 11-15「信物也删掉，单纯就是把技能放在 2 3 行包含所有信物技能，
     * 然后别的地方的兵种啊什么的也是所有信物同步的」——取代 S4 的「换信物就换一支军队的面板」）：带两件信物时第 1 行没有信物格，
     * 第 2 行是两支军队技能的并集（地狱门两支都有、占同一格，TNT 只有 NULL 有也画），标题写两支；「生成」一下两支各按自己的那一份设置生成进自己的军队。
     * 用另一件信物打开：面板对着的军队换成那一支（单个编队的列表跟它走），格子不变。对照：-Dplayerecho.multiArmyPanel=false 时只有主手那一支
     * 作者 11-15 改定「分开，信息格切换」：合在一起的这一版只在 -Dplayerecho.multiArmyPanel=true 下（mergedArmies），默认一个面板一支军队。
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_panel_token_row", structure = "fakesoldiers-gametest:arena", maxTicks = 700)
    public void onePanelCoversEveryCarriedToken(GameTestHelper ctx) {
        int[] phase = {0}, at = {0};
        String id = "gt_gate";
        LeaderPanelGameTests.run(ctx, "gt_row_a", LeaderPanelGameTests.mergedArmies((leader, tick) -> {
            if (tick < 3) return false;
            var server = ctx.getLevel().getServer();
            var inv = leader.getInventory();
            try {
                LeaderArmy a = LeaderArmy.nul(), b = LeaderArmy.of(id);
                int stage = StrikePanel.STAGE_CELL;
                if (phase[0] == 0) {
                    StrikePanel.open(leader);
                    GtFixtures.panel(ctx, leader, "one token");
                    inv.setItem(9, Tokens.claim(leader, b, true, false).token());
                    at[0] = tick;
                    phase[0] = 1;
                    return false;
                }
                if (phase[0] == 1) {
                    if (tick - at[0] < 3 || !leader.onGround()) return false;
                    ctx.assertTrue(leader.getUUID().equals(a.leader) && leader.getUUID().equals(b.leader), "fixture: he leads both armies");
                    ctx.assertTrue(Staging.platform(leader) == null, "fixture: the staging platform is ready");
                    StrikePanel.open(leader);
                    StrikePanel p = GtFixtures.panel(ctx, leader, "two tokens");
                    for (int i = StrikePanel.WITHDRAW_CELL + 1; i < StrikePanel.SQUADS_CELL; i++)
                        ctx.assertTrue(p.army() == a && PanelFixtures.cells(p)[i] == null && filler(p, i), "with two tokens row 1 has no token cells: " + name(p, i));
                    var cells = Arrays.asList(PanelFixtures.cells(p));
                    ctx.assertTrue(PanelFixtures.cells(p)[StrikePanel.GATE_CELL] == StrikePanel.Control.GATE && cells.contains(StrikePanel.Control.TNT)
                            && cells.indexOf(StrikePanel.Control.GATE) == cells.lastIndexOf(StrikePanel.Control.GATE),
                            "row 2 is the union of both armies' skills: one gate cell for both, the NULL-only TNT cell too: " + cells.subList(9, 27));
                    ctx.assertTrue(PanelFixtures.panelArmies(p).equals(List.of(a, b)) && StrikePanel.mainTitle(PanelFixtures.panelArmies(p)).contains(a.label()) && StrikePanel.mainTitle(PanelFixtures.panelArmies(p)).contains(b.label()),
                            "the panel covers both armies and the title names both: " + StrikePanel.mainTitle(PanelFixtures.panelArmies(p)));
                    // 对照：开关关掉时只有主手那一支（同一 tick 里设回去，别的测试看不到）
                    System.setProperty("playerecho.multiArmyPanel", "false");
                    try {
                        ctx.assertTrue(StrikePanel.armies(leader).equals(List.of(a)),
                                "control: with -Dplayerecho.multiArmyPanel=false the panel covers only the hand token's army");
                    } finally {
                        System.setProperty("playerecho.multiArmyPanel", "true");
                    }
                    NullStrike.settings(leader, a).clearGeneration();
                    NullStrike.settings(leader, a).setCount(TroopFixture.SOLDIER.bot, 1);
                    NullStrike.settings(leader, b).clearGeneration();
                    NullStrike.settings(leader, b).setCount(TroopFixture.SOLDIER.bot, 2);
                    GtEvents.logging = true;
                    GtEvents.LOG.clear();
                    GtFixtures.click(leader, stage);
                    GtEvents.logging = false;
                    ctx.assertTrue(GtEvents.LOG.equals(List.of("null faction stage", id + " faction stage")),
                            "the generate cell sends one stage command per carried army (click = the same commands): " + GtEvents.LOG);
                    at[0] = tick;
                    phase[0] = 2;
                    return false;
                }
                if (phase[0] == 2) {
                    if (BotSpawning.joining() > 0 || StagedBots.stagedCount(a) != 1 || StagedBots.stagedCount(b) != 2) {
                        ctx.assertTrue(tick - at[0] < 300, "one click never staged 1 into NULL and 2 into the second army, each with its own settings: "
                                + StagedBots.stagedCount(a) + " / " + StagedBots.stagedCount(b));
                        return false;
                    }
                    var lives = new java.util.HashSet<String>();
                    for (var army : List.of(a, b)) {
                        var members = NullArmy.summonMembers(army, null);
                        ctx.assertTrue(members.size() == (army == a ? 1 : 2) && members.values().stream().allMatch(m ->
                                m.staged() && lives.add(m.life()) && m.placement().matches(Position.bot(io.github.noncontextual.playerecho.army.TroopFixture.of("null", "soldier").bot, 1), io.github.noncontextual.playerecho.army.TroopFixture.bot(army.preset(), "soldier"), leader.getUUID(), false)), "independent soldier positions in " + army.faction);
                    }
                    StrikePanel p = GtFixtures.panel(ctx, leader, "before opening with the other token");
                    NullStrike.settings(leader, a).tnt.batch = 2;
                    NullStrike.settings(leader, b).tnt.batch = 7;
                    // 另一件信物右键（StrikePanel.open 按那件信物的军队）：对着的军队换了，格子与管的军队不变
                    StrikePanel.open(leader, b);
                    StrikePanel q = GtFixtures.panel(ctx, leader, "after opening with the other token");
                    ctx.assertTrue(q != p && q.army() == b && StrikePanel.army(leader) == b && PanelFixtures.panelArmies(q).equals(List.of(b, a)),
                            "the other token makes that army the panel's own, and the panel still covers both");
                    ctx.assertTrue(Arrays.equals(PanelFixtures.cells(q), PanelFixtures.cells(p)), "the skill rows do not change with the hand token");
                    ctx.assertTrue(StrikePanel.mainTitle(PanelFixtures.panelArmies(q)).startsWith(b.label()), "the title starts with the hand token's army: " + StrikePanel.mainTitle(PanelFixtures.panelArmies(q)));
                    ctx.assertTrue(LoreAsserts.text(at(q, StrikePanel.TNT_CELL)).contains("第 2 批") && !LoreAsserts.text(at(q, StrikePanel.TNT_CELL)).contains("第 7 批"),
                            "the NULL TNT cell reads NULL parameters even when the other army owns the panel");
                    leader.containerMenu.clicked(StrikePanel.TNT_CELL, 1, ClickType.PICKUP, leader);
                    ctx.assertTrue(StrikeDrafts.draftSettings(leader).tnt.batch == 2, "TNT editor uses its ability holder's saved batch");
                    leader.containerMenu.clicked(PanelFixtures.slot(StrikePanel.View.TNT, StrikePanel.Control.TNT_BATCH), 0, ClickType.PICKUP, leader);
                    leader.containerMenu.clicked(GtFixtures.choice(leader, 3), 0, ClickType.PICKUP, leader);
                    leader.containerMenu.clicked(PanelClick.CONFIRM, 0, ClickType.PICKUP, leader);
                    ctx.assertTrue(NullStrike.settings(leader, a).tnt.batch == 3 && NullStrike.settings(leader, b).tnt.batch == 7,
                            "saving the TNT batch never overwrites the other army's settings");
                    // 两份设置互不相干，各自存在自己的位置
                    var stored = WorldState.root().getAsJsonObject(StrikeStore.KEY).getAsJsonObject(leader.getStringUUID());
                    ctx.assertTrue(stored.has(StrikeStore.ARMIES) && stored.getAsJsonObject(StrikeStore.ARMIES).has(id) && !stored.has(id),
                            "the second army's settings are saved under armies.<id> of the player's entry: " + stored.keySet());
                    int inB = 0, inA = 0;
                    for (BotUnit u : NullArmy.units().values()) if (!u.standalone()) { if (LeaderArmy.ofUnit(u) == b) inB++; else if (LeaderArmy.ofUnit(u) == a) inA++; }
                    ctx.assertTrue(inB == 2 && inA == 1, "the soldiers that came online belong to their own armies: NULL " + inA + ", second " + inB);
                    leader.closeContainer();
                    Dismissal.dismissAll(server, a);
                    end(ctx, List.of(), List.of(id));
                    return true;
                }
                return false;
            } catch (RuntimeException failed) {
                GtEvents.logging = false;
                Dismissal.dismissAll(server, LeaderArmy.nul());
                end(ctx, List.of(), List.of(id));
                throw failed;
            }
        }));
    }

    /**
     * 身上带 NULL 与下界王国两件信物（panel_tidy_1115，作者 11-15「别的地方的兵种啊什么的也是所有信物同步的」「同一技能可以占同一格」）：
     * 生成页第 1 行 NULL 的兵种、第 2 行下界王国的兵种、第 3 行它的人物，点下界王国的兵种格改的是它那一份草稿，确认后各写进自己的设置；
     * 地狱门格只有一格，进地狱门页后批次格 1 = 一条「null faction gate open 1 +nether」，开出的这批门两支军队都在里面；凋零炮只有 NULL 有也照画。
     * 对照：生成确认前 NULL 的设置没有被下界王国那一格改动
     * 作者 11-15 改定「分开，信息格切换」：合在一起的这一版只在 -Dplayerecho.multiArmyPanel=true 下（mergedArmies），默认一个面板一支军队。
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_panel_two_tokens", structure = "fakesoldiers-gametest:arena", maxTicks = 400)
    public void twoTokensShareTheGenerationPageAndTheGateCell(GameTestHelper ctx) {
        int[] phase = {0}, at = {0};
        String nether = "nether";
        LeaderPanelGameTests.run(ctx, "gt_two_tok", LeaderPanelGameTests.mergedArmies((leader, tick) -> {
            if (tick < 3) return false;
            var server = ctx.getLevel().getServer();
            try {
                LeaderArmy a = LeaderArmy.nul(), nk = LeaderArmy.of(nether);
                if (phase[0] == 0) {
                    leader.getInventory().setItem(9, Tokens.claim(leader, nk, true, false).token());
                    at[0] = tick;
                    phase[0] = 1;
                    return false;
                }
                if (phase[0] == 1) {
                    if (tick - at[0] < 3) return false;
                    ctx.assertTrue(leader.getUUID().equals(a.leader) && leader.getUUID().equals(nk.leader), "fixture: he leads both armies");
                    NullStrike.settings(leader, a).clearGeneration();
                    NullStrike.settings(leader, nk).clearGeneration();
                    StrikePanel.open(leader, a);
                    StrikePanel.openFeature(leader, StrikePanel.View.ARMY);
                    StrikePanel g = GtFixtures.panel(ctx, leader, "generation, two tokens");
                    StrikePanel.Control[] c = PanelFixtures.cells(g);
                    ctx.assertTrue(c[0] == StrikePanel.Control.SOLDIERS && c[1] == StrikePanel.Control.GENERALS && c[2] == StrikePanel.Control.COMMANDERS,
                            "row 1 is the NULL ranks: " + Arrays.toString(Arrays.copyOf(c, 9)));
                    ctx.assertTrue(c[9] == StrikePanel.Control.RANK && name(g, 9).startsWith(TroopFixture.roster(nether)[0].label) && c[18] == StrikePanel.Control.POSITION,
                            "row 2 is the nether kingdom's rank, row 3 its persons: " + name(g, 9) + " / " + c[18]);
                    GtFixtures.click(leader, 9);
                    g = GtFixtures.panel(ctx, leader, "after the nether rank click");
                    ctx.assertTrue(GenerationDraft.requested(StrikeDrafts.draftSettings(leader)) == 0, "control: the NULL draft is untouched by the nether kingdom's cell");
                    ctx.assertTrue(PanelFixtures.cells(g)[StrikePanel.GEN_PRESETS_CELL] == StrikePanel.Control.GEN_PRESETS
                            && Arrays.stream(PanelFixtures.cells(g)).noneMatch(cell -> cell == StrikePanel.Control.GEN_PRESET), "combined generation keeps its army sections");
                    GtFixtures.click(leader, StrikePanel.GEN_PRESETS_CELL);
                    GtFixtures.click(leader, GtFixtures.choice(leader, 1));
                    leader.containerMenu.clicked(GtFixtures.choice(leader, 0), 1, ClickType.PICKUP, leader);
                    var preset = PanelPresets.read(leader.getUUID(), nether, "generation", 1);
                    ctx.assertTrue(preset != null && GenerationDraft.requested(StrikeStore.fromJson(preset)) == 1
                            && PanelPresets.read(leader.getUUID(), a.faction, "generation", 1) == null
                            && GenerationDraft.requested(NullStrike.settings(leader, nk)) == 0, "saving the nether preset only changes its own preset bank");
                    GtFixtures.click(leader, ((LeaderChoices) leader.containerMenu).backSlot());
                    GtFixtures.click(leader, ((LeaderChoices) leader.containerMenu).backSlot());
                    ctx.assertTrue(name(GtFixtures.panel(ctx, leader, "generation after preset"), PanelClick.CONFIRM).equals("生成 1 名"),
                            "the combined generation confirmation retains the nether draft");
                    GtFixtures.click(leader, PanelClick.CONFIRM);
                    ctx.assertTrue(NullStrike.settings(leader, nk).count(TroopFixture.roster(nether)[0].bot) == 1 && GenerationDraft.requested(NullStrike.settings(leader, a)) == 0,
                            "confirming writes each section into its own army's settings: nether " + GenerationDraft.requested(NullStrike.settings(leader, nk)) + ", NULL " + GenerationDraft.requested(NullStrike.settings(leader, a)));
                    ctx.assertTrue(StagedBots.stagedCount(nk) == 1 && StagedBots.stagedCount(a) == 0, "only the nether draft generates a Bot");
                    // 主面板：地狱门一格，左键一条命令带上另一支
                    StrikePanel.open(leader, a);
                    StrikePanel m = GtFixtures.panel(ctx, leader, "main, two tokens");
                    var cells = Arrays.asList(PanelFixtures.cells(m));
                    ctx.assertTrue(cells.indexOf(StrikePanel.Control.GATE) == cells.lastIndexOf(StrikePanel.Control.GATE) && cells.contains(StrikePanel.Control.CANNON),
                            "one gate cell for both armies, NULL-only skills drawn too: " + cells.subList(9, 27));
                    NullStrike.settings(leader, a).kind = TargetKind.SELF;
                    NullStrike.settings(leader, a).gates = 1;
                    NullStrike.settings(leader, a).layers = 1;
                    GtEvents.logging = true;
                    GtEvents.LOG.clear();
                    // 地狱门格进地狱门页（作者 11-15「外界左键不再确认 / 关闭」），在批次格上开
                    GtFixtures.click(leader, cells.indexOf(StrikePanel.Control.GATE));
                    ctx.assertTrue(GtFixtures.panel(ctx, leader, "gate page").view() == StrikePanel.View.PORTAL && GtEvents.LOG.isEmpty(), "the gate cell only opens the gate page: " + GtEvents.LOG);
                    GtFixtures.click(leader, StrikePanel.BATCH_ROW);
                    GtEvents.logging = false;
                    ctx.assertTrue(GtEvents.LOG.equals(List.of("null faction gate open 1 +" + nether)), "batch cell 1 sends one open command naming the other army: " + GtEvents.LOG);
                    StrikeJob job = NullStrike.jobOf(a);
                    ctx.assertTrue(job != null && job.has(nk) && job.army == a && NullStrike.jobOf(nk) == job, "the opened gates carry both armies");
                    leader.closeContainer();
                    if (NullStrike.job != null) DeploymentFixtures.abort();
                    LeaderArmy n2 = LeaderArmy.byId(nether);
                    if (n2 != null) Dismissal.dismissAll(server, n2);
                    end(ctx, List.of(), List.of());
                    io.github.noncontextual.playerecho.army.GtArmies.forget(nether);
                    return true;
                }
                return false;
            } catch (RuntimeException failed) {
                GtEvents.logging = false;
                if (NullStrike.job != null) DeploymentFixtures.abort();
                end(ctx, List.of(), List.of());
                io.github.noncontextual.playerecho.army.GtArmies.forget(nether);
                throw failed;
            }
        }));
    }

    /**
     * 一个面板一支军队，信息格切换（作者 11-15「分开，信息格切换」，docs/design/panel_tidy_1115.md「主面板布局」）：信息格名字写「阵营（时期）」；
     * 只有一件信物时左键不换（动作栏说明）；带两件时左键换到下一件信物的军队、再左键回到第一支（按信物位置的顺序，到头回头）；
     * 右键 = 特殊角色自动技能子页（special_role_autoskills_1210，不发命令），Shift + 左键 = 各编队状态页。默认面板不合并：第 2 行只有这支军队的技能
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_panel_info_switch", structure = "fakesoldiers-gametest:arena", maxTicks = 300)
    public void theInfoCellSwitchesArmiesAndTogglesAutomation(GameTestHelper ctx) {
        int[] phase = {0}, at = {0};
        String nether = "nether";
        LeaderPanelGameTests.run(ctx, "gt_info_sw", (leader, tick) -> {
            if (tick < 3) return false;
            var server = ctx.getLevel().getServer();
            try {
                LeaderArmy a = LeaderArmy.nul();
                int info = StrikePanel.INFO_CELL;
                if (phase[0] == 0) {
                    StrikePanel.open(leader, a);
                    StrikePanel p = GtFixtures.panel(ctx, leader, "one token");
                    ctx.assertTrue(name(p, info).startsWith(StrikePanel.armyName(a)) && StrikePanel.armyName(a).equals(a.label() + "（" + a.preset().label() + "）"),
                            "the info cell names the army and its era: " + name(p, info));
                    GtFixtures.click(leader, info);
                    ctx.assertTrue(GtFixtures.panel(ctx, leader, "after left click, one token").army() == a, "control: with one token the left click does not switch");
                    leader.getInventory().setItem(9, Tokens.claim(leader, LeaderArmy.of(nether), true, false).token());
                    at[0] = tick;
                    phase[0] = 1;
                    return false;
                }
                if (tick - at[0] < 3) return false;
                LeaderArmy nk = LeaderArmy.of(nether);
                ctx.assertTrue(leader.getUUID().equals(nk.leader), "fixture: he leads the nether kingdom too");
                StrikePanel.open(leader, a);
                StrikePanel p = GtFixtures.panel(ctx, leader, "NULL panel, two tokens");
                ctx.assertTrue(PanelFixtures.panelArmies(p).equals(List.of(a)) && Arrays.asList(PanelFixtures.cells(p)).contains(StrikePanel.Control.CANNON), "by default the panel is one army's");
                GtFixtures.click(leader, info);
                StrikePanel q = GtFixtures.panel(ctx, leader, "after left click");
                ctx.assertTrue(q.army() == nk && StrikePanel.army(leader) == nk && name(q, info).startsWith(StrikePanel.armyName(nk)) && !Arrays.asList(PanelFixtures.cells(q)).contains(StrikePanel.Control.CANNON),
                        "left click switches the panel to the next token's army, with that army's cells: " + name(q, info));
                GtFixtures.click(leader, info);
                ctx.assertTrue(GtFixtures.panel(ctx, leader, "after second left click").army() == a, "and the next left click wraps back to the first army");
                // special_role_autoskills_1210：信息格右键进特殊角色自动技能子页，不再切自动化
                boolean before = OrderFixtures.automation(a);
                GtEvents.logging = true;
                GtEvents.LOG.clear();
                leader.containerMenu.clicked(info, 1, net.minecraft.world.inventory.ClickType.PICKUP, leader);
                GtEvents.logging = false;
                ctx.assertTrue(leader.containerMenu instanceof LeaderChoices && OrderFixtures.automation(a) == before && GtEvents.LOG.isEmpty(),
                        "right click opens the special-role auto skills page and sends no command: " + leader.containerMenu.getClass().getSimpleName() + " " + GtEvents.LOG);
                StrikePanel.open(leader, a);
                GtFixtures.panel(ctx, leader, "NULL panel again");
                leader.containerMenu.clicked(info, 0, net.minecraft.world.inventory.ClickType.QUICK_MOVE, leader);
                ctx.assertTrue(leader.containerMenu instanceof LeaderChoices, "shift + left click opens the army status page");
                leader.closeContainer();
                end(ctx, List.of(), List.of());
                io.github.noncontextual.playerecho.army.GtArmies.forget(nether);
                return true;
            } catch (RuntimeException failed) {
                GtEvents.logging = false;
                end(ctx, List.of(), List.of());
                io.github.noncontextual.playerecho.army.GtArmies.forget(nether);
                throw failed;
            }
        });
    }

    private static InteractionResult use(GameTestHelper ctx, ServerPlayer p, InteractionHand hand) {
        return p.gameMode.useItem(p, ctx.getLevel(), p.getItemInHand(hand), hand);
    }

    /**
     * S4.4：主手的信物是指挥棒。盾信物（数据 open = sneakUse）在主手：潜行 + 右键开面板、没有举盾；不潜行右键 → 举盾、不开面板。
     * 盾信物在副手：右键只举盾，潜行也不开面板；主手拿方块潜行右键仍是放方块。图腾（open = use）在主手不潜行就开。
     * 面板开的是主手那件信物的军队。各组互为对照：差别只在潜行与否、在哪只手
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_panel_shield_open", structure = "fakesoldiers-gametest:arena", maxTicks = 200)
    public void aShieldTokenOpensThePanelOnlyOnSneakUseInTheMainHand(GameTestHelper ctx) {
        int[] phase = {0}, at = {0};
        String id = "gt_shield";
        LeaderPanelGameTests.run(ctx, "gt_shd_a", (leader, tick) -> {
            if (tick < 3) return false;
            var server = ctx.getLevel().getServer();
            var inv = leader.getInventory();
            try {
                LeaderArmy a = LeaderArmy.nul(), s = LeaderArmy.of(id);
                if (phase[0] == 0) {
                    inv.setItem(9, Tokens.claim(leader, s, true, false).token());
                    at[0] = tick;
                    phase[0] = 1;
                    return false;
                }
                if (tick - at[0] < 3) return false;
                ItemStack totem = leader.getMainHandItem().copy(), shield = inv.getItem(9).copy();
                ctx.assertTrue("null".equals(Tokens.validArmy(totem)) && id.equals(Tokens.validArmy(shield)) && shield.is(Items.SHIELD)
                        && leader.getUUID().equals(a.leader) && leader.getUUID().equals(s.leader), "fixture: the totem in the main hand, the shield token in the pack, he leads both");
                // 图腾在主手：不潜行右键就开，开的是 NULL 军的
                leader.setShiftKeyDown(false);
                use(ctx, leader, InteractionHand.MAIN_HAND);
                ctx.assertTrue(GtFixtures.panel(ctx, leader, "totem use").army() == a, "the totem in the main hand opens the NULL panel on a plain use");
                leader.closeContainer();
                // 盾在主手，不潜行：举盾，不开面板
                leader.setItemInHand(InteractionHand.MAIN_HAND, shield);
                inv.setItem(9, totem);
                use(ctx, leader, InteractionHand.MAIN_HAND);
                ctx.assertTrue(!(leader.containerMenu instanceof StrikePanel) && leader.isUsingItem() && leader.getUseItem().is(Items.SHIELD),
                        "shield token in the main hand, not sneaking: the shield is raised and no panel opens");
                leader.releaseUsingItem();
                // 盾在主手，潜行：开面板（它那支军队的），没有举盾
                leader.setShiftKeyDown(true);
                use(ctx, leader, InteractionHand.MAIN_HAND);
                ctx.assertTrue(GtFixtures.panel(ctx, leader, "shield sneak use").army() == s && !leader.isUsingItem(),
                        "shield token in the main hand, sneaking: its army's panel opens and the shield is not raised");
                leader.closeContainer();
                // 盾在副手：右键只是原版举盾，潜行也不开面板（右键开面板只认主手的信物）
                leader.setItemInHand(InteractionHand.OFF_HAND, shield);
                leader.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.STICK));
                leader.setShiftKeyDown(false);
                use(ctx, leader, InteractionHand.MAIN_HAND);
                use(ctx, leader, InteractionHand.OFF_HAND);
                ctx.assertTrue(!(leader.containerMenu instanceof StrikePanel) && leader.isUsingItem() && leader.getUsedItemHand() == InteractionHand.OFF_HAND,
                        "shield token in the off hand, not sneaking: the shield is raised and no panel opens");
                leader.releaseUsingItem();
                leader.setShiftKeyDown(true);
                use(ctx, leader, InteractionHand.MAIN_HAND);
                use(ctx, leader, InteractionHand.OFF_HAND);
                ctx.assertTrue(!(leader.containerMenu instanceof StrikePanel) && leader.isUsingItem() && leader.getUsedItemHand() == InteractionHand.OFF_HAND,
                        "shield token in the off hand, sneaking: the shield is raised and no panel opens");
                leader.releaseUsingItem();
                // 副手是盾信物，主手拿方块潜行右键：方块那一下归主手，不开面板；潜行右键箱子：也不开面板
                leader.setShiftKeyDown(true);
                leader.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.COBBLESTONE));
                use(ctx, leader, InteractionHand.MAIN_HAND);
                ctx.assertTrue(!(leader.containerMenu instanceof StrikePanel), "sneak-using a block item with the shield token in the off hand opens no panel");
                leader.releaseUsingItem();
                var chest = new net.minecraft.core.BlockPos(10, 1, 12);
                ctx.setBlock(chest, net.minecraft.world.level.block.Blocks.CHEST);
                var hit = new net.minecraft.world.phys.BlockHitResult(Vec3.atCenterOf(ctx.absolutePos(chest)), net.minecraft.core.Direction.UP, ctx.absolutePos(chest), false);
                leader.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
                leader.gameMode.useItemOn(leader, ctx.getLevel(), leader.getMainHandItem(), InteractionHand.MAIN_HAND, hit);
                leader.gameMode.useItemOn(leader, ctx.getLevel(), leader.getOffhandItem(), InteractionHand.OFF_HAND, hit);
                ctx.assertTrue(!(leader.containerMenu instanceof StrikePanel), "sneak right-clicking a chest with the shield token in the off hand opens no panel");
                leader.closeContainer();
                leader.releaseUsingItem();
                ctx.setBlock(chest, net.minecraft.world.level.block.Blocks.AIR);
                // 左键手势按主手：面板给 NULL 军开的选点，主手换成盾信物就取消；主手是图腾时左键点到的目标只发给 NULL 军
                leader.setShiftKeyDown(false);
                leader.setItemInHand(InteractionHand.OFF_HAND, ItemStack.EMPTY);
                leader.setItemInHand(InteractionHand.MAIN_HAND, totem);
                inv.setItem(9, shield);
                var husk = SoldierGameTests.dummy(ctx, new Vec3(10.5, 1, 14.5));
                GtEvents.LOG.clear();
                GtEvents.logging = true;
                LeaderClick.beginPick(leader, "entity", "attack", a.faction, "all", "全部", java.util.List.of());
                InteractionResult r = StrikeInteractions.onAttackEntity(leader, ctx.getLevel(), InteractionHand.MAIN_HAND, husk, null);
                GtEvents.logging = false;
                ctx.assertTrue(r == InteractionResult.FAIL && GtEvents.LOG.size() == 1 && GtEvents.LOG.get(0).startsWith("null order attack"),
                        "left-clicking a target with the totem in the main hand sends one attack order, to the totem's army only: " + GtEvents.LOG);
                husk.discard();
                GtEvents.LOG.clear();
                leader.closeContainer();
                end(ctx, List.of(), List.of(id));
                return true;
            } catch (RuntimeException failed) {
                GtEvents.logging = false;
                leader.setShiftKeyDown(false);
                end(ctx, List.of(), List.of(id));
                throw failed;
            }
        });
    }

    /**
     * OFFTOKEN1213：副手的信物不开面板，只当指挥棒；两只手都是信物时主手的说了算。选点状态里副手持信物左键方块选点、左键活体选目标，
     * 平时副手信物不改左键；选点中信物离手即取消。对照：同一场景只差信物在哪只手 / 有没有选点
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_panel_offhand_token", structure = "fakesoldiers-gametest:arena", maxTicks = 200)
    public void anOffhandTokenOpensThePanelAndPicksPointsLikeTheMainHand(GameTestHelper ctx) {
        int[] phase = {0}, at = {0};
        String id = "gt_shield";
        ItemStack[] held = new ItemStack[2];
        LeaderPanelGameTests.run(ctx, "gt_offh_a", (leader, tick) -> {
            if (tick < 3) return false;
            var server = ctx.getLevel().getServer();
            try {
                LeaderArmy a = LeaderArmy.nul(), s = LeaderArmy.of(id);
                if (phase[0] == 0) {
                    held[0] = leader.getMainHandItem().copy();
                    held[1] = Tokens.claim(leader, s, true, false).token();
                    leader.getInventory().setItem(9, held[1]);
                    at[0] = tick;
                    phase[0] = 1;
                    return false;
                }
                ItemStack totem = held[0], shield = held[1];
                if (phase[0] == 1) {
                    if (tick - at[0] < 3) return false;
                    ctx.assertTrue("null".equals(Tokens.validArmy(totem)) && id.equals(Tokens.validArmy(shield)), "fixture: a NULL totem and a shield token he leads");
                    ctx.assertTrue(shield.is(Items.SHIELD), "fixture: the test faction gt_shield's token is a shield");
                    // 图腾在副手、主手是没有右键动作的木棍：右键不开面板（右键开面板只认主手的信物）
                    leader.setShiftKeyDown(false);
                    leader.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.STICK));
                    leader.setItemInHand(InteractionHand.OFF_HAND, totem);
                    use(ctx, leader, InteractionHand.MAIN_HAND);
                    ctx.assertTrue(!(leader.containerMenu instanceof StrikePanel), "control: the stick in the main hand opens nothing");
                    use(ctx, leader, InteractionHand.OFF_HAND);
                    ctx.assertTrue(!(leader.containerMenu instanceof StrikePanel), "the totem in the off hand opens no panel");
                    // 两只手都是信物：主手的盾说了算——不潜行举盾，副手图腾那一下不开；潜行开盾那支军队的
                    leader.setItemInHand(InteractionHand.MAIN_HAND, shield);
                    use(ctx, leader, InteractionHand.MAIN_HAND);
                    ctx.assertTrue(!(leader.containerMenu instanceof StrikePanel) && leader.isUsingItem() && leader.getUsedItemHand() == InteractionHand.MAIN_HAND,
                            "both hands hold tokens, not sneaking: the main-hand shield is raised");
                    leader.releaseUsingItem();
                    use(ctx, leader, InteractionHand.OFF_HAND);
                    ctx.assertTrue(!(leader.containerMenu instanceof StrikePanel), "both hands hold tokens: the off-hand totem does not open a panel");
                    leader.setShiftKeyDown(true);
                    use(ctx, leader, InteractionHand.MAIN_HAND);
                    ctx.assertTrue(GtFixtures.panel(ctx, leader, "both hands sneak use").army() == s, "both hands hold tokens, sneaking: the main hand's army panel opens");
                    leader.closeContainer();
                    leader.setShiftKeyDown(false);
                    // 选点：主手木棍、副手图腾
                    leader.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.STICK));
                    leader.getInventory().setItem(9, shield);
                    ctx.assertTrue(LeaderClick.leftArmy(leader) == null, "control: without a pick the off-hand token leaves left clicks to vanilla");
                    var husk = SoldierGameTests.dummy(ctx, new Vec3(10.5, 1, 14.5));
                    ctx.assertTrue(StrikeInteractions.onAttackEntity(leader, ctx.getLevel(), InteractionHand.MAIN_HAND, husk, null) == InteractionResult.PASS,
                            "control: without a pick a left click on a mob with the off-hand token is a normal attack");
                    GtEvents.LOG.clear();
                    GtEvents.logging = true;
                    LeaderClick.clear();
                    LeaderClick.beginArea(leader, 4, a.faction, "all", "全部", java.util.List.of());
                    ctx.assertTrue("null".equals(LeaderClick.leftArmy(leader)), "during a pick the off-hand token takes left clicks");
                    var block = leader.blockPosition().below().east();
                    leader.setShiftKeyDown(false);
                    leader.connection.handlePlayerAction(new net.minecraft.network.protocol.game.ServerboundPlayerActionPacket(
                            net.minecraft.network.protocol.game.ServerboundPlayerActionPacket.Action.START_DESTROY_BLOCK, block, net.minecraft.core.Direction.UP, 1));
                    String diag = "pick=" + OrderFixtures.pick(leader) + " sneak=" + leader.isShiftKeyDown() + " ground=" + leader.onGround() + " mode=" + leader.gameMode.getGameModeForPlayer()
                            + " range=" + leader.isWithinBlockInteractionRange(block, 1.0) + " left=" + LeaderClick.leftArmy(leader);
                    if (GtEvents.LOG.isEmpty()) diag += " hook=" + io.github.noncontextual.playerecho.platform.Hooks.ATTACK_BLOCK.first(l -> l.interact(leader, ctx.getLevel(), InteractionHand.MAIN_HAND, block, net.minecraft.core.Direction.UP), InteractionResult.PASS) + " log=" + GtEvents.LOG;
                    ctx.assertTrue(OrderFixtures.pick(leader) == null && GtEvents.LOG.size() == 1 && GtEvents.LOG.get(0).startsWith("null order area"),
                            "left-clicking a block with the token in the off hand picks the point: " + GtEvents.LOG + " " + diag);
                    ctx.assertTrue(!ctx.getLevel().getBlockState(block).isAir(), "the picked block is not broken");
                    GtEvents.LOG.clear();
                    LeaderClick.clear();
                    LeaderClick.beginPick(leader, "entity", "attack", a.faction, "all", "全部", java.util.List.of());
                    InteractionResult r = StrikeInteractions.onAttackEntity(leader, ctx.getLevel(), InteractionHand.MAIN_HAND, husk, null);
                    ctx.assertTrue(r == InteractionResult.FAIL && GtEvents.LOG.size() == 1 && GtEvents.LOG.get(0).startsWith("null order attack"),
                            "left-clicking a mob with the token in the off hand picks the target: " + GtEvents.LOG);
                    GtEvents.logging = false;
                    GtEvents.LOG.clear();
                    husk.discard();
                    // 选点中信物离手：取消
                    LeaderClick.clear();
                    LeaderClick.beginArea(leader, 4, a.faction, "all", "全部", java.util.List.of());
                    leader.setItemInHand(InteractionHand.OFF_HAND, ItemStack.EMPTY);
                    leader.getInventory().setItem(10, totem);
                    at[0] = tick;
                    phase[0] = 2;
                    return false;
                }
                if (tick - at[0] < 2) return false;
                ctx.assertTrue(OrderFixtures.pick(leader) == null, "the pick ends once the token leaves both hands");
                end(ctx, List.of(), List.of(id));
                return true;
            } catch (RuntimeException failed) {
                GtEvents.logging = false;
                leader.setShiftKeyDown(false);
                end(ctx, List.of(), List.of(id));
                throw failed;
            }
        });
    }

    private static String soldier(GameTestHelper ctx, ServerPlayer owner, int squad, LeaderArmy army) {
        ctx.assertTrue(GtFixtures.troop(GtStaging.world(owner), GtStaging.cell(owner), 0,
                TroopFixture.SOLDIER, owner.getUUID(), true, squad, army), "fixture: staged soldier for " + army.faction);
        return BotSpawning.lastSpawned;
    }

    private static com.google.gson.JsonObject batchOf(String army, String state) {
        if (!(WorldState.root().get(DeploymentClaims.BATCH_KEY) instanceof com.google.gson.JsonObject all)) return null;
        for (var row : all.entrySet())
            if (row.getValue() instanceof com.google.gson.JsonObject record && PearlRecord.text(record, "kind").equals("stealth")
                    && army.equals(StealthDeployment.army(record)) && (state == null || state.equals(PearlRecord.text(record, "state")))) return record;
        return null;
    }

    private static boolean carriesHorn(ServerPlayer p, String army) {
        for (var box : List.<net.minecraft.world.Container>of(p.getInventory(), p.getEnderChestInventory()))
            for (int i = 0; i < box.getContainerSize(); i++) if (SpokeSupplies.markedHorn(box.getItem(i)) && army.equals(ArmyToolItem.army(box.getItem(i)))) return true;
        return false;
    }

    /**
     * S4.5 / generation_1206 G3.3、G3.4：工具永远属于原军队，使用不查信物。不带信物的人吹标记为第二支军队的号角：送出的是第二支分配好的那一批，NULL 军的那一批原样等着。
     * 对照：没有标记的旧号角按 NULL 军工作；领一套普通 kit 后只留信物，号角都清掉（G3.2）
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_tool_army_tag", structure = "fakesoldiers-gametest:arena", maxTicks = 1400)
    public void aTaggedHornActsForItsOwnArmy(GameTestHelper ctx) {
        int[] phase = {0}, at = {0};
        String id = "gt_tool", other = "gt_tool_b";
        List<String> names = new ArrayList<>();
        LeaderPanelGameTests.run(ctx, "gt_tool_a", (leader, tick) -> {
            if (tick < 3) return false;
            var server = ctx.getLevel().getServer();
            var inv = leader.getInventory();
            try {
                LeaderArmy a = LeaderArmy.nul(), b = LeaderArmy.of(id);
                if (phase[0] == 0) {
                    inv.setItem(9, Tokens.claim(leader, b, true, false).token());
                    CritFixGameTests.spawn(ctx, other, new Vec3(16.5, 1, 6.5), 0);
                    at[0] = tick;
                    phase[0] = 1;
                    return false;
                }
                var stranger = server.getPlayerList().getPlayerByName(other);
                if (stranger == null || stranger.tickCount < 5) return false;
                if (phase[0] == 1) {
                    if (tick - at[0] < 5) return false;
                    ctx.assertTrue(leader.getUUID().equals(a.leader) && leader.getUUID().equals(b.leader), "fixture: he leads both armies");
                    ctx.assertTrue(Staging.platform(leader) == null, "fixture: the staging platform is ready");
                    names.add(soldier(ctx, leader, 4, a));
                    names.add(soldier(ctx, leader, 4, b));
                    at[0] = tick;
                    phase[0] = 2;
                    return false;
                }
                var pa = server.getPlayerList().getPlayerByName(names.get(0));
                var pb = server.getPlayerList().getPlayerByName(names.get(1));
                if (pa == null || pb == null || NullArmy.unitOf(pa) == null || NullArmy.unitOf(pb) == null || BotSpawning.joining() > 0) {
                    ctx.assertTrue(tick - at[0] < 300, "fixture: the staged soldiers never came online");
                    return false;
                }
                ItemStack tagged = SpokeSupplies.horn(id), plain = SpokeSupplies.horn();
                if (phase[0] == 2) {
                    if (pa.tickCount < 20 || pb.tickCount < 20) return false;
                    ctx.assertTrue(id.equals(ArmyToolItem.army(tagged)) && "null".equals(ArmyToolItem.army(plain)) && !plain.getOrDefault(DataComponents.CUSTOM_DATA, net.minecraft.world.item.component.CustomData.EMPTY).copyTag().contains(ArmyToolItem.KEY),
                            "a horn issued for the second army carries its id; the NULL horn carries no tag, as before");
                    String sa = StealthDeployment.prepareBatch(leader, a.faction, Set.of(4)), sb = StealthDeployment.prepareBatch(leader, b.faction, Set.of(4));
                    ctx.assertTrue(sa.startsWith("已分配") && sb.startsWith("已分配") && StealthDeployment.ready(leader, a.faction) == 1 && StealthDeployment.ready(leader, b.faction) == 1
                            && batchOf("null", "prepared") != null && batchOf(id, "prepared") != null && batchOf("null", "prepared") != batchOf(id, "prepared"),
                            "fixture: each army has its own prepared stealth batch: " + sa + " / " + sb);
                    // generation_1206 G3.3：吹号是工具使用，不查信物。不带任何信物的人吹第二支的号角：送出的是第二支的那一批，NULL 的那批不动
                    stranger.getInventory().clearContent();
                    stranger.setItemInHand(InteractionHand.MAIN_HAND, tagged.copy());
                    InteractionResult allowed = HornControl.beforeUse(stranger, InteractionHand.MAIN_HAND, stranger.getMainHandItem());
                    HornControl.afterBlow(stranger, InteractionHand.MAIN_HAND, stranger.getMainHandItem());
                    ctx.assertTrue(allowed == InteractionResult.PASS && batchOf(id, "prepared") == null && batchOf(id, "warming") != null && EquipmentEscrow.held(pb),
                            "anyone blowing the second army's horn sends the second army's batch: " + allowed + " " + LeaderNotify.pending(stranger));
                    ctx.assertTrue(batchOf("null", "prepared") != null && StealthDeployment.ready(leader, a.faction) == 1 && !EquipmentEscrow.held(pa),
                            "the NULL army's batch is untouched and its soldier keeps his gear");
                    // 夹具把 NULL 图腾放在主手：挪进背包（挪，不是复制：两件同一信物会被判失效）
                    inv.setItem(10, leader.getMainHandItem().copy());
                    leader.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
                    at[0] = tick;
                    phase[0] = 4;
                    return false;
                }
                if (phase[0] == 4) {
                    // 第二支的那一批落地后，左键它的号角下令穿甲，等这一批结束
                    var record = batchOf(id, null);
                    String state = record == null ? "" : PearlRecord.text(record, "state");
                    if ((state.equals("landed") || state.equals("revealing")) && !record.has("revealRequested") && (tick - at[0]) % 10 == 0) {
                        leader.setItemInHand(InteractionHand.MAIN_HAND, tagged.copy());
                        ctx.assertTrue(HornControl.leftClick(leader, false), "the tagged horn takes the left click");
                    }
                    if (DeploymentFixtures.active()) {
                        ctx.assertTrue(tick - at[0] < 700, "the second army's batch never finished: state " + state + " " + LeaderNotify.pending(leader));
                        return false;
                    }
                    ctx.assertTrue(!pb.isRemoved() && !EquipmentEscrow.held(pb) && batchOf("null", "prepared") != null, "the second army's soldier is out with his gear back; the NULL batch is still waiting");
                    // 对照：没有标记的旧号角按 NULL 军工作
                    leader.setItemInHand(InteractionHand.MAIN_HAND, plain.copy());
                    at[0] = tick;
                    phase[0] = 5;
                    return false;
                }
                if (phase[0] == 5) {
                    if (tick - at[0] < 2) return false;
                    InteractionResult allowed = HornControl.beforeUse(leader, InteractionHand.MAIN_HAND, leader.getMainHandItem());
                    HornControl.afterBlow(leader, InteractionHand.MAIN_HAND, leader.getMainHandItem());
                    ctx.assertTrue(allowed == InteractionResult.PASS && batchOf("null", "prepared") == null && batchOf("null", "warming") != null && EquipmentEscrow.held(pa),
                            "control: a horn without a tag sends the NULL army's batch: " + allowed + " " + LeaderNotify.pending(leader));
                    // 领一套普通 kit：只留信物，号角不论带不带标记都清掉（generation_1206 G3.2）
                    inv.setItem(20, tagged.copy());
                    var kit = Kits.builtinEntry(server, "troop:null_soldier.spoke", new com.google.gson.JsonObject());
                    String no = ArmyKits.claim(leader, kit);
                    ctx.assertTrue(no == null, "fixture: the kit was claimed: " + no);
                    ctx.assertTrue(!carriesHorn(leader, id) && !carriesHorn(leader, "null"), "after claiming a kit no horn is kept, tagged or not");
                    ctx.assertTrue(Tokens.carries(leader, "null") && Tokens.carries(leader, id), "both tokens are still carried");
                    end(ctx, names, List.of(id), other);
                    return true;
                }
                return false;
            } catch (RuntimeException failed) {
                end(ctx, names, List.of(id), other);
                throw failed;
            }
        });
    }

    /**
     * S4.6：过期面板拒绝。用图腾打开面板、切到第二支军队，这时第二支的信物被拿走而图腾还在：下一次点击不执行、提示、面板关闭——编队页和选择箱同样。
     * 另两组：信物被重领作废；图腾弹掉。对照：信物还在 → 同一格点击照常执行
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_panel_stale_token", structure = "fakesoldiers-gametest:arena", maxTicks = 200)
    public void aPanelWhoseTokenIsGoneRefusesTheNextClick(GameTestHelper ctx) {
        int[] phase = {0}, at = {0};
        String id = "gt_stale";
        LeaderPanelGameTests.run(ctx, "gt_stale_a", (leader, tick) -> {
            if (tick < 3) return false;
            var server = ctx.getLevel().getServer();
            var inv = leader.getInventory();
            try {
                LeaderArmy a = LeaderArmy.nul(), b = LeaderArmy.of(id);
                if (phase[0] == 0) {
                    inv.setItem(9, Tokens.claim(leader, b, true, false).token());
                    at[0] = tick;
                    phase[0] = 1;
                    return false;
                }
                if (tick - at[0] < 3) return false;
                int particles = PanelFixtures.slot(StrikePanel.View.MAIN, StrikePanel.Control.PATROL_PARTICLES);
                java.util.function.BooleanSupplier on = () -> UxSettings.patrolParticles(WorldState.root(), leader.getUUID());
                boolean original = on.getAsBoolean();
                // 用图腾打开，切到第二支
                StrikePanel.open(leader, b);
                StrikePanel p = GtFixtures.panel(ctx, leader, "switched");
                ctx.assertTrue(p.army() == b && Tokens.validArmy(leader.getMainHandItem()).equals("null"), "fixture: opened with the totem, switched to the second army");
                // 对照：信物还在，同一格照常执行
                boolean before = on.getAsBoolean();
                GtFixtures.click(leader, particles);
                ctx.assertTrue(on.getAsBoolean() != before && leader.containerMenu == p, "control: with the token still carried the click is carried out and the panel stays open");
                // 第二支的信物被拿走，图腾还在
                ItemStack second = inv.removeItemNoUpdate(9);
                before = on.getAsBoolean();
                GtFixtures.click(leader, particles);
                ctx.assertTrue(on.getAsBoolean() == before && !(leader.containerMenu instanceof StrikePanel)
                        && LeaderNotify.pending(leader).stream().anyMatch(m -> m.contains("信物已失效")) && Tokens.carries(leader, "null"),
                        "the selected army's token is gone while the totem is still carried: the click does nothing, says so, and the panel closes: " + LeaderNotify.pending(leader));
                // 编队页、选择箱同一条规则
                SquadPanel.openAssign(leader);
                ctx.assertTrue(leader.containerMenu instanceof SquadPanel, "fixture: the squad page is open");
                int drawn = -1;
                for (int i = 0; i < 54 && drawn < 0; i++) if (!leader.containerMenu.getSlot(i).getItem().is(Items.BLACK_STAINED_GLASS_PANE)) drawn = i;
                ctx.assertTrue(drawn >= 0, "fixture: the squad page has a cell to click");
                GtFixtures.click(leader, drawn);
                ctx.assertTrue(!(leader.containerMenu instanceof SquadPanel), "the squad page refuses and closes too");
                ActiveTargets.open(leader, 0);
                ctx.assertTrue(leader.containerMenu instanceof LeaderChoices, "fixture: a choice box is open");
                int listed = b.activeTargets.size();
                GtFixtures.click(leader, GtFixtures.choice(leader, 0));
                ctx.assertTrue(!(leader.containerMenu instanceof LeaderChoices) && b.activeTargets.size() == listed, "the choice box refuses and closes too");
                // 另一组：信物被重领作废（档案换了编号，他身上那枚旧的不再有效）
                inv.setItem(9, second);
                StrikePanel.open(leader, b);
                p = GtFixtures.panel(ctx, leader, "before the re-issue");
                Tokens.issue(server, b);
                ctx.assertTrue(Tokens.validArmy(inv.getItem(9)) == null, "fixture: the token he carries was invalidated by a re-issue");
                before = on.getAsBoolean();
                GtFixtures.click(leader, particles);
                ctx.assertTrue(on.getAsBoolean() == before && !(leader.containerMenu instanceof StrikePanel), "a re-issued token: the open panel refuses and closes");
                // 另一组：图腾弹掉（编号清空）
                StrikePanel.open(leader, a);
                p = GtFixtures.panel(ctx, leader, "before the pop");
                before = on.getAsBoolean();
                GtFixtures.click(leader, particles);
                ctx.assertTrue(on.getAsBoolean() != before && leader.containerMenu == p, "control: the NULL panel works while the totem is valid");
                Tokens.consumed(LeaderArmy.nul().faction);
                before = on.getAsBoolean();
                GtFixtures.click(leader, particles);
                ctx.assertTrue(on.getAsBoolean() == before && !(leader.containerMenu instanceof StrikePanel), "a popped totem: the open panel refuses and closes");
                if (on.getAsBoolean() != original) UxOps.togglePatrolParticles(leader);
                end(ctx, List.of(), List.of(id));
                return true;
            } catch (RuntimeException failed) {
                end(ctx, List.of(), List.of(id));
                throw failed;
            }
        });
    }
}
