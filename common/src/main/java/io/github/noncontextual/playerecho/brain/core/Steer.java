package io.github.noncontextual.playerecho.brain.core;

/**
 * MOVE_PLANAR 的取值之一：朝世界水平方向 (dx, dz) 移动、不转头。输入层在本 tick 的 LOOK 生效之后按朝向量化成八方向 WASD，
 * 前方是危险格就不按（与 Move 的区别：Move 直接给按键）。
 */
public record Steer(double dx, double dz, boolean path) {
    public Steer(double dx, double dz) {
        this(dx, dz, false);
    }

    /** 寻路的前进换算来的：前方落差按寻路这一 tick 批准的算，计划好的跳下不被悬崖判断拦住 */
    public static Steer path(double dx, double dz) {
        return new Steer(dx, dz, true);
    }

    @Override
    public String toString() {
        return "Steer[dx=" + dx + ", dz=" + dz + (path ? ", path" : "") + "]";
    }
}
