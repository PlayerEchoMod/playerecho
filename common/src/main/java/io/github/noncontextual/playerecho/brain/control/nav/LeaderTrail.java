package io.github.noncontextual.playerecho.brain.control.nav;

import io.github.noncontextual.playerecho.brain.data.NavParams;

import java.util.ArrayList;
import java.util.List;
import java.util.function.LongPredicate;

/**
 * 首领足迹（docs/design/first_principles_1104.md「R2 规格」）：首领着地时每换一格记一次站立格，环形缓冲，序号从 0 单调增。
 * 飞行 / 滑翔 / 骑乘、水平跳变 &gt; gap（珍珠、传送）、上升 &gt; 1 格或下落 &gt; maxFall 的地方记断点：断点后的第一点开新段，跨段不能照走。
 * 只有最新一段给跟随者接（断点前的旧段到不了首领那边）
 */
public final class LeaderTrail {
    /** 接上之后沿足迹拼出的路与它走到的足迹序号；complete = 一直接到了最新点 */
    public record Route(Path path, long to) {}

    private final long[] cells;
    private final boolean[] starts;
    private final int maxFall;
    private final double gap;
    private long next, floor, segment = -1;
    private boolean cut = true;

    public LeaderTrail(int capacity, int maxFall, double gap) {
        cells = new long[capacity];
        starts = new boolean[capacity];
        this.maxFall = maxFall;
        this.gap = gap;
    }

    /** 每 tick 一次；airborne = 飞行 / 滑翔 / 骑乘（之后记的第一点开新段）。返回这一 tick 记了点 */
    public boolean record(int x, int y, int z, boolean onGround, boolean airborne) {
        if (airborne) {
            cut = true;
            return false;
        }
        if (!onGround) return false;
        long c = Moves.pack(x, y, z);
        if (next > floor) {
            long last = cells[slot(next - 1)];
            if (last == c) return false;
            int dy = y - Moves.unpackY(last);
            if (Math.hypot(x - Moves.unpackX(last), z - Moves.unpackZ(last)) > gap || dy > 1 || dy < -maxFall) cut = true;
        }
        int i = slot(next);
        cells[i] = c;
        starts[i] = cut;
        if (cut) segment = next;
        cut = false;
        next++;
        return true;
    }

    /** 首领不在（下线、死了）：之后记的第一点开新段 */
    public void cut() {
        cut = true;
    }

    /** 换了世界：旧点全部作废（序号照样往后数，跟随者手里的旧序号自然失效） */
    public void clear() {
        floor = next;
        segment = -1;
        cut = true;
    }

    /** 最新点的序号；没有点为 -1 */
    public long newest() {
        return next > floor ? next - 1 : -1;
    }

    public long oldest() {
        return Math.max(floor, next - cells.length);
    }

    public boolean has(long seq) {
        return seq >= oldest() && seq < next;
    }

    public long cell(long seq) {
        if (!has(seq)) throw new IllegalArgumentException("trail point " + seq + " not held");
        return cells[slot(seq)];
    }

    /** seq 是断点后的第一点 */
    public boolean starts(long seq) {
        return has(seq) && starts[slot(seq)];
    }

    /** 最新一段（中间没有断点）还在缓冲里的第一个点 */
    public long segmentStart() {
        return Math.max(segment, oldest());
    }

    /**
     * 找接入点：最新一段里从最新往旧取最多 scan 个点，按离 (px, py, pz) 由近到远（同距离新的在前）逐个问 ok（参数是打包的格），
     * 返回第一个可接的序号；没有为 -1
     */
    public long join(double px, double py, double pz, int scan, LongPredicate ok) {
        long lo = Math.max(segmentStart(), next - scan);
        int n = (int) Math.max(0, next - lo);
        long[] order = new long[n];
        double[] dist = new double[n];
        for (int k = 0; k < n; k++) {
            long s = next - 1 - k, c = cells[slot(s)];
            double dx = Moves.unpackX(c) + 0.5 - px, dy = Moves.unpackY(c) - py, dz = Moves.unpackZ(c) + 0.5 - pz, d = dx * dx + dy * dy + dz * dz;
            int j = k;
            for (; j > 0 && dist[j - 1] > d; j--) {
                order[j] = order[j - 1];
                dist[j] = dist[j - 1];
            }
            order[j] = s;
            dist[j] = d;
        }
        for (int k = 0; k < n; k++) if (ok.test(cells[slot(order[k])])) return order[k];
        return -1;
    }

    /** joinStraight：目的地本身直线走得到，不用接足迹 */
    public static final long STRAIGHT = -2;

    /**
     * 接足迹并截弯取直（R2-6，11-05 夜）：目的地 goal（打包的格）本身直线走得到就不接（STRAIGHT，同 B1「足迹是为绕地形」）；否则按 join 找接入点，
     * 再从它往最新点方向跳到直线走得到的最远一点（pull）。direct = 从兵出发能直线走到这一格（与 join 同一条直线检查）。接不上为 -1
     */
    public long joinStraight(double px, double py, double pz, int scan, long goal, LongPredicate direct) {
        if (direct.test(goal)) return STRAIGHT;
        long seq = join(px, py, pz, scan, direct);
        return seq < 0 ? -1 : pull(seq, direct);
    }

