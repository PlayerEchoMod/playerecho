package io.github.noncontextual.playerecho.brain.skill.escape;

import io.github.noncontextual.playerecho.brain.core.ShotReceipt;
import io.github.noncontextual.playerecho.brain.core.Angles;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.skill.style.NeedValue;
import io.github.noncontextual.playerecho.brain.skill.style.Displacement;
import io.github.noncontextual.playerecho.brain.core.Aim;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.Button;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.UseAtom;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Move;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.skill.Interruptibility;
import io.github.noncontextual.playerecho.brain.core.Purpose;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;

import java.util.Set;
import java.util.function.ToDoubleFunction;
import java.util.function.ToIntFunction;

/** COMPOSE1227 */
public final class WindPearlEscape implements Displacement.Source, GapTechnique.Launch {
    enum Phase { AIM, LAUNCH, RISE, PEARL, COAST }


    private final ToIntFunction<Snapshot> windSlot, pearlSlot;
    private final ToDoubleFunction<Snapshot> height;
    private final java.util.function.BiPredicate<Vec3, Vec3> clear;
    private final double pearlDist;
    private Phase phase;
    private boolean soldier;
    /** 这一次扔向与最近敌方位的夹角（度，照报；0.8.3 起按敌人密度挑，不再固定 110 / 180，AC-PE-4） */
    private double side = 180;
    private Vec3 landedAt, landingAt;
    private final ShotReceipt.Release release = ShotReceipt.PEARL.track();
    private final ShotReceipt.Release wind = ShotReceipt.WIND.track();
    private long started, phaseAt, throwAt, jumpAt;
    /** 诊断 [pearl-aim]：上一捆手上（HOTBAR）的申请被拒的 tick 与 Intent.denyReason */
    private long tickNow, handDeniedAt = Long.MIN_VALUE;
    private String handDenied;
    private boolean thrown, usePearl, useWind, replanned;
    private double yaw, pitch, pitchErr;
    /** 本段扔向抽签用的一个均匀数（start 时在战斗流上抽，同原来抽侧后 / 正背向的那一次）、空方向的挑剔程度 β、转向代价 λ（AC-PE-4，作者 / 协调者 10-31） */
    private double sideU, emptyCare, turnTie;
    /** 本兵的习惯（转向估时读 aim.speed / tier.aim）；进 RISE / PEARL 时按要转的角度定的放弃时限 */
    private HabitView habit;
    private int phaseLimit = Integer.MAX_VALUE;

    /**
     * @param windSlot  风弹的快捷栏格（没有 −1）
     * @param pearlSlot 珍珠的快捷栏格（没有 −1）
     * @param height    脚到下方地面的高度（不知道 NaN）
     */
    public WindPearlEscape(ToIntFunction<Snapshot> windSlot, ToIntFunction<Snapshot> pearlSlot, ToDoubleFunction<Snapshot> height) {
        this(windSlot, pearlSlot, height, null);
    }

    /** @param clear 两点之间没有方块挡着（宿主的射线；null = 不查） */
    public WindPearlEscape(ToIntFunction<Snapshot> windSlot, ToIntFunction<Snapshot> pearlSlot, ToDoubleFunction<Snapshot> height,
                           java.util.function.BiPredicate<Vec3, Vec3> clear) {
        this(windSlot, pearlSlot, height, clear, PearlPlan.DEFAULT_DIST);
    }

    /** @param pearlDist 逃生珍珠想要的落点距离（格，&lt;code&gt;escape.pearlDist&lt;/code&gt; 习惯；4s① 整体拉远） */
    public WindPearlEscape(ToIntFunction<Snapshot> windSlot, ToIntFunction<Snapshot> pearlSlot, ToDoubleFunction<Snapshot> height,
                           java.util.function.BiPredicate<Vec3, Vec3> clear, double pearlDist) {
        this.windSlot = windSlot;
        this.pearlSlot = pearlSlot;
        this.height = height;
        this.clear = clear;
        this.pearlDist = pearlDist;
    }

    /** 士兵用法里珍珠偏向的侧后角度（度，地图 Wemmbu / LettuceK 偏航 + 110°） */
    static final double SIDE = 110;
    /** RISE / PEARL 段原来的固定放弃时限（tick），按转向估时放宽时的下限 */
    static final int RISE_LIMIT = 15, PEARL_LIMIT = 20;

    /** 换成士兵用法：只在被围时风弹起跳、地上扔转到位才扔 */
    public WindPearlEscape soldier() {
        soldier = true;
        return this;
    }

