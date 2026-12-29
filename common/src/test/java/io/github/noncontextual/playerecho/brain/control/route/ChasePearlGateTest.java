package io.github.noncontextual.playerecho.brain.control.route;

import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.skill.style.NeedValue;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** LANDING1228 */
class ChasePearlGateTest {
    static Snapshot.EnemyView enemy(int id, Vec3 pos, boolean eating) {
        var e = new Snapshot.EnemyView();
        e.id = id;
        e.pos = pos;
        e.visible = true;
        e.mainHandClass = "sword";
        e.eating = eating;
        return e;
    }

    static Snapshot snapshot(Snapshot.EnemyView... enemies) {
        var s = new Snapshot();
        s.self.hp = 20;
        s.self.attackProgress = 1;
        s.inv.heldDamage = s.inv.bestMeleeDmg = 8;
        for (var e : enemies) s.targets.add(e);
        return s;
    }

    private static final Vec3 FEET = new Vec3(21, 64, 0);

    // PEARLBANK1228：三道沟加终点。只看余程会把第一道沟对岸排除，连已知失败都来不及剔除。
    private static final Vec3 FIRST = new Vec3(6.5, 64, .5);

    @Test
    void bothThrowsPriceTheFourthBankBeforeLimitingChecks() {
        var c = ChasePurposeTest.ctx(Situation.FOLLOW, 100, 20);
        c.goal = new Vec3(16.5, 64, .5);
        var a = MeansTest.aff(c.from, c.goal, (x, z, y) -> x == 5 || x == 11 || x == 13
                ? Affordances.Column.VOID : Affordances.Column.at(64, false, false));
        assertEquals(4, a.landings.size());
        var offsets = RouteScorer.Offsets.population(Tuning.get());
        for (var kind : new MeansKind[]{MeansKind.PEARL, MeansKind.WIND_PEARL}) {
            var free = RouteScorer.candidates(a, c, x -> x.kind() == kind, null);
            assertEquals(3, free.size());
            assertEquals(c.goal, RouteScorer.choose(free, offsets, 3, null).chosen().via());
            var busy = RouteScorer.candidates(a, c, x -> x.kind() == kind, x -> FIRST.equals(x.via()) ? 0 : c.walkTicks);
            assertEquals(3, busy.size());
            assertEquals(FIRST, RouteScorer.choose(busy, offsets, 3, null).chosen().via());
            var failed = RouteScorer.candidates(a, c, x -> x.kind() == kind && FIRST.equals(x.via()), null);
            assertEquals(1, failed.size());
            assertEquals(FIRST, failed.getFirst().via());
        }

        var target = enemy(1, new Vec3(16.75, 64, .5), false);
        target.raising = true;
        target.headYaw = 90;
        var s = snapshot(target, enemy(2, new Vec3(14.5, 64, .5), false));
        c.situation = Situation.CHASE;
        c.arrivalExchange = (at, time, walk) -> NeedValue.arrivalExchange(s, at, time, walk);
        var guarded = RouteScorer.candidates(a, c, x -> x.kind() == MeansKind.PEARL, null);
        assertEquals(FIRST, RouteScorer.choose(guarded, offsets, 3, null).chosen().via());
    }

    private static double balance(Snapshot.EnemyView... enemies) {
        return NeedValue.arrivalExchange(snapshot(enemies), FEET, 14, 80);
    }

    @Test
    void eatingAloneLeavesMoreTimeBeforeRetaliation() {
        var t = enemy(1, new Vec3(20, 64, 0), true);
        double open = balance(t);
        assertTrue(open > 0);
        t.eatingTicks = 20;
        assertTrue(balance(t) < open);
        t.eating = false;
        assertTrue(balance(t) < open);
        assertEquals(0, NeedValue.arrivalExchange(snapshot(t), FEET, 14, 14));
    }

    @Test
    void onlyEnemiesWhoCanReachTheLandingChangeTheExchange() {
        var t = enemy(1, new Vec3(20, 64, 0), true);
        assertTrue(balance(t, enemy(2, new Vec3(24, 64, 0), false)) < balance(t));
        assertEquals(balance(t), balance(t, enemy(2, new Vec3(40, 64, 0), false)), 1e-8);
        t.visible = false;
        assertEquals(0, balance(t));
        assertEquals(0, balance());
    }

    @Test
    void onlyChaseGetsCreditAndAnUnseenMealDoesNotVetoTravel() {
        var c = ChasePurposeTest.ctx(Situation.CHASE, Double.NaN, 20);
        var pearl = new Pearl();
        assertTrue(pearl.available(c));
        assertFalse(pearl.propose(ChasePurposeTest.gap(), c).isEmpty());
        c.noRoad = true;
        assertTrue(pearl.available(c));
        c.noRoad = false;
        var shot = pearl.propose(ChasePurposeTest.gap(), c).getFirst();
        c.arrivalExchange = (at, time, walk) -> 1;
        assertTrue(pearl.estimate(shot, c).exchange() > 0);
        c.arrivalExchange = (at, time, walk) -> -1;
        assertTrue(pearl.estimate(shot, c).exchange() < 0);
        for (Situation other : new Situation[]{Situation.FOLLOW, Situation.TRAVEL, Situation.DISENGAGE}) {
            c.situation = other;
            assertTrue(pearl.available(c));
            assertEquals(0, pearl.estimate(shot, c).exchange(), other.name());
        }
    }
}
