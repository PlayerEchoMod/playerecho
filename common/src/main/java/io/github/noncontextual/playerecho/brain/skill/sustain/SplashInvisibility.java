package io.github.noncontextual.playerecho.brain.skill.sustain;

import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.control.StepAtom;
import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.skill.*;

import java.util.Set;
import java.util.function.BooleanSupplier;

/** Uses real inventory clicks and a real splash; effects and consumption are observations. */
public final class SplashInvisibility implements Skill {
    /** 补药想做却被前提挡住时的诊断（A4 定位）：why = 第一个为假的子条件；同一原因连续只报一次 */
    public interface Listener {
        void blocked(long tick, String why);

        Listener NONE = (tick, why) -> {};
    }

    /** FETCH = 背包事务（invTxn，S2-6）进行中：拿起药 → 点快捷栏目标格 → 点回原格，开与关由事务补全 */
    private static final int IDLE = 0, FETCH = 1, AIM = 6, WAIT = 7;
    private final BooleanSupplier handsFree;
    private final Listener listener;
    private final StepAtom retreat = new StepAtom();
    private int phase, source, dest, previousSlot, seenTotems = -1;
    /** 瞄准中落不到脚下时先挪去的那一列（SplashAim，N35）；落得到 / 不在瞄准为 null */
    private Vec3 edgeStep;
    private final FetchClose inventory = new FetchClose(0);
    private long lastTick = Long.MIN_VALUE / 2, started, sent = Long.MIN_VALUE / 2, next, aimSince;
    private boolean pending, restored;
    /** 这一趟瞄准中溅射范围连续空着的 tick 数（SHORT1211 §2） */
    private int clearTicks;
    static final int CLEAR_DWELL = 5;
    private io.github.noncontextual.playerecho.brain.control.Fetch fetch;
    /** 扔药的 use 原子（atoms_framework §5 第 2 步）：进 AIM 时新建，效果 = 喷溅药水的 USED 统计上升 */
    private UseAtom toss;
    private String blockedBy;

    public SplashInvisibility(BooleanSupplier handsFree) { this(handsFree, Listener.NONE); }
    public SplashInvisibility(BooleanSupplier handsFree, Listener listener) {
        this.handsFree = handsFree;
        this.listener = listener == null ? Listener.NONE : listener;
    }
    public String id() { return "splashInvisibility"; }
    public Set<Purpose> purposes() { return Set.of(); }
    @Override public Need serves() { return Need.SUPPLY; }
    @Override
    public boolean feasible(SkillContext c) {
        if (c.habit.required("invisibility.renew") <= 0) return false;
        Snapshot s = c.snap;
        if (!s.inv.hasInvisibility()) return false;
        if (phase > IDLE && phase < WAIT) return true;
        if (!(pending || s.self.invisibilityTicks < c.habit.required("invisibility.refreshBelow")) || !SplashAim.inReach(s, false)) return false;
        if (s.tick < next || s.descend.screenOpen || !s.inv.cursorEmpty || failed(c, s)) return false;
        String why = blocker(s);
        if ("air".equals(why)) why = null;
        return why == null && !SplashAim.handLocked(s, s.inv.slotOf(ItemIds.SPLASH_INVIS));
    }
    public boolean ready(SkillContext c) { return feasible(c); }
    @Override public boolean maintains(SkillContext c) { return feasible(c); }
    public double suitability(SkillContext c) { return 1; }
    public Range effectiveRange(SkillContext c) { return new Range(0, 0); }
    public boolean countsForNear() { return false; }
    public SkillRun start(SkillContext c) { throw new UnsupportedOperationException("mounted"); }
    public Interruptibility interruptibility(SkillRun r) { return Interruptibility.ANY; }
    public boolean active(long tick) { return phase > IDLE && phase < WAIT && tick - lastTick <= 1; }
    /** 上一次挡住补药的子条件（null = 没被挡）；GameTest 与诊断读 */
    public String blockedBy() { return blockedBy; }

