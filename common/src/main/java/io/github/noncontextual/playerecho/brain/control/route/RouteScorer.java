package io.github.noncontextual.playerecho.brain.control.route;

import java.util.*;

/**
 * 选路打分（movement_fit_o11 §2.7 修订 M3）：U = −T − R − keep + family[族] + 每兵族偏移（出生时抽定，route.&lt;族&gt;）。
 * 嵌套：每族只留解析 U 最高的 kPerFamily 个变体，族值 = 族内最高；先选族、再选变体；只对胜出者跑精确可行性（Verifier），失败换下一个，
 * 可行的按修订后的特征重排（I4），排第一的已验过才选中。
 * 运行时取最大值，不做每次决策的 softmax 抽签。只读候选与权重，不读世界、不改状态；何时重选归 M0。shadow(...) 只记日志。
 */
public final class RouteScorer {
    /** debug 类别 route 开影子模式（默认关）；关时调用点只查这一个布尔 */
    public static final boolean SHADOW = io.github.noncontextual.playerecho.brain.core.DebugCat.ROUTE.on;

    private static final org.slf4j.Logger LOG = io.github.noncontextual.playerecho.brain.core.ModLog.LOG;

    /** 全部手段与组合（Combos 里有估值实现的） */
    public static final List<Means> MEANS = List.of(new Walk(), new Lunge(), new EditPath(), new Dig(), new Pearl(), new WindPearl(), new Elytra(),
            new WindGlide(), new BuildGlide(), new WindJump(), new WaterBucket(), new GateRide());
    private static final EnumMap<MeansKind, Means> BY_KIND = new EnumMap<>(MeansKind.class);

    static {
        for (Means m : MEANS) BY_KIND.put(m.kind(), m);
    }

    private RouteScorer() {}

    /** 这一种手段的实现（放弃条件 shouldCancel 等只报事实的问法用） */
    public static Means means(MeansKind k) {
        return BY_KIND.get(k);
    }

    /** 族偏移：群体值（family 段）+ 这名兵出生时抽定的偏移 */
    public record Offsets(EnumMap<MeansFamily, Double> byFamily) {
        public static Offsets of(Tuning t, Map<MeansFamily, Double> soldier) {
            EnumMap<MeansFamily, Double> m = new EnumMap<>(MeansFamily.class);
            for (MeansFamily f : MeansFamily.values()) m.put(f, t.family().get(f) + soldier.getOrDefault(f, 0.0));
            return new Offsets(m);
        }

        public static Offsets population(Tuning t) {
            return of(t, Map.of());
        }

        public double get(MeansFamily f) {
            return byFamily.getOrDefault(f, 0.0);
        }
    }

    private static double value(Candidate c) {
        return c.status() == Candidate.Status.INFEASIBLE || c.features() == null ? Double.NEGATIVE_INFINITY : c.features().net();
    }

    public static double utility(Candidate c, Offsets o) {
        return value(c) + o.get(c.family());
    }

    /** 全部手段在这张机会表上出候选并做解析估计（状态 NOT_EVALUATED；不可行的为 INFEASIBLE） */
    public static List<Candidate> candidates(Affordances a, RouteContext c) {
        return candidates(a, c, null, null);
    }

    /** PEARLBANK1228：同一种投法的家族偏移相同，先扣掉等待，再按净收益分配核验机会。 */
    public static List<Candidate> candidates(Affordances a, RouteContext c, java.util.function.Predicate<Candidate> live, WaitTerm wait) {
        List<Candidate> out = new ArrayList<>();
        for (Means m : MEANS) {
            if (!m.available(c)) continue;
            int first = out.size();
            for (Candidate cand : m.propose(a, c)) {
                if (live != null && !live.test(cand)) continue;
                out.add(withWait(cand.with(m.estimate(cand, c)), wait));
            }
            // PILLARHEIGHT1228 一轮只给一个柱高做实地核验，先排除前几轮已验过的失败高度。
            int limit = m.kind() == MeansKind.BUILD_GLIDE ? 1 : m.kind().family == MeansFamily.PEARL ? Pearl.BANKS : Integer.MAX_VALUE;
            if (out.size() - first > limit) {
                var options = out.subList(first, out.size());
                options.sort(Comparator.comparingDouble(RouteScorer::value).reversed());
                options.subList(limit, options.size()).clear();
            }
        }
        return out;
    }

    /** 每族留解析 U 最高的 k 个，按族值（族内最高）降序、族内按 U 降序排成一条：选择顺序 */
    public static List<Candidate> ranked(List<Candidate> cs, Offsets o, int k) {
        Map<MeansFamily, List<Candidate>> fam = new EnumMap<>(MeansFamily.class);
        for (Candidate c : cs) if (Double.isFinite(utility(c, o))) fam.computeIfAbsent(c.family(), x -> new ArrayList<>()).add(c);
        List<List<Candidate>> groups = new ArrayList<>();
        for (List<Candidate> g : fam.values()) {
            g.sort((x, y) -> Double.compare(utility(y, o), utility(x, o)));
            groups.add(g.size() > k ? g.subList(0, k) : g);
        }
        groups.sort((x, y) -> Double.compare(utility(y.getFirst(), o), utility(x.getFirst(), o)));
        List<Candidate> out = new ArrayList<>();
        for (List<Candidate> g : groups) out.addAll(g);
        return out;
    }

    /** 结果：选中的（全不可行为 null）、这次精确可行性跑过的候选（含状态与修订后的特征）、各自的拒绝原因（可行为 null；下标同 checked） */
    public record Choice(Candidate chosen, List<Candidate> checked, List<String> reasons) {
    }

