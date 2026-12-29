package io.github.noncontextual.playerecho.brain.core;

import io.github.noncontextual.playerecho.brain.data.HabitView;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

/** 战中风格漂移（design/mace_defence_drift_design.md Part B）：AC-DRIFT-1 / 2 / 3 / 4 / 6 的单元部分 */
class StyleDriftTest {
    private static final List<String> CANDS = List.of("critTiming", "sprintHit", "plainHit", "hitSelect", "pCrit", "kbDisplacement", "hitBait", "backstab");

    private static HabitView tags() {
        Map<String, Double> t = Map.of("drift.tags.engage.sprintHit", 0.5, "drift.tags.engage.critTiming", 0.5, "drift.tags.engage.kbDisplacement", 0.3,
                "drift.tags.engage.hitBait", -0.3, "drift.tags.engage.backstab", 0.3, "drift.tags.maceDef.sidestep", 0.3,
                "drift.tags.maceDef.shield", -0.3, "drift.tags.maceDef.cover", -0.5);
        return new HabitView() {
            @Override
            public double num(String path, double fallback) {
                return t.getOrDefault(path, fallback);
            }

            @Override
            public String str(String path, String fallback) {
                return fallback;
            }
        };
    }

    private static String pick(Map<String, Double> w, Rng rng) {
        double sum = 0;
        for (double v : w.values()) sum += v;
        double x = rng.nextDouble() * sum;
        String last = null;
        for (Map.Entry<String, Double> e : w.entrySet()) {
            last = e.getKey();
            x -= e.getValue();
            if (x < 0) return last;
        }
        return last;
    }

    /** 合成一场对打的快照序列：自身血、被连、对手位置 / 受伤动画 / 吃 */
    private static Snapshot snap(Random r, long tick, Snapshot.EnemyView e) {
        Snapshot s = new Snapshot();
        s.tick = tick;
        s.self.pos = Vec3.ZERO;
        s.self.hp = 1 + r.nextInt(20);
        s.self.hitsInRow = r.nextInt(5);
        s.self.mainHandClass = "sword";
        e.id = 9;
        e.visible = r.nextDouble() < 0.9;
        e.pos = new Vec3(2 + r.nextDouble() * 3, 0, 0);
        e.estVel = new Vec3(r.nextGaussian() * 0.2, 0, 0);
        e.hurtTime = r.nextDouble() < 0.1 ? 10 : Math.max(0, e.hurtTime - 1);
        e.eating = r.nextDouble() < 0.05;
        e.viewDelay = 2;
        s.targets.add(e);
        s.report.hitEntity = r.nextDouble() < 0.1;
        s.report.hitId = 9;
        return s;
    }

    /**
     * AC-DRIFT-1：k = 0 的兵与关掉漂移的同种子兵，10,000 个决策点的权重表与抽中的候选逐项相同，回血线逐项相同。
     * 关掉漂移 = 不调 weigh / healShift；k = 0 = 照常更新 s、调 weigh(w, 0·s) / healShift(enter, s, 0)
     */
    @Test
    void ac_drift_1_kZeroIdentity() {
        Random r = new Random(11);
        StyleDrift d = new StyleDrift();
        Snapshot.EnemyView e = new Snapshot.EnemyView();
        Rng a = Rng.seeded(5), b = Rng.seeded(5);
        HabitView h = tags();
        int moved = 0;
        for (int i = 0; i < 10_000; i++) {
            Snapshot s = snap(r, i, e);
            d.update(s, 3, 150);
            if (Math.abs(d.s()) > 0.05) moved++;
            Map<String, Double> w = new LinkedHashMap<>();
            for (String c : CANDS) w.put(c, r.nextDouble());
            Map<String, Double> drifted = StyleDrift.weigh(w, 0 * d.s(), h, "engage");
            assertSame(w, drifted, "k = 0 must return the same map");
            assertEquals(pick(w, a), pick(drifted, b), "pick at " + i);
            double enter = 6 + r.nextDouble() * 8;
            assertEquals(enter, StyleDrift.healShift(enter, d.s(), 0));
        }
        assertTrue(moved > 1000, "s never moved: " + moved);
    }

