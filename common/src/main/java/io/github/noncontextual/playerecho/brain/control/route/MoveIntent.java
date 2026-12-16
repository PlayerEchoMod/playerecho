package io.github.noncontextual.playerecho.brain.control.route;

import io.github.noncontextual.playerecho.brain.core.Vec3;

import java.util.*;

/**
 * M0 移动意图（movement_fit_o11 §2.7 M0）：每兵一个，唯一持有当前计划——选、换（ΔU 门槛）、守承诺、记失败（带 TTL）、
 * 对上只给两样：{@link Listener#unreachable} 事件与 {@link #eta} 只读估计。每兵一个决策环形记录（候选、U、选中、失败原因、tick），可导出。
 * 本轮只有影子：现行决策点经 {@link MoveIntentShadow} 把「谁发起了一次移动决策」记进来（{@link #initiated}），不改任何行为。
 * 纯逻辑，不读世界；tick 用服务器 tick（与 Navigator now、录像 dump 同一时钟）。
 */
public final class MoveIntent {
    /** 换计划的 U 门槛（取代 Nav:1288 / CombatNav:101「走完一半才换」）；值在 M1 RouteParams */
    public static final double SWITCH_DU = RouteParams.SWITCH_DU;
    /** 失败记忆的存活 tick：同一（手段，落点格）这段时间内不再出候选 */
    public static final int FAIL_TTL = 200;
    /** I2：精确可行性拒掉的候选在失败记忆里的存活 tick */
    public static final int VERIFY_TTL = 2 * Affordances.PERIOD;
    /** W3 R3 L1：需要层最近一次登记终点后这么多 tick 内仍算有终点 */
    public static final int GOAL_LIVE = 2 * Affordances.PERIOD;
    /** 同一目标的终点挪动不超过这么多格仍算同一目标（追首领 / 站位微调） */
    public static final double GOAL_SLACK = 2.5;
    /** 环形记录的容量（每兵） */
    public static final int RING = 64;
    /** 发起者统计的窗口长度（tick） */
    public static final int WINDOW = 100;

    /** 现行代码里各自决定「起路 / 重选 / 换手段 / 放弃」的那一处（决策点登记表 o11_decision_registry.md 的发起者列） */
    public enum Initiator {
        /** Navigator 起搜索 / 采纳 / 原地等 / 想下去 */ NAVIGATOR,
        /** 跟路执行层自己丢路：看门狗、放挖垫失败、跳坑闸、走完半截路（PlanState.Reason 的执行类） */ EXECUTOR,
        /** CombatNav：追敌懒保留（旧路走完一半才换）、空中目标迟滞、追敌接回 */ COMBAT_NAV,
        /** WalkRejoin：被挤离走路路就接回 / 同处节流 / 半截路保留；N3 reuse 同列 */ WALK_REJOIN,
        /** SharedRouting：借共享路 / 走廊 */ SHARED_ROUTING,
        /** TrailFollow：接足迹 / 足迹走到头 */ TRAIL_FOLLOW,
        /** SideRoute：排队超额起侧路 */ SIDE_ROUTE,
        /** ColumnClimb：爬回去垫柱 */ COLUMN_CLIMB,
        /** RelayFollow：接力 */ RELAY_FOLLOW,
        /** CoarseLeg：粗路线换目的地 */ COARSE_LEG,
        /** SoldierHost.liftView：搭路改飞 / 抽签飞 / 长程必飞 / 过水先飞 / 回退飞（s.lift.wanted） */ FLIGHT_CHOICE,
        /** FollowLift 序列开始（起飞 / 风弹） */ FOLLOW_LIFT,
        /** 珍珠过沟（SoldierHost 选岸 → FollowLift CROSSING → TravelPearl） */ PEARL_CROSSING,
        /** Descend 开始下高处 */ DESCEND,
        /** 出水 / 修路 / 脱困 / 传送门这些接管 */ TAKEOVER,
        /** 技能调用方：disengage / retryFollow / 固定施工格 */ CALLER
    }

    /** 决策的性质：起一条路 / 换路或换手段 / 决定不换（懒保留、迟滞）/ 放弃（原地等、到不了） */
    public enum Act { START, SWITCH, KEEP, GIVE_UP }

    /** 对上的事件（需要层只订这一个）：goal 到不了，reason 最近一次失败原因，since 连续到不了的起始 tick */
    public interface Listener {
        void unreachable(Object soldier, Vec3 goal, String reason, long since);
    }

