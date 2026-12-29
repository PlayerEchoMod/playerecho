package io.github.noncontextual.playerecho.brain;

import io.github.noncontextual.playerecho.brain.SkillClaims.Decl;
import io.github.noncontextual.playerecho.brain.SkillClaims.Fact;
import io.github.noncontextual.playerecho.brain.SkillClaims.Facts;
import io.github.noncontextual.playerecho.brain.SkillClaims.Holds;
import io.github.noncontextual.playerecho.brain.SkillClaims.Ignore;
import io.github.noncontextual.playerecho.brain.SkillClaims.Interrupt;
import io.github.noncontextual.playerecho.brain.skill.Skill.Resource;
import io.github.noncontextual.playerecho.brain.skill.Skill;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.*;

/**
 * P4 G1（perf_p4.md §3.2）：预编译门表与改前逐行求值逐次相同。参照 = 改前 SkillClaims 的 running / free / ignored / triggered / heldBody 原样抄在
 * 下面（Old），不读预编译表。事实随机（每组按一个密度抽，占用稀疏到稠密都有），比较结果与读事实的序列（短路位置、读事实的次数与顺序）。
 * L-099：门表只由 static 初始化里的不可变数据建成，没有原地会变的输入；每组事实都是新的，SkillGates 的有状态部分（打断表挂起）另用两份执行器对跑。
 */
class GateTablesTest {
    /** 改前的逐行求值（SkillClaims 3ed8957f 原样，int3 0690baa5 的这几个方法与之相同） */
    static final class Old {
        static final Map<Decl, Set<String>> PREEMPTS = new java.util.IdentityHashMap<>();

        static {
            for (Decl x : SkillClaims.decls()) {
                Set<String> skills = new LinkedHashSet<>();
                for (Interrupt r : SkillClaims.interrupts()) {
                    Decl hd = SkillClaims.of(r.holder());
                    if (r.preempting().equals(SkillClaims.entry(x.id())) && hd != null && r.ignoreHolder()) skills.add(hd.skill());
                }
                PREEMPTS.put(x, skills);
            }
        }

        static boolean running(Decl x, Facts f) {
            if (SkillClaims.selfBlind().contains(x.skill())) return false;
            for (Holds h : SkillClaims.holds()) if (h.skill().equals(x.skill()) && f.is(h.fact())) return true;
            return false;
        }

        static boolean triggered(Decl x, Interrupt r, Facts f) {
            Decl p = SkillClaims.of(r.preempting());
            if (p == null) return false;
            if (r.when() != null && !r.when().eval(f)) return false;
            for (Holds h : SkillClaims.holds()) if (h.skill().equals(p.skill()) && f.is(h.fact()) && !ignoredByLine(x, h, f, true)) {
                if (h.resources().stream().noneMatch(x.claims()::contains) || f.held(h).stream().anyMatch(x.claims()::contains)) return true;
            }
            return r.event() != null && r.event().eval(f);
        }

        static boolean ignoredByLine(Decl x, Holds h, Facts f, boolean handoffOnly) {
            for (Ignore i : SkillClaims.ignores())
                if ((i.handoff() || !handoffOnly) && i.appliesTo(x) && (i.holder() == null || i.holder() == h.fact()) && i.when().eval(f)) return true;
            return false;
        }

        static boolean preempts(Decl x, String skill) {
            return PREEMPTS.getOrDefault(x, Set.of()).contains(skill);
        }

        static boolean ignored(Decl x, Holds h, Facts f) {
            return preempts(x, h.skill()) || ignoredByLine(x, h, f, false);
        }

        static boolean free(Decl x, Facts f) {
            for (Holds h : SkillClaims.holds()) {
                if (h.skill().equals(x.skill()) || Collections.disjoint(h.resources(), x.claims())) continue;
                if (f.is(h.fact()) && !ignored(x, h, f) && !Collections.disjoint(f.held(h), x.claims())) return false;
            }
            return true;
        }

        static boolean derived(Decl x, Facts f) {
            return free(x, f) && x.when().eval(f);
        }

