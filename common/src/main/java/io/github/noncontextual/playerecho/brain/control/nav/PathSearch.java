package io.github.noncontextual.playerecho.brain.control.nav;

import io.github.noncontextual.playerecho.brain.core.SwitchRegistry;
import io.github.noncontextual.playerecho.brain.data.NavParams;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 分 tick 跑的加权 A*（docs/NAVIGATION.md §3.2）：每次 step 最多展开给定个数的节点，世界按展开时的状态读。
 * 节点用完返回启发值最小的已展开节点作部分路径；范围内全部展开仍没到目标即穷尽。
 */
public final class PathSearch implements Cloneable {
    private static final double STALE_SPEED = 0.4, STALE_SLACK = 3;
    private static final int SEALED_MAX = 128;

    public enum Status { RUNNING, FOUND, PARTIAL, EXHAUSTED }

    /** 目标格；radius > 0 为松目标：水平距离 ≤ radius 且高度差 ≤ 1 */
    public record Goal(int x, int y, int z, double radius) {
        public boolean reached(int nx, int ny, int nz) {
            if (radius <= 0) return nx == x && ny == y && nz == z;
            double dx = nx - x, dz = nz - z;
            return dx * dx + dz * dz <= radius * radius && level(ny);
        }

        /** 松目标的竖直容差：在终点那一层 ±1 以内 */
        public boolean level(int ny) {
            return Math.abs(ny - y) <= 1;
        }

        public boolean strict() {
            return radius <= 0;
        }
    }

    private static final class Node implements Cloneable {
        final int x, y, z;
        final double h;
        double g = Double.POSITIVE_INFINITY;
        Node parent;
        Moves.Kind kind = Moves.Kind.START;
        long[] edits;
        /** 走到这里沿当前最优路径已经放了几块 */
        int used;
        /** 气标签（swimming.md §B）：沿当前最优路径到这里已经连续在换不了气的水下待了多少 tick；能换气的节点清零 */
        int wet;
        int heap = -1;
        boolean closed;

        Node copy() {
            try {
                return (Node) super.clone();
            } catch (CloneNotSupportedException impossible) {
                throw new AssertionError(impossible);
            }
        }

