package io.github.noncontextual.playerecho.brain.control.route;

import io.github.noncontextual.playerecho.brain.control.route.Goals.Goal;
import io.github.noncontextual.playerecho.brain.control.route.Goals.Source;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class GoalsTest {
    private static final class Unit implements Goals.Holder {
        final Goals goals = new Goals();

        @Override
        public Goals goals() {
            return goals;
        }
    }

    @Test
    void goalOfIsTheLastGoalSetAndNullBeforeAny() {
        Unit u = new Unit();
        assertNull(Goals.goalOf(u));
        Goal follow = new Goal(Source.FOLLOW, "w", new Vec3(1, 64, 2), 2, Float.NaN, true, false);
        Goal cell = new Goal(Source.STAND_CELL, "w", new Vec3(3.5, 64, 4.5), 0.3, Float.NaN, false, false);
        u.goals.set(follow, 10);
        assertSame(follow, Goals.goalOf(u));
        assertTrue(u.goals.fresh(10));
        assertFalse(u.goals.fresh(11));
        // 同一 tick 后登记的覆盖先登记的（最后交给寻路器的那一个）
        u.goals.set(cell, 10);
        assertSame(cell, Goals.goalOf(u));
        assertEquals(10, u.goals.setAt());
        u.goals.clear();
        assertNull(Goals.goalOf(u));
    }

    @Test
    void goalShapeAreaCellFacing() {
        Goal area = new Goal(Source.FOLLOW, "w", new Vec3(0, 64, 0), 2, Float.NaN, true, false);
        assertTrue(area.area());
        assertFalse(area.facing());
        assertTrue(area.reached(new Vec3(1.9, 64, 0)));
        assertFalse(area.reached(new Vec3(2.1, 64, 0.5)));
        Goal cell = new Goal(Source.GATE_STEP, "w", new Vec3(5.5, 64, 5.5), -1, 90f, false, true);
        assertEquals(0, cell.radius());
        assertFalse(cell.area());
        assertTrue(cell.facing());
        assertTrue(cell.reached(new Vec3(5.1, 64, 5.9)));
        assertFalse(cell.reached(new Vec3(6.1, 64, 5.5)));
        assertThrows(NullPointerException.class, () -> new Goal(null, "w", Vec3.ZERO, 0, 0, true, false));
        assertThrows(NullPointerException.class, () -> new Goal(Source.FOLLOW, "w", null, 0, 0, true, false));
    }

    @Test
    void standCellsGoToReservationsOneCellPerSoldierAndOneSoldierPerCell() {
        Reservations r = Reservations.get();
        r.clear(Reservations.Kind.STAND);
        UUID a = UUID.randomUUID(), b = UUID.randomUUID();
        try {
            Goals.holdStand(a, "w", 1, 64, 1, 10);
            assertEquals(a, Goals.standOf("w", 1, 64, 1, 10));
            assertNull(Goals.standOf("x", 1, 64, 1, 10));
            assertEquals(a, r.occupiedBy("w", 1, 64, 1, b, 10, Reservations.Kind.STAND));
            assertNull(r.occupiedBy("w", 1, 64, 1, a, 10, Reservations.Kind.STAND), "自己的站格不挡自己");
            // 换格：旧格空出来
            Goals.holdStand(a, "w", 2, 64, 1, 11);
            assertNull(Goals.standOf("w", 1, 64, 1, 11));
            assertEquals(a, Goals.standOf("w", 2, 64, 1, 11));
            // 同一格重分给 b：a 不再占格
            Goals.holdStand(b, "w", 2, 64, 1, 12);
            assertEquals(b, Goals.standOf("w", 2, 64, 1, 12));
            assertNull(r.holdOf(a, Reservations.Kind.STAND, 12));
            // a 释放不影响 b
            Goals.freeStand(a);
            assertEquals(b, Goals.standOf("w", 2, 64, 1, 12));
            // 事件驱动写、不续期：很久以后仍有效
            assertEquals(b, Goals.standOf("w", 2, 64, 1, 12 + 10_000_000L));
            Goals.freeStand(b);
            assertNull(Goals.standOf("w", 2, 64, 1, 12));
            // 兵离场（全部种类一起放）也放站格
            Goals.holdStand(a, "w", 3, 64, 3, 13);
            r.release(a);
            assertNull(Goals.standOf("w", 3, 64, 3, 13));
        } finally {
            r.clear(Reservations.Kind.STAND);
        }
    }

    /** 平地：每格 floor 在 y = 63，脚 64 */
    private static final Goals.Footing FLAT = (x, y, z) -> y == 63 ? new Goals.Foot(new Vec3(x + .5, 64, z + .5), java.util.List.of()) : null;

    @Test
    void landingNearScoresTheRingAsBefore() {
        Vec3 center = new Vec3(.5, 64, .5);
        Goals.Landing l = Goals.ringLanding("w", center, null, FLAT, java.util.Set.of());
        assertNotNull(l);
        double r = Math.hypot(l.goal().at().x() - center.x(), l.goal().at().z() - center.z());
        assertEquals(3, r, 1e-9, "|r-3| 最小");
        assertEquals(Source.FOLLOW, l.goal().source());
        assertFalse(l.goal().area());
        assertTrue(l.goal().exact());
        // from 在 +x：同分里取离 from 近的
        Goals.Landing near = Goals.ringLanding("w", center, new Vec3(40.5, 64, .5), FLAT, java.util.Set.of());
        assertEquals(new Vec3(3.5, 64, .5), near.goal().at());
        assertEquals(Reservations.pack(3, 63, 0), near.floor());
    }

    @Test
    void thirtySoldiersOnOneLeaderGetDistinctLandingCells() {
        Reservations r = Reservations.get();
        r.clear(Reservations.Kind.LANDING);
        try {
            Vec3 center = new Vec3(.5, 64, .5);
            java.util.Set<Long> cells = new java.util.HashSet<>();
            for (int i = 0; i < 30; i++) {
                UUID who = UUID.randomUUID();
                double a = i * Math.PI * 2 / 30;
                Goals.Landing l = Goals.landingNear(who, "w", center, new Vec3(Math.cos(a) * 50, 64, Math.sin(a) * 50), FLAT, 100 + i);
                assertNotNull(l, "第 " + i + " 名");
                Goals.holdLanding(who, l, 100 + i);
                assertTrue(cells.add(l.floor()), "第 " + i + " 名与别兵同格");
                assertEquals(who, r.holder(new Reservations.Resource(Reservations.Kind.LANDING, "w", l.floor()), 100 + i).owner);
            }
            // 自己的旧格不挡自己；换格放掉旧的
            UUID me = UUID.randomUUID();
            Goals.Landing first = Goals.landingNear(me, "w", center, null, FLAT, 200);
            Goals.holdLanding(me, first, 200);
            assertEquals(first.floor(), Goals.landingNear(me, "w", center, null, FLAT, 201).floor());
            // 过期后格子空出来
            assertTrue(r.heldByOthers(Reservations.Kind.LANDING, "w", me, 200 + Goals.LANDING_TTL + 200).isEmpty());
        } finally {
            r.clear(Reservations.Kind.LANDING);
        }
    }

    @Test
    void bossScopeIsOnByDefault() {
        assertNull(System.getProperty("playerecho.bossScope"));
        assertTrue(Goals.BOSS_SCOPE, "B3-2：与 Boss 追敌经 M0 同批默认开");
    }
}
