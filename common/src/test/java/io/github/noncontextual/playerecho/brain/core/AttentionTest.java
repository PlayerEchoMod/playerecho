package io.github.noncontextual.playerecho.brain.core;

import io.github.noncontextual.playerecho.brain.core.Attention.Facts;
import io.github.noncontextual.playerecho.brain.core.Attention.Reason;
import io.github.noncontextual.playerecho.brain.core.Attention.State;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** 交战分档的纯规则（docs/design/engage_tiers.md §3–§5）：每个原因一组手工事实；兵在原点、着地、满血，速度格/tick */
class AttentionTest {
    static final Attention.Params K = io.github.noncontextual.playerecho.brain.data.ContentRegistry.get().attention();

    static Facts facts(long tick) {
        Facts f = new Facts();
        f.clear(tick);
        f.onGround = true;
        f.health = 20;
        return f;
    }

    static Reason eval(State s, Facts f) {
        return Attention.evaluate(s, f, K);
    }

    @Test
    void ownPreciseActionsAreFull() {
        Facts f = facts(5);
        f.action = true;
        assertEquals(Reason.ACTION, eval(new State(), f), "using an item / gliding / water / escape grant / per-tick host");
        f = facts(5);
        f.step = true;
        assertEquals(Reason.STEP, eval(new State(), f), "path step needs per-tick input (leap, pillar, edit, swim)");
        f = facts(5);
        f.mace = true;
        assertEquals(Reason.MACE, eval(new State(), f), "mace unit with a target or air logic");
    }

    @Test
    void airborneBeyondAHopIsFullButAMarchingHopIsNot() {
        State s = new State();
        Facts f = facts(1);
        f.onGround = false;
        f.fallDistance = 2.0;
        assertEquals(Reason.ACTION, eval(s, f), "falling");
        f = facts(1);
        f.onGround = false;
        f.vy = 0.9;
        assertEquals(Reason.ACTION, eval(new State(), f), "launched by a wind charge / knockback");
        State hop = new State();
        for (int t = 0; t < 12; t++) {
            Facts g = facts(t);
            g.onGround = false;
            g.vy = t == 0 ? 0.42 : 0.1;
            g.fallDistance = 0.5;
            assertEquals(Reason.AUTO, eval(hop, g), "an ordinary sprint hop on the march, tick " + t);
        }
        Facts land = facts(12);
        assertEquals(Reason.AUTO, eval(hop, land));
        assertTrue(Attention.mustDecide(hop, land, K, 4), "the landing tick decides (gait jump rolls on ground ticks)");
        State long_ = new State();
        Reason last = null;
        for (int t = 0; t <= K.hopTicks() + 1; t++) {
            Facts g = facts(t);
            g.onGround = false;
            last = eval(long_, g);
        }
        assertEquals(Reason.ACTION, last, "airborne longer than a hop");
    }

    @Test
    void gliderSixtyBlocksAwayClosingFastIsFull() {
        Facts f = facts(1);
        f.hostile(9, 60, 10, 0, -2.4, -0.4, 0);
        assertEquals(Reason.TTC, eval(new State(), f), "57 blocks / 2.4 per tick = 24 ticks <= 40");
    }

    @Test
    void swordsmanStandingStillAtThirtyIsHalf() {
        Facts f = facts(1);
        f.hostile(9, 30, 0, 0, 0, 0, 0);
        assertEquals(Reason.MID, eval(new State(), f));
    }

    @Test
    void ownApproachSpeedIsTheFloorOfTheClosingSpeed() {
        Facts f = facts(1);
        // 敌人以同样速度后退（相对接近速度 0），自己在冲：按自己的接近速度算，30 格 / 0.6 = 45 tick → 半档的 TTC 线内；在 48 格外看得出
        f.vx = 0.6;
        f.hostile(9, 60, 0, 0, 0.6, 0, 0);
        assertEquals(Reason.TTC_HALF, eval(new State(), f), "(60 - 3) / 0.6 = 95 ticks <= 100");
        f = facts(1);
        f.vx = 0.6;
        f.hostile(9, 25, 0, 0, 0.6, 0, 0);
        assertEquals(Reason.TTC, eval(new State(), f), "(25 - 3) / 0.6 = 37 ticks");
    }

    @Test
    void enemyWithinTwelveIsFullRegardlessOfMotion() {
        Facts f = facts(1);
        f.hostile(9, 11, 0, 0, 0.3, 0, 0);
        assertEquals(Reason.NEAR, eval(new State(), f));
        Facts g = facts(1);
        g.targetId = 4;
        g.targetValid = true;
        g.tx = 8;
        assertEquals(Reason.NEAR, Attention.cheap(new State(), g, K), "current target near: decided in the cheap stage");
    }

