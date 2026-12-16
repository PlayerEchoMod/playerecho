package io.github.noncontextual.playerecho.brain.skill.melee;

import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.Angles;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Aim;
import io.github.noncontextual.playerecho.brain.core.AttackAtom;
import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.Button;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Mechanics;
import io.github.noncontextual.playerecho.brain.core.Range;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.core.Dist;
import io.github.noncontextual.playerecho.brain.data.ProfParams;
import io.github.noncontextual.playerecho.brain.skill.Interruptibility;
import io.github.noncontextual.playerecho.brain.core.Purpose;
import io.github.noncontextual.playerecho.brain.skill.Skill;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;

import java.util.Set;

/**
 * 触及内近战出手技能的共用部分（docs/SKILLS.md §7.2 C / S / X、§11.1）。只在 MainSlot 判定"在触及内、看得见"时被 tick；
 * 出手捆一律带 HOTBAR = 武器 [U5]，不出手的 tick 单独申请 HOTBAR。
 */
public abstract class MeleeSkill implements Skill {
    /** 触及外继续 / 机会候选的距离上限（格） */
    public static final double OUTSIDE_RANGE = 6;
    /** SkillRun 参数：本次出手的 k */
    public static final String K = "k";
    private static final Range REACH = new Range(0, 3.0);

    /** aim 技能当前档（leadTicks） */
    protected final ProfParams aim;

    protected MeleeSkill(ProfParams aim) {
        this.aim = aim;
    }

    @Override
    public Set<Purpose> purposes() {
        return Set.of(Purpose.ATTACK);
    }

    @Override
    public double suitability(SkillContext c) {
        return ready(c) ? 1 : 0;
    }

    @Override
    public Range effectiveRange(SkillContext c) {
        return REACH;
    }

    /** 抽本次出手的 k（§7.2 C 下方）：本兵有 attack.clickK.&lt;武器&gt; 时按它抽，否则不抽（按 cooldownTarget 出手，共用段原写法） */
    @Override
    public SkillRun start(SkillContext c) {
        SkillRun r = new SkillRun(this, Purpose.ATTACK, Band.MAIN, c.regOrder, c.snap.tick, null);
        Dist k = drawsClickK(c) ? c.habit.dist("attack.clickK." + weaponClass(c)) : null;
        if (k != null) r.param(K, Math.max(1, Math.round(k.sample(c.rng))));
        if (next != null && r.has(K)) next.set((long) r.param(K), c.snap.tick);
        claimFootwork();
        return r;
    }

    /** 本兵共用的"下一击"（宿主分配；null = 不记） */
    protected NextHit next;

    public MeleeSkill share(NextHit next) {
        this.next = next;
        return this;
    }

    /** 本兵共用的剑切破甲锤状态（0.9.3 F4，宿主分配；null = 不切） */
    protected BreachSwap breach;

    public MeleeSkill breach(BreachSwap b) {
        this.breach = b;
        return this;
    }

    /** F4：上一次切锤出手后的下一 tick 切回剑（主技能槽每 tick 调） */
    @Override
    public void afterStrike(SkillContext c, IntentSink out) {
        if (breach != null) breach.settle(c, out);
    }

    /** F4：正切回剑的那一 tick 报 "sword"（选招的武器桶、跳劈命中后节奏照剑算） */
    @Override
    public String handClass(SkillContext c) {
        return breach == null ? null : breach.handClass(c);
    }

    /** 手上那件的类别：切回剑途中按剑算（{@link #handClass}），否则照快照 */
    protected String heldClass(SkillContext c) {
        String h = handClass(c);
        return h != null ? h : c.self().mainHandClass;
    }

    /** 满冷却的每 tick 分母：切回剑的那一 tick 快照里是锤的攻速（属性下一 tick 才换回），按出手前那件算（F4） */
    protected float perTick(SkillContext c) {
        return breach == null ? c.self().attackPerTick : breach.perTick(c);
    }

