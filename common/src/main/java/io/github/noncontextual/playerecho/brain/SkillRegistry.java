package io.github.noncontextual.playerecho.brain;

import io.github.noncontextual.playerecho.brain.BrainHost.Mount;
import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.MountRole;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.data.ProfParams;
import io.github.noncontextual.playerecho.brain.skill.Skill;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;

/** S2c §2.1 */
public final class SkillRegistry {
    /** 粗粒度阶段，枚举序 = 表内先后 */
    public enum Stage {
        /** 反射、装备不变量 */
        HEAD,
        /** 装备整备、空中砸击与恢复、空中逃生 */
        AIR,
        /** 增益药 → 进食 → 拉开 → 补给 → 隐身（R10、R1、R9） */
        SUSTAIN,
        /** Engage、起飞、下高处、碗、逃生、弓 */
        BODY,
        /** 车道（出门、姿态）→ 打法挂载 → 指令技能（原旧近战段 → 命令段的位置，R2、R3） */
        PREPARE_FIGHT, ATTACK, FIGHT_COMMAND,
        /** 读打法本 tick 写的阶段（Snapshot.fight，原「读旧段的门」R4、R5） */
        READS_FIGHT,
        /** "挂在最后，不改已有技能的先后"的惯例位（只为 R11） */
        TAIL
    }

    /**
     * 挂载层怎么拦：GATED = Mount.gated（门假的 tick 整个不 tick、不抽签）；FREEZE = freeze 包装（照 tick，被包的技能不跑、保持 RUNNING）；
     * HANDSFREE = 挂载层不拦（技能自己判手空不空，或没有门）。一个挂载可以同时 FREEZE + GATED
     */
    public enum EntryKind { GATED, FREEZE, HANDSFREE }

    /** 表内位置 */
    public record Slot(Stage stage, int order) implements Comparable<Slot> {
        public int compareTo(Slot o) {
            int c = stage.compareTo(o.stage);
            return c != 0 ? c : Integer.compare(order, o.order);
        }

        @Override
        public String toString() {
            return stage + "/" + order;
        }
    }

    public static final class Entry {
        final String id;
        final Skill skill;
        private final String policy;
        Band band;
        ProfParams prof;
        HabitView habit;
        Rng rng;
        MountRole role;
        Slot slot;
        BooleanSupplier freeze;
        final List<BooleanSupplier> gates = new ArrayList<>();
        final List<String> after = new ArrayList<>();
        boolean tierOptional;
        /** 需要层可行性的声明前提（N3 §2.1：道具只进可行性；与技能 ready() 取与）；null = 只看 ready() */
        Predicate<io.github.noncontextual.playerecho.brain.core.Snapshot> feasible;
        Predicate<Set<Skill>> start;

        private Entry(String id, Skill skill, String policy) {
            this.id = Objects.requireNonNull(id);
            this.policy = policy;
            this.skill = Objects.requireNonNull(skill, id);
        }

        public static Entry of(String id, Skill skill) {
            return new Entry(id, skill, id);
        }

        static Entry attack(io.github.noncontextual.playerecho.brain.skill.style.FightStyle style) {
            return new Entry(style.id(), style, SkillClaims.ATTACK);
        }

        public Entry band(Band b) { band = b; return this; }

        /** 挂载参数（档表那一格；null = 无） */
        public Entry prof(ProfParams p) { prof = p; return this; }

        public Entry habit(HabitView h) { habit = h; return this; }

        public Entry rng(Rng r) { rng = r; return this; }

        public Entry role(MountRole r) { role = r; return this; }

        /** 可行性前提（多为 SkillClaims.Item.has：物品前提只在这里进需要层，不进门、不进需要的权重） */
        public Entry feasible(Predicate<io.github.noncontextual.playerecho.brain.core.Snapshot> f) { feasible = Objects.requireNonNull(f); return this; }

