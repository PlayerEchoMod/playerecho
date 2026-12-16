package io.github.noncontextual.playerecho.weapons;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** AC-MOB-ORBITAL-1：载荷（物种 × 数量）、合计上限、boss 排除、喷溅药水（作者 11-15）、旧档迁移、混装顺序、JSON、爆开初速（design/mob_orbital.md §3–4） */
class MobOrbitalConfigTest {
    private static final String WARDEN = "minecraft:warden", CREEPER = "minecraft:creeper";
    private static final String STRENGTH = "minecraft:strength", SLOWNESS = "minecraft:slowness", RESISTANCE = "minecraft:resistance";

    private static MobOrbitalConfig.Effect fx(String id, int amplifier, int ticks) { return new MobOrbitalConfig.Effect(id, amplifier, ticks, false); }

    /** 照原版 Potions 抄的一小份假表（单元测试没有注册表；真表与原版逐项对照在 GameTest AC-MOB-ORBITAL-7） */
    private static final Map<String, List<MobOrbitalConfig.Effect>> CATALOG = new java.util.LinkedHashMap<>();
    static {
        CATALOG.put("minecraft:turtle_master", List.of(fx(SLOWNESS, 3, 400), fx(RESISTANCE, 2, 400)));
        CATALOG.put("minecraft:long_turtle_master", List.of(fx(SLOWNESS, 3, 800), fx(RESISTANCE, 2, 800)));
        CATALOG.put("minecraft:strong_turtle_master", List.of(fx(SLOWNESS, 5, 400), fx(RESISTANCE, 3, 400)));
        CATALOG.put("minecraft:strength", List.of(fx(STRENGTH, 0, 3600)));
        CATALOG.put("minecraft:long_strength", List.of(fx(STRENGTH, 0, 9600)));
        CATALOG.put("minecraft:strong_strength", List.of(fx(STRENGTH, 1, 1800)));
        CATALOG.put("minecraft:slowness", List.of(fx(SLOWNESS, 0, 1800)));
        CATALOG.put("minecraft:long_slowness", List.of(fx(SLOWNESS, 0, 4800)));
        CATALOG.put("minecraft:strong_slowness", List.of(fx(SLOWNESS, 3, 400)));
        CATALOG.put("minecraft:healing", List.of(new MobOrbitalConfig.Effect("minecraft:instant_health", 0, 1, true)));
    }

    @Test void newRodIsEmpty() {
        var c = new MobOrbitalConfig();
        assertTrue(c.empty(), "no default species (owner 11-07: avoid misfires)");
        assertEquals(0, c.total());
        assertTrue(c.potions().isEmpty());
        assertTrue(c.sequence().isEmpty());
    }

    @Test void perSpeciesCountsMixAndClampAtZeroAndTotal() {
        var c = new MobOrbitalConfig();
        assertEquals(10, c.adjust(WARDEN, 10));
        assertEquals(10, c.adjust(WARDEN, 10));
        assertEquals(-1, c.adjust(WARDEN, -1));
        assertEquals(1, c.adjust(WARDEN, 1));
        assertEquals(12, c.adjust(CREEPER, 12));
        assertEquals(Map.of(WARDEN, 20, CREEPER, 12), c.payload(), "20 wardens + 12 creepers in one rod");
        assertEquals(32, c.total());
        assertEquals(-12, c.adjust(CREEPER, -20), "never below 0");
        assertFalse(c.payload().containsKey(CREEPER), "0 = not selected");
        assertEquals(80, c.adjust("minecraft:zombie", 95), "total capped at 100: only 80 more fit");
        assertEquals(100, c.total());
        assertEquals(0, c.adjust(CREEPER, 1), "full rod refuses more");
        assertEquals(0, c.adjust(CREEPER, -1), "removing an absent species is a no-op");
    }

    @Test void bossesAreRejectedEverythingElseIsKept() {
        var c = new MobOrbitalConfig();
        assertEquals(0, c.adjust("minecraft:ender_dragon", 1));
        assertEquals(0, c.adjust("minecraft:wither", 1));
        assertEquals(0, c.adjust("", 1));
        assertEquals(0, c.adjust(null, 1));
        assertTrue(c.empty());
        assertEquals(1, c.adjust("minecraft:elder_guardian", 1), "elder guardian is a structure mini-boss, not excluded");
        assertTrue(MobOrbitalConfig.boss("minecraft:wither"));
        assertFalse(MobOrbitalConfig.boss("minecraft:wither_skeleton"));
    }

