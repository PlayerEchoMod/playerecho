package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.skill.MaceKit;
import io.github.noncontextual.playerecho.brain.skill.style.NeedValue;
import io.github.noncontextual.playerecho.brain.core.Angles;

import io.github.noncontextual.playerecho.brain.core.Aim;
import io.github.noncontextual.playerecho.brain.core.ItemAttack;
import io.github.noncontextual.playerecho.brain.core.DiveForecast;
import io.github.noncontextual.playerecho.brain.core.Foresight;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.Button;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.UseAtom;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.skill.Skill;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;

import java.util.function.BooleanSupplier;
import java.util.function.ToIntFunction;

/**
 * 空中出锤反射（mace063 S2，架构审计 R1；docs/MACE.md §4.3）：常驻、不受任何技能槽门控，每 tick 从快照判一次——
 * 离地、没在滑翔、在下落、摔落 &gt; 1.5（重锤加成）、手上 / 快捷栏有锤、看得见的某个敌人（选择器的目标或 MaceView.others）在触及里、
 * 客户端准星命中它（INPUT.md 的切格前准星，不能用偏角、耐心或落地兜底代替）
 * → 选锤 + 左键 + 看它的上身，同一捆。拉升 / 瞄准 / 落地保护 / 逃生在做什么都不影响这一条（0.6.1：到触及不挥 28%，大半是空中技能
 * 已进"落地保护"阶段、没人再发左键）。
 * <ul>
 * <li>点击节奏：每兵 strike.style——timed 打空后隔 strike.retryGap 再点；spam 在准星命中时按 strike.spamGap 连点。
 *     原版松键即清 10 tick 打空锁（BotInput 同样），节奏只受人的点击频率限制。</li>
 * <li>选锤：快切档 ≥ 2 选格与左键同 tick；更低档本 tick 只选格、下一 tick 才点（原版换格当 tick 生效，慢是人的习惯）。</li>
 * <li>斧破盾两拍由 AirStrike 自己发（busy 为真时这里让开）。</li>
 * </ul>
 */
public final class AirSmash implements Skill {

    private final ToIntFunction<Snapshot> maceSlot;
    private final BooleanSupplier busy;
    private long lastClick = Long.MIN_VALUE / 2, lastMiss = Long.MIN_VALUE / 2, pendingAt = Long.MIN_VALUE;
    private int swings, hits;
    /** 这一 tick 为什么没出锤（群战 harness 的"到触及不挥"归因；CLICK = 出了） */
    public enum Block { CLICK, GROUND, GLIDING, USING, RISING, MIN_FALL, NO_MACE, STUN, GAP, NONE_IN_REACH, AIM, ALLY, SWAP, MISTAKE, CHARGE }
    private Block block = Block.GROUND;

    /**
     * @param maceSlot 这一下用哪把锤（空战控制器按属性切换选的；没有为 −1）
     * @param busy     斧破盾两拍正在进行（这一 tick 的左键归它）
     */
    public AirSmash(ToIntFunction<Snapshot> maceSlot, BooleanSupplier busy) {
        this(maceSlot, busy, () -> false);
    }

    /** @param escaping 正在逃（风弹珍珠逃生、空中逃生）：不提前转头、不换胸甲，视角归逃生；够得着照样挥 */
    public AirSmash(ToIntFunction<Snapshot> maceSlot, BooleanSupplier busy, BooleanSupplier escaping) {
        this(maceSlot, busy, escaping, q -> -1);
    }

    /** @param prefer 空战控制器正往谁身上落（AirStrike.chosen；没有为 −1）：提前转头先看它，和空中 WASD 的落点一致 */
    public AirSmash(ToIntFunction<Snapshot> maceSlot, BooleanSupplier busy, BooleanSupplier escaping,
                    ToIntFunction<Snapshot> prefer) {
        this.maceSlot = maceSlot;
        this.busy = busy;
        this.escaping = escaping;
        this.prefer = prefer;
    }

    private final ToIntFunction<Snapshot> prefer;
    private AirStrike spinStrike;
    private long lastDive = Long.MIN_VALUE;

