package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.skill.escape.PearlPlan;
import io.github.noncontextual.playerecho.brain.skill.MaceKit;
import io.github.noncontextual.playerecho.brain.skill.MaceCounter;
import io.github.noncontextual.playerecho.brain.skill.flight.FireworkRequest;
import io.github.noncontextual.playerecho.brain.skill.flight.Recovery;
import io.github.noncontextual.playerecho.brain.skill.MainHandShield;
import io.github.noncontextual.playerecho.brain.core.Aim;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.ItemUse;
import io.github.noncontextual.playerecho.brain.core.UseAtom;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.ShotReceipt;
import io.github.noncontextual.playerecho.brain.core.Snapshot;

import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.DiveForecast;
import io.github.noncontextual.playerecho.brain.core.Need;
import io.github.noncontextual.playerecho.brain.data.HabitCentre;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.skill.Interruptibility;
import io.github.noncontextual.playerecho.brain.core.Purpose;
import io.github.noncontextual.playerecho.brain.skill.Skill;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;
import io.github.noncontextual.playerecho.brain.skill.TierTable;
import io.github.noncontextual.playerecho.brain.skill.mobility.RescueUtility;
import io.github.noncontextual.playerecho.brain.skill.style.NeedValue;

import java.util.Locale;
import java.util.Set;

/** COMPOSE1227 */
public final class MaceAir {
    enum Source {
        ELYTRA(ItemIds.ROCKET), WIND(ItemIds.WIND), PEARL(ItemIds.WIND), RIPTIDE(null);

        final String propulsion;
        Source(String propulsion) { this.propulsion = propulsion; }
    }

    public enum Lift {
        ELYTRA("elytraDive", "elytra", Source.ELYTRA, Purpose.APPROACH, null,
                h -> h.required("mace.opener.elytra") * Math.max(0.1, h.required("mace.rocketBias"))),
        WIND_HEIGHT("windJumpSmash:height", "windJump", WindLift.Use.HEIGHT, Lift::wind),
        WIND_APPROACH("windJumpSmash:approach", "windJump", WindLift.Use.APPROACH, Lift::wind),
        WIND_MOVING("windJumpSmash:moving", "windMoving", WindLift.Use.MOVING, h -> h.required("mace.opener.windJump") * WindLift.MOVING_SHARE),
        PEARL("pearlWind:height", "pearlWind", Source.PEARL, Purpose.HEIGHT, null, h -> h.required("mace.opener.pearlWind")),
        RIPTIDE(RiptideLift.ID, RiptideLift.ID, Source.RIPTIDE, Purpose.APPROACH, null, RiptideLift::preference);

        private static final Lift[] ALL = values();
        public final String key, weightKey;
        final Source source;
        final Purpose purpose;
        final WindLift.Use wind;
        final java.util.function.ToDoubleFunction<HabitView> liking;

        Lift(String key, String weight, WindLift.Use wind, java.util.function.ToDoubleFunction<HabitView> liking) {
            this(key, weight, Source.WIND, wind == WindLift.Use.HEIGHT ? Purpose.HEIGHT : Purpose.APPROACH, wind, liking);
        }

        Lift(String key, String weight, Source source, Purpose purpose, WindLift.Use wind,
             java.util.function.ToDoubleFunction<HabitView> liking) {
            this.key = key;
            weightKey = weight;
            this.source = source;
            this.purpose = purpose;
            this.wind = wind;
            this.liking = liking;
        }

        boolean stocked(Snapshot s, HabitView h) {
            if (!s.mace.probed || s.mace.mace < 0) return false;
            return switch (source) {
                case WIND -> WindLift.stocked(s, h, wind);
                case PEARL -> PearlLift.stocked(s) && PearlPlan.survivable(s);
                case ELYTRA -> ElytraFlight.takeoffStocked(s, h);
                case RIPTIDE -> RiptideLift.stocked(s);
            };
        }

        private static double wind(HabitView h) {
            return h.required("mace.opener.windJump") * (1 - WindLift.MOVING_SHARE);
        }

        String glidePreference() {
            return source == Source.PEARL ? "pearlWind.elytra" : "glideSmash.use";
        }

        static Lift find(String key) {
            for (var lift : ALL) if (lift.key.equals(key)) return lift;
            return null;
        }
    }

    enum Phase { LIFT, AIM, STRIKE, ESCAPE, RECOVER, COUNTER }

    /** 临时诊断：锤击段每 tick 记一行 */
    public static boolean DEBUG = false;

    /** 记录（日志、GameTest 量 AC-P2-25 的节奏） */
    public interface Listener {
        void event(String what, Snapshot s);
    }

    private final TierTable tiers;
    private final WindLift wind;
    final AirPressure pressure;
    private final PearlLift pearl;
    private final RiptideLift riptide = new RiptideLift();
    private final ElytraFlight elytra;
    private final AirStrike strike;
    private final Recovery recovery;
    private java.util.function.BiPredicate<io.github.noncontextual.playerecho.brain.core.Vec3, io.github.noncontextual.playerecho.brain.core.Vec3> clear = (a, b) -> true;
    private final io.github.noncontextual.playerecho.brain.skill.escape.AirEscape escape = new io.github.noncontextual.playerecho.brain.skill.escape.AirEscape(
            new io.github.noncontextual.playerecho.brain.skill.escape.AirEscape.Kit(q -> q.mace.elytraUsable ? q.mace.elytraHotbar : -1, q -> q.mace.firework,
                    q -> q.mace.pearl, q -> q.mace.wearingElytra, q -> q.mace.groundY, (io.github.noncontextual.playerecho.brain.skill.escape.PearlPlan.Deferred) () -> clear));
    private Listener listener = (w, s) -> {};
    private Lift lift;
    private Phase phase = Phase.RECOVER;
    private Status recoveryResult = Status.SUCCESS;
    private boolean elytraDescent, glideOff, cancelled;
    private int redives;
    private long inHandAt = Long.MIN_VALUE;
    private double inHand;
    private long started;
    private FlightContinuation continuation;
    public MaceAir continuation(FlightContinuation value) { continuation = value; return this; }
    boolean continuationOwns(SkillRun run) { return continuation != null && continuation.owns(run); }
    /** 推进契约判卡死时放下出自空战的那次飞行（EngageSlot.forceEnd） */
    void releaseContinuation() { if (continuation != null) continuation.release(FlightContinuation.Source.AIR); }
    boolean recovering(SkillRun run){return phase==Phase.RECOVER&&!continuationOwns(run);}
    void resumeRecoveryControl(){recovery.resumeControl();}
    private final java.util.ArrayList<io.github.noncontextual.playerecho.brain.core.Intent> escapeFrame = new java.util.ArrayList<>();

