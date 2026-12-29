package io.github.noncontextual.playerecho.brain.skill.escape;

import io.github.noncontextual.playerecho.brain.core.ShotReceipt;
import io.github.noncontextual.playerecho.brain.core.Angles;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Aim;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.ItemUse;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentOwner;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Move;
import io.github.noncontextual.playerecho.brain.core.NeedLayer;
import io.github.noncontextual.playerecho.brain.core.NetFlightSafety;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.UseAtom;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.core.WeightedChoice;
import io.github.noncontextual.playerecho.brain.data.HabitCentre;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.skill.flight.FlightActions;
import io.github.noncontextual.playerecho.brain.skill.MaceKit;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.style.Displacement;
import io.github.noncontextual.playerecho.brain.skill.style.FlightCourse;
import io.github.noncontextual.playerecho.brain.skill.style.NeedValue;

import java.util.function.BiPredicate;
import java.util.function.ToDoubleFunction;

/* COMPOSE1227 */
public final class AirEscape {
    public enum Method {
        NONE(""), GLIDE("glide"), PEARL("pearlThrow");

        final String tier;

        Method(String tier) { this.tier = tier; }
    }

    private PearlPlan.Pick entryPearl;
    private Displacement airPearl;
    private long airPearlAt = Long.MIN_VALUE;

    public enum Out { RUNNING, DONE, FAILED }

    /** 宿主给的物品格（没有 −1）与查询 */
    public record Kit(java.util.function.ToIntFunction<Snapshot> elytra, java.util.function.ToIntFunction<Snapshot> firework,
                      java.util.function.ToIntFunction<Snapshot> pearl, java.util.function.Predicate<Snapshot> wearingElytra,
                      ToDoubleFunction<Snapshot> groundY, BiPredicate<Vec3, Vec3> clear) {}


    private final Kit kit;
    private EscapeCoursePlanner planner;
    private boolean expert, departing;

    public AirEscape planning(EscapeCoursePlanner value) { planner = value; return this; }
    private EscapeCoursePlanner planner() {
        if (planner == null) planner = EscapeCoursePlanner.withoutWorld((a,b) -> flightClear.test(a,b));
        return planner;
    }
    private boolean expert(Snapshot s, io.github.noncontextual.playerecho.brain.data.HabitView habit) {
        return habit.num("tier.glide",0) >= 3;
    }
    private boolean chooseCourse(SkillContext c, boolean ground) {
        Snapshot s = c.snap;
        var options = planner().options(s,c.habit,ground);
        if (options.isEmpty() && ground) options = planner().urgentStraight(s);
        if (options.isEmpty()) return false;
        int n = options.size();
        double[] value = new double[n], weight = new double[n];
        boolean[] in = new boolean[n];
        for (int i = 0; i < n; i++) {
            value[i] = options.get(i).score();
            weight[i] = options.get(i).weight();
            in[i] = true;
        }
        var selected = options.get(WeightedChoice.nearTie(value, weight, in, NeedLayer.Table.get().tieBand(), c.rng));
        steer(s, selected.yaw(), selected.pitch());
        reviewAt = s.tick + FlightCourse.REVIEW;
        return true;
    }

    private void steer(Snapshot s, double yaw, double pitch) {
        this.yaw = yaw;
        climb = pitch == level(s) ? Double.NaN : pitch;
    }

    private boolean clear(Snapshot s, double yaw, double pitch, boolean ignite) {
        return expert ? planner().arc(s, new EscapeCoursePlanner.Course(yaw, pitch), ignite, new io.github.noncontextual.playerecho.brain.core.FlightEnvelope.Budget())
                : corridor(s, yaw, pitch, ignite);
    }

    /** 隔 REVIEW tick（或推力有无变了）重看一次；换过去的那条要先查身体过得去 */
    private void review(SkillContext c) {
        Snapshot s = c.snap;
        boolean boosting = s.self.fireworkBoostLeft > 0;
        if (s.tick < reviewAt && boosting == boosted) return;
        reviewAt = s.tick + FlightCourse.REVIEW;
        boosted = boosting;
        boolean firing = firework.pending() || needsBoost(s);
        var rocket = boosting || !canBoost(s) ? null : FlightActions.estimate(c, true, false);
        if (rocket != null && !rocket.rocket()) rocket = null;
        if (rocket != null && firework.pending()) {
            int delay = Math.max(rocket.delay(), firework.retryIn(s.tick) + Ballistics.THRUST_DELAY - 1);
            rocket = new Displacement.Launch(rocket.equipAt(), rocket.openAt(), delay, true);
        }
        boolean more = !firing && s.self.pos.sub(escapeStart).horizontalLength() < MAX_ESCAPE_DIST && s.tick - rocketConfirmedAt >= 6;
        var next = AirEscapeUtility.evaluate(s, yaw, thrust(s) ? heading(s) : level(s), firing && rocket != null ? rocket : FlightCourse.COAST,
                more ? rocket : null, () -> boosting || firing || release.confirmed() || !canThrow(s) ? null
                        : PearlPlan.choose(s, kit.groundY().applyAsDouble(s), PearlPlan.RELEASE_AWAY, kit.clear()));
        if (next.pearl() != null) {
            climb = Double.NaN;
            method = Method.PEARL;
            yaw = next.yaw();
            pitch = next.pitch();
            pearlPlanUntil = s.tick + REPLAN;
            return;
        }
        if ((next.yaw() != yaw || next.pitch() != heading(s)) && !clear(s, next.yaw(), next.pitch(), next.rocket())) return;
        if (next.rocket()) {
            powered = false;
            phaseAt = s.tick;
        }
        steer(s, next.yaw(), next.pitch());
    }