    @Test
    void archerFacingMeWithBowDrawnIsFullFacingAwayIsHalf() {
        Facts f = facts(2);
        f.lookValid = true;
        int i = f.hostile(9, 40, 0, 0, 0, 0, 0);
        f.look(i, -1, 0, 0, true, true, false);
        assertEquals(Reason.AIMED, eval(new State(), f));
        Facts g = facts(2);
        g.lookValid = true;
        int j = g.hostile(9, 40, 0, 0, 0, 0, 0);
        g.look(j, 1, 0, 0, true, true, false);
        assertEquals(Reason.MID, eval(new State(), g), "facing away");
        Facts h = facts(2);
        h.lookValid = true;
        int k = h.hostile(9, 40, 0, 0, 0, 0, 0);
        h.look(k, -Math.cos(Math.toRadians(20)), 0, Math.sin(Math.toRadians(20)), true, true, false);
        assertEquals(Reason.MID, eval(new State(), h), "20 degrees off the line is not aimed (15)");
    }

    @Test
    void aimedIsSampledEveryOtherTickAndHeldInBetween() {
        State s = new State();
        Facts f = facts(10);
        f.lookValid = true;
        f.look(f.hostile(9, 40, 0, 0, 0, 0, 0), -1, 0, 0, true, false, false);
        assertEquals(Reason.AIMED, eval(s, f));
        Facts g = facts(11);
        g.hostile(9, 40, 0, 0, 0, 0, 0);
        assertEquals(Reason.AIMED, eval(s, g), "not sampled this tick: the last sample holds");
        Facts h = facts(12);
        h.lookValid = true;
        h.look(h.hostile(9, 40, 0, 0, 0, 0, 0), 1, 0, 0, true, false, false);
        assertEquals(Reason.MID, eval(s, h), "the next sample turned away");
    }

    @Test
    void hurtIsFullForThirtyTicksThenDecays() {
        State s = new State();
        for (int t = 0; t <= 40; t++) {
            Facts f = facts(t);
            f.hurtTime = Math.max(0, 10 - t);
            Reason r = eval(s, f);
            if (t <= K.alertTicks()) assertEquals(Reason.ALERT_HURT, r, "tick " + t);
            else assertEquals(Reason.AUTO, r, "tick " + t);
        }
    }

    @Test
    void alertEventsEachOpenTheWindow() {
        // 打中人：距上次出手的 tick 数
        Facts f = facts(100);
        f.sinceAttack = 5;
        assertEquals(Reason.ALERT_HIT, eval(new State(), f));
        // 换目标：第一次观测不算，之后 id 变了算
        State s = new State();
        Facts a = facts(1);
        a.targetId = -1;
        assertEquals(Reason.AUTO, eval(s, a));
        Facts b = facts(2);
        b.targetId = 7;
        assertEquals(Reason.ALERT_TARGET, eval(s, b), "target acquired");
        // 命令变了
        State c = new State();
        Facts c1 = facts(1);
        c1.commandSig = 11;
        assertEquals(Reason.AUTO, eval(c, c1), "first observation is not a change");
        Facts c2 = facts(2);
        c2.commandSig = 12;
        assertEquals(Reason.ALERT_COMMAND, eval(c, c2));
        // 开始应呼救
        State d = new State();
        Facts d1 = facts(3);
        d1.callout = true;
        assertEquals(Reason.ALERT_CALLOUT, eval(d, d1));
        // 身边队友 3 tick 前挨打：窗口从那一 tick 起算
        State e = new State();
        Facts e1 = facts(50);
        e1.allyHurtAgo = 3;
        assertEquals(Reason.ALERT_ALLY, eval(e, e1));
        assertEquals(47 + K.alertTicks(), e.alertUntil());
        // 首领在 16 格内挨打
        State g = new State();
        Facts g1 = facts(5);
        g1.leader = true;
        g1.leaderDist = 10;
        g1.leaderHurtTime = 10;
        assertEquals(Reason.ALERT_LEADER, eval(g, g1));
        State far = new State();
        Facts g2 = facts(5);
        g2.leader = true;
        g2.leaderDist = 30;
        g2.leaderHurtTime = 10;
        assertEquals(Reason.AUTO, eval(far, g2), "leader hurt 30 blocks away");
    }

