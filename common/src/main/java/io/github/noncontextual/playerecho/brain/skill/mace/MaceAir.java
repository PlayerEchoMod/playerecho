package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.skill.MaceKit;
import io.github.noncontextual.playerecho.brain.skill.flight.FireworkRequest;
import io.github.noncontextual.playerecho.brain.skill.flight.Recovery;
import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.MaceView;
import io.github.noncontextual.playerecho.brain.core.Range;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import static io.github.noncontextual.playerecho.brain.skill.mace.LiftReach.WORTH;
import static io.github.noncontextual.playerecho.brain.skill.mace.LiftReach.pearlCost;
import static io.github.noncontextual.playerecho.brain.skill.mace.LiftReach.pearlUtility;
import static io.github.noncontextual.playerecho.brain.skill.mace.LiftReach.smashUtility;

import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.Need;
import io.github.noncontextual.playerecho.brain.skill.style.NeedValue;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.skill.Interruptibility;
import io.github.noncontextual.playerecho.brain.core.Purpose;
import io.github.noncontextual.playerecho.brain.skill.Skill;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;
import io.github.noncontextual.playerecho.brain.skill.TierTable;

import java.util.Locale;
import java.util.Set;

/**
 * 锤兵空战的唯一控制器（docs/MACE.md §4，作者 10-27「所有重锤空战玩法都可以归并为 拉升、瞄准、锤击，中间胸甲还是鞘翅看偏好」）：
 * <ol>
 * <li>拉升：{@link Lift} 里的一种方法——风弹跳（换高度 / 斜扔接近）、珍珠风弹（竖直 / 斜角）、鞘翅起飞 + 烟花（陡升两段式 / 斜飞赶路 / 平飞 / 不放），
 *     或从高处滑翔下来（Descend 的钩子）。选哪种由 EngageSlot 按每兵习惯 × 熟练度 × 机制适合度抽。</li>
 * <li>瞄准 / 下降：胸甲自由落体（AirStrike 跟踪 + 空中 WASD），或鞘翅滑翔 / 俯冲（ElytraFlight：瞄目标上方、可放烟花加速、可再拉升）；
 *     珍珠风弹后按每兵 pearlWind.elytra 决定穿不穿鞘翅。</li>
 * <li>锤击：AirStrike——鞘翅先换胸甲，T + 1..2 切锤；出手方式每兵 strike.style（timed 准星在目标上点一下 / spam 按人的点击频率连点）；
 *     对手举盾时斧破盾 / 矛射程切斧；打中被风爆弹起回到第 2 段（胸甲续砸，或按 diveRedive.use 切回鞘翅再起飞）。</li>
 * <li>落地或落空：落地保护（Recovery），结束后由 EngageSlot 决定再拉升还是地面近战。</li>
 * </ol>
 * 只用真物品与按键；视角只申请 Aim（经 AimModel）。
 */
public final class MaceAir {
    /** 拉升方法；key 与偏好表 prefs.mace 的键一致（/playerecho unit <兵> pref、GameTest 强制） */
    public enum Lift {
        WIND_HEIGHT("windJumpSmash:height"), WIND_APPROACH("windJumpSmash:approach"), WIND_MOVING("windJumpSmash:moving"), PEARL("pearlWind:height"),
        PEARL_ANGLED("pearlWind:approach"), ELYTRA("elytraDive"), RIPTIDE(RiptideLift.ID);

        public final String key;

        Lift(String key) {
            this.key = key;
        }
    }

    enum Phase { LIFT, AIM, STRIKE, ESCAPE, RECOVER, COUNTER }

    /** 临时诊断：锤击段每 tick 记一行 */
    public static boolean DEBUG = false;

    /** 记录（日志、GameTest 量 AC-P2-25 的节奏） */
    public interface Listener {
        void event(String what, Snapshot s);
    }

