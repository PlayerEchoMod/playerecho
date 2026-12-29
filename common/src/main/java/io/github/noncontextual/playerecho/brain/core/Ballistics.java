package io.github.noncontextual.playerecho.brain.core;

/**
 * 下高处用到的原版运动公式（docs/DESCEND.md §2，1.21.11 字节码核对）：摔落伤害与保护减伤、玩家自由下落、珍珠弹道与求俯仰、
 * 风弹 / 水桶的出手时间窗、鞘翅滑翔的单 tick 速度与拉起规划。角度一律用原版约定：yaw 0 = +z、90 = −x；pitch 正 = 低头。
 * 三角函数用 Math（原版部分地方查表，差 1e-4 量级，规划用够）。
 */
public final class Ballistics {
    private Ballistics() {}

    // ---------------- 摔落 ----------------

    /** 玩家安全摔落距离（属性默认值） */
    public static final double SAFE_FALL = 3;
    /** 玩家眼高 */
    public static final double EYE = 1.62;
    /** 方块交互距离（玩家属性默认值） */
    public static final double REACH = 4.5;

    /** 摔落伤害（未减伤）：floor(d + 1e-6 − 3)，≤ 0 记 0（LivingEntity.computeFallDamage） */
    public static int fallDamage(double fallDistance) {
        return Math.max(0, (int) Math.floor(fallDistance + 1e-6 - SAFE_FALL));
    }

    /** 保护附魔减伤：× (1 − min(点数, 20) / 25)，照原版用 float 算（DamageUtil.getInflictedDamage）；摔落、珍珠伤害不吃护甲值 */
    public static double protect(double damage, double protection) {
        float f = Math.min(Math.max((float) protection, 0f), 20f);
        return (float) damage * (1f - f / 25f);
    }

    public static double protectedFallDamage(double fallDistance, double protection) {
        return protect(fallDamage(fallDistance), protection);
    }

    /** 自由下落一 tick：先按当前竖直速度移动，再 (v − 0.08) × 0.98（LivingEntity.travelMidAir） */
    public static double nextFallVy(double vy) {
        return (vy - 0.08) * 0.98;
    }

    public static final double LUNGE_PUSH = 0.458;

    /** COMPOSE1227 */
    public static double lungeImpulse(Snapshot s, int level) {
        var me = s.self;
        return me.vehicle || me.gliding || me.inWater ? 0 : Math.max(0, level) * LUNGE_PUSH;
    }

    // CHOICE1227
    public static double impulseRange(double speed, int ticks) {
        return ticks <= 0 ? 0 : speed * airDrift(ticks);
    }

    public static int interceptTicks(double gap, double drift, double impulse, int limit) {
        if (gap <= 0) return 0;
        for (int k = 1; k <= limit; k++) {
            gap += drift - impulse;
            if (gap <= 0) return k;
            impulse *= AIR_DRAG;
        }
        return limit + 1;
    }
    public static final double AIR_ACCEL = 0.02 * 0.98, AIR_ACCEL_SPRINT = 0.026 * 0.98;
    public static final double AIR_DRAG = 0.91;

    /** 自由落体无按键 k tick 的水平惯性系数：(1 - 0.91^k) / 0.09 */
    public static double airDrift(int k) {
        if (k >= 0 && k < Drift.FACTORS.length) return Drift.FACTORS[k];
        return (1 - Math.pow(AIR_DRAG, k)) / (1 - AIR_DRAG);
    }

    // CHOICE1227
    private static final class Drift {
        static final double[] FACTORS = new double[MAX_DIVE + 1];
        static {
            for (int k = 0; k < FACTORS.length; k++)
                FACTORS[k] = (1 - Math.pow(AIR_DRAG, k)) / (1 - AIR_DRAG);
        }
    }

    /** 自由落体 k tick 后的水平速度衰减系数：0.91^k */
    public static double airDecay(int k) {
        return Math.pow(AIR_DRAG, k);
    }

    /** 自由落体 k tick 内按住方向键可达的水平横移距离（八五成余量） */
    public static double airReach(int k) {
        return 0.85 * AIR_ACCEL * (k - AIR_DRAG * airDrift(k)) / (1 - AIR_DRAG);
    }
    public static final int TRIDENT_MIN_USE = 10;
    public static final double RIPTIDE_GROUND_LIFT = 1.2;

    public static double rise(double vy) {
        double height = 0;
        for (; vy > 0; vy = nextFallVy(vy)) height += vy;
        return height;
    }

    /**
     * 自由落体 k tick 里一直按住同一方向键，比不按多走的水平距离：每 tick 先加 a、再整体 × 0.91（LivingEntity.travelMidAir），
     * 位移 = a / 0.09 × (k − (1 − 0.91^k) / 0.09)。15 tick ≈ 1.4 格（疾跑 1.8），25 tick ≈ 3.2 格
     */
    public static double airSteer(int k, boolean sprint) {
        if (k <= 0) return 0;
        double a = sprint ? AIR_ACCEL_SPRINT : AIR_ACCEL;
        return a / (1 - AIR_DRAG) * (k - airDrift(k));
    }

    /**
     * 脚离落地面 h、竖直速度 vy 时，第几次移动落地（1 = 下一次移动）；60 次内落不了返回 Integer.MAX_VALUE。
     * h ≤ 0 返回 0（已经在地上）
     */
    public static int ticksToLand(double h, double vy) {
        if (h <= 0) return 0;
        for (int t = 1; t <= 600; t++) {
            h += vy;
            if (h <= 0) return t;
            vy = nextFallVy(vy);
        }
        return Integer.MAX_VALUE;
    }

    /** 从 (h, vy) 起移动 k 次后的脚高（k = 0 返回 h）；落地后停在 0 */
    public static double heightAfter(double h, double vy, int k) {
        for (int i = 0; i < k && h > 0; i++) {
            h += vy;
            vy = nextFallVy(vy);
        }
        return Math.max(0, h);
    }

    /** 自由落体移动 k 次共下落多少格（不管落地） */
    public static double fallen(double vy, int k) {
        double down = 0;
        for (int i = 0; i < k; i++) {
            down -= vy;
            vy = nextFallVy(vy);
        }
        return down;
    }

