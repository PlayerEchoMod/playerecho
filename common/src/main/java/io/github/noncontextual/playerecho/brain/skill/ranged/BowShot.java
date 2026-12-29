package io.github.noncontextual.playerecho.brain.skill.ranged;

import io.github.noncontextual.playerecho.brain.skill.style.AttackUtility;
import io.github.noncontextual.playerecho.brain.skill.style.WeaponTrace.Projectile;
import io.github.noncontextual.playerecho.brain.skill.style.Footing;
import io.github.noncontextual.playerecho.brain.skill.style.FightStyle;

import io.github.noncontextual.playerecho.brain.core.Angles;

import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.data.Perfect;
import io.github.noncontextual.playerecho.brain.data.ProfParams;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.skill.*;
import io.github.noncontextual.playerecho.brain.skill.style.StyleDecl;

import java.util.ArrayDeque;

/**
 * 弓（design/pvp_skills_0806.md §5，参考 VexBot RangedController 的距离带 / 拉满 / 朝向门，另补提前量与空气阻力）。
 * <ul>
 * <li>触发：快捷栏或背包有弓、有箭，目标看得见，距离 &gt; 切近战线（{@link #meleeZone}：本兵习惯 bow.meleeWithin + 逼近提前、回弓滞回，
 *   design/bow_switch_habit_1203.md）；切近战线–standWithin 站住射，
 *   standWithin–maxRange 边追边射（追 chaseTicks 再停下拉弓）。只跟随防守（combatDefendOnly）时不射：命令为攻击 / 交战才生效。</li>
 * <li>执行：切弓（快捷栏数字键；只在背包里时 invTxn 换到快捷栏）→ 按住右键 ≥ fullDraw tick（满弓）→ 瞄准点 = 目标身体中点 + 位置差分速度 ×
 *   （视图延迟 + 输入延迟 + 飞行时间），按原版箭弹道（Ballistics.arrowAim）求俯仰；水平朝向误差 ≤ yawTol（档 3 另要俯仰 ≤ pitchTol）才松手。</li>
 * <li>效果：弓的 USED 统计上升或箭数减少 → DONE；confirmTicks 内都没有 → FAILED。蓄力中目标丢失 / 进近战距离 → 切回原格再松右键（换格先清掉在用的弓，
 *   原版不出箭）→ PREMISE_LOST。</li>
 * <li>对着举起的盾不射（0.9.3 F1，11-11 修订）：目标正对自己举着盾（{@link ShieldFront#raisedAt}）时，远处（&gt; shieldDrawRange）照常预拉，近处或退避期里不开拉
 *   （ready 假，本 tick 交接近原子：远了接近、近了近战）；拉满后按 {@link ShieldHold} 拿住等盾放下再放，拿满本发的 shieldHold 盾还举着就切回原格收弓
 *   （不出箭）→ PREMISE_LOST("shieldHold")，并对这名目标退避同样的 tick 不预拉。</li>
 * </ul>
 * 视角走 LOOK（AimModel），不读服务端速度；只在被盾挡着拿住时抽数（ShieldHold，平时不动本兵的随机流）。挂载式技能：start 不用。
 * 弓打法（v3_contracts §1.6）：本类就是 FIGHT 下的弓打法，偏好 / 档 / 情境修正见 StyleDecl.BOW，可行性 = ready()。
 */
public final class BowShot extends DrawShot implements FightStyle.Shooting {
    /** 射一箭的结果（诊断 / GameTest）；命中不在这里，由宿主看目标受伤 */
    public interface Listener {
        void shot(long tick, AtomResult result);

        Listener NONE = (tick, result) -> {};
    }

    /** 距离分档：MELEE ≤ meleeWithin 收弓；STAND 站住射；CHASE 边追边射；OUT 超出射程不射 */
    public enum Zone { MELEE, STAND, CHASE, OUT }

    private static final int IDLE = 0, FETCH = 1, DRAW = 2, SENT = 3;

    private final TierTable tiers;
    private final Listener listener;
    private final Track track = new Track();
    private final Track verticalTrack = new Track();
    private final ShieldHold shield = new ShieldHold();
    private final ShieldTiming shieldTiming = new ShieldTiming();
    private final ShieldHold allyHold = new ShieldHold();
    private boolean allyBlocked, mountedFire;
    private int allyTarget = Integer.MIN_VALUE;
    private long allyRecheck;
    private int phase, back = -1;
    private ShotReceipt receipt;
    private int fetchFails;
    private long walkUntil = Long.MIN_VALUE / 2, fetchAfter = Long.MIN_VALUE / 2, holdTick = Long.MIN_VALUE / 2, engagedTick = Long.MIN_VALUE / 2;
    private long drawStartedAt, aimOkAt;
    /** 射后挪位（design/bow_shift_1211.md）：到 shiftUntil 前不开拉，按 (shiftF, shiftS) 走；shiftSide 记上次的侧向，drawStrafe 本轮拉弓时是否沿侧向横移 */
    private long shiftUntil = Long.MIN_VALUE / 2;
    private int shiftF, shiftS, shiftSide = 1;
    private boolean shiftHop, drawStrafe;
    private int meleeTarget = Integer.MIN_VALUE;
    private long meleeSeen, observed = Long.MIN_VALUE;
    /** 近战中的目标第一次够不到的 tick（−1 = 没在等）：够不到要持续 bow.reachPatience 才收近战掏弓 */
    private long outSince = -1;
    private io.github.noncontextual.playerecho.brain.control.Fetch fetch;
    private int shots, cancels, fails, shieldAways;
    /** 最近一次算出的瞄准解 {yaw, pitch, 飞行 tick}（诊断） */
    private double[] solution;

    public BowShot(TierTable tiers) {
        this(tiers, Listener.NONE);
    }

    public BowShot(TierTable tiers, Listener listener) {
        this.tiers = tiers;
        this.listener = listener == null ? Listener.NONE : listener;
    }

    @Override int slots(Snapshot s) {
        return s.inv.bowSlot >= 0 && s.inv.arrows > 0 && s.self.cooldownTicks(ItemIds.BOW) == 0
                && (!s.self.usingItem || ItemUse.active(s, s.inv.bowSlot, ItemIds.BOW)) ? 1 << s.inv.bowSlot : 0;
    }

