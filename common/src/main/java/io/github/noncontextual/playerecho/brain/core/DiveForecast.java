package io.github.noncontextual.playerecho.brain.core;

/**
 * 防锤的落点 / 伤害预报（design/mace_defence_drift_design.md A2，机制核对 §0.1）：纯函数，输入只有看得见的量与自己的装备。
 * 弹道步与 MaceKit.physics 同一公式（先移动、再 vy ← (vy − 0.08)·0.98、水平 × 0.91；单元测试逐位对照）；
 * 滑翔步照 LivingEntity.calcGlidingVelocity（先算速度、再移动）。
 */
public final class DiveForecast {
    public static final double G = 0.08, DRAG_Y = 0.98, DRAG_XZ = 0.91;
    /** 实体交互距离（眼睛到碰撞箱最近点） */
    public static final double REACH = 3.0;
    /** 锤加成的下落门槛（MaceItem.shouldDealAdditionalDamage：fallDistance > 1.5 且不在滑翔） */
    public static final double MIN_FALL = 1.5;
    public static final int HORIZON = 40;
    /** 玩家站立眼高、碰撞箱半宽 / 高 */
    public static final double EYE = 1.62, HALF = 0.3, HEIGHT = 1.8;
    /** 地面上自己速度的每 tick 衰减（地面滑度 0.6 × 0.91） */
    public static final double GROUND_DECAY = 0.546;

    private DiveForecast() {}

    /** 一个物体：位置、速度（格 / tick） */
    public record Body(double x, double y, double z, double vx, double vy, double vz) {
        public Body withVel(double nvx, double nvy, double nvz) {
            return new Body(x, y, z, nvx, nvy, nvz);
        }
    }

    /**
     * 看到的位置差 → 下一步要用的速度：非滑翔时原版先移动再更新速度，位置差是更新前的速度，补一次更新；
     * 滑翔时先更新再移动，位置差就是当前速度
     */
    public static Body observed(double x, double y, double z, double dx, double dy, double dz, boolean gliding) {
        return gliding ? new Body(x, y, z, dx, dy, dz) : new Body(x, y, z, dx * DRAG_XZ, (dy - G) * DRAG_Y, dz * DRAG_XZ);
    }

    /** 非滑翔空中一步：先按速度移动，再更新速度 */
    public static Body ballisticStep(Body b) {
        return new Body(b.x + b.vx, b.y + b.vy, b.z + b.vz, b.vx * DRAG_XZ, (b.vy - G) * DRAG_Y, b.vz * DRAG_XZ);
    }

    /** 滑翔一步（calcGlidingVelocity，俯仰 / 偏航保持不变）：先算新速度、再移动 */
    public static Body glideStep(Body b, double yawDeg, double pitchDeg) {
        double yaw = Math.toRadians(yawDeg), pitch = Math.toRadians(pitchDeg);
        double lx = -Math.sin(yaw) * Math.cos(pitch), lz = Math.cos(yaw) * Math.cos(pitch);
        double h = Math.sqrt(lx * lx + lz * lz), speedH = Math.sqrt(b.vx * b.vx + b.vz * b.vz);
        double l = Math.cos(pitch);
        l *= l;
        double vx = b.vx, vy = b.vy + G * (-1 + l * 0.75), vz = b.vz;
        if (vy < 0 && h > 0) {
            double m = vy * -0.1 * l;
            vx += lx * m / h;
            vy += m;
            vz += lz * m / h;
        }
        if (pitch < 0 && h > 0) {
            double m = speedH * -Math.sin(pitch) * 0.04;
            vx += -lx * m / h;
            vy += m * 3.2;
            vz += -lz * m / h;
        }
        if (h > 0) {
            vx += (lx / h * speedH - vx) * 0.1;
            vz += (lz / h * speedH - vz) * 0.1;
        }
        vx *= 0.99;
        vy *= 0.98;
        vz *= 0.99;
        return new Body(b.x + vx, b.y + vy, b.z + vz, vx, vy, vz);
    }

