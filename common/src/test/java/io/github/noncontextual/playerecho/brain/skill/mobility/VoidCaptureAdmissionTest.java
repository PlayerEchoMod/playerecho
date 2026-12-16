package io.github.noncontextual.playerecho.brain.skill.mobility;

import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.control.AimModel;
import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.data.*;
import io.github.noncontextual.playerecho.brain.skill.*;
import io.github.noncontextual.playerecho.brain.skill.flight.TravelGlide;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Sampled native8 boundary states through real Descend. No private phase injection or native-landing claim. */
class VoidCaptureAdmissionTest {
    private static final HabitView HABITS = new HabitView() {
        public double num(String key,double fallback) { return switch(key) {
            case "tier.glide", "tier.armorSwap" -> 3;
            case "voidRescue.unit.elytra" -> 1;
            case "voidRescue.unit.pearl" -> 0;
            default -> fallback;
        }; }
        public String str(String key,String fallback) { return fallback; }
    };
    private static AimModel motor(boolean direct) {
        return new AimModel(new AimModel.Params(1, direct ? 2 : 1.7, 10, .06,
                direct ? .15 : .06, direct ? .06 : .02, direct ? 2.5 : 1, direct ? 4 : 1,
                direct ? 8 : 3, .15, .6, 10,
                direct ? .7998194536322987 : 1.0403375300944644,
                AimModel.quantum(direct ? .4610801468060123 : .3933459697875647)), Rng.seeded(1));
    }
    private static final class Rig {
        final Snapshot s = new Snapshot();
        final List<Intent> out = new ArrayList<>();
        final Descend controller;
        final SkillRun owner;
        final SkillContext context;
        long observedTick;
        Rig(boolean direct) {
            controller = new Descend(t -> ContentRegistry.get().skill("descend").tier(String.valueOf(t)), null, null);
            owner = new SkillRun(controller, Purpose.DESCEND, Band.ESCAPE, 0, 0, null);
            context = new SkillContext(s, null, null, HABITS, Purpose.DESCEND, Rng.seeded(73));
            var motor = motor(direct);
            assertEquals(direct ? 4 : 5, motor.turnTicks(30));
            assertEquals(direct ? 6 : 7, motor.turnTicks(90));
            s.lift.flightTurnTicks = motor::turnTicks;
            s.self.pos = new Vec3(-20,-4,0); s.self.eye = s.self.pos.add(new Vec3(0,1.62,0));
            s.self.vel = new Vec3(.1,-.1,0); s.self.yaw = -90; s.self.pitch = -10;
            s.self.gliding = true; s.self.hp = 20; s.self.chestSlot = ItemIds.ELYTRA;
            s.inv.slots.put(ItemIds.ELYTRA,2); s.mace.fireworkFlight = 1;
            var d=s.descend; d.probed=d.glideVoid=d.wearingElytra=d.elytraUsable=true;
            d.safeAt=Vec3.ZERO; d.groundY=Double.NaN; d.fireworkSlot=3; d.fireworks=1; d.fireworkFlight=1;
            for(long tick=340;tick<=368;tick++) step(tick);
            assertTrue(controller.voidActive(), "enter through the real rescue decision before replaying boundary snapshots");
            s.self.fireworkBoostLeft=1; s.descend.rocketBoost=true; s.descend.fireworks=0;
            step(369);
        }
        void frame(long tick,Vec3 pos,Vec3 velocity,float yaw,float pitch) {
            // Native8 logs cadence=1. Sparse selected snapshots are not a slower native decision motor.
            for(long missing=observedTick+1;missing<tick;missing++)step(missing);
            s.self.pos=pos; s.self.eye=pos.add(new Vec3(0,1.62,0)); s.self.vel=velocity;
            s.self.yaw=yaw; s.self.pitch=pitch; step(tick);
        }
        void step(long tick) { observedTick=tick; s.tick=tick; out.clear(); controller.tick(owner,context,out::add); }
        Aim aim() { return (Aim)out.stream().filter(i->i.has(Channel.LOOK)).reduce((a,b)->b).orElseThrow().get(Channel.LOOK); }
        double requestedPitch() { var v=aim().at().sub(s.self.eye); return Ballistics.pitchTo(v.x(),v.y(),v.z()); }
        TravelGlide model() throws Exception {
            var field=Descend.class.getDeclaredField("voidTravel"); field.setAccessible(true); return (TravelGlide)field.get(controller);
        }
        void controlled() {
            assertTrue(controller.voidActive()); assertTrue(out.stream().allMatch(i->i.owner()==owner));
            assertTrue(out.stream().anyMatch(i->i.has(Channel.MOVE_PLANAR)));
            assertTrue(out.stream().anyMatch(i->i.has(Channel.LOOK)));
            assertFalse(out.stream().anyMatch(i->i.get(Channel.MOUSE_R)==Button.CLICK), "the one rescue rocket is already consumed");
        }
    }
    private static void belowAir(Rig r) {
        // native373 snapshot: relative to the logged platform safeAt; eye angles precede this frame's native motor write.
        r.frame(373,new Vec3(2.800000012,-.941798659,-.833799437),
                new Vec3(-.719474116,.842004195,.266279334),74.49809f,-28.546003f);
    }
    @Test void boostedBelowToAboveCrossingMustEnterMotorAwareApproachBeforePassingTheSmallPlatform() {
        var r=new Rig(false); belowAir(r); r.controlled();
        assertTrue(r.s.self.pos.y()<0 && r.s.self.vel.y()>0 && r.s.self.fireworkBoostLeft>0);
        assertTrue(r.aim().steady(), "baseline excludes this powered rising frame solely because it is still below the platform plane");
    }
    @Test void aCompletedHeightPlaneTraceWithMissOutsideTheWholeFiveByFivePlatformCannotAuthorizeDive() throws Exception {
        var r=new Rig(false); belowAir(r);
        // native378 snapshot: the now-behind platform requires approximately 166 degrees of yaw reversal.
        r.frame(378,new Vec3(-1.645859372,2.854317711,.685423482),
                new Vec3(-1.538031290,.434104959,.281553433),81.261604f,-10.543127f);
        r.controlled(); var course=r.model().steer(r.s,Vec3.ZERO);
        assertTrue(course.complete(), "reproduce mathematical height-plane completion, not native contact");
        // 2.5 is this real fixture's platform half width; .3 is the player body half width, not a new policy radius.
        assertTrue(course.miss()>Math.sqrt(2)*2.8, "the prediction must miss even the most generous whole-platform/player-footprint diagonal");
        assertTrue(r.requestedPitch()<=0, "keep active steering/reapproach instead of requesting an irreversible descent on a known missed surface");
    }
    @Test void directNativeSuccessfulApproachRemainsControlledAndCanStillRequestDescent() {
        var r=new Rig(true);
        // native2773 snapshot translated to the DIRECT platform, eleven boost observations after first actual propulsion.
        r.frame(380,new Vec3(-9.430799441,.539784782,1.723041891),
                new Vec3(1.313837696,.485179877,-.914959032),-124.27149f,-16.763493f);
        r.controlled(); assertTrue(r.aim().steady());
        assertTrue(r.requestedPitch()>0, "the observed straight inbound DIRECT case must retain an actual descent option");
    }

