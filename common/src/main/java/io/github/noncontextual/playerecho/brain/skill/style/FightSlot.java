package io.github.noncontextual.playerecho.brain.skill.style;

import io.github.noncontextual.playerecho.brain.control.Fetch;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Prof;
import io.github.noncontextual.playerecho.brain.core.Range;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.skill.Continuation;
import io.github.noncontextual.playerecho.brain.skill.Interruptibility;
import io.github.noncontextual.playerecho.brain.core.Purpose;
import io.github.noncontextual.playerecho.brain.skill.Skill;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;
import io.github.noncontextual.playerecho.brain.skill.TechniqueHost;

import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 打法挂载（s2_design S2b，MAIN band、只在没锤视图）：一个挂载装弩、等高空龙、游击、击退流、暴击流五个打法
 * （TechniqueHost，同逃生挂载 EscapeSlot）。Brain 把每个打法当一条 FIGHT 候选；选中其一时本挂载放行、跑被选中的那个，过渡续做时跑上一次用接近原子的那个。
 * 共用一份资源声明（SkillClaims fight 行：claims LEGS LOOK，selfblind = 门每 tick 重判，同旧近战段）、一份腿的占用（FIGHTING：接近原子非交战阶段这一 /
 * 上一 tick 占着腿）与推进契约。
 * 弓、弩与近战同层，等龙兜底。选中后沿用 Skill.holdsSelection 的承诺。
 * 各打法的意图归各自的 owner（打法 id，regOrder / band 同本挂载），诊断与 GameTest 读到的持有者名字是打法 id
 */
public final class FightSlot implements Skill, TechniqueHost {
    private static final Range NONE = new Range(0, 0);

    private final Approach approach;
    private final List<Skill> styles;
    private final Map<Skill, SkillRun> owners = new IdentityHashMap<>();

    public FightSlot(Approach approach, List<? extends StyleBase> styles) {
        this.approach = approach;
        for (StyleBase s : styles) s.approach(approach);
        this.styles = List.copyOf(styles);
    }

    /** 宿主的标准组装：弩、等龙、游击、击退流、暴击流 */
    public static FightSlot of(Approach approach, io.github.noncontextual.playerecho.brain.skill.melee.Footwork footwork) {
        return new FightSlot(approach, List.of(new CrossbowStyle(), new DragonWaitStyle(), new SkirmishStyle().footwork(footwork),
                new KnockStyle().footwork(footwork), new CritStyle().footwork(footwork), new ChaseStyle()));
    }

    @Override public String id() { return "fight"; }
    @Override public List<Skill> techniques() { return styles; }
    @Override public Set<Purpose> purposes() { return Set.of(Purpose.ATTACK); }
    @Override public double suitability(SkillContext c) { return 1; }
    @Override public Range effectiveRange(SkillContext c) { return NONE; }
    @Override public boolean countsForNear() { return false; }
    @Override public SkillRun start(SkillContext c) { throw new UnsupportedOperationException("fight is mounted, not started"); }
    @Override public Interruptibility interruptibility(SkillRun r) { return Interruptibility.ANY; }
    @Override public boolean gateOnlyStarts() { return true; }

    @Override
    public String moveItem(SkillContext c) {
        return CrossbowStyle.ID.equals(c.snap.primary) ? Fetch.need(c.snap, ItemIds.CROSSBOW) : null;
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
        for (Skill k : styles) if (k.ready(c)) return true;
        return false;
    }

    /** 本 tick 要跑的打法：被选中的那个；没被选中（续做）时上一次用接近原子的那个；都没有为 null */
    StyleBase current(SkillContext c) {
        for (Skill k : styles) if (k.chosen(c)) return (StyleBase) k;
        return running();
    }

    /** 上一次用接近原子的打法（不是本挂载的打法——弓、锤打法——为 null） */
    StyleBase running() {
        for (Skill k : styles) if (approach.owner() == k) return (StyleBase) k;
        return null;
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
