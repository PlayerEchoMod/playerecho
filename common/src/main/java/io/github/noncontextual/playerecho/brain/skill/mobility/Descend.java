package io.github.noncontextual.playerecho.brain.skill.mobility;

import io.github.noncontextual.playerecho.brain.core.Angles;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.control.route.ItemCounts;
import io.github.noncontextual.playerecho.brain.core.Aim;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.Button;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.DescendView;
import io.github.noncontextual.playerecho.brain.core.FallRescue;
import io.github.noncontextual.playerecho.brain.core.Drop;
import io.github.noncontextual.playerecho.brain.core.HotbarSlot;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.InvOp;
import io.github.noncontextual.playerecho.brain.core.InvTxn;
import io.github.noncontextual.playerecho.brain.core.Move;
import io.github.noncontextual.playerecho.brain.core.MoveGuard;
import io.github.noncontextual.playerecho.brain.core.Range;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.data.ProfParams;
import io.github.noncontextual.playerecho.brain.skill.Interruptibility;
import io.github.noncontextual.playerecho.brain.core.Purpose;
import io.github.noncontextual.playerecho.brain.skill.Skill;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;
import io.github.noncontextual.playerecho.brain.skill.TierLerp;
import io.github.noncontextual.playerecho.brain.skill.TierTable;
import io.github.noncontextual.playerecho.brain.skill.flight.TravelGlide;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 下高处（docs/DESCEND.md）：寻路器找不到安全的路、目标在下方时，在做得了的做法（珍珠、落地风弹、落地水桶、鞘翅滑翔）里按赶路的同一个效用选
 * （宿主注入的 Chooser：route/means/Descents 出候选、RouteScorer 取最大，routeScore.json 的权重与每兵族偏移；o11_decision_registry #44，11-21 取代「按 descend.order 取第一个、同档按顺序」），
 * 用按键、视角、背包界面下去。失足 / 虚空自救不是赶路，保留自己的选择规则（rescueChoice / voidCheck）。挂成常驻技能（同 Sustain）。
 * 档位挂在原子动作上（habit tier.pearlThrow / windThrow / place / glide / armorSwap），每档参数取 skills/descend.json；
 * 成败只来自抽到的时机 / 角度误差在原版物理里的结果。
 */
public final class Descend implements Skill {
    public enum Method {
        PEARL("pearlThrow"), WIND("windThrow"), WATER("place"), ELYTRA("glide"),
        /** 失足自救专用（AC-FALL-5 / 7）：空中按 WASD 拐进附近的水；落地前在落点放减伤方块（史莱姆块、干草块、蜘蛛网） */
        STEER(null), BLOCK("place");

        /** 这种做法的档位挂在哪个原子动作上 */
        public final String atom;

        Method(String atom) {
            this.atom = atom;
        }

        public String key() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    public enum Outcome {
        /** 落地（风弹 / 水桶 / 鞘翅 / 跳下扔珍珠没赶上），血量损失另报 */
        LANDED,
        /** 珍珠传送下去了 */
        PEARLED,
        /** 开始前或走出去前中止（目标进了触及） */
        ABORTED,
        /** 走不出去、扔不出去、穿不上鞘翅 */
        FAILED,
        /** 滑翔中让给俯冲锤砸（P2 的 DiveHook） */
        YIELD_DIVE
    }

    /** 记录（拟人统计、日志、GameTest） */
    public interface Listener {
        void started(Method m, int tier, Snapshot s);

        void finished(Method m, Outcome o, double hpLoss, long ticks, Snapshot s);

        default void event(String what, Snapshot s) {}
    }

    public static final Listener SILENT = new Listener() {
        @Override
        public void started(Method m, int tier, Snapshot s) {}

        @Override
        public void finished(Method m, Outcome o, double hpLoss, long ticks, Snapshot s) {}
    };

    /** 滑翔中要不要让给俯冲锤砸（DESCEND.md §8，P2 接）；为真时 Descend 以 YIELD_DIVE 结束，鞘翅留在身上 */
    @FunctionalInterface
    public interface DiveHook {
        boolean dive(Snapshot s);
        default boolean pending(Snapshot s){return false;}

        DiveHook NONE = s -> false;
    }

    public static final String DEFAULT_ORDER = "elytra,pearl,wind,water";
    /** 落上去减伤的方块（史莱姆块不掉血、干草块 × 0.2、蜘蛛网减速） */
    public static final String[] CLUTCH_BLOCKS = FallRescue.CLUTCH_BLOCKS;
    /** 失足自救的做法与 styles.json fallRescue 的键，顺序同 RESCUE_KEYS */
    static final Method[] RESCUE = {Method.STEER, Method.WATER, Method.BLOCK, Method.WIND, Method.ELYTRA, Method.PEARL};
    static final String[] RESCUE_KEYS = {"steer", "water", "block", "wind", "elytra", "pearl"};
    /** 预测落地伤害到当前血量这个比例才自救（ROADMAP §7：摔落伤害 &lt; 当前血量 10%） */
    public static final double RESCUE_FRAC = 0.10;
    private static final Range NONE = new Range(0, 0);
    /**
     * 视角到位：视角经 B1 的 AimModel（转头有时长、到位后有 OU 漂移，稳态几度），所以"到位" = 离目标朝向 < AIM_TOL，
     * 或已在 AIM_NEAR 内且这一 tick 几乎没再靠近（真人觉得对准了就出手）
     */
    static final double AIM_TOL = 4, AIM_NEAR = 12;
    /** 找不到可用做法：同前提下再看的半衰期（backoff_audit_1207 §6.7 a13）；做完一次之后多久再看（防抖） */
    static final int RECHECK = 40, AFTER = 20;
    static final long NONE_KEY = io.github.noncontextual.playerecho.brain.core.AtomFailMemory.key("descend:none");

    /** 下落手段只取决于身上带什么、站在哪（§6.7 a13） */
    static long nonePremise(Snapshot s) {
        return io.github.noncontextual.playerecho.brain.core.AtomFailMemory.sig(s.inv.version, (long) Math.floor(s.self.pos.x()), (long) Math.floor(s.self.pos.y()),
                (long) Math.floor(s.self.pos.z()));
    }
    /** 走向出口、等珍珠传送、瞄准的上限（tick） */
    static final int WALK_LIMIT = 200, PEARL_WAIT = 60, AIM_LIMIT = 40, TOTAL_LIMIT = 600;
    /** 跳下扔珍珠走最后一段时的预先低头角 */
    static final double PEARL_PRETILT = 85;
    /** 珍珠扔几次（同一次下高处里） */
    static final int PEARL_TRIES = 3;

    /** CLEANUP：失败 / 超时之后先关背包、落地后把胸甲换回，再结束（审计 #1、#5） */
    enum Phase { IDLE, EQUIP, AIM, WALK, FALL, GLIDE, PEARL_WAIT, PICKUP, SWAPBACK, CLEANUP }

    private final TierTable tiers;
    private final Listener listener;
    private final DiveHook diveHook;

    private Phase phase = Phase.IDLE;
    private Method method;
    private int tier;
    private ProfParams p;
    private long started, phaseAt, cooldownUntil = Long.MIN_VALUE, wantedSince = -1;
    private double hpStart;
    private boolean active;
    // 每次下高处抽好的参数
    private double errYaw, errPitch, flareErr;
    private int settle, airDelay, timingErr, openDelay, clickGap, landDelay, pickupDelay;
    /** 穿 / 脱鞘翅走背包时的事务（invTxn，S2-6）；结果出来前每 tick 重交 */
    private InvTxn equipTxn;
    // 运行状态
    private int step, count, pearls, tries;
    private long plannedTick = Long.MIN_VALUE, mark, supportedAt = Long.MIN_VALUE;
    private final List<Vec3> path = new ArrayList<>();
    private int pathIdx;
    private Vec3 exit = Vec3.ZERO;
    /** 走下出口的计划落点（出口格中心、落点高度；end_campaign §2.0 输入层核对推演落点）；探针没给落点高度为 null */
    private Vec3 exitLand;
    /** 放水那一刻脚下落点格的中心（收水时对准它：落地后水流可能把人推离水源） */
    private Vec3 waterAt;
    private double startY;
    /** 鞘翅穿上前的位置：快捷栏格（≥ 0）或背包界面格号（invSlot ≥ 9）；胸甲原来是什么（null = 空） */
    private int invSlot = -1;
    private String chestBefore;
    private boolean fromHotbar, flared, jumpHeld, standing, landed, clicked;
    private Ballistics.GlidePlan plan;
    private long planAt;
    /** 进入下落段时的朝向（低头扔 / 放水时 yaw 不跟着自己的转动走） */
    private double fallYaw;
    /** 这一次是失足自救（AC-FALL-4..7）；本次下落已经选过；自救用的减伤方块；自救滑翔朝的点 */
    private boolean rescue, rescueDecided;
    /** 这次下落已经报过一次空集（只报第一次） */
    private boolean rescueNone;
    /** 这次下落已经反应过（第一次选出做法时等过 void.react）：做失败了重选不再等（同虚空的 voidSeen）；落地 / 入水清空 */
    private boolean rescueReacted;
    /**
     * 这次下落里扔过、没救上的珍珠落点（落到了却还在往致命处掉 / 珍珠没传送就没了）：探针解珍珠时跳过它们（design/fall_rescue.md §4）。
     * 失败记在落点上、不记在做法上：珍珠这种做法用不用得上每 tick 按探针的解重判，回去的那层够不着了、往下的窗口晚些照样打开；落地 / 入水清空
     */
    private final List<Vec3> pearlMisses = new ArrayList<>();
    /** 扔出那一 tick 的珍珠传送计数（Snapshot.Self.pearlTeleports）、解的落点；之后见过自己的珍珠在飞 */
    private int teleportsAt;
    private Vec3 thrownAt;
    private boolean pearlSeen;
    private java.util.function.BooleanSupplier rescueEnabled = () -> true;
    /** 失足自救的鞘翅、风弹做法让给空中恢复（X1 2b：AirRecovery 按物品挂，鞘翅 / 风弹归它）：为真时这两种不选 */
    private java.util.function.Predicate<Snapshot> airRecoveryHasGear = s -> false;
    private String clutchItem;
    private Vec3 glideGoal = Vec3.ZERO;
    /** 放水那次下落定下的朝向（NaN = 还没定） */
    private double waterYaw = Double.NaN;
    /** 上一 tick 交的捆被仲裁拒了：背包操作（回退一步重做）、右键（这次没按出去，重按） */
    private boolean invDenied, clickDenied;
    /** 背包界面这一步之前的步号（被拒时回退） */
    private int prevStep;
    /** CLEANUP 收尾后报的结果；换回胸甲放弃过（CLEANUP 不再进 SWAPBACK） */
    private Outcome pending;
    private boolean swapGaveUp, timedOut;
    /** 上次选做法时的背包版本：背包变了（捡到 / 拿到东西）"一个都用不了"的结论作废（二审 #10） */
    private int noMethodInv = -1;
    /**
     * 虚空自救（AC-END-1..5，0.8.2 末地）：开关（锤兵也开）；这一次是虚空自救；本次虚空坠落已选过 / 这次不救；首次判为虚空的 tick 与抽到的反应 tick；
     * 飞回去朝的点；上一发烟花的 tick
     */
    private boolean voidEnabled = true, voidMode, voidDecided;
    private long voidSeen = -1;
    private int voidReact;
    /** 虚空珍珠选定后连续没有可出手解的 tick；本次坠落已重选几次（落地 / 进水清零；babel_fixes_1105.md §3） */
    private int pearlLost, voidReselects;
    private Vec3 voidGoal;
    private Vec3 voidFailedGoal;
    private final TravelGlide voidTravel = new TravelGlide();
    private Object voidLandingEpisode;
    private io.github.noncontextual.playerecho.brain.skill.flight.FireworkRequest inheritedFirework;
    /** A new receiver cannot erase the previous owner's unresolved native click. */
    public boolean inheritFireworkRequest(io.github.noncontextual.playerecho.brain.skill.flight.FireworkRequest request) {
        if (inheritedFirework != null && inheritedFirework != request && inheritedFirework.pending()) return false;
        inheritedFirework = request; return true;
    }

