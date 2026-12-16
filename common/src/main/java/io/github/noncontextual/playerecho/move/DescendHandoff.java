package io.github.noncontextual.playerecho.move;

import io.github.noncontextual.playerecho.brain.core.Vec3;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

/**
 * 飞行交接（DESC 的飞行部分；arch_split_0806 §2.4 第 2 步）：原 Navigator 的 flightRoute / flightTarget / flightPlanned 与 flight 四件。
 * Navigator 持一份并委托；准备 / 结束飞行时的 disengage 仍由 Navigator 在原位调用。"想下去"（descendAt 等）与 returnBlocked 聚合查询留在 Navigator
 */
public final class DescendHandoff {
    private java.util.List<io.github.noncontextual.playerecho.brain.core.Vec3> flightRoute = java.util.List.of();
    /** W3 I7：flightRoute 的计划（FlightRoutes.lastPlan，与航线同时换）；航线不是这里排的（prepare）为 null */
    private io.github.noncontextual.playerecho.brain.core.FlightPlan flightPlan;
    private io.github.noncontextual.playerecho.brain.core.Vec3 flightTarget;
    private long flightPlanned = Long.MIN_VALUE / 2;
    private int plannedMinLeg = FlightRoutes.MIN_LEG;
    private boolean plannedRockets = true;
    /** 调试：上一次规划的结果（FlightRoutes.lastRefusal 或 "ok"） */
    private String planWhy = "-";

    String planWhy() {
        return planWhy;
    }

    io.github.noncontextual.playerecho.brain.core.FlightPlan plan() {
        return flightPlan;
    }

    private void adopt(java.util.List<Vec3> route) {
        flightRoute = route;
        flightPlan = route.isEmpty() || FlightRoutes.lastPlan == null || !FlightRoutes.lastPlan.route().equals(route) ? null : FlightRoutes.lastPlan;
    }

    private static final double TARGET_DRIFT = 4;
    private final FlightPlanAdmission followAdmission = new FlightPlanAdmission();
    private long followAttempt = Long.MIN_VALUE / 2;

    private boolean followSlot(ServerLevel world, long tick) {
        if (tick - followAttempt < 20 || !followAdmission.grant(world, tick)) return false;
        followAttempt = tick;
        return true;
    }

    java.util.List<Vec3> flight(ServerPlayer player, Vec3 target, long tick, boolean wanted, boolean active,
            int maxLeg, int minLeg, boolean rockets, boolean follow, boolean track, boolean airborneLeader) {
        return flight(player, target, tick, wanted, active, maxLeg, minLeg, rockets, follow, track, airborneLeader, false);
    }

    /** offPlan = W3-8 偏离事实（飞着、计划 OFF_CORRIDOR / EXPIRED）：从当前位置重排（选路重出绕 / 越；额度同跟飞重排），排不出照旧飞这条 */
    java.util.List<Vec3> flight(ServerPlayer player, Vec3 target, long tick, boolean wanted, boolean active,
            int maxLeg, int minLeg, boolean rockets, boolean follow, boolean track, boolean airborneLeader, boolean offPlan) {
        if (active) {
            if (offPlan && !track && flightTarget != null && !flightRoute.isEmpty() && followSlot(player.level(), tick)) {
                var fresh = follow ? FlightRoutes.follow(player, flightTarget, maxLeg, FlightRoutes.MIN_LEG_WATER, airborneLeader)
                        : FlightRoutes.plan(player.level(), player, new Vec3(player.getX(), player.getY(), player.getZ()), flightTarget, maxLeg, FlightRoutes.MIN_LEG_WATER, rockets);
                planWhy = fresh.isEmpty() ? "replan " + FlightRoutes.lastRefusal : "replanned";
                if (!fresh.isEmpty()) {
                    adopt(fresh);
                    flightPlanned = tick;
                }
            }
            if (track && target != null && !flightRoute.isEmpty() && flightTarget != null) {
                Vec3 end = flightRoute.getLast();
                boolean moved = target.sub(flightTarget).length() > TARGET_DRIFT;
                boolean extend = end.sub(target).horizontalLength() > FlightRoutes.MIN_LEG
                        && Math.hypot(player.getX() - end.x(), player.getZ() - end.z()) < FlightRoutes.MIN_LEG;
                if ((moved || extend) && followSlot(player.level(), tick)) {
                    var fresh = FlightRoutes.follow(player, target, maxLeg, FlightRoutes.MIN_LEG_WATER, airborneLeader);
                    if (!fresh.isEmpty()) {
                        adopt(fresh);
                        flightTarget = target;
                        flightPlanned = tick;
                    }
                }
            }
            return flightRoute;
        }
        if (!wanted || target == null) {
            // 下一次要飞（选路 M0 刚选中鞘翅族）当 tick 就排，不沿用上次的节拍
            flightRoute = java.util.List.of();
            flightPlan = null;
            flightTarget = null;
            planWhy = target == null ? "noTarget" : "notRequested";
            return flightRoute;
        }
        // 搭路改飞的短航线被拒时 5 tick 再问（兵正走向坑沿，到了沿上要赶在第一块放下之前起飞）；其余 40 tick
        int every = flightRoute.isEmpty() && minLeg <= FlightRoutes.MIN_LEG_GAP ? 5 : 40;
        if (tick - flightPlanned >= every || flightTarget == null || flightTarget.sub(target).length() > TARGET_DRIFT || minLeg != plannedMinLeg || rockets != plannedRockets) {
            if (follow && !followSlot(player.level(), tick)) {
                return flightTarget != null && flightTarget.sub(target).length() <= TARGET_DRIFT && minLeg == plannedMinLeg
                        && rockets == plannedRockets ? flightRoute : java.util.List.of();
            }
            flightTarget = target; flightPlanned = tick; plannedMinLeg = minLeg; plannedRockets = rockets;
            adopt(follow ? FlightRoutes.follow(player, target, maxLeg, FlightRoutes.MIN_LEG, airborneLeader)
                    : FlightRoutes.plan(player.level(), player,
                    new io.github.noncontextual.playerecho.brain.core.Vec3(player.getX(), player.getY(), player.getZ()), target, maxLeg, minLeg, rockets));
            planWhy = flightRoute.isEmpty() ? FlightRoutes.lastRefusal : "ok";
        }
        return flightRoute;
    }

    /** Navigator.prepareFlight 在 disengage 之后调 */
    void prepare(io.github.noncontextual.playerecho.brain.core.Vec3 target, java.util.List<io.github.noncontextual.playerecho.brain.core.Vec3> route, long tick) {
        flightTarget = target; flightRoute = java.util.List.copyOf(route); flightPlan = null; flightPlanned = tick;
    }

    Object entryToken(long entered) {
        return flightPlanned==entered && flightTarget!=null && !flightRoute.isEmpty()?flightRoute:null;
    }

    /** Navigator.flightDone 在 disengage 之前调 */
    void done() {
        flightRoute = java.util.List.of(); flightPlan = null; flightTarget = null;
    }
}
