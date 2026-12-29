package io.github.noncontextual.playerecho.brain.skill.escape;

import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.skill.style.Displacement;
import io.github.noncontextual.playerecho.brain.skill.style.FlightCourse;
import io.github.noncontextual.playerecho.brain.skill.style.NeedValue;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** 往哪飞、吃不吃只由分数决定：除了敌人的位置、动作和伤害，两边的局面一模一样，选出来的自己不同 */
class EscapeEmergenceTest {
    private static final Displacement.Launch ROCKET = new Displacement.Launch(0, 0, 2, true);

    /** 朝 −z（yaw 180）滑翔 */
    private static Snapshot flying() {
        Snapshot s = new Snapshot();
        s.self.pos = new Vec3(0, 12, 0);
        s.self.eye = new Vec3(0, 12.4, 0);
        s.self.vel = new Vec3(0, 0, -1);
        s.self.yaw = 180;
        s.self.pitch = -10;
        s.self.gliding = true;
        s.self.hp = s.self.maxHp = 20;
        s.lift.flightTurnTicks = angle -> Math.max(1, (angle + 24) / 25);
        return s;
    }

    private static Snapshot standing(float hp) {
        Snapshot s = new Snapshot();
        s.self.pos = Vec3.ZERO;
        s.self.eye = new Vec3(0, 1.62, 0);
        s.self.onGround = true;
        s.self.hp = hp;
        s.self.maxHp = 20;
        s.self.armor = 20;
        s.self.toughness = 8;
        s.inv.heldDamage = s.inv.bestMeleeDmg = 8;
        s.inv.bestMeleeCd = 12.5f;
        s.inv.slots.put(ItemIds.HEAL, 0);
        s.inv.counts.put(ItemIds.GOLDEN_APPLE, 8);
        return s;
    }

    /** 感知和防锤那边会写的都写上；会不会砸到、砸多疼由 BurstThreat 推 */
    private static void enemy(Snapshot s, String hand, Vec3 at, Vec3 vel) {
        var e = new Snapshot.EnemyView();
        e.id = 7;
        e.visible = true;
        e.mainHandClass = hand;
        e.pos = at;
        e.eye = at.add(new Vec3(0, 1.62, 0));
        e.estVel = vel;
        e.onGround = vel.lengthSqr() == 0;
        e.dist = at.sub(s.self.pos).length();
        e.reachDist = Math.max(0, e.dist - .3);
        e.inReach = e.dist <= 3;
        e.facingDot = 1;
        s.targets.add(e);
        var v = new Snapshot.ThreatView();
        v.id = 7;
        v.visible = true;
        v.onGround = e.onGround;
        v.mainHandClass = hand;
        v.pos = at;
        v.vel = v.vel3 = vel;
        v.observedFall = e.onGround ? 0 : 6;
        s.threats.add(v);
        var diver = BurstThreat.diver(s);
        s.smashDue = diver == null ? Long.MIN_VALUE : s.tick + diver.contact().etaMin();
        s.smashDamage = s.smashGlideDamage = diver == null ? 0 : diver.pain();
    }

    private static double turned(FlightCourse.Line line) { return Math.abs(Angles.wrap(line.yaw() - 180)); }

