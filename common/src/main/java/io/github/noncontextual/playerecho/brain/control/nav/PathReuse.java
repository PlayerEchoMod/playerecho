package io.github.noncontextual.playerecho.brain.control.nav;

import java.util.ArrayList;
import java.util.List;

/**
 * 被挤离路头时接回原来那条带改地形的完整路（N3，docs/design/nav_backoff.md §3）：跟首领上高处时百名兵挤在柱脚，刚到手的垫柱路常在走到柱子列之前
 * 被推开 2–4 格（偏离），原来丢掉整条路、从头再搜（每次几百到上千节点，答案和上一次一样）。改为：从兵脚下到原路第一个改地形步骤的前一格（柱子列 / 桥头）
 * 跑一次只走路的小搜索，拼上原路其余部分。纯数据，Navigator 调用
 */
public final class PathReuse {
    private PathReuse() {}

    /** 第一个改地形步骤的前一格（站在那里开始垫 / 搭 / 挖）的下标；路上没有改地形的步骤返回 −1 */
    public static int entry(Path path) {
        for (int k = 1; k < path.size(); k++) {
            long[] e = path.get(k).edits();
            if (e != null && e.length > 0) return k - 1;
        }
        return -1;
    }

    /**
     * C4（combat_nav.md §6）：原路从 from 起往前 span 步里，离兵 (px, pz) 水平最近、在 maxR 以内、本身不改地形、能接的一格的下标（同距离取靠后的一步）；
     * 能接 = 高差 ≤ 1，或是兵浮在上方的水路步骤（比兵的起点格低至多 CombatNav.SWIM_COLUMN_MAX 格）。没有返回 −1
     */
    public static int nearestAhead(Path path, int from, int span, double px, double pz, int sy, double maxR) {
        int best = -1;
        double bestD = maxR;
        for (int k = Math.max(0, from); k <= Math.min(path.size() - 1, from + span); k++) {
            Path.Step s = path.get(k);
            if (s.edits() != null && s.edits().length > 0) continue;
            int dy = s.y() - sy;
            if (Math.abs(dy) > 1 && !(s.kind() == Moves.Kind.SWIM && dy < 0 && -dy <= CombatNav.SWIM_COLUMN_MAX)) continue;
            double d = PathFollow.horizontal(px, pz, s);
            if (d <= bestD) {
                bestD = d;
                best = k;
            }
        }
        return best;
    }

    /** head（兵脚下 → 原路第 entry 格，最后一格就是那一格）接上原路 entry 之后的部分；完整与否照原路 */
    public static Path splice(Path head, Path old, int entry) {
        Path.Step a = head.last(), b = old.get(entry);
        if (a.x() != b.x() || a.y() != b.y() || a.z() != b.z()) throw new IllegalArgumentException("head does not end at the entry step");
        List<Path.Step> steps = new ArrayList<>(head.size() + old.size() - entry - 1);
        steps.addAll(head.steps());
        steps.addAll(old.steps().subList(entry + 1, old.size()));
        return new Path(List.copyOf(steps), old.complete());
    }
}
