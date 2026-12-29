package io.github.noncontextual.playerecho.brain.control.route;

import io.github.noncontextual.playerecho.brain.core.Vec3;

/**
 * 坑底脱身（WINDROUTE1228）：地面路已用尽（RouteContext.noRoad）、能从当前站立格走近坑壁、还有足够方块时，
 * 出一条「垫到坑沿」的改地形候选（EditPath，detail = {@link #DETAIL}），与珍珠 / 风弹珍珠一起打分；选中后坑沿那格交寻路器当途经点（TravelIntent.mouth），
 * 寻路器第二阶段搜索在墙根垫上去。改前坑里只有走路 / 远处改地形 / 落点候选，全不可行 → all-infeasible 原地等、执行层反复换道具
 */
public final class PitEscape {
    private PitEscape() {}

    public static final String DETAIL = "pit";
    /** 坑壁离脚这么近以内才算「在坑里」（台阶在远处的是普通上坡，归寻路器） */
    public static final double NEAR = 6;
    /** 垫到坑沿以外多备的块（站上柱顶后接到沿上、被打掉一块） */
    public static final int SPARE = 2;

    // PITDECK1228
    public static Affordances.Ledge wall(Affordances a, Vec3 from) {
        if (a.ledges.isEmpty()) return null;
        double x = Math.floor(from.x()) + 0.5, z = Math.floor(from.z()) + 0.5;
        boolean here = false;
        for (int i = 0; i + 1 < a.cells.size(); i++) {
            Vec3 base = a.cells.get(i);
            if (!here) {
                if (base.x() != x || base.z() != z || base.y() != from.y()) continue;
                here = true;
            }
            if (Vec3.horizontalDistance(from, base) > NEAR || !dry(a.profile.get(i)) || !dry(a.profile.get(i + 1))) return null;
            Vec3 top = a.cells.get(i + 1);
            double dy = top.y() - base.y();
            if (dy < 0 && -dy > Tuning.get().m("fallSafe")) return null;
            if (dy <= 1) continue;
            for (var wall : a.ledges) if (base.equals(wall.base()) && top.equals(wall.top())) return wall;
            return null;
        }
        return null;
    }

    private static boolean dry(Affordances.Column col) {
        return col.standable() && !col.water() && !col.web();
    }

    public static boolean pillar(boolean noRoad, double rise, int blocks) {
        return noRoad && rise > 0 && blocks >= blocks(rise);
    }

    /** 垫到坑沿要的块数 */
    public static int blocks(double rise) {
        return (int) Math.ceil(rise) + SPARE;
    }
}
