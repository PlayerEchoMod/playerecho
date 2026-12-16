package io.github.noncontextual.playerecho.brain.control.nav;

import org.junit.jupiter.api.Test;
import java.util.ArrayList;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class SharedRouteValidationTest {
    private static Path route(Path.Step... steps){return new Path(List.of(steps),true);}
    private static Path.Step start(int x,int y,int z){return new Path.Step(x,y,z,Moves.Kind.START,null);}
    private static Path.Step step(int x,int y,int z,Moves.Kind kind){return new Path.Step(x,y,z,kind,null);}
    private static final Path LINE=route(start(0,0,0),step(1,0,0,Moves.Kind.WALK),step(2,0,0,Moves.Kind.WALK));
    private static SharedRouteValidation.Result validate(BlockGrid grid,Path path){return SharedRouteValidation.validate(grid,PathSearchTest.P,Moves.Style.NONE,path);}

    @Test void validatesOnlyTheSavedEdgesWithNoEditingOrSearchAndCountsEveryExpansion() {
        var terrain=new PathSearchTest.Grid();
        var grid=new BlockGrid(){
            public int cell(int x,int y,int z){return terrain.cell(x,y,z);}
            public int breakTicks(int x,int y,int z){throw new AssertionError("validation must never request mining");}
            public boolean hasBlocks(){throw new AssertionError("validation must never request construction");}
            public boolean occupied(int x,int y,int z){throw new AssertionError("edit-enabled expansion must not run");}
        };
        assertEquals(new SharedRouteValidation.Result(true,2),validate(grid,LINE));
        var shortcut=route(start(0,0,0),step(2,0,0,Moves.Kind.WALK));
        assertEquals(new SharedRouteValidation.Result(false,1),validate(grid,shortcut),"no search may connect a missing saved edge");
        var wrongKind=route(start(0,0,0),step(1,0,0,Moves.Kind.ASCEND));
        assertEquals(new SharedRouteValidation.Result(false,1),validate(grid,wrongKind));
    }
    @Test void currentDangerBrokenSupportAndHeadroomInvalidateAnOldRouteImmediately() {
        var g=new PathSearchTest.Grid();assertTrue(validate(g,LINE).valid());
        g.set(2,0,0,Cell.AVOID);assertEquals(new SharedRouteValidation.Result(false,2),validate(g,LINE));
        g.set(2,0,0,Cell.OPEN).set(1,-1,0,Cell.OPEN);assertEquals(new SharedRouteValidation.Result(false,1),validate(g,LINE));
        g.set(1,-1,0,Cell.SOLID).set(1,1,0,Cell.SOLID);assertEquals(new SharedRouteValidation.Result(false,1),validate(g,LINE));
        g.set(1,1,0,Cell.OPEN);assertTrue(validate(g,LINE).valid());
        g.set(0,-1,0,Cell.OPEN);assertEquals(new SharedRouteValidation.Result(false,0),validate(g,LINE),"an unsupported start cannot be borrowed");
    }
    @Test void actualSweptClearanceTerminalAndReservationChecksRemainBinding() {
        var terrain=new PathSearchTest.Grid();boolean[] sweep={true},terminal={false},reserved={false};
        var grid=new BlockGrid(){
            public int cell(int x,int y,int z){return terrain.cell(x,y,z);}
            public int breakTicks(int x,int y,int z){return NO_BREAK;}
            public boolean hasBlocks(){return false;}
            public boolean walkClear(int x,int y,int z,int nx,int nz){return sweep[0];}
            public boolean transitionClear(int x,int y,int z,int nx,int ny,int nz){return sweep[0];}
            public boolean terminal(int x,int y,int z){return terminal[0]&&x==1;}
            public boolean reserved(int x,int z){return reserved[0]&&x==1;}
        };
        assertTrue(validate(grid,LINE).valid());sweep[0]=false;assertEquals(new SharedRouteValidation.Result(false,1),validate(grid,LINE));
        sweep[0]=true;terminal[0]=true;assertEquals(new SharedRouteValidation.Result(false,0),validate(grid,LINE));
        terminal[0]=false;reserved[0]=true;assertEquals(new SharedRouteValidation.Result(false,0),validate(grid,LINE));
        var startsInPortal=route(start(1,0,0),step(2,0,0,Moves.Kind.WALK));
        terminal[0]=true;reserved[0]=false;assertEquals(new SharedRouteValidation.Result(false,0),validate(grid,startsInPortal));
    }
    @Test void theBorrowersOwnFallLimitAndContinuousLadderRulesAreUsed() {
        var high=new PathSearchTest.Grid().box(0,0,0,0,3,0,Cell.SOLID);
        var drop=route(start(0,4,0),step(1,0,0,Moves.Kind.DESCEND));
        assertEquals(new SharedRouteValidation.Result(false,1),validate(high,drop));
        assertEquals(new SharedRouteValidation.Result(true,1),SharedRouteValidation.validate(high,PathSearchTest.P.withMaxFall(4),Moves.Style.NONE,drop));
        var ladder=new PathSearchTest.Grid().box(1,0,0,1,2,0,Cell.SOLID).box(0,0,0,0,2,0,Cell.OPEN|Cell.CLIMB);
        var climb=route(start(0,0,0),step(0,1,0,Moves.Kind.CLIMB),step(0,2,0,Moves.Kind.CLIMB),step(0,3,0,Moves.Kind.CLIMB),step(1,3,0,Moves.Kind.WALK));
        assertEquals(new SharedRouteValidation.Result(true,4),validate(ladder,climb));
        ladder.set(0,1,0,Cell.OPEN);assertEquals(new SharedRouteValidation.Result(false,2),validate(ladder,climb));
    }
    @Test void existingAscentsAndDescentsValidateWithoutAnyConstruction() {
        var g=new PathSearchTest.Grid().set(1,0,0,Cell.SOLID);
        var stairs=route(start(0,0,0),step(1,1,0,Moves.Kind.ASCEND),step(2,0,0,Moves.Kind.DESCEND));
        assertEquals(new SharedRouteValidation.Result(true,2),validate(g,stairs));
    }
    @Test void syntaxAndSizeRejectionsSpendNoExpansionBudget() {
        var g=new PathSearchTest.Grid();
        assertEquals(new SharedRouteValidation.Result(false,0),validate(g,new Path(LINE.steps(),false)));
        assertEquals(new SharedRouteValidation.Result(false,0),validate(g,route(start(0,0,0))));
        var huge=new ArrayList<Path.Step>();huge.add(start(0,0,0));for(int x=1;x<65;x++)huge.add(step(x,0,0,Moves.Kind.WALK));
        assertEquals(new SharedRouteValidation.Result(false,0),validate(g,new Path(huge,true)));
        assertEquals(new SharedRouteValidation.Result(true,63),validate(g,new Path(List.copyOf(huge.subList(0,64)),true)),"the maximum accepted path spends exactly one expansion per edge");
        for(var kind:new Moves.Kind[]{Moves.Kind.BRIDGE,Moves.Kind.PILLAR,Moves.Kind.STAIR,Moves.Kind.BREAK,Moves.Kind.PARKOUR,Moves.Kind.SWIM})
            assertEquals(new SharedRouteValidation.Result(false,0),validate(g,route(start(0,0,0),step(1,0,0,kind))));
        assertEquals(new SharedRouteValidation.Result(false,0),validate(g,route(start(0,0,0),new Path.Step(1,0,0,Moves.Kind.WALK,new long[]{1}))));
        assertEquals(new SharedRouteValidation.Result(false,0),validate(g,route(step(0,0,0,Moves.Kind.WALK),step(1,0,0,Moves.Kind.WALK))));
    }
}
