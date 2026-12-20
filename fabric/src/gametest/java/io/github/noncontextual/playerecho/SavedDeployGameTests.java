package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.ArmyFixtures;
import io.github.noncontextual.playerecho.deploy.DeploymentFixtures;
import io.github.noncontextual.playerecho.ui.PanelFixtures;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.unit.Position;
import io.github.noncontextual.playerecho.ui.DeployShortcut;
import io.github.noncontextual.playerecho.ui.SquadPanel;
import io.github.noncontextual.playerecho.ui.StrikePanel;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderNotify;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.Squad;
import io.github.noncontextual.playerecho.army.SquadTemplates;
import io.github.noncontextual.playerecho.deploy.DeploymentClaims;
import io.github.noncontextual.playerecho.deploy.NullStrike;
import io.github.noncontextual.playerecho.deploy.PearlDeployment;
import io.github.noncontextual.playerecho.deploy.PearlRecord;
import io.github.noncontextual.playerecho.deploy.Staging;
import io.github.noncontextual.playerecho.deploy.StealthDeployment;
import io.github.noncontextual.playerecho.deploy.StrikeSettings;
import io.github.noncontextual.playerecho.world.DeploymentRod;
import io.github.noncontextual.playerecho.world.TargetKind;
import io.github.noncontextual.playerecho.world.WorldState;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import java.util.Set;

