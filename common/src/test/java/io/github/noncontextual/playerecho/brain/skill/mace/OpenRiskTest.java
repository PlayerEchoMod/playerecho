package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.control.route.Primitives;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** BILI1207 B1″：起跳宏开场打断风险 r 只看快照事实；窗口按家族取实测暴露时长；刚挨的那一下按自己的 hurtTime 重算对手冷却 */
class OpenRiskTest {
    static Snapshot snap(double dist, float cooldown, int swingAgo, Vec3 vel) {
        Snapshot s = Tier3WindTest.snap();
        s.targets.clear();
        Snapshot.EnemyView e = Tier3WindTest.enemy(1, new Vec3(dist, 64, 0));
        e.reachDist = dist - 0.3;
        e.estCooldown = cooldown;
        e.swingAgo = swingAgo;
        e.estVel = vel;
        e.mainHandClass = "sword";
        s.targets.add(e);
        return s;
    }

    @Test
    void readyInReachIsHighRisk() {
        assertEquals(1, OpenRisk.risk(snap(2.5, 1f, 40, Vec3.ZERO), Primitives.WIND_LIFT_EXPOSE, 0), 1e-9);
    }

    @Test
    void outOfReachAndStillIsNoRisk() {
        assertEquals(0, OpenRisk.risk(snap(8, 1f, 40, Vec3.ZERO), Primitives.PEARL_LIFT_EXPOSE, 0), 1e-9);
    }

    @Test
    void pearlWindowSeesAnApproachTheWindWindowDoesNot() {
        // 6 格外以 0.2 格 / tick 走近：缺口 2.7 格约 13.5 tick 进触及，在风弹锤窗口外、pearlWind 窗口内
        Snapshot s = snap(6, 1f, 40, new Vec3(-0.2, 0, 0));
        assertEquals(0, OpenRisk.risk(s, Primitives.WIND_LIFT_EXPOSE, 0), 1e-9);
        assertEquals(1, OpenRisk.risk(s, Primitives.PEARL_LIFT_EXPOSE, 0), 1e-9);
    }

    @Test
    void justSwungInViewIsLowRiskForWind() {
        assertEquals(0, OpenRisk.risk(snap(2.5, 0f, 0, Vec3.ZERO), Primitives.WIND_LIFT_EXPOSE, 0), 1e-9);
    }

    @Test
    void hitThatTheDelayedViewHasNotShownResetsCooldown() {
        // 视图里对手 40 tick 没挥手（冷却满），但我这一 tick 刚挨打（hurtTime 9 = 1 tick 前）：剑 12.5 tick 冷却还剩约 11.5 tick，超出风弹锤窗口
        Snapshot s = snap(2.5, 1f, 40, Vec3.ZERO);
        s.self.hurtTime = 9;
        assertEquals(0, OpenRisk.risk(s, Primitives.WIND_LIFT_EXPOSE, 0), 1e-9);
        assertEquals(1, OpenRisk.risk(s, Primitives.PEARL_LIFT_EXPOSE, 0), 1e-9);
        // 不在触及里就不是它打的，不改它的冷却
        Snapshot far = snap(8, 1f, 40, Vec3.ZERO);
        far.self.hurtTime = 9;
        assertEquals(0, OpenRisk.risk(far, Primitives.WIND_LIFT_EXPOSE, 0), 1e-9);
    }

    @Test
    void ownRunUpClosesTheGap() {
        Snapshot s = snap(4.5, 1f, 40, Vec3.ZERO);
        assertEquals(0, OpenRisk.risk(s, Primitives.WIND_LIFT_EXPOSE, 0), 1e-9);
        assertTrue(OpenRisk.risk(s, Primitives.WIND_LIFT_EXPOSE, 0.8 / Primitives.SPRINT) > 0.9);
    }

    @Test
    void flankingCloseEnemyRaisesRiskEvenWhenPrimaryTargetIsFar() {
        Snapshot s = snap(20, 1f, 40, Vec3.ZERO);
        assertEquals(0, OpenRisk.risk(s, 20, 0), 1e-9);
        Snapshot.EnemyView flanker = Tier3WindTest.enemy(2, new Vec3(0, 64, 5));
        flanker.reachDist = 4.7;
        flanker.estCooldown = 1f;
        flanker.swingAgo = 40;
        flanker.estVel = new Vec3(0, 0, -0.25);
        flanker.mainHandClass = "sword";
        s.targets.add(flanker);
        assertEquals(1, OpenRisk.risk(s, 20, 0), 1e-9);
    }

    @Test
    void multipleApproachingEnemiesCompoundRisk() {
        Snapshot single = snap(6.2, 1f, 40, new Vec3(-0.2, 0, 0));
        single.targets.get(0).swingInterval = 12f;
        single.targets.get(0).swingSpread = 6f;
        double r1 = OpenRisk.risk(single, 15, 0);
        assertTrue(r1 > 0.1 && r1 < 0.9, "single enemy should have partial risk: " + r1);

        Snapshot.EnemyView second = Tier3WindTest.enemy(2, new Vec3(-6.2, 64, 0));
        second.reachDist = 5.9;
        second.estCooldown = 1f;
        second.swingAgo = 40;
        second.estVel = new Vec3(0.2, 0, 0);
        second.mainHandClass = "sword";
        second.swingInterval = 12f;
        second.swingSpread = 6f;
        single.targets.add(second);
        double r2 = OpenRisk.risk(single, 15, 0);
        assertEquals(1 - (1 - r1) * (1 - r1), r2, 1e-9);
        assertTrue(r2 > r1);
    }
}
