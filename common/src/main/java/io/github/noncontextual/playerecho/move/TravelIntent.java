package io.github.noncontextual.playerecho.move;

import io.github.noncontextual.playerecho.input.InputGuard;
import io.github.noncontextual.playerecho.brain.control.nav.Path;
import io.github.noncontextual.playerecho.brain.control.route.Affordances;
import io.github.noncontextual.playerecho.brain.control.route.BuildGlide;
import io.github.noncontextual.playerecho.brain.control.route.Candidate;
import io.github.noncontextual.playerecho.brain.control.route.Goals;
import io.github.noncontextual.playerecho.brain.control.route.Lunge;
import io.github.noncontextual.playerecho.brain.control.route.MeansFamily;
import io.github.noncontextual.playerecho.brain.control.route.MeansKind;
import io.github.noncontextual.playerecho.brain.control.route.MoveIntent;
import io.github.noncontextual.playerecho.brain.control.route.Primitives;
import io.github.noncontextual.playerecho.brain.control.route.WindJump;
import io.github.noncontextual.playerecho.brain.control.route.Reservations;
import io.github.noncontextual.playerecho.brain.control.route.RouteContext;
import io.github.noncontextual.playerecho.brain.control.route.RouteParams;
import io.github.noncontextual.playerecho.brain.control.route.RouteScorer;
import io.github.noncontextual.playerecho.brain.control.route.Tuning;
import io.github.noncontextual.playerecho.brain.core.PearlLanding;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.data.ResolvedProfile;
import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import io.github.noncontextual.playerecho.brain.skill.mace.FollowLift;
import io.github.noncontextual.playerecho.brain.skill.mace.TravelPearl;
import java.util.EnumSet;
import java.util.List;
import java.util.UUID;
import net.minecraft.server.level.ServerPlayer;

/**
 * O11 M0（o11_decision_registry #35-#43；B3-2 追敌同一决策）：跟随首领 / 追敌赶路时过地形的手段——鞘翅 + 烟花、风弹起跳纯滑翔 / 沿口滑下、珍珠、风弹跳后空中扔珍珠、风弹跳上台、
 * 地面（走 / 搭 / 挖）、借门——由选路打分（RouteScorer，M3）在一个效用里选（档并入代价，§9-1 / §9-5；距离经 T 进来，没有「多远必飞」，§9-4），
 * 经每兵一个 MoveIntent 定（选、ΔU 门槛守承诺、失败记忆 TTL、到不了上报）。
 * 宿主只把选中的候选换成执行层的输入：珍珠 → s.lift.crossing（落点处的可站区，PearlCrossing.bank）+ 做法（#43）；风弹跳 → s.lift.windJump（#42）；
 * 鞘翅族 → {@link #flight}（宿主据此向寻路器要航线、交 FollowLift 飞：烟花直飞 / 近处台面竖直爬升 / 沿口短程滑 / 风弹起跳纯滑翔）；
 * 地面 → 什么都不写（寻路器照旧，地面内部的走 / 挖 / 搭由 GroundIntent 定）。航线排不出 / 飞行落空 = 这条候选失败（失败记忆按落点格）。
 * 战斗技能认领身体（滑翔中进下砸窗口，§2.8）：手段放手（Means.shouldCancel 只报事实），放手后离旧计划 ≤ RESUME_SLACK 格续用，否则重选（{@link #combat}）。
 * 落点类候选的 T 加上 M7 Reservations 里那格的 expectedWait（{@link #resourceOf}），选中后登记那格（LANDING）。
 * 决策只在 Affordances.PERIOD 的节拍上（按兵名错峰）；机会表按区域共享、全服每 tick 限额，不按兵扫地形。
 */
public final class TravelIntent {
    // BUCKET1228
    static final EnumSet<MeansFamily> LIVE = EnumSet.of(MeansFamily.WALK, MeansFamily.BUILD, MeansFamily.DIG, MeansFamily.PEARL, MeansFamily.WIND, MeansFamily.ELYTRA,
            MeansFamily.GATE);
    /** gate_network_1210 §3：宿主给这名兵够得着的自家门（boot 注入 GateNetwork.offers；没注入 = 没有门） */
    public static java.util.function.BiFunction<ServerPlayer, Vec3, List<io.github.noncontextual.playerecho.brain.control.route.GateOffer>> gateOffers = (p, goal) -> List.of();
    /** 选中一扇门后这么久还没传走，算这扇失败 */
    static final long GATE_GIVE_UP = 600;

    private static final org.slf4j.Logger LOG = io.github.noncontextual.playerecho.brain.core.ModLog.LOG;

    public final MoveIntent intent = new MoveIntent(this, MoveIntent.Source.TRAVEL);
    private String who = "?";
    /** 选中珍珠时给执行层的落点区与做法；选中风弹跳且够得着时的落点 */
    public PearlLanding crossing;
    public PearlLanding.Method variant;
    public Vec3 windJump;
    private Snapshot.LiftView.Dash dash;

