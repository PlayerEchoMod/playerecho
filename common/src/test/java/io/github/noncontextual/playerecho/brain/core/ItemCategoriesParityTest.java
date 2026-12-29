package io.github.noncontextual.playerecho.brain.core;

import io.github.noncontextual.playerecho.brain.control.HotbarLayout.Cat;
import io.github.noncontextual.playerecho.brain.control.LoadoutPlan;
import io.github.noncontextual.playerecho.brain.data.PickupRequests;
import io.github.noncontextual.playerecho.kits.EnderSupply;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** design/item_categories.md §6.1 */
class ItemCategoriesParityTest {
    private static boolean extension(ItemCategories.Row row) {
        return row.box() != null && row.box().resource() > ItemCategories.STASH;
    }

    private static final String VALUES = """
            15.0 1 0.65 box ender_chest minecraft:ender_chest
            14.0 1 0.45 8.0 totem minecraft:totem_of_undying
            16.0 1 0.35 enchanted_apple minecraft:enchanted_golden_apple #heal.enchanted
            12.0 1 0.60 glider minecraft:elytra #glider
            11.0 1 0.55 mace #mace
            10.0 1 0.60 trident minecraft:trident
            8.5 1 0.60 bow minecraft:bow sword axe spear crossbow armor chestplate leggings helmet boots
            7.0 1 0.70 water_bucket minecraft:water_bucket shield minecraft:shield
            6.0 1 0.80 flint minecraft:flint_and_steel
            5.0 4 0.18 tnt_cart minecraft:tnt_minecart
            4.0 4 0.15 1.0 pearl minecraft:ender_pearl
            3.6 4 0.12 breeze_rod minecraft:breeze_rod
            3.2 4 0.12 apple golden_apple minecraft:golden_apple #heal
            3.0 8 0.08 firework flight_firework minecraft:firework_rocket
            2.6 8 0.08 wind wind_charge minecraft:wind_charge
            2.4 4 0.15 potion invis_potion
            2.2 8 0.12 rail minecraft:rail
            2.0 8 0.08 xp xp_bottle minecraft:experience_bottle
            1.6 8 0.10 food #food
            1.4 16 0.08 arrow
            1.2 8 0.08 cobweb minecraft:cobweb
            1.0 32 0.06 blocks block #block
            """;

    @Test void marginalValues() {
        Map<String, double[]> curves = new HashMap<>();
        for (String line : VALUES.lines().toList()) {
            String[] parts = line.split(" ");
            int end = parts[3].matches("[0-9.]+") ? 4 : 3;
            double[] c = Arrays.stream(parts, 0, end).mapToDouble(Double::parseDouble).toArray();
            for (int i = end; i < parts.length; i++) curves.put(parts[i], c);
        }
        var keys = new HashSet<>(curves.keySet());
        keys.addAll(Arrays.asList(null, "other", "#sword", "#axe", "minecraft:crossbow"));
        for (var row : ItemCategories.get().rows()) {
            if (extension(row)) continue;
            keys.add(row.id());
            keys.add(row.id().toLowerCase(Locale.ROOT));
        }
        for (String key : keys) {
            double[] c = key == null ? new double[]{0.2, 0, 0.5}
                    : curves.getOrDefault(key.toLowerCase(Locale.ROOT), new double[]{0.25, 0, 0.4});
            double floor = c.length == 4 ? c[3] : 0;
            for (int n = 0; n <= 70; n++)
                assertEquals(floor + (c[0] - floor) / (1 + c[2] * Math.max(0, n - c[1])), ItemValue.marginal(key, n), key + "/" + n);
        }
    }

    @Test void supply() {
        assertArrayEquals(new int[]{11, 12, 0, 10, 14, 15, 16, 4, 3, 5, 7, 13},
                Arrays.stream(EnderSupply.KINDS).filter(k -> k < ItemCategories.STASH).toArray());
        for (int kind : EnderSupply.KINDS) if (kind < ItemCategories.STASH)
            for (int n = 0; n <= 100; n++)
                for (int kit = 0; kit <= 100; kit++)
                    assertEquals(n * 4 < kit, EnderSupply.low(kind, n, kit));
    }

    @Test void pickup() {
        var p = PickupRequests.get();
        var want = new HashMap<>(p.want());
        var requires = new HashMap<>(p.requires());
        for (var row : ItemCategories.get().rows()) if (extension(row)) {
            assertEquals(row.want(), want.remove(row.id()));
            if (!row.requires().isEmpty()) assertEquals(String.join("|", row.requires()), requires.remove(row.id()));
            assertTrue(Arrays.stream(EnderSupply.KINDS).anyMatch(k -> k == row.box().resource()));
        }
        assertEquals(Map.ofEntries(
                Map.entry("ENCHANTED_APPLE", 8), Map.entry("APPLE", 16), Map.entry("POTION", 6), Map.entry("GLIDER", 1),
                Map.entry("MACE", 1), Map.entry("TOTEM", 2), Map.entry("BREEZE_ROD", 32), Map.entry("WIND", 64),
                Map.entry("FLIGHT_FIREWORK", 64), Map.entry("FIREWORK", 64), Map.entry("PEARL", 16), Map.entry("TNT_CART", 6),
                Map.entry("RAIL", 16), Map.entry("COBWEB", 16), Map.entry("XP_BOTTLE", 32), Map.entry("ARROW", 64),
                Map.entry("FOOD", 32), Map.entry("BLOCKS", 64)), want);
        assertEquals(Map.of("FLIGHT_FIREWORK", "GLIDER", "FIREWORK", "CROSSBOW", "TNT_CART", "RAIL",
                "RAIL", "TNT_CART", "ARROW", "BOW|CROSSBOW"), requires);
        assertEquals(16, p.blocksLowWater());
        Set<String> gear = Set.of("SWORD", "AXE", "SPEAR", "BOW", "CROSSBOW", "TRIDENT", "SHIELD", "WATER_BUCKET", "FLINT", "TOOL");
        for (var row : ItemCategories.get().rows()) if (!extension(row)) assertEquals(gear.contains(row.id()), row.keepLast(), row.id());
        assertEquals(1, Snapshot.InventoryView.RESERVE);
    }

    @Test void categories() {
        for (var row : ItemCategories.get().rows()) {
            String kind = row.id();
            Cat expected = switch (kind) {
                case "TRIDENT" -> Cat.SPEAR;
                case "ENCHANTED_APPLE" -> Cat.APPLE;
                case "FLIGHT_FIREWORK" -> Cat.FIREWORK;
                default -> Arrays.stream(Cat.values()).filter(c -> c.name().equals(kind)).findFirst().orElse(Cat.OTHER);
            };
            assertEquals(expected, LoadoutPlan.cat(kind), kind);
        }
    }
}
