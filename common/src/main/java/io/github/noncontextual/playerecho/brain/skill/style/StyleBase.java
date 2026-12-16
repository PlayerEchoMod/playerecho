package io.github.noncontextual.playerecho.brain.skill.style;

import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.Commitment;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Need;
import io.github.noncontextual.playerecho.brain.core.Range;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.skill.Continuation;
import io.github.noncontextual.playerecho.brain.skill.Interruptibility;
import io.github.noncontextual.playerecho.brain.core.Purpose;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;

import java.util.Set;

/**
 * 经共用接近原子动手的打法（击退流、暴击流、游击、弩、等高空龙；s2_design S2b）：挂在 {@link FightSlot} 里，被选中（或过渡续做）时它的 tick 跑一次接近原子的
 * 本打法分支；出手 / 侧移 / 卡距离 / 贴身间距 / 瞄准 / 持盾是各自的零件挂载，读本打法写的 Snapshot.fight。
 * <ul>
 * <li>资源门只管开始（gateOnlyStarts，S1 赶路同法）：腿 / 视角被吃、补给、拉弓、出门占着时这一 tick 不跑，需要照旧是打（4(d)）。</li>
 * <li>没活就交还（L-104）：tick 先问 ready，不成立回 FAILURE、不动。</li>
 * <li>过渡续做（裁决 2）：换到回血 / 避险 / 补给、本打法上一 tick 还在用接近原子走、仍有目标、腿没被拿走时维持类续做。</li>
 * <li>搭桥承诺（A5）：只在本打法这一 / 上一 tick 在走、仍可行、寻路器在搭桥中段时报。</li>
 * </ul>
 */
abstract class StyleBase implements FightStyle {
    final StyleDecl decl;
    Approach approach = new Approach(FightPort.NONE);

    StyleBase(StyleDecl decl) {
        this.decl = decl;
    }

    /** 接上本兵的共用接近原子（宿主建脑时） */
    public StyleBase approach(Approach a) {
        approach = a;
        return this;
    }

    /** 本打法这一 tick 的分支（已判过 ready） */
    abstract FightPort.Step run(SkillRun r, SkillContext c);

    @Override public Set<Purpose> purposes() { return Set.of(); }
    @Override public double suitability(SkillContext c) { return 1; }
    @Override public Range effectiveRange(SkillContext c) { return new Range(0, 0); }
    @Override public boolean countsForNear() { return false; }
    @Override public SkillRun start(SkillContext c) { return new SkillRun(this, null, Band.MAIN, c.regOrder, c.snap.tick, null); }
    @Override public Interruptibility interruptibility(SkillRun r) { return Interruptibility.ANY; }
    @Override public double preference(HabitView h) { return decl.preference(h); }
    @Override public int tier(HabitView h) { return decl.tier(h); }
    @Override public double tagWeight(long tags) { return decl.tagWeight(tags); }
    @Override public boolean gateOnlyStarts() { return true; }

    @Override
    public Status tick(SkillRun r, SkillContext c, IntentSink out) {
        if (chosen(c)) approach.legsLost = false;
        if (!ready(c)) return Status.FAILURE;
        run(r, c);
        return Status.RUNNING;
    }

    /** 本打法这一 tick 或上一 tick 用接近原子动过腿 */
    public boolean moving(long tick) {
        return approach.moving(this, tick);
    }

    @Override
    public double commitment(SkillContext c) {
        return moving(c.snap.tick) && ready(c) && approach.port().bridging() ? Commitment.of(c.habit, "bridge", "bridge") : 0;
    }

    @Override
    public Continuation continues(SkillContext c) {
        Need n = c.snap.need;
        if ((n == Need.HEAL || n == Need.AVOID || n == Need.SUPPLY) && moving(c.snap.tick) && !approach.legsLost && ready(c)) return Continuation.MAINTAIN;
        return FightStyle.super.continues(c);
    }

    @Override
    public void denied(SkillRun r, Intent i) {
        FightStyle.super.denied(r, i);
        if (i.has(Channel.MOVE_PLANAR)) approach.legsLost = true;
    }

    @Override
    public long progress() {
        return approach.steps();
    }

    @Override
    public void forceEnd(io.github.noncontextual.playerecho.brain.core.Snapshot s) {
        approach.forceEnd();
    }
}
