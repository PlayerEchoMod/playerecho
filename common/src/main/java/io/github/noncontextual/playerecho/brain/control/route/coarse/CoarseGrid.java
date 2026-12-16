package io.github.noncontextual.playerecho.brain.control.route.coarse;

import io.github.noncontextual.playerecho.brain.control.nav.BlockGrid;
import io.github.noncontextual.playerecho.brain.control.nav.Cell;
import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;

/**
 * 粗网格（docs/design/movement_fit_o11.md §2.5、§2.7 M4）：一格 = 8×8 列 × 16 高的盒子，盒内可站格按「走得通」连成若干高度带（band），
 * 每个带是粗搜索的一个节点；没有可站格的盒子按内容归「要挖」（有实心）或「要搭」（全空）一类（W5-0 起粗搜索只走带，这两类不再进搜索）。
 * 建盒时顺手按层数可挖实心格与挖不动格（W5-0b 盒摘要，CoarseRoute.digLine 用）。
 * 盒子在搜索第一次碰到时从 BlockGrid 读出来（一盒 64 列 × 18 格），方块变化只标脏、下次搜索碰到时重建（stamp = 这一盒的版本）；条目数有上限，超了丢最久没用的。
 * 读到未加载区块的盒子不缓存、当不可过。
 */
public final class CoarseGrid {
    public static final int W = 8, H = 16;
    /** 盒子种类：有带（可走）/ 无可站格但有可挖的实心 / 全空（要搭）/ 未加载或不可过 */
    public static final int WALK = 0, DIG = 1, AIR = 2, BLOCKED = 3;
    /** 带号上限（band 1..MAX_BANDS；0 = 整盒节点） */
    static final int MAX_BANDS = 127;
    /** 世界底以下的格：空气且不可进（原版 VOID_AIR，掉进去即死） */
    static final int VOID = Cell.OPEN | Cell.AVOID;

    final int maxBoxes;
    private final Long2ObjectLinkedOpenHashMap<Box> boxes = new Long2ObjectLinkedOpenHashMap<>();
    /** 每建一个盒子加一：盒子的 stamp，路线记下经过的盒子 stamp，盒子重建过 = 路线过期 */
    private long stamp;
    /** 统计（测量用）：建过的盒子数、读格次数 */
    long built, reads, rebuilds;
    /** 当前 tick（CoarseRoute.plan 每次调用写）与未加载盒的缓存时长 */
    int now;
    static final int BLOCKED_TTL = 100;

    public CoarseGrid(int maxBoxes) {
        this.maxBoxes = maxBoxes;
    }

    // ---------------- 键 ----------------

    /** 节点键：cx 24 位、cz 24 位、sy 8 位、band 7 位 */
    public static long node(int cx, int sy, int cz, int band) {
        return ((long) (cx & 0xFFFFFF) << 39) | ((long) (cz & 0xFFFFFF) << 15) | ((long) (sy & 0xFF) << 7) | band;
    }

    public static int cx(long n) { return (int) (n << 1 >> 40); }
    public static int cz(long n) { return (int) (n << 25 >> 40); }
    public static int sy(long n) { return (int) (n << 49 >> 56); }
    public static int band(long n) { return (int) (n & 0x7F); }
    public static long boxOf(long n) { return n & ~0x7FL; }

    static int floorDiv(int a, int b) { return Math.floorDiv(a, b); }

    // ---------------- 盒子 ----------------

    static final class Box {
        final int cx, sy, cz, kind;
        final long stamp;
        /** [(lx * W + lz) * H + ly] → 带号（0 = 不是可站格） */
        final byte[] band;
        final int bands;
        /** 每带代表格（离带质心最近的可站格）与格数，下标 = 带号 */
        final int[] rx, ry, rz, size;
        /** 每带的出边（懒算）：目标节点与代价（格）；DIG / AIR 盒的整盒节点不在这里 */
        long[][] to;
        double[][] cost;
        /** 盒内有方块变过：下次搜索碰到时重建（只标脏，不在方块变化时算） */
        boolean dirty;
        /** 建盒时的 tick（BLOCKED 盒按它过期） */
        int bornAt;
        /** W5-0b 盒摘要：每层（ly）可挖实心格数、挖不动格数（Cell.UNBREAKABLE）；建盒时顺手数，不另读。BLOCKED 盒为 null */
        final byte[] solid, hard;

        Box(int cx, int sy, int cz, int kind, long stamp, byte[] band, int bands, int[] rx, int[] ry, int[] rz, int[] size, byte[] solid, byte[] hard) {
            this.cx = cx; this.sy = sy; this.cz = cz; this.kind = kind; this.stamp = stamp;
            this.band = band; this.bands = bands; this.rx = rx; this.ry = ry; this.rz = rz; this.size = size;
            this.solid = solid; this.hard = hard;
        }

