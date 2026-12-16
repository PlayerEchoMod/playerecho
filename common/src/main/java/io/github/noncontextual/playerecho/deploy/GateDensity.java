package io.github.noncontextual.playerecho.deploy;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * 地狱门分布的「密度」（design/tnt_minecart.md §1）：布局表水平偏移的倍率与「贴紧」的由内向外候选，纯几何，不碰 Minecraft 类型（单测）。
 * 标准档不经过这里的任何换算（StrikeJob 只在非标准档调用），开出来的门与改前逐位相同。
 */
public final class GateDensity {
    /** 稀疏 / 密集原位失败、邻近候选也失败后，从原位由内向外再找的半径（格） */
    static final int FALLBACK_RADIUS = 6;
    /** 门与门站格的最小间隔：StrikeJob.nearGate 跳过 ±3 格内的候选 */
    public static final int SPACING = 4;
    /** 贴紧档悬空的门之间至少隔这么多格（站格），跳过 ±5 格内：门挨得更近时一座门的矿车落在旁边门的平台上（11-12 GameTest，design/tnt_minecart.md §4.1，AI 助手代定） */
    static final int HOVER_SPACING = 6;
    /** 贴紧档悬空层空出目标那一柱：站格离中心至少这么多格（切比雪夫距离） */
    static final int HOVER_CLEAR = 3;

    private GateDensity() {}

    /** 布局表的一个水平偏移乘倍率，按绝对值四舍五入（正负对称，免得 −1.5 与 1.5 取整不一样） */
    public static int scale(int offset, StrikeSettings.Density d) {
        if (d == StrikeSettings.Density.NORMAL) return offset;
        long r = Math.round(Math.abs(offset) * d.scale);
        return (int) (offset < 0 ? -r : r);
    }

    /** 开门要加载的区块半径（布局表 bound 按倍率换算；贴紧 = 由内向外的半径 + 门框与上层错开的余量） */
    public static int bound(int layoutBound, StrikeSettings.Density d, int gatesPerLayer) {
        return switch (d) {
            case NORMAL -> layoutBound;
            case SPARSE -> (int) Math.ceil(layoutBound * d.scale);
            case DENSE -> Math.max((int) Math.ceil(layoutBound * d.scale), FALLBACK_RADIUS + 8);
            case PACKED -> packedRadius(gatesPerLayer, HOVER_SPACING) + 8;
        };
    }

    public static int packedRadius(int gatesPerLayer, int spacing) {
        return spacing * (int) Math.ceil(Math.sqrt(Math.max(1, gatesPerLayer))) + 6;
    }

    /** 贴紧档上层整体错开：奇数层挪 (2, 2)，与下一层的门框和平台错开（上层悬空门要求平台下 4 格是空气） */
    public static int[] layerShift(int layer) {
        return layer % 2 == 1 ? new int[]{2, 2} : new int[]{0, 0};
    }

    /** 半径 r 内的水平偏移，由近到远（同距按角度从北起顺时针），含 (0, 0) */
    public static List<int[]> outward(int radius) {
        List<int[]> out = new ArrayList<>();
        for (int dx = -radius; dx <= radius; dx++)
            for (int dz = -radius; dz <= radius; dz++)
                if (dx * dx + dz * dz <= radius * radius) out.add(new int[]{dx, dz});
        out.sort(Comparator.<int[]>comparingInt(p -> p[0] * p[0] + p[1] * p[1]).thenComparingDouble(p -> angle(p[0], p[1])));
        return out;
    }

    /** 从北（−z）起顺时针的角度，[0, 2π) */
    private static double angle(int dx, int dz) {
        double a = Math.atan2(dx, -dz);
        return a < 0 ? a + 2 * Math.PI : a;
    }

    /** 贴紧档的门向：门框在站格朝外的一侧、兵朝中心出来（同方形门）；正中心那一座用北 */
    public static int[] packedFaces(int dx, int dz) {
        int first = GateFacing.inward(dx, dz, 1);
        int[] out = new int[4];
        out[0] = first;
        for (int f = 1, k = 1; f <= 4; f++) if (f != first) out[k++] = f;
        return out;
    }
}
