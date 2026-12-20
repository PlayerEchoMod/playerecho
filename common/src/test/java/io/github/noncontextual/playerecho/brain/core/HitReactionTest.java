package io.github.noncontextual.playerecho.brain.core;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** C8'（P-82）：受击经 1 + r_judge 送达一次、锤空中技能占着时落地再送、XHAIR 换目标概率 */
class HitReactionTest {
    @Test void attackerArrivesExactlyOnceAfterOnePlusJudgeTicks() {
        var h=new HitReaction();
        h.hit(5,100,6);
        for(long t=100;t<107;t++)assertEquals(-1,h.deliver(t,false,i->true),"not before 1 + r_judge (tick "+t+")");
        assertEquals(5,h.deliver(107,false,i->true));
        assertEquals(-1,h.deliver(108,false,i->true),"one hit, one delivery");
    }
    @Test void repeatedHitsWhilePendingDoNotQueueTwiceButALaterHitDoes() {
        var h=new HitReaction();
        h.hit(5,100,4);h.hit(5,102,0);
        assertEquals(5,h.deliver(105,false,i->true));
        assertEquals(-1,h.deliver(106,false,i->true));
        h.hit(5,110,0);
        assertEquals(5,h.deliver(111,false,i->true));
    }
    @Test void rejectedDeliveryIsDroppedNotRetried() {
        var h=new HitReaction();
        h.hit(5,100,0);
        assertEquals(-1,h.deliver(101,false,i->false),"forbidden attacker (combat settings / stale record) is not switched to");
        assertEquals(-1,h.deliver(102,false,i->true));
        assertFalse(h.pending(5));
    }
    @Test void airborneMaceDefersDeliveryUntilLanding() {
        var h=new HitReaction();
        h.hit(5,100,2);
        for(long t=103;t<130;t++)assertEquals(-1,h.deliver(t,true,i->true));
        assertTrue(h.pending(5));
        assertEquals(5,h.deliver(130,false,i->true));
    }
    @Test void negativeIdsAreIgnoredAndClearForgetsTheQueue() {
        var h=new HitReaction();
        h.hit(-1,0,0);assertEquals(-1,h.deliver(5,false,i->true));
        h.hit(9,0,0);h.clear();assertEquals(-1,h.deliver(5,false,i->true));
    }
}
