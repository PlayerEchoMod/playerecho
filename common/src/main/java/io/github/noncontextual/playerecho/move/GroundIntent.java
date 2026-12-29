package io.github.noncontextual.playerecho.move;

import io.github.noncontextual.playerecho.brain.control.nav.Moves;
import io.github.noncontextual.playerecho.brain.control.nav.Path;
import io.github.noncontextual.playerecho.brain.control.nav.PathSearch;
import io.github.noncontextual.playerecho.brain.control.nav.Swim;
import io.github.noncontextual.playerecho.brain.control.route.Candidate;
import io.github.noncontextual.playerecho.brain.control.route.Features;
import io.github.noncontextual.playerecho.brain.control.route.MeansFamily;
import io.github.noncontextual.playerecho.brain.control.route.MeansKind;
import io.github.noncontextual.playerecho.brain.control.route.MoveIntent;
import io.github.noncontextual.playerecho.brain.control.route.Primitives;
import io.github.noncontextual.playerecho.brain.control.route.RouteContext;
import io.github.noncontextual.playerecho.brain.control.route.RouteScorer;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import java.util.EnumMap;
import java.util.List;

/**
 * O11 M0 接管地面决策（第 1 阶段，o11_decision_registry §1）：Navigator 的地面决策点（挖 / 绕比价、往上比价、直走卡住、没路）把候选交给每兵一个
 * {@link MoveIntent}，由它选 / 守（SWITCH_DU）/ 记失败（TTL）/ 报到不了。宿主侧只做 Path / Goal 与候选的换算；候选的 T 用搜索自己的代价（tick），
 * 与原先的比较同一口径。族偏移本阶段全 0（行为只由 T 与 M0 的门槛定，拟合权重是阶段 D）。
 */
public final class GroundIntent {
    /** 族偏移全 0：比价只看 T（与被取代的 cost 比较同口径） */
    static final RouteScorer.Offsets ZERO = new RouteScorer.Offsets(new EnumMap<>(MeansFamily.class));
    /** 候选说明：挖 / 绕比价、往上比价、直走、采纳的路（失败记忆按说明分开，一处比输不挡另一处） */
    static final String CMP = "cmp", CMP_WALK = "cmp-walk", UP = "up", UP_WALK = "up-walk", DIRECT = "direct", PATH = "path";

    /**
     * 比价输家的失败记忆存活 tick（挖 / 绕、往上两处）：100 = 原 CMP_QUIET。11-20 对照按 MoveIntent.FAIL_TTL（200）跑时 d1 stair3_a
     * 在整套里两次侧落（单跑不复现，原因未定）；第 1 阶段先守原口径，拟合阶段再定
     */
    static final int COMPARE_TTL = 100;

    private static final org.slf4j.Logger LOG = io.github.noncontextual.playerecho.brain.core.ModLog.LOG;

    static {
        // 对上的唯一出口（§2.7 M0）：本阶段只记日志；需要层接下去做什么是后一步
        MoveIntent.subscribe((who, goal, reason, since) -> LOG.info("[m0] unreachable who={} goal={} reason={} since={}", who, goal, reason, since));
    }

    /** debug 类别 m0（-Dplayerecho.debug=m0）：每次比价裁决 / 直走卡住 / 到不了记一行 [m0]（对照测试读；生产不开） */
    public static final boolean TRACE = io.github.noncontextual.playerecho.brain.core.DebugCat.M0.on;

    final MoveIntent intent = new MoveIntent(this, MoveIntent.Source.GROUND);
    private String who = "?";
    /** I3：宿主每 tick 给的执行层快照（不可变；只转发进决策事件） */
    MoveIntent.Lift lift = MoveIntent.Lift.NONE;
    /** 最近一次「没路」写进 PlanState.giveUpUntil 的到期 tick（认得这次等待是 M0 的到不了） */
    int holdUntil = Integer.MIN_VALUE;

    /** 第一次 moveTo 时补上兵名（unreachable 事件与 [m0] 行的 who = 这个对象，打印成兵名） */
    void begin(String who, int target) {
        this.who = who;
        if (target != chasing) adopted = null;
        chasing = target;
    }

    @Override
    public String toString() {
        return who;
    }

    private void trace(String point, MoveIntent.Decision d, String outcome) {
        if (TRACE) LOG.info("[m0] who={} point={} act={} uCur={} uBest={} -> {}", who, point, d == null ? "-" : d.act(), d == null ? "-" : fmt(d.uCurrent()),
                d == null ? "-" : fmt(d.uBest()), outcome);
    }

    private static String fmt(double v) {
        return Double.isFinite(v) ? String.format(java.util.Locale.ROOT, "%.0f", v) : "-";
    }