    private static final List<Listener> LISTENERS = new ArrayList<>();

    /** I3 */
    public enum Source { GROUND, TRAVEL, DESCEND }

    /** I3 */
    public record Lift(boolean active, String phase, boolean onGround, boolean gliding) {
        public static final Lift NONE = new Lift(false, "idle", true, false);
    }

    /** I3 */
    public record Scored(Candidate c, double u) {}

    /** I3 */
    public interface DecisionListener {
        void onDecision(Source source, Object who, long tick, List<Scored> candidates, Candidate chosen, Lift lift);
    }

    private static final List<DecisionListener> DECISIONS = new java.util.concurrent.CopyOnWriteArrayList<>();

    public static void subscribe(DecisionListener l) {
        DECISIONS.add(l);
    }

    public static void unsubscribe(DecisionListener l) {
        DECISIONS.remove(l);
    }

    /** I9 */
    private static final Map<Goals.Source, Situation> PURPOSE = new EnumMap<>(Map.of(
            Goals.Source.FOLLOW, Situation.FOLLOW, Goals.Source.REGROUP, Situation.FOLLOW, Goals.Source.STATION, Situation.FOLLOW,
            Goals.Source.HOLD_CELL, Situation.FOLLOW, Goals.Source.STAND_CELL, Situation.FOLLOW, Goals.Source.CEREMONY, Situation.FOLLOW, Goals.Source.RELAY, Situation.FOLLOW,
            Goals.Source.HUNT, Situation.CHASE, Goals.Source.ATTACK, Situation.CHASE));

    /** I9：M8 终点的来源 → M0 用途；不在表里 = 不经 M0（null） */
    public static Situation purpose(Goals.Source s) {
        return s == null ? null : PURPOSE.get(s);
    }

    /** O11 §2.8 / K1b：交战技能已认领身体时，M0 不为 ATTACK 终点做赶路决策 */
    public static Situation purpose(Goals.Source s, boolean combatClaimed) {
        return s == Goals.Source.ATTACK && combatClaimed ? null : purpose(s);
    }

    /** W3 R3 L1：setAt = 需要层最近一次登记终点的 tick */
    public static boolean goalLive(long setAt, long tick) {
        return goalLive(setAt, tick, false);
    }

    /** W3 R3 L1 / K1a：hold = FollowLift 正在准备/执行且目标意图仍有效（期间 navTo 暂停刷新），已登记的终点不过期 */
    public static boolean goalLive(long setAt, long tick, boolean hold) {
        return setAt != Long.MIN_VALUE && (hold || tick - setAt <= GOAL_LIVE);
    }

    /** climb_back §2 / C4 / K3：ColumnClimb 活跃段内不另起 M0 覆盖攀爬（会飞的兵仍可起飞） */
    public static boolean yieldsToClimb(boolean chase, boolean wings, boolean columnActive) {
        return !chase && !wings && columnActive;
    }

    /** W3 R3 L1 */
    private static final Set<Goals.Source> AT_ANCHOR = EnumSet.of(Goals.Source.FOLLOW, Goals.Source.REGROUP);

    /** W3 R3 L1：这类终点的过地形手段瞄锚点（首领），终点本身由地面走到 */
    public static boolean aimsAtAnchor(Goals.Source s) {
        return s != null && AT_ANCHOR.contains(s);
    }

    /** W5R-I1 */
    public static boolean anchorTrip(Goals.Source s, Vec3 anchor, Vec3 end, Vec3 from) {
        return aimsAtAnchor(s) && anchor != null && anchor.sub(end).length() < from.sub(end).length();
    }

    /** W5R-I2 */
    public static boolean followLive(boolean move, boolean wantsLift) {
        return move || wantsLift;
    }

    public static void subscribe(Listener l) {
        LISTENERS.add(l);
    }

    public static void unsubscribe(Listener l) {
        LISTENERS.remove(l);
    }

    // ---------------------------------------------------------------- 计划、选择、失败

    /** 当前计划：选中的候选（含 T）、目标、开始的 tick */
    public record Plan(Candidate chosen, Vec3 goal, long since) {}

    /** 一次 decide 的结果：act = START / SWITCH / KEEP / GIVE_UP；plan = 之后的当前计划（GIVE_UP 为 null） */
    public record Decision(Act act, Plan plan, double uCurrent, double uBest, String why) {}

