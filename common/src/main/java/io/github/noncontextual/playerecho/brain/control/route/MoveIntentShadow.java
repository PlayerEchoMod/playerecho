package io.github.noncontextual.playerecho.brain.control.route;

import io.github.noncontextual.playerecho.brain.core.Vec3;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * M0 影子接线（debug 类别 m0；默认关时调用点只查 {@link #ON}）：现行决策点（经宿主 ShadowHost 换算成 UUID / tick / 位置）把「谁发起了一次移动决策」和「选定时的预测 T」
 * 记进每兵的 {@link MoveIntent}，不改任何行为。只在服务器主线程用；每兵每 tick 只有常数次 map 查找，不扫方块 / 实体。
 */
public final class MoveIntentShadow {
    public static void clear() { ALL.clear(); BEAT.clear(); RUN.clear(); }

    private static final org.slf4j.Logger LOG = io.github.noncontextual.playerecho.brain.core.ModLog.LOG;
    public static final boolean ON = io.github.noncontextual.playerecho.brain.core.DebugCat.M0.on;

    private static final Map<UUID, MoveIntent> ALL = new HashMap<>();
    private static final Map<UUID, Long> BEAT = new HashMap<>();
    /** 同一（发起者，说明）连着几 tick 都报：只记第一 tick（窗口位集照记） */
    private static final Map<UUID, Map<String, Long>> RUN = new HashMap<>();

    private MoveIntentShadow() {}

    public static MoveIntent of(UUID id) {
        return ALL.computeIfAbsent(id, MoveIntent::new);
    }

    /** 兵下线 / 测试结束 */
    public static void clear(UUID id) {
        ALL.remove(id);
        BEAT.remove(id);
        RUN.remove(id);
    }

    /** 现行某一处发起了一次移动决策（连续几 tick 同一处同一说明只算开头那一次进环形记录）；t = 服务器 tick（宿主 ShadowHost 换算） */
    public static void initiated(UUID id, long t, MoveIntent.Initiator by, MoveIntent.Act act, String detail) {
        Map<String, Long> run = RUN.computeIfAbsent(id, k -> new HashMap<>());
        String key = by.name() + '|' + detail;
        Long last = run.put(key, t);
        MoveIntent mi = of(id);
        if (last != null && t - last <= 1) mi.initiated(by, act, null, t, false);
        else mi.initiated(by, act, detail, t, true);
    }

    /** 现行代码选定了一个手段（预测 T 来自 Primitives / Moves 的同口径估计）；pos = 兵此刻的脚 */
    public static void chose(UUID id, long t, Vec3 pos, MeansFamily fam, MoveIntent.Initiator by, double predT, Vec3 via, double radius, boolean partial, String what) {
        of(id).chose(fam, by, predT, via, radius, partial, what, t, pos);
    }

    /** 每兵每 tick（Navigator.moveTo 与 liftView 都调，同一 tick 只算一次）：到达 / 超时 */
    public static void heartbeat(UUID id, long t, double x, double y, double z) {
        Long last = BEAT.put(id, t);
        if (last != null && last == t) return;
        MoveIntent mi = ALL.get(id);
        if (mi != null) mi.heartbeat(t, new Vec3(x, y, z));
    }

    /** W3-11 赶路决策行（debug 类别 route；AG1128 R3 L-T14 从 M3 RouteShadow 搬来：订阅 M0 自己的决策事件，M3 不再反引 M0） */
    public static final MoveIntent.DecisionListener DECISION_LINES = (source, who, tick, cands, chosen, lift) -> LOG.info(decisionLine(source, who, tick, cands, chosen, lift));

    static {
        if (RouteScorer.SHADOW) MoveIntent.subscribe(DECISION_LINES);
    }

    /** W3-11 */
    public static String decisionLine(MoveIntent.Source source, Object who, long tick, List<MoveIntent.Scored> cands, Candidate chosen, MoveIntent.Lift lift) {
        StringBuilder b = new StringBuilder();
        for (MoveIntent.Scored sc : cands) {
            Candidate c = sc.c();
            Features f = c.features();
            b.append(' ').append(c.kind()).append('/').append(c.family()).append('/').append(c.detail()).append(':');
            if (f == null || !f.feasible()) b.append("x");
            else b.append(String.format(java.util.Locale.ROOT, "%.0f(%.1f/%.1f/%.1f/%d)", Double.isFinite(sc.u()) ? sc.u() : -1e9, f.T(), f.R(), f.keep(), f.items()));
            b.append(c.status() == Candidate.Status.FEASIBLE ? "+" : c.status() == Candidate.Status.INFEASIBLE ? "!" : "");
        }
        String k = chosen == null ? "-" : chosen.kind().name();
        return "[route-shadow] who=" + who + " at=" + source.name().toLowerCase(java.util.Locale.ROOT) + " t=" + tick + " lift=" + (lift.active() ? lift.phase() : "-")
                + " chosen=" + k + " scorer=" + k + " cands=" + b.toString().trim();
    }
}