    /** 照现在这样飞，窗口里还会挨的不到一档平手 */
    private static boolean away(Snapshot s) {
        return NeedValue.loss(s, NeedValue.during(s, NeedValue.H)) - NeedValue.loss(s, 0) <= NeedLayer.Table.get().tieBand();
    }

    private boolean thrust(Snapshot s) {
        return s.self.fireworkBoostLeft > 0 || firework.pending() || needsBoost(s);
    }

    private double level(Snapshot s) {
        return thrust(s) ? CRUISE : AirEscapeUtility.SOAR;
    }

    private double heading(Snapshot s) {
        return cruise(level(s));
    }
    private BiPredicate<Vec3, Vec3> flightClear = (from, to) -> false;

    /** Body corridor, distinct from Kit.clear's projectile line of sight. */
    public AirEscape flightClear(BiPredicate<Vec3, Vec3> clear) { flightClear = clear; if (planner != null) planner.invalidate(); return this; }

    public static boolean enabled(io.github.noncontextual.playerecho.brain.data.HabitView habit) {
        return habit.required("airEscape.glide") > 0 && habit.required("airEat.glide") > 0;
    }
    private Method method = Method.NONE;
    private long reviewAt;
    private boolean boosted;
    private static final int REPLAN = 4;
    private long started, phaseAt, releasedAt = Long.MIN_VALUE;
    private final ShotReceipt.Release release = ShotReceipt.PEARL.track();
    private long pearlPlanUntil;
    private boolean powered, canFire, direct, airborne, gliding;
    private final FlightActions launch = new FlightActions();
    private double yaw, pitch;
    /** 走廊被挡时重选出的抬头角（NaN = 照常的巡航俯仰）；平飞走廊重新通了就放下 */
    private double climb = Double.NaN;
    private Vec3 escapeStart;
    private long rocketConfirmedAt = Long.MIN_VALUE / 2;
    private io.github.noncontextual.playerecho.brain.skill.flight.FireworkRequest firework = new io.github.noncontextual.playerecho.brain.skill.flight.FireworkRequest();

    /** Preserve the previous phase's unresolved native click instead of resetting and spending again. */
    public io.github.noncontextual.playerecho.brain.skill.flight.FireworkRequest fireworkRequest() { return firework; }

    public AirEscape firework(io.github.noncontextual.playerecho.brain.skill.flight.FireworkRequest request) {
        this.firework = request;
        return this;
    }

    public static AirEscape flight(BiPredicate<Vec3, Vec3> clear) {
        return new AirEscape(new Kit(q -> q.mace.elytraUsable ? q.mace.elytraHotbar : -1, q -> q.mace.firework,
                q -> q.mace.pearl, q -> q.mace.wearingElytra, q -> q.mace.groundY, clear));
    }

    /**
     * 载体技能（锤兵空战、跟随起飞）在空中转去逃的时机（v3_contracts §6 M5-A）：只读需要层的结论——敌压逃生（避险 ∧ 情境 pressed，SituationTags.pressedAvoid，
     * fix-designs C3：致死下落撑起的避险归载体车道），或是回血且有敌压、或已到逃逸血线仍看得见目标。
     * 飞行中的技能续做时目的地按当前需要给（v3.1 §2.6），这里是同一条
     */
    public static boolean needed(Snapshot s) {
        return needed(s, s.need);
    }

    /** 同一条，需要按 n 算（锤兵空中逃生做法 escape:maceAir 的可行性按被问的需要问，fix-designs R6-5） */
    public static boolean needed(Snapshot s, io.github.noncontextual.playerecho.brain.core.Need n) {
        if (io.github.noncontextual.playerecho.brain.core.SituationTags.pressedAvoid(s, n)) return true;
        if (n != io.github.noncontextual.playerecho.brain.core.Need.HEAL || !GapTechnique.healMeans(s)) return false;
        Snapshot.EnemyView target = s.target();
        return s.escapeLow && target != null && target.located() || pressured(s);
    }

