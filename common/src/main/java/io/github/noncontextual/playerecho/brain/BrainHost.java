package io.github.noncontextual.playerecho.brain;

import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.MountRole;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.SituationLayer;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.data.ProfParams;
import io.github.noncontextual.playerecho.brain.skill.Skill;

import java.util.List;

/**
 * 每名 Bot 的宿主接口，负责生命周期、快照、技能挂载和输入提交。
 */
public interface BrainHost {
    /** docs/design/perf_parallel_decide.md §1.3 */
    default boolean frameDecisions() { return false; }

    /** An active flight owner can meet this need without starting another mount. */
    default boolean flightOwnerCanRespond(Snapshot s, io.github.noncontextual.playerecho.brain.core.Need need) { return false; }

    /** A mode change may replace the host after its current equipment cleanup finishes. */
    default BrainHost replacement() { return this; }
    default void removed() {}
    enum Prep {
        /** 本 tick 决策 */
        DECIDE,
        /** 在场但本 tick 不决策（待命区待命） */
        HOLD,
        /** 已离场，宿主已从所属注册表和输入层清理，BrainSystem 随即注销 */
        GONE
    }

    /**
     * 一个常驻技能及其运行参数；gate ≠ null 时为假的 tick 这个技能整个不跑（不 tick、不抽签、不交 Intent），
     * 一套大脑 S3 起宿主按物品挑哪一组技能在跑（design/one_brain.md §4 S3）。
     * role = 挂载角色（brain_model §9 N1 观测不一致率；N2 门控开时 NEED 类不服务当前需要就不跑；null = 未标注，门控不管）。
     * feasible = NEED 类挂载声明的可行性前提（N2 实施细则；N3 起与技能 ready() 取与，物品前提在这里进需要层）；null = 只看 ready()。
     * start = 需要层可行性用的开始门（brain_v3_target §2.4，M1-c；SkillGates.start）：参数 = 换需要时会被挂起的技能实例（它们的占用不算挡）；null = 不判
     */
    record Mount(Skill skill, Band band, ProfParams prof, HabitView habit, Rng rng, java.util.function.BooleanSupplier gate, MountRole role,
                 java.util.function.Predicate<Snapshot> feasible, java.util.function.Predicate<java.util.Set<Skill>> start,
                 java.util.Set<Skill.Resource> claims) {
        public Mount(Skill skill, Band band, ProfParams prof, HabitView habit, Rng rng) {
            this(skill, band, prof, habit, rng, java.util.Set.of());
        }

        public Mount(Skill skill, Band band, ProfParams prof, HabitView habit, Rng rng, java.util.Set<Skill.Resource> claims) {
            this(skill, band, prof, habit, rng, null, null, null, null, java.util.Set.copyOf(claims));
        }

        /** 再加一道门（与已有的门取与） */
        public Mount gated(java.util.function.BooleanSupplier g) {
            return new Mount(skill, band, prof, habit, rng, gate == null ? g : GateChain.and(gate, g),
                    role, feasible, start, claims);
        }

        /** 标注角色（门不变） */
        public Mount as(MountRole r) {
            return new Mount(skill, band, prof, habit, rng, gate, r, feasible, start, claims);
        }

        /** 声明可行性（门与角色不变） */
        public Mount feasible(java.util.function.Predicate<Snapshot> f) {
            return new Mount(skill, band, prof, habit, rng, gate, role, f, start, claims);
        }

        /** 声明可行性用的开始门（门、角色、可行性前提不变） */
        public Mount start(java.util.function.Predicate<java.util.Set<Skill>> g) {
            return new Mount(skill, band, prof, habit, rng, gate, role, feasible, g, claims);
        }
    }

    String name();

    /** 状态画像（StateProf）的兵种：soldier / general / commander / wraith，或人物 id（slicee、_________ 等）；常量字符串，null 写 "-" */
    default String role() {
        return null;
    }

    /** 在场检查、传送门保护、release()、待命；DECIDE 时同时绑定本 tick 的假人 */
    Prep prepare();

    /** 决策抛异常：记日志并从所属注册表和输入层清理，BrainSystem 随即注销 */
    void fail(RuntimeException ex);

