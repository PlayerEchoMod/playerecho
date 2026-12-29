package io.github.noncontextual.playerecho.unit;

import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.perception.WorldTape;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class BowAmmoTest {
    @Test void incomingBoltIncludesTheCandidatesDistanceAndVisibleLoad() {
        var s = new Snapshot();
        s.tick = 10;
        var prior = new Snapshot.EnemyView();
        prior.id = 1;
        prior.visible = true;
        prior.viewDelay = 2;
        prior.loadTicks = 10;
        s.mace.others.add(prior);
        var f = new WorldTape.Frame();
        f.tick = 9;
        f.loading = true;
        var v = new Snapshot.EnemyView();
        v.id = 1;
        v.visible = true;
        v.mainHandClass = "crossbow";
        v.pos = new Vec3(0, 0, 12);
        v.viewDelay = 2;
        TargetPick.ranged(s, v, f, Vec3.ZERO);
        assertEquals(11, v.loadTicks);
        assertEquals(18, v.arrowAt);
        v.id = 2;
        TargetPick.ranged(s, v, f, Vec3.ZERO);
        assertEquals(1, v.loadTicks);
        assertEquals(28, v.arrowAt);
    }

    @Test void plannedRocketPrecedesLooseArrowsUntilLoadingBegins() {
        var inv = new Snapshot().inv;
        inv.arrows = 64;
        inv.packSlots.put(ItemIds.STAR_ROCKET, 12);
        assertEquals(12, SoldierHands.rocketSlot(inv, false, false, true));
        assertEquals(-1, SoldierHands.rocketSlot(inv, false, false, false));
        assertEquals(-1, SoldierHands.rocketSlot(inv, false, true, true));
        assertEquals(-1, SoldierHands.rocketSlot(inv, true, false, true));
    }
}
