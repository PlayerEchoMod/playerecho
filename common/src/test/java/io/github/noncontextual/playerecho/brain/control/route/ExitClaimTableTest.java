package io.github.noncontextual.playerecho.brain.control.route;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** 出水口认领的排队位次（docs/waves/R1126.md「L4 落地」H9） */
class ExitClaimTableTest {
    private static final String W = "w";
    private static final long STAND = 11, AP = 12, NO = ExitClaimTable.NO;
    private static final double S = ExitClaimTable.SERVICE;

    private static UUID id(int n) {
        return new UUID(0, n);
    }

    /** 我先认领、离门口还远；别人后来认领、预计比我晚到：我重找出口时（到达估计变晚）仍在他们前面，不回到队尾 */
    @Test
    void reclaimKeepsTheQueuePosition() {
        ExitClaimTable t = new ExitClaimTable();
        int now = 100;
        t.claim(W, id(9), STAND, AP, NO, false, now + 10, now);
        for (int i = 1; i <= 5; i++) t.claim(W, id(i), STAND, AP, NO, false, now + 12, now);
        // 4 tick 后重找：我还在路上（被挤了，到达估计 now + 16），别人的预计不变
        int later = now + 4;
        assertEquals(0, t.bankWait(W, id(9), STAND, AP, later + 12, later), 1e-6, "still first in the queue");
        // 重新认领同一站点：位次保留
        t.claim(W, id(9), STAND, AP, NO, false, later + 12, later);
        assertEquals(0, t.bankWait(W, id(9), STAND, AP, later + 12, later), 1e-6);
        assertEquals(S + 4, t.bankWait(W, id(1), STAND, AP, now + 12, later), 1e-6, "the others still see me ahead of them (served from my new eta)");
        // 换了站点再回来：位次不再保留（排到按到达先后的位置）
        t.claim(W, id(9), 99, AP, NO, false, later + 12, later);
        t.claim(W, id(9), STAND, AP, NO, false, later + 12, later);
        assertEquals(5 * S - 4, t.bankWait(W, id(9), STAND, AP, later + 12, later), 1e-6);
    }

    /** 没认领过这个站点的人按到达先后排 */
    @Test
    void newcomerQueuesByArrival() {
        ExitClaimTable t = new ExitClaimTable();
        int now = 100;
        t.claim(W, id(1), STAND, AP, NO, false, now + 5, now);
        t.claim(W, id(2), STAND, AP, NO, false, now + 8, now);
        assertEquals(2 * S - 5, t.bankWait(W, id(3), STAND, AP, now + 10, now), 1e-6);
    }

    /** 我已到门口：预计早该办完、还没办完的认领不算在我前面；还在办的（eta + SERVICE > now）照算 */
    @Test
    void overdueClaimsDoNotQueueAheadOfAnArrivedSoldier() {
        ExitClaimTable t = new ExitClaimTable();
        int now = 100;
        t.claim(W, id(1), STAND, AP, NO, false, now, now);
        t.claim(W, id(2), STAND, AP, NO, false, now + 1, now);
        int later = now + (int) S + 5;
        for (int i = 1; i <= 2; i++) t.renew(id(i), later);
        assertEquals(0, t.bankWait(W, id(3), STAND, AP, later, later), 1e-6, "both overdue, I am at the door");
        // 还没到门口的照旧按队列算
        assertEquals(2 * S - 36, t.bankWait(W, id(3), STAND, AP, later + 1, later), 1e-6, "not at the door yet: the old queue estimate");
        t.claim(W, id(4), STAND, AP, NO, false, later - 10, later);
        assertEquals(S - 10, t.bankWait(W, id(3), STAND, AP, later, later), 1e-6, "one still being served");
    }
}