    public MaceAir(TierTable tiers) {
        this(tiers, 0);
    }

    public MaceAir(TierTable tiers, int reaction) {
        pressure = new AirPressure(reaction);
        this.tiers = tiers;
        this.wind = new WindLift(tiers);
        this.pearl = new PearlLift(tiers);
        this.elytra = new ElytraFlight(tiers);
        this.escape.firework(this.elytra.fireworkRequest());
        this.strike = new AirStrike(tiers);
        this.recovery = new Recovery(tiers).firework(this.elytra.fireworkRequest());
    }

    public MaceAir listener(Listener l) {
        this.listener = l == null ? (w, s) -> {} : l;
        elytra.listener(this.listener::event);
        return this;
    }

    public MaceAir escapePlanning(io.github.noncontextual.playerecho.brain.skill.escape.EscapeCoursePlanner planner) {
        escape.planning(planner); return this;
    }
    public MaceAir flightClear(java.util.function.BiPredicate<io.github.noncontextual.playerecho.brain.core.Vec3, io.github.noncontextual.playerecho.brain.core.Vec3> clear) {
        escape.flightClear(clear); return this;
    }

    public MaceAir riptideClear(java.util.function.BiPredicate<io.github.noncontextual.playerecho.brain.core.Vec3, io.github.noncontextual.playerecho.brain.core.Vec3> clear) {
        riptide.clear(clear);
        return this;
    }

    public boolean willEscape(Snapshot s, io.github.noncontextual.playerecho.brain.data.HabitView habit) {
        return escapes(s, habit, s.need);
    }

    /** willEscape 的判据，需要按 n 算（做法 escape:maceAir 的可行性按被问的需要问，fix-designs R6-5） */
    public boolean escapes(Snapshot s, io.github.noncontextual.playerecho.brain.data.HabitView habit, io.github.noncontextual.playerecho.brain.core.Need n) {
        return mayEscape(s, n, habit) && escape.flightReady(s, habit);
    }

    // AIRPEARL1227
    public double pearlEscape(SkillContext c, Need n) {
        if (cancelled || phase == Phase.ESCAPE || !io.github.noncontextual.playerecho.brain.skill.escape.AirEscape.needed(c.snap, n)) return Double.NaN;
        var move = escape.pearlMove(c);
        return move == null || smashFirst(c.snap, c.habit, n) ? Double.NaN : move.value(c, n);
    }

    /** 需要层算交战时没算空中手里这一锤：补上它还比照需要 n 走值，就先砸 */
    private boolean smashFirst(Snapshot s, HabitView h, Need n) {
        double leave = s.needValue[n.ordinal()] - s.needValue[Need.FIGHT.ordinal()];
        return phase != Phase.RECOVER && !Double.isNaN(leave) && inHand(s, h) > Math.max(0, leave);
    }

    private double inHand(Snapshot s, HabitView h) {
        if (s.tick == inHandAt) return inHand;
        inHandAt = s.tick;
        double gain = swing(s, h).gain();
        var plan = phase == Phase.LIFT && lift != null && s.target() != null ? LiftReach.of(driver(), s, s.target(), h) : null;
        if (plan != null) gain = Math.max(gain, smash(s, plan.sure(), plan.height(), plan.ticks()));
        return inHand = Skill.tierFactor(MaceKit.tier(h, "maceSmash")) * gain;
    }

    private static double smash(Snapshot s, double sure, double height, double ticks) {
        return new io.github.noncontextual.playerecho.brain.skill.style.ActionEffect(ticks, ticks, 0, -sure * s.mace.smash(s.target(), height), 0, 0).attackValue(s);
    }

    /** 从此刻的身体往下掉（在滑就先换下翅膀），落地前砸得中目标的把握、值多少血 */
    public static io.github.noncontextual.playerecho.brain.skill.flight.Landing.Swing swing(SkillContext c) {
        return swing(c.snap, c.habit);
    }

    private static io.github.noncontextual.playerecho.brain.skill.flight.Landing.Swing swing(Snapshot s, HabitView h) {
        var t = s.target();
        var none = io.github.noncontextual.playerecho.brain.skill.flight.Landing.Swing.NONE;
        if (t == null || !t.visible || s.self.onGround || !s.mace.probed || s.mace.mace < 0 && s.mace.maceBreach < 0) return none;
        var drop = s.self.gliding ? LiftReach.glide(s, t, h, s.self.pos, s.self.vel, 0, 0) : LiftReach.drop(s, t, s.self.pos, s.self.vel, 0);
        if (drop.descent() <= io.github.noncontextual.playerecho.brain.core.Ballistics.SMASH_MIN_FALL) return none;
        return new io.github.noncontextual.playerecho.brain.skill.flight.Landing.Swing(drop.sure(), smash(s, drop.sure(), drop.descent(), drop.fall()));
    }

    private boolean mayEscape(Snapshot s, Need n, HabitView habit) {
        return !cancelled && phase != Phase.ESCAPE && phase != Phase.RECOVER && (!s.self.onGround || phase == Phase.LIFT)
                && io.github.noncontextual.playerecho.brain.skill.escape.AirEscape.needed(s, n)
                && !(guarding && MaceKit.weighs(habit) && AirCounter.guardBeforeFlight(s, habit))
                && !smashFirst(s, habit, n);
    }

    /** 这一段此刻会跑到身体段（tickBody 才问 willEscape）：接续没接手，或接续在空战段 */
    boolean bodyTicks(SkillRun run) {
        return !continuationOwns(run) || continuation.combat();
    }

    /** 宿主的方块射线（空中逃生的珍珠落点） */
    public MaceAir clear(java.util.function.BiPredicate<io.github.noncontextual.playerecho.brain.core.Vec3, io.github.noncontextual.playerecho.brain.core.Vec3> c) {
        this.clear = c == null ? (a, b) -> true : c;
        return this;
    }

    public void cancel() {
        elytra.stopFireworkRequests();
        cancelled = true;
    }

    /** Only real descent/strike phases may defer the independent lethal-fall rescue. */
    public boolean striking(Snapshot s) {
        return !cancelled && !guarding && s.target() != null && !s.self.onGround && s.self.vel.y() < 0
                && (phase == Phase.STRIKE || phase == Phase.AIM && (!elytraDescent || elytra.striking()));
    }

