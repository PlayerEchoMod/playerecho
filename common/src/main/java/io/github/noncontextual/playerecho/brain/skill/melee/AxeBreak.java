package io.github.noncontextual.playerecho.brain.skill.melee;

import io.github.noncontextual.playerecho.brain.core.ItemIds;

import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.IntentOwner;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.data.ProfParams;
import io.github.noncontextual.playerecho.brain.core.Purpose;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;
import io.github.noncontextual.playerecho.brain.skill.TierTable;
import io.github.noncontextual.playerecho.brain.skill.Triggers;

/**
 * 斧子破盾（docs/SKILLS.md §7.2 X、§4.7 AxeBreak 的档位做法）：破盾不看冷却。对手放下盾就 FAILURE，交回 MainSlot 重抽。
 * 档案没有 tier.axeBreak（共用段 = 旧"对手举盾就切斧"）：选斧，在用物品就先松右键、下一 tick 再砍。
 * 有档（1b）：档 0 只在主手已是斧时砍；档 1 先切斧、下一 tick 砍；档 2–3 本次以 sameTickProb 同 tick 切斧砍，否则同档 1。
 * B1a（docs/SKILLS.md §3.7.2）：门控看举盾动画（快照 raising，t − 2 帧），连续看见 ≥ r_judge tick 才出斧，r_judge 每次 start 从本兵 reaction 档抽。
 * 各档（含 L）都要求自己在对手头朝向的正面 180° 内：盾只挡这个范围，侧后方的斧击挡不住也就破不了盾（1b 实测：侧后方连砍每 4 tick 一下）。
 */
public final class AxeBreak extends MeleeSkill {
    private static final String REACT = "react", SAME_TICK = "sameTick", SWAPPED = "swapped";
    private final TierTable tiers, reaction;
    private final Triggers log;
    /**
     * B1a 的判断性反应按"一次举盾"锁存（b1fix）：第一次看见这名对手举盾时抽 r_judge，举盾看见满 r_judge tick 之前门控为假。
     * 0.4.0 门控在看见举盾那一 tick 就为真，MainSlot 随即按举盾桶丢掉正在进行的剑出手（换到 AxeBreak 再等反应）：
     * 反应还没过就放弃了出手，对手举盾 2–3 tick 就放下时剑出手白白重来一次（剑出手间隔变长的来源之一）。−1 = 没锁存
     */
    private int latchTarget = -1, latchReact = -1;
    /** 锁存所属的那次举盾的开始 tick（tick − raiseTicks）：同一名对手放下再举也重新抽，哪怕中间没调 ready 看到放下 */
    private long latchStart = Long.MIN_VALUE;
    /** C6：本次举盾掷出的"切不切斧"（锁到这次举盾结束） */
    private boolean latchDecide;
    /** C6：本次举盾上次掷"切不切斧"时已看见的 tick；对手一直举着盾时每 decideEvery tick 再掷一次（不然一直举盾等于无敌） */
    private int latchRolledAt;
    /** F5b：本次举盾第一次掷时已看见的 tick（重掷的概率按从这里起撑过的整 decideEvery 段数翻倍） */
    private int latchFirstAt;

    /** 共用段（没有档位表） */
    public AxeBreak(ProfParams aim) {
        this(aim, null, null, null);
    }

    /** 1b 写法：反应读 axeBreak 档里的 react、门控看格挡生效（单元测试桩用） */
    public AxeBreak(ProfParams aim, TierTable tiers, Triggers log) {
        this(aim, tiers, log, null);
    }

    /** reaction = 本兵 reaction 档的参数表（B1a）；null 时退回 axeBreak 档里的 react（1b，测试用） */
    public AxeBreak(ProfParams aim, TierTable tiers, Triggers log, TierTable reaction) {
        super(aim);
        this.tiers = tiers;
        this.log = log;
        this.reaction = reaction;
    }

    @Override
    public String id() {
        return "axeBreak";
    }

    /** 本兵的档；没有档位表或档案没写为 −1（共用段） */
    private int tier(SkillContext c) {
        return tiers == null ? -1 : (int) c.habit.required("tier.axeBreak");
    }

