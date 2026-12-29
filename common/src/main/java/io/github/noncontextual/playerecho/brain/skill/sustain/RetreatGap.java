package io.github.noncontextual.playerecho.brain.skill.sustain;

import io.github.noncontextual.playerecho.brain.control.EatMove;
import io.github.noncontextual.playerecho.brain.control.StepAtom;
import io.github.noncontextual.playerecho.brain.control.nav.BlockGrid;
import io.github.noncontextual.playerecho.brain.core.Aim;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Move;
import io.github.noncontextual.playerecho.brain.core.Need;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Steer;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;

import io.github.noncontextual.playerecho.brain.skill.style.NeedValue;
import io.github.noncontextual.playerecho.brain.skill.style.Opening;

import java.util.function.Supplier;

/**
 * 步行后撤拉开（docs/SKILLS.md §4.7 Retreat 的 HEAL gap 一项；first_principles_1104 A2 / S2-1；v3_contracts §6 M5-A 起是避险 / 回血「拉开再吃」的兜底做法，
 * brain_v3_target §9 表「步行后撤 + 举盾：兜底」，举盾仍由姿态车道的 ShieldUse 并行做）。挂成常驻技能（MAIN，带移动），排在 Sustain 之后、近战段之前：
 * active() 为真的 tick 近战段与命令段不跑（同 Sustain）。
 * <ul>
 * <li>可行（只看手段）：在地上、有看得见的目标；没被网困住（GapTechnique）。被需要层 + 候选集选中才做。</li>
 * <li>做法：朝远离对手的方向拉开，方向经 {@link StepAtom}（RetreatDir 避开墙 / 悬崖 / 危险格，全堵改横移，卡住换向）；视角按本兵 heal.facing（同边吃边退），背对时疾跑。</li>
 * <li>成功：窗口里已经挨不着 → 让出身体，交回需要层。之前什么时候停下来吃，由需要层每 tick 按分数比「接着退」和「就在这吃」。</li>
 * <li>失败：本兵 retreat.patience tick 内距离没有增加 → 回报失败（按前提签名记失败记忆，backoff_audit_1207 §6.3 H2），需要层按可行性落到别的做法或别的需要。</li>
 * </ul>
 * 兜底层 2（道具做法 0、疾跑击退 1 都不可行时才用）。不抽随机数（不动士兵的随机流）。实例状态每兵一份。
 * <p>
 * 也服务补给（{@link #supply} 接上补给盒后）：补给只被近敌挡着（{@link ShulkerRestock#gapWorth}）时，背离 {@link ShulkerRestock#SAFE_RANGE} 格内最近的
 * 威胁拉开；近处没有威胁后原地等补给的安静期与下一次扫描，补给可行时候选集换它接手（这一下记成功）。护栏：距离 patience tick 不增加、
 * 整段超过 {@link #SUPPLY_LIMIT}、拉开后等了 {@link #SUPPLY_HOLD} 补给仍没接手 → 结束；失败后为补给的拉开按 {@link #SUPPLY_BACKOFF} 起翻倍退避。
 * 每次运行只为一个需要：补给与回血 / 避险之间换需要即放下。
 */
public final class RetreatGap extends io.github.noncontextual.playerecho.brain.skill.escape.GapTechnique {
    /** 为补给拉开整段的上限（tick）：大混战里一直有新的敌人贴上来时不困在后撤里 */
    static final int SUPPLY_LIMIT = 200;
    /** 拉开到安全距离后等补给接手的上限（tick）：安静期 + 一次扫描 */
    static final int SUPPLY_HOLD = ShulkerRestock.SUPPLY_HOLD;
    /** 为补给拉开失败后的退避（tick），连续失败翻倍，封顶 SUPPLY_BACKOFF_MAX；成功一次清零 */
    static final int SUPPLY_BACKOFF = 100, SUPPLY_BACKOFF_MAX = 1600;

    private final Supplier<BlockGrid> grid;
    private final StepAtom step = new StepAtom();
    /** 拉开期间的最远距离与它出现的 tick */
    private double best;
    private long gainAt;
    private boolean active;
    private long lastTick = Long.MIN_VALUE / 2;
    private int ticks;
    /** 为补给拉开：补给盒（null = 不服务补给）、这一次服务的需要、开始的 tick、近处没威胁起的 tick（−1 = 还有）、连续失败与退避到期 */
    private ShulkerRestock supply;
    private Need serving;
    private long startedAt, safeSince = -1;
    private int supplyFails;
    private long supplyAgainAt = Long.MIN_VALUE / 2;

    public RetreatGap(Supplier<BlockGrid> grid) {
        super(WALK_EXPOSURE, null);
        this.grid = grid;
    }

    private long evaluated = Long.MIN_VALUE;
    private Need evaluatedFor;
    private Snapshot.EnemyView evaluatedTarget;
    private Opening.Bid plan;
    private java.util.function.Consumer<String> trace = m -> {};