    public AirStrike strike() {
        return strike;
    }

    void note(java.util.function.Supplier<String> what, Snapshot s) {
        if (io.github.noncontextual.playerecho.brain.core.DebugCat.LIFT.on) listener.event(what.get(), s);
    }

    private Lift driver() { return elytraDescent ? Lift.ELYTRA : lift; }

    boolean charging() { return phase == Phase.LIFT && driver() == Lift.RIPTIDE; }

    boolean escapingNow() { return phase == Phase.ESCAPE; }

    public String phase() {
        return switch (phase) {
            case LIFT -> driver() == Lift.RIPTIDE ? "lift.riptide"
                    : lift == Lift.ELYTRA || elytraDescent ? "lift.elytra." + elytra.phase() : "lift." + (lift.source == Source.PEARL ? "pearl" : "wind");
            case AIM -> elytraDescent ? "aim.glide." + elytra.phase() : "aim.fall";
            case STRIKE -> "strike";
            case ESCAPE -> "escape." + escape.method().name().toLowerCase(Locale.ROOT);
            case RECOVER -> "recover";
            case COUNTER -> "counter." + dodge.act().name().toLowerCase(Locale.ROOT);
        };
    }

    boolean steering(SkillRun run, Snapshot s) {
        return continuationOwns(run) ? continuation.steering(s) : steeringBody(s);
    }

    boolean steeringBody(Snapshot s) {
        return phase == Phase.ESCAPE ? escape.steering(s) : phase == Phase.RECOVER ? recovery.steering(s) : phase == Phase.AIM && elytraDescent && elytra.steering(s);
    }

    /** 鞘翅这一路当前子阶段（GameTest：dive / stall / climb …） */
    public String elytraPhase() {
        return elytra.phase();
    }

    // ---------------- 拉升方法的门控与适合度（只含机制） ----------------

    boolean ready(Lift l, SkillContext c) {
        var s = c.snap;
        if (s.self.usingItem) return false;
        if (l.source == Source.RIPTIDE)
            return s.mace.mace >= 0 && (s.self.onGround || s.self.inWater) && riptide.ready(c);
        if (l.source == Source.PEARL) {
            pressure.observe(c);
            if (!s.self.onGround && !s.self.inWater) return pressure.ready() && l.stocked(s, c.habit);
        } else if (!s.self.onGround) return false;
        return (!ItemIds.WIND.equals(l.source.propulsion) || !WindLift.knockedUp(s)) && l.stocked(s, c.habit);
    }

    public static boolean liftMeans(Snapshot s, HabitView h) {
        for (Lift l : Lift.ALL) if (l.stocked(s, h)) return true;
        return false;
    }

    /**
     * 统一拉升代价效用（同一物理货币：预期下砸伤害 × 几何命中 × 40 / 总耗时 − 资源稀缺代价 − 暴露风险）。
     * 看不见不起飞（§8）；物理不可行返回 0。
     */
    private PearlWindAim.Plan meeting(SkillContext c) {
        if (pressure.observe(c).intercept() || pressure.opening() != null || AirPressure.solvedOpener(c.habit)
                || !c.self().onGround && !c.self().inWater) return pressure.plan(c);
        return PearlLift.forecast(c);
    }

    double value(Lift l, SkillContext c, double chance) {
        var s = c.snap;
        var t = c.target();
        if (t == null || !t.visible) return Double.NaN;
        if (l.source == Source.PEARL) return LiftReach.value(s, meeting(c), chance);
        if (l == Lift.RIPTIDE && RiptideLift.suitability(c) <= 0) return Double.NaN;
        var reach = LiftReach.of(l, s, t, c.habit);
        if (reach == null) return Double.NaN;
        if (l == Lift.ELYTRA) for (var v : s.threats)
            if (DiveForecast.armed(v)) return reach.value(s, chance, ElytraFlight.ascent(c));
        return reach.value(s, chance);
    }

    double sure(Lift l, SkillContext c) {
        var t = c.target();
        if (t == null || !t.visible) return 0;
        if (l.source == Source.PEARL) {
            var plan = meeting(c);
            return plan == null ? 0 : LiftReach.sure(c.snap, plan);
        }
        var reach = LiftReach.of(l, c.snap, t, c.habit);
        return reach == null ? 0 : reach.sure();
    }

    double suitability(Lift l, SkillContext c) {
        double worth = value(l, c, 1);
        return worth > 0 ? worth / LiftReach.WORTH : 0;
    }

    /** 拿去当躲锤的办法：这一趟比留在地上多值多少（那一锤不算在内），人会怎么动 */
    double offer(Lift l, SkillContext c, Skill source, double chance, MaceCounter.Offers offers) {
        Snapshot s = c.snap;
        Snapshot.EnemyView t = c.target();
        if (t == null || !t.visible) return 0;
        double worth;
        if (l.source == Source.PEARL) {
            var plan = meeting(c);
            if (plan == null) return 0;
            worth = LiftReach.apart(s, plan, chance);
            if (offers != null) offers.offer(source, worth, LiftReach.rise(s, plan));
            return Math.max(0, worth);
        }
        if (l == Lift.RIPTIDE && RiptideLift.suitability(c) <= 0) return 0;
        LiftReach p = LiftReach.of(l, s, t, c.habit);
        if (p == null) return 0;
        worth = p.apart(s, chance);
        if (offers != null) {
            var rise = l == Lift.ELYTRA ? ElytraFlight.ascent(c) : p.rise();
            if (rise == null) return 0;
            offers.offer(source, worth, rise);
        }
        return Math.max(0, worth);
    }

    SkillRun begin(Skill owner, Lift l, SkillContext c) {
        Snapshot s = c.snap;
        SkillRun r = new SkillRun(owner, l.purpose, Band.MAIN, c.regOrder, s.tick, s.situation);
        lift = l;
        glideOff = cancelled = false;
        redives = 0;
        started = s.tick;
        phase = Phase.LIFT;
        elytraDescent = l == Lift.ELYTRA;
        switch (l.source) {
            case WIND -> wind.start(c, l.wind);
            case PEARL -> pearl.start(c, pressure.observe(c));
            case ELYTRA -> elytra.begin(c);
            case RIPTIDE -> riptide.start(c);
        }
        listener.event("lift " + l.key, s);
        if (io.github.noncontextual.playerecho.brain.core.DebugCat.LIFT.on) openProbe(l, c);
        return r;
    }

