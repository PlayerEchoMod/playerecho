package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.move.SwimControl;
import io.github.noncontextual.playerecho.input.BotInput;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import java.util.Locale;
import java.util.UUID;

/**
 * 作者 11-19 跟随移动两条：①「跟随首领时发现水里一格深不要在方块边缘蹲下」；②「跟随首领时发现离得远的不走最近的跑跳而且还慢吞吞」。
 */
public class FollowMoveGameTests {

    /** 本场首领 m 的兵（同批并排跑的测试离得近，按场地框找会拿到隔壁的兵） */
    private static java.util.List<ServerPlayer> mine(GameTestHelper ctx, ServerPlayer m) {
        java.util.List<ServerPlayer> out = new java.util.ArrayList<>();
        for (ServerPlayer p : ctx.getLevel().players()) {
            var u = NullArmy.unitOf(p);
            if (u != null && m.getUUID().equals(u.owner)) out.add(p);
        }
        return out;
    }

    private static void kill(GameTestHelper ctx, String name) {
        MinecraftServer server = ctx.getLevel().getServer();
        if (server.getPlayerList().getPlayerByName(name) != null) GtBots.kill(server, name);
    }

    /**
     * ①：地面一层石头（脚 y = 2），中间挖一条一格深的水池（y = 1 是水，z 24–56），三名兵从池南岸跟着站在北岸的首领穿过水池。
     * 判据：兵碰着水、着地的 tick 里一次也不潜行（原版潜行在浅水里只是蹲着走、减速到 0.3，还卡在坑沿上；水里没有会摔的边）
     */
    @GameTest(environment = "fakesoldiers-gametest:follow_shallow_water", structure = "fakesoldiers-gametest:arena_open", maxTicks = 900)
    public void follow_shallow_water_no_edge_sneak(GameTestHelper ctx) {
        shallowWater(ctx, "gt_m_fmw", false);
    }

    /** ① 的池底有坑：一格深的池底每隔 3 格一个单格的两格深坑（池底的"方块边缘"） */
    @GameTest(environment = "fakesoldiers-gametest:follow_shallow_water", structure = "fakesoldiers-gametest:arena_open", maxTicks = 900)
    public void follow_shallow_water_holes_no_edge_sneak(GameTestHelper ctx) {
        shallowWater(ctx, "gt_m_fmh", true);
    }

