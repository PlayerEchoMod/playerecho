package io.github.noncontextual.playerecho.brain.core;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** §6.10 小队喊话：半径、每名接收者各抽延迟、冷却、收件箱（ENGINEERING AC-C7-7） */
class CallOutTest {
    private static final CallOut.Params P = new CallOut.Params(12, new Dist.Uniform(4, 12, true), 40);

    private static CallOut.Listener at(double x, CallOut box, long seed) {
        return new CallOut.Listener(new Vec3(x, 64, 0), box, Rng.seeded(seed));
    }

    @Test
    void reachesSquadmatesWithinTheRadiusAfterTheirOwnDelay() {
        CallOut victim = new CallOut(), a = new CallOut(), b = new CallOut(), far = new CallOut();
        List<CallOut.Listener> ls = List.of(at(0, victim, 1), at(5, a, 2), at(11.9, b, 3), at(12.1, far, 4));
        assertEquals(2, victim.shout(100, new Vec3(0, 64, 0), 77, new Vec3(3, 64, 0), ls, P), "12 格内的两名，自己与 12.1 格的不算");
        assertEquals(0, victim.pending());
        assertEquals(0, far.pending());
        long dueA = -1, dueB = -1;
        for (long t = 100; t <= 113; t++) {
            CallOut.Heard ha = a.poll(t), hb = b.poll(t);
            if (ha != null) {
                assertEquals(77, ha.attacker());
                assertEquals(new Vec3(3, 64, 0), ha.at(), "传的是喊话时攻击者的位置");
                dueA = t;
            }
            if (hb != null) dueB = t;
            assertNull(far.poll(t));
        }
        assertTrue(dueA >= 104 && dueA <= 112, "a 听到 " + dueA);
        assertTrue(dueB >= 104 && dueB <= 112, "b 听到 " + dueB);
        assertNull(a.poll(200), "听过就移出");
    }

    @Test
    void delaysAreDrawnPerReceiverAndCoverTheRange() {
        int[] hist = new int[13];
        Rng rng = Rng.seeded(9);
        for (int i = 0; i < 9000; i++) {
            CallOut v = new CallOut(), r = new CallOut();
            v.shout(0, Vec3.ZERO, 1, Vec3.ZERO, List.of(new CallOut.Listener(new Vec3(1, 0, 0), r, rng)), P);
            for (int t = 0; t <= 12; t++) {
                if (r.poll(t) != null) {
                    hist[t]++;
                    break;
                }
            }
        }
        for (int t = 0; t < 4; t++) assertEquals(0, hist[t]);
        for (int t = 4; t <= 12; t++) assertEquals(1000, hist[t], 150, "delay " + t);
    }

    @Test
    void cooldownPerAttacker() {
        CallOut v = new CallOut(), r = new CallOut();
        List<CallOut.Listener> ls = List.of(at(3, r, 5));
        assertTrue(v.mayShout(7, 0, 40));
        assertEquals(1, v.shout(0, new Vec3(0, 64, 0), 7, Vec3.ZERO, ls, P));
        assertFalse(v.mayShout(7, 39, 40), "冷却先查：适配器据此不枚举接收者");
        assertEquals(0, v.shout(39, new Vec3(0, 64, 0), 7, Vec3.ZERO, ls, P), "同一攻击者 40 tick 内不重喊");
        assertEquals(1, v.shout(39, new Vec3(0, 64, 0), 8, Vec3.ZERO, ls, P), "另一个攻击者照喊");
        assertEquals(1, v.shout(40, new Vec3(0, 64, 0), 7, Vec3.ZERO, ls, P));
    }

    @Test
    void staleDraftDoesNotDrawOrWriteToAnInbox() {
        CallOut victim = new CallOut(), a = new CallOut(), b = new CallOut();
        var first = victim.draft(100, Vec3.ZERO, 77, Vec3.ZERO, List.of(at(3, a, 2)), P);
        var stale = victim.draft(100, Vec3.ZERO, 77, Vec3.ZERO, List.of(at(3, b, 3)), P);
        assertEquals(0, a.pending());
        assertEquals(1, first.commit());
        long draws = Rng.DRAWS[0];
        assertEquals(-1, stale.commit());
        assertEquals(draws, Rng.DRAWS[0]);
        assertEquals(0, b.pending());
    }

    /** C9：半径按水平距离（玩家视距 80% 是水平的圈），每名接收者带自己的延迟分布时按它抽 */
    @Test
    void radiusIsHorizontalAndEachListenerCanCarryItsOwnDelay() {
        CallOut v = new CallOut(), high = new CallOut(), own = new CallOut();
        CallOut.Params wide = new CallOut.Params(102.4, new Dist.Uniform(4, 12, true), 20);
        List<CallOut.Listener> ls = List.of(new CallOut.Listener(new Vec3(60, 90, 0), high, Rng.seeded(1)),
                new CallOut.Listener(new Vec3(0, 64, 102.3), own, Rng.seeded(2), new Dist.Uniform(30, 30, true)));
        assertEquals(2, v.shout(0, new Vec3(0, 64, 0), 3, Vec3.ZERO, ls, wide), "高 26 格、水平 60 格的也在 102.4 格的圈内");
        assertEquals(30, nextDue(own), "自己的延迟分布");
        assertTrue(nextDue(high) >= 4 && nextDue(high) <= 12);
    }

    @Test
    void inboxKeepsTheEarliestAndDropsOtherDueEntries() {
        CallOut box = new CallOut();
        box.schedule(5, Vec3.ZERO, 20);
        box.schedule(5, Vec3.ZERO, 15);
        box.schedule(5, Vec3.ZERO, 30);
        box.schedule(6, Vec3.ZERO, 18);
        assertEquals(2, box.pending());
        assertEquals(15, nextDue(box));
        assertNull(box.poll(14));
        assertEquals(5, box.poll(19).attacker(), "到期的里最早的（15）；6 同时到期、被丢弃");
        assertEquals(0, box.pending());
    }

    /** 最早一次喊话到期的 tick */
    static long nextDue(CallOut box) {
        return box.inbox.stream().mapToLong(CallOut.Heard::due).min().orElse(Long.MAX_VALUE);
    }
}
