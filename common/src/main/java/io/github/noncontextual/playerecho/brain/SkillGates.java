package io.github.noncontextual.playerecho.brain;

import io.github.noncontextual.playerecho.brain.SkillClaims.Decl;
import io.github.noncontextual.playerecho.brain.SkillClaims.Fate;
import io.github.noncontextual.playerecho.brain.SkillClaims.Interrupt;
import io.github.noncontextual.playerecho.brain.skill.Skill.Resource;
import io.github.noncontextual.playerecho.brain.skill.Skill;
import io.github.noncontextual.playerecho.brain.skill.style.FightStyle;
import io.github.noncontextual.playerecho.brain.core.Snapshot;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;

/**
 * 门的运行时那一份（design/x1_registry_n3.md §8，X1 第 3+5 步）：每名兵一个，挂载门、体内手门、近战段的 sustained、外部回读都问它。
 * 门的求值规则在 {@link SkillClaims.Plan}，这里持有每名兵的门状态：
 * <ul>
 * <li>打断表的执行器：每一行的抢占方由不在做变成在做（自这一条上次问门起）、且这一条正在跑 → suspend 就在抢占方做着期间关门（按这一条的挂载方式：
 *     不 tick / 冻住 / 手门为假），抢占方放手后重新打开、接着做（技能自己的状态没动，即"恢复"）；abandon / replace 调这一条声明的中止。
 *     抢占方开始时它本来就跑不了的那一条（没在跑）不挂起，由它自己的开始门挡；</li>
 * <li>准备：改前门里有副作用的前置（飞行接续的 prepareTakeover、虚空自救中止 Engage 与逃生）按条目声明，问门时先跑，调用频率同改前。</li>
 * <li>推进契约（第 4 步，§4.4）：持有 LEGS / CARRIER 的技能连续 N tick（progress 行）没有推进 → 硬结束（{@link Skill#forceEnd}）、在原地停挂
 *     {@link #BENCH} tick（宿主把停挂接到每个挂载上），交宿主记失败记忆与 [stall] 日志；硬结束后 {@link #ESCALATE} tick 仍占着 → 宿主重建大脑。</li>
 * </ul>
 * 事实由宿主按 {@link SkillClaims.Fact#source} 读。
 */
public final class SkillGates {
    private final SkillClaims.Facts facts;
    private final Map<String, Runnable> prepare = new HashMap<>(), abort = new HashMap<>();
    /** 每条声明、每行：上次问门时抢占方在不在做 / 这一行此刻把它挂起着 */
    private final Map<Decl, boolean[][]> state = new IdentityHashMap<>();

    private final java.util.function.Supplier<Snapshot> snapshot;

    public SkillGates(SkillClaims.Facts facts) { this(facts, () -> null); }

    public SkillGates(SkillClaims.Facts facts, java.util.function.Supplier<Snapshot> snapshot) {
        this.snapshot = snapshot;
        this.facts = view(facts);
    }

    private SkillClaims.Facts view(SkillClaims.Facts source) {
        return new SkillClaims.Facts() {
            public boolean is(SkillClaims.Fact f) { return source.is(f); }
            public Set<Resource> held(SkillClaims.Holds h) {
                Skill skill = skills.get(h.skill());
                return skill == null || h.resources().isEmpty() ? h.resources() : skill.held(h.resources(), snapshot.get());
            }
        };
    }

    /** 打断表一行生效时交出 (被抢方, 抢占方, 结局)；null = 不报（DebugCat.CLAIM 开时宿主接 ClaimCensus） */
    private TriConsumer preemptLog;

    public interface TriConsumer { void accept(String holder, String preempting, String fate); }

    public SkillGates preemptLog(TriConsumer log) {
        preemptLog = log;
        return this;
    }

    /** 问这一条的挂载门之前先跑。 */
    public SkillGates prepare(String id, Runnable r) {
        prepare.merge(id, r, (first, second) -> () -> { first.run(); second.run(); });
        return this;
    }

    /** 打断表 fate = abandon / replace 时调的中止 */
    public SkillGates onAbandon(String id, Runnable r) {
        abort.put(id, r);
        return this;
    }

    /** 打断表里放弃 / 替换的被抢方都声明了中止；缺了抛（宿主建脑时调） */
    public SkillGates check() {
        for (Interrupt r : SkillClaims.interrupts())
            if (r.fate() != Fate.SUSPEND && !abort.containsKey(r.holder()))
                throw new IllegalStateException("skill gates: interrupt row " + r.holder() + " <- " + r.preempting() + " is " + r.fate() + " but '" + r.holder()
                        + "' declares no abort");
        return this;
    }

