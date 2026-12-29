package io.github.noncontextual.playerecho.brain.skill.melee;

import io.github.noncontextual.playerecho.brain.control.Fetch;
import io.github.noncontextual.playerecho.brain.control.route.Primitives;
import io.github.noncontextual.playerecho.brain.core.AtomResult;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.Button;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.ItemAttack;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Knockback;
import io.github.noncontextual.playerecho.brain.core.ShieldFront;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.data.NullTuning;
import io.github.noncontextual.playerecho.brain.skill.Proficiency;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;

/** COMPOSE1227 */
public final class OpeningHit {
    static final float READY = 0.9f;
    private final ItemAttack hit = new ItemAttack(null);
    private double before;
    private int hurt;
    private long pressed;
    private boolean piercing, ready, reaches;
    private int slot, at, budget;
    private long evaluated = Long.MIN_VALUE;
    private Snapshot.EnemyView subject;
    private double pushed, forward, recovery;
    private boolean running;

    public int at() { return at; }
    public double pushed() { return pushed; }
    public double forward() { return forward; }
    public double recovery() { return recovery; }
    public boolean running() { return running; }

    public int slot() { return slot; }
    public boolean reaches() { return reaches; }
    public boolean ready() { return ready; }
    public boolean needsSprint() { return !piercing; }
    public AtomResult result() { return hit.result(); }
    public void observe(Snapshot s) { hit.observe(s); }

    public static boolean inRange(Snapshot s, Snapshot.EnemyView t) {
        if (t.inReach) return true;
        if (t != s.target()) return false;
        var list = s.mace.weapons;
        for (int i = 0; i < list.size(); i++) {
            var w = list.get(i);
            if (w.piercing() && w.reaches(t.reachDist) && w.selectable(s)) return true;
        }
        return false;
    }

    public static String fetch(SkillContext c) {
        var s = c.snap;
        if (!s.mace.strikes.isEmpty() || s.mace.mace >= 0) return null;
        String best = Arms.fetch(s, Arms.best(s, c.habit));
        return best != null ? best : trained(c) ? Fetch.need(s, ItemIds.SPEAR) : null;
    }

    private static boolean trained(SkillContext c) {
        return c.habit == null || Proficiency.tier(c.habit, "spearStab") > 0;
    }

    public boolean choose(SkillContext c, Snapshot.EnemyView t, boolean sprint, int patience) {
        var s = c.snap;
        if (t == null || !t.visible || s.ceasefire || s.mainHeld()) return false;
        var options = s.mace.strikes;
        if (!options.isEmpty() && s.tick == evaluated && subject == t && budget == patience && sprint == running)
            return slot >= 0;
        subject = t;
        evaluated = s.tick;
        budget = patience;
        running = sprint;
        at = 1;
        pushed = forward = recovery = 0;
        if (options.isEmpty()) {
            var main = Arms.main(s, c.habit);
            slot = main == null ? s.mace.mace : main.slot();
            piercing = false;
            reaches = t.inReach;
            ready = s.self.attackProgress >= READY;
            return sprint ? slot >= 0 : reaches && s.mace.weapon(s.inv.selected) == null;
        }
        double x = t.pos.x() - s.self.pos.x(), z = t.pos.z() - s.self.pos.z();
        var lead = t.lead();
        double drift = (x * lead.x() + z * lead.z()) / Math.max(1e-6, Math.hypot(x, z));
        boolean guarded = (t.blocking || t.raising) && ShieldFront.inFront(t, s.self.pos);
        double best = Double.NEGATIVE_INFINITY;
        slot = -1;
        for (int i = 0; i < options.size(); i++) {
            var w = options.get(i);
            if (!w.selectable(s)) continue;
            boolean held = w.slot() == s.inv.selected;
            boolean range = t.inReach;
            if (w.piercing()) {
                if (t != s.target() || t.clearTicks > 0 || t.allyInCrosshair || !trained(c)) continue;
                range = held && s.mace.spearCrosshair || w.reaches(t.reachDist);
                if (!range && !(t.reachDist > w.maxReach())) continue;
            }
            if (!range && !sprint) continue;
            int wait = Exchange.due(c, t, w);
            if (wait > patience) continue;
            double approach = range ? 0 : Math.max(0, t.dist - w.maxReach() - w.margin());
            int delay = Math.max(wait, (int) Math.ceil(approach / Primitives.RUN));
            if (!w.piercing() && sprint && !s.self.sprinting) delay = Math.max(1, delay);
            var path = new Knockback(drift, t.onGround ? 0 : lead.y(), drift, t.pushWall, t.onGround);
            Exchange.push(path, w, guarded, sprint);
            for (int j = 0; j < Snapshot.EnemyView.CLIENT_LAG; j++) path.advance(0);
            double impulse = Ballistics.lungeImpulse(s, w.lunge()) * Math.cos(Math.toRadians(s.self.pitch));
            double own = Ballistics.impulseRange(impulse, (int) Snapshot.EnemyView.CLIENT_LAG);
            double score = path.x - own - approach - delay * Primitives.RUN;
            if (score < best || score == best && !held) continue;
            best = score;
            at = delay + 1;
            pushed = path.x;
            forward = own + approach;
            recovery = w.cooldown();
            slot = w.slot();
            piercing = w.piercing();
            ready = wait == 0 && held;
            reaches = range;
        }
        return slot >= 0;
    }

    public boolean aimed(SkillContext c, Snapshot.EnemyView t) {
        if (t.allyInCrosshair) return false;
        if (piercing) return t == c.target() && c.snap.inv.selected == slot && c.snap.mace.spearCrosshair;
        if (t.crosshair) return true;
        if (!t.inReach) return false;
        double lead = NullTuning.get().aimLeadTicks;
        return AimTrack.onBox(c, t, AimTrack.predictedPoint(c, t, lead), lead);
    }

    public Intent click(Snapshot s, SkillRun r, Snapshot.EnemyView t) {
        if (s.self.usingItem || !ready || !reaches || slot >= 0 && s.inv.selected != slot) return null;
        before = t.dist;
        pressed = s.tick;
        hurt = t.hurtTime;
        var input = hit.click(s, r, t, Button.CLICK, piercing ? ItemAttack.Basis.SPEAR : ItemAttack.Basis.SEEN);
        return input == null || slot < 0 ? input : input.select(slot);
    }

    public boolean observing(long now) {
        return hit.pending() || hit.result() == AtomResult.UNCONFIRMED && now - pressed < ItemAttack.PATIENCE;
    }

    public boolean opened(Snapshot.EnemyView t) {
        var result = hit.result();
        if (result == null || t.id != hit.targetId()) return false;
        if (result.done()) return true;
        return result.kind() == AtomResult.Kind.UNCONFIRMED && t.visible && t.dist > before
                && (t.hurtTime > hurt || t.reachDist > t.maxReach());
    }
}