    public AirSmash spinFlight(AirStrike strike) {
        spinStrike = strike;
        return this;
    }
    /** 滑翔中能不能替空战控制器换胸甲：GLIDE_NO 不行（下高处的滑翔、平时）；GLIDE_ANY 对谁都行（落地保护的鞘翅滑下）；≥ 0 = 除了这个 id（俯冲里控制器自己管它的目标） */
    public static final int GLIDE_NO = -2, GLIDE_ANY = -1;
    private ToIntFunction<Snapshot> glideSwap = q -> GLIDE_NO;

    public AirSmash glideSwap(ToIntFunction<Snapshot> mode) {
        this.glideSwap = mode;
        return this;
    }

    /** 切锤同 tick 出手的概率（来源武器 → 锤，档表 quickSwap.maceSameTick；宿主给，默认 1）。没同 tick 就这一 tick 只切锤、下一 tick 按锤的准星再判 */
    private java.util.function.ToDoubleFunction<Snapshot> sameTick = q -> 1;

    public AirSmash sameTick(java.util.function.ToDoubleFunction<Snapshot> p) {
        this.sameTick = p;
        return this;
    }

    /**
     * 左键早于数字键的失误率（AC-FSK-4：档表 quickSwap.maceClickEarly × 每兵 mistake.scale；宿主给，默认 0）。从同 tick 那部分里切出：
     * 与 swapOnly 共用一次随机数，swapOnly 的判定与没有失误时逐位相同
     */
    private java.util.function.ToDoubleFunction<Snapshot> clickEarly = q -> 0;

    public AirSmash clickEarly(java.util.function.ToDoubleFunction<Snapshot> p) {
        this.clickEarly = p;
        return this;
    }

    enum Roll { SWAP_ONLY, CLICK_EARLY, SAME_TICK }

    /** 切锤这一下：只切（swapOnly）、先左键下一 tick 才切（clickEarly）、同 tick 切 + 左键。失误率为 0 时随机数消耗与改前相同 */
    private Roll sameTickRoll(SkillContext c) {
        double p = sameTick.applyAsDouble(c.snap), e = Math.min(p, clickEarly.applyAsDouble(c.snap));
        if (p <= 0) return Roll.SWAP_ONLY;
        if (p >= 1 && e <= 0) return Roll.SAME_TICK;
        double r = c.rng.nextDouble();
        if (r >= p) return Roll.SWAP_ONLY;
        return r < e ? Roll.CLICK_EARLY : Roll.SAME_TICK;
    }

    /** clickEarly 的那一下：T 只交左键（手上还是来源武器，原版按它结算），T + 1 只交数字键切锤；这段下落到落地不再出锤（作者 smash 0 / 14） */
    private long earlyAt = Long.MIN_VALUE / 2;
    /** 出锤 / 出矛的左键经 attack 原子（atoms_framework §7.2）；命中统计仍按本类自己的 pendingAt 读回报 */
    private final ItemAttack attackAtom = new ItemAttack(null);
    private int earlySlot = -1;
    private boolean mistakeSeg;
    private int mistakes;

    private void clickEarlyNow(SkillRun r, IntentSink out, Snapshot s, Snapshot.EnemyView e, int slot, ItemAttack.Basis basis) {
        Intent it = attackAtom.click(s, r, e, Button.CLICK, basis);
        if (it == null) return;
        out.submit(it.put(Channel.LOOK, lookAt(s, e)));
        earlyAt = s.tick;
        earlySlot = slot;
        mistakeSeg = true;
        mistakes++;
        lastClick = s.tick;
        block = Block.MISTAKE;
    }

    /** 本兵出过的 clickEarly 次数（GameTest / 日志） */
    public int mistakes() {
        return mistakes;
    }

    /** 长矛准星的远端（INPUT.md「重锤」：attack_range 4.5 + 0.125 外扩）；快照没探到时用它。剑 / 斧是普通准星 3.0 */
    static final double SPEAR_MAX = 4.625, PLAIN_REACH = 3.0;

    static double spearReach(Snapshot s) {
        return s.mace.spearReach > 0 ? s.mace.spearReach : SPEAR_MAX;
    }

