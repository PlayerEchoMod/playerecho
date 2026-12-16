package io.github.noncontextual.playerecho.brain.skill.ranged;

import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.ProfParams;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** 0.9.3 F1：已经可以放的这一发对着举起的盾拿住、拿满收起、放下后反应再放；档表读真 skills/bowShot.json，弩经 inherit 读同一档 */
class ShieldHoldTest {
    final ContentRegistry reg;

    ShieldHoldTest() throws Exception {
        reg = ContentRegistry.load(ContentRegistry.classpath());
    }

    ProfParams bow(int tier) {
        return reg.skill("bowShot").tier(String.valueOf(tier));
    }

    /** 盾一直举着：返回拿住后第几 tick 收起 */
    static int holdLength(ProfParams p, Rng rng) {
        ShieldHold h = new ShieldHold();
        for (int t = 0; t < 200; t++) if (h.ready(t, 1, true, p, rng) == ShieldHold.Verdict.AWAY) return t;
        return -1;
    }

    /** 拿住 5 tick 后放下：返回放下后第几 tick 放 */
    static int reaction(ProfParams p, Rng rng) {
        ShieldHold h = new ShieldHold();
        for (int t = 0; t < 5; t++) assertEquals(ShieldHold.Verdict.HOLD, h.ready(t, 1, true, p, rng));
        for (int t = 5; t < 50; t++) if (h.ready(t, 1, false, p, rng) == ShieldHold.Verdict.FIRE) return t - 5;
        return -1;
    }

    @Test
    void tierTablesAreMonotone() {
        int[][] holdRange = {null, {10, 25}, {30, 60}, {60, 100}}, reactRange = {null, {3, 7}, {1, 4}, {0, 2}};
        for (int tier = 1; tier <= 3; tier++) {
            Rng rng = Rng.seeded(tier);
            int minH = Integer.MAX_VALUE, maxH = 0, minR = Integer.MAX_VALUE, maxR = 0;
            for (int n = 0; n < 400; n++) {
                int h = holdLength(bow(tier), rng), r = reaction(bow(tier), rng);
                minH = Math.min(minH, h);
                maxH = Math.max(maxH, h);
                minR = Math.min(minR, r);
                maxR = Math.max(maxR, r);
            }
            assertEquals(holdRange[tier][0], minH, "tier " + tier + " hold min");
            assertEquals(holdRange[tier][1], maxH, "tier " + tier + " hold max");
            assertEquals(reactRange[tier][0], minR, "tier " + tier + " react min");
            assertEquals(reactRange[tier][1], maxR, "tier " + tier + " react max");
        }
    }

    @Test
    void crossbowReadsTheSameRowThroughInherit() {
        ProfParams cb = reg.skill("crossbowVolley").tier("3");
        assertEquals("volley", cb.method(), "own keys stay");
        assertEquals(bow(3).dist("shieldHold"), cb.dist("shieldHold"));
        assertEquals(bow(3).dist("shieldReact"), cb.dist("shieldReact"));
        assertEquals(30, reg.skill("crossbowVolley").shared().num("cooldown", -1), "shared row untouched");
    }

    @Test
    void neverBlockedFiresWithoutDrawing() {
        ShieldHold h = new ShieldHold();
        Rng rng = Rng.seeded(3);
        int[] draws = {0};
        Rng counting = new Rng() {
            public double nextDouble() { draws[0]++; return rng.nextDouble(); }
            public float nextFloat() { draws[0]++; return rng.nextFloat(); }
            public int nextInt(int bound) { draws[0]++; return rng.nextInt(bound); }
            public long nextLong() { draws[0]++; return rng.nextLong(); }
            public boolean nextBoolean() { draws[0]++; return rng.nextBoolean(); }
            public double nextGaussian() { draws[0]++; return rng.nextGaussian(); }
        };
        for (int t = 0; t < 10; t++) assertEquals(ShieldHold.Verdict.FIRE, h.ready(t, 1, false, bow(3), counting));
        assertEquals(0, draws[0], "no random draws unless a shield actually blocks the shot");
    }

    @Test
    void dropThenRaiseAgainKeepsThePerShotClock() {
        ShieldHold h = new ShieldHold();
        ProfParams p = bow(3);
        Rng rng = Rng.seeded(9);
        assertEquals(ShieldHold.Verdict.HOLD, h.ready(0, 1, true, p, rng));
        // 放下又马上举起：接着等，本发的 shieldHold 从第一次拿住算
        h.ready(1, 1, false, p, rng);
        int away = -1;
        for (int t = 2; t < 200 && away < 0; t++) if (h.ready(t, 1, true, p, rng) == ShieldHold.Verdict.AWAY) away = t;
        assertTrue(away >= 60 && away <= 100, "away at " + away);
        // 换目标：新的一发
        assertEquals(ShieldHold.Verdict.FIRE, h.ready(201, 2, false, p, rng));
    }

    /** 11-11 修订：盾只禁止对着它放；近处（≤ shieldDrawRange 7）或拿满收起后的退避期里才不开拉，退避按目标、长度 = 本发 shieldHold */
    @Test
    void startIsBlockedOnlyNearOrDuringTheBackOff() {
        ProfParams p = bow(3);
        assertEquals(7, p.num("shieldDrawRange", -1), "shared key");
        assertEquals(7, reg.skill("crossbowVolley").tier("3").num("shieldDrawRange", -1), "crossbow inherits the shared key too");
        ShieldHold h = new ShieldHold();
        assertFalse(h.blocksStart(0, 1, true, 12, p), "far: pre-draw allowed");
        assertTrue(h.blocksStart(0, 1, true, 7, p), "near (≤ 7): no draw start");
        assertFalse(h.blocksStart(0, 1, false, 3, p), "shield down: never blocks");
        Rng rng = Rng.seeded(5);
        int away = -1;
        for (int t = 0; t < 200 && away < 0; t++) if (h.ready(t, 1, true, p, rng) == ShieldHold.Verdict.AWAY) away = t;
        h.reset();
        assertTrue(h.blocksStart(away + 1, 1, true, 12, p), "back-off after a timed-out hold");
        assertTrue(h.blocksStart(2 * away - 1, 1, true, 12, p));
        assertFalse(h.blocksStart(2 * away, 1, true, 12, p), "back-off lasts the drawn shieldHold (" + away + ")");
        assertFalse(h.blocksStart(away + 1, 2, true, 12, p), "per target");
        assertFalse(h.blocksStart(away + 1, 1, false, 12, p), "shield down during the back-off: draw as usual");
    }
}
