package io.github.noncontextual.playerecho.brain.skill.reflex;

import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.Angles;

import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.control.nav.BlockGrid;
import io.github.noncontextual.playerecho.brain.control.nav.RetreatDir;
import io.github.noncontextual.playerecho.brain.core.Aim;
import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.Blast;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Move;
import io.github.noncontextual.playerecho.brain.core.Range;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.UseAtom;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.core.Dist;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.data.NullTuning;
import io.github.noncontextual.playerecho.brain.data.ProfParams;
import io.github.noncontextual.playerecho.brain.skill.Interruptibility;
import io.github.noncontextual.playerecho.brain.core.Purpose;
import io.github.noncontextual.playerecho.brain.skill.Skill;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;
import io.github.noncontextual.playerecho.brain.skill.TierLerp;
import io.github.noncontextual.playerecho.brain.skill.TierTable;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.IntUnaryOperator;
import java.util.function.Supplier;

/**
 * 防爆（design/blast_defence.md）：对看见的爆炸物估计爆点、剩余 tick、站在原地挨多少（§3），按好玩家的顺序选：不疼不理 → 来得及就跑出去（活路方向）
 * → 档 ≥ 2 找掩体 → 档 ≥ 2 在自己和爆炸物之间放一块方块挡住（作者 11-13，§4b）→ 有盾且来得及举满 5 tick 就转身举盾（副手，或快捷栏切主手）→ 都不行尽量拉开、最后一刻起跳（§4）。多个爆点（≥ 3）与本军轰炸区按并集跑、不举盾。
 * 本军轰炸区（§5）：在区里离开到 R + 1，区外不走进去。反射挂载（保命层 3），跑在 ESCAPE、举盾在 REFLEX；威胁结束不再申请，打法接着打原目标。
 * 档参数 skills/blastDefence.json（按 tier.blastDefence 插值），每兵习惯 blast.shieldPref（跑和盾都可行时举盾的概率）
 */
public final class BlastDefence implements Skill {
    public enum Choice { NONE, IGNORE, FREEZE, RUN, COVER, SHIELD, PARTIAL, STAY, WALL }

    /** 挡块用的方块（类别选择器：能搭的整块方块，SnapshotBuilder.itemClass） */
    /** 放一块：切格 + 右键约几 tick（不含转头）；放完离爆炸至少留几 tick */
    static final int WALL_TICKS = 2, WALL_SLACK = 1;
    /** 放了之后至少把伤害降到原来的这么多以下才值得放 */
    static final double WALL_WORTH = 0.7;
    /** 第二块（叠在第一块上）至少再多挡这么多的采样线才放 */
    static final double WALL_SECOND = 0.1;
    /** 剩余时间超过它的还不算威胁（凋灵生成 220 tick） */
    static final int HORIZON = 100;
    /** 威胁 ≥ 这么多个 = 轰炸：按并集跑，不举盾 */
    static final int BOMBARD = 3;
    /** 末影水晶旁有敌人时按「随时会炸」估的剩余 tick（AI 助手代定：敌人走到打它要几 tick） */
    static final int CRYSTAL_ETA = 6;
    /** 敌人离水晶多近算够得着打它（触及 3 + 走一步） */
    static final double CRYSTAL_REACH = 4.5;
    /** 飞行物从身边多近穿过算撞我 */
    static final double HIT_RADIUS = 1.2;
    /** 跑的路线最长量多远（RetreatDir 一次量 8 格，接力 3 次） */
    static final double RUN_MAX = 24;
    /** 举盾的弧余量（度）、档 3 等到最后一刻的余量（tick），同防锤 */
    static final double ARC_MARGIN = MaceDefence.ARC_MARGIN;
    static final int SHIELD_SLACK = MaceDefence.SHIELD_SLACK;
    /** 威胁没了多少 tick 算这一段结束 */
    static final int END_GRACE = 3;
    /** 跑的方向每几 tick 重选一次 */
    static final int REPICK = 5;
    /** 轰炸区外围不走进去的带宽（格） */
    static final double FENCE = 2;
    /**
     * 本军轰炸区第一辆落地前必须出去的圈 = 落点区（散布）+ ZONE_CLEAR 格（设计者 11-12 裁定，blast_defence.md §5）：「挨 1 HP 线」（散布 + 安全距离，12–14 格）
     * 在第一辆落地前跑不完，只作接着去的站位；跑能不能出得去、选不选全力跑（RUN，带疾跑跳）按这一圈判
     */
    public static final double ZONE_CLEAR = 4;
    private static final Range NONE_RANGE = new Range(0, 0);

    /** 测试 / 统计用 */
    public interface Listener {
        default void latched(long tick, int r, int threats) {}

        /** 一次决策：选了什么、站着不动预计挨多少、最近的剩余 tick、跑的预计伤害 */
        default void decided(long tick, Choice choice, double damageHere, int ticksLeft, double runDamage) {}

        /** 一段里第一次申请通道 */
        default void acted(long tick, Choice choice) {}

        default void ended(long tick) {}

        Listener NONE = new Listener() {};
    }

    private final Dist judge;
    private final IntUnaryOperator turnTicks;
    private final TierTable tiers;
    private final Supplier<BlockGrid> grid;
    private Listener listener;
    private final MainHandShield main = new MainHandShield();
    /** 挡块：放块的准星与可放性问宿主（没接 = 不会这一招）；执行器与放网共用 */
    private io.github.noncontextual.playerecho.brain.core.PlaceProbe place;
    private final io.github.noncontextual.playerecho.brain.skill.web.WebPlacer wall = new io.github.noncontextual.playerecho.brain.skill.web.WebPlacer().item(ItemIds.BLOCK);
    private int[] wallCell;
    private boolean wallSecond;
    private Vec3 wallCentre = Vec3.ZERO;
    /** 诊断（GameTest）：这名兵放下过几块挡块 */
    public int wallsPlaced;

