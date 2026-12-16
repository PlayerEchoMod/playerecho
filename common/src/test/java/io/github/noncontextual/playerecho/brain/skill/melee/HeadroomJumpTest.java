package io.github.noncontextual.playerecho.brain.skill.melee;

import io.github.noncontextual.playerecho.brain.control.route.Primitives;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** W3-6 */
class HeadroomJumpTest {
    static final Primitives.Jump TUNNEL = Primitives.jump(2.0), SLAB = Primitives.jump(2.5), TIGHT = Primitives.jump(1.85);

    @Test void openGroundKeepsEverySoldiersLead() {
        for (int rise = 1; rise <= 12; rise++) assertEquals(rise, Footwork.lead(rise, Footwork.OPEN));
    }

    @Test void openGroundGainIsPositiveInsideTheCritWindowOnly() {
        for (int due = 0; due <= 11; due++) assertTrue(Footwork.gain(Footwork.OPEN, due) > 0, "due " + due);
        assertTrue(Footwork.gain(Footwork.OPEN, 12) < 0);
        for (int due = 0; due <= 14; due++) assertTrue(Footwork.pays(Footwork.OPEN, due), "open ground follows the habit, due " + due);
    }

    @Test void twoHighTunnelJumpsOnTheOneCritTick() {
        assertEquals(2, TUNNEL.critFrom());
        assertEquals(1, TUNNEL.critTicks());
        assertEquals(2, Footwork.lead(8, TUNNEL));
        assertTrue(Footwork.gain(TUNNEL, 2) > 0);
        assertTrue(Footwork.gain(TUNNEL, 3) < 0);
        assertTrue(Footwork.gain(TUNNEL, 8) < 0);
    }

    @Test void halfSlabCeilingScalesTheLeadIntoItsWindow() {
        int lead = Footwork.lead(8, SLAB);
        assertTrue(lead >= SLAB.critFrom() && lead < SLAB.critFrom() + SLAB.critTicks(), "lead " + lead);
        assertTrue(Footwork.gain(SLAB, lead) > 0);
    }

    @Test void aJumpWithNoCritWindowNeverPays() {
        assertEquals(0, TIGHT.critTicks());
        for (int due = 0; due <= 12; due++) assertTrue(Footwork.gain(TIGHT, due) <= 0);
        assertTrue(Footwork.gain(Primitives.jump(1.7), 0) <= 0);
    }

    @Test void ceilingIsAskedOncePerTickAndOnlyWhenSet() {
        Footwork open = new Footwork(Rng.seeded(1));
        Snapshot s = new Snapshot();
        s.tick = 5;
        assertSame(Footwork.OPEN, open.jumpHere(s));
        assertEquals(0, open.ceilingReads);
        int[] calls = {0};
        Footwork fw = new Footwork(Rng.seeded(1)).ceiling((x, y, z) -> { calls[0]++; return y + 2.0; });
        s.self.pos = new Vec3(0.5, 64, 0.5);
        assertEquals(TUNNEL, fw.jumpHere(s));
        assertEquals(TUNNEL, fw.jumpHere(s));
        assertEquals(1, calls[0]);
        s.tick = 6;
        fw.jumpHere(s);
        assertEquals(2, calls[0]);
        assertEquals(2, fw.ceilingReads);
    }
}