    @Test void sequenceRoundRobinsSpecies() {
        var c = new MobOrbitalConfig();
        c.adjust(WARDEN, 3);
        c.adjust(CREEPER, 1);
        assertEquals(List.of(WARDEN, CREEPER, WARDEN, WARDEN), c.sequence());
    }

    /** 作者 11-15「按照原版真实喷溅药水能实现的属性」：取代旧的自由等级 I–X × 时长档；只收药水表里的，不重复，最多 8 瓶 */
    @Test void onlyCatalogPotionsUpToEight() {
        var c = new MobOrbitalConfig();
        assertTrue(c.addPotion("minecraft:strength", CATALOG));
        assertFalse(c.addPotion("minecraft:strength", CATALOG), "no duplicate");
        assertFalse(c.addPotion("minecraft:glowing", CATALOG), "no vanilla potion gives glowing");
        assertFalse(c.addPotion("minecraft:water", CATALOG), "effectless potions are not in the table");
        assertFalse(c.addPotion(null, CATALOG));
        for (String id : List.of("minecraft:long_strength", "minecraft:strong_strength", "minecraft:slowness", "minecraft:long_slowness",
                "minecraft:strong_slowness", "minecraft:turtle_master", "minecraft:healing")) assertTrue(c.addPotion(id, CATALOG), id);
        assertFalse(c.addPotion("minecraft:strong_turtle_master", CATALOG), "at most eight");
        c.removePotion("minecraft:strength");
        assertFalse(c.has("minecraft:strength"));
        assertEquals(7, c.potions().size());
        c.adjust(WARDEN, 5);
        c.clear();
        assertTrue(c.empty() && c.potions().isEmpty(), "clear empties payload and potions");
    }

    @Test void effectsAreThePotionsAndSameEffectResolvesLikeVanilla() {
        var c = new MobOrbitalConfig();
        c.addPotion("minecraft:strength", CATALOG);
        c.addPotion("minecraft:slowness", CATALOG);
        c.addPotion("minecraft:strong_strength", CATALOG);
        c.addPotion("minecraft:turtle_master", CATALOG);
        assertEquals(List.of(fx(STRENGTH, 0, 3600), fx(SLOWNESS, 0, 1800), fx(STRENGTH, 1, 1800), fx(SLOWNESS, 3, 400), fx(RESISTANCE, 2, 400)), c.effects(CATALOG),
                "each potion applies exactly its own effects, in order");
        assertEquals(List.of(fx(STRENGTH, 1, 1800), fx(SLOWNESS, 3, 400), fx(RESISTANCE, 2, 400)), c.merged(CATALOG), "stronger amplifier wins");
        var same = new MobOrbitalConfig();
        same.addPotion("minecraft:strength", CATALOG);
        same.addPotion("minecraft:long_strength", CATALOG);
        assertEquals(List.of(fx(STRENGTH, 0, 9600)), same.merged(CATALOG), "same amplifier: the longer one");
    }