    /** 在视野里最后一次看到各爆炸物的 tick（档内记忆） */
    private final TreeMap<Integer, Long> seen = new TreeMap<>();
    /** ATTN1211：离开视野后只知道最后看见那一帧（位置、爆心、引信从那一帧往后推），不跟着实体刷新 */
    private final TreeMap<Integer, Snapshot.BlastView.Explosive> lastSeen = new TreeMap<>();
    // 这一段
    private boolean active, decided;
    private long latchAt, decideAt, lastThreatAt, dirAt = Long.MIN_VALUE;
    private final TreeSet<Integer> known = new TreeSet<>();
    private double etaNoise, distNoise, dirX, dirZ, shieldYaw, stopDist;
    /** 跑的方向是按跳上一格之后量的（R1126 H5） */
    private boolean climb;
    private long freezeUntil;
    private Vec3 runFrom = Vec3.ZERO, coverAt;
    private Choice choice = Choice.NONE;
    private boolean firstAct, mainShield;
    /** 这一段里出现过轰炸（同时 ≥ BOMBARD 个够疼的爆点，或本军轰炸区）：之后剩下的爆点少了也不举盾（red_ledger §7 AC-BLAST-2 ③） */
    private boolean bombardSeen;
    private UseAtom raise;
    private long raiseTick = Long.MIN_VALUE / 2;
    /** 申请过通道的 tick 数（GameTest 读：远处的爆炸 = 0） */
    private int reactionTicks;
    /** ATTN1211 */
    private io.github.noncontextual.playerecho.brain.core.AttentionQueue attention;

    public BlastDefence(Dist judge, IntUnaryOperator turnTicks, TierTable tiers, Supplier<BlockGrid> grid, Listener listener) {
        this.judge = judge;
        this.turnTicks = turnTicks;
        this.tiers = tiers;
        this.grid = grid;
        this.listener = listener == null ? Listener.NONE : listener;
    }

    public BlastDefence place(io.github.noncontextual.playerecho.brain.core.PlaceProbe probe) {
        place = probe;
        return this;
    }

    @Override
    public String id() {
        return "blastDefence";
    }

    @Override
    public Set<Purpose> purposes() {
        return Set.of();
    }

    @Override
    public boolean ready(SkillContext c) {
        return true;
    }

    @Override
    public double suitability(SkillContext c) {
        return 1;
    }

    @Override
    public Range effectiveRange(SkillContext c) {
        return NONE_RANGE;
    }

    @Override
    public boolean countsForNear() {
        return false;
    }

    @Override
    public SkillRun start(SkillContext c) {
        return new SkillRun(this, null, Band.REFLEX, c.regOrder, c.snap.tick, null);
    }

    @Override
    public Interruptibility interruptibility(SkillRun r) {
        return Interruptibility.ANY;
    }

    /** 诊断（GameTest）：当前跑的方向 (x, z)；没有为 NaN */
    public double[] runDir() {
        return new double[]{dirX, dirZ};
    }

    public Choice choice() {
        return choice;
    }

    public boolean active() {
        return active;
    }

    public int reactionTicks() {
        return reactionTicks;
    }

    /** 诊断（GameTest）：这一段还在反应时间里（还没决策） */
    public boolean reacting(long now) {
        return active && now < decideAt;
    }

    /** 诊断（GameTest）：最近一次申请通道的 tick；开过几段 */
    public long lastSubmit = Long.MIN_VALUE / 2;
    public int latches;
    /** 诊断（GameTest）：最近一次决策后没申请的原因 */
    public String silentWhy = "-";
    /** 诊断（GameTest）：最近一次算的本兵轰炸区半径 */
    public double zoneR = Double.NaN;

    /** 本兵档参数（tier.blastDefence 插值；缺省档 2） */
    ProfParams params(HabitView h) {
        return TierLerp.at(tiers, TierLerp.x(h, "blastDefence", 2, 3));
    }

    /** 一个威胁的估计（§3）：来源位置（盾的角度）、爆心、本兵估的剩余 tick、威力、站在原地挨多少；zone = 本军轰炸区 */
    record Threat(int id, Blast.Kind kind, Vec3 source, Vec3 centre, int ticks, double power, double here, boolean zone, int stars) {}

