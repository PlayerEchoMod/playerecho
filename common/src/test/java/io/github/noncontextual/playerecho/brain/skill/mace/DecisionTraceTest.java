package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.assign.UnitDraw;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** 决策 trace 本身可重放：同一名兵同种子跑两遍逐项相同（第 6 步改选招时拿它做前后对照） */
class DecisionTraceTest {
    @Test
    void sameSeedSameTrace() throws Exception {
        ContentRegistry reg = ContentRegistry.load(ContentRegistry.classpath());
        List<Map<String, Object>> buckets = DecisionTrace.buckets().subList(0, 16);
        for (String type : new String[]{"soldier", "general", "commander", "slicee"}) {
            for (int i = 0; i < 10; i++) {
                long seed = type.hashCode() * 31L + i;
                List<String> a = DecisionTrace.trace(UnitDraw.unit(reg, type, Rng.seeded(seed), seed).profile(), seed, buckets);
                List<String> b = DecisionTrace.trace(UnitDraw.unit(reg, type, Rng.seeded(seed), seed).profile(), seed, buckets);
                assertFalse(a.isEmpty());
                assertEquals(a, b, type + "/" + i);
            }
        }
    }
}
