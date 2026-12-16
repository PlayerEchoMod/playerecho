package io.github.noncontextual.playerecho.brain.control.nav;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.function.LongPredicate;

/**
 * 爬回去的柱子列（docs/design/climb_back.md）：首领走过的那一层（足迹点和它们同层相连的台面）旁边、能从地面一直垫到台面高度的列。
 * 一名兵一段攀爬只选一次列、按列认领（不按首领格分区）；两根同时在垫的柱子不共边也不共角（切比雪夫距离 ≥ 2），柱子不互相推挤。
 * 候选列按首领足迹共享（每名首领一份，足迹往前走了 / 隔 CANDIDATE_EVERY tick 重算），每兵选列时只按自己的位置挑、逐列核一遍。
 * 纯数据 + 只读网格，只在服务端主线程用（根包 ClimbSlots 持有唯一一份）
 */
public final class ClimbColumns {
    /** 认领不续就失效的 tick 数 */
    public static final int TTL = 40;
    /**
     * 往下找地面最多看几格（主世界整个高度 −64..320）：这一列从台面一直到地面能不能垫，按真实高差判；块数够不够另算（Choice.SHORT）。
     * 原来是 64（同 Moves.descend 往下看的格数），录像 15_22_21 屋顶比地面高 130 格，每根列都判「不成列」，兵在台下排队排到底（复核 F1）
     */
    public static final int MAX_RISE = 384;
    /** 足迹从最新往旧看几个点；从足迹点沿台面往外最多几步；台面格数上限 */
    static final int TRAIL_SCAN = 96, DECK_DEPTH = 32, DECK_CAP = 2048;
    /** 候选列重算的最短间隔 / 足迹没动时的最长间隔（方块变了：别人垫上来的柱顶也算台面） */
    static final int CANDIDATE_EVERY = 10, CANDIDATE_MAX_AGE = 100;
    /**
     * 一次选列最多新核几根列（往下逐格看到地面；核过的按首领记住，候选重算前不再核）：新核的不论成不成列都算数。
     * 用满了还没定下来 = PENDING，下一 tick 接着往后核（复核 F8：原来只数成列的，一根都不成列时每次把 1024 根全核一遍）
     */
    static final int VALIDATE_MAX = 16;
    /**
     * 同一首领下别人刚试过「走不上去」的起点：这么近就按 MISS_TTL 半衰期不再各自试一遍只走路的搜索。记在这名首领的共享失败记忆里
     *（backoff_audit_1207 §6.9 a42：CLIMB，键 = 起点格，前提 0；同一起点再走不上去等待翻倍，有人走上去了 walkFound 整张作废）
     */
    static final int MISS_TTL = 300;
    static final double MISS_NEAR = 12;
    /**
     * PROBE 找到的走路路值不值得走：比垫上去（走到台边 + 每格起跳放块）的估计慢 WALK_PREF 倍再加 WALK_SLACK tick 以内才走（远处的梯子 / 楼梯绕太远就垫）；
     * 垫不了（块不够、不许放块）的兵有路就走
     */
    static final double WALK_PREF = 1.5, WALK_SLACK = 100;

    /**
     * 一根列：从 (x, baseY, z) 站着往上垫到脚高 topY；(deckX, topY, deckZ) 是旁边的台面格。ring = 1：台面格与柱顶正交相邻，平走一步过去；
     * ring = 2：隔一格（或只斜着挨），站上柱顶后往正交相邻的 (bx, bz) 搭一块走过去，那一格与台面格正交相邻（多要 1 块）。ring 1 时 (bx, bz) = (x, z)。
     * 搭的这一步是列的一部分（合成路的最后一步 BRIDGE）：不交给普通跟随从柱顶斜着找路（11-15 AC-BRIDGE-6：交出去后从斜角柱顶往首领格搭，走过头掉下 9 格）
     */
    public record Column(int x, int z, int baseY, int topY, int deckX, int deckZ, int ring, int bx, int bz) {
        public int need() {
            return topY - baseY + (ring > 1 ? 1 : 0);
        }
    }

