package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.unit.LeaderDraws;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.brain.core.OrderView;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.zombie.Husk;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import java.util.Set;

/**
 * M2 目标层与情境表（brain_v3_target v3.1 §6 场景 (c)(f)，AC-M2-5 / AC-M2-6）。全军、选目标、大脑、原生输入整条路径；只有靶子（无 AI 的尸壳）由测试摆位
 */
public class TargetLayerGameTests {
    /** 靶子：无 AI、1024 血、不吃击退、无敌（兵打它不会死，位置只由测试摆） */
    private static Husk post(GameTestHelper ctx, Vec3 abs) {
        Husk h = SoldierGameTests.dummy(ctx, ctx.relativeVec(abs));
        h.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
        h.setInvulnerable(true);
        h.setSilent(true);
        return h;
    }

    private static void place(Husk h, Vec3 abs) {
        h.snapTo(abs.x, abs.y, abs.z, h.getYRot(), h.getXRot());
        h.setDeltaMovement(Vec3.ZERO);
    }

    private static ServerPlayer soldier(MinecraftServer server) {
        var l = LeaderOrderGameTests.units(server);
        return l.isEmpty() ? null : l.get(0);
    }

    /**
     * AC-M2-5，场景 (c)：驻扎到位后，靶子在进线内 2 格 → 获取；在进线与外线之间每 4 tick 换位 80 tick → 一直是它；挪到外线外 1 格 → 放弃；
     * 之后在外线外 1 格与外线内 0.7 格之间每 4 tick 换位 → 不再获取，兵回到驻扎点 3 格内（至少换位 120 tick）。v3_contracts §7 牵引区起放掉后按出界
     * 只自卫回驻扎点：贴身时还手（只自卫放行的目标）不算重新获取，承诺期间需要不为打
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_m2_hold_zone", structure = "fakesoldiers-gametest:arena_open", maxTicks = 2400)
    public void holdZoneEnterLeaveAndBoundaryJitter(GameTestHelper ctx) {
        MinecraftServer server = ctx.getLevel().getServer();
        int[] stage = {0}, drops = {0}, reacquired = {0};
        long[] mark = {0};
        Vec3[] anchor = {null};
        double[] outer = {0}, inner = {0};
        Husk[] husk = {null};
        LeaderOrderGameTests.army(ctx, 31205, "gt_m2_hold_lead", 1, (lead, t) -> {
            ServerPlayer q = soldier(server);
            BotUnit u = q == null ? null : NullArmy.unitOf(q);
            if (u == null) return false;
            ctx.assertTrue(t < 2300, "AC-M2-5 timeout stage " + stage[0]);
            Vec3 a = anchor[0];
            switch (stage[0]) {
                case 0 -> {
                    LeaderOrderGameTests.say(lead, "playerecho army order area ~ ~ ~");
                    mark[0] = t;
                    stage[0] = 1;
                }
                case 1 -> {
                    if (t - mark[0] < LeaderDraws.HEAR_MAX + 5 || u.view.leashAt() == null || !u.targets.leash.active()) return false;
                    var c = u.view.leashAt();
                    anchor[0] = new Vec3(c.x(), c.y(), c.z());
                    outer[0] = u.targets.leash.radius();
                    inner[0] = u.targets.leash.enter();
                    ctx.assertTrue(Math.abs(outer[0] - u.holdLeash) < 1e-9, "outer line = hold leash: " + outer[0] + " vs " + u.holdLeash);
                    husk[0] = post(ctx, anchor[0].add(0, 0, inner[0] - 2));
                    SoldierGameTests.log("AC-M2-5 zone at %s outer %.2f inner %.2f", ctx.relativeVec(anchor[0]), outer[0], inner[0]);
                    mark[0] = t;
                    stage[0] = 2;
                }
                case 2 -> {
                    place(husk[0], a.add(0, 0, inner[0] - 2));
                    if (u.target == husk[0]) {
                        SoldierGameTests.log("AC-M2-5 acquired inside the inner line after %d ticks, facts %s", t - mark[0], u.targets.facts());
                        mark[0] = t;
                        stage[0] = 3;
                        return false;
                    }
                    ctx.assertTrue(t - mark[0] <= 60, "AC-M2-5: target inside the inner line not acquired within 60 ticks; target=" + u.target);
                }
                case 3 -> {
                    long k = t - mark[0];
                    place(husk[0], a.add(0, 0, (k / 4) % 2 == 0 ? inner[0] + 0.5 : outer[0] - 0.7));
                    if (u.target != husk[0]) drops[0]++;
                    if (k >= 80) {
                        ctx.assertTrue(drops[0] == 0, "AC-M2-5: target dropped " + drops[0] + " ticks while jittering inside the band");
                        mark[0] = t;
                        stage[0] = 4;
                    }
                }
                case 4 -> {
                    place(husk[0], a.add(0, 0, outer[0] + 1));
                    if (u.target == null) {
                        SoldierGameTests.log("AC-M2-5 dropped %d ticks after it left the outer line", t - mark[0]);
                        mark[0] = t;
                        stage[0] = 5;
                        return false;
                    }
                    ctx.assertTrue(t - mark[0] <= 40, "AC-M2-5: target beyond the outer line still kept after 40 ticks");
                }
                case 5 -> {
                    long k = t - mark[0];
                    place(husk[0], a.add(0, 0, (k / 4) % 2 == 0 ? outer[0] + 1 : outer[0] - 0.7));
                    // v3_contracts §7 牵引区：出外线放掉后按出界开归队、只自卫；贴身时还手的那一下不是重新获取（不算 hasTarget，需要不转打）
                    if (u.target == husk[0] && !u.combatScope.combatDefendOnly()) reacquired[0]++;
                    if (u.returns.defending())
                        ctx.assertTrue(BrainProbe.of(u).need() != io.github.noncontextual.playerecho.brain.core.Need.FIGHT, "AC-M2-5: need became FIGHT during the defend-only return");
                    ctx.assertTrue(reacquired[0] == 0, "AC-M2-5: re-acquired in the band after leaving (boundary flicker)");
                    double home = Math.hypot(q.getX() - a.x, q.getZ() - a.z);
                    if (k >= 120 && home <= 3) {
                        SoldierGameTests.log("AC-M2-5 pass: band kept, outer dropped, no re-acquire in %d jitter ticks, back home %.2f", k, home);
                        husk[0].discard();
                        return true;
                    }
                    ctx.assertTrue(k <= 500, "AC-M2-5: soldier did not return to the hold point (dist " + home + ")");
                }
                default -> {
                }
            }
            return false;
        });
    }

    /**
     * AC-M2-6 / leaderless_roam_1210：跟随中首领跨维度且没有可跟随的门，Bot 在本维度漫步。
     * 首领回来后恢复跟随，面前仍有敌人时能继续交战。
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_m2_leader_left", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1600)
    public void leaderLeavesTheDimensionWhileTheSoldierFights(GameTestHelper ctx) {
        MinecraftServer server = ctx.getLevel().getServer();
        int[] stage = {0};
        long[] mark = {0};
        Vec3[] home = {null};
        Husk[] husk = {null};
        LeaderOrderGameTests.army(ctx, 31206, "gt_m2_left_lead", 1, (lead, t) -> {
            ServerPlayer q = soldier(server);
            BotUnit u = q == null ? null : NullArmy.unitOf(q);
            if (u == null) return false;
            ctx.assertTrue(t < 1500, "AC-M2-6 timeout stage " + stage[0] + " need " + N3NeedGameTests.need(q));
            if (husk[0] != null && q.level() == ctx.getLevel()) {
                // 靶子贴在兵面前 2 格（够得着、看得见），兵往哪挪都跟上
                Vec3 f = q.getLookAngle().multiply(1, 0, 1);
                f = f.lengthSqr() < 1e-6 ? new Vec3(1, 0, 0) : f.normalize();
                place(husk[0], q.position().add(f.scale(2)));
            }
            switch (stage[0]) {
                case 0 -> {
                    LeaderOrderGameTests.say(lead, "playerecho army order follow @all");
                    lead.setInvulnerable(true);
                    mark[0] = t;
                    stage[0] = 1;
                }
                case 1 -> {
                    if (t - mark[0] < LeaderDraws.HEAR_MAX + 5) return false;
                    husk[0] = post(ctx, q.position().add(2, 0, 0));
                    mark[0] = t;
                    stage[0] = 2;
                }
                case 2 -> {
                    if (u.view.anchor() == OrderView.Anchor.LEADER && u.target == husk[0] && N3NeedGameTests.need(q).startsWith("FIGHT")) {
                        home[0] = lead.position();
                        var nether = server.getLevel(Level.NETHER);
                        ctx.assertTrue(nether != null, "a real second dimension is required");
                        // 下界顶层基岩上（y 128），不会掉也不会被岩浆烧
                        lead.teleportTo(nether, 0.5, 128, 0.5, Set.of(), 0, 0, false);
                        SoldierGameTests.log("AC-M2-6 fighting after %d ticks; leader sent to the nether", t - mark[0]);
                        mark[0] = t;
                        stage[0] = 3;
                        return false;
                    }
                    ctx.assertTrue(t - mark[0] <= 200, "AC-M2-6: soldier did not start fighting the adjacent post; target=" + u.target + " need " + N3NeedGameTests.need(q));
                }
                case 3 -> {
                    ctx.assertTrue(q.getHealth() >= 19, "AC-M2-6 fixture: the fight must stay non-lethal");
                    if (u.view.anchor() == OrderView.Anchor.SELF && u.view.station() == OrderView.Station.WANDER
                            && u.view.fixed() != null && t - mark[0] >= 20) {
                        ctx.assertTrue(q.level() == ctx.getLevel() && lead.level() != q.level(), "no gate to the leader");
                        lead.teleportTo(ctx.getLevel(), home[0].x, home[0].y, home[0].z, Set.of(), 0, 0, false);
                        mark[0] = t;
                        stage[0] = 4;
                        return false;
                    }
                    ctx.assertTrue(t - mark[0] <= 120, "AC-M2-6: no local roam after dimension change: " + u.view);
                }
                case 4 -> {
                    if (u.view.anchor() == OrderView.Anchor.LEADER && u.target == husk[0] && N3NeedGameTests.need(q).startsWith("FIGHT")) {
                        SoldierGameTests.log("AC-M2-6 pass: follow and combat resumed after %d ticks", t - mark[0]);
                        husk[0].discard();
                        return true;
                    }
                    ctx.assertTrue(t - mark[0] <= 200, "AC-M2-6: the fight did not resume within 200 ticks of the leader returning; need " + N3NeedGameTests.need(q));
                }
                default -> {
                }
            }
            return false;
        });
    }
}
