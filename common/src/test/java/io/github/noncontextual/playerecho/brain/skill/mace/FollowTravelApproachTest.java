package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.skill.*;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class FollowTravelApproachTest {
    final MaceSkillsTest f = new MaceSkillsTest();
    final FollowLift lift = new FollowLift(f.tiers, null);
    final SkillRun run = new SkillRun(lift, null, Band.COMMAND, 0, 0, Situation.IDLE);

    FollowTravelApproachTest() {
        f.s.targets.clear(); f.h.override("travel.windLaunch", 0);
        f.s.self.eye = new Vec3(0, 1.62, 0); f.s.self.yaw = -90; f.s.self.pitch = -30;
        f.s.mace.wearingElytra = true; f.s.mace.fireworks = f.s.mace.rocketStock = 32;
        f.s.lift.goal = new Vec3(70, 0, 0); f.s.lift.leader = f.s.lift.goal; f.s.lift.wanted = true;
        f.s.lift.route = List.of(new Vec3(12, 6, 0), new Vec3(54, 6, 0), f.s.lift.goal);
        f.s.lift.flightTurnTicks = angle -> 4;
    }

    void tick() { f.out.clear(); lift.tick(run, f.ctx, f.out::add); f.s.tick++; }
    boolean uses() { return f.out.stream().anyMatch(i -> i.get(Channel.MOUSE_R) == Button.CLICK); }
    double pitch() {
        var aim = (Aim) f.out.stream().filter(i -> i.has(Channel.LOOK)).reduce((a,b) -> b).orElseThrow().get(Channel.LOOK);
        var d = aim.at().sub(f.s.self.eye);
        return Ballistics.pitchTo(d.x(), d.y(), d.z());
    }
    void enterFlight() {
        tick(); assertEquals("jump", lift.state());
        f.s.self.onGround = false; f.s.self.gliding = true; tick();
        assertTrue(uses(), "the existing aligned launch remains available");
    }
    void at(double x, double y, double vx, double vy) {
        f.s.self.pos = new Vec3(x,y,0); f.s.self.eye = new Vec3(x,y+.4,0); f.s.self.vel = new Vec3(vx,vy,0);
    }

    @Test void risingNearGoalWithLiveRocketDoesNotEnterThePlatformVerticalPullUp() {
        enterFlight(); f.s.self.fireworkBoostLeft = 1;
        at(60, 6, 1.5, .8); tick();
        assertEquals("descend", lift.state());
        double actualPitch = pitch();
        System.out.println("approach pitch roundtrip=" + actualPitch);
        assertTrue(actualPitch >= -25 - 1e-6 && actualPitch <= 70 + 1e-6, "ordinary approach must not request -65/-89 degrees: " + actualPitch);
        assertFalse(uses()); assertTrue(lift.active());
        assertTrue(f.out.stream().anyMatch(i -> i.has(Channel.MOVE_PLANAR)));
    }

    @Test void lowApproachDoesNotFireAgainAndThenConvertTheBoostIntoAVerticalClimb() {
        enterFlight(); f.s.self.fireworkBoostLeft = 1; at(60, 6, 1.5, .8); tick();
        f.s.self.fireworkBoostLeft = 0; f.s.tick += 10;
        at(64, .6, .6, -.12); tick();
        assertEquals("descend", lift.state()); assertFalse(uses()); assertTrue(lift.active());
        f.s.tick += FollowLift.LIMIT + 1; tick();
        assertEquals("swapback", lift.state()); assertTrue(lift.active()); assertFalse(uses());
    }

    @Test void unsettledLaunchRemainsSerializedDuringApproachAndActualGroundCleanup() {
        enterFlight(); at(65, 2, 1, .1); tick(); assertFalse(uses());
        f.s.self.onGround = true; f.s.self.gliding = false; f.s.self.pos = f.s.lift.goal;
        f.s.mace.chestHotbar = 2; tick();
        assertTrue(lift.active()); assertFalse(uses(), "unconfirmed launch must not be replaced with chest USE");
    }

    @Test void closePlatformLiftStillUsesItsOriginalVerticalRiseController() {
        f.s.lift.route = List.of(); f.s.lift.goal = new Vec3(0,6,0);
        tick(); f.s.self.onGround = false; f.s.self.gliding = true;
        at(0, 10, 0, .8); tick();
        assertEquals("descend", lift.state());
        assertEquals(-89, pitch(), .001, "navigation route guidance must not alter the separate high-platform method");
    }
}