    private static double vyAfter(double vy, int k) {
        for (int i = 0; i < k; i++) vy = nextFallVy(vy);
        return vy;
    }

    // ---------------- 珍珠 ----------------

    public static final double PEARL_SPEED = 1.5, PEARL_GRAVITY = 0.03, PEARL_DRAG = 0.99, PEARL_EYE_DROP = 0.1;
    /** 珍珠落地伤害（未减伤），EnderPearlEntity.onCollision */
    public static final double PEARL_DAMAGE = 5;
    public static final Thrown.AirPath PEARL_AIR = new Thrown.AirPath(Thrown.PEARL, 200);

    /** PEARL1227 */
    public static double pearlDamage(Snapshot s) {
        return protect(PEARL_DAMAGE, s.mace.column ? s.mace.protection : 0);
    }

    /** 原版视线方向（Entity.getRotationVector） */
    public static Vec3 direction(double yaw, double pitch) {
        double f = Math.toRadians(pitch), g = Math.toRadians(-yaw);
        return new Vec3(Math.sin(g) * Math.cos(f), -Math.sin(f), Math.cos(g) * Math.cos(f));
    }

    /** 从 from 看向 to 的 yaw（原版约定） */
    public static double yawTo(Vec3 from, Vec3 to) {
        return yawTo(to.x() - from.x(), to.z() - from.z());
    }

    public static double yawTo(double dx, double dz) {
        return yawTo(dx, dz, YawFormat.LOOK);
    }

    public enum YawFormat { LOOK, TELEPORT }

    /** 投送使用历史角度区间，且先转 float 再做坐标轴偏移。 */
    public static double yawTo(double dx, double dz, YawFormat format) {
        return switch (format) {
            case LOOK -> Math.toDegrees(Math.atan2(-dx, dz));
            case TELEPORT -> (float) Math.toDegrees(Math.atan2(dz, dx)) - 90;
        };
    }

    /** 从 from 看向 to 的 pitch（原版约定，正 = 低头） */
    public static double pitchTo(double dx, double dy, double dz) {
        return pitchTo(dy, Math.hypot(dx, dz));
    }

    /** 允许调用方沿用已算好的水平距离和近距下限。 */
    public static double pitchTo(double dy, double horizontalDistance) {
        return -Math.toDegrees(Math.atan2(dy, horizontalDistance));
    }

    /**
     * 珍珠飞到比出手点低 dy（dy < 0 往下）的那个高度、正在下落时，离出手点的水平距离与用时（无散布）。
     * along / vy：扔的人在投掷方向上的水平速度与竖直速度（站在地面时竖直不加，调用方传 0）。到不了返回 null
     */
    public static double[] pearlCross(double pitch, double dy, double along, double vy) {
        double p = Math.toRadians(pitch);
        double h = Math.cos(p) * PEARL_SPEED + along, v = -Math.sin(p) * PEARL_SPEED + vy;
        return pearlCross(dy, h, v);
    }

    public static double nextPearlVy(double vy) {
        return (vy - PEARL_GRAVITY) * PEARL_DRAG;
    }

    public record PearlLanding(Vec3 at, double ticks) {}

    /** 从已看到的飞行速度外推到脚下高度，不读取沿途地形。 */
    public static PearlLanding pearlLanding(Vec3 at, Vec3 velocity, double groundY) {
        double speed = velocity.horizontalLength();
        if (speed < 1e-6) return null;
        double ticks = PEARL_AIR.descending(groundY - at.y(), velocity.y());
        if (!Double.isFinite(ticks)) return null;
        double scale = PEARL_AIR.scale(ticks);
        return new PearlLanding(new Vec3(at.x() + velocity.x() * scale, groundY, at.z() + velocity.z() * scale), ticks);
    }

    private static double[] pearlCross(double dy, double h, double v) {
        double time = PEARL_AIR.descending(dy, v);
        return Double.isFinite(time) ? new double[]{h * PEARL_AIR.scale(time), time} : null;
    }

    private static double reach(double pitch, double dy, double along, double vy) {
        double p = Math.toRadians(pitch);
        return (Math.cos(p) * PEARL_SPEED + along) * PEARL_AIR.scale(PEARL_AIR.descending(dy, vy - Math.sin(p) * PEARL_SPEED));
    }

    /** COMPOSE1227 */
    public static double pearlPitch(double dist, double dy, double along, double vy) {
        double prev = 89.9;
        if (reach(prev, dy, along, vy) >= dist) return prev;
        if (dy < 0 && dist >= 0) {
            double flat = reach(0, dy, along, vy);
            if (flat >= dist) return refinePitch(0, prev, dist, dy, along, vy, 47);
            if (Double.isFinite(flat)) prev = 0;
        }
        for (double p = prev == 0 ? -1 : 89; p >= -60; p--) {
            if (reach(p, dy, along, vy) >= dist) return refinePitch(p, prev, dist, dy, along, vy, 40);
            prev = p;
        }
        return Double.NaN;
    }

    private static double refinePitch(double lo, double hi, double dist, double dy, double along, double vy, int steps) {
        for (int i = 0; i < steps; i++) {
            double mid = (lo + hi) / 2;
            if (reach(mid, dy, along, vy) >= dist) lo = mid;
            else hi = mid;
        }
        return lo;
    }

    /**
     * 虚空自救的珍珠（AC-END-2）：扔的人速度 (vx, vy, vz)（原版把 getMovement 三轴都加进珍珠，空中竖直也加）时，打到水平 (dx, dz)、
     * 比出手点高 dy 处（下落着穿过那个高度）的 {yaw, pitch, 飞行 tick}。速度垂直于目标方向的分量用出手方向的横向分量抵掉
     * （水平合速度对准目标），沿目标方向的分量照 pearlPitch 的扫法求最平的弹道。够不着 null
     */
    public static double[] pearlAim(double dx, double dy, double dz, double vx, double vy, double vz) {
        return pearlAim(dx, dy, dz, vx, vy, vz, Integer.MAX_VALUE);
    }