    @Test
    void lowHpWithAHostileAtFortyIsFull() {
        Facts f = facts(1);
        f.health = 6;
        f.hostile(9, 40, 0, 0, 0, 0, 0);
        assertEquals(Reason.LOW_HP, eval(new State(), f));
        Facts g = facts(1);
        g.health = 6;
        assertEquals(Reason.AUTO, eval(new State(), g), "low HP with nobody around");
    }

    @Test
    void allyFightingTenBlocksAwayIsHalf() {
        Facts f = facts(4);
        f.allyValid = true;
        f.allyContact = true;
        assertEquals(Reason.ALLY_FIGHT, eval(new State(), f));
    }

    @Test
    void contactIsRecordedForNeighboursOnly() {
        State s = new State();
        s.mark(10, Reason.NEAR);
        s.mark(11, Reason.ALERT_HURT);
        assertTrue(s.contactAt(10));
        assertFalse(s.contactAt(11), "an alert is not contact");
        s.mark(12, Reason.TTC);
        assertTrue(s.contactAt(12));
        assertTrue(s.contactAt(10), "the previous contact tick is kept");
    }

    @Test
    void realPlayerWithinWatchRangeIsAtLeastHalf() {
        Facts f = facts(1);
        f.watch = true;
        assertEquals(Reason.WATCH, eval(new State(), f));
        Facts g = facts(1);
        g.watch = true;
        g.hostile(9, 5, 0, 0, 0, 0, 0);
        assertEquals(Reason.NEAR, eval(new State(), g), "watch is a floor, not a cap");
    }

    @Test
    void rangedUnitWithTargetInRangeIsHalf() {
        Facts f = facts(1);
        f.ranged = true;
        assertEquals(Reason.RANGED, eval(new State(), f));
    }

    @Test
    void leaderTurningOrStoppingGivesHalfForTwentyTicks() {
        State s = new State();
        Reason r = null;
        for (int t = 0; t < 30; t++) {
            Facts f = facts(t);
            f.leader = true;
            f.following = true;
            f.leaderDist = 5;
            f.leaderX = t < 20 ? 0.25 * t : 5;
            f.leaderZ = t < 20 ? 0 : 0.25 * (t - 20);
            r = eval(s, f);
            if (t >= 12 && t < 20) assertEquals(Reason.AUTO, r, "steady march, tick " + t);
        }
        assertEquals(Reason.LEADER_TURN, r, "turned 90 degrees at tick 20");
        State st = new State();
        for (int t = 0; t < 30; t++) {
            Facts f = facts(t);
            f.leader = true;
            f.following = true;
            f.leaderX = t < 20 ? 0.25 * t : 5;
            r = eval(st, f);
        }
        assertEquals(Reason.LEADER_TURN, r, "stopped at tick 20");
        State nf = new State();
        for (int t = 0; t < 30; t++) {
            Facts f = facts(t);
            f.leader = true;
            f.following = false;
            f.leaderX = t < 20 ? 0.25 * t : 5;
            r = eval(nf, f);
        }
        assertEquals(Reason.AUTO, r, "not following the leader");
    }

    @Test
    void marchingStraightIsAutopilotATurnAheadForcesADecisionTick() {
        State s = new State();
        Facts f = facts(1);
        f.vx = 0.28;
        f.x = 0.5;
        f.z = 0.5;
        assertEquals(Reason.AUTO, eval(s, f));
        f.hasPath = true;
        f.footY = 0;
        for (int i = 0; i < 8; i++) f.step(i, 0, 0, true);
        assertFalse(Attention.mustDecide(s, f, K, 4), "straight level path: skip");
        Facts g = facts(1);
        g.vx = 0.28;
        g.x = 0.5;
        g.z = 0.5;
        g.hasPath = true;
        g.step(0, 0, 0, true);
        g.step(1, 0, 0, true);
        g.step(1, 0, 1, true);
        g.step(1, 0, 2, true);
        g.step(1, 0, 3, true);
        eval(s, g);
        assertTrue(Attention.mustDecide(s, g, K, 4), "90-degree turn within 4 x 0.28 + 1 blocks");
        Facts h = facts(1);
        h.vx = 0.28;
        h.x = 0.5;
        h.z = 0.5;
        h.hasPath = true;
        h.step(0, 0, 0, true);
        h.step(1, 1, 0, false);
        h.step(2, 1, 0, true);
        eval(s, h);
        assertTrue(Attention.mustDecide(s, h, K, 4), "step up ahead");
        Facts end = facts(1);
        end.vx = 0.28;
        end.x = 0.5;
        end.z = 0.5;
        end.hasPath = true;
        end.step(0, 0, 0, true);
        end.step(1, 0, 0, true);
        eval(s, end);
        assertTrue(Attention.mustDecide(s, end, K, 4), "path ends within the lookahead: must stop");
        assertTrue(Attention.pathSimple(end, K, 4, true), "following a moving leader: the end of the path moves along");
        Facts still = facts(1);
        still.hasPath = true;
        for (int i = 0; i < 8; i++) still.step(i, 0, 0, true);
        eval(s, still);
        assertTrue(Attention.mustDecide(s, still, K, 4), "on a path but not moving: starting or stuck");
        Facts direct = facts(1);
        direct.vx = 0.28;
        eval(s, direct);
        assertFalse(Attention.mustDecide(s, direct, K, 4), "no path (direct line to the leader): autopilot is fine");
    }

