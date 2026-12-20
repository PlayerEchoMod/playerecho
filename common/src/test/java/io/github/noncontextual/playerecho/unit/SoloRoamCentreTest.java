package io.github.noncontextual.playerecho.unit;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

/** 独立 Bot 的漫步中心（FreeRoam.soloCentre）：追动着的目标不逐 tick 换中心；搜完 / 打完以那一刻脚下为中心，不回 home */
class SoloRoamCentreTest {
    static final UnitOrders.Pt HOME = pt(0, 0);

    static UnitOrders.Pt pt(double x, double z) {
        return new UnitOrders.Pt("minecraft:overworld", x, 64, z, 0f);
    }

    @Test
    void centreStaysPutWhileChasingAMovingTarget() {
        FreeRoam r = new FreeRoam();
        for (int t = 0; t < 20; t++) assertSame(HOME, r.soloCentre(7, null, () -> fail("no re-centre while the target is in sight"), HOME));
        UnitOrders.Pt first = pt(30, 5);
        assertSame(first, r.soloCentre(7, first, () -> fail("searching"), HOME));
        for (int t = 1; t < 20; t++) assertSame(first, r.soloCentre(7, pt(30 + t, 5), () -> fail("searching"), HOME), "moving belief re-centred at tick " + t);
        assertSame(first, r.soloCentre(7, null, () -> fail("seen again"), HOME));
        assertSame(first, r.soloCentre(7, pt(60, 60), () -> fail("lost again"), HOME), "same target lost again keeps its centre");
        UnitOrders.Pt other = pt(-40, 9);
        assertSame(other, r.soloCentre(8, other, () -> fail("new search"), HOME), "a different searched target moves the centre");
    }

    @Test
    void searchEndOrKillRecentresWhereTheBotStands() {
        FreeRoam r = new FreeRoam();
        r.soloCentre(7, pt(30, 5), () -> fail("searching"), HOME);
        UnitOrders.Pt here = pt(25, 2);
        assertSame(here, r.soloCentre(-1, null, () -> here, HOME), "search over: roam where the bot is");
        for (int t = 0; t < 10; t++) assertSame(here, r.soloCentre(-1, null, () -> pt(99, 99), HOME), "idle centre latched once");

        FreeRoam k = new FreeRoam();
        for (int t = 0; t < 5; t++) k.soloCentre(3, null, () -> fail("in sight"), HOME);
        UnitOrders.Pt death = pt(-12, 40);
        assertSame(death, k.soloCentre(-1, null, () -> death, HOME), "killed in sight: no return to home");
    }

    @Test
    void endingMidAirLocksTheFirstLandingSpot() {
        FreeRoam r = new FreeRoam();
        UnitOrders.Pt searched = pt(30, 5);
        r.soloCentre(7, searched, () -> fail("searching"), HOME);
        for (int t = 0; t < 10; t++) assertSame(searched, r.soloCentre(-1, null, () -> null, HOME), "airborne: keep the old centre at tick " + t);
        UnitOrders.Pt landed = pt(33, 8);
        assertSame(landed, r.soloCentre(-1, null, () -> landed, HOME));
        assertSame(landed, r.soloCentre(-1, null, () -> pt(50, 50), HOME), "locked once on landing");

        FreeRoam k = new FreeRoam();
        k.soloCentre(3, null, () -> fail("in sight"), HOME);
        k.soloCentre(-1, null, () -> null, HOME);
        k.soloCentre(4, null, () -> fail("in sight"), HOME);
        assertSame(HOME, k.soloCentre(4, null, () -> fail("new fight cancels the pending landing lock"), HOME));
    }

    @Test
    void neverFoughtOrOtherWorldUsesHome() {
        FreeRoam r = new FreeRoam();
        assertSame(HOME, r.soloCentre(-1, null, () -> fail("never engaged"), HOME));
        r.soloCentre(7, pt(30, 5), () -> fail("searching"), HOME);
        UnitOrders.Pt nether = new UnitOrders.Pt("minecraft:the_nether", 1, 64, 1, 0f);
        assertSame(nether, r.soloCentre(7, null, () -> fail("in sight"), nether));
    }
}