    /** 环形记录的一行；by = null 是 M0 自己的 decide / fail（影子期与现行代码的发起并列记，导出时一眼对照） */
    public record Entry(long tick, Initiator by, Act act, String detail, String cands, double u, String chosen, String fail) {
        public String line() {
            return String.format(Locale.ROOT, "t=%d by=%s act=%s chosen=%s u=%s fail=%s detail=%s cands=%s", tick, by == null ? "M0" : by.name(), act, chosen == null ? "-" : chosen,
                    Double.isFinite(u) ? String.format(Locale.ROOT, "%.1f", u) : "-", fail == null ? "-" : fail, detail == null ? "-" : detail, cands == null ? "-" : cands);
        }
    }

    private final Object soldier;
    private final Source source;
    private final double switchDu;
    private final int failTtl;
    private Plan plan;
    /** 失败记忆：（手段，落点格，说明）→ 那条候选与到期 tick（插入序，遍历稳定） */
    private final Map<String, Failed> failed = new LinkedHashMap<>();

    /** from = W4-E 起飞格（没有为 null） */
    private record Failed(Candidate c, long until, Vec3 from) {
        Failed(Candidate c, long until) { this(c, until, null); }
    }
    private String lastFail;
    private Vec3 unreachableGoal;
    private long unreachableSince = Long.MIN_VALUE, unreachableSent = Long.MIN_VALUE, unreachableAt = Long.MIN_VALUE / 2;
    private final ArrayDeque<Entry> ring = new ArrayDeque<>(RING);

    public MoveIntent(Object soldier) {
        this(soldier, (Source) null);
    }

    /** source = null：不发 I3 事件（影子 / 测试） */
    public MoveIntent(Object soldier, Source source) {
        this(soldier, source, SWITCH_DU, FAIL_TTL);
    }

    public MoveIntent(Object soldier, double switchDu, int failTtl) {
        this(soldier, null, switchDu, failTtl);
    }

    public MoveIntent(Object soldier, Source source, double switchDu, int failTtl) {
        this.soldier = soldier;
        this.source = source;
        this.switchDu = switchDu;
        this.failTtl = failTtl;
    }

    public Plan plan() {
        return plan;
    }

    static String key(Candidate c) {
        Vec3 v = c.via();
        return c.kind() + "@" + (v == null ? "-" : (long) Math.floor(v.x()) + "," + (long) Math.floor(v.y()) + "," + (long) Math.floor(v.z()));
    }

    static boolean sameGoal(Vec3 a, Vec3 b) {
        return a != null && b != null && a.sub(b).length() <= GOAL_SLACK;
    }

    /** 失败记忆的键：同一手段、同一落点格、同一说明（同一处比价输掉的「挖」不挡别处比价的「走」） */
    static String failKey(Candidate c) {
        return key(c) + "/" + c.detail();
    }

    /** 这条候选（手段 + 落点格 + 说明）还在失败记忆里 */
    public boolean failed(Candidate c, long tick) {
        Failed f = failed.get(failKey(c));
        return f != null && tick < f.until();
    }

    /**
     * 失败记忆里有说明为 detail、落点与 via 同高（同一格层）且水平不超过 slack 格的候选（kind 为 null = 任一手段）：
     * 目标在台面上挪了一两格仍算同一处（比价输了不再比、直走卡住不再直走）
     */
    public boolean failedNear(MeansKind kind, String detail, Vec3 via, double slack, long tick) {
        return near(kind, detail, true, via, slack, tick);
    }

    /** BILI1207 B2-c：同上但不看说明——选路手段的失败按（手段，落点格）认，同一格换个候选名（goal / ledge）不算新的一条 */
    public boolean failedNear(MeansKind kind, Vec3 via, double slack, long tick) {
        return near(kind, null, false, via, slack, tick);
    }

    private boolean near(MeansKind kind, String detail, boolean byDetail, Vec3 via, double slack, long tick) {
        for (Failed f : failed.values()) {
            Candidate c = f.c();
            if (tick >= f.until() || kind != null && c.kind() != kind || byDetail && !Objects.equals(detail, c.detail())) continue;
            // 带起飞格的（竖直起飞落空，§8）前提是起飞格，只由 failedFrom 认
            if (f.from() != null) continue;
            // 不带落点的候选（直走：只看时间）只与不带落点的查询相配
            if (c.via() == null || via == null) {
                if (c.via() == via) return true;
                continue;
            }
            if (Math.floor(c.via().y()) == Math.floor(via.y()) && Math.hypot(c.via().x() - via.x(), c.via().z() - via.z()) <= slack) return true;
        }
        return false;
    }