    public Snapshot.LiftView.Dash dash(Vec3 goal) {
        return dash != null && intent.plan() != null && MoveIntent.sameGoal(intent.plan().goal(), goal) ? dash : null;
    }
    /** 选中鞘翅族时：种类（ELYTRA / WIND_GLIDE）、说明（direct / climb / wind / edge）与候选落点；没选为 null */
    public MeansKind flight;
    /** 选中门时：走向的那扇自家门（入口、门方块格）；没选为 null */
    public io.github.noncontextual.playerecho.brain.control.route.GateOffer gate;
    private long gateQueuedSince = Long.MIN_VALUE;
    public String flightDetail;
    Vec3 flightVia;
    /** B3-2b：鞘翅族起飞格（Goals.takeoffNear，打分验过）；没有为 null */
    Vec3 takeoff;
    /** W4-E：起飞格不在验证时站的地方（要先走过去）时同 takeoff，否则 null */
    public Vec3 takeoffWalk;
    // BUILDGLIDE1228
    public record BuildOrder(Goals.Source source, String world, int target) {
        public static BuildOrder of(Goals.Goal goal, int target) {
            return goal != null && goal.replaceable() && !goal.exact() ? new BuildOrder(goal.source(), goal.world(), target) : null;
        }
    }
    private record Ascent(BuildOrder order, Vec3 top, double high, long until) {}
    private Ascent ascent;
    private final FlightPlanAdmission buildAdmission = new FlightPlanAdmission();
    // replay_fix_1121 A4
    Vec3 mouth;
    long mouthUntil = Long.MIN_VALUE;
    // W3 R4 cave
    private double mouthBest = Double.POSITIVE_INFINITY;
    // TAKEOFF1228
    private record Approach(MoveIntent.Plan plan, String world, long sampled) {}
    private Approach approach;
    // WINDSTEP1228
    private record WindPlan(MoveIntent.Plan plan, String world, long sampled, int target, double tier) {}
    private WindPlan windPlan;
    private boolean goalNoRoad;
    /** §2.8 交接：交出身体时的位置（没在交接为 null）与 FollowLift 上一次让给下砸的 tick */
    private Vec3 yieldFrom;
    private long seenYield = Long.MIN_VALUE;
    private final io.github.noncontextual.playerecho.brain.control.route.Handover handover = new io.github.noncontextual.playerecho.brain.control.route.Handover();
    /** crossing 是按哪个候选落点建的（同一落点不重建，执行层认得是同一次） */
    private Vec3 crossingFor;
    private long revision;
    private FollowLift.End seen;

    @Override
    public String toString() {
        return who;
    }

    /** 放掉给执行层的输入与落点登记（计划还在 MoveIntent 里，下一次决策再定） */
    private void release(UUID id) {
        ascent = null;
        dash = null;
        crossing = null;
        crossingFor = null;
        variant = null;
        windJump = null;
        windPlan = null;
        flight = null;
        flightDetail = null;
        flightVia = null;
        takeoff = null;
        takeoffWalk = null;
        gate = null;
        gateQueuedSince = Long.MIN_VALUE;
        Reservations.get().release(id, Reservations.Kind.LANDING);
    }

    /** 不再跟随这名首领 / 换了任务 / 旧逻辑要飞：计划清掉（不是失败） */
    public void stop(UUID id, long tick, String why) {
        if (intent.plan() != null) {
            trace(tick, "stop " + why);
            intent.arrived(tick);
        }
        clearVia();
        release(id);
    }

    static boolean executes(MeansKind k) {
        return k == MeansKind.LUNGE || k == MeansKind.PEARL || k == MeansKind.WIND_PEARL || k == MeansKind.WIND_JUMP || k.family == MeansFamily.ELYTRA || k == MeansKind.GATE;
    }

    /**
     * 选中了门：寻路的途经点 = 入口门方块。门只在没有传送冷却时入选（GateNetwork.offers），所以又有了冷却 = 已经传走了。
     * GATE_GIVE_UP tick 还没传走算这扇失败，记进失败记忆，下次不再选它
     */
    public Vec3 gateGoal(UUID id, boolean teleported, boolean waiting, long tick) {
        if (gate == null) return null;
        // GATEFOLLOW1228
        var plan = intent.plan();
        if (plan != null && gateQueuedSince == plan.since() && !waiting && !teleported)
            intent.commit(plan.chosen(), plan.goal(), tick);
        gateQueuedSince = waiting && !teleported && plan != null ? plan.since() : Long.MIN_VALUE;
        boolean stale = intent.plan() != null && tick - intent.plan().since() > GATE_GIVE_UP;
        if (waiting && !teleported) {
            if (stale) stop(id, tick, "gate:queue");
            return null;
        }
        if (!teleported && !stale) return gate.entry();
        trace(tick, (teleported ? "gate left " : "gate give up ") + gate.id());
        if (teleported) intent.arrived(tick);
        else intent.fail("gate:timeout", tick);
        gate = null;
        return null;
    }

    /** K1a：M0 已选定交由 FollowLift 执行的手段，正在等待起手 */
    public boolean pendingLift() {
        return dash != null || flight != null || windJump != null || crossing != null || variant != null;
    }

    /**
     * W5R-S1：FollowLift 要执行的飞 / 跳此刻做得了。flight = M0 选中的鞘翅族（没选为 null），lift = M0 选中了交 FollowLift 执行的手段（pendingLift）；
     * ELYTRA 与不经 M0 的号角航线要烟花（rockets），其余鞘翅族要鞘翅能用（wings）；风弹跳 / 珍珠的道具已在打分时查过
     */
    public static boolean liftUsable(MeansKind flight, boolean lift, boolean rockets, boolean wings) {
        if (flight == null) return lift || rockets;
        return flight == MeansKind.ELYTRA ? rockets : wings;
    }

    /** 选中的鞘翅族这一次是风弹起跳纯滑翔 */
    public boolean windGlide() {
        return flight == MeansKind.WIND_GLIDE && "wind".equals(flightDetail);
    }

