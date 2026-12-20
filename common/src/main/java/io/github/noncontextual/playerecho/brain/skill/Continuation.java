package io.github.noncontextual.playerecho.brain.skill;

/** 续做规则（brain_v3_target §2.6）：不服务当前需要时凭什么做完手上的事；NONE = 不续做 */
public enum Continuation {
    NONE, CARRIER, COMMITMENT, MAINTAIN,
    /** 反射借用（§2.7 反射车道，如防连击扔一发珍珠）：在任何需要下开始与做完，条件失效 / 超时即放下；不是载体 */
    REFLEX
}
