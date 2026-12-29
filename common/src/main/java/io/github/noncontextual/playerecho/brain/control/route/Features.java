package io.github.noncontextual.playerecho.brain.control.route;

/**
 * 一条候选的特征（tick 当量）：T 预计用时（只由 Primitives 拼出）；R 物理风险 = P(失手 | 手段, 档) × 损失 + 确定的伤害；
 * keep = 珍珠「留作脱身」的机会代价（作者 11-20 §9.6）；items = 消耗道具个数（只记日志 / 拟合，不进 U）。
 */
public record Features(double T, double R, double keep, int items, double exchange) {
    public Features(double time, double risk, double keep, int items) {
        this(time, risk, keep, items, 0);
    }

    /** COMPOSE1227 */
    public Features delayed(double ticks, double extraKeep, int extraItems) {
        return new Features(T + ticks, R, keep + extraKeep, items + extraItems, Math.min(0, exchange));
    }

    public static final Features NONE = new Features(Double.POSITIVE_INFINITY, 0, 0, 0);

    public boolean feasible() {
        return Double.isFinite(T) && Double.isFinite(R) && Double.isFinite(keep) && Double.isFinite(exchange);
    }

    double net() {
        return feasible() ? exchange - (T + R + keep) : Double.NEGATIVE_INFINITY;
    }
}
