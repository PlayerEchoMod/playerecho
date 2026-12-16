package io.github.noncontextual.playerecho.brain.skill.melee;

import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.Button;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Move;
import io.github.noncontextual.playerecho.brain.core.Range;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Steer;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.core.Dist;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.data.ProfParams;
import io.github.noncontextual.playerecho.brain.skill.Interruptibility;
import io.github.noncontextual.playerecho.brain.core.Purpose;
import io.github.noncontextual.playerecho.brain.skill.Skill;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;

import java.util.Set;

/**
 * 疾跑一击（docs/SKILLS.md §7.2 S）。出手段：出手前最多 wtapTicks tick 按住 W + 疾跑把疾跑续上，冷却到了、准星在目标上就出手。
 * 尾段（tail()，单独挂载、常驻）：出手那一 tick 起按本兵习惯（§8.6 tap.*）重置疾跑，最长 20 tick，不阻塞下一次出手的抽签。
 * 两段共用本实例的尾段计划（同一技能的两部分，每兵一个实例）。
 * 击退流控距（R4-10，design/v3_fixes_1105.md，作者 11-06「连续击退重要的在于控距」「冷却好就在触及边缘出手」）：被选中后对这个目标
 * 按本兵 knock.edge / knock.waitMargin 控距，走位全在尾段这一个挂载里出（knockKeys）：冷却没到出手点时停在等待圈 edge + waitMargin（眼→碰撞箱，触及外）
 * 前后微调不越过，横移方向读 Strafe；离出手 ≤ 从现在的速度疾跑走到边缘所需 tick 时 W + 疾跑进场，冷却没到不提前冲进边缘、到了边缘没出手也不再往里走（knockStep）；
 * 到点且出手那一 tick 的准星距离到了边缘（EdgeView.ahead，atEdge）才出手；重置尾段只在等待圈外或进场往前冲时才按回 W。6 格内续跑（continuesOutsideReach）不交给旧近战段疾跑直贴；对手持续在等待圈外 &gt; RELEASE_TICKS tick 放手照常追。
 */
public final class SprintHit extends MeleeSkill {
    private static final String WTAP = "wtap";
    /** 尾段放弃：重置时刻之后这么多 tick 还没续上疾跑 */
    private static final int TAIL_GIVE_UP = 10;
    static final int NO_RESET_TICKS = 20;

    /**
     * 重置做法（docs/SKILLS.md §4.7 重置与暴击做法总表）：W = 松 W；S = 按 S；SHIFT = 按住潜行（W、疾跑键照按）；SHIELD = 按住右键举副手盾（W、疾跑键照按）。
     * 1.21.11 客户端（字节码）：shouldStopSprinting 只看能不能疾跑 / 有没有前进输入 / 撞墙，潜行和用物品都**不会**停掉正在进行的疾跑，
     * 只挡开始疾跑（canStartSprinting 的 shouldSlowDown = 潜行姿态 / 爬行、isBlockedFromSprinting = 在用不许疾跑的物品）。
     * 所以 SHIFT / SHIELD 起作用要靠命中后服务端标志同步回客户端把客户端疾跑清掉的那一 tick（命中后下一 tick，ClientSprint.trackerSync）
     * 正好挡着重新开始疾跑，客户端停在非疾跑、tick 末发 STOP；松开后照常再疾跑发 START。按晚了（onset ≥ 2）就重置不了，同不重置
     */
    public enum Reset { W, S, SHIFT, SHIELD }

    /** 一次命中后的重置计划：noReset = 20 tick 内不重置；第 onset..onset+dur−1 tick 按做法 how 松 / 挡（side = 松 W 时同时按的 A/D），第 onset+dur tick 按回 W + 疾跑 */
    public record Plan(boolean noReset, boolean back, int side, int onset, int dur, Reset how) {
        public Plan(boolean noReset, boolean back, int side, int onset, int dur) {
            this(noReset, back, side, onset, dur, back ? Reset.S : Reset.W);
        }

        public int resprintAt() {
            return onset + dur;
        }
    }

    private Plan plan;
    /** 出手决策的 tick；k = 当前 tick − strikeTick（k = 0 与左键同一 tick 生效） */
    private long strikeTick;
    /**
     * 交出疾跑出手捆时抽的计划，出手确认执行（下一 tick 回报 EXECUTED 且打中实体）才替换 plan；没执行就丢掉，正在走的 plan 不受影响。
     * 被拒后同一出手重试（3 tick 内再交）沿用这份计划，不重抽
     */
    private Plan pending, retry;
    private long pendingTick = Long.MIN_VALUE, retryTick = Long.MIN_VALUE;
    private final Tail tail = new Tail();
    /** 拟人统计 / GameTest：各挡开始疾跑的做法按下的 tick 数 */
    public final java.util.Map<Reset, Integer> resets = new java.util.EnumMap<>(Reset.class);

    /** 疾跑重置的档表（skills/sprintHit.json）；null = 不按档调（测试夹具与改前行为） */
    private final io.github.noncontextual.playerecho.brain.skill.TierTable reset;

    public SprintHit(ProfParams aim) {
        this(aim, null);
    }

    public SprintHit(ProfParams aim, io.github.noncontextual.playerecho.brain.skill.TierTable reset) {
        super(aim);
        this.reset = reset;
    }

    @Override
    public String id() {
        return "sprintHit";
    }

    /** 挂载参数为 null = 本兵档 0 不会（TechniqueMounts，由 tier0Fallback 的 plainHit 顶上） */
    @Override
    public boolean ready(SkillContext c) {
        return c.prof != null && c.target() != null;
    }

    /** 尾段的常驻挂载（MAIN band，各捆 subPriority 1） */
    public Skill tail() {
        return tail;
    }

