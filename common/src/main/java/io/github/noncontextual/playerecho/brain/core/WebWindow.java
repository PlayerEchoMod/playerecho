package io.github.noncontextual.playerecho.brain.core;

/** WINDOW1226 */
public record WebWindow(Route route, int ticks, int hands) {
    public enum Route { WALK, CUT, WATER, PEARL, FRUIT }
    public enum Tool { NONE, SHEARS, WATER, PEARL, FRUIT }
    public record Timing(int water, int flow, int pearlAim, double pearlRange, int fruit) {}

    public static final double SLOW = 0.25;
    public static final double SPEED = SLOW * 0.1;

    /** PAIR1226 */
    private static double miss(Vec3 delta, Vec3 aim) {
        double along = delta.x() * aim.x() + delta.y() * aim.y() + delta.z() * aim.z();
        return delta.sub(aim.scale(Math.clamp(along, 0, Ballistics.REACH))).length();
    }

    public static double remaining(Snapshot s, double x, double y, double z) {
        double remaining = 1;
        for (var mate : s.host.friends) {
            if (mate.webAim() == null) continue;
            Vec3 point = new Vec3(x + 0.5, y, z + 0.5);
            Vec3 eye = mate.pos().add(new Vec3(0, DiveForecast.EYE, 0));
            double miss = miss(point.sub(eye), mate.webAim());
            if (s.inv.selected >= 0 && s.inv.selected < 9 && ItemIds.COBWEB.equals(s.inv.hotbarItems[s.inv.selected])
                    && miss(point.sub(s.self.eye), Ballistics.direction(s.self.yaw, s.self.pitch)) <= miss) continue;
            remaining *= Math.clamp((miss - 0.5) / (0.5 + Ballistics.BODY_HALF_WIDTH), 0, 1);
        }
        return remaining;
    }

    public static WebWindow observed(Snapshot.EnemyView foe) {
        return estimate(foe, foe.pos, (int) Math.floor(foe.pos.x()), (int) Math.floor(foe.pos.z()),
                foe.webHead && foe.webFeet ? 2 : 1, foe.webElapsed);
    }

    public static Vec3 walk(Vec3 at, int x, int z, Vec3 heading) {
        double dx = at.x() - (x + 0.5), dz = at.z() - (z + 0.5);
        boolean alongX = Math.abs(dx) == Math.abs(dz)
                ? Math.abs(heading.x()) >= Math.abs(heading.z()) : Math.abs(dx) > Math.abs(dz);
        if (alongX) return new Vec3(Math.copySign(SPEED, dx == 0 ? heading.x() : dx), 0, 0);
        return new Vec3(0, 0, Math.copySign(SPEED, dz == 0 ? heading.z() : dz));
    }

    public static WebWindow estimate(Snapshot.EnemyView foe, Vec3 at, int x, int z, int layers, int elapsed) {
        double face = Math.min(Math.min(at.x() - x, x + 1 - at.x()), Math.min(at.z() - z, z + 1 - at.z()));
        int walk = Math.max(1, (int) Math.ceil((face + Ballistics.BODY_HALF_WIDTH) / SPEED));
        WebWindow best = new WebWindow(Route.WALK, walk, 0);
        if (foe.raising || foe.blocking || foe.eating && !held(foe, Tool.FRUIT)) return best;
        boolean blade = "sword".equals(foe.mainHandClass) || foe.webMain == Tool.SHEARS;
        int cut = Math.max(1, (blade ? 8 : 400) * layers - elapsed);
        if (cut < best.ticks) best = new WebWindow(Route.CUT, cut, cut);
        Timing time = foe.webTiming;
        if (time == null) return best;
        if (held(foe, Tool.WATER)) {
            int water = Math.max(1, time.water + (WaterFlow.through(1, layers) - 1) * time.flow);
            if (water < best.ticks) best = new WebWindow(Route.WATER, water, 1);
        }
        if (held(foe, Tool.PEARL)) {
            int aim = Math.max(1, time.pearlAim);
            int pearl = aim + (int) Math.ceil(time.pearlRange / Ballistics.PEARL_SPEED);
            if (pearl < best.ticks) best = new WebWindow(Route.PEARL, pearl, aim);
        }
        if (held(foe, Tool.FRUIT)) {
            int eat = Math.max(1, time.fruit - (foe.eating ? elapsed : 0));
            if (eat < best.ticks) best = new WebWindow(Route.FRUIT, eat, eat);
        }
        return best;
    }

    private static boolean held(Snapshot.EnemyView foe, Tool tool) {
        return foe.webMain == tool || foe.webOff == tool;
    }
}
