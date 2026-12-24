package io.github.noncontextual.playerecho.brain.core;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** 仪式阵型的站位（AC-CEREMONY-2-13 单元部分）：每种阵型的几何、朝向取最近 90°、站位互不重叠、编号紧凑 */
class CeremonyFormationTest {
    private static void at(Vec3 v, double x, double z, String why) {
        assertNotNull(v, why);
        assertEquals(x, v.x(), 1e-9, why + " x");
        assertEquals(z, v.z(), 1e-9, why + " z");
    }

    @Test void shapesBehindTheLeaderFacingPlusZ() {
        // 首领朝 +Z（yaw 0）：身后 = −Z，右 = −X
        at(CeremonyFormation.offset(Ceremony.Formation.LINE, 0, 3, 2, 0), 2, -2, "line left end");
        at(CeremonyFormation.offset(Ceremony.Formation.LINE, 1, 3, 2, 0), 0, -2, "line centre");
        at(CeremonyFormation.offset(Ceremony.Formation.LINE, 2, 3, 2, 0), -2, -2, "line right end");
        at(CeremonyFormation.offset(Ceremony.Formation.COLUMN, 0, 3, 2, 0), 0, -2, "column first");
        at(CeremonyFormation.offset(Ceremony.Formation.COLUMN, 2, 3, 2, 0), 0, -6, "column third");
        // 5 人方阵：3 列，第二行从身后 2d 起
        at(CeremonyFormation.offset(Ceremony.Formation.SQUARE, 0, 5, 2, 0), 2, -2, "square row 1 col 1");
        at(CeremonyFormation.offset(Ceremony.Formation.SQUARE, 4, 5, 2, 0), 0, -4, "square row 2 col 2");
        at(CeremonyFormation.offset(Ceremony.Formation.SQUARE, 8, 24, 2, 0, 8), 7, -4, "custom row width");
        at(CeremonyFormation.offset(Ceremony.Formation.SQUARE, 4, 5, 2, 0, 4), 0, -4, "short final row");
        Vec3 c0 = CeremonyFormation.offset(Ceremony.Formation.CIRCLE, 0, 4, 2, 0);
        at(c0, 2, 0, "circle: radius = max(d, n d / 2pi) = 2");
        double big = 16 * 2 / (2 * Math.PI);
        assertEquals(big, Math.hypot(CeremonyFormation.offset(Ceremony.Formation.CIRCLE, 5, 16, 2, 0).x(), CeremonyFormation.offset(Ceremony.Formation.CIRCLE, 5, 16, 2, 0).z()), 1e-9,
                "a big circle grows so neighbours stay one spacing apart");
        assertNull(CeremonyFormation.offset(Ceremony.Formation.KEEP, 0, 3, 2, 0));
        assertNull(CeremonyFormation.offset(Ceremony.Formation.LINE, 3, 3, 2, 0), "index out of range");
    }

    @Test void orientationSnapsToTheNearestRightAngle() {
        assertEquals(90, CeremonyFormation.snap(70));
        assertEquals(-180, CeremonyFormation.snap(-160), 0);
        // 首领朝 −X（yaw 90，转头 20° 以内不变）：身后 = +X，右 = −Z
        for (double yaw : new double[]{75, 90, 110})
            at(CeremonyFormation.offset(Ceremony.Formation.LINE, 0, 3, 2, yaw), 2, 2, "facing −X at yaw " + yaw);
        at(CeremonyFormation.offset(Ceremony.Formation.COLUMN, 0, 1, 3, 180), 0, 3, "facing −Z: behind = +Z");
    }

    @Test void stationsNeverOverlap() {
        for (Ceremony.Formation f : new Ceremony.Formation[]{Ceremony.Formation.LINE, Ceremony.Formation.COLUMN, Ceremony.Formation.SQUARE, Ceremony.Formation.CIRCLE})
            for (int n = 1; n <= 24; n++) {
                Set<String> seen = new HashSet<>();
                for (int i = 0; i < n; i++) {
                    Vec3 v = CeremonyFormation.offset(f, i, n, 1, 37);
                    assertTrue(Math.hypot(v.x(), v.z()) > 0.5, f + " never on the leader");
                    assertTrue(seen.add(Math.round(v.x() * 10) + "," + Math.round(v.z() * 10)), f + " n=" + n + " i=" + i + " overlaps");
                }
            }
    }

    @Test void slotsAreCompactPerLeaderAndSizeIsTheGroup() {
        FormationSlots<String, String> s = new FormationSlots<>();
        java.util.Map<String, String> living = new java.util.LinkedHashMap<>();
        living.put("a", "L"); living.put("b", "L"); living.put("c", "M"); living.put("d", "L");
        s.update(living);
        assertEquals(3, s.size("d"));
        assertEquals(1, s.size("c"));
        assertEquals(2, s.slot("d"));
        living.remove("a");
        s.update(living);
        assertEquals(2, s.size("b"));
        assertEquals(0, s.slot("d"), "the last one fills the freed slot");
        assertEquals(0, s.size("a"));
    }
}
