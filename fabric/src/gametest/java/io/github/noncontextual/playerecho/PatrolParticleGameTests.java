package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import io.github.noncontextual.playerecho.ui.PanelFixtures;
import io.github.noncontextual.playerecho.army.OrderFixtures;
import io.github.noncontextual.playerecho.ui.StrikePanel;
import io.github.noncontextual.playerecho.ui.UxSettings;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderClick;
import io.github.noncontextual.playerecho.unit.UnitOrders;
import io.github.noncontextual.playerecho.world.SpokeNight;
import io.github.noncontextual.playerecho.world.DeathSound;
import io.github.noncontextual.playerecho.world.WorldState;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import java.util.List;

public class PatrolParticleGameTests {
    /** 守则 16 的 2B */
    private static boolean patrol(net.minecraft.world.item.ItemStack st, String value) {
        return st.getHoverName().getString().equals("巡逻粒子") && value.equals(LoreAsserts.current(st));
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_patrol_particles", structure = "fakesoldiers-gametest:arena", maxTicks = 240)
    public void actualRecipientPacketsFollowThePersonalButtonAndResumeExistingRoutes(GameTestHelper ctx) {
        int[] phase = {0}, mark = {0}; boolean[] old = {true, true}, atmosphere = {false}, sound = {false};
        io.github.noncontextual.playerecho.brain.core.Ceremony[] idle = {null};
        LeaderPanelGameTests.run(ctx, "gt_patrol_lead", (owner, tick) -> {
            var server = ctx.getLevel().getServer();
            try {
                if (phase[0] == 0) {
                    if (tick < 3) return false;
                    CritFixGameTests.spawn(ctx, "gt_patrol_other", new Vec3(14.5, 1, 10.5), 0);
                    phase[0] = 1; return false;
                }
                var other = server.getPlayerList().getPlayerByName("gt_patrol_other");
                if (other == null || other.tickCount < 3) return false;
                if (phase[0] == 1) {
                    old[0] = UxSettings.patrolParticles(WorldState.root(), owner.getUUID());
                    old[1] = UxSettings.patrolParticles(WorldState.root(), other.getUUID());
                    UxSettings.patrolParticles(WorldState.root(), owner.getUUID(), true);
                    UxSettings.patrolParticles(WorldState.root(), other.getUUID(), true);
                    ctx.assertTrue(WorldState.save(), "establish real visible preferences for two recipients");
                    atmosphere[0] = SpokeNight.on(); sound[0] = DeathSound.on(); idle[0] = LeaderArmy.nul().ceremony(0);
                    StrikePanel.openView(owner, StrikePanel.View.MAIN);
                    var panel = (StrikePanel) owner.containerMenu;
                    var layout = PanelFixtures.layout(StrikePanel.View.MAIN);
                    // 主面板（panel_tidy_1115）：巡逻粒子在第 6 行军队设置的后面
                    int cell = StrikePanel.PATROL_CELL;
                    ctx.assertTrue(layout[StrikePanel.SQUADS_CELL] == StrikePanel.Control.SQUADS && layout[StrikePanel.INSTANT_CELL] == StrikePanel.Control.INSTANT
                            && layout[cell] == StrikePanel.Control.PATROL_PARTICLES && layout[StrikePanel.INFO_CELL] == StrikePanel.Control.STATUS,
                            "particle button is in row 6 after the army settings");
                    ctx.assertTrue(panel.getSlot(cell).getItem().is(Items.END_ROD) && patrol(panel.getSlot(cell).getItem(), "开"), "show minimal actual value");
                    var a = ctx.absoluteVec(new Vec3(10.5, 1, 12.5)); var b = ctx.absoluteVec(new Vec3(17.5, 1, 12.5));
                    var route = new UnitOrders.Route(WorldScope.id(owner), false, List.of(
                            new UnitOrders.Pt(WorldScope.id(owner), a.x, a.y, a.z, 0), new UnitOrders.Pt(WorldScope.id(owner), b.x, b.y, b.z, 0)));
                    PatrolParticlePackets.watch(owner.getUUID(), other.getUUID());
                    LeaderClick.showRoute(owner, route, 200); LeaderClick.showRoute(other, route, 200);
                    ctx.assertTrue(PatrolParticlePackets.count(owner.getUUID()) > 0 && PatrolParticlePackets.count(other.getUUID()) > 0,
                            "native recipient-specific sender accepts actual route markers for both visible viewers");
                    // 守则 2：两个值的状态格，右键 = 上一个值 = 切换（原来右键无反应），不开子页
                    panel.clicked(cell, 1, ClickType.PICKUP, owner);
                    ctx.assertTrue(owner.containerMenu == panel && !UxSettings.patrolParticles(WorldState.root(), owner.getUUID()), "right click switches the personal setting without opening a submenu");
                    panel.clicked(cell, 1, ClickType.PICKUP, owner);
                    ctx.assertTrue(owner.containerMenu == panel && UxSettings.patrolParticles(WorldState.root(), owner.getUUID()), "a second right click switches it back");
                    int beforeFailure = PatrolParticlePackets.count(owner.getUUID());
                    LeaderPanelGameTests.rejectWorldWrites(ctx, () -> panel.clicked(cell, 0, ClickType.PICKUP, owner));
                    LeaderClick.showRoute(owner, route, 200);
                    ctx.assertTrue(UxSettings.patrolParticles(WorldState.root(), owner.getUUID()) && patrol(panel.getSlot(cell).getItem(), "开")
                            && PatrolParticlePackets.count(owner.getUUID()) > beforeFailure, "failed save restores visible title, preference and actual native emission");
                    panel.clicked(cell, 0, ClickType.PICKUP, owner);
                    ctx.assertTrue(!UxSettings.patrolParticles(WorldState.root(), owner.getUUID()) && patrol(panel.getSlot(cell).getItem(), "关"), "left click commits personal hidden mode");
                    PatrolParticlePackets.reset();
                    LeaderClick.showRoute(owner, route, 200); LeaderClick.showRoute(other, route, 200);
                    ctx.assertTrue(PatrolParticlePackets.count(owner.getUUID()) == 0 && PatrolParticlePackets.count(other.getUUID()) > 0,
                            "immediate route draws stop only for the hidden viewer, not for another player's route");
                    int count = PatrolParticlePackets.count(owner.getUUID());
                    ctx.getLevel().sendParticles(owner, ParticleTypes.CRIT, true, true, owner.getX(), owner.getY() + 1, owner.getZ(), 1, 0, 0, 0, 0);
                    ctx.assertTrue(PatrolParticlePackets.count(owner.getUUID()) == count + 1, "native CRIT combat particles remain sendable while route markers are hidden");
                    PatrolParticlePackets.reset();
                    LeaderClick.beginPick(owner, "route", "patrol", "null", "all", "测试路线", java.util.List.of());
                    LeaderClick.attackBlock(owner, owner.blockPosition().below().east());
                    ctx.assertTrue(OrderFixtures.pick(owner) != null && OrderFixtures.pick(owner).route.size() == 1, "real route-edit action remains active when drawing is hidden");
                    mark[0] = tick; phase[0] = 2; return false;
                }
                if (phase[0] == 2) {
                    ctx.assertTrue(PatrolParticlePackets.count(owner.getUUID()) == 0, "periodic PICK and SHOW route rendering must not dispatch packets while hidden");
                    if (tick - mark[0] < LeaderClick.ROUTE_DRAW_EVERY * 2 + 2) return false;
                    ctx.assertTrue(PatrolParticlePackets.count(other.getUUID()) > 0 && OrderFixtures.pick(owner) != null
                            && OrderFixtures.pick(owner).route.size() == 1, "hidden markers neither affect the other recipient nor erase the route-edit state");
                    var panel = (StrikePanel) owner.containerMenu;
                    panel.clicked(StrikePanel.PATROL_CELL, 0, ClickType.PICKUP, owner);
                    ctx.assertTrue(UxSettings.patrolParticles(WorldState.root(), owner.getUUID()) && patrol(panel.getSlot(StrikePanel.PATROL_CELL).getItem(), "开"), "left click restores visible mode");
                    PatrolParticlePackets.reset(); mark[0] = tick; phase[0] = 3; return false;
                }
                if (tick - mark[0] < LeaderClick.ROUTE_DRAW_EVERY + 2) return false;
                ctx.assertTrue(PatrolParticlePackets.count(owner.getUUID()) > 0, "existing editing/preview routes resume native dispatch without recreating a route");
                ctx.assertTrue(SpokeNight.on() == atmosphere[0] && DeathSound.on() == sound[0] && LeaderArmy.nul().ceremony(0) == idle[0], "route visibility never toggles atmosphere, audio or 仪态");
                LeaderClick.cancelPick(owner, "测试结束");
                UxSettings.patrolParticles(WorldState.root(), owner.getUUID(), old[0]); UxSettings.patrolParticles(WorldState.root(), other.getUUID(), old[1]);
                ctx.assertTrue(WorldState.save(), "restore fixture preferences");
                PatrolParticlePackets.stop(); CritFixGameTests.kill(ctx, "gt_patrol_other");
                return true;
            } catch (RuntimeException failure) {
                PatrolParticlePackets.stop(); CritFixGameTests.kill(ctx, "gt_patrol_other"); throw failure;
            }
        });
    }
}