        public Entry start(Predicate<Set<Skill>> g) { start = g; return this; }

        /** 表内位置（每条一个） */
        public Entry at(Stage s, int order) {
            if (slot != null) throw new IllegalStateException("skill registry: '" + id + "' placed twice");
            slot = new Slot(s, order);
            return this;
        }

        public Entry freeze(BooleanSupplier g) {
            if (freeze != null) throw new IllegalStateException("skill registry: '" + id + "' has two freeze gates");
            freeze = Objects.requireNonNull(g);
            return this;
        }

        public Entry gated(BooleanSupplier g) {
            gates.add(Objects.requireNonNull(g));
            return this;
        }

        /** 依赖必须先登记。 */
        public Entry after(String... ids) {
            Collections.addAll(after, ids);
            return this;
        }

        /** 显式档 0（prof == null）不挂：技巧读挂载参数，没有档就没有这个技巧 */
        public Entry tierOptional() {
            tierOptional = true;
            return this;
        }

        public String id() { return id; }

        public Skill skill() { return skill; }

        public MountRole role() { return role; }

        public Rng rng() { return rng; }

        public BooleanSupplier freezeGate() { return freeze; }

        public List<BooleanSupplier> gates() { return Collections.unmodifiableList(gates); }

        public SkillClaims.Decl decl() { return SkillClaims.of(policy); }

        public Set<EntryKind> kinds() {
            EnumSet<EntryKind> k = EnumSet.noneOf(EntryKind.class);
            if (freeze != null) k.add(EntryKind.FREEZE);
            if (!gates.isEmpty()) k.add(EntryKind.GATED);
            if (k.isEmpty()) k.add(EntryKind.HANDSFREE);
            return k;
        }

        /** 组装次序与改前手写一致：先 freeze 包技能，再按登记顺序叠 gated，再标角色；有可行性前提的最后带上 */
        Mount mount(BiFunction<Skill, BooleanSupplier, Skill> freezer) {
            BooleanSupplier f = freezeGate();
            var declaration = decl();
            Mount m = new Mount(f == null ? skill : freezer.apply(skill, f), band, prof, habit, rng(),
                    declaration == null ? Set.of() : declaration.claims());
            for (BooleanSupplier g : gates()) m = m.gated(g);
            m = m.as(role);
            if (feasible != null) m = m.feasible(feasible);
            return start == null ? m : m.start(start);
        }

        @Override
        public String toString() {
            return id + "@" + slot;
        }
    }

    private final BiFunction<Skill, BooleanSupplier, Skill> freezer;
    private final List<Entry> entries = new ArrayList<>();

    /** freezer = 宿主的 freeze 包装（MacePack.freeze），注册表不复制它的语义 */
    public SkillRegistry(BiFunction<Skill, BooleanSupplier, Skill> freezer) {
        this.freezer = freezer;
    }

    public Entry add(Entry e) {
        if (e.slot == null) throw new IllegalStateException("skill registry: '" + e.id + "' has no position");
        if (e.band == null) throw new IllegalStateException("skill registry: '" + e.id + "' has no band");
        if (e.rng() == null) throw new IllegalStateException("skill registry: '" + e.id + "' has no rng stream");
        if (entry(e.id) != null) throw new IllegalStateException("skill registry: '" + e.id + "' registered twice");
        for (Entry x : entries)
            if (x.slot.equals(e.slot)) throw new IllegalStateException("skill registry: '" + x.id + "' and '" + e.id + "' share position " + e.slot);
        for (String dep : e.after)
            if (entries.stream().noneMatch(x -> x.id.equals(dep)))
                throw new IllegalStateException("skill registry: '" + e.id + "' declares after(\"" + dep + "\") but '" + dep
                        + "' is not registered yet (register dependencies first; check the id)");
        entries.add(e);
        try {
            validate();
        } catch (IllegalStateException ex) {
            entries.remove(entries.size() - 1);
            throw ex;
        }
        return e;
    }

