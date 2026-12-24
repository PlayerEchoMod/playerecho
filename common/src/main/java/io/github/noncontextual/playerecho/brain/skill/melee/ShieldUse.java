package io.github.noncontextual.playerecho.brain.skill.melee;

import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Arbiter;
import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.UseAtom;
import io.github.noncontextual.playerecho.brain.skill.Skill;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;
import io.github.noncontextual.playerecho.brain.skill.reflex.ShieldReact;


/**
 * 常态举盾（docs/SKILLS.md §5.2 PARALLEL、§7.2 H，共用段 = 旧 guard() 的举盾半边）：触及内、对手朝向我且在预举距离内、
 * 对手没拿出斧子、副手是盾且不在冷却时按一下右键举盾（举起后服务端一直用到松右键）。
 * 出手前的松盾由仲裁器按出手技能的确定时刻做（T−1 松、T−5..T 不新举，§5.5），见斧放盾归 ShieldReact；没有出手计划时一次举盾按满本兵 shield.maxHold
 * 就放下 DROP tick（12-01 混战：没有出手计划的持盾者一直举、对面没斧的剑兵一直等，单次举盾最长 49 s）。
 * 对手在 3 格内、看得见、按它上次挥手推算的冷却将满（estCooldown ∈ [0.9, 1)）时以 REFLEX 申请（§5.2 自保优先），
 * 盖过出手技能的 lookahead；冷却早已满着的对手（一直没挥手）不算将满，否则不出手的目标会把兵永远压在盾后面。
 * 升 REFLEX 后至少保持 SHIELD_DELAY tick（0.7.7，4q）：盾举满 blockDelay 才挡，2 tick 就被出手技能松掉的盾只是点按右键。
 */
public final class ShieldUse implements Skill {
    /** 抽"这段举不举"用的独立随机流（不动战斗流的抽签序列）；null = 用 c.rng */
    private final io.github.noncontextual.playerecho.brain.core.Rng own;
    /** 两次自己出手之间算一段（sinceSwing 归零即新的一段）；这一段做不做常态举盾（AC-COMP-6，shield.rhythm.p） */
    private int lastSince = Integer.MAX_VALUE;
    private boolean raiseGap = true;
    /** 这一次举盾的 use 原子（atoms_framework §5 第 2 步）：连续每 tick 申请算同一次，断开一 tick 以上重建；效果 = 举满 blockDelay 进入格挡 */
    private UseAtom raise;
    private long raiseTick = Long.MIN_VALUE / 2;
    /** 每次举盾抽一个按住时长（HUM1223）：下限 8 = 举满 5 tick 后至少再挡 3 */
    static final io.github.noncontextual.playerecho.brain.core.Dist HOLD = new io.github.noncontextual.playerecho.brain.core.Dist.Clamped(
            new io.github.noncontextual.playerecho.brain.core.Dist.Normal(10, 2, true), 8, Arbiter.SHIELD_HOLD_MAX);
    private int holdTicks = Arbiter.SHIELD_HOLD;
    /** 按满 shield.maxHold 放下后，这一 tick 之前不再举 */
    private long dropUntil = Long.MIN_VALUE;

    public ShieldUse() {
        this(null);
    }

    public ShieldUse(io.github.noncontextual.playerecho.brain.core.Rng own) {
        this.own = own;
    }
    /** §5.2：升 REFLEX 的距离与推算冷却下限 */
    static final double THREAT_DIST = 3.0;
    static final float THREAT_COOLDOWN = 0.9f;
    /** 按满 maxHold 后放下多久：对手看到放下（视延迟约 2–3 tick）后够它走完一次出手 */
    static final int DROP = 20;

    @Override
    public String id() {
        return "shieldUse";
    }

    @Override
    public boolean ready(SkillContext c) {
        return true;
    }

    @Override
    public SkillRun start(SkillContext c) {
        return new SkillRun(this, null, Band.PARALLEL, c.regOrder, c.snap.tick, null);
    }

