package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.assign.UnitDraw;
import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.ResolvedProfile;
import io.github.noncontextual.playerecho.brain.skill.*;
import org.junit.jupiter.api.Test;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 一套大脑 S4（design/one_brain.md §3、AC-BRAIN-4 的单元部分）：Engage 决策点的组权重 engage.air、珍珠风弹独立成开局表的一项、
 * 珍珠风弹的关键原子含 windThrow（珍珠 3 档、风弹 1 档的兵不再被当作熟练）
 */
class EngageS4Test {
    @Test void highDragonWaitsWithoutStartingLiftsAndResumesWhenLow() {
        var f = new MaceSkillsTest();
        f.s.target().dragon = true;
        f.s.target().crosshair = f.s.target().inReach = false;
        f.s.target().pos = new Vec3(0, 80, 0);
        f.s.target().dist = 80;
        var slot = new EngageSlot(List.of(), null, null, null);
        var r = new SkillRun(slot, null, Band.MAIN, 0, 0, null);
        for (int t = 0; t < 200; t++) {
            f.s.tick = t;
            slot.tick(r, f.ctx, f.out::add);
            assertEquals("wait", slot.state());
            assertTrue(slot.approach(), "host can still finish the known command journey");
            assertTrue(slot.picks().isEmpty());
        }
        assertFalse(f.out.stream().anyMatch(i -> Boolean.TRUE.equals(i.get(Channel.JUMP))));
        assertTrue(f.out.stream().anyMatch(i -> i.has(Channel.LOOK)));
        f.s.target().pos = new Vec3(0, 0, 2);
        f.s.target().dist = 2;
        f.s.target().inReach = true;
        f.s.tick++;
        slot.tick(r, f.ctx, f.out::add);
        assertNotEquals("wait", slot.state());
    }
    static final int N = 20_000;
    static final double Z = 4.89;

    /** 珍珠风弹选项档 = min(pearlThrow, windThrow, maceSmash) */
    @Test
    void pearlWindNeedsWindThrow() {
        DecisionEntryTest.Habits h = new DecisionEntryTest.Habits();
        h.m.put("tier.pearlThrow", 3.0);
        h.m.put("tier.windThrow", 1.0);
        h.m.put("tier.maceSmash", 3.0);
        assertEquals(1, Proficiency.optionTier(h, MaceAir.Lift.PEARL.key));
        assertEquals(1, Proficiency.optionTier(h, MaceAir.Lift.PEARL_ANGLED.key));
        h.m.put("tier.windThrow", 3.0);
        assertEquals(3, Proficiency.optionTier(h, MaceAir.Lift.PEARL.key));
    }

    /** 近了：空战组每项 × engage.air、地面组 × (1 − engage.air)，同档时空战组份额 = a·w / (a·w + (1 − a)·g) */
    @Test
    void groupWeightSplitsAirAndGround() {
        DecisionEntryTest.Habits h = new DecisionEntryTest.Habits();
        Snapshot s = new Snapshot();
        Snapshot.EnemyView t = new Snapshot.EnemyView();
        t.id = 7;
        t.visible = true;
        t.inReach = true;
        t.pos = new Vec3(0, 0, 2.5);
        t.dist = 2.5;
        s.targets.add(t);
        s.self.onGround = true;
        SkillContext c = new SkillContext(s, null, null, h, Purpose.ATTACK, Rng.seeded(5));
        h.m.put("w.a", 0.3);
        h.m.put("mace.opener.ground", 0.1);
        for (String k : new String[]{"tier.optA", "tier.swing"}) h.m.put(k, 2.0);
        EngageSlot slot = new EngageSlot(List.of(new EngageSlot.Candidate("optA", new DecisionEntryTest.Fake("a", 1), "w.a")), null, null, null);
        SkillRun mount = new SkillRun(slot, null, Band.MAIN, 0, 0, null);
        for (double a : new double[]{0.25, 0.5, 0.75}) {
            h.m.put("engage.air", a);
            slot.picks().clear();
            for (int i = 0; i < N; i++) {
                s.tick = i;
                slot.decide(c, mount);
            }
            double p = a * 0.3 / (a * 0.3 + (1 - a) * 0.1), fr = slot.picks().getOrDefault("optA", 0) / (double) N, se = Math.sqrt(p * (1 - p) / N);
            System.out.printf(Locale.ROOT, "AC-BRAIN-4 engage.air %.2f: air share %.4f vs %.4f, z %.2f%n", a, fr, p, (fr - p) / se);
            assertEquals(p, fr, Z * se, "engage.air " + a);
        }
        // 偏好表覆盖直接当最终权重（GameTest 强制选用）：不乘组权重
        h.m.put("engage.air", 0.25);
        assertEquals(0.3, slot.weight("optA", "w.a", c, Map.of()), 1e-12);
        assertEquals(1.0, slot.weight("optA", "w.a", c, Map.of("optA", 1.0)), 1e-12);
    }

    /**
     * 开局表中心（照报）：指挥官 / 士兵各抽 400 名，mace.opener 各项的平均份额与解析后中心（全局 × 兵种 mul，再归一）一致到 0.03；
     * 珍珠风弹是独立一项，不再借风弹跳的份额相乘
     */
    @Test
    void openerSharesFollowCentres() throws Exception {
        ContentRegistry reg = ContentRegistry.load(ContentRegistry.classpath());
        for (String type : new String[]{"commander", "soldier"}) {
            Map<String, Double> sum = new TreeMap<>(), centre = null;
            int n = 400;
            for (int i = 0; i < n; i++) {
                long seed = type.hashCode() * 131L + i;
                ResolvedProfile p = UnitDraw.unit(reg, type, Rng.seeded(seed), seed).profile();
                if (centre == null) centre = p.prefs("maceOpener", Map.of());
                for (String k : centre.keySet()) sum.merge(k, p.num("mace.opener." + k, Double.NaN), Double::sum);
            }
            double total = centre.values().stream().mapToDouble(Double::doubleValue).sum();
            StringBuilder rep = new StringBuilder("AC-BRAIN-4 opener " + type + ":");
            for (String k : centre.keySet()) {
                double mean = sum.get(k) / n, want = centre.get(k) / total;
                rep.append(String.format(Locale.ROOT, " %s %.3f (centre %.3f)", k, mean, want));
                assertEquals(want, mean, 0.03, type + " " + k);
            }
            System.out.println(rep);
            assertTrue(centre.containsKey("pearlWind"), "pearlWind is an opener entry");
        }
    }
}
