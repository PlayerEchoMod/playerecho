package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.kits.SpokeSupplies;
import io.github.noncontextual.playerecho.weapons.MobOrbital;
import net.minecraft.world.item.component.ItemContainerContents;
import java.util.ArrayList;
import java.util.List;

import it.unimi.dsi.fastutil.ints.IntList;
import net.minecraft.core.Registry;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.FireworkExplosion;
import net.minecraft.world.item.component.Fireworks;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.block.entity.BannerPattern;
import net.minecraft.world.level.block.entity.BannerPatternLayers;
import net.minecraft.world.level.block.entity.BannerPatterns;

final class GtGear {
    private static Registry<Enchantment> ench(MinecraftServer s) {
        return s.registryAccess().lookupOrThrow(Registries.ENCHANTMENT);
    }

    private static ItemStack enchanted(MinecraftServer s, Item item, Object... pairs) {
        ItemStack stack = new ItemStack(item);
        Registry<Enchantment> reg = ench(s);
        for (int i = 0; i < pairs.length; i += 2) {
            @SuppressWarnings("unchecked")
            ResourceKey<Enchantment> key = (ResourceKey<Enchantment>) pairs[i];
            stack.enchant(reg.getOrThrow(key), (Integer) pairs[i + 1]);
        }
        return stack;
    }

    public static ItemStack sword(MinecraftServer s) {
        return enchanted(s, Items.NETHERITE_SWORD, Enchantments.SHARPNESS, 5, Enchantments.UNBREAKING, 3);
    }

    public static ItemStack crossbow(MinecraftServer s) {
        return enchanted(s, Items.CROSSBOW, Enchantments.MULTISHOT, 1, Enchantments.QUICK_CHARGE, 3, Enchantments.UNBREAKING, 3);
    }
    /** NULL 旗帜盾（wiki「Banner Patterns」词条的命令版：白底 11 层，只能用命令获得） */
    public static ItemStack shield(MinecraftServer s) {
        ItemStack shield = enchanted(s, Items.SHIELD, Enchantments.UNBREAKING, 3);
        shield.set(DataComponents.BASE_COLOR, DyeColor.WHITE);
        shield.set(DataComponents.BANNER_PATTERNS, banner(s));
        return shield;
    }

    /** NULL 旗帜的图案层（白底），盾和 kit 面板图标共用 */
    static BannerPatternLayers banner(MinecraftServer s) {
        Registry<BannerPattern> reg = s.registryAccess().lookupOrThrow(Registries.BANNER_PATTERN);
        BannerPatternLayers.Builder b = new BannerPatternLayers.Builder();
        b.add(reg.getOrThrow(BannerPatterns.STRIPE_SMALL), DyeColor.BLACK);
        b.add(reg.getOrThrow(BannerPatterns.BRICKS), DyeColor.LIGHT_GRAY);
        b.add(reg.getOrThrow(BannerPatterns.STRIPE_DOWNRIGHT), DyeColor.BLACK);
        b.add(reg.getOrThrow(BannerPatterns.GRADIENT), DyeColor.BLACK);
        b.add(reg.getOrThrow(BannerPatterns.GRADIENT_UP), DyeColor.BLACK);
        b.add(reg.getOrThrow(BannerPatterns.RHOMBUS_MIDDLE), DyeColor.BLACK);
        b.add(reg.getOrThrow(BannerPatterns.SQUARE_BOTTOM_RIGHT), DyeColor.BLACK);
        b.add(reg.getOrThrow(BannerPatterns.SQUARE_TOP_LEFT), DyeColor.BLACK);
        b.add(reg.getOrThrow(BannerPatterns.CURLY_BORDER), DyeColor.BLACK);
        b.add(reg.getOrThrow(BannerPatterns.BORDER), DyeColor.BLACK);
        b.add(reg.getOrThrow(BannerPatterns.CIRCLE_MIDDLE), DyeColor.WHITE);
        return b.build();
    }

    /** 将军弩用的黑色烟花：飞行时间 1、7 × 大型球状、黑色、无淡化色（作者 11-06 按游戏内截图定） */
    public static ItemStack blackRockets(int count) {
        ItemStack rocket = new ItemStack(Items.FIREWORK_ROCKET, count);
        rocket.set(DataComponents.FIREWORKS, new Fireworks(1, java.util.Collections.nCopies(7, new FireworkExplosion(
                FireworkExplosion.Shape.LARGE_BALL, IntList.of(DyeColor.BLACK.getFireworkColor()), IntList.of(), false, false))));
        return rocket;
    }

    /**
     * 指挥官与独立重锤手鞘翅用的烟花：飞行时长 3（作者 10-29「烟花换成时间 3 的呢」「我在服务器用的应该就是 3」），
     * 不带烟火之星（带了会在人身边炸、伤自己）
     */
    public static ItemStack elytraRockets(int count) {
        ItemStack rocket = new ItemStack(Items.FIREWORK_ROCKET, count);
        rocket.set(DataComponents.FIREWORKS, new Fireworks(3, List.of()));
        return rocket;
    }

    static void inventory(List<ItemStack> items) {
        List<ItemStack> supplies = new ArrayList<>();
        supplies.add(new ItemStack(Items.ENDER_CHEST, 16));
        for (int i = 0; i < 8; i++) supplies.add(SpokeSupplies.rod());
        supplies.addAll(tools());
        while (supplies.size() < 27) supplies.add(ItemStack.EMPTY);
        ItemStack box = new ItemStack(Items.BLACK_SHULKER_BOX);
        box.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(supplies));
        items.set(28, box);
        items.set(29, SpokeSupplies.rod());
        items.set(30, SpokeSupplies.horn());
        items.set(31, SpokeSupplies.fish());
        int orbital = mobOrbitalSlot(items);
        if (orbital >= 0) items.set(orbital, MobOrbital.rod());
    }

    /** Mob Orbital 替掉第一瓶抗火药水（作者 11-06 夜，design/mob_orbital.md §7；北方议会快照第 11 格）；没有抗火就放背包主区第一个空格，都没有返回 -1（不挤掉别的） */
    static int mobOrbitalSlot(List<ItemStack> items) {
        for (int i = 0; i < 36; i++) {
            var potion = items.get(i).get(DataComponents.POTION_CONTENTS);
            if (potion != null && (potion.is(net.minecraft.world.item.alchemy.Potions.LONG_FIRE_RESISTANCE) || potion.is(net.minecraft.world.item.alchemy.Potions.FIRE_RESISTANCE))) return i;
        }
        for (int i = 9; i < 36; i++) if (items.get(i).isEmpty()) return i;
        return -1;
    }
    private static List<ItemStack> tools() {
        return List.of(
                new ItemStack(Items.REDSTONE, 64), new ItemStack(Items.REPEATER, 16), new ItemStack(Items.COMPARATOR, 8),
                new ItemStack(Items.PISTON, 16), new ItemStack(Items.STICKY_PISTON, 8), new ItemStack(Items.OBSERVER, 8),
                new ItemStack(Items.DISPENSER, 8), new ItemStack(Items.LEVER, 16), new ItemStack(Items.STONE_PRESSURE_PLATE, 16),
                new ItemStack(Items.SLIME_BLOCK, 16), new ItemStack(Items.TNT, 64), new ItemStack(Items.TNT, 64),
                new ItemStack(Items.LEAD, 16), new ItemStack(Items.WATER_BUCKET), new ItemStack(Items.WATER_BUCKET),
                new ItemStack(Items.FLINT_AND_STEEL));
    }
}