    private final Map<String, FightStyle> attacks = new HashMap<>();

    void attack(FightStyle style) {
        String id = style.id();
        if (id.isBlank() || id.contains("#") || SkillClaims.of(id) != null || attacks.putIfAbsent(id, style) != null)
            throw new IllegalArgumentException("invalid or duplicate attack id: " + id);
    }

    private SkillClaims.Plan plan(String id) {
        return SkillClaims.plan(attacks.containsKey(id) ? SkillClaims.ATTACK : id);
    }

    private Set<Resource> requested(SkillClaims.Plan pl, FightStyle style) {
        Set<Resource> claims = pl.decl().claims();
        Skill source = style != null ? style : skills.get(pl.decl().id());
        return source == null ? claims : source.requested(claims, snapshot.get());
    }

    public BooleanSupplier gate(String id) {
        SkillClaims.Plan pl = plan(id);
        FightStyle style = attacks.get(id);
        if (pl == null) throw new IllegalArgumentException("skill gates: no declaration " + id);
        Runnable p = prepare.get(id);
        return () -> {
            if (p != null) p.run();
            return evaluate(pl, style);
        };
    }

    /** S2c §2.3 */
    public BooleanSupplier maceGear(boolean finish) {
        return () -> facts.is(SkillClaims.Fact.CARRIES) || finish && facts.is(SkillClaims.Fact.SLOT);
    }

    /**
     * 需要层可行性用的开始门（brain_v3_target §2.4，M1-c）：已在跑，或此刻开始得了（没被打断表挂起 ∧ always ∧ 资源空闲 ∧ when）。参数 = 换到这个需要时
     * 会被门控挂起的技能实例：它们的占用来源当作已放下——切换本身就放下它们，不该反过来挡切换（否则在吃的兵永远判不出"放下这口能逃"，承诺锁无从比较）。
     * 让给这一条的可让位载体（SkillClaims yield 行，R6-2）同样当作放下，连同它的续做事实。只看不动：不跑准备、不更新打断表。
     */
    public java.util.function.Predicate<Set<Skill>> start(String id) {
        SkillClaims.Plan pl = plan(id);
        FightStyle style = attacks.get(id);
        return pl == null ? null : released -> canStart(pl, released, requested(pl, style));
    }

    private boolean canStart(SkillClaims.Plan pl, Set<Skill> released, Set<Resource> requested) {
        if (pl.running(facts)) return true;
        Decl d = pl.decl();
        if (held(d)) return false;
        SkillClaims.Facts f = without(released, d);
        return d.always().eval(f) && pl.derived(f, requested);
    }

    /** 事实视图：released 里技能实例（按 underlying 认）的占用来源、让给 d 的载体（SkillClaims.yielded）记为假，其余照读 */
    private SkillClaims.Facts without(Set<Skill> released, Decl d) {
        Set<SkillClaims.Fact> off = SkillClaims.yielded(d, facts);
        if (!released.isEmpty()) {
            for (Map.Entry<String, ? extends Skill> e : skills.entrySet())
                if (released.contains(e.getValue().underlying()))
                    for (SkillClaims.Holds h : SkillClaims.holdsOf(e.getKey())) off.add(h.fact());
        }
        return off.isEmpty() ? facts : view(x -> !off.contains(x) && facts.is(x));
    }

    /** 判门（更新打断表状态，不跑准备） */
    public boolean open(String id) {
        SkillClaims.Plan pl = plan(id);
        return pl == null || evaluate(pl, attacks.get(id));
    }

    /** 只看不动：用当前的挂起状态判门（日志、对照用，不更新打断表、不跑准备） */
    public boolean peek(Decl d) {
        return peek(d.id());
    }

    public boolean peek(String id) {
        SkillClaims.Plan pl = plan(id);
        return pl != null && pl.gate(facts, held(pl.decl()), requested(pl, attacks.get(id)));
    }

    /** 这一条此刻被打断表挂起着（不更新） */
    public boolean suspended(String id) {
        SkillClaims.Plan pl = plan(id);
        return pl != null && held(pl.decl());
    }

    /** ，除 except 这些技能键外有没有谁持有 r（外部回读：鞘翅接网、俯冲交接） */
    public boolean anyHolds(Resource r, String... except) {
        Set<String> skip = new HashSet<>();
        for (String s : except) if (s != null) skip.add(s);
        return SkillClaims.anyHolds(r, facts, skip);
    }

    /** 持有 r 的技能键（含宿主事实），没人持有为 null；只读（M0 探针） */
    public String holder(Resource r) {
        return SkillClaims.holder(r, facts);
    }

