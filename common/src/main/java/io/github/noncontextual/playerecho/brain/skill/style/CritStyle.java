package io.github.noncontextual.playerecho.brain.skill.style;

import io.github.noncontextual.playerecho.brain.skill.melee.Footwork;

/** 暴击流：走位顺着跳劈（Footwork.style = critTiming） */
public final class CritStyle extends MeleeFamily {
    public CritStyle() {
        super(StyleDecl.CRIT, Footwork.CRIT);
    }

    @Override public String id() { return "critStyle"; }

    @Override boolean skirmish() { return false; }
}
