package io.github.noncontextual.playerecho.brain.skill.reflex;

import io.github.noncontextual.playerecho.brain.core.Ceremony;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.NeedLayer;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.WeightedChoice;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.skill.style.NeedValue;

import java.util.Map;

// defence_hands_1228
record DefenceHands(double saved, double occupied) {
    static final DefenceHands NONE = new DefenceHands(0, 0);

    // SHIELDPACK1228
    static int shield(Snapshot s, MaceDefence.Eval e, boolean pack) {
        if (ItemIds.SHIELD.equals(s.inv.offhand) || s.self.itemCooldowns.containsKey(ItemIds.SHIELD)
                || e.v().breaksShield() || s.handMain() != Ceremony.Hold.DEFAULT) return -1;
        int slot = s.inv.slotOf(ItemIds.SHIELD);
        if (slot < 0 && pack && s.demand != null && s.handsFree() && !s.self.usingItem)
            slot = s.inv.packSlots.getOrDefault(ItemIds.SHIELD, -1);
        return slot < s.inv.mainKinds.length ? slot : -1;
    }

    /** 盾拿到主手举，不爱这么用的多扣一点 */
    static double handFee(HabitView h) {
        return WeightedChoice.prefCost(h.required("maceShield.use"), 1, NeedLayer.Table.get().prefCost());
    }

    /** 只有手边的动作能成交。主盾按比其余可执行做法多省的血参与整理。 */
    static String choose(Map<String, Double> cost, Snapshot s, long episode, int slot, double shield) {
        String pick = null;
        double best = Double.POSITIVE_INFINITY, other = Double.POSITIVE_INFINITY;
        for (var move : cost.entrySet()) {
            double value = move.getValue();
            if (pick == null || Double.compare(value, best) < 0) {
                best = value;
                pick = move.getKey();
            }
            if (!move.getKey().equals("shield")) other = Math.min(other, value);
        }
        if (s.demand != null && slot >= 0 && other > shield && Double.isFinite(other))
            s.demand.offer(s.inv.mainKinds[slot], other - shield, s.tick, episode, slot >= s.inv.hotbarItems.length);
        return pick;
    }

    static int slot(Snapshot s) {
        int selected = s.inv.selected;
        if (selected >= 0 && selected < s.inv.hotbarItems.length && ItemIds.TOTEM.equals(s.inv.hotbarItems[selected])) return selected;
        return s.inv.slotOf(ItemIds.TOTEM);
    }

    static double saved(Snapshot s, double death, double hp) {
        return (death - NeedValue.death(0, hp)) * (NeedValue.DEATH - NeedValue.cost(s, ItemIds.TOTEM));
    }

    static double hit(Snapshot s, double damage, double margin) {
        double hp = s.self.hp + s.self.absorption;
        double death = NeedValue.death(damage * Math.max(1, margin), hp);
        return Math.min(damage, hp) + NeedValue.DEATH * death - (ItemIds.TOTEM.equals(s.inv.offhand) ? saved(s, death, hp) : 0);
    }

    // LATEGUARD1228
    static double saved(Snapshot s, double damage, double margin, double chance) {
        double hp = s.self.hp + s.self.absorption;
        return chance * saved(s, NeedValue.death(damage * Math.max(1, margin), hp), hp);
    }

    static DefenceHands main(Snapshot s, HabitView h, MaceDefence.Eval e, double damage, double margin, int held, double perTick) {
        if (ItemIds.TOTEM.equals(s.inv.offhand) || !s.handsFree() || s.handMain() != Ceremony.Hold.DEFAULT) return NONE;
        int slot = slot(s);
        if (slot < 0 || slot >= s.inv.hotbarItems.length) return NONE;
        boolean selected = s.inv.selected == slot;
        double fee = selected ? 0 : WeightedChoice.prefCost(h.num("maceDef.mainTotemUse", 0), 1, NeedLayer.Table.get().prefCost());
        double waiting = MaceDefence.waiting(e, s, held, perTick);
        return new DefenceHands(saved(s, damage, margin, e.v().maceChance), Math.max(waiting, NeedValue.readyHit(s)) + perTick + fee);
    }

    boolean offer(Map<String, Double> cost, String move, double risk, double paid) {
        if (!(saved > 0 && risk > 0)) return false;
        Double before = cost.get(move);
        if (before == null) return false;
        double after = before - risk * saved + Math.max(0, occupied - paid);
        if (!(after < before)) return false;
        cost.put(move, after);
        return true;
    }
}