    /** BILI1207 B1 取证：风弹锤 / 珍珠风弹开场一行 [lift] wl-open（DebugCat.LIFT），离线重算 B1 的 r 与实际打断对照 */
    private void openProbe(Lift l, SkillContext c) {
        Snapshot s = c.snap;
        var reach = s.target() == null ? null : LiftReach.of(l, s, s.target(), c.habit);
        var pearls = l == Lift.PEARL && s.target() != null ? PearlWindAim.best(s, s.target(), PearlWindAim.control(c.habit)) : null;
        if (reach != null || pearls != null)
            listener.event(String.format(java.util.Locale.ROOT, "wl-odds %s sure=%.2f height=%.1f ticks=%.0f due=%d", l.key, reach != null ? reach.sure() : LiftReach.sure(s, pearls),
                    reach != null ? reach.height() : pearls.height(), reach != null ? reach.ticks() : pearls.ticks(), s.smashDue >= s.tick ? s.smashDue - s.tick : -1), s);
        String p = ItemIds.WIND.equals(l.source.propulsion) ? WindLift.probe(s, l.wind) : null;
        if (p == null) return;
        listener.event(String.format(java.util.Locale.ROOT, "wl-open %s runUp=%.3f tierWind=%d tierBase=%.0f hp=%.1f %s", l.key,
                c.habit.num("windJump.runUp", Double.NaN), MaceKit.tier(c.habit, "windThrow"), c.habit.num("tier.base", Double.NaN), s.self.hp, p), s);
    }

    /** BILI1207 B1 取证：拉升段失败一行 [lift] wl-fail（DebugCat.LIFT） */
    private void failProbe(SkillContext c, String why) {
        Snapshot s = c.snap;
        listener.event(String.format(java.util.Locale.ROOT, "wl-fail %s why=%s ago=%d og=%b vy=%.3f hurt=%d h=%.2f", lift.key, why, s.tick - started,
                s.self.onGround, s.self.vel.y(), s.self.hurtTime, s.mace.height(s.self.pos.y())), s);
    }

    SkillRun beginFromGlide(Skill owner, SkillContext c) {
        return beginFromGlide(owner, c, GlideChoice.KEEP);
    }

    SkillRun beginFromGlide(Skill owner, SkillContext c, GlideChoice opening) {
        Snapshot s = c.snap;
        SkillRun r = new SkillRun(owner, Purpose.APPROACH, Band.MAIN, c.regOrder, s.tick, s.situation);
        return beginFromGlide(r, c, opening);
    }

    /** 失视高空索敌拉升：走标准 ELYTRA 烟花陡升 → 顶点切甲向下扫视，发现目标无缝衔接下砸。 */
    SkillRun beginRecon(Skill owner, SkillContext c) {
        Snapshot s = c.snap;
        SkillRun r = new SkillRun(owner, Purpose.HEIGHT, Band.MAIN, c.regOrder, s.tick, s.situation);
        lift = Lift.ELYTRA;
        glideOff = cancelled = false;
        redives = 0;
        started = s.tick;
        phase = Phase.LIFT;
        elytraDescent = true;
        elytra.beginRecon(c);
        listener.event("lift recon", s);
        return r;
    }

    /** Net creates this owner before arbitration but starts the macro only after native acceptance. */
    SkillRun beginFromGlide(SkillRun r, SkillContext c) {
        return beginFromGlide(r, c, GlideChoice.KEEP);
    }

    SkillRun beginFromGlide(SkillRun r, SkillContext c, GlideChoice opening) {
        Snapshot s=c.snap;
        lift = Lift.ELYTRA;
        glideOff = true;
        cancelled = false;
        redives = 0;
        started = s.tick;
        elytraDescent = true;
        elytra.beginFromGlide(c, opening);
        phase = Phase.AIM;
        return r;
    }

    /** 飞完落地用哪种，问谁（Recovery.Chooser） */
    public MaceAir chooser(Recovery.Chooser chooser) {
        recovery.chooser(chooser);
        return this;
    }

    void handedOff() { cancelled = true; phase = Phase.RECOVER; }

    boolean cancelled() { return cancelled; }

    void resumeFlight(SkillContext c, long originalStart, FireworkRequest request, GlideChoice opening) {
        elytra.fireworkRequest(request); escape.firework(request); recovery.firework(request);
        lift = Lift.ELYTRA; glideOff = true; cancelled = false; redives = 0;
        elytraDescent = true;
        elytra.beginFromGlide(c, opening); phase = Phase.AIM;
        started = originalStart;
    }

    /** A committed receiver whose latest context changed still owns safe recovery. */
    void beginRecovery(SkillContext c) {
        started = c.snap.tick;
        cancelled = false;
        beginRecovery(c, Status.SUCCESS);
    }

    private void beginRecovery(SkillContext c, Status result) {
        recoveryResult = result;
        elytra.stopFireworkRequests();
        recovery.begin(c);
        phase = Phase.RECOVER;
        listener.event("recover", c.snap);
    }

    boolean committedThrow() {
        return phase == Phase.LIFT && driver().source == Source.PEARL && pearl.committed();
    }

    boolean pearlAway(SkillRun run, Snapshot s) {
        return !continuationOwns(run) && (committedThrow() || phase == Phase.ESCAPE && escape.pearlAway(s));
    }

    /** 还站在地上瞄准，什么都没扔 */
    boolean preparing() {
        return phase == Phase.LIFT && switch (driver().source) {
            case WIND -> wind.aiming();
            case PEARL -> pearl.aiming();
            case ELYTRA -> elytra.preparing();
            default -> false;
        };
    }

    /** 起飞前可让出；离地之后到落地不可打断（空中步骤，中止 = 跑落地保护） */
    Interruptibility interruptibility() {
        if (phase != Phase.LIFT) return Interruptibility.NEVER;
        return switch (driver().source) {
            case WIND -> wind.aiming() ? Interruptibility.ANY : Interruptibility.NEVER;
            case ELYTRA -> elytra.phase().equals("equip") ? Interruptibility.ANY : Interruptibility.NEVER;
            case RIPTIDE -> riptide.interruptible() ? Interruptibility.ANY : Interruptibility.NEVER;
            default -> Interruptibility.NEVER;
        };
    }

    Status tick(SkillRun r, SkillContext c, IntentSink out) {
        if (continuation != null && continuation.owns(r)) return continuation.tick(r, c, out);
        return tickBody(r, c, out);
    }

