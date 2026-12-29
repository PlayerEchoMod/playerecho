package io.github.noncontextual.playerecho.brain.skill.style;

import io.github.noncontextual.playerecho.brain.core.NeedLayer;
import io.github.noncontextual.playerecho.brain.core.Snapshot;

import java.util.List;

/** 打谁（docs/design/threat_1201.md FOE1228）：宿主给看得见的、打过我的，这里按接下来一窗打谁净赚更多挑 */
public final class FoeChoice {
    private FoeChoice() {}

    /** dist = 挑人时把他当成在多远 */
    public record Foe(Snapshot.EnemyView view, double dist) {}

    /** 返回下标。第一个是正在打的或最近的，别人比它多出近似平手带才换；null = 不知道他在哪，值 0 */
    public static int pick(Snapshot s, List<Foe> foes) {
        double best = value(s, foes.getFirst()) + NeedLayer.Table.get().tieBand();
        int pick = 0;
        for (int i = 1; i < foes.size(); i++) {
            double v = value(s, foes.get(i));
            if (v <= best) continue;
            best = v;
            pick = i;
        }
        return pick;
    }

    private static double value(Snapshot s, Foe f) {
        if (f == null) return 0;
        if (s.foes != null && f.view != s.target()) s.foes.recall(f.view);
        return NeedValue.engage(s, f.view, f.dist);
    }
}
