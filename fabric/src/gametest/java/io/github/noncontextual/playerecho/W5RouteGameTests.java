package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.boss.BossSummons;
import io.github.noncontextual.playerecho.boss.BossFixtures;
import io.github.noncontextual.playerecho.boss.BossBlockRule;
import io.github.noncontextual.playerecho.boss.JamatoBoss;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.Dismissal;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.move.Navigator;
import io.github.noncontextual.playerecho.brain.BrainSystem;
import io.github.noncontextual.playerecho.brain.control.nav.PathSearch;
import io.github.noncontextual.playerecho.brain.control.route.coarse.CoarseLeg;
import io.github.noncontextual.playerecho.brain.control.route.coarse.CoarseRoute;
import io.github.noncontextual.playerecho.brain.mech.McBlockGrid;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import java.util.*;
import io.github.noncontextual.playerecho.brain.core.Prof;

/**
 * W5 L7 验收场与测量（docs/waves/W5.md「W5-2」「r3 N4」「r5 盒缓存」「W5 L7 落地」）。只量不判：每局打一行 W5-LOCK / W5-CHASE，
 * 过线按 W5.md 预注册，跨种子、开关两边由 tools/gt/w5_gate.py 判。断言只验夹具搭起来了。
 */
public class W5RouteGameTests {

    // ---------------------------------------------------------------- 测量（W5-2）

    /** 一段测量窗口：整 tick 墙钟（TickClock）、寻路墙钟（BrainSystem 剖析分项 nav:search = F1 记账口径 / nav:moveTo）、细节点、粗路线工作量与盒子 */
    static final class Meter {
        static Meter live;

        static {
            TickClock.start(s -> { if (live != null) live.begin(); });
            TickClock.end(s -> { if (live != null) live.end(); });
        }

        final ServerLevel w;
        final boolean profBefore = Prof.profile;
        final LongArrayList tickNs = new LongArrayList(), searchNs = new LongArrayList(), navNs = new LongArrayList();
        final long nodes0 = PathSearch.expandedTotal;
        final long cSearch0, cExp0, cWork0, built0, rebuilds0;
        final Long give0;
        final LongOpenHashSet ever = new LongOpenHashSet();
        LongOpenHashSet prev = new LongOpenHashSet();
        long cold, reappeared;
        private long t0, s0, n0;
        final Iterable<BotUnit> units;

        Meter(ServerLevel w, Iterable<BotUnit> units) {
            this.w = w;
            this.units = units;
            CoarseRoute r = route(w);
            cSearch0 = r == null ? 0 : r.searches();
            cExp0 = r == null ? 0 : r.expanded();
            cWork0 = r == null ? 0 : r.work();
            built0 = r == null ? 0 : r.boxesBuilt();
            rebuilds0 = rebuilds(r);
            give0 = giveUps(r, units);
            for (long k : boxKeys(r)) { ever.add(k); prev.add(k); }
            Prof.profile = true;
            live = this;
        }

        /** 粗路线关时不取（CoarseRoute.of 会置 live，改变方块变化通知的早退） */
        static CoarseRoute route(ServerLevel w) {
            return CoarseLeg.ON ? CoarseRoute.of(w) : null;
        }

        private static long prof(String key) {
            long[] a = Prof.PROF.get(key);
            return a == null ? 0 : a[0];
        }

        void begin() {
            t0 = System.nanoTime();
            s0 = prof("nav:search");
            n0 = prof("nav:moveTo");
        }

        void end() {
            if (t0 == 0) return;
            tickNs.add(System.nanoTime() - t0);
            searchNs.add(prof("nav:search") - s0);
            navNs.add(prof("nav:moveTo") - n0);
            t0 = 0;
            if (!CoarseLeg.ON) return;
            LongOpenHashSet cur = new LongOpenHashSet();
            for (long k : boxKeys(route(w))) {
                cur.add(k);
                if (prev.contains(k)) continue;
                if (ever.add(k)) cold++;
                else reappeared++;
            }
            prev = cur;
        }

        /** 收尾：停表、还原剖析开关，返回 k=v 串 */
        String stop() {
            if (live == this) live = null;
            Prof.profile = profBefore;
            int n = tickNs.size();
            CoarseRoute r = route(w);
            long built = r == null ? 0 : r.boxesBuilt() - built0;
            Long give = giveUps(r, units);
            return String.format(Locale.ROOT, "ticks=%d tickP50=%.2f tickP95=%.2f searchP50=%.3f searchP95=%.3f searchMean=%.3f navP95=%.3f navMean=%.3f fineNodes=%d fineNodesPerTick=%.1f"
                            + " coarseSearches=%d coarseExpanded=%d coarseWork=%d coarseWorkPerTick=%.1f boxesBuilt=%d boxesBuiltPerTick=%.2f boxesCold=%d boxesReappeared=%d boxesDirtyRebuilt=%d boxesRepeat=%d giveUp=%s",
                    n, pct(tickNs, .5), pct(tickNs, .95), pct(searchNs, .5), pct(searchNs, .95), mean(searchNs), pct(navNs, .95), mean(navNs),
                    PathSearch.expandedTotal - nodes0, (PathSearch.expandedTotal - nodes0) / (double) Math.max(1, n),
                    r == null ? 0 : r.searches() - cSearch0, r == null ? 0 : r.expanded() - cExp0, r == null ? 0 : r.work() - cWork0, r == null ? 0 : (r.work() - cWork0) / (double) Math.max(1, n),
                    built, built / (double) Math.max(1, n), cold, reappeared, rebuilds(r) - rebuilds0, CoarseLeg.ON ? Math.max(0, built - cold) : 0,
                    give == null || give0 == null ? "n/a" : String.valueOf(give - give0));
        }

        void abort() {
            if (live == this) live = null;
            Prof.profile = profBefore;
        }

        static double pct(LongArrayList v, double q) {
            if (v.isEmpty()) return 0;
            long[] a = v.toLongArray();
            Arrays.sort(a);
            return a[(int) Math.min(a.length - 1, a.length * q)] / 1e6;
        }

