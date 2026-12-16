package io.github.noncontextual.playerecho.brain.control.nav;

import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class RoadPlannerTest {
    static final class Grid implements RoadPlanner.Grid {
        final Set<String> blocks=new HashSet<>(),people=new HashSet<>();
        String key(int x,int y,int z){return x+","+y+","+z;}
        void block(int x,int y,int z){blocks.add(key(x,y,z));}
        void road(int x0,int x1,int z){for(int x=x0;x<=x1;x++)block(x,0,z);}
        public boolean floor(int x,int y,int z){return blocks.contains(key(x,y,z));}
        public boolean air(int x,int y,int z){return !floor(x,y,z);}
        public boolean free(int x,int y,int z){return !people.contains(key(x,y,z));}
    }
    @Test void gapConnectsTwoObservedRoadsButDoesNotRepeatAnExistingShortConnection() {
        var g=new Grid();g.road(-4,4,0);g.road(-4,4,2);
        var work=new RoadPlanner.Work(RoadPlanner.Kind.LINK,0,0,1);
        assertTrue(RoadPlanner.valid(g,work,0,1,0));
        g.block(1,0,1);
        assertFalse(RoadPlanner.valid(g,work,0,1,0),"an existing four-step connection needs no parallel patch");
        g.block(0,0,1);assertFalse(RoadPlanner.valid(g,work,0,1,0));
    }
    @Test void wideningMakesAPassingPocketAndStopsAtTwoBlocksWide() {
        var g=new Grid();g.road(-4,4,0);
        assertTrue(RoadPlanner.valid(g,new RoadPlanner.Work(RoadPlanner.Kind.WIDEN,0,0,1),0,1,0));
        g.road(-4,4,1);
        assertTrue(RoadPlanner.candidates(g,0,1,0).stream().noneMatch(w->w.kind()==RoadPlanner.Kind.WIDEN),"two-wide road must not expand forever");
    }
    @Test void roughnessNeedsAnOpenThreeByThreeFloorAndCannotStackOrMakeAdjacentWalls() {
        var g=new Grid();for(int z=-2;z<=3;z++)g.road(-3,3,z);
        var work=new RoadPlanner.Work(RoadPlanner.Kind.ROUGH,0,1,1);
        assertTrue(RoadPlanner.valid(g,work,0,1,0));
        g.block(0,1,1);
        assertTrue(RoadPlanner.candidates(g,0,1,0).stream().noneMatch(w->w.kind()==RoadPlanner.Kind.ROUGH&&Math.abs(w.x())<=1&&Math.abs(w.z()-1)<=1));
        var narrow=new Grid();narrow.road(-3,3,0);
        assertTrue(RoadPlanner.candidates(narrow,0,1,0).stream().noneMatch(w->w.kind()==RoadPlanner.Kind.ROUGH));
    }
    @Test void occupiedPlacementAndLowCeilingAreRejected() {
        var g=new Grid();g.road(-4,4,0);var work=new RoadPlanner.Work(RoadPlanner.Kind.WIDEN,0,0,1);
        g.people.add(g.key(0,1,1));assertFalse(RoadPlanner.valid(g,work,0,1,0));
        g.people.clear();g.block(0,2,1);assertFalse(RoadPlanner.valid(g,work,0,1,0));
    }
    static final class Counted implements RoadPlanner.Grid {
        final Grid grid;
        final List<String> checked=new ArrayList<>();
        int reads;
        Counted(Grid grid){this.grid=grid;}
        public boolean floor(int x,int y,int z){reads++;return grid.floor(x,y,z);}
        public boolean air(int x,int y,int z){reads++;return grid.air(x,y,z);}
        public boolean free(int x,int y,int z){reads++;checked.add(grid.key(x,y,z));return grid.free(x,y,z);}
    }
    @Test void validationChecksOnlyTheRequestedCandidateAndReadsItsCurrentTerrain() {
        var g=new Grid();g.road(-4,4,0);
        var work=new RoadPlanner.Work(RoadPlanner.Kind.WIDEN,0,0,1);
        var one=new Counted(g);assertTrue(RoadPlanner.valid(one,work,0,1,0));
        assertEquals(List.of("0,1,1"),one.checked,"other candidate sites must not be scanned");
        var all=new Counted(g);assertTrue(RoadPlanner.candidates(all,0,1,0).contains(work));
        assertEquals(12,all.checked.size());assertTrue(one.reads<all.reads,"validation must avoid the rest of the grid scan");
        g.people.add(g.key(0,1,1));
        var occupied=new Counted(g);assertFalse(RoadPlanner.valid(occupied,work,0,1,0));
        assertEquals(1,occupied.reads,"fresh occupancy must reject before terrain work");
        g.people.clear();g.block(0,2,1);
        assertFalse(RoadPlanner.valid(new Counted(g),work,0,1,0),"fresh ceiling must invalidate a previously valid worksite");
    }
    @Test void validationPreservesRangeHeightAndLinkPriority() {
        var g=new Grid();g.road(-4,4,0);g.road(-4,4,2);
        assertTrue(RoadPlanner.valid(g,new RoadPlanner.Work(RoadPlanner.Kind.LINK,0,0,1),0,1,0));
        assertFalse(RoadPlanner.valid(g,new RoadPlanner.Work(RoadPlanner.Kind.WIDEN,0,0,1),0,1,0),"link wins even where widening would also fit");
        for(var kind:RoadPlanner.Kind.values()){
            int y=kind==RoadPlanner.Kind.ROUGH?1:0;
            for(var invalid:List.of(new RoadPlanner.Work(kind,0,y,0),new RoadPlanner.Work(kind,0,y,3),
                    new RoadPlanner.Work(kind,2,y,1),new RoadPlanner.Work(kind,0,y+1,1))){
                var counted=new Counted(g);assertFalse(RoadPlanner.valid(counted,invalid,0,1,0));
                assertEquals(0,counted.reads,"out-of-range or wrong-height work must not query terrain");
            }
        }
        for(int x=-3;x<=3;x++)for(int z=-3;z<=3;z++)for(int y=-1;y<=2;y++)for(var kind:RoadPlanner.Kind.values()){
            var work=new RoadPlanner.Work(kind,x,y,z);
            assertEquals(RoadPlanner.candidates(g,0,1,0).contains(work),RoadPlanner.valid(g,work,0,1,0),"validation differs for "+work);
        }
    }
    @Test void connectionUsesTheFourStepDetourLimitAndRechecksChangedHeadroom() {
        var g=new Grid();g.road(-2,2,-1);g.road(-2,2,1);
        var link=new RoadPlanner.Work(RoadPlanner.Kind.LINK,0,0,0);
        g.block(2,0,0);
        assertTrue(RoadPlanner.valid(g,link,0,1,-1),"six steps around the gap is not a short connection");
        g.block(1,0,0);
        assertFalse(RoadPlanner.valid(g,link,0,1,-1),"exactly four steps already connects the roads");
        g.block(1,2,0);
        assertTrue(RoadPlanner.valid(g,link,0,1,-1),"the same road no longer connects when its headroom closes");
        g.blocks.remove(g.key(1,2,0));
        assertFalse(RoadPlanner.valid(g,link,0,1,-1),"a later scan must see the reopened route");
    }
}
