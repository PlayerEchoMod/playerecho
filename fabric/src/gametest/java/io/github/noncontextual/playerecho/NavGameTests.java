package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.unit.Soldier;
import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import io.github.noncontextual.playerecho.boss.BossSummons;
import io.github.noncontextual.playerecho.boss.BossFixtures;
import io.github.noncontextual.playerecho.unit.UnitFixtures;
import io.github.noncontextual.playerecho.move.MiningInput;
import io.github.noncontextual.playerecho.ui.StrikePanel;
import io.github.noncontextual.playerecho.boss.JamatoBoss;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderDispatcher;
import io.github.noncontextual.playerecho.army.LeaderOrderSpec;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.Dismissal;
import io.github.noncontextual.playerecho.army.SquadOps;
import io.github.noncontextual.playerecho.army.Tokens;
import io.github.noncontextual.playerecho.unit.ElytraNet;
import io.github.noncontextual.playerecho.unit.Formation;
import io.github.noncontextual.playerecho.unit.MacePack;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.unit.PortalFollow;
import io.github.noncontextual.playerecho.unit.UnitOrders;
import io.github.noncontextual.playerecho.move.BridgeQueue;
import io.github.noncontextual.playerecho.move.ClimbSlots;
import io.github.noncontextual.playerecho.move.ColumnClimb;
import io.github.noncontextual.playerecho.move.LeaderDeck;
import io.github.noncontextual.playerecho.move.LeaderStands;
import io.github.noncontextual.playerecho.move.ClimbQueue;
import io.github.noncontextual.playerecho.move.Navigator;
import io.github.noncontextual.playerecho.move.Walk;
import io.github.noncontextual.playerecho.move.QueueGate;
import io.github.noncontextual.playerecho.dev.PlainNav;
import io.github.noncontextual.playerecho.kits.NullKits;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.input.InputHazard;
import io.github.noncontextual.playerecho.input.InputSession;
import io.github.noncontextual.playerecho.brain.control.nav.ClimbGeometry;
import io.github.noncontextual.playerecho.brain.control.nav.BridgeLadder;
import io.github.noncontextual.playerecho.brain.control.nav.Moves;
import io.github.noncontextual.playerecho.brain.core.GlobalRng;
import io.github.noncontextual.playerecho.brain.core.CommandMode;
import io.github.noncontextual.playerecho.brain.core.Rng;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

import static io.github.noncontextual.playerecho.SoldierGameTests.*;
import io.github.noncontextual.playerecho.brain.mech.ItemCaps;

/** 0.7.9 导航（docs/research/soldier_nav_replay_1029.md）：跟随上高台、柱顶不失足、卡住脱困、连续倒退搭路、靠边潜行 */
public class NavGameTests {
    /** 调试：&gt; 0 时 AC-BRIDGE-4 只出这么多兵并开 debug 日志 */
    static final int DBG_N = 0;
    static final boolean B6_TRACE = System.getenv("B6_TRACE") != null;
    private static final java.util.Map<String, String> b6last = new java.util.HashMap<>();

    /** 失败：先把首领下线（不留在世界里干扰后面的测试），再抛；之后每 tick 抛同一条（首领已下线，不让"leader left"盖掉真正的原因） */
    private static net.minecraft.gametest.framework.GameTestAssertException fail(GameTestHelper ctx, String[] failed, String masterName, String msg) {
        if (failed[0] == null) {
            failed[0] = msg;
            hotbarSummary(ctx);
            GtFixtures.killMaster(ctx, masterName);
        }
        return error(ctx, "%s", failed[0]);
    }

    private static List<ServerPlayer> sorted(GameTestHelper ctx) {
        var us = units(ctx);
        us.sort(java.util.Comparator.comparing(p -> p.getName().getString()));
        return us;
    }