    /**
     * 选列的结果：column 非空 = 选上了（已认领）；否则 short = 最近那根列还差几块（0 = 一根块数够的都没有核到），nearest = 最近那根能用的列（不认领，等的兵去它脚下），
     * busy = 有块数够、却被别人的列挨着占住的候选（排队等，不算做不到）
     */
    public record Choice(Status status, Column column, int shortBy, Column nearest) {
        public boolean busy() {
            return status == Status.BUSY;
        }
    }

    /**
     * FOUND = 选上了；SHORT = 有能用的列、块不够（差 shortBy 块）；BUSY = 块数够的列被别人挨着占着（排队）；
     * NONE = 没有一根能用的列（台面旁边的列都过水 / 碰到不能放块的格 / 没有台面）；PENDING = 这次新核的列用满了，下一 tick 接着核
     */
    public enum Status { FOUND, SHORT, BUSY, NONE, PENDING }

    /** 核过、不成列的候选（记在 Cache.cols 里） */
    private static final Column NO = new Column(0, 0, 0, 0, 0, 0, 0, 0, 0);

    private record Claim(UUID owner, int tick) {}

    private final Map<String, Map<Long, Claim>> claims = new HashMap<>();
    private final Map<UUID, long[]> owned = new HashMap<>();
    private final Map<UUID, String> ownedWorld = new HashMap<>();

    private static final class Cache {
        long newest = Long.MIN_VALUE;
        int at = Integer.MIN_VALUE / 2;
        long[] cells = new long[0];
        /** 这一份候选里核过的列（候选重算时清掉）：同一首领下的兵共用，一根列只往下看一遍 */
        final HashMap<Long, Column> cols = new HashMap<>();
        final io.github.noncontextual.playerecho.brain.core.AtomFailMemory misses = new io.github.noncontextual.playerecho.brain.core.AtomFailMemory();
    }

    private final Map<Object, Cache> caches = new WeakHashMap<>();

    public void clear() {
        claims.clear();
        owned.clear();
        ownedWorld.clear();
        caches.clear();
    }

    static long key(int x, int z) {
        return io.github.noncontextual.playerecho.brain.core.CellKey.column(x, z);
    }

