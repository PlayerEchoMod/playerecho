package io.github.noncontextual.playerecho.brain.control.nav;

import io.github.noncontextual.playerecho.brain.data.NavParams;

import org.junit.jupiter.api.Test;
import java.util.ArrayList;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class SharedPartialRoutesTest {
    private static final NavParams P=PathSearchTest.P;
    private static final PathSearch.Goal FAR=new PathSearch.Goal(150,0,0,0);
    private static Path line(int end) {
        var steps=new ArrayList<Path.Step>();
        for(int x=0;x<=end;x++)steps.add(new Path.Step(x,0,0,x==0?Moves.Kind.START:Moves.Kind.WALK,null));
        return new Path(steps,false);
    }
    private static SharedRoutes.Borrowed borrow(SharedRoutes routes,int x,PathSearch.Goal goal,NavParams params,Moves.Style style,int tick) {
        return routes.borrowSegment("w","f","follower",x,0,0,goal,params,style,tick);
    }
    private static PathSearch search(BlockGrid grid,int x,int y,int z,PathSearch.Goal goal) {
        var search=new PathSearch(grid,P,x,y,z,goal,false,Moves.Style.NONE);
        while(search.status()==PathSearch.Status.RUNNING)search.step(200);
        return search;
    }
    @Test void actualLongDistanceSearchPublishesAnIncompleteSegmentAndBorrowerContinuesToTheOriginalGoal() {
        var grid=new PathSearchTest.Grid().box(5,0,-4,5,3,4,Cell.SOLID);
        var leading=search(grid,0,0,0,FAR);
        assertFalse(leading.path().complete());assertTrue(leading.progressed());
        var routes=new SharedRoutes();
        assertFalse(routes.offer("w","f","leader",leading.path(),0),"complete-route API must not pretend this reaches the goal");
        assertTrue(routes.offerSegment("w","f","leader",leading.path(),FAR,P,Moves.Style.NONE,0));
        var borrowed=borrow(routes,0,FAR,P,Moves.Style.NONE,1);assertNotNull(borrowed);
        assertFalse(borrowed.path().complete());assertTrue(borrowed.path().size()<=64);
        var checked=SharedRouteValidation.validateSegment(grid,P,Moves.Style.NONE,borrowed.path());
        assertTrue(checked.valid());assertEquals(borrowed.path().size()-1,checked.expanded());
        assertTrue(checked.expanded()<leading.expanded(),"this scenario must actually replace a search with fewer saved-edge expansions");
        assertFalse(SharedRouteValidation.validate(grid,P,Moves.Style.NONE,borrowed.path()).valid(),"legacy complete validation is unchanged");
        for(int i=1;i<borrowed.path().size();i++)assertEquals(leading.path().get(i),borrowed.path().get(i));
        Path tail=borrowed.path();int segments=0;
        while(!tail.complete()){
            var end=tail.last();assertFalse(FAR.reached(end.x(),end.y(),end.z()));
            var next=search(grid,end.x(),end.y(),end.z(),FAR);
            assertTrue(next.progressed());tail=next.path();
            assertTrue(++segments<8,"original 40-block segmented searches must still reach the far goal");
        }
        assertTrue(FAR.reached(tail.last().x(),tail.last().y(),tail.last().z()));
        assertTrue(segments>0,"partial adoption must still require subsequent ordinary planning");
    }
    @Test void exactFinalGoalMovementProfileAndStableNoiseIdentityAreRequired() {
        var routes=new SharedRoutes();var style=new Moves.Style(1,1,1,.3,.2,71);
        assertTrue(routes.offerSegment("w","f","leader",line(40),FAR,P,style,0));
        assertNotNull(borrow(routes,0,FAR,P,style,1));
        assertNull(borrow(routes,0,new PathSearch.Goal(149,0,0,0),P,style,1));
        assertNull(borrow(routes,0,new PathSearch.Goal(150,1,0,0),P,style,1));
        assertNull(borrow(routes,0,new PathSearch.Goal(150,0,0,2),P,style,1));
        assertNull(borrow(routes,0,FAR,P.withMaxFall(P.maxFall()+1),style,1));
        assertNull(borrow(routes,0,FAR,P,new Moves.Style(1,1,1,.4,.2,71),1));
        assertNull(borrow(routes,0,FAR,P,new Moves.Style(1,1,1,.3,.2,72),1),"different stable route preference cannot be overwritten by a shared hint");
        assertNull(routes.borrowSegment("other","f","follower",0,0,0,FAR,P,style,1));
        assertNull(routes.borrowSegment("w","other","follower",0,0,0,FAR,P,style,1));
        assertNull(routes.borrowSegment("w","f","leader",0,0,0,FAR,P,style,1));
        assertNull(routes.borrowSegment("w","f","follower",0,0,1,FAR,P,style,1),"nearby is not exact: no hidden entry search");
        assertNull(routes.borrowSegment("w","f","follower",0,1,0,FAR,P,style,1));
        assertNull(borrow(routes,40,FAR,P,style,1),"no remaining edge at the last node");
        var suffix=borrow(routes,4,FAR,P,style,1);assertNotNull(suffix);assertFalse(suffix.path().complete());
        assertEquals(Moves.Kind.START,suffix.path().get(0).kind());
    }
    @Test void inactiveNoiseSeedDoesNotInventADifferenceButActiveNoiseRemainsDifferent() {
        var routes=new SharedRoutes();
        assertTrue(routes.offerSegment("w","f","leader",line(40),FAR,P,new Moves.Style(1,1,1,0,0,111),0));
        assertNotNull(borrow(routes,0,FAR,P,new Moves.Style(1,1,1,0,0,222),1));
        assertNull(borrow(routes,0,FAR,P,new Moves.Style(1,1,1,0,.1,222),1));
    }
    @Test void prefixIsBoundedCopiedAndNeverReclassifiedAsCompleteOrUsedForANearGoal() {
        var routes=new SharedRoutes();var mutable=new ArrayList<>(line(90).steps());
        assertTrue(routes.offerSegment("w","f","leader",new Path(mutable,false),FAR,P,Moves.Style.NONE,0));
        mutable.clear();var copy=borrow(routes,0,FAR,P,Moves.Style.NONE,1);assertNotNull(copy);
        assertEquals(64,copy.path().size());assertFalse(copy.path().complete());
        assertEquals(63,copy.path().last().x());
        assertThrows(UnsupportedOperationException.class,()->copy.path().steps().clear());
        assertNull(routes.borrow("w","f","follower",0,0,0,new PathSearch.Goal(63,0,0,0),1),"legacy complete lookup must not adopt a partial hint as arrival");
        assertFalse(routes.offerSegment("w","f","other",line(20),new PathSearch.Goal(30,0,0,0),P,Moves.Style.NONE,1));
        assertFalse(routes.offerSegment("w","f","other",new Path(line(20).steps(),true),FAR,P,Moves.Style.NONE,1));
        for(var kind:new Moves.Kind[]{Moves.Kind.BREAK,Moves.Kind.BRIDGE,Moves.Kind.PILLAR,Moves.Kind.PARKOUR,Moves.Kind.SWIM})
            assertFalse(routes.offerSegment("w","f","other",new Path(List.of(new Path.Step(0,0,0,Moves.Kind.START,null),new Path.Step(1,0,0,kind,null)),false),FAR,P,Moves.Style.NONE,1));
        assertFalse(routes.offerSegment("w","f","other",new Path(List.of(new Path.Step(0,0,0,Moves.Kind.START,null),new Path.Step(1,0,0,Moves.Kind.WALK,new long[]{9})),false),FAR,P,Moves.Style.NONE,1));
    }
    @Test void currentSupportAndReservedColumnsStillRejectTheSavedSegmentBeforeAdoption() {
        var grid=new PathSearchTest.Grid();var routes=new SharedRoutes();
        assertTrue(routes.offerSegment("w","f","leader",line(40),FAR,P,Moves.Style.NONE,0));
        var saved=borrow(routes,0,FAR,P,Moves.Style.NONE,1).path();
        grid.set(1,-1,0,Cell.OPEN);
        assertEquals(new SharedRouteValidation.Result(false,1),SharedRouteValidation.validateSegment(grid,P,Moves.Style.NONE,saved));
        grid.set(1,-1,0,Cell.SOLID);
        assertTrue(SharedRouteValidation.validateSegment(grid,P,Moves.Style.NONE,saved).valid());
        var reserved=new BlockGrid(){
            public int cell(int x,int y,int z){return grid.cell(x,y,z);}
            public int breakTicks(int x,int y,int z){throw new AssertionError("no edits");}
            public boolean hasBlocks(){return false;}
            public boolean reserved(int x,int z){return x==1;}
        };
        assertEquals(new SharedRouteValidation.Result(false,0),SharedRouteValidation.validateSegment(reserved,P,Moves.Style.NONE,saved));
    }
    @Test void originalTtlRollbackAndShared64EntryLimitAlsoApplyToPartialHints() {
        var routes=new SharedRoutes();routes.offerSegment("w","f","leader",line(40),FAR,P,Moves.Style.NONE,0);
        assertNotNull(borrow(routes,0,FAR,P,Moves.Style.NONE,199));assertNull(borrow(routes,0,FAR,P,Moves.Style.NONE,200));
        routes.offerSegment("w","f","leader",line(40),FAR,P,Moves.Style.NONE,250);
        assertNull(borrow(routes,0,FAR,P,Moves.Style.NONE,249));assertEquals(0,routes.size());
        for(int i=0;i<65;i++)assertTrue(routes.offerSegment("w","f","owner"+i,line(40),FAR,P,Moves.Style.NONE,300));
        assertEquals(64,routes.size());
        routes.clear();assertEquals(0,routes.size());
    }
}
