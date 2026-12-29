package io.github.noncontextual.playerecho.brain.skill.sustain;

import io.github.noncontextual.playerecho.brain.control.BucketReturn;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.Fluid;
import io.github.noncontextual.playerecho.brain.core.HotbarSlot;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.PlaceProbe;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class DouseTest {
    /** 正收着以前的水又着了火：先灭火，做完手里还是最开始那一件 */
    @Test
    void catchingFireWhileCollectingStillEndsOnTheOriginalSlot() {
        Snapshot s = new Snapshot();
        s.tick = 100;
        s.self.hp = s.self.maxHp = 20;
        s.self.pos = new Vec3(0.5, 0, 0.5);
        s.self.eye = new Vec3(0.5, 1.62, 0.5);
        s.self.onGround = true;
        s.inv.selected = 0;
        s.inv.slots.put(ItemIds.WATER_BUCKET, 2);
        s.inv.counts.put(ItemIds.WATER_BUCKET, 1);
        s.inv.slots.put(ItemIds.BUCKET, 5);
        s.inv.counts.put(ItemIds.BUCKET, 1);
        PlaceProbe probe = new PlaceProbe() {
            public int cell(int x, int y, int z) { return EMPTY; }
            public Vec3 face(int x, int y, int z, Vec3 eye) { return null; }
            public boolean placesNow(int x, int y, int z) { return false; }
            public boolean placeAllowed() { return true; }
            @Override public Drain drain(Vec3 at, Fluid kind) { return Drain.AIMED; }
        };
        var pickup = new BucketReturn(probe, 4, 20, 20, m -> {});
        var douse = new Douse(() -> true, Douse.Params.of(ContentRegistry.get().skill("douse").json), pickup);
        var c = new SkillContext(s, null, null, null, null, null, 0, null);
        var run = new SkillRun(douse, null, null, 0, 0, null);
        List<Intent> out = new ArrayList<>();
        pickup.owe(s, Fluid.WATER, new Vec3(1, 0, 0));
        s.tick = 5000;
        douse.tick(run, c, out::add);
        assertEquals(ItemIds.BUCKET, out.getLast().get(Channel.HOTBAR));
        s.inv.selected = 5;
        s.buff.onFire = true;
        s.buff.fireTicks = 200;
        s.tick++;
        douse.tick(run, c, out::add);
        assertTrue(douse.busy());
        s.buff.onFire = false;
        s.tick++;
        douse.tick(run, c, out::add);
        assertFalse(douse.busy());
        assertEquals(new HotbarSlot(0), out.getLast().get(Channel.HOTBAR));
    }
}
