package io.github.noncontextual.playerecho.brain.skill.ranged;

import io.github.noncontextual.playerecho.brain.control.ShotLaunch;
import io.github.noncontextual.playerecho.brain.core.ArrowProfile;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Snapshot.Flight;
import io.github.noncontextual.playerecho.brain.core.Thrown;
import io.github.noncontextual.playerecho.brain.core.Vec3;

/**
 * 弓弩往哪瞄：箭到的那一刻他最可能在哪。只用看见过的画面：横移看他自己最近同样的走法后来走到了哪，
 * 腾空的按重力落到他起跳的地面，在地上的看他平时跳多高。取最常到的地方，不取平均（来回横移的人平均位置上没有人）
 */
public final class ShotLead implements Snapshot.ShotPredictor {
    /** 记多少帧；更早的走法已经不像现在 */
    private static final int KEPT = 100;
    private final double[] x = new double[KEPT], y = new double[KEPT], z = new double[KEPT], floor = new double[KEPT];
    private final boolean[] ground = new boolean[KEPT];
    /** 离上次调头几帧 */
    private final int[] steady = new int[KEPT];
    private int id = Integer.MIN_VALUE, n;
    private long last;

    private record Estimate(long tick, int id, double delay, ArrowProfile weapon, boolean rocket, Flight flight) {}
    private final java.util.ArrayList<Estimate> estimates = new java.util.ArrayList<>();
    private final java.util.ArrayList<Path> paths = new java.util.ArrayList<>();
    private final double[] at = new double[KEPT + 1], weight = new double[KEPT + 1], density = new double[KEPT + 1];
    private final Use[] use = new Use[KEPT];
    private int active;

    public enum Use { FREE, DRAW, LOAD, EAT }

    private static final class Path {
        int arrival, size;
        double x, z, y, vertical, height;
        Vec3 muzzle;
        final double[] error = new double[KEPT], mass = new double[KEPT];

        double chance(double half, double distance, ArrowProfile weapon) {
            double spread = Thrown.SPREAD * distance;
            if (size == 0) return Thrown.inside(half, 0, spread);
            double hits = 0, all = 0;
            for (int i = 0; i < size; i++) {
                double miss = 1;
                for (int j = 0; j < weapon.count(); j++) {
                    double angle = weapon.count() == 1 ? 0 : weapon.spread() * (2.0 * j / (weapon.count() - 1) - 1);
                    double offset = distance * Math.sin(Math.toRadians(angle));
                    miss *= 1 - Thrown.inside(half, error[i] + offset, spread);
                }
                hits += mass[i] * (1 - miss);
                all += mass[i];
            }
            return hits / all;
        }
    }

    @Override public Flight predict(Snapshot s, Snapshot.EnemyView foe, double wait, ArrowProfile weapon, boolean rocket) {
        if (foe == null || !foe.visible || weapon == null) return null;
        if (!estimates.isEmpty() && estimates.getFirst().tick != s.tick) estimates.clear();
        for (var prior : estimates) if (foe.id == prior.id && wait == prior.delay
                && weapon.equals(prior.weapon) && rocket == prior.rocket) return prior.flight;
        var shot = ShotLaunch.of(s, weapon, rocket);
        var flight = knows(foe.id)
                ? solve(shot.muzzle(), foe.viewDelay + wait, .5, foe.height(), shot.launch(), shot.speed(), rocket, weapon)
                : shot.initial(foe.pos, foe.lead(), foe.viewDelay + wait, foe.height());
        estimates.add(new Estimate(s.tick, foe.id, wait, weapon, rocket, flight));
        return flight;
    }

