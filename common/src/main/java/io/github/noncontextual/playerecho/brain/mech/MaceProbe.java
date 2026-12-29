package io.github.noncontextual.playerecho.brain.mech;

import io.github.noncontextual.playerecho.brain.mech.ItemCaps;
import io.github.noncontextual.playerecho.brain.core.MaceView;
import io.github.noncontextual.playerecho.brain.core.WeaponProfile;
import net.minecraft.world.item.component.KineticWeapon;
import io.github.noncontextual.playerecho.mixin.FireworkRocketEntityAccessor;
import net.minecraft.core.Registry;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.FireworkRocketEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * 锤兵的感知适配器（docs/MACE.md §8、§10）：自身物品、身上穿的、头顶开阔高度、脚下地面，写进 MaceView。只读不写，只在锤兵宿主调用。
 * 都是兵自己看得见 / 知道的：自己的快捷栏与附魔、头顶和脚下的方块。
 */
public final class MaceProbe {
    private static final int HEADROOM_SCAN = (int) io.github.noncontextual.playerecho.brain.core.MaceView.HEADROOM_OPEN, DROP_SCAN = 64;
    /** 宿主给的落点推演（与 DescendProbe 共用同一份）；null = 只有 64 格射线 */
    public LandingProbe landing;

    /** column = 也做头顶 / 脚下的柱扫描与摔落保护（射线、附魔计算）；为假时这三项留缺省（headroom 30、groundY NaN、protection 0），物品格照填 */
    public void fill(MaceView m, ServerPlayer p, ItemStack heldAtTickStart, boolean column) {
        fill(m, p, heldAtTickStart, column, -1);
    }

    /** 物品格一段与摔落保护的缓存（snapshot_on_demand.md S1）：invGen = 本兵本 tick 的背包指纹代数（InvPrint.observe），−1 = 不缓存 */
    private final MaceView items = new MaceView();
    private long itemsGen = -1, protGen = -1;
    private double prot;

    /**
     * invGen ≥ 0：物品格一段（快捷栏 / 背包 / 胸甲 / 副手的物品、附魔、数量、饥饿值、手持物射程）只由背包指纹决定，指纹代数没变就照抄上次算好的；
     * 摔落保护只由装备堆决定（InvPrint.protectionCacheable 成立时）同样照抄。攻击冷却、柱扫描每次现算
     */
    public void fill(MaceView m, ServerPlayer p, ItemStack heldAtTickStart, boolean column, long invGen) {
        fillItems(m, p, heldAtTickStart, invGen, p.getAttackStrengthScale(0));
        if (column) fillColumn(m, p, invGen);
    }

    /** Inventory facts use the equipment view held for the snapshot barrier. */
    public void fillItems(MaceView m, ServerPlayer p, ItemStack heldAtTickStart, long invGen, float attackCharge) {
        long pt = io.github.noncontextual.playerecho.brain.core.Prof.t0();
        m.reset();
        m.probed = true;
        m.attackCharge = attackCharge;
        ServerLevel w = p.level();
        boolean cache = invGen >= 0;
        if (cache) {
            if (invGen != itemsGen) {
                items.reset();
                items(items, p, heldAtTickStart, w);
                itemsGen = invGen;
            }
            copyItems(items, m);
            if (InvPrint.VERIFY) {
                MaceView fresh = new MaceView();
                fresh.reset();
                fresh.probed = true;
                fresh.attackCharge = m.attackCharge;
                items(fresh, p, heldAtTickStart, w);
                String diff = diff(fresh, m);
                InvPrint.check("probeItems", diff == null, diff);
            }
        } else items(m, p, heldAtTickStart, w);
        if (!m.weapons.isEmpty()) {
            var speed = p.getKnownSpeed();
            m.velocity = new io.github.noncontextual.playerecho.brain.core.Vec3(speed.x, speed.y, speed.z);
        }
        io.github.noncontextual.playerecho.brain.core.Prof.lap("probe:items", pt);
    }

    private long rainAt = Long.MIN_VALUE;
    private boolean wetRain;

