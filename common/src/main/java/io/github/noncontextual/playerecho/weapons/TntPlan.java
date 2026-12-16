package io.github.noncontextual.playerecho.weapons;

import io.github.noncontextual.playerecho.world.GateLimits;

import io.github.noncontextual.playerecho.brain.core.Rng;

import java.util.ArrayList;
import java.util.List;

/**
 * TNT 矿车轰炸的参数、总量收紧、每波抽门、出射速度与冷却（design/tnt_minecart.md §2），纯计算，不碰 Minecraft 类型（单测）。
 * 原版常数出处（1.21.11 javap，见设计稿 §2.3）：离轨矿车每 tick 先加重力 0.04、每轴水平速度夹到 ±0.4、在地面 × 0.5、移动、不在地面 × 0.95。
 */
public final class TntPlan {
    private TntPlan() {}

    static final int WAVES_MIN = 1, WAVES_MAX = 16, WAVES_DEFAULT = 4;
    static final int GAP_MIN = 5, GAP_MAX = 100, GAP_DEFAULT = 20;
    /** 每波用几座门：0 = 已开门的一半（向上取整，默认）；1–128 = 座数（多于已开的按全部） */
    public static final int GATES_HALF = 0, GATES_MAX = GateLimits.MAX_TOTAL;
    static final int CARTS_MIN = 1, CARTS_MAX = 4, CARTS_DEFAULT = 1;
    /** 水平初速度，单位 0.01 格 / tick：−1 = 自动；0–40 = 0.00–0.40（作者 11-12 第二次裁决后代定：原版离轨每轴上限 0.4，默认 0.15） */
    public static final int SPEED_AUTO = -1, SPEED_MIN = 0, SPEED_MAX = 40, SPEED_DEFAULT = 15, SPEED_STEP = 5;
    static final int SPREAD_MIN = 0, SPREAD_MAX = 30, SPREAD_DEFAULT = 10;
    /** 一次轰炸的矿车总数上限、同时存活上限（design §2.2） */
    public static final int TOTAL_CAP = 256, LIVE_CAP = 64;
    public static final int BATCH_AUTO = 0, BATCH_MAX = 9;

    public static String batchLabel(int batch) { return batch == BATCH_AUTO ? "自动（当前可用批次）" : "第 " + batch + " 批"; }
    public static String batchArg(int batch) { return batch == BATCH_AUTO ? "auto" : String.valueOf(batch); }
    /** 冷却 = 一次轰炸的总时长 + 200 tick（作者 11-12 题 3） */
    public static final int COOLDOWN_EXTRA = 200;

    /** 原版离轨：重力、每轴水平上限、空中阻力、地面摩擦（DefaultMinecartController / AbstractMinecartEntity，javap 见设计稿 §2.3） */
    public static final double GRAVITY = 0.04, AXIS_CAP = 0.4, AIR_DRAG = 0.95, GROUND_DRAG = 0.5;
    /** 自动初速度：模拟的最长 tick（落差很大时也够） */
    static final int SIM_TICKS = 400;
    /** 自动初速度的下限：出射点在 1 格宽的门前平台上方 1.5 格，落到平台高度前要横着走出 ≥ 1 格（0.15 × 9 tick ≈ 1.1 格），否则落在自己门的平台上成哑弹 */
    public static final double AUTO_MIN = 0.15;
    /** tnt.minDrop：出射点到落点方块顶面的落差至少这么多格，这座门才能轰炸（原版摔落 ≥ 3 格才炸，多留 1 格给擦到台阶，design §2.0 第 2 条） */
    static final double MIN_DROP = 4;
    /** tnt.dudTicks：停住（每 tick 位移 < 0.01 格）这么多 tick 没炸的矿车悄悄移除（design §2.0 第 6 条） */
    public static final int DUD_TICKS = 100;
    /** 原版威力：TNT 矿车 4.0 + 1.5 × 随机 × min(摔落 ÷ 10, 5)（TntMinecartEntity.explode @41–103、handleFallDamage @0–25） */
    public static final double BASE_POWER = 4.0;

