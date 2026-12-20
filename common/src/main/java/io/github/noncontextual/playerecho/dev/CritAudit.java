package io.github.noncontextual.playerecho.dev;

import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.input.Mouse;
import io.github.noncontextual.playerecho.unit.MacePack;

import io.github.noncontextual.playerecho.brain.core.ModLog;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.Items;

/**
 * AC-CRIT-4：兵空中锤击的暴击条件逐条审计（1.21.11 PlayerEntity.attack / isCriticalHit，javap 核实）。在 Mouse.click 发攻击包前记：
 * 同 tick 数字键 + 左键时服务端玩家 tick 还没跑，lastAttackedTicks 与 ATTACK_SPEED 仍是来源武器的，所以蓄力读的就是原版会用的那个值。
 */
public final class CritAudit {
    /** 条件名（顺序 = 报告顺序） */
    public static final String[] CONDS = {"charge", "fall", "ground", "sprint", "climb", "water", "blind", "vehicle", "living"};

    public static final class Hit {
        public final String unit, source, state;
        public final java.util.UUID id;
        public final float charge;
        public final double fall;
        public final List<String> failed;

        public Hit(java.util.UUID id, String unit, String source, String state, float charge, double fall, List<String> failed) {
            this.id = id;
            this.unit = unit;
            this.state = state;
            this.source = source;
            this.charge = charge;
            this.fall = fall;
            this.failed = failed;
        }

        public boolean crit() {
            return failed.isEmpty();
        }
    }

    private static final List<Hit> HITS = new ArrayList<>();
    /** 每次一行 [crit] 日志（GameTest 打开） */
    public static boolean verbose;

    private CritAudit() {}

    /** 主手是锤、不在地上的出手才记；source = 上一 tick 主手的物品（同 tick 切锤时就是来源武器） */
    public static void beforeAttack(ServerPlayer p, Entity target, String source) {
        if (!p.getMainHandItem().is(Items.MACE) || p.onGround()) return;
        float charge = p.getAttackStrengthScale(0.5f);
        List<String> failed = new ArrayList<>(2);
        if (!(charge > 0.9f)) failed.add("charge");
        if (!(p.fallDistance > 0)) failed.add("fall");
        if (p.onGround()) failed.add("ground");
        if (p.isSprinting()) failed.add("sprint");
        if (p.onClimbable()) failed.add("climb");
        if (p.isInWater()) failed.add("water");
        if (p.hasEffect(net.minecraft.world.effect.MobEffects.BLINDNESS)) failed.add("blind");
        if (p.isPassenger()) failed.add("vehicle");
        if (!(target instanceof LivingEntity)) failed.add("living");
        MacePack host = MacePack.LIVE.get(p.getUUID());
        String state = host == null || host.slot == null ? "-" : host.slot.state() + "/" + (host.smash == null ? "-" : host.smash.block());
        Hit h = new Hit(p.getUUID(), p.getName().getString(), source, state, charge, p.fallDistance, failed);
        synchronized (HITS) {
            HITS.add(h);
        }
        if (verbose) ModLog.LOG.info("[crit] {} src={} state={} sprintKey={} charge={} fall={} crit={} failed={}", h.unit, source, state, BotInput.of(p).sprint,
                String.format(Locale.ROOT, "%.3f", charge), String.format(Locale.ROOT, "%.2f", h.fall), h.crit(), failed);
    }

    public static void reset() {
        synchronized (HITS) {
            HITS.clear();
        }
    }

    public static List<Hit> hits() {
        synchronized (HITS) {
            return new ArrayList<>(HITS);
        }
    }

    /** 汇总：n、暴击数、每条件失败次数、每来源武器 暴击 / n */
    public static String summary(List<Hit> hits) {
        int crit = 0;
        Map<String, Integer> fails = new LinkedHashMap<>();
        for (String c : CONDS) fails.put(c, 0);
        Map<String, int[]> bySource = new LinkedHashMap<>();
        for (Hit h : hits) {
            if (h.crit()) crit++;
            for (String f : h.failed) fails.merge(f, 1, Integer::sum);
            int[] s = bySource.computeIfAbsent(h.source, k -> new int[2]);
            s[1]++;
            if (h.crit()) s[0]++;
        }
        StringBuilder sb = new StringBuilder(String.format(Locale.ROOT, "n=%d crit=%d rate=%.3f fails=%s bySource={", hits.size(), crit,
                hits.isEmpty() ? 0 : crit / (double) hits.size(), fails));
        bySource.forEach((k, v) -> sb.append(k).append('=').append(v[0]).append('/').append(v[1]).append(' '));
        return sb.append('}').toString();
    }
}
