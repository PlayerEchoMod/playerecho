package io.github.noncontextual.playerecho.deploy;

import io.github.noncontextual.playerecho.kits.FactionDefs;
import static io.github.noncontextual.playerecho.kits.FactionDefs.SITE_RADIUS;
import io.github.noncontextual.playerecho.brain.mech.StandingSite;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

public final class StealthSites {
    private StealthSites() {}

    /** One site cluster: a radius-12 disc, one stand per column (flat ground ~441 cells; horn_deployment §19). */
    /** Extra cluster centres: square rings of 2r+1 = 25 blocks, so two discs never share a column; nearest first. */
    static final int CLUSTER_SPACING = 2 * SITE_RADIUS + 1, CLUSTER_RINGS = FactionDefs.DREAM.rings();
    /** 想象号角（间隔 1、2 圈）的簇中心；别的号角按自己的间隔和圈数算（clusters(spacing, rings)） */
    public static final List<int[]> CLUSTERS = clusters();

    public record Spacing(int spacing, int rings) {}
    public static final Spacing DEFAULT_SPACING = new Spacing(FactionDefs.DREAM.spacing(), CLUSTER_RINGS);

    /**
     * 落点之间至少隔 horn.spacing 格、一簇放不下时往外加 horn.rings 圈簇（阵营文件 deploy.horn.sites，design/army_model.md S5.2）：
     * 只取相对簇中心横竖都是 spacing 整数倍的列，簇中心距 = 2 × 半径 + spacing，所以同簇、邻簇的任意两个落点水平相距都 ≥ spacing。
     * spacing = 1（想象号角）时与改前逐格相同
     */
    public static List<Vec3> find(ServerLevel world, BlockPos center, int count, ServerPlayer body, Spacing horn) {
        return more(world, center, count, body, cluster(world, center, count, body, 2, SITE_RADIUS, horn.spacing()), horn);
    }

    public static List<Vec3> front(ServerLevel world, Vec3 anchor, int count, ServerPlayer body, Spacing horn) {
        // Grow only as far as this batch needs; fifty members must not hit a hidden 49-cell cap.
        int radius = 3, s = horn.spacing();
        while (radius < SITE_RADIUS && (2 * (radius / s) + 1) * (2 * (radius / s) + 1) < count) radius++;
        BlockPos center = BlockPos.containing(anchor);
        var sites = cluster(world, center, count, body, 0, radius, s);
        if (sites.size() < count && radius < SITE_RADIUS) sites = cluster(world, center, count, body, 0, SITE_RADIUS, s);
        return more(world, center, count, body, sites, horn);
    }

    /** A batch larger than one disc spills into the next clusters; still all-or-nothing when every cluster together is short. */
    private static List<Vec3> more(ServerLevel world, BlockPos center, int count, ServerPlayer body, List<Vec3> first, Spacing horn) {
        var sites = new ArrayList<>(first);
        for (int[] at : horn.spacing() == 1 && horn.rings() == CLUSTER_RINGS ? CLUSTERS : clusters(horn.spacing(), horn.rings())) {
            if (sites.size() >= count) break;
            sites.addAll(cluster(world, center.offset(at[0], 0, at[1]), count - sites.size(), body, 0, SITE_RADIUS, horn.spacing()));
        }
        return sites.size() == count ? List.copyOf(sites) : List.of();
    }

    public static List<int[]> clusters() {
        return clusters(1, CLUSTER_RINGS);
    }

    /** 簇中心（不含本簇）：中心距 2 × 半径 + 间隔，由近到远 */
    public static List<int[]> clusters(int spacing, int rings) {
        int pitch = 2 * SITE_RADIUS + spacing;
        var out = new ArrayList<int[]>();
        for (int ring = 1; ring <= rings; ring++)
            for (int i = -ring; i <= ring; i++)
                for (int j = -ring; j <= ring; j++)
                    if (Math.max(Math.abs(i), Math.abs(j)) == ring) out.add(new int[]{i * pitch, j * pitch});
        out.sort(java.util.Comparator.comparingInt((int[] o) -> Math.max(Math.abs(o[0]), Math.abs(o[1]))).thenComparingInt(o -> o[0] * o[0] + o[1] * o[1]));
        return List.copyOf(out);
    }

    static List<Vec3> burst(ServerLevel world, Vec3 center, int count, ServerPlayer body, int radius) {
        return cluster(world, BlockPos.containing(center), count, body, 0, radius, 1);
    }

    private static List<Vec3> cluster(ServerLevel world, BlockPos center, int count, ServerPlayer body, int first, int last, int spacing) {
        var sites = new ArrayList<Vec3>();
        for (int radius = first; radius <= last && sites.size() < count; radius++)
            for (int x = -radius; x <= radius && sites.size() < count; x++)
                for (int z = -radius; z <= radius && sites.size() < count; z++) {
                    if (Math.max(Math.abs(x), Math.abs(z)) != radius || (x * x + z * z) > SITE_RADIUS * SITE_RADIUS) continue;
                    if (x % spacing != 0 || z % spacing != 0) continue;
                    for (int dy : new int[]{0, -1, 1, -2, 2, -3, 3, -4, 4}) {
                        Vec3 site = StandingSite.stand(world, center.offset(x, dy - 1, z), body);
                        if (site != null) { sites.add(site); break; }
                    }
                }
        return sites;
    }
}
