package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.skill.MaceKit;
import io.github.noncontextual.playerecho.brain.assign.UnitDraw;
import io.github.noncontextual.playerecho.brain.core.MaceView;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.ResolvedProfile;
import io.github.noncontextual.playerecho.brain.skill.Proficiency;
import org.junit.jupiter.api.Test;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 第 6 步有意改动的单元验收（AC §22.0：z = 4.89）：AC-PARAM-15 ③④（I12 Q6、I18 开局偏好对数正态）、AC-PARAM-8（③ 类不比档、I8 地面武器缺货归一）、
 * AC-PARAM-7a（I17 plainHit 同档份额照报）。AC-PARAM-15① 见根包 ViewRangeTest
 */
class IntendedChangeTest {
    static final int N = 2000;
    static final double Z = 4.89;
    static final String[] OPENER = {"elytra", "windJump", "ground"};
    final ContentRegistry reg;

    IntendedChangeTest() throws Exception {
        reg = ContentRegistry.load(ContentRegistry.classpath());
    }

    private ResolvedProfile unit(String rank, long seed) {
        return UnitDraw.unit(reg, rank, Rng.seeded(seed), seed).profile();
    }

    /** 没有开场倍数的重锤手参照：黑手党钻档（slicee 自 MA1210 起鞘翅 × 0.05，不再是无倍数的参照） */
    private ResolvedProfile specialist(long seed) {
        return UnitDraw.draw(reg, "mafia", "diamond", Rng.seeded(seed), seed).profile();
    }

    /** AC-PARAM-15③（I12，10-31 Q6「偏好 x0.2」）：指挥官 maceOpener 解析后 ground 中心 = 全局 × 0.2（逐位），elytra × 0.05（P-112），其余不变；重锤手不受影响 */
    @Test
    void commanderGroundCentreTimesPointTwo() {
        Map<String, Double> g = reg.unit("null", "soldier").prefs("maceOpener", Map.of()), cm = reg.unit("null", "commander").prefs("maceOpener", Map.of()),
                sl = reg.unit("mafia", "diamond").prefs("maceOpener", Map.of());
        assertEquals(g.get("ground") * 0.2, cm.get("ground"), 0.0);
        // P-112（12-03）：指挥官鞘翅 × 0.05（风弹跳砸 3 : 烟花 1）
        assertEquals(g.get("elytra") * 0.05, cm.get("elytra"), 0.0);
        assertEquals(g.get("windJump"), cm.get("windJump"), 0.0);
        assertEquals(g, sl);
        // 照报：开局三项归一后 ground 的份额（群体均值），指挥官对重锤手
        double cs = 0, ss = 0;
        for (int i = 0; i < N; i++) {
            cs += unit("commander", 7_000 + i).num("mace.opener.ground", 0);
            ss += specialist(9_000 + i).num("mace.opener.ground", 0);
        }
        System.out.printf(Locale.ROOT, "AC-PARAM-15③ ground opener share mean: commander %.4f vs mafia diamond %.4f (n %d each)%n", cs / N, ss / N, N);
        assertTrue(cs / N < ss / N);
    }

    /**
     * AC-PARAM-15④（I18）：重锤手 2,000 名归一后各开局份额的群体中位与中心（表中心归一，11-01 起 0.6 / 0.3 / 0.15 / 0.1）按顺序统计量判：中心在样本里的秩落在 n/2 ± z√(n/4) 内；
     * 份额中位 / p10 / p90 照报，并与改前 Dirichlet(4 × alpha) 并列
     */
    @Test
    void openerLognormalCentredOnPopulationCentre() {
        // 判的是全技巧的开局表；「原剧」打法改开局权重（windJump ×2、pearlWind 0），由 RepertoireTest 判
        var saved = io.github.noncontextual.playerecho.brain.assign.Repertoire.stored();
        io.github.noncontextual.playerecho.brain.assign.Repertoire.set(io.github.noncontextual.playerecho.brain.assign.Repertoire.of("full"));
        try { openerCentred(); } finally { io.github.noncontextual.playerecho.brain.assign.Repertoire.set(saved); }
    }

