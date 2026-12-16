package io.github.noncontextual.playerecho.brain.data;

/**
 * 寻路的可调参数（skills/pursue.json 的 共用段，docs/NAVIGATION.md §3–§8）。
 * 移动耗时是原版运动常数推出的，不在这里（Moves）。
 */
public record NavParams(
        /** 全局每 tick 节点展开上限，与每个搜索每 tick 至少分到的节点数 */
        int nodesPerTick, int minGrant,
        /** 单次搜索节点上限；搜索范围水平 / 竖直外扩 */
        int searchNodes, int marginXZ, int marginY,
        double heuristicWeight,
        /** 自由下落上限（摔落门槛）；落点是水时的上限；困住时（只走 ≤ maxFall 的路没有出路）允许跳下的上限，会摔掉血 */
        int maxFall, int maxFallWater, int riskFall,
        /** 第二阶段：单块挖掘上限，每块额外罚分；每块放置的罚分 */
        int maxBreakTicks, double breakPenalty, double placePenalty,
        /** 开门另加的 tick */
        double doorTicks,
        /** 直线检查的最远距离、检查间隔 */
        int directMax, int directEvery,
        /** 两次搜索最少间隔；目标离路径终点多远重算；离路径多远算偏离；多少 tick 没靠近算卡住 */
        int repathEvery, double goalMoved, double deviation, int stuckTicks,
        /** 部分路径至少比起点近这么多格才算有进展；找不到路后等多久再找；等预约的方块多久后重找 */
        double progressMin, int giveUpTicks, int reservedWait,
        /** F1：本 tick 寻路（取额度到记账之间）的墙钟上限，ns；0 = 关闭 */
        long tickNanos) {
    /** 不带墙钟上限（tickNanos = 0）：单测和手写参数用；运行时从 skills/pursue.json 读 */
    public NavParams(int nodesPerTick, int minGrant, int searchNodes, int marginXZ, int marginY, double heuristicWeight,
                     int maxFall, int maxFallWater, int riskFall, int maxBreakTicks, double breakPenalty, double placePenalty,
                     double doorTicks, int directMax, int directEvery, int repathEvery, double goalMoved, double deviation, int stuckTicks,
                     double progressMin, int giveUpTicks, int reservedWait) {
        this(nodesPerTick, minGrant, searchNodes, marginXZ, marginY, heuristicWeight, maxFall, maxFallWater, riskFall,
                maxBreakTicks, breakPenalty, placePenalty, doorTicks, directMax, directEvery, repathEvery, goalMoved, deviation, stuckTicks,
                progressMin, giveUpTicks, reservedWait, 0);
    }

    /** 同一组参数、下落上限换成 fall（困住时的跳下搜索） */
    public NavParams withMaxFall(int fall) {
        return new NavParams(nodesPerTick, minGrant, searchNodes, marginXZ, marginY, heuristicWeight, fall, maxFallWater, riskFall,
                maxBreakTicks, breakPenalty, placePenalty, doorTicks, directMax, directEvery, repathEvery, goalMoved, deviation, stuckTicks,
                progressMin, giveUpTicks, reservedWait, tickNanos);
    }

    /** 失败后只加总搜索额度；每 tick 展开预算保持不变。 */
    public NavParams detour() {
        return new NavParams(nodesPerTick, minGrant, searchNodes * 4, marginXZ * 3, marginY * 3, heuristicWeight, maxFall, maxFallWater, riskFall,
                maxBreakTicks, breakPenalty, placePenalty, doorTicks, directMax, directEvery, repathEvery, goalMoved, deviation, stuckTicks,
                progressMin, giveUpTicks, reservedWait, tickNanos);
    }

    /** 同一组参数、水平外扩换成 margin（第一阶段在默认范围里穷尽时放宽一次找绕远的路） */
    public NavParams withMargin(int margin) {
        return new NavParams(nodesPerTick, minGrant, searchNodes, margin, marginY, heuristicWeight, maxFall, maxFallWater, riskFall,
                maxBreakTicks, breakPenalty, placePenalty, doorTicks, directMax, directEvery, repathEvery, goalMoved, deviation, stuckTicks,
                progressMin, giveUpTicks, reservedWait, tickNanos);
    }
}
