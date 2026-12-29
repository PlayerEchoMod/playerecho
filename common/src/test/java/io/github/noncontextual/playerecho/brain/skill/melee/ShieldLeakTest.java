package io.github.noncontextual.playerecho.brain.skill.melee;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** AC-VEX-1 ①：看见盾没挡住就少信它一分，看见挡住（漏数清零）恢复；各档一样，不设「漏几次」的线 */
class ShieldLeakTest {
    @Test
    void everyLeakLowersTheTrustAndABlockRestoresIt() {
        Fix f = new Fix();
        var t = f.target();
        t.raising = t.blocking = true;
        t.raiseTicks = 20;
        double full = Arms.cover(f.snap), gain = Arms.choice(f.snap, f.habits).opening();
        assertTrue(full > 0 && gain > 0);
        double cover = full, open = gain;
        for (int n = 1; n <= 4; n++) {
            t.shieldLeaks = n;
            double less = Arms.cover(f.snap), worth = Arms.choice(f.snap, f.habits).opening();
            assertTrue(less < cover, "漏了 " + n + " 次");
            assertTrue(worth < open || worth == 0, "破一面漏的盾赚得少");
            cover = less;
            open = worth;
        }
        t.shieldLeaks = 0;
        assertEquals(full, Arms.cover(f.snap));
    }
}