    @Test
    void zigzagGridPathAtAnAngleIsStillSimple() {
        // 约 27° 的直路在格子上是直、斜交替；移动方向沿整体方向，横向偏差 < 0.9
        double a = Math.atan2(1, 2);
        Facts f = facts(1);
        f.x = 0.5;
        f.z = 0.5;
        f.vx = 0.28 * Math.cos(a);
        f.vz = 0.28 * Math.sin(a);
        f.hasPath = true;
        int[][] cells = {{0, 0}, {1, 0}, {2, 1}, {3, 1}, {4, 2}, {5, 2}, {6, 3}, {7, 3}};
        for (int[] c : cells) f.step(c[0], 0, c[1], true);
        State s = new State();
        eval(s, f);
        assertTrue(Attention.pathSimple(f, K, 4));
    }

    @Test
    void manyHostilesBeyondTheListAreFull() {
        Facts f = facts(1);
        for (int i = 0; i <= Facts.MAX_HOSTILES; i++) f.hostile(i, 40, 0, 0, 0, 0, 0);
        assertTrue(f.overflow);
        assertEquals(Reason.NEAR, eval(new State(), f));
    }

    /** AG1128 R6 S-T9：数在 defaults.json attention，读法只校验——缺键抛，不回落代码默认 */
    @Test
    void paramsReadFromTheDefaultsBlockAndMissingKeysThrow() {
        var block = io.github.noncontextual.playerecho.brain.data.ContentRegistry.get().defaultsBlock("attention").deepCopy();
        block.addProperty("nearFull", 10.0);
        block.addProperty("autoPeriod", 2.0);
        Attention.Params p = Attention.Params.read(k -> io.github.noncontextual.playerecho.brain.data.JsonReq.num(block, k));
        assertEquals(10, p.nearFull());
        assertEquals(2, p.autoPeriod());
        assertEquals(K.ttcFull(), p.ttcFull());
        assertEquals(1, p.period(Reason.NEAR));
        assertEquals(2, p.period(Reason.MID));
        assertEquals(2, p.period(Reason.AUTO));
        assertEquals(24, K.nearFull(), "作者 11-28 选择题「24（现行）」");
        block.remove("reach");
        assertThrows(IllegalArgumentException.class, () -> Attention.Params.read(k -> io.github.noncontextual.playerecho.brain.data.JsonReq.num(block, k)));
    }

    @Test
    void reasonsFitTheProfilerBitsAndHaveTiers() {
        assertTrue(Reason.values().length <= 32);
        for (Reason r : Reason.values()) {
            assertEquals(r, Reason.of(r.ordinal()));
            assertEquals(r == Reason.NONE, r.tier == 0);
            assertTrue(r.key.startsWith("T" + (r.tier - 1) + ":") || r == Reason.NONE, r.key);
        }
    }

    /** 检查本身的成本（照报，不断言）：32 名敌对 + 抽查被瞄，最坏的一段 */
    @Test
    void evaluateCostMicrobench() {
        State s = new State();
        Facts f = facts(0);
        long sink = 0;
        int n = 200_000;
        for (int round = 0; round < 2; round++) {
            long t0 = System.nanoTime();
            for (int t = 0; t < n; t++) {
                f.clear(t);
                f.onGround = true;
                f.health = 20;
                f.lookValid = (t & 1) == 0;
                for (int i = 0; i < Facts.MAX_HOSTILES; i++) {
                    int k = f.hostile(i, 20 + i, 0, 30 - i, 0.1, 0, 0);
                    f.look(k, 0, 0, 1, false, false, false);
                }
                sink += eval(s, f).ordinal();
            }
            long ns = System.nanoTime() - t0;
            if (round == 1) System.out.printf(java.util.Locale.ROOT, "[attention] evaluate with %d hostiles: %.3f us per call (sink %d)%n",
                    Facts.MAX_HOSTILES, ns / 1e3 / n, sink);
        }
    }
}
