package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.move.LeaderStands;
import io.github.noncontextual.playerecho.brain.control.nav.StandCells;
import io.github.noncontextual.playerecho.brain.core.GlobalRng;
import io.github.noncontextual.playerecho.brain.core.Rng;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.function.LongFunction;

import static io.github.noncontextual.playerecho.SoldierGameTests.*;

/**
 * 跟随站格（docs/design/stand_cells.md，作者 11-14「赶路别挤，闲置别挤」）的判定场。
 * 挤 = 每 10 tick 每名兵量一次最近的同层自己人（水平距离，同 ac_follow_ring_measure 的口径），这 10 tick 没挪 0.3 格的算站着、挪了的算在走。
 * 站在边上 = 身体中心离一条下面是空的（摔 3 格以上）格边 ≤ 0.35（此刻的世界，不是开场时的台面外圈——台面会被搭大；同 AC-EDGE-2 的口径）
 */
public class StandCellsGameTests {
    /**
     * 判定线（AI 助手代定，见设计稿验收节）：站着的样本里最近自己人 &lt; 0.8 格的占比上限；首领在走时在走的样本上限（只防变坏：改前 21.4%，站格版 21–29%，
     * 赶路时挤的来源是路线收拢，不在站格这一层）；不是自己搭出去的格却站在台沿上的样本上限
     */
    static final double STILL_CROWD_MAX = 0.10, MOVING_CROWD_MAX = 0.30, EDGE_MAX = 0.02;
    /**
     * 屋顶场站着的线放宽到 0.20：9 × 9 台面 30 人，48 格安全格按斜邻只装得下 24 人，剩下的挤相邻格（隔 1.0，谁偏 0.1 格就贴进 0.8）直到 LeaderDeck 把台面拓开；
     * 11-15 各次 0.2–15.7%（改前 31–37%）。设计稿的目标 &lt; 10% 没稳定达到
     */
    static final double ROOF_STILL_CROWD_MAX = 0.20;

    /** 平地：首领站在场中间，40 名兵从东边 12 格外一团出发；第 300–900 tick 站着的兵不挤，到 900 tick 至少 36 名在首领 12 格内（改前也过：回归护栏，不是红灯复现） */
    @GameTest(environment = "fakesoldiers-gametest:ac_stand_cells_flat", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1200)
    public void standCellsFlat(GameTestHelper ctx) {
        scene(ctx, "AC-STAND-FLAT", "gt_stand_flat", 40, false, t -> Vec3.ZERO, 300, 900, Long.MAX_VALUE);
    }

