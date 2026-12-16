package io.github.noncontextual.playerecho.brain.control.nav;

import org.junit.jupiter.api.Test;
import java.util.ArrayList;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class PathSearchKeysTest {
    private record Shift(int x,int y,int z) {}
    private static final class Shifted implements BlockGrid {
        final PathSearchTest.Grid terrain;
        final Shift shift;
        Shifted(PathSearchTest.Grid terrain,Shift shift){this.terrain=terrain;this.shift=shift;}
        public int cell(int x,int y,int z){return terrain.cell(x-shift.x,y-shift.y,z-shift.z);}
        public int breakTicks(int x,int y,int z){return terrain.breakTicks(x-shift.x,y-shift.y,z-shift.z);}
        public boolean hasBlocks(){return terrain.hasBlocks();}
        public int blocks(){return terrain.blocks();}
    }
    private static List<String> relative(Path path,Shift shift){
        var result=new ArrayList<String>();
        for(var step:path.steps()){
            var edits=new ArrayList<String>();
            if(step.edits()!=null)for(long key:step.edits())edits.add((Moves.unpackX(key)-shift.x)+":"+(Moves.unpackY(key)-shift.y)+":"+(Moves.unpackZ(key)-shift.z));
            result.add((step.x()-shift.x)+":"+(step.y()-shift.y)+":"+(step.z()-shift.z)+":"+step.kind()+":"+edits);
        }
        return result;
    }
    private static PathSearch search(PathSearchTest.Grid terrain,Shift shift,int sx,int sz,int gx,int gz){
        return new PathSearch(new Shifted(terrain,shift),PathSearchTest.P,sx+shift.x,shift.y,sz+shift.z,
                new PathSearch.Goal(gx+shift.x,shift.y,gz+shift.z,0),false);
    }
    private static void equivalent(PathSearch a,Shift sa,PathSearch b,Shift sb){
        assertEquals(a.status(),b.status());assertEquals(a.expanded(),b.expanded());
        assertEquals(Double.doubleToLongBits(a.cost()),Double.doubleToLongBits(b.cost()));
        assertEquals(a.used(),b.used());assertEquals(a.path().complete(),b.path().complete());
        assertEquals(relative(a.path(),sa),relative(b.path(),sb));
    }
    @Test void zeroStartAndNegativePackedCoordinatesKeepTheSameResultAtEverySlice(){
        var origin=new Shift(0,0,0);var shifted=new Shift(-17,-60,23);
        assertEquals(0,Moves.pack(0,0,0));
        var wall=new PathSearchTest.Grid().box(3,0,-4,3,2,4,Cell.SOLID);
        var a=search(wall,origin,0,0,9,0);var b=search(wall,shifted,0,0,9,0);
        int[] budgets={0,1,3,2,17};int calls=0;
        while(a.status()==PathSearch.Status.RUNNING){
            int budget=budgets[calls++%budgets.length];assertEquals(a.step(budget),b.step(budget));
            equivalent(a,origin,b,shifted);assertTrue(calls<5000,"fixed wall query must terminate");
        }
        assertEquals(PathSearch.Status.FOUND,a.status());
        assertTrue(a.path().steps().stream().anyMatch(s->s.z()!=0),"fixture must exercise an actual detour");
    }
    @Test void reachingTheZeroKeyAndChangingSliceBudgetsPreserveTheResolvedPath(){
        var shift=new Shift(0,0,0);var terrain=new PathSearchTest.Grid().box(-3,0,-3,-3,2,3,Cell.SOLID);
        var sliced=search(terrain,shift,-9,0,0,0);var whole=search(terrain,shift,-9,0,0,0);
        while(whole.status()==PathSearch.Status.RUNNING)whole.step(1000);
        int calls=0;while(sliced.status()==PathSearch.Status.RUNNING){sliced.step(calls++%7+1);assertTrue(calls<5000);}
        equivalent(whole,shift,sliced,shift);assertEquals(PathSearch.Status.FOUND,sliced.status());
        var goal=sliced.path().last();assertEquals(0,Moves.pack(goal.x(),goal.y(),goal.z()));
        assertEquals(0,sliced.step(1),"a completed query must not reopen old nodes");
        equivalent(whole,shift,sliced,shift);
    }
}