    public void fillRiptideWet(MaceView m, ServerPlayer p, long tick) {
        if (m.riptideSlot < 0) return;
        if (p.isInWater()) {
            m.riptideWet = true;
        } else if (p.level().isRaining()) {
            if (rainAt == Long.MIN_VALUE || tick - rainAt >= 4) {
                wetRain = p.isInWaterOrRain();
                rainAt = tick;
            }
            m.riptideWet = wetRain;
        } else {
            rainAt = Long.MIN_VALUE;
        }
    }

    /** Attribute/shape queries keep their original position on the server thread. */
    public void fillColumn(MaceView m, ServerPlayer p, long invGen) {
        long pt = io.github.noncontextual.playerecho.brain.core.Prof.t0();
        ServerLevel w = p.level();
        boolean cache = invGen >= 0;
        m.column = true;
        if (cache && InvPrint.protectionCacheable(w)) {
            if (invGen != protGen) {
                prot = EnchantmentHelper.getDamageProtection(w, p, w.damageSources().fall());
                protGen = invGen;
            }
            m.protection = prot;
            if (InvPrint.VERIFY) {
                double fresh = EnchantmentHelper.getDamageProtection(w, p, w.damageSources().fall());
                InvPrint.check("protection", Double.compare(fresh, prot) == 0, fresh + " vs " + prot);
            }
        } else m.protection = EnchantmentHelper.getDamageProtection(w, p, w.damageSources().fall());
        pt = io.github.noncontextual.playerecho.brain.core.Prof.lap2("probe:protection", pt);
        m.headroom = headroom(w, p);
        m.groundY = ground(w, p);
        io.github.noncontextual.playerecho.brain.core.Prof.lap("probe:rays", pt);
    }

    /** 物品格一段写的字段（items 方法写的全部）；漏抄一个 snapVerify 就会报（diff 比全部字段） */
    private static void copyItems(MaceView f, MaceView t) {
        t.rocketStock = f.rocketStock;
        t.emptySlot = f.emptySlot;
        t.mace = f.mace; t.maceBreach = f.maceBreach; t.axe = f.axe; t.sword = f.sword; t.spear = f.spear;
        t.weapons = f.weapons;
        t.strikes = f.strikes;
        t.glideChange = f.glideChange;
        t.lunge = f.lunge; t.spearUses = f.spearUses; t.spearMinReach = f.spearMinReach; t.spearReach = f.spearReach;
        t.riptideSlot = f.riptideSlot; t.riptideStrength = f.riptideStrength;
        t.throwTridentSlot = f.throwTridentSlot; t.tridentReturns = f.tridentReturns;
        t.wind = f.wind; t.winds = f.winds;
        t.firework = f.firework; t.fireworkFlight = f.fireworkFlight; t.fireworks = f.fireworks;
        t.fireworkLow = f.fireworkLow; t.fireworkLowFlight = f.fireworkLowFlight;
        t.pearl = f.pearl; t.pearls = f.pearls;
        t.elytraHotbar = f.elytraHotbar; t.chestHotbar = f.chestHotbar;
        t.windBurst = f.windBurst; t.density = f.density; t.breach = f.breach;
        t.wearingElytra = f.wearingElytra; t.elytraInv = f.elytraInv; t.elytraUsable = f.elytraUsable; t.elytraDurability = f.elytraDurability;
        t.spearInv = f.spearInv; t.maceBreachInv = f.maceBreachInv; t.foodInv = f.foodInv;
        t.fed = f.fed;
        t.heldReach = f.heldReach;
    }

    /** snapVerify：两份 MaceView 的全部基本类型字段逐个比（Double.compare 口径，NaN 相等）；相同返回 null */
    static String diff(MaceView a, MaceView b) {
        if (!a.weapons.equals(b.weapons)) return "weapons";
        if (!a.strikes.equals(b.strikes)) return "strikes";
        if (!a.glideChange.equals(b.glideChange)) return "glideChange";
        for (java.lang.reflect.Field f : MaceView.class.getFields()) {
            if (java.lang.reflect.Modifier.isStatic(f.getModifiers()) || !f.getType().isPrimitive()) continue;
            try {
                Object x = f.get(a), y = f.get(b);
                boolean same = x instanceof Double dx && y instanceof Double dy ? Double.compare(dx, dy) == 0
                        : x instanceof Float fx && y instanceof Float fy ? Float.compare(fx, fy) == 0 : x.equals(y);
                if (!same) return f.getName() + " fresh=" + x + " cached=" + y;
            } catch (IllegalAccessException e) {
                return f.getName() + " " + e;
            }
        }
        return null;
    }