    /** 药瓶碰撞箱半边长（原版 0.25 见方）、取实体的外扩（原版 expand(4, 2, 4)）、箱距平方上限（原版 &lt; 16）、敌人碰撞箱的容差外扩（原版 getToleranceMargin 的上限 0.3） */
    static final double POTION_HALF = 0.125, REACH_XZ = 4, REACH_Y = 2, REACH_SQ = 16, TOLERANCE = 0.3;
    /** 敌人碰撞箱半宽（玩家 0.3），高按眼高 / 0.9 估（同 Snapshot.EnemyView.boxPoint） */
    private static final double ENEMY_HALF = 0.3;

    /**
     * 这一瓶会不会溅到看得见的敌人（11-05 夜 D7，AI 助手代定（11-05 夜，作者授权））：落点 = 自己脚下（低头扔）。原版 SplashPotionEntity：药瓶碰撞箱外扩 (4, 2, 4)
     * 里的活体，与药瓶碰撞箱的箱距平方 &lt; 16 就套上效果——贴身扔隐身，对手一起隐身（Wraith 实例）。返回第一个会被溅到的敌人，没有为 null
     */
    static Snapshot.EnemyView splashedEnemy(Snapshot s) {
        Vec3 p = s.self.pos;
        double px0 = p.x() - POTION_HALF, px1 = p.x() + POTION_HALF, py0 = p.y(), py1 = p.y() + 2 * POTION_HALF, pz0 = p.z() - POTION_HALF, pz1 = p.z() + POTION_HALF;
        for (Snapshot.EnemyView e : s.targets) {
            if (!e.located()) continue;
            double h = Math.max(0.5, (e.eye.y() - e.pos.y()) / 0.9);
            double ex0 = e.pos.x() - ENEMY_HALF, ex1 = e.pos.x() + ENEMY_HALF, ey0 = e.pos.y(), ey1 = e.pos.y() + h, ez0 = e.pos.z() - ENEMY_HALF, ez1 = e.pos.z() + ENEMY_HALF;
            if (ex1 <= px0 - REACH_XZ || ex0 >= px1 + REACH_XZ || ey1 <= py0 - REACH_Y || ey0 >= py1 + REACH_Y || ez1 <= pz0 - REACH_XZ || ez0 >= pz1 + REACH_XZ) continue;
            double dx = gap(px0, px1, ex0 - TOLERANCE, ex1 + TOLERANCE), dy = gap(py0, py1, ey0 - TOLERANCE, ey1 + TOLERANCE), dz = gap(pz0, pz1, ez0 - TOLERANCE, ez1 + TOLERANCE);
            if (dx * dx + dy * dy + dz * dz < REACH_SQ) return e;
        }
        return null;
    }

    /** 两段区间之间的空隙（重叠为 0） */
    private static double gap(double a0, double a1, double b0, double b1) {
        return Math.max(0, Math.max(b0 - a1, a0 - b1));
    }

    /** 身体前提：第一个为假的子条件，全满足为 null（原 safe 的合取，逐项拆开供诊断） */
    private String blocker(Snapshot s) {
        if (!handsFree.getAsBoolean()) return "handsBusy";
        if (!s.self.onGround && !s.self.inWater) return "air";
        if (s.self.gliding) return "gliding";
        if (s.self.usingItem) return "usingItem";
        if (s.hpLow) return "hpLow";
        if (s.situation == Situation.ESCAPE) return "escape";
        if (s.inv.slotLock != 0 && !(phase == AIM && s.inv.selected == s.inv.slotOf(ItemIds.SPLASH_INVIS))) return "slotLock";
        if (phase != IDLE && SplashAim.handLocked(s, s.inv.slotOf(ItemIds.SPLASH_INVIS))) return "postureHand";
        if (pending && s.inv.hasInvisibility() && !SplashAim.inReach(s, false)) return "noSplashImpact";
        return null;
    }

    private void blocked(long tick, String why) {
        if (pending && !why.equals(blockedBy)) listener.blocked(tick, why);
        blockedBy = why;
    }

