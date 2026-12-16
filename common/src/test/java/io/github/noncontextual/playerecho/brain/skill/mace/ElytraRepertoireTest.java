package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ElytraRepertoireTest {
    @Test void zeroDiveBoostWaitsOutTravelPropulsionAndBlocksReflexSwap() {
        var f = new MaceSkillsTest();
        f.s.self.onGround = false; f.s.self.gliding = true;
        f.s.self.pos = new Vec3(0, 7, 0); f.s.self.eye = new Vec3(0, 8.62, 0); f.s.self.vel = new Vec3(0, -1, 0);
        f.s.self.fireworkBoostLeft = 1; f.s.mace.wearingElytra = true; f.s.mace.chestHotbar = 2;
        f.s.target().inReach = f.s.target().crosshair = false;
        var reflex = new AirSmash(q -> 0, () -> false).glideSwap(q -> AirSmash.GLIDE_ANY);
        var run = new SkillRun(reflex, null, Band.STRIKE, 0, 0, Situation.ENGAGE);
        reflex.tick(run, f.ctx, f.out::add);
        assertTrue(f.out.stream().anyMatch(i -> i.get(Channel.MOUSE_R) == Button.CLICK), "full fixture can swap to smash");
        f.h.override("dive.boost.use", 0);
        f.out.clear();
        new AirSmash(q -> 0, () -> false).glideSwap(q -> AirSmash.GLIDE_ANY).tick(run, f.ctx, f.out::add);
        assertFalse(f.out.stream().anyMatch(i -> i.get(Channel.MOUSE_R) == Button.CLICK));
        var flight = new ElytraFlight(f.tiers);
        flight.beginFromGlide(f.ctx); f.out.clear();
        assertEquals(ElytraFlight.Out.RUNNING, flight.tick(run, f.ctx, f.out::add));
        assertFalse(f.out.stream().anyMatch(i -> i.get(Channel.MOUSE_R) == Button.CLICK));
        assertFalse(ElytraFlight.boostedDiveAllowed(f.h, 1));
        assertTrue(ElytraFlight.boostedDiveAllowed(f.h, 0));
    }
}
