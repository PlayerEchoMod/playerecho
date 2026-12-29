package io.github.noncontextual.playerecho.brain.skill.sustain;

import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.control.StepAtom;
import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.skill.*;
import io.github.noncontextual.playerecho.brain.skill.style.CombatPriority;
import io.github.noncontextual.playerecho.brain.skill.style.Composition;
import io.github.noncontextual.playerecho.brain.skill.style.SplashValue;

import java.util.function.BooleanSupplier;

/** Uses real inventory clicks and a real splash; effects and consumption are observations. */
public final class SplashInvisibility implements Skill.HandOffer {
    /** 补药想做却被前提挡住时的诊断（A4 定位）：why = 第一个为假的子条件；同一原因连续只报一次 */
    public interface Listener {
        void blocked(long tick, String why);

        Listener NONE = (tick, why) -> {};
    }

    /** FETCH = 背包事务（invTxn，S2-6）进行中：拿起药 → 点快捷栏目标格 → 点回原格，开与关由事务补全 */
    private static final int IDLE = 0, FETCH = 1, AIM = 6, WAIT = 7;
    private static final int EFFECT_WINDOW = 40;
    private final BooleanSupplier handsFree;
    private final Listener listener;
    private final StepAtom retreat = new StepAtom();
    private int phase, dest, previousSlot, before, seenTotems = -1;
    /** 瞄准中落不到脚下时先挪去的那一列（SplashAim，N35）；落得到 / 不在瞄准为 null */
    private Vec3 edgeStep;
    private final FetchClose inventory = new FetchClose(0);
    private long lastTick = Long.MIN_VALUE / 2, started, next, aimSince;
    private boolean pending, restored;
    /** 这一趟瞄准中溅射范围连续空着的 tick 数（SHORT1211 §2） */
    private int clearTicks;
    static final int CLEAR_DWELL = 5;
    private io.github.noncontextual.playerecho.brain.control.Fetch fetch;
    /** 扔药的 use 原子（atoms_framework §5 第 2 步）：进 AIM 时新建，效果 = 喷溅药水的 USED 统计上升 */
    private ItemUse toss;
    private String blockedBy;

    public SplashInvisibility(BooleanSupplier handsFree) { this(handsFree, Listener.NONE); }
    public SplashInvisibility(BooleanSupplier handsFree, Listener listener) {
        this.handsFree = handsFree;
        this.listener = listener == null ? Listener.NONE : listener;
    }
    public String id() { return "splashInvisibility"; }
    @Override public java.util.Set<Resource> requested(java.util.Set<Resource> declared, Snapshot s) {
        return SplashAim.requested(declared, s, phase == FETCH);
    }
    @Override public java.util.Set<Resource> held(java.util.Set<Resource> declared, Snapshot s) {
        return SplashAim.requested(declared, s, phase == FETCH);
    }
    private static boolean reserved(Snapshot s) {
        return s.need == Need.FIGHT || s.need == Need.AVOID || s.need == Need.HEAL;
    }
    @Override public void registerActions(SkillContext c) {
        Composition.add(c, this, Composition.HANDS, s -> s.steeringOnly && !reserved(s) && s.inv.hasInvisibility(), (ctx, w) -> {
            if (phase == IDLE && splashedEnemy(ctx.snap) == null) SplashValue.renew(ctx, w);
        });
    }
    @Override public boolean holdsSelection(SkillContext c) {
        return active(c.snap.tick) && c.snap.tick - started <= 100 && (phase == FETCH || SplashAim.canLand(c.snap));
    }
    @Override public Need serves() { return Need.SUPPLY; }
    @Override
    public boolean feasible(SkillContext c) {
        if (phase == WAIT || inventory.pending() || c.habit.required("invisibility.renew") <= 0) return false;
        Snapshot s = c.snap;
        if (phase > IDLE && phase < WAIT) return true;
        if (!s.inv.hasInvisibility()) return false;
        if (!(pending || s.self.invisibilityTicks < c.habit.required("invisibility.refreshBelow")) || !SplashAim.inReach(s, false)) return false;
        if (s.tick < next || failed(c, s)) return false;
        String why = blocker(s);
        if ("air".equals(why)) why = null;
        return why == null && !SplashAim.handLocked(s, s.inv.slotOf(ItemIds.SPLASH_INVIS));
    }
    public boolean ready(SkillContext c) { return feasible(c); }
    @Override public boolean maintains(SkillContext c) { return phase != IDLE || inventory.pending() || (!c.snap.steeringOnly || chosen(c)) && feasible(c); }
    public SkillRun start(SkillContext c) { throw new UnsupportedOperationException("mounted"); }
    public boolean active(long tick) { return phase > IDLE && phase < WAIT && tick - lastTick <= 1; }
    /** 上一次挡住补药的子条件（null = 没被挡）；GameTest 与诊断读 */
    public String blockedBy() { return blockedBy; }

