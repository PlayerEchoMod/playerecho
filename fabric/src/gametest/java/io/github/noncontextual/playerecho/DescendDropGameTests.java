package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.input.InputGuard;
import io.github.noncontextual.playerecho.brain.skill.mobility.Descend;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

/** One real follow task: the fixture never manufactures a Drop or moves the body after initialization. */
public class DescendDropGameTests {
    @GameTest(environment = "fakesoldiers-gametest:ac_descend_drop_cliff", structure = "fakesoldiers-gametest:arena_escape", maxTicks = 1400)
    public void aRealPearlDescentCanWalkOffItsCheckedDeepExit(GameTestHelper ctx) {
        long[] began = {-1}, firstDrop = {-1}, walkAt = {-1}, attemptAt = {-1};
        Descend[] attempt = {null};
        int[] teleports = {0};
        boolean[] left = {false}, used = {false};
        Vec3 top = new Vec3(40.5, 101, 24.5);
        LeaderOrderGameTests.army(ctx, 11180571, "gt_drop_master", 1, (leader, tick) -> {
            var actors = SoldierGameTests.units(ctx);
            ctx.assertTrue(actors.size() == 1, "fixture has one real follower");
            var bot = actors.getFirst();
            var u = NullArmy.unitOf(bot);
            var in = BotInput.of(bot);
            var snap = u.shadow == null ? null : u.shadow.snap;
            if (began[0] < 0) {
                ctx.assertTrue(GtFixtures.defaultTroop(u, TroopFixture.SOLDIER) && snap != null && in.aim != null && !InputGuard.OFF, "fixture uses the normal sword follower, native aim and enabled consequence checks");
                for (int x = 38; x <= 42; x++) for (int z = 22; z <= 26; z++) ctx.setBlock(new BlockPos(x, 100, z), Blocks.STONE);
                for (int i = 0; i < 36; i++) bot.getInventory().setItem(i, ItemStack.EMPTY);
                bot.getInventory().setItem(0, new ItemStack(Items.DIAMOND_SWORD));
                bot.getInventory().setItem(5, new ItemStack(Items.ENDER_PEARL, 16));
                u.habits.profile().override("tier.base", 3);
                u.habits.profile().override("tier.aim", 3);
                u.habits.profile().override("tier.pearlThrow", 3);
                u.habits.profile().override("descend.only", "pearl");
                Vec3 at = ctx.absoluteVec(top);
                bot.teleportTo(ctx.getLevel(), at.x, at.y, at.z, java.util.Set.of(), 180, 0, false);
                bot.setDeltaMovement(Vec3.ZERO);
                bot.fallDistance = 0;
                teleports[0] = snap.self.pearlTeleports;
                began[0] = tick;
                return false;
            }
            long elapsed = tick - began[0];
            var descent = u.shadow == null ? null : u.shadow.descend;
            var probe = BrainProbe.of(u);
            ctx.assertTrue(bot.isAlive() && bot.level() == ctx.getLevel(), "the same follower survives in the fixture world");
            ctx.assertTrue(in.aim != null, "native aim remains bound so the aim hazard precheck really runs");
            if (descent != null && descent.active() && descent.method() == Descend.Method.PEARL && "WALK".equals(descent.phaseName())
                    && in.approvedFall == 4096 && in.guard.plan != null && in.guard.plan.land() != null && "descend".equals(in.moveBy)) {
                if (firstDrop[0] < 0) {
                    firstDrop[0] = elapsed;
                    attempt[0] = descent;
                    walkAt[0] = probe.legacy("shadow.descend.phaseAt", Long.class);
                    attemptAt[0] = probe.legacy("shadow.descend.started", Long.class);
                }
            }
            int pearls = 0;
            for (int i = 0; i < 36; i++) if (bot.getInventory().getItem(i).is(Items.ENDER_PEARL)) pearls += bot.getInventory().getItem(i).getCount();
            used[0] |= pearls < 16;
            double y = ctx.relativeVec(bot.position()).y;
            if (firstDrop[0] >= 0 && y < top.y - .6 && snap != null && snap.self.pearlTeleports == teleports[0]) left[0] = true;
            if (firstDrop[0] >= 0 && !left[0]) {
                String phase = descent == null ? "-" : descent.phaseName();
                boolean same = descent == attempt[0] && descent.active() && descent.method() == Descend.Method.PEARL
                        && probe.legacy("shadow.descend.started", Long.class) == attemptAt[0]
                        && ("WALK".equals(phase) && probe.legacy("shadow.descend.phaseAt", Long.class) == walkAt[0]
                                || "FALL".equals(phase) || "PEARL_WAIT".equals(phase));
                ctx.assertTrue(same, "first real planned WALK must physically exit before abandoning or reselecting: dropAt=" + firstDrop[0]
                        + " walkAt=" + walkAt[0] + " nowPhase=" + phase + " pos=" + ctx.relativeVec(bot.position()) + " pearls=" + pearls);
            }
            if (elapsed % 20 == 0) SoldierGameTests.log("DESCEND-DROP t=%d uuid=%s pos=%s ground=%s dropAt=%d left=%s pearls=%d teleports=%s phase=%s owner=%s request=%s native=%s applied=%d yaw=%.2f collision=%s keys=%s yield=%d edge=%d plan=%s guard=%s verdictAt=%d verdict=%s",
                    elapsed, bot.getUUID(), ctx.relativeVec(bot.position()), bot.onGround(), firstDrop[0], left[0], pearls,
                    snap == null ? "-" : snap.self.pearlTeleports, descent == null ? "-" : descent.phaseName(), in.moveBy, in.frame(), bot.getLastClientInput(),
                    in.appliedForward, bot.getYRot(), bot.horizontalCollision, in.keysNow, in.yieldDiag, in.edgeDiag, in.guard.plan, in.guard.last, in.guard.cTick, in.guard.cVerdict);
            if (firstDrop[0] >= 0 && left[0] && used[0] && snap != null && snap.self.pearlTeleports > teleports[0] && bot.onGround() && y <= 2) {
                SoldierGameTests.log("DESCEND-DROP PASS t=%d firstDrop=%d uuid=%s pearls=%d teleports=%d", elapsed, firstDrop[0], bot.getUUID(), pearls, snap.self.pearlTeleports - teleports[0]);
                return true;
            }
            ctx.assertTrue(elapsed < 1100, "real checked Drop must leave the high platform and complete its native pearl descent; dropAt=" + firstDrop[0] + " left=" + left[0] + " pearls=" + pearls + " phase=" + (descent == null ? "-" : descent.phaseName()));
            return false;
        });
    }
}