    // A later aim update sees its own movement phase. Sample every observed
    // phase over the same lead time, without conditioning on today's turn.
    public double trackingChance(Snapshot.EnemyView foe, Flight flight, Vec3 muzzle, double speed, int wait, boolean later) {
        int k = (int) Math.ceil(foe.viewDelay + wait + flight.ticks());
        double spread = Thrown.SPREAD * speed * flight.ticks();
        double half = Ballistics.BODY_HALF_WIDTH + Thrown.margin((int) Math.ceil(flight.ticks()));
        // No complete example yet. Continuing at the seen velocity is
        // only one possibility. Check each possible tick of stopping too.
        // Overlapping windows of one unbroken run contain no example
        // of when he stops, even if the run already outlasted the flight.
        if (!knows(foe.id) || n <= k + 2 || steady[n - 1] >= n - 2) {
            Vec3 offset = foe.pos.sub(muzzle);
            double distance = offset.horizontalLength();
            if (distance == 0) return flight.chance();
            var v = foe.lead();
            double lateral = (v.x() * offset.z() - v.z() * offset.x()) / distance;
            double width = half * (Math.abs(offset.x()) + Math.abs(offset.z())) / distance;
            double hits = 0;
            for (int lost = 0; lost <= k; lost++)
                hits += Thrown.inside(width, lost * lateral, spread);
            return Math.min(flight.chance(), hits / (k + 1));
        }
        if (!later) return flight.chance();
        double hits = 0;
        int samples = 0;
        for (int i = 1; i + k < n; i++) {
            double dx = x[i] - muzzle.x(), dz = z[i] - muzzle.z();
            double distance = Math.hypot(dx, dz);
            if (distance == 0) continue;
            double ex = x[i + k] - x[i] - k * vx(i), ez = z[i + k] - z[i] - k * vz(i);
            double width = half * (Math.abs(dx) + Math.abs(dz)) / distance;
            hits += Thrown.inside(width, (ex * dz - ez * dx) / distance, spread);
            samples++;
        }
        if (samples == 0) return flight.chance();
        return hits / samples * path(k, muzzle, foe.height()).vertical;
    }

    /** 看见他一帧；换了人、隔了帧、一帧挪了一格以上（传送）从头记 */
    public void observe(Snapshot s) {
        var e = s.target();
        see(e.id, s.tick - e.viewDelay, e.pos, e.onGround,
                e.drawTicks > 0 ? Use.DRAW : e.loadTicks > 0 ? Use.LOAD : e.eatingTicks > 0 ? Use.EAT : Use.FREE);
    }

    public void see(int id, long frame, Vec3 at, boolean onGround) {
        see(id, frame, at, onGround, Use.FREE);
    }

    public void see(int id, long frame, Vec3 at, boolean onGround, Use mode) {
        if (id == this.id && n > 0 && frame <= last) return;
        active = 0;
        estimates.clear();
        if (id != this.id || n > 0 && (frame != last + 1 || Math.hypot(at.x() - x[n - 1], at.z() - z[n - 1]) > 1)) n = 0;
        this.id = id;
        last = frame;
        if (n == KEPT) {
            n--;
            System.arraycopy(x, 1, x, 0, n);
            System.arraycopy(y, 1, y, 0, n);
            System.arraycopy(z, 1, z, 0, n);
            System.arraycopy(floor, 1, floor, 0, n);
            System.arraycopy(ground, 1, ground, 0, n);
            System.arraycopy(steady, 1, steady, 0, n);
            System.arraycopy(use, 1, use, 0, n);
        }
        x[n] = at.x();
        y[n] = at.y();
        z[n] = at.z();
        ground[n] = onGround;
        use[n] = mode;
        floor[n] = onGround ? at.y() : n > 0 ? floor[n - 1] : Double.NaN;
        steady[n] = n < 2 ? 0 : vx(n) * vx(n - 1) + vz(n) * vz(n - 1) <= 0 ? 0 : steady[n - 1] + 1;
        n++;
    }

    public boolean knows(int id) {
        return id == this.id && n >= 3;
    }

    private double vx(int i) { return x[i] - x[i - 1]; }

    private double vz(int i) { return z[i] - z[i - 1]; }