        static boolean gate(Decl x, Facts f, boolean suspended) {
            return !suspended && x.always().eval(f) && (running(x, f) || derived(x, f));
        }

        static Set<Resource> heldBody(String skill, Facts f) {
            EnumSet<Resource> out = EnumSet.noneOf(Resource.class);
            boolean body = false;
            for (Holds h : SkillClaims.holds())
                if (h.skill().equals(skill) && f.is(h.fact())) {
                    out.addAll(f.held(h));
                    body |= !Collections.disjoint(f.held(h), SkillClaims.BODY);
                }
            return body ? out : EnumSet.noneOf(Resource.class);
        }
    }

    private static void roll(Random r, boolean[] v) {
        double p = new double[]{0.03, 0.1, 0.3, 0.6, 0.9}[r.nextInt(5)];
        for (int i = 0; i < v.length; i++) v[i] = r.nextDouble() < p;
    }

    /** 随机事实 + 读事实记录 */
    static final class Rec implements Facts {
        final boolean[] v = new boolean[Fact.values().length];
        final List<Fact> log = new ArrayList<>();
        boolean reduced;

        @Override
        public Set<Resource> held(Holds h) {
            if (!reduced) return h.resources();
            return switch (h.fact()) {
                case LIFT, SLOT -> Set.of(Resource.CARRIER, Resource.LEGS, Resource.LOOK);
                case SUSTAIN -> Set.of(Resource.HANDS);
                default -> h.resources();
            };
        }

        @Override
        public boolean is(Fact f) {
            log.add(f);
            return v[f.ordinal()];
        }

        List<Fact> take() {
            List<Fact> l = new ArrayList<>(log);
            log.clear();
            return l;
        }
    }

    private static void same(boolean want, List<Fact> wantLog, boolean got, Rec f, String what) {
        List<Fact> gotLog = f.take();
        if (want != got || !wantLog.equals(gotLog)) fail(what + ": old " + want + " " + wantLog + " / tables " + got + " " + gotLog);
    }

    @Test
    void tablesMatchRowByRowEvaluation() {
        Random rnd = new Random(0x6a7e5L);
        Rec f = new Rec();
        Set<String> skills = new LinkedHashSet<>();
        for (Holds h : SkillClaims.holds()) skills.add(h.skill());
        skills.add("nobody");
        long combos = 0;
        for (int trial = 0; trial < 20_000; trial++) {
            roll(rnd, f.v);
            f.reduced = (trial & 1) != 0;
            for (Decl x : SkillClaims.decls()) {
                SkillClaims.Plan p = SkillClaims.plan(x);
                assertSame(x, p.decl());
                boolean w;
                List<Fact> wl;
                w = Old.running(x, f); wl = f.take(); same(w, wl, p.running(f), f, x + " running");
                w = Old.free(x, f); wl = f.take(); same(w, wl, p.free(f), f, x + " free");
                w = Old.derived(x, f); wl = f.take(); same(w, wl, p.derived(f), f, x + " derived");
                for (boolean sus : new boolean[]{false, true}) {
                    w = Old.gate(x, f, sus); wl = f.take(); same(w, wl, p.gate(f, sus), f, x + " gate " + sus);
                }
                List<Interrupt> rows = p.rows();
                for (int i = 0; i < rows.size(); i++) {
                    w = Old.triggered(x, rows.get(i), f); wl = f.take(); same(w, wl, p.triggered(i, f), f, x + " triggered " + rows.get(i));
                    combos++;
                }
                combos++;
            }
            for (String s : skills) {
                Set<Resource> want = Old.heldBody(s, f);
                List<Fact> wl = f.take();
                Set<Resource> got = SkillClaims.heldBody(s, f);
                assertEquals(want, got, s + " heldBody");
                assertEquals(wl, f.take(), s + " heldBody reads");
            }
        }
        assertTrue(combos >= 100_000, "combos " + combos);
    }