    private static void shallowWater(GameTestHelper ctx, String name, boolean holes) {
        SoldierGameTests.reset(ctx, holes ? 11904 : 11901);
        SoldierGameTests.arena(ctx, 12);
        // 地面：y 1–2 石头，脚 y = 3；水池 y = 2 是水（一格深，池底 y = 1）；坑 = 池底那格也是水（两格深）
        for (int x = 0; x < 80; x++) for (int z = 0; z < 80; z++) {
            boolean pool = x >= 4 && x <= 75 && z >= 24 && z <= 56;
            boolean hole = holes && pool && x % 3 == 0 && z % 3 == 0;
            ctx.setBlock(new BlockPos(x, 1, z), hole ? Blocks.WATER : Blocks.STONE);
            ctx.setBlock(new BlockPos(x, 2, z), pool ? Blocks.WATER : Blocks.STONE);
        }
        GtFixtures.master(ctx, name, new Vec3(40.5, 3, 70.5));
        MinecraftServer server = ctx.getLevel().getServer();
        boolean[] spawned = {false};
        int[] wetTicks = {0}, wetSneak = {0}, groundSneak = {0}, logged = {0};
        long[] start = {-1};
        ctx.failIfEver(() -> {
            ServerPlayer m = server.getPlayerList().getPlayerByName(name);
            if (!spawned[0]) {
                if (m == null) return;
                SoldierGameTests.spawn(ctx, new Vec3(30.5, 3, 10.5), 0f, TroopFixture.SOLDIER, m.getUUID());
                SoldierGameTests.spawn(ctx, new Vec3(40.5, 3, 12.5), 0f, TroopFixture.SOLDIER, m.getUUID());
                SoldierGameTests.spawn(ctx, new Vec3(50.5, 3, 10.5), 0f, TroopFixture.SOLDIER, m.getUUID());
                spawned[0] = true;
                return;
            }
            var us = mine(ctx, m);
            if (us.size() < 3) return;
            if (start[0] < 0) start[0] = ctx.getTick();
            long t = ctx.getTick() - start[0];
            int across = 0;
            for (ServerPlayer p : us) {
                Vec3 r = ctx.relativeVec(p.position());
                if (t % 50 == 0) {
                    BotInput in = BotInput.of(p);
                    SoldierGameTests.log("FOLLOW-WATER-POS %s t=%d %s rel=(%.2f,%.2f,%.2f) support=%s ground=%s v=(%.2f,%.2f,%.2f) moveBy=%s swimDriven=%s fwd=%d jump=%s sprint=%s swimming=%s air=%d",
                            holes ? "holes" : "flat", t, p.getName().getString(), r.x, r.y, r.z,
                            SwimControl.support(new io.github.noncontextual.playerecho.brain.mech.McBlockGrid(p, pos -> false, false), p), p.onGround(),
                            p.getDeltaMovement().x, p.getDeltaMovement().y, p.getDeltaMovement().z, in.moveBy, in.swimDriven, in.forward, in.jump, in.sprint, p.isSwimming(), p.getAirSupply());
                }
                if (r.z > 60) across++;
                if (!p.isInWater()) continue;
                wetTicks[0]++;
                if (p.isShiftKeyDown() || p.isCrouching()) {
                    wetSneak[0]++;
                    if (p.onGround()) groundSneak[0]++;
                    BotInput in = BotInput.of(p);
                    if (logged[0]++ < 40) SoldierGameTests.log("FOLLOW-WATER %s sneak t=%d %s rel=(%.2f,%.2f,%.2f) ground=%s submerged=%s moveBy=%s edgeBy=%d edgeDiag=%d buildWhy=%d leg=%s bridgeEdge=%s swimDriven=%s",
                            holes ? "holes" : "flat", t, p.getName().getString(), r.x, r.y, r.z, p.onGround(), p.isUnderWater(), in.moveBy, in.edgeSneakBy, in.edgeDiag, in.buildWhy, in.leg, in.bridgeEdge, in.swimDriven);
                }
            }
            if (across == 3 || t > 800) {
                SoldierGameTests.log("FOLLOW-WATER %s t=%d across=%d/3 wetTicks=%d wetSneakTicks=%d onGround=%d", holes ? "holes" : "flat", t, across, wetTicks[0], wetSneak[0], groundSneak[0]);
                ctx.assertTrue(across == 3, "only " + across + "/3 crossed the shallow pool in 800 ticks");
                // 判据只看着地的潜行（蹲在池底 / 坑沿上）：悬在坑上方（两格深那一列）往下潜按的潜行是游泳驾驶的下潜，不是蹲
                ctx.assertTrue(groundSneak[0] == 0, "crouched on the bottom of shallow water for " + groundSneak[0] + " unit-ticks (of " + wetTicks[0] + " wet, "
                        + wetSneak[0] + " sneaking in all)");
                kill(ctx, name);
                SoldierGameTests.finish(ctx);
            }
        });
    }

    /** 一名兵从 start 去首领身边的移动量度 */
    private static final class Trip {
        UUID id;
        Vec3 from, last;
        long t0 = -1, arrive = -1;
        double walked, maxOff;
        int ground, sprintGround, air, jumps, trail, ticks;
        boolean wasGround = true;
        double lastY;