    /** 击退流：对手持续在等待圈外这么多 tick 就放手照常追 */
    static final int RELEASE_TICKS = 20;
    /** 原版地面疾跑：每 tick 加速度（疾跑移速 0.13，普通方块 0.6 滑度时地面系数为 1）与 tick 末水平速度保留比例（0.6 × 0.91） */
    static final double SPRINT_ACCEL = 0.13, FRICTION = 0.546;
    /** 往里冲的速度（tick 末速度朝对手的分量）超过这么多就按 S 刹住：松键靠摩擦还要滑约 速度 / (1 − 0.546) 格 */
    static final double BRAKE_SPEED = 0.1;
    /** 等待段离等待圈超过这么多格才疾跑跟上，近了只走 */
    static final double CATCH_UP = 1.0;
    /** SkillRun 参数：到点后等对手进边缘最多等到哪一 tick */
    private static final String EDGE_UNTIL = "edgeUntil";
    /** 控距的目标（−1 = 不在控距）、对手连续在等待圈外的 tick 数 */
    private int knockTarget = -1, knockOut;
    /** 上一 tick 控距时的 reachDist（§3 A 的放手计数） */
    private double knockLast = Double.NaN;
    /** §3 A：一 tick 至少追近这么多才算在追（格） */
    static final double CLOSING_MIN = 0.02;
    /** 出手段本 tick 算的离出手 tick 数（尾段同 tick 读；没有出手段在跑的 tick 尾段按冷却到 cooldownTarget 推算） */
    private int knockDue;
    private long knockDueAt = Long.MIN_VALUE;
    /** 击退流本 tick 交了出手捆（尾段这一 tick 保住 W + 疾跑，出手带疾跑）；进场锁在哪一次挥手之后（上次挥手的 tick，同一冷却周期内不退回等待圈） */
    private long knockClickAt = Long.MIN_VALUE, enteredAfter = Long.MIN_VALUE;

    @Override
    public SkillRun start(SkillContext c) {
        SkillRun r = super.start(c);
        Snapshot.EnemyView t = c.target();
        knockTarget = footwork != null && t != null && knockHabits(c) ? t.id : -1;
        knockOut = 0;
        return r;
    }

    /** 击退流控距时 6 格内续跑（MainSlot 在触及外照常 tick） */
    @Override
    public boolean continuesOutsideReach() {
        return knockTarget >= 0;
    }

    private static boolean knockHabits(SkillContext c) {
        return !Double.isNaN(c.habit.num("knock.edge", Double.NaN)) && !Double.isNaN(c.habit.num("knock.waitMargin", Double.NaN));
    }

    /**
     * 本 tick 是否按击退流控距（判定只在这里，尾段的控距按键、Footwork 盖章、出手段的进边缘都读它）：最近选中的出手是 sprintHit 且是对这个目标、本兵有控距习惯、快照有边缘距离读数、
     * 旧近战段在跑且不在游击后撤 / 绕位 / 只自卫、目标看得见且在 6 格（MainSlot 触及外续跑的范围）内。不成立就放手（下次选中 sprintHit 再开始）。
     * 另要正在跑的出手（{@link Footwork#attack()}，没在跑时为最近开始的那个）就是 sprintHit（pvp_092b E3 A2：走位跟着在跑的出手走）：
     * 跳劈等别的出手在跑时控距不出键、腿交还侧移 / 卡距离 / 接近段，命中后的重置计划照常放完；这一条只停、不放手（同一目标下次选中 sprintHit 时 start 本来就会重新接上）
     */
    boolean knock(SkillContext c) {
        if (knockTarget < 0) return false;
        Snapshot s = c.snap;
        Snapshot.EnemyView t = s.target();
        boolean ok = footwork != null && Footwork.KNOCK.equals(footwork.style()) && t != null && t.id == knockTarget && t.visible
                && !Double.isNaN(t.reachDist) && knockHabits(c) && s.fight.melee() && !s.fight.retreat() && !s.encircle.encircling
                && !s.combatDefendOnly && t.dist <= OUTSIDE_RANGE;
        if (!ok) {
            knockTarget = -1;
            knockOut = 0;
        }
        return ok && id().equals(footwork.attack());
    }

    /** 调试钩子（-PgtDebug 时由宿主装）：击退流每 tick 的控距读数（11-07 回归修复：AC-MELEE-EDGE-1 档 3、AC-VEX-1 出手间隔查因用） */
    public static java.util.function.Consumer<String> DEBUG;

    /** 触及边缘（眼→碰撞箱）与等待圈 */
    static double edge(SkillContext c) {
        return c.habit.required("knock.edge");
    }

    static double circle(SkillContext c) {
        return edge(c) + c.habit.required("knock.waitMargin");
    }

    /**
     * 从现在的速度（inward = tick 末速度朝对手的分量）按住 W + 疾跑走完 gap 格要几 tick（原版地面疾跑逐 tick 推，加上对手迎面的速度 approach），
     * 至少 1（疾跑要先按一 tick 才续上）；对手退得比追得快时封顶 MAX_ENTER
     */
    static int enterTicks(double gap, double inward, double approach) {
        if (gap <= 0) return 1;
        double v = Math.max(0, inward), covered = 0;
        for (int n = 1; n <= MAX_ENTER; n++) {
            double step = v + SPRINT_ACCEL;
            covered += step + approach;
            if (covered >= gap) return n;
            v = step * FRICTION;
        }
        return MAX_ENTER;
    }

    static final int MAX_ENTER = 40;

    /**
     * 击退流的边缘读数（R4-10 口径：眼→碰撞箱，与 inReach 同口径）。ahead = 出手那一 tick（下一 tick HEAD 执行，在本 tick 末的位置上）客户端准星判的距离的估计：
     * 延迟视图的 reachDist 按对手速度外推到客户端画出来的位置（viewDelay − CLIENT_LAG tick，同瞄准点的外推）；
     * inward = 我 tick 末速度朝对手的分量，approach = 对手朝我的速度（格 / tick）
     */
    record EdgeView(double reach, double ahead, double inward, double approach, double fx, double fz) {
        /** 再按一 tick W + 疾跑合拢多少格 */
        double closing() {
            return Math.max(0, inward) + SPRINT_ACCEL + approach;
        }

        /** BF1127 #35（design/sword_edge.md §3.1 11-27 补记） */
        double hitAt() {
            return ahead - (Math.max(0, inward) + SPRINT_ACCEL);
        }
    }

    static EdgeView edgeView(SkillContext c) {
        Snapshot.SelfView s = c.self();
        Snapshot.EnemyView t = c.target();
        Vec3 to = t.pos.sub(s.pos);
        double h = Math.hypot(to.x(), to.z());
        double fx = h < 1e-6 ? 0 : to.x() / h, fz = h < 1e-6 ? 0 : to.z() / h;
        Vec3 lead = t.lead();
        double approach = -(lead.x() * fx + lead.z() * fz), inward = s.vel.x() * fx + s.vel.z() * fz;
        double ahead = t.reachDist - approach * Math.max(0, t.viewDelay - Snapshot.EnemyView.CLIENT_LAG);
        return new EdgeView(t.reachDist, ahead, inward, approach, fx, fz);
    }

