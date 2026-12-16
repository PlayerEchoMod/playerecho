package io.github.noncontextual.playerecho.brain.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 归队原因升级（fix-designs R3-9，ReturnCommitment.escalate）：目标丢失开的归队，在情境 outOfScope 那一行的保持窗口内该情境成立 → 改记出界、置只自卫，
 * since 与停顿不变；别的原因、已只自卫、归队已结束、窗口外都不升。纯逻辑
 */
class ReturnCommitmentTest {
    /** 窗口读 situations.json outOfScope 那一行的 hold（同 Brain） */
    private static final int HOLD = Situations.rows().get(Situations.id("outOfScope")).hold();

    @Test
    void targetLostEscalatesToOutOfScopeWithinTheHoldWithoutRestartingThePause() {
        assertTrue(HOLD > 0, "outOfScope row carries a hold");
        ReturnCommitment r = new ReturnCommitment();
        r.delay(15);
        // int3：t12209 打死圈内的怪当 tick 换需要（targetLost），圈外怪的拒绝 t12220 才到
        r.begin(12209, ReturnCommitment.Reason.TARGET_LOST);
        assertFalse(r.defending());
        assertFalse(r.escalate(12215, false, HOLD), "outOfScope not set: nothing to do");
        assertEquals(ReturnCommitment.Reason.TARGET_LOST, r.reason());
        assertTrue(r.escalate(12220, true, HOLD));
        assertEquals(ReturnCommitment.Reason.OUT_OF_SCOPE, r.reason());
        assertTrue(r.defending(), "escalated: defend-only like an out-of-scope return");
        assertTrue(r.active());
        assertEquals(12209, r.since(), "the pause is not restarted");
        assertEquals(12209 + 15, r.moveAt());
        assertFalse(r.escalate(12221, true, HOLD), "already out of scope: once");
    }

    @Test
    void theWindowIsTheRowsHoldCountedFromTheReturnStart() {
        ReturnCommitment r = new ReturnCommitment();
        r.begin(100, ReturnCommitment.Reason.TARGET_LOST);
        assertFalse(r.escalate(100 + HOLD + 1, true, HOLD), "outside the hold");
        assertEquals(ReturnCommitment.Reason.TARGET_LOST, r.reason());
        assertFalse(r.defending());
        ReturnCommitment edge = new ReturnCommitment();
        edge.begin(100, ReturnCommitment.Reason.TARGET_LOST);
        assertTrue(edge.escalate(100 + HOLD, true, HOLD), "last tick of the hold");
    }

    @Test
    void onlyAnActiveTargetLostReturnWithoutDefendOnlyEscalates() {
        ReturnCommitment ended = new ReturnCommitment();
        ended.begin(100, ReturnCommitment.Reason.TARGET_LOST);
        ended.end();
        assertFalse(ended.escalate(105, true, HOLD), "the return already ended");
        ReturnCommitment portal = new ReturnCommitment();
        portal.begin(100, ReturnCommitment.Reason.LEADER_LEFT_WORLD);
        assertFalse(portal.escalate(105, true, HOLD), "leader left the world: keeps its reason");
        assertEquals(ReturnCommitment.Reason.LEADER_LEFT_WORLD, portal.reason());
        ReturnCommitment held = new ReturnCommitment();
        held.begin(90, ReturnCommitment.Reason.OUT_OF_SCOPE);
        held.begin(100, ReturnCommitment.Reason.TARGET_LOST);
        assertTrue(held.defending(), "commitment from an earlier out-of-scope return still held");
        assertFalse(held.escalate(105, true, HOLD), "already defend-only: not touched");
        assertEquals(ReturnCommitment.Reason.TARGET_LOST, held.reason());
        assertFalse(new ReturnCommitment().escalate(5, true, HOLD), "never began");
    }
}
