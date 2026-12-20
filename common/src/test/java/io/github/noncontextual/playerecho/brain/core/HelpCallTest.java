package io.github.noncontextual.playerecho.brain.core;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** first_principles_1104 C9 呼救（AC-HELP-1）：谁收得到、有目标不接也不补、跑过去 / 站住看、耐心、冷却与延迟 */
class HelpCallTest {
    private static final HelpCall.Params P = new HelpCall.Params(40, 12, 4, 4.3);
    private static final Vec3 SELF = new Vec3(0, 64, 0);

    private static CallOut.Heard call(int attacker, double x, long due) {
        return new CallOut.Heard(attacker, new Vec3(x, 64, 0), due);
    }

    @Test
    void recipientsAreIdleArmyMembersInsideEightyPercentOfTheViewDistance() {
        double r = FollowCombatScope.radius(10);
        assertEquals(128, r, 1e-9, "视距 10 区块 × 16 × 0.8");
        assertTrue(HelpCall.recipient(true, false, false, true, true, 128, r), "圈边上的收得到");
        assertFalse(HelpCall.recipient(true, false, false, true, true, 128.1, r), "圈外的收不到");
        assertFalse(HelpCall.recipient(false, false, false, true, true, 5, r), "有目标（或在应别人）的收不到");
        assertFalse(HelpCall.recipient(true, true, false, true, true, 5, r), "待命 / 托管的收不到");
        assertFalse(HelpCall.recipient(true, false, true, true, true, 5, r), "停火的编队收不到");
        assertFalse(HelpCall.recipient(true, false, false, false, true, 5, r), "按战斗设置不能打它的收不到");
        assertFalse(HelpCall.recipient(true, false, false, true, false, 5, r), "别的维度收不到");
        assertEquals(25.6, FollowCombatScope.radius(2), 1e-9, "视距下限 2 区块时 25.6 格");
    }

    @Test
    void busyMeansHasATargetOrAnsweringAnotherAttacker() {
        assertTrue(HelpCall.accepts(false, -1, 7));
        assertFalse(HelpCall.accepts(true, -1, 7), "有目标（任何来源）不接");
        assertTrue(HelpCall.accepts(false, 7, 7), "同一名攻击者的再一声 = 刷新位置");
        assertFalse(HelpCall.accepts(false, 8, 7), "在应别人的呼救时不接新的");
    }

    /** 作者 11-07「有目标了就不接受新的喊话，直到再次没目标」：忙时送到的作废，变闲后不补；变闲后的下一声照接 */
    @Test
    void callsReachingABusySoldierAreDroppedAndNeverReplayed() {
        CallOut inbox = new CallOut();
        HelpCall h = new HelpCall();
        inbox.schedule(5, new Vec3(30, 64, 0), 10);
        CallOut.Heard got = inbox.poll(10);
        assertNotNull(got);
        assertFalse(h.offer(got, true, SELF, 10, P), "有目标：这一声作废");
        assertNull(h.active(true, SELF, 10, P));
        assertEquals(0, inbox.pending(), "不排队");
        for (long t = 11; t <= 400; t++) {
            assertFalse(h.offer(inbox.poll(t), false, SELF, t, P), "变闲后不补那一声");
            assertNull(h.active(false, SELF, t, P));
        }
        inbox.schedule(5, new Vec3(30, 64, 0), 401);
        assertTrue(h.offer(inbox.poll(401), false, SELF, 401, P), "没目标后的下一声照接");
        assertEquals(5, h.attacker());
    }

    @Test
    void anAnsweredCallEndsWhenTheSoldierHasATargetAndThenItIsBusy() {
        HelpCall h = new HelpCall();
        assertTrue(h.offer(call(5, 60, 0), false, SELF, 0, P));
        assertEquals(5, h.exempt(-1), "在应的攻击者不受跟随视距圈 / 牵引区限制");
        assertNull(h.active(true, SELF, 1, P), "成了目标：不再应");
        assertEquals(5, h.exempt(5), "应过后仍是当前目标：照旧放行");
        assertFalse(h.offer(call(6, 10, 2), true, SELF, 2, P), "有目标：别的呼救不接");
        assertEquals(-1, h.exempt(9), "换了目标：不再放行");
        assertEquals(-1, h.exempt(5));
    }

