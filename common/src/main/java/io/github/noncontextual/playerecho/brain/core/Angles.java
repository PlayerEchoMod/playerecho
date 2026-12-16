package io.github.noncontextual.playerecho.brain.core;

/** 角度（度）小工具的唯一实现（AG1128 R4，D-T8）：取到 [−180, 180)、有符号差、绝对差。名字说明返回哪一种 */
public final class Angles {
    private Angles() {}

    /** 取到 [−180, 180)（180 → −180） */
    public static double wrap(double a) {
        a %= 360;
        if (a >= 180) a -= 360;
        if (a < -180) a += 360;
        return a;
    }

    /** AG1128 R13: preserve rounding at the intermediate offset for existing callers. */
    public static double wrapWithOffset(double a) {
        return ((a % 360) + 540) % 360 - 180;
    }

    /** a − b 取到 [−180, 180)：从 b 转到 a 要转多少、往哪边 */
    public static double signedDiff(double a, double b) {
        return wrap(a - b);
    }

    /** a 与 b 差多少度，[0, 180] */
    public static double absDiff(double a, double b) {
        return Math.abs(signedDiff(a, b));
    }

    /** AG1128 R17: preserve rounding at the intermediate offset for existing callers. */
    public static double absDiffWithOffset(double a, double b) {
        double d = Math.abs(((a - b) % 360 + 360) % 360);
        return d > 180 ? 360 - d : d;
    }
}
