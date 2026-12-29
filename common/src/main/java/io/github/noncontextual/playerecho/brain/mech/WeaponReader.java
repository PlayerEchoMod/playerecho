package io.github.noncontextual.playerecho.brain.mech;

import io.github.noncontextual.playerecho.brain.core.ArrowProfile;
import io.github.noncontextual.playerecho.brain.core.WeaponProfile;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.enchantment.effects.AddValue;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.KineticWeapon;
import net.minecraft.world.item.enchantment.EnchantmentEffectComponents;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.EnchantmentTarget;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.item.enchantment.effects.ExplodeEffect;
import net.minecraft.world.item.enchantment.effects.Ignite;

import java.util.List;

/** 物品堆 → WeaponProfile 的唯一读法，数都是问原版要的，数据包和模组加的一样算；方块和空手也有一份 */
public final class WeaponReader {
    private WeaponReader() {}

    /** foe = 打谁（亡灵杀手这类看对象），没有对手给自己；might = 力量、虚弱给的伤害，随人不随物品 */
    public static WeaponProfile read(ServerPlayer me, LivingEntity foe, ItemStack s, int slot, double might) {
        double[][] mods = new double[ATTRIBUTES.size()][3];
        s.forEachModifier(EquipmentSlot.MAINHAND, (attribute, m) -> {
            int i = ATTRIBUTES.indexOf(attribute);
            if (i >= 0) mods[i][m.operation().ordinal()] = m.operation() == AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL
                    ? (1 + mods[i][2]) * (1 + m.amount()) - 1 : mods[i][m.operation().ordinal()] + m.amount();
        });
        float base = (float) Math.max(0, value(mods, 0, 1) + might);
        var level = me.level();
        var source = s.getDamageSource(me, () -> me.damageSources().playerAttack(me));
        // 重锤的加伤看这一刻掉了多高，不能记下来
        if (!ItemCaps.mace(s)) base += s.getItem().getAttackDamageBonus(foe, base, source);
        float damage = EnchantmentHelper.modifyDamage(level, s, foe, source, base);
        double fire = 0, launch = 0;
        int lunge = 0;
        // 原版对这几样只有执行、没有询问，读数据
        for (var entry : s.getEnchantments().entrySet()) {
            int n = entry.getIntValue();
            if (entry.getKey().is(Enchantments.LUNGE)) lunge = n;
            for (var hit : entry.getKey().value().getEffects(EnchantmentEffectComponents.POST_ATTACK)) {
                if (hit.enchanted() != EnchantmentTarget.ATTACKER) continue;
                if (hit.effect() instanceof Ignite burn && hit.affected() == EnchantmentTarget.VICTIM)
                    fire = Math.max(fire, burn.duration().calculate(n));
                if (hit.effect() instanceof ExplodeEffect blast && hit.affected() == EnchantmentTarget.ATTACKER)
                    launch = Math.max(launch, blast.knockbackMultiplier().map(k -> (double) k.calculate(n)).orElse(1.0));
            }
        }
        var range = s.get(DataComponents.ATTACK_RANGE);
        var pierce = s.get(DataComponents.PIERCING_WEAPON);
        var k = s.get(DataComponents.KINETIC_WEAPON);
        var kinetic = k == null ? null : new WeaponProfile.Kinetic(k.delayTicks(), k.contactCooldownTicks(),
                k.damageConditions().map(WeaponReader::condition).orElse(null),
                k.knockbackConditions().map(WeaponReader::condition).orElse(null),
                k.dismountConditions().map(WeaponReader::condition).orElse(null), 20 * k.damageMultiplier(), damage - base);
        return new WeaponProfile(slot, lunge, range == null ? 0 : range.minRange(), range == null ? value(mods, 2, 3) : range.maxRange(),
                range == null ? 0 : range.hitboxMargin(), damage, 20 / Math.max(0.01, value(mods, 1, 4)),
                s.getOrDefault(DataComponents.MINIMUM_ATTACK_CHARGE, 0f), EnchantmentHelper.modifyKnockback(level, s, foe, source, (float) value(mods, 3, 0)),
                pierce != null, pierce != null && pierce.dealsKnockback(), kinetic,
                new WeaponProfile.Traits(damage - base, 1 - EnchantmentHelper.modifyArmorEffectiveness(level, s, foe, source, 1),
                        ItemCaps.disableTicks(s), fire, ItemCaps.sword(s), value(mods, 4, 0), ItemCaps.mace(s),
                        EnchantmentHelper.modifyFallBasedDamage(level, s, foe, source, 0), launch,
                        EnchantmentHelper.getTridentSpinAttackStrength(s, me),
                        EnchantmentHelper.getTridentReturnToOwnerAcceleration(level, s, me) > 0, value(mods, 5, 1)));
    }

