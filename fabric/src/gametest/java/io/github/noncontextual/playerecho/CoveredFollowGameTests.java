package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderDispatcher;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.Squad;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

/**
 * 作者 11-05 录像（babel:library）：首领在室内，头顶几十格是楼板；_________ 飞来落在首领正上方的楼板顶上（水平 3 格、高 64 格），
 * 之后既不飞也走不下来，一直站着。作者："寻路丢失的概率应当几乎为 0"。
 * 场景：首领站在地面，头顶 20 格一块 15×15 实心楼板（四边悬空，从板边能下来）；_________ 在楼板顶上、水平离首领 3 格，命令 FOLLOW。
 * 判据：1200 tick 内回到首领身边（水平 ≤ 4、高差 ≤ 2）
 */
public class CoveredFollowGameTests {
    @GameTest(environment = "fakesoldiers-gametest:ac_follow_covered", structure = "fakesoldiers-gametest:arena_call", maxTicks = 1600)
    public void underscoreOnTheRoofAboveItsLeaderComesDown(GameTestHelper ctx) {
        int[] phase = {0}, started = {0};
        LeaderPanelGameTests.run(ctx, "gt_follow_cover", (leader, tick) -> {
            var world = ctx.getLevel();
            var server = world.getServer();
            if (phase[0] == 0) {
                if (tick < 3) return false;
                for (int x = 0; x < 80; x++) for (int z = 10; z < 70; z++) world.setBlock(ctx.absolutePos(new BlockPos(x, 0, z)), Blocks.STONE.defaultBlockState(), 3);
                for (int x = 25; x <= 39; x++) for (int z = 33; z <= 47; z++) world.setBlock(ctx.absolutePos(new BlockPos(x, 20, z)), Blocks.STONE.defaultBlockState(), 3);
                var at = ctx.absoluteVec(new Vec3(32.5, 1, 40.5));
                leader.teleportTo(world, at.x, at.y, at.z, java.util.Set.of(), 90, 0, false);
                ctx.assertTrue(GtFixtures.spawn(world, ctx.absoluteVec(new Vec3(35.5, 21, 40.5)),
                        -90, GtFixtures.UNDERSCORE, leader.getUUID(), false, -1), "spawn _________ on the roof above its leader");
                phase[0] = 1;
                return false;
            }
            var unit = NullArmy.units().get(GtFixtures.UNDERSCORE.nick());
            var actor = unit == null ? null : server.getPlayerList().getPlayer(unit.id);
            if (actor == null || actor.tickCount < 3) return false;
            if (phase[0] == 1) {
                int no = LeaderArmy.nul().squadOf(GtFixtures.UNDERSCORE.nick());
                var r = LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(leader), LeaderDispatcher.Action.of("null", "order", "follow").at(Squad.token(LeaderArmy.ROOT_KEYED, no)));
                ctx.assertTrue(r.ok(), "FOLLOW must be accepted: " + r.text());
                started[0] = tick;
                phase[0] = 2;
                return false;
            }
            double dxz = Math.hypot(actor.getX() - leader.getX(), actor.getZ() - leader.getZ()), dy = actor.getY() - leader.getY();
            if ((tick - started[0]) % 100 == 0)
                SoldierGameTests.log("COVERED-FOLLOW t=%d pos=%s dxz=%.1f dy=%.1f ground=%s glide=%s chest=%s branch=%s", tick - started[0], ctx.relativeVec(actor.position()),
                        dxz, dy, actor.onGround(), actor.isFallFlying(), actor.getItemBySlot(EquipmentSlot.CHEST).getItem(), unit.followBranch);
            if (dxz <= 4 && Math.abs(dy) <= 2 && actor.onGround()) {
                SoldierGameTests.log("COVERED-FOLLOW pass: reached the leader %d ticks after FOLLOW", tick - started[0]);
                return true;
            }
            ctx.assertTrue(tick - started[0] < 1200, String.format(java.util.Locale.ROOT,
                    "_________ never left the roof above its leader: dxz=%.1f dy=%.1f ground=%s glide=%s", dxz, dy, actor.onGround(), actor.isFallFlying()));
            return false;
        });
    }
}
