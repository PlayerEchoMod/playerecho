package io.github.noncontextual.playerecho.brain.assign;

import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.PatchedRegistry;
import io.github.noncontextual.playerecho.brain.data.Difficulty;
import io.github.noncontextual.playerecho.brain.data.ResolvedProfile;
import io.github.noncontextual.playerecho.brain.data.TierDistribution;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 熟练度继承链（param_layers §2.1，第 5 步 I1 / I2 / I3 / I4 / I14 / I19）：AC-PARAM-3 / 4 / 5 / 16、AC-ARMY-2（改写稿）、AC-PARAM-1⑤。
 * 统计判据按 AC §22.0：z = 4.89（m = 1,000 时的 Bonferroni 阈值）；AC-ARMY-2 原条文写 4 个标准误，那几项照 4 判（更严）。
 */
class TierChainTest {
    static final double Z = 4.89;
    static final int N = 2000;
    static final String[] RANKS = {"soldier", "general", "commander", "slicee"};
    static final String[] MACE_AIR = {"maceSmash", "windThrow", "glide", "firework", "armorSwap", "quickSwap", "pearlThrow", "spearStab", "axeBreak", "maceDefence"};
    static final String[] SHIFT_MINUS = {"pCrit", "hitSelect", "backstab", "kbDisplacement", "hitBait"};
    private static int checks;
    private static final List<String> report = new ArrayList<>();

    @AfterEach
    void reset() {
        Difficulty.set(Difficulty.DEFAULT);
    }

    @AfterAll
    static void printReport() {
        System.out.println("TierChainTest statistical checks m = " + checks);
        report.forEach(System.out::println);
    }

    static HabitDraw.Result unit(ContentRegistry reg, String rank, long seed) {
        return UnitDraw.unit(reg, rank, Rng.seeded(seed), seed);
    }

    static int tier(HabitDraw.Result r, String k) {
        return (int) Math.floor(r.profile().num("tier." + k, -1));
    }

    static List<String> keys(ResolvedProfile p) {
        List<String> out = new ArrayList<>();
        for (JsonElement e : p.top("tierKeys").getAsJsonArray()) out.add(e.getAsString());
        return out;
    }

    /** 期望的最终档份额：区间 [lo, hi] 内"不加下限时"的份额归一（重抽语义）；下限高于上限时恒为上限 */
    static double[] expect(ResolvedProfile p, Function<String, int[]> spec, String k) {
        int[] sm = spec.apply(k);
        int lo = Math.max(TierDistribution.floor(p), sm[2]), hi = Math.min(3, sm[1]);
        double[] out = new double[4];
        if (lo > hi) {
            out[hi] = 1;
            return out;
        }
        double[] s = TierDistribution.shares(Difficulty.apply(p.top("pyramid").getAsJsonObject()), p.top("jitter").getAsJsonObject(), sm[0] + TierDistribution.add(p, k), lo, hi);
        double sum = 0;
        for (double v : s) sum += v;
        for (int t = 0; t < 4; t++) out[t] = s[t] / sum;
        return out;
    }

