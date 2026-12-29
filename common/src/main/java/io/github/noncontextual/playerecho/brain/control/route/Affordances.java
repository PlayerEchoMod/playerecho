package io.github.noncontextual.playerecho.brain.control.route;

import io.github.noncontextual.playerecho.brain.core.Vec3;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 按空间区域共享的机会表（movement_fit_o11 §2.6、§2.7 修订）：沿「军的位置 → 目标」那条直线一格一列的地面高度剖面，从中读出沟（搭桥跨度）、珍珠落点、
 * 起飞沿、台阶（风弹跳 / 垫高）、蜘蛛网格。各手段只读这张表，不各自扫地形。
 * 算力：一张表 ≤ MAX_COLS 列 × 每列 ≤ ColumnSource 的竖向读数；同一区域（起点 16×16 列块、目标 8 格量化格）PERIOD tick 内复用；
 * 全服每 tick 最多 SCANS_PER_TICK 张新表，超出时返回旧表（可能为空）。
 */
public final class Affordances {
    public static final int MAX_COLS = 64, PERIOD = 10, SCANS_PER_TICK = 4;
    /** 墙列往上再读的步长（= WorldColumns 的上读窗 UP）与最多往上读到参考高度以上几格 */
    static final int PIT_STEP = 8, PIT_REACH = 24;

    /** W3 I1 */
    public enum State { STAND, VOID, SOLID }

    /** 一列：三态（W3 I1）、站立高度（脚所在格的 y；VOID / SOLID 为 NaN）、有水、有网 */
    public record Column(State state, double stand, boolean water, boolean web) {
        public static final Column VOID = new Column(State.VOID, Double.NaN, false, false), SOLID = new Column(State.SOLID, Double.NaN, false, false);

        public static Column at(double stand, boolean water, boolean web) {
            return new Column(State.STAND, stand, water, web);
        }

        public static Column empty(State state, boolean web) {
            return new Column(state, Double.NaN, false, web);
        }

        public boolean standable() {
            return state == State.STAND;
        }
    }

    /** 列读取：x、z 处、参考高度 yRef 附近的那一列（世界实现见 WorldColumns；单测用合成剖面）；没载入返回 null */
    public interface ColumnSource {
        Column column(int x, int z, int yRef);
    }

    public record Gap(Vec3 near, Vec3 far, int width, double depth) {}

    public record Landing(Vec3 at, int index) {}

    // TAKEOFF1228
    public record Edge(Vec3 at, double drop, boolean dry) {
        double flightSpan(RouteContext c) {
            return dry && Vec3.horizontalDistance(c.from, at) <= Tuning.get().m("edgeReach")
                    ? Vec3.horizontalDistance(at, c.goal) : 0;
        }
    }

    public record Ledge(Vec3 base, Vec3 top, double rise) {}

    public record Web(Vec3 at) {}

    public static final Affordances EMPTY = new Affordances(null, null, -1, List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of());

    public final Vec3 from, goal;
    public final long tick;
    public final List<Column> profile;
    public final List<Gap> gaps;
    public final List<Landing> landings;
    public final List<Edge> edges;
    public final List<Ledge> ledges;
    public final List<Web> webs;
    /** 剖面各列的位置（格中心；可站的列 y = 站立高度）：与 profile 一一对应 */
    public final List<Vec3> cells;

    Affordances(Vec3 from, Vec3 goal, long tick, List<Column> profile, List<Vec3> cells, List<Gap> gaps, List<Landing> landings, List<Edge> edges, List<Ledge> ledges, List<Web> webs) {
        this.from = from;
        this.goal = goal;
        this.tick = tick;
        this.profile = profile;
        this.gaps = gaps;
        this.landings = landings;
        this.edges = edges;
        this.ledges = ledges;
        this.webs = webs;
        this.cells = cells;
    }

    public boolean empty() {
        return from == null;
    }

    // ---------------- 按空间区域缓存（§2.7 修订 M2：不按军；道具相关的部分由各手段按兵的 stock 处理） ----------------

    /** 区域键：世界（宿主传 WorldScope.id 字符串，不持有世界对象：S-T2）+ 起点所在 16×16 列块 + 目标所在 8 格量化格 */
    public record Region(Object world, int fx, int fz, int gx, int gy, int gz) {
        public static Region of(Object world, Vec3 from, Vec3 goal) {
            return new Region(world, (int) Math.floor(from.x()) >> 4, (int) Math.floor(from.z()) >> 4,
                    (int) Math.floor(goal.x()) >> 3, (int) Math.floor(goal.y()) >> 3, (int) Math.floor(goal.z()) >> 3);
        }
    }

