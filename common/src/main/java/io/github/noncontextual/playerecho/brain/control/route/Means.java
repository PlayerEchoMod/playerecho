package io.github.noncontextual.playerecho.brain.control.route;

import java.util.List;

/**
 * 手段统一接口（movement_fit_o11 §2.6 / §2.7 M2）：能不能用、从机会表出候选、按原语拼特征（解析估计）、精确可行性（只给胜出者）。
 * 不选手段、不按键、不扫世界、不自己估用时（只经 Primitives）。
 */
public interface Means {
    MeansKind kind();

    /** 前置（道具数、冷却、姿态）；false = 不出候选 */
    boolean available(RouteContext c);

    /** 从机会表出候选（不各自扫地形）；道具相关的部分按这名兵的 stock */
    List<Candidate> propose(Affordances a, RouteContext c);

    /** 解析估计（排序用，便宜）；不可行返回 Features.NONE */
    Features estimate(Candidate cand, RouteContext c);

    /** 精确可行性（贵，只对排序胜出者调；默认可行） */
    default boolean verify(Candidate cand, RouteContext c, Affordances a) {
        return true;
    }

    /**
     * W3-5（I4 的修订特征）：落点定成 landing（执行层建好的落点）后精确算过的特征；不可行为 Features.NONE。默认 = verify 过就沿用解析估计。
     * 返回 Features 而不是 RouteScorer.Verdict：M2 不引 M3（§2.7 依赖方向），包成 Verdict 归调用方
     */
    default Features check(Candidate cand, io.github.noncontextual.playerecho.brain.core.Vec3 landing, RouteContext c, Affordances a) {
        return verify(cand, c, a) ? cand.features() : Features.NONE;
    }

    /**
     * 放弃条件（§2.6 schedule / shouldCancel，§2.8）：只报事实——战斗技能按现有优先级认领了身体（例：滑翔中目标进入下砸窗口）就放手，不抢键；
     * 要不要重选由 M0（MoveIntent）定
     */
    default boolean shouldCancel(Candidate cand, MotionFact motion, boolean combatClaimed) {
        return combatClaimed;
    }
}
