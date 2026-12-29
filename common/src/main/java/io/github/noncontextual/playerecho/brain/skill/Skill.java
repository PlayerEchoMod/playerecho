package io.github.noncontextual.playerecho.brain.skill;

import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentSink;

import java.util.Set;
import io.github.noncontextual.playerecho.brain.core.Purpose;

/**
 * 一个技能一个实现（docs/SKILLS.md §2.3、§4）。只读 SkillContext、只写 IntentSink；
 * 不读别的技能的 SkillRun，不碰输入层。
 */
public interface Skill {
    enum Resource { HANDS, INVENTORY, LEGS, LOOK, CARRIER }

    default Set<Resource> requested(Set<Resource> declared, io.github.noncontextual.playerecho.brain.core.Snapshot s) { return declared; }
    default Set<Resource> held(Set<Resource> declared, io.github.noncontextual.playerecho.brain.core.Snapshot s) { return declared; }

    /** 与 skills/&lt;id&gt;.json、prefs 键一致 */
    String id();

    // COMPOSE1227
    default java.util.List<Skill> techniques() { return java.util.List.of(this); }
    default void registerActions(SkillContext c) {}

    // COMPOSE1227
    interface HandOffer extends Skill {
        @Override void registerActions(SkillContext c);
    }

    /** 开始时要交代的用途；不分用途的技能不用写 */
    default Set<Purpose> purposes() {
        return Set.of();
    }

    /** 门控：背包 + 档位 &gt; 0 且该档会此用途 + 机制前置。也是第 0 步的 require，二者同一谓词 [X5] */
    boolean ready(SkillContext c);

    default boolean supportsMountedFire() { return false; }

    /** 机制适合度 0..1（射程、落点安全、转头暴露、蓄力），不含"想不想" */
    default double suitability(SkillContext c) {
        return 1;
    }

    /**
     * MainSlot 每 tick 对全部候选调一次（门控与选招之前，有没有在跑都调）：只读快照，维护需要连续看的观察（0.9.3 F5c 绕背看对手是否一直转身跟着我）。
     * 不提交意图、不抽签
     */
    default void watch(SkillContext c) {}

    /** 机会候选（§6.5 E5）：由不可用变为可用的那一 tick，MainSlot 在它和当前技能之间抽一次 */
    default boolean opportunistic() {
        return false;
    }

    /** 机会候选：当前在跑的是 running 时这次机会不抢（§6.5 E5，sword_092 D2：还手让给已在跑的攻击选择） */
    default boolean defersTo(Skill running) {
        return false;
    }

    /** 运行中离开触及仍照常 tick（§6.6；目标看得见、旧近战段在跑时） */
    default boolean continuesOutsideReach() {
        return false;
    }

    /** 抽本次参数（误差、间隔），整次执行内不变 */
    SkillRun start(SkillContext c);

    Status tick(SkillRun r, SkillContext c, IntentSink out);

    /** A detached result. A failed validation must leave the live skill and intent sink untouched. */
    @FunctionalInterface
    interface Draft {
        boolean commit(IntentSink out);
    }

    // skill_handoff_1223
    default boolean executionOpen() { return true; }

    default boolean drafts() { return false; }

    /** Only audited skills opt in. Null leaves the original skill at its serial roster slot. */
    default Draft draft(SkillRun r, SkillContext c) { return null; }

    default Interruptibility interruptibility(SkillRun r) {
        return Interruptibility.ANY;
    }

    /**
     * 需要层门控（brain_model §5 挂起）：本挂载从"跑"变成"因不服务当前需要被跳过"的那一 tick 调用一次。技能在此清掉只在 tick 里维护的
     * 临时标志（active / busy / returning 等），保留进度以便需要回来时续做；不提交任何意图
     */
    default void suspend(SkillRun r, SkillContext c) {}

    /**
     * 门控跳过的每一 tick（含 suspend 那一 tick）调一次：只读快照，维护跨"一段"的记账（例：珍珠逃生"一段残血只掷一次"要看见残血结束的那一 tick，
     * 被跳过时也得看）。不提交意图、不抽签
     */
    default void skipped(SkillContext c) {}

    /**
     * 承诺锁（brain_model §3，N3 §2.2）：此刻中途停下要付的代价，0..1（默认 0 = 无锁）。需要层换需要时新需要的急迫度要再多超出在跑技能里最大的这个值；
     * 超过了，报 &gt; 0 的需要类技能被挂起（进食放下这一口）。只读快照与本技能状态，不抽签
     */
    default double commitment(SkillContext c) {
        return 0;
    }

