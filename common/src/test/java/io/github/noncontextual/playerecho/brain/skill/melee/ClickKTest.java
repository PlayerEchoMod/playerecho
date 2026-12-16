package io.github.noncontextual.playerecho.brain.skill.melee;

import io.github.noncontextual.playerecho.brain.assign.HabitDraw;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.ResolvedProfile;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.Map;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.*;

/** §7.2 C 下方：出手 k 每次 start() 按本兵的 attack.clickK 抽，到 k 才出手；总体分布对照 fit §3 */
class ClickKTest {
    @Test
    void strikesExactlyAtTheDrawnK() {
        Fix f = new Fix();
        f.habits.dists.put("attack.clickK.sword", JsonParser.parseString("{\"dist\":\"fixed\",\"v\":14}"));
        PlainHit plain = new PlainHit(Fix.AIM);
        SkillContext c = f.ctx(Fix.NONE);
        SkillRun r = plain.start(c);
        assertEquals(14, r.param(MeleeSkill.K));
        f.target().crosshair = true;
        f.snap.self.attackProgress = 1f;
        for (int since = 0; since < 12; since++) {
            f.next();
            f.snap.self.sinceSwing = since;
            assertEquals(Status.RUNNING, plain.tick(r, c, f), "冷却满了也等到 k：sinceSwing=" + since);
            assertNull(f.get(Channel.MOUSE_L));
        }
        f.next();
        f.snap.self.sinceSwing = 13;
        assertEquals(Status.SUCCESS, plain.tick(r, c, f), "下一 tick HEAD 出手时距上次挥手 14");
        f.habits.dists.put("attack.clickK.axe", JsonParser.parseString("{\"dist\":\"fixed\",\"v\":21}"));
        f.snap.inv.slots.remove("#sword");
        assertEquals(21, new SprintHit(Fix.AIM).start(c).param(MeleeSkill.K), "主武器是斧：按斧的 k");
        assertFalse(new AxeBreak(Fix.AIM).start(c).has(MeleeSkill.K), "破盾不等冷却");
    }

    @Test
    void critJumpLeadCountsDownToK() {
        Fix f = new Fix();
        f.habits.dists.put("attack.clickK.sword", JsonParser.parseString("{\"dist\":\"fixed\",\"v\":15}"));
        CritTiming crit = new CritTiming(Fix.AIM);
        SkillContext c = f.ctx(Fix.CRIT);
        SkillRun r = crit.start(c);
        int jumpAt = -1;
        for (int since = 0; since < 15 && jumpAt < 0; since++) {
            f.next();
            f.snap.self.sinceSwing = since;
            crit.tick(r, c, f);
            if (Boolean.TRUE.equals(f.get(Channel.JUMP))) jumpAt = since;
        }
        assertEquals(7, jumpAt, "k 15 − riseTicks 7 − 1");
    }

    @ParameterizedTest
    @CsvSource({
            "3.0, 13, 1.00, true,  false, 2, true",
            "3.0, 12, 1.00, true,  false, 2, false",
            "3.0, 13, 0.96, true,  false, 2, false",
            "3.0, 13, 1.00, false, false, 2, false",
            "3.0, 13, 1.00, true,  true,  2, false",
            "3.0, 13, 1.00, true,  false, 3, false",
            "2.9, 13, 1.00, true,  false, 2, false"
    })
    void swordCritTakesGroundedOpeningOnlyAtTierThree(
            double tier, int sinceSwing, float charge, boolean aimed, boolean raising, int hurtTime, boolean attack) {
        Fix f = new Fix();
        f.habits.nums.put("tier.jumpCrit", tier);
        f.habits.dists.put("attack.clickK.sword", JsonParser.parseString("{\"dist\":\"fixed\",\"v\":14}"));
        f.snap.self.mainHandClass = "sword";
        f.snap.self.sinceSwing = sinceSwing;
        f.snap.self.attackProgress = charge;
        f.target().crosshair = aimed;
        f.target().raising = raising;
        f.target().hurtTime = hurtTime;
        CritTiming crit = new CritTiming(Fix.AIM);
        SkillContext c = f.ctx(Fix.CRIT);

        assertEquals(attack ? Status.SUCCESS : Status.RUNNING, crit.tick(crit.start(c), c, f));
        assertEquals(attack, f.get(Channel.MOUSE_L) != null);
        assertEquals(!attack, Boolean.TRUE.equals(f.get(Channel.JUMP)));
    }

    /**
     * 3000 名兵 × 50 次：抽到的 k 的众数与 P(k = 11)（服务端实测另报；准星、续疾跑的等待只会把 k 往后推）。
     * 作者 11-06 夜：满冷却前出手（k ≤ 11）压到 10%，μ 中心 9.5 → 11.5；原 P(k ≥ 11) 0.77 对照远端每人中位 0.83 只作参考
     */
    @Test
    void populationDistribution() throws Exception {
        ResolvedProfile legacy = ContentRegistry.load(ContentRegistry.classpath()).unit("null", null);
        Rng rng = Rng.seeded(9);
        Map<Integer, Integer> hist = new TreeMap<>();
        int n = 0, atLeast12 = 0;
        Fix f = new Fix();
        for (int b = 0; b < 3000; b++) {
            ResolvedProfile p = HabitDraw.draw(legacy, rng).profile();
            SkillContext c = new SkillContext(f.snap, null, Fix.NONE, p, null, rng);
            for (int h = 0; h < 50; h++) {
                int k = (int) new PlainHit(Fix.AIM).start(c).param(MeleeSkill.K);
                hist.merge(k, 1, Integer::sum);
                n++;
                if (k >= 12) atLeast12++;
            }
        }
        int mode = hist.entrySet().stream().max(Map.Entry.comparingByValue()).orElseThrow().getKey();
        double k11 = hist.getOrDefault(11, 0) / (double) n;
        assertTrue(mode >= 12 && mode <= 14, "mode=" + mode + " " + hist);
        assertTrue(k11 < 0.15, "P(k=11)=" + k11);
        assertEquals(0.90, atLeast12 / (double) n, 0.01, "P(k ≥ 12) = 满冷却出手");
    }
}
