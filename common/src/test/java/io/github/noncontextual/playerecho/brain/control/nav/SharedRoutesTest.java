package io.github.noncontextual.playerecho.brain.control.nav;

import org.junit.jupiter.api.Test;
import java.util.ArrayList;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class SharedRoutesTest {
    private static Path line(int start,int end) {
        var steps=new ArrayList<Path.Step>();
        for(int x=start;x<=end;x++)steps.add(new Path.Step(x,0,0,x==start?Moves.Kind.START:Moves.Kind.WALK,null));
        return new Path(steps,true);
    }
    private static SharedRoutes.Borrowed borrow(SharedRoutes routes,String world,String faction,String requester,int x,int y,int z,int gx,int now) {
        return routes.borrow(world,faction,requester,x,y,z,new PathSearch.Goal(gx,0,0,0),now);
    }
    @Test void scopeOwnerAndExactJoinAreRequiredAndTheSuffixHasARealStart() {
        var routes=new SharedRoutes();assertTrue(routes.offer("overworld","null","alice",line(0,4),0));
        assertNull(borrow(routes,"nether","null","bob",1,0,0,4,1));
        assertNull(borrow(routes,"overworld","other","bob",1,0,0,4,1));
        assertNull(borrow(routes,"overworld","null","alice",1,0,0,4,1));
        assertNull(borrow(routes,"overworld","null","bob",1,1,0,4,1));
        assertNull(borrow(routes,"overworld","null","bob",1,0,1,4,1));
        assertNull(borrow(routes,"overworld","null","bob",4,0,0,4,1));
        assertNull(borrow(routes,"overworld","null","bob",1,0,0,9,1));
        var found=borrow(routes,"overworld","null","bob",1,0,0,4,1);assertNotNull(found);
        assertEquals("alice",found.owner());assertEquals(4,found.path().size());
        assertEquals(new Path.Step(1,0,0,Moves.Kind.START,null),found.path().get(0));assertTrue(found.path().complete());
        assertNotNull(routes.borrow("overworld","null","bob",1,0,0,new PathSearch.Goal(5,0,0,1),1));
    }
    @Test void shortestRemainingRouteWinsAndEqualLengthsPreferTheLatestOffer() {
        var routes=new SharedRoutes();
        var loop=new Path(List.of(new Path.Step(0,0,0,Moves.Kind.START,null),new Path.Step(1,0,0,Moves.Kind.WALK,null),
                new Path.Step(0,0,0,Moves.Kind.WALK,null),new Path.Step(1,0,0,Moves.Kind.WALK,null),new Path.Step(2,0,0,Moves.Kind.WALK,null)),true);
        routes.offer("w","f","loop",loop,1);
        var suffix=borrow(routes,"w","f","me",0,0,0,2,1);assertNotNull(suffix);assertEquals(3,suffix.path().size());
        routes.offer("w","f","new",line(0,2),1);assertEquals("new",borrow(routes,"w","f","me",0,0,0,2,1).owner());
        routes.offer("w","f","long",line(0,4),1);
        var loose=routes.borrow("w","f","me",0,0,0,new PathSearch.Goal(3,0,0,1),1);
        assertNotNull(loose);assertEquals("new",loose.owner(),"fewer suffix edges take precedence over recency");
        routes.offer("w","f","loop",loop,1);assertEquals("loop",borrow(routes,"w","f","me",0,0,0,2,1).owner());
    }
    @Test void ttlRollbackAndLargeTickDifferencesCannotKeepStaleRoutes() {
        var routes=new SharedRoutes();routes.offer("w","f","a",line(0,2),0);
        assertNotNull(borrow(routes,"w","f","b",0,0,0,2,199));assertNull(borrow(routes,"w","f","b",0,0,0,2,200));
        routes.offer("w","f","a",line(0,2),250);assertNull(borrow(routes,"w","f","b",0,0,0,2,249));assertEquals(0,routes.size());
        routes.offer("w","f","a",line(0,2),Integer.MIN_VALUE);
        assertNull(borrow(routes,"w","f","b",0,0,0,2,Integer.MAX_VALUE),"age subtraction must not overflow int");
        routes.offer("w","f","a",line(0,2),Integer.MAX_VALUE);
        assertNull(borrow(routes,"w","f","b",0,0,0,2,Integer.MIN_VALUE),"clock wrap is a rollback and clears hints");
    }
    @Test void oneRoutePerOwnerAndTheGlobalCapEvictTheOldestWrite() {
        var routes=new SharedRoutes();for(int i=0;i<64;i++)routes.offer("w","f","owner"+i,line(i,i+1),10);
        assertEquals(64,routes.size());routes.offer("other","other","owner0",line(0,1),10);
        assertEquals(64,routes.size());assertNull(borrow(routes,"w","f","me",0,0,0,1,10));
        routes.offer("w","f","new",line(80,81),10);assertEquals(64,routes.size());
        assertNull(borrow(routes,"w","f","me",1,0,0,2,10));
        assertNotNull(borrow(routes,"other","other","me",0,0,0,1,10));
        routes.clear();assertEquals(0,routes.size());
    }
    @Test void offeredAndBorrowedListsAreIndependentAndImmutableWithNoEditArrays() {
        var steps=new ArrayList<Path.Step>();steps.add(new Path.Step(0,0,0,Moves.Kind.START,new long[0]));steps.add(new Path.Step(1,0,0,Moves.Kind.WALK,new long[0]));
        var routes=new SharedRoutes();routes.offer("w","f","a",new Path(steps,true),0);
        var original=steps.get(1);steps.clear();
        var found=borrow(routes,"w","f","b",0,0,0,1,0);assertNotNull(found);
        assertNotSame(original,found.path().get(1));assertTrue(found.path().steps().stream().allMatch(s->s.edits()==null));
        assertThrows(UnsupportedOperationException.class,()->found.path().steps().clear());
        assertNotNull(borrow(routes,"w","f","c",0,0,0,1,0));
    }
    @Test void unfinishedBuiltAndUnsupportedRoutesAreNeverPublished() {
        var routes=new SharedRoutes();
        assertFalse(routes.offer("w","f","a",new Path(line(0,2).steps(),false),0));
        assertFalse(routes.offer("w","f","a",line(0,0),0));assertFalse(routes.offer("w","f","a",line(0,64),0));
        for(var kind:new Moves.Kind[]{Moves.Kind.BRIDGE,Moves.Kind.PILLAR,Moves.Kind.STAIR,Moves.Kind.BREAK,Moves.Kind.PARKOUR,Moves.Kind.SWIM,Moves.Kind.START})
            assertFalse(routes.offer("w","f","a",new Path(List.of(new Path.Step(0,0,0,Moves.Kind.START,null),new Path.Step(1,0,0,kind,null)),true),0));
        assertFalse(routes.offer("w","f","a",new Path(List.of(new Path.Step(0,0,0,Moves.Kind.START,null),new Path.Step(1,0,0,Moves.Kind.WALK,new long[]{1})),true),0));
        assertEquals(0,routes.size());assertTrue(routes.offer("w","f","a",line(0,63),0));
    }
}
