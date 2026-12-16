package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CrosshairSmashTest {
    @Test void noBlindClickAtAnyTierStyleOrLandingWindow() {
        for (int tier = 0; tier <= 3; tier++) for (String style : new String[]{"timed", "spam"}) for (double height : new double[]{0.1, 2, 10}) {
            var f = new MaceSkillsTest();
            f.falling();
            f.h.override("tier.maceSmash", tier);
            f.h.override("strike.style", style);
            f.s.mace.groundY = f.s.self.pos.y() - height;
            f.s.target().crosshair = false;
            var sm = f.smash();
            var r = f.owner();
            for (int t = 0; t < 20; t++) {
                f.s.tick = t;
                sm.tick(r, f.ctx, f.out::add);
            }
            assertEquals(0, f.attacks(), "tier=" + tier + " style=" + style + " height=" + height);
            assertTrue(f.out.stream().anyMatch(i -> i.has(Channel.LOOK)), "still aims while waiting");
            f.out.clear();
            f.s.tick++;
            f.s.target().crosshair = true;
            sm.tick(r, f.ctx, f.out::add);
            assertEquals(1, f.attacks(), "crosshair releases the waiting strike");
        }
    }

    @Test void chainDoesNotUseAngularRadiusOrLastChance() {
        var f = new MaceSkillsTest();
        f.falling();
        f.h.override("chain.use", 1);
        var sm = f.smash();
        var r = f.owner();
        sm.tick(r, f.ctx, f.out::add);
        assertEquals(1, f.attacks());
        f.s.tick = 1;
        f.s.report.attack = Snapshot.Outcome.EXECUTED;
        f.s.report.hitEntity = true;
        f.s.target().crosshair = false;
        f.s.self.vel = new Vec3(0, -1, 0);
        f.s.mace.groundY = f.s.self.pos.y() - 0.1;
        f.out.clear();
        for (; f.s.tick < 20; f.s.tick++) sm.tick(r, f.ctx, f.out::add);
        assertEquals(0, f.attacks());
    }

    @Test void stunFollowupRequiresFreshVisibleUnblockedCrosshair() {
        var f = new MaceSkillsTest();
        f.falling();
        var t = f.s.target();
        assertTrue(AirStrike.aimed(f.s, t));
        t.crosshair = false;
        assertFalse(AirStrike.aimed(f.s, t));
        t.crosshair = true;
        t.visible = false;
        assertFalse(AirStrike.aimed(f.s, t));
        t.visible = true;
        t.allyInCrosshair = true;
        assertFalse(AirStrike.aimed(f.s, t));
        t.allyInCrosshair = false;
        f.s.self.gliding = true;
        assertFalse(AirStrike.aimed(f.s, t));
        assertFalse(AirStrike.aimed(f.s, null));
    }
}