    /** 到边缘了：这一 tick 出手比再冲一 tick 离 edge 近（合拢 closing 格 / tick 时取最近的那一 tick） */
    static boolean atEdge(double ahead, double closing, double edge) {
        return ahead <= edge + Math.max(0, closing) / 2;
    }

    /** BF1127 #35 */
    static boolean atEdge(EdgeView e, double edge) {
        return atEdge(e.hitAt(), e.closing(), edge);
    }

    /** 击退流一 tick 的径向（+1 进、0 停只横移、−1 退 / 刹）与疾跑键；straight = 这一 tick 不带横移（design/sword_edge.md §3 A：被压上时直线后退） */
    record Step(int radial, boolean sprint, boolean straight) {
        Step(int radial, boolean sprint) {
            this(radial, sprint, false);
        }
    }

    /** §3 A：对手朝我走得比这快（格 / tick）算压上来 */
    static final double APPROACH_MIN = 0.05;
    /** §3 A：按现在的合拢速度往前看几 tick（从站着到后退满速约 3–4 tick） */
    static final int BACK_LOOK = 3;
    /** §3 A：冷却到了、对手迎面走来时，按一 tick W + 疾跑后准星距离估计到这么近才按（原版准星射线 3.0；2.95 时 walk 组出手距离中位 2.74、差 0.01 没到线，档 3 只认准星，估早了也只是多等一 tick、不会点空） */
    static final double REACH_PRESS = 3.0;
    /** §3 C：被压进 edge − 这么多格以内就不再等 */
    static final double PRESS_MARGIN = 0.4;

    /** §3 A（档表 knockBackOff，按 tier.sprintReset 的整数档；没有档表为关） */
    boolean backOff(SkillContext c) {
        ProfParams p = intTier(c);
        return p != null && p.need("knockBackOff") >= 0.5;
    }

    /** §3 C 的蓄力线（档表 knockPressCharge，按整数档；≥ 1 或没有 = 不会） */
    double pressCharge(SkillContext c) {
        ProfParams p = intTier(c);
        return p == null ? 2 : p.need("knockPressCharge");
    }

    /** 重置档表在本兵 tier.sprintReset 的整数档（门控取整数档，float_skill_design §2）；没有档表为 null */
    private ProfParams intTier(SkillContext c) {
        if (reset == null || c.habit == null) return null;
        return reset.at((int) Math.floor(io.github.noncontextual.playerecho.brain.skill.TierLerp.x(c.habit, "sprintReset", 2, 3)));
    }

    /**
     * §3 A（档 3，同 knockBackOff）：已蓄满（attackProgress = 1，挥手后 ≥ 12 tick，不算提前挥）、对手在触及内且按准星此刻看到的距离到了边缘：
     * 不再等本次抽到的出手时刻 k（作者 11-06「冷却好就在触及边缘出手」；k 的长尾让走进边缘的对手又往里走了 0.2–0.5 格才出手）
     */
    boolean edgeReady(SkillContext c) {
        if (c.self().attackProgress < 1f || !c.target().inReach || !backOff(c)) return false;
        EdgeView e = edgeView(c);
        return atEdge(e, edge(c));
    }

    /**
     * §3 C：击退流在控距、对手已在触及内且按准星此刻看到的距离压进 edge − PRESS_MARGIN、蓄力到了本档的线：这一下不再等出手时刻（k）、续疾跑与边缘，
     * 准星对上就出手（被逼着挨打比打一下不带满节奏的更糟）
     */
    boolean pressed(SkillContext c) {
        Snapshot.EnemyView t = c.target();
        return t.inReach && c.self().attackProgress >= pressCharge(c) && edgeView(c).ahead() < edge(c) - PRESS_MARGIN;
    }

    /**
     * 击退流的走位（纯函数，KnockFootworkTest 钉住）：
     * 等待段（没进场）：径向朝等待圈 circle（死区内不动），离圈超过 CATCH_UP 才疾跑跟上。
     * 进场段（entered：离出手 ≤ 走到边缘所需 tick，同一冷却周期内锁住）：
     * - 交了出手捆的这一 tick：在疾跑就保住 W + 疾跑（出手带疾跑击退），没疾跑就停；
     * - 冷却没到（due &gt; 0）：照现在的速度到点前还到不了边缘才往前冲，否则停在边缘（刹车），不提前冲进边缘内；
     * - 到点（due ≤ 0）：还没到边缘就冲；到了边缘却没出手（准星 / 续疾跑）不再往里走，只在没疾跑时按一 tick W + 疾跑续上。
     * 停 = 往里的速度 &gt; BRAKE_SPEED 或已在 edge − 死区以内时按 S，否则径向不动只横移
     */
    static Step knockStep(EdgeView e, double edge, double circle, int due, boolean entered, boolean clicking, boolean sprinting, boolean sprintOk) {
        return knockStep(e, edge, circle, due, entered, clicking, sprinting, sprintOk, false, false);
    }

    static Step knockStep(EdgeView e, double edge, double circle, int due, boolean entered, boolean clicking, boolean sprinting, boolean sprintOk, boolean back) {
        return knockStep(e, edge, circle, due, entered, clicking, sprinting, sprintOk, back, false);
    }

