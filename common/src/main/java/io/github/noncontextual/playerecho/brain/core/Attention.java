package io.github.noncontextual.playerecho.brain.core;

/**
 * 交战分档 = 注意力档（docs/design/engage_tiers.md）：宿主每 tick 把便宜的事实填进 {@link Facts}，这里按「满 / 半 / 自动驾驶」定档与原因。
 * 只决定这一 tick 要不要决策，不进任何决策输入；不抽随机数、不读时钟。分三段（宿主按段填、成立就停）：{@link #cheap}（自身状态、当前目标、警觉窗）、
 * {@link #scan}（索引里的敌对与队友、各种半档条件）、{@link #pathSimple}（只在本该跳过的 tick 查前路）
 */
public final class Attention {
    private Attention() {}

    /** 档（tier：1 满、2 半、3 自动驾驶、0 没跑）与原因；ordinal 打包进状态画像的键（5 位，≤ 31 项） */
    public enum Reason {
        NONE("-", 0),
        ACTION("T0:action", 1), STEP("T0:step", 1), MACE("T0:mace", 1), NEAR("T0:near", 1), TTC("T0:ttc", 1), AIMED("T0:aimed", 1),
        LOW_HP("T0:lowHp", 1), HAZARD("T0:hazard", 1), PATH("T0:path", 1),
        ALERT_HURT("T0:alert:hurt", 1), ALERT_HIT("T0:alert:hit", 1), ALERT_TARGET("T0:alert:target", 1), ALERT_COMMAND("T0:alert:command", 1),
        ALERT_CALLOUT("T0:alert:callout", 1), ALERT_ALLY("T0:alert:ally", 1), ALERT_LEADER("T0:alert:leader", 1),
        MID("T1:mid", 2), TTC_HALF("T1:ttc", 2), RANGED("T1:ranged", 2), ALLY_FIGHT("T1:allyFight", 2), WATCH("T1:watch", 2), LEADER_TURN("T1:leaderTurn", 2),
        AUTO("T2:auto", 3),
        /** 防爆（design/blast_defence.md §7）：危险爆炸物在 2P + 4 格内、或本军轰炸区覆盖到本兵；放在末尾，不改已有原因的序号 */
        BLAST("T0:blast", 1);

        public final String key, counter, upgrade;
        public final int tier;
        private static final Reason[] ALL = values();

        Reason(String key, int tier) {
            this.key = key;
            this.tier = tier;
            counter = "lod:tier:" + key;
            upgrade = "lod:upgrade:" + key;
        }

        public boolean full() {
            return tier == 1;
        }

        /** 因接触满档（队友的 allyFight 读它） */
        public boolean contact() {
            return this == NEAR || this == TTC || this == AIMED;
        }

        public static Reason of(int ordinal) {
            return ordinal >= 0 && ordinal < ALL.length ? ALL[ordinal] : NONE;
        }
    }

