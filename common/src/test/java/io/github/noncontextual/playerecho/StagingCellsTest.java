package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.deploy.Staging;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.border.WorldBorder;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** AC-SCALE-STAGING-1 ①：末地待命平台的站位（NULL_STRIKE.md「末地待命平台」） */
class StagingCellsTest {
    @Test
    void remotePlatformFallsBackOnlyWhenTheBorderRequiresIt() {
        var border = new WorldBorder();
        assertEquals(new BlockPos(2_000_000, 200, 2_000_000), Staging.preferredCenter(border, 80, -80));
        // 末地不按 8 缩放：边界放不下远处平台时用首领的 x/z 本身
        border.setSize(20_000);
        assertEquals(new BlockPos(3000, 200, -4000), Staging.preferredCenter(border, 3000, -4000));
        // 离主岛不到 256 格：沿首领方向推到 256 格外；首领正在主岛中心时推到 +x
        assertEquals(new BlockPos(181, 200, -182), Staging.preferredCenter(border, 80, -80));
        assertEquals(new BlockPos(Staging.MAIN_ISLAND_CLEAR, 200, 0), Staging.preferredCenter(border, 0, 0));
        // 边界小到推不出去：退回首领那一点
        border.setSize(100);
        assertEquals(new BlockPos(10, 200, -10), Staging.preferredCenter(border, 10, -10));
        border.setSize(42);
        assertNull(Staging.preferredCenter(border, 0, 0), "the border must contain the full 43-block platform");
    }

    @Test
    void cellsAreDistinctAndOnTheirRing() {
        var seen = new HashSet<Long>();
        for (int i = 0; i < Staging.MAX_CELLS; i++) {
            int[] o = Staging.offset(i);
            assertTrue(seen.add(((long) o[0] << 32) ^ (o[1] & 0xffffffffL)), "cell " + i + " repeats " + o[0] + "," + o[1]);
            assertEquals(Staging.ring(i), Math.max(Math.abs(o[0]), Math.abs(o[1])), "cell " + i);
        }
        assertEquals(Staging.MAX_RING, Staging.ring(Staging.MAX_CELLS - 1));
    }

    @Test
    void firstEightyOneStayInsideTheOldNineByNine() {
        for (int i = 0; i < 81; i++) {
            int[] o = Staging.offset(i);
            assertTrue(Math.abs(o[0]) <= 4 && Math.abs(o[1]) <= 4, "cell " + i);
            assertEquals(5, Staging.halfFor(i), "old 11 x 11 platform still holds the first 81");
        }
    }

    @Test
    void platformKeepsAMarginAroundEveryCell() {
        for (int n = 1; n <= Staging.MAX_CELLS; n++) {
            int half = Staging.halfFor(n - 1);
            for (int i = 0; i < n; i += Math.max(1, n / 50)) {
                int[] o = Staging.offset(i);
                assertTrue(Math.max(Math.abs(o[0]), Math.abs(o[1])) <= half - 1, "n " + n + " cell " + i);
            }
        }
        assertEquals(13, Staging.ring(699));
        assertEquals(14, Staging.halfFor(699), "700 staged -> 29 x 29 platform");
    }
}