    @Override boolean available(SkillContext c) {
        var p = params(c.habit);
        return p != null && phase != FETCH && phase != SENT && (c.snap.host.shots != null || c.target().dist <= p.need("maxRange"))
                && !retrying(c, c.target());
    }

    @Override AttackUtility.Shot estimate(SkillContext c, int slot) {
        var p = params(c.habit);
        if (c.snap.host.shots != null) return AttackUtility.bow(c.snap);
        return AttackUtility.bow(c.snap, shotIn(c.snap, c.habit, p), p.need("fullDraw") + p.need("inputLag"), openKeep(c));
    }

    @Override double cost(Snapshot s, int slot) {
        return s.inv.freeArrow ? 0 : ItemValue.consumeCost("ARROW", s.inv.arrows);
    }

    @Override public double followUp(SkillContext c, Footing.Scene scene) {
        if (phase != IDLE || !ready(c) || retrying(c, c.target())) return 0;
        return estimate(c, c.snap.inv.bowSlot).follow(c.snap, scene);
    }

    @Override public String id() { return "bowShot"; }
    @Override public boolean supportsMountedFire() { return true; }
    @Override public boolean maintains(SkillContext c) {
        return c.self().firingFromSeat() && phase == DRAW || phase == SENT && (c.self().firingFromSeat() || c.snap.steeringOnly);
    }
    @Override public io.github.noncontextual.playerecho.brain.core.Need serves() {
        return io.github.noncontextual.playerecho.brain.core.Need.FIGHT;
    }
    /**
     * 打法可行性（道具与几何作手段）：前提成立（有档、目标看得见、不是只自卫、有弓有箭、没在滑翔 / 骑乘 / 逃生、弓不在冷却）且在站射 / 追射距离带。
     * 改前恒真；只有需要层可行性读它（任一服务 FIGHT 的挂载可行即可行），同视图的 engage 挂载（MainSlot.ready 恒真、门是弓的门的子集）照旧可行，结果不变
     */
    @Override
    public boolean ready(SkillContext c) {
        if (c.snap.steeringOnly) return false;
        Snapshot.EnemyView e = c.target();
        ProfParams p = params(c.habit);
        if (premise(c.snap, e, p) != null) return false;
        if (Perfect.on(c.habit)) {
            return estimate(c, c.snap.inv.bowSlot).keep() > 0;
        } else {
            Zone z = meleeZone(c, e, p);
            if (z != Zone.STAND && z != Zone.CHASE) return false;
        }
        // F1：盾正对着举着时近处 / 退避期里不开拉（远处可以预拉；已在拉的这一发照常可行，拉满后拿住等盾放下）
        return phase == DRAW || !shield.blocksStart(c.snap.tick, e.id, ShieldFront.raisedAt(e, c.self().pos), e.dist, p)
                || prepareForOpening(c, e, p) || waitingForWindow(c, e, p);
    }

    /** 放弃拉弓后（backoff_audit_1207 §6.7 a12）：同一目标、双方都没挪出两格一档时按 chaseTicks 半衰期再拉 */
    private static boolean retrying(SkillContext c, Snapshot.EnemyView e) {
        return c.fails != null && !c.fails.worth(AtomFailMemory.Kind.SKILL, RETRY_KEY, retryPremise(c.snap, e), (int) c.snap.tick, AtomFailMemory.RETRY_COST);
    }

    static final long RETRY_KEY = AtomFailMemory.key("bow");

    static long retryPremise(Snapshot s, Snapshot.EnemyView e) {
        return AtomFailMemory.sig(e.id, (long) Math.floor(e.pos.x() / 2), (long) Math.floor(e.pos.z() / 2),
                (long) Math.floor(s.self.pos.x() / 2), (long) Math.floor(s.self.pos.z() / 2));
    }

    /** 完全体的瞄准：弓、弩共用这一份看到的走法 */
    public final ShotLead lead = new ShotLead();

    /** 宿主填完本帧侧翼后更新一次，候选轮询只读。 */
    public void observe(Snapshot s, HabitView habit) {
        if (mountedFire && !s.self.mountedFire) forceEnd(s);
        mountedFire = s.self.mountedFire;
        if (observed == s.tick) return;
        observed = s.tick;
        observeShield(s);
        var e = s.target();
        if (habit != null && Perfect.on(habit)) {
            s.host.shots = lead;
            if (e != null) e.observedShieldDuration = shieldTiming.duration(e.id);
            for (var enemy : s.locatedEnemies()) ArrowProfile.observeArrow(enemy);
            if (s.inv.arms != null) io.github.noncontextual.playerecho.brain.skill.melee.Arms.main(s, habit);
            if (s.host.bow == null && (s.inv.bowSlot >= 0 || s.inv.bowInv >= 0) && s.inv.arrows > 0)
                s.host.bow = ArrowProfile.PLAIN;
            if (e != null && e.visible) lead.observe(s);
        }
        if (e == null || !e.visible || s.inv.bowSlot < 0 && s.inv.bowInv < 0) return;
        track.add(e.id, s.tick - e.viewDelay, e.pos);
        if (s.self.firingFromSeat() || s.host.shots != null) return;
        ProfParams p = params(habit);
        if (p == null) return;
        if (band(s, habit, e, p) == Zone.MELEE) outSince = -1;
        else {
            if (outSince < 0 || outSince > s.tick) outSince = s.tick;
            if (!latched(s, e, p) || s.tick - outSince >= habit.required("bow.reachPatience")) {
                meleeTarget = Integer.MIN_VALUE;
                outSince = -1;
                return;
            }
        }
        meleeTarget = e.id;
        meleeSeen = s.tick;
    }

    private void observeShield(Snapshot s) {
        Snapshot.EnemyView e = s.target();
        if (s.inv.bowSlot < 0 && s.inv.bowInv < 0 && s.host.crossbow == null || e == null) {
            shieldTiming.forget();
            return;
        }
        if (!e.visible || e.shieldFrame == Long.MIN_VALUE || !ShieldFront.inFront(e, s.self.pos)) {
            shieldTiming.unseen(e.id, s.tick);
            return;
        }
        shieldTiming.observe(e.id, e.shieldFrame, e.raising);
    }

    private boolean waitingForWindow(SkillContext c, Snapshot.EnemyView e, ProfParams p) {
        return tier(c.habit) == 3 && e.dist > p.need("shieldDrawRange") && ShieldFront.inFront(e, c.self().pos)
                && shieldTiming.deferDraw(e.id, c.snap.tick, p.need("fullDraw") + 2, e.raising);
    }