    /**
     * muzzle = 出手点；wait = 从看到的最后一帧到箭射出还有几 tick；body = 瞄身体多高、height = 身高；launch = 箭带上的射手移动；
     * speed = 初速，straight = 不下坠的弹体（烟花）。够不着为 null
     */
    public Flight solve(Vec3 muzzle, double wait, double body, double height, Vec3 launch, double speed, boolean straight) {
        return solve(muzzle, wait, body, height, launch, speed, straight, ArrowProfile.PLAIN);
    }

    private Flight solve(Vec3 muzzle, double wait, double body, double height, Vec3 launch, double speed, boolean straight,
                         ArrowProfile weapon) {
        int now = n - 1;
        Vec3 centre = null;
        double t = Math.hypot(x[now] - muzzle.x(), z[now] - muzzle.z()) / speed;
        double[] shot = null;
        double chance = 0, entry = t;
        for (int round = 0; round < 3; round++) {
            int k = (int) Math.ceil(wait + entry);
            Path side = path(k, muzzle, height);
            double travel = straight ? t : (1 - Math.pow(Ballistics.ARROW_DRAG, t)) / (1 - Ballistics.ARROW_DRAG);
            double dx = side.x - muzzle.x() - launch.x() * travel, dz = side.z - muzzle.z() - launch.z() * travel;
            double dy = side.y + height * body - muzzle.y() - launch.y() * travel;
            shot = straight ? Ballistics.straightAim(dx, dy, dz, 0, 0, 0, speed) : Ballistics.arrowAim(dx, dy, dz, 0, 0, 0, 0, speed);
            if (shot == null) return null;
            centre = new Vec3(side.x, side.y + height / 2, side.z);
            entry = contact(muzzle, launch, speed, straight, shot, side);
            double reach = Thrown.margin((int) Math.ceil(entry));
            double path = speed * entry;
            chance = side.chance(Ballistics.BODY_HALF_WIDTH + reach, path, weapon)
                    * side.vertical * Thrown.inside(height / 2 + reach, 0, Thrown.SPREAD * path);
            if (Math.ceil(wait + entry) == k) break;
            t = shot[2];
        }
        return new Flight(shot[0], shot[1], entry, chance, centre);
    }

    /** k 帧后他的 {x, z, 横着偏不出 half 的把握}；沿着射线远近只影响飞行时间，照现在的速度算 */
    private static double contact(Vec3 from, Vec3 launch, double speed, boolean straight, double[] shot, Path p) {
        Vec3 v = Ballistics.direction(shot[0], shot[1]).scale(speed).add(launch);
        Vec3 feet = new Vec3(p.x, p.y, p.z);
        for (int tick = 1; tick <= Math.ceil(shot[2]); tick++) {
            double entry = Thrown.enter(from, v, feet, p.height, tick);
            if (entry <= 1) return tick - 1 + entry;
            from = from.add(v);
            if (!straight) v = v.scale(Ballistics.ARROW_DRAG).sub(new Vec3(0, Ballistics.ARROW_GRAVITY, 0));
        }
        return shot[2];
    }

    private Path path(int k, Vec3 muzzle, double height) {
        for (int i = 0; i < active; i++) {
            Path p = paths.get(i);
            if (p.arrival == k && p.muzzle.x() == muzzle.x() && p.muzzle.z() == muzzle.z() && p.height == height) return p;
        }
        if (active == paths.size()) paths.add(new Path());
        Path p = paths.get(active++);
        p.arrival = k;
        p.muzzle = muzzle;
        p.height = height;
        double[] up = upward(k, height / 2);
        p.y = up[0];
        p.vertical = up[1];
        sideways(k, muzzle, p);
        return p;
    }

