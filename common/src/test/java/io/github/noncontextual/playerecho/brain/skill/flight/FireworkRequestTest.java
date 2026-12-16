package io.github.noncontextual.playerecho.brain.skill.flight;

import io.github.noncontextual.playerecho.brain.core.Ballistics;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class FireworkRequestTest {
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
        var request=new FireworkRequest();request.submit(100,64,3,false);request.observe(101,63,true,false);request.reset();
        assertFalse(request.pending());assertFalse(request.expired(1000));
        request.submit(1,12,0,false);request.observe(2,12,false,false);request.observe(3,12,false,false);assertTrue(request.expired(5));
    }
}
