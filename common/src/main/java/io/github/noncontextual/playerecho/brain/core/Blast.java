package io.github.noncontextual.playerecho.brain.core;

/**
 * 爆炸的估计（design/blast_defence.md §1、§3）：原版 ExplosionImpl 的伤害 / 击退公式、各种爆炸物的威力与引信、会不会被盾挡，
 * 以及兵对一个看到的爆炸物「爆点在哪、还有几 tick、站在这里挨多少」的估计。纯函数，不抽随机数。
 * 公式出处（1.21.11 javap，本机 099-blast-out/javap/，偏移见设计稿 §1）：半径 = 2 × 威力；冲击 = (1 − 距离 / 半径) × 暴露度；
 * 伤害 = (冲击² + 冲击) / 2 × 7 × 半径 + 1；距离量到脚（Entity.squaredDistanceTo 的实体位置）
 */
public final class Blast {
    private Blast() {}

    /** 看得到的爆炸物种类；会不会被盾挡见 {@link #shieldBlocks} */
    public enum Kind {
        /** 点燃的 TNT（引信 80） */
        TNT,
        /** TNT 矿车：点燃的有引信；没点燃的摔落 ≥ 3 格落地即炸（本模组轰炸的矿车） */
        TNT_CART,
        /** 在膨胀的苦力怕（引信 30） */
        CREEPER,
        /** 末影水晶：被打一下立刻炸，没有引信 */
        CRYSTAL,
        /** 凋灵之首（飞行中，撞到即炸） */
        WITHER_SKULL,
        /** 恶魂火球（飞行中，撞到即炸） */
        FIREBALL,
        /** 带烟火之星的烟花火箭（弩射出的；不是 Explosion，直接伤害） */
        FIREWORK,
        /** 正在生成的凋灵（无敌倒计时结束时炸） */
        WITHER_SPAWN
    }

    /** 原版：伤害半径 = 2 × 威力 */
    public static double radius(double power) {
        return 2 * power;
    }

    /** 冲击 = (1 − d / 半径) × 暴露度；半径外为 0 */
    /**
     * 在 (bx, by, bz) 多一整格方块，挡掉爆心到站在 feet 的玩家身上多少条采样线（0–1）：采样点同原版 Explosion.getExposure
     * （碰撞箱 0.6 × 1.8 × 0.6，各轴步长 1 / (2 × 边长 + 1) → 3 × 5 × 3 = 45 点，x / z 加居中偏移），线段与这一格相交算挡住。
     * 只算这一格；已有地形挡掉的由宿主的暴露度给，两者相乘是放块之后暴露度的估计（原来全露时是准的）
     */
    public static double blockShare(Vec3 centre, Vec3 feet, int bx, int by, int bz) {
        return blockShare(centre, feet, bx, by, bz, 1);
    }

    /** 同上，从 (bx, by, bz) 往上叠 height 格 */
    public static double blockShare(Vec3 centre, Vec3 feet, int bx, int by, int bz, int height) {
        return blockShare(centre, feet, TrialGround.EMPTY.column(bx, by, bz, height));
    }

    public static double blockShare(Vec3 centre, Vec3 feet, TrialGround ground) {
        if (!ground.hasBlocks()) return 0;
        final double w = 0.6, h = 1.8;
        double dx = 1 / (w * 2 + 1), dy = 1 / (h * 2 + 1);
        double off = (1 - Math.floor(1 / dx) * dx) / 2;
        int hit = 0, all = 0;
        for (double kx = 0; kx <= 1; kx += dx)
            for (double ky = 0; ky <= 1; ky += dy)
                for (double kz = 0; kz <= 1; kz += dx) {
                    double px = feet.x() - w / 2 + kx * w + off, py = feet.y() + ky * h, pz = feet.z() - w / 2 + kz * w + off;
                    all++;
                    if (ground.shields(px, py, pz, centre)) hit++;
                }
        return all == 0 ? 0 : hit / (double) all;
    }

    /** 线段 a → c 与方块柱 [bx, bx + 1] × [by, by + height] × [bz, bz + 1] 相交（分轴夹逼） */
    static boolean segmentHitsCell(double ax, double ay, double az, double cx, double cy, double cz, int bx, int by, int bz, int height) {
        double t0 = 0, t1 = 1;
        double[] o = {ax, ay, az}, d = {cx - ax, cy - ay, cz - az}, lo = {bx, by, bz}, size = {1, height, 1};
        for (int i = 0; i < 3; i++) {
            if (Math.abs(d[i]) < 1e-12) {
                if (o[i] < lo[i] || o[i] > lo[i] + size[i]) return false;
                continue;
            }
            double a = (lo[i] - o[i]) / d[i], b = (lo[i] + size[i] - o[i]) / d[i];
            t0 = Math.max(t0, Math.min(a, b));
            t1 = Math.min(t1, Math.max(a, b));
            if (t0 > t1) return false;
        }
        return true;
    }

