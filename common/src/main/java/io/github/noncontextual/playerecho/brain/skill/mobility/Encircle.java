package io.github.noncontextual.playerecho.brain.skill.mobility;

import io.github.noncontextual.playerecho.brain.core.Angles;

import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Vec3;

/**
 * 人多时包围（TODO 4l，docs/COLLAB.md §12）：在追同一目标的自己人 + 我 ≥ minSide 且多于它身边的敌人时开始一段包围。
 * 一段开头每兵掷一次签：到达顺序 k（在追的队友里离它比我近的人数）= 0 的照旧直追；k ≥ 1 的以概率 use 去占 slotFor(k, n) 的方位
 * （与目标平滑后的朝向的夹角），再以概率 hold 决定到了方位点停住等（占位）还是到了方位附近直接冲。在它前面时 front() 为真，
 * 宿主据此让近战偏好疾跑击退，把它往后面的人群里打。不占优返回 null（照常追）。纯 Java，只用看得见的信息；每 tick 几次乘加。
 */
public final class Encircle {
    /**
     * minSide：我方（含我）至少几人；ring：方位点离它多远；wide：绕行时的圆弧半径；slotTol：到方位点多近算到了；
     * chargeCos：冲的兵离方位夹角多小就冲（cos 45°）；arcStep：绕行时一次朝目标方位转多少（弧度）；grace：占优断开多少 tick 才结束这一段；
     * fleeSpeed：目标看到的速度至少多快才按速度方向定"前"；lead：方位点按目标速度最多外推几 tick；front：沿目标朝向在它前面多少格算到了前面；
     * holdMax：占位最多等多少 tick（它不过来就冲上去，不在外圈站一整场）；turn：目标朝向每 tick 的平滑系数
     */
    public record Params(int minSide, double ring, double wide, double slotTol, double chargeCos, double arcStep, int grace,
                         double fleeSpeed, int lead, double front, int holdMax, double turn) {
        public static final Params DEFAULT = new Params(3, 3.5, 5.0, 1.5, Math.cos(Math.toRadians(45)), Math.toRadians(60), 40, 0.15, 40, 1.5, 60, 0.1);
    }

    /**
     * 第 k 个到的兵的方位（度，0 = 目标前方，正 = 它的左侧），n = 我数到的追兵总数（含我）：以后方（直追的 k = 0）为起点把圆 n 等分，
     * 其余 n − 1 个方位按离前方近到远排（同样近时左侧先），k − 1 取第几个；k 超出时循环。n = 4 时是前、左、右，n = 6 时是前、左 60°、右 60°、
     * 左后 120°、右后 120°：人多时后面也有人，它掉头往回跑也迎面有人
     */
    static double slotFor(int k, int n) {
        int m = Math.max(2, n) - 1;
        double step = 360.0 / (m + 1);
        Double[] at = new Double[m];
        for (int j = 1; j <= m; j++) {
            double a = ((180 + j * step + 180) % 360 + 360) % 360 - 180;
            at[j - 1] = Math.abs(a) < 1e-9 ? 0 : a;
        }
        java.util.Arrays.sort(at, (x, y) -> Math.abs(x) != Math.abs(y) ? Double.compare(Math.abs(x), Math.abs(y)) : Double.compare(y, x));
        return at[(k - 1) % m];
    }

    /** 同下，不给朝向：圈的转角按各人当前方位拟合 */
    public static double[] assign(int[] ids, double[] xs, double[] zs, double tx, double tz) {
        return assign(ids, xs, zs, tx, tz, 0, 0);
    }

