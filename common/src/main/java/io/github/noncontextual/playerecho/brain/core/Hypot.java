package io.github.noncontextual.playerecho.brain.core;

/**
 * P4c #1（perf_p4.md「P4c 实现记录」）：`Math.hypot(dx, dz) > r` 的等价快算。
 * hypot 走 StrictMath（fdlibm），比平方和慢一个量级；这里先比平方和，只有离阈值相对 1e-9 以内（或输入有 NaN / 阈值不在 (1e-100, 1e100)）才退回 hypot。
 * <p>
 * 为什么判定逐位相同：设 E = √(dx² + dz²) 的精确值，u = 2⁻⁵³。s = dx·dx + dz·dz 两次乘、一次加各至多 u 的相对误差（下溢的绝对误差 ≤ 2⁻¹⁰⁷³，
 * 阈值平方 ≥ 1e-200 时可忽略），所以 s ∈ E²·[(1 − u)², (1 + u)²]；Math.hypot 的规格是与 E 差不到 1 ulp，即 hypot ∈ E·[1 − 2u, 1 + 2u]。
 * s > r²(1 + 1e-9) ⇒ E > r(1 + 1e-10) ⇒ hypot > r；s < r²(1 − 1e-9) ⇒ E < r(1 − 1e-10) ⇒ hypot < r。带内两边都交给 hypot 本身。
 * s 溢出成 +∞ 时 E ≥ 1e154 > r，hypot > r；dx 或 dz 为 ±∞ 时 hypot = +∞，s = +∞（或 NaN 走 hypot）。Java 不做 FMA 合并，s 在各平台相同。
 */
public final class Hypot {
    public static boolean on = true;
    static final double BAND = 1e-9;

    private Hypot() {}

    /** Math.hypot(dx, dz) > r，结果与它逐次相同 */
    public static boolean gt(double dx, double dz, double r) {
        if (r > 1e-100 && r < 1e100) {
            double s = dx * dx + dz * dz, rr = r * r;
            if (s > rr * (1 + BAND)) return true;
            if (s < rr * (1 - BAND)) return false;
        }
        return Math.hypot(dx, dz) > r;
    }
}
