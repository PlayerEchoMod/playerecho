package io.github.noncontextual.playerecho.brain.skill.reflex;

import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.skill.style.CrossbowStyle;
import io.github.noncontextual.playerecho.brain.skill.style.StyleDecl;

/**
 * 副手平时放什么的唯一规则（docs/SKILLS.md §5.6，按能力认）：首领图腾 → 弩的星烟花（宿主要副手空出弹药时不放）→ 雨天激流戟 → 习惯 offhand.default 的盾 / 图腾。
 * 缓降箭不进副手：从背包装（宿主 slowFallShot 把它换到原版扫描的第一格）。
 * 只读快照与习惯。item 是快照选择器；fallback = 想要的那件身上没有、副手空着，先垫图腾再垫盾。
 */
public final class OffhandHome {
    public record Pick(String item, boolean fallback) {}

    private OffhandHome() {}

    public static Pick of(Snapshot s, HabitView h) {
        String home = wanted(s, h);
        Snapshot.InventoryView inv = s.inv;
        if (inv.offhand != null || inv.has(home)) return new Pick(home, false);
        return new Pick(inv.has(ItemIds.TOTEM) || !inv.has(ItemIds.SHIELD) ? ItemIds.TOTEM : ItemIds.SHIELD, true);
    }

    /** 身上有 home 那件，EquipmentNormalizer 换得上；没有时副手那件只能由宿主按 F 换走（缓降箭上弦，Hands.swapOffhandToHand） */
    public static boolean reachable(Snapshot s, HabitView h) {
        return s.inv.has(of(s, h).item());
    }

    /** 副手已是 item（选择器也认） */
    public static boolean inPlace(Snapshot.InventoryView inv, String item) {
        return item.equals(inv.offhand) || inv.offhandSelectors.contains(item);
    }

    private static String wanted(Snapshot s, HabitView h) {
        if (s.host.boss) return ItemIds.TOTEM;
        Snapshot.InventoryView inv = s.inv;
        var target = s.target();
        boolean rockets = s.host.offhandClear == null && inv.has(ItemIds.STAR_ROCKET);
        if (target != null && CrossbowStyle.ID.equals(s.primary) && rockets) return ItemIds.STAR_ROCKET;
        // 空闲预装只在未上弦时占用副手
        if (target == null && rockets && inv.slotOf(ItemIds.CROSSBOW) >= 0 && !s.host.crossbowCharged
                && StyleDecl.CROSSBOW.tier(h) > 0 && StyleDecl.CROSSBOW.preference(h) > 0) return ItemIds.STAR_ROCKET;
        if (s.host.riptideOffhand) return ItemIds.TRIDENT;
        // 习惯要的那种 kit 里没有就用另一种
        boolean shield = inv.has(ItemIds.SHIELD), totem = inv.has(ItemIds.TOTEM);
        // 重锤/空战定位或高爆发暴露优先副手图腾（低血紧急切图腾仍归 TotemSwap，盾放快捷栏由 MainHandShield 临场主手举）
        if (totem && (s.mace.carries || s.mace.wearingElytra || s.mace.airSkillActive || io.github.noncontextual.playerecho.brain.core.BurstThreat.openRisk(s, 8, 0, 12) >= 0.45)) return ItemIds.TOTEM;
        // 效用函数裁决：地面近战交火且盾不在破盾冷却时，按「盾牌预期减伤」与「图腾防致死期望」直接比生命点当量，不再被随机抽到的 totem 锁死整局 0 盾挡
        if (shield && totem && target != null && target.located() && target.dist <= 8.0) {
            boolean shieldReady = !s.self.itemCooldowns.containsKey(ItemIds.SHIELD);
            double in = io.github.noncontextual.playerecho.brain.skill.style.NeedValue.incoming(s);
            double ehp = s.self.hp + s.self.absorption;
            double totemVal = io.github.noncontextual.playerecho.brain.skill.style.NeedValue.DEATH
                    * io.github.noncontextual.playerecho.brain.skill.style.NeedValue.death(in, ehp);
            double shieldVal = shieldReady ? 0.5 * in : 0.0;
            if (shieldVal > totemVal) return ItemIds.SHIELD;
            if (totemVal > shieldVal) return ItemIds.TOTEM;
        }
        String d = h.str("offhand.default", "shield");
        if (d.equals("shield")) return shield || !totem ? ItemIds.SHIELD : ItemIds.TOTEM;
        if (!totem) return ItemIds.SHIELD;
        if (d.equals("mixed") && shield && target != null && target.dist <= h.required("offhand.mixedEngage")) return ItemIds.SHIELD;
        return ItemIds.TOTEM;
    }
}
