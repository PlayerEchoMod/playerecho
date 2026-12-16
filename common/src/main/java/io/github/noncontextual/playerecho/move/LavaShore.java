package io.github.noncontextual.playerecho.move;

import io.github.noncontextual.playerecho.brain.control.nav.FluidSearchBudget;
import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/** water_exit.md §9 */
public final class LavaShore {
    static final int LAVA_EXIT_R = 16;
    /** BF1128 #2：广搜内没有岸时沿岩浆面往外找的方向数与最远格数（下界岩浆海） */
    static final int LAVA_FAR_DIRS = 16, LAVA_FAR_R = 48;
    private Vec3 lavaExit;
    private long lavaExitAt = FluidSearchBudget.NEVER;
    private ServerLevel lavaWorld;

    /** water_exit.md §9 */
    public Vec3 bank(ServerPlayer p, int now) {
        if (!WorldScope.same(p, lavaWorld)) clear();
        lavaWorld = p.level();
        if (FluidSearchBudget.SERVER.acquire(p.getUUID(), now, lavaExitAt)) {
            lavaExit = lavaExit(p.level(), p);
            lavaExitAt = now;
        }
        return lavaExit;
    }

    /**
     * 泡在岩浆里的腿（Navigator 的岩浆分支）：有岸就朝岸游（按键在 BotInput）；岸比脚高 STEP_DY 格以上、已贴到岸边游不上去时，
     * 在身边一格岩浆面放一块垫脚（Survival.place 选方块、转向、右键），踩上去出了岩浆由寻路接着垫高 / 走。返回 true = 这一 tick 腿归岩浆脱困
     */
    public boolean escape(ServerPlayer p, int now) {
        Vec3 shore = bank(p, now);
        if (shore == null) return false;
        int y0 = Mth.floor(p.getY() + 0.01);
        if (needsStep(shore.y, y0, Math.hypot(shore.x - p.getX(), shore.z - p.getZ()))) {
            BlockPos step = stepCell(p.level(), p.getBlockX(), y0, p.getBlockZ(), shore);
            if (step != null) Survival.place(p, step);
        }
        return true;
    }

    /** 岸高出脚 STEP_DY 格及以上（岩浆里按跳贴岸只上得去 1 格）且水平已贴到岸边 STEP_NEAR 格内：要垫一块 */
    static final int STEP_DY = 2;
    static final double STEP_NEAR = 1.8;

    static boolean needsStep(double bankY, int feetY, double horizontal) {
        return bankY - feetY >= STEP_DY && horizontal <= STEP_NEAR;
    }

