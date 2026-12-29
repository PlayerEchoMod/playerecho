package io.github.noncontextual.playerecho.unit;

import io.github.noncontextual.playerecho.brain.control.route.MeansKind;
import io.github.noncontextual.playerecho.brain.control.route.MoveIntent;
import io.github.noncontextual.playerecho.brain.mech.McBlockGrid;
import io.github.noncontextual.playerecho.kits.EquipmentEscrow;
import io.github.noncontextual.playerecho.brain.control.route.Primitives;
import io.github.noncontextual.playerecho.move.RouteInputs;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.move.ColumnClimb;
import io.github.noncontextual.playerecho.move.DescendChoice;
import io.github.noncontextual.playerecho.move.FlightPlanAdmission;
import io.github.noncontextual.playerecho.move.FlightRoutes;
import io.github.noncontextual.playerecho.move.GroundIntent;
import io.github.noncontextual.playerecho.move.LiftProbe;
import io.github.noncontextual.playerecho.move.ShadowHost;
import io.github.noncontextual.playerecho.move.TravelIntent;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.input.InputTick;
import io.github.noncontextual.playerecho.brain.core.Dbg;
import io.github.noncontextual.playerecho.input.InputSession;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.perception.ItemFacts;
import io.github.noncontextual.playerecho.brain.skill.mobility.Descend;

/** 赶路里要不要飞、怎么飞：选手段、排航线、挑落点，写进快照的 lift 视图 */
public final class FlightIntake {
    private final Soldier host;

    FlightIntake(Soldier host) {
        this.host = host;
    }

    /** Obstacle sensing and braking still run each decision. Reuse only the broad landing search. */
    Vec3 routeSafety(Vec3 from, long tick) {
        var world = host.p.level();
        if (safetyWorld != world || tick - safetyAt >= LIFT_REGOAL || from.sub(safetyFrom).length() > 6
                || safetyLanding != null && !FlightRoutes.stillSafe(host.p, from, safetyLanding)) {
            safetyLanding = FlightRoutes.safety(host.p);
            safetyWorld = world;
            safetyAt = tick;
            safetyFrom = from;
        }
        return safetyLanding;
    }

    /** 飞上高处的落点每隔几 tick 重选一次（飞行中不重选，FollowLift 起飞时记下自己的落点） */
    static final int LIFT_REGOAL = 10;
    Vec3 liftGoal;
    final FlightPlanAdmission platformAdmission = new FlightPlanAdmission();
    final FlightPlanAdmission crossingAdmission = new FlightPlanAdmission();
    /** O11 M0 第 2a 段：珍珠 / 风弹跳 / 地面 / 水桶由选路打分经 MoveIntent 定（TravelIntent，登记表 #40-#43） */
    final TravelIntent travel = new TravelIntent();
    private PortalFollow.Departure gateWait;
    final DescendChoice descendChoice = new DescendChoice();
    /** I9：M0 的终点与用途（起手后执行到收尾） */
    Vec3 m0Dest;
    /** W5R-I1 */
    boolean m0Anchor;
    io.github.noncontextual.playerecho.brain.control.route.Situation m0Purpose;
    io.github.noncontextual.playerecho.brain.control.route.MoveIntent.Lift liftSnap;
    /** I9；W3 R3 L1；K1a */
    io.github.noncontextual.playerecho.brain.control.route.Goals.Goal m0Goal(long tick, boolean hold) {
        var g = io.github.noncontextual.playerecho.brain.control.route.Goals.goalOf(host.u);
        if (g != null && g.source() == io.github.noncontextual.playerecho.brain.control.route.Goals.Source.TAKEOFF) g = host.u.goals.current();
        return g == null || !io.github.noncontextual.playerecho.brain.control.route.MoveIntent.goalLive(host.u.goals.setAt(), tick, hold) || !WorldScope.id(host.p).equals(g.world()) ? null : g;
    }

    /** I3 */
    io.github.noncontextual.playerecho.brain.control.route.MoveIntent.Lift liftSnap() {
        boolean active = host.mace.lift.active(), ground = host.p.onGround(), gliding = host.p.isFallFlying();
        String phase = active ? host.mace.lift.state() : "idle";
        var l = liftSnap;
        if (l == null || l.active() != active || l.onGround() != ground || l.gliding() != gliding || !l.phase().equals(phase))
            liftSnap = l = new io.github.noncontextual.playerecho.brain.control.route.MoveIntent.Lift(active, phase, ground, gliding);
        return l;
    }

