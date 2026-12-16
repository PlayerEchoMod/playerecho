package io.github.noncontextual.playerecho.brain.skill.style;

import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.melee.Footwork;

/** 暴击流（裁决 1，作者 11-06 傍晚：贴脸对砍、血多时偏它）：选了有承诺（同层不重抽，换层照换）；走位按暴击流（Footwork.style = critTiming，A35） */
public final class CritStyle extends MeleeFamily {
    public CritStyle() {
        super(StyleDecl.CRIT, Footwork.CRIT);
    }

    @Override public String id() { return "critStyle"; }

    @Override boolean skirmish() { return false; }

    @Override public boolean holdsSelection(SkillContext c) { return holdCloseMelee(c.snap); }

    @Override public double selectionFactor(SkillContext c) { return AttackUtility.meleeFactor(c.snap, 0.35, 0.5); }
}
