package io.github.noncontextual.playerecho.brain.skill.mobility;

import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;

/** Necessary steering admission only. Neither an inward velocity nor a height-plane forecast certifies support. */
final class VoidApproach {
    record Admission(boolean descend, double closing, double radialTicks) {}
    private VoidApproach() {}

    static boolean early(Snapshot s, Vec3 goal, int turnTicks) {
        double rise=s.self.vel.y(),remaining=goal.y()+.5-s.self.pos.y();
        return s.self.fireworkBoostLeft>0&&Double.isFinite(rise+remaining)&&rise>1e-6&&remaining>=0
                &&remaining/rise<=Math.max(1,turnTicks);
    }

    static Admission admit(Snapshot s, Vec3 goal, int turnTicks) {
        double dx=goal.x()-s.self.pos.x(),dz=goal.z()-s.self.pos.z(),distance=Math.hypot(dx,dz);
        double dot=dx*s.self.vel.x()+dz*s.self.vel.z();
        if(!Double.isFinite(distance+dot)||distance<=1e-6||dot<=0)return new Admission(false,0,0);
        double closing=dot/distance,radialTicks=distance/closing;
        // Horizontal near-rest/vertical flight has no demonstrated inward capture motion.
        boolean inward=Double.isFinite(closing)&&closing>1e-6;
        return new Admission(s.self.pos.y()>goal.y()+.5&&inward&&radialTicks>=Math.max(1,turnTicks),closing,radialTicks);
    }
}
