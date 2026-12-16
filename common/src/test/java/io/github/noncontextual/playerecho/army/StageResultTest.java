package io.github.noncontextual.playerecho.army;

import io.github.noncontextual.playerecho.unit.Position;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class StageResultTest {
    @Test
    void partialRowsKeepTheirOwnCountsAndOriginalLimits() {
        var rows = new StageResult.Rows();
        var soldiers = Position.troop("soldier", 5);
        var second = new Position("rear", soldiers.value());
        var full = StageResult.regular(10, 10);
        assertNull(StageResult.regular(9, 10));
        assertEquals(10, full.cap());
        assertEquals(StageResult.Limit.UNITS, full.limit());
        for (int i = 0; i < 5; i++)
            rows.add(new Reinforcement.Step(1, soldiers, i, null, null), "士兵", i < 3 ? StageResult.success("Bot" + i) : full);
        rows.add(new Reinforcement.Step(1, second, 0, null, null), "士兵", full);
        rows.add(new Reinforcement.Step(2, second, 0, null, null), "士兵", full);
        var person = Positions.named("slicee");
        var cap = StageResult.personal("slicee", 0);
        assertNull(StageResult.personal("slicee", 1));
        assertEquals(12, cap.cap());
        assertEquals(StageResult.Limit.FIGHTERS, cap.limit());
        rows.add(new Reinforcement.Step(2, person, 0, null, null), "_slicee", cap);
        assertEquals(3, rows.spawned());
        assertEquals(3, rows.byKey.get("1/soldier").spawned);
        assertEquals(2, rows.byKey.get("1/soldier").missing.get(full));
        assertEquals(0, rows.byKey.get("2/rear").spawned);
        assertEquals(List.of("1/soldier 缺 士兵 2（NULL 上限 10 已满）", "1/rear 缺 士兵 1（NULL 上限 10 已满）",
                "2/rear 缺 士兵 1（NULL 上限 10 已满）", "2/slicee 缺 _slicee 1（重锤手上限 12 已满）"), rows.shortages());
    }
}
