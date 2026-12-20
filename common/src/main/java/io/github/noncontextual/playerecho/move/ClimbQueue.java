package io.github.noncontextual.playerecho.move;

import io.github.noncontextual.playerecho.brain.control.nav.NavBudget;
import io.github.noncontextual.playerecho.brain.control.nav.NavProf;
import io.github.noncontextual.playerecho.brain.control.nav.Path;
import io.github.noncontextual.playerecho.brain.control.nav.PathFollow;
import io.github.noncontextual.playerecho.brain.control.nav.PathReuse;
import io.github.noncontextual.playerecho.brain.control.route.ClimbSlotTable;
import io.github.noncontextual.playerecho.brain.core.AtomFailMemory;
import io.github.noncontextual.playerecho.brain.core.Crowd;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.SwitchRegistry;
import io.github.noncontextual.playerecho.brain.data.NullTuning;
import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import io.github.noncontextual.playerecho.brain.perception.ItemFacts;
import java.util.UUID;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/** 往高处搭的名额：一处同时只让几名 Bot 改地形往上搭，其余的照走得上去的路走，或在周围一圈上等并让开持有者的道 */
public final class ClimbQueue {
    interface Walk { boolean find(ServerPlayer p, Vec3 dest, int now); }

    private final PlanState plan;
    private final PathFollow follow;
    private final Navigator.Host host;
    private final Supplier<AtomFailMemory> atomFails;
    private final Walk walk;
    private UUID owner;

    ClimbQueue(PlanState plan, Navigator.Host host, Supplier<AtomFailMemory> atomFails, Walk walk) {
        this.plan = plan;
        follow = plan.follow;
        this.host = host;
        this.atomFails = atomFails;
        this.walk = walk;
    }

    private static NullTuning TUNE() { return NullTuning.get(); }

    /** 每次寻路开始时调一次 */
    void begin(UUID me) {
        owner = me;
        waiting = false;
    }

    /** 没名额：站圈上等，或照只走路的路走 */
    public boolean withoutSlot() { return mode != ClimbMode.NONE; }

    boolean waiting() { return waiting; }

    /** 持有名额、没在等：往上搭的搜索没到终点时按持有者处理 */
    boolean holder(ServerPlayer p) {
        return ON && mode == ClimbMode.NONE && ClimbSlots.TABLE.holds(p.getUUID());
    }

    /** 持有者在头几步内被挤开 */
    void shoved(ServerPlayer p, int step) {
        if (step > LANE_STEPS || !ClimbSlots.TABLE.holds(p.getUUID())) return;
        holderShoves++;
        NavProf.note("nav:climb:holderShove");
    }

    /** 最近 40 tick 内寻过路且在等 */
    boolean queued(int now) { return mode == ClimbMode.WAIT && now - waitedAt <= 40; }

    /** 等候方位与重试抖动用的随机流；没设时用固定种子 */
    private Rng navRng = Rng.of(new java.util.SplittableRandom(0x5EA2CL));

    public void rng(Rng rng) {
        navRng = rng;
    }

    /** 对照：-Dplayerecho.navClimbSlots=false 关掉名额。ColumnClimb 管的那一段不经过这里 */
    public static boolean ON = !"false".equals(SwitchRegistry.property("playerecho.navClimbSlots"));
    /** 等的兵站的那一圈：离首领格 RING_R 格；已经在 RING_MIN–RING_MAX 之间就原地站着；只走路的试探最多展开 WALK_TRY_NODES 个节点 */
    static final double RING_R = 7, RING_MIN = 6, RING_MAX = 10;
    /** 等候圈按人数放大：宿主每 tick 给倍数 */
    double crowd = 1;
    private int platformR = Crowd.PLATFORM_MIN;

    public void crowd(double scale, int platformRadius) {
        crowd = scale;
        platformR = platformRadius;
    }

    public int platformR() { return platformR; }

    private double ringR() { return RING_R * crowd; }
    private double ringMin() { return RING_MIN * crowd; }
    private double ringMax() { return RING_MAX * crowd; }
    static final int WALK_TRY_NODES = 1024;
    /** GameTest：放宽搜索的次数、因搭不上去让出名额的次数 */
    public int wideFallbacks, yields;
    /** 持名额时连着几轮往上搭的搜索没到终点；采纳完整的改地形路后清零 */
    int failedChains;
    /** 持有者到了：目的地比脚高不超过这么多格 */
    static final double CLIMB_ARRIVE_DY = 1.5;
    static final double CLIMB_PARTIAL_GAIN = 2;
    /** 持有者离目的地水平这么近、搜索撞上限时，原地加深再找一次 */
    static final double CLIMB_DEEP_NEAR = 5;
    /** 同一处两次只走路试探至少隔几 tick（全处共用，见 ClimbSlotTable.probeTurn） */
    static final int PROBE_EVERY = 20;

