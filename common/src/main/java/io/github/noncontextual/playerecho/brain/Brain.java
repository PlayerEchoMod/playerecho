package io.github.noncontextual.playerecho.brain;

import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Aim;
import io.github.noncontextual.playerecho.brain.core.DebugCat;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.Arbiter;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.MountRole;
import io.github.noncontextual.playerecho.brain.core.Need;
import io.github.noncontextual.playerecho.brain.core.NeedLayer;
import io.github.noncontextual.playerecho.brain.core.NeedTransitions;
import io.github.noncontextual.playerecho.brain.core.SituationTags;
import io.github.noncontextual.playerecho.brain.core.SituationLayer;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.StyleDrift;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.skill.ActionBook;
import io.github.noncontextual.playerecho.brain.skill.Continuation;
import io.github.noncontextual.playerecho.brain.skill.Skill;
import io.github.noncontextual.playerecho.brain.skill.style.FightStyle;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.melee.AimTrack;

import java.util.ArrayList;
import java.util.List;
import io.github.noncontextual.playerecho.brain.core.Prof;

/** 每兵一份（docs/SKILLS.md §2.2）。宿主给的技能常驻运行，产出的 Intent 经仲裁后由宿主写进输入层。宿主的暂存输入也经 flush 提交给仲裁器 */
public final class Brain implements IntentSink {
    private io.github.noncontextual.playerecho.brain.skill.core2.Planner planner;
    private boolean planning;
    private long localNs;
    BrainHost host;
    Snapshot snap = new Snapshot();
    /** MT-0 每兵的带键缓冲区（perf_mt.md §3.2）；salt 由 BrainSystem.add 按 UUID 定 */
    final io.github.noncontextual.playerecho.brain.mt.MtBuffer mt = new io.github.noncontextual.playerecho.brain.mt.MtBuffer(0);
    Arbiter arbiter = new Arbiter();
    private SituationLayer situations = new SituationLayer();
    /** 需要层（brain_model §9）：门控关时只观察，结果只进快照与剖析统计 */
    private NeedLayer needs = new NeedLayer();
    /*
     * 需要门控 + v3 主技能选择与续做（brain_model §10 N2、brain_v3_target §2.5–2.6、v3_contracts §1.5 / §6）是唯一路径：当前需要下声明了 serves() 的候选
     * 只有选中的主技能跑，其余需要类技能只凭续做（continues ≠ NONE）跑到释放；没有声明候选的需要按挂载角色门控。needGate / v3Select 回退开关 AG1128 R5 删
     */
    private CandidateSets candidates = new CandidateSets(List.of());
    private ActionBook actions = new ActionBook(this::availableItem);
    private final java.util.IdentityHashMap<Skill, Integer> actionMount = new java.util.IdentityHashMap<>();
    private static final java.util.Set<Skill.Resource> ALL = java.util.Collections.unmodifiableSet(java.util.EnumSet.allOf(Skill.Resource.class));
    private final java.util.function.Predicate<Skill> shares = this::canShare;
    private Skill parallel;
    private int steering = -1;
    private final List<List<Skill>> mounted = new ArrayList<>();
    /** 下标同 runs：这个挂载给出声明过的候选（它的做法声明服务挂载角色的某个需要；锤列逃生位这类角色与声明不一致的仍按角色门控） */
    private final java.util.BitSet declared = new java.util.BitSet();
    /** 上一 tick 各挂载门的结果：候选可行性只读它，不再求一遍门（门里有副作用）；建脑时全开 */
    private final java.util.BitSet sharedMount = new java.util.BitSet();
    private final java.util.BitSet gateOpen = new java.util.BitSet();
    /** 本 tick 当前需要的主技能（underlying）；null = 该需要没有可行的声明候选 */
    io.github.noncontextual.playerecho.brain.skill.Skill primary;
    /** 主技能选择的每兵独立随机流（v3.1 §2.5：不从全局流抽） */
    private final io.github.noncontextual.playerecho.brain.core.Rng selectRng;
    /** 承诺锁被超过、不再凭承诺续做的技能：overcome 时记，承诺归 0 或回到它服务的需要时清 */
    private final java.util.Set<io.github.noncontextual.playerecho.brain.skill.Skill> broken = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
    /** 场景 (d) 撤销接管：本段致死预测里被撤销的技能，条件不再成立时清 */
    private final java.util.Set<io.github.noncontextual.playerecho.brain.skill.Skill> revoked = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
    /** 正在跑技能的大脑（服务端单线程逐兵跑）：调试日志读名字 */
    private static Brain ticking;

    /** 调试日志用：正在跑的这名兵的名字（不在大脑 tick 里时为 "-"） */
    public static String tickingName() {
        Brain b = ticking;
        return b == null ? "-" : b.host.name();
    }
    /** 致死预测的标签位（v3.1 §2.3 起 lethalFallPredicted，之前 voidOrLethalFall） */
    private static final long LETHAL = lethalBit();
    /** 情境 outOfScope 的位与它那一行的保持（situations.json，一处定义）：归队原因升级读（escalate，fix-designs R3-9） */
    private static final int OUT_OF_SCOPE_ROW = io.github.noncontextual.playerecho.brain.core.Situations.id("outOfScope");
    private static final long OUT_OF_SCOPE = 1L << OUT_OF_SCOPE_ROW;
    private static final int OUT_OF_SCOPE_HOLD = io.github.noncontextual.playerecho.brain.core.Situations.rows().get(OUT_OF_SCOPE_ROW).hold();
    private final NeedLayer.Feasibility feasibility = new NeedLayer.Feasibility() {
        public String infeasible(Need n) {
            return Brain.this.infeasible(n);
        }

        public long againAt(Need n) {
            return againAt;
        }
    };
    /** 上一次 infeasible 判不可行时的「何时再可行」（M1-c；-1 = 不知道） */
    long againAt = -1;
    /** 0.8.0 part 7 战中风格漂移（宿主给习惯时才有） */
    private StyleDrift drift = new StyleDrift();
    /** GameTest 钩子（AC-X1-8）：对 (宿主, 技能 id) 返回 true 时，这个技能这一 tick 开跑前抛异常（模拟技能出错）；null = 关 */
    public static volatile java.util.function.BiPredicate<BrainHost, String> faultHook;
    /** 调试（-Dplayerecho.debug）：需要切换时与每 20 tick 交出 (兵名, 快照, 附加段)，由 BrainSystem 打 [need-u]；null = 关 */
    public static volatile NeedLog needLog;

    /** [need-u] 行的输出：extra = 附在行尾的诊断段（空串 = 无） */
    @FunctionalInterface
    public interface NeedLog {
        void log(String unit, Snapshot s, String extra);
    }
    /** 诊断（fix-designs R4-8，-Dplayerecho.debug）：每决策 tick 仲裁后交出 (宿主, 大脑)，由宿主判要不要打 [slot-sit]（读 needAge / mountLine）；null = 关 */
    public static volatile java.util.function.BiConsumer<BrainHost, Brain> slotSitLog;
    /** GameTest 探针（AC-DRIFT-1）：每 tick 情境层用的回血线与习惯原值 */
    public static java.util.function.BiConsumer<Double, Double> healProbe;
    final List<SkillRun> runs = new ArrayList<>();
    final List<SkillContext> contexts = new ArrayList<>();
    private final List<DraftMount> draftMounts = new ArrayList<>();
    private int aimMount = -1;
    /** 各技能的挂载门（null = 常开） */
    private final List<java.util.function.BooleanSupplier> gates = new ArrayList<>();
    /** 各挂载的角色（下标同 runs；null = 未标注）：不一致率统计与 N2 门控 */
    private final List<MountRole> roles = new ArrayList<>();
    private final List<java.util.Set<Skill.Resource>> claims = new ArrayList<>();
    /** 各挂载声明的可行性前提（null = 无，只看技能 ready），只在门控开时用 */
    private final List<java.util.function.Predicate<Snapshot>> feasibles = new ArrayList<>();
    /** 各挂载的可行性开始门（M1-c；null = 不判），只在门控开时用 */
    private final List<java.util.function.Predicate<java.util.Set<io.github.noncontextual.playerecho.brain.skill.Skill>>> starts = new ArrayList<>();
    /** 可行性用：换到被问的需要时会被门控挂起的技能实例 */
    private final java.util.Set<io.github.noncontextual.playerecho.brain.skill.Skill> released = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
    /** 本 tick 已计过不一致率的挂载（一个挂载多捆授予只计一次） */
    private final java.util.BitSet counted = new java.util.BitSet();
    /** 门控挂起中的挂载（下标同 runs）：只在进入挂起那一 tick 调 suspend */
    private final java.util.BitSet suspended = new java.util.BitSet();
    /** 本 tick 各挂载报的承诺（下标同 runs；N3 §2.2）；界面连续开着的 tick 数（原子锁） */
    private double[] commit = new double[0];
    private int screenTicks;
    /** 原子锁（brain_model §3、v2 §8）：背包事务 = 原子完成或 ≤ 2 tick；界面开着的头这么多 tick 承诺记 1 */
    static final int ATOM_LOCK = 2;
    private final List<Intent> intents = new ArrayList<>();
    /** 提前把要用的物品换到快捷栏 */
    public final BrainFetch fetching = new BrainFetch(this);
    final io.github.noncontextual.playerecho.brain.core.IntentOwner prefetchOwner = new io.github.noncontextual.playerecho.brain.core.IntentOwner() {
        public io.github.noncontextual.playerecho.brain.core.Band band() {
            return io.github.noncontextual.playerecho.brain.core.Band.BASELINE;
        }

        public int regOrder() {
            return Integer.MAX_VALUE;
        }

        public void denied(Intent intent) {}

        public String toString() {
            return "prefetch";
        }
    };
    /** 本 tick 分到通道的技能 id（每捆一条），汇总用 */
    final List<String> grants = new ArrayList<>();
    /** 本 tick 被拒的捆数 */
    int denied;
    /** 状态画像（StateProf）：本 tick 各段纳秒，下标同 StateProf.STAGES；记录器关着时不填 */
    final long[] stageNs = new long[StateProf.STAGES.length];
    /** 出手槽（engage 的 MainSlot，挂载时认出；没有为 null）：状态画像读运行中的候选键 */
    private io.github.noncontextual.playerecho.brain.skill.melee.MainSlot mainSlot;
    /** 锤打法的决策点（EngageSlot，挂载时认出；没有为 null）：状态画像读有没有空战技能在跑 */
    private io.github.noncontextual.playerecho.brain.skill.mace.EngageSlot engageSlot;
    /** LOD 错峰相位 0..3，按 id 定 */
    int phase;
    private boolean decided;
    /** 轻档的决策侧条件（perf_1106 P2）：上一次决策结束时按 restful 算，跳过的 tick 里不变 */
    private boolean restful;
    private final java.util.Set<io.github.noncontextual.playerecho.brain.skill.Skill> servingSkills = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
    /** 上一 tick 仲裁摘要（写进下一 tick 快照的 compose 视图） */
    private boolean lastMoveHigh, lastEscape, lastMelee; // EM1128-T1：lastMelee
    /** 上一次决策授予了 SkillRun 的 ESCAPE 以上的捆：远档不跳（skip） */
    private boolean lastEscapeSkill;