    /** TAKEOFF1228：无烟花的沿口航线已通过滑翔检查，远端落点也交给同一控制器。 */
    public void hopMode(Snapshot.LiftView lift, MeansKind chosen, int minLeg, boolean equipped, double x, double z) {
        boolean glide = chosen == MeansKind.BUILD_GLIDE || chosen == MeansKind.WIND_GLIDE && "edge".equals(flightDetail);
        lift.hop = !lift.route.isEmpty() && minLeg == FlightRoutes.MIN_LEG_GAP
                && (glide || Math.hypot(lift.route.getLast().x() - x, lift.route.getLast().z() - z) < FlightRoutes.MIN_LEG);
        lift.glideOnly = lift.hop && (glide || !equipped) || lift.windGlide && !lift.route.isEmpty();
    }

    /**
     * 选中鞘翅族、宿主这一 tick 向寻路器要了航线（requested）：排不出（why 是 FlightRoutes 的拒绝原因）= 这条候选失败、放掉，下一次决策换别的。
     * 沿口滑下还没走到沿上（hop notAtEdge、离候选的沿 &gt; 2 格）不算失败：地面跟随照旧往沿口走；落点在高台上由 LiftProbe 给（platform）时不看航线
     */
    public void routed(boolean requested, boolean empty, String why, Vec3 at, boolean platform, UUID id, long tick) {
        if (flight == null || !requested || !empty || why == null || platform) return;
        if (why.equals("-") || why.equals("ok") || why.equals("notRequested") || why.equals("noTarget")) return;
        if (flight != MeansKind.BUILD_GLIDE && why.startsWith("hop notAtEdge") && flightVia != null && flightVia.sub(at).horizontalLength() > 2) return;
        intent.fail("route:" + why, tick);
        trace(tick, "route refused " + flight + "/" + flightDetail + " " + why);
        release(id);
    }

    /**
     * §2.8 交接：FollowLift 把航线让给下砸（yieldTick 变了）= 战斗技能认领身体；认领期间 = 交出身体后还没回到地上 / 水里（MotionFact）。
     * 手段只报事实（Means.shouldCancel），放手那一 tick（Handover）：离旧计划剩余段 ≤ RESUME_SLACK 续用，否则清计划、下一次决策重选
     */
    public void combat(long yieldTick, io.github.noncontextual.playerecho.brain.control.route.MotionFact motion, UUID id, long tick) {
        MoveIntent.Plan plan = intent.plan();
        if (yieldTick != seenYield) {
            seenYield = yieldTick;
            if (plan != null && executes(plan.chosen().kind())) {
                yieldFrom = motion.pos();
                trace(tick, "yield to combat at " + yieldFrom);
            }
        }
        boolean claimed = yieldFrom != null && motion.airborne();
        boolean cancel = plan != null && RouteScorer.means(plan.chosen().kind()).shouldCancel(plan.chosen(), motion, claimed);
        if (handover.tick(cancel)) {
            boolean keep = intent.resume(yieldFrom, motion.pos(), io.github.noncontextual.playerecho.brain.control.route.RouteParams.RESUME_SLACK, tick);
            trace(tick, (keep ? "resume " : "rechoose ") + "after combat from " + yieldFrom + " at " + motion.pos());
            if (!keep) release(id);
            yieldFrom = null;
        } else if (!claimed) {
            yieldFrom = null;
        }
    }

    /** 战斗技能正认领着身体（交接中）：不另起决策 */
    public boolean yielded() {
        return handover.claimed();
    }

    /** 执行层（FollowLift）的结果回给 M0：落在落点上 = arrived，否则 fail（失败记忆按落点格，取代旧的「同一岸只试一次」#40） */
    public void observe(FollowLift.End end, UUID id, long tick) {
        if (end == null || end == seen) return;
        seen = end;
        MoveIntent.Plan plan = intent.plan();
        if (plan == null || !executes(plan.chosen().kind()) || ascent != null && flight == null) return;
        if ((end.method() == FollowLift.Method.LUNGE) != (plan.chosen().kind() == MeansKind.LUNGE)) return;
        if (end.ok()) intent.arrived(tick);
        else intent.fail("lift:" + end.method() + (end.started() ? "" : ":no-start"), tick, lifts(plan.chosen()) ? takeoff : null);
        trace(tick, "end " + end.method() + (end.ok() ? " ok" : end.started() ? " miss" : " no-start"));
        release(id);
    }

    /** 决策节拍（Affordances.PERIOD，按兵名错峰；见 NameBeat） */
    private final NameBeat beat = new NameBeat(Affordances.PERIOD);

    /** 腾空时有可用珍珠才需要重新选路。 */
    public static boolean canDecide(Snapshot s) {
        return s.self.onGround || TravelPearl.canStart(s);
    }

    public boolean beat(ServerPlayer p, long tick) {
        return beat.due(p.getName().getString(), tick);
    }

