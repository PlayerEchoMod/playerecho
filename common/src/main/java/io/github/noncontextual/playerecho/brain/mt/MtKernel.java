package io.github.noncontextual.playerecho.brain.mt;

import java.util.HashMap;
import java.util.Map;

/**
 * MT-2 要并行的内核（perf_mt.md §2.1、§6 MT-2a / MT-2b）。MT-0 只量命中率：fork 时按预计输入算一次键，消费点按实际输入再算一次，
 * 计 mt:pred:&lt;id&gt;:hit / :miss:&lt;哪一项&gt; / :none（这名兵这次没预取，例如上一 tick 没决策、这一处上一 tick 没调过）。键的字段见 perf_mt.md「MT-0 实现记录」
 */
public enum MtKernel {
    /** 防锤威胁（SnapshotBuilder.threats） */
    THREAT("threat"),
    /** 背包选择器（SnapshotBuilder.build 的物品格部分 + invScan） */
    INV("inv"),
    /** MaceProbe.fill（保护值、柱扫描） */
    PROBE("probe"),
    /** OthersView（BotUnit.othersForHost） */
    OTHERS("others"),
    /** 矛线自己人（MacePack.friendlyInSpearLane） */
    SPEAR("spear"),
    /** 准星的实体判定（BotInput.seenRaycast），按本 tick 第几次调用对齐 */
    SEENRAY("seenRay"),
    /** 准星的方块射线（Entity.raycast 那几处），按本 tick 第几次调用对齐 */
    XHAIR("xhair"),
    /** 视线原始射线（LosCache 真射一条的那一行），按目标对齐 */
    RAY("ray"),
    /** 声音粗筛（BotUnit.listenSounds 的响度 + 敌我） */
    SOUND("sound"),
    /** 候选敌我表（BotUnit.simpleNearest 的候选扫描） */
    STANCE("stance"),
    /** DescendProbe.fill */
    DESCEND("descend"),
    /** 预备阶段建玩家网格（PlayerIndex.ensure 提前建与懒建是否相同） */
    INDEX("playerIndex");

    public final String id;
    final String hit, none;
    private final Map<String, String> miss = new HashMap<>();

    MtKernel(String id) {
        this.id = id;
        hit = "mt:pred:" + id + ":hit";
        none = "mt:pred:" + id + ":none";
    }

    /** 计数键；outcome = null 命中、MtBuffer.NONE 没预取、其余为变了的那一项 */
    String key(String outcome) {
        if (outcome == null) return hit;
        if (outcome == MtBuffer.NONE) return none;
        return miss.computeIfAbsent(outcome, o -> "mt:pred:" + id + ":miss:" + o);
    }
}