    /** 物品格一段（改前 fill 的前半，逐字未改） */
    private static void items(MaceView m, ServerPlayer p, ItemStack heldAtTickStart, ServerLevel w) {
        Registry<Enchantment> ench = w.registryAccess().lookupOrThrow(Registries.ENCHANTMENT);
        var inv = p.getInventory();
        int maceAny = -1, density = -1, breach = -1;
        java.util.List<WeaponProfile> weapons = null, strikes = null;
        for (int i = 0; i < 9; i++) {
            ItemStack s = inv.getItem(i);
            trident(m, p, i, s, ench);
            if(ItemCaps.flightFirework(s))m.rocketStock+=s.getCount();
            if (s.isEmpty()) {
                if (m.emptySlot < 0) m.emptySlot = i;
                continue;
            }
            double base = ItemCaps.meleeBase(s);
            var weapon = Double.isNaN(base) ? null : WeaponReader.read(p, p, s, i, 0);
            if (weapon != null && (weapon.piercing() || weapon.damage() > 1)) {
                if (strikes == null) strikes = new java.util.ArrayList<>();
                strikes.add(weapon);
            }
            if (weapon != null && (weapon.piercing() || weapon.kinetic() != null)) {
                if (weapons == null) weapons = new java.util.ArrayList<>();
                weapons.add(weapon);
                if (ItemCaps.spear(s) && (m.spear < 0 || weapon.lunge() > m.lunge)) {
                    m.spear = i;
                    m.lunge = weapon.lunge();
                    m.spearUses = s.isDamageableItem() ? s.getMaxDamage() - s.getDamageValue() : Integer.MAX_VALUE;
                    m.spearMinReach = weapon.minReach();
                    m.spearReach = weapon.maxReach();
                }
            }
            if (ItemCaps.mace(s)) {
                if (maceAny < 0) maceAny = i;
                if (density < 0 && level(ench, Enchantments.DENSITY, s) > 0) density = i;
                if (breach < 0 && hasBreach(ench, s)) breach = i;
            } else if (ItemCaps.axe(s)) {
                if (m.axe < 0) m.axe = i;
            } else if (ItemCaps.sword(s)) {
                if (m.sword < 0) m.sword = i;
            } else if (ItemCaps.windCharge(s)) {
                if (m.wind < 0) m.wind = i;
                m.winds += s.getCount();
            } else if (ItemCaps.flightFirework(s)) {
                var fw = s.get(DataComponents.FIREWORKS);
                int flight = fw == null ? 1 : fw.flightDuration();
                if (m.firework < 0) {
                    m.firework = i;
                    m.fireworkFlight = flight;
                }
                if (m.fireworkLow < 0 || flight < m.fireworkLowFlight) {
                    m.fireworkLow = i;
                    m.fireworkLowFlight = flight;
                }
                m.fireworks += s.getCount();
            } else if (ItemCaps.pearl(s)) {
                if (m.pearl < 0) m.pearl = i;
                m.pearls += s.getCount();
            } else if (ItemCaps.glider(s)) {
                if (m.elytraHotbar < 0) m.elytraHotbar = i;
            } else if (chestplate(s)) {
                if (m.chestHotbar < 0 || chestScore(s, ench) > chestScore(inv.getItem(m.chestHotbar), ench)) m.chestHotbar = i;
            }
        }
        // 主锤：有密度的优先，否则第一把；第二把 = 和主锤不同格的破甲锤
        m.mace = density >= 0 ? density : maceAny;
        m.maceBreach = breach >= 0 && breach != m.mace ? breach : -1;
        if (m.mace >= 0) {
            ItemStack s = inv.getItem(m.mace);
            m.windBurst = level(ench, Enchantments.WIND_BURST, s);
            m.density = level(ench, Enchantments.DENSITY, s);
        }
        if (m.maceBreach >= 0) m.breach = level(ench, Enchantments.BREACH, inv.getItem(m.maceBreach));
        else if (m.mace >= 0) m.breach = level(ench, Enchantments.BREACH, inv.getItem(m.mace));
        m.weapons = weapons == null ? java.util.List.of() : java.util.List.copyOf(weapons);
        m.strikes = strikes == null ? java.util.List.of() : java.util.List.copyOf(strikes);
        ItemStack chest = p.getItemBySlot(EquipmentSlot.CHEST);
        m.wearingElytra = ItemCaps.glider(chest);
        ItemStack elytra = m.wearingElytra ? chest : m.elytraHotbar >= 0 ? inv.getItem(m.elytraHotbar) : ItemStack.EMPTY;
        for (int i = 9; i < 36 && elytra.isEmpty(); i++) {
            if (ItemCaps.glider(inv.getItem(i))) {
                elytra = inv.getItem(i);
                m.elytraInv = i;
            }
        }
        m.elytraUsable = !elytra.isEmpty() && LivingEntity.canGlideUsing(elytra, EquipmentSlot.CHEST);
        if (m.elytraUsable && !m.wearingElytra) {
            var protection = ench.getOrThrow(Enchantments.PROTECTION);
            m.glideChange = ArmorProbe.measure(elytra, EquipmentSlot.CHEST, protection)
                    .minus(ArmorProbe.measure(chest, EquipmentSlot.CHEST, protection));
        }
        m.elytraDurability = elytra.isEmpty() || !elytra.isDamageableItem() ? 1 : 1 - (double) elytra.getDamageValue() / elytra.getMaxDamage();
        for(int i=9;i<36;i++){
            ItemStack stack=inv.getItem(i);
            trident(m, p, i, stack, ench);
            if(ItemCaps.flightFirework(stack))m.rocketStock+=stack.getCount();
            if (m.spearInv < 0 && ItemCaps.spear(stack)) m.spearInv = i;
            if(m.maceBreachInv<0 && ItemCaps.mace(stack) && hasBreach(ench, stack))m.maceBreachInv=i;
            if(m.foodInv<0 && ItemCaps.food(stack))m.foodInv=i;
        }
        var offhand=p.getOffhandItem();
        trident(m, p, io.github.noncontextual.playerecho.brain.control.Fetch.OFFHAND, offhand, ench);
        if(ItemCaps.flightFirework(offhand))m.rocketStock+=offhand.getCount();
        m.fed = p.getFoodData().getFoodLevel() > 6;
        m.heldReach = reach(heldAtTickStart)[1];
    }

