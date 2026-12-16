package io.github.noncontextual.playerecho.kits;

import io.github.noncontextual.playerecho.brain.core.Dbg;
import io.github.noncontextual.playerecho.brain.core.ModLog;

import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.Potion;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.component.Fireworks;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.item.enchantment.Enchantments;
import java.util.List;
import io.github.noncontextual.playerecho.brain.mech.ItemCaps;

/** {@link KitFill.Ops} 的 ItemStack 版（附魔走服务端注册表） */
public final class KitStacks implements KitFill.Ops<ItemStack> {
    private final MinecraftServer server;

    public KitStacks(MinecraftServer server) {
        this.server = server;
    }

    @Override public ItemStack empty() { return ItemStack.EMPTY; }

    @Override public boolean isEmpty(ItemStack s) { return s.isEmpty(); }

    @Override public String item(ItemStack s) { return BuiltInRegistries.ITEM.getKey(s.getItem()).toString(); }

    @Override
    public String potion(ItemStack s) {
        var c = s.get(DataComponents.POTION_CONTENTS);
        return c == null ? null : c.potion().flatMap(Holder::unwrapKey).map(k -> k.identifier().toString()).orElse(null);
    }

    @Override public boolean same(ItemStack a, ItemStack b) { return ItemStack.isSameItemSameComponents(a, b); }

    @Override public int count(ItemStack s) { return s.getCount(); }

    @Override public int max(ItemStack s) { return s.getMaxStackSize(); }

    @Override public ItemStack withCount(ItemStack s, int n) { return s.copyWithCount(n); }

    @Override
    public ItemStack make(String key) {
        if (key.startsWith(KitFill.K_TIPPED)) {
            Holder<Potion> p = BuiltInRegistries.POTION.get(Identifier.parse(key.substring(KitFill.K_TIPPED.length()))).orElseThrow();
            return PotionContents.createItemStack(Items.TIPPED_ARROW, p);
        }
        if (key.startsWith(KitFill.K_SPLASH)) {
            Holder<Potion> p = BuiltInRegistries.POTION.get(Identifier.parse(key.substring(KitFill.K_SPLASH.length()))).orElseThrow();
            return PotionContents.createItemStack(Items.SPLASH_POTION, p);
        }
        return switch (key) {
            case KitFill.K_BOX_LIME -> new ItemStack(Items.LIME_SHULKER_BOX);
            case KitFill.K_BOX_BLACK -> new ItemStack(Items.BLACK_SHULKER_BOX);
            case KitFill.K_ROCKET -> {
                ItemStack rocket = new ItemStack(Items.FIREWORK_ROCKET);
                rocket.set(DataComponents.FIREWORKS, new Fireworks(3, List.of()));
                yield rocket;
            }
            case KitFill.K_BOW -> {
                ItemStack bow = new ItemStack(Items.BOW);
                var e = server.registryAccess().lookupOrThrow(Registries.ENCHANTMENT);
                bow.enchant(e.getOrThrow(Enchantments.FLAME), 1);
                bow.enchant(e.getOrThrow(Enchantments.POWER), 5);
                bow.enchant(e.getOrThrow(Enchantments.UNBREAKING), 3);
                bow.enchant(e.getOrThrow(Enchantments.MENDING), 1);
                yield bow;
            }
            case KitFill.K_PICKAXE -> NullKits.pickaxe(server);
            // 同士兵快照那把（下界合金斧、锋利 V）
            case KitFill.K_AXE -> {
                ItemStack axe = new ItemStack(Items.NETHERITE_AXE);
                axe.enchant(server.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.SHARPNESS), 5);
                yield axe;
            }
            default -> new ItemStack(BuiltInRegistries.ITEM.getValue(Identifier.parse(key)));
        };
    }

    @Override
    public ItemStack fill(ItemStack box, List<ItemStack> contents) {
        box.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(contents));
        return box;
    }

    @Override public boolean block(ItemStack s) { return ItemCaps.block(s); }

    @Override public boolean food(ItemStack s) { return ItemCaps.food(s); }

    /** 同一条只记一次（内置 kit 每次领取 / 列表都现场生成） */
    private static final Dbg.Gate.Once LOGGED = new Dbg.Gate.Once(4096);

    @Override
    public void log(String fmt, Object... args) {
        if (LOGGED.pass(fmt + java.util.Arrays.toString(args))) ModLog.LOG.info(fmt, args);
    }
}
