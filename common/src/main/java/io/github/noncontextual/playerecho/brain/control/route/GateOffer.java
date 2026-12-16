package io.github.noncontextual.playerecho.brain.control.route;

import io.github.noncontextual.playerecho.brain.core.Vec3;

/**
 * 一扇自家门（gate_network_1210 §3）：入口门方块中心、按去向预估的出口（真正的出口在传送那一刻再选）、原版等待 + 出口排队（tick）、
 * 门方块格（BlockPos.asLong，寻路放行用）。宿主按兵填进 RouteContext.gates，手段只读
 */
public record GateOffer(long id, Vec3 entry, Vec3 exit, double delay, long[] cells) {}
