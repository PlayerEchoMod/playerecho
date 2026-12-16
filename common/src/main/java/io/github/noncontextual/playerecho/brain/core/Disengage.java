package io.github.noncontextual.playerecho.brain.core;

/**
 * 脱离交战的锁存（审计 D2）：目标丢了但这一 tick 还在搭路（不能半路清掉带搭路步骤的路径）时记下来，搭完、目标仍然没有时再脱离；
 * 中途重新有了目标就作废。原来只在"上一 tick 有目标、这一 tick 没有"的那一 tick 判，搭路中丢目标的那次脱离整个被跳过。每兵一份
 */
public final class Disengage {
    private boolean due;

    /** 每 tick 调一次：had = 上一 tick 有目标，has = 这一 tick 有目标；返回 true = 这一 tick 脱离 */
    public boolean tick(boolean had, boolean has, boolean bridging) {
        if (has) {
            due = false;
            return false;
        }
        if (had) due = true;
        if (!due || bridging) return false;
        due = false;
        return true;
    }
}