    /** 每名玩家的轰炸设置（strikeSettings.&lt;UUID&gt;.tnt） */
    public static final class Settings {
        public int waves = WAVES_DEFAULT, gap = GAP_DEFAULT, gates = GATES_HALF, carts = CARTS_DEFAULT, speed = SPEED_DEFAULT, spread = SPREAD_DEFAULT;
        /** 0 沿用现行自动选门；1–9 指定本玩家、本军队的手动批次，失效时不回退。 */
        public int batch = BATCH_AUTO;

        public void clamp() {
            waves = Math.clamp(waves, WAVES_MIN, WAVES_MAX);
            gap = Math.clamp(gap, GAP_MIN, GAP_MAX);
            gates = Math.clamp(gates, GATES_HALF, GATES_MAX);
            carts = Math.clamp(carts, CARTS_MIN, CARTS_MAX);
            speed = speed < SPEED_MIN ? SPEED_AUTO : Math.clamp(speed, SPEED_MIN, SPEED_MAX);
            spread = Math.clamp(spread, SPREAD_MIN, SPREAD_MAX);
            batch = Math.clamp(batch, BATCH_AUTO, BATCH_MAX);
        }

        public boolean auto() {
            return speed == SPEED_AUTO;
        }

        public double speedValue() {
            return speed / 100.0;
        }

        public Settings copy() {
            Settings c = new Settings();
            c.waves = waves; c.gap = gap; c.gates = gates; c.carts = carts; c.speed = speed; c.spread = spread; c.batch = batch;
            return c;
        }
    }

    public static String speedLabel(int speed) {
        return speed == SPEED_AUTO ? "自动" : String.format(java.util.Locale.ROOT, "%.2f 格/tick", speed / 100.0);
    }

    /** 命令 / 存档里的写法：auto 或两位小数 */
    public static String speedArg(int speed) {
        return speed == SPEED_AUTO ? "auto" : String.format(java.util.Locale.ROOT, "%.2f", speed / 100.0);
    }

    /** 面板状态格：自动 → 0.00 → 0.05 → … → 0.40 → 自动；dir = +1 / −1；不在格点上的值先落到下一个格点 */
    public static int cycleSpeed(int speed, int dir) {
        List<Integer> stops = new ArrayList<>();
        stops.add(SPEED_AUTO);
        for (int v = SPEED_MIN; v <= SPEED_MAX; v += SPEED_STEP) stops.add(v);
        int i = stops.indexOf(speed);
        if (i < 0) {
            i = 1;
            while (i < stops.size() && stops.get(i) < speed) i++;
            if (dir > 0) return i < stops.size() ? stops.get(i) : SPEED_AUTO;
            i--;
            return stops.get(Math.max(i, 0));
        }
        return stops.get(Math.floorMod(i + dir, stops.size()));
    }

    /** 一次落差 drop 格的摔落爆炸的最大威力（随机部分取 1）；最小恒为 4.0 */
    public static double maxPower(double drop) {
        return io.github.noncontextual.playerecho.brain.core.Blast.cartPower(drop);
    }

    /** 页上「落差 a–b 格 → 威力 4.0–y」 */
    static String dropLine(double minDrop, double maxDrop) {
        return "落差 " + dropValue(minDrop, maxDrop);
    }

    /** dropLine 的值（不带「落差」） */
    static String dropValue(double minDrop, double maxDrop) {
        return String.format(java.util.Locale.ROOT, "%.0f–%.0f 格 → 威力 %.1f–%.1f", Math.floor(minDrop), Math.floor(maxDrop), BASE_POWER, maxPower(maxDrop));
    }

    /**
     * 原版离轨运动的路径：从出射点以水平速度 v、竖直 0 出发，每 tick 后的 {水平走过的距离, 相对高度}，共 ticks 个。
     * 每 tick：vy −= 0.04；移动；不在地面 × 0.95（三轴）（2.3 ⑤）
     */
    static double[][] path(double v, int ticks) {
        double[][] out = new double[ticks][];
        double y = 0, vy = 0, s = 0, vh = v;
        for (int t = 0; t < ticks; t++) {
            vy -= GRAVITY;
            y += vy;
            s += vh;
            out[t] = new double[]{s, y};
            vh *= AIR_DRAG;
            vy *= AIR_DRAG;
        }
        return out;
    }

