package io.github.noncontextual.playerecho.brain.skill.escape;

import io.github.noncontextual.playerecho.brain.core.Angles;

import io.github.noncontextual.playerecho.brain.control.nav.BlockGrid;
import io.github.noncontextual.playerecho.brain.control.nav.RetreatDir;
import io.github.noncontextual.playerecho.brain.core.Aim;
import io.github.noncontextual.playerecho.brain.core.AtomResult;
import io.github.noncontextual.playerecho.brain.core.ItemAttack;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.skill.melee.OpeningHit;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Move;
import io.github.noncontextual.playerecho.brain.core.Need;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.data.NullTuning;
import io.github.noncontextual.playerecho.brain.skill.Proficiency;
import io.github.noncontextual.playerecho.brain.core.Purpose;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;
import io.github.noncontextual.playerecho.brain.skill.melee.AimTrack;

import java.util.Locale;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * 疾跑击退 + 跑跳拉开（brain_v3_target §9，作者 11-05「疾跑击退攻击敌人然后立刻跑跳拉开」）：不耗道具的拉开做法，服务避险与回血的「拉开再吃」。
 * <ul>
 * <li>转身用 knock.turnTicks tick 转完（档 3 的值；每低一档 × 1.5），落地后等 (3 − 档) × knock.lateStep tick 再起跳；两项是每兵数值习惯
 *   （threshold.groups.knock，LogNormal 倍数）。</li>
 * <li>跑的方向（pvp_092b E4b，作者 11-11「逃跑后吃金苹果会撞墙吗，尽量走活路」；red_ledger §7 设计者 11-12 选 A + C）：有网格时打中那一刻按公用选方向 RetreatDir
 *   （活路打分）选一个<b>世界方向</b>，转身与跑跳都朝它，不再按「实时背离方向 + 偏角」每 tick 重算（绕过对手时背离方向跟着转、拐进墙）。
 *   这一方向前方畅通 &lt; REPICK 格、或下一跳的落点（JUMP_LAND 格内）落崖 / 危险格时按当下的背离方向重选，新方向畅通更远（或落点安全）才换。
 *   兜底（C）：按着前进连着 BLOCKED tick 水平位移都 &lt; BLOCK_MOVE 格（撞墙）→ 去掉撞上的方向 ±BAN_DEG° 重选、接着跑；重选过 RESCORES 次还撞、或去掉后全堵 →
 *   放弃这一招（拉开够了算成功，否则失败），交回交战 / 后撤。落点不安全不起跳（这一跳不计数）。没有网格 = 直接背离（改前），撞墙直接放弃。</li>
 * <li>成功：离敌人水平 ≥ knock.away 格，或敌人看不见了；跳完 knock.jumps 次时比开始多拉开 ≥ knock.gain 格也算。失败：接近超时、整段超过 knock.patience、
 *   连着两下没打中、跳完没拉开。</li>
 * </ul>
 */
public final class SprintKnockbackGap extends GapTechnique {
    enum Phase { APPROACH, HIT, TURN, RUN }

    /** 接近阶段的最远距离（格）：比触及多一步 */
    static final double APPROACH = 4;
    /** 疾跑要的饥饿值（原版 > 6） */
    static final int SPRINT_FOOD = 6;
    /** 触及内等冷却时离对手的最近水平距离（格）：更近就后退，冷却好了从这里疾跑冲一两 tick 出手（R3-11，AI 助手设计 2.5–3 格） */
    static final double BACK = 2.5;
    /** 准星没对上时贴到这么近（格）就停下前进 */
    static final double TOUCH = 1.5;
    /** 诊断（R3-11）：接近 / 出手阶段每 tick、换阶段与结束时交出一行 [knock]（阶段、水平距离、朝向偏差、准星、冷却、疾跑、命中结果），宿主 debug 时装上；HitGap 也用 */
    public static volatile Consumer<String> debug;
    /** 承诺锁缺省（defaults.json commit.knock） */
    static final double COMMIT = 0.5;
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

    private final OpeningHit hit = new OpeningHit();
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

    /** 要击退的那个敌人：目标层的目标在接近距离内看得见就是它，否则最近的看得见的敌人 */
    static Snapshot.EnemyView foe(Snapshot s) {
        Snapshot.EnemyView t = s.target();
        if (t != null && t.visible && (t.dist <= APPROACH || OpeningHit.inRange(s, t))) return t;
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
        return f != null && !f.webFeet && (hit.choose(c, f, true, approachTicks(c)) || OpeningHit.fetch(c) != null);
    }

    @Override protected double assess(SkillContext c, Need need) {
        var opening = !running() || phase == Phase.APPROACH ? hit : null;
        return strike(c, need, opening, running() ? tracked(c.snap) : foe(c.snap), true, approachTicks(c));
    }

