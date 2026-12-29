package io.github.noncontextual.playerecho.brain.control.nav;

import io.github.noncontextual.playerecho.brain.control.route.Primitives;

/**
 * 按键前的身体扫掠检查（docs/AC.md AC-IDLE-11，0.7.3）：落点检查只看目标点、路径只看格子，身体实际扫过的范围没人管——
 * 跟着路径疾跑转弯、被 AimModel 的转头延迟带偏时，身体中心偏出格中线 0.2–0.3 格，0.6 宽的碰撞箱就擦进隔壁的仙人掌 / 浆果丛。
 * 这里按原版地面运动预测"按这组键 1 tick 再松开滑到停"的碰撞箱轨迹：碰到 AVOID 格就换一组不碰、方向最接近原意的键（或不按，或刹车）。
 * 只在地面上用；只改移动键。
 */
public final class BodySweep {
    /** 碰撞箱半宽、余量、高 */
    static final double HALF = 0.3, MARGIN = 0.03, HEIGHT = 1.8;
    /** 地面：方块滑度 0.6 × 0.91；LivingEntity.travel 的地面加速度 = 移动速度 × 0.216 / 0.6³ = 移动速度（走 0.1，疾跑 0.13） */
    static final double FRICTION = 0.546, WALK = 0.1, SPRINT = 0.13;
    /** 客户端输入 × 0.98（ClientPlayerEntity）；潜行 × sneakingSpeed（默认 0.3）由调用方给 */
    static final double INPUT = 0.98;
    /** 预测 tick 数：疾跑速度松键后 8 tick 剩 0.28 × 0.546⁸ ≈ 0.002 格 / tick */
    static final int HORIZON = 8;
    /** 换键时方向至少要这么接近原意（余弦），否则宁可不按 */
    static final double KEEP = 0.3;
    /** 碰到 AVOID 一 tick 折成的代价（tick）：压过回程代价与方向偏离，保持「先少碰、再回程、再看方向」（melee_edge_1207 §2.2，C1） */
    static final double HIT = 1000;
    /** 「不按」的方向偏离代价：比任何一组方向键的 1 − cos（≤ 2）都大，碰得一样多时不选它 */
    static final double NONE_TURN = 3;

    private BodySweep() {}

    // SIDESTEP1228
    public static int movementToward(double dx, double dz, double fx, double fz) {
        double len = Math.hypot(dx, dz);
        if (len < 1e-6) return pack(0, 0);
        double f = (dx * fx + dz * fz) / len, s = (dx * fz - dz * fx) / len;
        return pack(f > 0.383 ? 1 : f < -0.383 ? -1 : 0, s > 0.383 ? 1 : s < -0.383 ? -1 : 0);
    }

    public static double acceleration(int forward, boolean sprint, double moveK) {
        return INPUT * moveK * (sprint && forward > 0 ? SPRINT : WALK);
    }

    /** 打包键位：(forward + 1) × 3 + (strafe + 1) */
    public static int pack(int forward, int strafe) {
        return (forward + 1) * 3 + strafe + 1;
    }

    public static int forward(int packed) {
        return packed / 3 - 1;
    }

    public static int strafe(int packed) {
        return packed % 3 - 1;
    }

    /**
     * (x, y, z) 脚的位置，(vx, vz) 当前水平速度（上一 tick 摩擦之后），yaw 本 tick 的朝向（度，原版约定），sprint = 本 tick 疾跑（按 W 时生效），
     * moveK = 潜行 / 用物品的输入系数（1 = 不减），fwd / str = 想按的键（−1 / 0 / 1；strafe 正 = A）。返回打包的键位
     */
    public static int filter(BlockGrid g, double x, double y, double z, double vx, double vz, float yaw, boolean sprint, double moveK, int fwd, int str) {
        return filter(g, x, y, z, vx, vz, yaw, sprint, moveK, fwd, str, Double.NaN, 0);
    }

