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
            f.s.self.onGround=false;f.s.self.gliding=true;at(1,0);f.s.self.pitch=-60;
            f.h.override("firework.afterLift",1);f.h.override("elytra.steepScale",1);f.h.override("dive.boost.use",1);
            f.s.mace.wearingElytra=true;f.s.mace.chestHotbar=4;f.s.mace.fireworks=f.s.mace.rocketStock=64;
            var t=f.s.target();t.pos=new Vec3(50,0,0);t.eye=new Vec3(50,1.62,0);t.dist=50;
            flight.beginAirborne(c);
        }
        void at(double y,double vy){f.s.self.pos=new Vec3(0,y,0);f.s.self.eye=new Vec3(0,y+1.62,0);f.s.self.vel=new Vec3(.5,vy,0);}
        boolean chest(){return f.out.stream().anyMatch(i->i.get(Channel.MOUSE_R)==Button.CLICK&&new HotbarSlot(4).equals(i.get(Channel.HOTBAR)));}
        boolean click(){return f.out.stream().anyMatch(i->i.get(Channel.MOUSE_R)==Button.CLICK);}
        long tick(){long at=f.s.tick;f.out.clear();status=flight.tick(run,c,f.out::add);f.s.tick++;f.s.report.reset();return at;}
        long first(){for(int i=0;i<60;i++){long at=tick();if(click())return at;}throw new AssertionError("no first rocket request: "+events);}
    }
    private static void assertNoRocket(Rig r) {
        assertFalse(r.flight.fireworkRequest().pending(), r.events.toString());
        assertFalse(r.f.out.stream().anyMatch(i -> i.get(Channel.MOUSE_R) == Button.CLICK
                && new HotbarSlot(r.f.s.mace.firework).equals(i.get(Channel.HOTBAR))), r.events.toString());
    }

    private static Rig roofed() {
        Rig r = new Rig();
        var s = r.f.s;
        r.f.h.override("firework.mace", 1);
        r.f.h.override("dive.cruiseAbove", 13.2);
        s.need = Need.FIGHT;
        r.at(12, 0);
        s.self.eye = new Vec3(0, 12.4, 0);
        s.mace.headroom = 2.6;
        s.mace.groundY = s.mace.targetGroundY = 0;
        var t = s.target();
        t.pos = new Vec3(50, 13, 0);
        t.eye = new Vec3(50, 13.4, 0);
        t.gliding = true;
        t.onGround = t.inReach = t.crosshair = false;
        r.flight.beginFromGlide(r.c);
        return r;
    }

    @Test void ordinaryPursuitDoesNotRepurchaseHeightBeyondTheRoof() {
        var r = roofed();
        var s = r.f.s;
        assertNull(r.flight.scores(s, r.f.h).climb());
        for (int i = 0; i < 5; i++) {
            r.tick();
            assertEquals("dive", r.flight.phase());
            assertNoRocket(r);
        }
        s.mace.headroom = MaceView.HEADROOM_OPEN;
        assertNotNull(r.flight.scores(s, r.f.h).climb());
        r.first();
        assertTrue(r.flight.fireworkRequest().pending());
    }

    @Test void theSameLowRoofCanStillLeaveHeightOverADescendingTarget() {
        var r = roofed();
        r.f.s.target().estVel = new Vec3(0, -.3, 0);
        r.first();
        assertTrue(r.flight.fireworkRequest().pending());
    }

    @Test void turningCannotCarryTheBodyThroughASolidRoof() {
        var r = roofed();
        var s = r.f.s;
        s.self.vel = new Vec3(.5, 1, 0);
        s.lift.flightTurnTicks = angle -> 5;
        assertEquals(14.4, ElytraTiming.glideCeiling(s), 1e-9);
        assertSame(GlideChoice.Offer.NONE, GlideChoice.flight(s, r.f.h, 1, 0).dive());
        s.mace.headroom = MaceView.HEADROOM_OPEN;
        assertTrue(Double.isInfinite(ElytraTiming.glideCeiling(s)));
        assertNotSame(GlideChoice.Offer.NONE, GlideChoice.flight(s, r.f.h, 1, 0).dive());
    }

    @Test void losingUpwardSpeedAgainstTheRoofCanBringTheDropIntoReach() {
        var r = roofed();
        var s = r.f.s;
        var t = s.target();
        t.pos = new Vec3(0, 11, 2);
        t.eye = new Vec3(0, 12.62, 2);
        t.gliding = false;
        t.onGround = true;
        t.dist = Math.sqrt(5);
        double[] swap = {0, 12, 0, 0, .8, 0, 0, 0};
        s.mace.headroom = 1.4;
        assertNotNull(DivePlan.immediate(s, swap, 2, 0));
        s.mace.headroom = MaceView.HEADROOM_OPEN;
        assertNull(DivePlan.immediate(s, swap, 2, 0));
    }

    @Test void anAttachedTailDoesNotPromiseAnUnseenFullLife() {
        var r = new Rig();
        var s = r.f.s;
        s.self.fireworkBoostLeft = 1;
        assertEquals(1, r.flight.boostLeft(s));
        s.self.fireworkBoostLeft = 0;
        r.first();
        s.report.consumed = ItemIds.ROCKET;
        s.mace.rocketStock--;
        s.self.fireworkBoostLeft = 1;
        r.tick();
        assertEquals(Math.round(Ballistics.fireworkLifeMean(s.mace.fireworkFlight)), r.flight.boostLeft(s));
        s.self.fireworkBoostLeft = 0;
        assertEquals(0, r.flight.boostLeft(s));
    }

    @Test void maceFireworksOffLeavesWindTakeoffButNotRocketTakeoff() {
        var f = new MaceSkillsTest();
        f.s.mace.wind = -1;
        assertTrue(ElytraFlight.takeoffStocked(f.s, f.ctx.habit));
        f.h.override("firework.mace", 0);
        assertFalse(ElytraFlight.takeoffStocked(f.s, f.ctx.habit));
        f.s.mace.wind = 6;
        assertTrue(ElytraFlight.takeoffStocked(f.s, f.ctx.habit));
        assertEquals(-1, ElytraFlight.flight(f.s, f.h));
    }

    @Test void handOfferUsesTheCurrentBodyAndDoesNotConsumeRandomDraws() {
        var r = new Rig();
        var s = r.f.s;
        r.f.h.override("dive.boost.use", 0);
        r.flight.beginAirborne(r.c);
        r.at(14, -.2);
        s.self.fireworkBoostLeft = 1;
        int draws = r.rng.calls;
        assertTrue(r.flight.steering(s));
        assertTrue(r.flight.steering(s));
        assertEquals(draws, r.rng.calls);
        r.tick();
        assertEquals("coast", r.flight.phase());
        r.at(36, 1.4);
        s.self.fireworkBoostLeft = 0;
        assertFalse(r.flight.steering(s), "this frame needs armor even though the previous one coasted");
        s.parallel = "borrower";
        s.steeringOnly = true;
        r.tick();
        assertTrue(r.f.out.stream().noneMatch(i -> i.has(Channel.HOTBAR) || i.has(Channel.MOUSE_R)));
        s.parallel = null;
        s.steeringOnly = false;
        r.tick();
        assertTrue(r.chest(), "a deferred gear action must not consume its retry interval");
        r.at(14, -.2);
        s.self.fireworkBoostLeft = 1;
        assertTrue(r.flight.steering(s), "an old armor request cannot reserve the new coast");
    }

    private static GlideChoice.Climb startTurn(Rig r) {
        var s = r.f.s;
        r.f.h.override("firework.mace", 1);
        r.f.h.override("dive.boost.use", 0);
        r.f.h.override("dive.cruiseAbove", 13.2);
        r.at(18, -1.1);
        s.self.vel = new Vec3(0, -1.1, .4);
        s.self.pitch = 60;
        s.need = Need.FIGHT;
        s.lift.flightTurnTicks = angle -> Math.max(1, (angle + 24) / 25);
        var t = s.target();
        t.pos = new Vec3(0, 0, 3);
        t.eye = new Vec3(0, 1.62, 3);
        t.onGround = true;
        t.inReach = t.crosshair = false;
        r.flight.beginFromGlide(r.c);
        var turn = r.flight.scores(s, r.f.h).climb();
        assertNotNull(turn);
        assertTrue(turn.turn() > 2);
        r.flight.climb(s, turn, s.tick + 1);
        r.tick();
        assertEquals("climb", r.flight.phase());
        t.visible = false;
        t.remembered = true;
        return turn;
    }

    @Test void lookingUpFinishesOnlyTheTurnAlreadyPriced() {
        Rig r = new Rig();
        var s = r.f.s;
        long start = s.tick;
        var turn = startTurn(r);
        s.target().pos = new Vec3(-8, 0, 1);
        for (; s.tick < start + turn.turn();) {
            r.tick();
            assertEquals("climb", r.flight.phase());
            var aim = r.f.out.stream().filter(i -> i.has(Channel.LOOK)).map(i -> (Aim) i.get(Channel.LOOK)).findFirst().orElseThrow();
            assertEquals(MaceKit.along(s, turn.yaw(), turn.pitch()), aim.at());
            assertNoRocket(r);
        }
        r.tick();
        assertEquals("dive", r.flight.phase());
        assertNoRocket(r);
    }

    @Test void aPricedRocketCanUseTheLastInputTickAndHoldUntilTheFirstImpulse() {
        Rig r = new Rig();
        var s = r.f.s;
        r.f.h.override("tier.firework", 3);
        long start = s.tick;
        var turn = startTurn(r);
        assertEquals(s.mace.fireworkFlight, turn.flight());
        while (s.tick < start + turn.turn() - Ballistics.THRUST_DELAY) {
            r.tick();
            assertNoRocket(r);
        }
        s.self.pitch = (float) turn.pitch();
        s.target().pos = new Vec3(-7, 0, 5);
        long sent = r.tick();
        assertTrue(r.flight.fireworkRequest().pending(), r.events.toString());
        assertTrue(r.f.out.stream().anyMatch(i -> i.get(Channel.MOUSE_R) == Button.CLICK
                && new HotbarSlot(s.mace.firework).equals(i.get(Channel.HOTBAR))));
        assertFalse(r.flight.firedFirework());
        assertEquals(start + turn.turn(), sent + Ballistics.THRUST_DELAY);
        s.report.consumed = ItemIds.ROCKET;
        s.mace.firework = -1;
        s.mace.rocketStock = 0;
        for (; s.tick <= sent + Ballistics.THRUST_DELAY;) {
            if (s.tick == sent + Ballistics.THRUST_DELAY) s.self.fireworkBoostLeft = 1;
            r.tick();
            assertTrue(r.flight.firedFirework());
            assertFalse(r.click());
            assertEquals("climb", r.flight.phase());
            var aim = r.f.out.stream().filter(i -> i.has(Channel.LOOK)).map(i -> (Aim) i.get(Channel.LOOK)).findFirst().orElseThrow();
            assertEquals(MaceKit.along(s, turn.yaw(), turn.pitch()), aim.at());
        }
        r.tick();
        assertEquals("coast", r.flight.phase());
        assertFalse(r.flight.fireworkRequest().pending());
    }

    @Test void rejectedClickCannotSpendTheSameOffscreenOfferAgain() {
        Rig r = new Rig();
        var s = r.f.s;
        r.f.h.override("tier.firework", 3);
        var turn = startTurn(r);
        s.self.pitch = (float) turn.pitch();
        long at = r.tick();
        assertTrue(r.flight.fireworkRequest().pending());
        IntentOwner blocker = new IntentOwner() {
            public Band band() { return Band.REFLEX; }
            public int regOrder() { return 0; }
            public void denied(Intent i) {}
        };
        var intents = new ArrayList<>(r.f.out);
        intents.add(Intent.of(blocker).put(Channel.MOUSE_R, Button.RELEASE));
        var arb = new Arbiter();
        arb.resolve(at, intents, List.of(r.run, blocker));
        assertTrue(arb.granted().stream().anyMatch(i -> i.owner() == r.run && i.has(Channel.LOOK)));
        for (int i = 0; i < turn.turn(); i++) {
            r.tick();
            assertNoRocket(r);
            assertFalse(r.flight.firedFirework());
        }
    }

    @Test void lateAlignmentCooldownOrAnExistingTailCannotBuyAnExtraRocket() {
        Rig r = new Rig();
        var s = r.f.s;
        r.f.h.override("tier.firework", 3);
        long start = s.tick;
        var turn = startTurn(r);
        while (s.tick < start + turn.turn() - Ballistics.THRUST_DELAY) r.tick();
        s.self.pitch = (float) turn.pitch();
        s.self.itemCooldowns.put(ItemIds.ROCKET, 1);
        r.tick();
        assertNoRocket(r);
        s.self.itemCooldowns.clear();
        r.tick();
        assertEquals("dive", r.flight.phase());
        assertNoRocket(r);

        r = new Rig();
        s = r.f.s;
        r.f.h.override("tier.firework", 3);
        startTurn(r);
        s.target().visible = true;
        var tail = GlideChoice.flight(s, r.f.h, 1, 24).climb();
        assertNotNull(tail);
        assertTrue(tail.flight() < 0);
        r.flight.climb(s, tail, s.tick + 1);
        s.self.fireworkBoostLeft = 1;
        r.tick();
        s.self.fireworkBoostLeft = 0;
        s.self.pitch = (float) tail.pitch();
        s.target().visible = false;
        r.tick();
        assertNoRocket(r);
        assertEquals("dive", r.flight.phase());
    }

    @Test void aTurnExpiresOnLostMemoryChangedHandsEquipmentOrRecovery() {
        for (var change : List.<java.util.function.Consumer<Snapshot>>of(
                s -> s.target().remembered = false, s -> s.mace.firework = -1, s -> s.mace.inventoryBusy = true,
                s -> s.need = Need.HEAL, s -> s.descend.glideVoid = true, s -> s.mace.fireworkFlight++,
                s -> s.self.usingItem = true, s -> s.steeringOnly = true, s -> s.parallel = "borrower",
                s -> { s.target().id++; s.target().visible = true; })) {
            Rig r = new Rig();
            r.f.h.override("tier.firework", 3);
            r.f.s.self.pitch = (float) startTurn(r).pitch();
            change.accept(r.f.s);
            r.tick();
            assertNotEquals("climb", r.flight.phase());
            assertNoRocket(r);
        }
    }

    @Test void seeingAContactAgainAllowsTheChestSwapOnThatFrame() {
        Rig r = new Rig();
        var s = r.f.s;
        startTurn(r);
        r.tick();
        assertEquals("climb", r.flight.phase());
        s.target().visible = true;
        r.at(4, -1);
        s.self.vel = new Vec3(0, -1, .6);
        s.self.pitch = 50;
        s.self.fallDistance = 12;
        r.tick();
        assertTrue(r.chest(), r.events.toString());
    }

    @Test void pendingThrustPreventsBothDirectionsOfGearChangeUntilProof() {
        var r = new Rig();
        r.first();
        var s = r.f.s;
        r.at(36, 1.4);
        r.tick();
        assertTrue(r.flight.fireworkRequest().pending());
        assertFalse(r.chest());
        s.self.fireworkBoostLeft = 1;
        r.tick();
        assertTrue(r.chest());
        assertFalse(r.flight.fireworkRequest().pending());

        r = new Rig();
        r.first();
        s = r.f.s;
        s.self.gliding = s.mace.wearingElytra = false;
        s.mace.elytraHotbar = 2;
        r.flight.beginAirborne(r.c);
        r.tick();
        assertTrue(r.flight.fireworkRequest().pending());
        assertFalse(r.click());
        s.mace.wearingElytra = true;
        r.tick();
        assertTrue(r.flight.fireworkRequest().pending());
        assertTrue(r.f.out.stream().anyMatch(i -> Boolean.TRUE.equals(i.get(Channel.JUMP))));
        assertFalse(r.click());
    }

    @Test void scoutAndFlyShareOneNativeJumpEdgeAndNeverSubmitContradictoryKeys() {
        var r = new Rig();
        var s = r.f.s;
        s.self.gliding = false;
        s.target().id++;
        s.target().visible = false;
        for (int offset : new int[]{0, 1, 4, 5, 9}) {
            s.tick = offset;
            if (offset == 5) s.target().visible = true;
            r.tick();
            var keys = r.f.out.stream().filter(i -> i.has(Channel.JUMP)).toList();
            assertEquals(1, keys.size());
            assertEquals(offset != 1 && offset != 5, keys.getFirst().get(Channel.JUMP));
        }
    }

    @Test void ordinaryBoostDefersToTheSelectedHandButDodgeReclaimsItBeforeFiring() {
        var r = new Rig();
        var s = r.f.s;
        s.parallel = "borrower";
        r.tick();
        assertNoRocket(r);
        s.self.usingItem = true;
        r.flight.beginDodge(r.c, s.self.yaw, s.self.pitch, true, 3);
        assertFalse(r.flight.steering(s));
        r.tick();
        assertTrue(r.f.out.stream().anyMatch(i -> i.get(Channel.MOUSE_R) == Button.RELEASE && !i.has(Channel.HOTBAR)));
        assertNoRocket(r);
        s.self.usingItem = false;
        r.tick();
        assertTrue(r.flight.fireworkRequest().pending());
        assertTrue(r.click());
    }

    @Test void maceFireworksOffNeverClimbsOnRockets() {
        var r = new Rig();
        r.f.h.override("firework.mace", 0);
        r.flight.beginAirborne(r.c);
        for (int i = 0; i < 40; i++) {
            r.tick();
            assertNoRocket(r);
            assertTrue(r.f.out.stream().anyMatch(x -> x.has(Channel.LOOK)));
        }
    }

    /** 烟花只用来赶路和起高的人：不换胸甲停住，不带着推进俯冲或换甲，够高了不再补 */
    @Test void travelOnlyFireworksNeverStallDiveOrTopUp() {
        var r = new Rig();
        r.at(8, 1.4);
        r.tick();
        assertTrue(r.chest(), "the usual flight stops on the chestplate: " + r.events);

        r = new Rig();
        r.f.h.override("elytra.steepScale", 0); r.f.h.override("firework.afterLift", 0); r.f.h.override("dive.boost.use", 0);
        r.flight.beginAirborne(r.c);
        r.at(8, 1.4);
        r.f.s.self.fireworkBoostLeft = 1;
        for (int i = 0; i < 6; i++) { r.tick(); assertEquals("coast", r.flight.phase()); assertFalse(r.chest()); }
        r.at(14, -.2);
        r.tick();
        assertEquals("coast", r.flight.phase(), "waits out the boost before diving");
        r.f.s.self.fireworkBoostLeft = 0;
        for (int i = 0; i < 40; i++) { r.at(14, -.2); r.tick(); assertNoRocket(r); }
        assertEquals("dive", r.flight.phase());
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
        assertEquals(first+1,r.tick());assertTrue(r.click(),"a denied click never ran: ask again at once");assertFalse(r.flight.firedFirework());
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
        var r=new Rig();r.first();var target=r.f.s.target();r.f.s.targets.clear();
        r.tick();assertEquals(ElytraFlight.Out.RUNNING,r.status,"raising the head may lose him for a moment");
        for(int i=0;i<30&&r.status==ElytraFlight.Out.RUNNING;i++)r.tick();assertEquals(ElytraFlight.Out.RECOVER,r.status);assertFalse(r.click());
        r.f.s.targets.add(target);r.flight.beginAirborne(r.c);r.first();assertTrue(r.click());
        r.flight.cancelFirework();r.flight.beginAirborne(r.c);r.first();assertTrue(r.click());
    }
}
