package io.github.noncontextual.playerecho.brain.skill.style;

import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** 统一进攻效用函数（docs/design/unified_attack_utility_1209.md）单测 */
class AttackUtilityTest {
    private static Snapshot scene(double dist, double velTowardsMe, boolean inReach) {
        Snapshot s = new Snapshot();
        s.self.pos = Vec3.ZERO;
        s.self.eye = new Vec3(0, 1.62, 0);
        s.self.onGround = true;
        s.self.attackProgress = 1f;
        s.self.attackPerTick = 12.5f;
        s.inv.bestMeleeDmg = 11f;
        s.inv.bestMeleeCd = 12.5f;
        s.inv.bowPowerDmg = 19f;
        Snapshot.EnemyView e = new Snapshot.EnemyView();
        e.id = 1;
        e.visible = true;
        e.dist = dist;
        e.reachDist = Math.max(0, dist - 0.3);
        e.inReach = inReach;
        e.pos = new Vec3(dist, 0, 0);
        e.eye = new Vec3(dist, 1.62, 0);
        e.estVel = new Vec3(-velTowardsMe, 0, 0);
        s.targets.add(e);
        return s;
    }

    @Test
    void meleeDecisivelyBeatsUnloadedCrossbowAtCloseRange() {
        Snapshot s = scene(4.0, 0.0, false);
        double melee = AttackUtility.meleeFactor(s, 0.25, 1.0);
        double xbow = AttackUtility.crossbowFactor(s);
        assertTrue(melee > xbow * 5.0, "melee=" + melee + " xbow=" + xbow);
    }

    @Test
    void rangedDecisivelyBeatsMeleeAtLongRange() {
        Snapshot s = scene(16.0, 0.0, false);
        double melee = AttackUtility.meleeFactor(s, 0.25, 1.0);
        double bow = AttackUtility.bowFactor(s, 21, 21, 1.0);
        double xbow = AttackUtility.crossbowFactor(s);
        assertEquals(AttackUtility.FLOOR, melee, 1e-9);
        assertTrue(bow > melee * 50.0, "bow=" + bow + " melee=" + melee);
        assertTrue(xbow > melee * 50.0, "xbow=" + xbow + " melee=" + melee);
    }

    @Test
    void targetVelocityShiftsMeleePayoffSmoothly() {
        Snapshot still = scene(9.0, 0.0, false);
        Snapshot rushing = scene(9.0, 0.25, false);
        Snapshot fleeing = scene(9.0, -0.25, false);
        double dStill = AttackUtility.meleeDamage(still, 0.25);
        double dRush = AttackUtility.meleeDamage(rushing, 0.25);
        double dFlee = AttackUtility.meleeDamage(fleeing, 0.25);
        assertTrue(dRush > dStill && dStill > dFlee, "rush=" + dRush + " still=" + dStill + " flee=" + dFlee);
        assertEquals(0.0, dFlee, 1e-9);
    }

    @Test
    void chargingDoesNotCountAsReadyToFire() {
        Snapshot s = scene(6.0, 0.0, false);
        s.host.shooterTicks = 20;
        double empty = AttackUtility.crossbowDamage(s);
        s.self.usingItem = true;
        s.self.activeItem = ItemIds.CROSSBOW;
        assertEquals(empty, AttackUtility.crossbowDamage(s), 1e-9);
        s.host.shooterTicks = 5;
        double charging = AttackUtility.crossbowDamage(s);
        s.host.shooterTicks = 0;
        assertTrue(empty < charging && charging < AttackUtility.crossbowDamage(s));
    }

    @Test
    void loadedCrossbowOutscoresUnloadedAndTntCartOutscoresCrossbowUpClose() {
        Snapshot unloaded = scene(6.0, 0.0, false);
        Snapshot loaded = scene(6.0, 0.0, false);
        loaded.host.shooterTicks = 0;
        unloaded.host.shooterTicks = 20;
        unloaded.inv.slots.put(ItemIds.LOADED_CART_CROSSBOW, 1);
        assertTrue(AttackUtility.crossbowFactor(loaded) > AttackUtility.crossbowFactor(unloaded));

        Snapshot withCart = scene(6.0, 0.0, false);
        withCart.inv.slots.put(ItemIds.RAIL, 2);
        withCart.inv.slots.put(ItemIds.TNT_CART, 3);
        withCart.inv.slots.put(ItemIds.FLAME_BOW, 4);
        withCart.inv.arrows = 16;
        double xbowWithCart = AttackUtility.crossbowFactor(withCart);
        double cart = AttackUtility.tntCartFactor(withCart, 0.8, 9);
        assertTrue(cart > xbowWithCart * 2.0, "cart=" + cart + " xbow=" + xbowWithCart);
    }

