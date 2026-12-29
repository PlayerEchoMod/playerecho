package io.github.noncontextual.playerecho.brain;

import io.github.noncontextual.playerecho.brain.BrainHost.Mount;
import io.github.noncontextual.playerecho.brain.SkillRegistry.Entry;
import io.github.noncontextual.playerecho.brain.core.GlobalRng;
import io.github.noncontextual.playerecho.brain.core.MountRole;
import io.github.noncontextual.playerecho.brain.core.Need;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.data.ProfParams;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.skill.Skill;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;
import io.github.noncontextual.playerecho.brain.skill.ranged.TntCart;
import io.github.noncontextual.playerecho.brain.skill.ranged.TridentThrow;
import io.github.noncontextual.playerecho.brain.skill.style.Approach;
import io.github.noncontextual.playerecho.brain.skill.style.AttackRoster;
import io.github.noncontextual.playerecho.brain.skill.style.CrossbowStyle;
import io.github.noncontextual.playerecho.brain.skill.style.FightStyle;
import io.github.noncontextual.playerecho.brain.skill.style.KnockStyle;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.EnumSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.*;

/** S2c §2.1 / §4. */
class SkillLayoutTest {
    /** 没锤视图（档位全有）：技能 band role 流 习惯 参数（= 改前士兵列） freeze gated（第 3 步起） */
    private static final String OLD_SOLDIER = """
            totem REFLEX REFLEX unit unit - - -
            maceDefence REFLEX REFLEX defence unit - - -
            normalizer BASELINE POSTURE unit unit - - -
            buff COMMAND POSTURE unit unit - - -
            sustain MAIN R_HEAL unit unit eat - sustain@SOLDIER
            retreat MAIN R_RETREAT unit unit eat - retreat@SOLDIER
            restock COMMAND R_SUPPLY unit unit - - -
            invisibility COMMAND R_SUPPLY unit unit - - -
            lift COMMAND R_COMMAND unit mace - lift@SOLDIER -
            descend ESCAPE CARRIER unit unit - descend@SOLDIER -
            bowl ESCAPE CONSTRAINT unit unit - - -
            escape ESCAPE R_RETREAT unit unit - - escape@SOLDIER
            bow MAIN R_FIGHT unit unit - - bow@SOLDIER
            portalExit MAIN BACKGROUND unit unit - - portalExit@SOLDIER
            postureKeep MAIN BACKGROUND unit unit - - -
            tntCart MAIN R_FIGHT tntCart unit - - tntCart@SOLDIER
            tridentThrow MAIN R_FIGHT tridentThrow unit - - tridentThrow@SOLDIER
            reachAttack MAIN POSTURE unit unit - - reachAttack@SOLDIER
            kineticUse MAIN POSTURE unit unit - - kineticUse@SOLDIER
            pearlCatch MAIN POSTURE unit unit - - pearlCatch@SOLDIER
            fight MAIN R_FIGHT unit unit - - fight@SOLDIER
            endRing COMMAND R_STATION unit unit - - -
            portalFollow COMMAND R_COMMAND unit unit - - -
            follow COMMAND R_COMMAND unit unit - - follow@SOLDIER
            moveTo COMMAND R_COMMAND unit unit - - moveTo@SOLDIER
            regroup COMMAND R_COMMAND unit unit - - regroup@SOLDIER
            stand COMMAND R_STATION unit unit - - -
            wander COMMAND R_STATION unit unit - - -
            idle COMMAND R_IDLE idle unit - - -
            jumpReset REFLEX REFLEX unit unit jumpReset - -
            shieldReact REFLEX REFLEX unit unit shield - -
            comboBreak REFLEX REFLEX unit unit combo - -
            engage MAIN R_FIGHT unit unit - - -
            sprintTail MAIN R_FIGHT unit unit - - -
            crowd MAIN R_FIGHT crowd unit - - -
            keepRange MAIN R_FIGHT unit unit - - -
            strafe PARALLEL R_FIGHT unit unit strafe - -
            shieldUse PARALLEL POSTURE unit unit shield - -
            crossbow BASELINE POSTURE unit unit - - -
            aimTrack BASELINE BACKGROUND unit unit aim - -
            compose BASELINE BACKGROUND compose unit - - -
            pickup COMMAND R_SUPPLY unit unit - - -
            webEscape ESCAPE R_UNTRAP web unit - - webEscape@SOLDIER
            mend COMMAND R_HEAL unit unit - - -
            buffHeal COMMAND R_HEAL unit unit - - -
            ceremony COMMAND POSTURE unit unit - - -
            blastDefence REFLEX REFLEX blast unit - - -
            webPlay ESCAPE REFLEX webPlay unit - - -
            douse COMMAND POSTURE unit unit - - -
            """;