    /** 参数（defaults.json 的 attention 段，AI 助手代定；各键的理由见 engage_tiers.md §9） */
    public record Params(double nearFull, double reach, int ttcFull, int ttcHalf, double midRange, double aimedRange, double aimedDeg, int aimedEvery,
                         double lowHp, int alertTicks, double allyHurtRange, double leaderHurtRange, double allyFightRange, int allyFightEvery,
                         double watchRange, double leaderTurnDeg, int leaderTurnWindow, int leaderTurnHalf, double pathTurnDeg, double pathLateral,
                         double fastSpeed, double fastRange, double hopFall, double hopVy, int hopTicks, double dropDepth, int halfPeriod, int autoPeriod) {

        public Params {
            if (!period(halfPeriod) || !period(autoPeriod)) throw new IllegalArgumentException("attention periods must be 1, 2 or 4 (Brain.phase is mod 4)");
            if (aimedEvery < 1 || allyFightEvery < 1) throw new IllegalArgumentException("attention sampling periods must be >= 1");
        }

        private static boolean period(int p) {
            return p == 1 || p == 2 || p == 4;
        }

        /** need(键) 读一个数（缺键由 need 抛；数据在 defaults.json attention，ContentRegistry 加载时读） */
        public static Params read(java.util.function.ToDoubleFunction<String> need) {
            return new Params(need.applyAsDouble("nearFull"), need.applyAsDouble("reach"), (int) need.applyAsDouble("ttcFull"),
                    (int) need.applyAsDouble("ttcHalf"), need.applyAsDouble("midRange"), need.applyAsDouble("aimedRange"),
                    need.applyAsDouble("aimedDeg"), (int) need.applyAsDouble("aimedEvery"), need.applyAsDouble("lowHp"),
                    (int) need.applyAsDouble("alertTicks"), need.applyAsDouble("allyHurtRange"),
                    need.applyAsDouble("leaderHurtRange"), need.applyAsDouble("allyFightRange"),
                    (int) need.applyAsDouble("allyFightEvery"), need.applyAsDouble("watchRange"),
                    need.applyAsDouble("leaderTurnDeg"), (int) need.applyAsDouble("leaderTurnWindow"),
                    (int) need.applyAsDouble("leaderTurnHalf"), need.applyAsDouble("pathTurnDeg"),
                    need.applyAsDouble("pathLateral"), need.applyAsDouble("fastSpeed"), need.applyAsDouble("fastRange"),
                    need.applyAsDouble("hopFall"), need.applyAsDouble("hopVy"), (int) need.applyAsDouble("hopTicks"),
                    need.applyAsDouble("dropDepth"), (int) need.applyAsDouble("halfPeriod"),
                    (int) need.applyAsDouble("autoPeriod"));
        }

        /** 这一档的决策周期（满 1、半 halfPeriod、自动驾驶 autoPeriod） */
        public int period(Reason r) {
            return r.tier == 2 ? halfPeriod : r.tier == 3 ? autoPeriod : 1;
        }
    }

    /** 当前参数：宿主按内容注册表设（AttentionProbe.params，ContentRegistry.attention）；单测直接设。没设过为 null */
    public static volatile Params params;

    /** 这一 tick 按相位要不要决策：(tick + phase) mod period == 0 */
    public static boolean due(long tick, int phase, int period) {
        return period <= 1 || Math.floorMod(tick + phase, (long) period) == 0;
    }

