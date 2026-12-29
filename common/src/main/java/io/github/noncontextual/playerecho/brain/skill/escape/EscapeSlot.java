package io.github.noncontextual.playerecho.brain.skill.escape;

import io.github.noncontextual.playerecho.brain.skill.ActionPool;
import io.github.noncontextual.playerecho.brain.skill.style.Displacement;
import io.github.noncontextual.playerecho.brain.skill.style.NeedValue;
import io.github.noncontextual.playerecho.brain.core.Need;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.skill.Continuation;
import io.github.noncontextual.playerecho.brain.skill.Interruptibility;
import io.github.noncontextual.playerecho.brain.core.Purpose;
import io.github.noncontextual.playerecho.brain.skill.Skill;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;

/** COMPOSE1227 */
public final class EscapeSlot implements Skill {
    private record Entry(GapTechnique skill, BooleanSupplier open) implements ActionPool.Entry {
        @Override public String key() { return skill.id(); }
        @Override public double value(SkillContext c) { return skill.relief(c); }
        boolean immediate(SkillContext c) { return open.getAsBoolean() && skill.immediate(c); }
    }

    private final SoldierPearlEscape low;
    private final List<Entry> entries = new ArrayList<>();
    private ActionPool<Entry> pool;
    private GapTechnique cur;
    private SkillRun run;
    private SkillContext ctx;
    private String last = "-";
    private final Map<String, Integer> picks = new LinkedHashMap<>();
    private long comboAt = Long.MIN_VALUE, comboRunAt = Long.MIN_VALUE;

    public EscapeSlot(SoldierPearlEscape low) {
        this.low = low;
        if (low != null) add(low);
    }

    public EscapeSlot add(GapTechnique action) {
        return add(action, () -> true);
    }

    public EscapeSlot add(Displacement.Source source, BooleanSupplier open) {
        return add(new Wrapped(source), open);
    }

    private EscapeSlot add(GapTechnique action, BooleanSupplier open) {
        if (pool != null) throw new IllegalStateException("escape actions already mounted");
        entries.add(new Entry(action, open));
        return this;
    }

    private ActionPool<Entry> actions() {
        if (pool == null) pool = new ActionPool<>(entries);
        return pool;
    }

    public SoldierPearlEscape soldier() {
        return low;
    }

    /**
     * 防连击入口：只记「要逃」，不指定做法（作者 11-06：被连打时风弹珍珠连招与士兵珍珠高抛按偏好 × 档抽）。
     * 下一拍再用当时的手、弹道和威胁报价。
     */
    public boolean comboRequest(SkillContext c) {
        if (run != null || low != null && (low.active() || low.holding()) || c.snap.self.usingItem) return false;
        if (!actions().any(e -> e.skill.tier(c.habit) > 0 && e.skill.tagWeight(c.snap.needTags) > 0 && e.immediate(c))) return false;
        comboAt = c.snap.tick;
        comboRunAt = Long.MIN_VALUE;
        return true;
    }

    public boolean comboStarted(long since) {
        return comboRunAt >= since;
    }

    @Override
    public List<Skill> techniques() { return actions().skills(); }

    @Override
    public String id() {
        return "escape";
    }

    /** 有做法在跑，或任一做法此刻做得了（Brain 按做法逐个问，这里只给未接候选集的调用方） */
    @Override
    public boolean ready(SkillContext c) {
        if (run != null || low != null && low.active()) return true;
        return actions().any(e -> e.skill.feasible(c));
    }

    /**
     * 招式物品（hotbar_v2 §2）：在跑的做法的；没在跑时士兵珍珠（被选中 / 在扔 / 防连击待接）的，或被选中的宿主做法的。Brain 的统一前奏据此先取物、
     * 这一 tick 不跑宿主
     */
    @Override
    public String moveItem(SkillContext c) {
        if (run != null) return cur.moveItem(ctx);
        if (comboAt != Long.MIN_VALUE && c.snap.tick - comboAt <= 1) return null;
        if (low != null) {
            String m = low.moveItem(c);
            if (m != null || low.active()) return m;
        }
        var want = actions().get(c.snap.primary);
        return want == null || want.skill == low ? null : want.skill.moveItem(c);
    }

