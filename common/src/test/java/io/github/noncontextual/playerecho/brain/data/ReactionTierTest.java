package io.github.noncontextual.playerecho.brain.data;

import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Dist;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** AC-PA-3①：举盾 → 切斧链 = 2 + r_judge + 1；作者木桩 p25 5.25 tick（n = 106）≈ P(链 ≤ 5) 0.25。档 2 ≈ 作者、档 3 更快、档 1 更慢 */
class ReactionTierTest {
    @Test
    void judgeTiersAnchoredToOwner() throws Exception {
        SkillDef reaction = ContentRegistry.load(ContentRegistry.classpath()).skill("reaction");
        int n = 200_000;
        double[] le5 = new double[4];
        for (int t = 1; t <= 3; t++) {
            Dist judge = reaction.tier(String.valueOf(t)).dist("judge");
            Rng rng = Rng.seeded(t);
            int c = 0;
            for (int i = 0; i < n; i++) if (2 + judge.sample(rng) + 1 <= 5) c++;
            le5[t] = c / (double) n;
        }
        System.out.printf("shield->axe P(<=5): tier1 %.3f tier2 %.3f tier3 %.3f (owner p25 5.25 ~ 0.25)%n", le5[1], le5[2], le5[3]);
        assertTrue(le5[2] >= 0.20 && le5[2] <= 0.32, "tier 2 ~ owner: " + le5[2]);
        assertTrue(le5[3] > le5[2] && le5[2] > le5[1], "tier 3 faster than tier 2 faster than tier 1");
    }
}
