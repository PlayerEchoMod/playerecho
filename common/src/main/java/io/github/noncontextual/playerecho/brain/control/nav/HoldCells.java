package io.github.noncontextual.playerecho.brain.control.nav;

import io.github.noncontextual.playerecho.brain.core.Vec3;

import java.util.ArrayList;
import java.util.List;

/**
 * 驻扎的每兵站格（leader_commands §4 驻扎，作者 10-31「多人队伍驻扎的话会拥挤」）：从目的地那一格起按 4 邻、高差 ≤ 1 漫水找连着的可站格，
 * 只收过落点检查的（不在会摔的边上、周围没有危险格），按离目的地的水平距离排；再按最小间距逐格挑，一兵一格。
 * 原来 ENCIRCLE / SKIRMISH / FREE 的目的地阵位是半径 0 的 followPoint，整队的点都落在目的地同一点上，站定后挤成一团
 */
public final class HoldCells {
    private HoldCells() {}

    /** 漫水的水平半径与格数上限（16 人 × 1.8 格间距约需半径 4–5；留余量给台子、墙边） */
    public static final int RADIUS = 10, MAX_CELLS = 600;
    /**
     * 最小间距（AI 助手代定）：2.2 格（整格上 = 隔一格再错一格）。协调者提案 ~1.8，格心在整格上时 1.8 与 2.0 挑出的是同一组格；
     * 站定后闲逛落点离站格 0.5–0.8 格，16 人平地实测 1.8 时最近队友距离中位 1.43，取 2.2 留出闲逛余量。格不够时的放宽顺序见 pick
     */
    public static final double SPACING = 2.2;

    public interface Safe {
        boolean test(int x, int feet, int z);
    }

    /** 目的地 (x, y, z) 周围连着的可站且安全的格（格中心、脚高），按离目的地水平距离排；目的地那列往上 1、往下 maxFall 内没有可站格返回空 */
    public static List<Vec3> flood(BlockGrid g, double x, double y, double z, int maxFall, Safe safe) {
        int feet = StandCells.feet(g, x, y, z, maxFall);
        List<Vec3> out = new ArrayList<>();
        if (feet == Integer.MIN_VALUE) return out;
        // 同跟随站格一套漫水（StandCells.flood）；这里只收过落点检查的
        long seed = Moves.pack((int) Math.floor(x), feet, (int) Math.floor(z));
        for (StandCells.Cand c : StandCells.flood(g, new long[]{seed}, new double[]{0}, RADIUS, -1, x, z, MAX_CELLS, safe::test))
            if (c.safe()) out.add(new Vec3(c.x() + 0.5, c.y(), c.z() + 0.5));
        return out;
    }

    /**
     * 从排好的格里挑 n 个，两两水平间距尽量大。先只用与目的地同一层（脚高 = cells 第一格）的格，间距依次试 spacing、2.0，每一档从头挑，
     * 够 n 个就用这一档（7 × 7 台面上 8 人：2.2 只挑得出 5 个，2.0 挑得出 9 个）。同层不够时保留同层 2.0 那一组，先从别的层（台子周围的地面）
     * 按 spacing、2.0 补——宁可多几名站到台下，也不在台面上挤到斜邻；还不够再放到斜邻 1.41（先同层）、1.0，最后按最近的格重复用。cells 为空返回空
     */
    public static List<Vec3> pick(List<Vec3> cells, int n, double spacing) {
        List<Vec3> got = new ArrayList<>();
        if (cells.isEmpty() || n <= 0) return got;
        double level = cells.get(0).y();
        List<Vec3> same = new ArrayList<>();
        for (Vec3 c : cells) if (Math.abs(c.y() - level) < 1e-6) same.add(c);
        for (double s : new double[]{spacing, 2.0}) {
            got = greedy(same, s, n, new ArrayList<>());
            if (got.size() >= n) return got;
        }
        for (double s : new double[]{spacing, 2.0}) {
            got = greedy(cells, s, n, got);
            if (got.size() >= n) return got;
        }
        got = greedy(same, DIAGONAL, n, got);
        for (double s : new double[]{DIAGONAL, 1.0}) {
            if (got.size() >= n) return got;
            got = greedy(cells, s, n, got);
        }
        for (int i = 0; got.size() < n; i++) got.add(cells.get(i % cells.size()));
        return got;
    }

    /** 在 got 已有的基础上按顺序补格，与已有的每一格水平间距 ≥ s，补到 n 个为止 */
    private static List<Vec3> greedy(List<Vec3> cells, double s, int n, List<Vec3> got) {
        for (Vec3 c : cells) {
            if (got.size() >= n) break;
            if (got.contains(c)) continue;
            boolean ok = true;
            for (Vec3 o : got) if ((o.x() - c.x()) * (o.x() - c.x()) + (o.z() - c.z()) * (o.z() - c.z()) < s * s - 1e-9) { ok = false; break; }
            if (ok) got.add(c);
        }
        return got;
    }

    /** 斜邻格的间距（√2 取 1.42 以下，斜邻格算够开） */
    static final double DIAGONAL = 1.41;
}
