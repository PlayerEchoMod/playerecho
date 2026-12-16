package io.github.noncontextual.playerecho.brain.mech;

import io.github.noncontextual.playerecho.brain.core.DiveCut;
import java.util.List;
import net.minecraft.world.phys.AABB;

/** 从本轮已经读过的碰撞盒搬出纯几何；不查询世界。 */
public final class LandingSupport {
    private LandingSupport() {}
    public static DiveCut.Support observed(String world, int x, int y, int z, List<AABB> boxes) {
        var tops = new java.util.ArrayList<DiveCut.Top>(boxes.size());
        for (AABB b : boxes) {
            List<DiveCut.Top> exposed = List.of(new DiveCut.Top(x + b.minX, x + b.maxX, z + b.minZ, z + b.maxZ, y + b.maxY));
            // 阶梯等形状的下盒顶面可能被上盒覆盖，不能把内部面当成可接触顶面。
            for (AABB above : boxes) if (above.minY <= b.maxY && above.maxY > b.maxY) {
                var left = new java.util.ArrayList<DiveCut.Top>();
                for (DiveCut.Top t : exposed) subtract(left, t, x + above.minX, x + above.maxX, z + above.minZ, z + above.maxZ);
                exposed = left;
            }
            tops.addAll(exposed);
        }
        return new DiveCut.Support(world, tops);
    }

    private static void subtract(List<DiveCut.Top> out, DiveCut.Top t, double x0, double x1, double z0, double z1) {
        double a = Math.max(t.minX(), x0), b = Math.min(t.maxX(), x1), c = Math.max(t.minZ(), z0), d = Math.min(t.maxZ(), z1);
        if (a >= b || c >= d) { out.add(t); return; }
        if (t.minX() < a) out.add(new DiveCut.Top(t.minX(), a, t.minZ(), t.maxZ(), t.y()));
        if (b < t.maxX()) out.add(new DiveCut.Top(b, t.maxX(), t.minZ(), t.maxZ(), t.y()));
        if (t.minZ() < c) out.add(new DiveCut.Top(a, b, t.minZ(), c, t.y()));
        if (d < t.maxZ()) out.add(new DiveCut.Top(a, b, d, t.maxZ(), t.y()));
    }
}