    /** 全表（登记顺序） */
    public List<Entry> entries() {
        return Collections.unmodifiableList(entries);
    }

    /** 全表按位置排好 */
    public List<Entry> ordered() {
        List<Entry> out = new ArrayList<>(entries);
        out.sort(Comparator.comparing(e -> e.slot));
        return out;
    }

    public Entry entry(String id) {
        for (Entry e : entries) if (e.id.equals(id)) return e;
        return null;
    }

    public List<Mount> list() {
        List<Mount> out = new ArrayList<>();
        for (Entry e : ordered()) if (!(e.tierOptional && e.prof == null)) out.add(e.mount(freezer));
        return out;
    }

    public List<String> undeclared() {
        return entries.stream().filter(e -> e.decl() == null).map(Entry::id).toList();
    }

    private void validate() {
        for (Entry e : entries) {
            for (String dep : e.after) {
                Entry d = entry(dep);
                if (d.slot.compareTo(e.slot) >= 0)
                    throw new IllegalStateException("skill registry: '" + e.id + "' at " + e.slot + " must come after '" + dep
                            + "' at " + d.slot + " (declared after)");
            }
        }
    }

    // ---- 构造等价（X1 第 1 步验收）----

    /** 挂载层包法（从挂载结构反推，旧手写列与注册表生成的列用同一规则认） */
    public static Set<EntryKind> kinds(Mount m, Predicate<Skill> frozen) {
        EnumSet<EntryKind> k = EnumSet.noneOf(EntryKind.class);
        if (frozen.test(m.skill())) k.add(EntryKind.FREEZE);
        if (m.gate() != null) k.add(EntryKind.GATED);
        if (k.isEmpty()) k.add(EntryKind.HANDSFREE);
        return k;
    }

    /** 一条挂载的签名：(regOrder, 技能 id, 包装类, band, role, rng 流身份, 包法) */
    public static String signature(Mount m, int regOrder, Predicate<Skill> frozen) {
        return regOrder + ":" + m.skill().id() + "[" + m.skill().getClass().getName() + "] " + m.band() + " " + m.role()
                + " rng@" + Integer.toHexString(System.identityHashCode(m.rng())) + " " + kinds(m, frozen);
    }

    /**
     * 两份同一视图的挂载逐位比较：技能实例（underlying 同一对象）、包装类、id、band、role、rng / prof / habit 同一对象、包法、有无 feasible。
     * base = 这个视图在整张表里的起始 regOrder。返回不一致描述，空 = 等价
     */
    public static List<String> diff(String column, int base, List<Mount> expected, List<Mount> actual, Predicate<Skill> frozen) {
        List<String> out = new ArrayList<>();
        if (expected.size() != actual.size()) out.add(column + ": size " + expected.size() + " (old) vs " + actual.size() + " (registry)");
        for (int i = 0; i < Math.max(expected.size(), actual.size()); i++) {
            Mount a = i < expected.size() ? expected.get(i) : null, b = i < actual.size() ? actual.get(i) : null;
            if (a != null && b != null && same(a, b, frozen)) continue;
            out.add(column + " #" + i + ": old " + (a == null ? "-" : signature(a, base + i, frozen))
                    + " | registry " + (b == null ? "-" : signature(b, base + i, frozen)));
        }
        return out;
    }

    static boolean same(Mount a, Mount b, Predicate<Skill> frozen) {
        return a.skill().underlying() == b.skill().underlying() && a.skill().getClass() == b.skill().getClass() && a.skill().id().equals(b.skill().id())
                && a.band() == b.band() && Objects.equals(a.role(), b.role()) && a.rng() == b.rng() && a.prof() == b.prof() && a.habit() == b.habit()
                && kinds(a, frozen).equals(kinds(b, frozen)) && (a.feasible() == null) == (b.feasible() == null);
    }
}
