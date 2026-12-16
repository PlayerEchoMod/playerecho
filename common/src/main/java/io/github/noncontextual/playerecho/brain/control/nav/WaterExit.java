package io.github.noncontextual.playerecho.brain.control.nav;

import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;

/**
 * 出水（docs/design/water_exit.md）：兵在水里、要去的地方在岸上时，先找「最好的出口」并沿一条水里的路过去，上了岸再照常寻路。
 * 出口三种：BANK = 水面那格旁边一个上得去的干地可站格（脚高 ≤ 水面那格 + 1：原版从水里爬上去的高度）；PLACE = 贴着墙的水面格放一块、
 * 踩上去（身上有方块、许放块）；AIR = 最近的能换气的格（在盖着的水下、气不够游到岸时先去这里）。
 * <p>图：一列水里连着的一串「身体能待的格」只取最上面那格当节点（W1 / SwimSurface 的同一做法：开阔水面一个节点一列），节点之间按列走：
 * 邻列同一高度身体能进 → 进那一串的顶；不能进时潜水者沿自己这一列往下至多 8 格找能横过去的高度（桥下、冰下、墙下的缝），漂浮者至多 1 格。
 * 身体能待：潜水者（会疾跑游泳、按潜泳姿态 0.6 高）一格水就够；漂浮者（站立姿态 1.8 高）要脚那格是水、头那格是水或空。
 * <p>按格数的广度优先，最远 radius 格、至多 cap 个节点；找到的出口按「游过去的 tick + 上岸以后到目标的估计 tick」打分，游的 tick 已经超过最好的分就停。
 * 不看规划的气预算（逃生不是潜水计划）：气只用来判一条去岸的路能不能一口气游过它的第一段盖着的水（不能就先去 AIR）。纯函数，只读格分类。
 */
public final class WaterExit {
    private WaterExit() {}

    public enum Kind { BANK, PLACE, DIG, AIR }

    /** w5r/l2; R1126 L3b H11 */
    public static boolean plannedCrossing(Path fp, boolean direct, BlockGrid g, double gx, double gy, double gz) {
        if (fp == null || direct || fp.size() <= 1) return false;
        Path.Step end = fp.last();
        if (Cell.has(g.cell(end.x(), end.y(), end.z()), Cell.WATER)) return false;
        if (fp.complete()) return true;
        // R1126 L3b H11
        for (int i = 1; i < fp.size(); i++) {
            Path.Step a = fp.get(i - 1), b = fp.get(i);
            if (b.kind() == Moves.Kind.SWIM && b.y() < a.y() - 1 && !Cell.has(g.cell(b.x(), b.y(), b.z()), Cell.WATER)) return true;
        }
        Path.Step start = fp.get(0);
        return distanceSquared(end, gx, gy, gz) < distanceSquared(start, gx, gy, gz);
    }

    private static double distanceSquared(Path.Step step, double x, double y, double z) {
        double dx = step.x() + 0.5 - x, dy = step.y() - y, dz = step.z() + 0.5 - z;
        return dx * dx + dy * dy + dz * dz;
    }

    /**
     * kind；(x, y, z) = 做完以后站在哪：BANK 岸上的可站格，PLACE 放下那块上面的格，DIG 挖开的缺口里的格，AIR 那个能换气的水格；place = PLACE 要放进去的水格（其余 NO）；
     * dig = DIG 要挖开的两格（先下后上，已经空着的不列；其余空数组）；route = 从起点节点（下标 0）到最后一个水里节点的节点格（AIR 的最后一格就是它自己）；
     * score = 打分（tick，含排队）；swim = 游到最后一个水节点的 tick（认领表的到达时刻）；firstCovered = 路上第一段盖着的水有几格
     */
    public record Exit(Kind kind, int x, int y, int z, long place, long[] dig, long[] route, double score, double swim, int firstCovered) {
        /** 这个出口要改动的格（PLACE 放进去的水格、DIG 挖开的下面那格；BANK / AIR 为 NO）：同一格只许一个人动 */
        public long work() {
            return kind == Kind.PLACE ? place : kind == Kind.DIG ? pack(x, y, z) : NO;
        }

        public long stand() {
            return pack(x, y, z);
        }

        public long approach() {
            return route[route.length - 1];
        }

        private static long pack(int x, int y, int z) {
            return Moves.pack(x, y, z);
        }
    }

    /**
     * 别人的出口（docs/design/water_exit.md §1「认领」）：同一军里看得见彼此往哪游的兵不挤同一个出口。纯规划用的查询，实现由调用方给
     * （ExitClaimTable + 这名兵自己上不去的出口）
     */
    public interface Contest {
        /** 从水节点 approach 上 stand 这个站点（BANK / DIG 挖好以后），游 arrive tick 到：前面排着的人要等多久（tick）；用不了（有人要在这里放块 / 挖、这名兵上不去）为 +∞ */
        double bank(long stand, long approach, double arrive);

