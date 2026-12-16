package io.github.noncontextual.playerecho.brain.mech;

import org.junit.jupiter.api.Test;
import java.util.Random;
import net.minecraft.world.phys.AABB;

import static org.junit.jupiter.api.Assertions.*;

class CollisionGeometryTest {
    private static void same(AABB shape,int x,int y,int z,AABB body) {
        assertEquals(shape.move(x,y,z).intersects(body),CollisionGeometry.translatedIntersects(shape,x,y,z,body));
    }
    @Test void slabTrapdoorFenceAndLadderBoundsKeepExactContactSemantics() {
        AABB[] shapes={new AABB(0,0,0,1,.5,1),new AABB(0,0,0,.1875,1,1),
                new AABB(-.125,0,.375,1.125,1.5,.625),new AABB(0,0,.875,1,1,1),new AABB(.5,.5,.5,.5,.5,.5)};
        for(int origin:new int[]{-30_000_000,-17,-1,0,15,30_000_000})for(var shape:shapes){
            var moved=shape.move(origin,-64,origin);
            same(shape,origin,-64,origin,new AABB(moved.maxX,moved.minY,moved.minZ,moved.maxX+.6,moved.maxY+1.8,moved.maxZ));
            same(shape,origin,-64,origin,new AABB(moved.minX-.6,moved.minY,moved.minZ,moved.minX,moved.maxY+1.8,moved.maxZ));
            same(shape,origin,-64,origin,new AABB(moved.minX,moved.maxY,moved.minZ,moved.maxX,moved.maxY+1.8,moved.maxZ));
            same(shape,origin,-64,origin,new AABB(moved.minX,moved.minY-1.8,moved.minZ,moved.maxX,moved.minY,moved.maxZ));
            same(shape,origin,-64,origin,new AABB(moved.minX,moved.minY,moved.maxZ,moved.maxX,moved.maxY+1.8,moved.maxZ+.6));
            same(shape,origin,-64,origin,new AABB(moved.minX,moved.minY,moved.minZ-.6,moved.maxX,moved.maxY+1.8,moved.minZ));
            same(shape,origin,-64,origin,new AABB(moved.maxX-1e-5,moved.minY,moved.minZ,moved.maxX+.6,moved.maxY+1.8,moved.maxZ));
        }
    }
    @Test void translatedBoundsMatchBoxOffsetForDeterministicRandomGeometry() {
        var random=new Random(110303);
        for(int i=0;i<4000;i++){
            int x=random.nextInt(60_000_001)-30_000_000,y=random.nextInt(400)-64,z=random.nextInt(60_000_001)-30_000_000;
            double a=random.nextDouble()*2-.5,b=random.nextDouble()*2-.5,c=random.nextDouble()*2-.5;
            var shape=new AABB(a,b,c,a+random.nextDouble()*2,b+random.nextDouble()*2,c+random.nextDouble()*2);
            double dx=x+random.nextDouble()*3-1,dy=y+random.nextDouble()*3-1,dz=z+random.nextDouble()*3-1;
            same(shape,x,y,z,new AABB(dx,dy,dz,dx+.6,dy+1.8,dz+.6));
        }
    }
    @Test void fullCubeShortcutMatchesTheTranslatedUnitBoxIncludingTouchingFaces() {
        var cube=new AABB(0,0,0,1,1,1);
        for(int x:new int[]{-30_000_000,-1,0,30_000_000})for(double dx:new double[]{-.6,0,.4,1,1.00001}){
            var body=new AABB(x+dx,1e-5,0.2,x+dx+.6,1.8,.8);
            assertEquals(cube.move(x,0,0).intersects(body),CollisionGeometry.fullCubeIntersects(x,0,0,body));
        }
    }
    @Test void supportHeightKeepsOriginalFullCubeAndPartialBlockThresholds() {
        for(int feet:new int[]{-64,-1,0,319})for(int dy:new int[]{-1,0})
            for(double shapeTop:new double[]{.125,.25,.5,.9375,1,1.5,1-1e-6,1-1e-6-1e-9}){
                double h=feet+dy+shapeTop,expected=feet;
                if(h>=feet&&h<feet+1.0-1e-6)expected=Math.max(expected,h);
                assertEquals(expected,CollisionGeometry.supportTop(feet,feet,feet+dy,shapeTop),0);
            }
        assertEquals(.5,CollisionGeometry.supportTop(.5,0,0,.25),0,"later lower shapes must not erase earlier support");
    }
}