    /** 本兵的通用失败记忆（atoms_framework §7.1）：由宿主单位持有（与 Navigator 同一份），跨 replace 保留 */
    private final io.github.noncontextual.playerecho.brain.core.AtomFailMemory atomFails;

    public Brain(BrainHost host) {
        this(host, new io.github.noncontextual.playerecho.brain.core.AtomFailMemory());
    }

    public Brain(BrainHost host, io.github.noncontextual.playerecho.brain.core.AtomFailMemory atomFails) {
        this.atomFails = atomFails;
        this.host = host;
        selectRng = CandidateSets.stream(CandidateSets.seed(host.name()));
        for (BrainHost.Mount m : host.skills()) add(m);
        buildCandidates();
    }

    void replace(BrainHost next) {
        planner = null;
        planning = false;
        host = next;
        // Hosts populate different views; no specialized snapshot or decision history crosses the boundary.
        snap = new Snapshot();
        arbiter = new Arbiter();
        situations = new SituationLayer();
        needs = new NeedLayer();
        drift = new StyleDrift();
        runs.clear();
        fetching.fetches.clear();
        fetching.fetchRetryAt.clear();
        fetching.fetchFails.clear();
        fetching.prefetch = null;
        fetching.fetchAvoid.clear();
        fetching.fetchSeen.clear();
        suspended.clear();
        screenTicks = 0;
        contexts.clear();
        mounted.clear();
        actionMount.clear();
        parallel = null;
        steering = -1;
        actions = new ActionBook(this::availableItem);
        draftMounts.clear();
        aimMount = -1;
        gates.clear();
        roles.clear();
        claims.clear();
        feasibles.clear();
        starts.clear();
        decided = false;
        restful = false;
        lastLock = false;
        attnPeriod = 1;
        primary = null;
        broken.clear();
        revoked.clear();
        mainSlot = null;
        engageSlot = null;
        for (BrainHost.Mount m : host.skills()) add(m);
        buildCandidates();
    }

    private void add(BrainHost.Mount m) {
        var purpose = m.skill().purposes().isEmpty() ? null : m.skill().purposes().iterator().next();
        runs.add(new SkillRun(m.skill(), purpose, m.band(), runs.size(), 0, null));
        if (mainSlot == null && m.skill().underlying() instanceof io.github.noncontextual.playerecho.brain.skill.melee.MainSlot s) mainSlot = s;
        if (engageSlot == null && m.skill().underlying() instanceof io.github.noncontextual.playerecho.brain.skill.mace.EngageSlot e) engageSlot = e;
        if (m.skill().underlying() instanceof AimTrack) aimMount = contexts.size();
        contexts.add(new SkillContext(snap, m.prof(), m.habit(), purpose, m.rng(), 0, atomFails, actions));
        if (m.skill().drafts()) draftMounts.add(new DraftMount(runs.getLast(), contexts.getLast()));
        gates.add(m.gate());
        roles.add(m.role());
        claims.add(m.claims());
        feasibles.add(m.feasible());
        starts.add(m.start());
    }

