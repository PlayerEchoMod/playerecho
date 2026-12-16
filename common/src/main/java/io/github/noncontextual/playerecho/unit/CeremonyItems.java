package io.github.noncontextual.playerecho.unit;

import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import io.github.noncontextual.playerecho.brain.control.HotbarLayout;
import io.github.noncontextual.playerecho.brain.core.Ceremony;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.mech.ItemCaps;

/**
 * 仪式 v2 的宿主事实（ceremony_v2 实现 1、3、4）：按物品能力认手上类别（口径 = HotbarLayout.Cat / SnapshotBuilder.kind，弓 / 旗帜 / 号角 / 隐身喷溅药 另认），
 * 填 Snapshot.CeremonyView（stance_v3 §4 仪态）。编队全默认、没有行动时只清空，不扫背包
 */
public final class CeremonyItems {
    private CeremonyItems() {}

    private static final EquipmentSlot[] ARMOR = {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};

    /** 这件东西算不算这一类（DEFAULT / EMPTY 不是类别，恒 false） */
    static boolean matches(Ceremony.Hold h, ItemStack s) {
        if (s.isEmpty()) return false;
        HotbarLayout.Cat cat = ItemCaps.category(s);
        return switch (h) {
            case DEFAULT, EMPTY -> false;
            case SWORD -> cat == HotbarLayout.Cat.SWORD;
            case AXE -> cat == HotbarLayout.Cat.AXE;
            case MACE -> cat == HotbarLayout.Cat.MACE;
            case SPEAR -> cat == HotbarLayout.Cat.SPEAR;
            case BOW -> s.is(Items.BOW);
            case CROSSBOW -> cat == HotbarLayout.Cat.CROSSBOW;
            case SHIELD -> cat == HotbarLayout.Cat.SHIELD;
            case TOTEM -> cat == HotbarLayout.Cat.TOTEM;
            case POTION -> s.has(DataComponents.POTION_CONTENTS);
            case INVISIBILITY -> invisibilitySplash(s);
            case FOOD -> cat == HotbarLayout.Cat.FOOD;
            case APPLE -> cat == HotbarLayout.Cat.APPLE;
            case BANNER -> s.is(ItemTags.BANNERS);
            case BLOCKS -> cat == HotbarLayout.Cat.BLOCKS;
            case HORN -> s.is(Items.GOAT_HORN);
            case PEARL -> cat == HotbarLayout.Cat.PEARL;
            case WIND -> cat == HotbarLayout.Cat.WIND;
            case FIREWORK -> cat == HotbarLayout.Cat.FIREWORK;
            case TOOL -> cat == HotbarLayout.Cat.TOOL;
        };
    }

    /** 隐身喷溅药水（普通 / 延长版） */
    static boolean invisibilitySplash(ItemStack s) {
        var c = s.get(DataComponents.POTION_CONTENTS);
        return s.is(Items.SPLASH_POTION) && c != null
                && (c.is(net.minecraft.world.item.alchemy.Potions.INVISIBILITY) || c.is(net.minecraft.world.item.alchemy.Potions.LONG_INVISIBILITY));
    }

    /** 背包 36 格 + 副手里有没有隐身喷溅药（喷隐身分团时定谁能扔） */
    public static boolean hasInvisibilitySplash(ServerPlayer p) {
        var inv = p.getInventory();
        for (int i = 0; i < 36; i++) if (invisibilitySplash(inv.getItem(i))) return true;
        return invisibilitySplash(p.getOffhandItem());
    }