    public static double[] pearlAim(double dx, double dy, double dz, double vx, double vy, double vz, int ticks) {
        if (ticks < 1) return null;
        if (dy < 0) return PEARL_AIR.firstBelow(dx, dy, dz, vx, vy, vz, ticks);
        java.util.List<double[]> all = pearlAims(dx, dy, dz, vx, vy, vz, 1);
        return all.isEmpty() || !(all.get(0)[2] <= ticks) ? null : all.get(0);
    }

    /** 同 pearlAim，但按从平到陡给出最多 max 条解（每一处变号一条）：平的那条擦到平台侧面时，宿主再试更高的那条 */
    public static java.util.List<double[]> pearlAims(double dx, double dy, double dz, double vx, double vy, double vz, int max) {
        java.util.List<double[]> out = new java.util.ArrayList<>();
        double dist = Math.hypot(dx, dz);
        if (dist < 1e-6) {
            double p = pearlPitch(0, dy, 0, vy);
            if (!Double.isNaN(p)) out.add(new double[]{0, p, pearlTicks(p, dy, 0, vy)});
            return out;
        }
        double ux = dx / dist, uz = dz / dist, nx = -uz, nz = ux;
        double va = vx * ux + vz * uz, vp = vx * nx + vz * nz;
        // 从朝下往朝上扫，找第一处"下落穿过 dy 时的水平距离 − dist"变号（两端都解得出）：目标在下方是最平的弹道，
        // 在上方是刚好够高之后、往陡里落点回到 dist 的那条（够高的门槛处距离是跳变的，不能在那里二分）
        double prevP = Double.NaN, prevF = Double.NaN;
        if (dy < 0) {
            double flat = aimDist(0, vp, va, dy, vy);
            if (flat < dist) {
                prevP = 0;
                prevF = flat - dist;
            }
        }
        for (double p = prevP == 0 ? -.1 : 89.9; p >= -89.9; p -= 1) {
            double f = aimDist(p, vp, va, dy, vy) - dist;
            if (!Double.isNaN(f) && !Double.isNaN(prevF) && (f >= 0) != (prevF >= 0)) {
                double lo = p, hi = prevP, fLo = f;
                for (int i = 0; i < 40; i++) {
                    double mid = (lo + hi) / 2, fm = aimDist(mid, vp, va, dy, vy) - dist;
                    if (!Double.isNaN(fm) && (fm >= 0) == (fLo >= 0)) {
                        lo = mid;
                        fLo = fm;
                    } else {
                        hi = mid;
                    }
                }
                out.add(aimAt(ux, uz, vp, va, dy, vy, lo));
                if (out.size() >= max) return out;
            }
            prevP = p;
            prevF = f;
        }
        return out;
    }

    private static double[] aimAt(double ux, double uz, double vp, double va, double dy, double vy, double pitch) {
        double cl = Math.cos(Math.toRadians(pitch)) * PEARL_SPEED, along = Math.sqrt(Math.max(0, cl * cl - vp * vp));
        return new double[]{yawTo(ux * along + uz * vp, uz * along - ux * vp), pitch, pearlTicks(pitch, dy, va, vy)};
    }

    private static double aimDist(double pitch, double vp, double va, double dy, double vy) {
        double c = Math.cos(Math.toRadians(pitch)) * PEARL_SPEED;
        if (c <= Math.abs(vp)) return Double.NaN;
        double along = Math.sqrt(c * c - vp * vp) + va;
        return along <= 0 ? Double.NaN : along * PEARL_AIR.scale(pearlTicks(pitch, dy, va, vy));
    }

    /**
     * 鞘翅 + 烟花飞回去要几发（AC-END-2，AI 助手代定）：每发按最短推进寿命 × 1.4 格 / tick 算能走的路，路程 = 直线距离（爬升才算）+ 6 格转身余量
     */
    public static int rocketsNeeded(double dist, double climb, int flight) {
        double path = Math.hypot(dist, Math.max(0, climb)) + 6;
        return (int) Math.ceil(path / (1.4 * fireworkLifeMin(Math.max(1, flight))));
    }

    /** 鞘翅飞得回去：烟花够（rocketsNeeded），或目标比自己低、水平距离 ≤ 4 × 落差（不放烟花滑过去；AI 助手代定，原版滑翔最好约 10 : 1，取保守） */
    public static boolean glideReach(double dist, double climb, int fireworks, int flight) {
        if (fireworks > 0 && fireworks >= rocketsNeeded(dist, climb, flight)) return true;
        return climb < -2 && dist <= 4 * -climb;
    }

    /** 背离目标的水平速度 away（格 / tick）在穿上、展开鞘翅这段（无输入空中，水平 × 0.91 / tick，ticks tick）里还会多走的路 */
    public static double driftAway(double away, int ticks) {
        return away <= 0 ? 0 : away * airDrift(ticks);
    }

    /** pearlPitch 解的飞行 tick 数（只作比较用） */
    public static double pearlTicks(double pitch, double dy, double along, double vy) {
        return PEARL_AIR.descending(dy, vy - Math.sin(Math.toRadians(pitch)) * PEARL_SPEED);
    }

    // ---------------- 风弹 ----------------

    public static final double WIND_SPEED = 1.5, WIND_RADIUS = 2.4, WIND_ABOVE = 0.25;

    /**
     * 竖直往下扔风弹能清摔落的出手时刻区间 [a, b]（从现在起第 k 个 tick 的开头出手，k ≥ 0）；没有返回 null。
     * 模型（DESCEND.md §4.2）：出手时风弹在眼睛、速度 −1.5 + 人的移动速度（客户端移动包，≈ vy）、直线；新生成的实体当 tick 不动
     * （EntityList 遍历中加入的实体下一 tick 才轮到），所以扔出那一 tick 只有人移动，之后每 tick 人先动、风弹后动；
     * 风弹撞到地面那一 tick 爆炸，那时人还没落地且脚离爆点（地面 + 0.25）≤ 2.4 才算。
     */
    public static int[] windWindow(double h, double vy) {
        int a = -1, b = -1;
        for (int k = 0; k <= 60; k++) {
            double hk = heightAfter(h, vy, k);
            if (hk <= 0) break;
            if (windWorks(hk, vyAfter(vy, k))) {
                if (a < 0) a = k;
                b = k;
            } else if (a >= 0) {
                break;
            }
        }
        return a < 0 ? null : new int[]{a, b};
    }