    /**
     * 决策抛异常时先问宿主能否原地重建（x1 §4 第 4 步兜底）：返回新宿主 = BrainSystem 换上继续跑（同一身体、同一命令与目标）；
     * null = 已按 fail 注销。默认 = fail + null（改前行为）
     */
    default BrainHost recover(RuntimeException ex) {
        fail(ex);
        return null;
    }

    /** 挂载顺序决定 RNG 的抽取顺序；同 band 内的仲裁顺序也按这个顺序 */
    List<Mount> skills();

    /** 串行快照 */
    void snapshot(Snapshot s, long tick);

    /** docs/design/perf_parallel_decide.md ADR M2 */
    default SnapshotWork prepareSnapshot(Snapshot s, long tick) { return null; }

    interface SnapshotWork {
        void build();
        void commit();
    }

    /** 情境层阈值（§6.1，按这名兵抽完的习惯，每 tick 取一次：调试改习惯立即生效）；null = 不分类，快照情境恒为 IDLE（重锤手到 P2） */
    default SituationLayer.Thresholds thresholds() {
        return null;
    }

    /** 0.8.0 part 7 战中风格漂移读的习惯（drift.k / drift.tau / tier.drift）；null = 这类兵不漂移 */
    default HabitView habits() {
        return null;
    }

    /** 所有技能跑完、仲裁之前：提交宿主暂存的 Intent 和等待动作 */
    void flush(IntentSink out);

    /** HOTBAR 取值要选的格（Arbiter.HotbarTarget：0–8、HOTBAR_F 或 −1），仲裁的快捷栏持有用 */
    default int hotbarTarget(Object value) {
        return value instanceof io.github.noncontextual.playerecho.brain.core.HotbarSlot h ? h.slot() : -1;
    }

    /** 按仲裁授予的意图写入输入层 */
    void write(List<Intent> granted);

    /** LOD 降频条件（§2.5）：附近没有真人，且目标不在近处；按实体当前位置算，跳过的 tick 不建快照 */
    boolean far();

    /** 轻档的宿主侧条件（perf_1106 P2）：身体此刻稳定（在地上、不在水 / 岩浆 / 梯子 / 载具 / 鞘翅上、没在用物品）、没在搭挖脱困，也没有 far 的每 tick 例外；Brain 另判决策侧条件 */
    default boolean light() {
        return false;
    }

    /**
     * P4-0 计数用（perf_p4.md §3.15 B3 宿主侧，只在剖析开着时读，不进任何决策）：此刻受伤、离地 / 滑翔 / 碰水 / 岩浆 / 载具、在用物品、寻路器忙、
     * 32 格内有非队友玩家之一成立。默认 true（不知道就算接触中）
     */
    default boolean engaged() {
        return true;
    }

    /**
     * 交战分档（docs/design/engage_tiers.md）：本 tick 的注意力档与原因，只在 LOD 开、分档开、兵不闲置、现有规则没跳过时调。busy = 决策侧上一次决策授予了
     * ESCAPE 以上的捆或有挂载报承诺；airSkill = 锤打法有空战技能在跑。档不是满时，宿主已在本该跳过的 tick 查过前路 / 悬崖（不过就返回 PATH / HAZARD）。
     * 默认 = 满（测试宿主与今天相同）
     */
    default io.github.noncontextual.playerecho.brain.core.Attention.Reason attention(long tick, int phase, boolean busy, boolean airSkill) {
        return io.github.noncontextual.playerecho.brain.core.Attention.Reason.ACTION;
    }

    /** LOD 不决策的 tick：按上一次写入回填持续性按键 */
    void backfill();

    /**
     * MT-0 预备阶段（perf_mt.md §3.1 第 1 步，brainThreads ≥ 1 时 BrainSystem 在逐兵循环前调；本兵上一 tick 决策过）：把本兵要用的区块解析进 ChunkView、
     * 预调属性；predict = 在测量样本里，另按预计输入写各内核的键。只读世界与本兵状态，不抽数、不登记、不写任何共享表；此时 prepare 还没跑，绑定的是上一 tick 的假人
     */
    default void mtFork(io.github.noncontextual.playerecho.brain.mt.MtBuffer buf, long tick, boolean predict) {}

    /** 决策摘要每行的宿主部分（输入帧、目标、寻路摘要；只读） */
    default String decisionDigest() {
        return "-";
    }
}