    @Override
    public double itemWorth(SkillContext c, double fight) {
        var want = run != null ? cur : actions().get(c.snap.primary) == null ? low : actions().get(c.snap.primary).skill;
        return want == null ? 0 : want.itemWorth(c, fight);
    }

    @Override
    public long feasibleAgainAt(SkillContext c) { return actions().retryAt(c); }

    @Override
    public SkillRun start(SkillContext c) {
        throw new UnsupportedOperationException("EscapeSlot is mounted, not started");
    }

    @Override
    public Interruptibility interruptibility(SkillRun r) {
        return run == null ? Interruptibility.ANY : cur.interruptibility(run);
    }

    /** 宿主挂载的做法在跑（锤用法 / 直飞 / 疾跑击退；宿主据此停 Engage、Sustain 等，同原 EngageSlot.busy） */
    public boolean busy() {
        return run != null;
    }

    // GATE1227
    public boolean holds() {
        return run != null && (cur.chosen(ctx) || continues(ctx) != Continuation.NONE);
    }

    public boolean windLaunching() {
        var launch = run != null ? cur.launch() : low != null ? low.launch() : null;
        return launch != null && launch.launching();
    }

    /** 士兵用法的连招接管（近战段、命令段不跑） */
    public boolean active() {
        return low != null && low.active();
    }

    /** 当前做法（日志、GameTest；没有在跑为 null） */
    public String state() {
        return run == null ? null : cur.id();
    }

    public String last() {
        return last;
    }

    public Map<String, Integer> picks() {
        return picks;
    }

    /** 做法在跑且人不在地上、或士兵珍珠在载体段（SoldierPearlEscape.carrying）：落地由逃生负责，门控不得半空跳过（brain_model §10 第 2 条） */
    @Override
    public Set<Resource> held(Set<Resource> declared, Snapshot s) {
        if (run != null) return cur.held(declared, s);
        return low == null || !low.active() ? declared : low.inner().held(declared, s);
    }

    @Override
    public boolean ownsCarrier(SkillContext c) {
        return run != null && (!c.snap.self.onGround || cur.ownsCarrier(ctx)) || low != null && low.carrying(c.snap);
    }

    @Override
    public double commitment(SkillContext c) {
        return run != null ? cur.commitment(ctx) : low != null ? low.commitment(c) : 0;
    }

    /**
     * 续做（v3.1 §2.6）：空中 / 珍珠在途 = 载体；做法报了承诺 = 承诺；防连击的申请待接、借用的那一段在跑 = 反射借用（任何需要下都接得住）；
     * 否则不续做（换了主技能就放下）
     */
    @Override
    public Continuation continues(SkillContext c) {
        if (ownsCarrier(c)) return Continuation.CARRIER;
        if (commitment(c) > 0) return Continuation.COMMITMENT;
        if (comboAt != Long.MIN_VALUE && c.snap.tick - comboAt <= 1 || comboRun(c.snap) || low != null && low.comboBorrow()) return Continuation.REFLEX;
        return Continuation.NONE;
    }

    /** 防连击抽到的宿主做法（风弹珍珠 / 风弹长矛）在跑，且还在 SoldierPearlEscape.COMBO_LIMIT 内 */
    private boolean comboRun(Snapshot s) {
        if (run == null || comboRunAt == Long.MIN_VALUE) return false;
        var launch = cur.launch();
        return s.tick - comboRunAt <= SoldierPearlEscape.COMBO_LIMIT || launch != null && launch.launched();
    }

    /** 门控挂起（不再被放行）：士兵珍珠清 active / 连招，宿主的做法放下 */
    @Override
    public void suspend(SkillRun mount, SkillContext c) {
        if (low != null) low.suspend(mount, c);
        abort();
    }

    /** 推进契约判卡死（x1 §4 第 4 步）：士兵用法的连招清掉，再中止（中止里正在跑的做法放下自己的接续） */
    @Override
    public void forceEnd(Snapshot s) {
        if (low != null) low.suspend(null, null);
        abort();
    }

    /**
     * 中止宿主挂载的做法（虚空自救接管 AC-END-5、换了主技能又不续做、门控挂起）：不算成功也不记失败。做法按它的 forceEnd 放下自己持有的东西
     * （直飞逃生：出自它的飞行接续，DirectFlightEscape.forceEnd）——只丢 run 不放接续，接续成了没人 tick 的孤儿、载体永远不落（x1carrier 落地失败，11-06）
     */
    public void abort() {
        if (run == null) return;
        last = cur.id() + ":aborted";
        cur.forceEnd(ctx.snap);
        cur.dropped();
        run = null;
    }