    static Vec3 vec(PathSearch.Goal g) {
        return new Vec3(g.x() + 0.5, g.y(), g.z() + 0.5);
    }

    static Vec3 vec(net.minecraft.world.phys.Vec3 v) {
        return new Vec3(v.x, v.y, v.z);
    }

    static Candidate cand(MeansKind k, PathSearch.Goal g, String detail, double t) {
        return Candidate.of(k, g == null ? null : vec(g), detail, 0).with(new Features(t, 0, 0, 0));
    }

    /** 路的手段：有放 / 垫 = 搭，只挖 = 挖，其余走 */
    public static MeansKind kindOf(Path path) {
        return kindOf(RouteInputs.editPlan(path, 0));
    }

    private static MeansKind kindOf(RouteContext.EditPlan ep) {
        return ep.bridged() + ep.pillared() > 0 ? MeansKind.EDIT_PATH : ep.mined() > 0 ? MeansKind.DIG : MeansKind.WALK;
    }

    /** 改地形搜索的结果作候选：路里没有改地形步骤时仍按 fallback 记（它是那条搜索的结果，不与走路候选同键） */
    private static MeansKind editKind(Path path, MeansKind fallback) {
        MeansKind k = kindOf(path);
        return k == MeansKind.WALK ? fallback : k;
    }

    // ---------------------------------------------------------------- #20 / #6 挖 / 绕比价

    /** 走路的完整路（代价 walkCost）与挖直线估价 est：值不值得起改地形搜索去精确比（同一处比输过 = 失败记忆，TTL 内不比） */
    boolean digWorth(PathSearch.Goal goal, double walkCost, double est, int now) {
        Candidate walk = cand(MeansKind.WALK, goal, CMP_WALK, walkCost), dig = cand(MeansKind.DIG, goal, CMP, est);
        return intent.prefer(List.of(walk, dig), ZERO, now) == dig;
    }

    boolean digQuiet(PathSearch.Goal goal, double slack, int now) {
        return intent.failedNear(null, CMP, vec(goal), slack, now);
    }

    /** 比价的改地形搜索跑完：true = 用改地形的路。输了（不完整 / 不够便宜）进失败记忆 */
    boolean digVerdict(PathSearch walk, PathSearch edit, Path result, int now) {
        Candidate w = cand(MeansKind.WALK, walk.goal(), CMP_WALK, walk.cost());
        Candidate e = cand(editKind(result, MeansKind.DIG), edit.goal(), CMP, result.complete() ? edit.cost() : Double.POSITIVE_INFINITY);
        MoveIntent.Decision d = intent.decide(vec(edit.goal()), List.of(w, e), ZERO, 2, null, now, lift);
        boolean useEdit = d.plan() != null && d.plan().chosen().detail().equals(CMP);
        if (!useEdit) intent.reject(e, "digCompare:lost", now, COMPARE_TTL);
        trace("digCompare", d, useEdit ? "edit" : "walk");
        return useEdit;
    }

    // ---------------------------------------------------------------- #23 往上比价

    /** 同一个往上去的目的地刚比过（任一方输）：TTL 内不再比 */
    boolean upQuiet(PathSearch.Goal goal, int now) {
        return intent.failedNear(null, UP, vec(goal), Navigator.CLIMB_GOAL_SLACK, now) || intent.failedNear(null, UP_WALK, vec(goal), Navigator.CLIMB_GOAL_SLACK, now);
    }

    /** 刚比过、走路赢了的同一个往上去的目的地：先跑只走路的搜索 */
    boolean upWalkWon(PathSearch.Goal goal, int now) {
        return intent.failedNear(null, UP, vec(goal), Navigator.CLIMB_GOAL_SLACK, now);
    }

    /** 往上比价的只走路搜索跑完：true = 走路。输家进失败记忆（同一处 TTL 内不再比） */
    boolean upVerdict(PathSearch edit, Path editPath, PathSearch walk, Path result, int now) {
        Candidate e = cand(editKind(editPath, MeansKind.EDIT_PATH), edit.goal(), UP, edit.cost());
        Candidate w = cand(MeansKind.WALK, walk.goal(), UP_WALK, result.complete() ? walk.cost() : Double.POSITIVE_INFINITY);
        MoveIntent.Decision d = intent.decide(vec(edit.goal()), List.of(e, w), ZERO, 2, null, now, lift);
        boolean useWalk = d.plan() != null && d.plan().chosen().detail().equals(UP_WALK);
        intent.reject(useWalk ? e : w, "upCompare:lost", now, COMPARE_TTL);
        trace("upCompare", d, useWalk ? "walk" : "edit");
        return useWalk;
    }

