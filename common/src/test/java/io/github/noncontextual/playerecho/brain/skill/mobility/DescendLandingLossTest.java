package io.github.noncontextual.playerecho.brain.skill.mobility;

import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.data.*;
import io.github.noncontextual.playerecho.brain.skill.*;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class DescendLandingLossTest {
    private static final String CHEST="minecraft:netherite_chestplate";
    private static final class Fixture {
        final Snapshot s=new Snapshot();final List<Intent> out=new ArrayList<>();
        final List<String> events=new ArrayList<>();final List<Descend.Outcome> finishes=new ArrayList<>();
        final Descend d;final SkillRun run;final SkillContext c;int starts;
        Fixture() throws Exception { this(false); }
        Fixture(boolean inheritedWing) throws Exception {
            var def=ContentRegistry.load(ContentRegistry.classpath()).skill("descend");
            HabitView habits=new HabitView(){
                public double num(String key,double fallback){return key.startsWith("tier.")?3:key.equals("descend.hesitate")?0:fallback;}
                public String str(String key,String fallback){return key.equals("descend.order")?"elytra":fallback;}
            };
            d=new Descend(t->def.tier(String.valueOf(t)),new Descend.Listener(){
                public void started(Descend.Method method,int tier,Snapshot snapshot){starts++;}
                public void finished(Descend.Method method,Descend.Outcome outcome,double loss,long ticks,Snapshot snapshot){finishes.add(outcome);}
                public void event(String what,Snapshot snapshot){events.add(what);}
            },null);
            run=new SkillRun(d,Purpose.DESCEND,Band.ESCAPE,0,0,null);
            c=new SkillContext(s,null,null,habits,Purpose.DESCEND,Rng.seeded(1));
            s.self.onGround=true;s.self.hp=20;s.self.chestSlot=inheritedWing?ItemIds.ELYTRA:CHEST;
            s.descend.wearingElytra=inheritedWing;
            s.self.pos=new Vec3(.5,20,.5);s.self.eye=new Vec3(.5,21.62,.5);
            if(!inheritedWing)s.inv.slots.put(ItemIds.ELYTRA,4);s.descend.elytraUsable=true;
            s.descend.wanted=s.descend.probed=s.descend.hasExit=s.descend.exitSolid=true;
            s.descend.exit=new Vec3(.5,20,1.5);s.descend.exitLandY=s.descend.groundY=0;
            s.descend.goal=new Vec3(10,0,0);
            for(int tick=0;tick<60;tick++){
                if(tick>=20){s.self.onGround=false;s.self.gliding=true;s.self.pos=new Vec3(.5,10,1.5);s.self.eye=new Vec3(.5,11.62,1.5);}
                tick(tick);
                if(out.stream().anyMatch(i->ItemIds.ELYTRA.equals(i.get(Channel.HOTBAR))&&i.get(Channel.MOUSE_R)==Button.CLICK)){
                    s.descend.wearingElytra=true;s.self.chestSlot=ItemIds.ELYTRA;s.inv.slots.remove(ItemIds.ELYTRA);
                    s.inv.slots.put(CHEST,4);s.descend.chestplateHotbar=4;
                }
                if(events.contains("glide"))break;
            }
            assertTrue(events.contains("glide"),"fixture must enter the real controller's GLIDE through its emitted equip request");
            assertTrue(d.active());assertEquals(1,starts);assertTrue(finishes.isEmpty());
        }
        void tick(long at){s.tick=at;out.clear();d.tick(run,c,out::add);}
        void touch(long at){s.self.onGround=true;s.self.gliding=false;tick(at);assertTrue(events.contains("swapback"));}
        void loseSupport(boolean gliding){s.self.onGround=false;s.self.gliding=gliding;s.descend.groundY=Double.NaN;}
        boolean chestClick(){return out.stream().anyMatch(i->CHEST.equals(i.get(Channel.HOTBAR))&&i.get(Channel.MOUSE_R)==Button.CLICK);}
    }
    private static void assertOwnedLandingBody(Fixture f){
        assertTrue(f.d.active());assertTrue(f.finishes.isEmpty());
        for(var channel:List.of(Channel.LOOK,Channel.MOVE_PLANAR,Channel.SNEAK))
            assertTrue(f.out.stream().anyMatch(i->i.owner()==f.run&&i.has(channel)),"receiver keeps "+channel);
        assertTrue(f.out.stream().anyMatch(i->new Move(0,0).equals(i.get(Channel.MOVE_PLANAR))));
        assertTrue(f.out.stream().anyMatch(i->Boolean.TRUE.equals(i.get(Channel.SNEAK))));
        assertFalse(f.chestClick());
    }
    @Test void inheritedWingGroundContactKeepsSameReceiverUntilNativeGlidingActuallyEnds() throws Exception {
        var f=new Fixture(true);long at=f.s.tick+1;
        f.s.self.onGround=true;f.s.self.gliding=true;f.s.self.vel=new Vec3(-1.426,0,.476);
        f.tick(at);assertOwnedLandingBody(f);
        f.tick(at+1);assertOwnedLandingBody(f);
        f.loseSupport(true);f.tick(at+2);
        assertTrue(f.d.active());assertTrue(f.finishes.isEmpty());assertEquals(1,f.starts);
        assertTrue(f.out.stream().anyMatch(i->i.owner()==f.run&&i.has(Channel.LOOK)));
    }
    @Test void inheritedWingLostSupportResetsTheConsecutiveLandingDelayWithoutRenewingTheSource() throws Exception {
        var f=new Fixture(true);long at=f.s.tick+1;f.touch(at);assertOwnedLandingBody(f);
        f.loseSupport(true);f.tick(at+1);assertTrue(f.finishes.isEmpty());
        f.touch(at+2);assertOwnedLandingBody(f);
        for(int n=3;n<30&&f.finishes.isEmpty();n++)f.tick(at+n);
        assertEquals(List.of(Descend.Outcome.LANDED),f.finishes);assertFalse(f.d.active());assertEquals(1,f.starts);
        assertFalse(f.chestClick(),"already-worn wing needs no artificial armor transaction");
    }
    @Test void inheritedWingRepeatedContactsKeepTheOriginalAbsoluteAttemptLimit() throws Exception {
        var f=new Fixture(true);long at=f.s.tick+1;f.touch(at);assertOwnedLandingBody(f);
        f.loseSupport(true);f.tick(590);f.touch(591);assertOwnedLandingBody(f);
        f.loseSupport(true);f.tick(601);
        assertEquals(List.of(Descend.Outcome.FAILED),f.finishes,"contact never renews original600tick attempt");assertEquals(1,f.starts);
    }
    @Test void oneGroundFrameThenAirMustNotSwapOffTheWingOrFinishAsLanded() throws Exception {
        var f=new Fixture();long at=f.s.tick+1;f.touch(at);f.loseSupport(true);
        for(int step=1;step<=20;step++){
            f.tick(at+step);
            assertFalse(f.chestClick(),"support vanished: a chestplate click would remove the still-needed wing");
            assertTrue(f.finishes.isEmpty(),"airborne is not landed completion");assertTrue(f.d.active());
        }
        assertEquals(1,f.starts,"resume the existing controller without beginning a new rescue");
        assertTrue(f.out.stream().anyMatch(i->i.has(Channel.LOOK)),"same run retains actual glide guidance");
    }
    @Test void lostGlideAfterTheContactReturnsToRealOpeningInputsInsteadOfArmorUse() throws Exception {
        var f=new Fixture();long at=f.s.tick+1;f.touch(at);f.loseSupport(false);f.s.self.vel=new Vec3(.1,-.3,0);
        boolean jump=false;
        for(int step=1;step<=12;step++){
            f.tick(at+step);jump|=f.out.stream().anyMatch(i->Boolean.TRUE.equals(i.get(Channel.JUMP)));
            assertFalse(f.chestClick());assertTrue(f.finishes.isEmpty());
        }
        assertTrue(jump,"the existing FALL controller must request native glider opening");assertEquals(1,f.starts);
    }
    @Test void returningToFlightDoesNotRenewTheOriginalOperationBudget() throws Exception {
        var f=new Fixture();f.touch(590);f.loseSupport(true);f.tick(591);f.tick(601);
        assertTrue(f.events.contains("cleanup"),"original 600-tick attempt budget still expires; support loss must not begin a new attempt");
        assertEquals(1,f.starts);
    }
    @Test void aRealStableGroundLandingStillSwapsTheChestplateAndFinishes() throws Exception {
        var f=new Fixture();long at=f.s.tick+1;f.touch(at);boolean swapped=false;
        for(int step=1;step<=30;step++){
            f.tick(at+step);
            if(f.chestClick()){swapped=true;f.s.descend.wearingElytra=false;f.s.self.chestSlot=CHEST;}
            if(!f.finishes.isEmpty())break;
        }
        assertTrue(swapped);assertEquals(List.of(Descend.Outcome.LANDED),f.finishes);assertFalse(f.d.active());
    }
    @Test void aSettledEmptyCursorMenuClosesBeforeAirborneGuidanceResumes() throws Exception {
        var f=new Fixture();long at=f.s.tick+1;f.touch(at);f.loseSupport(true);f.s.descend.screenOpen=true;
        f.tick(at+1);
        assertTrue(f.out.stream().anyMatch(i->InvOp.CLOSE.equals(i.get(Channel.HOTBAR))));
        assertFalse(f.chestClick());assertTrue(f.finishes.isEmpty());assertTrue(f.d.active());
        f.s.descend.screenOpen=false;f.tick(at+2);
        assertTrue(f.out.stream().anyMatch(i->i.has(Channel.LOOK)));assertTrue(f.finishes.isEmpty());assertEquals(1,f.starts);
    }
    @Test void slotLockCannotTurnSupportLossIntoAnArmorClickOrLandedSuccess() throws Exception {
        var f=new Fixture();long at=f.s.tick+1;f.touch(at);f.loseSupport(true);f.s.inv.slotLock=3;
        for(int step=1;step<=8;step++){
            f.tick(at+step);assertFalse(f.chestClick());assertTrue(f.finishes.isEmpty());assertTrue(f.d.active());
            assertTrue(f.out.stream().anyMatch(i->i.has(Channel.LOOK)&&i.owner()==f.run));
        }
        f.s.inv.slotLock=0;f.tick(at+9);assertTrue(f.finishes.isEmpty());assertEquals(1,f.starts);
    }
    @Test void aPreviouslyCompletedNativeArmorTransactionDoesNotMakeTheAirborneReceiverComplete() throws Exception {
        var f=new Fixture();long at=f.s.tick+1;f.touch(at);f.loseSupport(false);
        // A prior native transaction has settled: the wing is an actual available hotbar item, with no cursor/menu.
        f.s.descend.wearingElytra=false;f.s.self.chestSlot=CHEST;f.s.inv.slots.put(ItemIds.ELYTRA,2);
        f.s.descend.chestplateHotbar=-1;boolean requested=false;
        for(int step=1;step<=12;step++){
            f.tick(at+step);
            requested|=f.out.stream().anyMatch(i->ItemIds.ELYTRA.equals(i.get(Channel.HOTBAR))&&i.get(Channel.MOUSE_R)==Button.CLICK);
            assertTrue(f.finishes.isEmpty(),"equipment restored on an earlier support frame is not airborne completion");assertTrue(f.d.active());
        }
        assertTrue(requested,"re-equip through the existing real input controller, never force a slot swap");assertEquals(1,f.starts);
    }
}