    /**
     * §2.7 接口 + I4：按 ranked 的顺序，对排第一的跑精确可行性：不可行标 INFEASIBLE 出局；可行的换成修订后的特征、标 FEASIBLE 放回重排，
     * 排第一的已验过就选中。verifier 为 null 时不跑（排第一的直接选中）
     */
    public static Choice choose(List<Candidate> cs, Offsets o, int k, Verifier verifier) {
        List<Candidate> checked = new ArrayList<>();
        List<String> reasons = new ArrayList<>();
        List<Candidate> pool = new ArrayList<>(cs);
        Set<Candidate> done = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
        while (true) {
            List<Candidate> order = ranked(pool, o, k);
            if (order.isEmpty()) return new Choice(null, checked, reasons);
            Candidate top = order.getFirst();
            if (done.contains(top)) return new Choice(top, checked, reasons);
            Verdict vd = verifier == null ? Verdict.ok(top.features()) : verifier.verify(top);
            Candidate r = vd.ok() ? top.with(vd.revised() == null ? top.features() : vd.revised()) : top;
            r = r.with(vd.ok() && r.status() != Candidate.Status.INFEASIBLE ? Candidate.Status.FEASIBLE : Candidate.Status.INFEASIBLE);
            checked.add(r);
            reasons.add(r.status() == Candidate.Status.FEASIBLE ? null : vd.reason() == null ? "verify:" + top.kind() : vd.reason());
            for (int i = 0; i < pool.size(); i++) if (pool.get(i) == top) pool.set(i, r);
            if (r.status() == Candidate.Status.FEASIBLE) {
                if (verifier == null) return new Choice(r, checked, reasons);
                done.add(r);
            }
        }
    }

    /** M7 等待项（§2.7 修订）：Reservations.expectedWait 计入候选 T。 */
    public interface WaitTerm {
        double wait(Candidate c);
    }

    private static Candidate withWait(Candidate c, WaitTerm w) {
        Features f = c.features();
        double add = w == null || f == null || !f.feasible() ? 0 : w.wait(c);
        return add > 0 ? c.with(f.delayed(add, 0, 0)) : c;
    }

    /** 候选的 T 各加上 wait（不可行 / 没有特征的照原样） */
    public static List<Candidate> withWait(List<Candidate> cs, WaitTerm w) {
        List<Candidate> out = new ArrayList<>(cs.size());
        for (Candidate c : cs) out.add(withWait(c, w));
        return out;
    }

    /** I4：精确可行性的结论；revised = 精确算过的特征（null = 沿用解析估计），reason = 不可行的原因（进 M0 失败记忆） */
    public record Verdict(boolean ok, Features revised, String reason) {
        // ROUTELUNGE1228
        public static final Verdict DEFERRED = no("probe:deferred");

        public static Verdict ok(Features revised) {
            return new Verdict(true, revised, null);
        }

        public static Verdict no(String reason) {
            return new Verdict(false, null, reason);
        }
    }

    /** I4 */
    public interface Verifier {
        Verdict verify(Candidate c);
    }

    /** 用手段自己的 verify 做精确可行性（Means.verify 只答可不可行，特征沿用解析估计） */
    public static Verifier verifier(RouteContext c, Affordances a) {
        return cand -> BY_KIND.get(cand.kind()).verify(cand, c, a) ? Verdict.ok(null) : Verdict.no("verify:" + cand.kind());
    }

    /**
     * 影子模式：记一行 [route-shadow] who=… at=… chosen=&lt;现行&gt; scorer=&lt;选中&gt; cands=… ；每个候选写 kind/family/detail:U(T/R/keep/items)状态，
     * 拟合直接用这些特征（Python 不另算）。不改任何行为。返回打分的选择（测试用）
     */
    public static Choice shadow(String who, String point, MeansKind current, List<Candidate> cs, Offsets o, int k, Verifier verifier) {
        Choice ch = choose(cs, o, k, verifier);
        if (!SHADOW) return ch;
        Map<String, Candidate> status = new HashMap<>();
        for (Candidate c : ch.checked()) status.put(c.kind() + "@" + c.via() + "/" + c.detail(), c);
        StringBuilder b = new StringBuilder();
        for (Candidate c : cs) {
            Candidate s = status.getOrDefault(c.kind() + "@" + c.via() + "/" + c.detail(), c);
            Features f = c.features();
            double u = utility(s, o);
            b.append(' ').append(c.kind()).append('/').append(c.family()).append('/').append(c.detail()).append(':');
            if (f == null || !f.feasible()) b.append("x");
            else b.append(String.format(Locale.ROOT, "%.0f(%.1f/%.1f/%.1f/%d)", Double.isFinite(u) ? u : -1e9, f.T(), f.R(), f.keep(), f.items()));
            b.append(s.status() == Candidate.Status.FEASIBLE ? "+" : s.status() == Candidate.Status.INFEASIBLE ? "!" : "");
        }
        LOG.info("[route-shadow] who={} at={} chosen={} scorer={} cands={}", who, point, current,
                ch.chosen() == null ? "-" : ch.chosen().kind(), b.toString().trim());
        return ch;
    }

    /** W5-0b 粗路线比价（W5.md r4「单位与存储」、「W5 L1 落地」）：两边都是 tick，兵的挖 / 绕偏好已在 digCost 里乘过；true = 挖 */
    public static boolean detourOrDig(double walkCost, double digCost) {
        return digCost < walkCost;
    }
}