    net.minecraft.server.level.ServerLevel platformWorld;
    long platformCell;
    Vec3 safetyLanding, safetyFrom;
    long safetyAt = Long.MIN_VALUE / 2;
    net.minecraft.server.level.ServerLevel safetyWorld;
    Object liftTask;
    Vec3 revokedLanding;
    long revokeProbeAt = Long.MIN_VALUE / 2;
    /** W3 R3 L3：出走廊时存活前视的上一次结果（没轮到额度沿用） */
    boolean probedClear = true;
    /** W3 R3 L3：战斗俯冲线（按事件重排，额度同航线规划） */
    io.github.noncontextual.playerecho.brain.core.DiveLine diveLine;
    final FlightPlanAdmission diveAdmission = new FlightPlanAdmission();
    long liftGoalAt = Long.MIN_VALUE / 2;
    /** 调试（-Dplayerecho.debug）：这一 tick 跟随起飞判断的全部输入与结果（GameTest 读）；关调试时不写 */
    public String liftTrace = "-";
    /**
     * 跟随时飞上高处（MACE.md §4.11b）：首领比自己高出 VERTICAL 以上时选台面上的落点，命令层要飞（够不着、站定）时交给 FollowLift；
     * 能不能飞（有做法、落空不到 3 次）每 tick 告诉命令层，不能飞才报"到不了"
     */
    long routeEtaAt = Long.MIN_VALUE / 2;
    int routeEtaFor = Integer.MIN_VALUE;
    double routeEtaT = Double.NaN;
    private Vec3 routeGoal;

    // ROUTEREACH1228
    void routeEta(Snapshot s, long tick) {
        var t = s.target();
        s.routeWalk = s.routeEta = Double.NaN;
        if (t == null || s.combatDefendOnly || !t.visible || t.inReach || !s.self.onGround) return;
        s.routeWalk = GroundIntent.chaseTicks(host.u.nav(), t.id, s.self.pos, t.pos, tick);
        if (t.id != routeEtaFor || tick - routeEtaAt >= ROUTE_ETA_EVERY) {
            boolean wings = (s.mace.wearingElytra || s.mace.elytraHotbar >= 0 || s.mace.elytraInv >= 0) && s.mace.elytraUsable;
            routeEtaT = TravelIntent.etaTo(host.p, s, host.u.habits.profile(), t.pos, ItemFacts.blockCount(host.p), wings,
                    io.github.noncontextual.playerecho.brain.skill.style.AttackUtility.HORIZON, tick);
            routeEtaFor = t.id;
            routeGoal = t.pos;
            routeEtaAt = tick;
        }
        if (MoveIntent.sameGoal(routeGoal, t.pos)) s.routeEta = routeEtaT;
    }

