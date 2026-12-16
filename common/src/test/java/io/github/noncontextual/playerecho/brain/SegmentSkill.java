package io.github.noncontextual.playerecho.brain;

import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.IntentOwner;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Range;
import io.github.noncontextual.playerecho.brain.skill.Interruptibility;
import io.github.noncontextual.playerecho.brain.core.Purpose;
import io.github.noncontextual.playerecho.brain.skill.Skill;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;

import java.util.Set;

/**
 * 测试夹具：一段代码整块包成技能（原 brain/skill/legacy 的旧段包装；AG1128 R5 起生产里没有旧段，搬到测试侧）：门控恒真、一直 RUNNING、不可打断，
 * Body 写下的按键作为 Intent 交出来。仲裁顺序 / 上下文类测试用
 */
public abstract class SegmentSkill implements Skill {
    @FunctionalInterface
    public interface Body {
        void run(IntentOwner owner, IntentSink out);
    }

    private static final Range ANY = new Range(0, Double.MAX_VALUE);

    private final Body body;
    private java.util.function.ToDoubleFunction<SkillContext> commit = c -> 0;

    protected SegmentSkill(Body body) {
        this.body = body;
    }

    /** 承诺锁的读数（N3 §2.2：旧段里的倒退搭路由宿主报）；返回自己便于链式 */
    public SegmentSkill commit(java.util.function.ToDoubleFunction<SkillContext> f) {
        commit = f;
        return this;
    }

    @Override
    public double commitment(SkillContext c) {
        return commit.applyAsDouble(c);
    }

    /** 挂载：band 取段自己的，全局 RNG、不读 prof / habit */
    public static BrainHost.Mount mount(SegmentSkill s) {
        return new BrainHost.Mount(s, s.band(), null, null, io.github.noncontextual.playerecho.brain.core.GlobalRng.INSTANCE);
    }

    /** 本技能的 Intent 默认 band */
    public abstract Band band();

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
        return ANY;
    }

    @Override
    public boolean countsForNear() {
        return false;
    }

    @Override
    public SkillRun start(SkillContext c) {
        return new SkillRun(this, purposes().isEmpty() ? null : purposes().iterator().next(), band(), 0, c.snap.tick, null);
    }

    @Override
    public Status tick(SkillRun r, SkillContext c, IntentSink out) {
        body.run(r, out);
        return Status.RUNNING;
    }

    @Override
    public Interruptibility interruptibility(SkillRun r) {
        return Interruptibility.NEVER;
    }
}