    @Override
    public Status tick(SkillRun run, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        long now = s.tick;
        Snapshot.BlastView b = s.blast;
        boolean off = c.habit.num("blast.off", 0) >= 0.5;
        if (off || b.list.isEmpty() && !b.zone && !active) {
            if (active) end(now);
            main.tail(s, run, out, now);
            if (off) { seen.clear(); lastSeen.clear(); }
            return Status.RUNNING;
        }
        ProfParams p = params(c.habit);
        int memory = (int) p.need("memory");
        for (Snapshot.BlastView.Explosive e : b.list) if (e.inView) { seen.put(e.id, now); lastSeen.put(e.id, e); }
        seen.values().removeIf(t -> now - t > 400);
        lastSeen.keySet().retainAll(seen.keySet());
        boolean hold = s.stand && p.need("overrideHold") < 0.5;
        List<Threat> threats = assess(s, p, now, memory, hold);
        boolean submitted = false;
        if (threats.isEmpty()) {
            if (active && now - lastThreatAt > END_GRACE) end(now);
            if (!active) {
                submitted = fence(s, run, out, p, hold);
                main.tail(s, run, out, now);
                if (submitted) {
                    reactionTicks++;
                    lastSubmit = now;
                }
                return Status.RUNNING;
            }
        } else {
            lastThreatAt = now;
        }
        if (!active) {
            attention = s.attention;
            latch(threats, c.rng, p, now);
        } else if (decided) {
            // 新出现的够疼的爆炸物：当场重判（不再等反应）
            boolean fresh = false;
            for (Threat t : threats) if (known.add(t.id)) fresh = true;
            if (fresh && choice != Choice.FREEZE) decide(threats, s, p, c, now);
            // R1126 H5
            else if (!threats.isEmpty() && (choice == Choice.FREEZE && now >= freezeUntil || choice == Choice.NONE && now - dirAt >= REPICK))
                decide(threats, s, p, c, now);
        }
        if (now < decideAt) {
            main.tail(s, run, out, now);
            return Status.RUNNING;
        }
        if (!decided) {
            if (threats.isEmpty()) {
                // 反应时间里威胁已经没了（炸完 / 走远 / 看不见）：这一段什么都不做
                end(now);
                main.tail(s, run, out, now);
                return Status.RUNNING;
            }
            decided = true;
            for (Threat t : threats) known.add(t.id);
            if (c.rng.nextDouble() < p.need("freeze")) {
                choice = Choice.FREEZE;
                freezeUntil = now + Math.max(1, (int) Math.round(judge.sample(c.rng) * p.need("reactMul")));
                listener.decided(now, choice, sumHere(threats), minTicks(threats), Double.NaN);
            } else decide(threats, s, p, c, now);
        }
        submitted = act(threats, s, p, run, out, now, c.habit);
        if (!submitted) silentWhy = choice == Choice.FREEZE ? "freeze" : Double.isNaN(dirX) && (choice == Choice.RUN || choice == Choice.PARTIAL || choice == Choice.NONE) ? "noDir" : "choice:" + choice;
        if (!(choice == Choice.SHIELD && mainShield)) main.tail(s, run, out, now);
        if (submitted) {
            reactionTicks++;
            lastSubmit = now;
            if (!firstAct) {
                firstAct = true;
                listener.acted(now, choice);
            }
        }
        return Status.RUNNING;
    }

    /** 看得见（视野里，或档内记忆窗口内在视野里见过）、够疼（≥ ignoreHp）、剩余 ≤ HORIZON 的爆炸物；本军轰炸区在里面时加一条 */
    List<Threat> assess(Snapshot s, ProfParams p, long now, int memory, boolean hold) {
        List<Threat> out = new ArrayList<>();
        Snapshot.SelfView me = s.self;
        Snapshot.BlastView b = s.blast;
        double ignore = p.need("ignoreHp");
        for (Snapshot.BlastView.Explosive live : b.list) {
            Snapshot.BlastView.Explosive e = live;
            Long saw = seen.get(e.id);
            // 档 ≥ 1（memory > 0）对身旁 6 格内滋滋作响的点燃 TNT / 矿车无需回头看也能感知，避免背后贴脸 TNT 站着硬吃
            boolean closePrimed = memory > 0 && (e.kind == Blast.Kind.TNT || e.kind == Blast.Kind.TNT_CART)
                    && e.centre.sub(me.pos).length() <= 6.0;
            if (!e.inView && !closePrimed && (memory <= 0 || saw == null || now - saw > memory)) continue;
            if (!e.inView && !closePrimed) e = lastSeen.getOrDefault(e.id, e);
            int age = (int) Math.max(0, now - e.frame);
            Vec3 centre = e.centre;
            int ticks = e.ticks < 0 ? -1 : e.ticks - age;
            switch (e.kind) {
                case CRYSTAL -> {
                    if (!enemyNear(s, e.pos)) continue;
                    ticks = CRYSTAL_ETA;
                }
                case WITHER_SKULL, FIREBALL, FIREWORK -> {
                    // 飞行物：从我身边 HIT_RADIUS 内穿过 = 撞我（爆心 = 那时它的位置）；否则爆心 = 宿主推的撞点
                    Vec3 body = me.pos.add(new Vec3(0, 0.9, 0));
                    double v2 = e.vel.x() * e.vel.x() + e.vel.y() * e.vel.y() + e.vel.z() * e.vel.z();
                    if (v2 > 1e-6) {
                        Vec3 rel = body.sub(e.pos);
                        double t = (rel.x() * e.vel.x() + rel.y() * e.vel.y() + rel.z() * e.vel.z()) / v2;
                        if (t > 0 && (e.ticks < 0 || t <= e.ticks + 1)) {
                            Vec3 at = e.pos.add(e.vel.scale(t));
                            if (at.sub(body).length() <= (e.kind == Blast.Kind.FIREWORK ? 5 : HIT_RADIUS)) {
                                centre = at;
                                ticks = (int) Math.ceil(t) - age;
                            }
                        }
                    }
                }
                default -> {}
            }
            if (ticks > HORIZON) continue;
            ticks = Math.max(0, ticks);
            double here = damageAt(e.kind, e.power, e.stars, centre, me.pos, s, true);
            if (here < ignore) continue;
            out.add(new Threat(e.id, e.kind, e.pos, centre, noisy(ticks), e.power, here, false, e.stars));
        }
        if (b.zone && !hold) {
            double r = zoneRadius(s, p);
            zoneR = r;
            double d = Math.hypot(me.pos.x() - b.zoneCentre.x(), me.pos.z() - b.zoneCentre.z());
            if (d < r) out.add(new Threat(-1, Blast.Kind.TNT_CART, b.zoneCentre, b.zoneCentre, HORIZON, b.zonePower,
                    Blast.damage(Math.max(0, d - b.zoneScatter), b.zonePower, 1, b.difficulty, me.armor, me.toughness, b.epf, me.resistance), true, 0));
        }
        return out;
    }

