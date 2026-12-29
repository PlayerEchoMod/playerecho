package io.github.noncontextual.playerecho.brain.skill.reflex;

import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.UseAtom;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;

/** GUARD1228 / SHIELD1228 */
public final class ShieldReact extends Reflex {
    private final ShieldUse shield;

    public ShieldReact() {
        this(new ShieldUse());
    }

    public ShieldReact(ShieldUse shield) {
        this.shield = shield;
    }

    @Override
    public String id() {
        return "shieldReact";
    }

    @Override
    public Status tick(SkillRun r, SkillContext c, IntentSink out) {
        if (c.snap.fight.engage() && release(c)) out.submit(UseAtom.release(r));
        return Status.RUNNING;
    }

    @Override public boolean drafts() { return true; }

    @Override public Draft draft(SkillRun r, SkillContext c) {
        boolean release = release(c);
        var intent = release ? UseAtom.release(r) : null;
        return out -> {
            if (!c.snap.fight.engage()) return true;
            if (release(c) != release) return false;
            if (intent != null) out.submit(intent);
            return true;
        };
    }

    private boolean release(SkillContext c) {
        return shield.axeExchange(c) < 0;
    }
}
