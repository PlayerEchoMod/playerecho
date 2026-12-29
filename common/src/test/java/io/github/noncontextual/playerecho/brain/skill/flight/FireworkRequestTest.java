package io.github.noncontextual.playerecho.brain.skill.flight;

import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class FireworkRequestTest {
    @Test void retryQuoteRequiresTheWindowAndIndependentObservations() {
        var request = new FireworkRequest();
        assertEquals(0, request.retryIn(10));
        request.submit(10, 64, 1, false);
        assertEquals(4, request.retryIn(10));
        request.observe(12, 64, false, false);
        assertEquals(2, request.retryIn(12));
        assertEquals(1, request.retryIn(14));
        request.observe(14, 64, false, false);
        assertEquals(0, request.retryIn(14));
        assertTrue(request.expired(14));
        request.submit(15, 64, 1, false);
        request.observe(16, 63, false, false);
        assertEquals(Ballistics.fireworkLifeMax(1) + FireworkRequest.REPORT_WINDOW, request.retryIn(16));
        assertTrue(request.observe(17, 63, false, true));
        assertEquals(0, request.retryIn(17));
        assertFalse(request.expired(17));
    }

    @Test void plannedInputsDoNotMakeARealRocketUsable() {
        var s = new Snapshot();
        var request = new FireworkRequest();
        var owner = new SkillRun(null, null, Band.MAIN, 0, 0, null);
        var launch = new FlightActions();
        assertTrue(launch.preparing());
        assertFalse(launch.observed());
        s.self.onGround = true;
        s.mace.elytraHotbar = 2;
        s.mace.firework = 3;
        s.mace.rocketStock = 4;
        assertEquals(4, FlightActions.ticks(s, FlightActions.Goal.GLIDE));
        assertNull(request.use(owner, s, 3, 1, false));
        s.mace.wearingElytra = true;
        s.self.onGround = false;
        assertEquals(1, FlightActions.ticks(s, FlightActions.Goal.GLIDE));
        assertNull(request.use(owner, s, 3, 1, false));
        s.self.gliding = true;
        assertEquals(0, FlightActions.ticks(s, FlightActions.Goal.GLIDE));
        s.inv.slotLock = 1;
        assertNull(request.use(owner, s, 3, 1, false));
        s.inv.slotLock = 0;
        s.self.usingItem = true;
        assertNull(request.use(owner, s, 3, 1, false));
        s.self.usingItem = false;
        s.self.itemCooldowns.put(ItemIds.ROCKET, 2);
        assertFalse(request.canUse(s, 3, false));
        s.self.itemCooldowns.clear();
        assertNull(request.use(owner, s, -1, 1, false));
        assertFalse(request.pending());
        var input = request.use(owner, s, 3, 1, false);
        assertNotNull(input);
        assertEquals(Button.CLICK, input.get(Channel.MOUSE_R));
        assertEquals(new HotbarSlot(3), input.get(Channel.HOTBAR));
        assertNull(request.use(owner, s, 3, 1, false));
        assertFalse(request.canUse(s, 3, true));
        s.tick++;
        s.self.fireworkBoostLeft = 1;
        assertTrue(request.observe(s));
        assertFalse(request.canUse(s, 3, false));
        assertTrue(request.canUse(s, 3, true));
    }

    @Test void expiryRequiresTwoObservedFeedbackFramesAndTheWholeInputReportWindow(){
        var request=new FireworkRequest();request.submit(10,64,1,false);
        assertFalse(request.expired(100),"world time without a decision/report observation is not a feedback frame");
        assertFalse(request.observe(14,64,false,false));assertFalse(request.expired(14),"LOD's first decision is only one observation");
        request.observe(14,64,false,false);assertFalse(request.expired(14),"repeated evaluation of the same snapshot cannot count twice");
        request.observe(18,64,false,false);assertTrue(request.expired(18));
        request.submit(20,64,1,false);request.observe(21,64,false,false);request.observe(22,64,false,false);
        assertFalse(request.expired(22));assertTrue(request.expired(24));
    }
    @Test void lodCanMissTheConsumedFrameButVisibleBoostStillConfirmsWithoutRetry(){
        var request=new FireworkRequest();request.submit(10,64,3,false);
        assertTrue(request.observe(14,64,false,true));assertFalse(request.pending());assertFalse(request.expired(100));
        assertTrue(request.observe(14,64,false,true), "carrier and delegated body see the same proof");
        assertFalse(request.observe(15,64,false,true), "attachment is not a new launch on later frames");
    }
    @Test void totalStockDecreaseSurvivesMissedConsumedAndAbsentBoostWithoutBlindExtraRocket(){
        var request=new FireworkRequest();request.submit(10,64,3,false);
        assertFalse(request.observe(14,63,false,false),"stock loss is possible consumption, not a confirmed launch");assertTrue(request.possiblyConsumed());
        request.observe(18,63,false,false);
        int max=Ballistics.fireworkLifeMax(3);
        assertFalse(request.expired(14+max+FireworkRequest.REPORT_WINDOW-1));
        assertTrue(request.expired(14+max+FireworkRequest.REPORT_WINDOW));
    }
    @Test void movingMainInventoryRocketsToHotbarIsNotConsumptionAndAnOldBoostDoesNotProveANewClick(){
        var request=new FireworkRequest();request.submit(10,64,1,true);
        assertFalse(request.observe(11,64,false,true));assertFalse(request.possiblyConsumed());assertTrue(request.pending());
        assertFalse(request.observe(12,64,false,true));assertFalse(request.possiblyConsumed());
        assertFalse(request.observe(13,63,false,true));assertTrue(request.pending(),"old boost plus stock loss alone cannot prove the added rocket fired");
        assertTrue(request.observe(14,63,true,true));assertFalse(request.pending());
    }
    @Test void lateLodConsumptionCannotExtendTheHoldBeyondTheOriginalExecutionWindow(){
        var request=new FireworkRequest();request.submit(10,64,1,false);
        request.observe(200,63,false,false);assertFalse(request.expired(200),"one observation is still incomplete");
        request.observe(204,63,false,false);assertTrue(request.expired(204),"a late observation must not start a fresh rocket lifetime");
    }
    @Test void anExplicitResetCannotLeaveAnOldPendingClickOrLifetimeInTheNextRun(){
        var request=new FireworkRequest();request.submit(100,64,3,false);
        assertFalse(request.observe(101,63,true,false),"consumption alone does not confirm propulsion");
        assertTrue(request.pending());assertTrue(request.possiblyConsumed());
        assertTrue(request.observe(102,63,false,true));assertFalse(request.pending());
        request.submit(103,63,3,false);request.observe(104,62,true,false);request.reset();
        assertFalse(request.pending());assertFalse(request.expired(1000));
        request.submit(1,12,0,false);request.observe(2,12,false,false);request.observe(3,12,false,false);assertTrue(request.expired(5));
    }
}