    /** 垫脚格：自己这一列四邻里脚高那格是岩浆、身体放得下（上面两格没有岩浆、不挡），离岸最近的一格；没有为 null */
    private static BlockPos stepCell(ServerLevel w, int bx, int y0, int bz, Vec3 shore) {
        BlockPos best = null;
        double bestD = Double.MAX_VALUE;
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
        for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
            int nx = bx + d[0], nz = bz + d[1];
            if (!w.getFluidState(m.set(nx, y0, nz)).is(net.minecraft.tags.FluidTags.LAVA) || !w.getBlockState(m).getCollisionShape(w, m).isEmpty()) continue;
            if (!lavaFree(w, m.set(nx, y0 + 1, nz)) || !lavaFree(w, m.set(nx, y0 + 2, nz))) continue;
            double dd = Math.hypot(nx + 0.5 - shore.x, nz + 0.5 - shore.z);
            if (dd < bestD) {
                bestD = dd;
                best = new BlockPos(nx, y0, nz);
            }
        }
        return best;
    }

    public void clear() {
        if (lavaWorld == null) return;
        lavaExit = null;
        lavaExitAt = FluidSearchBudget.NEVER;
        lavaWorld = null;
    }

    /**
     * 最近的岸（按格数的广度优先，只穿过岩浆格，最远 LAVA_EXIT_R 格）：相邻列里脚高上下 2 格内第一个「脚、头两格没有岩浆、不挡身体，脚下有东西托着」的格。
     * 岩浆里按住跳会浮上来，贴着岸边撞上去原版会把人往上送一格，所以岸比脚高一两格也算；广搜内都没有时取最近一处高 HIGH_DY 格的岸（escape 垫脚上去）
     */
    static Vec3 lavaExit(ServerLevel w, ServerPlayer p) {
        int bx = p.getBlockX(), bz = p.getBlockZ(), y0 = Mth.floor(p.getY() + 0.01);
        java.util.ArrayDeque<int[]> q = new java.util.ArrayDeque<>();
        java.util.HashSet<Long> seen = new java.util.HashSet<>();
        q.add(new int[]{bx, bz});
        seen.add(io.github.noncontextual.playerecho.brain.core.CellKey.column(bx, bz));
        int[][] d4 = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
        Vec3 high = null;
        while (!q.isEmpty()) {
            int[] c = q.poll();
            for (int[] d : d4) {
                int nx = c[0] + d[0], nz = c[1] + d[1];
                if (Math.max(Math.abs(nx - bx), Math.abs(nz - bz)) > LAVA_EXIT_R || !seen.add(io.github.noncontextual.playerecho.brain.core.CellKey.column(nx, nz))) continue;
                if (!w.hasChunkAt(m.set(nx, y0, nz))) continue;
                for (int yy = y0 + 2; yy >= y0 - 1; yy--) {
                    if (bankAt(w, m, nx, yy, nz)) return new Vec3(nx + 0.5, yy, nz + 0.5);
                }
                // 高 3 格的岸游不上去，要垫一块（escape）：广搜内没有矮岸时才用最近的一处高岸
                if (high == null && bankAt(w, m, nx, y0 + HIGH_DY, nz)) high = new Vec3(nx + 0.5, y0 + HIGH_DY, nz + 0.5);
                // 还是岩浆、身体过得去：接着往外找
                if (w.getFluidState(m.set(nx, y0, nz)).is(net.minecraft.tags.FluidTags.LAVA) && w.getBlockState(m).getCollisionShape(w, m).isEmpty()) q.add(new int[]{nx, nz});
                else if (w.getFluidState(m.set(nx, y0 + 1, nz)).is(net.minecraft.tags.FluidTags.LAVA) && w.getBlockState(m).getCollisionShape(w, m).isEmpty()) q.add(new int[]{nx, nz});
            }
        }
        return high != null ? high : lavaFar(w, bx, bz, y0, m);
    }

    /** 比脚高这么多的岸也认（要垫脚才上得去） */
    static final int HIGH_DY = 3;

    /** (x, yy, z) 能站：脚、头两格没有岩浆、不挡身体，脚下有碰撞箱且不是岩浆 */
    private static boolean bankAt(ServerLevel w, BlockPos.MutableBlockPos m, int x, int yy, int z) {
        return lavaFree(w, m.set(x, yy, z)) && lavaFree(w, m.set(x, yy + 1, z)) && !w.getBlockState(m.set(x, yy - 1, z)).getCollisionShape(w, m).isEmpty()
                && !w.getFluidState(m.set(x, yy - 1, z)).is(net.minecraft.tags.FluidTags.LAVA);
    }

    /** BF1128 #2：沿 LAVA_FAR_DIRS 个方向走岩浆面，第一个不是岩浆的列按同一岸判据看，取最近的岸 */
    private static Vec3 lavaFar(ServerLevel w, int bx, int bz, int y0, BlockPos.MutableBlockPos m) {
        Vec3 best = null;
        double bestD = Double.MAX_VALUE;
        for (int k = 0; k < LAVA_FAR_DIRS; k++) {
            double a = 2 * Math.PI * k / LAVA_FAR_DIRS, dx = Math.cos(a), dz = Math.sin(a);
            for (int r = LAVA_EXIT_R; r <= LAVA_FAR_R && r * r < bestD; r++) {
                int nx = bx + (int) Math.round(dx * r), nz = bz + (int) Math.round(dz * r);
                if (!w.hasChunkAt(m.set(nx, y0, nz))) break;
                if (w.getFluidState(m).is(net.minecraft.tags.FluidTags.LAVA) || w.getFluidState(m.set(nx, y0 + 1, nz)).is(net.minecraft.tags.FluidTags.LAVA)) continue;
                for (int yy = y0 + HIGH_DY; yy >= y0 - 1; yy--)
                    if (bankAt(w, m, nx, yy, nz)) {
                        best = new Vec3(nx + 0.5, yy, nz + 0.5);
                        bestD = (double) r * r;
                        break;
                    }
                break;
            }
        }
        return best;
    }

    private static boolean lavaFree(ServerLevel w, BlockPos at) {
        return !w.getFluidState(at).is(net.minecraft.tags.FluidTags.LAVA) && w.getBlockState(at).getCollisionShape(w, at).isEmpty();
    }
}