    /**
     * back = design/sword_edge.md §3 A（档 3）：冷却没到出手点（due &gt; 0）、对手朝我压上来（approach &gt; APPROACH_MIN）时，按现在的合拢速度
     * （approach + inward）往前看 BACK_LOOK tick 会进目标距离（没进场 = 等待圈；进场了 = 边缘 + 死区）就沿连线直线后退、不横移（八方向量化下带横移的后退
     * 落到斜后方，径向只剩 0.7 倍，守不住走路速度压上来的对手）；进场了且照现在的速度到点前已到不了边缘（要往前冲）时不退。
     * full = 已蓄满（attackProgress = 1，{@link #edgeReady}）：对手压上来时按离出手 ≤ 1 tick 算（守在边缘 + 死区、按一 tick W 就够得着时按），不再退回等待圈。其余同改前
     */
    static Step knockStep(EdgeView e, double edge, double circle, int due, boolean entered, boolean clicking, boolean sprinting, boolean sprintOk, boolean back, boolean full) {
        if (back && !clicking && e.approach() > APPROACH_MIN) {
            // 按住 W + 疾跑一 tick 后的准星距离：inward 是 tick 末（摩擦之后）的速度，下一 tick 的位移 = inward + 疾跑加速度
            double next = e.ahead() - e.approach() - (e.inward() + SPRINT_ACCEL);
            int d = full ? Math.min(due, 1) : due;
            if (d > 1 || d == 1 && next > REACH_PRESS) {
                boolean late = entered && e.ahead() > edge && enterTicks(e.ahead() - edge, e.inward(), e.approach()) >= due;
                double goal = entered || full ? edge + KeepRange.DEADBAND : circle;
                if (!late && e.ahead() - (e.approach() + e.inward()) * BACK_LOOK < goal) return new Step(-1, false, true);
            } else if (entered || full) {
                // 冷却到了（或下一 tick 就到）、对手自己走进来：不往里冲（冲进去的合拢速度 0.4–0.5 格 / tick，第一个准星够得着的 tick 已在边缘里 0.2–0.5），
                // 只在按一 tick W + 疾跑之后下一 tick 就够得着（REACH_PRESS）时按，出手那一 tick 带着疾跑；否则原地等（往里快就刹），不横移。
                // 离出手还有 1 tick 时同样按：到点那一 tick 已在疾跑，不用再花一 tick 续疾跑（那一 tick 对手又走进 0.2）
                if (next <= REACH_PRESS) return new Step(1, sprintOk);
                Step h = hold(e, edge);
                return new Step(h.radial(), false, true);
            }
        }
        if (!entered) {
            // 等待圈与边缘同口径（11-07 回归修复 C5）：按准星此刻看到的距离 ahead，不按延迟视图的 reach——对手迎面走来时 reach 比画出来的远
            // approach × (viewDelay − CLIENT_LAG) 格，按 reach 站圈实际站在圈里（AC-MELEE-EDGE-1 fight 组等待中位 2.79–2.80，档 1–3 都一样）
            int radial = e.ahead() < circle - KeepRange.DEADBAND ? -1 : e.ahead() > circle + KeepRange.DEADBAND ? 1 : 0;
            return new Step(radial, radial > 0 && e.ahead() > circle + CATCH_UP && sprintOk);
        }
        if (clicking) return sprinting ? new Step(1, sprintOk) : hold(e, edge);
        boolean go = due > 0 ? e.ahead() > edge && enterTicks(e.ahead() - edge, e.inward(), e.approach()) >= due : !atEdge(e, edge);
        if (go) return new Step(1, sprintOk);
        if (due <= 0 && !sprinting && sprintOk) return new Step(1, true);
        return hold(e, edge);
    }

    /** 停在边缘：往里冲得快就刹；对手迎面走来时按下一 tick 它走到的位置判压没压进死区（11-07 回归修复 C5：只看这一 tick 会晚一步，出手落在 edge − 死区之内） */
    private static Step hold(EdgeView e, double edge) {
        return new Step(e.inward() > BRAKE_SPEED || e.ahead() - Math.max(0, e.approach()) < edge - KeepRange.DEADBAND ? -1 : 0, false);
    }

    @Override
    public Status tick(SkillRun r, SkillContext c, IntentSink out) {
        observeAttack(c);
        if (c.target() == null) return Status.FAILURE;
        Snapshot.SelfView s = c.self();
        String weapon = weapon(c);
        int wtap = (int) c.prof.need("wtapTicks");
        // 饿到 ≤ 6 或失明时原版不让疾跑：续不上，冷却一满就直接出手
        boolean sprintable = s.canSprint;
        int due = ticksToClick(r, c);
        boolean knock = knock(c);
        // design/sword_edge.md §3 C：被压进边缘里、蓄力到了本档的线，不再等出手时刻 / 续疾跑 / 边缘
        boolean pressed = knock && pressed(c);
        if (knock) {
            knockDue = due;
            knockDueAt = c.snap.tick;
        }
        if (due > 0 && !pressed && !(knock && edgeReady(c))) {
            hold(r, weapon, out);
            int eta = sprintable ? due - wtap : due;
            r.plannedAttack = c.snap.tick + Math.max(eta, 0);
            // 出手前几 tick 就按住 W + 疾跑，到点时疾跑已续上；击退流的进场由尾段的控距出。这一下抽到不等疾跑（拟真 R3）就不按
            if (!knock && sprintable && eta <= 0 && !s.usingItem && !noWait(r, c)) runKeys(r, out);
            return Status.RUNNING;
        }
        r.plannedAttack = c.snap.tick;
        trackTarget(r, c, out);
        if (s.usingItem) {
            hold(r, weapon, out);
            releaseUse(r, out);
            return Status.RUNNING;
        }
        // design/sword_edge.md §3 A：档 3 对手走进来时尾段原地等、到边缘前一 tick 才按 W + 疾跑，所以先等边缘再数续疾跑（否则站着等的那几 tick 把 wtap 数完，出手不带疾跑）
        boolean edgeFirst = knock && backOff(c);
        if (edgeFirst && !pressed && edgeHold(r, c)) {
            hold(r, weapon, out);
            return Status.RUNNING;
        }
        int wtapped = r.has(WTAP) ? (int) r.param(WTAP) : 0;
        // 续疾跑按满 wtap tick 仍没续上（被尾段压着疾跑键、撞墙）就不带疾跑出手；计数按申请次数，被拒也算。
        // 拟真 R3：低档这一下按档表概率不等疾跑续上，冷却到了、准星在就出手（不带疾跑的平砍）
        if (sprintable && !s.sprinting && wtapped < wtap && !pressed && !noWait(r, c)) {
            r.param(WTAP, wtapped + 1);
            hold(r, weapon, out);
            runKeys(r, out);
            return Status.RUNNING;
        }
        if (knock) {
            if (!edgeFirst && !pressed && edgeHold(r, c)) {
                hold(r, weapon, out);
                return Status.RUNNING;
            }
        } else if (tooFar(r, c)) {
            hold(r, weapon, out);
            closeIn(r, c, out, true);
            return Status.RUNNING;
        }
        boolean onTarget = aimed(r, c);
        // 诊断（11-07 回归修复：AC-VEX-1 点空约一半全是准星 MISS，分清是出手门放了偏的准星（容差 / 耐心退路）还是出手那一 tick 准星又挪开）
        if (knock && DEBUG != null) DEBUG.accept(String.format(java.util.Locale.ROOT, "[knock-click] t%d pressed=%s aimed=%s crosshair=%s err=%.1f tol=%.1f waited=%s patience=%s reach=%.2f yaw=%.1f pitch=%.1f",
                c.snap.tick, pressed, onTarget, c.target().crosshair, perceivedError(c), tolerance(c.self(), c.target()),
                r.has("aimWaited") ? String.valueOf((int) r.param("aimWaited")) : "-", r.has("aimPatience") ? String.valueOf((int) r.param("aimPatience")) : "-",
                c.target().reachDist, c.self().yaw, c.self().pitch));
        if (!onTarget) {
            hold(r, weapon, out);
            return Status.RUNNING;
        }
        strikeSwap(r, c, weapon, out);
        if (knock) knockClickAt = c.snap.tick;
        if (s.sprinting) startTail(c);
        return Status.SUCCESS;
    }

