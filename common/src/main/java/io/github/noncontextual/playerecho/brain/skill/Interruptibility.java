package io.github.noncontextual.playerecho.brain.skill;

/** 当前步的可打断性（§6.6 I2）：NEVER 只让 REFLEX 抢；AT_STEP_END 本步结束后让出；ANY 立即让出 */
public enum Interruptibility {
    NEVER, AT_STEP_END, ANY
}
