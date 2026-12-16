package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

/** neon_review_1207 B5：AirSmash 的盒距收成 boxDistSq 一处，与收口前各调用处手写的公式逐位相同 */
class AirSmashBoxDistTest {
    /** 收口前 reachAtHeight / reachAt / lastChance 里手写的那一份（boxDist 开方前同式） */
    private static double before(Vec3 eye, Vec3 at, Snapshot.EnemyView e) {
        double dx = Math.max(0, Math.abs(eye.x() - at.x()) - 0.3), dz = Math.max(0, Math.abs(eye.z() - at.z()) - 0.3);
        double top = at.y() + Math.max(0.5, e.eye.y() - e.pos.y()) / 0.9;
        double dy = eye.y() < at.y() ? at.y() - eye.y() : Math.max(0, eye.y() - top);
        return dx * dx + dy * dy + dz * dz;
    }

    @Test
    void boxDistSqIsBitIdenticalToTheInlinedFormula() {
        Random r = new Random(1207);
        var e = new Snapshot.EnemyView();
        for (int i = 0; i < 200_000; i++) {
            e.pos = new Vec3(r.nextDouble() * 20 - 10, r.nextDouble() * 20 - 10, r.nextDouble() * 20 - 10);
            // 眼高覆盖 < 0.5（取 0.5 下限）到常规的 1.62
            e.eye = e.pos.add(new Vec3(0, r.nextDouble() * 2, 0));
            Vec3 at = i % 3 == 0 ? e.pos : e.pos.add(new Vec3(r.nextGaussian(), r.nextGaussian(), r.nextGaussian()));
            Vec3 eye = at.add(new Vec3(r.nextGaussian() * 3, r.nextGaussian() * 3, r.nextGaussian() * 3));
            assertEquals(Double.doubleToRawLongBits(before(eye, at, e)), Double.doubleToRawLongBits(AirSmash.boxDistSq(eye, at, e)));
        }
    }

    @Test
    void edgesOfTheThreeBlockReach() {
        var e = new Snapshot.EnemyView();
        e.pos = Vec3.ZERO;
        e.eye = new Vec3(0, 1.62, 0);
        // 水平正好 3 格（盒边 0.3 外 3）：平方 = 9，≤ 9 判够得着、> 9 判不到
        Vec3 eye = new Vec3(3.3, 1.0, 0);
        assertEquals(9.0, AirSmash.boxDistSq(eye, Vec3.ZERO, e));
        assertEquals(before(eye, Vec3.ZERO, e), AirSmash.boxDistSq(eye, Vec3.ZERO, e));
        // 在脚下、在头顶以上、在箱内
        for (Vec3 p : new Vec3[]{new Vec3(0, -2, 0), new Vec3(0, 5, 0), new Vec3(0.1, 1, 0.1)})
            assertEquals(Double.doubleToRawLongBits(before(p, Vec3.ZERO, e)), Double.doubleToRawLongBits(AirSmash.boxDistSq(p, Vec3.ZERO, e)));
        assertEquals(0.0, AirSmash.boxDistSq(new Vec3(0.1, 1, 0.1), Vec3.ZERO, e));
    }
}
