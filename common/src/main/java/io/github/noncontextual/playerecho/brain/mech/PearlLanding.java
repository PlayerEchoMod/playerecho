package io.github.noncontextual.playerecho.brain.mech;

import io.github.noncontextual.playerecho.brain.mt.MtWorld;
import io.github.noncontextual.playerecho.brain.control.nav.Cell;
import io.github.noncontextual.playerecho.brain.control.nav.Moves;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.DescendView;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** 珍珠落点：近处、远处、弹道有没有挡 */
public final class PearlLanding {
    private PearlLanding() {}

    record Spot(int x, int y, int z, double toGoal) {}

    /** 站着扔珍珠的落点：比脚低 > 3 格的可站面，离目标近的优先，弹道整条不被挡、眼睛看得见（DESCEND.md §4.1） */
    static void pearl(DescendView d, McBlockGrid g, ServerPlayer p, int x0, int y0, int z0) {
        d.hasPearl = false;
        d.pearlFar = false;
        d.pearlTicks = 0;
        if (!p.onGround() || d.inPortal) return;
        List<Spot> spots = new ArrayList<>();
        addSpot(spots, g, d, Mth.floor(d.goal.x()), y0, Mth.floor(d.goal.z()), x0, z0);
        for (int r = 2; r <= DescendProbe.PEARL_MAX_RANGE; r += 2) {
            for (int a = 0; a < 16; a++) {
                double ang = a * Math.PI / 8;
                addSpot(spots, g, d, Mth.floor(x0 + 0.5 + r * Math.cos(ang)), y0, Mth.floor(z0 + 0.5 + r * Math.sin(ang)), x0, z0);
            }
        }
        spots.sort(Comparator.comparingDouble(Spot::toGoal));
        net.minecraft.world.phys.Vec3 start = p.getEyePosition().subtract(0, Ballistics.PEARL_EYE_DROP, 0);
        ServerLevel w = p.level();
        int tried = 0;
        for (Spot s : spots) {
            if (tried++ >= DescendProbe.PEARL_CANDIDATES) break;
            // 落点格旁边有柱子 / 墙：瞄准点往空侧偏（AC-STUCK-4，录像 4 / 28 颗珍珠传送进柱子侧面）
            double[] off = io.github.noncontextual.playerecho.brain.control.nav.EdgeSupport.landingOffset(g, s.x, s.y, s.z);
            net.minecraft.world.phys.Vec3 t = new net.minecraft.world.phys.Vec3(s.x + 0.5 + off[0], s.y, s.z + 0.5 + off[1]);
            double dx = t.x - start.x, dz = t.z - start.z, dist = Math.hypot(dx, dz);
            double pitch = Ballistics.pearlPitch(dist, t.y - start.y, 0, 0);
            if (Double.isNaN(pitch)) continue;
            double yaw = Ballistics.yawTo(dx, dz);
            if (!visible(w, p, t) || !arcClear(w, p, start, yaw, pitch, t)) continue;
            d.hasPearl = true;
            d.pearlAt = new Vec3(t.x, t.y, t.z);
            d.pearlYaw = yaw;
            d.pearlPitch = pitch;
            return;
        }
        if (d.goal.y() < y0 - FAR_BELOW) far(d, g, p, y0);
    }

