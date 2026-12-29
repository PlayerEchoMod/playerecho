package io.github.noncontextual.playerecho.brain.assign;

import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.TierDistribution;
import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

/** Wraith 拆开后（MA1210）：熟练度自己写，其余普通战斗习惯仍与指挥官同源 */
class WraithDrawTest {
    @Test void invisibilityIsAnExplicitRankCapability() {
        for (String rank : List.of("soldier", "general", "commander", "slicee", "wraith", "wraith_spear", "wraith_cart")) {
            var profile = UnitDraw.unit(ContentRegistry.get(), rank, Rng.seeded(41), 41).profile();
            boolean wraith = rank.startsWith("wraith");
            assertEquals(1, profile.num("arrival.buffs", -1), rank);
            assertEquals(wraith ? 1 : 0, profile.num("invisibility.renew", -1), rank);
        }
    }
    /** MA1210：Wraith 自己写熟练度，不再垫指挥官层；指挥官降一档不带着 Wraith 走 */
    @Test void wraithOwnsItsTrainingSeparateFromTheCommander() {
        var reg = ContentRegistry.get(); var w = reg.unit(ContentRegistry.NULL, "wraith");
        var c = reg.unit(ContentRegistry.NULL, "commander");
        assertEquals(List.of("null/wraith", "null", "defaults"), w.chain);
        for (String role : List.of("wraith_spear", "wraith_cart"))
            assertSame(w.layers().getFirst(), reg.unit(ContentRegistry.NULL, role).layers().get(1), role);
        assertEquals(Spread.of(c), Spread.of(w));
        for (String atom : TierChainTest.MACE_AIR) {
            assertEquals(2, TierDistribution.add(w, atom), atom);
            assertEquals(1, TierDistribution.add(c, atom), atom);
        }
        assertEquals(c.prefs("maceOpener"), w.prefs("maceOpener"));
    }
    @Test void theSharedWraithHabitsStillMatchTheCommanderAtTheSameSeed() {
        var reg = ContentRegistry.get();
        var prev = Repertoire.stored();
        try {
            Repertoire.set(Repertoire.of("full"));
            for (long seed = 0; seed < 128; seed++) {
                var w = UnitDraw.unit(reg, "wraith", Rng.seeded(seed), seed);
                var c = UnitDraw.unit(reg, "commander", Rng.seeded(seed), seed);
                var wDraws = new java.util.TreeMap<>(w.drawn());
                var cDraws = new java.util.TreeMap<>(c.drawn());
                wDraws.remove("style.crossbow");
                cDraws.remove("style.crossbow");
                // 熟练度不同（MA1210）：档本身与按 armorSwap 档抽的背包节奏 inv.stepGap（InvPaceDraw）不比
                wDraws.keySet().removeIf(k -> k.startsWith("tier.") || k.equals("inv.stepGap") || k.equals("inv.fetchTicks") || k.startsWith("inv.container."));
                cDraws.keySet().removeIf(k -> k.startsWith("tier.") || k.equals("inv.stepGap") || k.equals("inv.fetchTicks") || k.startsWith("inv.container."));
                assertEquals(cDraws, wDraws, "shared draws seed=" + seed);
                assertEquals(c.labels(), w.labels(), "categorical choices seed=" + seed);
                var wh = w.profile().habitTree(); var ch = c.profile().habitTree();
                wh.remove("invisibility"); ch.remove("invisibility");
                wh.remove("tier"); ch.remove("tier");
                wh.getAsJsonObject("inv").remove("stepGap"); ch.getAsJsonObject("inv").remove("stepGap");
                wh.getAsJsonObject("inv").remove("fetchTicks"); ch.getAsJsonObject("inv").remove("fetchTicks");
                wh.getAsJsonObject("inv").remove("container"); ch.getAsJsonObject("inv").remove("container");
                wh.getAsJsonObject("style").remove("crossbow");
                ch.getAsJsonObject("style").remove("crossbow");
                wh.getAsJsonObject("style").remove("mace");
                ch.getAsJsonObject("style").remove("mace");
                wh.getAsJsonObject("style").remove("tntCart");
                ch.getAsJsonObject("style").remove("tntCart");
                wh.getAsJsonObject("mace").remove("riptideBias");
                ch.getAsJsonObject("mace").remove("riptideBias");
                wh.getAsJsonObject("offhand").remove("riptide");
                ch.getAsJsonObject("offhand").remove("riptide");
                assertEquals(ch, wh, "shared habits seed=" + seed);
            }
            Repertoire.set(Repertoire.of("canon"));
            var wCanon = UnitDraw.unit(reg, "wraith", Rng.seeded(7), 7);
            var cCanon = UnitDraw.unit(reg, "commander", Rng.seeded(7), 7);
            assertTrue(wCanon.profile().num("dive.boost.use", 0) > 0, "wraith keeps firework dive in canon");
            assertEquals(0, cCanon.profile().num("dive.boost.use", -1), "commander stays canon-restricted");
        } finally {
            Repertoire.set(prev);
        }
    }

    @Test void allWraithRolesPreferTheCrossbowButKeepTheBowAvailable() {
        for (String role : List.of("wraith", "wraith_spear", "wraith_cart")) {
            for (long seed = 0; seed < 32; seed++) {
                var h = UnitDraw.unit(ContentRegistry.get(), role, Rng.seeded(seed), seed).profile();
                assertTrue(h.num("style.crossbow", 0) > h.num("style.bow", 0), role);
                assertTrue(h.num("style.bow", 0) > 0, role);
            }
        }
    }
}
