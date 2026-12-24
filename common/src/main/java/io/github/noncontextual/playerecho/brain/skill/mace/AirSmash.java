package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.skill.MaceKit;
import io.github.noncontextual.playerecho.brain.core.Angles;

import io.github.noncontextual.playerecho.brain.core.Aim;
import io.github.noncontextual.playerecho.brain.core.AttackAtom;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.Button;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.HotbarSlot;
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
    private final java.util.function.ToDoubleFunction<Snapshot> minFall;
    private long lastClick = Long.MIN_VALUE / 2, lastMiss = Long.MIN_VALUE / 2, pendingAt = Long.MIN_VALUE;
    private int swings, hits;
    /** 这一 tick 为什么没出锤（群战 harness 的"到触及不挥"归因；CLICK = 出了） */
    public enum Block { CLICK, GROUND, GLIDING, USING, RISING, MIN_FALL, NO_MACE, STUN, GAP, NONE_IN_REACH, AIM, ALLY, SWAP, LOW_HP, HEIGHT, MISTAKE, CHARGE }
    private Block block = Block.GROUND;

    /**
     * @param maceSlot 这一下用哪把锤（空战控制器按属性切换选的；没有为 −1）
     * @param busy     斧破盾两拍正在进行（这一 tick 的左键归它）
     */
    public AirSmash(ToIntFunction<Snapshot> maceSlot, BooleanSupplier busy) {
        this(maceSlot, busy, q -> Double.NaN);
    }

    /** @param minFall 这段下落出锤要过的摔落（空战控制器按段给；NaN = 按习惯 mace.minFall） */
    public AirSmash(ToIntFunction<Snapshot> maceSlot, BooleanSupplier busy, java.util.function.ToDoubleFunction<Snapshot> minFall) {
        this(maceSlot, busy, minFall, () -> false);
    }

    /** @param escaping 正在逃（风弹珍珠逃生、空中逃生）：不提前转头、不换胸甲，视角归逃生；够得着照样挥 */
    public AirSmash(ToIntFunction<Snapshot> maceSlot, BooleanSupplier busy, java.util.function.ToDoubleFunction<Snapshot> minFall, BooleanSupplier escaping) {
        this(maceSlot, busy, minFall, escaping, q -> -1);
    }

    /** @param prefer 空战控制器正往谁身上落（AirStrike.chosen；没有为 −1）：提前转头先看它，和空中 WASD 的落点一致 */
    public AirSmash(ToIntFunction<Snapshot> maceSlot, BooleanSupplier busy, java.util.function.ToDoubleFunction<Snapshot> minFall, BooleanSupplier escaping,
                    ToIntFunction<Snapshot> prefer) {
        this.maceSlot = maceSlot;
        this.busy = busy;
        this.minFall = minFall;
        this.escaping = escaping;
        this.prefer = prefer;
    }

    private final ToIntFunction<Snapshot> prefer;
    /** 滑翔中能不能替空战控制器换胸甲：GLIDE_NO 不行（下高处的滑翔、平时）；GLIDE_ANY 对谁都行（落地保护的鞘翅滑下）；≥ 0 = 除了这个 id（俯冲里控制器自己管它的目标） */
    public static final int GLIDE_NO = -2, GLIDE_ANY = -1;
    private ToIntFunction<Snapshot> glideSwap = q -> GLIDE_NO;

    public AirSmash glideSwap(ToIntFunction<Snapshot> mode) {
        this.glideSwap = mode;
        return this;
    }

    /** 这一段持来源武器下落的切锤高度上限 h_ep（AC-SF-4，空战控制器按段抽；NaN = 不设高度门） */
    private java.util.function.ToDoubleFunction<Snapshot> swapHeight = q -> Double.NaN;

    public AirSmash swapHeight(java.util.function.ToDoubleFunction<Snapshot> h) {
        this.swapHeight = h;
        return this;
    }

    /** 兜底②（AC-SF-4，AI 助手代定）：目标此刻在来源武器的准星里、下一 tick 就出准星时提前切锤的概率（档表 maceSmash.swapLeaveP；空战控制器给，0 = 不用） */
    private java.util.function.ToDoubleFunction<Snapshot> swapLeave = q -> 0;
    private long leaveSeen = Long.MIN_VALUE;
    private boolean leaveOk;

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
    private final AttackAtom attackAtom = new AttackAtom(null);
    private int earlySlot = -1;
    private boolean mistakeSeg;
    private int mistakes;

    private void clickEarlyNow(SkillRun r, IntentSink out, Snapshot s, Snapshot.EnemyView e, int slot, AttackAtom.Basis basis) {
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

    public AirSmash swapLeave(java.util.function.ToDoubleFunction<Snapshot> p) {
        this.swapLeave = p;
        return this;
    }

    /** 长矛准星的远端（INPUT.md「重锤」：attack_range 4.5 + 0.125 外扩）；快照没探到时用它。剑 / 斧是普通准星 3.0 */
    static final double SPEAR_MAX = 4.625, PLAIN_REACH = 3.0;

    /**
     * 兜底②：目标此刻在手上来源武器的准星里（长矛按 spearCrosshair、剑 / 斧按普通准星），按现在的速度与目标外推再走一 tick，眼睛到它碰撞箱的距离超出
     * 这件武器准星的远端（长矛 4.625、剑 / 斧 3.0）。出准星的那一段里只在第一 tick 抽一次签，概率 swapLeave
     */
    private boolean leaveFallback(SkillContext c, Snapshot s) {
        Snapshot.EnemyView t = s.target();
        boolean spear = s.mace.spear >= 0 && s.inv.selected == s.mace.spear;
        boolean inX = t != null && t.visible && (spear ? s.mace.spearCrosshair : t.crosshair);
        if (!inX || !leavesCrosshair(s, t, spear)) return false;
        if (leaveSeen != s.tick - 1) {
            double p = swapLeave.applyAsDouble(s);
            leaveOk = p >= 1 || p > 0 && c.rng.nextDouble() < p;
        }
        leaveSeen = s.tick;
        return leaveOk;
    }

    /**
     * 只算从远端出去（目标走开 / 自己飘过头，群战里砸空的主要情形）。从长矛的近端 1.875 出去（落到目标身边）不算：那一版在 AC-SF-4 单元场景
     * （目标水平 1.7 格）里每段落到离地约 1.6 格就触发，档 2 出手离地 p10 从 0.54 抬到 1.08，出了作者带 [0.3, 0.8]（10-29 实测，AI 助手代定不收）
     */
    static boolean leavesCrosshair(Snapshot s, Snapshot.EnemyView e, boolean spear) {
        double hi = spear ? (s.mace.spearReach > 0 ? s.mace.spearReach : SPEAR_MAX) : PLAIN_REACH;
        double now = boxDist(s.self.eye, e.pos, e), next = boxDist(s.self.eye.add(s.self.vel), e.pos.add(e.lead()), e);
        return now <= hi && next > hi;
    }

    /** 眼睛到碰撞箱（脚在 at、半宽 0.3、高按眼高 / 0.9）的最近距离 */
    private static double boxDist(Vec3 eye, Vec3 at, Snapshot.EnemyView e) {
        return Math.sqrt(boxDistSq(eye, at, e));
    }

    /** {@link #boxDist} 的平方（与 9 比较的调用处不开方） */
    static double boxDistSq(Vec3 eye, Vec3 at, Snapshot.EnemyView e) {
        double dx = Math.max(0, Math.abs(eye.x() - at.x()) - 0.3), dz = Math.max(0, Math.abs(eye.z() - at.z()) - 0.3);
        double top = at.y() + Math.max(0.5, e.eye.y() - e.pos.y()) / 0.9;
        double dy = eye.y() < at.y() ? at.y() - eye.y() : Math.max(0, eye.y() - top);
        return dx * dx + dy * dy + dz * dz;
    }

    /**
     * 高度门（AC-SF-4）：本 tick 离地 ≤ h_ep；或下一 tick（原版先按当前速度移动，Ballistics.nextFallVy）会低于 h_ep、本 tick 离 h_ep 更近（作者的分布是选锤 tick 的离地高度，
     * 取"第一次 ≤ h_ep"会系统性偏低半个下落步长）；或下一 tick 就着地（兜底）。地面高度不知道时放行
     */
    static boolean heightReached(double h, double vy, double hep) {
        if (Double.isNaN(h) || Double.isNaN(hep) || h <= hep) return true;
        double next = h + vy;
        return next <= 0 || next < hep && h - hep <= hep - next;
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
            out.submit(Intent.of(r).put(Channel.HOTBAR, new HotbarSlot(earlySlot)).put(Channel.MOUSE_R, Button.RELEASE));
            block = Block.MISTAKE;
            return Status.RUNNING;
        }
        if (mistakeSeg) {
            block = Block.MISTAKE;
            return Status.RUNNING;
        }
        // AC-CHAIN-1 / SPAR9
        if (chaining && !me.onGround && me.hp + me.absorption < c.habit.required("windJump.minHp") && !lethalLanding(s) && !savesFall(s)) {
            block = Block.LOW_HP;
            return Status.RUNNING;
        }
        int slot0 = maceSlot.applyAsInt(s);
        // 持长矛下落（AC-SF-4，0.8.0 part 5 起只管长矛）：没到这一段的切锤高度就不切锤出手；提前转头照做。剑 / 斧是普通准星 3.0，
        // 准星本身逼着贴近、压低才打得到，再加 h_ep 门会落过目标不挥（AC-SF-7）：照一直拿锤的出手条件走（准星 + mace.minFall 与其兜底）。完全体够得着就砸，不等
        if (!me.onGround && !me.inWater && !me.gliding && me.vel.y() < 0 && s.mace.spear >= 0 && s.inv.selected == s.mace.spear && s.inv.selected != slot0
                && !heightReached(s.mace.height(me.pos.y()), me.vel.y(), swapHeight.applyAsDouble(s)) && !leaveFallback(c, s) && !reachLeaving(c, s)
                && !io.github.noncontextual.playerecho.brain.data.Perfect.on(c.habit)) {
            if (!me.usingItem && slot0 >= 0 && !busy.getAsBoolean() && !escaping.getAsBoolean()) anticipate(r, c, out, PLAIN_REACH - 0.1);
            block = Block.HEIGHT;
            return Status.RUNNING;
        }
        // 持矛出手在提前转头之前：同一 tick 两捆都带 LOOK 时先交的那捆赢，出手捆会被转头捆挡掉
        if (spearStrike(r, c, out, slot0)) return Status.RUNNING;
        if (!me.onGround && !me.inWater && !me.usingItem && slot0 >= 0 && !busy.getAsBoolean() && !escaping.getAsBoolean() && anticipate(r, c, out, preAimReach(s)))
            return Status.RUNNING;
        double need = minFall.applyAsDouble(s);
        // 出锤的摔落门槛：每兵 mace.minFall（作者多在落得够深才挥，太早挥打空了要隔一下才能再点），至少过重锤加成的 1.5 格
        if (Double.isNaN(need)) need = Math.max(Ballistics.SMASH_MIN_FALL + 0.01, c.habit.num("mace.minFall", 3));
        // 快落地了还没到自己习惯的摔落：够得着就挥（不挥就白跳一次），只要过了重锤加成
        double h = s.mace.height(me.pos.y());
        if (!Double.isNaN(h) && h < 2.5) need = Ballistics.SMASH_MIN_FALL + 0.01;
        // 下一 tick 就出触及（落得快、冲得快）：过了重锤加成就挥，不等自己习惯的摔落（4k 群战：到触及不挥里的 MIN_FALL）
        // 等到自己习惯的摔落时已经出了触及 / 落了地（贴着人落下来、人在侧面）：过了重锤加成就挥
        Snapshot.EnemyView reach0 = pick(s);
        if (reach0 != null && (lastChance(s, reach0) || !reachAt(s, reach0, need))) need = Ballistics.SMASH_MIN_FALL + 0.01;
        if (me.onGround || me.inWater || me.gliding || me.usingItem || me.vel.y() >= 0 || me.fallDistance <= Math.max(Ballistics.SMASH_MIN_FALL, need)) {
            block = me.onGround || me.inWater ? Block.GROUND : me.gliding ? Block.GLIDING : me.usingItem ? Block.USING : me.vel.y() >= 0 ? Block.RISING : Block.MIN_FALL;
            if (block == Block.MIN_FALL && reach0 != null && !reach0.crosshair && slot0 >= 0
                    && !busy.getAsBoolean() && !escaping.getAsBoolean())
                out.submit(Intent.of(r).put(Channel.LOOK, lookAt(s, reach0)));
            return Status.RUNNING;
        }
        int slot = maceSlot.applyAsInt(s);
        // 这次腾空已经砸中过、这名兵不会连砸（显式 chain.use = 0）：弹起后不再砸，等落地。否则对打不死的靶子会一直弹着砸、永远不落地
        if (chaining && c.habit.required("chain.use") <= 0) {
            block = Block.NO_MACE;
            return Status.RUNNING;
        }
        if (slot < 0 || busy.getAsBoolean()) {
            block = slot < 0 ? Block.NO_MACE : Block.STUN;
            return Status.RUNNING;
        }
        Snapshot.EnemyView e = pick(s);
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
        if (waitCharge(r, out, c, s, e == null || lastChance(s, e))) {
            out.submit(Intent.of(r).put(Channel.LOOK, lookAt(s, e)));
            return Status.RUNNING;
        }
        Roll roll = holding ? Roll.SAME_TICK : MaceKit.tier(c.habit, "quickSwap") < 2 ? Roll.SWAP_ONLY : sameTickRoll(c);
        if (roll == Roll.SWAP_ONLY) {
            block = Block.SWAP;
            out.submit(Intent.of(r).put(Channel.HOTBAR, new HotbarSlot(slot)).put(Channel.MOUSE_R, Button.RELEASE));
            return Status.RUNNING;
        }
        if (roll == Roll.CLICK_EARLY) {
            clickEarlyNow(r, out, s, e, slot, AttackAtom.Basis.CROSSHAIR);
            return Status.RUNNING;
        }
        Intent it = attackAtom.click(s, r, e, Button.CLICK, AttackAtom.Basis.CROSSHAIR);
        if (it == null) {
            block = Block.AIM;
            return Status.RUNNING;
        }
        out.submit(it.put(Channel.HOTBAR, new HotbarSlot(slot)).put(Channel.LOOK, lookAt(s, e)));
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
        if (busy.getAsBoolean() || chaining && c.habit.required("chain.use") <= 0 || MaceKit.tier(c.habit, "quickSwap") < 2) return false;
        int gap = "spam".equals(c.habit.str("strike.style", "timed")) ? Math.max(2, (int) Math.round(c.habit.required("strike.spamGap")))
                : MaceKit.retryGap(c.habit);
        if (s.tick - lastClick < gap) {
            block = Block.GAP;
            return true;
        }
        if (waitCharge(r, out, c, s, leavesCrosshair(s, t, true) || landing(s))) {
            out.submit(Intent.of(r).put(Channel.LOOK, lookAt(s, t)));
            return true;
        }
        if (protectedBody(s) && !t.inReach) {
            // A real spear crosshair proves spear reach, not the shorter mace's reach after a swap.
            Intent it = attackAtom.click(s, r, t, Button.CLICK, AttackAtom.Basis.SPEAR);
            if (it == null) return false;
            out.submit(it.put(Channel.HOTBAR, new HotbarSlot(s.mace.spear)).put(Channel.LOOK, lookAt(s, t)));
            why = 'V'; block = Block.CLICK; clickWhy = why;
            lastClick = s.tick; pendingAt = s.tick;
            return true;
        }
        Roll roll = sameTickRoll(c);
        if (roll == Roll.SWAP_ONLY) {
            block = Block.SWAP;
            out.submit(Intent.of(r).put(Channel.HOTBAR, new HotbarSlot(slot)).put(Channel.LOOK, lookAt(s, t)));
            return true;
        }
        if (roll == Roll.CLICK_EARLY) {
            clickEarlyNow(r, out, s, t, slot, AttackAtom.Basis.SPEAR);
            return true;
        }
        Intent it = attackAtom.click(s, r, t, Button.CLICK, AttackAtom.Basis.SPEAR);
        if (it == null) return false;
        out.submit(it.put(Channel.HOTBAR, new HotbarSlot(slot)).put(Channel.LOOK, lookAt(s, t)));
        why = 'V';
        block = Block.CLICK;
        clickWhy = why;
        lastClick = s.tick;
        pendingAt = s.tick;
        return true;
    }

    /**
     * 暴击的蓄力门（AC-CRIT-3，作者 10-29「重锤打出暴击（前提是秒切前一个武器 cd 结束或重锤本身 cd 结束）」）：原版暴击要求出手时
     * getAttackCooldownProgress(0.5) &gt; 0.9；同 tick 数字键 + 左键时服务端还按手上这把（来源武器，或一直拿着的锤）的蓄力算。下一 tick 出手时的蓄力
     * = 此刻读数：快照在玩家 tick 之后取，下一 tick 的攻击包在下一次玩家 tick（lastAttackedTicks + 1）之前处理（ac_crit_2 实测：快照 0.891 → 出手 0.891）。档 3（maceSmash）蓄力不够、下一 tick 目标还在够得着的地方就再等一 tick；要出触及 / 要落地了照常出手（不丢这一击）。
     * 档 0–2 不走这条（随机数流不变）
     */
    private boolean waitCharge(SkillRun r, IntentSink out, SkillContext c, Snapshot s, boolean last) {
        int tier = MaceKit.tier(c.habit, "maceSmash");
        // 快速下落（竖直珍珠风弹、鞘翅俯冲换甲后）：触及窗口只有 1–2 tick，等一 tick 多半就丢了这一击（ac_p2_fix_fall_aim 6 中 5 → 2、
        // ac_p2_air_elytra_twostage 完整序列 0–1 / 6），不等
        if (s.self.vel.y() < -FAST_FALL) last = true;
        // 疾跑中（风弹助跑、空中 W 修落点带着的疾跑）：原版 isCriticalHit 要求不在疾跑；客户端只有松开 W 才停疾跑（shouldStopSprinting 不看疾跑键），
        // 停疾跑包在 tick 末发、服务端下一 tick 起生效。档 3 这一 tick 松 W、下一 tick 再出手
        boolean sprint = !protectedBody(s) && waitForSprint(tier, last, s.self.sprinting);
        if (sprint) out.submit(Intent.of(r).put(Channel.MOVE_PLANAR, new io.github.noncontextual.playerecho.brain.core.Move(0, 0)).put(Channel.SPRINT, false));
        if (!sprint && !waitForCharge(tier, last, chargeAtNextTick(s))) return false;
        block = Block.CHARGE;
        return true;
    }

    static boolean waitForSprint(int smashTier, boolean last, boolean sprinting) {
        return PERFECT_CRIT && CRIT_SPRINT_ON && smashTier >= 3 && !last && sprinting;
    }

    static boolean waitForCharge(int smashTier, boolean last, double charge) {
        return PERFECT_CRIT && smashTier >= 3 && !last && !(charge > CRIT_CHARGE);
    }

    /** AC-BENCH-1 overrides these for its comparison runs. */
    public static boolean PERFECT_CRIT = true;
    /**
     * 鞘翅换甲提前量（ElytraTiming.critLead）开关：默认关。打开时 AC-P2 鞘翅两段式两项（ac_p2_air_elytra_twostage、ac_p2_twostage_swaps_after_reopen）
     * 不过（换甲点规划变了），群战基准单场与关掉时无可分辨差别（暴击 0.92 vs 0.91）；ac_bench_1 用 FS_BENCH_LEAD=1 打开做 A/B
     */
    public static boolean CRIT_LEAD_ON = false;
    /** 停疾跑两处（AirStrike.critFall、waitForSprint）单独的 A/B 开关（ac_bench_1：FS_BENCH_NOSPRINT=1 关掉）；正常恒为 true */
    public static boolean CRIT_SPRINT_ON = true;

    /**
     * 档 3 的高度门兜底（AC-BENCH-1 群战：到触及不挥的段里 HEIGHT 占多数）：任一看得见、在触及里的敌人（不只是选中的目标、不要求在来源武器准星里）
     * 下一 tick 就出触及，就不等切锤高度，这一 tick 出手。档 0–2 照旧只用 leaveFallback（选中目标 + 准星 + swapLeaveP）
     */
    private boolean reachLeaving(SkillContext c, Snapshot s) {
        if (!PERFECT_CRIT || MaceKit.tier(c.habit, "maceSmash") < 3) return false;
        Snapshot.EnemyView e = pick(s);
        return e != null && (lastChance(s, e) || !reachAtHeight(s, e, swapHeight.applyAsDouble(s)));
    }

    /**
     * 按现在的速度落到离地 hep（切锤高度）那一 tick，眼睛到 e 碰撞箱是否还 ≤ 3 格（e 按看到的速度外推，最多 10 tick）。不在了 = 等切锤高度会丢掉这一击，
     * 档 3 现在就出手（AC-BENCH-1：群战里目标边走边被别人挤，等到低处时多半已出触及）
     */
    static boolean reachAtHeight(Snapshot s, Snapshot.EnemyView e, double hep) {
        if (Double.isNaN(hep)) return true;
        Vec3 p = s.self.pos, v = s.self.vel;
        for (int k = 1; k <= 30; k++) {
            p = p.add(v);
            v = new Vec3(v.x() * 0.91, Ballistics.nextFallVy(v.y()), v.z() * 0.91);
            double h = s.mace.height(p.y());
            if (Double.isNaN(h)) return true;
            if (h > hep && h > 0) continue;
            Vec3 eye = p.add(new Vec3(0, Ballistics.EYE, 0)), at = MaceKit.ahead(s, e, MaceKit.horizon(s, k));
            return boxDistSq(eye, at, e) <= 9;
        }
        return true;
    }

    /** 蓄力 / 停疾跑门不再等的下落速度（格 / tick） */
    static final double FAST_FALL = 1.0;

    /** 原版暴击的蓄力线（PlayerEntity.attack：getAttackCooldownProgress(0.5) &gt; 0.9） */
    static final double CRIT_CHARGE = 0.9;

    /** 下一 tick 输入出手时服务端读到的蓄力（= 快照读数，见上） */
    static double chargeAtNextTick(Snapshot s) {
        return s.self.attackProgress;
    }

    // SPAR9
    private static boolean savesFall(Snapshot s) {
        if (s.self.gliding || s.self.vel.y() >= 0 || s.self.fallDistance <= Ballistics.SMASH_MIN_FALL) return false;
        Snapshot.EnemyView e = pick(s);
        if (e == null || !e.crosshair || e.allyInCrosshair || e.blocking || !lastChance(s, e)) return false;
        if (Double.isNaN(s.mace.height(s.self.pos.y()))) return false;
        double saved = io.github.noncontextual.playerecho.brain.skill.flight.Recovery.expectedDamage(s);
        return saved > io.github.noncontextual.playerecho.brain.skill.style.NeedValue.rate(s);
    }

    /** 不出锤直接落地会摔死：按现在的摔落距离 + 离地高度与保护点数算（地面不知道就当不致命） */
    static boolean lethalLanding(Snapshot s) {
        double h = s.mace.height(s.self.pos.y());
        if (Double.isNaN(h)) return false;
        double dmg = Ballistics.protectedFallDamage(s.self.fallDistance + Math.max(0, h), s.mace.protection);
        return dmg >= s.self.hp + s.self.absorption;
    }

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
        return (spear ? (s.mace.spearReach > 0 ? s.mace.spearReach : SPEAR_MAX) : PLAIN_REACH) - 0.1;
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
            out.submit(Intent.of(r).put(Channel.HOTBAR, new HotbarSlot(chest)).put(Channel.MOUSE_R, Button.CLICK)
                    .put(Channel.LOOK, MaceKit.trackPoint(s, ct.point(), 0.3)));
            swapClick = s.tick;
            block = Block.GLIDING;
            return true;
        }
        // 上升段不抢视角（风爆弹起、起跳）：那时的预瞄归空战控制器，这里只管开始往下掉之后
        // 穿着鞘翅（马上要展开滑翔）：按自由下落推的接触点不对，视角归鞘翅控制器
        if (me.vel.y() >= 0.1 || s.mace.wearingElytra || pick(s) != null) return false;
        MaceKit.Contact ct = MaceKit.contact(s, 1, MaceKit.CONTACT_LOOK_AHEAD, reach, prefer.applyAsInt(s));
        if (ct != null) out.submit(Intent.of(r).put(Channel.LOOK, MaceKit.trackBody(s, ct.point())));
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
        return MaceKit.trackBody(s, e.nearestPoint(next, 1).sub(v));
    }

    /** 按惯性落到摔落过 need 的那一 tick，还在 e 的触及里、没落地 */
    static boolean reachAt(Snapshot s, Snapshot.EnemyView e, double need) {
        Vec3 p = s.self.pos, v = s.self.vel;
        double fall = s.self.fallDistance;
        for (int k = 1; k <= 20; k++) {
            if (v.y() < 0) fall -= v.y();
            p = p.add(v);
            v = new Vec3(v.x() * 0.91, Ballistics.nextFallVy(v.y()), v.z() * 0.91);
            double h = s.mace.height(p.y());
            if (!Double.isNaN(h) && h <= 0) return false;
            if (fall <= need) continue;
            Vec3 eye = p.add(new Vec3(0, Ballistics.EYE, 0)), at = MaceKit.ahead(s, e, MaceKit.horizon(s, k));
            return boxDistSq(eye, at, e) <= 9;
        }
        return false;
    }

    /** 下一 tick 就落地（按现在的竖直速度，看得见的脚下地面） */
    static boolean landing(Snapshot s) {
        double land = s.mace.height(s.self.pos.y() + s.self.vel.y());
        return !Double.isNaN(land) && land <= 0.05;
    }

    /** 按现在的速度再走一 tick，眼睛到它的碰撞箱就超过 3 格，或者下一 tick 就落地（这是最后一个够得着的 tick） */
    static boolean lastChance(Snapshot s, Snapshot.EnemyView e) {
        if (landing(s)) return true;
        Vec3 eye = s.self.eye.add(s.self.vel);
        Vec3 at = MaceKit.ahead(s, e, MaceKit.horizon(s, 1));
        return boxDistSq(eye, at, e) > 9 || boxDistSq(eye, e.pos.add(e.lead()), e) > 9;
    }
}