    /** SkillRun 参数：这一下不等疾跑续上（拟真 R3，1 / 0），第一次要按续疾跑或等疾跑时抽一次 */
    private static final String NO_WAIT = "noWait";

    private boolean noWait(SkillRun r, SkillContext c) {
        if (!r.has(NO_WAIT)) {
            double p = noResprintP(c);
            r.param(NO_WAIT, p >= 1 || p > 0 && c.rng.nextDouble() < p ? 1 : 0);
        }
        return r.param(NO_WAIT) > 0;
    }

    /**
     * 拟真 R3（design/sword_realism.md，AI 助手代定）：这一下不等疾跑续上就出手的概率，档表 skills/sprintHit.json 的 noResprint，按本兵 tier.sprintReset
     * 插值（同重置档）。档 3 为 0（验过的现状，作者 11-01；剩下的不带疾跑平砍来自还手 / 地面出手等）。没有档表（夹具）为 0；为 0 时不消耗随机数
     */
    double noResprintP(SkillContext c) {
        if (reset == null) return 0;
        ProfParams at = io.github.noncontextual.playerecho.brain.skill.TierLerp.at(reset, io.github.noncontextual.playerecho.brain.skill.TierLerp.x(c.habit, "sprintReset", 2, 3));
        return at == null ? 0 : at.need("noResprint");
    }

    /**
     * 击退流：到点了出手那一 tick 的准星距离（ahead）还没到边缘就等尾段进场，最多 spacing.closeTicks tick（对手一直退时不无限等），之后按原版触及照常出手。
     * 准星按客户端画出来的碰撞箱判，所以还要 inReach（画出来的 ≤ 3.0），否则这一下点空。返回 true = 这一 tick 还在等
     */
    private static boolean edgeHold(SkillRun r, SkillContext c) {
        EdgeView e = edgeView(c);
        return !(c.target().inReach && atEdge(e, edge(c))) && edgeWait(r, c);
    }

    private static boolean edgeWait(SkillRun r, SkillContext c) {
        if (!r.has(EDGE_UNTIL)) r.param(EDGE_UNTIL, c.snap.tick + c.habit.required("spacing.closeTicks"));
        return c.snap.tick < r.param(EDGE_UNTIL);
    }

    private static void runKeys(SkillRun r, IntentSink out) {
        out.submit(Intent.of(r).put(Channel.MOVE_PLANAR, new Move(1, 0)).put(Channel.SPRINT, true));
    }

    /** 疾跑中出手：从这一 tick 起按本兵习惯重置（1b 技巧的疾跑出手也走这里） */
    void startTail(SkillContext c) {
        boolean shield = ItemIds.SHIELD.equals(c.snap.inv.offhand);
        pending = retry != null && c.snap.tick - retryTick <= 3 ? retry : tiered(plan(c.habit, c.rng, shield), c);
        retry = null;
        pendingTick = c.snap.tick;
    }

    /**
     * 按本兵 tier.sprintReset 调重疾跑时刻（I6，tier_table_mapping §2 与协调者裁决 #2；只调松 W / 按 S 的重置，潜行 / 举盾重置的时长由原版那一 tick 定，不调）：
     * 习惯抽出的 onset、dur 整体乘 r = resprintMedianTicks[档] / habitMedianTicks（习惯分布自身的中位，记在档 2 条目）；每次另加 N(0, max(0, timingErrTicks[档] − timingErrTicks[2])) 取整；
     * 档 3 规则 beforeNextHit：重疾跑截到 k下一击 − wtapTicks − 1 之前，2.x 以概率 u 施加。档 2 兵不消耗随机数、逐位同改前
     */
    Plan tiered(Plan p, SkillContext c) {
        if (reset == null || p.noReset() || p.how() == Reset.SHIFT || p.how() == Reset.SHIELD) return p;
        double x = io.github.noncontextual.playerecho.brain.skill.TierLerp.x(c.habit, "sprintReset", 2, 3);
        ProfParams at = io.github.noncontextual.playerecho.brain.skill.TierLerp.at(reset, x), two = reset.at(2);
        if (at == null || two == null) return p;
        // 基准 = 习惯分布（tap.releaseOnset / dur）本身的中位 habitMedianTicks（作者陪练 8 tick）；作者 11-17 起档 2 取服务器剑斗 3–5 tick，不再恒等
        double med = at.num("resprintMedianTicks", Double.NaN), med2 = two.num("habitMedianTicks", two.num("resprintMedianTicks", Double.NaN));
        double r = Double.isNaN(med) || Double.isNaN(med2) ? 1 : med / med2;
        double extra = Math.max(0, at.need("timingErrTicks") - two.need("timingErrTicks"));
        int onset = p.onset(), dur = p.dur();
        if (r != 1) {
            onset = (int) Math.min(NO_RESET_TICKS - 1, Math.round(onset * r));
            dur = (int) Math.max(1, Math.min(NO_RESET_TICKS - onset, Math.round(dur * r)));
        }
        if (extra > 0) dur = (int) Math.max(1, Math.min(NO_RESET_TICKS - onset, dur + Math.round(c.rng.nextGaussian() * extra)));
        int t0 = (int) Math.floor(x);
        double u = x - t0;
        boolean rule = t0 >= 3 || t0 == 2 && u > 0 && c.rng.nextDouble() < u;
        Plan out = onset == p.onset() && dur == p.dur() ? p : new Plan(false, p.back(), p.side(), onset, dur, p.how());
        // 档 3 规则 beforeNextHit（2.x 按 u）：截线绑在真正的下一击上——下一个出手技能定下 k 后由尾段截（capPlan），不在这里另抽（第 6 步审计 #4）
        capFor = rule ? out : null;
        capWtap = (int) at.need("wtapTicks");
        return out;
    }

