package io.github.noncontextual.playerecho.brain.skill;

import io.github.noncontextual.playerecho.brain.core.AtomFailMemory;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.data.ProfParams;
import io.github.noncontextual.playerecho.brain.core.Purpose;

/** 技能能读到的全部东西（§2.3）；没有任何身份字段 */
public final class SkillContext {
    public final Snapshot snap;
    public final ProfParams prof;
    public final HabitView habit;
    public final Purpose purpose;
    public final Rng rng;
    /** start() 建 SkillRun 时用的仲裁顺序（调度方的挂载位置） */
    public final int regOrder;
    /** 本兵的通用失败记忆（atoms_framework §7.1）；单测里可为 null */
    public final AtomFailMemory fails;
    public final ActionBook actions;

    // Fabric fixtures still pass null in the former WorldQuery position.
    public SkillContext(Snapshot snap, Void unused, ProfParams prof, HabitView habit, Purpose purpose, Rng rng) {
        this(snap, prof, habit, purpose, rng, 0, null);
    }

    public SkillContext(Snapshot snap, Void unused, ProfParams prof, HabitView habit, Purpose purpose, Rng rng, int regOrder) {
        this(snap, prof, habit, purpose, rng, regOrder, null);
    }

    public SkillContext(Snapshot snap, Void unused, ProfParams prof, HabitView habit, Purpose purpose, Rng rng, int regOrder, AtomFailMemory fails) {
        this(snap, prof, habit, purpose, rng, regOrder, fails);
    }

    public SkillContext(Snapshot snap, ProfParams prof, HabitView habit, Purpose purpose, Rng rng, int regOrder, AtomFailMemory fails) {
        this(snap, prof, habit, purpose, rng, regOrder, fails, null);
    }

    public SkillContext(Snapshot snap, ProfParams prof, HabitView habit, Purpose purpose, Rng rng, int regOrder, AtomFailMemory fails, ActionBook actions) {
        this.actions = actions;
        this.snap = snap;
        this.prof = prof;
        this.habit = habit;
        this.purpose = purpose;
        this.rng = rng;
        this.regOrder = regOrder;
        this.fails = fails;
    }

    public SkillContext child(ProfParams params, Purpose work, int order) {
        return new SkillContext(snap, params, habit, work, rng, order, fails, actions);
    }

    public Snapshot.SelfView self() {
        return snap.self;
    }

    public Snapshot.EnemyView target() {
        return snap.target();
    }
}
