package io.github.noncontextual.playerecho.brain.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** P3a #2：自己人一列按需填——读才填、每次快照最多填一次、reset 丢掉没用上的填法；直接写的 allies（测试）照旧可读 */
class MaceViewLazyAlliesTest {
    @Test
    void fillsOnFirstReadOnlyAndResetDropsIt() {
        MaceView m = new MaceView();
        int[] runs = {0};
        m.alliesLater(() -> {
            runs[0]++;
            m.allies.add(new Vec3(1, 2, 3));
        });
        assertEquals(0, runs[0]);
        assertEquals(1, m.allies().size());
        assertEquals(1, m.allies().size());
        assertEquals(1, runs[0]);

        m.reset();
        m.alliesLater(() -> runs[0]++);
        m.reset();
        assertTrue(m.allies().isEmpty());
        assertEquals(1, runs[0]);

        m.allies.add(new Vec3(4, 5, 6));
        assertEquals(1, m.allies().size());
    }
}
