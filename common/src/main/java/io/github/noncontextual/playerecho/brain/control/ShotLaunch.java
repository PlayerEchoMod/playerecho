package io.github.noncontextual.playerecho.brain.control;

import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.core.Snapshot.Flight;

// BOWUSE2
public record ShotLaunch(Vec3 muzzle, Vec3 launch, double speed, boolean rocket) {
    public static ShotLaunch of(Snapshot s, ArrowProfile weapon, boolean rocket) {
        var muzzle = s.self.eye.sub(new Vec3(0, rocket ? VolleyRisk.EYE_DROP : Ballistics.ARROW_EYE_DROP, 0));
        return new ShotLaunch(muzzle, weapon.crossbow() ? Vec3.ZERO : s.bowLaunchMovement,
                rocket ? VolleyRisk.SPEED : weapon.speed(), rocket);
    }

    public static Flight initial(Snapshot s, Snapshot.EnemyView foe, double wait, ArrowProfile weapon, boolean rocket) {
        if (weapon == null || foe == null || !foe.visible) return null;
        return of(s, weapon, rocket).initial(foe.pos, foe.lead(), foe.viewDelay + wait, foe.height());
    }

    public Flight initial(Vec3 feet, Vec3 velocity, double wait, double height) {
        Vec3 centre = feet.add(new Vec3(0, height / 2, 0)).add(velocity.scale(wait));
        Vec3 gap = centre.sub(muzzle), v = velocity.sub(launch);
        var a = rocket ? Ballistics.straightAim(gap.x(), gap.y(), gap.z(), v.x(), v.z(), 0, speed)
                : Ballistics.arrowAim(gap.x(), gap.y(), gap.z(), v.x(), v.y(), v.z(), 0, speed);
        if (a == null) return null;
        double half = Ballistics.BODY_HALF_WIDTH + Thrown.margin((int) Math.ceil(a[2]));
        double chance = Thrown.inside(half, 0, Thrown.SPREAD * speed * a[2]);
        return new Flight(a[0], a[1], a[2], chance, centre.add(velocity.scale(a[2])));
    }
}