    @Test
    void lookupTablesMatchLinearScans() {
        Set<String> skills = new LinkedHashSet<>();
        for (Holds h : SkillClaims.holds()) skills.add(h.skill());
        for (Decl d : SkillClaims.decls()) skills.add(d.skill());
        for (String s : skills) {
            assertEquals(SkillClaims.holds().stream().filter(h -> h.skill().equals(s)).toList(), SkillClaims.holdsOf(s), s);
            List<Decl> want = new ArrayList<>();
            for (Decl d : SkillClaims.decls()) if (d.skill().equals(s)) want.add(d);
            assertEquals(want, SkillClaims.declsOf(s), s);
        }
        for (Decl d : SkillClaims.decls()) {
            SkillClaims.Plan p = SkillClaims.plan(d);
            assertSame(p, SkillClaims.plan(d.id()));
            List<Interrupt> rows = SkillClaims.interrupts().stream()
                    .filter(r -> r.holder().equals(SkillClaims.entry(d.id())) && SkillClaims.of(r.preempting()) != null)
                    .toList();
            assertEquals(rows, p.rows(), d.id());
        }
        assertNull(SkillClaims.plan("unknown"));
    }

    @Test
    void statefulGatesMatchTheRecordedTrace() throws Exception {
        List<String> baseline;
        try (var in = GateTablesTest.class.getResourceAsStream("/arch/skill_gate_trace.tsv")) {
            assertNotNull(in, "recorded skill gate trace (perf_p4.md §3.2, pvp_riptide_mace_cart.md)");
            baseline = new String(in.readAllBytes(), StandardCharsets.UTF_8).lines().toList();
        }
        assertEquals(baseline, statefulGateDigests(), "gate results, fact order and abandon callbacks across 20,000 ticks");
    }

    /** AG1128 R14 */
    private static List<String> statefulGateDigests() throws Exception {
        Random rnd = new Random(0x51a7eL);
        Rec f = new Rec();
        List<String> calls = new ArrayList<>(), digests = new ArrayList<>();
        SkillGates gates = new SkillGates(f);
        for (Interrupt r : SkillClaims.interrupts()) {
            gates.onAbandon(r.holder(), () -> calls.add(r.holder()));
        }
        var mountsByPolicy = SkillLayoutTest.registry(gates).entries().stream().collect(
                java.util.stream.Collectors.groupingBy(SkillRegistry.Entry::decl));
        List<String> ids = new ArrayList<>();
        for (Decl d : SkillClaims.decls()) {
            var entries = mountsByPolicy.get(d);
            if (entries == null) ids.add(d.id());
            else for (var entry : entries) ids.add(entry.id());
        }
        List<BooleanSupplier> mounts = ids.stream().map(gates::gate).toList();
        List<Predicate<Set<Skill>>> starts = ids.stream().map(gates::start).toList();
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        StringBuilder trace = new StringBuilder();
        roll(rnd, f.v);
        for (int tick = 0; tick < 20_000; tick++) {
            for (int k = rnd.nextInt(4); k > 0; k--) f.v[rnd.nextInt(f.v.length)] ^= true;
            if (rnd.nextInt(200) == 0) roll(rnd, f.v);
            for (int i = 0; i < ids.size(); i++) {
                recordGate(trace, mounts.get(i).getAsBoolean(), f);
                recordGate(trace, gates.open(ids.get(i)), f);
            }
            for (int i = 0; i < starts.size(); i++) {
                recordGate(trace, starts.get(i).test(Set.of()), f);
            }
            for (String id : ids) {
                recordGate(trace, gates.peek(id), f);
                recordGate(trace, gates.suspended(id), f);
            }
            trace.append(calls).append('\n');
            calls.clear();
            digest.update(trace.toString().getBytes(StandardCharsets.UTF_8));
            trace.setLength(0);
            if ((tick + 1) % 1000 == 0) {
                digests.add((tick + 1) + "\t" + HexFormat.of().formatHex(digest.digest()));
            }
        }
        return digests;
    }

    private static void recordGate(StringBuilder trace, boolean open, Rec f) {
        trace.append(open ? '+' : '-');
        for (Fact fact : f.log) trace.append(fact.name()).append(',');
        trace.append('\n');
        f.log.clear();
    }
}