    private long rocketAt = Long.MIN_VALUE / 2;
    private double voidYaw = Double.NaN, voidPitch;
    /**
     * 虚空滑翔落地前后按住潜行：原版潜行在边上会截住自己的位移（Entity.adjustMovementForSneaking），带着 1.5 格 / tick 落到小平台上不会滑出去
     * （GameTest 首版 5 × 5 平台上落地后滑下边缘）；真人落到窄处也是蹲着
     */
    private boolean voidSneak;

    public Descend(TierTable tiers, Listener listener, DiveHook diveHook) {
        this(tiers, listener, diveHook, false);
    }

    private java.util.function.BooleanSupplier stageChestHotbar;

    public Descend(TierTable tiers, Listener listener, DiveHook diveHook, boolean stageChestHotbar) {
        this.tiers = tiers;
        this.listener = listener == null ? SILENT : listener;
        this.diveHook = diveHook == null ? DiveHook.NONE : diveHook;
        this.stageChestHotbar = () -> stageChestHotbar;
    }

    /** 胸甲放回快捷栏空格开不开每 tick 问一次（一套大脑 S5：同一个宿主，背包里有锤时开；士兵放回背包原位） */
    public Descend stageChest(java.util.function.BooleanSupplier on) {
        stageChestHotbar = on;
        return this;
    }

    /** 失足自救开不开每 tick 问一次（一套大脑 S5：同一个宿主，背包里有锤时关） */
    public Descend rescues(java.util.function.BooleanSupplier on) {
        rescueEnabled = on;
        return this;
    }

    /** 失足自救的鞘翅、风弹做法何时让给空中恢复（每 tick 按快照问；宿主传"空中恢复已挂且有它能用的物品"）；珍珠 / 水 / 方块 / 转向不让 */
    public Descend rescueYieldsToAirRecovery(java.util.function.Predicate<Snapshot> hasGear) {
        airRecoveryHasGear = hasGear;
        return this;
    }

    /** 调试 / GameTest：阶段、做法、虚空状态 */
    public String voidState() {
        return phase + " " + method + " voidMode " + voidMode + " decided " + voidDecided + " seen " + voidSeen;
    }

    /** 正在做虚空自救（锤兵宿主据此放行 Descend、中止锤技能） */
    public boolean voidActive() {
        return phase != Phase.IDLE && voidMode;
    }

    /** 正在做的是失足自救 */
    public boolean rescuing() {
        return phase != Phase.IDLE && rescue;
    }

    @Override
    public String id() {
        return "descend";
    }

    @Override
    public Set<Purpose> purposes() {
        return Set.of(Purpose.DESCEND);
    }

    @Override
    public boolean ready(SkillContext c) {
        return choose(c) != null;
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
        throw new UnsupportedOperationException("Descend is mounted, not started");
    }

    /** 走出去之前（含瞄准站着扔珍珠）可让出；穿上鞘翅后、离地后不能 */
    @Override
    public Interruptibility interruptibility(SkillRun r) {
        return phase == Phase.IDLE || preJump() ? Interruptibility.ANY : Interruptibility.NEVER;
    }

    /** 捆被拒：背包操作要回退重做，右键要重按（仲裁在 tick 之后，下一 tick 处理） */
    @Override
    public void denied(SkillRun r, Intent i) {
        if(i.plan()!=null&&MoveGuard.Plan.ROUTE_YIELD_SOURCE.equals(i.plan().why()))return;
        r.deniedTicks++;
        if (i.get(Channel.HOTBAR) instanceof InvOp) invDenied = true;
        if (i.get(Channel.MOUSE_R) == Button.CLICK) clickDenied = true;
    }

    private boolean noMethod;

    /** 最近一次选做法时一个都用不了（寻路器据此决定紧急时能不能直接跳，NAVIGATION.md §3.4）；还没选过为 false */
    public boolean noMethod() {
        return noMethod;
    }

    /** 推进契约判卡死：按中止结束这一次（同 ABORTED 的收尾记账与冷却） */
    @Override
    public void forceEnd(Snapshot s) {
        if (phase != Phase.IDLE || active) finish(Outcome.ABORTED, s);
    }

    /** 本 tick 接管 */
    public boolean active() {
        return active;
    }

    private SkillRun yieldOwner;
    private long yieldFallbackAt=Long.MIN_VALUE;
    public void yieldFallback(Snapshot s,IntentSink out){
        if(yieldOwner==null||yieldFallbackAt==s.tick)return;
        yieldFallbackAt=s.tick;
        IntentSink fallback=it->out.submit(it.band(Band.MAIN).subPriority(-1)
                .plan(MoveGuard.Plan.flight(MoveGuard.Plan.ROUTE_YIELD_SOURCE)));
        look(yieldOwner,fallback,along(s,s.self.yaw,s.self.pitch));keys(yieldOwner,fallback,0,false);
    }
    public boolean diveYieldReady(){return phase==Phase.GLIDE&&!voidMode;}
    public boolean releaseDiveYield(Snapshot s){
        if(!diveYieldReady())return false;
        finish(Outcome.YIELD_DIVE,s);return true;
    }

    /** 诊断（GameTest）：现在在哪一段 */
    public String phaseName() {
        return phase.name();
    }

    /** 正在用的做法（没在下为 null） */
    public Method method() {
        return phase == Phase.IDLE ? null : method;
    }

    private boolean preJump() {
        if (voidMode) return false;
        return phase == Phase.AIM || phase == Phase.WALK && !(method == Method.ELYTRA) || phase == Phase.EQUIP && step == 0;
    }

    @Override
    public Status tick(SkillRun mount, SkillContext c, IntentSink out) {
        yieldOwner=mount;
        Snapshot s = c.snap;
        DescendView d = s.descend;
        long now = s.tick;
        active = false;
        if (inheritedFirework != null) {
            inheritedFirework.observe(now,s.mace.rocketStock,ItemIds.ROCKET.equals(s.report.consumed),s.self.fireworkBoostLeft>0);
            if (inheritedFirework.expired(now)) inheritedFirework.reset();
        }
        if (noMethod && s.inv.version != noMethodInv) noMethod = false;
        // 一次下落的记账（失足与虚空共用）只在这里清：原来分在两条分支里各清各的，失足那条漏了 pearlLost，档 3 下一次下落第 0 tick 就判"解丢了"
        if (phase == Phase.IDLE && down(s)) {
            voidSeen = -1;
            voidDecided = false;
            voidReselects = 0;
            rescueDecided = rescueNone = rescueReacted = false;
            pearlMisses.clear();
        }
        if (phase == Phase.IDLE && voidEnabled) voidCheck(c);
        if (phase == Phase.IDLE && rescueEnabled.getAsBoolean() && !down(s)) {
            if (!rescueDecided && rescueNeeded(s)) {
                // 失足下落、预测摔伤 ≥ 当前血量 10%：一次下落只做一次非空选择（AC-FALL-7 改写稿、I13）：空集不算已选，可用集合一变（冷却结束、时间窗打开）就重选
                Method m = rescueChoice(c);
                rescueDecided = m != null;
                if (m != null || !rescueNone)
                    listener.event("rescue " + (m == null ? "none" : m.key()) + String.format(Locale.ROOT, " predicted %.1f hp %.1f h %.1f vy %.2f water %s bucket %d probed %s",
                            d.fallDamage, s.self.hp, height(s), s.self.vel.y(), d.waterNear, s.inv.slotOf(ItemIds.WATER_BUCKET), d.probed), s);
                rescueNone = m == null;
                if (m != null) {
                    beginRescue(m, c);
                    // 珍珠要先反应过来才扔（同虚空自救的 void.react，档挂在 pearlThrow）；看向解从接手那一 tick 起。一次下落只反应一次：做失败了重选时已经在看着、手上在找了
                    if (m == Method.PEARL && !rescueReacted) {
                        ProfParams vp = TierLerp.of(tiers, c.habit, "pearlThrow", 0, 3);
                        airDelay = vp == null ? 4 : drawFrom(vp, "void.react", 4, c);
                    }
                    rescueReacted = true;
                }
            }
        }
        if (phase == Phase.IDLE) {
            // 带翼的兵已排好短程跳（作者 2026-11-17「滑过来明明很简单」，FollowLift 接）：不先扔珍珠 / 走下去
            if (!d.wanted || s.self.vehicle || s.self.gliding || !s.self.onGround || s.lift.wanted && s.lift.hop) {
                wantedSince = -1;
                return Status.RUNNING;
            }
            if (now < cooldownUntil || c.fails != null && !c.fails.worth(io.github.noncontextual.playerecho.brain.core.AtomFailMemory.Kind.SKILL, NONE_KEY, nonePremise(s), (int) now,
                    io.github.noncontextual.playerecho.brain.core.AtomFailMemory.RETRY_COST)) return Status.RUNNING;
            if (wantedSince < 0) wantedSince = now;
            if (now - wantedSince < c.habit.required("descend.hesitate") || !d.probed) return Status.RUNNING;
            Method m = choose(c);
            noMethod = m == null;
            noMethodInv = s.inv.version;
            if (m == null) {
                if (c.fails != null) c.fails.record(io.github.noncontextual.playerecho.brain.core.AtomFailMemory.Kind.SKILL, NONE_KEY, nonePremise(s), (int) now, RECHECK);
                else cooldownUntil = now + RECHECK;
                listener.event("none", s);
                return Status.RUNNING;
            }
            begin(m, c);
        }
        // 目标进了触及且看得见：走出去之前中止（背包开着先关）
        Snapshot.EnemyView t = s.target();
        if (preJump() && t != null && t.inReach && t.visible) {
            if (d.screenOpen) out.submit(Intent.of(mount).put(Channel.HOTBAR, InvOp.CLOSE));
            finish(Outcome.ABORTED, s);
            return Status.RUNNING;
        }
        // 总时限：只触发一次收尾（CLEANUP → SWAPBACK 期间不再打回 CLEANUP，二审 #1）；再超 300 tick 无论如何结束
        if (now - started > TOTAL_LIMIT && !timedOut) {
            timedOut = true;
            bail(Outcome.FAILED, s);
        } else if (now - started > TOTAL_LIMIT + 300) {
            if (d.screenOpen) out.submit(Intent.of(mount).put(Channel.HOTBAR, InvOp.CLOSE));
            finish(pending != null ? pending : Outcome.FAILED, s);
            return Status.RUNNING;
        }
        active = true;
        switch (phase) {
            case EQUIP -> equip(mount, c, out, true);
            case AIM -> aim(mount, c, out);
            case WALK -> walk(mount, c, out);
            case FALL -> fall(mount, c, out);
            case GLIDE -> glide(mount, c, out);
            case PEARL_WAIT -> pearlWait(mount, c, out);
            case PICKUP -> pickup(mount, c, out);
            case SWAPBACK -> equip(mount, c, out, false);
            case CLEANUP -> cleanup(mount, c, out);
            default -> {}
        }
        invDenied = clickDenied = false;
        if (phase == Phase.IDLE) active = false;
        return Status.RUNNING;
    }

    // ---------------- 选做法 ----------------

    /** 可用做法里只留整数档最高的一档，在其中按习惯顺序取第一个；没有返回 null（DESCEND.md §5；I11，param_layers §3「下高处的习惯顺序就是偏好」、k = 0） */
    Method choose(SkillContext c) {
        // 场景测试要验某一种做法的执行时用 descend.only 把可选的做法限定住（逗号分隔，none = 都不用）；出兵抽的习惯里没有这一项
        String only = "," + c.habit.str("descend.only", "") + ",";
        java.util.EnumSet<Method> ok = java.util.EnumSet.noneOf(Method.class);
        for (Method m : TRAVEL) if ((only.equals(",,") || only.contains("," + m.key() + ",")) && usable(m, c)) ok.add(m);
        return ok.isEmpty() ? null : chooser.choose(ok, c.snap, c.habit, pearlDamage(c.snap.descend));
    }

    /**
     * 赶路下高处在做得了的做法里选哪一种（o11_decision_registry #44）：宿主注入（DescendChoice：与赶路同一个效用）。
     * 没注入（单测）时取 TRAVEL 顺序里第一个做得了的
     */
    public interface Chooser {
        Method choose(java.util.Set<Method> usable, Snapshot s, io.github.noncontextual.playerecho.brain.data.HabitView habit, double pearlDamage);

        // replay_fix_1121 A3
        default void ended(Method m, boolean down, Snapshot s) {}
    }

    private Chooser chooser = (usable, s, habit, dmg) -> usable.iterator().next();

