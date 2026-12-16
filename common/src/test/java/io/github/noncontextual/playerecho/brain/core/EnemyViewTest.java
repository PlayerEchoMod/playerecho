package io.github.noncontextual.playerecho.brain.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * AC-B1-22（b1fix）：瞄准点外推到兵的客户端画出来的位置（t − CLIENT_LAG），不是服务端的 t + leadTicks。
 * 准星按画出来的碰撞箱判（§3.7.2），0.4.0 对横移的对手瞄在它前面约 (CLIENT_LAG + leadTicks) tick 的位移。
 */
class EnemyViewTest {
    @Test
    void aimPointExtrapolatesToDrawnPosition() {
        Snapshot.EnemyView e = new Snapshot.EnemyView();
        e.pos = new Vec3(0, 0, 2.5);
        e.eye = new Vec3(0, 1.62, 2.5);
        e.estVel = new Vec3(0.2, 0, 0);
        e.viewDelay = 5;
        Vec3 p = e.nearestPoint(new Vec3(0, 1.62, 0), 1.5);
        // 中心外推 0.2 × (5 − 3 + 1.5) = 0.7 格；离眼睛最近、往里收 0.1 的点 x = 0.7 − 0.2 = 0.5（0.4.0：中心 1.3，点 1.1）
        assertEquals(0.5, p.x(), 1e-9);
        assertEquals(2.3, p.z(), 1e-9);
    }

    @Test
    void shortDelayNeverExtrapolatesBackwards() {
        Snapshot.EnemyView e = new Snapshot.EnemyView();
        e.pos = new Vec3(0, 0, 2.5);
        e.eye = new Vec3(0, 1.62, 2.5);
        e.estVel = new Vec3(0.2, 0, 0);
        e.viewDelay = 0;
        assertEquals(0.0, e.nearestPoint(new Vec3(0, 1.62, 0), 1.5).x(), 1e-9, "没有延迟视图时不往回外推");
    }
}
