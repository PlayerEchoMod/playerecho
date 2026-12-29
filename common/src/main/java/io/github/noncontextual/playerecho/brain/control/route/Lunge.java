package io.github.noncontextual.playerecho.brain.control.route;

import io.github.noncontextual.playerecho.brain.core.Snapshot.LiftView.Dash;

import java.util.ArrayList;
import java.util.List;

/** ROUTELUNGE1228 */
public final class Lunge implements Means {
    public MeansKind kind() { return MeansKind.LUNGE; }

    public boolean available(RouteContext c) { return c.stride != null || c.leap != null; }

    public List<Candidate> propose(Affordances a, RouteContext c) {
        var options = new ArrayList<Candidate>(2);
        if (c.stride != null) options.add(candidate(c.stride, c.quickStride, c));
        if (c.leap != null) options.add(candidate(c.leap, c.quickLeap, c));
        return options;
    }

    private Candidate candidate(Dash d, RouteContext.QuickDash fast, RouteContext c) {
        // 相同动作只把收益更高的拿矛时机交给净空检查。
        String detail = d.jump() ? "jump" : "stride";
        if (fast != null && price(fast.step(), fast, c).net() > price(d, null, c).net()) {
            d = fast.step();
            detail = d.jump() ? "jump-swap" : "stride-swap";
        }
        return Candidate.of(kind(), d.end(), detail, d.end().sub(d.start()).horizontalLength());
    }

    private static RouteContext.QuickDash quick(Candidate cand, RouteContext c) {
        return switch (cand.detail()) {
            case "jump-swap" -> c.quickLeap;
            case "stride-swap" -> c.quickStride;
            default -> null;
        };
    }

    public static Dash step(Candidate cand, RouteContext c) {
        if ("jump".equals(cand.detail())) return c.leap;
        if ("stride".equals(cand.detail())) return c.stride;
        var fast = quick(cand, c);
        return fast == null ? null : fast.step();
    }

    public Features estimate(Candidate cand, RouteContext c) {
        return price(step(cand, c), quick(cand, c), c);
    }

    private static Features price(Dash d, RouteContext.QuickDash fast, RouteContext c) {
        if (d == null) return Features.NONE;
        double move = d.ticks() + Primitives.walkRest(d.end(), c.goal, c);
        double cost = d.cost() * Tuning.get().m("hpTicks");
        if (fast == null) return new Features(d.setup() + move, 0, cost, 0);
        double missed = fast.missTicks() + Primitives.walkRest(fast.missed(), c.goal, c);
        return new Features(d.setup() + move, fast.early() * Math.max(0, missed - move), (1 - fast.early()) * cost, 0);
    }
}
