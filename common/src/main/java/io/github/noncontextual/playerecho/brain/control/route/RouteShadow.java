package io.github.noncontextual.playerecho.brain.control.route;


import java.util.ArrayList;
import java.util.List;

/**
 * 影子模式的接线（debug 类别 route；默认关时调用点只查 RouteScorer.SHADOW）：在现有决策点把现行选择和打分的选择记一行，
 * 不改任何行为、不碰锤兵 FollowLift 序列（§2.8，只读）。何时重选不归这里（M0）。不读 Minecraft：兵的名字 / 位置 / 世界由宿主 ShadowHost 换算后传进来。
 */
public final class RouteShadow {
    private static final org.slf4j.Logger LOG = io.github.noncontextual.playerecho.brain.core.ModLog.LOG;

    private RouteShadow() {}

    /**
     * Navigator 挖 / 搭与走路的比价（resolve 的 dig compare / up compare）：两条已搜出的路比 U。c 由宿主 ShadowHost 填好（含 edit）；
     * digT = 只挖不放时的走路部分 + 挖块原语用时（宿主按 Primitives 算）
     */
    public static void navCompare(String who, String point, boolean editChosen, RouteContext c, double digT) {
        Tuning t = Tuning.get();
        RouteScorer.shadow(who, point, editChosen ? (digOnly(c.edit) ? MeansKind.DIG : MeansKind.EDIT_PATH) : MeansKind.WALK, navCandidates(c, digT), RouteScorer.Offsets.population(t), t.kPerFamily(), null);
    }

    private static boolean digOnly(RouteContext.EditPlan ep) {
        return ep.bridged() + ep.pillared() == 0 && ep.mined() > 0;
    }

    public static List<Candidate> navCandidates(RouteContext c, double digT) {
        List<Candidate> cs = new ArrayList<>();
        Walk w = new Walk();
        Candidate wc = Candidate.of(MeansKind.WALK, c.goal, "path", 0);
        if (w.available(c)) cs.add(wc.with(w.estimate(wc, c)));
        if (digOnly(c.edit)) {
            // 只挖不放：走路部分 + 挖块原语
            cs.add(Candidate.of(MeansKind.DIG, c.goal, "path", c.edit.mined()).with(new Features(digT, 0, 0, 0)));
        } else {
            Candidate e = Candidate.of(MeansKind.EDIT_PATH, c.goal, "path", 0);
            EditPath m = new EditPath();
            cs.add(e.with(m.available(c) ? m.estimate(e, c) : Features.NONE));
        }
        return cs;
    }
}
