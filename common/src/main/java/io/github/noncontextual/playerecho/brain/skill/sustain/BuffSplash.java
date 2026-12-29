package io.github.noncontextual.playerecho.brain.skill.sustain;

import io.github.noncontextual.playerecho.brain.skill.style.Composition;
import io.github.noncontextual.playerecho.brain.skill.style.SplashValue;
import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.skill.*;
import com.google.gson.JsonObject;
import io.github.noncontextual.playerecho.brain.skill.style.CombatPriority;

import static io.github.noncontextual.playerecho.brain.data.JsonReq.integer;
import static io.github.noncontextual.playerecho.brain.data.JsonReq.num;

import java.util.Set;
import java.util.function.BooleanSupplier;

/** 往自己脚下扔喷溅药：背包里每一瓶按它的属性算分（{@link SplashValue}），扔分数最高且大于 0 的那瓶 */
public final class BuffSplash implements Skill.HandOffer {
    private static final String HEALING = Snapshot.BuffView.HEALING;

    public record Params(double minPitch, int settle, int effectWindow, int failTicks, int retryTicks, int timeout) {
        /** skills/buffSplash.json；缺键抛（AG1128 R6 S-T9：数值只在 JSON） */
        public static Params of(JsonObject o) {
            return new Params(num(o, "minPitch"), integer(o, "settle"),
                    integer(o, "effectWindow"), integer(o, "failTicks"), integer(o, "retryTicks"), integer(o, "timeout"));
        }
    }

    /** 扔完能做什么（{@link SplashValue#follow}）隔几 tick 重算一次 */
    private static final int FOLLOW_EVERY = 5;
    private static final int IDLE = 0, FETCH = 1, AIM = 2, WAIT = 3;
    private static final String[] PHASES = {"IDLE", "FETCH", "AIM", "WAIT"};
    /** 诊断（R2-5，11-05 夜）：治疗那一份失败 / 放弃 / 放下时交出一行（阶段、原因、tick），宿主 debug 时装上 */
    public static volatile java.util.function.Consumer<String> debug;
    private final BooleanSupplier handsFree;
    private final Params p;
    private int phase, source, dest, previousSlot, failures;
    /** 瞄准中落不到脚下时先挪去的那一列（SplashAim，N35）；落得到 / 不在瞄准为 null */
    private Vec3 edgeStep;
    private final FetchClose inventory = new FetchClose(0);
    private long lastTick = Long.MIN_VALUE / 2, started, next = Long.MIN_VALUE / 2, aimSince, deniedAt = Long.MIN_VALUE / 2;
    private boolean restored, healing;
    private double before;
    /** 手上这一瓶的选择器与属性；回血那一份只看选择器，bottle 为 null */
    private String selector;
    private Snapshot.BuffView.Bottle bottle, quoted;
    private long quotedAt = Long.MIN_VALUE;
    private record Follow(long tick, double value) {}
    private final java.util.Map<String, Follow> follows = new java.util.HashMap<>();
    private io.github.noncontextual.playerecho.brain.control.Fetch fetch;
    private ItemUse toss;
    private SplashPath.Hit released;
    private int useWindow;
    private double power;

    @Override public Set<Resource> requested(Set<Resource> declared, Snapshot s) {
        return declared.isEmpty() ? declared : SplashAim.requested(declared, s, phase == FETCH);
    }

    @Override public Set<Resource> held(Set<Resource> declared, Snapshot s) {
        return SplashAim.requested(declared, s, phase == FETCH);
    }
    private String blockedBy, pendingTrace;
    private int thrown;
    private boolean healOnly, lastingOnly;
    private BuffSplash peer;

    public BuffSplash(BooleanSupplier handsFree, Params p) {
        this.handsFree = handsFree;
        this.p = java.util.Objects.requireNonNull(p, "params");
    }

    /** 姿态那一份：只有瞬间治疗的瓶子交给回血做法那一份，带持续效果的照样归这里 */
    public BuffSplash withoutHeal() {
        lastingOnly = true;
        return this;
    }

    /** 回血做法那一份（挂载 buffHeal）：只管治疗药，被选中才丢 */
    public BuffSplash healOnly() {
        healOnly = true;
        return this;
    }