    // ---------------------------------------------------------------- #2 直走

    /** 直走卡住：直走这条候选 ttl tick 内不再出（取代 noDirectUntil） */
    void directStuck(int now, int ttl) {
        intent.reject(cand(MeansKind.WALK, null, DIRECT, 0), "directStuck", now, ttl);
        trace("directStuck", null, "ttl=" + ttl);
    }

    boolean directBlocked(int now) {
        return intent.failedNear(MeansKind.WALK, DIRECT, null, 0, now);
    }

    // ---------------------------------------------------------------- 采纳、到达、#26 没路

    // ROUTEREACH1228 / GROUNDROUTE1228
    private int chasing = -1;
    private Path adopted;
    private final Primitives.PathTimes times = new Primitives.PathTimes();
    private double[] elapsed;
    double swimTicks = Primitives.SWIM;

    Swim.Caps swim(Swim.Caps caps) {
        swimTicks = caps == null ? Moves.SWIM : caps.ticksPerBlock();
        return caps;
    }

    static void priceGround(Navigator nav, RouteContext c, double tail, int now) {
        if (nav.bridging(now)) c.noRoad = true;
        if (nav.following() && !nav.replan()) nav.m0.price(nav.follow.path(), nav.follow.index(), c, tail);
    }

    public static double chaseTicks(Navigator nav, int target, Vec3 from, Vec3 foe, long tick) {
        if (!nav.following() || nav.replan() || tick - nav.plan.tickNow > 1) return Double.NaN;
        return nav.m0.remaining(nav.follow.path(), nav.follow.index(), target, from, foe);
    }

    void commit(Path path, PathSearch.Goal goal, int now) {
        adopted = path;
        if (path == null || path.size() == 0) return;
        boolean pursuit = chasing >= 0 && path.complete();
        if (pursuit && (elapsed == null || elapsed.length < path.size())) elapsed = new double[path.size()];
        double ticks = times.measure(path, swimTicks, pursuit ? elapsed : null);
        if (goal == null) return;
        var kind = kindOf(times.remaining(0, 0, swimTicks, 0, null));
        intent.commit(cand(kind, goal, PATH, ticks), vec(goal), now);
    }

    private static double walked(Path path, int index, Vec3 from) {
        var here = path.get(index);
        var next = path.get(index + 1);
        if (next.kind() != Moves.Kind.WALK || next.y() > here.y()) return 0;
        double dx = next.x() - here.x(), dz = next.z() - here.z();
        double length = Math.hypot(dx, dz);
        if (length == 0) return 0;
        double distance = ((from.x() - here.x() - .5) * dx + (from.z() - here.z() - .5) * dz) / length;
        return Math.clamp(distance, 0, length);
    }

    void price(Path path, int index, RouteContext c, double tail) {
        if (adopted == null || adopted != path || index >= path.size() - 1) return;
        var plan = times.remaining(index, walked(path, index, c.from), swimTicks, tail, c);
        switch (kindOf(plan)) {
            case EDIT_PATH -> {
                c.noRoad = true;
                c.edit = plan;
            }
            case DIG -> {
                c.noRoad = true;
                c.digTicks = plan.walkTicks() + Primitives.edits(0, 0, plan.mined(), c);
            }
            default -> c.walkTicks = plan.walkTicks();
        }
    }

    double remaining(Path path, int index, int target, Vec3 from, Vec3 foe) {
        if (adopted == null || adopted != path || !path.complete() || chasing < 0 || chasing != target || index >= path.size() - 1
                || intent.plan() == null || !MoveIntent.sameGoal(intent.plan().goal(), foe)) return Double.NaN;
        var end = path.last();
        double ticks = elapsed[path.size() - 1] - elapsed[index] - walked(path, index, from) * Primitives.SPRINT;
        return ticks + Primitives.walk(new Vec3(end.x() + .5, end.y(), end.z() + .5), foe, null);
    }

    void arrived(int now) {
        intent.arrived(now);
    }

    /** 地面回退链走完没路：dest 记成到不了并上报；之后 TTL 内对同一 dest 不原地重试 */
    public void unreachable(net.minecraft.world.phys.Vec3 dest, int now) {
        trace("noPath", intent.unreachable(vec(dest), "NO_PATH", now), "hold=" + holdTicks());
    }

    public boolean holding(net.minecraft.world.phys.Vec3 dest, int now) {
        return dest != null && intent.holding(vec(dest), now);
    }

    void release() {
        intent.release();
    }

    /** 到不了的这一次还要等多少 tick（Navigator 写进 giveUpUntil，别的读者照旧看 giveUpUntil） */
    static int holdTicks() {
        return MoveIntent.FAIL_TTL;
    }
}
