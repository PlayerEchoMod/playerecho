package io.github.noncontextual.playerecho.brain.core;

import java.util.List;

/** Immutable geometry from the selected, body-visible dragon; no world access. */
public record DragonStrikeView(int target, Object identity, Object context, Object life, long observedAt, long frame, List<Part> parts) {
    public DragonStrikeView { parts = List.copyOf(parts); }
    public record Part(String name, double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
        public Vec3 feet(){return new Vec3((minX+maxX)/2,minY,(minZ+maxZ)/2);}
        public Vec3 center(){return new Vec3((minX+maxX)/2,(minY+maxY)/2,(minZ+maxZ)/2);}
    }

    public static Part nearest(List<Part> parts,Vec3 eye,boolean perched){
        Part best=null;double distance=Double.POSITIVE_INFINITY;
        for(var part:parts){
            if(!part.name.equals("head")&&!part.name.equals("neck")&&(perched||!part.name.equals("body")))continue;
            var delta=part.center().sub(eye);
            double d=delta.x()*delta.x()+delta.y()*delta.y()+delta.z()*delta.z();
            if(d<distance){best=part;distance=d;}
        }
        return best;
    }

    public boolean belongs(Object targetIdentity, Object world, Object incarnation) {
        return java.util.Objects.equals(identity, targetIdentity) && context == world && java.util.Objects.equals(life, incarnation);
    }

    public boolean crossing(int selected, long now, int unseenLimit, Vec3 feet, double vy) {
        if (target != selected || now < observedAt || now - observedAt > unseenLimit || !(vy < 0)) return false;
        for (var b : parts) {
            double dx = Math.max(0, Math.max(b.minX - feet.x(), feet.x() - b.maxX));
            double dz = Math.max(0, Math.max(b.minZ - feet.z(), feet.z() - b.maxZ));
            if (Math.hypot(dx, dz) <= 2.5 && feet.y() > b.minY) return true;
        }
        return false;
    }
}