    /** 脚离地 h、竖直速度 vy 的这一 tick 开头扔，风弹爆炸那一 tick 人在影响范围内且还没落地 */
    public static boolean windWorks(double h, double vy) {
        double charge = h + EYE, vc = -WIND_SPEED + Math.min(0, vy);
        double ph = h + vy, pv = nextFallVy(vy);
        if (ph <= 0) return false;
        for (int m = 1; m <= 60; m++) {
            ph += pv;
            pv = nextFallVy(pv);
            charge += vc;
            if (ph <= 0) return false;
            if (charge <= 0) return ph - WIND_ABOVE <= WIND_RADIUS;
        }
        return false;
    }

    // ---------------- 水桶 ----------------

    /**
     * 往正下方放水能成的出手时刻区间 [a, b]：第 k tick 开头脚还没落地（h_k > 0），眼睛到落点顶面 ≤ 4.5（射线够得着）。
     * 放下后落地那一步结束时碰到水即清摔落（LivingEntity.fall 先 checkWaterState），与落速无关。没有返回 null
     */
    public static int[] waterWindow(double h, double vy) {
        int a = -1, b = -1;
        for (int k = 0; k <= 60; k++) {
            double hk = heightAfter(h, vy, k);
            if (hk <= 0) break;
            if (hk + EYE <= REACH) {
                if (a < 0) a = k;
                b = k;
            }
        }
        return a < 0 ? null : new int[]{a, b};
    }

    // ---------------- 鞘翅 ----------------

    public static final double GLIDE_GRAVITY = 0.08;
    /** 滑翔中竖直速度高于它时摔落距离压到 1（LivingEntity.tickGliding → limitFallDistance） */
    public static final double GLIDE_SAFE_VY = -0.5;

    /**
     * 从脚高 h、竖直速度 vy 起自由落体移动 openTick 次后进入滑翔（平视），落地前竖直速度能不能拉到 GLIDE_SAFE_VY 以上
     * （原版滑翔中 vy 高于它摔落距离才清零；带着更快的下沉触地照累计距离摔）
     */
    public static boolean glideLevelsOff(double h, double vy, int openTick) {
        for (int t = 0; t < openTick; t++) {
            h += vy;
            if (h <= 0) return false;
            vy = nextFallVy(vy);
        }
        double[] v = {0.3, vy, 0};
        for (int t = 0; t < 200; t++) {
            if (v[1] > GLIDE_SAFE_VY) return true;
            h += v[1];
            if (h <= 0) return false;
            glideStep(v, 0, 0);
        }
        return false;
    }

    /** 滑翔一 tick 的速度（LivingEntity.calcGlidingVelocity）；v = {vx, vy, vz}，原地改写 */
    public static void glideStep(double[] v, double yaw, double pitch) {
        glideStep(v, direction(yaw, pitch));
    }

    public static void glideStep(double[] v, Vec3 look) {
        // THRUST1228
        double hl = look.horizontalLength();
        double speed2 = v[0] * v[0] + v[2] * v[2];
        if (speed2 < 9e-6) v[0] = v[2] = speed2 = 0;
        if (Math.abs(v[1]) < .003) v[1] = 0;
        double hv = Math.sqrt(speed2);
        double c2 = hl * hl;
        v[1] += GLIDE_GRAVITY * (-1 + c2 * 0.75);
        if (v[1] < 0 && hl > 0) {
            double k = v[1] * -0.1 * c2;
            v[0] += look.x() * k / hl;
            v[1] += k;
            v[2] += look.z() * k / hl;
        }
        if (look.y() > 0 && hl > 0) {
            double k = hv * look.y() * 0.04;
            v[0] += -look.x() * k / hl;
            v[1] += k * 3.2;
            v[2] += -look.z() * k / hl;
        }
        if (hl > 0) {
            v[0] += (look.x() / hl * hv - v[0]) * 0.1;
            v[2] += (look.z() / hl * hv - v[2]) * 0.1;
        }
        v[0] *= 0.99;
        v[1] *= 0.98;
        v[2] *= 0.99;
    }

    /** 一次滑翔模拟的结果：落地前飞过的水平距离、tick 数、落地时的摔落伤害（未减伤）、落地竖直 / 水平速度 */
    public record Landing(double dist, int ticks, int damage, double vy, double hv) {}

    /**
     * 转头速度（度 / tick）：规划时俯仰按这个速度转向想要的角度，不是瞬间到位（视角经 B1 的 AimModel；aim 档 1 设计上慢，
     * 90° 的峰值约 13°/tick、平均约 7°/tick；取偏慢的 5，合并 B1 后 GameTest 按 10 / 6 规划时档 1 鞘翅偶尔拉起来不及、落地摔 1.8–2.6）
     */
    public static final double PITCH_RATE = 5;

    /** COMPOSE1227 */
    public static int turnTicks(java.util.function.IntUnaryOperator estimate, double angle) {
        return Math.max(1, estimate == null ? (int) Math.ceil(angle / PITCH_RATE)
                : estimate.applyAsInt((int) Math.ceil(angle)));
    }

    @FunctionalInterface
    public interface TurnLeft {
        double after(double angle, int ticks);
    }

    public static double turnLeft(TurnLeft estimate, double angle, int ticks) {
        return ticks <= 0 ? angle : estimate == null ? Math.max(0, angle - PITCH_RATE * ticks) : estimate.after(angle, ticks);
    }

    /**
     * 拉起那一下按 AimModel 的主运动建模：Fitts 时长 N = FLARE_SPEED·(1.2 + 2.4·log₂(1 + A/10)) tick（aim 档 1 的 a、b、w），
     * 轨迹是最小加加速度曲线（头几 tick 几乎不动）。FLARE_SPEED 取转头慢的兵（aim.speed 对数正态中位 1、σ 0.2 的 +2σ ≈ 1.5）。
     * 按每 tick 5° 匀速模拟时，拉起前半段实际转得比模拟慢，GameTest 种子 205 / 209 档 1 拉起来不及、落地摔 2.2
     */
    public static final double FLARE_SPEED = 1.5;

    static int flareTicks(double amp) {
        return Math.max(1, (int) Math.round(FLARE_SPEED * (1.2 + 2.4 * Math.log(1 + amp / 10) / Math.log(2))));
    }