    /** W4-E：失败记忆里有手段 kind、说明 detail、起飞格与 from 同一格的（不看落点格） */
    public boolean failedFrom(MeansKind kind, String detail, Vec3 from, long tick) {
        for (Failed f : failed.values()) {
            if (tick >= f.until() || f.from() == null || from == null || f.c().kind() != kind || !Objects.equals(detail, f.c().detail())) continue;
            if (Math.floor(f.from().x()) == Math.floor(from.x()) && Math.floor(f.from().y()) == Math.floor(from.y()) && Math.floor(f.from().z()) == Math.floor(from.z())) return true;
        }
        return false;
    }

    /** 一条不是当前计划的候选输了 / 走不通（比价输掉、直走卡住）：进失败记忆 failTtl tick，计划不动 */
    public void reject(Candidate c, String reason, long tick) {
        reject(c, reason, tick, failTtl);
    }

    /** 同上，存活 ttl tick（调用方的冷却有自己的量纲时，如直走卡住 2 × stuckTicks） */
    public void reject(Candidate c, String reason, long tick, int ttl) {
        failed.values().removeIf(f -> tick >= f.until());
        failed.put(failKey(c), new Failed(c, tick + ttl));
        record(new Entry(tick, null, Act.GIVE_UP, "reject", null, Double.NaN, key(c), reason));
    }

    /** 忘掉说明为 detail 的失败记忆（调用方整个换了情境：脱离、换世界） */
    public void forget(String detail) {
        failed.values().removeIf(f -> Objects.equals(detail, f.c().detail()));
    }

    /**
     * 不带承诺的比较（「值不值得去精确验证这条候选」，§2.7 修订 M2：排序先用解析估计，只对胜出者做精确可行性）：
     * 失败记忆里的剔掉，其余取 U 最高的；不改当前计划、不发 unreachable。全不可行 → null
     */
    public Candidate prefer(List<Candidate> cands, RouteScorer.Offsets o, long tick) {
        Candidate best = null;
        double ub = Double.NEGATIVE_INFINITY;
        for (Candidate c : cands) {
            if (failed(c, tick)) continue;
            double u = RouteScorer.utility(c, o);
            if (u > ub) {
                ub = u;
                best = c;
            }
        }
        record(new Entry(tick, null, Act.KEEP, "prefer", describe(cands, o), ub, best == null ? null : key(best), null));
        return best;
    }

    /**
     * 选 / 换 / 守：失败记忆里的候选先剔掉；其余交 RouteScorer.choose（嵌套族 + 精确可行性只给胜出者，I4 按修订后的 U 重排）。
     * 精确可行性拒掉的进失败记忆 VERIFY_TTL tick（I2）。已有同一目标的计划且它还在候选里：新胜出者的 U 高出 switchDu 以上才换，否则守住（KEEP）。
     * 全不可行 → GIVE_UP + unreachable 事件。每次都发 I3 事件（lift = 调用方给的这一 tick 的执行层快照）
     */
    public Decision decide(Vec3 goal, List<Candidate> cands, RouteScorer.Offsets o, int k, RouteScorer.Verifier v, long tick) {
        return decide(goal, cands, o, k, v, tick, Lift.NONE);
    }

    public Decision decide(Vec3 goal, List<Candidate> cands, RouteScorer.Offsets o, int k, RouteScorer.Verifier v, long tick, Lift lift) {
        List<Candidate> live = live(cands, tick);
        RouteScorer.Choice ch = RouteScorer.choose(live, o, k, v);
        rejectRefused(ch, tick);
        live = revised(live, ch);
        Decision d = settle(goal, cands, live, ch, o, describe(live, o), tick);
        emit(live, o, d.plan() == null ? null : d.plan().chosen(), tick, lift);
        return d;
    }

