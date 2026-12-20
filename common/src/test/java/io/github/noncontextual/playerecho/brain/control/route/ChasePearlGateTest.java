package io.github.noncontextual.playerecho.brain.control.route;

import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** 追敌珍珠只在对手正在吃东西、身边没有别的敌人时扔；跟首领、脱身不受这道门影响 */
class ChasePearlGateTest {
    static Snapshot.EnemyView enemy(int id, Vec3 pos, boolean eating) {
        var e = new Snapshot.EnemyView();
        e.id = id;
        e.pos = pos;
        e.visible = true;
        e.eating = eating;
        return e;
    }

    static Snapshot snapshot(Snapshot.EnemyView... enemies) {
        var s = new Snapshot();
        for (var e : enemies) s.targets.add(e);
        return s;
    }

    @Test
    void eatingAloneOpensThePearl() {
        assertTrue(RouteParams.chasePearl(snapshot(enemy(1, new Vec3(20, 64, 0), true))));
    }

    @Test
    void notEatingOrAMateNearbyKeepsThePearl() {
        assertFalse(RouteParams.chasePearl(snapshot(enemy(1, new Vec3(20, 64, 0), false))), "not eating");
        assertFalse(RouteParams.chasePearl(snapshot(enemy(1, new Vec3(20, 64, 0), true), enemy(2, new Vec3(24, 64, 0), false))), "a mate 4 blocks away");
        assertTrue(RouteParams.chasePearl(snapshot(enemy(1, new Vec3(20, 64, 0), true), enemy(2, new Vec3(40, 64, 0), false))), "the other enemy is far");
        var hidden = enemy(1, new Vec3(20, 64, 0), true);
        hidden.visible = false;
        assertFalse(RouteParams.chasePearl(snapshot(hidden)), "an unseen target is not known to be eating");
        assertFalse(RouteParams.chasePearl(new Snapshot()), "no target");
    }

    @Test
    void theGateOnlyBindsTheChase() {
        RouteContext c = ChasePurposeTest.ctx(Situation.CHASE, Double.NaN, 20);
        c.chasePearl = false;
        assertFalse(new Pearl().available(c), "chase without an opening");
        assertTrue(new Pearl().propose(ChasePurposeTest.gap(), c).isEmpty());
        c.noRoad = true;
        assertTrue(new Pearl().available(c), "no walking road: the pearl is the crossing");
        c.noRoad = false;
        c.chasePearl = true;
        assertTrue(new Pearl().available(c), "chase with an opening");
        for (Situation other : new Situation[]{Situation.FOLLOW, Situation.TRAVEL, Situation.DISENGAGE}) {
            RouteContext o = ChasePurposeTest.ctx(other, Double.NaN, 20);
            o.chasePearl = false;
            assertTrue(new Pearl().available(o), other.name());
        }
    }
}