    /**
     * 同上，另算落差的回程代价（melee_edge_1207 §2.2）：holdY = 要守的脚下格高（NaN = 不算，调用方在 leg ≠ FREE 时也传 NaN），
     * maxFallWater 同 EdgeSupport.dropDepth
     */
    public static int filter(BlockGrid g, double x, double y, double z, double vx, double vz, float yaw, boolean sprint, double moveK, int fwd, int str,
                             double holdY, int maxFallWater) {
        int want = pack(fwd, str);
        boolean hold = !Double.isNaN(holdY);
        // 停止距离 ≈ (速度 + 加速度) / (1 − 0.546) 内加上半宽没有 AVOID 格（守高度时还要没有 ≥ 2 格的落差）就不算：绝大多数 tick 在这里返回
        double reach = HALF + MARGIN + 0.15 + (Math.hypot(vx, vz) + SPRINT) / (1 - FRICTION);
        if (!near(g, x, y, z, reach) && !(hold && dropNear(g, x, y, z, reach, maxFallWater))) return want;
        double rad = Math.toRadians(yaw), fx = -Math.sin(rad), fz = Math.cos(rad);
        int[] drop = hold ? new int[1] : null;
        int wantHits = overlaps(g, x, y, z, vx, vz, fx, fz, sprint, moveK, fwd, str, maxFallWater, drop);
        double wantClimb = hold ? climb(drop[0], y, holdY) : 0;
        if (wantHits == 0 && wantClimb == 0) return want;
        // 原意的世界方向（没按键 = 原意是停下：方向取当前速度的反向，即刹车）
        double wx = fwd * fx + str * fz, wz = fwd * fz - str * fx;
        if (fwd == 0 && str == 0) {
            wx = -vx;
            wz = -vz;
        }
        double wl = Math.hypot(wx, wz);
        // U(k) = −hits × HIT − climb − 方向偏离；原意碰到 AVOID 时不参选（只有回程代价时参选）
        int none = pack(0, 0), best = -1, bestHits = Integer.MAX_VALUE;
        double bestCost = Double.POSITIVE_INFINITY, bestScore = Double.NEGATIVE_INFINITY, bestClimb = 0, noneClimb = 0;
        boolean noneSafe = false;
        for (int f = -1; f <= 1; f++) for (int s = -1; s <= 1; s++) {
            int k = pack(f, s), hits;
            double cl;
            if (k == want) {
                if (wantHits > 0) continue;
                hits = 0;
                cl = wantClimb;
            } else {
                if (hold) drop[0] = 0;
                hits = overlaps(g, x, y, z, vx, vz, fx, fz, sprint, moveK, f, s, maxFallWater, drop);
                cl = hold ? climb(drop[0], y, holdY) : 0;
            }
            double score;
            if (k == none) {
                noneSafe = hits == 0;
                noneClimb = cl;
                score = 1 - NONE_TURN;
            } else {
                double cx = f * fx + s * fz, cz = f * fz - s * fx;
                score = wl < 1e-9 ? 0 : (cx * wx + cz * wz) / (Math.hypot(cx, cz) * wl);
            }
            double cost = hits * HIT + cl + (1 - score);
            if (cost < bestCost) {
                best = k;
                bestCost = cost;
                bestHits = hits;
                bestScore = score;
                bestClimb = cl;
            }
        }
        if (best == none) return none;
        if (bestHits == 0 && bestScore >= KEEP) return best;
        if (noneSafe && noneClimb <= bestClimb) return none;
        // 不按也会滑进去：取碰得最少的（刹车），一样多取方向最接近原意的
        return best < 0 ? none : best;
    }

    /** 落到 depth 格下面再回到 holdY 的代价（tick）：高 1 格直接跳回不收；摔不到底按碰一次 AVOID 算（melee_edge_1207 §2.2） */
    static double climb(int depth, double y, double holdY) {
        if (depth == 0) return 0;
        if (depth == EdgeSupport.BOTTOMLESS) return HIT;
        return Math.max(0, holdY - (floor(y + 0.01) - depth) - 1) * Primitives.pillarStep(0);
    }

    /** 按 (f, s) 1 tick 再松开滑 HORIZON − 1 tick：碰撞箱碰到 AVOID 格的 tick 数 */
    static int overlaps(BlockGrid g, double x, double y, double z, double vx, double vz, double fx, double fz, boolean sprint, double moveK, int f, int s) {
        return overlaps(g, x, y, z, vx, vz, fx, fz, sprint, moveK, f, s, 0, null);
    }

