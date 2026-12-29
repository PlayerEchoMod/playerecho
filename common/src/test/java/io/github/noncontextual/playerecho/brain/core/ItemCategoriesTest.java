package io.github.noncontextual.playerecho.brain.core;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.noncontextual.playerecho.brain.control.LoadoutPlan;
import io.github.noncontextual.playerecho.brain.core.ItemCategories.Ctx;
import org.junit.jupiter.api.Test;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class ItemCategoriesTest {
    private static JsonObject preset() throws Exception {
        return ItemCategories.bundled(BundledData.root());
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
        var bundled = ItemCategories.get();
        assertEquals(38, bundled.rows().stream().filter(row -> row.box() == null || row.box().resource() < ItemCategories.STASH).count());
        assertEquals("TNT_CART", bundled.box(14).id());
        assertEquals("minecraft:tnt_minecart", bundled.box(14).match().getFirst().item());
        assertEquals(4, bundled.stacks(14));
        assertEquals("RAIL", bundled.box(15).id());
        assertEquals("minecraft:rail", bundled.box(15).match().getFirst().item());
        assertEquals(1, bundled.stacks(15));
        var sample = table("""
                {"id":"EXTRA","match":["item:test:extra"],"box":31,"below":0.5,"supplyOrder":2}
                """);
        assertSame(sample.row("EXTRA"), sample.box(31));
        assertEquals(1, sample.stacks(31));
        assertNull(sample.box(17));
        assertEquals(base, ItemCategories.parse(root).rows().size());
        for (int i = 1; i <= base; i++) assertFalse(keys.contains("item_categories.json#" + i));
        var bad = JsonParser.parseString("""
                [{}, {"id":"A","match":[],"when":[{"unknown":1}]},
                 {"id":"B","match":["cap:missing"]}, {"id":"C","match":[],"aliases":["aPpLe"]},
                 {"id":"D","match":[],"value":[1]}, {"id":"E","match":[],"start":"other"},
                 {"id":"F","match":[],"ender":"bad","below":0.25,"supplyOrder":1},
                 {"id":"G","match":["item:test:g"],"box":14,"below":0.25,"supplyOrder":1},
                 {"id":"H","match":["item:test:h"],"box":17,"below":0.25,"supplyOrder":1},
                 {"id":"I","match":["item:test:i"],"box":32,"below":0.25,"supplyOrder":1}]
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
                {"id":"X","match":[],"start":3,"when":[
                  {"has":"GLIDER"},{"tier":"a","min":3,"default":3},
                  {"habit":"knows.reachSwap","above":-1},{"habit":"b","above":0,"default":1},
                  {"any":[[{"has":"MISSING_NOW"}],[{"any":[[{"has":"APPLE"}]]}]]}]},
                {"id":"MISSING_NOW","match":[]},
                {"id":"Y","match":[],"start":3,"when":[{"tier":"hi","min":4}]},
                {"id":"Z","match":[],"start":3,"when":[{"tier":"lo","min":0}]}
                """);
        var s = new Snapshot();
        s.mace.wearingElytra = true;
        s.inv.mainKinds[12] = "APPLE";
        var values = new HashMap<>(Map.of("tier.hi", 9.0, "tier.lo", -2.0));
        HabitNumbers h = values::getOrDefault;
        var carried = Ctx.of(s, h, s.inv.mainKinds).carried();
        var ok = new Ctx(h, carried);
        var x = table.row("X");
        assertEquals(3, x.start(ok));
        assertEquals(0, table.row("Y").start(ok));
        assertEquals(3, table.row("Z").start(ok));
        assertEquals(3, x.start(new Ctx(h, Set.of("GLIDER", "MISSING_NOW"))));
        assertEquals(0, x.start(new Ctx(h, Set.of("GLIDER"))));
        assertEquals(0, x.start(new Ctx(h, Set.of())));
        assertEquals(0, x.start(new Ctx(null, carried)));
        values.put("b", 0.0);
        assertEquals(0, x.start(ok));
        assertTrue(Ctx.carried(new String[]{"A", null}, "B", false).containsAll(Set.of("A", "B")));
    }

    @Test void windFollowsCarriedMaceAndPreference() {
        var wind = ItemCategories.get().row("WIND");
        var s = new Snapshot();
        HabitNumbers defaults = (key, fallback) -> fallback;
        s.self.kitClass = "mace";
        assertEquals(0, wind.start(Ctx.of(s, defaults, LoadoutPlan.Inv.of(s).kinds)));
        s.self.kitClass = "sword";
        s.inv.mainKinds[21] = "MACE";
        assertTrue(wind.start(Ctx.of(s, defaults, LoadoutPlan.Inv.of(s).kinds)) > 0);
        assertEquals(0, wind.start(Ctx.of(s, Map.of("style.mace", 0.0)::getOrDefault, LoadoutPlan.Inv.of(s).kinds)));
        s.inv.mainKinds[21] = null;
        s.inv.offhandKind = "MACE";
        assertTrue(wind.start(Ctx.of(s, defaults, LoadoutPlan.Inv.of(s).kinds)) > 0);
    }

    private record Facts(String capability) implements ItemCategories.ItemFacts {
        public boolean item(String id) { return false; }
        public boolean tag(String id) { return false; }
        public boolean cap(ItemCategories.Capability cap) { return capability.equals(cap.name()) || cap == ItemCategories.Capability.equippable; }
    }

    @Test void spareLeggingsNeverReplaceTheShieldAsAChestplate() {
        var table = ItemCategories.get();
        var v = new LoadoutPlan.Inv();
        Arrays.fill(v.kinds, 0, 9, "MACE");
        var use = new Ctx((key, fallback) -> 3, Set.of());
        for (int h = 0; h < 9; h++) if (h != 4) v.hold(h);
        v.kinds[4] = "SHIELD";
        for (var name : List.of("leggings", "boots", "helmet")) {
            v.kinds[9] = table.classify(new Facts(name));
            assertEquals(name.toUpperCase(Locale.ROOT), v.kinds[9]);
            assertNull(LoadoutPlan.next(v, use));
        }
        assertEquals("GLIDER", table.classify(new Facts("glider")));
        v.kinds[9] = table.classify(new Facts("chestplate"));
        assertEquals(4, LoadoutPlan.next(v, use).to());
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
                 {"id":"BAD5","match":[],"cat":"missing"}]
                """).getAsJsonArray());
        var parsed = ItemCategories.parse(root);
        assertEquals(size, parsed.rows().size());
        root.addProperty("reserveFree", 37);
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
