package io.github.noncontextual.playerecho.brain.skill.style;

import io.github.noncontextual.playerecho.brain.core.NeedLayer;
import io.github.noncontextual.playerecho.brain.core.Snapshot;

import java.util.List;

/** 打谁（docs/design/threat_1201.md FOE1228）：宿主给看得见的、打过我的，这里按接下来一窗打谁净赚更多挑 */
public final class FoeChoice {
    private FoeChoice() {}

    /** dist = 挑人时把他当成在多远 */
    public record Foe(Snapshot.EnemyView view, double dist, int ahead) {
        public Foe(Snapshot.EnemyView view, double dist) { this(view, dist, -1); }
    }

    /** 返回下标。第一个是正在打的或最近的，别人比它多出近似平手带才换；null = 不知道他在哪，值 0 */
    public static int pick(Snapshot s, List<Foe> foes) {
        Foe first = foes.getFirst();
        double base = value(s, first), band = NeedLayer.Table.get().tieBand();
        double best = base + band;
        int pick = 0, split = 0;
        for (int i = 1; i < foes.size(); i++) {
            double v = value(s, foes.get(i));
            if (v > best) {
                best = v;
                pick = i;
            } else if (pick == 0 && first != null && first.ahead > 0 && v >= base - band) {
                // 只在原本会选第一个的近似平手局面分火 负数表示不参与分火
                Foe other = foes.get(i);
                if (other != null && other.ahead >= 0 && other.ahead < foes.get(split).ahead) split = i;
            }
        }
        return pick == 0 ? split : pick;
    }

    private static double value(Snapshot s, Foe f) {
        if (f == null) return 0;
        if (s.foes != null && f.view != s.target()) s.foes.recall(f.view);
        return NeedValue.engage(s, f.view, f.dist);
    }
}