    private boolean prepareForOpening(SkillContext c, Snapshot.EnemyView e, ProfParams p) {
        return tier(c.habit) == 3 && e.dist > p.need("shieldDrawRange")
                && shieldTiming.openingSoon(e.id, c.snap.tick, p.need("fullDraw") + 2);
    }

    @Override public double preference(HabitView h) { return StyleDecl.BOW.preference(h); }
    @Override public boolean holdsSelection(SkillContext c) { return (phase == DRAW || phase == SENT) && (c == null || c.snap.host.shots == null); }
    @Override public int tier(HabitView h) { return StyleDecl.BOW.tier(h); }

    double openKeep(SkillContext c) {
        ProfParams p = params(c.habit);
        return p == null ? 1 : openKeep(c, shotIn(c.snap, c.habit, p));
    }

    /** 刚放弃过、局面也没变的那次重拉不算做得了（{@link #retrying}） */
    @Override
    public boolean feasible(SkillContext c) {
        return ready(c) && !retrying(c, c.target());
    }

    @Override
    public double value(SkillContext c) {
        if (c.target() == null || params(c.habit) == null) return Double.NaN;
        return estimate(c, c.snap.inv.bowSlot).worth(c.snap, io.github.noncontextual.playerecho.brain.skill.Skill.tierFactor(tier(c.habit)), cost(c.snap, c.snap.inv.bowSlot));
    }

    /** 到箭出手还要的 tick（hotbar_lru_1207 §8 的 T） */
    static double shotIn(Snapshot s, HabitView h, ProfParams p) {
        double full = p.need("fullDraw");
        return p.need("inputLag") + (s.inv.bowSlot < 0 ? io.github.noncontextual.playerecho.brain.control.Fetch.ticks(h) : 0)
                + ItemUse.remaining(s, s.inv.bowSlot, ItemIds.BOW, full);
    }
    /** 追射的"追"与收手的 tick（没在拉弓）走共用接近原子的整棵分支（legacy_migration AI 助手定：弓追射复用共用接近原子；原旧近战段在这些 tick 跑） */
    private io.github.noncontextual.playerecho.brain.skill.style.Approach approach;

    public BowShot approach(io.github.noncontextual.playerecho.brain.skill.style.Approach a) {
        approach = a;
        return this;
    }

    private void chase(SkillRun r, SkillContext c) {
        if (!c.self().firingFromSeat() && approach != null) approach.full(r, c, this);
    }
    @Override public SkillRun start(SkillContext c) { throw new UnsupportedOperationException("mounted"); }
    /** 本 tick 在站着拉弓 / 等箭射出 / 开背包取弓：旧近战段与命令段不跑（同 Sustain 接管） */
    public boolean holding(long tick) { return holdTick == tick; }
    /** 本 tick 在用弓交战（含追击中握着弓） */
    public boolean engaged(long tick) { return engagedTick == tick; }
    /** BF1127 #5 */
    public boolean engagedWithin(long tick, int ticks) { return tick - engagedTick <= ticks; }
    public int shots() { return shots; }
    public int cancels() { return cancels; }
    public int fails() { return fails; }
    /** 拉满后被盾挡着拿满 shieldHold 收弓的次数（F1 诊断） */
    public int shieldAways() { return shieldAways; }
    public double[] solution() { return solution; }

    /** 距离分档（边界归近的一档：正好在切近战线上收弓，正好 20 格站射） */
    public static Zone zone(double dist, double meleeWithin, double standWithin, double maxRange) {
        if (dist <= meleeWithin) return Zone.MELEE;
        if (dist <= standWithin) return Zone.STAND;
        if (dist <= maxRange) return Zone.CHASE;
        return Zone.OUT;
    }

    /** 切近战线（design/bow_switch_habit_1203.md §2）：习惯 + 逼近速度 × 反应 tick，封顶 cap */
    static double switchDistance(double habit, double closing, double react, double cap) {
        return Math.min(cap, habit + Math.max(0, closing) * react);
    }

    /** 本 tick 对目标 e 的距离分档，含回弓滞回与多敌逼近切换（design/bow_switch_habit_1203.md §2）；同一输入重复调用结果不变 */
    Zone meleeZone(SkillContext c, Snapshot.EnemyView e, ProfParams p) {
        if (c.self().firingFromSeat()) return e.dist <= p.need("maxRange") ? Zone.STAND : Zone.OUT;
        if (latched(c.snap, e, p) && outSince >= 0 && c.snap.tick - outSince < c.habit.required("bow.reachPatience"))
            return Zone.MELEE;
        return band(c.snap, c.habit, e, p);
    }

    private boolean latched(Snapshot s, Snapshot.EnemyView e, ProfParams p) {
        return meleeTarget == e.id && s.tick - meleeSeen <= p.need("meleeForget");
    }

    private Zone band(Snapshot s, HabitView habit, Snapshot.EnemyView e, ProfParams p) {
        double habitNear = habit.required("bow.meleeWithin");
        double react = p.need("switchReact"), cap = p.need("meleeCap");
        double near = switchDistance(habitNear,
                track.closing((int) p.need("velWindow"), s.self.pos.x() - e.pos.x(), s.self.pos.z() - e.pos.z()),
                react, cap);
        // 检查所有可见侧翼敌人：任意敌人贴近切近战线、或多敌同步逼近时立刻收弓切近战
        int closeFoes = e.dist <= near + 3.0 ? 1 : 0;
        for (var o : s.visibleEnemies()) {
            if (o.id == e.id) continue;
            double dx = s.self.pos.x() - o.pos.x(), dz = s.self.pos.z() - o.pos.z();
            double h = Math.max(0.5, Math.hypot(dx, dz));
            double oClosing = Math.max(0.0, (o.estVel.x() * dx + o.estVel.z() * dz) / h);
            double oNear = switchDistance(habitNear, oClosing, react, cap);
            if (o.dist <= oNear) return Zone.MELEE;
            if (o.dist <= oNear + 3.0) closeFoes++;
        }
        if (closeFoes >= 2) near = Math.min(cap, near + 1.5 * (closeFoes - 1));
        return zone(e.dist, latched(s, e, p) ? near + p.need("meleeExit") : near, p.need("standWithin"), p.need("maxRange"));
    }

