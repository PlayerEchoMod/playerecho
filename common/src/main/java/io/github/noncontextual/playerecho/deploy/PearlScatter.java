package io.github.noncontextual.playerecho.deploy;

import io.github.noncontextual.playerecho.brain.core.Vec3;

import java.util.function.IntUnaryOperator;

/**
 * 珍珠炮 / 生物炮的爆开方向与初速，照 Elenisil「UnstableSMP Null Technology 1.21.4」数据包 pearl_orbital（作者 11-07「全部用他的」）：
 * 每颗随机偏航 0–359°，俯角三档 50–70° / 71–80° / 81–89° 按 200 : 50 : 25 分（他固定 275 颗，我们按要发的数量按比例分，前 8/11 第一档、
 * 再 2/11 第二档、其余第三档）；他在盔甲架朝向前方 0.5 格生成珍珠、原点放 0 引信 TNT 推开。这里不放真 TNT（会伤到投送的兵、队员和生物），
 * 按原版 ExplosionImpl 的推力算同一个初速：方向 = 原点 → 珍珠眼睛（前方 0.5 格 + 眼高 0.2125），大小 = (1 − 0.5 / 8) × 暴露度 1 = 0.9375 格/tick
 */
public final class PearlScatter {
    private PearlScatter() {}

    static final int[] WEIGHTS = {200, 50, 25};
    public static final int[][] PITCH = {{50, 70}, {71, 80}, {81, 89}};
    /** 盔甲架朝向前方生成的距离、末影珍珠眼高（0.25 × 0.85）、TNT 威力 4 */
    static final double AHEAD = 0.5, PEARL_EYE = 0.2125, TNT_POWER = 4;
    public static final double SPEED = 1 - AHEAD / (2 * TNT_POWER);

    /** 第 index 颗（共 count 颗）属于哪一档：按 200 : 50 : 25 的累计比例四舍五入切分 */
    public static int band(int index, int count) {
        int total = WEIGHTS[0] + WEIGHTS[1] + WEIGHTS[2];
        long first = Math.round((double) count * WEIGHTS[0] / total), second = Math.round((double) count * (WEIGHTS[0] + WEIGHTS[1]) / total);
        return index < first ? 0 : index < second ? 1 : 2;
    }

    /** rng.applyAsInt(n) = [0, n) 的随机整数（同他的 random value，整数度） */
    public static Vec3 velocity(int index, int count, IntUnaryOperator rng) {
        int[] range = PITCH[band(index, count)];
        int yaw = rng.applyAsInt(360), pitch = range[0] + rng.applyAsInt(range[1] - range[0] + 1);
        return push(yaw, pitch);
    }

    /** 原版朝向（偏航、俯角，度）的视线方向前方 AHEAD 格、眼高 PEARL_EYE 处的珍珠，被原点 TNT 推出的速度 */
    public static Vec3 push(double yaw, double pitch) {
        double y = Math.toRadians(yaw), p = Math.toRadians(pitch);
        Vec3 eye = new Vec3(-Math.sin(y) * Math.cos(p) * AHEAD, -Math.sin(p) * AHEAD + PEARL_EYE, Math.cos(y) * Math.cos(p) * AHEAD);
        return eye.scale(SPEED / eye.length());
    }
}
