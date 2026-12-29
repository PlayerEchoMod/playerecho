package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.skill.*;
import io.github.noncontextual.playerecho.brain.skill.escape.GapTechnique;
import io.github.noncontextual.playerecho.brain.skill.style.Displacement;
import org.junit.jupiter.api.Test;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * AC-PARAM-6⑪（审计 #8、10-31 审计 #8；param_layers §4.1 表）：真实入口 EngageSlot 主选择 / 逃生入口——同档两选项频率与偏好归一值差 ≤ z 个标准误
 * （适合度不同也不影响，只当门）；异档时低档频率 = 0。地面近战 / 直接追击是带档的选项（I10）
 */
class DecisionEntryTest {
    static final int N = 20_000;
    static final double Z = 4.89;

    static final class Habits implements HabitView {
        final Map<String, Double> m = new HashMap<>();

        public double num(String path, double fallback) {
            return m.getOrDefault(path, fallback);
        }

        public String str(String path, String fallback) {
            return fallback;
        }
    }

    interface FixtureMove extends Displacement.Source {
        @Override default double preference(HabitView h) { return GapTechnique.windShare(h, "escape:windLunge".equals(id())); }
        @Override default int tier(HabitView h) { return Proficiency.optionTier(h, id()); }
        @Override default Displacement movement(SkillContext c) {
            return new Displacement(GapTechnique.WIND_EXPOSURE, Displacement.SAFE_GAP, ItemIds.WIND);
        }
    }

    static final class Fake implements FixtureMove {
        final String id;
        final double suit;
        boolean ok = true;

        Fake(String id, double suit) {
            this.id = id;
            this.suit = suit;
        }

        public String id() { return id; }
        public Set<Purpose> purposes() { return Set.of(Purpose.ATTACK); }
        public boolean ready(SkillContext c) { return ok; }
        public double suitability(SkillContext c) { return suit; }
        public double value(SkillContext c) { return suit; }
        public SkillRun start(SkillContext c) { return new SkillRun(this, Purpose.ATTACK, Band.MAIN, 0, c.snap.tick, null); }
        public Interruptibility interruptibility(SkillRun r) { return Interruptibility.ANY; }
        public Status tick(SkillRun r, SkillContext c, IntentSink out) { return Status.RUNNING; }
    }

    private final Habits h = new Habits();
    private final Snapshot s = new Snapshot();
    private final Rng rng = Rng.seeded(11);
    private final SkillContext c = new SkillContext(s, null, null, h, Purpose.ATTACK, rng);

    DecisionEntryTest() {
        Snapshot.EnemyView t = new Snapshot.EnemyView();
        t.id = 1;
        t.visible = true;
        t.pos = new Vec3(0, 0, 10);
        t.dist = 10;
        s.targets.add(t);
    }

    private Map<String, Integer> decide(EngageSlot slot) {
        slot.picks().clear();
        SkillRun mount = new SkillRun(slot, null, Band.MAIN, 0, 0, null);
        for (int i = 0; i < N; i++) {
            s.tick = i;
            slot.decide(c, mount);
        }
        return new HashMap<>(slot.picks());
    }

    private EngageSlot slot(double a, double b) {
        return new EngageSlot(List.of(new EngageSlot.Candidate("optA", new Fake("a", a), "w.a"), new EngageSlot.Candidate("optB", new Fake("b", b), "w.b")), null, null, null);
    }

    @Test
    void aClearlyBetterMoveIsTakenWhateverHeLikes() {
        h.m.put("w.a", 0.05);
        h.m.put("w.b", 0.9);
        h.m.put("mace.pursueWeight", 0.6);
        assertEquals(N, decide(slot(6, 1)).getOrDefault("optA", 0));
        assertEquals(N, decide(slot(-4, -4)).getOrDefault("pursue", 0), "上天都不如留在地上");
    }

    @Test
    void preferenceDecidesNearTies() {
        h.m.put("w.a", 0.6);
        h.m.put("w.b", 0.4);
        Map<String, Integer> got = decide(slot(5, 5));
        double fr = got.getOrDefault("optA", 0) / (double) N;
        assertEquals(0.6, fr, Z * Math.sqrt(0.6 * 0.4 / N));
        assertEquals(N, got.getOrDefault("optA", 0) + got.getOrDefault("optB", 0));
    }

