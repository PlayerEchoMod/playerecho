package io.github.noncontextual.playerecho.brain.control.nav;

import java.util.function.Predicate;

/**
 * 公用"往哪退"（first_principles_1104 D1 / S2-1）：真人后退前知道身后是什么，撞墙就斜着退或侧移。
 * 在远离方向 ±90° 内按 STEP 度采样（0、+STEP、−STEP、+2·STEP……），要求前方 AHEAD 格身体扫掠可走（碰撞箱四角在脚、头两层都能容身、不是关着的门）、
 * 不落崖（EdgeSupport.cliffAhead，同走位按键的判定）、身体中心途经的格脚下不是危险方块（岩浆、岩浆块这类 AVOID；起点那格不算；碰撞箱四角碰到的 AVOID 格由脚 / 头两层的容身检查拦）。全堵返回 null，调用方改横移。
 * 活路（pvp_092b E4，作者 11-11「尽量走活路」）：过了上面检查的候选里取 分 = min(畅通距离, RUN) × (0.5 + 0.5 cos 偏角) 最高者，畅通距离 = 沿这一方向
 * 按同样的逐步检查（扫掠、危险格、每一步脚下有支撑）能走多远，最多 RUN 格；同分取采样顺序在前的（空旷平地全都 RUN → 仍是夹角最小者，同改前）。
 * 最高分的畅通 &lt; POCKET 而别的候选有 ≥ ESCAPE 的：改取那些里分最高的（死胡同 / 墙角里宁可侧着走出去）。
 * 纯函数，只读网格，不抽随机数。
 */
public final class RetreatDir {
    /** 采样角步（度）与最大偏角 */
    static final int STEP = 15, SPAN = 90;
    /** 前方要能走的距离（格，设计"前方 2 格"） */
    static final double AHEAD = 2.0;
    /** 畅通距离量到多远；死胡同线与可走出线（格，E4 设计值） */
    static final double RUN = 8, POCKET = 3, ESCAPE = 5;
    /** 扫掠采样间距（格）：小于碰撞箱宽 0.6 的一半，四角跨不过一整格 */
    static final double STRIDE = 0.25;
    /** 碰撞箱半宽减一点：贴墙站时（中心离墙正好 0.3）四角不算进墙那一格 */
    static final double HALF = EdgeSupport.HALF - 1e-3;

    /** up = 1：脚这一层四面都堵、按跳上一格以后的那一层量的（R1126 H6 / H5：浮在一格深水里、四面是 1 格岸），跑的时候要跳上去 */
    public record Dir(double x, double z, int up) {
    }

    private RetreatDir() {}

    /**
     * (x, y, z) 脚的位置，(awayX, awayZ) 远离对手的水平向量（不必单位化），maxFall / maxFallWater 同寻路参数。
     * @return 单位方向；远离向量为零或全堵返回 null
     */
    public static Dir pick(BlockGrid g, double x, double y, double z, double awayX, double awayZ, int maxFall, int maxFallWater) {
        return pick(g, x, y, z, awayX, awayZ, maxFall, maxFallWater, d -> true);
    }

    /** 同上，另排除 ok 为假的候选（StepAtom 的被封方向）；采样顺序不变 */
    public static Dir pick(BlockGrid g, double x, double y, double z, double awayX, double awayZ, int maxFall, int maxFallWater, Predicate<Dir> ok) {
        double len = Math.hypot(awayX, awayZ);
        if (len < 1e-9) return null;
        double ax = awayX / len, az = awayZ / len;
        int y0 = (int) Math.floor(y + 0.01);
        return pickAt(g, x, y0, z, ax, az, maxFall, maxFallWater, ok, 0);
    }

    /**
     * 同 {@link #pick}，脚这一层全堵时再按跳上一格以后的那一层量（R1126 H6；取代 BlastDefence 的 R1126 H5 绕法），返回的 up = 1、分数扣 Primitives 上一格的用时。
     * 只给跑的时候会按跳的调用方用
     */
    public static Dir pickClimb(BlockGrid g, double x, double y, double z, double awayX, double awayZ, int maxFall, int maxFallWater) {
        Dir d = pick(g, x, y, z, awayX, awayZ, maxFall, maxFallWater);
        if (d != null) return d;
        double len = Math.hypot(awayX, awayZ);
        if (len < 1e-9) return null;
        return pickAt(g, x, (int) Math.floor(y + 0.01) + 1, z, awayX / len, awayZ / len, maxFall, maxFallWater, e -> true, 1);
    }

