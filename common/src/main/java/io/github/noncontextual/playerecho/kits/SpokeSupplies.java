package io.github.noncontextual.playerecho.kits;

import io.github.noncontextual.playerecho.world.DeploymentRod;
import io.github.noncontextual.playerecho.brain.mech.ItemCaps;

import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;

/** Defaults only: existing user overrides are deliberately left intact. */
public final class SpokeSupplies {
    static final String DREAM_HORN = "playerecho_dream_horn", HORN_VARIANT = "playerecho_horn";
    public static final String DRY_FISH = "playerecho_dry_fish";
    public static final String ORBITAL_NAME = "Ender Pearl Orbital";

    private SpokeSupplies() {}

    public static ItemStack rod() {
        ItemStack rod = new ItemStack(Items.FISHING_ROD);
        orbitalRod(rod);
        CompoundTag data = new CompoundTag();
        data.putBoolean(DeploymentRod.CANNON, true);
        rod.set(DataComponents.CUSTOM_DATA, CustomData.of(data));
        ItemCaps.writeInitialLore.accept(ItemCaps.InitialLore.UNBOUND_PEARL_ROD, rod);
        return rod;
    }

    /**
     * 发给 army 的号角：带军队标记（ToolTag；NULL 军不写键）。阵营文件写了 deploy.horn 的（LAW 的沉思号角）按数据造：音色、变体键；
     * 没写的 = 想象号角
     */
    public static ItemStack horn(String army) {
        FactionDefs.HornDef def = FactionDefs.horn(army);
        if (def == FactionDefs.DREAM) return ArmyToolItem.tag(horn(), army);
        ItemStack horn = new ItemStack(Items.GOAT_HORN);
        var id = net.minecraft.resources.Identifier.tryParse(def.instrument());
        if (id != null) horn.set(DataComponents.INSTRUMENT, new net.minecraft.world.item.component.InstrumentComponent(
                net.minecraft.resources.ResourceKey.create(net.minecraft.core.registries.Registries.INSTRUMENT, id)));
        markHorn(horn, def.variant());
        ArmyToolItem.tag(horn, army);
        ItemCaps.writeInitialLore.accept(ItemCaps.InitialLore.HORN, horn);
        return horn;
    }

    /**
     * 两支号角是同一种音色（kit 数据里放的原版号角换成带标记的那支时用）。按音色的注册键比：kit 数据解析出来的组件存的是注册表条目，
     * horn(army) 造的存的是键，两者组件不相等（11-17 LettuceK 因此领到两支沉思号角）
     */
    public static boolean sameInstrument(ItemStack a, ItemStack b) {
        return a.is(Items.GOAT_HORN) && b.is(Items.GOAT_HORN) && java.util.Objects.equals(instrument(a), instrument(b));
    }

    private static Object instrument(ItemStack horn) {
        var c = horn.get(DataComponents.INSTRUMENT);
        return c == null ? null : c.instrument().key().orElse(null);
    }

    public static ItemStack horn() {
        ItemStack horn = new ItemStack(Items.GOAT_HORN);
        horn.set(DataComponents.INSTRUMENT,
                new net.minecraft.world.item.component.InstrumentComponent(net.minecraft.world.item.Instruments.DREAM_GOAT_HORN));
        markHorn(horn);
        ItemCaps.writeInitialLore.accept(ItemCaps.InitialLore.HORN, horn);
        return horn;
    }

    private static void markHorn(ItemStack horn) {
        var nbt = horn.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag();
        nbt.putBoolean(DREAM_HORN, true); horn.set(DataComponents.CUSTOM_DATA, CustomData.of(nbt));
    }

    /** 写变体键（别的阵营的号角）；NULL 的想象号角仍用 mark，物品与以前逐字相同 */
    private static void markHorn(ItemStack horn, String variant) {
        var nbt = horn.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag();
        nbt.putString(HORN_VARIANT, variant); horn.set(DataComponents.CUSTOM_DATA, CustomData.of(nbt));
    }

    public static boolean markedHorn(ItemStack horn) {
        if (!horn.is(Items.GOAT_HORN)) return false;
        var nbt = horn.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag();
        return nbt.getBooleanOr(DREAM_HORN, false) || !nbt.getStringOr(HORN_VARIANT, "").isEmpty();
    }

    public static void orbitalRod(ItemStack rod) {
        rod.set(DataComponents.MAX_DAMAGE, 64);
        rod.setDamageValue(60);
        orbitalAppearance(rod);
    }

    public static boolean orbitalAppearance(ItemStack rod) {
        var name = Component.literal(ORBITAL_NAME);
        boolean changed = !java.util.Objects.equals(rod.get(DataComponents.CUSTOM_NAME), name);
        if (changed) rod.set(DataComponents.CUSTOM_NAME, name);
        if (!rod.getOrDefault(DataComponents.ENCHANTMENTS, net.minecraft.world.item.enchantment.ItemEnchantments.EMPTY).isEmpty()) {
            rod.remove(DataComponents.ENCHANTMENTS); changed = true;
        }
        if (rod.has(DataComponents.ENCHANTMENT_GLINT_OVERRIDE)) {
            rod.remove(DataComponents.ENCHANTMENT_GLINT_OVERRIDE); changed = true;
        }
        return changed;
    }

    public static ItemStack fish() {
        ItemStack bucket = new ItemStack(Items.SALMON_BUCKET);
        bucket.set(DataComponents.SALMON_SIZE, net.minecraft.world.entity.animal.fish.Salmon.Variant.MEDIUM);
        CompoundTag data = new CompoundTag();
        data.putBoolean(DRY_FISH, true);
        data.putBoolean("Invulnerable", true);
        bucket.set(DataComponents.BUCKET_ENTITY_DATA, CustomData.of(data));
        ItemCaps.writeInitialLore.accept(ItemCaps.InitialLore.FISH, bucket);
        return bucket;
    }
}
