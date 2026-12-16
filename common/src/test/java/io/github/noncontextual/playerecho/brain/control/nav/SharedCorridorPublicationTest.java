package io.github.noncontextual.playerecho.brain.control.nav;

import io.github.noncontextual.playerecho.brain.data.NavParams;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.AfterEach;
import java.util.ArrayList;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class SharedCorridorPublicationTest {
    @AfterEach void clearBudget(){NavBudget.reset();NavBudget.takeExpanded();NavBudget.takeNanos();}
    private static final NavParams P=PathSearchTest.P;
    private static final java.util.UUID OWNER=new java.util.UUID(0,1);
    /** F2 新 API：公平队列（默认开）里新 owner 第一次只登记、下 tick 才分到额度。判据不变，仍取这一 tick 的整份额度（开 / 关都是 2000） */
    private static int grantAt(int tick){NavBudget.reset();NavBudget.begin(tick-1,P);NavBudget.grant(OWNER,P);NavBudget.begin(tick,P);return NavBudget.grant(OWNER,P);}
    private static final PathSearch.Goal FAR=new PathSearch.Goal(150,0,0,0);
    private static Path line(){
        var steps=new ArrayList<Path.Step>();steps.add(new Path.Step(0,0,0,Moves.Kind.START,null));
        for(int x=1;x<=30;x++)steps.add(new Path.Step(x,0,0,Moves.Kind.WALK,null));
        return new Path(List.copyOf(steps),false);
    }
    private static void offer(SharedCorridors cache,String world,String owner,PathSearch.Goal goal,int now){
        assertTrue(cache.offer(world,"f",owner,line(),goal,Moves.Style.NONE,30*Moves.SPRINT,now));
    }
    @Test void newActualPublicationCanBeValidatedWhileTheSamePrivateSearchIsAlreadyRunning(){
        var grid=new PathSearchTest.Grid();var pending=new PathSearch(grid,P,0,0,0,FAR,false,Moves.Style.NONE);
        pending.step(4);assertEquals(PathSearch.Status.RUNNING,pending.status());int before=pending.expanded();assertTrue(before>0);
        var cache=new SharedCorridors();long seen=cache.publication();
        assertFalse(cache.hasCandidateAfter("w","f","borrower",0,0,0,FAR,P,1,seen));
        offer(cache,"w","source",FAR,2);assertTrue(cache.publication()>seen);
        assertTrue(cache.hasCandidateAfter("w","f","borrower",0,0,0,FAR,P,2,seen));
        int grant=grantAt(2);
        var found=cache.borrowAfter(grid,P,Moves.Style.NONE,"w","f","borrower",0,0,0,FAR,2,grant,null,seen);
        NavBudget.spend(OWNER,found.expanded());
        assertNotNull(found.path());assertFalse(found.path().complete());assertEquals(30,found.expanded());
        assertEquals(before,pending.expanded(),"validation must not reset or advance the existing private search");
        assertSame(FAR,pending.goal());assertEquals(PathSearch.Status.RUNNING,pending.status());
        seen=cache.publication();
        assertFalse(cache.hasCandidateAfter("w","f","borrower",0,0,0,FAR,P,3,seen),"the same publication cannot trigger another opportunity");
    }
    @Test void failedFreshValidationRetainsPrivateProgressAndUsesOnlyItsRemainingOriginalGrant(){
        var grid=new PathSearchTest.Grid();var pending=new PathSearch(grid,P,0,0,0,FAR,false,Moves.Style.NONE);
        pending.step(4);int before=pending.expanded();var cache=new SharedCorridors();long seen=cache.publication();offer(cache,"w","source",FAR,1);
        grid.set(5,-1,0,Cell.OPEN);
        int grant=grantAt(20);
        var failed=cache.borrowAfter(grid,P,Moves.Style.NONE,"w","f","borrower",0,0,0,FAR,20,grant,null,seen);
        assertNull(failed.path());assertTrue(failed.expanded()>0);assertEquals(before,pending.expanded());assertSame(FAR,pending.goal());
        // 公平队列每次 grant 后要 spend 结清；剩下的同一份额度按 Navigator 主搜索的方式（resume）再取
        NavBudget.spend(OWNER,failed.expanded());int continued=pending.step(NavBudget.resume(OWNER,P,grant-failed.expanded()));NavBudget.spend(OWNER,continued);
        assertEquals(before+continued,pending.expanded());assertTrue(continued>0);
        assertTrue(continued+failed.expanded()<=grant,"validation and the unchanged private search share one original grant");
    }
    @Test void unrelatedPublicationsCannotRepriceAnOlderMatchingChainOrReadTheWorld(){
        var cache=new SharedCorridors();offer(cache,"w","olderMatch",FAR,0);long consumed=cache.publication();
        offer(cache,"otherWorld","newForeign",FAR,1);
        offer(cache,"w","newFarGoal",new PathSearch.Goal(200,0,0,0),1);
        assertTrue(cache.hasCandidate("w","f","borrower",0,0,0,FAR,P,2),"old matching geometry remains available to ordinary first searches");
        assertFalse(cache.hasCandidateAfter("w","f","borrower",0,0,0,FAR,P,2,consumed));
        var terrain=new PathSearchTest.Grid();int[] reads={0};
        var grid=new BlockGrid(){
            public int cell(int x,int y,int z){reads[0]++;return terrain.cell(x,y,z);}
            public int breakTicks(int x,int y,int z){throw new AssertionError("no edits");}
            public boolean hasBlocks(){throw new AssertionError("no construction");}
        };
        for(int tick=2;tick<22;tick++){
            var miss=cache.borrowAfter(grid,P,Moves.Style.NONE,"w","f","borrower",0,0,0,FAR,tick,200,null,consumed);
            assertNull(miss.path());assertEquals(0,miss.expanded());
        }
        assertEquals(0,reads[0],"new foreign/goal-incompatible publications must not cause validation of an old matching route");
    }
    @Test void publicationIdentitySurvivesClearAndOnlyAcceptedOffersAdvanceIt(){
        var cache=new SharedCorridors();offer(cache,"w","first",FAR,0);long old=cache.publication();cache.clear();
        assertEquals(old,cache.publication());
        assertFalse(cache.offer("w","invalid","x",new Path(line().steps(),true),FAR,Moves.Style.NONE,100,1));assertEquals(old,cache.publication());
        offer(cache,"w","next",FAR,2);assertTrue(cache.publication()>old);
        assertTrue(cache.hasCandidateAfter("w","f","borrower",0,0,0,FAR,P,2,old));
    }
}
