package io.github.noncontextual.playerecho.brain.skill.flight;

import io.github.noncontextual.playerecho.brain.control.route.Primitives;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.DescendView;
import io.github.noncontextual.playerecho.brain.core.DiveLine;
import io.github.noncontextual.playerecho.brain.core.FallModel;
import io.github.noncontextual.playerecho.brain.core.FallRescue;
import io.github.noncontextual.playerecho.brain.core.Need;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.skill.MaceKit;
import io.github.noncontextual.playerecho.brain.skill.style.NeedValue;

/**
 * 从现在到能在地上动手，每种落法值多少血（docs/design/fall_rescue.md §5）：摔伤（含摔死的代价）、花的时间（在打就是少打的，
 * 要躲就是这段时间挨的）、落点离想去的地方多远、耗材，加成一个数比。新的落法只要填一行 Way
 */
public final class Landing {
    /** chance 成的把握；damage 成了还摔多少；ticks 几 tick 后能在地上动手；at 落在哪；cost 耗材（活下来才心疼） */
    public record Way(double chance, double damage, double ticks, Vec3 at, double cost) {}

    /** 滑翔的一条航线：朝 yaw、低头 dive；离地 flareAt 拉起，或者不拉起、到底用 item 接住（拉起时为 null） */
    public record Line(double yaw, double dive, double flareAt, String item, double worth) {}

    /** 手空着的话，落地前还砸得中人：把握 sure、值多少 gain（已乘把握）。砸中就不摔；要用手的落法都得放弃它 */
    public record Swing(double sure, double gain) {
        public static final Swing NONE = new Swing(0, 0);
    }

    /** 滑到底用 item 接住的把握；vy = 碰地时的竖直速度 */
    public interface Odds {
        double of(String item, FallModel.Cushion cushion, double vy);
    }

    /** 还剩几 tick 碰地时把手交出来：换到那一格、低头、出手 */
    public static final int LEAD = 10;
    /** 蛛网用剑砍开、收回一桶水要几 tick */
    private static final int STUCK = 8, PICKUP = 2;

    private static final double[] FLARES = {0, 3, 5, 8, 12, 16};
    private static final int DIVE_STEP = 10, DIVE_MAX = 80;
    /** 穿上的翅膀落地后换回胸甲要几 tick */
    private static final int WEAR = 5;

    private final Snapshot s;
    private final Swing swing;
    private final double h, pace, survive;
    /** 想落到哪；null = 离敌人越远越好 */
    private final Vec3 goal;
    /** 几 tick 后落地、直接落值多少；miss = 手用掉了又没接住 */
    public final int down;
    public final double drop, miss;

    /** h = 离地高度，damage = 直接落的摔伤 */
    public Landing(Snapshot s, double h, double damage, Vec3 lastTarget, Swing swing) {
        this.s = s;
        this.swing = swing;
        this.h = Math.max(0, h);
        goal = goal(s, lastTarget);
        pace = fight(s) ? Math.max(NeedValue.IDLE, NeedValue.pace(s, s.target())) : NeedValue.IDLE;
        down = Ballistics.ticksToLand(this.h, s.self.vel.y());
        miss = arrive(below(), down) - NeedValue.loss(s, damage);
        drop = arrive(below(), down) + swing.gain - (1 - swing.sure) * NeedValue.loss(s, damage);
        survive = 1 - NeedValue.death(damage, s.self.hp + s.self.absorption);
    }

    public double value(Way w) {
        double alive = w.chance * (1 - NeedValue.death(w.damage, s.self.hp + s.self.absorption)) + (1 - w.chance) * survive;
        return w.chance * (arrive(w.at == null ? below() : w.at, w.ticks) - NeedValue.loss(s, w.damage)) + (1 - w.chance) * miss - alive * w.cost;
    }

    /** 以竖直速度 vy 落在 c 上之后还要几 tick 才能动手；黏液块按原速弹回去再落下来 */
    public static double after(FallModel.Cushion c, double vy) {
        return c.sticks() ? STUCK : c.bounces() ? 2 * -vy / Ballistics.GLIDE_GRAVITY : c.back() ? PICKUP : 0;
    }