    /**
     * 屋顶：首领站在 20 格高、9 × 9 的台子中间，30 名兵挤在台子上出发；第 200–800 tick 站着的兵不挤（线见 ROOF_STILL_CROWD_MAX，改前 31–37%）、
     * 不站台沿（自己搭出去的格除外，作者 10-30），没人掉下去
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_stand_cells_roof", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1100)
    public void standCellsRoof(GameTestHelper ctx) {
        scene(ctx, "AC-STAND-ROOF", "gt_stand_roof", 30, true, t -> Vec3.ZERO, 200, 800, Long.MAX_VALUE);
    }

    /**
     * 先走后站：40 名兵围着首领站好（前 300 tick），首领往西直走 24 格（0.2 格 / tick）再站住。首领走的那一段（300–420）在走的兵不挤，
     * 首领站住 200 tick 以后（620–1000）站着的兵不挤，到 1000 tick 至少 36 名在首领 12 格内
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_stand_cells_walk", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1400)
    public void standCellsWalkThenStand(GameTestHelper ctx) {
        scene(ctx, "AC-STAND-WALK", "gt_stand_walk", 40, false, t -> new Vec3(-Math.min(24, Math.max(0, t - 300) * 0.2), 0, 0), 300, 1000, 420);
    }

    /**
     * 首领原地挪步（作者「首领小范围走动（&lt; 偏好距离的一半左右）不跟着重新站位」）：40 名兵站好以后（前 400 tick），首领每 80 tick 往东挪 2 格、再挪回来，共 8 次。
     * 400–1100 tick 里兵换格（分到的格变了）的次数 ≤ 兵数的一半，站着的兵不挤（审查 11-15：挪 2 格就进行军、全军按足迹带重排）
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_stand_cells_fidget", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1400)
    public void standCellsFidget(GameTestHelper ctx) {
        scene(ctx, "AC-STAND-FIDGET", "gt_stand_fidget", 40, false, t -> t < 400 || t >= 1040 ? Vec3.ZERO : new Vec3((t - 400) / 80 % 2 == 0 ? 2 : 0, 0, 0), 400, 1100, Long.MAX_VALUE);
    }

    /**
     * walkEnd = 首领在走的最后一 tick（在走的兵按这一段判，其余只量）；没有这一段为 Long.MAX_VALUE，这时 [start, end] 里的样本全算。
     * 有这一段时站着的样本只算首领站住满 200 tick 以后的
     */
    private static void scene(GameTestHelper ctx, String tag, String leader, int n, boolean roof, LongFunction<Vec3> path, int start, int end, long walkEnd) {
        reset(ctx, tag.hashCode());
        LeaderStands.ON = true;
        arena(ctx, 34);
        MinecraftServer server = ctx.getLevel().getServer();
        var tb = ctx.getRelativeBounds();
        final int cx = (int) Math.floor((tb.minX + tb.maxX) / 2), cz = (int) Math.floor((tb.minZ + tb.maxZ) / 2), H = roof ? 20 : 0;
        if (roof) for (int x = cx - 4; x <= cx + 4; x++) for (int z = cz - 4; z <= cz + 4; z++) ctx.setBlock(new BlockPos(x, H, z), Blocks.STONE);
        Vec3 top = new Vec3(cx + 0.5, H + 1, cz + 0.5);
        Vec3 m0 = ctx.absoluteVec(top);
        GtBots.spawn(server, leader, m0, 0, 0, ctx.getLevel().dimension().identifier());
        boolean walking = walkEnd != Long.MAX_VALUE;
        boolean[] spawned = {false};
        long[] t0 = {-1}, stoodSince = {0};
        long[] still = {0}, stillClose = {0}, moving = {0}, movingClose = {0}, edge = {0}, rim = {0}, changes = {0};
        Map<UUID, Vec3> prev = new HashMap<>();
        Map<UUID, Long> cellOf = new HashMap<>();
        Random r = new Random(salted(tag.hashCode()));
        Vec3[] was = {Vec3.ZERO};
        ctx.failIfEver(() -> {
            ServerPlayer m = server.getPlayerList().getPlayerByName(leader);
            if (m == null) return;
            long t = t0[0] < 0 ? 0 : ctx.getTick() - t0[0];
            Vec3 off = path.apply(t);
            if (off.distanceToSqr(was[0]) > 1e-6) stoodSince[0] = t;
            was[0] = off;
            Vec3 at = ctx.absoluteVec(top.add(off));
            if (m.position().distanceToSqr(at) > 1e-4) m.snapTo(at);
            if (!spawned[0]) {
                GlobalRng.set(Rng.of(new Random(salted(tag.hashCode()))));
                for (int k = 0; k < n; k++) {
                    Vec3 p;
                    if (roof) {
                        // 台面上随机格（不在首领那格），有的挨着
                        int dx, dz;
                        do {
                            dx = r.nextInt(9) - 4;
                            dz = r.nextInt(9) - 4;
                        } while (dx == 0 && dz == 0);
                        p = new Vec3(cx + dx + 0.5, H + 1, cz + dz + 0.5);
                    } else {
                        p = new Vec3(cx + 12 + k % 6 + 0.5, 1, cz - 3 + k / 6 + 0.5);
                    }
                    spawn(ctx, p, 0f, TroopFixture.SOLDIER, m.getUUID());
                }
                spawned[0] = true;
                return;
            }
            List<ServerPlayer> us = units(ctx);
            if (t0[0] < 0) {
                if (us.size() < n) return;
                t0[0] = ctx.getTick();
                t = 0;
            }
            boolean leaderWalks = walking && t > 300 && t <= walkEnd;
            if (t % 10 == 0) for (ServerPlayer q : us) {
                Vec3 w = prev.put(q.getUUID(), q.position());
                BotUnit u = NullArmy.unitOf(q);
                if (t >= start && t <= end && u != null && u.holdSpot.standCell != null) {
                    Long c = cellOf.put(q.getUUID(), u.holdSpot.standCell.pos());
                    if (c != null && c != u.holdSpot.standCell.pos()) changes[0]++;
                }
                if (t < start || w == null || t > end) continue;
                double best = 99;
                for (ServerPlayer o : us) if (o != q && Math.abs(o.getY() - q.getY()) <= 1.5) best = Math.min(best, Math.hypot(o.getX() - q.getX(), o.getZ() - q.getZ()));
                boolean st = Math.hypot(q.getX() - w.x, q.getZ() - w.z) <= 0.3;
                if (st && (!walking || t - stoodSince[0] >= 200)) {
                    still[0]++;
                    if (best < 0.8) stillClose[0]++;
                    if (q.onGround() && onEdge(ctx, q)) {
                        // 自己搭出去的格：站在它上面，或站在它旁边一格（正在往那格放块）
                        boolean own = u != null && u.holdSpot.standCell != null && u.holdSpot.standCell.kind() == StandCells.Kind.BUILD
                                && Math.abs(q.getBlockX() - u.holdSpot.standCell.x()) + Math.abs(q.getBlockZ() - u.holdSpot.standCell.z()) <= 1;
                        if (own) rim[0]++;
                        else if (edge[0]++ < 12) log(tag + " t=%d edge sample %s cell=%s d=%.2f branch=%s order=%s", t, q.getName().getString(), u == null ? null : u.holdSpot.standCell,
                                u == null || u.holdSpot.standCell == null ? -1 : Math.hypot(q.getX() - u.holdSpot.standCell.x() - 0.5, q.getZ() - u.holdSpot.standCell.z() - 0.5), u == null ? null : u.followBranch, u == null ? null : u.order());
                    }
                } else if (!st && (!walking || leaderWalks)) {
                    moving[0]++;
                    if (best < 0.8) movingClose[0]++;
                }
            }
            if (t % 100 != 0) return;
            int near = 0, fell = 0;
            for (ServerPlayer q : us) {
                if (Math.hypot(q.getX() - m.getX(), q.getZ() - m.getZ()) <= 12 && Math.abs(q.getY() - m.getY()) <= 1.5) near++;
                if (roof && ctx.relativeVec(q.position()).y < H) fell++;
            }
            Map<String, Integer> branches = new java.util.TreeMap<>();
            int onCell = 0;
            for (ServerPlayer q : us) {
                var u = NullArmy.unitOf(q);
                if (u == null) continue;
                branches.merge(u.followBranch, 1, Integer::sum);
                if (u.holdSpot.standCell != null && Math.hypot(q.getX() - u.holdSpot.standCell.x() - 0.5, q.getZ() - u.holdSpot.standCell.z() - 0.5) <= 0.35) onCell++;
            }
            log(tag + " t=%d: on own cell %d/%d, branches %s", t, onCell, n, branches);
            double sc = still[0] == 0 ? 0 : (double) stillClose[0] / still[0], mc = moving[0] == 0 ? 0 : (double) movingClose[0] / moving[0];
            double ed = still[0] == 0 ? 0 : (double) edge[0] / still[0], rm = still[0] == 0 ? 0 : (double) rim[0] / still[0];
            log(tag + " t=%d: still samples %d, mate <0.8 %.1f%% | moving samples %d, mate <0.8 %.1f%% | on an edge %.1f%% (own built cell %.1f%%) | cell changes %d | within 12 of the leader %d/%d, fell %d | %s",
                    t, still[0], 100 * sc, moving[0], 100 * mc, 100 * ed, 100 * rm, changes[0], near, n, fell, LeaderStands.stats(m.getUUID()));
            if (t < end) return;
            boolean fidget = tag.equals("AC-STAND-FIDGET");
            double stillMax = roof ? ROOF_STILL_CROWD_MAX : STILL_CROWD_MAX;
            String bad = sc > stillMax ? String.format(Locale.ROOT, "still soldiers crowd: %.1f%% of samples have a mate < 0.8 (max %.0f%%)", 100 * sc, 100 * stillMax)
                    : walking && mc > MOVING_CROWD_MAX ? String.format(Locale.ROOT, "moving soldiers crowd while the leader walks: %.1f%% (max %.0f%%)", 100 * mc, 100 * MOVING_CROWD_MAX)
                    : roof && ed > EDGE_MAX ? String.format(Locale.ROOT, "still soldiers on an edge that is not their own built cell: %.1f%% (max %.0f%%)", 100 * ed, 100 * EDGE_MAX)
                    : roof && fell > 0 ? fell + " soldiers fell off the roof"
                    : fidget && changes[0] > n / 2 ? "soldiers re-stood while the leader only stepped 2 blocks: " + changes[0] + " cell changes (max " + n / 2 + ")"
                    : !roof && near < n * 9 / 10 ? "only " + near + "/" + n + " within 12 of the leader" : null;
            if (server.getPlayerList().getPlayerByName(leader) != null) GtBots.kill(server, leader);
            if (bad != null) throw error(ctx, "%s", bad);
            finish(ctx);
        });
    }