    Status tickBody(SkillRun r, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        long now = s.tick;
        double pearl = MaceAirEscape.ID.equals(s.primary) ? pearlEscape(c, s.need) : Double.NaN;
        if (willEscape(s, c.habit) && !(escape.planned(c).value(c, s.need) < pearl) && escape.beginFlight(c)) {
            phase = Phase.ESCAPE;
            listener.event("direct air escape", s);
            return escapePhase(r, c, out);
        }
        if (!Double.isNaN(pearl) && escape.beginPearl(c)) {
            phase = Phase.ESCAPE;
            listener.event("air escape pearl", s);
            return escapePhase(r, c, out);
        }
        if ((cancelled || now - started > AIR_LIMIT) && phase != Phase.RECOVER && !(phase == Phase.LIFT && s.self.onGround && !s.mace.wearingElytra)) {
            return recover(c, r, out);
        }
        if (cancelled && phase == Phase.LIFT) {
            if (lift == Lift.RIPTIDE && io.github.noncontextual.playerecho.brain.core.DebugCat.LIFT.on) failProbe(c, "cancelled denied=" + r.deniedTicks);
            return Status.FAILURE;
        }
        if (lift == Lift.RIPTIDE && phase != Phase.LIFT) {
            boolean collecting = riptide.collect(r, c, out);
            String note = riptide.takeNote();
            if (note != null && io.github.noncontextual.playerecho.brain.core.DebugCat.LIFT.on) listener.event(note, c.snap);
            if (collecting) return Status.RUNNING;
        }
        if (phase != Phase.COUNTER && dodgePearl.pending()) {
            boolean fired = dodgePearl.observe(s);
            if (dodgePearl.pending()) return Status.RUNNING;
            if (!fired && s.target() != null) {
                blockedTarget = s.target().id;
                retryPearlAt = now + pressure.interval();
            }
        }
        var action = cancelled ? null : chooseAir(c);
        if (action != null && action.face() != null) {
            int slot = ItemUse.shieldSlot(s);
            var shield = slot >= 0 ? handShield.hold(s, r, slot) : MainHandShield.offhand(s, r, false);
            out.submit(shield.put(Channel.LOOK, Aim.steady(action.face())));
            guarding = true;
            return Status.RUNNING;
        }
        if (guarding && !handShield.up() && ItemUse.raising(s.self))
            out.submit(UseAtom.release(r).band(Band.REFLEX));
        guarding = false;
        handShield.drop(now);
        handShield.tail(s, r, out, now);
        if (action != null && action.arc() != null) {
            MaceKit.look(r, out, Aim.steady(MaceKit.along(s, action.yaw(), action.pitch())));
            if (action.arc().turn() == 0) {
                listener.event(AirCounter.why(action), s);
                dodgePearl.submit(s, MaceKit.use(r, out, s.mace.pearl));
            }
            return Status.RUNNING;
        }
        return switch (phase) {
            case LIFT -> lift(r, c, out);
            case AIM -> aim(r, c, out);
            case STRIKE -> strikePhase(r, c, out);
            case ESCAPE -> escapePhase(r, c, out);
            case RECOVER -> recover(c, r, out);
            case COUNTER -> dodge(r, c, out);
        };
    }

    private final MainHandShield handShield = new MainHandShield();
    private boolean guarding;
    private AirCounter.Plan dodge;
    private final AirLunge side = new AirLunge();
    private final ShotReceipt.Release dodgePearl = ShotReceipt.PEARL.track();
    private long dodgeUntil;
    private static final int AIR_LIMIT = 1800;
    private long probeAt = Long.MIN_VALUE;
    private long scoredAt = Long.MIN_VALUE, retryPearlAt = Long.MIN_VALUE;
    private int blockedTarget;

    // SPAR14
    boolean canYieldRecovery(SkillRun run, Snapshot s) {
        return recovering(run) && !cancelled && lift != Lift.RIPTIDE && s.tick - started <= AIR_LIMIT && recovery.canYield(s);
    }

    boolean reposition(SkillContext c) {
        var t = c.snap.target();
        return t != null && t.visible && MaceKit.weighs(c.habit) && AirPearl.ready(c.snap)
                && (t.id != blockedTarget || c.snap.tick >= retryPearlAt);
    }

    private AirCounter.Plan immediate;

    AirCounter.Act retake(SkillContext c, boolean flight, boolean pearls) {
        Snapshot s = c.snap;
        if (s.need != Need.FIGHT || s.tick == scoredAt || !s.mace.probed
                || s.mace.inventoryBusy || !s.inv.cursorEmpty || s.inv.slotLock > 0 || elytra.fireworkRequest().pending())
            return AirCounter.Act.STAY;
        boolean mobility = pearls && reposition(c);
        var arcs = mobility ? AirPearl.options(s, s.target()) : java.util.List.<AirPearl>of();
        if (arcs.isEmpty() && s.tick < probeAt && !pressure.reconsider()) return AirCounter.Act.STAY;
        if (arcs.isEmpty() && (!pressure.observe(c).retakeWindow()
                || Recovery.expectedDamage(s) >= s.self.hp + s.self.absorption)) return AirCounter.Act.STAY;
        boolean glide = s.self.gliding;
        if (glide && !MaceDive.netReady(s, c.habit)) return AirCounter.Act.STAY;
        var scores = !flight ? new GlideChoice.Scores(arcs.isEmpty() ? GlideChoice.Offer.NONE : GlideChoice.falling(s), null)
                : glide ? GlideChoice.flight(s, c.habit, 1, s.self.fireworkBoostLeft)
                : GlideChoice.airborne(s, c.habit);
        var up = pearls ? relift(c) : null;
        if (arcs.isEmpty() && up == null && scores.climb() == null && scores.dive() == GlideChoice.Offer.NONE) {
            probeAt = s.tick + pressure.interval();
            return AirCounter.Act.STAY;
        }
        var diver = MaceKit.weighs(c.habit) ? AirCounter.diver(s) : null;
        var action = compare(c, diver, scores, up, false, arcs, null);
        immediate = action.arc() != null ? action : null;
        return immediate != null || pressure.retakeWindow() ? action.act() : AirCounter.Act.STAY;
    }

    private AirCounter.Plan compare(SkillContext c, AirCounter.Threat diver, GlideChoice.Scores scores, PearlWindAim.Plan up, boolean evading, java.util.List<AirPearl> arcs, AirCounter.Packed pack) {
        scoredAt = c.snap.tick;
        probeAt = scoredAt + pressure.interval();
        var best = AirCounter.best(c, diver, elytra.rocketReady(c), scores, up, evading, arcs, pack);
        var arc = best.arc();
        if (arc != null && arc.turn() == 0 && !arc.clear(c.snap, clear)) {
            blockedTarget = c.snap.target().id;
            retryPearlAt = probeAt;
            return AirCounter.best(c, diver, elytra.rocketReady(c), scores, up, evading);
        }
        return best;
    }