    private static Dir pickAt(BlockGrid g, double x, int y0, double z, double ax, double az, int maxFall, int maxFallWater, Predicate<Dir> ok, int up) {
        double rise = up == 0 ? 0 : io.github.noncontextual.playerecho.brain.control.route.Primitives.time(io.github.noncontextual.playerecho.brain.control.route.Primitives.Prim.RISE, up, null)
                / io.github.noncontextual.playerecho.brain.control.route.Primitives.SPRINT;
        Dir best = null, out = null;
        double bestScore = Double.NEGATIVE_INFINITY, bestRun = 0, outScore = Double.NEGATIVE_INFINITY;
        for (int k = 0; k <= SPAN / STEP; k++) {
            double w = 0.5 + 0.5 * Math.cos(Math.toRadians(k * STEP));
            // 后面的候选分数上限 RUN × w：已有不在死胡同里的、分数够高的就不必再量
            if (best != null && bestRun >= POCKET && RUN * w <= bestScore) break;
            for (int sign : k == 0 ? new int[]{1} : new int[]{1, -1}) {
                double r = Math.toRadians(sign * k * STEP), c = Math.cos(r), s = Math.sin(r);
                double ux = ax * c - az * s, uz = ax * s + az * c;
                Dir d = new Dir(ux, uz, up);
                if (!ok.test(d) || !clear(g, x, y0, z, ux, uz, maxFall, maxFallWater)) continue;
                double run = run(g, x, y0, z, ux, uz, maxFall, maxFallWater);
                // R1126 H6
                double score = run * w - rise - climbBack(g, x, y0, z, ux, uz, run, maxFall, maxFallWater) / io.github.noncontextual.playerecho.brain.control.route.Primitives.SPRINT;
                if (score > bestScore + 1e-9) {
                    best = d;
                    bestScore = score;
                    bestRun = run;
                }
                if (run >= ESCAPE && score > outScore + 1e-9) {
                    out = d;
                    outScore = score;
                }
            }
        }
        return best != null && bestRun < POCKET && out != null ? out : best;
    }

    /** 这一方向前方 AHEAD 格可走（今天的候选检查；EatMove 横移、起跳前用） */
    public static boolean open(BlockGrid g, double x, double y, double z, double ux, double uz, int maxFall, int maxFallWater) {
        double len = Math.hypot(ux, uz);
        return len > 1e-9 && clear(g, x, (int) Math.floor(y + 0.01), z, ux / len, uz / len, maxFall, maxFallWater);
    }

    /** 起跳落点安全：沿 (ux, uz) dist 格内不落崖（EdgeSupport.cliffAhead）、落点那格脚下不是危险方块 */
    public static boolean landing(BlockGrid g, double x, double y, double z, double ux, double uz, double dist, int maxFall, int maxFallWater) {
        double len = Math.hypot(ux, uz);
        if (len < 1e-9) return true;
        int y0 = (int) Math.floor(y + 0.01);
        ux /= len;
        uz /= len;
        return !EdgeSupport.cliffAhead(g, x, y0, z, ux, uz, dist, maxFall, maxFallWater)
                && !Cell.has(g.cell((int) Math.floor(x + ux * dist), y0 - 1, (int) Math.floor(z + uz * dist)), Cell.AVOID);
    }

    /** 沿 (ux, uz) 能走多远（≤ RUN 格，同候选打分的逐步检查）；零向量为 0 */
    public static double freeRun(BlockGrid g, double x, double y, double z, double ux, double uz, int maxFall, int maxFallWater) {
        double len = Math.hypot(ux, uz);
        return len < 1e-9 ? 0 : run(g, x, (int) Math.floor(y + 0.01), z, ux / len, uz / len, maxFall, maxFallWater);
    }