    /** I3：不带承诺的选（DescendChoice：每次下高处取最大、不守计划）。失败记忆剔掉、拒掉的进失败记忆、发 I3 事件；当前计划不动 */
    public RouteScorer.Choice choose(List<Candidate> cands, RouteScorer.Offsets o, int k, RouteScorer.Verifier v, long tick, Lift lift) {
        List<Candidate> live = live(cands, tick);
        RouteScorer.Choice ch = RouteScorer.choose(live, o, k, v);
        rejectRefused(ch, tick);
        live = revised(live, ch);
        Candidate c = ch.chosen();
        record(new Entry(tick, null, c == null ? Act.GIVE_UP : Act.START, "choose", describe(live, o), c == null ? Double.NEGATIVE_INFINITY : RouteScorer.utility(c, o),
                c == null ? null : key(c), null));
        emit(live, o, c, tick, lift);
        return ch;
    }

    private List<Candidate> live(List<Candidate> cands, long tick) {
        failed.values().removeIf(f -> tick >= f.until());
        List<Candidate> live = new ArrayList<>(cands.size());
        for (Candidate c : cands) if (!failed(c, tick)) live.add(c);
        return live;
    }

    /** I2 */
    private void rejectRefused(RouteScorer.Choice ch, long tick) {
        for (int i = 0; i < ch.checked().size(); i++)
            if (ch.checked().get(i).status() == Candidate.Status.INFEASIBLE) reject(ch.checked().get(i), ch.reasons().get(i), tick, VERIFY_TTL);
    }

    /** I4 */
    private static List<Candidate> revised(List<Candidate> live, RouteScorer.Choice ch) {
        if (ch.checked().isEmpty()) return live;
        Map<String, Candidate> by = new HashMap<>();
        for (Candidate c : ch.checked()) by.put(failKey(c), c);
        List<Candidate> out = new ArrayList<>(live.size());
        for (Candidate c : live) out.add(by.getOrDefault(failKey(c), c));
        return out;
    }

    /** I3 */
    private void emit(List<Candidate> live, RouteScorer.Offsets o, Candidate chosen, long tick, Lift lift) {
        if (source == null || DECISIONS.isEmpty()) return;
        List<Scored> sc = new ArrayList<>(live.size());
        for (Candidate c : live) sc.add(new Scored(c, RouteScorer.utility(c, o)));
        List<Scored> view = List.copyOf(sc);
        Lift l = lift == null ? Lift.NONE : lift;
        for (DecisionListener d : DECISIONS) d.onDecision(source, soldier, tick, view, chosen, l);
    }

    private Decision settle(Vec3 goal, List<Candidate> cands, List<Candidate> live, RouteScorer.Choice ch, RouteScorer.Offsets o, String cs, long tick) {
        if (ch.chosen() == null)
            return giveUp(goal, lastFail == null ? (cands.isEmpty() ? "no-candidates" : live.isEmpty() ? "all-failed-recently" : "all-infeasible") : lastFail, cs, tick);
        unreachableGoal = null;
        unreachableSince = Long.MIN_VALUE;
        Candidate best = ch.chosen();
        double uBest = RouteScorer.utility(best, o);
        if (plan != null && sameGoal(plan.goal(), goal)) {
            Candidate cur = null;
            for (Candidate c : live) if (key(c).equals(key(plan.chosen()))) cur = c;
            if (cur != null) {
                double uCur = RouteScorer.utility(cur, o);
                if (Double.isFinite(uCur) && (key(cur).equals(key(best)) || uBest - uCur <= switchDu)) {
                    plan = new Plan(cur, plan.goal(), plan.since());
                    record(new Entry(tick, null, Act.KEEP, String.format(Locale.ROOT, "dU=%.1f", uBest - uCur), cs, uCur, key(cur), null));
                    return new Decision(Act.KEEP, plan, uCur, uBest, "keep");
                }
                plan = new Plan(best, goal, tick);
                record(new Entry(tick, null, Act.SWITCH, String.format(Locale.ROOT, "dU=%.1f from %s", uBest - uCur, key(cur)), cs, uBest, key(best), null));
                return new Decision(Act.SWITCH, plan, uCur, uBest, "beats current by " + (uBest - uCur));
            }
            // 现计划不在候选里了（不可行 / 失败过）：换
            plan = new Plan(best, goal, tick);
            record(new Entry(tick, null, Act.SWITCH, "current gone", cs, uBest, key(best), null));
            return new Decision(Act.SWITCH, plan, Double.NEGATIVE_INFINITY, uBest, "current gone");
        }
        plan = new Plan(best, goal, tick);
        record(new Entry(tick, null, Act.START, null, cs, uBest, key(best), null));
        return new Decision(Act.START, plan, Double.NEGATIVE_INFINITY, uBest, "start");
    }

