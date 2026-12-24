package io.github.noncontextual.playerecho.brain.core;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * FOLLOW task boundary, independent of enemy allegiance and of the evidence that located an enemy.
 * 追多远只由这个圈决定（v3_contracts §7 第 1 条）：圈外的敌人由目标层的 FollowScope 约束过滤。「回去」不在这里判：只自卫承诺的单一事实源是
 * ReturnCommitment（需要层换到执行命令、原因 = 出界时置），本类只读它、按回到圈内 / 到站位 / 换任务 / 不再跟随解除它（驻扎 / 巡逻 / 自由活动的由牵引区 LeashZoneBand 解除）
 */
public final class FollowCombatScope {
    private record Anchor(Vec3 at, double radius) {}
    private final Map<String, Anchor> memory = new HashMap<>();
    private final ReturnCommitment ret;
    private Object task;
    private UUID leader, explicit;
    private String world;
    private Vec3 self, centre;
    private double radius, followRadius;
    private boolean bounded, liveLeader, released;
    /** BF1128 #3：跟随时首领连续不在（不同世界 / 掉线）从哪个 tick 起；在为 NEVER */
    private long absentSince = NEVER;
    /** gate_network_1210 §3.1：首领一下子跳出圈（穿门、珍珠）时留下的旧圈心，到 rearUntil 为止圈外判定也认它；没有为 null */
    Vec3 rear;
    private long rearUntil = NEVER;
    private static final long NEVER = Long.MIN_VALUE;

    public FollowCombatScope() {
        this(new ReturnCommitment());
    }

    /** ret = 这名兵的归队（与命令层、快照同一份） */
    public FollowCombatScope(ReturnCommitment ret) {
        this.ret = ret;
    }

    public static double radius(int effectiveViewChunks) { return Math.max(0, effectiveViewChunks) * 16 * .8; }

    /** task is the heard persistent order object, never its stance/sequence wrapper or temporary ATTACK. */
    public void update(Object task, UUID leader, String world, boolean follow, Vec3 self,
                       Vec3 liveSameWorldLeader, double liveRadius, UUID explicit, double followRadius) {
        update(task, leader, world, follow, self, liveSameWorldLeader, liveRadius, explicit, followRadius, 0, Long.MAX_VALUE);
    }

    /**
     * 同上；now = 本 tick，absentFree = 本兵 follow.absentFree（tick）：跟随时首领连续不在满这么久，圈与只自卫都不再限制（released，BF1128 #3），只自卫承诺当场解除；首领回到同一世界即恢复
     */
    public void update(Object task, UUID leader, String world, boolean follow, Vec3 self,
                       Vec3 liveSameWorldLeader, double liveRadius, UUID explicit, double followRadius, long now, long absentFree) {
        update(task, leader, world, follow, self, liveSameWorldLeader, liveRadius, explicit, followRadius, now, absentFree, 0);
    }

    /**
     * 同上；jumpGrace = 本兵 follow.jumpGrace（tick）：首领这一 tick 比上一次的圈心远出半个圈以上（穿门、珍珠、传送）时，旧圈心作为后方圈再认这么久，
     * 在后方圈里的兵不算出界、后方圈里的敌人照样打；到期或兵进了新圈即作废（gate_network_1210 §3.1）
     */
    public void update(Object task, UUID leader, String world, boolean follow, Vec3 self,
                       Vec3 liveSameWorldLeader, double liveRadius, UUID explicit, double followRadius, long now, long absentFree, long jumpGrace) {
        boolean newLeader = !Objects.equals(this.leader, leader);
        if (newLeader) memory.clear();
        boolean sameWorld = Objects.equals(this.world, world);
        Anchor before = sameWorld && !newLeader ? memory.get(world) : null;
        boolean was = bounded;
        if (this.task != task || !Objects.equals(this.leader, leader) || !Objects.equals(this.world, world)) ret.release();
        this.task = task; this.leader = leader; this.world = world; this.self = self; this.explicit = explicit;
        this.followRadius = Math.max(0, followRadius); bounded = follow;
        liveLeader = liveSameWorldLeader != null && leader != null && liveRadius > 0;
        if (liveLeader) memory.put(world, new Anchor(liveSameWorldLeader, liveRadius));
        if (!bounded || newLeader || !sameWorld) rear = null;
        else if (liveLeader && before != null && jumpGrace > 0 && Hypot.gt(liveSameWorldLeader.x() - before.at.x(), liveSameWorldLeader.z() - before.at.z(), before.radius / 2)) {
            rear = before.at;
            rearUntil = now + jumpGrace;
        }
        Anchor anchor = memory.get(world);
        centre = anchor == null ? null : anchor.at; radius = anchor == null ? 0 : anchor.radius;
        // 不再跟随的那一 tick 解除；之后不跟随的每 tick 不再解除——驻扎 / 巡逻 / 自由活动的只自卫承诺归牵引区管（LeashZoneBand，同一份 ReturnCommitment）
        if (was && !bounded) ret.release();
        boolean wasReleased = released;
        if (!bounded || liveLeader) absentSince = NEVER;
        else if (absentSince == NEVER) absentSince = now;
        released = absentSince != NEVER && now - absentSince >= absentFree;
        if (rear != null && (now >= rearUntil || self != null && centre != null && !Hypot.gt(self.x() - centre.x(), self.z() - centre.z(), radius))) rear = null;
        if (released && !wasReleased) ret.release();
    }

