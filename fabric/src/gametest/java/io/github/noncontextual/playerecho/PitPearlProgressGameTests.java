package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.NullArmy;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownEnderpearl;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import java.util.HashSet;
import java.util.Set;

/**
 * replay_fix_1121 A2 (r2 t0–5748): a full-HP follower standing on a plateau 40 blocks above and ~115 blocks away from its leader, with the only
 * lower ground a bowl on the far side (sealed down to y = 30 like solid terrain), must not pearl into the bowl. Every pearl it throws has to land at least 4 blocks (3D) closer to the leader.
 */
public class PitPearlProgressGameTests {
    static final double MIN_GAIN = 4;

    @GameTest(environment = "fakesoldiers-gametest:ac_pit_pearl_progress", structure = "fakesoldiers-gametest:arena_escape", maxTicks = 1400)
    public void pitPearlsMustGainOnTheLeader(GameTestHelper ctx) {
        long[] began = {-1};
        int[] teleports = {0}, thrown = {0}, landed = {0};
        Vec3[] from = {null}, ground = {null};
        Set<Integer> seen = new HashSet<>();
        Vec3 lip = new Vec3(148.5, 41, 60.5);
        LeaderOrderGameTests.army(ctx, 11210302, "gt_pit_master", 1, (leader, tick) -> {
            var actors = SoldierGameTests.units(ctx);
            ctx.assertTrue(actors.size() == 1, "fixture has one real follower");
            var bot = actors.getFirst();
            var u = NullArmy.unitOf(bot);
            var snap = u.shadow == null ? null : u.shadow.snap;
            if (began[0] < 0) {
                ctx.assertTrue(snap != null, "fixture uses the normal follower brain");
                build(ctx);
                for (int i = 0; i < 36; i++) bot.getInventory().setItem(i, ItemStack.EMPTY);
                bot.getInventory().setItem(0, new ItemStack(Items.DIAMOND_SWORD));
                bot.getInventory().setItem(5, new ItemStack(Items.ENDER_PEARL, 16));
                u.habits.profile().override("tier.base", 3);
                u.habits.profile().override("tier.aim", 3);
                u.habits.profile().override("tier.pearlThrow", 3);
                Vec3 at = ctx.absoluteVec(lip);
                bot.teleportTo(ctx.getLevel(), at.x, at.y, at.z, Set.of(), -90, 0, false);
                bot.setDeltaMovement(Vec3.ZERO);
                bot.fallDistance = 0;
                teleports[0] = snap.self.pearlTeleports;
                began[0] = tick;
                return false;
            }
            long elapsed = tick - began[0];
            ctx.assertTrue(bot.isAlive(), "follower survives");
            Vec3 goal = leader.position(), here = bot.position();
            // a pearl thrown after stepping off an edge counts from where the body last stood
            Vec3 origin = ground[0] == null ? here : ground[0];
            if (bot.onGround()) ground[0] = here;
            for (ThrownEnderpearl e : ctx.getLevel().getEntitiesOfClass(ThrownEnderpearl.class, bot.getBoundingBox().inflate(64), x -> x.getOwner() == bot))
                if (seen.add(e.getId())) {
                    thrown[0]++;
                    from[0] = origin;
                    SoldierGameTests.log("PIT-PEARL throw t=%d at=%s stood=%s v=%s dLeader=%.1f", elapsed, ctx.relativeVec(here), ctx.relativeVec(origin), e.getDeltaMovement(), origin.distanceTo(goal));
                }
            if (snap != null && snap.self.pearlTeleports > teleports[0]) {
                teleports[0] = snap.self.pearlTeleports;
                landed[0]++;
                Vec3 a = from[0] == null ? here : from[0];
                double gain = a.distanceTo(goal) - here.distanceTo(goal);
                SoldierGameTests.log("PIT-PEARL land t=%d from=%s to=%s gain=%.1f", elapsed, ctx.relativeVec(a), ctx.relativeVec(here), gain);
                ctx.assertTrue(gain >= MIN_GAIN, String.format(java.util.Locale.ROOT,
                        "pearl #%d landed without real progress toward the leader: from %s to %s, gain %.1f < %.0f", landed[0], ctx.relativeVec(a), ctx.relativeVec(here), gain, MIN_GAIN));
            }
            if (elapsed >= 900) {
                SoldierGameTests.log("PIT-PEARL PASS thrown=%d landed=%d pos=%s", thrown[0], landed[0], ctx.relativeVec(here));
                return true;
            }
            return false;
        });
    }

    /**
     * Plateau slab y = 40 (radius 32 around the lip, so no column near the soldier is lower except the bowl), a bowl to +x whose floor is 4 below the
     * lip, and a three-sided wall behind the lip. The leader stands on the arena floor at (40.5, 1, 20.5).
     */
    static void build(GameTestHelper ctx) {
        for (int x = 116; x <= 180; x++)
            for (int z = 28; z <= 92; z++) ctx.setBlock(new BlockPos(x, 40, z), Blocks.STONE);
        for (int x = 149; x <= 156; x++)
            for (int z = 56; z <= 64; z++) {
                ctx.setBlock(new BlockPos(x, 40, z), Blocks.AIR);
                ctx.setBlock(new BlockPos(x, 36, z), Blocks.STONE);
            }
        for (int y = 30; y <= 39; y++) {
            for (int x = 148; x <= 157; x++) {
                ctx.setBlock(new BlockPos(x, y, 55), Blocks.STONE);
                ctx.setBlock(new BlockPos(x, y, 65), Blocks.STONE);
            }
            for (int z = 55; z <= 65; z++) {
                ctx.setBlock(new BlockPos(148, y, z), Blocks.STONE);
                ctx.setBlock(new BlockPos(157, y, z), Blocks.STONE);
            }
        }
        for (int y = 41; y <= 44; y++) {
            for (int z = 58; z <= 62; z++) ctx.setBlock(new BlockPos(147, y, z), Blocks.STONE);
            for (int x = 147; x <= 148; x++) {
                ctx.setBlock(new BlockPos(x, y, 58), Blocks.STONE);
                ctx.setBlock(new BlockPos(x, y, 62), Blocks.STONE);
            }
        }
    }
}
