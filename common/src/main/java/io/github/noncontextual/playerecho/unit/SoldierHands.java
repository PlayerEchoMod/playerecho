package io.github.noncontextual.playerecho.unit;

import io.github.noncontextual.playerecho.brain.control.CrossbowAmmo;
import io.github.noncontextual.playerecho.brain.core.MeleeArm;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.mech.ItemCaps;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.perception.ItemFacts;
import io.github.noncontextual.playerecho.brain.skill.melee.Arms;
import io.github.noncontextual.playerecho.brain.skill.reflex.OffhandHome;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.input.Hands;
import io.github.noncontextual.playerecho.input.HostFetch;
import io.github.noncontextual.playerecho.input.InputSession;
import io.github.noncontextual.playerecho.move.Survival;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.ItemStack;

/** 兵的武器与举盾按键（原 BotUnit 静态段）：选格经 Hands，其余经 BotInput.propose* 提议 */
public final class SoldierHands {
    private SoldierHands() {}

    /** 近战主武器在快捷栏哪一格（Arms，EquipmentNormalizer 的 StyleWeapon 与出生手持同一条规则）；没有为 −1。还没有快照（出生）时现读快捷栏 */
    static int weaponSlot(Snapshot snap, ServerPlayer p, HabitView habit) {
        if (snap != null) {
            var main = Arms.main(snap, habit);
            return main == null ? -1 : main.slot();
        }
        var hotbar = new MeleeArm[9];
        for (int h = 0; h < 9; h++) hotbar[h] = ItemFacts.arm(p.getInventory().getItem(h), h);
        return Arms.slot(hotbar, habit);
    }

    private static Snapshot seen(BotUnit unit) {
        return unit.shadow == null ? null : unit.shadow.snap;
    }

    record FightWeapon(int slot, net.minecraft.world.item.Item[] items) {
        Integer resolve(ServerPlayer p) {
            for (int i = 0; i < items.length; i++) {
                if (items[i] != p.getInventory().getItem(i).getItem()) return null;
            }
            return slot;
        }
    }

    static FightWeapon draftFightWeapon(Snapshot snap, ServerPlayer p, HabitView habit) {
        int slot = weaponSlot(snap, p, habit);
        var items = new net.minecraft.world.item.Item[9];
        for (int i = 0; i < items.length; i++) items[i] = p.getInventory().getItem(i).getItem();
        return new FightWeapon(slot, items);
    }

    static void holdWeapon(BotUnit unit, ServerPlayer p) {
        holdWeapon(unit, p, null);
    }

    static void holdWeapon(BotUnit unit, ServerPlayer p, Integer weapon) {
        long start = io.github.noncontextual.playerecho.brain.core.Prof.t0();
        int slot = weapon == null ? weaponSlot(seen(unit), p, unit.habits.profile()) : weapon;
        if (pressWeapon(p.getInventory().getSelectedSlot(), BotInput.of(p).select, slot)) Hands.hold(p, "soldier", slot);
        io.github.noncontextual.playerecho.brain.core.Prof.lap("fight:weapon", start);
    }

    /**
     * 武器已在手上（本 tick 也没别人选了别的格）就不再按数字键（11-07 回归修复 C1）：每 tick 空按一次会让打法在 MAIN 档占住 HOTBAR，
     * 换副手序列（EquipmentNormalizer，BASELINE：选格 → 下一 tick F）一直被拒。改前旧换副手段在选格那 tick 置 slotLock 挡掉旧近战段的这次空按（S2a 删 A32 时漏列）
     */
    public static boolean pressWeapon(int selected, int pending, int slot) {
        return slot >= 0 && pending != slot && !(pending < 0 && selected == slot);
    }

    /**
     * 不在远程分支时还按着右键在用的东西（拉到一半的弩：目标丢了 / 换近战时 crossbow() 不再被调用，没人松手）就松开，
     * 免得一直 ×0.2 慢走、不能疾跑。盾由举盾逻辑管，吃东西由 sustain 管（走不到这里）。拉满的弩松手 = 装填好，照原版。
     */
    static void releaseStray(ServerPlayer p) {
        ItemStack using = p.getUseItem();
        if (!p.isUsingItem() || ItemCaps.shield(using) || using.has(DataComponents.CONSUMABLE)) return;
        if (InputSession.debug) ModLog.LOG.info("[posture] {} releases {}", p.getName().getString(), using.getItem());
        BotInput.proposeStopUse(p, "soldier");
    }

    static boolean hasAmmo(ServerPlayer p) {
        return armedCrossbowSlot(p) >= 0;
    }