    /** 同一个兵的另一份：它在取药 / 瞄准时这一份不开始 */
    public BuffSplash peer(BuffSplash other) {
        peer = other;
        other.peer = this;
        return this;
    }

    @Override public void registerActions(SkillContext c) {
        if (healOnly) Composition.add(c, this, Composition.SEPARATION | Composition.HANDS | Composition.HEALTH, (ctx, w) -> {
            double wait = delay(ctx, w.time());
            if (wait >= 0 && (wait == 0 || !w.live())) Composition.splash(ctx, w, wait);
        });
        else Composition.add(c, this, Composition.HANDS, s -> s.steeringOnly && !s.buff.bottles.isEmpty(), (ctx, w) -> {
            var s = ctx.snap;
            if (phase != IDLE || s.tick < next
                    || !s.inv.cursorEmpty || s.inv.slotLock > 0 || s.descend.screenOpen || s.mace.inventoryBusy
                    || peer != null && peer.active(s.tick)) return;
            var bottles = s.buff.bottles;
            for (int i = 0; i < bottles.size(); i++) {
                var b = bottles.get(i);
                if (!mine(b) || !reachable(b.selector(), s) || failed(ctx.fails, b.selector(), s)) continue;
                w.option(i);
                SplashValue.offer(ctx, w, b);
            }
        }, i -> {
            quoted = c.snap.buff.bottles.get(i);
            quotedAt = c.snap.tick;
        });
    }

    private boolean mine(Snapshot.BuffView.Bottle b) { return !lastingOnly || b.dose().ticks() > 0; }

    @Override public boolean holdsSelection(SkillContext c) {
        return active(c.snap.tick) && c.snap.tick - started <= p.timeout && (phase == FETCH || SplashAim.canLand(c.snap));
    }

    public String id() { return healOnly ? "buffSplash:heal" : "buffSplash"; }
    @Override
    public Need serves() { return healOnly ? Need.HEAL : null; }

    /** 回血做法那一份的可行性（只看手段）：在丢，或有治疗药且手上能用（仪态锁死手上）、没满血、不在失败记忆里；姿态那一份恒真 */
    @Override
    public boolean feasible(SkillContext c) {
        if (!healOnly) return true;
        Snapshot s = c.snap;
        if (phase == FETCH) return true;
        if (s.self.hp >= s.self.maxHp || delay(c, 0) != 0) return false;
        if (SplashPath.moving(s) && (!handsFree.getAsBoolean() || s.self.usingItem || s.descend.screenOpen
                || s.mace.inventoryBusy || !s.inv.cursorEmpty || phase == IDLE && s.inv.slotLock != 0)) return false;
        return SplashAim.canLand(s);
    }

    /** 从现在起第 at tick 想扔治疗药，还要等几 tick；扔不了为负 */
    private double delay(SkillContext c, double at) {
        Snapshot s = c.snap;
        if (phase == WAIT || !reachable(HEALING, s) || phase == IDLE && failed(c.fails, HEALING, s)) return -1;
        return phase == IDLE ? Math.max(0, next - s.tick - at) : 0;
    }

    public boolean ready(SkillContext c) { return feasible(c); }

    /** 治疗药已扔出、还没看到加血（LOWHP1223：这段时间回血没事可做，需要层据此回去打） */
    public boolean healInFlight(Snapshot s) {
        if (!healOnly || phase != WAIT || toss == null || s.self.hp > before || !toss.thrown(s)) return false;
        long age = s.tick - toss.sentAt();
        return age > 0 && age < (released == null ? Mechanics.SPLASH_FALL : released.ticks());
    }

    public void pendingImpact(Snapshot s) {
        s.buff.healInFlight = healInFlight(s);
        s.buff.pendingImpact = s.buff.healInFlight ? released : null;
        s.buff.impactAge = s.buff.healInFlight ? (int) (s.tick - toss.sentAt()) : 0;
        s.buff.pendingPower = power;
    }

    @Override
    public double value(SkillContext c) {
        return healOnly ? io.github.noncontextual.playerecho.brain.skill.style.NeedValue.splashHeal(c.snap) : Double.NaN;
    }

