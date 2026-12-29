package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.skill.*;
import io.github.noncontextual.playerecho.brain.skill.escape.PearlPlan;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class TravelPearlTest {
    final PearlLanding goal = new PearlLanding(1, "overworld", new Vec3(0.5, 0, 16.5), 0.8, 0.5);
    final Snapshot s = new Snapshot();
    final SkillContext c = new SkillContext(s, null, null, TravelPearlHpTest.NONE, Purpose.APPROACH, Rng.seeded(9));
    final SkillRun owner = new SkillRun(null, Purpose.APPROACH, Band.MAIN, 0, 0, null);
    final List<Intent> intents = new ArrayList<>();
    final PearlPlan.Terrain floor = new PearlPlan.Terrain() {
        public PearlPlan.Hit raycast(Vec3 a, Vec3 b) {
            if (a.y() <= 0 || b.y() > 0) return null;
            Vec3 impact = a.add(b.sub(a).scale(a.y() / (a.y() - b.y())));
            return new PearlPlan.Hit(impact, new Vec3(0, 1, 0));
        }

        public boolean standable(Vec3 p) { return p.y() >= 0 && p.y() < 1; }
    };
    final TravelPearl travel = new TravelPearl(null, floor);

    TravelPearlTest() {
        s.self.pos = new Vec3(0.5, 0, 0.5);
        s.self.eye = s.self.pos.add(new Vec3(0, 1.62, 0));
        s.self.onGround = true;
        s.self.hp = 20;
        s.inv.slots.put(ItemIds.PEARL, 3);
        s.inv.counts.put(ItemIds.PEARL, 2);
    }

    void aimAndClick() {
        assertEquals(PearlLanding.Method.DIRECT, travel.begin(c, goal, PearlLanding.Method.DIRECT));
        var aim = TravelPearl.solve(s.self.eye, s.self.vel, true, goal, List.of(), floor);
        assertNotNull(aim);
        s.self.yaw = (float) aim.yaw();
        s.self.pitch = (float) aim.pitch();
        assertEquals(Status.RUNNING, travel.tick(owner, c, intents::add, goal));
        assertEquals(1, clicks());
    }

    long clicks() { return intents.stream().filter(i -> i.get(Channel.MOUSE_R) == Button.CLICK).count(); }

    @Test void onlyOneClickAndActualTeleportToDestinationCompletes() {
        aimAndClick();
        s.tick++;
        s.inv.counts.put(ItemIds.PEARL, 1);
        s.self.pos = goal.feet();
        assertEquals(Status.RUNNING, travel.tick(owner, c, intents::add, goal));
        s.tick++;
        s.self.pearlTeleports++;
        assertEquals(Status.SUCCESS, travel.tick(owner, c, intents::add, goal));
        assertEquals(1, clicks());
    }

    @Test void recoveryYieldsOnlyWhileTheActualPearlIsStillAheadOfImpact() {
        aimAndClick();
        s.tick++;
        s.lift.crossing = goal;
        s.descend.landTicks = 40;
        assertFalse(travel.pearlBeatsFall(s));
        s.self.ownPearls = 1;
        assertTrue(travel.pearlBeatsFall(s));
        s.descend.landTicks = 1;
        assertFalse(travel.pearlBeatsFall(s));
        s.descend.landTicks = 40;
        s.tick += 40;
        assertFalse(travel.pearlBeatsFall(s));
    }

    @Test void nativeImpactReturnsThePreviousPositionSeparatelyFromTheHit() {
        var impact = PearlPlan.travelImpact(s.self.eye, Vec3.ZERO, true, 0, 45, List.of(), floor);
        assertNotNull(impact);
        assertEquals(2, impact.ticks());
        double initial = Ballistics.PEARL_SPEED / Math.sqrt(2);
        assertEquals(.5 + initial * Ballistics.PEARL_DRAG, impact.teleport().z(), 1e-8);
        assertEquals(s.self.eye.y() - Ballistics.PEARL_EYE_DROP
                + (-initial - Ballistics.PEARL_GRAVITY) * Ballistics.PEARL_DRAG, impact.teleport().y(), 1e-8);
        assertTrue(impact.support().z() > impact.teleport().z());
    }

    @Test void nativeTeleportAboveLegalSupportWaitsForActualGroundContact() {
        aimAndClick();
        s.tick++;
        s.self.pearlTeleports++;
        s.inv.counts.put(ItemIds.PEARL, 1);
        s.self.pos = goal.feet().add(new Vec3(0, .85, 0));
        s.self.onGround = true; // previous player's HEAD was still on the near bank
        assertEquals(Status.RUNNING, travel.tick(owner, c, intents::add, goal));
        s.tick++;
        s.self.onGround = false;
        assertEquals(Status.RUNNING, travel.tick(owner, c, intents::add, goal));
        s.tick++;
        s.self.pos = goal.feet();
        s.self.onGround = true;
        assertEquals(Status.SUCCESS, travel.tick(owner, c, intents::add, goal));
        assertEquals(1, clicks());
    }

    @Test void teleportWithUpwardMomentumWaitsForTheNewFall() {
        aimAndClick();
        s.tick++;
        s.inv.counts.put(ItemIds.PEARL, 1);
        assertEquals(Status.RUNNING, travel.tick(owner, c, intents::add, goal));
        s.tick += 14;
        s.self.pearlTeleports++;
        s.self.pos = goal.feet().add(new Vec3(0, .31, 0));
        s.self.vel = new Vec3(0, .85, 0);
        s.self.onGround = false;
        assertEquals(Status.RUNNING, travel.tick(owner, c, intents::add, goal));

        double height = .31, vy = .85;
        do {
            s.tick++;
            height += vy;
            vy = Ballistics.nextFallVy(vy);
            s.self.pos = goal.feet().add(new Vec3(0, Math.max(0, height), 0));
            s.self.vel = new Vec3(0, vy, 0);
            s.self.onGround = height <= 0;
            assertEquals(s.self.onGround ? Status.SUCCESS : Status.RUNNING, travel.tick(owner, c, intents::add, goal));
        } while (height > 0);
        assertEquals(1, clicks());
    }

    @Test void actualTeleportOnWrongBankFails() {
        aimAndClick();
        s.tick++;
        s.inv.counts.put(ItemIds.PEARL, 1);
        s.self.pearlTeleports++;
        assertEquals(Status.FAILURE, travel.tick(owner, c, intents::add, goal));
        assertEquals(1, clicks());
    }

    @Test void samePointAfterCommandChangeCancelsBeforeUse() {
        assertEquals(PearlLanding.Method.DIRECT, travel.begin(c, goal, PearlLanding.Method.DIRECT));
        var next = new PearlLanding(2, goal.dimension(), goal.feet(), goal.radius(), goal.heightTolerance());
        assertEquals(Status.FAILURE, travel.tick(owner, c, intents::add, next));
        assertEquals(0, clicks());
    }

    @Test void certifiedBankAcceptsOnlyCompleteFootprintsOnItsOwnLevel() {
        var bank = new PearlLanding(2, "overworld", new Vec3(.5,0,.5), .8,.6,
                java.util.Set.of(new PearlLanding.Cell(0,0),new PearlLanding.Cell(1,0),new PearlLanding.Cell(2,0)));
        assertTrue(bank.coversFootprint(new Vec3(2.1,0,.5)));
        assertTrue(bank.coversFootprint(new Vec3(2.1,0,.5),.1));
        assertFalse(bank.coversFootprint(new Vec3(2.6,0,.5),.2), "spread extends beyond the bank");
        assertFalse(bank.contains(new Vec3(2.1,0,.5)), "aim remains at the centre");
        assertFalse(bank.coversFootprint(new Vec3(2.8,0,.5)), "body overlaps missing support");
        assertFalse(bank.coversFootprint(new Vec3(1.5,1,.5)), "different floor");
        assertFalse(bank.coversFootprint(new Vec3(-8.5,0,.5)), "old bank");
    }

    @Test void actualAirVelocityChangesImpact() {
        Vec3 eye = s.self.eye.add(new Vec3(0, 4, 0));
        Vec3 lateral = new Vec3(0.35, 0.2, 0);
        var aim = TravelPearl.solve(eye, lateral, false, goal, List.of(), floor);
        assertNotNull(aim);
        assertTrue(TravelPearl.reaches(eye, lateral, false, aim.yaw(), aim.pitch(), goal, List.of(), floor));
        assertFalse(TravelPearl.reaches(eye, Vec3.ZERO, false, aim.yaw(), aim.pitch(), goal, List.of(), floor));
    }

    @Test void sameWallDeniesGroundShotAndAllowsRaisedOrigin() {
        PearlPlan.Terrain wall = new PearlPlan.Terrain() {
            public PearlPlan.Hit raycast(Vec3 a, Vec3 b) {
                if (a.z() < 8 && b.z() >= 8) {
                    Vec3 hit = a.add(b.sub(a).scale((8 - a.z()) / (b.z() - a.z())));
                    if (hit.y() < 3) return new PearlPlan.Hit(hit, new Vec3(0, 0, -1));
                }
                if (a.y() < 18 && b.y() >= 18) {
                    Vec3 hit = a.add(b.sub(a).scale((18 - a.y()) / (b.y() - a.y())));
                    return new PearlPlan.Hit(hit, new Vec3(0, -1, 0));
                }
                return floor.raycast(a, b);
            }
            public boolean standable(Vec3 p) { return floor.standable(p); }
        };
        assertNull(TravelPearl.solve(s.self.eye, Vec3.ZERO, true, goal, List.of(), wall));
        assertNotNull(TravelPearl.solve(s.self.eye.add(new Vec3(0, 6, 0)), Vec3.ZERO, false, goal, List.of(), wall));
    }
    /** W3-7/9：珍珠在途不交移动、只在最低档看落点，inFlight 到传送后落地为止 */
    @Test void inFlightHoldsNoChannelsAndOnlyLooksAtTheLanding() {
        aimAndClick();
        assertTrue(travel.inFlight());
        intents.clear();
        s.tick++;
        s.inv.counts.put(ItemIds.PEARL, 1);
        assertEquals(Status.RUNNING, travel.tick(owner, c, intents::add, goal));
        assertTrue(travel.inFlight());
        assertEquals(1, intents.size());
        Intent look = intents.getFirst();
        assertEquals(Band.BASELINE, look.band());
        assertTrue(look.has(Channel.LOOK) && !look.has(Channel.MOVE_PLANAR) && !look.has(Channel.JUMP) && !look.has(Channel.MOUSE_R));
        assertEquals(goal.feet(), ((Aim) look.get(Channel.LOOK)).at());
        s.tick++;
        s.self.pos = goal.feet();
        s.self.pearlTeleports++;
        assertEquals(Status.SUCCESS, travel.tick(owner, c, intents::add, goal));
        assertFalse(travel.inFlight());
    }

    @Test void airborneDirectUsesVerticalMomentumAndWindStillNeedsGround() {
        s.self.onGround = false;
        s.self.pos = new Vec3(0.5, 4, 0.5);
        s.self.eye = s.self.pos.add(new Vec3(0, 1.62, 0));
        s.self.projectileMotion = new Vec3(0.35, 0.2, 0);
        s.lift.crossing = goal;
        s.lift.retryAllowed = s.lift.crossingAdmission = true;
        var lift = new FollowLift(null, null).crossing(travel);
        s.self.itemCooldowns.put(ItemIds.PEARL, 1);
        assertFalse(io.github.noncontextual.playerecho.move.TravelIntent.canDecide(s));
        s.self.itemCooldowns.clear();
        assertTrue(io.github.noncontextual.playerecho.move.TravelIntent.canDecide(s));
        s.mace.probed = true;
        s.mace.wind = 4;
        s.mace.headroom = 30;
        assertTrue(WindLift.stocked(s));
        s.lift.crossingVariant = PearlLanding.Method.WIND_THEN_PEARL;
        assertFalse(lift.feasible(c));
        assertNull(travel.begin(c, goal, s.lift.crossingVariant));
        s.lift.crossingVariant = PearlLanding.Method.DIRECT;
        assertTrue(lift.feasible(c));
        var expected = TravelPearl.solve(s.self.eye, s.self.projectileMotion, false, goal, List.of(), floor);
        assertNotNull(expected);
        assertFalse(TravelPearl.reaches(s.self.eye, s.self.projectileMotion, true, expected.yaw(), expected.pitch(), goal, List.of(), floor));
        assertEquals(PearlLanding.Method.DIRECT, travel.begin(c, goal, s.lift.crossingVariant));
        s.self.yaw = (float) expected.yaw();
        s.self.pitch = (float) expected.pitch();
        assertEquals(Status.RUNNING, travel.tick(owner, c, intents::add, goal));
        assertEquals(1, clicks());
        var unsafe = new TravelPearl(null, floor, (p, margin) -> false);
        assertNull(unsafe.begin(c, goal, PearlLanding.Method.DIRECT));
    }
}
