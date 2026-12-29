package io.github.noncontextual.playerecho.brain.core;

/** EAVES1226 */
public record GroundSpot(Vec3 feet, int height) {
    public double rise() {
        return Math.max(0, height - DiveForecast.HEIGHT);
    }

    public Vec3 correction(Snapshot s) {
        return feet.sub(s.self.pos).sub(s.self.vel.scale(1 / (1 - DiveForecast.GROUND_DECAY)));
    }

    public boolean adjacent(Vec3 from) {
        double cells = Math.abs(Math.floor(from.x()) - Math.floor(feet.x()))
                + Math.abs(Math.floor(from.z()) - Math.floor(feet.z()));
        return cells <= 1 && Math.abs(from.y() - feet.y()) <= 0.01;
    }

    public static final double MARGIN = 0.5 - DiveForecast.HALF;

    // SIDESTEP1228
    public static final int AHEAD = 4;

    public static double space(Snapshot s, double dx, double dz) {
        if (Math.abs(dx) > MARGIN && (s.wallMask & Snapshot.side((int) Math.signum(dx), 0)) != 0
                || Math.abs(dz) > MARGIN && (s.wallMask & Snapshot.side(0, (int) Math.signum(dz))) != 0) return 0;
        if (s.host.friends.isEmpty()) return 1;
        Vec3 at = s.self.pos;
        return Math.min(room(s, at.x() + dx, at.y(), at.z() + dz, AHEAD),
                room(s, at.x() + dx / 2, at.y(), at.z() + dz / 2, AHEAD / 2));
    }

    public static double room(Snapshot s, Vec3 to, int end) {
        return room(s, to.x(), to.y(), to.z(), end);
    }

    private static double room(Snapshot s, double x, double y, double z, int end) {
        double room = 1;
        var friends = s.host.friends;
        for (int i = 0; i < friends.size(); i++) {
            var mate = friends.get(i);
            Vec3 p = mate.pos(), v = mate.velocity();
            if (Math.abs(p.y() + v.y() * end - y) >= 1) continue;
            double tx = p.x() + v.x() * end, tz = p.z() + v.z() * end;
            boolean same = Math.floor(tx) == Math.floor(x) && Math.floor(tz) == Math.floor(z);
            double width = same ? 1 : 2 * Ballistics.BODY_HALF_WIDTH;
            room = Math.min(room, Math.hypot(tx - x, tz - z) / width);
        }
        return room;
    }
}