        static double mean(LongArrayList v) {
            if (v.isEmpty()) return 0;
            long s = 0;
            for (int i = 0; i < v.size(); i++) s += v.getLong(i);
            return s / 1e6 / v.size();
        }

        /** 粗网格盒子键（CoarseRoute.grid.boxes，测量读点；读不到 = 空） */
        static long[] boxKeys(CoarseRoute r) {
            if (r == null) return new long[0];
            try {
                Object grid = field(CoarseRoute.class, "grid").get(r);
                Object boxes = field(grid.getClass(), "boxes").get(grid);
                return ((it.unimi.dsi.fastutil.longs.Long2ObjectMap<?>) boxes).keySet().toLongArray();
            } catch (ReflectiveOperationException | RuntimeException e) {
                return new long[0];
            }
        }

        /** 脏盒重建数（CoarseGrid.rebuilds）；读不到 = 0 */
        static long rebuilds(CoarseRoute r) {
            if (r == null) return 0;
            try {
                Object grid = field(CoarseRoute.class, "grid").get(r);
                return ((Number) field(grid.getClass(), "rebuilds").get(grid)).longValue();
            } catch (ReflectiveOperationException | RuntimeException e) {
                return 0;
            }
        }

        /** coarse.giveUp（W5 r5「40000 出口」）读点：CoarseRoute.giveUps，或各兵 CoarseLeg.giveUps 之和；L2 落地前读不到 = null（报 n/a） */
        static Long giveUps(CoarseRoute r, Iterable<BotUnit> units) {
            if (r != null) try {
                return ((Number) field(CoarseRoute.class, "giveUps").get(r)).longValue();
            } catch (ReflectiveOperationException | RuntimeException ignored) {}
            try {
                var f = field(CoarseLeg.class, "giveUps");
                long s = 0;
                for (BotUnit u : units) s += ((Number) f.get(u.nav().coarseTrunk.coarse)).longValue();
                return s;
            } catch (ReflectiveOperationException | RuntimeException ignored) {}
            return null;
        }

        static java.lang.reflect.Field field(Class<?> c, String name) throws NoSuchFieldException {
            var f = c.getDeclaredField(name);
            f.setAccessible(true);
            return f;
        }
    }

    static String mode() {
        return CoarseLeg.ON ? "on" : "off";
    }

    // ---------------------------------------------------------------- 锁定绕 / 挖（arena_open，Boss 钉住，留一名小兵）

    /** 一块方块区（含两端） */
    record Cuboid(int x0, int y0, int z0, int x1, int y1, int z1, Block block) {
        void place(GameTestHelper ctx) {
            for (int x = x0; x <= x1; x++) for (int y = y0; y <= y1; y++) for (int z = z0; z <= z1; z++) ctx.setBlock(new BlockPos(x, y, z), block);
        }

        int count(GameTestHelper ctx) {
            int n = 0;
            for (int x = x0; x <= x1; x++) for (int y = y0; y <= y1; y++) for (int z = z0; z <= z1; z++) if (ctx.getBlockState(new BlockPos(x, y, z)).is(block)) n++;
            return n;
        }

        boolean spansX(double x) {
            return x >= x0 && x <= x1 + 1;
        }
    }

    /**
     * mountain = 可挖的石头（直线上的那座山）；walls = 基岩（围出绕行路，挖不开）；straight = 兵到目标直线；detour = 绕行路长（设计值，夹具注释里的折线）；
     * expect = 预注册的应有结果（detour / dig）
     */
    record Layout(String scene, Vec3 minion, Vec3 foe, Vec3 boss, Cuboid mountain, List<Cuboid> walls, double detour, String expect, int limit, boolean chain) {
        Layout(String scene, Vec3 minion, Vec3 foe, Vec3 boss, Cuboid mountain, List<Cuboid> walls, double detour, String expect) {
            this(scene, minion, foe, boss, mountain, walls, detour, expect, LOCK_LIMIT, false);
        }

        double straight() {
            return Math.hypot(foe.x - minion.x, foe.z - minion.z);
        }
    }

    static final int TOP = 12;

    static List<Cuboid> rim() {
        Block b = Blocks.BEDROCK;
        return List.of(new Cuboid(0, 1, 0, 79, TOP, 0, b), new Cuboid(0, 1, 79, 79, TOP, 79, b), new Cuboid(0, 1, 1, 0, TOP, 78, b), new Cuboid(79, 1, 1, 79, TOP, 78, b));
    }

    /**
     * 绕：兵 (58, 10) → 目标 (58, 46)，直线 36；5 格厚石山 x 30…78（东端顶着围墙）、z 26…30、高 12，西端留 x 1…29 的口子（离直线 29 格，在细搜索 ±24 盒外；
     * 离兵近的一端是死的）。绕行 ≈ 2 × √(29² + 16²) + 4 ≈ 70（1.95 倍）
     */
    static final Layout DETOUR = new Layout("lock_detour", new Vec3(58.5, 1, 10.5), new Vec3(58.5, 1, 46.5), new Vec3(10.5, 1, 70.5),
            new Cuboid(30, 1, 26, 78, TOP, 30, Blocks.STONE), rim(), 70, "detour");

    /**
     * 挖：兵 (40, 22) → 目标 (40, 56)，直线 34；目标在基岩房里（x 13…67、z 33…75），南墙是 3 格厚石头（x 16…64、z 33…35），北墙 x = 40 一扇 1 × 2 的门。
     * 兵在南边的口袋里（两侧基岩墙 z 6…75，南边 z 1…5 通外圈）；绕行 = 出袋南口 → 西外圈 x ≈ 12 → 北外圈 z ≈ 77 → 门 → 目标 ≈ 170（5 倍）
     */
    static final Layout DIG;

    static {
        Block b = Blocks.BEDROCK;
        List<Cuboid> w = new ArrayList<>(rim());
        w.add(new Cuboid(13, 1, 6, 15, TOP, 75, b));
        w.add(new Cuboid(65, 1, 6, 67, TOP, 75, b));
        w.add(new Cuboid(16, 1, 74, 39, TOP, 75, b));
        w.add(new Cuboid(41, 1, 74, 64, TOP, 75, b));
        w.add(new Cuboid(40, 3, 74, 40, TOP, 75, b));
        DIG = new Layout("lock_dig", new Vec3(40.5, 1, 22.5), new Vec3(40.5, 1, 56.5), new Vec3(72.5, 1, 40.5),
                new Cuboid(16, 1, 33, 64, TOP, 35, Blocks.STONE), List.copyOf(w), 170, "dig");
    }