    /** AC-DRIFT-2：s* 对自身血单调不增（血降 → s* 不增）、hitsInRow 2 → 3 恰减 0.5（未饱和）、a 0 → −1 增 0.2；s 每 tick 变化 ≤ |s* − s| / τ；同输入同输出 */
    @Test
    void ac_drift_2_rules() {
        int points = 0;
        for (double diff = -1; diff <= 1.0001; diff += 0.2) {
            for (double chase = 0; chase <= 1.0001; chase += 0.25) {
                for (int combo = 0; combo <= 1; combo++) {
                    double prev = Double.POSITIVE_INFINITY;
                    for (double h = 20; h >= 4; h -= 1) {
                        double st = StyleDrift.star(StyleDrift.clamp((h - 12) / 8, -1, 1), diff, combo, chase);
                        assertTrue(st <= prev + 1e-12, "s* rose as hp fell");
                        prev = st;
                        points++;
                        double hpT = StyleDrift.clamp((h - 12) / 8, -1, 1);
                        double raw = 0.35 * hpT + 0.35 * diff + 0.2 * chase;
                        // 被连 2 → 3：未饱和（raw 与 raw − 0.5 都在 [−1, 1]）时恰减 0.5
                        if (raw >= -0.5 && raw <= 1) assertEquals(0.5, StyleDrift.star(hpT, diff, 0, chase) - StyleDrift.star(hpT, diff, 1, chase), 1e-12);
                        // a 0 → −1（chaseT 0 → 1）：未饱和时恰增 0.2
                        double raw0 = 0.35 * hpT + 0.35 * diff - 0.5 * combo;
                        if (raw0 >= -1 && raw0 <= 0.8) assertEquals(0.2, StyleDrift.star(hpT, diff, combo, 1) - StyleDrift.star(hpT, diff, combo, 0), 1e-12);
                    }
                }
            }
        }
        assertTrue(points >= 1000, "grid " + points);
        Random r = new Random(3);
        StyleDrift d1 = new StyleDrift(), d2 = new StyleDrift();
        Snapshot.EnemyView e1 = new Snapshot.EnemyView(), e2 = new Snapshot.EnemyView();
        Random r1 = new Random(9), r2 = new Random(9);
        for (int i = 0; i < 2000; i++) {
            double before = d1.s();
            Snapshot s1 = snap(r1, i, e1);
            d1.update(s1, 3, 120);
            d2.update(snap(r2, i, e2), 3, 120);
            assertTrue(Math.abs(d1.s() - before) <= Math.abs(d1.sStar() - before) / 120 + 1e-12);
            assertEquals(d1.s(), d2.s(), "same input same output");
        }
    }

    /**
     * AC-DRIFT-3：w × prefsUnit × exp(k·s·drift) 归一后抽 20,000 次，频率与期望差 ≤ 4 个标准误；去掉一个不可用候选同样成立且其频率 = 0；
     * healAt.enter 平移后在 [10, 14]（作者 11-04：低于 10 必开吃）
     */
    @Test
    void ac_drift_3_weights() {
        HabitView h = tags();
        Map<String, Double> base = Map.of("sidestep", 0.5, "shield", 0.35, "cover", 0.15);
        Map<String, Double> unit = Map.of("sidestep", 1.3, "shield", 0.8, "cover", 1.1);
        double k = 0.9, s = -0.7;
        for (int drop = -1; drop < 3; drop++) {
            List<String> all = List.of("sidestep", "shield", "cover");
            java.util.Set<String> feasible = new java.util.LinkedHashSet<>(all);
            if (drop >= 0) feasible.remove(all.get(drop));
            Map<String, Double> w = new LinkedHashMap<>();
            for (String c : all) w.put(c, base.get(c) * unit.get(c));
            double sum = 0;
            Map<String, Double> expect = new LinkedHashMap<>();
            for (String c : feasible) {
                double v = w.get(c) * Math.exp(k * s * h.num("drift.tags.maceDef." + c, 0));
                expect.put(c, v);
                sum += v;
            }
            w.keySet().retainAll(feasible);
            Map<String, Double> got = StyleDrift.weigh(w, k * s, h, "maceDef");
            double total = got.values().stream().mapToDouble(Double::doubleValue).sum();
            assertEquals(feasible, got.keySet());
            for (String c : feasible) assertEquals(expect.get(c) / sum, got.get(c) / total, 1e-12, c);
        }
        Random r = new Random(1);
        for (int i = 0; i < 10_000; i++) {
            double enter = 10 + r.nextDouble() * 4, sh = StyleDrift.healShift(enter, r.nextDouble() * 2 - 1, r.nextDouble() * 1.5);
            assertTrue(sh >= 10 && sh <= 14, "heal shift " + sh);
        }
    }

