package io.github.noncontextual.playerecho.brain.skill.command;

import io.github.noncontextual.playerecho.brain.core.CommandMode;
import io.github.noncontextual.playerecho.brain.core.CommandParams;

/**
 * 停顿状态（brain_v3_target §3 follow() 行：idle 输入由命令参数决定）：NONE = 不闲着；WANDER = 在阵位附近闲着（原 idleGate）；
 * LOOK = 原地只环顾不走（起步延迟、归队前的停顿，原 idleGate + idleLookOnly）
 */
public enum Pause {
    NONE, WANDER, LOOK;

    /**
     * 停顿的唯一判据（legacy_migration S1，修 B4：Idle 读宿主建快照时按它写的 Snapshot.idle，不再读命令段当 tick 写的旧门；漫步 / 站住按它接活）。
     * 顺序同旧 follow()：听令（命令参数的 paused 除归队外都是听令）→ 过门 / 在搭环格 → 赶路 / 起步 → 站定闲着 → 归队停顿。portal = 首领过了门、该跟着进门；
     * busy = 这一 tick 有环格要搭（门边平台）
     */
    public static Pause of(CommandParams k, boolean portal, boolean busy) {
        if (k.anchor() == null || portal || busy) return NONE;
        if (k.paused() && k.mode() != CommandMode.REGROUP) return NONE;
        return switch (k.mode()) {
            case FOLLOW, MOVE_TO, PATROL -> k.starting() ? LOOK : NONE;
            case WANDER, HOLD -> WANDER;
            case REGROUP -> k.paused() ? LOOK : NONE;
            default -> NONE;
        };
    }
}
