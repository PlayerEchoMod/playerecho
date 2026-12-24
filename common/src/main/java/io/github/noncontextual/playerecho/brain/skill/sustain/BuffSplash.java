package io.github.noncontextual.playerecho.brain.skill.sustain;

import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.skill.*;
import com.google.gson.JsonObject;
import io.github.noncontextual.playerecho.brain.skill.style.CombatPriority;

import static io.github.noncontextual.playerecho.brain.data.JsonReq.integer;
import static io.github.noncontextual.playerecho.brain.data.JsonReq.num;

import java.util.Set;
import java.util.function.BooleanSupplier;

/**
 * 增益与治疗药水（pvp_skills_0806 §1）：一个技能管四种喷溅药，机制同 SplashInvisibility——快捷栏有药直接选，在主背包用背包事务换到快捷栏，
 * 低头到 minPitch 以上单击扔在脚下，效果（身上出现对应状态效果；治疗看血量上升）是观察结果。
 * v3_contracts §6 M5-A：每兵两份——姿态那一份（{@link #withoutHeal}）管抗火 / 力量 / 迅捷，随时可丢；回血那一份（{@link #healOnly}，挂载 buffHeal）
 * 是回血需要的做法「喷治疗」：被需要层 + 候选集选中才丢，可行 = 有治疗药、没满血、不在失败记忆里；与吃 / 拉开再吃按期望血量差比
 * （UTIL1211 第 3 步之四，NeedValue.splashHeal；取代残血 × 100 / 否则 × 0.1）。两份抢同一只手：另一份在取药 / 瞄准时这一份不开始（{@link #peer}）。单独 new 出来的一份照旧管四种（单测）。
 * 兵不喝药：内置 kit 只有喷溅药（作者 11-08「kit 药水都换成喷的，不要喝的」），四个选择器也只认喷溅瓶（SnapshotBuilder.buffPotion）。
 * 仪态锁死手上（作者 11-08）：主手归仪态、药不在手上能用的格（{@link SplashAim#handLocked}）就不开始、在做的放弃（postureHand），不低头、不取药
 */
public final class BuffSplash implements Skill {
    /** 序号 = 触发优先级 = Snapshot.BuffView.SELECTORS 下标 */
    public enum Kind {
        HEAL, FIRE, STRENGTH, SWIFTNESS, TURTLE;

        public String selector() { return Snapshot.BuffView.SELECTORS[ordinal()]; }

        /** 失败记忆的目标键（AtomFailMemory.USE） */
        long key() { return selector().hashCode(); }
    }

    public record Params(double healHp, double healEnemyRange, int healHurtWindow, int fireRenewBelow, Strength strength, int strengthRenewBelow,
                         double chaseBeyond, double leaderBeyond, int swiftnessRenewBelow, double maxFall, double minPitch, int settle,
                         int effectWindow, int failTicks, int retryTicks, int timeout, Turtle turtle) {
        /** skills/buffSplash.json；缺键抛（AG1128 R6 S-T9：数值只在 JSON） */
        public static Params of(JsonObject o) {
            return new Params(num(o, "heal.hpAtOrBelow"), num(o, "heal.enemyRange"), integer(o, "heal.hurtWindow"), integer(o, "fire.renewBelow"),
                    new Strength(num(o, "strength.enemyRange"), num(o, "strength.near"), num(o, "strength.close"), num(o, "strength.hurt"), num(o, "strength.hurtTicks"), num(o, "strength.cost")), integer(o, "strength.renewBelow"), num(o, "swiftness.chaseBeyond"), num(o, "swiftness.leaderBeyond"),
                    integer(o, "swiftness.renewBelow"), num(o, "maxFall"), num(o, "minPitch"), integer(o, "settle"),
                    integer(o, "effectWindow"), integer(o, "failTicks"), integer(o, "retryTicks"), integer(o, "timeout"),
                    new Turtle(num(o, "turtle.engageRange"), num(o, "turtle.farSpan"), num(o, "turtle.far"), num(o, "turtle.calmTicks"), num(o, "turtle.preEntry"),
                            num(o, "turtle.close"), num(o, "turtle.chase"), num(o, "turtle.avoid"), num(o, "turtle.coverTicks"), num(o, "turtle.cover"), num(o, "turtle.cost")));
        }
    }