    @Override
    public boolean ready(SkillContext c) {
        Snapshot.EnemyView t = c.target();
        int tier = tier(c);
        boolean b1 = tier >= 0 && reaction != null;
        boolean shield = b1 ? t != null && raised(t, c.habit) : t != null && t.blocking;
        if (b1 && !reacted(c, shield)) return false;
        // hotbar_v2 §1：斧看整个背包，只在背包主区的由统一前奏（moveItem）取上快捷栏（11-07：改前只认快捷栏，将军的斧在背包时永远不可行）
        if (!shield || !t.visible || c.snap.inv.slotOf(ItemIds.AXE) < 0 && !c.snap.inv.where(ItemIds.AXE).pack() || TechniqueSkill.behindAngle(c) > 90) return false;
        return tier != 0 || "axe".equals(c.self().mainHandClass);
    }

    /**
     * 看得见的举盾算不算在格挡（AC-VEX-1）：本档 axeBreak 表写了 leakTrust 且这名对手的盾已连续漏了 ≥ leakTrust 次（{@link Snapshot.EnemyView#shieldLeaks}）
     * 就不算；没写 leakTrust 的档照旧按举盾动画。举盾桶（MainSlot）与本技能门控共用
     */
    public boolean raised(Snapshot.EnemyView t, io.github.noncontextual.playerecho.brain.data.HabitView h) {
        if (t == null || !t.raising) return false;
        if (tiers == null || t.shieldLeaks <= 0) return true;
        double x = h.required("tier.axeBreak");
        if (x < 0) return true;
        // 按整数档取（不插值）：leakTrust 只写在档 3，2.x 的浮点档不认
        ProfParams p = tiers.at((int) Math.min(3, Math.floor(x)));
        double trust = p == null ? Double.NaN : p.num("leakTrust", Double.NaN);
        return Double.isNaN(trust) || t.shieldLeaks < trust;
    }

    /** 这次举盾已看见满本次锁存的 r_judge tick；没在举盾就清掉锁存 */
    private boolean reacted(SkillContext c, boolean raising) {
        Snapshot.EnemyView t = c.target();
        if (!raising) {
            if (latchTarget >= 0) io.github.noncontextual.playerecho.brain.core.AttentionQueue.clear(c.snap.attention, "shield:" + latchTarget);
            latchReact = -1;
            return false;
        }
        long start = c.snap.tick - seen(t);
        if (latchReact < 0 || latchTarget != t.id || latchStart != start) {
            latchStart = start;
            ProfParams rp = io.github.noncontextual.playerecho.brain.skill.TierLerp.at(reaction, c.habit.required("tier.reaction"));
            latchReact = rp == null ? 0 : (int) Math.max(0, Math.round(rp.dist("judge").sample(c.rng)));
            latchReact += io.github.noncontextual.playerecho.brain.core.AttentionQueue.extra(c.snap.attention, "shield:" + t.id, c.snap.tick + latchReact); // ATTN1211
            latchTarget = t.id;
            latchFirstAt = latchRolledAt = seen(t);
            latchDecide = decide(c, 0);
        } else if (!latchDecide && seen(t) - latchRolledAt >= decideEvery(c)) {
            latchDecide = decide(c, (seen(t) - latchFirstAt) / decideEvery(c));
            latchRolledAt = seen(t);
        }
        return latchDecide && seen(t) > latchReact;
    }

    /** 对手一直举着盾时隔多少 tick 再掷一次切不切斧（档表 decideEvery） */
    private int decideEvery(SkillContext c) {
        double x = c.habit.required("tier.axeBreak");
        ProfParams p = x < 0 || tiers == null ? null : tiers.at((int) Math.min(3, Math.floor(x)));
        return (int) Math.max(1, p == null ? 20 : p.need("decideEvery"));
    }

    /**
     * C6：这次举盾切不切斧，每次举盾只掷一次（档表 decideBase）；完全体（tier.perfect）恒切；档表没写 decideBase（共用段 / 旧档）照旧恒切。
     * F5b（design/shield_axe_093.md）：对手这次举盾每多撑一个 decideEvery 段，重掷的概率 × decideGrowth（上限 1）；第一次仍是 decideBase
     */
    private boolean decide(SkillContext c, int held) {
        if (io.github.noncontextual.playerecho.brain.data.Perfect.on(c.habit) || tiers == null) return true;
        double x = c.habit.required("tier.axeBreak");
        ProfParams p = x < 0 ? null : tiers.at((int) Math.min(3, Math.floor(x)));
        double base = p == null ? Double.NaN : p.num("decideBase", Double.NaN);
        return Double.isNaN(base) || c.rng.nextDouble() < decideProb(base, p.need("decideGrowth"), held);
    }