    static final int ROUTE_ETA_EVERY = 10;
    void liftView(Snapshot s, long tick) {
        var motor = BotInput.of(host.p).aim;
        s.lift.flightTurnTicks = motor == null ? null : motor::turnTicks;
        s.lift.turnLeft = motor == null ? null : motor::left;
        var cmd = host.u.command;
        s.lift.returnRetries = cmd.returnRetries();
        Object task = host.u.movementTask(host.p);
        s.lift.taskKey = task;
        cmd.flightTask(task);
        s.lift.contextKey = host.p.level();
        s.lift.lifeKey = host.u.incarnation;
        if (task != liftTask) {
            if (liftTask != null) {
                host.mace.lift.revoke();
                host.u.nav().flightDone();
            }
            liftTask = task;
            travel.stop(host.u.id, tick, "task");
            revokedLanding = null; revokeProbeAt = Long.MIN_VALUE / 2;
            liftGoal = null; platformWorld = null; safetyWorld = null; LiftProbe.release(host.u.id);
        }
        Vec3 leader = cmd.leader();
        if (leader == null) leader = cmd.rememberedLeader(WorldScope.id(host.p));
        s.lift.leader = leader;
        boolean calling = BotUnit.glide.caller(host.u, host.p) != null;
        var order = host.u.order();
        // O11 §2.8 / K1b：交战技能已认领身体时，M0 不为 ATTACK 终点做赶路决策
        boolean combatClaimed = host.mace.slot.busy() || host.escape.busy();
        // K1a：FollowLift 准备/执行期间 navTo 暂停刷新，目标意图仍有效时保留终点
        var curGoal = host.u.goals.current();
        var curPurpose = curGoal == null ? null : io.github.noncontextual.playerecho.brain.control.route.MoveIntent.purpose(curGoal.source(), combatClaimed);
        boolean followOn = order != null && io.github.noncontextual.playerecho.brain.control.route.MoveIntent.followLive(order.move(), cmd.wantsLift());
        boolean intentValid = curPurpose == io.github.noncontextual.playerecho.brain.control.route.Situation.FOLLOW
                ? followOn && (!io.github.noncontextual.playerecho.brain.control.route.MoveIntent.aimsAtAnchor(curGoal.source()) || leader != null)
                : curPurpose == io.github.noncontextual.playerecho.brain.control.route.Situation.CHASE && s.target() != null;
        boolean liftHold = !calling && intentValid && (host.mace.lift.active() || travel.pendingLift());
        // I9 / W3-1
        var goal = m0Goal(tick, liftHold);
        if (calling) goal = null;
        // W5R-I2
        if (goal != null && io.github.noncontextual.playerecho.brain.control.route.MoveIntent.aimsAtAnchor(goal.source()) && !followOn && !host.mace.lift.active()) goal = null;
        var purpose = goal == null ? null : io.github.noncontextual.playerecho.brain.control.route.MoveIntent.purpose(goal.source(), combatClaimed);
        if (purpose != null) {
            // W3 R3 L1；W5R-I1
            if (!host.mace.lift.active()) m0Anchor = io.github.noncontextual.playerecho.brain.control.route.MoveIntent.anchorTrip(goal.source(), leader, goal.at(), s.self.pos);
            m0Dest = m0Anchor && leader != null ? leader : goal.at();
            m0Purpose = purpose;
        } else if (!host.mace.lift.active() && !(travel.gate != null
                && (goal != null && goal.source() == io.github.noncontextual.playerecho.brain.control.route.Goals.Source.PORTAL || PortalFollow.inside(host.p)))) {
            // gate_network_1210 §11.3：走进选中的入口门时寻路目标换成门格（PORTAL），站进门框后停步不再续目标；这一程的终点照旧，不算换了任务
            m0Dest = null;
            m0Purpose = null;
        }
        boolean travelOrder = m0Dest != null;
        boolean chase = m0Purpose == io.github.noncontextual.playerecho.brain.control.route.Situation.CHASE;
        s.lift.chase = chase;
        Vec3 dest = travelOrder ? m0Dest : leader;
        // W3-1
        s.lift.retryAllowed = travelOrder || cmd.flightRetryAllowed(tick);
        boolean retryAllowed = host.mace.lift.active() || s.lift.retryAllowed;
        var lift = liftSnap();
        host.u.nav().lift(lift);
        descendChoice.lift = lift;
        // B3-2：追敌时高台落点围着敌人本身找（攻击起点 approachPoint 可能是台边的空中）
        Vec3 platformAt = chase && s.target() != null ? s.target().pos : dest;
        boolean high = platformAt != null && platformAt.y() - host.p.getY() >= io.github.noncontextual.playerecho.brain.core.CommandLayer.VERTICAL;
        // 上一 tick 的短程跳标记不能带进这一 tick 的 equipped（FollowLift.method 认 glideOnly）
        s.lift.hop = false; s.lift.glideOnly = false;
        s.lift.hopOnPlan = host.mace.lift.hopOnPlan();
        boolean following = order != null && (order.mode() == io.github.noncontextual.playerecho.brain.core.CommandLayer.Mode.FOLLOW
                || order.mode() == io.github.noncontextual.playerecho.brain.core.CommandLayer.Mode.REGROUP);
        // 道具只作可行性；只在背包主区的鞘翅 / 推进烟花也算（FollowLift.method，起飞前由统一前奏取，hotbar_v2 §1）
        boolean equipped = io.github.noncontextual.playerecho.brain.skill.mace.FollowLift.method(s, s.self.pos) == io.github.noncontextual.playerecho.brain.skill.mace.FollowLift.Method.ELYTRA
                && host.u.habits.profile().num("tier.glide", 0) >= 1 && host.u.habits.profile().required("tier.firework") >= 1;
        // 鞘翅能用（穿着 / 快捷栏 / 背包）、过了滑翔熟练度门：没有烟花也能走纯滑翔的短程跳（作者 2026-11-17）
        boolean wings = (s.mace.wearingElytra || s.mace.elytraHotbar >= 0 || s.mace.elytraInv >= 0) && s.mace.elytraUsable
                && host.u.habits.profile().num("tier.glide", 0) >= 1;
        if ((!high || !retryAllowed) && !host.mace.lift.active()) {
            liftGoal = null;
            platformWorld = null;
            LiftProbe.release(host.u.id);
        } else if (platformAt != null && !host.mace.lift.active()) {
            long cell = net.minecraft.core.BlockPos.containing(platformAt.x(), platformAt.y() + .01, platformAt.z()).asLong();
            if (!WorldScope.same(host.p, platformWorld) || cell != platformCell || tick - liftGoalAt >= LIFT_REGOAL) {
                // B3-2b：只换了时间（同一世界、同一格）没拿到额度时留着上一次的落点（额度不决定选什么，§2.7）
                if (!WorldScope.same(host.p, platformWorld) || cell != platformCell) liftGoal = null;
                if (platformAdmission.grant(host.p.level(), tick)) {
                    liftGoal = LiftProbe.goal(host.p, platformAt, tick);
                    platformWorld = host.p.level();
                    platformCell = cell;
                    liftGoalAt = tick;
                }
            }
        }
        var flight = ContentRegistry.followFlight();
        double horiz = leader == null ? 0 : leader.sub(s.self.pos).horizontalLength();
        boolean sameWorldLeader = host.master != null && host.master.isAlive() && WorldScope.same(host.master, host.p);
        s.lift.followLeader = sameWorldLeader ? host.master.getUUID() : null;
        boolean liveLeader = !calling && cmd.leader() != null && sameWorldLeader && cmd.hunt() == null
                && (host.u.view.none() || host.u.view.anchor() == io.github.noncontextual.playerecho.brain.core.OrderView.Anchor.LEADER);
        // 执行层上一次的结果先回给 M0（落地了就不再拿旧计划要航线）
        travel.observe(host.mace.lift.lastEnd(), host.u.id, tick);
        // BUILDGLIDE1228
        int travelTarget = chase ? s.target() == null ? -1 : s.target().id : sameWorldLeader ? host.master.getId() : 0;
        TravelIntent.BuildOrder build = null;
        boolean building = travel.buildVia() != null && !host.mace.lift.active();
        if (travelOrder && wings && !host.mace.lift.active() && (building || travel.beat(host.p, tick))
                && (!chase || s.target() != null) && !BotInput.of(host.p).standLock && !EquipmentEscrow.held(host.p)
                && (cmd.groundEdits() || travel.flight == MeansKind.BUILD_GLIDE) && McBlockGrid.placeAllowed.test(host.p))
            build = TravelIntent.BuildOrder.of(goal, travelTarget);
        if (building) {
            int stock = s.self.onGround && s.self.pos.y() < travel.buildVia().y() ? ItemFacts.blockCount(host.p) : 0;
            travel.buildProgress(build, dest, s.self.pos, s.self.onGround, stock, host.u.id, tick);
        }
        boolean hard = !chase && (cmd.wantsLift() || cmd.returnTries.cantReturn()) || host.u.nav().flightFallback((int) tick);
        // 起飞以后执行到收尾（中途改成追敌 / 换了锚点也不撤掉正在飞的这次；§2.8 交接靠认领，不靠撤销）
        MeansKind chosen = travelOrder || host.mace.lift.active() ? travel.flight : null;
        boolean buildGlide = chosen == MeansKind.BUILD_GLIDE;
        boolean flyChosen = chosen != null, windGlide = flyChosen && travel.windGlide(), edgeGlide = buildGlide
                || chosen == MeansKind.ELYTRA && "hop".equals(travel.flightDetail) || chosen == MeansKind.WIND_GLIDE && !windGlide;
        // 航线形状（不是飞不飞）：烟花直飞 40 格以上按跟飞首领的长航线排（首领挪了重排、换了首领撤销）
        // CALL1226
        boolean homing = calling && sameWorldLeader;
        boolean compact = flyChosen && "direct".equals(travel.flightDetail) && dest != null && Vec3.horizontalDistance(dest, s.self.pos) < FlightRoutes.MIN_LEG;
        boolean longFollow = !chase && !compact && (homing || chosen == io.github.noncontextual.playerecho.brain.control.route.MeansKind.ELYTRA) && horiz >= FlightRoutes.MIN_LEG;
        s.lift.longFollow = longFollow;
        s.lift.windGlide = windGlide;
        boolean preferred = dest != null && (calling && horiz >= FlightRoutes.MIN_LEG || flyChosen);
        // 选了飞的兵在地上时直接飞（C7），桥头排队、往上垫的路不挡 M0 的选择；号角召来（N20）身边有怪也起飞
        boolean flyNow = host.p.onGround() && flyChosen;
        boolean requested = io.github.noncontextual.playerecho.brain.core.BridgeFlight.requested(retryAllowed, following || travelOrder, equipped, calling,
                !chase && io.github.noncontextual.playerecho.brain.core.FollowFlight.engaged(flight, s.targets), host.u.nav().queued((int) tick), host.u.nav().climbing((int) tick), flyNow,
                !travelOrder && hard, preferred, flyChosen);
        // 航线怎么排按选中的做法：风弹纯滑翔 → windGlide；沿口滑下 / 烟花短程跳 → 短程跳（只从坑沿 / 栏杆后起飞）；烟花直飞、号角、其余 → 常规航线
        int minLeg = calling ? FlightRoutes.MIN_LEG : windGlide ? FlightRoutes.WIND_GLIDE_LEG : edgeGlide ? FlightRoutes.MIN_LEG_GAP
                : compact ? FlightRoutes.MIN_LEG_DIRECT : FlightRoutes.MIN_LEG;
        boolean track = !buildGlide && !chase && (homing || liveLeader && following && !io.github.noncontextual.playerecho.brain.core.FollowFlight.engaged(flight, s.targets))
                && host.mace.lift.canTrack(s.lift.followLeader) && host.p.isFallFlying() && equipped;
        // W3-8：偏离事实（只比计划，不读世界）；出了走廊 / 过期交排航线从当前位置重出
        var flownPlan = host.mace.lift.cruising() ? host.mace.lift.flownPlan() : null;
        boolean offPlan = flownPlan != null && host.p.isFallFlying() && flownPlan.replanWorthy(s.self.pos, tick);
        s.lift.route = host.u.nav().flight(host.p, dest, tick, requested, host.mace.lift.active(), calling ? 192 : 96, minLeg, equipped && !buildGlide && chosen != MeansKind.WIND_GLIDE,
                longFollow || track, track, (homing || liveLeader) && !host.master.onGround(), offPlan);
        s.lift.plan = host.u.nav().flightPlan();
        travel.routed(requested && !host.mace.lift.active(), s.lift.route.isEmpty(), host.u.nav().flightPlanWhy(), s.self.pos, !buildGlide && high && liftGoal != null, host.u.id, tick);
        travel.hopMode(s.lift, chosen, minLeg, equipped, host.p.getX(), host.p.getZ());
        if (InputSession.debug && tick % 20 == 0 && (flyChosen || requested || hard))
            ModLog.LOG.info("[lift] {} req={} chosen={}/{} retry={} follow={} equip={}(wear={} hot={} usable={} fw={}) engaged={} queued={} climbing={} preferred={} hard={} primary={} leader={} horiz={} minLeg={} route={} why={}",
                    host.p.getName().getString(), requested, chosen, travel.flightDetail, retryAllowed, following, equipped, s.mace.wearingElytra, s.mace.elytraHotbar, s.mace.elytraUsable, s.mace.fireworks,
                    io.github.noncontextual.playerecho.brain.core.FollowFlight.engaged(flight, s.targets), host.u.nav().queued((int) tick), host.u.nav().climbing((int) tick), preferred,
                    hard, s.primary, leader, Math.round(horiz), minLeg, s.lift.route.size(), host.u.nav().flightPlanWhy());
        // 诊断（群 N21 过河不飞也不游）：每 tick 的起飞判断全量，GameTest 读 shadow.liftTrace；每决策一个长字符串，只在 dev diag 下拼（tick_profile.md §15 A）
        if (Dbg.diag())
            liftTrace = "req=" + requested + " retry=" + retryAllowed + " follow=" + following + " move=" + (order != null && order.move()) + " equip=" + equipped
                    + "(wear=" + s.mace.wearingElytra + " hot=" + s.mace.elytraHotbar + " usable=" + s.mace.elytraUsable + " fw=" + s.mace.fireworks
                    + " tierGlide=" + host.u.habits.profile().num("tier.glide", 0) + " tierFw=" + host.u.habits.profile().required("tier.firework") + ")"
                    + " chosen=" + chosen + "/" + travel.flightDetail + " preferred=" + preferred + "(wings=" + wings + " noRoad=" + host.u.nav().noRoad((int) tick) + ") hop=" + s.lift.hop
                    + " glideOnly=" + s.lift.glideOnly + " windGlide=" + windGlide + " flyNow=" + flyNow
                    + " engaged=" + io.github.noncontextual.playerecho.brain.core.FollowFlight.engaged(flight, s.targets) + " calling=" + calling
                    + " queued=" + host.u.nav().queued((int) tick) + " climbing=" + host.u.nav().climbing((int) tick) + " fallback=" + host.u.nav().flightFallback((int) tick)
                    + " cantReturn=" + cmd.returnTries.cantReturn() + " wantsLift=" + cmd.wantsLift() + " horiz=" + Math.round(horiz * 10) / 10.0 + " road=" + host.u.nav().pathRemaining()
                    + " route=" + s.lift.route.size() + " routeWhy=" + host.u.nav().flightPlanWhy() + " lift=" + host.mace.lift.state() + " primary=" + s.primary;
        // A preflighted airborne entry needs a brief equip/open-wing window before fall rescue takes over.
        s.lift.airEntry = calling && BotUnit.glide.airEntry(host.u, tick) && !s.lift.route.isEmpty()
                && (!host.mace.lift.active() || host.mace.lift.launching());
        if(s.lift.airEntry)BotUnit.glide.openingObserved(host.u,host.p,tick);
        // 起飞：选中鞘翅族且航线排好了（近处高台没有航线时飞到 LiftProbe 挑的台面落点）；不经 M0 的兵（号角、不在跟随活首领）照旧看命令层够不着高处
        boolean flightWanted = retryAllowed && (!travelOrder && cmd.wantsLift() || requested && (!s.lift.route.isEmpty() || flyChosen && !buildGlide && high && liftGoal != null));
        // O11 M0（TravelIntent）：过地形手段由选路打分选、经 MoveIntent 定；不看交战（作者 §9-6：追敌 / 交战中也可扔珍珠）、
        // 不看首领高差与地面路要不要放块（旧珍珠门 LS:1118-1143 作废）；鞘翅能用的兵与没鞘翅的兵同一个决策（11-21 起鞘翅族在候选里）
        // §2.8：下砸认领了身体（FollowLift 把航线让给下砸）到落地这段不另起决策；放手时离旧计划 ≤ 2 格续用，否则重选
        travel.combat(host.mace.lift.yieldedAt(), InputTick.motionFact(host.p), host.u.id, tick);
        if (GroundIntent.TRACE && travel.beat(host.p, tick))
            ModLog.LOG.info("[m0-travel-gate] who={} t={} order={} leader={} following={} calling={} hunt={} move={} active={} retry={} ground={} yielded={} chase={} high={} platform={} target={} goal={}@{} m0={}", host.p.getName().getString(), tick,
                    order == null ? null : order.mode(), leader != null, following, calling, cmd.hunt() != null, order != null && order.move(), host.mace.lift.active(), retryAllowed, host.p.onGround(), travel.yielded(), chase, high, liftGoal, s.target() == null ? null : s.target().pos,
                    host.u.goals.current() == null ? null : host.u.goals.current().source(), host.u.goals.setAt(), m0Purpose);
        // climb_back §2 / C4 / K3：ColumnClimb 活跃段内 M0 让出决策权，不另起 TravelIntent 覆盖攀爬
        var colPhase = host.u.nav().columnClimb().phase();
        boolean colYield = io.github.noncontextual.playerecho.brain.control.route.MoveIntent.yieldsToClimb(chase, wings,
                colPhase != ColumnClimb.Phase.IDLE && colPhase != ColumnClimb.Phase.TOP && colPhase != ColumnClimb.Phase.YIELD);
        if ((!travelOrder || colYield) && !host.mace.lift.active())
            travel.stop(host.u.id, tick, GroundIntent.TRACE ? colYield ? "column:" + colPhase : goal == null ? "no-goal@" + host.u.goals.setAt() + (host.u.goals.current() == null ? "" : ":" + host.u.goals.current().source()) : "purpose:" + goal.source() : null);
        // gate_network_1210 §11.3：已站进选中的入口门、等原版传送时不重选（重选换成走路会把兵从门里拉出来）
        else if (!building && !host.mace.lift.active() && retryAllowed && !travel.yielded() && !(travel.gate != null && PortalFollow.inside(host.p)) && travel.beat(host.p, tick) && TravelIntent.canDecide(s))
            travel.decide(host.p, s, host.u.habits.profile(), dest, leader, m0Purpose, host.u.nav(), io.github.noncontextual.playerecho.brain.perception.ItemFacts.blockCount(host.p), wings, hard,
                    high ? liftGoal : null, lift, tick,
                    chase && equipped ? host.mace.lift.chaseBalance(s, dest) : 0, build, travelTarget, goal != null && goal.replaceable());
        // replay_fix_1121 A4
        String travelWorld = goal == null ? null : goal.world();
        if (!host.mace.lift.active()) travel.checkWind(s, dest, travelWorld, travelTarget, host.u.id, tick);
        Vec3 mouth = travel.mouthGoal(s.self.pos, tick, dest, s.self.onGround, wings, equipped, travelWorld, host.u.nav());
        // gate_network_1210 §3：选中自家门 = 途经入口门方块，寻路放行那扇门的门方块
        // GATEFOLLOW1228
        boolean cooling = host.p.isOnPortalCooldown();
        gateWait = mouth == null && travel.gate != null && !cooling && following && liveLeader && !chase
                ? PortalFollow.waitForGate(host.p, s.lift.followLeader, host.u.habits.profile(), travel.gate.cells(), gateWait) : null;
        Vec3 gateVia = mouth == null ? travel.gateGoal(host.u.id, cooling, gateWait != null, tick) : null;
        PortalFollow.ride(host.p, gateVia == null ? null : travel.gate.cells(), gateVia);
        Vec3 via = !host.mace.lift.active() && travel.buildVia() != null ? travel.buildVia() : mouth != null ? mouth : gateVia;
        host.u.goals.via(via != null ? new io.github.noncontextual.playerecho.brain.control.route.Goals.Goal(io.github.noncontextual.playerecho.brain.control.route.Goals.Source.TAKEOFF,
                WorldScope.id(host.p), via, 0, Float.NaN, true, false) : null);
        s.lift.windJump = travel.windJump;
        // WINDROUTE1228
        if (s.lift.windJump != null && !Double.isFinite(windJumpTicks(s.self.pos, s.lift.windJump))) s.lift.windJump = null;
        s.lift.goal = s.lift.windJump != null ? s.lift.windJump : s.lift.route.isEmpty() ? liftGoal : s.lift.route.getLast();
        // 短程跳自己按滑翔体前推 20 tick 查碰撞（GlideHop）；站立体按 5 tick 速度查会在着陆前把落点地面当成挡路
        // W3-8：在走廊里不读世界；出了走廊（或没有计划）才做存活前视，全服限额 RouteParams.FLIGHT_PROBES_PER_TICK
        s.lift.planFact = host.mace.lift.routing() && !host.mace.lift.hopping() && s.lift.plan != null && s.lift.plan.route().equals(s.lift.route) ? s.lift.plan.fact(s.self.pos, tick) : null;
        // W3 R4
        boolean vouched = s.lift.planFact == io.github.noncontextual.playerecho.brain.core.FlightPlan.Fact.INSIDE
                && s.lift.plan.clearance().get((int) s.lift.plan.deviation(s.self.pos)[0]) != io.github.noncontextual.playerecho.brain.core.FlightPlan.Clearance.CENTRE;
        if (!host.mace.lift.routing() || host.mace.lift.hopping() || vouched) probedClear = true;
        else if (FlightRoutes.probeSlot(host.p.level(), tick)) probedClear = FlightRoutes.clear(host.p, s.self.pos, s.self.pos.add(s.self.vel.scale(5)));
        s.lift.routeClear = probedClear;
        // W3 R3 L3：战斗飞行（没在按航线飞）对着目标的直线计划，只在开始 / 目标挪远 / 转向 / 过期时重排
        var foe = s.target();
        if (!host.p.isFallFlying() || host.mace.lift.routing() || foe == null) diveLine = null;
        else {
            double yaw = io.github.noncontextual.playerecho.brain.core.Ballistics.yawTo(foe.pos.x() - s.self.pos.x(), foe.pos.z() - s.self.pos.z());
            boolean stale = diveLine == null || diveLine.target().sub(foe.pos).length() > io.github.noncontextual.playerecho.brain.control.route.RouteParams.DIVE_REPLAN_MOVE
                    || Math.abs(net.minecraft.util.Mth.wrapDegrees(yaw - diveLine.yaw())) > io.github.noncontextual.playerecho.brain.control.route.RouteParams.DIVE_REPLAN_YAW
                    || tick - diveLine.plan().planned() > io.github.noncontextual.playerecho.brain.control.route.RouteParams.DIVE_PLAN_TTL;
            if (stale && diveAdmission.grant(host.p.level(), tick)) diveLine = FlightRoutes.diveLine(host.p.level(), s.self.pos, foe.pos, yaw, tick);
        }
        s.mace.dive = diveLine;
        if (host.ceiling != null) BotInput.of(host.p).ceiling(host.ceiling);
        if (host.mace.lift.revoked()) {
            if (revokedLanding == null && tick - revokeProbeAt >= 10) {
                revokedLanding = FlightRoutes.safety(host.p); revokeProbeAt = tick;
            }
            s.lift.safety = revokedLanding;
        } else {
            revokedLanding = null;
            if (!host.mace.lift.routing()) safetyWorld = null;
            s.lift.safety = host.mace.lift.routing() && !host.mace.lift.hopping() && (!s.lift.routeClear || io.github.noncontextual.playerecho.brain.skill.mace.FollowLift.lowSupply(s))
                    ? routeSafety(s.self.pos, tick) : null;
        }
        s.lift.takeoff = flyChosen ? travel.takeoffWalk : null;
        s.lift.wanted = flightWanted || retryAllowed && s.lift.windJump != null;
        s.lift.overBridge = s.lift.wanted && flyChosen;
        s.lift.dash = travelOrder ? travel.dash(dest) : null;
        s.lift.crossing = null;
        s.lift.crossingAdmission = false;
        s.lift.crossingVariant = travel.variant;
        if (host.mace.lift.crossing()) {
            // 扔的途中：同一个落点区一直给到执行层收尾（换了 = 执行层放手）；空中重解弹道仍按算力额度
            if (travelOrder && travel.crossing != null) {
                s.lift.crossing = travel.crossing;
                s.lift.crossingAdmission = host.mace.lift.crossingNeedsPlan(tick) && crossingAdmission.grant(host.p.level(), tick);
            }
        } else if (travelOrder && !host.mace.lift.active()) {
            // 选中了珍珠：落点区按算力额度建（没拿到额度下一 tick 再建，额度不改变选什么）
            if (travel.wantsBank() && crossingAdmission.grant(host.p.level(), tick)) travel.bank(host.p, leader, tick);
            if (travel.crossing != null) {
                s.lift.crossing = travel.crossing;
                s.lift.crossingAdmission = true;
            }
        }
        if (s.lift.crossing != null) s.lift.overBridge = true;
        // 头顶那一柱四周各留 1 格：起飞、爬升会漂一点（末地返回门实测刚走出台沿就起飞，爬到台底撞上）
        // 短程跳只要起跳开翼那 2 格（FlightRoutes.hop 规划时已查过；Case B 头顶 11 格的檐原先挡掉这里）
        // W4-E
        s.lift.clear = s.lift.goal == null || LiftProbe.openable(host.p, host.p.getBoundingBox())
                && (s.lift.hop || s.lift.takeoff == null || Math.hypot(s.lift.takeoff.x() - host.p.getX(), s.lift.takeoff.z() - host.p.getZ()) <= LiftProbe.TAKEOFF_REACHED);
        if (io.github.noncontextual.playerecho.brain.control.route.MoveIntentShadow.ON) intentView(s, chosen, longFollow, high, calling);
        boolean canLift = host.mace.lift.canTry(s);
        cmd.lift(canLift);
        cmd.liftClear(s.lift.clear && liftGoal != null);
        // W5R-S1
        boolean m0Lift = travelOrder && travel.pendingLift();
        cmd.flightPreference(preferred || m0Lift, TravelIntent.liftUsable(chosen, m0Lift, equipped, wings), chosen == null && m0Lift || !s.lift.route.isEmpty(), canLift);
    }

