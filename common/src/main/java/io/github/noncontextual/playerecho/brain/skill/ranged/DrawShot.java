package io.github.noncontextual.playerecho.brain.skill.ranged;

import io.github.noncontextual.playerecho.brain.control.ArrowRisk;
import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.mace.OpenRisk;
import io.github.noncontextual.playerecho.brain.skill.style.FightStyle;

/** COMPOSE1227 */
abstract class DrawShot extends ProjectileUse implements FightStyle.Impact {
    @Override public final void registerActions(SkillContext c) {
        FightStyle.Impact.super.registerActions(c);
        super.registerActions(c);
    }

    /** 暴露风险折扣（hotbar_lru_1207 §8 的 keep）：站着等 release tick 出手 */
    static double openKeep(SkillContext c, double release) {
        return Math.max(0, 1 - OpenRisk.risk(c.snap, release, 0) * OpenRisk.aversion(c.habit));
    }

    static boolean clear(Snapshot s, Vec3 muzzle, double range, double speed) {
        Snapshot.BowView sight = s.bowSight.apply(range);
        if (!sight.known()) return false;
        if (sight.allies().isEmpty()) return true;
        Vec3 movement = sight.launchMovement() == null ? s.self.vel : sight.launchMovement();
        Vec3 velocity = Ballistics.direction(s.self.yaw, s.self.pitch).scale(speed)
                .add(new Vec3(movement.x(), s.self.onGround ? 0 : movement.y(), movement.z()));
        var box = sight.target();
        var t = s.target();
        double dx = (box == null ? t.pos.x() : (box.minX() + box.maxX()) * .5) - muzzle.x();
        double dz = (box == null ? t.pos.z() : (box.minZ() + box.maxZ()) * .5) - muzzle.z();
        double limit = Math.hypot(dx, dz);
        return !ArrowRisk.blocked(muzzle, velocity, limit > 0 ? Math.min(range, limit) : range, box, sight.allies());
    }
}