    @Override
    public Status tick(SkillRun r, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        Snapshot.EnemyView t = s.target();
        if (!s.fight.engage() || t == null || s.self.usingItem && !ItemIds.SHIELD.equals(s.self.activeItem)) return Status.RUNNING;
        // 举盾按习惯收窄（TODO 4w F4 收窄分支，AC-COMP-6）：改前交战举盾占比 0.213 已高于真人带上端 0.21；每段（自己两次出手之间）开头按 p 抽这段举不举，
        // p = 1（缺省）不抽、照旧
        if (s.self.sinceSwing < lastSince) raiseGap = drawGap(c);
        lastSince = s.self.sinceSwing;
        // 这段不举盾（含自保 REFLEX）：只停常态举盾、留着自保时，自保多成了"新举"，常被出手的 T−1 合成松盾截在 5 tick 内（点按右键，AC-Q4-2），
        // 加"出手前 6 tick / 放下 2 tick 内不新举"两条补丁后 ac_q4_2 / ac_comp_5 / ac_comp_6 仍轮流冒出 1–3 次短举或快速重举（part 10 单跑 e–g）。
        // 这一段整段不举是"懒得举盾"的习惯，p = 1 时与改前完全相同
        // backoff_audit_1207 §6.3 c1
        if (!raiseGap || s.tick < dropUntil && !selfGuard(c, t)) return Status.RUNNING;
        if (s.self.usingItem && s.self.useTicks >= c.habit.required("shield.maxHold") && !imminent(t) && !(r.has(REFLEX_UNTIL) && s.tick <= r.param(REFLEX_UNTIL))) {
            dropUntil = s.tick + DROP;
            raise = null;
            return Status.RUNNING;
        }
        boolean axeOut = "axe".equals(t.mainHandClass) && t.dist < c.prof.num("axeThreat", Double.NaN);
        boolean shield = UseAtom.blockPremise(s) == null;
        if (shield && !axeOut && !mirrored(r, s, t) && t.facingDot > c.habit.required("shield.faceDot") && t.dist < c.habit.required("shield.preRaiseDistance")) {
            boolean fresh = raise == null || s.tick - raiseTick > 1;
            // 闪盾（作者 11-13「打 pot 还是 smp 的时候观察到 bot 低血量时闪盾」）：SMP 对打三局 331 次举盾里 204 次正好 5 tick——刚出完手就举、举满
            // blockDelay（5 tick）那一 tick 就被自己下一下的出手松掉，只挡 1 tick。两次出手之间放不下一次有用的举盾就不新举：
            // 要留出「出手前不新举的 SHIELD_DELAY + 举满 blockDelay 的 SHIELD_DELAY + 至少挡 shield.minBlock tick」。对手下一下马上到的自保举盾照旧，但举起后按满这么久
            // 做法：新举的盾一律按常态（PARALLEL）申请，由仲裁器按出手计划拦（Arbiter.SHIELD_ROOM：离计划出手不到 15 tick 不新举）；
            // 「对手下一下马上到」只把已经举着的盾升成自保（不为自己的出手放下），不再为它新举——盾要举满 5 tick 才挡，对手冷却 0.9 → 1 只有一两 tick，新举来不及
            if (fresh) {
                raise = UseAtom.block(null);
                holdTicks = (int) HOLD.sample(c.rng);
            }
            raiseTick = s.tick;
            Intent it = raise.tick(s, r, null, true);
            it.minHold = true;
            it.holdTicks = holdTicks;
            it.noTap = true;
            // 自保举起的盾至少按满 blockDelay（举不满不挡，等于点一下右键，4q）：对手冷却推算过了 1.0 也不立刻降回常态
            boolean keep = !fresh;
            // 档 3（作者 11-16「对方冷却快满时，档 3 先举盾挡下这一刀再还手」）：按看到的挥手节奏预判它下一刀在 PRE_RAISE tick 内，
            // 新举也升自保、按到预判那一刀之后 2 tick（盾要举满 5 tick 才挡，晚于这个窗口再举就挡不住）；它挥出去后预判重置、自保结束，出手技能照常还手
            boolean counterReady = s.self.attackProgress >= 0.9f && t.inReach && (fresh || counterWindow(s, t));
            if (counterReady && !fresh) r.param(REFLEX_UNTIL, -1);
            int soon = !counterReady && io.github.noncontextual.playerecho.brain.skill.Proficiency.tier(c.habit, "shieldUse") >= 3 ? swingIn(t) : -1;
            if (soon >= 0 && soon <= PRE_RAISE && t.visible && t.dist < THREAT_DIST) {
                r.param(REFLEX_UNTIL, Math.max(r.has(REFLEX_UNTIL) ? r.param(REFLEX_UNTIL) : 0, s.tick + soon + 2));
                keep = true;
            }
            if (imminent(t) && keep) r.param(REFLEX_UNTIL, Math.max(r.has(REFLEX_UNTIL) ? r.param(REFLEX_UNTIL) : 0, s.tick + Arbiter.SHIELD_DELAY));
            if (keep && (imminent(t) || r.has(REFLEX_UNTIL) && s.tick <= r.param(REFLEX_UNTIL))) it.band(Band.REFLEX);
            out.submit(it);
        }
        return Status.RUNNING;
    }