    /** 本兵的轰炸区半径：散布 + 自己按甲算的安全距离 */
    static double zoneRadius(Snapshot s, ProfParams p) {
        Snapshot.BlastView b = s.blast;
        return b.zoneScatter + Blast.safeDistance(b.zonePower, p.need("ignoreHp"), b.difficulty, s.self.armor, s.self.toughness, b.epf, s.self.resistance);
    }

    /** 看得见的敌人在水晶 CRYSTAL_REACH 格内（够得着打它） */
    static boolean enemyNear(Snapshot s, Vec3 crystal) {
        for (Snapshot.EnemyView t : s.targets) if (t.visible && t.pos.sub(crystal).length() <= CRYSTAL_REACH) return true;
        for (Snapshot.ThreatView t : s.threats) if (t.visible && t.pos.sub(crystal).length() <= CRYSTAL_REACH) return true;
        for (Snapshot.ThreatView t : s.groundThreats) if (t.visible && t.pos.sub(crystal).length() <= CRYSTAL_REACH) return true;
        return false;
    }

    /** 站在 feet 挨的伤害（HP，过自己的甲）；exposure = 要不要问宿主的暴露度（否则按 1） */
    static double damageAt(Blast.Kind k, double power, int stars, Vec3 centre, Vec3 feet, Snapshot s, boolean exposure) {
        Snapshot.SelfView me = s.self;
        Snapshot.BlastView b = s.blast;
        double d = centre.sub(feet).length();
        if (k == Blast.Kind.FIREWORK) {
            double raw = Blast.fireworkRaw(centre.sub(feet.add(new Vec3(0, 0.9, 0))).length(), stars);
            return raw <= 0 ? 0 : io.github.noncontextual.playerecho.brain.core.DiveForecast.afterArmor(raw, me.armor, me.toughness, 0, b.epf, me.resistance);
        }
        if (d > Blast.radius(power)) return 0;
        double open = Blast.damage(d, power, 1, b.difficulty, me.armor, me.toughness, b.epf, me.resistance);
        if (!exposure || open <= 0) return open;
        return Blast.damage(d, power, b.exposure(centre, feet), b.difficulty, me.armor, me.toughness, b.epf, me.resistance);
    }

    private int noisy(int ticks) {
        return etaNoise == 0 ? ticks : Math.max(0, (int) Math.round(ticks * (1 + etaNoise)));
    }

    private void latch(List<Threat> threats, Rng rng, ProfParams p, long now) {
        latches++;
        active = true;
        decided = false;
        firstAct = false;
        bombardSeen = false;
        mainShield = false;
        choice = Choice.NONE;
        known.clear();
        latchAt = now;
        int r = Math.max(1, (int) Math.round(judge.sample(rng) * p.need("reactMul")));
        decideAt = now + r;
        decideAt += io.github.noncontextual.playerecho.brain.core.AttentionQueue.extra(attention, "blast", decideAt);
        double es = p.need("etaNoise"), ds = p.need("distNoise");
        etaNoise = es > 0 ? rng.nextGaussian() * es : 0;
        distNoise = ds > 0 ? rng.nextGaussian() * ds : 0;
        dirAt = Long.MIN_VALUE;
        raise = null;
        listener.latched(now, r, threats.size());
    }

    private void end(long now) {
        io.github.noncontextual.playerecho.brain.core.AttentionQueue.clear(attention, "blast");
        active = false;
        decided = false;
        bombardSeen = false;
        choice = Choice.NONE;
        known.clear();
        raise = null;
        wall.reset();
        main.release(now);
        mainShield = false;
        listener.ended(now);
    }

    static double sumHere(List<Threat> ts) {
        double d = 0;
        for (Threat t : ts) d += t.here;
        return d;
    }

    static int minTicks(List<Threat> ts) {
        int m = Integer.MAX_VALUE;
        for (Threat t : ts) m = Math.min(m, t.ticks);
        return m;
    }

    /** 疾跑从水平速度 v0 起 n tick 走多远 */
    static double sprintDistance(int n, double v0) {
        double v = v0, d = 0;
        for (int i = 0; i < n; i++) {
            d += v + 0.13;
            v = (v + 0.13) * io.github.noncontextual.playerecho.brain.core.DiveForecast.GROUND_DECAY;
        }
        return d;
    }

