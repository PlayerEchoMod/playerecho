package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.core.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Regression for the formerly budget-denied common states; still not native orbit acceptance. */
class LoiterExpiryBudgetCharacterizationTest {
    private static boolean forecast(FlightLoiterTest fixture,double speed,double pitch,boolean boost) throws Exception {
        var s=fixture.f.s;s.self.vel=new Vec3(0,0,speed);s.self.fireworkBoostLeft=boost?1:0;
        var method=FlightContinuation.class.getDeclaredMethod("forecastBody",Snapshot.class,OrbitCourse.Course.class,FlightEnvelope.Budget.class,boolean.class);
        method.setAccessible(true);return (boolean)method.invoke(fixture.c,s,new OrbitCourse.Course(s.self.pos,0,pitch,24,true),new FlightEnvelope.Budget(),false);
    }
    @Test void commonStraightBoostStatesAreUsableInAClearWorldWithoutIncreasingTheBudget() throws Exception {
        for(double speed:new double[]{.35,.5,.65,.8,1,1.3,1.5}){
            var fixture=new FlightLoiterTest();int before=fixture.checks;
            assertTrue(forecast(fixture,speed,0,true),"speed="+speed);
            assertEquals(NetFlightSafety.TICKS,fixture.checks-before);
        }
    }
    @Test void correspondingUnpoweredStatesFitAndASlowUpwardBoostStateCanStillFit() throws Exception {
        for(double speed:new double[]{.35,.5,.65,.8,1,1.3,1.5}){
            var fixture=new FlightLoiterTest();int before=fixture.checks;
            assertTrue(forecast(fixture,speed,0,false));assertTrue(fixture.checks-before<=NetFlightSafety.MAX_SAMPLES);
        }
        var slow=new FlightLoiterTest();int before=slow.checks;
        assertTrue(forecast(slow,.35,-15,true));assertTrue(slow.checks-before<=NetFlightSafety.MAX_SAMPLES);
    }
}