    public static double impact(double dist, double power, double exposure) {
        double r = radius(power);
        if (!(r > 0) || dist > r) return 0;
        return Math.max(0, (1 - dist / r) * exposure);
    }

    /**
     * 原版 ExplosionBehavior.calculateDamage：(冲击² + 冲击) / 2 × 7 × 半径 + 1。半径内的实体都挨（暴露度 0 的掩体后面也挨 1，
     * ExplosionImpl.damageEntities 只按 d / r ≤ 1 收实体）；半径外 0
     */
    public static double raw(double dist, double power, double exposure) {
        double r = radius(power);
        if (!(r > 0) || dist > r) return 0;
        double i = impact(dist, power, exposure);
        return (i * i + i) / 2 * 7 * r + 1;
    }

    /** 玩家按难度缩放（PlayerEntity.damage，伤害类型 scaling = always）：0 和平 = 0；1 简单 = min(a / 2 + 1, a)；2 普通 = a；3 困难 = 1.5a */
    public static double difficulty(double a, int difficulty) {
        return switch (difficulty) {
            case 0 -> 0;
            case 1 -> Math.min(a / 2 + 1, a);
            case 3 -> a * 1.5;
            default -> a;
        };
    }

    /** 我（护甲 / 韧性 / 爆炸的保护 EPF / 抗性）在距爆点 dist、暴露度 exposure 处挨的伤害（HP） */
    public static double damage(double dist, double power, double exposure, int difficulty, double armor, double toughness, double epf, int resistance) {
        double a = raw(dist, power, exposure);
        if (a <= 0) return 0;
        return DiveForecast.afterArmor(difficulty(a, difficulty), armor, toughness, 0, epf, resistance);
    }

    /** 挨的伤害降到 limit 以下（暴露度 1）的最小距离：伤害随距离单调减（半径处跳到 0），二分 */
    public static double safeDistance(double power, double limit, int difficulty, double armor, double toughness, double epf, int resistance) {
        double r = radius(power);
        if (damage(0, power, 1, difficulty, armor, toughness, epf, resistance) < limit) return 0;
        if (damage(r, power, 1, difficulty, armor, toughness, epf, resistance) >= limit) return r + 1e-3;
        double lo = 0, hi = r;
        for (int i = 0; i < 40; i++) {
            double mid = (lo + hi) / 2;
            if (damage(mid, power, 1, difficulty, armor, toughness, epf, resistance) >= limit) lo = mid;
            else hi = mid;
        }
        return hi;
    }

    /** 每种的威力（缺省；矿车按落差另算 {@link #cartPower}，苦力怕带电 ×2） */
    public static double power(Kind k) {
        return switch (k) {
            case TNT, TNT_CART -> 4;
            case CREEPER -> 3;
            case CRYSTAL -> 6;
            case WITHER_SKULL, FIREBALL -> 1;
            case WITHER_SPAWN -> 7;
            // 烟花不是 Explosion：5 格内 (5 + 2 × 星数) × √((5 − d) / 5)，按等效半径 5 处理（见 fireworkDamage）
            case FIREWORK -> 2.5;
        };
    }

    /** 原版矿车威力里随机数 U（[0, 1) 均匀）的均值：估值用（CARTU1212） */
    public static final double U_MEAN = 0.5;

    /** TNT 矿车爆炸威力的唯一公式（原版 MinecartTNT.explode(v²)）：4 + 1.5 × U × min(v, 5)；v = 着火的箭速 / 车速 / 落差 ÷ 10，u = U 的取值（估值取均值 U_MEAN，友伤取 0） */
    public static double minecartPower(double speed, double u) {
        return 4 + 1.5 * u * Math.min(speed, 5);
    }

    /** TNT 矿车摔落爆炸的最大威力：原版 handleFallDamage → explode((落差 / 10)²) → 4 + U[0,1) × 1.5 × min(√…, 5)，取上界 */
    public static double cartPower(double fall) {
        return minecartPower(Math.max(fall, 0) / 10.0, 1);
    }

    /** 弩射的烟花（FireworkRocketEntity.explode）：星数 n，5 格内且看得见时 (5 + 2n) × √((5 − d) / 5) */
    public static double fireworkRaw(double dist, int stars) {
        if (stars <= 0 || dist > 5) return 0;
        return (5 + 2 * stars) * Math.sqrt((5 - dist) / 5);
    }

    /** 原版离轨矿车（TntPlan.path 同口径）：vy −= 0.04；移动；× 0.95（三轴） */
    public static final double CART_GRAVITY = 0.04, CART_DRAG = 0.95;
    /** 摔落引爆的最小落差（TntMinecartEntity.handleFallDamage） */
    public static final double CART_MIN_FALL = 3;
}