    public static String gatesLabel(int gates) {
        return gates == GATES_HALF ? "一半" : gates + " 座";
    }

    /** 这一圈 open 座门时每波实际用几座（一半向上取整；多于已开的按全部） */
    public static int gatesPerWave(int setting, int open) {
        if (open <= 0) return 0;
        return setting == GATES_HALF ? (open + 1) / 2 : Math.min(setting, open);
    }

    /**
     * 一次轰炸的实际数：波数照设置；总数 = 波数 × 每波门数 × 每门辆数，超过 256 时每波上限 ⌊256 ÷ 波数⌋ 辆，
     * 先减每门辆数（不低于 1）、再减每波门数（design §2.2「超了按比例收紧并在说明里写出实际值」，收紧顺序代定）
     */
    public record Plan(int waves, int gap, int gatesPerWave, int cartsPerGate, int total, boolean tightened) {
        public int perWave() {
            return gatesPerWave * cartsPerGate;
        }

        /** 从第一波到最后一波的 tick 数（第 i 波在开始后 i × 波间隔 tick） */
        public int durationTicks() {
            return (waves - 1) * gap;
        }

        /** 冷却：一次轰炸的总时长 + 200 tick（从开始算；实际按结束那一 tick + 200，顺延的矿车也算在时长里） */
        public int cooldownTicks() {
            return durationTicks() + COOLDOWN_EXTRA;
        }

        public String summary() {
            return waves + " 波 × " + gatesPerWave + " 座门 × " + cartsPerGate + " 辆 = " + total + " 辆" + (tightened ? "（超过 " + TOTAL_CAP + " 已收紧）" : "");
        }
    }

    public static Plan plan(Settings s, int openGates) {
        int g = gatesPerWave(s.gates, openGates), n = s.carts;
        boolean tight = false;
        int budget = TOTAL_CAP / s.waves;
        if (g * n > budget) {
            tight = true;
            n = Math.max(1, Math.min(n, budget / Math.max(1, g)));
            g = Math.min(g, budget / n);
        }
        return new Plan(s.waves, s.gap, g, n, s.waves * g * n, tight);
    }

    /** 一波从 open 座门里不放回抽 k 座（部分 Fisher–Yates），返回门的序号；每波重新抽 */
    static List<Integer> drawGates(int open, int k, Rng rng) {
        int[] idx = new int[open];
        for (int i = 0; i < open; i++) idx[i] = i;
        k = Math.min(k, open);
        List<Integer> out = new ArrayList<>(k);
        for (int i = 0; i < k; i++) {
            int j = i + rng.nextInt(open - i);
            int t = idx[i]; idx[i] = idx[j]; idx[j] = t;
            out.add(idx[i]);
        }
        return out;
    }

    /**
     * 原版离轨矿车从高 drop 格处以水平速度 v 射出（竖直 0），落到 drop 格以下（目标高度）时走过的水平距离；
     * 落不到（drop ≤ 0）返回在空中走完的距离上限。每 tick：vy −= 0.04；移动；不在地面 × 0.95（三轴）
     */
    static double travel(double v, double drop) {
        double y = 0, vy = 0, s = 0, vh = v;
        for (int t = 0; t < SIM_TICKS; t++) {
            vy -= GRAVITY;
            double ny = y + vy, ns = s + vh;
            if (drop > 0 && ny <= -drop) {
                double f = (y + drop) / (y - ny);
                return s + f * vh;
            }
            y = ny;
            s = ns;
            vh *= AIR_DRAG;
            vy *= AIR_DRAG;
        }
        return s;
    }

    /**
     * 「自动」水平初速度：使落到目标高度时的水平距离 = dist（二分）；cap = 上限（0.4）。
     * 够不着（落差太小或太远）用上限；不低于 AUTO_MIN（门在目标正上方时也先离开门前平台）
     */
    static double autoSpeed(double dist, double drop, double cap) {
        if (drop < 1 || travel(cap, drop) <= dist) return cap;
        double lo = 0.0, hi = cap;
        for (int i = 0; i < 40; i++) {
            double mid = (lo + hi) / 2;
            if (travel(mid, drop) < dist) lo = mid; else hi = mid;
        }
        return Math.max(AUTO_MIN, hi);
    }

