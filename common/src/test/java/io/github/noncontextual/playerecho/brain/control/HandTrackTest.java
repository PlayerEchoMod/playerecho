package io.github.noncontextual.playerecho.brain.control;

import io.github.noncontextual.playerecho.brain.core.Aim;
import io.github.noncontextual.playerecho.brain.core.Angles;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** 盯着目标时的手（docs/design/hand_track_1219.md）：准星在人身上就停手，跟着走时很少来回抖 */
class HandTrackTest {
    private static final Aim.Box BODY = new Aim.Box(-4, 4, -14, 14);

    private record Run(double on, double reversed, double still) {}

    private static AimModel hand(int tier) {
        return AimModel.of(AimModelTest.tier(tier, 1, 0.12), ContentRegistry.get().skill("aim").tier(String.valueOf(tier)), false, Rng.seeded(11));
    }

    /** 目标左右来回走（swing = 幅度，度） */
    private static Run track(int tier, double swing) {
        AimModel m = hand(tier);
        float yaw = 0, pitch = 0;
        double last = 0;
        int on = 0, reversed = 0, still = 0, n = 4000;
        for (int t = 0; t < n; t++) {
            double at = swing * Math.sin(t / 5.0);
            float[] next = m.step(yaw, pitch, (float) at, 0, 4, false, BODY);
            double turn = Angles.wrap(next[0] - yaw);
            yaw = next[0];
            pitch = next[1];
            if (Math.abs(Angles.wrap(yaw - at)) <= 4) on++;
            if (Math.abs(turn) < 0.05) still++;
            if (turn * last < 0 && Math.min(Math.abs(turn), Math.abs(last)) > 0.5) reversed++;
            last = turn;
        }
        return new Run((double) on / n, (double) reversed / n, (double) still / n);
    }

    @Test
    void restsWhileTheCrosshairIsOnTheBody() {
        for (int tier = 1; tier <= 3; tier++) assertTrue(track(tier, 0).still() > 0.5, "tier " + tier + " " + track(tier, 0));
    }

    @Test
    void followsWithoutJitter() {
        for (int tier = 1; tier <= 3; tier++) {
            Run r = track(tier, 35);
            assertTrue(r.reversed() < 0.1 && r.on() > 0.7, "tier " + tier + " " + r);
        }
    }

    @Test
    void aChangedTierCountsAsADifferentHand() {
        assertTrue(hand(1).same(hand(1)));
        assertFalse(hand(1).same(hand(2)));
    }
}
