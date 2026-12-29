package io.github.noncontextual.playerecho.brain.skill.style;

import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Prof;
import io.github.noncontextual.playerecho.brain.core.Range;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.skill.Continuation;
import io.github.noncontextual.playerecho.brain.core.Purpose;
import io.github.noncontextual.playerecho.brain.skill.Skill;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;
import io.github.noncontextual.playerecho.brain.skill.ActionPool;

import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** ROSTER1226 */
public final class FightSlot implements Skill {
    private static final Range NONE = new Range(0, 0);

    private final Approach approach;
    private record Option(StyleBase skill) implements ActionPool.Entry {
        @Override public String key() { return skill.id(); }
    }

    private final ActionPool<Option> actions;
    private final Map<Skill, SkillRun> owners = new IdentityHashMap<>();

    public FightSlot(Approach approach, List<? extends StyleBase> styles) {
        this.approach = approach;
        for (StyleBase s : styles) s.approach(approach);
        actions = new ActionPool<>(styles.stream().map(Option::new).toList());
    }

    @Override public String id() { return "fight"; }
    @Override public List<Skill> techniques() { return actions.skills(); }
    @Override public Set<Purpose> purposes() { return Set.of(Purpose.ATTACK); }
    @Override public SkillRun start(SkillContext c) { throw new UnsupportedOperationException("fight is mounted, not started"); }
    @Override public boolean gateOnlyStarts() { return true; }

    @Override
    public String moveItem(SkillContext c) {
        Option option = actions.chosen(c);
        return option == null ? null : option.skill.moveItem(c);
    }

    @Override public boolean drafts() { return true; }

    @Override
    public Draft draft(SkillRun r, SkillContext c) {
        var geometry = approach.port().draft(c);
        return geometry == null ? null : out -> geometry.commit(() -> {
            long start = Prof.t0();
            tick(r, c, out);
            Prof.lap("skill:fightDraftApply", start);
        });
    }

    @Override
    public boolean ready(SkillContext c) {
        return actions.anyReady(c);
    }

    /** 本 tick 要跑的打法：被选中的那个；没被选中（续做）时上一次用接近原子的那个；都没有为 null */
    StyleBase current(SkillContext c) {
        Option option = actions.chosen(c);
        return option != null ? option.skill : running();
    }

    /** 上一次用接近原子的打法（不是本挂载的打法——弓、锤打法——为 null） */
    StyleBase running() {
        var owner = approach.owner();
        if (!(owner instanceof StyleBase style)) return null;
        Option option = actions.get(style.id());
        return option != null && option.skill == style ? style : null;
    }

    @Override
    public Status tick(SkillRun r, SkillContext c, IntentSink out) {
        StyleBase k = current(c);
        if (k == null) return Status.FAILURE;
        SkillRun o = owners.computeIfAbsent(k, x -> new SkillRun(x, r.purpose, r.band(), r.regOrder(), c.snap.tick, null));
        return k.tick(o, c, out);
    }

    /** 搭桥承诺（A5）：只由上一次用接近原子、此刻在走的那个打法报 */
    @Override
    public double commitment(SkillContext c) {
        StyleBase k = running();
        return k == null ? 0 : k.commitment(c);
    }

    @Override
    public Continuation continues(SkillContext c) {
        StyleBase k = running();
        return k == null ? Continuation.NONE : k.continues(c);
    }

    /** 腿的占用（SkillClaims holds fight FIGHTING）：本挂载的打法这一 / 上一 tick 在接近原子的非交战阶段（弓的追射、锤地面组用同一原子时不算） */
    public boolean holding(long tick) {
        return running() != null && approach.held(tick);
    }

    @Override
    public long progress() {
        return approach.steps();
    }

    @Override
    public void forceEnd(Snapshot s) {
        approach.forceEnd();
    }
}
