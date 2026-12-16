package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.skill.MaceKit;
import io.github.noncontextual.playerecho.brain.skill.flight.FireworkRequest;
import io.github.noncontextual.playerecho.brain.skill.flight.TravelGlide;
import io.github.noncontextual.playerecho.brain.core.Angles;

import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Aim;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.DiveCut;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.MaceView;
import io.github.noncontextual.playerecho.brain.core.Move;
import io.github.noncontextual.playerecho.brain.core.MoveGuard;
import io.github.noncontextual.playerecho.brain.core.Range;
import io.github.noncontextual.playerecho.brain.core.PearlLanding;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.skill.Interruptibility;
import io.github.noncontextual.playerecho.brain.core.Purpose;
import io.github.noncontextual.playerecho.brain.skill.Skill;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;
import io.github.noncontextual.playerecho.brain.skill.TierTable;

import io.github.noncontextual.playerecho.brain.core.Need;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.skill.escape.AirEscape;
import java.util.Locale;
import java.util.Set;

/**
 * 跟随赶路的飞行执行（docs/MACE.md §4.11b）：飞不飞、用哪种做法由选路 M0（TravelIntent）定，宿主写进 Snapshot.lift（wanted / route / windJump / windGlide / crossing），本技能只执行——
 * 鞘翅 + 烟花（地面穿上、T 跳 / T+1 松 / T+2 展开、竖直放烟花爬（目标 climbAbove = 1.5–3 格，加上烟花余劲顶点约在落点上方 3–6 格）、
 * 按滑翔坡降进场着地；每兵习惯 lift.landChest 抽中的在落点正上方几乎悬停时换回胸甲落下）；风弹跳（选路 M0 选中时，s.lift.windJump；落点高 ≤ WIND_DY、水平 ≤ WIND_XZ：正下方风弹跳，空中朝落点按 W）。
 * 走位不是出手：band COMMAND，全程只写输入；落空（着地却不在落点那一层）记一次失败，每次落空后由命令层安排地面赶路与下次起飞。
 * 起飞之前看见目标就不起飞；空中照飞完，着地后交还（交战归 Engage）。致死下落、落地保护是 ESCAPE band，照常抢占。
 */
public final class FollowLift implements Skill {
    public enum Method { ELYTRA, WIND, PEARL, WIND_PEARL }

    enum Phase { IDLE, CROSSING, WALKOUT, EQUIP, JUMP, CLIMB, ROUTE, BRAKE, DESCEND, WIND, AIR, SWAPBACK }

    /** W3 I6：一行 = 身体在哪一段；body = 占着手 / 腿 / 视角 / 载体，claimable = 战斗可认领（FollowLift 经 releaseDiveYield 放手） */
    enum Hold {
        IDLE(false, false, Interruptibility.ANY),
        CROSSING(true, false, Interruptibility.NEVER),
        PEARL_FLIGHT(false, false, Interruptibility.ANY),
        WALKOUT(true, false, Interruptibility.NEVER),
        EQUIP(true, false, Interruptibility.NEVER),
        JUMP(true, false, Interruptibility.NEVER),
        CLIMB(true, false, Interruptibility.NEVER),
        ROUTE(true, true, Interruptibility.AT_STEP_END),
        BRAKE(true, true, Interruptibility.AT_STEP_END),
        DESCEND(true, true, Interruptibility.AT_STEP_END),
        WIND(true, false, Interruptibility.NEVER),
        AIR(true, false, Interruptibility.NEVER),
        SWAPBACK(true, false, Interruptibility.NEVER);

        final boolean body, claimable;
        final Interruptibility interrupt;

        Hold(boolean body, boolean claimable, Interruptibility interrupt) {
            this.body = body;
            this.claimable = claimable;
            this.interrupt = interrupt;
        }

        static Hold of(Phase phase, boolean pearlInFlight) {
            return phase == Phase.CROSSING && pearlInFlight ? PEARL_FLIGHT : valueOf(phase.name());
        }
    }

    /** W3 I6 */
    Hold hold() {
        return Hold.of(phase, pearl != null && pearl.inFlight());
    }

    /** W3 I6：此刻占着身体（宿主的占用事实读它；在飞的珍珠不占） */
    public boolean holdsBody() {
        return bodyActive() ? hold().body : active();
    }

    public interface Listener {
        default void event(String e, Snapshot s) {}

        /** 一次飞行结束：ok = 落在落点那一层 */
        default void finished(Method m, boolean ok, long ticks, Snapshot s) {}

        /** Another skill took control; this is neither arrival nor a navigation failure. */
        default void released(Snapshot s) {}

        Listener NONE = new Listener() {};
    }

    static final String CHEST_HINT = "lift.landChest";
    /** 风弹跳够得着：落点高 ≤ 7 格、水平 ≤ 4 格（§4.11b）；门的数值归 RouteParams（M2 WindJump 同一门） */
    public static final double WIND_DY = io.github.noncontextual.playerecho.brain.control.route.RouteParams.WIND_DY, WIND_XZ = io.github.noncontextual.playerecho.brain.control.route.RouteParams.WIND_XZ;
    /** 一次飞行的总时限、两次之间的冷却（tick） */
    static final int LIMIT = 300, COOLDOWN = 20;
    /** 着地后算"落在落点那一层"：脚高差、离落点水平 */
    static final double LAND_DY = 0.6, LAND_XZ = 6;
    /** 爬升连续几 tick 没再升高算撞顶。 */
    static final int CLIMB_STALL = io.github.noncontextual.playerecho.brain.control.route.Primitives.CLIMB_STALL;
    /** 落点正上方多近算"到了"（水平，格） */
    static final double OVER = 1.0;
    /** 航线下降段（role_travel 11-05）：高度余量 × GLIDE_REACH ≥ 剩余水平距离就靠滑翔，不为速度放烟花；SAFE_DROP 内换胸甲直落（原版 ≤ 3 格不掉血） */
    /** 航线朝航点往下的俯仰上限（role_travel 11-05：15° 降不下长下降段） */
    static final double ROUTE_DIVE = 30;
    static final double GLIDE_REACH = 8, GLIDE_MIN_SPEED = 0.6, SAFE_DROP = 3.0, DROP_MAX_HV = 0.6, DROP_XZ = 1.5;
    /** 滑翔卡住（role_travel 11-05）：ROUTE / BRAKE / DESCEND 连续 STUCK_TICKS tick 位移 < STUCK_MOVE 格 */
    static final int STUCK_TICKS = 10;
    static final double STUCK_MOVE = 0.08;
    /**
     * 短程跳（role_travel「2026-11-17 短程滑翔」）推演顶点最多高出起飞点 / 落点较高者几格；超出加罚分（同层短坑是低弧线）。
     * 作者 11-17 录像场景 1：最高点 ≤ +2.1 的三次掉血 0，+5.9–10.4 的四次掉血 1–7（原来 4）
     */
    static final double HOP_APEX = 2;
    /** 疾跑起跳后竖直速度降到它以下（跳顶，起跳后约 5 tick）才按跳开翼：作者 11-17 录像 12/14 次在跳顶开翼，开翼时竖直约 0、高出沿口 +1.1–1.3 */
    static final double HOP_OPEN_VY = 0.1;
    /** O11-KO-1 */
    static final double BOOST_DIVE_LAG = 4;
    /** 疾跑朝沿口跑时，脚前方这么远的 0.6 见方盒子下面没有地就起跳（沿口在 1.0 格内；疾跑每 tick 约 0.28 格，起跳点离沿口 0.7–1.0；录像中位 1.0） */
    static final double HOP_LIP_PROBE = 1.3;
    /** 短程跳的落脚区：落点要离对岸沿口至少 HOP_LIP 格（往回 HOP_LIP 格都有地），离落点至多 HOP_ZONE_XZ 格（录像场景 1 着地过对岸沿口 3.2–12.3） */
    static final double HOP_LIP = 1.5, HOP_ZONE_XZ = 10;
    /** 纯滑翔够不够得着（90 tick × 11 个俯仰）隔几 tick 重算一次 */
    static final int HOP_REACH_EVERY = 4;
    /** 短程跳起飞前朝坑沿走的最多 tick 数（坑沿判据看前方 4.5 格，实测走路约 0.12 格 / tick） */
    static final int HOP_WALK = 40;
    /** 短程跳走下坑沿那几 tick 的移动计划名：输入层据此不按悬崖吞掉前进键（BotInput.hopLaunch） */
    public static final String HOP_WALK_OFF = "followLift.hop";
    /** 跟随航线提前降落：鞘翅剩余耐久比例低于它（432 的 10% ≈ 43 秒滑翔） */
    static final double ELYTRA_LOW = 0.1;
    private static final Range NONE = new Range(0, 0);

    private final Listener listener;
    private final WindLift wind;
    private TravelPearl pearl;
    private PearlLanding attemptedCrossing;

    public FollowLift crossing(TravelPearl pearl) {
        this.pearl = pearl;
        return this;
    }

    public boolean crossing() { return phase == Phase.CROSSING; }

    /** 最近一次赶路段的结果（选路 M0 读来记成功 / 失败；起不了手也算一次失败，started = false）：tick、做法、落没落在落点上 */
    public record End(long tick, Method method, boolean ok, boolean started) {}
    private End lastEnd;

    public End lastEnd() { return lastEnd; }

    private void ended(long tick, Method m, boolean ok, boolean started) {
        lastEnd = new End(tick, m, ok, started);
    }

    public boolean crossingLandingSafe(Snapshot s) { return crossing() && !revoked && (pearl.protectedWindReturn(s) || pearl.pearlBeatsFall(s)); }

    public boolean crossingNeedsPlan(long tick) { return crossing() && pearl.needsAirPlan(tick); }

    private boolean mayCross(Snapshot s) {
        return pearl != null && s.lift.crossing != null && !s.lift.crossing.equals(attemptedCrossing)
                && s.lift.crossingAdmission && s.lift.retryAllowed && s.tick >= cooldownUntil && missWorth(s)
                && (s.lift.crossingVariant == PearlLanding.Method.DIRECT || s.self.onGround)
                && !s.self.usingItem && (s.lift.chase || s.target() == null || !s.target().visible);
    }
    private java.util.ArrayList<io.github.noncontextual.playerecho.brain.core.Intent> windFrame;
    private Phase phase = Phase.IDLE;
    private Method method;
    private Vec3 goal, failLeader;
    private long started, phaseAt, rocketAt = Long.MIN_VALUE / 2, cooldownUntil = Long.MIN_VALUE / 2;
    private int failures, presses;
    private int returnRetry;
    private Object retryTask;
    private double climbAbove;
    /** B3-2b：上一发烟花的 flight_duration */
    private int rocketFlight = 1;
    /** B3-2b：放平绕圈的半径（格） */
    static final double ORBIT = 8;
    private Boolean landChest;
    private boolean jumpHeld, ok;
    private long jumpRequestAt = Long.MIN_VALUE / 2;
    private double climbTop;
    private long climbRiseAt;
    private java.util.List<Vec3> route = java.util.List.of();
    private int waypoint;
    /** W3 I7：正在飞的航线的计划（route 不是这份计划的航线时为 null：续飞、召来入场） */
    private io.github.noncontextual.playerecho.brain.core.FlightPlan flown;

    /** W3 I7 */
    public io.github.noncontextual.playerecho.brain.core.FlightPlan flownPlan() { return flown; }
    private int stuck;
    private Vec3 stuckAt;
    private boolean windLaunch, routeFailed, landingBraked, timedOut;
    private long groundedAt = -1;
    private boolean revoked, revocationStarted, escaping, delegated;
    private FireworkRequest fireworkRequest = new FireworkRequest();
    private FlightContinuation continuation;
    public FollowLift continuation(FlightContinuation value) { continuation = value; return this; }
    private final TravelGlide travel = new TravelGlide();
    private boolean hop, hopReach, hopOk, hopGlide, hopSprint, cutSafe;
    /** W5R-G1 */
    private boolean hopRising, hopFlared;
    private long hopJumpAt = Long.MIN_VALUE / 2;
    private Vec3 hopFrom;
    private double hopReachPitch = Double.NaN;
    private double hopStartY;
    private long hopReachAt = Long.MIN_VALUE / 2;
    private io.github.noncontextual.playerecho.brain.core.GlideHop.Clear glideClear = (a, b, m) -> false;

    /** 宿主的滑翔体碰撞（FlightRoutes.glideClear）：短程跳的前推用 */
    public FollowLift glideClear(io.github.noncontextual.playerecho.brain.core.GlideHop.Clear clear) { glideClear = clear; return this; }
    private java.util.function.Function<Vec3, DiveCut.Footing> footing = at -> DiveCut.Footing.UNKNOWN;
    private java.util.function.Function<Vec3, DiveCut.Support> knownSupport = at -> DiveCut.Support.UNKNOWN;
    private record CheckedDrop(long tick, Object context, Object life, Vec3 pos, Vec3 vel, Vec3 land, boolean hopRule) {}
    private CheckedDrop checkedDrop;
    private DiveCut.Support cutSupport = DiveCut.Support.UNKNOWN;