public class SavedDeployGameTests {
    @GameTest(environment = "fakesoldiers-gametest:ac_deploy_saved", structure = "fakesoldiers-gametest:arena", maxTicks = 700)
    public void acSavedScopeReallyDeploysWithoutSelectingAgain(GameTestHelper ctx) {
        int[] phase = {0};
        ServerPlayer[] first = {null}, second = {null};
        Vec3[] unselectedStage = {null};
        LeaderPanelGameTests.run(ctx, "gt_deploy_saved", (player, tick) -> {
            if (tick < 3) return false;
            var server = ctx.getLevel().getServer();
            var army = LeaderArmy.nul();
            var settings = NullStrike.settings(player);
            if (phase[0] == 0) {
                settings.transport = StrikeSettings.Transport.GATE;
                settings.kind = TargetKind.SELF;
                settings.gates = settings.layers = 1;
                ctx.assertTrue(Staging.platform(player) == null, "real staging platform available");
                for (int no : new int[]{1, 2}) {
                    army.squads[no].template = new Squad.Binding(player.getUUID(), new SquadTemplates.Template("快捷队" + no, java.util.List.of(Position.bot(io.github.noncontextual.playerecho.army.TroopFixture.of("null", "soldier").bot, 1))));
                    ctx.assertTrue(GtFixtures.troop(Staging.world(player.level()), Staging.nextCell(player), 0, TroopFixture.SOLDIER, player.getUUID(), true, no), "spawn staged squad " + no);
                }
                phase[0] = 1; return false;
            }
            if (phase[0] == 1) {
                for (var unit : NullArmy.units().values()) if (player.getUUID().equals(unit.owner)) {
                    var actor = server.getPlayerList().getPlayer(unit.id);
                    if (actor == null) continue;
                    int no = army.squadOf(actor.getName().getString().toLowerCase(java.util.Locale.ROOT));
                    if (no == 1) first[0] = actor;
                    if (no == 2) second[0] = actor;
                }
                if (first[0] == null || second[0] == null) {
                    ctx.assertTrue(tick < 200, "staged fixtures did not resolve: " + army.members);
                    return false;
                }
                unselectedStage[0] = second[0].position();
                StrikePanel.open(player);
                tap(player, StrikePanel.Control.DEPLOY, 0);
                ctx.assertTrue(GtFixtures.panel(player).view() == StrikePanel.View.MAIN && DeployShortcut.read(player, LeaderArmy.nul()) == null, "first left click refuses instead of selecting or deploying all");
                tap(player, StrikePanel.Control.DEPLOY, 1);
                tap(player, StrikePanel.Control.DEPLOY_SCOPE, 0);
                var picker = (SquadPanel) player.containerMenu;
                picker.clicked(SquadPanel.CLEAR, 0, ClickType.PICKUP, player);
                picker.clicked(PanelFixtures.squadCellIndex(picker, 1), 0, ClickType.PICKUP, player);
                picker.clicked(SquadPanel.CONFIRM, 0, ClickType.PICKUP, player);
                ctx.assertTrue(GtFixtures.panel(player).view() == StrikePanel.View.DEPLOYMENT && DeployShortcut.read(player, LeaderArmy.nul()).squads().keySet().equals(Set.of(1)), "right-click configuration saves only the explicitly confirmed squad");
                ctx.assertTrue(NullArmy.unitOf(first[0]).command.held() && NullArmy.unitOf(second[0]).command.held(), "scope configuration never deploys");
                tap(player, StrikePanel.Control.DEPLOY_RUN, 0);
                var old = DeployShortcut.read(player, LeaderArmy.nul());
                LeaderPanelGameTests.rejectWorldWrites(ctx, () -> ctx.assertTrue(!DeployShortcut.save(player, LeaderArmy.nul(), DeployShortcut.capture(LeaderArmy.nul(), Set.of(2))), "failed scope write rejected"));
                ctx.assertTrue(old.equals(DeployShortcut.read(player, LeaderArmy.nul())), "failed write keeps old scope");
                String identity = army.squads[1].identity;
                try {
                    army.squads[1].identity = java.util.UUID.randomUUID().toString();
                    tap(player, StrikePanel.Control.DEPLOY, 0);
                    ctx.assertTrue(DeployShortcut.problem(player, LeaderArmy.nul()).contains("编队已变化") && NullArmy.unitOf(first[0]).command.held(), "same-number replacement cannot inherit the scope");
                } finally { army.squads[1].identity = identity; }
                // 出兵页同一格：珍珠 = 绑定竿，隐身 = 分配号角投送（可点），地狱门 = 灰格；出兵范围只地狱门可点（作者 11-11）
                for (var t : StrikeSettings.Transport.values()) {
                    settings.transport = t;
                    StrikePanel.openFeature(player, StrikePanel.View.DEPLOYMENT);
                    var cell = GtFixtures.panel(player).getSlot(PanelFixtures.slot(StrikePanel.View.DEPLOYMENT, StrikePanel.Control.DEPLOY_ROD)).getItem();
                    String lore = LoreAsserts.dump(cell);
                    boolean ok = switch (t) {
                        case PEARL -> cell.is(Items.FISHING_ROD) && "选择珍珠竿并绑定编队".equals(LoreAsserts.left(cell));
                        case STEALTH -> cell.is(Items.GOAT_HORN) && "选择编队并分配给号角".equals(LoreAsserts.left(cell)) && lore.contains("主手右键想象号角投送")
                                && java.util.stream.IntStream.range(0, StrikePanel.View.DEPLOYMENT.size()).filter(i -> GtFixtures.panel(player).getSlot(i).getItem().is(Items.GOAT_HORN)).count() == 1;
                        case GATE -> cell.is(Items.GRAY_STAINED_GLASS_PANE);
                    };
                    ctx.assertTrue(ok, t + " deployment rod/horn cell: " + cell.getItem() + " / " + lore);
                    var scopeCell = GtFixtures.panel(player).getSlot(PanelFixtures.slot(StrikePanel.View.DEPLOYMENT, StrikePanel.Control.DEPLOY_SCOPE)).getItem();
                    String scopeLore = LoreAsserts.text(scopeCell);
                    boolean scopeOk = switch (t) {
                        case GATE -> scopeCell.is(Items.CHEST);
                        case PEARL -> scopeCell.is(Items.GRAY_STAINED_GLASS_PANE) && scopeLore.contains("竿绑定的编队");
                        case STEALTH -> scopeCell.is(Items.GRAY_STAINED_GLASS_PANE) && scopeLore.contains("号角已分配的编队");
                    };
                    ctx.assertTrue(scopeOk, t + " scope cell: " + scopeCell.getItem() + " / " + scopeLore);
                    if (t != StrikeSettings.Transport.GATE) {
                        tap(player, StrikePanel.Control.DEPLOY_SCOPE, 0);
                        ctx.assertTrue(player.containerMenu instanceof StrikePanel sp && sp.view() == StrikePanel.View.DEPLOYMENT, t + " scope cell opens no picker");
                    }
                }
                settings.transport = StrikeSettings.Transport.GATE;
                StrikePanel.open(player);
                ctx.assertTrue("1 名".equals(LoreAsserts.kv(GtFixtures.panel(player).getSlot(StrikePanel.DEPLOY_CELL).getItem(), "所选待命")),
                        "gate main button shows the real staged count of the saved scope: " + LoreAsserts.dump(GtFixtures.panel(player).getSlot(StrikePanel.DEPLOY_CELL).getItem()));
                // 作者 11-15：开门在地狱门页的批次格
                tap(player, StrikePanel.Control.GATE, 0);
                tap(player, StrikePanel.Control.GATE_BATCH, 0);
                ctx.assertTrue(NullStrike.job != null, "open actual gate");
                tap(player, StrikePanel.Control.BACK, 0);
                phase[0] = 2; return false;
            }
            if (phase[0] == 2) {
                if (NullStrike.job.opened == 0) return false;
                tap(player, StrikePanel.Control.DEPLOY, 0);
                ctx.assertTrue(player.containerMenu instanceof StrikePanel p && p.view() == StrikePanel.View.MAIN, "left deploy does not open another selector");
                phase[0] = 3; return false;
            }
            if (NullArmy.unitOf(first[0]).command.held()) return false;
            ctx.assertTrue(first[0].level() == ctx.getLevel() && NullArmy.unitOf(second[0]).command.held()
                    && second[0].level() == Staging.world(player.level()) && second[0].position().distanceToSqr(unselectedStage[0]) < 4,
                    "only saved squad actually deploys, the other stays at its staging position");
            return true;
        });
    }

