package io.github.noncontextual.playerecho.brain.core;

/** 有效距离区间（格） */
public record Range(double lo, double hi) {
    public static final double MELEE_REACH = 3.0;
    public static final double ATTACK_TOLERANCE = 3.0;

    public boolean contains(double d) {
        return d >= lo && d <= hi;
    }

    /** 贴身滞回（closeEnter 内进入、closeExit 外退出；没有目标时距离按无穷远） */
    public static final class CloseLatch {
        private final double enter, exit;
        private boolean close;

        public CloseLatch(double enter, double exit) {
            this.enter = enter;
            this.exit = exit;
        }

        /** 按本 tick 的距离更新并返回是否贴身 */
        public boolean update(double dist) {
            if (dist <= enter) close = true;
            else if (dist > exit) close = false;
            return close;
        }

        public boolean close() {
            return close;
        }
    }
}