        int at(int x, int y, int z) {
            int lx = x - cx * W, ly = y - sy * H, lz = z - cz * W;
            if (lx < 0 || lx >= W || lz < 0 || lz >= W || ly < 0 || ly >= H || band == null) return 0;
            return band[(lx * W + lz) * H + ly];
        }

        boolean hasBand(int b) { return b > 0 && b <= bands; }

        /** 带的代表格；band 0 或越界 = 盒子中心 */
        int repX(int b) { return !hasBand(b) ? cx * W + W / 2 : rx[b]; }
        int repY(int b) { return !hasBand(b) ? sy * H + H / 2 : ry[b]; }
        int repZ(int b) { return !hasBand(b) ? cz * W + W / 2 : rz[b]; }
    }

    /**
     * 取（必要时建）盒子。读到未加载的盒（BLOCKED）也进缓存，BLOCKED_TTL tick 后重读（区块加载不发方块变化通知）；方块变化照常标脏。
     * W5 L7 基线：原先 BLOCKED 盒不缓存、每次碰到都重建，air_chase 冷建 7379 / 重复重建 57000
     */
    Box box(BlockGrid src, int cx, int sy, int cz) {
        long k = node(cx, sy, cz, 0);
        Box b = boxes.getAndMoveToLast(k);
        if (b != null && !b.dirty && (b.kind != BLOCKED || now - b.bornAt < BLOCKED_TTL)) return b;
        boolean rebuilt = b != null;
        b = build(src, cx, sy, cz);
        b.bornAt = now;
        boxes.put(k, b);
        if (rebuilt) {
            // 带号可能变了：指向这一盒的出边（自己与四周、上下）作废，下次展开时重算
            for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) for (int dy = -1; dy <= 1; dy++) {
                Box n = boxes.get(node(cx + dx, sy + dy, cz + dz, 0));
                if (n != null) { n.to = null; n.cost = null; }
            }
            rebuilds++;
        }
        while (boxes.size() > maxBoxes) boxes.removeFirst();
        return b;
    }

    Box cached(long boxKey) {
        return boxes.get(boxKey);
    }

    /** (x, y, z) 是不是可站格：同 BlockGrid.standable 的格分类部分（不做身体扫掠，粗网格只要量级对） */
    static boolean spot(int below, int f, int above) {
        if (!Cell.feet(f) || !Cell.head(above) || Cell.has(f, Cell.AVOID) || Cell.has(below, Cell.AVOID)) return false;
        if (Cell.has(f, Cell.WATER)) return !Cell.has(above, Cell.WATER);
        return Cell.floor(below) || Cell.has(f, Cell.LOW | Cell.CLIMB) || Cell.has(below, Cell.CLIMB);
    }

    private Box build(BlockGrid src, int cx, int sy, int cz) {
        built++;
        int x0 = cx * W, y0 = sy * H, z0 = cz * W;
        int[] col = new int[H + 2];
        boolean[] spots = new boolean[W * W * H];
        boolean[] climb = new boolean[W * W * H];
        int nSpots = 0;
        boolean solid = false;
        byte[] solidAt = new byte[H], hard = new byte[H];
        for (int lx = 0; lx < W; lx++) for (int lz = 0; lz < W; lz++) {
            for (int i = 0; i < H + 2; i++) {
                int c = src.cell(x0 + lx, y0 - 1 + i, z0 + lz);
                reads++;
                // 支撑行（y0 − 1）读成 UNLOADED 而本列盒内读得到 = 世界底以下（McBlockGrid 世界底以下回 UNLOADED）：原版那里是虚空空气，
                // 不能当地面也不能站，按虚空处理；整列真没加载时下一格照样 UNLOADED，整盒仍按不可过
                if (i == 0 && Cell.has(c, Cell.UNLOADED)) c = VOID;
                else if (Cell.has(c, Cell.UNLOADED)) return new Box(cx, sy, cz, BLOCKED, 0, null, 0, null, null, null, null, null, null);
                col[i] = c;
                if (i >= 1 && i <= H && Cell.has(c, Cell.SOLID)) solid = true;
                if (i >= 1 && i <= H) {
                    if (Cell.has(c, Cell.UNBREAKABLE)) hard[i - 1]++;
                    else if (Cell.has(c, Cell.SOLID | Cell.TALL)) solidAt[i - 1]++;
                }
            }
            for (int ly = 0; ly < H; ly++) {
                if (!spot(col[ly], col[ly + 1], col[ly + 2])) continue;
                int idx = (lx * W + lz) * H + ly;
                spots[idx] = true;
                climb[idx] = Cell.has(col[ly + 1], Cell.CLIMB);
                nSpots++;
            }
        }
        long st = ++stamp;
        if (nSpots == 0) return new Box(cx, sy, cz, solid ? DIG : AIR, st, null, 0, null, null, null, null, solidAt, hard);
        // 盒内连通：相邻列高差 ≤ 1，或同列上下都是梯子
        int[] parent = new int[W * W * H];
        for (int i = 0; i < parent.length; i++) parent[i] = i;
        for (int lx = 0; lx < W; lx++) for (int lz = 0; lz < W; lz++) for (int ly = 0; ly < H; ly++) {
            int i = (lx * W + lz) * H + ly;
            if (!spots[i]) continue;
            for (int dy = -1; dy <= 1; dy++) {
                int ny = ly + dy;
                if (ny < 0 || ny >= H) continue;
                if (lx + 1 < W && spots[((lx + 1) * W + lz) * H + ny]) union(parent, i, ((lx + 1) * W + lz) * H + ny);
                if (lz + 1 < W && spots[(lx * W + lz + 1) * H + ny]) union(parent, i, (lx * W + lz + 1) * H + ny);
            }
            if (ly + 1 < H && spots[i + 1] && (climb[i] || climb[i + 1])) union(parent, i, i + 1);
        }
        byte[] band = new byte[W * W * H];
        int[] rootBand = new int[parent.length];
        int bands = 0;
        double[] sx = new double[MAX_BANDS + 1], sy2 = new double[MAX_BANDS + 1], sz = new double[MAX_BANDS + 1];
        int[] size = new int[MAX_BANDS + 1];
        for (int i = 0; i < parent.length; i++) {
            if (!spots[i]) continue;
            int r = find(parent, i);
            int b = rootBand[r];
            if (b == 0) {
                if (bands == MAX_BANDS) continue;  // 一盒 127 个带以上（棋盘格柱林）：多出来的格不进粗网格
                b = rootBand[r] = ++bands;
            }
            band[i] = (byte) b;
            size[b]++;
            sx[b] += i / (W * H);
            sz[b] += (i / H) % W;
            sy2[b] += i % H;
        }
        int[] rx = new int[bands + 1], ry = new int[bands + 1], rz = new int[bands + 1];
        double[] best = new double[bands + 1];
        java.util.Arrays.fill(best, Double.MAX_VALUE);
        for (int i = 0; i < band.length; i++) {
            int b = band[i];
            if (b == 0) continue;
            int lx = i / (W * H), lz = (i / H) % W, ly = i % H;
            double d = sq(lx - sx[b] / size[b]) + sq(lz - sz[b] / size[b]) + sq(ly - sy2[b] / size[b]);
            if (d < best[b]) {
                best[b] = d;
                rx[b] = x0 + lx; ry[b] = y0 + ly; rz[b] = z0 + lz;
            }
        }
        return new Box(cx, sy, cz, WALK, st, band, bands, rx, ry, rz, java.util.Arrays.copyOf(size, bands + 1), solidAt, hard);
    }

    private static double sq(double v) { return v * v; }

    private static int find(int[] p, int i) {
        while (p[i] != i) i = p[i] = p[p[i]];
        return i;
    }

    private static void union(int[] p, int a, int b) {
        int ra = find(p, a), rb = find(p, b);
        if (ra != rb) p[ra] = rb;
    }

    /** 可站格 (x, y, z) 所在的节点；不是可站格为 -1 */
    long nodeAt(BlockGrid src, int x, int y, int z) {
        Box b = box(src, floorDiv(x, W), floorDiv(y, H), floorDiv(z, W));
        int k = b.at(x, y, z);
        return k == 0 ? -1 : node(b.cx, b.sy, b.cz, k);
    }

    /**
     * 带 n 的走路出边：带里每格往四向迈一步（上 1、平、下 1），或往下跳 2–3 格（中间两格要空），或同列梯子上下；落到别的带 / 别的盒子的带就是一条边。
     * 代价 = 两带代表格的直线距离（格），所以 A* 用直线距离作启发是一致的（不放大，§1.2）。
     */
    void walkEdges(BlockGrid src, Box b, int k) {
        if (!b.hasBand(k)) return;
        if (b.to == null) {
            b.to = new long[b.bands + 1][];
            b.cost = new double[b.bands + 1][];
        }
        it.unimi.dsi.fastutil.longs.LongLinkedOpenHashSet out = new it.unimi.dsi.fastutil.longs.LongLinkedOpenHashSet();
        int x0 = b.cx * W, y0 = b.sy * H, z0 = b.cz * W;
        for (int i = 0; i < b.band.length; i++) {
            if (b.band[i] != k) continue;
            int x = x0 + i / (W * H), z = z0 + (i / H) % W, y = y0 + i % H;
            for (int d = 0; d < 4; d++) {
                int nx = x + (d == 0 ? 1 : d == 1 ? -1 : 0), nz = z + (d == 2 ? 1 : d == 3 ? -1 : 0);
                for (int dy = 1; dy >= -3; dy--) {
                    int ny = y + dy;
                    // 先读一格：脚放不进去就不必建那一格所在的盒子（地面下一层的盒子大多因此不建）
                    reads++;
                    if (!Cell.feet(src.cell(nx, ny, nz))) {
                        if (dy <= 0) break;  // 前面是墙 / 地面：再往下的落点隔着它
                        continue;
                    }
                    long n = bandAt(src, b, nx, ny, nz);
                    if (n < 0) continue;
                    if (dy <= -2) {
                        // 往下跳：落点上方到起步高度要空（身体从 y 那一层出去）
                        boolean clear = true;
                        for (int yy = ny + 2; yy <= y + 1 && clear; yy++) { reads++; clear = Cell.head(src.cell(nx, yy, nz)); }
                        if (!clear) continue;
                    }
                    if (n != node(b.cx, b.sy, b.cz, k)) out.add(n);
                    break;  // 一个方向只取最高的那个落脚点（同真人：先迈 / 先跳上去，下不去才往下）
                }
            }
            if (Cell.has(src.cell(x, y, z), Cell.CLIMB)) {
                long up = bandAt(src, b, x, y + 1, z), down = bandAt(src, b, x, y - 1, z);
                if (up >= 0 && up != node(b.cx, b.sy, b.cz, k)) out.add(up);
                if (down >= 0 && down != node(b.cx, b.sy, b.cz, k)) out.add(down);
            }
        }
        long[] to = out.toLongArray();
        double[] c = new double[to.length];
        // 读邻盒时可能重建了标脏的盒子，重建会清掉四周（含本盒）的出边表
        if (b.to == null) {
            b.to = new long[b.bands + 1][];
            b.cost = new double[b.bands + 1][];
        }
        for (int j = 0; j < to.length; j++) {
            Box nb = boxes.get(boxOf(to[j]));
            int nk = band(to[j]);
            c[j] = nb == null || !nb.hasBand(nk) ? Double.NaN : dist(b.repX(k), b.repY(k), b.repZ(k), nb.repX(nk), nb.repY(nk), nb.repZ(nk));
        }
        b.to[k] = to;
        b.cost[k] = c;
    }

    private long bandAt(BlockGrid src, Box self, int x, int y, int z) {
        int cx = floorDiv(x, W), sy = floorDiv(y, H), cz = floorDiv(z, W);
        Box nb = cx == self.cx && sy == self.sy && cz == self.cz ? self : box(src, cx, sy, cz);
        int k = nb.at(x, y, z);
        return k == 0 ? -1 : node(cx, sy, cz, k);
    }

    static double dist(int ax, int ay, int az, int bx, int by, int bz) {
        double dx = ax - bx, dy = ay - by, dz = az - bz;
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    /** 盒子还在、没重建过（标脏但没重建的照旧算新：细层自己会碰到局部变化，真走不通由失败上报换路） */
    boolean fresh(long boxKey, long stamp) {
        Box b = boxes.get(boxKey);
        return b != null && b.stamp == stamp;
    }

    /** 盒子还在、没重建过、也没标脏：细主干路（CoarseTrunk）按这个判还能不能用（主干路是逐格的，盒内方块变了就不再信） */
    boolean clean(long boxKey, long stamp) {
        Box b = boxes.get(boxKey);
        return b != null && b.stamp == stamp && !b.dirty;
    }

    long stampOf(long boxKey) {
        Box b = boxes.get(boxKey);
        return b == null ? -1 : b.stamp;
    }

    // ---------------- 增量更新 ----------------

    /**
     * 方块 (x, y, z) 变了：它所在的盒子标脏（它也可能是上下相邻盒子的支撑 / 头顶格，盒子读 y0 − 1 … y0 + 16，一并标）。
     * 不重建、不清路线：脏盒在下次搜索碰到时于搜索的墙钟预算内重建，重建后 stamp 变，经过它的缓存路线才过期。
     * 只是几次哈希查找，爆炸一窗口上千格（城市录像 1400–1900）也不扫世界
     */
    public void blockChanged(int x, int y, int z) {
        if (boxes.isEmpty()) return;
        int cx = floorDiv(x, W), cz = floorDiv(z, W), sy = floorDiv(y, H), ly = y - sy * H;
        mark(cx, sy, cz);
        if (ly == 0) mark(cx, sy - 1, cz);
        if (ly >= H - 2) mark(cx, sy + 1, cz);
    }

    private void mark(int cx, int sy, int cz) {
        Box b = boxes.get(node(cx, sy, cz, 0));
        if (b != null) b.dirty = true;
    }

    public void clear() {
        boxes.clear();
    }
}