    /**
     * k = 本兵编队的按键 / 朝向（不为 null）；forced = 待做的即时指令（null = 没有，有时主手按它摆：喷隐身 = 主手隐身喷溅药，团里不扔的不摆）；
     * equip = 有效的仪态（隐身投送那一层时 stealth = true）；leader = 本兵此刻跟的首领（朝向用，可为 null）
     */
    static void fill(Snapshot.CeremonyView v, ServerPlayer p, Ceremony k, UnitOrders.ForcedOrder forced, Ceremony.Equip equip, boolean stealth, boolean wear,
                     net.minecraft.world.entity.player.Player leader) {
        v.reset();
        v.settings = k;
        v.armorOff = equip.armorOff();
        v.main = equip.main();
        v.off = equip.off();
        v.stealth = stealth;
        v.wearArmour = wear && !equip.armorOff();
        if (forced != null) {
            v.forced = forced.kind();
            v.forcedId = forced.id();
            v.forcedRole = forced.role();
        }
        if (k.isDefault() && forced == null && equip.equals(Ceremony.Equip.DEFAULT) && !v.wearArmour) return;
        if (leader != null && leader.isAlive() && WorldScope.same(leader, p)) {
            v.leaderHere = true;
            var e = leader.getEyePosition();
            v.leaderEye = new io.github.noncontextual.playerecho.brain.core.Vec3(e.x, e.y, e.z);
            v.leaderYaw = leader.getYRot();
        }
        if (k.facing() == Ceremony.Facing.PLAYER && k.facePlayer() != null) {
            ServerPlayer t = null;
            try {
                t = p.level().getServer().getPlayerList().getPlayer(java.util.UUID.fromString(k.facePlayer()));
            } catch (IllegalArgumentException bad) {
                io.github.noncontextual.playerecho.brain.core.ModLog.dataFailure("leaderOrders.posture.facePlayer", bad);
            }
            if (t != null && t.isAlive() && WorldScope.same(t, p)) {
                v.playerHere = true;
                var e = t.getEyePosition();
                v.playerEye = new io.github.noncontextual.playerecho.brain.core.Vec3(e.x, e.y, e.z);
            }
        }
        var inv = p.getInventory();
        ItemStack main = p.getMainHandItem(), off = p.getOffhandItem();
        boolean throwing = forced != null && forced.role() != io.github.noncontextual.playerecho.brain.core.SplashClusters.Role.SKIP;
        Ceremony.Hold mh = throwing ? Ceremony.Hold.INVISIBILITY : equip.main(), oh = equip.off();
        v.mainEmpty = main.isEmpty();
        v.mainMatch = matches(mh, main);
        v.mainInOff = matches(mh, off);
        v.offEmpty = off.isEmpty();
        v.offMatch = matches(oh, off);
        v.shieldMain = ItemCaps.shield(main);
        v.shieldOff = ItemCaps.shield(off);
        int selected = inv.getSelectedSlot();
        for (int i = 0; i < 36; i++) {
            ItemStack s = inv.getItem(i);
            if (s.isEmpty()) {
                if (i < 9 && v.emptyHotbar < 0) v.emptyHotbar = i;
                if (i >= 9 && v.emptyPack < 0) v.emptyPack = i;
                if (i < 9 && equip.main() == Ceremony.Hold.EMPTY) v.pinMask |= 1 << i;
                continue;
            }
            if (i != selected && matches(mh, s)) {
                if (i < 9 && v.mainHotbar < 0) v.mainHotbar = i;
                if (i >= 9 && v.mainPack < 0) v.mainPack = i;
            }
            if (i < 9 && matches(equip.main(), s)) v.pinMask |= 1 << i;
            var eq = s.get(DataComponents.EQUIPPABLE);
            if (eq == null) continue;
            for (int a = 0; a < 4; a++)
                if (v.armorFrom[a] < 0 && eq.slot() == ARMOR[a] && !(a == 1 && ItemCaps.glider(s))) v.armorFrom[a] = i;
        }
        // 副手要的那一类不拿主手要用的那件（主副手要同一件、只有一件时主手优先，stance_v3 §4）
        int claimed = !mh.item() ? -1 : v.mainMatch ? selected : v.mainHotbar >= 0 ? v.mainHotbar : v.mainPack;
        if (oh.item()) for (int i = 0; i < 36; i++)
            if (i != claimed && matches(oh, inv.getItem(i))) {
                v.offFrom = i;
                break;
            }
        for (int a = 0; a < 4; a++) v.armorWorn[a] = !p.getItemBySlot(ARMOR[a]).isEmpty();
    }
}
