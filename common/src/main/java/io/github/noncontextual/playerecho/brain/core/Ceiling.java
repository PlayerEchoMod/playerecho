package io.github.noncontextual.playerecho.brain.core;

/** W3 I8：宿主惰性回调，脚所在格 (x, y, z) 上方第一块挡头方块的底面绝对 y（够不着为 +∞）；宿主按格缓存，只在提议起跳的 tick 调 */
@FunctionalInterface
public interface Ceiling {
    double at(int x, int y, int z);

    Ceiling OPEN = (x, y, z) -> Double.POSITIVE_INFINITY;
}