    /**
     * 按地面起飞处理的离地高度上限（格，fix-designs C2；编码子代理取值）：原地跳 / 疾跑跳 / 暴击跳的顶点约 1.25 格，留余量到 2。
     * 离地、没在滑翔、离地面不超过这么高 = 一次小跳，先落地再按地面起飞，不对下落中的身体跑走廊预测
     */
    static final double HOP_HEIGHT = 2.0;

    /** 按地面起飞：站在地上，或离地没滑翔、贴近地面（一次小跳；地面高度未知时不算） */
    public static boolean takeoffFromGround(Snapshot s, double groundY) {
        if (s.self.onGround) return true;
        return !s.self.gliding && (!s.self.inWater || riptideLaunchable(s)) && Double.isFinite(groundY) && s.self.pos.y() - groundY <= HOP_HEIGHT;
    }


    /** A resource/geometry gate; no weapon, rank or healing-item requirement. */
    public boolean flightReady(SkillContext c) { return flightReady(c.snap, c.habit); }

    /** 这一刻按地面起飞（宿主地面高度）：直飞逃生的可行性按它分地面 / 空中两种 */
    public boolean fromGround(Snapshot s) { return takeoffFromGround(s, kit.groundY().applyAsDouble(s)); }

    public boolean flightReady(Snapshot s, io.github.noncontextual.playerecho.brain.data.HabitView habit) {
        if (!enabled(habit) || !s.mace.probed || !s.mace.elytraUsable || !(kit.elytra().applyAsInt(s) >= 0 || kit.wearingElytra().test(s)) || habit.num("tier.glide", 0) < 1 || habit.required("tier.firework") < 1
                || (kit.firework().applyAsInt(s) < 0 || s.mace.rocketStock < 1) && !firework.pending() && s.self.fireworkBoostLeft <= 0 || s.self.inWater && !riptideLaunchable(s) || s.self.climbing || s.self.vehicle) return false;
        boolean ground = takeoffFromGround(s, kit.groundY().applyAsDouble(s));
        if (ground && (!s.handsFree() || s.self.usingItem || s.mace.headroom < 4 || !Double.isFinite(kit.groundY().applyAsDouble(s)))) return false;
        // 激流升空是竖直的：头顶净空（上一行 headroom ≥ 4）够就能起，地面起跳的水平走廊不适用；升空后照常按空中走廊选向
        if (ground && riptideLaunchable(s)) return true;
        if (expert(s,habit)) {
            return !planner().options(s,habit,ground).isEmpty() || ground && !planner().urgentStraight(s).isEmpty();
        }
        if (ground) return takeoffClear(s, kit.groundY().applyAsDouble(s));
        return corridor(s, s.self.yaw, s.self.pitch, false) && corridor(s, escapeYaw(s), -10, true);
    }

    /** 起飞走廊查到的水平距离（格，fix-designs R4-7 AI 助手定）：爬升弧线一路查到前方这么远，封闭场地不可行 */
    static final double TAKEOFF_REACH = 16;
    /** 起跳顶点（格，原地跳约 1.25）；展开后到对准、放烟花前按 10° 低头滑的 tick（glide：离地后 look 10，滑起来再转 -10 放烟花） */
    static final double TAKEOFF_APEX = 1.25;
    static final int TAKEOFF_DEPLOY = 2;
    static final int TAKEOFF_COAST = TAKEOFF_DEPLOY + Ballistics.THRUST_DELAY - 1;
    /** 推演上限（tick）：烟花推进下水平 16 格约 15 tick，到不了按不通算 */
    static final int TAKEOFF_TICKS = 40;

    /**
     * 地面起飞的走廊（R4-7；直飞逃生的可行性、锤兵 / 跟随起飞转逃共用这一处）：脚下起跳到顶点，按实际起飞弧线——展开后 10° 低头滑 TAKEOFF_DEPLOY tick，
     * 再朝逃离方向 -10° 带烟花推进（最短推进寿命）——逐 tick 查身体扫过的段，直到水平离起点 TAKEOFF_REACH 格。小跳（C2）从落脚点算
     */
    private boolean takeoffClear(Snapshot s, double groundY) {
        Vec3 foot = s.self.onGround ? s.self.pos : new Vec3(s.self.pos.x(), groundY, s.self.pos.z()), at = foot.add(new Vec3(0, TAKEOFF_APEX, 0));
        if (!flightClear.test(foot, at)) return false;
        double yaw = escapeYaw(s);
        Vec3 look = Ballistics.direction(yaw, -10);
        double[] v = {0, 0, 0};
        for (int t = 0; t < TAKEOFF_TICKS; t++) {
            Ballistics.glideStep(v, yaw, t < TAKEOFF_DEPLOY ? 10 : -10);
            Vec3 next = at.add(new Vec3(v[0], v[1], v[2]));
            if (!flightClear.test(at, next)) return false;
            at = next;
            if (at.sub(foot).horizontalLength() >= TAKEOFF_REACH) return true;
            Ballistics.carryFirework(v, look, t + 1 - TAKEOFF_COAST, Ballistics.FIREWORK_LIFE_MIN);
        }
        return false;
    }

