package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.move.BridgeQueue;
import io.github.noncontextual.playerecho.brain.control.nav.BlockGrid;
import io.github.noncontextual.playerecho.brain.control.nav.Cell;
import io.github.noncontextual.playerecho.brain.control.nav.Moves;
import io.github.noncontextual.playerecho.brain.control.nav.Path;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class BridgeQueueTest {
    private static final String WORLD = "minecraft:overworld", OTHER = "twilightforest:twilight_forest";
    private final UUID me = new UUID(0,1), worker = new UUID(0,2);

    @BeforeEach void reset() { BridgeQueue.clear(); }
    @AfterEach void clear() { BridgeQueue.clear(); }

    private static BlockGrid grid(boolean completed) {
        return new BlockGrid() {
            public int cell(int x,int y,int z) {
                return y<0 && (completed || z!=0 || x!=2 && x!=3) ? Cell.SOLID : Cell.OPEN;
            }
            public int breakTicks(int x,int y,int z) { return NO_BREAK; }
            public boolean hasBlocks() { return true; }
        };
    }

    private static Path route() {
        return new Path(List.of(new Path.Step(0,0,0,Moves.Kind.START,null),
                new Path.Step(1,0,0,Moves.Kind.WALK,null),
                new Path.Step(2,0,0,Moves.Kind.BRIDGE,new long[]{Moves.pack(2,-1,0)}),
                new Path.Step(3,0,0,Moves.Kind.BRIDGE,new long[]{Moves.pack(3,-1,0)}),
                new Path.Step(3,0,1,Moves.Kind.WALK,null),
                new Path.Step(3,0,2,Moves.Kind.WALK,null),
                new Path.Step(3,0,3,Moves.Kind.WALK,null)),true);
    }

    @Test void aLaterMergeIntoABusyBridgeDoesNotPreventBuildingTheFreeSideApproach() {
        BridgeQueue.claim(WORLD,worker,3,-1,4,3,0,3,100);
        assertEquals(-1,BridgeQueue.blockingStep(WORLD,grid(false),me,route(),0,0,16,100));
    }

    @Test void theFirstUnfinishedPlacementStillQueuesWhenItsOwnWorksiteIsBusy() {
        BridgeQueue.claim(WORLD,worker,2,-1,0,2,0,1,100);
        assertTrue(BridgeQueue.blockingStep(WORLD,grid(false),me,route(),0,0,16,100)>=0);
    }

    @Test void anAlreadyBuiltApproachStillQueuesBeforeTheBusyMerge() {
        BridgeQueue.claim(WORLD,worker,3,-1,4,3,0,3,100);
        assertEquals(5,BridgeQueue.blockingStep(WORLD,grid(true),me,route(),0,0,16,100));
    }

    @Test void aDepartedBuilderDoesNotLeaveAPermanentWait() {
        BridgeQueue.claim(WORLD,worker,3,-1,4,3,0,3,100);
        assertEquals(-1,BridgeQueue.blockingStep(WORLD,grid(true),me,route(),0,0,16,111));
    }

    @Test void aBuilderInAnotherDimensionCannotBlockTheSameCoordinatesHere() {
        BridgeQueue.claim(OTHER,worker,3,-1,4,3,0,3,100);
        assertNull(BridgeQueue.blocker(WORLD,me,3,0,3,100));
        assertNotNull(BridgeQueue.blocker(OTHER,me,3,0,3,100));
    }

    @Test void buildersAtTheSameCoordinatesInDifferentDimensionsKeepBothClaims() {
        BridgeQueue.claim(WORLD,worker,3,-1,4,3,0,3,100);
        BridgeQueue.claim(OTHER,me,3,-1,4,3,0,3,100);
        assertTrue(BridgeQueue.claimedByOther(WORLD,me,3,0,3,100));
        assertTrue(BridgeQueue.claimedByOther(OTHER,worker,3,0,3,100));
    }

    @Test void changingDimensionStartsANewNarrowBridgeQueue() {
        assertEquals(100,BridgeQueue.narrowSince(WORLD,me,100));
        assertEquals(101,BridgeQueue.narrowSince(OTHER,me,101));
        assertEquals(Integer.MAX_VALUE,BridgeQueue.narrowSinceOf(WORLD,me,101));
        assertEquals(101,BridgeQueue.narrowSinceOf(OTHER,me,101));
    }

    @Test void aTravellingBuilderReleasesItsOldDimensionClaim() {
        BridgeQueue.claim(WORLD,worker,3,-1,4,3,0,3,100);
        BridgeQueue.claim(OTHER,worker,8,-1,4,8,0,3,101);
        assertNull(BridgeQueue.blocker(WORLD,me,3,0,3,101));
        assertNotNull(BridgeQueue.blocker(OTHER,me,8,0,3,101));
    }

    @Test void renewingTheSameNearbyWorksiteKeepsTheCandidateValidButExpirationDoesNot() {
        BridgeQueue.claim(WORLD,worker,3,-1,4,3,0,3,100);
        var previous=BridgeQueue.blocker(WORLD,me,3,0,3,100);
        BridgeQueue.claim(WORLD,worker,3,-1,5,3,0,4,109);
        assertTrue(BridgeQueue.stillBlocking(WORLD,previous,115));
        assertFalse(BridgeQueue.stillBlocking(WORLD,previous,120));
    }

    @Test void releasingTheWorksiteInvalidatesTheCandidateBeforeItsOldTimestampExpires() {
        BridgeQueue.claim(WORLD,worker,3,-1,4,3,0,3,100);
        var previous=BridgeQueue.blocker(WORLD,me,3,0,3,100);
        BridgeQueue.release(worker);
        assertFalse(BridgeQueue.stillBlocking(WORLD,previous,101));
    }

    @Test void aReplacementAtTheSameSiteDoesNotKeepTheOriginalWorkersCandidateAlive() {
        BridgeQueue.claim(WORLD,worker,3,-1,4,3,0,3,100);
        var previous=BridgeQueue.blocker(WORLD,me,3,0,3,100);
        BridgeQueue.release(worker);
        BridgeQueue.claim(WORLD,new UUID(0,3),3,-1,4,3,0,3,101);
        assertFalse(BridgeQueue.stillBlocking(WORLD,previous,101));
    }

    @Test void theSameWorkerAtADifferentWorksiteOrDimensionInvalidatesTheOldCandidate() {
        BridgeQueue.claim(WORLD,worker,3,-1,4,3,0,3,100);
        var previous=BridgeQueue.blocker(WORLD,me,3,0,3,100);
        assertFalse(BridgeQueue.stillBlocking(OTHER,previous,100));
        BridgeQueue.claim(WORLD,worker,30,-1,4,30,0,3,101);
        assertFalse(BridgeQueue.stillBlocking(WORLD,previous,101));
        BridgeQueue.claim(OTHER,worker,3,-1,4,3,0,3,102);
        assertFalse(BridgeQueue.stillBlocking(WORLD,previous,102));
    }

}