    /** 宿主的落脚安全（FlightRoutes.footSafe）：脚站在这一点，脚下那块和身体两格都不是危险方块（岩浆、岩浆块、火……）。只在落脚区判断时问 */
    public FollowLift footSafe(java.util.function.Predicate<Vec3> safe) {
        return footing(at -> new DiveCut.Footing(safe.test(at), DiveCut.Support.UNKNOWN));
    }
    public FollowLift footing(java.util.function.Function<Vec3, DiveCut.Footing> observed) { footing = observed; checkedDrop = null; return this; }
    /** 只读既有规划 / 落脚观察；旧dive与chest入口不能为Contact另扫世界。 */
    public FollowLift knownSupport(java.util.function.Function<Vec3, DiveCut.Support> known) { knownSupport = known; return this; }

    /** 正在飞一次短程跳（GlideHop 控制） */
    public boolean hopping() { return active() && hop && !route.isEmpty(); }

    /**
     * 换回胸甲后的那段下落、上一 tick 推演的落点还在有地且安全的落脚处（SkillClaims LIFT_CUT：空中恢复不接管，直到着地；落点不安全了照常接管）。
     * 11-17 ac_flight_bridge_2_railing：落脚区换甲后第 4 tick AirRecovery 又开了鞘翅
     */
    public boolean cutFalling() { return active() && phase == Phase.AIR && cutSafe; }

    /** 短程跳照计划在飞：起飞前后，或上一 tick 的推演有一条不撞、不掉到落点那层以下的（掉落救援据此不接管） */
    public boolean hopOnPlan() { return hopping() && hopOk && phase != Phase.SWAPBACK && phase != Phase.AIR; }
    private io.github.noncontextual.playerecho.brain.skill.escape.AirEscape escape;
    private final java.util.ArrayList<Intent> escapeFrame = new java.util.ArrayList<>();

    public FollowLift escape(io.github.noncontextual.playerecho.brain.skill.escape.AirEscape escape) {
        this.escape = escape.firework(fireworkRequest); return this;
    }
    public boolean escaping() { return escaping; }
    private Object flightTask;

    public boolean routeCanRespond(Snapshot s, HabitView habit, Need need) {
        if (need != Need.AVOID && need != Need.HEAL) return false;
        if (phase != Phase.ROUTE || route.isEmpty() || !s.self.gliding || hop || revoked || delegated
                || continuation != null && continuation.active() || flightLeader == null
                || !flightLeader.equals(s.lift.followLeader) || flightTask == null || flightTask != s.lift.taskKey)
            return false;
        if (escape == null || !AirEscape.needed(s, need) || need == Need.HEAL && AirEscape.mealSlot(s) < 0)
            return false;
        return escaping || escape.flightReady(s, habit);
    }

    public boolean willEscape(Snapshot s, HabitView habit) {
        return !escaping && active() && phase != Phase.SWAPBACK && !revoked && escape != null
                && io.github.noncontextual.playerecho.brain.skill.escape.AirEscape.needed(s)
                && (!delegated || io.github.noncontextual.playerecho.brain.skill.escape.AirEscape.pressured(s)) && escape.flightReady(s, habit);
    }

    /** Stop this task's propulsion; retain a controller until ordinary landing/recovery can take over. */
    public void revoke() { if (active()) revoked = true; }
    public boolean revoked() { return revoked; }
    private java.util.function.Predicate<Snapshot> dive = s -> false;

    private java.util.function.Function<Snapshot,MaceDive.Yield> handoff;
    private SkillRun yieldOwner;
    private long yieldFallbackAt=Long.MIN_VALUE;
    public void yieldFallback(Snapshot s,IntentSink out){
        if(yieldOwner==null||yieldFallbackAt==s.tick)return;
        yieldFallbackAt=s.tick;
        IntentSink fallback=it->out.submit(it.band(Band.MAIN).subPriority(-1).plan(MoveGuard.Plan.flight(MoveGuard.Plan.ROUTE_YIELD_SOURCE)));
        MaceKit.look(yieldOwner,fallback,Aim.steady(MaceKit.along(s,s.self.yaw,s.self.pitch)));
        MaceKit.keys(yieldOwner,fallback,0,0,false,false);
    }
    @Override public void denied(SkillRun run,io.github.noncontextual.playerecho.brain.core.Intent intent){
        if(intent.plan()!=null&&MoveGuard.Plan.ROUTE_YIELD_SOURCE.equals(intent.plan().why()))return;
        if(!hold().body)return; // W3-7/9
        Skill.super.denied(run,intent);
    }
    public FollowLift handoff(java.util.function.Function<Snapshot,MaceDive.Yield> receiver){handoff=receiver;return this;}
    public boolean diveYieldReady(){return !delegated&&(continuation==null||!continuation.active())&&routing()&&!routeFailed&&!revoked&&!escaping&&!fireworkRequest.pending()
            &&hold().claimable;}
    /** 上一次把航线让给下砸的 tick（§2.8 交接：选路 M0 读来判「战斗认领了身体」） */
    private long yieldedAt = Long.MIN_VALUE;
    public long yieldedAt() { return yieldedAt; }
    public boolean releaseDiveYield(Snapshot s){
        if(!diveYieldReady())return false;
        phase=Phase.IDLE;route=java.util.List.of();cooldownUntil=s.tick+COOLDOWN;yieldedAt=s.tick;
        listener.released(s);listener.event("yield route to confirmed mace dive",s);return true;
    }

    public FollowLift dive(java.util.function.Predicate<Snapshot> dive) {
        this.dive = dive;
        return this;
    }

    private java.util.UUID flightLeader;
    public boolean canTrack(java.util.UUID leader) {
        return leader != null && leader.equals(flightLeader) && phase == Phase.ROUTE && !hop && !routeFailed && !revoked
                && !escaping && (continuation == null || !continuation.active());
    }

    public boolean routing() { return active() && !route.isEmpty(); }

    /** W3-8：按航线巡航（ROUTE、不是短程跳）：出了走廊时宿主才从当前位置重排 */
    public boolean cruising() { return routing() && phase == Phase.ROUTE && !hop; }
    public String state() { return phase.name().toLowerCase(Locale.ROOT); }
    public boolean launching() { return active() && (phase == Phase.EQUIP || phase == Phase.JUMP || phase == Phase.WIND); }

    public FollowLift(TierTable tiers, Listener listener) {
        this.listener = listener == null ? Listener.NONE : listener;
        this.wind = new WindLift(tiers);
    }

    @Override
    public String id() {
        return "followLift";
    }

    /** 执行命令的候选（legacy_migration S1：COMMAND 候选含跟随起飞）；起飞还是走路由选路 M0（TravelIntent）定、宿主写进 lift.wanted */
    @Override
    public io.github.noncontextual.playerecho.brain.core.Need serves() {
        return io.github.noncontextual.playerecho.brain.core.Need.COMMAND;
    }

    /** 兜底层 2：过门之后、地面赶路之前（原挂载在旧命令段之前、同 band 先拿腿；抽签已在宿主做过，这里不再和走路二次抽签） */
    @Override
    public int fallback(io.github.noncontextual.playerecho.brain.core.Need n) {
        return 2;
    }

    /** 在飞（含换装、被撤销后的落地）或这一 tick 起飞得了 */
    @Override
    public boolean feasible(SkillContext c) {
        fails = c.fails;
        return active() || mayCross(c.snap) || startable(c.snap, c.habit);
    }

    /** 这一 tick 能开始一次飞行（tickBody 空闲时开始的同一组前提，候选的可行性也问它）：宿主要飞、可重试、有落点、冷却过了、在地上或空中入口、没在用物品、没看见目标，有做法、走航线时会滑翔与烟花 */
    boolean startable(Snapshot s, io.github.noncontextual.playerecho.brain.data.HabitView habit) {
        Snapshot.EnemyView t = s.target();
        if (!s.lift.wanted || !s.lift.retryAllowed || s.lift.goal == null || s.tick < cooldownUntil || !missWorth(s) || !s.self.onGround && !s.lift.airEntry || s.self.usingItem
                || t != null && t.visible && !s.lift.chase) return false;
        if (pick(s, s.lift.goal) == null) return false;
        return s.lift.route.isEmpty() || MaceKit.tier(habit, "glide") >= 1 && (MaceKit.tier(habit, "firework") >= 1 || s.lift.glideOnly);
    }

    @Override
    public Set<Purpose> purposes() {
        return Set.of();
    }

    @Override
    public boolean ready(SkillContext c) {
        return true;
    }

    @Override
    public double suitability(SkillContext c) {
        return 1;
    }

    @Override
    public Range effectiveRange(SkillContext c) {
        return NONE;
    }

    @Override
    public boolean countsForNear() {
        return false;
    }

    @Override
    public SkillRun start(SkillContext c) {
        throw new UnsupportedOperationException("FollowLift is mounted, not started");
    }

    @Override
    public Interruptibility interruptibility(SkillRun r) {
        return hold().interrupt;
    }

    /**
     * 飞行段在跑（含换装、被撤销后的落地）= 负责身体：N2 门控不跳过（新的驻扎命令撤销召回后需要切到 IDLE，跳过它会让滑翔中途没人管视角，
     * 门控开后 attack_recall_then_new_position_order 红，11-05）。W3 I6：持有载体 ≠ 占通道（Hold）
     */
    @Override
    public boolean ownsCarrier(SkillContext c) {
        // 出自跟随的接续与它是同一个载体持有者（x1 §7.7 T3）：接续在飞时门控同样不跳过（正常流程里接续期间 phase 不会是 IDLE，行为不变）
        return active();
    }

    /** B3-2：在飞由默认续做给载体；没在飞时追敌赶路认领身体只问 chaseCarries（follow_combat_1208 §2，C4） */
    @Override
    public io.github.noncontextual.playerecho.brain.skill.Continuation continues(SkillContext c) {
        io.github.noncontextual.playerecho.brain.skill.Continuation k = Skill.super.continues(c);
        return k == io.github.noncontextual.playerecho.brain.skill.Continuation.NONE && chaseCarries(c.snap, c.habit) ? io.github.noncontextual.playerecho.brain.skill.Continuation.CARRIER : k;
    }

    /**
     * 追敌赶路此刻认领身体（唯一一处：continues 与 SkillClaims CHASE_CARRY 都读它）：追敌中 M0 选的手段起得了手，且从战斗技能手里拿走身体的收益
     * 超过换计划的代价（follow_combat_1208 §2，C1：距离进代价，不设硬阈值）
     */
    public boolean chaseCarries(Snapshot s, io.github.noncontextual.playerecho.brain.data.HabitView habit) {
        return s.lift.chase && !active() && handoverGain(s.target()) > io.github.noncontextual.playerecho.brain.control.route.RouteParams.SWITCH_DU && (mayCross(s) || startable(s, habit));
    }

    /** 不交出身体时战斗技能走到攻击距离还要的 tick：水平按疾跑、高出触及的部分按逐格跳上（Primitives RISE）；没有目标 = 没有可比的接近，记无穷 */
    static double handoverGain(Snapshot.EnemyView t) {
        if (t == null) return Double.POSITIVE_INFINITY;
        if (t.inReach) return 0;
        double flat = Math.sqrt(Math.max(0, t.dist * t.dist - t.dy * t.dy));
        return io.github.noncontextual.playerecho.brain.control.route.Primitives.time(io.github.noncontextual.playerecho.brain.control.route.Primitives.Prim.SPRINT, Math.max(0, flat - Range.MELEE_REACH), null)
                + io.github.noncontextual.playerecho.brain.control.route.Primitives.time(io.github.noncontextual.playerecho.brain.control.route.Primitives.Prim.RISE, t.dy - Range.MELEE_REACH, null);
    }

    /** 正在飞（含起飞前的穿鞘翅、着地后换回胸甲） */
    public boolean bodyActive() { return phase != Phase.IDLE; }

    public boolean active() {
        return bodyActive() || continuation != null && continuation.from(FlightContinuation.Source.FOLLOW);
    }

    /** 本次飞行的做法（没在飞为 null） */
    public Method method() {
        return active() ? method : null;
    }

    public int failures() {
        return failures;
    }

    /** 宿主每 tick 问：现在能否起飞（有做法、命令层已放行重试） */
    public boolean canTry(Snapshot s) {
        // Ground navigation owns retry timing; do not renew an airborne owner or its original deadline.
        if (!active() && s.self.onGround && (returnRetry != s.lift.returnRetries || retryTask != s.lift.taskKey)) {
            returnRetry = s.lift.returnRetries; retryTask = s.lift.taskKey;
            failures = 0; failLeader = null;
        }
        Vec3 leader = s.lift.leader;
        // 首领换了地方（离上次落空时 > 2 格）：落空计数重新算
        if (failures > 0 && leader != null && failLeader != null && io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(leader, failLeader) + Math.abs(leader.y() - failLeader.y()) > 2) failures = 0;
        return active() || mayCross(s) || s.lift.retryAllowed && pick(s, s.lift.goal) != null;
    }

