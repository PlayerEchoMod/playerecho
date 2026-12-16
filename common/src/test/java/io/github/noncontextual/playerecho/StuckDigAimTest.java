package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.move.Navigator;
import io.github.noncontextual.playerecho.move.Unstick;
import io.github.noncontextual.playerecho.brain.control.nav.BlockGrid;
import io.github.noncontextual.playerecho.brain.control.nav.Cell;
import io.github.noncontextual.playerecho.brain.control.nav.PathSearch;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

import static org.junit.jupiter.api.Assertions.*;

/**
 * W5 P1-4（W5.md「W5 P1」）：卡住兜底量进展 / 朝哪挖 = 导航在追的点（空中目标的同层投影），towardExit 没选上一面时说出每面的原因。
 * 地形：y < 0 实心地面，solid 里的格另加实心；兵站在 (0, 0, 0)
 */
class StuckDigAimTest {
    private static BlockGrid grid(Set<Long> solid, Set<Long> air) {
        return new BlockGrid() {
            @Override
            public int cell(int x, int y, int z) {
                long k = BlockPos.asLong(x, y, z);
                if (air.contains(k)) return Cell.OPEN;
                return y < 0 || solid.contains(k) ? Cell.SOLID : Cell.OPEN;
            }

            @Override
            public int breakTicks(int x, int y, int z) {
                return 10;
            }

            @Override
            public boolean hasBlocks() {
                return true;
            }
        };
    }

    @Test
    void stuckAimIsTheProjectionWhileChasingAnAirTarget() {
        Vec3 dest = new Vec3(10.5, 25, 3.5);
        assertSame(dest, Navigator.stuckAim(dest, null));
        Vec3 aim = Navigator.stuckAim(dest, new PathSearch.Goal(9, 0, 3, 2));
        assertEquals(new Vec3(9.5, 0, 3.5), aim);
        // 兵站在投影点旁 1 格：按投影量离 ≤ 3（stuckDig 不计时）；按空中目标量是 25 格外、永远「没进展」（11-23 实机 155 / 418 次空转）
        assertTrue(Math.sqrt(Math.pow(aim.x - 10.5, 2) + Math.pow(aim.z - 3.5, 2)) <= 3);
    }

    @Test
    void openGroundUnderAnOverheadTargetHasNothingToDig() {
        StringBuilder why = new StringBuilder();
        assertNull(Unstick.towardExit(grid(Set.of(), Set.of()), 0, 0, 0, new Vec3(3.5, 25, 0.5), new LongOpenHashSet(), why));
        assertTrue(why.toString().contains("+x:u=noFloor,f=open"), why.toString());
    }

    @Test
    void standingOnAnEdgeWithAirBesideHasNoFloor() {
        Set<Long> air = new HashSet<>();
        for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) air.add(BlockPos.asLong(d[0], -1, d[1]));
        StringBuilder why = new StringBuilder();
        assertNull(Unstick.towardExit(grid(Set.of(), air), 0, 0, 0, new Vec3(5.5, -10, 0.5), new LongOpenHashSet(), why));
        assertTrue(why.toString().contains("+x:f=noFloor,u=noFloor"), why.toString());
    }

    /** 网格按 afterBreaking 的格为空（同 McBlockGrid.plannedAir）：x = 1 一列 y −1..−depth 空、坑口 (1, 0, 0) 实心 */
    private static BlockGrid pit(int depth) {
        Set<Long> air = new HashSet<>();
        for (int y = -depth; y <= -1; y++) air.add(BlockPos.asLong(1, y, 0));
        BlockGrid base = grid(Set.of(BlockPos.asLong(1, 0, 0)), air);
        return new BlockGrid() {
            long[] planned;

            @Override
            public <T> T afterBreaking(long[] removed, java.util.function.Supplier<T> action) {
                long[] was = planned;
                planned = removed;
                try {
                    return action.get();
                } finally {
                    planned = was;
                }
            }

            @Override
            public int cell(int x, int y, int z) {
                if (planned != null) for (long e : planned) if (e == io.github.noncontextual.playerecho.brain.control.nav.Moves.pack(x, y, z)) return Cell.OPEN;
                return base.cell(x, y, z);
            }

            @Override
            public int breakTicks(int x, int y, int z) {
                return base.breakTicks(x, y, z);
            }

            @Override
            public boolean hasBlocks() {
                return true;
            }
        };
    }

    /** B14：目标在盖了顶的坑底，卡住兜底朝它那一面脚下没地面——同规划的挖开平走 + 下落（Moves.dropAfterDig）：挖坑盖、走进那一列 */
    @Test
    void coveredPitSideIsDugAndDropped() {
        StringBuilder why = new StringBuilder();
        BlockPos[] step = Unstick.towardExit(pit(2), 0, 0, 0, new Vec3(1.5, -2, 0.5), new LongOpenHashSet(), why);
        assertNotNull(step, why.toString());
        assertEquals(new BlockPos(1, 0, 0), step[0]);
        assertNull(step[1]);
        assertTrue(why.toString().contains("+x:f=ok"), why.toString());
    }

    /** 挖开以后往下 6 格才有地面（> maxFall）：这一面不选，原因 noLand */
    @Test
    void coveredPitWithoutALandingIsNotPicked() {
        StringBuilder why = new StringBuilder();
        BlockPos[] step = Unstick.towardExit(pit(6), 0, 0, 0, new Vec3(1.5, -6, 0.5), new LongOpenHashSet(), why);
        assertTrue(step == null || !step[0].equals(new BlockPos(1, 0, 0)), why.toString());
        assertTrue(why.toString().contains("+x:f=noLand"), why.toString());
    }

    @Test
    void aWallTowardTheTargetIsStillDug() {
        Set<Long> wall = Set.of(BlockPos.asLong(1, 0, 0), BlockPos.asLong(1, 1, 0));
        StringBuilder why = new StringBuilder();
        BlockPos[] step = Unstick.towardExit(grid(wall, Set.of()), 0, 0, 0, new Vec3(8.5, 0, 0.5), new LongOpenHashSet(), why);
        assertNotNull(step, why.toString());
        assertEquals(new BlockPos(1, 0, 0), step[0]);
        assertEquals(step[0], Unstick.towardExit(grid(wall, Set.of()), 0, 0, 0, new Vec3(8.5, 0, 0.5), new LongOpenHashSet(), null)[0], "why = null changes nothing");
        assertTrue(why.toString().contains("+x:f=ok"), why.toString());
    }
}