    /**
     * 方位分配（AC-ENC-5）：同一时刻看到的追兵（含我）ids / xs / zs、目标 (tx, tz)、它的朝向 (hx, hz)（全 0 = 不知道）；返回与输入同序的
     * 世界方位角（度，atan2(z, x)），离它最近的那名（同距 id 小的）为 NaN（照旧直追，它的方位仍占一格）。一圈 n 个间隔 360°/n 的方位：
     * 知道朝向时其中一个正对它前方，否则整圈转到与各人当前方位差的平均为 0 的位置；人按绕它的方位角排序（同角 id 小的在前），
     * 按这个循环顺序对位，取总转角最小的那种对法（同分取移位最小）。两两不同、不改先后顺序；只用输入，谁来算都一样；O(n²)，n ≤ 12
     */
    public static double[] assign(int[] ids, double[] xs, double[] zs, double tx, double tz, double hx, double hz) {
        int n = ids.length;
        double[] out = new double[n];
        java.util.Arrays.fill(out, Double.NaN);
        if (n < 2) return out;
        int k0 = 0;
        double[] phi = new double[n];
        Integer[] who = new Integer[n];
        for (int i = 0; i < n; i++) {
            phi[i] = Math.toDegrees(Math.atan2(zs[i] - tz, xs[i] - tx));
            who[i] = i;
            double di = Math.hypot(xs[i] - tx, zs[i] - tz), d0 = Math.hypot(xs[k0] - tx, zs[k0] - tz);
            if (i > 0 && (di < d0 - 1e-9 || Math.abs(di - d0) <= 1e-9 && ids[i] < ids[k0])) k0 = i;
        }
        java.util.Arrays.sort(who, (a, b) -> phi[a] != phi[b] ? Double.compare(phi[a], phi[b]) : Integer.compare(ids[a], ids[b]));
        double step = 360.0 / n, theta;
        if (Math.hypot(hx, hz) > 1e-9) {
            theta = Math.toDegrees(Math.atan2(hz, hx));
        } else {
            // 不知道朝向：在最大空当处剪开成一条线，第 j 个人配 θ + j·step，θ 取各人方位差的平均
            int cut = 0;
            double gap = -1;
            for (int j = 0; j < n; j++) {
                double g = j == n - 1 ? phi[who[0]] + 360 - phi[who[j]] : phi[who[j + 1]] - phi[who[j]];
                if (g > gap + 1e-9) {
                    gap = g;
                    cut = (j + 1) % n;
                }
            }
            double sum = 0, base = phi[who[cut]];
            for (int j = 0; j < n; j++) {
                double a = phi[who[(cut + j) % n]];
                while (a < base - 1e-9) a += 360;
                sum += a - j * step;
            }
            theta = sum / n;
        }
        boolean known = Math.hypot(hx, hz) > 1e-9;
        // 知道朝向：最近那名直追、不占格，其余 m 人对 layout(m)（相对朝向）；不知道：n 人对均匀一圈（最近那名分到的那格空着）
        int m = known ? n - 1 : n;
        Integer[] line = new Integer[m];
        for (int j = 0, q = 0; j < n; j++) if (!known || who[j] != k0) line[q++] = who[j];
        double[] ring = new double[m];
        if (known) {
            double[] lay = layout(m);
            for (int j = 0; j < m; j++) ring[j] = Angles.wrap(theta + lay[j]);
        } else {
            for (int j = 0; j < m; j++) ring[j] = Angles.wrap(theta + j * step);
        }
        java.util.Arrays.sort(ring);
        // 圈上的方位按角度排好，与按方位角排好的人循环对位，挑总转角最小的移位
        int best = 0;
        double bestCost = Double.MAX_VALUE;
        for (int sh = 0; sh < m; sh++) {
            double c = 0;
            for (int j = 0; j < m; j++) c += Math.abs(Angles.wrap(phi[line[j]] - ring[(j + sh) % m]));
            if (c < bestCost - 1e-9) {
                bestCost = c;
                best = sh;
            }
        }
        for (int j = 0; j < m; j++) if (line[j] != k0) out[line[j]] = ring[(j + best) % m];
        return out;
    }

    /** 占方位的 m 人相对它朝向的方位（度）：先两侧 ±80°（它走着时侧面跟得住：前进 0.2 + 横向 0.19 &lt; 疾跑 0.28），再正前、两侧后 ±145°、±40°、±115°…… */
    static final double[] LAYOUT = {-80, 80, 0, -145, 145, -40, 40, -115, 115, -20, 20, -165, 165, -60, 60, -100, 100};

