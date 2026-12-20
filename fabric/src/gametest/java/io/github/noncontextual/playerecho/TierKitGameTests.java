package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.kits.Kits;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.Potion;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.Enchantments;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/**
 * MCTiers 标准 kit（docs/design/pvp_skills_0806.md §2，作者 11-05）：7 套 tier:* 在 kit 列表里、类别 PvP；
 * 逐套核对物品种类、数量（含潜影盒内）与关键附魔；照标准原样——不加末影箱、不补药、不封顶搭路块。
 * 数据来源：scratchpad pvp_tier_kits.md 各 MCTiers 节（1b–7b），附魔等级取 HelixCraft；UHC 金头 ×2 → 附魔金苹果 ×2，重锤潜影盒补足力量 / 迅捷各到 24（作者 11-05）
 */
public class TierKitGameTests {
    static final List<String> IDS = List.of("mctiers:mace.standard", "mctiers:smp.standard", "mctiers:nethop.standard", "mctiers:pot.standard", "mctiers:sword.standard", "mctiers:axe.standard", "mctiers:uhc.standard");

    @GameTest(environment = "fakesoldiers-gametest:ac_kits", structure = "fakesoldiers-gametest:tower", maxTicks = 20)
    public void ac_tier_kits(GameTestHelper ctx) {
        MinecraftServer server = ctx.getLevel().getServer();
        List<String> all = Kits.allBuiltinIds();
        ctx.assertTrue(all.stream().filter(Kits::isTier).toList().equals(IDS), "the seven tier kit ids retain their order");
        ctx.assertTrue(all.indexOf(IDS.get(0)) > all.indexOf("troop:null_commander.jamato"), "tier kits should come after the JamatoP troops");
        List<Kits.Kit> kits = Kits.list(server);
        List<String> names = new ArrayList<>();
        for (String id : IDS) {
            Kits.Kit k = kits.stream().filter(x -> id.equals(x.builtin())).findFirst().orElse(null);
            ctx.assertTrue(k != null, id + " not in the kit list");
            ctx.assertTrue(Kits.label(k).category() == Kits.Category.TIER && "MCTiers".equals(Kits.label(k).faction()) && k.name().startsWith("MCTiers · "),
                    id + ": label " + Kits.label(k) + " name " + k.name());
            ctx.assertTrue(Kits.builtinEnder(server, id) == null, id + ": should not set an ender chest");
            names.add(k.name());
        }
        ctx.assertTrue(names.equals(List.of("MCTiers · 重锤", "MCTiers · SMP", "MCTiers · 下界合金药水", "MCTiers · 药水", "MCTiers · 剑", "MCTiers · 斧", "MCTiers · UHC")), "names " + names);
        ctx.assertTrue(Kits.order(kits, Kits.Category.TIER).size() == IDS.size(), "PvP category holds " + Kits.order(kits, Kits.Category.TIER).size() + " kits");
        ctx.assertTrue(Kits.resolve(kits, "PvP 1").index() >= 0 && Kits.isTier(kits.get(Kits.resolve(kits, "PvP 1").index()).builtin()), "PvP 1 -> " + Kits.resolve(kits, "PvP 1"));

        var ench = server.registryAccess().lookupOrThrow(Registries.ENCHANTMENT);
        for (String id : IDS) {
            List<ItemStack> it = Kits.builtinDefault(server, id);
            ctx.assertTrue(it != null && it.size() == Kits.SIZE, id + ": default kit " + it);
            for (int i = 0; i < it.size(); i++) {
                String err = it.get(i).isEmpty() ? null : Kits.stackError(it.get(i));
                ctx.assertTrue(err == null, id + " slot " + i + ": " + err);
            }
            // 照标准原样：发放时不加末影箱
            ctx.assertTrue(count(it, s -> s.is(Items.ENDER_CHEST)) == 0, id + ": got ender chests");
        }

        // 1b 重锤
        List<ItemStack> m = Kits.builtinDefault(server, "mctiers:mace.standard");
        expect(ctx, "mace sword", m, s -> s.is(Items.NETHERITE_SWORD) && lvl(ench, s, Enchantments.SHARPNESS) == 5 && lvl(ench, s, Enchantments.UNBREAKING) == 3, 1);
        expect(ctx, "mace axe", m, s -> s.is(Items.NETHERITE_AXE) && lvl(ench, s, Enchantments.SHARPNESS) == 5, 1);
        expect(ctx, "mace breach", m, s -> s.is(Items.MACE) && lvl(ench, s, Enchantments.BREACH) == 4 && lvl(ench, s, Enchantments.UNBREAKING) == 3, 1);
        expect(ctx, "mace density", m, s -> s.is(Items.MACE) && lvl(ench, s, Enchantments.DENSITY) == 5 && lvl(ench, s, Enchantments.WIND_BURST) == 1, 1);
        expect(ctx, "mace maces", m, s -> s.is(Items.MACE), 2);
        expect(ctx, "mace elytra", m, s -> s.is(Items.ELYTRA) && s.getDamageValue() == 0, 1);
        expect(ctx, "mace shield", m, s -> s.is(Items.SHIELD) && lvl(ench, s, Enchantments.MENDING) == 1, 1);
        expect(ctx, "mace totems", m, s -> s.is(Items.TOTEM_OF_UNDYING), 2);
        expect(ctx, "mace pearls", m, s -> s.is(Items.ENDER_PEARL), 48);
        expect(ctx, "mace gapples", m, s -> s.is(Items.GOLDEN_APPLE), 128);
        expect(ctx, "mace wind charges", m, s -> s.is(Items.WIND_CHARGE), 64);
        expect(ctx, "mace breeze rods", m, s -> s.is(Items.BREEZE_ROD), 64);
        expect(ctx, "mace strength", m, splash(Potions.STRONG_STRENGTH), 24);
        expect(ctx, "mace speed", m, splash(Potions.STRONG_SWIFTNESS), 24);
        expect(ctx, "mace fire res", m, splash(Potions.LONG_FIRE_RESISTANCE), 0);
        expect(ctx, "mace shulker", m, s -> s.is(Items.PURPLE_SHULKER_BOX), 1);
        ctx.assertTrue(m.get(40).is(Items.TOTEM_OF_UNDYING), "mace offhand " + m.get(40));
        for (int i = 36; i < 40; i++) {
            ItemStack a = m.get(i);
            ctx.assertTrue(lvl(ench, a, Enchantments.PROTECTION) == 4 && lvl(ench, a, Enchantments.UNBREAKING) == 0 && itemId(a).startsWith("minecraft:netherite_"),
                    "mace armor " + i + " " + a);
        }
        ctx.assertTrue(lvl(ench, m.get(39), Enchantments.FEATHER_FALLING) == 4, "mace boots " + m.get(39));
        ctx.assertTrue(used(m) == 36, "mace main slots " + used(m));

        // 2b SMP
        List<ItemStack> s2 = Kits.builtinDefault(server, "mctiers:smp.standard");
        expect(ctx, "smp swords", s2, s -> s.is(Items.NETHERITE_SWORD) && lvl(ench, s, Enchantments.SHARPNESS) == 5 && lvl(ench, s, Enchantments.FIRE_ASPECT) == 2
                && lvl(ench, s, Enchantments.SWEEPING_EDGE) == 3, 2);
        expect(ctx, "smp knockback sword", s2, s -> s.is(Items.NETHERITE_SWORD) && lvl(ench, s, Enchantments.KNOCKBACK) == 1, 1);
        expect(ctx, "smp axe", s2, s -> s.is(Items.NETHERITE_AXE) && lvl(ench, s, Enchantments.EFFICIENCY) == 5 && lvl(ench, s, Enchantments.SHARPNESS) == 5, 1);
        expect(ctx, "smp pearls", s2, s -> s.is(Items.ENDER_PEARL), 32);
        expect(ctx, "smp gapples", s2, s -> s.is(Items.GOLDEN_APPLE), 128);
        expect(ctx, "smp xp", s2, s -> s.is(Items.EXPERIENCE_BOTTLE), 64);
        expect(ctx, "smp strength", s2, splash(Potions.STRONG_STRENGTH), 12);
        expect(ctx, "smp speed", s2, splash(Potions.STRONG_SWIFTNESS), 12);
        expect(ctx, "smp fire res", s2, splash(Potions.LONG_FIRE_RESISTANCE), 3);
        expect(ctx, "smp totems", s2, s -> s.is(Items.TOTEM_OF_UNDYING), 1);
        ctx.assertTrue(s2.get(40).is(Items.SHIELD) && lvl(ench, s2.get(40), Enchantments.MENDING) == 1, "smp offhand " + s2.get(40));
        ctx.assertTrue(s2.get(36).is(Items.NETHERITE_HELMET) && lvl(ench, s2.get(36), Enchantments.RESPIRATION) == 3 && lvl(ench, s2.get(36), Enchantments.AQUA_AFFINITY) == 1, "smp helmet " + s2.get(36));
        ctx.assertTrue(s2.get(38).is(Items.NETHERITE_LEGGINGS) && lvl(ench, s2.get(38), Enchantments.SWIFT_SNEAK) == 3, "smp leggings " + s2.get(38));
        ctx.assertTrue(s2.get(39).is(Items.NETHERITE_BOOTS) && lvl(ench, s2.get(39), Enchantments.FEATHER_FALLING) == 4 && lvl(ench, s2.get(39), Enchantments.SOUL_SPEED) == 3
                && lvl(ench, s2.get(39), Enchantments.DEPTH_STRIDER) == 3 && lvl(ench, s2.get(39), Enchantments.MENDING) == 1, "smp boots " + s2.get(39));

        // 3b 下界合金药水（NethOP）
        List<ItemStack> n = Kits.builtinDefault(server, "mctiers:nethop.standard");
        expect(ctx, "nethop sword", n, s -> s.is(Items.NETHERITE_SWORD) && lvl(ench, s, Enchantments.SHARPNESS) == 5 && lvl(ench, s, Enchantments.FIRE_ASPECT) == 0, 1);
        expect(ctx, "nethop healing", n, splash(Potions.STRONG_HEALING), 22);
        expect(ctx, "nethop strength", n, splash(Potions.STRONG_STRENGTH), 5);
        expect(ctx, "nethop speed", n, splash(Potions.STRONG_SWIFTNESS), 5);
        expect(ctx, "nethop xp", n, s -> s.is(Items.EXPERIENCE_BOTTLE), 64);
        expect(ctx, "nethop totems", n, s -> s.is(Items.TOTEM_OF_UNDYING), 2);
        ctx.assertTrue(n.get(40).is(Items.GOLDEN_APPLE) && n.get(40).getCount() == 64, "nethop offhand " + n.get(40));
        for (int i = 36; i < 40; i++)
            ctx.assertTrue(lvl(ench, n.get(i), Enchantments.PROTECTION) == 4 && lvl(ench, n.get(i), Enchantments.MENDING) == 1 && itemId(n.get(i)).startsWith("minecraft:netherite_"), "nethop armor " + n.get(i));

        // 4b 药水（Pot）
        List<ItemStack> p = Kits.builtinDefault(server, "mctiers:pot.standard");
        expect(ctx, "pot sword", p, s -> s.is(Items.DIAMOND_SWORD) && lvl(ench, s, Enchantments.SHARPNESS) == 5, 1);
        expect(ctx, "pot healing", p, splash(Potions.STRONG_HEALING), 26);
        expect(ctx, "pot strength", p, splash(Potions.STRONG_STRENGTH), 3);
        expect(ctx, "pot speed", p, splash(Potions.STRONG_SWIFTNESS), 3);
        expect(ctx, "pot regeneration", p, splash(Potions.LONG_REGENERATION), 3);
        expect(ctx, "pot fire res", p, splash(Potions.LONG_FIRE_RESISTANCE), 0);
        expect(ctx, "pot bow", p, s -> s.is(Items.BOW) || s.is(Items.ARROW), 0);
        ctx.assertTrue(p.get(40).is(Items.COOKED_BEEF) && p.get(40).getCount() == 5, "pot offhand " + p.get(40));
        for (int i = 36; i < 40; i++)
            ctx.assertTrue(lvl(ench, p.get(i), Enchantments.PROTECTION) == 4 && itemId(p.get(i)).startsWith("minecraft:diamond_"), "pot armor " + p.get(i));

        // 5b 剑：报告表里剑只有耐久 III、护腿与靴子保护 III（HelixCraft 单一读数，照写）
        List<ItemStack> sw = Kits.builtinDefault(server, "mctiers:sword.standard");
        ctx.assertTrue(nonEmpty(sw) == 5 && sw.get(0).is(Items.DIAMOND_SWORD) && lvl(ench, sw.get(0), Enchantments.UNBREAKING) == 3
                && lvl(ench, sw.get(0), Enchantments.SHARPNESS) == 0, "sword kit " + sw);
        ctx.assertTrue(lvl(ench, sw.get(36), Enchantments.PROTECTION) == 4 && lvl(ench, sw.get(37), Enchantments.PROTECTION) == 4
                && lvl(ench, sw.get(38), Enchantments.PROTECTION) == 3 && lvl(ench, sw.get(39), Enchantments.PROTECTION) == 3, "sword armor " + sw.subList(36, 40));

        // 6b 斧：全部无附魔
        List<ItemStack> ax = Kits.builtinDefault(server, "mctiers:axe.standard");
        ctx.assertTrue(nonEmpty(ax) == 10, "axe kit has " + nonEmpty(ax) + " stacks");
        for (Item want : List.of(Items.DIAMOND_AXE, Items.DIAMOND_SWORD, Items.CROSSBOW, Items.BOW, Items.SHIELD, Items.DIAMOND_HELMET, Items.DIAMOND_CHESTPLATE, Items.DIAMOND_LEGGINGS, Items.DIAMOND_BOOTS))
            expect(ctx, "axe " + want, ax, s -> s.is(want), 1);
        expect(ctx, "axe arrows", ax, s -> s.is(Items.ARROW), 6);
        for (ItemStack s : ax) ctx.assertTrue(s.getEnchantments().isEmpty(), "axe kit item enchanted: " + s);

        // 7b UHC
        List<ItemStack> u = Kits.builtinDefault(server, "mctiers:uhc.standard");
        expect(ctx, "uhc sword", u, s -> s.is(Items.DIAMOND_SWORD) && lvl(ench, s, Enchantments.SHARPNESS) == 3, 1);
        expect(ctx, "uhc axe", u, s -> s.is(Items.DIAMOND_AXE) && lvl(ench, s, Enchantments.EFFICIENCY) == 3, 1);
        expect(ctx, "uhc pickaxe", u, s -> s.is(Items.DIAMOND_PICKAXE) && lvl(ench, s, Enchantments.EFFICIENCY) == 3, 1);
        expect(ctx, "uhc bow", u, s -> s.is(Items.BOW) && lvl(ench, s, Enchantments.POWER) == 1, 1);
        expect(ctx, "uhc crossbow", u, s -> s.is(Items.CROSSBOW) && lvl(ench, s, Enchantments.PIERCING) == 1
                && s.get(DataComponents.CHARGED_PROJECTILES) != null && !s.get(DataComponents.CHARGED_PROJECTILES).isEmpty(), 1);
        expect(ctx, "uhc arrows", u, s -> s.is(Items.ARROW), 10);
        expect(ctx, "uhc enchanted gapples", u, s -> s.is(Items.ENCHANTED_GOLDEN_APPLE), 2);
        expect(ctx, "uhc gapples", u, s -> s.is(Items.GOLDEN_APPLE), 8);
        expect(ctx, "uhc heads", u, s -> s.is(Items.PLAYER_HEAD), 0);
        expect(ctx, "uhc water", u, s -> s.is(Items.WATER_BUCKET), 4);
        expect(ctx, "uhc lava", u, s -> s.is(Items.LAVA_BUCKET), 2);
        expect(ctx, "uhc planks", u, s -> s.is(Items.OAK_PLANKS), 128);
        expect(ctx, "uhc cobwebs", u, s -> s.is(Items.COBWEB), 8);
        ctx.assertTrue(u.get(40).is(Items.SHIELD), "uhc offhand " + u.get(40));
        int[] prot = {3, 2, 2, 3};
        for (int i = 0; i < 4; i++)
            ctx.assertTrue(lvl(ench, u.get(36 + i), Enchantments.PROTECTION) == prot[i] && itemId(u.get(36 + i)).startsWith("minecraft:diamond_"), "uhc armor " + u.get(36 + i));

        SoldierGameTests.log("AC-TIER-KITS: %d MCTiers kits after the existing built-ins, contents match", IDS.size());
        ctx.succeed();
    }