    @Test void theSameEnemyIsFlownOverOrAvoidedByWhatHeCanDo() {
        Snapshot below = flying(), above = flying(), ahead = flying();
        enemy(below, null, new Vec3(0, 5, -9), Vec3.ZERO);
        enemy(above, "mace", new Vec3(0, 21, -8), new Vec3(0, -.6, 0));
        enemy(ahead, "mace", new Vec3(0, 21, -9), new Vec3(0, -.6, 0));
        var over = new FlightCourse(below);
        var past = new FlightCourse(above);
        var under = new FlightCourse(ahead);
        assertEquals(0, turned(over.best(ROCKET, 180, AirEscape.CRUISE)), 1e-9);
        // At eight blocks a boost clears the fall before the attacker can correct his drift.
        assertTrue(above.smashDamage > 0);
        assertEquals(1, past.line(FlightCourse.COAST, 180, AirEscape.CRUISE).move().motion().struck());
        assertEquals(0, past.line(ROCKET, 180, AirEscape.CRUISE).move().motion().struck());
        assertEquals(0, turned(past.best(ROCKET, 180, AirEscape.CRUISE)), 1e-9);
        var dodge = under.best(ROCKET, 180, AirEscape.CRUISE);
        assertTrue(ahead.smashDamage > 0);
        assertEquals(1, under.line(ROCKET, 180, AirEscape.CRUISE).move().motion().struck());
        assertEquals(0, dodge.move().motion().struck());
        assertTrue(turned(dodge) > 0);
        assertTrue(over.line(ROCKET, 180, AirEscape.CRUISE).value() > under.line(ROCKET, 180, AirEscape.CRUISE).value(),
                "the same line costs more under a falling mace");
    }

    @Test void aWallOnTheLineTurnsItAndCostsMoreThanAHarmlessEnemy() {
        Snapshot open = flying(), walled = flying();
        // 八个方向从 +z 起每 45° 一格；4 = −z，正前方 6 格是墙
        walled.descend.walls = new double[]{32, 32, 32, 32, 6, 32, 32, 32};
        assertEquals(0, turned(new FlightCourse(open).best(ROCKET, 180, AirEscape.CRUISE)), 1e-9);
        var courses = new FlightCourse(walled);
        assertTrue(turned(courses.best(ROCKET, 180, AirEscape.CRUISE)) > 0);
        Snapshot fist = flying();
        enemy(fist, null, new Vec3(0, 5, -8), Vec3.ZERO);
        assertTrue(new FlightCourse(fist).line(ROCKET, 180, AirEscape.CRUISE).value() > courses.line(ROCKET, 180, AirEscape.CRUISE).value());
    }

    /** 已经来不及转弯的墙：往哪转都照现在的速度撞上去 */
    @Test void aTurnThatCannotFinishStillPaysForTheWall() {
        Snapshot near = flying(), far = flying();
        near.lift.flightTurnTicks = far.lift.flightTurnTicks = angle -> Math.max(1, (int) (angle / 5));
        near.descend.walls = new double[]{32, 32, 32, 32, 3, 32, 32, 32};
        far.descend.walls = new double[]{32, 32, 32, 32, 25, 32, 32, 32};
        assertTrue(new FlightCourse(near).line(ROCKET, 270, AirEscape.CRUISE).value() < new FlightCourse(far).line(ROCKET, 270, AirEscape.CRUISE).value());
    }

    /** 同一个人、同一把锤、同样的血和苹果，只差他在哪 */
    @Test void theSameAppleIsEatenOnlyWhileNothingCanLand() {
        Snapshot away = standing(8), overhead = standing(8);
        enemy(away, "mace", new Vec3(14, 0, 0), Vec3.ZERO);
        enemy(overhead, "mace", new Vec3(0, 9, 0), new Vec3(0, -.6, 0));
        assertEquals(HealingFood.mealValue(away, NeedValue.H), HealingFood.mealValue(overhead, NeedValue.H), 1e-9, "the bite itself is worth the same");
        NeedValue.fill(away);
        NeedValue.fill(overhead);
        String msg = java.util.Arrays.toString(away.needValue) + " / " + java.util.Arrays.toString(overhead.needValue);
        double eat = away.needValue[Need.HEAL.ordinal()], held = overhead.needValue[Need.HEAL.ordinal()];
        assertTrue(eat > away.needValue[Need.AVOID.ordinal()] && eat > away.needValue[Need.FIGHT.ordinal()], msg);
        assertTrue(held < overhead.needValue[Need.AVOID.ordinal()], msg);
        for (Snapshot s : new Snapshot[]{away, overhead}) {
            s.self.activeConsumable = true;
            s.self.useLeft = 25;
        }
        assertTrue(NeedValue.finishHeal(away, false));
        assertFalse(NeedValue.finishHeal(overhead, false), "a bite already started is dropped too");
    }
}