    /**
     * 这一次起跳的做法：选路（M0 TravelIntent，登记表 #42）选了风弹跳（s.lift.windJump = 它的落点）就是风弹，够不着 / 没风弹为 null；
     * 否则鞘翅（method）。风弹不再是鞘翅不能用时的回退（11-21 删：那是「先鞘翅、其次风弹」的旧顺序）
     */
    public static Method pick(Snapshot s, Vec3 goal) {
        if (s.lift.windJump == null) return method(s, goal);
        Vec3 at = s.lift.windJump;
        return s.mace.probed && s.mace.wind >= 0 && !s.self.itemCooldowns.containsKey(ItemIds.WIND) && at.y() - s.self.pos.y() <= WIND_DY
                && io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(s.self.pos, at) <= WIND_XZ ? Method.WIND : null;
    }

    /** 鞘翅这一次用得上（穿着 / 快捷栏 / 背包里的鞘翅能用，有推进烟花或排的是纯滑翔短程跳）；没有落点为 null */
    public static Method method(Snapshot s, Vec3 goal) {
        MaceView m = s.mace;
        if (!m.probed || goal == null) return null;
        // hotbar_v2 §1（作者 11-06「缺的当场拿 1 tick」，11-07「喷完药为啥没换回来」）：在地上时只在背包主区的鞘翅 / 推进烟花也算有，起飞前由统一前奏取上来（moveItem）
        boolean pack = packGearUsable(s);
        boolean wings = m.wearingElytra || m.elytraHotbar >= 0 || pack && s.inv.where(ItemIds.GLIDER).pack();
        boolean rockets = m.firework >= 0 && m.fireworks >= 1 || pack && s.inv.where(ItemIds.FLIGHT_ROCKET).pack();
        // 纯滑翔的短程跳（s.lift.glideOnly，作者 2026-11-17）不要烟花
        if (wings && m.elytraUsable && (rockets || s.lift.glideOnly)) return Method.ELYTRA;
        return null;
    }

    /** 背包里的飞行道具这一刻取得上来：没在滑翔（开背包取物；空中也能开背包，代价是那 1 tick 不按键，hotbar_lru_1207 §2 #11） */
    static boolean packGearUsable(Snapshot s) {
        return !s.self.gliding;
    }

    /** 起飞要的、只在背包主区的那件（先推进烟花，再鞘翅；鞘翅穿着或在快捷栏就不用取）；都在手边为 null */
    public static String gearToFetch(Snapshot s) {
        MaceView m = s.mace;
        if (!packGearUsable(s)) {
            if (io.github.noncontextual.playerecho.brain.core.DebugCat.HOTBAR.on && (m.firework < 0 && s.inv.where(ItemIds.FLIGHT_ROCKET).pack()
                    || !m.wearingElytra && m.elytraHotbar < 0 && s.inv.where(ItemIds.GLIDER).pack()))
                io.github.noncontextual.playerecho.brain.core.HotbarCensus.block("followLift.glidePack");
            return null;
        }
        if (m.firework < 0 && s.inv.where(ItemIds.FLIGHT_ROCKET).pack()) return ItemIds.FLIGHT_ROCKET;
        if (!m.wearingElytra && m.elytraHotbar < 0 && s.inv.where(ItemIds.GLIDER).pack()) return ItemIds.GLIDER;
        return null;
    }

    /**
     * 招式物品（hotbar_v2 §2）：要起飞（没在飞、能开始一次鞘翅飞行）而推进烟花 / 鞘翅只在背包 → Brain 统一前奏先取上快捷栏（取物那一 tick 不跑本技能），
     * 取上来以后照原来的快捷栏流程穿鞘翅、起飞。改前只认快捷栏：出生喷药把烟花换进背包后这条命一路走路
     */
    @Override
    public String moveItem(SkillContext c) {
        Snapshot s = c.snap;
        if (active() || !startable(s, c.habit) || method(s, s.lift.goal) != Method.ELYTRA) return null;
        return gearToFetch(s);
    }

    @Override
    public Status tick(SkillRun r, SkillContext c, IntentSink out) {
        fails = c.fails;
        yieldOwner=r;
        if (continuation != null && continuation.owns(r)) return continuation.tick(r, c, out);
        return tickBody(r, c, out);
    }

    Status tickDelegated(SkillRun r, SkillContext c, IntentSink out) {
        delegated = true;
        try { return tickBody(r, c, out); }
        finally { delegated = false; }
    }

    Status tickBody(SkillRun r, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        long now = s.tick;
        if (phase == Phase.IDLE && !delegated && mayCross(s)) {
            attemptedCrossing = s.lift.crossing;
            var picked = pearl.begin(c, attemptedCrossing, s.lift.crossingVariant);
            String begun = pearl.takeTrace();
            if (begun != null) listener.event("crossing begin " + begun, s);
            if (picked == null) listener.event("crossing refused " + pearl.refused(), s);
            if (picked == null) ended(now, s.lift.crossingVariant == PearlLanding.Method.DIRECT ? Method.PEARL : Method.WIND_PEARL, false, false);
            else {
                method = picked == PearlLanding.Method.DIRECT ? Method.PEARL : Method.WIND_PEARL;
                started = now;
                route = java.util.List.of();
                hop = false;
                flightLeader = null;
                revoked = false;
                phase = Phase.CROSSING;
                listener.event("start " + method.name(), s);
            }
        }
        if (crossing()) {
            if (revoked || !attemptedCrossing.equals(s.lift.crossing)) {
                listener.event("crossing handed off revoked=" + revoked + " goal=" + (s.lift.crossing != null), s);
                pearl.cancel();
                handedOff(s);
                return Status.RUNNING;
            }
            Status result = pearl.tick(r, c, out, s.lift.crossing, s.lift.crossingAdmission);
            String trace = pearl.takeTrace();
            if (trace != null) listener.event("crossing trace " + trace, s);
            if (result != Status.RUNNING) {
                listener.event("crossing " + result + " after " + pearl.state() + " why=" + pearl.why(), s);
                ok = result == Status.SUCCESS;
                finish(s);
            }
            return Status.RUNNING;
        }
        boolean rocketConfirmed = fireworkRequest.observe(now, s.mace.rocketStock, ItemIds.ROCKET.equals(s.report.consumed), s.self.fireworkBoostLeft > 0);
        if (rocketConfirmed) rocketAt = now;
        if (fireworkRequest.expired(now)) fireworkRequest.reset();
        if (revoked) { escaping = false; return revokedFrame(r, s, out); }
        if (willEscape(s, c.habit) && escape.beginFlight(c)) {
            escaping = true; listener.event("direct air escape", s);
        }
        if (escaping) {
            escapeFrame.clear();
            var result = escape.tick(r, c, escapeFrame::add);
            if (result == io.github.noncontextual.playerecho.brain.skill.escape.AirEscape.Out.RUNNING) {
                escapeFrame.forEach(out::submit); return Status.RUNNING;
            }
            escaping = false;
            // 载体已被别的飞行持有时 begin 拒绝：走下面自己的收尾（撤销 → 换回胸甲落地）
            if (result == io.github.noncontextual.playerecho.brain.skill.escape.AirEscape.Out.DONE && continuation != null
                    && continuation.begin(r, c, FlightContinuation.Source.FOLLOW, started, started + LIMIT, fireworkRequest)) {
                escapeFrame.forEach(out::submit); return Status.RUNNING;
            }
            revoked = true;
        }
        if (active() && flightLeader != null && !flightLeader.equals(s.lift.followLeader)) revoked = true;
        if (revoked) return revokedFrame(r, s, out);
        if (!delegated && diveYieldReady() && s.self.gliding && s.lift.routeClear && s.target()!=null && s.target().visible) {
            if(handoff!=null){
                var result=handoff.apply(s);
                if(result==MaceDive.Yield.PENDING){yieldFallback(s,out);return Status.RUNNING;}
                if(result==MaceDive.Yield.RELEASE){releaseDiveYield(s);return Status.RUNNING;}
            }else if(dive.test(s)){
                releaseDiveYield(s);return Status.RUNNING;
            }
        }
        if (phase == Phase.IDLE) {
            if (!startable(s, c.habit)) return Status.RUNNING;
            Method m = pick(s, s.lift.goal);
            // 道具还在背包（前奏取物没做成、在退避）：先不起飞，下一 tick 再取
            if (m == Method.ELYTRA && gearToFetch(s) != null) return Status.RUNNING;
            method = m;
            flightLeader = s.lift.longFollow ? s.lift.followLeader : null;
            flightTask = s.lift.taskKey;
            goal = s.lift.goal;
            route = java.util.List.copyOf(s.lift.route);
            flown = s.lift.plan != null && s.lift.plan.route().equals(route) ? s.lift.plan : null;
            routeBends = bends(route, s.self.pos);
            waypoint = 0; routeFailed = false; landingBraked = false; timedOut = false; stuck = 0; stuckAt = null;
            // 风弹起跳纯滑翔（选路 M0 选中 WIND_GLIDE「wind」，s.lift.windGlide）：航线 = FlightRoutes.windGlide 的 [开翼点, 进场点, 落点]，按短程控制滑、不放烟花
            boolean windGlide = s.lift.windGlide && !route.isEmpty();
            hop = (s.lift.hop || windGlide) && !route.isEmpty(); hopStartY = s.self.pos.y(); hopReachAt = Long.MIN_VALUE / 2; hopOk = true;
            // 规划成纯滑翔的跳（出沿点不高过起飞点，FlightRoutes.hop）：全程不放烟花（作者 11-17「往下滑不用烟花」）
            hopGlide = windGlide || hop && route.get(0).y() <= hopStartY + 0.5;
            // 疾跑起跳、跳顶开翼（作者 11-17 录像 14/14 次疾跑起跳）：原版开始疾跑要饥饿值 > 6、没在用物品；疾跑不了照旧走下沿口
            hopSprint = hop && !windGlide && s.self.food > 6 && !s.self.usingItem; hopJumpAt = Long.MIN_VALUE / 2; hopFrom = s.self.pos; cutSafe = false; hopRising = true; hopFlared = false;
            // 起不起风弹只看选路选的手段（登记表 #42：旧的 travel.windLaunch 抽签删）；风弹此刻用不了（冷却、不在地上）就这次不起、算落空
            windLaunch = windGlide && windReady(s) && MaceKit.tier(c.habit, "windThrow") >= 1;
            started = now;
            ok = false;
            if (landChest == null) landChest = c.rng.nextDouble() < c.habit.num(CHEST_HINT, 0.5);
            climbAbove = climbTarget(goal.y(), s.self.pos.y(), s.lift.overBridge && route.isEmpty(),
                    io.github.noncontextual.playerecho.brain.control.route.RouteParams.CLIMB_ABOVE_MIN + io.github.noncontextual.playerecho.brain.control.route.RouteParams.CLIMB_ABOVE_SPAN * c.rng.nextDouble()) - goal.y();
            listener.event(String.format(Locale.ROOT, "start %s goal %.1f,%.1f,%.1f dy %.1f dxz %.1f", m.name().toLowerCase(Locale.ROOT), goal.x(), goal.y(), goal.z(),
                    goal.y() - s.self.pos.y(), io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(s.self.pos, goal)), s);
            listener.event(String.format(Locale.ROOT,"entry ground=%s airEntry=%s floorGap=%.2f windLaunch=%s route=%s",s.self.onGround,s.lift.airEntry,s.mace.height(s.self.pos.y()),windLaunch,routeText(s.self.pos)),s);
            if (m == Method.WIND) {
                wind.start(c, WindLift.Use.ELYTRA);
                enter(Phase.WIND, s);
            } else {
                if (s.mace.wearingElytra && windLaunch) wind.start(c, WindLift.Use.ELYTRA);
                enter(!s.lift.clear ? Phase.WALKOUT : s.mace.wearingElytra ? windLaunch ? Phase.WIND : Phase.JUMP : Phase.EQUIP, s);
            }
        }
        if (now - started > LIMIT && phase != Phase.SWAPBACK) {
            listener.event("time limit", s);
            timedOut = true;
            end(false, s);
        }
        if (s.need == io.github.noncontextual.playerecho.brain.core.Need.FIGHT && s.lift.chase
                && (phase == Phase.ROUTE || phase == Phase.CLIMB) && now - started > 40) {
            var tgt = s.target();
            if (tgt != null && tgt.located() && goal != null && tgt.pos.sub(goal).length() > 20) {
                listener.event("chase target moved", s);
                end(false, s);
            }
        }
        if (s.self.gliding && (phase == Phase.ROUTE || phase == Phase.BRAKE || phase == Phase.DESCEND)) {
            stuck = stuckStep(stuck, stuckAt, s.self.pos); stuckAt = s.self.pos;
            if (stuck >= STUCK_TICKS) {
                routeFailed = true; if (s.lift.safety != null) goal = s.lift.safety;
                listener.event(String.format(Locale.ROOT, "flight stuck at y %.1f", s.self.pos.y()), s);
                enter(Phase.BRAKE, s); brake(r, s, out); return Status.RUNNING;
            }
        } else { stuck = 0; stuckAt = null; }
        switch (phase) {
            case WALKOUT -> walkOut(r, s, out);
            case EQUIP -> equip(r, c, out);
            case JUMP -> jump(r, s, out);
            case CLIMB -> climb(r, s, out);
            case ROUTE -> route(r, s, out);
            case BRAKE -> brake(r, s, out);
            case DESCEND -> descend(r, s, out);
            case WIND -> windLift(r, c, out);
            case AIR -> air(r, s, out);
            case SWAPBACK -> swapBack(r, s, out);
            default -> {}
        }
        return Status.RUNNING;
    }

