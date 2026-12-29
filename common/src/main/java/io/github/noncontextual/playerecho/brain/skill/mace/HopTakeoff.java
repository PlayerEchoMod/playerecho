package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.flight.FlightActions;

import io.github.noncontextual.playerecho.brain.core.Angles;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Move;
import io.github.noncontextual.playerecho.brain.core.MoveGuard;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import java.util.Locale;

/** 沿口短程跳：起跳、开翼、落地 */
final class HopTakeoff {
    private final FollowLift lift;
    private long boostUntil;
    private boolean awaiting;

    HopTakeoff(FollowLift lift) {
        this.lift = lift;
    }

    void jump(SkillRun r, SkillContext c, IntentSink out) {
        boostUntil = 0;
        awaiting = false;
        Snapshot s = c.snap;
        long k = s.tick - lift.phaseAt;
        boolean walkOff = lift.hop && s.self.onGround && k < FollowLift.HOP_WALK;
        if (lift.route.isEmpty()) FollowLift.look(r, out, s, lift.yawToGoal(s), -80);
        // 短程跳起飞前后都把俯仰摆好（普通视角）：往上的跳（出沿点高过起飞点）略抬头，截断推力的跳按推力俯仰，开翼当 tick 就能放；纯滑翔的平视
        else if (lift.hop) { if (!s.self.gliding) FollowLift.look(r, out, s, lift.yawToGoal(s), lift.windLaunch ? io.github.noncontextual.playerecho.brain.core.GlideHop.WIND_RISE_PITCH : lift.route.get(0).y() > lift.hopStartY + 0.5 ? -15 : lift.hopGlide ? 0 : io.github.noncontextual.playerecho.brain.core.GlideHop.PUSH_PITCH); }
        else if (!walkOff) FollowLift.travelLook(r, out, s, lift.yawToGoal(s), -30);
        if (s.self.gliding) {
            lift.enter(lift.route.isEmpty() ? FollowLift.Phase.CLIMB : FollowLift.Phase.ROUTE, s);
            lift.climbTop = s.self.pos.y();
            lift.climbRiseAt = s.tick;
            if (lift.route.isEmpty()) lift.climb(r, s, out); else lift.route(r, s, out);
            return;
        }
        if (k > 20 + (lift.hop ? FollowLift.HOP_WALK : 0)) {
            lift.end(false, s);
            return;
        }
        // 短程跳：先朝落点走下坑沿（身体整个离开沿口才掉下去，开翼时下面是空的、带着走路的速度），在空中再按跳开翼；
        // HOP_WALK tick 还在地上（栏杆挡着走不出去）就原地起跳开翼，靠烟花从栏杆上方拔过去（Case A）。起跳前鞘翅已穿好（EQUIP 在前）
        if (walkOff) {
            double yaw = lift.yawToGoal(s);
            // 疾跑朝落点跑，沿口在 1 格内就起跳（录像起跳点离沿口 0.4–1.4，中位 1.0）；栏杆挡着时前方有碰撞面、不起跳，照旧走 HOP_WALK tick 后原地起跳
            boolean lip = lift.hopSprint && lipAhead(s, yaw);
            if (lip) lift.hopJumpAt = s.tick;
            if (k % 3 == 0 || lip) lift.listener.event(String.format(Locale.ROOT, "hop %s k=%d at %.2f,%.2f,%.2f hv=%.2f yaw=%.0f sprint=%s busy=%s using=%s wall=%s", lip ? "sprint-jump" : "run-up", k,
                    s.self.pos.x(), s.self.pos.y(), s.self.pos.z(), s.self.vel.horizontalLength(), s.self.yaw, s.self.sprinting, s.mace.inventoryBusy, s.self.usingItem, s.self.wallAhead), s);
            out.submit(Intent.of(r).put(Channel.MOVE_PLANAR, new Move(1, 0)).put(Channel.JUMP, lip).put(Channel.SPRINT, lift.hopSprint)
                    .put(Channel.SNEAK, false).plan(MoveGuard.Plan.flight(FollowLift.HOP_WALK_OFF)).motor(Intent.Motor.WALK_OFF));
            lift.idleRocket(r, s, out, FollowLift.hopRocketSlot(s));
            return;
        }
        // 疾跑起跳后还在往上：松开跳、按住前进与疾跑，到跳顶（竖直 ≤ HOP_OPEN_VY）再按跳开翼
        if (lift.hop && lift.hopSprint && !s.self.onGround && s.tick - lift.hopJumpAt <= 12 && s.self.vel.y() > FollowLift.HOP_OPEN_VY) {
            out.submit(Intent.of(r).put(Channel.MOVE_PLANAR, new Move(1, 0)).put(Channel.JUMP, false).put(Channel.SPRINT, true)
                    .put(Channel.SNEAK, false).plan(MoveGuard.Plan.flight(FollowLift.HOP_WALK_OFF)).motor(Intent.Motor.WALK_OFF));
            lift.idleRocket(r, s, out, FollowLift.hopRocketSlot(s));
            return;
        }
        var step = lift.launch.advance(r, c, out, FlightActions.Goal.GLIDE);
        if (step == FlightActions.Result.FAILED) {
            lift.end(false, s);
            return;
        }
        boolean press = step == FlightActions.Result.JUMP;
        FollowLift.keys(r, out, lift.route.isEmpty() ? 0 : 1, press);
        lift.idleRocket(r, s, out, lift.hop ? FollowLift.hopRocketSlot(s) : s.mace.firework);
        if (lift.hop && press) lift.listener.event(String.format(Locale.ROOT, "hop open at %.2f,%.2f,%.2f hv=%.2f vy=%.2f jump+%d", s.self.pos.x(), s.self.pos.y(), s.self.pos.z(),
                s.self.vel.horizontalLength(), s.self.vel.y(), s.tick - lift.hopJumpAt), s);
    }

