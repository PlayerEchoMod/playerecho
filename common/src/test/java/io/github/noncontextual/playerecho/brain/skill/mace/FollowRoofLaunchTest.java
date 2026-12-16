package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.skill.*;
import org.junit.jupiter.api.Test;
import java.util.ArrayList;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class FollowRoofLaunchTest {
    final MaceSkillsTest f = new MaceSkillsTest();
    final List<Boolean> finishes = new ArrayList<>();
    int released;
    final FollowLift lift = new FollowLift(f.tiers, new FollowLift.Listener() {
        public void finished(FollowLift.Method m, boolean ok, long ticks, Snapshot s) { finishes.add(ok); }
        public void released(Snapshot s) { released++; }
    });
    final SkillRun run = new SkillRun(lift, null, Band.COMMAND, 0, 0, Situation.IDLE);

    FollowRoofLaunchTest() {
        f.s.targets.clear(); f.h.override("travel.windLaunch", 0);
        f.s.self.pos = new Vec3(.5, 0, .5); f.s.self.eye = new Vec3(.5, 1.62, .5);
        f.s.self.yaw = -90; f.s.self.pitch = -30;
        f.s.mace.wearingElytra = true; f.s.mace.fireworks = f.s.mace.rocketStock = 32;
        f.s.mace.chestHotbar = -1;
        f.s.lift.wanted = true; f.s.lift.goal = new Vec3(3.5, 12, .5);
        f.s.lift.leader = f.s.lift.goal;
    }

    void tick(long at) { f.s.tick = at; f.out.clear(); lift.tick(run, f.ctx, f.out::add); }

    @Test void coveredHighGoalFailsOneGroundAttemptWithoutBackwardWalkOrRocketSpam() {
        f.s.lift.clear = false;
        var task = new Object(); f.s.lift.taskKey = task;
        Vec3 originalGoal = f.s.lift.goal, originalPosition = f.s.self.pos;
        // No armor is pending, so the existing native-ground settle path may finish this attempt.
        for (long at = 0; at <= 12; at++) {
            tick(at);
            assertNotEquals("walkout", lift.state(), "a blocked launch must return to ordinary navigation");
            for (Intent intent : f.out) {
                if (intent.get(Channel.MOVE_PLANAR) instanceof Move move)
                    assertEquals(Move.NONE, move, "roof failure cannot emit the old raw backward W");
                assertNotEquals(Boolean.TRUE, intent.get(Channel.JUMP), "do not jump into the roof");
                assertNotEquals(Button.CLICK, intent.get(Channel.MOUSE_R), "no rocket or equip transaction is needed");
            }
        }
        assertEquals(List.of(false), finishes, "one failure is reported after existing supported cleanup");
        assertFalse(lift.active()); assertEquals(1, lift.failures()); assertEquals(0, released);
        assertSame(task, f.s.lift.taskKey); assertSame(originalGoal, f.s.lift.goal);
        assertEquals(originalPosition, f.s.self.pos, "the controller only emits inputs");
    }

    @Test void losingRoofClearanceAfterRealAirEntryKeepsOwnerThroughOriginalTimeoutAndCleanup() {
        f.s.lift.clear = true;
        f.s.lift.goal = new Vec3(70.5, 0, .5); f.s.lift.leader = f.s.lift.goal;
        f.s.lift.route = List.of(new Vec3(12.5, 6, .5), new Vec3(54.5, 6, .5), f.s.lift.goal);
        tick(0); assertEquals("jump", lift.state());
        f.s.self.onGround = false; f.s.self.gliding = true;
        f.s.self.pos = new Vec3(.5, 2, .5); f.s.self.eye = new Vec3(.5, 3.62, .5);
        f.s.self.vel = new Vec3(.5, -.1, 0);
        tick(1); assertEquals("route", lift.state());
        f.s.self.fireworkBoostLeft = 20;
        f.s.mace.rocketStock = 31;
        f.s.lift.clear = false;
        tick(2);
        assertTrue(lift.active()); assertTrue(finishes.isEmpty()); assertEquals(0, released);
        assertNotEquals("walkout", lift.state(), "airborne control cannot become ground walkout");
        f.s.self.fireworkBoostLeft = 0;
        // Neither the clearance update nor later cleanup may renew the original300tick flight limit.
        tick(FollowLift.LIMIT + 1L); assertEquals("swapback", lift.state());
        tick(FollowLift.LIMIT + 250L);
        assertTrue(lift.active(), "no ground contact: the actual body still needs its owner");
        assertTrue(finishes.isEmpty()); assertEquals(0, released); assertEquals(0, lift.failures());
        for (Channel channel : List.of(Channel.LOOK, Channel.MOVE_PLANAR))
            assertTrue(f.out.stream().anyMatch(i -> i.owner() == run && i.has(channel)), "keep owned " + channel);
        assertFalse(f.out.stream().anyMatch(i -> i.get(Channel.MOUSE_R) == Button.CLICK), "air cleanup is unpowered");
    }
}