    // LOOP1226
    static Snapshot.EnemyView splashedEnemy(Snapshot s) {
        var hit = SplashPath.offer(s);
        for (Snapshot.EnemyView e : s.locatedEnemies())
            if ((hit == null ? Mechanics.splashStrength(s.self.pos, e.pos, e.eye, 0) : hit.on(e, 0)) > 0) return e;
        return null;
    }

    /** 身体前提：第一个为假的子条件，全满足为 null（原 safe 的合取，逐项拆开供诊断） */
    private String blocker(Snapshot s) {
        if (!handsFree.getAsBoolean()) return "handsBusy";
        if (phase != FETCH && (s.mace.inventoryBusy || s.descend.screenOpen || !s.inv.cursorEmpty)) return "screen";
        if (SplashPath.moving(s) && (pending || phase == AIM) && s.inv.hasInvisibility() && !SplashAim.canLand(s)) return "air";
        if (s.self.usingItem) return "usingItem";
        if (s.hpLow) return "hpLow";
        if (s.situation == Situation.ESCAPE) return "escape";
        if (s.inv.slotLock != 0 && !(phase == AIM && s.inv.selected == s.inv.slotOf(ItemIds.SPLASH_INVIS))) return "slotLock";
        if (phase != IDLE && SplashAim.handLocked(s, s.inv.slotOf(ItemIds.SPLASH_INVIS))) return "postureHand";
        if (phase != FETCH && pending && s.inv.hasInvisibility() && !SplashAim.inReach(s, false)) return "noSplashImpact";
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
        if (c.habit.required("invisibility.renew") <= 0 && phase != WAIT) {
            if (phase == FETCH && (s.descend.screenOpen || !fetch.finished()))
                inventory.begin(s, run, out);
            phase = IDLE; pending = false; fetch = null; toss = null;
            return Status.RUNNING;
        }
        int threshold = (int) c.habit.need("invisibility.refreshBelow");
        if (seenTotems >= 0 && s.self.totemUses > seenTotems) pending = true;
        seenTotems = s.self.totemUses;
        if (s.self.invisibilityTicks < threshold) pending = true;
        if (phase == WAIT) {
            toss.tick(s, run, null, false);
            var result = toss.result();
            long age = s.tick - toss.sentAt();
            if (!restored && result != null) {
                if (result.done() && age <= AtomResult.REPORT_TICKS
                        && !CombatPriority.retreating(s) && ItemUse.canRestore(s, dest, previousSlot))
                    out.submit(UseAtom.release(run).select(previousSlot));
                restored = true;
            }
            if (result != null && !result.done()) {
                blocked(s.tick, result.reason());
                next = s.tick + retry(c);
            } else if (result != null && age <= EFFECT_WINDOW && s.self.invisibilityTicks > before
                    && s.self.invisibilityTicks >= threshold) pending = false;
            else if (age >= EFFECT_WINDOW) {
                fails.record(AtomFailMemory.Kind.USE, KEY, BuffSplash.land(s), (int) s.tick, retry(c));
            } else return Status.RUNNING;
            phase = IDLE;
            toss = null;
            return Status.RUNNING;
        }
        if (phase == FETCH && fetch.finished()) {
            boolean done = fetch.done();
            fetch = null;
            if (!done) { phase = IDLE; fetchFailed(c, s); return Status.RUNNING; }
            aim(s.tick);
        }
        String why = phase != FETCH && s.handAssigned() && !id().equals(s.parallel) ? "handsBusy" : blocker(s);
        // 取药不用站地上（作者 11-06「要用时当场拿，含战斗中」、11-08 再确认）：药还在背包时离地也照取、取的那一笔离地也不中止，只有扔要着地。
        // 交战中跳着打的 Wraith 每次 retryTicks 到点多半在空中，改前取药一直等 air（ac_splash_engaged：why=air）
        if ("air".equals(why) && (phase == IDLE && s.inv.slotOf(ItemIds.SPLASH_INVIS) < 0 || phase == FETCH)) why = null;
        // 交战门（S2-2：有可感知威胁不开背包、取药途中有威胁关背包）撤掉：作者 11-06「要用时当场拿，1 tick（含战斗中）」，取药走取物原子（hotbar_v2 §2）
        if (why == null && phase != IDLE && s.tick - started > 100) why = "timeout";
        if (why != null) {
            blocked(s.tick, why);
            if (phase == FETCH && (s.descend.screenOpen || !fetch.finished())) {
                inventory.begin(s, run, out);
            }
            phase = IDLE; fetch = null; toss = null;
            // 前提挡住不推后（§6.9 a28，同 a10）；超时放弃的 next 是防抖（c）
            if (why.equals("timeout")) next = s.tick + retry(c);
            return Status.RUNNING;
        }
        if (phase == IDLE) {
            if (!pending || s.tick < next || failed(c, s)) return Status.RUNNING;
            // SHORT1211 §1
            if (s.steeringOnly && !chosen(c)) return Status.RUNNING;
            if (reserved(s)) { blocked(s.tick, "need:" + s.need.key()); return Status.RUNNING; }
            int slot = s.inv.slotOf(ItemIds.SPLASH_INVIS);
            if (slot < 0 && s.inv.invisibilityInv < 0) return Status.RUNNING;
            // 仪态锁死手上（作者 11-08）：主手归仪态、药不在手上能用的格就不换手去扔，pending 留着
            if (SplashAim.handLocked(s, slot)) { blocked(s.tick, "postureHand"); return Status.RUNNING; }
            blockedBy = null;
            previousSlot = s.inv.selected;
            started = s.tick;
            if (slot >= 0) aim(s.tick);
            else {
                // 取物原子（hotbar_v2 §2）：目标格只问 LoadoutPlan.target（不换下选中格，即原来的切回格）
                fetch = io.github.noncontextual.playerecho.brain.control.Fetch.toHotbar(s, s.inv.invisibilityInv, ItemIds.SPLASH_INVIS, c.habit, null);
                if (fetch == null) { phase = IDLE; fetchFailed(c, s); return Status.RUNNING; }
                phase = FETCH;
            }
        }
        if (phase == FETCH) inventory.submit(run, out, fetch.txn());
        if (phase == AIM) {
            int slot = s.inv.slotOf(ItemIds.SPLASH_INVIS);
            if (slot < 0) { phase = IDLE; fetchFailed(c, s); return Status.RUNNING; }
            // docs/design/utility_1206.md §U1.2
            Snapshot.EnemyView enemy = splashedEnemy(s);
            // SHORT1211 §2
            if (enemy == null) clearTicks++; else if (clearTicks < CLEAR_DWELL) clearTicks = 0;
            if (enemy != null && clearTicks < CLEAR_DWELL) {
                if (SplashPath.moving(s)) return Status.RUNNING;
                out.submit(MendRepair.retreat(run, s, enemy, retreat, null).put(Channel.MOUSE_L, Button.RELEASE));
                aimSince = s.tick;
                return Status.RUNNING;
            }
            edgeStep = SplashAim.activeEdgeStep(s, aimSince);
            boolean aligned = SplashAim.readyToThrow(s, slot, 80, c.habit.need("splash.settle"), aimSince, edgeStep);
            Intent it = toss.tick(s, run, () -> HotbarSlot.locked(slot), aligned);
            // 前提没了（药在冷却）：同快捷栏没药
            if (it == null) { phase = IDLE; fetchFailed(c, s); return Status.RUNNING; }
            out.submit(SplashAim.aim(it, s).put(Channel.MOUSE_L, Button.RELEASE));
            if (aligned) { dest = slot; before = s.self.invisibilityTicks; phase = WAIT; restored = false; }
        }
        if (phase != WAIT && !SplashPath.moving(s)) out.submit(SplashAim.stanceIntent(run, s, phase == AIM ? edgeStep : null));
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
        var memory = c.fails == null ? fails : c.fails;
        return !memory.worth(AtomFailMemory.Kind.USE, KEY, BuffSplash.land(s), (int) s.tick, AtomFailMemory.RETRY_COST)
                || !memory.worth(AtomFailMemory.Kind.INV, KEY, fetchPremise(s), (int) s.tick, AtomFailMemory.RETRY_COST);
    }

    private void aim(long tick) {
        phase = AIM;
        aimSince = tick;
        clearTicks = 0;
        toss = ItemUse.toss(ItemIds.SPLASH_INVIS, x -> x.self.splashUses, EFFECT_WINDOW, null);
    }
}
