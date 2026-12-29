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

    /** 切不切斧不掷骰子：看清了、破开划算就切。档位只差在看清要多久；盾放得快，慢的人就来不及 */
    @Test
    void everyoneBreaksAShieldOnceTheyHaveSeenIt() {
        double[] slow = opened(1, 1), quick = opened(3, 3);
        assertEquals(1, slow[0], .02, "举 30 tick，档 1 也切");
        assertEquals(1, quick[0], 1e-9);
        assertTrue(slow[1] < quick[1] - .2, "只举 4 tick：档 1 " + slow[1] + "，档 3 " + quick[1]);
    }

    /** 举 30 tick 和只举 4 tick 时，切过斧的比例 */
    private double[] opened(int tier, int reaction) {
        Fix f = new Fix();
        f.rng = Rng.seeded(7);
        f.habits.nums.put("tier.axeBreak", (double) tier);
        f.habits.nums.put("tier.reaction", (double) reaction);
        AxeBreak axe = new AxeBreak(Fix.AIM, tiers("axeBreak"), null, tiers("reaction"));
        SkillContext c = f.ctx(Fix.NONE);
        Snapshot.EnemyView t = f.target();
        double[] out = new double[2];
        int n = 1000;
        for (int which = 0; which < 2; which++) {
            for (int i = 0; i < n; i++) {
                boolean any = false;
                for (int k = 1; k <= (which == 0 ? 30 : 4); k++) {
                    f.snap.tick++;
                    t.raising = true;
                    t.raiseTicks = k;
                    any |= axe.ready(c);
                }
                if (any) out[which] += 1.0 / n;
                f.snap.tick++;
                t.raising = false;
                t.raiseTicks = 0;
                axe.ready(c);
            }
        }
        return out;
    }
}