    /** 宿主每 tick 填的事实（复用，clear 清零）；位置格、速度格/tick（本 tick 与上 tick 的位置差） */
    public static final class Facts {
        public static final int MAX_HOSTILES = 32, PATH_STEPS = 8;
        public long tick;
        // ---- cheap：自身 ----
        /** 精细动作：宿主逐 tick 例外、在用物品、滑翔、水 / 岩浆、骑乘、背包事务、决策侧 ESCAPE 以上或承诺 */
        public boolean action;
        /** 路径步骤要逐 tick 输入（跳坑、垫、搭、挖、游、爬、阶梯、改地形，或寻路器在搭 / 挖 / 脱困） */
        public boolean step;
        /** 锤兵的空战相关（有目标、空战技能、续航 / 拉升 / 逃生 / 下高处、离地） */
        public boolean mace;
        /** 防爆：危险爆炸物在近处或本军轰炸区覆盖到本兵（宿主查共享索引，空表时为假） */
        public boolean blast;
        public boolean onGround;
        public double fallDistance;
        public double x, y, z, vx, vy, vz;
        public double health;
        public int hurtTime;
        /** 距自己上一次打中人过了几 tick（没打过为很大的数） */
        public long sinceAttack = Long.MAX_VALUE / 4;
        /** 当前目标的实体 id（无 −1，换目标的警觉读它）；targetValid = 目标活着、同一世界，t* 是它此刻的位置与速度 */
        public int targetId = -1;
        public boolean targetValid;
        public double tx, ty, tz, tvx, tvy, tvz;
        public long commandSig;
        public boolean callout;
        /** 首领：在场（同世界）、在跟随它、位置、hurtTime、距离 */
        public boolean leader, following;
        public double leaderX, leaderZ, leaderDist;
        public int leaderHurtTime;
        // ---- scan：索引 ----
        public int hostiles;
        public final int[] hid = new int[MAX_HOSTILES];
        public final double[] hx = new double[MAX_HOSTILES], hy = new double[MAX_HOSTILES], hz = new double[MAX_HOSTILES],
                hvx = new double[MAX_HOSTILES], hvy = new double[MAX_HOSTILES], hvz = new double[MAX_HOSTILES];
        /** 朝向单位向量（眼睛起；lookValid = 本 tick 抽查了被瞄） */
        public boolean lookValid;
        public final double[] hlx = new double[MAX_HOSTILES], hly = new double[MAX_HOSTILES], hlz = new double[MAX_HOSTILES];
        /** 手持远程武器 / 在用物品 / 在疾跑 */
        public final boolean[] hRanged = new boolean[MAX_HOSTILES], hUsing = new boolean[MAX_HOSTILES], hSprint = new boolean[MAX_HOSTILES];
        /** 名单满了还有没收进的敌对（视为满档：这么多人在近处） */
        public boolean overflow;
        /** 身边队友挨打过去几 tick（没有为 −1） */
        public int allyHurtAgo = -1;
        /** allyFightRange 内有队友上一 tick 因接触满档；allyValid = 本 tick 抽查了 */
        public boolean allyContact, allyValid;
        public boolean watch;
        /** 远程兵的目标在射程内 */
        public boolean ranged;
        // ---- path：只在本该跳过的 tick 填 ----
        public boolean hasPath;
        public int pathSteps, footY;
        public final int[] px = new int[PATH_STEPS], py = new int[PATH_STEPS], pz = new int[PATH_STEPS];
        /** 平地直走（WALK、不带改地形、不是门） */
        public final boolean[] pWalk = new boolean[PATH_STEPS];

        public void clear(long tick) {
            this.tick = tick;
            action = step = mace = blast = onGround = false;
            fallDistance = x = y = z = vx = vy = vz = health = 0;
            hurtTime = 0;
            sinceAttack = Long.MAX_VALUE / 4;
            targetId = -1;
            targetValid = false;
            tx = ty = tz = tvx = tvy = tvz = 0;
            commandSig = 0;
            callout = leader = following = false;
            leaderX = leaderZ = leaderDist = 0;
            leaderHurtTime = 0;
            hostiles = 0;
            lookValid = overflow = false;
            allyHurtAgo = -1;
            allyContact = allyValid = watch = ranged = false;
            hasPath = false;
            pathSteps = footY = 0;
        }

        /** 收一名敌对；名单满了记 overflow，返回下标（满了 −1） */
        public int hostile(int id, double x, double y, double z, double vx, double vy, double vz) {
            if (hostiles >= MAX_HOSTILES) {
                overflow = true;
                return -1;
            }
            int i = hostiles++;
            hid[i] = id;
            hx[i] = x;
            hy[i] = y;
            hz[i] = z;
            hvx[i] = vx;
            hvy[i] = vy;
            hvz[i] = vz;
            hRanged[i] = hUsing[i] = hSprint[i] = false;
            hlx[i] = hly[i] = hlz[i] = 0;
            return i;
        }

        public void look(int i, double lx, double ly, double lz, boolean ranged, boolean using, boolean sprint) {
            if (i < 0) return;
            hlx[i] = lx;
            hly[i] = ly;
            hlz[i] = lz;
            hRanged[i] = ranged;
            hUsing[i] = using;
            hSprint[i] = sprint;
        }

        public void step(int x, int y, int z, boolean walk) {
            if (pathSteps >= PATH_STEPS) return;
            px[pathSteps] = x;
            py[pathSteps] = y;
            pz[pathSteps] = z;
            pWalk[pathSteps] = walk;
            pathSteps++;
        }
    }

