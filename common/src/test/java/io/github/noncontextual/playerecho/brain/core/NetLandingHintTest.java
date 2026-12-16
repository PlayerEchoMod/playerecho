package io.github.noncontextual.playerecho.brain.core;

import org.junit.jupiter.api.Test;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

class NetLandingHintTest {
    private static OrderView fixed(String world, Vec3 at) {
        return new OrderView(OrderView.Anchor.POINT,new CommandLayer.Leader(new UUID(0,1),world,at,0),
                OrderView.Station.FORMATION,OrderView.Gate.PASSIVE,OrderView.Scan.FIXED,null,null,0,1,null,0);
    }
    private static CommandLayer.Order order(Vec3 at) { return new CommandLayer.Order(CommandLayer.Mode.FOLLOW,at,true,false); }
    @Test void currentFormationProjectionWinsOverTheBareAnchorAndChangesWithTheActualOrder() {
        var anchor=new Vec3(50,1,0);var a=new Vec3(48,1,2);var b=new Vec3(-20,4,5);
        assertEquals(a,NetLandingHint.select("a",fixed("a",anchor),order(a),null,null));
        assertEquals(b,NetLandingHint.select("a",fixed("a",b),order(b),null,null));
    }
    @Test void anotherWorldDoesNotReuseItsCoordinatesOrAnOldOrderProjection() {
        assertNull(NetLandingHint.select("b",fixed("a",new Vec3(80,1,0)),order(new Vec3(80,1,0)),null,null));
    }
    @Test void noCurrentTaskCannotBorrowAnUnrelatedRememberedLeader() {
        assertNull(NetLandingHint.select("a",OrderView.NONE,order(new Vec3(80,1,0)),new Vec3(10,1,0),null));
    }
    @Test void authorizedLocalCallHasPriorityButNonfiniteCoordinatesAreRejected() {
        var call=new Vec3(5,1,5);
        assertEquals(call,NetLandingHint.select("a",OrderView.NONE,null,null,call));
        assertNull(NetLandingHint.select("a",OrderView.NONE,null,null,new Vec3(Double.NaN,1,0)));
    }
}
