package io.github.noncontextual.playerecho.brain.core;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CommandGroundBlockRetryTest {
    private static final UUID ID=new UUID(3,3);
    private static final Vec3 SELF=new Vec3(0,0,0);
    private static final CommandLayer.Params P=new CommandLayer.Params(2.5,0);
    private static final CommandLayer.Leader LEADER=new CommandLayer.Leader(ID,"w",SELF,0);
    private static CommandLayer.Order step(CommandLayer c,long tick) {return c.update(tick,FormationKind.ENCIRCLE,ID,LEADER,"w",SELF,false,P);}
    private static CommandLayer nearbySettle() {
        var c=new CommandLayer(0,new CommandLayer.Home(3,.5,.5,60,0),Rng.seeded(0));c.grounded(true);
        for(int t=0;t<=120;t++)step(c,t);
        assertFalse(c.homing());assertFalse(c.returnTries.cantReturn());assertNotNull(c.stuckAt());assertEquals(-1,c.retryAt());
        return c;
    }
    @Test void aRealBlockedSignalReopensSameLevelStuckAndPersistsAfterItsObservationPulse() {
        var c=nearbySettle();c.nav(false,true,false);assertFalse(step(c,240).move());
        long due=c.retryAt();assertTrue(due>=340&&due<=419);assertTrue(c.returnTries.cantReturn());
        c.nav(false,false,false);
        for(long t=241;t<due;t++){assertFalse(step(c,t).move());assertEquals(due,c.retryAt());}
        assertTrue(step(c,due).move());assertEquals(1,c.returnRetries());assertFalse(c.returnTries.cantReturn());assertNull(c.stuckAt());
    }
    @Test void dueRetryConsumesPersistentOldEvidenceBeforeEmittingItsNewGroundMove() {
        var c=nearbySettle();c.nav(false,true,false);step(c,240);long due=c.retryAt();
        assertTrue(step(c,due).move(),"the old blocked route must not immediately fail the newly restarted command");
        assertEquals(1,c.returnRetries());assertTrue(c.homing());assertFalse(c.returnTries.cantReturn());assertNull(c.stuckAt());
    }
    @Test void ordinarySameLevelNearbySettleStillDoesNotInventARetry() {
        var c=nearbySettle();
        for(int t=121;t<1200;t++)step(c,t);
        assertFalse(c.returnTries.cantReturn());assertEquals(-1,c.retryAt());assertEquals(0,c.returnRetries());
    }
}