    private static final Range HEIGHT_RANGE = new Range(0, 7), APPROACH_RANGE = new Range(3, 8), MOVING_RANGE = new Range(3, 8), PEARL_RANGE = new Range(0, 10),
            PEARL_ANGLED_RANGE = new Range(6, 28), ELYTRA_RANGE = new Range(0, 64);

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
    private boolean elytraDescent, glideOff, cancelled, redive;
    private int redives;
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
        return !cancelled && phase != Phase.ESCAPE && phase != Phase.RECOVER && (!s.self.onGround || phase == Phase.LIFT)
                && io.github.noncontextual.playerecho.brain.skill.escape.AirEscape.needed(s, n) && escape.flightReady(s, habit);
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
        return !cancelled && s.target() != null && !s.self.onGround && s.self.vel.y() < 0
                && (phase == Phase.STRIKE || phase == Phase.AIM && (!elytraDescent || elytra.striking()));
    }

    public AirStrike strike() {
        return strike;
    }

    /** 当前阶段：lift.wind / lift.pearl / lift.elytra.jump / aim.fall / aim.glide.dive / aim.glide.climb / strike / recover */
    public String phase() {
        return switch (phase) {
            case LIFT -> lift == Lift.RIPTIDE ? "lift.riptide"
                    : lift == Lift.ELYTRA || elytraDescent ? "lift.elytra." + elytra.phase() : "lift." + (lift == Lift.PEARL || lift == Lift.PEARL_ANGLED ? "pearl" : "wind");
            case AIM -> elytraDescent ? "aim.glide." + elytra.phase() : "aim.fall";
            case STRIKE -> "strike";
            case ESCAPE -> "escape." + escape.method().name().toLowerCase(Locale.ROOT);
            case RECOVER -> "recover";
            case COUNTER -> "counter." + dodge.act().name().toLowerCase(Locale.ROOT);
        };
    }

    /** 鞘翅这一路当前子阶段（GameTest：dive / stall / climb …） */
    public String elytraPhase() {
        return elytra.phase();
    }

    // ---------------- 拉升方法的门控与适合度（只含机制） ----------------

    boolean ready(Lift l, SkillContext c) {
        if (l == Lift.RIPTIDE) {
            return c.snap.mace.mace >= 0 && (c.self().onGround || c.self().inWater)
                    && !c.self().usingItem && riptide.ready(c);
        }
        if (l == Lift.PEARL || l == Lift.PEARL_ANGLED) {
            pressure.observe(c);
            if (!c.self().onGround && !c.self().inWater)
                return pressure.ready() && stocked(l, c.snap, c.habit);
        }
        if (groundLaunched(l) && WindLift.knockedUp(c.snap)) return false;
        boolean base = l == Lift.PEARL || l == Lift.PEARL_ANGLED ? c.snap.self.onGround || c.snap.self.inWater : c.snap.self.onGround;
        return base && !c.snap.self.usingItem && stocked(l, c.snap, c.habit);
    }

    /** 扔前要求着地的拉升（被击飞那一 tick 做不到，BILI1207 B1′） */
    static boolean groundLaunched(Lift l) {
        return switch (l) {
            case WIND_HEIGHT, WIND_APPROACH, WIND_MOVING, PEARL, PEARL_ANGLED -> true;
            default -> false;
        };
    }

    /** W4 R2 L6（宿主地面优先例外读）：有一种拉升方法除身体此刻的门（着地、没在用物品）以外都可行 */
    public static boolean liftMeans(Snapshot s, HabitView h) {
        for (Lift l : Lift.values()) if (stocked(l, s, h)) return true;
        return false;
    }

    /** 任一 MaceAir 统一拉升招式键（供 EngageSlot 接入 liftUtility 效用） */
    static boolean isLiftKey(String key) {
        for (Lift l : Lift.values()) if (l.key.equals(key)) return true;
        return false;
    }

    /** ready 去掉身体此刻的门 */
    private static boolean stocked(Lift l, Snapshot s, HabitView h) {
        MaceView m = s.mace;
        if (!m.probed || m.mace < 0) return false;
        // 起飞没有血量门（R7-2，作者 11-06「血量低可以起飞回血啊」）：残血飞不飞、飞起来做什么由需要层定（HEAL 可行 → 空中逃生 / 空中吃，否则 FIGHT 照常起飞砸）；
        // 连砸的血量门（AC-CHAIN-1）在 AirSmash / AirStrike。只挡珍珠拉升的落地伤害当场摔死
        if ((l == Lift.PEARL || l == Lift.PEARL_ANGLED) && !io.github.noncontextual.playerecho.brain.skill.escape.PearlPlan.survivable(s))
            return false;
        return switch (l) {
            case WIND_HEIGHT -> WindLift.stocked(s) && m.headroom >= 12;
            case WIND_APPROACH -> WindLift.stocked(s) && m.headroom >= 12 && MaceKit.tier(h, "windThrow") >= 2;
            case WIND_MOVING -> WindLift.stocked(s) && m.headroom >= 12 && MaceKit.tier(h, "windThrow") >= 2;
            case PEARL -> PearlLift.stocked(s, false);
            case PEARL_ANGLED -> PearlLift.stocked(s, true) && MaceKit.tier(h, "pearlThrow") >= 1;
            case ELYTRA -> ElytraFlight.takeoffStocked(s, h);
            case RIPTIDE -> RiptideLift.stocked(s);
        };
    }

    /**
     * 统一拉升代价效用（同一物理货币：预期下砸伤害 × 几何命中 × 40 / 总耗时 − 资源稀缺代价 − 暴露风险）。
     * 看不见不起飞（§8）；物理不可行返回 0。
     */
    double suitability(Lift l, SkillContext c) {
        Snapshot s = c.snap;
        Snapshot.EnemyView t = c.target();
        if (t == null || !t.visible) return 0;
        double d = io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(c.self().pos, t.pos);
        if (l == Lift.PEARL_ANGLED || l == Lift.PEARL) {
            if (pressure.observe(c).intercept() || pressure.opening() != null || AirPressure.solvedOpener(c.habit) || !s.self.onGround && !s.self.inWater)
                return pearlUtility(s, pressure.plan(c));
        }
        if (l != Lift.PEARL && l != Lift.PEARL_ANGLED && MaceKit.tier(c.habit, "maceSmash") >= 3) {
            if (l == Lift.RIPTIDE && RiptideLift.suitability(c) <= 0) return 0;
            LiftReach p = LiftReach.of(l, s, t, c.habit);
            return p == null ? 0 : smashUtility(s, p.sure(), p.height(), p.ticks(), cost(l, s));
        }
        double geom = switch (l) {
            case WIND_HEIGHT -> d <= 2.5 ? 1 : d >= 4.5 ? 0 : (4.5 - d) / 2;
            case WIND_APPROACH -> d < 3 || d > 8 ? 0 : d < 4 ? d - 3 : d <= 7 ? 1 : 8 - d;
            case WIND_MOVING -> d < 3 || d > 8 ? 0 : d <= 7 ? 1 : 8 - d;
            case PEARL, PEARL_ANGLED -> {
                double rise = Math.min(s.mace.headroom, PEARL_GAIN);
                double travel = l == Lift.PEARL ? 0 : rise / Math.tan(Math.toRadians(-PearlLift.ANGLED_PITCH));
                yield Ballistics.REACH / (Ballistics.REACH + Math.abs(d - travel));
            }
            case ELYTRA -> 1;
            case RIPTIDE -> RiptideLift.suitability(c);
        };
        if (l == Lift.PEARL_ANGLED) geom *= PearlWindAim.control(c.habit);
        if (geom <= 0) return 0;
        double dy = t.pos.y() - c.self().pos.y();
        return liftUtility(l, s, d, dy, geom);
    }

    private static final double PEARL_GAIN = 14;

    static double liftUtility(Lift l, Snapshot s, double d, double geom) {
        return liftUtility(l, s, d, 0, geom);
    }

    private static double cost(Lift l, Snapshot s) {
        String item = l == Lift.RIPTIDE ? null : l == Lift.ELYTRA && s.mace.firework >= 0 ? io.github.noncontextual.playerecho.brain.core.ItemIds.ROCKET
                : io.github.noncontextual.playerecho.brain.core.ItemIds.WIND;
        return item == null ? 0 : io.github.noncontextual.playerecho.brain.core.ItemValue.consumeCost(item, Math.max(1, s.inv.count(item)));
    }

    static double liftUtility(Lift l, Snapshot s, double d, double dy, double geom) {
        double head = Math.max(4.0, s.mace.headroom);
        double gain, ticks, cost;
        switch (l) {
            case WIND_HEIGHT, WIND_APPROACH, WIND_MOVING -> {
                gain = Math.min(head, 8.5);
                ticks = 22.0;
                cost = io.github.noncontextual.playerecho.brain.core.ItemValue.consumeCost(
                        io.github.noncontextual.playerecho.brain.core.ItemIds.WIND, Math.max(1, s.inv.count(io.github.noncontextual.playerecho.brain.core.ItemIds.WIND)));
            }
            case PEARL, PEARL_ANGLED -> {
                gain = Math.min(head, PEARL_GAIN);
                ticks = 34.0;
                cost = pearlCost(s);
            }
            case RIPTIDE -> {
                gain = Math.min(head, 15.0);
                ticks = 24.0;
                cost = 0;
            }
            case ELYTRA -> {
                gain = Math.min(head, 20.0);
                ticks = 42.0 + d * 0.35;
                // 暴露风险已在 EngageSlot.decide 通过 OpenRisk.keep 统一计入，这里不再双重扣除，避免近身时鞘翅起飞效用被压到地板。
                cost = io.github.noncontextual.playerecho.brain.core.ItemValue.consumeCost(
                        io.github.noncontextual.playerecho.brain.core.ItemIds.ROCKET, Math.max(1, s.inv.count(io.github.noncontextual.playerecho.brain.core.ItemIds.ROCKET)));
            }
            default -> { return geom; }
        }
        double effGain = dy > 2.5 ? Math.max(2.0, gain - dy * 0.6) : gain;
        double smash = Ballistics.MACE_ATTACK + Ballistics.maceBonus(effGain, s.mace.density);
        if (dy > 2.5 && gain > dy + 2.0) smash *= 1.25;
        double net = geom * smash * (NeedValue.H / ticks) - cost;
        return Math.max(0, net / WORTH);
    }

    Range range(Lift l, Snapshot s) {
        return switch (l) {
            case WIND_HEIGHT -> HEIGHT_RANGE;
            case WIND_APPROACH -> APPROACH_RANGE;
            case WIND_MOVING -> MOVING_RANGE;
            case PEARL -> PEARL_RANGE;
            case PEARL_ANGLED -> PEARL_ANGLED_RANGE;
            case ELYTRA -> ELYTRA_RANGE;
            case RIPTIDE -> RiptideLift.range(s);
        };
    }

    // ---------------- 运行 ----------------

    SkillRun begin(Skill owner, Lift l, SkillContext c) {
        Snapshot s = c.snap;
        SkillRun r = new SkillRun(owner, l == Lift.WIND_HEIGHT || l == Lift.PEARL ? Purpose.HEIGHT : Purpose.APPROACH, Band.MAIN, c.regOrder, s.tick, s.situation);
        lift = l;
        glideOff = cancelled = redive = false;
        redives = 0;
        started = s.tick;
        phase = Phase.LIFT;
        elytraDescent = l == Lift.ELYTRA;
        switch (l) {
            case WIND_HEIGHT -> wind.start(c, WindLift.Use.HEIGHT);
            case WIND_APPROACH -> wind.start(c, WindLift.Use.APPROACH);
            case WIND_MOVING -> wind.start(c, WindLift.Use.MOVING);
            case PEARL, PEARL_ANGLED -> pearl.start(c, l == Lift.PEARL_ANGLED, pressure.observe(c));
            case ELYTRA -> elytra.begin(c);
            case RIPTIDE -> riptide.start(c);
        }
        redive = c.rng.nextDouble() < c.habit.required("diveRedive.use");
        listener.event("lift " + l.key, s);
        if (io.github.noncontextual.playerecho.brain.core.DebugCat.LIFT.on) openProbe(l, c);
        return r;
    }

    /** BILI1207 B1 取证：风弹锤 / 珍珠风弹开场一行 [lift] wl-open（DebugCat.LIFT），离线重算 B1 的 r 与实际打断对照 */
    private void openProbe(Lift l, SkillContext c) {
        Snapshot s = c.snap;
        String p = switch (l) {
            case WIND_HEIGHT -> WindLift.probe(s, WindLift.Use.HEIGHT);
            case WIND_APPROACH -> WindLift.probe(s, WindLift.Use.APPROACH);
            case WIND_MOVING -> WindLift.probe(s, WindLift.Use.MOVING);
            case PEARL, PEARL_ANGLED -> WindLift.probe(s, null);
            default -> null;
        };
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
        Snapshot s = c.snap;
        SkillRun r = new SkillRun(owner, Purpose.APPROACH, Band.MAIN, c.regOrder, s.tick, s.situation);
        return beginFromGlide(r, c);
    }

    /** 失视高空索敌拉升：走标准 ELYTRA 烟花陡升 → 顶点切甲向下扫视，发现目标无缝衔接下砸。 */
    SkillRun beginRecon(Skill owner, SkillContext c) {
        Snapshot s = c.snap;
        SkillRun r = new SkillRun(owner, Purpose.HEIGHT, Band.MAIN, c.regOrder, s.tick, s.situation);
        lift = Lift.ELYTRA;
        glideOff = cancelled = redive = false;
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
        redive = c.rng.nextDouble() < c.habit.required("diveRedive.use");
        elytra.beginFromGlide(c, opening);
        phase = Phase.AIM;
        return r;
    }

    void handedOff() { cancelled = true; phase = Phase.RECOVER; }

    boolean cancelled() { return cancelled; }

    void resumeFlight(SkillContext c, long originalStart, FireworkRequest request, GlideChoice opening) {
        elytra.fireworkRequest(request); escape.firework(request); recovery.firework(request);
        lift = Lift.ELYTRA; glideOff = true; cancelled = false; redives = 0;
        elytraDescent = true; redive = c.rng.nextDouble() < c.habit.required("diveRedive.use");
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
        recovery.begin(c, c.habit.required("recover.minDamage"));
        phase = Phase.RECOVER;
        listener.event("recover", c.snap);
    }

    boolean committedThrow() {
        return phase == Phase.LIFT && (lift == Lift.PEARL || lift == Lift.PEARL_ANGLED) && pearl.committed();
    }

    /** 还站在地上瞄准，什么都没扔 */
    boolean preparing() {
        return phase == Phase.LIFT && switch (lift) {
            case WIND_HEIGHT, WIND_APPROACH, WIND_MOVING -> wind.aiming();
            case PEARL, PEARL_ANGLED -> pearl.aiming();
            case ELYTRA -> elytra.preparing();
            default -> false;
        };
    }

    /** 起飞前可让出；离地之后到落地不可打断（空中步骤，中止 = 跑落地保护） */
    Interruptibility interruptibility() {
        if (phase != Phase.LIFT) return Interruptibility.NEVER;
        return switch (lift) {
            case WIND_HEIGHT, WIND_APPROACH, WIND_MOVING -> wind.aiming() ? Interruptibility.ANY : Interruptibility.NEVER;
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
        if (willEscape(s, c.habit) && escape.beginFlight(c)) {
            phase = Phase.ESCAPE;
            listener.event("direct air escape", s);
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
        if (!cancelled) chooseAir(c);
        return switch (phase) {
            case LIFT -> lift(r, c, out);
            case AIM -> aim(r, c, out);
            case STRIKE -> strikePhase(r, c, out);
            case ESCAPE -> escapePhase(r, c, out);
            case RECOVER -> recover(c, r, out);
            case COUNTER -> dodge(r, c, out);
        };
    }

    private AirCounter.Plan dodge;
    private final AirLunge side = new AirLunge();
    private long dodgeAt, counterAt = Long.MIN_VALUE;
    /** 换招后这么多 tick 内不再换；横突 / 扔珍珠最多占这么久 */
    private static final int COUNTER_GAP = 12, DODGE_LIMIT = 8;

    private static final int AIR_LIMIT = 1800;
    private long probeAt = Long.MIN_VALUE;
    private long scoredAt = Long.MIN_VALUE;

    // SPAR14
    boolean canYieldRecovery(SkillRun run, Snapshot s) {
        return recovering(run) && !cancelled && lift != Lift.RIPTIDE && s.tick - started <= AIR_LIMIT && recovery.canYield(s);
    }

    AirCounter.Act retake(SkillContext c, boolean flight, boolean pearls) {
        Snapshot s = c.snap;
        if (s.need != Need.FIGHT || s.tick < counterAt || s.tick == scoredAt || !s.mace.probed
                || s.mace.inventoryBusy || !s.inv.cursorEmpty || s.inv.slotLock > 0 || elytra.fireworkRequest().pending())
            return AirCounter.Act.STAY;
        if (s.tick < probeAt && !pressure.reconsider()
                || Recovery.expectedDamage(s) >= s.self.hp + s.self.absorption) return AirCounter.Act.STAY;
        boolean glide = s.self.gliding;
        if (glide && !MaceDive.netReady(s, c.habit)) return AirCounter.Act.STAY;
        var scores = !flight ? new GlideChoice.Scores(GlideChoice.Offer.NONE, null)
                : glide ? GlideChoice.flight(s, c.habit, 1, s.self.fireworkBoostLeft)
                : GlideChoice.airborne(s, c.habit);
        var up = pearls ? relift(c) : null;
        if (up == null && scores.climb() == null && scores.dive() == GlideChoice.Offer.NONE) {
            probeAt = s.tick + pressure.interval();
            return AirCounter.Act.STAY;
        }
        var diver = MaceKit.weighs(c.habit) ? AirCounter.diver(s) : null;
        return compare(c, diver, scores, up).act();
    }

    private AirCounter.Plan compare(SkillContext c, Snapshot.ThreatView diver, GlideChoice.Scores scores, PearlWindAim.Plan up) {
        scoredAt = c.snap.tick;
        probeAt = scoredAt + pressure.interval();
        return AirCounter.best(c.snap, diver, elytra.rocketReady(c), scores, up);
    }

    void beginRetake(SkillRun r, SkillContext c, AirCounter.Act act) {
        started = r.startTick;
        cancelled = false;
        redives = 0;
        redive = c.rng.nextDouble() < c.habit.required("diveRedive.use");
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
        if (!pressure.observe(c).ready() || !stocked(Lift.PEARL_ANGLED, c.snap, c.habit)) return null;
        return pressure.plan(c);
    }

    private void startRelift(SkillContext c) {
        lift = Lift.PEARL;
        elytraDescent = false;
        phase = Phase.LIFT;
        pressure.retryLater(c);
        pearl.start(c, false, pressure);
    }

    // SPAR11
    private void chooseAir(SkillContext c) {
        Snapshot s = c.snap;
        if (s.tick == scoredAt || s.tick < counterAt || s.self.onGround || s.self.inWater || s.self.usingItem
                || phase == Phase.ESCAPE || phase == Phase.RECOVER || phase == Phase.COUNTER
                || phase == Phase.LIFT && !elytraDescent || elytra.fireworkRequest().pending()) return;
        var diver = MaceKit.weighs(c.habit) ? AirCounter.diver(s) : null;
        boolean glide = phase == Phase.AIM && elytraDescent && elytra.striking() && MaceDive.netReady(s, c.habit);
        boolean attack = (phase == Phase.AIM || phase == Phase.STRIKE) && lift != Lift.RIPTIDE
                && !s.combatDefendOnly && !s.self.slowFalling && s.target() != null && s.target().visible
                && s.need != Need.AVOID && s.need != Need.HEAL;
        pressure.observe(c);
        if (diver == null && (!attack || !glide && !pressure.contest() && !pressure.intercept()
                || s.tick < probeAt && !pressure.reconsider())) return;
        var up = attack ? relift(c) : null;
        var scores = attack && glide ? GlideChoice.flight(s, c.habit, 1, elytra.boostLeft(s))
                : new GlideChoice.Scores(attack ? GlideChoice.falling(s) : GlideChoice.Offer.NONE, null);
        var p = compare(c, diver, scores, up);
        switch (p.act()) {
            case STAY -> {
                if (glide) elytra.steer(GlideChoice.KEEP, probeAt);
                return;
            }
            case DIVE, CLIMB -> {
                if (glide) elytra.steer(p.act() == AirCounter.Act.DIVE ? GlideChoice.DIVE : GlideChoice.CLIMB, probeAt);
                return;
            }
            case ROCKET -> {
                lift = Lift.ELYTRA;
                elytraDescent = true;
                elytra.beginDodge(c, p.yaw(), p.pitch());
                phase = Phase.AIM;
            }
            case RELIFT -> startRelift(c);
            case LUNGE, PEARL -> {
                dodge = p;
                dodgeAt = s.tick;
                side.reset();
                phase = Phase.COUNTER;
            }
        }
        counterAt = s.tick + COUNTER_GAP;
        listener.event(AirCounter.why(p), s);
    }

    /** 横突或扔珍珠，做完接着瞄准落锤 */
    private Status dodge(SkillRun r, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        boolean done = s.self.onGround || s.tick - dodgeAt > DODGE_LIMIT || side.count() > 0;
        if (!done && dodge.act() == AirCounter.Act.LUNGE) {
            var d = Ballistics.direction(dodge.yaw(), 0);
            double far = 64;
            if (side.tick(r, c, out, d.x() * far, d.z() * far, DODGE_LIMIT * 2)) return Status.RUNNING;
            done = true;
        }
        if (!done) {
            MaceKit.keys(r, out, 0, 0, false, false);
            MaceKit.look(r, out, io.github.noncontextual.playerecho.brain.core.Aim.steady(MaceKit.along(s, dodge.yaw(), dodge.pitch())));
            if (Math.abs(io.github.noncontextual.playerecho.brain.core.Angles.wrap(dodge.yaw() - s.self.yaw)) >= 8 || Math.abs(dodge.pitch() - s.self.pitch) >= 5) return Status.RUNNING;
            MaceKit.use(r, out, s.mace.pearl);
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

    private Status lift(SkillRun r, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        switch (lift) {
            case WIND_HEIGHT, WIND_APPROACH, WIND_MOVING -> {
                WindLift.Out o = wind.tick(r, c, out);
                if (o == WindLift.Out.FAILED) {
                    if (io.github.noncontextual.playerecho.brain.core.DebugCat.LIFT.on) failProbe(c, wind.why());
                    return Status.FAILURE;
                }
                if (o == WindLift.Out.AIRBORNE) {
                    listener.event("airborne", s);
                    strike.begin(c, s.tick);
                    phase = Phase.AIM;
                }
                return Status.RUNNING;
            }
            case PEARL, PEARL_ANGLED -> {
                PearlLift.Out o = pearl.tick(r, c, out);
                if (o == PearlLift.Out.FAILED) {
                    if (io.github.noncontextual.playerecho.brain.core.DebugCat.LIFT.on) failProbe(c, pearl.why());
                    listener.event("pearl wind failed " + pearl.why(), s);
                    pressure.retryLater(c);
                    return s.self.onGround && !s.mace.wearingElytra ? Status.FAILURE : recover(c, r, out);
                }
                if (o == PearlLift.Out.AIRBORNE) {
                    listener.event("airborne " + pearl.why(), s);
                    if (s.self.gliding) {
                        elytraDescent = true;
                        elytra.beginFromGlide(c);
                        phase = Phase.AIM;
                        return Status.RUNNING;
                    }
                    // 作者珍珠风弹之后 60 tick 内切鞘翅 88%：每兵 pearlWind.elytra
                    boolean glide = s.mace.elytraHotbar >= 0 && s.mace.elytraUsable && MaceKit.tier(c.habit, "glide") >= 1
                            && !s.mace.wearingElytra && (MaceKit.tier(c.habit, "maceSmash") >= 3 || c.rng.nextDouble() < c.habit.required("pearlWind.elytra"));
                    boolean drops = MaceKit.tier(c.habit, "maceSmash") >= 3 && AirStrike.dropsOntoAny(s);
                    if (s.mace.wearingElytra || glide && !drops) {
                        elytraDescent = true;
                        elytra.beginAirborne(c);
                        phase = Phase.AIM;
                    } else {
                        strike.begin(c, s.tick);
                        phase = Phase.AIM;
                    }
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
                    strike.beginRiptide(c);
                    phase = Phase.AIM;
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
                strike.begin(c, elytra.swapAt() + elytra.g(), true, elytra.firedFirework());
                listener.event("strike rocket=" + elytra.firedFirework() + " stun=" + strike.stunPlanned(), s);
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
        if (res == AirStrike.Result.ESCAPE) {
            strike.takeBounce();
            // 残血弹起：用这段高度逃（鞘翅滑走 / 珍珠）；两种都用不了就转落地保护、不再接着砸（AC-CHAIN-1；出锤反射同样停手，除非不砸就摔死）
            if (escape.begin(c)) {
                listener.event("air escape " + escape.method().name().toLowerCase(Locale.ROOT), s);
                phase = Phase.ESCAPE;
                return escapePhase(r, c, out);
            }
            return recover(c, r, out);
        }
        if (phase == Phase.AIM && (strike.clicks() > 0 || s.target() != null && s.target().inReach)) phase = Phase.STRIKE;
        if (strike.takeBounce()) {
            MaceView m = s.mace;
            // 打中被风爆弹起：回到第 2 段——穿过鞘翅的按 diveRedive.use 切回鞘翅再起飞，其余胸甲续砸（AirStrike 内按 chain.use）。
            // 第一次弹起照 redive（作者 96% 切回）；之后每次跟 AirStrike 的 chain.use 抽签（它放弃就不再起飞），否则对打不死的靶子会无限连砸
            // 砸后续接（AC-BOUNCE-2，作者 10-29「如果风暴弹起来了我会试图做第二次俯冲（可能用烟花也可能不用）」）：
            // 档 0–2 按每兵 diveRedive.use 抽要不要切回鞘翅再俯冲，再俯冲时放不放烟花由 FlightTable 按高度定；
            // 档 3 按几何：照弹起轨迹加空中 WASD 就落得到人（bounceNeedsGlide = false）时不穿鞘翅、直接续砸，落不到才再俯冲
            boolean glideAgain = redive && !(MaceKit.tier(c.habit, "maceSmash") >= 3 && !strike.bounceNeedsGlide(s));
            if (elytraDescent && glideAgain && (redives == 0 || res != AirStrike.Result.GIVE_UP) && m.elytraHotbar >= 0 && m.elytraUsable && ElytraFlight.diveLands(s)) {
                redives++;
                elytra.beginRedive(c, strike.lastHit());
                phase = Phase.LIFT;
                return Status.RUNNING;
            }
            // 档 3 风弹 / 珍珠段的弹起（AC-BOUNCE-1）：靠空中 WASD 落不到任何人身上、有鞘翅：穿鞘翅接砸后连段（ElytraFlight 第二段）
            if (!elytraDescent && MaceKit.tier(c.habit, "glide") >= 2 && MaceKit.tier(c.habit, "armorSwap") >= 2 && m.elytraHotbar >= 0 && m.elytraUsable
                    && !m.wearingElytra && strike.bounceNeedsGlide(s) && ElytraFlight.diveLands(s)) {
                redives++;
                elytraDescent = true;
                listener.event("bounce glide", s);
                elytra.beginRedive(c, strike.lastHit());
                phase = Phase.LIFT;
                return Status.RUNNING;
            }
            phase = Phase.AIM;
        }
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
        return new Skill() {
            public String id() { return l.key; }
            public Set<Purpose> purposes() { return Set.of(l == Lift.WIND_HEIGHT || l == Lift.PEARL ? Purpose.HEIGHT : Purpose.APPROACH); }
            public boolean ready(SkillContext c) { return air.ready(l, c); }
            public double suitability(SkillContext c) { return air.suitability(l, c); }
            public SkillRun start(SkillContext c) { return air.begin(this, l, c); }
            public Status tick(SkillRun r, SkillContext c, IntentSink out) { return air.tick(r, c, out); }
            public Interruptibility interruptibility(SkillRun r) { return air.interruptibility(); }
        };
    }
}
