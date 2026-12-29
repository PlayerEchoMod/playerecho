package io.github.noncontextual.playerecho.brain.skill.style;

import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.skill.melee.Arms;
import io.github.noncontextual.playerecho.brain.skill.ranged.ShotLead;
import io.github.noncontextual.playerecho.brain.skill.ranged.BowShot;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class BowExchangeTest {
    final Snapshot s = new Snapshot();
    final Snapshot.EnemyView e = new Snapshot.EnemyView();
    final ShotLead lead = new ShotLead();

    BowExchangeTest() {
        s.self.eye = new Vec3(0, 1.62, 0);
        s.self.hp = 20;
        s.self.onGround = e.visible = e.onGround = true;
        e.id = 1;
        e.mainHandClass = "sword";
        e.facingDot = 1;
        e.headYaw = 180;
        e.swingAgo = 20;
        s.targets.add(e);
        s.inv.bestMeleeCd = 12.5f;
        s.inv.bestMeleeDmg = 7;
        s.inv.heldDamage = 7;
        s.inv.arrows = 64;
        s.inv.bowSlot = 0;
        s.self.attackProgress = 1;
        s.host.shots = lead;
        s.host.bow = ArrowProfile.PLAIN;
        at(3);
    }

    void at(double z) {
        e.pos = new Vec3(0, 0, z);
        e.eye = e.pos.add(s.self.eye);
        e.dist = z;
    }

    final HabitView perfect = new HabitView() {
        public double num(String key, double d) { return key.equals("tier.perfect") ? 1 : d; }
        public String str(String key, String d) { return key.equals("mace.groundWeapon") ? "axe" : d; }
    };

    @Test void idleVisibleBowNeedsTimeToDraw() {
        e.mainHandClass = "bow";
        new BowShot(null).observe(s, perfect);
        assertTrue(NeedValue.arrival(e) >= ArrowProfile.DRAW);
    }

    @Test void onlyConsecutiveVisibleUseAdvancesHisShot() {
        var frame = new io.github.noncontextual.playerecho.brain.perception.WorldTape.Frame();
        e.mainHandClass = "crossbow";
        e.viewDelay = 2;
        frame.loading = true;
        frame.ranged(e, null, 1, true);
        frame.ranged(e, e, 1, true);
        frame.ranged(e, e, 0, true);
        assertEquals(2, e.loadTicks);
        ArrowProfile.observeArrow(e);
        assertEquals(24, NeedValue.arrival(e));
        frame.ranged(e, e, 1, false);
        assertEquals(0, e.loadTicks);
        frame.loading = false;
        frame.charged = true;
        frame.ranged(e, e, 1, true);
        ArrowProfile.observeArrow(e);
        assertEquals(2, NeedValue.arrival(e));
        assertEquals(0, NeedValue.from(s, e, 2));
        assertTrue(NeedValue.from(s, e, 3) > 0);
        frame.charged = false;
        frame.drawing = true;
        e.mainHandClass = "bow";
        frame.ranged(e, e, 2, true);
        ArrowProfile.observeArrow(e);
        assertEquals(19, NeedValue.arrival(e));
    }

    @Test void slowUseDoesNotBorrowASprint() {
        var bow = new BowShot(null);
        for (int i = 1; i <= 50; i++) {
            s.tick = i;
            e.eating = i == 50;
            e.eatingTicks = e.eating ? 1 : 0;
            e.pos = new Vec3(i == 50 ? .056 : (i - 49) * .28, 0, 12);
            e.eye = e.pos.add(s.self.eye);
            bow.observe(s, perfect);
        }
        var shot = s.host.shots.predict(s, e, 2, s.host.bow, false);
        assertTrue(shot.centre().x() < 1);
    }

    @Test void impulseDoesNotPriceWalkingAsImpossible() {
        at(4);
        e.onGround = false;
        e.lastFloor = 0;
        e.hurtTime = 8;
        e.estVel = new Vec3(0, .3, .4);
        assertTrue(NeedValue.output(s).damage() > 0);
        assertTrue(ShotValue.walk(s) > 0);
        s.host.bow = null;
        assertTrue(NeedValue.engage(s, e, e.dist) > 0);
    }

    @Test void crossingTheLineOfSightDoesNotMeanRunningAtTheArcher() {
        e.pos = new Vec3(15, 0, 5);
        e.dist = e.pos.length();
        e.estVel = new Vec3(0, 0, -.28);
        assertEquals(0, NeedValue.output(s).damage());
    }

    @Test void perfectHasNoWeaponTaste() {
        s.inv.selected = 2;
        s.inv.arms = new MeleeArm[36];
        s.inv.arms[0] = new MeleeArm(0, "sword", "sword", 7, 12.5, 0, 0);
        s.inv.arms[1] = new MeleeArm(1, "axe", "axe", 9, 20, 0, 100);
        at(12);
        e.armor = 20;
        e.toughness = 8;
        assertSame(s.inv.arms[0], Arms.main(s, perfect));
    }

    @Test void chargeBelongsToTheSelectedArm() {
        var sword = new MeleeArm(0, "sword", "sword", 7, 12.5, 0, 0);
        s.inv.choice = new MeleeArm.Choice(sword, sword, null, 0);
        s.inv.selected = 1;
        s.inv.heldDamage = 9;
        assertEquals(13.5, NeedValue.output(s).start());
    }

    @Test void fourFullSwingsFit() {
        assertEquals(NeedValue.beaten(s, 4 * NeedValue.strike(s, e)), ShotValue.walk(s));
    }

    @Test void theHurtWindowLimitsDamageButNotAmmo() {
        at(20);
        var fast = new ArrowProfile(true, true, 0, 2, 0, 0, 1, 0);
        var shot = new AttackUtility.Shot(1, 2, WeaponTrace.Projectile.BOLT, 2, 1, null, -1, null, fast);
        var plan = ShotValue.plans(s, shot, 6, 1, .1);
        assertEquals(8, plan.dealt());
        assertEquals(NeedValue.beaten(s, 8) - 17 * .1, plan.value(), 1e-9);
    }

    double volley(int punch) {
        var p = new ArrowProfile(false, false, 20, 2, punch, 0, 1, 0);
        var shot = new AttackUtility.Shot(1, 21, WeaponTrace.Projectile.ARROW, 8, 1, null, -1, null, p);
        return ShotValue.plans(s, shot, 3, 1, 0).value();
    }

    @Test void punchCanSaveAnIncomingSwingWhileShooting() {
        at(6);
        s.inv.bestMeleeDmg = 1;
        assertTrue(volley(2) > volley(0));
    }

    @Test void closingBeforeHisSpentSwingRecoversCostsNothing() {
        at(4.12);
        e.estVel = new Vec3(0, 0, -.28);
        e.swingAgo = 0;
        double spent = ShotValue.walk(s);
        e.swingAgo = 20;
        assertTrue(spent > ShotValue.walk(s));
    }

    @Test void shieldOpeningChangesTheReleaseDate() {
        e.raising = true;
        e.raiseTicks = 30;
        assertTrue(AttackUtility.bow(s).release() > 21);
        e.observedShieldDuration = 35;
        assertEquals(6, ShieldFront.opening(s, e, s.host.bow));
        assertEquals(21, AttackUtility.bow(s).release());
        assertEquals(0, ShieldFront.opening(s, e, new ArrowProfile(true, true, 25, 2, 0, 1, 1, 0)));
    }

    @Test void targetChoiceDoesNotUsePrivateHistoryOfOneCandidate() {
        at(20);
        s.inv.bestMeleeDmg = 1;
        s.host.shots = (snap, foe, delay, weapon, rocket) -> new Snapshot.Flight(0, 0, 7, foe.id == 1 ? 1 : 0, foe.pos);
        double current = NeedValue.engage(s, e, e.dist);
        e.id++;
        assertEquals(current, NeedValue.engage(s, e, e.dist));
    }

    @Test void eachLoadedBoltUsesItsOwnProfile() {
        s.host.crossbow = new ArrowProfile(true, true, 25, 2, 0, 0, 3, 10);
        var other = new ArrowProfile(true, true, 10, 2, 0, 1, 1, 0);
        var shot = AttackUtility.loaded(s, new Snapshot.Bolt(3, false, -1, other));
        assertSame(other, shot.weapon());
        assertEquals(12, shot.period());
    }

    @Test void dateImpactAtBoxEntryInsteadOfBodyCentre() {
        at(15);
        for (int i = 0; i < 4; i++) lead.see(1, i, e.pos, true);
        var flight = lead.predict(s, e, 1, ArrowProfile.PLAIN, false);
        assertEquals(5, Math.ceil(flight.ticks()));
    }

    @Test void chargingAndLookingShareThisFramesForecasts() {
        for (int i = 0; i < 10; i++) lead.see(e.id, i, e.pos, true);
        var shot = lead.predict(s, e, 21, s.host.bow, false);
        lead.predict(s, e, 2, s.host.bow, false);
        assertSame(shot, lead.predict(s, e, 21, s.host.bow, false));
    }

    @Test void aSingleMatchingTurnCannotCertifyItself() {
        double x = 0;
        for (int i = 0; i < 30; i++) {
            x += i / 10 % 2 == 0 ? .28 : -.28;
            lead.see(1, i, new Vec3(x, 0, 12), true);
        }
        assertTrue(lead.solve(s.self.eye, 2, .5, 1.8, Vec3.ZERO, 3, false).chance() < 1);
    }
}