    /** 每兵的状态：警觉窗、事件的上一次观测、首领朝向环、离地计数、抽查缓存、接触记录 */
    public static final class State {
        long alertUntil = Long.MIN_VALUE;
        Reason alertWhy = Reason.NONE;
        int lastHurt, lastLeaderHurt, lastTarget = Integer.MIN_VALUE;
        long lastCommand;
        boolean seenCommand, lastCallout, wasOnGround = true, landed;
        int airTicks;
        long aimedUntil = Long.MIN_VALUE, allyUntil = Long.MIN_VALUE;
        // 首领位置环：下标 tick mod RING，记 tick 以认空档
        static final int RING = 13;
        final double[] lx = new double[RING], lz = new double[RING];
        final long[] lt = new long[RING];
        long leaderHalfUntil = Long.MIN_VALUE;
        /** 首领最近两 tick 在走（跟随时路的终点跟着挪，pathSimple 不按「路走完要停」算） */
        boolean leaderMoving;
        long contactAt = Long.MIN_VALUE, contactBefore = Long.MIN_VALUE;
        /** 本次的档（宿主记，剖析与队友读） */
        public Reason last = Reason.NONE;

        public State() {
            java.util.Arrays.fill(lt, Long.MIN_VALUE);
        }

        /** 这一 tick 因接触满档（宿主在定档后调） */
        public void mark(long tick, Reason r) {
            last = r;
            if (!r.contact() || contactAt == tick) return;
            contactBefore = contactAt;
            contactAt = tick;
        }

        /** tick 那一 tick 是否因接触满档 */
        public boolean contactAt(long tick) {
            return contactAt == tick || contactBefore == tick;
        }

        public long alertUntil() {
            return alertUntil;
        }

        void alert(long at, Reason why, int ticks) {
            long until = at + ticks;
            if (until < alertUntil) return;
            alertUntil = until;
            alertWhy = why;
        }
    }

    /**
     * 第一段（便宜的）：更新事件与首领环，判自身的精细动作、锤、离地、当前目标的近 / TTC、警觉窗。满档返回原因，否则 NONE（要接着 {@link #scan}）
     */
    public static Reason cheap(State s, Facts f, Params k) {
        long t = f.tick;
        events(s, f, k);
        boolean grounded = f.onGround;
        // 着地那一 tick（上一 tick 离地）：mustDecide 读，落地要决策；不改档
        s.landed = grounded && !s.wasOnGround;
        s.wasOnGround = grounded;
        s.airTicks = grounded ? 0 : s.airTicks + 1;
        if (f.action) return Reason.ACTION;
        if (f.step) return Reason.STEP;
        if (f.mace) return Reason.MACE;
        if (f.blast) return Reason.BLAST;
        if (!grounded && (f.fallDistance > k.hopFall || f.vy > k.hopVy || s.airTicks > k.hopTicks)) return Reason.ACTION;
        if (f.targetValid) {
            double d = dist(f.x, f.y, f.z, f.tx, f.ty, f.tz);
            if (d <= k.nearFull) return Reason.NEAR;
            if (ttc(f, f.tx, f.ty, f.tz, f.tvx, f.tvy, f.tvz, d, k) <= k.ttcFull) return Reason.TTC;
        }
        if (s.alertUntil >= t) return s.alertWhy;
        return Reason.NONE;
    }