        void tick(ServerPlayer p, Vec3 goal, long now) {
            Vec3 at = p.position();
            if (t0 < 0) {
                t0 = now;
                from = last = at;
                lastY = at.y;
            }
            ticks++;
            walked += Math.hypot(at.x - last.x, at.z - last.z);
            last = at;
            double lx = goal.x - from.x, lz = goal.z - from.z, len = Math.hypot(lx, lz);
            if (len > 1e-6) maxOff = Math.max(maxOff, Math.abs((at.x - from.x) * lz - (at.z - from.z) * lx) / len);
            if (p.onGround()) {
                ground++;
                if (p.isSprinting()) sprintGround++;
            } else air++;
            if (wasGround && !p.onGround() && at.y > lastY + 0.1) jumps++;
            wasGround = p.onGround();
            lastY = at.y;
            var u = NullArmy.unitOf(p);
            if (u != null && u.nav().onTrail()) trail++;
        }

        String report(String tag) {
            return String.format(Locale.ROOT, "%s arrive=%d ticks walked=%.1f maxOff=%.1f groundTicks=%d sprintGround=%.2f airShare=%.2f jumps=%d trailTicks=%d",
                    tag, arrive, walked, maxOff, ground, ground == 0 ? 0 : (double) sprintGround / ground, ticks == 0 ? 0 : (double) air / ticks, jumps, trail);
        }
    }

    /**
     * ②：空旷平地（arena_open 80 × 80）。首领先沿 L 形走（x 8 → 72，再 z 8 → 72，每 tick 0.4 格），一名近处的兵一路跟着（让首领足迹有人要、照常记）；
     * 首领到 L 的终点站住后，在 L 的起点再出一名兵（gait.style 钉 sprintJump）。最近的路是对角直线（约 90 格），首领的足迹是 L（128 格）。
     * 量这名兵：走过的水平路程、离起点 → 首领直线的最大偏离、着地时疾跑的份额、起跳次数、到首领 12 格内的 tick
     */
    @GameTest(environment = "fakesoldiers-gametest:follow_far_route", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1400)
    public void follow_far_takes_short_route_and_sprint_jumps(GameTestHelper ctx) {
        farTrip(ctx, "gt_m_ffr", true, new Vec3(72.5, 1, 72.5));
    }

    /** ② 的对照：首领一次传送到终点（没有 L 形足迹），只看远处跟随走 A* 路时的步态 */
    @GameTest(environment = "fakesoldiers-gametest:follow_far_route", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1000)
    public void follow_far_open_ground_sprint_jumps(GameTestHelper ctx) {
        farTrip(ctx, "gt_m_ffo", false, new Vec3(72.5, 1, 72.5));
    }

    /** ② 的对照：首领传送到偏 27° 的方向（不在 0 / 45 / 90° 上，A* 的路是直走与斜走交替的折线） */
    @GameTest(environment = "fakesoldiers-gametest:follow_far_route", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1000)
    public void follow_far_angled_open_ground_sprint_jumps(GameTestHelper ctx) {
        farTrip(ctx, "gt_m_ffa", false, new Vec3(74.5, 1, 40.5));
    }

