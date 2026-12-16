package io.github.noncontextual.playerecho.brain.control.nav;

import org.junit.jupiter.api.Test;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Supplier;
import static org.junit.jupiter.api.Assertions.*;

class PlannedBreakGeometryTest {
    /** Real-shape adapters see a future BREAK source as solid until the node's planned edit is scoped. */
    private static final class GeometryGrid implements BlockGrid {
        final Map<Long,Integer> solid=new HashMap<>();
        long[] removed;
        boolean allowBreak=true;
        int scopes;
        GeometryGrid wall() {
            for(int z=-2;z<=2;z++)for(int y=0;y<=2;y++)solid.put(Moves.pack(1,y,z),Cell.SOLID);
            for(int x=-16;x<=18;x++)for(int z:new int[]{-3,3})for(int y=0;y<=8;y++)solid.put(Moves.pack(x,y,z),Cell.SOLID);
            for(int x=-16;x<=18;x++)for(int z=-3;z<=3;z++)solid.put(Moves.pack(x,3,z),Cell.SOLID);
            return this;
        }
        public int cell(int x,int y,int z) {
            long key=Moves.pack(x,y,z);
            if(removed!=null)for(long at:removed)if(at==key)return Cell.OPEN;
            return y<0?Cell.SOLID:solid.getOrDefault(key,Cell.OPEN);
        }
        public double standY(int x,int y,int z) {
            int c=cell(x,y,z);
            return y+(Cell.has(c,Cell.LOW)?Cell.has(c,Cell.HIGH_LOW)?.5:.25:0);
        }
        public boolean bodyClear(int x,int y,int z) {return Cell.feet(cell(x,y,z))&&Cell.head(cell(x,y+1,z));}
        public boolean walkClear(int x,int y,int z,int nx,int nz) {
            return standY(x,y,z)==standY(nx,y,nz)&&bodyClear(x,y,z)&&bodyClear(nx,y,nz);
        }
        public boolean transitionClear(int x,int y,int z,int nx,int ny,int nz) {return bodyClear(x,y,z)&&bodyClear(nx,ny,nz);}
        public int breakTicks(int x,int y,int z) {return allowBreak&&x==1&&Math.abs(z)<=2&&y>=0&&y<=2&&solid.containsKey(Moves.pack(x,y,z))?5:NO_BREAK;}
        public boolean hasBlocks(){return false;}
        // Intentionally no @Override: the red test compiles against the pre-overlay BlockGrid API.
        public <T>T afterBreaking(long[] cells,Supplier<T> action) {
            scopes++;long[] previous=removed;removed=cells;
            try{return action.get();}finally{removed=previous;}
        }
    }
    private static PathSearch search(GeometryGrid grid,boolean edits) {
        return new PathSearch(grid,PathSearchTest.P,0,0,0,new PathSearch.Goal(2,0,0,0),edits);
    }
    private static void finish(PathSearch search) {
        int work=0;while(search.status()==PathSearch.Status.RUNNING&&work<20000){search.step(200);work+=200;}
    }
    @Test void futureBreakSourceCanExitThroughItsActualPostDigBodyGeometry() {
        var grid=new GeometryGrid().wall();var search=search(grid,true);finish(search);
        assertEquals(PathSearch.Status.FOUND,search.status(),"a breakable wall must not trap the virtual BREAK node in its unremoved source collision");
        assertTrue(search.path().steps().stream().anyMatch(s->s.kind()==Moves.Kind.BREAK));
        assertTrue(grid.scopes>0,"the real geometry contract must see scoped planned edits");
        assertEquals(Cell.SOLID,grid.cell(1,0,0),"planning cannot alter live classifications");
        assertEquals(0,grid.standY(1,0,0),"a full cube occupying feet space does not become a one-block-higher support");
        assertFalse(grid.walkClear(1,0,0,2,0),"live geometry is still blocked after expansion");
        assertNull(grid.removed,"node scope must not escape the search slice");
    }
    @Test void disabledEditsAndUnbreakableWallCannotUseTheOverlayToCross() {
        for(boolean edits:new boolean[]{false,true}) {
            var grid=new GeometryGrid().wall();grid.allowBreak=false;
            // Seal the detour around both ends without making those boundary cells breakable.
            for(int x=-16;x<=18;x++)for(int z:new int[]{-3,3})for(int y=0;y<=8;y++)grid.solid.put(Moves.pack(x,y,z),Cell.SOLID);
            var search=search(grid,edits);finish(search);
            assertNotEquals(PathSearch.Status.FOUND,search.status());
            assertEquals(0,grid.scopes,"no BREAK edge means no planned-air overlay");
            assertNull(grid.removed);
        }
    }
}