    /**
     * 一辆的出射速度（水平，竖直 0）：方向 = 门 → 目标的水平方向转一个 [−散布, +散布] 内的均匀随机角；
     * 大小 = 设置值（0–0.4）或自动。dx、dz = 目标 − 门；drop = 门的出射高度 − 目标高度
     */
    static double[] velocity(double dx, double dz, double drop, Settings s, Rng rng) {
        double dist = Math.hypot(dx, dz);
        double base = dist < 1e-6 ? 0 : Math.atan2(dz, dx);
        double off = s.spread == 0 ? 0 : Math.toRadians((rng.nextDouble() * 2 - 1) * s.spread);
        double a = base + off, ux = Math.cos(a), uz = Math.sin(a);
        // 0.4 以内任何方向都不会被原版逐轴截断（每轴 ≤ 0.4）
        double v = s.auto() ? autoSpeed(dist, drop, AXIS_CAP) : Math.min(s.speedValue(), AXIS_CAP);
        return new double[]{ux * v, uz * v};
    }

    /** 一辆待喷的矿车：第几波、哪座门（门序号 = StrikeJob 里开门的顺序）、到点的 tick（推迟按它算已等多久，tnt_friendly_avoid_1210 §2） */
    public record Launch(int wave, int gate, int due) {}

    /**
     * 轰炸的节拍与顺延（design §2.2）：第 i 波在开始后 i × 波间隔 tick 抽门、把这一波的矿车排进队；每 tick 最多喷到同时存活 64 辆，
     * 多的留在队里顺延到下一 tick。门序号由调用方查喷口（被挡住的门这一波跳过，见 TntBombard）
     */
    public static final class Schedule {
        public final Plan plan;
        private final int open;
        private final Rng rng;
        private final java.util.ArrayDeque<Launch> queue = new java.util.ArrayDeque<>();
        int wavesDue, launched;
        /** 每波抽到的门（测试与日志） */
        public final List<List<Integer>> drawn = new ArrayList<>();

        /** 能轰炸的门的序号（design §2.0 第 2 条）；抽门在它们里面抽，排进队的是门的序号 */
        private final List<Integer> gates;

        Schedule(Plan plan, int open, Rng rng) {
            this(plan, java.util.stream.IntStream.range(0, open).boxed().toList(), rng);
        }

        Schedule(Plan plan, List<Integer> gates, Rng rng) {
            this.plan = plan;
            this.open = gates.size();
            this.gates = List.copyOf(gates);
            this.rng = rng;
        }

        /** 开始后第 t tick：到点的波排进队 */
        void advance(int t) {
            while (wavesDue < plan.waves() && wavesDue * plan.gap() <= t) {
                List<Integer> picked = new ArrayList<>();
                for (int i : drawGates(open, plan.gatesPerWave(), rng)) picked.add(gates.get(i));
                drawn.add(picked);
                for (int g : picked) for (int k = 0; k < plan.cartsPerGate(); k++) queue.add(new Launch(wavesDue, g, t));
                wavesDue++;
            }
        }

        /** 这一 tick 能喷的（live = 现在还活着的本次矿车数） */
        List<Launch> take(int live) {
            List<Launch> out = new ArrayList<>();
            while (!queue.isEmpty() && live + out.size() < LIVE_CAP) out.add(queue.poll());
            launched += out.size();
            return out;
        }

        int queued() {
            return queue.size();
        }

        /** 这一 tick 推迟的（tnt_friendly_avoid_1210 §2）放回队首，次序不变 */
        void hold(List<Launch> held) {
            for (int i = held.size() - 1; i >= 0; i--) queue.addFirst(held.get(i));
            launched -= held.size();
        }

        /** 包含已经到点、仍有矿车在队里的波。 */
        public int remainingWaves() {
            var first = queue.peekFirst();
            return plan.waves() - (first == null ? wavesDue : first.wave());
        }

        boolean done() {
            return wavesDue >= plan.waves() && queue.isEmpty();
        }
    }

    /** 两个水平向量的夹角（度） */
    public static double angleDeg(double ax, double az, double bx, double bz) {
        double d = Math.atan2(ax * bz - az * bx, ax * bx + az * bz);
        return Math.abs(Math.toDegrees(d));
    }
}