    /**
     * 期望份额的独立算法（10-31 审计 #8：不调生产的 shares / add / skillSpec）：直接读技能文件与各层 JSON，
     * 按 §2.1 逐个（底子, 偏科）组合枚举 t = b + j + tierShift + Σadd，高于上限记上限、低于下限的质量按区间内份额重分配（重抽）
     */
    static double[] closedForm(ContentRegistry reg, ResolvedProfile p, String k) {
        int shift = 0, maxT = 3, assignMin = 0;
        if (reg.skills.containsKey(k)) {
            var j = reg.skill(k).json;
            if (j.has("tierShift")) shift = j.get("tierShift").getAsInt();
            if (j.has("assignMin")) assignMin = j.get("assignMin").getAsInt();
            maxT = reg.skill(k).maxTier;
        }
        for (JsonObject layer : p.layers()) {
            if (layer.has("tierAll")) shift += layer.get("tierAll").getAsInt();
            if (layer.has("tier") && layer.getAsJsonObject("tier").has(k)) shift += layer.getAsJsonObject("tier").getAsJsonObject(k).get("add").getAsInt();
        }
        int floor = 0;
        for (JsonObject layer : p.layers()) if (layer.has("floor")) { floor = layer.get("floor").getAsInt(); break; }
        JsonObject pyr = null, jit = null;
        for (JsonObject layer : p.layers()) {
            if (pyr == null && layer.has("pyramid")) pyr = layer.getAsJsonObject("pyramid");
            if (jit == null && layer.has("jitter")) jit = layer.getAsJsonObject("jitter");
        }
        int lo = Math.max(floor, assignMin), hi = Math.min(3, maxT);
        double[] q = new double[4];
        if (lo > hi) { q[hi] = 1; return q; }
        double sp = 0, sj = 0, inside = 0;
        for (var b : pyr.entrySet()) sp += b.getValue().getAsDouble();
        for (var j : jit.entrySet()) sj += j.getValue().getAsDouble();
        for (var b : pyr.entrySet()) for (var j : jit.entrySet()) {
            int t = Integer.parseInt(b.getKey()) + Integer.parseInt(j.getKey()) + shift;
            double w = b.getValue().getAsDouble() / sp * j.getValue().getAsDouble() / sj;
            if (t > hi) t = hi;
            if (t >= lo) { q[t] += w; inside += w; }
        }
        for (int t = 0; t < 4; t++) q[t] /= inside;
        return q;
    }

    /** 单样本频率的 z（SE = √(p₀(1 − p₀)/n)），计入 m */
    static double z(int hits, int n, double p0) {
        checks++;
        if (p0 <= 0 || p0 >= 1) return hits == Math.round(p0 * n) ? 0 : Double.POSITIVE_INFINITY;
        return (hits / (double) n - p0) / Math.sqrt(p0 * (1 - p0) / n);
    }

    /** AC-PARAM-3（I2 / I3 / I4）：一兵一底子，tier.base 存进兵的数据；每个键 = 算式用这个底子、本键偏科与各层 add 重算的结果；没有下高处 / 锤兵的第二、三个底子 */
    @Test
    void oneBase() {
        ContentRegistry reg = ContentRegistry.get();
        var spec = TierDistribution.skillSpec(reg);
        int belowFloor = 0;
        for (String rank : RANKS) {
            for (long i = 0; i < N; i++) {
                long seed = rank.hashCode() * 1_000_003L + i;
                HabitDraw.Result r = unit(reg, rank, seed);
                ResolvedProfile p = r.profile();
                double base = r.drawn().get("tier.base");
                assertEquals(base, p.num("tier.base", -1), 0, rank + " seed " + seed + ": tier.base stored in the unit's data (I3)");
                assertTrue(base >= 1 && base <= 3 && base == Math.rint(base), "base " + base);
                assertFalse(r.drawn().containsKey("descend.tierBase") || r.drawn().containsKey("mace.tierBase"), rank + ": second / third base");
                JsonObject pyr = Difficulty.apply(p.top("pyramid").getAsJsonObject()), jit = p.top("jitter").getAsJsonObject();
                for (String k : keys(p)) {
                    int[] sm = spec.apply(k);
                    int shift = sm[0] + TierDistribution.add(p, k), lo = Math.max(TierDistribution.floor(p), sm[2]), hi = Math.min(3, sm[1]);
                    int raw = (int) base + TierChain.pick(jit, TierChain.stream(seed, TierChain.JITTER, k)) + shift, want;
                    if (lo > hi || raw > hi) want = hi;
                    else if (raw < lo) {
                        belowFloor++;
                        want = TierChain.redraw(TierDistribution.shares(pyr, jit, shift, lo, hi), lo, TierChain.stream(seed, TierChain.REDRAW, k), k);
                    } else want = raw;
                    assertEquals(want, tier(r, k), rank + " seed " + seed + " tier." + k);
                }
                assertEquals(r.drawn(), unit(reg, rank, seed).drawn(), "same seed same result");
            }
        }
        report.add("AC-PARAM-3: 4 ranks x " + N + " units, every key recomputed from one base; raw draws below the floor (redrawn): " + belowFloor);
        assertTrue(belowFloor > N / 4, "without the floor tier 0 must actually occur (AC-ARMY-2 ①)");
    }