    /** 最小加加速度位置曲线 s(τ) = 10τ³ − 15τ⁴ + 6τ⁵，τ 截断到 [0, 1] */
    static double minJerk(double t) {
        if (t <= 0) return 0;
        if (t >= 1) return 1;
        return t * t * t * (10 - 15 * t + 6 * t * t);
    }

    /**
     * 在 2D 平面（沿航向）模拟滑翔到落地：脚离地 h、水平速度 hv、竖直速度 vy、当前摔落距离 fd、当前俯仰 pitch0；高于 flareAt 想要 dive 俯仰，
     * 到 flareAt 及以下想要 flare（拉起后竖直速度 > −0.2 时改 settle）；实际俯仰每 tick 最多转 PITCH_RATE。地面按平的算。600 tick 内不落地返回 null
     */
    public static Landing glide(double h, double hv, double vy, double fd, double pitch0, double dive, double flareAt, double flare, double settle) {
        double[] v = {0, vy, hv};
        double x = 0, pitch = pitch0, from = 0;
        boolean flared = false, settling = false;
        int at = 0, n = 1;
        for (int t = 1; t <= 600; t++) {
            if (v[1] > GLIDE_SAFE_VY && fd > 1) fd = 1;
            if (!flared && h <= flareAt) {
                flared = true;
                at = t;
                from = pitch;
                n = flareTicks(Math.abs(flare - pitch));
            }
            if (flared && v[1] > -0.2) settling = true;
            if (flared && !settling) {
                // 拉起：最小加加速度曲线，第 1 tick 走 s(1/N)
                pitch = from + (flare - from) * minJerk((t - at + 1.0) / n);
            } else {
                double want = !flared ? dive : settle;
                pitch += Math.max(-PITCH_RATE, Math.min(PITCH_RATE, want - pitch));
            }
            glideStep(v, 0, pitch);
            double dy = v[1];
            if (h + dy <= 0) {
                double f = h / -dy;
                fd += h;
                return new Landing(x + f * v[2], t, fallDamage(fd), v[1], Math.hypot(v[0], v[2]));
            }
            h += dy;
            x += v[2];
            if (dy < 0) fd -= dy;
        }
        return null;
    }

    /** 规划：俯冲角 + 最晚还安全的拉起高度 */
    public record GlidePlan(double dive, double flareAt, double dist) {}

    public static final double FLARE_PITCH = -35, SETTLE_PITCH = 15;
    /** 规划里最陡的俯冲角：再陡拉起要转的角度太大，转头慢的兵来不及 */
    public static final int MAX_DIVE = 60;
    /** 拉起高度在"最晚还安全"之上留的余量（格）：AimModel 的漂移与转头时长的波动 */
    public static final double FLARE_MARGIN = 2.0;

    /**
     * 从当前状态起最晚还能安全落地（摔落伤害 0）的拉起高度；一直不拉也安全返回 0，怎么拉都不安全返回 NaN。
     * 按 0.25 格步长从低往高找第一个安全的
     */
    public static double latestFlare(double h, double hv, double vy, double fd, double pitch0, double dive) {
        for (double at = 0; at <= h + 0.25; at += 0.25) {
            Landing l = glide(h, hv, vy, fd, pitch0, dive, at, FLARE_PITCH, SETTLE_PITCH);
            if (l != null && l.damage() == 0) return at;
        }
        return Double.NaN;
    }

    /** W5R-G1 */
    public static double flarePitch(double vy) {
        return vy > -.2 ? SETTLE_PITCH : FLARE_PITCH;
    }

    /**
     * 选俯冲角（0–80°，5° 一档）：每个角都在最晚安全拉起高度 + margin 拉起，取落点离 dist 最近的；都不安全返回 null
     */
    public static GlidePlan planGlide(double h, double hv, double vy, double fd, double pitch0, double dist, double margin) {
        GlidePlan best = null;
        double bestErr = Double.POSITIVE_INFINITY;
        for (int dive = 0; dive <= MAX_DIVE; dive += 5) {
            double at = latestFlare(h, hv, vy, fd, pitch0, dive);
            if (Double.isNaN(at)) continue;
            double flareAt = at == 0 ? 0 : at + margin;
            Landing l = glide(h, hv, vy, fd, pitch0, dive, flareAt, FLARE_PITCH, SETTLE_PITCH);
            if (l == null || l.damage() > 0) continue;
            double err = Math.abs(l.dist() - dist);
            if (err < bestErr) {
                bestErr = err;
                best = new GlidePlan(dive, flareAt, l.dist());
            }
        }
        return best;
    }

    // ---------------- 箭（0.8.6 弓，design/pvp_skills_0806.md §5） ----------------

    /**
     * 满弓的箭：初速 3.0（BowItem 拉满 pullProgress 1 × 3.0）、每 tick 重力 0.05、空气中阻力 × 0.99；出手点在眼高 − 0.1（PersistentProjectileEntity 的构造）。
     * 每 tick 先按当前速度走一步，再乘阻力、减重力（PersistentProjectileEntity.tick 的顺序；与"先减重力再乘阻力"每 tick 只差 0.0005 格/tick）。
     * 散布（发散 1.0 的高斯，约 ±0.4°）与射手自身速度不算：拉弓时站定
     */
    public static final double ARROW_SPEED = 3.0, ARROW_GRAVITY = 0.05, ARROW_DRAG = 0.99, ARROW_EYE_DROP = 0.1;
    public static final double CROSSBOW_ARROW_SPEED = 3.15;

    /** 原版弓蓄力 useTicks 后的箭初速（BowItem.getPowerForTime(t) * 3.0；t ≥ 20 为满弓 3.0） */
    public static double bowSpeed(int useTicks) {
        if (useTicks <= 0) return 0.0;
        double f = Math.min(1.0, useTicks / 20.0);
        double power = Math.min(1.0, (f * f + 2.0 * f) / 3.0);
        return power * ARROW_SPEED;
    }
    public static final double TRIDENT_THROW_SPEED = 2.5;

