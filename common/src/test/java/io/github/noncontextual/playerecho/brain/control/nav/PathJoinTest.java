package io.github.noncontextual.playerecho.brain.control.nav;

import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class PathJoinTest {
    private static Path route() {
        return new Path(List.of(new Path.Step(0,0,0,Moves.Kind.START,null),
                new Path.Step(1,0,0,Moves.Kind.BRIDGE,new long[]{Moves.pack(1,-1,0)}),
                new Path.Step(2,0,0,Moves.Kind.WALK,null),new Path.Step(3,0,0,Moves.Kind.WALK,null)),true);
    }

    @Test
    void anActorAlreadyOnTheRouteDoesNotWalkBackOrRepeatAnEarlierPlacement() {
        var original = route();
        var joined = original.from(2,0,0);
        assertNotNull(joined);
        assertTrue(joined.complete());
        assertEquals(2,joined.size());
        assertEquals(Moves.Kind.START,joined.get(0).kind());
        assertNull(joined.get(0).edits());
        assertEquals(original.last(),joined.last());
        assertEquals(4,original.size());
        assertEquals(Moves.Kind.BRIDGE,original.get(1).kind());
    }

    @Test
    void beingWithinTwoBlocksOfTheOldOriginIsInsufficientWithoutAnActualMatchingNode() {
        assertNull(route().from(0,0,1));
        assertNull(route().from(0,1,0));
        assertNotNull(route().from(0,0,0));
    }
}