    private static final List<String> SKILLS = List.of("escape", "totem", "maceDefence", "normalizer", "loadout", "descend", "bowl", "smash",
            "recovery", "slot", "buff", "sustain", "retreat", "restock", "invisibility", "lift", "bow", "fight", "idle", "jumpReset", "shieldReact",
            "comboBreak", "engage", "sprintTail", "crowd", "keepRange", "strafe", "aimTrack", "reachAttack", "kineticUse", "pearlCatch", "shieldUse", "crossbow", "compose", "pickup", "webEscape", "mend", "buffHeal", "ceremony",
            "endRing", "portalFollow", "follow", "moveTo", "regroup", "stand", "wander", "portalExit", "postureKeep", "blastDefence", "webPlay", "tntCart", "tridentThrow", "douse");
    private static final List<String> STREAMS = List.of("unit", "recovery", "smash", "slot", "defence", "idle", "compose", "web", "crowd", "blast", "webPlay", "tntCart", "tridentThrow");
    private static final List<String> PROFS = List.of("eat", "combo", "shield", "aim", "jumpReset", "strafe");
    /** N3 §2.1 起每个 NEED 角色只服务一个需要（改前 R_HEAL / R_ENGAGE 是同一个 {HEAL, FIGHT}，表里记作 R_HEAL_FIGHT） */
    private static final Map<MountRole, String> ROLES = roles();
    private static Map<MountRole, String> roles() {
        Map<MountRole, String> m = new HashMap<>();
        m.put(MountRole.REFLEX, "REFLEX"); m.put(MountRole.CARRIER, "CARRIER"); m.put(MountRole.BACKGROUND, "BACKGROUND");
        m.put(MountRole.POSTURE, "POSTURE"); m.put(MountRole.CONSTRAINT, "CONSTRAINT"); m.put(SkillLayout.R_HEAL, "R_HEAL");
        m.put(SkillLayout.R_FIGHT, "R_FIGHT");
        m.put(SkillLayout.R_AVOID, "R_AVOID"); m.put(SkillLayout.R_SUPPLY, "R_SUPPLY"); m.put(SkillLayout.R_COMMAND, "R_COMMAND"); m.put(SkillLayout.R_IDLE, "R_IDLE");
        m.put(SkillLayout.R_UNTRAP, "R_UNTRAP"); m.put(SkillLayout.R_STATION, "R_STATION"); m.put(SkillLayout.R_RETREAT, "R_RETREAT");
        return m;
    }

    /** 桩零件与反查名字（同一对象 = 同一个名字） */
    private static final class Stubs {
        final Set<SkillClaims.Fact> facts = EnumSet.noneOf(SkillClaims.Fact.class);
        final Map<String, Skill> skills = new HashMap<>();
        final Map<String, Rng> rngs = new HashMap<>();
        final Map<String, ProfParams> profs = new HashMap<>();
        final Map<String, HabitView> habits = new HashMap<>();
        final SkillGates gates;
        final Map<Object, String> name = new IdentityHashMap<>();

        Stubs(boolean allTiers) {
            this(allTiers, null);
        }

        Stubs(boolean allTiers, SkillGates supplied) {
            gates = supplied == null ? new SkillGates(facts::contains) : supplied;
            for (String id : SKILLS) {
                if (id.equals("fight")) continue;
                Skill s = switch (id) {
                    case TntCart.ID -> new TntCart(null, null);
                    case TridentThrow.ID -> new TridentThrow(null);
                    case "reachAttack" -> new io.github.noncontextual.playerecho.brain.skill.style.ReachAttack();
                    case "kineticUse" -> new io.github.noncontextual.playerecho.brain.skill.style.KineticUse();
                    case "pearlCatch" -> new io.github.noncontextual.playerecho.brain.skill.mace.PearlCatch();
                    default -> SkillRegistryTest.skill(id);
                };
                skills.put(id, s);
                name.put(s, id);
            }
            for (String k : STREAMS) put(rngs, k, Rng.seeded(k.hashCode()));
            name.put(GlobalRng.INSTANCE, "global");
            for (String k : PROFS) {
                boolean optional = k.equals("jumpReset") || k.equals("strafe") || k.equals("shield");
                ProfParams p = allTiers || !optional ? new ProfParams() {
                    public int tier() { return 1; }
                    public String method() { return k; }
                    public io.github.noncontextual.playerecho.brain.core.Dist dist(String key) { throw new IllegalArgumentException(key); }
                    public double num(String key, double fallback) { return fallback; }
                } : null;
                profs.put(k, p);
                if (p != null) name.put(p, k);
            }
            for (String k : List.of("unit", "mace")) put(habits, k, new HabitView() {
                public double num(String key, double fallback) { return fallback; }

                public String str(String key, String fallback) { return fallback; }
            });
        }

