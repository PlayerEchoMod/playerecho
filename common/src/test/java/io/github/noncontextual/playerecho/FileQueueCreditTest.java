package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.unit.SoldierNavHost;
import io.github.noncontextual.playerecho.move.Navigator;
import io.github.noncontextual.playerecho.move.QueueGate;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** first_principles_1104 S2-4：窄地让前一名与桥头排队同一份额度，超过 QUEUE_CREDIT 不再向命令层报进展 */
class FileQueueCreditTest {
    private static void set(Navigator nav,String name,Object value) throws Exception {
        // 排队字段在 QueueGate（arch_split_0806 §2.4 第 4 步）
        var queue=Navigator.class.getDeclaredField("queue");queue.setAccessible(true);
        var field=QueueGate.class.getDeclaredField(name);field.setAccessible(true);field.set(queue.get(nav),value);
    }
    @Test void singleFileWaitingCountsAgainstTheSameCredit() throws Exception {
        var nav=new Navigator(0, SoldierNavHost.NAVIGATION);
        set(nav,"fileAt",300);set(nav,"queueTotal",Navigator.QUEUE_CREDIT);
        assertTrue(nav.queued(300));assertTrue(nav.waiting(300));
        set(nav,"queueTotal",Navigator.QUEUE_CREDIT+1);
        assertFalse(nav.queued(300),"past the credit the command layer sees no progress");
        assertTrue(nav.waiting(300),"still physically queueing for leaders behind it");
        assertFalse(nav.waiting(303));
    }
    @Test void bridgeHeadQueueKeepsItsCredit() throws Exception {
        var nav=new Navigator(0, SoldierNavHost.NAVIGATION);
        set(nav,"queuedAt",300);
        assertTrue(nav.queued(302));
        set(nav,"queueTotal",Navigator.QUEUE_CREDIT+1);
        assertFalse(nav.queued(302));assertTrue(nav.waiting(302));
    }
}
