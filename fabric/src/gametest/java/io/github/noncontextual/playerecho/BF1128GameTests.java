package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.unit.LeaderDraws;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.brain.core.GlobalRng;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.skill.escape.PearlPlan;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.monster.zombie.Husk;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.NetherPortalBlock;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.Set;

import static io.github.noncontextual.playerecho.SoldierGameTests.*;

/** BF1128 五 Boss 混战异常修复（docs/waves/BF1128.md）：每条一个定向场景 */
public class BF1128GameTests {

    private static void kill(GameTestHelper ctx, String name) {
        MinecraftServer server = ctx.getLevel().getServer();
        if (server.getPlayerList().getPlayerByName(name) != null) GtBots.kill(server, name);
    }

    private static io.github.noncontextual.playerecho.brain.core.Vec3 v(Vec3 p) {
        return new io.github.noncontextual.playerecho.brain.core.Vec3(p.x, p.y, p.z);
    }

    /**
     * #1：x = 34 处一面下界门（不触发邻格更新，没有框也立得住）。站在 x = 30.5 朝 +x 低扔：PearlTerrain 的射线碰到门标 portal，弹道没有落点；
     * 把门拆掉，同一扔落在门后
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_bf1128_pearl_portal", structure = "fakesoldiers-gametest:arena_open", maxTicks = 200)
    public void pearlArcsThroughAPortalHaveNoLanding(GameTestHelper ctx) {
        reset(ctx, 112801);
        arena(ctx, 12);
        GtFixtures.master(ctx, "gt_bf_portal", new Vec3(30.5, 1, 40.5), -90f);
        MinecraftServer server = ctx.getLevel().getServer();
        int[] stage = {0};
        ctx.failIfEver(() -> {
            ServerPlayer m = server.getPlayerList().getPlayerByName("gt_bf_portal");
            if (m == null || m.tickCount < 5) return;
            if (stage[0] == 0) {
                var portal = Blocks.NETHER_PORTAL.defaultBlockState().setValue(NetherPortalBlock.AXIS, net.minecraft.core.Direction.Axis.Z);
                for (int y = 1; y <= 8; y++) for (int z = 30; z <= 50; z++) ctx.getLevel().setBlock(ctx.absolutePos(new BlockPos(34, y, z)), portal, 2 | 16);
                stage[0] = 1;
                return;
            }
            var terrain = new io.github.noncontextual.playerecho.brain.mech.PearlTerrain(() -> m);
            var eye = v(m.getEyePosition());
            if (stage[0] == 1) {
                PearlPlan.Hit hit = terrain.raycast(eye, eye.add(new io.github.noncontextual.playerecho.brain.core.Vec3(8, 0, 0)));
                ctx.assertTrue(hit != null && hit.portal(), "the ray must stop at the portal and say so: " + hit);
                io.github.noncontextual.playerecho.brain.core.Vec3 l = PearlPlan.landing(eye, io.github.noncontextual.playerecho.brain.core.Vec3.ZERO, true, -90, -10, 0, List.of(), terrain);
                ctx.assertTrue(l == null, "an arc through the portal has no landing in this world: " + l);
                for (int y = 1; y <= 8; y++) for (int z = 30; z <= 50; z++) ctx.getLevel().setBlock(ctx.absolutePos(new BlockPos(34, y, z)), Blocks.AIR.defaultBlockState(), 2 | 16);
                stage[0] = 2;
                return;
            }
            io.github.noncontextual.playerecho.brain.core.Vec3 l = PearlPlan.landing(eye, io.github.noncontextual.playerecho.brain.core.Vec3.ZERO, true, -90, -10, 0, List.of(), terrain);
            ctx.assertTrue(l != null && ctx.relativeVec(new Vec3(l.x(), l.y(), l.z())).x > 34, "without the portal the same throw lands beyond it: " + l);
            log("BF1128-1 pass: portal arc rejected, open arc lands at %.1f", ctx.relativeVec(new Vec3(l.x(), l.y(), l.z())).x);
            kill(ctx, "gt_bf_portal");
            finish(ctx);
        });
    }

    /**
     * #2：41 × 41 的岩浆湖（深 1 格，岸与岩浆面齐平，湖心 (40, 50)），兵带抗火放到湖心，首领（有信物）下「驻守湖心」：最近的岸 20 格，超出原广搜的 16 格。
     * 600 tick 内必须出了岩浆、之后 100 tick 不再回岩浆
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_bf1128_lava_lake_hold", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1400)
    public void holdInsideAWideLavaLakeStillSwimsOut(GameTestHelper ctx) {
        final int cx = 40, cz = 50, r = 20;
        int[] stage = {0};
        long[] t0 = {-1}, out = {-1};
        LeaderOrderGameTests.army(ctx, 112802, "gt_bf_lava", 1, (lead, tick) -> {
            var l = LeaderOrderGameTests.units(ctx.getLevel().getServer());
            if (l.isEmpty()) return false;
            ServerPlayer q = l.get(0);
            if (stage[0] == 0) {
                for (int x = cx - 26; x <= cx + 26; x++) for (int z = cz - 26; z <= cz + 26; z++)
                    ctx.setBlock(new BlockPos(x, 1, z), Math.max(Math.abs(x - cx), Math.abs(z - cz)) <= r ? Blocks.LAVA : Blocks.STONE);
                q.addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.FIRE_RESISTANCE, 20000, 0));
                Vec3 c = ctx.absoluteVec(new Vec3(cx + 0.5, 1, cz + 0.5));
                q.teleportTo(ctx.getLevel(), c.x, c.y, c.z, Set.of(), 0, 0, false);
                var said = LeaderOrderGameTests.say(lead, String.format(Locale.ROOT, "playerecho army order area %.1f %.1f %.1f @all", c.x, c.y, c.z));
                log("BF1128-2 hold order: %s", said);
                ctx.assertTrue(said.result() > 0, "BF1128-2 fixture: hold order refused " + said);
                t0[0] = tick;
                stage[0] = 1;
                return false;
            }
            long t = tick - t0[0];
            Vec3 rel = ctx.relativeVec(q.position());
            if (t % 40 == 0) log("BF1128-2 t=%d pos %.1f,%.1f,%.1f inLava=%s hp=%.0f need=%s", t, rel.x, rel.y, rel.z, q.isInLava(), q.getHealth(), N3NeedGameTests.need(q));
            if (out[0] < 0 && !q.isInLava() && Math.max(Math.abs(rel.x - cx - 0.5), Math.abs(rel.z - cz - 0.5)) > r + 0.5) {
                out[0] = t;
                log("BF1128-2 out of the lava at t=%d, %.1f blocks from the centre", t, Math.max(Math.abs(rel.x - cx - 0.5), Math.abs(rel.z - cz - 0.5)));
            }
            if (out[0] >= 0 && t > out[0] + 10 && q.isInLava()) throw error(ctx, "BF1128-2: back in the lava %d ticks after getting out", t - out[0]);
            if (out[0] < 0 && t >= 600) throw error(ctx, "BF1128-2: still in the lava lake after 600 ticks (pos %.1f,%.1f,%.1f)", rel.x, rel.y, rel.z);
            return out[0] >= 0 && t >= out[0] + 100;
        });
    }

    /**
     * #3（作者 11-28「超时后自由活动」）：同 AC-M2-6 夹具（跟随中贴身打靶子，首领去下界 → 执行命令压过打），兵的 follow.absentFree 钉 200：
     * 首领不在满 200 tick 后兵又打靶子（首领仍在下界）；首领回来后不再是自由活动（released 解除）
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_bf1128_leader_absent_free", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1600)
    public void soldiersGoFreeAfterTheLeaderStaysAway(GameTestHelper ctx) {
        MinecraftServer server = ctx.getLevel().getServer();
        int[] stage = {0};
        long[] mark = {0}, left = {0};
        Vec3[] home = {null};
        Husk[] husk = {null};
        LeaderOrderGameTests.army(ctx, 112803, "gt_bf_absent", 1, (lead, t) -> {
            var l = LeaderOrderGameTests.units(server);
            ServerPlayer q = l.isEmpty() ? null : l.get(0);
            BotUnit u = q == null ? null : NullArmy.unitOf(q);
            if (u == null) return false;
            ctx.assertTrue(t < 1500, "BF1128-3 timeout stage " + stage[0] + " need " + N3NeedGameTests.need(q));
            if (husk[0] != null && q.level() == ctx.getLevel()) {
                Vec3 f = q.getLookAngle().multiply(1, 0, 1);
                f = f.lengthSqr() < 1e-6 ? new Vec3(1, 0, 0) : f.normalize();
                Vec3 at = q.position().add(f.scale(2));
                husk[0].snapTo(at.x, at.y, at.z, husk[0].getYRot(), husk[0].getXRot());
                husk[0].setDeltaMovement(Vec3.ZERO);
            }
            switch (stage[0]) {
                case 0 -> {
                    u.habits.profile().override("follow.absentFree", 200);
                    LeaderOrderGameTests.say(lead, "playerecho army order follow @all");
                    lead.setInvulnerable(true);
                    mark[0] = t;
                    stage[0] = 1;
                }
                case 1 -> {
                    if (t - mark[0] < LeaderDraws.HEAR_MAX + 5) return false;
                    husk[0] = dummy(ctx, ctx.relativeVec(q.position().add(2, 0, 0)));
                    husk[0].setInvulnerable(true);
                    husk[0].setSilent(true);
                    mark[0] = t;
                    stage[0] = 2;
                }
                case 2 -> {
                    if (u.target == husk[0] && N3NeedGameTests.need(q).startsWith("FIGHT")) {
                        home[0] = lead.position();
                        lead.teleportTo(server.getLevel(Level.NETHER), 0.5, 128, 0.5, Set.of(), 0, 0, false);
                        left[0] = mark[0] = t;
                        stage[0] = 3;
                        return false;
                    }
                    ctx.assertTrue(t - mark[0] <= 200, "BF1128-3: soldier did not start fighting the post; need " + N3NeedGameTests.need(q));
                }
                case 3 -> {
                    if (N3NeedGameTests.need(q).startsWith("COMMAND")) {
                        ctx.assertTrue(!u.followCombat.released(), "BF1128-3: released before the timeout");
                        log("BF1128-3 COMMAND won %d ticks after the leader left", t - left[0]);
                        stage[0] = 4;
                        return false;
                    }
                    ctx.assertTrue(t - left[0] <= 150, "BF1128-3: COMMAND did not win after the leader left; need " + N3NeedGameTests.need(q));
                }
                case 4 -> {
                    if (N3NeedGameTests.need(q).startsWith("FIGHT") && u.target == husk[0]) {
                        ctx.assertTrue(t - left[0] >= 200, "BF1128-3: fought again before the drawn timeout (" + (t - left[0]) + " ticks)");
                        ctx.assertTrue(u.followCombat.released(), "BF1128-3: fighting while the leader is away must come from the release");
                        log("BF1128-3 free activity: fighting again %d ticks after the leader left", t - left[0]);
                        lead.teleportTo(ctx.getLevel(), home[0].x, home[0].y, home[0].z, Set.of(), 0, 0, false);
                        mark[0] = t;
                        stage[0] = 5;
                        return false;
                    }
                    ctx.assertTrue(t - left[0] <= 200 + 120, "BF1128-3: no fight within 120 ticks of the timeout; need " + N3NeedGameTests.need(q)
                            + " released " + u.followCombat.released());
                }
                case 5 -> {
                    if (!u.followCombat.released() && lead.level() == q.level()) {
                        log("BF1128-3 pass: leader back, follow scope restored after %d ticks", t - mark[0]);
                        husk[0].discard();
                        return true;
                    }
                    ctx.assertTrue(t - mark[0] <= 40, "BF1128-3: still released 40 ticks after the leader came back");
                }
                default -> {
                }
            }
            return false;
        });
    }

    /**
     * #4：3 × 3 的坑（x、z ∈ [39, 41]，深 3 格），首领在坑底东侧；兵先在地面看见坑西沿上的靶子（x = 38.4），开打后被放到坑底贴西壁（x = 39.3）：
     * 那里看不见靶子（坑壁挡着），靶子在上方 3 格、水平 0.9 格（同 s0 VilanVyzorgg）。150 tick 内必须打到它（改前原地站到记忆忘掉，约 270 tick）
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_bf1128_pit_reach", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1000)
    public void aTargetOnThePitRimIsNotReachedFromTheBottom(GameTestHelper ctx) {
        reset(ctx, 112804);
        arena(ctx, 10);
        MinecraftServer server = ctx.getLevel().getServer();
        final int cx = 40, cz = 40;
        for (int x = cx - 12; x <= cx + 12; x++) for (int z = cz - 12; z <= cz + 12; z++) for (int y = 1; y <= 3; y++)
            ctx.setBlock(new BlockPos(x, y, z), Math.abs(x - cx) <= 1 && Math.abs(z - cz) <= 1 ? Blocks.AIR : Blocks.STONE);
        GtFixtures.master(ctx, "gt_bf_pit", new Vec3(cx + 1.5, 1, cz + 0.5), 90f);
        boolean[] spawned = {false};
        long[] t0 = {-1}, dropped = {-1};
        Husk[] husk = {null};
        ctx.failIfEver(() -> {
            ServerPlayer m = server.getPlayerList().getPlayerByName("gt_bf_pit");
            if (m == null) return;
            if (!spawned[0]) {
                GlobalRng.set(Rng.of(new Random(salted("ac_bf1128_pit_reach".hashCode()))));
                spawn(ctx, new Vec3(cx + 4.5, 4, cz + 0.5), 90f, TroopFixture.SOLDIER, m.getUUID());
                husk[0] = dummy(ctx, new Vec3(cx - 1.6, 4, cz + 0.5));
                husk[0].setSilent(true);
                spawned[0] = true;
                return;
            }
            var us = units(ctx);
            if (us.isEmpty()) return;
            ServerPlayer q = us.getFirst();
            BotUnit u = NullArmy.unitOf(q);
            if (t0[0] < 0) t0[0] = ctx.getTick();
            long t = ctx.getTick() - t0[0];
            if (dropped[0] < 0) {
                if (u != null && u.target == husk[0]) {
                    Vec3 bottom = ctx.absoluteVec(new Vec3(cx - 0.7, 1, cz + 0.5));
                    q.teleportTo(ctx.getLevel(), bottom.x, bottom.y, bottom.z, Set.of(), 90f, 0, false);
                    husk[0].setHealth(1024f);
                    dropped[0] = t;
                    log("BF1128-4 target acquired at t=%d; soldier put on the pit floor", t);
                }
                if (t > 300) throw error(ctx, "BF1128-4 fixture: the soldier never targeted the husk on the rim");
                return;
            }
            long d = t - dropped[0];
            Vec3 rel = ctx.relativeVec(q.position());
            if (d % 40 == 0) log("BF1128-4 d=%d pos %.1f,%.1f,%.1f target=%s seen=%s husk hp=%.0f need=%s", d, rel.x, rel.y, rel.z,
                    u == null ? "-" : u.target == husk[0], u != null && u.targetSeen(), husk[0].getHealth(), N3NeedGameTests.need(q));
            if (husk[0].getHealth() < 1024f) {
                log("BF1128-4 pass: hit the rim target %d ticks after the drop", d);
                husk[0].discard();
                kill(ctx, "gt_bf_pit");
                finish(ctx);
                return;
            }
            if (d >= 150) throw error(ctx, "BF1128-4: no hit on the pit-rim target within 150 ticks (pos %.1f,%.1f,%.1f, need %s)", rel.x, rel.y, rel.z, N3NeedGameTests.need(q));
        });
    }
}
