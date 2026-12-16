package io.github.noncontextual.playerecho.brain.skill.ranged;

import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.skill.*;

import java.util.Set;

/** Retains a started draw as a held client key; shot choice and explicit release belong to their owners. */
public final class CrossbowHold implements Skill {
    @Override public String id() { return "crossbowHold"; }
    @Override public Set<Purpose> purposes() { return Set.of(); }
    @Override public boolean ready(SkillContext c) { return true; }
    @Override public double suitability(SkillContext c) { return 1; }
    @Override public Range effectiveRange(SkillContext c) { return new Range(0, 0); }
    @Override public boolean countsForNear() { return false; }
    @Override public SkillRun start(SkillContext c) { throw new UnsupportedOperationException("mounted"); }
    @Override public Interruptibility interruptibility(SkillRun r) { return Interruptibility.ANY; }

    @Override
    public Status tick(SkillRun r, SkillContext c, IntentSink out) {
        if (holding(c)) out.submit(hold(r));
        return Status.RUNNING;
    }

    @Override public boolean drafts() { return true; }

    @Override public Draft draft(SkillRun r, SkillContext c) {
        boolean holding = holding(c);
        Intent intent = holding ? hold(r) : null;
        return out -> {
            if (holding(c) != holding) return false;
            if (intent != null) out.submit(intent);
            return true;
        };
    }

    private static boolean holding(SkillContext c) {
        return c.self().usingItem && ItemIds.CROSSBOW.equals(c.self().activeItem);
    }

    private static Intent hold(SkillRun r) { return Intent.of(r).put(Channel.MOUSE_R, Button.HOLD); }
}
