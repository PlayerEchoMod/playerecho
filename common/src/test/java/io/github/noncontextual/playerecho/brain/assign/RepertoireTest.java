package io.github.noncontextual.playerecho.brain.assign;

import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.Difficulty;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RepertoireTest {
    @Test void jvmOverrideDoesNotRewriteStoredChoice() {
        String before = System.getProperty("playerecho.repertoire");
        var old = Repertoire.stored();
        try {
            Repertoire.set(Repertoire.of("canon"));
            System.setProperty("playerecho.repertoire", "full");
            assertEquals("full", Repertoire.current().id());
            assertEquals("canon", Repertoire.stored().id());
            assertEquals("full", Repertoire.next().id());
            Repertoire.set(Repertoire.next());
            assertEquals("canon", Repertoire.next().id());
            System.setProperty("playerecho.repertoire", "canon");
            assertEquals("canon", Repertoire.current().id());
        } finally {
            Repertoire.set(old);
            if (before == null) System.clearProperty("playerecho.repertoire"); else System.setProperty("playerecho.repertoire", before);
        }
    }

    @Test void namedOverlayChangesOpenersWithoutChangingAnyLevel() throws Exception {
        var reg = ContentRegistry.load(ContentRegistry.classpath());
        var old = Difficulty.current();
        try {
            for (var level : Difficulty.Preset.values()) {
                Difficulty.set(level);
                for (String rank : java.util.List.of("commander", "slicee")) for (int seed = 0; seed < 80; seed++) {
                    var source = reg.unit("null", rank);
                    var full = draw(Repertoire.apply(source, "null", rank, Repertoire.of("full")), seed);
                    var canon = draw(Repertoire.apply(source, "null", rank, Repertoire.of("canon")), seed);
                    double fullRatio = full.profile().num("mace.opener.windJump", -1) / full.profile().num("mace.opener.elytra", -1);
                    double canonRatio = canon.profile().num("mace.opener.windJump", -1) / canon.profile().num("mace.opener.elytra", -1);
                    assertEquals(2 * fullRatio, canonRatio, 1e-12);
                    assertEquals(0, canon.profile().num("mace.opener.pearlWind", -1));
                    assertEquals(0, canon.profile().num("dive.boost.use", -1));
                    assertEquals(0, canon.profile().num("firework.chainDown", -1));
                    assertTrue(full.profile().num("dive.boost.use", 0) > 0);
                    for (var entry : full.drawn().entrySet()) if (entry.getKey().startsWith("tier."))
                        assertEquals(entry.getValue(), canon.drawn().get(entry.getKey()), level + " " + entry.getKey());
                    assertEquals(level, Difficulty.current());
                }
            }
            var soldier = reg.unit("null", "soldier");
            assertSame(soldier, Repertoire.apply(soldier, "null", "soldier", Repertoire.of("canon")));
            // 作者 11-23 裁决：Wraith 原剧保留俯冲烟花
            var wraith = reg.unit("null", "wraith");
            assertSame(wraith, Repertoire.apply(wraith, "null", "wraith", Repertoire.of("canon")));
        } finally { Difficulty.set(old); }
    }

    private static HabitDraw.Result draw(io.github.noncontextual.playerecho.brain.data.ResolvedProfile profile, long seed) {
        return MaceDraw.draw(HabitDraw.draw(profile, Rng.seeded(seed)), Rng.seeded(seed ^ MaceDraw.SEED), seed);
    }
}
