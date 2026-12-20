package io.github.noncontextual.playerecho.army;

import com.google.gson.JsonParser;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.data.Choice;
import io.github.noncontextual.playerecho.army.TroopFixture;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** PLAYER1213 P3：昵称规则表与 Choice（design/player_layer_1213.md §2b） */
class NameRulesTest {
    @Test void everyRankNamesWithAKnownRule() {
        Set<String> ids = NameRules.rules().keySet();
        assertTrue(ids.containsAll(Set.of("alnum", "underscored", "letters", "smp", "troop:null_wraith.made", "troop:null_wraith.canon_spoke")), ids.toString());
        for (TroopFixture r : TroopFixture.values()) assertTrue(r.naming == null || ids.contains(r.naming), r.faction + "/" + r.key + " naming " + r.naming);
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

    /** 作者 12-17：每条规则标 source，canon = 原剧名字，made = 自制（含生成器）；Wraith 身份跟着起名规则 */
    @Test void sourcesAndWraithFlags() {
        assertEquals(NameRules.CANON, NameRules.source("troop:null_wraith.canon_spoke"));
        assertEquals(NameRules.CANON, NameRules.source("troop:null_wraith.canon_pre_null"));
        assertTrue(NameRules.wraith("preset:troop:null_wraith.canon_pre_null"));
        // 作者 12-17：Spoke 之前（蓝）只有 Cytharam 与 Flbthp，其余 26 个原剧名在 Spoke 时期（绿）
        assertEquals(java.util.Set.of("Cytharam", "Flbthp"), Set.copyOf(((NameRules.Pool) NameRules.rules().get("troop:null_wraith.canon_pre_null")).names().labels()));
        assertEquals(26, ((NameRules.Pool) NameRules.rules().get("troop:null_wraith.canon_spoke")).names().labels().size());
        for (String id : List.of("alnum", "underscored", "letters", "smp", "troop:null_wraith.made"))
            assertEquals(NameRules.MADE, NameRules.source(id), id);
        assertTrue(NameRules.wraith("preset:troop:null_wraith.made") && NameRules.wraith("preset:troop:null_wraith.canon_spoke"));
        assertFalse(NameRules.wraith("preset:smp") || NameRules.wraith(null));
        assertEquals(NameRules.CANON, NameRules.source(JsonParser.parseString("{\"gen\":\"smp\",\"source\":\"canon\"}").getAsJsonObject()), "a datapack's claim is shown as written");
        assertEquals(NameRules.MADE, NameRules.source(JsonParser.parseString("{\"gen\":\"smp\"}").getAsJsonObject()));
        assertTrue(NameRules.poolNames().containsAll(List.of("Cytharam", "Baam")));
        // 作者 12-17：阵营兵种不用名字池，smp 起名、开服时查同名正版账号的皮（AccountSkins）
        assertFalse(NameRules.poolNames().contains("ShadowBerry"));
    }

    @Test void unknownRuleFallsBackToAlnum() {
        assertSame(NameRules.rules().get(NameRules.DEFAULT), NameRules.get("no_such_rule"));
    }

    /** 作者 12-17：池里的名字都在场时改用 smp，不加数字后缀（后缀名不是正版账号） */
    @Test void customPoolFallsBackToSmpOnceUsedUp() {
        var pool = NameRules.rule("t", JsonParser.parseString("{\"gen\":\"pool\",\"names\":{\"dist\":\"categorical\",\"p\":{\"Ann\":3,\"Bea\":1}}}").getAsJsonObject());
        assertThrows(IllegalArgumentException.class, () -> NameRules.rule("t", JsonParser.parseString("{\"gen\":\"pool\",\"names\":[\"Ann\"]}").getAsJsonObject()), "arrays are not a pool");
        assertThrows(IllegalArgumentException.class, () -> NameRules.rule("t", JsonParser.parseString("{\"gen\":\"pool\",\"names\":{\"dist\":\"categorical\",\"p\":{\"a b\":1}}}").getAsJsonObject()));
        Rng rng = Rng.seeded(3);
        Set<String> taken = new java.util.HashSet<>();
        for (int i = 0; i < 6; i++) assertTrue(taken.add(NameRules.fresh(taken::contains, pool, rng)));
        assertTrue(taken.size() == 6 && taken.containsAll(Set.of("Ann", "Bea")), taken.toString());
        assertTrue(taken.stream().noneMatch(n -> n.matches("(Ann|Bea)\\d+")), "no digit suffix: " + taken);
    }

    @Test void choiceIsFixedOrWeighted() {
        Rng rng = Rng.seeded(11);
        Choice one = Choice.of("troop:law_grunt.lettuce");
        assertTrue(one.fixed());
        assertEquals("troop:law_grunt.lettuce", one.draw(rng));
        Choice mix = Choice.parse(JsonParser.parseString("{\"dist\":\"categorical\",\"p\":{\"a\":3,\"b\":1,\"c\":0}}"));
        Map<String, Integer> n = new HashMap<>();
        for (int i = 0; i < 4000; i++) n.merge(mix.draw(rng), 1, Integer::sum);
        assertNull(n.get("c"));
        assertEquals(0.75, n.get("a") / 4000.0, 0.04);
        int a = 0;
        for (int i = 0; i < 4000; i++) if (mix.draw(rng, v -> v.equals("a")).equals("a")) a++;
        assertEquals(0.42, a / 4000.0, 0.04, "avoid rerolls up to labels − 1 times: 0.75³");
    }

    /** 审计 P0-1：名字空间占满时 fresh 有限次后返回 null，不死循环；容量按生成器算 */
    @Test void exhaustedRuleFailsFastAndCapacityCountsEveryGenerator() {
        var one = NameRules.rule("t", JsonParser.parseString("{\"gen\":\"chars\",\"chars\":\"a\",\"length\":1}").getAsJsonObject());
        assertEquals(1, NameRules.capacity(one));
        assertNull(assertTimeoutPreemptively(java.time.Duration.ofSeconds(5), () -> NameRules.fresh(n -> n.equals("a"), one, Rng.seeded(1))));
        var two = NameRules.rule("t", JsonParser.parseString("{\"gen\":\"chars\",\"chars\":\"ab\",\"length\":{\"dist\":\"uniform\",\"lo\":1,\"hi\":2,\"int\":true}}").getAsJsonObject());
        assertEquals(2 + 4, NameRules.capacity(two));
        assertEquals(26, NameRules.capacity(new NameRules.Letters()));
        assertEquals(Long.MAX_VALUE, NameRules.capacity(new NameRules.Smp()));
    }

    /** 池里还有空闲的名字就不转 smp（不放回抽）；Cytharam 在场时一定起 Flbthp，两个都在场才 smp */
    @Test void poolDrawsAFreeNameBeforeFallingBackToSmp() {
        var rule = NameRules.rules().get("troop:null_wraith.canon_pre_null");
        Rng first = new Rng() {
            public double nextDouble() { return 0; }
            public float nextFloat() { return 0; }
            public int nextInt(int bound) { return 0; }
            public long nextLong() { return 0; }
            public boolean nextBoolean() { return false; }
            public double nextGaussian() { return 0; }
        };
        String drawn = NameRules.fresh(n -> false, rule, first), other = drawn.equals("Cytharam") ? "Flbthp" : "Cytharam";
        assertEquals(drawn, NameRules.fresh(n -> false, rule, first), "this Rng always draws the same entry");
        assertEquals(other, NameRules.fresh(Set.of(drawn)::contains, rule, first), "the other pool name is free: no smp");
        assertEquals(drawn, NameRules.fresh(Set.of(other)::contains, rule, first));
        String both = NameRules.fresh(Set.of("Cytharam", "Flbthp")::contains, rule, Rng.seeded(1));
        assertNotNull(both);
        assertFalse(Set.of("Cytharam", "Flbthp").contains(both), "all pool names on field: smp");
    }
}
