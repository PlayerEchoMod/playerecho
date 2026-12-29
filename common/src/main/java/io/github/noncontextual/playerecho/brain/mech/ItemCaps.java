package io.github.noncontextual.playerecho.brain.mech;

import java.util.Map;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.tags.ItemTags;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.TntBlock;
import io.github.noncontextual.playerecho.brain.control.HotbarLayout.Cat;
import io.github.noncontextual.playerecho.brain.control.LoadoutPlan;
import io.github.noncontextual.playerecho.brain.core.ItemCategories;
import io.github.noncontextual.playerecho.brain.core.Mechanics;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.block.ShulkerBoxBlock;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * 物品能干什么，按原版物品属性认，不按 kit 名字、不按格位（作者 10-28「不管给 bot 什么 kit，他总能想到自己要用的方式」）。
 * 改过的 kit 换了物品（圆石代替末地石、别的食物、多一把镐）兵照样认得。
 */
public final class ItemCaps {
    private ItemCaps() {}

    /** 宿主装（PlayerEcho.onInitialize）：有效信物 = Tokens.validArmy ≠ null；带标记的物品 = 任何信物（不论有效）或调试工具。没装时都不是 */
    public static java.util.function.Predicate<ItemStack> validToken = s -> false, markedItem = s -> false;
    public static java.util.function.Predicate<ItemStack> token = stack -> false;
    public static java.util.function.BiConsumer<ItemStack, String[]> writeMarkedLore = (stack, lines) -> {};

    public static final String MANAGED_LORE_KEY = "playerecho_item_lore";
    public enum InitialLore { FISH, HORN, UNBOUND_PEARL_ROD }
    public static java.util.function.Predicate<ItemStack> hasManagedLore = stack -> false;
    public static java.util.function.BooleanSupplier loreVisible = () -> true;
    public static java.util.function.BiPredicate<ServerPlayer, ItemStack> refreshManagedLore = (player, stack) -> false;
    public static java.util.function.BiConsumer<InitialLore, ItemStack> writeInitialLore = (kind, stack) -> {};

    /** Only known passive main-hand items; the caller also requires an empty interaction ray. */
    public static boolean passiveShieldHand(ItemStack s) {
        if (s.isEmpty()) return true;
        if (markedItem.test(s)) return false;
        if (s.has(DataComponents.CONSUMABLE) || s.has(DataComponents.EQUIPPABLE)
                || s.getUseAnimation() != net.minecraft.world.item.ItemUseAnimation.NONE) return false;
        return s.getItem().getClass() == net.minecraft.world.item.Item.class || sword(s) || tool(s) || mace(s);
    }

    public static boolean apple(ItemStack s) {
        return s.is(Items.GOLDEN_APPLE);
    }

    public static boolean enchantedApple(ItemStack s) {
        return s.is(Items.ENCHANTED_GOLDEN_APPLE);
    }

    /**
     * 不死图腾：带死亡保护组件的物品。有效信物不算（army_model_addendum_1115：兵捡起的 NULL 图腾只放背包、不进手，弹不掉；
     * 它自己的普通图腾照常用）。成本：只对带这个组件、又带 custom_data 的物品多比一次编号
     */
    public static boolean totem(ItemStack s) {
        return s.has(DataComponents.DEATH_PROTECTION) && !token(s);
    }

    /** 平时吃的食物：有饱食度的，金苹果（留着回血）和紫颂果（会乱传送）除外 */
    public static boolean food(ItemStack s) {
        return s.has(DataComponents.FOOD) && !apple(s) && !enchantedApple(s) && !s.is(Items.CHORUS_FRUIT);
    }

    /**
     * 垫脚 / 搭路用的方块：放下去是完整方块、没有方块实体（箱子、熔炉右键会开界面）、不会掉落（沙子、砾石）、不是 TNT。
     * 默认 kit 的末地石当然算；改 kit 换成圆石、木板也认
     */
    public static boolean block(ItemStack s) {
        if (!(s.getItem() instanceof BlockItem bi) || BoxItems.RESOURCES.containsKey(bi)) return false;
        Block b = bi.getBlock();
        if (b instanceof BaseEntityBlock || b instanceof FallingBlock || b instanceof TntBlock) return false;
        return b.defaultBlockState().isSolidRender() && b.defaultDestroyTime() >= 0;
    }

    /** 挖掘工具（镐 / 锹 / 斧 / 锄）：有工具组件的 */
    public static boolean tool(ItemStack s) {
        return s.has(DataComponents.TOOL);
    }

    /** 这件东西挖这个方块的原版每 tick 进度（效率、急迫、挖掘疲劳、水下、离地都算；McBlockGrid.breakDelta） */
    public static float digSpeed(net.minecraft.server.level.ServerPlayer p, ItemStack s, net.minecraft.world.level.block.state.BlockState state) {
        return io.github.noncontextual.playerecho.brain.mech.McBlockGrid.breakDelta(p, s, state);
    }