    /** COMPOSE1227 */
    private boolean pearlOnly;

    public WindPearlEscape pearlOnly(boolean on) {
        pearlOnly = on;
        return this;
    }

    /** 珍珠出手那一 tick 的传送计数（没扔出为 −1）：为补给扔完后据此判落地 */
    int teleportsAtThrow() {
        return release.confirmed() && !landed() ? release.priorArrivals() : -1;
    }

    @Override public boolean ownsCarrier(SkillContext c) {
        return pearlAway(c.snap.tick) && !release.landed(c.snap);
    }

    @Override public java.util.Set<Resource> held(java.util.Set<Resource> declared, Snapshot s) {
        if (s == null || phase != Phase.COAST || pearlOnly) return declared;
        if (release.confirmed()) return release.landed(s) ? declared : io.github.noncontextual.playerecho.brain.skill.MaceKit.PEARL_AWAY;
        return thrown && !s.self.onGround && !s.self.inWater ? io.github.noncontextual.playerecho.brain.skill.MaceKit.STEERING : declared;
    }

    /** 珍珠已出手：等冷却确认的那几 tick，或确认后还没传送 */
    boolean pearlAway(long now) {
        return release.confirmed() ? !landed() : release.age(now) <= 3;
    }

    /** 这次计划的扔向偏航（度，单元照报） */
    double plannedYaw() {
        return yaw;
    }

    /** 计划俯仰、计划落点（单元照报，BF1129 #1） */
    double plannedPitch() {
        return pitch;
    }

    Vec3 plannedLanding() {
        return landingAt;
    }

    /** 当前段的放弃时限（tick；单元 / GameTest 照报） */
    int phaseLimit() {
        return phaseLimit;
    }

    /** 这一次扔向与最近敌方位的夹角（度） */
    public double side() {
        return side;
    }

    /** 这一次珍珠已落地（传送） */
    public boolean landed() {
        return landedAt != null;
    }

    /** 这一次用了风弹起跳 */
    public boolean usedWind() {
        return useWind;
    }

    @Override
    public double preference(HabitView h) { return h == null ? 1 : GapTechnique.windShare(h, false); }
    @Override public int tier(HabitView h) {
        return h == null ? 3 : io.github.noncontextual.playerecho.brain.skill.Proficiency.optionTier(h, id());
    }

    @Override
    public String id() {
        return "escape:windPearl";
    }

    @Override
    public Set<Purpose> purposes() {
        return Set.of(Purpose.ESCAPE);
    }

    /** 风弹在快捷栏、不冷却（出手用：执行只认快捷栏） */
    boolean windReady(Snapshot s) {
        return windSlot.applyAsInt(s) >= 0 && s.self.cooldownTicks(ItemIds.WIND) == 0;
    }

    /** 珍珠在快捷栏、不冷却（出手用） */
    boolean pearlReady(Snapshot s) {
        return pearlSlot.applyAsInt(s) >= 0 && s.self.cooldownTicks(ItemIds.PEARL) == 0;
    }

    /**
     * 这一次实际会用到的（UESC1216，按 start 的同一判断，物品在背包主区也算，出手前统一前奏取上来）：风弹能起跳 = 暴露 WIND_EXPOSURE、耗风弹，
     * 珍珠也接得上再耗一颗珍珠；起不了跳就只扔珍珠，同士兵珍珠
     */
    private static final Displacement LIFT = new Displacement(Ballistics.WIND_PREP, Displacement.SAFE_GAP, ItemIds.WIND);
    private static final Displacement BOTH = new Displacement(GapTechnique.WIND_EXPOSURE,
            SoldierPearlEscape.THROW.deltaGap(), ItemIds.WIND, ItemIds.PEARL);

    private static boolean extendsLift(Snapshot s) {
        double delay = LIFT.exposure();
        double benefit = NeedValue.separation(s, delay, LIFT.deltaGap(), BOTH.deltaGap());
        double damage = Ballistics.pearlDamage(s);
        return benefit > NeedValue.cost(s, ItemIds.PEARL)
                + io.github.noncontextual.playerecho.brain.skill.style.ActionEffect.loss(damage, s.self.hp + s.self.absorption);
    }

    @Override
    public Displacement movement(SkillContext c) {
        return proposal(c, pearlOnly);
    }

