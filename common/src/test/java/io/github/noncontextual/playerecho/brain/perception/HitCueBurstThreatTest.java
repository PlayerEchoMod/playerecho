package io.github.noncontextual.playerecho.brain.perception;

import io.github.noncontextual.playerecho.brain.core.BurstThreat;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.TargetMemory;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class HitCueBurstThreatTest {
    private static final TargetMemory.Params MEMORY = new TargetMemory.Params(10, 120, 3, 1.5, 40);

    @Test void inspectedDiverCueCannotPullTheSearchBackToTheFeet() {
        var b = new SnapshotBuilder();
        b.memory(new TargetMemory.Params(10, 120, 3, 1.5, 100));
        var s = new Snapshot();
        s.self.eye = new Vec3(0, 1.62, 0);
        s.self.pitch = 80;
        b.cue(7, 100, new Vec3(0, -1, .2));
        for (s.tick = 101; s.tick <= 170; s.tick++) {
            b.recall(s);
            s.self.pitch = 0;
            assertTrue(s.searchCues.isEmpty(), "already checked at tick 101");
        }
        b.cue(7, s.tick, new Vec3(0, 6, .2));
        b.recall(s);
        assertTrue(s.searchCues.getFirst().pos().y() > s.self.eye.y());
    }

    @Test
    void anonymousSoundAndParticlesOnlyTurnTheCamera() {
        var at = new net.minecraft.world.phys.Vec3(0.1, 9.3, -1.2);
        for (boolean particles : new boolean[]{false, true}) {
            var builder = new SnapshotBuilder();
            builder.memory(MEMORY);
            var s = new Snapshot();
            s.self.eye = new Vec3(0, 1.62, 0);
            s.self.hp = 20;
            var burst = HitCue.wind(at, particles);
            assertEquals(particles, at.equals(burst.at()));
            builder.wind(100, burst);
            s.tick = 100;
            builder.recall(s);
            assertTrue(s.threats.isEmpty() && s.groundThreats.isEmpty());
            assertTrue(s.searchCues.getFirst().windBurst());
            assertEquals(0, BurstThreat.level(s));
            assertTrue(new TargetMemory(MEMORY).orientPoint(s, 60, 45).y() > s.self.eye.y());
            s.tick += MEMORY.graceTicks();
            builder.recall(s);
            assertTrue(s.searchCues.isEmpty());
        }
    }

    @Test
    void rememberedMaceAndDirectHitCannotSupplySight() {
        var s = new Snapshot();
        var b = new SnapshotBuilder();
        b.memory(MEMORY);
        b.cue(7, s.tick, new Vec3(0, 3, 0));
        b.recall(s);
        assertFalse(s.searchCues.isEmpty());
        var v = new Snapshot.ThreatView();
        v.mainHandClass = "mace";
        s.threats.add(v);
        s.groundThreats.add(v);
        assertEquals(0, BurstThreat.level(s));
        v.visible = true;
        assertTrue(BurstThreat.level(s) > 0);
    }

    @Test
    void damageDirectionDoesNotRevealAttackerHeight() {
        var self = new net.minecraft.world.phys.Vec3(1, 63, 2);
        assertEquals(HitCue.horizontal(self, new net.minecraft.world.phys.Vec3(4, 89, 5)),
                HitCue.horizontal(self, new net.minecraft.world.phys.Vec3(4, 22, 5)));
    }

    @Test
    void gearAndMotionUseTheSamePastFrame() {
        var tape = new WorldTape.Track();
        tape.put(1, 0, 1, 0);
        var old = tape.frame(1);
        old.heavyArmor = 3;
        old.mainClass = "mace";
        old.onGround = true;
        tape.put(2, 0, 3, 0);
        tape.frame(2).gliding = true;
        var v = new Snapshot.EnemyView();
        tape.frame(1).appearance(v);
        assertEquals(3, v.heavyArmor);
        assertEquals("mace", v.mainHandClass);
        assertTrue(v.onGround && !v.gliding);
        SnapshotBuilder.unseen(v, Vec3.ZERO, Vec3.ZERO);
        assertEquals(0, v.heavyArmor);
        assertNull(v.mainHandClass);
        assertFalse(v.onGround || v.gliding);
    }
}
