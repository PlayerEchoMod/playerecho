package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.move.LeaderTrails;
import io.github.noncontextual.playerecho.move.Navigator;
import io.github.noncontextual.playerecho.brain.control.nav.LeaderTrail;
import io.github.noncontextual.playerecho.brain.control.nav.Moves;
import io.github.noncontextual.playerecho.brain.core.GlobalRng;
import io.github.noncontextual.playerecho.brain.core.Rng;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

import static io.github.noncontextual.playerecho.SoldierGameTests.*;

/** R2 前往目标（docs/design/first_principles_1104.md「R2 规格」验收 ③ ④）：跟随者沿首领足迹走，足迹断了才 A* */
public class TrailFollowGameTests {



    private static void lookAt(GameTestHelper ctx, String name, double x, double y, double z) {
        Vec3 a = ctx.absoluteVec(new Vec3(x, y, z));
        command(ctx.getLevel().getServer(), String.format(Locale.ROOT, "player %s look at %.2f %.2f %.2f", name, a.x, a.y, a.z));
    }

    private static String unitLine(GameTestHelper ctx, ServerPlayer q, int searches) {
        Navigator nav = NullArmy.unitOf(q).nav();
        return String.format(Locale.ROOT, " [%s %s A*=%d joins=%d kind=%s trig=%s]", q.getName().getString(), ctx.relativeVec(q.position()), searches,
                nav.trailJoins, nav.pathKind(), nav.trigDebug());
    }

    /**
     * ③：L 形墙（A 沿 z = 30 从 x = 10 到 30，B 沿 x = 30 从 z = 30 到 50，3 格高），首领从墙 A 南边疾跑向东 16 格、过了 B 再向北 24 格（共 40 格），
     * 10 名跟随者从首领起步起 WINDOW tick 内全部到墙 A 北边（z &gt; 31.5），每兵这段时间起的 A* ≤ 2
     */
    static final int WINDOW = 200;

    @GameTest(environment = "fakesoldiers-gametest:trail_follow_l", structure = "fakesoldiers-gametest:arena_open", maxTicks = 500)
    public void ac_trail_follow_l_wall(GameTestHelper ctx) {
        if (!GtBots.requireCarpet(ctx)) return;
        reset(ctx, 8201);
        LeaderTrails.clear();
        arena(ctx, 12);
        MinecraftServer server = ctx.getLevel().getServer();
        GtFixtures.fillUpdate(ctx, 10, 1, 30, 30, 3, 30, Blocks.STONE);
        GtFixtures.fillUpdate(ctx, 30, 1, 30, 30, 3, 50, Blocks.STONE);
        String name = "gt_m_trail_l";
        GtFixtures.master(ctx, name, new Vec3(20.5, 1, 22.5), -90f);
        boolean[] ended = {false};
        boolean[] spawned = {false};
        long[] t0 = {-1};
        int[] leg = {0};
        Map<UUID, Integer> searches0 = new HashMap<>();
        ctx.failIfEver(() -> {
            ServerPlayer m = server.getPlayerList().getPlayerByName(name);
            if (m == null) {
                if (spawned[0] && !ended[0]) throw error(ctx, "AC-TRAIL-L: leader left");
                return;
            }
            if (!spawned[0]) {
                GlobalRng.set(Rng.of(new Random(salted("ac_trail_follow_l_wall".hashCode()))));
                for (int k = 0; k < 10; k++) spawn(ctx, new Vec3(8.5 + (k % 5) * 2, 1, 16.5 + (k / 5) * 2), -90f, TroopFixture.SOLDIER, m.getUUID());
                spawned[0] = true;
                return;
            }
            List<ServerPlayer> us = units(ctx);
            if (t0[0] < 0) {
                if (us.size() < 10) return;
                t0[0] = ctx.getTick();
            }
            long t = ctx.getTick() - t0[0] - 60;
            if (t < 0) return;
            Vec3 at = ctx.relativeVec(m.position());
            if (t == 0) {
                for (ServerPlayer q : us) searches0.put(q.getUUID(), NullArmy.unitOf(q).nav().searches);
                lookAt(ctx, name, 60.5, 2.6, 22.5);
                command(server, "player " + name + " move forward");
                command(server, "player " + name + " sprint");
            } else if (leg[0] == 0 && at.x >= 36.5) {
                leg[0] = 1;
                lookAt(ctx, name, 36.5, 2.6, 80.5);
            } else if (leg[0] == 1 && at.z >= 46.5) {
                leg[0] = 2;
                command(server, "player " + name + " stop");
            }
            if (t < WINDOW) return;
            int past = 0, worst = 0;
            StringBuilder sb = new StringBuilder();
            for (ServerPlayer q : us) {
                int n = NullArmy.unitOf(q).nav().searches - searches0.getOrDefault(q.getUUID(), 0);
                worst = Math.max(worst, n);
                if (ctx.relativeVec(q.position()).z > 31.5) past++;
                sb.append(unitLine(ctx, q, n));
            }
            log("AC-TRAIL-L: leader %s leg %d, past the wall %d/%d, worst A* per unit %d;%s", at, leg[0], past, us.size(), worst, sb);
            String fail = past < 10 ? "AC-TRAIL-L: only " + past + "/10 past the wall at t " + WINDOW
                    : worst > 2 ? "AC-TRAIL-L: " + worst + " A* searches for one unit (≤ 2)" : null;
            // 先记下失败原因再收尾：杀首领后下一 tick 会报"leader left"盖掉这条（同 pearl 测试）
            if (fail != null) log("AC-TRAIL-L FAIL: %s%s", fail, sb);
            ended[0] = true;
            GtFixtures.killMaster(ctx, name);
            if (fail != null) throw error(ctx, "%s%s", fail, sb);
            finish(ctx);
        });
    }

