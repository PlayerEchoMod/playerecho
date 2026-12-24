package io.github.noncontextual.playerecho.brain.core;

import java.util.List;
import java.util.UUID;

/**
 * 牵引区（v3_contracts §7 作者裁定续：驻扎 / 巡逻 / 自由活动的追击上限，推广自驻扎区 brain_v3_target v3.1 §2.2、§6 (c)）的纯逻辑。
 * 区心按命令取（宿主给）：驻扎点；巡逻路线（折线）上离兵最近的点；自由活动的活动点（没有给点 = 本兵自己的点）。外线 = 每兵牵引半径
 * （LeaderDraws.leash：中心 16、对数正态 σ 0.2、截断 [8, 32]），进线 = 外线 − BAND（不小于外线一半）；距离按兵合法知道的位置算三维。
 * 新获取要在进线内；已在打的目标留到出外线——边界上抖动的敌人不反复弃 / 取，出了外线弃掉后要回到进线内才重新获取。
 * 出界（同跟随视距圈，v3_contracts §7）：挡掉已知在外线外的敌人记 rejected，兵自己在外线外 = beyond，两者都是情境 outOfScope；
 * 需要层换到执行命令时按它开归队、置只自卫承诺（ReturnCommitment，每兵一份，与跟随视距圈同一份）。只自卫（承诺中或自己在区外）时本区放行，
 * 由 DefendOnly 约束只留够得着的。承诺在回到区心 arrive 内（水平）或本区不再生效（换命令 / 攻击指令）时解除。
 * 指定攻击的目标不受区限（同改前驻扎拴绳）
 */
public final class LeashZoneBand implements ConstraintChain.Rule {
    /** 进线比外线小几格（WS-A 代定，作者 11-05 夜确认「接敌线 = 牵引 − 3（不低于一半）」）：牵引 8–32 格时进线 5–29 格 */
    public static final double BAND = 3;

    /** 指令写了半径时，追敌最远到离圈心多远：半径外再加半径的一半，加的这段 8–16 格 */
    public static double chase(double radius) {
        return radius + Math.max(8, Math.min(16, radius / 2));
    }

    private final ReturnCommitment ret;
    private Vec3 centre, self;
    private double radius, pick;
    private UUID exempt;
    private boolean rejected;

    public LeashZoneBand() {
        this(new ReturnCommitment());
    }

    /** ret = 这名兵的归队（与命令层、跟随视距圈、快照同一份） */
    public LeashZoneBand(ReturnCommitment ret) {
        this.ret = ret;
    }

    /** 不带兵位置的更新（单测）：beyond 恒假、不按到位解除承诺 */
    public void update(Vec3 centre, double radius, UUID exempt) {
        update(centre, radius, exempt, null, 0);
    }

    /**
     * 每 tick 选目标前（宿主 LeashZone）。centre = null 或 radius ≤ 0：不在驻扎 / 巡逻 / 自由活动（区不生效）；exempt = 攻击指令的目标；
     * self = 兵此刻的位置；arrive = 回到区心这么近（水平，跟随半径）算回来了
     */
    public void update(Vec3 centre, double radius, UUID exempt, Vec3 self, double arrive) {
        boolean was = this.centre != null, on = centre != null && radius > 0;
        this.centre = on ? centre : null;
        this.radius = on ? radius : 0;
        this.exempt = exempt;
        this.self = self;
        // 换命令 / 攻击指令把区关掉：这一区的只自卫承诺随之解除（跟随的承诺由 FollowCombatScope 管，跟随时本区一直不生效）
        if (was && !on) ret.release();
        if (on && ret.defending() && exempt == null && self != null && io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(self, centre) <= arrive) ret.release();
    }

    /** 指令写的半径：进了它才获取新目标；0 = 没写，按外线算进线 */
    public void pick(double radius) {
        pick = radius;
    }

    /** 每 tick 选目标前清（TargetLayer.select） */
    public void fresh() {
        rejected = false;
    }

    /** 本 tick 挡掉过已知在外线外的敌人（情境 outOfScope 之一） */
    public boolean rejected() {
        return rejected;
    }

