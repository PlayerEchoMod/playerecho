package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.skill.flight.FireworkRequest;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.skill.*;
import org.junit.jupiter.api.Test;
import java.util.ArrayList;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

/** Actual ElytraFlight outputs and real arbitration; native feedback is supplied separately from grants. */
class ElytraFireworkRequestTest {
    private static final int REPORT_WINDOW = 4;
    static final class CountingRng implements Rng {
        final Rng inner=Rng.seeded(52);int calls;
        public double nextDouble(){calls++;return inner.nextDouble();}public float nextFloat(){calls++;return inner.nextFloat();}
        public int nextInt(int n){calls++;return inner.nextInt(n);}public long nextLong(){calls++;return inner.nextLong();}
        public boolean nextBoolean(){calls++;return inner.nextBoolean();}public double nextGaussian(){calls++;return inner.nextGaussian();}
    }
    static final class Rig {
        final MaceSkillsTest f=new MaceSkillsTest();final CountingRng rng=new CountingRng();
        final ElytraFlight flight=new ElytraFlight(f.tiers);
        final SkillRun run=new SkillRun(new FollowLift(f.tiers,null),Purpose.APPROACH,Band.MAIN,0,0,Situation.IDLE);
        final SkillContext c=new SkillContext(f.s,null,null,f.h,Purpose.APPROACH,rng);
        ElytraFlight.Out status;
        final List<String> events=new ArrayList<>();
        Rig(){
            flight.listener((what,snapshot)->events.add(what));
            f.h.override("tier.glide",1);f.h.override("tier.firework",1);
            f.s.self.onGround=false;f.s.self.gliding=true;f.s.self.pos=new Vec3(0,5,0);f.s.self.eye=new Vec3(0,6.62,0);f.s.self.pitch=0;
            f.s.mace.wearingElytra=true;f.s.mace.chestHotbar=-1;f.s.mace.fireworks=f.s.mace.rocketStock=64;
            var t=f.s.target();t.pos=new Vec3(50,0,0);t.eye=new Vec3(50,1.62,0);t.dist=50;
            flight.beginAirborne(c);
        }
        boolean click(){return f.out.stream().anyMatch(i->i.get(Channel.MOUSE_R)==Button.CLICK);}
        long tick(){long at=f.s.tick;f.out.clear();status=flight.tick(run,c,f.out::add);f.s.tick++;f.s.report.reset();return at;}
        long first(){for(int i=0;i<60;i++){long at=tick();if(click())return at;}throw new AssertionError("no first rocket request: "+events);}
    }
    private static void assertNoRocket(Rig r) {
        assertFalse(r.flight.fireworkRequest().pending(), r.events.toString());
        assertFalse(r.f.out.stream().anyMatch(i -> i.get(Channel.MOUSE_R) == Button.CLICK
                && new HotbarSlot(r.f.s.mace.firework).equals(i.get(Channel.HOTBAR))), r.events.toString());
    }

    @Test void maceFireworksOffLeavesWindTakeoffButNotRocketTakeoff() {
        var f = new MaceSkillsTest();
        f.s.mace.wind = -1;
        assertTrue(ElytraFlight.takeoffPossible(f.s, f.ctx));
        f.h.override("firework.mace", 0);
        assertFalse(ElytraFlight.takeoffPossible(f.s, f.ctx));
        f.s.mace.wind = 6;
        assertTrue(ElytraFlight.takeoffPossible(f.s, f.ctx));
        assertEquals(-1, ElytraFlight.flight(f.s, f.h));
    }