    void resumeRoute(Snapshot s, java.util.List<Vec3> fresh, long originalStart, FireworkRequest request) {
        flightLeader = null;
        method = Method.ELYTRA; route = java.util.List.copyOf(fresh); flown = null; goal = route.getLast(); waypoint = 0; hop = false;
        started = originalStart; revoked = revocationStarted = escaping = false;
        routeFailed = landingBraked = timedOut = ok = false; landChest = false;
        fireworkRequest = request; if (escape != null) escape.firework(request);
        enter(Phase.ROUTE, s);
    }

    void handedOff(Snapshot s) {
        if (crossing()) pearl.cancel();
        phase = Phase.IDLE; route = java.util.List.of(); revoked = revocationStarted = escaping = false;
        cooldownUntil = s.tick + COOLDOWN; listener.released(s);
    }

    void stopContinuation(Snapshot s) {
        if (s.self.onGround || s.self.inWater) handedOff(s);
    }

    /** 接续过了期限被结束（FlightContinuation.OVERRUN）：撤销，下一 tick 起走自己的收尾（换回胸甲落地） */
    void revokeAfterContinuation() {
        revoked = true;
    }

    /** 推进契约判卡死（x1 §4 第 4 步）：放下接续、回到空闲并进冷却，不跑换回胸甲（收尾本身可能就是卡住的那一段） */
    @Override
    public void forceEnd(Snapshot s) {
        if (continuation != null) continuation.release(FlightContinuation.Source.FOLLOW);
        escaping = false;
        // 珍珠扔到一半被判卡死：对选路是这个落点的一次失败（不是宿主自己换了计划）
        if (crossing()) ended(s.tick, method, false, true);
        listener.event("force end " + phase, s);
        if (phase != Phase.IDLE || revoked) handedOff(s);
    }

    private Status revokedFrame(SkillRun r, Snapshot s, IntentSink out) {
        if (!revocationStarted) {
            revocationStarted = true;
            route = java.util.List.of(); timedOut = false; ok = false;
            double floor = Double.isFinite(s.mace.groundY) ? s.mace.groundY : s.self.pos.y();
            goal = s.lift.safety != null ? s.lift.safety : new Vec3(s.self.pos.x(), floor, s.self.pos.z());
            enter(Phase.SWAPBACK, s);
        }
        swapBack(r, s, out);
        return Status.RUNNING;
    }

    private void enter(Phase ph, Snapshot s) {
        phase = ph;
        phaseAt = s.tick;
        presses = 0; stuck = 0;
        if (ph == Phase.JUMP) { jumpHeld = false; jumpRequestAt = Long.MIN_VALUE / 2; }
        if (ph == Phase.SWAPBACK) groundedAt = s.self.onGround ? s.tick : -1;
        if (ph != Phase.AIR) cutSafe = false;
        listener.event(ph.name().toLowerCase(Locale.ROOT), s);
    }

    /** 新计数：没有上一 tick 位置为 0，位移 < STUCK_MOVE 加一，否则清零 */
    static int stuckStep(int count, Vec3 last, Vec3 now) {
        if (last == null) return 0;
        return now.sub(last).length() < STUCK_MOVE ? count + 1 : 0;
    }

    private double yawToGoal(Snapshot s) {
        // 短程跳朝落点本身（出沿点在起飞点前 3–4 格，跑过它以后朝它就是往回转：11-17 downhill 实测走到沿口时转身 −159°）
        Vec3 at = !route.isEmpty() && !hop && (phase == Phase.EQUIP || phase == Phase.JUMP || phase == Phase.ROUTE) ? route.get(waypoint) : goal;
        double gx = at.x() - s.self.pos.x(), gz = at.z() - s.self.pos.z();
        return Math.hypot(gx, gz) > 0.3 ? Ballistics.yawTo(gx, gz) : s.self.yaw;
    }

    /** 移动键一捆，带飞行计划（§2.0：推演模型管不到鞘翅 / 风弹，输入层不按悬崖去掉键） */
    private static void keys(SkillRun r, IntentSink out, int forward, boolean jump) {
        keys(r, out, forward, jump, false);
    }

    private static void keys(SkillRun r, IntentSink out, int forward, boolean jump, boolean sneak) {
        out.submit(Intent.of(r).put(Channel.MOVE_PLANAR, new Move(forward, 0)).put(Channel.JUMP, jump).put(Channel.SPRINT, false)
                .put(Channel.SNEAK, sneak).plan(MoveGuard.Plan.flight("followLift")));
    }

    private static void look(SkillRun r, IntentSink out, Snapshot s, double yaw, double pitch) {
        out.submit(Intent.of(r).put(Channel.LOOK, new Aim(MaceKit.along(s, yaw, pitch))));
    }

    private static void travelLook(SkillRun r, IntentSink out, Snapshot s, double yaw, double pitch) {
        out.submit(Intent.of(r).put(Channel.LOOK, Aim.steady(MaceKit.along(s, yaw, pitch))));
    }

    /** A blocked launch returns to ordinary navigation; backing away blindly cannot find a side exit. */
    private void walkOut(SkillRun r, Snapshot s, IntentSink out) {
        if (s.lift.clear && s.self.onGround) {
            enter(s.mace.wearingElytra ? Phase.JUMP : Phase.EQUIP, s);
            return;
        }
        // B3-2b：打分验过的起飞格（s.lift.takeoff）在旁边就走过去（不带飞行计划：地面推演照常）
        Vec3 to = s.lift.takeoff;
        if (to != null && s.self.onGround && s.tick - phaseAt < WALKOUT_LIMIT && io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(s.self.pos, to) > 0.25) {
            travelLook(r, out, s, Ballistics.yawTo(to.x() - s.self.pos.x(), to.z() - s.self.pos.z()), 0);
            out.submit(Intent.of(r).put(Channel.MOVE_PLANAR, new Move(1, 0)).put(Channel.JUMP, false).put(Channel.SPRINT, false).put(Channel.SNEAK, false));
            return;
        }
        end(false, s);
    }

    /** B3-2b：走到起飞格的上限 tick（Goals.TAKEOFF_REACH 3 格按行走 4.3 格 / s 约 14 tick，留余量） */
    static final int WALKOUT_LIMIT = 40;

    /** 地面穿鞘翅：选鞘翅格右键（胸甲换到这一格），每 3 tick 按一次 */
    private void equip(SkillRun r, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        MaceView m = s.mace;
        keys(r, out, 0, false);
        look(r, out, s, yawToGoal(s), -30);
        if (m.wearingElytra) {
            windLaunch &= windReady(s);
            if (windLaunch) wind.start(c, WindLift.Use.ELYTRA);
            enter(windLaunch ? Phase.WIND : Phase.JUMP, s);
            return;
        }
        if (s.tick - phaseAt > 20 || m.elytraHotbar < 0) {
            end(false, s);
            return;
        }
        if ((s.tick - phaseAt) % 3 == 0) use(r, out, m.elytraHotbar);
    }

    private static boolean windReady(Snapshot s) {
        double gap=s.mace.height(s.self.pos.y());
        return !s.lift.airEntry && WindLift.available(s) && Double.isFinite(gap) && gap>=-.1 && gap<=.6;
    }

    /** 起飞：T 按空格、T+1 松、T+2 起空中再按（边沿 → 展开），没展开每 3 tick 再按（同 ElytraFlight 的地面起飞） */
    private void jump(SkillRun r, Snapshot s, IntentSink out) {
        long k = s.tick - phaseAt;
        boolean walkOff = hop && s.self.onGround && k < HOP_WALK;
        if (route.isEmpty()) look(r, out, s, yawToGoal(s), -80);
        // 短程跳起飞前后都把俯仰摆好（普通视角）：往上的跳（出沿点高过起飞点）略抬头，截断推力的跳按推力俯仰，开翼当 tick 就能放；纯滑翔的平视
        else if (hop) { if (!s.self.gliding) look(r, out, s, yawToGoal(s), windLaunch ? io.github.noncontextual.playerecho.brain.core.GlideHop.WIND_RISE_PITCH : route.get(0).y() > hopStartY + 0.5 ? -15 : hopGlide ? 0 : io.github.noncontextual.playerecho.brain.core.GlideHop.PUSH_PITCH); }
        else if (!walkOff) travelLook(r, out, s, yawToGoal(s), -30);
        if (s.self.gliding) {
            enter(route.isEmpty() ? Phase.CLIMB : Phase.ROUTE, s);
            climbTop = s.self.pos.y();
            climbRiseAt = s.tick;
            if (route.isEmpty()) climb(r, s, out); else route(r, s, out);
            return;
        }
        if (k > 20 + (hop ? HOP_WALK : 0)) {
            end(false, s);
            return;
        }
        // 短程跳：先朝落点走下坑沿（身体整个离开沿口才掉下去，开翼时下面是空的、带着走路的速度），在空中再按跳开翼；
        // HOP_WALK tick 还在地上（栏杆挡着走不出去）就原地起跳开翼，靠烟花从栏杆上方拔过去（Case A）。起跳前鞘翅已穿好（EQUIP 在前）
        if (walkOff) {
            double yaw = yawToGoal(s);
            // 疾跑朝落点跑，沿口在 1 格内就起跳（录像起跳点离沿口 0.4–1.4，中位 1.0）；栏杆挡着时前方有碰撞面、不起跳，照旧走 HOP_WALK tick 后原地起跳
            boolean lip = hopSprint && lipAhead(s, yaw);
            if (lip) hopJumpAt = s.tick;
            if (k % 3 == 0 || lip) listener.event(String.format(Locale.ROOT, "hop %s k=%d at %.2f,%.2f,%.2f hv=%.2f yaw=%.0f sprint=%s busy=%s using=%s wall=%s", lip ? "sprint-jump" : "run-up", k,
                    s.self.pos.x(), s.self.pos.y(), s.self.pos.z(), s.self.vel.horizontalLength(), s.self.yaw, s.self.sprinting, s.mace.inventoryBusy, s.self.usingItem, s.self.wallAhead), s);
            out.submit(Intent.of(r).put(Channel.MOVE_PLANAR, new Move(1, 0)).put(Channel.JUMP, lip).put(Channel.SPRINT, hopSprint)
                    .put(Channel.SNEAK, false).plan(MoveGuard.Plan.flight(HOP_WALK_OFF)));
            MaceKit.select(r, out, hopRocketSlot(s));
            return;
        }
        // 疾跑起跳后还在往上：松开跳、按住前进与疾跑，到跳顶（竖直 ≤ HOP_OPEN_VY）再按跳开翼
        if (hop && hopSprint && !s.self.onGround && s.tick - hopJumpAt <= 12 && s.self.vel.y() > HOP_OPEN_VY) {
            out.submit(Intent.of(r).put(Channel.MOVE_PLANAR, new Move(1, 0)).put(Channel.JUMP, false).put(Channel.SPRINT, true)
                    .put(Channel.SNEAK, false).plan(MoveGuard.Plan.flight(HOP_WALK_OFF)));
            MaceKit.select(r, out, hopRocketSlot(s));
            return;
        }
        // Native input resets JUMP after each movement frame. Only consecutive native ticks need an explicit release.
        boolean press = s.tick - jumpRequestAt >= 2;
        if (press) jumpRequestAt = s.tick;
        jumpHeld = press;
        keys(r, out, route.isEmpty() ? 0 : 1, press);
        MaceKit.select(r, out, hop ? hopRocketSlot(s) : s.mace.firework);
        if (hop && press) listener.event(String.format(Locale.ROOT, "hop open at %.2f,%.2f,%.2f hv=%.2f vy=%.2f jump+%d", s.self.pos.x(), s.self.pos.y(), s.self.pos.z(),
                s.self.vel.horizontalLength(), s.self.vel.y(), s.tick - hopJumpAt), s);
    }