    private static final Map<Region, Affordances> TABLES = new HashMap<>();
    private static long budgetTick = Long.MIN_VALUE;
    private static int budgetUsed;
    /** 诊断：累计新扫的表数与列数；invalidated / mouthsInvalidated = 没到期、因覆盖的列块变过方块而重扫的次数（AG1128 R3 C2 实测） */
    public static long scans, columns, invalidated, mouthsInvalidated;

    /** 这一区域最近的一张表（§2.7 接口，键改为区域）；没有为 EMPTY */
    public static Affordances of(Region key) {
        Affordances a = TABLES.get(key);
        return a == null ? EMPTY : a;
    }

    /**
     * 要从 from 到 goal 的表：同一区域的表 PERIOD tick 内复用（谁在这一片都共用）；否则在全服每 tick 的额度内重扫，额度用完返回旧表（可能为 EMPTY）。
     * 表的剖面从扫它的那名兵的位置起；同区域别的兵 from 不同，手段只用表里的绝对位置（落点、沿、台阶、网）
     */
    public static Affordances ensure(Object world, long tick, Vec3 from, Vec3 goal, ColumnSource src, double fallSafe) {
        Region key = Region.of(world, from, goal);
        Affordances a = TABLES.get(key);
        if (a != null && !a.empty() && tick - a.tick < PERIOD) {
            if (!changedSince(world, a.minX(), a.minZ(), a.maxX(), a.maxZ(), a.tick)) return a;
            invalidated++;
        }
        if (budgetTick != tick) {
            budgetTick = tick;
            budgetUsed = 0;
        }
        if (!spend(tick)) return a == null ? EMPTY : a;
        Affordances fresh = scan(from, goal, tick, src, fallSafe);
        if (TABLES.size() > 1024) TABLES.values().removeIf(t -> tick - t.tick > 600);
        TABLES.put(key, fresh);
        return fresh;
    }

    /** 全服每 tick 的扫描额度（机会表与洞口表共用）：还有就记一次 */
    private static boolean spend(long tick) {
        if (budgetTick != tick) {
            budgetTick = tick;
            budgetUsed = 0;
        }
        if (budgetUsed >= SCANS_PER_TICK) return false;
        budgetUsed++;
        return true;
    }

    /** 停服（宿主 STOPPED）与单测：表、洞口、变动记录、额度都清（S-T2：换存档后 tick 从 0 起，旧表会被当成新的） */
    public static void clear() {
        TABLES.clear();
        MOUTHS.clear();
        CHANGED.clear();
        budgetTick = Long.MIN_VALUE;
    }

    // ---------------- 方块变化失效（S-T2 B；宿主从 McBlockGrid 的方块变化通知转进来） ----------------

    private record Chunk(Object world, int cx, int cz) {}

    /** 列块 → 最近一次方块变化的 tick：查表时只看表覆盖的列块（O(列块数)），通知是 O(1)，不遍历表 */
    private static final Map<Chunk, Long> CHANGED = new HashMap<>();

    /** world 的 (x, z) 这一列变了（tick = 变化时的服务器 tick） */
    public static void blockChanged(Object world, int x, int z, long tick) {
        if (CHANGED.size() > 4096) CHANGED.values().removeIf(t -> tick - t > 600);
        CHANGED.put(new Chunk(world, x >> 4, z >> 4), tick);
    }

    public static boolean changedSince(Object world, Vec3 at, long since) {
        int x = (int) Math.floor(at.x()), z = (int) Math.floor(at.z());
        return changedSince(world, x, z, x, z, since);
    }

    /** 方框 [minX, maxX] × [minZ, maxZ] 覆盖的列块在 since 当 tick 或之后变过（同一 tick 先后不可知，按变过算） */
    private static boolean changedSince(Object world, int minX, int minZ, int maxX, int maxZ, long since) {
        if (CHANGED.isEmpty()) return false;
        for (int cx = minX >> 4; cx <= maxX >> 4; cx++)
            for (int cz = minZ >> 4; cz <= maxZ >> 4; cz++) {
                Long t = CHANGED.get(new Chunk(world, cx, cz));
                if (t != null && t >= since) return true;
            }
        return false;
    }

    /** 这张表的剖面覆盖的列（起点到最远采样点，各向外多 1 格） */
    int minX() { return (int) Math.floor(Math.min(from.x(), reach().x())) - 1; }

    int maxX() { return (int) Math.floor(Math.max(from.x(), reach().x())) + 1; }

    int minZ() { return (int) Math.floor(Math.min(from.z(), reach().z())) - 1; }

    int maxZ() { return (int) Math.floor(Math.max(from.z(), reach().z())) + 1; }

