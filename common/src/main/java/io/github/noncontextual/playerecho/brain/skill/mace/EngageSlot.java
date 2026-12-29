package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.skill.MaceKit;
import io.github.noncontextual.playerecho.brain.skill.MaceCounter;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.IntentOwner;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.skill.ActionPool;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.data.ResolvedProfile;
import io.github.noncontextual.playerecho.brain.skill.Interruptibility;
import io.github.noncontextual.playerecho.brain.skill.Proficiency;
import io.github.noncontextual.playerecho.brain.core.Purpose;
import io.github.noncontextual.playerecho.brain.skill.Skill;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;
import io.github.noncontextual.playerecho.brain.skill.melee.Arms;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Engage 决策点（一套大脑 S4 / S5，design/one_brain.md §3；常驻、MAIN band）：空战入口与地面近战是同一个决策点的两组候选。在决策点（没有运行中的锤技能、
 * 在地面、按 mace.decideEvery 的风险率或明显事件）选一种做法，空中技能跑到落地才回来。
 * <ul>
 * <li>空战组：空战控制器 {@link MaceAir} 的各拉升方法（风弹跳换高度 / 斜扔 / 跑着扔、珍珠风弹竖直 / 斜角、鞘翅起飞）、突进矛追击、风弹长矛。
 *     能不能用 = 物品（ready）+ 几何（适合度 &gt; 0 只当门）+ 选项档 ≥ 1。</li>
 * <li>地面组（近了）：宿主的地面近战槽（MainSlot，九个近战候选按手上那件打，锤也走这里，{@code ItemIds.MACE}），本类只拿近战组要用的那件武器；
 *     远了的"直接追击"是走位不是出手，与空战组照原权重比。接近、绕位、游击后撤都是宿主近战段那一份（S5，同士兵），本类在地面组 / 追击模式时交给它（{@link #approach()}）。</li>
 * <li>选招：能不能用 → 比留在地上多值多少生命点，各扣不顺手的使用代价 → 近似平手按偏好（{@link ActionPool#compare}）。偏好只读习惯，墙、净空、走多远都在值里：
 *     近了时空战组每项 = engage.air × 开局份额，地面组 = (1 − engage.air) × mace.opener.ground；偏好表覆盖（prefs.mace，/playerecho unit &lt;兵&gt; pref、GameTest 强制选用）直接当份额。</li>
 * <li>逃生两项不在这里（S4 起归逃生段 EscapeSlot）。</li>
 * <li>"想"只在决策点抽一次（ROADMAP §7 第 10、11 条：触发明显、概率而非硬规则），中间不重算；决策点是空集时到下一个非空决策点之前地面组不兜底。</li>
 * <li>滑翔顺路锤砸：MaceDive 刚让 Descend 让出时，下一 tick 由 MaceAir 从俯冲接手（§4.6）。</li>
 * <li>锤打法（v3_contracts §1.6；S2c §2.7）。
 *     同一实例的逃生情境挂载（engageSlotEscape）不动：它服务避险由挂载角色 R_AVOID 给，serves() 只说平时位。</li>
 * <li>候选声明（fix-designs R6-5）：做法 = 锤打法本身 + 锤兵空中逃生 {@link MaceAirEscape}（避险 / 回血，经逃生位进候选）——
 *     空战宏在空中时需要换成避险 / 回血，同一个宏转 escape.glide 续做；地面没有它（R5-7c 照旧）。</li>
 * </ul>
 */
public final class EngageSlot implements io.github.noncontextual.playerecho.brain.skill.style.FightStyle {
    public record Candidate(String key, Skill skill, String weightKey) implements ActionPool.Entry {
        boolean airborne() { return skill instanceof Opener o && o.airborne(); }
        boolean canYield(Snapshot s) { return skill instanceof Opener o && o.canYieldRecovery(s); }
        String phase() { return skill instanceof Opener o ? o.phase() : "-"; }
        boolean sustained(SkillContext c) { return skill instanceof Opener o && o.sustained(c); }
        MaceAir.Lift lift() { return skill instanceof Opener o ? o.lift() : null; }
        String hitKey(Snapshot s) { return lift() == null ? null : tallyKey(key, s); }
        @Override public boolean watched() { return skill instanceof Opener o && o.watches(); }
        @Override public boolean opens(SkillContext c) { return skill instanceof Opener o && o.opening(c); }
        boolean needsFall() { return skill instanceof Opener o && o.needsFall(); }
        double weight(HabitView h, Map<String, Double> prefs) {
            Double fixed = prefs.get(key);
            if (fixed != null) return fixed;
            return skill instanceof Opener o ? o.preference(h) : h.num(weightKey, 0);
        }
    }

    public enum Mode { NONE, PURSUE, GROUND, SKILL, WAIT }

    /** 鞘翅起飞失败后留一秒转回目标，其他招式仍可立即参与决策。 */
    static final int FAIL_COOLDOWN = 20;

    private final ActionPool<Candidate> options;
    private final Rating rating = new Rating();
    private final ResolvedProfile profile;
    private final MaceAir air;
    private final MaceDive hook;
    private long elytraRetryAt = Long.MIN_VALUE;
    private final Map<String, Integer> picks = new LinkedHashMap<>();
    private Mode mode = Mode.NONE;
    private Candidate cur;
    private SkillRun run;
    private SkillContext ctx;
    private DiveTransfer adoptingNet;
    private boolean newEntries=true;
    private boolean taskRecovery;
    private record RecoverySource(Object lease,SkillRun run,Candidate candidate,SkillContext context,boolean taskRecovery) {}
    private RecoverySource netRecovery;
    private final MaceAirEscape airEscape = new MaceAirEscape(new MaceAirEscape.Macro() {
        public boolean escaping() { return EngageSlot.this.air != null && EngageSlot.this.escaping(); }
        public boolean escapes(SkillContext c, io.github.noncontextual.playerecho.brain.core.Need n) { return airEscapes(c, n); }
        public double pearl(SkillContext c, io.github.noncontextual.playerecho.brain.core.Need n) {
            return air != null && airRunning() && !taskRecovery && air.bodyTicks(run) ? air.pearlEscape(c, n) : Double.NaN;
        }
    });
    private final List<Skill> techniques = List.of(this, airEscape);

    /** Only an already-running ordinary recovery can lend its exact owner to native rescue. */
    public boolean recoveryForNet(){
        return run!=null&&cur!=null&&airRunning()&&adoptingNet==null&&air!=null&&air.recovering(run)&&netRecovery==null;
    }
    public boolean netRecoveryOwned(){return netRecovery!=null;}
    public boolean yieldRecoveryToNet(Object lease,Snapshot s,boolean nativeFlightAccepted){
        if(lease==null||!nativeFlightAccepted||!recoveryForNet()||s.self.onGround||s.self.inWater||!s.self.gliding
                ||!s.mace.wearingElytra||!s.mace.elytraUsable||s.self.usingItem||s.mace.inventoryBusy
                ||!s.inv.cursorEmpty||s.inv.slotLock!=0)return false;
        netRecovery=new RecoverySource(lease,run,cur,ctx,taskRecovery);
        run=null;cur=null;ctx=null;taskRecovery=false;mode=Mode.NONE;
        return true;
    }
    /** A failed native owner resumes the old recovery clock; an accepted receiver retires it. */
    public void finishRecoveryNetLease(Object lease,boolean resume){
        if(netRecovery==null||netRecovery.lease()!=lease)return;
        var source=netRecovery;netRecovery=null;
        if(resume&&run==null){
            run=source.run();cur=source.candidate();ctx=source.context();taskRecovery=source.taskRecovery();mode=Mode.SKILL;
            air.resumeRecoveryControl();
        }
    }

    public void newEntries(boolean allowed){newEntries=allowed;}
    public static boolean entryAllowed(boolean carries,boolean ownsBody){return carries||ownsBody;}
    private final AirPressure pressure;
    private long nextDecision = Long.MIN_VALUE, reconCooldown = Long.MIN_VALUE;
    private int target = -1;
    /** 上一 tick 的"被敌人连击"计数（宿主只数敌人打中的）：涨了 = 刚挨了一下，马上重新决定 */
    private int lastHits;
    /** 最后一次看到的目标位置与 tick：起跳宏失败后低着头、目标出了视野也忘了时，转回那里找人（AC-P2-49） */
    private io.github.noncontextual.playerecho.brain.core.Vec3 lastTargetAt;
    private long lastTargetTick = Long.MIN_VALUE / 2;
    private boolean struck;
    /** BILI1207 B1′：挨打被击飞后等落地，落地那一 tick 必抽 */
    private final KnockLanding knock = new KnockLanding();
    private final boolean intercepts;
    /** 最近一个决策点的结果是空集 */
    private boolean empty;
    /** 最近一次运行的结束结果（GameTest / 日志） */
    private String last = "-";

    public EngageSlot(List<Candidate> cands, MaceAir air, MaceDive hook, ResolvedProfile profile) {
        options = new ActionPool<>(cands);
        this.air = air;
        this.pressure = air == null ? new AirPressure(0) : air.pressure;
        this.hook = hook;
        this.profile = profile;
        this.intercepts = options.first(Opener.Intercept.class) != null;
    }

    public static final String ID = "engageSlot";
    @Override public Motion motion() { return Motion.MACE; }
    @Override public boolean controlsUse() { return charging(); }

    @Override
    public String id() {
        return ID;
    }

    /** 做法（R6-5）：锤打法本身（打）+ 锤兵空中逃生（避险 / 回血） */
    @Override
    public List<Skill> techniques() {
        return techniques;
    }

    public MaceAirEscape airEscape() {
        return airEscape;
    }

    /**
     * 做法 escape:maceAir 可行（R6-5）：空战宏在滑翔（鞘翅一路的起飞 / 瞄准 / 俯冲）、这一段此刻会跑到身体段（接续没接手或在空战段），且需要 n 下锤宏会转去逃
     * （MaceAir.escapes，与 willEscape 同一判据，含逃生走廊）。胸甲的风弹 / 珍珠跳砸（没在滑翔）出手前不转逃：砸中弹起时由 MaceAir.bounced 比
     * （AC-CHAIN-1），逃生段在做时照算可行（ac_m3_aesc_glide / ac_aireat_1：起跳离地 0.4 格就被判可行、贴地直飞撞墙，一次没砸成）
     */
    boolean airEscapes(SkillContext c, io.github.noncontextual.playerecho.brain.core.Need n) {
        return air != null && airRunning() && !taskRecovery && c.snap.self.gliding && air.bodyTicks(run) && air.escapes(c.snap, c.habit, n);
    }

    @Override
    public boolean ready(SkillContext c) {
        return true;
    }

    @Override
    public String moveItem(SkillContext c) {
        if (run == null || !newEntries || taskRecovery) return null;
        String own = cur.skill().moveItem(c);
        return own != null || !airRunning() ? own : opener(c.snap);
    }

    @Override
    public double itemWorth(SkillContext c, double fight) {
        double lift = options.lead();
        return Math.max(Double.isNaN(lift) ? 0 : lift, io.github.noncontextual.playerecho.brain.skill.style.FightStyle.super.itemWorth(c, fight));
    }

    /** 飞过去的路上发现可能砸在盾上：趁还够不着先把能破盾的取上来 */
    private String opener(Snapshot s) {
        var t = s.target();
        if (t == null || s.self.onGround || s.mace.inventoryBusy || !(t.raising || tally.rate(OPEN, s.tick) < 1)) return null;
        String axe = Arms.fetch(s, Arms.opener(s));
        if (axe == null) return null;
        double closing = Math.max(0.1, s.self.vel.sub(t.estVel).length());
        return (t.dist - io.github.noncontextual.playerecho.brain.core.DiveForecast.REACH) / closing > FETCH_LEAD ? axe : null;
    }

    /** 取一件、换到手上、出手各要一 tick */
    private static final int FETCH_LEAD = 3;

    @Override
    public double preference(io.github.noncontextual.playerecho.brain.data.HabitView h) {
        return io.github.noncontextual.playerecho.brain.skill.style.StyleDecl.MACE.preference(h);
    }

    @Override
    public int tier(io.github.noncontextual.playerecho.brain.data.HabitView h) {
        return io.github.noncontextual.playerecho.brain.skill.style.StyleDecl.MACE.tier(h);
    }

    /** 走过去砍的，加上离地去砸比留在地上多值的（没有一招划算、或上不了天就只算地上的） */
    @Override
    public double value(SkillContext c) {
        if (c.target() == null) return Double.NaN;
        double lift = lead(c);
        return io.github.noncontextual.playerecho.brain.skill.style.AttackUtility.ground(c.snap) + (lift > 0 ? lift : 0);
    }

    @Override
    public SkillRun start(SkillContext c) {
        throw new UnsupportedOperationException("EngageSlot is mounted, not started");
    }

    @Override
    public Interruptibility interruptibility(SkillRun r) {
        return adoptingNet!=null?Interruptibility.NEVER:run == null ? Interruptibility.ANY : cur.skill().interruptibility(run);
    }

    /** 地面近战模式（宿主据此开 MainSlot 的门） */
    public boolean ground() {
        return mode == Mode.GROUND && run == null;
    }

    /** 地面组、直接追击或等高空龙、没有空战技能在跑：这一 tick 跑共用接近原子（S2b A34，与士兵同一份；原宿主近战段） */
    public boolean approach() {
        return (mode == Mode.GROUND || mode == Mode.PURSUE || mode == Mode.WAIT) && run == null;
    }

    /** 共用接近原子（宿主建脑时接；null = 不接，单测） */
    private io.github.noncontextual.playerecho.brain.skill.style.Approach approachAtom;

    public EngageSlot approach(io.github.noncontextual.playerecho.brain.skill.style.Approach a) {
        approachAtom = a;
        return this;
    }

    /** N2 门控跳过且没有别的挂载在服务（Brain 保证）、人在地上（在空中时 ownsCarrier 不让跳过）：放下这一段宏，busy 不卡 true */
    @Override
    public void suspend(SkillRun mount, SkillContext c) {
        abort();
    }

    /** 推进契约判卡死（x1 §4 第 4 步）：放下这一段宏持有的接续（出自空战的那次飞行），再中止 */
    @Override
    public void forceEnd(Snapshot s) {
        if (run != null && air.continuationOwns(run)) air.releaseContinuation();
        abort();
    }

    /** 中止正在跑的锤技能（虚空自救接管，AC-END-5）：丢掉这一段，回到没有宏的状态 */
    public void abort() {
        if(netRecovery!=null){last=netRecovery.candidate().key()+":aborted";netRecovery=null;}
        if (run == null) return;
        if(adoptingNet!=null){adoptingNet.cancel();hook.clearTransfer(adoptingNet);adoptingNet=null;}
        last = cur.key() + ":aborted";
        run = null; taskRecovery = false;
        mode = Mode.NONE;
    }

    /** 有锤技能在跑（空中段、起飞前的瞄准；宿主据此停 Sustain、AirRecovery、降频） */
    /** 空战宏在跑且人不在地上：落地由宏负责（门控不得半空跳过，11-04 门控开时 Wraith 战后摔伤 → 低血挡住续药） */
    @Override
    public boolean ownsCarrier(SkillContext c) {
        return run != null && airRunning() && air.pearlAway(run, c.snap) || run != null && !c.snap.self.onGround && !(charging() && air.interruptibility() == Interruptibility.ANY);
    }

    // SPAR15
    @Override
    public boolean maintains(SkillContext c) {
        var offer = hook == null ? null : hook.routeOffer();
        return run == null && offer != null && offer.live(c.snap.tick)
                && c.snap.need == io.github.noncontextual.playerecho.brain.core.Need.FIGHT;
    }

    private static final java.util.Set<Resource> MOVE_ONLY = java.util.Set.of(Resource.LEGS, Resource.LOOK);

    @Override
    public java.util.Set<Resource> held(java.util.Set<Resource> declared, Snapshot s) {
        if (s != null && approach()) return MOVE_ONLY;
        if (s == null || run == null) return declared;
        if (airRunning()) return air.pearlAway(run, s) ? MaceKit.PEARL_AWAY : air.steering(run, s) ? MaceKit.STEERING : declared;
        return cur == null || cur.skill() == null ? declared : cur.skill().held(declared, s);
    }

    public boolean busy() {
        return run != null;
    }

    /** 状态画像（StateProf）：有空战技能在跑（锤空战宏的拉升 / 瞄准 / 锤击 / 空中逃生 / 落地保护，风弹突进 WindLunge；地面追击 LungeChase 不算）；只读 */
    public boolean airSkillRunning() {
        return run != null && cur != null && (taskRecovery || cur.airborne());
    }

    /** 空战控制器的空中逃生段（地面逃生在 EscapeSlot）：出锤反射不抢视角 */
    public boolean airRunning() {
        return adoptingNet == null && run != null && cur != null && (taskRecovery || cur.lift() != null);
    }

    /** WIND1218：锤技能在跑，但人还站在地上瞄准 */
    public boolean preparing() {
        return run != null && cur != null && airRunning() && air.preparing();
    }

    private java.util.function.BooleanSupplier dodging = () -> false;

    public void dodging(java.util.function.BooleanSupplier b) {
        dodging = b;
    }

    /** COUNTER1218：防锤要的拉升 / 长矛迎击，只在那一两 tick 有效 */
    private record Response(long at, int target, Skill action) {
        boolean intercept() { return action instanceof Opener.Intercept; }
    }
    private Response response;
    /** 这一仗里各招（分地面、空中起手）实际砸中的次数比推演说的多还是少，用来修正推演给的概率 */
    private final io.github.noncontextual.playerecho.brain.core.Tally tally = new io.github.noncontextual.playerecho.brain.core.Tally();
    private String runKey;
    private boolean runHit;
    private double runSure = 1;
    private StunSlam.Attempt pendingBreak;

    // STUN1228
    private void observeBreak(Snapshot s) {
        if (pendingBreak == null) return;
        var feedback = pendingBreak.observe(s);
        if (feedback == StunSlam.Feedback.PENDING) return;
        boolean known = feedback != StunSlam.Feedback.UNKNOWN, broke = feedback == StunSlam.Feedback.BROKEN;
        if (known) tally.add(BREAK, broke, s.tick);
        air.note(() -> "shield target=" + pendingBreak.target + " axeAt=" + pendingBreak.at + " broke=" + (known ? Boolean.toString(broke) : "unknown"), s);
        pendingBreak = null;
    }

    /** 够着的这一下砸没砸进去：对着我举的盾挡得住，先劈开就挡不住 */
    private void contact(Snapshot s) {
        if (s.report.attack != Snapshot.Outcome.EXECUTED || !s.report.hitEntity) return;
        if (air != null && airRunning() && air.strike().axeHit(s)) return;
        runHit = true;
        var t = s.target();
        if (air == null || !airRunning() || t == null || t.id != s.report.hitId) return;
        var attempt = air.strike().followup(s);
        boolean guard = attempt != null || io.github.noncontextual.playerecho.brain.core.ShieldFront.raisedAt(t, s.self.pos);
        tally.add(OPEN, !guard, s.tick);
        if (attempt != null) {
            pendingBreak = attempt;
            observeBreak(s);
        } else if (guard) tally.add(BREAK, false, s.tick);
        air.note(() -> "contact guard=" + guard + " axeHit=" + (attempt != null) + " " + air.strike().stunTrace(), s);
    }

    private static final String OPEN = "open", BREAK = "break";

    /** 够着了能砸进去的比例：他没举盾，或者举了而我带着能破盾的、来得及先劈 */
    private double through(Snapshot s) {
        double open = tally.rate(OPEN, s.tick);
        return Arms.opener(s) == null ? open : open + (1 - open) * tally.rate(BREAK, s.tick);
    }

    private static String tallyKey(String key, Snapshot s) {
        return s.self.onGround ? key : key + "@air";
    }

    public MaceCounter counter() {
        return new MaceCounter() {
            public boolean flying() {
                return airSkillRunning() && !preparing();
            }

            public boolean committedThrow() {
                return airRunning() && air.committedThrow();
            }

            public double climbs(SkillContext c, Offers offers) {
                Snapshot s = c.snap;
                if (s.target() == null || !s.target().visible || !newEntries || s.combatDefendOnly
                        || s.self.slowFalling || s.ceasefire || run != null && !preparing()) return 0;
                Map<String, Double> prefs = profile == null ? Map.of() : profile.prefs("mace");
                return options.max(k -> {
                    var lift = k.lift();
                    if (lift == null || lift == MaceAir.Lift.ELYTRA && s.tick < elytraRetryAt
                            || (run == null ? !k.skill().ready(c) : k != cur) || k.weight(c.habit, prefs) <= 0) return 0;
                    return air.offer(lift, c, k.skill(), chance(k, c), offers);
                });
            }
            public ActionPool.Winner intercept(SkillContext c, int id) {
                return canIntercept() ? options.bestPositive(k -> interceptValue(k, c, id)) : null;
            }

            public void request(long now, int id, Skill skill) {
                response = new Response(now, id, skill);
            }

            public void over() {
                response = null;
                nextDecision = Long.MIN_VALUE;
            }
        };
    }

    private boolean canIntercept() {
        return intercepts && (newEntries || run != null) && !taskRecovery && !preparingNet() && (run == null || cur.skill() instanceof Opener.Intercept
                || airRunning() && !air.continuationOwns(run) && !escaping());
    }

    private double interceptValue(Candidate k, SkillContext c, int id) {
        if (!(k.skill() instanceof Opener.Intercept route) || c.snap.combatDefendOnly || c.snap.ceasefire) return 0;
        if (run != null && cur.skill() instanceof Opener.Intercept && cur != k) return 0;
        return route.interceptGain(c, id);
    }

    private boolean charging() {
        return airRunning() && air.charging();
    }

    public boolean escaping() {
        return airRunning() && air.escapingNow();
    }

    /** Reflex mounts precede tick(): preview ordinary task recovery from this same frame. */
    public boolean returnRecovery(Snapshot s) {
        return run != null && !preparingNet() && (taskRecovery || s.combatDefendOnly && !escaping() && !air.continuationOwns(run));
    }

    /** 当前技能与阶段（日志、DamageLog 的 modeOf） */
    public String state() {
        if (run == null) return netRecovery!=null?"recovery.netLease":mode.name().toLowerCase();
        if(adoptingNet!=null)return cur.key()+":netPending";
        if(taskRecovery)return cur.key()+":taskRecover";
        return cur.key() + ":" + cur.phase();
    }

    public Map<String, Integer> picks() {
        return picks;
    }

    public String last() {
        return last;
    }

    /**
     * 决策点之后，地面组 / 直接追击 / 等待（approach()）且有目标、不是只自卫时跑共用接近原子的整棵分支（脱困、环格、等龙、弩、近战接近 / 交战，A34 / C6）：
     * 原宿主近战段在锤视图这些 tick 跑的就是这一份，近战零件读它写的 Snapshot.fight
     */
    @Override
    public Status tick(SkillRun r, SkillContext c, IntentSink out) {
        observeBreak(c.snap);
        Status st = decide(r, c, out);
        if (approachAtom != null && approach() && c.snap.target() != null && !c.snap.combatDefendOnly) approachAtom.full(r, c, this);
        return st;
    }

    // SPAR14
    private void takeGlide(SkillRun mount, SkillContext c, GlideChoice choice) {
        var next = findOrNull(MaceAir.Lift.ELYTRA.key);
        if (next == null) return;
        cur = next;
        ctx = context(c, mount);
        run = air.beginFromGlide(cur.skill(), ctx, choice);
        mode = Mode.SKILL;
        picks.merge("glideSmash", 1, Integer::sum);
    }

    private void retake(SkillRun mount, SkillContext c) {
        Snapshot s = c.snap;
        if (!pressure.observe(c).retakeWindow() && !air.reposition(c)) return;
        Candidate wings = findOrNull(MaceAir.Lift.ELYTRA.key);
        Candidate pearl = findOrNull(MaceAir.Lift.PEARL.key);
        var act = air.retake(c, wings != null && s.tick >= elytraRetryAt, pearl != null);
        Candidate next = switch (act) {
            case RELIFT, PEARL -> pearl;
            case DIVE, CLIMB -> wings;
            default -> null;
        };
        if (next == null) return;
        long origin = run == null ? s.tick : run.startTick;
        if (run != null) {
            last = cur.key() + ":retake";
            contact(s);
            if (runKey != null) tally.add(runKey, runHit, runSure, s.tick);
        }
        ctx = context(c, mount);
        cur = next;
        run = new SkillRun(next.skill(), act == AirCounter.Act.RELIFT ? Purpose.HEIGHT : Purpose.APPROACH,
                Band.MAIN, mount.regOrder(), origin, s.situation);
        runKey = next.hitKey(s);
        runSure = sure(next, ctx);
        runHit = empty = false;
        mode = Mode.SKILL;
        picks.merge(next.key(), 1, Integer::sum);
        air.beginRetake(run, ctx, act);
    }

    private Status decide(SkillRun r, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        long now = s.tick;
        Snapshot.EnemyView t = s.target();
        if (netTransfer(c,r,out)) return Status.RUNNING;
        if(netRecovery!=null)return Status.RUNNING;
        if (!taskRecovery && !s.combatDefendOnly && !s.hpLow && io.github.noncontextual.playerecho.brain.core.DragonWait.wanted(s)) {
            abort();
            mode = Mode.WAIT;
            options.reset();
            out.submit(io.github.noncontextual.playerecho.brain.core.Intent.of(r).put(io.github.noncontextual.playerecho.brain.core.Channel.LOOK, MaceKit.track(s, 0)));
            return Status.RUNNING;
        }
        if (returnRecovery(s) && !taskRecovery) {
            // A projectile/boost already in flight is not cancelled by changing the task.
            // Retain this exact run until real recovery completes; never resume the old chase phase.
            ctx = context(c, r);
            if (airRunning()) air.cancel(); else air.beginRecovery(ctx);
            taskRecovery = true;
        }
        if (run == null && newEntries && !s.combatDefendOnly && t != null && t.visible && hook != null && hook.takeYield(s))
            takeGlide(r, c, GlideChoice.KEEP);
        if (preparing() && s.self.onGround && dodging.getAsBoolean()) abort();
        if (response != null && (now - response.at() > 1 || now < response.at())) response = null;
        if (response != null && response.intercept() && canIntercept() && (run == null || !(cur.skill() instanceof Opener.Intercept))) {
            var asked = response;
            response = null;
            var next = findOrNull(asked.action().id());
            if (next != null && next.skill() == asked.action() && next.skill() instanceof Opener.Intercept route
                    && !s.ceasefire && !s.combatDefendOnly && s.self.gliding
                    && (now == asked.at() || interceptValue(next, c, asked.target()) > 0)) {
                if (airRunning()) air.cancel();
                cur = next;
                ctx = context(c, r);
                run = route.beginFromGlide(ctx, asked.target());
                mode = Mode.SKILL;
                runKey = null;
                runHit = false;
                picks.merge(cur.key(), 1, Integer::sum);
            }
        }
        if (run == null && newEntries && s.self.gliding && !s.self.usingItem && !s.handAssigned() && !s.ceasefire
                && now >= elytraRetryAt && !dodging.getAsBoolean() && !pressure.observe(c).retakeWindow()) {
            var opening = GlideChoice.choose(s, c.habit);
            if (opening != GlideChoice.KEEP) takeGlide(r, c, opening);
        }
        SkillRun previous = run;
        if (air != null && newEntries && !taskRecovery && !s.combatDefendOnly && !s.self.onGround && !s.self.inWater && !s.handAssigned()
                && t != null && t.visible && !s.self.usingItem && !dodging.getAsBoolean()
                && (run == null || (airRunning() ? air.canYieldRecovery(run, s)
                        : cur.canYield(s)))) retake(r, c);
        if (run != null) {
            if (previous == run) contact(s);
            if (ctx.snap != s) ctx = context(c, r);
            Status st = taskRecovery ? air.tick(run, ctx, flight(out, s)) : cur.skill().tick(run, ctx, flight(out, s));
            if (st != Status.RUNNING) {
                last = cur.key() + ":" + st.name().toLowerCase();
                if (air != null) air.note(() -> "done " + last + " hit=" + runHit, s);
                if (runKey != null) tally.add(runKey, runHit, runSure, now);
                runKey = null;
                if (st == Status.FAILURE && MaceAir.Lift.ELYTRA.key.equals(cur.key())) elytraRetryAt = now + FAIL_COOLDOWN;
                run = null; taskRecovery = false;
                mode = s.combatDefendOnly && t != null && t.inReach ? Mode.GROUND : Mode.NONE;
                nextDecision = now + (airSuperiorityKit(s, c) && !s.hpLow ? Math.min(decideGap(c), 4) : decideGap(c));
            }
            return Status.RUNNING;
        }
        if (s.combatDefendOnly) {
            mode = t != null && t.visible && t.inReach ? Mode.GROUND : Mode.NONE;
            options.reset();
            backbone(r, s, c.habit, out, t);
            if (mode == Mode.GROUND) groundPrep(r, s, c, out);
            return Status.RUNNING;
        }
        if(!newEntries){mode=Mode.NONE;return Status.RUNNING;}
        if (response != null && !response.intercept()) {
            if (t == null || t.id != response.target()) response = null;
            else nextDecision = Long.MIN_VALUE;
        }
        int tid = t == null ? -1 : t.id;
        if (tid != target) {
            if (tid >= 0) lastTargetAt = null;
            target = tid;
            nextDecision = Long.MIN_VALUE;
        }
        // 单一武器选择（mace063 S1，不变量 I2）：没有宏在跑时手上不是武器（风弹、珍珠、烟花、鞘翅、胸甲……）就切回武器；
        // 吃东西、地面近战的选格优先级更高，这一条只补空
        backbone(r, s, c.habit, out, t);
        if (t == null || !t.visible) {
            Candidate elytra = findOrNull(MaceAir.Lift.ELYTRA.key);
            if (!s.handAssigned() && t != null && t.located() && s.self.onGround && !s.hpLow && now >= reconCooldown && now >= elytraRetryAt
                    && airSuperiorityKit(s, c) && s.mace.chestHotbar >= 0 && s.mace.fireworks >= 3
                    && elytra != null) {
                cur = elytra;
                ctx = context(c, r);
                run = air.beginRecon(cur.skill(), ctx);
                mode = Mode.SKILL;
                reconCooldown = now + 100;
                picks.merge("skyRecon", 1, Integer::sum);
                return Status.RUNNING;
            }
            mode = t != null && t.located() ? Mode.PURSUE : Mode.NONE;
            options.reset();
            return Status.RUNNING;
        }
        pressure.observe(c);
        if (pressure.reconsider() || options.changed(c)) nextDecision = Long.MIN_VALUE;
        // 地面挨了敌人一下（看得见的事件，10-27 录像 09:26：站着挨 4–5 下只挥一次）：这一 tick 就重新决定，近战 / 起跳的权重加大
        struck = s.self.hitsInRow > lastHits;
        lastHits = s.self.hitsInRow;
        if (struck) nextDecision = Long.MIN_VALUE;
        // 被击飞那一 tick 起跳宏不可行（MaceAir.ready），落地那一 tick 再必抽一次，让它们在能做的第一时刻参与（BILI1207 B1′）
        if (knock.step(struck, s.self.onGround, s.self.vel.y())) nextDecision = Long.MIN_VALUE;
        // 空中技能结束 / 起跳失败后视角还朝着脚下或天上（风弹低头 90°、竖直珍珠抬头 −90°），目标出了视野：转回去看它
        // （以为它在哪就看哪）；没有目标就把视角放平。0.6.1 录像 09:04 W/A、09:26 X/U2：低着头站在人堆里挨打不还手
        // 规则表每 tick 重判（mace063 S3，审计 R4/R6）：近（目标在触及或 3.5 格内）= 地面近战（宿主的 MainSlot / KeepRange / Strafe），
        // 否则追；不再有沿用几十 tick 的 mode。起跳宏按无记忆的风险率抽：每 tick 以 1 / mace.decideEvery 的概率开一次抽签
        // （期望间隔同旧的决策间隔），挨了敌人一下当 tick 必抽
        mode = byDistance(t);
        // 看得见的事件当 tick 必抽：换了目标、进了突进窗口、挨了一下、上一个宏结束后 decideGap；制空装备或对手在头顶时缩短犹豫间隔
        int gap = !s.hpLow && airSuperiorityKit(s, c) ? Math.max(4, decideGap(c) / 2) : decideGap(c);
        gap = pressure.gap(gap);
        if ((!s.handAssigned() || response != null) && !dodging.getAsBoolean()
                && (s.self.onGround || s.self.inWater || pressure.ready() && !pressure.retakeWindow() && PearlLift.stocked(s))
                && (now >= nextDecision || struck || c.rng.nextDouble() < 1.0 / gap)) decide(c, r);
        // 上一个决策点是空集（§4.4、I13）：到下一个非空的决策点之前不按距离兜底地面近战 / 追击（第 6 步审计 #1）
        if (empty) mode = Mode.NONE;
        if (run != null) return decide(r, c, out);
        if (mode == Mode.GROUND) groundPrep(r, s, c, out);
        return Status.RUNNING;
    }

    /** 规则表的距离判定：近（目标在触及或 3.5 格内）= 地面近战，否则追 */
    static Mode byDistance(Snapshot.EnemyView t) {
        return t.inReach || t.dist <= io.github.noncontextual.playerecho.brain.core.MovementPolicy.meleeGroundMax() ? Mode.GROUND : Mode.PURSUE;
    }

    public boolean preparingNet(){return adoptingNet!=null;}
    public boolean ownsNet(DiveTransfer offer){return adoptingNet==offer&&run==offer.receiver();}

    /** Native HEAD only reserves the already granted owner; it never starts or ticks a macro. */
    public boolean adoptNet(DiveTransfer offer,DiveTransfer.Key current,long now){
        if(run!=null||hook==null||hook.transferOffer()!=offer||!offer.adopt(current,now))return false;
        cur=find(MaceAir.Lift.ELYTRA.key);run=offer.receiver();mode=Mode.SKILL;adoptingNet=offer;
        return true;
    }

    /** This owner has emitted no native item operation before commit; Net still owns safety. */
    public void rejectNet(DiveTransfer offer){
        offer.cancel();
        if(adoptingNet==offer){run=null;ctx=null;mode=Mode.NONE;adoptingNet=null;}
        if(hook!=null)hook.clearTransfer(offer);
    }

    /** AirSmash must not borrow a previous macro's phase while Net still owns this reservation. */
    public int glideSwap(Snapshot s){
        if(!busy()||preparingNet()||returnRecovery(s))return AirSmash.GLIDE_NO;
        String phase=air.phase();
        if(phase.equals("recover"))return AirSmash.GLIDE_ANY;
        if(phase.endsWith(".dive")){var target=s.target();return target==null?AirSmash.GLIDE_ANY:target.id;}
        return AirSmash.GLIDE_NO;
    }

    /** 平时位 / 逃生位二选一（v3_contracts §6 M5-A：逃生位跟需要层的避险走，avoiding = 当前需要是避险；不再按旧六类 ESCAPE 分流） */
    public static boolean mountAllowed(boolean escapeMount,boolean avoiding,boolean continuing,boolean sustain,boolean otherBusy){
        return avoiding==escapeMount&&!otherBusy&&(continuing||!sustain);
    }

    private boolean netTransfer(SkillContext c,SkillRun mount,IntentSink out){
        if(hook==null)return false;
        var offer=hook.transferOffer();
        if(offer==null)return false;
        if(offer.committed()){
            ctx=context(c,mount);
            boolean ready = hook.routeOffer() == offer ? GlideChoice.available(c.snap, c.habit) : MaceDive.netReady(c.snap, c.habit);
            if (!offer.cancelled() && ready && c.snap.target().id == offer.key().targetEntity()) {
                air.beginFromGlide(offer.receiver(), ctx, offer.opening);picks.merge("glideSmash",1,Integer::sum);
            }else air.beginRecovery(ctx);
            adoptingNet=null;hook.clearTransfer(offer);
            return false;
        }
        if(!offer.live(c.snap.tick)||!MaceDive.netReady(c.snap,c.habit)||c.snap.target().id!=offer.key().targetEntity()){
            rejectNet(offer);return true;
        }
        if(run!=null&&adoptingNet!=offer)return false;
        if(offer.receiver()==null){
            var candidate=find(MaceAir.Lift.ELYTRA.key);
            offer.prepare(new SkillRun(candidate.skill(),Purpose.APPROACH,Band.MAIN,mount.regOrder(),c.snap.tick,c.snap.situation));
        }
        if(offer.adopted()&&!offer.initialized()){
            ctx=context(c,mount);offer.initialize();
        }
        var owner=offer.receiver();
        hook.routePosePrepared(offer,c.snap.tick);
        // Both poses precede macro initialization: no draw, phase clock or item operation starts here.
        String pendingWhy=hook.routeOffer()==offer?"routeDivePending":"netDivePending";
        var aim=offer.initialized()?MaceKit.track(c.snap,0):io.github.noncontextual.playerecho.brain.core.Aim.steady(MaceKit.along(c.snap,c.snap.self.yaw,c.snap.self.pitch));
        // Atomic critical pose: a denied LOOK must not leave half an unaccepted receiver in charge.
        out.submit(io.github.noncontextual.playerecho.brain.core.Intent.of(owner)
                .put(io.github.noncontextual.playerecho.brain.core.Channel.LOOK,aim)
                .put(io.github.noncontextual.playerecho.brain.core.Channel.MOVE_PLANAR,new io.github.noncontextual.playerecho.brain.core.Move(0,0))
                .put(io.github.noncontextual.playerecho.brain.core.Channel.JUMP,false)
                .put(io.github.noncontextual.playerecho.brain.core.Channel.SPRINT,false)
                .put(io.github.noncontextual.playerecho.brain.core.Channel.SNEAK,false)
                .plan(io.github.noncontextual.playerecho.brain.core.MoveGuard.Plan.flight(pendingWhy)));
        hook.sourceFallback(offer,c.snap,out);
        return true;
    }

    /**
     * 空中技能的飞行段（end_campaign §2.0）：风弹 / 珍珠拉升、鞘翅、风弹长矛起跳之后到落地，以及起跳那一 tick 的移动键带"计划飞行段"——
     * 输入层的推演没有风弹 / 烟花 / 滑翔的推力，按普通跳算会把起跳当成走下边拦掉。突进矛追击是地面走位，照常检查
     */
    private IntentSink flight(IntentSink out, Snapshot s) {
        if (cur == null || !cur.airborne() && !taskRecovery) return out;
        String why = state();
        return it -> {
            if (it.plan() == null && (it.has(io.github.noncontextual.playerecho.brain.core.Channel.MOVE_PLANAR) || it.has(io.github.noncontextual.playerecho.brain.core.Channel.JUMP))
                    && (!s.self.onGround || Boolean.TRUE.equals(it.get(io.github.noncontextual.playerecho.brain.core.Channel.JUMP))))
                it.plan(io.github.noncontextual.playerecho.brain.core.MoveGuard.Plan.flight(why));
            out.submit(it);
        };
    }

    /**
     * 规则表的兜底通道（每条规则都出完整一捆，审计 R0–R6）：拆成单通道、subPriority −2 的意图，只填别人没占的通道——
     * 手上不是武器就切回武器（I2）；目标看不见（转头看脚下 / 天上之后）就转回去看它，没有目标且视角朝天 / 朝地就放平
     */
    static final int SETTLE = 5;
    private int backboneSel = -1;
    private long backboneAt;

    private void backbone(IntentOwner r, Snapshot s, io.github.noncontextual.playerecho.brain.data.HabitView habit, IntentSink out, Snapshot.EnemyView t) {
        // 站在地上时兜底切回的是近战组那件（Arms），锤在下落（下面）、出锤的招和剑切破甲锤那一下上手
        var ground = Arms.main(s, habit);
        int grip = ground == null ? -1 : ground.slot(), w = s.self.onGround ? grip : MaceKit.airWeapon(s.mace);
        // 地面组 / 直接追击里的跳（跳劈、上台阶）不是锤的下落：拿着近战组那件（斧）时不切锤，否则与近战组 A → B → A 互抢（AC-HOTBAR-1，ac_m3_ground 实测）
        // 刚从追击切入时 mode 还是 NONE。普通跑跳保留已拿好的地面武器，真下落仍准备锤。
        boolean groundHop = mode == Mode.NONE && s.inv.selected == grip
                && s.self.fallDistance <= io.github.noncontextual.playerecho.brain.core.Ballistics.SMASH_MIN_FALL;
        boolean air = !approach() && !groundHop;
        // 下落 → 锤在手上（作者真人局 96.8% 的风弹 → 选锤发生在 vy < 0，owner_struct）；落地保护（ESCAPE band）要风弹时它优先。
        // 上升段（珍珠风弹扔完珍珠还要扔风弹）不切：原来只要离地、手上不是锤就切，与 pearlWind 的珍珠 → 风弹互抢（AC-HOTBAR-1 ③ 实测 珍珠 ↔ 锤）
        // An idle hop without an opponent must not take a usable weapon away from idle composition.
        boolean falling = t != null && air && !s.self.onGround && !s.self.gliding && s.self.vel.y() < 0 && s.mace.mace >= 0;
        if (falling) w = s.mace.mace;
        if (s.inv.selected != backboneSel) {
            backboneAt = backboneSel < 0 ? Long.MIN_VALUE / 2 : s.tick;
            backboneSel = s.inv.selected;
        }
        // 别的技能刚换到非武器（空闲滚快捷栏经过烟花 / 鞘翅）：停住 SETTLE tick 再切回，立刻切回就是 A → B → A 频闪（AC-HOTBAR-1，follow-lift 实测 idle ↔ 本技能）
        boolean settled = s.tick - backboneAt >= SETTLE;
        if (w >= 0 && !s.handAssigned() && !s.self.usingItem && (!isWeapon(s, s.inv.selected) && settled || falling && s.inv.selected != w))
            out.submit(io.github.noncontextual.playerecho.brain.core.Intent.of(r).subPriority(-2).put(io.github.noncontextual.playerecho.brain.core.Channel.HOTBAR,
                    new io.github.noncontextual.playerecho.brain.core.HotbarSlot(w)));
        if (t != null && t.visible) {
            lastTargetAt = t.pos;
            lastTargetTick = s.tick;
        }
        boolean recall = t == null && lastTargetAt != null && s.tick - lastTargetTick <= MaceKit.RECALL_TICKS;
        boolean groundSearch = s.self.onGround && t != null && !t.visible;
        io.github.noncontextual.playerecho.brain.core.Aim look = t != null && !t.visible && !groundSearch ? MaceKit.track(s, 0)
                : recall ? MaceKit.flick(s, io.github.noncontextual.playerecho.brain.core.Ballistics.yawTo(lastTargetAt.x() - s.self.pos.x(), lastTargetAt.z() - s.self.pos.z()),
                s.self.onGround ? 0 : Math.toDegrees(Math.atan2(-(lastTargetAt.y() + 1.0 - s.self.eye.y()), Math.max(0.5, io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(s.self.pos, lastTargetAt)))), 10)
                : (t == null && Math.abs(s.self.pitch) > 45 || groundSearch && s.self.pitch > 45) ? MaceKit.flick(s, s.self.yaw, 0, 10) : null;
        if (look != null) out.submit(io.github.noncontextual.playerecho.brain.core.Intent.of(r).subPriority(-2).put(io.github.noncontextual.playerecho.brain.core.Channel.LOOK, look));
    }

    /**
     * 地面组的准备段（原 GroundMace，S4 删）：拿近战组出手要用的那件（与 MeleeSkill 同一个选法，出手那一 tick 不再换格）。
     * 走近归宿主的近战段（S5），出手归宿主的地面近战槽
     */
    private void groundPrep(IntentOwner r, Snapshot s, SkillContext c, IntentSink out) {
        Snapshot.EnemyView t = s.target();
        if (t == null || !t.visible || !s.self.onGround || s.self.usingItem || s.handAssigned()) return;
        Object weapon = io.github.noncontextual.playerecho.brain.skill.melee.MeleeSkill.mainWeapon(c);
        if (weapon != null) out.submit(io.github.noncontextual.playerecho.brain.core.Intent.of(r).subPriority(-2).put(io.github.noncontextual.playerecho.brain.core.Channel.HOTBAR, weapon));
    }

    static boolean isWeapon(Snapshot s, int slot) {
        var m = s.mace;
        return slot >= 0 && (slot == m.mace || slot == m.maceBreach || m.weapon(slot) != null || Arms.weapon(s, slot));
    }

    private Candidate findOrNull(String key) { return options.get(key); }

    private Candidate find(String key) {
        Candidate entry = options.get(key);
        if (entry == null) throw new IllegalStateException("no candidate for " + key);
        return entry;
    }

    private SkillContext context(SkillContext c, IntentOwner mount) {
        return c.child(null, Purpose.ATTACK, mount.regOrder());
    }

    private int decideGap(SkillContext c) {
        return (int) Math.max(1, Math.round(MaceKit.habitDraw(c.habit, "mace.decideEvery", c.rng, 15)));
    }

    /** 各招和留在地面比：偏好 = 习惯权重（空中组和地面按 engage.air 分，偏好表覆盖优先），值 = 照推演多打掉的血 */
    private final class Rating implements ActionPool.Worth<Candidate> {
        private SkillContext c;
        private Map<String, Double> prefs;
        private boolean close, rockets;
        private double groupAir;
        private String other;

        void reset(SkillContext context) {
            c = context;
            prefs = profile == null ? Map.of() : profile.prefs("mace");
            close = byDistance(c.target()) == Mode.GROUND;
            other = close ? "groundMelee" : "pursue";
            groupAir = close ? Math.clamp(c.habit.required("engage.air"), 0, 1) : 1;
            rockets = c.snap.mace.rocketStock > 0 && ElytraFlight.flight(c.snap, c.habit) >= 0;
        }

        public boolean include(Candidate k) {
            var lift = k.lift();
            return !(c.snap.tick < elytraRetryAt && lift == MaceAir.Lift.ELYTRA || c.snap.self.slowFalling && k.needsFall());
        }

        public double share(Candidate k) {
            double w = k.weight(c.habit, prefs);
            if (prefs.containsKey(k.key())) return w;
            boolean wind = rockets && k.lift() != null && ItemIds.WIND.equals(k.lift().source.propulsion);
            return w * groupAir * (wind ? c.habit.required("mace.windWithRockets") : 1);
        }

        public double value(Candidate k) { return EngageSlot.this.value(k, c); }

        public double stay() {
            Double fixed = prefs.get(other);
            return fixed != null ? fixed : close ? c.habit.required("mace.opener.ground") * (1 - groupAir) : c.habit.num("mace.pursueWeight", 0);
        }
    }

    /** 做得成的概率 = 熟练度 × 够着了能砸进去的比例 × 这一仗的实际战果比推演多几成 */
    private double value(Candidate k, SkillContext c) {
        return k.skill() instanceof Opener o ? o.value(c, chance(k, c)) : k.skill().value(c);
    }

    private double chance(Candidate k, SkillContext c) {
        return hand(k, c) * tally.rate(tallyKey(k.key(), c.snap), c.snap.tick);
    }

    private double hand(Candidate k, SkillContext c) {
        return Skill.tierFactor(Proficiency.optionTier(c.habit, k.key())) * through(c.snap);
    }

    /** 起手时推演说有多大概率砸得到，收招时拿来和实际比 */
    private double sure(Candidate k, SkillContext c) {
        return k.skill() instanceof Opener o ? Math.min(1, hand(k, c) * o.sure(c)) : 1;
    }

    private static final int REVIEW = 5;
    private long reviewed = Long.MIN_VALUE / 2;

    /** 选招之间也要知道上天值不值：隔几 tick 算一次，在空中时沿用起跳前的 */
    private double lead(SkillContext c) {
        var s = c.snap;
        if (run == null && (s.self.onGround || s.self.inWater) && s.tick - reviewed >= REVIEW && s.target() != null) {
            rating.reset(c.child(null, Purpose.ATTACK, c.regOrder));
            options.weigh(rating.c, rating);
            reviewed = s.tick;
        }
        return options.lead();
    }

    private long decidedAt = Long.MIN_VALUE;
    private String picked;
    private boolean defencePick;

    public String lastDecision() {
        return picked == null ? "-" : "t" + decidedAt + (defencePick ? " defence" : " " + options.bids()) + " -> " + picked;
    }

    void decide(SkillContext c, SkillRun mount) {
        nextDecision = Long.MAX_VALUE;
        SkillContext kc = context(c, mount);
        rating.reset(kc);
        defencePick = false;
        if (response != null && !response.intercept()) {
            var action = response.action();
            var asked = findOrNull(action.id());
            response = null;
            if (asked != null && asked.skill() == action && rating.include(asked) && action.ready(kc)
                    && asked.weight(kc.habit, rating.prefs) > 0) {
                defencePick = true;
                decidedAt = c.snap.tick;
                picked = asked.key();
                empty = false;
                begin(asked, kc);
                return;
            }
        }
        int i = options.compare(kc, rating);
        reviewed = c.snap.tick;
        Candidate choice = options.at(i);
        decidedAt = c.snap.tick;
        empty = i < 0;
        picked = empty ? "none" : choice == null ? rating.other : choice.key();
        if (empty) mode = Mode.NONE;
        else if (choice != null) begin(choice, kc);
        else picks.merge(picked, 1, Integer::sum);
        if (i >= 0 && choice == null && air != null) air.note(() -> "pick stay | " + options.bids(), kc.snap);
    }

    /**
     * BILI1207 B1′ 的落地事件：挨打当 tick 快照 vy 超过 KNOCK_UP_VY（被击飞）记下，之后第一个着地且不再上冲的 tick 返回 true 一次。
     * 没被击飞的挨打（vy 不够）不记；落地前又挨打照旧等落地
     */
    static final class KnockLanding {
        private boolean pending;

        boolean step(boolean struck, boolean onGround, double vy) {
            boolean up = vy > io.github.noncontextual.playerecho.brain.control.route.Primitives.KNOCK_UP_VY;
            if (struck && up) {
                pending = true;
                return false;
            }
            if (pending && onGround && !up) {
                pending = false;
                return true;
            }
            return false;
        }
    }

    boolean airSuperiorityKit(Snapshot s, SkillContext c) {
        var m = s.mace;
        if (!m.probed || !m.elytraUsable || m.firework < 0 || m.fireworks < 2 || s.self.slowFalling) return false;
        return (m.elytraHotbar >= 0 || m.wearingElytra) && options.any(k -> k.sustained(c));
    }

    private void begin(Candidate k, SkillContext kc) {
        runKey = k.hitKey(kc.snap);
        runSure = sure(k, kc);
        runHit = false;
        empty = false;
        cur = k;
        ctx = kc;
        run = k.skill().start(kc);
        if (air != null) air.note(() -> "pick " + k.key() + " | " + options.bids(), kc.snap);
        mode = Mode.SKILL;
        picks.merge(k.key(), 1, Integer::sum);
    }
}
