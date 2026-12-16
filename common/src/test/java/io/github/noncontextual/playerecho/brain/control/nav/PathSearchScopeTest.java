package io.github.noncontextual.playerecho.brain.control.nav;

import org.junit.jupiter.api.Test;
import java.util.function.Supplier;
import static org.junit.jupiter.api.Assertions.*;

class PathSearchScopeTest {
    private static final class Scoped implements BlockGrid {
        final PathSearchTest.Grid terrain=new PathSearchTest.Grid();
        int depth,entries,reads;
        boolean fail;
        public <T>T readOnly(Supplier<T> action){entries++;depth++;try{return action.get();}finally{depth--;}}
        public int cell(int x,int y,int z){assertTrue(depth>0,"search queries must use its own grid's active scope");reads++;if(fail)throw new IllegalStateException();return terrain.cell(x,y,z);}
        public int breakTicks(int x,int y,int z){return NO_BREAK;}
        public boolean hasBlocks(){return false;}
    }
    @Test void everySliceUsesTheGridRetainedByTheSearchAndPreservesTheOriginalRoute() {
        var owned=new Scoped();var unrelated=new Scoped();var goal=new PathSearch.Goal(9,0,0,0);
        var search=new PathSearch(owned,PathSearchTest.P,0,0,0,goal,false);
        assertEquals(1,search.step(1));assertEquals(1,owned.entries);assertEquals(0,owned.depth);assertEquals(0,unrelated.entries);
        int calls=1;while(search.status()==PathSearch.Status.RUNNING){search.step(2);calls++;}
        assertEquals(calls,owned.entries);assertEquals(0,owned.depth);assertTrue(owned.reads>0);assertEquals(0,unrelated.reads);
        var original=PathSearchTest.run(new PathSearchTest.Grid(),0,0,0,goal,false);
        assertEquals(original.path(),search.path());assertEquals(original.expanded(),search.expanded());assertEquals(original.cost(),search.cost(),0);
    }
    @Test void aThrownGeometryQueryStillLeavesTheOwnedScope() {
        var owned=new Scoped();owned.fail=true;
        var search=new PathSearch(owned,PathSearchTest.P,0,0,0,new PathSearch.Goal(9,0,0,0),false);
        assertThrows(IllegalStateException.class,()->search.step(4));assertEquals(1,owned.entries);assertEquals(0,owned.depth);
    }
}
