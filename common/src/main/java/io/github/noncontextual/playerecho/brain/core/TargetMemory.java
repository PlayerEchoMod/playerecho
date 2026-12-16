package io.github.noncontextual.playerecho.brain.core;

/**
 * 目标记忆（4c，docs/SKILLS.md §3.8.2），每兵一份，纯计算。每份只记一个目标：看得见时记下看到的位置与速度；看不见时兵只知道
 * 最后看见的位置，按当时的速度往前推最多 extrapTicks tick，再往后就停在那里；听到它的声音时把位置换成听到的大致位置（没有速度）。
 * 走到估计的位置还没看见就算"到了"，开始四处看；遗忘按危险率：看不见、也没听到的每个 tick 以 1 / forgetMean 的概率忘掉，
 * 到了地方还没找到时危险率乘 searchHazard。四处看的视线由 lookYaw 给（经 AimModel 转过去）。
 */
public final class TargetMemory {
    /**
     * @param extrapTicks  看不见后按最后的速度外推的最长 tick
     * @param forgetMean   本兵的平均遗忘时间（tick，每兵抽一次）
     * @param searchHazard 到了估计位置、还没找到时危险率的倍数
     * @param arriveRadius 离估计位置多近（水平格）算到了
     * @param graceTicks   最后看见 / 听到之后这么多 tick 内不忘（刚看见的人半秒后就忘不合理）
     */
    public record Params(int extrapTicks, double forgetMean, double searchHazard, double arriveRadius, int graceTicks) {
        public Params(int extrapTicks, double forgetMean, double searchHazard, double arriveRadius) {
            this(extrapTicks, forgetMean, searchHazard, arriveRadius, 0);
        }
    }

    private final Params p;
    private int id = -1;
    private Vec3 fix, vel = Vec3.ZERO;
    private long fixTick, searchUntil;
    private double floorY;
    private int pearlId = -1;
    private Vec3 pearlAt;
    private long pearlSeen, pearlUntil;
    private static final int SEARCH_TICKS = 120;
    private long maceAt = Long.MIN_VALUE;

    public long fixTick() { return fixTick; }

    public boolean recent(long tick) {
        return known() && tick - fixTick < p.graceTicks();
    }

    public void sawMace(long tick) { maceAt = tick; }

    public boolean remembersMace(long tick) {
        return maceAt != Long.MIN_VALUE && tick - maceAt <= 600; // 30 seconds of weapon recognition, independent of position
    }
    private boolean seen, arrived, checked;
    private long lookUntil = Long.MIN_VALUE;
    private double lookOffset;
    private int lookSteps;
    private long orientUntil = Long.MIN_VALUE, nextOrient = Long.MIN_VALUE;
    private Vec3 orientAt;
    private int orientSource = -1;
    private Vec3 checkedWind, orientWindPos;

    public boolean orienting(long tick) { return tick < orientUntil; }

    public void holdOrientation(Vec3 point, long until, long next) {
        orientAt = point;
        orientUntil = until;
        nextOrient = next;
    }

    public Vec3 orientation(Snapshot s, double horizontal, double vertical) {
        if (orienting(s.tick)) {
            if (orientSource < 0 && orientAt != null && orientWindPos != null
                    && Notice.onScreen(s.self.eye, s.self.yaw, s.self.pitch, orientAt, horizontal, vertical)) {
                checkedWind = orientWindPos;
            }
            return orientAt;
        }
        if (orientSource < 0 && orientWindPos != null) {
            checkedWind = orientWindPos;
            orientWindPos = null;
        }
        if (s.tick < nextOrient && (!recent(s.tick) || checked)) return null;
        return orientPoint(s, horizontal, vertical);
    }

    public TargetMemory(Params p) {
        this.p = p;
    }

    public Params params() {
        return p;
    }

    /** 换了目标（或没有目标，id = −1）：记忆清空 */
    public void track(int id) {
        if (id == this.id) return;
        this.id = id;
        pearlId = -1;
        maceAt = Long.MIN_VALUE;
        clearPosition();
    }

    public void clearPosition() {
        holdOrientation(null, Long.MIN_VALUE, Long.MIN_VALUE);
        fix = pearlAt = null;
        checkedWind = orientWindPos = null;
        orientSource = -1;
        vel = Vec3.ZERO;
        seen = arrived = checked = false;
        lookUntil = Long.MIN_VALUE;
        lookSteps = 0;
        lastRoll = Long.MIN_VALUE;
    }