    enum ClimbMode { NONE, WAIT, WALK }

    ClimbMode mode = ClimbMode.NONE;
    /** 本 tick 没名额：不改地形、不跟首领足迹 */
    private boolean waiting;
    Vec3 waitAt;
    private double waitCx, waitCz, waitTurn;

    /** 现在持有名额 */
    public boolean held() {
        return owner != null && ClimbSlots.TABLE.holds(owner);
    }

    /** 拿到名额返回 dest；没拿到就不改地形，隔 climbRetry tick 找一次只走路的路，找不到返回圈上的等候点 */
    Vec3 gate(ServerPlayer p, Vec3 dest, boolean wanted, BlockPos leaderCell, int now) {
        UUID me = p.getUUID();
        // 离目的地高差 ≤ CLIMB_ARRIVE_DY 才算到了：柱顶差一两格时不放名额
        double rise = dest.y - p.getY();
        boolean need = wanted && host.terrainAllowed(p) && !host.inFlight(p)
                && (rise > TUNE().climbSlotMinRise || rise > CLIMB_ARRIVE_DY && ClimbSlots.TABLE.holds(me));
        if (!need) {
            if (Navigator.trace.enabled() && ClimbSlots.TABLE.holds(me)) Navigator.trace.event(p, now, String.format(java.util.Locale.ROOT, "C release rise=%.1f wanted=%s", rise, wanted));
            leave(me);
            return dest;
        }
        Path fp = follow.path();
        // 完整的走路路要通到目的地的高度才算数：首领刚站上高处时手上可能还是去地面站位的路
        boolean walkPath = fp != null && fp.complete() && !PlanState.hasEdits(fp) && fp.last().y() >= dest.y - CLIMB_ARRIVE_DY;
        if (mode == ClimbMode.WALK) {
            if (walkPath || plan.search != null && !plan.search.edits()) {
                waiting = true;
                return dest;
            }
            // 只走路的路丢了：回去等，不起整条搜索
            plan.invalidate(PlanState.Reason.DISENGAGE);
            mode = ClimbMode.WAIT;
            plan.climbReset(atomFails.get(), dest, now);
        }
        // 手上是走得上去的完整路：不需要名额，照原样走
        if (mode == ClimbMode.NONE && walkPath) {
            ClimbSlots.TABLE.release(me);
            return dest;
        }
        double cx = leaderCell != null ? leaderCell.getX() + 0.5 : dest.x, cz = leaderCell != null ? leaderCell.getZ() + 0.5 : dest.z;
        int ay = leaderCell != null ? leaderCell.getY() : Mth.floor(dest.y);
        boolean heldBefore = Navigator.trace.enabled() && ClimbSlots.TABLE.holds(me);
        boolean held = ClimbSlots.TABLE.request(WorldScope.id(p), Mth.floor(cx), ay, Mth.floor(cz), me, p.position().distanceTo(dest),
                Mth.floor(p.getY() + 0.01), ItemFacts.blockCount(p), TUNE().climbSlots, TUNE().climbSlotShare, now);
        if (Navigator.trace.enabled() && heldBefore && !held) Navigator.trace.event(p, now, "C lost " + ClimbSlots.TABLE.lastLoss(me));
        if (Navigator.trace.enabled() && !heldBefore && !held && mode == ClimbMode.NONE && ClimbSlots.TABLE.lastLoss(me).equals("ttl")) Navigator.trace.event(p, now, "C lost ttl");
        if (held) {
            if (mode != ClimbMode.NONE) {
                mode = ClimbMode.NONE;
                waitAt = null;
                NavProf.note("nav:climb:granted");
                if (Navigator.trace.enabled()) Navigator.trace.event(p, now, "C granted");
            }
            // 登记自己的道，等的兵让开
            if (LANES) ClimbSlots.TABLE.lane(me, laneOf(p, cx, cz), now);
            return dest;
        }
        if (mode != ClimbMode.WAIT) {
            // 刚开始等：手上的改地形路 / 搜索作废，马上试一次只走路的路
            plan.invalidate(PlanState.Reason.DISENGAGE);
            mode = ClimbMode.WAIT;
            waitAt = null;
            waitTurn = (navRng.nextDouble() - 0.5) * Math.PI / 2;
            plan.climbReset(atomFails.get(), dest, now);
            NavProf.note("nav:climb:wait");
        }
        // 剩余预算不够一次试完就等下一 tick，不占这一处的试探轮次
        if (plan.climbProbe(atomFails.get(), leaderCell, dest, now) && NavBudget.remaining() >= WALK_TRY_NODES && ClimbSlots.TABLE.probeTurn(me, now, PROBE_EVERY)) {
            if (plan.climbTried(atomFails.get(), leaderCell, dest, now, TUNE().climbRetry, walk.find(p, dest, now))) {
                ClimbSlots.TABLE.probeHit(me, now);
                mode = ClimbMode.WALK;
                waiting = true;
                return dest;
            }
        }
        double ddx = p.getX() - cx, ddz = p.getZ() - cz, dHere = Math.hypot(ddx, ddz);
        // 按 tick 数算，不按决策次数：LOD 下几 tick 才决策一次
        if (dHere < WAIT_MIN_R && p.onGround()) {
            waiterInside++;
            if (insideFrom == Integer.MIN_VALUE) insideFrom = now;
            insideRun = now - insideFrom + 1;
            NavProf.note("nav:climb:waiterInside5");
        } else {
            insideRun = 0;
            insideFrom = Integer.MIN_VALUE;
        }
        // 被人堆推进来、走不回等候点：重选等候点
        boolean pushedIn = LANES && waitAt != null && insideRun >= INSIDE_REPICK;
        if (pushedIn) {
            insideRun = 0;
            insideFrom = now;
        }
        if (waitAt == null || pushedIn || Math.hypot(cx - waitCx, cz - waitCz) > ClimbSlotTable.RADIUS) {
            waitCx = cx;
            waitCz = cz;
            double d = dHere;
            if (d >= ringMin() && d <= ringMax()) waitAt = p.position();
            else {
                // 圈内的沿径向直着往外走，不加转角
                double a = (d < 0.5 ? Math.floorMod(me.getLeastSignificantBits(), 360) * Math.PI / 180 : Math.atan2(ddz, ddx)) + (d < ringMin() ? 0 : waitTurn);
                // 目标半径 2 就算到了，多留 WAIT_OUT 格才停在圈外
                double r = LANES && d < ringMin() ? ringR() + WAIT_OUT : ringR();
                double wx = cx + r * Math.cos(a), wz = cz + r * Math.sin(a);
                // 按 15° 一步左右交替转，避开持有者的道
                if (LANES) {
                    double sign = (me.getLeastSignificantBits() & 1) == 0 ? 1 : -1;
                    for (int j = 1; j <= LANE_TURNS && ClimbSlots.TABLE.laneNear(me, wx, wz, ClimbSlotTable.LANE_HALF, now) != null; j++) {
                        double turn = sign * ((j + 1) / 2) * (j % 2 == 1 ? 1 : -1) * Math.PI / 12;
                        wx = cx + r * Math.cos(a + turn);
                        wz = cz + r * Math.sin(a + turn);
                        laneRings++;
                        NavProf.note("nav:climb:laneRing");
                    }
                }
                // 按地面算高度：兵可能在半截柱子上
                waitAt = new Vec3(wx, waitGround(p, wx, wz), wz);
            }
        }
        // 自己或等候点在持有者的道上：挪到离道 LANE_HALF + 1 格处，不进 RING_MIN 格内
        if (LANES) {
            ClimbSlotTable.LaneHit hit = ClimbSlots.TABLE.laneNear(me, p.getX(), p.getZ(), ClimbSlotTable.LANE_HALF, now);
            double fx = p.getX(), fz = p.getZ();
            if (hit == null) {
                hit = ClimbSlots.TABLE.laneNear(me, waitAt.x, waitAt.z, ClimbSlotTable.LANE_HALF, now);
                fx = waitAt.x;
                fz = waitAt.z;
            }
            if (hit != null) {
                double[] to = ClimbSlotTable.aside(hit, fx, fz, ClimbSlotTable.LANE_HALF + 1, (me.getLeastSignificantBits() & 1) == 0);
                double ox = to[0] - cx, oz = to[1] - cz, od = Math.hypot(ox, oz);
                if (od < ringMin()) {
                    double k = od < 1e-3 ? 0 : (ringMin() + 0.5) / od;
                    to = k == 0 ? new double[]{cx + ringMin() + 0.5, cz} : new double[]{cx + ox * k, cz + oz * k};
                }
                if (Math.hypot(to[0] - waitAt.x, to[1] - waitAt.z) > 0.5) {
                    waitAt = new Vec3(to[0], waitGround(p, to[0], to[1]), to[1]);
                    laneAsides++;
                    NavProf.note("nav:climb:laneAside");
                }
            }
        }
        waiting = true;
        waitedAt = now;
        return waitAt;
    }