    private Decision giveUp(Vec3 goal, String reason, String cs, long tick) {
        plan = null;
        if (unreachableGoal == null || !sameGoal(unreachableGoal, goal)) {
            unreachableGoal = goal;
            unreachableSince = tick;
            unreachableSent = Long.MIN_VALUE;
        }
        unreachableAt = tick;
        // 限频：同一目标每 failTtl tick 最多报一次（§2.7 修订「失败上报去重限频」，按兵；按（军，粗边）去重归 M4）
        if (unreachableSent == Long.MIN_VALUE || tick - unreachableSent >= failTtl) {
            unreachableSent = tick;
            for (Listener l : List.copyOf(LISTENERS)) l.unreachable(soldier, goal, reason, unreachableSince);
        }
        record(new Entry(tick, null, Act.GIVE_UP, "unreachable since " + unreachableSince, cs, Double.NEGATIVE_INFINITY, null, reason));
        return new Decision(Act.GIVE_UP, null, Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY, reason);
    }

    /**
     * 执行侧把这个目标的候选都试完了（地面回退链走完没路）：当前计划记失败，goal 记成到不了并上报（限频同 decide）。
     * 之后 failTtl tick 内对同一目标 {@link #holding} 为真：调用方不原地同框重试（§2.5「失败上交取代原地重试」）
     */
    public Decision unreachable(Vec3 goal, String reason, long tick) {
        fail(reason, tick);
        return giveUp(goal, reason, null, tick);
    }

    /** goal 正处在到不了、上一次判到不了不到 failTtl tick：不重试（目标挪出 GOAL_SLACK 即不算同一目标） */
    public boolean holding(Vec3 goal, long tick) {
        return unreachableGoal != null && sameGoal(unreachableGoal, goal) && tick - unreachableAt < failTtl;
    }

    /** 到不了的上一次判定作废（离开了原地、情境变了）：下一次照常重选；unreachableSince 不清，直到有候选可行 */
    public void release() {
        unreachableAt = Long.MIN_VALUE / 2;
    }

    /** 调用方已经采用了某条候选（影子期：现行代码自己选的）：记成当前计划 */
    public void commit(Candidate c, Vec3 goal, long tick) {
        plan = new Plan(c, goal, tick);
        unreachableGoal = null;
        unreachableSince = Long.MIN_VALUE;
    }

    /**
     * 当前计划失败（Means.shouldCancel 报的事实 / 执行层放弃）：这条（手段，落点格）进失败记忆 failTtl tick，计划清空。
     * 要不要、选什么重来由下一次 decide 定
     */
    public void fail(String reason, long tick) {
        fail(reason, tick, null);
    }

    /**
     * W4-E：同上，记下这次的起飞格 from（failedFrom 按它认，落点格换了也算同一次失败）。from 非空时键里带起飞格（follow_combat_1208 §8，a20）：
     * 前提是起飞格，精确键 / 落点查询都认不出它，换了起飞格的同一条候选可以再试，只由调用方的 failedFrom 挡同一起飞格
     */
    public void fail(String reason, long tick, Vec3 from) {
        lastFail = reason;
        if (plan != null) {
            String k = failKey(plan.chosen());
            if (from != null) k += "^" + (long) Math.floor(from.x()) + "," + (long) Math.floor(from.y() + 1e-3) + "," + (long) Math.floor(from.z());
            failed.put(k, new Failed(plan.chosen(), tick + failTtl, from));
            record(new Entry(tick, null, Act.GIVE_UP, "fail", null, Double.NaN, key(plan.chosen()), reason));
        }
        plan = null;
    }

    /**
     * 战斗技能放手后（§2.8，Handover 报「刚放手」）：当前位置 at 离旧计划剩余段（交出身体时的位置 from → 计划落点）不超过 slack 格就续用旧计划（KEEP），
     * 否则清掉计划（不是失败，不进失败记忆），下一次 decide 从当前状态重选。返回是否续用
     */
    public boolean resume(Vec3 from, Vec3 at, double slack, long tick) {
        if (plan == null) return false;
        Vec3 to = plan.chosen().via() == null ? plan.goal() : plan.chosen().via();
        double off = from == null || to == null ? Double.POSITIVE_INFINITY : offSegment(at, from, to);
        boolean keep = off <= slack;
        record(new Entry(tick, null, keep ? Act.KEEP : Act.SWITCH, String.format(Locale.ROOT, keep ? "resume off=%.1f" : "rechoose off=%.1f", off), null, Double.NaN, key(plan.chosen()), null));
        if (!keep) plan = null;
        return keep;
    }