    public static boolean potion(ItemStack stack) {
        return stack.is(Items.POTION) || stack.is(Items.SPLASH_POTION) || stack.is(Items.LINGERING_POTION);
    }

    /** 收集药水及容器中的有益持续效果，同类取等级最高、同级最久。 */
    public static void collectPotionBuffs(ItemStack stack, Map<Holder<MobEffect>, MobEffectInstance> out) {
        if (stack.isEmpty()) return;
        if (potion(stack)) {
            var contents = stack.get(DataComponents.POTION_CONTENTS);
            if (contents != null) for (MobEffectInstance effect : contents.getAllEffects()) {
                if (!effect.getEffect().value().isBeneficial() || effect.getEffect().value().isInstantenous()) continue;
                var old = out.get(effect.getEffect());
                if (old == null || effect.getAmplifier() > old.getAmplifier()
                        || effect.getAmplifier() == old.getAmplifier() && effect.getDuration() > old.getDuration())
                    out.put(effect.getEffect(), effect);
            }
        }
        var box = stack.get(DataComponents.CONTAINER);
        if (box != null) for (ItemStack child : box.nonEmptyItems()) collectPotionBuffs(child, out);
    }

    public static boolean pearl(ItemStack s) {
        return s.getItem() instanceof net.minecraft.world.item.EnderpearlItem;
    }

    public static boolean sword(ItemStack s) {
        return s.is(ItemTags.SWORDS);
    }

    public static boolean axe(ItemStack s) {
        return s.is(ItemTags.AXES);
    }

    public static double meleeBase(ItemStack s) {
        if (s == null || s.isEmpty()) return Double.NaN;
        var mods = s.get(DataComponents.ATTRIBUTE_MODIFIERS);
        double damage = mods == null ? 1 : mods.compute(Attributes.ATTACK_DAMAGE, 1, EquipmentSlot.MAINHAND);
        return damage > 1 || s.has(DataComponents.WEAPON) || reachWeapon(s) ? damage : Double.NaN;
    }

    public static double meleePeriod(ItemStack s) {
        var mods = s.get(DataComponents.ATTRIBUTE_MODIFIERS);
        double speed = mods == null ? 4 : mods.compute(Attributes.ATTACK_SPEED, 4, EquipmentSlot.MAINHAND);
        return 20 / Math.max(0.01, speed);
    }

    private static final Map<Item, Mechanics.Blade> BLADES = new java.util.concurrent.ConcurrentHashMap<>();

    /** 这种物品出厂的攻击属性：别人手里那件只看得出种类和材质 */
    public static Mechanics.Blade blade(ItemStack s) {
        return BLADES.computeIfAbsent(s.getItem(), i -> {
            var plain = i.getDefaultInstance();
            var mods = plain.get(DataComponents.ATTRIBUTE_MODIFIERS);
            return new Mechanics.Blade(mods == null ? 1 : mods.compute(Attributes.ATTACK_DAMAGE, 1, EquipmentSlot.MAINHAND), (float) meleePeriod(plain));
        });
    }

    /** 打在盾上让盾冷却几 tick；破不了盾的为 0 */
    public static int disableTicks(ItemStack s) {
        var weapon = s == null ? null : s.get(DataComponents.WEAPON);
        return weapon == null ? 0 : Math.round(20 * weapon.disableBlockingForSeconds());
    }

    public static double sharpness(int level) {
        return level > 0 ? 0.5 * (level + 1) : 0;
    }

    public static boolean reachWeapon(ItemStack s) {
        return s.has(DataComponents.PIERCING_WEAPON) || s.has(DataComponents.KINETIC_WEAPON);
    }

    public static boolean spear(ItemStack s) {
        return s.is(ItemTags.SPEARS);
    }

    public static boolean mace(ItemStack s) {
        return s.getItem() instanceof net.minecraft.world.item.MaceItem;
    }

    public static boolean vanillaMace(ItemStack s) {
        return s.is(net.minecraft.world.item.Items.MACE);
    }

    public static String weaponClass(ItemStack s) {
        if (s.isEmpty()) return null;
        if (sword(s)) return "sword";
        if (axe(s)) return "axe";
        if (spear(s)) return "spear";
        if (mace(s)) return "mace";
        if (trident(s)) return "trident";
        if (crossbow(s)) return "crossbow";
        if (s.is(Items.BOW)) return "bow";
        return null;
    }

    public static boolean trident(ItemStack s) {
        return s.getItem() instanceof net.minecraft.world.item.TridentItem;
    }

    public static boolean riptideTrident(ItemStack s) {
        if (!trident(s)) return false;
        var ench = s.getEnchantments();
        for (var entry : ench.entrySet()) {
            if (entry.getKey().is(net.minecraft.world.item.enchantment.Enchantments.RIPTIDE) && entry.getIntValue() > 0) return true;
        }
        return false;
    }

