package io.github.noncontextual.playerecho.brain.core;

/** COMPOSE1227 */
public record Thrown(double speed, double pitchOffset, double gravity, double drag, double waterDrag) {
    public static final Thrown POTION = new Thrown(0.5, -20, 0.05, 0.99, 0.8);
    // MEND1228 ExperienceBottleItem.use / ThrownExperienceBottle.getDefaultGravity
    public static final Thrown EXPERIENCE = new Thrown(0.7, POTION.pitchOffset(), 0.07, POTION.drag(), POTION.waterDrag());
    public static final Thrown PEARL = new Thrown(Ballistics.PEARL_SPEED, 0, Ballistics.PEARL_GRAVITY, Ballistics.PEARL_DRAG, 0.8);
    public static final Thrown WIND = new Thrown(Ballistics.WIND_SPEED, 0, 0, 1, 1);
    public static final double HALF = 0.125;
    // CONTACT1228
    public static final double SPREAD = 0.0172275;

    @FunctionalInterface
    public interface Terrain {
        boolean solid(int x, int y, int z);
    }

    /** COMPOSE1227 */
    public static double impact(Terrain terrain, double x, double y, double z, double dx, double dy, double dz) {
        int a = (int) Math.floor(x), b = (int) Math.floor(y), c = (int) Math.floor(z);
        int ax = (int) Math.floor(x + dx), by = (int) Math.floor(y + dy), cz = (int) Math.floor(z + dz);
        int sx = Integer.compare(ax, a), sy = Integer.compare(by, b), sz = Integer.compare(cz, c);
        while (a != ax || b != by || c != cz) {
            double tx = a == ax ? Double.POSITIVE_INFINITY : ((sx > 0 ? a + 1 : a) - x) / dx;
            double ty = b == by ? Double.POSITIVE_INFINITY : ((sy > 0 ? b + 1 : b) - y) / dy;
            double tz = c == cz ? Double.POSITIVE_INFINITY : ((sz > 0 ? c + 1 : c) - z) / dz;
            double t = Math.min(tx, Math.min(ty, tz));
            if (tx == t) a += sx;
            if (ty == t) b += sy;
            if (tz == t) c += sz;
            if (terrain.solid(a, b, c)) return t;
        }
        return Double.POSITIVE_INFINITY;
    }

    public static Vec3 release(Vec3 eye) {
        return new Vec3(eye.x(), eye.y() - Ballistics.PEARL_EYE_DROP, eye.z());
    }

    public Vec3 launch(Vec3 motion, boolean grounded, double yaw, double pitch) {
        double y = Math.toRadians(yaw), h = Math.cos(Math.toRadians(pitch));
        double up = -Math.sin(Math.toRadians(pitch + pitchOffset));
        double scale = pitchOffset == 0 ? speed : speed / Math.sqrt(h * h + up * up);
        return new Vec3(motion.x() - Math.sin(y) * h * scale, (grounded ? 0 : motion.y()) + up * scale,
                motion.z() + Math.cos(y) * h * scale);
    }

    /** FLIGHT1227 */
    public record Intercept(double yaw, double pitch, int tick, Vec3 beforeImpact) {}

    public static final class AirPath {
        private final double[] drift, fall;
        private final int horizon;
        private final double speed;

        public AirPath(Thrown item, int horizon) {
            this.horizon = horizon;
            speed = item.speed;
            drift = new double[horizon + 1];
            fall = new double[horizon + 1];
            double carry = 1, down = 0;
            for (int i = 1; i <= horizon; i++) {
                carry *= item.drag;
                down = (down + item.gravity) * item.drag;
                drift[i] = drift[i - 1] + carry;
                fall[i] = fall[i - 1] + down;
            }
        }

