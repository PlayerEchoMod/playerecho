package io.github.noncontextual.playerecho.brain.skill.mobility;

import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.data.*;
import io.github.noncontextual.playerecho.brain.skill.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Failure-of-one-approach contract through real Descend; no invented rim selector or native contact. */
class VoidExhaustedAttemptTest {
    private static final HabitView HABITS=new HabitView(){
        public double num(String key,double fallback){return switch(key){case "tier.glide","tier.armorSwap"->3;case "voidRescue.unit.elytra"->1;case "voidRescue.unit.pearl"->0;default->fallback;};}
        public String str(String key,String fallback){return fallback;}
    };
    private static final class Rig {
        final Snapshot s=new Snapshot();final List<Intent> out=new ArrayList<>();
        final Descend controller=new Descend(t->ContentRegistry.get().skill("descend").tier(String.valueOf(t)),null,null);
        final SkillRun owner=new SkillRun(controller,Purpose.DESCEND,Band.ESCAPE,0,0,null);
        final SkillContext context=new SkillContext(s,null,null,HABITS,Purpose.DESCEND,Rng.seeded(73));
        Status status;
        Rig(){
            s.self.pos=new Vec3(0,8,0);s.self.eye=new Vec3(0,9.62,0);s.self.vel=new Vec3(1,-.1,0);
            s.self.yaw=-90;s.self.pitch=0;s.self.gliding=true;s.self.hp=20;s.self.chestSlot=ItemIds.ELYTRA;
            s.inv.slots.put(ItemIds.ELYTRA,2);s.lift.flightTurnTicks=degrees->7;
            var d=s.descend;d.probed=d.glideVoid=d.wearingElytra=d.elytraUsable=true;
            d.safeAt=new Vec3(10,0,0);d.groundY=Double.NaN;d.fireworks=1;d.fireworkFlight=1;d.fireworkSlot=3;
            for(int tick=0;tick<=20;tick++)step(tick);
            assertTrue(controller.voidActive());
            s.self.pos=new Vec3(14,-5,0);s.self.eye=new Vec3(14,-3.38,0);s.self.vel=new Vec3(1,-.1,0);
            s.self.fireworkBoostLeft=0;d.rocketBoost=false;d.fireworks=0;d.fireworkSlot=-1;
            assertFalse(Ballistics.glideReach(4,6,0,1),"old platform is above the actor and has no remaining powered route");
        }
        void step(long tick){s.tick=tick;out.clear();status=controller.tick(owner,context,out::add);}
        Aim aim(){return (Aim)out.stream().filter(i->i.has(Channel.LOOK)).reduce((a,b)->b).orElseThrow().get(Channel.LOOK);}
        void body(){
            assertEquals(Status.RUNNING,status);assertTrue(controller.voidActive());
            assertTrue(s.self.gliding);assertTrue(out.stream().allMatch(i->i.owner()==owner));
            assertTrue(out.stream().anyMatch(i->i.has(Channel.LOOK)));assertTrue(out.stream().anyMatch(i->i.has(Channel.MOVE_PLANAR)));
            assertFalse(out.stream().anyMatch(i->i.get(Channel.MOUSE_R)==Button.CLICK||i.get(Channel.HOTBAR) instanceof InvOp));
        }
        Object episode() throws Exception {return field("voidLandingEpisode");}
        long started() throws Exception {return (Long)field("started");}
        Object field(String name) throws Exception {var field=Descend.class.getDeclaredField(name);field.setAccessible(true);return field.get(controller);}
    }

    @Test void exhaustedAboveActorGoalStopsItsOldTurnaroundAttemptWhileKeepingAnOwnedGlide() throws Exception {
        var r=new Rig();Object episode=r.episode();long started=r.started();
        for(int tick=21;tick<=27;tick++){
            r.s.descend.safeAt=new Vec3(10,0,0);r.step(tick);r.body();
            assertTrue(r.aim().at().x()>r.s.self.eye.x(),"a known exhausted approach must stop turning backward toward an unreachable higher platform and keep a controlled search glide");
            assertSame(episode,r.episode());assertEquals(started,r.started());
        }
    }

    @Test void aFreshLegalLowerGoalCanBeReassessedWithoutRestartingOwnerOrEpisodeBudget() throws Exception {
        var r=new Rig();Object episode=r.episode();long started=r.started();
        r.step(21);r.body();
        r.s.descend.safeAt=new Vec3(30,-15,0);
        assertTrue(Ballistics.glideReach(16,-9,0,1));
        r.step(22);r.body();
        assertTrue(r.aim().at().x()>r.s.self.eye.x());
        assertSame(episode,r.episode());assertEquals(started,r.started());
        assertEquals(0,r.s.descend.fireworks);assertEquals(0,r.s.self.fireworkBoostLeft);
    }

    @Test void anUnpoweredButReachableSurfaceBelowTheActorIsNotAnExhaustedUphillAttempt() throws Exception {
        var r=new Rig();Object episode=r.episode();long started=r.started();
        r.s.descend.safeAt=new Vec3(30,-15,0);r.step(21);r.body();
        assertTrue(r.aim().at().x()>r.s.self.eye.x());
        assertSame(episode,r.episode());assertEquals(started,r.started());
    }

