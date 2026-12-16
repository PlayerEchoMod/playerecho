package io.github.noncontextual.playerecho.brain.control.route;

/**
 * 赶路与战斗的交接（§2.8）：战斗技能认领身体的那几 tick 赶路手段放手（Means.shouldCancel）；认领结束的那一 tick 返回「重选」，
 * 调用方丢掉旧候选、从当前状态重新选路。每兵一个，只记上一 tick 是否被认领
 */
public final class Handover {
    private boolean claimed;

    /** 每 tick 调一次；返回 true = 战斗刚放手，这一 tick 要从当前状态重选 */
    public boolean tick(boolean combatClaimed) {
        boolean released = claimed && !combatClaimed;
        claimed = combatClaimed;
        return released;
    }

    public boolean claimed() {
        return claimed;
    }
}