    static int rocketSlot(Snapshot.InventoryView inv, boolean charged, boolean loading, boolean prepare) {
        return charged || loading || !prepare ? -1 : inv.where(ItemIds.STAR_ROCKET).slot();
    }

    static int crossbowTicks(ServerPlayer p, Snapshot perfect, Soldier soldier) {
        int slot = armedCrossbowSlot(p);
        if (slot < 0) return Integer.MAX_VALUE;
        ItemStack bow = p.getInventory().getItem(slot);
        int fetch = slot < 9 ? 0 : HostFetch.fetchTicks(p);
        boolean charged = CrossbowItem.isCharged(bow);
        int used = p.isUsingItem() && p.getUseItem() == bow ? p.getTicksUsingItem() : 0;
        if (perfect != null) {
            boolean loading = p.isUsingItem() && p.getUseItem() == bow;
            int source = rocketSlot(perfect.inv, charged, loading, !charged && !loading && soldier.u.rangedWork.canPrepareRockets(p));
            var ammo = charged ? RangedWork.loaded(bow) : source >= 0 ? p.getInventory().getItem(source) : p.getProjectile(bow);
            if (ammo.isEmpty()) return Integer.MAX_VALUE;
            var host = perfect.host;
            host.crossbow = soldier.builder.arrow(slot, ammo);
            boolean rocket = ammo.is(net.minecraft.world.item.Items.FIREWORK_ROCKET);
            var stars = ammo.get(DataComponents.FIREWORKS);
            host.bolt = charged && slot < 9 ? perfect.inv.bolts[slot] : new Snapshot.Bolt(slot, rocket,
                    rocket && ItemCaps.combatFirework(ammo) ? stars.flightDuration() : -1, host.crossbow);
            int select = p.getInventory().getSelectedSlot() == slot ? 0 : 1;
            int swap = source < 0 ? 0 : HostFetch.fetchTicks(p);
            int load = charged ? 0 : Math.max(0, host.crossbow.charge() - used) + 1;
            return Math.max(fetch + swap + select, perfect.self.cooldownTicks(ItemIds.CROSSBOW)) + load + 1;
        }
        if (charged) return fetch;
        // 拉满也要松手才算装填完成。
        return fetch + Math.max(1, CrossbowItem.getChargeDuration(bow, p) - used);
    }

    static int crossbowSlot(ServerPlayer p) {
        int selected = p.getInventory().getSelectedSlot();
        ItemStack main = p.getMainHandItem();
        boolean held = ItemCaps.crossbow(main);
        if (held && (CrossbowItem.isCharged(main) || p.isUsingItem() && p.getUseItem() == main)) return selected;
        int first = held ? selected : -1;
        for (int i = 0; i < 9; i++) {
            ItemStack stack = p.getInventory().getItem(i);
            if (!ItemCaps.crossbow(stack)) continue;
            if (CrossbowItem.isCharged(stack)) return i;
            if (first < 0) first = i;
        }
        return first;
    }

    private static int armedCrossbowSlot(ServerPlayer p) {
        int slot = crossbowSlot(p);
        if (slot < 0) slot = ItemCaps.crossbow(p.getOffhandItem()) ? Snapshot.Where.OFFHAND.slot() : Survival.packSlot(p, ItemCaps::crossbow);
        if (slot < 0) return -1;
        ItemStack bow = p.getInventory().getItem(slot);
        return CrossbowItem.isCharged(bow) || !p.getProjectile(bow).isEmpty() || hasRockets(p) ? slot : -1;
    }

    static boolean hasRockets(ServerPlayer p) {
        return ItemCaps.combatFirework(p.getOffhandItem()) || BotInput.hotbar(p, ItemCaps::combatFirework) >= 0 || Survival.packSlot(p, ItemCaps::combatFirework) >= 0;
    }

    static boolean slowFallArrow(ItemStack s) {
        if (!s.is(net.minecraft.world.item.Items.TIPPED_ARROW)) return false;
        var pc = s.get(DataComponents.POTION_CONTENTS);
        if (pc == null) return false;
        for (var arrowEffect : pc.getAllEffects()) if (arrowEffect.getEffect().equals(net.minecraft.world.effect.MobEffects.SLOW_FALLING)) return true;
        return false;
    }

    /** 弩里装的是缓降箭 */
    static boolean boltIsSlowFall(ItemStack bow) {
        var c = bow.get(DataComponents.CHARGED_PROJECTILES);
        if (c == null) return false;
        for (ItemStack s : c.getItems()) if (slowFallArrow(s)) return true;
        return false;
    }

