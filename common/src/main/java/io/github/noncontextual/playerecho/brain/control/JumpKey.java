package io.github.noncontextual.playerecho.brain.control;

/**
 * 空格的边沿（1.21.11 ClientPlayerEntity.tickMovement）：tick 开头记下上一 tick 的 jump，
 * 鞘翅展开（START_FALL_FLYING）要求本 tick 按着、上一 tick 没按。按住空格只在落地时重复起跳，空中不会展开。
 */
public final class JumpKey {
    private boolean last;

    /** 本 tick 的空格；返回是否是按下的那一 tick */
    public boolean press(boolean down) {
        boolean edge = down && !last;
        last = down;
        return edge;
    }

    public boolean last() {
        return last;
    }
}