    Displacement proposal(SkillContext c, boolean only) {
        var s = c.snap;
        boolean wind = !only && s.self.onGround && windHas(s) && s.mace.headroom >= 4;
        if (wind && !(pearlHas(s) && PearlPlan.survivable(s))) return LIFT;
        price(c, wind);
        if (!wind) return flat;
        var best = worth(c, lifted) > worth(c, flat) ? lifted : flat;
        return worth(c, LIFT) > worth(c, best) ? LIFT : best;
    }

    // AIRPEARL1227
    static final int TURN = 4;
    private static final int PRICED = 4, CLEAR_OF_GROUND = 3;
    private Displacement flat, lifted;
    private long pricedAt = Long.MIN_VALUE;
    private boolean pricedLift, pricedGround;

    private void price(SkillContext c, boolean wind) {
        var s = c.snap;
        if (pricedAt != Long.MIN_VALUE && s.tick >= pricedAt && s.tick - pricedAt < PRICED && pricedGround == s.self.onGround && (pricedLift || !wind)) return;
        pricedAt = s.tick;
        pricedGround = s.self.onGround;
        pricedLift = wind;
        double h = height.applyAsDouble(s), floor = Double.isNaN(h) ? Double.NaN : s.self.pos.y() - h, target = Math.max(pearlDist, PearlPlan.PREFERRED_AWAY);
        double vy = s.self.onGround ? 0 : s.self.projectileMotion.y();
        flat = PearlPlan.move(s, 0, vy, TURN, floor, target, clear, s.self.onGround ? null : new Displacement.Motion(s.self.vel, 0, Snapshot.Armor.ZERO, 0), ItemIds.PEARL, null);
        if (flat == null) flat = SoldierPearlEscape.THROW;
        if (!wind) return;
        double up = 0, rising = Ballistics.WIND_VY;
        int climb = 0;
        var motion = new Displacement.Motion(new Vec3(0, rising, 0), LIFT.exposure(), Snapshot.Armor.ZERO, 0);
        for (; climb < TURN || up < CLEAR_OF_GROUND; climb++) {
            up += rising;
            rising = Ballistics.nextFallVy(rising);
        }
        lifted = PearlPlan.move(s, up, rising, LIFT.exposure() + climb, floor, target, clear, motion, ItemIds.WIND, ItemIds.PEARL);
        if (lifted == null) lifted = BOTH;
    }

    private static double worth(SkillContext c, Displacement d) {
        double kept = c.snap.need == io.github.noncontextual.playerecho.brain.core.Need.HEAL ? 0 : d.chance() * NeedValue.separation(c.snap, d.exposure(), 0, d.deltaGap());
        return d.value(c, c.snap.need) + kept;
    }

    boolean windHas(Snapshot s) {
        return (windSlot.applyAsInt(s) >= 0 || s.inv.where(ItemIds.WIND).pack()) && s.self.cooldownTicks(ItemIds.WIND) == 0;
    }

    /** 可行性：珍珠在身上任何地方、不冷却 */
    boolean pearlHas(Snapshot s) {
        return (pearlSlot.applyAsInt(s) >= 0 || s.inv.where(ItemIds.PEARL).pack()) && s.self.cooldownTicks(ItemIds.PEARL) == 0;
    }

    @Override
    public String moveItem(SkillContext c) {
        return missing(c.snap, movement(c));
    }

    String missing(Snapshot s, Displacement plan) {
        if (ItemIds.WIND.equals(plan.item()) && windSlot.applyAsInt(s) < 0 && s.inv.where(ItemIds.WIND).pack()) return ItemIds.WIND;
        if ((ItemIds.PEARL.equals(plan.item()) || ItemIds.PEARL.equals(plan.extra()))
                && pearlSlot.applyAsInt(s) < 0 && s.inv.where(ItemIds.PEARL).pack()) return ItemIds.PEARL;
        return null;
    }

    /** 被围：外圈内看得见的敌人 ≥ 2 个、内圈内 ≥ 1 个，或正在被连击（对手的命中，摔落等不算）；内 / 外圈是每兵数值习惯 surround（中心 4 / 6 格，Q5） */
    public static boolean surrounded(Snapshot s, HabitView h) {
        double inner = h.need("surround.inner"), outer = h.need("surround.outer");
        int near = 0;
        boolean close = false;
        for (var e : s.visibleEnemies()) {
            if (e.dist <= outer) near++;
            if (e.dist <= inner) close = true;
        }
        if (near >= 2 && close) return true;
        if (s.self.hitsInRow < 2) return false;
        // 连击时允许按记忆避险，记忆不参与可见人数统计。
        if (close) return true;
        for (var e : s.targets) if (e.remembered && e.dist <= inner) return true;
        for (var e : s.mace.others) if (e.remembered && e.dist <= inner) return true;
        return false;
    }

