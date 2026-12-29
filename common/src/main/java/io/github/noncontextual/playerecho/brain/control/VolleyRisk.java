package io.github.noncontextual.playerecho.brain.control;

import io.github.noncontextual.playerecho.brain.core.Vec3;

import java.util.ArrayList;
import java.util.List;

/**
 * 烟花弩齐射会不会伤到自己人（docs/SKILLS.md §4.7 CrossbowVolley 的 allyRisk 习惯）：只用看得见的信息估计。
 * 原版多重射击一发三支，偏角 0°、±10°（multishot 的 projectile_spread 10，绕射手的上方向转，ProjectileWeaponItem.shootAll）；
 * 弩射烟花速度 1.6 格 / tick（CrossbowItem.getShootingPower），斜射不加速、无重力；撞到实体或方块就炸，否则 life > lifetime 那一 tick 炸，
 * lifetime = 10 × (1 + flight_duration) + nextInt(6) + nextInt(7)（FireworkRocketEntity 构造）；爆炸伤到 5 格内（dealExplosionDamage：squaredDistanceTo ≤ 25，射手不除外）。
 * 爆点按支算（R1126 H3 / H4）：命中目标 / 第一块方块 / 寿命到三者先到；方块距离由宿主在开火那一刻射线后传入（本类不读世界）
 */
public final class VolleyRisk {
    public static final double SPREAD_DEG = 10;
    public static final double BLAST = 5;
    public static final double SPEED = 1.6;
    public static final double EYE_DROP = .15;
    /** 自己人中心到脚：线旁按中心量，爆炸按脚量（原版 distanceToSqr 是实体位置） */
    static final double HALF_HEIGHT = 0.9;

    private VolleyRisk() {}

    /** 一支烟花最早 / 最晚在第几 tick 自己炸（寿命到） */
    public static int lifeMin(int flight) {
        return 10 * (1 + flight) + 1;
    }

    public static int lifeMax(int flight) {
        return 10 * (1 + flight) + 12;
    }

    /** COMPOSE1227 */
    public static double arrival(int flight, double ticks) {
        int need = (int) Math.ceil(ticks) - lifeMin(flight);
        if (need <= 0) return 1;
        if (ticks > lifeMax(flight)) return 0;
        int n = 0;
        for (int i = 0; i < 6; i++) n += Math.clamp(7 + i - need, 0, 7);
        return n / (6.0 * 7);
    }

    /** 一支烟花最远飞多远：宿主射线的长度 */
    public static double reach(int flight) {
        return SPEED * lifeMax(flight);
    }

    public record Box(Vec3 min, Vec3 max) {
        public static Box around(Vec3 centre, double halfWidth, double halfHeight) {
            return new Box(centre.sub(new Vec3(halfWidth, halfHeight, halfWidth)), centre.add(new Vec3(halfWidth, halfHeight, halfWidth)));
        }
    }

    /** 一支烟花：起点、方向（单位向量）、在 [t0, t1] tick 之间炸（撞上东西时 t0 = t1）；hit = 撞上的是目标 */
    public record Burst(Vec3 start, Vec3 dir, double t0, double t1, boolean hit) {
        public Vec3 at(double t) {
            return start.add(dir.scale(SPEED * t));
        }
    }

    /** 位置与每 tick 速度（宿主给开火时的） */
    public record Mover(Vec3 pos, Vec3 vel) {}

    /** I2：这一支的爆点。blockHit = 宿主射线量到的第一块方块的距离（没有 / 没量为 +∞）；target 为 null = 不看目标 */
    public static Burst burstPoint(Vec3 start, Vec3 dir, Box target, int flight, double blockHit) {
        double hitT = target == null ? Double.POSITIVE_INFINITY : rayBox(start, dir, target) / SPEED;
        double stop = Math.min(hitT, blockHit / SPEED);
        int lo = lifeMin(flight), hi = lifeMax(flight);
        if (stop <= lo) return new Burst(start, dir, stop, stop, hitT <= blockHit / SPEED);
        return new Burst(start, dir, lo, Math.min(hi, stop), false);
    }