    public int id() {
        return id;
    }

    /** 这一 tick 看见了：位置（看到的那一帧）与每 tick 位移 */
    public void saw(long tick, Vec3 pos, Vec3 vel) {
        saw(tick, pos, vel, Double.NEGATIVE_INFINITY);
    }

    public void saw(long tick, Vec3 pos, Vec3 vel, double floorY) {
        this.floorY = pos.y() >= floorY ? floorY : Double.NEGATIVE_INFINITY;
        // 找到了正在搜的人就交还视角，其他人的线索和风弹仍按原时长看。
        if (orientSource == id && orienting(tick)) holdOrientation(null, Long.MIN_VALUE, nextOrient);
        if (tick > pearlUntil) pearlAt = null;
        fix = pos;
        this.vel = vel;
        fixTick = tick;
        searchUntil = tick + SEARCH_TICKS;
        seen = true;
        arrived = checked = false;
        lookSteps = 0;
    }

    public boolean newPearl(int entityId) {
        return entityId > pearlId;
    }

    /** 看见飞行物不等于看见投掷者。仍看得到人时，预测点只留到预计落地。 */
    public void pearl(long tick, int owner, int entityId, boolean visible, Vec3 at, Vec3 velocity, double groundY) {
        if (!visible || owner != id || !newPearl(entityId)) return;
        var landing = Ballistics.pearlLanding(at, velocity, groundY);
        if (landing == null) return;
        pearlId = entityId;
        pearlSeen = tick;
        pearlUntil = tick + (long) Math.ceil(landing.ticks());
        pearlAt = landing.at();
        if (!seen) unseen();
    }

    public void unseen() {
        seen = false;
        if (pearlAt != null) {
            locate(pearlSeen, pearlAt, false);
            pearlAt = null;
        }
    }

    /** 听到了它：位置换成听到的大致位置（没有速度），重新去那里找 */
    public void heard(long tick, Vec3 at) {
        locate(tick, at, false);
    }

    /** 刚挨了目标一下：立刻中断旧的慢速扫视与定向保持，马上转向受击来源 */
    public void heardHit(long tick, Vec3 at) {
        holdOrientation(null, Long.MIN_VALUE, Long.MIN_VALUE);
        locate(tick, at, true);
    }

    /** Boss 战点名特权只给搜索位置，不能证明看见身体或触发听觉事件。 */
    public void bossLock(long tick, Vec3 at) {
        locate(tick, at, false);
        searchUntil = tick + SEARCH_TICKS;
    }

    private void locate(long tick, Vec3 at, boolean forceTurn) {
        boolean keepSweep = !forceTurn && arrived && fix != null && at.sub(fix).length() <= 2.5;
        seen = false;
        if (fix == null) searchUntil = tick + SEARCH_TICKS;
        fix = at;
        vel = Vec3.ZERO;
        fixTick = tick;
        arrived = checked = false;
        if (keepSweep) return;
        lookUntil = Long.MIN_VALUE;
        lookOffset = 0;
        lookSteps = 0;
    }

    public boolean seen() {
        return seen;
    }

    /** 有过位置（看见过或听到过） */
    public boolean known() {
        return fix != null;
    }

    /** 估计位置：最后看见 / 听到的位置按当时的速度外推 min(经过的 tick, extrapTicks)；不知道时为 null */
    public Vec3 belief(long tick) {
        if (fix == null) return null;
        long dt = Math.max(0, Math.min(tick - fixTick, p.extrapTicks()));
        Vec3 at = fix.add(vel.scale(dt));
        return vel.y() < 0 && at.y() < floorY ? new Vec3(at.x(), floorY, at.z()) : at;
    }

    /**
     * 看不见时：走到估计位置附近就算到了（之后开始四处看，危险率变大）。三维（BF1128 #4）：水平 ≤ arriveRadius，且估计位置那人的身体（脚 → 脚 + BODY）
     * 离我眼睛高度不超过 ARRIVE_GAP——坑底正上方 3 格的人不算到了，接着交给导航
     */
    public void arrive(long tick, Vec3 self) {
        if (!seen) arrived = arrivedAt(tick, self);
    }