    /**
     * 需要层可行性（brain_v3_target §2.4，M1-c）：此刻做不了时，哪个 tick 起能再做（道具冷却结束等）；需要层的不可行缓存到这一 tick 为止，
     * 不按固定冷却。不知道为 -1（默认，按 needs.json infeasibleCooldown）。只读快照，不抽签
     */
    default long feasibleAgainAt(SkillContext c) {
        return -1;
    }

    /** 选择器失败记忆的前提里，这一技能自己要并入的字段（backoff_audit_1207 §6.7 a8）；默认没有 */
    default long retryPremise(SkillContext c) {
        return 0;
    }

    /**
     * 挂载门 / 开始门只管「这一 tick 能不能开始」，不进需要层的可行性（资源被别的技能占着是暂时的，需要照旧成立、等腿空出来再开始）。
     * 默认 false（门关 = 这个需要下它不可行）。指令赶路为 true：S0 旧命令段在 loadout 等占腿时需要照旧是执行命令，放腿下一 tick 接着走
     */
    default boolean gateOnlyStarts() {
        return false;
    }

    /**
     * 此刻在做维持类的事（不属于任何"需要"、与当前需要并行，如饿了吃东西）：N2 门控不跳过。同一技能兼管需要与维持时用（Sustain 回血 / 补饥饿）
     */
    default boolean maintains(SkillContext c) {
        return false;
    }

    /** 包装（MacePack.freeze 等）返回被包的技能：同一技能挂多处时 Brain 据此认出是同一个实例 */
    default Skill underlying() {
        return this;
    }

    /**
     * brain_model §10 第 2 条（载体保命可接管）：本技能此刻正负责身体的物理状态（例：空战宏在空中，落地由它管）。为真时需要层门控不跳过它，
     * 直到它交还（落地 / 宏结束）——半空掐断会让没人管落地
     */
    default boolean ownsCarrier(SkillContext c) {
        return false;
    }

    /**
     * 注册表推进契约（design/x1_registry_n3.md §4 第 4 步）：这个技能持有 LEGS / CARRIER、连续 N tick 没有推进（SkillClaims 的 progress 行）时，
     * 注册表在 tick 之后调一次：硬结束这次运行、清掉表示占用的状态（不提交意图、不跑收尾动作——收尾本身可能就是卡住的那段）。
     * 默认什么都不做：占用只靠「上一 / 这一 tick 跑过」维持的技能，注册表接着把它停挂几 tick 就放下了；放不下的由宿主重建大脑兜底
     */
    default void forceEnd(io.github.noncontextual.playerecho.brain.core.Snapshot s) {}

    /**
     * 推进契约的自报进度（progress 行的 STEP 信号）：每做成一步（事务一格、换一个阶段、捡起 / 丢出一件）就变的计数。原地本就要站着的技能用它
     * 说明自己没卡，而不是被豁免；默认 0（不自报）
     */
    default long progress() {
        return 0;
    }

    // ---- v3 契约（v3_contracts §1.4，C0）：默认值 = 现行行为，各工作线按需覆盖 ----

    /** 服务的需要；null = 车道技能或尚未声明（C0 期间由挂载角色给） */
    default io.github.noncontextual.playerecho.brain.core.Need serves() {
        return null;
    }

    /** 偏好：主技能选择的基础权重（每兵从分布抽，v3.1 §2.5） */
    default double preference(io.github.noncontextual.playerecho.brain.data.HabitView h) {
        return 1;
    }

    /**
     * 这个做法此刻在当前需要下的期望血量差（NeedValue 口径：窗口 H = 40 tick，生命点）；NaN = 没有血量口径（补给等）。
     * 按期望值选的需要（CandidateSets.byValue：打、避险、回血）读它，偏好只破近似平手（UESC1216）
     */
    default double value(SkillContext c) {
        return Double.NaN;
    }

    /** 熟练度系数（v3.1 §2.5）：0 档不进候选，1–3 档按 档 / 3（同 Commitment 的熟练度系数口径） */
    static double tierFactor(int tier) {
        return tier <= 0 ? 0 : Math.min(3, tier) / 3.0;
    }

    /** 主技能抽签里一条候选的权重（CandidateSets；EscapeSlot 同一口径）；≤ 0 不进候选 */
    static double weight(Skill skill, io.github.noncontextual.playerecho.brain.data.HabitView h, long tags) {
        Skill k = skill.underlying();
        int tier = k.tier(h);
        if (tier <= 0) return 0;
        return Math.max(0, k.preference(h)) * tierFactor(tier) * Math.max(0, k.tagWeight(tags));
    }

    /** 熟练度 0..3：0 不进候选 */
    default int tier(io.github.noncontextual.playerecho.brain.data.HabitView h) {
        return 3;
    }

    /** 情境标签对权重的修正（只改权重不选技能，v2 §9） */
    default double tagWeight(long tags) {
        return 1;
    }