    /** 多重射击的几支方向：中间一支 + 绕 up 转 ±SPREAD_DEG */
    public static List<Vec3> spread(Vec3 dir, Vec3 up, int projectiles) {
        List<Vec3> out = new ArrayList<>(3);
        out.add(dir);
        if (projectiles > 1) {
            out.add(rotate(dir, up, Math.toRadians(SPREAD_DEG)));
            out.add(rotate(dir, up, -Math.toRadians(SPREAD_DEG)));
        }
        return out;
    }

    /**
     * 误伤权重（10-27 作者「误伤正常但调低一点」）：弹道旁的自己人记 1，某一支爆点 BLAST 格内（按速度外推到爆炸那一 tick）的记 BLAST_WEIGHT；
     * 射手本人在某一支爆点 BLAST 格内同记 BLAST_WEIGHT（R1126 H4：出膛撞墙就炸）
     */
    public static int riskWeight(List<Burst> bursts, Mover self, List<Mover> allies, double clearance) {
        int w = 0;
        if (self != null && inBlast(bursts, self)) w += BLAST_WEIGHT;
        for (Mover a : allies) {
            if (inBlast(bursts, a)) w += BLAST_WEIGHT;
            else if (onLine(bursts, a.pos.add(new Vec3(0, HALF_HEIGHT, 0)), clearance)) w++;
        }
        return w;
    }

    /** 不读世界的估计（侧移候选、单测）：目标按玩家大小的盒子，射线无遮挡，自己人不动；allies 为中心 */
    public static int riskWeight(Vec3 eye, Vec3 target, List<Vec3> allies, double clearance) {
        return riskWeight(eye, target, allies, clearance, 3, true);
    }

    public static int riskWeight(Vec3 eye, Vec3 target, List<Vec3> allies, double clearance, int projectiles, boolean explosive) {
        Vec3 to = target.sub(eye);
        double dist = to.length();
        if (dist < 1e-6) return 0;
        Vec3 dir = to.scale(1 / dist);
        if (!explosive) {
            int w = 0;
            for (Vec3 a : allies) if (nearRays(eye, dir.x(), dir.y(), dir.z(), dist, dist + ARROW_PAST, a, clearance, projectiles)) w++;
            return w;
        }
        List<Burst> bursts = bursts(eye, dir, new Vec3(0, 1, 0), Box.around(target, 0.3, HALF_HEIGHT), projectiles, 1, null);
        List<Mover> ms = new ArrayList<>(allies.size());
        for (Vec3 a : allies) ms.add(new Mover(a.sub(new Vec3(0, HALF_HEIGHT, 0)), Vec3.ZERO));
        return riskWeight(bursts, null, ms, clearance);
    }

    /** 几支烟花的爆点；blockHits 与 spread 同序（null = 不量方块） */
    public static List<Burst> bursts(Vec3 start, Vec3 dir, Vec3 up, Box target, int projectiles, int flight, double[] blockHits) {
        List<Vec3> dirs = spread(dir, up, projectiles);
        List<Burst> out = new ArrayList<>(dirs.size());
        for (int k = 0; k < dirs.size(); k++)
            out.add(burstPoint(start, dirs.get(k), target, flight, blockHits == null ? Double.POSITIVE_INFINITY : blockHits[k]));
        return out;
    }

    public static final int BLAST_WEIGHT = 2;

    /** 爆炸那段时间里离爆点 ≤ BLAST：两者都匀速，相对位置在 [t0, t1] 上取最近 */
    static boolean inBlast(List<Burst> bursts, Mover m) {
        for (Burst b : bursts) {
            Vec3 p0 = m.pos.add(m.vel.scale(b.t0)).sub(b.at(b.t0));
            Vec3 rv = m.vel.sub(b.dir.scale(SPEED));
            double span = b.t1 - b.t0, v2 = rv.x() * rv.x() + rv.y() * rv.y() + rv.z() * rv.z();
            double t = v2 < 1e-12 || span <= 0 ? 0 : Math.max(0, Math.min(span, -(p0.x() * rv.x() + p0.y() * rv.y() + p0.z() * rv.z()) / v2));
            if (p0.add(rv.scale(t)).length() <= BLAST) return true;
        }
        return false;
    }