    public Descend chooser(Chooser c) {
        chooser = c;
        return this;
    }

    /** 赶路下高处的做法（同 Descents.Way 除 WALK）；STEER / BLOCK 只给失足自救 */
    static final Method[] TRAVEL = {Method.PEARL, Method.WIND, Method.WATER, Method.ELYTRA};

    /** 做法作为选项的整数档（param_layers §4.2）：挂在 atom 上的取它，空中修向取 airSteer（I10） */
    static int selTier(Method m, SkillContext c) {
        return io.github.noncontextual.playerecho.brain.skill.Proficiency.optionTier(c.habit, m == Method.STEER ? "rescue:steer" : m.atom);
    }

    // ---------------- 虚空自救（AC-END-1..5，0.8.2 末地） ----------------

    /** 珍珠扔出去多久没传送就当没送上去（虚空里等不起 PEARL_WAIT） */
    static final int VOID_PEARL_WAIT = 30;
    static final String[] VOID_KEYS = {"elytra", "pearl"};

    /**
     * 探针判为虚空坠落（DescendView.voidFall，按推演、不等下落）：首次判到起等 void.react tick（档挂在身上有的做法的原子：有鞘翅读 glide，
     * 否则 pearlThrow），以 void.missP 整段不救；之后每 tick 看两种做法可不可用，按 voidRescue 权重 × 每兵倍数在可用的里抽。
     * 都不可用但身上有东西就下一 tick 再看（扫飞初期水平速度太大、珍珠解不出）；什么都没有就不救
     */
    private void voidCheck(SkillContext c) {
        Snapshot s = c.snap;
        DescendView d = s.descend;
        long now = s.tick;
        if (down(s)) return;
        // 短程跳照计划在飞（作者 2026-11-17，FollowLift.hopOnPlan）：走下坑沿、往下滑过坑是计划内的，不当虚空坠落接管（ac_flight_bridge_1_downhill 实测这里补了一发烟花）
        if (s.lift.hopOnPlan) return;
        // 鞘翅回程（§2.3）：自己在滑翔、滑不回落脚点也飞不起来了，同样按反应 / 失手接管、朝落脚点飞回去
        if (!d.voidFall && !d.glideVoid || voidDecided) return;
        boolean hasE = hasElytra(s), hasP = ItemCounts.of(s).inHotbar(ItemCounts.Item.PEARL);
        if (voidSeen < 0) {
            voidSeen = now;
            ProfParams vp = TierLerp.of(tiers, c.habit, hasE ? "glide" : "pearlThrow", 0, 3);
            voidReact = vp == null ? 4 : drawFrom(vp, "void.react", 4, c);
            boolean miss = vp != null && c.rng.nextDouble() < vp.need("void.missP");
            listener.event(String.format(Locale.ROOT, "void seen ticks %d react %d miss %s safe %s%s pearl %s%s", d.voidTicks, voidReact, miss, d.safeAt,
                    d.safeMemory ? " (memory)" : "", d.voidPearl, d.glideVoid ? " gliding" : ""), s);
            if (miss) {
                voidDecided = true;
                return;
            }
        }
        if (now - voidSeen < voidReact) return;
        if (!hasE && !hasP) {
            voidDecided = true;
            listener.event("void none", s);
            return;
        }
        boolean[] ok = {hasE && voidElytraOk(s), hasP && voidPearlOk(s)};
        int k = voidPick(c, ok);
        if (k < 0) return;
        voidDecided = true;
        Method m = k == 0 ? Method.ELYTRA : Method.PEARL;
        listener.event(String.format(Locale.ROOT, "void %s after %d ticks (ok elytra %s pearl %s, ticks left %d, goal %s%s)", m.key(), now - voidSeen, ok[0], ok[1], d.voidTicks,
                d.safeAt, d.safeMemory ? " memory" : ""), s);
        voidGoal = d.safeAt;
        voidLandingEpisode = new Object();
        voidFailedGoal = null;
        rocketAt = Long.MIN_VALUE / 2;
        // 上一次虚空滑翔落地后还没换回胸甲又掉下去：记住的"原来穿的"仍是那件胸甲，不是身上的鞘翅
        String keepChest = chestBefore != null && !ItemIds.ELYTRA.equals(chestBefore) && ItemIds.ELYTRA.equals(s.self.chestSlot) ? chestBefore : null;
        beginRescue(m, c);
        if (keepChest != null) chestBefore = keepChest;
        voidMode = true;
        // 鞘翅回程的执行质量按档插值（§2.3「档 1 / 2 也会自救」）：瞄准误差、进近时机误差、两发烟花之间的犹豫；档 3 全 0
        glideAimSd = sd("void.glideAimSd");
        // 档 3 的误差为 0 时不抽（不挪动这条随机流，AC-END-4 等档 3 用例逐 tick 不变）
        double asd = sd("void.approachSd");
        approachErr = asd > 0 ? asd * c.rng.nextGaussian() : 0;
        rocketGap = 6 + Math.max(0, (int) Math.round(sd("void.rocketGap")));
        glideErrAt = Long.MIN_VALUE / 2;
        glideErrYaw = glideErrPitch = 0;
    }

    /** 鞘翅回程的误差（度）每 GLIDE_ERR_EVERY tick 重抽一次（真人的手抖与估计偏差不是每 tick 独立的） */
    private static final int GLIDE_ERR_EVERY = 10;
    private double glideAimSd, approachErr, glideErrYaw, glideErrPitch;
    private int rocketGap = 6;
    private long glideErrAt;

    /** 虚空自救选鞘翅还是珍珠（0 / 1；空集 −1）：选招三步，档 = tier.glide / tier.pearlThrow，同档按 voidRescue 权重 × 每兵倍数 */
    static int voidPick(SkillContext c, boolean[] ok) {
        return io.github.noncontextual.playerecho.brain.core.TierPick.pick(voidWeights(c), ok, new int[]{selTier(Method.ELYTRA, c), selTier(Method.PEARL, c)},
                io.github.noncontextual.playerecho.brain.skill.Proficiency.k(c.habit), c.rng);
    }

    static double[] voidWeights(SkillContext c) {
        double[] w = new double[VOID_KEYS.length];
        double[] base = {0.6, 0.4};
        for (int i = 0; i < w.length; i++)
            w[i] = c.habit.num("voidRescue.unit." + VOID_KEYS[i], c.habit.num("voidRescue.w." + VOID_KEYS[i], base[i]));
        return w;
    }

    private static boolean hasElytra(Snapshot s) {
        DescendView d = s.descend;
        return (s.inv.slotOf(ItemIds.ELYTRA) >= 0 || d.elytraSlot >= 0 || d.wearingElytra) && d.elytraUsable;
    }

    /** 鞘翅飞得回去（AC-END-2）：有落点；烟花够（Ballistics.rocketsNeeded）或不放烟花滑得过去；穿上 + 展开赶在掉到底部之前 */
    private static boolean voidElytraOk(Snapshot s) {
        DescendView d = s.descend;
        if (d.safeAt == null) return false;
        Vec3 pos = s.self.pos;
        double dist = Math.hypot(d.safeAt.x() - pos.x(), d.safeAt.z() - pos.z()), climb = d.safeAt.y() + 1 - pos.y();
        // 已经穿着在滑翔（鞘翅回程）：不用穿、不用展开，只看够不够得着
        if (d.glideVoid && s.self.gliding && d.wearingElytra) return elytraReach(dist, climb, d.fireworkSlot >= 0 ? d.fireworks : 0, d.fireworkFlight);
        int equip = d.wearingElytra ? 0 : s.inv.slotOf(ItemIds.ELYTRA) >= 0 ? 3 : 12;
        return elytraReach(dist, climb, d.fireworkSlot >= 0 ? d.fireworks : 0, d.fireworkFlight) && equip + 4 < Math.max(d.voidTicks, d.voidDeadline);
    }

    /** 烟花够飞回去，或目标比自己低、水平距离 ≤ 4 × 落差（不放烟花滑过去；AI 助手代定，原版滑翔最好约 10 : 1，取保守） */
    static boolean elytraReach(double dist, double climb, int fireworks, int flight) {
        return Ballistics.glideReach(dist, climb, fireworks, flight);
    }

    private static boolean voidPearlOk(Snapshot s) {
        DescendView d = s.descend;
        return d.voidPearl && !s.self.itemCooldowns.containsKey(ItemIds.PEARL) && s.self.hp + s.self.absorption > pearlDamage(d);
    }

    /** 珍珠选定后连续这么多 tick 没有可出手解就放弃、重选救法；同一次坠落最多重选 VOID_RESELECT_MAX 次（babel_fixes_1105.md §3） */
    static final int PEARL_LOST = 20, VOID_RESELECT_MAX = 2;

    /** 一次下落最多记几个没救上的落点（16 颗珍珠的冷却加飞行，一次下落扔不出更多） */
    static final int MISS_CAP = 4;

    /** 这次下落扔过、没救上的珍珠落点（宿主交给 DescendProbe，解珍珠时跳过） */
    public List<Vec3> pearlMisses() {
        return pearlMisses;
    }

    /**
     * 探针的落点解法（safeAt、珍珠解；24 格列扫描 + 最多 16 个落点的弹道）这一 tick 有没有人读（DescendProbe.solve，design/fall_rescue.md §2 开销）：
     * 没接手时只在这次下落的失足自救还会选做法（选做法要知道珍珠用不用得上）；接手后只有虚空、还没扔出去的珍珠、鞘翅读它（鞘翅：ElytraNet 拿 safeAt 当落点提示）。
     * 已选定水桶 / 风弹 / 方块 / 转向、关了失足自救（锤兵：滑翔俯冲是正常打法，空中归 AirRecovery）都不解；探针那边虚空坠落照解（voidCheck 要它）
     */
    public boolean solverWanted() {
        if (phase == Phase.IDLE) return !rescueDecided && rescueEnabled.getAsBoolean();
        // 失足的珍珠扔出去以后（PEARL_WAIT）解没人读：送没送到看传送计数与自己的珍珠（天路逐 tick：这一段占接手后解的一半）
        return voidMode || method == Method.PEARL && phase != Phase.PEARL_WAIT || method == Method.ELYTRA;
    }

    /** 没有可出手解的连续 tick：有解清零 */
    static int pearlLostTicks(int lost, boolean solvable) {
        return solvable ? 0 : lost + 1;
    }

    /** 该不该放弃这次珍珠、按 voidPick 重选 */
    static boolean pearlReselect(int lost, int reselects) {
        return lost >= PEARL_LOST && reselects < VOID_RESELECT_MAX;
    }