    /** 不会的招不进比较；会得少的按做得成的概率打折 */
    @Test
    void proficiencyLowersTheWorthInsteadOfForbidding() {
        h.m.put("w.a", 0.5);
        h.m.put("w.b", 0.5);
        h.m.put("tier.optA", 1.0);
        h.m.put("tier.optB", 3.0);
        var skilled = new double[1];
        class Priced implements Opener {
            final String id;
            Priced(String id) { this.id = id; }
            public String id() { return id; }
            public double preference(HabitView h) { return .5; }
            public double value(SkillContext c, double chance) { return skilled[0] = 9 * chance; }
            public Set<Purpose> purposes() { return Set.of(Purpose.ATTACK); }
            public boolean ready(SkillContext c) { return true; }
            public double suitability(SkillContext c) { return 1; }
            public SkillRun start(SkillContext c) { return new SkillRun(this, Purpose.ATTACK, Band.MAIN, 0, c.snap.tick, null); }
            public Interruptibility interruptibility(SkillRun r) { return Interruptibility.ANY; }
            public Status tick(SkillRun r, SkillContext c, IntentSink out) { return Status.RUNNING; }
        }
        var both = new EngageSlot(List.of(new EngageSlot.Candidate("optA", new Priced("a"), "w.a"), new EngageSlot.Candidate("optB", new Priced("b"), "w.b")), null, null, null);
        assertEquals(N, decide(both).getOrDefault("optB", 0));
        var alone = new EngageSlot(List.of(new EngageSlot.Candidate("optA", new Priced("a"), "w.a")), null, null, null);
        assertEquals(N, decide(alone).getOrDefault("optA", 0), "只会一点也比留在原地强");
        assertEquals(3, skilled[0], 1e-9);
    }

    @Test
    void maceFallsToNextTierWhenTopUnavailable() {
        h.m.put("w.a", 0.3);
        h.m.put("w.b", 0.1);
        h.m.put("mace.pursueWeight", 0.6);
        h.m.put("tier.optA", 3.0);
        h.m.put("tier.optB", 2.0);
        h.m.put("tier.pursuit", 1.0);
        Fake a = new Fake("a", 1);
        a.ok = false;
        EngageSlot slot = new EngageSlot(List.of(new EngageSlot.Candidate("optA", a, "w.a"), new EngageSlot.Candidate("optB", new Fake("b", 1), "w.b")), null, null, null);
        // Q8：最高档用不了，这一 tick 落到组内下一档（optB 拿空战组全部份额，optA 0）。
        // AI 助手 11-01 按作者次序裁决改判据，不是放宽（MACE §4.4.9）：原判据"optB 频率 = 1"（追击档 1 被挡掉）见 AC 附录 A；追击另一组按权重：optB 0.1 / 0.7、追击 0.6 / 0.7
        Map<String, Integer> got = decide(slot);
        assertEquals(0, got.getOrDefault("optA", 0).intValue());
        double p = 0.1 / 0.7, fr = got.getOrDefault("optB", 0) / (double) N, se = Math.sqrt(p * (1 - p) / N);
        System.out.printf(Locale.ROOT, "AC-PARAM-6⑪ EngageSlot fall-through optB: %.4f vs %.4f, n %d, z %.2f%n", fr, p, N, (fr - p) / se);
        assertEquals(p, fr, Z * se);
        assertEquals(N, got.getOrDefault("optB", 0) + got.getOrDefault("pursue", 0));
    }

