package io.github.noncontextual.playerecho.brain.skill.reflex;

import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.skill.style.NeedValue;
import io.github.noncontextual.playerecho.brain.skill.style.StyleDecl;

/**
 * 副手平时放什么的唯一规则（docs/SKILLS.md §5.6，按能力认）：首领图腾 → 弩的星烟花（宿主要副手空出弹药时不放）→ 雨天激流戟 → 盾 / 图腾按效用，
 * 习惯 offhand.default 是使用代价（UESC1216）。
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
        if (target != null && s.usesRocketCrossbow && rockets) return ItemIds.STAR_ROCKET;
        // 空闲预装只在未上弦时占用副手
        if (target == null && rockets && inv.slotOf(ItemIds.CROSSBOW) >= 0 && inv.armedSlots == 0
                && StyleDecl.CROSSBOW.tier(h) > 0 && StyleDecl.CROSSBOW.preference(h) > 0) return ItemIds.STAR_ROCKET;
        if (s.host.riptideOffhand) return ItemIds.TRIDENT;
        boolean shield = inv.has(ItemIds.SHIELD), totem = inv.has(ItemIds.TOTEM);
        if (!shield || !totem) return totem ? ItemIds.TOTEM : ItemIds.SHIELD;
        // UESC1216 副手：两件都在时按效用选，习惯 offhand.default 只是一笔使用代价（utility_unify_1211.md「副手」节）
        boolean wantShield = switch (h.str("offhand.default", "shield")) {
            case "totem" -> false;
            case "mixed" -> target != null && target.dist <= h.required("offhand.mixedEngage");
            default -> true;
        };
        double[] u = values(s);
        double cost = io.github.noncontextual.playerecho.brain.core.NeedLayer.Table.get().prefCost();
        double band = io.github.noncontextual.playerecho.brain.core.NeedLayer.Table.get().tieBand();
        double us = u[0] - io.github.noncontextual.playerecho.brain.core.WeightedChoice.prefCost(wantShield ? 1 : 0, 1, cost);
        double ut = u[1] - io.github.noncontextual.playerecho.brain.core.WeightedChoice.prefCost(wantShield ? 0 : 1, 1, cost);
        // 已经换离习惯的那件，领先用完才换回来，免得在带边上来回换
        if (inPlace(inv, wantShield ? ItemIds.TOTEM : ItemIds.SHIELD)) band = 0;
        if (wantShield) return ut > us + band ? ItemIds.TOTEM : ItemIds.SHIELD;
        return us > ut + band ? ItemIds.SHIELD : ItemIds.TOTEM;
    }

    /** 副手放盾 / 图腾在窗口 H 内的期望血量差 {盾, 图腾} */
    static double[] values(Snapshot s) {
        return new double[]{shield(s), totem(s, 0, NeedValue.incoming(s))};
    }

    /** 锤兵、穿鞘翅、空战技能进行中副手的盾举不了（盾走主手 MainHandShield），为负无穷；破盾冷却中为 0 */
    static double shield(Snapshot s) {
        if (s.mace.carries || s.mace.wearingElytra || s.mace.airSkillActive) return Double.NEGATIVE_INFINITY;
        return s.self.itemCooldowns.containsKey(ItemIds.SHIELD) ? 0 : NeedValue.shield(s);
    }

    /** 要挨的、正要摔的（fall）、记得的最重一下（没看见的人还会再来一下）取最重的，图腾挡住其中致死的那份。算得出哪一 tick 砸到的归 TotemDemand */
    static double totem(Snapshot s, double fall, double incoming) {
        double ehp = s.self.hp + s.self.absorption;
        double in = Math.max(incoming, Math.max(fall, s.self.maxHit));
        return in > 0 ? DefenceHands.saved(s, NeedValue.death(in, ehp), ehp) : 0;
    }
}