    /** (x, z) 和它的 8 邻都没有别人还在用的认领 */
    public boolean free(String world, UUID me, int x, int z, int now) {
        Map<Long, Claim> m = claims.get(world);
        if (m == null) return true;
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
            Claim c = m.get(key(x + dx, z + dz));
            if (c == null || c.owner.equals(me)) continue;
            if (now - c.tick > TTL) {
                m.remove(key(x + dx, z + dz));
                long[] o = owned.get(c.owner);
                if (o != null && o[0] == key(x + dx, z + dz)) owned.remove(c.owner);
                continue;
            }
            return false;
        }
        return true;
    }

    /** 认领 / 续上 (x, z)；自己原来的认领作废 */
    public void claim(String world, UUID me, int x, int z, int now) {
        long k = key(x, z);
        long[] was = owned.get(me);
        if (was != null && (was[0] != k || !world.equals(ownedWorld.get(me)))) release(me);
        claims.computeIfAbsent(world, w -> new HashMap<>()).put(k, new Claim(me, now));
        owned.put(me, new long[]{k});
        ownedWorld.put(me, world);
    }

    public void release(UUID me) {
        long[] was = owned.remove(me);
        String w = ownedWorld.remove(me);
        if (was == null || w == null) return;
        Map<Long, Claim> m = claims.get(w);
        if (m == null) return;
        Claim c = m.get(was[0]);
        if (c != null && c.owner.equals(me)) m.remove(was[0]);
    }

    /** 候选列最多几根（大屋顶的边很长时只留离台面最近的这些） */
    static final int CANDIDATE_CAP = 1024;

    /**
     * 首领的候选列（打包的 (x, 台面脚高, z)）：trail 是这名首领的足迹（可为 null），leaderCell 是首领此刻站的格（打包，没有为 Long.MIN_VALUE），
     * dest 是这名兵要去的格（打包；足迹和首领格都站不住时——首领在跳、刚落地——拿它当台面的起点）
     */
    public long[] candidates(BlockGrid g, Object site, LeaderTrail trail, long leaderCell, long dest, int now) {
        Cache c = caches.computeIfAbsent(site, k -> new Cache());
        long newest = trail == null ? leaderCell : trail.newest();
        if (now - c.at < CANDIDATE_EVERY || newest == c.newest && now - c.at < CANDIDATE_MAX_AGE) return c.cells;
        c.newest = newest;
        c.at = now;
        c.cells = scan(g, trail, leaderCell, dest);
        c.cols.clear();
        return c.cells;
    }

    /** 同一首领下 start 附近刚有人试过只走路上不去 */
    public boolean recentMiss(Object site, int x, int y, int z, int now) {
        Cache c = caches.get(site);
        if (c == null) return false;
        return c.misses.near(io.github.noncontextual.playerecho.brain.core.AtomFailMemory.Kind.CLIMB,
                k -> Math.abs(Moves.unpackY(k) - y) <= 2 && Math.hypot(Moves.unpackX(k) - x, Moves.unpackZ(k) - z) <= MISS_NEAR,
                0, now, io.github.noncontextual.playerecho.brain.core.AtomFailMemory.RETRY_COST);
    }

    public void miss(Object site, int x, int y, int z, int now) {
        caches.computeIfAbsent(site, k -> new Cache()).misses.record(io.github.noncontextual.playerecho.brain.core.AtomFailMemory.Kind.CLIMB, Moves.pack(x, y, z), 0, now, MISS_TTL);
    }

    /** 有人走上去了（走路搜索找到了完整的路）：这一首领下的「走不上去」记录作废 */
    public void walkFound(Object site) {
        Cache c = caches.get(site);
        if (c != null) c.misses.clear(io.github.noncontextual.playerecho.brain.core.AtomFailMemory.Kind.CLIMB);
    }

    /**
     * 台面 = 足迹点（最新一段，最多 TRAIL_SCAN 个）与首领格出发、同层 4 邻能站的格（离足迹点最多 DECK_DEPTH 步）；候选列 = 台面边上的格（有一个 4 邻不是台面）
     * 周围切比雪夫 2 格内、那一层站不住、柱顶那一格（脚高下 1 格）能放块、站上去以后脚上三格都空的格。隔一格的也要：首领站在 1 × 1 柱顶上时
     * 紧挨着的只有 8 格、两两不共边的只能同时垫两三根，隔一格再多十几根（各自站上柱顶后搭一块过去，同 climbPlan 的奇数格）
     */
    static long[] scan(BlockGrid g, LeaderTrail trail, long leaderCell) {
        return scan(g, trail, leaderCell, Long.MIN_VALUE);
    }

    static long[] scan(BlockGrid g, LeaderTrail trail, long leaderCell, long dest) {
        ArrayList<long[]> frontier = new ArrayList<>();
        Map<Long, Integer> deck = new HashMap<>();
        if (leaderCell != Long.MIN_VALUE) seed(g, leaderCell, deck, frontier);
        if (trail != null && trail.newest() >= 0) {
            long lo = Math.max(trail.segmentStart(), trail.newest() - TRAIL_SCAN + 1);
            for (long s = trail.newest(); s >= lo; s--) seed(g, trail.cell(s), deck, frontier);
        }
        // 足迹、首领格都站不住（首领在半空）：从兵要去的那格（或它下面一两格）起
        if (deck.isEmpty() && dest != Long.MIN_VALUE)
            for (int dy = 0; dy <= 2 && deck.isEmpty(); dy++) seed(g, Moves.pack(Moves.unpackX(dest), Moves.unpackY(dest) - dy, Moves.unpackZ(dest)), deck, frontier);
        int[][] d4 = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        for (int i = 0; i < frontier.size() && deck.size() < DECK_CAP; i++) {
            long[] f = frontier.get(i);
            if (f[1] >= DECK_DEPTH) continue;
            long c = f[0];
            int x = Moves.unpackX(c), y = Moves.unpackY(c), z = Moves.unpackZ(c);
            for (int[] d : d4) {
                long n = Moves.pack(x + d[0], y, z + d[1]);
                if (deck.containsKey(n) || !Moves.standable(g, x + d[0], y, z + d[1]) || Cell.has(g.cell(x + d[0], y, z + d[1]), Cell.WATER)) continue;
                deck.put(n, (int) f[1] + 1);
                frontier.add(new long[]{n, f[1] + 1});
            }
        }
        java.util.LinkedHashSet<Long> out = new java.util.LinkedHashSet<>();
        java.util.HashSet<Long> seen = new java.util.HashSet<>();
        for (long[] f : frontier) {
            if (out.size() >= CANDIDATE_CAP) break;
            long c = f[0];
            int x = Moves.unpackX(c), y = Moves.unpackY(c), z = Moves.unpackZ(c);
            boolean edge = false;
            for (int[] d : d4) edge |= !deck.containsKey(Moves.pack(x + d[0], y, z + d[1]));
            if (!edge) continue;
            for (int dx = -2; dx <= 2; dx++) for (int dz = -2; dz <= 2; dz++) {
                long n = Moves.pack(x + dx, y, z + dz);
                if ((dx == 0 && dz == 0) || deck.containsKey(n) || !seen.add(n)) continue;
                if (!Moves.placeable(g.cell(x + dx, y - 1, z + dz)) || !top(g, x + dx, y, z + dz)) continue;
                out.add(n);
            }
        }
        long[] a = new long[out.size()];
        int i = 0;
        for (long v : out) a[i++] = v;
        return a;
    }

    private static void seed(BlockGrid g, long c, Map<Long, Integer> deck, List<long[]> frontier) {
        if (deck.containsKey(c) || !Moves.standable(g, Moves.unpackX(c), Moves.unpackY(c), Moves.unpackZ(c))) return;
        deck.put(c, 0);
        frontier.add(new long[]{c, 0});
    }

    /** 柱顶站上去：脚、头与起跳要的第三格都空（最后一块垫完人在脚高下 1 格起跳，头顶要空 3 格） */
    private static boolean top(BlockGrid g, int x, int y, int z) {
        return Cell.feet(g.cell(x, y, z)) && !Cell.has(g.cell(x, y, z), Cell.WATER | Cell.LOW) && Cell.head(g.cell(x, y + 1, z)) && Cell.head(g.cell(x, y + 2, z));
    }

    /**
     * 往下找这一列的地面：从柱顶那一格（topY − 1）往下每格都能放块（空、不是水 / 危险格），直到下面一格是能站的地面；地面那一格得站得住、
     * 四邻至少一格同高 ±1 站得住（走得过来：别人垫了一半的柱顶不算地面）。站在台面高度以下不到 2 格的不是要垫的列。不成立返回 null
     */
    static Column column(BlockGrid g, long cand, int[] deckXZ) {
        int x = Moves.unpackX(cand), ty = Moves.unpackY(cand), z = Moves.unpackZ(cand);
        int y = ty - 1;
        for (int k = 0; k < MAX_RISE; k++, y--) {
            int c = g.cell(x, y, z);
            if (Cell.floor(c)) {
                int base = y + 1;
                if (ty - base < 2 || !Moves.standable(g, x, base, z) || !approachable(g, x, base, z)) return null;
                return new Column(x, z, base, ty, deckXZ[0], deckXZ[1], deckXZ[2], deckXZ.length > 3 ? deckXZ[3] : x, deckXZ.length > 3 ? deckXZ[4] : z);
            }
            if (!Moves.placeable(c)) return null;
        }
        return null;
    }

    private static boolean approachable(BlockGrid g, int x, int y, int z) {
        for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}})
            for (int dy = -1; dy <= 1; dy++) if (Moves.standable(g, x + d[0], y + dy, z + d[1])) return true;
        return false;
    }

    /**
     * 候选列旁边的台面格 {deckX, deckZ, ring, bx, bz}：同层正交相邻能站的格（ring 1，b = 列本身）；没有就找一格正交相邻、能搭（下面能放块、脚头三格空）、
     * 又与某个台面格正交相邻的格 b（ring 2：柱顶 → 搭到 b → 挨着台面）。两样都没有（台面只斜着隔两格）不成列
     */
    static int[] deckOf(BlockGrid g, long cand) {
        int x = Moves.unpackX(cand), y = Moves.unpackY(cand), z = Moves.unpackZ(cand);
        int[][] d4 = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        for (int[] d : d4) if (Moves.standable(g, x + d[0], y, z + d[1])) return new int[]{x + d[0], z + d[1], 1, x, z};
        for (int[] b : d4) {
            int bx = x + b[0], bz = z + b[1];
            if (!Moves.placeable(g.cell(bx, y - 1, bz)) || !top(g, bx, y, bz)) continue;
            for (int[] d : d4) {
                int dx = bx + d[0], dz = bz + d[1];
                if (dx == x && dz == z) continue;
                if (Moves.standable(g, dx, y, dz)) return new int[]{dx, dz, 2, bx, bz};
            }
        }
        return null;
    }

    /**
     * 选列：候选里只看比兵脚高 minRise 以上的，按「水平距离 + 要垫的块数 / 4」由近到远看，bad 是这名兵这一段试过不成的列。
     * 核过的列按首领记住（site 那一份候选），这次最多新核 VALIDATE_MAX 根；块数够、没被挨着占的第一根当场再核一遍再认领。
     * 都看完：有块数够、被占着的 = BUSY；有能用的、块不够 = SHORT（最近那根与差几块）；一根能用的都没有 = NONE
     */
    public Choice choose(BlockGrid g, Object site, String world, UUID me, long[] cands, double px, int py, double pz, int minRise, int blocks, LongPredicate bad, int now) {
        Cache cache = caches.computeIfAbsent(site, k -> new Cache());
        int n = Math.min(cands.length, 1 << 20);
        long[] order = new long[n];
        int m = 0;
        for (int i = 0; i < n; i++) {
            long c = cands[i];
            int ty = Moves.unpackY(c);
            if (ty - py <= minRise || bad.test(key(Moves.unpackX(c), Moves.unpackZ(c)))) continue;
            double dx = Moves.unpackX(c) + 0.5 - px, dz = Moves.unpackZ(c) + 0.5 - pz;
            double score = Math.sqrt(dx * dx + dz * dz) + (ty - py) / 4.0 + ringPenalty(g, c);
            // 分数（1/64 格）放高位、下标放低 20 位：一次 long 排序，不装箱
            order[m++] = (long) (score * 64) << 20 | i;
        }
        java.util.Arrays.sort(order, 0, m);
        Column nearest = null;
        int fresh = 0, shortBy = 0;
        boolean busy = false;
        for (int j = 0; j < m; j++) {
            long c = cands[(int) (order[j] & 0xFFFFF)];
            int x = Moves.unpackX(c), z = Moves.unpackZ(c);
            Column col = cache.cols.get(c);
            if (col == null) {
                // 新核的用满了：已经见过能用的列（块不够 / 被占着）就按已看的下结论（再远的列高差差不多），一根都没见过才 PENDING 接着核
                if (fresh >= VALIDATE_MAX) {
                    if (busy) return new Choice(Status.BUSY, null, 0, nearest);
                    if (nearest != null) return new Choice(Status.SHORT, null, shortBy, nearest);
                    return new Choice(Status.PENDING, null, 0, null);
                }
                fresh++;
                col = validate(g, c);
                cache.cols.put(c, col);
            }
            if (col == NO) continue;
            if (!free(world, me, x, z, now)) {
                busy |= col.need() <= blocks;
                continue;
            }
            if (col.need() <= blocks) {
                // 记住的结果可能旧了（别人垫完的柱子、刚放的块）：认领前按现在的方块再核一遍
                Column cur = validate(g, c);
                if (cur == NO || cur.need() > blocks) {
                    cache.cols.put(c, cur);
                    continue;
                }
                claim(world, me, x, z, now);
                return new Choice(Status.FOUND, cur, 0, nearest == null ? cur : nearest);
            }
            if (nearest == null) nearest = col;
            if (shortBy == 0 || col.need() - blocks < shortBy) shortBy = col.need() - blocks;
        }
        if (busy) return new Choice(Status.BUSY, null, 0, nearest);
        return nearest != null ? new Choice(Status.SHORT, null, shortBy, nearest) : new Choice(Status.NONE, null, 0, null);
    }

    /** 不用共享记忆的选列（单测）：同上，记忆按 me 记 */
    public Choice choose(BlockGrid g, String world, UUID me, long[] cands, double px, int py, double pz, int minRise, int blocks, LongPredicate bad, int now) {
        return choose(g, me, world, me, cands, px, py, pz, minRise, blocks, bad, now);
    }

    private static Column validate(BlockGrid g, long c) {
        int[] deck = deckOf(g, c);
        Column col = deck == null ? null : column(g, c, deck);
        return col == null ? NO : col;
    }

    /** 垫上去的估计耗时（tick）：走到台边（疾跑）+ 每格起跳、放块（不计材料罚分，同搜索口径不一，O11 拟合时合并） */
    static double pillarTicks(double horiz, int rise) {
        // O11 第 2 批由效用 U 的 E·g(n) 取代，暂不合并（docs/design/movement_fit_o11.md §3.2）
        return horiz * Moves.SPRINT + rise * io.github.noncontextual.playerecho.brain.control.route.Primitives.pillarStep(0);
    }

    /** PROBE 找到的走路路（耗时 walkTicks）值得走：垫不了，或不比垫上去慢太多 */
    public static boolean walkWorth(double walkTicks, double horiz, int rise, boolean canPillar) {
        return !canPillar || walkTicks <= WALK_PREF * pillarTicks(horiz, rise) + WALK_SLACK;
    }

    /**
     * 自己垫了一半的柱子上、从脚高 fromY 往上到 topY 还垫得上去：每格能放块、柱顶头上三格空（同 column 的判法，只看这一截）。
     * 垫柱停住（ASCEND_STALL）时用：还垫得上去就在原柱接着垫，不弃柱
     */
    public static boolean clearAbove(BlockGrid g, int x, int fromY, int z, int topY) {
        for (int y = fromY; y < topY; y++) if (!Moves.placeable(g.cell(x, y, z))) return false;
        return top(g, x, topY, z);
    }

    /** 隔一格的列（站上柱顶还要搭一块）排在紧挨着的后面：按选列时的顺序加 RING2_PENALTY 格的距离 */
    static final double RING2_PENALTY = 2;

    private static double ringPenalty(BlockGrid g, long c) {
        int x = Moves.unpackX(c), y = Moves.unpackY(c), z = Moves.unpackZ(c);
        for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) if (Moves.standable(g, x + d[0], y, z + d[1])) return 0;
        return RING2_PENALTY;
    }

    /** 柱子路：从脚下 (x, fromY, z) 起每一步垫一块、升一格，到脚高 topY */
    public static Path pillar(int x, int fromY, int z, int topY) {
        List<Path.Step> steps = new ArrayList<>(topY - fromY + 1);
        steps.add(new Path.Step(x, fromY, z, Moves.Kind.START, null));
        for (int y = fromY; y < topY; y++) steps.add(new Path.Step(x, y + 1, z, Moves.Kind.PILLAR, new long[]{Moves.pack(x, y, z)}));
        return new Path(List.copyOf(steps), true);
    }

    /** 这根列的合成路：从脚高 fromY 垫到柱顶；ring 2 再往 (bx, bz) 搭一块走过去（站在柱顶上时只剩这一步） */
    public static Path pillar(Column c, int fromY) {
        if (c.ring() < 2) return pillar(c.x(), fromY, c.z(), c.topY());
        List<Path.Step> steps = new ArrayList<>(pillar(c.x(), Math.min(fromY, c.topY()), c.z(), c.topY()).steps());
        steps.add(new Path.Step(c.bx(), c.topY(), c.bz(), Moves.Kind.BRIDGE, new long[]{Moves.pack(c.bx(), c.topY() - 1, c.bz())}));
        return new Path(List.copyOf(steps), true);
    }
}