    /**
     * 一次决策：赶往 leader（跟随首领，或 B3-2 追敌终点；purpose = 用途；ally = 珍珠别穿过的首领，PearlCrossing.bank 的 avoid），nav 给地面现状（剩余路、要不要放块、没路），blocks / wings 同影子口径；hard = 命令层判地面到不了（站位在够不着的高处、
     * 走不回来、地面路用尽：wantsLift / cantReturn / flightFallback）——地面候选不可行，不再是另一条「回退飞」的硬路径（#39）。选中珍珠而落点区还没建、本 tick 没拿到算力额度（grant = false）时
     * 留到下一 tick 再建（额度不决定选什么，§2.7）
     */
    public void decide(ServerPlayer p, Snapshot s, ResolvedProfile habits, Vec3 leader, Vec3 ally, io.github.noncontextual.playerecho.brain.control.route.Situation purpose, Navigator nav,
                int blocks, boolean wings, boolean hard, Vec3 platform, MoveIntent.Lift lift, long tick, double chaseBalance, BuildOrder build, int target, boolean replaceable) {
        who = p.getName().getString();
        beat.used(who, tick);
        int now = (int) tick;
        // replay_fix_1121 A4
        boolean via = mouth != null;
        // GROUNDROUTE1228
        if (!via) goalNoRoad = nav.noRoad(now);
        RouteContext c = RouteInputs.followContext(s, habits, leader, blocks, wings, p.isFallFlying(), Double.NaN, goalNoRoad || hard);
        c.speed = InputGuard.baseSpeed(p) / io.github.noncontextual.playerecho.brain.control.route.Primitives.BASE_SPEED;
        if (!via) GroundIntent.priceGround(nav, c, walkTail(nav, c), now);
        c.situation = purpose;
        c.chaseBalance = chaseBalance;
        c.onGround = s.self.onGround;
        c.buildGlide = build != null;
        c.sprintLaunch = FlightRoutes.canSprint(p);
        c.gates = gateOffers.apply(p, c.goal);
        Tuning t = Tuning.get();
        // W3-4
        if (wings) WorldColumns.mouth(p, c, tick, t.m("fallSafe"));
        String world = WorldScope.id(p);
        Affordances a = Affordances.ensure(WorldScope.id(p.level()), tick, c.from, c.goal, new WorldColumns(p.level()), t.m("fallSafe"));
        List<Candidate> cs = RouteScorer.candidates(a, c, cand -> live(cand, tick)
                && windAllowed(cand, s, replaceable, target),
                waitIn(Reservations.get(), world, p.getUUID(), tick));
        RouteScorer.Offsets o = RouteScorer.Offsets.of(t, RouteInputs.soldierOffsets(habits));
        RouteScorer.Verifier means = RouteScorer.verifier(c, a);
        verified.clear();
        takeoffs.clear();
        walks.clear();
        MoveIntent.Decision d = intent.decide(leader, cs, o, t.kPerFamily(), cand -> verify(p, s, ally, cand, means, platform, c, a, tick), tick, lift);
        Candidate ch = d.plan() == null ? null : d.plan().chosen();
        stage(d.plan(), a, world, c, tick, target);
        if (ch == null || ch.kind() != MeansKind.GATE) {
            gate = null;
            gateQueuedSince = Long.MIN_VALUE;
        }
        dash = null;
        if (ch == null || !executes(ch.kind()) || approach != null) {
            release(p.getUUID());
        } else if (ch.kind() == MeansKind.LUNGE) {
            release(p.getUUID());
            var picked = Lunge.step(ch, c);
            var verdict = ch.status() == Candidate.Status.FEASIBLE ? RouteScorer.Verdict.ok(null) : lane(p, s, picked, tick);
            if (verdict.ok()) dash = picked;
            else if (verdict != RouteScorer.Verdict.DEFERRED) intent.fail(verdict.reason(), tick);
        } else if (ch.kind() == MeansKind.BUILD_GLIDE) {
            release(p.getUUID());
            var verdict = ch.status() == Candidate.Status.FEASIBLE ? RouteScorer.Verdict.ok(null) : buildPath(p, ch, c, tick);
            if (verdict.ok()) beginBuild(build, c.from, ch, tick);
            else if (verdict != RouteScorer.Verdict.DEFERRED) intent.fail(verdict.reason(), tick);
        } else if (ch.family() == MeansFamily.ELYTRA) {
            startFlight(ch);
        } else if (ch.kind() == MeansKind.GATE) {
            flight = null;
            crossing = null;
            crossingFor = null;
            variant = null;
            windJump = null;
            gate = io.github.noncontextual.playerecho.brain.control.route.GateRide.offer(ch, c);
            hold(p.getUUID(), world, ch, tick);
        } else if (ch.kind() == MeansKind.WIND_JUMP) {
            flight = null;
            crossing = null;
            crossingFor = null;
            variant = null;
            hold(p.getUUID(), world, ch, tick);
        } else {
            windJump = null;
            flight = null;
            variant = method(ch.kind());
            PearlLanding fresh = verified.get(ch.kind() + "@" + ch.via());
            if (fresh != null) {
                crossing = fresh;
                crossingFor = ch.via();
            } else if (crossingFor == null || !crossingFor.equals(ch.via())) {
                crossing = null;
                crossingFor = ch.via();
            }
            hold(p.getUUID(), world, ch, tick);
        }
        trace(tick, d.act() + " " + (ch == null ? "-" : ch.kind() + "@" + ch.via()) + " dU=" + String.format(java.util.Locale.ROOT, "%.1f", d.uBest() - d.uCurrent()));
    }

    /** 别人已预约的珍珠类落点离终点这么近以内，算在抢同一个目标（CART1211） */
    static final double CROWD_R = 4;