    @Test
    void farCallsRunNearCallsStandAndPatienceCoversTheWalk() {
        HelpCall h = new HelpCall();
        assertTrue(h.offer(call(5, 60, 0), false, SELF, 100, P));
        assertEquals(new Vec3(60, 64, 0), h.runTo(), "60 格 > 12：跑过去，去喊话那一刻攻击者的位置");
        long patience = HelpCall.patience(60, true, P);
        assertEquals(40 + 280, patience, "站住看 40 + 60 格按 4.3 格 / 秒走 279.07 → 280 tick");
        assertNotNull(h.active(false, new Vec3(20, 64, 0), 100 + patience, P), "耐心内还在应");
        assertNull(h.active(false, new Vec3(20, 64, 0), 101 + patience, P), "没跑到也没看见：放弃");

        h.clear();
        h.offer(call(5, 60, 0), false, SELF, 0, P);
        assertNotNull(h.active(false, new Vec3(57, 64, 0), 50, P), "跑到 4 格内");
        assertNull(h.runTo(), "改站住转头看");
        assertNotNull(h.active(false, new Vec3(57, 64, 0), 90, P));
        assertNull(h.active(false, new Vec3(57, 64, 0), 91, P), "跑到后最多再看 40 tick");

        h.clear();
        h.offer(call(5, 10, 0), false, SELF, 0, P);
        assertNull(h.runTo(), "12 格内照旧站住看（原小队喊话）");
        assertNotNull(h.active(false, SELF, 40, P));
        assertNull(h.active(false, SELF, 41, P));
    }

    /** 首领后面几下挨打刷新攻击者的位置与耐心；刷新不把已在跑的兵改成站住 */
    @Test
    void laterCallsAboutTheSameAttackerRefreshItsPosition() {
        HelpCall h = new HelpCall();
        h.offer(call(5, 60, 0), false, SELF, 0, P);
        Vec3 halfway = new Vec3(52, 64, 0);
        assertTrue(h.offer(new CallOut.Heard(5, new Vec3(62, 64, 8), 20), false, halfway, 20, P));
        assertEquals(new Vec3(62, 64, 8), h.runTo(), "新位置；离它 12.8 格 > 4 还在跑");
        assertTrue(h.offer(new CallOut.Heard(5, new Vec3(60, 64, 0), 40), false, halfway, 40, P));
        assertEquals(new Vec3(60, 64, 0), h.runTo(), "已在跑：离新位置 8 格 < 12 也接着跑到 4 格内");
    }

    /** 首领对同一攻击者 20 tick 一声；每名接收者按自己的 callout.delay 听到（至少 1 tick） */
    @Test
    void leaderCallsAreRateLimitedPerAttackerAndDelayedPerReceiver() {
        CallOut leader = new CallOut(), a = new CallOut();
        CallOut.Params p = new CallOut.Params(128, null, HelpCall.LEADER_COOLDOWN);
        List<CallOut.Listener> ls = List.of(new CallOut.Listener(new Vec3(60, 64, 0), a, Rng.seeded(3), new Dist.Uniform(4, 12, true)));
        assertEquals(1, leader.shout(0, SELF, 9, SELF, ls, p));
        long due = CallOutTest.nextDue(a);
        assertTrue(due >= 4 && due <= 12, "延迟 " + due);
        assertEquals(0, leader.shout(19, SELF, 9, SELF, ls, p), "同一攻击者 20 tick 内不再喊");
        assertEquals(1, leader.shout(20, SELF, 9, SELF, ls, p));
        assertEquals(1, leader.shout(5, SELF, 10, SELF, ls, p), "另一名攻击者照喊");
    }

    /** 队友报位置只让人转头看：不跑过去、不放行活动范围；同一个敌人的呼救顶掉它，反过来不行 */
    @Test
    void aSightingOnlyTurnsTheHead() {
        CallOut spotter = new CallOut(), inbox = new CallOut();
        var listener = List.of(new CallOut.Listener(SELF, inbox, Rng.seeded(1), new Dist.Fixed(3)));
        assertEquals(1, spotter.report(10, 5, new Vec3(60, 64, 0), listener, 40));
        assertEquals(0, spotter.report(30, 5, new Vec3(60, 64, 0), listener, 40), "冷却内不重报");
        assertTrue(spotter.mayShout(5, 10, 40), "报位置不占用呼救的冷却");
        CallOut.Heard seen = inbox.poll(13);
        assertTrue(seen.sighted());
        HelpCall h = new HelpCall();
        assertTrue(h.offer(seen, false, SELF, 13, P));
        assertNull(h.runTo(), "不跑过去");
        assertFalse(h.helping());
        assertEquals(-1, h.exempt(-1), "不放行");
        assertTrue(h.offer(call(5, 60, 14), false, SELF, 14, P), "呼救顶掉报位置");
        assertEquals(5, h.exempt(-1));
        assertFalse(h.offer(seen, false, SELF, 15, P), "在应呼救时不改成只看");
    }
}
