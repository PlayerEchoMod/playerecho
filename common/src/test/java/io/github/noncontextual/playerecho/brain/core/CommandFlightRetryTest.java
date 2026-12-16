package io.github.noncontextual.playerecho.brain.core;

import org.junit.jupiter.api.Test;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

class CommandFlightRetryTest {
    private static final UUID ID=new UUID(4,4);
    private static CommandLayer command(long seed) {
        return new CommandLayer(0,new CommandLayer.Home(5,.4,.6,60,0),Rng.seeded(seed));
    }
    private static CommandLayer.Order step(CommandLayer c,long tick,Vec3 leader,boolean enemy) {
        return c.update(tick,FormationKind.ENCIRCLE,ID,new CommandLayer.Leader(ID,"w",leader,0),"w",Vec3.ZERO,enemy,new CommandLayer.Params(2.5,0));
    }

    @Test void oneMissImmediatelyResumesGroundTravelForHighAndFlatDestinations() {
        for(Vec3 leader:new Vec3[]{new Vec3(80,0,0),new Vec3(0,20,0)}){
            var c=command(71); c.flightTask(new Object());
            c.flightPreference(true,true,true,true); c.edits(false);
            step(c,0,leader,false); c.travelFailed(1);
            assertTrue(c.groundEdits()); c.edits(c.groundEdits());
            long due=c.flightRetryAt(); assertTrue(due>=101 && due<=180);
            for(long t=2;t<due;t++){
                assertFalse(c.flightRetryAllowed(t));
                assertTrue(step(c,t,leader,false).move(),"flight waiting must keep the ordinary order moving");
            }
            assertTrue(c.flightRetryAllowed(due)); assertEquals(-1,c.retryAt());
            assertEquals(0,c.returnRetries());
        }
    }

    @Test void sameTaskCannotRefreshTheDeadlineAndNewTaskCanClearIt() {
        var c=command(71); Object task=new Object(); c.flightTask(task); c.travelFailed(1);
        long due=c.flightRetryAt();
        for(int i=0;i<100;i++){c.flightTask(task); assertEquals(due,c.flightRetryAt());}
        c.flightTask(new Object()); assertTrue(c.flightRetryAllowed(2)); assertEquals(-1,c.flightRetryAt());
        c.travelFailed(3); assertTrue(c.flightRetryAt()>=103 && c.flightRetryAt()<=182);
    }

    @Test void eachMissBacksOffButTheFourthStillHasAnExpiry() {
        var c=command(71); c.flightTask(new Object()); long now=0;
        for(int i=0;i<5;i++){
            c.travelFailed(now); long due=c.flightRetryAt();
            long delay=due-now; int base=100<<Math.min(2,i);
            assertTrue(delay>=base && delay<base+80);
            assertFalse(c.flightRetryAllowed(due-1)); assertTrue(c.flightRetryAllowed(due)); now=due+1;
        }
    }

    @Test void successClearsTheBackoffAndAMissedFlightLetsCombatBuild() {
        var c=command(71);c.travelFailed(0);c.travelFailed(200);c.travelArrived();
        assertEquals(-1,c.flightRetryAt()); c.travelFailed(500);
        assertTrue(c.flightRetryAt()>=600 && c.flightRetryAt()<680);
        assertTrue(c.groundEdits(),"W5-MACE-1");
        assertEquals(CommandLayer.Mode.ENGAGE,step(c,501,new Vec3(80,0,0),true).mode());
    }

    @Test void differentUnitPhasesStaggerFlightRetriesWithoutExtraRng() {
        var a=command(71);var b=command(72);a.travelFailed(0);b.travelFailed(0);
        assertNotEquals(a.flightRetryAt(),b.flightRetryAt());
        long draws=Rng.DRAWS[0]; long due=a.flightRetryAt();
        assertEquals(due,a.wakeAt()); a.flightRetryAllowed(due); a.flightTask(null);
        assertEquals(draws,Rng.DRAWS[0],"retry scheduling and eligibility must not draw another random value");
        step(a,due,new Vec3(80,0,0),false);
        assertEquals(-1,a.flightRetryAt(),"expired wake deadlines must not keep the unit awake forever");
    }
}