    @Override
    public boolean ready(SkillContext c) {
        Snapshot s = c.snap;
        if (!s.self.onGround || s.self.usingItem) return false;
        boolean pearl = pearlHas(s) && PearlPlan.survivable(s), wind = windHas(s) && s.mace.headroom >= 4;
        return (pearl || wind) && surrounded(s, c.habit);
    }

    /** 有可用敌人时 1、没有时 0 */
    @Override
    public double suitability(SkillContext c) {
        // 适合度只当门（param_layers §4.1）：档位在 EngageSlot.escapePick 的最高档筛选里比
        return c.target() == null ? 0 : 1;
    }

    @Override
    public SkillRun start(SkillContext c) {
        Snapshot s = c.snap;
        var plan = movement(c);
        useWind = ItemIds.WIND.equals(plan.item()) && windReady(s);
        usePearl = (ItemIds.PEARL.equals(plan.item()) || ItemIds.PEARL.equals(plan.extra())) && pearlReady(s) && PearlPlan.survivable(s);
        landedAt = landingAt = null;
        sideU = c.rng.nextDouble();
        side = 180;
        habit = c.habit;
        emptyCare = Math.max(0, c.habit.required("escape.emptyCare"))
                * io.github.noncontextual.playerecho.brain.skill.TierLerp.num(tierAnchors(c.habit), io.github.noncontextual.playerecho.brain.skill.Proficiency.tierX(c.habit, "pearlThrow"));
        turnTie = Math.max(0, c.habit.required("escape.turnTie"));
        phaseLimit = Integer.MAX_VALUE;
        pitchErr = Math.abs(c.rng.nextGaussian()) * (io.github.noncontextual.playerecho.brain.skill.MaceKit.tier(c.habit, "windThrow") >= 3 ? 0 : 2);
        started = s.tick;
        thrown = false;
        release.reset();
        wind.reset();
        throwAt = jumpAt = Long.MAX_VALUE;
        enter(useWind ? Phase.AIM : Phase.PEARL, s);
        if (!useWind && usePearl) {
            planPearl(s);
            limitFor(s, PEARL_LIMIT);
        }
        return new SkillRun(this, Purpose.ESCAPE, Band.ESCAPE, c.regOrder, s.tick, s.situation);
    }

    private void enter(Phase p, Snapshot s) {
        phase = p;
        if (p == Phase.PEARL) replanned = false;
        phaseAt = s.tick;
    }

    /** escape.emptyCareTier.0..3：挑空方向的挑剔程度随 pearlThrow 档的倍数（档 3 稳定挑最空的，低档更随意） */
    private static double[] tierAnchors(HabitView h) {
        double[] a = new double[4];
        for (int i = 0; i < 4; i++) a[i] = h.num("escape.emptyCareTier." + i, 1);
        return a;
    }

    /**
     * 本兵转 angle 度要几 tick：AimModel 的主运动时长 aim.speed × (a + b · log₂(1 + angle / w))（a、b 取本兵 tier.aim 的档表插值，w、throwDeg 取 aim.json base），
     * 与 BotUnit.aimModel 同一套参数；没有内容注册表（单元夹具）时 NaN
     */
    static double turnTicks(HabitView h, double angle) {
        io.github.noncontextual.playerecho.brain.data.ContentRegistry reg;
        try {
            reg = io.github.noncontextual.playerecho.brain.data.ContentRegistry.get();
        } catch (RuntimeException e) {
            return Double.NaN;
        }
        if (reg == null || reg.skill("aim") == null) return Double.NaN;
        var d = reg.skill("aim");
        var t = io.github.noncontextual.playerecho.brain.skill.TierLerp.at(q -> d.tier(String.valueOf(q)), h.required("tier.aim"));
        var b = d.json.getAsJsonObject("base");
        if (t == null || b == null) return Double.NaN;
        if (angle <= b.get("throwDeg").getAsDouble() || io.github.noncontextual.playerecho.brain.data.Perfect.on(h)) return 1;
        return h.required("aim.speed") * (t.need("a") + t.need("b") * Math.log(1 + angle / b.get("w").getAsDouble()) / Math.log(2));
    }

