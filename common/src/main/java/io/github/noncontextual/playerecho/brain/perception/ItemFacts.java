package io.github.noncontextual.playerecho.brain.perception;

import io.github.noncontextual.playerecho.brain.mech.ItemCaps;
import io.github.noncontextual.playerecho.brain.mt.MtWorld;
import io.github.noncontextual.playerecho.brain.core.MtGuard;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.MeleeArm;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import java.util.Map;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** 物品栏读数：数量、类别、伤害、附魔、经验修补 */
public final class ItemFacts {
    private ItemFacts() {}

    /** 一格命中的选择器（物品 id、#武器类、#splashInvisibility、喷溅药）：快捷栏、背包主区、副手同一口径（where 三处查的是同一套名字） */
    static void selectors(Map<String, Integer> into, SnapshotBuilder.SlotMemo m, int slot) {
        into.putIfAbsent(m.id, slot);
        if (m.cls != null) into.putIfAbsent("#" + m.cls, slot);
        if (m.invis) into.putIfAbsent(ItemIds.SPLASH_INVIS, slot);
        if (m.bottle != null) into.putIfAbsent(m.bottle.selector(), slot);
        if ("FLIGHT_FIREWORK".equals(m.kind)) into.putIfAbsent(ItemIds.FLIGHT_ROCKET, slot);
        if ("GLIDER".equals(m.kind)) into.putIfAbsent(ItemIds.GLIDER, slot);
        if (m.flameBow) into.putIfAbsent(ItemIds.FLAME_BOW, slot);
        if (m.cartCrossbow) into.putIfAbsent(ItemIds.CART_CROSSBOW, slot);
        if (m.loadedCartCrossbow) into.putIfAbsent(ItemIds.LOADED_CART_CROSSBOW, slot);
        if (m.slowFallArrow) into.putIfAbsent(ItemIds.SLOWFALL_ARROW, slot);
        if (m.blastRocket) into.putIfAbsent(ItemIds.BLAST_ROCKET, slot);
        if (m.blastRocket && !ItemIds.CROSSBOW.equals(m.id)) into.putIfAbsent(ItemIds.STAR_ROCKET, slot);
    }