    public void trace(java.util.function.Consumer<String> trace) { this.trace = trace; }

    private Opening.Bid plan(SkillContext c) {
        var s = c.snap;
        var t = s.target();
        if (t == null || !t.visible || s.need == Need.SUPPLY) return null;
        if (s.tick != evaluated || evaluatedFor != s.need || evaluatedTarget != t) {
            evaluated = s.tick;
            evaluatedFor = s.need;
            evaluatedTarget = t;
            plan = opening(s, t, s.need).walk(c.habit);
        }
        return plan;
    }

    @Override
    public double value(SkillContext c) {
        var s = c.snap;
        var bid = plan(c);
        if (s.need == Need.SUPPLY) return Double.NaN;
        if (bid == null) {
            if (s.target() == null || !s.target().visible) return super.value(c);
            return new io.github.noncontextual.playerecho.brain.skill.style.Displacement(NeedValue.H, 0, null).value(c, s.need);
        }
        return NeedValue.retreat(c, bid, s.need);
    }

    /** 接上补给盒：此后也进补给的候选集 */
    public RetreatGap supply(ShulkerRestock restock) {
        this.supply = restock;
        return this;
    }

    @Override
    public boolean servesNeed(Need n) {
        return super.servesNeed(n) || n == Need.SUPPLY && supply != null;
    }

    /** 补给下排在补货（0）与珍珠拉开（1）之后（UTIL1211 前的次序，补给不在期望血量差口径） */
    @Override
    public int fallback(Need n) {
        return n == Need.SUPPLY ? 2 : super.fallback(n);
    }

    /**
     * 补给：在做的照样可行；否则手段（在地上、SAFE_RANGE 内有看得见的威胁）∧ 补给只被近敌挡着 ∧ 退避已过 ∧ 歇息 / 失败记忆允许。
     * 为补给拉开时不替回血 / 避险报可行（每次运行只为一个需要）
     */
    @Override
    public boolean feasible(SkillContext c, Need n) {
        boolean forSupply = running() && serving == Need.SUPPLY;
        if (n != Need.SUPPLY) return !forSupply && super.feasible(c, n);
        if (supply == null) return false;
        if (forSupply) return true;
        Snapshot s = c.snap;
        return s.self.onGround && s.tick >= supplyAgainAt && threat(s) != null && rested(c) && supply.gapWorth(c);
    }

    /** 补给安全距离（MovementPolicy.supplySafeRange）内最近的威胁：看得见的敌人或当前目标（同 ShulkerRestock.threatened 的口径）；没有为 null */
    static Snapshot.EnemyView threat(Snapshot s) {
        return io.github.noncontextual.playerecho.brain.skill.escape.GapTechnique.supplyThreat(s);
    }

    @Override
    public String id() {
        return "retreatGap";
    }

    /** 手段：在地上、知道背离谁，且窗口里还会挨打（否则一开始就是成功，空转） */
    @Override
    protected boolean means(SkillContext c) {
        Snapshot.EnemyView t = c.snap.target();
        return c.snap.self.onGround && t != null && t.located() && NeedValue.during(c.snap, NeedValue.H) > 0;
    }

    /** 门控挂起（不再被放行）：放下这一段拉开，不算成功也不记失败 */
    @Override
    public void suspend(SkillRun r, SkillContext c) {
        active = false;
        dropped();
    }

    @Override
    public SkillRun start(SkillContext c) {
        throw new UnsupportedOperationException("RetreatGap is mounted, not started");
    }

    /** 本 tick 在拉开（近战段不跑）；只认上一 / 这一 tick 真跑过的结果，同 Sustain.active(now) */
    public boolean active(long now) {
        return active && now - lastTick <= 1;
    }

    /** 拉开的 tick 数（GameTest、日志）；成功 / 失败次数见 GapTechnique */
    public int ticks() {
        return ticks;
    }

    @Override
    public Status tick(SkillRun mount, SkillContext c, IntentSink out) {
        step.fails(c.fails);
        Snapshot s = c.snap;
        lastTick = s.tick;
        active = false;
        Snapshot.EnemyView t = s.target();
        // 每次运行只为一个需要：补给与回血 / 避险之间换了需要，放下这一次（回血 ↔ 避险照旧接着拉）
        if (running() && (serving == Need.SUPPLY) != (s.need == Need.SUPPLY)) dropped();
        if (!running()) {
            if (!chosen(c) || !feasible(c, s.need)) return Status.RUNNING;
            started();
            serving = s.need;
            startedAt = s.tick;
            safeSince = -1;
            if (serving == Need.SUPPLY) t = threat(s);
            best = t.dist;
            gainAt = s.tick;
        } else if (!chosen(c)) {
            // 换了主技能（回退模式下门控不挡）：放下，交回需要层。为补给拉开时近处已没有威胁 = 补给接手，记成功
            if (serving == Need.SUPPLY && !ShulkerRestock.threatened(s)) supplyDone(Status.SUCCESS, c);
            else dropped();
            return Status.RUNNING;
        }
        if (serving == Need.SUPPLY) return supplyTick(mount, c, out);
        if (t == null || !t.located() || NeedValue.during(s, NeedValue.H) <= 0) {
            done(Status.SUCCESS, c);
            return Status.RUNNING;
        }
        if (t.dist > best) {
            best = t.dist;
            gainAt = s.tick;
        } else if (s.tick - gainAt >= patience(c)) {
            done(Status.FAILURE, c);
            return Status.RUNNING;
        }
        var bid = plan(c);
        if (bid != null && startedAt == s.tick) trace.accept(bid.report() + " from=" + s.self.pos);
        backOff(mount, s, c, t, step, grid == null ? null : grid.get(), out, bid == null ? null : bid.step().direction());
        active = true;
        ticks++;
        return Status.RUNNING;
    }

