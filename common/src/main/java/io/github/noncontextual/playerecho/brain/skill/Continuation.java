package io.github.noncontextual.playerecho.brain.skill;

/** 续做规则（brain_v3_target §2.6）：不服务当前需要时凭什么做完手上的事；NONE = 不续做 */
public enum Continuation { NONE, CARRIER, COMMITMENT, MAINTAIN }