    public boolean arrivedAt(long tick, Vec3 self) {
        if (fix == null) return false;
        Vec3 b = belief(tick);
        double eye = self.y() + EYE, gap = Math.max(0, Math.max(b.y() - eye, eye - (b.y() + BODY)));
        // 跳起时短暂够高，落回坑底后要继续接近。
        return gap <= ARRIVE_GAP && (arrived || Math.hypot(b.x() - self.x(), b.z() - self.z()) <= p.arriveRadius());
    }

    /** 站立眼高、身高（原版玩家，物理量）与「到了」允许的眼到身体竖直间隙（格） */
    static final double EYE = 1.62, BODY = 1.8, ARRIVE_GAP = 1.0;

    public boolean arrived() {
        return arrived;
    }

    /** 仅试算失视。点名可跳过随机遗忘，不能延长搜索期限。保留目标后由 searched 记时。 */
    public boolean lost(long tick, Rng rng, boolean named, boolean atFix) {
        if (fix != null && tick >= searchUntil) return true;
        if (named && fix != null || recent(tick)) return false;
        long elapsed = lastRoll == Long.MIN_VALUE ? 1 : Math.max(1, Math.min(20, tick - lastRoll));
        double h = Math.min(1, (atFix ? p.searchHazard() : 1) / Math.max(1, p.forgetMean()));
        // LOD 降频时两次掷签之间隔了几 tick，就按这几 tick 的累计概率掷（一审 #10）
        return rng.nextDouble() < 1 - Math.pow(1 - h, elapsed);
    }

    private long lastRoll = Long.MIN_VALUE;

    public void searched(long tick) { lastRoll = tick; }

    /**
     * 四处看：以 baseYaw 为中心，每 hold tick 换边，先扫两侧再查身后，保留更大的 swing。
     * 返回这一 tick 要看的 yaw（度）
     */
    public double lookYaw(long tick, double baseYaw, int hold, double swing) {
        if (tick >= lookUntil) {
            lookSteps++;
            double span = Math.max(swing, lookSteps == 1 ? 85.0 : lookSteps == 2 ? 95.0 : 155.0);
            lookOffset = lookOffset > 0 ? -span : span;
            lookUntil = tick + Math.max(1, hold);
        }
        return baseYaw + lookOffset;
    }

    public boolean checked() {
        return checked;
    }

    /** Look above a launch point, not into the ground. A burst never moves the combat target. */
    public Vec3 orientPoint(Snapshot s, double horizontal, double vertical) {
        Vec3 eye = s.self.eye;
        Vec3 point = null;
        Vec3 windRaw = null;
        for (var v : s.searchCues) {
            if (v.windBurst() && v.pos().equals(checkedWind)) continue;
            Vec3 at = v.pos().add(new Vec3(0, EYE, 0));
            if (v.windBurst()) {
                double up = Math.max(EYE, Vec3.horizontalDistance(eye, at) * Math.tan(Math.toRadians(vertical)));
                at = new Vec3(at.x(), Math.max(at.y(), eye.y() + up), at.z());
                if (Notice.onScreen(eye, s.self.yaw, s.self.pitch, at, horizontal, vertical)) {
                    checkedWind = v.pos();
                    continue;
                }
            }
            if (point == null || at.sub(eye).length() < point.sub(eye).length()) {
                point = at;
                orientSource = v.sourceId();
                windRaw = v.windBurst() ? v.pos() : null;
            }
        }
        orientWindPos = windRaw;
        if (point == null && !seen && known() && s.target() != null && s.target().id == id) {
            Vec3 mem = belief(s.tick).add(new Vec3(0, EYE, 0));
            if (Notice.onScreen(eye, s.self.yaw, s.self.pitch, mem, horizontal, vertical)) checked = true;
            else if (!checked && (!arrived || recent(s.tick))) {
                point = mem;
                orientSource = id;
            }
        }
        return point == null || Notice.onScreen(eye, s.self.yaw, s.self.pitch, point, horizontal, vertical) ? null : point;
    }

    /** After arrival sweep the horizon (steps 1-3); if target may be overhead, interleave sky scans from step 4+. */
    public float searchPitch(boolean above, double verticalHalf) {
        if (above && lookSteps >= 4 && lookSteps % 2 == 0) return (float) -Math.min(60.0, Math.max(verticalHalf, 50.0));
        return !checked && lookSteps <= 2 && above && lookOffset > 0 ? (float) -verticalHalf : 0;
    }

    /** 下一次换视线的 tick 到了（宿主据此抽下一次的 hold / swing） */
    public boolean lookDue(long tick) {
        return tick >= lookUntil;
    }
}