    private static final String REFLEX_UNTIL = "reflexUntil";

    /**
     * 0.9.3 F5a（design/shield_axe_093.md）：对手正举着盾（看得见举盾动画）就不为它举盾——举着盾的它打不了我；两人对举谁都不出手（NULL 对打僵持）。
     * 它放下盾、或推算冷却将满（imminent）时照旧；已升 REFLEX 的自保盾照旧按满 SHIELD_DELAY（举不满等于点按右键，4q）
     */
    static boolean mirrored(SkillRun r, Snapshot s, Snapshot.EnemyView t) {
        return t.raising && !imminent(t) && !(r.has(REFLEX_UNTIL) && s.tick <= r.param(REFLEX_UNTIL));
    }

    private boolean drawGap(SkillContext c) {
        double p = c.habit.required("shield.rhythm.p");
        if (p >= 1) return true;
        if (p <= 0) return false;
        return (own != null ? own : c.rng).nextDouble() < p;
    }

    /** 档 3 预举窗口：举满 blockDelay（5 tick）+ 按下到原版开始用的链路约 2 tick + 余量 2 tick（11-16 实测窗口 6 时刀落下时盾多半只举了 3 tick） */
    static final int PRE_RAISE = 9;

    /**
     * 预判对手下一刀还有几 tick（看得见的挥手节奏，同 JumpReset：看到 ≥ 2 个间隔时 = 间隔指数平均 − (swingAgo + 1)，过了期按 0，过期超过 PRE_RAISE 为 −1）；
     * 节奏不够时推算冷却在 [0.9, 1) 记 1；都看不出为 −1
     */
    static int swingIn(Snapshot.EnemyView t) {
        if (t.swingIntervals >= 2 && !Float.isNaN(t.swingInterval)) {
            // swingAgo 从「看到」挥手算起；看到的那一帧比它真挥手晚 viewDelay − CLIENT_LAG tick，真实的下一刀相应早这么多
            int lag = (int) Math.max(0, Math.round(t.viewDelay - Snapshot.EnemyView.CLIENT_LAG));
            int d = Math.round(t.swingInterval) - (t.swingAgo + 1) - lag;
            // 过期太久 = 它在等、节奏断了：不再预判（否则一个不出手的对手会把兵一直压在盾后面）
            return d < -PRE_RAISE ? -1 : Math.max(0, d);
        }
        return t.estCooldown >= THREAT_COOLDOWN && t.estCooldown < 1f ? 1 : -1;
    }

    /** 自保举盾的前提：它的下一剑马上要来，或档 3 预判它下一刀在 PRE_RAISE tick 内（放下窗口 DROP 只挡常态举盾） */
    static boolean selfGuard(SkillContext c, Snapshot.EnemyView t) {
        if (imminent(t)) return true;
        if (!t.visible || t.dist >= THREAT_DIST || c.habit == null || io.github.noncontextual.playerecho.brain.skill.Proficiency.tier(c.habit, "shieldUse") < 3) return false;
        int soon = swingIn(t);
        return soon >= 0 && soon <= PRE_RAISE;
    }

    /** 挡完一刀的还手空当：盾已按满 SHIELD_DELAY，对手下一刀不是马上到，按它的节奏也至少还有 SHIELD_DELAY tick；这时盾降回常态，出手计划可以松盾 */
    static boolean counterWindow(Snapshot s, Snapshot.EnemyView t) {
        if (!s.self.usingItem || s.self.useTicks < Arbiter.SHIELD_DELAY || imminent(t)) return false;
        int soon = swingIn(t);
        return soon < 0 || soon >= Arbiter.SHIELD_DELAY;
    }

    /** 对手 3 格内、看得见、推算冷却将满：它的下一剑马上要来 */
    static boolean imminent(Snapshot.EnemyView t) {
        return t.visible && t.dist < THREAT_DIST && t.estCooldown >= THREAT_COOLDOWN && t.estCooldown < 1f;
    }
}