    @Test void maceFireworksOffSkipsFlatDiagonalAndTwoStageClimbs() {
        for (var variant : List.of(ElytraFlight.Variant.FLAT, ElytraFlight.Variant.DIAG, ElytraFlight.Variant.STEEP)) {
            var r = new Rig();
            if (variant != ElytraFlight.Variant.FLAT) {
                r.f.h.override("tier.glide", 3); r.f.h.override("tier.firework", 3);
                r.f.h.override("firework.afterLift", 1);
                r.f.h.override("elytra.steepScale", variant == ElytraFlight.Variant.STEEP ? 1 : 0);
                r.f.s.mace.chestHotbar = 4;
                r.f.s.self.pitch = -85;
                if (variant == ElytraFlight.Variant.STEEP) {
                    var t = r.f.s.target();
                    t.pos = new Vec3(6,0,0); t.eye = new Vec3(6,1.62,0); t.dist = Math.hypot(6,5);
                }
            }
            r.flight.beginAirborne(r.c);
            long firstRocket = r.first();
            assertEquals(variant, r.flight.variant());
            assertTrue(r.flight.fireworkRequest().pending(), r.events.toString());
            r.f.h.override("firework.mace", 0);
            r.flight.beginAirborne(r.c);
            for (long i = 0; i <= firstRocket; i++) {
                r.tick();
                assertNoRocket(r);
            }
            assertEquals(ElytraFlight.Variant.NONE, r.flight.variant());
            assertEquals("dive", r.flight.phase());
        }
    }

    @Test void maceFireworksOffKeepsRediveAndGlideGuidanceEvenDuringAnOlderBoost() {
        var down = chained();
        down.f.h.override("firework.mace", 0);
        down.flight.beginRedive(down.c, down.f.s.tick); down.tick();
        assertEquals("dive", down.flight.phase());
        assertTrue(down.f.out.stream().anyMatch(i -> i.has(Channel.LOOK)));
        assertNoRocket(down);

        var glide = plannedBoost();
        glide.f.h.override("firework.mace", 0);
        glide.flight.beginFromGlide(glide.c); glide.tick();
        assertEquals("dive", glide.flight.phase());
        assertTrue(glide.f.out.stream().anyMatch(i -> i.has(Channel.LOOK)));
        assertNoRocket(glide);
    }

    @Test void deniedUseWithSuccessfulLookAndMoveRetriesWithoutDependingOnWholeRunDenials(){
        var r=new Rig();long first=r.first();var intents=new ArrayList<>(r.f.out);
        IntentOwner blocker=new IntentOwner(){public Band band(){return Band.REFLEX;}public int regOrder(){return 0;}public void denied(Intent i){}};
        intents.add(Intent.of(blocker).put(Channel.HOTBAR,new HotbarSlot(2)).put(Channel.MOUSE_R,Button.RELEASE));
        var arb=new Arbiter();arb.resolve(first,intents,List.of(r.run,blocker));
        assertTrue(arb.granted().stream().anyMatch(i->i.owner()==r.run&&i.has(Channel.LOOK)));
        assertTrue(arb.granted().stream().anyMatch(i->i.owner()==r.run&&i.has(Channel.MOVE_PLANAR)));
        assertFalse(arb.granted().stream().anyMatch(i->i.owner()==r.run&&i.get(Channel.MOUSE_R)==Button.CLICK));
        r.run.deniedTicks=0; // A successful sibling intent may reset the run-level counter in normal scheduling.
        for(int i=1;i<REPORT_WINDOW;i++){r.tick();assertFalse(r.click());}
        assertEquals(first+REPORT_WINDOW,r.tick());assertTrue(r.click());assertFalse(r.flight.firedFirework());
    }
    @Test void aGrantedClickClearedBeforeNativeExecutionStillRetriesInsteadOfLockingForever(){
        var r=new Rig();long first=r.first();var arb=new Arbiter();arb.resolve(first,r.f.out,List.of(r.run));
        assertTrue(arb.granted().stream().anyMatch(i->i.get(Channel.MOUSE_R)==Button.CLICK));
        // Input-stage takeover clears that granted action: neither inventory nor propulsion reports an execution.
        for(int i=1;i<REPORT_WINDOW;i++){r.tick();assertFalse(r.click());}
        r.tick();assertTrue(r.click());assertFalse(r.flight.firedFirework());
    }
    @Test void consumptionThenDelayedBoostNeverDuplicatesAndNormalBoostEndDrawsItsGapOnlyOnce(){
        var r=new Rig();r.first();int before=r.rng.calls;
        r.f.s.report.consumed=ItemIds.ROCKET;r.f.s.mace.rocketStock=63;r.tick();assertTrue(r.flight.firedFirework());assertFalse(r.click());
        for(int i=0;i<10;i++){r.tick();assertFalse(r.click());assertEquals(before,r.rng.calls,"waiting for an executed rocket must not redraw gaps");}
        r.f.s.self.fireworkBoostLeft=1;for(int i=0;i<4;i++){r.tick();assertFalse(r.click());assertEquals(before,r.rng.calls);}
        r.f.s.self.fireworkBoostLeft=0;r.tick();int afterGap=r.rng.calls;assertTrue(afterGap>before,"boost ending samples the existing firework.gap");
        boolean next=r.click();for(int i=0;i<40&&!next;i++){r.tick();next=r.click();assertEquals(afterGap,r.rng.calls,"one sampled gap is held across decision frames");}
        assertTrue(next,"normal successful sequence must eventually request the next rocket");
    }
    @Test void phaseExitAndNewBeginCannotKeepTheOldRequestOrLongMaxGate(){
        var r=new Rig();r.first();var target=r.f.s.target();r.f.s.targets.clear();r.tick();assertEquals(ElytraFlight.Out.RECOVER,r.status);assertFalse(r.click());
        r.f.s.targets.add(target);r.flight.beginAirborne(r.c);r.first();assertTrue(r.click());
        r.flight.cancelFirework();r.flight.beginAirborne(r.c);r.first();assertTrue(r.click());
    }

