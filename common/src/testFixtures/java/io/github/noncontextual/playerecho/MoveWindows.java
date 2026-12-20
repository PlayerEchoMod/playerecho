package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.brain.control.route.MoveIntent;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** 移动发起者的窗口统计：窗口总数、≥2 个发起者的窗口数、去掉 KEEP 后 ≥2 的窗口数、发起者对的计数 */
public final class MoveWindows {
    public int windows, multi, multiNoKeep, active;
    public final Map<String, Integer> pairs = new TreeMap<>(), pairsNoKeep = new TreeMap<>();

    public void add(List<int[]> ws) {
        for (int[] w : ws) {
            windows++;
            if (w[0] != 0) active++;
            if (pairs(w[0], pairs)) multi++;
            if (pairs(w[1], pairsNoKeep)) multiNoKeep++;
        }
    }

    private static boolean pairs(int m, Map<String, Integer> into) {
        MoveIntent.Initiator[] all = MoveIntent.Initiator.values();
        for (int i = 0; i < all.length; i++)
            for (int j = i + 1; j < all.length; j++)
                if ((m >> i & 1) != 0 && (m >> j & 1) != 0) into.merge(all[i] + "+" + all[j], 1, Integer::sum);
        return Integer.bitCount(m) >= 2;
    }
}