    /** 为补给拉开的一 tick（已在跑、仍被选中） */
    private Status supplyTick(SkillRun mount, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        if (s.tick - startedAt > SUPPLY_LIMIT) {
            supplyDone(Status.FAILURE, c);
            return Status.RUNNING;
        }
        Snapshot.EnemyView t = threat(s);
        if (t == null && !s.self.freshHit) {
            // 近处没有威胁：原地等补给的安静期与下一次扫描，补给可行时候选集换它接手（上面 !chosen 那一支记成功）
            if (safeSince < 0) safeSince = s.tick;
            if (s.tick - safeSince > SUPPLY_HOLD) {
                supplyDone(Status.SUCCESS, c);
                return Status.RUNNING;
            }
            out.submit(Intent.of(mount).put(Channel.MOVE_PLANAR, new Move(0, 0)).put(Channel.SPRINT, false));
            supply.markClearing(s.tick);
            active = true;
            return Status.RUNNING;
        }
        safeSince = -1;
        if (t == null) t = s.target();
        if (t == null) {
            // 刚挨打、看不见是谁：站住等，不乱跑
            out.submit(Intent.of(mount).put(Channel.MOVE_PLANAR, new Move(0, 0)));
            supply.markClearing(s.tick);
            active = true;
            return Status.RUNNING;
        }
        if (t.dist > best) {
            best = t.dist;
            gainAt = s.tick;
        } else if (s.tick - gainAt >= patience(c)) {
            supplyDone(Status.FAILURE, c);
            return Status.RUNNING;
        }
        backOff(mount, s, c, t, step, grid == null ? null : grid.get(), out);
        supply.markClearing(s.tick);
        active = true;
        ticks++;
        return Status.RUNNING;
    }

    /** 为补给拉开结束：失败按连续次数翻倍退避（跑不开就回去打，不困在后撤里），成功清零 */
    private void supplyDone(Status st, SkillContext c) {
        done(st, c);
        if (st == Status.FAILURE) {
            supplyFails++;
            supplyAgainAt = c.snap.tick + Math.min(SUPPLY_BACKOFF_MAX, (long) SUPPLY_BACKOFF << Math.min(10, supplyFails - 1));
        } else supplyFails = 0;
    }

    /** 为补给拉开的退避到期 tick（单测、日志） */
    long supplyAgainAt() {
        return supplyAgainAt;
    }

    /** 本兵的拉开耐心（tick，每兵习惯 retreat.patience） */
    static int patience(SkillContext c) {
        return Math.max(1, (int) Math.round(c.habit.required("retreat.patience")));
    }

    /** 背离对手退一 tick（RetreatGap 与 HitGap 共用）：方向经 StepAtom（避墙 / 悬崖 / 危险格），视角按本兵 heal.facing，背对时疾跑 */
    static void backOff(io.github.noncontextual.playerecho.brain.core.IntentOwner mount, Snapshot s, SkillContext c, Snapshot.EnemyView t, StepAtom step, BlockGrid grid, IntentSink out) {
        backOff(mount, s, c, t, step, grid, out, null);
    }

    private static void backOff(io.github.noncontextual.playerecho.brain.core.IntentOwner mount, Snapshot s, SkillContext c, Snapshot.EnemyView t,
                                StepAtom step, BlockGrid grid, IntentSink out, Vec3 direction) {
        Snapshot.SelfView self = s.self;
        boolean away = EatMove.away(c.habit);
        Vec3 e = self.eye;
        out.submit(Intent.of(mount).put(Channel.LOOK, new Aim(away ? new Vec3(2 * e.x() - t.eye.x(), e.y(), 2 * e.z() - t.eye.z()) : t.eye)));
        double dx = direction == null ? self.pos.x() - t.pos.x() : direction.x();
        double dz = direction == null ? self.pos.z() - t.pos.z() : direction.z();
        Steer dir = step.away(grid, self.pos, dx, dz, s.tick);
        Intent m = Intent.of(mount).put(Channel.MOVE_PLANAR, dir);
        if (away && self.canSprint && !self.usingItem) m.put(Channel.SPRINT, true);
        out.submit(m);
    }
}