    void beginRetake(SkillRun r, SkillContext c, AirCounter.Act act) {
        started = r.startTick;
        cancelled = false;
        redives = 0;
        lift = Lift.ELYTRA;
        phase = Phase.AIM;
        elytraDescent = act == AirCounter.Act.CLIMB || c.snap.self.gliding;
        if (act == AirCounter.Act.RELIFT) startRelift(c);
        else if (!elytraDescent) strike.begin(c, c.snap.tick);
        else if (c.snap.self.gliding) elytra.beginFromGlide(c, act == AirCounter.Act.DIVE ? GlideChoice.DIVE : GlideChoice.CLIMB);
        else elytra.beginAirborne(c);
        listener.event("retake " + act, c.snap);
    }

    private PearlWindAim.Plan relift(SkillContext c) {
        if (!pressure.observe(c).ready() || !Lift.PEARL.stocked(c.snap, c.habit)) return null;
        return pressure.plan(c);
    }

    private void startRelift(SkillContext c) {
        lift = Lift.PEARL;
        elytraDescent = false;
        phase = Phase.LIFT;
        pressure.retryLater(c);
        pearl.start(c, pressure);
    }

    // SPAR11
    private AirCounter.Plan chooseAir(SkillContext c) {
        Snapshot s = c.snap;
        if (s.tick == scoredAt) return immediate;
        immediate = null;
        if (s.self.onGround || s.self.inWater
                || phase == Phase.ESCAPE || phase == Phase.RECOVER || phase == Phase.COUNTER
                || phase == Phase.LIFT && !elytraDescent || elytra.fireworkRequest().pending()) return null;
        var diver = MaceKit.weighs(c.habit) ? AirCounter.diver(s) : null;
        if (diver == null) elytra.endDodge(s.tick);
        // 手里在吃：滑着转开不占手，别的都得等
        boolean busy = s.self.usingItem && !ItemUse.raising(s.self);
        if (busy && (diver == null || !s.self.gliding)) return null;
        boolean glide = phase == Phase.AIM && elytraDescent && elytra.striking() && MaceDive.netReady(s, c.habit);
        boolean attack = !busy && (phase == Phase.AIM || phase == Phase.STRIKE) && lift != Lift.RIPTIDE
                && !s.combatDefendOnly && !s.self.slowFalling && s.target() != null && s.target().visible
                && s.need != Need.AVOID && s.need != Need.HEAL;
        pressure.observe(c);
        // DROP1228
        var arcs = attack && reposition(c) ? AirPearl.options(s, s.target()) : java.util.List.<AirPearl>of();
        if (diver == null && arcs.isEmpty() && (!attack || !glide && !pressure.contest() && !pressure.intercept()
                || s.tick < probeAt && !pressure.reconsider())) return null;
        var up = attack ? relift(c) : null;
        var scores = attack && glide ? elytra.scores(s, c.habit)
                : new GlideChoice.Scores(attack ? GlideChoice.falling(s) : GlideChoice.Offer.NONE, null);
        var pack = diver == null ? null : pressure.shield(c, diver);
        var p = compare(c, diver, scores, up, true, arcs, pack);
        if (pack != null) pack.offer(s, p);
        if (glide && p.act() == AirCounter.Act.CLIMB) elytra.climb(s, scores.climb(), probeAt);
        else elytra.steer(glide && p.act() == AirCounter.Act.DIVE ? GlideChoice.DIVE : GlideChoice.KEEP, probeAt);
        if (p.act() != AirCounter.Act.TURN && p.act() != AirCounter.Act.ROCKET) elytra.endDodge(s.tick);
        if (p.arc() != null) return immediate = p;
        switch (p.act()) {
            case BLOCK -> {
                if (!guarding) listener.event(AirCounter.why(p), s);
                return immediate = p;
            }
            case STAY, DIVE, CLIMB -> { return null; }
            case TURN, ROCKET -> {
                lift = Lift.ELYTRA;
                elytraDescent = true;
                elytra.beginDodge(c, p.yaw(), p.pitch(), p.act() == AirCounter.Act.ROCKET, diver.peak().tick());
                phase = Phase.AIM;
            }
            case RELIFT -> startRelift(c);
            case LUNGE, PEARL -> {
                dodge = p;
                dodgeUntil = s.tick + (p.act() == AirCounter.Act.LUNGE ? diver.peak().tick() : diver.contact().etaMin());
                side.reset();
                dodgePearl.reset();
                phase = Phase.COUNTER;
            }
        }
        listener.event(AirCounter.why(p), s);
        return null;
    }

    /** 横突或扔珍珠，做完接着瞄准落锤 */
    private Status dodge(SkillRun r, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        boolean struck = side.observe(s);
        boolean used = dodgePearl.observe(s);
        if (dodgePearl.pending()) return Status.RUNNING;
        boolean done = used || struck || s.self.onGround || s.tick >= dodgeUntil;
        if (!done && dodge.act() == AirCounter.Act.LUNGE) {
            if (side.dodge(r, c, out, dodge.yaw(), (int) (dodgeUntil - s.tick))) return Status.RUNNING;
            done = true;
        }
        if (!done && dodge.landing() != null) {
            var aim = dodge.landing().aim(s);
            if (aim != null) {
                MaceKit.keys(r, out, 0, 0, false, false);
                MaceKit.look(r, out, io.github.noncontextual.playerecho.brain.core.Aim.steady(MaceKit.along(s, aim[0], aim[1])));
                if (dodge.landing().aligned(s)) dodgePearl.submit(s, MaceKit.use(r, out, s.mace.pearl));
                return Status.RUNNING;
            }
        }
        // 身上还是鞘翅：展开接着飞，到头顶再换胸甲；不能穿着鞘翅去砸
        if (s.mace.wearingElytra && !s.self.onGround) {
            lift = Lift.ELYTRA;
            elytraDescent = true;
            elytra.beginAirborne(c);
            phase = Phase.AIM;
            return Status.RUNNING;
        }
        elytraDescent = false;
        strike.begin(c, s.tick);
        phase = Phase.AIM;
        return Status.RUNNING;
    }