    // ROUTEREACH1228
    public static double etaTo(ServerPlayer p, Snapshot s, ResolvedProfile habits, Vec3 goal, int blocks, boolean wings, double crowdTicks, long tick) {
        RouteContext c = RouteInputs.followContext(s, habits, goal, blocks, wings, p.isFallFlying(), s.routeWalk, false);
        c.speed = InputGuard.baseSpeed(p) / io.github.noncontextual.playerecho.brain.control.route.Primitives.BASE_SPEED;
        c.situation = io.github.noncontextual.playerecho.brain.control.route.Situation.CHASE;
        Tuning t = Tuning.get();
        String world = WorldScope.id(p);
        Affordances a = Affordances.ensure(WorldScope.id(p.level()), tick, c.from, c.goal, new WorldColumns(p.level()), t.m("fallSafe"));
        RouteScorer.Offsets o = RouteScorer.Offsets.of(t, RouteInputs.soldierOffsets(habits));
        UUID me = p.getUUID();
        int[] crowd = {0};
        Reservations.get().first(Reservations.Kind.LANDING, world, tick, h -> {
            if (!h.owner.equals(me) && Math.hypot(Reservations.unpackX(h.res.cell()) + 0.5 - goal.x(), Reservations.unpackZ(h.res.cell()) + 0.5 - goal.z()) <= CROWD_R)
                crowd[0]++;
            return false;
        });
        double best = Double.NEGATIVE_INFINITY, eta = Double.NaN;
        int target = s.target() == null ? -1 : s.target().id;
        for (Candidate cand : RouteScorer.candidates(a, c, x -> windAllowed(x, s, true, target), waitIn(Reservations.get(), world, me, tick))) {
            if (!LIVE.contains(cand.family())) continue;
            double u = RouteScorer.utility(cand, o);
            if (cand.family() == MeansFamily.PEARL) u -= crowd[0] * crowdTicks;
            if (u > best) {
                best = u;
                eta = cand.kind() == MeansKind.WALK ? Double.NaN : cand.features().T();
            }
        }
        return eta;
    }

    // GROUNDROUTE1228
    static double walkTail(Navigator nav, RouteContext c) {
        if (!(nav.pathId() instanceof Path path) || path.size() == 0 || c.goal == null) return 0;
        var goal = nav.goal();
        if (path.complete() && goal != null && goal.reached((int) Math.floor(c.goal.x()), (int) Math.floor(c.goal.y()), (int) Math.floor(c.goal.z()))) return 0;
        Path.Step end = path.last();
        Vec3 at = new Vec3(end.x() + 0.5, end.y(), end.z() + 0.5);
        return io.github.noncontextual.playerecho.brain.control.route.Primitives.approach(at, c.goal, c);
    }

    private void startFlight(Candidate ch) {
        crossing = null;
        crossingFor = null;
        variant = null;
        windJump = null;
        flight = ch.kind();
        flightDetail = ch.detail();
        flightVia = ch.via();
        takeoff = lifts(ch) ? takeoffs.get(ch.detail()) : null;
        takeoffWalk = lifts(ch) ? walks.get(ch.detail()) : null;
    }

    private static boolean edge(Candidate ch) {
        return ch.kind() == MeansKind.ELYTRA && "hop".equals(ch.detail()) || ch.kind() == MeansKind.WIND_GLIDE && "edge".equals(ch.detail());
    }

    boolean live(Candidate cand, long tick) {
        if (!LIVE.contains(cand.family())) return false;
        if (!executes(cand.kind()) || edge(cand)) return true;
        if (cand.kind() == MeansKind.BUILD_GLIDE)
            return !intent.failedNear(cand.kind(), cand.detail(), cand.via(), MoveIntent.GOAL_SLACK, tick);
        // 风弹落点是剖面实格，邻格独立；其余跟随目标挪一格仍算同一处。
        double slack = cand.kind() == MeansKind.WIND_JUMP ? 0 : MoveIntent.GOAL_SLACK;
        return !intent.failedNear(cand.kind(), cand.via(), slack, tick);
    }

    private void clearVia() {
        approach = null;
        mouth = null;
        mouthUntil = Long.MIN_VALUE;
        mouthBest = Double.POSITIVE_INFINITY;
    }

    // 起飞探测从脚下找第一处沿。选中了更远的沿，先走到它，不能把前沿当作这次起飞点。
    void stage(MoveIntent.Plan plan, Affordances a, String world, RouteContext c, long tick, int target) {
        Candidate ch = plan == null ? null : plan.chosen();
        boolean later = ch != null && edge(ch) && !a.edges.isEmpty() && (!a.edges.getFirst().at().equals(ch.via())
                || approach != null && ch.via().equals(mouth));
        boolean dig = ch != null && (io.github.noncontextual.playerecho.brain.control.route.Dig.MOUTH.equals(ch.detail())
                || ch.kind() == MeansKind.EDIT_PATH && io.github.noncontextual.playerecho.brain.control.route.PitEscape.DETAIL.equals(ch.detail()));
        boolean wind = ch != null && ch.kind() == MeansKind.WIND_JUMP;
        windPlan = wind ? new WindPlan(plan, world, a.tick, target, c.tiers.wind()) : null;
        windJump = wind && "goal".equals(ch.detail()) ? ch.via() : null;
        Vec3 next = later || dig ? ch.via() : wind && windJump == null ? WindJump.approach(a, ch) : null;
        if (!java.util.Objects.equals(mouth, next)) {
            clearVia();
            mouth = next;
            if (next != null) mouthUntil = tick + MoveIntent.FAIL_TTL;
        }
        approach = later ? new Approach(plan, world, a.tick) : null;
    }

    // WINDSTEP1228
    static boolean windAllowed(Candidate cand, Snapshot s, boolean replaceable, int target) {
        return cand.kind() != MeansKind.WIND_JUMP || target != -1 && !s.self.inWater && FollowLift.windReady(s)
                && (replaceable || "goal".equals(cand.detail()));
    }

    public void checkWind(Snapshot s, Vec3 dest, String world, int target, UUID id, long tick) {
        var w = windPlan;
        if (w == null) return;
        if (w.plan() != intent.plan() || w.target() != target || !w.world().equals(world) || !MoveIntent.sameGoal(w.plan().goal(), dest)
                || s.self.inWater || s.self.onGround && !FollowLift.windReady(s)
                || Affordances.changedSince(world, w.plan().chosen().via(), w.sampled())
                || mouth != null && Affordances.changedSince(world, mouth, w.sampled()))
            stop(id, tick, "wind:changed");
    }

