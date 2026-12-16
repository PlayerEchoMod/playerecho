package io.github.noncontextual.playerecho.brain.core;

/**
 * 每兵每个潜在砸锤者一份的观察器（design/mace_defence_drift_design.md A1）：只吃快照里的 ThreatView 序列。
 * fallEst = 看到的最高点 − 当前高度（首次看见他在空中时起算；中途才看见会偏低，这是真人也有的信息缺口，不补）；
 * 档 3 会算鞘翅清零：滑翔中看到竖直速度 &gt; −0.5 就把参考高度重置为当前高度、记 fallEst = 1（原版 limitFallDistance 的可观察版）。
 * 落地或看不见超过 LOST_TICKS 重置。另记最近一次看见他手持锤 / 斧的 tick。
 */
public final class MaceWatch {
    public static final int LOST_TICKS = 10;
    /** 一帧内位移超过这么多格算新的一段 */
    public static final double TELEPORT = 4;
    public static final long NEVER = Long.MIN_VALUE / 4;

    public final int id;
    private boolean airborne;
    private double apex, base;
    private long lastSeen = NEVER, maceSeen = NEVER, axeSeen = NEVER;
    /** 本段下落的编号：落地 / 丢失后 +1（每段下落一次的抽签、EventLatch 用它分段） */
    private int segment;
    private Snapshot.ThreatView last;

    public MaceWatch(int id) {
        this.id = id;
    }

    /** glideReset：档 3 的鞘翅清零规则 */
    public void update(Snapshot.ThreatView v, long tick, boolean glideReset) {
        if (!v.visible) {
            if (lastSeen != NEVER && tick - lastSeen > LOST_TICKS && airborne) reset();
            return;
        }
        // 一帧内位移 > TELEPORT（瞬移 / 珍珠落地）算新的一段（part 9 §5）
        if (last != null && airborne && last.pos.sub(v.pos).length() > TELEPORT) reset();
        lastSeen = tick;
        last = v;
        if ("mace".equals(v.mainHandClass)) maceSeen = tick;
        if ("axe".equals(v.mainHandClass)) axeSeen = tick;
        double y = v.pos.y();
        if (v.onGround) {
            if (airborne) reset();
            return;
        }
        if (!airborne) {
            airborne = true;
            apex = y;
            base = 0;
        }
        if (y > apex) apex = y;
        if (glideReset && v.gliding && velocity(v).y() > -0.5) {
            apex = y;
            base = 1;
        }
    }

    private void reset() {
        airborne = false;
        apex = base = 0;
        segment++;
    }

    /** 看到的速度：滑翔中用三帧最小二乘（抑制服务端 2 tick 一发位置的台阶），否则相邻两帧差分 */
    public static Vec3 velocity(Snapshot.ThreatView v) {
        return v.gliding ? v.vel3 : v.vel;
    }

    public double fallEst() {
        return airborne && last != null ? base + Math.max(0, apex - last.pos.y()) : 0;
    }

    public boolean airborne() {
        return airborne;
    }

    public int segment() {
        return segment;
    }

    public Snapshot.ThreatView last() {
        return last;
    }

    public long lastSeen() {
        return lastSeen;
    }

    /** 多少 tick 前看见他手持锤（没见过为很大的数） */
    public long maceSeenAgo(long tick) {
        return maceSeen == NEVER ? Long.MAX_VALUE / 4 : tick - maceSeen;
    }

    public long axeSeenAgo(long tick) {
        return axeSeen == NEVER ? Long.MAX_VALUE / 4 : tick - axeSeen;
    }
}
