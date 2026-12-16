package io.github.noncontextual.playerecho.brain.core;

/**
 * MOUSE_L 的取值之一（docs/SKILLS.md §5.1、§4.7 KbDisplacement）：左键一下，准星按"朝向 at"判定；
 * 服务端结算（击退方向）仍用上一 tick 末的朝向，即真人在两 tick 之间把准星甩回目标。
 */
public record Flick(Vec3 at) {}