    /** 朝 yaw 前方 HOP_LIP_PROBE 格的 0.6 见方盒子从脚面到脚下 0.4 格不碰东西：沿口在 1 格内（碰撞查询借宿主 glideClear，未加载 / 危险也算不通） */
    private boolean lipAhead(Snapshot s, double yaw) {
        Vec3 dir = Ballistics.direction(yaw, 0), at = s.self.pos.add(new Vec3(dir.x() * HOP_LIP_PROBE, 0, dir.z() * HOP_LIP_PROBE));
        return glideClear.clear(at.add(new Vec3(0, 0.05, 0)), at.add(new Vec3(0, -0.4, 0)), 0);
    }

    /** 短程跳用的烟花格：快捷栏里飞行时长最短的那组（录像场景 1 用一级，只推几 tick 就换甲）；没有照旧 */
    private static int hopRocketSlot(Snapshot s) { return s.mace.fireworkLow >= 0 ? s.mace.fireworkLow : s.mace.firework; }

    private static int hopRocketFlight(Snapshot s) { return s.mace.fireworkLow >= 0 ? s.mace.fireworkLowFlight : s.mace.fireworkFlight; }

    /** Navigator supplied the corridor; flight input follows it without replacing platform-underhang avoidance. */
    private void route(SkillRun r, Snapshot s, IntentSink out) {
        if (!s.self.gliding) { airborne(r, s, out); return; }
        if (hop) { hopFly(r, s, out); return; }
        if (!s.lift.routeClear) {
            routeFailed = true;
            if (s.lift.safety != null) goal = s.lift.safety;
            listener.event("route blocked; brake for landing", s);
            enter(Phase.BRAKE, s); brake(r, s, out); return;
        }
        if (lowSupply(s) && !(s.mace.elytraDurability >= ELYTRA_LOW && glideSurplus(s, route.get(waypoint), goal))) {
            routeFailed = true;
            if (s.lift.safety != null) goal = s.lift.safety;
            listener.event(String.format(Locale.ROOT, "low supply (rockets %d+%d, elytra %.2f); land early", s.mace.fireworks, s.mace.rocketStock, s.mace.elytraDurability), s);
            enter(Phase.BRAKE, s); brake(r, s, out); return;
        }
        // W3-8：跟飞首领重排，或出了走廊后排航线从当前位置重出了一条（同一条飞行、换计划）
        boolean replanned = flown != null && s.lift.plan != null && s.lift.plan != flown && s.lift.plan.planned() > flown.planned()
                && route.equals(flown.route()) && s.lift.plan.route().equals(s.lift.route);
        if ((canTrack(s.lift.followLeader) || replanned) && !s.lift.route.isEmpty() && !route.equals(s.lift.route)) {
            route = s.lift.route;
            flown = s.lift.plan != null && s.lift.plan.route().equals(route) ? s.lift.plan : null;
            routeBends = bends(route, s.self.pos);
            goal = route.getLast();
            waypoint = 0;
            travel.retarget(route);
            if (replanned) listener.event("replanned " + routeText(s.self.pos), s);
        }
        travel.observe(route, s);
        double dist = io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(s.self.pos, goal), speed = s.self.vel.horizontalLength();
        // O11-KO-5
        // W3-8：进场点以前也可以开始滑向落点，只要这条直线在计划的走廊里、高出地面剖面（排航线时的高度图，不读世界）
        boolean early = flown != null && s.self.pos.y() > goal.y() + LAND_DY
                && flown.glideClear(s.self.pos, goal, io.github.noncontextual.playerecho.brain.control.route.RouteParams.LANDING_GLIDE_MARGIN);
        if ((!routeBends || waypoint >= route.size() - 2) && (TravelGlide.finalLeg(route, s.self.pos, goal, LAND_DY) || early) && dist < Math.max(16, travel.approachDistance(s))) {
            listener.event(String.format(Locale.ROOT, "final leg dist %.1f approach %.1f route=%s", dist, travel.approachDistance(s), routeText(s.self.pos)), s);
            enter(Phase.BRAKE, s); brake(r, s, out); return;
        }
        while (waypoint < route.size() - 2 && nextLeg(s.self.pos)) waypoint++;
        Vec3 at = route.get(waypoint);
        // O11-KO-5
        if (waypoint == route.size() - 2 && (io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(s.self.pos, at) < 6 && TravelGlide.finalLeg(route, s.self.pos, goal, LAND_DY)
                || waypoint > 0 && passed(route.get(waypoint - 1), at, s.self.pos) && s.self.pos.y() > goal.y() + LAND_DY)) {
            enter(Phase.BRAKE, s); brake(r, s, out); return;
        }
        double yaw = yawToGoal(s), pitch = Math.clamp(Ballistics.pitchTo(at.x() - s.self.pos.x(), at.y() - s.self.eye.y(), at.z() - s.self.pos.z()), -35, ROUTE_DIVE);
        travelLook(r, out, s, yaw, pitch); keys(r, out, 0, false);
        boolean aligned = Math.abs(Angles.signedDiff(s.self.yaw, yaw)) < 20 && Math.abs(s.self.pitch - pitch) < 15;
        boolean climbNeeded = at.y() - s.self.pos.y() > 4;
        boolean fire = routeRocket(aligned, waypoint, climbNeeded, dist, s.mace.fireworkFlight, speed, glideSurplus(s, at, goal));
        rocket(r, s, out, fire);
        if ((s.tick - phaseAt) % 10 == 0) listener.event(String.format(Locale.ROOT, "route wp=%d dist=%.1f y=%.1f hv=%.2f vy=%.2f pitch=%.0f/%.0f yawDiff=%.0f boost=%d climb=%s aligned=%s fire=%s",
                waypoint, dist, s.self.pos.y(), speed, s.self.vel.y(), s.self.pitch, pitch, Angles.signedDiff(s.self.yaw, yaw), s.self.fireworkBoostLeft, climbNeeded, aligned, fire), s);
    }

    /**
     * 跟随航线该提前降落（作者 2026-11-17「烟花不多 / 鞘翅快坏了就早点落」）：穿着的鞘翅剩余耐久 &lt; ELYTRA_LOW，或快捷栏与背包都没有推进烟花、
     * 身上也没有正在推的。route() 里烟花没了但滑翔余量够落点的照常滑过去；鞘翅快坏了直接降。宿主据此算安全落点（s.lift.safety）
     */
    public static boolean lowSupply(Snapshot s) {
        return s.mace.wearingElytra && s.mace.elytraDurability < ELYTRA_LOW
                || s.mace.firework < 0 && s.mace.rocketStock == 0 && s.self.fireworkBoostLeft <= 0;
    }

    /**
     * 短程跳（作者 2026-11-17「很近的距离鞘翅都不用，滑过来明明很简单」，design/role_travel.md「2026-11-17 短程滑翔」）：每 tick 用 GlideHop 把身体往前推演
     * 20 tick、在正对落点 ±25° 的俯仰里挑一条不撞的（带推力时另试往上拔的几档，贴着栏杆起飞用）。烟花只在纯滑翔够不着落点、水平速度 &lt; 1.2 时放，往下滑得到的一发不放；
     * 推演顶点超过 max(起飞点, 落点) + HOP_APEX 的加罚分，同层短坑因此贴着坑口飞过去、不先竖直冲上去。碰到落点那一层地面滑翔自然断，着地由 air() 判
     */
    private void hopFly(SkillRun r, Snapshot s, IntentSink out) {
        double gx = goal.x() - s.self.pos.x(), gz = goal.z() - s.self.pos.z();
        boolean boosted = s.self.fireworkBoostLeft > 0 || fireworkRequest.pending();
        // 不带推力飞过了落点：朝向不变、落在前面再走回来（作者 11-17 录像场景 1、2：0/9 次空中掉头，场景 2 着地过对岸沿口 10.6–11.7）
        double yaw = !boosted && pastGoal(s) ? Ballistics.yawTo(goal.x() - hopFrom.x(), goal.z() - hopFrom.z())
                : Math.hypot(gx, gz) > 0.3 ? Ballistics.yawTo(gx, gz) : s.self.yaw;
        int slot = hopRocketSlot(s), life = Ballistics.fireworkLifeMin(hopRocketFlight(s));
        int boostLeft = boosted ? (int) Math.max(1, rocketAt + life - s.tick) : 0;
        // O11-KO-2
        double hopH = hopHeight(s), hopHv = s.self.vel.horizontalLength();
        // W5R-G1
        if (hopRising && windLaunch && hopGlide && !boosted && s.self.vel.y() > 0)
            hopRising = io.github.noncontextual.playerecho.brain.core.GlideHop.riseShort(hopH, hopHv, s.self.vel.y(), s.self.fallDistance, s.self.pitch, io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(s.self.pos, goal));
        if (hopRising && windLaunch && hopGlide && !boosted && s.self.vel.y() > 0) {
            look(r, out, s, yaw, io.github.noncontextual.playerecho.brain.core.GlideHop.WIND_RISE_PITCH); keys(r, out, 0, false);
            MaceKit.select(r, out, slot);
            if ((s.tick - phaseAt) % 5 == 0) listener.event(String.format(Locale.ROOT, "hop rise above=%.1f vy=%.2f pitch=%.0f", s.self.pos.y() - goal.y(), s.self.vel.y(), s.self.pitch), s);
            return;
        }
        // 没有烟花（或规划成纯滑翔）、掉到落点那一层下面 1.5 格以上（撞在对岸沿口下、没够着）：这次算落空，平着滑下去落地，交还地面赶路 / 下次起飞。
        // 有烟花的照常按推演放一发拔出来（同层短跳走下沿口、开翼放烟花之前本来就会低过沿口 1–2 格）
        // O11-KO-3
        boolean shortfall = s.self.pos.y() - goal.y() < -1.5 && !boosted;
        if (shortfall && (slot < 0 || hopGlide && !overVoid(s))) {
            if (!routeFailed) listener.event(String.format(Locale.ROOT, "hop fell short above %.1f dist %.1f; glide down", s.self.pos.y() - goal.y(), io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(s.self.pos, goal)), s);
            routeFailed = true; hopOk = false;
            look(r, out, s, yaw, 20); keys(r, out, 0, false);
            MaceKit.select(r, out, slot);
            return;
        }
        if (zoneCut(s)) {
            cutAt = s.tick; cutSafe = true; cutDiag(s);
            keys(r, out, 0, false, false);
            use(r, out, s.mace.chestHotbar);
            listener.event(String.format(Locale.ROOT, "hop zone cut above %.1f dist %.1f vy %.2f hv %.2f", s.self.pos.y() - goal.y(), io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(s.self.pos, goal),
                    s.self.vel.y(), s.self.vel.horizontalLength()), s);
            enter(Phase.AIR, s);
            return;
        }
        if (!boosted && s.tick - hopReachAt >= HOP_REACH_EVERY) {
            hopReachPitch = io.github.noncontextual.playerecho.brain.core.GlideHop.reachPitch(s.self.pos, s.self.vel, yaw, goal, glideClear);
            hopReach = !Double.isNaN(hopReachPitch);
            hopReachAt = s.tick;
        }
        boolean yawAligned = Math.abs(Angles.signedDiff(s.self.yaw, yaw)) < 20;
        double apexCap = Math.max(hopStartY, goal.y()) + HOP_APEX;
        // 截断推力（作者 11-17 录像场景 1）：同层（落差 ≤ 1）、快捷栏有胸甲、还没飞过落点 → 推力期间近平视，落脚区每 tick 判换甲（zoneCut）。
        // 往下好几格的跳照旧挑俯仰（ac_flight_bridge_2_railing 低 6 格：按 −6 推、实际视角抬到 −15…−23，爬到落点上方 16 格，超出换甲高度上限）
        boolean cutPush = !hopGlide && s.mace.chestHotbar >= 0 && Math.abs(goal.y() - hopStartY) <= 1 && !pastGoal(s);
        // 往下的跳（落点低于起飞点 1 格以上）不放烟花时按俯仰曲线（录像场景 2）
        double span = hopStartY - goal.y() >= 1 && hopFrom != null ? Math.max(1, io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(hopFrom, goal)) : Double.NaN;
        var d = io.github.noncontextual.playerecho.brain.core.GlideHop.decide(s.self.pos, s.self.vel, yaw, s.self.pitch, yawAligned, boostLeft, slot >= 0 && (!hopGlide || shortfall), life,
                hopReach ? hopReachPitch : Double.NaN, hopReach, goal, apexCap, span, cutPush, glideClear);
        hopOk = d.sim() != null && !d.sim().low();
        // 普通视角（不是赶路的平稳视角）：1.5 格 / tick 的推力下转头慢几 tick 就冲过落点（ac_flight_bridge_1 实测平稳视角俯仰落后 5–9 tick，冲到首领后面 16 格才掉头）
        // O11-KO-1（短程跳带推力、没胸甲可换：同一俯冲触地）
        double hopDist = io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(s.self.pos, goal), hopAbove = s.self.pos.y() - goal.y();
        boolean contact = boosted && s.mace.chestHotbar < 0 && !pastGoal(s) && hopAbove > -0.5 && hopDist <= Math.max(0, hopAbove) + 1 + hopHv * BOOST_DIVE_LAG;
        double pitch = contact ? Math.clamp(Ballistics.pitchTo(goal.x() - s.self.pos.x(), goal.y() - 1 - s.self.pos.y(), goal.z() - s.self.pos.z()), 10, 60) : d.pitch();
        // W5R-G1
        if (hopGlide && !boosted && !d.fire() && !hopFlared)
            hopFlared = io.github.noncontextual.playerecho.brain.core.GlideHop.pullUpDue(hopH, hopHv, s.self.vel.y(), s.self.fallDistance, s.self.pitch, pitch);
        if (hopFlared && !boosted) pitch = Ballistics.flarePitch(s.self.vel.y());
        look(r, out, s, yaw, pitch); keys(r, out, 0, false, contact);
        rocket(r, s, out, d.fire(), slot, hopRocketFlight(s));
        if ((s.tick - phaseAt) % 5 == 0 || d.fire() || boosted) listener.event(String.format(Locale.ROOT, "hop dist=%.1f above=%.1f hv=%.2f vy=%.2f pitch=%.0f/%.0f boost=%d reach=%s push=%s fire=%s flared=%s sim=%s",
                io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(s.self.pos, goal), s.self.pos.y() - goal.y(), s.self.vel.horizontalLength(), s.self.vel.y(), s.self.pitch, pitch, boostLeft, hopReach, cutPush, d.fire(), hopFlared,
                d.sim() == null ? "blocked" + blockedWhy(s, yaw) : d.sim().arrived() ? "arrive" : d.sim().low() ? "low" : "open"), s);
    }

