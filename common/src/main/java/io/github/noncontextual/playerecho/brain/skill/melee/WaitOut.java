package io.github.noncontextual.playerecho.brain.skill.melee;

import io.github.noncontextual.playerecho.brain.core.CommandParams;
import io.github.noncontextual.playerecho.brain.core.CommandMode;
import io.github.noncontextual.playerecho.brain.core.Need;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.data.HabitView;

/** One optional pause per observed sword/axe swing. Only the normal melee approach can request it. */
final class WaitOut {
    private final Rng rng;
    private long observed = Long.MIN_VALUE, swing = Long.MIN_VALUE, tried = Long.MIN_VALUE;
    private long until, granted = Long.MIN_VALUE;
    private int target = -1;
    private String style;
    private CommandParams order;

    WaitOut(Rng rng) {
        this.rng = rng;
    }

    long tick() { return granted; }

    void release() { granted = Long.MIN_VALUE; until = 0; }

    void observe(Snapshot s, String meleeStyle) {
        var t = s.target();
        int id = t == null ? -1 : t.id;
        boolean sameContext = id == target && meleeStyle.equals(style) && sameOrder(s.command);
        if (observed == s.tick && sameContext) return;
        boolean same = observed == s.tick - 1 && sameContext;
        if (!same) {
            release();
            swing = Long.MIN_VALUE;
        }
        target = id;
        style = meleeStyle;
        order = s.command;
        observed = s.tick;
        if (same && s.report.swung && id >= 0 && meleeWeapon(s)) swing = s.tick - s.self.sinceSwing;
    }

    private boolean sameOrder(CommandParams next) {
        // A FOLLOW anchor tracks its moving leader.
        return next != null && order != null && next.mode() == CommandMode.FOLLOW && order.mode() == next.mode()
                ? next.radius() == order.radius() && java.util.Objects.equals(next.formation(),order.formation())
                    && next.paused() == order.paused() && next.starting() == order.starting()
                : java.util.Objects.equals(next,order);
    }

    private static boolean meleeWeapon(Snapshot s) {
        return "sword".equals(s.self.mainHandClass) || "axe".equals(s.self.mainHandClass);
    }

    boolean choose(Snapshot s, HabitView habits, boolean committed) {
        var t = s.target();
        if (observed != s.tick || swing != s.tick - s.self.sinceSwing || !meleeWeapon(s)
                || habits.num("tier.base", 0) < 3 || committed || s.need != Need.FIGHT
                || t == null || t.id != target || !t.visible || t.inReach || !Double.isFinite(t.reachDist)
                || t.reachDist <= 3 || t.reachDist > 6 || t.gliding || t.large || t.dragon
                || "spear".equals(t.mainHandClass) || "bow".equals(t.mainHandClass) || "crossbow".equals(t.mainHandClass) || "trident".equals(t.mainHandClass)
                || s.mace.airSkillActive || s.web.trapped || s.descend.aheadBlocked || s.lift.wanted
                || !s.self.onGround || s.self.usingItem
                || s.self.gliding || s.self.inWater || s.self.climbing || s.self.vehicle || s.self.hurtTime > 0
                || s.self.hitsInRow >= 2 || s.self.freshHit || s.inv.slotLock > 0 || s.host.chaseCrit
                || s.host.opening || s.host.onFire || s.combatDefendOnly || s.encircle.encircling || s.encircle.flanking
                || (s.command != null && (s.command.starting() || s.command.paused()))) {
            release();
            return false;
        }
        double dx = t.pos.x() - s.self.pos.x(), dz = t.pos.z() - s.self.pos.z();
        double separation = Math.hypot(dx,dz);
        if (separation < .01 || s.crowd.moving()) { release(); return false; }
        double closing = ((s.self.vel.x()-t.estVel.x())*dx + (s.self.vel.z()-t.estVel.z())*dz) / separation;
        int approach = 1 + (int)Math.ceil(Math.max(0,t.reachDist-habits.required("spacing.hitDistance")) / KeepRange.ADVANCE_SPEED);
        int spare = TechniqueSkill.ticksTo09(s.self) - approach;
        double enemyReach = Snapshot.EnemyView.boxDistance(t.eye,s.self.pos,.3,1.8);
        if (spare <= 0 || Math.min(t.reachDist,enemyReach) - Math.max(0,closing) * (t.viewDelay + 2) <= 3.1) {
            release();
            return false;
        }
        if (tried != swing) {
            tried = swing;
            double chance = habits.required("waitOut.use");
            if (!(chance > 0) || chance < 1 && rng.nextDouble() >= chance) { release(); return false; }
            until = s.tick + Math.min(4,spare);
        } else if (granted != s.tick && granted != s.tick - 1) {
            return false;
        }
        if (s.tick >= until) { release(); return false; }
        granted = s.tick;
        return true;
    }
}
