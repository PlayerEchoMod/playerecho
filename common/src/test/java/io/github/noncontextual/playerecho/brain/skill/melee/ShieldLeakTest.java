package io.github.noncontextual.playerecho.brain.skill.melee;

import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.skill.TierTable;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** AC-VEX-1 ①：档 3 对连续漏的盾不再当格挡，漏数清零（看见挡住）后恢复；档 0–2 不写 leakTrust，照旧按举盾动画 */
class ShieldLeakTest {
    private final ContentRegistry reg;

    ShieldLeakTest() throws Exception {
        reg = ContentRegistry.load(ContentRegistry.classpath());
    }

    private TierTable tiers(String id) {
        return t -> reg.skill(id).tier(String.valueOf(t));
    }

    @Test
    void tier3StopsTrustingALeakingShieldAndRecoversOnBlock() {
        Fix f = new Fix();
        f.habits.nums.put("tier.axeBreak", 3.0);
        AxeBreak axe = new AxeBreak(Fix.AIM, tiers("axeBreak"), null, tiers("reaction"));
        Snapshot.EnemyView t = f.target();
        t.raising = true;
        t.raiseTicks = 20;
        assertTrue(axe.raised(t, f.habits), "没漏过：举盾算格挡");
        t.shieldLeaks = 1;
        assertFalse(axe.raised(t, f.habits), "档 3 漏一次就不算");
        t.shieldLeaks = 0;
        assertTrue(axe.raised(t, f.habits), "看见挡住（清零）后恢复");
        t.raising = false;
        assertFalse(axe.raised(t, f.habits));
    }

    @Test
    void lowerTiersIgnoreLeaks() {
        for (double tier : new double[]{0, 1, 2, 2.9}) {
            Fix f = new Fix();
            f.habits.nums.put("tier.axeBreak", tier);
            AxeBreak axe = new AxeBreak(Fix.AIM, tiers("axeBreak"), null, tiers("reaction"));
            Snapshot.EnemyView t = f.target();
            t.raising = true;
            t.raiseTicks = 20;
            t.shieldLeaks = 5;
            assertTrue(axe.raised(t, f.habits), "档 " + tier + " 不认漏");
        }
        Fix f = new Fix();
        AxeBreak legacy = new AxeBreak(Fix.AIM);
        Snapshot.EnemyView t = f.target();
        t.raising = true;
        t.shieldLeaks = 5;
        assertTrue(legacy.raised(t, f.habits), "L 档（没有档表）不认漏");
    }
}
