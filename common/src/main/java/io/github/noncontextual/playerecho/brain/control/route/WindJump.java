package io.github.noncontextual.playerecho.brain.control.route;

import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.ItemValue;
import io.github.noncontextual.playerecho.brain.core.Vec3;

import java.util.ArrayList;
import java.util.List;

/** WINDROUTE1228 */
public final class WindJump implements Means {
    public MeansKind kind() { return MeansKind.WIND_JUMP; }

    public boolean available(RouteContext c) {
        return c.stock.n(Stock.Item.WIND) > 0 && c.onGround;
    }

    public List<Candidate> propose(Affordances a, RouteContext c) {
        if (!available(c)) return List.of();
        List<Candidate> out = new ArrayList<>();
        // WINDLEDGE1228 / WINDSTEP1228
        int foot = c.dy() > 0 ? deckFoot(a, c) : -1;
        Primitives.WindArc deckArc = null;
        if (c.dy() > 0) {
            double layer = Math.floor(c.goal.y() + 0.01), stand = Double.NaN;
            Primitives.WindArc arc = null;
            for (int i = a.profile.size() - 1; i >= 0; i--) {
                Vec3 at = a.freeLanding(i, layer, c);
                if (at == null) continue;
                if (at.y() != stand) {
                    stand = at.y();
                    arc = Primitives.windArc(stand - c.from.y(), c.tiers.wind());
                }
                boolean flat = foot >= 0 && i > foot;
                if (flat) deckArc = arc;
                if (arc != null) offer(out, c, at, -1, 0, arc.to(c.from, at), flat);
            }
        }
        int i = 0;
        for (var ledge : a.ledges) {
            if (ledge.top().y() <= c.from.y()) continue;
            Vec3 base = ledge.base();
            while (i + 1 < a.cells.size() && (!a.cells.get(i).equals(base) || !a.cells.get(i + 1).equals(ledge.top()))) i++;
            boolean ready = i + 1 < a.cells.size() && dry(a.profile.get(i)) && !c.occupied(base, base.y());
            if (i == foot) {
                if (!ready || deckArc == null) continue;
                double walk = Primitives.walk(c.from, base, c);
                for (int j = a.profile.size() - 1; j > i; j--) {
                    Vec3 at = a.cells.get(j);
                    if (Double.isFinite(deckArc.to(c.from, at))) continue;
                    double air = deckArc.to(base, at);
                    if (Double.isFinite(air) && !c.occupied(at, at.y())) offer(out, c, at, i, walk, air, true);
                }
                continue;
            }
            Vec3 at = a.freeLanding(ledge.top(), c);
            if (at == null) continue;
            if (!offer(out, c, at, -1, 0, Primitives.windJumpTicks(c.from, at, c.tiers.wind()), false) && ready)
                offer(out, c, at, i, Primitives.walk(c.from, base, c), Primitives.windJumpTicks(base, at, c.tiers.wind()), false);
        }
        return out;
    }

    private static boolean dry(Affordances.Column col) {
        return col.standable() && !col.water() && !col.web();
    }

    private static boolean sameColumn(Vec3 a, Vec3 b) {
        return Math.floor(a.x()) == Math.floor(b.x()) && Math.floor(a.z()) == Math.floor(b.z());
    }

    // WINDSTEP1228 共享表可能从别的兵起步，或在目标前截断。
    private static int deckFoot(Affordances a, RouteContext c) {
        int last = a.profile.size() - 1;
        if (last < 1 || a.ledges.isEmpty() || !sameColumn(a.cells.get(last), c.goal)) return -1;
        double layer = Math.floor(c.goal.y() + 0.01);
        int i = last;
        while (i >= 0 && dry(a.profile.get(i)) && a.cells.get(i).y() == layer) i--;
        if (i < 0 || i == last) return -1;
        for (int j = i; j >= 0 && dry(a.profile.get(j)) && a.cells.get(j).y() == c.from.y(); j--)
            if (sameColumn(a.cells.get(j), c.from)) return i;
        return -1;
    }

    private static boolean offer(List<Candidate> out, RouteContext c, Vec3 at, int foot, double walk, double air, boolean flat) {
        if (!Double.isFinite(air)) return false;
        double tail = flat ? Primitives.walk(at, c.goal, c) : Primitives.rest(at, c.goal, c);
        double ticks = air + (walk + tail);
        var next = Candidate.of(MeansKind.WIND_JUMP, at, foot < 0 ? "goal" : "ledge@" + foot, ticks);
        for (int i = 0; i < out.size(); i++) {
            var other = out.get(i);
            if (other.via().equals(at)) {
                if (ticks < other.span()) out.set(i, next);
                return true;
            }
        }
        out.add(next);
        return true;
    }

    public static Vec3 approach(Affordances a, Candidate jump) {
        if (!jump.detail().startsWith("ledge@")) return null;
        int i = Integer.parseInt(jump.detail(), "ledge@".length(), jump.detail().length(), 10);
        return i >= 0 && i < a.cells.size() ? a.cells.get(i) : null;
    }

    public Features estimate(Candidate cand, RouteContext c) {
        if (!available(c)) return Features.NONE;
        Tuning t = Tuning.get();
        double keep = RouteParams.keepWeight(c.situation) * ItemValue.consumeCost(ItemIds.WIND, c.stock.n(Stock.Item.WIND)) * t.m("hpTicks");
        return new Features(cand.span(), t.risk(kind(), c.tiers.wind(), 1), keep, 1);
    }
}