    // replay_fix_1121 A4
    public Vec3 mouthGoal(Vec3 at, long tick, Vec3 dest, boolean grounded, boolean wings, boolean rockets, String world, Navigator nav) {
        if (mouth == null) return null;
        boolean reached = Math.floor(at.x()) == Math.floor(mouth.x()) && Math.floor(at.z()) == Math.floor(mouth.z()) && Math.abs(at.y() - mouth.y()) < 1;
        if (approach != null) {
            var plan = approach.plan();
            if (plan != intent.plan() || !approach.world().equals(world) || !MoveIntent.sameGoal(plan.goal(), dest)
                    || !liftUsable(plan.chosen().kind(), true, rockets, wings) || Affordances.changedSince(world, mouth, approach.sampled())) {
                if (plan == intent.plan()) intent.arrived(tick);
                clearVia();
                return null;
            }
            reached &= grounded && Math.floor(at.y()) == Math.floor(mouth.y());
        }
        if (windPlan != null) {
            reached = reached && grounded && Math.floor(at.y()) == Math.floor(mouth.y())
                    && Double.isFinite(Primitives.windJumpTicks(at, windPlan.plan().chosen().via(), windPlan.tier()));
        }
        if (!reached && (approach != null || windPlan != null) && nav != null && nav.noRoad((int) tick) && nav.goal() != null
                && nav.goal().reached((int) Math.floor(mouth.x()), (int) Math.floor(mouth.y()), (int) Math.floor(mouth.z()))) {
            intent.fail(windPlan == null ? "edge:no-path" : "wind:no-path", tick);
            clearVia();
            return null;
        }
        // W3 R4 cave；按三维距离算进展：垫到坑沿时水平几乎不动、高度在升
        double d = mouth.sub(at).length();
        if (d <= mouthBest - RouteParams.MOUTH_PROGRESS) {
            mouthBest = d;
            mouthUntil = tick + MoveIntent.FAIL_TTL;
        }
        if (reached || tick >= mouthUntil) {
            if (reached && approach != null) startFlight(approach.plan().chosen());
            else if (reached && windPlan != null) windJump = windPlan.plan().chosen().via();
            else if (reached) intent.arrived(tick);
            else intent.fail("mouth:timeout", tick);
            trace(tick, "mouth " + (reached ? "reached " : "timeout ") + mouth);
            clearVia();
        }
        return mouth;
    }

    /** I4：精确可行性（RouteScorer.Verifier）；珍珠只经 throwable 一条 */
    private RouteScorer.Verdict verify(ServerPlayer p, Snapshot s, Vec3 ally, Candidate cand, RouteScorer.Verifier means, Vec3 platform, RouteContext c, Affordances a, long tick) {
        if (cand.kind() == MeansKind.LUNGE) return lane(p, s, Lunge.step(cand, c), tick);
        if (windUp(cand) && !FollowLift.windReady(s)) return RouteScorer.Verdict.no("wind:not-ready");
        if (pearl(cand.kind())) return throwable(p, s, ally, cand, c, a, tick);
        RouteScorer.Verdict v = means.verify(cand);
        if (!v.ok()) return v;
        if (cand.kind() == MeansKind.BUILD_GLIDE) return buildPath(p, cand, c, tick);
        if (lifts(cand)) return liftable(p, s, cand, v, platform, c, tick);
        return windUp(cand) && !headroom(p, tick) ? RouteScorer.Verdict.no("noHeadroom") : v;
    }

    // ROUTELUNGE1228
    private static RouteScorer.Verdict lane(ServerPlayer p, Snapshot s, Snapshot.LiftView.Dash step, long tick) {
        if (step == null) return RouteScorer.Verdict.no("lunge:missing");
        if (!FlightRoutes.probeSlot(p.level(), tick)) return RouteScorer.Verdict.DEFERRED;
        if (!s.self.pos.equals(step.start()) && (!FlightRoutes.clear(p, s.self.pos, step.start())
                || !PearlCrossing.safeFootprint(p, step.start(), 0))) return RouteScorer.Verdict.no("lunge:setup");
        if (!FlightRoutes.clear(p, step.start(), step.stop()) || !PearlCrossing.safeFootprint(p, step.end(), 0)
                || !PearlCrossing.safeFootprint(p, step.stop(), 0)) return RouteScorer.Verdict.no("lunge:lane");
        if (step.jump()) {
            Vec3 peak = new Vec3(0, Primitives.JUMP_PEAK, 0);
            if (!PearlCrossing.safeFootprint(p, step.touch(), 0)
                    || !FlightRoutes.clear(p, step.start().add(peak), step.end().add(peak))) return RouteScorer.Verdict.no("lunge:jump");
        }
        return RouteScorer.Verdict.ok(null);
    }

    // BUILDGLIDE1228
    private RouteScorer.Verdict buildPath(ServerPlayer p, Candidate cand, RouteContext c, long tick) {
        if (!buildAdmission.grant(p.level(), tick)) return RouteScorer.Verdict.DEFERRED;
        Vec3 base = BuildGlide.top(c.from, 0), top = BuildGlide.top(c.from, (int) cand.span());
        return FlightRoutes.buildGlide(p, base, top, c.goal) ? RouteScorer.Verdict.ok(null) : RouteScorer.Verdict.no("pillar:launch");
    }

    void beginBuild(BuildOrder order, Vec3 from, Candidate cand, long tick) {
        ascent = new Ascent(order, BuildGlide.top(from, (int) cand.span()), from.y(), tick + MoveIntent.FAIL_TTL);
    }

    public Vec3 buildVia() {
        return ascent == null ? null : ascent.top();
    }