    public static ArrowProfile trident(ServerPlayer me, ItemStack stack, net.minecraft.world.entity.EntityType<?> target) {
        double damage = 8; // ThrownTrident.onHitEntity, independent of melee charge and Strength
        if (target.is(net.minecraft.tags.EntityTypeTags.SENSITIVE_TO_IMPALING)) {
            var impaling = me.level().registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.IMPALING);
            int n = EnchantmentHelper.getItemEnchantmentLevel(impaling, stack);
            if (n > 0) for (var effect : impaling.value().getEffects(EnchantmentEffectComponents.DAMAGE))
                if (effect.effect() instanceof AddValue add) damage += add.value().calculate(n);
        }
        return ArrowProfile.trident(damage, EnchantmentHelper.getTridentReturnToOwnerAcceleration(me.level(), stack, me));
    }

    public static ArrowProfile arrow(ServerPlayer me, ItemStack weapon, ItemStack ammo) {
        var level = me.level();
        boolean crossbow = ItemCaps.crossbow(weapon);
        int ticks = crossbow ? CrossbowItem.getChargeDuration(weapon, me) : ArrowProfile.DRAW;
        double damage = ArrowProfile.BASE, punch = 0;
        // Power and Punch require a direct arrow attacker. Read their vanilla effects without creating an entity.
        var registry = level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT);
        var power = registry.getOrThrow(Enchantments.POWER);
        int n = EnchantmentHelper.getItemEnchantmentLevel(power, weapon);
        if (n > 0) for (var effect : power.value().getEffects(EnchantmentEffectComponents.DAMAGE))
            if (effect.effect() instanceof AddValue add) damage += add.value().calculate(n);
        var push = registry.getOrThrow(Enchantments.PUNCH);
        n = EnchantmentHelper.getItemEnchantmentLevel(push, weapon);
        if (n > 0) for (var effect : push.value().getEffects(EnchantmentEffectComponents.KNOCKBACK))
            if (effect.effect() instanceof AddValue add) punch += add.value().calculate(n);
        var load = weapon.get(DataComponents.CHARGED_PROJECTILES);
        boolean loaded = load != null && !load.isEmpty();
        int count = loaded ? load.getItems().size()
                : EnchantmentHelper.processProjectileCount(level, weapon, me, 1);
        return new ArrowProfile(crossbow, loaded, ticks, damage, punch, EnchantmentHelper.getPiercingCount(level, weapon, ammo),
                count, EnchantmentHelper.processProjectileSpread(level, weapon, me, 0));
    }

    private static final List<Holder<Attribute>> ATTRIBUTES = List.of(Attributes.ATTACK_DAMAGE, Attributes.ATTACK_SPEED,
            Attributes.ENTITY_INTERACTION_RANGE, Attributes.ATTACK_KNOCKBACK, Attributes.SWEEPING_DAMAGE_RATIO, Attributes.MOVEMENT_SPEED);

    private static double value(double[][] mods, int i, double base) {
        return (base + mods[i][0]) * (1 + mods[i][1]) * (1 + mods[i][2]);
    }

    private static WeaponProfile.Condition condition(KineticWeapon.Condition c) {
        return new WeaponProfile.Condition(c.maxDurationTicks(), c.minSpeed() / 20.0, c.minRelativeSpeed() / 20.0);
    }
}
