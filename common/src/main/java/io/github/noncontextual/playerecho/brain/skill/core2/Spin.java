package io.github.noncontextual.playerecho.brain.skill.core2;

import io.github.noncontextual.playerecho.brain.core.*;

/** TridentItem.releaseUsing, LivingEntity.checkAutoSpinAttack and Player.getWeaponItem. */
final class Spin {
    static final int TICKS = 20;
    static final double WIDTH = 2 * Ballistics.BODY_HALF_WIDTH;

    static Vec3 start(Vec3 feet, boolean ground) {
        return ground ? feet.add(new Vec3(0, Ballistics.RIPTIDE_GROUND_LIFT, 0)) : feet;
    }

    static Vec3 push(Vec3 velocity, Vec3 look, double strength) {
        return velocity.add(look.scale(strength));
    }

    static Vec3 rebound(Vec3 velocity) {
        return velocity.scale(-0.2);
    }

    // The game uses the union box, not a ray. Return horizontal clearance
    // before expanding by both half widths. The spinning pose is a cube.
    static double miss(Vec3 a, Vec3 b, Vec3 feet, double height) {
        if (Math.min(a.y(), b.y()) >= feet.y() + height || Math.max(a.y(), b.y()) + WIDTH <= feet.y())
            return Double.POSITIVE_INFINITY;
        double dx = Math.max(a.x(), b.x()) - feet.x();
        double dz = Math.max(a.z(), b.z()) - feet.z();
        return Math.max(0, Math.max(Math.max(-dx, -dz),
                Math.max(Math.min(a.x(), b.x()) - feet.x(), Math.min(a.z(), b.z()) - feet.z())));
    }

    // Auto contact and manual LEFT both use the saved stack, even after a switch.
    static double raw(double charge, double enchant, boolean critical) {
        double base = 8 * (0.2 + 0.8 * charge * charge);
        return base * (critical && charge > 0.9 ? 1.5 : 1) + enchant * charge;
    }

    static double fall(double prior, double dy, boolean water) {
        return water || dy > 0 ? 0 : prior - dy;
    }
}