    /** 再落一 tick 才切锤值多少：摔得更高，但他可能已经出了长矛准星 */
    static double spearNext(Snapshot s, Snapshot.EnemyView t, boolean stopSprint) {
        double away = boxDist(s.self.eye.add(s.self.vel), t.pos.add(t.lead()), t);
        return Foresight.odds(spearReach(s), away, Foresight.drift(t) * (1 + t.displayDelay()))
                * NeedValue.smashGain(s, t, s.self.fallDistance - s.self.vel.y(), 1, stopSprint, 0) * NeedValue.H / (NeedValue.H + 1);
    }

    /** 眼睛到碰撞箱（脚在 at、半宽 0.3、高按眼高 / 0.9）的最近距离 */
    private static double boxDist(Vec3 eye, Vec3 at, Snapshot.EnemyView e) {
        return Math.sqrt(boxDistSq(eye, at, e));
    }

    /** {@link #boxDist} 的平方（与 9 比较的调用处不开方） */
    static double boxDistSq(Vec3 eye, Vec3 at, Snapshot.EnemyView e) {
        return DiveForecast.distanceSquared(eye, at, e.height(), 0);
    }

    private final BooleanSupplier escaping;

    private boolean protectedBody(Snapshot s) { return s.combatDefendOnly || escaping.getAsBoolean(); }

    public String id() {return "airSmash";}

    public boolean ready(SkillContext c) {return true;}

    public SkillRun start(SkillContext c) {throw new UnsupportedOperationException("mounted");}

    public int swings() {return swings;}

    public int hits() {return hits;}

    public Block block() {return block;}

    public Status tick(SkillRun r, SkillContext c, IntentSink out) {
        if (c.snap.mace.spinDive && spinStrike != null) {
            if (lastDive != c.snap.tick - 1) spinStrike.begin(c, c.snap.tick);
            lastDive = c.snap.tick;
            // At equal rank the first LOOK wins. The click carries LOOK and
            // SLOT in one bundle, so submit it before the steering look.
            if (!c.snap.self.spinning && !spinStrike.stunBusy(c.snap)) smash(r, c, out);
            spinStrike.tick(r, c, out);
            return Status.RUNNING;
        }
        return smash(r, c, out);
    }

