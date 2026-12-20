package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.NullArmy;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;

/** SHAFT1212：群里 12-12 12:42「null 和水有仇」录像——深水里兵悬在目标上方不上不下；5×5、16 格深的水池，目标在池底 */
public class WaterShaftGameTests {
    @GameTest(environment="fakesoldiers-gametest:ac_water_shaft",structure="fakesoldiers-gametest:arena",maxTicks=800)
    public void aSoldierInDeepWaterReachesTheTargetBelow(GameTestHelper ctx) {
        SoldierGameTests.reset(ctx, 1212);
        SoldierGameTests.arena(ctx, 34);
        int top = 16, r = 2;
        for (int y = 1; y <= top; y++) {
            for (int dx = -r - 1; dx <= r + 1; dx++) for (int dz = -r - 1; dz <= r + 1; dz++)
                ctx.setBlock(new BlockPos(11 + dx, y, 11 + dz), Math.abs(dx) > r || Math.abs(dz) > r ? Blocks.STONE : Blocks.WATER);
        }
        var target = SoldierGameTests.dummy(ctx, new net.minecraft.world.phys.Vec3(11.5, 1, 11.5));
        SoldierGameTests.spawn(ctx, new net.minecraft.world.phys.Vec3(11.5 + r, 10, 11.5), 0f, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = {null};
        long[] found = {-1};
        double[] low = {Double.MAX_VALUE};
        StringBuilder trace = new StringBuilder();
        ctx.onEachTick(() -> {
            if (bot[0] == null) {
                if ((bot[0] = SoldierGameTests.unit(ctx)) == null) return;
                found[0] = ctx.getTick();
                NullArmy.unitOf(bot[0]).command.hunt(target.getUUID());
                trace.append("swim tier ").append(NullArmy.unitOf(bot[0]).nav().swim.tier()).append("; ");
                return;
            }
            long t = ctx.getTick() - found[0];
            double y = ctx.relativeVec(bot[0].position()).y;
            low[0] = Math.min(low[0], y);
            if (t % 20 == 0) {
                var probe = BrainProbe.of(bot[0]);
                var tf = probe.target();
                trace.append(String.format("t%d y%.1f air%d need %s skill %s target %s swim %s shift %s swimT %d floatT %d moveBy %s; ", t, y, bot[0].getAirSupply(), probe.need(), probe.primarySkill(),
                        tf == null ? "-" : tf.source(), bot[0].isSwimming(), bot[0].isShiftKeyDown(), NullArmy.unitOf(bot[0]).nav().swim.swimTicks, NullArmy.unitOf(bot[0]).nav().swim.floatTicks,
                        io.github.noncontextual.playerecho.input.BotInput.of(bot[0]).moveBy));
                var nav = NullArmy.unitOf(bot[0]).nav();
                int now = ctx.getLevel().getServer().getTickCount();
                trace.append(String.format("dest %s unreach %s queued %s descendWanted %s; ", BrainProbe.legacyOf(nav, "lastDest", Object.class), nav.unreachable(now), nav.queued(now), nav.descendWish.descendWanted(now, bot[0])));
            }
            if (low[0] < 3.5 && target.getHealth() < target.getMaxHealth()) {
                SoldierGameTests.log("[shaft] reached the bottom and hit the target at t%d, hp %.0f: %s", t, bot[0].getHealth(), trace);
                ctx.succeed();
            } else if (t > 600) {
                SoldierGameTests.log("[shaft] stuck: lowest y %.1f; %s", low[0], trace);
                ctx.fail("the soldier never reached and hit the target at the bottom of the shaft: lowest y " + String.format("%.1f", low[0]) + ", target hp " + target.getHealth());
            }
        });
    }

}
