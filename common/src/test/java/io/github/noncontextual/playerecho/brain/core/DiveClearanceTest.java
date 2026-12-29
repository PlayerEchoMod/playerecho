package io.github.noncontextual.playerecho.brain.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** 他还能拐多少：展着翅膀拐得远，收了翅膀只能挪一点；我动得晚，他就来不及跟 */
class DiveClearanceTest {
    private static DiveForecast.Path line(double perTick) {
        return new DiveForecast.Path() {
            public int length() { return DiveForecast.HORIZON + 1; }
            public double x(int k) { return perTick * k; }
            public double y(int k) { return 0; }
            public double z(int k) { return 0; }
            public double height(int k) { return DiveForecast.HEIGHT; }
        };
    }

    @Test
    void steeringDiverClosesTheGap() {
        var diver = new DiveForecast.Body(0, 12, 0, 0, -0.8, 0);
        var me = new DiveForecast.Body(0, 0, 0, 0, 0, 0);
        var falls = DiveForecast.forecast(diver, false, 0, 0, 5, me, true, 0, true);
        double stand = falls.risk(line(0), line(0)), run = falls.risk(line(0.5), line(0));
        assertTrue(stand > .9, "standing still is in reach: " + stand);
        assertTrue(run < .1, "a man without wings cannot follow: " + run);
        var level = new DiveForecast.Body(0, 12, 0, 0, 0, 0);
        var now = DiveForecast.forecast(level, true, 0, 0, 0, me, true, 0, true);
        assertTrue(now.immediate().first() > 0);
        assertTrue(now.risk(line(0), line(0)) > .5);
        var inbound = new DiveForecast.Body(0, 8, -17, 0, 0, 1.4);
        var later = DiveForecast.forecast(inbound, true, 0, 0, 0, me, true, 0, true);
        assertNotNull(later.delayed());
        assertTrue(later.delayed().start() > 0 && later.delayed().first() > later.delayed().start());
        assertTrue(later.risk(line(0), line(0)) > .5);
    }

    @Test
    void noContactWindowIsInfinite() {
        var diver = new DiveForecast.Body(0, 1, 0, 0, 0, 0);
        var me = new DiveForecast.Body(0, 0, 0, 0, 0, 0);
        var landing = diver.withVel(0, -1, 0);
        assertEquals(0, DiveForecast.forecast(landing, true, 0, 0, 5, me, true, 0, true).risk(line(0), line(0)));
    }

    /** 从第 go tick 起横着冲出去 */
    private static DiveForecast.Path dash(int go, double perTick) {
        return new DiveForecast.Path() {
            public int length() { return DiveForecast.HORIZON + 1; }
            public double x(int k) { return perTick * Math.max(0, k - go); }
            public double y(int k) { return 0; }
            public double z(int k) { return 0; }
            public double height(int k) { return DiveForecast.HEIGHT; }
        };
    }

    /** 同样高、同样快：展着翅的早躲没用，他拐过来；收了翅膀的来不及拐 */
    @Test
    void wingsLetHimFollowAnEarlyDodge() {
        var me = new DiveForecast.Body(0, 0, 0, 0, 0, 0);
        var diver = new DiveForecast.Body(0, 26, 0, 0, -1.5, 0.1);
        var wings = DiveForecast.forecast(diver, true, 0, 80, 9, me, true, 0, true);
        var bare = DiveForecast.forecast(diver, false, 0, 80, 9, me, true, 0, true);
        double early = wings.risk(dash(0, 0.5), line(0));
        assertTrue(early > .9, "wings follow: " + early);
        assertTrue(bare.risk(dash(0, 0.5), line(0)) < .1);
        var near = DiveForecast.forecast(new DiveForecast.Body(0, 13, 0, 0, -1.5, 0.1), true, 0, 80, 9, me, true, 0, true);
        double late = near.risk(dash(0, 1.2), line(0));
        assertTrue(late < early, late + " vs " + early);
    }

    /** 被风弹吹开的人离得远还会拐回来，贴着头顶被吹开就来不及 */
    @Test
    void windThrownEarlyLetsHimComeBack() {
        var high = DiveForecast.again(new DiveForecast.Body(0, 30, 0, 0.3, 0, 0), 1, true, 0, 80, line(0), 0, 5);
        assertTrue(high.chance() > .9 && high.fall() > 15, high.toString());
        var low = DiveForecast.again(new DiveForecast.Body(0, 6, 0, 0.9, 0.4, 0), 0, false, 0, 80, line(0), 0, 5);
        assertTrue(low.chance() * DiveForecast.maceBonus(low.fall()) < high.chance() * DiveForecast.maceBonus(high.fall()) / 2, low.toString());
    }
}