    /**
     * 截弯取直（R2-6）：从接入点 from 往最新点方向，直线走得到的最远一点——从最新点往回问到 from 之后，第一个可达的；都不可达为 from。
     * from 在最新一段里，往新走不会跨断点。接上后不再沿首领绕过的弯往回走（route_c：接在拐角前、直线往西本来通，却沿足迹往北绕拐角）
     */
    public long pull(long from, LongPredicate direct) {
        for (long s = next - 1; s > from; s--) if (direct.test(cells[slot(s)])) return s;
        return from;
    }

    /**
     * 从 (sx, sy, sz) 接到足迹点 from，再沿足迹往新走：相邻两点之间按直线逐格（4 邻）用直线层的落脚规则展开成路点，
     * 走不通（跳坑、垫柱、断点、超出 maxSteps）就截在上一个走到的足迹点。连 from 都接不上、或一步都不用走时返回 null
     */
    public Route route(BlockGrid g, NavParams p, int sx, int sy, int sz, long from, int maxSteps) {
        if (!has(from) || from < segmentStart()) return null;
        List<Path.Step> steps = new ArrayList<>();
        steps.add(new Path.Step(sx, sy, sz, Moves.Kind.START, null));
        int cx = sx, cy = sy, cz = sz, kept = 1;
        long to = -1;
        walk:
        for (long s = from; s < next; s++) {
            long c = cells[slot(s)];
            int tx = Moves.unpackX(c), ty = Moves.unpackY(c), tz = Moves.unpackZ(c);
            int ux = Integer.signum(tx - cx), uz = Integer.signum(tz - cz);
            double tdx = tx == cx ? Double.POSITIVE_INFINITY : 1.0 / Math.abs(tx - cx), tdz = tz == cz ? Double.POSITIVE_INFINITY : 1.0 / Math.abs(tz - cz);
            double tmx = tdx / 2, tmz = tdz / 2;
            while (cx != tx || cz != tz) {
                int nx = cx, nz = cz;
                if (tmx < tmz) {
                    nx += ux;
                    tmx += tdx;
                } else {
                    nz += uz;
                    tmz += tdz;
                }
                int ny = PathSearch.groundStep(g, p, cx, cy, cz, nx, nz);
                if (ny == Integer.MIN_VALUE || steps.size() > maxSteps) break walk;
                steps.add(new Path.Step(nx, ny, nz, ny == cy ? Moves.Kind.WALK : ny > cy ? Moves.Kind.ASCEND : Moves.Kind.DESCEND, null));
                cx = nx;
                cy = ny;
                cz = nz;
            }
            if (Math.abs(cy - ty) > 1) break;
            to = s;
            kept = steps.size();
        }
        if (to < 0 || kept < 2) return null;
        return new Route(new Path(List.copyOf(steps.subList(0, kept)), to == next - 1), to);
    }

    /**
     * 足迹领不领路（B1，11-05 夜）：最新点离目的地比兵自己（起点格）更近才接。足迹是为绕地形，不是为回起点：首领传送钉位后足迹只剩起点一个点、
     * 首领鞘翅起飞（空中不记点）时，足迹落在兵身后，接上就是往回走（route_a 被困兵 64 次 join seq 0 → 0，原地来回）
     */
    public static boolean leads(long newestCell, int sx, int sy, int sz, PathSearch.Goal want) {
        return dist2(Moves.unpackX(newestCell), Moves.unpackY(newestCell), Moves.unpackZ(newestCell), want) < dist2(sx, sy, sz, want);
    }

    /** 沿足迹拼的路换不换手上正在走的路（B1）：终点不比它离目的地更远才换 */
    public static boolean replaces(Path trailRoute, Path current, PathSearch.Goal want) {
        Path.Step a = trailRoute.last(), b = current.last();
        return dist2(a.x(), a.y(), a.z(), want) <= dist2(b.x(), b.y(), b.z(), want);
    }

    /**
     * 记点用的撑着那一列旧了（B1）：站在边上时撑着的方块与身体所在格最多差 1 格（含斜角）；水平差 &gt; 1 格是没更新的旧值
     * （首领被传送钉位、没走过路时 supportingBlockPos 不更新），该用身体所在格
     */
    public static boolean supportStale(int supportX, int supportZ, int bodyX, int bodyZ) {
        return Math.max(Math.abs(supportX - bodyX), Math.abs(supportZ - bodyZ)) > 1;
    }

    private static double dist2(int x, int y, int z, PathSearch.Goal g) {
        double dx = x - g.x(), dy = y - g.y(), dz = z - g.z();
        return dx * dx + dy * dy + dz * dz;
    }

    private int slot(long seq) {
        return (int) Math.floorMod(seq, (long) cells.length);
    }
}
