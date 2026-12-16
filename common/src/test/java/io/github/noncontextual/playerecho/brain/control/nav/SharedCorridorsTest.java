package io.github.noncontextual.playerecho.brain.control.nav;

import io.github.noncontextual.playerecho.brain.data.NavParams;

import org.junit.jupiter.api.Test;
import java.util.ArrayList;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class SharedCorridorsTest {
    private static final NavParams P=PathSearchTest.P;
    private static final PathSearch.Goal FAR=new PathSearch.Goal(150,0,0,0);
    private static Path line(int end,int lane){
        var steps=new ArrayList<Path.Step>();steps.add(new Path.Step(0,0,0,Moves.Kind.START,null));
        if(lane!=0)steps.add(new Path.Step(0,0,lane,Moves.Kind.WALK,null));
        for(int x=1;x<=end;x++)steps.add(new Path.Step(x,0,lane,Moves.Kind.WALK,null));
        if(lane!=0)steps.add(new Path.Step(end,0,0,Moves.Kind.WALK,null));
        return new Path(List.copyOf(steps),false);
    }
    private static double cost(BlockGrid grid,NavParams p,Moves.Style style,Path path){
        double sum=0;
        for(int i=1;i<path.size();i++){
            var from=path.get(i-1);var to=path.get(i);double[] edge={Double.POSITIVE_INFINITY};
            Moves.expand(grid,p,from.x(),from.y(),from.z(),false,false,style,(x,y,z,value,kind,edits)->{
                if(x==to.x()&&y==to.y()&&z==to.z()&&kind==to.kind())edge[0]=Math.min(edge[0],value);
            });
            assertTrue(Double.isFinite(edge[0]),"fixture must describe real non-edit edges");
            sum+=edge[0]+grid.heightCost(to.y())+(to.kind()==Moves.Kind.WALK?style.noise(to.x(),to.z()):0);
        }
        return sum;
    }
    private static void offer(SharedCorridors routes,String owner,Path path,int now){
        assertTrue(routes.offer("w","f",owner,path,FAR,Moves.Style.NONE,cost(new PathSearchTest.Grid(),P,Moves.Style.NONE,path),now));
    }
    private static SharedCorridors.Result borrow(SharedCorridors routes,BlockGrid grid,Moves.Style style,PathSearch.Goal goal,int grant){
        return routes.borrow(grid,P,style,"w","f","borrower",0,0,0,goal,1,grant);
    }
    private static PathSearch search(BlockGrid grid,Moves.Style style,int x,int y,int z,PathSearch.Goal goal){
        var s=new PathSearch(grid,P,x,y,z,goal,false,style);
        while(s.status()==PathSearch.Status.RUNNING)s.step(200);
        return s;
    }
    @Test void actualFarSearchCanBeBorrowedWithAnotherNoiseSeedAndFinalGoalThenOrdinarySearchContinues(){
        var grid=new PathSearchTest.Grid().box(5,0,-4,5,3,4,Cell.SOLID);
        var sourceStyle=new Moves.Style(1,1,1,.3,.2,71);
        var borrowerStyle=new Moves.Style(.8,1.2,1,.6,.3,923);
        var first=search(grid,sourceStyle,0,0,0,FAR);
        assertFalse(first.path().complete());assertTrue(first.progressed());
        var routes=new SharedCorridors();
        assertTrue(routes.offer("w","f","leader",first.path(),FAR,sourceStyle,first.cost(),0));
        var ownGoal=new PathSearch.Goal(150,0,2,0);
        var found=borrow(routes,grid,borrowerStyle,ownGoal,200);
        assertNotNull(found.path());assertFalse(found.path().complete());assertTrue(found.progress()>=16);
        assertEquals(cost(grid,P,borrowerStyle,found.path()),found.cost(),1e-8);
        assertTrue(found.expanded()<first.expanded(),"saved edge checks must be fewer than this actual detour search's expansions");
        var tail=found.path();int continuations=0;
        while(!tail.complete()){
            var end=tail.last();tail=search(grid,borrowerStyle,end.x(),end.y(),end.z(),ownGoal).path();
            assertTrue(++continuations<8);
        }
        assertTrue(ownGoal.reached(tail.last().x(),tail.last().y(),tail.last().z()));
        assertFalse(FAR.reached(tail.last().x(),tail.last().y(),tail.last().z()),"source final goal must never replace the borrower's exact goal");
    }
    @Test void ownWorldFactionIdentityFinalHeightNearbyGoalAndRealEntryRemainBinding(){
        var routes=new SharedCorridors();offer(routes,"source",line(30,0),0);var grid=new PathSearchTest.Grid();
        assertNull(routes.borrow(grid,P,Moves.Style.NONE,"other","f","borrower",0,0,0,FAR,1,200).path());
        assertNull(routes.borrow(grid,P,Moves.Style.NONE,"w","other","borrower",0,0,0,FAR,1,200).path());
        assertNull(routes.borrow(grid,P,Moves.Style.NONE,"w","f","source",0,0,0,FAR,1,200).path());
        assertNull(routes.borrow(grid,P,Moves.Style.NONE,"w","f","borrower",0,0,1,FAR,1,200).path());
        assertNull(borrow(routes,grid,Moves.Style.NONE,new PathSearch.Goal(150,1,0,0),200).path());
        assertNull(borrow(routes,grid,Moves.Style.NONE,new PathSearch.Goal(150,0,9,0),200).path());
        assertNotNull(borrow(routes,grid,Moves.Style.NONE,new PathSearch.Goal(150,0,8,0),200).path());
        var suffix=routes.borrow(grid,P,Moves.Style.NONE,"w","f","borrower",5,0,0,FAR,1,200);
        assertNotNull(suffix.path());assertEquals(new Path.Step(5,0,0,Moves.Kind.START,null),suffix.path().get(0));
        assertEquals(25,suffix.expanded());
        assertNull(routes.borrow(grid,P,Moves.Style.NONE,"w","f","borrower",20,0,0,FAR,1,200).path(),"ten remaining blocks do not meet the sixteen-block progress gate");
    }
    @Test void eachCandidateUsesTheBorrowersRealFallLimitWithoutConstruction(){
        var grid=new PathSearchTest.Grid().box(0,0,0,0,3,0,Cell.SOLID);
        var steps=new ArrayList<Path.Step>();steps.add(new Path.Step(0,4,0,Moves.Kind.START,null));
        steps.add(new Path.Step(1,0,0,Moves.Kind.DESCEND,null));
        for(int x=2;x<=30;x++)steps.add(new Path.Step(x,0,0,Moves.Kind.WALK,null));
        var path=new Path(List.copyOf(steps),false);var routes=new SharedCorridors();
        assertTrue(routes.offer("w","f","source",path,FAR,Moves.Style.NONE,cost(grid,P.withMaxFall(4),Moves.Style.NONE,path),0));
        assertNull(routes.borrow(grid,P,Moves.Style.NONE,"w","f","borrower",0,4,0,FAR,1,200).path());
        var found=routes.borrow(grid,P.withMaxFall(4),Moves.Style.NONE,"w","f","borrower",0,4,0,FAR,1,200);
        assertNotNull(found.path());assertTrue(found.path().steps().stream().allMatch(s->s.edits()==null));
    }
    @Test void allCandidatesShareOneGrantAndDuplicateGeometryDoesNotMultiplyChecks(){
        var routes=new SharedCorridors();offer(routes,"center",line(30,0),0);offer(routes,"duplicate",line(30,0),0);
        offer(routes,"north",line(30,1),0);offer(routes,"south",line(30,-1),0);offer(routes,"fourth",line(29,1),0);
        var grid=new PathSearchTest.Grid();
        var all=borrow(routes,grid,Moves.Style.NONE,FAR,200);assertNotNull(all.path());assertEquals(94,all.expanded());
        var small=borrow(routes,grid,Moves.Style.NONE,FAR,31);assertNotNull(small.path());assertEquals(30,small.expanded());
        var tiny=borrow(routes,grid,Moves.Style.NONE,FAR,29);assertNull(tiny.path());assertEquals(0,tiny.expanded());
    }
    @Test void changingDangerSupportSweepPortalReservationOrHeightCostRejectsTheHint(){
        var routes=new SharedCorridors();offer(routes,"source",line(30,0),0);var terrain=new PathSearchTest.Grid();
        boolean[] terminal={false},reserved={false},sweep={true};double[] height={0};
        var grid=new BlockGrid(){
            public int cell(int x,int y,int z){return terrain.cell(x,y,z);}
            public int breakTicks(int x,int y,int z){throw new AssertionError("no mining");}
            public boolean hasBlocks(){throw new AssertionError("no materials");}
            public boolean terminal(int x,int y,int z){return terminal[0]&&x==5;}
            public boolean reserved(int x,int z){return reserved[0]&&x==5;}
            public boolean walkClear(int x,int y,int z,int nx,int nz){return sweep[0];}
            public double heightCost(int y){return height[0];}
        };
        assertNotNull(borrow(routes,grid,Moves.Style.NONE,FAR,200).path());
        terrain.set(5,0,1,Cell.AVOID);assertNull(borrow(routes,grid,Moves.Style.NONE,FAR,200).path());terrain.set(5,0,1,Cell.OPEN);
        terrain.set(5,-1,0,Cell.OPEN);assertNull(borrow(routes,grid,Moves.Style.NONE,FAR,200).path());terrain.set(5,-1,0,Cell.SOLID);
        terminal[0]=true;assertNull(borrow(routes,grid,Moves.Style.NONE,FAR,200).path());terminal[0]=false;
        reserved[0]=true;assertNull(borrow(routes,grid,Moves.Style.NONE,FAR,200).path());reserved[0]=false;
        sweep[0]=false;assertNull(borrow(routes,grid,Moves.Style.NONE,FAR,200).path());sweep[0]=true;
        height[0]=Moves.SPRINT*.26;assertNull(borrow(routes,grid,Moves.Style.NONE,FAR,200).path(),"a 26% current cost/actual-progress increase exceeds the 25% gate");
        height[0]=Moves.SPRINT*.24;assertNotNull(borrow(routes,grid,Moves.Style.NONE,FAR,200).path());
    }
    @Test void personalNoiseIsRepricedAndDeterministicAcrossRepeatedRequests(){
        var routes=new SharedCorridors();offer(routes,"north",line(30,1),0);offer(routes,"south",line(30,-1),0);
        var grid=new PathSearchTest.Grid();var north=line(30,1);var south=line(30,-1);
        for(int seed=1;seed<=20;seed++){
            var style=new Moves.Style(1,1,1,.3,.5,seed);
            var expected=cost(grid,P,style,north)<cost(grid,P,style,south)?north:south;
            var first=borrow(routes,grid,style,FAR,200);var second=borrow(routes,grid,style,FAR,200);
            assertNotNull(first.path());assertEquals(expected.steps(),first.path().steps());assertEquals(first,second);
        }
    }
    @Test void largeLoopsAndReverseRoutesCannotPassOnlyBecauseTheirGoalIsNearby(){
        var routes=new SharedCorridors();var steps=new ArrayList<Path.Step>();steps.add(new Path.Step(0,0,0,Moves.Kind.START,null));
        for(int x=1;x<=20;x++)steps.add(new Path.Step(x,0,0,Moves.Kind.WALK,null));
        steps.add(new Path.Step(20,0,1,Moves.Kind.WALK,null));
        for(int x=19;x>=0;x--)steps.add(new Path.Step(x,0,1,Moves.Kind.WALK,null));
        steps.add(new Path.Step(0,0,2,Moves.Kind.WALK,null));
        for(int x=1;x<=18;x++)steps.add(new Path.Step(x,0,2,Moves.Kind.WALK,null));
        offer(routes,"loop",new Path(List.copyOf(steps),false),0);
        assertNull(borrow(routes,new PathSearchTest.Grid(),Moves.Style.NONE,FAR,200).path(),"60 edges for fewer than 18 blocks of progress exceeds twice straight sprint cost");
        var reverse=new Path(List.of(new Path.Step(0,0,0,Moves.Kind.START,null),new Path.Step(-20,0,0,Moves.Kind.WALK,null)),false);
        assertFalse(routes.offer("w","f","reverse",reverse,FAR,Moves.Style.NONE,100,0));
    }
    @Test void partialOnlyNoEditsBoundedStorageTtlRollbackAndImmutableCopies(){
        var routes=new SharedCorridors();var path=line(30,0);
        assertFalse(routes.offer("w","f","source",new Path(path.steps(),true),FAR,Moves.Style.NONE,100,0));
        assertTrue(routes.offer("w","f","source",line(64,0),FAR,Moves.Style.NONE,64*Moves.SPRINT,0),"long source stores a bounded incomplete prefix");
        var bad=new ArrayList<>(path.steps());var old=bad.get(1);bad.set(1,new Path.Step(old.x(),old.y(),old.z(),Moves.Kind.BREAK,new long[]{1}));
        assertFalse(routes.offer("w","f","source",new Path(bad,false),FAR,Moves.Style.NONE,100,0));
        for(int i=0;i<65;i++)offer(routes,"owner"+i,path,0);assertEquals(64,routes.size());
        var found=borrow(routes,new PathSearchTest.Grid(),Moves.Style.NONE,FAR,200);assertNotNull(found.path());
        assertThrows(UnsupportedOperationException.class,()->found.path().steps().clear());
        assertNull(routes.borrow(new PathSearchTest.Grid(),P,Moves.Style.NONE,"w","f","borrower",0,0,0,FAR,200,200).path());
        offer(routes,"later",path,250);
        assertNull(routes.borrow(new PathSearchTest.Grid(),P,Moves.Style.NONE,"w","f","borrower",0,0,0,FAR,249,200).path());
        assertEquals(0,routes.size());
    }
    @Test void aLongSourcePublishesOnly63EdgesButKeepsItsFullSourceAverageAndOwnNoiseRemoval(){
        var grid=new PathSearchTest.Grid();var path=line(90,0);var sourceStyle=new Moves.Style(1,1,1,.3,.2,71);
        var routes=new SharedCorridors();
        assertTrue(routes.offer("w","f","source",path,FAR,sourceStyle,cost(grid,P,sourceStyle,path),0));
        var borrowerStyle=new Moves.Style(.8,1.2,1,.5,.4,199);
        var found=borrow(routes,grid,borrowerStyle,new PathSearch.Goal(150,0,2,0),63);
        assertNotNull(found.path());assertEquals(64,found.path().size());assertEquals(63,found.path().last().x());
        assertFalse(found.path().complete());assertEquals(63,found.expanded());
        assertEquals(cost(grid,P,borrowerStyle,found.path()),found.cost(),1e-8,"borrower prefix price is regenerated, not copied from the full source g");
        double[] surcharge={Moves.SPRINT*.30};
        var changedPrice=new BlockGrid(){
            public int cell(int x,int y,int z){return grid.cell(x,y,z);}
            public int breakTicks(int x,int y,int z){throw new AssertionError("no mining");}
            public boolean hasBlocks(){return false;}
            public double heightCost(int y){return surcharge[0];}
        };
        assertNull(borrow(routes,changedPrice,borrowerStyle,FAR,63).path(),
                "30% prefix cost growth must fail the original full-route average bound; full 90-edge g must not masquerade as a 63-edge prefix cost");
        surcharge[0]=Moves.SPRINT*.24;
        var accepted=borrow(routes,changedPrice,borrowerStyle,FAR,63);assertNotNull(accepted.path());assertEquals(63,accepted.expanded());
        assertEquals(cost(changedPrice,P,borrowerStyle,accepted.path()),accepted.cost(),1e-8);
    }
    @Test void longSourceMetadataWorkIsBoundedAndEditsPastTheStoredPrefixAreStillRejected(){
        var routes=new SharedCorridors();var far=new PathSearch.Goal(10000,0,0,0);
        assertTrue(routes.offer("w","f","source",line(4095,0),far,Moves.Style.NONE,4095*Moves.SPRINT,0));
        var saved=borrow(routes,new PathSearchTest.Grid(),Moves.Style.NONE,far,200);assertNotNull(saved.path());assertEquals(64,saved.path().size());
        assertFalse(routes.offer("w","f","tooLong",line(4096,0),far,Moves.Style.NONE,4096*Moves.SPRINT,0));
        var bad=new ArrayList<>(line(90,0).steps());bad.set(80,new Path.Step(80,0,0,Moves.Kind.BREAK,new long[]{9}));
        assertFalse(routes.offer("w","f","lateEdit",new Path(bad,false),FAR,Moves.Style.NONE,90*Moves.SPRINT,0));
        bad.set(80,new Path.Step(80,0,0,Moves.Kind.PARKOUR,null));
        assertFalse(routes.offer("w","f","lateUnsupported",new Path(bad,false),FAR,Moves.Style.NONE,90*Moves.SPRINT,0));
    }
    @Test void geometryActuallyRejectedByStrictValidationDoesNotConsumeAnotherCorridorValidation(){
        var routes=new SharedCorridors();var saved=line(60,0);offer(routes,"source",saved,0);offer(routes,"duplicate",saved,0);
        var terrain=new PathSearchTest.Grid().set(60,-1,0,Cell.OPEN);int[] reads={0};
        var grid=new BlockGrid(){
            public int cell(int x,int y,int z){reads[0]++;return terrain.cell(x,y,z);}
            public int breakTicks(int x,int y,int z){throw new AssertionError("no edits");}
            public boolean hasBlocks(){return false;}
        };
        var strict=SharedRouteValidation.validateSegment(grid,P,Moves.Style.NONE,saved);
        assertFalse(strict.valid());assertEquals(60,strict.expanded());reads[0]=0;
        var result=routes.borrow(grid,P,Moves.Style.NONE,"w","f","borrower",0,0,0,FAR,1,123-strict.expanded(),saved);
        assertNull(result.path());assertEquals(0,result.expanded());assertEquals(0,reads[0],"already-rejected same chain must not query the world twice");
        var all=line(60,1).steps();var alternate=new Path(List.copyOf(all.subList(0,all.size()-1)),false);offer(routes,"alternate",alternate,0);
        var other=routes.borrow(grid,P,Moves.Style.NONE,"w","f","borrower",0,0,0,FAR,1,123-strict.expanded(),saved);
        assertNotNull(other.path());assertEquals(alternate.steps(),other.path().steps());assertEquals(61,other.expanded());
        assertTrue(strict.expanded()+other.expanded()<=123,"strict and alternate checks share the original grant");
    }
    @Test void anUnvalidatedOverGrantHintIsNotEvictedOrExcludedFromALaterEligibleAttempt(){
        var routes=new SharedCorridors();var path=line(30,0);offer(routes,"source",path,0);
        var tiny=routes.borrow(new PathSearchTest.Grid(),P,Moves.Style.NONE,"w","f","borrower",0,0,0,FAR,1,29,null);
        assertNull(tiny.path());assertEquals(0,tiny.expanded());
        var enough=routes.borrow(new PathSearchTest.Grid(),P,Moves.Style.NONE,"w","f","borrower",0,0,0,FAR,2,30,null);
        assertNotNull(enough.path());assertEquals(path.steps(),enough.path().steps());assertEquals(30,enough.expanded());
    }
    @Test void anOverGrantLongStrictHintDoesNotHideAShorterCorridorInTheSameCall(){
        var routes=new SharedCorridors();var longHint=line(60,0);var shortHint=line(30,0);
        offer(routes,"long",longHint,0);offer(routes,"short",shortHint,0);
        // Navigator did not validate the 60-edge strict hint: no geometry was rejected.
        var found=routes.borrow(new PathSearchTest.Grid(),P,Moves.Style.NONE,"w","f","borrower",0,0,0,FAR,1,30,null);
        assertNotNull(found.path());assertEquals(shortHint.steps(),found.path().steps());assertEquals(30,found.expanded());
        var later=routes.borrow(new PathSearchTest.Grid(),P,Moves.Style.NONE,"w","f","borrower",0,0,0,FAR,2,90,null);
        assertNotNull(later.path());assertEquals(90,later.expanded(),"an unvalidated hint stays eligible when grant becomes available");
    }
}