    /** AC-DRIFT-4 ①：只改看不见的那部分（对手在墙后吃、看不见时的受伤动画）→ Ĥ 与 s 的 trace 逐项相同（1,000 种子） */
    @Test
    void ac_drift_4_noLeak() {
        for (long seed = 0; seed < 1000; seed++) {
            Random r1 = new Random(seed), r2 = new Random(seed), hide = new Random(seed * 31 + 7);
            StyleDrift a = new StyleDrift(), b = new StyleDrift();
            Snapshot.EnemyView e1 = new Snapshot.EnemyView(), e2 = new Snapshot.EnemyView();
            for (int i = 0; i < 60; i++) {
                Snapshot s1 = snap(r1, i, e1), s2 = snap(r2, i, e2);
                if (!e2.visible) {
                    e2.eating = hide.nextBoolean();
                }
                a.update(s1, 3, 150);
                b.update(s2, 3, 150);
                assertEquals(a.hEst(), b.hEst(), "seed " + seed + " tick " + i);
                assertEquals(a.s(), b.s(), "seed " + seed + " tick " + i);
            }
        }
    }

    /**
     * AC-DRIFT-4 ②（0.8.0 part 8）：看得见的爆图腾（快照 totemPopAt 有值）→ 下一次 update 后 Ĥ = 1 + 8；
     * 负例 20 次：不可见时爆的（builder 给 Long.MIN_VALUE）、同一次爆图腾再看到一次，Ĥ 不跟着变
     */
    @Test
    void ac_drift_4_totemPop() {
        Random r = new Random(4);
        for (int tier = 1; tier <= 3; tier++) {
            StyleDrift d = new StyleDrift();
            Snapshot.EnemyView e = new Snapshot.EnemyView();
            for (int i = 0; i < 40; i++) {
                Snapshot s = snap(r, i, e);
                e.visible = true;
                e.hurtTime = 0;
                e.eating = false;
                e.totemPopAt = Long.MIN_VALUE;
                s.report.hitEntity = false;
                d.update(s, tier, 150);
            }
            Snapshot s = snap(r, 40, e);
            e.visible = true;
            e.hurtTime = 10;
            e.eating = false;
            e.totemPopAt = 39;
            d.update(s, tier, 150);
            assertEquals(9, d.hEst(), 1e-9, "tier " + tier);
        }
        for (int k = 0; k < 20; k++) {
            StyleDrift d = new StyleDrift();
            Snapshot.EnemyView e = new Snapshot.EnemyView();
            Snapshot s = snap(r, 0, e);
            e.visible = true;
            e.hurtTime = 0;
            e.eating = false;
            s.report.hitEntity = false;
            if (k % 2 == 0) {
                e.totemPopAt = Long.MIN_VALUE;
                d.update(s, 3, 150);
                assertEquals(20, d.hEst(), 1e-9, "unseen pop " + k);
            } else {
                e.totemPopAt = 0;
                d.update(s, 3, 150);
                double after = d.hEst();
                Snapshot s2 = snap(r, 1, e);
                e.visible = true;
                e.hurtTime = 0;
                e.eating = false;
                e.totemPopAt = 0;
                s2.report.hitEntity = false;
                d.update(s2, 3, 150);
                assertEquals(after, d.hEst(), 1e-9, "same pop seen twice " + k);
            }
        }
    }