    private double windJumpTicks(Vec3 from, Vec3 at) {
        return Primitives.windJumpTicks(from, at, RouteInputs.windThrowTier(host.u.habits.profile()));
    }

    /**
     * O11 M0 影子（debug 类别 m0）：赶路手段的发起者（搭路改飞 / 抽签飞 / 长程必飞 / 过水先飞 / 回退飞、珍珠过沟、FollowLift 起飞、Descend）
     * 与选定时的预测 T（Primitives 同口径）。只读本 tick 已算好的结果，不改任何字段
     */
    void intentView(Snapshot s, io.github.noncontextual.playerecho.brain.control.route.MeansKind chosen, boolean longFollow, boolean high, boolean calling) {
        var I = io.github.noncontextual.playerecho.brain.control.route.MoveIntent.Initiator.FLIGHT_CHOICE;
        var START = io.github.noncontextual.playerecho.brain.control.route.MoveIntent.Act.START;
        ShadowHost.heartbeat(host.p);
        Vec3 at = s.self.pos;
        if (s.lift.wanted && !host.mace.lift.active()) {
            String why = (chosen != null ? "m0:" + chosen + " " : "") + (longFollow ? "long " : "") + (calling ? "horn " : "")
                    + (high ? "high " : "") + (host.u.command.wantsLift() || host.u.command.returnTries.cantReturn() ? "fallback" : "");
            ShadowHost.initiated(host.p, I, START, "wanted:" + why.trim());
            Vec3 goal = s.lift.goal;
            if (goal != null) {
                double d = goal.sub(at).horizontalLength();
                boolean wind = io.github.noncontextual.playerecho.brain.skill.mace.FollowLift.pick(s, goal) == io.github.noncontextual.playerecho.brain.skill.mace.FollowLift.Method.WIND;
                var plan = travel.intent.plan();
                var priced = plan != null && chosen == plan.chosen().kind() && "direct".equals(plan.chosen().detail()) ? plan.chosen().features() : null;
                double t = wind ? windJumpTicks(at, goal)
                        : priced != null ? priced.T()
                        : s.lift.glideOnly ? io.github.noncontextual.playerecho.brain.control.route.Primitives.time(io.github.noncontextual.playerecho.brain.control.route.Primitives.Prim.EDGE_GLIDE, d, null)
                        : io.github.noncontextual.playerecho.brain.control.route.Primitives.elytra(d, goal.y() - at.y(), null);
                ShadowHost.chose(host.p, wind ? io.github.noncontextual.playerecho.brain.control.route.MeansFamily.WIND
                        : io.github.noncontextual.playerecho.brain.control.route.MeansFamily.ELYTRA, I, t, goal, 3, false, (s.lift.glideOnly ? "glideOnly " : s.lift.hop ? "hop " : "") + why.trim());
            }
        }
        if (s.lift.crossing != null && !host.mace.lift.active()) {
            ShadowHost.initiated(host.p, io.github.noncontextual.playerecho.brain.control.route.MoveIntent.Initiator.PEARL_CROSSING, START, "crossing");
            double t = io.github.noncontextual.playerecho.brain.control.route.Primitives.time(io.github.noncontextual.playerecho.brain.control.route.Primitives.Prim.AIM, 1, null)
                    + io.github.noncontextual.playerecho.brain.control.route.Primitives.pearlFlight(at, 0, s.lift.crossing.feet(), false);
            ShadowHost.chose(host.p, io.github.noncontextual.playerecho.brain.control.route.MeansFamily.PEARL,
                    io.github.noncontextual.playerecho.brain.control.route.MoveIntent.Initiator.PEARL_CROSSING, t, s.lift.crossing.feet(), Math.max(2.5, s.lift.crossing.radius()), false, "crossing");
        }
        if (host.mace.lift.active())
            ShadowHost.initiated(host.p, io.github.noncontextual.playerecho.brain.control.route.MoveIntent.Initiator.FOLLOW_LIFT, START, "lift");
        if (host.descend != null && host.descend.active())
            ShadowHost.initiated(host.p, io.github.noncontextual.playerecho.brain.control.route.MoveIntent.Initiator.DESCEND, START, "descend");
    }
}