        /** 要改动 work 这一格（放块 / 挖）、站 stand、从 approach 动手：没被别人占着 */
        boolean work(long work, long stand, long approach);

        Contest NONE = new Contest() {
            @Override
            public double bank(long stand, long approach, double arrive) {
                return 0;
            }

            @Override
            public boolean work(long work, long stand, long approach) {
                return true;
            }
        };
    }

    public static final long NO = io.github.noncontextual.playerecho.brain.control.route.ExitClaimTable.NO;

    /**
     * diver = 按潜泳姿态（一格高）判身体；tpb = 水里每格 tick；air = 剩下的气能在水下待多少 tick；fullAir = 满气（规划一口气，AirBudget.planBudget）；
     * margin = 气的余量；place = 身上有方块且许放块；digMax = 漂着挖开一格最多肯花几 tick（0 = 不许挖：没许挖、没工具）；contest = 别人的出口（null = 没有）
     */
    public record Caps(boolean diver, double tpb, double air, double fullAir, int margin, boolean place, int digMax, Contest contest) {
        public Caps(boolean diver, double tpb, double air, double fullAir, int margin, boolean place) {
            this(diver, tpb, air, fullAir, margin, place, 0, null);
        }

        Contest c() {
            return contest == null ? Contest.NONE : contest;
        }
    }

    /**
     * 半径（格）与节点上限：节点上限才是真正的界（开阔水面约 36 格就到上限）；半径放宽是给窄水道（60 格长的水下通道、长运河）的：
     * 规划好的长水路分段走，一段的终点在水里时出水接管，半径不够就只看得见来的那一边（11-14 AC-SWIM-5 呼吸：在西池与西岸之间来回）
     */
    public static final int RADIUS = 96, CAP = 4096;
    /** 漂浮者 / 潜水者横过去时沿自己这一列往下至多找几格 */
    static final int DROP_FLOAT = 1, DROP_DIVE = 8;
    /** 上岸以后往上每格的估计 tick（只用来在高度不同的几个岸之间分高下）；放块出口再按墙高 × Primitives.pillarStep(placePenalty) 估计爬上去的代价 */
    static final double CLIMB = 2 * Moves.SPRINT;
    /** R1126 L3b H9 */
    static final int DROP_OK = 3;
    /** 放一块 + 跳上去：走 Primitives.pillarStep(0) 单一事实源 */

    /** 诊断 / 性能：上一次 plan 展开了几个节点 */
    public static int lastNodes;

    /** 身体能待在 (x, y, z) 这一格水里 */
    public static boolean body(BlockGrid g, boolean diver, int x, int y, int z) {
        int f = g.cell(x, y, z);
        if (!Cell.has(f, Cell.WATER) || !Cell.feet(f) || Cell.has(f, Cell.LOW)) return false;
        return diver || Cell.head(g.cell(x, y + 1, z));
    }

    /** 包含 (x, y, z) 的那一串身体格最上面那格的 y */
    public static int top(BlockGrid g, boolean diver, int x, int y, int z) {
        int t = y;
        while (t - y < SwimSurface.RUN_MAX && body(g, diver, x, t + 1, z)) t++;
        return t;
    }

    /** 在这一格能换气：上面一格不是水、头能进（空气、开着的门）；睡莲、冰、天花板、水都不行 */
    public static boolean breathable(BlockGrid g, int x, int y, int z) {
        int u = g.cell(x, y + 1, z);
        return !Cell.has(u, Cell.WATER) && Cell.head(u);
    }

    /** 兵脚高 py 在 (bx, bz) 这一列：起点格（兵所在的那一格身体格，R1126 H9；plan 自己往上接到这一串的顶）；不在水里的身体格里为 NO */
    public static long start(BlockGrid g, boolean diver, int bx, double py, int bz) {
        int y = PathSearch.floor(py + 0.01);
        for (int dy : new int[]{0, 1, -1}) {
            if (body(g, diver, bx, y + dy, bz)) return Moves.pack(bx, y + dy, bz);
        }
        return NO;
    }

    /**
     * 最好的出口；(sx, sy, sz) = 起点节点（{@link #start}），(gx, gy, gz) = 上岸以后要去的格。没有出口为 null：起点本来就能换气、半径内没有岸也放不了块；
     * 起点盖着、哪里都换不了气（半径内）也为 null
     */
    public static Exit plan(BlockGrid g, int sx, int sy, int sz, int gx, int gy, int gz, Caps c) {
        return plan(g, sx, sy, sz, gx, gy, gz, c, RADIUS, CAP);
    }