    /** 原版弩认的弹药种类（ProjectileWeaponItem.ARROW_OR_FIREWORK：#arrows 与任何烟花） */
    static CrossbowAmmo.Ammo ammo(ItemStack s) {
        if (slowFallArrow(s)) return CrossbowAmmo.Ammo.SLOW_FALL;
        if (s.is(net.minecraft.tags.ItemTags.ARROWS)) return CrossbowAmmo.Ammo.ARROW;
        return s.is(net.minecraft.world.item.Items.FIREWORK_ROCKET) ? CrossbowAmmo.Ammo.ROCKET : CrossbowAmmo.Ammo.NONE;
    }

    /**
     * 缓降箭上弦前的准备：MOVE = 开背包把缓降箭换到第一支（射完不换回）；HANDS 且副手没有图腾 / 盾可换（OffhandHome.reachable）=
     * 自己按 F 把副手的弹药换到快捷栏（CrossbowAmmo.clearTo），不干等 EquipmentNormalizer
     */
    static void prepareSlowFall(ServerPlayer p, CrossbowAmmo.Plan plan, int bow, Snapshot snap, HabitView habit) {
        if (plan.load() == CrossbowAmmo.Load.MOVE) HostFetch.of(p).swap(plan.from(), plan.to(), "slowFallArrow", p.level().getServer().getTickCount());
        if (plan.load() != CrossbowAmmo.Load.HANDS || snap == null || OffhandHome.reachable(snap, habit)) return;
        CrossbowAmmo.Ammo[] slots = new CrossbowAmmo.Ammo[9];
        boolean[] empty = new boolean[9];
        for (int h = 0; h < 9; h++) {
            slots[h] = ammo(p.getInventory().getItem(h));
            empty[h] = p.getInventory().getItem(h).isEmpty();
        }
        int to = CrossbowAmmo.clearTo(slots, empty, bow);
        if (to >= 0) Hands.swapOffhandToHand(p, "soldier", to);
    }

    /** 缓降箭上弦的打算（CrossbowAmmo.slowFall）：上弦时主手是快捷栏第 bow 格的弩 */
    static CrossbowAmmo.Plan slowFallLoad(ServerPlayer p, int bow) {
        CrossbowAmmo.Ammo[] slots = new CrossbowAmmo.Ammo[36];
        for (int i = 0; i < 36; i++) slots[i] = ammo(p.getInventory().getItem(i));
        return CrossbowAmmo.slowFall(slots, ammo(p.getOffhandItem()), bow);
    }

    /**
     * 按住右键举副手盾（调用方已选剑格，主手右键没反应，右键落到副手）。原版是"一直按着才一直举"：只在按下那一次发
     * interactItem，之后靠输入层每 tick 检查"右键还按着"——这里每 tick 都要调，已经在举就保持按住（只按一次下一 tick
     * 就会被当成松手发 RELEASE_USE_ITEM，盾一闪一闪等于没举，10-27 4q）
     */
    static void raiseShield(ServerPlayer p) {
        ItemStack off = p.getOffhandItem();
        if (!ItemCaps.shield(off) || p.getCooldowns().isOnCooldown(off)) return;
        if (p.isUsingItem()) {
            if (ItemCaps.shield(p.getUseItem())) BotInput.proposeHoldUse(p, "soldier");
            return;
        }
        BotInput.proposeUse(p, "soldier");
    }

    static void lowerShield(ServerPlayer p) {
        if (p.isUsingItem() && ItemCaps.shield(p.getUseItem())) BotInput.proposeStopUse(p, "soldier");
    }

    /** 雨天/涉水且具备副手激流偏好（Wraith 三叉戟重锤、Jaden_MAN 的打法写 offhand.riptide）并同时携带重锤与激流三叉戟时，副手常驻激流三叉戟 */
    static boolean wantsOffhandRiptide(ServerPlayer p, io.github.noncontextual.playerecho.brain.data.HabitView habits) {
        if (!p.isInWaterOrRain()) return false;
        boolean pref = habits.required("offhand.riptide") > 0;
        if (!pref || BotInput.hotbar(p, ItemCaps::mace) < 0) return false;
        return ItemCaps.riptideTrident(p.getOffhandItem())
                || BotInput.hotbar(p, ItemCaps::riptideTrident) >= 0
                || io.github.noncontextual.playerecho.move.Survival.packSlot(p, ItemCaps::riptideTrident) >= 0;
    }
}
