package io.github.noncontextual.playerecho.brain.core;

import java.util.List;

/**
 * W3 I7：一条排好的航线（FlightRoutes 出，执行层读）。points = 起点 + 路点（含落点）；每段 i（points[i] → points[i + 1]）带排航线时算好的净空：
 * lateral = 身体离这段中线水平最多偏几格仍不碰东西，below = 最多比中线低几格，above = 最多比中线高几格（这段整条在地形高度之上时为 ∞）。
 * 执行时只比 {@link #fact}，不读世界。常数（最大半宽、有效期）在 RouteParams，由排航线的一方填进来。
 */
public record FlightPlan(List<Vec3> points, List<Clearance> clearance, long planned, long validUntil, List<double[]> floors) {
    public record Clearance(double lateral, double below, double above) {
        /** 只验过中线（排航线时的站立体检查：水平比滑翔体宽 0.3，上方 1.3）：不知道更宽的地方 */
        public static final Clearance CENTRE = new Clearance(0.3, 0, 1.3);
    }

    /** W3 I7 */
    public enum Fact { INSIDE, OFF_CORRIDOR, EXPIRED }

    public FlightPlan {
        points = List.copyOf(points);
        clearance = List.copyOf(clearance);
        floors = List.copyOf(floors);
        if (points.size() < 2 || clearance.size() != points.size() - 1) throw new IllegalArgumentException("points " + points.size() + " clearance " + clearance.size());
        if (!floors.isEmpty() && floors.size() != clearance.size()) throw new IllegalArgumentException("floors " + floors.size());
    }

    public FlightPlan(List<Vec3> points, List<Clearance> clearance, long planned, long validUntil) {
        this(points, clearance, planned, validUntil, List.of());
    }

    /** 路点（不含起点），即 FlightRoutes 返回的航线 */
    public List<Vec3> route() {
        return points.subList(1, points.size());
    }

    /** 离航线（三维）最近的一段与偏离：{段号, 水平偏离, 竖直偏离（正 = 高于中线）}；竖直偏离按水平投影点处的中线高度 */
    public double[] deviation(Vec3 at) {
        double best = Double.POSITIVE_INFINITY, seg = 0, side = 0, up = 0;
        for (int i = 0; i + 1 < points.size(); i++) {
            double[] d = offset(points.get(i), points.get(i + 1), at);
            double r = Math.hypot(d[0], d[1]);
            if (r < best) { best = r; seg = i; side = d[0]; up = d[1]; }
        }
        return new double[]{seg, side, up};
    }

    /** W3 I7 偏离事实：过了有效期 = EXPIRED；在最近那一段的净空走廊外 = OFF_CORRIDOR；交 M0（shouldCancel），重选由选路做 */
    public Fact fact(Vec3 at, long tick) {
        if (tick > validUntil) return Fact.EXPIRED;
        return contains((int) deviation(at)[0], at) ? Fact.INSIDE : Fact.OFF_CORRIDOR;
    }

    /**
     * W3 R3 L3：值得从当前位置重排的偏离：过期，或出了一段真有走廊的段（只验过中线的段 {@link Clearance#CENTRE} 偏出中线不算新消息：
     * 屋檐下 / 地形高度之下本来就只有中线担保，重排出来的还是这样）
     */
    public boolean replanWorthy(Vec3 at, long tick) {
        if (tick > validUntil) return true;
        int seg = (int) deviation(at)[0];
        return clearance.get(seg) != Clearance.CENTRE && !contains(seg, at);
    }

    /** W3-8：at 在第 seg 段（points[seg] → points[seg + 1]）的净空走廊里（不看有效期）；越界的段号 = 不在 */
    public boolean contains(int seg, Vec3 at) {
        if (seg < 0 || seg + 1 >= points.size()) return false;
        double[] d = offset(points.get(seg), points.get(seg + 1), at);
        Clearance c = clearance.get(seg);
        return d[0] <= c.lateral() && -d[1] <= c.below() && d[1] <= c.above();
    }

    /**
     * W3 R3 L3：段内 at 的水平投影处走廊里的最高地面（排航线时每 1 格取样的高度图顶，取相邻两个样点的较高者）；没有剖面 = +∞（不担保）。
     * floors[seg][k] = 第 k 个样点（段内均分）周围走廊里低于中线的最高地面，没有为 −∞
     */
    public double floorAt(int seg, Vec3 at) {
        if (floors.isEmpty() || seg < 0 || seg >= floors.size()) return Double.POSITIVE_INFINITY;
        double[] f = floors.get(seg);
        Vec3 a = points.get(seg), b = points.get(seg + 1);
        double dx = b.x() - a.x(), dz = b.z() - a.z(), len2 = dx * dx + dz * dz;
        double t = len2 < 1e-9 ? 0 : Math.max(0, Math.min(1, ((at.x() - a.x()) * dx + (at.z() - a.z()) * dz) / len2));
        int n = f.length - 1, k = (int) Math.floor(t * n);
        return n <= 0 ? f[0] : Math.max(f[k], f[Math.min(n, k + 1)]);
    }

    /**
     * W3 R3 L3：从 from 直线滑到 to（每格取样），每个样点都在最近一段的水平走廊里、脚高出那里的地面剖面 margin 以上（余量到落点线性收到 0：落点本身在地上）。
     * 排航线只验过路点之间的直线，这里给执行层问「提前从这里直接滑向落点」走不走得通，不读世界
     */
    public boolean glideClear(Vec3 from, Vec3 to, double margin) {
        if (floors.isEmpty()) return false;
        int n = Math.max(1, (int) Math.ceil(to.sub(from).length()));
        for (int k = 0; k < n; k++) {
            Vec3 at = from.add(to.sub(from).scale((double) k / n));
            double[] d = deviation(at);
            int seg = (int) d[0];
            if (d[1] > clearance.get(seg).lateral() || at.y() < floorAt(seg, at) + margin * (1 - (double) k / n)) return false;
        }
        return true;
    }

    /** 一段的 {水平偏离, 竖直偏离（正 = 高于中线）}：水平按投影（夹在段内），竖直按投影点处的中线高度；竖直段按高度投影 */
    private static double[] offset(Vec3 a, Vec3 b, Vec3 at) {
        double dx = b.x() - a.x(), dz = b.z() - a.z(), len2 = dx * dx + dz * dz;
        double t = len2 < 1e-9 ? 0 : Math.max(0, Math.min(1, ((at.x() - a.x()) * dx + (at.z() - a.z()) * dz) / len2));
        double px = a.x() + dx * t, pz = a.z() + dz * t, py = a.y() + (b.y() - a.y()) * t;
        if (len2 < 1e-9) py = Math.max(Math.min(a.y(), b.y()), Math.min(Math.max(a.y(), b.y()), at.y()));
        return new double[]{Math.hypot(at.x() - px, at.z() - pz), at.y() - py};
    }
}