        private <T> void put(Map<String, T> m, String k, T v) {
            m.put(k, v);
            name.put(v, k);
        }

        String of(Object o) {
            return o == null ? "-" : name.getOrDefault(o, "?" + o);
        }

        SkillRegistry build(AttackRoster.Attack... extra) {
            var attacks = new AttackRoster().add(new CrossbowStyle()).add(new KnockStyle());
            for (String id : List.of(TntCart.ID, TridentThrow.ID))
                attacks.add((FightStyle) skills.get(id), rngs.get(id));
            for (String id : List.of("reachAttack", "kineticUse", "pearlCatch"))
                attacks.add((FightStyle) skills.get(id), rngs.get("unit"));
            for (var a : extra) attacks.add(a.style(), a.rng());
            var mounts = attacks.mount(new Approach(null));
            put(skills, "fight", mounts.fight());
            return SkillLayout.register(new SkillRegistry(SkillRegistryTest.Frozen::new), new SkillLayout.Parts() {
                public Skill skill(String id) { return skills.get(id); }

                public Rng rng(String stream) { return rngs.get(stream); }

                public ProfParams prof(String key) { return profs.get(key); }

                public HabitView habit(String key) { return habits.get(key); }

                public SkillGates gates() { return gates; }
            }, mounts);
        }
    }

    private static List<String> rows(Stubs k, SkillRegistry r) {
        List<Mount> mounts = r.list();
        List<Entry> entries = new ArrayList<>();
        for (Entry e : r.ordered()) if (!(e.tierOptional && e.prof == null)) entries.add(e);
        assertEquals(entries.size(), mounts.size());
        List<String> out = new ArrayList<>();
        for (int i = 0; i < mounts.size(); i++) {
            Mount m = mounts.get(i);
            Entry e = entries.get(i);
            Skill s = m.skill().underlying();
            String band = String.valueOf(m.band());
            List<String> gated = new ArrayList<>();
            for (BooleanSupplier g : e.gates()) gated.add(k.of(g));
            assertEquals(e.freezeGate() != null, m.skill() instanceof SkillRegistryTest.Frozen, e + " freeze wrapping");
            assertEquals(!gated.isEmpty(), m.gate() != null, e + " gate");
            out.add(String.join(" ", k.of(s), band, ROLES.getOrDefault(m.role(), "?" + m.role()), k.of(m.rng()), k.of(m.habit()), k.of(m.prof()),
                    k.of(e.freezeGate()), gated.isEmpty() ? "-" : String.join(",", gated)));
        }
        return out;
    }

    private static List<String> rows(String table) {
        List<String> out = new ArrayList<>();
        for (String l : table.split("\n")) if (!l.isBlank()) out.add(l.strip());
        return out;
    }

    static SkillRegistry registry() {
        return registry(null);
    }

    static SkillRegistry registry(SkillGates gates) {
        return new Stubs(true, gates).build();
    }

    private static final Set<String> MACE_ONLY = Set.of("smash", "engageSlotEscape", "engageSlot");

    @Test
    void soldierOrderAndStreamIdentitiesSurviveTheMerge() {
        Stubs k = new Stubs(true);
        SkillRegistry r = k.build();
        List<String> soldier = rows(OLD_SOLDIER);
        soldier.add(3, "loadout MAIN POSTURE unit mace - loadout@SOLDIER -");
        soldier.add(4, "recovery ESCAPE CARRIER recovery mace - - -");
        List<String> actual = rows(k, r);
        List<String> shared = new ArrayList<>();
        for (int i = 0; i < actual.size(); i++)
            if (!MACE_ONLY.contains(r.ordered().get(i).id())) shared.add(actual.get(i));
        assertEquals(soldier.stream().map(SkillLayoutTest::structure).toList(),
                shared.stream().map(SkillLayoutTest::structure).toList());
        assertEquals(54, actual.size());
        assertSame(k.rngs.get("smash"), r.entry("smash").rng());
        assertSame(k.rngs.get("slot"), r.entry("engageSlot").rng());
        assertSame(r.entry("engageSlot").rng(), r.entry("engageSlotEscape").rng());
        assertSame(r.entry("engageSlot").skill(), r.entry("engageSlotEscape").skill());
        List<String> ids = r.ordered().stream().map(Entry::id).toList();
        assertTrue(ids.indexOf("engageSlotEscape") < ids.indexOf("sustain"));
        assertTrue(ids.indexOf("engageSlot") < ids.indexOf("fight"));
    }

    private static String structure(String row) {
        return String.join(" ", java.util.Arrays.copyOf(row.split(" "), 6));
    }

