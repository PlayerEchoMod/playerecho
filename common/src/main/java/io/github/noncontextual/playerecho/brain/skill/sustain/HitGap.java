package io.github.noncontextual.playerecho.brain.skill.sustain;

import io.github.noncontextual.playerecho.brain.control.StepAtom;
import io.github.noncontextual.playerecho.brain.control.nav.BlockGrid;
import io.github.noncontextual.playerecho.brain.core.AtomResult;
import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.skill.melee.OpeningHit;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.HealingFood;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Move;
import io.github.noncontextual.playerecho.brain.core.Need;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Purpose;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;
import io.github.noncontextual.playerecho.brain.skill.escape.GapTechnique;
import io.github.noncontextual.playerecho.brain.skill.escape.SprintKnockbackGap;
import io.github.noncontextual.playerecho.brain.skill.style.NeedValue;

import java.util.function.Supplier;

/** COMPOSE1227 */
public final class HitGap extends GapTechnique {
    enum Phase { STRIKE, BACK }

    /** 出手阶段的兜底（tick），CALIB1212（utility_unify_1211.md）：实测最长 × 2 */
    static final int STRIKE_TICKS = 46;
    /** 原版受击硬直（tick）：打中后这么久还没窗口 = 这一手没打出空档 */
    static final int HURT = 10;
    private final Supplier<BlockGrid> grid;
    private final StepAtom step = new StepAtom();
    private final OpeningHit hit = new OpeningHit();

    @Override protected double assess(SkillContext c, Need need) {
        boolean striking = !running() || phase == Phase.STRIKE && !awaiting;
        return strike(c, need, striking ? hit : null, running() ? tracked(c.snap) : c.target(), false, STRIKE_TICKS);
    }

    private Phase phase = Phase.STRIKE;
    private long phaseAt, hitAt;
    private int targetId = -1, misses;
    /** 出手前，吃一口的时间里会挨多少 */
    private double before;
    /** 打了一下、还在等它的效果回报 */
    private boolean awaiting;
    /** 本 tick 做了什么（[knock] 诊断行）*/
    private String act = "-";

    /** grid：本 tick 的只读网格，退的方向避开墙 / 悬崖（同 RetreatGap）；null = 直线远离 */
    public HitGap(Supplier<BlockGrid> grid) {
        super(WALK_EXPOSURE, null);
        this.grid = grid;
    }

    @Override
    public String id() {
        return "gap:hit";
    }

    @Override
    public Need serves() {
        return Need.HEAL;
    }

    @Override
    public boolean servesNeed(Need n) {
        return n == Need.HEAL;
    }

    /** 这一手换来了空档：吃一口的时间里比出手前挨得少，再退也不比现在就吃划算 */
    private boolean window(Snapshot.EnemyView t, SkillContext c) {
        if (pressure(c.snap) >= before) return false;
        var bid = t.visible ? opening(c.snap, t, Need.HEAL).walk(c.habit) : null;
        return bid == null || bid.gain() <= 0;
    }

    private static double pressure(Snapshot s) { return NeedValue.during(s, HealingFood.remaining(s)); }

    @Override
    protected boolean means(SkillContext c) {
        Snapshot.SelfView me = c.snap.self;
        if (!me.onGround || me.inWater || me.climbing || me.vehicle || me.gliding) return false;
        Snapshot.EnemyView t = c.snap.target();
        // 对手脚在网里：击退被网吃掉（design/web_play.md §1.1），出一手开不出窗口
        return t != null && t.visible && !t.webFeet && hit.choose(c, t, false, STRIKE_TICKS);
    }

    @Override
    public SkillRun start(SkillContext c) {
        Snapshot s = c.snap;
        Snapshot.EnemyView t = s.target();
        targetId = t == null ? -1 : t.id;
        phase = Phase.STRIKE;
        before = pressure(s);
        phaseAt = s.tick;
        hitAt = -1;
        misses = 0;
        awaiting = false;
        return new SkillRun(this, Purpose.ESCAPE, Band.ESCAPE, c.regOrder, s.tick, s.situation);
    }

    private Snapshot.EnemyView tracked(Snapshot s) {
        for (Snapshot.EnemyView e : s.targets) if (e.id == targetId) return e;
        Snapshot.EnemyView t = s.target();
        return t != null && t.id == targetId ? t : null;
    }

    @Override
    public Status tick(SkillRun r, SkillContext c, IntentSink out) {
        step.fails(c.fails);
        Phase was = phase;
        act = was == Phase.STRIKE ? "-" : "back";
        Status st = step(r, c, out);
        var d = SprintKnockbackGap.debug;
        // [knock] 诊断行（R3-11）：出手阶段每 tick、换阶段与结束时
        if (d != null && (was == Phase.STRIKE || phase != was || st != Status.RUNNING)) {
            String ph = was.name().toLowerCase(java.util.Locale.ROOT) + (phase != was ? "->" + phase.name().toLowerCase(java.util.Locale.ROOT) : "");
            d.accept(SprintKnockbackGap.line(id(), c.snap, tracked(c.snap), ph, act, hit.result(), misses, st));
        }
        return st;
    }

    private Status step(SkillRun r, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        long now = s.tick;
        hit.observe(s);
        Snapshot.EnemyView t = tracked(s);
        if (t == null || !t.located()) return Status.SUCCESS;
        switch (phase) {
            case STRIKE -> {
                // 上一下的效果回报了（ItemAttack 两 tick 内结掉）：打中转去退，打空 / 没执行再打一下，第二下也没中算失败
                if (awaiting && (hit.opened(t) || !hit.observing(now))) {
                    awaiting = false;
                    AtomResult res = hit.result();
                    if (hit.opened(t)) {
                        hitAt = now;
                        phase = Phase.BACK;
                        phaseAt = now;
                        RetreatGap.backOff(r, s, c, t, step, grid == null ? null : grid.get(), out);
                        return Status.RUNNING;
                    }
                    if ((res == null || res.kind() != AtomResult.Kind.PREMISE_LOST) && ++misses >= 2) return Status.FAILURE;
                }
                if (now - phaseAt > STRIKE_TICKS) return Status.FAILURE;
                if (awaiting) return Status.RUNNING;
                if (!hit.choose(c, t, false, STRIKE_TICKS - (int) (now - phaseAt))) return window(t, c) ? Status.SUCCESS : Status.FAILURE;
                Intent look = Intent.of(r).put(Channel.LOOK, SprintKnockbackGap.look(c, t)).put(Channel.MOVE_PLANAR, Move.NONE);
                if (hit.slot() >= 0 && s.inv.selected != hit.slot()) look.select(hit.slot());
                out.submit(look);
                if (hit.aimed(c, t)) {
                    Intent click = hit.click(s, r, t);
                    if (click != null) {
                        out.submit(click);
                        awaiting = true;
                        act = "click";
                    }
                }
            }
            case BACK -> {
                if (window(t, c)) return Status.SUCCESS;
                if (now - hitAt > HURT) return Status.FAILURE;
                RetreatGap.backOff(r, s, c, t, step, grid == null ? null : grid.get(), out);
            }
        }
        return Status.RUNNING;
    }
}
