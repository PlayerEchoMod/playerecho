package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.skill.*;
import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class FollowLiftLodTest {
    final MaceSkillsTest f = new MaceSkillsTest();
    final FollowLift lift = new FollowLift(f.tiers, null);
    final SkillRun run = new SkillRun(lift, null, Band.COMMAND, 0, 0, Situation.IDLE);
    FollowLiftLodTest() {
        f.s.targets.clear(); f.h.override("travel.windLaunch", 0);
        f.s.mace.wearingElytra = false; f.s.mace.elytraHotbar = 2; f.s.mace.chestHotbar = 3;
        f.s.mace.fireworks = 32; f.s.lift.goal = new Vec3(70, 0, 0); f.s.lift.leader = f.s.lift.goal;
        f.s.lift.wanted = true; f.s.lift.route = List.of(new Vec3(12, 6, 0), new Vec3(54, 6, 0), f.s.lift.goal);
    }
    void at(long tick) { f.s.tick = tick; f.out.clear(); lift.tick(run, f.ctx, f.out::add); }
    boolean jump() { return f.out.stream().anyMatch(i -> Boolean.TRUE.equals(i.get(Channel.JUMP))); }
    void equipThenEnterJump() {
        at(0); assertEquals("equip", lift.state());
        f.s.mace.wearingElytra = true; at(1); assertEquals("jump", lift.state()); assertFalse(jump());
    }
    @Test void firstDecisionAfterEquipRequestsTakeoffEvenAfterLodSkipsTheOldWindow() {
        for (int gap : new int[]{1, 4, 8}) {
            var probe = new FollowLiftLodTest(); probe.equipThenEnterJump(); probe.at(1 + gap);
            assertTrue(probe.jump(), "first actual decision must request takeoff for LOD gap " + gap);
            assertEquals("jump", probe.lift.state());
        }
    }
    @Test void actualNativeReleaseTimeAllowsTheNextLodDecisionToOpenWithoutAnotherEmptyCycle() {
        for (int gap : new int[]{1, 4, 8}) {
            var probe = new FollowLiftLodTest(); probe.equipThenEnterJump(); probe.at(1 + gap); assertTrue(probe.jump());
            probe.f.s.self.onGround = false; probe.at(1 + 2L * gap);
            if (gap == 1) {
                assertFalse(probe.jump()); probe.at(1 + 3L * gap); assertTrue(probe.jump());
            } else assertTrue(probe.jump(), "native intervening frames already released JUMP for gap=" + gap);
            assertEquals("jump", probe.lift.state(), "requests alone do not confirm wing opening");
            probe.f.s.self.gliding = true; probe.at(1 + (gap == 1 ? 4L : 3L) * gap);
            assertEquals("route", probe.lift.state());
        }
    }
    @Test void missedNativeTakeoffCanRetryWithoutAnAbsoluteModuloCoincidence() {
        equipThenEnterJump(); at(5); assertTrue(jump());
        at(9); assertTrue(jump()); at(13); assertTrue(jump()); assertEquals("jump", lift.state());
        assertFalse(f.s.self.gliding, "input requests must never manufacture a gliding confirmation");
    }
    @Test void eightTickDecisionsCannotPretendThatALandedJumpOpenedBeforeTheOriginalBudget() {
        equipThenEnterJump(); at(9); assertTrue(jump());
        f.s.self.onGround = false; at(17); assertTrue(jump());
        f.s.self.onGround = true; at(25);
        assertEquals("swapback", lift.state()); assertTrue(lift.active()); assertEquals(0, lift.failures());
        f.s.mace.wearingElytra = false; at(27); assertFalse(lift.active()); assertEquals(1, lift.failures());
        assertFalse(f.s.self.gliding);
    }
}