    /** 旧档一行 → 含这种效果、等级不超过旧等级里最高的那瓶；同级按时长最近（无限 = 长效版），再同取效果少的；没有的丢掉 */
    @Test void oldEffectRowsMigrateToTheClosestVanillaPotion() {
        assertEquals("minecraft:strength", MobOrbitalConfig.migrate(STRENGTH, 1, 180, CATALOG));
        assertEquals("minecraft:strength", MobOrbitalConfig.migrate(STRENGTH, 1, 10, CATALOG));
        assertEquals("minecraft:long_strength", MobOrbitalConfig.migrate(STRENGTH, 1, 480, CATALOG));
        assertEquals("minecraft:long_strength", MobOrbitalConfig.migrate(STRENGTH, 1, -1, CATALOG), "old infinite = the long version");
        assertEquals("minecraft:strong_strength", MobOrbitalConfig.migrate(STRENGTH, 10, 60, CATALOG), "Strength X → the strongest vanilla strength");
        assertEquals("minecraft:strong_slowness", MobOrbitalConfig.migrate(SLOWNESS, 4, 30, CATALOG), "slowness IV: strong slowness over turtle master (no extra resistance)");
        assertEquals("minecraft:long_slowness", MobOrbitalConfig.migrate(SLOWNESS, 2, -1, CATALOG));
        assertEquals("minecraft:turtle_master", MobOrbitalConfig.migrate(RESISTANCE, 3, 10, CATALOG));
        assertEquals("minecraft:long_turtle_master", MobOrbitalConfig.migrate(RESISTANCE, 3, 480, CATALOG));
        assertEquals("minecraft:strong_turtle_master", MobOrbitalConfig.migrate(RESISTANCE, 5, 480, CATALOG), "Resistance V → the strongest vanilla resistance (IV)");
        assertNull(MobOrbitalConfig.migrate(RESISTANCE, 2, 180, CATALOG), "no vanilla potion gives Resistance I or II");
        assertNull(MobOrbitalConfig.migrate("minecraft:glowing", 1, 180, CATALOG), "no vanilla potion gives glowing");
        var raw = com.google.gson.JsonParser.parseString("{\"payload\":{\"minecraft:pig\":2},\"effects\":[{\"id\":\"minecraft:strength\",\"level\":2,\"seconds\":180},"
                + "{\"id\":\"minecraft:strength\",\"level\":3,\"seconds\":60},{\"id\":\"minecraft:glowing\",\"level\":1,\"seconds\":60},{\"id\":\"minecraft:slowness\",\"level\":1,\"seconds\":-1},{\"level\":1}]}");
        var old = MobOrbitalConfig.fromJson(raw, CATALOG);
        assertEquals(Map.of("minecraft:pig", 2), old.payload());
        assertEquals(List.of("minecraft:strong_strength", "minecraft:long_slowness"), old.potions(), "duplicates collapse, glowing and the bad row dropped");
        assertEquals(old.potions(), MobOrbitalConfig.fromJson(old.toJson(), CATALOG).potions(), "a migrated rod saves in the new form");
        assertFalse(old.toJson().has("effects"));
    }

    @Test void jsonRoundTripsAndDropsBadRows() {
        var c = new MobOrbitalConfig();
        c.adjust(WARDEN, 20); c.adjust(CREEPER, 12);
        c.addPotion("minecraft:long_strength", CATALOG); c.addPotion("minecraft:healing", CATALOG);
        var back = MobOrbitalConfig.fromJson(c.toJson(), CATALOG);
        assertEquals(c.payload(), back.payload());
        assertEquals(c.potions(), back.potions());
        var raw = com.google.gson.JsonParser.parseString("{\"payload\":{\"minecraft:wither\":3,\"minecraft:zombie\":-2,\"minecraft:pig\":150,\"minecraft:cow\":5},"
                + "\"potions\":[\"minecraft:strength\",\"minecraft:glowing\",3,\"minecraft:strength\",{\"id\":1}]}");
        var bad = MobOrbitalConfig.fromJson(raw, CATALOG);
        assertEquals(Map.of("minecraft:pig", 100), bad.payload(), "boss and non-positive rows dropped, total clamped, nothing left for the cow");
        assertEquals(List.of("minecraft:strength"), bad.potions(), "unknown, duplicate and malformed potion rows dropped");
        assertTrue(MobOrbitalConfig.fromJson(null, CATALOG).empty());
    }

    @Test void labels() {
        assertEquals("II", MobOrbitalConfig.roman(2));
        assertEquals("VI", MobOrbitalConfig.roman(6), "strong turtle master slowness");
        assertEquals("8:00", MobOrbitalConfig.clock(9600));
        assertEquals("1:30", MobOrbitalConfig.clock(1800));
        assertEquals("0:20", MobOrbitalConfig.clock(400));
    }

    @Test void burstSpreadsDownwardAtBurstSpeedInDistinctDirections() {
        int n = 32;
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (int i = 0; i < n; i++) {
            var v = MobOrbitalConfig.burst(i, n);
            double speed = Math.sqrt(v.x() * v.x() + v.y() * v.y() + v.z() * v.z());
            assertEquals(MobOrbitalConfig.BURST_SPEED, speed, 1e-9, "every mob leaves at the burst speed");
            assertTrue(v.y() < 0, "downward hemisphere");
            seen.add(Math.round(v.x() * 1e6) + "," + Math.round(v.z() * 1e6));
        }
        assertEquals(n, seen.size(), "no two mobs share a direction");
        assertEquals(-MobOrbitalConfig.BURST_SPEED, MobOrbitalConfig.burst(0, 1).y(), 1e-9, "a single mob drops straight down");
    }
}