    /**
     * 同上；drop != null 时 drop[0] = 轨迹上第一个碰撞箱四角都没有 ≤ 1 格支撑的点上四角里最浅的落差（EdgeSupport.dropDepth），没有不改
     * （melee_edge_1207 §2.2）
     */
    static int overlaps(BlockGrid g, double x, double y, double z, double vx, double vz, double fx, double fz, boolean sprint, double moveK, int f, int s,
                        int maxFallWater, int[] drop) {
        double ax = 0, az = 0;
        if (f != 0 || s != 0) {
            // 方向单位化（applyDirectionalMovementSpeedFactors 让斜向长度也是 1）× 0.98 × 系数 × 移动速度
            double ix = f * fx + s * fz, iz = f * fz - s * fx, l = Math.hypot(ix, iz);
            double a = acceleration(f, sprint, moveK) / l;
            ax = ix * a;
            az = iz * a;
        }
        int hits = 0;
        double px = x, pz = z, ux = vx + ax, uz = vz + az;
        // 起点脚下那一层碰撞箱已压着的格不算（N26：站上岩浆块后每组键都"碰到"脚下那块，最少的是不按，兵蹲在上面不走；同 MoveGuard 的起点豁免，只豁免脚下那层）
        int[] under = {floor(x - HALF - MARGIN), floor(x + HALF + MARGIN), floor(z - HALF - MARGIN), floor(z + HALF + MARGIN), floor(y + 0.01) - 1};
        for (int t = 0; t < HORIZON; t++) {
            // 原版 1.21.2 起方块碰撞沿这一 tick 的移动路径算：查前后两个位置之间整段扫过的范围，斜着擦过格角也算
            double qx = px, qz = pz;
            px += ux;
            pz += uz;
            if (touches(g, Math.min(qx, px), Math.max(qx, px), y, Math.min(qz, pz), Math.max(qz, pz), under)) hits++;
            if (drop != null && drop[0] == 0 && !EdgeSupport.supportedAt(g, px, under[4] + 1, pz, 1, maxFallWater))
                drop[0] = cornerDepth(g, px, under[4] + 1, pz, maxFallWater);
            ux *= FRICTION;
            uz *= FRICTION;
            if (Math.abs(ux) + Math.abs(uz) < 1e-3) break;
        }
        return hits;
    }

    /**
     * 脚从 [xa, xb] × [za, zb] 里扫过时碰撞箱（加余量）的外包盒碰到 AVOID；skip = {x0, x1, z0, z1, y}：这一层这一片的格不算（起点脚下已压着的），null = 不豁免
     */
    static boolean touches(BlockGrid g, double xa, double xb, double y, double za, double zb, int[] skip) {
        int x0 = floor(xa - HALF - MARGIN), x1 = floor(xb + HALF + MARGIN), z0 = floor(za - HALF - MARGIN), z1 = floor(zb + HALF + MARGIN);
        int y0 = floor(y + 0.01) - 1, y1 = floor(y + HEIGHT);
        for (int bx = x0; bx <= x1; bx++) for (int bz = z0; bz <= z1; bz++) for (int by = y0; by <= y1; by++) {
            if (skip != null && by == skip[4] && bx >= skip[0] && bx <= skip[1] && bz >= skip[2] && bz <= skip[3]) continue;
            if (Cell.has(g.cell(bx, by, bz), Cell.AVOID)) return true;
        }
        return false;
    }

    /** 碰撞箱中心在 (x, z) 时四角所在列里最浅的落差 */
    static int cornerDepth(BlockGrid g, double x, int y, double z, int maxFallWater) {
        double e = 1e-4;
        int d = EdgeSupport.BOTTOMLESS;
        for (double cx : new double[]{x - HALF + e, x + HALF - e})
            for (double cz : new double[]{z - HALF + e, z + HALF - e}) d = Math.min(d, EdgeSupport.dropDepth(g, floor(cx), y, floor(cz), maxFallWater));
        return d;
    }

    /** reach 方框内脚高那一层有没有 ≥ 2 格落差的列（melee_edge_1207 §3 早退） */
    private static boolean dropNear(BlockGrid g, double x, double y, double z, double reach, int maxFallWater) {
        int x0 = floor(x - reach), x1 = floor(x + reach), z0 = floor(z - reach), z1 = floor(z + reach), fy = floor(y + 0.01);
        for (int bx = x0; bx <= x1; bx++) for (int bz = z0; bz <= z1; bz++) if (EdgeSupport.dropDepth(g, bx, fy, bz, maxFallWater) >= 2) return true;
        return false;
    }

    private static boolean near(BlockGrid g, double x, double y, double z, double reach) {
        int x0 = floor(x - reach), x1 = floor(x + reach), z0 = floor(z - reach), z1 = floor(z + reach);
        int y0 = floor(y + 0.01) - 1, y1 = floor(y + HEIGHT);
        for (int bx = x0; bx <= x1; bx++) for (int bz = z0; bz <= z1; bz++) for (int by = y0; by <= y1; by++) {
            if (Cell.has(g.cell(bx, by, bz), Cell.AVOID)) return true;
        }
        return false;
    }

    private static int floor(double v) {
        int i = (int) v;
        return v < i ? i - 1 : i;
    }
}