    /**
     * 进 RISE / PEARL 时的放弃时限（AC-PE-4，协调者 10-31）：转到扔向要的角度 ÷ 本兵转速（turnTicks）+ escape.turnMargin，
     * 不低于原来的固定时限 base（RISE 15 / PEARL 20），不高于 escape.turnWaitCap，免得卡住
     */
    private void limitFor(Snapshot s, int base) {
        double need = habit == null ? Double.NaN : turnTicks(habit, aimError(s, yaw, pitch));
        double margin = habit == null ? 0 : habit.required("escape.turnMargin"), cap = habit == null ? base : habit.num("escape.turnWaitCap", base);
        phaseLimit = Double.isNaN(need) ? base : (int) Math.max(base, Math.min(cap, Math.ceil(need + margin)));
    }

    @Override
    public Interruptibility interruptibility(SkillRun r) {
        return phase == Phase.AIM ? Interruptibility.ANY : Interruptibility.NEVER;
    }

    public String phase() {
        return phase == null ? "-" : phase.name().toLowerCase();
    }

    /** 风弹已经扔到脚下，人还没离地 */
    @Override public boolean launched() {
        return phase == Phase.LAUNCH && thrown;
    }

    @Override public boolean launching() {
        return phase == Phase.AIM || phase == Phase.LAUNCH;
    }

    /** 调试：本段的时间点（相对 now） */
    public String debugState(long now) {
        return phase() + " pearlAt=" + release.age(now) + " thrown=" + release.confirmed() + " landed=" + landed();
    }

    /** COMPOSE1227 */
    private void planPearl(Snapshot s) {
        landingAt = null;
        double h = height.applyAsDouble(s);
        double gy = Double.isNaN(h) ? Double.NaN : s.self.pos.y() - h;
        // 按出手时同一个距离下限选落点，条件允许时多留一格。
        double target = Math.max(pearlDist, PearlPlan.PREFERRED_AWAY);
        PearlPlan.Pick pick = emptiest(s, gy, target);
        if (pick == null) {
            usePearl = false;
            return;
        }
        yaw = pick.yaw();
        pitch = pick.pitch() + pitchErr * 0.5;
        landingAt = pick.landing();
    }

    /** 敌人密度的方位窗（度，扔向两侧各这么多）与距离衰减（格）：方向上每名敌人记 1 / (1 + 距离 / DENSITY_FALLOFF)（AI 助手代定） */
    static final double DENSITY_HALF = 45, DENSITY_FALLOFF = 8;

    /** 扔向 yaw 两侧 DENSITY_HALF 度内看得见的敌人密度 */
    static double density(Snapshot s, double yaw) {
        double sum = 0;
        for (Snapshot.EnemyView e : PearlPlan.knownEnemies(s)) {
            double dx = e.pos.x() - s.self.pos.x(), dz = e.pos.z() - s.self.pos.z(), d = Math.hypot(dx, dz);
            if (d < 1e-6) {
                sum += 1;
                continue;
            }
            double bearing = Ballistics.yawTo(dx, dz);
            if (Math.abs(Angles.wrapWithOffset(bearing - yaw)) <= DENSITY_HALF) sum += 1 / (1 + d / DENSITY_FALLOFF);
        }
        return sum;
    }

    /**
     * 挑扔向（AC-PE-4；作者 10-31「扔珍珠哪个角度都可以其实，找少人的地方扔就行」，协调者 10-31）：每 20° 一个扔向、各自挑落点安全的扔法
     * （PearlPlan.bestPerYaw，落点离敌 ≥ PearlPlan.PREFERRED_AWAY，一个都没有再退到 PearlPlan.RELEASE_AWAY）；可用扔向的权重 = exp(−β · 该方向敌人密度 − λ · 要转的角度 / 90)，
     * β = 本兵 escape.emptyCare × 档倍数（档 3 稳定挑最空的方向，低档更随意），λ = escape.turnTie 只在几个方向差不多空时起作用（不为一样空的方向转 180°）；
     * 用本段 start 时抽的均匀数反查（不另耗随机数）。没有可用扔向返回 null
     */
    private PearlPlan.Pick emptiest(Snapshot s, double gy, double target) {
        PearlPlan.Pick[] picks = PearlPlan.perYaw(s, gy, PearlPlan.PREFERRED_AWAY, PearlPlan.RELEASE_AWAY, target, clear);
        double[] w = new double[picks.length];
        double sum = 0;
        for (int i = 0; i < picks.length; i++) {
            PearlPlan.Pick p = picks[i];
            if (p == null) continue;
            double turn = Math.hypot(Math.abs(Angles.wrapWithOffset(s.self.yaw - p.yaw())), p.pitch() - s.self.pitch);
            sum += w[i] = Math.exp(-emptyCare * density(s, p.yaw()) - turnTie * turn / 90);
        }
        if (sum <= 0) return null;
        double r = sideU * sum;
        int k = -1;
        for (int i = 0; i < picks.length; i++) {
            if (w[i] <= 0) continue;
            k = i;
            if ((r -= w[i]) < 0) break;
        }
        Snapshot.EnemyView near = nearest(s);
        if (near != null) {
            double toward = Ballistics.yawTo(near.pos.x() - s.self.pos.x(), near.pos.z() - s.self.pos.z());
            side = Math.round(Math.abs(Angles.wrapWithOffset(picks[k].yaw() - toward)));
        }
        return picks[k];
    }