    private static long boosts(Rig r){return r.events.stream().filter("boost"::equals).count();}
    /** Find a geometry accepted by the actual planner, without forcing its private phase or verdict. */
    private static Rig plannedBoost(){
        for(int height:new int[]{12,20,30})for(int distance:new int[]{12,20,32})for(int pitch:new int[]{15,30,45}){
            var r=new Rig();r.f.h.override("tier.glide",2);r.f.h.override("tier.firework",2);r.f.h.override("dive.boost.use",1);
            r.f.s.self.pos=new Vec3(0,height,0);r.f.s.self.eye=new Vec3(0,height+1.62,0);r.f.s.self.vel=new Vec3(.8,-.2,0);
            r.f.s.self.yaw=-90;r.f.s.self.pitch=pitch;r.f.s.self.fireworkBoostLeft=1;
            var target=r.f.s.target();target.pos=new Vec3(distance,0,0);target.eye=new Vec3(distance,1.62,0);target.dist=Math.hypot(height,distance);
            r.flight.beginFromGlide(r.c);r.tick();
            if(r.click()&&boosts(r)==1&&r.flight.phase().equals("dive"))return r;
        }
        throw new AssertionError("no actual planned-dive geometry emitted the intentional added rocket while an older boost was active");
    }
    private static Rig chained(){
        var r=new Rig();r.f.h.override("tier.glide",3);r.f.h.override("tier.firework",3);r.f.h.override("tier.armorSwap",3);r.f.h.override("dive.boost.use",0);
        r.f.s.self.pos=new Vec3(0,12,0);r.f.s.self.eye=new Vec3(0,13.62,0);r.f.s.self.vel=new Vec3(.1,-.8,0);r.f.s.self.yaw=-90;r.f.s.self.pitch=79;
        var target=r.f.s.target();target.pos=new Vec3(2,0,0);target.eye=new Vec3(2,1.62,0);target.dist=12;
        r.flight.beginRedive(r.c,r.f.s.tick);r.tick();
        assertTrue(r.events.contains("firework chain down"),"actual REDIVE must reach its tier-three steep chain request: "+r.events);
        return r;
    }
    private static long chains(Rig r){return r.events.stream().filter("firework chain down"::equals).count();}
    @Test void plannedExtraRocketKeepsItsIntentionalOldBoostPathButAPendingClickCannotSwallowGuidance(){
        var r=plannedBoost();assertTrue(r.click());
        r.tick();assertFalse(r.click(),"the old boost alone is not confirmation of the added pending rocket");
        assertTrue(r.f.out.stream().anyMatch(i->i.has(Channel.LOOK)),"pending fire=false must fall through to actual planned guidance: "+r.events);
        assertEquals("dive",r.flight.phase());
    }
    @Test void failedPlannedBoostReservationIsReturnedSoTheRealOneBoostBudgetCanRetry(){
        var r=plannedBoost();long sent=r.f.s.tick-1;
        for(int i=1;i<REPORT_WINDOW;i++){r.tick();assertEquals(1,boosts(r));}
        assertEquals(sent+REPORT_WINDOW,r.tick());
        assertEquals(2,boosts(r),"failed first click must not exhaust planned()'s one-boost quota: "+r.events);
    }
    @Test void consumedPlannedBoostKeepsItsBudgetSpentAndDoesNotEmitAnotherAddedRocket(){
        var r=plannedBoost();r.f.s.report.consumed=ItemIds.ROCKET;r.f.s.mace.rocketStock=63;r.tick();
        assertTrue(r.flight.firedFirework());
        for(int i=0;i<8;i++){r.tick();assertEquals(1,boosts(r),"a confirmed added rocket must never refund its quota: "+r.events);}
    }
    @Test void failedChainDownReservationIsRestoredOnlyForTheCurrentSteepChain(){
        var r=chained();long sent=r.f.s.tick-1;
        for(int i=1;i<REPORT_WINDOW;i++){r.tick();assertEquals(1,chains(r));}
        assertEquals(sent+REPORT_WINDOW,r.tick());assertEquals(2,chains(r),r.events.toString());
    }
    @Test void aCompletedChainKeepsItsReservationAndDoesNotFireAgainWhenTheBoostEnds(){
        var r=chained();r.f.s.report.consumed=ItemIds.ROCKET;r.f.s.mace.rocketStock=63;r.f.s.self.fireworkBoostLeft=1;r.tick();
        for(int i=0;i<5;i++){r.tick();assertEquals(1,chains(r));}
        r.f.s.self.fireworkBoostLeft=0;for(int i=0;i<5;i++){r.tick();assertEquals(1,chains(r));}
    }
    @Test void chainPendingRetiresAcrossActualSwapPhaseAndANewRediveGetsAFreshRequest(){
        var r=chained();r.f.s.mace.chestHotbar=1;
        r.f.s.target().pos=Vec3.ZERO;r.f.s.target().eye=new Vec3(0,1.62,0);r.f.s.target().dist=4.5;
        r.f.s.self.pos=new Vec3(0,4.5,0);r.f.s.self.eye=new Vec3(0,6.12,0);r.f.s.self.vel=new Vec3(0,-1.6,0);
        r.tick();assertEquals("swap",r.flight.phase(),r.events.toString());
        r.f.s.self.pos=new Vec3(0,12,0);r.f.s.self.eye=new Vec3(0,13.62,0);r.f.s.self.vel=new Vec3(.1,-.8,0);
        r.f.s.target().pos=new Vec3(2,0,0);r.f.s.target().eye=new Vec3(2,1.62,0);r.f.s.target().dist=12;r.f.s.mace.chestHotbar=-1;
        for(int i=0;i<10;i++){r.tick();assertEquals(1,chains(r),"expired old chain cannot revive after SWAP: "+r.events);}
        r.flight.beginRedive(r.c,r.f.s.tick);r.tick();assertEquals(2,chains(r),"new REDIVE must clear the old MAX/pending gate: "+r.events);
    }
}