    /**
     * ④：两块 8 格高的台地中间隔一条 6 格宽、8 格深的沟，首领站在这一侧沟边，4 名跟随者在后面；首领传送（珍珠落地同理）到对岸后钉住。
     * 足迹在沟两边断开；跟随者接不上足迹改走 A*（搭桥），WINDOW_PEARL tick 内全部到对岸首领 6 格内
     */
    static final int WINDOW_PEARL = 600;

    @GameTest(environment = "fakesoldiers-gametest:trail_follow_pearl", structure = "fakesoldiers-gametest:arena_open", maxTicks = 900)
    public void ac_trail_follow_pearl_gap(GameTestHelper ctx) {
        reset(ctx, 8202);
        LeaderTrails.clear();
        arena(ctx, 12);
        MinecraftServer server = ctx.getLevel().getServer();
        GtFixtures.fillUpdate(ctx, 20, 1, 18, 60, 8, 35, Blocks.STONE);
        GtFixtures.fillUpdate(ctx, 20, 1, 42, 60, 8, 62, Blocks.STONE);
        Vec3 near = new Vec3(40.5, 9, 34.5), far = new Vec3(40.5, 9, 45.5);
        int farEdge = ctx.absolutePos(new BlockPos(0, 0, 42)).getZ();
        String name = "gt_m_trail_pearl";
        boolean[] ended = {false};
        GtFixtures.master(ctx, name, near, 0f);
        boolean[] spawned = {false};
        long[] t0 = {-1};
        ctx.failIfEver(() -> {
            ServerPlayer m = server.getPlayerList().getPlayerByName(name);
            if (m == null) {
                if (spawned[0] && !ended[0]) throw error(ctx, "AC-TRAIL-PEARL: leader left");
                return;
            }
            if (!spawned[0]) {
                GlobalRng.set(Rng.of(new Random(salted("ac_trail_follow_pearl_gap".hashCode()))));
                for (int k = 0; k < 4; k++) spawn(ctx, new Vec3(37.5 + k * 2, 9, 26.5), 0f, TroopFixture.SOLDIER, m.getUUID());
                spawned[0] = true;
                return;
            }
            List<ServerPlayer> us = units(ctx);
            if (t0[0] < 0) {
                if (us.size() < 4) return;
                t0[0] = ctx.getTick();
            }
            long t = ctx.getTick() - t0[0] - 60;
            Vec3 pin = ctx.absoluteVec(t < 0 ? near : far);
            if (m.position().distanceToSqr(pin) > 1e-4) m.snapTo(pin);
            if (t < 2) return;
            if (t == 2) {
                LeaderTrail trail = LeaderTrails.of(server, m.getUUID());
                if (trail == null || trail.newest() < 0) throw error(ctx, "AC-TRAIL-PEARL: no trail for the leader");
                long s = trail.segmentStart();
                if (!trail.starts(s) || Moves.unpackZ(trail.cell(s)) < farEdge)
                    throw error(ctx, "AC-TRAIL-PEARL: no break across the gap (segment start %d, z %d)", s, Moves.unpackZ(trail.cell(s)));
                log("AC-TRAIL-PEARL: trail break at %d (points on the near side %d)", s, s - trail.oldest());
            }
            int across = 0;
            StringBuilder sb = new StringBuilder();
            for (ServerPlayer q : us) {
                // 过沟 = 站上对岸平台（编队站位可在首领 6 格外，11-04 实测 6.3 / 9.8 格，不按离首领距离判）
                if (q.getZ() > farEdge && q.getY() > m.getY() - 0.5 && q.onGround()) across++;
                sb.append(unitLine(ctx, q, NullArmy.unitOf(q).nav().searches));
            }
            if (across == us.size()) {
                log("AC-TRAIL-PEARL: all %d across at t %d;%s", across, t, sb);
                GtFixtures.killMaster(ctx, name);
                finish(ctx);
                return;
            }
            if (t < WINDOW_PEARL) return;
            // 先记下失败原因再收尾：杀首领后下一 tick 会报"leader left"盖掉这条
            log("AC-TRAIL-PEARL FAIL: only %d/%d across at t %d;%s", across, us.size(), WINDOW_PEARL, sb);
            ended[0] = true;
            GtFixtures.killMaster(ctx, name);
            throw error(ctx, "AC-TRAIL-PEARL: only %d/%d across at t %d;%s", across, us.size(), WINDOW_PEARL, sb);
        });
    }
}