    private void airborne(SkillContext c) {
        var s = c.snap;
        elytraDescent = s.self.gliding || s.mace.wearingElytra || s.mace.elytraHotbar >= 0
                && GlideChoice.reopen(s, c.habit, lift.glidePreference(), 1);
        if (!elytraDescent) strike.begin(c, s.tick);
        else if (s.self.gliding) elytra.beginFromGlide(c);
        else elytra.beginAirborne(c);
        phase = Phase.AIM;
    }

    private Status lift(SkillRun r, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        switch (driver().source) {
            case WIND -> {
                WindLift.Out o = wind.tick(r, c, out);
                if (o == WindLift.Out.FAILED) {
                    if (io.github.noncontextual.playerecho.brain.core.DebugCat.LIFT.on) failProbe(c, wind.why());
                    return Status.FAILURE;
                }
                if (o == WindLift.Out.AIRBORNE) {
                    listener.event("airborne", s);
                    airborne(c);
                }
                return Status.RUNNING;
            }
            case PEARL -> {
                PearlLift.Out o = pearl.tick(r, c, out);
                if (o == PearlLift.Out.FAILED) {
                    if (io.github.noncontextual.playerecho.brain.core.DebugCat.LIFT.on) failProbe(c, pearl.why());
                    listener.event("pearl wind failed " + pearl.why(), s);
                    pressure.retryLater(c);
                    return s.self.onGround && !s.mace.wearingElytra ? Status.FAILURE : recover(c, r, out);
                }
                if (o == PearlLift.Out.AIRBORNE) {
                    listener.event("airborne " + pearl.why(), s);
                    airborne(c);
                }
                return Status.RUNNING;
            }
            case RIPTIDE -> {
                long released = riptide.releasedAt();
                var result = riptide.tick(r, c, out);
                String note = riptide.takeNote();
                if (note != null && io.github.noncontextual.playerecho.brain.core.DebugCat.LIFT.on) listener.event(note, s);
                if (io.github.noncontextual.playerecho.brain.core.DebugCat.LIFT.on && released == Long.MIN_VALUE && riptide.releasedAt() != Long.MIN_VALUE)
                    listener.event(String.format(java.util.Locale.ROOT, "rt-release ago=%d denied=%d", s.tick - started, r.deniedTicks), s);
                if (result == RiptideLift.Result.FAILED) {
                    if (io.github.noncontextual.playerecho.brain.core.DebugCat.LIFT.on) failProbe(c, riptide.why() + " denied=" + r.deniedTicks);
                    return s.self.onGround ? Status.FAILURE : recover(c, r, out);
                }
                if (result == RiptideLift.Result.AIRBORNE) {
                    listener.event("riptide airborne", s);
                    airborne(c);
                }
                return Status.RUNNING;
            }
            default -> {
                return elytraTick(r, c, out);
            }
        }
    }

    private Status aim(SkillRun r, SkillContext c, IntentSink out) {
        if (elytraDescent) return elytraTick(r, c, out);
        return strikePhase(r, c, out);
    }

    private Status elytraTick(SkillRun r, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        ElytraFlight.Out o = elytra.tick(r, c, out);
        if (!elytra.lifting() && phase == Phase.LIFT) phase = Phase.AIM;
        switch (o) {
            case SWAPPED -> {
                strike.begin(c, elytra.swapAt() + elytra.g(), true);
                listener.event("strike rocket=" + elytra.firedFirework(), s);
                phase = Phase.STRIKE;
                return strikePhase(r, c, out);
            }
            case RECOVER -> {
                listener.event("dive gave up at " + elytra.gaveUp(), s);
                return recover(c, r, out);
            }
            case LANDED -> {
                return Status.SUCCESS;
            }
            case FAILED -> {
                return phase == Phase.LIFT && s.self.onGround ? Status.FAILURE : recover(c, r, out);
            }
            default -> {
                return Status.RUNNING;
            }
        }
    }

    private Status strikePhase(SkillRun r, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        long hitsBefore = strike.hits();
        int lungesBefore = strike.lunges();
        if (recovery.afterMiss(c, strike.missed(s))) {
            listener.event("missed, softer landing", s);
            return recover(c, r, out);
        }
        AirStrike.Result res = strike.tick(r, c, out);
        if (DEBUG && s.target() != null) {
            var t = s.target();
            double des = Math.toDegrees(Math.atan2(-(t.pos.y() + (t.eye.y() - t.pos.y()) * 0.55 - s.self.eye.y()), io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(s.self.pos, t.pos)));
            listener.event(String.format(Locale.ROOT, "st yaw=%.0f pitch=%.1f tyaw=%.0f des=%.1f tY=%.2f eyeY=%.2f d=%.2f hd=%.2f r=%s c=%s vis=%s fd=%.1f vy=%.2f sel=%d mace=%d atk=%s res=%s", s.self.yaw, s.self.pitch,
                    io.github.noncontextual.playerecho.brain.core.Ballistics.yawTo(t.pos.x() - s.self.pos.x(), t.pos.z() - s.self.pos.z()), des, t.pos.y(), s.self.eye.y(), t.dist, io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(s.self.pos, t.pos), t.inReach, t.crosshair, t.visible,
                    s.self.fallDistance, s.self.vel.y(), s.inv.selected, s.mace.mace, s.report.attack, res), s);
        }
        if (strike.lunges() != lungesBefore) listener.event(String.format(Locale.ROOT, "air lunge %d v=%.2f pitch=%.0f", strike.lunges(), Math.hypot(s.self.vel.x(), s.self.vel.z()), s.self.pitch), s);
        if (strike.hits() > hitsBefore) listener.event("smash", s);
        if (phase == Phase.AIM && (strike.clicks() > 0 || s.target() != null && s.target().inReach)) phase = Phase.STRIKE;
        if (strike.takeBounce()) return bounced(r, c, out, res == AirStrike.Result.RUNNING);
        if (res != AirStrike.Result.RUNNING) {
            String lunged = strike.lungeTrace();
            if (!lunged.isEmpty()) listener.event("air lunge trace" + lunged, s);
        }
        if (res == AirStrike.Result.LANDED) {
            if (s.mace.wearingElytra) return recover(c, r, out);
            listener.event("landed", s);
            return Status.SUCCESS;
        }
        if (res == AirStrike.Result.GIVE_UP) return recover(c, r, out);
        return Status.RUNNING;
    }

    private static final String[] BOUNCE = {"chain.use", "diveRedive.use", "airEscape.glide", "airEscape.pearl"};