        double[] firstBelow(double dx, double dy, double dz, double vx, double vy, double vz, int limit) {
            int end = Math.min(horizon, limit);
            if (end < 1 || !(dy < 0)) return null;
            double flat = dx * dx + dz * dz;
            if (flat > 0) {
                double inv = Math.max(1 / drift[end], (dx * vx + dz * vz) / flat);
                double x = dx * inv - vx, z = dz * inv - vz;
                if (x * x + z * z > speed * speed + 1e-12) return null;
            }
            double x = dx, y = dy, z = dz, radius = 0, c = flat + dy * dy;
            for (int i = 1; i <= end; i++) {
                double k = drift[i], r = speed * k;
                double nx = dx - vx * k, ny = dy - vy * k + fall[i], nz = dz - vz * k;
                double next = nx * nx + ny * ny + nz * nz - r * r;
                double ux = nx - x, uy = ny - y, uz = nz - z, dr = r - radius;
                double b = x * ux + y * uy + z * uz - radius * dr;
                double a = ux * ux + uy * uy + uz * uz - dr * dr;
                // COMPOSE1227
                if (next <= 0 || b < 0 && b + a > 0) {
                    double d = b * b - a * c;
                    if (d >= 0 || next <= 0) {
                        double root = Math.sqrt(Math.max(0, d));
                        double u = b < 0 ? c / (root - b) : -(b + root) / a;
                        if (u >= 0 && u <= 1 + 1e-9) {
                            u = Math.min(1, u);
                            x += ux * u;
                            y += uy * u;
                            z += uz * u;
                            return new double[]{Ballistics.yawTo(x, z), Ballistics.pitchTo(x, y, z), i - 1 + u};
                        }
                    }
                }
                x = nx; y = ny; z = nz; radius = r; c = next;
            }
            return null;
        }

        /** FLIGHT1227 */
        public Vec3 refine(Vec3 from, Vec3 speed, Vec3 seen, int steps) {
            if (seen == null || steps <= 0 || steps > horizon) return speed;
            double scale = drift[steps], carry = scale - drift[steps - 1];
            double x = seen.x() - from.x(), y = seen.y() - from.y() + fall[steps], z = seen.z() - from.z();
            double dx = x - speed.x() * scale, dy = y - speed.y() * scale, dz = z - speed.z() * scale;
            double vx = speed.x() * carry, vy = speed.y() * carry - (fall[steps] - fall[steps - 1]), vz = speed.z() * carry;
            if (scale <= 0 || 4 * (dx * dx + dy * dy + dz * dz) >= vx * vx + vy * vy + vz * vz) return speed;
            return new Vec3(x / scale, y / scale, z / scale);
        }

        /** FLIGHT1227 */
        public Intercept intercept(Vec3 from, Vec3 launch, AirPath later, Vec3 eye, Vec3 motion,
                                   int gap, int limit, double slack) {
            int last = Math.min(horizon, Math.min(limit, later.horizon + gap + 1));
            if (gap < 0 || gap + 1 >= last) return null;
            for (int t = gap + 2; t <= last; t++) {
                int m = t - gap - 1;
                double travel = later.drift[m], radius = later.speed * travel;
                double bx = eye.x() + motion.x() * travel, by = eye.y() + later.height(m, motion.y()), bz = eye.z() + motion.z() * travel;
                double x = from.x() + launch.x() * drift[t - 1], y = from.y() + height(t - 1, launch.y()), z = from.z() + launch.z() * drift[t - 1];
                double dx = x - bx, dy = y - by, dz = z - bz;
                double nx = from.x() + launch.x() * drift[t] - bx, ny = from.y() + height(t, launch.y()) - by, nz = from.z() + launch.z() * drift[t] - bz;
                double a = Math.sqrt(dx * dx + dy * dy + dz * dz) - radius;
                double b = Math.sqrt(nx * nx + ny * ny + nz * nz) - radius;
                if (a * b > 0 && Math.abs(b) >= slack) continue;
                double f = Math.abs(a - b) < 1e-9 ? 1 : Math.clamp(a / (a - b), 0, 1);
                dx += (nx - dx) * f;
                dy += (ny - dy) * f;
                dz += (nz - dz) * f;
                return new Intercept(Ballistics.yawTo(dx, dz), Ballistics.pitchTo(dx, dy, dz), t, new Vec3(x, y, z));
            }
            return null;
        }