    /** W5R-G1：离落点那一层多高，脚下地面更高时按脚下 */
    private double hopHeight(Snapshot s) {
        double above = s.self.pos.y() - goal.y(), ground = s.mace.height(s.self.pos.y());
        return Double.isFinite(ground) ? Math.min(above, ground) : above;
    }

    /** 诊断：航点相对 from 的 (dx, dy, dz) */
    private String routeText(Vec3 from) {
        StringBuilder b = new StringBuilder("[");
        for (Vec3 v : route) b.append(String.format(Locale.ROOT, "(%.1f %.1f %.1f)", v.x() - from.x(), v.y() - from.y(), v.z() - from.z()));
        return b.append(']').toString();
    }

    /** O11-KO-5 */
    private boolean routeBends;
    static final double BEND_XZ = 6;

    /** O11-KO-5：进场点离「起点 → 落点」直线的水平距离超过 BEND_XZ */
    static boolean bends(java.util.List<Vec3> route, Vec3 from) {
        if (route.size() < 2) return false;
        Vec3 a = route.get(route.size() - 2), g = route.getLast();
        double gx = g.x() - from.x(), gz = g.z() - from.z(), len = Math.hypot(gx, gz);
        return len > 1e-6 && Math.abs((a.x() - from.x()) * gz - (a.z() - from.z()) * gx) / len > BEND_XZ;
    }

    /**
     * W3-8：换下一个航点。有计划：身体已在下一段的净空走廊里（不提前 6 格切角），或已过这一腿在航点处的垂面且高差 &lt; 5；
     * 没有计划（续飞、召来入场）照旧水平 6 格、高差 5 格内
     */
    private boolean nextLeg(Vec3 self) {
        Vec3 at = route.get(waypoint);
        boolean level = Math.abs(self.y() - at.y()) < 5;
        if (flown == null) return io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(self, at) < 6 && level;
        return flown.contains(waypoint + 1, self) || level && passed(flown.points().get(waypoint), at, self);
    }

    /** O11-KO-5：过了 from → to 这一腿在 to 处的垂面 */
    private static boolean passed(Vec3 from, Vec3 to, Vec3 self) {
        double lx = to.x() - from.x(), lz = to.z() - from.z();
        return (self.x() - to.x()) * lx + (self.z() - to.z()) * lz >= 0;
    }

    /** O11-KO-3 */
    private boolean overVoid(Snapshot s) {
        return Double.isNaN(s.mace.groundY) || goal.y() - s.mace.groundY > SAFE_DROP;
    }

    /** 沿起飞点 → 落点的方向已经飞过落点 */
    private boolean pastGoal(Snapshot s) {
        if (hopFrom == null) return false;
        double ux = goal.x() - hopFrom.x(), uz = goal.z() - hopFrom.z();
        return (goal.x() - s.self.pos.x()) * ux + (goal.z() - s.self.pos.z()) * uz < 0;
    }

    /** 诊断：全撞时正对落点那一条在第几 tick、撞在哪 */
    private String blockedWhy(Snapshot s, double yaw) {
        double aim = Ballistics.pitchTo(goal.x() - s.self.pos.x(), goal.y() - s.self.pos.y(), goal.z() - s.self.pos.z());
        var sim = io.github.noncontextual.playerecho.brain.core.GlideHop.simulate(s.self.pos, s.self.vel, yaw, s.self.pitch, aim, 0, goal, io.github.noncontextual.playerecho.brain.core.GlideHop.HORIZON, glideClear);
        return String.format(Locale.ROOT, "(aim %.0f t=%d end %.1f,%.1f,%.1f goal %.1f,%.1f,%.1f start-clear=%s)", aim, sim.ticks(), sim.end().x(), sim.end().y(), sim.end().z(),
                goal.x(), goal.y(), goal.z(), glideClear.clear(s.self.pos, s.self.pos, 0));
    }

    /**
     * 航线段放不放烟花（朝向到位之外）：起飞那一腿（第一个航点，在头顶上方 > 4 格）一定要推——地面跳起开翼只有一两格高，不推几格就落地
     * （11-06 ac_flight_supply_mixed：离落点 63.9 格、三级烟花的巡航门 28 + 3 × 12 = 64，开翼滑 6 格落地、一发没放）。
     * 巡航补速才看「离落点够远（一发的余劲用得完）、慢、没有滑翔余量」；后面的航点要爬升也照旧受距离门管，不在进场附近再推一发
     */
    static boolean routeRocket(boolean aligned, int waypoint, boolean climbNeeded, double dist, int fireworkFlight, double speed, boolean glideSurplus) {
        if (!aligned) return false;
        if (waypoint == 0 && climbNeeded) return true;
        return dist > 28 + fireworkFlight * 12 && (climbNeeded || speed < 1.15 && !glideSurplus);
    }

    /** Convert cruise speed into a bounded upward arc before the existing slow landing approach. */
    private void brake(SkillRun r, Snapshot s, IntentSink out) {
        if (!s.self.gliding) { airborne(r, s, out); return; }
        if (!route.isEmpty()) {
            enter(Phase.DESCEND, s);
            routeLanding(r, s, out);
            return;
        }
        keys(r, out, 0, false);
        // Pulling up during an attached rocket turns braking into another powered climb.
        travelLook(r, out, s, yawToGoal(s), s.self.fireworkBoostLeft > 0 ? 0 : -65);
        MaceKit.select(r, out, s.mace.firework);
        if (s.self.vel.horizontalLength() < .22 && s.self.fireworkBoostLeft <= 0) enter(Phase.DESCEND, s);
    }

    /**
     * W4-E：竖直爬升（CLIMB）的目标脚高：落点上方 above 格；搭路改飞（AC-FLIGHT-BRIDGE-1）飞向不高于自己的落点时按起飞点算（不然一发都不放、
     * 从起跳高度直接滑，滑不过坑）。M0 打分（TravelIntent.liftable → Primitives.climbCost）按同一个目标算顶下爬升的代价
     */
    public static double climbTarget(double goalY, double feetY, boolean overBridge, double above) {
        return (overBridge ? Math.max(goalY, feetY) : goalY) + above;
    }

    /**
     * 爬升：竖直放烟花爬到落点上方 climbAbove 格（只凭现有上升速度升得到就不放新的一发，Primitives.climbFires），烟花推力用完再放下一发；
     * 到了那一高度转下降。连续 CLIMB_STALL tick 没再升高（撞到头顶的东西）算这一次落空
     */
    private void climb(SkillRun r, Snapshot s, IntentSink out) {
        if (!s.self.gliding) {
            airborne(r, s, out);
            return;
        }
        keys(r, out, 0, false);
        double y = s.self.pos.y(), rise = goal.y() + climbAbove - y, dist = io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(s.self.pos, goal);
        if (y > climbTop + 0.5) {
            climbTop = y;
            climbRiseAt = s.tick;
        } else if (s.tick - climbRiseAt > CLIMB_STALL) {
            listener.event(String.format(Locale.ROOT, "climb stalled y %.1f rise %.1f", y, rise), s);
            end(false, s);
            return;
        }
        if (rise <= 0) {
            enter(Phase.DESCEND, s);
            descend(r, s, out);
            return;
        }
        // 竖直上去，不朝落点斜：台子可能悬在头顶旁边，斜着爬会从下面撞上台沿（末地返回门实测）；水平那段交给下降段绕圈进场
        // 还没高过台面时背着落点（−89° 时烟花推力仍有一点水平分量，朝着落点会漂进悬在旁边的台子底下）
        look(r, out, s, y < goal.y() + 1.5 ? yawToGoal(s) + 180 : yawToGoal(s), -89);
        rocket(r, s, out, s.self.pitch < -45 && io.github.noncontextual.playerecho.brain.control.route.Primitives.climbFires(rise, s.self.vel.y()));
    }

    /** 烟花：手上没有正在推的那发、离上一发 ≥ 6 tick 才放（cond 由调用方给：朝向到位等） */
    private void rocket(SkillRun r, Snapshot s, IntentSink out, boolean cond) {
        rocket(r, s, out, cond, s.mace.firework, s.mace.fireworkFlight);
    }

    private void rocket(SkillRun r, Snapshot s, IntentSink out, boolean cond, int slot, int flight) {
        boolean go = cond && !fireworkRequest.pending() && s.self.fireworkBoostLeft <= 0 && s.tick - rocketAt >= 6 && slot >= 0 && !s.self.glideStalled;
        if (go) {
            use(r, out, slot);
            fireworkRequest.submit(s.tick, s.mace.rocketStock, flight, s.self.fireworkBoostLeft > 0);
            rocketAt = s.tick;
            rocketFlight = flight;
            listener.event(String.format(Locale.ROOT, "rocket y %.1f above %.1f", s.self.pos.y(), s.self.pos.y() - goal.y()), s);
        } else {
            MaceKit.select(r, out, slot);
        }
    }