    private static void farTrip(GameTestHelper ctx, String name, boolean walkL, Vec3 end) {
        SoldierGameTests.reset(ctx, walkL ? 11902 : end.z < 60 ? 11905 : 11903);
        SoldierGameTests.arena(ctx, 10);
        GtFixtures.master(ctx, name, new Vec3(8.5, 1, 8.5));
        MinecraftServer server = ctx.getLevel().getServer();
        int[] phase = {0};
        long[] t0 = {-1}, released = {-1};
        UUID[] recorder = {null};
        int[] stall = {0};
        Trip trip = new Trip();
        ctx.failIfEver(() -> {
            ServerPlayer m = server.getPlayerList().getPlayerByName(name);
            if (m == null) return;
            long now = ctx.getTick();
            if (phase[0] == 0) {
                if (walkL) SoldierGameTests.spawn(ctx, new Vec3(6.5, 1, 6.5), 0f, TroopFixture.SOLDIER, m.getUUID());
                phase[0] = walkL ? 1 : 2;
                t0[0] = now;
                return;
            }
            if (phase[0] == 1) {
                var us = mine(ctx, m);
                if (us.isEmpty()) return;
                if (recorder[0] == null) {
                    recorder[0] = us.get(0).getUUID();
                    t0[0] = now;
                }
                double s = (now - t0[0]) * 0.4;
                Vec3 at = s <= 64 ? new Vec3(8.5 + s, 1, 8.5) : new Vec3(72.5, 1, 8.5 + Math.min(64, s - 64));
                Vec3 abs = ctx.absoluteVec(at);
                m.snapTo(abs);
                m.setYRot(s <= 64 ? -90 : 0);
                if (s >= 128) phase[0] = 2;
                return;
            }
            if (phase[0] == 2) {
                if (!walkL) m.snapTo(ctx.absoluteVec(end));
                SoldierGameTests.spawn(ctx, new Vec3(6.5, 1, 6.5), 45f, TroopFixture.SOLDIER, m.getUUID());
                phase[0] = 3;
                return;
            }
            ServerPlayer p = null;
            for (ServerPlayer q : mine(ctx, m)) if (!q.getUUID().equals(recorder[0])) p = q;
            if (p == null) return;
            if (trip.id == null) {
                trip.id = p.getUUID();
                SoldierGameTests.habits(p).override("gait.style", "sprintJump");
                SoldierGameTests.habits(p).override("gait.dwellScale", 1.0);
                released[0] = now;
            }
            Vec3 goal = m.position();
            trip.tick(p, goal, now);
            double d = Math.hypot(goal.x - p.getX(), goal.z - p.getZ());
            if ((now - released[0]) % 40 == 0) {
                var u = NullArmy.unitOf(p);
                SoldierGameTests.log("FOLLOW-FAR %s t=%d rel=%s d=%.1f sprinting=%s ground=%s trail=%s branch=%s moveBy=%s", walkL ? "L" : end.z < 60 ? "angled" : "tp", now - released[0],
                        ctx.relativeVec(p.position()), d, p.isSprinting(), p.onGround(), u != null && u.nav().onTrail(), u == null ? "-" : u.followBranch, BotInput.of(p).moveBy);
            }
            Vec3 v = p.getDeltaMovement();
            if (d > 12 && Math.hypot(v.x, v.z) < 0.1) {
                var u = NullArmy.unitOf(p);
                var nav = u == null ? null : u.nav();
                var pl = nav == null ? null : nav.plan;
                if (stall[0]++ < 60) SoldierGameTests.log("FOLLOW-FAR %s stall t=%d rel=%s hv=%.3f ground=%s moveBy=%s branch=%s direct=%s path=%s search=%s giveUp=%d trail=%s fwd=%d look=%s",
                        walkL ? "L" : end.z < 60 ? "angled" : "tp", now - released[0], ctx.relativeVec(p.position()), Math.hypot(v.x, v.z), p.onGround(), BotInput.of(p).moveBy,
                        u == null ? "-" : u.followBranch, pl != null && pl.direct, pl == null || pl.follow.path() == null ? "-" : pl.follow.index() + "/" + pl.follow.path().size(),
                        pl != null && pl.search != null, pl == null ? 0 : pl.giveUpUntil - server.getTickCount(), nav != null && nav.onTrail(), BotInput.of(p).forward, BotInput.of(p).look);
            }
            if (d <= 12 && trip.arrive < 0) trip.arrive = now - released[0];
            if (trip.arrive >= 0 || now - released[0] > 800) {
                SoldierGameTests.log("FOLLOW-FAR %s stallTicks=%d", trip.report(walkL ? "L-trail" : end.z < 60 ? "angled" : "teleport"), stall[0]);
                kill(ctx, name);
                SoldierGameTests.finish(ctx);
            }
        });
    }
}