    private boolean corridor(Snapshot s, double yaw, double pitch, boolean powered) {
        Vec3[] previous = {s.self.pos};
        // The native snapshot reports attached-rocket presence, not its randomized remaining lifetime.
        boolean attached = s.self.fireworkBoostLeft > 0;
        int boost = powered || attached ? NetFlightSafety.TICKS : 0;
        int coast = powered && !attached ? Ballistics.THRUST_DELAY - 1 : 0;
        return NetFlightSafety.forecast(s.self.pos, s.self.vel, yaw, pitch, boost, coast, at -> {
            boolean clear = flightClear.test(previous[0], at); previous[0] = at;
            return clear ? NetFlightSafety.Cell.CLEAR : NetFlightSafety.Cell.BLOCK;
        }).clear();
    }

    public boolean beginFlight(SkillContext c) {
        if (!flightReady(c)) return false;
        begin(c, Method.GLIDE, true);
        return true;
    }

    private void begin(SkillContext c, Method method, boolean direct) {
        Snapshot s = c.snap;
        this.method = method; this.direct = direct;
        started = phaseAt = reviewAt = s.tick;
        boosted = s.self.fireworkBoostLeft > 0;
        canFire = tier(c, "firework") >= 1;
        pearlPlanUntil = s.tick; powered = false; launch.reset(); riptideReleasedAt = Long.MIN_VALUE; riptideFetch = null;
        airborne = !takeoffFromGround(s, kit.groundY().applyAsDouble(s)); gliding = false;
        release.reset(); releasedAt = Long.MIN_VALUE;
        escapeStart = s.self.pos; rocketConfirmedAt = Long.MIN_VALUE / 2;
        yaw = escapeYaw(s); climb = Double.NaN;
        if (method == Method.PEARL && entryPearl != null) {
            yaw = entryPearl.yaw();
            pitch = entryPearl.pitch();
            pearlPlanUntil = s.tick + REPLAN;
        }
        entryPearl = null;
        expert = method == Method.GLIDE && expert(s,c.habit);
        departing = direct && expert && !airborne;
        if (expert) chooseCourse(c,departing);
    }

    public AirEscape(Kit kit) {
        this.kit = kit;
    }

    public Method method() {
        return method;
    }

    /** 这一刻能用的方法：鞘翅（快捷栏有或已穿）/ 珍珠（没冷却、挑得到 ≥ 8 格的落点） */
    private boolean glideOk(SkillContext c) {
        var s = c.snap;
        if (s.self.onGround || s.self.inWater || s.self.climbing || s.self.vehicle) return false;
        if (kit.elytra().applyAsInt(s) < 0 && !kit.wearingElytra().test(s)) return false;
        return !expert(s, c.habit) || !planner().options(s, c.habit, false).isEmpty();
    }

    private boolean canThrow(Snapshot s) {
        return kit.pearl().applyAsInt(s) >= 0 && s.self.cooldownTicks(ItemIds.PEARL) == 0
                && PearlPlan.survivable(s);
    }

    private boolean pearlOk(SkillContext c) {
        var s = c.snap;
        if (!canThrow(s)) return false;
        entryPearl = PearlPlan.preferred(s, kit.groundY().applyAsDouble(s), kit.clear());
        return entryPearl != null;
    }

    // AIRPEARL1227
    public Displacement pearlMove(SkillContext c) {
        var s = c.snap;
        return s.self.onGround || s.self.gliding || tier(c, Method.PEARL.tier) < 1 || !canThrow(s) ? null : thrown(c);
    }

    private Displacement thrown(SkillContext c) {
        var s = c.snap;
        if (airPearlAt != Long.MIN_VALUE && s.tick >= airPearlAt && s.tick - airPearlAt < REPLAN) return airPearl;
        airPearlAt = s.tick;
        double up = 0, vy = s.self.vel.y();
        int apex = 0;
        for (; !s.self.gliding && vy > 0.1; apex++) {
            up += vy;
            vy = Ballistics.nextFallVy(vy);
        }
        airPearl = PearlPlan.move(s, up, vy, Math.max(apex, WindPearlEscape.TURN), kit.groundY().applyAsDouble(s), PearlPlan.DEFAULT_DIST, kit.clear(),
                new Displacement.Motion(s.self.vel, 0, Snapshot.Armor.ZERO, 0), ItemIds.PEARL, null);
        if (airPearl != null && airPearl.chance() <= 0) airPearl = null;
        return airPearl;
    }