    /** AC-PARAM-4 ①②③ / AC-PARAM-5 ③④ / AC-PARAM-16 ③：每个兵种每个键的档份额 = 继承链算出的分布（含各层 add、重抽）；全部在区间内 */
    @Test
    void everyKeyFollowsItsChainDistribution() {
        ContentRegistry reg = ContentRegistry.get();
        var spec = TierDistribution.skillSpec(reg);
        for (String rank : RANKS) {
            ResolvedProfile p = reg.unit(ContentRegistry.NULL, rank);
            List<String> ks = keys(p);
            int[][] cnt = new int[ks.size()][4];
            for (long seed = 0; seed < N; seed++) {
                HabitDraw.Result r = unit(reg, rank, rank.hashCode() * 1_000_003L + 100_000 + seed);
                for (int i = 0; i < ks.size(); i++) {
                    int t = tier(r, ks.get(i));
                    int[] sm = spec.apply(ks.get(i));
                    assertTrue(t >= Math.max(1, sm[2]) && t <= Math.min(3, sm[1]), rank + " tier." + ks.get(i) + " = " + t + " out of interval");
                    cnt[i][t]++;
                }
            }
            for (int i = 0; i < ks.size(); i++) {
                String k = ks.get(i);
                double[] e = closedForm(reg, p, k), e2 = expect(p, spec, k);
                for (int t = 0; t < 4; t++) assertEquals(e[t], e2[t], 1e-12, rank + " " + k + ": production shares agree with the closed form");
                double lim = rank.equals("soldier") && java.util.Arrays.asList(SHIFT_MINUS).contains(k) ? 4 : Z;
                StringBuilder sb = new StringBuilder();
                for (int t = 1; t <= 3; t++) {
                    double zz = z(cnt[i][t], N, e[t]);
                    sb.append(String.format(" t%d %d/%d exp %.4f z %.2f;", t, cnt[i][t], N, e[t], zz));
                    assertTrue(Math.abs(zz) <= lim, rank + " tier." + k + " = " + t + ": " + sb);
                }
                report.add("AC-PARAM-4 " + rank + " " + k + " add " + TierDistribution.add(p, k) + ":" + sb);
            }
        }
    }