    /** 回血做法那一份取药 / 瞄准到一半：丢完这一瓶（维持类续做），换了主技能也不半途放下开着的背包 */
    @Override
    public boolean maintains(SkillContext c) { return healOnly && (phase != IDLE || inventory.pending()); }

    // MC1223 C1
    @Override
    public double commitment(SkillContext c) {
        return healOnly && (phase == FETCH || phase == AIM) && chosen(c)
                && io.github.noncontextual.playerecho.brain.skill.style.NeedValue.finishHeal(c.snap, true) ? Sustain.FINISH_LOCK : 0;
    }

    /**
     * 挂起（门控跳过 / 承诺锁被致死切换超过）：瞄准中的放下回 IDLE，不占手、不写失败记忆（R2-5）；取药事务照做完（维持类续做，不半途丢下开着的背包），
     * 已扔出在确认效果的不动
     */
    @Override
    public void suspend(SkillRun r, SkillContext c) {
        if (healOnly && phase == AIM) putDown(c.snap.tick, "suspended");
    }

    @Override
    public void skipped(SkillContext c) {
        flushTrace();
    }

    /**
     * 单击那一捆被仲裁拒了：药没离手，算放下（R2-5）——不写失败记忆、回 IDLE（这一 tick 放开承诺锁）；仍被选中就下一 tick 重新瞄准，
     * 原先的切回格与开始时刻沿用（超时照算）
     */
    @Override
    public void denied(SkillRun r, Intent i) {
        Skill.HandOffer.super.denied(r, i);
        if (phase != WAIT || i.get(Channel.MOUSE_R) != Button.CLICK) return;
        deniedAt = lastTick;
        putDown(lastTick, "denied");
    }

    /**
     * 这一份此刻该丢哪一瓶，没有为 false：回血那一份 = 被选中、有治疗药、没满血、不在失败记忆里；另一份取分数最高且大于 0 的。
     * lock = 按仪态锁死手上筛（false 只在诊断里用：被锁挡住的那一瓶）
     */
    private boolean pickHere(SkillContext c, boolean lock) {
        Snapshot s = c.snap;
        bottle = null;
        selector = HEALING;
        if (healOnly)
            return !defer(s) && chosen(c) && s.buff.hasHealing(s.inv) && (!lock || reachable(HEALING, s)) && s.self.hp < s.self.maxHp
                    && !failed(c.fails, HEALING, s);
        if (s.steeringOnly && id().equals(s.parallel))
            bottle = quotedAt == s.tick && reachable(quoted.selector(), s) ? quoted : null;
        else bottle = pick(c, lock);
        if (bottle != null) selector = bottle.selector();
        return bottle != null;
    }

    static boolean failed(AtomFailMemory fails, String selector, Snapshot s) {
        return fails != null && (!fails.worth(AtomFailMemory.Kind.USE, selector.hashCode(), land(s), (int) s.tick, cost(selector, s))
                || !fails.worth(AtomFailMemory.Kind.INV, selector.hashCode(), fetchPremise(selector, s), (int) s.tick, cost(selector, s)));
    }

    static long land(Snapshot s) {
        return AtomFailMemory.sig((long) Math.floor(s.self.pos.x()), s.self.onGround ? (long) Math.floor(s.self.pos.y()) : Long.MIN_VALUE,
                (long) Math.floor(s.self.pos.z()));
    }

    static double cost(String selector, Snapshot s) {
        return AtomFailMemory.cost(HEALING.equals(selector) ? s.self.hp / Math.max(1, s.self.maxHp) : 1);
    }

    /** 取药失败（§6.7 a10）：前提 = 这种药在快捷栏的格号、在背包主区的格号 */
    static long fetchPremise(String selector, Snapshot s) {
        return AtomFailMemory.sig(s.inv.slotOf(selector), s.inv.packSlots.getOrDefault(selector, -1));
    }

    private void fetchFailed(SkillContext c, Snapshot s) {
        if (c.fails != null) c.fails.record(AtomFailMemory.Kind.INV, selector.hashCode(), fetchPremise(selector, s), (int) s.tick, p.retryTicks);
    }

