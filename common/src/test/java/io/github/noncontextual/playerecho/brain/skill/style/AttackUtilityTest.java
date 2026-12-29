package io.github.noncontextual.playerecho.brain.skill.style;

import io.github.noncontextual.playerecho.brain.CandidateSets;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Need;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.Contact;
import io.github.noncontextual.playerecho.brain.core.Fluid;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.TrialGround;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.core.WeaponProfile;
import io.github.noncontextual.playerecho.brain.core.WebWindow;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import org.junit.jupiter.api.Test;

import java.util.List;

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
        s.inv.heldDamage = s.inv.bestMeleeDmg = 11f;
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

    // THRUST1228
    @Test void attachedRocketChangesTheSecondDisplacementOnlyOnce() {
        var s = scene(5, 0, false);
        s.target().onGround = s.self.gliding = true;
        s.self.onGround = false;
        s.mace.groundY = -8;
        s.self.eye = new Vec3(0, .4, 0);
        s.self.yaw = -90;
        s.self.pitch = -10;
        s.self.vel = new Vec3(1.32289, .14865, 0);
        s.self.projectileMotion = s.mace.velocity = new Vec3(.97162, .00216, 0);
        var trace = new WeaponTrace();
        var arrow = WeaponTrace.Projectile.ARROW;
        double now = trace.impact(s, 0, arrow), next = trace.impact(s, 1, arrow), later = trace.impact(s, 2, arrow);
        assertTrue(Double.isFinite(now + next + later));
        s.self.fireworkBoostLeft = 1;
        assertEquals(now, trace.impact(s, 0, arrow));
        assertEquals(next, trace.impact(s, 1, arrow));
        assertTrue(trace.impact(s, 2, arrow) < later);

        var look = Ballistics.direction(s.self.yaw, s.self.pitch);
        assertTrue(trace.begin(s, look, s.target(), null));
        assertEquals(WeaponProfile.forward(s.mace.velocity, look), trace.forward());
        assertTrue(trace.advance(0));
        assertEquals(WeaponProfile.forward(new Vec3(1.30148, .15311, 0), look), trace.forward(), 1e-4);
        assertTrue(trace.advance(1));
        double boosted = trace.forward();
        assertEquals(WeaponProfile.forward(new Vec3(1.46373, .23067, 0), look), boosted, 1e-4);
        assertTrue(trace.advance(2));
        assertTrue(trace.forward() < boosted);
    }

    @Test
    void exposureFollowsEachVisibleBody() {
        var s = scene(3, 0, true);
        var t = s.target();
        var source = new Vec3(3, 0, 0);
        var skin = new Contact(0, 0, 0, 0, 0, 0, -1, 0, false);
        var near = new Vec3(2.5, 0, 0.5);
        s.host.friends.add(new Contact.Body(near, new Vec3(-0.2, 0, 0), skin));
        assertTrue(FluidTrial.tryAt(s, t, Fluid.LAVA, source, 1, 0.1, 4).gain() > 0);
        s.host.friends.add(new Contact.Body(near, new Vec3(0.2, 0, 0), skin));
        assertTrue(FluidTrial.tryAt(s, t, Fluid.LAVA, source, 1, 0.1, 4).gain() < 0);
        s.host.friends.clear();
        s.host.friends.add(new Contact.Body(near, Vec3.ZERO, new Contact(35, 0, 0, 0, 0, 0, -1, 0, false)));
        assertTrue(FluidTrial.tryAt(s, t, Fluid.WATER, source, 1, 0.1, 4).gain() > 0);
    }

    @Test
    void meleeDecisivelyBeatsUnloadedCrossbowAtCloseRange() {
        Snapshot s = scene(4.0, 0.0, false);
        var actions = new io.github.noncontextual.playerecho.brain.skill.ActionBook();
        var ctx = new SkillContext(s, null, null, null, null, 0, null, actions);
        new KnockStyle().registerActions(ctx);
        actions.seal();
        var web = new Footing.Scene(TrialGround.EMPTY.web(5, 0, 0, 4), null, 0, 4);
        assertTrue(Composition.after(ctx, Footing.Scene.NOW) > Composition.after(ctx, web));
        s.target().estVel = new Vec3(0.3, 0, 0);
        assertTrue(Composition.after(ctx, web) > Composition.after(ctx, Footing.Scene.NOW));
        s.target().estVel = Vec3.ZERO;
        double melee = AttackUtility.ground(s), xbow = AttackUtility.crossbow(s).worth(s, 1, 0);
        assertTrue(melee > xbow, "melee=" + melee + " xbow=" + xbow);
    }

    @Test
    void rangedDecisivelyBeatsMeleeAtLongRange() {
        Snapshot s = scene(16.0, 0.0, false);
        s.target().estVel = new Vec3(0.2, 0, 0);
        double melee = AttackUtility.ground(s), bow = AttackUtility.bow(s, 21, 21, 1).worth(s, 1, 0), xbow = AttackUtility.crossbow(s).worth(s, 1, 0);
        assertTrue(bow > melee && xbow > melee, "bow=" + bow + " xbow=" + xbow + " melee=" + melee);
    }

    @Test
    void targetVelocityShiftsMeleePayoffSmoothly() {
        Snapshot still = scene(9.0, 0.0, false);
        Snapshot rushing = scene(9.0, 0.25, false);
        Snapshot fleeing = scene(9.0, -0.25, false);
        double dStill = AttackUtility.ground(still);
        double dRush = AttackUtility.ground(rushing);
        double dFlee = AttackUtility.ground(fleeing);
        assertTrue(dRush > dStill && dStill > dFlee, "rush=" + dRush + " still=" + dStill + " flee=" + dFlee);
        fleeing.target().estVel = new Vec3(0.3, 0, 0);
        assertEquals(0.0, AttackUtility.ground(fleeing), 1e-9, "追不上");
    }

    @Test
    void slowOnlyChangesMovementDuringContactAndBusyHandsCanMissTheWindow() {
        var s = scene(12, -0.3, false);
        var t = s.target();
        t.onGround = true;
        var scene = new Footing.Scene(TrialGround.EMPTY, null, 0, 0, 2, 6, 0.1);
        assertEquals(12.3, Footing.forecast(s.self.pos, t, 1, scene).feet().x(), 1e-6);
        assertEquals(13.6, Footing.forecast(s.self.pos, t, 8, scene).feet().x(), 1e-6);
        assertEquals(14.4, Footing.forecast(s.self.pos, t, 8, Footing.Scene.NOW).feet().x(), 1e-6);
        var shot = AttackUtility.bow(s, 12, 21, 1);
        assertTrue(shot.follow(s, scene) > 0);
        assertEquals(0, shot.follow(s, new Footing.Scene(TrialGround.EMPTY, null, 0, 27)), 1e-9);
    }

    @Test
    void chargingDoesNotCountAsReadyToFire() {
        Snapshot s = scene(6.0, 0.0, false);
        s.host.shooterTicks = 20;
        double empty = AttackUtility.crossbow(s).volley(s);
        s.self.usingItem = true;
        s.self.activeItem = ItemIds.CROSSBOW;
        assertEquals(empty, AttackUtility.crossbow(s).volley(s), 1e-9);
        s.host.shooterTicks = 5;
        double charging = AttackUtility.crossbow(s).volley(s);
        s.host.shooterTicks = 0;
        assertTrue(empty < charging && charging < AttackUtility.crossbow(s).volley(s));
    }

    @Test
    void loadedCrossbowOutscoresUnloaded() {
        Snapshot unloaded = scene(6.0, 0.0, false);
        Snapshot loaded = scene(6.0, 0.0, false);
        loaded.host.shooterTicks = 0;
        unloaded.host.shooterTicks = 20;
        unloaded.inv.slots.put(ItemIds.LOADED_CART_CROSSBOW, 1);
        assertTrue(AttackUtility.crossbow(loaded).worth(loaded, 1, 0) > AttackUtility.crossbow(unloaded).worth(unloaded, 1, 0));

    }

    /** 他在 6–9 格来回走、剑一下一下蓄着：上弦的那把不会一直被近战打断、每次从头再来 */
    @Test
    void aCrossbowBeingChargedIsNotStartedOverAndOver() {
        for (double middle : new double[]{4, 6, 7.5, 9, 14}) {
            var bow = new CrossbowStyle();
            var sword = new KnockStyle();
            Snapshot s = scene(middle, 0, false);
            var c = new SkillContext(s, null, null, null, null, 0, null);
            var sets = new CandidateSets(List.of(new CandidateSets.Entry(bow, null, () -> true, () -> 0, () -> bow.holdsSelection(c), () -> bow.value(c)),
                    new CandidateSets.Entry(sword, null, () -> true, () -> 0, () -> sword.holdsSelection(c), () -> sword.value(c))));
            var rng = CandidateSets.stream(3);
            io.github.noncontextual.playerecho.brain.skill.Skill running = null;
            int left = 20, begun = 0, loaded = 0, flips = 0;
            for (int i = 0; i < 600; i++) {
                s.tick = i;
                double d = middle + 1.5 * Math.sin(i / 9.0);
                var e = s.target();
                e.dist = d;
                e.reachDist = d - .3;
                e.pos = new Vec3(d, 0, 0);
                e.eye = new Vec3(d, 1.62, 0);
                e.inReach = d < 3;
                e.estVel = new Vec3(1.5 / 9 * Math.cos(i / 9.0), 0, 0);
                s.self.usingItem = left > 0 && left < 20;
                s.self.activeItem = s.self.usingItem ? ItemIds.CROSSBOW : null;
                s.self.attackProgress = running == bow ? 1 : Math.min(1f, (i % 13) / 12.5f);
                s.host.shooterTicks = left;
                var next = sets.choose(Need.FIGHT, s, null, rng, running);
                if (running != null && next != running) flips++;
                running = next;
                if (left == 0) left = 20;
                else if (running != bow) left = 20;
                else {
                    if (left-- == 20) begun++;
                    if (left == 0) loaded++;
                }
            }
            assertTrue(begun <= loaded + 2, "around " + middle + ": begun " + begun + ", loaded " + loaded);
            assertTrue(flips <= 600 / 20, "around " + middle + ": " + flips);
        }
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
        assertFalse(knock.ready(c) || crit.ready(c), "mace carrier delegates ground melee to EngageSlot");

        HabitView habits = new HabitView() {
            public double num(String path, double fallback) { return fallback; }
            public String str(String path, String fallback) { return fallback; }
        };
        var ctx = new SkillContext(s, null, null, habits, null, c.rng);
        var play = new HeightPlay(() -> true);
        s.mace.mace = 2;
        s.mace.column = true;
        s.self.hp = 20;
        assertNull(play.search(ctx, 0).first());
        var action = play.search(ctx, 1).first();
        assertEquals(ItemIds.BLOCK, action.item());
        s.mace.wind = 4;
        s.mace.winds = 8;
        assertEquals(ItemIds.BLOCK, play.search(ctx, 1).first().item());
        s.inv.packSlots.put(ItemIds.BLOCK, 12);
        s.inv.mainKinds[12] = "BLOCKS";
        s.inv.mainCounts[12] = 1;
        assertFalse(new HeightPlay(() -> false).ready(ctx));
        assertEquals(ItemIds.BLOCK, play.moveItem(ctx));
        s.mace.headroom = 1;
        assertNull(play.search(ctx, 2).first());
        var next = new Vec3(1.5, 0, 0.5);
        s.mace.adjacent = new io.github.noncontextual.playerecho.brain.core.MaceView.Stance(next, 30, 0);
        assertTrue(play.search(ctx, 2).first() instanceof HeightPlay.Shift);
        s.mace.headroom = 30;
        assertEquals(ItemIds.BLOCK, play.search(ctx, 2).first().item());
        s.mace.pillarWait = 60;
        assertTrue(play.search(ctx, 2).first() instanceof HeightPlay.Shift);
        s.mace.adjacent = null;
        s.mace.pillarWait = 0;
        s.self.pos = new Vec3(0, 1, 0);
        s.self.eye = new Vec3(0, 2.62, 0);
        assertEquals(new HeightPlay.Depart(true), play.search(ctx, 0).first());
        var foe = s.target();
        foe.onGround = true;
        foe.pushEdge = 0.5;
        foe.pushDrop = 4;
        foe.estVel = new Vec3(0.25, 0, 0);
        assertEquals(0, Footing.after(s.self.pos, foe, 2).y());
        assertEquals(-4, Footing.after(s.self.pos, foe, 16).y());
        foe.estVel = new Vec3(0.25, 0, 0.25);
        assertEquals(0, Footing.after(s.self.pos, foe, 16).y());
        foe.pushEdge = Double.POSITIVE_INFINITY;
        foe.pushWall = 0.5;
        foe.estVel = new Vec3(0.6, 0.35, 0);
        foe.lastFloor = 0;
        foe.hurtTime = 8;
        foe.onGround = false;
        Vec3 stop = Footing.after(s.self.pos, foe, 16);
        assertEquals(foe.pos.x() + 0.5, stop.x(), 1e-6);
        assertEquals(0, stop.y());
        assertTrue(Footing.after(s.self.pos, foe, 2).y() > 0);
        foe.pushWall = Double.POSITIVE_INFINITY;
        double drift = Footing.after(s.self.pos, foe, 16).x() - foe.pos.x();
        assertTrue(drift > 0.5 && drift < 0.6 * 16);
        foe.lastFloor = Double.NaN;
        foe.hurtTime = 0;
        foe.onGround = true;
        foe.webFeet = true;
        foe.pos = new Vec3(3.5, 0, 0.5);
        foe.mainHandClass = "sword";
        assertTrue(Footing.forecast(s.self.pos, foe, 7, Footing.Scene.NOW).handsBusy());
        assertFalse(Footing.forecast(s.self.pos, foe, 8, Footing.Scene.NOW).trapped());
        foe.webElapsed = 5;
        assertEquals(3, WebWindow.observed(foe).ticks());
        foe.webHead = true;
        assertEquals(11, WebWindow.observed(foe).ticks());
        assertFalse(Footing.forecast(s.self.pos, foe, 1, Footing.Scene.NOW).exposed());
        foe.webHead = false;
        foe.webElapsed = 0;
        foe.blocking = true;
        assertEquals(WebWindow.Route.WALK, WebWindow.observed(foe).route());
        assertFalse(Footing.forecast(s.self.pos, foe, 5, Footing.Scene.NOW).handsBusy());
        foe.blocking = false;
        foe.mainHandClass = null;
        assertEquals(32, WebWindow.observed(foe).ticks());
        assertTrue(Footing.after(s.self.pos, foe, 33).x() > foe.pos.x());
        foe.webTiming = new WebWindow.Timing(15, 5, 3, 6, 32);
        foe.webOff = WebWindow.Tool.WATER;
        assertEquals(WebWindow.Route.WATER, WebWindow.observed(foe).route());
        assertEquals(15, WebWindow.observed(foe).ticks());
        foe.webHead = true;
        assertEquals(20, WebWindow.observed(foe).ticks());
        foe.webHead = false;
        foe.webMain = WebWindow.Tool.PEARL;
        assertEquals(WebWindow.Route.PEARL, WebWindow.observed(foe).route());
        foe.webOff = foe.webMain = WebWindow.Tool.NONE;
        foe.webMain = WebWindow.Tool.FRUIT;
        foe.eating = true;
        foe.webElapsed = 22;
        assertEquals(10, WebWindow.observed(foe).ticks());
        foe.eating = false;
        foe.webMain = WebWindow.Tool.SHEARS;
        foe.webElapsed = 6;
        var late = new Footing.Scene(TrialGround.EMPTY.web(3, 1, 0, 4), null, 0, 4);
        assertFalse(Footing.forecast(s.self.pos, foe, 5, late).trapped());
        foe.webElapsed = 0;
        foe.webMain = WebWindow.Tool.NONE;
        foe.webFeet = false;
        foe.estVel = Vec3.ZERO;
        s.self.pos = new Vec3(0, 8, 0);
        s.self.eye = new Vec3(0, 9.62, 0);
        s.self.hp = 1;
        assertNull(play.search(ctx, 2).first());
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

    /** 三叉戟飞得和箭一样偏：远了打不准；只有一把又回不来就只算这一发；缓降箭的好处不算给它 */
    @Test
    void aThrownTridentMissesLikeAnArrowAndLeavesTheHandOnce() {
        double inf = Double.POSITIVE_INFINITY;
        Snapshot near = scene(8, 0, false), far = scene(20, 0, false);
        double once = AttackUtility.trident(14, inf, 1).worth(near, 1, 0);
        assertTrue(once > AttackUtility.trident(14, inf, 1).worth(far, 1, 0));
        assertTrue(AttackUtility.trident(14, 14, 1).worth(near, 1, 0) > once);
        assertEquals(0, AttackUtility.trident(14, inf, 0).worth(near, 1, 0));
        var diver = new Snapshot.ThreatView();
        diver.visible = diver.mayMace = true;
        diver.pos = new Vec3(8, 8, 0);
        near.threats.add(diver);
        near.inv.slots.put(ItemIds.SLOWFALL_ARROW, 9);
        assertEquals(once, AttackUtility.trident(14, inf, 1).worth(near, 1, 0), 1e-9);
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