    /**
     * 背离绕（W5.md「W5 L7 追加」「W5 L7c 落地」）：兵 (40, 30) → 目标 (40, 60)，直线 30；石山 x 16…64、z z0…z1，高 12；兵在基岩口袋里（两侧 x 13…15 / 65…67、z 30 − FAR_BACK…46），
     * 口子在兵身后 FAR_BACK + 1 格；绕行 = 后退 → 侧外圈 x ≈ 12 → 北过山 → 目标。
     * lock_detour_far = 16 格厚（z 32…47，挖穿 32 块，按宿主同一代价口径挖明显贵于绕，应绕）；lock_far_cheapdig = 上一版 7 格厚（z 40…46，挖穿 14 块，挖比绕便宜，应挖：比价规则的守门）
     */
    static final int FAR_BACK = 9;
    static final Layout FAR = far("lock_detour_far", 32, 47, "detour"), FAR_CHEAP = far("lock_far_cheapdig", 40, 46, "dig");

    static Layout far(String scene, int z0, int z1, String expect) {
        Block b = Blocks.BEDROCK;
        List<Cuboid> w = new ArrayList<>(rim());
        w.add(new Cuboid(13, 1, 30 - FAR_BACK, 15, TOP, 46, b));
        w.add(new Cuboid(65, 1, 30 - FAR_BACK, 67, TOP, 46, b));
        double back = FAR_BACK + 1, side = 28;
        double detour = back + side + (z1 + 1 - (30 - back)) + Math.hypot(28, 60 - (z1 + 1));
        return new Layout(scene, new Vec3(40.5, 1, 30.5), new Vec3(40.5, 1, 60.5), new Vec3(72.5, 1, 72.5),
                new Cuboid(16, 1, z0, 64, TOP, z1, Blocks.STONE), List.copyOf(w), detour, expect);
    }

    /**
     * 卡住兜底挖（W5-4 复现，W5.md「W5 L7c 落地」）：兵 (40, 8) → 目标 (40, 72)，直线 64（> 细搜索 40 格），无路可绕，只能挖；量挖掘批次（相隔 > CHAIN_GAP tick 的挖块算新一批）的首块间隔。
     * stuckdig_corridor = 基岩封死的走廊 x 37…43、z 4…76（墙、两端、y 0 底、y TOP + 1 顶），里面 x 38…42、z 12…44 填满石头；
     * stuckdig_chain = 同样的 33 格厚石头横贯整个场地 x 1…78（y 0 基岩底、y TOP + 1 基岩顶），只数直线两侧 x 34…46 那一条的挖块
     */
    static final Layout STUCK = stuck("stuckdig_chain", true), STUCK_CORRIDOR = stuck("stuckdig_corridor", false);
    static final int STUCK_LIMIT = 4000, CHAIN_GAP = 15;

    static Layout stuck(String scene, boolean wide) {
        Block b = Blocks.BEDROCK;
        List<Cuboid> w = new ArrayList<>(rim());
        if (wide) {
            w.add(new Cuboid(1, 0, 1, 78, 0, 78, b));
            w.add(new Cuboid(1, TOP + 1, 1, 78, TOP + 1, 78, b));
            w.add(new Cuboid(1, 1, 12, 33, TOP, 44, Blocks.STONE));
            w.add(new Cuboid(47, 1, 12, 78, TOP, 44, Blocks.STONE));
        } else {
            w.add(new Cuboid(37, 0, 4, 43, 0, 76, b));
            w.add(new Cuboid(37, TOP + 1, 4, 43, TOP + 1, 76, b));
            w.add(new Cuboid(37, 1, 4, 37, TOP, 76, b));
            w.add(new Cuboid(43, 1, 4, 43, TOP, 76, b));
            w.add(new Cuboid(38, 1, 4, 42, TOP, 4, b));
            w.add(new Cuboid(38, 1, 76, 42, TOP, 76, b));
        }
        return new Layout(scene, new Vec3(40.5, 1, 8.5), new Vec3(40.5, 1, 72.5), new Vec3(72.5, 1, 72.5),
                wide ? new Cuboid(34, 1, 12, 46, TOP, 44, Blocks.STONE) : new Cuboid(38, 1, 12, 42, TOP, 44, Blocks.STONE), List.copyOf(w), Double.POSITIVE_INFINITY, "dig", STUCK_LIMIT, true);
    }

    static final int LOCK_LIMIT = 1600;