    /** 要按下一击截的计划（tiered 设）、截线用的 wtapTicks */
    private Plan capFor;
    private int capWtap;

    /** 重疾跑截到下一击的 k − wtapTicks − 1 之前（k 从这次出手的挥手数起） */
    static Plan capPlan(Plan p, long nextK, int wtap) {
        int cap = (int) (nextK - wtap - 1);
        int onset = p.onset(), dur = p.dur();
        if (onset + dur <= cap) return p;
        if (onset >= cap) {
            onset = Math.max(0, cap - 1);
            dur = 1;
        } else dur = Math.max(1, cap - onset);
        return new Plan(false, p.back(), p.side(), onset, dur, p.how());
    }

    /** 上一 tick 交的出手：执行了就换上它的计划，没执行就丢（留给重试）；返回这一 tick 确认了命中 */
    private boolean settle(Snapshot snap) {
        if (pending == null || snap.tick <= pendingTick) return false;
        boolean hit = snap.tick == pendingTick + 1 && snap.report.attack == Snapshot.Outcome.EXECUTED && snap.report.hitEntity;
        if (hit) {
            plan = pending;
            strikeTick = pendingTick;
        } else {
            retry = pending;
            retryTick = snap.tick;
        }
        pending = null;
        return hit;
    }

    /** 拟真 R5：这一下疾跑一击之后的起跳（挥手后 sinceSwing + 1 ≥ hitJump 时跳，−1 = 不跳）、它属于哪一次挥手（挥手的 tick）、跳过了没有 */
    private int hitJump = -1;
    private long hitJumpSwing = Long.MIN_VALUE;
    /** 到点后这么多 tick 还没跳成（在空中、在用物品、对手看不见）就作废 */
    static final int HIT_JUMP_SLACK = 3;

    /**
     * 这一 tick 按 R5 起跳（判断在 Footwork.postHitJump，这里只执行）：同一次挥手、到了时刻、没过作废线；着地、没在用物品 / 水里，
     * 近战阶段、不在游击后撤 / 绕位，目标看得见且在 6 格内；在跑的出手是跳劈时不跳（E3 自己按同一个时刻跳）
     */
    private boolean hitJumpNow(SkillContext c) {
        if (hitJump < 0) return false;
        Snapshot s = c.snap;
        Snapshot.SelfView me = s.self;
        long swing = s.tick - me.sinceSwing;
        int k = me.sinceSwing + 1;
        if (swing != hitJumpSwing || k > hitJump + HIT_JUMP_SLACK) {
            hitJump = -1;
            return false;
        }
        Snapshot.EnemyView t = s.target();
        boolean ok = k >= hitJump && me.onGround && !me.usingItem && !me.inWater && s.fight.melee() && !s.fight.retreat() && !s.encircle.encircling
                && t != null && t.visible && t.dist <= OUTSIDE_RANGE
                && !(footwork != null && Footwork.CRIT.equals(footwork.attack()));
        if (ok) hitJump = -1;
        return ok;
    }

    /**
     * 按本兵习惯抽一次重置计划（§8.6）。没有 tap 习惯时（未经 HabitDraw 的档案）退回旧写法：命中 tick 松 W、下一 tick 按回。
     */
    public static Plan plan(HabitView h, Rng rng) {
        return plan(h, rng, false);
    }

    /**
     * shield = 副手是盾（举盾重置可选）。先按本兵 tap.shiftShare 抽潜行重置、再按 tap.shieldShare 抽举盾重置（2026-10-26 第 2 轮，
     * 每兵习惯、大多数兵为 0），都没抽中照旧按 tap.sShare 分 S / W。潜行 / 举盾的起点按 tap.blockOnset 抽（多半 0，有时 1，偶尔晚了），
     * 时长按 tap.shiftTicks / tap.shieldTicks 抽
     */
    public static Plan plan(HabitView h, Rng rng, boolean shield) {
        Dist onsetDist = h.dist("tap.releaseOnset"), durDist = h.dist("tap.releaseTicks");
        if (onsetDist == null || durDist == null) return new Plan(false, false, 0, 0, 1);
        if (rng.nextDouble() < h.required("tap.noResetRate")) return new Plan(true, false, 0, 0, 0);
        Reset block = rng.nextDouble() < h.required("tap.shiftShare") ? Reset.SHIFT
                : shield && rng.nextDouble() < h.required("tap.shieldShare") ? Reset.SHIELD : null;
        if (block != null) {
            Dist on = h.dist("tap.blockOnset"), du = h.dist(block == Reset.SHIFT ? "tap.shiftTicks" : "tap.shieldTicks");
            int onset = on == null ? 0 : (int) Math.max(0, Math.round(on.sample(rng)));
            int dur = du == null ? 2 : (int) Math.max(1, Math.round(du.sample(rng)));
            return new Plan(false, false, 0, onset, Math.min(dur, NO_RESET_TICKS - onset), block);
        }
        boolean back = rng.nextDouble() < h.required("tap.sShare");
        int side = !back && rng.nextDouble() < h.required("tap.strafeHold") ? (rng.nextBoolean() ? 1 : -1) : 0;
        // 拟合的起点与时长都来自 20 tick 内重置了的那部分（不重置的份额就是 noResetRate），所以 onset + dur 超过 20 就重抽
        int onset = 0, dur = 1;
        for (int i = 0; i < 20; i++) {
            onset = (int) Math.max(0, Math.min(NO_RESET_TICKS - 1, Math.round(onsetDist.sample(rng) * h.required("tap.releaseOnset.scale"))));
            dur = (int) Math.max(1, Math.min(NO_RESET_TICKS, Math.round(durDist.sample(rng))));
            if (onset + dur <= NO_RESET_TICKS) break;
            dur = NO_RESET_TICKS - onset;
        }
        return new Plan(false, back, side, onset, dur);
    }