    @Test void native13ActualReachableLowWindowOverridesOnlyGlideGoalAndKeepsTheOriginalEpisode() throws Exception {
        var r=new Rig();Object episode=r.episode();long started=r.started();
        Vec3 geometric=new Vec3(-7645809.5,-45,7033892.5);
        Vec3 lower=new Vec3(-7645825.5,-57,7033867.5);
        r.s.self.pos=new Vec3(-7645825.567619656,-47.614792287412115,7033891.303302355);
        r.s.self.eye=r.s.self.pos.add(new Vec3(0,1.62,0));
        r.s.self.vel=new Vec3(.09587579751598939,-.102058583173281,-.11902917221447645);
        r.s.descend.safeAt=geometric;r.s.descend.glideAlternative=lower;
        r.step(21);r.body();
        assertEquals(lower,r.field("voidGoal"),"real native2812 lower candidate must not be ignored behind the nearer unreachable upper candidate");
        assertEquals(geometric,r.s.descend.safeAt,"the original safeAt and pearl ordering remain unchanged");
        assertSame(episode,r.episode());assertEquals(started,r.started());
        r.s.self.pos=new Vec3(-7645824.900563541,-48.18899446041119,7033890.896196568);
        r.s.self.eye=r.s.self.pos.add(new Vec3(0,1.62,0));
        r.s.self.vel=new Vec3(.15652140692961095,-.12067033705131137,-.05561590406505719);
        Vec3 nextLower=new Vec3(-7645824.5,-57,7033867.5);r.s.descend.glideAlternative=nextLower;
        r.step(22);r.body();assertEquals(nextLower,r.field("voidGoal"));
        assertEquals(geometric,r.s.descend.safeAt);assertSame(episode,r.episode());assertEquals(started,r.started());
    }

    @Test void native14SlowFallingWindowStillSelectsItsCurrentLoadedLowerSurface() throws Exception {
        var r=new Rig();Object episode=r.episode();long started=r.started();
        Vec3 upper=new Vec3(-7644942.5,-43,7034125.5),lower=new Vec3(-7644941.5,-57,7034099.5);
        r.s.self.pos=new Vec3(-7644941.003265547,-47.79209079199534,7034123.5589980595);
        r.s.self.eye=r.s.self.pos.add(new Vec3(0,1.62,0));
        r.s.self.vel=new Vec3(.02908481196567006,-.2498792873076886,-.0014862844330934034);
        r.s.descend.safeAt=upper;r.s.descend.glideAlternative=lower;
        r.step(21);r.body();assertEquals(lower,r.field("voidGoal"));
        assertEquals(upper,r.s.descend.safeAt);assertSame(episode,r.episode());assertEquals(started,r.started());
    }

    @Test void actualAttachedBoostOrRemainingInventoryDoesNotStartTheExhaustedRetryPolicy() throws Exception {
        for(boolean boost:List.of(false,true)){
            var r=new Rig();Vec3 upper=r.s.descend.safeAt;
            r.s.descend.glideAlternative=new Vec3(30,-15,0);
            if(boost){r.s.descend.rocketBoost=true;r.s.self.fireworkBoostLeft=1;}else r.s.mace.rocketStock=1;
            r.step(21);
            assertEquals(upper,r.field("voidGoal"),"do not discard a powered approach solely because the actor is currently below its surface");
            assertTrue(r.controller.voidActive());
        }
    }

    @Test void anUnresolvedInheritedNativeRequestIsNotYetAnExhaustedPoweredApproach() throws Exception {
        var r=new Rig();Object episode=r.episode();long started=r.started();
        Vec3 upper=r.s.descend.safeAt,lower=new Vec3(30,-15,0);
        r.s.descend.glideAlternative=lower;
        var request=new io.github.noncontextual.playerecho.brain.skill.flight.FireworkRequest();
        request.submit(20,1,1,false);assertTrue(r.controller.inheritFireworkRequest(request));
        // Actual stock decrease is conservative evidence of possible consumption, not observed attached propulsion.
        r.s.mace.rocketStock=0;r.step(21);r.body();assertTrue(request.pending());
        assertEquals(upper,r.field("voidGoal"),"a delayed inherited click must not be classified as spent before its original ledger resolves");
        assertNull(r.field("voidFailedGoal"));assertSame(episode,r.episode());assertEquals(started,r.started());
        r.step(200);r.body();assertFalse(request.pending(),"the original ledger eventually expires without inventing more fuel");
        assertEquals(lower,r.field("voidGoal"),"after the original ledger resolves the same episode may retry its fresh loaded lower candidate");
        assertSame(episode,r.episode());assertEquals(started,r.started());
    }

    @Test void anUnreachableAlternativeDoesNotCreateATransferOrRenewTheRescue() throws Exception {
        var r=new Rig();Object episode=r.episode();long started=r.started();
        Vec3 impossible=new Vec3(1000,-6,0);r.s.descend.glideAlternative=impossible;
        r.step(21);r.body();assertNotEquals(impossible,r.field("voidGoal"));
        assertTrue(r.aim().at().x()>r.s.self.eye.x());
        assertSame(episode,r.episode());assertEquals(started,r.started());
    }
}