    public static Exit plan(BlockGrid g, int sx, int sy, int sz, int gx, int gy, int gz, Caps c, int radius, int cap) {
        int drop = c.diver() ? DROP_DIVE : DROP_FLOAT;
        // O11 第 2 批由效用 U 的 E·g(n) 取代，暂不合并（docs/design/movement_fit_o11.md §3.2）
        double pillar = io.github.noncontextual.playerecho.brain.control.route.Primitives.pillarStep(io.github.noncontextual.playerecho.brain.control.route.RouteParams.get().placePenalty());
        Contest con = c.c();
        // 每个节点：父节点、游过的格数、路上第几段盖着的水（0 = 还没碰到，1 = 在第一段里，2 = 第一段已过）、第一段的格数、这一段连着盖着的格数、
        // 这条路每一段盖着的水都能一口气游完（第一段按现在剩下的气，之后按满气：中途在能换气处补满）
        Long2IntOpenHashMap idx = new Long2IntOpenHashMap();
        idx.defaultReturnValue(-1);
        int len = Math.min(cap, 1024);
        long[] node = new long[len];
        int[] parent = new int[len], dist = new int[len], phase = new int[len], first = new int[len], run = new int[len];
        boolean[] ok = new boolean[len];
        long s0 = Moves.pack(sx, sy, sz);
        boolean startCovered = !breathable(g, sx, sy, sz);
        node[0] = s0;
        parent[0] = -1;
        phase[0] = startCovered ? 1 : 0;
        first[0] = run[0] = startCovered ? 1 : 0;
        ok[0] = !startCovered || fits(c, 1, true);
        idx.put(s0, 0);
        int n = 1, head = 0;
        double best = Double.POSITIVE_INFINITY;
        int bestAt = -1, airAt = -1, bx = 0, by = 0, bz = 0;
        boolean unfit = false;
        Kind bestKind = null;
        long bestPlace = NO;
        // R1126 H9：起点在一串身体格的半中间：这一列 [lo, 顶) 每一层旁边同高的干地可站格都是岸，游过去按竖直格数计；顶另作节点（见下）
        int sTop = top(g, c.diver(), sx, sy, sz), lo = sy;
        while (c.diver() && sy - lo < DROP_DIVE && body(g, true, sx, lo - 1, sz)) lo--;
        int midH = sy, midX = sx, midZ = sz;
        boolean mid = false;
        // 最近的半中间走出去的干地格：盖着的水里它也是能换气处（AIR，SwimControl 的反射上浮用）
        int outH = Integer.MIN_VALUE, outX = 0, outZ = 0, outVX = sx, outVZ = sz;
        for (int h = lo; h < sTop; h++) {
            double swim = Math.abs(h - sy) * c.tpb();
            if (swim >= best && outH != Integer.MIN_VALUE) continue;
            long ap = Moves.pack(sx, h, sz);
            for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                int nx = sx + d[0], nz = sz + d[1];
                if (Cell.has(g.cell(nx, h, nz), Cell.WATER) || !g.standable(nx, h, nz) || g.danger(nx, h, nz)) continue;
                if (outH == Integer.MIN_VALUE || Math.abs(h - sy) < outCells(outH, sy, outVX, outVZ, sx, sz)) {
                    outH = h;
                    outX = nx;
                    outZ = nz;
                    outVX = sx;
                    outVZ = sz;
                }
                if (!ok[0] || swim >= best) continue;
                double wait = con.bank(Moves.pack(nx, h, nz), ap, swim);
                if (wait == Double.POSITIVE_INFINITY) continue;
                double sc = swim + wait + onward(g, c, nx, h, nz, gx, gy, gz, best - swim - wait);
                if (sc < best) {
                    best = sc;
                    bestAt = 0;
                    bestKind = Kind.BANK;
                    bx = nx;
                    by = h;
                    bz = nz;
                    bestPlace = NO;
                    midH = h;
                    midX = sx;
                    midZ = sz;
                    mid = true;
                }
            }
            // R1126 L3b H9
            for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                int cx = sx + d[0], cz = sz + d[1];
                double sw = (Math.abs(h - sy) + 1) * c.tpb();
                if (!body(g, c.diver(), sx, h, sz) || !body(g, c.diver(), cx, h, cz)) continue;
                long via = Moves.pack(cx, h, cz);
                for (int[] e : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                    int nx = cx + e[0], nz = cz + e[1];
                    if (nx == sx && nz == sz) continue;
                    if (Cell.has(g.cell(nx, h, nz), Cell.WATER) || !g.standable(nx, h, nz) || g.danger(nx, h, nz)) continue;
                    if (outH == Integer.MIN_VALUE || Math.abs(h - sy) + 1 < outCells(outH, sy, outVX, outVZ, sx, sz)) {
                        outH = h;
                        outX = nx;
                        outZ = nz;
                        outVX = cx;
                        outVZ = cz;
                    }
                    if (!ok[0] || sw >= best) continue;
                    double wait = con.bank(Moves.pack(nx, h, nz), via, sw);
                    if (wait == Double.POSITIVE_INFINITY) continue;
                    double sc = sw + wait + onward(g, c, nx, h, nz, gx, gy, gz, best - sw - wait);
                    if (sc < best) {
                        best = sc;
                        bestAt = 0;
                        bestKind = Kind.BANK;
                        bx = nx;
                        by = h;
                        bz = nz;
                        bestPlace = NO;
                        midH = h;
                        midX = cx;
                        midZ = cz;
                        mid = true;
                    }
                }
            }
        }
        // 挖缺口：只在半径内没有岸、也放不了块时才用（漂着挖 ÷ 5 慢；录像里漂着对墙挥镐正是要去掉的那件事），单独记最好的一个
        double dig = Double.POSITIVE_INFINITY;
        int digAt = -1, dgx = 0, dgy = 0, dgz = 0;
        long[] digCut = null;
        int[][] d4 = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        while (head < n) {
            int i = head++;
            long cur = node[i];
            int x = Moves.unpackX(cur), y = Moves.unpackY(cur), z = Moves.unpackZ(cur);
            double swim = dist[i] * c.tpb();
            if (swim >= best) break;
            boolean air = breathable(g, x, y, z);
            if (air && airAt < 0) airAt = i;
            if (air) {
                for (int[] d : d4) {
                    int nx = x + d[0], nz = z + d[1];
                    // 岸：同一高度或高一格的干地可站格（高一格时要是整块的顶：脚高 y + 1 ≈ 水面 + 0.11，原版贴岸跳得上去）；前面排着人的站点加上排队的 tick
                    for (int ny = y; ny <= y + 1; ny++) {
                        if (Cell.has(g.cell(nx, ny, nz), Cell.WATER) || !g.standable(nx, ny, nz) || g.danger(nx, ny, nz)) continue;
                        if (ny > y && g.standY(nx, ny, nz) > y + 1 + 1e-6) continue;
                        if (!ok[i]) {
                            unfit = true;
                            break;
                        }
                        double wait = con.bank(Moves.pack(nx, ny, nz), cur, swim);
                        if (wait == Double.POSITIVE_INFINITY) continue;
                        double sc = swim + wait + onward(g, c, nx, ny, nz, gx, gy, gz, best - swim - wait);
                        if (sc < best) {
                            best = sc;
                            bestAt = i;
                            mid = false;
                            bestKind = Kind.BANK;
                            bx = nx;
                            by = ny;
                            bz = nz;
                            bestPlace = NO;
                        }
                        break;
                    }
                    if (c.place()) {
                        double wall = placeStep(g, x, z, nx, y, nz);
                        if (wall >= 0 && !ok[i]) unfit = true;
                        else if (wall >= 0 && con.work(Moves.pack(nx, y, nz), Moves.pack(nx, y + 1, nz), cur)) {
                            double fixed = swim + io.github.noncontextual.playerecho.brain.control.route.Primitives.pillarStep(0) + wall * pillar;
                            double sc = fixed + onward(g, c, nx, y + 1, nz, gx, gy, gz, best - fixed);
                            if (sc < best) {
                                best = sc;
                                bestAt = i;
                            mid = false;
                                bestKind = Kind.PLACE;
                                bx = nx;
                                by = y + 1;
                                bz = nz;
                                bestPlace = Moves.pack(nx, y, nz);
                            }
                        }
                    }
                    if (c.digMax() > 0 && bestAt < 0) {
                        long[] cut = digStep(g, x, z, nx, y, nz, c.digMax());
                        long st = Moves.pack(nx, y + 1, nz);
                        if (cut != null && !ok[i]) unfit = true;
                        else if (cut != null && con.work(st, st, cur)) {
                            double fixed = swim + digCost(g, cut) + Moves.JUMP_UP + wallAbove(g, nx, y + 2, nz) * DIG_ROW;
                            double sc = fixed + onward(g, c, nx, y + 1, nz, gx, gy, gz, dig - fixed);
                            if (sc < dig) {
                                dig = sc;
                                digAt = i;
                                dgx = nx;
                                dgy = y + 1;
                                dgz = nz;
                                digCut = cut;
                            }
                        }
                    }
                }
            }
            if (n >= cap) continue;
            for (int[] d : d4) {
                int nx = x + d[0], nz = z + d[1];
                if (Math.abs(nx - sx) > radius || Math.abs(nz - sz) > radius) continue;
                long nb = NO;
                for (int k = 0; k <= drop; k++) {
                    int ly = y - k;
                    if (k > 0 && !body(g, c.diver(), x, ly, z)) break;
                    if (body(g, c.diver(), nx, ly, nz)) {
                        nb = Moves.pack(nx, top(g, c.diver(), nx, ly, nz), nz);
                        break;
                    }
                }
                if (nb == NO || idx.get(nb) >= 0) continue;
                if (n == node.length) {
                    len = Math.min(cap, len * 2);
                    node = java.util.Arrays.copyOf(node, len);
                    parent = java.util.Arrays.copyOf(parent, len);
                    dist = java.util.Arrays.copyOf(dist, len);
                    phase = java.util.Arrays.copyOf(phase, len);
                    first = java.util.Arrays.copyOf(first, len);
                    run = java.util.Arrays.copyOf(run, len);
                    ok = java.util.Arrays.copyOf(ok, len);
                }
                int ny = Moves.unpackY(nb);
                boolean cov = !breathable(g, nx, ny, nz);
                int ph = cov ? (phase[i] == 2 ? 2 : 1) : (phase[i] == 1 ? 2 : phase[i]);
                node[n] = nb;
                parent[n] = i;
                dist[n] = dist[i] + 1 + Math.abs(ny - y);
                phase[n] = ph;
                run[n] = cov ? run[i] + 1 : 0;
                first[n] = cov && ph == 1 ? first[i] + 1 : first[i];
                ok[n] = ok[i] && (!cov || fits(c, run[n], ph == 1));
                idx.put(nb, n);
                n++;
                if (n >= cap) break;
            }
            // R1126 H9：起点不是顶时，这一串的顶也是节点（游上去按竖直格数计）
            if (i == 0 && sTop > sy && n < cap && n < node.length) {
                long nb = Moves.pack(sx, sTop, sz);
                if (idx.get(nb) < 0) {
                    boolean cov = !breathable(g, sx, sTop, sz);
                    int ph = cov ? (phase[0] == 2 ? 2 : 1) : (phase[0] == 1 ? 2 : phase[0]);
                    node[n] = nb;
                    parent[n] = 0;
                    dist[n] = sTop - sy;
                    phase[n] = ph;
                    run[n] = cov ? run[0] + sTop - sy : 0;
                    first[n] = cov && ph == 1 ? first[0] + sTop - sy : first[0];
                    ok[n] = ok[0] && (!cov || fits(c, run[n], ph == 1));
                    idx.put(nb, n);
                    n++;
                }
            }
        }
        lastNodes = n;
        if (mid) {
            boolean side = midX != sx || midZ != sz;
            long up = Moves.pack(sx, midH, sz), across = Moves.pack(midX, midH, midZ);
            long[] r = !side ? (midH == sy ? new long[]{s0} : new long[]{s0, up}) : midH == sy ? new long[]{s0, across} : new long[]{s0, up, across};
            return new Exit(Kind.BANK, bx, by, bz, NO, NONE, r, best, (Math.abs(midH - sy) + (side ? 1 : 0)) * c.tpb(), first[0]);
        }
        if (bestAt >= 0) return new Exit(bestKind, bx, by, bz, bestPlace, NONE, route(node, parent, bestAt), best, dist[bestAt] * c.tpb(), first[bestAt]);
        if (digAt >= 0) return new Exit(Kind.DIG, dgx, dgy, dgz, NO, digCut, route(node, parent, digAt), dig, dist[digAt] * c.tpb(), first[digAt]);
        // 去不了岸：盖着的水下先去最近的能换气处；在能换气处但气不够游过去那一段盖着的水：就在这里换气（AIR = 起点）
        // R1126 H9：半中间走出去比游到能换气的顶近
        int outN = outH == Integer.MIN_VALUE ? 0 : outCells(outH, sy, outVX, outVZ, sx, sz);
        if (outH != Integer.MIN_VALUE && (startCovered || unfit) && (airAt < 0 || outN < dist[airAt])) {
            boolean side = outVX != sx || outVZ != sz;
            long up = Moves.pack(sx, outH, sz), across = Moves.pack(outVX, outH, outVZ);
            long[] r = !side ? (outH == sy ? new long[]{s0} : new long[]{s0, up}) : outH == sy ? new long[]{s0, across} : new long[]{s0, up, across};
            return new Exit(Kind.AIR, outX, outH, outZ, NO, NONE, r, outN * c.tpb(), outN * c.tpb(), first[0]);
        }
        if (airAt >= 0 && (startCovered || unfit))
            return new Exit(Kind.AIR, Moves.unpackX(node[airAt]), Moves.unpackY(node[airAt]), Moves.unpackZ(node[airAt]), NO, NONE, route(node, parent, airAt),
                    dist[airAt] * c.tpb(), dist[airAt] * c.tpb(), first[airAt]);
        return null;
    }

    /** R1126 L3b H9 */
    private static int outCells(int h, int sy, int vx, int vz, int sx, int sz) {
        return Math.abs(h - sy) + (vx != sx || vz != sz ? 1 : 0);
    }

    private static final long[] NONE = new long[0];

    /** 缺口挖好以后往上每一层：在干地上挖开两格（按好镐挖石头约 8 tick + 每块 6 tick 的冷却与挪准星）再跳上去；只用来在几个缺口之间分高下 */
    static final double DIG_ROW = Moves.JUMP_UP + 2 * (8 + 6);

    /**
     * 从水面格 (x, y, z) 对着旁边的墙 (nx, nz) 挖一个两格高的缺口站进去（原版漂着也能挖，÷ 5 慢）：墙在水面那一层是整块（缺口的地面），
     * 上面两格要挖开的都挖得动（≤ max tick；McBlockGrid 的硬名单：上面是会掉的方块、旁边是岩浆就不挖），挖开以后旁边和上面没有水灌进来。
     * 成立时返回要挖的格（先下后上，已经空着的不列）；本来就都空着（那是岸）或不成立为 null
     */
    static long[] digStep(BlockGrid g, int x, int z, int nx, int y, int nz, int max) {
        if (!Cell.floor(g.cell(nx, y, nz))) return null;
        long[] out = new long[2];
        int n = 0;
        for (int k = 1; k <= 2; k++) {
            int yy = y + k, c = g.cell(nx, yy, nz);
            if (Cell.has(c, Cell.WATER)) return null;
            boolean clear = k == 1 ? Cell.feet(c) && !Cell.has(c, Cell.LOW) : Cell.head(c);
            if (!clear) {
                if (Cell.hazard(c)) return null;
                int t = g.breakTicks(nx, yy, nz, true, false);
                if (t == BlockGrid.NO_BREAK || t > max) return null;
                out[n++] = Moves.pack(nx, yy, nz);
            }
            for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                if (nx + d[0] == x && nz + d[1] == z) continue;
                if (Cell.has(g.cell(nx + d[0], yy, nz + d[1]), Cell.WATER)) return null;
            }
        }
        if (Cell.has(g.cell(nx, y + 3, nz), Cell.WATER)) return null;
        return n == 0 ? null : java.util.Arrays.copyOf(out, n);
    }

    private static double digCost(BlockGrid g, long[] cut) {
        double t = 0;
        for (long e : cut) t += g.breakTicks(Moves.unpackX(e), Moves.unpackY(e), Moves.unpackZ(e), true, false) + 6;
        return t;
    }

    /** (x, y, z) 起往上连着几格整块（缺口上面还要爬几层，≤ 6） */
    private static int wallAbove(BlockGrid g, int x, int y, int z) {
        int h = 0;
        while (h < 6 && Cell.floor(g.cell(x, y + 1 + h, z))) h++;
        return h;
    }

    /**
     * 这个出口此刻还成立（重找时不换掉还成立的出口，免得在几个差不多的出口之间来回换）：岸还是干地可站格、没有别人要在这里放块 / 挖、这名兵没放弃它；
     * 放块那格还能放（或已放好）；缺口的两格还挖得开（或已挖开）；换气处还能换气
     */
    public static boolean valid(BlockGrid g, Exit e, Caps c) {
        Contest con = c.c();
        // 出口是从能换气的水节点上去的：那一格被别人放了块（别人的放块出口放在这里，兵在它下面），或头顶盖上了，就上不去了
        long last = e.approach();
        int lx = Moves.unpackX(last), ly = Moves.unpackY(last), lz = Moves.unpackZ(last);
        if (!body(g, c.diver(), lx, ly, lz)) return false;
        // R1126 H9：半中间同高走出去的岸不要求换得了气
        if (!breathable(g, lx, ly, lz) && !((e.kind() == Kind.BANK || e.kind() == Kind.AIR) && e.y() == ly)) return false;
        return switch (e.kind()) {
            case BANK -> !Cell.has(g.cell(e.x(), e.y(), e.z()), Cell.WATER) && g.standable(e.x(), e.y(), e.z())
                    && con.bank(e.stand(), last, 0) < Double.POSITIVE_INFINITY;
            case PLACE -> con.work(e.place(), e.stand(), last) && (placeStep(g, lx, lz, e.x(), e.y() - 1, e.z()) >= 0
                    || Cell.floor(g.cell(e.x(), e.y() - 1, e.z())) && g.standable(e.x(), e.y(), e.z()));
            case DIG -> con.work(e.stand(), e.stand(), last) && (digStep(g, lx, lz, e.x(), e.y() - 1, e.z(), Integer.MAX_VALUE - 1) != null
                    || g.standable(e.x(), e.y(), e.z()));
            case AIR -> breathable(g, e.x(), e.y(), e.z());
        };
    }

    /** 盖着的一段 k 格能一口气游完：第一段按现在剩下的气，之后的按满气（中途在能换气处补满） */
    private static boolean fits(Caps c, int k, boolean firstStretch) {
        // fullAir 是规划预算（AirBudget.planBudget，已减过余量），剩下的气没减
        return firstStretch ? k * c.tpb() + c.margin() <= c.air() : k * c.tpb() <= c.fullAir();
    }

    private static long[] route(long[] node, int[] parent, int end) {
        int len = 0;
        for (int i = end; i >= 0; i = parent[i]) len++;
        long[] r = new long[len];
        for (int i = end, k = len - 1; i >= 0; i = parent[i], k--) r[k] = node[i];
        return r;
    }

    /**
     * 从水面格 (x, y, z) 旁边的水面格 (nx, y, nz) 放一块踩上去：那格是水、它自己那一列这一高度就是能换气的顶、贴着它有一块整块的面可以点
     * （另外三个水平邻格或下面一格是 SOLID）、放上以后上面两格能站人。成立时返回那块旁边墙的高度（还要爬几格才到墙顶，≤ 6），否则 −1
     */
    static double placeStep(BlockGrid g, int x, int z, int nx, int y, int nz) {
        int f = g.cell(nx, y, nz);
        if (!Cell.has(f, Cell.WATER) || Cell.has(f, Cell.LOW | Cell.FIXED | Cell.CLIMB) || !breathable(g, nx, y, nz)) return -1;
        int a = g.cell(nx, y + 1, nz), b = g.cell(nx, y + 2, nz);
        if (!Cell.has(a, Cell.OPEN) || Cell.has(a, Cell.WATER | Cell.LOW) || !Cell.head(a) || !Cell.head(b)) return -1;
        int wall = -1;
        for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
            int wx = nx + d[0], wz = nz + d[1];
            if (wx == x && wz == z) continue;
            if (!Cell.floor(g.cell(wx, y, wz))) continue;
            int h = 0;
            while (h < 6 && Cell.floor(g.cell(wx, y + 1 + h, wz))) h++;
            if (wall < 0 || h < wall) wall = h;
        }
        if (wall < 0 && Cell.floor(g.cell(nx, y - 1, nz))) wall = 0;
        return wall;
    }

    /** 直线上一格既没有能走的地面、也不是水（岩石里、悬崖外）：按这么多格疾跑算（得绕、得挖、得搭） */
    static final double BLOCKED = 4;

    /**
     * 上岸以后到目标的估计（tick）：沿直线每格取一点（至多 RADIUS 点），跟着地面高低走（当前高度上下 4 格内有干地可站格 = 走，往上每格另加 CLIMB：岸、台阶；只许上 2 格时运河台阶通到岸顶那一段算成岩石，放块出口反而便宜，11-14 第四轮）；
     * 那一层是水 = 游；都不是（岩石、悬空）= BLOCKED 格疾跑。再加最后到目标的往上格数 × CLIMB。只看直线、不找路：用来在几个岸之间分高下
     * （回到下水的这一边、直线还要穿过岩石或横过水的更贵）。cap = 超过它就不用再算了（打分只用来比大小）
     */
    static double onward(BlockGrid g, Caps c, int x, int y, int z, int gx, int gy, int gz, double cap) {
        double dx = gx - x, dz = gz - z, len = Math.sqrt(dx * dx + dz * dz);
        double cost = Math.max(0, gy - y) * CLIMB;
        if (len < 1) return cost + len * Moves.SPRINT;
        // 直线下界已经超过 cap：不用逐格看
        if (cost + len * Moves.SPRINT >= cap) return cost + len * Moves.SPRINT;
        int steps = (int) Math.min(RADIUS, Math.floor(len)), level = y;
        double walk = 0;
        for (int k = 1; k <= steps; k++) {
            int sx = PathSearch.floor(x + 0.5 + dx / len * k), sz = PathSearch.floor(z + 0.5 + dz / len * k);
            int at = Integer.MIN_VALUE;
            for (int d = 0; d <= 4 && at == Integer.MIN_VALUE; d++) {
                if (!Cell.has(g.cell(sx, level + d, sz), Cell.WATER) && g.standable(sx, level + d, sz)) at = level + d;
                // R1126 L3b H9
                else if (d > 0 && !Cell.has(g.cell(sx, level - d, sz), Cell.WATER) && g.standable(sx, level - d, sz) && Moves.body(g, sx, level, sz)) at = level - d;
            }
            if (at != Integer.MIN_VALUE) {
                walk += Moves.SPRINT + Math.max(0, at - level) * CLIMB;
                level = at;
            } else if (Cell.has(g.cell(sx, level, sz), Cell.WATER) || Cell.has(g.cell(sx, level - 1, sz), Cell.WATER)) walk += c.tpb();
            else walk += BLOCKED * Moves.SPRINT;
            if (cost + walk >= cap) return cost + walk;
        }
        // R1126 L3b H9
        return cost + walk + (len - steps) * Moves.SPRINT + Math.max(0, gy - level) * CLIMB - Math.max(0, gy - y) * CLIMB + Math.max(0, level - gy - DROP_OK) * CLIMB;
    }

    /**
     * 往上能出水：碰撞箱盖到的每一列（[x0, x1] × [z0, z1]，按脚的格），从眼睛那格往上都是水、第一个不是水的格头能进。
     * 返回往上要游几格（眼睛已出水 0），有一列被挡（天花板、睡莲、冰）或 12 格内没出水为 −1
     */
    public static int upToAir(BlockGrid g, int x0, int x1, int eyeY, int z0, int z1) {
        int worst = 0;
        for (int x = x0; x <= x1; x++) for (int z = z0; z <= z1; z++) {
            int k = 0;
            for (; k <= 12; k++) {
                int c = g.cell(x, eyeY + k, z);
                if (Cell.has(c, Cell.WATER)) continue;
                if (!Cell.head(c)) return -1;
                break;
            }
            if (k > 12) return -1;
            worst = Math.max(worst, k);
        }
        return worst;
    }

    /**
     * 站在这一格（脚格 y，按碰撞站在水底上）头在水里：水不止一格深。一格深的浅水（脚在水里、下面是地、头那格不是水）照常站，不算（踩着底蹚水）
     */
    public static boolean headUnder(BlockGrid g, int x, int y, int z) {
        return io.github.noncontextual.playerecho.brain.control.route.WaterDepth.headUnder(g, x, y, z);
    }

    /**
     * (x, y, z) 往下 4 格内先碰到的是深水（不止一格深：身体站不住、要游）时那一格水面的 y，否则（干地、一格深的浅水、悬空）MIN_VALUE。
     * 出水与「目的地不落在深水里」共用这一个判断
     */
    public static int deepAt(BlockGrid g, int x, int y, int z) {
        for (int k = -1; k <= 4; k++) {
            var d = io.github.noncontextual.playerecho.brain.control.route.WaterDepth.of(g, x, y - k, z);
            if (d != io.github.noncontextual.playerecho.brain.control.route.WaterDepth.Depth.DRY) return d == io.github.noncontextual.playerecho.brain.control.route.WaterDepth.Depth.SWIM ? y - k : Integer.MIN_VALUE;
            if (g.standable(x, y - k, z)) return Integer.MIN_VALUE;
        }
        return Integer.MIN_VALUE;
    }

    /**
     * 目的地在深水里时就近的干地（等候点、跟随的目的地不落在要游的水里）：(x, y, z) 往下 4 格内先碰到深水（{@link #deepAt}）时，
     * 按离它的距离一圈一圈往外找（至多 r 格、上下 −3…+2）第一个不是水的可站格；不是深水（干地、踩着底的浅水）、或 r 格内没有干地为 NO（原样用）。
     * 阵位本身由站位检查（NavGeometry.safeSpot 不收头在水里的格）挑在干地上，这里只兜住其余的目的地
     */
    public static long dryNear(BlockGrid g, int x, int y, int z, int r) {
        int wy = deepAt(g, x, y, z);
        if (wy == Integer.MIN_VALUE) return NO;
        for (int ring = 1; ring <= r; ring++) {
            long best = NO;
            double bd = Double.MAX_VALUE;
            for (int dx = -ring; dx <= ring; dx++) for (int dz = -ring; dz <= ring; dz++) {
                if (Math.max(Math.abs(dx), Math.abs(dz)) != ring) continue;
                for (int dy = -3; dy <= 2; dy++) {
                    int cx = x + dx, cy = wy + dy, cz = z + dz;
                    if (Cell.has(g.cell(cx, cy, cz), Cell.WATER) || !g.standable(cx, cy, cz)) continue;
                    double d = dx * dx + dz * dz + dy * dy * 0.25;
                    if (d < bd) {
                        bd = d;
                        best = Moves.pack(cx, cy, cz);
                    }
                }
            }
            if (best != NO) return best;
        }
        return NO;
    }
}
