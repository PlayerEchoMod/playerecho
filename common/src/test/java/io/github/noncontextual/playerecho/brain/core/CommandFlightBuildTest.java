package io.github.noncontextual.playerecho.brain.core;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CommandFlightBuildTest {
    private CommandLayer layer() { return new CommandLayer(0,new CommandLayer.Home(5,.4,.6,60,0),Rng.seeded(71)); }
    @Test void remoteUsableFlightKeepsPriorityButNearTravelBuildsDespiteHavingWings() {
        var c=layer();
        c.flightPreference(true,true,true,true); assertFalse(c.groundEdits());
        c.flightPreference(false,true,true,true); assertTrue(c.groundEdits());
    }
    @Test void missingRocketMissingRouteOrExhaustedFlightAttemptsEachPermitGroundFallback() {
        var c=layer();
        c.flightPreference(true,false,true,true); assertTrue(c.groundEdits());
        c.flightPreference(true,true,false,true); assertTrue(c.groundEdits());
        c.flightPreference(true,true,true,false); assertTrue(c.groundEdits());
    }
    /** W5-MACE-1 */
    @Test void maceChaseWithoutUsableFlightEditsLikeAnyOtherColumn() {
        var c=layer();
        c.flightPreference(false,false,false,false);
        assertTrue(c.groundEdits(),"no rockets, no wind: the chase may pillar / dig");
        c.flightPreference(true,false,true,true);
        assertTrue(c.groundEdits(),"flight wanted but nothing to fly with");
        c.flightPreference(true,true,false,true);
        assertTrue(c.groundEdits(),"flight route blocked");
        c.flightPreference(true,true,true,true);
        assertFalse(c.groundEdits(),"M0 chose a routed flight: no building underneath it");
    }
    @Test void nearHighCommandRemainsGroundNavigableRatherThanWaitingForeverForFlight() {
        var c=layer();var leader=new UUID(3,3);
        var at=new CommandLayer.Leader(leader,"w",new Vec3(0,20,0),0);
        c.lift(true);c.flightPreference(false,true,true,true);
        CommandLayer.Order order=null;
        for(int tick=0;tick<=21;tick++){
            c.edits(c.groundEdits());
            order=c.update(tick,FormationKind.ENCIRCLE,leader,at,"w",Vec3.ZERO,false,new CommandLayer.Params(2.5,0));
        }
        assertFalse(c.wantsLift());assertFalse(c.returnTries.cantReturn());assertTrue(order.move());
    }
}