    /** 有这种药、且主手没被仪态锁住它（{@link SplashAim#handLocked}） */
    static boolean reachable(String selector, Snapshot s) {
        return Snapshot.BuffView.carried(s.inv, selector) && !SplashAim.handLocked(s, s.inv.slotOf(selector));
    }
    public SkillRun start(SkillContext c) { throw new UnsupportedOperationException("mounted"); }
    /** 取药 / 低头扔的 tick（近战段与命令段不跑，别的补给类技能让开） */
    public boolean active(long tick) { return phase > IDLE && phase < WAIT && tick - lastTick <= 1; }

    /** 本 tick 要扔治疗且前提成立：宿主据此不让 Sustain 开吃。挂载在 Sustain 之前，同 tick 先算 */
    public boolean healPending(long tick) { return healing && tick - lastTick <= 1; }
    /** 上一次挡住扔药的前提（null = 没被挡）；GameTest 与诊断读 */
    public String blockedBy() { return blockedBy; }
    /** 扔出且确认了效果的次数（GameTest 读） */
    public int thrown() { return thrown; }
    /** 扔了没看到效果的次数 */
    public int failures() { return failures; }

    /**
     * 分数最高且大于 0 的那一瓶，没有为 null。逃生情境先逃（P2-34 回归：先丢药再扔珍珠，落点短约 1 格）不在这里判：
     * 是手门的事（SkillClaims buff 的 when = !ESCAPE_SIT，逃生开始时打断表挂起丢药，X1 第 5 步）
     */
    Snapshot.BuffView.Bottle pick(SkillContext c, boolean lock) {
        Snapshot s = c.snap;
        var bottles = s.buff.bottles;
        if (bottles.isEmpty() || defer(s)) return null;
        SplashPath.Hit hit = null;
        boolean aimed = false;
        Snapshot.BuffView.Bottle best = null;
        double top = 0;
        for (int i = 0; i < bottles.size(); i++) {
            var b = bottles.get(i);
            if (!mine(b) || lock && SplashAim.handLocked(s, s.inv.slotOf(b.selector())) || failed(c.fails, b.selector(), s)) continue;
            if (!aimed) {
                hit = SplashPath.offer(s);
                aimed = true;
            }
            double value = score(c, b, hit);
            if (value > top) {
                best = b;
                top = value;
            }
        }
        return best;
    }

    private double score(SkillContext c, Snapshot.BuffView.Bottle b, SplashPath.Hit hit) {
        var f = follows.get(b.selector());
        if (f == null || c.snap.tick - f.tick >= FOLLOW_EVERY)
            follows.put(b.selector(), f = new Follow(c.snap.tick, SplashValue.follow(c, b, hit)));
        return SplashValue.score(c.snap, b, hit, f.value);
    }

    private boolean defer(Snapshot s) {
        if (id().equals(s.parallel)) return false;
        if ((s.parallel != null || s.steeringOnly && !healOnly) && phase == IDLE) return true;
        return healOnly && CombatPriority.retreating(s);
    }

    /** 身体前提：第一个为假的子条件，全满足为 null。 */
    String blocker(Snapshot s) {
        if (phase != IDLE && defer(s)) return "escape";
        if (!handsFree.getAsBoolean() || phase == IDLE && peer != null && peer.phase > IDLE && peer.phase < WAIT) return "handsBusy";
        if (phase != IDLE && SplashAim.handLocked(s, s.inv.slotOf(selector))) return "postureHand";
        // COMPOSE1227
        if (phase != FETCH && SplashPath.moving(s) && s.mace.inventoryBusy) return "handsBusy";
        if (s.self.usingItem) return "usingItem";
        // SHORT1211 §3
        if (phase == IDLE && s.inv.slotLock != 0) return "slotLock";
        // 取药事务自己开关背包（低档逐 tick 走时中途界面开着）；其余时候界面开着 = 别人的界面
        if (phase != FETCH && s.descend.screenOpen) return "screen";
        return null;
    }

    /** 扔中了会变大的观察量：带持续效果的看剩余 tick，只治疗的看血量 */
    private double observe(Snapshot s) {
        return bottle == null || bottle.dose().ticks() <= 0 ? s.self.hp : s.buff.left(bottle.dose());
    }