    /** F5b：撑过 held 个 decideEvery 段后的切斧概率 = decideBase × growth^held，截到 [0, 1] */
    static double decideProb(double base, double growth, int held) {
        return Math.min(1, Math.max(0, base * Math.pow(growth, held)));
    }

    /** 招式物品（hotbar_v2 §2）：快捷栏没斧、背包主区有 → Brain 的统一前奏先取上来（取物那一 tick 不跑本技能） */
    @Override
    public String moveItem(SkillContext c) {
        return io.github.noncontextual.playerecho.brain.control.Fetch.need(c.snap, ItemIds.AXE);
    }

    @Override
    public Status tick(SkillRun r, SkillContext c, IntentSink out) {
        observeAttack(c);
        if (!ready(c)) return Status.FAILURE;
        if (c.snap.inv.slotOf(ItemIds.AXE) < 0) {
            // 斧还在背包：等统一前奏取上来（选中那一 tick 前奏还没问过本技能）
            r.plannedAttack = IntentOwner.NO_PLAN;
            return Status.RUNNING;
        }
        Snapshot.EnemyView t = c.target();
        boolean tiered = r.has(REACT);
        // 第一次看见举盾那一 tick 是反应的第 0 tick（§3.7.2：2 + r_judge + 1）；1b 测试桩照旧按"连续举盾 ≥ r"
        if (tiered && (reaction != null ? seen(t) <= r.param(REACT) : seen(t) < r.param(REACT))) {
            // 还没反应过来：看到举盾到决定出斧的判断性反应
            r.plannedAttack = IntentOwner.NO_PLAN;
            return Status.RUNNING;
        }
        r.plannedAttack = c.snap.tick;
        trackTarget(r, c, out);
        if (c.self().usingItem) {
            hold(r, ItemIds.AXE, out);
            releaseUse(r, out);
            return Status.RUNNING;
        }
        boolean axeInHand = "axe".equals(c.self().mainHandClass);
        if (tiered && r.param(SAME_TICK) == 0 && !axeInHand) {
            // 档 1（或本次没做到同 tick）：这一 tick 只切斧，下一 tick 砍
            hold(r, ItemIds.AXE, out);
            r.param(SWAPPED, 1);
            return Status.RUNNING;
        }
        if (!aimed(r, c)) {
            hold(r, ItemIds.AXE, out);
            return Status.RUNNING;
        }
        strike(r, c, ItemIds.AXE, out);
        if (tiered && log != null) {
            log.pending(!axeInHand ? "axeBreak:sameTick" : r.has(SWAPPED) ? "axeBreak:swapThenHit" : "axeBreak:held");
            log.sample("axeBreak.reactTicks", seen(t));
        }
        return Status.SUCCESS;
    }

    /** 破盾不抽 k：不等冷却。有档时抽反应 r 与本次是否同 tick 切斧 */
    @Override
    public SkillRun start(SkillContext c) {
        SkillRun r = new SkillRun(this, Purpose.ATTACK, Band.MAIN, c.regOrder, c.snap.tick, null);
        claimFootwork();
        int tier = tier(c);
        ProfParams p = tier >= 0 ? io.github.noncontextual.playerecho.brain.skill.TierLerp.at(tiers, c.habit.required("tier.axeBreak")) : null;
        if (p != null) {
            // B1a：反应已在门控里按这次举盾锁存（ready 为真时已过反应）；没有 reaction 表的 1b 测试桩照旧按档里的 react
            if (reaction != null) r.param(REACT, Math.max(0, latchReact));
            else r.param(REACT, has(p, "react") ? Math.max(0, Math.round(p.dist("react").sample(c.rng))) : 0);
            double same = has(p, "sameTickProb") ? p.dist("sameTickProb").sample(c.rng) : 0;
            // 0.9.3 F2：档 3 同 tick 率降到 0.85，完全体照旧每次同 tick（照常抽，不动随机序列）
            r.param(SAME_TICK, has(p, "sameTickProb") && io.github.noncontextual.playerecho.brain.data.Perfect.on(c.habit) ? 1 : same);
        }
        return r;
    }

    /** 已连续看见举盾的 tick 数：B1a 起数举盾动画（t − 2 帧），1b 测试桩数格挡生效 */
    private int seen(Snapshot.EnemyView t) {
        return reaction != null ? t.raiseTicks : t.blockingTicks;
    }

    private static boolean has(ProfParams p, String key) {
        try {
            p.dist(key);
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }
}
