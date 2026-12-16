package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.brain.mech.ItemCaps;
import io.github.noncontextual.playerecho.brain.perception.SnapshotBuilder;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.item.enchantment.Enchantments;

import java.util.Objects;

import static io.github.noncontextual.playerecho.brain.mech.ItemCaps.*;
import static io.github.noncontextual.playerecho.brain.perception.SnapshotBuilder.longInvisibility;

/** design/item_categories.md §6.1 */
public class ItemCategoryGameTests {
    @GameTest(environment="fakesoldiers-gametest:ac_combat_rockets_seven", structure="fakesoldiers-gametest:arena_open")
    public void kindsAndCategories(GameTestHelper ctx) {
        for (var item : BuiltInRegistries.ITEM) check(ctx, item.getDefaultInstance());
        check(ctx, GtGear.elytraRockets(1));
        check(ctx, GtGear.blackRockets(1));
        check(ctx, PotionContents.createItemStack(Items.SPLASH_POTION, Potions.LONG_INVISIBILITY));
        check(ctx, PotionContents.createItemStack(Items.POTION, Potions.HEALING));
        var breach = new ItemStack(Items.MACE);
        breach.enchant(ctx.getLevel().registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.BREACH), 4);
        check(ctx, breach);
        var token = new ItemStack(Items.TOTEM_OF_UNDYING);
        var valid = ItemCaps.validToken;
        try {
            ItemCaps.validToken = s -> s == token || valid.test(s);
            check(ctx, token);
        } finally {
            ItemCaps.validToken = valid;
        }
        ctx.succeed();
    }

    private static void check(GameTestHelper ctx, ItemStack s) {
        String expected = oldKind(s), actual = SnapshotBuilder.kind(s);
        if ("ARMOR".equals(expected)) expected = switch (s.get(DataComponents.EQUIPPABLE).slot()) {
            case CHEST -> "CHESTPLATE";
            case HEAD -> "HELMET";
            case LEGS -> "LEGGINGS";
            case FEET -> "BOOTS";
            default -> expected;
        };
        ctx.assertTrue(Objects.equals(expected, actual), s + " kind " + expected + " -> " + actual);
        ctx.assertTrue(oldCategory(s) == ItemCaps.category(s), s + " cat " + oldCategory(s) + " -> " + ItemCaps.category(s));
    }

    private static String oldKind(ItemStack s) {
        if (s.isEmpty() || ItemCaps.token(s)) return null;
        if (s.getItem() instanceof net.minecraft.world.item.BlockItem bi && bi.getBlock() instanceof net.minecraft.world.level.block.ShulkerBoxBlock) return "BOX";
        if (s.is(net.minecraft.world.item.Items.ENDER_CHEST)) return "ENDER_CHEST";
        if (ItemCaps.glider(s)) return "GLIDER";
        if (ItemCaps.flightFirework(s)) return "FLIGHT_FIREWORK";
        if (s.is(net.minecraft.world.item.Items.ENCHANTED_GOLDEN_APPLE)) return "ENCHANTED_APPLE";
        if (s.is(net.minecraft.world.item.Items.BREEZE_ROD)) return "BREEZE_ROD";
        if (s.is(net.minecraft.world.item.Items.TNT_MINECART)) return "TNT_CART";
        if (s.is(net.minecraft.world.item.Items.RAIL)) return "RAIL";
        if (s.is(net.minecraft.world.item.Items.FLINT_AND_STEEL)) return "FLINT";
        if (s.is(net.minecraft.world.item.Items.COBWEB)) return "COBWEB";
        if (s.is(net.minecraft.world.item.Items.EXPERIENCE_BOTTLE)) return "XP_BOTTLE";
        if (s.is(net.minecraft.world.item.Items.WATER_BUCKET)) return "WATER_BUCKET";
        if (s.is(net.minecraft.world.item.Items.BOW)) return "BOW";
        if (s.is(net.minecraft.world.item.Items.TRIDENT)) return "TRIDENT";
        if (s.is(net.minecraft.tags.ItemTags.ARROWS)) return "ARROW";
        if (longInvisibility(s)) return "INVIS_POTION";
        if (s.has(DataComponents.POTION_CONTENTS)) return "POTION";
        var cat = oldCategory(s);
        if (cat == io.github.noncontextual.playerecho.brain.control.HotbarLayout.Cat.OTHER && s.has(DataComponents.EQUIPPABLE)) return "ARMOR";
        return cat.name();
    }

    private static io.github.noncontextual.playerecho.brain.control.HotbarLayout.Cat oldCategory(ItemStack s) {
        if (s.isEmpty()) return io.github.noncontextual.playerecho.brain.control.HotbarLayout.Cat.EMPTY;
        if (totem(s)) return io.github.noncontextual.playerecho.brain.control.HotbarLayout.Cat.TOTEM;
        if (apple(s) || enchantedApple(s)) return io.github.noncontextual.playerecho.brain.control.HotbarLayout.Cat.APPLE;
        if (mace(s)) return io.github.noncontextual.playerecho.brain.control.HotbarLayout.Cat.MACE;
        if (sword(s)) return io.github.noncontextual.playerecho.brain.control.HotbarLayout.Cat.SWORD;
        if (axe(s)) return io.github.noncontextual.playerecho.brain.control.HotbarLayout.Cat.AXE;
        if (spear(s) || trident(s)) return io.github.noncontextual.playerecho.brain.control.HotbarLayout.Cat.SPEAR;
        if (crossbow(s)) return io.github.noncontextual.playerecho.brain.control.HotbarLayout.Cat.CROSSBOW;
        if (shield(s)) return io.github.noncontextual.playerecho.brain.control.HotbarLayout.Cat.SHIELD;
        if (pearl(s)) return io.github.noncontextual.playerecho.brain.control.HotbarLayout.Cat.PEARL;
        if (windCharge(s)) return io.github.noncontextual.playerecho.brain.control.HotbarLayout.Cat.WIND;
        if (firework(s)) return io.github.noncontextual.playerecho.brain.control.HotbarLayout.Cat.FIREWORK;
        if (block(s)) return io.github.noncontextual.playerecho.brain.control.HotbarLayout.Cat.BLOCKS;
        if (food(s)) return io.github.noncontextual.playerecho.brain.control.HotbarLayout.Cat.FOOD;
        if (tool(s)) return io.github.noncontextual.playerecho.brain.control.HotbarLayout.Cat.TOOL;
        return io.github.noncontextual.playerecho.brain.control.HotbarLayout.Cat.OTHER;
    }
}