    /**
     * 下降：爬升的余劲还在往上冲时一直仰头（竖直速度自己耗尽，不转成水平速度——低头 / 平视会把上冲换成 1.5 格 / tick 的水平速度冲过台子，
     * follow-lift 第 3、8 轮实测）。到顶以后照虚空回程的进场（Descend.voidGlide，AC-END-4 在 5 × 5 平台上标定过）：按当前水平速度 5 tick 内
     * 飞得到就扎下去（高过 0.5 格低头 89°，最后 1.5 格瞄首领那边、台子里面），否则看着落点滑过去（俯仰 10–60°）。
     * 掉到落点上方 1 格以下还没到：斜着朝落点上方 3 格放烟花补高度（不再竖直放，竖直一发要冲 30 格）。抽中 landChest 的在落点正上方、≤ 4 格、
     * 几乎没有水平速度时换回胸甲直落
     */
    private void descend(SkillRun r, Snapshot s, IntentSink out) {
        if (!s.self.gliding) {
            airborne(r, s, out);
            return;
        }
        if (!route.isEmpty()) { routeLanding(r, s, out); return; }
        double dist = io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(s.self.pos, goal), above = s.self.pos.y() - goal.y(), hv = Math.hypot(s.self.vel.x(), s.self.vel.z());
        // Input is applied on the following movement frame; waiting for onGround can miss the first ledge contact.
        keys(r, out, 0, false, landingContact(s));
        if ((s.tick - phaseAt) % 5 == 0)
            listener.event(String.format(Locale.ROOT, "descend above %.1f dist %.1f vy %.2f hv %.2f pitch %.0f", above, dist, s.self.vel.y(), hv, s.self.pitch), s);
        // O11-KO-1
        boolean closing = (goal.x() - s.self.pos.x()) * s.self.vel.x() + (goal.z() - s.self.pos.z()) * s.self.vel.z() > 0;
        if (s.self.fireworkBoostLeft > 0 && above > 0 && (closing || dist > hv * BOOST_DIVE_LAG + BOOST_DIVE_LAG) && boostToGoal(s)) {
            if (zoneCut(s)) {
                cutAt = s.tick; cutSafe = true; cutDiag(s);
                keys(r, out, 0, false, false);
                use(r, out, s.mace.chestHotbar);
                listener.event(String.format(Locale.ROOT, "boost zone cut above %.1f dist %.1f vy %.2f hv %.2f", above, dist, s.self.vel.y(), hv), s);
                enter(Phase.AIR, s);
                return;
            }
            Vec3 aim = new Vec3(goal.x(), goal.y() + (dist <= above + hv * BOOST_DIVE_LAG ? -1 : climbAbove), goal.z());
            double pitch = Math.clamp(Ballistics.pitchTo(aim.x() - s.self.pos.x(), aim.y() - s.self.pos.y(), aim.z() - s.self.pos.z()), -30, 60);
            look(r, out, s, dist > OVER ? yawToGoal(s) : s.self.yaw, pitch);
            MaceKit.select(r, out, s.mace.firework);
            return;
        }
        if (s.self.vel.y() > 0 && above > 1 || s.self.fireworkBoostLeft > 0 && above > 0 && !closing) {
            // B3-2b（o11_batch3_interfaces §B3-2 二次落地）：长时烟花多出 flight 1 那一份的推力会冲过头，放平绕着落点飞
            double boost = s.self.fireworkBoostLeft > 0 ? Math.max(0, rocketAt + Ballistics.boostTicks(rocketFlight) - s.tick) : 0;
            double base = Math.min(boost, Math.max(0, rocketAt + Ballistics.boostTicks(1) - s.tick));
            if (Ballistics.boostRise(s.self.vel.y(), boost)
                    - Ballistics.boostRise(s.self.vel.y(), base) > io.github.noncontextual.playerecho.brain.control.route.RouteParams.CLIMB_OVERSHOOT) {
                look(r, out, s, yawToGoal(s) + 90 - Math.max(-40, Math.min(40, (dist - ORBIT) * 8)), 0);
            } else {
                look(r, out, s, yawToGoal(s), -89);
            }
            MaceKit.select(r, out, s.mace.firework);
            return;
        }
        if (!landingBraked && above > 4 && hv > .3 && dist <= hv * 12 + 2) {
            landingBraked = true;
            listener.event(String.format(Locale.ROOT, "landing brake above %.1f dist %.1f hv %.2f", above, dist, hv), s);
            enter(Phase.BRAKE, s); brake(r, s, out);
            return;
        }
        if (diveCut(s) || zoneCut(s)) {
            use(r, out, s.mace.chestHotbar);
            cutAt = s.tick; cutSafe = true; cutDiag(s);
            listener.event(String.format(Locale.ROOT, "dive cut above %.1f dist %.1f vy %.2f hv %.2f", above, dist, s.self.vel.y(), hv), s);
            enter(Phase.AIR, s);
            return;
        }
        if (dist <= OVER && above <= 4 && hv <= 0.15 && landChest && s.mace.chestHotbar >= 0
                && DiveCut.supported(DiveCut.contact(s.self.pos, s.self.vel, goal.y(), 0, 60), knownSupport.apply(goal), goal.y())) {
            use(r, out, s.mace.chestHotbar);
            listener.event(String.format(Locale.ROOT, "chest drop above %.1f dist %.1f", above, dist), s);
            enter(Phase.AIR, s);
            return;
        }
        double yaw = yawToGoal(s);
        if (above < 1 && dist > OVER) {
            double pitch = Math.max(-40, Math.min(0, Ballistics.pitchTo(goal.x() - s.self.pos.x(), goal.y() + 3 - s.self.eye.y(), goal.z() - s.self.pos.z())));
            look(r, out, s, yaw, pitch);
            rocket(r, s, out, Math.abs(Angles.signedDiff(s.self.yaw, yaw)) < 25);
            return;
        }
        MaceKit.select(r, out, s.mace.firework);
        landingLook(r, s, out);
    }

    /** O11-KO-1 */
    private long boostChecked = Long.MIN_VALUE;
    private boolean boostClear;

    private boolean boostToGoal(Snapshot s) {
        if (boostChecked < started) {
            boostChecked = s.tick;
            boostClear = pathClear(s.self.pos, new Vec3(goal.x(), goal.y() + climbAbove, goal.z()));
        }
        return boostClear;
    }

    /** OR1126 #10 */
    private boolean pathClear(Vec3 from, Vec3 to) {
        int n = Math.max(1, (int) Math.ceil(to.sub(from).length() / 2));
        if (n > 64) return false;
        for (int i = 1; i <= n; i++)
            if (!glideClear.clear(from.add(to.sub(from).scale((i - 1.0) / n)), from.add(to.sub(from).scale((double) i / n)), 0)) return false;
        return true;
    }

    /** Once approaching a checked route's landing area, keep steering but do not restart a powered climb. */
    private void routeLanding(SkillRun r, Snapshot s, IntentSink out) {
        travel.observe(route, s);
        if ((chestCut(s) || diveCut(s) || zoneCut(s)) && !fireworkRequest.pending()) {
            cutAt = s.tick; cutSafe = true; cutDiag(s);
            keys(r, out, 0, false, false);
            use(r, out, s.mace.chestHotbar);
            return;
        }
        TravelGlide.Choice aim = travel.steer(s, goal);
        keys(r, out, 0, false, landingContact(s));
        travelLook(r, out, s, aim.yaw(), aim.pitch());
        MaceKit.select(r, out, s.mace.firework);
        // Arrival and equipment cleanup still require actual contact in airborne()/swapBack().
    }

    /** 高度余量够滑到落点：不低于当前航点 1 格以上、余量 × GLIDE_REACH ≥ 剩余水平距离、没在失速 */
    static boolean glideSurplus(Snapshot s, Vec3 waypoint, Vec3 goal) {
        double surplus = s.self.pos.y() - goal.y();
        return s.self.pos.y() >= waypoint.y() - 1 && surplus > 0 && s.self.vel.horizontalLength() >= GLIDE_MIN_SPEED
                && surplus * GLIDE_REACH >= io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(s.self.pos, goal);
    }

    /** 换胸甲后自由下落的水平漂移（公式只写在 DiveCut 一处） */
    static double dropDrift(double hv, double vy, double height) {
        return io.github.noncontextual.playerecho.brain.core.DiveCut.dropDrift(hv, vy, height);
    }

    /**
     * 俯冲中收翅直落（作者 11-14 录像教的落法，判断写在 brain/core/DiveCut，掉落救援 ElytraNet 用同一处）：落点离目标 DIVE_XZ 格内、高度不超过上限就换。
     */
    static final int CUT_SETTLE = 5;
    private long cutAt = Long.MIN_VALUE / 2;

    private boolean diveCut(Snapshot s) {
        if (!s.mace.wearingElytra || s.mace.chestHotbar < 0 || fireworkRequest.pending() || s.self.fireworkBoostLeft > 0 || s.tick - cutAt <= 20) return false;
        return DiveCut.cutWindow(s.self.pos, s.self.vel, goal, s.self.hp, SAFE_DROP)
                && DiveCut.cut(s.self.pos, s.self.vel, goal, s.self.hp, SAFE_DROP, knownSupport.apply(goal));
    }

    /**
     * 落脚区（作者 11-17「把落脚点设为目的地周围 x 范围内的 y 高度内都脱甲降落」）：现在换回胸甲，按原版抛物线掉下去的落点在落点 ZONE_XZ 格内、
     * 那里在落点那一层有地、头上空着、掉下去这一路不撞，高度不超过 DiveCut 的上限（血够 DIVE_MAX，否则 SAFE_DROP 不掉血）——就换。
     * 原来的 diveCut / chestLanding 要落点对准到 0.9 / 1.5 格，滑过头就掉头再来（同层短跳冲过首领约 16 格）。
     * 烟花还在推也照样换：烟花只在滑翔时推，换甲那一 tick 滑翔标志就清掉（DiveCut.zoneLanding 注释），推力随之断；这一 tick 正要放的烟花（fireworkRequest）仍挡。
     * 落点前后三处都要宿主说脚下与身体不是危险方块：判「有地」用的 glideClear 碰到岩浆也是不通，岩浆湖边的首领会把兵引进岩浆
     */
    static final double ZONE_XZ = 4, ZONE_FOOTING = 0.6;

    private boolean zoneCut(Snapshot s) {
        if (!s.mace.wearingElytra || s.mace.chestHotbar < 0 || fireworkRequest.pending() || s.tick - cutAt <= 20) return false;
        // 纯滑翔、落差不到 SAFE_DROP 的沿口短程跳穿着鞘翅贴地滑到底（作者 11-17 录像场景 2：低 3 格，不放烟花、不换甲，着地竖直 −0.15、掉血 0）；
        // 风弹起跳（windLaunch）会把身体弹高十余格，不再走此豁免，过顶时由 zoneCut 正常换甲落入目标区，避免滑飞数十格
        if (hop && hopGlide && !windLaunch && hopStartY - goal.y() <= SAFE_DROP) return false;
        return dropZone(s, hop, hop ? HOP_ZONE_XZ : ZONE_XZ) != null;
    }

    /**
     * 现在换回胸甲的落点（null = 不在区里 / 不安全）。hopRule = 短程跳（作者 11-17 录像场景 1）：上升中也算（高度按最高点），落点离对岸沿口至少 HOP_LIP 格——
     * 沿飞行方向往回 HOP_LIP 格、往前 ZONE_FOOTING 格都有地且安全；否则落点前后各 ZONE_FOOTING 格。xz = 落点离 goal 至多几格。
     * 碰撞查询：落点头上空、现在 → 最高点 → 落点这一路不撞
     */
    private Vec3 dropZone(Snapshot s, boolean hopRule, double xz) {
        var drop = io.github.noncontextual.playerecho.brain.core.DiveCut.zoneDrop(s.self.pos, s.self.vel, goal, s.self.hp, SAFE_DROP, hopRule);
        if (drop == null) return null;
        return checkedDrop(s, drop, hopRule, xz);
    }

    private Vec3 checkedDrop(Snapshot s, DiveCut.Drop drop, boolean hopRule, double xz) {
        Vec3 land = drop.land(), top = drop.top();
        if (io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(land, goal) > xz) return null;
        var key = new CheckedDrop(s.tick, s.lift.contextKey, s.lift.lifeKey, s.self.pos, s.self.vel, land, hopRule);
        if (key.equals(checkedDrop)) return DiveCut.supported(drop.contact(), cutSupport, land.y()) ? land : null;
        checkedDrop = key;
        cutSupport = DiveCut.Support.UNKNOWN;
        Vec3 floor = new Vec3(land.x(), land.y() + 0.05, land.z()), down = new Vec3(land.x(), land.y() + 0.1, land.z());
        if (!glideClear.clear(floor, new Vec3(land.x(), land.y() + 1.2, land.z()), 0)
                || !(top == s.self.pos ? pathClear(s.self.pos, down) : pathClear(s.self.pos, top) && pathClear(top, down))) return null;
        // 地面要沿飞行方向前后都有：只看落点那一个 0.6 盒子，压着台边 0.05 格也算有地，
        // 11-17 ac_flight_bridge_2_ledge / _no_rockets 实测落在台边外、掉进下面 13–14 格
        double hv = s.self.vel.horizontalLength();
        double ux = hv > 1e-6 ? s.self.vel.x() / hv : 0, uz = hv > 1e-6 ? s.self.vel.z() / hv : 0;
        String world = null;
        var tops = new java.util.ArrayList<DiveCut.Top>();
        for (double k : hopRule ? new double[]{-HOP_LIP, -1.0, -0.5, 0, ZONE_FOOTING} : new double[]{-ZONE_FOOTING, 0, ZONE_FOOTING}) {
            Vec3 at = new Vec3(land.x() + ux * k, land.y() + 0.05, land.z() + uz * k);
            if (glideClear.clear(at, new Vec3(at.x(), land.y() - 0.4, at.z()), 0)) return null;
            DiveCut.Footing observed = footing.apply(new Vec3(at.x(), land.y(), at.z()));
            if (!observed.safe()) return null;
            if (world == null) world = observed.support().world();
            tops.addAll(observed.support().in(world).tops());
        }
        DiveCut.Support support = new DiveCut.Support(world, tops);
        cutSupport = support;
        return DiveCut.supported(drop.contact(), support, land.y()) ? land : null;
    }

    /** End glide within a safe drop of the checked landing area; native equipment/contact still confirm the transition. */
    static boolean chestLanding(Snapshot s, Vec3 goal) {
        return chestLanding(s, goal, DiveCut.Support.UNKNOWN);
    }

    private boolean chestCut(Snapshot s) {
        return chestWindow(s, goal) && chestLanding(s, goal, knownSupport.apply(goal));
    }

    static boolean chestLanding(Snapshot s, Vec3 goal, DiveCut.Support support) {
        return chestWindow(s, goal) && DiveCut.supported(DiveCut.contact(s.self.pos, s.self.vel, s.mace.groundY, 0, 60), support, s.mace.groundY);
    }