    /** 本兵共用的近战走位状态（R4-10，宿主分配；null = 不分打法走位，改前行为） */
    protected Footwork footwork;

    public MeleeSkill footwork(Footwork f) {
        this.footwork = f;
        return this;
    }

    /** 被 MainSlot 选中开始：之后的走位按本技能的打法，直到选中别的（start 里调；不经 MeleeSkill.start 的子类自己调） */
    protected final void claimFootwork() {
        if (footwork != null) footwork.started(id());
    }

    /**
     * 这次出手按习惯 attack.clickK 抽 k（暴击接档表 cooldownDelay 后不抽，tier_table_mapping 协调者裁决 #1）。
     * tier.swing 为 3（完美体）不抽：冷却满就出手（vexbot_mpr_1116 §3.3 PlainHit 实测：抽 clickK 时两刀间隔中位 15 tick，机制下限 13）；档 0–2 照录像的人手分布
     */
    protected boolean drawsClickK(SkillContext c) {
        return io.github.noncontextual.playerecho.brain.skill.Proficiency.tier(c.habit, "swing") < 3;
    }

    /** 档表里这个键的分布；没有这个键（共用段等）为 null */
    protected static Dist distOrNull(ProfParams p, String key) {
        if (p == null) return null;
        try {
            return p.dist(key);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /**
     * 离这次出手还有几 tick（≤ 0 = 该出手了）：抽了 k 时 = k − (sinceSwing + 1)，下一 tick HEAD 出手时距上次挥手正好 k；
     * 没抽 k 时 = 冷却到 cooldownTarget 的 tick 数
     */
    protected static int ticksToClick(SkillRun r, SkillContext c) {
        if (!r.has(K)) return ticksToReady(c);
        return (int) r.param(K) - (c.self().sinceSwing + 1);
    }

    @Override
    public Interruptibility interruptibility(SkillRun r) {
        return Interruptibility.ANY;
    }

    /** 普通近战优先现有剑；没有剑的锤兵保留原类别偏好和缺货回退。空战锤击另由空战控制器选锤。 */
    protected static String weapon(SkillContext c) {
        return weapon(sel -> c.snap.inv.slotOf(sel) >= 0, c.habit);
    }

    /** 同上，不读快照：onHotbar = 快捷栏有没有这个类别选择器（#sword / #axe / #mace）。出生时手持哪格也问这一处（SoldierEquipment.equip） */
    public static String weapon(java.util.function.Predicate<String> onHotbar, io.github.noncontextual.playerecho.brain.data.HabitView habit) {
        if (onHotbar.test(ItemIds.SWORD)) return ItemIds.SWORD;
        if (onHotbar.test(ItemIds.MACE)) {
            // I8：本兵地面武器缺货时去掉缺货的、剩下的归一（MaceKit.groundWeapon）
            String pick=io.github.noncontextual.playerecho.brain.skill.MaceKit.groundWeapon(habit,onHotbar.test(ItemIds.AXE),onHotbar.test(ItemIds.MACE),onHotbar.test(ItemIds.SWORD));
            if(pick!=null)return switch(pick){case "mace"->ItemIds.MACE;case "sword"->ItemIds.SWORD;default->ItemIds.AXE;};
        }
        if(onHotbar.test(ItemIds.AXE))return ItemIds.AXE;
        return onHotbar.test(ItemIds.MACE) ? ItemIds.MACE : null;
    }

    /** 近战组出手要用的那件（类别选择器 #sword / #axe / #mace；都没有为 null）：Engage 地面组的准备段先拿好它（S4） */
    public static String mainWeapon(SkillContext c) {
        return weapon(c);
    }

    /** 主武器的类别名（attack.clickK.&lt;武器&gt;），没有武器按剑 */
    protected static String weaponClass(SkillContext c) {
        return ItemIds.MACE.equals(weapon(c))?"mace":ItemIds.AXE.equals(weapon(c)) ? "axe" : "sword";
    }

    protected static float readyAt(SkillContext c) {
        return (float) c.habit.required("cooldownTarget");
    }

    /** 冷却到 cooldownTarget 还要几 tick（END 读到的进度就是下一 tick HEAD 出手时的进度） */
    protected static int ticksToReady(SkillContext c) {
        Snapshot.SelfView s = c.self();
        return Mechanics.ticksToReady(s.attackProgress, s.attackPerTick, readyAt(c));
    }

    /** 按延迟与提前量外推瞄准点。 */
    protected Vec3 aimPoint(SkillContext c) {
        Snapshot.EnemyView t = c.target();
        return AimTrack.predictedPoint(c, t, aim.need("leadTicks"));
    }

    /** 出手与持续跟踪共用 AimModel 的视觉修正。 */
    protected void trackTarget(SkillRun r, SkillContext c, IntentSink out) {
        out.submit(Intent.of(r).put(Channel.LOOK, AimTrack.track(c, aimPoint(c), aim.need("leadTicks"))));
    }

    /** SkillRun 参数：本次出手等准星的耐心（tick）与已等的 tick */
    private static final String PATIENCE = "aimPatience", WAITED = "aimWaited";
    /** 等准星的耐心范围（tick，均匀整数）与等够之后仍肯出手的最大偏角（度） */
    static final int PATIENCE_LO = 1, PATIENCE_HI = 3;
    static final double GIVE_UP_CONE = 40;

    /**
     * 该出手时准星算不算对上了（b1fix，docs/SKILLS.md §3.7.3 出手时机）：服务端准星落在画出来的碰撞箱上（crosshair）当然算；
     * 否则按兵自己看到的：当前朝向与瞄准点（延迟视图外推到画出来的位置）的夹角不超过对手碰撞箱的角半径就出手，打没打中由原版准星定（可能打空）；
     * 都不满足时最多再等本次抽到的耐心 tick 数，等够了只要偏角 ≤ GIVE_UP_CONE 也出手。真人按节奏点，准星大致在人身上就点，
     * 不会像触发器一样等到准星精确落在碰撞箱上（0.4.0 剑出手间隔中位 29 tick 的原因之一）。
     */
    protected boolean aimed(SkillRun r, SkillContext c) {
        boolean ok = aimedGate(r, c);
        if (ClickProbe.on && footwork != null) probe(r, c, ok);
        return ok;
    }

    private boolean aimedGate(SkillRun r, SkillContext c) {
        Snapshot.EnemyView t = c.target();
        if (t.allyInCrosshair) return false;
        // C8' Q3：准星落在触及内另一名允许打的敌人身上也照点（原版打到准星下那名，之后 XHAIR 考虑换目标）
        if (AttackAtom.aimed(t)) return true;
        if (!t.inReach) return false;
        // 档 3 只在准星落在画出来的碰撞箱上（且在触及内）时点（design/sword_edge.md §2）：容差路与耐心路的点击在触及边缘按射线算出了 3.0、或准星偏在箱外，全是点空
        if (!blindClick(c)) return false;
        double err = perceivedError(c);
        // F6c：容差路按兵看到的碰撞箱判（当前朝向的准星落在外推后的箱子上），不再是以贴边瞄点为圆心、整箱角半径的圆；耐心路照旧
        if (AimTrack.onBox(c, aimPoint(c), aim.need("leadTicks"))) return true;
        if (!r.has(PATIENCE)) r.param(PATIENCE, PATIENCE_LO + c.rng.nextInt(PATIENCE_HI - PATIENCE_LO + 1));
        double waited = (r.has(WAITED) ? r.param(WAITED) : 0) + 1;
        r.param(WAITED, waited);
        return waited > r.param(PATIENCE) && err <= GIVE_UP_CONE;
    }

    /** 磁带 K 行（ClickProbe）：这一次 aimed 走的是哪条路与读数；不消耗随机数、不写 SkillRun */
    private void probe(SkillRun r, SkillContext c, boolean ok) {
        Snapshot.EnemyView t = c.target();
        double lead = aim.need("leadTicks");
        Vec3 at = aimPoint(c);
        boolean box = AimTrack.onBox(c, at, lead);
        char path = !ok ? 'N' : t.crosshair ? 'X' : t.enemyInCrosshair ? 'E' : box ? 'B' : 'P';
        footwork.probe.record(c.snap.tick, id(), path, perceivedError(c), tolerance(c.self(), t), box,
                r.has(WAITED) ? (int) r.param(WAITED) : -1, r.has(PATIENCE) ? (int) r.param(PATIENCE) : -1,
                AimTrack.predictedFeet(c, t, lead), at);
    }

    /**
     * 本兵准星不在目标上时还肯不肯按「大致在人身上」点（容差路 / 耐心路，design/sword_edge.md §2）：aim 档表 blindClick，按 tier.aim 的整数档取
     * （门控取整数档，float_skill_design §2）。档 1 / 2 为 1，档 3 为 0；没有习惯或没有该档时照旧允许。
     */
    static boolean blindClick(SkillContext c) {
        if (c.habit == null) return true;
        var aim = io.github.noncontextual.playerecho.brain.data.ContentRegistry.get().skill("aim");
        int tier = (int) Math.floor(io.github.noncontextual.playerecho.brain.skill.TierLerp.x(c.habit, "aim", 2, aim.maxTier));
        ProfParams p = aim.tier(String.valueOf(tier));
        return p == null || p.need("blindClick") >= 0.5;
    }

    /** 兵看到的准星偏差（度）：当前朝向与看向瞄准点的朝向之差（yaw 取最短差，与 pitch 合成） */
    protected double perceivedError(SkillContext c) {
        Snapshot.SelfView s = c.self();
        Vec3 d = aimPoint(c).sub(s.eye);
        double yaw = Ballistics.yawTo(d.x(), d.z()), pitch = Ballistics.pitchTo(d.x(), d.y(), d.z());
        double dy = Angles.wrapWithOffset(yaw - s.yaw);
        return Math.hypot(dy, pitch - s.pitch);
    }

    /** 对手碰撞箱（半宽 0.3）在屏幕上的水平角半径：AimModel 视觉修正的容差（§3.7.3） */
    public static double tolerance(Snapshot.SelfView self, Snapshot.EnemyView t) {
        return Aim.angularRadius(0.3, Math.hypot(t.pos.x() - self.eye.x(), t.pos.z() - self.eye.z()));
    }

    protected static void hold(SkillRun r, String weapon, IntentSink out) {
        if (weapon != null) out.submit(Intent.of(r).put(Channel.HOTBAR, weapon));
    }

    /** 本兵这个技能的 attack 原子（atoms_framework §7.2）：出手经它交左键、看回报确认打中 */
    protected final AttackAtom attackAtom = new AttackAtom(null);

    /** 出手捆经 attack 原子：准星按兵看到的判定（调用前 aimed 已放行），触及按快照；前提不成立返回 false、不交左键 */
    protected boolean click(SkillRun r, SkillContext c, String weapon, IntentSink out) {
        return hit(r, c, weapon, out, Button.CLICK, AttackAtom.Basis.SEEN, 0);
    }

    /** 主力近战子类的出手：经 attack 原子；前提不成立（如触及外）只拿武器不点，与其他迁移点一致 */
    protected void strike(SkillRun r, SkillContext c, String weapon, IntentSink out) {
        if (!click(r, c, weapon, out) && weapon != null) out.submit(Intent.of(r).put(Channel.HOTBAR, weapon));
    }

    /**
     * 跳劈下落出手与疾跑一击出手（0.9.3 F4）：同 {@link #strike}，捆上的选格由 {@link BreachSwap#hand} 定——对钻石 / 下界合金甲的对手同 tick 切破甲锤，
     * 否则照拿 weapon。其余出手（tradeHit、pCrit、plainHit、kbDisplacement、跳劈落地的 D4 地面出手等）照旧拿剑
     */
    protected void strikeSwap(SkillRun r, SkillContext c, String weapon, IntentSink out) {
        Intent it = attackAtom.click(c.snap, r, c.target(), Button.CLICK, AttackAtom.Basis.SEEN);
        if (it == null) {
            if (weapon != null) out.submit(Intent.of(r).put(Channel.HOTBAR, weapon));
            return;
        }
        Object hand = breach == null ? weapon : breach.hand(r, c, weapon);
        if (hand != null) it.put(Channel.HOTBAR, hand);
        out.submit(it);
    }

    /** 出手捆经 attack 原子；button = Button.CLICK 或 Flick，subPriority ≠ 0 时加在捆上 */
    protected boolean hit(SkillRun r, SkillContext c, String weapon, IntentSink out, Object button, AttackAtom.Basis basis, int subPriority) {
        Intent it = attackAtom.click(c.snap, r, c.target(), button, basis);
        if (it == null) return false;
        if (subPriority != 0) it.subPriority(subPriority);
        if (weapon != null) it.put(Channel.HOTBAR, weapon);
        out.submit(it);
        return true;
    }

    /** 上一次出手的效果确认：技能每 tick 开头调 */
    protected void observeAttack(SkillContext c) {
        attackAtom.observe(c.snap);
    }

    /** SkillRun 参数：出手距离约束下最多往前走到哪一 tick */
    private static final String CLOSE_UNTIL = "closeUntil";

    /**
     * 出手距离约束（AC-1b-11，docs/SKILLS.md §4.7 出手距离约束）：本兵有 spacing.hitDistance 时，距离 &gt; d_hit + spacing.hitTolerance 就先往前走、
     * 不出手（也不起跳）；第一次被拦起最多走 spacing.closeTicks tick，之后照常出手（对手一直退的话不无限追）。没有这条习惯的档案不受影响
     */
    protected static boolean tooFar(SkillRun r, SkillContext c) {
        // 群聊 #8「攻击距离没 3 格」/ first_principles_1104 D4（11-04 实测：有约束时命中 眼→碰撞箱 最大 2.48、0 次 > 2.6）：
        // 出手门只看原版触及（inReach 已是延迟视图下 眼→碰撞箱 ≤ 触及）；d_hit 是真人"站多远"的结果分布，只决定够不着时往前走，不拦触及内的出手
        if (c.target().inReach) return false;
        double d = c.habit.num("spacing.hitDistance", Double.NaN);
        if (Double.isNaN(d) || c.target().dist <= d + c.habit.required("spacing.hitTolerance")) return false;
        if (!r.has(CLOSE_UNTIL)) r.param(CLOSE_UNTIL, c.snap.tick + c.habit.required("spacing.closeTicks"));
        return c.snap.tick < r.param(CLOSE_UNTIL);
    }

    /** 往前走一步（出手距离约束）；sprint = 同时按疾跑（疾跑一击要续上疾跑） */
    protected static void closeIn(SkillRun r, SkillContext c, IntentSink out, boolean sprint) {
        if (c.snap.combatDefendOnly) return;
        Snapshot.SelfView s = c.self();
        out.submit(Intent.of(r).put(Channel.MOVE_PLANAR, new io.github.noncontextual.playerecho.brain.core.Move(1, 0))
                .put(Channel.SPRINT, sprint && s.canSprint && !s.usingItem));
    }

    protected static void releaseUse(SkillRun r, IntentSink out) {
        out.submit(Intent.of(r).put(Channel.MOUSE_R, Button.RELEASE));
    }
}