    /**
     * 尾段第 k tick 的按键；null = 尾段结束。onGround / sprinting / usingItem 是此刻（END）的状态。
     * 按回 W + 疾跑那一步若还举着盾（用物品挡开始疾跑）就同捆松右键：先松再动，同一 tick 就能续上疾跑
     */
    static Keys keys(Plan p, int k, boolean onGround, boolean sprinting, boolean usingItem) {
        if (p.noReset) return k <= NO_RESET_TICKS ? Keys.HOLD_OFF : null;
        int at = p.resprintAt();
        if (p.how == Reset.SHIFT || p.how == Reset.SHIELD) {
            // 挡开始疾跑的做法：W 与疾跑键一直按着（松疾跑键时 BotInput 会松 W），挡的那几 tick 按住潜行 / 右键
            if (k < p.onset) return k >= 1 ? Keys.W_SPRINT : null;
            if (k < at) return p.how == Reset.SHIFT ? Keys.SHIFT : Keys.SHIELD;
        } else if (k < at) {
            return k >= p.onset ? new Keys(new Move(p.back ? -1 : 0, p.side), false, false) : k >= 1 ? Keys.HOLD_OFF : null;
        }
        if (k > at && sprinting) return null;
        if (k > at + TAIL_GIVE_UP) return null;
        // 人在空中先不按回（跳劈的下落段会被疾跑吃掉暴击），落地再按
        return onGround ? new Keys(new Move(1, 0), true, usingItem) : Keys.HOLD_OFF;
    }

    /** move = null 时只申请疾跑键；releaseUse = 同捆松右键；sneak = 按住潜行；holdUse = 按住右键 */
    record Keys(Move move, boolean sprint, boolean releaseUse, boolean sneak, boolean holdUse) {
        Keys(Move move, boolean sprint, boolean releaseUse) {
            this(move, sprint, releaseUse, false, false);
        }

        static final Keys HOLD_OFF = new Keys(null, false, false);
        static final Keys W_SPRINT = new Keys(new Move(1, 0), true, false);
        static final Keys SHIFT = new Keys(new Move(1, 0), true, false, true, false);
        static final Keys SHIELD = new Keys(new Move(1, 0), true, false, false, true);
    }

    public boolean pendingFootwork() { return pending != null || hitJump >= 0; }

    /** 当前尾段计划（调试 / 测试） */
    public Plan plan() {
        return plan;
    }

    /** 尾段每 tick 一次：判定控距、数对手在等待圈外的 tick，超过 RELEASE_TICKS 放手；在控距就给 Footwork 盖章 */
    private boolean knockTrack(SkillContext c) {
        if (!knock(c)) return false;
        double reach = c.target().reachDist;
        // §3 A（档 3）：在等待圈外但这一 tick 还在追近（离对手的距离比上一 tick 少 CLOSING_MIN 以上）不算「持续在圈外」——放手后交给接近原子跑跳追，
        // 它带着跑跳的速度冲进触及，第一下多半已在边缘里 0.3–0.6 格（design/sword_edge.md §1）
        boolean closing = backOff(c) && reach < knockLast - CLOSING_MIN;
        knockLast = reach;
        knockOut = reach > circle(c) + KeepRange.DEADBAND ? closing ? knockOut : knockOut + 1 : 0;
        if (knockOut > RELEASE_TICKS) {
            knockTarget = -1;
            knockOut = 0;
            return false;
        }
        footwork.knockAt(c.snap.tick);
        return true;
    }

    /**
     * 击退流这一 tick的走位（MAIN、subPriority 1：压过接近原子的疾跑直贴、KeepRange、Strafe 的径向），径向与疾跑键按 knockStep。
     * 离出手 ≤ enterTicks（从现在的速度疾跑走到边缘所需 tick）起进场，同一冷却周期内锁住（enteredAfter = 上次挥手的 tick）；
     * 横移按 Strafe 的方向（径向不动时全速、退 / 刹时 × 0.4、往前冲时不横移）。
     * 重置尾段的按键（reset，没有为 null）照常优先：松 W / 按 S / 挡疾跑那几 tick 照按（没给移动的 tick 用控距的移动、疾跑键松着）；
     * 按回 W 只在控距这一 tick 也往前冲、或等待段在等待圈外时照按，否则改按控距的移动、不疾跑。另申请跳跃键松着（控距不跑跳；单独一捆，被反射的跳抢走不影响移动）
     */
    private void knockKeys(SkillRun r, SkillContext c, Keys reset, Plan p, IntentSink out, boolean jump) {
        Snapshot.SelfView s = c.self();
        EdgeView e = edgeView(c);
        double edge = edge(c), circle = circle(c);
        int due = knockDueAt == c.snap.tick ? knockDue : ticksToReady(c);
        long swung = c.snap.tick - s.sinceSwing;
        if (due <= enterTicks(e.ahead() - edge, e.inward(), e.approach())) enteredAfter = swung;
        boolean entered = enteredAfter == swung;
        boolean back = backOff(c), full = back && s.attackProgress >= 1f;
        // §3 A：出手前一 tick 要续上疾跑时，重置计划「不碰按键」（HOLD_OFF：不重置的那 20 tick、松 W 之前）不挡疾跑键（否则到点还没在疾跑，再花 wtap tick 续）
        boolean pressFor = back && (due <= 1 || full);
        boolean sprintOk = s.canSprint && !s.usingItem && (reset == null || reset.move() != null || pressFor);
        Step st = knockStep(e, edge, circle, due, entered, knockClickAt == c.snap.tick, s.sprinting, sprintOk, back, full);
        if (DEBUG != null) DEBUG.accept(String.format(java.util.Locale.ROOT, "[knock-edge] t%d due=%d entered=%s click=%s reach=%.2f ahead=%.2f edge=%.2f circle=%.2f inReach=%s inward=%.2f approach=%.2f radial=%d straight=%s sprint=%s sprinting=%s reset=%s",
                c.snap.tick, due, entered, knockClickAt == c.snap.tick, e.reach(), e.ahead(), edge, circle, c.target().inReach, e.inward(), e.approach(), st.radial(), st.straight(), st.sprint(), s.sprinting, reset != null));
        if (footwork.waitTick() == c.snap.tick) {
            if (!entered && !jump && !pressed(c) && !(st.radial() < 0 && e.ahead() <= edge + KeepRange.DEADBAND)
                    && (reset == null || reset.move() == null)) {
                if (reset != null) out.submit(Intent.of(r).subPriority(1).put(Channel.SPRINT, reset.sprint()));
                return;
            }
            footwork.releaseWait();
        }
        int radial = st.radial(), dir = footwork.side();
        double fx = e.fx(), fz = e.fz();
        double lateral = st.straight() || radial > 0 && entered ? 0 : radial == 0 ? 1 : 0.4;
        Object move = new Steer(fx * radial - fz * dir * lateral, fz * radial + fx * dir * lateral);
        boolean sprint = st.sprint(), releaseUse = false, sneak = false, holdUse = false;
        if (reset != null) {
            boolean forward = reset.move() != null && reset.move().forward() > 0;
            if (reset.move() == null) {
                sprint = pressFor && sprint;
            } else if (forward && !(radial > 0 && entered || !entered && e.ahead() > circle)) {
                sprint = false;
                releaseUse = reset.releaseUse();
                sneak = reset.sneak();
                holdUse = reset.holdUse();
            } else if (resetYieldsToStepBack(reset, radial)) {
                // 重置的「松 W 停一下」那几 tick 正在边缘内（刚出手、冷却没好）：照控距往后退，S 一样松着 W、疾跑照样断（R4-10「冷却没好时停在触及外」，11-07 回归修复 C10）
                sprint = reset.sprint();
                releaseUse = reset.releaseUse();
                sneak = reset.sneak();
                holdUse = reset.holdUse();
            } else {
                move = reset.move();
                sprint = reset.sprint();
                releaseUse = reset.releaseUse();
                sneak = reset.sneak();
                holdUse = reset.holdUse();
            }
        }
        Intent it = Intent.of(r).subPriority(1).put(Channel.SPRINT, sprint).put(Channel.MOVE_PLANAR, move);
        if (releaseUse) it.put(Channel.MOUSE_R, Button.RELEASE);
        if (sneak) it.put(Channel.SNEAK, true);
        boolean canBlock = holdUse && io.github.noncontextual.playerecho.brain.core.UseAtom.blockPremise(c.snap) == null;
        if (canBlock) it.put(Channel.MOUSE_R, Button.HOLD);
        if ((sneak || canBlock) && p != null) resets.merge(p.how(), 1, Integer::sum);
        out.submit(it);
        // 拟真 R5 命中后起跳的那一 tick 按跳（单独一捆，同上）
        out.submit(Intent.of(r).subPriority(1).put(Channel.JUMP, jump));
        // 控距这段一直看着对手（11-07 回归修复 C9）：等待圈在触及外，打法的接近这时在走（寻路看路，MAIN），aimTrack 只在交战阶段跑、又是 BASELINE，
        // 原先没人瞄对手——到点时准星偏 15–35°，出手门等 1–3 tick 耐心就照点，AC-VEX-1 B 段剑的点空 12 / 22 全是这样。瞄准点与容差同出手段（trackTarget）
        out.submit(Intent.of(r).subPriority(1).put(Channel.LOOK, io.github.noncontextual.playerecho.brain.skill.melee.AimTrack.track(c, aimPoint(c), aim.need("leadTicks"))));
    }