    /** 决策（§4）：跑 → 掩体 → 举盾 → 尽量拉开；跑和盾都可行时按习惯抽 */
    void decide(List<Threat> threats, Snapshot s, ProfParams p, SkillContext c, long now) {
        HabitView h = c.habit;
        double ignore = p.need("ignoreHp");
        int margin = (int) p.need("margin");
        boolean zone = false;
        for (Threat t : threats) zone |= t.zone;
        // 轰炸按这一段算，不按此刻：矿车雨里先炸的把兵掀开，剩下够疼的常只有一两个，按此刻数会转去举盾、站在还有一圈矿车在落的中间
        //（AC-BLAST-2 ③ 盐 3 / 4：举盾时 8 格内还有 4–10 辆在落）
        bombardSeen |= zone || threats.size() >= BOMBARD;
        boolean bombard = bombardSeen;
        double here = sumHere(threats);
        int tMin = minTicks(threats);
        // 跑
        pickDir(threats, s);
        double runDamage = Double.POSITIVE_INFINITY;
        boolean runOk = false;
        if (!Double.isNaN(dirX)) {
            double free = freeRun(s, dirX, dirZ);
            int turn = turnTo(s, Ballistics.yawTo(dirX, dirZ));
            double v0 = Math.hypot(s.self.vel.x(), s.self.vel.z());
            runDamage = 0;
            stopDist = 0;
            boolean zoneClear = true;
            for (Threat t : threats) {
                int avail = Math.max(0, t.ticks - turn - margin);
                double go = Math.min(free, sprintDistance(avail, v0));
                // 本军轰炸区：在时限内跑得出落点区 + ZONE_CLEAR 就算跑得掉（全力跑）；停下的地方仍按 1 HP 线（safeAlong），跑出那一圈后接着往那儿去
                if (t.zone) zoneClear &= clearOf(t, s, go);
                else runDamage += runDamage(t, s, go);
                stopDist = Math.max(stopDist, safeAlong(t, s, ignore, free));
            }
            runOk = runDamage < ignore && zoneClear;
            runFrom = s.self.pos;
        }
        // 举盾
        int slot = shieldSlot(s);
        boolean shieldHas = slot != Integer.MIN_VALUE;
        double shieldDamage = Double.POSITIVE_INFINITY;
        boolean shieldOk = false;
        if (shieldHas && !zone) {
            shieldYaw = coverYaw(threats, s);
            int turn = turnTo(s, shieldYaw);
            int lead = slot >= 0 ? MaceDefence.mainLead(turn) : turn + MaceDefence.BLOCK_DELAY + 1;
            shieldDamage = 0;
            int covered = Integer.MAX_VALUE;
            for (Threat t : threats) {
                if (inArc(t, s, shieldYaw)) covered = Math.min(covered, t.ticks);
                else shieldDamage += t.here;
            }
            // 轰炸（≥ 3 个爆点）不举盾：盾只盖一个方向，按并集跑（跑不出去也尽量拉开）；只有四面都走不了（没有方向）才举
            shieldOk = covered != Integer.MAX_VALUE && covered >= lead && !bombard;
        }
        double coverDamage = Double.POSITIVE_INFINITY;
        coverAt = null;
        if (!runOk && p.need("cover") > 0 && !zone && threats.size() <= BOMBARD) {
            coverAt = findCover(threats, s, p);
            if (coverAt != null) coverDamage = 0;
        }
        // 挡块（§4b）：跑不掉、没有现成掩体、只有一个不在飞的爆点、站在地上、快捷栏有方块、许放置
        int[] cell = null;
        double wallDamage = Double.POSITIVE_INFINITY;
        int wallTier = (int) Math.floor(p.need("wall") + 1e-6);
        if (!runOk && coverAt == null && wallTier >= 1 && place != null && !zone && !bombard && threats.size() == 1 && s.self.onGround && !s.self.usingItem
                && walled(threats.get(0).kind) && hotbar(s, ItemIds.BLOCK) && place.placeAllowed()) {
            Threat t = threats.get(0);
            cell = findWall(t, s, wallTier >= 2);
            if (cell != null) {
                int lead = turnTo(s, Ballistics.yawTo(cell[0] + 0.5 - s.self.pos.x(), cell[2] + 0.5 - s.self.pos.z())) + WALL_TICKS;
                wallDamage = wallDamage(t, s, cell, false);
                if (t.ticks < lead + WALL_SLACK || wallDamage > t.here * WALL_WORTH) cell = null;
            }
        }
        Choice pick;
        if (runOk && shieldOk && shieldDamage < ignore) pick = c.rng.nextDouble() < h.required("blast.shieldPref") ? Choice.SHIELD : Choice.RUN;
        else if (runOk) pick = shieldHas && !bombard && c.rng.nextDouble() < p.need("wrongShield") ? Choice.SHIELD : Choice.RUN;
        else if (coverAt != null) pick = Choice.COVER;
        else if (cell != null && wallDamage < (shieldOk ? shieldDamage : Math.min(runDamage, here))) pick = Choice.WALL;
        else if (shieldOk && shieldDamage < Math.min(runDamage, here)) pick = Choice.SHIELD;
        else if (!Double.isNaN(dirX)) pick = Choice.PARTIAL;
        else pick = shieldHas && !zone ? Choice.SHIELD : Choice.NONE;
        if (pick == Choice.SHIELD && choice != Choice.SHIELD) {
            mainShield = slot >= 0;
            raise = null;
        }
        if (choice == Choice.SHIELD && pick != Choice.SHIELD) {
            main.release(now);
            mainShield = false;
        }
        if (choice == Choice.WALL && pick != Choice.WALL) wall.reset();
        if (pick == Choice.WALL && !(choice == Choice.WALL && wall.busy())) {
            wallCell = cell;
            wallSecond = false;
            wallCentre = threats.get(0).centre;
            wall.reset();
            wall.start(s, cell[0], cell[1], cell[2], false, 0, Math.max(3, Math.min(12, tMin - WALL_SLACK)), c.fails, 40);
        }
        choice = pick;
        dirAt = now;
        listener.decided(now, choice, here, tMin, runDamage);
    }

    /** 挡块对付的爆炸物：待在一处等着炸的（点燃的 TNT、TNT 矿车、水晶、苦力怕这类）；飞行物（凋灵头、火球、烟花）挡不住 */
    static boolean walled(Blast.Kind k) {
        return k != Blast.Kind.WITHER_SKULL && k != Blast.Kind.FIREBALL && k != Blast.Kind.FIREWORK;
    }

    static boolean hotbar(Snapshot s, String selector) {
        int slot = s.inv.slotOf(selector);
        return slot >= 0 && slot <= 8;
    }