    private Vec3 reach() {
        double dx = goal.x() - from.x(), dz = goal.z() - from.z(), len = Math.hypot(dx, dz);
        if (len <= MAX_COLS) return goal;
        return new Vec3(from.x() + dx / len * MAX_COLS, from.y(), from.z() + dz / len * MAX_COLS);
    }

    // ---------------- 洞口 / 坑沿（W3-4） ----------------

    /** W3-4：从脚在 (x, y, z) 那一格起四个水平方向找洞口（宿主读世界，见 WorldColumns）；没载入返回 null */
    public interface MouthSource {
        List<RouteContext.Mouth> mouths(int x, int y, int z, double fallSafe);
    }

    private record MouthKey(Object world, int x, int y, int z) {}

    private record MouthEntry(List<RouteContext.Mouth> mouths, long tick) {}

    /** W3-4 */
    public static final int MOUTH_TTL = 2 * PERIOD;
    private static final Map<MouthKey, MouthEntry> MOUTHS = new HashMap<>();

    /**
     * W3-4：脚下这一格的洞口（有一个方向不用挖就出得去时为空：机会表的沿已经管）；按格共享、MOUTH_TTL 内复用，重扫占全服扫描额度，额度用完返回旧的（没有为空表）
     */
    public static List<RouteContext.Mouth> mouths(Object world, long tick, Vec3 feet, MouthSource src, double fallSafe) {
        MouthKey key = new MouthKey(world, (int) Math.floor(feet.x()), (int) Math.floor(feet.y() + 0.01), (int) Math.floor(feet.z()));
        MouthEntry e = MOUTHS.get(key);
        int r = RouteParams.MOUTH_REACH + 1;
        if (e != null && tick - e.tick < MOUTH_TTL) {
            if (!changedSince(world, key.x - r, key.z - r, key.x + r, key.z + r, e.tick)) return e.mouths;
            mouthsInvalidated++;
        }
        if (!spend(tick)) return e == null ? List.of() : e.mouths;
        List<RouteContext.Mouth> found = src.mouths(key.x, key.y, key.z, fallSafe);
        if (found == null) return e == null ? List.of() : e.mouths;
        mouthScans++;
        List<RouteContext.Mouth> keep = found.stream().anyMatch(m -> m.dig().isEmpty()) ? List.of() : List.copyOf(found);
        if (MOUTHS.size() > 4096) MOUTHS.values().removeIf(x -> tick - x.tick > 600);
        MOUTHS.put(key, new MouthEntry(keep, tick));
        return keep;
    }

    /** 诊断：累计新扫的洞口表数 */
    public static long mouthScans;

