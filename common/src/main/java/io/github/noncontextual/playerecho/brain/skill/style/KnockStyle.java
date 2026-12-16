package io.github.noncontextual.playerecho.brain.skill.style;

import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.melee.Footwork;

/** 击退流（裁决 1，作者 11-06 傍晚：血少 / 想控距时偏它）：选了有承诺（同层不重抽，换层照换）；走位按击退流（Footwork.style = sprintHit，A35） */
public final class KnockStyle extends MeleeFamily {
    public KnockStyle() {
        super(StyleDecl.KNOCK, Footwork.KNOCK);
    }

    @Override public String id() { return "knockStyle"; }

    @Override boolean skirmish() { return false; }

    @Override public boolean holdsSelection(SkillContext c) { return holdCloseMelee(c.snap); }

    @Override public double selectionFactor(SkillContext c) { return AttackUtility.meleeFactor(c.snap, 0.20, 0.5); }
}