    private static boolean chestWindow(Snapshot s, Vec3 goal) {
        double floor=s.mace.groundY, height=s.self.pos.y()-floor, hv=s.self.vel.horizontalLength();
        if (!(s.mace.wearingElytra && s.mace.chestHotbar>=0 && s.lift.routeClear
                && Double.isFinite(floor) && Math.abs(floor-goal.y())<=LAND_DY
                && height>=.35 && height<=SAFE_DROP && s.self.vel.y()<=.15 && hv<=DROP_MAX_HV)) return false;
        double drift = dropDrift(hv, s.self.vel.y(), height), k = hv > 1e-6 ? drift / hv : 0;
        Vec3 land = new Vec3(s.self.pos.x() + s.self.vel.x() * k, s.self.pos.y(), s.self.pos.z() + s.self.vel.z() * k);
        return io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(land, goal) <= DROP_XZ;
    }

    private boolean landingContact(Snapshot s) {
        double above = s.self.pos.y() - goal.y();
        return s.self.vel.y() < 0 && above >= -LAND_DY && above <= Math.max(1.5, -s.self.vel.y() * 2)
                && io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(s.self.pos, goal) <= LAND_XZ;
    }

    /** Landing guidance alone: no rockets, phase changes or extension of the cleanup deadline. */
    private void landingLook(SkillRun r, Snapshot s, IntentSink out) {
        double dist = io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(s.self.pos, goal), above = s.self.pos.y() - goal.y();
        double hv = Math.hypot(s.self.vel.x(), s.self.vel.z()), yaw = yawToGoal(s);
        boolean approach = dist <= hv * 5 + 1;
        Vec3 aim = dist <= 1.5 && s.lift.leader != null ? s.lift.leader : goal;
        double ax = aim.x() - s.self.pos.x(), az = aim.z() - s.self.pos.z();
        if (Math.hypot(ax, az) > 0.3) yaw = Ballistics.yawTo(ax, az);
        double pitch = approach && above > 0.5 ? 89 : Math.max(10, Math.min(60, Ballistics.pitchTo(ax, goal.y() + 0.8 - s.self.eye.y(), az)));
        look(r, out, s, yaw, pitch);
    }

    /** 滑翔断了 / 换回了胸甲：在空中朝落点按 W，着地再判 */
    private void airborne(SkillRun r, Snapshot s, IntentSink out) {
        if (phase != Phase.AIR) enter(Phase.AIR, s);
        air(r, s, out);
    }

    private void air(SkillRun r, Snapshot s, IntentSink out) {
        if (s.self.onGround || s.self.inWater) {
            landed(s);
            if (phase == Phase.SWAPBACK) swapBack(r, s, out);
            return;
        }
        // 刚换回胸甲的头几 tick 滑翔标志还没落下：不当成「又在飞」退回下降段（退回去会再按一次胸甲格，把鞘翅换回身上）
        if (s.self.gliding && method == Method.ELYTRA && s.tick - cutAt > CUT_SETTLE) {
            enter(route.isEmpty() ? Phase.DESCEND : Phase.ROUTE, s);
            return;
        }
        // 换甲后的下落：落点还在有地、安全的落脚处才占着空中段（cutFalling）；离那一层不到 0.6 格时推演不出落点，保持上一 tick 的判断，掉到那一层以下就放
        if (cutSafe && s.tick > cutAt) {
            double above = s.self.pos.y() - goal.y();
            if (DiveCut.missed(s.self.onGround, s.self.pos, goal)) cutSafe = false;
            else if (above >= 0.6) cutSafe = dropZone(s, true, Double.POSITIVE_INFINITY) != null || dropZone(s, false, Double.POSITIVE_INFINITY) != null;
        }
        double dist = io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(s.self.pos, goal);
        // 换甲后头 3 tick 逐 tick 记：滑翔标志何时落下、推力是否还在（DiveCut.zoneLanding 按「下一 tick 起自由落体」推演，这里对账）
        if ((s.tick - phaseAt) % 10 == 0 || s.tick - cutAt <= 3)
            listener.event(String.format(Locale.ROOT, "air y %.1f above %.1f dist %.1f vy %.2f hv %.2f cut+%d gliding=%s boost=%d", s.self.pos.y(), s.self.pos.y() - goal.y(), dist, s.self.vel.y(),
                    Math.hypot(s.self.vel.x(), s.self.vel.z()), s.tick - cutAt, s.self.gliding, s.self.fireworkBoostLeft) + " safe=" + cutSafe, s);
        look(r, out, s, yawToGoal(s), 30);
        keys(r, out, dist > 0.4 ? 1 : 0, false);
    }

    /** 风弹跳：WindLift 的正下方扔（不助跑），离地后朝落点按 W */
    private void windLift(SkillRun r, SkillContext c, IntentSink out) {
        if(windFrame==null)windFrame=new java.util.ArrayList<>();else windFrame.clear();
        WindLift.Out w = wind.tick(r, c, windFrame::add);
        if (w == WindLift.Out.FAILED) {
            if(method==Method.ELYTRA && !c.snap.self.onGround && c.snap.mace.wearingElytra && c.snap.mace.elytraUsable){
                windLaunch=false;enter(Phase.JUMP,c.snap);jump(r,c.snap,out);
            }else end(false, c.snap);
        } else {
            for(var intent:windFrame)out.submit(intent);
            if(w==WindLift.Out.AIRBORNE)enter(windLaunch ? Phase.JUMP : Phase.AIR,c.snap);
        }
        windFrame.clear();
    }

    /** 诊断（11-17 DIVE_LEAD 对账）：换甲那一 tick 的推演落点（LEAD 0 / LEAD 2 / DiveCut.cut 自己的） */
    private double[] cutP0, cutP2, cutPc;
    private Vec3 cutGoal;

    private void cutDiag(Snapshot s) {
        cutGoal = goal;
        cutP0 = io.github.noncontextual.playerecho.brain.core.DiveCut.fallTo(s.self.pos, s.self.vel, goal.y(), 0);
        cutP2 = io.github.noncontextual.playerecho.brain.core.DiveCut.fallTo(s.self.pos, s.self.vel, goal.y(), 2);
        cutPc = io.github.noncontextual.playerecho.brain.core.DiveCut.cutPoint(s.self.pos, s.self.vel, goal);
        listener.event(String.format(Locale.ROOT, "[divelead] lift cut lead=%.0f hop=%s pos %.2f %.2f %.2f vel %.3f %.3f %.3f goal %.2f %.2f %.2f gliding=%s",
                io.github.noncontextual.playerecho.brain.core.DiveCut.DIVE_LEAD, hop, s.self.pos.x(), s.self.pos.y(), s.self.pos.z(), s.self.vel.x(), s.self.vel.y(), s.self.vel.z(),
                goal.x(), goal.y(), goal.z(), s.self.gliding), s);
    }

    private void landed(Snapshot s) {
        boolean on = landedOnGoal(s);
        if (cutGoal != null) {
            listener.event(String.format(Locale.ROOT, "[divelead] lift land at %.2f %.2f %.2f dy %.2f dGoal %.2f ", s.self.pos.x(), s.self.pos.y(), s.self.pos.z(), s.self.pos.y() - cutGoal.y(),
                    io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(s.self.pos, cutGoal)) + io.github.noncontextual.playerecho.brain.core.DiveCut.audit(cutP0, cutP2, cutPc, s.self.pos.x(), s.self.pos.z(), s.tick - cutAt), s);
            cutGoal = null;
        }
        listener.event(String.format(Locale.ROOT, "landed %s at %.1f,%.1f,%.1f goal dy %.1f dxz %.1f", on ? "on" : "off", s.self.pos.x(), s.self.pos.y(), s.self.pos.z(),
                s.self.pos.y() - goal.y(), io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(s.self.pos, goal)), s);
        end(on && !routeFailed, s);
    }

    /**
     * 落在落点那一层、离落点 LAND_XZ 格内。短程跳放宽到 HOP_ZONE_XZ：换甲的落脚区、不掉头的纯滑翔都落在落点前后，落地后由跟随走过去
     *（作者 11-17 录像场景 1 着地过对岸沿口 3.2–12.3、场景 2 过 10.6–11.7）
     */
    private boolean landedOnGoal(Snapshot s) {
        return Math.abs(s.self.pos.y() - goal.y()) <= LAND_DY && io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(s.self.pos, goal) <= (hop ? HOP_ZONE_XZ : LAND_XZ);
    }

    /** 收尾：穿着鞘翅（原来是胸甲）先在地上换回来，再结束 */
    private void end(boolean landedOn, Snapshot s) {
        ok = landedOn;
        // Equipment availability and attempt limits never stand in for an actual landing.
        enter(Phase.SWAPBACK, s);
    }

    private void use(SkillRun r, IntentSink out, int slot) {
        if(!fireworkRequest.pending())MaceKit.use(r,out,slot);
    }

    private void swapBack(SkillRun r, Snapshot s, IntentSink out) {
        boolean landing = s.self.gliding;
        if (revoked && s.lift.safety != null) goal = s.lift.safety;
        out.submit(Intent.of(r).put(Channel.MOVE_PLANAR, new Move(0, 0)).put(Channel.JUMP, false).put(Channel.SPRINT, false)
                .put(Channel.SNEAK, s.self.onGround || landing && landingContact(s)).plan(MoveGuard.Plan.flight("followLift")));
        boolean down = s.self.onGround || s.self.inWater;
        if (!down) groundedAt = -1;
        else if (groundedAt < 0) groundedAt = s.tick;
        if (revoked && s.self.usingItem)
            out.submit(Intent.of(r).put(Channel.MOUSE_R, io.github.noncontextual.playerecho.brain.core.Button.RELEASE));
        if (!down) {
            // No successor has accepted this flight. Keep unpowered landing control even after the equipment budget expires.
            landingLook(r, s, out);
            return;
        }
        if(fireworkRequest.pending())return;
        if (revoked && s.self.usingItem) return;
        boolean attemptsExhausted = s.tick - phaseAt > 200;
        if (!s.mace.wearingElytra || attemptsExhausted || s.mace.chestHotbar < 0) {
            if (s.tick - groundedAt < 2) return;
            ok = (ok || timedOut && !routeFailed) && s.self.onGround && landedOnGoal(s);
            finish(s);
            return;
        }
        if ((s.tick - phaseAt) % 3 == 0) use(r, out, s.mace.chestHotbar);
    }

    private void finish(Snapshot s) {
        if (revoked) {
            revoked = revocationStarted = false; phase = Phase.IDLE; route = java.util.List.of(); cooldownUntil = s.tick + COOLDOWN;
            listener.released(s);
            listener.event("task revoked", s);
            return;
        }
        if (ok) failures = 0;
        else {
            failures++;
            failLeader = s.lift.leader;
            if (fails != null) fails.record(io.github.noncontextual.playerecho.brain.core.AtomFailMemory.Kind.SKILL, MISS_KEY, missPremise(s), (int) s.tick, COOLDOWN);
        }
        listener.finished(method, ok, s.tick - started, s);
        ended(s.tick, method, ok, true);
        listener.event(String.format(Locale.ROOT, "finish %s %s after %d ticks failures %d", method.name().toLowerCase(Locale.ROOT), ok ? "ok" : "miss", s.tick - started, failures), s);
        phase = Phase.IDLE;
        if (ok || fails == null) cooldownUntil = s.tick + COOLDOWN;
    }

    /** 兵的统一失败记忆（feasible / tick 时取自 SkillContext） */
    private io.github.noncontextual.playerecho.brain.core.AtomFailMemory fails;
    static final long MISS_KEY = io.github.noncontextual.playerecho.brain.core.AtomFailMemory.key("lift");

    /** 落空的前提（backoff_audit_1207 §6.7 a14）：首领格、落点格；首领挪了或换了落点立刻可再飞 */
    static long missPremise(Snapshot s) {
        Vec3 l = s.lift.leader, g = s.lift.goal;
        return io.github.noncontextual.playerecho.brain.core.AtomFailMemory.sig(l == null ? Long.MIN_VALUE : (long) Math.floor(l.x()), l == null ? 0 : (long) Math.floor(l.y()), l == null ? 0 : (long) Math.floor(l.z()),
                g == null ? Long.MIN_VALUE : (long) Math.floor(g.x()), g == null ? 0 : (long) Math.floor(g.y()), g == null ? 0 : (long) Math.floor(g.z()));
    }

    private boolean missWorth(Snapshot s) {
        return fails == null || fails.worth(io.github.noncontextual.playerecho.brain.core.AtomFailMemory.Kind.SKILL, MISS_KEY, missPremise(s), (int) s.tick, io.github.noncontextual.playerecho.brain.core.AtomFailMemory.RETRY_COST);
    }
}