    public boolean beginPearl(SkillContext c) {
        if (pearlMove(c) == null) return false;
        begin(c, Method.PEARL, false);
        return true;
    }

    private static int tier(SkillContext c, String atom) {
        return (int) Math.max(0, Math.min(3, c.habit.num("tier." + atom, 0)));
    }

    /** 滑走还是扔珍珠：两条路按同一个窗口各净赚多少命比，差不到一档平手的才按习惯挑 */
    Method choose(SkillContext c) {
        boolean glide = tier(c, Method.GLIDE.tier) >= 1 && glideOk(c), pearl = tier(c, Method.PEARL.tier) >= 1 && pearlOk(c);
        if (!glide || !pearl) return glide ? Method.GLIDE : pearl ? Method.PEARL : Method.NONE;
        var thrown = thrown(c);
        if (thrown == null) return Method.GLIDE;
        double[] value = {planned(c).value(c, c.snap.need), thrown.value(c, c.snap.need)}, wish = wishes(c.habit);
        boolean[] in = {true, true};
        var table = NeedLayer.Table.get();
        WeightedChoice.prefCost(value, in, wish, wishes(new HabitCentre(c.habit)), table.prefCost());
        return WeightedChoice.nearTie(value, wish, in, table.tieBand(), c.rng) == 0 ? Method.GLIDE : Method.PEARL;
    }

    private static double[] wishes(HabitView h) {
        return new double[]{MaceKit.flightShare(h), h.required("airEscape.pearl") * (1 - h.required("airEat.glide"))};
    }

    public boolean begin(SkillContext c) {
        Snapshot s = c.snap;
        if (s.need == io.github.noncontextual.playerecho.brain.core.Need.HEAL && !GapTechnique.healMeans(s)) return false;
        Method pick = choose(c);
        if (pick == Method.NONE) return false;
        begin(c, pick, false);
        return true;
    }

    /** 这一次逃会飞的那条：这一 tick 查过走廊的用查过的，没查过的取各方向里最好的；不会挑方向的兵只背着敌人直飞 */
    public Displacement planned(SkillContext c) {
        var checked = planner == null ? null : planner.checked(c.snap);
        return checked != null ? checked.move() : movement(c);
    }

    public static Displacement movement(SkillContext c) {
        Snapshot s = c.snap;
        var launch = FlightActions.estimate(c, true, false);
        if (launch == null) return new Displacement(NeedValue.H, 0, null);
        var courses = new FlightCourse(s);
        if (s.self.gliding) return courses.best(launch, s.self.yaw, launch.rocket() ? CRUISE : s.self.pitch).move();
        double yaw = escapeYaw(s, false);
        return (tier(c, Method.GLIDE.tier) >= 3 ? courses.best(launch, yaw, CRUISE) : courses.line(launch, yaw, CRUISE)).move();
    }

    static double escapeYaw(Snapshot s) {
        return escapeYaw(s, true);
    }

    private static double escapeYaw(Snapshot s, boolean withAllies) {
        double ex = 0, ez = 0;
        int n = 0;
        for (Snapshot.EnemyView e : PearlPlan.knownEnemies(s)) {
            if (!e.located()) continue;
            ex += e.pos.x() - s.self.pos.x();
            ez += e.pos.z() - s.self.pos.z();
            n++;
        }
        double ax = n == 0 ? -Math.sin(Math.toRadians(s.self.yaw)) : -ex / n, az = n == 0 ? Math.cos(Math.toRadians(s.self.yaw)) : -ez / n;
        double len = Math.max(1e-6, Math.hypot(ax, az));
        ax /= len;
        az /= len;
        if (!withAllies) return Ballistics.yawTo(ax, az);
        if (io.github.noncontextual.playerecho.brain.core.Prof.profile) io.github.noncontextual.playerecho.brain.core.Prof.count("b1:alliesRead", 1);
        java.util.List<Vec3> allies = s.mace.allies();
        if (!allies.isEmpty()) {
            double fx = 0, fz = 0;
            for (Vec3 a : allies) {
                fx += a.x() - s.self.pos.x();
                fz += a.z() - s.self.pos.z();
            }
            double fl = Math.hypot(fx, fz);
            // 自己人在敌人那一侧（往那边飞要穿过敌群）就不偏
            if (fl > 1e-6 && (fx * ax + fz * az) / fl > -0.2) {
                ax = ax + fx / fl * 0.5;
                az = az + fz / fl * 0.5;
            }
        }
        return Ballistics.yawTo(ax, az);
    }