    private Status smash(SkillRun r, SkillContext c, IntentSink out) {
        attackAtom.observe(c.snap);
        Snapshot s = c.snap;
        Snapshot.SelfView me = s.self;
        long now = s.tick;
        if (pendingAt == now - 1) {
            pendingAt = Long.MIN_VALUE;
            if (s.report.attack == Snapshot.Outcome.EXECUTED) {
                swings++;
                if (s.report.hitEntity && !me.onGround) chaining = true;
                int[] w = WHY.computeIfAbsent(clickWhy, k -> new int[2]);
                synchronized (w) {w[0]++;if (s.report.hitEntity) w[1]++;}
                if (s.report.hitEntity) hits++;
                else lastMiss = now - 1;
            } else {
                // 被仲裁拒绝 / 执行时丢弃（没真的点出去）：这一下不算，马上可以再点
                lastClick = Long.MIN_VALUE / 2;
            }
        }
        if (me.onGround || me.inWater) chaining = false;
        if (me.onGround || me.inWater) mistakeSeg = false;
        if (earlyAt == now - 1 && earlySlot >= 0) {
            out.submit(UseAtom.release(r).select(earlySlot));
            block = Block.MISTAKE;
            return Status.RUNNING;
        }
        if (mistakeSeg) {
            block = Block.MISTAKE;
            return Status.RUNNING;
        }
        // STUN1228
        if (busy.getAsBoolean()) {
            block = Block.STUN;
            return Status.RUNNING;
        }
        int slot0 = maceSlot.applyAsInt(s);
        // 持矛出手在提前转头之前：同一 tick 两捆都带 LOOK 时先交的那捆赢，出手捆会被转头捆挡掉
        if (spearStrike(r, c, out, slot0)) return Status.RUNNING;
        if (!me.onGround && !me.inWater && !me.usingItem && slot0 >= 0 && !escaping.getAsBoolean() && anticipate(r, c, out, preAimReach(s)))
            return Status.RUNNING;
        // CONTACT1228
        Snapshot.EnemyView reach0 = pick(s);
        if (me.onGround || me.inWater || me.gliding || me.usingItem || me.vel.y() >= 0 || me.fallDistance <= Ballistics.SMASH_MIN_FALL) {
            block = me.onGround || me.inWater ? Block.GROUND : me.gliding ? Block.GLIDING : me.usingItem ? Block.USING : me.vel.y() >= 0 ? Block.RISING : Block.MIN_FALL;
            if (block == Block.MIN_FALL && reach0 != null && !reach0.crosshair && slot0 >= 0
                    && !escaping.getAsBoolean())
                out.submit(Intent.of(r).put(Channel.LOOK, lookAt(s, reach0)));
            return Status.RUNNING;
        }
        int slot = maceSlot.applyAsInt(s);
        // 这次腾空已经砸中过、这名兵不会连砸（显式 chain.use = 0）：弹起后不再砸，等落地。否则对打不死的靶子会一直弹着砸、永远不落地
        if (chaining && c.habit.required("chain.use") <= 0) {
            block = Block.NO_MACE;
            return Status.RUNNING;
        }
        if (slot < 0) {
            block = Block.NO_MACE;
            return Status.RUNNING;
        }
        Snapshot.EnemyView e = reach0;
        boolean spam = "spam".equals(c.habit.str("strike.style", "timed"));
        int gap = spam ? Math.max(2, (int) Math.round(c.habit.required("strike.spamGap")))
                : MaceKit.retryGap(c.habit);
        if (now - lastClick < gap) {
            block = Block.GAP;
            return Status.RUNNING;
        }
        boolean go = e != null && aimed(s, e);
        // 在触及里但还不出手：把视角交给出锤（看它的上身），不让别的段把准星带走
        if (e != null && !go) out.submit(Intent.of(r).put(Channel.LOOK, lookAt(s, e)));
        if (!go) {
            block = e == null ? Block.NONE_IN_REACH : Block.AIM;
            return Status.RUNNING;
        }
        if (e != null && e.allyInCrosshair) {
            block = Block.ALLY;
            return Status.RUNNING;
        }
        boolean holding = s.inv.selected == slot;
        if (waitCharge(r, out, c, e, lastChance(s, e), false)) {
            out.submit(Intent.of(r).put(Channel.LOOK, lookAt(s, e)));
            return Status.RUNNING;
        }
        Roll roll = holding ? Roll.SAME_TICK : MaceKit.tier(c.habit, "quickSwap") < 2 ? Roll.SWAP_ONLY : sameTickRoll(c);
        if (roll == Roll.SWAP_ONLY) {
            block = Block.SWAP;
            out.submit(UseAtom.release(r).select(slot));
            return Status.RUNNING;
        }
        if (roll == Roll.CLICK_EARLY) {
            clickEarlyNow(r, out, s, e, slot, ItemAttack.Basis.CROSSHAIR);
            return Status.RUNNING;
        }
        Intent it = attackAtom.click(s, r, e, Button.CLICK, ItemAttack.Basis.CROSSHAIR);
        if (it == null) {
            block = Block.AIM;
            return Status.RUNNING;
        }
        out.submit(it.select(slot).put(Channel.LOOK, lookAt(s, e)));
        block = Block.CLICK;
        clickWhy = why;
        lastClick = now;
        pendingAt = now;
        return Status.RUNNING;
    }

