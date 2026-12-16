package io.github.noncontextual.playerecho.brain.core;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.noncontextual.playerecho.brain.control.LoadoutPlan;
import io.github.noncontextual.playerecho.brain.core.ItemCategories.Ctx;
import org.junit.jupiter.api.Test;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class ItemCategoriesTest {
    private static JsonObject preset() throws Exception {
        try (var in = ItemCategories.class.getResourceAsStream("/fakesoldiers/item_categories.json")) {
            return JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }

    private static ItemCategories table(String rows) throws Exception {
        var root = preset();
        root.add("rows", JsonParser.parseString("[" + rows + """
                ,{"id":"GLIDER","match":[]},{"id":"FOOD","match":[]},
                {"id":"APPLE","match":[]},{"id":"ENCHANTED_APPLE","match":[]}]
                """));
        return ItemCategories.parse(root);
    }

    @Test void presetAndBadRows() throws Exception {
        var root = preset();
        var rows = root.getAsJsonArray("rows");
        var log = ModLog.class.getDeclaredField("DATA_FAILURES");
        log.setAccessible(true);
        var gate = (Dbg.Gate.Once) log.get(null);
        var seen = Dbg.Gate.Once.class.getDeclaredField("seen");
        seen.setAccessible(true);
        Set<?> keys = (Set<?>) seen.get(gate);
        int base = rows.size();
        assertEquals(38, base);
        assertEquals(base, ItemCategories.parse(root).rows().size());
        for (int i = 1; i <= base; i++) assertFalse(keys.contains("item_categories.json#" + i));
        var bad = JsonParser.parseString("""
                [{}, {"id":"A","match":[],"when":[{"unknown":1}]},
                 {"id":"B","match":["cap:missing"]}, {"id":"C","match":[],"aliases":["aPpLe"]},
                 {"id":"D","match":[],"value":[1]}, {"id":"E","match":[],"state":"other"},
                 {"id":"F","match":[],"ender":"bad","below":0.25,"supplyOrder":1}]
                """).getAsJsonArray();
        rows.addAll(bad);
        rows.add(JsonParser.parseString("""
                {"id":"A","match":[]}
                """));
        for (int n = 0; n < 2; n++) {
            var result = ItemCategories.parse(root);
            assertEquals(base + 1, result.rows().size());
            assertNotNull(result.row("A"));
            assertNotNull(result.row("APPLE"));
            for (int i = 1; i <= bad.size(); i++) assertFalse(gate.pass("item_categories.json#" + (base + i)));
        }
        root.remove("reserveFree");
        assertThrows(RuntimeException.class, () -> ItemCategories.parse(root));
    }

    @Test void conditionsAndNestedGroups() throws Exception {
        var table = table("""
                {"id":"X","match":[],"state":"resident","when":[
                  {"fact":"spawn"},{"food":20},{"has":"GLIDER"},{"tier":"a","min":3,"default":3},
                  {"habit":"knows.reachSwap","above":-1},{"habit":"b","above":0,"default":1},
                  {"any":[[{"fact":"groundWings"}],[{"any":[[{"has":"APPLE"}]]}]]}]},
                {"id":"Y","match":[],"state":"resident","when":[{"tier":"hi","min":4}]},
                {"id":"Z","match":[],"state":"resident","when":[{"tier":"lo","min":0}]}
                """);
        var s = new Snapshot();
        s.mace.wearingElytra = true;
        s.inv.mainKinds[12] = "APPLE";
        var values = new HashMap<>(Map.of("tier.hi", 9.0, "tier.lo", -2.0));
        HabitNumbers h = values::getOrDefault;
        var carried = Ctx.of(s, h, false, s.inv.mainKinds).carried();
        var ok = new Ctx(h, 20, true, false, carried);
        var x = table.row("X");
        assertTrue(x.resident(ok));
        assertFalse(table.row("Y").resident(ok));
        assertTrue(table.row("Z").resident(ok));
        assertTrue(x.resident(new Ctx(h, 20, true, true, Set.of("GLIDER"))));
        assertFalse(x.resident(new Ctx(h, 20, true, false, Set.of("GLIDER"))));
        assertFalse(x.resident(new Ctx(h, 19, true, false, carried)));
        assertFalse(x.resident(new Ctx(h, 20, false, false, carried)));
        assertFalse(x.resident(new Ctx(h, 20, true, false, Set.of())));
        assertFalse(x.resident(new Ctx(null, 20, true, true, carried)));
        values.put("b", 0.0);
        assertFalse(x.resident(ok));
        assertTrue(Ctx.carried(new String[]{"A", null}, "B", false).containsAll(Set.of("A", "B")));
    }

    private static Ctx ctx(boolean spawn) {
        return new Ctx(null, 20, spawn, false, Set.of());
    }

    @Test void adjustmentReversesOrderAndProtectsResidentsAndFood() throws Exception {
        var table = table("""
                {"id":"A","match":[],"state":"resident","priority":3},
                {"id":"B","match":[],"state":"resident","priority":1,
                 "adjust":[{"when":[{"fact":"spawn"}],"add":3}]},
                {"id":"C","match":[],"keep":true}
                """);
        var v = new LoadoutPlan.Inv();
        Arrays.fill(v.kinds, 0, 9, "C");
        v.kinds[1] = "FOOD";
        v.kinds[2] = "OTHER";
        v.kinds[9] = "A";
        v.kinds[10] = "B";
        assertEquals(new LoadoutPlan.Move(9, 2), LoadoutPlan.plan(v, ctx(false), table).next());
        var p = LoadoutPlan.plan(v, ctx(true), table);
        assertEquals(10, p.perm()[2]);
        assertEquals(9, p.perm()[9]);
        assertEquals(1, p.perm()[1]);
    }

    @Test void spawnFillCountsEmptyFlexAndSkipsHeldSlots() {
        var v = new LoadoutPlan.Inv();
        Arrays.fill(v.kinds, 0, 9, "OTHER");
        v.reserved = 4;
        v.kinds[4] = null;
        v.kinds[10] = "WIND";
        v.kinds[11] = "BOX";
        v.kinds[12] = "FLIGHT_FIREWORK";
        v.kinds[13] = "BLOCKS";
        assertNull(LoadoutPlan.plan(v, ctx(true)).next());
        v.kinds[1] = v.kinds[3] = v.kinds[6] = v.kinds[7] = null;
        v.hold(1);
        assertNull(LoadoutPlan.plan(v, ctx(false)).next());
        var p = LoadoutPlan.plan(v, ctx(true)).perm();
        assertEquals(10, p[3]);
        assertEquals(12, p[6]);
        assertEquals(-1, p[1]);
        assertEquals(-1, p[4]);
        assertEquals(-1, p[7]);
        v.kinds[4] = "OTHER";
        v.kinds[7] = "OTHER";
        assertEquals(-1, LoadoutPlan.plan(v, ctx(true)).perm()[6]);
    }

    @Test void windFollowsCarriedMaceAndPreference() {
        var wind = ItemCategories.get().row("WIND");
        var s = new Snapshot();
        HabitNumbers defaults = (key, fallback) -> fallback;
        s.self.kitClass = "mace";
        assertFalse(wind.resident(Ctx.of(s, defaults, false, LoadoutPlan.Inv.of(s).kinds)));
        s.self.kitClass = "sword";
        s.inv.mainKinds[21] = "MACE";
        assertTrue(wind.resident(Ctx.of(s, defaults, false, LoadoutPlan.Inv.of(s).kinds)));
        assertFalse(wind.resident(Ctx.of(s, Map.of("style.mace", 0.0)::getOrDefault, false, LoadoutPlan.Inv.of(s).kinds)));
        s.inv.mainKinds[21] = null;
        s.inv.offhandKind = "MACE";
        assertTrue(wind.resident(Ctx.of(s, defaults, false, LoadoutPlan.Inv.of(s).kinds)));
    }

    @Test void conditionalKeepEndsWithItsCondition() {
        var v = new LoadoutPlan.Inv();
        Arrays.fill(v.kinds, 0, 9, "SWORD");
        v.kinds[6] = "WIND";
        v.kinds[10] = "TOTEM";
        assertEquals(new LoadoutPlan.Move(10, 6), LoadoutPlan.plan(v, ctx(true)).next());
        assertNull(LoadoutPlan.plan(v, new Ctx((key, fallback) -> fallback, 20, true, false, Set.of("MACE"))).next());
    }

    private record Facts(String capability) implements ItemCategories.ItemFacts {
        public boolean item(String id) { return false; }
        public boolean tag(String id) { return false; }
        public boolean cap(ItemCategories.Capability cap) { return capability.equals(cap.name()) || cap == ItemCategories.Capability.equippable; }
    }

    @Test void spareLeggingsNeverReplaceTheShieldAsAChestplate() {
        var table = ItemCategories.get();
        var v = new LoadoutPlan.Inv();
        Arrays.fill(v.kinds, 0, 9, "SWORD");
        v.kinds[4] = "SHIELD";
        for (var name : List.of("leggings", "boots", "helmet")) {
            v.kinds[9] = table.classify(new Facts(name));
            assertEquals(name.toUpperCase(Locale.ROOT), v.kinds[9]);
            assertNull(LoadoutPlan.plan(v, ctx(true)).next());
        }
        assertEquals("GLIDER", table.classify(new Facts("glider")));
        v.kinds[9] = table.classify(new Facts("chestplate"));
        assertEquals(new LoadoutPlan.Move(9, 4), LoadoutPlan.plan(v, ctx(true)).next());
    }

    @Test void invalidReferencesAreRemovedEvenBehindForwardReferences() throws Exception {
        var root = preset();
        var rows = root.getAsJsonArray("rows");
        int size = rows.size();
        rows.addAll(JsonParser.parseString("""
                [{"id":"BAD1","match":["item:stone"]},
                 {"id":"BAD2","match":[],"when":[{"any":[[{"has":"missing"}]]}]},
                 {"id":"BAD3","match":[],"requires":["BAD4"]},
                 {"id":"BAD4","match":[],"refines":"missing"},
                 {"id":"BAD5","match":[],"cat":"missing"},
                 {"id":"BAD6","match":[],"adjust":[{"when":[{"has":"BAD3"}],"add":1}]}]
                """).getAsJsonArray());
        root.getAsJsonObject("eat").getAsJsonArray("hold").add("BAD3");
        var parsed = ItemCategories.parse(root);
        assertEquals(size, parsed.rows().size());
        assertEquals(ItemCategories.get().eat(), parsed.eat());
        root.addProperty("prefetchWaitTicks", 0);
        assertThrows(IllegalArgumentException.class, () -> ItemCategories.parse(root));
    }

    @Test void armorAndSnapshotHintsComeFromRows() throws Exception {
        var root = preset();
        for (var element : root.getAsJsonArray("rows")) {
            var row = element.getAsJsonObject();
            if ("BOOTS".equals(row.get("id").getAsString())) row.remove("armor");
            if ("WIND".equals(row.get("id").getAsString())) {
                row.addProperty("id", "GUST");
                row.addProperty("armor", true);
            }
        }
        var table = ItemCategories.parse(root);
        assertTrue(table.armor("GUST"));
        assertFalse(table.armor("BOOTS"));
        var s = new Snapshot();
        s.mace.wind = 3;
        assertEquals("GUST", LoadoutPlan.Inv.of(s, table).kinds[3]);
        assertEquals(99, table.row("GLIDER").priority());
    }

    @Test void compiledSelectorsAreBoundOnceAndPreserveRowOrder() {
        var table = ItemCategories.get();
        int[] bound = {0};
        var classify = table.<String>compile(match -> {
            bound[0]++;
            return item -> item.equals(match.item()) || match.cap() == ItemCategories.Capability.food;
        });
        int count = bound[0];
        assertTrue(count > 0);
        for (int i = 0; i < 100; i++) {
            assertEquals("APPLE", classify.apply(ItemIds.GOLDEN_APPLE));
            assertEquals("FOOD", classify.apply("other"));
        }
        assertEquals(count, bound[0]);
    }
}
