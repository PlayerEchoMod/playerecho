package io.github.noncontextual.playerecho.brain.core;

/** FLUID1226 */
public enum Fluid {
    WATER(ItemIds.WATER_BUCKET, 5, 5, 0.8, true, 0, 0, true),
    LAVA("minecraft:lava_bucket", 30, 10, 0.5, false, 4, 300, false);

    public static final java.util.List<Fluid> ALL = java.util.List.of(values());

    public static boolean carried(Snapshot.InventoryView inv) {
        for (var f : ALL) if (inv.has(f.bucket)) return true;
        return false;
    }

    public final String bucket;
    private final double drag;
    public final int delay, fastDelay, damage, ignite;
    public final boolean evaporates, clears;

    Fluid(String bucket, int delay, int fastDelay, double drag, boolean evaporates, int damage, int ignite, boolean clears) {
        this.bucket = bucket;
        this.delay = delay;
        this.fastDelay = fastDelay;
        this.drag = drag;
        this.evaporates = evaporates;
        this.damage = damage;
        this.ignite = ignite;
        this.clears = clears;
    }

    public double stride() {
        return 0.02 / (1 - drag);
    }

    public int remaining(Vec3 pos, Vec3 velocity, int horizon) {
        int crossing = crossing(WaterFlow.cell(pos), pos, velocity);
        double speed = velocity.horizontalLength();
        if (speed == 0) return horizon;
        return Math.min(horizon, (int) Math.ceil(crossing * Math.max(1, stride() / speed)));
    }

    public int crossing(Vec3 cell, Vec3 pos, Vec3 velocity) {
        double dx = pos.x() - cell.x() - 0.5, dz = pos.z() - cell.z() - 0.5;
        double edge = 0.5 + Ballistics.BODY_HALF_WIDTH;
        double speed = velocity.horizontalLength();
        double distance = speed < 1e-6 ? edge - Math.max(Math.abs(dx), Math.abs(dz))
                : Math.min(path(dx, velocity.x(), edge), path(dz, velocity.z(), edge)) * speed;
        double stride = stride();
        double coast = (speed - stride) * drag / (1 - drag);
        return Math.max(1, (int) Math.ceil((distance - coast) / stride));
    }

    private static double path(double offset, double speed, double edge) {
        return speed == 0 ? Double.POSITIVE_INFINITY : (Math.copySign(edge, speed) - offset) / speed;
    }

    public boolean solidifies(Fluid other) {
        return other != null && (clears && other.ignite > 0 || ignite > 0 && other.clears);
    }
}
