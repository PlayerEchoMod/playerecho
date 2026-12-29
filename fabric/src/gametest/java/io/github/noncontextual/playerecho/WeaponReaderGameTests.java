package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.brain.core.WeaponProfile;
import io.github.noncontextual.playerecho.brain.mech.WeaponReader;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlotGroup;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemAttributeModifiers;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.Enchantments;

/** 每件东西的攻击属性和原版一致；附魔、模组武器都问原版 */
public class WeaponReaderGameTests {
    private static WeaponProfile read(ServerPlayer p, LivingEntity foe, Item item, ResourceKey<Enchantment> key, int level) {
        var s = new ItemStack(item);
        if (key != null) s.enchant(p.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(key), level);
        return WeaponReader.read(p, foe, s, 0, 0);
    }

    private static void near(GameTestHelper ctx, double want, double got, String what) {
        ctx.assertTrue(Math.abs(want - got) < 0.01, what + ": want " + want + " got " + got);
    }

    private static void plain(GameTestHelper ctx, ServerPlayer p, Item item, double damage, double cooldown) {
        var w = read(p, p, item, null, 0);
        near(ctx, damage, w.damage(), item + " damage");
        near(ctx, cooldown, w.cooldown(), item + " cooldown");
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_all_special_items", structure = "fakesoldiers-gametest:arena", maxTicks = 100)
    public void everyItemReadsLikeVanilla(GameTestHelper ctx) {
        LeaderPanelGameTests.run(ctx, "gt_weapon_reader", (p, tick) -> {
            if (tick < 3) return false;
            plain(ctx, p, Items.DIAMOND_SWORD, 7, 12.5);
            plain(ctx, p, Items.DIAMOND_AXE, 9, 20);
            plain(ctx, p, Items.DIAMOND_PICKAXE, 5, 20 / 1.2);
            plain(ctx, p, Items.DIAMOND_SHOVEL, 5.5, 20);
            plain(ctx, p, Items.DIAMOND_HOE, 1, 5);
            plain(ctx, p, Items.TRIDENT, 9, 20 / 1.1);
            plain(ctx, p, Items.MACE, 6, 20 / .6);
            plain(ctx, p, Items.DIRT, 1, 5);
            near(ctx, 1, WeaponReader.read(p, p, ItemStack.EMPTY, 0, 0).damage(), "hand");
            ctx.assertTrue(read(p, p, Items.DIAMOND_SWORD, null, 0).traits().sweeps(), "sword sweeps");
            ctx.assertTrue(!read(p, p, Items.DIAMOND_AXE, null, 0).traits().sweeps(), "axe does not sweep");
            near(ctx, 100, read(p, p, Items.DIAMOND_AXE, null, 0).traits().disable(), "axe disables a shield");
            ctx.assertTrue(read(p, p, Items.MACE, null, 0).traits().smash(), "mace smashes");
            var spear = read(p, p, Items.DIAMOND_SPEAR, Enchantments.LUNGE, 3);
            ctx.assertTrue(spear.piercing() && spear.kinetic() != null && spear.lunge() == 3 && spear.maxReach() > 4, "spear " + spear);

            near(ctx, 10, read(p, p, Items.DIAMOND_SWORD, Enchantments.SHARPNESS, 5).damage(), "sharpness");
            near(ctx, 3, read(p, p, Items.DIAMOND_SWORD, Enchantments.SHARPNESS, 5).traits().enchant(), "sharpness part");
            near(ctx, 2, read(p, p, Items.STICK, Enchantments.KNOCKBACK, 2).knockback(), "knockback");
            near(ctx, 8, read(p, p, Items.DIAMOND_SWORD, Enchantments.FIRE_ASPECT, 2).traits().fire(), "fire aspect");
            near(ctx, .75, read(p, p, Items.DIAMOND_SWORD, Enchantments.SWEEPING_EDGE, 3).traits().sweep(), "sweeping edge");
            near(ctx, .6, read(p, p, Items.MACE, Enchantments.BREACH, 4).traits().pierce(), "breach");
            near(ctx, 2.5, read(p, p, Items.MACE, Enchantments.DENSITY, 5).traits().smashPerBlock(), "density");
            near(ctx, 1.75, read(p, p, Items.MACE, Enchantments.WIND_BURST, 2).traits().launch(), "wind burst");
            ctx.assertTrue(read(p, p, Items.TRIDENT, Enchantments.RIPTIDE, 3).traits().spin() > 0, "riptide");
            ctx.assertTrue(read(p, p, Items.TRIDENT, Enchantments.LOYALTY, 1).traits().returns(), "loyalty");
            near(ctx, 1, read(p, p, Items.BOW, Enchantments.POWER, 5).damage(), "power is for arrows");
            near(ctx, 0, read(p, p, Items.BOW, Enchantments.PUNCH, 2).knockback(), "punch is for arrows");

            var husk = EntityType.HUSK.create(p.level(), net.minecraft.world.entity.EntitySpawnReason.COMMAND);
            near(ctx, 7, read(p, p, Items.DIAMOND_SWORD, Enchantments.SMITE, 5).damage(), "smite on a player");
            near(ctx, 19.5, read(p, husk, Items.DIAMOND_SWORD, Enchantments.SMITE, 5).damage(), "smite on a husk");

            var odd = new ItemStack(Items.STICK);
            var id = Identifier.withDefaultNamespace("test");
            odd.set(DataComponents.ATTRIBUTE_MODIFIERS, ItemAttributeModifiers.builder()
                    .add(Attributes.ATTACK_DAMAGE, new AttributeModifier(id, 11, AttributeModifier.Operation.ADD_VALUE), EquipmentSlotGroup.MAINHAND)
                    .add(Attributes.ATTACK_SPEED, new AttributeModifier(id, -.5, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL), EquipmentSlotGroup.MAINHAND)
                    .add(Attributes.ENTITY_INTERACTION_RANGE, new AttributeModifier(id, 1.5, AttributeModifier.Operation.ADD_VALUE), EquipmentSlotGroup.MAINHAND)
                    .build());
            var w = WeaponReader.read(p, p, odd, 0, 3);
            near(ctx, 15, w.damage(), "modded damage with Strength");
            near(ctx, 10, w.cooldown(), "modded cooldown");
            near(ctx, 4.5, w.maxReach(), "modded reach");
            return true;
        });
    }
}