    private static void trident(MaceView m, ServerPlayer p, int slot, ItemStack stack, Registry<Enchantment> enchantments) {
        if (!ItemCaps.trident(stack)) return;
        if (stack.isDamageableItem() && stack.getDamageValue() >= stack.getMaxDamage() - 1) return;
        float strength = EnchantmentHelper.getTridentSpinAttackStrength(stack, p);
        if (strength > 0) {
            if (strength > m.riptideStrength && (m.riptideSlot < 0 || slot < 9 || m.riptideSlot >= 9)) {
                m.riptideSlot = slot;
                m.riptideStrength = strength;
            }
        } else if (m.throwTridentSlot < 0) {
            m.throwTridentSlot = slot;
            m.tridentReturns = level(enchantments, Enchantments.LOYALTY, stack) > 0;
        }
    }

    /** Observed attached rocket: 1 while visible, 0 after it disappears. Never reveal its random lifetime. */
    public static int fireworkBoost(ServerPlayer p) {
        return attachedFireworks(p)>0?1:0;
    }

    /** Presence does not distinguish two native impulses per tick; callers needing that invariant count the same actual query. */
    public static int attachedFireworks(ServerPlayer p) {
        return p.level().getEntitiesOfClass(FireworkRocketEntity.class,p.getBoundingBox().inflate(3),
                rocket->rocket.isAlive()&&((FireworkRocketEntityAccessor)rocket).fakesoldiers$shooter()==p).size();
    }

    public static boolean hasBreach(Registry<Enchantment> registry, ItemStack stack) {
        return level(registry, Enchantments.BREACH, stack) > 0;
    }

