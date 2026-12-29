package io.github.noncontextual.playerecho.brain.skill.melee;

import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.HotbarSlot;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentOwner;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.MaceView;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;

/**
 * 地面剑切破甲锤（0.9.3 F4，design/shield_axe_093.md F4）：跳劈的下落出手与疾跑一击的出手这一 tick，数字键切到破甲锤、同捆左键，下一 tick 切回剑。
 * 每兵一份（宿主分给它的近战出手技能共用，同 {@link NextHit}）。
 * 原版（javap 核过，见设计稿 F4）：服务端先处理数字键再处理左键、玩家 tick 还没跑，攻击力与攻速属性仍是剑的（蓄力照剑算），
 * 附魔与破甲按出手时手上的锤读；地面跳劈摔落 ≤ 1.25 格吃不到下落加成。切走、切回各让攻击计时多清零一次，合计下一击晚 2 tick。
 */
public final class BreachSwap {
    /** 对手受击红闪还剩这么多 tick 以内才切（同跳劈 D4 地面出手的口径；视图延迟 2–3 tick，此刻约已出无敌帧） */
    static final int HURT_MAX = 2;
    /** 蓄力过这一线才切（原版 attack 的 charged：getAttackCooldownProgress(0.5) &gt; 0.9） */
    static final float CHARGED = 0.9f;
    /** 切过去之后最多这么多 tick 内还在拿着锤就切回（下一 tick 切；被别的选格压掉时接着试） */
    static final int BACK_WINDOW = 10;
    /** 切走、切回各把攻击计时清零一次，下一击晚这么多 tick */
    static final int LATE = 2;

    /** 上一次切锤出手的快照 tick（没有为 MIN）、切到的格、要切回的那件、出手的运行（切回的捆记在它名下，快捷栏审计算同一技能） */
    private long at = Long.MIN_VALUE;
    private int slot = -1;
    private Object back;
    private IntentOwner owner;
    /** 出手前那件的满冷却每 tick 进度分母（getAttackCooldownProgressPerTick）：切回那一 tick 快照里的攻速是锤的，按它算会把下一击推到 30 多 tick 后 */
    private float backPerTick = 12.5f;
    /** 切锤出手的次数、问过的出手次数、最近一次不切的原因（统计 / GameTest 诊断） */
    public int swaps, asked;
    public String miss = "-";

    /**
     * 这一下出手的捆上放什么选格：符合条件且这次抽中 → 破甲锤的格（并记下要切回），否则 weapon 原样。
     * 只在出手捆确定要交（attack 原子放行）之后调；档 2 每次抽一个随机数，档 3 / 不符合条件不抽
     */
    public Object hand(IntentOwner r, SkillContext c, Object weapon) {
        asked++;
        String why = why(c, weapon, 0);
        if (why != null) {
            miss = why;
            return weapon;
        }
        int b = breachSlot(c.snap.mace);
        double p = rate(c.habit);
        if (p <= 0 || p < 1 && c.rng.nextDouble() >= p) {
            miss = p <= 0 ? "habit/tier" : "draw";
            return weapon;
        }
        at = c.snap.tick;
        slot = b;
        back = weapon;
        backPerTick = c.self().attackPerTick;
        owner = r;
        swaps++;
        return new HotbarSlot(b);
    }

    static double chance(SkillContext c, Object weapon, int due) {
        return why(c, weapon, due) == null ? rate(c.habit) : 0;
    }

    /** 不能切的第一条原因；都满足为 null */
    private static String why(SkillContext c, Object weapon, int due) {
        Snapshot.SelfView s = c.self();
        Snapshot.EnemyView t = c.target();
        // 手上已经是剑：同 tick 切过去后攻击力 / 攻速沿用剑的（切之前拿着别的就没有这个收益）
        boolean same = ItemIds.SWORD.equals(weapon) || weapon instanceof HotbarSlot h && h.slot() == c.snap.inv.selected;
        if (!same || !"sword".equals(s.mainHandClass)) return "notSword";
        if (s.usingItem || c.snap.inv.slotLock != 0) return "hands";
        if (breachSlot(c.snap.mace) < 0) return "noBreach";
        if (t == null || !t.visible || !pays(c.snap, t)) return "armour";
        if (t.raising || t.blocking) return "shield";
        if (t.hurtTime > HURT_MAX + due) return "hurt";
        if (s.attackProgress + due / Math.max(1f, s.attackPerTick) <= CHARGED) return "charge";
        return null;
    }

    /** 用锤多打的够抵下一击晚的那几 tick */
    private static boolean pays(Snapshot s, Snapshot.EnemyView t) {
        double held = t.meleeTaken(s.inv.heldDamage, 0);
        return t.meleeTaken(s.inv.heldBase, s.mace.breach) - held > held * LATE / Math.max(1f, s.self.attackPerTick);
    }

    /** 快捷栏里带破甲的锤：第二把锤（MaceProbe：与主锤不同格的破甲锤），只有一把锤时它本身带破甲也算；没有为 −1 */
    static int breachSlot(MaceView m) {
        int b = m.maceBreach >= 0 ? m.maceBreach : m.mace >= 0 && m.breach > 0 ? m.mace : -1;
        return b >= 0 && b < 9 ? b : -1;
    }

    /** 每次符合条件的出手切的概率：习惯 breachSwap.use 为 0（不会）→ 0；会的按 tier.quickSwap 的整数档查 skills/breachSwap.json 的 rate */
    static double rate(HabitView h) {
        if (h.required("breachSwap.use") <= 0) return 0;
        int tier = (int) Math.max(0, Math.min(3, Math.floor(h.required("tier.quickSwap"))));
        io.github.noncontextual.playerecho.brain.data.ProfParams p = io.github.noncontextual.playerecho.brain.data.ContentRegistry.get().skill("breachSwap").tier(String.valueOf(tier));
        return p == null ? 0 : p.need("rate");
    }

    /**
     * 切回（主技能槽每 tick 在选招前调）：上一次切锤出手之后，这一 tick 手上还是那把锤就切回出手前那件（下一 tick 生效）；
     * 已经不在那格（被别的选格换走了 / 那一下没切成）或过了 BACK_WINDOW 就不管了
     */
    public void settle(SkillContext c, IntentSink out) {
        if (owner == null || c.snap.tick <= at) return;
        if (c.snap.tick > at + BACK_WINDOW || c.snap.inv.selected != slot) {
            owner = null;
            return;
        }
        out.submit(Intent.of(owner).subPriority(-1).put(Channel.HOTBAR, back));
    }

    /** 这一 tick 正切回（上一次切锤出手之后、手上还是那把锤）：报 "sword"（只从剑切过去），否则 null */
    public String handClass(SkillContext c) {
        if (owner == null || c.snap.tick <= at || c.snap.tick > at + BACK_WINDOW || c.snap.inv.selected != slot) return null;
        return "sword";
    }

    /** 正切回时出手前那件的每 tick 分母，否则快照里的 */
    public float perTick(SkillContext c) {
        return handClass(c) != null ? backPerTick : c.self().attackPerTick;
    }

    /** 还有没切回的锤（测试） */
    boolean pending() {
        return owner != null;
    }
}