    /**
     * 自救珍珠（虚空 AC-END-1..5 与失足 AC-FALL-7，design/fall_rescue.md §2）：照探针此刻的解（每 tick 跟着自己的速度变、已按转头 tick 核过转得过去）加这一次的瞄准误差。
     * 出手只在两种时候：档 3 按此刻视角扔出去落得上去（voidPearlNow）；档 0–2 转到位（解 + 误差）、或转了 12 tick 还没到位但此刻视角也落得上去（慌了先扔）。
     * 原来档 0–2 转了 12 tick 不管落不落得上去都扔（失足那条更是固定 88° 加"按此刻俯仰来不及就扔"），朝上看着首领时扔出朝上的慢珍珠，人先落地（录像 15_22_21 的 12 次摔死）。
     * 快捷栏只在出手那一 tick 才选珍珠（同 tick 选格再右键）：转头那几 tick 快捷栏让给图腾（TotemSwap 选格 + F）
     */
    private void solvedPearl(SkillRun mount, SkillContext c, IntentSink out, int air) {
        Snapshot s = c.snap;
        DescendView d = s.descend;
        if (d.voidPearl) {
            // 探针给的已是几 tick 后的解（DescendProbe.VOID_AIM_AHEAD，要转得久时按转完那一 tick）
            voidYaw = d.voidPearlYaw;
            voidPitch = d.voidPearlPitch;
        }
        if (Double.isNaN(voidYaw)) {
            // 还没解出：虚空平视找落脚点；失足低头看落点（往下扔的方向）
            look(mount, out, along(s, s.self.yaw, voidMode ? 0 : 80));
            hand(mount, out, null, Button.RELEASE);
            return;
        }
        double yaw = voidYaw + errYaw, pitch = voidPitch + errPitch;
        // 档 3：只在此刻的视角（快照里的朝向 = 上一 tick 转完的朝向）扔出去落得上去、传送后站得住时扔（探针按当前视角 + 自己的速度推过，voidPearlNow），
        // 这一 tick 视角停住（steady，不再朝解转）。首版按"离解的误差 < 5°"扔：判的是快照朝向，扔出去用的是这一 tick 又转过的朝向
        // （GameTest 逐 tick：判时 91.8 / −7.3、实际出手 80.4 / −12.7，偏 10°）
        boolean now = tier >= 3 && d.voidPearlNow, aimedNow = aimed(s, yaw, pitch);
        // 可出手解：档 3 = 此刻视角扔得上（voidPearlNow），档 0–2 = 探针解得出（voidPearl）
        pearlLost = pearlLostTicks(pearlLost, tier >= 3 ? d.voidPearlNow : d.voidPearl);
        if (step == 0 && pearlReselect(pearlLost, voidReselects)) {
            voidReselects++;
            listener.event(String.format(Locale.ROOT, "%s pearl lost %d ticks, reselect %d", voidMode ? "void" : "rescue", pearlLost, voidReselects), s);
            hand(mount, out, null, Button.RELEASE);
            // 悬在空中结束：finish 把 voidDecided 清掉、跳过反应，下一 tick voidCheck 按 voidPick 重选；失足的去掉珍珠按剩下的做法重选
            finish(Outcome.FAILED, s);
            return;
        }
        boolean go = step == 0 && air >= airDelay && !s.self.itemCooldowns.containsKey(ItemIds.PEARL)
                && (tier >= 3 ? now : d.voidPearl && aimedNow || air >= 12 && d.voidPearlNow);
        // 看的点放远（256 格）：快照里自己的眼睛是延迟帧，下落中比服务端眼睛高 1–2 格，8 格处的点换算回来俯仰差 6°（GameTest 逐 tick 证据）
        Vec3 at = go && d.voidPearlNow ? farAlong(s, s.self.yaw, s.self.pitch) : farAlong(s, yaw, pitch);
        // 档 3 把落点窗口当成有大小的目标瞄（Aim.track，角半径 = 窗口半宽）：跟踪漂移按窗口大小收、准星漂出窗口就做视觉修正。
        // 原来按无目标的 Aim 瞄，OU 漂移取档位上限 3°、甩过头后只有偏差 > throwDeg 才修，转身 180° 过冲的那十几度要 6–9 tick 才回到偏航窗口（flake 专项 10-31 逐 tick）
        Aim aim = go && d.voidPearlNow ? Aim.steady(at) : tier >= 3 && d.voidPearl ? Aim.track(at, d.voidPearlTol) : new Aim(at);
        out.submit(Intent.of(mount).put(Channel.LOOK, aim));
        voidAimDebug = new double[]{s.tick, yaw, pitch, s.self.yaw, s.self.pitch, s.self.eye.x(), s.self.eye.y(), s.self.eye.z(), at.x(), at.y(), at.z(), d.voidPearl ? 1 : 0};
        String tag = voidMode ? "void" : "rescue";
        if ((s.tick - phaseAt) % 2 == 0)
            listener.event(String.format(Locale.ROOT, "%s pearl aim solved %s now %s err %.1f ticks left %d", tag, d.voidPearl, d.voidPearlNow,
                    Math.hypot(Angles.wrapWithOffset(s.self.yaw - yaw) * Math.cos(Math.toRadians(s.self.pitch)), s.self.pitch - pitch), voidMode ? d.voidTicks : d.landTicks), s);
        hand(mount, out, go ? ItemIds.PEARL : null, go ? Button.CLICK : Button.RELEASE);
        if (go) {
            listener.event(String.format(Locale.ROOT, "%s pearl throw via %s view %.1f / %.1f (solution %.1f / %.1f) ticks left %d",
                    tag, now ? "crosshair" : aimedNow ? "aimed" : "panic", s.self.yaw, s.self.pitch, yaw, pitch, voidMode ? d.voidTicks : d.landTicks), s);
            throwPearl(s);
        }
    }

    /** 右键扔出：记下扔的 tick 与此刻的传送计数，进 PEARL_WAIT */
    private void throwPearl(Snapshot s) {
        tries++;
        mark = s.tick;
        teleportsAt = s.self.pearlTeleports;
        thrownAt = rescue && s.descend.voidPearl ? s.descend.voidPearlAt : null;
        pearlSeen = false;
        enter(Phase.PEARL_WAIT, s);
    }

    /** GameTest 逐 tick 证据：{tick, 要的 yaw, pitch, 快照 yaw, pitch, 快照眼睛 xyz, LOOK 目标点 xyz, 解得出} */
    public double[] voidAimDebug;

    /** 进近中推演落点偏出多少格（落点 = 记得的落脚格中心，平台半宽 2.5）算滑不过去 */
    static final double STALL_MISS = 2.5;

    private static Vec3 farAlong(Snapshot s, double yaw, double pitch) {
        return s.self.eye.add(Ballistics.direction(yaw, Math.max(-90, Math.min(90, pitch))).scale(256));
    }

    /**
     * 虚空滑翔回去：朝最近可站地面飞。远的时候看向落点上方 3 格（爬升），身上没有正在推的烟花、已大致朝着落点、离落点不够高或飞得慢时放一发；
     * 到了落点上方、按当前水平速度几 tick 内到时直接朝落点俯冲落地（从上面落，不撞平台侧面）。落地后 SWAPBACK 换回胸甲（glide 的入口处理）
     */
    private void voidGlide(SkillRun mount, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        DescendView d = s.descend;
        long now = s.tick;
        if (d.safeAt != null) voidGoal = d.safeAt;
        if (voidGoal == null) {
            keys(mount, out, 0, false);
            hand(mount, out, null, Button.RELEASE);
            look(mount, out, along(s, s.self.yaw, 0));
            return;
        }
        // The episode identity is stable even when the probe returns a fresh nearest-foothold object.
        voidTravel.observe(voidLandingEpisode, s);
        if((inheritedFirework==null||!inheritedFirework.pending())&&exhaustedGlideGoal(s,voidGoal)){
            if(voidFailedGoal==null){
                voidFailedGoal=voidGoal;
                listener.event("void approach failed: no propulsion below "+voidGoal,s);
            }
            Vec3 alternative=d.glideAlternative;
            if(!d.safeMemory&&alternative!=null&&alternative.y()<s.self.pos.y()
                    &&Ballistics.glideReach(alternative.sub(s.self.pos).horizontalLength(),alternative.y()+1-s.self.pos.y(),0,d.fireworkFlight)){
                voidGoal=alternative;
                if((now-phaseAt)%5==0)listener.event("void retry: selected current loaded lower surface "+alternative,s);
            }else{
                // A failed destination is not permission to release an airborne body or renew its episode.
                voidSneak=false;keys(mount,out,0,false);
                Vec3 velocity=s.self.vel;
                double searchYaw=velocity.horizontalLength()>1e-6?Ballistics.yawTo(velocity.x(),velocity.z()):s.self.yaw;
                out.submit(Intent.of(mount).put(Channel.LOOK,Aim.steady(along(s,searchYaw,0))));
                hand(mount,out,null,Button.RELEASE);
                if((now-phaseAt)%5==0)listener.event("void failed approach: controlled glide search, awaiting a loaded reachable lower surface",s);
                return;
            }
        }
        keys(mount, out, 0, false);
        Vec3 pos = s.self.pos, v = s.self.vel;
        double gx = voidGoal.x() - pos.x(), gz = voidGoal.z() - pos.z(), dist = Math.hypot(gx, gz), above = pos.y() - voidGoal.y();
        double hv = Math.hypot(v.x(), v.z());
        if (glideAimSd > 0 && now - glideErrAt >= GLIDE_ERR_EVERY) {
            glideErrAt = now;
            glideErrYaw = glideAimSd * c.rng.nextGaussian();
            glideErrPitch = glideAimSd * c.rng.nextGaussian();
        }
        double yaw = (dist > 0.3 ? Ballistics.yawTo(gx, gz) : s.self.yaw) + glideErrYaw;
        // Above the actual landing plane, share FollowLift's bounded motor/cadence/boost-aware
        // approach model. Below it, retain the existing powered ascent and resource gates.
        boolean landing = above > 0.5 && dist <= Math.max(16, voidTravel.approachDistance(s) + hv * approachErr);
        // Rising on an already attached boost can pass the surface before the old above-plane gate opens.
        double earlyYaw=Math.abs(Angles.wrapWithOffset(yaw-s.self.yaw));
        int earlyTurn=voidTravel.turn(s,Math.hypot(earlyYaw,s.self.pitch));
        boolean early = VoidApproach.early(s,voidGoal,earlyTurn)
                && dist <= Math.max(16, voidTravel.approachDistance(s) + hv * approachErr);
        boolean approach = landing || dist <= hv * Math.max(1, 5 + approachErr) + 1;
        voidSneak = approach && above < 3;
        double aimY = approach ? voidGoal.y() + 0.8 - pos.y() : voidGoal.y() + Math.min(3, dist / 4) - s.self.eye.y();
        double pitch;
        TravelGlide.Choice course = null;
        VoidApproach.Admission admission = null;
        if (landing || early) {
            course = voidTravel.steer(s, voidGoal);
            yaw = course.yaw() + glideErrYaw;
            pitch = course.pitch();
            double yawTurn=Math.abs(Angles.wrapWithOffset(yaw-s.self.yaw));
            int turn=voidTravel.turn(s,Math.hypot(yawTurn,pitch-s.self.pitch));
            admission=VoidApproach.admit(s,voidGoal,turn);
            if(!admission.descend())pitch=Math.min(0,pitch);
        } else pitch = approach ? Math.max(-30, Math.min(60, Ballistics.pitchTo(gx, aimY, gz)))
                : Math.max(-40, Math.min(30, Ballistics.pitchTo(gx, aimY, gz)));
        pitch = Math.max(-90, Math.min(90, pitch + glideErrPitch));
        if(admission!=null&&!admission.descend())pitch=Math.min(0,pitch);
        if (landing || early) out.submit(Intent.of(mount).put(Channel.LOOK, Aim.steady(along(s, yaw, pitch))));
        else look(mount, out, along(s, yaw, pitch));
        double yawErr = Math.abs(Angles.wrapWithOffset(s.self.yaw - yaw + glideErrYaw));
        if (clickDenied) rocketAt = Long.MIN_VALUE / 2;
        // 只在要爬升（比落点低或平）或几乎停住时放；在落点上方够高就靠滑翔过去，免得推着冲过头。
        // 进近中几乎停住、推演落点偏出 STALL_MISS 以上（滑不过去）也放：原来进近一律不放，兵悬在 10 格外慢慢沉到落点平面才放，
        // 这时太低、冲过平台落不下来（AC-END-1 ① 11-17：推演偏 9.5 格仍不放，来回冲过平台到超时）
        boolean stalledMiss = course != null && hv < 0.4 && (!course.complete() || course.miss() > STALL_MISS);
        boolean rocket = !s.self.usingItem && (inheritedFirework == null || !inheritedFirework.pending()) && !d.rocketBoost && d.fireworkSlot >= 0 && (!approach || stalledMiss) && dist > 2 && yawErr < 25 && now - rocketAt >= rocketGap
                && (above < 1 || hv < 0.4);
        Intent use = Intent.of(mount).put(Channel.MOUSE_R, rocket ? Button.CLICK : Button.RELEASE);
        if (rocket) use.put(Channel.HOTBAR, new HotbarSlot(d.fireworkSlot));
        out.submit(use);
        if ((now - phaseAt) % 5 == 0)
            listener.event(String.format(Locale.ROOT, "void glide goal %s dist %.1f above %.1f hv %.2f yawErr %.0f pitch %.0f wantedPitch %.0f approach %s landing %s predictedComplete %s predictedMiss %.2f predictedSteps %d boost %s rockets %d", voidGoal, dist, above, hv, yawErr, s.self.pitch, pitch, approach, landing, course != null && course.complete(), course == null ? Double.NaN : course.miss(), course == null ? 0 : course.steps(), d.rocketBoost, d.fireworks), s);
        if(admission!=null&&(now-phaseAt)%5==0)listener.event(String.format(Locale.ROOT,"void steering admission descend %s closing %.3f radialTicks %.2f early %s",admission.descend(),admission.closing(),admission.radialTicks(),early),s);
        if (rocket) {
            if (inheritedFirework != null) inheritedFirework.submit(now,s.mace.rocketStock,d.fireworkFlight,s.self.fireworkBoostLeft>0);
            rocketAt = now;
            listener.event(String.format(Locale.ROOT, "void rocket dist %.1f above %.1f hv %.2f", dist, above, hv), s);
        }
    }