    /**
     * 持矛下落（AC-SF-2，INPUT.md「重锤」）：手上是长矛时这一 tick 的准星按长矛的 attack_range（1.875–4.625 格 + 下落方向的移动），
     * 同 tick 切锤 + 左键时出手距离就是它、服务端按锤查 6.0。目标一进长矛准星、过了重锤加成就切锤出手，不等习惯的摔落、不按固定高度。
     * 返回 true = 这一 tick 已交左键（或在等打空间隔）
     */
    private boolean spearStrike(SkillRun r, SkillContext c, IntentSink out, int slot) {
        Snapshot s = c.snap;
        Snapshot.SelfView me = s.self;
        Snapshot.EnemyView t = s.target();
        if (s.mace.spear < 0 || s.inv.selected != s.mace.spear || slot < 0 || t == null || !t.visible || !s.mace.spearCrosshair || t.allyInCrosshair) return false;
        if (me.onGround || me.inWater || me.gliding || me.usingItem || me.vel.y() >= 0 || me.fallDistance <= Ballistics.SMASH_MIN_FALL) return false;
        if (chaining && c.habit.required("chain.use") <= 0 || MaceKit.tier(c.habit, "quickSwap") < 2) return false;
        int gap = "spam".equals(c.habit.str("strike.style", "timed")) ? Math.max(2, (int) Math.round(c.habit.required("strike.spamGap")))
                : MaceKit.retryGap(c.habit);
        if (s.tick - lastClick < gap) {
            block = Block.GAP;
            return true;
        }
        if (waitCharge(r, out, c, t, landing(s), true)) {
            out.submit(Intent.of(r).put(Channel.LOOK, lookAt(s, t)));
            return true;
        }
        if (protectedBody(s) && !t.inReach) {
            // A real spear crosshair proves spear reach, not the shorter mace's reach after a swap.
            Intent it = attackAtom.click(s, r, t, Button.CLICK, ItemAttack.Basis.SPEAR);
            if (it == null) return false;
            out.submit(it.select(s.mace.spear).put(Channel.LOOK, lookAt(s, t)));
            why = 'V'; block = Block.CLICK; clickWhy = why;
            lastClick = s.tick; pendingAt = s.tick;
            return true;
        }
        Roll roll = sameTickRoll(c);
        if (roll == Roll.SWAP_ONLY) {
            block = Block.SWAP;
            out.submit(Intent.of(r).select(slot).put(Channel.LOOK, lookAt(s, t)));
            return true;
        }
        if (roll == Roll.CLICK_EARLY) {
            clickEarlyNow(r, out, s, t, slot, ItemAttack.Basis.SPEAR);
            return true;
        }
        Intent it = attackAtom.click(s, r, t, Button.CLICK, ItemAttack.Basis.SPEAR);
        if (it == null) return false;
        out.submit(it.select(slot).put(Channel.LOOK, lookAt(s, t)));
        why = 'V';
        block = Block.CLICK;
        clickWhy = why;
        lastClick = s.tick;
        pendingAt = s.tick;
        return true;
    }

    // AC-CRIT-3 / CONTACT1228
    private boolean waitCharge(SkillRun r, IntentSink out, SkillContext c, Snapshot.EnemyView target, boolean last, boolean spear) {
        var s = c.snap;
        if (!PERFECT_CRIT || last || protectedBody(s)) return false;
        boolean sprint = CRIT_SPRINT_ON && s.self.sprinting;
        boolean guarded = StunSlam.guarded(s, target);
        double now = guarded ? 0 : NeedValue.smashGain(s, target, s.self.fallDistance, 0, false, 0);
        double later = StunSlam.nextGain(s, target, sprint);
        if (spear && !guarded) later = Math.max(later, spearNext(s, target, sprint));
        // 手生的下一拍准星不一定还在他身上
        double next = Skill.tierFactor(MaceKit.tier(c.habit, "maceSmash")) * later;
        if (!(next > now + NeedValue.exposureCost(s, 1, NeedValue.rate(s)))) return false;
        if (sprint) out.submit(Intent.of(r).put(Channel.MOVE_PLANAR, new io.github.noncontextual.playerecho.brain.core.Move(0, 0)).put(Channel.SPRINT, false));
        block = Block.CHARGE;
        return true;
    }

    /** AC-BENCH-1 overrides these for its comparison runs. */
    public static boolean PERFECT_CRIT = true;
    /**
     * 鞘翅换甲提前量（ElytraTiming.critLead）开关：默认关。打开时 AC-P2 鞘翅两段式两项（ac_p2_air_elytra_twostage、ac_p2_twostage_swaps_after_reopen）
     * 不过（换甲点规划变了），群战基准单场与关掉时无可分辨差别（暴击 0.92 vs 0.91）；ac_bench_1 用 FS_BENCH_LEAD=1 打开做 A/B
     */
    public static boolean CRIT_LEAD_ON = false;
    /** 停疾跑两处（AirStrike.critFall、waitCharge）单独的 A/B 开关（ac_bench_1：FS_BENCH_NOSPRINT=1 关掉）；正常恒为 true */
    public static boolean CRIT_SPRINT_ON = true;