    @Override
    public Status tick(SkillRun mount, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        if (run != null) {
            // 换了主技能、又不续做（没在空中、没报承诺）：放下，交回需要层
            if (!holds()) abort();
            else {
                Status st = cur.tick(run, ctx, out);
                if (st != Status.RUNNING) finish(st);
                return Status.RUNNING;
            }
        }
        // 防连击申请：抽到风弹做法就当场开始；抽到士兵珍珠交给它自己的节拍（下面 low.tick 接）
        if (comboAt != Long.MIN_VALUE && s.tick - comboAt <= 1) {
            comboAt = Long.MIN_VALUE;
            Entry pick = s.self.usingItem ? null : actions().byValue(c, Entry::immediate);
            if (pick != null && pick.skill == low) {
                if (low.comboRequest(s)) comboRunAt = s.tick;
            } else if (pick != null) {
                begin(mount, c, pick.skill);
                comboRunAt = s.tick;
                Status st = cur.tick(run, ctx, out);
                if (st != Status.RUNNING) finish(st);
                return Status.RUNNING;
            }
        } else comboAt = Long.MIN_VALUE;
        // 士兵珍珠照它自己的节拍：在跑的续跑、防连击的申请、被选中才开始（R7-4 起锤视图同样跑）
        if (low != null) {
            low.tick(mount, c, out);
            if (low.active()) return Status.RUNNING;
        }
        Entry want = actions().get(s.primary);
        if (want == null || want.skill == low || !want.skill.feasible(c, s.need) || !want.open.getAsBoolean()) return Status.RUNNING;
        begin(mount, c, want.skill);
        Status st = cur.tick(run, ctx, out);
        if (st != Status.RUNNING) finish(st);
        return Status.RUNNING;
    }

    private void begin(SkillRun mount, SkillContext c, GapTechnique pick) {
        comboRunAt = Long.MIN_VALUE;
        cur = pick;
        ctx = c.child(c.prof, Purpose.ESCAPE, mount.regOrder());
        run = pick.start(ctx);
        pick.started();
        picks.merge(pick.id(), 1, Integer::sum);
    }

    private void finish(Status st) {
        last = cur.id() + ":" + st.name().toLowerCase(java.util.Locale.ROOT);
        cur.done(st, ctx);
        run = null;
    }

    private static final class Wrapped extends GapTechnique {
        private final Displacement.Source inner;

        Wrapped(Displacement.Source inner) {
            super(0, null);
            this.inner = inner;
        }

        @Override Launch launch() { return inner instanceof Launch launch ? launch : null; }
        @Override public boolean ownsCarrier(SkillContext c) { return inner.ownsCarrier(c); }
        @Override public Set<Resource> held(Set<Resource> declared, Snapshot s) { return inner.held(declared, s); }
        @Override protected boolean means(SkillContext c) { return inner.ready(c) && inner.suitability(c) > 0; }
        @Override protected Displacement movement(SkillContext c) { return inner.movement(c); }
        @Override public String moveItem(SkillContext c) { return running() ? null : inner.moveItem(c); }
        @Override public double preference(HabitView h) { return inner.preference(h); }
        @Override public int tier(HabitView h) { return inner.tier(h); }
        @Override public double tagWeight(long tags) { return inner.tagWeight(tags); }

        @Override
        public String id() {
            return inner.id();
        }

        @Override
        public Set<Purpose> purposes() {
            return inner.purposes();
        }

        @Override
        public double suitability(SkillContext c) {
            return inner.suitability(c);
        }

        @Override
        public SkillRun start(SkillContext c) {
            return inner.start(c);
        }

        @Override
        public Status tick(SkillRun r, SkillContext c, IntentSink out) {
            return inner.tick(r, c, out);
        }

        @Override
        public Interruptibility interruptibility(SkillRun r) {
            return inner.interruptibility(r);
        }

        @Override
        public double commitment(SkillContext c) {
            return inner.commitment(c);
        }

        @Override
        public void forceEnd(Snapshot s) {
            inner.forceEnd(s);
        }
    }
}