    // ---------------- 失足自救（AC-FALL-4..7、AC-WEIGHT-1..3） ----------------

    private static boolean exhaustedGlideGoal(Snapshot s,Vec3 goal){
        return s.self.gliding&&s.descend.wearingElytra&&s.descend.elytraUsable
                &&s.self.pos.y()<goal.y()&&s.descend.fireworks<=0&&s.mace.rocketStock<=0
                &&!s.descend.rocketBoost&&s.self.fireworkBoostLeft<=0
                &&!Ballistics.glideReach(goal.sub(s.self.pos).horizontalLength(),goal.y()+1-s.self.pos.y(),0,s.descend.fireworkFlight);
    }

    public static boolean rescueNeeded(Snapshot s) {
        DescendView d = s.descend;
        return d.probed && d.falling && !s.self.onGround && s.self.vel.y() < 0 && !d.explosionLift && !s.self.gliding && !s.self.vehicle && !Double.isNaN(d.groundY)
                && d.fallDamage >= RESCUE_FRAC * s.self.hp;
    }

    /** 各做法权重 = 每兵 fallRescue.unit.*（出兵时抽，没有就用基础权重 fallRescue.w.*）；选招三步：去掉用不了的、只留最高整数档、同档按权重抽；空集为 null */
    Method rescueChoice(SkillContext c) {
        double[] w = rescueWeights(c);
        boolean[] ok = new boolean[RESCUE.length];
        int[] tier = new int[RESCUE.length];
        for (int i = 0; i < ok.length; i++) {
            ok[i] = rescueUsable(RESCUE[i], c);
            tier[i] = selTier(RESCUE[i], c);
        }
        int k = io.github.noncontextual.playerecho.brain.core.TierPick.pick(w, ok, tier, io.github.noncontextual.playerecho.brain.skill.Proficiency.k(c.habit), c.rng);
        return k < 0 ? null : RESCUE[k];
    }

    static double[] rescueWeights(SkillContext c) {
        double[] w = new double[RESCUE.length];
        for (int i = 0; i < w.length; i++) w[i] = c.habit.num("fallRescue.unit." + RESCUE_KEYS[i], c.habit.num("fallRescue.w." + RESCUE_KEYS[i], 0));
        return w;
    }

    /** 物理 / 物品窗口走 FallRescue（情境层同一份，R1126 A3）；这里只叠每兵参数与让给 airRecovery 的条件 */
    boolean rescueUsable(Method m, SkillContext c) {
        Snapshot s = c.snap;
        if (params(m, c) == null || !FallRescue.usable(way(m), s)) return false;
        return switch (m) {
            case WIND, ELYTRA -> !airRecoveryHasGear.test(s);
            default -> true;
        };
    }

    static FallRescue.Way way(Method m) {
        return switch (m) {
            case STEER -> FallRescue.Way.STEER;
            case WATER -> FallRescue.Way.WATER;
            case BLOCK -> FallRescue.Way.BLOCK;
            case WIND -> FallRescue.Way.WIND;
            case ELYTRA -> FallRescue.Way.ELYTRA;
            case PEARL -> FallRescue.Way.PEARL;
        };
    }

    /** 快捷栏里第一种减伤方块 */
    static String clutch(Snapshot s) {
        return FallRescue.clutch(s);
    }

    private void beginRescue(Method m, SkillContext c) {
        Snapshot s = c.snap;
        begin(m, c);
        rescue = true;
        standing = false;
        airDelay = 0;
        // 每一次尝试从头记"解丢了几 tick"、从头找解（虚空与失足都从这里进）
        pearlLost = 0;
        voidYaw = Double.NaN;
        clutchItem = clutch(s);
        Vec3 v = s.self.vel;
        double hv = Math.hypot(v.x(), v.z()), yaw = Math.toRadians(s.self.yaw);
        double gx = hv > 0.05 ? v.x() / hv : -Math.sin(yaw), gz = hv > 0.05 ? v.z() / hv : Math.cos(yaw);
        glideGoal = new Vec3(s.self.pos.x() + gx * 16, Double.isNaN(s.descend.groundY) ? s.self.pos.y() : s.descend.groundY, s.self.pos.z() + gz * 16);
        enter(m == Method.ELYTRA && !s.descend.wearingElytra ? Phase.EQUIP : Phase.FALL, s);
    }

    boolean usable(Method m, SkillContext c) {
        Snapshot s = c.snap;
        DescendView d = s.descend;
        if (!d.probed) return false;
        if (m == Method.STEER || m == Method.BLOCK) return false;
        ProfParams tp = params(m, c);
        if (tp == null) return false;
        return switch (m) {
            // 扔了会不会死是唯一的血量可行性（RouteParams.pearlSurvives，作者 11-20）；留多少血归选路风险项（Descents 的落地伤害折 tick）
            case PEARL -> ready(s, ItemCounts.Item.PEARL)
                    && io.github.noncontextual.playerecho.brain.control.route.RouteParams.pearlSurvives(s.self.hp + s.self.absorption, pearlDamage(d))
                    && (standThrow(s, tp) || d.hasExit);
            case WIND -> ready(s, ItemCounts.Item.WIND) && d.hasExit;
            case WATER -> ItemCounts.of(s).inHotbar(ItemCounts.Item.WATER_BUCKET) && d.waterAllowed && d.hasExit && d.exitSolid && !d.exitWater;
            case ELYTRA -> (s.inv.slotOf(ItemIds.ELYTRA) >= 0 || d.elytraSlot >= 0 || d.wearingElytra) && d.elytraUsable && (d.hasExit || takeoffReady(s));
            case STEER, BLOCK -> false;
        };
    }

    /** 掉进虚空的救命珍珠不看 pearl.minHpAfter：扔完还活着（剩血 > 0）就扔，不扔必死（作者 11-20） */
    static boolean rescuePearlHp(Snapshot s, DescendView d) {
        return FallRescue.pearlHp(s);
    }

    /** 在快捷栏且不在冷却（ItemCounts 的快捷栏口径） */
    private static boolean ready(Snapshot s, ItemCounts.Item i) {
        ItemCounts n = ItemCounts.of(s);
        return n.inHotbar(i) && !n.cooling(i);
    }

    /** 原地起飞：站在地上、快捷栏有推进烟花（带星的烟花推不动，11-20 起不算） */
    static boolean takeoffReady(Snapshot s) {
        return s.self.onGround && s.descend.takeoffClear && ItemCounts.of(s).inHotbar(ItemCounts.Item.FIREWORK); // replay_fix_1121 A3
    }

    private boolean takeoff, rocketed;
    static final int BOOST_TICKS = 14;

    /** 站着扔：脚下是地面、不在门里、有落点且在这一档的射程内 */
    private static boolean standThrow(Snapshot s, ProfParams tp) {
        DescendView d = s.descend;
        if (!d.hasPearl || d.inPortal || !s.self.onGround) return false;
        // 远投（DescendProbe.far）按弹道推演定的角度扔，不受站扔射程限制；档位的误差照常加在角度上
        if (d.pearlFar) return true;
        Vec3 to = d.pearlAt.sub(s.self.eye);
        return to.horizontalLength() <= tp.need("pearl.range");
    }

    static double pearlDamage(DescendView d) {
        return FallRescue.pearlDamage(d);
    }

    private int atomTier(Method m, SkillContext c) {
        if (m.atom == null) return 0;
        return (int) Math.max(0, Math.min(3, c.habit.num("tier." + m.atom, 0)));
    }

    private ProfParams params(Method m, SkillContext c) {
        return m.atom == null ? tiers.at(0) : TierLerp.of(tiers, c.habit, m.atom, 0, 3);
    }

    private void begin(Method m, SkillContext c) {
        Snapshot s = c.snap;
        DescendView d = s.descend;
        method = m;
        tier = atomTier(m, c);
        p = params(m, c);
        started = s.tick;
        hpStart = s.self.hp + s.self.absorption;
        step = count = tries = 0;
        plannedTick = supportedAt = Long.MIN_VALUE;
        flared = jumpHeld = landed = clicked = swapGaveUp = timedOut = false;
        invDenied = clickDenied = false;
        pending = null;
        waterAt = null;
        waterYaw = Double.NaN;
        plan = null;
        planAt = Long.MIN_VALUE;
        path.clear();
        path.addAll(d.path);
        pathIdx = 0;
        exit = d.exit;
        exitLand = Double.isNaN(d.exitLandY) ? null : new Vec3(d.exit.x(), d.exitLandY, d.exit.z());
        startY = s.self.pos.y();
        pearls = s.inv.count(ItemIds.PEARL);
        var rng = c.rng;
        errYaw = sd("pearlThrow.aimSd") * rng.nextGaussian();
        errPitch = sd(m == Method.WIND ? "windThrow.pitchSd" : "pearlThrow.aimSd") * rng.nextGaussian();
        settle = draw("pearl.settle", 1, c);
        airDelay = draw("pearl.airDelay", 1, c);
        timingErr = (int) Math.round(sd(m == Method.WATER ? "water.timingSd" : "wind.timingSd") * rng.nextGaussian());
        openDelay = draw("glide.openDelay", 1, c);
        // 拉起误差只往早里偏：拉晚了在规划余量（2 格）吃掉一半以上时就摔（GameTest 种子 205 档 1 拉晚到无解，掉 2.2 血）
        flareErr = Math.abs(sd("glide.flareSd") * rng.nextGaussian());
        pickupDelay = draw("water.pickupDelay", 2, c);
        ProfParams sp = TierLerp.of(tiers, c.habit, "armorSwap", 0, 3);
        clickGap = sp == null ? 4 : drawFrom(sp, "armorSwap.clickGap", 2, c);
        landDelay = sp == null ? 6 : drawFrom(sp, "armorSwap.landDelay", 2, c);
        // AC-FALL-8（作者 10-29）：有出口时一律走下边缘、离地后朝脚下扔；站着朝远处落点扔只在没有出口（脚下不安全）时兜底
        // 远投够得着就站着扔（真人能直接扔下去就不会先走到边上跳），近处才是有出口时走出去跳
        standing = m == Method.PEARL && (!d.hasExit || d.pearlFar) && standThrow(s, p);
        // 带烟花就原地起飞（作者 11-15「然后鞘翅也是，飞一飞很难吗」：真人跳起来、开鞘翅、放一发烟花就起来了，不用先走到边上跳下去——
        // 录像回放里带鞘翅的指挥官全在走向出口，和别人挤在同一段边上走不出去）
        takeoff = m == Method.ELYTRA && takeoffReady(s);
        rocketed = false;
        if (m == Method.ELYTRA) {
            chestBefore = s.self.chestSlot;
            fromHotbar = s.inv.slotOf(ItemIds.ELYTRA) >= 0;
            invSlot = fromHotbar ? -1 : d.elytraSlot;
            enter(d.wearingElytra ? Phase.WALK : Phase.EQUIP, s);
        } else {
            enter(standing ? Phase.AIM : Phase.WALK, s);
        }
        listener.started(m, tier, s);
    }

    private double sd(String key) {
        return p == null ? 0 : p.need(key);
    }

    private int draw(String key, int fallback, SkillContext c) {
        return p == null ? fallback : drawFrom(p, key, fallback, c);
    }

    private static int drawFrom(ProfParams pp, String key, int fallback, SkillContext c) {
        try {
            return (int) Math.max(0, Math.round(pp.dist(key).sample(c.rng)));
        } catch (IllegalArgumentException e) {
            return fallback;
        }
    }

    private void enter(Phase ph, Snapshot s) {
        lastAimErr = Double.POSITIVE_INFINITY;
        if (ph == Phase.FALL) fallYaw = s.self.yaw + errYaw;
        phase = ph;
        if (ph == Phase.SWAPBACK) supportedAt = down(s) && !s.self.gliding ? s.tick : Long.MIN_VALUE;
        phaseAt = s.tick;
        step = 0;
        equipTxn = null;
        count = 0;
        listener.event(ph.name().toLowerCase(Locale.ROOT), s);
    }

