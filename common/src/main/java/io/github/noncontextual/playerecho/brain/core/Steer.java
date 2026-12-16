package io.github.noncontextual.playerecho.brain.core;

/**
 * MOVE_PLANAR 的取值之一：朝世界水平方向 (dx, dz) 移动、不转头。输入层在本 tick 的 LOOK 生效之后按朝向量化成八方向 WASD，
 * 前方是危险格就不按（与 Move 的区别：Move 直接给按键）。
 */
public record Steer(double dx, double dz) {}