    /** 重置尾段这一 tick只是松 W 停住（不往前也不往后）而控距要退：让给控距的后退（S 同样不按 W，重置照样成立） */
    static boolean resetYieldsToStepBack(Keys reset, int radial) {
        return radial < 0 && reset.move() != null && reset.move().forward() == 0;
    }

    private final class Tail implements Skill {
        private final Range none = new Range(0, 0);

        @Override
        public String id() {
            return "sprintHit:tail";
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
            return none;
        }

        @Override
        public boolean countsForNear() {
            return false;
        }

        @Override
        public SkillRun start(SkillContext c) {
            return new SkillRun(this, null, Band.MAIN, c.regOrder, c.snap.tick, null);
        }

        @Override
        public Status tick(SkillRun r, SkillContext c, IntentSink out) {
            Snapshot snap = c.snap;
            if (snap.combatDefendOnly) {
                plan = pending = retry = capFor = null;
                pendingTick = retryTick = Long.MIN_VALUE;
                hitJump = -1;
                knockTarget = -1;
                knockOut = 0;
                return Status.RUNNING;
            }
            if (settle(snap) && footwork != null && ItemIds.SWORD.equals(weapon(c))) {
                // 拟真 R5：持剑疾跑一击确认命中的这一 tick 问一次跳不跳、第几 tick 跳
                hitJump = footwork.postHitJump(c, false);
                hitJumpSwing = snap.tick - snap.self.sinceSwing;
            }
            boolean jump = hitJumpNow(c);
            boolean knock = knockTrack(c);
            Plan p = plan;
            long from = strikeTick;
            // 出手那一 tick（k = 0）的按键跟出手同 tick 生效，用待定计划；正在走的计划不动，出手执行后才换
            if (pending != null && snap.tick == pendingTick) {
                p = pending;
                from = pendingTick;
            }
            Keys keys = null;
            if (p != null) {
                // 档 3：下一击的 k 定下来了（出手之后写入的）就按它截重疾跑
                if (capFor != null && p == capFor && next != null && next.k > 0 && next.at > from) {
                    Plan capped = capPlan(p, next.k, capWtap);
                    if (p == plan) plan = capped;
                    if (p == pending) pending = capped;
                    capFor = null;
                    p = capped;
                }
                int k = (int) (snap.tick - from);
                // 没目标、在回血 / 进食、远程、游击后撤、被带离包围方位要绕回去（AC-ENC-6）：作废（旧 tapTick = -1）；出手没打中实体同样作废
                boolean missed = k == 1 && !(snap.report.attack == Snapshot.Outcome.EXECUTED && snap.report.hitEntity);
                keys = !snap.fight.melee() || snap.fight.retreat() || snap.encircle.encircling || missed ? null
                        : keys(p, k, snap.self.onGround, snap.self.sprinting, snap.self.usingItem);
                if (keys == null && k > 0 && p == plan) plan = null;
            }
            if (knock) {
                knockKeys(r, c, keys, p, out, jump);
                return Status.RUNNING;
            }
            if (jump) out.submit(Intent.of(r).subPriority(1).put(Channel.JUMP, true));
            if (keys == null) return Status.RUNNING;
            Intent it = Intent.of(r).subPriority(1).put(Channel.SPRINT, keys.sprint());
            if (keys.move() != null) it.put(Channel.MOVE_PLANAR, keys.move());
            if (keys.releaseUse()) it.put(Channel.MOUSE_R, Button.RELEASE);
            if (keys.sneak()) it.put(Channel.SNEAK, true);
            boolean canBlock = keys.holdUse() && io.github.noncontextual.playerecho.brain.core.UseAtom.blockPremise(c.snap) == null;
            if (canBlock) it.put(Channel.MOUSE_R, Button.HOLD);
            if (keys.sneak() || canBlock) resets.merge(p.how(), 1, Integer::sum);
            out.submit(it);
            return Status.RUNNING;
        }

        @Override
        public Interruptibility interruptibility(SkillRun r) {
            return Interruptibility.ANY;
        }
    }
}
