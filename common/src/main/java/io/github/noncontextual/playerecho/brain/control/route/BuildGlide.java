package io.github.noncontextual.playerecho.brain.control.route;

import io.github.noncontextual.playerecho.brain.control.route.Primitives.Prim;
import io.github.noncontextual.playerecho.brain.core.GlideHop;
import io.github.noncontextual.playerecho.brain.core.Vec3;

import java.util.ArrayList;
import java.util.List;

/** BUILDGLIDE1228 */
public final class BuildGlide implements Means {
    public MeansKind kind() { return MeansKind.BUILD_GLIDE; }

    public boolean available(RouteContext c) {
        return c.buildGlide && c.onGround && c.stock.wings && c.stock.n(Stock.Item.BLOCKS) > 0
                && Math.abs(c.from.y() - Math.rint(c.from.y())) < 0.01;
    }

    public static Vec3 top(Vec3 from, int height) {
        return new Vec3(Math.floor(from.x()) + 0.5, Math.rint(from.y()) + height, Math.floor(from.z()) + 0.5);
    }

    private static int firstDrop(Affordances a, Vec3 base, double ux, double uz) {
        double x = Math.floor(base.x() + ux), z = Math.floor(base.z() + uz);
        for (int i = 0; i < a.cells.size(); i++) {
            Vec3 at = a.cells.get(i);
            if (Math.floor(at.x()) != x || Math.floor(at.z()) != z) continue;
            var ahead = a.profile.get(i);
            if (ahead.standable()) return Math.max(1, 2 + (int) Math.ceil(ahead.stand() - base.y()));
            if (ahead.state() == Affordances.State.VOID) return 1;
            break;
        }
        return 2;
    }

    static int maxHeight() { return (int) Tuning.get().m("pillarGlideMax"); }

    public List<Candidate> propose(Affordances a, RouteContext c) {
        if (!available(c)) return List.of();
        Vec3 base = top(c.from, 0);
        double length = Vec3.horizontalDistance(base, c.goal);
        if (length < RouteParams.GAP_MIN) return List.of();
        double ux = (c.goal.x() - base.x()) / length, uz = (c.goal.z() - base.z()) / length;
        double lip = 0.5 / Math.max(Math.abs(ux), Math.abs(uz));
        int max = Math.min(c.stock.n(Stock.Item.BLOCKS), maxHeight());
        int drop = (int) Math.floor(base.y() - c.goal.y());
        List<Candidate> out = new ArrayList<>();
        for (int h = firstDrop(a, base, ux, uz); h <= max; h++) {
            if (!GlideHop.edgeFits(drop + h, length - lip, c.sprintLaunch)) continue;
            String detail = "pillar" + h + "@" + (int) Math.floor(base.x()) + "," + (int) base.y() + "," + (int) Math.floor(base.z());
            out.add(Candidate.of(MeansKind.BUILD_GLIDE, c.goal, detail, h));
        }
        return out;
    }

    public Features estimate(Candidate cand, RouteContext c) {
        if (!available(c)) return Features.NONE;
        int h = (int) cand.span();
        if (h < 1 || h > c.stock.n(Stock.Item.BLOCKS)) return Features.NONE;
        double time = Primitives.time(Prim.PLACE_PILLAR, h, c) + Primitives.time(Prim.GLIDE, Vec3.horizontalDistance(top(c.from, h), c.goal), c);
        return new Features(time, Tuning.get().risk(MeansKind.BUILD_GLIDE, c.tiers.glide(), 1), 0, h);
    }
}
