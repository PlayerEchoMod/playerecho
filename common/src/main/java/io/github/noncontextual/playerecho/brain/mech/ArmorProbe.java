package io.github.noncontextual.playerecho.brain.mech;

import io.github.noncontextual.playerecho.brain.core.Snapshot;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.EnchantmentEffectComponents;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.Enchantments;

/**
 * 护甲补位的宿主事实（SKILLS.md §5.6 护甲一条，11-07 玩家群「装备爆了也不会换上」）：四格哪格空着该补、背包里每件能补哪格与比较用的数值，写 Snapshot.WearView。
 * 每兵一个。没有空格要补时不扫背包
 */
public final class ArmorProbe {
    static final EquipmentSlot[] SLOTS = {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};

    /**
     * armorOff = 本兵编队的装备是「盔甲脱」（姿态装备行，作者 11-07 发版后；取代原来按动作记的 doffed）：四格都不补，打完仗也不穿回去，直到编队设回「穿」；
     * escrow = 装备托管中（投送隐匿，托管结束时原物还回来）
     */
    public void fill(Snapshot.WearView v, ServerPlayer p, boolean armorOff, boolean escrow) {
        v.reset();
        boolean any = false;
        for (int a = 0; a < 4; a++) {
            v.open[a] = open(p.getItemBySlot(SLOTS[a]).isEmpty(), armorOff, escrow);
            any |= v.open[a];
        }
        if (!any) return;
        var protection = p.level().registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.PROTECTION);
        var inv = p.getInventory();
        for (int i = 0; i < 36; i++) {
            ItemStack s = inv.getItem(i);
            int a = slot(s);
            if (a < 0 || !v.open[a]) continue;
            var value = measure(s, SLOTS[a], protection);
            if (value.points() <= 0) continue;
            v.fits[i] = a;
            v.points[i] = value.points();
            v.toughness[i] = value.toughness();
            v.protection[i] = (int) value.protection();
            v.durability[i] = s.isDamageableItem() ? s.getMaxDamage() - s.getDamageValue() : Integer.MAX_VALUE;
        }
    }

    static Snapshot.Armor measure(ItemStack stack, EquipmentSlot slot, Holder<Enchantment> protection) {
        if (stack.isEmpty()) return Snapshot.Armor.ZERO;
        double[] armor = {0, 0};
        var mods = stack.get(DataComponents.ATTRIBUTE_MODIFIERS);
        if (mods != null) mods.forEach(slot, (attr, mod) -> {
            if (attr.equals(Attributes.ARMOR)) armor[0] += mod.amount();
            else if (attr.equals(Attributes.ARMOR_TOUGHNESS)) armor[1] += mod.amount();
        });
        int level = EnchantmentHelper.getItemEnchantmentLevel(protection, stack);
        return armor[0] == 0 && armor[1] == 0 && level == 0 ? Snapshot.Armor.ZERO
                : new Snapshot.Armor(armor[0], armor[1], level);
    }

    /** 这一格该不该补：空着、编队不是盔甲脱、不在装备托管中 */
    public static boolean open(boolean empty, boolean armorOff, boolean escrow) {
        return empty && !armorOff && !escrow;
    }

    /** 能补进哪一格（0–3）：有 equippable 且槽位是四格之一、不是鞘翅、不带绑定诅咒（穿上就脱不下，胸甲格还会挡住换鞘翅）；否则 −1 */
    static int slot(ItemStack s) {
        if (s.isEmpty()) return -1;
        var eq = s.get(DataComponents.EQUIPPABLE);
        if (eq == null || ItemCaps.glider(s)) return -1;
        if (EnchantmentHelper.has(s, EnchantmentEffectComponents.PREVENT_ARMOR_CHANGE)) return -1;
        for (int a = 0; a < 4; a++) if (eq.slot() == SLOTS[a]) return a;
        return -1;
    }
}
