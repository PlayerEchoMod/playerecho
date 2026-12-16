package io.github.noncontextual.playerecho.brain.control.route;

/** 情境信号（movement_fit_o11 §2.6）：只调权重 / 道具代价，不直接选手段。珍珠用途排序 脱身 > 追敌 > 跟随（§9.6） */
public enum Situation { DISENGAGE, CHASE, FOLLOW, TRAVEL }