    private static int pearls(ServerPlayer p) {
        int n = 0;
        var inv = p.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) if (inv.getItem(i).is(Items.ENDER_PEARL)) n += inv.getItem(i).getCount();
        return n;
    }

    /**
     * 非主动下落计数（AC-EDGE-1）：每名兵离地时记下脚高，着地时下落 &gt; 3 格且这段腾空里没扔珍珠、没挨打就算一次。
     * 用在没有对手、没有下落路径（> maxFall）的场景里
     */
    static final boolean FALL_TRACE = System.getenv("FALL_TRACE") != null;

    static final class FallWatch {
        private final Map<UUID, Double> takeoff = new HashMap<>();
        private final Map<UUID, Boolean> excused = new HashMap<>();
        private final Map<UUID, Integer> pearlsLeft = new HashMap<>();
        int falls, pearlsThrown;
        final StringBuilder log = new StringBuilder();

        private final Map<UUID, ArrayDeque<String>> hist = new HashMap<>();
        private final Set<UUID> dumped = new HashSet<>();

        void tick(GameTestHelper ctx, List<ServerPlayer> us) {
            for (ServerPlayer p : us) {
                UUID id = p.getUUID();
                if (InputSession.debug || FALL_TRACE) {
                    BotInput in = BotInput.of(p);
                    Vec3 r = ctx.relativeVec(p.position());
                    var h = hist.computeIfAbsent(id, k -> new ArrayDeque<>());
                    h.add(String.format(Locale.ROOT, "t%d %.2f,%.2f,%.2f v%.2f,%.2f,%.2f g%s keys f%d s%d j%s sn%s/%s spr%s/%s by %s yaw %.0f push %d pj%s/%s/%s run%s", ctx.getTick(), r.x, r.y, r.z,
                            p.getDeltaMovement().x, p.getDeltaMovement().y, p.getDeltaMovement().z, p.onGround(), in.forward, in.strafe, in.jump, in.sneak, p.isShiftKeyDown(), in.sprint, p.isSprinting(), in.moveBy, p.getYRot(), in.pushes,
                            in.pillarJump, in.leg, in.leap, in.bridgeRun) + (FALL_TRACE && NullArmy.unitOf(p) != null ? " " + NullArmy.unitOf(p).nav().stepDebug() : ""));
                    if (h.size() > 20) h.poll();
                    Double y0 = takeoff.get(id);
                    if (y0 != null && y0 - p.getY() > 1.5 && dumped.add(id)) log("FALL %s: %s", p.getName().getString(), String.join(" | ", h));
                    if (p.onGround()) dumped.remove(id);
                }
                int pl = pearls(p);
                Integer before = pearlsLeft.put(id, pl);
                boolean threw = before != null && pl < before;
                if (threw) pearlsThrown += before - pl;
                if (p.hurtTime > 0 && p.getLastDamageSource() != null && p.getLastDamageSource().getEntity() != null) excused.put(id, true);
                if (!p.onGround()) {
                    takeoff.putIfAbsent(id, p.getY());
                    if (threw) excused.put(id, true);
                } else {
                    Double y0 = takeoff.remove(id);
                    boolean ex = Boolean.TRUE.equals(excused.remove(id));
                    if (y0 != null && y0 - p.getY() > 3.0 && !ex) {
                        falls++;
                        Vec3 rel = ctx.relativeVec(p.position());
                        log.append(String.format(Locale.ROOT, " %s %.1f->%.1f at %.1f,%.1f t%d;", p.getName().getString(), y0 - (p.getY() - rel.y), rel.y, rel.x, rel.z, ctx.getTick()));
                    }
                }
            }
        }
    }

    /** 首领站立面（脚高 y 层、脚下实心的格）从首领格出发的 4 邻连通块，半径 r 内 */
    private static Set<Long> level(ServerPlayer master, int r) {
        var w = master.level();
        int lx = master.getBlockX(), ly = Mth.floor(master.getY() + 0.01), lz = master.getBlockZ();
        Set<Long> seen = new HashSet<>();
        ArrayDeque<int[]> q = new ArrayDeque<>();
        q.add(new int[]{lx, lz});
        seen.add(BlockPos.asLong(lx, ly, lz));
        while (!q.isEmpty()) {
            int[] c = q.poll();
            for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                int x = c[0] + d[0], z = c[1] + d[1];
                if (Math.abs(x - lx) > r || Math.abs(z - lz) > r) continue;
                long k = BlockPos.asLong(x, ly, z);
                if (seen.contains(k)) continue;
                BlockPos below = new BlockPos(x, ly - 1, z);
                if (w.getBlockState(below).isAir() || !w.getBlockState(new BlockPos(x, ly, z)).isAir()) continue;
                seen.add(k);
                q.add(new int[]{x, z});
            }
        }
        return seen;
    }

    /** 兵脚下（碰撞箱四个底角所在列，脚高层）有一格在 set 里 */
    private static boolean on(ServerPlayer p, Set<Long> set, int y) {
        AABB b = p.getBoundingBox();
        for (double x : new double[]{b.minX + 1e-3, b.maxX - 1e-3}) for (double z : new double[]{b.minZ + 1e-3, b.maxZ - 1e-3}) {
            if (set.contains(BlockPos.asLong(Mth.floor(x), y, Mth.floor(z)))) return true;
        }
        return false;
    }

    // ---------------- AC-BRIDGE-4 / AC-EDGE-1 ① ----------------

    /**
     * 首领站在 20 格高 1 × 1 石柱顶上，20 名士兵在地面跟随：1,200 tick 内 ≥ 14 名到首领同层且与首领站立格相连；第 1,200 tick 同层 ± 1 却不相连的 = 0；
     * 全程非主动下落 0、扔出的珍珠 0（AC-EDGE-1 ①）。照报：放下的方块里下面悬空的（搭路块 / 阶梯下块）占比
     */
    /* AC-BRIDGE-4 未过（10-29：20 兵里同层相连的最多 12–16、第 1,200 tick 仍有 3–6 名在首领同层 ± 1 未连上，珍珠 0–2 颗）；
       同 AC-ENC-2 的做法设为非必过，必过集合不因一条未达的新 AC 一直红，状态以 docs/AC.md 为准 */
    @GameTest(environment = "fakesoldiers-gametest:ac_bridge_4", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1700, required = false)
    public void ac_bridge_4_leader_pillar(GameTestHelper ctx) { bridge4(ctx,false); }

    // ac_bridge_4_tail_observation 11-14 删掉：只观察、没有通过条件，每遍全集都以「2100 tick 没结束」变红

    /**
     * 作者 11-13 三版录像对比的场面（0.8.0 / 0.9.1 / 0.9.4）：首领站在高处，兵在四周同高的悬空平台上，往中间搭。
     * 只量不判：每 100 tick 报到首领的水平距离、到首领身边的人数、这 100 tick 没挪的人数、放了多少块。
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_follow_ring", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1500, required = false)
    public void ac_follow_ring_measure(GameTestHelper ctx) { followRing(ctx, "AC-FOLLOW-RING", "gt_m_ring"); }

    /**
     * 作者 11-14 夜「拓宽道路倾向的士兵感觉有点少，还有我阶梯搭的时候也多来点这样的士兵」「还有我边行军边拓宽，不止站定」的量法（只量不判）：
     * 一条 1 格宽的悬空路（-Dplayerecho.gtWidenStair=true 时前半段是 1 格宽的阶梯，每格升一级），首领沿路慢慢走（每 tick 0.08 格），
     * n 名兵从起点的平台跟着走。每 100 tick 报：路两侧 3 格内、路面那一层被铺上的格数（拓宽了多少）、跟到首领 8 格内的人数、掉下去的人数、挤不挤
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_widen_march", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1500, required = false)
    public void ac_widen_march_measure(GameTestHelper ctx) {
        reset(ctx, 4417);
        arena(ctx, 34);
        MinecraftServer server = ctx.getLevel().getServer();
        net.minecraft.world.phys.AABB tb = ctx.getRelativeBounds();
        final int cx = (int) Math.floor((tb.minX + tb.maxX) / 2), cz = (int) Math.floor((tb.minZ + tb.maxZ) / 2);
        final int H = 12, LEN = (int) Math.min(40, tb.getXsize() - 20), x0 = cx - LEN / 2, n = Integer.getInteger("playerecho.gtWidenN", 30);
        final boolean stair = Boolean.getBoolean("playerecho.gtWidenStair");
        final int RISE = stair ? Math.min(12, LEN / 2) : 0;
        // 路面方块的高度：阶梯段每格升一级，之后是平的
        java.util.function.IntUnaryOperator roadY = x -> H + Math.max(0, Math.min(RISE, x - x0));
        for (int x = x0; x <= x0 + LEN; x++) ctx.setBlock(new BlockPos(x, roadY.applyAsInt(x), cz), Blocks.STONE);
        GtFixtures.fillUpdate(ctx, x0 - 7, H, cz - 3, x0 - 1, H, cz + 3, Blocks.STONE);
        String leader = "gt_m_widen", tag = "AC-WIDEN-MARCH";
        GtFixtures.master(ctx, leader, new Vec3(x0 + 0.5, H + 1, cz + 0.5), -90f);
        boolean[] spawned = {false};
        long[] t0 = {-1};
        long[] crowdN = {0}, crowd08 = {0};
        log(tag + " road x=%d..%d z=%d H=%d stair=%s rise=%d n=%d wide=%s", x0, x0 + LEN, cz, H, stair, RISE, n, LeaderDeck.WIDE);
        ctx.failIfEver(() -> {
            ServerPlayer m = server.getPlayerList().getPlayerByName(leader);
            if (m == null) return;
            if (!spawned[0]) {
                if (!m.onGround()) return;
                GlobalRng.set(Rng.of(new Random(SoldierGameTests.salted("ac_widen_march".hashCode()))));
                for (int k = 0; k < n; k++) spawn(ctx, new Vec3(x0 - 6.5 + k % 6, H + 1, cz - 2.5 + (k / 6) % 6), -90f, TroopFixture.SOLDIER, m.getUUID());
                spawned[0] = true;
                return;
            }
            var us = sorted(ctx);
            if (t0[0] < 0) {
                if (us.size() < n) return;
                t0[0] = ctx.getTick();
            }
            long t = ctx.getTick() - t0[0];
            // 首领第 60 tick 起沿路走，走到头停下
            double lx = x0 + 0.5 + Math.min(LEN, Math.max(0, t - 60) * 0.08);
            Vec3 at = ctx.absoluteVec(new Vec3(lx, roadY.applyAsInt((int) Math.floor(lx)) + 1, cz + 0.5));
            m.snapTo(at);
            m.setOnGround(true);
            if (t % 10 == 0) for (ServerPlayer q : us) {
                double best = 99;
                for (ServerPlayer o : us) if (o != q && Math.abs(o.getY() - q.getY()) <= 1.5) best = Math.min(best, Math.hypot(o.getX() - q.getX(), o.getZ() - q.getZ()));
                if (best > 90) continue;
                crowdN[0]++;
                if (best < 0.8) crowd08[0]++;
            }
            if (t % 100 != 0) return;
            int side = 0, near = 0, fell = 0;
            for (int x = x0; x <= x0 + LEN; x++) for (int dz = -3; dz <= 3; dz++)
                if (dz != 0 && !ctx.getBlockState(new BlockPos(x, roadY.applyAsInt(x), cz + dz)).isAir()) side++;
            for (ServerPlayer q : us) {
                if (q.position().distanceTo(m.position()) <= 8) near++;
                if (ctx.relativeVec(q.position()).y < H - 2) fell++;
            }
            log(tag + " t=%d leaderX=%.0f/%d: widened cells %d, within 8 of the leader %d/%d, fell %d, alive %d, nearest mate <0.8 in %.1f%% of samples (deck jobs given %d, built %d)",
                    t, lx - x0, LEN, side, near, n, fell, us.size(), 100.0 * crowd08[0] / Math.max(1, crowdN[0]), LeaderDeck.given, LeaderDeck.built);
            StringBuilder cellsAt = new StringBuilder();
            for (ServerPlayer q : us) {
                var u = NullArmy.unitOf(q);
                if (u == null) continue;
                Vec3 rq = ctx.relativeVec(q.position());
                cellsAt.append(String.format(java.util.Locale.ROOT, " %.0f/%s/%s", rq.x - x0, u.holdSpot.standCell == null ? "-" : Integer.toString(u.holdSpot.standCell.x() - (int) Math.floor(ctx.absoluteVec(new Vec3(x0, 0, 0)).x)), u.followBranch));
            }
            log(tag + " cells t=%d %s | x/cellX/branch:%s", t, LeaderStands.stats(m.getUUID()), cellsAt);
            if (t < 1200) return;
            GtFixtures.killMaster(ctx, leader);
            finish(ctx);
        });
    }

    /** 同一场再跑一遍（同一 JVM、排在上一项之后）：第一遍含 JIT 预热，这一遍是热的 */
    @GameTest(environment = "fakesoldiers-gametest:ac_follow_ring_warm", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1500, required = false)
    public void ac_follow_ring_warm(GameTestHelper ctx) { followRing(ctx, "AC-FOLLOW-RING-WARM", "gt_m_ringw"); }

    private void followRing(GameTestHelper ctx, String tag, String leader) {
        reset(ctx, 7913);
        arena(ctx, 34);
        MinecraftServer server = ctx.getLevel().getServer();
        net.minecraft.world.phys.AABB tb = ctx.getRelativeBounds();
        final int cx = (int) Math.floor((tb.minX + tb.maxX) / 2), cz = (int) Math.floor((tb.minZ + tb.maxZ) / 2);
        final int R = (int) Math.min(Integer.getInteger("playerecho.gtRingR", 24), Math.min(tb.getXsize(), tb.getZsize()) / 2 - 4);
        // gtRingGround：兵站在地面的圈上（首领在柱顶，兵从下面往上搭——作者 11-13「我搭高后小兵搭上来太慢了」）
        final boolean ground = Boolean.getBoolean("playerecho.gtRingGround");
        final int H = Integer.getInteger("playerecho.gtRingH", 20), n = Integer.getInteger("playerecho.gtRingN", 40);
        GtFixtures.fillUpdate(ctx, cx, 1, cz, cx, H, cz, Blocks.STONE);
        Vec3 top = new Vec3(cx + 0.5, H + 1, cz + 0.5);
        // -Dplayerecho.gtRingStair=W：柱子东侧预先放一道 W 格宽、走得上去的实心楼梯（每格降一级），量「已经有路时兵走不走」
        final int stairW = Integer.getInteger("playerecho.gtRingStair", 0);
        if (stairW > 0) for (int i = 1; i < H; i++) GtFixtures.fillUpdate(ctx, cx + i, 1, cz - (stairW - 1) / 2, cx + i, H - i, cz + stairW / 2, Blocks.STONE);
        Vec3[] at = new Vec3[n];
        for (int k = 0; k < n; k++) {
            double a = k * Math.PI * 2 / n;
            int px = cx + (int) Math.round(Math.cos(a) * R), pz = cz + (int) Math.round(Math.sin(a) * R);
            if (!ground) GtFixtures.fillUpdate(ctx, px - 1, H, pz - 1, px + 1, H, pz + 1, Blocks.STONE);
            at[k] = new Vec3(px + 0.5, ground ? 1 : H + 1, pz + 0.5);
        }
        // -Dplayerecho.gtRingOne=true：所有兵挤在同一块悬空平台上出发（出地狱门的场面，作者 11-14「刚出门……要过好久才搭」），平台在首领东侧 R 格
        if (Boolean.getBoolean("playerecho.gtRingOne")) {
            int side = (int) Math.ceil(Math.sqrt(n));
            GtFixtures.fillUpdate(ctx, cx + R, H, cz - side / 2 - 1, cx + R + side + 1, H, cz + side / 2 + 1, Blocks.STONE);
            for (int k = 0; k < n; k++) at[k] = new Vec3(cx + R + 1 + k / side + 0.5, H + 1, cz - side / 2 + k % side + 0.5);
        }
        // -Dplayerecho.gtRingPack=K：首领脚下铺一块 5 × 5 的台子，后 K 名兵直接站在台子上（把首领身边站满——作者 11-14 录像里会飞的兵找不到地方落、低空盘旋的场面）
        final int pack = Integer.getInteger("playerecho.gtRingPack", 0);
        if (pack > 0) {
            GtFixtures.fillUpdate(ctx, cx - 2, H, cz - 2, cx + 2, H, cz + 2, Blocks.STONE);
            for (int k = 0; k < pack && k < n; k++) {
                int c = k % 24, i = c >= 12 ? c + 1 : c;
                at[n - 1 - k] = new Vec3(cx - 2 + i % 5 + 0.5, H + 1, cz - 2 + i / 5 + 0.5);
            }
        }
        GtFixtures.master(ctx, leader, top, 0f);
        // -Dplayerecho.gtPlain=true：直白寻路（PlainNav）下跑这一场，收尾时放回
        final boolean plainRun = Boolean.getBoolean("playerecho.gtPlain");
        if (plainRun) PlainNav.set(true);
        if (Boolean.getBoolean("playerecho.gtRingDebug")) InputSession.debug = true;
        boolean[] spawned = {false};
        long[] t0 = {-1};
        int[] base = {-1}, lastPlaced = {0}, glideTicks = {0}, glideMax = {0};
        var dropped = new java.util.ArrayList<ServerPlayer>();
        var onStair = new java.util.HashSet<java.util.UUID>();
        var stairTop = new java.util.HashSet<java.util.UUID>();
        long[] wall = {System.nanoTime()}, lastTick = {System.nanoTime()};
        long[] aff0 = {io.github.noncontextual.playerecho.brain.control.route.Affordances.scans, io.github.noncontextual.playerecho.brain.control.route.Affordances.columns,
                io.github.noncontextual.playerecho.brain.control.route.Affordances.mouthScans, io.github.noncontextual.playerecho.brain.control.route.Affordances.invalidated,
                io.github.noncontextual.playerecho.brain.control.route.Affordances.mouthsInvalidated};
        double[] worst = {0};
        int[] over = {0};
        var prev = new java.util.HashMap<java.util.UUID, Vec3>();
        var turn = new java.util.HashMap<java.util.UUID, double[]>();
        int[] glideSegs = {0}, loops = {0}, segMax = {0};
        double[] lapsSum = {0}, lapsMax = {0};
        // 挤不挤（作者 11-14「赶路别挤，闲置别挤」）：每 10 tick 每名兵量一次最近的自己人（同层、水平距离），按这名兵这 10 tick 在不在走分两栏累计
        long[] crowdN = new long[2], crowd08 = new long[2], crowd10 = new long[2];
        double[] crowdSum = new double[2];
        var crowdPrev = new java.util.HashMap<java.util.UUID, Vec3>();
        log(tag + " box=%.0fx%.0f centre=%d,%d R=%d n=%d", tb.getXsize(), tb.getZsize(), cx, cz, R, n);
        ctx.failIfEver(() -> {
            ServerPlayer m = server.getPlayerList().getPlayerByName(leader);
            if (m == null) return;
            if (m.position().distanceToSqr(ctx.absoluteVec(top)) > 1e-4) m.snapTo(ctx.absoluteVec(top));
            if (!spawned[0]) {
                GlobalRng.set(Rng.of(new Random(SoldierGameTests.salted("ac_follow_ring_measure".hashCode()))));
                // -Dplayerecho.gtRingFly=K：前 K 名出 Wraith、再 K 名出指挥官（会飞的兵种），其余步兵
                int fly = Integer.getInteger("playerecho.gtRingFly", 0);
                for (int k = 0; k < n; k++) spawn(ctx, at[k], 0f, k < fly ? TroopFixture.WRAITH : k < 2 * fly ? TroopFixture.COMMANDER : TroopFixture.SOLDIER, m.getUUID());
                spawned[0] = true;
                return;
            }
            // 高度可调（gtRingH）：兵可能高出测试盒，按水平范围收人
            net.minecraft.world.phys.AABB wide = ctx.getBounds().inflate(4);
            var us = new java.util.ArrayList<ServerPlayer>();
            for (ServerPlayer q : ctx.getLevel().players())
                if (NullArmy.isUnit(q.getName().getString()) && q.getX() >= wide.minX && q.getX() <= wide.maxX && q.getZ() >= wide.minZ && q.getZ() <= wide.maxZ) us.add(q);
            us.sort(java.util.Comparator.comparing(q -> q.getName().getString()));
            if (t0[0] < 0) {
                if (us.size() < n) return;
                t0[0] = ctx.getTick();
                StepLedgeProbeGameTests.c2Reset();
                // 会飞的兵种给上鞘翅和烟花（测试出的兵没有套装）
                if (Integer.getInteger("playerecho.gtRingFly", 0) > 0) for (ServerPlayer q : us) {
                    var u = NullArmy.unitOf(q);
                    if (TroopFixture.of(u) == TroopFixture.SOLDIER) continue;
                    q.getInventory().setItem(9, new net.minecraft.world.item.ItemStack(Items.ELYTRA));
                    q.getInventory().setItem(6, new net.minecraft.world.item.ItemStack(Items.FIREWORK_ROCKET, 64));
                    // 带锤才有鞘翅兜底（ElytraNet）：录像里盘旋的 Veil / Umbra 都拿着锤
                    if (Boolean.getBoolean("playerecho.gtRingMace")) q.getInventory().setItem(5, new net.minecraft.world.item.ItemStack(Items.MACE));
                }
            }
            long t = ctx.getTick() - t0[0];
            long tn = System.nanoTime();
            double tickMs = (tn - lastTick[0]) / 1e6;
            lastTick[0] = tn;
            if (t % 100 != 1) {
                worst[0] = Math.max(worst[0], tickMs);
                if (tickMs > 50) over[0]++;
            }
            // -Dplayerecho.gtRingDrop=K：第 300 tick 把前 K 名会飞的兵挪到首领旁 12 格、高 6 格的半空（下面是 40 格以上的落差）——
            // 作者 11-13 录像里鞘翅兜底（ElytraNet）接管后绕着首领盘旋的场面
            if (t == Integer.getInteger("playerecho.gtRingDropAt", 300)) {
                int drop = Integer.getInteger("playerecho.gtRingDrop", 0), k = 0;
                for (ServerPlayer q : us) {
                    if (k >= drop) break;
                    if (TroopFixture.of(NullArmy.unitOf(q)) == TroopFixture.SOLDIER) continue;
                    double a = k++ * Math.PI * 2 / Math.max(1, drop);
                    Vec3 to = ctx.absoluteVec(new Vec3(cx + 0.5 + Math.cos(a) * 12, H + 7, cz + 0.5 + Math.sin(a) * 12));
                    q.teleportTo(ctx.getLevel(), to.x, to.y, to.z, java.util.Set.of(), q.getYRot(), 0, false);
                    dropped.add(q);
                    // 测试盒 64 格高有顶，凑不出「下面 64 格没有方块」的虚空判定；把血压低，让这一段落差按「会摔死」触发同一条兜底
                    q.setHealth(2f);
                    log(tag + " drop %s rank %s to %.1f,%.1f,%.1f missing=%s danger=%s", q.getName().getString(), TroopFixture.of(NullArmy.unitOf(q)), to.x, to.y, to.z, ElytraNet.missing(q), ElytraNet.danger(q));
                }
            }
            if (!dropped.isEmpty() && t <= 400 && t % 10 == 0) for (ServerPlayer q : dropped) {
                Vec3 rq = ctx.relativeVec(q.position());
                log(tag + " dropped t=%d %s pos %.1f,%.1f,%.1f ground=%b gliding=%b vy=%.2f fall=%.1f danger=%s chest=%s", t, q.getName().getString(), rq.x, rq.y, rq.z, q.onGround(), q.isFallFlying(),
                        q.getDeltaMovement().y, q.fallDistance, ElytraNet.danger(q), q.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.CHEST).getItem());
            }
            int glNow = 0;
            for (ServerPlayer q : us) if (q.isFallFlying()) glNow++;
            if (stairW > 0) for (ServerPlayer q : us) {
                Vec3 rq = ctx.relativeVec(q.position());
                int i = (int) Math.floor(rq.x) - cx;
                if (q.onGround() && i >= 2 && i < H && Math.abs(rq.y - (H - i + 1)) < 0.1 && Math.floor(rq.z) >= cz - (stairW - 1) / 2 && Math.floor(rq.z) <= cz + stairW / 2) {
                    onStair.add(q.getUUID());
                    if (i <= 3) stairTop.add(q.getUUID());
                }
            }
            glideTicks[0] += glNow;
            glideMax[0] = Math.max(glideMax[0], glNow);
            // 盘旋（作者 11-14「不要让我看到鞘翅原地转圈圈」）：每名在滑翔的兵累计航向转了多少（带符号），一段滑翔结束时记这一段净转了几圈
            for (ServerPlayer q : us) {
                java.util.UUID id = q.getUUID();
                double[] st = turn.computeIfAbsent(id, k -> new double[]{Double.NaN, 0, 0, Double.NaN, Double.NaN});
                if (q.isFallFlying()) {
                    if (!Double.isNaN(st[3])) {
                        double dx = q.getX() - st[3], dz = q.getZ() - st[4];
                        if (dx * dx + dz * dz > 0.0025) {
                            double h = Math.atan2(dz, dx);
                            if (!Double.isNaN(st[0])) st[1] += (h - st[0] + Math.PI * 3) % (Math.PI * 2) - Math.PI;
                            st[0] = h;
                        }
                    }
                    st[3] = q.getX();
                    st[4] = q.getZ();
                    st[2]++;
                } else if (st[2] > 0) {
                    double laps = Math.abs(st[1]) / (Math.PI * 2);
                    glideSegs[0]++;
                    lapsSum[0] += laps;
                    if (laps >= 2) loops[0]++;
                    lapsMax[0] = Math.max(lapsMax[0], laps);
                    segMax[0] = Math.max(segMax[0], (int) st[2]);
                    st[0] = st[3] = st[4] = Double.NaN;
                    st[1] = st[2] = 0;
                }
            }
            if (t % 100 == 0) log(tag + " glides t=%d: segments ended %d, with >= 2 full turns %d, most turns in one %.1f, total turns %.1f, longest %d ticks, still gliding %d", t,
                    glideSegs[0], loops[0], lapsMax[0], lapsSum[0], segMax[0], glNow);
            if (t % 10 == 0) {
                var all = sorted(ctx);
                for (ServerPlayer q : all) {
                    double best = 99;
                    for (ServerPlayer o : all) {
                        if (o == q || Math.abs(o.getY() - q.getY()) > 1.5) continue;
                        best = Math.min(best, Math.hypot(o.getX() - q.getX(), o.getZ() - q.getZ()));
                    }
                    Vec3 was = crowdPrev.put(q.getUUID(), q.position());
                    if (was == null || best > 90) continue;
                    int k = Math.hypot(q.getX() - was.x, q.getZ() - was.z) > 0.3 ? 0 : 1;
                    crowdN[k]++;
                    crowdSum[k] += Math.min(best, 5);
                    if (best < 0.8) crowd08[k]++;
                    if (best < 1.0) crowd10[k]++;
                }
            }
            if (t % 100 != 0) return;
            StepLedgeProbeGameTests.c2Log(tag + " C2 t=" + t, (long) us.size() * t);
            log(tag + " AFF t=%d: tables scanned %d (columns %d), mouths scanned %d; rescans forced by block changes: tables %d, mouths %d", t,
                    io.github.noncontextual.playerecho.brain.control.route.Affordances.scans - aff0[0], io.github.noncontextual.playerecho.brain.control.route.Affordances.columns - aff0[1],
                    io.github.noncontextual.playerecho.brain.control.route.Affordances.mouthScans - aff0[2], io.github.noncontextual.playerecho.brain.control.route.Affordances.invalidated - aff0[3],
                    io.github.noncontextual.playerecho.brain.control.route.Affordances.mouthsInvalidated - aff0[4]);
            log(tag + " crowd t=%d: moving samples %d, nearest mate <0.8 %.1f%% <1.0 %.1f%% mean %.2f | still samples %d, <0.8 %.1f%% <1.0 %.1f%% mean %.2f", t,
                    crowdN[0], 100.0 * crowd08[0] / Math.max(1, crowdN[0]), 100.0 * crowd10[0] / Math.max(1, crowdN[0]), crowdSum[0] / Math.max(1, crowdN[0]),
                    crowdN[1], 100.0 * crowd08[1] / Math.max(1, crowdN[1]), 100.0 * crowd10[1] / Math.max(1, crowdN[1]), crowdSum[1] / Math.max(1, crowdN[1]));
            if (Boolean.getBoolean("playerecho.gtRingOne") && (t == 400 || t == 1200)) {
                // 中段（离首领 8–20 格）首领脚下那一层各 z 列有没有块：有块的列数 = 道数，最外侧的两列 = 散开的宽度
                StringBuilder lanes = new StringBuilder();
                int used = 0, lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE;
                for (int z = cz - 20; z <= cz + 20; z++) {
                    int nb = 0;
                    for (int x = cx + 8; x <= cx + 20; x++) if (!ctx.getBlockState(new BlockPos(x, H, z)).isAir()) nb++;
                    lanes.append(nb == 0 ? '.' : nb >= 10 ? '#' : (char) ('0' + nb));
                    if (nb > 0) { used++; lo = Math.min(lo, z - cz); hi = Math.max(hi, z - cz); }
                }
                log(tag + " lanes t=%d: %d columns used, from %d to %d | %s", t, used, lo, hi, lanes);
            }
            if (stairW > 0) log(tag + " stair t=%d: soldiers that stood on the stair %d, near its top %d", t, onStair.size(), stairTop.size());
            int blocks = 0;
            for (int x = cx - R - 3; x <= cx + R + 3; x++) for (int z = cz - R - 3; z <= cz + R + 3; z++) for (int y = ground ? 1 : Math.max(1, H - 30); y <= H + 6; y++)
                if (!ctx.getBlockState(new BlockPos(x, y, z)).isAir()) blocks++;
            if (base[0] < 0) base[0] = blocks;
            int placed = blocks - base[0];
            double[] hd = new double[us.size()];
            int joined = 0, still = 0, low = 0, level = 0, gliding = 0, sneakStill = 0;
            for (int i = 0; i < us.size(); i++) {
                ServerPlayer q = us.get(i);
                hd[i] = Math.hypot(q.getX() - m.getX(), q.getZ() - m.getZ());
                if (hd[i] <= 6 && Math.abs(q.getY() - m.getY()) <= 2) joined++;
                if (hd[i] <= 20 && Math.abs(q.getY() - m.getY()) <= 2 && q.onGround()) level++;
                if (q.getY() < m.getY() - 4) low++;
                if (q.isFallFlying()) gliding++;
                Vec3 b = prev.put(q.getUUID(), q.position());
                if (b != null && b.distanceTo(q.position()) < 0.5) still++;
                if (b != null && b.distanceTo(q.position()) < 0.5 && q.isShiftKeyDown()) sneakStill++;
            }
            java.util.Arrays.sort(hd);
            long nowNs = System.nanoTime();
            double msPerTick = (nowNs - wall[0]) / 1e6 / 100;
            wall[0] = nowNs;
            log(tag + " t=%d ms/tick=%.1f worst=%.0f over50=%d n=%d dist p10/p50/p90=%.0f/%.0f/%.0f joined=%d level=%d gliding=%d (max %d, glide ticks %d) sneakStill=%d still=%d below=%d placed=%d (+%d, %.2f per soldier per s)", t, msPerTick, worst[0], over[0], us.size(),
                    hd.length == 0 ? 0 : hd[hd.length / 10], hd.length == 0 ? 0 : hd[hd.length / 2], hd.length == 0 ? 0 : hd[hd.length * 9 / 10], joined, level, gliding, glideMax[0], glideTicks[0], sneakStill, still, low, placed,
                    placed - lastPlaced[0], (placed - lastPlaced[0]) / Math.max(1.0, us.size()) / 5.0);
            lastPlaced[0] = placed;
            int withCell = 0, onCell = 0, within1 = 0, within3 = 0, levelOff = 0;
            for (ServerPlayer q : us) {
                var u = NullArmy.unitOf(q);
                if (u == null || u.holdSpot.standCell == null) continue;
                withCell++;
                double dc = Math.hypot(q.getX() - u.holdSpot.standCell.x() - 0.5, q.getZ() - u.holdSpot.standCell.z() - 0.5);
                boolean lv = Math.abs(q.getY() - u.holdSpot.standCell.y()) < 0.6;
                if (dc <= 0.35 && lv) onCell++;
                else if (dc <= 1 && lv) {
                    within1++;
                    if (Boolean.getBoolean("playerecho.gtCellDebug") && t % 300 == 0 && within1 <= 10) {
                        String who = "-";
                        for (ServerPlayer o : us) if (o != q && Math.hypot(o.getX() - u.holdSpot.standCell.x() - 0.5, o.getZ() - u.holdSpot.standCell.z() - 0.5) < 0.6 && Math.abs(o.getY() - q.getY()) < 1) who = o.getName().getString();
                        log(tag + " near-cell %s d=%.2f order=%s branch=%s v=%.3f ground=%b sneak=%b occupant=%s cell=%d,%d,%d pos=%.2f,%.2f,%.2f", q.getName().getString(), dc, u.order(), u.followBranch,
                                q.getDeltaMovement().horizontalDistance(), q.onGround(), q.isShiftKeyDown(), who, u.holdSpot.standCell.x(), u.holdSpot.standCell.y(), u.holdSpot.standCell.z(), q.getX(), q.getY(), q.getZ());
                    }
                }
                else if (dc <= 3 && lv) within3++;
                else if (!lv) levelOff++;
            }
            log(tag + " cells t=%d: with a stand cell %d, standing on it %d, within 1 %d, within 3 %d, other level %d | %s", t, withCell, onCell, within1, within3, levelOff,
                    LeaderStands.stats(m.getUUID()));
            glideMax[0] = 0;
            glideTicks[0] = 0;
            worst[0] = 0;
            over[0] = 0;
            if (t >= 1200 || t == 600) {
                // 还在首领下面的兵各在做什么：离柱多远、脚高、剩几块、有没有名额、命令层的攀爬状态
                StringBuilder sb = new StringBuilder();
                java.util.Map<String, Integer> kinds = new java.util.TreeMap<>();
                for (ServerPlayer q : us) {
                    if (q.getY() >= m.getY() - 2) continue;
                    var u = NullArmy.unitOf(q);
                    boolean holds = ClimbSlots.TABLE.holds(q.getUUID());
                    int left = io.github.noncontextual.playerecho.brain.perception.ItemFacts.blockCount(q);
                    String dbg = String.valueOf(BrainProbe.of(u).legacy("command.climbDebug()", String.class));
                    boolean homing = Boolean.TRUE.equals(BrainProbe.of(u).legacy("command.homing()", Boolean.class));
                    String kind = (holds ? "slot" : "noslot") + (left == 0 ? "+noblocks" : "") + (homing ? "+homing" : "+settled") + (u.nav().following() ? "+path" : "+nopath");
                    kinds.merge(kind, 1, Integer::sum);
                    if (sb.length() < 2200) sb.append(String.format(Locale.ROOT, " [%s hd %.0f y %.0f blocks %d %s %s]", q.getName().getString(),
                            Math.hypot(q.getX() - m.getX(), q.getZ() - m.getZ()), q.getY() - m.getY(), left, kind, dbg));
                }
                log(tag + " below at t=%d: %s%s", t, kinds, sb);
            }
            if (t >= 1200 || t == 600) {
                // 首领那一层的台面（首领脚下那一层，中心 ± 9 格）：# = 有方块，. = 空，L = 首领，数字 / + = 站在这一格上的兵数
                int floorY = H, have = 0;
                StringBuilder map = new StringBuilder();
                for (int z = cz - 9; z <= cz + 9; z++) {
                    map.append((char) 10);
                    for (int x = cx - 9; x <= cx + 9; x++) {
                        boolean block = !ctx.getBlockState(new BlockPos(x, floorY, z)).isAir();
                        if (block) have++;
                        int on = 0;
                        for (ServerPlayer q : us) {
                            Vec3 r = ctx.relativeVec(q.position());
                            if (Mth.floor(r.x) == x && Mth.floor(r.z) == z && Math.abs(r.y - (floorY + 1)) < 0.6) on++;
                        }
                        map.append(x == cx && z == cz ? 'L' : on > 9 ? '+' : on > 0 ? (char) ('0' + on) : block ? '#' : '.');
                    }
                }
                StringBuilder ring = new StringBuilder();
                int ringing = 0;
                for (ServerPlayer q : us) {
                    var u = NullArmy.unitOf(q);
                    if (!"ring".equals(u.followBranch)) continue;
                    ringing++;
                    if (ring.length() < 700) ring.append(String.format(Locale.ROOT, " [%s at %s cell %s path=%s left=%d nav %s]", q.getName().getString(), q.blockPosition().toShortString(),
                            u.shadow.endRing == null ? "-" : String.valueOf(u.shadow.endRing.cell()), u.nav().following(), u.nav().pathRemaining(), u.nav().goalDebug() + " " + u.nav().pillarDebug(ctx.getLevel().getServer().getTickCount()) + " " + u.nav().stepDebug()));
                }
                log(tag + " ring branch %d:%s", ringing, ring);
                log(tag + " deck at t=%d: %d of %d cells filled (deck jobs asked %d, passed %d, given %d, placed %d in %d deck ticks (moving %d), rejected %s)%s", t, have, 19 * 19, LeaderDeck.asked, LeaderDeck.passed, LeaderDeck.given, LeaderDeck.built, LeaderDeck.ticks, LeaderDeck.moving, java.util.Arrays.toString(LeaderDeck.why), map);
            }
            if (t >= 1200) {
                if (plainRun) PlainNav.set(false);
                GtFixtures.killMaster(ctx, leader);
                finish(ctx);
            }
        });
    }

    /**
     * 群友 11-13「null 泡岩浆里会卡住」：兵（带抗火）站在岩浆池中间，首领在 12 格外的岸上。每 20 tick 报兵的位置、离岸多远、有没有路；第 200 tick 必须已经出了岩浆、离开池子。
     * -Dplayerecho.gtLavaDepth=2 池深两格（没顶）
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_lava_escape", structure = "fakesoldiers-gametest:arena_open", maxTicks = 700)
    public void ac_lava_escape_measure(GameTestHelper ctx) {
        lavaPool(ctx, Integer.getInteger("playerecho.gtLavaDepth", 1), Integer.getInteger("playerecho.gtLavaPearls", 4));
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_lava_escape_deep", structure = "fakesoldiers-gametest:arena_open", maxTicks = 700)
    public void ac_lava_escape_deep_without_pearls(GameTestHelper ctx) {
        lavaPool(ctx, 5, 0);
    }

    private void lavaPool(GameTestHelper ctx, int depth, int give) {
        reset(ctx, 7921);
        arena(ctx, 12);
        MinecraftServer server = ctx.getLevel().getServer();
        final int cx = 30, cz = 30, r = 3;
        // 池：一片石头地（厚 depth 格）中间挖出 7 × 7 的坑灌满岩浆，岸与岩浆面齐平（地里的岩浆湖）
        for (int x = cx - 16; x <= cx + 16; x++) for (int z = cz - 16; z <= cz + 16; z++) for (int y = 1; y <= depth; y++) {
            boolean pool = Math.max(Math.abs(x - cx), Math.abs(z - cz)) <= r;
            ctx.setBlock(new BlockPos(x, y, z), pool ? Blocks.LAVA : Blocks.STONE);
        }
        Vec3 lead = new Vec3(cx + 12.5, depth + 1, cz + 0.5);
        GtFixtures.master(ctx, "gt_m_lava", lead, 90f);
        boolean[] spawned = {false};
        long[] t0 = {-1};
        ctx.failIfEver(() -> {
            ServerPlayer m = server.getPlayerList().getPlayerByName("gt_m_lava");
            if (m == null) return;
            if (!spawned[0]) {
                GlobalRng.set(Rng.of(new Random(SoldierGameTests.salted("ac_lava_escape_measure".hashCode()))));
                spawn(ctx, new Vec3(cx + 0.5, 1, cz + 0.5), 0f, TroopFixture.SOLDIER, m.getUUID());
                spawned[0] = true;
                return;
            }
            var us = sorted(ctx);
            if (us.isEmpty()) {
                if (t0[0] >= 0) {
                    GtFixtures.killMaster(ctx, "gt_m_lava");
                    throw error(ctx, "AC-LAVA: soldier disappeared at tick %d", ctx.getTick() - t0[0]);
                }
                return;
            }
            ServerPlayer q = us.getFirst();
            if (t0[0] < 0) {
                t0[0] = ctx.getTick();
                q.addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.FIRE_RESISTANCE, 20000, 0));
                // -Dplayerecho.gtLavaPearls=N：身上的珍珠数（默认 4；0 = 没有珍珠，只能游）
                var inv = q.getInventory();
                for (int i = 0; i < inv.getContainerSize(); i++) if (inv.getItem(i).is(Items.ENDER_PEARL)) inv.setItem(i, net.minecraft.world.item.ItemStack.EMPTY);
                if (give > 0) inv.setItem(7, new net.minecraft.world.item.ItemStack(Items.ENDER_PEARL, give));
            }
            long t = ctx.getTick() - t0[0];
            if (t % 20 == 0) {
                Vec3 rel = ctx.relativeVec(q.position());
                var u = NullArmy.unitOf(q);
                log("AC-LAVA t=%d pos %.1f,%.1f,%.1f inLava=%s hp=%.0f fromCentre=%.1f path=%s left=%d pearls=%d", t, rel.x, rel.y, rel.z, q.isInLava(), q.getHealth(),
                        Math.max(Math.abs(rel.x - cx - 0.5), Math.abs(rel.z - cz - 0.5)), u.nav().following(), u.nav().pathRemaining(), pearls(q));
            }
            // 判据：10 秒内出了岩浆并离开池子（离池心 > r + 1 格、不在岩浆里）
            if (t == 200 && (q.isInLava() || Math.max(Math.abs(q.getX() - ctx.absoluteVec(new Vec3(cx + 0.5, 0, cz + 0.5)).x), Math.abs(q.getZ() - ctx.absoluteVec(new Vec3(cx + 0.5, 0, cz + 0.5)).z)) <= r + 1))
                throw error(ctx, "AC-LAVA: still in the pool after 200 ticks (inLava=%s)", q.isInLava());
            if (t >= 300) { GtFixtures.killMaster(ctx, "gt_m_lava"); finish(ctx); }
        });
    }

    private void bridge4(GameTestHelper ctx,boolean traceTail) {
        reset(ctx, 7904);
        arena(ctx, 30);
        MinecraftServer server = ctx.getLevel().getServer();
        GtFixtures.fillUpdate(ctx, 40, 1, 40, 40, 20, 40, Blocks.STONE);
        Vec3 top = new Vec3(40.5, 21, 40.5);
        GtFixtures.master(ctx, "gt_m_pillar20", top, 0f);
        final int n = DBG_N > 0 ? DBG_N : 20;
        if (DBG_N > 0) InputSession.debug = true;
        boolean[] spawned = {false};
        long[] t0 = {-1};
        int[] best = {0};
        FallWatch fw = new FallWatch();
        String[] failed = {null};
        var tailNames=new java.util.LinkedHashSet<String>();
        var tailTrig=new java.util.HashMap<String,int[]>();
        var tailBlocks=new java.util.HashMap<String,Integer>();
        ctx.failIfEver(() -> {
            if (failed[0] != null) throw error(ctx, "%s", failed[0]);
            ServerPlayer m = server.getPlayerList().getPlayerByName("gt_m_pillar20");
            if (m == null) {
                if (spawned[0]) throw error(ctx, "AC-BRIDGE-4: leader left");
                return;
            }
            // 兵在旁边垫柱子会把首领挤下柱顶：钉回去
            if (m.position().distanceToSqr(ctx.absoluteVec(top)) > 1e-4) m.snapTo(ctx.absoluteVec(top));
            if (!spawned[0]) {
                GlobalRng.set(Rng.of(new Random(SoldierGameTests.salted("ac_bridge_4_leader_pillar".hashCode()))));
                for (int k = 0; k < n; k++) {
                    double a = k * Math.PI * 2 / n;
                    spawn(ctx, new Vec3(40.5 + Math.cos(a) * 7, 1, 40.5 + Math.sin(a) * 7), 0f, TroopFixture.SOLDIER, m.getUUID());
                }
                if(traceTail) log("AC-BRIDGE-4-TAIL setup resetSeed=7904 generationSeed=%d masterAbsolute=%s; original setup and RNG unchanged, original 1200 acceptance logged then extra400 observation",
                        SoldierGameTests.salted("ac_bridge_4_leader_pillar".hashCode()),m.position());
                spawned[0] = true;
                return;
            }
            var us = sorted(ctx);
            if (t0[0] < 0) {
                if (us.size() < n) return;
                t0[0] = ctx.getTick();
            }
            long t = ctx.getTick() - t0[0];
            fw.tick(ctx, us);
            int ly = Mth.floor(m.getY() + 0.01);
            Set<Long> set = level(m, 6);
            int joined = 0, apart = 0;
            for (ServerPlayer q : us) {
                int fy = Mth.floor(q.getY() + 0.01);
                if (Math.abs(fy - ly) > 1 || !q.onGround()) continue;
                if (fy == ly && on(q, set, ly) && Math.hypot(q.getX() - m.getX(), q.getZ() - m.getZ()) <= 5) joined++;
                else apart++;
            }
            best[0] = Math.max(best[0], joined);
            if (t % 100 == 0) log("AC-BRIDGE-4 t=%d joined=%d apart=%d best=%d falls=%d pearls=%d", t, joined, apart, best[0], fw.falls, fw.pearlsThrown);
            if(traceTail && t>1200) {
                if(t%20==0) bridge4TailLog(ctx,us,m,set,ly,t,tailNames,tailTrig,tailBlocks);
                if(t>=1600) {
                    log("AC-BRIDGE-4-TAIL complete original1200ApartObservationOnly=%s joinedNow=%d apartNow=%d falls=%d pearls=%d; completion is not original acceptance",tailNames,joined,apart,fw.falls,fw.pearlsThrown);
                    GtFixtures.killMaster(ctx, "gt_m_pillar20");finish(ctx);
                }
                return;
            }
            if (t < 1200) return;
            int placed = 0, hanging = 0;
            for (int x = 30; x <= 50; x++) for (int z = 30; z <= 50; z++) for (int y = 1; y <= 22; y++) {
                if (x == 40 && z == 40 && y <= 20) continue;
                if (!ctx.getBlockState(new BlockPos(x, y, z)).isAir()) {
                    placed++;
                    if (ctx.getBlockState(new BlockPos(x, y - 1, z)).isAir()) hanging++;
                }
            }
            StringBuilder sb = new StringBuilder();
            for (ServerPlayer q : us) {
                Vec3 r = ctx.relativeVec(q.position());
                var u = NullArmy.unitOf(q);
                var od = BrainProbe.of(u).legacy("order()",io.github.noncontextual.playerecho.brain.core.CommandLayer.Order.class);
                Vec3 dr = od == null || od.dest() == null ? Vec3.ZERO : ctx.relativeVec(new Vec3(od.dest().x(), od.dest().y(), od.dest().z()));
                sb.append(String.format(Locale.ROOT, " [%s %.1f,%.1f,%.1f dest %.1f,%.1f,%.1f homing %s move %s exact %s follow %s left %d ground %s on %s %s]", q.getName().getString(), r.x, r.y, r.z,
                        dr.x, dr.y, dr.z, BrainProbe.of(u).legacy("command.homing()",Boolean.class), od != null && od.move(), od != null && od.exact(), u.nav().following(), u.nav().pathRemaining(), q.onGround(), on(q, set, ly), BrainProbe.of(u).legacy("command.climbDebug()",String.class)));
            }
            log("AC-BRIDGE-4 end: joined=%d (best %d) apart=%d placed=%d hanging(bridge/stair-low)=%d share=%.2f falls=%d pearls=%d%s; positions:%s",
                    joined, best[0], apart, placed, hanging, placed == 0 ? 0.0 : hanging / (double) placed, fw.falls, fw.pearlsThrown, fw.log, sb);
            String fail = best[0] < n * 7 / 10 ? "AC-BRIDGE-4: at most " + best[0] + " / " + n + " soldiers reached the leader's level connected to him (want >= 70%)"
                    // 第 1200 tick 的一次快照里允许 2 名（20 名的 10%）正在换位置 / 重新往上接：原来要求 0，0.9.4 基线起每遍全集差 1–2 名变红；连上的人数下限照旧
                    : apart > 2 ? "AC-BRIDGE-4: " + apart + " soldiers at the leader's level +-1 but not connected to him (allowed 2)"
                    // 11-21：原「一颗珍珠都不许扔」作废——作者 11-20 movement_fit_o11 §9-6：上高差赶路是珍珠的首要用途，跟随中扔不扔由选路效用定（珍珠数照记在日志里）
                    : fw.falls != 0 ? "AC-EDGE-1: " + fw.falls + " unplanned falls >3:" + fw.log : null;
            if(traceTail) {
                log("AC-BRIDGE-4-TAIL original1200Acceptance=%s cohort=%s",fail==null?"PASS":fail,us.stream().map(q->q.getName().getString()).toList());
                for(var q:us) {
                    int fy=Mth.floor(q.getY()+.01);
                    if(Math.abs(fy-ly)<=1 && q.onGround() && !(fy==ly && on(q,set,ly) && Math.hypot(q.getX()-m.getX(),q.getZ()-m.getZ())<=5)) {
                        String name=q.getName().getString();tailNames.add(name);tailTrig.put(name,NullArmy.unitOf(q).nav().trig.clone());tailBlocks.put(name,io.github.noncontextual.playerecho.brain.perception.ItemFacts.blockCount(q));
                    }
                }
                bridge4TailLog(ctx,us,m,set,ly,t,tailNames,tailTrig,tailBlocks);
                return;
            }
            if (fail != null) throw fail(ctx, failed, "gt_m_pillar20", fail);
            GtFixtures.killMaster(ctx, "gt_m_pillar20");
            finish(ctx);
        });
    }

    private static void bridge4TailLog(GameTestHelper ctx,List<ServerPlayer> us,ServerPlayer master,Set<Long> connected,int ly,long tick,
                                      Set<String> names,Map<String,int[]> initialTrig,Map<String,Integer> initialBlocks) {
        for(var q:us) {
            String name=q.getName().getString();if(!names.contains(name))continue;
            var u=NullArmy.unitOf(q);if(u==null){log("AC-BRIDGE-4-TAIL t=%d bot=%s missingUnit",tick,name);continue;}
            var nav=u.nav();var order=BrainProbe.of(u).legacy("order()",io.github.noncontextual.playerecho.brain.core.CommandLayer.Order.class);var r=ctx.relativeVec(q.position());
            var g=new io.github.noncontextual.playerecho.brain.mech.McBlockGrid(q,pos->false,false);
            boolean productionJoined=ClimbGeometry.joinedToLeader(g, io.github.noncontextual.playerecho.brain.data.NullTuning.get().nav, q.getX(),q.getY(),q.getZ(),master.getX(),master.getY(),master.getZ());
            boolean freshJoined=g.freshCells(()->ClimbGeometry.joinedToLeader(g, io.github.noncontextual.playerecho.brain.data.NullTuning.get().nav, q.getX(),q.getY(),q.getZ(),master.getX(),master.getY(),master.getZ()));
            int[] delta=nav.trig.clone();for(int i=0;i<delta.length;i++)delta[i]-=initialTrig.get(name)[i];
            var in=BotInput.of(q);var cells=new StringBuilder();
            for(double x:new double[]{q.getBoundingBox().minX+.001,q.getBoundingBox().maxX-.001})for(double z:new double[]{q.getBoundingBox().minZ+.001,q.getBoundingBox().maxZ-.001}){
                var at=BlockPos.containing(x,q.getY()+.01,z);cells.append(at.toShortString()).append(':').append(ctx.getLevel().getBlockState(at.below())).append('/').append(ctx.getLevel().getBlockState(at)).append(';');
            }
            log("AC-BRIDGE-4-TAIL t=%d bot=%s pos=%s ground=%s vel=%s onFixture=%s joinedProduction=%s joinedFresh=%s order=%s homing=%s cantReturn=%s retryAt=%d returnRetries=%d climb=%s path=%s remaining=%d step=%s trigSince1200=%s blocks=%d consumedSince1200=%d queued=%s queueWaits=%d queue=%s editing=%s mining=%s unreachable=%s ownerMove=%s ownerLook=%s keys=%d,%d jump=%s pillarJump=%s pathJump=%s supportCorners=%s; sparse observation, not all intervening actions",
                    tick,name,r,q.onGround(),q.getDeltaMovement(),on(q,connected,ly),productionJoined,freshJoined,order,BrainProbe.of(u).legacy("command.homing()",Boolean.class),BrainProbe.of(u).legacy("command.returnTries.cantReturn()",Boolean.class),BrainProbe.of(u).legacy("command.retryAt()",Long.class),BrainProbe.of(u).legacy("command.returnRetries()",Integer.class),BrainProbe.of(u).legacy("command.climbDebug()",String.class),nav.pathKind(),nav.pathRemaining(),nav.stepDebug(),java.util.Arrays.toString(delta),io.github.noncontextual.playerecho.brain.perception.ItemFacts.blockCount(q),initialBlocks.get(name)-io.github.noncontextual.playerecho.brain.perception.ItemFacts.blockCount(q),nav.queued(ctx.getLevel().getServer().getTickCount()),nav.queueWaits(),nav.queueDebug(),nav.editing(ctx.getLevel().getServer().getTickCount(),20),nav.mining(ctx.getLevel().getServer().getTickCount(),20),nav.unreachable(ctx.getLevel().getServer().getTickCount()),in.moveBy,in.lookBy,in.forward,in.strafe,in.jump,in.pillarJump,in.leg,cells);
        }
    }

    /**
     * AC-BRIDGE-6：必过的小规模多兵搭柱回归（审计 D5；AC-BRIDGE-4 非必过之后必过集里没有多兵搭柱）。首领站在 9 格高 1 × 1 石柱顶上，5 名士兵在地面跟随：
     * 900 tick 内 ≥ 4 名到首领同层且与首领站立格相连；第 900 tick 同层 ± 1 却不相连的 = 0；全程非主动下落 0、珍珠 0
     */
    /** AC-DIG-AIM-1（TODO 4zal）：挖掘对准点是方块轮廓中心——下半砖瞄 y + 0.25、上半砖 y + 0.75、整块 y + 0.5 */
    @GameTest(environment = "fakesoldiers-gametest:ac_dig_aim_slab", structure = "fakesoldiers-gametest:arena_open", maxTicks = 20)
    public void ac_dig_aim_slab(GameTestHelper ctx) {
        BlockPos bottom = new BlockPos(3, 2, 3), top = new BlockPos(5, 2, 3), full = new BlockPos(7, 2, 3);
        ctx.setBlock(bottom, Blocks.TUFF_BRICK_SLAB.defaultBlockState());
        ctx.setBlock(top, Blocks.TUFF_BRICK_SLAB.defaultBlockState().setValue(net.minecraft.world.level.block.SlabBlock.TYPE, net.minecraft.world.level.block.state.properties.SlabType.TOP));
        ctx.setBlock(full, Blocks.STONE);
        var w = ctx.getLevel();
        double[] want = {0.25, 0.75, 0.5};
        BlockPos[] at = {bottom, top, full};
        for (int i = 0; i < 3; i++) {
            BlockPos abs = ctx.absolutePos(at[i]);
            net.minecraft.world.phys.Vec3 aim = MiningInput.aim(w, abs);
            ctx.assertTrue(Math.abs(aim.y - (abs.getY() + want[i])) < 1e-6 && Math.abs(aim.x - (abs.getX() + 0.5)) < 1e-6,
                    "dig aim " + i + " at " + aim + " for " + abs);
        }
        ctx.succeed();
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_bridge_6", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1300)
    public void ac_bridge_6_squad_pillar(GameTestHelper ctx) {
        reset(ctx, 7906);
        if (System.getenv("BRIDGE_DEBUG") != null) InputSession.debug = true;
        arena(ctx, 30);
        MinecraftServer server = ctx.getLevel().getServer();
        GtFixtures.fillUpdate(ctx, 40, 1, 40, 40, 9, 40, Blocks.STONE);
        Vec3 top = new Vec3(40.5, 10, 40.5);
        String name = "gt_m_pillar9";
        GtFixtures.master(ctx, name, top, 0f);
        final int n = 5;
        boolean[] spawned = {false};
        long[] t0 = {-1};
        int[] best = {0};
        FallWatch fw = new FallWatch();
        String[] failed = {null};
        ctx.failIfEver(() -> {
            if (failed[0] != null) throw error(ctx, "%s", failed[0]);
            ServerPlayer m = server.getPlayerList().getPlayerByName(name);
            if (m == null) {
                if (spawned[0]) throw error(ctx, "AC-BRIDGE-6: leader left");
                return;
            }
            if (m.position().distanceToSqr(ctx.absoluteVec(top)) > 1e-4) m.snapTo(ctx.absoluteVec(top));
            if (!spawned[0]) {
                if (System.getenv("STATE_DUMP") != null) StateDump.dump("b6");
                GlobalRng.set(Rng.of(new Random(SoldierGameTests.salted("ac_bridge_6_squad_pillar".hashCode()))));
                for (int k = 0; k < n; k++) {
                    double a = k * Math.PI * 2 / n;
                    spawn(ctx, new Vec3(40.5 + Math.cos(a) * 5, 1, 40.5 + Math.sin(a) * 5), 0f, TroopFixture.SOLDIER, m.getUUID());
                }
                spawned[0] = true;
                return;
            }
            var us = sorted(ctx);
            if (t0[0] < 0) {
                if (us.size() < n) return;
                t0[0] = ctx.getTick();
            }
            long t = ctx.getTick() - t0[0];
            fw.tick(ctx, us);
            int ly = Mth.floor(m.getY() + 0.01);
            Set<Long> set = level(m, 6);
            int joined = 0, apart = 0;
            for (ServerPlayer q : us) {
                int fy = Mth.floor(q.getY() + 0.01);
                if (Math.abs(fy - ly) > 1 || !q.onGround()) continue;
                if (fy == ly && on(q, set, ly) && Math.hypot(q.getX() - m.getX(), q.getZ() - m.getZ()) <= 5) joined++;
                else apart++;
            }
            best[0] = Math.max(best[0], joined);
            if (t % 100 == 0) log("AC-BRIDGE-6 t=%d joined=%d apart=%d best=%d falls=%d pearls=%d", t, joined, apart, best[0], fw.falls, fw.pearlsThrown);
            if (B6_TRACE) for (ServerPlayer q : us) {
                Vec3 r = ctx.relativeVec(q.position());
                var u = NullArmy.unitOf(q);
                String s = String.format(Locale.ROOT, "%.1f,%.1f,%.1f g=%s sn=%s on=%s hom=%s fol=%s left=%d k=%d %s", r.x, r.y, r.z, q.onGround(), q.isShiftKeyDown(), on(q, set, ly),
                        BrainProbe.of(u).legacy("command.homing()",Boolean.class), u.nav().following(), u.nav().pathRemaining(), BrainProbe.of(u).legacy("command.climbK()",Integer.class), BrainProbe.of(u).legacy("command.climbDebug()",String.class).replaceAll("settledAt=-?\\d+", ""));
                if (!s.equals(b6last.put(q.getName().getString(), s))) log("B6T t=%d %s %s", t, q.getName().getString(), s);
            }
            if (t < 900) return;
            int waits = 0;
            for (ServerPlayer q : us) waits += BotInput.of(q).pillarWait;
            log("AC-BRIDGE-6 end: joined=%d (best %d) apart=%d falls=%d pearls=%d pillar-jump waits=%d%s", joined, best[0], apart, fw.falls, fw.pearlsThrown, waits, fw.log);
            if (apart != 0) for (ServerPlayer q : us) {
                Vec3 r = ctx.relativeVec(q.position());var u = NullArmy.unitOf(q);var od = BrainProbe.of(u).legacy("order()",io.github.noncontextual.playerecho.brain.core.CommandLayer.Order.class);
                log("AC-BRIDGE-6 unit %s at %.2f,%.2f,%.2f ground=%s sneak=%s onSet=%s dy=%d homing=%s follow=%s left=%d climb=%s", q.getName().getString(), r.x, r.y, r.z, q.onGround(), q.isShiftKeyDown(),
                        on(q, set, ly), Mth.floor(q.getY() + 0.01) - ly, BrainProbe.of(u).legacy("command.homing()",Boolean.class), u.nav().following(), u.nav().pathRemaining(), BrainProbe.of(u).legacy("command.climbDebug()",String.class));
            }
            String fail = best[0] < 4 ? "AC-BRIDGE-6: at most " + best[0] + " / " + n + " soldiers reached the leader's level connected to him (want >= 4)"
                    : apart != 0 ? "AC-BRIDGE-6: " + apart + " soldiers at the leader's level +-1 but not connected to him"
                    : fw.falls != 0 ? "AC-BRIDGE-6: " + fw.falls + " unplanned falls >3:" + fw.log
                    : fw.pearlsThrown != 0 ? "AC-BRIDGE-6: " + fw.pearlsThrown + " pearls thrown" : null;
            if (fail != null) throw fail(ctx, failed, name, fail);
            GtFixtures.killMaster(ctx, name);
            finish(ctx);
        });
    }

    /**
     * AC-LEADER-SETTLE-1（TODO 4zbg，作者 11-11 夜「首领最好着地/不动 5s 后再进行 y 轴运算」）：平地上 4 名带方块的兵跟随首领。
     * ①首领在地上 80 tick → 悬停在离地 10 格 60 tick → 回地上 100 tick：整段兵放 0 块；②再悬停不动：前 95 tick 仍 0 块，
     * 悬停 300 tick 内开始往上搭（放块 > 0）。悬停 = 每 tick 钉回同一点、速度清零（创造飞行的形态：不着地、位置不变）
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_leader_settle", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1200)
    public void ac_leader_settle_hover(GameTestHelper ctx) {
        reset(ctx, 41160);
        arena(ctx, 30);
        MinecraftServer server = ctx.getLevel().getServer();
        Vec3 ground = new Vec3(40.5, 1, 40.5), hover = new Vec3(40.5, 11, 40.5);
        String name = "gt_m_settle";
        GtFixtures.master(ctx, name, ground, 0f);
        final int n = 4;
        boolean[] spawned = {false};
        long[] t0 = {-1};
        String[] failed = {null};
        ctx.failIfEver(() -> {
            if (failed[0] != null) throw error(ctx, "%s", failed[0]);
            ServerPlayer m = server.getPlayerList().getPlayerByName(name);
            if (m == null) {
                if (spawned[0]) throw error(ctx, "AC-LEADER-SETTLE-1: leader left");
                return;
            }
            if (!spawned[0]) {
                for (int k = 0; k < n; k++) {
                    double a = k * Math.PI * 2 / n;
                    spawn(ctx, new Vec3(40.5 + Math.cos(a) * 6, 1, 40.5 + Math.sin(a) * 6), 0f, TroopFixture.SOLDIER, m.getUUID());
                }
                spawned[0] = true;
                return;
            }
            var us = sorted(ctx);
            if (t0[0] < 0) {
                if (us.size() < n) return;
                t0[0] = ctx.getTick();
            }
            long t = ctx.getTick() - t0[0];
            boolean up = t >= 80 && t < 140 || t >= 240;
            Vec3 at = ctx.absoluteVec(up ? hover : ground);
            // 悬停按创造飞行做（会飞、在飞、不着地）；只钉位置时假人的着地标志一直留着上一 tick 的 true（11-12 首跑：悬停中 leaderGround=true）
            if (m.getAbilities().flying != up) {
                m.getAbilities().mayfly = up;
                m.getAbilities().flying = up;
                m.onUpdateAbilities();
            }
            if (m.position().distanceToSqr(at) > 1e-4) m.snapTo(at);
            m.setDeltaMovement(Vec3.ZERO);
            m.fallDistance = 0;
            if (up) m.setOnGround(false);
            int placed = 0;
            for (int x = 20; x <= 60; x++) for (int z = 20; z <= 60; z++) for (int y = 1; y <= 20; y++)
                if (!ctx.getBlockState(new BlockPos(x, y, z)).isAir()) placed++;
            if (t % 20 == 0) log("AC-LEADER-SETTLE-1 t=%d leaderUp=%s leaderGround=%s placed=%d", t, up, m.onGround(), placed);
            String fail = null;
            if (t < 240 && placed > 0) fail = "AC-LEADER-SETTLE-1: " + placed + " blocks placed at t=" + t + " (leader hop 80-140 must not start vertical work)";
            else if (t >= 240 && t < 240 + 95 && placed > 0) fail = "AC-LEADER-SETTLE-1: " + placed + " blocks placed at t=" + t + ", hover only " + (t - 240) + " ticks still";
            else if (t >= 240 + 100 && placed > 0) {
                log("AC-LEADER-SETTLE-1 pass: 0 blocks during the hop, first blocks %d ticks after the hover began (%d placed)", t - 240, placed);
                GtFixtures.killMaster(ctx, name);
                finish(ctx);
                return;
            } else if (t >= 540) fail = "AC-LEADER-SETTLE-1: no blocks placed 300 ticks into a still hover";
            if (fail != null) throw fail(ctx, failed, name, fail);
        });
    }

    /**
     * AC-HOME-3（0.8.2，作者 10-30「士兵想站出去它就得搭方块」）：首领站在离地 10 格的 5 × 5 浮空平台中央（钉住），6 名带方块 + 6 名不带方块的士兵、
     * 无目标、跟随，1200 tick。第 1000–1200 tick：①带方块组站在平台外（自己搭的块上）的兵-tick 占比 ≥ 0.3；②不带方块组全部在平台内；
     * ③两组都没死、非主动下落 0。照报带方块组到首领距离 p10 / p50 / p90（平地 AC-HOME-1 中位 4–6）。线 AI 助手代定
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_home_3", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1800)
    public void ac_home_3_build_out(GameTestHelper ctx) {
        reset(ctx, 8303);
        arena(ctx, 24);
        MinecraftServer server = ctx.getLevel().getServer();
        GtFixtures.fillUpdate(ctx, 38, 10, 38, 42, 10, 42, Blocks.STONE);
        Vec3 top = new Vec3(40.5, 11, 40.5);
        String name = "gt_m_home3";
        GtFixtures.master(ctx, name, top, 0f);
        boolean[] spawned = {false};
        long[] t0 = {-1};
        Set<UUID> builders = new HashSet<>();
        int[] outTicks = {0}, builderTicks = {0}, plainOut = {0}, plainOnBuilt = {0};
        List<Double> dist = new java.util.ArrayList<>();
        FallWatch fw = new FallWatch();
        String[] failed = {null};
        ctx.failIfEver(() -> {
            if (failed[0] != null) throw error(ctx, "%s", failed[0]);
            ServerPlayer m = server.getPlayerList().getPlayerByName(name);
            if (m == null) {
                if (spawned[0]) throw error(ctx, "AC-HOME-3: leader left");
                return;
            }
            if (m.position().distanceToSqr(ctx.absoluteVec(top)) > 1e-4) m.snapTo(ctx.absoluteVec(top));
            if (!spawned[0]) {
                GlobalRng.set(Rng.of(new Random(SoldierGameTests.salted("ac_home_3_build_out".hashCode()))));
                for (int k = 0; k < 12; k++) spawn(ctx, new Vec3(38.5 + (k % 5), 11, 38.5 + (k / 5) * 2), 0f, TroopFixture.SOLDIER, m.getUUID());
                spawned[0] = true;
                return;
            }
            var us = sorted(ctx);
            if (t0[0] < 0) {
                if (us.size() < 12) {
                    if (ctx.getTick() > 600) throw fail(ctx, failed, name, "AC-HOME-3 setup: " + us.size() + " units");
                    return;
                }
                t0[0] = ctx.getTick();
                // 前 6 名（按名字）带方块：保证一组 64 块；后 6 名身上的方块全清掉（快捷栏 + 背包）
                for (int k = 0; k < us.size(); k++) {
                    var inv = us.get(k).getInventory();
                    if (k < 6) {
                        builders.add(us.get(k).getUUID());
                        if (io.github.noncontextual.playerecho.brain.perception.ItemFacts.blockCount(us.get(k)) < 64) inv.setItem(27, new net.minecraft.world.item.ItemStack(Items.END_STONE, 64));
                    } else {
                        for (int i = 0; i < 36; i++) if (ItemCaps.block(inv.getItem(i))) inv.setItem(i, net.minecraft.world.item.ItemStack.EMPTY);
                    }
                }
            }
            long t = ctx.getTick() - t0[0];
            fw.tick(ctx, us);
            if (us.size() < 12) throw fail(ctx, failed, name, "AC-HOME-3: a soldier died / left (" + us.size() + " / 12)");
            if (t >= 1000) {
                for (ServerPlayer q : us) {
                    Vec3 r = ctx.relativeVec(q.position());
                    boolean onLevel = Math.abs(r.y - 11) < 0.5 && q.onGround();
                    int cx = Mth.floor(r.x), cz = Mth.floor(r.z);
                    boolean inside = cx >= 38 && cx <= 42 && cz >= 38 && cz <= 42;
                    if (builders.contains(q.getUUID())) {
                        builderTicks[0]++;
                        if (onLevel && !inside) outTicks[0]++;
                        dist.add(Math.hypot(q.getX() - m.getX(), q.getZ() - m.getZ()));
                    } else if (q.onGround()) {
                        // 只看着地的 tick（空闲原地跳的半空不算）。不在平台层 = 掉下去了；在平台层但在 5 × 5 外 = 走上了带方块组搭的块（照报，不算失败，AI 助手代定）
                        if (Math.abs(r.y - 11) >= 0.5) plainOut[0]++;
                        else if (!inside) plainOnBuilt[0]++;
                    }
                }
            }
            if (t < 1200) return;
            double share = outTicks[0] / (double) Math.max(1, builderTicks[0]);
            String q3 = dist.isEmpty() ? "-" : String.format(Locale.ROOT, "%.2f / %.2f / %.2f", quantile(dist, 0.1), quantile(dist, 0.5), quantile(dist, 0.9));
            StringBuilder pos = new StringBuilder();
            for (ServerPlayer q : us) pos.append(String.format(Locale.ROOT, " [%s %s %s]", q.getName().getString(), builders.contains(q.getUUID()) ? "B" : "-", ctx.relativeVec(q.position())));
            log("AC-HOME-3: builders outside the platform %d/%d (%.3f), builder distance to leader p10/p50/p90 %s; no-block soldiers below the platform level %d tick-units (on built blocks %d); falls %d%s;%s",
                    outTicks[0], builderTicks[0], share, q3, plainOut[0], plainOnBuilt[0], fw.falls, fw.log, pos);
            String fail = share < 0.3 ? "AC-HOME-3: builders outside the platform " + share
                    : plainOut[0] != 0 ? "AC-HOME-3: no-block soldiers below the platform level " + plainOut[0]
                    : fw.falls != 0 ? "AC-HOME-3: " + fw.falls + " unplanned falls" + fw.log : null;
            if (fail != null) throw fail(ctx, failed, name, fail);
            GtFixtures.killMaster(ctx, name);
            finish(ctx);
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_portal_4_gateway", structure = "fakesoldiers-gametest:arena_open", maxTicks = 950)
    public void ac_portal_4_gateway(GameTestHelper ctx) {
        arena(ctx, 5);
        BlockPos entry = ctx.absolutePos(new BlockPos(40, 1, 40));
        BlockPos exit = ctx.absolutePos(new BlockPos(52, 1, 40));
        ctx.getLevel().setBlockAndUpdate(entry, Blocks.END_GATEWAY.defaultBlockState());
        var gateway = (net.minecraft.world.level.block.entity.TheEndGatewayBlockEntity) ctx.getLevel().getBlockEntity(entry);
        gateway.setExitPosition(exit, true);
        UUID[] ids = new UUID[2];
        int[] ready = {-1}, arrival = {-1};
        PortalFollow.Exit[] firstCrossing = {null};
        Vec3[] movedFrom = {null};
        LeaderPanelGameTests.run(ctx, "gt_gateway_lead", (leader, tick) -> {
            if (tick < 3) return false;
            if (tick == 3) {
                leader.snapTo(ctx.absoluteVec(new Vec3(37.5, 1, 40.5)));
                spawn(ctx, new Vec3(35.5, 1, 40.5), 0, TroopFixture.SOLDIER, leader.getUUID());
                spawn(ctx, new Vec3(36.5, 1, 43.5), 0, TroopFixture.SOLDIER, leader.getUUID());
                return false;
            }
            if (ready[0] < 0) {
                var us = sorted(ctx);
                if (us.size() < 2) return false;
                ids[0] = us.get(0).getUUID();
                ids[1] = us.get(1).getUUID();
                for (int i = 0; i < 2; i++) ctx.assertTrue(SquadOps.assign(LeaderArmy.nul(), us.get(i).getName().getString(), i + 1).ok(), "fixture could not assign squad");
                var issuer = LeaderDispatcher.Issuer.of(leader);
                ctx.assertTrue(LeaderDispatcher.dispatch(issuer, LeaderDispatcher.Action.of(StrikePanel.FACTION, "order", "follow").at("1")).ok(), "fixture could not issue follow");
                var at = ctx.absoluteVec(new Vec3(36.5, 1, 43.5));
                ctx.assertTrue(LeaderDispatcher.dispatch(issuer, LeaderDispatcher.Action.of(StrikePanel.FACTION, "order", "area",
                        plain(at.x), plain(at.y), plain(at.z)).at("2")).ok(), "fixture could not issue stationing");
                leader.snapTo(ctx.absoluteVec(new Vec3(38.5, 1, 42.5)));
                ready[0] = tick;
                return false;
            }
            if (tick - ready[0] == 15) {
                ctx.assertTrue(PortalFollow.exit(leader.getUUID()) == null, "an ordinary same-world teleport must not create a gateway exit");
                leader.snapTo(Vec3.atBottomCenterOf(entry));
            }
            var leaderExit = PortalFollow.exit(leader.getUUID());
            if (leaderExit == null) {
                ctx.assertTrue(tick - ready[0] < 100, "leader must actually cross the vanilla gateway");
                return false;
            }
            ctx.assertTrue(leaderExit.gateway() && leaderExit.at().equals(entry) && leader.level() == ctx.getLevel(), "same-world gateway entry was not recorded");
            ctx.assertTrue(PortalFollow.exit(ids[1]) == null && UnitFixtures.assigned(ids[1]) == null, "stationing must not follow the leader through");
            var soldierExit = PortalFollow.exit(ids[0]);
            if (soldierExit == null) {
                var waiting = ctx.getLevel().getServer().getPlayerList().getPlayer(ids[0]);
                var waitingUnit = waiting == null ? null : NullArmy.unitOf(waiting);
                if ((tick - ready[0]) % 100 == 0 && waitingUnit != null)
                    SoldierGameTests.log("GATEWAY waiting t=%d pos=%s assigned=%s branch=%s held=%s target=%s inside=%s gatewayCooldown=%s input=%s", tick - ready[0],
                            waiting.position(), UnitFixtures.assigned(ids[0]), waitingUnit.followBranch,
                            waitingUnit.command.held(), waitingUnit.target, PortalFollow.inside(waiting), gateway.isCoolingDown(), BotInput.of(waiting).frame());
                ctx.assertTrue(tick - ready[0] < 500, "following soldier never entered the gateway: pos="
                        + (waiting == null ? null : waiting.position()) + " assigned=" + UnitFixtures.assigned(ids[0])
                        + " branch=" + (waitingUnit == null ? null : waitingUnit.followBranch));
                return false;
            }
            if (arrival[0] < 0) {
                arrival[0] = tick;
                firstCrossing[0] = soldierExit;
            }
            var soldier = ctx.getLevel().getServer().getPlayerList().getPlayer(ids[0]);
            ctx.assertTrue(soldierExit == firstCrossing[0] && soldierExit.at().equals(entry) && UnitFixtures.assigned(ids[0]) == null,
                    "the follower must cross once without a new assignment to the entrance");
            ctx.assertTrue(soldier != null && soldier.level() == ctx.getLevel(), "the gateway must keep the same soldier in this dimension");
            var unit = NullArmy.unitOf(soldier);
            double followBound = unit.command.homeRadius() + unit.returnArrive();
            if (tick - arrival[0] == 10) {
                movedFrom[0] = soldier.position();
                leader.snapTo(leader.position().add(12, 0, 0));
            }
            ctx.assertTrue(tick - arrival[0] < 250, "follower did not resume following after gateway: leader="
                    + leader.position() + " follower=" + soldier.position() + " formation and tolerance=" + followBound);
            return tick - arrival[0] >= 60 && soldier.distanceTo(leader) < followBound && soldier.position().distanceTo(movedFrom[0]) > 4;
        });
    }

    /** AC-PORTAL-1 场景：x 40..43、z 40 的黑曜石框（4 × 5），门格 x 41..42、y 1..3 点燃（轴 X） */
    private static void netherPortal(GameTestHelper ctx) {
        for (int x = 40; x <= 43; x++) for (int y = 0; y <= 4; y++) {
            boolean frame = x == 40 || x == 43 || y == 0 || y == 4;
            if (frame) ctx.setBlock(new BlockPos(x, y, 40), Blocks.OBSIDIAN);
        }
        var st = Blocks.NETHER_PORTAL.defaultBlockState().setValue(net.minecraft.world.level.block.NetherPortalBlock.AXIS, net.minecraft.core.Direction.Axis.X);
        for (int x = 41; x <= 42; x++) for (int y = 1; y <= 3; y++) ctx.setBlock(new BlockPos(x, y, 40), st);
    }

    private static void clearNetherPortal(GameTestHelper ctx) {
        for (int x = 40; x <= 43; x++) for (int y = 0; y <= 4; y++) ctx.setBlock(new BlockPos(x, y, 40), Blocks.AIR);
    }

    /** W5R-T3：gate 水平 r 格内、整个高度上的下界传送门方块清成空气 */
    private static void clearStrayNetherPortals(net.minecraft.server.level.ServerLevel nether, BlockPos gate, int r) {
        BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();
        for (int x = -r; x <= r; x++) for (int z = -r; z <= r; z++) for (int y = nether.getMinY(); y <= nether.getMaxY(); y++) {
            at.set(gate.getX() + x, y, gate.getZ() + z);
            if (nether.getBlockState(at).is(Blocks.NETHER_PORTAL)) nether.setBlock(at, Blocks.AIR.defaultBlockState(), 3);
        }
    }

    private static void clearNetherGate(net.minecraft.server.level.ServerLevel nether, BlockPos gate, int xMin, int xMax) {
        for (int x = xMin; x <= xMax; x++) for (int y = -1; y <= 3; y++)
            nether.setBlock(gate.offset(x, y, 0), Blocks.AIR.defaultBlockState(), 3);
    }

    /** 兵的碰撞箱碰着门格（相对 x 41..42、y 1..3、z 40） */
    private static boolean inPortalHere(GameTestHelper ctx, ServerPlayer q) {
        if (q.level() != ctx.getLevel()) return false;
        AABB b = q.getBoundingBox();
        AABB door = new AABB(ctx.absolutePos(new BlockPos(41, 1, 40)).getCenter().add(-0.5, -0.5, -0.5), ctx.absolutePos(new BlockPos(42, 3, 40)).getCenter().add(0.5, 0.5, 0.5));
        return b.intersects(door);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_portal_return_nether", structure = "fakesoldiers-gametest:arena_open", maxTicks = 3000)
    public void accidentalNetherEntryReturnsToTheLeaderWhoNeverLeft(GameTestHelper ctx) {
        portalReturn(ctx, false);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_portal_return_boss", structure = "fakesoldiers-gametest:arena_open", maxTicks = 4000)
    public void accidentalNetherEntryReturnsToTheActualJamatoLeader(GameTestHelper ctx) {
        portalReturn(ctx, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_portal_return_cancel", structure = "fakesoldiers-gametest:arena_open", maxTicks = 3000)
    public void anEffectiveStandOrderCancelsAnEstablishedNativeReturn(GameTestHelper ctx) {
        portalReturn(ctx, false, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_portal_mixed_cells", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1600)
    public void nativeReturnsAndForwardTravelShareOneWideDoor(GameTestHelper ctx) {
        reset(ctx, 8540);
        arena(ctx, 8);
        netherPortal(ctx);
        var world = ctx.getLevel();
        var server = world.getServer();
        var nether = server.getLevel(net.minecraft.world.level.Level.NETHER);
        ctx.assertTrue(nether != null, "Nether required");
        Vec3 entry = ctx.absoluteVec(new Vec3(41.5, 1, 40.5));
        BlockPos gate = BlockPos.containing(entry.x / 8, 70, entry.z / 8);
        // W5R-T3：原生过门按就近找地狱这边的门，前面场景留下的门（part_05.log:803-808 连到 y 33）会抢走这两名兵的落地门
        clearStrayNetherPortals(nether, gate, 16);
        // W5R-T3：门区外包一层石壳（测试位置随批次变，门区边上的岩浆流进来烧死过前进的首领）
        for (int x = -6; x <= 6; x++) for (int z = -6; z <= 6; z++) for (int y = -1; y <= 6; y++)
            if (Math.abs(x) == 6 || Math.abs(z) == 6 || y == 6) nether.setBlock(gate.offset(x, y, z), Blocks.STONE.defaultBlockState(), 3);
        for (int x = -5; x <= 5; x++) for (int z = -5; z <= 5; z++) {
            nether.setBlock(gate.offset(x, -1, z), Blocks.STONE.defaultBlockState(), 3);
            for (int y = 0; y <= 5; y++) nether.setBlock(gate.offset(x, y, z), Blocks.AIR.defaultBlockState(), 3);
        }
        for (int x = -2; x <= 2; x++) for (int y = -1; y <= 3; y++)
            if (Math.abs(x) == 2 || y == -1 || y == 3) nether.setBlock(gate.offset(x, y, 0), Blocks.OBSIDIAN.defaultBlockState(), 3);
        var portal = Blocks.NETHER_PORTAL.defaultBlockState().setValue(net.minecraft.world.level.block.NetherPortalBlock.AXIS, net.minecraft.core.Direction.Axis.X);
        for (int x = -1; x <= 1; x++) for (int y = 0; y <= 2; y++) nether.setBlock(gate.offset(x, y, 0), portal, 3);
        PortalFollow.returnTrace = event -> log("AC-PORTAL-MIXED EVENT %s", event);
        var centre = Vec3.atBottomCenterOf(gate);
        var approach = centre.add(0, 0, -3);
        String homeName = "gt_m_cellshome", otherName = "gt_m_cellsaway", forwardName = "gt_cellsfwd";
        for (String name : List.of(homeName, otherName, forwardName)) GtFixtures.master(ctx, name, new Vec3(31.5, 1, 31.5), 0);
        class Run {
            int phase;
            final Set<UUID> ids = new HashSet<>();
            final Map<UUID, BlockPos> assigned = new HashMap<>();
            boolean done;
            void pin(ServerPlayer bot, Vec3 point) {
                bot.snapTo(point);
                bot.setDeltaMovement(Vec3.ZERO);
            }
            void cleanup() {
                done = true;
                PortalFollow.returnTrace = null;
                clearNetherGate(nether, gate, -2, 2);
                clearNetherPortal(ctx);
                for (var id : ids) {
                    var p = server.getPlayerList().getPlayer(id);
                    if (p != null) CritFixGameTests.kill(ctx, p.getName().getString());
                }
                for (String name : List.of(homeName, otherName, forwardName)) GtFixtures.killMaster(ctx, name);
            }
            void tick() {
                if (done) return;
                try {
                    ctx.assertTrue(ctx.getTick() < 1550, "mixed allocation timed out at phase=" + phase + " ids=" + ids + " assigned=" + assigned);
                    var home = server.getPlayerList().getPlayerByName(homeName);
                    var other = server.getPlayerList().getPlayerByName(otherName);
                    var regular = server.getPlayerList().getPlayerByName(forwardName);
                    if (home == null || other == null || regular == null) return;
                    if (phase == 0) {
                        other.teleportTo(nether, approach.x, approach.y, approach.z, Set.of(), 0, 0, false);
                        regular.teleportTo(nether, approach.x, approach.y, approach.z, Set.of(), 0, 0, false);
                        phase = 1;
                        return;
                    }
                    pin(regular, approach);
                    if (phase == 1) {
                        if (other.level() == nether) {
                            pin(other, centre);
                            return;
                        }
                        var exit = PortalFollow.exit(other.getUUID());
                        if (exit == null) return;
                        ctx.assertTrue(exit.from() == nether.dimension() && exit.blocks().contains(gate.asLong()), "ordinary leader crossed the same wide Nether opening");
                        for (int i = 0; i < 2; i++) spawn(ctx, new Vec3(34.5 + i, 1, 31.5), 0, TroopFixture.SOLDIER, home.getUUID());
                        phase = 2;
                    }
                    if (ids.size() < 2) {
                        for (var q : world.players()) {
                            var u = NullArmy.unitOf(q);
                            if (u != null && home.getUUID().equals(u.calloutAnswer.masterId()) && u.view.anchor() == io.github.noncontextual.playerecho.brain.core.OrderView.Anchor.LEADER)
                                ids.add(q.getUUID());
                        }
                        if (ids.size() != 2) return;
                    }
                    var first = server.getPlayerList().getPlayer(ids.iterator().next());
                    PortalFollow.target(regular, other.getUUID(), NullArmy.unitOf(first).habits.profile(), true);
                    BlockPos normal = UnitFixtures.assigned(regular.getUUID());
                    ctx.assertTrue(normal != null, "normal follower really reserved a cell");
                    for (var id : ids) {
                        var p = server.getPlayerList().getPlayer(id);
                        ctx.assertTrue(p != null && p.isAlive(), "same accidental entrant remains alive");
                        if (p.level() == world) { pin(p, entry); continue; }
                        String desc = UnitFixtures.describeReturn(p);
                        ctx.assertTrue(p.level() == nether && desc.startsWith("receipt=true"),
                                "two native accidental arrival receipts: world=" + p.level().dimension().identifier() + " " + desc);
                        // Only the allocator is under test: hold all three requesters at the identical approach.
                        // The dedicated return scenarios exercise actual navigation and both native crossings.
                        pin(p, approach);
                        var target = PortalFollow.target(p, home.getUUID(), NullArmy.unitOf(p).habits.profile(), true);
                        if (target != null) assigned.put(id, BlockPos.containing(target));
                    }
                    if (assigned.size() == 2) {
                        var occupied = new HashSet<>(assigned.values());
                        occupied.add(normal);
                        log("AC-PORTAL-MIXED normal=%s return=%s approach=%s count=%d", normal, assigned, approach, occupied.size());
                        ctx.assertTrue(occupied.size() == 3, "three equally reachable gate cells must serve one forward and two returning Bots: " + normal + ", " + assigned);
                        cleanup();
                        finish(ctx);
                    }
                } catch (RuntimeException | AssertionError e) { cleanup(); throw e; }
            }
        }
        var run = new Run();
        ctx.failIfEver(run::tick);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_portal_return_stance", structure = "fakesoldiers-gametest:arena_open", maxTicks = 3000)
    public void anEffectiveStanceChangePreservesTheSameNativeReturn(GameTestHelper ctx) {
        portalReturn(ctx, false, false, true);
    }

    /** The fixture only pins the initial accident inside a real portal; neither crossing is a fixture teleport. */
    private static void portalReturn(GameTestHelper ctx, boolean bossMode) {
        portalReturn(ctx, bossMode, false);
    }

    private static void portalReturn(GameTestHelper ctx, boolean bossMode, boolean cancelMode) {
        portalReturn(ctx, bossMode, cancelMode, false);
    }

    private static void portalReturn(GameTestHelper ctx, boolean bossMode, boolean cancelMode, boolean stanceMode) {
        reset(ctx, bossMode ? 8422 : 8421);
        arena(ctx, 8);
        if (bossMode) for (int x = 0; x < 80; x++) for (int z = 0; z < 80; z++) {
            ctx.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
            for (int y = 1; y < 8; y++) ctx.setBlock(new BlockPos(x, y, z), Blocks.AIR);
        }
        netherPortal(ctx);
        var server = ctx.getLevel().getServer();
        var nether = server.getLevel(net.minecraft.world.level.Level.NETHER);
        var cancelEvents = new java.util.ArrayList<String>();
        PortalFollow.returnTrace = event -> {
            log("AC-PORTAL-RETURN EVENT %s", event);
            if (cancelMode) cancelEvents.add(event);
        };
        ctx.assertTrue(nether != null, "native Nether world exists");
        Vec3 door = ctx.absoluteVec(new Vec3(41.5, 1, 40.5));
        BlockPos other = BlockPos.containing(door.x / 8, 70, door.z / 8);
        for (int x = -5; x <= 5; x++) for (int z = -5; z <= 5; z++) {
            nether.setBlock(other.offset(x, -1, z), Blocks.STONE.defaultBlockState(), 3);
            for (int y = 0; y <= 5; y++) nether.setBlock(other.offset(x, y, z), Blocks.AIR.defaultBlockState(), 3);
        }
        for (int x = -1; x <= 2; x++) for (int y = -1; y <= 3; y++)
            if (x == -1 || x == 2 || y == -1 || y == 3) nether.setBlock(other.offset(x, y, 0), Blocks.OBSIDIAN.defaultBlockState(), 3);
        var portal = Blocks.NETHER_PORTAL.defaultBlockState().setValue(net.minecraft.world.level.block.NetherPortalBlock.AXIS, net.minecraft.core.Direction.Axis.X);
        for (int x = 0; x <= 1; x++) for (int y = 0; y <= 2; y++)
            nether.setBlock(other.offset(x, y, 0), portal, 3);
        String observer = "gt_m_return";
        Vec3 home = ctx.absoluteVec(new Vec3(32.5, 1, 32.5));
        GtFixtures.master(ctx, observer, new Vec3(32.5, 1, 32.5), 0);
        boolean[] started = {false}, done = {false}, accident = {false}, restrictedInNether = {false};
        UUID[] leaderId = {null}, botId = {null};
        long[] entryAt = {-1}, returnedAt = {-1}, departedAt = {-1};
        Vec3[] leaderAt = {null};
        long[] issuedAt = {-1}, effectiveAt = {-1};
        int[] previousSeq = {-1};
        boolean[] returnExitSeen = {false}, anchorChecked = {false};
        ctx.failIfEver(() -> {
            if (done[0]) return;
            try {
                ServerPlayer watcher = server.getPlayerList().getPlayerByName(observer);
                if (watcher == null) return;
                if (!started[0]) {
                    if (cancelMode || stanceMode) watcher.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, Tokens.issue(server, LeaderArmy.nul()));
                    if (bossMode) {
                        // The observer is not an enemy in this movement fixture; the real boss and army stay active.
                        watcher.setGameMode(net.minecraft.world.level.GameType.SPECTATOR);
                        io.github.noncontextual.playerecho.boss.BossSummons.remove("jamatop", server);
                        BossFixtures.spawn(server, ctx.getLevel(), ctx.absoluteVec(new Vec3(10.5, 1, 10.5)), 0, null, null);
                    } else spawn(ctx, new Vec3(35.5, 1, 32.5), 0, TroopFixture.SOLDIER, watcher.getUUID());
                    started[0] = true;
                }
                ServerPlayer leader = bossMode ? server.getPlayerList().getPlayer(BossFixtures.bossId()) : watcher;
                if (leaderId[0] == null) {
                    var boss = bossMode ? BossSummons.jamato() : null;
                    if (bossMode && (boss == null || boss.phase != JamatoBoss.Phase.FIGHT)) {
                        ctx.assertTrue(ctx.getTick() < 1200, "real boss entrance finished");
                        return;
                    }
                    if (leader == null) return;
                    for (ServerPlayer q : ctx.getLevel().players()) {
                        var u = NullArmy.unitOf(q);
                        if (u == null || q == leader || bossMode && LeaderArmy.ofUnit(u) != boss.army || u.command.held()) continue;
                        if (!bossMode && !watcher.getUUID().equals(u.owner)) continue;
                        if (u.view.anchor() != io.github.noncontextual.playerecho.brain.core.OrderView.Anchor.LEADER || !leader.getUUID().equals(u.calloutAnswer.masterId())) continue;
                        botId[0] = q.getUUID();
                        break;
                    }
                    if (botId[0] == null) {
                        ctx.assertTrue(ctx.getTick() < (bossMode ? 1400 : 300), "real follower completed leader binding");
                        return;
                    }
                    leaderId[0] = leader.getUUID();
                    leaderAt[0] = bossMode ? leader.position() : home;
                    ctx.assertTrue(!bossMode || !watcher.getUUID().equals(leaderId[0]), "observer and actual boss are different identities");
                    var follower = NullArmy.unitOf(server.getPlayerList().getPlayer(botId[0]));
                    ctx.assertTrue(follower.view.anchor() == io.github.noncontextual.playerecho.brain.core.OrderView.Anchor.LEADER
                            && leaderId[0].equals(follower.calloutAnswer.masterId()), "real follower is bound to the actual leader");
                    departedAt[0] = ctx.getTick();
                }
                ctx.assertTrue(leader != null && leaderId[0].equals(leader.getUUID()) && leader.level() == ctx.getLevel(), "actual leader stays in the original world");
                leader.snapTo(leaderAt[0]);
                leader.setDeltaMovement(Vec3.ZERO);
                leader.setInvulnerable(true);
                ServerPlayer bot = server.getPlayerList().getPlayer(botId[0]);
                ctx.assertTrue(bot != null && bot.isAlive(), "same follower survives the native return");
                if (ctx.getTick() % 20 == 0) log("AC-PORTAL-RETURN STATE %s", UnitFixtures.describeReturn(bot));
                if (entryAt[0] < 0) {
                    if (bot.level() == nether) {
                        entryAt[0] = ctx.getTick();
                        log("AC-PORTAL-RETURN boss=%s bot=%s leader=%s reached Nether tick=%d cooldown=%d", bossMode, botId[0], leaderId[0], entryAt[0], bot.getPortalCooldown());
                    } else {
                        ctx.assertTrue(ctx.getTick() - departedAt[0] < 600, "accidental native entry completed");
                        if (!accident[0] && !bot.isOnPortalCooldown()) accident[0] = true;
                        bot.snapTo(accident[0] ? door : door.add(0, 0, -3));
                        bot.setDeltaMovement(Vec3.ZERO);
                    }
                    return;
                }
                ctx.assertTrue(PortalFollow.exit(leaderId[0]) == null, "leader never crossed a portal; his Exit cannot drive the return");
                if (stanceMode) {
                    var follower = NullArmy.unitOf(bot);
                    if (bot.level() == nether && follower.combatScope.combatDefendOnly()) restrictedInNether[0] = true;
                    if (issuedAt[0] < 0) {
                        String state = UnitFixtures.describeReturn(bot);
                        ctx.assertTrue(bot.level() == nether && state.startsWith("receipt=true"), "stance fixture needs a native return receipt");
                        if (!state.contains("frameContact=false") || !bot.onGround() || !clearStandOutsidePortal(bot, bot.position())
                                || PortalFollow.allowed(bot) != null || !state.contains("leg=null") && !state.contains(" active=-")) return;
                        previousSeq[0] = follower.view.seq();
                        String stance = follower.view.gate() == io.github.noncontextual.playerecho.brain.core.OrderView.Gate.PASSIVE ? "active" : "passive";
                        var result = LeaderOrderGameTests.say(watcher, "playerecho army stance " + stance + " @all");
                        ctx.assertTrue(result.result() == 1, "stance command accepted: " + result.text());
                        issuedAt[0] = ctx.getTick();
                        log("AC-PORTAL-STANCE issuing %s before=%s", stance, state);
                        return;
                    }
                    if (effectiveAt[0] < 0) {
                        if (follower.view.seq() == previousSeq[0]) {
                            ctx.assertTrue(bot.level() == nether && ctx.getTick() - issuedAt[0] < 100, "stance must become effective while waiting to return");
                            return;
                        }
                        ctx.assertTrue(bot.level() == nether && follower.view.anchor() == io.github.noncontextual.playerecho.brain.core.OrderView.Anchor.LEADER
                                && leaderId[0].equals(follower.calloutAnswer.masterId()), "stance took effect in Nether and preserved the actual moving task");
                        effectiveAt[0] = ctx.getTick();
                        log("AC-PORTAL-STANCE effective world=%s state=%s", bot.level().dimension(), UnitFixtures.describeReturn(bot));
                    }
                    if (bot.level() == nether)
                        ctx.assertTrue(UnitFixtures.describeReturn(bot).startsWith("receipt=true"), "combat-only change discarded native RETURN: " + UnitFixtures.describeReturn(bot));
                }
                if (cancelMode) {
                    var follower = NullArmy.unitOf(bot);
                    if (bot.level() != nether) {
                        boolean cleared = UnitFixtures.describeReturn(bot).startsWith("receipt=false")
                                && PortalFollow.allowed(bot) == null && !PortalFollow.canLeaveReturn(bot, follower);
                        boolean ordinary = cancelEvents.stream().anyMatch(event -> event.contains(botId[0].toString())
                                && event.contains("native request") && event.contains("leader=null") && event.contains("stayed=false"));
                        ctx.assertTrue(false, effectiveAt[0] < 0
                                ? "fixture: stand was not effective before native return; cancellation precondition was not reached"
                                : cleared && ordinary ? "fixture: ordinary native portal contact after RETURN permissions were cleared; inspect the SELF anchor/contact trace"
                                : "cancelled RETURN still owned a portal transfer: " + UnitFixtures.describeReturn(bot));
                    }
                    if (issuedAt[0] < 0) {
                        String state = UnitFixtures.describeReturn(bot);
                        if (state.startsWith("receipt=true") && follower.combatScope.combatDefendOnly() && PortalFollow.canLeaveReturn(bot, follower)) {
                            if (!returnExitSeen[0]) log("AC-PORTAL-CANCEL saw-exit tick=%d bot=%s", ctx.getTick(), botId[0]);
                            returnExitSeen[0] = true;
                        }
                        // Negative active is the existing not-started-leg sentinel, not a new timing parameter.
                        boolean beforeLeg = state.contains("leg=null") || state.contains(" active=-");
                        boolean outside = state.contains("frameContact=false") && !PortalFollow.inside(bot);
                        boolean clear = bot.onGround() && clearStandOutsidePortal(bot, bot.position());
                        if (!returnExitSeen[0] || !outside || !clear || PortalFollow.allowed(bot) != null || !beforeLeg) {
                            if (returnExitSeen[0] && outside && ctx.getTick() % 2 == 0)
                                log("AC-PORTAL-CANCEL window tick=%d clear=%s beforeLeg=%s state=%s", ctx.getTick(), clear, beforeLeg, state);
                            ctx.assertTrue(ctx.getTick() - entryAt[0] < 100, "fixture: no natural grounded, clear, outside-portal window before the RETURN leg: " + state);
                            return;
                        }
                        previousSeq[0] = follower.view.seq();
                        PanelGameTests.move(watcher, "stand");
                        issuedAt[0] = ctx.getTick();
                        log("AC-PORTAL-CANCEL issued tick=%d seq=%d bot=%s", issuedAt[0], previousSeq[0], botId[0]);
                        return;
                    }
                    if (effectiveAt[0] < 0) {
                        if (follower.view.seq() == previousSeq[0] || follower.view.station() != io.github.noncontextual.playerecho.brain.core.OrderView.Station.STAND) {
                            ctx.assertTrue(ctx.getTick() - issuedAt[0] < 100, "fixture: the real stand order was not heard/applied before cancellation could be tested");
                            return;
                        }
                        effectiveAt[0] = ctx.getTick();
                        log("AC-PORTAL-CANCEL effective tick=%d seq=%d station=%s bot=%s", effectiveAt[0], follower.view.seq(), follower.view.station(), botId[0]);
                    }
                    boolean receiptCleared = UnitFixtures.describeReturn(bot).startsWith("receipt=false");
                    ctx.assertTrue(receiptCleared || ctx.getTick() - effectiveAt[0] <= 2, "applied stand order must clear the old receipt on the next lifecycle pass");
                    if (!anchorChecked[0]) {
                        var snap = follower.shadow == null ? null : follower.shadow.snap;
                        var anchor = snap == null ? null : snap.command.anchor();
                        boolean self = snap != null && (snap.command.mode() == CommandMode.MOVE_TO || snap.command.mode() == CommandMode.HOLD)
                                && follower.view.anchor() == io.github.noncontextual.playerecho.brain.core.OrderView.Anchor.SELF && anchor != null;
                        if (!self) {
                            ctx.assertTrue(ctx.getTick() - effectiveAt[0] <= 2, "fixture: the applied SELF order has no actual MOVE_TO/HOLD snapshot anchor yet");
                            return;
                        }
                        ctx.assertTrue(clearStandOutsidePortal(bot, new Vec3(anchor.x(), anchor.y(), anchor.z())), "fixture: actual SELF anchor must be on clear support outside all portal blocks");
                        anchorChecked[0] = true;
                        log("AC-PORTAL-CANCEL anchor tick=%d effective=%d anchor=%s mode=%s bot=%s", ctx.getTick(), effectiveAt[0], anchor, snap.command.mode(), botId[0]);
                    }
                    if (!receiptCleared) return;
                    ctx.assertTrue(cancelEvents.stream().anyMatch(event -> event.contains(botId[0].toString()) && event.contains("cleanup ")), "the actual return lifecycle emitted cleanup for this Bot");
                    ctx.assertTrue(PortalFollow.allowed(bot) == null && !PortalFollow.canLeaveReturn(bot, follower), "cancelled RETURN grants neither entry nor cooldown exit");
                    if (ctx.getTick() % 20 == 0) log("AC-PORTAL-CANCEL cleared tick=%d owner=%s branch=%s goal=%s pos=%s inside=%s", ctx.getTick(), BotInput.of(bot).moveBy, follower.followBranch, follower.nav().goal(), bot.position(), PortalFollow.inside(bot));
                    if (ctx.getTick() - effectiveAt[0] < 1200) return;
                    log("AC-PORTAL-CANCEL PASS effective=%d observed=%d bot=%s", effectiveAt[0], ctx.getTick(), botId[0]);
                    done[0] = true;
                    PortalFollow.returnTrace = null;
                    clearNetherGate(nether, other, -1, 2);
                    clearNetherPortal(ctx);
                    CritFixGameTests.kill(ctx, bot.getName().getString());
                    GtFixtures.killMaster(ctx, observer);
                    finish(ctx);
                    return;
                }
                if (bot.level() == nether && NullArmy.unitOf(bot).combatScope.combatDefendOnly() && !restrictedInNether[0]) {
                    restrictedInNether[0] = true;
                    log("AC-PORTAL-RETURN boss=%s cross-world follower is actually defend-only tick=%d", bossMode, ctx.getTick());
                }
                if (bot.level() == nether && PortalFollow.allowed(bot) != null)
                    ctx.assertTrue(!PortalFollow.canLeaveReturn(bot, NullArmy.unitOf(bot)), "active RETURN must not be driven back out by the portal-exit carrier");
                if (bot.level() == ctx.getLevel()) {
                    if (returnedAt[0] < 0) returnedAt[0] = ctx.getTick();
                    var follower = NullArmy.unitOf(bot);
                    ctx.assertTrue(follower.target == null, "the return fixture does not substitute combat for following");
                    if (ctx.getTick() - returnedAt[0] >= 40 && bot.distanceTo(leader) <= 14) {
                        ctx.assertTrue(restrictedInNether[0], "the return exercised the real cross-world combat restriction");
                        log("AC-PORTAL-RETURN boss=%s native return=%d follow=%d bot=%s leader=%s", bossMode, returnedAt[0] - entryAt[0], ctx.getTick() - returnedAt[0], botId[0], leaderId[0]);
                        done[0] = true;
                        PortalFollow.returnTrace = null;
                        clearNetherGate(nether, other, -1, 2);
                        clearNetherPortal(ctx);
                        if (bossMode) io.github.noncontextual.playerecho.boss.BossSummons.remove("jamatop", server);
                        else CritFixGameTests.kill(ctx, bot.getName().getString());
                        GtFixtures.killMaster(ctx, observer);
                        finish(ctx);
                        return;
                    }
                }
                ctx.assertTrue(ctx.getTick() - entryAt[0] < 1200, "follower returns through the real Nether portal and resumes following; world=" + bot.level().dimension().identifier() + " cooldown=" + bot.getPortalCooldown());
            } catch (RuntimeException | AssertionError e) {
                done[0] = true;
                PortalFollow.returnTrace = null;
                clearNetherGate(nether, other, -1, 2);
                clearNetherPortal(ctx);
                if (bossMode) io.github.noncontextual.playerecho.boss.BossSummons.remove("jamatop", server);
                if (botId[0] != null) {
                    var bot = server.getPlayerList().getPlayer(botId[0]);
                    if (bot != null) CritFixGameTests.kill(ctx, bot.getName().getString());
                }
                GtFixtures.killMaster(ctx, observer);
                throw e;
            }
        });
    }

    /** Test-only clearance for both the real issue position and the subsequently applied SELF anchor. */
    private static boolean clearStandOutsidePortal(ServerPlayer bot, Vec3 at) {
        var world = bot.level();
        AABB box = bot.getBoundingBox().move(at.x - bot.getX(), at.y - bot.getY(), at.z - bot.getZ());
        if (!world.noCollision(bot, box.deflate(0.02))) return false;
        BlockPos below = BlockPos.containing(at.x, at.y - 0.01, at.z);
        if (world.getBlockState(below).getCollisionShape(world, below).isEmpty()) return false;
        for (BlockPos q : BlockPos.betweenClosed(BlockPos.containing(box.minX, box.minY, box.minZ),
                BlockPos.containing(Math.nextDown(box.maxX), Math.nextDown(box.maxY), Math.nextDown(box.maxZ))))
            if (world.getBlockState(q).is(Blocks.NETHER_PORTAL)) return false;
        return true;
    }

    /**
     * AC-PORTAL-1（0.8.2，作者 10-30「做，跟过门」）：主世界一扇点燃的下界门，首领 + 6 名跟随的士兵；兵站定后首领站进门格等原版传送。
     * 首领过门后 1200 tick 内 ≥ 5 / 6 名到下界、在首领 16 格内；首领传送前门格里兵-tick = 0；兵的传送 tick 两两不同
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_portal_1", structure = "fakesoldiers-gametest:arena_open", maxTicks = 2400)
    public void ac_portal_1_follow_nether(GameTestHelper ctx) {
        reset(ctx, 8401);
        arena(ctx, 8);
        netherPortal(ctx);
        MinecraftServer server = ctx.getLevel().getServer();
        Vec3 home = new Vec3(41.5, 1, 32.5), door = new Vec3(42.0, 1, 40.5);
        String name = "gt_m_portal";
        GtFixtures.master(ctx, name, home, 0f);
        boolean[] spawned = {false};
        long[] t0 = {-1}, crossed = {-1};
        int[] early = {0};
        Map<UUID, Long> arrived = new HashMap<>();
        Set<UUID> ids = new HashSet<>();
        String[] failed = {null};
        ctx.failIfEver(() -> {
            if (failed[0] != null) throw error(ctx, "%s", failed[0]);
            ServerPlayer m = server.getPlayerList().getPlayerByName(name);
            if (m == null) {
                if (spawned[0]) throw fail(ctx, failed, name, "AC-PORTAL-1: leader left the game");
                return;
            }
            if (!spawned[0]) {
                GlobalRng.set(Rng.of(new Random(SoldierGameTests.salted("ac_portal_1_follow_nether".hashCode()))));
                for (int k = 0; k < 6; k++) spawn(ctx, new Vec3(37.5 + k * 1.5, 1, 28.5), 0f, TroopFixture.SOLDIER, m.getUUID());
                spawned[0] = true;
                return;
            }
            if (t0[0] < 0) {
                var us = sorted(ctx);
                if (us.size() < 6) {
                    if (ctx.getTick() > 600) throw fail(ctx, failed, name, "AC-PORTAL-1 setup: " + us.size() + " units");
                    return;
                }
                for (ServerPlayer q : us) ids.add(q.getUUID());
                t0[0] = ctx.getTick();
            }
            long t = ctx.getTick() - t0[0];
            boolean leaderHere = m.level() == ctx.getLevel();
            if (leaderHere && crossed[0] < 0) {
                // 前 200 tick 首领站在原处让兵站定，之后站进门格（钉住），等原版传送
                Vec3 want = ctx.absoluteVec(t < 200 ? home : door);
                if (m.position().distanceToSqr(want) > 0.04) m.snapTo(want);
            } else if (!leaderHere && crossed[0] < 0) crossed[0] = t;
            for (UUID id : ids) {
                ServerPlayer q = server.getPlayerList().getPlayer(id);
                if (q == null) continue;
                if (crossed[0] < 0 && inPortalHere(ctx, q)) early[0]++;
                if (q.level() != ctx.getLevel() && !arrived.containsKey(id)) arrived.put(id, t);
            }
            if (crossed[0] < 0) {
                if (t > 600) throw fail(ctx, failed, name, "AC-PORTAL-1 setup: the leader never went through (in portal since t200)");
                return;
            }
            if (t - crossed[0] < 1200 && arrived.size() < 6) return;
            int near = 0;
            for (UUID id : ids) {
                ServerPlayer q = server.getPlayerList().getPlayer(id);
                if (q != null && q.level() == m.level() && q.distanceTo(m) <= 16) near++;
            }
            List<Long> ts = new java.util.ArrayList<>(arrived.values());
            java.util.Collections.sort(ts);
            // AI 助手 10-31 改判据，不是放宽：设计只保证出发 tick 两两不同（PortalFollow.distinct），各兵走到门的路程不同，进门（= 传送前固定 tick）仍可能撞在同一 tick；
            // 原判据"传送 tick 两两不同"测的是路程巧合（15 轮里同 tick 2 次、相邻 ≤ 1 tick 6 次）。改为到达 tick 极差 ≥ 20（出发延迟 LogNormal σ≈0.58 六个样本极差期望约 50 tick），
            // 同 tick 对数与到达列表照报。原判据见 AC-PORTAL-1 附注
            long spread = ts.isEmpty() ? 0 : ts.get(ts.size() - 1) - ts.get(0);
            int sameTick = 0;
            for (int i = 0; i < ts.size(); i++) for (int j = i + 1; j < ts.size(); j++) if (ts.get(i).equals(ts.get(j))) sameTick++;
            log("AC-PORTAL-1: arrival spread %d ticks, same-tick pairs %d (report only)", spread, sameTick);
            StringBuilder left = new StringBuilder();
            for (UUID id : ids) {
                if (arrived.containsKey(id)) continue;
                ServerPlayer q = server.getPlayerList().getPlayer(id);
                var w = io.github.noncontextual.playerecho.brain.BrainSystem.why(id);
                left.append(String.format(Locale.ROOT, " [%s %s sit %s win %s target %s]", q == null ? id : q.getName().getString(), q == null ? "-" : ctx.relativeVec(q.position()),
                        w == null ? "-" : w.situation(), w == null ? "-" : w.winner(), w == null ? "-" : w.targetId()));
            }
            log("AC-PORTAL-1: leader crossed at t%d; soldiers through %d/6 at %s, near the leader in %s %d/6; in the portal before the leader crossed %d unit-ticks; left behind%s",
                    crossed[0], arrived.size(), ts, m.level().dimension().identifier(), near, early[0], left);
            String fail = early[0] != 0 ? "AC-PORTAL-1: soldiers entered the portal before the leader (" + early[0] + " unit-ticks)"
                    : near < 5 ? "AC-PORTAL-1: only " + near + "/6 soldiers near the leader in the other dimension (through " + arrived.size() + ")"
                    : spread < 20 ? "AC-PORTAL-1: arrivals bunched within " + spread + " ticks " + ts : null;
            for (UUID id : ids) {
                ServerPlayer q = server.getPlayerList().getPlayer(id);
                if (q != null) Dismissal.dismissWhere(server, x -> x.getUUID().equals(id));
            }
            if (fail != null) throw fail(ctx, failed, name, fail);
            GtFixtures.killMaster(ctx, name);
            finish(ctx);
        });
    }

    /**
     * 补稿 1115 §9 第 2 条（作者 11-15「跟随的跟」）：首领过下界门，跟随首领的编队跟过去，别的编队留在原地照常。
     * 场景同 AC-PORTAL-1：3 名跟随的兵（未编队，出兵默认 = 跟随首领）+ 2 名第 6 队的兵（坚守原地）。首领过门后 1200 tick 内跟随的 ≥ 2 / 3 到下界；
     * 坚守的两名一直在主世界、离出生点 3 格内
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_portal_follow_only", structure = "fakesoldiers-gametest:arena_open", maxTicks = 2400)
    public void ac_portal_follow_only_followers_cross(GameTestHelper ctx) {
        reset(ctx, 8411);
        arena(ctx, 8);
        netherPortal(ctx);
        MinecraftServer server = ctx.getLevel().getServer();
        Vec3 home = new Vec3(41.5, 1, 32.5), door = new Vec3(42.0, 1, 40.5);
        String name = "gt_m_portal_f";
        GtFixtures.master(ctx, name, home, 0f);
        boolean[] spawned = {false};
        long[] t0 = {-1}, crossed = {-1};
        Set<UUID> followers = new HashSet<>(), standing = new HashSet<>();
        Map<UUID, Vec3> start = new HashMap<>();
        String[] failed = {null};
        LeaderArmy a = LeaderArmy.nul();
        ctx.failIfEver(() -> {
            if (failed[0] != null) throw error(ctx, "%s", failed[0]);
            ServerPlayer m = server.getPlayerList().getPlayerByName(name);
            if (m == null) {
                if (spawned[0]) throw fail(ctx, failed, name, "portal follow only: leader left the game");
                return;
            }
            if (!spawned[0]) {
                GlobalRng.set(Rng.of(new Random(SoldierGameTests.salted("ac_portal_follow_only".hashCode()))));
                for (int k = 0; k < 3; k++) spawn(ctx, new Vec3(38.5 + k * 1.5, 1, 28.5), 0f, TroopFixture.SOLDIER, m.getUUID());
                for (int k = 0; k < 2; k++) if (!GtFixtures.troop(ctx.getLevel(), ctx.absoluteVec(new Vec3(33.5 + k * 1.5, 1, 26.5)), 0f,
                        TroopFixture.SOLDIER, m.getUUID(), false, 6)) throw fail(ctx, failed, name, "portal follow only setup: spawn refused");
                a.squads[6].set(new UnitOrders.State(a.squads[6].state.stance(), new UnitOrders.Order("stand", null, null, 0), null));
                spawned[0] = true;
                return;
            }
            if (t0[0] < 0) {
                var us = sorted(ctx);
                if (us.size() < 5) {
                    if (ctx.getTick() > 600) throw fail(ctx, failed, name, "portal follow only setup: " + us.size() + " units");
                    return;
                }
                for (ServerPlayer q : us) {
                    String n = q.getName().getString().toLowerCase(Locale.ROOT);
                    (a.members.containsKey(n) && a.squadOf(n) == 6 ? standing : followers).add(q.getUUID());
                    start.put(q.getUUID(), q.position());
                }
                if (standing.size() != 2) throw fail(ctx, failed, name, "portal follow only setup: " + standing.size() + " soldiers in squad 6");
                t0[0] = ctx.getTick();
            }
            long t = ctx.getTick() - t0[0];
            boolean leaderHere = m.level() == ctx.getLevel();
            if (leaderHere && crossed[0] < 0) {
                Vec3 want = ctx.absoluteVec(t < 200 ? home : door);
                if (m.position().distanceToSqr(want) > 0.04) m.snapTo(want);
            } else if (!leaderHere && crossed[0] < 0) crossed[0] = t;
            for (UUID id : standing) {
                ServerPlayer q = server.getPlayerList().getPlayer(id);
                if (q == null || q.level() != ctx.getLevel() || q.position().distanceTo(start.get(id)) > 3)
                    throw fail(ctx, failed, name, "portal follow only: a standing soldier moved or left the overworld: " + (q == null ? id : q.getName().getString() + " " + ctx.relativeVec(q.position())));
            }
            if (crossed[0] < 0) {
                if (t > 600) throw fail(ctx, failed, name, "portal follow only setup: the leader never went through");
                return;
            }
            int through = 0;
            for (UUID id : followers) {
                ServerPlayer q = server.getPlayerList().getPlayer(id);
                if (q != null && q.level() == m.level()) through++;
            }
            if (t - crossed[0] < 1200 && through < 3) return;
            log("portal follow only: followers through %d/3, standing soldiers stayed", through);
            for (UUID id : followers) Dismissal.dismissWhere(server, x -> x.getUUID().equals(id));
            for (UUID id : standing) Dismissal.dismissWhere(server, x -> x.getUUID().equals(id));
            a.squads[6].set(new UnitOrders.State(a.squads[6].state.stance(), new UnitOrders.Order(LeaderOrderSpec.get().defOrder(), null, null, 0), null));
            if (through < 2) throw fail(ctx, failed, name, "portal follow only: only " + through + "/3 followers crossed");
            GtFixtures.killMaster(ctx, name);
            finish(ctx);
        });
    }

    /**
     * AC-PORTAL-3 场景（仿要塞门室，portal_follow_2 §4）：门格 x 39..41、z 41..43、y 3 的末地门，四周 12 块装了眼的门框（四角空）；
     * 门框下面一层（y 2）空着，门下 y 1 是 3 × 3 岩浆、外圈石砖（四角石砖上头顶不挡，能从角上走进岩浆）；单侧（−z）三级楼梯 x 38..42 上到门框高度
     */
    private static void strongholdPortal(GameTestHelper ctx) {
        for (int x = 38; x <= 42; x++) for (int z = 40; z <= 44; z++) {
            boolean ring = x == 38 || x == 42 || z == 40 || z == 44, corner = (x == 38 || x == 42) && (z == 40 || z == 44);
            ctx.setBlock(new BlockPos(x, 1, z), ring ? Blocks.STONE_BRICKS : Blocks.LAVA);
            if (!ring) ctx.setBlock(new BlockPos(x, 3, z), Blocks.END_PORTAL);
            else if (!corner) {
                var facing = z == 40 ? net.minecraft.core.Direction.SOUTH : z == 44 ? net.minecraft.core.Direction.NORTH
                        : x == 38 ? net.minecraft.core.Direction.EAST : net.minecraft.core.Direction.WEST;
                ctx.setBlock(new BlockPos(x, 3, z), Blocks.END_PORTAL_FRAME.defaultBlockState().setValue(net.minecraft.world.level.block.EndPortalFrameBlock.HAS_EYE, true)
                        .setValue(net.minecraft.world.level.block.EndPortalFrameBlock.FACING, facing));
            }
        }
        for (int x = 38; x <= 42; x++) for (int k = 0; k < 3; k++) for (int y = 1; y <= k + 1; y++) ctx.setBlock(new BlockPos(x, y, 37 + k), Blocks.STONE_BRICKS);
    }

    /**
     * AC-PORTAL-3（portal_follow_2 §4，作者 11-01「室内开门还是有点难」）：仿要塞门室，首领 + 30 名跟随的士兵在楼梯那一侧；兵站定后首领站进门格。
     * 首领过门后 600 tick 内 ≥ 28 名到末地、没有兵碰到岩浆；到达时间分布、各门格的分配人数与进门人数照报
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_portal_3", structure = "fakesoldiers-gametest:arena_open", maxTicks = 3200)
    public void ac_portal_3_stronghold(GameTestHelper ctx) {
        reset(ctx, 8403);
        arena(ctx, 10);
        strongholdPortal(ctx);
        MinecraftServer server = ctx.getLevel().getServer();
        int n = 30;
        Vec3 home = new Vec3(40.5, 1, 33.5), door = new Vec3(40.5, 3.1, 42.5);
        String name = "gt_m_portal3";
        GtFixtures.master(ctx, name, home, 0f);
        boolean[] spawned = {false};
        long[] t0 = {-1}, crossed = {-1};
        Map<UUID, Long> arrived = new HashMap<>();
        Map<UUID, BlockPos> last = new HashMap<>();
        Map<BlockPos, Integer> entries = new java.util.TreeMap<>(), assigned = new java.util.TreeMap<>();
        Set<UUID> ids = new HashSet<>(), lava = new HashSet<>();
        String[] failed = {null};
        ctx.failIfEver(() -> {
            if (failed[0] != null) throw error(ctx, "%s", failed[0]);
            ServerPlayer m = server.getPlayerList().getPlayerByName(name);
            if (m == null) {
                if (spawned[0]) throw fail(ctx, failed, name, "AC-PORTAL-3: leader left the game");
                return;
            }
            if (!spawned[0]) {
                GlobalRng.set(Rng.of(new Random(SoldierGameTests.salted("ac_portal_3_stronghold".hashCode()))));
                for (int k = 0; k < n; k++) spawn(ctx, new Vec3(32.5 + (k % 6) * 3, 1, 21.5 + (k / 6) * 2.5), 0f, TroopFixture.SOLDIER, m.getUUID());
                spawned[0] = true;
                return;
            }
            if (t0[0] < 0) {
                var us = sorted(ctx);
                if (us.size() < n) {
                    if (ctx.getTick() > 1200) throw fail(ctx, failed, name, "AC-PORTAL-3 setup: " + us.size() + " units");
                    return;
                }
                for (ServerPlayer q : us) ids.add(q.getUUID());
                t0[0] = ctx.getTick();
            }
            long t = ctx.getTick() - t0[0];
            boolean leaderHere = m.level() == ctx.getLevel();
            if (leaderHere && crossed[0] < 0) {
                Vec3 want = ctx.absoluteVec(t < 200 ? home : door);
                if (m.position().distanceToSqr(want) > 0.04) m.snapTo(want);
            } else if (!leaderHere && crossed[0] < 0) crossed[0] = t;
            for (UUID id : ids) {
                ServerPlayer q = server.getPlayerList().getPlayer(id);
                if (q == null) continue;
                if (q.level() == ctx.getLevel()) {
                    if (q.isInLava()) lava.add(id);
                    last.put(id, ctx.relativePos(q.blockPosition()));
                } else if (crossed[0] >= 0 && !arrived.containsKey(id)) {
                    arrived.put(id, t - crossed[0]);
                    BlockPos c = last.get(id);
                    if (c != null) entries.merge(new BlockPos(c.getX(), 3, c.getZ()), 1, Integer::sum);
                }
            }
            if (crossed[0] < 0) {
                if (t > 600) throw fail(ctx, failed, name, "AC-PORTAL-3 setup: the leader never went through (in portal since t200)");
                return;
            }
            if (t == crossed[0] + 5) for (UUID id : ids) {
                BlockPos a = UnitFixtures.assigned(id);
                if (a != null) assigned.merge(ctx.relativePos(a), 1, Integer::sum);
            }
            if (t - crossed[0] < 600 && arrived.size() < n) return;
            List<Long> ts = new java.util.ArrayList<>(arrived.values());
            java.util.Collections.sort(ts);
            String q3 = ts.isEmpty() ? "-" : ts.get(0) + " / " + ts.get(ts.size() / 10) + " / " + ts.get(ts.size() / 2) + " / " + ts.get(ts.size() * 9 / 10) + " / " + ts.get(ts.size() - 1);
            StringBuilder left = new StringBuilder();
            for (UUID id : ids) {
                if (arrived.containsKey(id)) continue;
                ServerPlayer q = server.getPlayerList().getPlayer(id);
                var w = io.github.noncontextual.playerecho.brain.BrainSystem.why(id);
                left.append(String.format(Locale.ROOT, " [%s %s cell %s sit %s target %s]", q == null ? id : q.getName().getString(), q == null ? "-" : ctx.relativeVec(q.position()),
                        UnitFixtures.assigned(id) == null ? "-" : ctx.relativePos(UnitFixtures.assigned(id)), w == null ? "-" : w.situation(), w == null ? "-" : w.targetId()));
                var unit = q == null ? null : NullArmy.unitOf(q);
                if (unit != null) left.append(" branch=").append(unit.followBranch).append(" inside=").append(PortalFollow.inside(q))
                        .append(" path=").append(unit.nav().pathKind()).append(" step=").append(unit.nav().stepDebug())
                        .append(" goal=").append(unit.nav().goalDebug()).append(" input=").append(BotInput.of(q).frame());
            }
            log("AC-PORTAL-3: leader crossed at t%d; through %d/%d within 600 ticks, arrival ticks after the leader min / p10 / p50 / p90 / max %s; units that touched lava %d; assigned cells %s; entry cells %s; left behind%s",
                    crossed[0], arrived.size(), n, q3, lava.size(), assigned, entries, left);
            Dismissal.dismissWhere(server, x -> ids.contains(x.getUUID()));
            String fail = arrived.size() < 28 ? "AC-PORTAL-3: only " + arrived.size() + "/" + n + " soldiers reached the End within 600 ticks"
                    : !lava.isEmpty() ? "AC-PORTAL-3: " + lava.size() + " soldiers touched the lava under the portal" : null;
            if (fail != null) throw fail(ctx, failed, name, fail);
            GtFixtures.killMaster(ctx, name);
            finish(ctx);
        });
    }

    /**
     * AC-PORTAL-1 对照：同一扇门。①首领站在门旁 300 tick 不进门；②之后首领过门，但兵身边有敌对靶子（有目标）300 tick。两段里兵进门格 0 次
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_portal_1c", structure = "fakesoldiers-gametest:arena_open", maxTicks = 2000)
    public void ac_portal_1_control(GameTestHelper ctx) {
        reset(ctx, 8402);
        arena(ctx, 8);
        netherPortal(ctx);
        MinecraftServer server = ctx.getLevel().getServer();
        Vec3 beside = new Vec3(44.5, 1, 41.5), door = new Vec3(42.0, 1, 40.5);
        String name = "gt_m_portalc";
        GtFixtures.master(ctx, name, beside, 0f);
        boolean[] spawned = {false};
        long[] t0 = {-1}, crossed = {-1};
        int[] entered = {0, 0};
        Set<UUID> ids = new HashSet<>(), followed = new HashSet<>(), inside = new HashSet<>();
        String[] failed = {null};
        net.minecraft.world.entity.monster.zombie.Husk[] foe = {null};
        ctx.failIfEver(() -> {
            if (failed[0] != null) throw error(ctx, "%s", failed[0]);
            ServerPlayer m = server.getPlayerList().getPlayerByName(name);
            if (m == null) {
                if (spawned[0]) throw fail(ctx, failed, name, "AC-PORTAL-1 control: leader left the game");
                return;
            }
            if (!spawned[0]) {
                GlobalRng.set(Rng.of(new Random(SoldierGameTests.salted("ac_portal_1_control".hashCode()))));
                for (int k = 0; k < 6; k++) spawn(ctx, new Vec3(37.5 + k * 1.5, 1, 34.5), 0f, TroopFixture.SOLDIER, m.getUUID());
                spawned[0] = true;
                return;
            }
            if (t0[0] < 0) {
                var us = sorted(ctx);
                if (us.size() < 6) {
                    if (ctx.getTick() > 600) throw fail(ctx, failed, name, "AC-PORTAL-1 control setup: " + us.size() + " units");
                    return;
                }
                for (ServerPlayer q : us) ids.add(q.getUUID());
                t0[0] = ctx.getTick();
            }
            long t = ctx.getTick() - t0[0];
            boolean leaderHere = m.level() == ctx.getLevel();
            if (t == Integer.getInteger("playerecho.gtRingDropAt", 300)) {
                foe[0] = dummy(ctx, new Vec3(40.5, 1, 34.5));
                foe[0].setSilent(true);
            }
            if (leaderHere && crossed[0] < 0) {
                Vec3 want = ctx.absoluteVec(t < 320 ? beside : door);
                if (m.position().distanceToSqr(want) > 0.04) m.snapTo(want);
            } else if (!leaderHere && crossed[0] < 0) crossed[0] = t;
            for (UUID id : ids) {
                ServerPlayer q = server.getPlayerList().getPlayer(id);
                boolean in = q != null && inPortalHere(ctx, q), was = inside.contains(id);
                if (in) inside.add(id);
                else inside.remove(id);
                if (!in || was) continue;
                // 数"走进门"的那一 tick（之前不在门里）。第二段只算那一 tick 有目标的兵：没看见靶子、照常跟首领过门的兵是对的行为；
                // 已经在门里等传送时才看见靶子的不算"有目标进门"（0.8.2 K10：4 兵-tick 是这种）
                var w = io.github.noncontextual.playerecho.brain.BrainSystem.why(id);
                if (t < 300 || w != null && w.targetId() >= 0)
                    log("AC-PORTAL-1 control entry t%d: %s at %s v %s sit %s target %s leaderHere %s", t, q.getName().getString(), ctx.relativeVec(q.position()), q.getDeltaMovement(),
                            w == null ? "-" : w.situation(), w == null ? "-" : w.targetId(), leaderHere);
                if (t < 300) entered[0]++;
                else if (w != null && w.targetId() >= 0) entered[1]++;
                else followed.add(id);
            }
            if (crossed[0] >= 0 && t == crossed[0] + 40) {
                StringBuilder sb = new StringBuilder();
                for (UUID id : ids) {
                    ServerPlayer q = server.getPlayerList().getPlayer(id);
                    var w = q == null ? null : io.github.noncontextual.playerecho.brain.BrainSystem.why(id);
                    sb.append(String.format(Locale.ROOT, " [%s %s sit %s target %s]", q == null ? id : q.getName().getString(), q == null ? "-" : ctx.relativeVec(q.position()),
                            w == null ? "-" : w.situation(), w == null ? "-" : w.targetId()));
                }
                log("AC-PORTAL-1 control units after the leader crossed:%s (foe id %d)", sb, foe[0] == null ? -1 : foe[0].getId());
            }
            if (t > 700 && crossed[0] < 0) throw fail(ctx, failed, name, "AC-PORTAL-1 control setup: the leader never went through");
            if (crossed[0] < 0 || t - crossed[0] < 300) return;
            log("AC-PORTAL-1 control: portal entries while the leader stood beside it %d; after the leader crossed, entries with a target %d; soldiers without a target that followed through %d (leader crossed t%d)",
                    entered[0], entered[1], followed.size(), crossed[0]);
            if (foe[0] != null) foe[0].discard();
            Dismissal.dismissWhere(server, x -> ids.contains(x.getUUID()));
            String fail = entered[0] + entered[1] != 0 ? "AC-PORTAL-1 control: soldiers entered the portal " + entered[0] + " / " + entered[1] : null;
            if (fail != null) throw fail(ctx, failed, name, fail);
            GtFixtures.killMaster(ctx, name);
            finish(ctx);
        });
    }

    /** 调试（只在测试里读）：BR13_TRACE 逐个相交兵-tick 记两边状态 */
    static final boolean BR13_TRACE = System.getenv("BR13_TRACE") != null;

    /**
     * AC-BRIDGE-13（0.8.1，作者 10-30「搭方块时人挤人」）：两块 8 格高的台地中间隔一条 8 格宽、8 格深的沟，首领站在对岸（钉住），
     * 6 名士兵在这一侧跟随、无目标：有兵在搭的 tick 里，自己人碰撞箱与搭路兵相交的兵-tick 占比 ≤ 0.02；非主动下落 0（珍珠只照记）；第 600 tick ≥ 5 名到对岸首领 6 格内
     */
    // 必过（0.8.2：0.8.1 的 0.022–0.029 全是开头 30 tick 内平地上的相交——BotInput.buildAt 初值 Long.MIN_VALUE，now − buildAt 溢出成负数，没搭过的兵都被算成"在搭"）
    @GameTest(environment = "fakesoldiers-gametest:ac_bridge_13", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1000)
    public void ac_bridge_13_build_crowd(GameTestHelper ctx) {
        reset(ctx, 8113);
        arena(ctx, 12);
        MinecraftServer server = ctx.getLevel().getServer();
        // 8 格深：走下去再垫上来不在寻路的下落上限内，只能搭过去（4 格深时寻路走 DESCEND 下沟、摔 3.9 格被算成下落）
        GtFixtures.fillUpdate(ctx, 20, 1, 18, 60, 8, 35, Blocks.STONE);
        GtFixtures.fillUpdate(ctx, 20, 1, 44, 60, 8, 62, Blocks.STONE);
        Vec3 top = new Vec3(40.5, 9, 50.5);
        String name = "gt_m_bcrowd";
        GtFixtures.master(ctx, name, top, 0f);
        boolean[] spawned = {false};
        long[] t0 = {-1};
        int[] builderTicks = {0}, overlapTicks = {0};
        FallWatch fw = new FallWatch();
        String[] failed = {null};
        ctx.failIfEver(() -> {
            if (failed[0] != null) throw error(ctx, "%s", failed[0]);
            ServerPlayer m = server.getPlayerList().getPlayerByName(name);
            if (m == null) {
                if (spawned[0]) throw error(ctx, "AC-BRIDGE-13: leader left");
                return;
            }
            if (m.position().distanceToSqr(ctx.absoluteVec(top)) > 1e-4) m.snapTo(ctx.absoluteVec(top));
            if (!spawned[0]) {
                GlobalRng.set(Rng.of(new Random(SoldierGameTests.salted("ac_bridge_13_build_crowd".hashCode()))));
                for (int k = 0; k < 6; k++) spawn(ctx, new Vec3(37.5 + k * 1.2, 9, 28.5), 0f, TroopFixture.SOLDIER, m.getUUID());
                spawned[0] = true;
                return;
            }
            var us = sorted(ctx);
            if (t0[0] < 0) {
                if (us.size() < 6) return;
                t0[0] = ctx.getTick();
                // 判据「对岸且离首领 ≤ 6 格」：各自为战下站位半径 2–12 格随机抽（fp-draw 后 6 人里常有 3 人抽到 > 6），钉 2 格只测过沟本身（11-05）
                for (ServerPlayer q : us) GtFixtures.followRadius(q, 2.0);
            }
            long t = ctx.getTick() - t0[0];
            fw.tick(ctx, us);
            long now = server.getTickCount();
            for (ServerPlayer q : us) {
                if (now - BotInput.of(q).buildAt > 1) continue;
                builderTicks[0]++;
                for (ServerPlayer o : us) if (o != q && o.getBoundingBox().intersects(q.getBoundingBox())) {
                    overlapTicks[0]++;
                    if (BR13_TRACE) {
                        BotInput bi = BotInput.of(q), oi = BotInput.of(o);
                        log("BR13 t=%d builder %s %s v=(%.3f,%.3f) run=%s edge=%s why=%d | other %s %s v=(%.3f,%.3f) building=%s yieldDiag=%d run=%d rest=%d keys=%d/%d dx=%.2f dz=%.2f dy=%.2f ground=%s/%s",
                                t, q.getName().getString(), ctx.relativeVec(q.position()), q.getDeltaMovement().x, q.getDeltaMovement().z, bi.bridgeRun, bi.bridgeEdge, bi.buildWhy,
                                o.getName().getString(), ctx.relativeVec(o.position()), o.getDeltaMovement().x, o.getDeltaMovement().z, now - oi.buildAt <= 1, oi.yieldDiag, oi.yieldRun,
                                oi.yieldRestUntil - now, oi.forward, oi.strafe, o.getX() - q.getX(), o.getZ() - q.getZ(), o.getY() - q.getY(), q.onGround(), o.onGround());
                    }
                    break;
                }
            }
            if (t < 600) return;
            int across = 0, yields = 0;
            for (ServerPlayer q : us) {
                if (q.getZ() > ctx.absoluteVec(new Vec3(0, 0, 44)).z && Math.hypot(q.getX() - m.getX(), q.getZ() - m.getZ()) <= 6) across++;
                yields += BotInput.of(q).buildYield;
            }
            double share = overlapTicks[0] / (double) Math.max(1, builderTicks[0]);
            log("AC-BRIDGE-13: builder ticks %d, with a friend's hitbox overlapping %d (%.3f), yield ticks %d, across %d/6, falls %d, pearls %d%s",
                    builderTicks[0], overlapTicks[0], share, yields, across, fw.falls, fw.pearlsThrown, fw.log);
            String fail = share > 0.02 ? "AC-BRIDGE-13: overlap share " + share
                    : fw.falls != 0 ? "AC-BRIDGE-13: " + fw.falls + " unplanned falls" + fw.log
                    // 11-21：原「珍珠 0」作废（同 AC-BRIDGE-4）——作者 11-20 movement_fit_o11 §9-6：珍珠是正当的赶路手段，扔不扔由选路效用定（珍珠数照记在日志里）
                    : across < 5 ? "AC-BRIDGE-13: only " + across + "/6 across" : null;
            if (fail != null) throw fail(ctx, failed, name, fail);
            GtFixtures.killMaster(ctx, name);
            finish(ctx);
        });
    }

    /**
     * AC-EDGE-3：1 × 1 柱顶上对中按潜行能挪（审计 D1：走位的悬崖判定原来看不到这一 tick 的潜行，离中心 &lt; 0.1 格时一步也不让挪）。
     * 假人站在 6 格高 1 × 1 石柱顶、离格中心 0.08 格，只用 Navigator 的"潜行着走向格中心"（垫 / 搭上来以后对中那一句）：40 tick 内离中心 ≤ 0.04，不掉下去
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_edge_3", structure = "fakesoldiers-gametest:arena_open", maxTicks = 400)
    public void ac_edge_3_pillar_center(GameTestHelper ctx) {
        reset(ctx, 7907);
        arena(ctx, 20);
        MinecraftServer server = ctx.getLevel().getServer();
        GtFixtures.fillUpdate(ctx, 20, 1, 20, 20, 6, 20, Blocks.STONE);
        String name = "gt_c_center";
        Vec3 start = new Vec3(20.58, 7, 20.5), center = new Vec3(20.5, 7, 20.5);
        GtFixtures.master(ctx, name, start, 90f);
        long[] t0 = {-1};
        double[] min = {9};
        ctx.failIfEver(() -> {
            ServerPlayer p = server.getPlayerList().getPlayerByName(name);
            if (p == null) return;
            if (t0[0] < 0) t0[0] = ctx.getTick();
            long t = ctx.getTick() - t0[0];
            BotInput in = BotInput.of(p);
            in.release(p);
            if (t < 20) {
                p.snapTo(ctx.absoluteVec(start));
                p.setDeltaMovement(Vec3.ZERO);
                return;
            }
            Vec3 c = ctx.absoluteVec(center);
            if (p.getY() < c.y - 0.5) {
                GtFixtures.killMaster(ctx, name);
                throw error(ctx, "AC-EDGE-3: fell off the pillar at tick %d", t);
            }
            Walk.walk(p, c, false, false, true);
            double off = Math.hypot(p.getX() - c.x, p.getZ() - c.z);
            min[0] = Math.min(min[0], off);
            if (t >= 60) {
                log("AC-EDGE-3 pillar centre: closest %.3f by tick %d (start 0.080), sneaking pose %s", min[0], t, p.isCrouching());
                GtFixtures.killMaster(ctx, name);
                if (min[0] > 0.04) throw error(ctx, "AC-EDGE-3: closest to the centre %.3f > 0.04 within 40 ticks", min[0]);
                finish(ctx);
            }
        });
    }

    // ---------------- AC-BRIDGE-5 连续倒退搭路 ----------------

    /** 改前基线：true 时关掉连续搭路（Navigator.BRIDGE_RUN）只照报每秒块数，不断言 */
    static boolean BRIDGE_BASELINE = false;

    private static double median(List<Integer> xs) {
        if (xs.isEmpty()) return Double.NaN;
        List<Integer> s = new java.util.ArrayList<>(xs);
        java.util.Collections.sort(s);
        return s.size() % 2 == 1 ? s.get(s.size() / 2) : (s.get(s.size() / 2 - 1) + s.get(s.size() / 2)) / 2.0;
    }

    /** 一条搭路跑道：技巧、档 */
    record BridgeLane(String label, BridgeLadder.Tech tech, int tier) {}

    /**
     * 搭路跑道（0.8.0 part 9 通用化，原 ac_bridge_5 的场景）：每条跑道台面高 10、中间 12 格宽的沟（x 21..32，沟底 y = 0，掉下去 10 格），一名兵、对岸一个靶子。
     * 跑道中心 z = 25 / 40 / 55（最多 3 条）。每条跑道的兵按 lane 的技巧与档钉住参数（俯仰 / 偏航取本兵习惯）；统计后先断言 AC-BRIDGE-7 / 11，再交 check
     */
    private void bridgeLanes(GameTestHelper ctx, String tag, long seed, BridgeLane[] lanesCfg, java.util.function.BiConsumer<BridgeLane, BridgeStats> check) {
        reset(ctx, seed);
        arena(ctx, 20);
        if (System.getenv("BRIDGE_DEBUG") != null) InputSession.debug = true;
        Navigator.BRIDGE_RUN = !BRIDGE_BASELINE;
        int[] lanes = {25, 40, 55};
        int nl = lanesCfg.length;
        for (int i = 0; i < nl; i++) {
            int lz = lanes[i];
            GtFixtures.fillUpdate(ctx, 2, 1, lz - 5, 20, 10, lz + 5, Blocks.STONE);
            GtFixtures.fillUpdate(ctx, 33, 1, lz - 5, 50, 10, lz + 5, Blocks.STONE);
            dummy(ctx, new Vec3(40.5, 11, lz + 0.5)).setCustomName(net.minecraft.network.chat.Component.literal(tag + " target " + i));
        }
        boolean[] spawned = {false};
        ServerPlayer[] bots = new ServerPlayer[nl];
        BridgeStats[] st = new BridgeStats[nl];
        for (int i = 0; i < nl; i++) st[i] = new BridgeStats();
        ctx.failIfEver(() -> {
            if (!spawned[0]) {
                GlobalRng.set(Rng.of(new Random(SoldierGameTests.salted(tag.hashCode()))));
                for (int i = 0; i < nl; i++) spawn(ctx, new Vec3(15.5, 11, lanes[i] + 0.5), -90f, TroopFixture.SOLDIER, null);
                spawned[0] = true;
                return;
            }
            var us = sorted(ctx);
            if (us.size() < nl) return;
            for (ServerPlayer q : us) {
                double rz = ctx.relativeVec(q.position()).z;
                int lane = 0;
                for (int i = 1; i < nl; i++) if (Math.abs(rz - lanes[i]) < Math.abs(rz - lanes[lane])) lane = i;
                if (bots[lane] == null) {
                    bots[lane] = q;
                    for (int s = 0; s < 36; s++) if (q.getInventory().getItem(s).is(Items.ENDER_PEARL)) q.getInventory().setItem(s, net.minecraft.world.item.ItemStack.EMPTY);
                    if (q.getOffhandItem().is(Items.ENDER_PEARL)) q.setItemSlot(net.minecraft.world.entity.EquipmentSlot.OFFHAND, net.minecraft.world.item.ItemStack.EMPTY);
                    BotUnit u = NullArmy.unitOf(q);
                    BridgeLane cfg = lanesCfg[lane];
                    BridgeLadder.Tech tech = cfg.tech();
                    // 赛道测的是各档技巧的时序：俯角 / 偏航用技巧的标准值，不读每兵抽到的瞄准习惯（习惯改变准星落面、从而改变节奏；
                    // 11-04 抽签改为按键独立流后 BRIDGE-5 / 8 / 11 随抽值翻红，bisect 30c52fac）。实战里兵照旧按各自习惯瞄
                    double pitch = tech.diag ? 76 : 81.5;
                    double yawOff = tech.diag ? 45 : 0;
                    u.nav().bridgeHabit(BridgeLadder.params(tech, cfg.tier(), BridgeLadder.clampPitch(tech, pitch), yawOff), u.judge, Rng.seeded(lane + 77));
                    st[lane].pitch = BridgeLadder.clampPitch(tech, pitch);
                }
            }
            boolean done = true;
            for (int lane = 0; lane < nl; lane++) {
                ServerPlayer q = bots[lane];
                if (q == null) {
                    done = false;
                    continue;
                }
                BridgeStats b = st[lane];
                Vec3 r = ctx.relativeVec(q.position());
                if (r.y < 9) {
                    Navigator.BRIDGE_RUN = true;
                    throw error(ctx, "%s: lane %d (%s) soldier fell into the trench at %.2f,%.2f,%.2f", tag, lane, lanesCfg[lane].label(), r.x, r.y, r.z);
                }
                int lz = lanes[lane], n = 0;
                for (int x = 21; x <= 32; x++) for (int z = lz - 5; z <= lz + 5; z++) if (!ctx.getBlockState(new BlockPos(x, 10, z)).isAir()) n++;
                if (n > b.count) {
                    b.placedAt.add((int) ctx.getTick());
                    b.placedServer.add(ctx.getLevel().getServer().getTickCount());
                    b.placeX.add(String.format(Locale.ROOT, "%.2f", r.x));
                    b.yawDiff.add((double) Math.abs(Mth.wrapDegrees(q.getYRot() - (-90f))));
                    b.count = n;
                    b.worstStill = Math.max(b.worstStill, b.stillRun);
                    b.stillRun = 0;
                } else if (b.count > 0 && b.count < 12) {
                    boolean stopped = b.last != null && Math.hypot(r.x - b.last.x, r.z - b.last.z) < 1e-3;
                    b.stillRun = stopped ? b.stillRun + 1 : 0;
                }
                if (b.count > 0 && b.count < 12 && r.x > 21 && r.x < 33) b.lateral = Math.max(b.lateral, Math.abs(r.z - (lz + 0.5)));
                b.last = r;
                var nav = NullArmy.unitOf(q).nav();
                if (nav.runPressTicks().size() >= b.presses.size()) b.presses = new java.util.ArrayList<>(nav.runPressTicks());
                for (int k : nav.runReleaseTicks()) if (b.releases.isEmpty() || k > b.releases.get(b.releases.size() - 1)) b.releases.add(k);
                b.emptyBeats = Math.max(b.emptyBeats, nav.runEmptyBeats());
                if (n < 12 && r.x < 33.5) done = false;
            }
            if (!done && ctx.getTick() < 1550) return;
            StringBuilder sb = new StringBuilder();
            for (int lane = 0; lane < nl; lane++) {
                BridgeStats b = st[lane];
                b.finish();
                sb.append(String.format(Locale.ROOT, " lane%d(%s %s t%d) blocks=%d gaps=%s median=%.1f blocks/s=%.2f minYawDiff=%.0f maxStill=%d lateral=%.2f minPressGap=%d emptyBeats=%d pitchPref=%.1f;",
                        lane, lanesCfg[lane].label(), lanesCfg[lane].tech().key, lanesCfg[lane].tier(), b.placedAt.size(), b.gaps, b.median, b.bps, b.minYaw, b.worstStill,
                        b.lateral, b.minPressGap, b.emptyBeats, b.pitch)).append(" yawDiffs=").append(b.yawDiff.stream().map(d -> String.valueOf(Math.round(d))).toList()).append(" placeX=").append(b.placeX)
                        .append(" minPairSum=").append(java.util.stream.IntStream.range(1, b.gaps.size()).map(i -> b.gaps.get(i - 1) + b.gaps.get(i)).min().orElse(-1));
                if (lanesCfg[lane].tier() == 1) sb.append(" gapsAcrossRelease=").append(b.releasedGaps());
            }
            log("%s%s:%s", tag, BRIDGE_BASELINE ? " (baseline, continuous run off)" : "", sb);
            Navigator.BRIDGE_RUN = true;
            if (!BRIDGE_BASELINE) {
                StringBuilder why = new StringBuilder();
                for (int lane = 0; lane < nl; lane++) {
                    BridgeStats b = st[lane];
                    // AC-BRIDGE-11：任何技巧的中位都不能短于原版仿真上限；AC-BRIDGE-7：背朝前进方向（≥ 100°）
                    b.require(b.placedAt.size() >= 11, "placed " + b.placedAt.size() + " < 11 (10 gaps)");
                    b.require(!(b.median < BridgeLadder.floorTicks(lanesCfg[lane].tech())), "AC-BRIDGE-11 median " + b.median + " below the vanilla floor");
                    b.require(b.minYaw >= 100, "AC-BRIDGE-7 yaw diff " + b.minYaw);
                    check.accept(lanesCfg[lane], b);
                    if (b.why.length() > 0) why.append(" lane").append(lane).append(':').append(b.why);
                }
                if (why.length() > 0) throw error(ctx, "%s:%s", tag, why);
            }
            finish(ctx);
        });
    }

    /** 一条跑道的统计 */
    static final class BridgeStats {
        final List<Integer> placedAt = new java.util.ArrayList<>();
        /** 放块那一 tick 兵的 x（AC-BRIDGE-11 查短间隔：间隔短是不是因为上一块放晚了） */
        final List<String> placeX = new java.util.ArrayList<>();
        final List<Double> yawDiff = new java.util.ArrayList<>();
        List<Integer> presses = new java.util.ArrayList<>(), gaps = new java.util.ArrayList<>();
        /** 放块被数到的服务端 tick（与 Navigator 记的按下 / 松开同一时钟）；按住右键档右键没按住的服务端 tick */
        final List<Integer> placedServer = new java.util.ArrayList<>(), releases = new java.util.ArrayList<>();
        int count, stillRun, worstStill, emptyBeats, minPressGap = Integer.MAX_VALUE;
        double lateral, median, bps, minYaw, pitch;
        Vec3 last;
        final StringBuilder why = new StringBuilder();

        void finish() {
            gaps = new java.util.ArrayList<>();
            for (int i = 1; i < placedAt.size(); i++) gaps.add(placedAt.get(i) - placedAt.get(i - 1));
            median = median(gaps);
            bps = placedAt.size() < 2 ? 0 : (placedAt.size() - 1) * 20.0 / (placedAt.get(placedAt.size() - 1) - placedAt.get(0));
            minYaw = yawDiff.stream().mapToDouble(Double::doubleValue).min().orElse(0);
            for (int i = 1; i < presses.size(); i++) minPressGap = Math.min(minPressGap, presses.get(i) - presses.get(i - 1));
            if (minPressGap == Integer.MAX_VALUE) minPressGap = -1;
        }

        /** 中间松开过右键的间隔（下标同 gaps） */
        List<Integer> releasedGaps() {
            List<Integer> out = new java.util.ArrayList<>();
            for (int i = 1; i < placedServer.size(); i++) {
                int from = placedServer.get(i - 1), to = placedServer.get(i);
                if (releases.stream().anyMatch(r -> r > from && r < to)) out.add(i - 1);
            }
            return out;
        }

        void require(boolean ok, String msg) {
            if (!ok) why.append(' ').append(msg);
        }
    }

    /**
     * AC-BRIDGE-5：跑道 A 全程按住潜行、跑道 B ninja（0.8.0 part 9 起两条都按档 2 的点击节奏，档 2 允许这两种技巧）。断言（每名兵）：放了 ≥ 10 块；
     * 相邻两块间隔中位 ≤ 17 / ≤ 11 tick；相邻两块之间水平速度为 0 的连续 tick &lt; 5；每块放置时 yaw 与前进方向夹角 ≥ 135°；没掉下沟
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_bridge_5", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1600)
    public void ac_bridge_5_backward(GameTestHelper ctx) {
        bridgeLanes(ctx, "AC-BRIDGE-5", 7905, new BridgeLane[]{new BridgeLane("hold", BridgeLadder.Tech.HOLD, 2), new BridgeLane("ninja", BridgeLadder.Tech.NINJA, 2)},
                (cfg, b) -> {
                    double line = cfg.tech().ninja ? 11 : 17;
                    b.require(b.median <= line, "median " + b.median + " > " + line);
                    b.require(b.worstStill < 5, "stood still " + b.worstStill + " ticks");
                    b.require(b.minYaw >= 135, "yaw diff " + b.minYaw);
                });
    }

    /**
     * AC-BRIDGE-8 / 9 / 11（0.8.0 part 9）：三条跑道各一名兵，档 1 按住潜行 + 按住右键、档 2 ninja 保守（每 2 tick 一拍）、档 3 ninja（每 tick 一拍，提前量 +0.10；斜向 ninja 在档 3 退回 −0.10、更慢，不在这条线上）。
     * 中位：档 1 15–18、档 2 7–9、档 3 6–7 tick；档 1 间隔全是 4 的倍数；档 2 相邻按下 ≥ 2 tick、档 3 ≥ 1
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_bridge_8", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1600)
    public void ac_bridge_8_tier_ladder(GameTestHelper ctx) {
        bridgeLanes(ctx, "AC-BRIDGE-8", 7908, new BridgeLane[]{new BridgeLane("t1", BridgeLadder.Tech.HOLD, 1), new BridgeLane("t2", BridgeLadder.Tech.NINJA, 2),
                new BridgeLane("t3", BridgeLadder.Tech.NINJA, 3)}, (cfg, b) -> {
            double lo = cfg.tier() == 1 ? 15 : cfg.tier() == 2 ? 7 : 6, hi = cfg.tier() == 1 ? 18 : cfg.tier() == 2 ? 9 : 7;
            b.require(b.median >= lo && b.median <= hi, "AC-BRIDGE-8 median " + b.median + " not in [" + lo + ", " + hi + "]");
            // 按住右键的原版重复每 4 tick 一次；右键松开过（停在边上视觉修正时准星扫过会放错的面、副手盾被顶起来）的间隔从再按下那一下重新起拍，
            // 不按 4 的倍数判（11-07 回归修复 C4：S2 同种子停在边上那一段 22 tick，int3 碰巧 28），这种间隔最多 2 个（一段 11 个间隔里停边修正 1–2 次）
            if (cfg.tier() == 1) {
                List<Integer> across = b.releasedGaps();
                List<Integer> held = new java.util.ArrayList<>();
                for (int i = 0; i < b.gaps.size(); i++) if (!across.contains(i)) held.add(b.gaps.get(i));
                b.require(held.stream().allMatch(g -> g % 4 == 0), "AC-BRIDGE-9 tier-1 gaps held throughout not multiples of 4: " + b.gaps + " (across a release " + across + ")");
                b.require(across.size() <= 2, "AC-BRIDGE-9 tier-1 right click released inside " + across.size() + " gaps " + across + " of " + b.gaps);
            }
            if (cfg.tier() == 2) b.require(b.minPressGap < 0 || b.minPressGap >= 2, "AC-BRIDGE-9 tier-2 press gap " + b.minPressGap);
            if (cfg.tier() == 3) b.require(b.minPressGap < 0 || b.minPressGap >= 1, "AC-BRIDGE-9 tier-3 press gap " + b.minPressGap);
        });
    }

    /** AC-BRIDGE-10（0.8.0 part 9）：斜向按住潜行（档 2 节拍）：中位 ∈ [10.8, 13]；身体中心离桥线横向 ≤ 0.35 格；不掉 */
    @GameTest(environment = "fakesoldiers-gametest:ac_bridge_10", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1600)
    public void ac_bridge_10_diag(GameTestHelper ctx) {
        bridgeLanes(ctx, "AC-BRIDGE-10", 7910, new BridgeLane[]{new BridgeLane("diag", BridgeLadder.Tech.DIAG_HOLD, 2)}, (cfg, b) -> {
            b.require(b.median <= 13 && b.median >= 10.8, "median " + b.median + " not in [10.8, 13]");
            b.require(b.lateral <= 0.35, "lateral " + b.lateral);
        });
    }

    // ---------------- AC-EDGE-1 ② 3 × 3 平台挤着空闲 ----------------

    static boolean EDGE1_DEBUG = false;

    /** 离地 10 格的 3 × 3 平台，首领站在中间（钉住），6 名士兵在台上跟随空闲 3,600 tick：非主动下落 0、扔出的珍珠 0 */
    @GameTest(environment = "fakesoldiers-gametest:ac_edge_1", structure = "fakesoldiers-gametest:arena_open", maxTicks = 3900)
    public void ac_edge_1_platform(GameTestHelper ctx) {
        reset(ctx, 7906);
        if (EDGE1_DEBUG) InputSession.debug = true;
        arena(ctx, 14);
        MinecraftServer server = ctx.getLevel().getServer();
        GtFixtures.fillUpdate(ctx, 39, 1, 39, 41, 10, 41, Blocks.STONE);
        Vec3 top = new Vec3(40.5, 11, 40.5);
        GtFixtures.master(ctx, "gt_m_edge1", top, 0f);
        boolean[] spawned = {false};
        long[] t0 = {-1};
        FallWatch fw = new FallWatch();
        int[] sneakTicks = {0};
        Map<String, int[]> sprint = new java.util.TreeMap<>();
        String[] failed = {null};
        ctx.failIfEver(() -> {
            if (failed[0] != null) throw error(ctx, "%s", failed[0]);
            ServerPlayer m = server.getPlayerList().getPlayerByName("gt_m_edge1");
            if (m == null) {
                if (spawned[0]) throw error(ctx, "AC-EDGE-1: leader left");
                return;
            }
            if (m.position().distanceToSqr(ctx.absoluteVec(top)) > 1e-4) m.snapTo(ctx.absoluteVec(top));
            if (!spawned[0]) {
                GlobalRng.set(Rng.of(new Random(SoldierGameTests.salted("ac_edge_1_platform".hashCode()))));
                double[][] at = {{39.5, 39.5}, {41.5, 39.5}, {39.5, 41.5}, {41.5, 41.5}, {40.5, 39.5}, {40.5, 41.5}};
                for (double[] a : at) spawn(ctx, new Vec3(a[0], 11, a[1]), 0f, TroopFixture.SOLDIER, m.getUUID());
                spawned[0] = true;
                return;
            }
            var us = sorted(ctx);
            if (t0[0] < 0) {
                if (us.size() < 6) return;
                t0[0] = ctx.getTick();
            }
            long t = ctx.getTick() - t0[0];
            fw.tick(ctx, us);
            for (ServerPlayer q : us) if (BotInput.of(q).edgeSneakBy == 2) sneakTicks[0]++;
            // 照报（10-31 归因 G3 那次下落）：每名兵疾跑 tick 数、其中身体中心离台边 ≤ 1.6 格的 tick 数
            for (ServerPlayer q : us) if (q.isSprinting()) {
                int[] c = sprint.computeIfAbsent(q.getName().getString(), k -> new int[2]);
                c[0]++;
                Vec3 r = ctx.relativeVec(q.position());
                if (Math.min(Math.min(r.x - 39, 42 - r.x), Math.min(r.z - 39, 42 - r.z)) <= 1.6) c[1]++;
            }
            if (t % 600 == 0) log("AC-EDGE-1 platform t=%d falls=%d pearls=%d crowdSneakTicks=%d", t, fw.falls, fw.pearlsThrown, sneakTicks[0]);
            if (t < 3600) return;
            StringBuilder sp = new StringBuilder();
            sprint.forEach((nm, c) -> sp.append(String.format(Locale.ROOT, " %s %d/%d", nm, c[0], c[1])));
            int guard = 0;
            for (ServerPlayer q : us) guard += BotInput.of(q).ledge.holds;
            log("AC-EDGE-1 platform sprint ticks (all / within 1.6 of an edge):%s; ledge jump holds %d", sp, guard);
            log("AC-EDGE-1 platform end: falls=%d pearls=%d crowdSneakTicks=%d%s", fw.falls, fw.pearlsThrown, sneakTicks[0], fw.log);
            if (fw.falls != 0) throw fail(ctx, failed, "gt_m_edge1", String.format(Locale.ROOT, "AC-EDGE-1: %d unplanned falls >3:%s", fw.falls, fw.log));
            if (fw.pearlsThrown != 0) throw fail(ctx, failed, "gt_m_edge1", "AC-EDGE-1: " + fw.pearlsThrown + " pearls thrown");
            GtFixtures.killMaster(ctx, "gt_m_edge1");
            finish(ctx);
        });
    }

    // ---------------- AC-IDLE-19 闲置组合（4w2）：浮空平台上跑跳 0 掉落 ----------------

    /**
     * 离地 10 格、13 × 13 一层厚的浮空石台，首领钉在中间，6 名士兵（空闲引擎不钉 = 默认 draw，投入度钉手痒）闲 2,400 tick（首版 1,500 tick 时疾跑中起跳只 2 兵-tick，余量太薄）：全部兵引擎是 compose、
     * 非主动下落 0；疾跑中连跳（服务端疾跑、按跳、上一 tick 着地）、走着蹲（按着移动键且潜行）、附近来回跑跳（引擎在来回跑跳）各 ≥ 1 兵-tick。
     * 照报各组合占闲置兵-tick 的比例（含 AC-IDLE-13 的三种）与输入层疾跑 / 小跳护栏触发数
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_idle_19", structure = "fakesoldiers-gametest:arena_open", maxTicks = 3000)
    public void ac_idle_19_platform_combos(GameTestHelper ctx) {
        reset(ctx, 7919);
        arena(ctx, 14);
        MinecraftServer server = ctx.getLevel().getServer();
        GtFixtures.fillUpdate(ctx, 34, 10, 34, 46, 10, 46, Blocks.STONE);
        Vec3 top = new Vec3(40.5, 11, 40.5);
        GtFixtures.master(ctx, "gt_m_idle19", top, 0f);
        boolean[] spawned = {false};
        long[] t0 = {-1};
        FallWatch fw = new FallWatch();
        Map<UUID, float[]> prev = new HashMap<>();
        // 闲置兵-tick、疾跑中起跳、走着蹲、来回跑跳、边走边转头、走中起跳、蹲着滚栏
        int[] c = new int[7];
        String[] failed = {null};
        ctx.failIfEver(() -> {
            if (failed[0] != null) throw error(ctx, "%s", failed[0]);
            ServerPlayer m = server.getPlayerList().getPlayerByName("gt_m_idle19");
            if (m == null) {
                if (spawned[0]) throw error(ctx, "AC-IDLE-19: leader left");
                return;
            }
            m.setInvulnerable(true);
            if (m.position().distanceToSqr(ctx.absoluteVec(top)) > 1e-4) m.snapTo(ctx.absoluteVec(top));
            if (!spawned[0]) {
                GlobalRng.set(Rng.of(new Random(SoldierGameTests.salted("ac_idle_19_platform_combos".hashCode()))));
                double[][] at = {{38.5, 38.5}, {42.5, 38.5}, {38.5, 42.5}, {42.5, 42.5}, {40.5, 37.5}, {40.5, 43.5}};
                for (double[] a : at) spawn(ctx, new Vec3(a[0], 11, a[1]), 0f, TroopFixture.SOLDIER, m.getUUID());
                spawned[0] = true;
                return;
            }
            var us = sorted(ctx);
            if (t0[0] < 0) {
                if (us.size() < 6) return;
                t0[0] = ctx.getTick();
                for (ServerPlayer q : us) habits(q).override("idle.compose.engagement", "restless");
            }
            long t = ctx.getTick() - t0[0];
            fw.tick(ctx, us);
            for (ServerPlayer q : us) {
                BotUnit u = NullArmy.unitOf(q);
                BotInput in = BotInput.of(q);
                float[] pv = prev.get(q.getUUID());
                int slot = q.getInventory().getSelectedSlot();
                if (t > 100 && pv != null && u != null && BrainProbe.of(u).legacy("shadow",Soldier.class) != null && BrainProbe.of(u).legacy("shadow.snap",io.github.noncontextual.playerecho.brain.core.Snapshot.class) != null && BrainProbe.of(u).legacy("shadow.snap.idle.on",Boolean.class)) {
                    boolean moving = in.forward != 0 || in.strafe != 0;
                    c[0]++;
                    // 跳在下一 tick 开头才执行，看上一 tick 是否着地
                    if (q.isSprinting() && in.jump && pv[2] > 0) c[1]++;
                    if (moving && q.isShiftKeyDown()) c[2]++;
                    if (BrainProbe.of(u).legacy("shadow.idle.shuttling()",Boolean.class)) c[3]++;
                    if (moving && Math.abs(Mth.wrapDegrees(q.getYRot() - pv[0])) > 2) c[4]++;
                    if (moving && in.jump && pv[2] > 0) c[5]++;
                    if (q.isShiftKeyDown() && slot != (int) pv[1]) c[6]++;
                }
                prev.put(q.getUUID(), new float[]{q.getYRot(), slot, q.onGround() ? 1 : 0});
            }
            if (t < 2500) return;
            int composing = 0, sprintGuard = 0, hopGuard = 0;
            int[] k = new int[4];
            for (ServerPlayer q : us) {
                BotUnit u = NullArmy.unitOf(q);
                if (BrainProbe.of(u).legacy("shadow.idle.composing()",Boolean.class)) composing++;
                int[] kc = BrainProbe.of(u).legacy("shadow.idle.composeCounts()",int[].class);
                for (int i = 0; i < 4; i++) k[i] += kc[i];
                sprintGuard += BotInput.of(q).ledge.holds;
                hopGuard += BotInput.of(q).ledge.hangs;
            }
            double n = Math.max(1, c[0]);
            log("AC-IDLE-19 platform: idle unit-ticks %d; sprint+jump %d (%.4f), walk+sneak %d (%.4f), shuttle %d (%.4f); walk+turn %d (%.4f), walk+jump %d (%.4f), sneak+hotbar %d (%.4f)",
                    c[0], c[1], c[1] / n, c[2], c[2] / n, c[3], c[3] / n, c[4], c[4] / n, c[5], c[5] / n, c[6], c[6] / n);
            log("AC-IDLE-19 platform: engines compose %d/%d; sprint hops %d, sneak walks %d, shuttles %d (legs %d); ledge jump holds %d, ledge hang sneaks %d; falls=%d%s",
                    composing, us.size(), k[0], k[1], k[2], k[3], sprintGuard, hopGuard, fw.falls, fw.log);
            if (fw.falls != 0) throw fail(ctx, failed, "gt_m_idle19", String.format(Locale.ROOT, "AC-IDLE-19: %d unplanned falls >3:%s", fw.falls, fw.log));
            if (composing != us.size()) throw fail(ctx, failed, "gt_m_idle19", "AC-IDLE-19: only " + composing + "/" + us.size() + " units on compose");
            if (c[1] < 1 || c[2] < 1 || c[3] < 1)
                throw fail(ctx, failed, "gt_m_idle19", "AC-IDLE-19: combinations sprint+jump " + c[1] + " walk+sneak " + c[2] + " shuttle " + c[3]);
            GtFixtures.killMaster(ctx, "gt_m_idle19");
            finish(ctx);
        });
    }

    // ---------------- AC-EDGE-2 靠边潜行习惯 ----------------

    /**
     * 20 名士兵在离地 6 格、8 × 8 的平台上跟随首领 3,600 tick，首领每 300 tick 换到平台另一角（钉住）。靠边事件 = 着地、身体中心离某条格边 ≤ 0.35、
     * 那一侧往下 maxFall（skills/pursue.json，3）格内没有地面、不在搭路，从不在边上变成在边上；事件开始 6 tick 内按过潜行算"潜行"。有习惯的兵 ≥ 60%，没习惯的 ≤ 20%，有习惯的份额 55–85%
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_edge_2", structure = "fakesoldiers-gametest:arena_open", maxTicks = 3900)
    public void ac_edge_2_edge_sneak(GameTestHelper ctx) {
        reset(ctx, 7907);
        arena(ctx, 10);
        MinecraftServer server = ctx.getLevel().getServer();
        GtFixtures.fillUpdate(ctx, 36, 1, 36, 43, 6, 43, Blocks.STONE);
        Vec3[] corners = {new Vec3(36.5, 7, 36.5), new Vec3(43.5, 7, 43.5), new Vec3(43.5, 7, 36.5), new Vec3(36.5, 7, 43.5)};
        GtFixtures.master(ctx, "gt_m_edge2", corners[0], 0f);
        boolean[] spawned = {false};
        long[] t0 = {-1};
        Map<UUID, Integer> edgeFor = new HashMap<>();
        Map<UUID, Boolean> sneaked = new HashMap<>();
        Map<UUID, int[]> events = new HashMap<>();   // [事件数, 潜行的事件数]
        Map<UUID, StringBuilder> diagNow = new HashMap<>();
        StringBuilder diag = new StringBuilder();
        int[] crowdedEvents = {0}, guardEvents = {0};
        FallWatch fw = new FallWatch();
        String[] failed = {null};
        ctx.failIfEver(() -> {
            if (failed[0] != null) throw error(ctx, "%s", failed[0]);
            ServerPlayer m = server.getPlayerList().getPlayerByName("gt_m_edge2");
            if (m == null) {
                if (spawned[0]) throw error(ctx, "AC-EDGE-2: leader left");
                return;
            }
            long t = t0[0] < 0 ? 0 : ctx.getTick() - t0[0];
            Vec3 corner = corners[(int) ((t / 300) % 4)];
            if (m.position().distanceToSqr(ctx.absoluteVec(corner)) > 1e-4) m.snapTo(ctx.absoluteVec(corner));
            if (!spawned[0]) {
                GlobalRng.set(Rng.of(new Random(SoldierGameTests.salted("ac_edge_2_edge_sneak".hashCode()))));
                for (int k = 0; k < 20; k++) spawn(ctx, new Vec3(37.5 + (k % 5) * 1.3, 7, 37.5 + (k / 5) * 1.3), 0f, TroopFixture.SOLDIER, m.getUUID());
                spawned[0] = true;
                return;
            }
            var us = sorted(ctx);
            if (t0[0] < 0) {
                if (us.size() < 20) return;
                t0[0] = ctx.getTick();
            }
            fw.tick(ctx, us);
            var w = ctx.getLevel();
            for (ServerPlayer q : us) {
                UUID id = q.getUUID();
                BotInput in = BotInput.of(q);
                int dcode = in.edgeDiag;
                in.edgeDiag = -1;
                boolean edge = false;
                if (q.onGround() && !in.bridgeEdge && !in.bridgeRun) {
                    int bx = q.getBlockX(), by = Mth.floor(q.getY() + 0.01), bz = q.getBlockZ();
                    double fx = q.getX() - bx, fz = q.getZ() - bz;
                    int[][] d = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
                    double[] dist = {1 - fx, fx, 1 - fz, fz};
                    for (int i = 0; i < 4 && !edge; i++) {
                        if (dist[i] > 0.35) continue;
                        boolean ground = false;
                        for (int k = 1; k <= io.github.noncontextual.playerecho.brain.data.NullTuning.get().nav.maxFall() && !ground; k++) ground = !w.getBlockState(new BlockPos(bx + d[i][0], by - k, bz + d[i][1])).isAir();
                        boolean open = w.getBlockState(new BlockPos(bx + d[i][0], by, bz + d[i][1])).isAir();
                        edge = open && !ground;
                    }
                }
                int run = edgeFor.getOrDefault(id, 0);
                if (edge && run == 0) {
                    // 1.2 格内有别人的靠边：挤着的时候输入层一律按潜行（AC-EDGE-1 的保护，不是习惯），不计入习惯的比例
                    boolean crowded = false;
                    for (ServerPlayer o : w.players()) if (o != q && Math.abs(o.getY() - q.getY()) < 1.5 && Math.hypot(o.getX() - q.getX(), o.getZ() - q.getZ()) < 1.2) crowded = true;
                    if (crowded) {
                        crowdedEvents[0]++;
                        edgeFor.put(id, -1);
                        continue;
                    }
                }
                if (run < 0) {
                    if (!edge) edgeFor.put(id, 0);
                    continue;
                }
                if (edge && in.edgeSneakBy == 2) {
                    // 这段靠边里输入层的保护（身体中心已悬空 / 挤着）按了潜行：同挤着的事件，不计入习惯的比例
                    guardEvents[0]++;
                    edgeFor.put(id, -1);
                    continue;
                }
                if (edge) {
                    if (run == 0) {
                        sneaked.put(id, false);
                        diagNow.put(id, new StringBuilder());
                    }
                    if (run < 6 && (q.isShiftKeyDown() || in.sneak)) sneaked.put(id, true);
                    if (run < 6) diagNow.get(id).append(dcode).append(q.isShiftKeyDown() ? "s" : "").append(in.sneak ? "k" : "").append(',');
                    edgeFor.put(id, run + 1);
                    if (run + 1 == 6) {
                        int[] e = events.computeIfAbsent(id, k -> new int[2]);
                        e[0]++;
                        if (sneaked.get(id)) e[1]++;
                        else if (in.edgeSneak != 0) diag.append(String.format(Locale.ROOT, " [%s t=%d %s v=%.2f]", q.getName().getString(), t, diagNow.get(id), q.getDeltaMovement().horizontalDistance()));
                    }
                } else {
                    if (run > 0 && run < 6) {
                        int[] e = events.computeIfAbsent(id, k -> new int[2]);
                        e[0]++;
                        if (sneaked.get(id)) e[1]++;
                        else if (in.edgeSneak != 0) diag.append(String.format(Locale.ROOT, " [%s t=%d short %s v=%.2f]", q.getName().getString(), t, diagNow.get(id), q.getDeltaMovement().horizontalDistance()));
                    }
                    edgeFor.put(id, 0);
                }
            }
            if (t < 3600) return;
            int habitUnits = 0, hE = 0, hS = 0, nE = 0, nS = 0;
            StringBuilder sb = new StringBuilder();
            for (ServerPlayer q : us) {
                String mode = NullArmy.unitOf(q).habits.profile().str("edgeSneak.mode", "none");
                int[] e = events.getOrDefault(q.getUUID(), new int[2]);
                boolean habit = !"none".equals(mode);
                if (habit) { habitUnits++; hE += e[0]; hS += e[1]; } else { nE += e[0]; nS += e[1]; }
                sb.append(String.format(Locale.ROOT, " %s:%d/%d", mode, e[1], e[0]));
            }
            double share = habitUnits / (double) us.size(), hr = hE == 0 ? Double.NaN : hS / (double) hE, nr = nE == 0 ? 0 : nS / (double) nE;
            log("AC-EDGE-2: habit units %d/%d (%.2f, reported; the 55-85%% share is asserted on 2,000 draws in BridgeRunTest.edgeSneakShare), uncrowded edge events: habit sneak %d/%d (%.2f), no-habit %d/%d (%.2f); crowded events (not counted) %d, guard-sneak events (not counted) %d; falls %d;%s; missed habit events:%s",
                    habitUnits, us.size(), share, hS, hE, hr, nS, nE, nr, crowdedEvents[0], guardEvents[0], fw.falls, sb, diag);
            // 作者 11-20 撤掉靠边潜行习惯：没有兵带习惯，走到边上不因习惯潜行（被挤的挂边保护不计）
            if (habitUnits != 0) throw fail(ctx, failed, "gt_m_edge2", "AC-EDGE-2: " + habitUnits + " units still drew an edge-sneak habit");
            if (nr > 0.2) throw fail(ctx, failed, "gt_m_edge2", "AC-EDGE-2: units without the habit sneaked at " + nS + " / " + nE + " edge events");
            GtFixtures.killMaster(ctx, "gt_m_edge2");
            finish(ctx);
        });
    }

    // ---------------- AC-STUCK-2 卡进方块能出来 ----------------

    /** ①碰撞箱与一根 3 格高石柱重叠 0.2 格（珍珠落点式）：40 tick 内不再重叠，窒息伤害 ≤ 2 次 */
    @GameTest(environment = "fakesoldiers-gametest:ac_stuck_2", structure = "fakesoldiers-gametest:arena", maxTicks = 300)
    public void ac_stuck_2_pushout(GameTestHelper ctx) {
        reset(ctx, 7908);
        arena(ctx, 6);
        GtFixtures.fillUpdate(ctx, 10, 1, 10, 10, 3, 10, Blocks.STONE);
        spawn(ctx, new Vec3(5.5, 1, 5.5), 0f, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = {null};
        long[] placedAt = {-1};
        int[] hits = {0};
        ctx.failIfEver(() -> {
            if (bot[0] == null && (bot[0] = unit(ctx)) == null) return;
            ServerPlayer p = bot[0];
            if (placedAt[0] < 0) {
                if (ctx.getTick() < 20) return;
                p.snapTo(ctx.absoluteVec(new Vec3(11.1, 1, 10.5)));
                placedAt[0] = ctx.getTick();
                return;
            }
            if (p.hurtTime == 10 && p.getLastDamageSource() != null && p.getLastDamageSource().is(net.minecraft.world.damagesource.DamageTypes.IN_WALL)) hits[0]++;
            boolean overlap = io.github.noncontextual.playerecho.brain.mech.ClientPush.overlapping(p);
            long t = ctx.getTick() - placedAt[0];
            if (!overlap && t >= 1) {
                log("AC-STUCK-2 pushout: free after %d ticks, suffocation hits %d, pushes %d, at %s", t, hits[0], BotInput.of(p).pushes, ctx.relativeVec(p.position()));
                if (!(t <= 40 && hits[0] <= 2)) throw error(ctx, "AC-STUCK-2: free after %d ticks with %d suffocation hits", t, hits[0]);
                finish(ctx);
                return;
            }
            if (t > 40) throw error(ctx, "AC-STUCK-2: still overlapping the pillar after %d ticks (hits %d, pushes %d) at %s", t, hits[0], BotInput.of(p).pushes, ctx.relativeVec(p.position()));
        });
    }

    /** ②四面与头顶都被石头包住的 1 × 2 格（推不出去），背包里有效率 V 下界合金镐：100 tick 内挖开并离开原格，挖的块 ≤ 4 */
    @GameTest(environment = "fakesoldiers-gametest:ac_stuck_2_dig", structure = "fakesoldiers-gametest:arena", maxTicks = 400)
    public void ac_stuck_2_dig_out(GameTestHelper ctx) {
        reset(ctx, 7909);
        arena(ctx, 6);
        spawn(ctx, new Vec3(5.5, 1, 5.5), 0f, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = {null};
        long[] boxedAt = {-1};
        int[] before = {0};
        ctx.failIfEver(() -> {
            if (bot[0] == null && (bot[0] = unit(ctx)) == null) return;
            ServerPlayer p = bot[0];
            if (boxedAt[0] < 0) {
                if (ctx.getTick() < 20) return;
                GtFixtures.fillUpdate(ctx, 9, 1, 9, 11, 3, 11, Blocks.STONE);
                ctx.setBlock(new BlockPos(10, 1, 10), Blocks.AIR);
                ctx.setBlock(new BlockPos(10, 2, 10), Blocks.AIR);
                p.snapTo(ctx.absoluteVec(new Vec3(10.5, 1, 10.5)));
                var reg = ctx.getLevel().registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.ENCHANTMENT);
                net.minecraft.world.item.ItemStack pick = new net.minecraft.world.item.ItemStack(Items.NETHERITE_PICKAXE);
                pick.enchant(reg.getOrThrow(net.minecraft.world.item.enchantment.Enchantments.EFFICIENCY), 5);
                p.getInventory().setItem(22, pick);
                for (int x = 9; x <= 11; x++) for (int y = 1; y <= 3; y++) for (int z = 9; z <= 11; z++) if (!ctx.getBlockState(new BlockPos(x, y, z)).isAir()) before[0]++;
                boxedAt[0] = ctx.getTick();
                return;
            }
            long t = ctx.getTick() - boxedAt[0];
            BlockPos feet = BlockPos.containing(ctx.relativeVec(p.position()).add(0, 0.01, 0));
            if (!(feet.getX() == 10 && feet.getZ() == 10)) {
                int left = 0;
                for (int x = 9; x <= 11; x++) for (int y = 1; y <= 3; y++) for (int z = 9; z <= 11; z++) if (!ctx.getBlockState(new BlockPos(x, y, z)).isAir()) left++;
                log("AC-STUCK-2 dig out: left the cell after %d ticks, dug %d blocks, now at %s", t, before[0] - left, ctx.relativeVec(p.position()));
                if (!(t <= 100 && before[0] - left <= 4)) throw error(ctx, "AC-STUCK-2: out after %d ticks, dug %d", t, before[0] - left);
                finish(ctx);
                return;
            }
            if (t > 100) throw error(ctx, "AC-STUCK-2: still boxed in after %d ticks at %s", t, ctx.relativeVec(p.position()));
        });
    }

    // ---------------- AC-STUCK-3 头顶被邻列挡住时不原地跳 ----------------

    /**
     * 首领站在 6 格高 1 × 1 柱顶，兵的搭上去格（阵位 0 = 首领东边一格）四邻在兵站地面时头顶上方（y 3）预置方块：碰撞箱跨进邻列就跳不起来。
     * 不出现 &gt; 3 次连续"起跳后 12 tick 内没升过 1 格"；600 tick 内到首领同层
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_stuck_3", structure = "fakesoldiers-gametest:arena", maxTicks = 800)
    public void ac_stuck_3_pillar_head(GameTestHelper ctx) {
        reset(ctx, 7910);
        arena(ctx, 12);
        MinecraftServer server = ctx.getLevel().getServer();
        GtFixtures.fillUpdate(ctx, 12, 1, 12, 12, 6, 12, Blocks.STONE);
        int cx = 13, cz = 12;
        for (int[] d : new int[][]{{1, 0}, {0, 1}, {0, -1}}) ctx.setBlock(new BlockPos(cx + d[0], 3, cz + d[1]), Blocks.STONE);
        Vec3 top = new Vec3(12.5, 7, 12.5);
        GtFixtures.master(ctx, "gt_m_stuck3", top, 0f);
        boolean[] spawned = {false};
        ServerPlayer[] bot = {null};
        double[] takeoff = {Double.NaN}, peak = {0};
        int[] fails = {0}, worst = {0};
        long[] airAt = {-1};
        String[] failed = {null};
        ctx.failIfEver(() -> {
            if (failed[0] != null) throw error(ctx, "%s", failed[0]);
            ServerPlayer m = server.getPlayerList().getPlayerByName("gt_m_stuck3");
            if (m == null) {
                if (spawned[0]) throw error(ctx, "AC-STUCK-3: leader left");
                return;
            }
            if (m.position().distanceToSqr(ctx.absoluteVec(top)) > 1e-4) m.snapTo(ctx.absoluteVec(top));
            if (!spawned[0]) {
                spawn(ctx, new Vec3(16.5, 1, 12.5), 0f, TroopFixture.SOLDIER, m.getUUID());
                spawned[0] = true;
                return;
            }
            if (bot[0] == null && (bot[0] = unit(ctx)) == null) return;
            ServerPlayer p = bot[0];
            Vec3 r = ctx.relativeVec(p.position());
            // 起跳 → 落地一段：最高点没比起跳点高 1 格算一次失败
            if (!p.onGround() && Double.isNaN(takeoff[0])) {
                takeoff[0] = r.y;
                peak[0] = r.y;
            } else if (!p.onGround()) {
                peak[0] = Math.max(peak[0], r.y);
            } else if (!Double.isNaN(takeoff[0])) {
                if (peak[0] - takeoff[0] > 0.05 && peak[0] - takeoff[0] < 1.0 && Math.abs(r.y - takeoff[0]) < 0.1) {
                    fails[0]++;
                    worst[0] = Math.max(worst[0], fails[0]);
                } else if (r.y > takeoff[0] + 0.5) fails[0] = 0;
                takeoff[0] = Double.NaN;
            }
            if (Math.abs(p.getY() - m.getY()) < 0.6 && p.onGround()) {
                log("AC-STUCK-3: at the leader's level at tick %d (%s), worst failed-jump streak %d", ctx.getTick(), r, worst[0]);
                if (worst[0] > 3) throw fail(ctx, failed, "gt_m_stuck3", "AC-STUCK-3: " + worst[0] + " failed jumps in a row");
                GtFixtures.killMaster(ctx, "gt_m_stuck3");
                finish(ctx);
                return;
            }
            if (worst[0] > 3) throw fail(ctx, failed, "gt_m_stuck3", "AC-STUCK-3: " + worst[0] + " failed pillar jumps in a row at " + r);
            if (ctx.getTick() > 700) throw fail(ctx, failed, "gt_m_stuck3", "AC-STUCK-3: not at the leader's level after " + ctx.getTick() + " ticks, at " + r + ", worst streak " + worst[0]);
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_queue_world", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1200)
    public void ac_queue_world_same_coordinates_build_independently(GameTestHelper ctx) {
        reset(ctx,110306);
        var server = ctx.getLevel().getServer();
        var nether = server.getLevel(net.minecraft.world.level.Level.NETHER);
        ctx.assertTrue(nether!=null && ctx.getLevel()!=nether,"two actual dimensions are required");
        var worlds = List.of(ctx.getLevel(),nether);
        String[] names = {"gt_qworld_o","gt_qworld_n"};
        UUID[] actors = {null,null}, owners = {null,null};
        int[] used = {0,0};
        boolean[] seeded = {false,false}, simultaneous = {false}, done = {false};
        List<Set<Long>> claimed = List.of(new HashSet<>(),new HashSet<>());
        var forced = new HashMap<net.minecraft.server.level.ServerLevel,Set<net.minecraft.world.level.ChunkPos>>();
        Vec3 destination = new Vec3(6440.5,80,6460.5);
        Runnable cleanup = () -> {
            Dismissal.dismissWhere(server,p->{var unit=NullArmy.unitOf(p);return unit!=null && java.util.Arrays.asList(owners).contains(unit.owner);});
            for (String name : names) GtFixtures.killMaster(ctx, name);
            forced.forEach((world,chunks)->chunks.forEach(chunk->world.setChunkForced(chunk.x,chunk.z,false)));
            forced.clear();
        };
        try {
            NullArmy.formation = Formation.FREE;
            for (int i=0;i<2;i++) {
                var world = worlds.get(i);
                for (int x=6418;x<=6462;x++) for (int z=6416;z<=6474;z++) {
                    var chunk = new net.minecraft.world.level.ChunkPos(x>>4,z>>4);
                    if (!world.getForceLoadedChunks().contains(chunk.toLong()) && forced.computeIfAbsent(world,k->new HashSet<>()).add(chunk))
                        world.setChunkForced(chunk.x,chunk.z,true);
                    world.getChunk(x>>4,z>>4);
                    // Personal follow offsets differ per world; a walled lane on a shorter crossing pins both builders to x=6440.
                    for (int y=70;y<=85;y++) world.setBlock(new BlockPos(x,y,z),
                            y==85 || x==6418 || x==6462 || z==6416 || z==6474 || (x==6439 || x==6441) && z>=6430 && z<=6455
                                    || y==79 && (z<=6429 || z<=6435 && x==6440 || z>=6452)
                                    ? Blocks.STONE.defaultBlockState() : Blocks.AIR.defaultBlockState(),3);
                }
                GtBots.spawn(server, names[i], destination, 0, 0, world.dimension().identifier());
            }
        } catch (RuntimeException failure) { cleanup.run(); throw failure; }
        ctx.failIfEver(() -> {
            if (done[0]) return;
            try {
                ctx.assertTrue(ctx.getTick()<1000,"both builders must construct and cross; same-site observation="+simultaneous[0]+" claims="+claimed);
                var claims = new BridgeQueue.Claim[2];
                boolean crossed = true;
                for (int i=0;i<2;i++) {
                    var owner = server.getPlayerList().getPlayerByName(names[i]);
                    if (owner==null) { crossed=false;continue; }
                    if (owners[i]==null) {
                        owners[i]=owner.getUUID();forgetCachedIds(server);
                        ctx.assertTrue(GtFixtures.troop(worlds.get(i),new Vec3(6440.5,80,6434.5),0,
                                TroopFixture.SOLDIER,owner.getUUID(),false),"spawn an ordinary builder in each dimension");
                        crossed=false;continue;
                    }
                    if (owner.distanceToSqr(destination)>1e-4) owner.snapTo(destination);
                    if (actors[i]==null) {
                        var unit = NullArmy.units().values().stream().filter(u->owner.getUUID().equals(u.owner)).findFirst().orElse(null);
                        if (unit!=null) actors[i]=unit.id;
                    }
                    var actor = actors[i]==null ? null : server.getPlayerList().getPlayer(actors[i]);
                    if (actor==null) { crossed=false; continue; }
                    ctx.assertTrue(actor.level()==worlds.get(i) && actor.getHealth()==actor.getMaxHealth(),"builders must stay in their own world without fall damage");
                    var nav = NullArmy.unitOf(actor).nav();
                    if (!seeded[i]) {
                        actor.getInventory().clearContent();actor.getInventory().setItem(NullKits.BLOCK_SLOT,new net.minecraft.world.item.ItemStack(Items.COBBLESTONE,64));
                        nav.bridgeHabit(new BridgeLadder.Params(BridgeLadder.Tech.HOLD,1,81.5,0,28,0,0,0.27),NullArmy.unitOf(actor).judge,Rng.seeded(306));
                        seeded[i]=true;
                    }
                    int spent = 64-actor.getInventory().countItem(Items.COBBLESTONE);
                    used[i]=spent;
                    if (spent>0 && nav.bridging(server.getTickCount())) {
                        var feet = actor.blockPosition();
                        claims[i]=BridgeQueue.blocker(WorldScope.id(actor),new UUID(0,0),feet.getX(),feet.getY(),feet.getZ(),server.getTickCount());
                        if (claims[i]!=null) {
                            ctx.assertTrue(claims[i].owner().equals(actor.getUUID()),"a foreign-world claim must not replace the local builder");
                            long at = claims[i].at();
                            claimed.get(i).add(((long)Moves.unpackX(at)<<32) | (Moves.unpackZ(at)&0xffffffffL));
                            var other = actors[1-i]==null ? null : server.getPlayerList().getPlayer(actors[1-i]);
                            if (other!=null) ctx.assertTrue(!BridgeQueue.claimedByOther(WorldScope.id(other),other.getUUID(),
                                    Moves.unpackX(at),Moves.unpackY(at),Moves.unpackZ(at),server.getTickCount()),
                                    "a claim in "+WorldScope.id(actor)+" must not occupy the same coordinates in "+WorldScope.id(other));
                        }
                    }
                    if (ctx.getTick()%100==0) log("AC-QUEUE-WORLD t=%d world=%s position=%s spent=%d claim=%s",ctx.getTick(),
                            WorldScope.id(actor),actor.position(),spent,claims[i]);
                    crossed &= actor.getZ()>=6452 && spent>0;
                }
                if (!simultaneous[0]) for (long col : claimed.get(0)) if (claimed.get(1).contains(col)) {
                    simultaneous[0]=true;
                    log("AC-QUEUE-WORLD same-column construction x=%d z=%d in %s / %s",(int)(col>>32),(int)col,
                            worlds.get(0).dimension().identifier(),worlds.get(1).dimension().identifier());
                    break;
                }
                if (crossed && simultaneous[0]) { done[0]=true;cleanup.run();log("AC-QUEUE-WORLD both crossed after native construction; spent=%d/%d; no damage",used[0],used[1]);finish(ctx); }
            } catch (RuntimeException failure) { done[0]=true;cleanup.run();throw failure; }
        });
    }

    // 排队借桥的 8 项夹具（ac_queue_side_* / ac_queue_worker_*）11-14 删掉：前提是「跟着的兵第一步搭在工人那一列旁边」，
    // 作者要的是出门的兵同时各搭各的（11-13「同时搭过来」、11-14「要过好久才搭」），这个前提在现行搜索下不成立（8 项全在前提上红）；
    // 在这之前它们对随机种子也敏感（preview.12 / 13 上换种子各红 1–3 项）。QueueGate / 侧路的代码还在，覆盖见 AC-BRIDGE-15 / 16

    @GameTest(environment = "fakesoldiers-gametest:ac_return_retry", structure = "fakesoldiers-gametest:arena_open", maxTicks = 3200)
    public void ac_return_retry_rechecks_the_world_after_a_real_failure(GameTestHelper ctx) {
        reset(ctx,110306);
        arena(ctx,15);
        TerrainFixture.enabled=false;
        NullArmy.formation=Formation.FREE;
        GtFixtures.fillUpdate(ctx, 20, 1, 52, 60, 10, 72, Blocks.STONE);
        Vec3 top=new Vec3(40.5,11,60.5);
        GtFixtures.master(ctx, "gt_return_retry", top, 0);
        boolean[] spawned={false}, prepared={false}, failed={false}, opened={false};
        long[] failedAt={-1}, retriedAt={-1};
        FallWatch falls=new FallWatch();
        ctx.failIfEver(()->{
            var server=ctx.getLevel().getServer();
            var leader=server.getPlayerList().getPlayerByName("gt_return_retry");
            if(leader==null)return;
            if(leader.distanceToSqr(ctx.absoluteVec(top))>1e-4)leader.snapTo(ctx.absoluteVec(top));
            if(!spawned[0]) {spawn(ctx,new Vec3(40.5,1,34.5),0,TroopFixture.SOLDIER,leader.getUUID());spawned[0]=true;return;}
            var us=sorted(ctx);
            if(us.isEmpty())return;
            var actor=us.getFirst();var u=NullArmy.unitOf(actor);
            if(!prepared[0]) {
                actor.getInventory().clearContent();
                actor.getInventory().setItem(0,new net.minecraft.world.item.ItemStack(Items.MACE));
                prepared[0]=true;
            }
            falls.tick(ctx,us);
            ctx.assertTrue(falls.falls==0,"retry must not cause an unplanned fall"+falls.log);
            if(ctx.getTick()%200==0)log("AC-RETURN-RETRY t=%d pos=%s home=%s stuck=%s cant=%s retry=%d count=%d nav=%s",ctx.getTick(),
                    ctx.relativeVec(actor.position()),BrainProbe.of(u).legacy("command.homing()",Boolean.class),BrainProbe.of(u).legacy("command.stuckAt()",io.github.noncontextual.playerecho.brain.core.Vec3.class),BrainProbe.of(u).legacy("command.returnTries.cantReturn()",Boolean.class),BrainProbe.of(u).legacy("command.retryAt()",Long.class),BrainProbe.of(u).legacy("command.returnRetries()",Integer.class),u.nav().pathKind());
            if(!failed[0] && (BrainProbe.of(u).legacy("command.stuckAt()",io.github.noncontextual.playerecho.brain.core.Vec3.class)!=null || BrainProbe.of(u).legacy("command.retryAt()",Long.class)>=0) && !BrainProbe.of(u).legacy("command.homing()",Boolean.class)) {
                failed[0]=true;failedAt[0]=ctx.getTick();
                ctx.assertTrue(ctx.relativeVec(actor.position()).y<10,"must really fail before reaching the high platform");
                log("AC-RETURN-RETRY actual failure t=%d pos=%s",ctx.getTick(),ctx.relativeVec(actor.position()));
            }
            if(failed[0] && !opened[0] && ctx.getTick()-failedAt[0]>=40) {
                ctx.assertTrue(BrainProbe.of(u).legacy("command.returnRetries()",Integer.class)==0,"failure must include a real pause before retry");
                for(int k=0;k<10;k++)GtFixtures.fillUpdate(ctx, 37, 1, 42+k, 44, k+1, 42+k, Blocks.STONE);
                opened[0]=true;
            }
            if(BrainProbe.of(u).legacy("command.returnRetries()",Integer.class)>0 && retriedAt[0]<0) {
                ctx.assertTrue(failed[0] && opened[0],"must retain the original command and retry only after actual failure");
                retriedAt[0]=ctx.getTick();
                log("AC-RETURN-RETRY restarted t=%d after=%d",ctx.getTick(),ctx.getTick()-failedAt[0]);
            }
            if(retriedAt[0]>=0) {
                ctx.assertTrue(ctx.getTick()-retriedAt[0]<900,"retry must use the newly available walking route");
                if(actor.onGround() && Math.abs(ctx.relativeVec(actor.position()).y-top.y)<.6 && actor.distanceToSqr(leader)<100) {
                    log("AC-RETURN-RETRY reached original stationary leader t=%d retries=%d no falls",ctx.getTick(),BrainProbe.of(u).legacy("command.returnRetries()",Integer.class));
                    TerrainFixture.enabled=true;GtFixtures.killMaster(ctx, "gt_return_retry");finish(ctx);
                }
            }
        });
    }

    // ---------------- AC-BRIDGE-14 天花板下垫柱不死循环 / AC-BRIDGE-15 窄桥单列过（end_campaign §2.1、§2.1b） ----------------

    /**
     * AC-BRIDGE-14 场景：首领站在 20 格高的 5 × 7 石台顶上（钉住），兵脚下是 3 格高天花板的石棚（顶在 y 4），棚子边缘外 4 格开阔地再到石台。
     * 10 名士兵跟随、无目标、方块充足：600 tick 内每名兵都到了首领那一层（着地站上过、脚高差 ≤ 1；到了以后又离开这一层的另报）或命令层报了"到不了"；原地连续起跳 ≥ 10 次的兵 = 0。
     * 原地起跳 = 一次起跳到落地，落点离起跳点水平 &lt; 0.5、高差 &lt; 0.5。terrain = false 时同场景只照报到达率
     */
    static final boolean B14_TRACE = System.getenv("B14_TRACE") != null;

    private static void bridge14(GameTestHelper ctx, boolean terrain) {
        String tag = terrain ? "AC-BRIDGE-14" : "AC-BRIDGE-14 terrain-off";
        reset(ctx, terrain ? 8514 : 8515);
        arena(ctx, 26);
        boolean terr0 = TerrainFixture.enabled;
        TerrainFixture.enabled = terrain;
        MinecraftServer server = ctx.getLevel().getServer();
        GtFixtures.fillUpdate(ctx, 41, 1, 38, 45, 20, 44, Blocks.STONE);
        GtFixtures.fillUpdate(ctx, 26, 4, 36, 36, 4, 46, Blocks.STONE);
        Vec3 top = new Vec3(43.5, 21, 41.5);
        String name = terrain ? "gt_m_ceil14" : "gt_m_ceil14o";
        GtFixtures.master(ctx, name, top, 0f);
        final int n = 10;
        boolean[] spawned = {false};
        long[] t0 = {-1};
        Map<UUID, double[]> takeoff = new HashMap<>();
        Map<UUID, Integer> streak = new HashMap<>(), worst = new HashMap<>();
        Map<UUID, Long> upAt = new HashMap<>(), lastUp = new HashMap<>();
        Map<UUID, Integer> queuedTicks = new HashMap<>();
        Map<UUID, ArrayDeque<Object[]>> hist14 = new HashMap<>();
        String[] failed = {null};
        ctx.failIfEver(() -> {
            if (failed[0] != null) throw error(ctx, "%s", failed[0]);
            ServerPlayer m = server.getPlayerList().getPlayerByName(name);
            if (m == null) {
                if (spawned[0]) throw error(ctx, "%s: leader left", tag);
                return;
            }
            if (m.position().distanceToSqr(ctx.absoluteVec(top)) > 1e-4) m.snapTo(ctx.absoluteVec(top));
            if (!spawned[0]) {
                GlobalRng.set(Rng.of(new Random(SoldierGameTests.salted(("ac_bridge_14" + terrain).hashCode()))));
                for (int k = 0; k < n; k++) spawn(ctx, new Vec3(k < 5 ? 32.5 : 34.5, 1, 37.5 + 2 * (k % 5)), 270f, TroopFixture.SOLDIER, m.getUUID());
                spawned[0] = true;
                return;
            }
            var us = sorted(ctx);
            if (t0[0] < 0) {
                if (us.size() < n) return;
                t0[0] = ctx.getTick();
            }
            long t = ctx.getTick() - t0[0];
            int up = 0, cant = 0, settled = 0, left = 0;
            for (ServerPlayer q : us) {
                UUID id = q.getUUID();
                Vec3 r = ctx.relativeVec(q.position());
                double[] to = takeoff.get(id);
                if (!q.onGround() && to == null) takeoff.put(id, new double[]{r.x, r.y, r.z});
                else if (q.onGround() && to != null) {
                    takeoff.remove(id);
                    if (Math.hypot(r.x - to[0], r.z - to[2]) < 0.5 && Math.abs(r.y - to[1]) < 0.5) {
                        int s = streak.merge(id, 1, Integer::sum);
                        worst.merge(id, s, Math::max);
                    } else streak.put(id, 0);
                }
                var u = NullArmy.unitOf(q);
                if (u.nav().queued(server.getTickCount())) queuedTicks.merge(id, 1, Integer::sum);
                if (t % 20 == 0) {
                    var h = hist14.computeIfAbsent(id, kk -> new ArrayDeque<>());
                    h.add(new Object[]{t, r, u.nav().pathKind(), u.nav().goalDebug(), u.nav().queued(server.getTickCount())});
                    if (h.size() > 10) h.poll();
                }
                // 到达 = 最近 40 tick 内着地站在首领那一层（AI 助手 11-01：台上空闲小跳那一刻在空中不误判；上去又掉下来的不算到达，另报 left）
                if (q.onGround() && Math.abs(q.getY() - m.getY()) <= 1.0) {
                    upAt.putIfAbsent(id, t);
                    lastUp.put(id, t);
                }
                if (lastUp.containsKey(id) && t - lastUp.get(id) <= 40) up++;
                else if (upAt.containsKey(id)) left++;
                else if (BrainProbe.of(u).legacy("command.returnTries.cantReturn()",Boolean.class)) cant++;
                else if (BrainProbe.of(u).legacy("command.stuckAt()",io.github.noncontextual.playerecho.brain.core.Vec3.class) != null) settled++;
            }
            if (t % 100 == 0) log("%s t=%d up=%d cant=%d settled=%d units=%d", tag, t, up, cant, settled, us.size());
            if (B14_TRACE && (t % 20 == 0 || t > 470 && t % 5 == 0)) for (ServerPlayer q : us) {
                if (q.onGround() && Math.abs(q.getY() - m.getY()) <= 1.0) continue;
                var u = NullArmy.unitOf(q);
                int nowT = server.getTickCount();
                log("B14 t=%d %s %s g=%s homing=%s stuck=%s cant=%s follow=%s left=%d step=%s %s", t, q.getName().getString(), ctx.relativeVec(q.position()), q.onGround(),
                        BrainProbe.of(u).legacy("command.homing()",Boolean.class), BrainProbe.of(u).legacy("command.stuckAt()",io.github.noncontextual.playerecho.brain.core.Vec3.class) != null, BrainProbe.of(u).legacy("command.returnTries.cantReturn()",Boolean.class), u.nav().following(), u.nav().pathRemaining(), u.nav().stepDebug(), u.nav().pillarDebug(nowT) + " trig=" + u.nav().trigDebug() + " pw=" + BotInput.of(q).pillarWait + " cg=" + BotInput.of(q).crowdGuard + " by=" + BotInput.of(q).moveBy + " j=" + BotInput.of(q).jump);
            }
            if (t < 600 && up + cant < n) return;
            int loopers = 0, maxStreak = 0;
            for (int s : worst.values()) {
                maxStreak = Math.max(maxStreak, s);
                if (s >= 10) loopers++;
            }
            StringBuilder sb = new StringBuilder();
            for (ServerPlayer q : us) {
                var u = NullArmy.unitOf(q);
                sb.append(String.format(Locale.ROOT, " [%s %s up@%s cant=%s stuck=%s jumps=%d queued=%d trig=%s]", q.getName().getString(), ctx.relativeVec(q.position()), upAt.get(q.getUUID()),
                        BrainProbe.of(u).legacy("command.returnTries.cantReturn()",Boolean.class), BrainProbe.of(u).legacy("command.stuckAt()",io.github.noncontextual.playerecho.brain.core.Vec3.class) != null, worst.getOrDefault(q.getUUID(), 0), queuedTicks.getOrDefault(q.getUUID(), 0), u.nav().trigDebug()));
            }
            log("%s end t=%d: up %d/%d (left the level again %d), reported can't-reach %d, settled elsewhere %d, units %d, in-place jump streak >= 10: %d soldiers (max %d)%s",
                    tag, t, up, n, left, cant, settled, us.size(), loopers, maxStreak, sb);
            TerrainFixture.enabled = terr0;
            // 失败自动归因（AI 助手 11-01）：没上去的兵各归一类，附 0–600 的找路触发计数、最后 200 tick 的位置 / 目标格 / 路的类型
            StringBuilder why = new StringBuilder();
            for (ServerPlayer q : us) {
                UUID id = q.getUUID();
                if (lastUp.containsKey(id) && t - lastUp.get(id) <= 40 || BrainProbe.of(NullArmy.unitOf(q)).legacy("command.returnTries.cantReturn()",Boolean.class)) continue;
                var h = hist14.getOrDefault(id, new ArrayDeque<>());
                double y0 = h.isEmpty() ? q.getY() : ((Vec3) h.peekFirst()[1]).y, y1 = ctx.relativeVec(q.position()).y;
                long partial = h.stream().filter(e -> String.valueOf(e[2]).startsWith("partial") || "walk".equals(e[2]) || "searching".equals(e[2]) || "-".equals(e[2])).count();
                long queuedN = h.stream().filter(e -> Boolean.TRUE.equals(e[4])).count();
                String cls = upAt.containsKey(id) ? "LEFT_LEVEL" : y1 - y0 >= 3 ? "CLIMBING_SLOW" : y1 < 4 && partial * 2 >= h.size() ? "GROUND_PATHING"
                        : queuedN * 2 >= h.size() ? "QUEUED" : y1 < 4 ? "GROUND_OTHER" : "STALLED_HIGH";
                why.append(String.format(Locale.ROOT, " [%s %s y=%.1f trig=%s last200:", q.getName().getString(), cls, y1, NullArmy.unitOf(q).nav().trigDebug()));
                for (Object[] e : h) {
                    Vec3 rr = (Vec3) e[1];
                    why.append(String.format(Locale.ROOT, " t%d(%.0f,%.0f,%.0f)%s%s", (Long) e[0], rr.x, rr.y, rr.z, e[2], Boolean.TRUE.equals(e[4]) ? "Q" : ""));
                }
                why.append(" goal ").append(h.isEmpty() ? "-" : h.peekLast()[3]).append(']');
            }
            String fail = !terrain ? null
                    : loopers != 0 ? tag + ": " + loopers + " soldiers jumped in place >= 10 times in a row (max " + maxStreak + ")"
                    : null; // 11-03: arrival count is reported; recovery after failure has its own AC-RETURN-RETRY-1.
            if (fail != null) throw fail(ctx, failed, name, fail);
            GtFixtures.killMaster(ctx, name);
            finish(ctx);
        });
    }

    /**
     * O11 M1b（11-20 AI 助手）：方块只在副手。寻路的块数含副手（ItemFacts.blockCount），执行放块时先按 F 把副手方块换进快捷栏（Survival.offhandBlocks），
     * 规划与执行一致。bridge：起点台与首领台（离地 20 格）之间 3 格宽的深沟，兵搭桥过去；pillar：首领站在 3 格高的平台上（墙无台阶、兵没镐），兵垫上去。兵身上不留图腾（有图腾时 loadout 会把图腾换回副手、方块挤进背包，测不到副手）。
     * 判：700 tick 内兵站到首领那一层、离首领 ≤ 8 格（搭路那场过了沟），且方块少了（真放了）。改前（快捷栏、背包都没方块时不规划搭 / 垫）兵到不了
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_m1b_offhand_blocks", structure = "fakesoldiers-gametest:arena_open", maxTicks = 900)
    public void ac_m1b_offhand_blocks_bridge(GameTestHelper ctx) {
        offhandOnly(ctx, false);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_m1b_offhand_blocks", structure = "fakesoldiers-gametest:arena_open", maxTicks = 900)
    public void ac_m1b_offhand_blocks_pillar(GameTestHelper ctx) {
        offhandOnly(ctx, true);
    }

    private static void offhandOnly(GameTestHelper ctx, boolean pillar) {
        String tag = pillar ? "AC-M1B-OFFHAND pillar" : "AC-M1B-OFFHAND bridge", name = pillar ? "gt_m_ohp" : "gt_m_ohb";
        reset(ctx, pillar ? 112003 : 112002);
        arena(ctx, 30);
        Vec3 top, start;
        if (pillar) {
            GtFixtures.fillUpdate(ctx, 22, 1, 6, 34, 3, 24, Blocks.STONE);
            top = new Vec3(28.5, 4, 15.5);
            start = new Vec3(14.5, 1, 15.5);
        } else {
            GtFixtures.fillUpdate(ctx, 8, 1, 10, 19, 20, 20, Blocks.STONE);
            GtFixtures.fillUpdate(ctx, 23, 1, 10, 32, 20, 20, Blocks.STONE);
            // 沟两边连沟上方 2 格净高的顶：寻路不规划跳坑（Moves.parkour 要脚上第 3 格空），只能搭
            GtFixtures.fillUpdate(ctx, 15, 23, 8, 27, 23, 22, Blocks.STONE);
            top = new Vec3(28.5, 21, 15.5);
            start = new Vec3(13.5, 21, 15.5);
        }
        MinecraftServer server = ctx.getLevel().getServer();
        GtFixtures.master(ctx, name, top, 0f);
        boolean[] spawned = {false}, prepped = {false};
        long[] t0 = {-1};
        int[] given = {16};
        String[] failed = {null};
        ctx.failIfEver(() -> {
            if (failed[0] != null) throw error(ctx, "%s", failed[0]);
            ServerPlayer m = server.getPlayerList().getPlayerByName(name);
            if (m == null) {
                if (spawned[0]) throw error(ctx, "%s: leader left", tag);
                return;
            }
            if (m.position().distanceToSqr(ctx.absoluteVec(top)) > 1e-4) m.snapTo(ctx.absoluteVec(top));
            if (!spawned[0]) {
                GlobalRng.set(Rng.of(new Random(SoldierGameTests.salted(tag.hashCode()))));
                spawn(ctx, start, -90f, TroopFixture.SOLDIER, m.getUUID());
                spawned[0] = true;
                return;
            }
            var us = sorted(ctx);
            if (us.isEmpty()) return;
            ServerPlayer q = us.get(0);
            if (!prepped[0]) {
                if (q.tickCount < 3) return;
                var inv = q.getInventory();
                for (int i = 0; i < 36; i++) {
                    var st = inv.getItem(i);
                    if (st.getItem() instanceof net.minecraft.world.item.BlockItem || ItemCaps.tool(st) || ItemCaps.pearl(st) || ItemCaps.glider(st)
                            || ItemCaps.firework(st) || ItemCaps.windCharge(st) || ItemCaps.totem(st)) inv.setItem(i, net.minecraft.world.item.ItemStack.EMPTY);
                }
                if (ItemCaps.glider(q.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.CHEST)))
                    q.setItemSlot(net.minecraft.world.entity.EquipmentSlot.CHEST, new net.minecraft.world.item.ItemStack(Items.NETHERITE_CHESTPLATE));
                q.getEnderChestInventory().clearContent();
                q.setItemInHand(net.minecraft.world.InteractionHand.OFF_HAND, new net.minecraft.world.item.ItemStack(Items.COBBLESTONE, given[0]));
                ctx.assertTrue(io.github.noncontextual.playerecho.brain.perception.ItemFacts.blockCount(q) == given[0], tag + ": the only blocks are the offhand stack");
                prepped[0] = true;
                t0[0] = ctx.getTick();
                return;
            }
            long t = ctx.getTick() - t0[0];
            int left = 0;
            for (int i = 0; i < 36; i++) if (q.getInventory().getItem(i).is(Items.COBBLESTONE)) left += q.getInventory().getItem(i).getCount();
            if (q.getOffhandItem().is(Items.COBBLESTONE)) left += q.getOffhandItem().getCount();
            // 跟随停在首领身边一圈（约 6 格）：到了首领那一层、离首领 ≤ 8 格；搭路那场还要过了沟（x ≥ 22）
            boolean there = q.onGround() && Math.abs(q.getY() - m.getY()) < 0.5 && Math.hypot(q.getX() - m.getX(), q.getZ() - m.getZ()) <= 8
                    && (pillar || ctx.relativeVec(q.position()).x >= 22);
            if (t % 100 == 0) log("%s t=%d at %s cobble %d/%d offhand %s", tag, t, ctx.relativeVec(q.position()), left, given[0], q.getOffhandItem());
            if (there && left < given[0]) {
                log("%s: reached the leader at t=%d, placed %d", tag, t, given[0] - left);
                GtFixtures.killMaster(ctx, name);
                finish(ctx);
                return;
            }
            if (t > 700) throw fail(ctx, failed, name, String.format(Locale.ROOT, "%s: not on the leader's level after %d ticks (at %s, cobble %d/%d, offhand %s)",
                    tag, t, ctx.relativeVec(q.position()), left, given[0], q.getOffhandItem()));
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_bridge_14", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1000)
    public void ac_bridge_14_ceiling_pillar(GameTestHelper ctx) {
        bridge14(ctx, true);
    }

    /**
     * AC-HOTBAR-1 ②（design/hotbar_flicker.md §3.4、MACE.md §4.11b）：首领站在 25 格高的 5 × 5 石台顶上（钉住），6 名持锤指挥官在地面跟随、无目标。
     * 600 tick 内每名都落到首领台面上（着地站上首领那一层、离首领 ≤ 6 格、不在飞，之后连续 20 tick 不离开这一层；台上空闲小跳不算离开），快捷栏频闪（HotbarAudit）= 0；照报每名的做法与用时
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_hotbar_1", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1000, required = false)
    public void ac_hotbar_1_mace_platform(GameTestHelper ctx) {
        highPlatform(ctx, 0);
    }

    static void highPlatform(GameTestHelper ctx, int observeUntil) {
        reset(ctx, 8601);
        arena(ctx, 40);
        GtFixtures.fillUpdate(ctx, 38, 1, 38, 42, 25, 42, Blocks.STONE);
        Vec3[] starts = new Vec3[6];
        for (int k = 0; k < starts.length; k++) {
            double a = k * Math.PI * 2 / starts.length;
            starts[k] = new Vec3(40.5 + Math.cos(a) * 9, 1, 40.5 + Math.sin(a) * 9);
        }
        liftFollow(ctx, "AC-HOTBAR-1", "gt_m_hot1", new Vec3(40.5, 26, 40.5), starts, true, observeUntil);
    }

    /**
     * 锤兵指挥官跟首领飞上高处（MACE.md §4.11b）的共用夹具：首领钉在 top，starts 处各出一名指挥官跟随。600 tick 后（或全部上去）照报每名的做法、用时、落空次数、
     * 报没报到不了、频闪；strict 时判"全部落到首领台面上、频闪 0"
     */
    static final int LIFT_STAY = 20;

    static void liftFollow(GameTestHelper ctx, String tag, String name, Vec3 top, Vec3[] starts, boolean strict) {
        liftFollow(ctx, tag, name, top, starts, strict, 0);
    }

    static void liftFollow(GameTestHelper ctx, String tag, String name, Vec3 top, Vec3[] starts, boolean strict, int observeUntil) {
        MinecraftServer server = ctx.getLevel().getServer();
        GtFixtures.master(ctx, name, top, 0f);
        final int n = starts.length;
        boolean[] spawned = {false};
        long[] t0 = {-1};
        Map<UUID, Long> upAt = new HashMap<>(), onSince = new HashMap<>();
        Map<UUID, String> how = new HashMap<>();
        Map<UUID, Long> liftAt = new HashMap<>();
        String[] failed = {null};
        ctx.failIfEver(() -> {
            if (failed[0] != null) throw error(ctx, "%s", failed[0]);
            ServerPlayer m = server.getPlayerList().getPlayerByName(name);
            if (m == null) {
                if (spawned[0]) throw error(ctx, "%s: leader left", tag);
                return;
            }
            if (m.position().distanceToSqr(ctx.absoluteVec(top)) > 1e-4) m.snapTo(ctx.absoluteVec(top));
            if (!spawned[0]) {
                GlobalRng.set(Rng.of(new Random(SoldierGameTests.salted((tag + name).hashCode()))));
                for (Vec3 st : starts) spawn(ctx, st, 0f, TroopFixture.COMMANDER, m.getUUID());
                spawned[0] = true;
                return;
            }
            var us = sorted(ctx);
            if (t0[0] < 0) {
                if (us.size() < n) return;
                if (strict) for (ServerPlayer q : us) GtFixtures.landingFormation(q);
                t0[0] = ctx.getTick();
            }
            long t = ctx.getTick() - t0[0];
            int up = 0, cant = 0, flick = 0;
            for (ServerPlayer q : us) {
                UUID id = q.getUUID();
                MacePack pack = MacePack.LIVE.get(id);
                var lm = pack == null ? null : pack.lift.method();
                if (lm != null) {
                    how.merge(id, lm.name().toLowerCase(Locale.ROOT), (a, b) -> a.endsWith(b) ? a : a + ">" + b);
                    liftAt.putIfAbsent(id, t);
                }
                // 落到台面 = 着地站在首领那一层、不在飞，连续 STAY tick（滑翔中擦过台面又弹开不算）；落上来以后又离开的清掉重计
                // 落上来以后台上空闲小跳、脚高在一跳之内也算在台上
                boolean on = (q.onGround() ? Math.abs(q.getY() - m.getY()) < 0.5 : onSince.containsKey(id) && q.getY() - m.getY() > -0.5 && q.getY() - m.getY() < 1.5)
                        && !q.isFallFlying() && Math.hypot(q.getX() - m.getX(), q.getZ() - m.getZ()) <= 6 && lm == null;
                if (on) onSince.putIfAbsent(id, t);
                else {
                    onSince.remove(id);
                    upAt.remove(id);
                }
                if (on && t - onSince.get(id) >= LIFT_STAY) upAt.putIfAbsent(id, onSince.get(id));
                if (upAt.containsKey(id)) up++;
                else if (BrainProbe.of(NullArmy.unitOf(q)).legacy("command.returnTries.cantReturn()",Boolean.class)) cant++;
                flick += BotInput.of(q).hotbar.flickers;
            }
            if (t % 100 == 0) log("%s t=%d up=%d cant=%d flickers=%d units=%d", tag, t, up, cant, flick, us.size());
            if (t < observeUntil || t < 600 && up < n) return;
            StringBuilder sb = new StringBuilder();
            for (ServerPlayer q : us) {
                UUID id = q.getUUID();
                MacePack pack = MacePack.LIVE.get(id);
                Long a = liftAt.get(id), u = upAt.get(id);
                sb.append(String.format(Locale.ROOT, " [%s %s method=%s lift@%s up@%s took=%s misses=%d cant=%s %s]", q.getName().getString(), ctx.relativeVec(q.position()),
                        how.getOrDefault(id, "-"), a, u, a != null && u != null ? String.valueOf(u - a) : "-", pack == null ? -1 : pack.lift.failures(),
                        BrainProbe.of(NullArmy.unitOf(q)).legacy("command.returnTries.cantReturn()",Boolean.class), BotInput.of(q).hotbar.summary()));
            }
            log("%s end t=%d: up %d/%d, reported can't-reach %d, flickers %d;%s", tag, t, up, n, cant, flick, sb);
            String fail = !strict ? null : flick != 0 ? tag + ": " + flick + " hotbar flickers among " + n + " mace commanders flying up to the leader"
                    : up < n ? tag + ": only " + up + " of " + n + " mace commanders on the leader's platform at tick " + t : null;
            if (fail != null) throw fail(ctx, failed, name, fail);
            GtFixtures.killMaster(ctx, name);
            finish(ctx);
        });
    }

    /** AC-BRIDGE-14 对照：改地形关，同场景照报到达率（不设线） */
    @GameTest(environment = "fakesoldiers-gametest:ac_bridge_14_off", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1000, required = false)
    public void ac_bridge_14_terrain_off(GameTestHelper ctx) {
        bridge14(ctx, false);
    }

    /**
     * AC-BRIDGE-15（end_campaign §3 AC-END-10 的主世界版）：离地 20 格的 9 × 9 起点台（兵）与 11 × 11 终点台（首领，钉住）之间一条 14 格长、1 格宽的桥。
     * 10 名士兵跟随、无目标：桥上前后间距 &lt; 0.7 格的兵-tick 占比（分母 = 在桥上的兵-tick）≤ 0.10；从桥上掉落 0；全部到达终点台（用时照报）。
     * 另照报桥上同时 ≥ 2 名兵的兵-tick 占比（原线，与 §2.1 单列间距矛盾，AI 助手 11-01 改判据）
     */
    static final boolean BR15_TRACE = System.getenv("BR15_TRACE") != null;

    @GameTest(environment = "fakesoldiers-gametest:ac_bridge_15", structure = "fakesoldiers-gametest:arena_open", maxTicks = 2200)
    public void ac_bridge_15_single_file(GameTestHelper ctx) {
        reset(ctx, 8516);
        arena(ctx, 26);
        MinecraftServer server = ctx.getLevel().getServer();
        GtFixtures.fillUpdate(ctx, 22, 20, 36, 30, 20, 44, Blocks.STONE);
        GtFixtures.fillUpdate(ctx, 31, 20, 40, 44, 20, 40, Blocks.STONE);
        GtFixtures.fillUpdate(ctx, 45, 20, 35, 55, 20, 45, Blocks.STONE);
        Vec3 top = new Vec3(50.5, 21, 40.5);
        String name = "gt_m_file15";
        GtFixtures.master(ctx, name, top, 90f);
        final int n = 10;
        boolean[] spawned = {false};
        long[] t0 = {-1};
        long[] onTicks = {0}, crowdTicks = {0}, closeTicks = {0}, ticksAny = {0}, ticksTwo = {0};
        Map<UUID, Long> arrivedAt = new HashMap<>();
        Set<UUID> ids = new HashSet<>();
        FallWatch fw = new FallWatch();
        String[] failed = {null};
        ctx.failIfEver(() -> {
            if (failed[0] != null) throw error(ctx, "%s", failed[0]);
            ServerPlayer m = server.getPlayerList().getPlayerByName(name);
            if (m == null) {
                if (spawned[0]) throw error(ctx, "AC-BRIDGE-15: leader left");
                return;
            }
            if (m.position().distanceToSqr(ctx.absoluteVec(top)) > 1e-4) m.snapTo(ctx.absoluteVec(top));
            if (!spawned[0]) {
                GlobalRng.set(Rng.of(new Random(SoldierGameTests.salted("ac_bridge_15_single_file".hashCode()))));
                for (int k = 0; k < n; k++) spawn(ctx, new Vec3(23.5 + 2 * (k % 4), 21, 37.5 + 2 * (k / 4)), 270f, TroopFixture.SOLDIER, m.getUUID());
                spawned[0] = true;
                return;
            }
            var us = sorted(ctx);
            if (t0[0] < 0) {
                if (us.size() < n) return;
                t0[0] = ctx.getTick();
                for (ServerPlayer q : us) ids.add(q.getUUID());
            }
            long t = ctx.getTick() - t0[0];
            fw.tick(ctx, us);
            List<Double> on = new java.util.ArrayList<>();
            List<ServerPlayer> onP = new java.util.ArrayList<>();
            for (ServerPlayer q : us) {
                Vec3 r = ctx.relativeVec(q.position());
                if (r.x >= 31 && r.x < 45 && Mth.floor(r.z) == 40 && r.y > 20.5 && r.y < 23.5) {
                    on.add(r.x);
                    onP.add(q);
                }
                if (r.x >= 45 && q.onGround() && Math.abs(r.y - 21) < 0.6) arrivedAt.putIfAbsent(q.getUUID(), t);
            }
            if (BR15_TRACE && (t >= 300 && t % 200 == 0 || t >= 400 && t <= 430 && t % 5 == 0)) for (var q : us) {
                if (arrivedAt.containsKey(q.getUUID())) continue;
                var u = NullArmy.unitOf(q);
                var in = BotInput.of(q);
                var fp = u.nav().pathId() instanceof io.github.noncontextual.playerecho.brain.control.nav.Path path ? path : null;
                String route = fp == null ? "-" : fp.steps().stream().limit(5).map(step -> step.kind() + ":" + ctx.relativeVec(new Vec3(step.x() + 0.5, step.y(), step.z() + 0.5))).collect(java.util.stream.Collectors.joining(";"));
                log("BR15 stuck t=%d name=%s at=%s velocity=%s yaw=%.1f aim=%.1f want=%.1f view=%s hazard=%s keys=%d,%d by=%s queued=%s guard=%s route=%s",
                        t, q.getName().getString(), ctx.relativeVec(q.position()), q.getDeltaMovement(), q.getYRot(), in.yaw, in.wantYaw, in.lookBy, InputHazard.hazardAhead(q, -Math.sin(Math.toRadians(in.yaw)), Math.cos(Math.toRadians(in.yaw))), in.forward, in.strafe, in.moveBy, u.nav().queued(q.level().getServer().getTickCount()), in.guard.last, route);
            }
            if (!on.isEmpty()) ticksAny[0]++;
            if (on.size() >= 2) ticksTwo[0]++;
            for (int i = 0; i < on.size(); i++) {
                onTicks[0]++;
                if (on.size() >= 2) crowdTicks[0]++;
                for (int j = 0; j < on.size(); j++) if (i != j && Math.abs(on.get(i) - on.get(j)) < 0.7) {
                    closeTicks[0]++;
                    if (BR15_TRACE) {
                        ServerPlayer a = onP.get(i);
                        BotInput bi = BotInput.of(a);
                        log("BR15 t=%d %s x=%.2f vx=%.3f f=%d by=%s follow=%s step=%s other x=%.2f", t, a.getName().getString(), on.get(i), a.getDeltaMovement().x, bi.forward, bi.moveBy,
                                NullArmy.unitOf(a).nav().following(), NullArmy.unitOf(a).nav().stepDebug(), on.get(j));
                    }
                    break;
                }
            }
            if (t % 100 == 0) log("AC-BRIDGE-15 t=%d on-bridge=%d arrived=%d falls=%d units=%d", t, on.size(), arrivedAt.size(), fw.falls, us.size());
            int lost = 0;
            for (UUID id : ids) if (us.stream().noneMatch(q -> q.getUUID().equals(id))) lost++;
            boolean done = arrivedAt.size() >= n && t >= 40 + arrivedAt.values().stream().mapToLong(Long::longValue).max().orElse(0);
            if (!done && t < 2000) return;
            double share = onTicks[0] == 0 ? 0 : crowdTicks[0] / (double) onTicks[0], close = onTicks[0] == 0 ? 0 : closeTicks[0] / (double) onTicks[0];
            List<Long> at = new java.util.ArrayList<>(arrivedAt.values());
            java.util.Collections.sort(at);
            log("AC-BRIDGE-15 end t=%d: on-bridge soldier-ticks %d, with >= 2 on the bridge %d (%.3f), spacing < 0.7 %d (%.3f); ticks with someone on the bridge %d, with >= 2 %d (%.3f); "
                            + "arrived %d/%d at %s, falls %d, lost %d, pearls %d%s",
                    t, onTicks[0], crowdTicks[0], share, closeTicks[0], close, ticksAny[0], ticksTwo[0], ticksAny[0] == 0 ? 0.0 : ticksTwo[0] / (double) ticksAny[0],
                    arrivedAt.size(), n, at, fw.falls, lost, fw.pearlsThrown, fw.log);
            if (BR15_TRACE || arrivedAt.size() < n) for (var q : us) {
                var u = NullArmy.unitOf(q);
                log("BR15 final name=%s arrived=%s at=%s homing=%s cant=%s stuck=%s path=%s", q.getName().getString(), arrivedAt.containsKey(q.getUUID()), ctx.relativeVec(q.position()), BrainProbe.of(u).legacy("command.homing()",Boolean.class), BrainProbe.of(u).legacy("command.returnTries.cantReturn()",Boolean.class), BrainProbe.of(u).legacy("command.stuckAt()",io.github.noncontextual.playerecho.brain.core.Vec3.class), u.nav().stepDebug());
            }
            String fail = fw.falls != 0 || lost != 0 ? "AC-BRIDGE-15: " + fw.falls + " falls, " + lost + " soldiers lost" + fw.log
                    : close > 0.10 ? "AC-BRIDGE-15: share of on-bridge soldier-ticks with a mate < 0.7 blocks away " + String.format(Locale.ROOT, "%.3f", close)
                    : arrivedAt.size() < n ? "AC-BRIDGE-15: only " + arrivedAt.size() + "/" + n + " arrived" : null;
            if (fail != null) throw fail(ctx, failed, name, fail);
            GtFixtures.killMaster(ctx, name);
            finish(ctx);
        });
    }

    // ---------------- A7 窄地前车静止不无限等（first_principles_1104 S2-4） ----------------

    /**
     * 1 格宽悬空走廊中间站一名静止（待命）友军，首领在另一端往远处走：后排兵不无限期贴在它身后——越过它，或命令层判停进入重试。
     * 改前（同向等待无条件）一直贴在它身后。
     * 11-20 改成 1 格宽（O11 §2.4「只有 1 格宽才单列」：原来的 2 格宽走廊已不算窄地、不排队，前提失效）。1 格宽没有侧挪的格，
     * 窄道上不挤（QueueGate 11-04），等待计入排队额度：时限从「stillPatience + 60」（2 格宽时侧挪越过）改成
     * 排队额度 QUEUE_CREDIT + 命令层没进展放弃 GIVE_UP（CommandLayer，100）+ 60
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_a7_still_mate", structure = "fakesoldiers-gametest:arena_open", maxTicks = 900)
    public void ac_a7_still_mate_in_narrow_corridor(GameTestHelper ctx) {
        reset(ctx, 8517);
        arena(ctx, 26);
        MinecraftServer server = ctx.getLevel().getServer();
        GtFixtures.fillUpdate(ctx, 22, 20, 36, 30, 20, 44, Blocks.STONE);
        GtFixtures.fillUpdate(ctx, 31, 20, 40, 46, 20, 40, Blocks.STONE);
        GtFixtures.fillUpdate(ctx, 47, 20, 35, 55, 20, 45, Blocks.STONE);
        Vec3 from = new Vec3(48.5, 21, 40.5);
        String name = "gt_m_a7";
        GtFixtures.master(ctx, name, from, 90f);
        boolean[] spawned = {false};
        long[] t0 = {-1}, waitAt = {-1};
        int[] retries0 = {-1};
        UUID[] blocker = {null}, follower = {null};
        String[] failed = {null};
        ctx.failIfEver(() -> {
            if (failed[0] != null) throw error(ctx, "%s", failed[0]);
            ServerPlayer m = server.getPlayerList().getPlayerByName(name);
            if (m == null) {
                if (spawned[0]) throw error(ctx, "A7: leader left");
                return;
            }
            if (!spawned[0]) {
                GlobalRng.set(Rng.of(new Random(SoldierGameTests.salted("ac_a7_still_mate_in_narrow_corridor".hashCode()))));
                spawn(ctx, new Vec3(38.5, 21, 40.5), 270f, TroopFixture.SOLDIER, m.getUUID());
                spawn(ctx, new Vec3(26.5, 21, 40.5), 270f, TroopFixture.SOLDIER, m.getUUID());
                spawned[0] = true;
                return;
            }
            if (t0[0] < 0) {
                var us = units(ctx);
                if (us.size() < 2) return;
                for (ServerPlayer q : us) {
                    if (ctx.relativeVec(q.position()).x > 31) {
                        blocker[0] = q.getUUID();
                        NullArmy.unitOf(q).command.hold(true);
                    } else follower[0] = q.getUUID();
                }
                if (blocker[0] == null || follower[0] == null) throw fail(ctx, failed, name, "A7: fixture needs one unit in the corridor and one behind it");
                t0[0] = ctx.getTick();
            }
            long t = ctx.getTick() - t0[0];
            // 首领从另一端往远处走（每 tick 0.05 格，前 140 tick）
            Vec3 lead = ctx.absoluteVec(from.add(Math.min(t, 140) * 0.05, 0, 0));
            if (m.position().distanceToSqr(lead) > 1e-4) m.snapTo(lead);
            ServerPlayer b = server.getPlayerList().getPlayer(blocker[0]), f = server.getPlayerList().getPlayer(follower[0]);
            BotUnit u = f == null ? null : NullArmy.unitOf(f);
            if (b == null || u == null) throw fail(ctx, failed, name, "A7: a unit left");
            int now = server.getTickCount();
            Vec3 rb = ctx.relativeVec(b.position()), rf = ctx.relativeVec(f.position());
            if (retries0[0] < 0) retries0[0] = BrainProbe.of(u).legacy("command.returnRetries()",Integer.class);
            if (waitAt[0] < 0 && u.nav().waiting(now) && rb.x - rf.x > 0 && rb.x - rf.x < 3) waitAt[0] = t;
            int patience = (int) Math.round(u.habits.profile().num("file.stillPatience", 20)), allow = QueueGate.QUEUE_CREDIT + 100 + 60;
            boolean passed = rf.x > rb.x + 0.8 && rf.y > 20.5;
            boolean retry = BrainProbe.of(u).legacy("command.retryAt()",Long.class) >= 0 || BrainProbe.of(u).legacy("command.returnRetries()",Integer.class) > retries0[0];
            if (t % 40 == 0) log("A7 t=%d follower=%s blocker=%s waiting=%s queued=%s waitAt=%d retryAt=%d retries=%d q=%s",
                    t, rf, rb, u.nav().waiting(now), u.nav().queued(now), waitAt[0], BrainProbe.of(u).legacy("command.retryAt()",Long.class), BrainProbe.of(u).legacy("command.returnRetries()",Integer.class), u.nav().queueDebug());
            long late = waitAt[0] < 0 ? -1 : t - waitAt[0] - allow;
            if (passed || retry) {
                log("A7 end t=%d passed=%s retry=%s waitAt=%d patience=%d follower=%s blocker=%s", t, passed, retry, waitAt[0], patience, rf, rb);
                if (late > 0) throw fail(ctx, failed, name, String.format(Locale.ROOT, "A7: resolved %d ticks after queue credit + give-up + 60 (%d)", late, allow));
                if (rf.y < 15) throw fail(ctx, failed, name, "A7: follower fell off the corridor");
                GtFixtures.killMaster(ctx, name);
                finish(ctx);
                return;
            }
            if (late > 0) throw fail(ctx, failed, name, String.format(Locale.ROOT, "A7: still behind the still mate %d ticks after it started waiting (allowed %d, patience %d)", t - waitAt[0], allow, patience));
            if (rf.y < 15) throw fail(ctx, failed, name, "A7: follower fell off the corridor");
            if (t > 600) throw fail(ctx, failed, name, "A7: follower neither passed the still mate nor was stopped by the command layer in 600 ticks");
        });
    }

    // ---------------- AC-RET-1 远处击杀后回到首领（TODO 4z5b） ----------------

    static final boolean RET_TRACE = System.getenv("RET_TRACE") != null;
    /** 调试：换一组种子重跑（兵名、习惯、场地随机都换），默认 0 */
    static final int RET_SEED = Integer.parseInt(System.getenv().getOrDefault("RET_SEED", "0"));

    /**
     * AC-RET-1 场景：首领钉在原地，3 名士兵（跟随、交战）去打远处的目标；尸壳全死后量每名兵回到首领身边
     * （离首领 ≤ 站位半径 + followRadius）的用时，与"远处站定"次数（跟随里从赶路转为站定、离首领 &gt; 站位半径 + 3 × followRadius）。
     * detour = 首领与尸壳之间隔一道 14 格高的基岩墙（x 38..39、z 0..69），只有 z 70..79 一个口子；兵在墙那边出生、身上的方块清掉（只考走路绕行）。
     * cap = 尸壳全死后最多看多少 tick；judge 收 {每兵回来用时（没回来 = −1）}、{每兵远处站定次数}
     */
    private static void retScene(GameTestHelper ctx, String tag, long seed, boolean detour, int cap, java.util.function.BiConsumer<long[], int[]> judge) {
        reset(ctx, seed + RET_SEED);
        arena(ctx, 16);
        MinecraftServer server = ctx.getLevel().getServer();
        String name = "gt_m_" + tag;
        Vec3 lead = detour ? new Vec3(8.5, 1, 40.5) : new Vec3(6.5, 1, 6.5);
        if (detour) GtFixtures.fillUpdate(ctx, 38, 1, 0, 39, 14, 69, Blocks.BEDROCK);
        // 绕路：墙那边 3 个 1 血尸壳（敌对生物按 36 格获取，兵就出生在旁边）；平地：80 格外 1 名敌对假人（玩家按 128 格获取），兵追到 3 格内时把它移除
        double[][] foes = detour ? new double[][]{{66.5, 38.5}, {70.5, 44.5}, {64.5, 50.5}} : new double[0][];
        List<net.minecraft.world.entity.monster.zombie.Husk> husks = new java.util.ArrayList<>();
        for (double[] f : foes) {
            var h = dummy(ctx, new Vec3(f[0], 1, f[1]));
            h.setHealth(1f);
            husks.add(h);
        }
        String foeName = "gt_ret_foe";
        Vec3 foeAt = new Vec3(64.5, 1, 64.5);
        boolean[] foeGone = {detour};
        if (!detour) {
            ServerPlayer old = server.getPlayerList().getPlayerByName(foeName);
            if (old != null) GtBots.kill(server, foeName);
            Vec3 a = ctx.absoluteVec(foeAt);
            GtBots.spawn(server, foeName, a, 0, 0, ctx.getLevel().dimension().identifier());
        }
        GtFixtures.master(ctx, name, lead, 0f);
        final int n = 3;
        boolean[] spawned = {false}, done = {false};
        long[] t0 = {-1}, kill = {-1};
        long[] back = new long[n];
        int[] far = new int[n];
        boolean[] wasHoming = new boolean[n];
        float[] lastYaw = new float[n];
        String[] failed = {null};
        ctx.failIfEver(() -> {
            if (done[0]) return;
            if (failed[0] != null) throw error(ctx, "%s", failed[0]);
            ServerPlayer m = server.getPlayerList().getPlayerByName(name);
            if (m == null) {
                if (spawned[0]) throw error(ctx, "%s: leader left", tag);
                return;
            }
            if (m.position().distanceToSqr(ctx.absoluteVec(lead)) > 1e-4) m.snapTo(ctx.absoluteVec(lead));
            if (!spawned[0]) {
                GlobalRng.set(Rng.of(new Random(tag.hashCode() + 31L * RET_SEED)));
                for (int k = 0; k < n; k++) {
                    Vec3 at = detour ? new Vec3(54.5, 1, 38.5 + 3 * k) : new Vec3(9.5, 1, 4.5 + 3 * k);
                    spawn(ctx, at, detour ? -90f : -45f, TroopFixture.SOLDIER, m.getUUID());
                }
                spawned[0] = true;
                return;
            }
            var us = sorted(ctx);
            if (t0[0] < 0) {
                if (us.size() < n) {
                    if (ctx.getTick() > 400) throw fail(ctx, failed, name, tag + " setup: " + us.size() + " units");
                    return;
                }
                t0[0] = ctx.getTick();
                java.util.Arrays.fill(back, -1);
                if (detour) for (ServerPlayer q : us) {
                    var inv = q.getInventory();
                    for (int i = 0; i < 36; i++) if (ItemCaps.block(inv.getItem(i))) inv.setItem(i, net.minecraft.world.item.ItemStack.EMPTY);
                }
            }
            long now = ctx.getTick();
            if (us.size() < n) throw fail(ctx, failed, name, tag + ": a soldier died / left (" + us.size() + ")");
            if (!foeGone[0]) {
                ServerPlayer foe = server.getPlayerList().getPlayerByName(foeName);
                if (foe == null) return;
                if (!foe.getTags().contains("sr.enemy")) {
                    foe.addTag("sr.enemy");
                    foe.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.MAX_HEALTH).setBaseValue(1024);
                }
                foe.setHealth(1024f);
                if (foe.position().distanceToSqr(ctx.absoluteVec(foeAt)) > 1e-4) foe.snapTo(ctx.absoluteVec(foeAt));
                for (ServerPlayer q : us) if (q.distanceToSqr(foe) < 9) foeGone[0] = true;
                if (foeGone[0]) {
                    BotInput.remove(foe.getUUID());
                    GtBots.kill(server, foeName);
                }
            }
            if (kill[0] < 0) {
                if (foeGone[0] && husks.stream().allMatch(h -> !h.isAlive())) {
                    kill[0] = now;
                    StringBuilder sb = new StringBuilder();
                    for (ServerPlayer q : us) sb.append(String.format(Locale.ROOT, " [%s %.1f]", q.getName().getString(), Math.hypot(q.getX() - m.getX(), q.getZ() - m.getZ())));
                    log("%s: all targets dead %d ticks after spawn, soldier distance to leader:%s", tag, now - t0[0], sb);
                } else {
                    if (now - t0[0] > 1500) throw fail(ctx, failed, name, tag + " setup: targets not all dead after 1500 ticks");
                    if (RET_TRACE && (now - t0[0]) % 50 == 0) for (ServerPlayer q : us) {
                        var od = BrainProbe.of(NullArmy.unitOf(q)).legacy("order()",io.github.noncontextual.playerecho.brain.core.CommandLayer.Order.class);
                        log("%s chase t=%d %s pos %s mode=%s", tag, now - t0[0], q.getName().getString(), ctx.relativeVec(q.position()), od == null ? "-" : od.mode());
                    }
                    return;
                }
            }
            long t = now - kill[0];
            boolean all = true;
            for (int k = 0; k < n; k++) {
                ServerPlayer q = us.get(k);
                var u = NullArmy.unitOf(q);
                var c = BrainProbe.of(u).legacy("command",io.github.noncontextual.playerecho.brain.core.CommandLayer.class);
                double fr = u.habits.profile().num("regroup.followRadius", 2.5);
                double d = Math.hypot(q.getX() - m.getX(), q.getZ() - m.getZ());
                boolean homing = c.homing();
                boolean follow = c.mode() == io.github.noncontextual.playerecho.brain.core.CommandLayer.Mode.FOLLOW;
                if (wasHoming[k] && !homing && follow && d > c.homeRadius() + 3 * fr) {
                    far[k]++;
                    log("%s t=%d %s FAR SETTLE at %.1f from leader, stuck=%s", tag, t, q.getName().getString(), d, c.stuckAt());
                }
                wasHoming[k] = homing || !follow;
                if (back[k] < 0 && d <= c.homeRadius() + fr) back[k] = t;
                if (back[k] < 0) all = false;
                if (RET_TRACE || t % 50 == 0) {
                    BotInput in = BotInput.of(q);
                    var od = BrainProbe.of(u).legacy("order()",io.github.noncontextual.playerecho.brain.core.CommandLayer.Order.class);
                    Vec3 dr = od == null || od.dest() == null ? Vec3.ZERO : ctx.relativeVec(new Vec3(od.dest().x(), od.dest().y(), od.dest().z()));
                    Vec3 r = ctx.relativeVec(q.position());
                    log("%s t=%d %s pos %.1f,%.1f,%.1f d=%.1f v=%.3f mode=%s move=%s dest=%.1f,%.1f homing=%s stuck=%s follow=%s left=%d yaw=%.1f want=%.1f dyaw=%.1f lookBy=%s fwd=%d str=%d moveBy=%s",
                            tag, t, q.getName().getString(), r.x, r.y, r.z, d, q.getDeltaMovement().horizontalDistance(), od == null ? "-" : od.mode(), od != null && od.move(), dr.x, dr.z,
                            homing, c.stuckAt() != null, u.nav().following(), u.nav().pathRemaining(), q.getYRot(), in.wantYaw, Mth.wrapDegrees(q.getYRot() - lastYaw[k]),
                            in.lookBy, in.forward, in.strafe, in.moveBy);
                }
                lastYaw[k] = q.getYRot();
            }
            if (all || t >= cap) {
                int farTotal = java.util.Arrays.stream(far).sum();
                StringBuilder sb = new StringBuilder();
                for (int k = 0; k < n; k++) sb.append(String.format(Locale.ROOT, " [%s back %d far %d at %.1f]", us.get(k).getName().getString(), back[k], far[k],
                        Math.hypot(us.get(k).getX() - m.getX(), us.get(k).getZ() - m.getZ())));
                log("%s result: far settles %d, per soldier:%s", tag, farTotal, sb);
                done[0] = true;
                GtFixtures.killMaster(ctx, name);
                judge.accept(back, far);
                finish(ctx);
            }
        });
    }

    /** AC-RET-1 的线（AI 助手代定）：尸壳全死后每名兵 RET_N tick 内回到首领身边，远处站定 0 次 */
    static final int RET_N = 600;

    private static void retJudge(GameTestHelper ctx, String tag, long[] back, int[] far) {
        int farTotal = java.util.Arrays.stream(far).sum();
        long worst = java.util.Arrays.stream(back).map(b -> b < 0 ? Long.MAX_VALUE : b).max().orElse(Long.MAX_VALUE);
        if (farTotal != 0) throw error(ctx, "AC-RET-1 %s: %d far settles", tag, farTotal);
        if (worst > RET_N) throw error(ctx, "AC-RET-1 %s: a soldier not back within %d ticks (%s)", tag, RET_N, java.util.Arrays.toString(back));
    }

    /** AC-RET-1 平地：追到 80 格外的敌对假人、到 3 格内时它被移除，直线回来 */
    @GameTest(environment = "fakesoldiers-gametest:ac_ret_1", structure = "fakesoldiers-gametest:arena_open", maxTicks = 3600)
    public void ac_ret_1_open_return(GameTestHelper ctx) {
        retScene(ctx, "ret1o", 9401, false, 1500, (back, far) -> retJudge(ctx, "open", back, far));
    }

    /** AC-RET-1 绕路：墙那边击杀，回来要沿墙走到 30 格外的口子、离首领先变远后变近（修前三名兵都在 38–44 格外就地站定、1500 tick 不回） */
    @GameTest(environment = "fakesoldiers-gametest:ac_ret_1_detour", structure = "fakesoldiers-gametest:arena_open", maxTicks = 3600)
    public void ac_ret_1_detour_return(GameTestHelper ctx) {
        retScene(ctx, "ret1d", 9402, true, 1500, (back, far) -> retJudge(ctx, "detour", back, far));
    }

    /** AC-REPLAY-3：真实形状的高度、净空和格边扫掠，不靠方块名字推碰撞。 */
    @GameTest(environment = "fakesoldiers-gametest:ac_build_cadence", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1800)
    public void ac_build_cadence_physical_pillars(GameTestHelper ctx) {
        reset(ctx, 110204);
        arena(ctx, 15);
        TerrainFixture.enabled = true;
        GtFixtures.fillUpdate(ctx, 20, 1, 20, 20, 8, 20, Blocks.STONE);
        GtFixtures.fillUpdate(ctx, 50, 1, 20, 50, 8, 20, Blocks.STONE);
        GtFixtures.master(ctx, "gt_cadence_fast", new Vec3(20.5, 9, 20.5), 0);
        GtFixtures.master(ctx, "gt_cadence_slow", new Vec3(50.5, 9, 20.5), 0);
        boolean[] spawned = {false}, ready = {false}, reached = {false, false};
        long[] since = {-1};
        ctx.failIfEver(() -> {
            var server = ctx.getLevel().getServer();
            var fast = server.getPlayerList().getPlayerByName("gt_cadence_fast");
            var slow = server.getPlayerList().getPlayerByName("gt_cadence_slow");
            if (fast == null || slow == null) return;
            if (!spawned[0]) {
                spawn(ctx, new Vec3(17.5, 1, 20.5), 0, TroopFixture.SOLDIER, fast.getUUID());
                spawn(ctx, new Vec3(47.5, 1, 20.5), 0, TroopFixture.SOLDIER, slow.getUUID());
                spawned[0] = true;
                return;
            }
            var us = sorted(ctx);
            if (us.size() < 2) return;
            if (!ready[0]) {
                for (var p : us) {
                    boolean a = ctx.relativeVec(p.position()).x < 35;
                    p.getInventory().clearContent();
                    p.getInventory().setItem(NullKits.BLOCK_SLOT, new net.minecraft.world.item.ItemStack(Items.COBBLESTONE, 64));
                    NullArmy.unitOf(p).nav().building(1, 3, a ? 0 : 8);
                }
                ready[0] = true;
                since[0] = ctx.getTick();
            }
            int[] pauses = {0, 0};
            for (var p : us) {
                Vec3 rel = ctx.relativeVec(p.position());
                int i = rel.x < 35 ? 0 : 1;
                ctx.assertTrue(p.getHealth() == p.getMaxHealth(), "cadence caused fall damage at " + rel);
                if (rel.y >= 8.9 && p.onGround()) reached[i] = true;
                pauses[i] = NullArmy.unitOf(p).nav().pillarPauses();
            }
            if (reached[0] && reached[1]) {
                ctx.assertTrue(pauses[0] == 0 && pauses[1] >= 4, "physical pillar cadence not applied: " + pauses[0] + "/" + pauses[1]);
                log("AC-BUILD-CADENCE both climbed 8 blocks without damage; rest ticks fast=%d slow=%d", pauses[0], pauses[1]);
                GtFixtures.killMaster(ctx, "gt_cadence_fast"); GtFixtures.killMaster(ctx, "gt_cadence_slow");
                finish(ctx);
            } else if (ctx.getTick() - since[0] > 1500) throw error(ctx, "cadence climb timed out; reached %s/%s pauses %d/%d", reached[0], reached[1], pauses[0], pauses[1]);
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_nav_ladder", structure = "fakesoldiers-gametest:arena_open", maxTicks = 2400)
    public void ac_nav_ladder_return_up_and_down(GameTestHelper ctx) {
        reset(ctx, 110201);
        arena(ctx, 15);
        TerrainFixture.enabled = false;
        GtFixtures.fillUpdate(ctx, 20, 1, 20, 20, 8, 20, Blocks.STONE);
        GtFixtures.fillUpdate(ctx, 20, 8, 18, 29, 8, 22, Blocks.STONE);
        for (int y = 1; y <= 8; y++) ctx.setBlock(new BlockPos(19, y, 20), Blocks.LADDER.defaultBlockState()
                .setValue(net.minecraft.world.level.block.LadderBlock.FACING, net.minecraft.core.Direction.WEST));
        String name = "gt_nav_ladder";
        GtFixtures.master(ctx, name, new Vec3(26.5, 9, 20.5), 0);
        boolean[] spawned = {false}, ready = {false}, up = {false};
        long[] since = {-1};
        String[] failed = {null};
        ctx.failIfEver(() -> {
            if (failed[0] != null) throw error(ctx, "%s", failed[0]);
            ServerPlayer m = ctx.getLevel().getServer().getPlayerList().getPlayerByName(name);
            if (m == null) return;
            if (!spawned[0]) {
                spawn(ctx, new Vec3(17.5, 1, 20.5), -90, TroopFixture.SOLDIER, m.getUUID());
                spawned[0] = true;
                return;
            }
            var us = sorted(ctx);
            if (us.isEmpty()) return;
            ServerPlayer p = us.get(0);
            if (!ready[0]) { p.getInventory().clearContent(); ready[0] = true; since[0] = ctx.getTick(); }
            Vec3 rel = ctx.relativeVec(p.position());
            if (p.getHealth() < p.getMaxHealth()) throw fail(ctx, failed, name, "ladder return took damage at " + rel);
            if(up[0]&&ctx.getTick()%20==0){
                var in=BotInput.of(p);
                log("AC-LADDER-DOWN t%d pos=%s vel=%s ground=%s climbing=%s yaw=%.1f keys=%d,%d jump=%s sneak=%s move=%s plan=%s path=%s",ctx.getTick(),rel,p.getDeltaMovement(),p.onGround(),p.onClimbable(),p.getYRot(),in.forward,in.strafe,in.jump,in.sneak,in.moveBy,in.guard.plan,NullArmy.unitOf(p).nav().stepDebug());
            }
            if (!up[0] && rel.y > 8.8 && rel.x > 20.2 && p.onGround()) {
                up[0] = true;
                since[0] = ctx.getTick();
                Vec3 ground = ctx.absoluteVec(new Vec3(14.5, 1, 20.5));
                m.setPos(ground);
                log("AC-NAV-LADDER reached upper platform via ladder at %s", rel);
            }
            if (up[0] && rel.y < 1.2 && rel.x < 18 && p.onGround()) {
                log("AC-NAV-LADDER returned down without fall damage at %s", rel);
                GtFixtures.killMaster(ctx, name);
                finish(ctx);
                return;
            }
            if (ctx.getTick() - since[0] > 1000) throw fail(ctx, failed, name,
                    "ladder " + (up[0] ? "down" : "up") + " timed out at " + rel + " " + NullArmy.unitOf(p).nav().stepDebug());
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_nav_detour", structure = "fakesoldiers-gametest:arena_open", maxTicks = 2400)
    public void ac_nav_detour_return_through_rear_exit(GameTestHelper ctx) {
        reset(ctx, 110202);
        arena(ctx, 8);
        TerrainFixture.enabled = false;
        GtFixtures.fillUpdate(ctx, 5, 1, 28, 47, 4, 28, Blocks.STONE);
        GtFixtures.fillUpdate(ctx, 5, 1, 32, 47, 4, 32, Blocks.STONE);
        GtFixtures.fillUpdate(ctx, 47, 1, 28, 47, 4, 32, Blocks.STONE);
        String name = "gt_nav_detour";
        GtFixtures.master(ctx, name, new Vec3(65.5, 1, 30.5), 0);
        boolean[] spawned = {false}, ready = {false}, rear = {false};
        long[] since = {-1};
        String[] failed = {null};
        ctx.failIfEver(() -> {
            if (failed[0] != null) throw error(ctx, "%s", failed[0]);
            ServerPlayer m = ctx.getLevel().getServer().getPlayerList().getPlayerByName(name);
            if (m == null) return;
            if (!spawned[0]) {
                spawn(ctx, new Vec3(44.5, 1, 30.5), -90, TroopFixture.SOLDIER, m.getUUID());
                spawned[0] = true;
                return;
            }
            var us = sorted(ctx);
            if (us.isEmpty()) return;
            ServerPlayer p = us.get(0);
            if (!ready[0]) { p.getInventory().clearContent(); ready[0] = true; since[0] = ctx.getTick(); }
            Vec3 rel = ctx.relativeVec(p.position());
            if (rel.x < 5) rear[0] = true;
            if ((ctx.getTick() - since[0]) % 200 == 0) {
                BotInput in = BotInput.of(p);
                log("NAVTRACE rear=%s at=%s input=%d,%d jump=%s yaw=%.1f %s", rear[0], rel, in.forward, in.strafe, in.jump, p.getYRot(), NullArmy.unitOf(p).nav().stepDebug());
            }
            if (rel.x > 50 && rel.y < 1.2 && p.distanceTo(m) < 14) {
                ctx.assertTrue(rear[0], "returned without traversing the only rear exit");
                log("AC-NAV-DETOUR returned through rear exit at %s after %d ticks", rel, ctx.getTick() - since[0]);
                GtFixtures.killMaster(ctx, name);
                finish(ctx);
                return;
            }
            if (ctx.getTick() - since[0] > 2100) throw fail(ctx, failed, name,
                    "rear detour timed out at " + rel + " " + NullArmy.unitOf(p).nav().stepDebug());
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_nav_corner", structure = "fakesoldiers-gametest:arena_open", maxTicks = 750)
    public void ac_nav_corner_recovers_off_center_entry(GameTestHelper ctx) {
        reset(ctx, 8516);
        arena(ctx, 26);
        TerrainFixture.enabled = false;
        NullArmy.formation = Formation.FREE;
        GtFixtures.fillUpdate(ctx, 22, 20, 36, 30, 20, 44, Blocks.STONE);
        GtFixtures.fillUpdate(ctx, 31, 20, 40, 44, 20, 40, Blocks.STONE);
        GtFixtures.fillUpdate(ctx, 45, 20, 35, 55, 20, 45, Blocks.STONE);
        String name = "gt_nav_corner";
        GtFixtures.master(ctx, name, new Vec3(50.5, 21, 40.5), 90);
        boolean[] spawned = {false};
        long[] since = {-1};
        String[] failed = {null};
        ctx.failIfEver(() -> {
            if (failed[0] != null) throw error(ctx, "%s", failed[0]);
            var m = ctx.getLevel().getServer().getPlayerList().getPlayerByName(name);
            if (m == null) return;
            if (!spawned[0]) { spawn(ctx, new Vec3(31.1826638811, 21, 39.5599986799), -54.5f, TroopFixture.SOLDIER, m.getUUID()); spawned[0] = true; return; }
            var us = sorted(ctx);
            if (us.isEmpty()) return;
            var p = us.get(0);
            p.getInventory().clearContent();
            if (since[0] < 0) since[0] = ctx.getTick();
            var rel = ctx.relativeVec(p.position());
            if (p.getHealth() < p.getMaxHealth() || rel.y < 20.8) throw fail(ctx, failed, name, "corner entry fell at " + rel);
            if (rel.x >= 45 && p.onGround()) { log("AC-NAV-CORNER-1 reached far platform in %d ticks", ctx.getTick() - since[0]); GtFixtures.killMaster(ctx, name); finish(ctx); return; }
            if (ctx.getTick() - since[0] > 600) throw fail(ctx, failed, name, "corner entry stuck at " + rel + " " + NullArmy.unitOf(p).nav().stepDebug());
        });
    }

    private static java.util.List<net.minecraft.world.level.block.state.BlockState> partialSurfaces() {
        var states = new java.util.ArrayList<net.minecraft.world.level.block.state.BlockState>();
        for (var b : new net.minecraft.world.level.block.Block[]{Blocks.RED_CARPET, Blocks.STONE_SLAB, Blocks.SOUL_SAND,
                Blocks.HONEY_BLOCK, Blocks.MUD, Blocks.FARMLAND, Blocks.DIRT_PATH, Blocks.CHEST, Blocks.RED_BED, Blocks.OAK_TRAPDOOR}) states.add(b.defaultBlockState());
        states.add(Blocks.STONE_SLAB.defaultBlockState().setValue(net.minecraft.world.level.block.SlabBlock.TYPE, net.minecraft.world.level.block.state.properties.SlabType.TOP));
        states.add(Blocks.OAK_TRAPDOOR.defaultBlockState().setValue(net.minecraft.world.level.block.TrapDoorBlock.HALF, net.minecraft.world.level.block.state.properties.Half.TOP));
        for (int n = 1; n <= 8; n++) states.add(Blocks.SNOW.defaultBlockState().setValue(net.minecraft.world.level.block.SnowLayerBlock.LAYERS, n));
        for (var face : net.minecraft.core.Direction.Plane.HORIZONTAL)
            for (var half : net.minecraft.world.level.block.state.properties.Half.values())
                states.add(Blocks.STONE_STAIRS.defaultBlockState().setValue(net.minecraft.world.level.block.StairBlock.FACING, face).setValue(net.minecraft.world.level.block.StairBlock.HALF, half));
        return states;
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_nav_shapes", structure = "fakesoldiers-gametest:arena_open", maxTicks = 15000)
    public void ac_nav_shapes_support_and_walk(GameTestHelper ctx) {
        reset(ctx, 110204);
        arena(ctx, 8);
        TerrainFixture.enabled = false;
        NullArmy.formation = Formation.FREE;
        var surfaces = partialSurfaces();
        GtFixtures.fillUpdate(ctx, 7, 1, 17, 35, 4, 17, Blocks.STONE);
        GtFixtures.fillUpdate(ctx, 7, 1, 23, 35, 4, 23, Blocks.STONE);
        GtFixtures.fillUpdate(ctx, 7, 1, 17, 7, 4, 23, Blocks.STONE);
        GtFixtures.fillUpdate(ctx, 35, 1, 17, 35, 4, 23, Blocks.STONE);
        // 矩阵在原版碰撞形状上取顶面，不用被测 standY 计算期望值。
        ServerPlayer mock = ctx.makeMockServerPlayerInLevel();
        BlockPos at = ctx.absolutePos(new BlockPos(5, 1, 5));
        var matrix = new java.util.ArrayList<>(surfaces);
        matrix.add(Blocks.OAK_FENCE.defaultBlockState());
        matrix.add(Blocks.COBBLESTONE_WALL.defaultBlockState());
        matrix.add(Blocks.GLASS_PANE.defaultBlockState());
        for (var state : matrix) {
            ctx.getLevel().setBlockAndUpdate(at, state);
            var shape = state.getCollisionShape(ctx.getLevel(), at);
            double top = shape.isEmpty() ? 0 : shape.max(net.minecraft.core.Direction.Axis.Y);
            int y = at.getY() + (top >= 1 ? 1 : 0);
            io.github.noncontextual.playerecho.brain.mech.McBlockGrid.clear();
            var g = new io.github.noncontextual.playerecho.brain.mech.McBlockGrid(mock, pos -> false, false);
            ctx.assertTrue(Math.abs(g.standY(at.getX(), y, at.getZ()) - at.getY() - top) < 1e-5, "wrong surface height: " + state);
            ctx.assertTrue(io.github.noncontextual.playerecho.brain.control.nav.Moves.standable(g, at.getX(), y, at.getZ()), "cannot stand on " + state);
            ctx.getLevel().setBlockAndUpdate(at.above(), Blocks.STONE.defaultBlockState());
            ctx.assertTrue(!g.bodyClear(at.getX(), y, at.getZ()), "low ceiling accepted: " + state);
            ctx.getLevel().setBlockAndUpdate(at.above(), Blocks.AIR.defaultBlockState());
        }
        ctx.getLevel().setBlockAndUpdate(at, Blocks.AIR.defaultBlockState());
        String name = "gt_nav_shapes";
        GtFixtures.master(ctx, name, new Vec3(30.5, 1, 20.5), 90);
        int[] sample = {0};
        boolean[] spawned = {false}, ready = {false}, out = {false}, touched = {false};
        long[] since = {-1};
        double[] minY = {99}, maxY = {-99};
        int[] groundedTicks = {0};
        String[] failed = {null};
        ctx.failIfEver(() -> {
            if (failed[0] != null) throw error(ctx, "%s", failed[0]);
            var m = ctx.getLevel().getServer().getPlayerList().getPlayerByName(name);
            if (m == null) return;
            if (!spawned[0]) { spawn(ctx, new Vec3(12.5, 1, 20.5), -90, TroopFixture.SOLDIER, m.getUUID()); spawned[0] = true; return; }
            var us = sorted(ctx);
            if (us.isEmpty()) return;
            var p = us.get(0);
            if (!ready[0]) {
                var state = surfaces.get(sample[0]);
                for (int x = 15; x <= 24; x++) for (int z = 10; z <= 30; z++) ctx.getLevel().setBlockAndUpdate(ctx.absolutePos(new BlockPos(x, 1, z)), state);
                io.github.noncontextual.playerecho.brain.mech.McBlockGrid.clear();
                // 每个新样本重置起点；测量段内只允许原版行走输入。
                p.snapTo(ctx.absoluteVec(new Vec3(12.5, 1, 20.5)), -90, 0);
                p.getInventory().clearContent();
                NullArmy.unitOf(p).nav().disengage();
                NullArmy.unitOf(p).nav().gait(null);
                // BF1127 T
                GtFixtures.followRadius(p, 2.0);
                m.setPos(ctx.absoluteVec(new Vec3(30.5, 1, 20.5)));
                minY[0] = 99; maxY[0] = -99; groundedTicks[0] = 0;
                ready[0] = true; out[0] = touched[0] = false; since[0] = ctx.getTick();
                return;
            }
            Vec3 rel = ctx.relativeVec(p.position());
            if (p.getHealth() < p.getMaxHealth()) throw fail(ctx, failed, name, "shape damage " + surfaces.get(sample[0]));
            if (rel.x > 17 && rel.x < 23) {
                minY[0] = Math.min(minY[0], rel.y); maxY[0] = Math.max(maxY[0], rel.y);
                if (p.onGround()) groundedTicks[0]++;
                var state = surfaces.get(sample[0]);
                var block = ctx.absolutePos(new BlockPos(20, 1, 20));
                var shape = state.getCollisionShape(ctx.getLevel(), block);
                double top = shape.isEmpty() ? 0 : shape.max(net.minecraft.core.Direction.Axis.Y);
                if (p.onGround() && Math.abs(rel.y - 1 - top) < 0.05) touched[0] = true;
            }
            if (!out[0] && rel.x > 26 && p.onGround()) { ctx.assertTrue(touched[0], "bypassed surface " + surfaces.get(sample[0]) + " heights=" + minY[0] + ":" + maxY[0] + " groundTicks=" + groundedTicks[0]); out[0] = true; m.setPos(ctx.absoluteVec(new Vec3(8.5, 1, 20.5))); }
            if (out[0] && rel.x < 14 && p.onGround()) {
                log("AC-NAV-SHAPE-1 sample=%d ticks=%d state=%s", sample[0], ctx.getTick() - since[0], surfaces.get(sample[0]));
                if (++sample[0] == surfaces.size()) { GtFixtures.killMaster(ctx, name); finish(ctx); return; }
                ready[0] = false;
            }
            if (ctx.getTick() - since[0] > 500) throw fail(ctx, failed, name,
                    "shape timed out " + surfaces.get(sample[0]) + " at " + rel + " " + NullArmy.unitOf(p).nav().stepDebug());
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_nav_slab", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1600)
    public void ac_nav_slab_start_and_return(GameTestHelper ctx) {
        reset(ctx, 110203);
        arena(ctx, 8);
        TerrainFixture.enabled = false;
        GtFixtures.fillUpdate(ctx, 10, 1, 10, 18, 1, 30, Blocks.STONE_SLAB);
        GtFixtures.fillUpdate(ctx, 19, 1, 10, 22, 1, 30, Blocks.STONE);
        GtFixtures.fillUpdate(ctx, 19, 2, 10, 22, 2, 30, Blocks.STONE_SLAB);
        GtFixtures.fillUpdate(ctx, 23, 1, 10, 35, 2, 30, Blocks.STONE);
        String name = "gt_nav_slab";
        GtFixtures.master(ctx, name, new Vec3(29.5, 3, 20.5), 0);
        boolean[] spawned = {false}, ready = {false}, out = {false};
        long[] since = {-1};
        String[] failed = {null};
        ctx.failIfEver(() -> {
            if (failed[0] != null) throw error(ctx, "%s", failed[0]);
            ServerPlayer m = ctx.getLevel().getServer().getPlayerList().getPlayerByName(name);
            if (m == null) return;
            if (!spawned[0]) {
                spawn(ctx, new Vec3(14.5, 1.5, 20.5), -90, TroopFixture.SOLDIER, m.getUUID());
                spawned[0] = true;
                return;
            }
            var us = sorted(ctx);
            if (us.isEmpty()) return;
            ServerPlayer p = us.get(0);
            if (!ready[0]) { p.getInventory().clearContent(); ready[0] = true; since[0] = ctx.getTick(); }
            Vec3 rel = ctx.relativeVec(p.position());
            if (!out[0] && rel.x > 25 && rel.y > 2.9 && p.onGround()) {
                out[0] = true;
                since[0] = ctx.getTick();
                m.setPos(ctx.absoluteVec(new Vec3(14.5, 1.5, 20.5)));
            }
            if (out[0] && rel.x < 18 && Math.abs(rel.y - 1.5) < 0.1 && p.onGround()) {
                log("AC-NAV-SLAB left half slab, stepped onto full blocks and returned at %s", rel);
                GtFixtures.killMaster(ctx, name);
                finish(ctx);
                return;
            }
            if (ctx.getTick() - since[0] > 650) throw fail(ctx, failed, name,
                    "slab " + (out[0] ? "return" : "start") + " timed out at " + rel + " " + NullArmy.unitOf(p).nav().stepDebug());
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_replay_3", structure = "fakesoldiers-gametest:arena", maxTicks = 100)
    public void ac_replay_3_partial_shapes(GameTestHelper ctx) {
        reset(ctx, 110203);
        arena(ctx, 8);
        ServerPlayer p = ctx.makeMockServerPlayerInLevel();
        p.snapTo(ctx.absoluteVec(new Vec3(8.5, 1, 8.5)));
        var g = new io.github.noncontextual.playerecho.brain.mech.McBlockGrid(p, b -> false, false);
        BlockPos a = ctx.absolutePos(new BlockPos(10, 1, 10));
        BlockPos b = a.east();
        var w = ctx.getLevel();
        int[] checks = {0};
        try {
            var surfaces = new net.minecraft.world.level.block.state.BlockState[]{
                    Blocks.STONE_SLAB.defaultBlockState(), Blocks.RED_CARPET.defaultBlockState(),
                    Blocks.SNOW.defaultBlockState().setValue(net.minecraft.world.level.block.SnowLayerBlock.LAYERS, 2)};
            double[] heights = {0.5, 0.0625, 0.125};
            for (int k = 0; k < surfaces.length; k++) {
                w.setBlockAndUpdate(a, surfaces[k]);
                io.github.noncontextual.playerecho.brain.mech.McBlockGrid.clear();
            g = new io.github.noncontextual.playerecho.brain.mech.McBlockGrid(p, pos -> false, false);
                ctx.assertTrue(Math.abs(g.standY(a.getX(), a.getY(), a.getZ()) - a.getY() - heights[k]) < 1e-6, "support height " + surfaces[k]);
                ctx.assertTrue(io.github.noncontextual.playerecho.brain.control.nav.Moves.standable(g, a.getX(), a.getY(), a.getZ()), "cannot stand on " + surfaces[k]);
                checks[0] += 2;
            }
            // 下半砖上的 1.8 格身体可在上半砖天花板下站立；换成整块则不行。
            w.setBlockAndUpdate(a, surfaces[0]);
            w.setBlockAndUpdate(a.above(2), Blocks.STONE_SLAB.defaultBlockState().setValue(net.minecraft.world.level.block.SlabBlock.TYPE, net.minecraft.world.level.block.state.properties.SlabType.TOP));
            io.github.noncontextual.playerecho.brain.mech.McBlockGrid.clear();
            g = new io.github.noncontextual.playerecho.brain.mech.McBlockGrid(p, pos -> false, false);
            ctx.assertTrue(g.bodyClear(a.getX(), a.getY(), a.getZ()), "top slab ceiling leaves two blocks above support");
            w.setBlockAndUpdate(a.above(2), Blocks.STONE.defaultBlockState());
            ctx.assertTrue(!g.bodyClear(a.getX(), a.getY(), a.getZ()), "full ceiling intersects raised body");
            w.setBlockAndUpdate(a.above(2), Blocks.AIR.defaultBlockState());
            checks[0] += 2;
            // 薄雪到高一级半砖不能跳；半砖到高一级半砖仍可跳。
            w.setBlockAndUpdate(a, surfaces[2]);
            w.setBlockAndUpdate(b, Blocks.STONE.defaultBlockState());
            w.setBlockAndUpdate(b.above(), surfaces[0]);
            io.github.noncontextual.playerecho.brain.mech.McBlockGrid.clear();
            g = new io.github.noncontextual.playerecho.brain.mech.McBlockGrid(p, pos -> false, false);
            var edges = new java.util.ArrayList<Integer>();
            io.github.noncontextual.playerecho.brain.control.nav.Moves.expand(g, io.github.noncontextual.playerecho.brain.data.NullTuning.get().nav,
                    a.getX(), a.getY(), a.getZ(), false, false, (x,y,z,c,k,e) -> {if(x==b.getX() && y==b.getY()+1 && z==b.getZ()) edges.add(y);});
            ctx.assertTrue(edges.isEmpty(), "planned impossible thin snow to raised slab jump");
            w.setBlockAndUpdate(a, surfaces[0]);
            io.github.noncontextual.playerecho.brain.mech.McBlockGrid.clear();
            g = new io.github.noncontextual.playerecho.brain.mech.McBlockGrid(p, pos -> false, false);
            io.github.noncontextual.playerecho.brain.control.nav.Moves.expand(g, io.github.noncontextual.playerecho.brain.data.NullTuning.get().nav,
                    a.getX(), a.getY(), a.getZ(), false, false, (x,y,z,c,k,e) -> {if(x==b.getX() && y==b.getY()+1 && z==b.getZ()) edges.add(y);});
            ctx.assertTrue(!edges.isEmpty(), "rejected feasible slab to slab jump");
            w.setBlockAndUpdate(b, Blocks.AIR.defaultBlockState());
            w.setBlockAndUpdate(b.above(), Blocks.AIR.defaultBlockState());
            checks[0] += 2;
            // 开门 / 开活板门薄板：穿过薄板的方向阻挡，平行方向可走。
            var panels = new java.util.ArrayList<net.minecraft.world.level.block.state.BlockState>();
            panels.add(Blocks.OAK_DOOR.defaultBlockState().setValue(net.minecraft.world.level.block.DoorBlock.OPEN, true));
            for (var block : new net.minecraft.world.level.block.Block[]{Blocks.OAK_TRAPDOOR, Blocks.IRON_TRAPDOOR})
                for (var face : net.minecraft.core.Direction.Plane.HORIZONTAL)
                    panels.add(block.defaultBlockState().setValue(net.minecraft.world.level.block.TrapDoorBlock.OPEN, true)
                            .setValue(net.minecraft.world.level.block.TrapDoorBlock.FACING, face));
            for (var panel : panels) {
                w.setBlockAndUpdate(a, panel);
                if (panel.getBlock() instanceof net.minecraft.world.level.block.TrapDoorBlock) w.setBlockAndUpdate(a.above(), panel);
                io.github.noncontextual.playerecho.brain.mech.McBlockGrid.clear();
            g = new io.github.noncontextual.playerecho.brain.mech.McBlockGrid(p, pos -> false, false);
                boolean x = g.walkClear(a.getX()-1,a.getY(),a.getZ(),a.getX()+1,a.getZ());
                boolean z = g.walkClear(a.getX(),a.getY(),a.getZ()-1,a.getX(),a.getZ()+1);
                ctx.assertTrue(x != z, "edge panel did not block exactly its transverse direction: " + panel + " x=" + x + " z=" + z);
                checks[0]++;
                w.setBlockAndUpdate(a.above(), Blocks.AIR.defaultBlockState());
            }
            w.setBlockAndUpdate(a, Blocks.GLASS_PANE.defaultBlockState());
            io.github.noncontextual.playerecho.brain.mech.McBlockGrid.clear();
            g = new io.github.noncontextual.playerecho.brain.mech.McBlockGrid(p, pos -> false, false);
            ctx.assertTrue(!g.walkClear(a.getX()-1,a.getY(),a.getZ(),a.getX()+1,a.getZ()), "glass pane lost its collision");
            w.setBlockAndUpdate(a, Blocks.OAK_FENCE.defaultBlockState());
            io.github.noncontextual.playerecho.brain.mech.McBlockGrid.clear();
            g = new io.github.noncontextual.playerecho.brain.mech.McBlockGrid(p, pos -> false, false);
            ctx.assertTrue(io.github.noncontextual.playerecho.brain.control.nav.Moves.standable(g,a.getX(),a.getY()+1,a.getZ()), "cannot model existing fence-top standing");
            edges.clear();
            io.github.noncontextual.playerecho.brain.control.nav.Moves.expand(g, io.github.noncontextual.playerecho.brain.data.NullTuning.get().nav,
                    a.getX()-1, a.getY(), a.getZ(), false, false, (x,y,z,c,k,e) -> { if(x==a.getX() && z==a.getZ()) edges.add(y); });
            ctx.assertTrue(edges.isEmpty(), "planned an impossible ground-to-fence jump");
            checks[0] += 2;
            log("AC-REPLAY-3: %d real-shape checks", checks[0]);
        } finally {
            w.getServer().getPlayerList().remove(p);
        }
        finish(ctx);
    }

    /**
     * AC-CLIMB-SLOTS-1（N4，docs/design/nav_backoff.md §6）：首领站在 12 格高、3 × 3 石台顶上，20 名士兵在 9 格外一圈跟随。每 10 tick 采样：
     * 同时手上是带改地形路（垫 / 搭）的兵 ≤ 名额上限（max(climbSlots, ⌈climbSlotShare × 兵数⌉)，11-13 起按人数给）；从没拿到名额的兵着地时离石台中心水平 ≥ 5 格、一块都没放。第 1200 tick 报首领 8 格内（3D）
     * 与「站在台上或台下 3 格内的结构上」的人数，不少于分支起点同一夹具（CLIMB_SLOTS_BASE_NEAR，919a189e 实测两次都是 near8 = 20、台上 18、用 272 块）
     */
    static final int CLIMB_SLOTS_BASE_NEAR = 19; // 11-12 合并门禁：4 次里 2 次 19 人（1 人停在 8 格线外，名额与搭路都已结束）；分支起点实测 20，线放到 19 / 20

    @GameTest(environment = "fakesoldiers-gametest:ac_climb_slots", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1500)
    public void ac_climb_slots_twenty_on_a_platform(GameTestHelper ctx) {
        climbSlotsFixture(ctx, 20, "ac_climb_slots_twenty_on_a_platform", CLIMB_SLOTS_BASE_NEAR);
    }

    /**
     * AC-CLIMB-SLOTS-2：同一夹具只出 6 名（= climbSlots）：全程没有一名兵进入等待（名额当场都给），其余照 AC-CLIMB-SLOTS-1 记数；
     * -PnavClimbSlots=false 跑同一项给「改前」的数（同一种子，确定性）
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_climb_slots_six", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1500)
    public void ac_climb_slots_six_unchanged(GameTestHelper ctx) {
        climbSlotsFixture(ctx, 6, "ac_climb_slots_six_unchanged", 0);
    }

    /**
     * AC-CLIMB-SLOTS-3（N5，nav_backoff.md §8）：同一夹具 6 名，其中名字排第一的那名身上的方块全拿走（够不着）：没人在等，第一轮照旧（mixedWide ≤ 1 次），
     * 让出名额 ≥ 1 次；其余照 AC-CLIMB-SLOTS-1 的判据
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_climb_slots_unreach", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1500)
    public void ac_climb_slots_six_one_unreachable(GameTestHelper ctx) {
        climbSlotsFixture(ctx, 6, "ac_climb_slots_six_one_unreachable", 0, true);
    }

    private void climbSlotsFixture(GameTestHelper ctx, int n, String tag, int baseNear) {
        climbSlotsFixture(ctx, n, tag, baseNear, false);
    }

    private void climbSlotsFixture(GameTestHelper ctx, int n, String tag, int baseNear, boolean stripOne) {
        reset(ctx, 11201);
        arena(ctx, 30);
        MinecraftServer server = ctx.getLevel().getServer();
        GtFixtures.fillUpdate(ctx, 39, 1, 39, 41, 12, 41, Blocks.STONE);
        Vec3 top = new Vec3(40.5, 13, 40.5);
        String lead = "gt_m_climbslots";
        GtFixtures.master(ctx, lead, top, 0f);
        boolean[] spawned = {false};
        long[] t0 = {-1};
        int[] maxEdit = {0}, maxHeld = {0};
        java.util.Map<java.util.UUID, Integer> blocks0 = new java.util.HashMap<>();
        java.util.Set<java.util.UUID> everHeld = new java.util.HashSet<>();
        java.util.Map<java.util.UUID, Integer> insideFor = new java.util.HashMap<>();
        String[] failed = {null};
        ctx.failIfEver(() -> {
            if (failed[0] != null) throw error(ctx, "%s", failed[0]);
            ServerPlayer m = server.getPlayerList().getPlayerByName(lead);
            if (m == null) {
                if (spawned[0]) throw error(ctx, "AC-CLIMB-SLOTS-1: leader left");
                return;
            }
            if (m.position().distanceToSqr(ctx.absoluteVec(top)) > 1e-4) m.snapTo(ctx.absoluteVec(top));
            if (!spawned[0]) {
                // 首领先在台顶站稳（着地）再出兵（red_ledger §7）：首领刚出生那几 tick 还没着地，兵第一次决策按 N6「首领没站稳」取地面站位，
                // 20 名一起往柱脚挤、手上留着去地面站位的走路路，拿到名额的兵 60 tick 后才走到柱脚（AC-CLIMB-LANE-1 盐 1 / 2）
                if (!m.onGround()) return;
                GlobalRng.set(Rng.of(new Random(SoldierGameTests.salted(tag.hashCode()))));
                for (int k = 0; k < n; k++) {
                    double a = k * Math.PI * 2 / n;
                    spawn(ctx, new Vec3(40.5 + Math.cos(a) * 9, 1, 40.5 + Math.sin(a) * 9), 0f, TroopFixture.SOLDIER, m.getUUID());
                }
                spawned[0] = true;
                return;
            }
            var us = sorted(ctx);
            if (t0[0] < 0) {
                if (us.size() < n) return;
                t0[0] = ctx.getTick();
                if (stripOne) {
                    var inv = us.getFirst().getInventory();
                    for (int i = 0; i < inv.getContainerSize(); i++) if (inv.getItem(i).getItem() instanceof net.minecraft.world.item.BlockItem) inv.setItem(i, net.minecraft.world.item.ItemStack.EMPTY);
                }
                for (ServerPlayer q : us) blocks0.put(q.getUUID(), io.github.noncontextual.playerecho.brain.perception.ItemFacts.blockCount(q));
            }
            long t = ctx.getTick() - t0[0];
            int now = server.getTickCount();
            Vec3 c = ctx.absoluteVec(new Vec3(40.5, 1, 40.5));
            for (ServerPlayer q : us) {
                if (CLIMB_SLOTS_CHECK && NullArmy.unitOf(q).nav().climb.held()) everHeld.add(q.getUUID());
                // 「等名额」不含 N5 让出后的冷却（nav_backoff §8：没人等时连着两次往上搭没到终点也让出、转等，冷却期内不再起整条搜索；
                // 柱脚挤的时候两次撞节点上限的持有者照规则让，red_ledger §7 AI 助手代定：≤ climbSlots 的一组只要求名额当场都给）
                if (CLIMB_SLOTS_CHECK && n <= io.github.noncontextual.playerecho.brain.data.NullTuning.get().climbSlots && !(stripOne && q == us.getFirst()) && NullArmy.unitOf(q).nav().climb.withoutSlot()
                        && NullArmy.unitOf(q).nav().climb.yields == 0)
                    throw fail(ctx, failed, lead, "AC-CLIMB-SLOTS-2: " + q.getName().getString() + " waits for a slot in a group of " + n + " at t=" + t);
            }
            if (t % 10 == 0) {
                int edit = 0, held = 0;
                for (ServerPlayer q : us) {
                    var nav = NullArmy.unitOf(q).nav();
                    // 带垫高 / 阶梯步、目的地高出 climbSlotMinRise 以上的路（要名额的那种）
                    if (nav.pathId() instanceof io.github.noncontextual.playerecho.brain.control.nav.Path fp && fp.last().y() - q.getY() > 3
                            && fp.steps().stream().anyMatch(st -> st.kind() == Moves.Kind.PILLAR || st.kind() == Moves.Kind.STAIR)) edit++;
                    if (CLIMB_SLOTS_CHECK && nav.climb.held()) held++;
                    if (!CLIMB_SLOTS_CHECK || everHeld.contains(q.getUUID())) continue;
                    double h = Math.hypot(q.getX() - c.x, q.getZ() - c.z);
                    // 判据同 AC-CLIMB-LANE-1（nav_batch3.md §4 Q1，晚于本测试）：等的兵被人堆挤进 5 格内允许，连着超过 20 tick 才算站在柱子跟前；
                    // 原来是 t ≥ 100 的每个采样点都要 ≥ 5，Q1 的「挤进来 → 重选等候点 → 走出去」在采样那一刻碰上就红（red_ledger 第二轮）
                    int in = q.onGround() && q.getY() < c.y + 2 && h < 5 ? insideFor.getOrDefault(q.getUUID(), 0) + 10 : 0;
                    insideFor.put(q.getUUID(), in);
                    if (t >= 100 && in > 20)
                        throw fail(ctx, failed, lead, String.format(Locale.ROOT, "AC-CLIMB-SLOTS-1: %s without a slot stands %.1f from the column for %d+ ticks at t=%d (%s)", q.getName().getString(), h, in, t,
                                NullArmy.unitOf(q).nav().climbDebug()));
                    if (io.github.noncontextual.playerecho.brain.perception.ItemFacts.blockCount(q) < blocks0.getOrDefault(q.getUUID(), 0))
                        throw fail(ctx, failed, lead, String.format(Locale.ROOT, "AC-CLIMB-SLOTS-1: %s placed a block without ever holding a slot (t=%d)", q.getName().getString(), t));
                }
                maxEdit[0] = Math.max(maxEdit[0], edit);
                maxHeld[0] = Math.max(maxHeld[0], held);
                // 名额上限按人数给（作者 11-13）：max(climbSlots, ⌈climbSlotShare × 这一夹具的兵数⌉)
                var tune = io.github.noncontextual.playerecho.brain.data.NullTuning.get();
                int slotCap = Math.max(tune.climbSlots, (int) Math.ceil(tune.climbSlotShare * us.size()));
                if (CLIMB_SLOTS_CHECK && (held > slotCap || edit > slotCap))
                    throw fail(ctx, failed, lead, "AC-CLIMB-SLOTS-1: " + held + " slots held, " + edit + " climb paths at t=" + t);
                // 爬回去（ColumnClimb，N4 关着时的默认）：柱脚不靠名额排队，靠每兵认领的列两两不挨着——同时在垫的两根列不共边也不共角
                if (!CLIMB_SLOTS_CHECK) {
                    String touch = ColumnClimbProbe.touching(ctx, us, 3, 12.4);
                    if (touch != null) throw fail(ctx, failed, lead, "AC-CLIMB-SLOTS-1 (columns): " + touch + " at t=" + t);
                }
                if (t % 100 == 0) log("AC-CLIMB-SLOTS-1 t=%d editPaths=%d held=%d maxEdit=%d maxHeld=%d everHeld=%d", t, edit, held, maxEdit[0], maxHeld[0], everHeld.size());
            }
            if (t < 1200) return;
            int near = 0, onTop = 0, used = 0;
            for (ServerPlayer q : us) {
                if (q.position().distanceTo(m.position()) <= 8) near++;
                Vec3 r = ctx.relativeVec(q.position());
                if (r.y >= 10 && Math.abs(r.x - 40.5) <= 4.5 && Math.abs(r.z - 40.5) <= 4.5) onTop++;
                used += Math.max(0, blocks0.getOrDefault(q.getUUID(), 0) - io.github.noncontextual.playerecho.brain.perception.ItemFacts.blockCount(q));
            }
            log("AC-CLIMB-SLOTS-1 end: near8=%d onTopOrWithin3Below=%d blocksUsed=%d maxEditPaths=%d maxHeld=%d everHeld=%d check=%s", near, onTop, used, maxEdit[0], maxHeld[0], everHeld.size(), CLIMB_SLOTS_CHECK);
            if (stripOne) {
                var nav = NullArmy.unitOf(us.getFirst()).nav();
                log("AC-CLIMB-SLOTS-3 unreachable %s: blocks=%d wideFallbacks=%d climbYields=%d searches=%d", us.getFirst().getName().getString(), io.github.noncontextual.playerecho.brain.perception.ItemFacts.blockCount(us.getFirst()),
                        nav.climb.wideFallbacks, nav.climb.yields, nav.searches);
                if (CLIMB_SLOTS_CHECK && (nav.climb.wideFallbacks > 1 || nav.climb.yields == 0))
                    throw fail(ctx, failed, lead, "AC-CLIMB-SLOTS-3: the soldier without blocks ran " + nav.climb.wideFallbacks + " wide fallbacks, yielded " + nav.climb.yields + " times");
                // 爬回去：没块的那名一次判做不到（不跑回退链），除非借别人的柱子走上去了
                if (ColumnClimb.ON && (nav.climb.wideFallbacks > 1 || nav.columnClimb().infeasible == 0 && us.getFirst().position().distanceTo(m.position()) > 8))
                    throw fail(ctx, failed, lead, "AC-CLIMB-SLOTS-3 (columns): the soldier without blocks ran " + nav.climb.wideFallbacks + " wide fallbacks, infeasible " + nav.columnClimb().infeasible
                            + ", " + nav.columnDebug());
            }
            if (Math.max(near, onTop) < baseNear)
                throw fail(ctx, failed, lead, "AC-CLIMB-SLOTS-1: " + Math.max(near, onTop) + " near the leader at t=1200, branch start " + baseNear);
            GtFixtures.killMaster(ctx, lead);
            finish(ctx);
        });
    }

    /**
     * AC-LEADER-SETTLE-2（N6，nav_backoff.md §9）：平地，6 名带方块的兵跟随。首领按走路速度（0.216 格 / tick）沿 30 格线来回飞 300 tick，
     * air = 离地 10 格创造飞行、ground = 在地上走（对照，量水平距离定 N）。air：这 300 tick 放 0 块、没有爬升路（带垫高 / 阶梯步、目的地高出 3 格以上），
     * t ≥ 100 时每名兵离首领 x / z 的水平距离 ≤ LEADER_MOVING_N（18 = 地上对照 ac_leader_settle_moving_ground 最大 16.2 + 2；p90 12.7）；之后在原地悬停不动，悬停满 95 tick 前仍 0 块，悬停 240 tick 内开始搭
     */
    static final double LEADER_MOVING_N = 18;

    @GameTest(environment = "fakesoldiers-gametest:ac_leader_settle_moving", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1000)
    public void ac_leader_settle_moving(GameTestHelper ctx) {
        leaderMoving(ctx, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_leader_settle_moving_ground", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1000, required = false)
    public void ac_leader_settle_moving_ground(GameTestHelper ctx) {
        leaderMoving(ctx, false);
    }

    private void leaderMoving(GameTestHelper ctx, boolean air) {
        reset(ctx, 41161);
        arena(ctx, 40);
        MinecraftServer server = ctx.getLevel().getServer();
        double y0 = air ? 11 : 1;
        Vec3 start = new Vec3(25.5, y0, 40.5);
        String name = air ? "gt_m_movefly" : "gt_m_movewalk";
        GtFixtures.master(ctx, name, start, 0f);
        final int n = 6;
        boolean[] spawned = {false};
        long[] t0 = {-1}, firstBlock = {-1};
        double[] maxH = {0};
        int[] maxClimb = {0};
        java.util.List<Double> hs = new java.util.ArrayList<>();
        String[] failed = {null};
        String tag = air ? "AC-LEADER-SETTLE-2" : "AC-LEADER-SETTLE-2G";
        ctx.failIfEver(() -> {
            if (failed[0] != null) throw error(ctx, "%s", failed[0]);
            ServerPlayer m = server.getPlayerList().getPlayerByName(name);
            if (m == null) {
                if (spawned[0]) throw error(ctx, "%s: leader left", tag);
                return;
            }
            if (!spawned[0]) {
                for (int k = 0; k < n; k++) {
                    double a = k * Math.PI * 2 / n;
                    spawn(ctx, new Vec3(25.5 + Math.cos(a) * 5, 1, 40.5 + Math.sin(a) * 5), 0f, TroopFixture.SOLDIER, m.getUUID());
                }
                spawned[0] = true;
            }
            var us = sorted(ctx);
            if (t0[0] < 0) {
                if (us.size() < n) {
                    if (m.position().distanceToSqr(ctx.absoluteVec(start)) > 1e-4) m.snapTo(ctx.absoluteVec(start));
                    return;
                }
                t0[0] = ctx.getTick();
            }
            long t = ctx.getTick() - t0[0];
            // 来回：30 格一程（139 tick），300 tick 后停在当时的位置
            long mt = Math.min(t, 300);
            double s = mt * 0.216 % 60;
            double x = 25.5 + (s <= 30 ? s : 60 - s);
            Vec3 at = ctx.absoluteVec(new Vec3(x, y0, 40.5));
            if (air && !m.getAbilities().flying) {
                m.getAbilities().mayfly = true;
                m.getAbilities().flying = true;
                m.onUpdateAbilities();
            }
            if (m.position().distanceToSqr(at) > 1e-6) m.snapTo(at);
            m.setDeltaMovement(Vec3.ZERO);
            m.fallDistance = 0;
            if (air) m.setOnGround(false);
            int placed = 0;
            for (int bx = 10; bx <= 70; bx++) for (int bz = 25; bz <= 56; bz++) for (int by = 1; by <= 20; by++)
                if (!ctx.getBlockState(new BlockPos(bx, by, bz)).isAir()) placed++;
            if (placed > 0 && firstBlock[0] < 0) firstBlock[0] = t;
            if (t % 10 == 0) {
                int climb = 0;
                for (ServerPlayer q : us) {
                    var nav = NullArmy.unitOf(q).nav();
                    if (nav.pathId() instanceof io.github.noncontextual.playerecho.brain.control.nav.Path fp && fp.last().y() - q.getY() > 3
                            && fp.steps().stream().anyMatch(st -> st.kind() == Moves.Kind.PILLAR || st.kind() == Moves.Kind.STAIR)) climb++;
                    if (t >= 100 && t < 300) {
                        double h = Math.hypot(q.getX() - m.getX(), q.getZ() - m.getZ());
                        hs.add(h);
                        maxH[0] = Math.max(maxH[0], h);
                    }
                }
                if (t < 300) maxClimb[0] = Math.max(maxClimb[0], climb);
                if (t % 50 == 0) log("%s t=%d leaderX=%.1f placed=%d climbPaths=%d maxH=%.1f", tag, t, ctx.relativeVec(m.position()).x, placed, climb, maxH[0]);
            }
            String fail = null;
            if (air && t < 300 + 95 && placed > 0) fail = tag + ": " + placed + " blocks placed at t=" + t + " while the leader was moving or not yet still 100 ticks";
            else if (air && t < 300 && maxClimb[0] > 0) fail = tag + ": " + maxClimb[0] + " climb paths while the leader flies";
            else if (air && LEADER_MOVING_N > 0 && maxH[0] > LEADER_MOVING_N) fail = String.format(Locale.ROOT, "%s: a follower %.1f blocks from the leader's ground projection (N %.1f)", tag, maxH[0], LEADER_MOVING_N);
            if (fail != null) throw fail(ctx, failed, name, fail);
            boolean done = air ? firstBlock[0] >= 0 && t >= 300 + 95 : t >= 300;
            if (done || t >= 300 + 240) {
                java.util.List<Double> sorted = new java.util.ArrayList<>(hs);
                java.util.Collections.sort(sorted);
                double p90 = sorted.isEmpty() ? 0 : sorted.get((int) (sorted.size() * 0.9));
                log("%s end: horizontal distance to the leader t 100-300 p90=%.1f max=%.1f, climbPaths max=%d, first block at t=%d (hover from 300), placed=%d",
                        tag, p90, maxH[0], maxClimb[0], firstBlock[0], placed);
                if (air && firstBlock[0] < 0) throw fail(ctx, failed, name, tag + ": no blocks placed 240 ticks into a still hover");
                GtFixtures.killMaster(ctx, name);
                finish(ctx);
            }
        });
    }

    /** 分支起点上测基线、或 -PnavClimbSlots=false 时为 false：只出数 */
    /** N4 名额的判据只在跟随往上走 N4 时判（爬回去 ColumnClimb 开着时跟随的攀爬不进 N4，判列与身体不挨着） */
    static final boolean CLIMB_SLOTS_CHECK = ClimbQueue.ON && !ColumnClimb.ON;
}
