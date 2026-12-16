package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.skill.*;
import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class FollowRevocationTest {
    final MaceSkillsTest f = new MaceSkillsTest();
    int released, finished;
    final FollowLift lift = new FollowLift(f.tiers, new FollowLift.Listener() {
        public void released(Snapshot s) { released++; }
        public void finished(FollowLift.Method m, boolean ok, long ticks, Snapshot s) { finished++; }
    });
    final SkillRun run = new SkillRun(lift, null, Band.COMMAND, 0, 0, Situation.IDLE);
    FollowRevocationTest() {
        f.s.targets.clear(); f.h.override("travel.windLaunch", 0);
        f.s.mace.wearingElytra = true; f.s.mace.fireworks = 32; f.s.mace.chestHotbar = 2;
        f.s.lift.wanted = true; f.s.lift.goal = new Vec3(70, 0, 0); f.s.lift.leader = f.s.lift.goal;
        f.s.lift.route = List.of(new Vec3(12, 6, 0), new Vec3(54, 6, 0), f.s.lift.goal);
    }
    void tick() { f.out.clear(); lift.tick(run, f.ctx, f.out::add); f.s.tick++; }
    void flying() {
        tick(); f.s.self.onGround = false; f.s.self.gliding = true;
        f.s.self.pos = new Vec3(10, 12, 0); f.s.self.eye = new Vec3(10, 13.62, 0); tick();
        assertEquals("route", lift.state());
    }
    void noOldPropulsion() {
        assertFalse(f.out.stream().anyMatch(i -> i.get(Channel.MOUSE_R) == Button.CLICK));
        assertTrue(f.out.stream().anyMatch(i -> i.has(Channel.MOVE_PLANAR)));
        Aim aim = (Aim) f.out.stream().filter(i -> i.has(Channel.LOOK)).findFirst().orElseThrow().get(Channel.LOOK);
        assertTrue(aim.at().x() < f.s.self.eye.x(), "landing guidance must face the safe point behind the old route");
    }
    @Test void changingTaskStopsRocketsAndKeepsControlUntilStableGround() {
        flying(); f.s.lift.safety = new Vec3(-10, 0, 0); lift.revoke();
        for (int i = 0; i < 5; i++) { tick(); noOldPropulsion(); assertTrue(lift.active()); }
        assertFalse(lift.routing()); assertEquals(0, finished); assertEquals(0, released);
        f.s.self.onGround = true; f.s.self.gliding = false; f.s.self.pos = f.s.lift.goal;
        tick(); f.s.mace.wearingElytra = false; tick(); assertTrue(lift.active()); tick();
        assertFalse(lift.active()); assertEquals(1, released); assertEquals(0, finished); assertEquals(0, lift.failures());
    }
    @Test void revokingAnAlreadyTimedOutFlightReplacesItsOldLandingPoint() {
        flying(); f.s.tick += 301; tick(); assertEquals("swapback", lift.state());
        f.s.lift.safety = new Vec3(-10, 0, 0); lift.revoke(); tick(); noOldPropulsion();
        assertEquals(0, finished); assertEquals(0, lift.failures());
    }
    @Test void missingChestDoesNotCreateAnUncontrolledAirborneFrame() {
        flying(); f.s.mace.chestHotbar = -1; f.s.lift.safety = new Vec3(-10, 0, 0); lift.revoke();
        tick(); noOldPropulsion(); assertTrue(lift.active());
        f.s.tick += 201; tick(); noOldPropulsion();
        assertTrue(lift.active()); assertEquals(0, released); assertEquals(0, finished);
        f.s.self.onGround = true; f.s.self.gliding = false;
        tick(); tick(); tick();
        assertFalse(lift.active()); assertEquals(1, released); assertEquals(0, finished);
    }
    @Test void revokingAnIdlePilotDoesNotPoisonTheNextTask() {
        lift.revoke(); assertFalse(lift.revoked()); tick(); assertTrue(lift.active()); assertFalse(lift.revoked());
    }

    @Test void ordinaryCleanupKeepsOwnerWithEachMissingEquipmentStateUntilActualLanding() {
        flying(); f.s.tick += 301; tick(); assertEquals("swapback", lift.state());
        f.s.mace.chestHotbar = -1; f.s.tick += 201; tick();
        assertTrue(lift.active()); assertEquals(0, finished);
        assertTrue(f.out.stream().anyMatch(i -> i.has(Channel.LOOK)));
        assertTrue(f.out.stream().anyMatch(i -> i.has(Channel.MOVE_PLANAR)));
        f.s.mace.wearingElytra = false; f.s.self.gliding = false; tick();
        assertTrue(lift.active(), "losing the wing in the air does not prove landing");
        assertTrue(f.out.stream().anyMatch(i -> i.has(Channel.LOOK)));
        f.s.self.onGround = true; tick(); tick(); tick();
        assertFalse(lift.active()); assertEquals(1, finished); assertEquals(0, released);
    }
    @Test void exhaustedEquipmentBudgetNeverStartsNewChestClicksButStillConfirmsGround() {
        flying(); f.s.lift.safety = new Vec3(-10, 0, 0); lift.revoke(); tick();
        f.s.tick += 201; tick(); assertTrue(lift.active());
        f.s.self.onGround = true; f.s.self.gliding = false;
        for (int i = 0; i < 3; i++) {
            tick(); assertFalse(f.out.stream().anyMatch(x -> x.get(Channel.MOUSE_R) == Button.CLICK));
        }
        assertFalse(lift.active()); assertEquals(1, released); assertEquals(0, finished);
    }
    @Test void briefWaterContactCannotReleaseAnAirborneOwner() {
        flying(); f.s.lift.safety = new Vec3(-10, 0, 0); lift.revoke(); tick();
        f.s.mace.chestHotbar = -1; f.s.self.inWater = true; tick(); assertTrue(lift.active());
        f.s.self.inWater = false; tick(); assertTrue(lift.active());
        f.s.self.inWater = true; tick(); tick(); tick();
        assertFalse(lift.active()); assertEquals(1, released); assertEquals(0, finished);
    }
}
