package io.github.noncontextual.playerecho.brain.skill.idle;

import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.core.Dist;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import org.junit.jupiter.api.Test;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import static org.junit.jupiter.api.Assertions.*;

class TravelDriftTest {
    @Test void olderGaitConfigurationWithoutDriftRemainsUsable() {
        var drift = new TravelDrift(TravelDrift.Params.of(null), 42);
        for (int tick = 0; tick < 600; tick++) {
            var offset = drift.tick(tick, true);
            assertEquals(0, offset.yaw(), 0);
            assertEquals(0, offset.pitch(), 0);
        }
    }

    private static TravelDrift.Params params() {
        return new TravelDrift.Params(new Dist.Fixed(100),new Dist.Fixed(60),3.5,1.5);
    }
    @Test void lowFrequencyBoundedSmoothPulsesWithIndividualVariation() {
        var a=new TravelDrift(params(),42);var b=new TravelDrift(params(),43);
        double maxStep=0;int pulses=0;boolean raised=false,different=false;
        TravelDrift.Offset prev=TravelDrift.Offset.ZERO;
        for(int t=0;t<3000;t++) {
            var x=a.tick(t,true);var y=b.tick(t,true);
            assertTrue(Math.abs(x.yaw())<=3.5 && Math.abs(x.pitch())<=1.5);
            maxStep=Math.max(maxStep,Math.abs(x.yaw()-prev.yaw()));
            boolean active=Math.abs(x.yaw())>1e-8;
            if(active&&!raised)pulses++;
            raised=active;different|=!x.equals(y);prev=x;
        }
        assertTrue(maxStep<0.2,"no sudden random turns: "+maxStep);
        assertTrue(pulses>=15 && pulses<=20,"bounded low-frequency pulse count: "+pulses);
        assertTrue(different);
    }
    @Test void unsafeAndDiscontinuousTicksDiscardThePulseWithoutResumingIt() {
        var d=new TravelDrift(params(),4);
        for(int t=0;t<125;t++)d.tick(t,true);
        assertNotEquals(TravelDrift.Offset.ZERO,d.tick(125,true));
        assertEquals(TravelDrift.Offset.ZERO,d.tick(126,false));
        for(int t=127;t<227;t++)assertEquals(TravelDrift.Offset.ZERO,d.tick(t,true));
        for(int t=227;t<230;t++)d.tick(t,true);
        assertNotEquals(TravelDrift.Offset.ZERO,d.tick(230,true));
        assertEquals(TravelDrift.Offset.ZERO,d.tick(500,true));
    }
    private static Snapshot safe() {
        var s=new Snapshot();s.self.travelGazeSafe=true;s.self.onGround=true;
        s.host.marching=true;s.host.navLookFree=true;return s;
    }
    @Test void everyCombatOrUnsafeMovementGateSuppressesDrift() {
        assertFalse(TravelDrift.safe(new Snapshot()));assertTrue(TravelDrift.safe(safe()));
        List<Consumer<Snapshot>> cases=List.of(s->s.self.travelGazeSafe=false,s->s.self.onGround=false,
                s->s.self.inWater=true,s->s.self.climbing=true,s->s.self.gliding=true,s->s.self.vehicle=true,
                s->s.self.usingItem=true,s->s.self.hurtTime=1,s->s.self.freshHit=true,
                s->s.targets.add(new Snapshot.EnemyView()),s->s.idle.enemyNear=true,
                s->s.compose.escape=true,s->s.compose.moveHigh=true,s->s.host.opening=true);
        for(var change:cases) {var s=safe();change.accept(s);assertFalse(TravelDrift.safe(s));}
    }
    @Test void composeUsesOnlyLookAndPreservesItsExistingRandomStream() {
        var enabled=new ComposeDrive();var disabled=new ComposeDrive();
        var a=safe();var b=safe();b.self.travelGazeSafe=false;
        var h=ComposeDriveTest.habit(Map.of("compose.march.glanceGap",1e15,"idle.shieldSeed",12345.0));
        var ar=Rng.seeded(9);var br=Rng.seeded(9);
        var ac=new SkillContext(a,null,null,h,null,ar);var bc=new SkillContext(b,null,null,h,null,br);
        var ao=new SkillRun(enabled,null,Band.BASELINE,20,0,null);var bo=new SkillRun(disabled,null,Band.BASELINE,20,0,null);
        int looks=0;List<Intent> intents=new ArrayList<>();
        for(int t=0;t<3000;t++) {
            a.tick=b.tick=t;intents.clear();enabled.tick(ao,ac,intents::add);
            disabled.tick(bo,bc,it->fail("unsafe ground must not drift"));
            for(var it:intents) {assertEquals(java.util.Set.of(Channel.LOOK),it.channels());looks++;}
        }
        assertTrue(looks>0);assertEquals(br.nextLong(),ar.nextLong(),"new drift cannot consume compose's established RNG");
        assertNotNull(ContentRegistry.get().skill("gait").json.getAsJsonObject("travelDrift"));
    }
}