        Node(int x, int y, int z, double h) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.h = h;
        }
    }

    private BlockGrid grid;
    private final NavParams p;
    private final Goal goal;
    /** BF1127 G2 b：与目标格相连的格（松目标、目标格可站时，第一次用到才算） */
    private it.unimi.dsi.fastutil.longs.LongOpenHashSet near;
    private final boolean edits;
    private final Moves.Style style;
    /** 块数预算（BlockGrid.blocks）；Integer.MAX_VALUE = 不限 */
    private final int budget;
    private final int minX, maxX, minY, maxY, minZ, maxZ;
    /** 展开时碰到过搜索盒外的格（TR1208 F1：没碰到 = 能走到的格全在盒内，EXHAUSTED 即只走路到不了） */
    private boolean boxHit;
    private Long2ObjectOpenHashMap<Node> nodes = new Long2ObjectOpenHashMap<>();
    private Node[] heap = new Node[64];
    private int heapSize;
    private Node start;
    private Node best, found;
    private int expanded;
    private Status status = Status.RUNNING;
    private Node cur;
    private Moves.Sink sink = this::relax;

    /**
     * 目标水平方向离起点超过 SEGMENT 格时，搜索盒只到起点 ± SEGMENT（外扩照旧）：盒外的目标照样当启发方向，节点用完或盒内穷尽时
     * 返回离目标最近的部分路径，走到头再从那里重找（分段规划，docs/research/baritone_notes.md §1）
     */
    public static final int SEGMENT = 40;
    /** 第二阶段（带放块 / 挖）的启发权重再乘这个：放块罚分让代价远大于启发，不乘的话 A* 退化成在起点周围铺满一圈的 Dijkstra */
    static final double EDIT_GREED = 9;
    /**
     * 朝目标的直线大半悬空、目标差不多同高（要一路搭过去）时用这个倍数（作者 11-13「前 10 秒几乎全在地狱门上一动不动」）：
     * 搭一块约 85–90 tick，EDIT_GREED = 9 时启发每格只值 48，沿直线每搭一格 f 涨约 40，A* 先把周围代价更低的节点全展开，
     * 4000 个节点用完也到不了对面（剖析：这类搜索几乎都以 EXHAUSTED 收场），只拿到半截路、走几格再搜一遍——几十个兵排队等额度。
     * 18 时启发每格约 96，不小于搭一格的代价，搜索沿直线搭过去，几十到一两百个节点就到。-Dplayerecho.navVoidGreed=9 回到原样
     */
    static final double EDIT_GREED_VOID = Double.parseDouble(SwitchRegistry.property("playerecho.navVoidGreed", "18"));
    /** voidAhead 最多看这么远、悬空的格占到这么多才算 */
    static final int VOID_LOOK = 24;
    static final double VOID_SHARE = 0.6;
    /** 本次搜索的启发倍数（第一阶段 1；第二阶段 EDIT_GREED 或 EDIT_GREED_VOID） */
    private final double greed;
    /** 每兵的道（见 expand 里的说明）：起点、方向、直线长、这名兵的横向偏移（格，0 = 走直线） */
    private final double laneOff, laneLen, laneDx, laneDz;
    private final int laneX, laneZ;
    static final double LANE_IN = 4, LANE_OUT = 6, LANE_MIN_LEN = 8, LANE_STEP = 2;
    /** 放块的位置每偏离自己那一道 1 格多算的代价（tick）；搭一块约 85 */
    static final double LANE_COST = Double.parseDouble(SwitchRegistry.property("playerecho.navLaneCost", "20"));

    /**
     * 起点到目标的水平直线上（最多 VOID_LOOK 格，脚高按起点）脚下没有地面的格占比 ≥ VOID_SHARE，且目标与起点高差 ≤ 3。
     * 脚下 waterDepth 格内先碰到水的格能游过去，不算悬空（作者 11-20「水上搭桥」W1：算悬空时跳过只走路那一轮，游泳路只有那一轮找得到）
     */
    public static boolean voidAhead(BlockGrid grid, int sx, int sy, int sz, Goal goal, int waterDepth) {
        if (EDIT_GREED_VOID <= EDIT_GREED || Math.abs(goal.y - sy) > 3) return false;
        double dx = goal.x - sx, dz = goal.z - sz, len = Math.hypot(dx, dz);
        int n = (int) Math.min(VOID_LOOK, Math.floor(len));
        if (n < 4) return false;
        int open = 0;
        for (int i = 1; i <= n; i++) {
            int x = (int) Math.floor(sx + 0.5 + dx / len * i), z = (int) Math.floor(sz + 0.5 + dz / len * i);
            if (!Cell.floor(grid.cell(x, sy - 1, z)) && Cell.feet(grid.cell(x, sy, z)) && !waterBelow(grid, x, sy, z, waterDepth)) open++;
        }
        // 直线确实大半悬空了才问网格「身边有没有人在搭」（那一问要扫实体，放最后）
        return open >= VOID_SHARE * n && grid.straightOverVoid();
    }

    /** 从脚高 y 往下 depth 格内，碰到地面之前先碰到水 */
    static boolean waterBelow(BlockGrid grid, int x, int y, int z, int depth) {
        for (int k = 1; k <= depth; k++) {
            int c = grid.cell(x, y - k, z);
            if (Cell.has(c, Cell.WATER)) return true;
            if (Cell.floor(c) || !Cell.feet(c)) return false;
        }
        return false;
    }

    public static final boolean UNBOXED = false;
    /** 测量：所有搜索展开的节点总数（服务端线程） */
    public static long expandedTotal;

    /** 放块步骤的路线噪声倍数；-Dplayerecho.navEditJitter=0 关 */
    static final double EDIT_JITTER = Double.parseDouble(SwitchRegistry.property("playerecho.navEditJitter", "4"));
    /** 第二阶段部分路径按 h + g / BEST_C 挑最佳节点（Baritone 的 best-so-far 系数）：偏向离目标近，不是偏向花得少 */
    static final double BEST_C = 4;

    public PathSearch(BlockGrid grid, NavParams p, int sx, int sy, int sz, Goal goal, boolean edits) {
        this(grid, p, sx, sy, sz, goal, edits, Moves.Style.NONE);
    }

    public PathSearch(BlockGrid grid, NavParams p, int sx, int sy, int sz, Goal goal, boolean edits, Moves.Style style) {
        this.grid = grid;
        this.p = p;
        this.goal = goal;
        this.edits = edits;
        this.style = style;
        this.budget = edits ? grid.blocks() : 0;
        int gx = Math.max(sx - SEGMENT, Math.min(sx + SEGMENT, goal.x)), gz = Math.max(sz - SEGMENT, Math.min(sz + SEGMENT, goal.z));
        int margin = p.marginXZ();
        minX = Math.min(sx, gx) - margin;
        maxX = Math.max(sx, gx) + margin;
        minZ = Math.min(sz, gz) - margin;
        maxZ = Math.max(sz, gz) + margin;
        minY = Math.min(sy, goal.y) - p.marginY();
        maxY = Math.max(sy, goal.y) + p.marginY();
        greed = !edits ? 1 : voidAhead(grid, sx, sy, sz, goal, p.maxFallWater()) ? EDIT_GREED_VOID : EDIT_GREED;
        double ldx = goal.x - sx, ldz = goal.z - sz, llen = Math.hypot(ldx, ldz);
        // 道取在世界坐标隔一列的位置上（主方向的垂直坐标取 LANE_STEP 的倍数）：各兵从平台上不同的格出发，按世界坐标对齐后
        // 相邻两道之间留一列空，各是各的一道桥，不连成一整片人挤人的宽路（按自己起点量偏移时实测 13 列连成一片）
        double off = 0;
        if (greed > EDIT_GREED && llen >= LANE_MIN_LEN && grid.laneSpread() > 0 && style.lane() != 0) {
            double raw = style.lane() * grid.laneSpread();
            if (Math.abs(ldx) >= Math.abs(ldz)) off = (Math.rint((sz + raw) / LANE_STEP) * LANE_STEP - sz) * Math.signum(ldx);
            else off = -(Math.rint((sx + raw) / LANE_STEP) * LANE_STEP - sx) * Math.signum(ldz);
            // 0 留给「不偏」：恰好落在自己这一列的给半格，保持这名兵有道
            if (off == 0) off = 1e-6;
        }
        laneOff = off;
        laneLen = llen;
        laneDx = llen > 0 ? ldx / llen : 0;
        laneDz = llen > 0 ? ldz / llen : 0;
        laneX = sx;
        laneZ = sz;
        start = node(sx, sy, sz);
        start.g = 0;
        start.wet = startWet();
        push(start);
        best = start;
    }

    public Goal goal() {
        return goal;
    }

    public boolean edits() {
        return edits;
    }

    /** 这次搜索的下落上限 */
    public int fall() {
        return p.maxFall();
    }

    public Status status() {
        return status;
    }

    public int expanded() {
        return expanded;
    }

    /** 最多展开 budget 个节点；返回实际展开数 */
    public int step(int budget) {
        if(budget<=0||status!=Status.RUNNING)return 0;
        if(grid.readinessChanged())restartFrontier();
        return grid.readOnly(() -> advance(budget, true));
    }

    /** docs/design/perf_parallel_decide.md, remaining serial work */
    public static final class Expansion {
        private final PathSearch source, result;
        private final int before, budget, spent;
        private boolean adopted;

        private Expansion(PathSearch source, PathSearch result, int before, int budget) {
            this.source = source;
            this.result = result;
            this.before = before;
            this.budget = budget;
            spent = result.grid.readOnly(() -> result.advance(budget, false));
        }
    }

    public static Expansion draftExpansion(PathSearch source, BlockGrid frozen, NavParams params, int x, int y, int z,
                                           Goal goal, Moves.Style style, int budget) {
        PathSearch result = source == null ? new PathSearch(frozen, params, x, y, z, goal, false, style) : source.fork(frozen);
        return new Expansion(source, result, result.expanded, budget);
    }

    public BlockGrid grid() {
        return grid;
    }

    public int commitExpansion(Expansion draft, int grant) {
        var result = draft.result;
        io.github.noncontextual.playerecho.brain.core.MtGuard.check("PathSearch.commitExpansion");
        if (draft.adopted || status != Status.RUNNING || edits || expanded != draft.before || draft.source != null && draft.source != this
                || draft.source == null && (expanded != 0 || start.wet != result.start.wet)
                || !goal.equals(result.goal) || !p.equals(result.p) || !style.equals(result.style)
                || start.x != result.start.x || start.y != result.start.y || start.z != result.start.z
                || !(grant == draft.budget || result.status != Status.RUNNING && grant > draft.spent)) return -1;
        draft.adopted = true;
        nodes = result.nodes;
        heap = result.heap;
        heapSize = result.heapSize;
        start = result.start;
        best = result.best;
        found = result.found;
        near = result.near;
        cur = result.cur;
        expanded = result.expanded;
        status = result.status;
        expandedTotal += draft.spent;
        return draft.spent;
    }

    private PathSearch fork(BlockGrid frozen) {
        try {
            PathSearch copy = (PathSearch) super.clone();
            copy.grid = frozen;
            copy.nodes = new Long2ObjectOpenHashMap<>(nodes.size());
            nodes.long2ObjectEntrySet().fastForEach(e -> copy.nodes.put(e.getLongKey(), e.getValue().copy()));
            for (Node node : copy.nodes.values()) node.parent = copy.nodeCopy(node.parent);
            copy.heap = heap.clone();
            for (int i = 0; i < heapSize; i++) copy.heap[i] = copy.nodeCopy(heap[i]);
            copy.start = copy.nodeCopy(start);
            copy.best = copy.nodeCopy(best);
            copy.found = copy.nodeCopy(found);
            copy.cur = copy.nodeCopy(cur);
            copy.sink = copy::relax;
            return copy;
        } catch (CloneNotSupportedException impossible) {
            throw new AssertionError(impossible);
        }
    }

    private Node nodeCopy(Node node) {
        return node == null ? null : nodes.get(Moves.pack(node.x, node.y, node.z));
    }

    /** Closed parents cannot discover newly readable edges. Retain the original total-work limit across restarts. */
    private void restartFrontier(){
        nodes.clear();java.util.Arrays.fill(heap,null);heapSize=0;
        start.g=0;start.parent=null;start.kind=Moves.Kind.START;start.edits=null;start.used=0;start.wet=startWet();start.heap=-1;start.closed=false;
        nodes.put(Moves.pack(start.x,start.y,start.z),start);push(start);
        best=start;found=null;cur=null;
    }

    private int advance(int budget, boolean live) {
        int n = 0;
        while (status == Status.RUNNING && n < budget) {
            // F1：每 16 个节点查一次本 tick 寻路墙钟，超限在节点之间让出（不打断单次展开），下 tick 接着从堆里取
            if (live && n > 0 && (n & 15) == 0 && NavBudget.yieldNow()) break;
            if (heapSize == 0) {
                status = Status.EXHAUSTED;
                break;
            }
            if (expanded >= p.searchNodes()) {
                status = Status.PARTIAL;
                break;
            }
            Node c = pop();
            boolean terminal = grid.terminal(c.x, c.y, c.z);
            // The permitted portal is one destination; entering it ends the trip before an assigned inner cell.
            if (arrived(c.x, c.y, c.z) || terminal && grid.terminal(goal.x(), goal.y(), goal.z())) {
                found = c;
                status = Status.FOUND;
                break;
            }
            c.closed = true;
            if (terminal) continue;
            expanded++;
            if (live) expandedTotal++;
            n++;
            // 气（swimming.md §4）：部分路径不停在换不了气的格（停在通道半中间，下一次规划要从水下起、可能回不去）
            if (better(c, best) && (grid.swim() == null || !SwimSurface.covered(grid, c.x, c.y, c.z))) best = c;
            cur = c;
            if (c.kind == Moves.Kind.BREAK && c.edits != null) {
                grid.afterBreaking(c.edits, () -> {
                    Moves.expand(grid, p, c.x, c.y, c.z, edits, false, Moves.NO_DIG, style, sink);
                    return null;
                });
            } else Moves.expand(grid, p, c.x, c.y, c.z, edits, Moves.placed(c.kind, c.edits) > 0, Moves.dug(c.kind, c.edits), style, sink);
        }
        return n;
    }

    /** 找到时到目标，否则到最近点（可能只有起点） */
    public Path path() {
        Node end = end();
        List<Path.Step> steps = new ArrayList<>();
        for (Node n = end; n != null; n = n.parent) steps.add(new Path.Step(n.x, n.y, n.z, n.kind, n.edits));
        Collections.reverse(steps);
        if (found == null) trimFrontierClimb(steps);
        return new Path(steps, found != null);
    }

    /**
     * 部分路径末尾的垫高 / 阶梯是按启发值（离目标的高差）挑出来的前沿，不是规划：搜到预算上限时最近点常是"在这里往上垫一格"，
     * 照着走会多放一块、站上去之后路又不通（ac_bridge_stair：桥搭到对岸前 3 格时 PARTIAL 末尾一个 PILLAR，多放 20,25 一块、在柱顶卡 240 tick；
     * 走到那里重搜一次就 FOUND，从对岸边沿跳上去，0.8.0 part 12）。前面还有水平进展时把末尾这串去掉，走到那里再搜；整条都是往上垫的照旧
     */
    static void trimFrontierClimb(List<Path.Step> steps) {
        int end = steps.size();
        while (end > 1 && (steps.get(end - 1).kind() == Moves.Kind.PILLAR || steps.get(end - 1).kind() == Moves.Kind.STAIR)) end--;
        if (end == steps.size()) return;
        boolean horizontal = false;
        for (int i = 1; i < end; i++) if (steps.get(i).x() != steps.get(0).x() || steps.get(i).z() != steps.get(0).z()) horizontal = true;
        if (horizontal) steps.subList(end, steps.size()).clear();
    }

    /**
     * 诊断（E4，作者 11-08：0.8.9 实机第二阶段穷尽 754 次里 733 次只展开了起点，research/dig_1108 §3.1）：从起点重新展开一次，列出每条边和它在 relax 里被丢掉的原因
     * （出搜索盒 box、别人的施工列 reserved、块数超预算 blocks），没有边时按方向列 Moves.explain 的格子分类与挖掘 tick。只在调试日志里用
     */
    public String explainStart() {
        return grid.readOnly(() -> {
            StringBuilder sb = new StringBuilder();
            sb.append("start=").append(start.x).append(',').append(start.y).append(',').append(start.z).append(" edits=").append(edits)
                    .append(" box=[").append(minX).append("..").append(maxX).append(',').append(minY).append("..").append(maxY).append(',').append(minZ).append("..").append(maxZ).append(']');
            int[] n = {0};
            Moves.expand(grid, p, start.x, start.y, start.z, edits, false, Moves.NO_DIG, style, (x, y, z, cost, kind, e) -> {
                n[0]++;
                String why = x < minX || x > maxX || y < minY || y > maxY || z < minZ || z > maxZ ? "box"
                        : grid.reserved(x, z) ? "reserved" : Moves.placed(kind, e) > budget ? "blocks" : "ok";
                sb.append(' ').append(kind).append('@').append(x - start.x).append(',').append(y - start.y).append(',').append(z - start.z).append(':').append(why);
            });
            if (n[0] == 0) sb.append(" no edges;").append(Moves.explain(grid, p, start.x, start.y, start.z, edits));
            return sb.toString();
        });
    }

    private Node end() {
        return found != null ? found : best;
    }

    /** 最近点比起点近至少 progressMin 格 */
    public boolean progressed() {
        return found != null || best != start && best.h <= start.h - p.progressMin() * Moves.SPRINT * p.heuristicWeight() * greed;
    }

    /** 只走路的搜索把能走到的格搜完、没碰到盒边（TR1208 F1）：半截路的终点只是死角里离目标最近的格 */
    public boolean enclosed() {
        return !edits && status == Status.EXHAUSTED && !boxHit;
    }

    /** 近处目标也只找到部分路时先找远路，避免反复走向同一面墙；长途保留分段规划。 */
    public boolean needsDetour() {
        return !edits && status != Status.RUNNING && status != Status.FOUND
                && (status == Status.EXHAUSTED || !progressed() || Math.hypot(goal.x - start.x, goal.z - start.z) <= SEGMENT);
    }

    /** 部分路径的最佳节点：第一阶段离目标最近（h 最小）；第二阶段 h + g / BEST_C */
    private boolean better(Node a, Node b) {
        if (!edits) return a.h < b.h || a.h == b.h && a.g < b.g;
        return a.h + a.g / BEST_C < b.h + b.g / BEST_C;
    }

    /** 到终点（找到时是目标，否则最近点）的路径代价 */
    public double cost() {
        return end().g;
    }

    /** 已经放了几块 */
    public int used() {
        Node end = end();
        return end.used;
    }

    /** 气标签：起点换不了气时从 Caps.startWet 起算 */
    private int startWet() {
        Swim.Caps c = grid.swim();
        return c != null && SwimSurface.covered(grid, start.x, start.y, start.z) ? c.startWet() : 0;
    }

    /** (x, y, z) 在搜索盒外（只有穿过一段换不了气的水下路才会走到盒外，见 relax） */
    public boolean outside(int x, int y, int z) {
        return x < minX || x > maxX || y < minY || y > maxY || z < minZ || z > maxZ;
    }

    /** 因气不够丢掉的边数（计数 nav:swim:airRefused） */
    private int airRefused;

    public int airRefused() {
        return airRefused;
    }

    private void relax(int x, int y, int z, double cost, Moves.Kind kind, long[] e) {
        Swim.Caps sc = grid.swim();
        // 搜索盒外：一段换不了气的水下路不在盒边上截断（部分路径不停在水下，截断了就永远进不去比盒子长的通道），
        // 盒外照走换不了气的格、以及从这样的格出来的第一个能换气的格；有多远由气标签限住（swimming.md §3）
        if (x < minX || x > maxX || y < minY || y > maxY || z < minZ || z > maxZ) {
            boxHit = true;
            if (sc == null || !SwimSurface.covered(grid, x, y, z) && !SwimSurface.covered(grid, cur.x, cur.y, cur.z)) return;
        }
        if (grid.reserved(x,z)) return;
        if (kind == Moves.Kind.BREAK && e != null) cost += grid.digFaceWait(e);  // replay_fix_1121 A1
        // 气标签（swimming.md §B，开关关时 swim() 为 null、不查）：走进换不了气的格累加这一步的耗时，超过这名兵一口气的预算就不走这条边
        int wet = 0;
        if (sc != null && SwimSurface.covered(grid, x, y, z)) {
            wet = cur.wet + (int) Math.ceil(cost);
            if (wet > sc.budget()) {
                airRefused++;
                return;
            }
        }
        int place = Moves.placed(kind, e), used = cur.used + place;
        if (used > budget && place > 0) return;
        // F2：目标还在上方时平着往山体里挖（贪心搜索不肯垫、改走横挖，replay_city_hill_1120 §2.3）也算埋着挖；往上挖的那一步 Moves.dig 已算
        if (kind == Moves.Kind.BREAK && y == cur.y && goal.y > y && e != null) cost += Moves.embedded(grid, e, Integer.signum(x - cur.x), Integer.signum(z - cur.z));
        if (kind == Moves.Kind.WALK) cost += style.noise(x, z);
        // 放块的步骤（搭路 / 阶梯 / 垫高）也加路线噪声，放大 EDIT_JITTER 倍（作者 11-13「路径稍微随机一点，不要都用一个解」）：
        // 走路每格约 3.6 tick，噪声至多 2 tick 就够各兵挑不同的路；搭一块约 85 tick，同样的噪声盖不过，几十个兵全搭同一条线。
        // 放大 4 倍后每块至多约 8 tick（每兵的 routeJitter 0–0.6 抽出来的，同一兵每次一样）。试过 12 倍（至多 25 tick）：
        // 兵选的柱子列离直线更远、互相挤，AC-EDGE-1 掉下去两名（全集，生产值）；4 倍时不掉
        else if (place > 0 && EDIT_JITTER > 0) cost += style.noise(x, z) * EDIT_JITTER;
        // 每兵自己的道（作者 11-14「各自搭各自的，但是不要人挤人，且有个性」）：悬空直线搭过去时，放块的步骤离自己那一道越远越贵。
        // 道 = 直线往一侧偏 laneOff 格，出发后 LANE_IN 格内从 0 渐变到位、到目标前 LANE_OUT 格内收回 0——从平台上呈扇形散开，到首领身边再合拢。
        // 只是几次乘加，不扫方块也不扫实体
        if (place > 0 && laneOff != 0) {
            double rx = x - laneX, rz = z - laneZ, along = rx * laneDx + rz * laneDz, lat = rz * laneDx - rx * laneDz;
            double want = laneOff * Math.max(0, Math.min(1, along / LANE_IN)) * Math.max(0, Math.min(1, (laneLen - along) / LANE_OUT));
            cost += LANE_COST * Math.abs(lat - want);
        }
        if (place > 0 && budget != Integer.MAX_VALUE) {
            // 块快用完了：越往后每块越舍不得（真人块多随手垫、块少省着用）
            double frac = (double) used / budget;
            // O11 第 2 批由效用 U 的 E·g(n) 取代，暂不合并（docs/design/movement_fit_o11.md §3.2）
            cost += io.github.noncontextual.playerecho.brain.control.route.RouteParams.budgetSurcharge(place * p.placePenalty() * style.place(), frac);
        }
        cost += grid.heightCost(y);
        Node n = node(x, y, z);
        if (n.closed) return;
        double g = cur.g + cost;
        if (g >= n.g) return;
        n.g = g;
        n.parent = cur;
        n.kind = kind;
        n.edits = e;
        n.used = used;
        n.wet = wet;
        if (n.heap < 0) push(n);
        else up(n.heap);
    }

    private Node node(int x, int y, int z) {
        long k = Moves.pack(x, y, z);
        Node n = nodes.get(k);
        if (n == null) {
            n = new Node(x, y, z, heuristic(x, y, z));
            nodes.put(k, n);
        }
        return n;
    }

    private double heuristic(int x, int y, int z) {
        double dx = Math.abs(x - goal.x), dz = Math.abs(z - goal.z);
        double lo = Math.min(dx, dz), hi = Math.max(dx, dz);
        double flat = Math.max(0, (hi - lo) * Moves.SPRINT + lo * Moves.DIAGONAL - goal.radius * Moves.SPRINT);
        // 往下每格至少 1 tick（下落最快的一段也要 ~1 tick/格）：站在目标正上方不算已经到了
        return p.heuristicWeight() * greed * (flat + Math.max(0, goal.y - y) * (Moves.JUMP_UP - Moves.SPRINT) + Math.max(0, y - goal.y));
    }

    // ---------------- 二叉堆（按 g + h） ----------------

    private static double f(Node n) {
        return n.g + n.h;
    }

    private void push(Node n) {
        if (heapSize == heap.length) heap = java.util.Arrays.copyOf(heap, heapSize * 2);
        heap[heapSize] = n;
        n.heap = heapSize++;
        up(n.heap);
    }

    private Node pop() {
        Node top = heap[0];
        top.heap = -1;
        Node last = heap[--heapSize];
        heap[heapSize] = null;
        if (heapSize > 0) {
            heap[0] = last;
            last.heap = 0;
            down(0);
        }
        return top;
    }

    private void up(int i) {
        Node n = heap[i];
        while (i > 0) {
            int parent = (i - 1) >> 1;
            if (f(heap[parent]) <= f(n)) break;
            heap[i] = heap[parent];
            heap[i].heap = i;
            i = parent;
        }
        heap[i] = n;
        n.heap = i;
    }

    private void down(int i) {
        Node n = heap[i];
        while (true) {
            int l = 2 * i + 1;
            if (l >= heapSize) break;
            int c = l + 1 < heapSize && f(heap[l + 1]) < f(heap[l]) ? l + 1 : l;
            if (f(heap[c]) >= f(n)) break;
            heap[i] = heap[c];
            heap[i].heap = i;
            i = c;
        }
        heap[i] = n;
        n.heap = i;
    }

    // ---------------- 直线检查（§3.1） ----------------

    /**
     * 从 (px, py, pz)（实际坐标）沿水平直线逐格（4 邻接）走到 (tx, tz) 所在列，每一步都是合法的地面移动：
     * 同层平走、上 1 格、下落 ≤ maxFall，不进危险格、关着的门、蛛网。到达目标列时高度差 ≤ 1 才算通。
     */
    public static boolean directLine(BlockGrid g, NavParams p, double px, int y, double pz, double tx, int ty, double tz) {
        double dx = tx - px, dz = tz - pz;
        if (dx * dx + dz * dz > (double) p.directMax() * p.directMax()) return false;
        return centerLine(g, p, px, y, pz, tx, ty, tz);
    }

    /**
     * Navigator 直走用的直线：中心线 + 身体 0.6 宽。中心线贴着斜角上的树干 / 墙角过去时身体两侧会擦上去（terrain_sweep_1120 密林：中心线判通、
     * 身体卡在树干角上，直走 → 卡住转 A* → 直线又判通把 A* 的路作废，1,200 tick 原地起跳）。两条贴身体边的平行线也要过得去，只看挡不挡身体、
     * 不要求脚下有地。路径拉直（PathFollow.pull）、足迹接入仍用 directLine：拉直改了瞄点会改跳坑的助跑（t05_b8 试过：助跑没疾跑、掉进坑）
     */
    public static boolean directBody(BlockGrid g, NavParams p, double px, int y, double pz, double tx, int ty, double tz) {
        if (!directLine(g, p, px, y, pz, tx, ty, tz)) return false;
        double dx = tx - px, dz = tz - pz, l = Math.sqrt(dx * dx + dz * dz);
        if (l < 1e-6) return true;
        double ox = -dz / l * BODY_EDGE, oz = dx / l * BODY_EDGE;
        return edgeLine(g, p, px + ox, y, pz + oz, tx + ox, tz + oz) && edgeLine(g, p, px - ox, y, pz - oz, tx - ox, tz - oz);
    }

    /** 身体半宽 0.3 略往里收：贴墙站着时边线落在本格里，不落在墙那一格 */
    static final double BODY_EDGE = 0.29;

    private static boolean edgeLine(BlockGrid g, NavParams p, double px, int y, double pz, double tx, double tz) {
        int cx = floor(px), cz = floor(pz), gx = floor(tx), gz = floor(tz);
        double dx = tx - px, dz = tz - pz;
        int sx = dx > 0 ? 1 : -1, sz = dz > 0 ? 1 : -1;
        double tdx = dx == 0 ? Double.POSITIVE_INFINITY : Math.abs(1 / dx), tdz = dz == 0 ? Double.POSITIVE_INFINITY : Math.abs(1 / dz);
        double tmx = dx == 0 ? Double.POSITIVE_INFINITY : (sx > 0 ? cx + 1 - px : px - cx) * tdx;
        double tmz = dz == 0 ? Double.POSITIVE_INFINITY : (sz > 0 ? cz + 1 - pz : pz - cz) * tdz;
        int cy = y;
        for (int i = 0; i < 2 * p.directMax() + 4; i++) {
            if (cx == gx && cz == gz) return true;
            int nx = cx, nz = cz;
            if (tmx < tmz) {
                nx += sx;
                tmx += tdx;
            } else {
                nz += sz;
                tmz += tdz;
            }
            cy = edgeStep(g, p, cx, cy, cz, nx, nz);
            if (cy == Integer.MIN_VALUE) return false;
            cx = nx;
            cz = nz;
        }
        return false;
    }

    /** BF1127 G2 b */
    private boolean arrived(int x, int y, int z) {
        if (!goal.reached(x, y, z)) return false;
        if (goal.strict() || x == goal.x && y == goal.y && z == goal.z || !Moves.standable(grid, goal.x, goal.y, goal.z)) return true;
        if (near == null && !io.github.noncontextual.playerecho.brain.core.MtGuard.onWorker()) nearCalls++;
        if (near == null) near = joinedSet(grid, p, goal.x, goal.y, goal.z, (int) Math.ceil(goal.radius), 1, k -> false);
        return near.contains(Moves.pack(x, y, z));
    }

    /**
     * BF1127 G2「相连」（NAVIGATION §6 G2，唯一一处）：从 (x, y, z) 按 groundStep 一步步走得到 (gx, gy, gz)，路过的格水平在目标 ring 圈内、高差在 maxDy 内
     */
    public static boolean joined(BlockGrid g, NavParams p, int x, int y, int z, int gx, int gy, int gz, int ring, int maxDy) {
        if (x == gx && y == gy && z == gz) return true;
        if (Math.abs(x - gx) > ring || Math.abs(z - gz) > ring || Math.abs(y - gy) > maxDy) return false;
        long want = Moves.pack(x, y, z);
        return joinedSet(g, p, gx, gy, gz, ring, maxDy, k -> k == want).contains(want);
    }

    /** BF1127 G2：测量 */
    public static long joinedCalls, joinedCells, nearCalls;

    /** 从目标格反向漫水；stop 进集就停 */
    public static it.unimi.dsi.fastutil.longs.LongOpenHashSet joinedSet(BlockGrid g, NavParams p, int gx, int gy, int gz, int ring, int maxDy, java.util.function.LongPredicate stop) {
        return joinedFlood(g, p, gx, gy, gz, ring, maxDy, stop, null);
    }

    /** LW1207：同一漫水，记每格离目标格的步数（不相连的格查出 -1） */
    public static it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap joinedSteps(BlockGrid g, NavParams p, int gx, int gy, int gz, int ring, int maxDy) {
        var steps = new it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap();
        steps.defaultReturnValue(-1);
        joinedFlood(g, p, gx, gy, gz, ring, maxDy, k -> false, steps);
        return steps;
    }

    private static it.unimi.dsi.fastutil.longs.LongOpenHashSet joinedFlood(BlockGrid g, NavParams p, int gx, int gy, int gz, int ring, int maxDy,
            java.util.function.LongPredicate stop, it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap steps) {
        boolean observe = !io.github.noncontextual.playerecho.brain.core.MtGuard.onWorker();
        if (observe) joinedCalls++;
        var seen = new it.unimi.dsi.fastutil.longs.LongOpenHashSet();
        var q = new it.unimi.dsi.fastutil.longs.LongArrayFIFOQueue();
        long start = Moves.pack(gx, gy, gz);
        seen.add(start);
        if (steps != null) steps.put(start, 0);
        q.enqueue(start);
        while (!q.isEmpty()) {
            long c = q.dequeueLong();
            int cx = Moves.unpackX(c), cy = Moves.unpackY(c), cz = Moves.unpackZ(c);
            for (int[] d : FOUR) {
                int nx = cx + d[0], nz = cz + d[1];
                if (Math.abs(nx - gx) > ring || Math.abs(nz - gz) > ring) continue;
                for (int ny = gy - maxDy; ny <= gy + maxDy; ny++) {
                    long k = Moves.pack(nx, ny, nz);
                    if (seen.contains(k) || !Moves.standable(g, nx, ny, nz) || groundStep(g, p, nx, ny, nz, cx, cz) != cy) continue;
                    seen.add(k);
                    if (steps != null) steps.put(k, steps.get(c) + 1);
                    if (observe) joinedCells++;
                    if (stop.test(k)) return seen;
                    q.enqueue(k);
                }
            }
        }
        return seen;
    }

    private static final int[][] FOUR = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    /** BF1127 G4：碰撞箱压着的可站格里离身体中心最近的那格（脚高 y）；没有为 Long.MIN_VALUE */
    static long support(BlockGrid g, double px, int y, double pz) {
        long best = Long.MIN_VALUE;
        double bestD = Double.POSITIVE_INFINITY;
        for (double ox : new double[]{-BODY_EDGE, BODY_EDGE}) for (double oz : new double[]{-BODY_EDGE, BODY_EDGE}) {
            int bx = floor(px + ox), bz = floor(pz + oz);
            if (!Moves.standable(g, bx, y, bz)) continue;
            double d = Math.hypot(bx + 0.5 - px, bz + 0.5 - pz);
            if (d < bestD) {
                bestD = d;
                best = Moves.pack(bx, y, bz);
            }
        }
        return best;
    }

    /** 边线的一步：同 groundStep，但脚下没地（边线悬在沟 / 崖边外）也算过得去，高度不变 */
    private static int edgeStep(BlockGrid g, NavParams p, int x, int y, int z, int nx, int nz) {
        if (Moves.standable(g, nx, y, nz)) return g.walkClear(x, y, z, nx, nz) ? y : Integer.MIN_VALUE;
        if (Moves.body(g, nx, y, nz)) {
            for (int k = 1; k <= p.maxFall(); k++) {
                if (Moves.standable(g, nx, y - k, nz)) return y - k;
                if (!Moves.body(g, nx, y - k, nz)) break;
            }
            return y;
        }
        if (Cell.head(g.cell(x, y + 2, z)) && Moves.standable(g, nx, y + 1, nz) && Moves.stepUp(g, x, y, z, nx, nz)) return y + 1;
        return Integer.MIN_VALUE;
    }

    private static boolean centerLine(BlockGrid g, NavParams p, double px, int y, double pz, double tx, int ty, double tz) {
        // BF1127 G4
        if (!Moves.standable(g, floor(px), y, floor(pz))) {
            long s = support(g, px, y, pz);
            if (s != Long.MIN_VALUE) {
                px = Moves.unpackX(s) + 0.5;
                pz = Moves.unpackZ(s) + 0.5;
            }
        }
        int cx = floor(px), cz = floor(pz), gx = floor(tx), gz = floor(tz);
        double dx = tx - px, dz = tz - pz;
        int sx = dx > 0 ? 1 : -1, sz = dz > 0 ? 1 : -1;
        double tdx = dx == 0 ? Double.POSITIVE_INFINITY : Math.abs(1 / dx), tdz = dz == 0 ? Double.POSITIVE_INFINITY : Math.abs(1 / dz);
        double tmx = dx == 0 ? Double.POSITIVE_INFINITY : (sx > 0 ? cx + 1 - px : px - cx) * tdx;
        double tmz = dz == 0 ? Double.POSITIVE_INFINITY : (sz > 0 ? cz + 1 - pz : pz - cz) * tdz;
        int cy = y;
        for (int i = 0; i < 2 * p.directMax() + 2; i++) {
            if (cx == gx && cz == gz) return Math.abs(cy - ty) <= 1;
            int nx = cx, nz = cz;
            if (tmx < tmz) {
                nx += sx;
                tmx += tdx;
            } else {
                nz += sz;
                tmz += tdz;
            }
            cy = groundStep(g, p, cx, cy, cz, nx, nz);
            if (cy == Integer.MIN_VALUE) return false;
            cx = nx;
            cz = nz;
        }
        return false;
    }

    /**
     * 挖直线的估价（A 的比价门，作者 11-08「绕路远时便宜的挖路要能赢」）：从起点格沿水平直线（4 邻接）到目标，每一步能走就走（平走、上 1 格、下落 ≤ maxFall），
     * 走不过去就按第二阶段的挖开规则（Moves.digCells：平着挖目标格脚 / 头，或上 1 格挖头顶）挖，代价同第二阶段（破坏 tick + 固定开销）；
     * 水平耗时按八方向距离算（直线是斜的时 4 邻接步数会多算）。返回预计 tick；一路不用挖（走路搜索自己会找到）、有一步既走不过又挖不开、
     * 或目标超出一段（SEGMENT）返回 +∞
     */
    public static double digLine(BlockGrid g, NavParams p, Moves.Style st, int sx, int sy, int sz, Goal goal) {
        int gx = goal.x, gz = goal.z;
        if (Math.abs(gx - sx) > SEGMENT || Math.abs(gz - sz) > SEGMENT) return Double.POSITIVE_INFINITY;
        double dx = gx - sx, dz = gz - sz;
        int stx = dx > 0 ? 1 : -1, stz = dz > 0 ? 1 : -1;
        double tdx = dx == 0 ? Double.POSITIVE_INFINITY : Math.abs(1 / dx), tdz = dz == 0 ? Double.POSITIVE_INFINITY : Math.abs(1 / dz);
        double tmx = tdx / 2, tmz = tdz / 2;
        int cx = sx, cy = sy, cz = sz, digs = 0;
        double extra = 0;
        // 上一步挖开的格：网格里还是实心，下一步从那一格走出去时按空算（同搜索里 BREAK 节点的 afterBreaking；不然身体扫掠碰到还没挖的墙，
        // 好镐挖石墙的估价永远是 +∞，11-08 ac_dig_long_detour_wall / ac_dig_cobblestone_wall_line 比价从不起）
        long[] dug = null;
        for (int i = 0; i < 4 * SEGMENT + 4; i++) {
            if (goal.reached(cx, cy, cz) || cx == gx && cz == gz) {
                if (digs == 0 || Math.abs(cy - goal.y) > 1 && !goal.reached(cx, cy, cz)) return Double.POSITIVE_INFINITY;
                double ax = Math.abs(cx - sx), az = Math.abs(cz - sz);
                return extra + (Math.max(ax, az) - Math.min(ax, az)) * Moves.SPRINT + Math.min(ax, az) * Moves.DIAGONAL;
            }
            int nx = cx, nz = cz;
            if (tmx < tmz) {
                nx += stx;
                tmx += tdx;
            } else {
                nz += stz;
                tmz += tdz;
            }
            final int fx = cx, fy = cy, fz = cz, tx = nx, tz = nz;
            int ny = dug == null ? lineStep(g, p, cx, cy, cz, nx, nz) : g.afterBreaking(dug, () -> lineStep(g, p, fx, fy, fz, tx, tz));
            dug = null;
            if (ny != Integer.MIN_VALUE) {
                if (ny > cy) extra += Moves.JUMP_UP - Moves.SPRINT;
                else if (ny < cy) extra += Moves.fallTicks(cy - ny);
            } else {
                // 往目标高处去时先试上 1 格的挖法，否则先平着挖
                boolean upFirst = goal.y > cy;
                long[] e = null;
                for (int k = 0; k < 2 && (e == null || e.length == 0); k++) {
                    boolean up = upFirst == (k == 0);
                    e = Moves.digCells(g, p, Moves.Pose.GROUND, cx, cy, cz, nx, nz, up);
                    if (e != null && e.length > 0) {
                        extra += Moves.cost(g, p, st, Moves.Pose.GROUND, e) + (up ? Moves.JUMP_UP - Moves.SPRINT : 0);
                        ny = up ? cy + 1 : cy;
                    }
                }
                if (e == null || e.length == 0) return Double.POSITIVE_INFINITY;
                digs++;
                dug = e;
            }
            cx = nx;
            cy = ny;
            cz = nz;
        }
        return Double.POSITIVE_INFINITY;
    }

    /** 挖直线估价里不用动手的一步（平走、上 1 格、下落 ≤ maxFall；开门、慢格照走）：走进 (nx, nz) 后脚的高度，走不过去为 Integer.MIN_VALUE */
    private static int lineStep(BlockGrid g, NavParams p, int x, int y, int z, int nx, int nz) {
        if (Moves.standable(g, nx, y, nz)) return g.walkClear(x, y, z, nx, nz) ? y : Integer.MIN_VALUE;
        if (Moves.body(g, nx, y, nz)) {
            for (int k = 1; k <= p.maxFall(); k++) {
                if (Moves.standable(g, nx, y - k, nz)) return y - k;
                if (!Moves.body(g, nx, y - k, nz)) break;
            }
            return Integer.MIN_VALUE;
        }
        if (Cell.head(g.cell(x, y + 2, z)) && Moves.standable(g, nx, y + 1, nz) && Moves.stepUp(g, x, y, z, nx, nz)) return y + 1;
        return Integer.MIN_VALUE;
    }

    /** 从 (x, y, z) 走进相邻列 (nx, nz) 后脚的高度；不能直接走过去返回 Integer.MIN_VALUE */
    static int groundStep(BlockGrid g, NavParams p, int x, int y, int z, int nx, int nz) {
        if (Moves.standable(g, nx, y, nz)) return plain(g, nx, y, nz) && g.walkClear(x, y, z, nx, nz) ? y : Integer.MIN_VALUE;
        if (Moves.body(g, nx, y, nz)) {
            for (int k = 1; k <= p.maxFall(); k++) {
                if (Moves.standable(g, nx, y - k, nz)) return plain(g, nx, y - k, nz) ? y - k : Integer.MIN_VALUE;
                if (!Moves.body(g, nx, y - k, nz)) break;
            }
            return Integer.MIN_VALUE;
        }
        if (Cell.head(g.cell(x, y + 2, z)) && Moves.standable(g, nx, y + 1, nz) && Moves.stepUp(g, x, y, z, nx, nz) && !dropBeside(g, p, x, y, z))
            return plain(g, nx, y + 1, nz) ? y + 1 : Integer.MIN_VALUE;
        return Integer.MIN_VALUE;
    }

    /** BF1127 G2 a：测量（ac_step_ledge_probe 每回合报） */
    public static long dropChecks, dropReads;

    /** BF1127 G2 a */
    static boolean dropBeside(BlockGrid g, NavParams p, int x, int y, int z) {
        boolean measure = !io.github.noncontextual.playerecho.brain.core.MtGuard.onWorker();
        if (measure) dropChecks++;
        long r0 = measure ? g.worldReads() : 0;
        try {
            return EdgeSupport.dropColumn(g, x + 1, y, z, p.maxFall(), p.maxFallWater()) || EdgeSupport.dropColumn(g, x - 1, y, z, p.maxFall(), p.maxFallWater())
                    || EdgeSupport.dropColumn(g, x, y, z + 1, p.maxFall(), p.maxFallWater()) || EdgeSupport.dropColumn(g, x, y, z - 1, p.maxFall(), p.maxFallWater());
        } finally {
            if (measure) dropReads += g.worldReads() - r0;
        }
    }

    /**
     * 直线层只走不用动手、不减速、不紧挨危险格的格：紧挨岩浆 / 浆果丛 / 仙人掌时拉直的斜线会让 0.6 宽的身体擦进隔壁格（4o②：
     * 走向空闲站位时擦到甜浆果丛掉血），这种地方按路点走
     */
    private static boolean plain(BlockGrid g, int x, int y, int z) {
        int f = g.cell(x, y, z), h = g.cell(x, y + 1, z);
        return !Cell.has(f | h | g.cell(x, y - 1, z), Cell.CLIMB) && !Cell.has(f | h, Cell.DOOR | Cell.SLOW) && !Moves.danger(g, x, y, z);
    }

    static int floor(double v) {
        int i = (int) v;
        return v < i ? i - 1 : i;
    }

    /**
     * W5-7 封死终点：从 (gx, gy, gz) 按六向漫过身体能占的格（不是 SOLID / TALL / LOW、已加载），连通区 ≤ SEALED_MAX 格、不含起点 (sx, sy, sz)，
     * 且四周挡着的格全带 Cell.UNBREAKABLE（只按方块状态；城门这类按位置保护的格不带，照现行细搜索）= 走不进也挖不进，不必搜。
     * 连通区超上限、碰到未加载 / 可挖的格、终点本身是实心都判不封死
     */
    public static boolean sealed(BlockGrid g, int gx, int gy, int gz, int sx, int sy, int sz) {
        if (wall(g.cell(gx, gy, gz))) return false;
        long start = Moves.pack(sx, sy, sz);
        it.unimi.dsi.fastutil.longs.LongOpenHashSet seen = new it.unimi.dsi.fastutil.longs.LongOpenHashSet();
        it.unimi.dsi.fastutil.longs.LongArrayList todo = new it.unimi.dsi.fastutil.longs.LongArrayList();
        long first = Moves.pack(gx, gy, gz);
        seen.add(first);
        todo.add(first);
        while (!todo.isEmpty()) {
            long c = todo.removeLong(todo.size() - 1);
            if (c == start) return false;
            int x = Moves.unpackX(c), y = Moves.unpackY(c), z = Moves.unpackZ(c);
            for (int d = 0; d < 6; d++) {
                int nx = x + (d == 0 ? 1 : d == 1 ? -1 : 0), ny = y + (d == 2 ? 1 : d == 3 ? -1 : 0), nz = z + (d == 4 ? 1 : d == 5 ? -1 : 0);
                int cell = g.cell(nx, ny, nz);
                if (wall(cell)) {
                    if (!Cell.has(cell, Cell.UNBREAKABLE)) return false;
                    continue;
                }
                long n = Moves.pack(nx, ny, nz);
                if (!seen.add(n)) continue;
                if (seen.size() > SEALED_MAX) return false;
                todo.add(n);
            }
        }
        return true;
    }

    private static boolean wall(int cell) {
        return Cell.has(cell, Cell.SOLID | Cell.TALL | Cell.LOW | Cell.UNLOADED);
    }

    /**
     * W5-7 在算细搜索的起点过期：从起搜到现在 ticks tick 里身体水平挪了 moved 格，超过走路解释得了的 STALE_SPEED × ticks + STALE_SLACK
     *（被挪走、传送、击飞、滑翔），或兵已不在采用的路上（offPath）→ 作废重起
     */
    public static boolean staleStart(double moved, int ticks, boolean offPath) {
        return offPath || moved > STALE_SPEED * Math.max(0, ticks) + STALE_SLACK;
    }
}