    /** 点 p 到线段 a→b 的距离（三维） */
    static double offSegment(Vec3 p, Vec3 a, Vec3 b) {
        Vec3 ab = b.sub(a);
        double len2 = ab.x() * ab.x() + ab.y() * ab.y() + ab.z() * ab.z();
        double t = len2 <= 1e-9 ? 0 : Math.clamp(((p.x() - a.x()) * ab.x() + (p.y() - a.y()) * ab.y() + (p.z() - a.z()) * ab.z()) / len2, 0, 1);
        return p.sub(a.add(ab.scale(t))).length();
    }

    /** 到了：清计划与失败原因 */
    public void arrived(long tick) {
        plan = null;
        lastFail = null;
    }

    /** 到 goal 的只读估计（tick）：有同一目标的计划 = 预计 T 减去已用；正处在到不了 = ∞；其余 NaN（不知道） */
    public double eta(Vec3 goal, long tick) {
        if (plan != null && sameGoal(plan.goal(), goal) && plan.chosen().features() != null)
            return Math.max(0, plan.chosen().features().T() - (tick - plan.since()));
        if (unreachableGoal != null && sameGoal(unreachableGoal, goal)) return Double.POSITIVE_INFINITY;
        return Double.NaN;
    }

    /** 正处在到不了时的起始 tick（否则 Long.MIN_VALUE） */
    public long unreachableSince() {
        return unreachableSince;
    }

    /** W4 idle watch：环形记录最新一行（没有为 null） */
    public Entry last() {
        return ring.peekLast();
    }

    /** W4 idle watch：上一次失败原因（到了之后清为 null） */
    public String lastFail() {
        return lastFail;
    }

    private static String describe(List<Candidate> cs, RouteScorer.Offsets o) {
        StringBuilder b = new StringBuilder();
        for (Candidate c : cs) {
            if (b.length() > 0) b.append(' ');
            double u = RouteScorer.utility(c, o);
            b.append(key(c)).append(':').append(Double.isFinite(u) ? String.format(Locale.ROOT, "%.0f", u) : "x");
        }
        return b.toString();
    }

    // ---------------------------------------------------------------- 环形记录

    void record(Entry e) {
        if (ring.size() == RING) ring.removeFirst();
        ring.addLast(e);
    }

    /** 环形记录（旧 → 新） */
    public List<Entry> ring() {
        return List.copyOf(ring);
    }

    /** 导出：每行一条，带 tick（与录像 dump 的 server tick 对齐） */
    public List<String> export() {
        List<String> out = new ArrayList<>(ring.size());
        for (Entry e : ring) out.add(e.line());
        return out;
    }

    // ---------------------------------------------------------------- 影子测量 a：每 100 tick 窗口里有几个发起者

    private long winStart = Long.MIN_VALUE, curWin = Long.MIN_VALUE;
    private int mask, maskNoKeep;
    /** 已收的窗口：发起者位集（含 KEEP 的、不含 KEEP 的） */
    private final List<int[]> windows = new ArrayList<>();

    /** 测量起点（GameTest 发完道具那一 tick）；不调则从第一次 initiated 起算 */
    public void startWindows(long tick) {
        winStart = tick;
        curWin = 0;
        mask = maskNoKeep = 0;
        windows.clear();
    }

    /** 现行某一处发起了一次移动决策（影子：只记）；ring = false 只记窗口位集（同一处连续几 tick 的重复） */
    public void initiated(Initiator by, Act act, String detail, long tick) {
        initiated(by, act, detail, tick, true);
    }

    public void initiated(Initiator by, Act act, String detail, long tick, boolean ring) {
        if (winStart == Long.MIN_VALUE) startWindows(tick);
        long w = Math.floorDiv(tick - winStart, WINDOW);
        if (w < 0) return;
        roll(w);
        mask |= 1 << by.ordinal();
        if (act != Act.KEEP) maskNoKeep |= 1 << by.ordinal();
        if (ring) record(new Entry(tick, by, act, detail, null, Double.NaN, null, null));
    }

    private void roll(long w) {
        while (curWin < w) {
            windows.add(new int[]{mask, maskNoKeep});
            mask = maskNoKeep = 0;
            curWin++;
        }
    }