    private static int approachTicks(SkillContext c) {
        return (int) num(c.habit, "knock.approachTicks", 20);
    }

    /** 招式物品（hotbar_v2 §2）：快捷栏没武器、背包主区有 → 先取上来再疾跑那一下 */
    @Override
    public String moveItem(SkillContext c) {
        return OpeningHit.fetch(c);
    }

    @Override
    public double preference(HabitView h) {
        return h == null ? 1 : h.required("knock.pref");
    }

    @Override
    public int tier(HabitView h) {
        return h == null ? 3 : Proficiency.optionTier(h, id());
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

    /** 当前朝向与看向对手眼睛的朝向之差（度）：yaw 取最短差，与 pitch 合成 */
    public static double facingError(Snapshot s, Snapshot.EnemyView t) {
        Vec3 d = t.eye.sub(s.self.eye);
        return Math.hypot(Angles.wrap(Ballistics.yawTo(d.x(), d.z()) - s.self.yaw), Ballistics.pitchTo(d.x(), d.y(), d.z()) - s.self.pitch);
    }

    /** 出手前后看着对手：与正常近战同一份瞄准（外推它和自己的移动，按碰撞箱跟；LOWHP1223） */
    public static Aim look(SkillContext c, Snapshot.EnemyView t) {
        double lead = NullTuning.get().aimLeadTicks;
        return AimTrack.track(c, t, AimTrack.predictedPoint(c, t, lead), lead);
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
                int left = approachTicks(c) - (int) (now - phaseAt);
                if (left < 0) return Status.FAILURE;
                if (!hit.choose(c, t, true, left)) return OpeningHit.fetch(c) != null ? Status.RUNNING : Status.FAILURE;
                int slot = hit.slot();
                sprintSeen |= s.self.sprinting;
                out.submit(Intent.of(r).put(Channel.LOOK, look(c, t)));
                boolean ready = hit.ready(), aimed = hit.aimed(c, t);
                // 触及内、冷却没好或准星没对上：不按前进（太近就后退到 BACK 格外），等好了再疾跑冲进去；触及外冷却没好：走近不疾跑；
                // 冷却好了（触及外，或触及内准星对上了）：按前进 + 疾跑，下一 tick 疾跑起来就出手。
                // 触及内已在疾跑、冷却满时准星没对上也按住前进等准星（R4-1），贴到 TOUCH 格内就不再往里冲（贴脸时它一横移准星就甩开；LOWHP1223）：松了前进疾跑就掉，随后只能靠"疾跑被挡"的兜底不带疾跑出手
                Move m;
                if (hit.reaches() && (!hit.needsSprint() || !(ready && (aimed || s.self.sprinting && d >= TOUCH)))) m = d < BACK ? new Move(-1, 0) : Move.NONE;
                else m = new Move(1, 0);
                boolean sprint = m.forward() > 0 && ready;
                act = m.forward() < 0 ? "back" : m.forward() == 0 ? "hold" : sprint ? "in" : "walk";
                Intent move = Intent.of(r).put(Channel.MOVE_PLANAR, m).put(Channel.SPRINT, sprint).put(Channel.JUMP, false);
                if (s.inv.selected != slot) move.select(slot);
                out.submit(move);
                // 疾跑着、满冷却、准星对上才出手（击退靠疾跑那一下）；疾跑一直起不来（被挡）时等到接近时限的一半也出手
                boolean sprinting = s.self.sprinting || sprintSeen && now - phaseAt >= approachTicks(c) / 2;
                if (aimed && (sprinting || !hit.needsSprint())) {
                    Intent click = hit.click(s, r, t);
                    if (click != null) {
                        out.submit(click);
                        act = "click";
                        enter(Phase.HIT, now);
                    }
                }
            }
            case HIT -> {
                out.submit(Intent.of(r).put(Channel.LOOK, look(c, t)).put(Channel.MOVE_PLANAR, new Move(0, 0)).put(Channel.SPRINT, false));
                if (hit.opened(t)) {
                    fromYaw = s.self.yaw;
                    BlockGrid g = grid == null ? null : grid.get();
                    Double y = g == null ? null : pick(g, s, t);
                    world = g != null;
                    runYaw = y == null ? awayYaw(s, t) : y;
                    enter(Phase.TURN, now);
                } else if (!hit.observing(now) || now - phaseAt > ItemAttack.PATIENCE + 1) {
                    if ((hit.result() == null || hit.result().kind() != AtomResult.Kind.PREMISE_LOST) && ++misses >= 2) return Status.FAILURE;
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