    /** 处在某一支飞过的那一段（起点到最晚爆点）clearance 格内 */
    static boolean onLine(List<Burst> bursts, Vec3 a, double clearance) {
        for (Burst b : bursts) {
            double len = SPEED * b.t1;
            Vec3 p = a.sub(b.start);
            double t = p.x() * b.dir.x() + p.y() * b.dir.y() + p.z() * b.dir.z();
            if (t <= 0 || t > len) continue;
            if (p.sub(b.dir.scale(t)).length() <= clearance) return true;
        }
        return false;
    }

    /** 射线进盒子的距离；不进为 +∞（起点在盒子里为 0） */
    static double rayBox(Vec3 o, Vec3 d, Box b) {
        double lo = 0, hi = Double.POSITIVE_INFINITY;
        double[] os = {o.x(), o.y(), o.z()}, ds = {d.x(), d.y(), d.z()}, mn = {b.min().x(), b.min().y(), b.min().z()}, mx = {b.max().x(), b.max().y(), b.max().z()};
        for (int i = 0; i < 3; i++) {
            if (Math.abs(ds[i]) < 1e-12) {
                if (os[i] < mn[i] || os[i] > mx[i]) return Double.POSITIVE_INFINITY;
                continue;
            }
            double a = (mn[i] - os[i]) / ds[i], c = (mx[i] - os[i]) / ds[i];
            lo = Math.max(lo, Math.min(a, c));
            hi = Math.min(hi, Math.max(a, c));
            if (lo > hi) return Double.POSITIVE_INFINITY;
        }
        return lo;
    }

    /** 绕单位轴 k 转 a 弧度（Rodrigues） */
    static Vec3 rotate(Vec3 v, Vec3 k, double a) {
        double c = Math.cos(a), s = Math.sin(a), dot = v.x() * k.x() + v.y() * k.y() + v.z() * k.z();
        Vec3 cross = new Vec3(k.y() * v.z() - k.z() * v.y(), k.z() * v.x() - k.x() * v.z(), k.x() * v.y() - k.y() * v.x());
        return v.scale(c).add(cross.scale(s)).add(k.scale(dot * (1 - c)));
    }

    /** 箭（不炸）：处在几支弹道 clearance 格内，弹道只算到目标 */
    /** 多重射击两侧的箭偏开 SPREAD_DEG、碰不到目标，飞过目标后再查这么多格（12-01 乱战录像：弩误伤 8 次里 6 次在目标身后 1–4 格、偏开 1.5–3.5 格） */
    static final double ARROW_PAST = 4;

    /** 中间那支查到 len，两侧的查到 sideLen */
    private static boolean nearRays(Vec3 eye, double ux, double uy, double uz, double len, double sideLen, Vec3 a, double clearance, int projectiles) {
        int side = projectiles > 1 ? 1 : 0;
        for (int k = -side; k <= side; k++) {
            double r = Math.toRadians(SPREAD_DEG * k), c = Math.cos(r), s = Math.sin(r);
            // 绕竖直轴转：偏角只在水平面上
            double rx = ux * c - uz * s, rz = ux * s + uz * c;
            double px = a.x() - eye.x(), py = a.y() - eye.y(), pz = a.z() - eye.z();
            double t = px * rx + py * uy + pz * rz;
            if (t <= 0 || t > (k == 0 ? len : sideLen)) continue;
            double lx = px - t * rx, ly = py - t * uy, lz = pz - t * rz;
            if (lx * lx + ly * ly + lz * lz <= clearance * clearance) return true;
        }
        return false;
    }

    /** 有 n 名自己人在险时这一发照射的概率：tolerance（0 = 从不冒险，1 = 不管）的 n 次方 */
    public static double fireChance(double tolerance, int n) {
        return n <= 0 ? 1 : Math.pow(Math.max(0, Math.min(1, tolerance)), n);
    }
}
