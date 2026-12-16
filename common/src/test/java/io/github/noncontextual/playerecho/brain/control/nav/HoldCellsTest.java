package io.github.noncontextual.playerecho.brain.control.nav;

import io.github.noncontextual.playerecho.brain.core.Vec3;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** 驻扎站格（HoldCells）：平地 16 人两两 ≥ SPACING、紧凑；7 × 7 台子只收台面、格不够时放宽间距 */
class HoldCellsTest {
    @Test
    void flatSixteenSpacedAndCompact() {
        var g = new PathSearchTest.Grid();
        List<Vec3> cells = HoldCells.flood(g, 0.5, 0, 0.5, 3, (x, f, z) -> true);
        List<Vec3> got = HoldCells.pick(cells, 16, HoldCells.SPACING);
        assertEquals(16, got.size());
        for (int i = 0; i < got.size(); i++)
            for (int j = i + 1; j < got.size(); j++)
                assertTrue(Math.hypot(got.get(i).x() - got.get(j).x(), got.get(i).z() - got.get(j).z()) >= HoldCells.SPACING - 1e-9);
        for (Vec3 c : got) assertTrue(Math.hypot(c.x() - 0.5, c.z() - 0.5) <= 6, "not compact: " + c);
    }

    @Test
    void platformOnlyTopAndRelaxes() {
        // 7 × 7 台面在 y = 4（脚高 5），周围是空的深坑：只有台面上的格
        var g = new PathSearchTest.Grid();
        g.box(-20, -10, -20, 20, -1, 20, Cell.OPEN);
        g.box(-3, 0, -3, 3, 4, 3, Cell.SOLID);
        List<Vec3> cells = HoldCells.flood(g, 0.5, 5, 0.5, 3, (x, f, z) -> Math.abs(x) <= 2 && Math.abs(z) <= 2);
        assertEquals(25, cells.size());
        for (Vec3 c : cells) assertEquals(5, c.y(), 1e-9);
        List<Vec3> got = HoldCells.pick(cells, 16, HoldCells.SPACING);
        assertEquals(16, got.size());
        long distinct = got.stream().distinct().count();
        assertEquals(16, distinct);
    }
}