    /** 提前转头看几 tick 后的接触点（AimModel 转 30–60° 要 4–8 tick，再留跟踪收敛的几 tick） */
    /** 滑翔中预计 SWAP_FROM..SWAP_TO tick 后（换胸甲后自由下落）碰到人：现在换胸甲（T 换、T + 1 起能出锤） */
    static final int SWAP_FROM = 1, SWAP_TO = 6;
    private long swapClick = Long.MIN_VALUE / 2;

    /**
     * 出手之前的两件事（4k 群战"到触及不挥"的两大来源）：
     * <ul>
     * <li>滑翔中（落地保护的鞘翅滑下、爬升、俯冲没等到换甲点）预计换胸甲后几 tick 就落到人身上：右键胸甲停滑翔
     *     （作者滑翔中切胸甲 → 选锤 1/2/3 tick），下一 tick 起由下落的出锤接手。</li>
     * <li>自由下落、几 tick 后会落进某个看得见的敌人的触及：现在就把视角转过去（看预计接触那一刻它碰撞箱上最近的点）。
     *     原来进了触及才转，窗口 1–3 tick，AimModel 转不到（到触及不挥里的 AIM）。</li>
     * </ul>
     * 返回 true = 这一 tick 已经交了按键（换胸甲）。
     */
    /**
     * 提前转头的接触距离：手上这件的准星远端减 0.1 余量（AC-SF-2 0.8.1）。持矛 = 长矛准星远端（快照没探到用 4.625），否则锤的普通触及 3.0。
     * 按 3.0 给持矛的兵推接触点时，接触点在兵落到目标正上方的那一 tick，此刻视线就是"往正下看"，长矛窗口里那几 tick 准星都在目标旁边
     */
    static double preAimReach(Snapshot s) {
        boolean spear = s.mace.spear >= 0 && s.inv.selected == s.mace.spear;
        return (spear ? spearReach(s) : PLAIN_REACH) - 0.1;
    }

    private boolean anticipate(SkillRun r, SkillContext c, IntentSink out, double reach) {
        Snapshot s = c.snap;
        Snapshot.SelfView me = s.self;
        if (me.gliding) {
            // 作者 11-14：原剧打法的零俯冲推进权重也管出锤反射，不能绕过空战段提前切甲砸。
            if (!ElytraFlight.boostedDiveAllowed(c.habit, me.fireworkBoostLeft)) return false;
            int chest = s.mace.chestHotbar;
            if (chest < 0 || !s.mace.wearingElytra || me.vel.y() > 0.1 || MaceKit.tier(c.habit, "armorSwap") < 1 || s.tick - swapClick < 4) return false;
            int mode = glideSwap.applyAsInt(s);
            if (mode == GLIDE_NO) return false;
            MaceKit.Contact ct = MaceKit.contact(s, SWAP_FROM, SWAP_TO, 2.9, e -> mode < 0 || e.id != mode);
            if (ct == null || ct.e().allyInCrosshair) return false;
            out.submit(UseAtom.click(r).select(chest)
                    .put(Channel.LOOK, MaceKit.trackPoint(s, ct.point(), 0.3)));
            swapClick = s.tick;
            block = Block.GLIDING;
            return true;
        }
        // 上升段不抢视角（风爆弹起、起跳）：那时的预瞄归空战控制器，这里只管开始往下掉之后
        // 穿着鞘翅（马上要展开滑翔）：按自由下落推的接触点不对，视角归鞘翅控制器
        if (me.vel.y() >= 0.1 || s.mace.wearingElytra || pick(s) != null) return false;
        MaceKit.Contact ct = MaceKit.contact(s, 1, MaceKit.CONTACT_LOOK_AHEAD, reach, prefer.applyAsInt(s));
        if (ct != null) out.submit(Intent.of(r).put(Channel.LOOK, ct.aim(s)));
        return false;
    }