    /** 掉落物可见距离（格）与每 tick 最多报几个（S3-2 D6；"真人看得见"：视线 + 距离，AI 助手定） */
    static final double ITEM_SIGHT = 16;
    static final int ITEM_MAX = 16;
    /** 掉落物重扫周期（tick）：真人不逐帧盘点地上的东西；50 兵 × 16 条射线逐 tick 是性能风险（S3-2 自报） */
    static final int ITEM_EVERY = 10;
    /** 看得见的掉落物（S3-2 D6）：眼睛到物品碰撞箱中心按方块碰撞形状有视线、距离 ≤ ITEM_SIGHT；有目标时不扫 */
    static void items(Snapshot s, ServerPlayer p, boolean look) {
        s.items.clear();
        if (!look || !(p.level() instanceof net.minecraft.server.level.ServerLevel w)) return;
        net.minecraft.world.phys.Vec3 eye = p.getEyePosition();
        var seen = new java.util.ArrayList<>(w.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class, p.getBoundingBox().inflate(ITEM_SIGHT),
                it -> it.isAlive() && !it.getItem().isEmpty()));
        // SA1210 §2：地上东西多时报最近的 ITEM_MAX 个（原来按实体表顺序，远处的先占满名额）
        if (seen.size() > ITEM_MAX) seen.sort(java.util.Comparator.comparingDouble(e -> e.distanceToSqr(eye)));
        for (net.minecraft.world.entity.item.ItemEntity e : seen) {
            net.minecraft.world.phys.Vec3 at = e.getBoundingBox().getCenter();
            if (at.distanceToSqr(eye) > ITEM_SIGHT * ITEM_SIGHT) continue;
            var hit = MtWorld.raycast(w, new net.minecraft.world.level.ClipContext(eye, at, net.minecraft.world.level.ClipContext.Block.COLLIDER,
                    net.minecraft.world.level.ClipContext.Fluid.NONE, p));
            if (hit.getType() != net.minecraft.world.phys.HitResult.Type.MISS) continue;
            ItemStack st = e.getItem();
            Snapshot.ItemView v = new Snapshot.ItemView();
            v.id = e.getId();
            v.pos = SnapshotBuilder.vec(e.position());
            v.kind = kind(st);
            v.item = id(st);
            v.count = st.getCount();
            v.room = room(p, st);
            v.stackRoom = stackRoom(p, st);
            v.pickupDelay = e.hasPickUpDelay();
            if ("BOX".equals(v.kind)) v.contents = contents(st);
            s.items.add(v);
            if (s.items.size() >= ITEM_MAX) break;
        }
    }

    /** SA1210 §4：潜影盒物品里装着的种类（kind 口径） */
    static java.util.Set<String> contents(ItemStack box) {
        var c = box.get(DataComponents.CONTAINER);
        if (c == null) return java.util.Set.of();
        java.util.Set<String> out = new java.util.HashSet<>();
        c.nonEmptyStream().forEach(st -> { String k = kind(st); if (k != null) out.add(k); });
        return java.util.Set.copyOf(out);
    }

    /** 这一组此刻能塞进背包多少个：空格（36 格）每格一整组、同物品同组件的未满格（含副手）补满（原版 PlayerInventory.insertStack 的去处） */
    static int room(ServerPlayer p, ItemStack st) {
        int room = 0;
        for (int i = 0; i < 36; i++) {
            ItemStack t = p.getInventory().getItem(i);
            if (t.isEmpty()) room += st.getMaxStackSize();
            else if (t.isStackable() && ItemStack.isSameItemSameComponents(t, st)) room += Math.max(0, t.getMaxStackSize() - t.getCount());
        }
        ItemStack off = p.getOffhandItem();
        if (!off.isEmpty() && off.isStackable() && ItemStack.isSameItemSameComponents(off, st)) room += Math.max(0, off.getMaxStackSize() - off.getCount());
        return room;
    }

    /** 不占新格能塞进多少个：同物品同组件的未满格（36 格 + 副手） */
    static int stackRoom(ServerPlayer p, ItemStack st) {
        if (!st.isStackable()) return 0;
        int room = 0;
        for (int i = 0; i < 36; i++) {
            ItemStack t = p.getInventory().getItem(i);
            if (!t.isEmpty() && ItemStack.isSameItemSameComponents(t, st)) room += Math.max(0, t.getMaxStackSize() - t.getCount());
        }
        ItemStack off = p.getOffhandItem();
        if (!off.isEmpty() && ItemStack.isSameItemSameComponents(off, st)) room += Math.max(0, off.getMaxStackSize() - off.getCount());
        return room;
    }

    /**
     * 身上能放的方块数，即 route/ItemCounts.n(BLOCK) 给手里只有实体、没有快照的调用处（寻路的块数预算、指挥、搭路）：
     * 背包 36 格 + 副手里种类为 BLOCKS（{@link #kind}）的总数，与快照 inv.kindCount("BLOCKS") 同一判定（11-20 AI 助手裁决：含副手）
     */
    public static int blockCount(ServerPlayer p) {
        int n = blocks(p.getOffhandItem());
        for (int i = 0; i < 36; i++) n += blocks(p.getInventory().getItem(i));
        return n;
    }

    static final class BlockMemo {
        final ItemStack[] stacks = new ItemStack[16];
        final boolean[] blocks = new boolean[stacks.length];

        boolean matches(ItemStack stack) {
            int i = BuiltInRegistries.ITEM.getId(stack.getItem()) & (stacks.length - 1);
            if (stacks[i] == null || !ItemStack.isSameItemSameComponents(stack, stacks[i])) {
                stacks[i] = stack.copy();
                blocks[i] = "BLOCKS".equals(ItemCaps.kind(stack));
            }
            return blocks[i];
        }
    }

    static final ThreadLocal<BlockMemo> BLOCK_MEMO = ThreadLocal.withInitial(BlockMemo::new);
    /** 这一格算几块方块：种类为 BLOCKS 的整组数量（先查 ItemCaps.block，不是方块的不走 kind 的信物查询） */
    public static int blocks(ItemStack s) {
        return !s.isEmpty() && ItemCaps.block(s) && !ItemCaps.token(s) && BLOCK_MEMO.get().matches(s) ? s.getCount() : 0;
    }

    /** design/item_categories.md §3.1 */
    public static String kind(ItemStack s) {
        return s.isEmpty() || ItemCaps.token(s) ? null : ItemCaps.kind(s);
    }

    /** 看得见的手持物类别；快照里只放类别 */
    /** 类别选择器（#sword、#axe … #block）用的类别：武器类别，否则能搭的整块方块（ItemCaps.block）= block；手上武器、对手武器仍只看 weaponClass */
    public static String itemClass(ItemStack s) {
        String w = ItemCaps.weaponClass(s);
        return w != null ? w : !s.isEmpty() && ItemCaps.block(s) ? "block" : null;
    }

    /** 统一进攻效用：单次近战武器伤害（基础属性 + 锋利，只读自己物品组件，C2/C21） */
    static float meleeDamage(ItemStack st, double base) {
        if (Double.isNaN(base)) return 0f;
        int sharp = SnapshotBuilder.enchantLevel(st, net.minecraft.world.item.enchantment.Enchantments.SHARPNESS);
        return (float) Math.max(1.0, base + ItemCaps.sharpness(sharp));
    }

    /** 左键能打人的那件（穿刺、蓄力冲刺的另有自己的招）；不是为 null */
    static MeleeArm arm(ItemStack st, int slot, String id, String cls, double damage, double cooldown) {
        return damage <= 0 || ItemCaps.reachWeapon(st) ? null : new MeleeArm(slot, cls, id, damage, cooldown,
                SnapshotBuilder.enchantLevel(st, net.minecraft.world.item.enchantment.Enchantments.BREACH), ItemCaps.disableTicks(st));
    }

    /** 没有快照时现读一格 */
    public static MeleeArm arm(ItemStack st, int slot) {
        return arm(st, slot, id(st), ItemCaps.weaponClass(st), meleeDamage(st, ItemCaps.meleeBase(st)), ItemCaps.meleePeriod(st));
    }

    /** 统一进攻效用：满弓平均箭伤（含力量附魔与原版满拉暴击期望，只读自己物品组件） */
    static float bowFullDrawDamage(ItemStack st) {
        if (st == null || st.isEmpty()) return 0f;
        int power = SnapshotBuilder.enchantLevel(st, net.minecraft.world.item.enchantment.Enchantments.POWER);
        double base = 2.0 + (power > 0 ? 0.5 * power + 0.5 : 0.0);
        double arrow = base * 3.0;
        double critAvg = (arrow * 0.5 + 1.0) * 0.5;
        return (float) (arrow + critAvg);
    }

    /**
     * 快照里的物品 id：按能力归一（0.7.2）——带死亡保护组件的都报成不死图腾、带格挡组件的都报成盾，
     * 技能（TotemSwap、ShieldReact、Sustain）照旧按 id 认，改过的 kit 换了物品也认得
     */
    public static final String TOKEN = "playerecho:token";
    public static String id(ItemStack s) {
        if (s.isEmpty()) return null;
        // 有效信物在兵背包里不是任何技能的物品（不换进副手、不当盾举、不被丢弃 / 挪格腾位，army_model_addendum_1115 B1、B2）
        if (ItemCaps.token(s)) return TOKEN;
        if (ItemCaps.totem(s)) return ItemIds.TOTEM;
        if (ItemCaps.shield(s)) return ItemIds.SHIELD;
        return id(s.getItem());
    }

    public static String id(Item item) {
        String published = SnapshotBuilder.IDS.get(item);
        if (published != null) return published;
        MtGuard.check("ItemFacts.id");
        return SnapshotBuilder.IDS.computeIfAbsent(item, i -> BuiltInRegistries.ITEM.getKey(i).toString());
    }

    static final EquipmentSlot[] MEND_SLOTS = {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET, EquipmentSlot.OFFHAND};

    static void mend(Snapshot.MendView m, ServerPlayer p, int uses) {
        m.pickupDelay = p.takeXpDelay;
        m.otherReceiver = false;
        for (int i = 0; i < MEND_SLOTS.length; i++) {
            ItemStack st = p.getItemBySlot(MEND_SLOTS[i]);
            int max = !st.isEmpty() && st.isDamageableItem() ? st.getMaxDamage() : 0;
            boolean repair = max > 0 && net.minecraft.world.item.enchantment.EnchantmentHelper.has(st,
                    net.minecraft.world.item.enchantment.EnchantmentEffectComponents.REPAIR_WITH_XP);
            if (repair && i == Snapshot.MendView.OFFHAND) {
                var equip = st.get(DataComponents.EQUIPPABLE);
                repair = equip != null && equip.slot().getType() == EquipmentSlot.Type.HUMANOID_ARMOR;
                m.otherReceiver = !repair && st.isDamaged();
            }
            m.armor[i] = max > 0 ? 1f - (float) st.getDamageValue() / max : 1f;
            m.mending[i] = repair;
            m.maximum[i] = max;
            // MEND1228
            m.stack[i] = repair ? 31 * id(st.getItem()).hashCode() + max : 0;
        }
        int n = 0, inv = -1;
        for (int i = 0; i < 36; i++) {
            ItemStack st = p.getInventory().getItem(i);
            if (!st.is(Items.EXPERIENCE_BOTTLE)) continue;
            n += st.getCount();
            if (inv < 0 && i >= 9) inv = i;
        }
        if (p.getOffhandItem().is(Items.EXPERIENCE_BOTTLE)) n += p.getOffhandItem().getCount();
        m.bottles = n;
        m.bottleInv = inv;
        m.uses = uses;
    }
}