    /** AC-DRIFT-6 单元部分：任意输入序列下 s 的 tick 间最大变化 ≤ 2 / τ */
    @Test
    void ac_drift_6_smooth() {
        Random r = new Random(77);
        for (int tau = 100; tau <= 300; tau += 50) {
            StyleDrift d = new StyleDrift();
            Snapshot.EnemyView e = new Snapshot.EnemyView();
            double max = 0;
            for (int i = 0; i < 5000; i++) {
                double before = d.s();
                d.update(snap(r, i, e), 3, tau);
                max = Math.max(max, Math.abs(d.s() - before));
            }
            assertTrue(max <= 2.0 / tau + 1e-12, "tau " + tau + " max step " + max);
        }
    }

    /** 他打中我几成是量出来的：够得到却没打中就往下掉，打中一下往上跳，够不到的时候不算；他身边还有我的人，先按平分 */
    @Test
    void theShareOfHisSwingsThatLandOnMeIsMeasured() {
        Snapshot s = facing();
        Snapshot.EnemyView e = s.target();
        StyleDrift d = new StyleDrift();
        d.update(s, 3, 200);
        assertEquals(1, e.share, 0.02);
        for (; s.tick < 50; s.tick++) d.update(s, 3, 200);
        double missing = e.share;
        assertTrue(missing < 0.7, "in reach and not hitting: " + missing);
        e.dist = 8;
        d.update(s, 3, 200);
        assertEquals(missing, e.share, 1e-9);
        e.dist = 2;
        s.struckBy = e.id;
        d.update(s, 3, 200);
        assertTrue(e.share > missing);

        Snapshot shared = facing();
        shared.host.friends.add(new Contact.Body(new Vec3(3, 0, 0), Vec3.ZERO, null));
        new StyleDrift().update(shared, 3, 200);
        assertEquals(0.5, shared.target().share, 0.02);
    }

    /** 贴着触及边连打：每刀都中，够得到我的只有几 tick，也最多算刀刀命中 */
    @Test
    void aComboAtTheEdgeOfReachIsAtMostEverySwing() {
        Snapshot s = facing();
        Snapshot.EnemyView e = s.target();
        StyleDrift d = new StyleDrift();
        for (; s.tick < 200; s.tick++) {
            int beat = (int) (s.tick % 13);
            e.dist = beat < 3 ? 2.5 : 5;
            s.struckBy = beat == 0 ? e.id : -1;
            d.update(s, 3, 200);
            assertTrue(e.share <= 1, "tick " + s.tick + ": " + e.share);
        }
        assertTrue(e.share > .9, "" + e.share);
    }

    /** 换了目标还记得刚才那个剩多少血；从背后打我的没看见他，也记得一下多疼 */
    @Test
    void aFoeILeftAndOneIOnlyFeltAreStillKnown() {
        Snapshot s = facing();
        Snapshot.EnemyView first = s.target();
        StyleDrift d = new StyleDrift();
        s.inv.heldDamage = s.inv.bestMeleeDmg = 8;
        d.update(s, 3, 200);
        s.tick++;
        s.report.hitEntity = true;
        s.report.hitId = first.id;
        first.hurtTime = 10;
        d.update(s, 3, 200);
        double left = d.foeEhp();
        assertTrue(left < 20);

        Snapshot next = facing();
        next.target().id = 10;
        next.tick = s.tick + 1;
        next.struckBy = 11;
        next.directDrop = 6;
        d.update(next, 3, 200);
        assertEquals(20, d.foeEhp(), 1e-9);
        Snapshot.EnemyView back = new Snapshot.EnemyView();
        back.id = first.id;
        d.recall(back);
        assertEquals(left, back.foeEhp, 0.5);
        Snapshot.EnemyView unseen = new Snapshot.EnemyView();
        unseen.id = 11;
        d.recall(unseen);
        assertEquals(6, unseen.feltHit, 1e-9);
    }

    private static Snapshot facing() {
        Snapshot s = new Snapshot();
        s.self.pos = Vec3.ZERO;
        s.self.hp = 20;
        Snapshot.EnemyView e = new Snapshot.EnemyView();
        e.id = 9;
        e.visible = true;
        e.mainHandClass = "sword";
        e.pos = new Vec3(2, 0, 0);
        e.dist = 2;
        s.targets.add(e);
        return s;
    }
}