    /**
     * 失败收尾：背包开着、或鞘翅穿在身上（原来穿胸甲）时先进 CLEANUP，关界面、落地后换回胸甲，最后报 o；否则直接结束
     */
    private void bail(Outcome o, Snapshot s) {
        DescendView d = s.descend;
        boolean swap = method == Method.ELYTRA && d.wearingElytra && chestBefore != null && !ItemIds.ELYTRA.equals(chestBefore) && !swapGaveUp;
        if (d.screenOpen || swap) {
            pending = o;
            enter(Phase.CLEANUP, s);
        } else {
            finish(o, s);
        }
    }

    private void cleanup(SkillRun mount, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        DescendView d = s.descend;
        keys(mount, out, 0, false);
        if (d.screenOpen) {
            if (s.tick - phaseAt > 100) {
                finish(pending, s);
                return;
            }
            // 关不掉（被更高优先级抢了通道）就每 tick 再关
            inv(mount, out, InvOp.CLOSE);
            return;
        }
        boolean swap = method == Method.ELYTRA && d.wearingElytra && chestBefore != null && !ItemIds.ELYTRA.equals(chestBefore) && !swapGaveUp;
        if (!swap) {
            finish(pending, s);
        } else if (down(s)) {
            mark = s.tick - landDelay;
            enter(Phase.SWAPBACK, s);
        } else {
            hand(mount, out, null, Button.RELEASE);
        }
    }

    private void finish(Outcome o, Snapshot s) {
        if (pending != null && o == Outcome.LANDED) o = pending;
        double loss = hpStart - (s.self.hp + s.self.absorption);
        listener.finished(method, o, loss, s.tick - started, s);
        // replay_fix_1121 A3
        if (!rescue && !voidMode && o != Outcome.ABORTED) chooser.ended(method, o == Outcome.PEARLED || o == Outcome.YIELD_DIVE || startY - s.self.pos.y() >= 1, s);
        if (rescue && !voidMode && o == Outcome.FAILED && !down(s)) {
            // 失足自救这一次没成（珍珠没送上去 / 解丢了）：还在空中就按此刻用得上的做法重选（design/fall_rescue.md §4；AC-FALL-7 的"一次下落一次非空选择"管的是
            // 同一种做法不在空中反复抽签，不是做失败了干等着摔）。不把做法整个划掉：珍珠用不用得上每 tick 按探针的解重判（没送上去的落点探针跳过、扔过之后有原版冷却），
            // 回去的那层够不着了、往下的解晚 20–30 tick 才出来（ac_fall_sky_road 逐 tick），划掉珍珠就只剩图腾
            rescueDecided = false;
        }
        phase = Phase.IDLE;
        rescue = false;
        if (voidMode && !down(s)) {
            // 还悬在空中（珍珠没送上去、滑翔断了没救回来）：已经反应过了，下一 tick 起按当时的可用做法再选
            voidDecided = false;
            voidSeen = s.tick - 1000;
        }
        voidMode = false;
        voidSneak = false;
        active = false;
        cooldownUntil = s.tick + AFTER;
        wantedSince = -1;
    }

    // ---------------- 输入 ----------------

    private static void look(SkillRun mount, IntentSink out, Vec3 at) {
        out.submit(Intent.of(mount).put(Channel.LOOK, new Aim(at)));
    }

    /** 从眼睛朝 (yaw, pitch) 方向 8 格的点：Aim 换算回来就是这组角 */
    private static Vec3 along(Snapshot s, double yaw, double pitch) {
        return s.self.eye.add(Ballistics.direction(yaw, Math.max(-90, Math.min(90, pitch))).scale(8));
    }

    private void keys(SkillRun mount, IntentSink out, int forward, boolean jump) {
        out.submit(Intent.of(mount).put(Channel.MOVE_PLANAR, new Move(forward, 0)).put(Channel.SPRINT, false).put(Channel.SNEAK, voidSneak)
                .put(Channel.JUMP, jump));
    }

    /** 拿着 item（物品 id，执行时查快捷栏格），右键 button（RELEASE = 不按） */
    private static void hand(SkillRun mount, IntentSink out, String item, Button button) {
        Intent it = Intent.of(mount).put(Channel.MOUSE_R, button);
        if (item != null) it.put(Channel.HOTBAR, item);
        out.submit(it);
    }

    private static void inv(SkillRun mount, IntentSink out, Object op) {
        out.submit(Intent.of(mount).put(Channel.HOTBAR, op).put(Channel.MOUSE_R, Button.RELEASE));
    }

    private double lastAimErr = Double.POSITIVE_INFINITY;

    private boolean aimed(Snapshot s, double yaw, double pitch) {
        double dy = Angles.wrapWithOffset(s.self.yaw - yaw);
        double dp = s.self.pitch - Math.max(-90, Math.min(90, pitch));
        // 低头接近 90° 时 yaw 差在屏幕上几乎看不出来，按 cos(pitch) 缩
        double err = Math.hypot(dy * Math.cos(Math.toRadians(s.self.pitch)), dp);
        boolean ok = err < AIM_TOL || err < AIM_NEAR && lastAimErr - err < 0.5;
        lastAimErr = err;
        return ok;
    }

    /** 地面、水或蛛网接住下落 */
    private static boolean down(Snapshot s) {
        return s.self.onGround || s.self.inWater || s.web.trapped;
    }

    /** 按当前速度推出的落地格中心与落地点 {格中心 x, 格中心 z, 落地点 x, 落地点 z}；不知道地面高度时 null */
    private static double[] landingCell(Snapshot s) {
        DescendView d = s.descend;
        if (Double.isNaN(d.groundY)) return null;
        Vec3 v = s.self.vel;
        int k = Ballistics.ticksToLand(s.self.pos.y() - d.groundY, v.y());
        if (k == Integer.MAX_VALUE) k = 0;
        // 空中不按键时水平速度每 tick × 0.91（LivingEntity.travelMidAir）：k tick 的位移 = v·(1 − 0.91^k) / 0.09
        double f = Ballistics.airDrift(k);
        double lx = s.self.pos.x() + v.x() * f, lz = s.self.pos.z() + v.z() * f;
        return new double[]{Math.floor(lx) + 0.5, Math.floor(lz) + 0.5, lx, lz};
    }

    /** 视线打到落点那一层时落在哪一格，和按当前速度推出的落地格是同一格 */
    private static boolean onLandingCell(Snapshot s) {
        double[] cell = landingCell(s);
        if (cell == null) return false;
        Vec3 eye = s.self.eye;
        Vec3 dir = Ballistics.direction(s.self.yaw, s.self.pitch);
        if (dir.y() >= -1e-3) return false;
        double t = (s.descend.groundY - eye.y()) / dir.y();
        double hx = eye.x() + dir.x() * t, hz = eye.z() + dir.z() * t;
        return Math.floor(hx) + 0.5 == cell[0] && Math.floor(hz) + 0.5 == cell[1];
    }

    /**
     * 跳下扔珍珠的 {yaw, pitch}（AC-FALL-8）：落点 = 出手这一刻自己的正下方；珍珠带着扔的人的水平速度，
     * 按飞行时间朝后偏一点抵消掉。解不出就竖直 88°
     */
    private double[] downAim(Snapshot s) {
        DescendView d = s.descend;
        Vec3 eye = s.self.eye, v = s.self.vel;
        double ty = Double.isNaN(d.exitLandY) ? d.groundY : d.exitLandY;
        if (Double.isNaN(ty)) return new double[]{fallYaw, 88};
        double dy = ty - (eye.y() - Ballistics.PEARL_EYE_DROP);
        double vh = Math.hypot(v.x(), v.z());
        if (vh < 0.02) return new double[]{fallYaw, 89.5};
        // 珍珠带着人的水平速度（沿扔向的分量 = −vh）：朝身后扔、解"沿扔向净位移 0"的俯仰，珍珠就落在出手点正下方
        double yaw = Ballistics.yawTo(-v.x(), -v.z());
        double pitch = Ballistics.pearlPitch(0.0, dy, -vh, v.y());
        if (Double.isNaN(pitch)) pitch = 89.5;
        return new double[]{yaw, Math.min(89.5, pitch)};
    }

    private static double height(Snapshot s) {
        DescendView d = s.descend;
        return Double.isNaN(d.groundY) ? Double.NaN : s.self.pos.y() - d.groundY;
    }

    // ---------------- 各阶段 ----------------

    /** 站着扔珍珠：拿珍珠、转到弹道角 + 误差，到位后再等 settle tick 右键 */
    private void aim(SkillRun mount, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        DescendView d = s.descend;
        double yaw = d.pearlYaw + errYaw, pitch = d.pearlPitch + errPitch;
        look(mount, out, along(s, yaw, pitch));
        if (aimed(s, yaw, pitch)) count++;
        boolean go = count > settle || s.tick - phaseAt > AIM_LIMIT;
        hand(mount, out, ItemIds.PEARL, go ? Button.CLICK : Button.RELEASE);
        // 右键被拒的话 PEARL_WAIT 下一 tick 回到这里重按
        if (go) throwPearl(s);
    }

    /**
     * 等珍珠：传送 = 自己的珍珠把自己传过去了（原版 EnderPearlEntity.onCollision 传送成功后才调 onLanding，EnderPearlEntityMixin 记成 Snapshot.Self.pearlTeleports），
     * 不看位移——原来按"这一 tick 位移 > 2 格"判，下落快过 2 格 / tick 时每 tick 都成立：扔出去下一 tick 就当送到了，落地记 PEARLED，重试与超时永远走不到。
     * 自己的珍珠出现过、又没了、也没传送 = 这发没送上去（撞在别处 / 掉进虚空）。传送了却又在往虚空 / 致命的地方掉（落在边上滑下去）、或没送上去：自救结束、下一 tick 重选
     */
    private void pearlWait(SkillRun mount, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        if (clickDenied && s.tick - mark <= 1) {
            // 扔的那一下没按出去（通道被抢）：回去重扔
            tries--;
            enter(standing ? Phase.AIM : Phase.FALL, s);
            if (!standing) phaseAt -= airDelay;
            return;
        }
        hand(mount, out, null, Button.RELEASE);
        if (s.self.ownPearls > 0) pearlSeen = true;
        if (!landed && s.self.pearlTeleports > teleportsAt) {
            landed = true;
            listener.event(String.format(Locale.ROOT, "teleport to %.1f %.1f %.1f v %.2f %.2f %.2f", s.self.pos.x(), s.self.pos.y(), s.self.pos.z(), s.self.vel.x(), s.self.vel.y(), s.self.vel.z()), s);
        }
        if (landed && down(s)) {
            finish(Outcome.PEARLED, s);
            return;
        }
        boolean lost = !landed && pearlSeen && s.self.ownPearls == 0;
        if (rescue && (landed && (s.descend.voidFall || !voidMode && rescueNeeded(s)) || lost || voidMode && !landed && s.tick - mark > VOID_PEARL_WAIT)) {
            listener.event(landed ? "pearl landed but still falling" : lost ? "pearl gone without a teleport" : "pearl wait timed out", s);
            // 落到了却站不住 / 撞在别处（弹道只查方块，挤在边上的队友也挡珍珠）：这一格本次下落不再瞄；超时的那发可能还在飞，不记
            if ((landed || lost) && thrownAt != null && pearlMisses.size() < MISS_CAP) pearlMisses.add(thrownAt);
            finish(Outcome.FAILED, s);
            return;
        }
        if (rescue && !landed && !pearlSeen && s.tick - mark > 3) {
            // 右键执行了却没有珍珠飞出去（冷却 / 被别的输入顶掉）：回下落段，按探针此刻的解再扔
            tries--;
            enter(Phase.FALL, s);
            return;
        }
        if (!landed && !standing && down(s) && s.tick - mark > 2) {
            // 跳下扔的珍珠没赶上：人先落地
            finish(Outcome.LANDED, s);
            return;
        }
        if (!landed && s.tick - mark > (standing && c.snap.descend.pearlFar ? Math.max(PEARL_WAIT, c.snap.descend.pearlTicks + 10) : PEARL_WAIT)) {
            if (standing && tries < PEARL_TRIES && s.inv.count(ItemIds.PEARL) > 0 && c.snap.descend.hasPearl) {
                errYaw = sd("pearlThrow.aimSd") * c.rng.nextGaussian();
                errPitch = sd("pearlThrow.aimSd") * c.rng.nextGaussian();
                enter(Phase.AIM, s);
            } else {
                bail(Outcome.FAILED, s);
            }
        }
    }