    @Test
    void maceMountsAreInertWithoutGearAndAnExistingMacroMayFinish() {
        Stubs k = new Stubs(true);
        SkillRegistry r = k.build();
        for (String id : MACE_ONLY) {
            Entry entry = r.entry(id);
            assertFalse(entry.gates().getFirst().getAsBoolean(), id);
            assertEquals(SkillClaims.Item.MACE, entry.decl().requires());
        }
        k.facts.add(SkillClaims.Fact.CARRIES);
        for (String id : MACE_ONLY) assertTrue(r.entry(id).gates().getFirst().getAsBoolean(), id);
        k.facts.clear();
        k.facts.add(SkillClaims.Fact.SLOT);
        assertFalse(r.entry("smash").gates().getFirst().getAsBoolean());
        assertTrue(r.entry("engageSlot").gates().getFirst().getAsBoolean());
        assertTrue(r.entry("engageSlotEscape").gates().getFirst().getAsBoolean());
    }

    @Test
    void portalExitRunsBeforeTheMeleeSegmentAndEveryCommandSkill() {
        List<String> ids = registry().ordered().stream().map(Entry::id).toList();
        int exit = ids.indexOf("portalExit");
        assertTrue(exit >= 0);
        assertEquals(exit + 1, ids.indexOf("postureKeep"));
        assertTrue(exit < ids.indexOf("fight"));
        assertFalse(ids.contains("melee"));
        for (String cmd : SkillLayout.COMMAND_CANDIDATES) assertTrue(exit < ids.indexOf(cmd), cmd);
        assertFalse(ids.contains("offhand"));
    }

    @Test
    void tierZeroTechniquesAreNotMounted() {
        List<String> ids = new Stubs(false).build().list().stream().map(m -> m.skill().underlying().id()).toList();
        for (String gone : List.of("jumpReset", "shieldReact", "strafe", "shieldUse")) assertFalse(ids.contains(gone), gone);
        assertTrue(ids.contains("comboBreak") && ids.contains("aimTrack"));
    }

    @Test
    void itemPreconditionsEnterTheNeedLayerOnlyAsFeasibility() {
        SkillRegistry r = registry();
        assertEquals(List.of("invisibility", "mend", "buffHeal"),
                r.entries().stream().filter(e -> e.feasible != null).map(Entry::id).toList());
        for (Mount m : r.list()) if (m.feasible() != null) assertEquals(MountRole.Kind.NEED, m.role().kind(), m.skill().id());
    }

    @Test
    void needMountsExceptCommandAndIdleCarryAFeasibilityStartGate() {
        for (Mount m : registry().list()) {
            boolean need = m.role() != null && m.role().kind() == MountRole.Kind.NEED;
            assertEquals(m.skill().underlying() instanceof Skill.HandOffer || need && !m.role().serves(Need.COMMAND) && !m.role().serves(Need.IDLE), m.start() != null, m.skill().id());
        }
    }

    @Test
    void oneRegistrationSuppliesBothGatesAndASelectableAttack() {
        class Example implements FightStyle {
            boolean aiming;
            public String id() { return "testAttack"; }
            public boolean ready(SkillContext c) { return true; }
            public SkillRun start(SkillContext c) { throw new UnsupportedOperationException(); }
            public Status tick(SkillRun r, SkillContext c, IntentSink out) { return Status.RUNNING; }
            public Set<Resource> requested(Set<Resource> declared, Snapshot s) {
                return aiming ? Set.of(Resource.LOOK) : Set.of(Resource.HANDS);
            }
        }
        var style = new Example();
        Stubs k = new Stubs(true);
        var attack = new AttackRoster.Attack(style, Rng.seeded(42));
        var registry = k.build(attack);
        assertEquals(List.of(), registry.undeclared());
        var mount = registry.list().stream().filter(m -> m.skill() == style).findFirst().orElseThrow();
        assertSame(attack.rng(), mount.rng());
        assertEquals(SkillLayout.R_FIGHT, mount.role());
        assertEquals(5, SkillClaims.layer(registry.entry(style.id()).decl().id()));
        var candidates = new CandidateSets(List.of(new CandidateSets.Entry(style, mount.habit(),
                () -> mount.start().test(Set.of()), () -> 0)));
        k.facts.addAll(Set.of(SkillClaims.Fact.LOADOUT, SkillClaims.Fact.FIGHTING, SkillClaims.Fact.RETREAT));
        assertTrue(mount.gate().getAsBoolean());
        assertTrue(k.gates.peek(style.id()));
        assertSame(style, candidates.choose(Need.FIGHT, new Snapshot(), mount.habit(), mount.rng(), null));
        style.aiming = true;
        assertFalse(mount.gate().getAsBoolean());
        assertFalse(k.gates.open(style.id()));
        assertFalse(k.gates.peek(style.id()));
        assertNull(candidates.choose(Need.FIGHT, new Snapshot(), mount.habit(), mount.rng(), style));
        assertThrows(IllegalArgumentException.class, () -> new Stubs(true).build(attack, attack));
    }
}