    /**
     * 候选集（v3_contracts §1.5）：NEED 挂载给出的做法（Skill.techniques()，M5-A）里声明服务该挂载某个需要的进候选，
     * 同一做法挂几处合成一条（任一处可行即可行）。可行 = 上一 tick 挂载门开着 ∧ 可行性前提（挂载的物品前提只管技能本身，做法自管手段）∧ feasible
     * ∧ 开始门（同需要的其他候选会被放下，它们与它们所在挂载的占用不算挡）；只看不动
     */
    private void buildCandidates() {
        var registered = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<Skill, Boolean>());
        var offered = new java.util.IdentityHashMap<Skill, List<Skill>>();
        for (int i = 0; i < runs.size(); i++) {
            Skill owner = runs.get(i).skill.underlying();
            List<Skill> entries = offered.computeIfAbsent(owner, k -> List.copyOf(k.techniques()));
            mounted.add(entries);
            if (roles.get(i) == MountRole.POSTURE) actionMount.putIfAbsent(owner, i);
            if (registered.add(owner)) owner.registerActions(contexts.get(i));
            for (Skill k : entries) if (registered.add(k)) k.registerActions(contexts.get(i));
        }
        actions.seal();
        declared.clear();
        gateOpen.clear();
        gateOpen.set(0, runs.size());
        sharedMount.clear();
        var firstMount = new java.util.IdentityHashMap<Skill, Integer>();
        for (int i = 0; i < runs.size(); i++) {
            Integer first = firstMount.put(runs.get(i).skill.underlying(), i);
            if (first != null) {
                sharedMount.set(first);
                sharedMount.set(i);
            }
        }
        java.util.Map<io.github.noncontextual.playerecho.brain.skill.Skill, List<Integer>> by = new java.util.IdentityHashMap<>();
        List<io.github.noncontextual.playerecho.brain.skill.Skill> order = new ArrayList<>();
        java.util.Map<Need, java.util.Set<io.github.noncontextual.playerecho.brain.skill.Skill>> rivals = new java.util.EnumMap<>(Need.class);
        for (int i = 0; i < runs.size(); i++) {
            MountRole role = roles.get(i);
            if (role == null || role.kind() != MountRole.Kind.NEED) continue;
            io.github.noncontextual.playerecho.brain.skill.Skill mount = runs.get(i).skill.underlying();
            // 宿主还给出这个挂载角色之外的需要的做法（EngageSlot 的锤打法服务打、挂在逃生位）时，它的占用可能是那个需要的（空战宏），
            // 换主技能不会放下：不算同需要的对手（fix-designs R6-5；否则直飞等候选在锤宏持有载体时被判可行）
            boolean foreign = false;
            for (io.github.noncontextual.playerecho.brain.skill.Skill k : offers(i))
                for (Need m : Need.values()) if (k.servesNeed(m) && !role.serves(m)) foreign = true;
            for (io.github.noncontextual.playerecho.brain.skill.Skill k : offers(i)) {
                boolean any = false;
                for (Need n : role.needs()) {
                    if (!k.servesNeed(n)) continue;
                    any = true;
                    var set = rivals.computeIfAbsent(n, x -> java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>()));
                    set.add(k);
                    if (!foreign) set.add(mount);
                }
                if (!any) continue;
                declared.set(i);
                if (!by.containsKey(k)) order.add(k);
                by.computeIfAbsent(k, x -> new ArrayList<>()).add(i);
            }
        }
        List<CandidateSets.Entry> entries = new ArrayList<>();
        for (io.github.noncontextual.playerecho.brain.skill.Skill k : order) {
            List<Integer> at = by.get(k);
            int first = at.get(0);
            actionMount.put(k, first);
            java.util.Set<io.github.noncontextual.playerecho.brain.skill.Skill> others = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
            for (var e : rivals.entrySet()) if (k.servesNeed(e.getKey())) others.addAll(e.getValue());
            io.github.noncontextual.playerecho.brain.skill.Skill owner = k == runs.get(first).skill.underlying() ? runs.get(first).skill : k;
            entries.add(new CandidateSets.Entry(k, contexts.get(first).habit, () -> {
                // 求值顺序、短路同改前（门关着就不问可行性）；needLog 开时顺手记下没过的那一关（IDLE1210 诊断，不多调一次）
                String miss = null;
                for (int i : at) {
                    // A draw claimed LOOK and LEGS last tick. Check what would be free now before ruling out a switch.
                    if (!gateOpen.get(i) && !(snap.host.shots != null && primary instanceof FightStyle.Shooting
                            && (k instanceof FightStyle.Walking || k instanceof FightStyle.Shooting)
                            && starts.get(i) != null && starts.get(i).test(java.util.Set.of()))) {
                        if (needLog != null) miss = "gate:m" + i;
                        continue;
                    }
                    String r = offerWhy(i, k, others, snap.need, false);
                    if (r == null) return true;
                    if (needLog != null) miss = r + ":m" + i;
                }
                if (needLog != null) whyNot.put(k, miss);
                return false;
            }, () -> owner.commitment(contexts.get(first)), () -> k.holdsSelection(contexts.get(first)),
                    () -> k.value(contexts.get(first))));
        }
        candidates = new CandidateSets(entries);
    }

    /** COMPOSE1227 */
    private List<io.github.noncontextual.playerecho.brain.skill.Skill> offers(int i) {
        return mounted.get(i);
    }

    /** 挂载 i 给出的做法里有声明了某个需要的（serves() / servesNeed，任一需要）：声明过的技能只为它声明的需要算可行（R5-7） */
    private boolean declaresAny(int i) {
        for (io.github.noncontextual.playerecho.brain.skill.Skill k : offers(i))
            for (Need m : Need.values()) if (k.servesNeed(m)) return true;
        return false;
    }

    /** 挂载 i 给出了服务 n 的声明做法 */
    private boolean declaredFor(int i, Need n) {
        if (!declared.get(i)) return false;
        for (io.github.noncontextual.playerecho.brain.skill.Skill k : offers(i)) if (k.servesNeed(n)) return true;
        return false;
    }

    /**
     * 挂载 i 给出的做法 k 此刻为需要 n 可行（不看挂载门）：挂载的物品前提只管技能本身，宿主里的做法自管手段；开始门放过 rivals 的占用。
     * 按需要问（C5，Skill.feasible(c, n)）：候选集抽签时 n = 当前需要（choose 只为 snap.need 抽），需要层问可行性时 n = 被问的需要
     */
    private boolean offerFeasible(int i, io.github.noncontextual.playerecho.brain.skill.Skill k, java.util.Set<io.github.noncontextual.playerecho.brain.skill.Skill> rivals, Need n) {
        return offerWhy(i, k, rivals, n, false) == null;
    }

    /** offerFeasible 的同一组判据、同一顺序与短路，返回没过的那一项（pre = 挂载前提、feasible = 技能自报、start = 开始门），全过为 null */
    private String offerWhy(int i, io.github.noncontextual.playerecho.brain.skill.Skill k, java.util.Set<io.github.noncontextual.playerecho.brain.skill.Skill> rivals, Need n, boolean sharing) {
        boolean hosted = k != runs.get(i).skill.underlying();
        java.util.function.Predicate<Snapshot> f = feasibles.get(i);
        var st = starts.get(i);
        if (!(hosted || f == null || f.test(snap))) return "pre";
        if (!(sharing ? k.handsFeasible(contexts.get(i)) : k.feasible(contexts.get(i), n))) return "feasible";
        if (!(st == null || k.gateOnlyStarts() || st.test(rivals))) return "start";
        return null;
    }

    /** [need-u] 诊断（IDLE1210）：需要层最近一次判 n 可行的依据（flight = 飞行持有者能响应；m&lt;i&gt; = 挂载 i，括注上一轮挂载门是关的） */
    private final java.util.Map<Need, String> feasibleBy = new java.util.EnumMap<>(Need.class);

    private String whyLine() {
        StringBuilder b = new StringBuilder();
        for (var e : whyNot.entrySet()) if (e.getValue() != null) b.append(b.length() == 0 ? " why[" : " ").append(e.getKey().id()).append('=').append(e.getValue());
        if (b.length() > 0) b.append(']');
        String by = feasibleBy.get(snap.need);
        return by == null ? b.toString() : b.append(" needBy=").append(by).toString();
    }

    /** IDLE1210：躲 / 回血下主技能持续为空的起点 tick（−1 = 不在空着）与回报门槛（tick） */
    private long noPrimarySince = -1;
    static final int NO_PRIMARY = 20;

    /** [need-u] 诊断（IDLE1210）：本 tick 抽签里有权重却不可行的候选没过的那一关；只在 needLog 开时写 */
    private final java.util.Map<io.github.noncontextual.playerecho.brain.skill.Skill, String> whyNot = new java.util.LinkedHashMap<>();

    /** GameTest 探针（AC-Q4-2 查快速重举来源）：每 tick 右键相关的申请 / 授予 / 结果、出手计划与常态举盾看的几个读数 */
    public static volatile java.util.function.BiConsumer<BrainHost, String> rProbe;

    private String mouseRLine(long tick) {
        StringBuilder b = new StringBuilder();
        java.util.List<Intent> g = arbiter.granted();
        for (Intent it : intents) if (it.has(io.github.noncontextual.playerecho.brain.core.Channel.MOUSE_R)) b.append(intentTag(it, g.contains(it))).append(' ');
        for (Intent it : g) if (it.isSynthetic() && it.has(io.github.noncontextual.playerecho.brain.core.Channel.MOUSE_R)) b.append(intentTag(it, true)).append(' ');
        b.append("out=").append(arbiter.get(io.github.noncontextual.playerecho.brain.core.Channel.MOUSE_R));
        for (Intent it : g) if (it.has(io.github.noncontextual.playerecho.brain.core.Channel.LOOK))
            b.append(" look=").append(it.owner() instanceof SkillRun r ? r.skill.id() : String.valueOf(it.owner())).append(':').append(it.band());
        for (SkillRun r : runs) if (r.plannedAttack != io.github.noncontextual.playerecho.brain.core.IntentOwner.NO_PLAN) b.append(' ').append(r.skill.id()).append("@T").append(r.plannedAttack - tick);
        Snapshot.EnemyView t = snap.target();
        b.append(String.format(java.util.Locale.ROOT, " | eng %b use %b %s ss %d", snap.fight.engage(), snap.self.usingItem, snap.self.activeItem, snap.self.sinceSwing));
        if (t != null) b.append(String.format(java.util.Locale.ROOT, " tgt d %.2f face %.2f cd %.2f vis %b", t.dist, t.facingDot, t.estCooldown, t.visible));
        return b.toString();
    }

    /** 换需要后过了多少 tick（[slot-sit] 诊断读） */
    public long needAge() {
        return snap.tick - needs.since();
    }

    /**
     * [slot-sit] 诊断（R4-8，只读）：技能实例 k 的各处挂载——角色、本 tick 挂载门、续做规则放行（allowed）、续做声明（continues）；
     * 本 tick MOUSE_L 的申请（+ 授予 / − 被拒，技能 id:档）与仲裁输出
     */
    public String mountLine(io.github.noncontextual.playerecho.brain.skill.Skill k) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < runs.size(); i++) {
            io.github.noncontextual.playerecho.brain.skill.Skill u = runs.get(i).skill.underlying();
            if (u != k.underlying()) continue;
            b.append(" m").append(i).append('=').append(roles.get(i)).append(" gate=").append(gateOpen.get(i)).append(" allowed=").append(allowed(i))
                    .append(" continues=").append(u.continues(contexts.get(i)));
        }
        b.append(" carrier=").append(carrierId()).append(" glide=").append(snap.self.gliding).append(" | L");
        java.util.List<Intent> g = arbiter.granted();
        for (Intent it : intents) if (it.has(io.github.noncontextual.playerecho.brain.core.Channel.MOUSE_L)) b.append(' ').append(lTag(it, g.contains(it)));
        for (Intent it : g) if (it.isSynthetic() && it.has(io.github.noncontextual.playerecho.brain.core.Channel.MOUSE_L)) b.append(' ').append(lTag(it, true)).append('s');
        b.append(" out=").append(arbiter.get(io.github.noncontextual.playerecho.brain.core.Channel.MOUSE_L));
        return b.toString();
    }

    private static String lTag(Intent it, boolean won) {
        return (won ? "+" : "-") + (it.owner() instanceof SkillRun r ? r.skill.id() : String.valueOf(it.owner())) + ":" + it.band();
    }

    private static String intentTag(Intent it, boolean won) {
        String id = it.owner() instanceof SkillRun r ? r.skill.id() : String.valueOf(it.owner());
        Object v = it.get(io.github.noncontextual.playerecho.brain.core.Channel.MOUSE_R);
        return (won ? "+" : "-") + id + ":" + it.band() + ":" + (v == io.github.noncontextual.playerecho.brain.core.Button.HOLD ? "H" : "R") + (it.isSynthetic() ? "s" : "") + (it.minHold ? "m" : "")
                + (it.channels().size() > 1 ? "[" + it.channels() + "]" : "");
    }

    @Override
    public void submit(Intent intent) {
        intents.add(intent);
    }

    /** docs/design/perf_parallel_decide.md §1.1–2 */
    record Prepared(HabitView habit, SituationTags.Context context, Need before, double lock,
                    long elapsed, long needNs, long draws, FrameWork work) {}

    private record DraftMount(SkillRun run, SkillContext context) {}

    record FrameWork(NeedLayer.Scoring needs, AimTrack.Frame aim, List<DraftMount> mounts, int slots) {
        FrameResult compute(boolean speculate) {
            if (needs == null) return null;
            Skill.Draft[] drafts = !speculate || mounts.isEmpty() ? null : new Skill.Draft[slots];
            for (var mount : drafts == null ? List.<DraftMount>of() : mounts) {
                long t = Prof.t0();
                try {
                    drafts[mount.run.regOrder()] = mount.run.skill.draft(mount.run, mount.context);
                } catch (io.github.noncontextual.playerecho.brain.core.MtGuard.Violation violation) {
                    throw violation;
                } catch (RuntimeException unavailable) {
                    // Failure reporting and host recovery belong to the original serial invocation.
                    if (Prof.profile) Prof.count("decision:draftUnavailable", 1);
                } finally {
                    Prof.lap("workers:skillDraft", t);
                }
            }
            return new FrameResult(needs.compute(), aim == null ? null : aim.compute(), drafts);
        }
    }

    record FrameResult(NeedLayer.Scores needs, Aim aim, Skill.Draft[] drafts) {}

    /** times：各段耗时（ns）累加进去，下标同 BrainSystem.PHASES */
    void tick(long tick, long[] times, boolean shadow) {
        finishTick(tick, times, prepareTick(tick, false), null);
    }

    Prepared prepareTick(long tick, boolean frame) {
        io.github.noncontextual.playerecho.brain.core.MtGuard.check("Brain.prepareTick");
        long start = System.nanoTime();
        long d0 = Digest.on ? io.github.noncontextual.playerecho.brain.core.Rng.DRAWS[0] : 0;
        snap.frameAim = null;
        host.snapshot(snap, tick);
        long snapshotNs = System.nanoTime() - start;
        profileSnapshot(snapshotNs);
        var prep = prepareLocal(tick, frame, snapshotNs, 0);
        return Digest.on ? new Prepared(prep.habit, prep.context, prep.before, prep.lock, prep.elapsed, prep.needNs,
                io.github.noncontextual.playerecho.brain.core.Rng.DRAWS[0] - d0, prep.work) : prep;
    }

    void profileSnapshot(long ns) {
        if (Prof.profile) Prof.prof(Prof.key("snapshot:", host.getClass().getSimpleName()), ns);
    }

    Prepared prepareStagedTick(long tick, long snapshotNs, long snapshotDraws) {
        return prepareLocal(tick, true, snapshotNs, snapshotDraws);
    }

    private Prepared prepareLocal(long tick, boolean frame, long snapshotNs, long snapshotDraws) {
        long started = System.nanoTime();
        final boolean pf = Prof.profile;
        long ps = pf ? started : 0;
        planning = false;
        if (planner != null) planner.observe(snap, host.name());
        if (snap.mace.spinDive) planning = true;
        else if (snap.host.fightPath != null) {
            if (planner == null) planner = new io.github.noncontextual.playerecho.brain.skill.core2.Planner();
            // The full drift update follows ownership selection. Read the last
            // completed observation here without sampling the same tick twice.
            if (snap.target() != null) drift.recall(snap.target());
            planning = planner.decide(snap, host.name());
            if (!planning) snap.host.fightPath = null;
        }
        if (planning) {
            var habits = host.habits();
            drift.update(snap, (int) habits.required("tier.drift"), habits.num("drift.tau", 200));
            snap.foeEhp = drift.foeEhp();
            localNs = System.nanoTime() - started;
            return new Prepared(host.habits(), null, snap.need, 0, snapshotNs + localNs, 0, snapshotDraws,
                    new FrameWork(null, null, List.of(), 0));
        }
        long plan = io.github.noncontextual.playerecho.brain.core.IntentOwner.NO_PLAN;
        for (SkillRun r : runs) {
            long t = r.plannedAttack;
            if (t != io.github.noncontextual.playerecho.brain.core.IntentOwner.NO_PLAN && t >= tick && (plan == io.github.noncontextual.playerecho.brain.core.IntentOwner.NO_PLAN || t < plan)) plan = t;
        }
        snap.compose.plannedAttack = plan;
        snap.compose.moveHigh = lastMoveHigh;
        snap.compose.escape = lastEscape;
        snap.compose.melee = lastMelee;
        snap.blowWorth = io.github.noncontextual.playerecho.brain.skill.style.NeedValue::beaten;
        SituationLayer.Thresholds th = host.thresholds();
        HabitView h = host.habits();
        if (h != null) {
            drift.update(snap, (int) h.required("tier.drift"), h.num("drift.tau", 200));
            snap.driftS = drift.s();
            snap.foeEhp = drift.foeEhp();
            snap.foes = drift;
            snap.driftK = h.num("drift.k", 0);
            th = drifted(th, snap.driftS, snap.driftK);
        }
        snap.inv.fetchTicks = io.github.noncontextual.playerecho.brain.control.Fetch.ticks(h);
        classify(snap, th, situations);
        snap.inv.healSelector = io.github.noncontextual.playerecho.brain.skill.style.NeedValue.healSelector(snap, h);
        if (pf) ps = lapFrom("brain:classify", ps);
        Need needBefore = snap.need;
        snap.steeringOnly = false;
        steering = steering();
        snap.steeringOnly = steering >= 0;
        double lock = lock();
        SituationTags.Context context = needContext(th, h);
        io.github.noncontextual.playerecho.brain.skill.style.NeedValue.fill(snap);
        FrameWork work = frame ? new FrameWork(needs.prepare(snap, context, h),
                aimMount < 0 || snap.self.firingFromSeat() ? null : AimTrack.freeze(contexts.get(aimMount)),
                snap.self.firingFromSeat() ? List.of() : draftMounts, runs.size()) : null;
        long now = System.nanoTime();
        localNs = now - started;
        return new Prepared(h, context, needBefore, lock, snapshotNs + localNs, pf ? now - ps : 0,
                snapshotDraws, work);
    }

    void finishTick(long tick, long[] times, Prepared prep, FrameResult result) {
        io.github.noncontextual.playerecho.brain.core.MtGuard.check("Brain.finishTick");
        final boolean pf = Prof.profile;
        long started = System.nanoTime(), ps = 0;
        long dStart = Digest.on ? io.github.noncontextual.playerecho.brain.core.Rng.DRAWS[0] - prep.draws : 0;
        HabitView h = prep.habit;
        double lock = prep.lock;
        fetching.collect();
        if (planning) {
            primary = parallel = null;
            steering = -1;
            snap.steeringOnly = snap.usesRocketCrossbow = false;
            snap.primaryControlsUse = true;
            snap.reservedItems = List.of();
            snap.primary = planner.inputName();
            if (!snap.combatDefendOnly) snap.fight.set(snap.primary, snap.target() != null && snap.target().inReach
                    ? Snapshot.FightView.Phase.ENGAGE : Snapshot.FightView.Phase.APPROACH);
            snap.parallel = null;
            snap.need = Need.FIGHT;
        } else {
            if (result == null) needs.update(snap, prep.context, h, tick, feasibility, lock);
            else {
                snap.frameAim = result.aim;
                needs.finish(snap, tick, feasibility, lock, result.needs);
            }
            if (needs.lastDwell() >= 0) returns(needs.previous(), snap.need, needs.cause(), tick);
            escalate(tick);
            if (needs.lastDwell() >= 0) leave(needs.previous(), snap.need, needs.cause());
            if (pf) {
                ps = System.nanoTime();
                Prof.prof("brain:needs", prep.needNs + ps - started);
            }
            // 主技能每 tick 都选（做法只在被选中时开始，M5-A）
            select(h);
            if (Digest.on) Digest.probe("pre", "d" + (io.github.noncontextual.playerecho.brain.core.Rng.DRAWS[0] - dStart) + " " + snap.need + " " + (primary == null ? "-" : primary.id()));
            // 选完再打（primary 是本 tick 的）；主技能空、该需要有声明候选且没被判不可行时附各候选权重（R4-7：可行却抽不出）
            var log = needLog;
            if (log != null && (snap.need != prep.before || tick % 20 == 0))
                log.log(host.name(), snap, primary == null && candidates.has(snap.need) && needs.infeasible(snap.need, tick) == null
                        ? " weights[" + candidates.lastWeightsLine() + "]" + whyLine() : "");
            if (pf) lapFrom("brain:select", ps);
        }
        long t1 = System.nanoTime();
        intents.clear();
        // 门控按技能实例判（同一实例可挂多处：锤列 EngageSlot 平时 / 逃生两个挂载）：任一处服务当前需要、负责身体或在做维持类的事，
        // 各处都不跳过也不 suspend。只看角色与技能自报，不再求一遍挂载门（门里有副作用）
        servingSkills.clear();
        // 主技能 + 续做规则；撤销接管的技能（场景 (d)）同一实例别处的挂载也不放行
        for (int i = 0; i < runs.size(); i++) if (allowed(i)) servingSkills.add(runs.get(i).skill.underlying());
        if (!planning) servingSkills.removeAll(revoked);
        if (pf) lapFrom("brain:serving", t1);
        ticking = this;
        if (io.github.noncontextual.playerecho.brain.core.DebugCat.HOTBAR.on) {
            io.github.noncontextual.playerecho.brain.core.HotbarCensus.current(host.name());
            io.github.noncontextual.playerecho.brain.core.HotbarCensus.sample(host.name(), tick, snap.need == Need.FIGHT, String.valueOf(snap.need), snap.inv.mainKinds);
        }
        snap.demand = fetching.demand;
        try {
            fetching.beginFrame();
            if (planning && !snap.mace.spinDive) {
                planner.play(snap, this, aimMount < 0 ? null : AimTrack.freeze(contexts.get(aimMount)));
                if (snap.fight.phase == Snapshot.FightView.Phase.APPROACH && snap.target() != null && snap.target().visible)
                    snap.host.fightPath.accept(planner, snap.target().pos);
            }
            runSkills(result == null ? null : result.drafts, result != null);
            if (!planning && !snap.self.firingFromSeat()) fetching.prefetch(h);
        } finally {
            ticking = null;
        }
        long tf = pf ? System.nanoTime() : 0;
        if (!snap.self.firingFromSeat()) host.flush(this);
        long t2 = System.nanoTime();
        if (pf) Prof.prof("brain:flush", t2 - tf);
        int before = 0;
        for (SkillRun r : runs) before -= r.deniedTicks;
        arbiter.hotbar(snap.inv.selected, host::hotbarTarget);
        arbiter.pin(snap.mainHeld(), snap.ceremony.pinMask, snap.offHeld());
        arbiter.clearing(!snap.self.firingFromSeat() && snap.target() != null && snap.target().clearTicks > 1);
        if (!planning) {
            carryLane();
            if (!snap.self.firingFromSeat()) Intent.continueUse(snap, arbiter.granted(), intents);
        }
        arbiter.resolve(tick, intents, snap.self.firingFromSeat() ? List.of() : runs, snap.self.usingItem);
        fetching.settle();
        if (io.github.noncontextual.playerecho.brain.core.DebugCat.INPUT.on) {
            StringBuilder rb = new StringBuilder();
            java.util.List<Intent> rg = arbiter.granted();
            for (Intent it : intents) {
                rb.append(' ').append(rg.contains(it) ? '+' : '-').append(it.owner() instanceof SkillRun r ? r.skill.id() : String.valueOf(it.owner())).append(':').append(it.band()).append(it.channels());
                if (!rg.contains(it) && it.denyReason != null) rb.append('(').append(it.denyReason).append(')');
            }
            rb.append(" L=").append(arbiter.get(io.github.noncontextual.playerecho.brain.core.Channel.MOUSE_L)).append(" H=").append(arbiter.get(io.github.noncontextual.playerecho.brain.core.Channel.HOTBAR));
            ModLog.LOG.info("[r3l5-arb] t{} {} need={} primary={}{}", tick, host.name(), snap.need, snap.primary, rb);
        }
        if (io.github.noncontextual.playerecho.brain.core.DebugCat.CLAIM.on)
            io.github.noncontextual.playerecho.brain.core.ClaimCensus.arb(host.name(), tick, intents, arbiter.granted(),
                    it -> it.owner() instanceof SkillRun r ? r.skill.id() : it.owner().getClass().getSimpleName());
        int pressed = pressedSlot();
        if (pressed >= 0) for (Intent it : arbiter.granted())
            if (it.owner() instanceof SkillRun r && r.regOrder() < runs.size()
                    && (it.has(io.github.noncontextual.playerecho.brain.core.Channel.MOUSE_L) || it.has(io.github.noncontextual.playerecho.brain.core.Channel.MOUSE_R)))
                fetching.note(r.regOrder(), pressed);
        if (io.github.noncontextual.playerecho.brain.core.DebugCat.HOTBAR.on) io.github.noncontextual.playerecho.brain.core.HotbarCensus.granted(host.name(), arbiter.granted());
        var fl = BrainFetch.fetchLog;
        if (fl != null && !fetching.fetches.isEmpty()) fetching.fetchGrants(fl);
        if (rProbe != null) rProbe.accept(host, mouseRLine(tick));
        var sit = slotSitLog;
        if (sit != null) sit.accept(host, this);
        denied = before;
        for (SkillRun r : runs) denied += r.deniedTicks;
        grants.clear();
        // deniedTicks 记连续被拒（§5.4），本 tick 有捆被授予才清零
        for (Intent it : arbiter.granted()) {
            if (!(it.owner() instanceof SkillRun r)) continue;
            r.deniedTicks = 0;
            grants.add(r.skill.id());
        }
        if (pf) {
            long to = System.nanoTime();
            observeNeed();
            Prof.prof("prof:observeNeed", System.nanoTime() - to);
        }
        lastMoveHigh = lastEscape = lastEscapeSkill = false;
        lastMelee = snap.fight.melee();
        if (!planning && planner != null) planner.reflex(snap);
        for (Intent it : arbiter.granted()) {
            if (it.band().value >= io.github.noncontextual.playerecho.brain.core.Band.ESCAPE.value) {
                lastEscape = true;
                if (it.owner() instanceof SkillRun) lastEscapeSkill = true;
            }
            if (it.has(io.github.noncontextual.playerecho.brain.core.Channel.MOVE_PLANAR) && it.band().value >= io.github.noncontextual.playerecho.brain.core.Band.COMMAND.value) lastMoveHigh = true;
        }
        long t3 = System.nanoTime();
        if (DebugCat.CHASE.on && snap.target() != null && snap.target().visible)
            ModLog.LOG.info("[choice] {} {} {} {} {}", host.name(), tick, localNs + t3 - started,
                    planning, snap.primary);
        if (DebugCat.REPLAY.on && snap.target() != null && snap.target().visible) recordInputs(tick);
        host.write(arbiter.granted());
        if (Digest.on) Digest.probe("post", "d" + (io.github.noncontextual.playerecho.brain.core.Rng.DRAWS[0] - dStart));
        decided = true;
        lastLock = lock > 0;
        restful = restful(lock);
        if (Prof.profile) countContact();
        long t4 = System.nanoTime();
        if (pf) {
            // arbiter 段含 prof:observeNeed（剖析自身），读表时扣掉
            Prof.prof("brain:arbiter", t3 - t2);
            Prof.prof("brain:write", t4 - t3);
        }
        times[0] += prep.elapsed + t1 - started;
        times[1] += t2 - t1;
        times[2] += t3 - t2;
        times[3] += t4 - t3;
        if (StateProf.on) {
            stageNs[0] = prep.elapsed + t1 - started;
            stageNs[1] = t2 - t1;
            stageNs[2] = t3 - t2;
            stageNs[3] = t4 - t3;
        }
    }

    private void recordInputs(long tick) {
        var row = new StringBuilder();
        for (var channel : Channel.values()) {
            var value = arbiter.get(channel);
            row.append('|').append(value instanceof Aim aim ? aim.at() : value);
        }
        ModLog.LOG.info("[hands] {} {} {} {} {} {} {} {}", host.name(), tick, snap.inv.selected,
                snap.self.attackProgress, snap.target().reachDist, snap.target().crosshair, planning, row);
    }

    private void suspend(int i, SkillRun r) {
        if (suspended.get(i)) return;
        suspended.set(i);
        r.skill.suspend(r, contexts.get(i));
    }

    /** 按挂载顺序跑技能：挂载门 → 需要门控（不放行的挂起并跳过）→ tick */
    private void runSkills(Skill.Draft[] drafts, boolean frame) {
        final boolean pf = Prof.profile;
        long gateNs = 0, skipNs = 0, preludeNs = 0, m = 0;
        long validationNs = 0, recomputeNs = 0, markedNs = 0;
        int accepted = 0, conflicts = 0, marked = 0;
        for (int i = 0; i < runs.size(); i++) {
            SkillRun r = runs.get(i);
            java.util.function.BooleanSupplier g = gates.get(i);
            if (pf) m = System.nanoTime();
            if (!available(i)) {
                if (planning) r.plannedAttack = io.github.noncontextual.playerecho.brain.core.IntentOwner.NO_PLAN;
                fetching.blocked.set(i);
                suspend(i, r);
                continue;
            }
            boolean open = g == null || g.getAsBoolean();
            if (pf) gateNs += System.nanoTime() - m;
            gateOpen.set(i, open);
            if (!open) {
                fetching.blocked.set(i);
                if (pf) Prof.prof(Prof.key("gateOff:", r.skill.id()), 0);
                if (servingSkills.contains(r.skill.underlying())) {
                    if (!suspended.get(i) && !sharedMount.get(i) && !r.skill.underlying().gateOnlyStarts() && !carrier(i))
                        suspend(i, r);
                    continue;
                }
            }
            // 同一技能实例挂在几处（Engage 决策点：逃生位 + 近战位，每 tick 按情境只在一处跑）时按实例判：任一处服务当前需要就都不跳过，
            // 否则 FIGHT 需要 + 逃生情境下决策点该在逃生位跑却被跳过、近战位的门又关着，整个决策点停摆（门控开后 ac_brain_5 指挥官 1 次出手，11-05）
            if (!servingSkills.contains(r.skill.underlying())) {
                if (pf) {
                    Prof.prof(Prof.key("gateSkip:", snap.need, ":", r.skill.id()), 0);
                    m = System.nanoTime();
                }
                suspend(i, r);
                r.skill.skipped(contexts.get(i));
                if (pf) skipNs += System.nanoTime() - m;
                continue;
            }
            suspended.clear(i);
            if (!r.skill.executionOpen()) {
                fetching.blocked.set(i);
                continue;
            }
            if (pf) m = System.nanoTime();
            boolean fetching = !snap.self.firingFromSeat() && prelude(i, r);
            if (pf) preludeNs += System.nanoTime() - m;
            if (fetching) continue;
            var fault = faultHook;
            if (fault != null && fault.test(host, r.skill.id())) throw new IllegalStateException("GameTest fault hook: " + r.skill.id());
            // 确定性探针（determinism.md §3）：抽了数或交了捆的技能记一行「技能 抽数 交捆数」，分歧 tick 里看是哪个技能先不同
            long d0 = Digest.on ? io.github.noncontextual.playerecho.brain.core.Rng.DRAWS[0] : 0;
            int i0 = intents.size();
            long s0 = Prof.t0();
            Skill.Draft work = drafts == null ? null : drafts[i];
            boolean committed = work != null && work.commit(this);
            long serial = s0;
            if (work != null && pf) {
                serial = System.nanoTime();
                validationNs += serial - s0;
                if (committed) accepted++;
                else conflicts++;
                Prof.count(Prof.key(committed ? "decision:draftCommit:" : "decision:draftConflict:", r.skill.id()), 1);
            }
            if (!committed) r.skill.tick(r, contexts.get(i), this);
            if (pf) {
                long end = committed ? serial : System.nanoTime();
                if (frame && work == null) { markedNs += end - serial; marked++; }
                else if (!committed && work != null) recomputeNs += end - serial;
                Prof.prof(Prof.key("skill:", r.skill.id()), end - s0);
            }
            if (Digest.on) {
                long d = io.github.noncontextual.playerecho.brain.core.Rng.DRAWS[0] - d0;
                if (d != 0 || intents.size() != i0) Digest.probe("k", r.skill.id() + " d" + d + " i" + (intents.size() - i0));
            }
        }
        if (pf) {
            Prof.prof("brain:gates", gateNs);
            Prof.prof("brain:gateSkip", skipNs);
            Prof.prof("brain:prelude", preludeNs);
            if (frame) {
                Prof.prof("sys:decisionValidate", validationNs);
                Prof.prof("sys:decisionRecompute", recomputeNs);
                Prof.prof("sys:decisionMarkedSkill", markedNs);
                Prof.count("decision:draftCommit", accepted);
                Prof.count("decision:draftConflict", conflicts);
                Prof.count("decision:serialMarked", marked);
            }
        }
    }

    /** 剖析：from 起到现在记到 key，返回现在（下一段的起点） */
    private static long lapFrom(String key, long from) {
        long now = System.nanoTime();
        Prof.prof(key, now - from);
        return now;
    }

    /**
     * 统一前奏（hotbar_v2 §1 §2「选中的招式物品在背包 → 先取物再出手；取物算这个招式的前奏」）：挂载 i 这一 tick 要跑、它报的招式物品
     * （Skill.moveItem）只在背包主区 → 交一笔取物（Fetch，目标格 LoadoutPlan.target），申请方就是这个挂载（仲裁与占用都算它自己的续做），
     * 这一 tick 不跑技能本身；取完下一 tick 物品已在快捷栏，技能照常按快捷栏出手。取物没做成下一 tick 换格再取，连续 FETCH_FAILS 次没做成才 FETCH_RETRY tick 内不再取（技能照常跑）；
     * 重试时先避开上一笔换到的那一格（11-07 实机 TODO 4zal：Wraith 解饿的取物目标是快捷栏 6 的三叉戟格，22 次背包转储里 6 格始终没换成食物；
     * 选中格正好是 6、目标落到 5 / 4 的那几次食物上了快捷栏。没做成的原因由 [fetch] 调试行记下）。
     * 返回 true = 这一 tick 在取物
     */
    private boolean prelude(int i, SkillRun r) {
        SkillContext c = contexts.get(i);
        String sel = r.skill.underlying().moveItem(c);
        io.github.noncontextual.playerecho.brain.control.Fetch f = fetching.fetches.get(i);
        if (f != null && !f.why().equals(sel)) {
            fetching.fetches.remove(i);
            f = null;
        }
        if (sel == null) fetching.fetchAvoid.remove(i);
        if (sel == null) return false;
        fetching.note(i, snap.inv.where(sel).slot());
        if (!snap.inv.where(sel).pack()) return false;
        String blocked = fetchBlock(i, sel);
        if (blocked != null) {
            if (io.github.noncontextual.playerecho.brain.core.DebugCat.HOTBAR.on)
                io.github.noncontextual.playerecho.brain.core.HotbarCensus.block(blocked);
            return false;
        }
        if (f == null) {
            f = io.github.noncontextual.playerecho.brain.control.Fetch.toHotbar(snap, sel, c.habit, null, fetching.fetchAvoid.getOrDefault(i, -1));
            if (f == null) return false;
            fetching.fetches.put(i, f);
            fetching.issued.set(i);
            var log = BrainFetch.fetchLog;
            if (log != null) log.accept(host, r.skill.id() + " " + sel + " " + f.from() + "->" + f.to() + " issued selected=" + snap.inv.selected + " avoid=" + fetching.fetchAvoid.getOrDefault(i, -1));
            if (Prof.profile) Prof.prof(Prof.key("fetch:", r.skill.id(), ":", sel), 0);
        }
        submit(f.intent(r));
        return true;
    }

    private boolean availableItem(Skill skill, String selector) {
        if (selector == null || snap.inv.slotOf(selector) >= 0 || !snap.inv.where(selector).pack()) return true;
        var index = actionMount.get(skill);
        return index == null || fetchBlock(index, selector) == null;
    }

    private String fetchBlock(int i, String selector) {
        if (snap.tick < fetching.fetchRetryAt.getOrDefault(i, Long.MIN_VALUE)) return "prelude.retry";
        if (!lastEscapeSkill) return null;
        var running = fetching.fetches.get(i);
        if (running != null && selector.equals(running.why())) return null;
        SkillRun r = runs.get(i);
        return r.band().value < io.github.noncontextual.playerecho.brain.core.Band.ESCAPE.value
                && r.skill.underlying().itemWorth(contexts.get(i), io.github.noncontextual.playerecho.brain.skill.style.NeedValue.dealt(snap)) <= io.github.noncontextual.playerecho.brain.skill.style.NeedValue.price(snap,
                        io.github.noncontextual.playerecho.brain.control.Fetch.ticks(contexts.get(i).habit))
                ? "prelude.escape" : null;
    }

    /** 本 tick 授予了按键（左 / 右键按下或按住）的快捷栏格：授予的换格，没换就是选中格；没按为 −1 */
    private int pressedSlot() {
        Object l = arbiter.get(io.github.noncontextual.playerecho.brain.core.Channel.MOUSE_L), r = arbiter.get(io.github.noncontextual.playerecho.brain.core.Channel.MOUSE_R);
        boolean press = l == io.github.noncontextual.playerecho.brain.core.Button.CLICK || l == io.github.noncontextual.playerecho.brain.core.Button.HOLD
                || r == io.github.noncontextual.playerecho.brain.core.Button.CLICK || r == io.github.noncontextual.playerecho.brain.core.Button.HOLD;
        if (!press) return -1;
        return arbiter.get(io.github.noncontextual.playerecho.brain.core.Channel.HOTBAR) instanceof io.github.noncontextual.playerecho.brain.core.HotbarSlot hs ? hs.slot() : snap.inv.selected;
    }

    /**
     * 承诺锁（N3 §2.2）：上一 tick 在跑（没被门控挂起）的非反射挂载报的最大承诺；背包界面开着的头 ATOM_LOCK tick 另记 1（原子锁，误触界面同样当 tick 关掉再换）
     */
    private double lock() {
        if (commit.length < runs.size()) commit = new double[runs.size()];
        double max = 0;
        for (int i = 0; i < runs.size(); i++) {
            MountRole role = roles.get(i);
            commit[i] = !available(i) || suspended.get(i) || role != null && role.kind() == MountRole.Kind.REFLEX ? 0 : runs.get(i).skill.commitment(contexts.get(i));
            max = Math.max(max, commit[i]);
        }
        screenTicks = snap.descend.screenOpen ? screenTicks + 1 : 0;
        if (screenTicks > 0 && screenTicks <= ATOM_LOCK) max = Math.max(max, 1);
        return max;
    }

    /**
     * 换需要的去向（brain_model §5 = need_transitions.json，N3 §2.3）：挂起 = 现有门控挂起（下面的循环里不服务新需要的挂载调 suspend）；
     * 放弃 / 替换 = 旧需要的做法硬结束（forceEnd 清进度与 checkpoint），负责身体物理状态的（载体保命先于去向）与同一实例还服务新需要的不动。
     * 被急迫度超过的切换另把报了承诺的挂起（承诺锁被超过）
     */
    private void leave(Need from, Need to, NeedLayer.Cause cause) {
        if (cause == NeedLayer.Cause.OUTRANKED) overcome();
        NeedTransitions.Fate fate = NeedTransitions.get().fate(from, to, cause, snap.needTags);
        if (Prof.profile) Prof.prof(Prof.key("needLeave:", from, ">", to, ":", Prof.key(cause, ":", fate, "")), 0);
        if (fate == NeedTransitions.Fate.SUSPEND) return;
        java.util.Set<io.github.noncontextual.playerecho.brain.skill.Skill> keep = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>()),
                done = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        for (int i = 0; i < runs.size(); i++) {
            MountRole role = roles.get(i);
            if (role != null && role.kind() == MountRole.Kind.NEED && role.serves(to)) keep.add(runs.get(i).skill.underlying());
        }
        for (int i = 0; i < runs.size(); i++) {
            MountRole role = roles.get(i);
            if (role == null || role.kind() != MountRole.Kind.NEED || !role.serves(from)) continue;
            io.github.noncontextual.playerecho.brain.skill.Skill s = runs.get(i).skill;
            if (keep.contains(s.underlying()) || carrier(i) || !done.add(s.underlying())) continue;
            s.underlying().forceEnd(snap);
        }
    }

    /**
     * 归队（v3_contracts §7）：换需要那一行记了原因（打 → 执行命令：outOfScope / targetLost / leaderLeftWorld）就开一段归队，原因 = 出界时置只自卫承诺
     * （ReturnCommitment，命令层与跟随视距圈读同一份）。命令层这一 tick 的参数已经给过，当 tick 改成归队（停顿按 regroup.delay），指令技能这一 tick 就按归队走。
     * 不看 N2 门控（门控只管旧需要的做法去向；归队是执行命令的内容）
     */
    private void returns(Need from, Need to, NeedLayer.Cause cause, long tick) {
        io.github.noncontextual.playerecho.brain.core.ReturnCommitment.Reason why = NeedTransitions.get().reason(from, to, cause, snap.needTags);
        if (why == null) return;
        snap.ret.begin(tick, why);
        // 牵引区出界的这一段回区心（同命令层 returnTo）：换需要那一 tick 就用区心，不等命令层下一 tick（legacy_migration S1 §7 缺口）
        snap.command = snap.command.regroup(snap.ret.paused(tick),
                why == io.github.noncontextual.playerecho.brain.core.ReturnCommitment.Reason.OUT_OF_SCOPE ? snap.leashCentre : null);
        if (Prof.profile) Prof.prof(Prof.key("needReturn:", from, ">", to, ":", why.key()), 0);
    }

    /**
     * 归队原因升级（fix-designs R3-9，ReturnCommitment.escalate）：目标丢失开的归队，在 outOfScope 那一行的保持窗口内该情境成立 → 改记出界、置只自卫，
     * 不重开停顿（命令参数不动）
     */
    private void escalate(long tick) {
        if (snap.ret.escalate(tick, (snap.needTags & OUT_OF_SCOPE) != 0, OUT_OF_SCOPE_HOLD) && Prof.profile)
            Prof.prof(Prof.key("needReturn:escalate:", snap.ret.reason().key()), 0);
    }

    /** 新需要超过了承诺锁：报了承诺、不服务新需要的需要类挂载此刻挂起（进食放下这一口；ownsCarrier 只挡"需要已满足"的那种切换） */
    private void overcome() {
        for (int i = 0; i < runs.size(); i++) {
            MountRole role = roles.get(i);
            if (commit[i] <= 0 || role == null || role.kind() != MountRole.Kind.NEED || role.serves(snap.need)) continue;
            runs.get(i).skill.suspend(runs.get(i), contexts.get(i));
            broken.add(runs.get(i).skill.underlying());
        }
    }

    // ---- v3 主技能选择与续做（brain_v3_target §2.5–2.6）----

    /**
     * 本 tick 当前需要的主技能，写进 Snapshot.primary：承诺锁破了的先按现状复原，再选（同需要、局面没变、或在跑的有承诺时留着），再判场景 (d) 的撤销
     */
    private void select(HabitView h) {
        if (!broken.isEmpty()) for (int i = 0; i < runs.size(); i++) {
            io.github.noncontextual.playerecho.brain.skill.Skill k = runs.get(i).skill.underlying();
            MountRole role = roles.get(i);
            if (broken.contains(k) && (runs.get(i).skill.commitment(contexts.get(i)) <= 0 || role != null && role.serves(snap.need))) broken.remove(k);
        }
        if (needLog != null) whyNot.clear();
        primary = candidates.has(snap.need) ? candidates.choose(snap.need, snap, h, selectRng, primary) : null;
        snap.primary = primary == null ? null : primary.id();
        FightStyle style = primary instanceof FightStyle selected ? selected : null;
        snap.primaryControlsUse = style != null && style.controlsUse();
        snap.usesRocketCrossbow = style != null && style.usesRocketCrossbow();
        snap.reservedItems = style == null ? List.of() : style.reservedItems();
        parallel = partner();
        snap.parallel = parallel == null ? null : parallel.id();
        // IDLE1210：躲 / 回血被需要层判可行，抽签却没有可行候选，站在地上手里没在用东西——持续 NO_PRIMARY tick 就回报不可行，让需要层换掉它
        if (primary == null && (snap.need == Need.AVOID || snap.need == Need.HEAL) && candidates.has(snap.need) && !snap.self.usingItem && snap.self.onGround) {
            if (noPrimarySince < 0) noPrimarySince = snap.tick;
            else if (snap.tick - noPrimarySince >= NO_PRIMARY) { needs.reportNoPrimary(snap.need, snap.tick); noPrimarySince = -1; }
        } else noPrimarySince = -1;
        revoke();
    }

    private int steering() {
        if (snap.self.firingFromSeat() || snap.self.onGround && snap.self.ownPearls == 0) return -1;
        for (int i = 0; i < runs.size(); i++) {
            if (suspended.get(i)) continue;
            Skill k = runs.get(i).skill.underlying();
            if (!k.ownsCarrier(contexts.get(i))) continue;
            var held = k.held(ALL, snap);
            if (held.contains(Skill.Resource.CARRIER) && !held.contains(Skill.Resource.HANDS)) return i;
        }
        return -1;
    }

    private boolean canShare(Skill k) {
        Integer index = actionMount.get(k);
        if (index == null || k == primary || !available(index)) return false;
        if (starts.get(index) == null && !gateOpen.get(index)) return false;
        if (steering < 0 && roles.get(index) != MountRole.POSTURE) return false;
        var requested = k.requested(ALL, snap);
        if (!requested.contains(Skill.Resource.HANDS) || requested.contains(Skill.Resource.CARRIER)
                || requested.contains(Skill.Resource.LEGS)) return false;
        // CATCH1227
        if (requested.contains(Skill.Resource.LOOK) && (steering < 0
                || runs.get(steering).skill.underlying().held(ALL, snap).contains(Skill.Resource.LOOK))) return false;
        return offerWhy(index, k, java.util.Set.of(), k.serves(), true) == null;
    }

    private boolean handsBusy() {
        if (snap.primaryControlsUse || mainSlot != null && mainSlot.handsCommitted()) return true;
        if (primary == null || steering >= 0 && offersPrimary(steering)) return false;
        Integer i = actionMount.get(primary);
        if (i == null) return true;
        var declared = claims.get(i);
        var requires = primary.requested(declared.isEmpty() ? ALL : declared, snap);
        return requires.contains(Skill.Resource.HANDS) && primary.held(requires, snap).contains(Skill.Resource.HANDS);
    }

    private Skill partner() {
        if (snap.self.firingFromSeat() || contexts.isEmpty() || handsBusy()) return null;
        if (parallel != null && actionMount.containsKey(parallel)
                && parallel.tier(contexts.get(actionMount.get(parallel)).habit) > 0
                && parallel.tagWeight(snap.needTags) > 0 && canShare(parallel)) {
            var c = contexts.get(actionMount.get(parallel));
            if (parallel.holdsSelection(c) || parallel.commitment(c) > 0) return parallel;
        }
        if (!snap.handsFree() || snap.self.usingItem || snap.mainHeld()) return null;
        snap.parallel = null;
        return io.github.noncontextual.playerecho.brain.skill.style.Composition.partner(contexts.get(Math.max(0, steering)), shares);
    }

    private boolean available(int i) {
        if (planning) {
            var k = runs.get(i).skill.underlying();
            if (snap.mace.spinDive)
                return roles.get(i) == MountRole.CARRIER
                        || k instanceof io.github.noncontextual.playerecho.brain.skill.mace.AirSmash
                        || k instanceof io.github.noncontextual.playerecho.brain.skill.reflex.TotemSwap;
            return roles.get(i) == MountRole.CARRIER
                    || k instanceof io.github.noncontextual.playerecho.brain.skill.melee.Strafe
                    || k instanceof io.github.noncontextual.playerecho.brain.skill.melee.KeepRange
                    || k instanceof io.github.noncontextual.playerecho.brain.skill.reflex.JumpReset
                    || k instanceof io.github.noncontextual.playerecho.brain.skill.reflex.TotemSwap
                    || k instanceof io.github.noncontextual.playerecho.brain.skill.reflex.BlastDefence
                    || k instanceof io.github.noncontextual.playerecho.brain.skill.escape.WebEscape;
        }
        return !snap.self.firingFromSeat() || runs.get(i).skill.underlying().supportsMountedFire();
    }

    /**
     * 续做规则下这个挂载此刻放行吗：车道 / 背景 / 未标注常驻；服务当前需要的需要类——给出了这个需要的声明做法的挂载只在主技能是它的做法时放行，
     * 没声明的照 N2；其余凭续做（持有载体 / 承诺未破 / 维持类）跑到释放
     */
    boolean allowed(int i) {
        if (planning) return available(i);
        if (!available(i)) return false;
        MountRole role = roles.get(i);
        if (role == null || role.kind() != MountRole.Kind.NEED) return true;
        if (parallel != null && actionMount.get(parallel) == i) return true;
        if (role.serves(snap.need) && (!declaredFor(i, snap.need) || offersPrimary(i))) return true;
        return continuing(i);
    }

    private boolean offersPrimary(int i) {
        if (primary == null) return false;
        for (io.github.noncontextual.playerecho.brain.skill.Skill k : offers(i)) if (k == primary) return true;
        return false;
    }

    /** 续做（v3.1 §2.6）：continues ≠ NONE；承诺锁已被新需要超过的不再凭承诺续做 */
    private boolean continuing(int i) {
        io.github.noncontextual.playerecho.brain.skill.Skill k = runs.get(i).skill.underlying();
        Continuation c = k.continues(contexts.get(i));
        return c != Continuation.NONE && !(c == Continuation.COMMITMENT && broken.contains(k));
    }

    /** 人不在地上时，负责身体的挂载交的捆走载体车道（Arbiter.carry）；技能内部的子运行与挂载同 regOrder */
    private void carryLane() {
        boolean air = !snap.self.onGround, carries = false;
        int last = -1;
        for (Intent it : intents) {
            int i = air && it.owner() instanceof SkillRun r && r.regOrder() < runs.size() ? r.regOrder() : -1;
            if (i >= 0 && i != last) carries = carrier(last = i);
            Arbiter.carry(it, i >= 0 && carries);
        }
    }

    /** [slot-sit] 诊断：本 tick 续做为载体的挂载（没有为 "-"） */
    private String carrierId() {
        for (int i = 0; i < runs.size(); i++) if (!suspended.get(i) && carrier(i)) return runs.get(i).skill.id();
        return "-";
    }

    /** 负责身体的物理状态（换需要的去向不硬结束它）：读续做声明 */
    private boolean carrier(int i) {
        return runs.get(i).skill.underlying().continues(contexts.get(i)) == Continuation.CARRIER;
    }

    /** 换需要后仍占着手（可行性的开始门照算挡）：续做为载体或维持类（承诺会被这次切换超过，不算） */
    private boolean keepsHands(int i) {
        Continuation c = runs.get(i).skill.underlying().continues(contexts.get(i));
        return c == Continuation.CARRIER || c == Continuation.MAINTAIN || c == Continuation.REFLEX;
    }

    /**
     * 场景 (d)（v3.1 §2.6、brain_model §10 第 2 条撤销条件）：服务打、声明「落地由我」（续做 = 载体，锤兵俯冲）的技能，在致死预测成立且目标不可击中时
     * 撤销接管——硬结束一次（forceEnd），这一段里不再放行，载体车道的保命（下高处 / 空中恢复）接手。条件不再成立时清。
     * 只在当前需要为打时生效（契约原文「服务打」的技能，fix-designs R4-3）：锤列平时位与逃生位同一实例，回血 / 避险下逃生位起的空中载体
     * 不归这里撤，按交接协议（prepareTakeover → 接手方 HEAD 被接受时 confirmTakeover）交出
     */
    private void revoke() {
        if (snap.need != Need.FIGHT || !lethal(snap) || hittable(snap)) {
            revoked.clear();
            return;
        }
        for (int i = 0; i < runs.size(); i++) {
            MountRole role = roles.get(i);
            if (role == null || role.kind() != MountRole.Kind.NEED || !role.serves(Need.FIGHT)) continue;
            io.github.noncontextual.playerecho.brain.skill.Skill k = runs.get(i).skill.underlying();
            if (revoked.contains(k) || k.continues(contexts.get(i)) != Continuation.CARRIER) continue;
            k.forceEnd(snap);
            revoked.add(k);
            if (Prof.profile) Prof.prof(Prof.key("revokeTakeover:", k.id()), 0);
        }
    }

    static boolean lethal(Snapshot s) {
        return (s.needTags & LETHAL) != 0;
    }

    /**
     * 目标可击中：当前目标看得见，且已在触及内或按此刻的弹道 / 滑翔推演（DiveForecast，自己当俯冲者、目标当被砸者）落得到它身上。
     * 没有目标或看不见 = 不可击中
     */
    static boolean hittable(Snapshot s) {
        Snapshot.EnemyView t = s.target();
        if (t == null || !t.visible) return false;
        if (t.inReach) return true;
        var self = s.self;
        var me = io.github.noncontextual.playerecho.brain.core.DiveForecast.defender(s);
        var them = io.github.noncontextual.playerecho.brain.core.DiveForecast.Body.moving(t.pos, t.lead(), s.mace.targetGroundY, t.gliding, t.height());
        return io.github.noncontextual.playerecho.brain.core.DiveForecast.forecast(me, self.gliding, self.yaw, self.pitch,
                self.fallDistance, them, t.onGround, me.support(), true)
                .threat();
    }

    private static long lethalBit() {
        int i = SituationTags.index("lethalFallPredicted");
        if (i < 0) i = SituationTags.index("voidOrLethalFall");
        if (i < 0) throw new IllegalStateException("situation tag lethalFallPredicted / voidOrLethalFall missing");
        return 1L << i;
    }

    /** 载体目的地（v3.1 §2.6）：由需要层给 */
    public static DestinationProvider destinations() {
        return NeedDestination.INSTANCE;
    }

    /**
     * 可行性（N2 实施细则；N3 §2.1；v3.1 §2.4 M1-c）：任一服务这个需要、挂载门开着的 NEED 类挂载可行（声明的前提成立、技能 ready、且开始门开得了——
     * 换过去会被挂起的技能的占用不算挡）即可行；给出声明做法的挂载按做法问（M5-A：做法的 feasible，做法自管手段，挂载的物品前提只管技能本身），
     * 且只算抽签会考虑的做法（CandidateSets.viable，与抽签同一判据，R4-7；避险 / 回血下偏好 0 也算）；声明过需要的技能挂在它没声明的需要上不算（R5-7），没声明的照 N2。
     * 不可行时记下「何时再可行」：各候选报的最早一个，有候选没报则不晚于固定冷却；都没报为 -1
     */
    String infeasible(Need n) {
        if (!snap.self.firingFromSeat() && (n == Need.AVOID || n == Need.HEAL) && host.flightOwnerCanRespond(snap, n)) {
            if (needLog != null) feasibleBy.put(n, "flight");
            againAt = -1;
            return null;
        }
        boolean mounted = false, unknown = false;
        long again = Long.MAX_VALUE;
        releasedBy(n);
        for (int i = 0; i < runs.size(); i++) {
            MountRole role = roles.get(i);
            if (role == null || role.kind() != MountRole.Kind.NEED || !role.serves(n)) continue;
            if (!available(i)) continue;
            mounted = true;
            java.util.function.BooleanSupplier g = gates.get(i);
            if (g != null && !g.getAsBoolean() && !runs.get(i).skill.underlying().gateOnlyStarts()) continue;
            boolean ok = false;
            if (declaredFor(i, n)) {
                // 声明的做法与抽签同一判据（R4-7，CandidateSets.viable）——可行的需要一定抽得出主技能
                int mount = i;
                HabitView hab = contexts.get(i).habit != null ? contexts.get(i).habit : host.habits();
                for (io.github.noncontextual.playerecho.brain.skill.Skill k : offers(i))
                    if (CandidateSets.viable(k, n, hab, snap.needTags, () -> offerFeasible(mount, k, released, n))) ok = true;
            } else if (!declaresAny(i)) {
                // 没声明需要的技能（lift、idle、近战零件、MainSlot 等）照 N2 按挂载门算；声明过的技能挂在它没声明的需要上
                // （EngageSlot 声明打、挂 R_AVOID）不让那个需要可行（R5-7）：它不进那个需要的候选，可行了也抽不出主技能
                java.util.function.Predicate<Snapshot> f = feasibles.get(i);
                var st = starts.get(i);
                ok = (f == null || f.test(snap)) && runs.get(i).skill.ready(contexts.get(i)) && (st == null || st.test(released));
            }
            if (ok) {
                if (needLog != null) feasibleBy.put(n, "m" + i + (g != null && !gateOpen.get(i) ? "(gate closed last run)" : ""));
                againAt = -1;
                return null;
            }
            long at = runs.get(i).skill.underlying().feasibleAgainAt(contexts.get(i));
            if (at > snap.tick) again = Math.min(again, at);
            else unknown = true;
        }
        againAt = again == Long.MAX_VALUE ? -1 : unknown ? Math.min(again, snap.tick + Math.max(1, needs.table().infeasibleCooldown())) : again;
        return mounted ? "noFeasibleMount" : "noMount";
    }

    /** 换到 n 会被门控挂起的技能实例：服务当前需要、没有哪个挂载服务 n、也不在负责身体或做维持类（续做）的 NEED 类技能 */
    private void releasedBy(Need n) {
        released.clear();
        Need cur = snap.need;
        if (cur == null || cur == n) return;
        for (int i = 0; i < runs.size(); i++) {
            MountRole role = roles.get(i);
            if (role == null || role.kind() != MountRole.Kind.NEED || !role.serves(cur)) continue;
            io.github.noncontextual.playerecho.brain.skill.Skill s = runs.get(i).skill;
            if (!keepsHands(i)) released.add(s.underlying());
        }
        for (int i = 0; i < runs.size(); i++) {
            MountRole role = roles.get(i);
            if (role != null && role.kind() == MountRole.Kind.NEED && role.serves(n)) released.remove(runs.get(i).skill.underlying());
        }
    }

    /** 情境标签用的线（brain_model §9 N1）：开吃线取已平移的 healEnter；th = null 时相关标签恒假 */
    static SituationTags.Context needContext(SituationLayer.Thresholds th, HabitView h) {
        double invis = h == null ? 200 : h.required("invisibility.refreshBelow");
        if (th == null) return new SituationTags.Context(Double.NaN, Double.NaN, Integer.MAX_VALUE, invis);
        return new SituationTags.Context(th.healEnter(), th.retreatEnter(), th.escapeHits(), invis);
    }

    /** N1 观测（剖析开着时）：需要分布、切换与保持时长；本 tick 分到通道的 NEED 类挂载是否服务当前需要 */
    private void observeNeed() {
        NeedDiagnostics.tick(snap.need, needs.lastDwell());
        counted.clear();
        for (Intent it : arbiter.granted()) {
            if (!(it.owner() instanceof SkillRun r) || r.regOrder() >= roles.size() || counted.get(r.regOrder())) continue;
            counted.set(r.regOrder());
            MountRole role = roles.get(r.regOrder());
            if (role == null) NeedDiagnostics.unmapped(r.skill.id());
            else if (role.kind() == MountRole.Kind.NEED) NeedDiagnostics.grant(snap.need, r.skill.id(), role.serves(snap.need));
        }
    }

    /** 回血线平移（design Part B3：唯一被平移的阈值）；k·s = 0 时原对象 */
    static SituationLayer.Thresholds drifted(SituationLayer.Thresholds th, double s, double k) {
        if (th == null) return null;
        double enter = StyleDrift.healShift(th.healEnter(), s, k);
        if (healProbe != null) healProbe.accept(enter, th.healEnter());
        if (enter == th.healEnter()) return th;
        return new SituationLayer.Thresholds(th.retreatEnter(), th.retreatExit(), enter, th.healExit(), th.escapeHits(), th.kitReach(), th.geo());
    }

    public StyleDrift drift() {
        return drift;
    }

    /** 失败记忆（GameTest 读）：这个需要最近被判不可行的原因（冷却内），否则 null */
    String infeasibleReason(Need n) {
        return needs.infeasible(n, snap.tick);
    }

    /**
     * 情境层（§2.1 c、§6.1）：快照建好后分类一次，结果写进快照。escapeReach 由宿主按自身可用逃生装备提供，
     * 不具备逃生能力时为 NaN。th = null 时不分类
     */
    public static void classify(Snapshot s, SituationLayer.Thresholds th, SituationLayer layer) {
        if (th == null) return;
        Snapshot.EnemyView t = s.target();
        s.situation = layer.classify(new SituationLayer.Input(t != null, s.self.hp + s.self.absorption, s.self.hp, s.self.hitsInRow,
                t == null ? Double.NaN : t.dist, s.inv.where(ItemIds.HEAL) != Snapshot.Where.NONE, s.escapeReach), th);
        s.hpLow = layer.hpBandLow();
        s.escapeLow = layer.escapeBandLow();
    }

    /** 单兵诊断（/playerecho unit <兵> why，docs/COMMANDS.md §3）：上一次决策的仲裁结果与快照 */
    public record Why(String situation, String winner, List<String> grants, int denied, int targetId, double targetDist,
                      boolean targetVisible, boolean targetBlocking, String need) {}

    /** 只读上一次决策留下的状态（Arbiter.granted 保留到下次仲裁），不加每 tick 开销；没决策过返回 null */
    Why why() {
        if (!decided) return null;
        List<String> all = new ArrayList<>();
        String winner = null;
        for (Intent it : arbiter.granted()) {
            String id = (it.owner() instanceof SkillRun r ? r.skill.id() : it.owner().getClass().getSimpleName()) + "@" + it.band();
            if (winner == null) winner = id;
            all.add(id + it.channels());
        }
        Snapshot.EnemyView t = snap.target();
        return new Why(String.valueOf(snap.situation), winner, all, denied, t == null ? -1 : t.id, t == null ? Double.NaN : t.dist,
                t != null && t.visible, t != null && t.blocking, snap.need + "[" + SituationTags.describe(snap.needTags) + "]");
    }

    public BrainHost host() {
        return host;
    }

    /** 本 tick 仲裁的第一捆（当前的招，AC-CMD-1 决策记录）：技能 id@band，没有为 "-" */
    public String winner() {
        for (Intent it : arbiter.granted())
            return (it.owner() instanceof SkillRun r ? r.skill.id() : it.owner().getClass().getSimpleName()) + "@" + it.band();
        return "-";
    }

    /** 本 tick 仲裁里拿到通道 c 的那一捆的技能 id（命名同 winner，不带档）；没人拿到为 "-"（磁带 M 行读，docs/design/melee_trace.md §2） */
    public String channelOwner(io.github.noncontextual.playerecho.brain.core.Channel c) {
        for (Intent it : arbiter.granted())
            if (it.has(c)) return it.owner() instanceof SkillRun r ? r.skill.id() : it.owner().getClass().getSimpleName();
        return "-";
    }

    /** 本 tick 的快照（磁带 M 行读） */
    public Snapshot snap() {
        return snap;
    }

    /** 出手槽运行中的候选键（MainSlot.currentKey；没有出手槽或没在跑为 null） */
    String slotKey() {
        return mainSlot == null ? null : mainSlot.currentKey();
    }

    /** 锤打法有空战技能在跑（EngageSlot.airSkillRunning；没有锤打法为 false） */
    boolean airSkill() {
        return engageSlot != null && engageSlot.airSkillRunning();
    }

    /** P4-0：上一次决策结束时 B3 决策侧的「接触中」（perf_p4.md §3.15）；只在剖析开着时更新，只进计数器 */
    private boolean contactDecided = true;

    /**
     * P4-0 计数（只计不改，perf_p4.md §3.15）：本次决策按 B3 规则算不算「接触中」——决策侧用上一次决策的结果，宿主侧按此刻（{@link BrainHost#engaged}）。
     * 决策侧不含「有挂载负责载体」一项：Skill.continues / ownsCarrier 没核过无副作用，计数时不多调；载体在飞的兵宿主侧的离地 / 滑翔已算接触
     */
    private void countContact() {
        Prof.count(contactDecided || host.engaged() ? "b3:decide:contact" : "b3:decide:calm", 1);
        io.github.noncontextual.playerecho.brain.core.Snapshot.EnemyView t = snap.target();
        contactDecided = t != null && t.dist <= 24 || !snap.threats.isEmpty() || !snap.groundThreats.isEmpty()
                || snap.need == Need.FIGHT || snap.need == Need.AVOID || snap.need == Need.HEAL || lastEscape;
    }

    /** 交战分档：本 tick 的注意力档与原因（skip 写；分档没跑为 NONE），状态画像与计数器读 */
    io.github.noncontextual.playerecho.brain.core.Attention.Reason attn = io.github.noncontextual.playerecho.brain.core.Attention.Reason.NONE;
    /** 本 tick 的注意力档与原因（GameTest 读；分档没跑为 NONE） */
    public io.github.noncontextual.playerecho.brain.core.Attention.Reason attn() {
        return attn;
    }

    /** 上一次分档给的决策周期（升档计数用） */
    private int attnPeriod = 1;
    /** 上一次决策有挂载报承诺（lock &gt; 0，本 tick 开头算的） */
    private boolean lastLock;

    /**
     * 本 tick 按 LOD 不决策（§2.5）：远档（far）或轻档（restful ∧ 宿主的 light）每 4 tick 决策一次，按相位错峰；还没决策过的兵不跳。
     * 上一次决策授予了技能的 ESCAPE 以上的捆（逃命、防爆、防锤、拉开）时远档也不跳（red_ledger §7）：回填只重放上一帧的朝向，AimModel 每 4 tick 才走一步，
     * 背对跑向的兵 85° 转身要 16 tick 以上（AC-BLAST-3 盐 0 / 3 / 4 慢的那名）；同注意力档 A3c「逃命和做到一半的事不分心」，有真人在时本来就每 tick。
     * 两者都不成立、又不闲置时按注意力档（docs/design/engage_tiers.md）：满每 tick、半每 halfPeriod、自动驾驶每 autoPeriod，(tick + phase) mod 周期 == 0 决策
     */
    boolean skip(long tick, boolean lod) {
        attn = io.github.noncontextual.playerecho.brain.core.Attention.Reason.NONE;
        if (!lod || !decided || planning) return false;
        if (((tick + phase) & 3) != 0 && !lastEscapeSkill && (BrainSystem.lodFar && host.far() || restful && host.light())) return true;
        if (restful) return false;
        final boolean pf = Prof.profile;
        long t0 = pf ? System.nanoTime() : 0;
        var r = host.attention(tick, phase, lastEscape || lastLock, airSkill());
        int period = io.github.noncontextual.playerecho.brain.core.Attention.params.period(r);
        boolean skip = !io.github.noncontextual.playerecho.brain.core.Attention.due(tick, phase, period);
        if (pf) BrainSystem.tierCheck(System.nanoTime() - t0, r, skip,
                r.full() && !io.github.noncontextual.playerecho.brain.core.Attention.due(tick, phase, attnPeriod));
        attn = r;
        attnPeriod = period;
        return skip;
    }

    /**
     * 轻档的决策侧条件（perf_1106 P2），按本次决策的结果：目标层与快照都没有目标、需要 = 闲置、命令层不要走、
     * 本 tick 没授予 ESCAPE 以上的捆或 COMMAND 以上的移动、没有挂载报承诺（lock，本 tick 开头）或负责载体
     */
    private boolean restful(double lock) {
        if (lock > 0 || snap.need != Need.IDLE || snap.targetFacts != null && snap.targetFacts.id() >= 0 || snap.target() != null || snap.commandMove || lastEscape || lastMoveHigh)
            return false;
        for (int i = 0; i < runs.size(); i++) if (!suspended.get(i) && carrier(i)) return false;
        return true;
    }
}