    /** 走向出口：转向路点、按 W（不疾跑），最后朝出口格走下去；离开地面且低于起点 0.5 格进入下落 */
    private void walk(SkillRun mount, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        Vec3 pos = s.self.pos;
        if (takeoff) {
            // 原地起飞：朝目标跳起来，离地后交给下落段开鞘翅（下落段在往下落时按空格），展开后滑翔段放一发烟花
            if (!s.self.onGround) {
                enter(Phase.FALL, s);
                fall(mount, c, out);
                return;
            }
            if (s.tick - phaseAt > WALK_LIMIT) {
                bail(Outcome.FAILED, s);
                return;
            }
            Vec3 g = s.descend.goal;
            look(mount, out, along(s, Ballistics.yawTo(g.x() - pos.x(), g.z() - pos.z()), -10));
            // 这一跳是飞行段的起点（计划内离地）：起跳闸与后果检查按飞行段放行，不当成靠边乱跳
            out.submit(Intent.of(mount).put(Channel.MOVE_PLANAR, new Move(1, 0)).put(Channel.SPRINT, false).put(Channel.SNEAK, false).put(Channel.JUMP, true)
                    .plan(io.github.noncontextual.playerecho.brain.core.MoveGuard.Plan.flight("descend.elytra:takeoff")));
            return;
        }
        if (!s.self.onGround && pos.y() < startY - 0.5) {
            enter(Phase.FALL, s);
            fall(mount, c, out);
            return;
        }
        if (s.tick - phaseAt > WALK_LIMIT) {
            bail(Outcome.FAILED, s);
            return;
        }
        while (pathIdx < path.size() && path.get(pathIdx).sub(pos).horizontalLength() < 0.35) pathIdx++;
        Vec3 to = pathIdx < path.size() ? path.get(pathIdx) : exit;
        Vec3 dir = to.sub(pos);
        if (dir.horizontalLength() < 0.05 && pathIdx >= path.size()) {
            // 已在出口格中心还没掉下去（边上有东西托着）：朝出口原方向再走
            dir = exit.sub(path.isEmpty() ? pos : path.get(path.size() - 1));
        }
        double yaw = Ballistics.yawTo(dir.x(), dir.z());
        boolean lastLeg = pathIdx >= path.size();
        // 跳下扔珍珠：最后一段（朝出口）就先低头，离地时已朝脚下瞄好（真人走到边上先低头）；原先平视走下去、离地后才转，转不到位就被「来不及 / 超时」兜底扔在 31°（AC-FALL-8，11-05 夜 [descend] 证据）
        double pitch = method == Method.WIND || method == Method.WATER ? 30 : method == Method.PEARL && lastLeg ? PEARL_PRETILT : 0;
        look(mount, out, along(s, yaw, pitch));
        // 只有最后一段（朝核过的出口）、且已大致面朝出口时才放开悬崖拦截（Drop）；路上走平台用普通按键（悬崖照拦），
        // 转身中先不走（AimModel 转头要几 tick，按着 W 转身会从别的边走下去，二审 #5）
        double off = Math.abs(Angles.wrapWithOffset(s.self.yaw - yaw));
        boolean last = lastLeg;
        Object move = !last ? new Move(off < 60 ? 1 : 0, 0) : off < 30 ? new Drop(1) : Move.NONE;
        Intent it = Intent.of(mount).put(Channel.MOVE_PLANAR, move).put(Channel.SPRINT, false).put(Channel.SNEAK, false).put(Channel.JUMP, false);
        if (move instanceof Drop) it.plan(exitLand != null ? io.github.noncontextual.playerecho.brain.core.MoveGuard.Plan.land(exitLand, "descend." + method.key())
                : io.github.noncontextual.playerecho.brain.core.MoveGuard.Plan.flight("descend." + method.key() + ":noLand"));
        out.submit(it);
        holdItem(mount, out);
    }

    /** 走出去时手上拿的：风弹、水桶、珍珠（跳下扔）；鞘翅不用拿 */
    private void holdItem(SkillRun mount, IntentSink out) {
        String item = switch (method) {
            case WIND -> ItemIds.WIND;
            case WATER -> ItemIds.WATER_BUCKET;
            case PEARL -> ItemIds.PEARL;
            case ELYTRA, STEER -> null;
            case BLOCK -> clutchItem;
        };
        hand(mount, out, item, Button.RELEASE);
    }

    private void fall(SkillRun mount, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        // 自救最初 2 tick 的着地标志可能滞后，入网则立即交接
        if (down(s) && (s.web.trapped || !rescue || s.tick - started >= 2)) {
            landedAfterFall(s);
            if (phase == Phase.SWAPBACK) equip(mount, c, out, false);
            return;
        }
        long now = s.tick;
        int air = (int) (now - phaseAt);
        if (method != Method.ELYTRA && method != Method.STEER) keys(mount, out, 0, false);
        switch (method) {
            case STEER -> steer(mount, s, out);
            case PEARL -> {
                // 失足 / 虚空自救：探针按落点推演解出的珍珠（回起跳那一层优先，回不去往下；design/fall_rescue.md §2）
                if (rescue) {
                    solvedPearl(mount, c, out, air);
                    return;
                }
                // 跳下扔：离地 airDelay tick 后朝出口下方核过的落点扔，按当时的速度求弹道（审计 #3）；身体还碰着传送门不扔（#2）
                // 档 0 = 竖直往下扔（ATOMS pearlThrow 档 0）；档 ≥ 1 求弹道打核过的落点
                double[] a = tier == 0 ? new double[]{fallYaw, 88} : downAim(s);
                double pitch = a[1] + errPitch, yaw = a[0] + errYaw;
                look(mount, out, along(s, yaw, pitch));
                // 再不扔就来不及：按要瞄的俯仰算（珍珠落地要的 tick + 3 ≥ 人落地要的 tick）；这时也只在按此刻视角扔出去
                // 珍珠仍比人早落地时才不等瞄准到位。原来按此刻视角判来不及、来不及就照此刻视角扔：朝上看着时扔出的慢珍珠比人晚落地（录像 15_22_21）
                double h = height(s), vy = s.self.vel.y(), dy = -h - Ballistics.EYE + Ballistics.PEARL_EYE_DROP;
                int body = Double.isNaN(h) ? Integer.MAX_VALUE : Ballistics.ticksToLand(h, vy);
                double toPitch = Math.max(-90, Math.min(90, pitch));
                boolean late = body != Integer.MAX_VALUE && body <= Ballistics.pearlTicks(toPitch, dy, 0, vy) + 3;
                boolean usefulNow = Ballistics.pearlTicks(Math.max(-90, Math.min(90, s.self.pitch)), dy, 0, vy) + 1 < body;
                // 眼睛已经低于原来脚下那块的底面：珍珠不会砸在刚走出来的平台 / 门框底上（开发服实例：刚离开门 1 tick 就扔，珍珠落在门框底上）
                boolean clear = s.self.eye.y() < startY - 1.1;
                boolean go = step == 0 && air >= airDelay && clear && !s.descend.inPortal && (aimed(s, yaw, pitch) || late && usefulNow);
                hand(mount, out, ItemIds.PEARL, go ? Button.CLICK : Button.RELEASE);
                if (go) throwPearl(s);
            }
            case WIND, WATER, BLOCK -> {
                double h = height(s);
                if (plannedTick == Long.MIN_VALUE && s.self.vel.y() < 0 && !Double.isNaN(h)) {
                    int[] w = method == Method.WIND ? Ballistics.windWindow(h, s.self.vel.y()) : Ballistics.waterWindow(h, s.self.vel.y());
                    // 窗的中点（偶数宽取前一个：早一点还在窗里、晚了就落地了）+ 这一次的时机误差
                    plannedTick = w == null ? Long.MAX_VALUE : now + Math.max(0, (w[0] + w[1]) / 2 + timingErr);
                    listener.event("plan " + (w == null ? "none" : w[0] + ".." + w[1]) + " err " + timingErr, s);
                }
                double[] cell = method != Method.WIND ? landingCell(s) : null;
                if (cell != null && Double.isNaN(waterYaw)) {
                    // 放水的朝向在第一次推出落地格时定一次，之后不转（贴近正下方时朝向一变 AimModel 就按大角度甩）：从推出的落地点朝格中心。
                    // 低头接近 90° 时准星打在脚下往前 r 处，往上的误差被 90° 截住，往下能容到视线穿出这一格；朝着格中心看，
                    // 穿出前的那段最长。10-26 前朝向沿用走出去的方向，落点离前方格边近时准星一漂就到隔壁格，
                    // 下面的准星门整段不放行（GameTest 种子 204 档 3 六次里两次）
                    double dx = cell[0] - cell[2], dz = cell[1] - cell[3];
                    waterYaw = Math.hypot(dx, dz) > 0.1 ? Ballistics.yawTo(dx, dz) + errYaw : fallYaw;
                }
                look(mount, out, along(s, Double.isNaN(waterYaw) ? fallYaw : waterYaw, 90 - Math.abs(errPitch)));
                if (clickDenied) clicked = false;
                // 计划那一 tick 或之后第一次决策（宿主跳过决策 / 右键被拒时不丢这一下，审计 #4）；
                // 放水还要准星落在自己要落下的那一格上（视角经 AimModel 有漂移，看偏了水放到旁边一格等于没放）
                boolean go = !clicked && now >= plannedTick && (method == Method.WIND || onLandingCell(s));
                hand(mount, out, method == Method.WIND ? ItemIds.WIND : method == Method.WATER ? ItemIds.WATER_BUCKET : clutchItem, go ? Button.CLICK : Button.RELEASE);
                if (go) {
                    clicked = true;
                    if (!Double.isNaN(s.descend.groundY)) waterAt = new Vec3(Math.floor(s.self.pos.x()) + 0.5, s.descend.groundY + 0.5, Math.floor(s.self.pos.z()) + 0.5);
                    listener.event("click h=" + String.format(Locale.ROOT, "%.2f", h), s);
                }
            }
            case ELYTRA -> {
                if (s.self.gliding) {
                    enter(Phase.GLIDE, s);
                    glide(mount, c, out);
                    return;
                }
                // 离地、开始下落后 openDelay tick 按一下空格；3 tick 没展开再按。原地起飞只跳起一格多高，等不起 openDelay：一过顶点就按
                boolean press = (s.self.vel.y() < 0 || voidMode) && (air >= openDelay || takeoff && air >= 2) && !jumpHeld && (count == 0 || now - mark >= 3);
                if (press) {
                    count++;
                    mark = now;
                }
                jumpHeld = press;
                keys(mount, out, 0, press);
                look(mount, out, along(s, s.self.yaw, 0));
            }
        }
    }

    /**
     * 拐进水里（AC-FALL-5）：朝水面中心看，按剩余下落 tick 推"现在松键会落在哪"，离水面中心差 0.1 格以上就朝差的方向按方向键（差 0.2 格时身体边缘会刚好压在池沿上）
     * （空中加速度 0.0196、阻力 0.91）。落地 / 入水由 fall() 收尾
     */
    private void steer(SkillRun mount, Snapshot s, IntentSink out) {
        Vec3 w = s.descend.waterNear != null ? s.descend.waterNear : glideGoal;
        if (s.descend.waterNear != null) glideGoal = w;
        double h = height(s);
        int k = Double.isNaN(h) ? 0 : Ballistics.ticksToLand(h, s.self.vel.y());
        if (k == Integer.MAX_VALUE) k = 0;
        // 现在松键滑到落地的落点（两个方向都算：推下来时沿推力方向的惯性也要抵掉），差多少就朝差的方向按
        double f = Ballistics.airDrift(k);
        double ex = w.x() - (s.self.pos.x() + s.self.vel.x() * f), ez = w.z() - (s.self.pos.z() + s.self.vel.z() * f), err = Math.hypot(ex, ez);
        double dx = w.x() - s.self.pos.x(), dz = w.z() - s.self.pos.z();
        look(mount, out, along(s, Math.hypot(dx, dz) > 0.2 ? Ballistics.yawTo(dx, dz) : s.self.yaw, 30));
        // 世界方向交给输入层按当前朝向量化成 WASD：转头没到位时用 A / D / 斜向，不等转身
        Object move = err < 0.1 ? Move.NONE : new io.github.noncontextual.playerecho.brain.core.Steer(ex / err, ez / err);
        out.submit(Intent.of(mount).put(Channel.MOVE_PLANAR, move).put(Channel.SPRINT, false).put(Channel.SNEAK, false).put(Channel.JUMP, false));
    }

