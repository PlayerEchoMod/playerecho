package io.github.noncontextual.playerecho.brain.core;

import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class DragonStrikeViewTest {
    final DragonStrikeView view = new DragonStrikeView(7, "dragon", "world", "life", 100, 100, List.of(new DragonStrikeView.Part("body",-2,20,-2,2,24,2)));

    @Test void perchedSelectionExcludesBodyAndWingsEvenWhenTheyAreCloser(){
        var wing=new DragonStrikeView.Part("wing",-1,0,-1,1,2,1);
        var body=new DragonStrikeView.Part("body",2,0,-1,4,2,1);
        var head=new DragonStrikeView.Part("head",6,0,-1,8,2,1);
        var parts=List.of(wing,body,head);
        assertSame(body,DragonStrikeView.nearest(parts,Vec3.ZERO,false));
        assertSame(head,DragonStrikeView.nearest(parts,Vec3.ZERO,true));
        assertEquals(new Vec3(7,0,0),head.feet());assertEquals(new Vec3(7,1,0),head.center());
    }
    @Test void retainedGeometryIsBoundToObservedTargetWorldAndLife() {
        assertTrue(view.belongs("dragon", "world", "life"));
        assertFalse(view.belongs("other", "world", "life"));
        assertFalse(view.belongs("dragon", new Object(), "life"));
        assertFalse(view.belongs("dragon", "world", "respawn"));
    }
    @Test void longAcceptedFallAndShortOcclusionRetainOriginalGeometry() {
        assertTrue(view.crossing(7, 100, 40, new Vec3(0, 120, 0), -.8));
        assertTrue(view.crossing(7, 103, 40, new Vec3(4.5, 30, 0), -.8));
    }
    @Test void offLinePassedRisingWrongTargetAndExpiredObservationCannotDenyRescue() {
        assertFalse(view.crossing(7, 100, 40, new Vec3(4.501, 30, 0), -.8));
        assertFalse(view.crossing(7, 100, 40, new Vec3(0, 20, 0), -.8));
        assertFalse(view.crossing(7, 100, 40, new Vec3(0, 30, 0), .1));
        assertFalse(view.crossing(8, 100, 40, new Vec3(0, 30, 0), -.8));
        assertFalse(view.crossing(7, 141, 40, new Vec3(0, 30, 0), -.8));
        assertFalse(view.crossing(7, 99, 40, new Vec3(0, 30, 0), -.8));
    }
}
