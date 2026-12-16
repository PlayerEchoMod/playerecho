package io.github.noncontextual.playerecho.kits;

import io.github.noncontextual.playerecho.brain.core.Rng;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.Test;

import java.io.StringReader;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class KitProtocolTest {
    private static KitProtocol.KitDef kit(String fields) {
        return KitProtocol.decodeKit(KitProtocol.read(new StringReader("{\"format\":1,\"name\":\"test\"," + fields + "}")), true);
    }

    private static void bad(String code, String fields) {
        var error = assertThrows(KitProtocol.Diagnostic.class, () -> kit(fields));
        assertEquals(code, error.code, error.getMessage());
    }

    @Test void sparseRoundTripAndInheritance() {
        var base = kit("""
                "items":{"0":{"id":"minecraft:stone"},"40":{"id":"minecraft:shield"}},
                "ender":{"26":{"id":"minecraft:apple"}},"modifiers":[{"slots":0,"lock":true}]
                """);
        var variant = kit("""
                "base":"demo:base","group":"x","era":"y","tags":["a","a","b"],"include":["demo:wear"],
                "items":{"40":{"id":"minecraft:totem_of_undying"}},"modifiers":[{"slots":"armor","durability":0.8}]
                """);
        var rules = KitProtocol.decodeRules(KitProtocol.read(new StringReader("""
                {"format":1,"name":"wear","modifiers":[{"slots":[1,"2..8","offhand"],"chance":0.7}]}
                """)));
        assertEquals(variant, KitProtocol.decodeKit(KitProtocol.encodeKit(variant), true));
        var defs = Map.of("demo:base", base, "demo:x", variant, "demo:y", kit("\"base\":\"demo:x\",\"ender\":{}"));
        var merged = KitProtocol.resolve("demo:x", defs::get, Map.of("demo:wear", rules)::get);
        assertEquals(List.of("a", "b"), merged.tags());
        assertEquals(base.ender(), merged.ender());
        assertEquals("minecraft:totem_of_undying", merged.items().get(40).get("id").getAsString());
        assertEquals(base.items().get(0), merged.items().get(0));
        assertTrue(merged.modifiers().get(0).has("lock"));
        assertTrue(merged.modifiers().get(1).has("chance"));
        assertTrue(merged.modifiers().get(2).has("durability"));
        assertTrue(KitProtocol.resolve("demo:y", defs::get, k -> rules).ender().isEmpty());
        merged.items().get(0).addProperty("count", 3);
        assertFalse(base.items().get(0).has("count"));
    }

    @Test void depthAndCycles() {
        var defs = Map.of("demo:a", kit("\"items\":{}"), "demo:b", kit("\"base\":\"demo:a\""),
                "demo:c", kit("\"base\":\"demo:b\""), "demo:d", kit("\"base\":\"demo:c\""),
                "demo:e", kit("\"base\":\"demo:d\""), "demo:f", kit("\"base\":\"demo:f\""));
        assertNotNull(KitProtocol.resolve("demo:d", defs::get, k -> null));
        for (String key : List.of("demo:e", "demo:f")) {
            var err = assertThrows(KitProtocol.Diagnostic.class, () -> KitProtocol.resolve(key, defs::get, k -> null));
            assertEquals("DEPTH", err.code);
        }
    }

    @Test void rejectsSlotBoundsConflictTokenAndScopeViolations() {
        bad("SLOT", "\"items\":{\"41\":{}}");
        bad("SLOT", "\"items\":{\"01\":{}}");
        bad("SLOT", "\"items\":{},\"ender\":{\"27\":{}}");
        bad("SCOPE", "\"base\":\"preset:dev_leader\"");
        bad("SCOPE", "\"base\":\"custom:3\"");
        bad("SCOPE", "\"items\":{},\"include\":[\"custom:3\"]");
        bad("TOKEN", """
                "items":{"1":{"id":"minecraft:stone","components":{"minecraft:custom_data":{"playerecho_token":1}}}}
                """);
        bad("TOKEN", """
                "items":{},"modifiers":[{"slots":2,"set":{"id":"minecraft:stone","components":{"minecraft:custom_data":{"null_totem":"token"}}}}]
                """);
        bad("FORMAT", "\"items\":{},\"fixed\":[]");
        bad("FORMAT", "\"items\":{},\"items\":{}");
        bad("FORMAT", "\"base\":\"demo:b\",\"modifiers\":[{\"slots\":0,\"chance\":1.1}]");
        bad("SLOT", "\"items\":{},\"modifiers\":[{\"slots\":\"9..5\",\"clear\":true}]");
        bad("CONFLICT", "\"items\":{},\"modifiers\":[{\"slots\":\"empty\",\"match\":\"minecraft:stone\",\"clear\":true}]");
        bad("CONFLICT", "\"items\":{},\"modifiers\":[{\"slots\":1,\"rolls\":2,\"lootTable\":\"demo:box\"}]");
        assertThrows(KitProtocol.Diagnostic.class, () -> KitProtocol.checkKitRef("preset:dev_leader", true, true));
    }

    @Test void locksMixedSlotsAndCoherentArmor() {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        var def = kit("""
                "items":{},"modifiers":[{"slots":[0,"1..2","offhand"],"lock":true},
                {"slots":"hotbar","clear":true},{"slots":40,"chance":0},
                {"slots":"armor","replace":{"dist":"categorical","values":{"diamond":1}},"coherent":true},
                {"slots":"inventory","match":"minecraft:apple","count":80}]
                """);
        var items = new ArrayList<>(Collections.nCopies(KitProtocol.INV_SLOTS, ItemStack.EMPTY));
        for (int i : List.of(0, 1, 2, 3, 9, 40)) items.set(i, new ItemStack(Items.APPLE));
        items.set(36, new ItemStack(Items.IRON_BOOTS));
        items.set(39, new ItemStack(Items.IRON_HELMET));
        KitRoll.apply(null, def.modifiers(), items, Rng.seeded(9));
        for (int i : List.of(0, 1, 2, 40)) assertEquals(1, items.get(i).getCount());
        assertTrue(items.get(3).isEmpty());
        assertEquals(64, items.get(9).getCount());
        assertTrue(items.get(36).is(Items.DIAMOND_BOOTS));
        assertTrue(items.get(39).is(Items.DIAMOND_HELMET));
    }
}
