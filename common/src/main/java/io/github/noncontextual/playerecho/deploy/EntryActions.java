package io.github.noncontextual.playerecho.deploy;

import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.input.BotInput;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.PotionItem;
import net.minecraft.world.phys.Vec3;

/** deploy_1206 草稿 v1 的共用动作：离开待命区、入场隐身各只此一份（DEP1206 B2） */
public final class EntryActions {
    public static final int ENTRY_GUARD_TICKS = 60;

    private EntryActions() {}

    /** 只在落位成功后切回生存并清掉旧位置的移动输入。装备托管和整批回滚仍由发起方处理。 */
    public static boolean relocate(ServerPlayer player, ServerLevel world, Vec3 site, float yaw) {
        if (!player.teleportTo(world, site.x, site.y, site.z, java.util.Set.of(), yaw, 0, false)) return false;
        if (Staging.localSpectator()) Staging.survival(player);
        BotInput.of(player).relocated(player);
        player.setDeltaMovement(Vec3.ZERO);
        return true;
    }

    /** 离开待命区：解除待命、出门那一刻读编队当前状态、预施加背包自带常驻增益药、入场保护 */
    public static void leaveStaging(ServerPlayer player, BotUnit unit) {
        leaveStaging(player, unit, () -> {});
    }

    /** beforeArrive = 读编队状态前要先排好的命令（召来先排编队命令再 arrive） */
    public static void leaveStaging(ServerPlayer player, BotUnit unit, Runnable beforeArrive) {
        leaveStaging(player, unit, beforeArrive, true);
    }

    /** buffs = 是不是这一次出兵（GLIDEBUFF1212）；已在场的兵被召来换世界不再喝一遍 */
    public static void leaveStaging(ServerPlayer player, BotUnit unit, Runnable beforeArrive, boolean buffs) {
        unit.command.hold(false);
        Staging.clearProtection(player);
        beforeArrive.run();
        if (buffs && takesCarriedBuffs(unit)) applyCarriedBuffs(player);
        unit.arrive();
        unit.portalGuard = ENTRY_GUARD_TICKS;
    }

    /** 打法习惯 arrival.buffs（player_layer_1213 §4 第 2 条）：入场时用不用自带的增益药与金苹果 */
    static boolean takesCarriedBuffs(BotUnit unit) {
        return unit.habits.profile().required("arrival.buffs") > 0;
    }

    /** BUFFALL1212：出兵 / 召唤那一刻把自带的有益药水（隐身除外，归入场隐身）各喝一份、吃最好的一个金苹果；只在实际提升时消耗 */
    public static void applyCarriedBuffs(ServerPlayer player) {
        if (player == null) return;
        var inv = player.getInventory();
        var done = new java.util.HashSet<net.minecraft.core.Holder<net.minecraft.world.effect.MobEffect>>();
        while (true) {
            int bestSlot = -1, bestAmp = -1, bestDur = -1;
            for (int i = 0; i <= 40; i++) {
                if (i > 35 && i < 40) continue;
                ItemStack stack = inv.getItem(i);
                if (stack.isEmpty() || !(stack.getItem() instanceof PotionItem)) continue;
                var contents = stack.get(DataComponents.POTION_CONTENTS);
                if (contents == null) continue;
                boolean usable = true, gains = false;
                int amp = -1, dur = -1;
                for (MobEffectInstance eff : contents.getAllEffects()) {
                    var type = eff.getEffect();
                    if (!type.value().isBeneficial() || type.value().isInstantenous() || type.equals(MobEffects.INVISIBILITY)) { usable = false; break; }
                    if (done.contains(type) || !improves(player.getEffect(type), eff.getAmplifier(), eff.isInfiniteDuration() ? Integer.MAX_VALUE : eff.getDuration())) continue;
                    gains = true;
                    amp = Math.max(amp, eff.getAmplifier());
                    dur = Math.max(dur, eff.isInfiniteDuration() ? Integer.MAX_VALUE : eff.getDuration());
                }
                if (!usable || !gains) continue;
                if (bestSlot < 0 || amp > bestAmp || (amp == bestAmp && dur > bestDur)) { bestSlot = i; bestAmp = amp; bestDur = dur; }
            }
            if (bestSlot < 0) break;
            ItemStack chosen = inv.getItem(bestSlot);
            for (MobEffectInstance eff : chosen.get(DataComponents.POTION_CONTENTS).getAllEffects()) {
                done.add(eff.getEffect());
                if (improves(player.getEffect(eff.getEffect()), eff.getAmplifier(), eff.isInfiniteDuration() ? Integer.MAX_VALUE : eff.getDuration()))
                    player.addEffect(new MobEffectInstance(eff));
            }
            chosen.shrink(1);
        }
        if (player.hasEffect(MobEffects.ABSORPTION)) return;
        for (var apple : java.util.List.of(net.minecraft.world.item.Items.ENCHANTED_GOLDEN_APPLE, net.minecraft.world.item.Items.GOLDEN_APPLE))
            for (int i = 0; i <= 40; i++) {
                if (i > 35 && i < 40) continue;
                ItemStack stack = inv.getItem(i);
                if (!stack.is(apple)) continue;
                ItemStack left = stack.finishUsingItem(player.level(), player);
                if (left != stack) inv.setItem(i, left);
                return;
            }
    }

    private static boolean improves(MobEffectInstance cur, int newAmp, int newDur) {
        if (cur == null) return true;
        if (newAmp > cur.getAmplifier()) return true;
        if (newAmp < cur.getAmplifier()) return false;
        if (cur.isInfiniteDuration()) return false;
        return newDur > cur.getDuration() && (newDur == Integer.MAX_VALUE || cur.getDuration() < newDur / 2);
    }

    /** 入场隐身：时长只由入场单子给，从这一刻起算；打法上入场自己喝隐身药的兵再从背包喝一瓶（只在比身上的长时，player_layer_1213 §4 第 2 条） */
    public static void conceal(ServerPlayer player, BotUnit unit, int sheetTicks) {
        if (sheetTicks > 0) {
            player.removeEffect(MobEffects.INVISIBILITY);
            player.addEffect(new MobEffectInstance(MobEffects.INVISIBILITY, sheetTicks));
        }
        EntryConcealment.drink(player, unit);
    }
}
