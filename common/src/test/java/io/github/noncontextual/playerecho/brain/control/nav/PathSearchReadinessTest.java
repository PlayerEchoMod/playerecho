package io.github.noncontextual.playerecho.brain.control.nav;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PathSearchReadinessTest {
    private static final class AnnouncedCorridor implements BlockGrid {
        boolean ready,changed;int checks;
        public int cell(int x,int y,int z){
            if(x<0||x>3||z!=0||x>0&&!ready)return Cell.UNLOADED;
            return y<0?Cell.SOLID:Cell.OPEN;
        }
        public int breakTicks(int x,int y,int z){return NO_BREAK;}
        public boolean hasBlocks(){return false;}
        public boolean readinessChanged(){checks++;boolean result=changed;changed=false;return result;}
    }

    @Test void announcedReadinessReopensTheClosedFrontierWithoutRenewingSpentNodes(){
        var grid=new AnnouncedCorridor();
        var search=new PathSearch(grid,PathSearchTest.P,0,0,0,new PathSearch.Goal(3,0,0,0),false);
        assertEquals(1,search.step(1));int before=search.expanded();
        grid.ready=grid.changed=true;
        int spent=search.step(100);
        assertEquals(PathSearch.Status.FOUND,search.status(),"a newly readable corridor must reopen its already closed parent");
        assertEquals(before+spent,search.expanded(),"readiness must not renew previously spent work");
    }

    @Test void repeatedReadinessChangesCannotRenewTheOriginalTotalSearchBudget(){
        var grid=new AnnouncedCorridor();grid.ready=true;
        var search=new PathSearch(grid,PathSearchTest.P,0,0,0,new PathSearch.Goal(3,0,0,0),false);
        int spent=0;
        for(int i=0;i<PathSearchTest.P.searchNodes()+2&&search.status()==PathSearch.Status.RUNNING;i++){
            grid.changed=true;spent+=search.step(1);
        }
        assertEquals(PathSearch.Status.PARTIAL,search.status());
        assertEquals(PathSearchTest.P.searchNodes(),search.expanded());assertEquals(spent,search.expanded());
    }

    @Test void aZeroGrantDoesNotProbeOrRebuildTerrain(){
        var grid=new AnnouncedCorridor();grid.changed=true;
        var search=new PathSearch(grid,PathSearchTest.P,0,0,0,new PathSearch.Goal(3,0,0,0),false);
        assertEquals(0,search.step(0));assertEquals(0,grid.checks);assertEquals(0,search.expanded());
    }

    @Test void freshGridDoesNotReopenAnAlreadyClosedFrontierParent() {
        class Corridor implements BlockGrid {
            boolean ready;
            public int cell(int x,int y,int z) {
                if(x<0||x>3||z!=0)return Cell.UNLOADED;
                if(x>0&&!ready)return Cell.UNLOADED;
                return y<0?Cell.SOLID:Cell.OPEN;
            }
            public int breakTicks(int x,int y,int z){return NO_BREAK;}
            public boolean hasBlocks(){return false;}
        }
        var grid=new Corridor();
        var goal=new PathSearch.Goal(3,0,0,0);
        var old=new PathSearch(grid,PathSearchTest.P,0,0,0,goal,false);
        assertEquals(1,old.step(1));
        assertEquals(PathSearch.Status.RUNNING,old.status());
        grid.ready=true;
        assertEquals(Cell.OPEN,grid.cell(1,0,0));
        old.step(100);
        assertEquals(PathSearch.Status.EXHAUSTED,old.status(),"readiness refresh cannot repair edges of a closed parent");
        var restarted=new PathSearch(grid,PathSearchTest.P,0,0,0,goal,false);
        restarted.step(100);
        assertEquals(PathSearch.Status.FOUND,restarted.status(),"a new search sees the now-open corridor");
    }
}