    /** 本兵的档（tier.bowShot，缺省档 3 完美体）；档 0 返回 null */
    private ProfParams params(HabitView habit) {
        return TierLerp.of(tiers, habit, "bowShot", 3, 3);
    }

    /** 交战前提：第一个不成立的原因，全成立为 null（不含距离分档） */
    static String premise(Snapshot s, Snapshot.EnemyView e, ProfParams p) {
        if (p == null) return "tier0";
        if (e == null) return "noTarget";
        if (!e.visible) return "notVisible";
        if (s.combatDefendOnly) return "defendOnly";
        if (s.inv.bowSlot < 0 && s.inv.bowInv < 0) return "noBow";
        if (s.inv.arrows <= 0) return "noArrows";
        if (s.self.gliding) return "gliding";
        if (s.self.vehicle && !s.self.mountedFire) return "vehicle";
        if (s.self.firingFromSeat() && s.inv.bowSlot < 0) return "noHotbarBow";
        if (s.self.itemCooldowns.containsKey(ItemIds.BOW)) return "cooldown";
        return null;
    }

    @Override
    public Status tick(SkillRun r, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        Snapshot.EnemyView e = c.target();
        observe(s, c.habit);
        ProfParams p = params(c.habit);
        boolean drawing = ItemUse.active(s, s.inv.bowSlot, ItemIds.BOW);
        boolean seated = s.self.firingFromSeat();
        if (seated && phase == FETCH) {
            phase = IDLE;
            fetch = null;
        }
        if (phase == FETCH) {
            // 取弓的背包事务一口气做完（几 tick），中途不丢下开着的背包
            AtomResult res = fetch.result();
            if (res == null) {
                holdTick = engagedTick = s.tick;
                out.submit(fetch.intent(r));
                return Status.RUNNING;
            }
            if (res.done()) fetchFails = 0;
            else fetchAfter = ++fetchFails >= io.github.noncontextual.playerecho.brain.control.Fetch.RETRY_FAILS ? s.tick + io.github.noncontextual.playerecho.brain.control.Fetch.RETRY_TICKS : s.tick;
            if (fetchFails >= io.github.noncontextual.playerecho.brain.control.Fetch.RETRY_FAILS) fetchFails = 0;
            fetch = null;
            phase = IDLE;
        }
        var shot = confirm(s);
        if (shot == ShotReceipt.State.DENIED) {
            clearDraw();
            return Status.RUNNING;
        }
        if (s.steeringOnly) {
            if (shot != null || !id().equals(s.parallel)) return Status.RUNNING;
            if (!handsFeasible(c)) {
                stop(r, s, out, drawing, "premise");
                return Status.RUNNING;
            }
            int slot = s.inv.bowSlot;
            double full = p.need("fullDraw");
            double remaining = ItemUse.remaining(s, slot, ItemIds.BOW, full);
            boolean release = drawing && remaining == 0;
            int lead = release ? 0 : (int) Math.ceil(remaining + p.need("inputLag"));
            if (phase == DRAW && s.tick - drawStartedAt >= full + p.need("chaseTicks")
                    || !aligned(s, lead, Projectile.ARROW)
                    || release && !clear(s, s.self.eye.sub(new Vec3(0, Ballistics.ARROW_EYE_DROP, 0)),
                                         sightRange(s, e, p), Ballistics.ARROW_SPEED)) {
                stop(r, s, out, drawing, "line");
                return Status.RUNNING;
            }
            if (back < 0) back = s.inv.selected;
            if (phase != DRAW) drawStartedAt = s.tick;
            phase = DRAW;
            holdTick = engagedTick = s.tick;
            submit(r, s, out, slot, true, release, p);
            return Status.RUNNING;
        }
        if (shot == ShotReceipt.State.FIRED && !seated && s.host.shots == null) planShift(c, e, p);
        String why = premise(s, e, p);
        if (why == null && retrying(c, e)) why = "retry";
        Zone z = why != null ? Zone.OUT : s.host.shots != null ? Zone.STAND : meleeZone(c, e, p);
        if (why == null && (z == Zone.MELEE || z == Zone.OUT)) why = z == Zone.MELEE ? "melee" : "outOfRange";
        boolean shielded = why == null && ShieldFront.raisedAt(e, s.self.pos);
        // F1：盾正对着举着时近处 / 退避期里不开拉（同进近战距离：交接近原子，远了接近、近了近战）；远处照常预拉，拉满后拿住
        boolean wait = s.host.shots == null && why == null && phase != DRAW && waitingForWindow(c, e, p);
        if (s.host.shots == null && why == null && phase != DRAW && shield.blocksStart(s.tick, e.id, shielded, e.dist, p)
                && !prepareForOpening(c, e, p) && !wait) why = "shield";
        if (why != null) {
            stop(r, s, out, drawing, why);
            chase(r, c);
            return Status.RUNNING;
        }
        int slot = s.inv.bowSlot;
        if (slot < 0) {
            // 弓在背包里：先取上快捷栏（目标近的情形 premise 已判这一招不可行）
            // 取弓没做成：下一 tick 再取，连续两次没做成才歇（Fetch.RETRY_*）；取弓的 1 tick 代价不另设距离门（hotbar_lru_1207 §2 #14）
            if (phase == SENT || s.tick < fetchAfter || s.descend.screenOpen || !s.inv.cursorEmpty) {
                stop(r, s, out, drawing, "noHotbarBow");
                return Status.RUNNING;
            }
            // 取物原子（hotbar_v2 §2）：开 → 换到 LoadoutPlan.target 给的格 → 关，inv.fetchTicks tick
            fetch = io.github.noncontextual.playerecho.brain.control.Fetch.toHotbar(s, s.inv.bowInv, ItemIds.BOW, c.habit, null);
            if (fetch == null) {
                stop(r, s, out, drawing, "noHotbarSlot");
                return Status.RUNNING;
            }
            phase = FETCH;
            holdTick = engagedTick = s.tick;
            out.submit(fetch.intent(r));
            return Status.RUNNING;
        }
        engagedTick = s.tick;
        if (back < 0) back = s.inv.selected;
        if (phase == SENT) {
            // 等原版出箭的回报：握着弓、不按右键、站着
            holdTick = s.tick;
            out.submit(selectBow(UseAtom.release(r), slot, seated));
            if (!seated) stand(r, out);
            return Status.RUNNING;
        }
        if (wait) {
            chase(r, c);
            return Status.RUNNING;
        }
        if (!seated && phase != DRAW && s.tick < shiftUntil && shift(r, c, out, e, slot)) return Status.RUNNING;
        if (z == Zone.CHASE && phase != DRAW && s.tick < walkUntil) {
            // 边追边射的"追"：移动与视角交给共用接近原子，手里一直拿着弓（不来回切剑：弓的这一捆先交，同 owner 同 band 先到先得）
            out.submit(UseAtom.release(r).select(slot).put(Channel.MOUSE_L, Button.RELEASE));
            chase(r, c);
            return Status.RUNNING;
        }
        double fullDraw = p.need("fullDraw");
        double remain = ItemUse.remaining(s, slot, ItemIds.BOW, fullDraw);
        boolean full = drawing && remain == 0;
        // F1：拉满后盾正对着举着就拿住；拿满本发的 shieldHold 还举着 → 收弓不射，本 tick 交接近原子
        ShieldHold.Verdict verdict = !full ? ShieldHold.Verdict.FIRE : s.host.shots == null
                ? shield.ready(s.tick, e.id, shielded, p, c.rng)
                : ShieldFront.opening(s, e, s.host.bow) > 1 ? ShieldHold.Verdict.HOLD : ShieldHold.Verdict.FIRE;
        if (verdict == ShieldHold.Verdict.AWAY && prepareForOpening(c, e, p)) verdict = ShieldHold.Verdict.HOLD;
        if (verdict == ShieldHold.Verdict.AWAY) {
            shieldAways++;
            stop(r, s, out, drawing, "shieldHold");
            chase(r, c);
            return Status.RUNNING;
        }
        if (phase != DRAW) drawStartedAt = s.tick;
        phase = DRAW;
        boolean expert = tier(c.habit) == 3;
        Vec3 velocity = track.velocity((int) p.need("velWindow"));
        double vertical = 0, verticalAcceleration = 0, verticalOffset = 0, verticalAge = e.viewDelay;
        boolean learned = s.host.shots != null && lead.knows(e.id);
        if (expert && !learned) {
            Vec3 recent = track.velocity(2);
            if (recent.x() * velocity.x() + recent.z() * velocity.z() < 0) velocity = recent;
            if (e.shieldFrame != Long.MIN_VALUE) {
                verticalTrack.add(e.id, e.shieldFrame, new Vec3(0, e.observedY, 0), 2.5);
                if (!e.gliding) {
                    vertical = verticalTrack.velocity(1).y();
                    verticalOffset = e.observedY - e.pos.y();
                    verticalAge = s.tick - e.shieldFrame;
                    if (!e.onGround && vertical < -.05)
                        verticalAcceleration = Math.max(-.08, Math.min(0, (vertical - verticalTrack.velocity(2).y()) * 2));
                }
            }
        }
        // Looking at the end of a long draw can turn our back on a visible runner.
        double[] sol = learned ? lead(s, e, p.need("inputLag") + Math.min(1, remain))
                : aim(s, e, velocity, p.need("inputLag") + remain, p.need("lead"), p.need("bodyAim"),
                expert || seated ? s.bowLaunchMovement : Vec3.ZERO, vertical, verticalAcceleration, verticalOffset, verticalAge);
        // 这一 tick 转的头，下一 tick 放箭才用得上：拉满以后瞄的是再晚一 tick 的位置
        double[] next = learned && remain == 0 ? lead(s, e, p.need("inputLag") + 1) : sol;
        solution = sol;
        if (sol == null) {
            abandonDraw(r, c, out, drawing, e, p, "unreachable");
            return Status.RUNNING;
        }
        Vec3 eye = s.self.eye;
        double reach = Math.max(4, Math.hypot(e.pos.x() - eye.x(), e.pos.z() - eye.z()));
        double visionPitch = (next == null ? sol : next)[1], visionYaw = (next == null ? sol : next)[0];
        // AIM1226
        double yawWindow = Math.min(p.need("yawTol"), Ballistics.offAngle(Ballistics.BODY_HALF_WIDTH * p.need("bodyTol"), reach));
        double pitchWindow = Math.min(p.need("pitchTol"), Ballistics.offAngle(Ballistics.BODY_HALF_HEIGHT * p.need("bodyTol"), reach));
        if (Math.abs(vertical) > .05) {
            // LOOK is applied after a release. Track the next aiming window while checking this one against the current pose.
            visionPitch -= Math.toDegrees(Math.atan2(vertical + verticalAcceleration * sol[2], reach));
            double halfBody = Math.max(0, e.eye.y() - e.pos.y()) * .40;
            pitchWindow = Math.max(pitchWindow, Math.toDegrees(Math.atan2(halfBody, reach)));
        }
        boolean aligned = Math.abs(Angles.wrap(s.self.yaw - sol[0])) <= yawWindow && Math.abs(s.self.pitch - sol[1]) <= pitchWindow;
        if (!full || aligned || verdict != ShieldHold.Verdict.FIRE) aimOkAt = s.tick;
        // 瞄准超时从最近一次没卡住（未满 / 已对准 / 盾前拿住）起算：档 3 满弓后准星漂出 2° 容差、连续 36 tick 才回来的一发是正常的（P-120，42d3295a4 ac_bow_shield_away）
        // 同时加绝对持弓兜底上限（fullDraw + 105 tick，高于 shieldHold/allyHold 的 60–100 tick 正常等待），防 wouldClose / prepareForOpening 无限压住 release
        long maxHold = (long) fullDraw + 105L;
        if (s.tick - (full ? aimOkAt : drawStartedAt) >= fullDraw + p.need("chaseTicks")
                || s.tick - drawStartedAt >= maxHold) {
            abandonDraw(r, c, out, drawing, e, p, s.tick - drawStartedAt >= maxHold ? "holdTimeout" : (full ? "aimTimeout" : "drawTimeout"));
            return Status.RUNNING;
        }
        boolean release = full && aligned && verdict == ShieldHold.Verdict.FIRE;
        // Only a previously observed, repeatable closing edge can veto a shot into a still-open window.
        if (release && s.host.shots == null && tier(c.habit) == 3 && shieldTiming.wouldClose(e.id, s.tick, sol[2] + p.need("inputLag"))) release = false;
        if (release) {
            if (allyTarget != e.id) {
                resetAllyHold();
                allyTarget = e.id;
            }
            if (!allyBlocked || s.tick >= allyRecheck) {
                Vec3 muzzle = eye.sub(new Vec3(0, Ballistics.ARROW_EYE_DROP, 0));
                allyBlocked = !clear(s, muzzle, sightRange(s, e, p), Ballistics.ARROW_SPEED);
                allyRecheck = s.tick + Math.max(1, (long) fullDraw);
                if (!allyBlocked) allyHold.reset();
            }
            if (allyBlocked) {
                if (allyHold.ready(s.tick, e.id, true, p, c.rng) == ShieldHold.Verdict.AWAY) {
                    abandonDraw(r, c, out, drawing, e, p, "allyHold");
                    return Status.RUNNING;
                }
                release = false;
            }
        }
        holdTick = s.tick;
        if (!seated) {
            Move footwork = tier(c.habit) >= 2 ? drawMove(c, e, p, velocity, fullDraw, sol[2], drawStrafe ? shiftSide : 0) : Move.NONE;
            // 水中目标在同层/上方时上浮，目标潜到脚下深水区时放开空格允许下潜；陆地上只在已经后撤的这一步起跳（保留后撤初速）
            boolean waterUp = MovementPolicy.waterFloat(s.self.inWater, s.self.pos.y(), e.pos.y());
            boolean hop = waterUp || (!s.self.inWater && footwork.forward() < 0
                    && MovementPolicy.bowKiteHop(e.dist, closing(e, s.self.pos, velocity), c.habit.required("bow.meleeWithin"),
                            drawing, s.self.onGround, false));
            out.submit(Intent.of(r).put(Channel.MOVE_PLANAR, footwork).put(Channel.JUMP, hop).put(Channel.SPRINT, false));
        }
        out.submit(Intent.of(r).put(Channel.LOOK, Aim.track(eye.add(Ballistics.direction(visionYaw, visionPitch).scale(reach)), Aim.angularRadius(0.3, reach))));
        submit(r, s, out, slot, seated, release, p);
        if (release && z == Zone.CHASE) walkUntil = s.tick + (long) p.need("chaseTicks");
        return Status.RUNNING;
    }