    @Test void anAlreadyDescendingInwardApproachKeepsItsDescentButPassedFootingsDoNot() {
        var inbound=new Rig(true);
        inbound.frame(374,new Vec3(0,3,-8),new Vec3(0,-.3,.8),0,15);
        inbound.controlled();assertTrue(inbound.requestedPitch()>0);
        var behind=new Rig(true);
        behind.frame(374,new Vec3(0,3,1),new Vec3(0,-.3,1),0,15);
        behind.controlled();assertTrue(behind.requestedPitch()<=0);
        var justPassed=new Rig(true);
        justPassed.frame(374,new Vec3(0,3,1e-9),new Vec3(0,-.3,1),0,15);
        justPassed.controlled();assertTrue(justPassed.requestedPitch()<=0);
    }

    @Test void horizontalNearRestAndVerticalOnlyStatesKeepFiniteOwnedFlightControl() {
        for(double horizontal:List.of(0.0,1e-12)){
            var r=new Rig(true);
            r.frame(374,new Vec3(0,3,-8),new Vec3(horizontal,-.3,0),0,15);
            r.controlled();assertTrue(Double.isFinite(r.requestedPitch()));assertTrue(r.requestedPitch()<=0);
        }
    }

    @Test void poweredEarlyApproachCannotRequestADownwardSideCollisionBelowThePlane() {
        var r=new Rig(false);belowAir(r);r.controlled();
        assertTrue(r.aim().steady());assertTrue(r.requestedPitch()<=0);
    }

    @Test void boostedButDescendingBelowThePlaneRetainsItsOriginalAscentGuidance() {
        var r=new Rig(false);
        r.frame(374,new Vec3(0,-4,-3),new Vec3(0,-.2,.2),0,-20);
        r.controlled();assertFalse(r.aim().steady());assertTrue(r.requestedPitch()<0);
    }

    @Test void deepRisingBoostWithMoreThanAMotorWindowBeforeThePlaneRetainsAscent() {
        var r=new Rig(false);
        r.frame(374,new Vec3(0,-30,-3),new Vec3(0,.1,.2),0,-20);
        r.controlled();assertFalse(r.aim().steady());assertTrue(r.requestedPitch()<0);
    }

    @Test void unboostedBelowPlaneFlightKeepsItsExistingOneRocketAscentRequest() {
        var r=new Rig(false);r.s.self.fireworkBoostLeft=0;r.s.descend.rocketBoost=false;
        r.s.descend.fireworks=1;r.s.mace.rocketStock=1;
        r.frame(380,new Vec3(0,-30,-20),new Vec3(0,.1,.1),0,-30);
        assertTrue(r.controller.voidActive());assertFalse(r.aim().steady());assertTrue(r.requestedPitch()<0);
        boolean requested=r.out.stream().anyMatch(i->i.owner()==r.owner&&i.get(Channel.MOUSE_R)==Button.CLICK);
        for(int elapsed=1;elapsed<=12&&!requested;elapsed++){
            r.step(380+elapsed);requested=r.out.stream().anyMatch(i->i.owner()==r.owner&&i.get(Channel.MOUSE_R)==Button.CLICK);
        }
        assertTrue(requested,"existing powered ascent request remains available after its original rocket gap; this is not native consumption proof");
    }
}
