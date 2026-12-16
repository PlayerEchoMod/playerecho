package io.github.noncontextual.playerecho.brain.skill.escape;

import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** PT1210：贴身 0.6 格的人挡在出手方向上，珍珠第一 tick 就撞上他（bm_v10_pearl 壕沟里 6 / 7 颗白扔都是这样）；同一个人站在背后不挡 */
class PearlPointBlankTest {
    private static Snapshot.EnemyView body(Vec3 feet) {
        Snapshot.EnemyView v = new Snapshot.EnemyView();
        v.pos = feet;
        v.eye = feet.add(new Vec3(0, Ballistics.EYE, 0));
        return v;
    }

    @Test
    void aBodyAtPointBlankInFrontStopsThePearl() {
        Vec3 feet = new Vec3(0, -63, 0), eye = feet.add(new Vec3(0, Ballistics.EYE, 0));
        double yaw = -90, pitch = -25;
        Vec3 dir = Ballistics.direction(yaw, pitch);
        Vec3 flat = new Vec3(dir.x(), 0, dir.z()).scale(1 / Math.hypot(dir.x(), dir.z()));
        var front = PearlPlan.land(eye, Vec3.ZERO, true, yaw, pitch, -63, List.of(body(feet.add(flat.scale(0.6)))), null);
        assertNotNull(front);
        assertTrue(front.entity(), "pearl hits the body standing 0.6 in front");
        var behind = PearlPlan.land(eye, Vec3.ZERO, true, yaw, pitch, -63, List.of(body(feet.add(flat.scale(-0.6)))), null);
        assertNotNull(behind);
        assertFalse(behind.entity(), "a body behind does not block");
        assertTrue(behind.support().sub(feet).length() > 10, "and the pearl flies on");
    }

    /** bm_v11_pt：2.4 格外站着的人头顶低于弧线，起跳后撞上；冲刺的人快照里还在身后，出手时已到面前 */
    @Test
    void aNearbyJumperOrSprinterCountsWhereHeCanBeByRelease() {
        Vec3 feet = new Vec3(0, -63, 0), eye = feet.add(new Vec3(0, Ballistics.EYE, 0));
        double yaw = -90, pitch = -32;
        Vec3 dir = Ballistics.direction(yaw, pitch);
        Vec3 flat = new Vec3(dir.x(), 0, dir.z()).scale(1 / Math.hypot(dir.x(), dir.z()));
        assertTrue(PearlPlan.land(eye, Vec3.ZERO, true, yaw, pitch, -63, List.of(body(feet.add(flat.scale(2.4)))), null).entity(), "standing 2.4 ahead may jump into the arc");
        assertFalse(PearlPlan.land(eye, Vec3.ZERO, true, yaw, pitch, -63, List.of(body(feet.add(flat.scale(12)))), null).entity(), "far bodies keep the plain box");
        Snapshot.EnemyView sprinter = body(feet.add(flat.scale(-1)));
        sprinter.estVel = flat.scale(0.28);
        assertTrue(PearlPlan.land(eye, Vec3.ZERO, true, yaw, pitch, -63, List.of(sprinter), null).entity(), "sprinting in from behind");
    }

    /** bm_v13_ptdiag：抬头瞄远处时贴身的人不在视野名单里，贴身名单（不论敌友、看不看得见）进弹道碰撞 */
    @Test
    void touchingBodiesJoinTheCollisionList() {
        Snapshot s = new Snapshot();
        s.self.pos = new Vec3(0, -63, 0);
        s.mace.touching.add(new Vec3(0.4, -63, 0));
        assertEquals(1, PearlPlan.bodies(s).size());
        assertEquals(0.4, PearlPlan.bodies(s).get(0).pos.x(), 1e-9);
    }
}