    /**
     * 挡块放哪一格（§4b）：自己到爆心的水平连线上、脚这一层的格，空着、从眼睛点得到一个能放进去的面（PlaceProbe.face：触及内、看得见），
     * 不是自己站的格也不是爆炸物所在的格。best = 档 3：取放了之后挨得最少的（一般是贴着爆炸物的那格：爆点低，贴着它的一格几乎全挡），
     * 一样时取离自己近的；否则 = 档 2：只会放脚前那一格。没有为 null
     */
    int[] findWall(Threat t, Snapshot s, boolean best) {
        Vec3 me = s.self.pos;
        double dx = t.centre.x() - me.x(), dz = t.centre.z() - me.z(), d = Math.hypot(dx, dz);
        if (d < 1.2) return null;
        int y = (int) Math.floor(me.y() + 0.01);
        int sx = (int) Math.floor(me.x()), sz = (int) Math.floor(me.z()), ex = (int) Math.floor(t.centre.x()), ez = (int) Math.floor(t.centre.z());
        int[] pick = null;
        double least = Double.POSITIVE_INFINITY;
        int lx = Integer.MIN_VALUE, lz = 0;
        for (double r = 0.6; r <= d - 0.4; r += 0.25) {
            int x = (int) Math.floor(me.x() + dx / d * r), z = (int) Math.floor(me.z() + dz / d * r);
            if (x == lx && z == lz || x == sx && z == sz || x == ex && z == ez) continue;
            lx = x;
            lz = z;
            if (place.cell(x, y, z) != io.github.noncontextual.playerecho.brain.core.PlaceProbe.EMPTY || place.face(x, y, z, s.self.eye) == null) continue;
            int[] cell = {x, y, z};
            double dmg = wallDamage(t, s, cell, false);
            if (dmg < least - 1e-9) {
                least = dmg;
                pick = cell;
            }
            if (!best) break;
        }
        return pick;
    }

    /** 在 cell 放一块（second = 上面再叠一块）之后站在原地挨多少：宿主给的此刻暴露度 ×（1 − 这块挡掉的采样线份额） */
    double wallDamage(Threat t, Snapshot s, int[] cell, boolean second) {
        Vec3 me = s.self.pos;
        double share = Blast.blockShare(t.centre, me, cell[0], cell[1], cell[2], second ? 2 : 1);
        double d = t.centre.sub(me).length();
        Snapshot.BlastView b = s.blast;
        return Blast.damage(d, t.power, b.exposure(t.centre, me) * (1 - share), b.difficulty, s.self.armor, s.self.toughness, b.epf, s.self.resistance);
    }

    /** 盾在哪：副手 = −1，快捷栏格 0–8，没有可用的 = Integer.MIN_VALUE */
    static int shieldSlot(Snapshot s) {
        if (s.self.itemCooldowns.containsKey(ItemIds.SHIELD)) return Integer.MIN_VALUE;
        if (s.self.usingItem && !ItemIds.SHIELD.equals(s.self.activeItem)) return Integer.MIN_VALUE;
        if (ItemIds.SHIELD.equals(s.inv.offhand)) return -1;
        int slot = s.inv.slotOf(ItemIds.SHIELD);
        return slot >= 0 && slot <= 8 ? slot : Integer.MIN_VALUE;
    }

    /** 跑的方向：离各爆点的加权反方向（权 = 站着挨的伤害），经活路打分（RetreatDir）；没有网格时直接背离；全堵为 NaN */
    void pickDir(List<Threat> threats, Snapshot s) {
        double ax = 0, az = 0;
        for (Threat t : threats) {
            double dx = s.self.pos.x() - t.centre.x(), dz = s.self.pos.z() - t.centre.z(), d = Math.hypot(dx, dz);
            double w = Math.max(t.here, 0.1);
            if (d < 1e-3) continue;
            ax += w * dx / d;
            az += w * dz / d;
        }
        if (Math.hypot(ax, az) < 1e-6) {
            // 站在爆点正上 / 正中：朝自己面向的反方向
            double yaw = Math.toRadians(s.self.yaw);
            ax = Math.sin(yaw);
            az = -Math.cos(yaw);
        }
        BlockGrid g = grid == null ? null : grid.get();
        if (g == null) {
            double l = Math.hypot(ax, az);
            dirX = ax / l;
            dirZ = az / l;
            return;
        }
        var nav = NullTuning.get().nav;
        // R1126 H5 / H6
        RetreatDir.Dir d = RetreatDir.pickClimb(g, s.self.pos.x(), s.self.pos.y(), s.self.pos.z(), ax, az, nav.maxFall(), nav.maxFallWater());
        climb = d != null && d.up() > 0;
        if (d == null) {
            dirX = dirZ = Double.NaN;
            return;
        }
        dirX = d.x();
        dirZ = d.z();
    }

    /** 沿 (ux, uz) 能走多远：RetreatDir.freeRun 一次 8 格，满 8 就从终点接着量，最多 RUN_MAX；没有网格当畅通 */
    double freeRun(Snapshot s, double ux, double uz) {
        BlockGrid g = grid == null ? null : grid.get();
        if (g == null) return RUN_MAX;
        var nav = NullTuning.get().nav;
        double x = s.self.pos.x(), z = s.self.pos.z(), y = s.self.pos.y() + (climb ? 1 : 0), total = 0;
        while (total < RUN_MAX - 1e-9) {
            double r = RetreatDir.freeRun(g, x, y, z, ux, uz, nav.maxFall(), nav.maxFallWater());
            total += r;
            if (r < 8 - 1e-9) break;
            x += ux * r;
            z += uz * r;
        }
        return Math.min(total, RUN_MAX);
    }

    /** 跑 go 格后挨 t 多少（路线上按暴露 1；距离按本段的距离误差放大 / 缩小） */
    private double runDamage(Threat t, Snapshot s, double go) {
        Vec3 at = new Vec3(s.self.pos.x() + dirX * go, s.self.pos.y(), s.self.pos.z() + dirZ * go);
        if (t.zone) {
            double d = Math.hypot(at.x() - t.centre.x(), at.z() - t.centre.z()) * (1 + distNoise);
            return Blast.damage(Math.max(0, d - s.blast.zoneScatter), t.power, 1, s.blast.difficulty, s.self.armor, s.self.toughness, s.blast.epf, s.self.resistance);
        }
        Vec3 far = t.centre.add(at.sub(t.centre).scale(1 + distNoise));
        return damageAt(t.kind, t.power, t.stars, t.centre, far, s, false);
    }

