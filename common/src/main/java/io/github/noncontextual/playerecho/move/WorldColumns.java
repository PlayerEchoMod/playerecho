package io.github.noncontextual.playerecho.move;

import io.github.noncontextual.playerecho.input.HostFetch;
import io.github.noncontextual.playerecho.brain.control.nav.BlockGrid;
import io.github.noncontextual.playerecho.brain.control.nav.MiningChoice;
import io.github.noncontextual.playerecho.brain.control.route.Affordances;
import io.github.noncontextual.playerecho.brain.control.route.RouteContext;
import io.github.noncontextual.playerecho.brain.control.route.RouteParams;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.mech.McBlockGrid;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * 世界里的列读取（Affordances.ColumnSource）：从 yRef + UP 往下到 yRef − DOWN，第一个「有碰撞箱、上面两格能站人」的格之上即站立高度；
 * 先碰到水面算站在水上（water）；路过蜘蛛网记 web。没有可站面时：参考高度那两格（身体）有碰撞 = SOLID（墙 / 山体），否则 VOID（W3 I1）。
 * 每列最多 UP + DOWN + 3 次方块读，没载入返回 null。
 * 宿主侧适配（读 MC 方块）；机会表本身（Affordances）在 brain/control/route，不见 MC 类。
 */
public final class WorldColumns implements Affordances.ColumnSource, Affordances.MouthSource {
    static final int UP = 8, DOWN = 24;
    private final Level w;
    private final BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();

    public WorldColumns(Level w) {
        this.w = w;
    }

    @Override
    public Affordances.Column column(int x, int z, int yRef) {
        at.set(x, yRef, z);
        if (!w.hasChunkAt(at)) return null;
        boolean web = false, body = false;
        // 窗口顶上那两格也要读：不然顶格（yRef + UP）上的实心块上面算 0 格空，那一层的岸永远读不到（11-21 ac_follow_direct_pearl_bank：
        // 沟深 9 格，沟底往对岸读，岸面恰在窗口顶，读成岸下沟底，珍珠落点选在沟底）
        int free = 0;
        for (int y = yRef + UP + 2; y > yRef + UP; y--) {
            at.set(x, y, z);
            free = w.getBlockState(at).getCollisionShape(w, at).isEmpty() ? free + 1 : 0;
        }
        for (int y = yRef + UP; y >= yRef - DOWN; y--) {
            at.set(x, y, z);
            var st = w.getBlockState(at);
            if (st.is(Blocks.COBWEB)) web = true;
            if (w.getFluidState(at).is(FluidTags.WATER)) return Affordances.Column.at(y + 1, true, web);
            boolean solid = !st.getCollisionShape(w, at).isEmpty();
            if (solid && free >= 2) return Affordances.Column.at(y + 1, false, web);
            if (solid && (y == yRef || y == yRef + 1)) body = true;
            free = solid ? 0 : free + 1;
        }
        // W3 I1
        return Affordances.Column.empty(body ? Affordances.State.SOLID : Affordances.State.VOID, web);
    }

    // ---------------- W3-4 洞口（原 CaveMouth 的每兵自扫，改成按格共享、占全服扫描额度） ----------------

    /** W3-4 */
    static void mouth(ServerPlayer p, RouteContext c, long tick, double fallSafe) {
        c.mouths = Affordances.mouths(io.github.noncontextual.playerecho.brain.mt.WorldScope.id(p.level()), tick, c.from, new WorldColumns(p.level()), fallSafe);
        if (!c.mouths.isEmpty()) c.breakTicks = block -> breakTicks(p, (BlockState) block);
    }

    /** W3-4：这名兵挖 s 的原版 tick（整个背包里最快的工具，同 McBlockGrid.breakTicks；只读背包与身上属性，不读世界） */
    static int breakTicks(ServerPlayer p, BlockState s) {
        float hardness = s.getDestroySpeed(p.level(), p.blockPosition());
        if (hardness < 0) return BlockGrid.NO_BREAK;
        if (hardness == 0) return 1;
        var inv = p.getInventory();
        return MiningChoice.best(inv.getSelectedSlot(), 36, HostFetch.fetchTicks(p), i -> McBlockGrid.breakDelta(p, inv.getItem(i), s, hardness, true, false)).ticks();
    }

    @Override
    public List<RouteContext.Mouth> mouths(int x, int y, int z, double fallSafe) {
        at.set(x, y, z);
        if (!w.hasChunkAt(at)) return null;
        BlockPos from = new BlockPos(x, y, z);
        List<RouteContext.Mouth> out = new ArrayList<>(4);
        for (Direction d : Direction.Plane.HORIZONTAL) {
            List<Object> dig = new ArrayList<>();
            for (int k = 1; k <= RouteParams.MOUTH_REACH; k++) {
                BlockPos feet = from.relative(d, k), head = feet.above();
                if (!w.hasChunkAt(feet)) break;
                if (open(feet) && open(head)) {
                    double drop = drop(feet);
                    if (drop > fallSafe) {
                        BlockPos lip = from.relative(d, k - 1);
                        out.add(new RouteContext.Mouth(new Vec3(lip.getX() + .5, lip.getY(), lip.getZ() + .5), new Vec3(feet.getX() + .5, feet.getY(), feet.getZ() + .5),
                                List.copyOf(dig), drop));
                        break;
                    }
                }
                if (!w.getBlockState(feet.below()).isFaceSturdy(w, feet.below(), Direction.UP)) break;
                if (!diggable(feet, dig) || !diggable(head, dig)) break;
            }
        }
        return out;
    }

    private boolean open(BlockPos c) {
        return w.getBlockState(c).getCollisionShape(w, c).isEmpty() && w.getFluidState(c).isEmpty();
    }

    /** 能过：空的直接过，有碰撞的记进 dig；液体与挖不动的（硬度 &lt; 0）不能过（W3-4：没有硬度上限，难挖的按用时算） */
    private boolean diggable(BlockPos c, List<Object> dig) {
        if (!w.getFluidState(c).isEmpty()) return false;
        BlockState s = w.getBlockState(c);
        if (s.getCollisionShape(w, c).isEmpty()) return true;
        if (s.getDestroySpeed(w, c) < 0) return false;
        dig.add(s);
        return true;
    }

    private double drop(BlockPos exit) {
        int n = 0;
        for (BlockPos c = exit.below(); n < RouteParams.MOUTH_DROP_SCAN && open(c); c = c.below()) n++;
        return n;
    }
}