    public Status tick(SkillRun run, SkillContext c, IntentSink out) {
        flushTrace();
        Status st = step(run, c, out);
        flushTrace();
        return st;
    }

    private Status step(SkillRun run, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        // 等加血时换去打、没再被叫：结果没人看着，不拿现在的血量判上一瓶（LOWHP1223）
        lastTick = s.tick;
        healing = false;
        Status close = inventory.tick(s, run, out);
        if (close == Status.FAILURE) {
            failures++;
            next = s.tick + p.retryTicks;
        }
        if (close != Status.SUCCESS) return close;
        if (phase == WAIT) {
            toss.tick(s, run, null, false);
            AtomResult r = toss.result();
            long age = s.tick - toss.sentAt();
            if (!restored && r != null) {
                if (r.done() && age <= AtomResult.REPORT_TICKS
                        && !CombatPriority.retreating(s) && ItemUse.canRestore(s, dest, previousSlot))
                    out.submit(UseAtom.release(run).select(previousSlot));
                restored = true;
            }
            // 没被选中时没扔出去（noThrow）：药没离手，算放下，不写失败记忆（R2-5）
            if (r != null && "denied".equals(r.reason())) {
                deniedAt = s.tick;
                putDown(s.tick, "denied");
            } else if (r != null && !r.done() && healOnly && "noThrow".equals(r.reason()) && !chosen(c)) putDown(s.tick, "notChosen:noThrow");
            else if (r != null && !r.done()) failed(c, s, r.reason());
            else if (r != null && r.done() && age <= useWindow && observe(s) > before) {
                thrown++;
                phase = IDLE;
            }
            else if (age >= useWindow) failed(c, s, "noEffect");
            return Status.RUNNING;
        }
        boolean fetched = phase == FETCH && fetch.finished();
        if (fetched) {
            AtomResult result = fetch.result();
            fetch = null;
            if (!result.done()) {
                trace(s.tick, "abort", "fetch:" + result.reason());
                phase = IDLE;
                fetchFailed(c, s);
                return Status.RUNNING;
            }
            phase = AIM;
            aimSince = s.tick;
            toss = toss();
        }
        if (phase == AIM && !chosen(c) && (healOnly || s.steeringOnly)) {
            putDown(s.tick, "notChosen");
            return Status.RUNNING;
        }
        String why = blocker(s);
        if (why == null && phase == AIM && !SplashAim.canLand(s)) why = "noSplashImpact";
        // SHORT1211 §2
        if (why == null && fetched && !(healOnly ? s.self.hp < s.self.maxHp : score(c, bottle, null) > 0)) why = "notWanted";
        if (why == null && phase != IDLE && s.tick - started > p.timeout) why = "timeout";
        if (why != null) {
            if (phase != IDLE || pickHere(c, true)) blockedBy = why;
            abort(s, out, run, why.equals("timeout") ? p.retryTicks : 0, why);
            return Status.RUNNING;
        }
        if (phase == IDLE) {
            if (s.tick < next || !s.inv.cursorEmpty) return Status.RUNNING;
            if (!pickHere(c, true)) {
                if (s.mainHeld() && pickHere(c, false)) blockedBy = "postureHand";
                return Status.RUNNING;
            }
            if (!SplashAim.canLand(s)) { blockedBy = "noSplashImpact"; return Status.RUNNING; }
            blockedBy = null;
            // 单击被拒放下后紧接着重来：手上已是药格，切回格与开始时刻沿用上一次
            if (s.tick - deniedAt > 2) {
                previousSlot = s.inv.selected;
                started = s.tick;
            }
            int slot = s.inv.slotOf(selector);
            if (slot >= 0) { phase = AIM; aimSince = s.tick; toss = toss(); }
            else {
                // 取物原子（hotbar_v2 §2）：目标格只问 LoadoutPlan.target（不换下选中格，即原来的切回格）
                fetch = io.github.noncontextual.playerecho.brain.control.Fetch.toHotbar(s, s.inv.packSlots.getOrDefault(selector, -1), selector, c.habit, null);
                if (fetch == null) { trace(s.tick, "abort", "noHotbarSlot"); healing = false; fetchFailed(c, s); return Status.RUNNING; }
                source = fetch.from(); dest = fetch.to(); phase = FETCH;
            }
        }
        healing = HEALING.equals(selector);
        if (phase == FETCH) inventory.submit(run, out, fetch.txn());
        if (phase == AIM) {
            int slot = s.inv.slotOf(selector);
            if (slot < 0) { trace(s.tick, "abort", "noSlot"); phase = IDLE; healing = false; fetchFailed(c, s); return Status.RUNNING; }
            edgeStep = SplashAim.activeEdgeStep(s, aimSince);
            boolean aligned = SplashAim.readyToThrow(s, slot, p.minPitch, p.settle, aimSince, edgeStep);
            if (aligned) {
                before = observe(s);
                dest = slot;
                power = s.buff.healPower;
                projected(SplashPath.offer(s));
            }
            Intent it = toss.tick(s, run, () -> new HotbarSlot(slot), aligned);
            // 前提没了（药在冷却）：同快捷栏没药
            if (it == null) { trace(s.tick, "abort", "premise:" + (toss.result() == null ? "-" : toss.result().reason())); phase = IDLE; healing = false; fetchFailed(c, s); return Status.RUNNING; }
            out.submit(SplashAim.aim(it, s, aligned && released != null ? this::projected : null).put(Channel.MOUSE_L, Button.RELEASE));
            if (aligned) { phase = WAIT; restored = false; }
        }
        if (phase != WAIT && !SplashPath.moving(s)) out.submit(SplashAim.stanceIntent(run, s, phase == AIM ? edgeStep : null));
        return Status.RUNNING;
    }

