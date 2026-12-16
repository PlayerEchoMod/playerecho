package io.github.noncontextual.playerecho.brain.control.route;

import io.github.noncontextual.playerecho.brain.core.Vec3;

/**
 * 坑底脱身（TNT 坑 10–25 格深）：地面路已用尽（RouteContext.noRoad）、剖面第一道台阶就在脚边、比风弹跳够得着的高（RouteParams.WIND_DY）还高时，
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

    /** 剖面里脚边的坑壁（第一道台阶，离 from 水平 ≤ NEAR）；没有为 null */
    public static Affordances.Ledge wall(Affordances a, Vec3 from) {
        if (a.empty() || a.ledges.isEmpty()) return null;
        Affordances.Ledge l = a.ledges.getFirst();
        return l.base().sub(from).horizontalLength() <= NEAR ? l : null;
    }

    /** 要不要出垫到坑沿的候选：地面没路、坑沿比风弹跳的门高、块够垫满高差加 SPARE */
    public static boolean pillar(boolean noRoad, double rise, int blocks) {
        return noRoad && rise > RouteParams.WIND_DY && blocks >= blocks(rise);
    }

    /** 垫到坑沿要的块数 */
    public static int blocks(double rise) {
        return (int) Math.ceil(rise) + SPARE;
    }
}