    private static String itemId(ItemStack s) {
        return net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(s.getItem()).toString();
    }

    private static int lvl(net.minecraft.core.Registry<Enchantment> ench, ItemStack s, ResourceKey<Enchantment> key) {
        return s.getEnchantments().getLevel(ench.getOrThrow(key));
    }

    private static Predicate<ItemStack> splash(Holder<Potion> p) {
        return s -> s.is(Items.SPLASH_POTION) && s.getOrDefault(DataComponents.POTION_CONTENTS, PotionContents.EMPTY).is(p);
    }

    /** 41 格加潜影盒内的总数 */
    private static int count(List<ItemStack> items, Predicate<ItemStack> what) {
        int n = 0;
        for (ItemStack s : items) {
            if (s.isEmpty()) continue;
            if (what.test(s)) n += s.getCount();
            ItemContainerContents c = s.get(DataComponents.CONTAINER);
            if (c != null) for (ItemStack x : c.nonEmptyStream().toList()) if (what.test(x)) n += x.getCount();
        }
        return n;
    }

    private static void expect(GameTestHelper ctx, String what, List<ItemStack> items, Predicate<ItemStack> pred, int want) {
        int got = count(items, pred);
        ctx.assertTrue(got == want, what + ": " + got + ", expected " + want);
    }

    private static int nonEmpty(List<ItemStack> items) {
        return (int) items.stream().filter(s -> !s.isEmpty()).count();
    }

    private static int used(List<ItemStack> items) {
        return (int) items.subList(0, 36).stream().filter(s -> !s.isEmpty()).count();
    }
}
