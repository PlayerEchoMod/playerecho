package io.github.noncontextual.playerecho.brain.mech;

import io.github.noncontextual.playerecho.brain.core.Dbg;
import io.github.noncontextual.playerecho.mixin.AlternativeLootConditionAccessor;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentEffectComponents;
import net.minecraft.world.item.enchantment.effects.AddValue;
import net.minecraft.world.item.enchantment.effects.MultiplyValue;
import net.minecraft.world.item.enchantment.effects.SetValue;
import net.minecraft.world.level.storage.loot.predicates.CompositeLootItemCondition;
import net.minecraft.world.level.storage.loot.predicates.DamageSourceCondition;
import net.minecraft.world.level.storage.loot.predicates.InvertedLootItemCondition;
import net.minecraft.world.level.storage.loot.predicates.LootItemCondition;

/**
 * 背包指纹（docs/design/snapshot_on_demand.md S1）：每名兵建快照时记下 36 格背包 + 全部装备格（主手 = 选中格、副手、四件甲、BODY、SADDLE）
 * 每格的「物品堆实例、数量、组件表写次数」，外加选中格、饥饿值、数据包重载代数。和上一次完全相同 = 只由这些输入决定的事实不用重算。
 * <p>
 * L-099（原地会变的输入逐条）：物品堆的 item 字段是 final；数量原地改 → 记数量；组件（耐久、附魔、烟花、攻击射程……）原地改都经
 * MergedComponentMap.onWrite → 记写次数（ComponentWrites）；物品标签、附魔注册在数据包重载时换 → 重载代数；换格 / 换堆 → 实例不同。
 * 只读字段，不改背包、不碰世界。debug 类别 snap 时用到缓存的地方
 * 同时重算一遍比较，不同就记 [snapVerify] 警告。
 */
public final class InvPrint {
    private static final org.slf4j.Logger LOG = io.github.noncontextual.playerecho.brain.core.ModLog.LOG;
    public static final boolean ON = true;
    public static final boolean VERIFY = io.github.noncontextual.playerecho.brain.core.DebugCat.SNAP.on;

    private static final EquipmentSlot[] EQ = EquipmentSlot.values();
    private static final int MAIN = 36, N = MAIN + EQ.length;
    /** 数据包重载代数（PlayerEcho 在 END_DATA_PACK_RELOAD 时 +1） */
    private static volatile int epoch;

    private final Object[] refs = new Object[N], curRefs = new Object[N];
    private final int[] counts = new int[N], writes = new int[N], curCounts = new int[N], curWrites = new int[N];
    private int selected, food, seenEpoch;
    private boolean primed;
    private long gen;

    /** 读这名兵此刻的指纹；与上一次不同（或第一次）时代数 + 1。返回当前代数（≥ 1） */
    public long observe(ServerPlayer p) {
        var inv = p.getInventory();
        for (int i = 0; i < N; i++) {
            ItemStack s = i < MAIN ? inv.getItem(i) : p.getItemBySlot(EQ[i - MAIN]);
            curRefs[i] = s;
            curCounts[i] = s.getCount();
            // 空堆的 getComponents() 返回共享的 ComponentMap.EMPTY（1.21.11 javap），组件对空堆无意义：记 0（空堆变非空必然改数量或换实例）。
            // 其余拿不到写次数的组件表（不该出现）记 −1，step 当作每次都变
            curWrites[i] = s.isEmpty() ? 0 : s.getComponents() instanceof ComponentWrites cw ? cw.playerecho$writes() : -1;
        }
        return step(curRefs, curCounts, curWrites, inv.getSelectedSlot(), p.getFoodData().getFoodLevel(), epoch);
    }

    /** 比较与记账（不碰游戏对象，单元测试直接调）：任一格实例 / 数量 / 写次数、选中格、饥饿值、重载代数不同，或写次数为 −1 → 代数 + 1 */
    long step(Object[] r, int[] c, int[] w, int sel, int fd, int ep) {
        boolean same = primed && sel == selected && fd == food && ep == seenEpoch;
        selected = sel;
        food = fd;
        seenEpoch = ep;
        for (int i = 0; i < r.length; i++) {
            if (w[i] < 0 || r[i] != refs[i] || c[i] != counts[i] || w[i] != writes[i]) {
                same = false;
                refs[i] = r[i];
                counts[i] = c[i];
                writes[i] = w[i];
            }
        }
        primed = true;
        if (!same) gen++;
        return gen;
    }

    static int slots() {
        return N;
    }

    /** 数据包重载：物品标签、附魔可能换了，全部指纹作废 */
    public static void reloaded() {
        epoch++;
    }

    private static int protEpoch = -1;
    private static boolean protOk;

    /**
     * 摔落保护值能不能按指纹缓存：注册表里每个附魔的 damage_protection 效果都是 add / set / multiply（不抽随机数），条件只看伤害来源
     * （damage_source_properties 及其 all_of / any_of / inverted 组合）——这样保护值只由装备堆与伤害来源决定（原版就是这样）。
     * 数据包加了看实体、看随机、看位置的条件就整项不缓存。每个重载代数查一次
     */
    public static boolean protectionCacheable(ServerLevel w) {
        int ep = epoch;
        if (protEpoch == ep) return protOk;
        boolean ok = true;
        for (Enchantment e : w.registryAccess().lookupOrThrow(Registries.ENCHANTMENT)) {
            for (var entry : e.getEffects(EnchantmentEffectComponents.DAMAGE_PROTECTION)) {
                Object eff = entry.effect();
                if (!(eff instanceof AddValue || eff instanceof SetValue || eff instanceof MultiplyValue)) ok = false;
                if (entry.requirements().isPresent() && !sourceOnly(entry.requirements().get())) ok = false;
            }
        }
        if (!ok) LOG.info("[snapInvCache] damage_protection has entity / random conditions: fall protection is recomputed every snapshot");
        protOk = ok;
        protEpoch = ep;
        return ok;
    }

    private static boolean sourceOnly(LootItemCondition c) {
        if (c instanceof DamageSourceCondition) return true;
        if (c instanceof InvertedLootItemCondition inv) return sourceOnly(inv.term());
        if (c instanceof CompositeLootItemCondition alt) {
            for (LootItemCondition t : ((AlternativeLootConditionAccessor) alt).playerecho$terms()) if (!sourceOnly(t)) return false;
            return true;
        }
        return false;
    }

    // ---- snapVerify 账（缓存 / 按需 / 共享的组共用） ----
    private static final Map<String, AtomicLong[]> CHECKS = new ConcurrentHashMap<>();
    private static final Dbg.Gate.First WARNED = new Dbg.Gate.First(50);

    /** 记一次比较；不同时打警告（前 50 条带细节） */
    public static void check(String group, boolean same, Object detail) {
        AtomicLong[] a = CHECKS.computeIfAbsent(group, k -> new AtomicLong[]{new AtomicLong(), new AtomicLong()});
        a[0].incrementAndGet();
        if (same) return;
        a[1].incrementAndGet();
        if (WARNED.pass()) LOG.warn("[snapVerify] mismatch {}: {}", group, detail);
    }

    /** 关服时打一行汇总：组 = 比较次数 / 不同次数 */
    public static void dump(String why) {
        if (!VERIFY) return;
        StringBuilder sb = new StringBuilder("[snapVerify] ").append(why);
        CHECKS.forEach((k, v) -> sb.append(" | ").append(k).append(' ').append(v[0].get()).append('/').append(v[1].get()));
        LOG.info(sb.toString());
    }
}
