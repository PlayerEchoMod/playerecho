package io.github.noncontextual.playerecho.brain.control.route.coarse;

import io.github.noncontextual.playerecho.brain.control.nav.BlockGrid;
import io.github.noncontextual.playerecho.brain.control.nav.Moves;
import io.github.noncontextual.playerecho.brain.control.nav.NavBudget;
import io.github.noncontextual.playerecho.brain.data.NavParams;
import io.github.noncontextual.playerecho.brain.control.nav.Path;
import io.github.noncontextual.playerecho.brain.control.nav.PathReuse;
import io.github.noncontextual.playerecho.brain.control.nav.PathSearch;
import io.github.noncontextual.playerecho.brain.control.route.RouteParams;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * 一名兵手上的粗路线（Navigator 用）。
 * 什么时候要粗路线只由 {@link #engage} 一处定（§2.5；W5-5a 起追击也走这里）：终点在细搜索盒够不着的地方，或沿细搜索走了 STALL_TICKS 还没离终点近 STALL_GAIN 格（半截路兜圈）。
 * 规划在算 / 被限额挡下 / 未评估期间细搜索照常去原终点，{@link #walkOnly} 为真（宿主据此不改地形，W5 r5）；路线到手后宿主比价（{@link #fresh} → {@link #verdict}），
 * 跟粗路线时每 tick {@link #steer} 把细搜索的目的地换成「兵所在那段主干路往后两段」的段尾路标；兵在最后一段时交回原目的地。
 * {@link #trunk} 让兵接上按军共享的细主干路（{@link CoarseTrunk}，§2.4）：每兵只搜脚下 → 主干路的一小段接驳，主干路本身一军一份。
 * 往某个路标的细搜索又失败 / 主干路那段搜不通 = 这一段粗边走不通：report 后重规划（§2.5 失败上交，不原地重试）。
 */
public final class CoarseLeg {
    public static boolean ON = true;
    public static final boolean TRUNK = true;
    /** 看门狗换终点、判过到不了的终点算同一个的范围（格） */
    static final int SLACK = 16;
    /** 细搜索够得着的水平距离：PathSearch 把终点夹到起点 ±SEGMENT 以内再外扩 marginXZ，终点在这之外细搜索只能给半截路 */
    static final int FINE_REACH = PathSearch.SEGMENT;
    /** W5 r4：在算的规划不因终点挪动作废；算完 / 跟路线时终点已挪出这么远才重起（= 细搜索够得着的距离，路线末段交回原终点由细搜索补） */
    static final int REGOAL = FINE_REACH;
    /** W5-5a：追击时粗层终点按目标所在 W × W 列量化（追同一目标的兵共用缓存条目） */
    static final int CHASE_Q = CoarseGrid.W;
    /** 看门狗：这么多 tick 里离终点（水平 + 高差）没近 STALL_GAIN 格就要粗路线 */
    static final int STALL_TICKS = 100;
    static final double STALL_GAIN = 4;
    /** 粗网格判到不了之后，同一终点这么多 tick 内不再要 */
    static final int RETRY = 100;
    /** 接主干路：离主干路最近一格水平多远以内才接（格）；接驳搜索最多展开几个节点（跨 tick 用自己的额度推进） */
    static final double JOIN_R = 8;
    static final int CONNECT_NODES = 600;

    private List<CoarseRoute.Waypoint> wps;
    private int idx, target = -1;
    private int gx, gy, gz;
    /** 这一 tick 调用方给的原目的地（steer 每 tick 记下，failed 用它，不用被换掉的路标） */
    private int rx, ry, rz;
    private boolean real;
    /** 统计（测试读）：规划成功、报告走不通、接上主干路的次数 */
    public int plans, reports, joins;

    /** 最近一次规划判到不了（NONE）的结果：reason / since 给 M0 的 unreachable(goal, reason, since)；规划成功后清空 */
    public CoarseRoute.Plan unreachable;
    private int noneAt = Integer.MIN_VALUE, nx, nz;

    /** 看门狗：盯着的终点、到目前最近的距离、从哪一 tick 起没再近 */
    private int wx, wz, watchSince = Integer.MIN_VALUE;
    private double watchBest;

    /** 路线上兵前面剩下的路标（含终点所在的带）：选路层可以取其中任一个或最终目标作候选终点（§2.7 修订） */
    public List<CoarseRoute.Waypoint> ahead() {
        return wps == null ? List.of() : wps.subList(idx, wps.size());
    }

    private record Pending(CoarseRoute route, Object army, long start, long goal) {}

    /** 在算的粗规划（PENDING / QUEUED / UNEVALUATED 时留着，steer 每 tick 推进；起终点节点锚一次，不每 tick 重读） */
    private Pending pending;
    /** 刚到手、宿主还没比价的路线 */
    private boolean fresh;
    /** 兵比价后拒掉的终点（终点所在盒的整盒节点 → 到期 tick，TTL = RouteParams.COARSE_REJECT_TTL） */
    private final Long2IntOpenHashMap rejected = new Long2IntOpenHashMap();
    /** 统计（测试读）：比价选挖的次数（粗层放弃的次数只记在 CoarseRoute.giveUps） */
    public int digs;

    /** 粗规划还没出确定结果（在算、被限额挡下或未评估）：细搜索照常去原终点 */
    public boolean pending() {
        return wps == null && pending != null;
    }

    /** W5 r5「只走路」：粗层在算 / 被限额挡下 / 未评估时宿主对这名兵不改地形（editOk 与 stuckDig 同一个条件）；有确定结果（有路、NONE、GIVE_UP、比价选挖）后为假 */
    public boolean walkOnly() {
        return pending();
    }

    /** 收规划结果：READY 换上路线（等宿主比价）；NONE 记下到不了、放掉；GIVE_UP 放掉（恢复现行回退链）；其余留着。返回新路线或 null */
    private List<CoarseRoute.Waypoint> adopt(CoarseRoute.Plan p, int now) {
        switch (p.status()) {
            case PENDING, QUEUED, UNEVALUATED -> {
                return null;
            }
            case NONE -> {
                pending = null;
                unreachable = p;
                noneAt = now;
                nx = gx;
                nz = gz;
                return null;
            }
            case GIVE_UP -> {
                pending = null;
                noneAt = now;
                nx = gx;
                nz = gz;
                return null;
            }
            default -> {}
        }
        pending = null;
        if (p.waypoints().size() < 2) return null;
        // 算完时终点已挪出 REGOAL：这条路线按旧终点，重起
        if (Math.hypot(rx - gx, rz - gz) > REGOAL || Math.abs(ry - gy) > REGOAL) return null;
        unreachable = null;
        wps = p.waypoints();
        idx = 0;
        target = -1;
        fresh = true;
        plans++;
        return wps;
    }

    /** 刚到手、等宿主比价的路线（宿主读 {@link #walkCost} 与 {@link #goalX()} 等，调 {@link #verdict}） */
    public boolean fresh() {
        return fresh && wps != null;
    }

    /** 路线上兵前面剩下这段的步行 tick（从兵所在路标起算，路标存累计 g） */
    public double walkCost() {
        return wps == null ? Double.POSITIVE_INFINITY : wps.get(wps.size() - 1).g() - wps.get(idx).g();
    }

    /** 这条路线的终点（粗层锚定前的原终点，追击时已量化） */
    public int goalX() { return gx; }
    public int goalY() { return gy; }
    public int goalZ() { return gz; }

    /** 宿主比价的结果：dig = 不跟粗路线（交细搜索去挖），这名兵对此刻的终点（所在盒）COARSE_REJECT_TTL tick 内不再要粗路线 */
    public void verdict(boolean dig, int now) {
        fresh = false;
        if (!dig) return;
        digs++;
        rejected.values().removeIf(u -> u <= now);
        rejected.put(goalKey(rx, ry, rz), now + RouteParams.COARSE_REJECT_TTL);
        clear();
    }

    private static long goalKey(int x, int y, int z) {
        return CoarseGrid.node(CoarseGrid.floorDiv(x, CoarseGrid.W), CoarseGrid.floorDiv(y, CoarseGrid.H), CoarseGrid.floorDiv(z, CoarseGrid.W), 0);
    }

    public boolean active() {
        return wps != null;
    }

    public void clear() {
        wps = null;
        target = -1;
        pending = null;
        fresh = false;
        conn = null;
    }

    /**
     * 要不要粗路线（唯一的接入规则，§2.5）：终点在细搜索够不着的地方（水平任一轴 > FINE_REACH），
     * 或终点在够得着的地方但 STALL_TICKS 内离终点没近 STALL_GAIN 格（细搜索的半截路在兜圈，city_route_compare_1120 发现 3）。
     * 同一终点刚判过到不了 / 粗层放弃的 RETRY tick 内、比价拒掉的 COARSE_REJECT_TTL tick 内不要。每 tick 只做几次减法与一次查表
     */
    boolean engage(int sx, int sy, int sz, int x, int y, int z, int now) {
        if (now - noneAt < RETRY && Math.hypot(x - nx, z - nz) <= SLACK) return false;
        if (!rejected.isEmpty() && rejected.getOrDefault(goalKey(x, y, z), Integer.MIN_VALUE) > now) return false;
        double d = Math.hypot(x - sx, z - sz) + Math.abs(y - sy);
        if (watchSince == Integer.MIN_VALUE || Math.hypot(x - wx, z - wz) > SLACK || d < watchBest - STALL_GAIN) {
            wx = x;
            wz = z;
            watchBest = d;
            watchSince = now;
        }
        if (Math.max(Math.abs(x - sx), Math.abs(z - sz)) > FINE_REACH) return true;
        return d > 3 && now - watchSince >= STALL_TICKS;
    }

    /** 最近一次要路线是不是追击（主干路那段搜不通、重新要路线时沿用） */
    private boolean chase;

    private void start(CoarseRoute route, Object army, boolean chase, int sx, int sy, int sz, int x, int y, int z, BlockGrid src, int now) {
        this.chase = chase;
        if (chase) {
            x = Math.floorDiv(x, CHASE_Q) * CHASE_Q + CHASE_Q / 2;
            z = Math.floorDiv(z, CHASE_Q) * CHASE_Q + CHASE_Q / 2;
        }
        gx = x; gy = y; gz = z;
        fresh = false;
        pending = new Pending(route, army, route.anchorAt(src, sx, sy, sz), route.anchorAt(src, x, y, z));
        watchSince = Integer.MIN_VALUE;
        poll(sx, sy, sz, src, now);
    }

    private void poll(int sx, int sy, int sz, BlockGrid src, int now) {
        Pending q = pending;
        if (q.start >= 0 && !q.route.nodeValid(src, q.start) || q.goal >= 0 && !q.route.nodeValid(src, q.goal)) {
            q = pending = new Pending(q.route, q.army, q.route.anchorAt(src, sx, sy, sz), q.route.anchorAt(src, gx, gy, gz));
        }
        adopt(q.route.plan(q.army, q.start, q.goal, sx, sy, sz, gx, gz, src, now), now);
    }

    /** 测试 / 无路由用：只按已有路线换目的地，不新要路线 */
    public int[] steer(int sx, int sy, int sz, int x, int y, int z) {
        return steer(sx, sy, sz, x, y, z, null, null, false, null, 0);
    }

    /**
     * 每 tick 起搜索前调：返回细搜索该去的格 {x, y, z}；null = 照原目的地。(sx, sy, sz) 是兵脚下，(x, y, z) 是原目的地，chase = 追击（终点量化）。
     * route 不为空时按 {@link #engage} 新要路线；src / now 推进在算的粗规划，在算期间返回 null（细搜索照常去原终点，只走路由宿主按 {@link #walkOnly} 定）。
     * 在算的规划不因终点挪动作废；跟着的路线在终点挪出 REGOAL 时作废
     */
    public int[] steer(int sx, int sy, int sz, int x, int y, int z, CoarseRoute route, Object army, boolean chase, BlockGrid src, int now) {
        rx = x; ry = y; rz = z;
        real = true;
        if (wps == null && pending == null && route != null && src != null && engage(sx, sy, sz, x, y, z, now)) start(route, army, chase, sx, sy, sz, x, y, z, src, now);
        else if (wps == null && pending != null) {
            if (src == null) return null;
            poll(sx, sy, sz, src, now);
        }
        if (wps == null) return null;
        if (Math.hypot(x - gx, z - gz) > REGOAL || Math.abs(y - gy) > REGOAL) {
            clear();
            return null;
        }
        return target(sx, sy, sz);
    }

    /** 路线上离兵最近的路标（只往前找几个，不回头）；目的地 = 它所在段往后第二段的段首（没有就是路线终点）；兵在最后一段时 null */
    private int[] target(int sx, int sy, int sz) {
        int n = wps.size(), near = idx;
        double bd = Double.MAX_VALUE;
        for (int i = idx; i < Math.min(n, idx + 12); i++) {
            CoarseRoute.Waypoint w = wps.get(i);
            double d = Math.hypot(w.x() - sx, w.z() - sz) + Math.abs(w.y() - sy);
            if (d < bd) { bd = d; near = i; }
        }
        idx = near;
        int s0 = wps.get(near).seg();
        if (s0 == wps.get(n - 1).seg()) {
            target = n - 1;
            return null;
        }
        int j = near;
        while (j + 1 < n && wps.get(j).seg() < s0 + 2) j++;
        target = j;
        CoarseRoute.Waypoint w = wps.get(j);
        return new int[]{w.x(), w.y(), w.z()};
    }

    /**
     * 细搜索（只走路、不跳下的那一轮及其放宽）往路标的搜索失败之后调：这一段报告走不通、重新要路线；
     * 返回细搜索该改去的路标 {x, y, z}（缓存里另有一条路线可接）；null = 在算（看 {@link #pending}）、粗网格也没路或手上本没有路线
     */
    public int[] failed(CoarseRoute route, Object army, int sx, int sy, int sz, BlockGrid src, int now) {
        if (!real || wps == null) return null;
        // 只记兵所在这一段（到段尾路标）：目的地在两段之外，整串都记会把绕路也要经过的边一起封掉
        int end = idx;
        while (end + 1 < wps.size() && wps.get(end + 1).seg() == wps.get(idx).seg()) end++;
        reportSpan(route, army, Math.max(1, idx), Math.min(Math.max(idx, target), end + 1), now);
        clear();
        start(route, army, chase, sx, sy, sz, rx, ry, rz, src, now);
        return wps == null ? null : target(sx, sy, sz);
    }

    /** 路标 from..to 之间每一段粗边记成走不通（卡在哪一段说不清） */
    private void reportSpan(CoarseRoute route, Object army, int from, int to, int now) {
        for (int i = Math.max(1, from); i <= Math.min(to, wps.size() - 1); i++)
            route.report(army, new CoarseRoute.Segment(wps.get(i - 1).node(), wps.get(i).node()), CoarseRoute.Outcome.FAILED, now);
        reports++;
    }

    // ---------------- 主干路（§2.4） ----------------

    /** 接主干路的结果：path = 接驳 + 主干路（可直接采用）；path 为 null = 主干路或接驳在算，这一 tick 不起自己的搜索 */
    public record Join(Path path) {
        static final Join WAIT = new Join(null);
    }

    /** 在跑的接驳搜索与它要接的主干路 */
    private PathSearch conn;
    private Path connT;
    private int connK, connSeg = -1;

    /**
     * 兵要起新搜索时先调：手上有路线、不在最后一段时，取兵所在段与下一段的主干路（没备好就用这名兵本 tick 的额度推进，备好了顺手推进再下一段），
     * 按兵的道（style.lane）侧移后，从兵脚下搜一小段接上离兵最近的主干路格。返回 null = 不适用（照常起搜索）。
     * 每兵只在要起搜索时调（采用一次走 TRUNK_LEN 格左右），不每 tick 调
     */
    public Join trunk(CoarseRoute route, Object army, BlockGrid g, NavParams p, UUID owner, Moves.Style style, int sx, int sy, int sz, double px, double pz, int now) {
        if (wps == null || target < 0) return null;
        int n = wps.size(), s0 = wps.get(idx).seg(), last = wps.get(n - 1).seg();
        if (s0 == last) return null;
        int budget = NavBudget.grant(owner, p), used = 0;
        if (conn != null && connSeg == s0) return connect(budget, 0, owner);
        conn = null;
        List<Path> parts = new ArrayList<>(2);
        boolean all = true;
        for (int s = s0; s <= Math.min(last, s0 + 2); s++) {
            List<CoarseRoute.Waypoint> span = span(s);
            if (span == null) break;
            CoarseTrunk.Got got = route.trunk.get(army, span, g, p, Math.max(0, budget - used));
            used += got.used();
            if (got.status() == CoarseTrunk.Status.FAILED) {
                NavBudget.spend(owner, used);
                int a = wps.indexOf(span.get(0)), b = wps.indexOf(span.get(span.size() - 1));
                reportSpan(route, army, a + 1, b, now);
                clear();
                start(route, army, chase, sx, sy, sz, rx, ry, rz, g, now);
                return Join.WAIT;
            }
            // 第三段只是提前推进（下一个兵走到时已备好），不拼进这次的路
            if (s == s0 + 2) break;
            if (got.status() != CoarseTrunk.Status.READY) {
                all = false;
                break;
            }
            parts.add(got.path());
        }
        if (parts.isEmpty()) {
            NavBudget.spend(owner, used);
            return Join.WAIT;
        }
        // 两段都备好且第二段的段尾就是 steer 给的目的地：完整；否则半截（走到头再接下一段）
        Path t = CoarseTrunk.offset(g, CoarseTrunk.concat(parts, all && parts.size() == 2), lane(style));
        int k = PathReuse.nearestAhead(t, 0, t.size() - 1, px, pz, sy, JOIN_R);
        if (k < 0) {
            NavBudget.spend(owner, used);
            return null;
        }
        Path.Step at = t.get(k);
        if (at.x() == sx && at.y() == sy && at.z() == sz) {
            NavBudget.spend(owner, used);
            joins++;
            return new Join(PathReuse.splice(new Path(List.of(new Path.Step(sx, sy, sz, Moves.Kind.START, null)), true), t, k));
        }
        conn = new PathSearch(g, p, sx, sy, sz, new PathSearch.Goal(at.x(), at.y(), at.z(), 0), false, style);
        connT = t;
        connK = k;
        connSeg = s0;
        return connect(budget, used, owner);
    }

    /** 推进接驳搜索（这名兵本 tick 余下的额度）：接上了返回拼好的路，没搜完 WAIT，搜不到 null */
    private Join connect(int budget, int used, UUID owner) {
        int left = Math.max(0, budget - used);
        int c = conn.step(Math.min(left, CONNECT_NODES - conn.expanded()));
        used += c;
        NavBudget.spend(owner, used);
        PathSearch.Status st = conn.status();
        if (st == PathSearch.Status.RUNNING && conn.expanded() < CONNECT_NODES) return Join.WAIT;
        Path head = conn.path();
        Path into = connT;
        int k = connK;
        conn = null;
        connT = null;
        if (st != PathSearch.Status.FOUND || !head.complete()) return null;
        joins++;
        return new Join(PathReuse.splice(head, into, k));
    }

    /** 段 s：段内各路标加下一段的段首（最后一段到路线终点）；兵手上的路标里没有这段的段首返回 null */
    private List<CoarseRoute.Waypoint> span(int s) {
        int a = -1, b = -1;
        for (int i = 0; i < wps.size(); i++) {
            int si = wps.get(i).seg();
            if (si == s && a < 0) a = i;
            if (si > s) {
                b = i;
                break;
            }
        }
        if (a < 0) return null;
        if (b < 0) b = wps.size() - 1;
        return a == b ? null : wps.subList(a, b + 1);
    }

    /** 每兵固定的道：style.lane()（−1…1，种子定）分三道；没有路线噪声的兵走中间 */
    static int lane(Moves.Style style) {
        double l = style.lane();
        return l > 1.0 / 3 ? 1 : l < -1.0 / 3 ? -1 : 0;
    }
}