    @Test
    void tntCartDecaysWithWalkInTimeInsteadOfCuttingAtSetupRange() {
        double in = AttackUtility.tntCartDamage(scene(8.0, 0, false), 0.8, 9);
        double near = AttackUtility.tntCartDamage(scene(12.0, 0, false), 0.8, 9);
        double mid = AttackUtility.tntCartDamage(scene(16.0, 0, false), 0.8, 9);
        assertTrue(in > near && near > mid && mid > 0, "in=" + in + " near=" + near + " mid=" + mid);
        assertEquals(0.0, AttackUtility.tntCartDamage(scene(30.0, 0, false), 0.8, 9), 1e-9);
    }

    @Test
    void closeMeleeHoldReleasesAtRange() {
        assertTrue(MeleeFamily.holdCloseMelee(scene(2.5, 0, true)));
        assertTrue(MeleeFamily.holdCloseMelee(scene(5.5, 0, false)));
        assertFalse(MeleeFamily.holdCloseMelee(scene(8.5, 0, false)));
    }

    @Test void waterAndRainPreventBothCartSetupAndDetonation() {
        Snapshot s = detonateScene(30, true);
        s.inv.slots.put(ItemIds.RAIL, 2);
        s.inv.slots.put(ItemIds.TNT_CART, 3);
        assertTrue(s.canSetCart());
        assertNotNull(AttackUtility.detonation(s));
        s.self.inWater = true;
        assertFalse(s.canSetCart());
        assertNull(AttackUtility.detonation(s));
        s.self.inWater = false;
        s.self.rain = true;
        assertFalse(s.canSetCart());
        assertNull(AttackUtility.detonation(s));
        s.self.rain = false;
        s.target().wet = true;
        assertFalse(s.canSetCart());
        assertNull(AttackUtility.detonation(s));
        s.target().visible = false;
        assertTrue(s.canIgnite(), "unseen wetness cannot influence the decision");
    }

    @Test
    void meleeFamilyYieldsToEngageSlotWhenCarryingMaceGear() {
        Snapshot s = scene(4.0, 0, false);
        var c = new io.github.noncontextual.playerecho.brain.skill.SkillContext(s, null, null, null, null, io.github.noncontextual.playerecho.brain.core.Rng.seeded(1));
        KnockStyle knock = new KnockStyle();
        CritStyle crit = new CritStyle();
        assertTrue(knock.ready(c) && crit.ready(c));
        s.mace.carries = true;
        assertFalse(knock.ready(c) || crit.ready(c), "mace carrier delegates melee+air to EngageSlot");
    }

    // ---- tnt_friendly_avoid_1210 §4.2：射爆场上停着的 TNT 矿车 ----

    /** 我在原点、火焰弓 + 箭；敌人在 x = 30；矿车在 (cartX, 0, 0)；allies = 自己人的脚 */
    private static Snapshot detonateScene(double cartX, boolean flame, Vec3... allies) {
        Snapshot s = scene(30.0, 0.0, false);
        s.inv.arrows = 32;
        if (flame) s.inv.slots.put(ItemIds.FLAME_BOW, 1);
        s.blast.dormant.add(new Snapshot.BlastView.Dormant(77, new Vec3(cartX, 0, 0)));
        for (Vec3 a : allies) s.mace.allies.add(a);
        return s;
    }

    @Test
    void cartNextToTheEnemyIsWorthShooting() {
        var d = AttackUtility.detonation(detonateScene(31, true));
        assertNotNull(d);
        assertEquals(77, d.id());
        assertTrue(d.damage() > 10, "damage " + d.damage());
    }

    @Test
    void cartWithNoEnemyNearIsNotAnOption() {
        assertNull(AttackUtility.detonation(detonateScene(-25, true)), "no enemy in the blast: not an attack option");
    }

    @Test
    void noFlameBowCannotDetonate() {
        assertNull(AttackUtility.detonation(detonateScene(31, false)), "plain arrows break a resting cart without exploding it");
    }

    /** CARTUNIFY1212：射爆估值不扣队友（pvp_riptide_mace_cart.md）；会不会炸死队友只由 TntCart.Port.safe 判 */
    @Test
    void detonationValueIgnoresFriendsNearTheCart() {
        var alone = AttackUtility.detonation(detonateScene(31, true));
        assertNotNull(alone);
        for (int f = 1; f <= 3; f++) {
            Vec3[] allies = new Vec3[f];
            for (int i = 0; i < f; i++) allies[i] = new Vec3(31.5, 0, i);
            var d = AttackUtility.detonation(detonateScene(31, true, allies));
            assertNotNull(d, f + " friends");
            assertEquals(alone.damage(), d.damage(), 1e-9, f + " friends");
        }
    }
}
