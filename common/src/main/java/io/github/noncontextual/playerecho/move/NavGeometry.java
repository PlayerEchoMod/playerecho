package io.github.noncontextual.playerecho.move;

import io.github.noncontextual.playerecho.brain.control.nav.Cell;
import io.github.noncontextual.playerecho.brain.control.nav.Moves;
import io.github.noncontextual.playerecho.brain.control.nav.PathSearch;
import io.github.noncontextual.playerecho.brain.control.nav.WaterExit;
import io.github.noncontextual.playerecho.brain.data.NullTuning;
import io.github.noncontextual.playerecho.brain.data.NavParams;
import io.github.noncontextual.playerecho.brain.mech.McBlockGrid;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;

/** 落点与终点几何（原 Navigator 静态段）：站位安全、柱顶、终点挪动、改地形许可 */
public final class NavGeometry {
    private NavGeometry() {}

    private static NavParams P() {
        return NullTuning.get().nav;
    }

    /** (x, y, z) 所在格脚下是地面、四邻每一列都会摔超过 maxFall（1 × 1 柱顶，Snapshot.IdleView.Spots.perched） */
    public static boolean perched(McBlockGrid g, double x, double y, double z) {
        int bx = Mth.floor(x), by = Mth.floor(y + 0.01), bz = Mth.floor(z);
        for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
            if (!io.github.noncontextual.playerecho.brain.control.nav.EdgeSupport.dropColumn(g, bx + d[0], by, bz + d[1], P().maxFall(), P().maxFallWater())) return false;
        }
        return true;
    }

    public static boolean far(PathSearch.Goal a, PathSearch.Goal b) {
        double dx = a.x() - b.x(), dy = a.y() - b.y(), dz = a.z() - b.z();
        return a.strict() != b.strict() || dx * dx + dy * dy + dz * dz > P().goalMoved() * P().goalMoved();
    }

    /** 驻扎站格（HoldCells）：目的地周围连着的、过落点检查的格，按离目的地距离排，挑 n 个两两间距 ≥ HoldCells.SPACING */
    public static java.util.List<io.github.noncontextual.playerecho.brain.core.Vec3> holdCells(ServerPlayer p, double x, double y, double z, int n) {
        McBlockGrid g = new McBlockGrid(p, pos -> false, false);
        return io.github.noncontextual.playerecho.brain.control.nav.HoldCells.pick(
                io.github.noncontextual.playerecho.brain.control.nav.HoldCells.flood(g, x, y, z, P().maxFall(), (bx, f, bz) -> safeSpot(g, bx + 0.5, f, bz + 0.5)), n,
                io.github.noncontextual.playerecho.brain.control.nav.HoldCells.SPACING);
    }

    /**
     * 空闲落点安全（4o②）：从 (x, y, z) 所在列往上 1、往下 maxFall 格找可站格（没有 = 会摔超过安全高度 / 虚空）；它周围 5×5×3
     * 没有危险格（岩浆、火、岩浆块、营火、仙人掌、甜浆果丛、细雪、凋灵玫瑰）；四邻每一列要么挡身体（墙），要么往下 maxFall 格内能站（不是边缘）
     */
    public static boolean safeSpot(McBlockGrid g, double x, double y, double z) {
        return spot(g, x, y, z, false);
    }

    /** 同 safeSpot，但台沿（四邻有一列往下 maxFall 格内站不住）也算：跟随站格里只给会搭的兵的「台沿格」（StandCells BUILD） */
    static boolean rimSpot(McBlockGrid g, double x, double y, double z) {
        return spot(g, x, y, z, true);
    }

    private static boolean spot(McBlockGrid g, double x, double y, double z, boolean rimOk) {
        int bx = Mth.floor(x), bz = Mth.floor(z), y0 = Mth.floor(y + 0.01);
        int feet = Integer.MIN_VALUE;
        for (int k = -1; k <= P().maxFall(); k++) {
            if (Moves.standable(g, bx, y0 - k, bz)) {
                feet = y0 - k;
                break;
            }
        }
        if (feet == Integer.MIN_VALUE || Cell.has(g.cell(bx, feet, bz) | g.cell(bx, feet + 1, bz), Cell.AVOID | Cell.PORTAL) || Moves.danger(g, bx, feet, bz)) return false;
        // 深水不是站的地方（water_exit.md §4）：按碰撞能站的格是水底、头在水里（不止一格深）就不收，站位换方位 / 往首领那边收；一格深的浅水照常站
        if (WaterExit.headUnder(g, bx, feet, bz)) return false;
        // 周围两圈（含斜角、脚下那层：邻格地面是岩浆块 / 岩浆也算）没有危险格：站定点有 0.3–0.6 格的到达容差，闲着小挪、被人挤一下也不会贴上去
        for (int dx = -2; dx <= 2; dx++) for (int dz = -2; dz <= 2; dz++) for (int dy = -1; dy <= 1; dy++) {
            if (Cell.has(g.cell(bx + dx, feet + dy, bz + dz), Cell.AVOID)) return false;
        }
        if (rimOk) return true;
        int[][] n = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        for (int[] d : n) {
            int cx = bx + d[0], cz = bz + d[1];
            if (!Cell.feet(g.cell(cx, feet, cz)) || Cell.has(g.cell(cx, feet, cz), Cell.LOW)) continue;   // 墙 / 台阶：不是边
            boolean ground = false;
            for (int k = 0; k <= P().maxFall() && !ground; k++) ground = Moves.standable(g, cx, feet - k, cz) || Moves.standable(g, cx, feet + 1, cz);
            if (!ground) return false;
        }
        return true;
    }

    public static int permissions(boolean dig, boolean place) {
        return (dig ? 1 : 0) | (place ? 2 : 0);
    }

    /** W5-MACE-1 */
    public static boolean editAllowed(boolean edits, int permissions, boolean occasion) {
        return edits && permissions != 0 && occasion;
    }
}