    /**
     * 远投（作者 11-15「距离远的时候射线直接看末影珍珠能扔到哪里不就好了」）：目标在脚下 FAR_BELOW 格以外、近处没有站扔的落点时，
     * 朝目标方向试几组角度，按原版珍珠弹道（PEARL_SPEED / GRAVITY / DRAG）在寻路的方块网格里逐格推演，落在比脚低、能站或是水面的顶上就是候选，
     * 挑离目标最近的。站在原地扔，不走到边上跳——一群兵挤在同一段边上走不出去（录像回放：推进契约判卡死上百次）。
     * 飞行上限 FAR_TICKS（推进契约 80 tick 内要落地）。每兵至多每 FAR_EVERY tick 推演一次：7 × 7 条弧 × ≤ 70 tick × 每 tick 2–4 格查询
     */
    static void far(DescendView d, McBlockGrid g, ServerPlayer p, int y0) {
        long now = p.level().getServer().getTickCount();
        Object[] memo = FAR_MEMO.get(p.getUUID());
        if (memo != null && now - (long) memo[0] < FAR_EVERY && now >= (long) memo[0]) {
            double[] r = (double[]) memo[1];
            if (r != null) setFar(d, r);
            return;
        }
        net.minecraft.world.phys.Vec3 start = p.getEyePosition().subtract(0, Ballistics.PEARL_EYE_DROP, 0);
        double yaw0 = Ballistics.yawTo(d.goal.x() - start.x, d.goal.z() - start.z);
        int bottom = p.level().getMinY();
        double[] best = null;
        double bestScore = Double.POSITIVE_INFINITY;
        for (double dyaw : new double[]{0, -12, 12, -25, 25, -40, 40})
            for (double pitch : new double[]{70, 55, 40, 25, 10, -5, -20}) {
                double[] l = farArc(g, start, yaw0 + dyaw, pitch, bottom);
                if (l == null || l[1] >= y0 - DescendProbe.MAX_FALL) continue;
                double score = Math.hypot(l[0] - d.goal.x(), l[2] - d.goal.z()) + 0.3 * Math.max(0, l[1] - d.goal.y());
                if (score < bestScore) {
                    bestScore = score;
                    best = new double[]{l[0], l[1], l[2], yaw0 + dyaw, pitch, l[3]};
                }
            }
        FAR_MEMO.put(p.getUUID(), new Object[]{now, best});
        if (best != null) setFar(d, best);
    }

    static void setFar(DescendView d, double[] r) {
        d.hasPearl = true;
        d.pearlFar = true;
        d.pearlAt = new Vec3(r[0], r[1], r[2]);
        d.pearlYaw = r[3];
        d.pearlPitch = r[4];
        d.pearlTicks = (int) r[5];
    }

    /** 一条弧：落在哪个顶面上（x, 顶面 y, z, 飞了几 tick）；撞墙侧面、掉出世界、碰到没加载的格、落在危险格上都算没有 */
    static double[] farArc(McBlockGrid g, net.minecraft.world.phys.Vec3 start, double yaw, double pitch, int bottom) {
        Vec3 dir = Ballistics.direction(yaw, pitch);
        double x = start.x, y = start.y, z = start.z, vx = dir.x() * Ballistics.PEARL_SPEED, vy = dir.y() * Ballistics.PEARL_SPEED, vz = dir.z() * Ballistics.PEARL_SPEED;
        for (int t = 1; t <= FAR_TICKS; t++) {
            vx *= Ballistics.PEARL_DRAG; vy = Ballistics.nextPearlVy(vy); vz *= Ballistics.PEARL_DRAG;
            int n = Math.max(1, (int) Math.ceil(Math.sqrt(vx * vx + vy * vy + vz * vz) / 0.5));
            for (int k = 1; k <= n; k++) {
                double px = x + vx * k / n, py = y + vy * k / n, pz = z + vz * k / n;
                if (py < bottom) return null;
                int bx = Mth.floor(px), by = Mth.floor(py), bz = Mth.floor(pz);
                int c = g.cell(bx, by, bz);
                if (Cell.has(c, Cell.UNLOADED)) return null;
                if (Cell.has(c, Cell.WATER)) return new double[]{px, by, pz, t};
                if (Cell.feet(c)) continue;
                // 碰到方块：上一个采样点在这一格顶面之上才是落在顶上，否则是撞在侧面
                double prevY = y + vy * (k - 1) / n;
                if (prevY < by + 1 - 1e-3 || Cell.hazard(c) || Cell.hazard(g.cell(bx, by + 1, bz)) || !Moves.standable(g, bx, by + 1, bz)) return null;
                return new double[]{px, by + 1, pz, t};
            }
            x += vx; y += vy; z += vz;
        }
        return null;
    }

