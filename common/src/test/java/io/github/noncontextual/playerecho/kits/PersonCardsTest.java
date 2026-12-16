package io.github.noncontextual.playerecho.kits;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** generation_1206 §1.2、G4.5：个体卡的档位 / 原剧打法按 (id, 时期) 查，时期没写的项回退到 id 级，都没有 = 跟兵种抽 */
class PersonCardsTest {
    private static Kits.PersonCard card(String json) {
        return Kits.personCard(JsonParser.parseString(json).getAsJsonObject(), "test");
    }

    @Test
    void eraOverridesTheIdDefaultItemByItem() {
        var cards = Map.of("ann", card("""
                {"tier": 2, "habits": {"a": 1, "b": "x"}, "eras": {"person:Ann.late": {"tier": 3, "habits": {"a": 5}}, "person:Ann.mid": {"habits": {"c": 2}}}}
                """));
        assertEquals(Map.of("a", 5.0, "b", "x"), Kits.cardHabits(cards, "Ann", "person:Ann.late"));
        assertEquals(Map.of("a", 1.0, "b", "x", "c", 2.0), Kits.cardHabits(cards, "Ann", "person:Ann.mid"));
        assertTrue(Kits.cardHabits(cards, "Bob", "person:Bob").isEmpty());
        assertEquals(Map.of("a", 5.0), Kits.cardHabits(cards, null, "person:Ann.late"), "a leader variant without a head is found by its kit key");
    }

    @Test
    void malformedHabitsAreDropped() {
        assertTrue(card("{\"habits\": {\"a\": {\"x\": 1}}}").habits().isEmpty());
    }

    /** 时期键是 kit 键；有名字的 kit 必须属于它所在的个体 id（C4：一张卡只在一处） */
    @Test
    void builtinCardsAreKeyedByTheirOwnPersonAndKit() {
        var builtin = java.util.Set.copyOf(Kits.allBuiltinIds());
        for (var e : Kits.personCards().entrySet())
            for (String kit : e.getValue().eras().keySet()) {
                assertTrue(builtin.contains(kit), kit + " is a built-in kit");
                String person = Kits.person(kit);
                assertTrue(person == null || person.equalsIgnoreCase(e.getKey()), kit + " belongs to " + person + ", not " + e.getKey());
            }
        assertEquals(Map.of("tier.glide", 2.0, "tier.firework", 2.0, "tier.maceSmash", 2.0), Kits.cardHabits("law:LettuceK"), "LettuceK's 律法领袖 variant");
        assertTrue(Kits.cardHabits("person:LettuceK").isEmpty(), "his other eras draw like the troop card");
        assertTrue(Kits.cardHabits("person:Wemmbu.wemmbu1").isEmpty(), "only the boss era of Wemmbu carries the boss habits");
        var boss = Kits.cardHabits("person:Wemmbu");
        assertEquals(3.0, boss.get("tier.maceSmash"));
        assertEquals("ground", boss.get("dive.takeoff"));
        for (String kit : new String[]{"person:ShoeBilly_", "person:TorrinTheTitan", "person:FerreMC"})
            assertEquals(boss, Kits.cardHabits(kit), kit + " plays like boss Wemmbu (owner 12-10)");
    }
}
