package io.github.noncontextual.playerecho.brain.skill.style;

import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.skill.*;

/** COMPOSE1227 */
public final class KineticUse extends Composition.WeaponAction {
    private final java.util.function.Predicate<Skill> continuing = k -> k == this;
    private final java.util.Map<Integer, Long> touched = new java.util.HashMap<>();
    private long started = Long.MIN_VALUE, sent = Long.MIN_VALUE, retryAt;
    private int contact;
    private double timingError, harm, control;

    @Override public String id() { return "kineticUse"; }
    @Override public int tier(HabitView h) { return Proficiency.tier(h, "spearStab"); }

    @Override public SkillRun start(SkillContext c) {
        return new SkillRun(this, Purpose.ATTACK, Band.MAIN, c.regOrder, c.snap.tick, c.snap.situation);
    }

    public static int leadTicks(HabitView h, int tier, int delay, double jitter) {
        double ticks = h.required("elytraSpear.holdEta") + (tier <= 1 ? 3 * jitter : 0);
        return (int) Math.round(Math.max(tier <= 1 ? 4 : delay + 2, Math.min(30, ticks)));
    }

    private boolean holding(Snapshot s) {
        return started != Long.MIN_VALUE && weapon != null && s.tick - sent <= AtomResult.REPORT_TICKS
                && ItemUse.active(s, weapon.slot(), s.inv.hotbarItems[weapon.slot()]);
    }

    @Override public boolean holdsSelection(SkillContext c) {
        var s = c.snap;
        return holding(s) && available(s, weapon) && Composition.partner(c, continuing) == this;
    }

    @Override public boolean ready(SkillContext c) {
        var s = c.snap;
        if (s.mace.weapons.isEmpty() || s.ceasefire || s.combatDefendOnly || s.mainHeld()
                || !s.handsFree() || s.tick < retryAt || s.self.usingItem && !holding(s)) return false;
        if (started != Long.MIN_VALUE) {
            if (!holding(s) && s.tick - started >= AtomResult.REPORT_TICKS) return false;
            var k = weapon.kinetic();
            if (s.tick - started > k.delay() + k.duration() + AtomResult.REPORT_TICKS) return false;
        }
        var t = s.target();
        return t != null && t.visible || !s.threats.isEmpty();
    }

    @Override protected boolean accepts(WeaponProfile p) { return p.kinetic() != null; }

    @Override protected double approach(SkillContext c, WeaponProfile p, FlightPass pass) {
        var k = p.kinetic();
        if (c.snap.tick < retryAt) return 0;
        // PASSGUARD1228
        double at = pass.touch(p, k.delay());
        while (Double.isFinite(at)) {
            double raw = k.harm((int) at, pass.speed(), pass.closing());
            if (raw <= 0) break;
            double value = pass.worth(c.snap, raw, at);
            if (value > 0) return value;
            at = pass.touch(p, at + Math.max(1, k.contactCooldown()));
        }
        return 0;
    }

    @Override protected double followUp(SkillContext c, WeaponProfile p, Footing.Scene scene) {
        var k = p.kinetic();
        if (k == null || k.damage() == null) return 0;
        return AttackUtility.strikeAfter(c.snap, scene, scene.busy() + k.delay(), p.minReach() - p.margin(),
                p.maxReach() + p.margin(), 0, k.contactCooldown(), k);
    }

    @Override protected void project(SkillContext c, Composition.Window w, WeaponProfile p) {
        if (p.kinetic() == null || started != Long.MIN_VALUE && !p.equals(weapon)) return;
        if (!forecast(c, p, holding(c.snap) ? c.self().useTicks : 0)) return;
        w.strike(new ActionEffect(contact + 1, contact, 0, -harm, 0, 0), control, null, 0);
    }

    @Override protected double intercept(SkillContext c, Snapshot.ThreatView foe, Vec3 look, WeaponProfile p) {
        var k = p.kinetic();
        if (k == null) return 0;
        contact = 0;
        harm = control = 0;
        predict(c.snap, p, look, 0, Math.min(DiveForecast.HORIZON, k.delay() + k.duration()), null, foe);
        return harm * NeedValue.H / (NeedValue.H + contact);
    }