    public Out tick(IntentOwner r, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        long now = s.tick;
        if (expert) planner().observeInput(now);
        boolean confirmed = firework.observe(s);
        if (confirmed || !firework.pending() && !powered && s.self.fireworkBoostLeft > 0) {
            powered = true;
            rocketConfirmedAt = now;
        }
        if (firework.expired(now)) firework.reset();
        if (now - started > MAX_ESCAPE_TICKS) return Out.FAILED;
        // C2：开始时贴着地面的小跳还没落地（还没按过起跳）：按地面起飞等落地，不对下落中的身体跑走廊预测
        if (method == Method.GLIDE && !s.self.onGround && !s.self.inWater && !hopping(s)) {
            if (expert) {
                // The selected ground course certifies the first powered leg. A stationary pre-boost glide
                // cannot substitute its six-tick unpowered horizon for the 16-block departure corridor.
                if (departing && s.self.pos.sub(escapeStart).horizontalLength() >= TAKEOFF_REACH) departing=false;
                if (!clear(s, yaw, heading(s), false) && (departing || !chooseCourse(c,false))) return Out.FAILED;
            } else {
            if (!Double.isNaN(climb) && corridor(s, yaw, CRUISE, false)) climb = Double.NaN;
            // R5-7：眼前走廊被挡先在技能内重选方向 / 爬升，候选全挡才交回（原来直接 FAILED，惯性撞墙）
            if (!corridor(s, s.self.yaw, s.self.pitch, false) && !steer(s, false)) return Out.FAILED;
            }
            if (s.self.gliding && !departing && (expert || powered)) review(c);
        }
        return method == Method.PEARL ? pearl(r, c, out) : glide(r, c, out);
    }

    /** 直飞按地面起飞开始、还没按过起跳，身体还在开始时那一次小跳里（离地、贴近地面） */
    private boolean hopping(Snapshot s) {
        return direct && !airborne && launch.lastJump() < started && !s.self.onGround && takeoffFromGround(s, kit.groundY().applyAsDouble(s));
    }

    private Out glide(IntentOwner r, SkillContext c, IntentSink out) {
        Snapshot s = c.snap; long now = s.tick;
        boolean wearing = kit.wearingElytra().test(s);
        boolean hop = hopping(s);
        if (!s.self.onGround && !hop && !airborne) {
            airborne = true;
            phaseAt = now;
        }
        boolean ground = direct && !airborne && !s.self.gliding;
        if (!ground && (s.self.onGround || s.self.inWater)) return Out.DONE;
        if (!s.self.gliding) {
            if (now - phaseAt > 30) return Out.FAILED;
            if (ground && wearing && !hop && !firework.pending() && riptideLaunch(r, out, s, c.habit)) return Out.RUNNING;
            look(r, out, s, yaw, ground ? -25 : 10);
            if (ground && (s.self.inWater && !riptideLaunchable(s)
                    || expert && s.mace.headroom < 4)) return Out.FAILED;
            if (firework.pending() && !wearing) {
                keys(r, out, false);
                return Out.RUNNING;
            }
            boolean aligned = !ground || !expert || Math.abs(Angles.wrapWithOffset(s.self.yaw - yaw)) <= 12;
            var step = launch.advance(r, c, out, FlightActions.Goal.GLIDE, wearing,
                    kit.elytra().applyAsInt(s), aligned && !hop);
            if (step == FlightActions.Result.FAILED) return Out.FAILED;
            keys(r, out, step == FlightActions.Result.JUMP);
            return Out.RUNNING;
        }
        if (!gliding) { gliding = true; phaseAt = now; }
        keys(r, out, false);
        if (firework.pending()) {
            look(r, out, s, yaw, heading(s));
            if (s.self.usingItem) out.submit(UseAtom.release(r));
            return Out.RUNNING;
        }
        if (needsBoost(s)) {
            look(r, out, s, yaw, heading(s));
            if (s.self.usingItem) {
                out.submit(UseAtom.release(r));
                return Out.RUNNING;
            }
            if (now - phaseAt > 40 || kit.firework().applyAsInt(s) < 0 || s.mace.rocketStock < 1) return Out.FAILED;
            double angle = Angles.wrapWithOffset(s.self.yaw - yaw);
            if (Math.abs(angle) <= 12 && Math.abs(s.self.pitch - cruise(CRUISE)) < 8
                    && firework.canUse(s, kit.firework().applyAsInt(s), false)) {
                // 带推进的走廊被挡：同样先重选方向 / 爬升，转到位后下一次再放
                if (!clear(s, yaw, heading(s), true))
                    return (expert ? !departing && chooseCourse(c,false) : steer(s, true)) ? Out.RUNNING : Out.FAILED;
                var action = firework.use(r, s, kit.firework().applyAsInt(s), s.mace.fireworkFlight, false);
                if (action != null) {
                    if (expert) action.plan(io.github.noncontextual.playerecho.brain.core.MoveGuard.Plan.flight("airEscapeRocket")).motor(Intent.Motor.ESCAPE_BOOST);
                    out.submit(action);
                }
            }
            return Out.RUNNING;
        }
        look(r, out, s, yaw, heading(s));
        return away(s) ? coast(s) : Out.RUNNING;
    }