    /** BF1128 #3：跟随中首领不在已超过本兵的 follow.absentFree，按自由活动打（情境 leaderLeftWorld 读它） */
    public boolean released() { return released; }

    /** 跟随且没超时：圈与只自卫生效 */
    private boolean scoped() { return bounded && !released; }

    /** 只自卫承诺中（读 ReturnCommitment；不跟随时恒假） */
    public boolean returning() { return scoped() && ret.defending(); }

    /** 自己在圈外（首领在、没有指定攻击）：跟随时出界的唯一事实（情境 outOfScope，ConstraintChain.outOfScope），不另起承诺 */
    public boolean beyond() { return scoped() && liveLeader && explicit == null && outside(self); }
    public boolean withinFollowCircle(Vec3 point) { return bounded && (released || !outside(point)); }
    public boolean bounded() { return bounded; }
    public Vec3 centre() { return centre; }
    /** 这名兵认的人在 world 最后一次在线、同维度时的位置（换人才清）；没有为 null（leaderless_roam_1210） */
    public Vec3 lastSeen(String world) { Anchor a = memory.get(world); return a == null ? null : a.at; }
    public double radius() { return radius; }
    public boolean explicit(UUID id) { return id != null && id.equals(explicit); }

    /** A physical local defence is allowed even while committed to returning. It does not end that commitment. */
    public boolean allowed(UUID id, Vec3 legallyKnown, boolean physicalClose) {
        if (!scoped()) return true;
        if (explicit(id)) return legallyKnown != null;
        if (defendOnly(id)) return physicalClose;
        return legallyKnown != null && !outside(legallyKnown);
    }

    /**
     * 视距圈本身，不含只自卫那一条（目标层把 allowed 拆成 FollowScope = 本方法、DefendOnly = 「defendOnly(id) → 够得着」两条约束，
     * 两条同时成立 ⇔ allowed）
     */
    public boolean inside(UUID id, Vec3 legallyKnown) {
        if (!scoped()) return true;
        if (explicit(id)) return legallyKnown != null;
        if (defendOnly(id)) return true;
        return legallyKnown != null && !outside(legallyKnown);
    }

    /** 只自卫：承诺中（ReturnCommitment）、首领不在、或自己在圈外；指定攻击的目标除外 */
    public boolean defendOnly(UUID currentTarget) {
        return scoped() && !explicit(currentTarget) && (ret.defending() || !liveLeader || outside(self));
    }

    /** 解除只自卫承诺的回圈余量占圈半径的比例（11-07 作者裁定 B2 的细则，AI 助手代定）：视距 16 时 20.5 格，不小于跟随半径 */
    public static final double BACK_INSIDE = 0.1;

    /** 回到圈内这么深算回来了（水平，离圈心）：圈半径 − max(跟随半径, BACK_INSIDE × 圈半径)，不小于 0 */
    public double backInside() {
        return Math.max(0, radius - Math.max(followRadius, BACK_INSIDE * radius));
    }

    /**
     * 只自卫承诺的解除（11-07 作者裁定 B2，research/idle_ring_1107 §2.2）：回到圈内一段余量（backInside），或到了站位（跟随半径内、在地上、
     * 高差 ≤ CommandLayer.VERTICAL）——任一即解除。不再要求命令层站定、不看走不回来（cantReturn）：就地站定的站位 y 取首领的 y、远处停滞站定置 cantReturn，
     * 改前这两条让圈内深处站定的兵承诺一直解不开（0.8.9 -5 局 Wisp 圈内 18–110 格处站了 4 分多钟只还手）。只在跟随时解除：驻扎 / 巡逻 / 自由活动的承诺
     * 归牵引区（LeashZoneBand），不跟随时首领多半就在视距圈内深处，按圈解除会在开承诺的同一 tick 把它解掉（0.9.0 验收 AC-LEASH 三红）
     */
    public void arrived(Vec3 actualSelf, Vec3 currentStation, boolean grounded) {
        if (!scoped() || !ret.defending() || explicit != null || !liveLeader || centre == null || actualSelf == null) return;
        boolean inside = io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(actualSelf, centre) <= backInside();
        boolean station = grounded && currentStation != null && io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(actualSelf, currentStation) <= followRadius
                && Math.abs(actualSelf.y() - currentStation.y()) <= CommandLayer.VERTICAL;
        if (inside || station) ret.release();
    }

    private double pick;

    /** 跟随指令写的半径：进了它才获取新目标，追击仍到圈边；0 = 没写，圈内都取 */
    public void pick(double radius) { pick = radius; }

    /** 在追击圈里、还没进指令写的半径：新目标先不取（攻击指令的目标、只自卫时另算） */
    public boolean tooFarToPick(UUID id, Vec3 at) {
        return pick > 0 && scoped() && at != null && centre != null && !explicit(id) && !defendOnly(id) && Hypot.gt(at.x() - centre.x(), at.z() - centre.z(), pick);
    }

    private boolean outside(Vec3 at) {
        if (at == null || centre == null) return true;
        if (!Hypot.gt(at.x() - centre.x(), at.z() - centre.z(), radius)) return false;
        return rear == null || Hypot.gt(at.x() - rear.x(), at.z() - rear.z(), radius);
    }
}
