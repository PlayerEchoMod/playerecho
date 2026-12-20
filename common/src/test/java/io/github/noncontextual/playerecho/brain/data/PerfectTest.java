package io.github.noncontextual.playerecho.brain.data;

import io.github.noncontextual.playerecho.army.Proficiencies;
import io.github.noncontextual.playerecho.brain.core.Dist;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PerfectTest {
    @Test void errorKeysAreNoiseOthersAreNot() {
        for (String k : new String[]{"void.glideAimSd", "sdAlong", "timingErrTicks", "etaNoise", "noise", "terminalHeightSigma", "leadErr", "drift", "jitter", "over", "floor", "ouDeg", "react", "void.react", "judge", "simple", "refractory"})
            assertTrue(Perfect.noise(k), k);
        for (String k : new String[]{"reaction", "reactMul", "overrideHold", "minPitch", "addSlow", "order", "hesitate", "inputLag", "spread"})
            assertFalse(Perfect.noise(k), k);
    }

    @Test void wrapperZeroesNoiseAndVariance() {
        ProfParams base = new ProfParams() {
            public int tier() { return 3; }
            public String method() { return "m"; }
            public Dist dist(String key) { return new Dist.Normal(5, 2, false); }
            public double num(String key, double fallback) { return 7; }
        };
        ProfParams p = Perfect.of(base);
        assertEquals(0, p.num("aimSd", -1));
        assertEquals(7, p.num("minPitch", -1));
        assertEquals(new Dist.Fixed(0), p.dist("timingErrTicks"));
        assertEquals(new Dist.Normal(5, 0, false), p.dist("timing"));
    }

    @Test void hiddenLevelZeroIsAboveTheTopTier() {
        assertTrue(Perfect.on(Proficiencies.tierOf(0)));
        assertFalse(Perfect.on(Proficiencies.tierOf(1)));
        assertEquals(Proficiencies.PERFECT, Proficiencies.pinOf(0));
        assertEquals(3, Proficiencies.pinOf(3));
    }

    /** 自建熟练度能固定在等级 0，抽出来就是完全体；分布里仍不收 0 */
    @Test void aCustomProficiencyCanBeFixedAtZero() {
        var p = new Proficiencies.Proficiency("t0", null, new com.google.gson.JsonPrimitive(0), 0, java.util.Map.of());
        assertTrue(Perfect.on(Proficiencies.custom(p, new Proficiencies.Seat(0), io.github.noncontextual.playerecho.brain.core.Rng.seeded(1)).get("tier.base")));
        assertEquals(1, Proficiencies.levelOdds(p.base(), null)[0]);
        var fixed = new Proficiencies.Proficiency("t1", null, new com.google.gson.JsonPrimitive(1), 0, java.util.Map.of());
        java.util.function.BiPredicate<Integer, Difficulty.Preset> on = (pin, d) -> Perfect.on(Proficiencies.custom(fixed, new Proficiencies.Seat(pin, d), io.github.noncontextual.playerecho.brain.core.Rng.seeded(1)).get("tier.base"));
        assertTrue(on.test(0, Difficulty.Preset.HACKER), "hacker lifts a fixed level");
        assertFalse(on.test(2, Difficulty.Preset.HACKER), "a level given to the bot itself stays");
        assertFalse(on.test(0, Difficulty.Preset.PERFECT));
        var dist = com.google.gson.JsonParser.parseString("{\"dist\":\"empirical\",\"values\":{\"0\":1}}");
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> new Proficiencies.Proficiency("d", null, dist, 0, java.util.Map.of()));
    }
}
