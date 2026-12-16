package io.github.noncontextual.playerecho.brain.core;

import io.github.noncontextual.playerecho.brain.data.HabitView;
import org.junit.jupiter.api.Test;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

class CrowdRuleTest {
    static final Vec3 SELF = Vec3.ZERO, TARGET = new Vec3(0, 0, 3);
    static final CrowdRule.Mate MATE = new CrowdRule.Mate(2, new Vec3(0.8, 0, 0), 0);
    static HabitView habit(Map<String, Double> values) {
        return new HabitView() {
            public double num(String key, double fallback) { return values.getOrDefault(key, fallback); }
            public String str(String key, String fallback) { return fallback; }
        };
    }
    static Snapshot.CrowdView step(CrowdRule r, long tick, CrowdRule.Mate mate, boolean blocked, double use, Rng rng) {
        Snapshot.CrowdView v = new Snapshot.CrowdView();
        r.spacing(tick, SELF, TARGET, true, blocked, mate, habit(Map.of("crowd.spaceUse", use)), () -> 3, rng, v);
        return v;
    }
    @Test void sideStepOnlyForMateOnSameTarget() {
        Rng rng = Rng.seeded(1);
        CrowdRule r = new CrowdRule();
        for (int t = 0; t < 4; t++) assertEquals(0, step(r, t, MATE, false, 1, rng).sideTicks);
        Snapshot.CrowdView start = step(r, 4, MATE, false, 1, rng);
        assertTrue(start.sideTicks >= 4 && start.sideTicks <= 10);
        assertEquals(1, start.sideStep, "+x 的队友应向 -x 避让（目标在 +z）");
        int active = 1;
        for (int t = 5; t < 100; t++) if (step(r, t, MATE, false, 1, rng).sideTicks > 0) active++;
        assertEquals(start.sideTicks, active, "持续事件不重抽；横移和不应期不重触发");
        for (CrowdRule.Mate bad : new CrowdRule.Mate[]{new CrowdRule.Mate(2, MATE.pos(), 90),
                new CrowdRule.Mate(2, new Vec3(1.2, 0, 0), 0), new CrowdRule.Mate(2, new Vec3(0.8, 1.5, 0), 0)}) {
            r = new CrowdRule();
            for (int t = 0; t < 30; t++) assertEquals(0, step(r, t, bad, false, 1, rng).sideTicks);
        }
        assertFalse(CrowdRule.sameTarget(SELF, new Vec3(0, 0, 6), MATE));
        r = new CrowdRule();
        step(r, 0, MATE, false, 1, rng);
        assertEquals(0, step(r, 4, null, false, 1, rng).sideTicks, "反应到期原人离开即取消");
        int n = 0;
        for (int i = 0; i < 1000; i++) {
            r = new CrowdRule();
            step(r, 0, MATE, false, 0.67, rng);
            if (step(r, 4, MATE, false, 0.67, rng).sideTicks > 0) n++;
        }
        assertEquals(0.67, n / 1000.0, 0.03);
    }
    @Test void crosshairIsAnIndependentTriggerAndMustRemainBlocked() {
        Rng rng = Rng.seeded(8);
        CrowdRule r = new CrowdRule();
        step(r, 0, null, true, 1, rng);
        assertTrue(step(r, 4, null, true, 1, rng).sideTicks > 0);
        r = new CrowdRule();
        step(r, 0, null, true, 1, rng);
        assertEquals(0, step(r, 4, null, false, 1, rng).sideTicks);
    }
    @Test void missingCooldownSamplesCannotRearmPersistentEvent() {
        Rng rng = Rng.seeded(3);
        CrowdRule r = new CrowdRule();
        step(r, 0, MATE, false, 1, rng);
        int duration = step(r, 4, MATE, false, 1, rng).sideTicks;
        for (int t = 5; t < 4 + duration; t++) step(r, t, MATE, false, 1, rng);
        for (int t = 4 + duration; t < 100; t++) {
            CrowdRule.Mate observed = r.needsMate(t) ? MATE : null;
            assertEquals(0, step(r, t, observed, false, 1, rng).sideTicks);
        }
        step(r, 100, null, false, 1, rng);
        step(r, 101, MATE, false, 1, rng);
        assertTrue(step(r, 105, MATE, false, 1, rng).sideTicks > 0);
        r.target(7);
        assertEquals(0, step(r, 106, MATE, false, 1, rng).sideTicks, "换目标清掉旧横移");
    }
    @Test void sideIsChosenFromThePositionAfterReaction() {
        CrowdRule rule = new CrowdRule();
        Rng rng = Rng.seeded(7);
        step(rule, 0, MATE, false, 1, rng);
        var crossed = new CrowdRule.Mate(MATE.id(), new Vec3(-0.8, 0, 0), 90);
        assertEquals(-1, step(rule, 4, crossed, false, 1, rng).sideStep);
    }
    @Test void directlyBlockedLeftBiasMatchesTheClientLeftKey() {
        var front = new CrowdRule.Mate(2, new Vec3(0, 0, 0.8), 0);
        assertEquals(-1, CrowdRule.direction(SELF, TARGET, front, 1, Rng.seeded(2)));
        assertEquals(1, CrowdRule.direction(SELF, TARGET, front, 0, Rng.seeded(2)));
    }
}