    /** 扔了没看到效果：同一种药同一落点按 failTicks 半衰期再扔（不原样连扔），换了落点或别的种类照常（§6.7 a10） */
    private void projected(SplashPath.Hit hit) {
        released = hit;
        useWindow = p.effectWindow + (hit == null ? 0 : Math.max(0, hit.ticks() - Mechanics.SPLASH_FALL));
    }

    private void failed(SkillContext c, Snapshot s, String why) {
        trace(s.tick, "failed", why);
        failures++;
        if (c.fails != null) c.fails.record(AtomFailMemory.Kind.USE, selector.hashCode(), land(s), (int) s.tick, p.failTicks);
        phase = IDLE;
    }

    /** 放弃这一次（前提没了 / 不再需要 / 超时）：开着的背包关掉，wait tick 后再判 */
    private void abort(Snapshot s, IntentSink out, SkillRun run, int wait, String why) {
        if (phase != IDLE) trace(s.tick, "abort", why);
        if (phase != IDLE && (s.descend.screenOpen || phase == FETCH && fetch != null && !fetch.finished())) {
            inventory.begin(s, run, out);
        }
        phase = IDLE; fetch = null;
        if (wait > 0) next = s.tick + wait;
    }

    /** 药没离手（没被选中 / 单击被拒 / 被挂起）：回 IDLE，不写失败记忆、不等重试（R2-5）。只在瞄准 / 单击后等使用计数时调，没有开着的背包要关 */
    private void putDown(long tick, String why) {
        trace(tick, "putDown", why);
        phase = IDLE;
        fetch = null;
        healing = false;
    }

    /**
     * 治疗那一份的诊断行：先记下，在 tick 结束 / 下一次 tick / 被跳过时交出（宿主名只在大脑跑技能时读得到；仲裁回调 denied、换需要时的 suspend 在那之外）
     */
    private void trace(long tick, String what, String why) {
        if (!healOnly || debug == null) return;
        String m = "heal " + what + " phase=" + PHASES[phase] + " reason=" + why + " t" + tick;
        pendingTrace = pendingTrace == null ? m : pendingTrace + " | " + m;
    }

    private void flushTrace() {
        var d = debug;
        String m = pendingTrace;
        pendingTrace = null;
        if (d != null && m != null) d.accept(m);
    }

    private ItemUse toss() {
        return ItemUse.toss(selector, x -> x.self.splashUses, p.effectWindow, null);
    }
}
