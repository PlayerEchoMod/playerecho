package io.github.noncontextual.playerecho.brain.core;

import org.junit.jupiter.api.Test;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

class CommandRetryTest {
    private static final UUID LEADER = new UUID(3,3);
    private static final CommandLayer.Params P = new CommandLayer.Params(2.5,0);
    private static final Vec3 SELF = new Vec3(0,0,0);
    private static final CommandLayer.Leader AT = new CommandLayer.Leader(LEADER,"w",new Vec3(0,20,0),0);

    private static CommandLayer failed() {
        var c = new CommandLayer(0,new CommandLayer.Home(5,.4,.6,60,0),Rng.seeded(71));
        c.edits(false);
        for (int t=0;t<=21;t++) step(c,t,false);
        assertTrue(c.returnTries.cantReturn());
        assertTrue(c.retryAt()>21);
        return c;
    }

    private static CommandLayer.Order step(CommandLayer c,long t,boolean enemy) {
        return c.update(t,FormationKind.ENCIRCLE,LEADER,AT,"w",SELF,enemy,P);
    }

    @Test void retriesWithoutLeaderMovementAndBacksOffRepeatedFailures() {
        var c=failed();
        long first=c.retryAt();
        assertTrue(first>=121 && first<=200);
        for(long t=22;t<first;t++) { step(c,t,false); assertEquals(0,c.returnRetries()); }
        assertEquals(first,c.wakeAt());
        assertTrue(step(c,first,false).move());
        assertEquals(1,c.returnRetries());
        assertFalse(c.returnTries.cantReturn());
        for(long t=first+1;t<=first+22;t++) step(c,t,false);
        long second=c.retryAt();
        assertTrue(second>=first+221 && second<=first+300,"second failure backs off: "+second);
        assertTrue(step(c,second,false).move());
        assertEquals(2,c.returnRetries());
        for(long t=second+1;t<=second+22;t++) step(c,t,false);
        assertTrue(c.retryAt()>=second+421 && c.retryAt()<=second+500);
    }

    @Test void heldUnitsAndCombatDoNotRestartTheFailedFollow() {
        var c=failed();
        long due=c.retryAt();
        c.hold(true);
        step(c,due+1,false);
        assertEquals(0,c.returnRetries());
        assertEquals(-1,c.retryAt());
        c.hold(false);
        step(c,due+2,false);
        long next=c.retryAt();
        step(c,next,true);
        assertEquals(0,c.returnRetries());
        assertEquals(-1,c.retryAt());
        assertEquals(CommandLayer.Mode.ENGAGE,c.mode());
    }

    @Test void airborneOrQueuedUnitsWaitBeforeRestarting() {
        var c=failed();
        long due=c.retryAt();
        c.grounded(false);
        step(c,due,false);
        assertEquals(0,c.returnRetries());
        c.grounded(true);
        c.nav(true,false,false);
        step(c,due+1,false);
        assertEquals(0,c.returnRetries());
        c.nav(false,false,false);
        assertTrue(step(c,due+2,false).move());
        assertEquals(1,c.returnRetries());
    }

    @Test void anUnknownDimensionDoesNotReuseTheFailedAnchor() {
        var c=failed();
        var order=c.update(c.retryAt()+1,FormationKind.ENCIRCLE,LEADER,null,"other",SELF,false,P);
        assertNull(order.dest());
        assertEquals(0,c.returnRetries());
        assertEquals(-1,c.retryAt());
    }

    @Test void unsafeFallbackCleanupDoesNotEraseTheRetryPause() {
        var c=new CommandLayer(0,new CommandLayer.Home(5,.4,.6,60,0),Rng.seeded(71));
        c.spots((x,y,z)->false);
        c.nav(false,true,false);
        step(c,0,false);
        c.nav(false,false,false);
        assertFalse(step(c,1,false).move());
        long due=c.retryAt();
        assertTrue(due>1);
        for(long t=2;t<due;t++) { assertFalse(step(c,t,false).move()); assertEquals(0,c.returnRetries()); }
        assertTrue(step(c,due,false).move());
        assertEquals(1,c.returnRetries());
    }

    @Test void ordinaryNearbySameLevelSettlingDoesNotStartARetryLoop() {
        var c=new CommandLayer(0,new CommandLayer.Home(3,.5,.5,60,0),Rng.seeded(0));
        var leader=new CommandLayer.Leader(LEADER,"w",SELF,0);
        for(int t=0;t<1200;t++)c.update(t,FormationKind.ENCIRCLE,LEADER,leader,"w",SELF,false,P);
        assertFalse(c.homing());
        assertFalse(c.returnTries.cantReturn());
        assertEquals(-1,c.retryAt());
        assertEquals(0,c.returnRetries());
    }
}