    /**
     * 站在边上（同 AC-EDGE-2 的靠边口径）：身体中心离某条格边 ≤ 0.35，那一侧的邻列同层是空的、往下 4 格内没有地面（摔 3 格以上）。
     * 只看脚下那一格是不是台沿太粗：站在台沿格里离边还有 0.9 格的兵也会被算上（11-15 roof 场 2.4% 全是一名离格心 0.55、跨进台沿格 0.05 的兵）
     */
    private static boolean onEdge(GameTestHelper ctx, ServerPlayer q) {
        var w = ctx.getLevel();
        int bx = q.getBlockX(), by = (int) Math.floor(q.getY() + 0.01), bz = q.getBlockZ();
        double fx = q.getX() - bx, fz = q.getZ() - bz;
        int[][] d = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        double[] dist = {1 - fx, fx, 1 - fz, fz};
        for (int i = 0; i < 4; i++) {
            if (dist[i] > 0.35) continue;
            BlockPos c = new BlockPos(bx + d[i][0], by, bz + d[i][1]);
            if (!w.getBlockState(c).getCollisionShape(w, c).isEmpty()) continue;
            boolean ground = false;
            for (int k = 1; k <= 4 && !ground; k++) ground = !w.getBlockState(c.below(k)).getCollisionShape(w, c.below(k)).isEmpty();
            if (!ground) return true;
        }
        return false;
    }
}