    /** 掉 open tick 后张开翅膀（已经张着为 0），剩血最多的一条航线；来不及为 null。odds 为 null 时到底只有拉起 */
    public Line glide(double open, Odds odds) {
        double y = h, vy = s.self.vel.y(), fall = Math.max(0, s.self.fallDistance), hv = s.self.vel.horizontalLength();
        for (int k = 0; k < open; k++) {
            y += vy;
            fall -= Math.min(0, vy);
            vy = Ballistics.nextFallVy(vy);
        }
        if (y <= 0) return null;
        double back = open + (s.mace.wearingElytra || s.descend.wearingElytra ? 0 : WEAR);
        double[] ways = ways();
        Line best = null;
        for (int dive = 0; dive <= DIVE_MAX; dive += DIVE_STEP) for (double flare : FLARES) {
            // 比现在还高 = 马上拉起
            double at = Math.min(flare, y);
            var land = fly(y, hv, vy, fall, dive, at);
            if (land == null) continue;
            int hurt = land.damage();
            // 转头慢一点、晚拉起 FLARE_MARGIN 格也算进去
            if (at > 0 && at < y) {
                var late = fly(y, hv, vy, fall, dive, Math.max(0, at - Ballistics.FLARE_MARGIN));
                if (late != null) hurt = Math.max(hurt, late.damage());
            }
            double yaw = ways[0], worth = Double.NEGATIVE_INFINITY;
            for (double way : ways) {
                double v = settle(land, way, back, Ballistics.protect(hurt, s.mace.protection));
                // 一样好就少转头
                if (v <= worth + 1e-6) continue;
                worth = v;
                yaw = way;
            }
            // 一样好就拉起：碰地更轻
            if (best == null || worth > best.worth || worth == best.worth && dive == best.dive) best = new Line(yaw, dive, at, null, worth);
            if (at == 0 && odds != null) for (var e : s.descend.cushions.entrySet()) {
                var c = e.getValue();
                double q = odds.of(e.getKey(), c, land.vy()), left = FallRescue.damage(s.descend, c), ehp = s.self.hp + s.self.absorption;
                double alive = q * (1 - NeedValue.death(left, ehp)) + (1 - q) * (1 - NeedValue.death(hurt, ehp));
                double v = q * settle(land, yaw, back + after(c, land.vy()), left) + (1 - q) * worth
                        - (c.back() ? 0 : alive * NeedValue.cost(s, e.getKey())) - swing.gain;
                if (v > best.worth) best = new Line(yaw, dive, 0, e.getKey(), v);
            }
            if (at < flare) break;
        }
        return best;
    }

    /** 飞到底，或者撞上墙停在那、再加一份撞墙的伤 */
    private double settle(Ballistics.Landing land, double yaw, double extra, double hurt) {
        double crash = DiveLine.crash(s, yaw, land.dist(), land.dist() / Math.max(1, land.ticks()));
        return arrive(end(yaw, Math.min(land.dist(), s.descend.wall(yaw))), extra + land.ticks()) - NeedValue.loss(s, hurt + crash);
    }

    private Ballistics.Landing fly(double y, double hv, double vy, double fall, double dive, double flareAt) {
        return Ballistics.glide(y, hv, vy, fall, s.self.pitch, dive, flareAt, Ballistics.FLARE_PITCH, Ballistics.SETTLE_PITCH);
    }

    /** ticks 后落在 at，不算摔伤值多少 */
    private double arrive(Vec3 at, double ticks) {
        return goal == null ? NeedValue.travel(s, at, ticks, null) + NeedValue.IDLE * (clear(at) - ticks)
                : -late(pace * (ticks + Vec3.horizontalDistance(at, goal) * Primitives.SPRINT));
    }

    /** 晚到少打的：再晚也不会比对手剩下的血还多 */
    private double late(double missed) {
        return s.foeEhp <= 0 ? missed : s.foeEhp * (1 - Math.exp(-missed / s.foeEhp));
    }

    /** 离最近的敌人多远（格） */
    private double clear(Vec3 at) {
        double near = Double.POSITIVE_INFINITY;
        for (var e : s.locatedEnemies()) near = Math.min(near, e.pos.sub(at).length());
        return Double.isFinite(near) ? near : 0;
    }

    private Vec3 below() {
        return s.descend.predictedLanding != null ? s.descend.predictedLanding : s.self.pos.add(new Vec3(0, -h, 0));
    }

    private Vec3 end(double yaw, double dist) {
        return s.self.pos.add(Ballistics.direction(yaw, 0).scale(dist)).add(new Vec3(0, -h, 0));
    }

    private double heading() {
        double dx = goal.x() - s.self.pos.x(), dz = goal.z() - s.self.pos.z();
        return dx * dx + dz * dz > 1 ? Ballistics.yawTo(dx, dz) : s.self.yaw;
    }

    /** 能朝哪滑：正对想去的地方（没有就照现在的方向），再加一圈 */
    private double[] ways() {
        double[] out = new double[1 + DescendView.WALLS];
        out[0] = goal == null ? s.self.yaw : heading();
        for (int i = 1; i < out.length; i++) out[i] = (i - 1) * 360.0 / DescendView.WALLS;
        return out;
    }

    /** 在打：目标看得见、当前需要是打、不是只自卫 */
    static boolean fight(Snapshot s) {
        Snapshot.EnemyView t = s.target();
        return t != null && t.visible && s.need == Need.FIGHT && !s.combatDefendOnly;
    }

    /** 落到哪：在打就是目标（看不见了朝最后见到的地方），要回血、要避开就是越远越好（null），没事回首领身边 */
    private static Vec3 goal(Snapshot s, Vec3 lastTarget) {
        var t = s.target();
        if (s.need == Need.HEAL || s.need == Need.AVOID) return null;
        if (t != null && t.visible) return fight(s) ? MaceKit.ahead(s, t, Math.min(15, t.dist / Math.max(0.8, s.self.vel.length()))) : t.pos;
        if (s.need == Need.FIGHT && lastTarget != null) return lastTarget;
        Vec3 home = home(s);
        return home != null ? home : lastTarget;
    }

    /** 没有目标时落地保护往哪滑：首领（宿主每 tick 给的 lift.leader），没有时指令锚点；都没有为 null */
    static Vec3 home(Snapshot s) {
        if (s.lift.leader != null) return s.lift.leader;
        return s.command != null ? s.command.anchor() : null;
    }
}