    /** 被风爆弹起：接着砸、重新展翅、飞走、扔珍珠走，各比就地落下多值多少；都不值就落下。striking = 这一 tick 的按键 AirStrike 已经交了 */
    private Status bounced(SkillRun r, SkillContext c, IntentSink out, boolean striking) {
        Snapshot s = c.snap;
        var thrown = escape.pearlMove(c);
        double[] worth = {
                striking ? GlideChoice.chain(s, c.habit) : Double.NEGATIVE_INFINITY,
                GlideChoice.redive(s, c.habit, (int) Math.max(0, ElytraFlight.rediveDelay(c.habit) - (s.tick - strike.lastHit()))),
                leaving(c, io.github.noncontextual.playerecho.brain.skill.escape.AirEscape.movement(c)),
                thrown == null ? Double.NEGATIVE_INFINITY : leaving(c, thrown)};
        int n = BOUNCE.length;
        double[] pref = new double[n], centre = new double[n];
        boolean[] can = new boolean[n];
        var usual = new HabitCentre(c.habit);
        for (int i = 0; i < n; i++) {
            pref[i] = c.habit.required(BOUNCE[i]);
            centre[i] = usual.required(BOUNCE[i]);
            can[i] = pref[i] > 0;
        }
        while (true) {
            int pick = RescueUtility.choose(worth, can, pref, centre, 0, c.rng);
            listener.event("bounce " + (pick < 0 ? "land" : BOUNCE[pick]), s);
            if (pick == 0) {
                elytraDescent = false;
                phase = Phase.AIM;
                return Status.RUNNING;
            }
            if (pick == 1) {
                redives++;
                elytraDescent = true;
                elytra.beginRedive(c, strike.lastHit());
                phase = Phase.LIFT;
                return Status.RUNNING;
            }
            if (pick < 0) {
                if (!striking) return recover(c, r, out);
                beginRecovery(c, Status.SUCCESS);
                return Status.RUNNING;
            }
            if (pick == 2 ? escape.beginFlight(c) || escape.begin(c) : escape.beginPearl(c)) {
                phase = Phase.ESCAPE;
                return striking ? Status.RUNNING : escapePhase(r, c, out);
            }
            can[pick] = false;
        }
    }

    /** 走掉比落下去接着打多值多少：少挨的，减去少打的；走得开又有东西吃就连吃一起算 */
    private static double leaving(SkillContext c, io.github.noncontextual.playerecho.brain.skill.style.Displacement move) {
        double worth = move.value(c, Need.AVOID);
        if (io.github.noncontextual.playerecho.brain.skill.escape.GapTechnique.healMeans(c.snap)) worth = Math.max(worth, move.value(c, Need.HEAL));
        return worth + NeedValue.loss(c.snap, NeedValue.during(c.snap, NeedValue.H)) - NeedValue.beaten(c.snap.foeEhp, NeedValue.dealt(c.snap));
    }

    private Status escapePhase(SkillRun r, SkillContext c, IntentSink out) {
        escapeFrame.clear();
        var o = escape.tick(r, c, escapeFrame::add);
        if (o == io.github.noncontextual.playerecho.brain.skill.escape.AirEscape.Out.RUNNING) { escapeFrame.forEach(out::submit); return Status.RUNNING; }
        listener.event("air escape " + o.name().toLowerCase(Locale.ROOT), c.snap);
        if (o == io.github.noncontextual.playerecho.brain.skill.escape.AirEscape.Out.FAILED
                && escape.method() == io.github.noncontextual.playerecho.brain.skill.escape.AirEscape.Method.PEARL) return Status.FAILURE;
        // 载体已被别的飞行持有时 begin 拒绝：走下面自己的收尾（落地 / 空中恢复）
        if (o == io.github.noncontextual.playerecho.brain.skill.escape.AirEscape.Out.DONE && continuation != null
                && continuation.begin(r, c, FlightContinuation.Source.AIR, started, started + 900, escape.fireworkRequest())) {
            escapeFrame.forEach(out::submit);
            return Status.RUNNING;
        }
        if (c.snap.self.onGround && !c.snap.mace.wearingElytra && !c.snap.self.usingItem) return Status.SUCCESS;
        return recover(c, r, out);
    }

    /** 珍珠风弹这一 tick 在半空能不能起手、为什么不能（日志） */
    public static String airLiftTrace(Snapshot s) {
        return PearlWindAim.why(s, s.target()) + (s.target() == null ? "" : String.format(Locale.ROOT, " lead=%.2f,%.2f view=%d", s.target().lead().x(), s.target().lead().z(), s.target().viewDelay));
    }

    private Status recover(SkillContext c, SkillRun r, IntentSink out) {
        if (phase != Phase.RECOVER) {
            // 首次拉升被打断时仍要先安全落地。连砸重回 LIFT 时已经完成了首次拉升。
            boolean abortedLift = phase == Phase.LIFT && redives == 0;
            beginRecovery(c, abortedLift ? Status.FAILURE : Status.SUCCESS);
        }
        return recovery.tick(r, c, out) ? recoveryResult : Status.RUNNING;
    }

    /** EngageSlot 的候选：一种拉升方法挂到这一个控制器上 */
    public Skill entry(Lift l) {
        MaceAir air = this;
        return new Opener() {
            public Lift lift() { return l; }
            public String phase() { return air.phase(); }
            public boolean sustained(SkillContext c) {
                return l == Lift.ELYTRA && c.snap.mace.mace >= 0 && c.habit.required("firework.mace") > 0
                        && MaceKit.tier(c.habit, "glide") >= 2 && ElytraFlight.takeoffStocked(c.snap, c.habit);
            }
            public boolean watches() { return l == Lift.RIPTIDE; }
            public boolean opening(SkillContext c) { return RiptideLift.stocked(c.snap); }
            public double preference(HabitView h) { return l.liking.applyAsDouble(h); }
            public String id() { return l.key; }
            public Set<Purpose> purposes() { return Set.of(l.purpose); }
            public boolean ready(SkillContext c) { return air.ready(l, c); }
            public double suitability(SkillContext c) { return air.suitability(l, c); }
            public double value(SkillContext c, double chance) { return air.value(l, c, chance); }
            public double sure(SkillContext c) { return air.sure(l, c); }
            public SkillRun start(SkillContext c) { return air.begin(this, l, c); }
            public Status tick(SkillRun r, SkillContext c, IntentSink out) { return air.tick(r, c, out); }
            public Interruptibility interruptibility(SkillRun r) { return air.interruptibility(); }
        };
    }
}