    public static boolean pressured(Snapshot s) {
        return pressured(s, s.targets) || pressured(s, s.mace.others);
    }

    private static boolean pressured(Snapshot s, java.util.List<Snapshot.EnemyView> enemies) {
        for (Snapshot.EnemyView enemy : enemies)
            if (enemy.located() && enemy.pos.sub(s.self.pos).horizontalLength() < PearlPlan.MIN_AWAY) return true;
        return false;
    }

    /** 平飞放烟花的俯仰（抬头 10°）；飞出这么远不再放烟花（拉新区块卡服，与打不打得过无关） */
    static final double CRUISE = -10;
    static final double MAX_ESCAPE_DIST = 48.0;
    static final int MAX_ESCAPE_TICKS = 140;
    /** 重选的候选：离当前逃离方向的水平偏角（近的先、左右交替）× 抬头角（平飞 → 爬升）；同一方向先试爬升再转向，尽量不偏离逃离方向 */
    static final double[] STEER_YAW = {0, 30, -30, 60, -60, 90, -90, 135, -135, 180};
    static final double[] STEER_PITCH = {CRUISE, -35, -60};

    /**
     * 走廊被挡时在本技能内重选（R5-7，同一技能的执行，不交别处）：按候选顺序找第一条走廊通的（偏角, 抬头角），改逃离方向与俯仰；
     * 抬头角取巡航值时放下爬升。全挡返回 false（调用方 FAILED）
     */
    private boolean steer(Snapshot s, boolean powered) {
        for (double dy : STEER_YAW)
            for (double p : STEER_PITCH) {
                double y = Angles.wrapWithOffset(yaw + dy);
                if (!corridor(s, y, p, powered)) continue;
                yaw = y;
                climb = p == CRUISE ? Double.NaN : p;
                return true;
            }
        return false;
    }

    /** 这一刻的俯仰：在爬升就按爬升角，否则按这一段原来的俯仰 */
    private double cruise(double ordinary) {
        return Double.isNaN(climb) ? ordinary : climb;
    }

    /** pvp_riptide_mace_cart §激流起飞：戟在身上任何一格（背包里的先取上来，1 tick，hotbar_lru_1207 §4） */
    public static boolean riptideLaunchable(Snapshot s) {
        return s.mace.riptideSlot >= 0 && s.mace.riptideWet && s.mace.headroom >= 4
                && !s.self.gliding && !s.self.vehicle;
    }

    private long riptideReleasedAt = Long.MIN_VALUE;
    private io.github.noncontextual.playerecho.brain.control.Fetch riptideFetch;

    private boolean riptideLaunch(IntentOwner r, IntentSink out, Snapshot s, io.github.noncontextual.playerecho.brain.data.HabitView h) {
        if (riptideReleasedAt != Long.MIN_VALUE) {
            if (s.tick - riptideReleasedAt >= 3) return false;
            keys(r, out, false);
            look(r, out, s, yaw, RIPTIDE_PITCH);
            return true;
        }
        if (!riptideLaunchable(s)) return false;
        int slot = s.mace.riptideSlot;
        if (slot >= 9) {
            if (riptideFetch == null || riptideFetch.finished()) riptideFetch = io.github.noncontextual.playerecho.brain.control.Fetch.toHotbar(s, slot, "riptide", h, null);
            if (riptideFetch == null) return false;
            out.submit(riptideFetch.intent(r));
            return true;
        }
        double pitch = RIPTIDE_PITCH;
        boolean aligned = Math.abs(Angles.wrapWithOffset(s.self.yaw - yaw)) <= 12 && Math.abs(s.self.pitch - pitch) <= 12;
        boolean release = aligned && ItemUse.remaining(s, slot, ItemIds.TRIDENT, Ballistics.TRIDENT_MIN_USE) == 0;
        var input = Intent.of(r).put(Channel.MOVE_PLANAR, new Move(0, 0)).put(Channel.SPRINT, false).put(Channel.JUMP, false)
                .put(Channel.LOOK, new Aim(s.self.eye.add(Ballistics.direction(yaw, pitch).scale(Ballistics.REACH)), 12, true))
                .select(slot);
        out.submit(ItemUse.releaseWhen(input, ItemIds.TRIDENT, release));
        if (release) riptideReleasedAt = s.tick;
        return true;
    }

