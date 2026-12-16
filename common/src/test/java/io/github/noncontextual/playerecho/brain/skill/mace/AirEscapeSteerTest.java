package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.skill.*;
import io.github.noncontextual.playerecho.brain.skill.escape.*;
import java.util.function.BiPredicate;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** R5-7：空中走廊被挡时 AirEscape 在技能内重选方向 / 爬升，不再直接 FAILED；候选全挡才失败 */
class AirEscapeSteerTest {
    final MaceSkillsTest f = new MaceSkillsTest();
    final SkillRun owner = new SkillRun(new DirectFlightEscape(f.tiers, (a, b) -> true).flightClear((a, b) -> true), Purpose.ESCAPE, Band.ESCAPE, 0, 0, Situation.ESCAPE);
    final boolean[] wall = {false};
    AirEscapeSteerTest() {
        f.s.targets.clear(); f.s.mace.elytraHotbar = 2; f.s.mace.firework = 3; f.s.mace.rocketStock = f.s.mace.fireworks = 32;
        f.s.mace.chestHotbar = 5; f.s.mace.groundY = 0; f.s.mace.headroom = 40;
        // 朝 −z（yaw 180）以 1 格 / tick 滑翔；没有看得见的敌人时逃离方向 = 当前朝向
        f.s.self.onGround = false; f.s.self.gliding = true; f.s.mace.wearingElytra = true;
        f.s.self.pos = new Vec3(0, 12, 0); f.s.self.eye = new Vec3(0, 13.62, 0); f.s.self.yaw = 180; f.s.self.pitch = -10; f.s.self.vel = new Vec3(0, 0, -1);
        f.s.situation = Situation.ESCAPE; f.s.need = Need.AVOID; f.s.needTags |= 1L << SituationTags.index("pressed"); f.s.hpLow = true;
        // The existing fixed-order steering remains the lower-tier implementation.
        f.h.override("tier.glide", 2);
        f.h.override("airEscape.glide", 1); f.h.override("airEat.glide", 1);
    }
    /** 开始时走廊通（可行性照旧），开始后 wall[0] 打开时 blocked 生效 */
    AirEscape begin(BiPredicate<Vec3, Vec3> blocked) {
        var flight = AirEscape.flight((a, b) -> true).flightClear((a, b) -> !wall[0] || !blocked.test(a, b));
        assertTrue(flight.beginFlight(f.ctx)); wall[0] = true; return flight;
    }
    AirEscape.Out tick(AirEscape flight, long now) { f.s.tick = now; f.out.clear(); return flight.tick(owner, f.ctx, f.out::add); }
    /** 这一 tick 的看向（yaw, pitch） */
    double[] look() {
        Aim aim = f.out.stream().filter(i -> i.has(Channel.LOOK)).map(i -> (Aim) i.get(Channel.LOOK)).reduce((a, b) -> b).orElseThrow();
        Vec3 d = aim.at().sub(f.s.self.eye);
        return new double[]{Ballistics.yawTo(d.x(), d.z()), Ballistics.pitchTo(d.x(), d.y(), d.z())};
    }
    static double yawDiff(double a, double b) { return ((a - b) % 360 + 540) % 360 - 180; }
    boolean rocket() { return f.out.stream().anyMatch(i -> i.get(Channel.MOUSE_R) == Button.CLICK && new HotbarSlot(3).equals(i.get(Channel.HOTBAR))); }

    @Test void aWallAheadTurnsToTheNearestClearHeadingInsteadOfFailing() {
        // 前方约 5 格一整面墙（不限高）：直飞、±30° 带着惯性都撞上，偏 60° 平飞是第一条通的（墙在 −4.85…−5.04 之间结果都一样，取中间）
        var flight = begin((a, b) -> b.z() < -4.95);
        assertEquals(AirEscape.Out.RUNNING, tick(flight, 1), "a blocked corridor is re-planned inside the skill");
        double[] l = look();
        assertEquals(0, yawDiff(l[0], 240), 1e-6, "turns 60° off the blocked heading: " + l[0]);
        assertEquals(-10, l[1], 1e-6, "level cruise pitch when turning is enough");
        assertFalse(rocket(), "no rocket before the body has turned to the new heading");
    }

    @Test void aLowWallAheadClimbsOverItKeepingTheEscapeHeading() {
        // 前方 4 格外、高到 12.5 的矮墙：同方向抬头 60° 爬得过去，先爬升不转向（墙高 12.4…12.6 结果都一样，取中间）
        f.s.self.vel = new Vec3(0, 0, -1.2);
        var flight = begin((a, b) -> b.z() < -4 && b.y() < 12.5);
        assertEquals(AirEscape.Out.RUNNING, tick(flight, 1));
        double[] l = look();
        assertEquals(0, yawDiff(l[0], 180), 1e-6, "keeps the escape heading");
        assertEquals(-60, l[1], 1e-6, "climbs over the wall");
        wall[0] = false;
        assertEquals(AirEscape.Out.RUNNING, tick(flight, 2));
        assertEquals(-10, look()[1], 1e-6, "level corridor clear again: the climb is dropped");
    }

    @Test void everyCandidateBlockedStillFails() {
        var flight = begin((a, b) -> true);
        assertEquals(AirEscape.Out.FAILED, tick(flight, 1));
        assertFalse(rocket());
    }
}