    /**
     * PEARL 段每 tick：朝向不变，按记下的落点、此刻的离地高度与竖直速度重解俯仰（AC-P2-51：转头那几 tick 人过了顶点往下落，
     * 进段时解的俯仰会落近）；解不出就沿用
     */
    private void repitch(Snapshot s) {
        if (landingAt == null) return;
        double h = height.applyAsDouble(s);
        if (Double.isNaN(h)) return;
        double d = Math.hypot(landingAt.x() - s.self.pos.x(), landingAt.z() - s.self.pos.z());
        double dy = landingAt.y() - (s.self.pos.y() + Ballistics.EYE - Ballistics.PEARL_EYE_DROP);
        double p = Ballistics.pearlPitch(d, dy, 0, s.self.onGround ? 0 : s.self.projectileMotion.y());
        if (!Double.isNaN(p)) pitch = p + pitchErr * 0.5;
    }

    private static void look(SkillRun r, IntentSink out, Snapshot s, double yaw, double pitch, double tol) {
        Vec3 at = s.self.eye.add(Ballistics.direction(yaw, Math.max(-89.5, Math.min(89.5, pitch))).scale(8));
        out.submit(Intent.of(r).put(Channel.LOOK, Aim.track(at, tol)));
    }

    private static void keys(SkillRun r, IntentSink out, int forward, boolean jump) {
        Intent it = Intent.of(r).put(Channel.MOVE_PLANAR, new Move(forward, 0)).put(Channel.JUMP, jump).put(Channel.SPRINT, false).put(Channel.SNEAK, false);
        // 风弹起跳是计划内的飞行段（end_campaign §2.0）：输入层的推演没有风弹的推力
        if (jump) it.plan(io.github.noncontextual.playerecho.brain.core.MoveGuard.Plan.flight("windPearlEscape"));
        out.submit(it);
    }

    private static boolean handReady(SkillRun r, IntentSink out, Snapshot s) {
        if (!s.handsFree()) return false;
        if (!s.self.usingItem) return true;
        out.submit(UseAtom.release(r));
        return false;
    }

    private static double aimError(Snapshot s, double yaw, double pitch) {
        double dy = Angles.wrapWithOffset(s.self.yaw - yaw), dp = s.self.pitch - pitch;
        return Math.hypot(dy * Math.cos(Math.toRadians(s.self.pitch)), dp);
    }