    @GameTest(environment = "fakesoldiers-gametest:ac_w5_lock_detour", structure = "fakesoldiers-gametest:arena_open", maxTicks = 3600)
    public void ac_w5_lock_detour(GameTestHelper ctx) {
        lock(ctx, 11251, DETOUR);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_w5_lock_detour_far", structure = "fakesoldiers-gametest:arena_open", maxTicks = 3600)
    public void ac_w5_lock_detour_far(GameTestHelper ctx) {
        lock(ctx, 11255, FAR);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_w5_lock_far_cheapdig", structure = "fakesoldiers-gametest:arena_open", maxTicks = 3600)
    public void ac_w5_lock_far_cheapdig(GameTestHelper ctx) {
        lock(ctx, 11256, FAR_CHEAP);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_w5_stuckdig_chain", structure = "fakesoldiers-gametest:arena_open", maxTicks = 6400, required = false)
    public void ac_w5_stuckdig_chain(GameTestHelper ctx) {
        lock(ctx, 11258, STUCK);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_w5_stuckdig_corridor", structure = "fakesoldiers-gametest:arena_open", maxTicks = 6400, required = false)
    public void ac_w5_stuckdig_corridor(GameTestHelper ctx) {
        lock(ctx, 11257, STUCK_CORRIDOR);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_w5_lock_dig", structure = "fakesoldiers-gametest:arena_open", maxTicks = 3600)
    public void ac_w5_lock_dig(GameTestHelper ctx) {
        lock(ctx, 11252, DIG);
    }

    /**
     * 该场的比价估计（W5 L7c）：锁上目标、兵还钉在起点时开始，按宿主 Navigator.coarseVerdict 的同一组现成入口读——walk = CoarseRoute.plan 的 walkCost（独立军键，
     * 不进兵的缓存），dig = digLine 长度 × SPRINT + 估计格数 ×（firstDigTicks + breakPenalty × 这名兵的 style.dig）。入口 W5 L2 才有：反射取，旧代码读不到 = n/a
     */
    static final class CostProbe {
        static final Object ARMY = "gt:w5-cost-probe";
        final Layout L;
        final int since;
        double walk = Double.NaN, dig = Double.NaN, solid = Double.NaN;
        String status = "n/a";
        boolean done;

        CostProbe(Layout L, int since) {
            this.L = L;
            this.since = since;
        }

        /** true = 这一 tick 刚读完 */
        boolean tick(GameTestHelper ctx, ServerPlayer p, BotUnit u, int now) {
            if (done) return false;
            BlockPos a = BlockPos.containing(ctx.absoluteVec(L.minion)), b = BlockPos.containing(ctx.absoluteVec(L.foe));
            try {
                McBlockGrid g = new McBlockGrid(p, pos -> false, false);
                CoarseRoute r = CoarseRoute.of(ctx.getLevel());
                Class<?> bg = io.github.noncontextual.playerecho.brain.control.nav.BlockGrid.class;
                Class<?> i = int.class;
                if (Double.isNaN(dig)) {
                    Object d = CoarseRoute.class.getMethod("digLine", bg, i, i, i, i, i, i).invoke(r, g, a.getX(), a.getY(), a.getZ(), b.getX(), b.getY(), b.getZ());
                    double len = (Double) d.getClass().getMethod("length").invoke(d);
                    solid = (Double) d.getClass().getMethod("solid").invoke(d);
                    boolean hard = (Boolean) d.getClass().getMethod("hard").invoke(d);
                    var fd = Class.forName("io.github.noncontextual.playerecho.move.CoarseTrunk").getDeclaredMethod("firstDigTicks", McBlockGrid.class, i, i, i, i, i, i);
                    fd.setAccessible(true);
                    int tool = hard ? io.github.noncontextual.playerecho.brain.control.nav.BlockGrid.NO_BREAK : (Integer) fd.invoke(null, g, a.getX(), a.getY(), a.getZ(), b.getX(), b.getY(), b.getZ());
                    var pf = Navigator.class.getDeclaredField("P");
                    pf.setAccessible(true);
                    Object P = pf.get(null);
                    double bp = (Double) P.getClass().getMethod("breakPenalty").invoke(P);
                    dig = tool == io.github.noncontextual.playerecho.brain.control.nav.BlockGrid.NO_BREAK ? Double.POSITIVE_INFINITY
                            : len * io.github.noncontextual.playerecho.brain.control.nav.Moves.SPRINT + solid * (tool + bp * u.nav().style().dig());
                }
                Object plan = CoarseRoute.class.getMethod("plan", Object.class, i, i, i, i, i, i, bg, i).invoke(r, ARMY, a.getX(), a.getY(), a.getZ(), b.getX(), b.getY(), b.getZ(), g, now);
                status = String.valueOf(plan.getClass().getMethod("status").invoke(plan));
                if ("READY".equals(status)) {
                    Object res = plan.getClass().getMethod("result").invoke(plan);
                    walk = (Double) res.getClass().getMethod("walkCost").invoke(res);
                    done = true;
                } else if (!Set.of("PENDING", "QUEUED", "UNEVALUATED").contains(status)) {
                    walk = Double.POSITIVE_INFINITY;
                    done = true;
                } else if (now - since > 400) done = true;
            } catch (ReflectiveOperationException | RuntimeException e) {
                status = "n/a";
                done = true;
            }
            return done;
        }

        String line() {
            return String.format(Locale.ROOT, "digCost=%.0f walkCost=%.0f digOverWalk=%.2f digSolid=%.1f costStatus=%s", dig, walk, dig / walk, solid, status);
        }
    }

    static void logCost(Layout L, CostProbe c) {
        SoldierGameTests.log("W5-LOCK-COST scene=%s mode=%s salt=%d %s", L.scene, mode(), SoldierGameTests.SEED_SALT, c.line());
    }

    /** 挖掘批次摘要：批数、首块间隔（相邻两批第一块之间）与空档（上一批最后一块到下一批第一块）的中位 / 最小 / 最大、每批块数 */
    static String chain(List<int[]> bursts) {
        List<Integer> gap = new ArrayList<>(), idle = new ArrayList<>(), blocks = new ArrayList<>(), start = new ArrayList<>();
        for (int k = 0; k < bursts.size(); k++) {
            int[] c = bursts.get(k);
            start.add(c[0]);
            blocks.add(c[2]);
            if (k > 0) {
                gap.add(c[0] - bursts.get(k - 1)[0]);
                idle.add(c[0] - bursts.get(k - 1)[1]);
            }
        }
        return String.format(Locale.ROOT, "bursts=%d firstDig=%s gapMed=%s gapMin=%s gapMax=%s idleMed=%s gaps=%s blocks=%s",
                bursts.size(), start.isEmpty() ? "-" : start.get(0), med(gap), gap.isEmpty() ? "-" : Collections.min(gap), gap.isEmpty() ? "-" : Collections.max(gap), med(idle),
                gap.toString().replace(" ", ""), blocks.toString().replace(" ", ""));
    }

    static String med(List<Integer> v) {
        if (v.isEmpty()) return "-";
        List<Integer> s = new ArrayList<>(v);
        Collections.sort(s);
        int n = s.size();
        return n % 2 == 1 ? String.valueOf(s.get(n / 2)) : String.format(Locale.ROOT, "%.1f", (s.get(n / 2 - 1) + s.get(n / 2)) / 2.0);
    }

    static void strip(ServerPlayer p) {
        var inv = p.getInventory();
        boolean pick = false;
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack s = inv.getItem(i);
            if (s.is(Items.ENDER_PEARL) || s.is(Items.WIND_CHARGE) || s.is(Items.FIREWORK_ROCKET) || s.is(Items.ELYTRA)) inv.setItem(i, ItemStack.EMPTY);
            else if (s.is(ItemTags.PICKAXES)) pick = true;
        }
        if (p.getItemBySlot(EquipmentSlot.CHEST).is(Items.ELYTRA)) p.setItemSlot(EquipmentSlot.CHEST, ItemStack.EMPTY);
        if (!pick) inv.add(new ItemStack(Items.IRON_PICKAXE));
    }

    /**
     * Boss 打起来后：钉到 L.boss，留一名不带锤的小兵、其余兵遣散（挖块只算这一名），关放块（不许垫高翻山）、开挖；小兵去掉珍珠 / 风弹 / 烟花 / 鞘翅、没镐给一把铁镐；
     * 锁上目标后小兵挪到起点开表，到目标 3 格内或 LOCK_LIMIT tick 收
     */
    static void lock(GameTestHelper ctx, long seed, Layout L) {
        SoldierGameTests.reset(ctx, seed);
        // player names over 16 characters are respelled at spawn (c0da45f63), so getPlayerByName would never find the enemy
        String foeName = "gt_w5_" + L.scene.replace("lock_", "").replace("stuckdig_", "sd_").replace("cheapdig", "cheap").replace("corridor", "corr");
        int[] at = {-1}, lockAt = {-1}, startAt = {-1}, crossAt = {-1};
        BotUnit[] mine = {null};
        Meter[] meter = {null};
        double[] path = {0}, crossX = {Double.NaN}, crossY = {Double.NaN};
        Vec3[] prev = {null};
        int[] stone0 = {0}, dugPrev = {0}, lastDig = {Integer.MIN_VALUE};
        List<int[]> bursts = new ArrayList<>();
        CostProbe[] probe = {null};
        boolean placeBefore = BossBlockRule.PLACE.enabled, digBefore = BossBlockRule.DIG.enabled;
        Runnable restore = () -> {
            if (mine[0] != null) GtScope.pin(mine[0], Double.NaN);
            if (meter[0] != null) meter[0].abort();
            BossBlockRule.PLACE.enabled = placeBefore;
            BossBlockRule.DIG.enabled = digBefore;
            CritFixGameTests.kill(ctx, foeName);
        };
        Vec3 bossAbs = ctx.absoluteVec(L.boss), foeAbs = ctx.absoluteVec(L.foe), startAbs = ctx.absoluteVec(L.minion);
        JamatoBossGameTests.run(ctx, 900, (boss, b, t) -> {
            var server = ctx.getLevel().getServer();
            try {
                ctx.assertTrue(boss != null, "the boss is alive");
                boss.snapTo(bossAbs);
                boss.setDeltaMovement(Vec3.ZERO);
                if (at[0] < 0) {
                    BossBlockRule.PLACE.enabled = false;
                    BossBlockRule.DIG.enabled = true;
                    for (var player : server.getPlayerList().getPlayers()) {
                        var u = NullArmy.unitOf(player);
                        if (u == null || u.standalone() || LeaderArmy.ofUnit(u) != b.army || u.command.held() || player == boss) continue;
                        if (player.getInventory().contains(s -> s.is(Items.MACE))) continue;
                        if (mine[0] == null || "soldier".equals(TroopFixture.of(u).key) && !"soldier".equals(TroopFixture.of(mine[0]).key)) mine[0] = u;
                    }
                    ctx.assertTrue(mine[0] != null, "a fielded minion without a mace");
                    String keep = mine[0].id.toString();
                    Dismissal.dismissWhere(server, q -> {
                        var u = NullArmy.unitOf(q);
                        return u != null && !u.standalone() && LeaderArmy.ofUnit(u) == b.army && q != boss && !q.getUUID().toString().equals(keep);
                    });
                    for (Cuboid c : L.walls) c.place(ctx);
                    L.mountain.place(ctx);
                    stone0[0] = L.mountain.count(ctx);
                    var m = server.getPlayerList().getPlayer(mine[0].id);
                    ctx.assertTrue(m != null, "the minion is online");
                    GtScope.pin(mine[0], 160);
                    m.snapTo(startAbs);
                    m.setDeltaMovement(Vec3.ZERO);
                    strip(m);
                    CritFixGameTests.spawn(ctx, foeName, L.foe, 180);
                    at[0] = t;
                    return false;
                }
                var foe = JamatoBossGameTests.pin(server, foeName, foeAbs);
                if (foe == null) {
                    ctx.assertTrue(t - at[0] < 100, "the enemy joins");
                    return false;
                }
                var u = mine[0];
                var m = server.getPlayerList().getPlayer(u.id);
                ctx.assertTrue(m != null && m.isAlive(), "the minion is alive");
                if (startAt[0] < 0) {
                    m.snapTo(startAbs);
                    m.setDeltaMovement(Vec3.ZERO);
                    if (!foe.getUUID().equals(b.driver.current) || !foe.getUUID().equals(u.lockedOn)) {
                        ctx.assertTrue(t - at[0] < 400, "the boss and the minion lock the enemy: boss=" + b.driver.current + " minion=" + u.lockedOn);
                        return false;
                    }
                    if (lockAt[0] < 0) {
                        lockAt[0] = t;
                        probe[0] = new CostProbe(L, server.getTickCount());
                    }
                    if (probe[0].tick(ctx, m, u, server.getTickCount())) logCost(L, probe[0]);
                    if (t - lockAt[0] < 20) return false;
                    startAt[0] = t;
                    prev[0] = m.position();
                    meter[0] = new Meter(ctx.getLevel(), List.of(u));
                    return false;
                }
                int since = t - startAt[0];
                if (probe[0].tick(ctx, m, u, server.getTickCount())) logCost(L, probe[0]);
                if (L.chain) {
                    int dugNow = stone0[0] - L.mountain.count(ctx);
                    if (dugNow > dugPrev[0]) {
                        if (bursts.isEmpty() || since - lastDig[0] > CHAIN_GAP) bursts.add(new int[]{since, since, 0});
                        int[] cur = bursts.get(bursts.size() - 1);
                        cur[1] = since;
                        cur[2] += dugNow - dugPrev[0];
                        lastDig[0] = since;
                    }
                    dugPrev[0] = dugNow;
                }
                Vec3 q = m.position();
                path[0] += Math.hypot(q.x - prev[0].x, q.z - prev[0].z);
                prev[0] = q;
                Vec3 rel = ctx.relativeVec(q);
                if (crossAt[0] < 0 && rel.z > L.mountain.z1() + 1) {
                    crossAt[0] = since;
                    crossX[0] = rel.x;
                    crossY[0] = rel.y;
                }
                double flat = Math.hypot(foe.getX() - q.x, foe.getZ() - q.z);
                boolean arrived = flat <= 3 && Math.abs(foe.getY() - q.y) <= 2;
                if (since % 100 == 0)
                    SoldierGameTests.log("W5-LOCK-TRACK %s mode=%s t=%d at=(%.1f,%.1f,%.1f) flat=%.1f path=%.1f legPlans=%d", L.scene, mode(), since, rel.x, rel.y, rel.z, flat, path[0], u.nav().coarseTrunk.coarse.plans);
                if (!arrived && since < L.limit) return false;
                int dug = stone0[0] - L.mountain.count(ctx);
                String verdict = crossAt[0] < 0 ? (dug > 0 ? "dig_unfinished" : "none")
                        : !L.mountain.spansX(crossX[0]) ? "detour" : crossY[0] > TOP + 0.5 ? "over" : "dig";
                String m0 = meter[0].stop();
                meter[0] = null;
                SoldierGameTests.log("W5-LOCK scene=%s mode=%s salt=%d expect=%s verdict=%s arrived=%s ticks=%d crossTick=%d crossX=%.1f dug=%d path=%.1f straight=%.1f pathRatio=%.2f designDetour=%.0f legPlans=%d legReports=%d %s",
                        L.scene, mode(), SoldierGameTests.SEED_SALT, L.expect, verdict, arrived, since, crossAt[0], crossX[0], dug, path[0], L.straight(), path[0] / L.straight(), L.detour,
                        u.nav().coarseTrunk.coarse.plans, u.nav().coarseTrunk.coarse.reports, m0 + " " + probe[0].line());
                if (L.chain) SoldierGameTests.log("W5-STUCKDIG scene=%s mode=%s salt=%d arrived=%s ticks=%d dug=%d %s", L.scene, mode(), SoldierGameTests.SEED_SALT, arrived, since, dug, chain(bursts));
                restore.run();
                return true;
            } catch (RuntimeException | AssertionError failure) {
                restore.run();
                throw failure;
            }
        });
    }

    // ---------------------------------------------------------------- city 追击（300 兵，Boss 锁定会跑 / 会飞的目标）

    /** 出场台（W5 L7 落地：city 街上开不出出场门）：城顶屏障之上 64 × 64 石台，Boss 在台上出场，打起来后他下到 JAMATOP、台上的兵遣散、台拆掉 */
    static final int STAGE_Y = 60;

    static void stage(ServerLevel w, BlockPos c, boolean on) {
        for (int x = -32; x < 32; x++) for (int z = -32; z < 32; z++)
            w.setBlockAndUpdate(new BlockPos(c.getX() + x, STAGE_Y, c.getZ() + z), on ? Blocks.STONE.defaultBlockState() : Blocks.AIR.defaultBlockState());
    }

    /** 走路连通（4 向、上下 1 格，同 CityRouteGameTests.cells）的最短路；到不了时取到过的离终点最近的格为终点 */
    static List<BlockPos> walkRoute(ServerLevel w, BlockPos from, BlockPos to, AABB site, int max) {
        Map<BlockPos, BlockPos> parent = new HashMap<>();
        ArrayDeque<BlockPos> q = new ArrayDeque<>();
        parent.put(from, from);
        q.add(from);
        BlockPos best = from;
        double bd = Double.MAX_VALUE;
        while (!q.isEmpty() && parent.size() < max) {
            BlockPos c = q.poll();
            double d = Math.hypot(c.getX() - to.getX(), c.getZ() - to.getZ());
            if (d < bd) { bd = d; best = c; }
            if (d <= 1.5 && Math.abs(c.getY() - to.getY()) <= 1) break;
            for (int[] dd : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}})
                for (int dy : new int[]{0, 1, -1}) {
                    BlockPos m = c.offset(dd[0], dy, dd[1]);
                    if (parent.containsKey(m) || !site.contains(Vec3.atCenterOf(m)) || !CityRouteGameTests.standable(w, m)) continue;
                    parent.put(m, c);
                    q.add(m);
                    break;
                }
        }
        LinkedList<BlockPos> out = new LinkedList<>();
        for (BlockPos c = best; ; c = parent.get(c)) {
            out.addFirst(c);
            if (c.equals(from)) break;
        }
        return new ArrayList<>(out);
    }

    /** 路上第 s 格（可小数）处的点 */
    static Vec3 along(List<BlockPos> route, double s) {
        int i = (int) Math.floor(s), n = route.size() - 1;
        if (i >= n) return Vec3.atBottomCenterOf(route.get(n));
        Vec3 a = Vec3.atBottomCenterOf(route.get(Math.max(0, i))), b = Vec3.atBottomCenterOf(route.get(i + 1));
        return a.lerp(b, s - i);
    }

    static final int CHASE_N = 300, CHASE_LIMIT = 2000, AIR_LIMIT = 1200, ENTER = 8;
    /** 目标从 Boss 出发点沿走路最短路往北墙跑，起点在路上第 FOE_HEAD 格；地面 0.25 格 / tick（5 格 / 秒，慢于疾跑）；飞行：在地面被锁上后（Boss 选人半径 96）升到 y AIR_Y、0.9 格 / tick 沿同一条路来回 */
    static final int FOE_HEAD = 40, AIR_Y = 56;
    static final double FOE_SPEED = 0.25, AIR_SPEED = 0.9;

    @GameTest(environment = "fakesoldiers-gametest:ac_w5_city_chase", structure = "fakesoldiers-gametest:arena", maxTicks = 6000, required = false)
    public void ac_w5_city_chase(GameTestHelper ctx) {
        chase(ctx, 11253, "city_chase", false);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_w5_air_chase", structure = "fakesoldiers-gametest:arena", maxTicks = 5000, required = false)
    public void ac_w5_air_chase(GameTestHelper ctx) {
        chase(ctx, 11254, "air_chase", true);
    }

    /**
     * city 夹具（CityRouteGameTests，原高度）里在 JAMATOP 召唤 Boss，打起来后在他身边生成 CHASE_N 名兵（同军、不待命，自己的大脑追），
     * 目标假人在走路最短路 JAMATOP → NORTH_WALL 上跑（air = 在 AIR_Y 滑翔）；Boss 与兵锁上目标后开表。报首次进 ENTER 格的兵数与测量窗口
     */
    static void chase(GameTestHelper ctx, long seed, String scene, boolean air) {
        SoldierGameTests.reset(ctx, seed);
        CityRouteGameTests.loadFixture();
        MinecraftServer server = ctx.getLevel().getServer();
        ServerLevel w = ctx.getLevel();
        int ncx = CityRouteGameTests.ncx, ncz = CityRouteGameTests.ncz, nc = ncx * ncz;
        int fcx0 = CityRouteGameTests.cx0 + (CityRouteGameTests.DX >> 4), fcz0 = CityRouteGameTests.cz0 + (CityRouteGameTests.DZ >> 4);
        AABB site = new AABB((fcx0 << 4) - 8, -70, (fcz0 << 4) - 8, ((fcx0 + ncx) << 4) + 8, 80 + CityRouteGameTests.DY, ((fcz0 + ncz) << 4) + 8);
        AABB walk = new AABB(fcx0 << 4, -70, fcz0 << 4, (fcx0 + ncx) << 4, 80, (fcz0 + ncz) << 4);
        LiveTests.claim(ctx, w, site);
        String foeName = air ? "gt_w5_air" : "gt_w5_run";
        int[] placed = {0}, phase = {0}, wait = {0}, spawned = {0};
        long[] t0 = {-1}, lockAt = {-1};
        List<String> names = new ArrayList<>();
        List<BlockPos> spots = new ArrayList<>();
        List<BlockPos>[] route = new List[]{null};
        Map<String, Long> enteredAt = new HashMap<>();
        Meter[] meter = {null};
        boolean[] done = {false};
        Runnable cleanup = () -> {
            if (meter[0] != null) meter[0].abort();
            server.tickRateManager().stopSprinting();
            io.github.noncontextual.playerecho.boss.BossSummons.remove("jamatop", server);
            CritFixGameTests.kill(ctx, foeName);
            Dismissal.dismissWhere(server, q -> q.level() == w && site.contains(q.position()));
            for (int c = 0; c < nc; c++) w.setChunkForced(fcx0 + c % ncx, fcz0 + c / ncx, false);
        };
        BlockPos bossAt = CityRouteGameTests.at(CityRouteGameTests.JAMATOP);
        ctx.failIfEver(() -> {
            if (done[0]) return;
            try {
                if (phase[0] == 0) {
                    for (int k = 0; k < 48 && placed[0] < nc; k++, placed[0]++) {
                        int c = placed[0];
                        w.setChunkForced(fcx0 + c % ncx, fcz0 + c / ncx, true);
                        CityRouteGameTests.placeChunk(w, c);
                    }
                    if (placed[0] < nc) return;
                    McBlockGrid.clear();
                    CoarseRoute.clearAll();
                    route[0] = walkRoute(w, bossAt, CityRouteGameTests.at(CityRouteGameTests.NORTH_WALL), walk, 600000);
                    spots.addAll(CityRouteGameTests.cells(w, bossAt, CHASE_N + 40));
                    if (route[0].size() < FOE_HEAD + 40 || spots.size() < CHASE_N) throw SoldierGameTests.error(ctx, "%s: route %d cells, %d spawn cells", scene, route[0].size(), spots.size());
                    io.github.noncontextual.playerecho.boss.BossSummons.remove("jamatop", server);
                    stage(w, bossAt, true);
                    server.tickRateManager().requestGameToSprint(20000);
                    phase[0] = 1;
                    return;
                }
                if (phase[0] == 1) {
                    String msg = BossFixtures.spawn(server, w, new Vec3(bossAt.getX() + 0.5, STAGE_Y + 1, bossAt.getZ() + 0.5), 0, null, null);
                    if (BossSummons.jamato() == null) {
                        if (++wait[0] > 100) throw SoldierGameTests.error(ctx, "%s: the boss is not summoned: %s", scene, msg);
                        return;
                    }
                    wait[0] = 0;
                    phase[0] = 2;
                    return;
                }
                JamatoBoss.Boss b = BossSummons.jamato();
                if (b == null) throw SoldierGameTests.error(ctx, "%s: the boss state is gone in phase %d", scene, phase[0]);
                if (phase[0] == 2) {
                    if (b.phase != JamatoBoss.Phase.FIGHT) {
                        if (++wait[0] > 1500) throw SoldierGameTests.error(ctx, "%s: entrance not finished (%s)", scene, b.phase);
                        return;
                    }
                    if (spawned[0] == 0) {
                        ServerPlayer bp = server.getPlayerList().getPlayer(BossFixtures.bossId());
                        if (bp == null) throw SoldierGameTests.error(ctx, "%s: the boss is not online", scene);
                        Dismissal.dismissWhere(server, q -> q != bp && q.level() == w && site.contains(q.position()) && q.getY() > STAGE_Y - 2);
                        bp.snapTo(Vec3.atBottomCenterOf(bossAt));
                        bp.setDeltaMovement(Vec3.ZERO);
                        stage(w, bossAt, false);
                    }
                    // Boss 出场时自己的兵占了身边最近的几格：从后面往前取
                    for (int k = 0; k < 30 && spawned[0] < CHASE_N; k++, spawned[0]++) {
                        BlockPos s = spots.get(spots.size() - 1 - spawned[0]);
                        if (!GtFixtures.troop(w, Vec3.atBottomCenterOf(s), 0f, TroopFixture.SOLDIER, null, false))
                            throw SoldierGameTests.error(ctx, "%s: BotSpawning.spawn refused at %d", scene, spawned[0]);
                        names.add(BotSpawning.lastSpawned);
                    }
                    if (spawned[0] < CHASE_N) return;
                    CritFixGameTests.spawn(ctx, foeName, ctx.relativeVec(along(route[0], FOE_HEAD)), 0);
                    wait[0] = 0;
                    phase[0] = 3;
                    return;
                }
                ServerPlayer boss = BossFixtures.bossId() == null ? null : server.getPlayerList().getPlayer(BossFixtures.bossId());
                double s = phase[0] < 4 ? FOE_HEAD : FOE_HEAD + (air ? 0 : FOE_SPEED * (ctx.getTick() - t0[0]));
                if (air && phase[0] == 4) {
                    double span = route[0].size() - 1 - FOE_HEAD, d = (AIR_SPEED * (ctx.getTick() - t0[0])) % (2 * span);
                    s = FOE_HEAD + (d <= span ? d : 2 * span - d);
                }
                Vec3 fp = along(route[0], s);
                boolean flying = air && phase[0] == 4;
                if (flying) fp = new Vec3(fp.x, AIR_Y, fp.z);
                var foe = server.getPlayerList().getPlayerByName(foeName);
                if (foe == null) {
                    if (++wait[0] > 100) throw SoldierGameTests.error(ctx, "%s: the target does not join", scene);
                    return;
                }
                Vec3 before = foe.position();
                JamatoBossGameTests.pin(server, foeName, fp);
                if (flying) {
                    if (!foe.getItemBySlot(EquipmentSlot.CHEST).is(Items.ELYTRA)) foe.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.ELYTRA));
                    foe.setOnGround(false);
                    foe.setDeltaMovement(fp.subtract(before));
                    if (!foe.isFallFlying()) foe.startFallFlying();
                }
                if (phase[0] == 3) {
                    int locked = 0;
                    for (String nm : names) {
                        BotUnit u = NullArmy.units().get(nm);
                        if (u != null && foe.getUUID().equals(u.lockedOn)) locked++;
                    }
                    if (!foe.getUUID().equals(b.driver.current) || locked < CHASE_N / 2) {
                        if (++wait[0] > 600) throw SoldierGameTests.error(ctx, "%s: lock not taken: boss=%s soldiers=%d/%d", scene, b.driver.current, locked, CHASE_N);
                        return;
                    }
                    if (lockAt[0] < 0) lockAt[0] = ctx.getTick();
                    List<BotUnit> us = new ArrayList<>();
                    for (String nm : names) if (NullArmy.units().get(nm) != null) us.add(NullArmy.units().get(nm));
                    meter[0] = new Meter(w, us);
                    t0[0] = ctx.getTick();
                    phase[0] = 4;
                    SoldierGameTests.log("W5-CHASE-START %s mode=%s salt=%d route=%d cells (%s -> %s) locked=%d/%d boss=%s", scene, mode(), SoldierGameTests.SEED_SALT, route[0].size(),
                            route[0].get(0).toShortString(), route[0].get(route[0].size() - 1).toShortString(), locked, CHASE_N, boss == null ? "-" : boss.blockPosition().toShortString());
                    return;
                }
                long tick = ctx.getTick() - t0[0];
                Vec3 f = foe.position();
                for (String nm : names) {
                    if (enteredAt.containsKey(nm)) continue;
                    BotUnit u = NullArmy.units().get(nm);
                    ServerPlayer p = u == null ? null : server.getPlayerList().getPlayer(u.id);
                    if (p == null || !p.isAlive()) continue;
                    if (Math.hypot(p.getX() - f.x, p.getZ() - f.z) <= ENTER && (air || Math.abs(p.getY() - f.y) <= 4)) enteredAt.put(nm, tick);
                }
                if (tick % 250 == 0) SoldierGameTests.log("W5-CHASE-TRACK %s mode=%s t=%d foe=(%.0f,%.0f,%.0f) entered=%d boss=%s", scene, mode(), tick,
                        f.x - CityRouteGameTests.DX, f.y, f.z - CityRouteGameTests.DZ, enteredAt.size(), boss == null ? "-" : boss.blockPosition().offset(-CityRouteGameTests.DX, 0, -CityRouteGameTests.DZ).toShortString());
                if (tick < (air ? AIR_LIMIT : CHASE_LIMIT)) return;
                done[0] = true;
                int alive = 0, locked = 0;
                List<Double> dist = new ArrayList<>();
                for (String nm : names) {
                    BotUnit u = NullArmy.units().get(nm);
                    ServerPlayer p = u == null ? null : server.getPlayerList().getPlayer(u.id);
                    if (p == null || !p.isAlive()) continue;
                    alive++;
                    if (foe.getUUID().equals(u.lockedOn)) locked++;
                    dist.add(Math.hypot(p.getX() - f.x, p.getZ() - f.z));
                }
                Collections.sort(dist);
                List<Long> ent = new ArrayList<>(enteredAt.values());
                Collections.sort(ent);
                String m0 = meter[0].stop();
                meter[0] = null;
                SoldierGameTests.log("W5-CHASE scene=%s mode=%s salt=%d n=%d alive=%d lockedEnd=%d entered8=%d enterTickMed=%s enterTickP90=%s distEndMed=%s route=%d %s",
                        scene, mode(), SoldierGameTests.SEED_SALT, CHASE_N, alive, locked, enteredAt.size(), ent.isEmpty() ? "-" : ent.get(ent.size() / 2),
                        ent.isEmpty() ? "-" : ent.get((int) Math.min(ent.size() - 1, ent.size() * .9)), dist.isEmpty() ? "-" : String.format(Locale.ROOT, "%.0f", dist.get(dist.size() / 2)),
                        route[0].size(), m0);
                cleanup.run();
                SoldierGameTests.finish(ctx);
            } catch (RuntimeException failure) {
                done[0] = true;
                cleanup.run();
                throw failure;
            }
        });
    }
}