    /** 跑 go 格后在本军轰炸区的落点区 + ZONE_CLEAR 之外（距离按本段的距离误差放大 / 缩小） */
    private boolean clearOf(Threat t, Snapshot s, double go) {
        double x = s.self.pos.x() + dirX * go, z = s.self.pos.z() + dirZ * go;
        return Math.hypot(x - t.centre.x(), z - t.centre.z()) * (1 + distNoise) >= s.blast.zoneScatter + ZONE_CLEAR;
    }

    /** 沿跑的方向走多远就不疼了（≤ free；到不了取 free） */
    private double safeAlong(Threat t, Snapshot s, double ignore, double free) {
        for (double go = 0; go <= free + 1e-9; go += 0.5) if (runDamage(t, s, go) < ignore) return Math.min(free, go + 1);
        return free;
    }

    /** 盾要朝的偏航：按伤害加权的来源方向平均 */
    static double coverYaw(List<Threat> threats, Snapshot s) {
        double x = 0, z = 0;
        for (Threat t : threats) {
            double dx = t.source.x() - s.self.pos.x(), dz = t.source.z() - s.self.pos.z(), d = Math.hypot(dx, dz);
            if (d < 1e-3) continue;
            x += t.here * dx / d;
            z += t.here * dz / d;
        }
        if (Math.hypot(x, z) < 1e-6) return s.self.yaw;
        return Ballistics.yawTo(x, z);
    }

    /** 来源位置在偏航 yaw 的 ±(90° − 余量) 内（原版按头偏航与来源水平方向判 ±90°，§1.1 第 3 条）；正在头顶的算在内 */
    static boolean inArc(Threat t, Snapshot s, double yaw) {
        double dx = t.source.x() - s.self.pos.x(), dz = t.source.z() - s.self.pos.z();
        if (Math.hypot(dx, dz) < 1e-3) return true;
        return Math.abs(Angles.wrap(Ballistics.yawTo(dx, dz) - yaw)) <= 90 - ARC_MARGIN;
    }

    /** 从当前偏航转到 yaw（只要进 ±(90 − 余量)，盾就挡得到）要几 tick */
    private int turnTo(Snapshot s, double yaw) {
        double a = Math.abs(Angles.wrap(yaw - s.self.yaw));
        return turnTicks.applyAsInt((int) Math.ceil(a));
    }

    /** 档 ≥ 2 的掩体：8 方向 × 1–4 格、走得到（畅通 ≥ 距离、T 内跑得到）、对所有爆点暴露度 0 的最近一点；没有为 null */
    Vec3 findCover(List<Threat> threats, Snapshot s, ProfParams p) {
        int tMin = minTicks(threats);
        double reach = sprintDistance(Math.max(0, tMin - (int) p.need("margin")), Math.hypot(s.self.vel.x(), s.self.vel.z()));
        for (int dist = 1; dist <= 4 && dist <= reach; dist++) {
            for (int k = 0; k < 8; k++) {
                double a = Math.toRadians(k * 45), ux = -Math.sin(a), uz = Math.cos(a);
                if (freeRun(s, ux, uz) < dist) continue;
                Vec3 at = new Vec3(s.self.pos.x() + ux * dist, s.self.pos.y(), s.self.pos.z() + uz * dist);
                boolean hidden = true;
                for (Threat t : threats) {
                    if (s.blast.exposure(t.centre, at) > 0) {
                        hidden = false;
                        break;
                    }
                }
                if (hidden) return at;
            }
        }
        return null;
    }

    /** 这一 tick 的动作；返回申请了没有 */
    private boolean act(List<Threat> threats, Snapshot s, ProfParams p, SkillRun run, IntentSink out, long now, HabitView h) {
        int tMin = threats.isEmpty() ? Integer.MAX_VALUE : minTicks(threats);
        switch (choice) {
            case RUN, PARTIAL -> {
                if (!threats.isEmpty() && now - dirAt >= REPICK) {
                    pickDir(threats, s);
                    dirAt = now;
                }
                if (Double.isNaN(dirX)) return false;
                double gone = Math.hypot(s.self.pos.x() - runFrom.x(), s.self.pos.z() - runFrom.z());
                if (choice == Choice.RUN && gone >= stopDist) {
                    choice = Choice.STAY;
                    return stay(run, out);
                }
                boolean jump = climb || s.self.onGround && (p.need("sprintJump") > 0 && stopDist - gone > 2
                        || choice == Choice.PARTIAL && p.need("jump") > 0 && tMin <= 2);
                Vec3 at = s.self.eye.add(new Vec3(dirX * 8, 0, dirZ * 8));
                out.submit(Intent.of(run).band(Band.ESCAPE).subPriority(3).put(Channel.LOOK, Aim.steady(at))
                        .put(Channel.MOVE_PLANAR, new Move(1, 0)).put(Channel.SPRINT, Boolean.TRUE).put(Channel.JUMP, jump));
                return true;
            }
            case COVER -> {
                if (coverAt == null) return false;
                double dx = coverAt.x() - s.self.pos.x(), dz = coverAt.z() - s.self.pos.z();
                if (Math.hypot(dx, dz) < 0.35) return stay(run, out);
                Vec3 at = s.self.eye.add(new Vec3(dx * 4, 0, dz * 4));
                out.submit(Intent.of(run).band(Band.ESCAPE).subPriority(3).put(Channel.LOOK, Aim.steady(at))
                        .put(Channel.MOVE_PLANAR, new Move(1, 0)).put(Channel.SPRINT, Boolean.TRUE));
                return true;
            }
            case STAY -> {
                return stay(run, out);
            }
            case WALL -> {
                return wall(s, p, run, out, tMin);
            }
            case SHIELD -> {
                return shield(threats, s, p, run, out, now, tMin);
            }
            default -> {
                return false;
            }
        }
    }