    private void openerCentred() {
        double[] alpha = {0.45, 0.40, 0.15};
        // 中心 = 开局表归一：一套大脑 S4 起表里多一项 pearlWind 0.171（AI 助手 11-01 改判据（4z8 S4），不是放宽：判据仍是"每兵份额的中位落在表中心"）；改前 Dirichlet 照旧按三项并列
        // AI 助手 11-01 按作者次序裁决改判据，不是放宽（MACE §4.4.9：表中心改 0.6 / 0.3 / 0.15 / 0.1，和 1.15）：判据仍是"每兵份额的中位落在表中心"，原中心见 AC 附录 A
        double[] centre = {0.60 / 1.15, 0.30 / 1.15, 0.15 / 1.15};
        double[][] now = new double[3][N], old = new double[3][N];
        Rng g = Rng.seeded(1234);
        for (int i = 0; i < N; i++) {
            ResolvedProfile p = specialist(20_000 + i);
            double sum = 0;
            double[] gm = new double[3];
            for (int k = 0; k < 3; k++) {
                now[k][i] = p.num("mace.opener." + OPENER[k], Double.NaN);
                sum += gm[k] = gamma(4 * alpha[k], g);
            }
            for (int k = 0; k < 3; k++) old[k][i] = gm[k] / sum;
        }
        for (int k = 0; k < 3; k++) {
            double[] a = now[k].clone(), b = old[k].clone();
            Arrays.sort(a);
            Arrays.sort(b);
            int rank = 0;
            while (rank < N && a[rank] <= centre[k]) rank++;
            double half = Z * Math.sqrt(N * 0.25);
            System.out.printf(Locale.ROOT, "AC-PARAM-15④ %s: lognormal median %.4f p10 %.4f p90 %.4f | Dirichlet median %.4f p10 %.4f p90 %.4f | centre rank %d / %d%n",
                    OPENER[k], a[N / 2], a[N / 10], a[9 * N / 10], b[N / 2], b[N / 10], b[9 * N / 10], rank, N);
            assertTrue(Math.abs(rank - N / 2.0) <= half, OPENER[k] + " centre rank " + rank);
        }
    }

    private static double gamma(double shape, Rng rng) {
        if (shape < 1) return gamma(shape + 1, rng) * Math.pow(Math.max(1e-300, rng.nextDouble()), 1 / shape);
        double d = shape - 1.0 / 3, c = 1 / Math.sqrt(9 * d);
        while (true) {
            double x = rng.nextGaussian(), v = 1 + c * x;
            if (v <= 0) continue;
            v = v * v * v;
            double u = rng.nextDouble();
            if (u < 1 - 0.0331 * x * x * x * x || Math.log(u) < 0.5 * x * x + d * (1 - v + Math.log(v))) return d * v;
        }
    }

    /** AC-PARAM-8 前半（③ 拿什么，不比熟练度）：quickSwap 档 2 与档 3 两组，四样都在且都可用时持来源武器份额都按 spearFall.hold 归一 */
    @Test
    void fallHoldIgnoresTier() {
        ResolvedProfile p = reg.unit("null", "commander");
        double[] w = AirStrike.holdWeights(p);
        double sum = 0;
        for (double x : w) sum += x;
        MaceView m = new MaceView();
        m.spear = 1;
        m.sword = 2;
        m.axe = 3;
        m.mace = 0;
        int[] slotOf = {1, 2, 3, -1};
        for (int tier : new int[]{2, 3}) {
            Rng rng = Rng.seeded(tier);
            int[] c = new int[4];
            for (int i = 0; i < N; i++) {
                int s = AirStrike.chooseFallHold(m, tier, false, p, rng);
                for (int k = 0; k < 4; k++) if (slotOf[k] == s) c[k]++;
            }
            for (int k = 0; k < 4; k++) {
                double e = w[k] / sum, se = Math.sqrt(e * (1 - e) / N);
                System.out.printf(Locale.ROOT, "AC-PARAM-8 quickSwap %d hold %d: %.4f vs %.4f, n %d, z %.2f%n", tier, k, c[k] / (double) N, e, N, (c[k] / (double) N - e) / se);
                assertEquals(e, c[k] / (double) N, Z * se, "quickSwap " + tier + " hold " + k);
            }
        }
    }

