package io.github.noncontextual.playerecho.brain.skill.style;

import io.github.noncontextual.playerecho.brain.skill.melee.Footwork;

/** 击退流：走位顺着疾跑一击（Footwork.style = sprintHit） */
public final class KnockStyle extends MeleeFamily {
    public KnockStyle() {
        super(StyleDecl.KNOCK, Footwork.KNOCK);
    }

    @Override public String id() { return "knockStyle"; }

    @Override boolean skirmish() { return false; }
}