    static final double FAR_BELOW = 24;
    static final int FAR_TICKS = 70, FAR_EVERY = 40;
    public static void clear() { FAR_MEMO.clear(); }

    static final java.util.Map<java.util.UUID, Object[]> FAR_MEMO = new java.util.concurrent.ConcurrentHashMap<>();
    static void addSpot(List<Spot> out, McBlockGrid g, DescendView d, int x, int y0, int z, int x0, int z0) {
        if (Math.hypot(x - x0, z - z0) > DescendProbe.PEARL_MAX_RANGE) return;
        for (int y = y0 - 1; y >= y0 - DescendProbe.DROP_SCAN; y--) {
            int c = g.cell(x, y, z);
            if (Cell.has(c, Cell.UNLOADED)) return;
            if (Moves.standable(g, x, y, z)) {
                if (y0 - y > DescendProbe.MAX_FALL && !Cell.has(c, Cell.WATER)) out.add(new Spot(x, y, z, Math.hypot(x + 0.5 - d.goal.x(), z + 0.5 - d.goal.z())));
                return;
            }
            if (!Cell.feet(c)) return;
        }
    }

    /** 眼睛到落点上方 0.2 格的视线没被方块挡（打到的就是落点那一格也算看得见） */
    static boolean visible(ServerLevel w, ServerPlayer p, net.minecraft.world.phys.Vec3 t) {
        net.minecraft.world.phys.Vec3 to = t.add(0, 0.2, 0);
        if (!w.hasChunk(Mth.floor(to.x) >> 4, Mth.floor(to.z) >> 4)) return false;
        BlockHitResult hit = MtWorld.raycast(w, new ClipContext(p.getEyePosition(), to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, p));
        return hit.getType() == HitResult.Type.MISS || hit.getLocation().distanceToSqr(t) < 1.0;
    }

    static boolean crossesPortal(ServerLevel w, net.minecraft.world.phys.Vec3 a, net.minecraft.world.phys.Vec3 b) {
        int n = Math.max(1, (int) Math.ceil(a.distanceTo(b) / 0.25));
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
        for (int i = 0; i <= n; i++) {
            net.minecraft.world.phys.Vec3 q = a.lerp(b, i / (double) n);
            if (!w.hasChunk(Mth.floor(q.x) >> 4, Mth.floor(q.z) >> 4)) continue;
            var st = w.getBlockState(m.set(q.x, q.y, q.z));
            if (McBlockGrid.portal(st.getBlock())) return true;
        }
        return false;
    }

    /** 按原版递推逐 tick 做方块射线：第一次撞到的点离落点 ≤ 1 格才算通 */
    static boolean arcClear(ServerLevel w, ServerPlayer p, net.minecraft.world.phys.Vec3 start, double yaw, double pitch, net.minecraft.world.phys.Vec3 t) {
        Vec3 dir = Ballistics.direction(yaw, pitch);
        net.minecraft.world.phys.Vec3 v = new net.minecraft.world.phys.Vec3(dir.x(), dir.y(), dir.z()).scale(Ballistics.PEARL_SPEED);
        net.minecraft.world.phys.Vec3 pos = start;
        for (int i = 0; i < 200; i++) {
            v = new net.minecraft.world.phys.Vec3(v.x * Ballistics.PEARL_DRAG, Ballistics.nextPearlVy(v.y), v.z * Ballistics.PEARL_DRAG);
            net.minecraft.world.phys.Vec3 next = pos.add(v);
            // 传送门没有碰撞形状，射线穿过去；珍珠穿过门内会被送去下界（再把人传过去，审计 #2）：按 0.25 格逐点查
            if (crossesPortal(w, pos, next)) return false;
            BlockHitResult hit = MtWorld.raycast(w, new ClipContext(pos, next, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, p));
            if (hit.getType() != HitResult.Type.MISS) return hit.getLocation().distanceToSqr(t) <= 1.0;
            if (next.y < t.y - 2) return false;
            pos = next;
        }
        return false;
    }
}
