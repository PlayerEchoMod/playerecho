package io.github.noncontextual.playerecho.brain.skill.escape;

import io.github.noncontextual.playerecho.brain.core.Angles;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Aim;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.Button;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.HotbarSlot;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Move;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.skill.Interruptibility;
import io.github.noncontextual.playerecho.brain.core.Purpose;
import io.github.noncontextual.playerecho.brain.skill.Skill;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;

import java.util.Set;
import java.util.function.ToDoubleFunction;
import java.util.function.ToIntFunction;

/**
 * 被围残血的逃生连招（docs/MACE.md §4.9，作者 10-27：「风弹竖直跳 3 格以上 → 空中背向敌群扔珍珠 → 扔完就开吃，顶着伤害吃」；
 * LettuceK / Wemmbu 的逃生是朝对手侧后约 110° 扔珍珠、面朝对手退着吃）。放在 escape 包、物品格与离地高度由宿主给：锤兵现在挂，
 * 士兵有风弹和珍珠时（TODO 4g）照样能挂。
 * <ol>
 * <li>低头（AimModel 带视觉修正）选风弹，T 扔、T+2 起跳；没有风弹就站在地上直接扔珍珠。</li>
 * <li>离地 ≥ 3 格（或开始下落）时，朝"离可见敌人重心的方向偏 ±70°"（= 面对敌群转 110°）、按 Ballistics.pearlPitch 解出落在
 *     escape.pearlDist 格外的俯仰，转过去右键珍珠。</li>
 * <li>珍珠出手的下一 tick 起选金苹果按住右键吃：空中、传送、挨打都不松（原版受伤不打断用物品），落地后面朝敌人按 S 退。
 *     只在吃完、物品没了或超时才停；图腾的换手由常驻的 TotemSwap（REFLEX）照旧抢。</li>
 * <li>没有珍珠：风弹跳之后照样吃、落地后退着吃。珍珠落地摔伤约 1 点（kit 保护），血量扛不住时不扔珍珠。</li>
 * </ol>
 */
public final class WindPearlEscape implements Skill {
    enum Phase { AIM, LAUNCH, RISE, PEARL, EAT }


    private final ToIntFunction<Snapshot> windSlot, pearlSlot;
    private final ToDoubleFunction<Snapshot> height;
    private final java.util.function.BiPredicate<Vec3, Vec3> clear;
    private final double pearlDist;
    private Phase phase;
    /** 士兵用法（TODO 4g，AC-PE-1）：只在被围时风弹起跳、珍珠偏向侧后 110°、珍珠落地后才吃、吃时按抽中的方式后退或横移 */
    private boolean soldier;
    private int eatMove;
    /** 这一次扔向与最近敌方位的夹角（度，照报；0.8.3 起按敌人密度挑，不再固定 110 / 180，AC-PE-4） */
    private double side = 180;
    /** 出手后几 tick 切金苹果、再几 tick 按住开吃（AC-PE-6）；第二颗珍珠（第一颗落点离最近敌 &lt; 10 格时补，作者 2 / 2） */
    private int eatSwap = 6, eatGap = 2;
    private boolean allowSecond, wantSecond;
    private Vec3 landedAt, landingAt;
    /** 出手那 tick 的 Self.pearlTeleports（-1 = 这颗已判过落点）；BF1129 #1 */
    private int teleportsAtThrow = -1;
    private long started, phaseAt, throwAt, jumpAt, pearlAt = Long.MIN_VALUE / 2, eatAt;
    /** 诊断 [pearl-aim]：上一捆手上（HOTBAR）的申请被拒的 tick 与 Intent.denyReason */
    private long tickNow, handDeniedAt = Long.MIN_VALUE;
    private String handDenied;
    private boolean thrown, pearlThrown, usePearl, useWind, eating, replanned;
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

    /** 落地后吃时的移动（AC-PE-6）：0 = 背对最近敌按 W 慢走，1 = 原地站 */
    public static final int EAT_WALK = 0, EAT_STAND = 1;
    /** 士兵用法里珍珠偏向的侧后角度（度，地图 Wemmbu / LettuceK 偏航 + 110°） */
    static final double SIDE = 110;
    /** RISE / PEARL 段原来的固定放弃时限（tick），按转向估时放宽时的下限 */
    static final int RISE_LIMIT = 15, PEARL_LIMIT = 20;

