package io.github.noncontextual.playerecho.brain.skill.style;

import io.github.noncontextual.playerecho.brain.control.Fetch;
import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.skill.*;

import java.util.List;
import java.util.Set;

/** FLUID1226 */
public final class Pour implements FightStyle {
    private final BucketCast cast;
    private static final List<String> BUCKETS = Fluid.ALL.stream().map(f -> f.bucket).toList();
    private final PlaceProbe probe;
    private long evaluated = Long.MIN_VALUE;
    private FluidTrial offer, active;
    private double score;
    private BucketCast.Action action;

    public Pour(PlaceProbe probe, BucketCast cast) {
        this.probe = probe;
        this.cast = cast;
    }

    @Override public String id() { return "pour"; }
    @Override public Set<Purpose> purposes() { return Set.of(Purpose.ATTACK); }
    @Override public boolean opensCompetition(Snapshot s) { return offer != null && evaluated == s.tick; }
    @Override public boolean controlsUse() { return true; }
    @Override public List<String> reservedItems() { return BUCKETS; }
    @Override public boolean holdsSelection(SkillContext c) { return active != null; }
    @Override public void registerActions(SkillContext c) {
        FightStyle.super.registerActions(c);
        BodyPlay.add(c, this, (ctx, mine, his) -> {
            if (his == null || active != null || !cast.available(ctx.snap)) return 0;
            var found = best(ctx, mine, his);
            return found == null ? 0 : found.score;
        });
    }
    @Override public SkillRun start(SkillContext c) {
        return new SkillRun(this, Purpose.ATTACK, Band.MAIN, c.regOrder, c.snap.tick, c.snap.situation);
    }

    private record Best(FluidTrial trial, double score) {}

    private Best best(SkillContext c) {
        var t = c.target();
        return t == null ? null : best(c, Contact.Body.self(c.snap), Contact.Body.seen(t));
    }

    private Best best(SkillContext c, Contact.Body mine, Contact.Body his) {
        var s = c.snap;
        var t = c.target();
        var me = s.self;
        if (t == null || !t.visible || s.combatDefendOnly || me.usingItem || me.vehicle || me.gliding
                || !me.onGround || s.descend.screenOpen || !Fluid.carried(s.inv) || !probe.placeAllowed()) return null;
        var cells = new java.util.LinkedHashSet<Vec3>();
        Vec3 there = his.pos();
        if (t.onGround && there.y() == Math.floor(there.y())) {
            cells.add(WaterFlow.cell(there));
            cells.add(WaterFlow.cell(there.add(Footing.after(me.pos, t, cast.gap).sub(t.pos))));
        }
        cells.add(WaterFlow.cell(me.pos.add(me.lastMove.scale(cast.gap))));
        for (var mate : s.host.friends) if (cells.size() < 4 && mate.contact().fire() > 0)
            cells.add(WaterFlow.cell(mate.pos().add(new Vec3(mate.velocity().x() * cast.gap, 0, mate.velocity().z() * cast.gap))));
        if (cells.size() < 4) {
            Vec3 near = s.buff.inLava || s.web.feetWeb ? me.pos : there;
            Vec3 diff = (near == me.pos ? there : me.pos).sub(near);
            cells.add(WaterFlow.cell(near).add(Math.abs(diff.x()) > Math.abs(diff.z())
                    ? new Vec3(Math.signum(diff.x()), 0, 0) : new Vec3(0, 0, Math.signum(diff.z()))));
        }
        FluidTrial best = null;
        double before = Double.NaN, top = 0;
        for (var f : Fluid.ALL) {
            if (!s.inv.has(f.bucket) || active != null && (f != active.material() || s.inv.where(f.bucket).pack())) continue;
            for (Vec3 cell : cells) {
                var trial = cast.quote(c, t, mine, his, f, cell, 0);
                if (trial == null) continue;
                double value = trial.gain();
                var contact = trial.foe();
                if (contact.until() > contact.from() && t.onGround && !t.webFeet && !t.webHead
                        && t.lead().horizontalLength() > f.stride()) {
                    if (Double.isNaN(before)) before = Composition.after(c, Footing.Scene.NOW);
                    var scene = new Footing.Scene(TrialGround.EMPTY, null, 0, trial.delay() + trial.keep(),
                            contact.from(), contact.until(), f.stride());
                    value += Composition.after(c, scene) - before;
                }
                if (value > top) {
                    best = trial;
                    top = value;
                }
            }
        }
        return best == null ? null : new Best(best, top);
    }

    @Override public boolean ready(SkillContext c) {
        if (active != null) return true;
        if (!cast.available(c.snap)) return false;
        if (evaluated != c.snap.tick) {
            evaluated = c.snap.tick;
            var found = best(c);
            offer = found == null ? null : found.trial;
            score = found == null ? 0 : found.score;
        }
        return offer != null;
    }

    /** 倒桶比接着砍多值的，已扣倒桶和重新蓄力这几 tick 少砍的 */
    private double lead(Snapshot s) {
        return offer == null ? 0 : score - AttackUtility.missed(s, offer.effect().handsFree() + s.inv.bestMeleeCd);
    }

    @Override public double value(SkillContext c) {
        return c.target() == null || !ready(c) ? Double.NaN : AttackUtility.ground(c.snap) + lead(c.snap);
    }

    @Override public double itemWorth(SkillContext c, double fight) {
        return c.target() == null || !ready(c) ? 0 : Math.max(0, lead(c.snap));
    }

    @Override public String moveItem(SkillContext c) {
        return active == null && ready(c) ? Fetch.need(c.snap, offer.material().bucket) : null;
    }

    @Override public Status tick(SkillRun r, SkillContext c, IntentSink out) {
        var s = c.snap;
        if (!ready(c)) return Status.FAILURE;
        if (active == null) {
            active = offer;
            action = cast.start(s, active.material().bucket);
        }
        Status result = action.step(r, s, out, () -> {
            var found = best(c);
            return found == null ? null : found.trial;
        });
        if (result != Status.RUNNING) active = null;
        return result;
    }

    @Override public void suspend(SkillRun r, SkillContext c) { active = null; }
    @Override public void forceEnd(Snapshot s) { active = null; }
}
