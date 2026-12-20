package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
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
        SoldierGameTests.spawn(ctx, at, 0f, TroopFixture.SOLDIER, null);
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
            if (!u.targetSeen()) turned[0] = true;
            else if (turned[0]) {
                var look = BotInput.of(p).lookBy;
                SoldierGameTests.log("F24 +%d yaw=%.1f seen=true orient=%s look=%s", ctx.getTick() - hit[0],
                        p.getYRot(), orient, look);
                ctx.assertTrue(!orient && !"ORIENT".equals(look), "still searching after seeing the attacker");
                ctx.succeed();
            }
        });
    }

    /** F5-1218：对手贴身绕圈（2.5 格、疾跑速度、每 2 秒换向、不出手），量看得见的比例与最久跟丢多少 tick */
    @GameTest(environment="fakesoldiers-gametest:ac_overhead_behind",structure="fakesoldiers-gametest:arena",maxTicks=320)
    public void keepsUpWithAnOpponentCirclingBehind(GameTestHelper ctx) {
        SoldierGameTests.reset(ctx, 1218);
        SoldierGameTests.arena(ctx, 34);
        var at = new net.minecraft.world.phys.Vec3(11.5, 1, 11.5);
        var target = SoldierGameTests.dummy(ctx, at.add(0, 0, 3));
        target.setSilent(true);
        SoldierGameTests.spawn(ctx, at, 0f, TroopFixture.SOLDIER, null);
        double[] angle = {0};
        int[] n = {0, 0, 0, 0}; // 总 / 看见 / 当前连续跟丢 / 最久跟丢
        ctx.onEachTick(() -> {
            var p = SoldierGameTests.unit(ctx);
            if (p == null) return;
            var u = NullArmy.unitOf(p);
            if (n[0] == 0) {
                if (u.memory.id() != target.getId() || !u.targetSeen()) return;
                angle[0] = Math.toRadians(p.getYRot() + 180);
            } else angle[0] += (n[0] / 40 % 2 == 0 ? 1 : -1) * 0.28 / 2.5;
            target.snapTo(p.getX() - Math.sin(angle[0]) * 2.5, p.getY(), p.getZ() + Math.cos(angle[0]) * 2.5, 0, 0);
            target.setHealth(target.getMaxHealth());
            if (n[0]++ == 0) return;
            if (u.targetSeen()) { n[1]++; n[2] = 0; } else n[3] = Math.max(n[3], ++n[2]);
            if (n[0] <= 200) return;
            SoldierGameTests.log("F5-1218 circling: seen %d%%, longest lost %d ticks", 100 * n[1] / n[0], n[3]);
            ctx.assertTrue(n[3] <= 20, "lost the circling opponent for " + n[3] + " ticks, seen " + 100 * n[1] / n[0] + "%");
            ctx.succeed();
        });
    }

    /** F5-1218：对手一下闪到背后 2.8 格站住、不出手也不出声，8 次，量每次多久重新看见（07:49 录像 t1757：站着不动 112 tick 没找到） */
    @GameTest(environment="fakesoldiers-gametest:ac_overhead_behind",structure="fakesoldiers-gametest:arena",maxTicks=1200)
    public void findsAnOpponentStandingStillBehind(GameTestHelper ctx) {
        SoldierGameTests.reset(ctx, 1219);
        SoldierGameTests.arena(ctx, 34);
        var at = new net.minecraft.world.phys.Vec3(11.5, 1, 11.5);
        var target = SoldierGameTests.dummy(ctx, at.add(0, 0, 3));
        target.setSilent(true);
        SoldierGameTests.spawn(ctx, at, 0f, TroopFixture.SOLDIER, null);
        long[] hidden = {-1};
        int[] seenRun = {0};
        java.util.List<Long> took = new java.util.ArrayList<>();
        ctx.onEachTick(() -> {
            var p = SoldierGameTests.unit(ctx);
            if (p == null) return;
            var u = NullArmy.unitOf(p);
            target.setHealth(target.getMaxHealth());
            boolean seen = u.memory.id() == target.getId() && u.targetSeen();
            if (hidden[0] >= 0) {
                long dt = ctx.getTick() - hidden[0];
                if (dt < 2 || !seen && dt < 120) return;
                took.add(dt);
                hidden[0] = -1;
                seenRun[0] = 0;
                if (took.size() == 8) {
                    SoldierGameTests.log("F5-1218 still behind: ticks to see again %s", took);
                    ctx.assertTrue(java.util.Collections.max(took) <= 20, "ticks to see an opponent standing behind: " + took);
                    ctx.succeed();
                }
                return;
            }
            seenRun[0] = seen ? seenRun[0] + 1 : 0;
            if (seenRun[0] < 15) return;
            var f = p.getForward().multiply(1, 0, 1).normalize().scale(2.8);
            target.snapTo(p.getX() - f.x, p.getY(), p.getZ() - f.z, 0, 0);
            target.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
            hidden[0] = ctx.getTick();
        });
    }

    /** F5-1218：对手以疾跑速度一直往背后绕（离 2 格），500 tick 里最久多少 tick 看不见（改前整段背对着，一次都转不过来） */
    @GameTest(environment="fakesoldiers-gametest:ac_overhead_behind",structure="fakesoldiers-gametest:arena_open",maxTicks=700)
    public void catchesAnOpponentWhoKeepsToItsBack(GameTestHelper ctx) {
        keepsBehind(ctx, 1220, false);
    }

    /** F5-1218：同上，残血；进了回血 / 避险的 tick 里估计位置始终跟着它、不为了看它回头（这个夹具里很少进，只报不要求） */
    @GameTest(environment="fakesoldiers-gametest:ac_overhead_behind",structure="fakesoldiers-gametest:arena_open",maxTicks=700)
    public void catchesAnOpponentWhoKeepsToItsBackWhenHurt(GameTestHelper ctx) {
        keepsBehind(ctx, 92072, true);
    }

    private static void keepsBehind(GameTestHelper ctx, long seed, boolean hurt) {
        SoldierGameTests.reset(ctx, seed);
        SoldierGameTests.arena(ctx, 6);
        var at = new net.minecraft.world.phys.Vec3(40.5, 1, 40.5);
        var target = SoldierGameTests.dummy(ctx, at.add(0, 0, 3));
        target.setSilent(true);
        if (hurt) SoldierGameTests.spawnHeld(ctx, at, 0f, TroopFixture.SOLDIER, null);
        else SoldierGameTests.spawn(ctx, at, 0f, TroopFixture.SOLDIER, null);
        var past = new java.util.ArrayDeque<net.minecraft.world.phys.Vec3>();
        int[] n = {0, 0, 0, 0, 0, 0}; // 逃 / 回血且它在背后、其中不知道位置、其中 ORIENT 拿到视角、总 tick、连续看不见、最久看不见
        double[] worst = {0};
        java.util.Map<String, Integer> census = new java.util.TreeMap<>();
        boolean[] met = {false};
        ctx.onEachTick(() -> {
            var p = SoldierGameTests.unit(ctx);
            if (p == null) return;
            var u = NullArmy.unitOf(p);
            target.setHealth(target.getMaxHealth());
            if (!met[0]) {
                if (hurt) {
                    RetreatWindowGameTests.lowHeal(u.habits.profile());
                    RetreatWindowGameTests.apples(p);
                    p.setHealth(8);
                }
                if (u.memory.id() != target.getId() || !u.targetSeen()) return;
                met[0] = true;
            }
            if (hurt) {
                if (!N3NeedGameTests.eating(p) && p.getHealth() > 8) p.setHealth(8);
            } else p.setHealth(p.getMaxHealth());
            String need = N3NeedGameTests.need(p).replaceAll("\\[.*", "");
            census.merge(need, 1, Integer::sum);
            n[3]++;
            n[4] = u.targetSeen() ? 0 : n[4] + 1;
            n[5] = Math.max(n[5], n[4]);
            var flat = target.position().subtract(p.position()).multiply(1, 0, 1).normalize();
            var f = p.getForward().multiply(1, 0, 1).normalize();
            if (flat.dot(f) < 0 && (need.equals("HEAL") || need.equals("AVOID"))) {
                n[0]++;
                if (u.memory.id() != target.getId() || !u.memory.known()) n[1]++;
                else {
                    var b = u.memory.belief(ctx.getLevel().getServer().getTickCount());
                    var g = new net.minecraft.world.phys.Vec3(b.x(), b.y(), b.z());
                    worst[0] = Math.max(worst[0], past.stream().mapToDouble(v -> v.distanceTo(g)).min().orElse(0));
                }
                if ("ORIENT".equals(BotInput.of(p).lookBy)) n[2]++;
            }
            past.addLast(target.position());
            if (past.size() > 6) past.removeFirst();
            double away = hurt ? 4 : 2;
            var to = p.position().subtract(f.scale(away)).subtract(target.position()).multiply(1, 0, 1);
            var step = to.length() > 0.28 ? to.normalize().scale(0.28) : to;
            target.snapTo(target.getX() + step.x, target.getY(), target.getZ() + step.z, 0, 0);
            if (n[3] < 500) return;
            SoldierGameTests.log("F5-1218 %s: needs %s, longest unseen %d, running with it behind %d, unknown %d, looked back %d, worst error %.2f",
                    hurt ? "kept behind, hurt" : "kept behind", census, n[5], n[0], n[1], n[2], worst[0]);
            ctx.assertTrue(n[5] <= 40, "could not turn to an opponent behind for " + n[5] + " ticks");
            ctx.assertTrue(n[1] == 0 && n[2] == 0 && worst[0] < 1, "running with it behind: unknown " + n[1] + ", looked back " + n[2] + ", worst error " + worst[0]);
            ctx.succeed();
        });
    }

    /** F5-1218：先打 A，被 B 打而换成 B，A 绕到背后 5 格；B 没了以后多久接回 A */
    @GameTest(environment="fakesoldiers-gametest:ac_overhead_behind",structure="fakesoldiers-gametest:arena_open",maxTicks=900)
    public void returnsToTheLastOpponentBehind(GameTestHelper ctx) {
        SoldierGameTests.reset(ctx, 1221);
        SoldierGameTests.arena(ctx, 6);
        var at = new net.minecraft.world.phys.Vec3(40.5, 1, 40.5);
        var a = SoldierGameTests.dummy(ctx, at.add(0, 0, 3));
        a.setSilent(true);
        SoldierGameTests.spawn(ctx, at, 0f, TroopFixture.SOLDIER, null);
        net.minecraft.world.entity.monster.zombie.Husk[] b = {null};
        long[] gone = {-1};
        int[] on = {0};
        ctx.onEachTick(() -> {
            var p = SoldierGameTests.unit(ctx);
            if (p == null) return;
            var u = NullArmy.unitOf(p);
            p.setHealth(p.getMaxHealth());
            a.setHealth(a.getMaxHealth());
            var f = p.getForward().multiply(1, 0, 1).normalize();
            if (b[0] == null) {
                if (u.memory.id() != a.getId() || !u.targetSeen()) return;
                a.snapTo(p.getX(), p.getY(), p.getZ() + 20, 0, 0);
                b[0] = SoldierGameTests.dummy(ctx, ctx.relativeVec(p.position().add(f.scale(2.5))));
                b[0].setSilent(true);
                return;
            }
            if (gone[0] < 0) {
                b[0].setHealth(b[0].getMaxHealth());
                if (ctx.getTick() % 12 == 0) p.hurtServer(ctx.getLevel(), p.damageSources().mobAttack(b[0]), 1f);
                on[0] = u.target == b[0] && u.targetSeen() ? on[0] + 1 : 0;
                if (on[0] < 20) return;
                a.snapTo(p.getX() - f.x * 5, p.getY(), p.getZ() - f.z * 5, 0, 0);
                b[0].discard();
                gone[0] = ctx.getTick();
                return;
            }
            long dt = ctx.getTick() - gone[0];
            if (u.target != a && dt < 200) return;
            SoldierGameTests.log("F5-1218 back to the last opponent after %d ticks", dt);
            ctx.assertTrue(dt <= 30, "took " + dt + " ticks to return to the last opponent behind");
            ctx.succeed();
        });
    }

    private static void hitsUnseenTarget(GameTestHelper ctx, int seed, net.minecraft.world.phys.Vec3 at, boolean hover, float pitch, int deadline) {
        SoldierGameTests.reset(ctx, seed);
        SoldierGameTests.arena(ctx, 34);
        var target = SoldierGameTests.dummy(ctx, at);
        target.setNoGravity(hover);
        SoldierGameTests.spawn(ctx, new net.minecraft.world.phys.Vec3(11.5, 1, 11.5), 0f, TroopFixture.SOLDIER, null);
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