    /** 准星要压到 e 碰撞箱最近点还要再转的偏航（度，带符号；诊断） */
    public static double yawNeed(Snapshot s, Snapshot.EnemyView e) {
        Vec3 d = e.nearestPoint(s.self.eye, 0).sub(s.self.eye);
        return Angles.signedDiff(s.self.yaw, Ballistics.yawTo(d.x(), d.z()));
    }

    /** 触及里、看得见的敌人中准星偏得最少的那个（目标与 MaceView.others） */
    public static Snapshot.EnemyView pick(Snapshot s) {
        Snapshot.EnemyView best = null;
        double bestErr = Double.POSITIVE_INFINITY;
        Snapshot.EnemyView t = s.target();
        if (t != null && t.visible && t.inReach) {
            best = t;
            bestErr = t.crosshair ? -1 : err(s, t);
        }
        for (Snapshot.EnemyView e : s.mace.others) {
            if (!e.visible || !e.inReach) continue;
            double er = e.crosshair ? -1 : err(s, e);
            if (er < bestErr) {
                bestErr = er;
                best = e;
            }
        }
        return best;
    }

    public static double err(Snapshot s, Snapshot.EnemyView e) {
        Vec3 d = e.nearestPoint(s.self.eye, 0).sub(s.self.eye);
        return MaceKit.aimError(s, Ballistics.yawTo(d.x(), d.z()), Ballistics.pitchTo(d.x(), d.y(), d.z()));
    }

    /** 准星门诊断：X 普通准星 / V 持矛准星（AC-SF-2）/ W 等准星 */
    public char why() {return why;}

    /** 最近一次真正交出去的左键是按哪条放行的 */
    public char clickWhy() {return clickWhy;}

    /** 诊断：上一次 aimed 判定时的偏角、要的俯仰、偏航差、看到的水平距离、竖直差 */
    public String dbg = "";
    private char why = '-', clickWhy = '-';
    /** 这次腾空里已经砸中过（之后的下落是风爆弹起的续砸） */
    private boolean chaining;
    /** 诊断：按放行条件统计的出手数 / 命中数（GameTest 读） */
    public static final java.util.Map<Character, int[]> WHY = new java.util.concurrent.ConcurrentHashMap<>();

    private boolean aimed(Snapshot s, Snapshot.EnemyView e) {
        why = e.crosshair ? 'X' : 'W';
        dbg = "crosshair=" + e.crosshair;
        return e.crosshair;
    }

    /**
     * 触及里的跟踪点：看的方向下一 tick 才生效，那时自己已经又落了一 tick——瞄"下一 tick 的眼睛"看到的碰撞箱最近点
     * （再减去这一 tick 的位移，方向不变）。贴着人往下掉时最近点的方向每 tick 转 10–15°，只瞄现在的点会一直落后（4k 群战 AIM）
     */
    static io.github.noncontextual.playerecho.brain.core.Aim lookAt(Snapshot s, Snapshot.EnemyView e) {
        Vec3 v = s.self.vel;
        Vec3 next = s.self.eye.add(v);
        Vec3 feet = MaceKit.ahead(s, e, e.displayDelay() + 1);
        return MaceKit.trackBody(s, e, next, feet);
    }

    /** 下一 tick 就落地（按现在的竖直速度，看得见的脚下地面） */
    static boolean landing(Snapshot s) {
        double land = s.mace.height(s.self.pos.y() + s.self.vel.y());
        return !Double.isNaN(land) && land <= 0;
    }

    /** 按现在的速度再走一 tick，眼睛到它的碰撞箱就超过 3 格，或者下一 tick 就落地（这是最后一个够得着的 tick） */
    static boolean lastChance(Snapshot s, Snapshot.EnemyView e) {
        if (landing(s)) return true;
        Vec3 eye = s.self.eye.add(s.self.vel);
        Vec3 at = MaceKit.ahead(s, e, MaceKit.horizon(s, e.displayDelay() + 1));
        return boxDistSq(eye, at, e) > 9 || !MaceKit.serverReach(s, e, 1, eye, 3);
    }
}