        public Vec3 at(Vec3 origin, Vec3 velocity, int tick) {
            return new Vec3(origin.x() + drift[tick] * velocity.x(), origin.y() + height(tick, velocity.y()),
                    origin.z() + drift[tick] * velocity.z());
        }

        public double radius(int tick) { return speed * drift[tick]; }

        public double spread(int tick) {
            return tick <= horizon ? SPREAD * radius(Math.max(0, tick)) : Double.POSITIVE_INFINITY;
        }

        public int horizon() { return horizon; }

        private double height(int tick, double vy) {
            return drift[tick] * vy - fall[tick];
        }

        // CONTACT1228
        public double distance(int tick, Vec3 dir, double dy, Vec3 motion, boolean ground) {
            if (tick < 1 || tick > horizon) return Double.NaN;
            double k = drift[tick], radius = speed * k;
            double along = k * (dir.x() * motion.x() + dir.z() * motion.z());
            double across = k * (dir.x() * motion.z() - dir.z() * motion.x());
            double up = dy - height(tick, ground ? 0 : motion.y());
            double flat = radius * radius - up * up - across * across;
            return flat < 0 ? Double.NaN : along + Math.sqrt(flat);
        }

        public double descending(double dy, double vy) {
            int lo = 0, hi = horizon;
            if (height(hi, vy) > dy) return Double.POSITIVE_INFINITY;
            while (hi - lo > 1) {
                int mid = (lo + hi) >>> 1;
                double y = height(mid, vy);
                if (y > dy || dy >= 0 && y >= height(mid - 1, vy)) lo = mid;
                else hi = mid;
            }
            double from = height(lo, vy), to = height(hi, vy);
            return from > dy && to <= dy ? lo + (from - dy) / (from - to) : Double.POSITIVE_INFINITY;
        }

        double scale(double at) {
            if (!(at >= 0 && at <= horizon)) return Double.NaN;
            int i = (int) at;
            return i == horizon ? drift[i] : drift[i] + (at - i) * (drift[i + 1] - drift[i]);
        }
    }

    public static double enter(Vec3 from, Vec3 step, Vec3 feet, double height, int age) {
        return Contact.enter(from.x() - feet.x(), from.y() - feet.y(), from.z() - feet.z(),
                step.x(), step.y(), step.z(), height, margin(age));
    }

    // CONTACT1228
    public static double hitChance(Vec3 before, Vec3 step, double height, int age, double entry, double spread, double drift) {
        if (!(entry > 0 && entry <= 1)) return 0;
        double rim = margin(age), w = Ballistics.BODY_HALF_WIDTH + rim, h = height / 2 + rim;
        double x = before.x(), y = before.y() - height / 2, z = before.z();
        double dx = step.x(), dy = step.y(), dz = step.z(), weight = w * w / (h * h);
        double along = -(x * dx + weight * y * dy + z * dz) / (dx * dx + weight * dy * dy + dz * dz);
        double t = Math.clamp(along, entry, 1);
        x += t * dx;
        y += t * dy;
        z += t * dz;
        double scatter = inside(w, x, spread) * inside(h, y, spread) * inside(w, z, spread);
        return drift > 0 ? scatter * Foresight.odds(w, 0, drift) : scatter;
    }

    public static double inside(double half, double at, double spread) {
        if (spread <= 0) return Math.abs(at) <= half ? 1 : 0;
        return triangle((half - at) / spread) - triangle((-half - at) / spread);
    }

    private static double triangle(double x) {
        double rest = Math.max(0, 1 - Math.abs(x));
        return x < 0 ? rest * rest / 2 : 1 - rest * rest / 2;
    }

    public static double margin(int age) {
        return Math.clamp((age - 2) / 20.0, 0, Ballistics.BODY_HALF_WIDTH);
    }
}