    /** 沿直线扫剖面并读出机会；fallSafe = 不算「沟 / 沿」的落差上限（pursue.json maxFall） */
    public static Affordances scan(Vec3 from, Vec3 goal, long tick, ColumnSource src, double fallSafe) {
        double dx = goal.x() - from.x(), dz = goal.z() - from.z(), len = Math.hypot(dx, dz);
        int n = (int) Math.min(MAX_COLS, Math.floor(len));
        List<Column> prof = new ArrayList<>(n + 1);
        List<Vec3> at = new ArrayList<>(n + 1);
        int yRef = (int) Math.floor(from.y());
        scans++;
        for (int i = 0; i <= n; i++) {
            double[] xz = sample(from, dx, dz, len, i);
            double x = xz[0], z = xz[1];
            Column c = src.column((int) Math.floor(x), (int) Math.floor(z), yRef);
            if (c == null) break;
            // 坑壁：目标高出读窗、这一列读成实心墙时按 PIT_STEP 往上再读，墙顶（坑沿）进剖面（珍珠落点、垫到坑沿的台阶）。
            // 改前 10–25 格深的 TNT 坑从坑底只看得见 UP 格内，沿外全是 SOLID，落点 / 台阶都没有
            for (int up = PIT_STEP; c.state == State.SOLID && up <= PIT_REACH && goal.y() > yRef + PIT_STEP; up += PIT_STEP) {
                Column hi = src.column((int) Math.floor(x), (int) Math.floor(z), yRef + up);
                if (hi == null) break;
                if (hi.standable()) c = hi;
            }
            columns++;
            prof.add(c);
            at.add(new Vec3(Math.floor(x) + .5, c.standable() ? c.stand : yRef, Math.floor(z) + .5));
            // 参考高度只跟着走得下去的面（落差 ≤ fallSafe）：跳进沟 / 坑底后仍按沟沿的高度读后面的列，否则对岸是悬出来的台面（下面是空的）时
            // 从坑底往上只看 UP 格、读到的是台面底下的地面，岸和落点都丢了（11-21 ac_follow_wind_pearl_bank：9 格深的沟，落点落到对岸台面下的场地底）
            if (c.standable() && yRef - c.stand <= fallSafe) yRef = (int) c.stand;
        }
        List<Gap> gaps = new ArrayList<>();
        List<Landing> landings = new ArrayList<>();
        List<Edge> edges = new ArrayList<>();
        List<Ledge> ledges = new ArrayList<>();
        List<Web> webs = new ArrayList<>();
        int i = 0;
        while (i < prof.size()) {
            Column c = prof.get(i);
            if (c.web) webs.add(new Web(at.get(i)));
            // W3 I1
            if (i + 1 < prof.size() && c.standable() && prof.get(i + 1).state != State.SOLID) {
                Column d = prof.get(i + 1);
                double drop = d.standable() ? c.stand - d.stand : Double.POSITIVE_INFINITY;
                if (drop > fallSafe) {
                    edges.add(new Edge(at.get(i), drop, !c.water && !c.web));
                    // 沟：之后出现一列不低于这边 1 格以上的岸；中间碰到 SOLID 不算沟（W3 I1）
                    int j = i + 1;
                    double low = d.stand;
                    while (j < prof.size() && prof.get(j).state != State.SOLID && (!prof.get(j).standable() || prof.get(j).stand < c.stand - 1)) {
                        double s = prof.get(j).stand;
                        low = Double.isNaN(s) || Double.isNaN(low) ? Double.NaN : Math.min(low, s);
                        j++;
                    }
                    if (j < prof.size() && prof.get(j).standable()) {
                        gaps.add(new Gap(at.get(i), at.get(j), j - i - 1, Double.isNaN(low) ? Double.POSITIVE_INFINITY : c.stand - low));
                        landings.add(new Landing(at.get(j), j));
                    }
                } else if (-drop >= 2) {
                    ledges.add(new Ledge(at.get(i), at.get(i + 1), -drop));
                }
            }
            i++;
        }
        // 直线上最后一列可站的（离目标最近）也是落点
        for (int k = prof.size() - 1; k >= 1; k--) {
            if (!prof.get(k).standable()) continue;
            int kk = k;
            if (landings.stream().noneMatch(l -> l.index == kk)) landings.add(new Landing(at.get(k), k));
            break;
        }
        return new Affordances(from, goal, tick, List.copyOf(prof), List.copyOf(at), List.copyOf(gaps), List.copyOf(landings), List.copyOf(edges), List.copyOf(ledges), List.copyOf(webs));
    }

    /**
     * BILI1207 B2-a：剖面里和 want 同一格层、可站、没被 c.bodies 占的列中离 want 最近的一列（格中心、y = 站立高度）；没有为 null。
     * 只读这张共享表与快照里的实体位置
     */
    public Vec3 freeLanding(Vec3 want, RouteContext c) {
        Vec3 best = null;
        double bd = Double.POSITIVE_INFINITY, layer = Math.floor(want.y() + 0.01);
        for (int i = 0; i < profile.size(); i++) {
            Vec3 at = freeLanding(i, layer, c);
            if (at == null) continue;
            double d = at.sub(want).horizontalLength();
            if (d < bd) {
                bd = d;
                best = at;
            }
        }
        return best;
    }

    Vec3 freeLanding(int i, double layer, RouteContext c) {
        Column col = profile.get(i);
        if (!col.standable() || Math.floor(col.stand + 0.01) != layer) return null;
        Vec3 at = cells.get(i);
        return c.occupied(at, col.stand) ? null : at;
    }

    /** W3 R3 L2：从 from 往 goal 扫的剖面里第 1 列落在 cell 那一格（同 scan 的取样：沿直线 1 格一个点） */
    public static boolean firstColumn(Vec3 from, Vec3 goal, Vec3 cell) {
        double dx = goal.x() - from.x(), dz = goal.z() - from.z(), len = Math.hypot(dx, dz);
        if (len < 1) return false;
        double[] xz = sample(from, dx, dz, len, 1);
        return Math.floor(xz[0]) == Math.floor(cell.x()) && Math.floor(xz[1]) == Math.floor(cell.z());
    }

    /** 剖面第 i 列的取样点（xz） */
    private static double[] sample(Vec3 from, double dx, double dz, double len, int i) {
        double t = len < 1e-6 ? 0 : i / len;
        return new double[]{from.x() + dx * t, from.z() + dz * t};
    }

    @Override
    public String toString() {
        return empty() ? "aff[]" : "aff[cols=" + profile.size() + " gaps=" + gaps.size() + " land=" + landings.size() + " edges=" + edges.size()
                + " ledges=" + ledges.size() + " webs=" + webs.size() + "]";
    }
}