    /** 俯仰 pitch 满弓射出的箭飞到水平距离 dist 时比出手点高多少、用了几 tick（带小数，tick 内线性插值）；200 tick 内飞不到返回 null */
    public static double[] arrowAt(double pitch, double dist) {
        return arrowAt(pitch, dist, ARROW_SPEED);
    }

    public static double[] arrowAt(double pitch, double dist, double speed) {
        if (dist <= 0) return new double[]{0, 0};
        double p = Math.toRadians(pitch);
        double h = Math.cos(p) * speed, v = -Math.sin(p) * speed;
        double x = 0, y = 0;
        for (int t = 1; t <= 200; t++) {
            if (x + h >= dist) {
                double f = (dist - x) / h;
                return new double[]{y + f * v, t - 1 + f};
            }
            x += h;
            y += v;
            h *= ARROW_DRAG;
            v = v * ARROW_DRAG - ARROW_GRAVITY;
            if (h < 1e-4) return null;
        }
        return null;
    }

    /**
     * 打到水平 dist、比出手点高 dy 处的最平弹道俯仰（从低头往抬头扫，第一处高度够到 dy 的再二分）；够不着（抬到最高也不够）返回 NaN。
     * 平射弹道的飞行时间最短，对移动目标的提前量误差最小
     */
    public static double arrowPitch(double dist, double dy) {
        return arrowPitch(dist, dy, ARROW_SPEED);
    }

    public static double arrowPitch(double dist, double dy, double speed) {
        double prev = Double.NaN;
        // 有重力和阻力，弹道总在直线下方：从比直线低 2° 处开始往上扫（更低的不可能够到）
        double start = Math.min(89, Math.ceil(-Math.toDegrees(Math.atan2(dy, dist))) + 2);
        for (double p = start; p >= -80; p -= 1) {
            double[] a = arrowAt(p, dist, speed);
            if (a != null && a[0] >= dy) {
                if (Double.isNaN(prev)) return p;
                double lo = p, hi = prev;
                for (int i = 0; i < 40; i++) {
                    double mid = (lo + hi) / 2;
                    double[] m = arrowAt(mid, dist, speed);
                    if (m != null && m[0] >= dy) lo = mid;
                    else hi = mid;
                }
                return lo;
            }
            prev = p;
        }
        return Double.NaN;
    }

    /**
     * 带提前量的满弓瞄准：目标（瞄的那一点）此刻在出手点的 (dx, dy, dz)，每 tick 位移 (vx, vy, vz)（调用方由观测位置差分得出），
     * age = 从这次观测到箭射出还要几 tick（视图延迟 + 输入延迟 + 还没拉满的 tick）。按"射出后飞 t tick 时目标到了哪"迭代求 t，
     * 返回 {yaw, pitch, 飞行 tick}；够不着 null
     */
    public static double[] arrowAim(double dx, double dy, double dz, double vx, double vy, double vz, double age) {
        return arrowAim(dx, dy, dz, vx, vy, vz, age, ARROW_SPEED);
    }

    public static double[] arrowAim(double dx, double dy, double dz, double vx, double vy, double vz, double age, double speed) {
        double t = Math.hypot(dx, dz) / speed;
        double[] out = null;
        for (int i = 0; i < 10; i++) {
            double k = age + t;
            double px = dx + vx * k, py = dy + vy * k, pz = dz + vz * k;
            double d = Math.hypot(px, pz);
            double pitch = arrowPitch(d, py, speed);
            if (Double.isNaN(pitch)) return null;
            double[] a = arrowAt(pitch, d, speed);
            if (a == null) return null;
            out = new double[]{yawTo(px, pz), pitch, a[1]};
            if (Math.abs(a[1] - t) < 1e-3) break;
            t = a[1];
        }
        return out;
    }

    /** AIM1226：匀速直线弹体（弩射的烟花）的瞄准解，参数和返回同 arrowAim；追不上为 null */
    public static double[] straightAim(double dx, double dy, double dz, double vx, double vz, double age, double speed) {
        double px = dx + vx * age, pz = dz + vz * age;
        double a = speed * speed - vx * vx - vz * vz, b = px * vx + pz * vz;
        if (a <= 0) return null;
        double t = (b + Math.sqrt(b * b + a * (px * px + dy * dy + pz * pz))) / a;
        px += vx * t;
        pz += vz * t;
        return new double[]{yawTo(px, pz), -Math.toDegrees(Math.atan2(dy, Math.hypot(px, pz))), t};
    }

    /** AIM1226：dist 格外，偏开 blocks 格对应的角度 */
    public static double offAngle(double blocks, double dist) {
        return Math.toDegrees(Math.atan2(blocks, Math.max(1, dist)));
    }

    /** 玩家身体的半宽与半高 */
    public static final double BODY_HALF_WIDTH = 0.3, BODY_HALF_HEIGHT = 0.9;

    // ---------------- 重锤（docs/MACE.md §3） ----------------

    /** 重锤触发下落加成的摔落距离门槛（MaceItem.shouldDealAdditionalDamage，严格大于） */
    public static final double SMASH_MIN_FALL = 1.5;
    /** 重锤的攻击伤害属性（基础 1 + 修饰 5）与满蓄力下落暴击倍率 */
    public static final double MACE_ATTACK = Mechanics.baseDamage("mace"), CRIT = 1.5;

    /**
     * 重锤的下落加成（MaceItem.getBonusAttackDamage）：d ≤ 3：4d；3 &lt; d ≤ 8：12 + 2(d − 3)；d &gt; 8：22 + (d − 8)；
     * 再加密度每格 0.5 + 0.5(级 − 1)。d ≤ 1.5 没有加成
     */
    public static double maceBonus(double d, int density) {
        if (d <= SMASH_MIN_FALL) return 0;
        double per = density > 0 ? 0.5 + 0.5 * (density - 1) : 0;
        return DiveForecast.maceBonus(d) + per * d;
    }

    // CONTACT1228
    public static final double CRIT_CHARGE = 0.9;

    public static double smashRaw(double fall, int density, double charge, boolean mayCrit) {
        double base = MACE_ATTACK * (0.2 + 0.8 * charge * charge);
        return (base + maceBonus(fall, density)) * (mayCrit && charge > CRIT_CHARGE ? CRIT : 1);
    }

    /** 风爆每级把砸中的人弹起约几格（原版重锤附魔） */
    public static final double WIND_BURST_RISE = 7;

