package io.github.noncontextual.playerecho.brain.core;

/** 目标从哪来（v3_contracts §1.1）：目标层输出，需要层与打法只读 */
public enum TargetSource { NONE, SEEN, ATTACKER, ORDERED, PROTECT_LEADER, HEARD }