    /** AC-PARAM-5（I1 / I14）：指挥官、重锤手十个锤空战原子 add +2，各自偏科、给定底子后独立 */
    @Test
    void maceAdd2() {
        ContentRegistry reg = ContentRegistry.get();
        // MA1210：NULL 指挥官降一档（add 1），add 2 的 NULL 重锤手参照换成 Wraith
        for (String a : MACE_AIR) assertEquals(1, TierDistribution.add(reg.unit(ContentRegistry.NULL, "commander"), a), "commander " + a + " add");
        for (String rank : new String[]{"wraith", "slicee"}) {
            ResolvedProfile p = reg.unit(ContentRegistry.NULL, rank);
            for (String a : MACE_AIR) assertEquals(2, TierDistribution.add(p, a), rank + " " + a + " add");
            JsonObject pyr = p.top("pyramid").getAsJsonObject(), jit = p.top("jitter").getAsJsonObject();
            // 理论值从数据文件算：π_b = P(底子 b)，q_b = P(原子 = 3 | 底子 b)
            double sp = 0, sj = 0;
            for (Map.Entry<String, JsonElement> e : pyr.entrySet()) sp += e.getValue().getAsDouble();
            for (Map.Entry<String, JsonElement> e : jit.entrySet()) sj += e.getValue().getAsDouble();
            double p3 = 0, both = 0, all10 = 0;
            for (Map.Entry<String, JsonElement> b : pyr.entrySet()) {
                double pi = b.getValue().getAsDouble() / sp, q = 0;
                for (Map.Entry<String, JsonElement> j : jit.entrySet())
                    if (Integer.parseInt(b.getKey()) + Integer.parseInt(j.getKey()) + 2 >= 3) q += j.getValue().getAsDouble() / sj;
                p3 += pi * q;
                both += pi * q * q;
                all10 += pi * Math.pow(q, 10);
            }
            double rho = (both - p3 * p3) / (p3 * (1 - p3));
            int[][] x = new int[N][MACE_AIR.length];
            int[] base = new int[N];
            int all3 = 0;
            for (int s = 0; s < N; s++) {
                HabitDraw.Result r = unit(reg, rank, rank.hashCode() * 1_000_003L + 200_000 + s);
                base[s] = r.drawn().get("tier.base").intValue();
                boolean every = true;
                for (int i = 0; i < MACE_AIR.length; i++) {
                    int t = tier(r, MACE_AIR[i]);
                    assertTrue(t >= 2, rank + " " + MACE_AIR[i] + " = " + t);
                    x[s][i] = t == 3 ? 1 : 0;
                    every &= t == 3;
                    if (base[s] >= 2) assertEquals(3, t, rank + " base " + base[s] + " -> " + MACE_AIR[i] + " must be 3");
                }
                if (every) all3++;
            }
            // ① 单原子档 3 份额
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < MACE_AIR.length; i++) {
                int h = 0;
                for (int s = 0; s < N; s++) h += x[s][i];
                double zz = z(h, N, p3);
                sb.append(String.format(" %s %.4f z %.2f;", MACE_AIR[i], h / (double) N, zz));
                assertTrue(Math.abs(zz) <= Z, rank + " " + MACE_AIR[i] + sb);
            }
            report.add(String.format("AC-PARAM-5① %s P(=3) design %.4f:%s", rank, p3, sb));
            // ②(a) 底子 = 1 的子组里 45 对相关 ≈ 0；(b) 全样本 45 对 ≈ 理论 ρ
            List<Integer> sub = new ArrayList<>();
            for (int s = 0; s < N; s++) if (base[s] == 1) sub.add(s);
            double maxA = 0, maxB = 0, sumB = 0;
            int pairs = 0;
            for (int i = 0; i < MACE_AIR.length; i++) for (int j = i + 1; j < MACE_AIR.length; j++) {
                double ra = corr(x, sub, i, j), rb = corr(x, null, i, j);
                double za = fisher(ra, 0, sub.size()), zb = fisher(rb, rho, N);
                checks += 2;
                maxA = Math.max(maxA, Math.abs(za));
                maxB = Math.max(maxB, Math.abs(zb));
                sumB += rb;
                pairs++;
                assertTrue(Math.abs(za) <= Z, rank + " base-1 pair " + MACE_AIR[i] + "/" + MACE_AIR[j] + " r = " + ra);
                assertTrue(Math.abs(zb) <= Z, rank + " pair " + MACE_AIR[i] + "/" + MACE_AIR[j] + " r = " + rb + " vs " + rho);
            }
            report.add(String.format("AC-PARAM-5② %s: base-1 subgroup n = %d, 45 pairs max |z| %.2f; full sample mean r %.4f vs theory %.4f, max |z| %.2f",
                    rank, sub.size(), maxA, sumB / pairs, rho, maxB));
            // ②(c) 十个都是 3
            double zc = z(all3, N, all10);
            report.add(String.format("AC-PARAM-5②c %s: all ten = 3 %d / %d = %.4f, design %.4f, z %.2f", rank, all3, N, all3 / (double) N, all10, zc));
            assertTrue(Math.abs(zc) <= Z, rank + " all ten = 3");
        }
        ResolvedProfile soldier = reg.unit(ContentRegistry.NULL, "soldier");
        for (String a : MACE_AIR) assertEquals(0, TierDistribution.add(soldier, a), "③ soldier " + a);
    }

    private static double corr(int[][] x, List<Integer> rows, int i, int j) {
        double n = 0, si = 0, sj = 0, sii = 0, sjj = 0, sij = 0;
        for (int s = 0; s < x.length; s++) {
            if (rows != null && !rows.contains(s)) continue;
            n++;
            si += x[s][i];
            sj += x[s][j];
            sii += x[s][i] * x[s][i];
            sjj += x[s][j] * x[s][j];
            sij += x[s][i] * x[s][j];
        }
        double cov = sij / n - si / n * sj / n, vi = sii / n - si / n * si / n, vj = sjj / n - sj / n * sj / n;
        return vi <= 0 || vj <= 0 ? 0 : cov / Math.sqrt(vi * vj);
    }

    private static double fisher(double r, double rho, int n) {
        return (atanh(r) - atanh(rho)) * Math.sqrt(n - 3);
    }

    private static double atanh(double v) {
        return 0.5 * Math.log((1 + v) / (1 - v));
    }

    /** AC-PARAM-16（I19）：独立重锤手继承 NULL 下限 1，老兵与新兵难度；tierShift −1 的技能按重抽份额、不截断 */
    @Test
    void sliceeFloor() {
        ContentRegistry reg = ContentRegistry.get();
        var spec = TierDistribution.skillSpec(reg);
        for (Difficulty.Preset preset : new Difficulty.Preset[]{Difficulty.Preset.VETERAN, Difficulty.Preset.RECRUIT}) {
            Difficulty.set(preset);
            ResolvedProfile p = reg.unit(ContentRegistry.NULL, "slicee");
            assertEquals(1, TierDistribution.floor(p));
            int[][] cnt = new int[SHIFT_MINUS.length][4];
            for (long seed = 0; seed < N; seed++) {
                HabitDraw.Result r = unit(reg, "slicee", 300_000 + seed);
                for (String k : keys(p)) {
                    int t = tier(r, k);
                    assertTrue(t >= 1 && t <= Math.min(3, spec.apply(k)[1]), preset.id + " slicee tier." + k + " = " + t);
                }
                for (int i = 0; i < SHIFT_MINUS.length; i++) cnt[i][tier(r, SHIFT_MINUS[i])]++;
            }
            for (int i = 0; i < SHIFT_MINUS.length; i++) {
                double[] e = expect(p, spec, SHIFT_MINUS[i]);
                StringBuilder sb = new StringBuilder();
                for (int t = 1; t <= 3; t++) {
                    double zz = z(cnt[i][t], N, e[t]);
                    sb.append(String.format(" t%d %d exp %.4f z %.2f;", t, cnt[i][t], e[t], zz));
                    assertTrue(Math.abs(zz) <= Z, preset.id + " " + SHIFT_MINUS[i] + sb);
                }
                report.add("AC-PARAM-16 " + preset.id + " " + SHIFT_MINUS[i] + ":" + sb);
            }
        }
    }

    /** generation_1206 G4.1 / G4.2：个体卡不受难度影响（与老兵下的兵种抽逐位相同、不带完全体标记）；个体卡定了档时底子固定 */
    @Test
    void individualCardsIgnoreDifficultyAndKeepTheirOwnTier() {
        ContentRegistry reg = ContentRegistry.get();
        ResolvedProfile p = reg.unit(ContentRegistry.NULL, "commander");
        for (long i = 0; i < 200; i++) {
            long seed = 900_000 + i;
            Difficulty.set(Difficulty.DEFAULT);
            HabitDraw.Result troop = unit(reg, "commander", seed);
            Difficulty.set(Difficulty.Preset.PERFECT);
            var pinned = new java.util.LinkedHashMap<String, Double>();
            troop.drawn().forEach((k, v) -> { if (k.startsWith("tier.")) pinned.put(k, v); });
            HabitDraw.Result person = UnitDraw.draw(reg, ContentRegistry.NULL, "commander", null, Rng.seeded(seed), seed, pinned);
            assertEquals(0, person.profile().num("tier.perfect", 0));
            for (String k : keys(p)) assertEquals(tier(troop, k), tier(person, k), k);
            assertEquals(3, tier(unit(reg, "commander", seed), "base"));
        }
    }

    /** AC-PARAM-4④：往键表里加一个假键，其他键逐项不变（每个键一条独立随机流） */
    @Test
    void addingAKeyLeavesOthers() throws Exception {
        ContentRegistry reg = ContentRegistry.get();
        ContentRegistry fake = PatchedRegistry.load(ContentRegistry.DEFAULTS, o -> {
            JsonArray k = new JsonArray();
            k.add("zzFake");
            k.addAll(o.getAsJsonArray("tierKeys"));
            o.add("tierKeys", k);
        });
        for (String rank : RANKS) for (long seed = 0; seed < 200; seed++) {
            HabitDraw.Result a = unit(reg, rank, seed), b = unit(fake, rank, seed);
            for (Map.Entry<String, Double> e : a.drawn().entrySet()) assertEquals(e.getValue(), b.drawn().get(e.getKey()), rank + " " + e.getKey());
            assertTrue(b.drawn().containsKey("tier.zzFake"));
        }
    }

    /** AC-PARAM-4⑥：假阵营下限 2 时 maxTier 1 的键恒为 1（技能上限优先）、其余 ≥ 2，加载成功并提示 */
    @Test
    void floorAboveMaxTakesMax() throws Exception {
        ContentRegistry reg = PatchedRegistry.load("factions/null.json", o -> o.addProperty("floor", 2));
        ContentRegistry withPlain = PatchedRegistry.load(ContentRegistry.DEFAULTS, o -> o.getAsJsonArray("tierKeys").add("plainHit"));
        assertTrue(withPlain.warnings.stream().noneMatch(w -> w.contains("plainHit")), "floor 1 <= max 1: no warning");
        ContentRegistry both = PatchedRegistry.load(Map.of(ContentRegistry.DEFAULTS, o -> o.getAsJsonArray("tierKeys").add("plainHit"),
                "factions/null.json", o -> o.addProperty("floor", 2)));
        assertTrue(both.warnings.stream().anyMatch(w -> w.contains("plainHit") && w.contains("above max")), both.warnings.toString());
        for (long seed = 0; seed < 500; seed++) {
            HabitDraw.Result r = unit(both, "soldier", seed);
            assertEquals(1.0, r.profile().num("tier.plainHit", -1), 0);
            for (String k : keys(r.profile())) if (!k.equals("plainHit")) assertTrue(tier(r, k) >= 2, k);
            HabitDraw.Result f2 = unit(reg, "soldier", seed);
            for (String k : keys(f2.profile())) assertTrue(tier(f2, k) >= 2, k);
        }
    }

    /** AC-PARAM-1⑤：某个继承组合在区间内没有概率质量（阵营 add −5）→ 加载失败、报文件与键 */
    @Test
    void noMassInIntervalFailsLoad() {
        var ex = assertThrows(ContentRegistry.ContentException.class, () -> PatchedRegistry.load("factions/null.json", o -> {
            JsonObject t = new JsonObject(), a = new JsonObject();
            a.addProperty("add", -5);
            t.add("hitSelect", a);
            o.add("tier", t);
        }));
        assertTrue(ex.errors.stream().anyMatch(e -> e.contains("factions/null.json") && e.contains("hitSelect")), ex.errors.toString());
    }

    /** AC-ARMY-2③（改写稿）：下限 0 的阵营不重抽（除 assignMin 1 的 aim / reaction），档 0 照常出现 */
    @Test
    void floorZeroFactionKeepsZeros() throws Exception {
        ContentRegistry reg = PatchedRegistry.load("factions/null.json", o -> o.addProperty("floor", 0));
        int zeros = 0;
        for (long seed = 0; seed < 500; seed++) {
            HabitDraw.Result r = unit(reg, "soldier", seed);
            for (String k : keys(r.profile())) {
                int t = tier(r, k);
                if (k.equals("aim") || k.equals("reaction")) assertTrue(t >= 1, k);
                if (t == 0) zeros++;
            }
        }
        assertTrue(zeros > 0);
    }
}
