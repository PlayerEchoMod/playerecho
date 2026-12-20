package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.unit.MacePack;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.brain.core.CommandLayer;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.monster.zombie.Husk;
import net.minecraft.world.phys.Vec3;

/** AC-AIR-HANDBACK-1: remove a real selected enemy during native takeoff, then observe actual landing and FOLLOW. */
public class AirTargetLossGameTests {
    @GameTest(environment = "fakesoldiers-gametest:ac_air_target_loss", structure = "fakesoldiers-gametest:arena_open", maxTicks = 900)
    public void airborneTargetLossLandsAndResumesFollow(GameTestHelper ctx) {
        int[] phase = {0}, removedAt = {-1}, landedAt = {-1}, stable = {0};
        boolean[] cleared = {false};
        Husk[] target = {null};
        LeaderPanelGameTests.run(ctx, "gt_air_target_loss", (leader, tick) -> {
            try {
                var world = ctx.getLevel();
                var server = world.getServer();
                Vec3 destination = ctx.absoluteVec(new Vec3(73.5, 1, 40.5));
                ctx.assertTrue(tick < 800, removedAt[0] < 0
                        ? "fixture not triggered: default commander never selected the enemy during a real gliding elytra takeoff/climb"
                        : "target-loss recovery must actually land and resume FOLLOW: removed=" + removedAt[0] + " landed=" + landedAt[0] + " cleared=" + cleared[0]);
                if (phase[0] == 0) {
                    if (tick < 3) return false;
                    SoldierGameTests.arena(ctx, 45);
                    leader.teleportTo(world, destination.x, destination.y, destination.z, java.util.Set.of(), 90, 0, false);
                    ctx.assertTrue(GtFixtures.troop(world, ctx.absoluteVec(new Vec3(5.5, 1, 40.5)), -90,
                            TroopFixture.COMMANDER, leader.getUUID(), false), "fixture: spawn a real default commander");
                    phase[0] = 1;
                    return false;
                }
                var unit = NullArmy.units().values().stream().filter(u -> leader.getUUID().equals(u.owner)).findFirst().orElse(null);
                if (unit == null) return false;
                var actor = server.getPlayerList().getPlayer(unit.id);
                ctx.assertTrue(actor != null && actor.isAlive(), removedAt[0] < 0
                        ? "fixture not triggered: commander disappeared before native airborne target selection"
                        : "target-loss recovery must preserve the live commander");
                if (phase[0] == 1) {
                    ctx.assertTrue(unit.command.mode() == CommandLayer.Mode.FOLLOW, "fixture: retain the original FOLLOW command before selecting an enemy");
                    // OR1126 #2
                    var h = unit.habits.profile();
                    for (String o : new String[]{"windJump", "pearlWind", "ground"}) h.override("mace.opener." + o, 0);
                    h.override("elytraSpear.use", 0);
                    h.override("lunge.use", 0);
                    target[0] = SoldierGameTests.dummy(ctx, ctx.relativeVec(new Vec3(actor.getX() + 20, destination.y, actor.getZ())));
                    unit.command.hunt(target[0].getUUID());
                    phase[0] = 2;
                    return false;
                }
                var mace = BrainProbe.of(unit).legacy("shadow.mace", MacePack.class);
                if (mace == null || mace.snap == null) return false;
                var input = BotInput.of(actor);
                var enemy = mace.snap.target();
                String macro = mace.air.phase();
                if (phase[0] == 2) {
                    ctx.assertTrue(target[0].isAlive(), "fixture not triggered: enemy died before a gliding tick with sight of it");
                    boolean takingOff = macro.startsWith("lift.elytra.") || macro.startsWith("aim.glide.");
                    if (unit.target == target[0] && enemy != null && enemy.id == target[0].getId() && enemy.visible
                            && mace.slot.airRunning() && takingOff && actor.isFallFlying() && !actor.onGround()) {
                        removedAt[0] = tick;
                        target[0].discard();
                        phase[0] = 3;
                        SoldierGameTests.log("AC-AIR-HANDBACK removed t%d pos=%s macro=%s slot=%s move=%s look=%s aim=%s",
                                tick, ctx.relativeVec(actor.position()), macro, mace.slot.state(), input.moveBy, input.lookBy, input.aim != null);
                    }
                } else if (tick > removedAt[0]) {
                    cleared[0] |= unit.target == null && enemy == null;
                    if (actor.onGround() && landedAt[0] < 0) landedAt[0] = tick;
                    boolean home = cleared[0] && landedAt[0] >= 0 && actor.onGround()
                            && unit.command.mode() == CommandLayer.Mode.FOLLOW && !mace.slot.busy()
                            && !mace.continuationActive() && !mace.recovery.owned() && !mace.lift.active()
                            && actor.position().distanceTo(destination) < 7;
                    stable[0] = home ? stable[0] + 1 : 0;
                    if (stable[0] >= 20) {
                        SoldierGameTests.log("AC-AIR-HANDBACK PASS removed=%d landed=%d returned=%d pos=%s", removedAt[0], landedAt[0], tick, ctx.relativeVec(actor.position()));
                        return true;
                    }
                }
                if (tick % 20 == 0) SoldierGameTests.log("AC-AIR-HANDBACK t%d removed=%d pos=%s vel=%s ground=%s glide=%s target=%s visible=%s macro=%s slot=%s continuation=%s/%s recovery=%s order=%s anchor=%s leader=%s move=%s look=%s landed=%d stable=%d",
                        tick, removedAt[0], ctx.relativeVec(actor.position()), actor.getDeltaMovement(), actor.onGround(), actor.isFallFlying(),
                        enemy == null ? null : enemy.id, enemy != null && enemy.visible, macro, mace.slot.state(), mace.continuationActive(), mace.continuation().mode(),
                        mace.recovery.owned(), unit.command.mode(), mace.snap.command.anchor(), mace.snap.lift.leader, input.moveBy, input.lookBy, landedAt[0], stable[0]);
                return false;
            } catch (RuntimeException failure) {
                if (target[0] != null && !target[0].isRemoved()) target[0].discard();
                throw failure;
            }
        });
    }
}
