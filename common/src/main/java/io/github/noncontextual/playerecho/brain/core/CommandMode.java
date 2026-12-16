package io.github.noncontextual.playerecho.brain.core;

/** 指令模式（v3_contracts §1.3）：COMMAND 需要的参数，由命令层给出 */
public enum CommandMode { FOLLOW, HOLD, PATROL, MOVE_TO, WANDER, REGROUP, ATTACK, NONE }
