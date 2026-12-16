package io.github.noncontextual.playerecho.brain.control.nav;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class WorksiteRouteTest {
    private static PathSearch search(boolean blocks, boolean avoid) {
        var terrain = new PathSearchTest.Grid().box(2,-8,-100,6,-1,100,Cell.OPEN).box(2,-1,0,6,-1,0,Cell.SOLID);
        var grid = new BlockGrid() {
            public int cell(int x,int y,int z) { return terrain.cell(x,y,z); }
            public int breakTicks(int x,int y,int z) { return NO_BREAK; }
            public boolean hasBlocks() { return blocks; }
            public int blocks() { return blocks ? 64 : 0; }
            public boolean reserved(int x,int z) { return avoid && Math.abs(x-4)<=2 && Math.abs(z)<=2; }
        };
        var s = new PathSearch(grid,PathSearchTest.P,0,0,0,new PathSearch.Goal(8,0,0,0),blocks);
        while (s.status() == PathSearch.Status.RUNNING) s.step(200);
        return s;
    }

    @Test
    void crowdedExistingBridgeCanBeBypassedWithARealBuildPlanBesideIt() {
        var s = search(true,true);
        assertEquals(PathSearch.Status.FOUND,s.status());
        assertTrue(s.path().steps().stream().noneMatch(p -> Math.abs(p.x()-4)<=2 && Math.abs(p.z())<=2));
        assertTrue(s.path().steps().stream().anyMatch(p -> p.kind()==Moves.Kind.BRIDGE && Math.abs(p.z())>=3));
        assertTrue(s.used()<=64);
    }

    @Test
    void noMaterialsCannotInventAnAlternativeAndClearingTheWorksiteRestoresTheOldBridge() {
        assertNotEquals(PathSearch.Status.FOUND,search(false,true).status());
        var normal = search(false,false);
        assertEquals(PathSearch.Status.FOUND,normal.status());
        assertTrue(normal.path().steps().stream().allMatch(p -> Moves.placed(p.kind(),p.edits())==0));
    }
}