    private void submit(SkillRun r, Snapshot s, IntentSink out, int slot, boolean handsOnly, boolean release, ProfParams p) {
        Intent bowInput = ItemUse.releaseWhen(selectBow(Intent.of(r), slot, handsOnly), ItemIds.BOW, release);
        if (release) {
            shield.reset();
            resetAllyHold();
            phase = SENT;
            receipt = ShotReceipt.BOW.request(s, bowInput, p.need("confirmTicks"));
        }
        out.submit(bowInput);
    }

    private static Intent selectBow(Intent hand, int slot, boolean seated) {
        hand.select(slot);
        return seated ? hand : hand.put(Channel.MOUSE_L, Button.RELEASE);
    }

    private void abandonDraw(SkillRun r, SkillContext c, IntentSink out, boolean drawing, Snapshot.EnemyView e,
                             ProfParams p, String why) {
        stop(r, c.snap, out, drawing, why);
        if (c.fails != null) c.fails.record(AtomFailMemory.Kind.SKILL, RETRY_KEY, retryPremise(c.snap, e), (int) c.snap.tick, p.need("chaseTicks"));
        chase(r, c);
    }

    private static double sightRange(Snapshot s, Snapshot.EnemyView e, ProfParams p) {
        return s.host.shots == null ? p.need("maxRange") : Math.max(e.dist, p.need("maxRange"));
    }

