package io.github.noncontextual.playerecho.brain.skill.escape;

import io.github.noncontextual.playerecho.brain.skill.SkillContext;

/**
 * 补给盒给拉开做法的口子（ShulkerRestock 实现；接口放在 escape 包，sustain → escape 单向，不成环）：
 * 补给只被近敌挡着时拉开，拉开期间报 clearing 让 supplyDue 跨扫描不掉，落地后等补给接手至多 holdTicks
 */
public interface SupplyGap {
    /** 真正缺关键物资、身上有装着它的盒，且只被近敌 / 安静期挡着（只有 wantedItemNearby 不算） */
    boolean gapWorth(SkillContext c);

    /** 这一 tick 在为补给拉开 */
    void markClearing(long now);

    /** 拉开到安全距离后等补给接手的上限（tick） */
    int holdTicks();
}
