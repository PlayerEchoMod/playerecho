package io.github.noncontextual.playerecho.brain.skill.style;

import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;

/** 追（CART1211）：和弓、弩、近战同层比期望伤害；价值 = 到了以后近战能打出的 × e^(−走到的 tick / H)，走法同近战的共用接近原子 */
public final class ChaseStyle extends StyleBase {
    public ChaseStyle() {
        super(StyleDecl.CHASE);
    }

    @Override public String id() { return "chaseStyle"; }

    @Override
    public boolean ready(SkillContext c) {
        return c.snap.target() != null && !c.snap.combatDefendOnly;
    }

    @Override public double selectionFactor(SkillContext c) { return AttackUtility.chaseFactor(c.snap); }

    @Override
    FightPort.Step run(SkillRun r, SkillContext c) {
        return approach.melee(r, c, this, id(), false);
    }
}
