package io.github.noncontextual.playerecho.brain.mech;

import net.minecraft.world.phys.AABB;

/** Allocation-free equivalents of translated shape-box intersection and support-height bounds. */
final class CollisionGeometry {
    private CollisionGeometry() {}

    static boolean translatedIntersects(AABB box,int x,int y,int z,AABB body) {
        return box.minX+x<body.maxX && box.maxX+x>body.minX
                &&box.minY+y<body.maxY && box.maxY+y>body.minY
                &&box.minZ+z<body.maxZ && box.maxZ+z>body.minZ;
    }
    static boolean fullCubeIntersects(int x,int y,int z,AABB body) {
        return x<body.maxX && x+1.0>body.minX && y<body.maxY && y+1.0>body.minY
                &&z<body.maxZ && z+1.0>body.minZ;
    }
    static double supportTop(double current,int feetY,int blockY,double maxY) {
        double h=blockY+maxY;
        return h>=feetY&&h<feetY+1.0-1e-6?Math.max(current,h):current;
    }
}