    /**
     * 护甲之后的伤害（DamageUtil.getDamageLeft）：有效护甲 g = clamp(armor − dmg / (2 + 韧性 / 4), 0.2 armor, 20)，减伤比例 g / 25，
     * 破甲每级把这个比例减 0.15（EnchantmentHelper.getArmorEffectiveness，夹在 [0, 1]）；再乘保护附魔的 (1 − min(点数, 20) / 25)
     */
    public static double afterArmor(double dmg, double armor, double toughness, int breach, double protection) {
        double g = Math.max(armor * 0.2, Math.min(20, armor - dmg / (2 + toughness / 4)));
        double eff = Math.max(0, Math.min(1, g / 25 - 0.15 * breach));
        return protect(dmg * (1 - eff), protection);
    }

    /**
     * 摔落 d 时一下满蓄力下落锤击打在下界合金 + 保护 IV 身上的伤害：density / breach 是命中时这把锤的实际等级。
     * PlayerEntity.attack 在154先加物品的下落加成，188再对整项乘暴击；普通附魔伤害在193另加。
     */
    public static double smashVsNetherite(double d, int density, int breach) {
        return afterNetherite(smashRaw(d, density, 1, true), breach);
    }

    static double afterNetherite(double raw, int breach) {
        return afterArmor(raw, 20, 12, breach, 16);
    }

    // ---------------- 烟花（MACE.md §3「烟花加速」） ----------------

    /** THRUST1228 */
    public static final int THRUST_DELAY = 2;

    public static void carryFirework(double[] v, Vec3 lastLook, int moved, int left) {
        if (moved > 0 && moved <= left) fireworkStep(v, lastLook);
    }

    /** 滑翔中烟花推进一 tick：v += look × 0.1 + (look × 1.5 − v) × 0.5（FireworkRocketEntity.tick）；v 原地改写 */
    public static void fireworkStep(double[] v, Vec3 look) {
        v[0] += look.x() * 0.1 + (look.x() * 1.5 - v[0]) * 0.5;
        v[1] += look.y() * 0.1 + (look.y() * 1.5 - v[1]) * 0.5;
        v[2] += look.z() * 0.1 + (look.z() * 1.5 - v[2]) * 0.5;
    }

    /** 默认烟花（飞行时长 1）的推进寿命 10 × (1 + 1) + rand(6) + rand(7)：20–31 tick，平均 25.5 */
    public static final int FIREWORK_LIFE_MIN = 20, FIREWORK_LIFE_MAX = 31;

    /** 飞行时长 d 的烟花推进寿命 10 × (d + 1) + rand(6) + rand(7)（FireworkRocketEntity 构造）：最短 / 平均 / 最长 */
    public static int fireworkLifeMin(int flight) {
        return 10 * (Math.max(0, flight) + 1);
    }

    public static double fireworkLifeMean(int flight) {
        return fireworkLifeMin(flight) + 5.5;
    }

    public static int fireworkLifeMax(int flight) {
        return fireworkLifeMin(flight) + 11;
    }

    // ---------------- 风弹跳（MACE.md §4.2；GameTest AC-P2-4 标定） ----------------

    /**
     * 风弹跳的峰高（格，脚离起跳面）按起跳相对扔的 tick Δ：作者本地 Δ = 0 中位 11.25（n = 74）、只扔不跳 6.06（n = 113），
     * 其余按 AC-P2-4 的 GameTest 回写（ac_p2_windjump_calib）。key：Integer.MIN_VALUE = 只扔不跳
     */
    public static double windJumpPeak(int delta) {
        if (delta == Integer.MIN_VALUE) return WIND_PEAK_THROW_ONLY;
        return switch (delta) {
            case -1 -> 5.477;
            case 0 -> WIND_PEAK_D0;
            case 1 -> WIND_PEAK_D1;
            case 2 -> WIND_PEAK_D2;
            default -> WIND_PEAK_THROW_ONLY;
        };
    }

    public static final int WIND_JUMP_DELAY = 2;
    /** 风弹跳：到顶 8.8 格；从起手到离地 8 tick（ac_wind1218） */
    public static final double WIND_APEX = 8.8, WIND_VY = speedFor(WIND_APEX);
    public static final int WIND_PREP = 8;

    /** 升到 rise 格要的起跳速度 */
    public static double speedFor(double rise) {
        double lo = 0, hi = 4;
        for (int i = 0; i < 40; i++) {
            double m = (lo + hi) / 2;
            if (rise(m) < rise) lo = m;
            else hi = m;
        }
        return hi;
    }

    public static final double WIND_PEAK_D0 = 6.951, WIND_PEAK_D1 = 9.092, WIND_PEAK_D2 = 12.087, WIND_PEAK_THROW_ONLY = 6.073;

    // ---------------- 珍珠风弹（MACE.md §4.12） ----------------

    /** 一次珍珠风弹的结果：传送点离出手眼睛的高度与水平距离（格）、传送在珍珠出手后第几 tick；没撞上为 null */
    public record PearlWind(double dy, double dist, int tick) {}

    /** 风弹的碰撞箱半宽 0.15625 加投掷物命中余量 0.3 */
    static final double WIND_HIT_HALF = 0.15625 + 0.3;

