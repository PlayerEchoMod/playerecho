package io.github.noncontextual.playerecho.brain.mech;

import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** AC-STUCK-2 ③：推出方块的方向与原版 ClientPlayerEntity.pushOutOfBlocks 一致（离角点最近、那一侧不碰撞；顺序 WEST, EAST, NORTH, SOUTH） */
class PushOutTest {
    private static ClientPush.Collide solid(long... cols) {
        Set<Long> s = new java.util.HashSet<>();
        for (long c : cols) s.add(c);
        return (x, z) -> s.contains(key(x, z));
    }

    private static long key(int x, int z) {
        return ((long) x << 32) ^ (z & 0xffffffffL);
    }

    @Test
    void ac_stuck_2_pushout_matchesVanilla() {
        // 角点 (0.79, 0.5) 在碰撞的 (0, 0) 列里，四邻都空：离东边 0.21 最近 → EAST
        assertEquals(1, ClientPush.direction(0.79, 0.5, solid(key(0, 0))));
        // 东边也碰撞：剩下 WEST 0.79、NORTH 0.5、SOUTH 0.5 → 先出现的 NORTH
        assertEquals(2, ClientPush.direction(0.79, 0.5, solid(key(0, 0), key(1, 0))));
        // 角点所在列不碰撞：不推
        assertEquals(-1, ClientPush.direction(0.79, 0.5, solid(key(1, 0))));
        // 四面都碰撞：没有方向
        assertEquals(-1, ClientPush.direction(0.5, 0.5, solid(key(0, 0), key(1, 0), key(-1, 0), key(0, 1), key(0, -1))));
        // 负坐标：(-0.1, -0.95) 在 (-1, -1) 列，离东边 0.1、北边（z 小）0.05 → NORTH
        assertEquals(2, ClientPush.direction(-0.1, -0.95, solid(key(-1, -1))));
        // 东、北距离相等（0.1）：先出现的 EAST
        assertEquals(1, ClientPush.direction(-0.1, -0.9, solid(key(-1, -1))));
        assertEquals(0.1, ClientPush.SPEED, 0);
    }
}