    private int waitedAt = Integer.MIN_VALUE / 2;

    /** 等候点地面向上 / 向下最多找几格 */
    static final int WAIT_GROUND_UP = 2, WAIT_GROUND_DOWN = 24;

    /** 等候点那一列的地面高度：从脚高往上 WAIT_GROUND_UP 格起往下找第一格能站的；找不到用脚高 */
    static int waitGround(ServerPlayer p, double x, double z) {
        net.minecraft.world.level.Level w = p.level();
        int fx = Mth.floor(x), fz = Mth.floor(z), base = Mth.floor(p.getY() + 0.01);
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
        if (!w.hasChunk(fx >> 4, fz >> 4)) return base;
        for (int y = base + WAIT_GROUND_UP; y >= base - WAIT_GROUND_DOWN; y--) {
            // 碰到水就停在水面那格，由 dryGoal 投到最近的干地
            if (w.getFluidState(m.set(fx, y, fz)).is(net.minecraft.tags.FluidTags.WATER)) return y;
            m.set(fx, y - 1, fz);
            if (!w.hasChunkAt(m)) break;
            if (w.getBlockState(m).getCollisionShape(w, m).isEmpty()) continue;
            m.set(fx, y, fz);
            if (!w.getBlockState(m).getCollisionShape(w, m).isEmpty()) continue;
            m.set(fx, y + 1, fz);
            if (!w.getBlockState(m).getCollisionShape(w, m).isEmpty()) continue;
            return y;
        }
        return base;
    }

