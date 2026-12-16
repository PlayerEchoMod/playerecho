package io.github.noncontextual.playerecho.brain;

import io.github.noncontextual.playerecho.brain.BrainHost.Mount;
import io.github.noncontextual.playerecho.brain.SkillRegistry.Entry;
import io.github.noncontextual.playerecho.brain.SkillRegistry.EntryKind;
import io.github.noncontextual.playerecho.brain.SkillRegistry.Stage;
import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.MountRole;
import io.github.noncontextual.playerecho.brain.core.Range;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Dist;
import io.github.noncontextual.playerecho.brain.data.ProfParams;
import io.github.noncontextual.playerecho.brain.skill.Interruptibility;
import io.github.noncontextual.playerecho.brain.core.Purpose;
import io.github.noncontextual.playerecho.brain.skill.Skill;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.*;

/**
 * X1 注册表（design/x1_registry_n3.md §3、§4 第 1 / 2b 步）：一张表按 阶段 → 序号 排，两个视图按条目的视图限定过滤；挂载组装次序、档 0 不挂、
 * after 在每个视图里校验、构造等价比较。真实那张表逐视图对照改前两列在 SkillLayoutTest。
 */
class SkillRegistryTest {
    static Skill skill(String id) {
        return new Skill() {
            public String id() { return id; }
            public Set<Purpose> purposes() { return Set.of(); }
            public boolean ready(SkillContext c) { return true; }
            public double suitability(SkillContext c) { return 1; }
            public Range effectiveRange(SkillContext c) { return new Range(0, 0); }
            public SkillRun start(SkillContext c) { throw new UnsupportedOperationException(); }
            public Interruptibility interruptibility(SkillRun r) { return Interruptibility.NEVER; }
            public Status tick(SkillRun r, SkillContext c, IntentSink out) { return Status.RUNNING; }
            public String toString() { return id; }
        };
    }

    /** 测试用 freeze 包装：只为认出"包过一层" */
    static final class Frozen implements Skill {
        final Skill inner;
        final BooleanSupplier gate;

        Frozen(Skill inner, BooleanSupplier gate) { this.inner = inner; this.gate = gate; }

        public String id() { return inner.id(); }
        public Set<Purpose> purposes() { return inner.purposes(); }
        public boolean ready(SkillContext c) { return inner.ready(c); }
        public double suitability(SkillContext c) { return inner.suitability(c); }
        public Range effectiveRange(SkillContext c) { return inner.effectiveRange(c); }
        public SkillRun start(SkillContext c) { return inner.start(c); }
        public Interruptibility interruptibility(SkillRun r) { return inner.interruptibility(r); }
        public Status tick(SkillRun r, SkillContext c, IntentSink out) { return gate.getAsBoolean() ? inner.tick(r, c, out) : Status.RUNNING; }
        public Skill underlying() { return inner.underlying(); }
    }

    static final Predicate<Skill> FROZEN = s -> s instanceof Frozen;

    static final ProfParams TIER = new ProfParams() {
        public int tier() { return 1; }
        public String method() { return "legacy"; }
        public Dist dist(String key) { throw new IllegalArgumentException(key); }
        public double num(String key, double fallback) { return fallback; }
    };

    private static SkillRegistry registry() {
        return new SkillRegistry(Frozen::new);
    }

    private static Entry e(String id, Rng rng) {
        return Entry.of(id, skill(id)).band(Band.MAIN).rng(rng).role(MountRole.POSTURE);
    }

    private static List<String> ids(List<Mount> l) {
        List<String> out = new ArrayList<>();
        for (Mount m : l) out.add(m.skill().id());
        return out;
    }

    @Test
    void sortsByStageThenOrderWithOneRandomStreamPerEntry() {
        Rng a = Rng.seeded(1), b = Rng.seeded(2);
        SkillRegistry r = registry();
        r.add(e("legacy", a).at(Stage.FIGHT_COMMAND, 10));
        r.add(e("head", a).at(Stage.HEAD, 20));
        r.add(e("tail", a).at(Stage.TAIL, 10));
        r.add(e("eat", b).at(Stage.SUSTAIN, 20));
        r.add(e("buff", a).at(Stage.SUSTAIN, 10));
        assertEquals(List.of("head", "buff", "eat", "legacy", "tail"), ids(r.list()));
        assertSame(b, r.list().get(2).rng());
    }

    @Test
    void mountAssemblyMatchesHandWrittenComposition() {
        Rng rng = Rng.seeded(3);
        int[] evaluated = {0, 0};
        BooleanSupplier freeze = () -> true, g1 = () -> { evaluated[0]++; return false; }, g2 = () -> { evaluated[1]++; return true; };
        Skill s = skill("x");
        SkillRegistry r = registry();
        Entry x = r.add(Entry.of("x", s).band(Band.ESCAPE).prof(TIER).rng(rng).role(MountRole.CARRIER).freeze(freeze).gated(g1).gated(g2)
                .at(Stage.HEAD, 10));
        assertEquals(EnumSet.of(EntryKind.FREEZE, EntryKind.GATED), x.kinds());
        Mount built = r.list().get(0);
        Mount hand = new Mount(new Frozen(s, freeze), Band.ESCAPE, TIER, null, rng).gated(g1).gated(g2).as(MountRole.CARRIER);
        assertEquals(List.of(), SkillRegistry.diff("soldier", 0, List.of(hand), List.of(built), FROZEN));
        assertTrue(built.skill() instanceof Frozen f && f.gate == freeze && f.inner == s);
        // 门按登记顺序短路，同 Mount.gated 连写
        assertFalse(built.gate().getAsBoolean());
        assertArrayEquals(new int[]{1, 0}, evaluated);
        assertEquals(EnumSet.of(EntryKind.HANDSFREE), e("plain", rng).kinds());
        assertEquals(EnumSet.of(EntryKind.GATED), e("g", rng).gated(g2).kinds());
    }