    static final double RIPTIDE_PITCH = -50;

    private Out pearl(IntentOwner r, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        long now = s.tick;
        if (release.pending() && !release.observe(s)) return Out.RUNNING;
        if (!release.confirmed() && !canThrow(s)) return Out.FAILED;
        keys(r, out, false);
        if (firework.pending()) {
            look(r,out,s,yaw,10);
            if (s.self.usingItem) out.submit(UseAtom.release(r));
            return Out.RUNNING;
        }
        if (release.confirmed()) return coast(s);
        if (s.self.usingItem || !s.handsFree()) {
            if (s.self.usingItem) out.submit(UseAtom.release(r));
            return Out.RUNNING;
        }
        // 到顶点再挑（之前位置还在变）；之后每 4 tick 按新位置重挑
        if (s.self.vel.y() > 0.1 && !s.self.onGround) {
            pearlPlanUntil = now;
            out.submit(UseAtom.release(r).select(kit.pearl().applyAsInt(s)).subPriority(-1));
            return Out.RUNNING;
        }
        if (now >= pearlPlanUntil) {
            // 空中逃生允许对准后按基础距离出手，提前扔时仍要留余量。
            // （扔出那一 tick 的速度和规划时差一 tick 重力），原来只按 8 格挑，套件里约 1/3 次落在最近敌人 7.2–8 格
            PearlPlan.Pick pick = PearlPlan.preferred(s, kit.groundY().applyAsDouble(s), kit.clear());
            if (pick == null) return s.self.onGround ? Out.FAILED : Out.RUNNING;
            yaw = pick.yaw();
            pitch = pick.pitch();
            pearlPlanUntil = now + REPLAN;
        }
        look(r, out, s, yaw, pitch);
        out.submit(UseAtom.release(r).select(kit.pearl().applyAsInt(s)).subPriority(-1));
        double dy = Angles.wrapWithOffset(s.self.yaw - yaw), dp = s.self.pitch - pitch;
        double off = Math.hypot(dy * Math.cos(Math.toRadians(s.self.pitch)), dp);
        double required = off < 5 ? PearlPlan.MIN_AWAY : PearlPlan.RELEASE_AWAY;
        if (off < 30 && PearlPlan.safeNow(s, kit.groundY().applyAsDouble(s), required, kit.clear())) {
            out.submit(release.submit(s, UseAtom.click(r).select(kit.pearl().applyAsInt(s))));
        }
        if (s.self.onGround && now - started > 10) return Out.FAILED;
        return Out.RUNNING;
    }

    private boolean canBoost(Snapshot s) {
        return canFire && kit.firework().applyAsInt(s) >= 0 && s.mace.rocketStock > 0;
    }

    private boolean needsBoost(Snapshot s) {
        return s.self.fireworkBoostLeft <= 0 && !powered && (direct || canBoost(s));
    }

    // CATCH1227
    public boolean pearlAway(Snapshot s) {
        return method == Method.PEARL && release.confirmed() && !release.landed(s) && s.self.ownPearl != null;
    }

    public boolean steering(Snapshot s) {
        if (firework.pending()) return false;
        if (method == Method.PEARL) return release.confirmed();
        return method == Method.GLIDE && s.self.gliding && !needsBoost(s);
    }

    private Out coast(Snapshot s) {
        if (releasedAt == Long.MIN_VALUE) releasedAt = s.tick;
        if (s.tick - releasedAt > 60) return Out.FAILED;
        if (release.confirmed() && !release.landed(s) && s.self.ownPearls > 0) return Out.RUNNING;
        return s.tick == releasedAt && !s.steeringOnly || s.parallel != null || s.self.usingItem || s.buff.healInFlight ? Out.RUNNING : Out.DONE;
    }

    private void look(IntentOwner r, IntentSink out, Snapshot s, double yaw, double pitch) {
        Vec3 at = s.self.eye.add(Ballistics.direction(yaw, Math.max(-89.5, Math.min(89.5, pitch))).scale(8));
        var look = Intent.of(r).put(Channel.LOOK, Aim.track(at, 2));
        if (expert) look.plan(io.github.noncontextual.playerecho.brain.core.MoveGuard.Plan.flight("airEscapeCourse")).motor(Intent.Motor.ESCAPE_COURSE);
        out.submit(look);
    }

    private void keys(IntentOwner r, IntentSink out, boolean jump) {
        out.submit(Intent.of(r).put(Channel.MOVE_PLANAR, new Move(0, 0)).put(Channel.JUMP, jump).put(Channel.SPRINT, false).put(Channel.SNEAK, false).plan(io.github.noncontextual.playerecho.brain.core.MoveGuard.Plan.flight("airEscape")));
    }
}
