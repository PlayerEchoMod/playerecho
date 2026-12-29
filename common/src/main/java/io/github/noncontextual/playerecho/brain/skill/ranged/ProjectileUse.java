package io.github.noncontextual.playerecho.brain.skill.ranged;

import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.skill.Skill;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.style.*;
import io.github.noncontextual.playerecho.brain.skill.style.WeaponTrace.Projectile;

import java.util.Set;

/** COMPOSE1227 */
abstract class ProjectileUse implements Skill.HandOffer {
    private final WeaponTrace trace = new WeaponTrace();
    private long projected = Long.MIN_VALUE;
    private int draw, target;
    private final double[] arrivals = new double[Projectile.COUNT];
    private int predicted;
    protected int chosenSlot = -1;

    abstract int slots(Snapshot s);
    abstract boolean available(SkillContext c);
    abstract AttackUtility.Shot estimate(SkillContext c, int slot);
    abstract double cost(Snapshot s, int slot);
    boolean freeOnRelease() { return false; }

    boolean blocked(Snapshot s) {
        var t = s.target();
        return t != null && (t.raising || t.blocking) && ShieldFront.inFront(t, s.self.pos);
    }

    @Override public final Set<Resource> requested(Set<Resource> declared, Snapshot s) {
        return s != null && s.steeringOnly ? FightStyle.Hand.HAND : declared;
    }
    @Override public final Set<Resource> held(Set<Resource> declared, Snapshot s) {
        return requested(declared, s);
    }
    @Override public final boolean handsFeasible(SkillContext c) {
        var s = c.snap;
        var t = c.target();
        return s.steeringOnly && !s.ceasefire && !s.combatDefendOnly && !s.self.vehicle && !s.mainHeld()
                && s.handsFree() && slots(s) != 0 && t != null && t.visible && !t.allyInCrosshair
                && !blocked(s)
                && preference(c.habit) > 0 && available(c);
    }
    @Override public void registerActions(SkillContext c) {
        Composition.addTimed(c, this, Composition.HEALTH | Composition.EQUIPMENT, s -> s.steeringOnly && slots(s) != 0, (ctx, w) -> {
            var s = ctx.snap;
            int start = (int) Math.ceil(w.time());
            for (int mask = slots(s); mask != 0; mask &= mask - 1) {
                int slot = Integer.numberOfTrailingZeros(mask);
                var shot = estimate(ctx, slot);
                if (shot.keep() <= 0) continue;
                // CROSSING1228：先推进双方到真正出手的那一拍。弹体寿命只算离手以后。
                double at = impact(s, start + (int) Math.ceil(shot.release()), shot.projectile()) - start;
                if (!Double.isFinite(at)) continue;
                w.option(slot);
                w.projectile(shot.effect(s, at, cost(s, slot)), freeOnRelease());
            }
        }, slot -> chosenSlot = slot);
    }

    final double impact(Snapshot s, int remaining, Projectile projectile) {
        int id = s.target() == null ? -1 : s.target().id;
        if (s.tick != projected || target != id || draw != remaining) {
            projected = s.tick;
            target = id;
            draw = remaining;
            predicted = 0;
        }
        int i = projectile.ordinal();
        if ((predicted & (1 << i)) == 0) {
            arrivals[i] = blocked(s) ? Double.POSITIVE_INFINITY : trace.impact(s, remaining, projectile);
            predicted |= 1 << i;
        }
        return arrivals[i];
    }

    final boolean aligned(Snapshot s, int remaining, Projectile projectile) {
        return Double.isFinite(impact(s, remaining, projectile));
    }
}
