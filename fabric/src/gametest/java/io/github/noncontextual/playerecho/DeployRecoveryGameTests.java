package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.deploy.DeploymentFixtures;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderDispatcher;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.deploy.DeploymentReservations;
import io.github.noncontextual.playerecho.deploy.NullStrike;
import io.github.noncontextual.playerecho.deploy.Staging;
import io.github.noncontextual.playerecho.deploy.StrikeJob;
import io.github.noncontextual.playerecho.deploy.StrikeSettings;
import io.github.noncontextual.playerecho.kits.EquipmentEscrow;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.world.TargetKind;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;

import java.util.List;
import java.util.Locale;
import java.util.Set;

/** DEP1206 B1：作者转来的 B 站反馈「送回待命区之后无法再出兵」 */
public class DeployRecoveryGameTests {
    private static List<BotUnit> units(ServerPlayer owner) {
        return NullArmy.units().values().stream().filter(u -> owner.getUUID().equals(u.owner)).toList();
    }

    /** 号角出兵落地等左键 → 送回待命区 → 再开地狱门出兵：兵回到待命区、不再被占用，地狱门照常把他们送出来 */
    @GameTest(environment = "fakesoldiers-gametest:ac_dep_return_redeploy", structure = "fakesoldiers-gametest:arena", maxTicks = 1400)
    public void hornLandedThenReturnedToStageCanDeployAgain(GameTestHelper ctx) {
        int[] phase = {0}, mark = {0};
        StrikeJob[] gate = {null};
        LeaderPanelGameTests.run(ctx, "gt_dep_return", (owner, tick) -> {
            var server = ctx.getLevel().getServer();
            if (phase[0] == 0) {
                if (tick == 0) StealthApproachGameTests.clearResidue(ctx);
                if (tick < 3) return false;
                ctx.assertTrue(Staging.platform(owner) == null, "real staging platform");
                for (int i = 0; i < 2; i++) ctx.assertTrue(GtFixtures.troop(GtStaging.world(owner), GtStaging.cell(owner), 0,
                        TroopFixture.SOLDIER, owner.getUUID(), true, 4), "real staged unit");
                phase[0] = 1; return false;
            }
            var roster = units(owner);
            if (roster.size() != 2) { ctx.assertTrue(tick < 200, "staged units did not come online"); return false; }
            if (phase[0] == 1) {
                ctx.assertTrue(StealthTrace.prep(owner, Set.of(4)).startsWith("已分配") && StealthTrace.start(owner).startsWith("已开始"), "horn deploy squad 4");
                mark[0] = tick; phase[0] = 2; return false;
            }
            if (phase[0] == 2) {
                if (roster.stream().anyMatch(u -> GtStaging.standing(server.getPlayerList().getPlayer(u.id)))) {
                    ctx.assertTrue(tick - mark[0] < 300, "horn batch never landed");
                    return false;
                }
                ctx.assertTrue(roster.stream().allMatch(u -> EquipmentEscrow.held(server.getPlayerList().getPlayer(u.id))), "landed and waiting for the leader's left click");
                var reply = LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(owner), LeaderDispatcher.Action.of("null", "returnstage").at("4"));
                SoldierGameTests.log("[dep] returnstage -> %s", reply.text());
                ctx.assertTrue(reply.ok(), "return the landed horn squad to the staging area: " + reply.text());
                mark[0] = tick; phase[0] = 3; return false;
            }
            if (phase[0] == 3) {
                for (var u : roster) {
                    var body = server.getPlayerList().getPlayer(u.id);
                    ctx.assertTrue(GtStaging.standing(body) && u.command.held() && !EquipmentEscrow.held(body)
                            && !DeploymentReservations.reserved(body.getName().getString().toLowerCase(Locale.ROOT)),
                            "returned unit is staged with its gear and no longer reserved: " + body.getName().getString());
                }
                var army = LeaderArmy.nul();
                var settings = NullStrike.settings(owner, army);
                settings.kind = TargetKind.SELF;
                settings.gates = settings.layers = 1;
                settings.placement = StrikeSettings.Placement.SURFACE;
                String opened = NullStrike.start(owner, army);
                gate[0] = NullStrike.jobOf(army);
                ctx.assertTrue(gate[0] != null, "open a gate: " + opened);
                mark[0] = tick; phase[0] = 4; return false;
            }
            if (phase[0] == 4) {
                if (!gate[0].all) { ctx.assertTrue(tick - mark[0] < 400, "gate did not open"); return false; }
                String refusal = NullStrike.deploy(server, Set.of(4), gate[0]);
                SoldierGameTests.log("[dep] gate deploy -> %s", refusal);
                ctx.assertTrue(refusal == null, "gate deploy after the return must not be blocked: " + refusal);
                mark[0] = tick; phase[0] = 5; return false;
            }
            if (roster.stream().anyMatch(u -> u.command.held())) { ctx.assertTrue(tick - mark[0] < 500, "returned units never came out of the gate"); return false; }
            DeploymentFixtures.abort();
            return true;
        });
    }

    /** RETREAT1212 作者「要不撤退就无条件撤退吧」：号角出兵还在路上、其中一名开着箱子手里拿着东西，送回待命区照样全收 */
    @GameTest(environment = "fakesoldiers-gametest:ac_dep_return_midflight", structure = "fakesoldiers-gametest:arena", maxTicks = 800)
    public void returnToStageIsUnconditional(GameTestHelper ctx) {
        int[] phase = {0}, mark = {0};
        LeaderPanelGameTests.run(ctx, "gt_dep_midflight", (owner, tick) -> {
            var server = ctx.getLevel().getServer();
            if (phase[0] == 0) {
                if (tick == 0) StealthApproachGameTests.clearResidue(ctx);
                if (tick < 3) return false;
                for (int i = 0; i < 2; i++) ctx.assertTrue(GtFixtures.troop(GtStaging.world(owner), GtStaging.cell(owner), 0,
                        TroopFixture.SOLDIER, owner.getUUID(), true, 4), "real staged unit");
                phase[0] = 1; return false;
            }
            var roster = units(owner);
            if (roster.size() != 2) { ctx.assertTrue(tick < 200, "staged units did not come online"); return false; }
            if (phase[0] == 1) {
                ctx.assertTrue(StealthTrace.prep(owner, Set.of(4)).startsWith("已分配") && StealthTrace.start(owner).startsWith("已开始"), "horn deploy squad 4");
                mark[0] = tick; phase[0] = 2; return false;
            }
            if (phase[0] == 2) {
                if (tick - mark[0] < 30) return false;
                var first = server.getPlayerList().getPlayer(roster.get(0).id);
                ctx.assertTrue(roster.stream().allMatch(u -> DeploymentReservations.reserved(server.getPlayerList().getPlayer(u.id).getName().getString().toLowerCase(Locale.ROOT))),
                        "both are still in the horn batch");
                first.openMenu(new net.minecraft.world.SimpleMenuProvider((id, inv, pl) -> net.minecraft.world.inventory.ChestMenu.threeRows(id, inv), net.minecraft.network.chat.Component.literal("gt")));
                first.containerMenu.setCarried(new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.CLAY_BALL, 3));
                var reply = LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(owner), LeaderDispatcher.Action.of("null", "returnstage").at("4"));
                SoldierGameTests.log("[dep] midflight returnstage -> %s", reply.text());
                ctx.assertTrue(reply.ok() && reply.text().startsWith("已送回待命区 2 名") && !reply.text().contains("未送回"), "both return mid-flight: " + reply.text());
                mark[0] = tick; phase[0] = 3; return false;
            }
            if (tick - mark[0] < 5) return false;
            for (var u : roster) {
                var body = server.getPlayerList().getPlayer(u.id);
                ctx.assertTrue(GtStaging.standing(body) && u.command.held() && !EquipmentEscrow.held(body)
                        && !DeploymentReservations.reserved(body.getName().getString().toLowerCase(Locale.ROOT)) && body.containerMenu == body.inventoryMenu
                        && body.containerMenu.getCarried().isEmpty(), "returned unit is staged, geared, free and not holding a menu: " + body.getName().getString());
            }
            return true;
        });
    }
}
