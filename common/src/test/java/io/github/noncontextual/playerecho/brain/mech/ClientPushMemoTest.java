package io.github.noncontextual.playerecho.brain.mech;

import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

/**
 * P4c #4：ClientPush.apply 里四个角点共用一份列记忆（Columns）后，每个角点推的方向与改前（每次查世界）逐次相同，且查世界的次数只少不多。
 * 世界用随机方块列代替（每次 apply 重抽密度）；记忆只活一次 apply，每组新建（L-099：apply 中会变的只有速度，查询不读速度）
 */
class ClientPushMemoTest {
    @Test
    void sharedColumnsGiveTheSameDirections() {
        Random rnd = new Random(0x4c4aL);
        long oldCalls = 0, newCalls = 0;
        int pushes = 0;
        for (int trial = 0; trial < 50_000; trial++) {
            long seed = rnd.nextLong();
            double density = rnd.nextDouble();
            int[] calls = new int[1];
            ClientPush.Collide world = (bx, bz) -> {
                calls[0]++;
                return new Random(seed ^ (bx * 0x9E3779B97F4A7C15L) ^ (bz * 0xC2B2AE3D27D4EB4FL)).nextDouble() < density;
            };
            double x = (rnd.nextDouble() - 0.5) * 2e4, z = (rnd.nextDouble() - 0.5) * 2e4;
            if (rnd.nextInt(4) == 0) x = Math.floor(x) + 0.21 * (rnd.nextBoolean() ? 1 : -1);
            double w = (rnd.nextInt(5) == 0 ? rnd.nextDouble() * 1.4 : 0.6) * 0.35;
            double[][] corners = {{x - w, z + w}, {x - w, z - w}, {x + w, z - w}, {x + w, z + w}};
            int[] want = new int[4], got = new int[4];
            calls[0] = 0;
            for (int k = 0; k < 4; k++) want[k] = ClientPush.direction(corners[k][0], corners[k][1], world);
            oldCalls += calls[0];
            int before = calls[0];
            ClientPush.Columns cols = new ClientPush.Columns();
            for (int k = 0; k < 4; k++) got[k] = ClientPush.direction(corners[k][0], corners[k][1], cols.with(world));
            int used = calls[0] - before;
            newCalls += used;
            assertTrue(used <= before, "memo never queries more");
            assertArrayEquals(want, got, x + " " + z + " " + w + " " + density);
            for (int d : want) if (d >= 0) pushes++;
        }
        assertTrue(pushes > 10_000 && newCalls < oldCalls, "pushes " + pushes + " calls " + oldCalls + " -> " + newCalls);
    }
}