    /** 眼睛 (ex, ey, ez) 到脚下在 (x, y, z) 的玩家碰撞箱最近点的距离 */
    public static double eyeToBox(double ex, double ey, double ez, double x, double y, double z) {
        double dx = Math.max(0, Math.abs(ex - x) - HALF), dz = Math.max(0, Math.abs(ez - z) - HALF);
        double dy = ey < y ? y - ey : ey > y + HEIGHT ? ey - y - HEIGHT : 0;
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    /** 自己 k tick 后的位置：保持当前水平速度并按地面 / 空中衰减，竖直不动（站在平地上的估计） */
    public static double[] selfAt(Body me, boolean onGround, int k) {
        double f = onGround ? GROUND_DECAY : DRAG_XZ;
        double s = Math.abs(1 - f) < 1e-12 ? k : (1 - Math.pow(f, k)) / (1 - f);
        return new double[]{me.x + me.vx * s, me.y, me.z + me.vz * s};
    }

    /** 一次推演的结果：接触 tick（没有为 −1）、接触时的下落距离、接触时他的脚下位置与我的预测位置 */
    public record Contact(int tick, double fall, double x, double y, double z, double mx, double mz) {
        public static final Contact NONE = new Contact(-1, 0, 0, 0, 0, 0, 0);

        public boolean hit() {
            return tick >= 0;
        }
    }

    /**
     * 从 b 开始弹道推演 HORIZON − start tick：每 tick 后若下落距离 &gt; 1.5、眼睛到我预测碰撞箱 ≤ REACH 就是接触（返回从 0 起算的 tick），
     * 落到地面（我的脚高 floor）先于接触则无接触。fall0 = 起点已有的下落距离；start = 起点在整段推演里的 tick 偏移
     */
    public static Contact ballistic(Body b, double fall0, Body me, boolean meOnGround, double floor, int start) {
        double fall = fall0;
        for (int k = start + 1; k <= HORIZON; k++) {
            Body n = ballisticStep(b);
            if (n.y < b.y) fall += b.y - n.y;
            b = n;
            if (b.y <= floor) return Contact.NONE;
            double[] m = selfAt(me, meOnGround, k);
            if (fall > MIN_FALL && eyeToBox(b.x, b.y + EYE, b.z, m[0], m[1], m[2]) <= REACH) return new Contact(k, fall, b.x, b.y, b.z, m[0], m[2]);
        }
        return Contact.NONE;
    }

    /** 两分支的预报：ETA_min / ETA_max（无接触为 −1）与最早的那次接触 */
    public record Forecast(int etaMin, int etaMax, Contact first) {
        public static final Forecast NONE = new Forecast(-1, -1, Contact.NONE);

        public double fallAtMin() {
            return first.fall();
        }

        public boolean threat() {
            return etaMin >= 0;
        }
    }

    /**
     * A2：不在滑翔 → 只算弹道；在滑翔 → 俯仰 / 偏航保持滑翔，任一 tick j 换甲转弹道（换甲到出锤至少 1 tick），
     * 取所有转入点里最早 / 最晚的接触。glideBranch = false（档 2）时把滑翔者也当弹道
     */
    public static Forecast forecast(Body diver, boolean gliding, double yaw, double pitch, double fallEst, Body me, boolean meOnGround,
                                    double floor, boolean glideBranch) {
        if (!gliding || !glideBranch) {
            Contact c = ballistic(diver, gliding ? 1 : fallEst, me, meOnGround, floor, 0);
            return c.hit() ? new Forecast(c.tick(), c.tick(), c) : Forecast.NONE;
        }
        int lo = -1, hi = -1;
        Contact first = Contact.NONE;
        double fall = fallEst;
        Body b = diver;
        for (int j = 0; j < HORIZON; j++) {
            // 第 j tick 换甲：从这一 tick 的位置起弹道，第 j + 1 tick 起才可能出锤
            Contact c = ballistic(b, fall, me, meOnGround, floor, j);
            if (c.hit()) {
                if (lo < 0 || c.tick() < lo) {
                    lo = c.tick();
                    first = c;
                }
                hi = Math.max(hi, c.tick());
            }
            Body n = glideStep(b, yaw, pitch);
            // 滑翔中 vy > −0.5 时原版把摔落距离压到 1（limitFallDistance）
            fall = n.vy > -0.5 ? 1 : fall + Math.max(0, b.y - n.y);
            b = n;
            if (b.y <= floor) break;
        }
        return lo < 0 ? Forecast.NONE : new Forecast(lo, hi, first);
    }

    /** 起手预报的俯冲水平速度上限（格 / tick，覆盖风弹爆发，AI 助手代定）与扫描步长 */
    public static final double SETUP_U_MAX = 1.2, SETUP_U_STEP = 0.02;

    /** 起手预报的结果：最坏的那条俯冲、它的水平速度（朝我）、俯冲起点（顶点，速度已换成俯冲速度）与起点的摔落距离 / tick 偏移 */
    public record Setup(Forecast forecast, double ux, double uz, Body start, double fall0, int startTick) {}

    /**
     * 档 3 读起手（design/mace_defence_drift_design.md part 9 §1）：他还在上升 / 顶点 / 停滑时，先按弹道推到顶点（vy ≤ 0），
     * 再从顶点以朝我预测位置的水平速度 u ∈ [0, SETUP_U_MAX] 俯冲，取最早接触的一条（同 tick 取接触时离我最近的）。
     * 在滑翔时按"现在停滑"：位置差即当前速度，之后走弹道。没有任何 u 能接触时返回 null
     */
    public static Setup setup(Body diver, double fallEst, Body me, boolean meOnGround, double floor) {
        Body b = diver;
        int k = 0;
        while (b.vy > 0 && k < HORIZON) {
            b = ballisticStep(b);
            k++;
        }
        double fall0 = k == 0 ? fallEst : 0;
        double[] m = selfAt(me, meOnGround, k);
        double hx = m[0] - b.x, hz = m[2] - b.z, hl = Math.hypot(hx, hz);
        Contact best = null;
        Body bestStart = null;
        double bux = 0, buz = 0, bestSep = Double.MAX_VALUE;
        for (double u = 0; u <= SETUP_U_MAX + 1e-9; u += SETUP_U_STEP) {
            double ux = hl > 1e-6 ? u * hx / hl : 0, uz = hl > 1e-6 ? u * hz / hl : 0;
            Body start = b.withVel(ux, Math.min(0, b.vy), uz);
            Contact c = ballistic(start, fall0, me, meOnGround, floor, k);
            if (!c.hit()) continue;
            double sep = Math.hypot(c.x() - c.mx(), c.z() - c.mz());
            if (best == null || c.tick() < best.tick() || c.tick() == best.tick() && sep < bestSep) {
                best = c;
                bestStart = start;
                bestSep = sep;
                bux = ux;
                buz = uz;
            }
            if (hl <= 1e-6) break;
        }
        return best == null ? null : new Setup(new Forecast(best.tick(), best.tick(), best), bux, buz, bestStart, fall0, k);
    }

    /** 疾跑加速度（0.1 × 1.3）：地面每 tick 位移 = v + a，之后 v ← (v + a) × GROUND_DECAY */
    public static final double SPRINT_ACCEL = 0.13;

    /**
     * 侧闪推演（part 9 §4）：他从 b（整段推演第 start tick 的状态、已有摔落 fall0）起走弹道，我在第 go tick 之后朝 (dx, dz) 疾跑
     * （之前按当前水平速度在地面衰减）。逐 tick 按原版接触条件（摔落 &gt; 1.5、眼睛到我碰撞箱 ≤ REACH）查，他落到 floor 之前都没接触 = 让开了
     */
    public static boolean escapes(Body b, double fall0, int start, Body me, double dx, double dz, int go, double floor) {
        double fall = fall0, px = me.x, pz = me.z, vx = me.vx, vz = me.vz;
        for (int k = 1; k <= HORIZON; k++) {
            if (k > go) {
                vx += SPRINT_ACCEL * dx;
                vz += SPRINT_ACCEL * dz;
            }
            px += vx;
            pz += vz;
            vx *= GROUND_DECAY;
            vz *= GROUND_DECAY;
            if (k <= start) continue;
            Body n = ballisticStep(b);
            if (n.y < b.y) fall += b.y - n.y;
            b = n;
            if (fall > MIN_FALL && eyeToBox(b.x, b.y + EYE, b.z, px, me.y, pz) <= REACH) return false;
            if (b.y <= floor) return true;
        }
        return true;
    }

    /**
     * 他砸得动的那些 tick 里，眼睛离我碰撞箱最近时比触及多出几格（负 = 够得着）。我每 tick 的脚下位置由 me 给出，他一路按住朝我的方向键（steer 格 / tick²）：真人和完全体都会边落边拐，
     * 只按直线落算会把跑开高估（COUNTER1218）
     */
    public static double clearance(Body b, double fall0, int start, double[][] me, double floor, double steer) {
        double fall = fall0, gap = Double.POSITIVE_INFINITY;
        for (int k = start + 1; k < me.length; k++) {
            double[] m = me[k];
            double hx = m[0] - b.x, hz = m[2] - b.z, h = Math.hypot(hx, hz);
            if (h > 0.1) b = b.withVel(b.vx + steer * hx / h, b.vy, b.vz + steer * hz / h);
            Body n = ballisticStep(b);
            if (n.y < b.y) fall += b.y - n.y;
            b = n;
            if (fall > MIN_FALL) gap = Math.min(gap, eyeToBox(b.x, b.y + EYE, b.z, m[0], m[1], m[2]) - REACH);
            if (b.y <= floor) break;
        }
        return gap;
    }

    /**
     * 他在滑翔：照此刻的速度直飞，一路朝我拐（turn 格 / tick²），随时能收翅砸下来。只算他离我最近时差多少格够得着；
     * 往上飞的不算，等他低头再说
     */
    public static double glideClearance(Body b, double[][] me, double floor, double turn) {
        double gap = Double.POSITIVE_INFINITY;
        if (b.vy >= 0) return gap;
        for (int k = 1; k < me.length; k++) {
            double[] m = me[k];
            double hx = m[0] - b.x, hz = m[2] - b.z, h = Math.hypot(hx, hz), vx = b.vx, vz = b.vz;
            if (h > 0.1) {
                // 到我这儿还要 left tick：只补差的那点横向速度，不会冲过头
                double left = Math.max(1, (b.y - m[1]) / -b.vy), wx = hx / left - vx, wz = hz / left - vz, w = Math.hypot(wx, wz), f = w <= turn ? 1 : turn / w;
                vx += wx * f;
                vz += wz * f;
            }
            b = new Body(b.x + vx, b.y + b.vy, b.z + vz, vx, b.vy, vz);
            gap = Math.min(gap, eyeToBox(b.x, b.y + EYE, b.z, m[0], m[1], m[2]) - REACH);
            if (b.y <= floor) break;
        }
        return gap;
    }

    // ---------------- 伤害 ----------------

    /** 锤加成（MACE.md §3）：d ≤ 3：4d；3 &lt; d ≤ 8：12 + 2(d − 3)；d &gt; 8：22 + (d − 8)；d ≤ 1.5 为 0 */
    public static double maceBonus(double d) {
        if (d <= MIN_FALL) return 0;
        if (d <= 3) return 4 * d;
        if (d <= 8) return 12 + 2 * (d - 3);
        return 22 + (d - 8);
    }

    /** 锤基础伤害（满冷却） */
    public static final double MACE_BASE = Mechanics.baseDamage("mace");

    /**
     * 打到我身上的伤害：raw 先过护甲（破甲 breachLevel 每级让减伤分数 −0.15）→ 保护 EPF → 抗性提升（等级 resistance，−1 = 无）
     * （DamageUtil.getDamageLeft / getInflictedDamage）
     */
    public static double afterArmor(double raw, double armor, double toughness, int breachLevel, double epf, int resistance) {
        double f = 2 + toughness / 4;
        double g = Math.max(armor * 0.2, Math.min(armor - raw / f, 20));
        double h = Math.max(0, Math.min(1, g / 25 - 0.15 * breachLevel));
        double d = raw * (1 - h);
        d *= 1 - Math.max(0, Math.min(epf, 20)) / 25;
        if (resistance >= 0) d *= Math.max(0, 1 - 0.2 * (resistance + 1));
        return d;
    }

    /**
     * Ê：下落 d 格后出锤，按暴击计（暴击 ×1.5 乘在 基础 + 锤加成 + 密度 之上，§0.1 第 2 行），再过我的护甲。
     * density = 密度等级（每级每格 +0.5），breach = 破甲等级
     */
    public static double maceDamage(double d, int density, int breach, double armor, double toughness, double epf, int resistance) {
        double raw = 1.5 * (MACE_BASE + maceBonus(d) + (d > MIN_FALL ? 0.5 * density * d : 0));
        return afterArmor(raw, armor, toughness, breach, epf, resistance);
    }
}