    static double[] layout(int m) {
        double[] out = new double[m];
        for (int j = 0; j < m; j++) out[j] = j < LAYOUT.length ? LAYOUT[j] : (j * 137.5) % 360 - 180;
        java.util.Arrays.sort(out);
        return out;
    }

    private final Params p;
    private int episodeTarget = -1;
    private long lastOn = Long.MIN_VALUE / 2;
    private boolean active, flank, hold, front, passing, holding, waiting, contact, world, out, mateBeyond = true;
    private int flashLeft = 10;
    private double slot, smoothX = Double.NaN, smoothZ = Double.NaN, lastSlotDeg = Double.NaN;
    private long holdSince = Long.MIN_VALUE;
    private int rolls, flanks;

    public Encircle(Params p) {
        this.p = p;
    }

    /** 在它前面（按它平滑后的朝向）：近战偏好疾跑击退 */
    public boolean front() {
        return front;
    }

    /** 正在绕向方位（还够不着，或交上手后离方位还远）：宿主不进近战段、不留暴击，按追击步态赶路 */
    public boolean passing() {
        return passing;
    }

    /** 占位的兵到了方位点：原地看着它等它进触及 */
    public boolean holding() {
        return holding;
    }

    /** 在它前面、它在闪红：看着它等闪完再打（AC-ENC-7） */
    public boolean waiting() {
        return waiting;
    }

    /** 一段包围里我打它的击退方向上没有队友：别把它往没人的地方打（AC-ENC-8） */
    public boolean out() {
        return out;
    }

    /**
     * 前面的兵等闪红只等到看到的还剩这么多 tick：看到的画面晚 3–10 tick（AC-B1-10），看到的闪红剩 4 tick 时实际多半已闪完、
     * 挨打又会给击退了；等看到闪完再挥，它已经从身边过去（0.7.8 调试）
     */
    static final int FLASH_LEAD = 4;
    /** 冲的兵冲向的点离它多远（格，触及 3 以内） */
    static final double CHARGE_RING = 2.2;

    /** 宿主每 tick 给：我 → 它的方向越过它 ±60°、8 格内有队友（AC-ENC-8） */
    public void mateBeyond(boolean b) {
        mateBeyond = b;
    }

    /** 这一段在占方位 */
    public boolean flanking() {
        return active && flank;
    }

    /** 本段方位（度，相对它的朝向）；不占方位时 NaN */
    public double slot() {
        return flanking() ? slot : Double.NaN;
    }

    /** 上一次算出的方位的世界方位角（度，atan2(z, x)；测试 / 统计） */
    public double slotBearing() {
        return flanking() ? lastSlotDeg : Double.NaN;
    }

    /** 它平滑后的朝向（世界方位角，度；测试 / 统计） */
    public double headingDeg() {
        return Double.isNaN(smoothX) ? Double.NaN : Math.toDegrees(Math.atan2(smoothZ, smoothX));
    }

    /** 交上手了（这一段里见过它受伤闪红） */
    public boolean contact() {
        return contact;
    }

    public int rolls() {
        return rolls;
    }

    public int flanks() {
        return flanks;
    }

    public void reset() {
        episodeTarget = -1;
        lastOn = Long.MIN_VALUE / 2;
        active = flank = hold = front = passing = holding = waiting = out = false;
        smoothX = smoothZ = Double.NaN;
    }

    /** 人数占优：在追的队友 + 我 ≥ minSide，且多于它身边的敌人（含它自己） */
    public boolean outnumber(int chasers, int enemies) {
        return chasers + 1 >= p.minSide() && chasers + 1 > enemies;
    }

    /**
     * 每 tick（宿主近战段，目标看得见时）。target / vel = 目标看到的位置与每 tick 位移；chasers = 在追它的队友数（不含我），
     * closer = 其中离它比我近的人数，group = 这些队友看到的位置的平均（没有为 null）；enemies = 它身边的敌人数（含它）；
     * inReach = 它此刻在我的触及内且看得见；hurt = 看得见它此刻在受伤闪红（有人打中了它）；use / holdP = 本兵占方位、占位的概率（已含熟练度、截到 [0, 1]）。
     * 返回这一 tick 该走去的点（方位点、绕行中间点或它本身）；照旧追返回 null
     */
    public Vec3 update(long tick, int targetId, Vec3 self, Vec3 target, Vec3 vel, int chasers, int closer, Vec3 group, int enemies,
                       boolean inReach, boolean hurt, double use, double holdP, Rng rng) {
        world = false;
        return step(tick, targetId, self, target, vel, chasers, closer < 1 ? Double.NaN : slotFor(closer, chasers + 1), group, enemies, inReach, hurt, use, holdP, rng);
    }