    /**
     * 作者 11-11「非地狱门出兵时在出兵按钮上提示通过右键编辑改为地狱门出兵或使用对应物品」：珍珠 / 隐身左键不出兵、不动竿绑定与号角分配、动作栏给提示；
     * 投送走真界面：出兵页绑竿 → 主手持竿右键方块（PearlDeployment.use）只送竿绑定的编队。隐身的界面分配 → 吹号角见 StealthDeploymentGameTests.concealedStandThenEquip。
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_deploy_items", structure = "fakesoldiers-gametest:arena", maxTicks = 700)
    public void acNonGateLeftClickOnlyHintsAndItemsDeploy(GameTestHelper ctx) {
        int[] phase = {0}, launched = {-1};
        ServerPlayer[] first = {null}, second = {null};
        String[] rodId = {null};
        LeaderPanelGameTests.run(ctx, "gt_deploy_items", (player, tick) -> {
            if (tick < 3) return false;
            var server = ctx.getLevel().getServer();
            var army = LeaderArmy.nul();
            var settings = NullStrike.settings(player);
            if (phase[0] == 0) {
                ctx.assertTrue(Staging.platform(player) == null, "real staging platform available");
                for (int no : new int[]{1, 2})
                    ctx.assertTrue(GtFixtures.troop(Staging.world(player.level()), Staging.nextCell(player), 0, TroopFixture.SOLDIER, player.getUUID(), true, no), "spawn staged squad " + no);
                phase[0] = 1; return false;
            }
            if (phase[0] == 1) {
                for (var unit : NullArmy.units().values()) if (player.getUUID().equals(unit.owner)) {
                    var actor = server.getPlayerList().getPlayer(unit.id);
                    if (actor == null) continue;
                    int no = army.squadOf(actor.getName().getString().toLowerCase(java.util.Locale.ROOT));
                    if (no == 1) first[0] = actor;
                    if (no == 2) second[0] = actor;
                }
                if (first[0] == null || second[0] == null) { ctx.assertTrue(tick < 200, "staged fixtures did not resolve"); return false; }
                // 珍珠：出兵页「绑定珍珠竿与范围」→ 选竿 → 第 1 队 →「绑定」
                if (ArmyFixtures.isValid(player.getMainHandItem())) player.getInventory().setItem(20, player.getMainHandItem().copy());
                player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.FISHING_ROD));
                settings.transport = StrikeSettings.Transport.PEARL;
                StrikePanel.openFeature(player, StrikePanel.View.DEPLOYMENT);
                tap(player, StrikePanel.Control.DEPLOY_ROD, 0);
                int rodCell = -1;
                for (int i = 0; i < 45 && rodCell < 0; i++) if (player.containerMenu.getSlot(i).getItem().is(Items.FISHING_ROD)) rodCell = i;
                ctx.assertTrue(rodCell >= 0, "rod picker lists the main-hand rod");
                player.containerMenu.clicked(rodCell, 0, ClickType.PICKUP, player);
                pick(player, 1);
                rodId[0] = DeploymentRod.binding(player.getMainHandItem());
                ctx.assertTrue(!rodId[0].isEmpty() && GtFixtures.panel(player).view() == StrikePanel.View.MAIN, "rod bound through the panel");
                // 隐身：出兵页「分配号角投送」→ 第 2 队 →「分配」
                settings.transport = StrikeSettings.Transport.STEALTH;
                StrikePanel.openFeature(player, StrikePanel.View.DEPLOYMENT);
                tap(player, StrikePanel.Control.DEPLOY_ROD, 0);
                pick(player, 2);
                ctx.assertTrue(StealthDeployment.ready(player, ContentRegistry.NULL) == 1 && NullArmy.unitOf(second[0]).command.held()
                        && !DeploymentFixtures.active(), "assigning the horn keeps the selected squad on standby");
                // DEP1206 B3：左键 = 上一次。珍珠：背包里没有空的本军投送竿（唯一那根已绑在主手）→ 不可用，悬停第一行与动作栏同一句，什么都不动；
                // 隐身：号角重新装上上一次的分配（第 2 队），仍是 1 名、不出兵；两种都不动竿的绑定
                var root = WorldState.root();
                String pearls = String.valueOf(root.get(DeploymentClaims.PEARL_KEY));
                settings.transport = StrikeSettings.Transport.PEARL;
                StrikePanel.open(player);
                String why = StrikePanel.unavailable("背包里没有空的" + army.label() + "投送竿");
                var lines = LoreAsserts.raw(GtFixtures.panel(player).getSlot(StrikePanel.DEPLOY_CELL).getItem()).lines();
                ctx.assertTrue(lines.get(0).getString().equals(why) && LoreAsserts.unavailableStyled(lines.get(0)),
                        "pearl deploy hover first line names the missing empty rod: " + lines.get(0).getString());
                int said = LeaderNotify.pending(player).size();
                tap(player, StrikePanel.Control.DEPLOY, 0);
                var bar = LeaderNotify.pending(player).subList(said, LeaderNotify.pending(player).size());
                ctx.assertTrue(bar.contains(why) && pearls.equals(String.valueOf(root.get(DeploymentClaims.PEARL_KEY))), "pearl left click shows the same reason and binds nothing: " + bar);
                settings.transport = StrikeSettings.Transport.STEALTH;
                StrikePanel.open(player);
                said = LeaderNotify.pending(player).size();
                tap(player, StrikePanel.Control.DEPLOY, 0);
                bar = LeaderNotify.pending(player).subList(said, LeaderNotify.pending(player).size());
                ctx.assertTrue(bar.stream().anyMatch(m -> m.startsWith("已分配隐身投送 1 名")), "stealth left click re-installs the last horn assignment: " + bar);
                ctx.assertTrue(PearlDeployment.inFlight() == 0 && !DeploymentFixtures.active() && pearls.equals(String.valueOf(root.get(DeploymentClaims.PEARL_KEY)))
                        && rodId[0].equals(DeploymentRod.binding(player.getMainHandItem())) && StealthDeployment.ready(player, ContentRegistry.NULL) == 1
                        && NullArmy.unitOf(first[0]).command.held() && NullArmy.unitOf(second[0]).command.held(), "left clicks deploy nothing and keep the rod binding");
                player.closeContainer();
                // 竿本身投送：右键方块只送竿绑定的第 1 队
                settings.transport = StrikeSettings.Transport.PEARL;
                settings.deploy = StrikeSettings.Deploy.SURGE;
                player.setYRot(0); player.setXRot(55);
                ItemStack rod = player.getMainHandItem();
                PearlDeployment.use(player, rod);
                var record = WorldState.root().getAsJsonObject(DeploymentClaims.PEARL_KEY).getAsJsonObject(rodId[0]);
                var names = PearlRecord.members(record).stream().map(row -> PearlRecord.text(row, "name")).toList();
                ctx.assertTrue(rod.isEmpty() && PearlDeployment.inFlight() > 0 && names.equals(java.util.List.of(first[0].getName().getString().toLowerCase(java.util.Locale.ROOT))),
                        "rod right-click sends exactly the rod's bound squad: " + names + " squad1=" + first[0].getName().getString() + " rodEmpty=" + rod.isEmpty() + " inFlight=" + PearlDeployment.inFlight());
                launched[0] = tick; phase[0] = 2; return false;
            }
            if (PearlDeployment.inFlight() != 0) { ctx.assertTrue(tick - launched[0] < 300, "pearl flight did not finish"); return false; }
            ctx.assertTrue(!NullArmy.unitOf(first[0]).command.held() && NullArmy.unitOf(second[0]).command.held() && StealthDeployment.ready(player, ContentRegistry.NULL) == 1,
                    "squad 1 landed via the rod; squad 2 stays assigned to the horn");
            ctx.assertTrue(StealthDeployment.cancelPrepared(player, ContentRegistry.NULL).startsWith("已解除"), "cleanup: release the horn batch");
            return true;
        });
    }

    /** 选编队页：先全不选，再只选第 n 队，确认 */
    private static void pick(ServerPlayer player, int n) {
        var picker = (SquadPanel) player.containerMenu;
        picker.clicked(SquadPanel.CLEAR, 0, ClickType.PICKUP, player);
        picker.clicked(PanelFixtures.squadCellIndex(picker, n), 0, ClickType.PICKUP, player);
        picker.clicked(SquadPanel.CONFIRM, 0, ClickType.PICKUP, player);
    }

    private static void tap(ServerPlayer player, StrikePanel.Control c, int button) {
        var panel = GtFixtures.panel(player);
        panel.clicked(PanelFixtures.slot(panel.view(), c), button, ClickType.PICKUP, player);
    }
}
