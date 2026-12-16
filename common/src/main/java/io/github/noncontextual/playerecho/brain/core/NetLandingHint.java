package io.github.noncontextual.playerecho.brain.core;

/** Uses the already-heard, world-projected command. Never samples a live enemy entity. */
public final class NetLandingHint {
    private NetLandingHint() {}
    public static Vec3 select(String world, OrderView view, CommandLayer.Order order,
                              Vec3 localRememberedLeader, Vec3 authorizedCaller) {
        if (authorizedCaller != null) return finite(authorizedCaller) ? authorizedCaller : null;
        if (view == null || view.none()) return null;
        if (view.fixed() != null && !world.equals(view.fixed().world())) return null;
        if (view.fixed() == null && localRememberedLeader == null) return null;
        Vec3 hint = order != null && order.dest() != null ? order.dest()
                : view.fixed() != null ? view.fixed().pos() : localRememberedLeader;
        return finite(hint) ? hint : null;
    }
    public record Height(Vec3 point, boolean known) {}
    /** Planar pursuit projections may contain the observer's own Y. Only independent knowledge supplies altitude. */
    public static Height height(Vec3 projected, Vec3 independentlyKnown, double episodeBodyY) {
        if (!finite(projected)) return null;
        boolean known = finite(independentlyKnown);
        double y = known ? independentlyKnown.y() : episodeBodyY;
        return Double.isFinite(y) ? new Height(new Vec3(projected.x(),y,projected.z()),known) : null;
    }

    private static boolean finite(Vec3 p) {
        return p != null && Double.isFinite(p.x()) && Double.isFinite(p.y()) && Double.isFinite(p.z());
    }
}
