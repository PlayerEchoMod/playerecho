package io.github.noncontextual.playerecho.brain.perception;

import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.TargetMemory;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.AABB;
import org.junit.jupiter.api.Test;
import sun.misc.Unsafe;

import static org.junit.jupiter.api.Assertions.*;

class SeenTest {
    private static final TargetMemory.Params MEMORY = new TargetMemory.Params(10, 120, 3, 1.5, 40);

    /** No world or connection. All cases must fail before raycasting. */
    private static final class Bare extends Player {
        private Bare() { super(null, null); }
        public GameType gameMode() { return GameType.SURVIVAL; }
        public boolean isAlive() { return true; }
        public boolean isInvisibleTo(Player observer) { return true; }
        public ItemStack getItemBySlot(EquipmentSlot slot) { return ItemStack.EMPTY; }
    }

    @Test
    void behindOverheadAndInvisibleAreNotSeen() throws ReflectiveOperationException {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var field = Unsafe.class.getDeclaredField("theUnsafe");
        field.setAccessible(true);
        var unsafe = (Unsafe) field.get(null);
        var self = (Bare) unsafe.allocateInstance(Bare.class);
        var target = (Bare) unsafe.allocateInstance(Bare.class);
        var position = Entity.class.getDeclaredField("position");
        position.setAccessible(true);
        position.set(self, new net.minecraft.world.phys.Vec3(0, 1.62, 0));
        Seen vision = new Seen(50, 35);
        position.set(target, new net.minecraft.world.phys.Vec3(0, 0, -3));
        target.setBoundingBox(playerBox(0, 0, -3));
        assertFalse(vision.inCone(self, target));
        assertFalse(vision.of(self, target));
        position.set(target, new net.minecraft.world.phys.Vec3(0, 9, 1));
        target.setBoundingBox(playerBox(0, 9, 1));
        assertFalse(vision.inCone(self, target));
        assertFalse(vision.of(self, target));
        position.set(target, new net.minecraft.world.phys.Vec3(0, 0, 3));
        target.setBoundingBox(playerBox(0, 0, 3));
        assertTrue(vision.inCone(self, target.getEyePosition()));
        assertFalse(vision.of(self, target));
        target.setBoundingBox(playerBox(0, 1.2, 1.1));
        assertFalse(vision.inCone(self, new net.minecraft.world.phys.Vec3(0, 2.82, 1.1)));
        assertTrue(vision.inCone(self, target));
        assertFalse(vision.of(self, target), "身体在屏内仍须通过隐身与遮挡判定");
    }

    private static AABB playerBox(double x, double y, double z) {
        return new AABB(x - 0.3, y, z - 0.3, x + 0.3, y + 1.8, z + 0.3);
    }

    @Test
    void delayedSightUsesRecordedBodyBounds() {
        var seen = new Seen(50, 35);
        var self = new WorldTape.Frame();
        self.eyeHeight = 1.62;
        self.pitch = -1;
        var target = new WorldTape.Frame();
        target.bounds = playerBox(0, 1.2, 1.1);
        assertTrue(seen.inCone(self, target));
        target.bounds = playerBox(0, 0, -1.1);
        assertFalse(seen.inCone(self, target));
        target.bounds = playerBox(2.5, 0, 1.1);
        assertFalse(seen.inCone(self, target));
    }

    private static Snapshot scene() {
        Snapshot s = new Snapshot();
        s.self.pos = Vec3.ZERO;
        s.self.eye = new Vec3(0, 1.62, 0);
        s.tick = 100;
        return s;
    }

    @Test
    void meleeAndRememberedAscentDoNotRequireAnAttackOrExposeBodyFacts() {
        var s = scene();
        var b = new SnapshotBuilder();
        b.memory(MEMORY);
        var above = new Vec3(0, 3, 0);
        b.cue(7, s.tick, above);
        b.recall(s);
        assertEquals(above, s.searchCues.getFirst().pos());
        var m = new TargetMemory(MEMORY);
        assertNotNull(m.orientPoint(s, 60, 45));
        s.searchCues.clear();
        var e = new Snapshot.EnemyView();
        e.id = 7;
        e.pitch = e.armor = e.toughness = 20;
        e.hurtTime = 8;
        SnapshotBuilder.unseen(e, s.self.pos, above);
        assertEquals(0, e.armor + e.toughness + e.pitch + e.hurtTime);
        e.lastArmor = 20;
        e.lastToughness = 12;
        e.armor = 3;
        SnapshotBuilder.unseen(e, s.self.pos, above);
        assertEquals(20, e.armor);
        assertEquals(12, e.toughness);
        s.targets.add(e);
        m.track(e.id);
        m.saw(97, Vec3.ZERO, new Vec3(0, 1, 0));
        m.unseen();
        assertTrue(m.orientPoint(s, 60, 45).y() > s.self.eye.y());
        m.lookYaw(100, 0, 10, 50);
        assertTrue(m.searchPitch(true, 45) < 0);
        m.lookYaw(110, 0, 10, 50);
        assertEquals(0, m.searchPitch(true, 45));
        assertEquals(0, m.searchPitch(false, 45));
    }

    @Test
    void f5CameraShowsRearWhenRetreatingAndCloseAroundWhenAerial() {
        var seen = new Seen(55, 45);
        var self = new WorldTape.Frame(); self.eyeHeight = 1.62f;
        var behind = new WorldTape.Frame(); behind.bounds = playerBox(0, 0, -3);
        var front = new WorldTape.Frame(); front.bounds = playerBox(0, 0, 6);
        assertFalse(seen.inCone(self, behind));
        assertTrue(seen.inCone(self, front));
        seen.camera(Seen.Camera.choose(true, true, false));
        assertEquals(Seen.Camera.THIRD_FRONT, seen.camera());
        assertTrue(seen.inCone(self, behind));
        assertFalse(seen.inCone(self, front));
        seen.camera(Seen.Camera.choose(true, false, true));
        assertEquals(Seen.Camera.THIRD_BACK, seen.camera());
        assertTrue(seen.inCone(self, behind));
        assertTrue(seen.inCone(self, front));
        assertEquals(Seen.Camera.FIRST, Seen.Camera.choose(false, true, true));
    }
}