    /** 朝 yaw 前方 HOP_LIP_PROBE 格的 0.6 见方盒子从脚面到脚下 0.4 格不碰东西：沿口在 1 格内（碰撞查询借宿主 glideClear，未加载 / 危险也算不通） */
    boolean lipAhead(Snapshot s, double yaw) {
        Vec3 dir = Ballistics.direction(yaw, 0), at = s.self.pos.add(new Vec3(dir.x() * FollowLift.HOP_LIP_PROBE, 0, dir.z() * FollowLift.HOP_LIP_PROBE));
        return lift.glideClear.clear(at.add(new Vec3(0, 0.05, 0)), at.add(new Vec3(0, -0.4, 0)), 0);
    }

    /**
     * 短程跳（作者 2026-11-17「很近的距离鞘翅都不用，滑过来明明很简单」，design/role_travel.md「2026-11-17 短程滑翔」）：每 tick 用 GlideHop 把身体往前推演
     * 20 tick、在正对落点 ±25° 的俯仰里挑一条不撞的（带推力时另试往上拔的几档，贴着栏杆起飞用）。烟花只在纯滑翔够不着落点、水平速度 &lt; 1.2 时放，往下滑得到的一发不放；
     * 推演顶点超过 max(起飞点, 落点) + HOP_APEX 的加罚分，同层短坑因此贴着坑口飞过去、不先竖直冲上去。碰到落点那一层地面滑翔自然断，着地由 air() 判
     */
    void hopFly(SkillRun r, Snapshot s, IntentSink out) {
        double gx = lift.goal.x() - s.self.pos.x(), gz = lift.goal.z() - s.self.pos.z();
        boolean waiting = lift.fireworkRequest.pending();
        int boostLeft = boostLeft(s, waiting);
        boolean boosted = boostLeft > 0;
        // 不带推力飞过了落点：朝向不变、落在前面再走回来（作者 11-17 录像场景 1、2：0/9 次空中掉头，场景 2 着地过对岸沿口 10.6–11.7）
        double yaw = !boosted && lift.pastGoal(s) ? Ballistics.yawTo(lift.goal.x() - lift.hopFrom.x(), lift.goal.z() - lift.hopFrom.z())
                : Math.hypot(gx, gz) > 0.3 ? Ballistics.yawTo(gx, gz) : s.self.yaw;
        int slot = FollowLift.hopRocketSlot(s), flight = FollowLift.hopRocketFlight(s);
        int life = Ballistics.fireworkLifeMin(flight);
        // O11-KO-2
        double hopH = hopHeight(s), hopHv = s.self.vel.horizontalLength();
        // W5R-G1
        if (lift.hopRising && lift.windLaunch && lift.hopGlide && !boosted && s.self.vel.y() > 0)
            lift.hopRising = io.github.noncontextual.playerecho.brain.core.GlideHop.riseShort(hopH, hopHv, s.self.vel.y(), s.self.fallDistance, s.self.pitch, io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(s.self.pos, lift.goal));
        if (lift.hopRising && lift.windLaunch && lift.hopGlide && !boosted && s.self.vel.y() > 0) {
            FollowLift.look(r, out, s, yaw, io.github.noncontextual.playerecho.brain.core.GlideHop.WIND_RISE_PITCH); FollowLift.keys(r, out, 0, false);
            lift.idleRocket(r, s, out, slot);
            if ((s.tick - lift.phaseAt) % 5 == 0) lift.listener.event(String.format(Locale.ROOT, "hop rise above=%.1f vy=%.2f pitch=%.0f", s.self.pos.y() - lift.goal.y(), s.self.vel.y(), s.self.pitch), s);
            return;
        }
        // 没有烟花（或规划成纯滑翔）、掉到落点那一层下面 1.5 格以上（撞在对岸沿口下、没够着）：这次算落空，平着滑下去落地，交还地面赶路 / 下次起飞。
        // 有烟花的照常按推演放一发拔出来（同层短跳走下沿口、开翼放烟花之前本来就会低过沿口 1–2 格）
        // O11-KO-3
        boolean shortfall = s.self.pos.y() - lift.goal.y() < -1.5 && !boosted && !waiting;
        if (shortfall && (slot < 0 || lift.hopGlide && !lift.overVoid(s))) {
            if (!lift.routeFailed) lift.listener.event(String.format(Locale.ROOT, "hop fell short above %.1f dist %.1f; glide down", s.self.pos.y() - lift.goal.y(), io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(s.self.pos, lift.goal)), s);
            lift.routeFailed = true; lift.hopOk = false;
            FollowLift.look(r, out, s, yaw, 20); FollowLift.keys(r, out, 0, false);
            lift.idleRocket(r, s, out, slot);
            return;
        }
        if (lift.liftDrop.zoneCut(s)) {
            lift.liftDrop.cutAt = s.tick; lift.cutSafe = true; lift.cutDiag(s);
            FollowLift.keys(r, out, 0, false, false);
            lift.use(r, out, s.mace.chestHotbar);
            lift.listener.event(String.format(Locale.ROOT, "hop zone cut above %.1f dist %.1f vy %.2f hv %.2f", s.self.pos.y() - lift.goal.y(), io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(s.self.pos, lift.goal),
                    s.self.vel.y(), s.self.vel.horizontalLength()), s);
            lift.enter(FollowLift.Phase.AIR, s);
            return;
        }
        if (!boosted && !waiting && s.tick - lift.hopReachAt >= FollowLift.HOP_REACH_EVERY) {
            lift.hopReachPitch = io.github.noncontextual.playerecho.brain.core.GlideHop.reachPitch(s.self.pos, s.self.vel, yaw, lift.goal, lift.glideClear);
            lift.hopReach = !Double.isNaN(lift.hopReachPitch);
            lift.hopReachAt = s.tick;
        }
        boolean yawAligned = Math.abs(Angles.signedDiff(s.self.yaw, yaw)) < 20;
        double apexCap = Math.max(lift.hopStartY, lift.goal.y()) + FollowLift.HOP_APEX;
        // 截断推力（作者 11-17 录像场景 1）：同层（落差 ≤ 1）、快捷栏有胸甲、还没飞过落点 → 推力期间近平视，落脚区每 tick 判换甲（zoneCut）。
        // 往下好几格的跳照旧挑俯仰（ac_flight_bridge_2_railing 低 6 格：按 −6 推、实际视角抬到 −15…−23，爬到落点上方 16 格，超出换甲高度上限）
        boolean cutPush = !lift.hopGlide && s.mace.chestHotbar >= 0 && Math.abs(lift.goal.y() - lift.hopStartY) <= 1 && !lift.pastGoal(s);
        // 往下的跳（落点低于起飞点 1 格以上）不放烟花时按俯仰曲线（录像场景 2）
        double span = lift.hopStartY - lift.goal.y() >= 1 && lift.hopFrom != null ? Math.max(1, io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(lift.hopFrom, lift.goal)) : Double.NaN;
        var d = io.github.noncontextual.playerecho.brain.core.GlideHop.decide(s.self.pos, s.self.vel, yaw, s.self.pitch, yawAligned, boostLeft, !waiting && slot >= 0 && (!lift.hopGlide || shortfall), life,
                lift.hopReach ? lift.hopReachPitch : Double.NaN, lift.hopReach, lift.goal, apexCap, span, cutPush, lift.glideClear);
        lift.hopOk = d.sim() != null && !d.sim().low();
        // 普通视角（不是赶路的平稳视角）：1.5 格 / tick 的推力下转头慢几 tick 就冲过落点（ac_flight_bridge_1 实测平稳视角俯仰落后 5–9 tick，冲到首领后面 16 格才掉头）
        // O11-KO-1（短程跳带推力、没胸甲可换：同一俯冲触地）
        double hopDist = io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(s.self.pos, lift.goal), hopAbove = s.self.pos.y() - lift.goal.y();
        boolean contact = boosted && s.mace.chestHotbar < 0 && !lift.pastGoal(s) && hopAbove > -0.5 && hopDist <= Math.max(0, hopAbove) + 1 + hopHv * FollowLift.BOOST_DIVE_LAG;
        double pitch = contact ? Math.clamp(Ballistics.pitchTo(lift.goal.x() - s.self.pos.x(), lift.goal.y() - 1 - s.self.pos.y(), lift.goal.z() - s.self.pos.z()), 10, 60) : d.pitch();
        // W5R-G1
        if (lift.hopGlide && !boosted && !d.fire() && !lift.hopFlared)
            lift.hopFlared = io.github.noncontextual.playerecho.brain.core.GlideHop.pullUpDue(hopH, hopHv, s.self.vel.y(), s.self.fallDistance, s.self.pitch, pitch);
        if (lift.hopFlared && !boosted) pitch = Ballistics.flarePitch(s.self.vel.y());
        FollowLift.look(r, out, s, yaw, pitch); FollowLift.keys(r, out, 0, false, contact);
        long prior = lift.fireworkRequest.submission();
        lift.rocket(r, s, out, d.fire(), slot, flight);
        if (lift.fireworkRequest.submission() != prior) {
            boostUntil = s.tick + Ballistics.THRUST_DELAY - 1 + life;
            awaiting = true;
        }
        if ((s.tick - lift.phaseAt) % 5 == 0 || d.fire() || boosted || waiting) lift.listener.event(String.format(Locale.ROOT, "hop dist=%.1f above=%.1f hv=%.2f vy=%.2f pitch=%.0f/%.0f boost=%d reach=%s push=%s fire=%s flared=%s sim=%s",
                io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(s.self.pos, lift.goal), s.self.pos.y() - lift.goal.y(), s.self.vel.horizontalLength(), s.self.vel.y(), s.self.pitch, pitch, boostLeft, lift.hopReach, cutPush, d.fire(), lift.hopFlared,
                d.sim() == null ? "blocked" + lift.blockedWhy(s, yaw) : d.sim().arrived() ? "arrive" : d.sim().low() ? "low" : "open"), s);
    }

    // THRUST1228
    private int boostLeft(Snapshot s, boolean waiting) {
        boolean attached = s.self.fireworkBoostLeft > 0;
        if (waiting) return attached ? 1 : 0;
        if (!attached || awaiting && lift.rocketAt != s.tick) boostUntil = 0;
        awaiting = false;
        return attached ? (int) Math.max(1, boostUntil - s.tick) : 0;
    }

    /** W5R-G1：离落点那一层多高，脚下地面更高时按脚下 */
    double hopHeight(Snapshot s) {
        double above = s.self.pos.y() - lift.goal.y(), ground = s.mace.height(s.self.pos.y());
        return Double.isFinite(ground) ? Math.min(above, ground) : above;
    }
}