    /**
     * 站在地面先扔珍珠（俯仰 pearlPitch）、k tick 后同一 yaw 扔风弹（俯仰 windPitch）：珍珠撞上风弹那一 tick 传送到珍珠上一 tick 的位置。
     * 模型（techniques #20、DESCEND §2 的珍珠 / 风弹弹道）：珍珠出手点眼高 − 0.1，每 tick 竖直 −0.03 → ×0.99 → 移动；风弹出手点眼睛、
     * 1.5 格 / tick 直线；新生成的实体当 tick 不动；每 tick 珍珠先动（先生成的先 tick），珍珠这一步的线段落进风弹（外扩 0.3）的方框里就算撞上。
     * 在 2D（沿 yaw 的水平距离 x、竖直 y）里算，120 tick 内没撞上返回 null
     */
    public static PearlWind pearlWind(double pearlPitch, double windPitch, int k) {
        double pp = Math.toRadians(pearlPitch), wp = Math.toRadians(windPitch);
        double px = 0, py = -PEARL_EYE_DROP, pvx = Math.cos(pp) * PEARL_SPEED, pvy = -Math.sin(pp) * PEARL_SPEED;
        double wx = 0, wy = 0, wvx = Math.cos(wp) * WIND_SPEED, wvy = -Math.sin(wp) * WIND_SPEED;
        for (int t = 1; t <= 120; t++) {
            // 珍珠出手那一 tick（t = 0）不动；风弹在 t = k 出手、那一 tick 不动
            pvx *= PEARL_DRAG;
            pvy = nextPearlVy(pvy);
            double nx = px + pvx, ny = py + pvy;
            if (t > k && segmentHitsBox(px, py, nx, ny, wx, wy, WIND_HIT_HALF)) return new PearlWind(py, px, t);
            px = nx;
            py = ny;
            if (t > k) {
                wx += wvx;
                wy += wvy;
            }
            if (py < -64) return null;
        }
        return null;
    }

    /** 线段 (x0, y0)–(x1, y1) 与以 (cx, cy) 为中心、半宽 h 的方框相交（2D slab 法） */
    static boolean segmentHitsBox(double x0, double y0, double x1, double y1, double cx, double cy, double h) {
        double t0 = 0, t1 = 1;
        double[] p0 = {x0 - cx, y0 - cy}, d = {x1 - x0, y1 - y0};
        for (int i = 0; i < 2; i++) {
            if (Math.abs(d[i]) < 1e-12) {
                if (Math.abs(p0[i]) > h) return false;
                continue;
            }
            double a = (-h - p0[i]) / d[i], b = (h - p0[i]) / d[i];
            if (a > b) {
                double tmp = a;
                a = b;
                b = tmp;
            }
            t0 = Math.max(t0, a);
            t1 = Math.min(t1, b);
            if (t0 > t1) return false;
        }
        return true;
    }

    /**
     * 斜扔珍珠风弹：给定珍珠俯仰与 k，扫风弹俯仰（−90° 到 30°，0.25° 一步）找撞上且传送点水平距离最接近 want 的；
     * 竖直扔（pearlPitch ≤ −89）时风弹也竖直。都撞不上返回 NaN
     */
    public static double pearlWindPitch(double pearlPitch, int k, double want) {
        if (pearlPitch <= -89) return pearlWind(pearlPitch, pearlPitch, k) == null ? Double.NaN : pearlPitch;
        double best = Double.NaN, err = Double.POSITIVE_INFINITY;
        for (double q = -90; q <= 30; q += 0.25) {
            PearlWind r = pearlWind(pearlPitch, q, k);
            if (r == null) continue;
            double e = Math.abs(r.dist() - want);
            if (e < err) {
                err = e;
                best = q;
            }
        }
        return best;
    }

    /** 一发烟花的推力 tick（B3-2b；原版 FireworkRocketEntity 寿命 10 × (flight + 1) + rand(6) + rand(7) 的均值） */
    public static double boostTicks(int flight) {
        return 10.0 * (Math.max(0, flight) + 1) + 5.5;
    }

    /**
     * 鞘翅俯仰 −90° 竖直上升、竖直速度 vy、推力还剩 boost tick 时到顶点还升多少格（B3-2b）。原版：推力每 tick v += 0.1·look + (1.5·look − v)·0.5，
     * 竖直滑翔 vy −= 0.08、× 0.98（俯仰 −90° 时 cos² = 0，没有升力项）
     */
    public static double boostRise(double vy, double boost) {
        double y = 0;
        for (int t = 0; t < 400 && (vy > 0 || t < boost); t++) {
            vy = climbStep(vy, t < boost);
            if (vy > 0) y += vy;
        }
        return y;
    }

    /** 俯仰 −90° 竖直滑翔一 tick 后的竖直速度（boosted = 这一 tick 有烟花推） */
    private static double climbStep(double vy, boolean boosted) {
        if (boosted) vy = vy * 0.5 + 0.85;
        return nextFallVy(vy);
    }

    /** W4-E：竖直爬升放不放新的一发：只凭现有上升速度（不再推）升不到还差的 rise 格才放 */
    public static boolean climbFires(double rise, double vy) {
        return rise > boostRise(vy, 0);
    }

    /**
     * W4-E：竖直爬升的结果。reaches = 脚升到 rise；bonked = 碰到顶；ticks = 起飞到脚回落到 rise（到不了 = 连续 stall tick 没再升高、放弃）的 tick；
     * rockets = 放了几发；apex = 脚的最高点
     */
    public record ClimbOutcome(boolean reaches, boolean bonked, int ticks, int rockets, double apex) {}

    /**
     * W4-E：从竖直速度 vy 起竖直爬向脚上方 rise 格：按 climbFires 放 flight 级烟花（每发推 boostTicks tick），到 rise 后不再放、余劲冲到顶再落回 rise。
     * room = 脚能升到的最高处（顶的底面 − 滑翔碰撞箱高；∞ = 露天）：撞顶那一 tick 停在 room、竖直速度清零，推力还在就一直顶着。flight &lt; 0 = 没有烟花
     */
    public static ClimbOutcome climb(double rise, double vy, int flight, double room, int stall) {
        double y = 0, top = 0, best = 0;
        int boost = 0, rockets = 0, since = 0;
        boolean up = false, bonked = false;
        for (int t = 0; t < 1200; t++) {
            if (!up && y >= rise) up = true;
            if (up && vy <= 0 && y <= Math.max(rise, 0)) return new ClimbOutcome(true, bonked, t, rockets, top);
            if (!up) {
                if (y > best + 0.5) { best = y; since = t; }
                else if (t - since > stall || flight < 0 && vy <= 0) return new ClimbOutcome(false, bonked, t, rockets, top);
                if (flight >= 0 && boost <= 0 && climbFires(rise - y, vy)) { boost = (int) Math.ceil(boostTicks(flight)); rockets++; }
            }
            vy = climbStep(vy, boost-- > 0);
            y += vy;
            if (y > room) { y = room; vy = 0; bonked = true; }
            top = Math.max(top, y);
        }
        return new ClimbOutcome(false, bonked, 1200, rockets, top);
    }
}