    private void sideways(int k, Vec3 muzzle, Path result) {
        int now = n - 1;
        double vx = vx(now), vz = vz(now), v = Math.hypot(vx, vz);
        double fx = x[now] - muzzle.x(), fz = z[now] - muzzle.z(), far = Math.max(1e-6, Math.hypot(fx, fz));
        fx /= far;
        fz /= far;
        double turn = Math.signum(vx * fz - vz * fx);
        int m = 0;
        // 还没见过他怎么走时，只有「照直走」这一个样本
        at[m] = k * (vx * fz - vz * fx);
        weight[m++] = 1;
        for (int i = 2; i + k < n; i++) {
            double wx = vx(i), wz = vz(i), w = Math.hypot(wx, wz);
            if ((w == 0) != (v == 0) || use[i] != use[now]) continue;
            double dx = x[i + k] - x[i], dz = z[i + k] - z[i], sx, sz;
            if (v == 0) {
                sx = dx;
                sz = dz;
            } else {
                // 转到现在的方向上：along 沿他走的方向，across 横着（左右按射手在他哪边对齐）
                double along = (dx * wx + dz * wz) / w, across = (dx * wz - dz * wx) / w;
                double gx = x[i] - muzzle.x(), gz = z[i] - muzzle.z();
                if (Math.signum(wx * gz - wz * gx) != turn) across = -across;
                sx = (along * vx + across * vz) / v;
                sz = (along * vz - across * vx) / v;
            }
            at[m] = sx * fz - sz * fx;
            double similarity = v == 0 ? 1 : Math.min(w, v) / Math.max(w, v);
            weight[m++] = similarity / (1.0 + Math.abs(steady[i] - steady[now]));
        }
        int best = 0;
        for (int i = 0; i < m; i++) {
            density[i] = 0;
            for (int j = 0; j < m; j++) density[i] += support(i, j);
            if (density[i] > density[best]) best = i;
        }
        // BOWUSE2
        result.size = m - 1;
        for (int i = 1; i < m; i++) {
            int pick = 0;
            double top = density[0] - support(0, i);
            for (int j = 1; j < m; j++) {
                if (j == i) continue;
                double score = density[j] - support(j, i);
                if (score > top) {
                    top = score;
                    pick = j;
                }
            }
            result.error[i - 1] = at[pick] - at[i];
            result.mass[i - 1] = weight[i];
        }
        double ahead = k * (vx * fx + vz * fz);
        result.x = x[now] + ahead * fx + at[best] * fz;
        result.z = z[now] + ahead * fz - at[best] * fx;
    }

    private double support(int point, int sample) {
        return weight[sample] * Math.max(0, 1 - Math.abs(at[point] - at[sample]) / Ballistics.BODY_HALF_WIDTH);
    }

    /** k 帧后他脚的 {高度, 上下偏不出 half 的把握} */
    private double[] upward(int k, double half) {
        int now = n - 1;
        if (!ground[now]) {
            double v = y[now] - y[now - 1], was = now > 1 ? y[now - 1] - y[now - 2] : v;
            boolean falls = ground[now - 1] || now > 1 && ground[now - 2] || v < was;
            // 滑翔、爬梯子、浮着的不照重力走
            if (!falls) return new double[]{y[now] + v * k, 1};
            double at = y[now];
            int i = 0;
            while (i < k && !(at <= floor[now] && v < 0)) {
                v = Ballistics.nextFallVy(v);
                at += v;
                i++;
            }
            if (i == k && !(at < floor[now])) return new double[]{at, 1};
        }
        int m = 0;
        for (int i = 0; i < n; i++) if (!Double.isNaN(floor[i])) {
            at[m] = Math.max(0, y[i] - floor[i]);
            weight[m++] = 1;
        }
        if (m == 0) return new double[]{y[now], 1};
        double[] best = densest(at, weight, m, half);
        return new double[]{floor[now] + best[0], best[1]};
    }

    /** 哪个样本周围 half 以内聚得最多：{位置, 占全部的几成} */
    private static double[] densest(double[] at, double[] weight, int m, double half) {
        double best = 0, top = -1, all = 0;
        for (int i = 0; i < m; i++) {
            all += weight[i];
            double sum = 0;
            for (int j = 0; j < m; j++) sum += weight[j] * Math.max(0, 1 - Math.abs(at[i] - at[j]) / half);
            if (sum > top) {
                top = sum;
                best = at[i];
            }
        }
        double in = 0;
        for (int j = 0; j < m; j++) if (Math.abs(at[j] - best) <= half) in += weight[j];
        return new double[]{best, in / all};
    }
}
