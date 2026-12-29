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

    void tier(int t, boolean perfect) {
        h.override("tier.axeBreak", t);
        h.override("tier.quickSwap", t);
        h.override("tier.maceSmash", t);
        h.set("tier.perfect", perfect ? 1 : 0);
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

    @Test
    void perfectAlwaysNextTick() {
        tier(3, true);
        assertEquals(1.0, nextShare(500));
    }

    @Test
    void tier3SlightlyBelowPerfect() {
        tier(3, false);
        assertEquals(0.85, nextShare(4000), 0.03);
    }

    @Test
    void lowerTiersAreSlowerInsteadOfForbidden() {
        for (int t = 0; t <= 2; t++) {
            tier(t, false);
            assertEquals(0.0, nextShare(500), "tier " + t);
        }
    }
}