    /** 换成士兵用法：只在被围时风弹起跳、地上扔转到位才扔 */
    public WindPearlEscape soldier() {
        soldier = true;
        return this;
    }

    /** 只扔珍珠拉开、不风弹不吃（防连击，pvp_skills_0806.md §4）：调用方在每次 start 前置；珍珠扔出即 SUCCESS，没扔出 FAILURE */
    private boolean pearlOnly;

    public WindPearlEscape pearlOnly(boolean on) {
        pearlOnly = on;
        return this;
    }

    /** 珍珠出手那一 tick 的传送计数（没扔出为 −1）：为补给扔完后据此判落地 */
    int teleportsAtThrow() {
        return teleportsAtThrow;
    }

    /** 出手后边飞边吃：在吃金苹果 */
    boolean eatingApple() {
        return eating;
    }

    /** 珍珠已出手：等冷却确认的那几 tick，或确认后还没传送 */
    boolean pearlAway(long now) {
        return pearlThrown ? teleportsAtThrow >= 0 : now - pearlAt <= 3;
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

    /** 这一次抽中的落地后移动（EAT_WALK / EAT_STAND） */
    public int eatMove() {
        return eatMove;
    }

    /** 这一次珍珠已落地（传送） */
    public boolean landed() {
        return landedAt != null;
    }

    /** 这一次用了风弹起跳 */
    public boolean usedWind() {
        return useWind;
    }

    /** 真落点离计划落点超过这么远算落错（BF1129 #1；口径见 docs/waves/BF1129.md） */
    static final double LAND_OFF = 8;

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
    io.github.noncontextual.playerecho.brain.skill.style.Displacement displacement(Snapshot s) {
        if (pearlOnly || !s.self.onGround || !windHas(s) || s.mace.headroom < 4) return SoldierPearlEscape.THROW;
        return new io.github.noncontextual.playerecho.brain.skill.style.Displacement(GapTechnique.WIND_EXPOSURE,
                io.github.noncontextual.playerecho.brain.skill.style.Displacement.SAFE_GAP, ItemIds.WIND, pearlHas(s) && PearlPlan.survivable(s) ? ItemIds.PEARL : null);
    }

    /** 可行性（hotbar_v2 §1）：风弹在身上任何地方（快捷栏，或只在背包主区、出手前由统一前奏取上来）、不冷却 */
    boolean windHas(Snapshot s) {
        return (windSlot.applyAsInt(s) >= 0 || s.inv.where(ItemIds.WIND).pack()) && s.self.cooldownTicks(ItemIds.WIND) == 0;
    }

    /** 可行性：珍珠在身上任何地方、不冷却 */
    boolean pearlHas(Snapshot s) {
        return (pearlSlot.applyAsInt(s) >= 0 || s.inv.where(ItemIds.PEARL).pack()) && s.self.cooldownTicks(ItemIds.PEARL) == 0;
    }

    /**
     * 招式物品（hotbar_v2 §2）：珍珠只在背包主区 → 先取珍珠；再是风弹（在背包主区、这一次可能用到）。开始前由统一前奏两样都取上来，
     * 开始时 useWind / usePearl 照旧按快捷栏判
     */
    @Override
    public String moveItem(SkillContext c) {
        Snapshot s = c.snap;
        if (pearlSlot.applyAsInt(s) < 0 && s.inv.where(ItemIds.PEARL).pack()) return ItemIds.PEARL;
        if (!pearlOnly && windSlot.applyAsInt(s) < 0 && s.inv.where(ItemIds.WIND).pack()) return ItemIds.WIND;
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
        if (!s.self.onGround || s.self.usingItem || !s.inv.has(ItemIds.HEAL)) return false;
        boolean pearl = pearlHas(s) && PearlPlan.survivable(s), wind = windHas(s);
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
        useWind = !pearlOnly && s.self.onGround && windReady(s) && s.mace.headroom >= 4 && (!soldier || surrounded(s, c.habit));
        usePearl = pearlReady(s) && PearlPlan.survivable(s);
        landedAt = landingAt = null;
        // AC-PE-6（作者 10-29 录像）：扔向正背向为主、侧后 110° 为次；出手后 eatSwap tick 切苹果、再 eatGap tick 开吃；落地后背对敌人走或原地站
        // 扔向（AC-PE-4，作者 10-31「找少人的地方扔就行」）：这一次的均匀数照旧在战斗流上抽一次，扔向在 planPearl 里按方向上的敌人密度（转向代价只破平手）加权后用它反查
        sideU = c.rng.nextDouble();
        side = 180;
        habit = c.habit;
        emptyCare = Math.max(0, c.habit.required("escape.emptyCare"))
                * io.github.noncontextual.playerecho.brain.skill.TierLerp.num(tierAnchors(c.habit), io.github.noncontextual.playerecho.brain.skill.Proficiency.tierX(c.habit, "pearlThrow"));
        turnTie = Math.max(0, c.habit.required("escape.turnTie"));
        phaseLimit = Integer.MAX_VALUE;
        double walk = Math.max(0, Math.min(1, c.habit.num("escape.walkAway", 0.8)));
        eatMove = Math.max(0, io.github.noncontextual.playerecho.brain.core.WeightedChoice.pick(new double[]{walk, 1 - walk}, new boolean[]{true, true}, c.rng));
        eatSwap = (int) Math.round(habitDraw(c, "escape.eatSwap", 6));
        eatGap = (int) Math.round(habitDraw(c, "escape.eatGap", 2));
        allowSecond = true;
        wantSecond = false;
        // 档 3 完美体低头的手抖 = 0（AC-T3-2）；照样抽一次，随机数流不变
        pitchErr = Math.abs(c.rng.nextGaussian()) * (io.github.noncontextual.playerecho.brain.skill.MaceKit.tier(c.habit, "windThrow") >= 3 ? 0 : 2);
        started = s.tick;
        thrown = pearlThrown = eating = false;
        teleportsAtThrow = -1;
        throwAt = jumpAt = Long.MAX_VALUE;
        pearlAt = Long.MIN_VALUE / 2;
        enter(useWind ? Phase.AIM : Phase.PEARL, s);
        if (!useWind) {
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
    boolean launched() {
        return phase == Phase.LAUNCH && thrown;
    }

    boolean launching() {
        return phase == Phase.AIM || phase == Phase.LAUNCH;
    }

    /** 调试：本段的时间点（相对 now） */
    public String debugState(long now) {
        return phase() + " pearlAt=" + (now - pearlAt) + " thrown=" + pearlThrown + " eatAt=" + (now - eatAt) + " eating=" + eating + " swap=" + eatSwap + " gap=" + eatGap;
    }

    /**
     * 珍珠扔法（PearlPlan）：按看得见的敌人挑落点最远、且最近的敌人 ≥ PearlPlan.RELEASE_AWAY 格的方向；没有这样的方向就不扔珍珠（只风弹跳 + 吃），
     * 不往人堆里扔（10-27 录像 Z：扔完 60 tick 还在 2.4 格内）。俯仰加本兵的手抖
     */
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
        for (Snapshot.EnemyView e : PearlPlan.visibleEnemies(s)) {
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
        PearlPlan.Pick[] picks = PearlPlan.bestPerYaw(s, gy, PearlPlan.PREFERRED_AWAY, target, clear);
        boolean any = false;
        for (PearlPlan.Pick p : picks) any |= p != null;
        if (!any) picks = PearlPlan.bestPerYaw(s, gy, PearlPlan.RELEASE_AWAY, target, clear);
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

    private static void use(SkillRun r, IntentSink out, int slot) {
        out.submit(Intent.of(r).put(Channel.HOTBAR, new HotbarSlot(slot)).put(Channel.MOUSE_R, Button.CLICK));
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
                if (now - phaseAt > 15) return toEat(s);
                // 被击退弹离地面时不扔（AC-T3-2）：起跳键按在空中无效，只剩风弹的推力（峰约 6 格，扔在半空更低）；落地再扔
                boolean grounded = s.self.onGround || s.self.inWater;
                if (grounded && (aimError(s, y, p) < 5 || now - phaseAt > 6 && s.self.pitch >= io.github.noncontextual.playerecho.brain.skill.MaceKit.AIR_WIND_PITCH)) {
                    throwAt = now + 1;
                    jumpAt = now + 1 + Ballistics.WIND_JUMP_DELAY;
                    enter(Phase.LAUNCH, s);
                }
                return Status.RUNNING;
            }
            case LAUNCH -> {
                look(r, out, s, s.self.yaw, 89.5 - pitchErr, 3);
                if (!thrown && now > throwAt && (s.self.itemCooldowns.containsKey(ItemIds.WIND) || ItemIds.WIND.equals(s.report.consumed))) thrown = true;
                // 扔之前又被打离地面：扔和起跳一起顺延到落地（AC-T3-2）
                if (!thrown && !s.self.onGround && !s.self.inWater && now >= throwAt - 1) {
                    throwAt = now + 1;
                    jumpAt = throwAt + Ballistics.WIND_JUMP_DELAY;
                }
                if (!thrown && now >= throwAt) use(r, out, windSlot.applyAsInt(s));
                keys(r, out, 0, now == jumpAt);
                if (thrown && !s.self.onGround && s.self.vel.y() > 0.1) {
                    enter(Phase.RISE, s);
                    if (usePearl) planPearl(s);
                    limitFor(s, RISE_LIMIT);
                }
                if (now - phaseAt > 15) return usePearl ? toPearl(s) : toEat(s);
                return Status.RUNNING;
            }
            case RISE -> {
                keys(r, out, 0, false);
                if (!usePearl) return toEat(s);
                double h = height.applyAsDouble(s);
                look(r, out, s, yaw, pitch, 2);
                out.submit(Intent.of(r).subPriority(-1).put(Channel.HOTBAR, new HotbarSlot(pearlSlot.applyAsInt(s))).put(Channel.MOUSE_R, Button.RELEASE));
                boolean high = !Double.isNaN(h) && h >= 3 || s.self.vel.y() <= 0.1;
                if (high && (aimError(s, yaw, pitch) < 6 || aimError(s, yaw, pitch) < 30 && safeNow(s))) return toPearl(s);
                if (now - phaseAt > phaseLimit) return toEat(s);
                return Status.RUNNING;
            }
            case PEARL -> {
                if (!pearlThrown && pearlAt > now - 3 && (s.self.itemCooldowns.containsKey(ItemIds.PEARL) || ItemIds.PEARL.equals(s.report.consumed))) {
                    pearlThrown = true;
                    teleportsAtThrow = s.self.pearlTeleports;
                }
                if (pearlThrown) return toEat(s);
                if (!usePearl || now - phaseAt > phaseLimit) return toEat(s);
                repitch(s);
                // 只在转到位、或按此刻朝向扔出去也落得够远时扔（扔歪了落在人堆里比不扔更糟）；扔的那一 tick 视角停住，落点就是算的那个
                // 士兵用法站在地上扔（不赶时间）：只在转到位时扔，不按"此刻朝向也够远（≥ 9 格）"提前扔（整套里提前扔的落点 9–11 格，AC-PE-2）
                // 转到位也要按此刻朝向与速度（含击退）复核真落点（AC-S32-PEARL：瞄差 < 6° 时没复核，屋里贴墙的落点偏几度就打到墙高处、传送进墙 / 天花板）
                double error = aimError(s, yaw, pitch);
                boolean ready = pearlAt < now - 3;
                boolean landsOk = error < 30 && safeNow(s);
                if (ready && error < 6 && !landsOk) {
                    // 唯一一次重选也已瞄准却受阻，交回进食，不再空拿到超时。
                    if (replanned) return toEat(s);
                    replanned = true;
                    planPearl(s);
                    if (!usePearl) return toEat(s);
                }
                boolean safe = (!soldier || useWind) && error >= 6 && landsOk;
                boolean throwNow = ready && landsOk && (error < 6 || safe);
                // start 时判过的血量到出手时可能已经掉了（挨打、前一颗珍珠落地；自对战 12-02 b1_flat 兵 0.99 血出手、落地摔死）：出手这一 tick 再判，扛不住就不扔
                if (throwNow && !PearlPlan.survivable(s)) {
                    usePearl = false;
                    return toEat(s);
                }
                if (io.github.noncontextual.playerecho.brain.core.DebugCat.PEARL.on)
                    io.github.noncontextual.playerecho.brain.core.ModLog.LOG.info(String.format(java.util.Locale.ROOT,
                            "[pearl-aim] t%d pos=%.2f,%.2f,%.2f err=%.1f ready=%s landsOk=%s throw=%s handDenied=%s",
                            now, s.self.pos.x(), s.self.pos.y(), s.self.pos.z(), error, ready, landsOk, throwNow, handDeniedAt == now - 1 ? handDenied : "-"));
                keys(r, out, 0, false);
                // 转头时先占住右键，别让 Sustain 先开吃。
                if (soldier) out.submit(Intent.of(r).subPriority(-1).put(Channel.HOTBAR, new HotbarSlot(pearlSlot.applyAsInt(s))).put(Channel.MOUSE_R, Button.RELEASE));
                if (throwNow) look(r, out, s, s.self.yaw, s.self.pitch, 0.5);
                else look(r, out, s, yaw, pitch, 2);
                if (throwNow) {
                    use(r, out, pearlSlot.applyAsInt(s));
                    pearlAt = now;
                    if (io.github.noncontextual.playerecho.brain.core.DebugCat.PEARL.on) planLog(s, landsOk, safe); // BF1129 #1
                }
                return Status.RUNNING;
            }
            case EAT -> {
                if (pearlOnly) return pearlThrown ? Status.SUCCESS : Status.FAILURE;
                return eat(r, c, out);
            }
        }
        return Status.RUNNING;
    }

    /** 知道位置的敌人里最近的（目标 + 其他看得见的） */
    static Snapshot.EnemyView nearest(Snapshot s) {
        Snapshot.EnemyView best = null;
        for (Snapshot.EnemyView e : PearlPlan.visibleEnemies(s)) if (best == null || e.dist < best.dist) best = e;
        return best;
    }

    @Override
    public void denied(SkillRun r, Intent i) {
        Skill.super.denied(r, i);
        // 出手那 tick 的占位松右键（sub −1）输给同 tick 的 CLICK 是预期，不算手被拒；同 tick 先被拒的那捆（CLICK）的原因为准
        if (i.has(Channel.HOTBAR) && handDeniedAt != tickNow && !(pearlAt == tickNow && i.get(Channel.MOUSE_R) == Button.RELEASE)) {
            handDenied = i.denyReason;
            handDeniedAt = tickNow;
        }
        // 扔珍珠的 CLICK 当场被拒：没出手，撤掉待确认，下一 tick 可以再扔
        if (pearlAt == tickNow && i.get(Channel.MOUSE_R) == Button.CLICK) pearlAt = Long.MIN_VALUE / 2;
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

    private Status toEat(Snapshot s) {
        enter(Phase.EAT, s);
        eatAt = s.tick;
        return Status.RUNNING;
    }

    /**
     * 吃（AC-PE-6）：珍珠出手后 eatSwap tick 切金苹果、再 eatGap tick 按住，不等传送；空中、传送、挨打都不松。
     * 落地后背对最近敌按 W 慢走（或原地站）。第一颗传送落点离最近敌 &lt; 10 格时冷却一过就停吃补第二颗
     */
    private Status eat(SkillRun r, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        int slot = s.inv.slotOf(ItemIds.HEAL);
        if (isApple(s.self.ate) && !wantSecond) return Status.SUCCESS;
        if (slot < 0) return Status.FAILURE;
        Snapshot.EnemyView near = nearest(s);
        if (teleportsAtThrow >= 0 && s.self.pearlTeleports > teleportsAtThrow) {
            teleportsAtThrow = -1;
            landedAt = s.self.pos;
            double off = landingAt == null ? 0 : s.self.pos.sub(landingAt).length();
            if (io.github.noncontextual.playerecho.brain.core.DebugCat.PEARL.on)
                io.github.noncontextual.playerecho.brain.core.ModLog.LOG.info(String.format(java.util.Locale.ROOT, "[pearl-land] t%d pos=%.2f,%.2f,%.2f off=%.1f enemies=%s",
                        s.tick, s.self.pos.x(), s.self.pos.y(), s.self.pos.z(), off, near != null));
            // BF1129 #1（落错 + 没敌人 → 交回指挥层）
            if (off > LAND_OFF) {
                if (near == null) return Status.SUCCESS;
                allowSecond = false;
            }
        }
        // 传送后的第一帧可能还看不到落点附近的人。只用后来真正看见的位置复核。
        if (landed() && allowSecond && near != null && near.dist < SECOND_UNDER
                && near.pos.sub(landedAt).length() < SECOND_UNDER && s.inv.slotOf(ItemIds.PEARL) >= 0) wantSecond = true;
        if (wantSecond && pearlReady(s) && PearlPlan.survivable(s)) {
            wantSecond = false;
            allowSecond = false;
            eating = false;
            pearlThrown = false;
            landedAt = landingAt = null;
            usePearl = true;
            out.submit(Intent.of(r).put(Channel.MOUSE_R, Button.RELEASE));
            return toPearl(s);
        }
        long since = pearlThrown ? s.tick - pearlAt : s.tick - eatAt;
        boolean grounded = s.self.onGround && (landed() || !pearlThrown);
        if (s.self.usingItem && isApple(s.self.activeItem)) eating = true;
        else if (eating && !wantSecond) return Status.FAILURE;
        if (s.tick - eatAt > 80) return Status.FAILURE;
        if (pearlThrown && since < eatSwap) {
            // 刚扔完：手上还是珍珠，占住右键（松着）别让 Sustain 抢先
            out.submit(Intent.of(r).put(Channel.MOUSE_R, Button.RELEASE));
        } else if (pearlThrown && since < eatSwap + eatGap && !eating) {
            out.submit(Intent.of(r).put(Channel.HOTBAR, new HotbarSlot(slot)).put(Channel.MOUSE_R, Button.RELEASE));
        } else if (s.self.usingItem && !eating && !isApple(s.self.activeItem)) {
            // 手上还举着盾等别的东西：先松一 tick 再按（同 AC-C6-7，按住不放只会继续举盾）
            out.submit(Intent.of(r).put(Channel.HOTBAR, new HotbarSlot(slot)).put(Channel.MOUSE_R, Button.RELEASE));
        } else {
            out.submit(Intent.of(r).put(Channel.HOTBAR, new HotbarSlot(slot)).put(Channel.MOUSE_R, Button.HOLD));
        }
        if (grounded && eatMove == EAT_WALK && near != null) {
            double away = Ballistics.yawTo(s.self.pos.x() - near.pos.x(), s.self.pos.z() - near.pos.z());
            look(r, out, s, away, 5, 4);
            keys(r, out, 1, false);
        } else {
            Snapshot.EnemyView t = near != null ? near : s.target();
            if (t != null) out.submit(Intent.of(r).put(Channel.LOOK, Aim.steady(eatLook(s, t))));
            keys(r, out, 0, false);
        }
        return Status.RUNNING;
    }

    /** 准星下的实体在触及内时，右键是和它交互（原版 doItemUse 先处理准星下的实体：村民摇头、玩家无反应），不是吃 */
    static final double EAT_LOOK_REACH = 4.5;

    /**
     * 边吃边看着最近的敌人：离得近（珍珠还在飞、人还在人堆里，≤ EAT_LOOK_REACH）时看自己和它之间的地面，准星不落在它身上；远了看它的眼睛。
     * AC-PE-2 根因（10-29 逐 tick 追查）：落地前在空中、按住右键那一 tick 准星正落在 2.5 格外的村民身上，右键被村民交互吃掉，
     * 要等 4 tick 后右键自动重复才开吃（出手后 14 / 18 tick）
     */
    static Vec3 eatLook(Snapshot s, Snapshot.EnemyView t) {
        if (t.dist > EAT_LOOK_REACH) return t.eye;
        Vec3 me = s.self.pos;
        return new Vec3(me.x() + (t.pos.x() - me.x()) * 0.5, me.y(), me.z() + (t.pos.z() - me.z()) * 0.5);
    }

    private static boolean isApple(String item) {
        return ItemIds.GOLDEN_APPLE.equals(item) || ItemIds.ENCHANTED_APPLE.equals(item);
    }

    /** 第一颗落点离最近敌少于这么多格就补第二颗（作者录像 6.6 / 3.7 格都补了） */
    private static final double SECOND_UNDER = 10;

    private static double habitDraw(SkillContext c, String path, double fallback) {
        var d = c.habit.dist(path);
        return d == null ? c.habit.num(path, fallback) : d.sample(c.rng);
    }
}