    /**
     * 挡块（§4b）：执行器切到方块、把准星转到能放进那一格的面上、右键、确认方块出现、切回原格；放的这几 tick 站住不动。
     * 放下后档 3 时间够且上面再叠一块还能多挡 ≥ WALL_SECOND 的采样线就叠第二块；之后站在块后面不动（STAY）。
     * 放不上（面被挡、格里进了人、耐心到了）：有方向就尽量拉开（PARTIAL），没有就不管
     */
    private boolean wall(Snapshot s, ProfParams p, SkillRun run, IntentSink out, int tMin) {
        if (place == null || wallCell == null || wall.state() == io.github.noncontextual.playerecho.brain.skill.web.WebPlacer.State.IDLE) {
            choice = Double.isNaN(dirX) ? Choice.NONE : Choice.PARTIAL;
            return false;
        }
        wall.tick(s, run, out, place);
        if (wall.busy()) return true;
        boolean ok = wall.placed();
        wall.reset();
        if (!ok) {
            choice = Double.isNaN(dirX) ? Choice.NONE : Choice.PARTIAL;
            return true;
        }
        wallsPlaced++;
        if (!wallSecond && (int) Math.floor(p.need("wall") + 1e-6) >= 2 && tMin >= WALL_TICKS + WALL_SLACK + 1 && hotbar(s, ItemIds.BLOCK)
                && place.cell(wallCell[0], wallCell[1] + 1, wallCell[2]) == io.github.noncontextual.playerecho.brain.core.PlaceProbe.EMPTY
                && Blast.blockShare(wallCentre, s.self.pos, wallCell[0], wallCell[1], wallCell[2], 2)
                - Blast.blockShare(wallCentre, s.self.pos, wallCell[0], wallCell[1], wallCell[2], 1) >= WALL_SECOND) {
            wallSecond = true;
            wall.start(s, wallCell[0], wallCell[1] + 1, wallCell[2], false, 0, Math.max(3, Math.min(8, tMin - WALL_SLACK)), null, 40);
            return true;
        }
        choice = Choice.STAY;
        return true;
    }

    /** 到了安全点：交「不动」（ESCAPE），不被打法拉回去；视角不拿，照样看人 */
    private static boolean stay(SkillRun run, IntentSink out) {
        out.submit(Intent.of(run).band(Band.ESCAPE).subPriority(3).put(Channel.MOVE_PLANAR, Move.NONE).put(Channel.SPRINT, Boolean.FALSE));
        return true;
    }

    private boolean shield(List<Threat> threats, Snapshot s, ProfParams p, SkillRun run, IntentSink out, long now, int tMin) {
        int slot = shieldSlot(s);
        if (slot == Integer.MIN_VALUE || mainShield != (slot >= 0)) {
            // 盾没了 / 进了冷却 / 换了手：这一段不再举
            if (mainShield) main.drop(now);
            mainShield = false;
            choice = Choice.NONE;
            return false;
        }
        if (!threats.isEmpty() && now - dirAt >= REPICK) {
            shieldYaw = coverYaw(threats, s);
            dirAt = now;
        }
        double yr = Math.toRadians(shieldYaw);
        Vec3 look = s.self.eye.add(new Vec3(-Math.sin(yr) * 4, 0, Math.cos(yr) * 4));
        int turn = turnTo(s, shieldYaw);
        int lead = mainShield ? MaceDefence.mainLead(turn) : turn + MaceDefence.BLOCK_DELAY + 1;
        boolean raising = s.self.usingItem && ItemIds.SHIELD.equals(s.self.activeItem);
        boolean go = raising || p.need("late") <= 0 || tMin <= lead + SHIELD_SLACK;
        if (!go) {
            // 档 3：先转过去对着，到最后一刻才举（先照常打）
            out.submit(Intent.of(run).band(Band.REFLEX).subPriority(1).put(Channel.LOOK, Aim.steady(look)));
            return true;
        }
        Intent it;
        if (mainShield) {
            it = main.hold(s, run, slot);
        } else {
            if (raise == null || now - raiseTick > 1) raise = UseAtom.block(null);
            raiseTick = now;
            it = raise.tick(s, run, null, true);
            if (it == null) {
                raise = null;
                return false;
            }
            it.band(Band.REFLEX).subPriority(1);
            it.minHold = true;
            it.noTap = true;
        }
        it.put(Channel.LOOK, Aim.steady(look));
        out.submit(it);
        // 举着时退步（单独一捆，不拖慢举盾）：身后 1–3 格安全才退
        if (raising && MaceDefence.safeAhead(s, Math.sin(yr), -Math.cos(yr)))
            out.submit(Intent.of(run).band(Band.ESCAPE).subPriority(2).put(Channel.MOVE_PLANAR, new Move(-1, 0)));
        return true;
    }

    /**
     * 本军轰炸区外围（§5）：不在任何一段里时，离区心 R + FENCE 以内、上一 tick 在往里走 → 交「不动」，别走进去。返回申请了没有
     */
    private boolean fence(Snapshot s, SkillRun run, IntentSink out, ProfParams p, boolean hold) {
        Snapshot.BlastView b = s.blast;
        if (!b.zone || hold) return false;
        double r = zoneRadius(s, p);
        double dx = b.zoneCentre.x() - s.self.pos.x(), dz = b.zoneCentre.z() - s.self.pos.z(), d = Math.hypot(dx, dz);
        if (d >= r + FENCE || d < 1e-3) return false;
        Vec3 m = s.self.lastMove;
        if (m.x() * dx + m.z() * dz <= 0.02 * d) return false;
        return stay(run, out);
    }
}
