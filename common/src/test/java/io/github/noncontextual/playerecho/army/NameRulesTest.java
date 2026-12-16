package io.github.noncontextual.playerecho.army;

import com.google.gson.JsonParser;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.data.Choice;
import io.github.noncontextual.playerecho.unit.UnitRank;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** PLAYER1213 P3：昵称规则表与 Choice（design/player_layer_1213.md §2b） */
class NameRulesTest {
    @Test void everyRankNamesWithAKnownRule() {
        Set<String> ids = NameRules.rules().keySet();
        assertTrue(ids.containsAll(Set.of("alnum", "underscored", "letters", "pool", "smp")), ids.toString());
        for (UnitRank r : NullArmy.Rank.values()) assertTrue(r.naming == null || ids.contains(r.naming), r.faction + "/" + r.key + " naming " + r.naming);
    }

    @Test void drawnNamesAreValidPlayerNames() {
        Rng rng = Rng.seeded(7);
        for (String id : NameRules.rules().keySet()) {
            for (int i = 0; i < 300; i++) {
                String n = RosterFixtures.fresh(x -> false, id, rng);
                if (id.equals("letters")) assertNotNull(n);
                assertTrue(io.github.noncontextual.playerecho.kits.PlayerNames.encodable(n), id + " → " + n);
            }
        }
        for (int i = 0; i < 300; i++) {
            String n = RosterFixtures.fresh(x -> false, "underscored", rng);
            assertTrue(n.length() >= 10 && n.length() <= 12 && n.equals(n.toLowerCase()), n);
        }
    }

    @Test void unknownRuleFallsBackToAlnum() {
        assertSame(NameRules.rules().get(NameRules.DEFAULT), NameRules.get("no_such_rule"));
    }

    @Test void customPoolAddsASuffixOnceUsedUp() {
        var pool = NameRules.rule("t", JsonParser.parseString("{\"gen\":\"pool\",\"names\":{\"dist\":\"categorical\",\"p\":{\"Ann\":3,\"Bea\":1}}}").getAsJsonObject());
        assertThrows(IllegalArgumentException.class, () -> NameRules.rule("t", JsonParser.parseString("{\"gen\":\"pool\",\"names\":[\"Ann\"]}").getAsJsonObject()), "arrays are not a pool");
        assertThrows(IllegalArgumentException.class, () -> NameRules.rule("t", JsonParser.parseString("{\"gen\":\"pool\",\"names\":{\"dist\":\"categorical\",\"p\":{\"a b\":1}}}").getAsJsonObject()));
        Rng rng = Rng.seeded(3);
        Set<String> taken = new java.util.HashSet<>();
        for (int i = 0; i < 6; i++) {
            String n = null;
            for (int a = 0; n == null || taken.contains(n); a++) n = NameRules.draw(pool, rng, a);
            taken.add(n);
        }
        assertTrue(taken.size() == 6, taken.toString());
        assertTrue(taken.stream().allMatch(n -> n.matches("(Ann|Bea)\\d{0,3}")), taken.toString());
    }

    @Test void choiceIsFixedOrWeighted() {
        Rng rng = Rng.seeded(11);
        Choice one = Choice.of("law:grunt");
        assertTrue(one.fixed());
        assertEquals("law:grunt", one.draw(rng));
        Choice mix = Choice.parse(JsonParser.parseString("{\"dist\":\"categorical\",\"p\":{\"a\":3,\"b\":1,\"c\":0}}"));
        Map<String, Integer> n = new HashMap<>();
        for (int i = 0; i < 4000; i++) n.merge(mix.draw(rng), 1, Integer::sum);
        assertNull(n.get("c"));
        assertEquals(0.75, n.get("a") / 4000.0, 0.04);
        int a = 0;
        for (int i = 0; i < 4000; i++) if (mix.draw(rng, v -> v.equals("a")).equals("a")) a++;
        assertEquals(0.42, a / 4000.0, 0.04, "avoid rerolls up to labels − 1 times: 0.75³");
    }
}