    public static boolean crossbow(ItemStack s) {
        return s.getItem() instanceof net.minecraft.world.item.CrossbowItem;
    }

    public static boolean firework(ItemStack s) {
        return s.getItem() instanceof net.minecraft.world.item.FireworkRocketItem;
    }

    /** Crossbow ammunition: an unstarred rocket deals no damage. */
    public static boolean combatFirework(ItemStack s) {
        var fireworks = firework(s) ? s.get(DataComponents.FIREWORKS) : null;
        return fireworks != null && !fireworks.explosions().isEmpty();
    }

    /** Combat stars damage their rider; only unstarred rockets are propulsion supplies. */
    public static boolean flightFirework(ItemStack s) {
        return firework(s) && !combatFirework(s);
    }

    public static boolean windCharge(ItemStack s) {
        return s.getItem() instanceof net.minecraft.world.item.WindChargeItem;
    }

    private static final class Classifier {
        static final Function<ItemStack, String> KIND = ItemCategories.get().compile(ItemCaps::bind);
    }

    private static Predicate<ItemStack> bind(ItemCategories.Match match) {
        if (match.item() != null) {
            Item item = BuiltInRegistries.ITEM.getValue(Identifier.parse(match.item()));
            return stack -> stack.getItem() == item;
        }
        if (match.tag() != null) {
            TagKey<Item> tag = TagKey.create(Registries.ITEM, Identifier.parse(match.tag()));
            return stack -> stack.is(tag);
        }
        return stack -> has(match.cap(), stack);
    }

    /** ROSTER1226 */
    private static final class BoxItems {
        static final Map<Item, Integer> RESOURCES = resources();

        private static Map<Item, Integer> resources() {
            var resources = new java.util.HashMap<Item, Integer>();
            for (var row : ItemCategories.get().rows()) if (row.box() != null)
                resources.put(BuiltInRegistries.ITEM.getValue(Identifier.parse(row.match().getFirst().item())), row.box().resource());
            return Map.copyOf(resources);
        }
    }

    public static boolean boxSupply(int kind, ItemStack stack) {
        return kind >= 0 && BoxItems.RESOURCES.getOrDefault(stack.getItem(), -1) == kind;
    }

    public static String kind(ItemStack s) {
        return Classifier.KIND.apply(s);
    }

    public static Cat category(ItemStack s) {
        return s.isEmpty() ? Cat.EMPTY : LoadoutPlan.cat(kind(s));
    }

    public static boolean longInvisibility(ItemStack stack) {
        var contents = stack.get(DataComponents.POTION_CONTENTS);
        return stack.is(Items.SPLASH_POTION) && contents != null && contents.is(net.minecraft.world.item.alchemy.Potions.LONG_INVISIBILITY);
    }

    static boolean equips(ItemStack s, EquipmentSlot slot) {
        var eq = s.get(DataComponents.EQUIPPABLE);
        return eq != null && eq.slot() == slot;
    }

    public static boolean has(ItemCategories.Capability cap, ItemStack s) {
        return switch (cap) {
            case totem -> totem(s);
            case glider -> glider(s);
            case flightFirework -> flightFirework(s);
            case firework -> firework(s);
            case food -> food(s);
            case block -> block(s);
            case tool -> tool(s);
            case shield -> shield(s);
            case pearl -> pearl(s);
            case windCharge -> windCharge(s);
            case mace -> mace(s);
            case crossbow -> crossbow(s);
            case trident -> trident(s);
            case reachWeapon -> reachWeapon(s);
            case longInvisibility -> longInvisibility(s);
            case shulkerBox -> s.getItem() instanceof BlockItem b && b.getBlock() instanceof ShulkerBoxBlock;
            case potionContents -> s.has(DataComponents.POTION_CONTENTS);
            case chestplate -> MaceProbe.chestplate(s);
            case leggings -> equips(s, EquipmentSlot.LEGS);
            case helmet -> equips(s, EquipmentSlot.HEAD);
            case boots -> equips(s, EquipmentSlot.FEET);
            case equippable -> s.has(DataComponents.EQUIPPABLE);
        };
    }

    /** 有效信物（任何一支军队的）：只比编号，不复制标签 */
    public static boolean token(ItemStack s) {
        return validToken.test(s);
    }

    /** 盾：带格挡组件的物品；盾信物不算（同 totem：兵拿着的信物不进手，作者 11-15「和普通兵一样」之前先不让它举） */
    public static boolean shield(ItemStack s) {
        return s.has(DataComponents.BLOCKS_ATTACKS) && !token(s);
    }

    public static boolean glider(ItemStack s) {
        return s.has(DataComponents.GLIDER);
    }
}