    /** 沿单位方向能走多远（≤ RUN）：每 STRIDE 一步扫掠、危险格、碰撞箱下有支撑（EdgeSupport.supportedAt），第一步不过就是 0 */
    static double run(BlockGrid g, double x, int y0, double z, double ux, double uz, int maxFall, int maxFallWater) {
        double t = STRIDE;
        for (; t <= RUN + 1e-9; t += STRIDE)
            if (!step(g, x, y0, z, ux, uz, t) || !EdgeSupport.supportedAt(g, x + ux * t, y0, z + uz * t, maxFall, maxFallWater)) break;
        return Math.min(RUN, t - STRIDE);
    }

    /**
     * R1126 H6：沿单位方向走 run 格的途中第一处落差 &gt; maxFall 的落水（身体中心那一列），落下去以后回到起点高度的用时（tick，Primitives.walkRest）；没有为 0
     */
    static double climbBack(BlockGrid g, double x, int y0, double z, double ux, double uz, double run, int maxFall, int maxFallWater) {
        int cx = Integer.MIN_VALUE, cz = Integer.MIN_VALUE;
        for (double t = STRIDE; t <= Math.max(run, AHEAD) + 1e-9; t += STRIDE) {
            double px = x + ux * t, pz = z + uz * t;
            int bx = (int) Math.floor(px), bz = (int) Math.floor(pz);
            if (bx == cx && bz == cz) continue;
            cx = bx;
            cz = bz;
            int k = waterDrop(g, bx, y0, bz, maxFall, maxFallWater);
            if (k > 0) return io.github.noncontextual.playerecho.brain.control.route.Primitives.walkRest(new io.github.noncontextual.playerecho.brain.core.Vec3(px, y0 - k, pz),
                    new io.github.noncontextual.playerecho.brain.core.Vec3(x, y0, z), null);
        }
        return 0;
    }

    /** (bx, bz) 这一列从脚高 y0 往下：先碰到的可站格是水、落差 &gt; maxFall（≤ maxFallWater）时返回落差，否则 0 */
    static int waterDrop(BlockGrid g, int bx, int y0, int bz, int maxFall, int maxFallWater) {
        if (Cell.floor(g.cell(bx, y0 - 1, bz)) || !Cell.feet(g.cell(bx, y0, bz))) return 0;
        for (int k = 1; k <= maxFallWater; k++) {
            int c = g.cell(bx, y0 - k, bz);
            if (Cell.has(c, Cell.WATER)) return k > maxFall ? k : 0;
            if (!Cell.feet(c) || Cell.floor(g.cell(bx, y0 - k - 1, bz))) return 0;
        }
        return 0;
    }

    /** 沿单位方向 (ux, uz) 走 AHEAD 格：身体扫掠、悬崖、危险格都过 */
    static boolean clear(BlockGrid g, double x, int y0, double z, double ux, double uz, int maxFall, int maxFallWater) {
        for (double t = STRIDE; t <= AHEAD + 1e-9; t += STRIDE) if (!step(g, x, y0, z, ux, uz, t)) return false;
        return !EdgeSupport.cliffAhead(g, x, y0, z, ux, uz, AHEAD, maxFall, maxFallWater);
    }

    /** 走到 t 处这一步：碰撞箱四角脚、头两层容身、不是关着的门；身体中心那格脚下不是危险方块（起点那格不算） */
    private static boolean step(BlockGrid g, double x, int y0, double z, double ux, double uz, double t) {
        double px = x + ux * t, pz = z + uz * t;
        for (double cx : new double[]{px - HALF, px + HALF}) {
            for (double cz : new double[]{pz - HALF, pz + HALF}) {
                int bx = (int) Math.floor(cx), bz = (int) Math.floor(cz);
                int feet = g.cell(bx, y0, bz), head = g.cell(bx, y0 + 1, bz);
                if (!Cell.feet(feet) || !Cell.head(head) || Cell.has(feet | head, Cell.DOOR)) return false;
            }
        }
        int bx = (int) Math.floor(px), bz = (int) Math.floor(pz);
        return bx == (int) Math.floor(x) && bz == (int) Math.floor(z) || !Cell.has(g.cell(bx, y0 - 1, bz), Cell.AVOID);
    }
}
