package io.github.noncontextual.playerecho.brain.mech;

import io.github.noncontextual.playerecho.brain.mt.MtWorld;
import io.github.noncontextual.playerecho.brain.control.nav.Cell;
import io.github.noncontextual.playerecho.brain.control.nav.Moves;
import io.github.noncontextual.playerecho.brain.core.DescendView;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/** 坑里往外走的出口 */
final class FallExits {
    private FallExits() {}

    record Node(int x, int z, int prev, int steps) {}

    /** 同高度 4 邻接洪泛找出口（DESCEND.md §4 共同步骤）；起点在门里时也从起点出发 */
    static boolean edgeVisible(ServerLevel w, ServerPlayer p, int x, int y, int z) {
        net.minecraft.world.phys.Vec3 to = new net.minecraft.world.phys.Vec3(x + 0.5, y + 1.0, z + 0.5);
        BlockHitResult hit = MtWorld.raycast(w, new ClipContext(p.getEyePosition(), to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, p));
        return hit.getType() == HitResult.Type.MISS;
    }

    static void exits(DescendView d, McBlockGrid g, ServerLevel w, ServerPlayer p, int x0, int y, int z0) {
        d.clearExit();
        List<Node> nodes = new ArrayList<>();
        ArrayDeque<Integer> queue = new ArrayDeque<>();
        java.util.HashSet<Long> seen = new java.util.HashSet<>();
        nodes.add(new Node(x0, z0, -1, 0));
        queue.add(0);
        seen.add(Moves.pack(x0, y, z0));
        double best = Double.POSITIVE_INFINITY;
        int deep = 0, bottom = w.getMinY();
        int[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        while (!queue.isEmpty()) {
            int i = queue.poll();
            Node n = nodes.get(i);
            for (int[] dir : dirs) {
                int x = n.x + dir[0], z = n.z + dir[1];
                long key = Moves.pack(x, y, z);
                if (seen.contains(key)) continue;
                seen.add(key);
                if (Math.abs(x - x0) > DescendProbe.FLOOD_RADIUS || Math.abs(z - z0) > DescendProbe.FLOOD_RADIUS) continue;
                // 门：Descend 走路不会开门，路线上不要门（审计 #6）
                if (Cell.has(g.cell(x, y, z) | g.cell(x, y + 1, z), Cell.DOOR)) continue;
                if (Moves.standable(g, x, y, z)) {
                    if (nodes.size() < DescendProbe.FLOOD_CELLS) {
                        nodes.add(new Node(x, z, i, n.steps + 1));
                        queue.add(nodes.size() - 1);
                    }
                    continue;
                }
                if (!Cell.feet(g.cell(x, y, z)) || !Cell.head(g.cell(x, y + 1, z))) continue;
                // 出口格：往下找落点
                int landY = Integer.MIN_VALUE;
                boolean water = false, solid = false;
                int scan = y - DescendProbe.DROP_SCAN;
                if (deep < DescendProbe.EXIT_DEEP && DescendProbe.open(g, x, y, z)) {
                    deep++;
                    scan = bottom;
                }
                for (int j = y - 1; j >= scan; j--) {
                    int c = g.cell(x, j, z);
                    if (Cell.has(c, Cell.WATER)) {
                        landY = j;
                        water = true;
                        break;
                    }
                    if (Cell.hazard(c) || Cell.has(c, Cell.UNLOADED)) break;
                    if (Cell.has(c, Cell.LOW)) {
                        landY = j;
                        break;
                    }
                    if (Cell.feet(c)) continue;
                    landY = j + 1;
                    solid = Cell.floor(c);
                    break;
                }
                if (landY == Integer.MIN_VALUE || y - landY <= DescendProbe.MAX_FALL) continue;
                // 只选看得见的边：眼睛到出口格的视线不被挡（拐角后面的悬崖走过去之前看不见，审计 #8）；落点在走到边上低头时才看
                if (!edgeVisible(w, p, x, y, z)) continue;
                double score = Math.hypot(x + 0.5 - d.goal.x(), z + 0.5 - d.goal.z()) + 0.3 * n.steps + DescendProbe.EXIT_SPREAD * DescendProbe.spread(p.getUUID(), x, z);
                if (score >= best) continue;
                best = score;
                d.hasExit = true;
                d.exit = new Vec3(x + 0.5, y, z + 0.5);
                d.exitLandY = landY;
                d.exitSolid = solid;
                d.exitWater = water;
                d.path.clear();
                for (int k = i; k > 0; k = nodes.get(k).prev) d.path.add(0, new Vec3(nodes.get(k).x + 0.5, y, nodes.get(k).z + 0.5));
            }
        }
    }
}