    private static int level(Registry<Enchantment> reg, ResourceKey<Enchantment> key, ItemStack s) {
        return EnchantmentHelper.getItemEnchantmentLevel(reg.getOrThrow(key), s);
    }

    /** 能穿在胸甲槽、不是鞘翅 */
    public static boolean chestplate(ItemStack s) {
        return ItemCaps.equips(s, EquipmentSlot.CHEST) && !ItemCaps.glider(s);
    }

    /** 物品的攻击射程 {min, max}：带 attack_range 组件取它，否则实体交互距离 {0, 3.0} */
    public static double[] reach(ItemStack s) {
        var r = s == null || s.isEmpty() ? null : s.get(DataComponents.ATTACK_RANGE);
        return r == null ? new double[]{0, 3.0} : new double[]{r.minRange(), r.maxRange()};
    }

    /** 眼睛往上第一块有碰撞的方块离眼睛多远（封顶 30） */
    private static double headroom(ServerLevel w, ServerPlayer p) {
        Vec3 eye = p.getEyePosition();
        BlockHitResult hit = io.github.noncontextual.playerecho.brain.mt.MtWorld.raycast(w, new ClipContext(eye, eye.add(0, HEADROOM_SCAN, 0), ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE, p));
        return hit.getType() == HitResult.Type.MISS ? HEADROOM_SCAN : hit.getLocation().y - eye.y;
    }

    /**
     * 脚下那一列往下 64 格第一个有碰撞的面或水面；射线够不着时空中（不在滑翔）的身体按落点推演（design/fall_rescue.md §1：64 格视界外原来是 NaN，
     * 130 格的坠落被当成"没有地面"），落向虚空仍为 NaN
     */
    private double ground(ServerLevel w, ServerPlayer p) {
        double y = groundBelow(w, p, p.position());
        if (!Double.isNaN(y) || landing == null) return y;
        var f = landing.of(p);
        return f == null || f.isVoid() ? Double.NaN : f.at().y();
    }

    /** from 往下 DROP_SCAN 格内第一个碰撞面 / 液面的高度；没有或在世界底部（含 GameTest 的等价虚空）以下为 NaN */
    public static double groundBelow(ServerLevel w, ServerPlayer p, Vec3 from) {
        BlockHitResult hit = io.github.noncontextual.playerecho.brain.mt.MtWorld.raycast(w, new ClipContext(from.add(0, 0.01, 0), from.add(0, -DROP_SCAN, 0), ClipContext.Block.COLLIDER,
                ClipContext.Fluid.ANY, p));
        // 世界底部以下的面当没有（AC-END-1：GameTest 的等价虚空；正式服底部以下本来就没有方块）
        return hit.getType() == HitResult.Type.MISS || hit.getLocation().y < VoidZones.bottom(w, from.x, from.z) ? Double.NaN : hit.getLocation().y;
    }

    /** 胸甲综合强度分（护甲点 > 韧性 > 保护附魔 > 剩余耐久），防止下界合金胸甲被后捡到的钻石胸甲盖掉 */
    private static double chestScore(ItemStack s, net.minecraft.core.Registry<net.minecraft.world.item.enchantment.Enchantment> ench) {
        if (s == null || s.isEmpty()) return -1;
        var armor = ArmorProbe.measure(s, EquipmentSlot.CHEST, ench.getOrThrow(Enchantments.PROTECTION));
        int rem = s.isDamageableItem() ? s.getMaxDamage() - s.getDamageValue() : Integer.MAX_VALUE;
        double durFrac = s.isDamageableItem() ? (double) rem / Math.max(1, s.getMaxDamage()) : 1.0;
        // 濒碎惩罚（剩余 < 15 点或 < 5%）：避免选只剩 1 点耐久的下界合金胸甲压过满耐久钻石胸甲
        double fragilePenalty = (s.isDamageableItem() && (rem < 15 || durFrac < 0.05)) ? 120.0 : 0.0;
        return armor.points() * 100.0 + armor.toughness() * 25.0 + armor.protection() * 10.0 + durFrac - fragilePenalty;
    }
}
