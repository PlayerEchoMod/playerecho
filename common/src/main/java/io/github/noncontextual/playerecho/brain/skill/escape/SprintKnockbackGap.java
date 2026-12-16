package io.github.noncontextual.playerecho.brain.skill.escape;

import io.github.noncontextual.playerecho.brain.core.Angles;

import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.control.nav.BlockGrid;
import io.github.noncontextual.playerecho.brain.control.nav.RetreatDir;
import io.github.noncontextual.playerecho.brain.core.Aim;
import io.github.noncontextual.playerecho.brain.core.AtomResult;
import io.github.noncontextual.playerecho.brain.core.AttackAtom;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.Button;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.HotbarSlot;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Move;
import io.github.noncontextual.playerecho.brain.core.Range;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.data.NullTuning;
import io.github.noncontextual.playerecho.brain.skill.Interruptibility;
import io.github.noncontextual.playerecho.brain.skill.Proficiency;
import io.github.noncontextual.playerecho.brain.core.Purpose;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;
import io.github.noncontextual.playerecho.brain.skill.melee.MeleeSkill;

import java.util.Locale;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * 疾跑击退 + 跑跳拉开（brain_v3_target §9，作者 11-05「疾跑击退攻击敌人然后立刻跑跳拉开」）：不耗道具的拉开做法，服务避险与回血的「拉开再吃」。
 * 原子组合：疾跑接近 → 疾跑攻击（附加击退）→ 立即转身 → 疾跑跳连跳 knock.jumps 次 → 距离达标交回需要层。
 * <ul>
 * <li>可行（只看手段）：敌人在触及内或 APPROACH 格内看得见、饥饿 &gt; 6 能疾跑、身上有近战武器（剑 / 斧 / 锤，背包主区的由统一前奏取上来）、在地上。
 *   接近途中武器只在背包主区（R6-9）照样等它取上来，不算失败。</li>
 * <li>转身用 knock.turnTicks tick 转完（档 3 的值；每低一档 × 1.5），落地后等 (3 − 档) × knock.lateStep tick 再起跳；两项是每兵数值习惯
 *   （threshold.groups.knock，LogNormal 倍数）。</li>
 * <li>出手以 AttackAtom 的真实结果为准（11-05 夜 D5）：打中目标（DONE）才转身；打空 / 没执行回接近阶段重打（接近时限从重进接近算），
 *   第二下也没打中算失败。原先回报里左键执行过就转身，打空也转（AC-M5A-1 击退 0.10 格）。</li>
 * <li>接近（R3-11）：触及内冷却没到 READY 时不按前进，离对手水平不到 BACK 格就后退，BACK 格到触及之间原地等；冷却好了、准星对上了才疾跑冲进去打。
 *   原先在触及内按着前进 + 疾跑等冷却，冲过对手，冷却好时人已贴在对手身侧、准星不在它身上，第一下打空（v3c 三次运行击退值都是 0.105 = 挤压量）。
 *   出手用 AttackAtom.Basis.SEEN，准星由本技能判（{@link #aimed}，AttackAtom 的约定）；视角跟着对手的角半径瞄（Aim.track），漂出去 AimModel 会修。
 *   R4-1：触及内已在疾跑、冷却满时准星没对上不松前进，按住等准星对上带疾跑出手（int3t：准星偏 1 tick 松了前进 → 疾跑掉 → 兜底放行了不疾跑的一下）。</li>
 * <li>跑的方向（pvp_092b E4b，作者 11-11「逃跑后吃金苹果会撞墙吗，尽量走活路」；red_ledger §7 设计者 11-12 选 A + C）：有网格时打中那一刻按公用选方向 RetreatDir
 *   （活路打分）选一个<b>世界方向</b>，转身与跑跳都朝它，不再按「实时背离方向 + 偏角」每 tick 重算（绕过对手时背离方向跟着转、拐进墙）。
 *   这一方向前方畅通 &lt; REPICK 格、或下一跳的落点（JUMP_LAND 格内）落崖 / 危险格时按当下的背离方向重选，新方向畅通更远（或落点安全）才换。
 *   兜底（C）：按着前进连着 BLOCKED tick 水平位移都 &lt; BLOCK_MOVE 格（撞墙）→ 去掉撞上的方向 ±BAN_DEG° 重选、接着跑；重选过 RESCORES 次还撞、或去掉后全堵 →
 *   放弃这一招（拉开够了算成功，否则失败），交回交战 / 后撤。落点不安全不起跳（这一跳不计数）。没有网格 = 直接背离（改前），撞墙直接放弃。</li>
 * <li>成功：离敌人水平 ≥ knock.away 格，或敌人看不见了；跳完 knock.jumps 次时比开始多拉开 ≥ knock.gain 格也算。失败：接近超时、整段超过 knock.patience、
 *   连着两下没打中、跳完没拉开。</li>
 * </ul>
 * 兜底层 1：有道具的拉开做法可行时不进抽签（道具用光或没带时才用，§9 表「适合」一栏）。不抽随机数
 */
public final class SprintKnockbackGap extends GapTechnique {
    enum Phase { APPROACH, HIT, TURN, RUN }

    /** 接近阶段的最远距离（格）：比触及多一步 */
    static final double APPROACH = 4;
    /** 疾跑要的饥饿值（原版 > 6） */
    static final int SPRINT_FOOD = 6;
    /** 出手的冷却线（原版攻击冷却读数）：满冷却才有击退 */
    static final float READY = 0.9f;
    /** 触及内等冷却时离对手的最近水平距离（格）：更近就后退，冷却好了从这里疾跑冲一两 tick 出手（R3-11，AI 助手设计 2.5–3 格） */
    static final double BACK = 2.5;
    /** 诊断（R3-11）：接近 / 出手阶段每 tick、换阶段与结束时交出一行 [knock]（阶段、水平距离、朝向偏差、准星、冷却、疾跑、命中结果），宿主 debug 时装上；HitGap 也用 */
    public static volatile Consumer<String> debug;
    /** 承诺锁缺省（defaults.json commit.knock） */
    static final double COMMIT = 0.5;
    private static final Range RANGE = new Range(0, APPROACH);
    /** 跑的方向前方畅通少于这么多格就重选（同 RetreatDir.POCKET）；疾跑跳一跳落点查多远（格，疾跑跳约 0.3 格 / tick × 12 tick） */
    static final double REPICK = 3, JUMP_LAND = 3;
    /** 撞墙兜底（C）：连着 BLOCKED tick 每 tick 水平位移 &lt; BLOCK_MOVE 格算撞上（疾跑每 tick 约 0.28 格，起步第一 tick 约 0.1）；
     *  重选时去掉撞上方向 ±BAN_DEG°；最多重选 RESCORES 次 */
    static final int BLOCKED = 6, RESCORES = 2;
    static final double BLOCK_MOVE = 0.05, BAN_DEG = 45;

    /** 本 tick 的只读网格（宿主给；null = 不看地形，直接背离） */
    private final Supplier<BlockGrid> grid;
    /** 跑的世界方向（偏航，度）：打中时选、需要时重选；没有网格时不用（实时背离） */
    private double runYaw;
    /** 打中时有网格：跑世界方向 runYaw（否则实时背离，改前） */
    private boolean world;
    /** 撞墙兜底：撞上去的方向（偏航），重选时排除；连着撞的 tick 数；上一 tick 的水平位置 */
    private final java.util.List<Double> banned = new java.util.ArrayList<>();
    private int blocked;
    private double lastX = Double.NaN, lastZ;

    private final AttackAtom hit = new AttackAtom(null);
    private Phase phase = Phase.APPROACH;
    private long started, phaseAt, landedAt;
    private int targetId = -1, jumps, jumpsDone, turnTicks, late, misses;
    private double away, gain, startDist, fromYaw;
    private boolean wasOnGround, sprintSeen;
    /** 本 tick 接近阶段的脚下动作（诊断行）*/
    private String act = "-";

    public SprintKnockbackGap() {
        this(null);
    }

    public SprintKnockbackGap(Supplier<BlockGrid> grid) {
        super(KNOCK_EXPOSURE, null);
        this.grid = grid;
    }

    @Override
    public String id() {
        return "gap:sprintKnockback";
    }

    @Override
    public Set<Purpose> purposes() {
        return Set.of(Purpose.ESCAPE);
    }

    /** 近战武器的快捷栏格（手上那件优先）；没有为 −1（HitGap 也读）*/
    public static int weapon(Snapshot s) {
        int sel = s.inv.selected;
        int sword = s.inv.slotOf(ItemIds.SWORD), axe = s.inv.slotOf(ItemIds.AXE), mace = s.mace.mace;
        if (sel >= 0 && (sel == sword || sel == axe || sel == mace)) return sel;
        return sword >= 0 ? sword : axe >= 0 ? axe : mace;
    }

    /** 要击退的那个敌人：目标层的目标在接近距离内看得见就是它，否则最近的看得见的敌人 */
    static Snapshot.EnemyView foe(Snapshot s) {
        Snapshot.EnemyView t = s.target();
        if (t != null && t.visible && (t.inReach || t.dist <= APPROACH)) return t;
        Snapshot.EnemyView best = null;
        for (Snapshot.EnemyView e : s.targets) if (e.visible && (e.inReach || e.dist <= APPROACH) && (best == null || e.dist < best.dist)) best = e;
        return best;
    }

    @Override
    protected boolean means(SkillContext c) {
        Snapshot s = c.snap;
        Snapshot.SelfView me = s.self;
        if (!me.onGround || me.inWater || me.climbing || me.vehicle || me.gliding) return false;
        if (me.food <= SPRINT_FOOD || !me.canSprint) return false;
        // 对手脚在网里：击退被网吃掉（velocity 每次 move 清零，design/web_play.md §1.1），疾跑击退拉不开
        Snapshot.EnemyView f = foe(s);
        return (weapon(s) >= 0 || packWeapon(s) != null) && f != null && !f.webFeet;
    }

    /** 快捷栏没有近战武器时背包主区里的那把（剑优先，再斧、锤；hotbar_v2 §1 可行看整个背包）；有或都没有为 null */
    static String packWeapon(Snapshot s) {
        return weapon(s) >= 0 ? null : io.github.noncontextual.playerecho.brain.control.Fetch.need(s, ItemIds.SWORD, ItemIds.AXE, ItemIds.MACE);
    }

    /** 招式物品（hotbar_v2 §2）：快捷栏没武器、背包主区有 → 先取上来再疾跑那一下 */
    @Override
    public String moveItem(SkillContext c) {
        return packWeapon(c.snap);
    }

    @Override
    public double preference(HabitView h) {
        return h == null ? 1 : h.required("knock.pref");
    }

    @Override
    public int tier(HabitView h) {
        return h == null ? 3 : Proficiency.optionTier(h, id());
    }

    @Override
    public double suitability(SkillContext c) {
        return 1;
    }

    @Override
    public Range effectiveRange(SkillContext c) {
        return RANGE;
    }

    @Override
    public boolean countsForNear() {
        return false;
    }

    @Override
    public Interruptibility interruptibility(SkillRun r) {
        return Interruptibility.ANY;
    }

    /** 打出那一下之后（转身、跑跳）是承诺：中途被换掉就白挨了近身那一下（commit.knock） */
    @Override
    public double commitment(SkillContext c) {
        if (!running() || phase == Phase.APPROACH) return 0;
        return Math.max(0, c.habit == null ? COMMIT : c.habit.num("commit.knock", COMMIT));
    }

    @Override
    public SkillRun start(SkillContext c) {
        Snapshot s = c.snap;
        HabitView h = c.habit;
        int t = tier(h);
        started = phaseAt = landedAt = s.tick;
        phase = Phase.APPROACH;
        jumpsDone = misses = blocked = 0;
        banned.clear();
        lastX = Double.NaN;
        sprintSeen = false;
        wasOnGround = s.self.onGround;
        Snapshot.EnemyView foe = foe(s);
        targetId = foe == null ? -1 : foe.id;
        startDist = foe == null ? 0 : horizontal(s, foe);
        turnTicks = (int) Math.max(1, Math.round(num(h, "knock.turnTicks", 2) * (1 + (3 - Math.max(1, t)) * 0.5)));
        late = (int) Math.max(0, Math.round((3 - Math.max(1, t)) * num(h, "knock.lateStep", 1)));
        jumps = (int) Math.max(1, Math.round(num(h, "knock.jumps", 4)));
        away = num(h, "knock.away", 8);
        gain = num(h, "knock.gain", 5);
        return new SkillRun(this, Purpose.ESCAPE, Band.ESCAPE, c.regOrder, s.tick, s.situation);
    }

    private static double num(HabitView h, String key, double fallback) {
        return h == null ? fallback : h.num(key, fallback);
    }

    static double horizontal(Snapshot s, Snapshot.EnemyView e) {
        return Math.hypot(e.pos.x() - s.self.pos.x(), e.pos.z() - s.self.pos.z());
    }

    private Snapshot.EnemyView tracked(Snapshot s) {
        for (Snapshot.EnemyView e : s.targets) if (e.id == targetId) return e;
        Snapshot.EnemyView t = s.target();
        return t != null && t.id == targetId ? t : null;
    }

    /** 准星算不算对上（AttackAtom.Basis.SEEN 由技能判准星）：服务端准星在它身上；否则兵看到的朝向偏差不超过它碰撞箱的角半径
     *  （MeleeSkill.aimed 的口径，瞄准点取眼睛、不等耐心、不抽随机数）；准星下是自己人不出手。HitGap 也用 */
    public static boolean aimed(Snapshot s, Snapshot.EnemyView t) {
        if (t.crosshair) return true;
        if (!t.inReach || t.allyInCrosshair) return false;
        return facingError(s, t) <= MeleeSkill.tolerance(s.self, t);
    }

    /** 当前朝向与看向对手眼睛的朝向之差（度）：yaw 取最短差，与 pitch 合成 */
    public static double facingError(Snapshot s, Snapshot.EnemyView t) {
        Vec3 d = t.eye.sub(s.self.eye);
        return Math.hypot(Angles.wrap(Ballistics.yawTo(d.x(), d.z()) - s.self.yaw), Ballistics.pitchTo(d.x(), d.y(), d.z()) - s.self.pitch);
    }

    /** 出手前后看着对手：按它碰撞箱的角半径跟（AimModel 漂出去会修；tolDeg = 0 时不修，准星可能一直漂在人身外） */
    public static Aim look(Snapshot s, Snapshot.EnemyView t) {
        return Aim.track(t.eye, MeleeSkill.tolerance(s.self, t));
    }

    @Override
    public Status tick(SkillRun r, SkillContext c, IntentSink out) {
        Phase before = phase;
        act = "-";
        Status st = step(r, c, out);
        var d = debug;
        if (d != null && (before != Phase.TURN || phase != before || st != Status.RUNNING)) {
            String ph = before.name().toLowerCase(Locale.ROOT) + (phase != before ? "->" + phase.name().toLowerCase(Locale.ROOT) : "");
            d.accept(line(id(), c.snap, tracked(c.snap), ph, act, hit.result(), misses, st));
        }
        return st;
    }

    /** [knock] 诊断行（本类与 HitGap 共用）：t = null 时距离、偏差记 −1 */
    public static String line(String who, Snapshot s, Snapshot.EnemyView t, String phase, String act, AtomResult res, int misses, Status st) {
        return String.format(Locale.ROOT, "%s t%d phase=%s d=%.2f err=%.1f crosshair=%s inReach=%s progress=%.2f sprinting=%s act=%s hit=%s misses=%d status=%s",
                who, s.tick, phase, t == null ? -1 : horizontal(s, t), t == null ? -1 : facingError(s, t), t != null && t.crosshair, t != null && t.inReach,
                s.self.attackProgress, s.self.sprinting, act, res == null ? "-" : res.kind() + (res.reason().isEmpty() ? "" : "(" + res.reason() + ")"), misses, st);
    }

    private Status step(SkillRun r, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        long now = s.tick;
        hit.observe(s);
        Snapshot.EnemyView t = tracked(s);
        if (t == null || !(phase == Phase.APPROACH ? t.visible : t.located())) return phase == Phase.APPROACH ? Status.FAILURE : Status.SUCCESS;
        double d = horizontal(s, t);
        if (now - started > num(c.habit, "knock.patience", 60)) return d >= startDist + gain ? Status.SUCCESS : Status.FAILURE;
        switch (phase) {
            case APPROACH -> {
                if (now - phaseAt > num(c.habit, "knock.approachTicks", 20)) return Status.FAILURE;
                int slot = weapon(s);
                // 快捷栏没武器、背包主区有（R6-9：整理把剑先挪进背包那一步、或取物撞上别的背包事务在退避）：等统一前奏取上来（moveItem，
                // 作者「要用时当场拿 1 tick」），接近时限照算；身上哪儿都没有才失败
                if (slot < 0) return packWeapon(s) != null ? Status.RUNNING : Status.FAILURE;
                sprintSeen |= s.self.sprinting;
                out.submit(Intent.of(r).put(Channel.LOOK, look(s, t)));
                boolean ready = s.self.attackProgress >= READY, aimed = aimed(s, t);
                // 触及内、冷却没好或准星没对上：不按前进（太近就后退到 BACK 格外），等好了再疾跑冲进去；触及外冷却没好：走近不疾跑；
                // 冷却好了（触及外，或触及内准星对上了）：按前进 + 疾跑，下一 tick 疾跑起来就出手。
                // 触及内已在疾跑、冷却满时准星没对上也按住前进等准星（R4-1）：松了前进疾跑就掉，随后只能靠"疾跑被挡"的兜底不带疾跑出手
                Move m;
                if (t.inReach && !(ready && (aimed || s.self.sprinting))) m = d < BACK ? new Move(-1, 0) : Move.NONE;
                else m = new Move(1, 0);
                boolean sprint = m.forward() > 0 && ready;
                act = m.forward() < 0 ? "back" : m.forward() == 0 ? "hold" : sprint ? "in" : "walk";
                Intent move = Intent.of(r).put(Channel.MOVE_PLANAR, m).put(Channel.SPRINT, sprint).put(Channel.JUMP, false);
                if (s.inv.selected != slot) move.put(Channel.HOTBAR, new HotbarSlot(slot));
                out.submit(move);
                // 疾跑着、满冷却、准星对上才出手（击退靠疾跑那一下）；疾跑一直起不来（被挡）时等到接近时限的一半也出手
                boolean sprinting = s.self.sprinting || sprintSeen && now - phaseAt >= num(c.habit, "knock.approachTicks", 20) / 2;
                if (s.inv.selected == slot && t.inReach && sprinting && ready && aimed && !s.self.usingItem) {
                    Intent click = hit.click(s, r, t, Button.CLICK, AttackAtom.Basis.SEEN);
                    if (click != null) {
                        out.submit(click);
                        act = "click";
                        enter(Phase.HIT, now);
                    }
                }
            }
            case HIT -> {
                out.submit(Intent.of(r).put(Channel.LOOK, look(s, t)).put(Channel.MOVE_PLANAR, new Move(0, 0)).put(Channel.SPRINT, false));
                // 打中（原子确认左键落在这个敌人身上）才转身；左键执行了没落在它身上 = 打空，回接近重打（D5）
                if (hit.result() != null && hit.result().done()) {
                    fromYaw = s.self.yaw;
                    BlockGrid g = grid == null ? null : grid.get();
                    Double y = g == null ? null : pick(g, s, t);
                    world = g != null;
                    runYaw = y == null ? awayYaw(s, t) : y;
                    enter(Phase.TURN, now);
                } else if (hit.result() != null || now - phaseAt > AttackAtom.PATIENCE + 1) {
                    if (++misses >= 2) return Status.FAILURE;
                    enter(Phase.APPROACH, now);
                }
            }
            case TURN -> {
                double to = world ? runYaw : awayYaw(s, t);
                double k = Math.min(1, (now - phaseAt + 1) / (double) turnTicks);
                double yaw = fromYaw + Angles.wrap(to - fromYaw) * k;
                out.submit(Intent.of(r).put(Channel.LOOK, Aim.steady(s.self.eye.add(Ballistics.direction(yaw, 0).scale(8)))));
                // 转过一半起按前进疾跑，免得原地多挨一下
                out.submit(Intent.of(r).put(Channel.MOVE_PLANAR, k >= 0.5 ? new Move(1, 0) : new Move(0, 0)).put(Channel.SPRINT, k >= 0.5));
                if (k >= 1) {
                    landedAt = now - late;
                    enter(Phase.RUN, now);
                }
            }
            case RUN -> {
                if (d >= away) return Status.SUCCESS;
                boolean ground = s.self.onGround;
                if (ground && !wasOnGround) landedAt = now;
                wasOnGround = ground;
                if (jumpsDone >= jumps && ground && now - landedAt >= 1) return d >= startDist + gain ? Status.SUCCESS : Status.FAILURE;
                boolean jump = ground && jumpsDone < jumps && now - landedAt >= late;
                BlockGrid g = grid == null ? null : grid.get();
                // 撞墙兜底（C）：按着前进连着 BLOCKED tick 没走动
                double x = s.self.pos.x(), z = s.self.pos.z();
                blocked = !Double.isNaN(lastX) && Math.hypot(x - lastX, z - lastZ) < BLOCK_MOVE ? blocked + 1 : 0;
                lastX = x;
                lastZ = z;
                if (blocked >= BLOCKED) {
                    blocked = 0;
                    banned.add(g == null ? awayYaw(s, t) : runYaw);
                    Double y = g == null || banned.size() > RESCORES ? null : pick(g, s, t);
                    if (y == null) {
                        act = "blocked-abort";
                        return d >= startDist + gain ? Status.SUCCESS : Status.FAILURE;
                    }
                    act = "blocked-rescore";
                    runYaw = y;
                } else if (g != null && (open(g, s, runYaw) < REPICK || jump && !landing(g, s, runYaw))) {
                    Double y = pick(g, s, t);
                    if (y != null && (open(g, s, y) > open(g, s, runYaw) + 1e-9 || !landing(g, s, runYaw) && landing(g, s, y))) {
                        runYaw = y;
                        act = "repick";
                    }
                }
                double yaw = g == null ? awayYaw(s, t) : runYaw;
                if (act.equals("-")) act = String.format(Locale.ROOT, "yaw=%.0f open=%.1f blocked=%d", yaw, g == null ? -1 : open(g, s, yaw), blocked);
                jump &= g == null || landing(g, s, yaw);
                if (jump) jumpsDone++;
                out.submit(Intent.of(r).put(Channel.LOOK, Aim.steady(s.self.eye.add(Ballistics.direction(yaw, 0).scale(8)))));
                out.submit(Intent.of(r).put(Channel.MOVE_PLANAR, new Move(1, 0)).put(Channel.SPRINT, true).put(Channel.JUMP, jump));
            }
        }
        return Status.RUNNING;
    }

    private void enter(Phase p, long now) {
        phase = p;
        phaseAt = now;
    }

    /** 公用选方向（活路打分，以当下的背离方向为中心）选出的世界偏航，排除撞过的方向 ±BAN_DEG°；全堵为 null（打中时 = 直接背离，撞墙重选时 = 放弃） */
    private Double pick(BlockGrid g, Snapshot s, Snapshot.EnemyView t) {
        var nav = NullTuning.get().nav;
        RetreatDir.Dir d = RetreatDir.pick(g, s.self.pos.x(), s.self.pos.y(), s.self.pos.z(), s.self.pos.x() - t.pos.x(), s.self.pos.z() - t.pos.z(),
                nav.maxFall(), nav.maxFallWater(), c -> {
                    double y = Ballistics.yawTo(c.x(), c.z());
                    for (double b : banned) if (Math.abs(Angles.wrap(y - b)) < BAN_DEG) return false;
                    return true;
                });
        return d == null ? null : Ballistics.yawTo(d.x(), d.z());
    }

    /** 朝 yaw 前方畅通几格 */
    private static double open(BlockGrid g, Snapshot s, double yaw) {
        var nav = NullTuning.get().nav;
        Vec3 u = Ballistics.direction(yaw, 0);
        return RetreatDir.freeRun(g, s.self.pos.x(), s.self.pos.y(), s.self.pos.z(), u.x(), u.z(), nav.maxFall(), nav.maxFallWater());
    }

    /** 朝 yaw 一跳的落点安全 */
    private static boolean landing(BlockGrid g, Snapshot s, double yaw) {
        var nav = NullTuning.get().nav;
        Vec3 u = Ballistics.direction(yaw, 0);
        return RetreatDir.landing(g, s.self.pos.x(), s.self.pos.y(), s.self.pos.z(), u.x(), u.z(), JUMP_LAND, nav.maxFall(), nav.maxFallWater());
    }

    /** 背离敌人的偏航 */
    static double awayYaw(Snapshot s, Snapshot.EnemyView t) {
        return Ballistics.yawTo(s.self.pos.x() - t.pos.x(), s.self.pos.z() - t.pos.z());
    }

    /** 当前阶段（GameTest、日志） */
    public String phase() {
        return running() ? phase.name().toLowerCase(java.util.Locale.ROOT) : "-";
    }
}