    public void buildProgress(BuildOrder order, Vec3 dest, Vec3 at, boolean grounded, int blocks, UUID id, long tick) {
        var a = ascent;
        if (a == null) return;
        var plan = intent.plan();
        if (plan == null || plan.chosen().kind() != MeansKind.BUILD_GLIDE || !a.order().equals(order) || !MoveIntent.sameGoal(plan.goal(), dest)) {
            stop(id, tick, "pillar:order");
            return;
        }
        Vec3 top = a.top();
        boolean here = grounded && Math.floor(at.x()) == Math.floor(top.x()) && Math.floor(at.z()) == Math.floor(top.z());
        boolean ready = here && Math.abs(at.y() - top.y()) < 0.01;
        String why = tick >= a.until() ? "timeout" : flight != null && !ready ? "left" :
                grounded && !ready && blocks < Math.ceil(top.y() - at.y() - 0.01) ? "stock" : null;
        if (why != null) {
            intent.fail("pillar:" + why, tick);
            release(id);
            return;
        }
        if (here && at.y() > a.high()) ascent = new Ascent(order, top, at.y(), tick + MoveIntent.FAIL_TTL);
        if (ready) {
            flight = MeansKind.BUILD_GLIDE;
            flightVia = plan.chosen().via();
            flightDetail = plan.chosen().detail();
        }
    }

    /** B3-2b：从地上竖直起飞的鞘翅候选（烟花直飞 / 台面爬升；短程跳、风弹滑翔自己找沿口 / 起跳垫） */
    static boolean lifts(Candidate cand) {
        return cand.kind() == MeansKind.ELYTRA && ("direct".equals(cand.detail()) || "climb".equals(cand.detail()));
    }

    // replay_fix_1121 A4
    static boolean windUp(Candidate cand) {
        return cand.kind() == MeansKind.WIND_GLIDE && "wind".equals(cand.detail());
    }

    // replay_fix_1121 A4
    private boolean headroom(ServerPlayer p, long tick) {
        boolean ok = p.level().noCollision(p, p.getBoundingBox().expandTowards(0, io.github.noncontextual.playerecho.brain.control.route.Primitives.windPeak(1), 0));
        if (!ok) trace(tick, "verify WIND_GLIDE/wind infeasible noHeadroom");
        return ok;
    }

    /** 本次决策里验过的起飞格（按候选 detail） */
    private final java.util.Map<String, Vec3> takeoffs = new java.util.HashMap<>(), walks = new java.util.HashMap<>();

    /**
     * B3-2b（o11_batch3_interfaces §B3-2「11-21 二次落地」）：起飞格与台面落点是这条候选可不可行的事实，打分时就验（不行 = INFEASIBLE，换下一个），
     * 不再选中后由执行层 WALKOUT 落空、命令层退避。爬升要有 LiftProbe 的台面落点（platform）；起飞格 = LiftProbe.takeoffSpot（与 wemmbu 同一搜索，C4，
     * follow_combat_1208 §8），头顶条件同 s.lift.clear；走过去的 tick 计入 T
     */
    private RouteScorer.Verdict liftable(ServerPlayer p, Snapshot s, Candidate cand, RouteScorer.Verdict v, Vec3 platform, RouteContext c, long tick) {
        boolean climb = "climb".equals(cand.detail());
        if (climb && platform == null) {
            trace(tick, "verify " + cand.kind() + "/climb infeasible no-platform");
            return RouteScorer.Verdict.no("no-platform");
        }
        // W4-E
        double rise = climb ? FollowLift.climbTarget(platform.y(), p.getY(), true, LiftProbe.CLIMB_ABOVE) - p.getY() : 0;
        int flight = s.mace.climbFlight();
        Vec3 here = new Vec3(p.getX(), p.getY(), p.getZ());
        var none = io.github.noncontextual.playerecho.brain.control.route.Primitives.ClimbCost.NONE;
        var cost = none;
        Vec3 at = LiftProbe.openable(p, p.getBoundingBox()) && LiftProbe.climbCost(p, p.getBoundingBox(), rise, flight) == none ? here : null;
        double walk = 0;
        if (at == null) {
            var spot = LiftProbe.takeoffSpot(p, io.github.noncontextual.playerecho.brain.data.NullTuning.get().nav,
                    io.github.noncontextual.playerecho.brain.control.route.Primitives.climbApex(rise, flight), io.github.noncontextual.playerecho.brain.control.route.Goals.TAKEOFF_REACH);
            if (spot != null) {
                at = spot.feet();
                walk = io.github.noncontextual.playerecho.brain.control.route.Primitives.time(io.github.noncontextual.playerecho.brain.control.route.Primitives.Prim.SPRINT, Math.max(0, spot.steps()), c);
            }
        }
        if (at == null) {
            if (!LiftProbe.openable(p, p.getBoundingBox())) {
                trace(tick, "verify " + cand.kind() + "/" + cand.detail() + " infeasible no-room");
                return RouteScorer.Verdict.no("no-room");
            }
            at = here;
            cost = LiftProbe.climbCost(p, p.getBoundingBox(), rise, flight);
            if (!cost.reaches()) {
                trace(tick, "verify " + cand.kind() + "/" + cand.detail() + " infeasible ceiling-below-target");
                return RouteScorer.Verdict.no("ceiling");
            }
        }
        trace(tick, "verify " + cand.kind() + "/" + cand.detail() + " takeoff " + at + " ceiling +" + cost.extraTicks() + "t +" + cost.extraRockets() + "r");
        if (intent.failedFrom(cand.kind(), cand.detail(), at, tick)) {
            trace(tick, "verify " + cand.kind() + "/" + cand.detail() + " infeasible failed-takeoff " + at);
            return RouteScorer.Verdict.no("failed-takeoff");
        }
        takeoffs.put(cand.detail(), at);
        if (at != here) walks.put(cand.detail(), at);
        io.github.noncontextual.playerecho.brain.control.route.Features f = v.revised() == null ? cand.features() : v.revised();
        if (cost == none && walk == 0 || f == null) return v;
        return RouteScorer.Verdict.ok(f.delayed(cost.extraTicks() + walk,
                cost.extraRockets() * RouteParams.WASTED_ROCKET_TICKS, cost.extraRockets()));
    }