    private void landedAfterFall(Snapshot s) {
        switch (method) {
            case WATER -> {
                if (clicked && (s.self.inWater || s.descend.groundWater)) {
                    mark = s.tick;
                    enter(Phase.PICKUP, s);
                } else {
                    finish(Outcome.LANDED, s);
                }
            }
            case ELYTRA -> {
                mark = s.tick;
                enter(Phase.SWAPBACK, s);
            }
            default -> finish(Outcome.LANDED, s);
        }
    }

    /** 收水：落地后等 pickupDelay，低头对准脚下水源，选空桶右键；背包重新有水桶就完 */
    private void pickup(SkillRun mount, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        keys(mount, out, 0, false);
        if (s.inv.slotOf(ItemIds.WATER_BUCKET) >= 0 && s.tick > mark + pickupDelay) {
            finish(Outcome.LANDED, s);
            return;
        }
        if (s.tick - phaseAt > pickupDelay + 20 || s.inv.slotOf(ItemIds.BUCKET) < 0) {
            finish(Outcome.LANDED, s);
            return;
        }
        Vec3 src = s.descend.waterSource != null ? s.descend.waterSource : waterAt;
        if (src != null) look(mount, out, src);
        else look(mount, out, along(s, s.self.yaw, 90));
        boolean go = s.tick >= mark + pickupDelay && (s.tick - mark - pickupDelay) % 4 == 0;
        hand(mount, out, ItemIds.BUCKET, go ? Button.CLICK : Button.RELEASE);
        if (go) listener.event("pickup click pitch=" + Math.round(s.self.pitch) + " lastUse=" + s.report.use + " inWater=" + s.self.inWater, s);
    }

    /**
     * 穿上（wear = true）/ 换回（false）鞘翅：快捷栏 → 选中右键（身上的换到手上那一格）；背包 → 开界面，点鞘翅 / 胸甲所在格、点胸甲槽、
     * 点回原格，关界面。两次点之间隔 clickGap。换回在落地后 landDelay tick 开始；原来没穿胸甲就不换回
     */
    private void equip(SkillRun mount, SkillContext c, IntentSink out, boolean wear) {
        Snapshot s = c.snap;
        DescendView d = s.descend;
        long now = s.tick;
        if (!wear) {
            if (!down(s)) supportedAt = Long.MIN_VALUE;
            else {
                // Keep the receiver's body until support and the native end of gliding settle.
                voidSneak = true;
                keys(mount, out, 0, false);
                look(mount, out, along(s, s.self.yaw, -10));
                if (s.self.gliding) supportedAt = Long.MIN_VALUE;
                else if (supportedAt == Long.MIN_VALUE) supportedAt = now;
                if (s.self.gliding || now - supportedAt < landDelay) {
                    hand(mount, out, null, Button.RELEASE);
                    return;
                }
            }
        }
        if (!wear && !down(s)) {
            // A single support frame is not permission to remove the wing after sliding off.
            // Complete an already-held cursor transaction first; never reset the rescue budget.
            if (d.screenOpen && s.inv.cursorEmpty) {
                keys(mount, out, 0, false);
                look(mount, out, along(s, s.self.yaw, -10));
                inv(mount, out, InvOp.CLOSE);
                return;
            }
            if (!d.screenOpen) {
                if (!s.inv.cursorEmpty || s.inv.slotLock > 0) {
                    keys(mount, out, 0, false);
                    look(mount, out, along(s, s.self.yaw, -10));
                    hand(mount, out, null, Button.RELEASE);
                    return;
                }
                invDenied = clickDenied = false;
                if (!d.wearingElytra && d.elytraUsable && hasElytra(s)) {
                    fromHotbar = s.inv.slotOf(ItemIds.ELYTRA) >= 0;
                    invSlot = fromHotbar ? -1 : d.elytraSlot;
                    enter(Phase.EQUIP, s);
                    equip(mount, c, out, true);
                } else if (s.self.gliding && d.wearingElytra) {
                    enter(Phase.GLIDE, s);
                    glide(mount, c, out);
                } else {
                    enter(Phase.FALL, s);
                    phaseAt -= openDelay;
                    fall(mount, c, out);
                }
                return;
            }
            if (chestBefore == null || ItemIds.ELYTRA.equals(chestBefore)) {
                keys(mount, out, 0, false);
                look(mount, out, along(s, s.self.yaw, -10));
                return;
            }
        }
        if (!wear && (chestBefore == null || ItemIds.ELYTRA.equals(chestBefore))) {
            hand(mount, out, null, Button.RELEASE);
            finish(Outcome.LANDED, s);
            return;
        }
        if (!wear && voidMode) voidSneak = true;
        if (!wear && now < mark + landDelay) {
            keys(mount, out, 0, false);
            hand(mount, out, null, Button.RELEASE);
            return;
        }
        // 换回：胸甲槽确实又是原来那件（不只是"不是鞘翅"：胸甲留在光标上被关界面塞到别处时，脱下鞘翅会让胸甲槽空着，二审 #4）
        boolean done = wear ? d.wearingElytra : !d.wearingElytra && chestBefore.equals(s.self.chestSlot);
        if (done && !d.screenOpen) {
            if (wear) enter(rescue || !down(s) ? Phase.FALL : Phase.WALK, s);
            else finish(Outcome.LANDED, s);
            return;
        }
        if (now - phaseAt > 120) {
            if (!wear) swapGaveUp = true;
            bail(Outcome.FAILED, s);
            return;
        }
        if (invDenied && equipTxn == null) {
            // 上一 tick 的背包操作没执行：回到那一步重做
            step = prevStep;
            mark = now - clickGap;
        }
        // 平视（准星别对着箱子之类会被右键打开的方块）
        look(mount, out, along(s, s.self.yaw, -10));
        keys(mount, out, 0, false);
        // 换回时按胸甲现在在哪儿走：快捷栏 → 选中右键；背包 → 界面里点它所在的格（不靠穿上时记住的原格）
        boolean hotbar = wear ? fromHotbar : d.chestplateHotbar >= 0 || d.chestplateSlot < 0 && fromHotbar;
        if (!wear && d.chestplateSlot >= 0 && step == 0) invSlot = d.chestplateSlot;
        if (hotbar) {
            String item = wear ? ItemIds.ELYTRA : chestBefore;
            boolean go = now - mark >= clickGap;
            hand(mount, out, item, go ? Button.CLICK : Button.RELEASE);
            if (go) mark = now;
            return;
        }
        // 取物原子（hotbar_v2 §2，唯一的开背包换物入口）：点原格 → 点胸甲槽 → 点回原格（原来空着胸甲槽，最后一下光标空、格空，执行器不点），整套 inv.fetchTicks tick
        if (equipTxn == null) {
            if (d.screenOpen) {
                // 别的界面没关（上一次事务被放弃、清理没做完）：先关再开新的事务
                hand(mount, out, null, Button.RELEASE);
                inv(mount, out, InvOp.CLOSE);
                return;
            }
            int back = invSlot;
            if (wear && stageChestHotbar.getAsBoolean() && s.mace.column && s.mace.emptySlot >= 0) back = 36 + s.mace.emptySlot;
            if (invSlot < 9 || back < 9) {
                // 没有界面格可点（原来的事务里负格号的点击执行器本就不点）：这一 tick 不交事务
                hand(mount, out, null, Button.RELEASE);
                return;
            }
            equipTxn = io.github.noncontextual.playerecho.brain.control.Fetch.toChest(invSlot, back, io.github.noncontextual.playerecho.brain.control.Fetch.ticks(c.habit),
                    wear ? "elytra" : "chestplate", null).txn();
            // 事务交出去之后不再是"走出去之前"（preJump：step == 0），照旧不可让出
            step = 1;
        }
        if (equipTxn.result() == null) {
            inv(mount, out, equipTxn);
            return;
        }
        // 结束（成功由下一 tick 的 done 观察确认；失败 / 前提没了下一 tick 按现状重建事务，120 tick 总时限照旧）
        equipTxn = null;
        step = 0;
        hand(mount, out, null, Button.RELEASE);
    }

    /**
     * 滑翔（DESCEND.md §4.4）：档 0 一直看着目标落点、不拉起；档 ≥ 1 每 4 tick 规划俯冲角，到"最晚安全拉起高度 + 0.5 + 误差"拉起；
     * 前方被挡立即拉起。落地后换回胸甲
     */
    private void glide(SkillRun mount, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        DescendView d = s.descend;
        if (down(s)) {
            mark = s.tick;
            enter(Phase.SWAPBACK, s);
            equip(mount, c, out, false);
            return;
        }
        if (!s.self.gliding && s.tick - phaseAt > 2) {
            // 半空里滑翔断了（擦到东西）：回下落段再按空格
            enter(Phase.FALL, s);
            phaseAt -= openDelay;
            return;
        }
        if (voidMode) {
            voidGlide(mount, c, out);
            return;
        }
        if (diveHook.dive(s)) {
            finish(Outcome.YIELD_DIVE, s);
            return;
        }
        if(diveHook.pending(s)){yieldFallback(s,out);return;}
        if (takeoff && s.tick - phaseAt < BOOST_TICKS) {
            // 原地起飞刚展开：朝目标抬头放一发烟花爬出台面，再按平常的滑翔去目标
            Vec3 g0 = d.goal;
            look(mount, out, along(s, Ballistics.yawTo(g0.x() - s.self.pos.x(), g0.z() - s.self.pos.z()), -25));
            keys(mount, out, 0, false);
            if (!rocketed) {
                // 按推进烟花的格放（按物品 id 选会拿到带星的烟花，推不动）
                int rocket = s.inv.slotOf(ItemIds.FLIGHT_ROCKET);
                if (rocket >= 0) out.submit(Intent.of(mount).put(Channel.MOUSE_R, Button.CLICK).put(Channel.HOTBAR, new io.github.noncontextual.playerecho.brain.core.HotbarSlot(rocket)));
                else hand(mount, out, null, Button.RELEASE);
                rocketed = true;
            } else hand(mount, out, null, Button.RELEASE);
            return;
        }
        keys(mount, out, 0, false);
        hand(mount, out, null, Button.RELEASE);
        Vec3 pos = s.self.pos, v = s.self.vel;
        Vec3 goal = rescue ? glideGoal : d.goal;
        double gx = goal.x() - pos.x(), gz = goal.z() - pos.z();
        double dist = Math.hypot(gx, gz);
        double yaw = dist > 0.5 ? Ballistics.yawTo(gx, gz) : s.self.yaw;
        double h = height(s);
        double pitch;
        if (tier == 0 || Double.isNaN(h)) {
            double gy = Double.isNaN(d.groundY) ? goal.y() : d.groundY;
            pitch = Math.min(85, Ballistics.pitchTo(gx, gy - pos.y(), gz));
        } else {
            double hv = Math.hypot(v.x(), v.z());
            if (plan == null || s.tick - planAt >= 4) {
                plan = Ballistics.planGlide(h, hv, v.y(), s.self.fallDistance, s.self.pitch, dist, Ballistics.FLARE_MARGIN + flareErr);
                planAt = s.tick;
            }
            // 每 tick 再按当前实际俯仰、速度核一次"现在不拉，之后还拉得起来吗"（规划每 4 tick 一次，中间 AimModel 的漂移会让它过时）
            boolean late = false;
            if (!flared && plan != null) {
                double at = Ballistics.latestFlare(h, hv, v.y(), s.self.fallDistance, s.self.pitch, plan.dive());
                late = Double.isNaN(at) || h <= at + Ballistics.FLARE_MARGIN + flareErr;
            }
            if (!flared && (d.aheadBlocked || plan == null || h <= plan.flareAt() || late)) {
                flared = true;
                listener.event("flare h=" + String.format(Locale.ROOT, "%.1f", h) + (plan == null ? " (no safe plan)" : " plan dive " + plan.dive()), s);
            }
            pitch = flared ? v.y() > -0.2 ? Ballistics.SETTLE_PITCH : Ballistics.FLARE_PITCH : plan.dive();
        }
        look(mount, out, along(s, yaw, pitch));
    }
}