    /** 收尾到 tick（不含）为止的全部窗口；返回每窗口 {mask, maskNoKeep}（含没发起过的空窗口） */
    public List<int[]> windows(long endTick) {
        if (winStart == Long.MIN_VALUE) return List.of();
        roll(Math.floorDiv(endTick - winStart, WINDOW));
        return List.copyOf(windows);
    }

    /** 统计（多兵合并用）：windows 总数、≥2 个发起者的窗口数、去掉 KEEP 后 ≥2 的窗口数、发起者对的计数 */
    public static final class WindowStats {
        public int windows, multi, multiNoKeep, active;
        public final Map<String, Integer> pairs = new TreeMap<>(), pairsNoKeep = new TreeMap<>();

        public void add(List<int[]> ws) {
            for (int[] w : ws) {
                windows++;
                if (w[0] != 0) active++;
                if (Integer.bitCount(w[0]) >= 2) {
                    multi++;
                    pairs(w[0], pairs);
                }
                if (Integer.bitCount(w[1]) >= 2) {
                    multiNoKeep++;
                    pairs(w[1], pairsNoKeep);
                }
            }
        }

        private static void pairs(int m, Map<String, Integer> into) {
            Initiator[] all = Initiator.values();
            for (int i = 0; i < all.length; i++)
                for (int j = i + 1; j < all.length; j++)
                    if ((m >> i & 1) != 0 && (m >> j & 1) != 0) into.merge(all[i] + "+" + all[j], 1, Integer::sum);
        }
    }

    // ---------------------------------------------------------------- 影子测量 b：预测 T 对实测 T

    /** 一段：选定时的预测 T 到实际到达（或换掉 / 超时） */
    public record Episode(MeansFamily family, Initiator by, double predT, Vec3 via, double radius, long start, boolean partial, String what) {}

    /** 收了的一段：outcome = arrived / switched / timeout / died */
    public record Closed(Episode e, String outcome, long actual) {
        public String line() {
            return String.format(Locale.ROOT, "fam=%s by=%s outcome=%s pred=%.1f actual=%d partial=%s what=%s", e.family(), e.by(), outcome, e.predT(), actual, e.partial(), e.what());
        }
    }

    private Episode episode;
    private final List<Closed> closed = new ArrayList<>();

    public Episode episode() {
        return episode;
    }

    public List<Closed> closed() {
        return List.copyOf(closed);
    }

    /**
     * 现行代码在 tick 选定了一个手段去 via（半径 radius）、按原语预测 predT。同族、via 挪动不超过 GOAL_SLACK 的再次选定算同一段（重找路、续接）；
     * 其余收掉旧段（switched）开新段
     */
    public void chose(MeansFamily fam, Initiator by, double predT, Vec3 via, double radius, boolean partial, String what, long tick, Vec3 pos) {
        if (episode != null) {
            if (near(pos, episode)) close("arrived", tick);
            else if (episode.family() == fam && sameGoal(episode.via(), via)) return;
            else close("switched", tick);
        }
        if (!Double.isFinite(predT) || via == null) return;
        Episode e = new Episode(fam, by, predT, via, radius, tick, partial, what);
        // 已经站在终点上的不开段（否则下一 tick 就以 0 tick「到达」）
        if (near(pos, e)) return;
        episode = new Episode(fam, by, predT, via, radius, tick, partial, what);
    }

    /** 每 tick：到了（离 via 不超过半径）收 arrived；用时超过 4×预测 + 400 收 timeout */
    public void heartbeat(long tick, Vec3 pos) {
        if (episode == null) return;
        if (near(pos, episode)) close("arrived", tick);
        else if (tick - episode.start() > 4 * episode.predT() + 400) close("timeout", tick);
    }

    /** 测试结束：没收的段记 open（不进比值） */
    public void finish(long tick, String outcome) {
        if (episode != null) close(outcome, tick);
    }

    private static boolean near(Vec3 pos, Episode e) {
        if (pos == null) return false;
        double dx = pos.x() - e.via().x(), dz = pos.z() - e.via().z();
        return Math.hypot(dx, dz) <= e.radius() && Math.abs(pos.y() - e.via().y()) <= 1.5;
    }

    private void close(String outcome, long tick) {
        if (closed.size() < 512) closed.add(new Closed(episode, outcome, tick - episode.start()));
        episode = null;
    }
}
