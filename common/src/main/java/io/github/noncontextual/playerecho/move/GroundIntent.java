package io.github.noncontextual.playerecho.move;

import io.github.noncontextual.playerecho.brain.control.nav.Path;
import io.github.noncontextual.playerecho.brain.control.nav.PathSearch;
import io.github.noncontextual.playerecho.brain.control.route.Candidate;
import io.github.noncontextual.playerecho.brain.control.route.Features;
import io.github.noncontextual.playerecho.brain.control.route.MeansFamily;
import io.github.noncontextual.playerecho.brain.control.route.MeansKind;
import io.github.noncontextual.playerecho.brain.control.route.MoveIntent;
import io.github.noncontextual.playerecho.brain.control.route.Primitives;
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
    void name(String who) {
        this.who = who;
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
        var ep = RouteInputs.editPlan(path, Primitives.walkTicks(path, 0));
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

    /** 采纳一条路 = M0 的当前计划（T 只出自 Primitives.pathTime） */
    void commit(Path path, PathSearch.Goal goal, int now) {
        if (path == null || path.size() == 0 || goal == null) return;
        intent.commit(cand(kindOf(path), goal, PATH, Primitives.pathTime(path, 0, Primitives.SWIM, null)), vec(goal), now);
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
