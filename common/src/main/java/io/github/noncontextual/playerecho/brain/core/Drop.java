package io.github.noncontextual.playerecho.brain.core;

/**
 * MOVE_PLANAR 的取值之一：按 W 走下高处（docs/DESCEND.md §4 走出去）。与 Move 的区别：输入层不按悬崖拦截这次按键
 * （B1b 起所有按键都过 InputHazard.hazardAhead），传送门、危险格照拦。只有决定跳下的技能（Descend）用。
 */
public record Drop(int forward) {}