    @Test
    void rejectsASecondFreezeGate() {
        Rng rng = Rng.seeded(11);
        assertThrows(IllegalStateException.class, () -> e("twice", rng).freeze(() -> true).freeze(() -> true));
    }

    @Test
    void tierOptionalWithoutTierIsNotMounted() {
        Rng rng = Rng.seeded(4);
        SkillRegistry r = registry();
        r.add(e("jumpReset", rng).tierOptional().at(Stage.READS_FIGHT, 10));
        r.add(e("strafe", rng).prof(TIER).tierOptional().at(Stage.READS_FIGHT, 20));
        r.add(e("crossbow", rng).at(Stage.READS_FIGHT, 30));
        assertEquals(List.of("strafe", "crossbow"), ids(r.list()));
    }

    @Test
    void afterUnregisteredDependencyThrows() {
        Rng rng = Rng.seeded(5);
        SkillRegistry r = registry();
        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> r.add(e("retreat", rng).at(Stage.SUSTAIN, 30).after("sustain")));
        assertTrue(ex.getMessage().contains("'retreat'") && ex.getMessage().contains("'sustain'"), ex.getMessage());
        assertTrue(r.entries().isEmpty());
    }

    @Test
    void afterViolatedPositionThrows() {
        Rng rng = Rng.seeded(6);
        SkillRegistry r = registry();
        r.add(e("sustain", rng).at(Stage.SUSTAIN, 20));
        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> r.add(e("retreat", rng).at(Stage.SUSTAIN, 10).after("sustain")));
        assertTrue(ex.getMessage().contains("'retreat'") && ex.getMessage().contains("SUSTAIN/20"), ex.getMessage());
        assertEquals(1, r.entries().size(), "the rejected entry is not kept");
        // 阶段比序号先比：后一阶段的小序号也算在后面
        r.add(e("melee", rng).at(Stage.FIGHT_COMMAND, 1).after("sustain"));
    }

    @Test
    void afterConstrainsBothEntriesInTheSharedOrder() {
        Rng rng = Rng.seeded(7);
        SkillRegistry r = registry();
        r.add(e("engageSlot", rng).at(Stage.BODY, 10));
        r.add(e("melee", rng).at(Stage.FIGHT_COMMAND, 10).after("engageSlot"));
        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> r.add(e("early", rng).at(Stage.HEAD, 5).after("engageSlot")));
        assertTrue(ex.getMessage().contains("'early'") && ex.getMessage().contains("'engageSlot'"), ex.getMessage());
    }

    @Test
    void duplicatesThrow() {
        Rng rng = Rng.seeded(8);
        SkillRegistry r = registry();
        r.add(e("a", rng).at(Stage.HEAD, 10));
        assertThrows(IllegalStateException.class, () -> r.add(e("a", rng).at(Stage.HEAD, 20)), "duplicate id");
        assertThrows(IllegalStateException.class, () -> r.add(e("b", rng).at(Stage.HEAD, 10)), "one list: positions are unique");
        assertThrows(IllegalStateException.class, () -> e("c", rng).at(Stage.HEAD, 1).at(Stage.HEAD, 2));
        assertThrows(IllegalStateException.class, () -> r.add(e("d", rng)));
    }

    @Test
    void diffSeesOrderStreamAndWrapping() {
        Rng a = Rng.seeded(9), b = Rng.seeded(10);
        Skill x = skill("x"), y = skill("y");
        Mount mx = new Mount(x, Band.MAIN, null, null, a).as(MountRole.POSTURE), my = new Mount(y, Band.MAIN, null, null, a).as(MountRole.POSTURE);
        assertEquals(List.of(), SkillRegistry.diff("c", 0, List.of(mx, my), List.of(mx, my), FROZEN));
        assertEquals(2, SkillRegistry.diff("c", 0, List.of(mx, my), List.of(my, mx), FROZEN).size());
        assertEquals(1, SkillRegistry.diff("c", 0, List.of(mx), List.of(new Mount(x, Band.MAIN, null, null, b).as(MountRole.POSTURE)), FROZEN).size());
        assertEquals(1, SkillRegistry.diff("c", 0, List.of(mx), List.of(mx.gated(() -> true)), FROZEN).size());
        assertEquals(1, SkillRegistry.diff("c", 0, List.of(mx), List.of(new Mount(new Frozen(x, () -> true), Band.MAIN, null, null, a).as(MountRole.POSTURE)), FROZEN).size());
        assertEquals(1, SkillRegistry.diff("c", 0, List.of(mx), List.of(mx.as(MountRole.REFLEX)), FROZEN).size());
        // 长度不同：一条长度 + 缺的那一位
        assertEquals(2, SkillRegistry.diff("c", 0, List.of(mx, my), List.of(mx), FROZEN).size());
    }
}