    public Status tick(SkillRun run, SkillContext c, IntentSink out) {
        retreat.fails(c.fails);
        if (c.fails != null) fails = c.fails;
        Snapshot s = c.snap;
        lastTick = s.tick;
        Status close = inventory.tick(s, run, out);
        if (close == Status.FAILURE) {
            pending = false;
            next = s.tick + retry(c);
        }
        if (close != Status.SUCCESS) return close;
        if (c.habit.required("invisibility.renew") <= 0) {
            if (phase > IDLE && phase < WAIT && (s.descend.screenOpen || phase == FETCH && fetch != null && !fetch.finished()))
                inventory.begin(s, run, out);
            phase = IDLE; pending = false; fetch = null;
            return Status.RUNNING;
        }
        int threshold = (int) c.habit.need("invisibility.refreshBelow");
        if (seenTotems >= 0 && s.self.totemUses > seenTotems) pending = true;
        seenTotems = s.self.totemUses;
        if (s.self.invisibilityTicks < threshold) pending = true;
        if (phase == WAIT) {
            if (!restored) {
                out.submit(UseAtom.release(run, new HotbarSlot(previousSlot)));
                restored = true;
            }
            toss.tick(s, run, null, false);
            if (toss.result() != null && toss.result().done() && s.self.invisibilityTicks >= threshold) { pending = false; phase = IDLE; }
            else if (s.tick - sent >= 40) {
                phase = IDLE;
                fails.record(AtomFailMemory.Kind.USE, KEY, BuffSplash.land(s), (int) s.tick, retry(c));
            }
            return Status.RUNNING;
        }
        String why = blocker(s);
        // 取药不用站地上（作者 11-06「要用时当场拿，含战斗中」、11-08 再确认）：药还在背包时离地也照取、取的那一笔离地也不中止，只有扔要着地。
        // 交战中跳着打的 Wraith 每次 retryTicks 到点多半在空中，改前取药一直等 air（ac_splash_engaged：why=air）
        if ("air".equals(why) && (phase == IDLE && s.inv.slotOf(ItemIds.SPLASH_INVIS) < 0 || phase == FETCH)) why = null;
        // 交战门（S2-2：有可感知威胁不开背包、取药途中有威胁关背包）撤掉：作者 11-06「要用时当场拿，1 tick（含战斗中）」，取药走取物原子（hotbar_v2 §2）
        if (why == null && phase != IDLE && s.tick - started > 100) why = "timeout";
        if (why != null) {
            blocked(s.tick, why);
            if (phase != IDLE && (s.descend.screenOpen || phase == FETCH && fetch != null && !fetch.finished())) {
                inventory.begin(s, run, out);
            }
            phase = IDLE; fetch = null;
            // 前提挡住不推后（§6.9 a28，同 a10）；超时放弃的 next 是防抖（c）
            if (why.equals("timeout")) next = s.tick + retry(c);
            return Status.RUNNING;
        }
        if (phase == IDLE) {
            if (!pending || s.tick < next || s.descend.screenOpen || !s.inv.cursorEmpty || failed(c, s)) return Status.RUNNING;
            // SHORT1211 §1
            if (s.need == Need.FIGHT || s.need == Need.AVOID || s.need == Need.HEAL) { blocked(s.tick, "need:" + s.need.key()); return Status.RUNNING; }
            int slot = s.inv.slotOf(ItemIds.SPLASH_INVIS);
            if (slot < 0 && s.inv.invisibilityInv < 0) return Status.RUNNING;
            // 仪态锁死手上（作者 11-08）：主手归仪态、药不在手上能用的格就不换手去扔，pending 留着
            if (SplashAim.handLocked(s, slot)) { blocked(s.tick, "postureHand"); return Status.RUNNING; }
            blockedBy = null;
            previousSlot = s.inv.selected;
            started = s.tick; sent = Long.MIN_VALUE / 2;
            if (slot >= 0) { dest = slot; phase = AIM; aimSince = s.tick; toss = toss(); clearTicks = 0; }
            else {
                // 取物原子（hotbar_v2 §2）：目标格只问 LoadoutPlan.target（不换下选中格，即原来的切回格）
                fetch = io.github.noncontextual.playerecho.brain.control.Fetch.toHotbar(s, s.inv.invisibilityInv, ItemIds.SPLASH_INVIS, c.habit, null);
                if (fetch == null) { phase = IDLE; fetchFailed(c, s); return Status.RUNNING; }
                source = fetch.from(); dest = fetch.to(); phase = FETCH;
            }
        }
        if (phase == FETCH) {
            // 事务没结束就每 tick 重交（占着通道）；结束后：成功去瞄准，失败 / 前提没了等 retryTicks 再取
            AtomResult r = fetch.result();
            if (r == null) inventory.submit(run, out, fetch.txn());
            else if (r.done()) { phase = AIM; aimSince = s.tick; fetch = null; toss = toss(); clearTicks = 0; }
            else { phase = IDLE; fetch = null; fetchFailed(c, s); return Status.RUNNING; }
        }
        if (phase == AIM) {
            int slot = s.inv.slotOf(ItemIds.SPLASH_INVIS);
            if (slot < 0) { phase = IDLE; fetchFailed(c, s); return Status.RUNNING; }
            // docs/design/utility_1206.md §U1.2
            Snapshot.EnemyView enemy = splashedEnemy(s);
            // SHORT1211 §2
            if (enemy == null) clearTicks++; else if (clearTicks < CLEAR_DWELL) clearTicks = 0;
            if (enemy != null && clearTicks < CLEAR_DWELL) {
                out.submit(MendRepair.retreat(run, s, enemy, retreat, null).put(Channel.MOUSE_L, Button.RELEASE));
                aimSince = s.tick;
                return Status.RUNNING;
            }
            edgeStep = SplashAim.activeEdgeStep(s, aimSince);
            boolean aligned = SplashAim.readyToThrow(s, slot, 80, c.habit.need("splash.settle"), aimSince, edgeStep);
            Intent it = toss.tick(s, run, () -> HotbarSlot.locked(slot), aligned);
            // 前提没了（药在冷却）：同快捷栏没药
            if (it == null) { phase = IDLE; fetchFailed(c, s); return Status.RUNNING; }
            out.submit(it.put(Channel.LOOK, SplashAim.feetLook(s)).put(Channel.MOUSE_L, Button.RELEASE));
            if (aligned) { sent = s.tick; phase = WAIT; restored = false; }
        }
        if (phase != WAIT) out.submit(SplashAim.stanceIntent(run, s, phase == AIM ? edgeStep : null));
        return Status.RUNNING;
    }

