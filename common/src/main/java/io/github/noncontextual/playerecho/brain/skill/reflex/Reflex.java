package io.github.noncontextual.playerecho.brain.skill.reflex;

import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.Range;
import io.github.noncontextual.playerecho.brain.data.ProfParams;
import io.github.noncontextual.playerecho.brain.skill.Interruptibility;
import io.github.noncontextual.playerecho.brain.core.Purpose;
import io.github.noncontextual.playerecho.brain.skill.Skill;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;

import java.util.Set;

/** 常驻反射（situations.json reflexes）：不经选择器，每 tick 都跑，每步一 tick */
abstract class Reflex implements Skill {
    private static final Range ANY = new Range(0, Double.MAX_VALUE);

    @Override
    public Set<Purpose> purposes() {
        return Set.of();
    }

    @Override
    public boolean ready(SkillContext c) {
        return true;
    }

    @Override
    public double suitability(SkillContext c) {
        return 1;
    }

    @Override
    public Range effectiveRange(SkillContext c) {
        return ANY;
    }

    @Override
    public boolean countsForNear() {
        return false;
    }

    @Override
    public SkillRun start(SkillContext c) {
        return new SkillRun(this, null, Band.REFLEX, 0, c.snap.tick, null);
    }

    @Override
    public Interruptibility interruptibility(SkillRun r) {
        return Interruptibility.ANY;
    }

    @Override
    public void denied(SkillRun r, Intent i) {
        Skill.super.denied(r, i);
        onDenied(i);
    }

    void onDenied(Intent i) {}

    static double num(ProfParams p, String skill, String key) {
        double v = p.num(key, Double.NaN);
        if (Double.isNaN(v)) throw new IllegalStateException(skill + ": missing param " + key);
        return v;
    }
}