    static boolean pearl(MeansKind k) {
        return k == MeansKind.PEARL || k == MeansKind.WIND_PEARL;
    }

    static PearlLanding.Method method(MeansKind k) {
        return k == MeansKind.PEARL ? PearlLanding.Method.DIRECT : PearlLanding.Method.WIND_THEN_PEARL;
    }

    /** 本次决策里验过、扔得出去的珍珠候选 → 它的落点区（选中就直接交给执行层，不再另建） */
    private final java.util.Map<String, PearlLanding> verified = new java.util.HashMap<>();

    /**
     * 珍珠候选的精确可行性（RouteScorer.Verifier，§2.7）：按执行层的口径建落点区（PearlCrossing.bank）、跑执行层的起手判断（TravelPearl.feasible：
     * 弹道解得出、放得了手、风弹做法的起跳垫 / 头顶 / 空中解）。不行 = INFEASIBLE、换下一个候选，不再选中后 begin 不起手（11-21 ko：选中的 12 次珍珠 8 次 begin 拒绝）
     */
    private RouteScorer.Verdict throwable(ServerPlayer p, Snapshot s, Vec3 ally, Candidate cand, RouteContext c, Affordances a, long tick) {
        PearlLanding bank = PearlCrossing.bank(p, cand.via(), ally, revision + 1);
        int why = bank == null ? -1 : TravelPearl.feasible(s, bank, method(cand.kind()), terrain(p), (q, margin) -> PearlCrossing.safeFootprint(p, q, margin));
        trace(tick, "verify " + cand.kind() + "@" + cand.via() + (why == 0 ? " ok" : " infeasible " + (why < 0 ? "no-bank" : "refused=" + why)));
        if (why != 0) return RouteScorer.Verdict.no(why < 0 ? "no-bank" : "refused=" + why);
        // W3-5
        io.github.noncontextual.playerecho.brain.control.route.Features f = RouteScorer.means(cand.kind()).check(cand, bank.feet(), c, a);
        if (!f.feasible()) return RouteScorer.Verdict.no("no-arc");
        revision++;
        verified.put(cand.kind() + "@" + cand.via(), bank);
        return RouteScorer.Verdict.ok(f);
    }

    private io.github.noncontextual.playerecho.brain.mech.PearlTerrain terrain;

    private io.github.noncontextual.playerecho.brain.mech.PearlTerrain terrain(ServerPlayer p) {
        if (terrain == null) terrain = new io.github.noncontextual.playerecho.brain.mech.PearlTerrain(() -> body);
        body = p;
        return terrain;
    }

    private ServerPlayer body;

    /** 选中珍珠、落点区还没建：建（算力额度由调用方给）；建不出可站区 = 这个落点失败（进失败记忆，下一次决策换别的） */
    public boolean wantsBank() {
        return crossingFor != null && crossing == null;
    }

    public void bank(ServerPlayer p, Vec3 ally, long tick) {
        crossing = PearlCrossing.bank(p, crossingFor, ally, ++revision);
        if (crossing == null) {
            intent.fail("no-bank", tick);
            trace(tick, "no bank at " + crossingFor);
            release(p.getUUID());
        } else {
            trace(tick, "bank " + crossing.feet() + " cells=" + crossing.bank().size());
        }
    }

    /**
     * 珍珠、风弹珍珠、风弹跳和门按候选格预约。鞘翅的落点由 FlightRoutes 排航线时避让已占的支撑格。
     * 按沟搭桥（EditPath gapN）= 沟对岸那格的桥头 BRIDGE_HEAD；其余（走路、整条已搜出的路）没有可数的共享资源，等待 0
     */
    public static Reservations.Resource resourceOf(String world, Candidate c) {
        if (c.via() == null) return null;
        int x = (int) Math.floor(c.via().x()), y = (int) Math.floor(c.via().y() + 0.01), z = (int) Math.floor(c.via().z());
        return switch (c.kind()) {
            case PEARL, WIND_PEARL, WIND_JUMP, GATE -> Reservations.Resource.of(Reservations.Kind.LANDING, world, x, y, z);
            case EDIT_PATH -> c.detail() != null && c.detail().startsWith("gap") ? Reservations.Resource.of(Reservations.Kind.BRIDGE_HEAD, world, x, y, z) : null;
            default -> null;
        };
    }

    /** 候选的 T 加上 table 里这份资源的预计等待（asker 自己在队里只数前面的） */
    public static RouteScorer.WaitTerm waitIn(Reservations table, String world, UUID asker, long now) {
        return c -> {
            Reservations.Resource r = resourceOf(world, c);
            return r == null ? 0 : table.expectedWait(r, asker, now);
        };
    }

    private void hold(UUID id, String world, Candidate ch, long tick) {
        Reservations.Resource r = resourceOf(world, ch);
        if (r != null) Reservations.get().reserve(r, id, tick, 2 * Affordances.PERIOD);
    }

    private void trace(long tick, String what) {
        if (GroundIntent.TRACE) LOG.info("[m0-travel] who={} t={} {}", who, tick, what);
    }
}
