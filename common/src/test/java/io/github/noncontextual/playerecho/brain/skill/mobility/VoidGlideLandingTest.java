package io.github.noncontextual.playerecho.brain.skill.mobility;

import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.data.*;
import io.github.noncontextual.playerecho.brain.skill.*;
import io.github.noncontextual.playerecho.brain.skill.flight.TravelGlide;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** Controller/motor-model regressions only. No pure sample stands in for actual native landing. */
class VoidGlideLandingTest {
    private static final class Habits implements HabitView {
        public double num(String key,double fallback){return switch(key){case "tier.glide","tier.armorSwap"->3;case "voidRescue.unit.elytra"->1;case "voidRescue.unit.pearl"->0;default->fallback;};}
        public String str(String key,String fallback){return fallback;}
    }
    private static final class Flight {
        final Snapshot s=new Snapshot();final List<Intent> out=new ArrayList<>();
        final Descend descend;final SkillRun owner;final SkillContext context;
        boolean requestedRocket;
        Flight(double goalX,int motor,boolean boost) throws Exception {
            var def=ContentRegistry.load(ContentRegistry.classpath()).skill("descend");
            descend=new Descend(t->def.tier(String.valueOf(t)),null,null);
            owner=new SkillRun(descend,Purpose.DESCEND,Band.ESCAPE,0,0,null);
            context=new SkillContext(s,null,null,new Habits(),Purpose.DESCEND,Rng.seeded(73));
            s.self.pos=new Vec3(0,8,0);s.self.eye=new Vec3(0,9.62,0);s.self.vel=new Vec3(1.5,.5,0);
            s.self.yaw=-90;s.self.pitch=-20;s.self.onGround=false;s.self.gliding=true;s.self.hp=20;s.self.chestSlot=ItemIds.ELYTRA;
            s.self.fireworkBoostLeft=boost?1:0;s.mace.fireworkFlight=1;s.mace.rocketStock=8;
            s.lift.flightTurnTicks=degrees->motor;s.inv.slots.put(ItemIds.ELYTRA,2);
            var d=s.descend;d.probed=d.glideVoid=d.wearingElytra=d.elytraUsable=true;d.safeAt=new Vec3(goalX,0,0);
            d.groundY=Double.NaN;d.fireworkSlot=3;d.fireworks=8;d.fireworkFlight=1;
        }
        void step(long tick){s.tick=tick;out.clear();descend.tick(owner,context,out::add);requestedRocket|=out.stream().anyMatch(i->i.get(Channel.MOUSE_R)==Button.CLICK);}
        void warm(){for(int tick=0;tick<=20;tick++)step(tick);assertTrue(descend.voidActive());}
        Aim aim(){return (Aim)out.stream().filter(i->i.has(Channel.LOOK)).reduce((a,b)->b).orElseThrow().get(Channel.LOOK);}
        double requestedPitch(){var delta=aim().at().sub(s.self.eye);return Ballistics.pitchTo(delta.x(),delta.y(),delta.z());}
        TravelGlide model() throws Exception {var field=Descend.class.getDeclaredField("voidTravel");field.setAccessible(true);return (TravelGlide)field.get(descend);}
    }
    @Test void crossingANearSmallPlatformDoesNotHardSwitchToAnUnmodelledEightyNineDegreeDive() throws Exception {
        var f=new Flight(2,12,true);f.warm();
        assertTrue(f.aim().steady(),"the shared landing guide uses the normal native steady-look motor");
        assertTrue(f.requestedPitch()<=70.000001&&f.requestedPitch()>=-25.000001);
        assertTrue(f.descend.active());assertTrue(f.s.self.gliding);assertFalse(f.s.self.onGround);
        assertTrue(f.out.stream().allMatch(i->i.owner()==f.owner));
        assertFalse(f.requestedRocket,"above-plane landing guidance must not restart propulsion");
    }
    @Test void slowerActualMotorBeginsSharedApproachBeforeTheLegacyFiveTickDistance() throws Exception {
        var fast=new Flight(50,1,false);var slow=new Flight(50,20,false);fast.warm();slow.warm();
        assertFalse(fast.aim().steady(),"fast motor remains on the unchanged distant flight branch here");
        assertTrue(slow.aim().steady(),"slow actual turning moves this otherwise identical request into modelled landing guidance");
        assertTrue(50>slow.s.self.vel.horizontalLength()*5+1,"this test must be outside the old fixed window");
    }
    @Test void belowThePlatformTheExistingActualFlightSlotAndPoweredAscentRemainAvailable() throws Exception {
        var f=new Flight(20,12,false);f.s.self.pos=new Vec3(0,-4,0);f.s.self.eye=new Vec3(0,-2.38,0);f.s.self.vel=new Vec3(.1,-.1,0);f.warm();
        assertTrue(f.requestedRocket,"a controller propulsion request remains possible below the platform; this is not a native-use assertion");
        assertFalse(f.aim().steady());assertTrue(f.descend.voidActive());
    }
    @Test void equalFreshProbeObjectsDoNotRestartTheEpisodeCadenceOrResidualBoostEstimate() throws Exception {
        var f=new Flight(2,12,true);f.warm();double before=f.model().approachDistance(f.s);
        f.s.descend.safeAt=new Vec3(2,0,0);f.step(21);
        assertTrue(f.model().approachDistance(f.s)<before,"a fresh Vec3 instance is not a fresh flight or boost lifetime");
        assertTrue(f.aim().steady());
    }
    @Test void aDifferentFreshLegalProbeGoalIsStillHonouredInsteadOfLockingUnverifiedOldTerrain() throws Exception {
        var f=new Flight(2,12,false);f.warm();assertTrue(f.aim().at().x()>f.s.self.eye.x());
        f.s.descend.safeAt=new Vec3(-2,0,0);f.step(21);
        assertTrue(f.aim().at().x()<f.s.self.eye.x());assertTrue(f.descend.voidActive());
    }
    @Test void theSharedPredictionKeepsItsExistingWorkBoundAndDoesNotDeclareTouchdown() throws Exception {
        var f=new Flight(2,12,true);f.warm();
        long draws=Rng.DRAWS[0];var result=f.model().steer(f.s,f.s.descend.safeAt);
        assertTrue(result.steps()<=TravelGlide.MAX_STEPS);assertEquals(draws,Rng.DRAWS[0]);
        for(int tick=21;tick<=28;tick++)f.step(tick);
        assertTrue(f.descend.active());assertTrue(f.descend.voidActive());assertEquals(Descend.Method.ELYTRA,f.descend.method());
        assertFalse(f.out.stream().anyMatch(i->i.get(Channel.HOTBAR) instanceof InvOp),"mathematical course completion is not native contact or equipment permission");
    }
}