    private double[] lead(Snapshot s, Snapshot.EnemyView e, double wait) {
        var shot = lead.predict(s, e, wait, s.host.bow, false);
        return shot == null ? null : new double[]{shot.yaw(), shot.pitch(), shot.ticks()};
    }

    private static double[] aim(Snapshot s, Snapshot.EnemyView e, Vec3 vel, double age, double lead, double bodyAim, Vec3 launch,
                                double vertical, double verticalAcceleration, double verticalOffset, double verticalAge) {
        Vec3 muzzle = s.self.eye.sub(new Vec3(0, Ballistics.ARROW_EYE_DROP, 0));
        double h = Math.max(0.5, (e.eye.y() - e.pos.y()) / 0.9);
        Vec3 at = new Vec3(e.pos.x(), e.pos.y() + h * bodyAim, e.pos.z()).sub(muzzle);
        double[] sol = Ballistics.arrowAim(at.x(), at.y(), at.z(), vel.x() * lead, 0, vel.z() * lead, e.viewDelay + age);
        if (sol == null || launch.length() < .001 && Math.abs(vertical) < .01 && Math.abs(verticalOffset) < .01) return sol;
        int refinements = Math.abs(vertical) > .05 ? 2 : 1;
        for (int i = 0; i < refinements && sol != null; i++) {
            double travel = (1 - Math.pow(Ballistics.ARROW_DRAG, sol[2])) / (1 - Ballistics.ARROW_DRAG);
            double horizon = Math.min(12, verticalAge + age + sol[2]);
            double offset = verticalOffset + vertical * horizon + .5 * verticalAcceleration * horizon * horizon;
            Vec3 compensated = at.sub(launch.scale(travel)).add(new Vec3(0, offset, 0));
            sol = Ballistics.arrowAim(compensated.x(), compensated.y(), compensated.z(), vel.x() * lead, 0, vel.z() * lead, e.viewDelay + age);
        }
        return sol;
    }

    /** 不射了：拉着弓就先切回原格再松右键（换格清掉在用的弓，原版不出箭）→ PREMISE_LOST */
    private void stop(SkillRun r, Snapshot s, IntentSink out, boolean drawing, String why) {
        if (phase == DRAW) {
            if (drawing || s.self.usingItem) {
                int to = back >= 0 && back != s.inv.bowSlot ? back : (Math.max(0, s.inv.bowSlot) + 1) % 9;
                out.submit(UseAtom.release(r).select(to));
            }
            cancels++;
            listener.shot(s.tick, AtomResult.premiseLost(why));
        }
        if (phase != SENT) phase = IDLE;
        clearDraw();
    }

    @Override public void suspend(SkillRun r, SkillContext c) { forceEnd(c.snap); }

