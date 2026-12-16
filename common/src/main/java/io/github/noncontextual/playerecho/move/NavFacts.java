package io.github.noncontextual.playerecho.move;

import io.github.noncontextual.playerecho.brain.control.nav.Path;

/** 寻路器对外的只读事实（Navigator 已到行数上限，新查询放这里） */
public final class NavFacts {
    private NavFacts() {}

    /**
     * 手上的完整路已走到最后一格、没在搜、没在直走、没要重找、不在没路等待：寻路器按「到了」站着（Navigator 的 d.done 分支）。
     * 起点就在目标半径内时路只有一格（[stall] 里的 follow=0/1 next=-）
     */
    public static boolean pathSpent(Navigator n, int now) {
        PlanState plan = n.plan;
        Path fp = plan.follow.path();
        return fp != null && fp.complete() && plan.follow.index() >= fp.size() - 1
                && plan.search == null && !plan.direct && !plan.replan && now >= plan.giveUpUntil;
    }
}
