package io.github.noncontextual.playerecho.brain;

import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.skill.mace.FlightContinuation;
import java.util.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Real Brain skip/tick and real source controllers; the host supplies distance and due-event facts. */
class FlightContinuationLodTest {
    @BeforeEach void attention() { Attention.params = io.github.noncontextual.playerecho.brain.data.ContentRegistry.get().attention(); }

    static final class Host implements BrainHost {
        final FlightContinuationMountTest.Host flight;
        boolean due;int backfills;
        Host(FlightContinuation.Source source){flight=new FlightContinuationMountTest.Host(source);}
        public String name(){return flight.name();}public Prep prepare(){return flight.prepare();}
        public void fail(RuntimeException e){flight.fail(e);}
        public List<Mount> skills(){return flight.skills();}
        public void snapshot(Snapshot s,long tick){flight.snapshot(s,tick);}
        public void flush(IntentSink out){flight.flush(out);}
        public void write(List<Intent> grants){flight.write(grants);}
        // Mirrors the host's new continuation exemption and its existing Descend/due exemptions.
        public boolean far(){return !flight.continuation.active()&&!flight.descend.active()&&!due;}
        public void backfill(){backfills++;}
    }
    static void decide(Brain b,long tick){b.tick(tick,new long[6],false);}
    static void step(Brain b,Host h,long tick){if(b.skip(tick,true))h.backfill();else decide(b,tick);}

    @Test void everyActualOwnedSourceDecidesOnEveryPhaseDuringOrbit(){
        for(var source:FlightContinuation.Source.values())for(int phase=0;phase<4;phase++){
            var h=new Host(source);h.flight.loiterMode=true;var b=new Brain(h);b.phase=phase;
            for(int n=0;n<=4;n++)decide(b,n);
            assertEquals(FlightContinuation.Mode.LOITER,h.flight.continuation.mode(),"source="+source);
            Object owner=h.flight.grants.stream().filter(i->i.has(Channel.LOOK)).findFirst().orElseThrow().owner();
            for(int n=5;n<=12;n++){
                assertFalse(b.skip(n,true),"owned flight skipped source="+source+" phase="+phase+" tick="+n);
                step(b,h,n);h.flight.assertBody();
                assertTrue(h.flight.grants.stream().allMatch(i->i.owner()==owner));
            }
            assertEquals(0,h.backfills);assertNull(h.flight.failed);
        }
    }
    @Test void groundStillUsesExactlyOneOfFourPhases(){
        for(int phase=0;phase<4;phase++){
            var h=new Host(FlightContinuation.Source.DIRECT);h.flight.afterLanding=true;
            var b=new Brain(h);b.phase=phase;assertFalse(b.skip(0,true));decide(b,0);
            for(int n=1;n<=16;n++){
                assertEquals(((n+phase)&3)!=0,b.skip(n,true),"ground phase="+phase+" tick="+n);
                step(b,h,n);
            }
            assertFalse(h.flight.continuation.active());assertEquals(12,h.backfills);assertNull(h.flight.failed);
        }
    }
    @Test void realReceiverHandoffKeepsItsExistingExemptionThenLandingRestoresLod(){
        for(var source:List.of(FlightContinuation.Source.AIR,FlightContinuation.Source.DIRECT)){
            var h=new Host(source);var b=new Brain(h);
            for(int n=0;n<=4;n++)decide(b,n);
            h.flight.voidHazard=true;int n=5;
            for(;n<40&&h.flight.continuation.active();n++){
                assertFalse(b.skip(n,true));step(b,h,n);
            }
            assertFalse(h.flight.continuation.active(),"real Descend grants must detach source="+source);
            for(var channel:List.of(Channel.LOOK,Channel.MOVE_PLANAR))
                assertTrue(h.flight.grants.stream().anyMatch(i->i.has(channel)
                        &&i.owner() instanceof io.github.noncontextual.playerecho.brain.skill.SkillRun r&&r.skill.id().equals(h.flight.descend.id())));
            h.flight.afterLanding=true;h.flight.voidHazard=false;
            for(int end=n+30;n<end;n++)decide(b,n);
            assertFalse(h.flight.continuation.active());assertFalse(h.flight.descend.active());assertNull(h.flight.failed);
            int skipped=0;for(int end=n+4;n<end;n++)if(b.skip(n,true))skipped++;
            assertEquals(3,skipped,"finished grounded source returns to original phase cadence");
        }
    }
    @Test void dueEventStillBypassesGroundLodWithoutPermanentlyChangingPhase(){
        var h=new Host(FlightContinuation.Source.DIRECT);h.flight.afterLanding=true;
        var b=new Brain(h);b.phase=0;decide(b,0);
        assertTrue(b.skip(1,true));h.due=true;assertFalse(b.skip(1,true));step(b,h,1);
        h.due=false;assertTrue(b.skip(2,true));assertFalse(b.skip(4,true));
        assertFalse(b.skip(2,false),"global LOD off remains unconditional");assertNull(h.flight.failed);
    }
}