    /** 近处空中组和地面按 engage.air 分偏好；只在差不多时有用 */
    @Test
    void airHabitSplitsNearTiesUpClose() {
        Snapshot.EnemyView t = s.target();
        t.inReach = true;
        t.dist = 2.5;
        t.pos = new Vec3(0, 0, 2.5);
        h.m.put("w.a", 0.1);
        h.m.put("w.b", 0.1);
        h.m.put("mace.opener.ground", 0.1);
        h.m.put("engage.air", 0.5);
        Map<String, Integer> got = decide(slot(0, 0));
        double p = 1 / 3.0;
        assertEquals(p, got.getOrDefault("groundMelee", 0) / (double) N, Z * Math.sqrt(p * (1 - p) / N));
        h.m.put("engage.air", 1.0);
        assertEquals(0, decide(slot(0, 0)).getOrDefault("groundMelee", 0));
        assertEquals(N, decide(slot(-9, -9)).getOrDefault("groundMelee", 0), "再爱上天，亏太多也不去");
    }

    /** M5-A 起逃生做法进候选集：同档两项权重比 = escape.windLunge（适合度只当门）；异档按 档 / 3 缩放，不再只留最高档 */
    @Test
    void escapeTechniqueWeightsSameTierByShareTierScales() {
        Fake pearl = new Fake("escape:windPearl", 1), lunge = new Fake("escape:windLunge", 0.2);
        var slot = new io.github.noncontextual.playerecho.brain.skill.escape.EscapeSlot(null).add(pearl, () -> true).add(lunge, () -> true);
        Skill tp = technique(slot, "escape:windPearl"), tl = technique(slot, "escape:windLunge");
        assertTrue(tp.feasible(c) && tl.feasible(c));
        for (String k : new String[]{"tier.windThrow", "tier.pearlThrow", "tier.spearStab"}) h.m.put(k, 2.0);
        h.m.put("escape.windLunge", 0.3);
        double wp = io.github.noncontextual.playerecho.brain.skill.Skill.weight(tp, h, 0), wl = io.github.noncontextual.playerecho.brain.skill.Skill.weight(tl, h, 0);
        assertTrue(wp > 0 && wl > 0);
        assertEquals(0.3, wl / (wp + wl), 1e-9);
        h.m.put("tier.pearlThrow", 1.0);
        wp = io.github.noncontextual.playerecho.brain.skill.Skill.weight(tp, h, 0);
        wl = io.github.noncontextual.playerecho.brain.skill.Skill.weight(tl, h, 0);
        assertEquals(0.3 * 2 / (0.7 * 1 + 0.3 * 2), wl / (wp + wl), 1e-9, "windPearl 档 min(2, 1) = 1、windLunge 档 2：按 档 / 3 缩放");
    }

    static Skill technique(io.github.noncontextual.playerecho.brain.skill.escape.EscapeSlot slot, String id) {
        for (Skill k : slot.techniques()) if (k.id().equals(id)) return k;
        throw new AssertionError("no technique " + id);
    }

    /** 第 6 步审计 #1：空集（地面近战权重 0、没有可用的起跳）走实际 tick()：不再按距离兜底成地面近战；权重 > 0 时照常地面近战 */
    @Test
    void emptySetClearsGroundMode() {
        Snapshot.EnemyView t = s.target();
        t.inReach = true;
        t.dist = 2.5;
        t.pos = new Vec3(0, 0, 2.5);
        s.self.onGround = true;
        s.self.pos = Vec3.ZERO;
        h.m.put("mace.opener.ground", 0.0);
        h.m.put("tier.swing", 2.0);
        EngageSlot slot = new EngageSlot(List.of(), null, null, null);
        SkillRun mount = new SkillRun(slot, null, Band.MAIN, 0, 0, null);
        List<Intent> out = new ArrayList<>();
        for (int i = 0; i < 50; i++) {
            s.tick = 1000 + i;
            slot.tick(mount, c, out::add);
            assertFalse(slot.ground(), "tick " + i + ": empty set must not fall through to ground melee");
        }
        // 地面近战重新可用：下一个决策点（每 tick 以 1 / decideEvery 的概率）选中后照常地面近战
        h.m.put("mace.opener.ground", 0.15);
        boolean ground = false;
        for (int i = 0; i < 400 && !ground; i++) {
            s.tick++;
            slot.tick(mount, c, out::add);
            ground = slot.ground();
        }
        assertTrue(ground, "ground weight > 0: ground melee after the next decision point");
    }
}
