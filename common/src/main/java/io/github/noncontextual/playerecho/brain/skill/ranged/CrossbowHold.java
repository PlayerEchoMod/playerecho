package io.github.noncontextual.playerecho.brain.skill.ranged;

import io.github.noncontextual.playerecho.brain.control.VolleyRisk;
import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.skill.style.StyleDecl;
import io.github.noncontextual.playerecho.brain.skill.style.AttackUtility;
import io.github.noncontextual.playerecho.brain.skill.style.WeaponTrace.Projectile;
import io.github.noncontextual.playerecho.brain.skill.*;

/** COMPOSE1227 */
public final class CrossbowHold extends ProjectileUse {
    @FunctionalInterface
    public interface Admission {
        boolean allow(Snapshot s, Snapshot.Bolt bolt, double flight, Intent input);
    }

    private final Admission admission;

    public CrossbowHold() { this(null); }
    public CrossbowHold(Admission admission) { this.admission = admission; }

    @Override int slots(Snapshot s) {
        int slots = admission != null && s.host.volleyReady ? s.inv.armedSlots : 0;
        if (s.host.shots == null || !super.blocked(s)) return slots;
        for (int mask = slots; mask != 0; mask &= mask - 1) {
            int slot = Integer.numberOfTrailingZeros(mask);
            if (ShieldFront.opening(s, s.target(), s.inv.bolts[slot].profile()) > 1) slots &= ~(1 << slot);
        }
        return slots;
    }

    @Override boolean blocked(Snapshot s) {
        return s.host.shots == null && super.blocked(s);
    }

    @Override boolean freeOnRelease() { return true; }

    @Override public int tier(HabitView h) { return StyleDecl.CROSSBOW.tier(h); }
    @Override public double preference(HabitView h) { return StyleDecl.CROSSBOW.preference(h); }

    @Override boolean available(SkillContext c) {
        return !c.self().usingItem && c.self().cooldownTicks(ItemIds.CROSSBOW) == 0
                && c.target().clearTicks <= 0;
    }

    @Override AttackUtility.Shot estimate(SkillContext c, int slot) {
        return AttackUtility.loaded(c.snap, c.snap.inv.bolts[slot]);
    }

    @Override double cost(Snapshot s, int slot) {
        return s.inv.bolts[slot].rocket() ? ItemValue.consumeCost(ItemIds.ROCKET, 1 + s.inv.count(ItemIds.STAR_ROCKET))
                : ItemValue.consumeCost("ARROW", 1 + s.inv.arrows);
    }

    @Override public String id() { return "crossbowHold"; }
    @Override public boolean ready(SkillContext c) { return true; }
    @Override public SkillRun start(SkillContext c) { throw new UnsupportedOperationException("mounted"); }
    @Override
    public Status tick(SkillRun r, SkillContext c, IntentSink out) {
        if (holding(c)) out.submit(UseAtom.hold(r));
        else if (chosen(c) && handsFeasible(c)) {
            var s = c.snap;
            var bolt = chosenSlot < 0 ? null : s.inv.bolts[chosenSlot];
            if (bolt == null || !bolt.damaging() || (slots(s) & (1 << chosenSlot)) == 0) return Status.RUNNING;
            double flight = impact(s, 0, bolt.rocket() ? Projectile.ROCKET : Projectile.BOLT);
            if (Double.isFinite(flight) && (!bolt.rocket() || flight <= VolleyRisk.lifeMax(bolt.flight()))) {
                Intent it = UseAtom.click(r).select(chosenSlot).put(Channel.MOUSE_L, Button.RELEASE);
                if (admission.allow(s, bolt, flight, it)) out.submit(it);
            }
        }
        return Status.RUNNING;
    }

    @Override public boolean drafts() { return true; }

    @Override public Draft draft(SkillRun r, SkillContext c) {
        boolean holding = holding(c);
        Intent intent = holding ? UseAtom.hold(r) : null;
        return out -> {
            if (chosen(c) || holding(c) != holding) return false;
            if (intent != null) out.submit(intent);
            return true;
        };
    }

    private static boolean holding(SkillContext c) {
        return c.self().usingItem && ItemIds.CROSSBOW.equals(c.self().activeItem);
    }
}
