package io.github.noncontextual.playerecho.brain.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

class ItemValueTotemTest {
    /** SA1210 遗留：背 34 个图腾的兵腾格时丢的是一组蛛网（Wraith 带 64 张，丢 16 张一格），不是一个图腾（图腾曲线有底） */
    @Test
    void oneTotemOutweighsAStackOfWebsAtAnyStock() {
        for (int have : new int[]{2, 10, 34, 64})
            assertTrue(ItemValue.dropLoss("totem", have, 1) > ItemValue.dropLoss("cobweb", 64, 16), "have " + have);
    }
}