    /** 第二段：索引里的敌对（近 / TTC / 被瞄 / 残血）、队友挨打的警觉、半档条件；返回满档原因或半 / 自动驾驶的原因 */
    public static Reason scan(State s, Facts f, Params k) {
        long t = f.tick;
        if (f.allyHurtAgo >= 0) s.alert(t - f.allyHurtAgo, Reason.ALERT_ALLY, k.alertTicks);
        if (s.alertUntil >= t) return s.alertWhy;
        if (f.overflow) return Reason.NEAR;
        double minD = Double.POSITIVE_INFINITY, minT = Double.POSITIVE_INFINITY;
        boolean aimed = false;
        double cos = Math.cos(Math.toRadians(k.aimedDeg));
        for (int i = 0; i < f.hostiles; i++) {
            double d = dist(f.x, f.y, f.z, f.hx[i], f.hy[i], f.hz[i]);
            if (d < minD) minD = d;
            double tt = ttc(f, f.hx[i], f.hy[i], f.hz[i], f.hvx[i], f.hvy[i], f.hvz[i], d, k);
            if (tt < minT) minT = tt;
            if (f.lookValid && !aimed && d <= k.aimedRange && d > 1e-6 && (f.hRanged[i] || f.hUsing[i] || f.hSprint[i])) {
                double ux = (f.x - f.hx[i]) / d, uy = (f.y - f.hy[i]) / d, uz = (f.z - f.hz[i]) / d;
                aimed = f.hlx[i] * ux + f.hly[i] * uy + f.hlz[i] * uz >= cos;
            }
        }
        if (minD <= k.nearFull) return Reason.NEAR;
        if (minT <= k.ttcFull) return Reason.TTC;
        if (f.lookValid) s.aimedUntil = aimed ? t + k.aimedEvery - 1 : Long.MIN_VALUE;
        if (s.aimedUntil >= t) return Reason.AIMED;
        if (f.health <= k.lowHp && minD <= k.midRange) return Reason.LOW_HP;
        if (minD <= k.midRange) return Reason.MID;
        if (minT <= k.ttcHalf) return Reason.TTC_HALF;
        if (f.ranged) return Reason.RANGED;
        if (f.allyValid) s.allyUntil = f.allyContact ? t + k.allyFightEvery - 1 : Long.MIN_VALUE;
        if (s.allyUntil >= t) return Reason.ALLY_FIGHT;
        if (f.watch) return Reason.WATCH;
        if (s.leaderHalfUntil >= t) return Reason.LEADER_TURN;
        return Reason.AUTO;
    }

    /** 两段连着跑（单测与不分段的调用方用；宿主为了省事分段填） */
    public static Reason evaluate(State s, Facts f, Params k) {
        Reason r = cheap(s, f, k);
        return r != Reason.NONE ? r : scan(s, f, k);
    }

    /**
     * 第三段（只在本该跳过的 tick）：落地那一 tick、或前路不简单，这一 tick 要决策（返回 true）。前路简单 = 前方 L = period × 水平速度 + 1 格内
     * 的步骤都是同高的平地直走、横向偏差 ≤ pathLateral、L 处的步骤与移动方向夹角 ≤ pathTurnDeg；没有路（直线走）算简单；有路但几乎不动、或路在 L 内走完，不简单
     */
    public static boolean mustDecide(State s, Facts f, Params k, int period) {
        if (s.landed) return true;
        return !pathSimple(f, k, period, f.following && s.leaderMoving);
    }

    public static boolean pathSimple(Facts f, Params k, int period) {
        return pathSimple(f, k, period, false);
    }

    /** endOk = 路的终点在跟着走（跟随首领、首领在走）：路在 L 内走完不算要停 */
    public static boolean pathSimple(Facts f, Params k, int period, boolean endOk) {
        if (!f.hasPath) return true;
        double speed = Math.hypot(f.vx, f.vz);
        if (speed < 0.03) return false;
        double hx = f.vx / speed, hz = f.vz / speed, look = period * speed + 1, cos = Math.cos(Math.toRadians(k.pathTurnDeg));
        for (int i = 0; i < f.pathSteps; i++) {
            double dx = f.px[i] + 0.5 - f.x, dz = f.pz[i] + 0.5 - f.z;
            double along = dx * hx + dz * hz;
            if (along < -0.5) continue;
            if (!f.pWalk[i] || f.py[i] != f.footY) return false;
            if (Math.abs(dx * hz - dz * hx) > k.pathLateral) return false;
            double d = Math.hypot(dx, dz);
            if (d >= look) return along >= cos * d;
        }
        return endOk;
    }