    @Override
    public Status tick(SkillRun r, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        long now = s.tick;
        tickNow = now;
        if (now - started > 200) return Status.FAILURE;
        switch (phase) {
            case AIM -> {
                double y = s.self.yaw, p = 89.5 - pitchErr;
                look(r, out, s, y, p, 3);
                keys(r, out, 0, false);
                // 没低头到 AIR_WIND_PITCH 不扔（4y：原来 6 tick 到了就扔，转头慢、或挨了一下被打离地面时风弹斜着出去）；15 tick 还没到位就不扔了
                if (now - phaseAt > 15) return release(s);
                // 被击退弹离地面时不扔（AC-T3-2）：起跳键按在空中无效，只剩风弹的推力（峰约 6 格，扔在半空更低）；落地再扔
                boolean grounded = s.self.onGround || s.self.inWater;
                if (grounded && (aimError(s, y, p) < 5 || now - phaseAt > 6 && s.self.pitch >= io.github.noncontextual.playerecho.brain.skill.MaceKit.AIR_WIND_PITCH)) {
                    enter(Phase.LAUNCH, s);
                }
                return Status.RUNNING;
            }
            case LAUNCH -> {
                look(r, out, s, s.self.yaw, 89.5 - pitchErr, 3);
                if (throwAt == Long.MAX_VALUE) {
                    if (now - phaseAt > 15 || !windReady(s)) return usePearl ? toPearl(s) : release(s);
                    if ((s.self.onGround || s.self.inWater) && handReady(r, out, s)) {
                        out.submit(wind.submit(s, UseAtom.click(r).select(windSlot.applyAsInt(s))));
                        throwAt = now;
                        jumpAt = now + Ballistics.WIND_JUMP_DELAY;
                    }
                } else if (wind.observe(s)) thrown = true;
                else if (!wind.pending()) throwAt = jumpAt = Long.MAX_VALUE;
                keys(r, out, 0, now == jumpAt);
                if (thrown && !s.self.onGround && s.self.vel.y() > 0.1) {
                    enter(Phase.RISE, s);
                    usePearl = pearlReady(s) && PearlPlan.survivable(s) && extendsLift(s);
                    if (usePearl) planPearl(s);
                    limitFor(s, RISE_LIMIT);
                }
                if (now - phaseAt > 15) return usePearl ? toPearl(s) : release(s);
                return Status.RUNNING;
            }
            case RISE -> {
                keys(r, out, 0, false);
                if (!usePearl || !pearlReady(s) || now - phaseAt > phaseLimit) return release(s);
                if (!handReady(r, out, s)) return Status.RUNNING;
                double h = height.applyAsDouble(s);
                look(r, out, s, yaw, pitch, 2);
                out.submit(UseAtom.release(r).select(pearlSlot.applyAsInt(s)).subPriority(-1));
                boolean high = !Double.isNaN(h) && h >= 3 || s.self.vel.y() <= 0.1;
                if (high && (aimError(s, yaw, pitch) < 6 || aimError(s, yaw, pitch) < 30 && safeNow(s))) return toPearl(s);
                return Status.RUNNING;
            }
            case PEARL -> {
                if (release.observe(s)) return release(s);
                if (!usePearl || now - phaseAt > phaseLimit) return release(s);
                if (!pearlReady(s)) return release.pending() && release.age(now) <= 3 ? Status.RUNNING : release(s);
                if (!handReady(r, out, s)) return Status.RUNNING;
                repitch(s);
                // 只在转到位、或按此刻朝向扔出去也落得够远时扔（扔歪了落在人堆里比不扔更糟）；扔的那一 tick 视角停住，落点就是算的那个
                // 士兵用法站在地上扔（不赶时间）：只在转到位时扔，不按"此刻朝向也够远（≥ 9 格）"提前扔（整套里提前扔的落点 9–11 格，AC-PE-2）
                // 转到位也要按此刻朝向与速度（含击退）复核真落点（AC-S32-PEARL：瞄差 < 6° 时没复核，屋里贴墙的落点偏几度就打到墙高处、传送进墙 / 天花板）
                double error = aimError(s, yaw, pitch);
                boolean ready = release.age(now) > 3;
                boolean landsOk = error < 30 && safeNow(s);
                if (ready && error < 6 && !landsOk) {
                    // 唯一一次重选也已瞄准却受阻，交回进食，不再空拿到超时。
                    if (replanned) return release(s);
                    replanned = true;
                    planPearl(s);
                    if (!usePearl) return release(s);
                }
                boolean safe = (!soldier || useWind) && error >= 6 && landsOk;
                boolean throwNow = ready && landsOk && (error < 6 || safe);
                // start 时判过的血量到出手时可能已经掉了（挨打、前一颗珍珠落地；自对战 12-02 b1_flat 兵 0.99 血出手、落地摔死）：出手这一 tick 再判，扛不住就不扔
                if (throwNow && !PearlPlan.survivable(s)) {
                    usePearl = false;
                    return release(s);
                }
                if (io.github.noncontextual.playerecho.brain.core.DebugCat.PEARL.on)
                    io.github.noncontextual.playerecho.brain.core.ModLog.LOG.info(String.format(java.util.Locale.ROOT,
                            "[pearl-aim] t%d pos=%.2f,%.2f,%.2f err=%.1f ready=%s landsOk=%s throw=%s handDenied=%s",
                            now, s.self.pos.x(), s.self.pos.y(), s.self.pos.z(), error, ready, landsOk, throwNow, handDeniedAt == now - 1 ? handDenied : "-"));
                keys(r, out, 0, false);
                if (soldier) out.submit(UseAtom.release(r).select(pearlSlot.applyAsInt(s)).subPriority(-1));
                if (throwNow) look(r, out, s, s.self.yaw, s.self.pitch, 0.5);
                else look(r, out, s, yaw, pitch, 2);
                if (throwNow) {
                    out.submit(release.submit(s, UseAtom.click(r).select(pearlSlot.applyAsInt(s))));
                    if (io.github.noncontextual.playerecho.brain.core.DebugCat.PEARL.on) planLog(s, landsOk, safe); // BF1129 #1
                }
                return Status.RUNNING;
            }
            case COAST -> {
                if (pearlOnly) return release.confirmed() ? Status.SUCCESS : Status.FAILURE;
                if (release.confirmed() && release.landed(s)) {
                    landedAt = s.self.pos;
                    return Status.SUCCESS;
                }
                if (now - phaseAt > 80) return Status.FAILURE;
                if (release.confirmed() || thrown && !s.self.onGround && !s.self.inWater) return Status.RUNNING;
                return thrown ? Status.SUCCESS : Status.FAILURE;
            }
        }
        return Status.RUNNING;
    }