    /** 兵自己在外线外（区生效、没有攻击指令）：出界的事实之一（情境 outOfScope），也让只自卫生效 */
    public boolean beyond() {
        return centre != null && exempt == null && self != null && self.sub(centre).length() > radius;
    }

    /** 只自卫：区生效、不是攻击指令的目标，且在只自卫承诺中或自己在区外 */
    public boolean defendOnly(UUID currentTarget) {
        return centre != null && !exempt(currentTarget) && (ret.defending() || beyond());
    }

    public static double enter(double radius) {
        return Math.max(radius / 2, radius - BAND);
    }

    public double enter() {
        return pick > 0 ? Math.min(pick, radius) : enter(radius);
    }

    public double radius() {
        return radius;
    }

    public Vec3 centre() {
        return centre;
    }

    /** at 在区内：保留看外线，获取看进线；不知道位置的不在区内 */
    public boolean within(Vec3 at, boolean retained) {
        if (centre == null) return true;
        if (at == null) return false;
        return at.sub(centre).length() <= (retained ? radius : enter());
    }

    @Override
    public String id() {
        return "leash";
    }

    @Override
    public boolean active() {
        return centre != null;
    }

    @Override
    public boolean allows(ConstraintChain.Seen e, boolean retained) {
        if (exempt(e.uuid())) return true;
        // 只自卫时本区不挡（同 FollowScope.inside）：够不够得着由 DefendOnly 判
        if (defendOnly(e.uuid())) return true;
        Vec3 k = e.known();
        if (within(k, retained)) return true;
        if (k != null && !within(k, true)) rejected = true;
        return false;
    }

    private boolean exempt(UUID id) {
        return exempt != null && exempt.equals(id);
    }

    /**
     * 区心（宿主 LeaderArmy.view 每 tick 每兵算）：巡逻（ROUTE）= 路线上离兵最近的点；驻扎 / 自由活动 = at（SELF 本兵自己的点——驻扎站格 / 没给点时
     * 下令那一刻的位置，POINT 给的点，LOCAL 跨维度的就地点）；跟随、无首领、攻击的搜索点没有牵引区（null）
     */
    public static Vec3 centre(OrderView.Anchor kind, Vec3 at, List<Vec3> route, boolean loop, Vec3 self) {
        return switch (kind) {
            case ROUTE -> route == null || route.isEmpty() ? at : nearestOnRoute(route, loop, self == null ? at : self);
            case SELF, POINT, LOCAL -> at;
            case LEADER, SEARCH, NONE -> null;
        };
    }

    /**
     * 巡逻的区心：路线折线上离 at 最近的点（三维；含线段端点；loop = 首尾相连的那一段也算）。只有一个点时就是它，空路线为 null
     */
    public static Vec3 nearestOnRoute(List<Vec3> pts, boolean loop, Vec3 at) {
        if (pts == null || pts.isEmpty() || at == null) return null;
        Vec3 best = pts.get(0);
        double bd = at.sub(best).length();
        int n = pts.size(), segs = loop && n > 2 ? n : n - 1;
        for (int i = 0; i < segs; i++) {
            Vec3 p = nearestOnSegment(pts.get(i), pts.get((i + 1) % n), at);
            double d = at.sub(p).length();
            if (d < bd) {
                bd = d;
                best = p;
            }
        }
        return best;
    }

    static Vec3 nearestOnSegment(Vec3 a, Vec3 b, Vec3 at) {
        Vec3 ab = b.sub(a);
        double len2 = ab.x() * ab.x() + ab.y() * ab.y() + ab.z() * ab.z();
        if (len2 < 1e-12) return a;
        Vec3 ap = at.sub(a);
        double t = (ap.x() * ab.x() + ap.y() * ab.y() + ap.z() * ab.z()) / len2;
        return a.add(ab.scale(Math.max(0, Math.min(1, t))));
    }

    /** 自由活动的牵引半径 = max(本兵牵引半径, 闲逛范围 + 3)（作者 11-05 夜） */
    public static double freeLeash(double leash, double roam) {
        return Math.max(leash, roam + 3);
    }
}