    /** HUM1223：入场前喝。range 内有敌人记 1 分，贴近（near→0）减 close，刚挨打（hurtTicks 内线性消退）减 hurt，超过 cost 才扔 */
    public record Strength(double range, double near, double close, double hurt, double hurtTicks, double cost) {}

    /** 神龟的效用权重（DEP1206 第 3 轮；C1）：远处 / 入场前加分，贴脸 / 追击 / 避险减分，身上还有抗性减分，超过 cost 才扔 */
    public record Turtle(double engageRange, double farSpan, double far, double calmTicks, double preEntry, double close, double chase, double avoid,
                         double coverTicks, double cover, double cost) {}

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
    private long lastTick = Long.MIN_VALUE / 2, started, sent, next = Long.MIN_VALUE / 2, aimSince, lastHurt = Long.MIN_VALUE / 2, lastClose = Long.MIN_VALUE / 2,
            deniedAt = Long.MIN_VALUE / 2;
    private boolean restored, healing;
    private double before;
    private Kind kind;
    private io.github.noncontextual.playerecho.brain.control.Fetch fetch;
    private UseAtom toss;
    private String blockedBy, pendingTrace;
    private final int[] thrown = new int[Kind.values().length];
    private java.util.Set<Kind> kinds = java.util.EnumSet.allOf(Kind.class);
    private boolean healOnly;
    private BuffSplash peer;

    public BuffSplash(BooleanSupplier handsFree, Params p) {
        this.handsFree = handsFree;
        this.p = java.util.Objects.requireNonNull(p, "params");
    }

    /** 姿态那一份：治疗药交给回血做法那一份 */
    public BuffSplash withoutHeal() {
        kinds = java.util.EnumSet.of(Kind.FIRE, Kind.STRENGTH, Kind.SWIFTNESS, Kind.TURTLE);
        return this;
    }

    /** 回血做法那一份（挂载 buffHeal）：只管治疗药，被选中才丢 */
    public BuffSplash healOnly() {
        kinds = java.util.EnumSet.of(Kind.HEAL);
        healOnly = true;
        return this;
    }

    /** 同一个兵的另一份：它在取药 / 瞄准时这一份不开始 */
    public BuffSplash peer(BuffSplash other) {
        peer = other;
        other.peer = this;
        return this;
    }

    public String id() { return healOnly ? "buffSplash:heal" : "buffSplash"; }
    @Override
    public Need serves() { return healOnly ? Need.HEAL : null; }

    /** 回血做法那一份的可行性（只看手段）：在丢，或有治疗药且手上能用（仪态锁死手上）、没满血、不在失败记忆里；姿态那一份恒真 */
    @Override
    public boolean feasible(SkillContext c) {
        if (!healOnly) return true;
        Snapshot s = c.snap;
        return phase == FETCH || phase == AIM || !healInFlight(s) && s.self.hp < s.self.maxHp && reachable(Kind.HEAL, s) && SplashAim.inReach(s, false)
                && !failed(c.fails, Kind.HEAL, s);
    }

    public boolean ready(SkillContext c) { return feasible(c); }

    /** 治疗药已扔出、还没看到加血（LOWHP1223：这段时间回血没事可做，需要层据此回去打） */
    public boolean healInFlight(Snapshot s) {
        return healOnly && phase == WAIT && s.tick - sent < p.effectWindow && s.self.hp <= before;
    }

    @Override
    public double value(io.github.noncontextual.playerecho.brain.skill.SkillContext c) {
        return healOnly ? io.github.noncontextual.playerecho.brain.skill.style.NeedValue.splashHeal(c.snap) : Double.NaN;
    }