    /** 事件 → 警觉窗；首领转向 / 停 / 起步 → 半档窗 */
    private static void events(State s, Facts f, Params k) {
        long t = f.tick;
        int a = k.alertTicks;
        // 挨打：hurtTime 上升（新的一下把它设回 10）
        if (f.hurtTime > 0 && f.hurtTime > s.lastHurt) s.alert(t, Reason.ALERT_HURT, a);
        s.lastHurt = f.hurtTime;
        if (f.sinceAttack <= a) s.alert(t - f.sinceAttack, Reason.ALERT_HIT, a);
        if (s.lastTarget != Integer.MIN_VALUE && f.targetId != s.lastTarget) s.alert(t, Reason.ALERT_TARGET, a);
        s.lastTarget = f.targetId;
        if (s.seenCommand && f.commandSig != s.lastCommand) s.alert(t, Reason.ALERT_COMMAND, a);
        s.lastCommand = f.commandSig;
        s.seenCommand = true;
        if (f.callout && !s.lastCallout) s.alert(t, Reason.ALERT_CALLOUT, a);
        s.lastCallout = f.callout;
        int lh = f.leader && f.leaderDist <= k.leaderHurtRange ? f.leaderHurtTime : 0;
        if (lh > 0 && lh > s.lastLeaderHurt) s.alert(t, Reason.ALERT_LEADER, a);
        s.lastLeaderHurt = lh;
        leaderTurn(s, f, k);
    }

    /** 首领朝向：现在（t 与 t−2 的位移）对 window tick 前（同样两 tick 位移）；夹角 > leaderTurnDeg 或一动一停 → 半档 leaderTurnHalf tick */
    private static void leaderTurn(State s, Facts f, Params k) {
        long t = f.tick;
        int r = State.RING;
        if (!f.leader || !f.following) {
            java.util.Arrays.fill(s.lt, Long.MIN_VALUE);
            s.leaderMoving = false;
            return;
        }
        int i = (int) Math.floorMod(t, (long) r);
        s.lx[i] = f.leaderX;
        s.lz[i] = f.leaderZ;
        s.lt[i] = t;
        int b0 = (int) Math.floorMod(t - 2, (long) r);
        s.leaderMoving = s.lt[b0] == t - 2 && Math.hypot(s.lx[i] - s.lx[b0], s.lz[i] - s.lz[b0]) > 0.08;
        int w = k.leaderTurnWindow;
        if (w + 2 >= r) w = r - 3;
        long[] need = {t - 2, t - w, t - w - 2};
        for (long n : need) if (s.lt[(int) Math.floorMod(n, (long) r)] != n) return;
        int b = (int) Math.floorMod(t - 2, (long) r), c = (int) Math.floorMod(t - w, (long) r), d = (int) Math.floorMod(t - w - 2, (long) r);
        double nx = s.lx[i] - s.lx[b], nz = s.lz[i] - s.lz[b], ox = s.lx[c] - s.lx[d], oz = s.lz[c] - s.lz[d];
        double nl = Math.hypot(nx, nz), ol = Math.hypot(ox, oz);
        boolean nm = nl > 0.08, om = ol > 0.08;
        boolean turned = nm && om && (nx * ox + nz * oz) / (nl * ol) < Math.cos(Math.toRadians(k.leaderTurnDeg));
        if (turned || nm != om) s.leaderHalfUntil = Math.max(s.leaderHalfUntil, t + k.leaderTurnHalf);
    }

    /** 到近战距离的 tick 数：closing = max(相对接近速度, 自己的接近速度)；不在接近为无穷 */
    static double ttc(Facts f, double hx, double hy, double hz, double hvx, double hvy, double hvz, double d, Params k) {
        if (d <= k.reach) return 0;
        double ux = (f.x - hx) / d, uy = (f.y - hy) / d, uz = (f.z - hz) / d;
        double rel = (hvx - f.vx) * ux + (hvy - f.vy) * uy + (hvz - f.vz) * uz;
        double own = -(f.vx * ux + f.vy * uy + f.vz * uz);
        double closing = Math.max(rel, own);
        return closing <= 1e-6 ? Double.POSITIVE_INFINITY : (d - k.reach) / closing;
    }

    private static double dist(double ax, double ay, double az, double bx, double by, double bz) {
        double dx = ax - bx, dy = ay - by, dz = az - bz;
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }
}
