package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.skill.MaceKit;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.ResolvedProfile;
import io.github.noncontextual.playerecho.brain.skill.TierTable;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** 0.9.4 F8 空中斧破盾接锤的判断处（design/shield_axe_093.md F8，AC-STUN-SLAM-1 单元部分） */
class StunSlamTest {
    final ResolvedProfile h = io.github.noncontextual.playerecho.brain.assign.MaceDraw.draw(
            io.github.noncontextual.playerecho.brain.assign.HabitDraw.draw(ContentRegistry.get().unit("null", "commander"), Rng.seeded(7),
                    io.github.noncontextual.playerecho.brain.data.TierDistribution.skillSpec(ContentRegistry.get()), 7), Rng.seeded(8)).profile();
    final TierTable tiers = t -> ContentRegistry.get().skill("mace").tier(String.valueOf(t));

    void tier(int t, boolean perfect, double use) {
        h.override("tier.axeBreak", t);
        h.override("tier.quickSwap", t);
        h.override("tier.maceSmash", t);
        h.set("tier.perfect", perfect ? 1 : 0);
        h.override("stunSlam.use", use);
    }

    double nextShare(int n) {
        Rng rng = Rng.seeded(3);
        int one = 0;
        for (int i = 0; i < n; i++) {
            int g = StunSlam.gap(h, MaceKit.params(tiers, h, "axeBreak"), rng);
            assertTrue(g >= 1, "gap " + g);
            if (g == 1) one++;
        }
        return one / (double) n;
    }

    /** 完全体：每次都做、恒下一 tick；有无长矛一样 */
    @Test
    void perfectAlwaysNextTick() {
        tier(3, true, 1);
        assertEquals(1.0, StunSlam.decide(h, true));
        assertEquals(1.0, StunSlam.decide(h, false));
        assertEquals(1.0, nextShare(500));
    }

    /** 档 3：每次都做；下一 tick 约 0.85，其余 ≥ 2 */
    @Test
    void tier3SlightlyBelowPerfect() {
        tier(3, false, 1);
        assertEquals(1.0, StunSlam.decide(h, false));
        double share = nextShare(4000);
        System.out.printf("F8 tier 3 next-tick share %.3f%n", share);
        assertEquals(0.85, share, 0.03);
    }

    // SPAR12
    @Test
    void lowerTiersAndHabit() {
        tier(2, false, 1);
        assertEquals(0.05, StunSlam.decide(h, true), 1e-9);
        assertEquals(0.015, StunSlam.decide(h, false), 1e-9);
        assertEquals(0.0, nextShare(500));
        for (int t = 0; t <= 1; t++) {
            tier(t, false, 1);
            assertEquals(0.0, StunSlam.decide(h, true), "tier " + t);
        }
        tier(3, true, 0);
        assertEquals(0.0, StunSlam.decide(h, true), "habit off");
        tier(3, false, 1);
        h.override("tier.maceSmash", 2);
        assertEquals(0.05, StunSlam.decide(h, true), 1e-9);
        h.override("tier.quickSwap", 1);
        assertEquals(0.0, StunSlam.decide(h, true));
    }
}