    /** 回血做法那一份取药 / 瞄准到一半：丢完这一瓶（维持类续做），换了主技能也不半途放下开着的背包 */
    @Override
    public boolean maintains(SkillContext c) { return healOnly && phase > IDLE && phase < WAIT; }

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
        Skill.super.denied(r, i);
        if (!healOnly || phase != WAIT || i.get(Channel.MOUSE_R) != Button.CLICK) return;
        deniedAt = lastTick;
        putDown(lastTick, "denied");
    }

    /** 这一份此刻该丢的药：回血那一份 = 被选中、有治疗药、没满血、不在失败记忆里；其余照触发顺序在自己管的几种里取第一个 */
    private Kind pickHere(SkillContext c) {
        return pickHere(c, true);
    }

    /** lock = 按仪态锁死手上筛（false 只在诊断里用：被锁挡住的那一瓶） */
    private Kind pickHere(SkillContext c, boolean lock) {
        Snapshot s = c.snap;
        if (healOnly)
            return !defer(s, Kind.HEAL) && chosen(c) && s.buff.hasHealing(s.inv) && (!lock || reachable(Kind.HEAL, s)) && s.self.hp < s.self.maxHp
                    && !failed(c.fails, Kind.HEAL, s) ? Kind.HEAL : null;
        for (Kind k : Kind.values())
            if (kinds.contains(k) && !defer(s, k) && wants(k, s, p, lastHurt, lastClose) && s.buff.has(s.inv, k.ordinal()) && (!lock || reachable(k, s))
                    && !failed(c.fails, k, s)) return k;
        return null;
    }

    /** 扔了没见效（backoff_audit_1207 §6.7 a10）：前提 = 落点（脚格，不着地只取列）；同前提按 failTicks 半衰期、治疗按血量降代价 */
    static boolean failed(AtomFailMemory fails, Kind k, Snapshot s) {
        return fails != null && !fails.worth(AtomFailMemory.Kind.USE, k.key(), land(s), (int) s.tick, cost(k, s));
    }

    static long land(Snapshot s) {
        return AtomFailMemory.sig((long) Math.floor(s.self.pos.x()), s.self.onGround ? (long) Math.floor(s.self.pos.y()) : Long.MIN_VALUE,
                (long) Math.floor(s.self.pos.z()));
    }

    static double cost(Kind k, Snapshot s) {
        return AtomFailMemory.cost(k == Kind.HEAL ? s.self.hp / Math.max(1, s.self.maxHp) : 1);
    }

    /** 取药失败（§6.7 a10）：前提 = 这种药在快捷栏的格号、在背包主区的格号 */
    static long fetchPremise(Kind k, Snapshot s) {
        return AtomFailMemory.sig(s.inv.slotOf(k.selector()), s.buff.mainSlot[k.ordinal()]);
    }

    private void fetchFailed(SkillContext c, Snapshot s, Kind k) {
        if (c.fails != null) c.fails.record(AtomFailMemory.Kind.INV, k.key(), fetchPremise(k, s), (int) s.tick, p.retryTicks);
    }

    /** 有这种药、且主手没被仪态锁住它（{@link SplashAim#handLocked}） */
    static boolean reachable(Kind k, Snapshot s) {
        return s.buff.has(s.inv, k.ordinal()) && !SplashAim.handLocked(s, s.inv.slotOf(k.selector()));
    }
    public SkillRun start(SkillContext c) { throw new UnsupportedOperationException("mounted"); }
    /** 取药 / 低头扔的 tick（近战段与命令段不跑，别的补给类技能让开） */
    public boolean active(long tick) { return phase > IDLE && phase < WAIT && tick - lastTick <= 1; }

    /**
     * 本 tick 要扔治疗且前提成立（§1 触发 1：与 Eat 冲突时血 ≤ 8 先丢治疗）：宿主据此不让 Sustain 开吃。挂载在 Sustain 之前，同 tick 先算
     */
    public boolean healPending(long tick) { return healing && tick - lastTick <= 1; }
    /** 上一次挡住扔药的前提（null = 没被挡）；GameTest 与诊断读 */
    public String blockedBy() { return blockedBy; }
    /** 扔出且确认了效果的次数（GameTest 读） */
    public int thrown(Kind k) { return thrown[k.ordinal()]; }
    /** 扔了没看到效果的次数 */
    public int failures() { return failures; }

    /**
     * 触发：第一个成立、有药、不在失败记忆里的种类；没有为 null。逃生情境先逃（P2-34 回归：先丢治疗再扔珍珠，落点短约 1 格）不在这里判：
     * 是手门的事（SkillClaims buff 的 when = !ESCAPE_SIT，逃生开始时打断表挂起丢药，X1 第 5 步）
     */
    static Kind pick(Snapshot s, Params p, long lastHurt, AtomFailMemory fails) {
        return pick(s, p, lastHurt, Long.MIN_VALUE / 2, fails);
    }

    static Kind pick(Snapshot s, Params p, long lastHurt, long lastClose, AtomFailMemory fails) {
        for (Kind k : Kind.values())
            if (wants(k, s, p, lastHurt, lastClose) && s.buff.has(s.inv, k.ordinal()) && !failed(fails, k, s)) return k;
        return null;
    }

    static boolean wants(Kind k, Snapshot s, Params p, long lastHurt, long lastClose) {
        Snapshot.BuffView b = s.buff;
        return switch (k) {
            case HEAL -> s.self.hp <= p.healHp && s.self.hp < s.self.maxHp
                    && (visibleWithin(s, p.healEnemyRange) || s.self.hurtTime > 0 || s.tick - lastHurt <= p.healHurtWindow);
            case FIRE -> b.fireResTicks <= p.fireRenewBelow && (b.onFire || b.inLava || b.nether && b.lavaNear);
            case STRENGTH -> b.strengthTicks <= p.strengthRenewBelow && strengthUtility(s, p.strength, lastHurt) > p.strength.cost();
            case SWIFTNESS -> {
                if (b.speedTicks > p.swiftnessRenewBelow) yield false;
                Snapshot.EnemyView t = s.target();
                yield t != null ? t.dist > p.chaseBeyond : s.commandMove && b.leaderDist > p.leaderBeyond;
            }
            case TURTLE -> turtleUtility(s, p.turtle, lastClose) > p.turtle.cost();
        };
    }

    /** 神龟效用：far = 目标在交战距离外的程度（没目标而在赶路算满），calm = 离上次贴近有多久（刚出兵为满）；追击 = 远 × 不平静 */
    static double turtleUtility(Snapshot s, Turtle w, long lastClose) {
        Snapshot.EnemyView t = s.target();
        double far = t != null ? ramp(t.dist, w.engageRange(), w.engageRange() + w.farSpan()) : s.commandMove ? 1 : 0;
        double near = t != null ? ramp(t.dist, w.engageRange(), 0) : 0;
        double calm = ramp(s.tick - lastClose, 0, w.calmTicks());
        double u = w.far() * far + w.preEntry() * calm - w.close() * near - w.chase() * far * (1 - calm)
                - w.cover() * Math.min(1, s.buff.resistanceTicks / w.coverTicks());
        return s.need == Need.AVOID ? u - w.avoid() : u;
    }

    static double strengthUtility(Snapshot s, Strength w, long lastHurt) {
        double d = Double.POSITIVE_INFINITY;
        for (Snapshot.EnemyView e : s.targets) if (e.located()) d = Math.min(d, e.dist);
        return d > w.range() ? 0 : 1 - w.close() * ramp(d, w.near(), 0) - w.hurt() * ramp(s.tick - lastHurt, w.hurtTicks(), 0);
    }

    private static double ramp(double x, double from, double to) {
        return Math.clamp((x - from) / (to - from), 0, 1);
    }

    private static boolean visibleWithin(Snapshot s, double range) {
        for (Snapshot.EnemyView e : s.targets) if (e.located() && e.dist <= range) return true;
        return false;
    }

    private static boolean defer(Snapshot s, Kind k) {
        if (k == Kind.FIRE && (s.buff.onFire || s.buff.inLava)) return false;
        return k == Kind.HEAL ? CombatPriority.retreating(s) : CombatPriority.deferBuff(s);
    }

    /** 身体前提：第一个为假的子条件，全满足为 null。 */
    String blocker(Snapshot s) {
        if (phase != IDLE && kind != null && defer(s, kind)) return "escape";
        if (!handsFree.getAsBoolean() || phase == IDLE && peer != null && peer.phase > IDLE && peer.phase < WAIT) return "handsBusy";
        if (phase != IDLE && kind != null && SplashAim.handLocked(s, s.inv.slotOf(kind.selector()))) return "postureHand";
        if (s.self.gliding) return "gliding";
        if (!healOnly && s.self.slowFalling && !s.self.onGround) return "slowFalling";
        if (s.self.fallDistance > p.maxFall) return "falling";
        if (s.self.usingItem) return "usingItem";
        // SHORT1211 §3
        if (phase == IDLE && s.inv.slotLock != 0) return "slotLock";
        // 取药事务自己开关背包（低档逐 tick 走时中途界面开着）；其余时候界面开着 = 别人的界面
        if (phase != FETCH && s.descend.screenOpen) return "screen";
        return null;
    }

    /** 对应效果的观察量：治疗 = 血量，其余 = 效果剩余 tick */
    private static double observe(Kind k, Snapshot s) {
        return switch (k) {
            case HEAL -> s.self.hp;
            case FIRE -> s.buff.fireResTicks;
            case STRENGTH -> s.buff.strengthTicks;
            case SWIFTNESS -> s.buff.speedTicks;
            case TURTLE -> s.buff.resistanceTicks;
        };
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
        if (healOnly && phase == WAIT && s.tick - lastTick > 1) {
            if (s.self.hp > before) thrown[kind.ordinal()]++;
            phase = IDLE;
        }
        lastTick = s.tick;
        healing = false;
        if (s.self.hurtTime > 0) lastHurt = s.tick;
        if (s.target() != null && s.target().dist <= p.turtle.engageRange()) lastClose = s.tick;
        Status close = inventory.tick(s, run, out);
        if (close == Status.FAILURE) {
            failures++;
            next = s.tick + p.retryTicks;
        }
        if (close != Status.SUCCESS) return close;
        if (phase == WAIT) {
            if (!restored) {
                if (!CombatPriority.retreating(s)) out.submit(UseAtom.release(run, new HotbarSlot(previousSlot)));
                restored = true;
            }
            toss.tick(s, run, null, false);
            AtomResult r = toss.result();
            // 没被选中时没扔出去（noThrow）：药没离手，算放下，不写失败记忆（R2-5）
            if (r != null && !r.done() && healOnly && "noThrow".equals(r.reason()) && !chosen(c)) putDown(s.tick, "notChosen:noThrow");
            else if (r != null && !r.done()) failed(c, s, r.reason());
            else if (observe(kind, s) > before) { thrown[kind.ordinal()]++; phase = IDLE; }
            else if (s.tick - sent >= p.effectWindow) failed(c, s, "noEffect");
            return Status.RUNNING;
        }
        // 不再被选中、还在瞄准：放下回 IDLE，不占手（R2-5）；取药事务照做完（维持类）
        if (healOnly && phase == AIM && !chosen(c)) {
            putDown(s.tick, "notChosen");
            return Status.RUNNING;
        }
        String why = blocker(s);
        if (why == null && phase != IDLE && !SplashAim.inReach(s, false)) why = "noSplashImpact";
        // SHORT1211 §2
        if (why == null && phase != IDLE && phase != AIM && !(healOnly ? s.self.hp < s.self.maxHp : wants(kind, s, p, lastHurt, lastClose))) why = "notWanted";
        if (why == null && phase != IDLE && s.tick - started > p.timeout) why = "timeout";
        if (why != null) {
            if (phase != IDLE || pickHere(c) != null) blockedBy = why;
            abort(s, out, run, why.equals("timeout") ? p.retryTicks : 0, why);
            return Status.RUNNING;
        }
        if (phase == IDLE) {
            if (s.tick < next || !s.inv.cursorEmpty) return Status.RUNNING;
            Kind k = pickHere(c);
            if (k == null) {
                if (s.mainHeld() && pickHere(c, false) != null) blockedBy = "postureHand";
                return Status.RUNNING;
            }
            if (c.fails != null && !c.fails.worth(AtomFailMemory.Kind.INV, k.key(), fetchPremise(k, s), (int) s.tick, cost(k, s))) return Status.RUNNING;
            if (!SplashAim.inReach(s, false)) { blockedBy = "noSplashImpact"; return Status.RUNNING; }
            blockedBy = null;
            kind = k;
            // 单击被拒放下后紧接着重来：手上已是药格，切回格与开始时刻沿用上一次
            if (s.tick - deniedAt > 2) {
                previousSlot = s.inv.selected;
                started = s.tick;
            }
            int slot = s.inv.slotOf(k.selector());
            if (slot >= 0) { phase = AIM; aimSince = s.tick; toss = toss(k); }
            else {
                // 取物原子（hotbar_v2 §2）：目标格只问 LoadoutPlan.target（不换下选中格，即原来的切回格）
                fetch = io.github.noncontextual.playerecho.brain.control.Fetch.toHotbar(s, s.buff.mainSlot[k.ordinal()], k.selector(), c.habit, null);
                if (fetch == null) { trace(s.tick, "abort", "noHotbarSlot"); healing = false; fetchFailed(c, s, k); return Status.RUNNING; }
                source = fetch.from(); dest = fetch.to(); phase = FETCH;
            }
        }
        healing = kind == Kind.HEAL;
        if (phase == FETCH) {
            AtomResult r = fetch.result();
            if (r == null) inventory.submit(run, out, fetch.txn());
            else if (r.done()) { phase = AIM; aimSince = s.tick; fetch = null; toss = toss(kind); }
            else { trace(s.tick, "abort", "fetch:" + r.reason()); phase = IDLE; fetch = null; healing = false; fetchFailed(c, s, kind); return Status.RUNNING; }
        }
        if (phase == AIM) {
            int slot = s.inv.slotOf(kind.selector());
            if (slot < 0) { trace(s.tick, "abort", "noSlot"); phase = IDLE; healing = false; fetchFailed(c, s, kind); return Status.RUNNING; }
            edgeStep = SplashAim.activeEdgeStep(s, aimSince);
            boolean aligned = SplashAim.readyToThrow(s, slot, p.minPitch, p.settle, aimSince, edgeStep);
            if (aligned) before = observe(kind, s);
            Intent it = toss.tick(s, run, () -> new HotbarSlot(slot), aligned);
            // 前提没了（药在冷却）：同快捷栏没药
            if (it == null) { trace(s.tick, "abort", "premise:" + (toss.result() == null ? "-" : toss.result().reason())); phase = IDLE; healing = false; fetchFailed(c, s, kind); return Status.RUNNING; }
            out.submit(it.put(Channel.LOOK, SplashAim.feetLook(s)).put(Channel.MOUSE_L, Button.RELEASE));
            if (aligned) { sent = s.tick; phase = WAIT; restored = false; }
        }
        if (phase != WAIT) out.submit(SplashAim.stanceIntent(run, s, phase == AIM ? edgeStep : null));
        return Status.RUNNING;
    }

    /** 扔了没看到效果：同一种药同一落点按 failTicks 半衰期再扔（不原样连扔），换了落点或别的种类照常（§6.7 a10） */
    private void failed(SkillContext c, Snapshot s, String why) {
        trace(s.tick, "failed", why);
        failures++;
        if (c.fails != null) c.fails.record(AtomFailMemory.Kind.USE, kind.key(), land(s), (int) s.tick, p.failTicks);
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

    private UseAtom toss(Kind k) {
        return UseAtom.toss(k.selector(), x -> x.self.splashUses, p.effectWindow, null);
    }
}