    /**
     * 同上，方位由宿主按 assign 分好（AC-ENC-5）：assigned = 我分到的世界方位角（度，atan2(z, x)），NaN = 我是最近的那名（照旧直追）。
     * 一段里占不占方位只掷一次；分到的方位变了（各兵按同一份录像带数据重分）就跟着换，我变成最近的那名时保留原方位
     */
    public Vec3 updateAssigned(long tick, int targetId, Vec3 self, Vec3 target, Vec3 vel, int chasers, double assigned, Vec3 group, int enemies,
                               boolean inReach, boolean hurt, double use, double holdP, Rng rng) {
        world = true;
        return step(tick, targetId, self, target, vel, chasers, assigned, group, enemies, inReach, hurt, use, holdP, rng);
    }

    private Vec3 step(long tick, int targetId, Vec3 self, Vec3 target, Vec3 vel, int chasers, double assigned, Vec3 group, int enemies,
                      boolean inReach, boolean hurt, double use, double holdP, Rng rng) {
        if (targetId != episodeTarget) {
            reset();
            episodeTarget = targetId;
        }
        boolean on = outnumber(chasers, enemies);
        if (on) lastOn = tick;
        if (active && tick - lastOn > p.grace()) active = flank = false;
        front = passing = holding = waiting = out = false;
        double[] h = heading(self, target, vel, group), raw = h;
        if (h != null) {
            // 朝向平滑（看到的速度每 tick 抖、它拐弯也要几 tick 才看清）：方位跟着它的逃跑方向转，但不逐 tick 跳
            if (Double.isNaN(smoothX) || !active) {
                smoothX = h[0];
                smoothZ = h[1];
            } else {
                double ax = smoothX + p.turn() * (h[0] - smoothX), az = smoothZ + p.turn() * (h[1] - smoothZ), a = Math.hypot(ax, az);
                if (a > 1e-6) {
                    smoothX = ax / a;
                    smoothZ = az / a;
                }
            }
            h = new double[]{smoothX, smoothZ};
        }
        // 一段只在追它时开始（它看得见地在动）：站着被围打的交给 5b 软上限的外圈等待（COLLAB §2.3），两套走位不叠
        if (!active && on && Math.hypot(vel.x(), vel.z()) >= p.fleeSpeed()) {
            active = true;
            rolls++;
            flank = (world || !Double.isNaN(assigned)) && h != null && rng.nextDouble() < use;
            if (flank) {
                flanks++;
                slot = assigned;
                hold = rng.nextDouble() < holdP;
                holdSince = Long.MIN_VALUE;
                contact = false;
            }
        }
        out = active && flank && !mateBeyond;
        if (!active || !flank || h == null) return null;
        // 世界方位模式：这一刻没分到方位（我是最近的那名，或名单里还没有我）就照旧直追，分到了再去
        if (world && Double.isNaN(assigned)) return null;
        if (!Double.isNaN(assigned)) slot = assigned;
        if (hurt) contact = true;
        // 方位方向：分配给的世界方位角（AC-ENC-5），或朝向逆时针转 slot 度（MC 的 x / z 平面里"左" = 朝向 (hx, hz) 转到 (hz, −hx)）
        double r = Math.toRadians(slot), c = Math.cos(r), sn = Math.sin(r);
        double sx = world ? c : h[0] * c + h[1] * sn, sz = world ? sn : h[1] * c - h[0] * sn;
        lastSlotDeg = Math.toDegrees(Math.atan2(sz, sx));
        double vx = vel.x(), vz = vel.z(), v = Math.hypot(vx, vz);
        double mx = self.x() - target.x(), mz = self.z() - target.z(), md = Math.hypot(mx, mz);
        // 按它的速度外推到我大概能赶到的时刻：我疾跑 0.28 减去它离我而去的分量（在它身后追时只快 0.08，要外推得远），最多 lead tick
        double away = md < 1e-6 ? 0 : -(vx * mx + vz * mz) / md;
        double t = v > 0 ? Math.min(p.lead(), md / Math.max(0.05, 0.28 - away)) : 0;
        double cx = target.x() + vx * t, cz = target.z() + vz * t;
        double cos = md < 1e-6 ? 1 : (mx * sx + mz * sz) / md;
        // front 按此刻看到的速度方向（AC-ENC-7）：平滑朝向一 tick 只转 0.1，它迎面拐过来时要约 20 tick 才算到；没在动时 raw 就是背离人群的方向
        double fx = v >= p.fleeSpeed() ? raw[0] : h[0], fz = v >= p.fleeSpeed() ? raw[1] : h[1];
        double along = mx * fx + mz * fz;
        front = along > p.front() && along >= md * p.chargeCos();
        // 还没人打中它（没见它闪红）时进了触及就打：第一下不比直追晚。交上手之后够得着也先绕到自己的方位（夹角 ≤ 45°）再打：
        // 在哪够着就在哪打，人就全粘在它身后（AC-ENC-2 调试：不这样时 5 名占方位的兵离它约 4 格、只有 4–25% 的 tick 在方位 45° 内）
        // 前面的兵：它正在闪红（别人刚打中，原版这 10 tick 再打不给击退）就看着它等闪完再打，不白挥一下清掉自己的冷却（AC-ENC-7）
        if (inReach && front && hurt && flashLeft > FLASH_LEAD) {
            waiting = true;
            return null;
        }
        if (inReach && (!contact || cos >= p.chargeCos())) return target;
        Vec3 slotPt = new Vec3(cx + sx * p.ring(), target.y(), cz + sz * p.ring());
        if (cos >= Math.cos(p.arcStep())) {
            // 冲的兵：冲向它在我这一侧、触及以内的点（随它的速度往前推），不冲它的中心——冲中心的人在它走的时候都落到它身后（AC-ENC-9）
            if (!hold && cos >= p.chargeCos()) return new Vec3(cx + sx * CHARGE_RING, target.y(), cz + sz * CHARGE_RING);
            if (hold && Math.hypot(self.x() - slotPt.x(), self.z() - slotPt.z()) <= p.slotTol()) {
                if (holdSince == Long.MIN_VALUE) holdSince = tick;
                if (tick - holdSince < p.holdMax()) {
                    holding = true;
                    return null;
                }
                hold = false;
                return target;
            }
            passing = true;
            return slotPt;
        }
        // 离方位 > arcStep：沿圆弧从我现在的方位朝目标方位转 arcStep，不直线穿过它
        double my = Math.atan2(mz, mx), want = Math.atan2(sz, sx);
        double d = Math.atan2(Math.sin(want - my), Math.cos(want - my));
        double w = my + Math.copySign(p.arcStep(), d);
        passing = true;
        return new Vec3(cx + Math.cos(w) * p.wide(), target.y(), cz + Math.sin(w) * p.wide());
    }

    /** 目标的朝向：看到的速度够快时取速度方向，否则取追兵平均位置 → 它（背离人群一侧算前）；都退化时 null */
    private double[] heading(Vec3 self, Vec3 target, Vec3 vel, Vec3 group) {
        double vx = vel.x(), vz = vel.z(), v = Math.hypot(vx, vz);
        if (v >= p.fleeSpeed()) return new double[]{vx / v, vz / v};
        Vec3 from = group != null ? group : self;
        double ax = target.x() - from.x(), az = target.z() - from.z(), a = Math.hypot(ax, az);
        if (a < 1e-6) {
            ax = target.x() - self.x();
            az = target.z() - self.z();
            a = Math.hypot(ax, az);
        }
        return a < 1e-6 ? null : new double[]{ax / a, az / a};
    }
}