    /** AC-PARAM-8 后半（I8，代定条目 #13）：地面武器缺货时去掉缺货的、剩下的归一（不再固定顺序）；同一兵同一缺货组合结果固定 */
    @Test
    void groundWeaponOutOfStockRenormalised() {
        int mace = 0, sword = 0, N0;
        for (int i = 0; i < N; i++) {
            ResolvedProfile p = unit("commander", 40_000 + i);
            // P-105（作者 11-13「破甲秒切才拿，地面用剑 / 斧」）：有剑或斧时锤不当地面武器；只有锤才拿锤
            String a = MaceKit.groundWeapon(p, false, true, true);
            assertEquals("sword", a, "斧缺货、有剑：一律剑");
            assertEquals("mace", MaceKit.groundWeapon(p, false, true, false), "只有锤");
            String pref = p.str("mace.groundWeapon", "?");
            String all = MaceKit.groundWeapon(p, true, true, true);
            assertEquals(all, MaceKit.groundWeapon(p, true, true, true));
            if (!pref.equals("mace")) assertEquals(pref, all, "有货就用本兵的习惯");
            else if ("axe".equals(all)) mace++;
            else if ("sword".equals(all)) sword++;
            if (!pref.equals("mace")) continue;
        }
        // 抽到锤的兵（30%）在斧、剑之间按 0.55 : 0.15 归一
        double e = 0.55 / 0.70;
        N0 = mace + sword;
        System.out.printf(Locale.ROOT, "AC-PARAM-8 mace-preferring soldiers -> axe %.4f vs %.4f, n %d, z %.2f%n", mace / (double) N0, e, N0, (mace / (double) N0 - e) / Math.sqrt(e * (1 - e) / N0));
        assertEquals(e, mace / (double) N0, Z * Math.sqrt(e * (1 - e) / N0), "抽到锤的兵：斧 : 剑 = 0.55 : 0.15");
    }

    /**
     * AC-PARAM-7a（照报，I17）：20,000 名 NULL 士兵，中性对打候选（跳劈、疾跑一击、普通出手、hitSelect、kbDisplacement、hitBait；pCrit 只经机会不计）在 k = 0 下：
     * 最高档为 1 的士兵占比、这些士兵出手里 plainHit 份额（均值、p90）、全军 plainHit 份额。设计估算 14.5% / 4.2%（p90 6.8%）/ 0.6%；全军 &gt; 2% 时回报协调者
     */
    @Test
    void plainHitShareReport() {
        String[] eng = {"critTiming", "sprintHit", "plainHit", "hitSelect", "kbDisplacement", "hitBait"};
        int n = 20_000, top1 = 0;
        List<Double> shares = new ArrayList<>();
        double all = 0;
        for (int i = 0; i < n; i++) {
            ResolvedProfile p = unit("soldier", 60_000 + i);
            Map<String, Double> w = p.prefs("engage", Map.of());
            int top = -1;
            for (String k : eng) if (w.getOrDefault(k, 0.0) > 0 && Proficiency.optionTier(p, k) > 0) top = Math.max(top, Proficiency.optionTier(p, k));
            double sum = 0;
            for (String k : eng) if (w.getOrDefault(k, 0.0) > 0 && Proficiency.optionTier(p, k) == top) sum += w.get(k);
            double ph = Proficiency.optionTier(p, "plainHit") == top ? w.get("plainHit") / sum : 0;
            all += ph;
            if (top == 1) {
                top1++;
                shares.add(ph);
            }
        }
        Collections.sort(shares);
        double mean = shares.stream().mapToDouble(Double::doubleValue).average().orElse(0);
        double p90 = shares.isEmpty() ? 0 : shares.get((int) (0.9 * shares.size()));
        System.out.printf(Locale.ROOT, "AC-PARAM-7a: top tier 1 soldiers %.4f (%d / %d); plainHit share among them mean %.4f p90 %.4f; army plainHit share %.4f%n",
                top1 / (double) n, top1, n, mean, p90, all / n);
        assertTrue(all / n <= 0.02, "全军 plainHit 份额 > 2%：回报协调者");
    }
}
