package io.github.noncontextual.playerecho.brain.skill.reflex;

import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.data.HabitView;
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
        if (target == null && rockets && inv.slotOf(ItemIds.CROSSBOW) >= 0 && !s.host.crossbowCharged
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

    /**
     * 副手放盾 / 图腾在窗口 H 内的期望血量差 {盾, 图腾}：图腾 = DEATH × 这一窗口里的致死概率（高爆发暴露 ≥ 0.45 时不低于暴露风险）；
     * 盾 = 举盾挡掉的一半来伤，破盾冷却中为 0；锤兵、穿鞘翅、空战技能进行中副手的盾举不了（盾走主手 MainHandShield），为负无穷
     */
    static double[] values(Snapshot s) {
        double in = io.github.noncontextual.playerecho.brain.skill.style.NeedValue.incoming(s), ehp = s.self.hp + s.self.absorption;
        double die = in > 0 ? io.github.noncontextual.playerecho.brain.skill.style.NeedValue.death(in, ehp) : 0;
        double burst = io.github.noncontextual.playerecho.brain.core.BurstThreat.openRisk(s, 8, 0, 12);
        if (burst >= BURST) die = Math.max(die, burst);
        boolean offhandShield = !(s.mace.carries || s.mace.wearingElytra || s.mace.airSkillActive);
        double shield = !offhandShield ? Double.NEGATIVE_INFINITY : s.self.itemCooldowns.containsKey(ItemIds.SHIELD) ? 0 : 0.5 * in;
        return new double[]{shield, io.github.noncontextual.playerecho.brain.skill.style.NeedValue.DEATH * die};
    }

    /** 高爆发暴露的门：暴露风险到这里就按致死算（沿用高爆发暴露优先副手图腾那条的阈值） */
    static final double BURST = 0.45;
}