    @Override public void forceEnd(Snapshot s) {
        confirm(s);
        receipt = null;
        phase = IDLE;
        fetch = null;
        solution = null;
        holdTick = engagedTick = shiftUntil = Long.MIN_VALUE / 2;
        drawStrafe = false;
        clearDraw();
    }

    private void clearDraw() {
        shield.reset();
        resetAllyHold();
        back = -1;
        walkUntil = Long.MIN_VALUE / 2;
    }

    private void resetAllyHold() {
        allyHold.reset();
        allyBlocked = false;
        allyTarget = Integer.MIN_VALUE;
        allyRecheck = 0;
    }

    private static Move drawMove(SkillContext c, Snapshot.EnemyView e, ProfParams p, Vec3 observed, double draw, double flight, int strafe) {
        Snapshot s = c.snap;
        if (!s.self.onGround || s.self.inWater || s.self.climbing || s.idle.spots == null) return Move.NONE;
        Vec3 line = e.pos.sub(s.self.pos);
        double distance = line.horizontalLength();
        if (distance < 1) return Move.NONE;
        double closing = closing(e, s.self.pos, observed);
        double yaw = Math.toRadians(s.self.yaw);
        Vec3 side = new Vec3(Math.cos(yaw), 0, Math.sin(yaw));
        double comfort = comfort(c);
        if (closing > MovementPolicy.CLOSING_MIN && distance - closing * (draw + flight) < comfort) {
            Vec3 back = new Vec3(Math.sin(yaw), 0, -Math.cos(yaw));
            if (back.x() * line.x() + back.z() * line.z() < 0 && safeStep(s, back)) return new Move(-1, 0);
        }
        // Near a shield's edge, one safe side step can expose the target while retaining the full draw.
        if (ShieldFront.raisedAt(e, s.self.pos) && ShieldFront.angle(e, s.self.pos) > 60) {
            boolean left = ShieldFront.angle(e, s.self.pos.add(side)) > ShieldFront.angle(e, s.self.pos.sub(side));
            if (safeStep(s, side.scale(left ? 1 : -1))) return new Move(0, left ? 1 : -1);
        }
        // 拉弓时沿上次挪位的侧向慢慢横移（原版用弓移速 ×0.2；bow.drawStrafe）
        if (strafe != 0 && safeStep(s, side.scale(strafe))) return new Move(0, strafe);
        return Move.NONE;
    }

    /**
     * 射出一箭后定这次挪位（design/bow_shift_1211.md）：按 bow.shiftUse 决定挪不挪；离得近往后斜退，远（standWithin 的 0.8 以外）往前疾跑，
     * 其余左右横移（侧向 35% 换边）；bow.shiftTicks 定多久，bow.shiftHop 定边走边跳，bow.drawStrafe 定下一次拉弓时横不横移
     */
    private void planShift(SkillContext c, Snapshot.EnemyView e, ProfParams p) {
        shiftUntil = Long.MIN_VALUE / 2;
        if (e == null || p == null || c.rng.nextDouble() >= c.habit.required("bow.shiftUse")) {
            drawStrafe = false;
            return;
        }
        if (c.rng.nextDouble() < 0.35) shiftSide = -shiftSide;
        double comfort = comfort(c);
        if (e.dist < comfort + 2) { shiftF = -1; shiftS = shiftSide; }
        else if (e.dist > p.need("standWithin") * 0.8) { shiftF = 1; shiftS = 0; }
        else { shiftF = 0; shiftS = shiftSide; }
        shiftHop = c.rng.nextDouble() < c.habit.required("bow.shiftHop");
        drawStrafe = c.rng.nextDouble() < c.habit.required("bow.drawStrafe");
        shiftUntil = c.snap.tick + Math.max(1, Math.round(c.habit.required("bow.shiftTicks")));
    }

    /** 挪位的一 tick：握弓不拉、看着目标；前方不安全先换侧向，再不行就提前结束挪位（返回假，本 tick 照常开拉） */
    private boolean shift(SkillRun r, SkillContext c, IntentSink out, Snapshot.EnemyView e, int slot) {
        Snapshot s = c.snap;
        if (s.self.onGround && (s.self.inWater || s.self.climbing || s.idle.spots == null)) { shiftUntil = Long.MIN_VALUE / 2; return false; }
        if (s.self.onGround && !safeStep(s, world(s.self.yaw, shiftF, shiftS))) {
            if (shiftS != 0 && safeStep(s, world(s.self.yaw, shiftF, -shiftS))) { shiftS = -shiftS; shiftSide = shiftS; }
            else if (shiftF != 0 && safeStep(s, world(s.self.yaw, 0, shiftSide))) { shiftF = 0; shiftS = shiftSide; }
            else { shiftUntil = Long.MIN_VALUE / 2; return false; }
        }
        shiftOut(r, c, out, e, slot);
        return true;
    }

    private void shiftOut(SkillRun r, SkillContext c, IntentSink out, Snapshot.EnemyView e, int slot) {
        Snapshot s = c.snap;
        out.submit(UseAtom.release(r).select(slot).put(Channel.MOUSE_L, Button.RELEASE));
        out.submit(Intent.of(r).put(Channel.MOVE_PLANAR, new Move(shiftF, shiftS)).put(Channel.JUMP, shiftHop && s.self.onGround)
                .put(Channel.SPRINT, shiftF > 0 && shiftS == 0));
        out.submit(Intent.of(r).put(Channel.LOOK, Aim.track(e.eye, Aim.angularRadius(0.3, Math.max(1, e.dist)))));
    }

    /** 本地 (前, 侧) → 世界水平单位方向：前 = 朝向，侧 +1 与 drawMove 的 side 同向 */
    private static Vec3 world(float yawDeg, int f, int sd) {
        double yaw = Math.toRadians(yawDeg);
        Vec3 fwd = new Vec3(-Math.sin(yaw), 0, Math.cos(yaw)), side = new Vec3(Math.cos(yaw), 0, Math.sin(yaw));
        Vec3 v = fwd.scale(f).add(side.scale(sd));
        double l = v.horizontalLength();
        return l < 1e-9 ? v : v.scale(1 / l);
    }

    /** 目标朝自己的水平逼近速度（格 / tick，按看到的位置差分）；水平距离不到 1e-9 为 0 */
    private static double closing(Snapshot.EnemyView e, Vec3 self, Vec3 observed) {
        Vec3 line = e.pos.sub(self);
        double distance = line.horizontalLength();
        return distance < 1e-9 ? 0 : -(observed.x() * line.x() + observed.z() * line.z()) / distance;
    }