    /** 对照：-Dplayerecho.navWaiterLane=false 不让道 */
    static final boolean LANES = !"false".equals(SwitchRegistry.property("playerecho.navWaiterLane"));
    /** 离首领格水平这么近算在柱子跟前；圈内开始等的多走几格；道取路头往前几步；选点最多转几步；在跟前停多久就重选 */
    static final double WAIT_MIN_R = 5, WAIT_OUT = 2;
    static final int LANE_STEPS = 8, LANE_TURNS = 12, INSIDE_REPICK = 10;
    private int insideRun, insideFrom = Integer.MIN_VALUE;
    /** GameTest：在柱子跟前的 tick 数、改等候点、选点避道、持有者被挤开的次数 */
    public int waiterInside, laneAsides, laneRings, holderShoves;

    /** 在圈上等，不含照只走路的路走的 */
    public boolean waitingOnRing() {
        return mode == ClimbMode.WAIT;
    }

    /** 持有者的道（x0, z0, x1, z1, …）：从脚下沿路往前到第一个改地形步骤；没有路时是到首领格的直线 */
    private double[] laneOf(ServerPlayer p, double cx, double cz) {
        Path fp = follow.path();
        if (fp == null || plan.direct) return new double[]{p.getX(), p.getZ(), cx, cz};
        int entry = PathReuse.entry(fp);
        int last = Math.min(fp.size() - 1, follow.index() + LANE_STEPS);
        if (entry >= follow.index()) last = Math.min(last, entry);
        int n = Math.max(1, last - follow.index());
        double[] xz = new double[2 * (n + 1)];
        xz[0] = p.getX();
        xz[1] = p.getZ();
        for (int k = 1; k <= n; k++) {
            Path.Step st = fp.get(Math.min(fp.size() - 1, follow.index() + k));
            xz[2 * k] = st.x() + 0.5;
            xz[2 * k + 1] = st.z() + 0.5;
        }
        return xz;
    }

    void leave(UUID me) {
        ClimbSlots.TABLE.release(me);
        if (mode == ClimbMode.NONE) return;
        mode = ClimbMode.NONE;
        waitAt = null;
    }
}