    /**
     * 也进需要 n 的候选集吗（v3_contracts §6 M5-A）：一个做法可服务几个需要——拉开的做法 = 避险 + 回血的「拉开再吃」（brain_model §5）；
     * 每次运行只为一个（v3.1 I3）。默认 = serves() 那一个
     */
    default boolean servesNeed(io.github.noncontextual.playerecho.brain.core.Need n) {
        return n != null && n == serves();
    }

    /**
     * 兜底层（brain_v3_target §9：步行后撤 = 兜底、疾跑击退 = 道具用光时）：需要 n 下，更低层有可行候选时这一层不进抽签；0 = 不兜底。
     * 回血下的拉开做法比直接回血（吃 / 喷 / 修）高一层：有空档时只吃
     */
    default int fallback(io.github.noncontextual.playerecho.brain.core.Need n) {
        return 0;
    }

    /**
     * 可行性（v3.1 §2.5，作者裁定①：道具作手段只进这里）：此刻做得了吗——道具在、冷却好、落点、头顶空间。「要不要上」不在这里，归需要层与候选集。
     * 默认 = ready
     */
    default boolean feasible(SkillContext c) {
        return ready(c);
    }

    /**
     * 按本次服务的需要分的可行性（11-05 夜 C5）：做法为需要 n 此刻做得了吗。候选集与需要层的可行性一律问这一条；默认 = feasible(c)。
     * 一个做法服务几个需要、各需要要的手段不同时覆盖（拉开做法服务回血还要有直接回血手段，GapTechnique）
     */
    default boolean feasible(SkillContext c, io.github.noncontextual.playerecho.brain.core.Need n) {
        return feasible(c);
    }

    default boolean handsFeasible(SkillContext c) {
        return feasible(c, serves());
    }

    /**
     * 招式物品（hotbar_v2 §1 §2）：这一 tick 要出手、却还不在快捷栏 / 副手、只在背包主区的那件的选择器（同 inv.where 的口径）；不用物品、已在手边或
     * 此刻不出手为 null（默认）。非 null 时 Brain 的统一前奏先取物（Fetch）、这一 tick 不跑本技能。可行性（feasible）看整个背包的技能用它把物品拿上来；
     * 只读快照与本技能状态，不抽签
     */
    default String moveItem(SkillContext c) {
        return null;
    }

    /** 这一招要用的那件东西值多少血（快捷栏按它排，item_categories.md §10）；fight = 由它做主时接着打能打出多少，不由它做主为 0 */
    default double itemWorth(SkillContext c, double fight) {
        double v = value(c);
        if (Double.isFinite(v)) return v;
        return weight(this, c.habit, c.snap.needTags) * Math.max(1, fight);
    }

    /**
     * 出手后的收尾按键（0.9.3 F4 切回剑）：主技能槽每 tick 在确认上一次出手之后、选招之前对最近选中的候选调一次，不论这一 tick 选不选招、在不在触及内。
     * 默认不做事
     */
    default void afterStrike(SkillContext c, IntentSink out) {}

    /**
     * 这一 tick 手上那件按哪一类算（0.9.3 F4）：刚同 tick 切破甲锤出手、这一 tick 正切回剑时报出手前那一类（"sword"），选招的武器桶与跳劈的命中后节奏
     * 不因为手上暂时是锤而换表；其余为 null（照快照 mainHandClass）
     */
    default String handClass(SkillContext c) {
        return null;
    }

    /**
     * 选择层的承诺（s2_design S2b，裁决 1「选了有承诺」）：在跑的主技能仍可行、且仍在最低可行兜底层时，同层的权重变了也不重抽。只管同一需要里的候选之间，
     * 不进需要层的承诺锁（{@link #commitment} 才进），更低兜底层出现可行候选照换。默认 false
     */
    default boolean holdsSelection(SkillContext c) {
        return false;
    }

    /** 本 tick 是当前需要的主技能（Snapshot.primary，Brain 选完后写）：做法只在被选中时开始，做完回报 SUCCESS / FAILURE */
    default boolean chosen(SkillContext c) {
        return id().equals(c.snap.primary) || id().equals(c.snap.parallel);
    }

    /** 续做规则（v3.1 §2.6）：默认由现行三个后门推出——持有载体 > 承诺未释放 > 维持类 */
    default Continuation continues(SkillContext c) {
        if (ownsCarrier(c)) return Continuation.CARRIER;
        if (commitment(c) > 0) return Continuation.COMMITMENT;
        if (maintains(c)) return Continuation.MAINTAIN;
        return Continuation.NONE;
    }

    default void denied(SkillRun r, Intent i) {
        r.deniedTicks++;
    }
}