    private static double comfort(SkillContext c) {
        return MovementPolicy.bowComfort(c.habit.required("bow.meleeWithin"), c.habit.num("keepRange.waitDistance", 3));
    }

    private static boolean safeStep(Snapshot s, Vec3 direction) {
        Vec3 to = s.self.pos.add(direction);
        return s.idle.spots.level(to.x(), to.y(), to.z()) && s.idle.safe(to);
    }

    private static void stand(SkillRun r, IntentSink out) {
        out.submit(Intent.of(r).put(Channel.MOVE_PLANAR, Move.NONE).put(Channel.JUMP, false).put(Channel.SPRINT, false));
    }

    private ShotReceipt.State confirm(Snapshot s) {
        if (receipt == null) return null;
        var result = receipt.observe(s);
        if (result == ShotReceipt.State.PENDING) return result;
        receipt = null;
        phase = IDLE;
        if (result == ShotReceipt.State.FIRED) {
            shots++;
            listener.shot(s.tick, AtomResult.DONE);
        } else {
            fails++;
            listener.shot(s.tick, AtomResult.failed(result == ShotReceipt.State.DENIED ? "denied" : "noArrow"));
        }
        return result;
    }

    /** Times visible shield edges in observation frames. The first partial interval and gaps cannot train a duration. */
    static final class ShieldTiming {
        private int target = Integer.MIN_VALUE;
        private long frame, edge;
        private boolean up, sawEdge;
        private boolean interrupted;
        private final Duration raised = new Duration(), exposed = new Duration();

        void forget() {
            target = Integer.MIN_VALUE;
            raised.samples = exposed.samples = 0;
            sawEdge = false;
            interrupted = false;
        }

        void unseen(int id, long now) {
            if (target != id || now - frame > 40) forget();
            else interrupted = true;
        }

        void observe(int id, long seen, boolean raising) {
            if (id != target || seen - frame > 40) {
                forget();
                target = id;
                frame = edge = seen;
                up = raising;
                return;
            }
            if (seen <= frame) return;
            if (interrupted || seen - frame > 8) {
                sawEdge = false;
                interrupted = false;
                edge = seen;
                up = raising;
            }
            frame = seen;
            if (up == raising) return;
            if (sawEdge) (up ? raised : exposed).record(seen - edge);
            sawEdge = true;
            edge = seen;
            up = raising;
        }

        double duration(int id) {
            return id == target && !interrupted && raised.samples > 0 ? raised.ticks : 0;
        }

        boolean openingSoon(int id, long now, double preparation) {
            if (target != id || !up || !sawEdge || interrupted || !knowsCadence()) return false;
            long elapsed = now - edge;
            return elapsed + preparation >= raised.ticks && elapsed <= raised.ticks + 2;
        }

        boolean wouldClose(int id, long now, double flight) {
            return target == id && !up && sawEdge && !interrupted && exposed.endsWithin(now - edge, flight);
        }

        boolean deferDraw(int id, long now, double preparation, boolean shielded) {
            if (target != id || !sawEdge || interrupted || !knowsCadence()) return false;
            long elapsed = now - edge;
            if (shielded && up) return elapsed + preparation < raised.ticks;
            return !shielded && !up && exposed.endsWithin(elapsed, preparation);
        }

        private boolean knowsCadence() {
            return raised.samples > 0 && exposed.samples >= 2;
        }

        private static final class Duration {
            double ticks;
            int samples;

            void record(long duration) {
                if (samples == 0 || Math.abs(duration - ticks) > Math.max(4, ticks * .25)) {
                    ticks = duration;
                    samples = 1;
                } else {
                    ticks = (ticks + duration) * .5;
                    samples = 2;
                }
            }

            boolean endsWithin(long elapsed, double horizon) {
                // An opponent who keeps the shield down longer than usual exposes a genuine new opportunity.
                return samples >= 2 && elapsed + horizon >= ticks && elapsed <= ticks + 2;
            }
        }
    }

    /**
     * 目标位置历史（只记看得见的帧，按帧号 = tick − 视图延迟去重）：速度 = 最近 window 帧内首尾两帧的位置差 / 帧数，不读服务端速度。
     * 换目标、一帧位移超过 1 格（传送）从头记
     */
    static final class Track {
        private record Obs(long frame, Vec3 pos) {}

        private static final int MAX = 32;
        private final ArrayDeque<Obs> obs = new ArrayDeque<>();
        private int id = Integer.MIN_VALUE;

        void add(int id, long frame, Vec3 pos) {
            add(id, frame, pos, 1);
        }

        void add(int id, long frame, Vec3 pos, double maxSpeed) {
            if (id != this.id) {
                this.id = id;
                obs.clear();
            }
            Obs last = obs.peekLast();
            if (last != null) {
                if (frame <= last.frame) return;
                if (pos.sub(last.pos).length() > maxSpeed * (frame - last.frame)) obs.clear();
            }
            obs.addLast(new Obs(frame, pos));
            while (obs.size() > MAX) obs.removeFirst();
        }

        /** 最近 window 帧的平均速度在水平方向 (toX, toZ) 上的分量（朝那边为正）；不到两帧或方向为零为 0 */
        double closing(int window, double toX, double toZ) {
            double len = Math.hypot(toX, toZ);
            Obs last = obs.peekLast();
            if (last == null || len < 1e-9) return 0;
            Obs first = last;
            for (Obs o : obs) if (o.frame >= last.frame - Math.max(1, window)) {
                first = o;
                break;
            }
            if (first == last) return 0;
            return ((last.pos.x() - first.pos.x()) * toX + (last.pos.z() - first.pos.z()) * toZ) / (len * (last.frame - first.frame));
        }

        /** 最近 window 帧的平均每 tick 位移；不到两帧为 0 */
        Vec3 velocity(int window) {
            Obs last = obs.peekLast();
            if (last == null) return Vec3.ZERO;
            Obs first = last;
            for (Obs o : obs) if (o.frame >= last.frame - Math.max(1, window)) {
                first = o;
                break;
            }
            if (first == last) return Vec3.ZERO;
            return last.pos.sub(first.pos).scale(1.0 / (last.frame - first.frame));
        }
    }
}