    // ---- 推进契约（x1 §4 第 4 步）----

    /** 判卡死后在原地停挂的 tick（离开那一格即解除）；硬结束后复查还占不占的 tick（只靠跑过维持的占用要 2 tick 才落） */
    public static final int BENCH = 200, ESCALATE = 3;
    /**
     * MOVE 信号：自上次推进起身体水平位移超过这么多格，或脚高越出上次水平推进以来到过的高度范围这么多格（垫柱往上、挖井往下算推进；
     * 原地连跳在同一个高度范围里来回不算——作者 11-20 录像 D 拿着鞘翅原地跳了 260 tick，三维位移每跳都重置计时，看门狗一直不报）
     */
    public static final double MOVE_EPS = 0.1;

    /** 一次判卡死：技能键、当时持有的资源、无推进的 tick 数、位置与方块键（Moves.pack）、判定 tick */
    public record Stall(String skill, Set<Resource> resources, long ticks, io.github.noncontextual.playerecho.brain.core.Vec3 at, long block, long tick) {}

    /** 本 tick 的推进结果：新判的卡死；硬结束后仍占着的技能键（null = 没有，宿主据此重建大脑） */
    public record Watched(List<Stall> stalls, String stuck) {}

    private static final class Watch {
        io.github.noncontextual.playerecho.brain.core.Vec3 at;
        /** 上次水平推进以来脚到过的最低 / 最高 */
        double lo, hi;
        long since, step;
        int useTicks, invVersion, selected;
    }

    private Map<String, ? extends Skill> skills = Map.of();
    private final Map<String, Watch> watches = new HashMap<>();
    /** 停挂：技能键 → {方块键, 到期 tick} */
    private final Map<String, long[]> bench = new HashMap<>();
    /** 硬结束过、待复查：技能键 → 判卡死的 tick */
    private final Map<String, Long> ended = new HashMap<>();
    private final Map<String, Integer> stallCount = new HashMap<>();
    private final List<Stall> stallLog = new ArrayList<>();

    /** 技能实例（技能键 → 实例，同 SkillLayout.Parts）：推进契约读 STEP、调 forceEnd */
    public SkillGates skills(Map<String, ? extends Skill> skills) {
        this.skills = new HashMap<>(skills);
        return this;
    }

    /** 这个技能键此刻在原地停挂（宿主接到它的每个挂载上：为真的 tick 不跑）；离开那一格或到期即解除 */
    public boolean benched(String skill, io.github.noncontextual.playerecho.brain.core.Snapshot s) {
        long[] b = bench.get(skill);
        if (b == null) return false;
        if (s.tick < b[1] && block(s.self.pos) == b[0]) return true;
        bench.remove(skill);
        return false;
    }

    /** 判过几次卡死（GameTest、单测） */
    public int stalls(String skill) {
        return stallCount.getOrDefault(skill, 0);
    }

    /** 最近的判卡死（至多 32 条，旧的在前） */
    public List<Stall> stallLog() {
        return Collections.unmodifiableList(stallLog);
    }

    public static long block(io.github.noncontextual.playerecho.brain.core.Vec3 at) {
        return io.github.noncontextual.playerecho.brain.control.nav.Moves.pack((int) Math.floor(at.x()), (int) Math.floor(at.y()), (int) Math.floor(at.z()));
    }