    private boolean forecast(SkillContext c, WeaponProfile p, int used) {
        var s = c.snap;
        var k = p.kinetic();
        int lead = leadTicks(c.habit, tier(c.habit), k.delay(), timingError);
        int until = Math.min(Math.min(Math.max(k.delay() - used, lead), DiveForecast.HORIZON), k.delay() + k.duration() - used);
        contact = 0;
        harm = control = 0;
        if (until < 0) return false;
        var look = Ballistics.direction(s.self.yaw, s.self.pitch);
        var t = s.target();
        if (t != null && t.visible) predict(s, p, look, used, until, t, null);
        for (int i = 0; i < s.threats.size(); i++) {
            var v = s.threats.get(i);
            if (!v.visible || t != null && t.visible && v.id == t.id) continue;
            predict(s, p, look, used, until, null, v);
        }
        return contact > 0;
    }

    private void predict(Snapshot s, WeaponProfile p, Vec3 look, int used, int until,
                         Snapshot.EnemyView t, Snapshot.ThreatView v) {
        var k = p.kinetic();
        int id = t == null ? v.id : t.id;
        boolean riding = t == null ? v.riding : t.riding;
        if (!trace.begin(s, look, t, v)) return;
        int first = Math.max(0, k.delay() - used);
        Long last = used > 0 && !touched.isEmpty() ? touched.get(id) : null;
        if (last != null) first = Math.max(first, (int) (last + k.contactCooldown() - s.tick));
        for (int i = 0; i <= until; i++) {
            if (i >= first) {
                double at = trace.contactDistance(p, i);
                if (Double.isFinite(at) && (i > 0 || used == 0 || (t == null ? at < s.mace.weaponWall : s.mace.spearCrosshair))) {
                    double forward = trace.forward();
                    first = i + k.contactCooldown();
                    if (i == 0 && used > 0) touched.put(id, s.tick);
                    double closing = Math.max(0, forward + trace.approaching());
                    int elapsed = i + used - k.delay();
                    boolean push = k.knockback() != null && k.knockback().meets(elapsed, forward, closing);
                    boolean dismount = riding && k.dismount() != null && k.dismount().meets(elapsed, forward, closing);
                    double raw = k.harm(i + used, forward, closing);
                    boolean guarded = t != null && (i < t.hurtTime || trace.guarded(s, t, i));
                    double damage = raw <= 0 || guarded ? 0 : t == null ? v.meleeTaken(raw) : t.meleeTaken(raw, 0);
                    double avoid = 0;
                    if (t != null && !NeedValue.ranged(t) && (push || dismount)) {
                        double gap = push ? (0.4 + 0.5 * p.knockback()) * look.horizontalLength() : 0;
                        if (dismount) gap += Math.max(0, trace.approaching() - NeedValue.CLOSE_SPEED);
                        if (!t.webFeet && !t.webHead)
                            avoid = NeedValue.contactRate(s, t) * Math.min(NeedValue.H - i, Math.min(t.pushWall, gap) / NeedValue.CLOSE_SPEED);
                    }
                    if (damage + avoid > harm + control) {
                        contact = Math.max(1, i);
                        harm = damage;
                        control = avoid;
                    }
                    if (damage + avoid > 0) return;
                }
            }
            if (i < until && !trace.advance(i)) return;
        }
    }

    @Override public Status tick(SkillRun r, SkillContext c, IntentSink out) {
        var s = c.snap;
        if (chosen(c) && ready(c) && available(s, weapon)) {
            if (started == Long.MIN_VALUE) {
                started = s.tick;
                timingError = tier(c.habit) <= 1 ? c.rng.nextGaussian() : 0;
            }
            sent = s.tick;
            out.submit(UseAtom.hold(r).select(weapon.slot()).put(Channel.MOUSE_L, Button.RELEASE).subPriority(1));
        } else if (started != Long.MIN_VALUE) {
            boolean active = holding(s);
            if (active) out.submit(UseAtom.release(r));
            reset(s.tick, active);
        }
        return Status.RUNNING;
    }

    private void reset(long now, boolean active) {
        retryAt = now + (active ? 1 : AtomResult.REPORT_TICKS);
        started = sent = Long.MIN_VALUE;
        timingError = 0;
        touched.clear();
    }

    @Override public void denied(SkillRun r, Intent it) {
        if (started != Long.MIN_VALUE) reset(sent, false);
    }

    @Override public void suspend(SkillRun r, SkillContext c) {
        if (started != Long.MIN_VALUE) reset(c.snap.tick, holding(c.snap));
    }
}
