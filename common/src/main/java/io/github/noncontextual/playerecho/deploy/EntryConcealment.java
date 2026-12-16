package io.github.noncontextual.playerecho.deploy;

import io.github.noncontextual.playerecho.unit.BotUnit;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.PotionItem;

/**
 * 入场自带隐身（player_layer_1213 §4 第 2 条）：入场单子不给的隐身由玩家自己出——打法 arrival.buffs 开、invisibility.renew &gt; 0 的兵
 * 入场时从背包喝一瓶隐身药（只在比身上的长时）；出兵失败按原样退回效果与那瓶药
 */
public final class EntryConcealment {
    private EntryConcealment() {}

    record Drunk(int slot, ItemStack before) {}

    public record Pending(ServerPlayer player, MobEffectInstance previous, Drunk drunk) {
        public void rollback() {
            if (drunk == null) return;
            player.removeEffect(MobEffects.INVISIBILITY);
            if (previous != null) player.addEffect(new MobEffectInstance(previous));
            player.getInventory().setItem(drunk.slot(), drunk.before());
        }
    }

    public static Pending begin(ServerPlayer player, BotUnit unit) {
        var previous = player.getEffect(MobEffects.INVISIBILITY);
        return new Pending(player, previous == null ? null : new MobEffectInstance(previous), drink(player, unit));
    }

    /** 喝背包里（主包与副手）隐身最长的一瓶；不喝为 null */
    static Drunk drink(ServerPlayer player, BotUnit unit) {
        if (!EntryActions.takesCarriedBuffs(unit) || unit.habits.profile().required("invisibility.renew") <= 0) return null;
        var inv = player.getInventory();
        int best = -1, bestTicks = 0;
        for (int i = 0; i <= 40; i++) {
            if (i > 35 && i < 40) continue;
            int ticks = invisibility(inv.getItem(i));
            if (ticks > bestTicks) { best = i; bestTicks = ticks; }
        }
        var current = player.getEffect(MobEffects.INVISIBILITY);
        if (best < 0 || current != null && (current.isInfiniteDuration() || current.getDuration() >= bestTicks)) return null;
        ItemStack stack = inv.getItem(best);
        Drunk drunk = new Drunk(best, stack.copy());
        for (MobEffectInstance eff : stack.get(DataComponents.POTION_CONTENTS).getAllEffects()) player.addEffect(new MobEffectInstance(eff));
        stack.shrink(1);
        return drunk;
    }

    private static int invisibility(ItemStack stack) {
        if (stack.isEmpty() || !(stack.getItem() instanceof PotionItem)) return 0;
        var contents = stack.get(DataComponents.POTION_CONTENTS);
        if (contents == null) return 0;
        int ticks = 0;
        for (MobEffectInstance eff : contents.getAllEffects())
            if (eff.getEffect().equals(MobEffects.INVISIBILITY)) ticks = Math.max(ticks, eff.isInfiniteDuration() ? Integer.MAX_VALUE : eff.getDuration());
        return ticks;
    }
}
