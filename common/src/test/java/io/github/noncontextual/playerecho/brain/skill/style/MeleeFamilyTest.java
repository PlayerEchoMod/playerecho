package io.github.noncontextual.playerecho.brain.skill.style;

import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.CommandMode;
import io.github.noncontextual.playerecho.brain.core.CommandParams;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.TrialGround;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.core.WeaponProfile;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.skill.ActionBook;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class MeleeFamilyTest {
    private final Snapshot s = new Snapshot();
    private final Snapshot.EnemyView foe = new Snapshot.EnemyView();
    private final ActionBook book = new ActionBook();
    private final SkillContext c = new SkillContext(s, null, null, null, null, 0, null, book);

    MeleeFamilyTest() {
        s.self.onGround = true;
        s.self.eye = new Vec3(0, 1.62, 0);
        s.self.attackProgress = s.mace.attackCharge = 1;
        s.self.attackPerTick = s.inv.bestMeleeCd = 12.5f;
        s.inv.bestMeleeDmg = 8;
        s.inv.selected = 0;
        foe.pos = new Vec3(2.8, 0, 0);
        foe.eye = new Vec3(2.8, 1.62, 0);
        foe.dist = 2.8;
        foe.visible = foe.inReach = foe.eating = foe.onGround = true;
        foe.armor = 20;
        foe.toughness = 12;
        s.targets.add(foe);
    }

    @Test
    void anExpectedLethalHitPricesTheReleaseAndDoesNotEraseAnEarlierShot() {
        s.targets.clear();
        s.self.hp = 4;
        s.smashDue = s.tick + 1;
        s.smashDamage = 4;
        var slow = new KnockStyle();
        var released = new CritStyle();
        double[] value = { 8 };
        Composition.add(c, slow, Composition.HANDS, snap -> true, (ctx, w) ->
                w.apply(null, new ActionEffect(2, 2, 0, -value[0], 0, 0), 0, 0));
        Composition.add(c, released, Composition.HANDS, snap -> true, (ctx, w) ->
                w.projectile(new ActionEffect(1, 6, 0, -8, 0, 0), true));
        book.seal();
        assertNull(Composition.partner(c, k -> k == slow));
        assertSame(released, Composition.partner(c, k -> true));
        value[0] = 40;
        for (double harm : new double[] { 3.99, 4, 4.01 }) {
            s.smashDamage = harm;
            assertSame(slow, Composition.partner(c, k -> k == slow));
            assertSame(released, Composition.partner(c, k -> true));
        }
        s.smashDamage = 16;
        assertNull(Composition.partner(c, k -> k == slow));
        s.smashDue = s.tick + 2;
        assertSame(slow, Composition.partner(c, k -> true));
    }

    private SkillContext spearContext() {
        var h = new HabitView() {
            public double num(String path, double fallback) {
                return switch (path) {
                    case "elytraSpear.holdEta" -> 16;
                    case "tier.spearStab" -> 3;
                    default -> fallback;
                };
            }
            public String str(String path, String fallback) { return fallback; }
        };
        return new SkillContext(s, null, h, null, null, 0, null, book);
    }

    @Test
    void continuingAChargeUsesRemainingTimeAndTheOriginalOffer() {
        var ctx = spearContext();
        var use = new KineticUse();
        var charge = new WeaponProfile.Kinetic(3, 10, new WeaponProfile.Condition(10, .5, .5), null, null, 4.5, 1);
        s.mace.weapons = java.util.List.of(new WeaponProfile(0, 0, 2, 4.5, 0, 8, 12.5, 0, 0, true, true, charge));
        s.inv.hotbarItems[0] = "minecraft:netherite_spear";
        s.self.hp = 4;
        s.self.yaw = -90;
        s.mace.velocity = new Vec3(1, 0, 0);
        foe.pos = new Vec3(6.5, 0, 0);
        foe.eye = new Vec3(6.5, 1.62, 0);
        foe.dist = 6.5;
        use.registerActions(ctx);
        book.seal();
        assertSame(use, Composition.partner(ctx, k -> true));
        s.parallel = use.id();
        use.tick(use.start(ctx), ctx, it -> {});
        s.tick++;
        s.self.activeItem = s.inv.hotbarItems[0];
        s.self.usingItem = true;
        s.self.useTicks = 1;
        s.self.pos = new Vec3(1, 0, 0);
        s.self.eye = new Vec3(1, 1.62, 0);
        foe.dist = 5.5;
        s.smashDamage = 4;
        s.smashDue = s.tick + 2;
        assertTrue(use.holdsSelection(ctx));
        s.smashDue--;
        assertFalse(use.holdsSelection(ctx));
        s.smashDue++;
        s.mace.velocity = Vec3.ZERO;
        assertFalse(use.holdsSelection(ctx));
    }

    private void glideAcross(Vec3 point, double z, double vz) {
        s.self.pos = new Vec3(-12, .5, z);
        s.self.eye = new Vec3(-12, .9, z);
        s.self.yaw = (float) Ballistics.yawTo(s.self.eye, point);
        s.self.vel = s.mace.velocity = new Vec3(1, 0, vz);
    }

    @Test
    void flightAndLiveChargeUseTheShieldSideAtFirstContact() {
        var ctx = spearContext();
        var use = new KineticUse();
        var charge = new WeaponProfile.Kinetic(8, 10, new WeaponProfile.Condition(175, 0, .23), null, null, 7.6, 0);
        var spear = new WeaponProfile(s.inv.selected, 0, 2, 4.5, .125, 8, 22, 0, 0, true, true, charge);
        s.mace.weapons = java.util.List.of(spear);
        s.inv.hotbarItems[spear.slot()] = "minecraft:netherite_spear";
        s.self.hp = 20;
        s.self.onGround = false;
        s.self.gliding = true;
        foe.pos = Vec3.ZERO;
        foe.eye = new Vec3(0, 1.62, 0);
        foe.dist = 12;
        foe.eating = foe.inReach = false;
        foe.blocking = true;
        var point = new Vec3(0, .9, 0);
        var coast = FlightCourse.COAST;
        use.registerActions(ctx);
        book.seal();
        for (int side : new int[] {1, -1}) {
            glideAcross(point, side * .2, -side * .06);
            var pass = FlightPass.predict(s, foe, null, point, Vec3.ZERO, null, coast);
            assertEquals(8, pass.contact(spear, charge.delay()));
            assertEquals(side > 0, new ReachAttack().approach(ctx, spear, pass) > 0);
            double net = Composition.flightNet(ctx, foe.id, point, Vec3.ZERO, coast);
            assertEquals(side > 0, Double.isFinite(net));
            assertEquals(side > 0, Composition.flightFit(ctx, foe.id, point, Vec3.ZERO, coast) > 0);
            assertEquals(side > 0 ? net : -pass.loss(), Composition.chaseBalance(ctx, foe.pos, coast), 1e-9);
            assertSame(side > 0 ? use : null, Composition.partner(ctx, k -> true));
        }
        glideAcross(point, .2, -.028);
        var late = FlightPass.predict(s, foe, null, point, Vec3.ZERO, null, coast);
        assertEquals(8, late.contact(spear, charge.delay()));
        assertTrue(late.worth(s, 8, late.contact(spear, 9)) > 0);
        assertTrue(Double.isNaN(Composition.flightNet(ctx, foe.id, point, Vec3.ZERO, coast)));
        assertNull(Composition.partner(ctx, k -> true));
        foe.hurtTime = 10;
        var fresh = FlightPass.predict(s, foe, null, point, Vec3.ZERO, null, coast);
        assertEquals(10, fresh.contact(spear, charge.delay()));
        assertEquals(8, fresh.touch(spear, charge.delay()));
        assertEquals(0, use.approach(ctx, spear, fresh));
        assertTrue(new ReachAttack().approach(ctx, spear, fresh) > 0);
        assertTrue(Double.isNaN(Composition.flightNet(ctx, foe.id, point, Vec3.ZERO, coast)));
        foe.blocking = false;
        assertEquals(0, use.approach(ctx, spear, fresh));
        assertNull(Composition.partner(ctx, k -> true));
        var quick = new WeaponProfile.Kinetic(8, 2, charge.damage(), null, null, 7.6, 0);
        var retry = new WeaponProfile(s.inv.selected, 0, 2, 4.5, .125, 8, 22, 0, 0, true, true, quick);
        assertTrue(use.approach(ctx, retry, fresh) > 0);
        var spent = new WeaponProfile.Kinetic(8, 2, new WeaponProfile.Condition(1, 0, .23), null, null, 7.6, 0);
        var shortCharge = new WeaponProfile(s.inv.selected, 0, 2, 4.5, .125, 8, 22, 0, 0, true, true, spent);
        assertEquals(0, use.approach(ctx, shortCharge, fresh));
    }

    @Test
    void immediateContactAndShieldUseTheSameVisiblePosition() {
        var trace = new WeaponTrace();
        s.self.pos = new Vec3(-3, 0, .2);
        s.self.eye = new Vec3(-3, 1.62, .2);
        foe.pos = Vec3.ZERO;
        foe.blocking = true;
        foe.estVel = new Vec3(0, 0, .24);
        var look = new Vec3(1, 0, 0);
        var blade = new WeaponProfile(0, 0, 2, 4.5, .125, 8, 22, 0, 0, true, true, null);
        for (int delay : new int[] { 3, 4 }) {
            foe.viewDelay = delay;
            assertTrue(trace.begin(s, look, foe, null));
            assertTrue(Double.isFinite(trace.contactDistance(blade, 0)));
            assertEquals(delay == 3, trace.guarded(s, foe, 0));
        }
    }

    @Test
    void exposureCanDiscountAnAirPassWithoutForbiddingIt() {
        s.targets.clear();
        s.self.hp = 4;
        s.self.onGround = false;
        s.self.gliding = true;
        s.self.vel = new Vec3(1, 0, 0);
        var point = new Vec3(12, s.self.eye.y(), 0);
        var clear = FlightPass.predict(s, foe, null, point, Vec3.ZERO, null, FlightCourse.COAST);
        double hit = clear.worth(s, 8, 2);
        assertTrue(hit > 0);
        s.smashDue = s.tick + 1;
        s.smashDamage = 4;
        var exposed = FlightPass.predict(s, foe, null, point, Vec3.ZERO, null, FlightCourse.COAST);
        double atRisk = exposed.worth(s, 8, 2);
        assertTrue(0 < atRisk && atRisk < hit);
        assertEquals(atRisk, exposed.net(s, atRisk), 1e-9);
        assertTrue(exposed.fit(s, atRisk) > 0);
        assertEquals(0, exposed.worth(s, 8, exposed.until() + 1));
    }

    @Test
    void sameContactHasOneValueAcrossStyles() {
        var knock = new KnockStyle();
        var crit = new CritStyle();
        var skirmish = new SkirmishStyle();
        knock.registerActions(c);
        crit.registerActions(c);
        skirmish.registerActions(c);
        book.seal();
        double rate = AttackUtility.CRIT_RATE;
        double hit = (1 - rate) * foe.meleeTaken(8, 0) + rate * foe.meleeTaken(12, 0);
        assertEquals(hit, knock.followUp(c, Footing.Scene.NOW), 1e-9);
        assertEquals(hit, crit.followUp(c, Footing.Scene.NOW), 1e-9);
        assertEquals(hit, Composition.after(c, Footing.Scene.NOW), 1e-9);
        s.command = new CommandParams(CommandMode.FOLLOW, null, 0, "skirmish", false, false);
        assertFalse(knock.ready(c));
        assertEquals(hit, skirmish.followUp(c, Footing.Scene.NOW), 1e-9);
        assertEquals(hit, Composition.after(c, Footing.Scene.NOW), 1e-9);
    }

    @Test
    void oneMoreBusyTickCanLoseTheFollowUp() {
        var style = new CritStyle();
        int limit = (int) (AttackUtility.HORIZON - Math.ceil(s.inv.bestMeleeCd));
        var last = new Footing.Scene(TrialGround.EMPTY, null, 0, limit - 1);
        var late = new Footing.Scene(TrialGround.EMPTY, null, 0, limit);
        assertEquals(NeedValue.strike(s, foe) / AttackUtility.HORIZON, style.followUp(c, last), 1e-9);
        assertEquals(0, style.followUp(c, late));
    }

    @Test
    void spearAndKineticContactEachApplyArmorOnce() {
        var charge = new WeaponProfile.Kinetic(3, 10, new WeaponProfile.Condition(10, .5, .5), null, null, 4.5, 1);
        var spear = new WeaponProfile(0, 0, 2, 4.5, 0, 8, 12.5, 0, 0, true, true, charge);
        assertEquals(foe.meleeTaken(spear.damage(), 0), new ReachAttack().followUp(c, spear, Footing.Scene.NOW), 1e-9);
        var use = new KineticUse();
        s.mace.velocity = new Vec3(1, 0, 0);
        double hit = foe.meleeTaken(charge.harm(charge.delay(), 1, 1), 0);
        assertEquals(hit * (1 - charge.delay() / AttackUtility.HORIZON), use.followUp(c, spear, Footing.Scene.NOW), 1e-9);
        s.mace.velocity = Vec3.ZERO;
        assertEquals(0, use.followUp(c, spear, Footing.Scene.NOW));
    }
}