    /** backoff_audit_1207 §6.9 a28（同 a10）：扔了没见效按落点记 USE，取药 / 拿不到手按药的格号记 INV；retryTicks 作半衰期。没注入时用自带的一份（单测） */
    static final long KEY = AtomFailMemory.key(ItemIds.SPLASH_INVIS);
    private AtomFailMemory fails = new AtomFailMemory();

    private static int retry(SkillContext c) {
        return (int) c.habit.need("invisibility.retryTicks");
    }

    static long fetchPremise(Snapshot s) {
        return AtomFailMemory.sig(s.inv.slotOf(ItemIds.SPLASH_INVIS), s.inv.invisibilityInv);
    }

    private void fetchFailed(SkillContext c, Snapshot s) {
        fails.record(AtomFailMemory.Kind.INV, KEY, fetchPremise(s), (int) s.tick, retry(c));
    }

    private boolean failed(SkillContext c, Snapshot s) {
        return !fails.worth(AtomFailMemory.Kind.USE, KEY, BuffSplash.land(s), (int) s.tick, AtomFailMemory.RETRY_COST)
                || !fails.worth(AtomFailMemory.Kind.INV, KEY, fetchPremise(s), (int) s.tick, AtomFailMemory.RETRY_COST);
    }

    private static UseAtom toss() {
        return UseAtom.toss(ItemIds.SPLASH_INVIS, x -> x.self.splashUses, 40, null);
    }
}
