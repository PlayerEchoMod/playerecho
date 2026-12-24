package io.github.noncontextual.playerecho.brain.core;

/**
 * 仪式阵型的站位（docs/design/ceremony_v2.md 11-07 第 6 条，第二批「阵型」）：以首领为原点的水平偏移，命令层把它加到首领位置上当精确站格（不改寻路）。
 * 朝向 = 首领朝向取最近的 90°（首领转头时队形不来回甩）；f = 前、r = 右、d = 间距、n = 人数、i = 编号（0..n−1）。
 * 横排：首领身后 d 处一排、左右居中；纵列：首领身后一路排，第 i 名在 (i+1)·d；方阵：⌈√n⌉ 列，从首领身后 d 起逐行往后；圆阵：以首领为心、半径 max(d, n·d / 2π)
 */
public final class CeremonyFormation {
    private CeremonyFormation() {}

    /** 首领朝向取最近的 90°（原版 yaw，度） */
    public static double snap(double yaw) {
        return Math.round(yaw / 90.0) * 90.0;
    }

    /** 第 i 名（共 n 名）相对首领的水平偏移；保持当前 / 编号不在范围内为 null */
    public static Vec3 offset(Ceremony.Formation f, int i, int n, int spacing, double leaderYaw) {
        return offset(f, i, n, spacing, leaderYaw, 0);
    }

    public static Vec3 offset(Ceremony.Formation f, int i, int n, int spacing, double leaderYaw, int columns) {
        if (f == Ceremony.Formation.KEEP || n <= 0 || i < 0 || i >= n) return null;
        double y = Math.toRadians(snap(leaderYaw));
        // 原版朝向：前 = (−sin, cos)，右 = (−cos, −sin)
        double fx = Math.round(-Math.sin(y)), fz = Math.round(Math.cos(y)), rx = -fz, rz = fx;
        double d = spacing, back, side;
        switch (f) {
            case LINE -> {
                back = d;
                side = (i - (n - 1) / 2.0) * d;
            }
            case COLUMN -> {
                back = (i + 1) * d;
                side = 0;
            }
            case SQUARE -> {
                int cols = columns > 0 ? Math.min(columns, n) : (int) Math.ceil(Math.sqrt(n));
                back = (i / cols + 1) * d;
                int width = columns > 0 ? Math.min(cols, n - i / cols * cols) : cols;
                side = (i % cols - (width - 1) / 2.0) * d;
            }
            case CIRCLE -> {
                double radius = Math.max(d, n * d / (2 * Math.PI));
                double a = 2 * Math.PI * i / n;
                return new Vec3(Math.cos(a) * radius, 0, Math.sin(a) * radius);
            }
            default -> {
                return null;
            }
        }
        return new Vec3(-fx * back + rx * side, 0, -fz * back + rz * side);
    }
}
