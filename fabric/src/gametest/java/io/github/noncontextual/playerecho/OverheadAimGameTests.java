package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.input.BotInput;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;

/** OVERHEAD1212：g1212_r1 t5618–5684 */
public class OverheadAimGameTests {
    @GameTest(environment="fakesoldiers-gametest:ac_overhead_aim",structure="fakesoldiers-gametest:arena",maxTicks=400)
    public void aSoldierLooksUpAndHitsATargetHoveringRightAboveIt(GameTestHelper ctx) {
        hitsUnseenTarget(ctx, 1212, new net.minecraft.world.phys.Vec3(11.7, 3.4, 11.5), true, 0f, 300);
    }

    /** OVERHEAD1212 二：g1212_r3 4QXURV7zaNvS t5233–5449（看身体中点时贴身目标的眼睛出了竖直视野） */
    @GameTest(environment="fakesoldiers-gametest:ac_overhead_behind",structure="fakesoldiers-gametest:arena",maxTicks=400)
    public void aSoldierSeesATargetStandingRightInFrontWhileLookingDown(GameTestHelper ctx) {
        hitsUnseenTarget(ctx, 1213, new net.minecraft.world.phys.Vec3(11.5, 1, 12.2), false, 45f, 40);
    }

    /** F24：先正面看见，绕到背后受击，再亲眼找到。同一目标的旧搜索视角应当交还。 */
    @GameTest(environment="fakesoldiers-gametest:ac_overhead_behind",structure="fakesoldiers-gametest:arena",maxTicks=160)
    public void turnAfterRearHitEndsOnReacquisition(GameTestHelper ctx) {
        SoldierGameTests.reset(ctx, 1214);
        SoldierGameTests.arena(ctx, 34);
        var at = new net.minecraft.world.phys.Vec3(11.5, 1, 11.5);
        var target = SoldierGameTests.dummy(ctx, at.add(0, 0, 3));
        target.setSilent(true);
        SoldierGameTests.spawn(ctx, at, 0f, NullArmy.Rank.SOLDIER, null);
        long[] hit = {-1};
        boolean[] turned = {false};
        ctx.onEachTick(() -> {
            var p = SoldierGameTests.unit(ctx);
            if (p == null) return;
            var u = NullArmy.unitOf(p);
            if (u.memory.id() != target.getId()) return;
            if (hit[0] < 0) {
                if (!u.targetSeen()) return;
                var behind = p.position().subtract(p.getForward().multiply(1, 0, 1).normalize().scale(2));
                target.snapTo(behind.x, p.getY(), behind.z, 0, 0);
                if (p.hurtServer(ctx.getLevel(), p.damageSources().mobAttack(target), 1f)) hit[0] = ctx.getTick();
                return;
            }
            boolean orient = u.memory.orienting(ctx.getLevel().getServer().getTickCount());
            if (!u.targetSeen()) turned[0] |= orient;
            else if (turned[0]) {
                var look = BotInput.of(p).lookBy;
                SoldierGameTests.log("F24 +%d yaw=%.1f seen=true orient=%s look=%s", ctx.getTick() - hit[0],
                        p.getYRot(), orient, look);
                ctx.assertTrue(!orient && !"ORIENT".equals(look), "still searching after seeing the attacker");
                ctx.succeed();
            }
        });
    }

    private static void hitsUnseenTarget(GameTestHelper ctx, int seed, net.minecraft.world.phys.Vec3 at, boolean hover, float pitch, int deadline) {
        SoldierGameTests.reset(ctx, seed);
        SoldierGameTests.arena(ctx, 34);
        var target = SoldierGameTests.dummy(ctx, at);
        target.setNoGravity(hover);
        SoldierGameTests.spawn(ctx, new net.minecraft.world.phys.Vec3(11.5, 1, 11.5), 0f, NullArmy.Rank.SOLDIER, null);
        ServerPlayer[] bot = {null};
        long[] found = {-1};
        double[] minPitch = {90};
        StringBuilder trace = new StringBuilder();
        ctx.onEachTick(() -> {
            if (bot[0] == null) {
                if ((bot[0] = SoldierGameTests.unit(ctx)) == null) return;
                found[0] = ctx.getTick();
                bot[0].setXRot(pitch);
                NullArmy.unitOf(bot[0]).command.hunt(target.getUUID());
                return;
            }
            long t = ctx.getTick() - found[0];
            minPitch[0] = Math.min(minPitch[0], bot[0].getXRot());
            if (t % 10 == 0 && t <= 100) {
                var probe = BrainProbe.of(bot[0]);
                var tv = probe.targetView();
                BotInput in = BotInput.of(bot[0]);
                trace.append(String.format("t%d pitch %.0f skill %s lookBy %s want %.0f visible %s; ", t, bot[0].getXRot(), probe.primarySkill(), in.lookBy, in.pitch,
                        tv == null ? "-" : String.valueOf(tv.visible)));
            }
            var view = BrainProbe.of(bot[0]).targetView();
            if (hover ? target.getHealth() < target.getMaxHealth() : view != null && view.visible) ctx.succeed();
            else if (t > deadline) {
                SoldierGameTests.log("[overhead] %s", trace);
                ctx.fail("the soldier never found the unseen target next to it: min pitch " + String.format("%.0f", minPitch[0]));
            }
        });
    }
}
