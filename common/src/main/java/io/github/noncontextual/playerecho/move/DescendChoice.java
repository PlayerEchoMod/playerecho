package io.github.noncontextual.playerecho.move;

import io.github.noncontextual.playerecho.brain.control.route.MeansFamily;
import io.github.noncontextual.playerecho.brain.control.route.RouteContext;
import io.github.noncontextual.playerecho.brain.control.route.RouteScorer;
import io.github.noncontextual.playerecho.brain.control.route.Tuning;
import io.github.noncontextual.playerecho.brain.control.route.Descents;
import io.github.noncontextual.playerecho.brain.core.DescendView;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.skill.mobility.Descend;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Set;

/**
 * 赶路下高处选哪种做法（o11_decision_registry #44）：Descend 给出此刻做得了的做法，这里按赶路的同一个效用选（Descents 出候选、RouteScorer.choose 取最大，
 * routeScore.json 的族偏移 + 这名兵出生时抽定的 route.&lt;族&gt; 偏移）。取代「按 descend.order 取第一个、同档按顺序」。失足 / 虚空自救不经这里
 */
public final class DescendChoice implements Descend.Chooser {
    @Override
    public Descend.Method choose(Set<Descend.Method> usable, Snapshot s, HabitView habit, double pearlDamage) {
        EnumSet<Descents.Way> ways = EnumSet.noneOf(Descents.Way.class);
        for (Descend.Method m : usable) ways.add(Descents.Way.valueOf(m.name()));
        if (ways.isEmpty()) return null;
        ways.add(Descents.Way.WALK); // replay_fix_1121 A2
        DescendView d = s.descend;
        RouteContext c = new RouteContext();
        c.from = s.self.pos;
        c.goal = d.goal;
        c.hp = s.self.hp + s.self.absorption;
        c.maxHp = s.self.maxHp;
        c.pearlDamage = pearlDamage;
        // 珍珠留作脱身按身上珍珠数的边际价值算（design/pearl_cost_1210.md）
        c.stock = io.github.noncontextual.playerecho.brain.control.route.Stock.of(s, 0, false);
        c.tiers = new RouteContext.Tiers(habit.required("tier.place"), habit.num("tier.base", 0), habit.required("tier.pearlThrow"),
                habit.num("tier.glide", 0), habit.required("tier.firework"), RouteInputs.windThrowTier(habit));
        Vec3 exit = d.hasExit ? d.exit : null;
        double landY = d.hasExit && Double.isFinite(d.exitLandY) ? d.exitLandY : d.goal.y();
        Descents.Geometry g = new Descents.Geometry(s.self.pos, exit, (exit == null ? s.self.pos.y() : exit.y()) - landY, d.goal, d.hasPearl ? d.pearlAt : null, Double.NaN);
        EnumMap<MeansFamily, Double> mine = new EnumMap<>(MeansFamily.class);
        for (MeansFamily f : MeansFamily.values()) mine.put(f, habit.num("route." + f.name(), 0));
        Tuning t = Tuning.get();
        // replay_fix_1121 A3
        java.util.List<io.github.noncontextual.playerecho.brain.control.route.Candidate> cs = new java.util.ArrayList<>();
        cs.addAll(Descents.candidates(c, g, ways));
        RouteScorer.Choice ch = intent.choose(cs, RouteScorer.Offsets.of(t, mine), t.kPerFamily(), null, s.tick, lift);
        chosen = ch.chosen() == null || Descents.way(ch.chosen()) == Descents.Way.WALK ? null : ch.chosen();
        return chosen == null ? null : Descend.Method.valueOf(Descents.way(chosen).name());
    }

    // replay_fix_1121 A3
    private final io.github.noncontextual.playerecho.brain.control.route.MoveIntent intent = new io.github.noncontextual.playerecho.brain.control.route.MoveIntent(this,
            io.github.noncontextual.playerecho.brain.control.route.MoveIntent.Source.DESCEND);
    /** I3：宿主每 tick 给的执行层快照 */
    public io.github.noncontextual.playerecho.brain.control.route.MoveIntent.Lift lift = io.github.noncontextual.playerecho.brain.control.route.MoveIntent.Lift.NONE;
    private io.github.noncontextual.playerecho.brain.control.route.Candidate chosen;

    @Override
    public void ended(Descend.Method m, boolean down, Snapshot s) {
        if (chosen != null && !down && Descents.way(chosen).name().equals(m.name())) intent.reject(chosen, "descend:noDrop", s.tick);
        chosen = null;
    }
}