    /**
     * 每个决策 tick 技能跑完后调一次（宿主的 flush）：每个有 progress 行的技能，持有 LEGS / CARRIER 且没被打断表挂起时计无推进的 tick
     * （按快照 tick 算，LOD 跳过的 tick 也算进去）；声明的信号有一个变了就重新起算。到上限 → 判卡死：forceEnd、停挂、记一条
     */
    public Watched watch(io.github.noncontextual.playerecho.brain.core.Snapshot s) {
        String stuck = null;
        for (var it = ended.entrySet().iterator(); it.hasNext(); ) {
            var e = it.next();
            if (s.tick - e.getValue() < ESCALATE) continue;
            it.remove();
            // 离开了那一格的不算没放下：那是新的局面，占用可能是重新开始的
            if (!SkillClaims.heldBody(e.getKey(), facts).isEmpty() && bench.containsKey(e.getKey()) && benched(e.getKey(), s)) stuck = e.getKey();
        }
        List<Stall> fresh = List.of();
        for (SkillClaims.Progress pr : SkillClaims.progress().values()) {
            String k = pr.skill();
            Set<Resource> held = !ended.containsKey(k) ? SkillClaims.heldBody(k, facts) : Set.of();
            if (held.isEmpty() || suspendedSkill(k)) {
                watches.remove(k);
                continue;
            }
            Skill sk = skills.get(k);
            long step = sk == null ? 0 : sk.progress();
            Watch w = watches.get(k);
            if (w == null || progressed(pr, w, s, step)) {
                double y = s.self.pos.y();
                if (w == null || io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(s.self.pos, w.at) > MOVE_EPS) {
                    if (w == null) watches.put(k, w = new Watch());
                    w.lo = w.hi = y;
                } else {
                    w.lo = Math.min(w.lo, y);
                    w.hi = Math.max(w.hi, y);
                }
                w.at = s.self.pos; w.since = s.tick; w.step = step; w.useTicks = s.self.useTicks; w.invVersion = s.inv.version; w.selected = s.inv.selected;
                continue;
            }
            if (s.tick - w.since < pr.limit()) continue;
            Stall st = new Stall(k, held, s.tick - w.since, s.self.pos, block(s.self.pos), s.tick);
            watches.remove(k);
            if (sk != null) sk.forceEnd(s);
            bench.put(k, new long[]{st.block(), s.tick + BENCH});
            ended.put(k, s.tick);
            stallCount.merge(k, 1, Integer::sum);
            if (stallLog.size() >= 32) stallLog.remove(0);
            stallLog.add(st);
            if (fresh.isEmpty()) fresh = new ArrayList<>();
            fresh.add(st);
        }
        return new Watched(fresh, stuck);
    }

    private static boolean progressed(SkillClaims.Progress pr, Watch w, io.github.noncontextual.playerecho.brain.core.Snapshot s, long step) {
        for (SkillClaims.Signal g : pr.signals()) {
            boolean on = switch (g) {
                case MOVE -> io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(s.self.pos, w.at) > MOVE_EPS || s.self.pos.y() > w.hi + MOVE_EPS || s.self.pos.y() < w.lo - MOVE_EPS;
                // 真的在往下吃 / 拉：使用时长超过上次记录才算；每 tick 重按（时长在 0 / 1 跳）不算（11-05 实机 Umbra 解饿进食重按循环 4 分钟没被判卡死）
                case USE -> s.self.usingItem && s.self.useTicks > w.useTicks;
                case INV -> s.inv.version != w.invVersion || s.inv.selected != w.selected;
                case STEP -> step != w.step;
            };
            if (on) return true;
        }
        return false;
    }

    private boolean suspendedSkill(String skill) {
        for (Decl d : SkillClaims.declsOf(skill)) if (held(d)) return true;
        return false;
    }

    private boolean evaluate(SkillClaims.Plan pl, FightStyle style) {
        Set<Resource> request = requested(pl, style);
        return pl.gate(facts, suspend(pl, request), request);
    }

    /** W5R-D1、W5R-D2（waves/W5.md） */
    private boolean held(Decl d) {
        return held(d, null);
    }

    private boolean held(Decl d, Set<Decl> seen) {
        boolean[][] s = state.get(d);
        if (s == null) return false;
        SkillClaims.Plan pl = null;
        for (int i = 0; i < s[1].length; i++) {
            if (!s[1][i]) continue;
            if (seen == null) seen = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
            if (!seen.add(d)) return false;
            if (pl == null) pl = SkillClaims.plan(d);
            if (on(pl, i, seen, requested(pl, null))) return true;
            seen.remove(d);
        }
        return false;
    }

    /** W5R-D2（waves/W5.md） */
    private boolean on(SkillClaims.Plan pl, int i, Set<Decl> seen, Set<Resource> request) {
        if (!pl.triggered(i, facts, request)) return false;
        Decl p = SkillClaims.of(pl.rows().get(i).preempting());
        return p == null || !held(p, seen);
    }

    /** 打断表执行器：更新这一条的每一行，返回此刻是否挂起 */
    private boolean suspend(SkillClaims.Plan pl, Set<Resource> request) {
        var rows = pl.rows();
        if (rows.isEmpty()) return false;
        boolean[][] s = state.computeIfAbsent(pl.decl(), k -> new boolean[2][rows.size()]);
        boolean running = pl.running(facts), any = false;
        for (int i = 0; i < rows.size(); i++) {
            boolean on = on(pl, i, null, request);
            if (!on) s[1][i] = false;
            else if (!s[0][i] && running) {
                Interrupt r = rows.get(i);
                if (preemptLog != null) preemptLog.accept(r.holder(), r.preempting(), r.fate().name());
                if (r.fate() == Fate.SUSPEND) s[1][i] = true;
                else {
                    Runnable a = abort.get(r.holder());
                    if (a != null) a.run();
                }
            }
            s[0][i] = on;
            any |= s[1][i];
        }
        return any;
    }
}