    /** 知道位置的敌人里最近的（目标 + 其他看得见的） */
    static Snapshot.EnemyView nearest(Snapshot s) {
        Snapshot.EnemyView best = null;
        for (Snapshot.EnemyView e : PearlPlan.knownEnemies(s)) if (best == null || e.dist < best.dist) best = e;
        return best;
    }

    @Override
    public void denied(SkillRun r, Intent i) {
        Displacement.Source.super.denied(r, i);
        // 出手那 tick 的占位松右键（sub −1）输给同 tick 的 CLICK 是预期，不算手被拒；同 tick 先被拒的那捆（CLICK）的原因为准
        if (i.has(Channel.HOTBAR) && handDeniedAt != tickNow && !(release.age(tickNow) == 0 && i.get(Channel.MOUSE_R) == Button.RELEASE)) {
            handDenied = i.denyReason;
            handDeniedAt = tickNow;
        }
        // 扔珍珠的 CLICK 当场被拒：没出手，撤掉待确认，下一 tick 可以再扔
        if (i.get(Channel.MOUSE_R) == Button.CLICK) {
            if (release.age(tickNow) == 0) release.reset();
            if (throwAt == tickNow) throwAt = jumpAt = Long.MAX_VALUE;
        }
    }

    /** 诊断 [pearl-plan]（DebugCat.PEARL）：出手这一 tick 的快照朝向 / 速度、计划落点与按此刻朝向的模拟（宿主 [pearl-release] 按 tick 与位置对上） */
    private void planLog(Snapshot s, boolean landsOk, boolean early) {
        double h = height.applyAsDouble(s);
        io.github.noncontextual.playerecho.brain.core.ModLog.LOG.info(String.format(java.util.Locale.ROOT,
                "[pearl-plan] t%d pos=%.2f,%.2f,%.2f eye=%.2f,%.2f,%.2f vel=%.3f,%.3f,%.3f ground=%s yaw=%.1f pitch=%.1f want=%.1f/%.1f err=%.1f landsOk=%s early=%s wind=%s plan=%s %s",
                s.tick, s.self.pos.x(), s.self.pos.y(), s.self.pos.z(), s.self.eye.x(), s.self.eye.y(), s.self.eye.z(), s.self.projectileMotion.x(), s.self.projectileMotion.y(), s.self.projectileMotion.z(),
                s.self.onGround, s.self.yaw, s.self.pitch, yaw, pitch, aimError(s, yaw, pitch), landsOk, early, useWind,
                landingAt == null ? "-" : String.format(java.util.Locale.ROOT, "%.2f,%.2f,%.2f", landingAt.x(), landingAt.y(), landingAt.z()),
                PearlPlan.explainNow(s, Double.isNaN(h) ? Double.NaN : s.self.pos.y() - h, clear)));
    }

    /** 按此刻朝向扔，落点也离敌人 ≥ PearlPlan.RELEASE_AWAY（转头没到位也行） */
    private boolean safeNow(Snapshot s) {
        double h = height.applyAsDouble(s);
        return PearlPlan.safeNow(s, Double.isNaN(h) ? Double.NaN : s.self.pos.y() - h, PearlPlan.RELEASE_AWAY, clear);
    }

    private Status toPearl(Snapshot s) {
        enter(Phase.PEARL, s);
        // 转向会让敌人短暂离开视野。保留起跳时选好的落点，出手前仍按当前轨迹复核。
        if (usePearl && (landingAt == null || !s.visibleEnemies().isEmpty())) planPearl(s);
        limitFor(s, PEARL_LIMIT);
        return Status.RUNNING;
    }

    private Status release(Snapshot s) {
        enter(Phase.COAST, s);
        return Status.RUNNING;
    }
}
