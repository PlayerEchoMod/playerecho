package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.escape.AirEscape;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class AirEscapeCourseTest {
    @Test void aerialHealingKeepsItsDistanceAfterGettingClear() {
        var s = new Snapshot();
        s.self.pos = Vec3.ZERO;
        s.self.hp = 10;
        s.self.maxHp = 20;
        s.inv.slots.put(ItemIds.HEAL, 1);
        var enemy = new Snapshot.EnemyView();
        enemy.visible = true;
        enemy.pos = new Vec3(30, 0, 0);
        s.targets.add(enemy);

        assertFalse(AirEscape.needed(s, Need.HEAL), "a distant enemy does not require the bot to escape again");
        enemy.pos = new Vec3(2, 0, 0);
        assertTrue(AirEscape.needed(s, Need.HEAL), "the bot can make space against a nearby enemy before eating");
        enemy.pos = new Vec3(30, 0, 0);
        s.self.hp = 6;
        s.escapeLow = true;
        assertTrue(AirEscape.needed(s, Need.HEAL), "critical health can still interrupt the current attack flight");
    }

    @Test void aTurnThatCannotFinishBeforeImpactMustNotCommit() {
        var setup = new AirEscapeSteerTest();
        setup.f.h.override("tier.glide", 3);
        setup.f.s.lift.flightTurnTicks = angle -> Math.max(1, angle);
        var flight = setup.begin((a, b) -> b.z() < -4.95);
        assertEquals(AirEscape.Out.FAILED, setup.tick(flight, 1), "even the intermediate body arc hits the wall during a 1 degree/tick turn");
        assertFalse(setup.rocket());
    }

    @Test void twoSafeTakeoffExitsProduceBothEscapeDirections() {
        int left = 0, right = 0;
        for (int seed = 1; seed <= 32; seed++) {
            var setup = new AirEscapeSteerTest();
            setup.f.h.override("tier.glide", 3);
            var s = setup.f.s;
            s.self.pos = Vec3.ZERO;
            s.self.eye = new Vec3(0, 1.62, 0);
            s.self.vel = Vec3.ZERO;
            s.self.onGround = true;
            s.self.gliding = false;
            s.lift.flightTurnTicks = angle -> Math.max(1, (angle + 24) / 25);
            var flight = AirEscape.flight((a,b) -> true).flightClear((a,b) -> b.z() > -6 || Math.abs(b.x()) > 1.5);
            var c = new SkillContext(s, null, null, setup.f.h, setup.f.ctx.purpose, Rng.seeded(seed));
            assertTrue(flight.beginFlight(c), "the forward wall leaves two open exits");
            flight.tick(setup.owner, c, setup.f.out::add);
            double yaw = AirEscapeSteerTest.yawDiff(setup.look()[0], 180);
            assertTrue(Math.abs(yaw) > 10);
            if (yaw > 0) left++; else right++;
        }
        assertTrue(left > 0 && right > 0, "symmetric exits should both be used: " + left + "/" + right);
    }

    @Test void visibleEnemyOnTheLineChangesTheOpenCourse() {
        var setup = new AirEscapeSteerTest();
        setup.f.h.override("tier.glide", 3);
        var s = setup.f.s;
        s.lift.flightTurnTicks = angle -> Math.max(1, (angle + 24) / 25);
        var flight = setup.begin((a,b) -> false);
        setup.tick(flight, 1);
        double initial = setup.look()[0];
        var enemy = new Snapshot.EnemyView();
        enemy.id = 42; enemy.visible = true; enemy.mainHandClass = "sword"; enemy.facingDot = 1;
        enemy.pos = s.self.pos.add(Ballistics.direction(initial, 0).scale(5)); enemy.eye = enemy.pos.add(new Vec3(0,1.6,0));
        enemy.dist = enemy.pos.sub(s.self.pos).length();
        s.targets.add(enemy);
        boolean turnedAway = false;
        for (int t=2;t<=10;t++) {
            if (setup.tick(flight, t) != AirEscape.Out.RUNNING) break;
            double yaw = setup.look()[0];
            if (Math.abs(AirEscapeSteerTest.yawDiff(yaw, initial)) > 20) turnedAway = true;
        }
        assertTrue(turnedAway, "the unobstructed heading must respond to the enemy seen on it");
    }

    /** 飞着的时候，正前方 8 格出现同一个敌人；返回之后偏开原来的航线多少度 */
    private static double courseWith(String hand, double feltHit, double height, double falling) {
        var setup = new AirEscapeSteerTest();
        setup.f.h.override("tier.glide", 3);
        var s = setup.f.s;
        s.lift.flightTurnTicks = angle -> Math.max(1, (angle + 24) / 25);
        var flight = setup.begin((a, b) -> false);
        setup.tick(flight, 1);
        double course = setup.look()[0];
        s.self.yaw = (float) course; s.self.vel = Ballistics.direction(course, 0);
        var enemy = new Snapshot.EnemyView();
        enemy.id = 42; enemy.visible = true; enemy.onGround = falling == 0; enemy.facingDot = 1;
        enemy.mainHandClass = hand; enemy.feltHit = feltHit;
        enemy.pos = s.self.pos.add(Ballistics.direction(course, 0).scale(8)).add(new Vec3(0, height, 0)); enemy.eye = enemy.pos.add(new Vec3(0, 1.62, 0));
        enemy.estVel = new Vec3(0, -falling, 0);
        enemy.dist = enemy.pos.sub(s.self.pos).length();
        s.targets.add(enemy);
        if (falling > 0) {
            var view = new Snapshot.ThreatView();
            view.id = 42; view.visible = true; view.mainHandClass = hand; view.pos = enemy.pos;
            view.vel = view.vel3 = enemy.estVel; view.observedFall = 6;
            s.threats.add(view);
        }
        for (int t = 2; t <= 7; t++) {
            if (!s.threats.isEmpty()) s.threats.getFirst().frame = t;
            // 防锤那边每 tick 写的「哪一 tick 砸到、掉多少血」
            var diver = BurstThreat.diver(s);
            s.smashDue = diver == null ? Long.MIN_VALUE : t + diver.contact().etaMin();
            s.smashDamage = s.smashGlideDamage = diver == null ? 0 : diver.pain();
            assertEquals(AirEscape.Out.RUNNING, setup.tick(flight, t));
        }
        return Math.abs(AirEscapeSteerTest.yawDiff(setup.look()[0], course));
    }

    /** 同一个敌人只换手里的东西和高度：脚下空手的从他头上飞过去，头顶拿重锤砸下来的绕开 */
    @Test void theSameEnemyBendsTheCourseOnlyWhereHeCanHurt() {
        double below = courseWith(null, 0, -7, 0), above = courseWith("mace", 0, 9, .6);
        assertEquals(0, below, 1, "a bare hand far below is flown over");
        assertTrue(above > 20, "the smash coming down on this line bends it: " + above);
    }

    /** 叫不出名字的东西也一样：只有「挨过他一下掉多少血」这个数不同 */
    @Test void anUnknownWeaponBendsTheCourseByWhatItsBlowsCost() {
        double weak = courseWith("modded:glaive", .5, 0, 0), strong = courseWith("modded:glaive", 14, 0, 0);
        assertTrue(strong > weak, "the harder it hits the further the course bends: " + weak + " / " + strong);
    }

    @Test void previewsForThreeOwnersShareAWorldRequestAndBoundTheFullSearch() {
        int[] allowed={0}, requests={0}, bodyQueries={0}, supportQueries={0};
        for(int i=0;i<300;i++) {
            var setup=new AirEscapeSteerTest();
            setup.f.h.override("tier.glide",3);
            setup.f.s.lift.flightTurnTicks=a->2;
            var planner=new io.github.noncontextual.playerecho.brain.skill.escape.EscapeCoursePlanner(
                    box->{bodyQueries[0]++;return true;},point->{supportQueries[0]++;return true;},
                    ()->{requests[0]++;if(allowed[0]==2)return false;allowed[0]++;return true;});
            for(int carrier=0;carrier<3;carrier++) {
                var flight=AirEscape.flight((a,b)->true).planning(planner);
                assertEquals(i<2,flight.flightReady(setup.f.ctx));
            }
        }
        assertEquals(300,requests[0]);
        assertEquals(2,allowed[0]);
        assertTrue(bodyQueries[0]>0 && bodyQueries[0]<=2*FlightEnvelope.Budget.MAX_QUERIES);
        assertTrue(supportQueries[0]>0 && supportQueries[0]<=16);
    }

    @Test void aVoidEndpointIsExcludedEvenWithOpenAirAndOneRocket() {
        var setup=new AirEscapeSteerTest();
        setup.f.h.override("tier.glide",3);
        setup.f.s.mace.rocketStock=setup.f.s.mace.fireworks=1;
        var planner=new io.github.noncontextual.playerecho.brain.skill.escape.EscapeCoursePlanner(
                box->true,point->false,()->true);
        var flight=AirEscape.flight((a,b)->true).planning(planner);
        assertFalse(flight.flightReady(setup.f.ctx));
        assertFalse(flight.beginFlight(setup.f.ctx));
        assertFalse(setup.rocket());
    }
}
