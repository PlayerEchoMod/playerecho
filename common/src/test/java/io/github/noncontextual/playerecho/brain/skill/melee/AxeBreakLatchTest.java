package io.github.noncontextual.playerecho.brain.skill.melee;

import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.TierTable;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * AC-B1-21（b1fix）：AxeBreak 的判断性反应在门控里按一次举盾锁存。看见举盾不满 r_judge（reaction 档 judge，下限 1）tick 时门控为假，
 * MainSlot 不会因举盾桶丢掉正在进行的剑出手；满了才为真，start 不再另等。举盾放下清锁存，下一次举盾重新抽。
 * 0.4.0 看见举盾的第一 tick 门控就为真。
 */
class AxeBreakLatchTest {
    private final ContentRegistry reg;

    AxeBreakLatchTest() throws Exception {
        reg = ContentRegistry.load(ContentRegistry.classpath());
    }

    private TierTable tiers(String id) {
        return t -> reg.skill(id).tier(String.valueOf(t));
    }

    @Test
    void gateOpensOnlyAfterJudgementReaction() {
        for (long seed = 0; seed < 50; seed++) {
            Fix f = new Fix();
            f.rng = Rng.seeded(seed);
            f.habits.nums.put("tier.axeBreak", 1.0);
            f.habits.nums.put("tier.reaction", 2.0);
            // 本测试只测反应锁存；C6 起"切不切斧"另有每次举盾一掷（decideBase），用完全体标记固定为必切，见 decisionPerRaise
            f.habits.nums.put("tier.perfect", 1.0);
            AxeBreak axe = new AxeBreak(Fix.AIM, tiers("axeBreak"), null, tiers("reaction"));
            SkillContext c = f.ctx(Fix.NONE);
            Snapshot.EnemyView t = f.target();
            t.raising = true;
            int opened = -1;
            for (int k = 1; k <= 25 && opened < 0; k++) {
                f.snap.tick = k;
                t.raiseTicks = k;
                if (axe.ready(c)) opened = k;
            }
            assertTrue(opened >= 2, "看见举盾第 " + opened + " tick 门控才为真（r_judge ≥ 1）");
            SkillRun r = axe.start(c);
            assertEquals(opened - 1, r.param("react"), 1e-9, "start 用锁存的反应，不再另等");
            // 放下再举：重新锁存，第一 tick 又为假
            f.snap.tick++;
            t.raising = false;
            t.raiseTicks = 0;
            assertFalse(axe.ready(c));
            f.snap.tick++;
            t.raising = true;
            t.raiseTicks = 1;
            assertFalse(axe.ready(c), "新的一次举盾重新等反应");
            // 中间没调 ready（离开了交战范围）时放下又举：按举盾开始 tick 认出是新的一次，第一 tick 仍为假（审计）
            f.snap.tick += 30;
            t.raiseTicks = 1;
            assertFalse(axe.ready(c), "没看到放下的新一次举盾也重新等反应");
        }
    }

    /** C6：每次举盾只掷一次切不切斧（档 2 decideBase 0.05；12-15 起档 3 / 玩家视角 t1 0.4）；完全体恒切 */
    @Test
    void decisionPerRaise() {
        perRaise(2, 0.05);
        perRaise(3, 0.4);
    }

    private void perRaise(int tier, double base) {
        int opened = 0, n = 4000;
        Fix f = new Fix();
        f.rng = Rng.seeded(7);
        f.habits.nums.put("tier.axeBreak", (double) tier);
        f.habits.nums.put("tier.reaction", 2.0);
        AxeBreak axe = new AxeBreak(Fix.AIM, tiers("axeBreak"), null, tiers("reaction"));
        SkillContext c = f.ctx(Fix.NONE);
        Snapshot.EnemyView t = f.target();
        for (int i = 0; i < n; i++) {
            boolean any = false;
            // 每次举盾 19 tick（< decideEvery 20）：只掷一次
            for (int k = 1; k <= 19; k++) {
                f.snap.tick++;
                t.raising = true;
                t.raiseTicks = k;
                any |= axe.ready(c);
            }
            if (any) opened++;
            f.snap.tick++;
            t.raising = false;
            t.raiseTicks = 0;
            axe.ready(c);
        }
        assertEquals(base, opened / (double) n, Math.max(0.015, 4 * Math.sqrt(base * (1 - base) / n)), "档 " + tier + " 每次举盾切斧比例");
        f.habits.nums.put("tier.perfect", 1.0);
        boolean any = false;
        for (int k = 1; k <= 25; k++) {
            f.snap.tick++;
            t.raising = true;
            t.raiseTicks = k;
            any |= axe.ready(c);
        }
        assertTrue(any, "完全体看见举盾必切");
    }

    /**
     * F5b：对手这次举盾每多撑一个 decideEvery（20）段，重掷的概率翻倍（上限 1）；第一次仍是 decideBase（上面 decisionPerRaise 的 19 tick 举盾不变）。
     * 档 3 一直举 60 tick：三次掷 0.15 / 0.30 / 0.60，切过斧的比例 = 1 − 0.85 × 0.70 × 0.40
     */
    @Test
    void decisionGrowsWhileTheShieldStaysUp() {
        for (int tier = 1; tier <= 3; tier++)
            assertEquals(2, reg.skill("axeBreak").tier(String.valueOf(tier)).num("decideGrowth", -1), 0, "档 " + tier + " decideGrowth");
        assertEquals(0.64, AxeBreak.decideProb(0.02, 2, 5), 1e-9, "档 1 约 100 tick 后");
        assertEquals(0.8, AxeBreak.decideProb(0.05, 2, 4), 1e-9, "档 2 约 80 tick 后");
        assertEquals(0.6, AxeBreak.decideProb(0.15, 2, 2), 1e-9, "档 3 40 tick 后");
        assertEquals(1, AxeBreak.decideProb(0.15, 2, 5), 0, "上限 1");
        int opened = 0, n = 4000;
        Fix f = new Fix();
        f.rng = Rng.seeded(11);
        f.habits.nums.put("tier.axeBreak", 3.0);
        f.habits.nums.put("tier.reaction", 2.0);
        AxeBreak axe = new AxeBreak(Fix.AIM, tiers("axeBreak"), null, tiers("reaction"));
        SkillContext c = f.ctx(Fix.NONE);
        Snapshot.EnemyView t = f.target();
        for (int i = 0; i < n; i++) {
            boolean any = false;
            for (int k = 1; k <= 60; k++) {
                f.snap.tick++;
                t.raising = true;
                t.raiseTicks = k;
                any |= axe.ready(c);
            }
            if (any) opened++;
            f.snap.tick++;
            t.raising = false;
            t.raiseTicks = 0;
            axe.ready(c);
        }
        // decideBase = 0.4, growth = 2 → 三次重掷概率 0.4 / 0.8 / 1.0，60 tick 内必切斧
        double p = 1 - 0.60 * 0.20 * 0.00;
        assertEquals(p, opened / (double) n, Math.max(1e-9, 4 * Math.sqrt(p * (1 - p) / n)), "档 3 一直举 60 tick 切过斧的比例");
    }
}
