package io.github.noncontextual.playerecho.brain.skill.ranged;

import io.github.noncontextual.playerecho.brain.control.route.Primitives;
import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.skill.style.AttackUtility;
import io.github.noncontextual.playerecho.brain.skill.style.BlastTrade;
import io.github.noncontextual.playerecho.brain.skill.style.Footing;
import io.github.noncontextual.playerecho.brain.skill.style.Lookahead;

import java.util.List;

/** TIMELINE1226 */
final class CartTiming {
    private CartTiming() {}

    record Aim(Vec3 spot, double flight, int draw) {}

    static Vec3 centre(TntCart.Plan plan) {
        return plan.rail().add(new Vec3(0, plan.shielded() ? 0.45 : 0.35, 0));
    }

    static Aim lightDraw(Snapshot s, Vec3 target, int draw) {
        Aim aim = aim(s, target, draw);
        return aim != null ? aim : aim(s, target, draw + 1);
    }

    static Aim aim(Snapshot s, Vec3 target, int draw) {
        Vec3 eye = s.self.eye, mv = s.bowLaunchMovement;
        Vec3 delta = target.sub(eye).add(new Vec3(0, Ballistics.ARROW_EYE_DROP, 0));
        double[] a = Ballistics.arrowAim(delta.x(), delta.y(), delta.z(), -mv.x(), -mv.y(), -mv.z(), 0, Ballistics.bowSpeed(draw));
        if (a == null) return null;
        return new Aim(eye.add(Ballistics.direction(a[0], a[1]).scale(Math.max(1, delta.length()))), a[2], draw);
    }

    static double opportunity(Snapshot s, Footing.Scene scene, double ticks, double reach) {
        var foe = s.target();
        TrialGround ground = scene.ground();
        ticks = Math.max(scene.at(), ticks + scene.busy());
        var there = Footing.forecast(s.self.pos, foe, ticks, scene);
        var victim = new BlastTrade.Victim(foe.id, there.feet(),
                there.trapped() ? ticks : there.exit() == null ? 0 : scene.at() + there.exit().ticks());
        Vec3 origin = scene.origin(foe);
        int x = (int) Math.floor(origin.x()), y = (int) Math.floor(origin.y()), z = (int) Math.floor(origin.z());
        double best = 0;
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
            if (foe.webFeet && dx == 0 && dz == 0) continue;
            if (Math.abs(dx) + Math.abs(dz) > 1 || ground.occupied(x + dx, y, z + dz)) continue;
            Vec3 rail = new Vec3(x + dx + 0.5, y, z + dz + 0.5);
            if (rail.sub(s.self.eye).length() > reach) continue;
            int draw = TntCart.drawFor(Vec3.horizontalDistance(rail, s.self.pos));
            double power = Blast.minecartPower(Ballistics.bowSpeed(draw), Blast.U_MEAN);
            Vec3 centre = rail.add(new Vec3(0, 0.1, 0));
            best = Math.max(best, BlastTrade.estimate(s, ground, centre, power, s.self.pos, ticks, BlastTrade.NOTICE, victim).net());
        }
        return best;
    }

    private record State(int free, int placed, double arrival, Vec3 stand, int draw) {}

    private interface Action extends Lookahead.Action<State> {}

    private record Place() implements Action {
        public State predict(State p) {
            if (p.placed >= 0) return null;
            int click = p.free + 1;
            return new State(click + 2, click, p.arrival, p.stand, p.draw);
        }
    }

    private record Shoot(int draw, double flight, int gap, int retreat, Vec3 back) implements Action {
        public State predict(State p) {
            if (p.arrival >= 0) return null;
            boolean armed = p.placed >= 0;
            int release = p.free + (armed ? Math.max(draw + 1, Math.max(retreat, gap)) : draw);
            int held = Math.max(draw, release - p.free - 1);
            double travel = flight * Ballistics.bowSpeed(draw) / Ballistics.bowSpeed(held);
            return new State(release + 1, p.placed, release + travel, armed ? back : p.stand, held);
        }
    }

    static Vec3 back(Snapshot s, TntCart.Plan plan, double minimum) {
        Vec3 me = s.self.pos, away = me.sub(plan.rail());
        double distance = away.horizontalLength();
        double step = s.web.trapped || distance == 0 ? 0 : Math.max(0, minimum - distance);
        return step == 0 ? me : me.add(new Vec3(away.x(), 0, away.z()).scale(step / distance));
    }

    static int walk(Snapshot s, Vec3 back) {
        return (int) Math.ceil(Vec3.horizontalDistance(s.self.pos, back) * Primitives.USING_ITEM - 1e-6);
    }

    static TntCart.Stage first(Snapshot s, TntCart.Plan plan, double minimum, int draw, double flight, int gap, double horizon, double notice) {
        Vec3 centre = plan.rail().add(new Vec3(0, 0.1, 0));
        Vec3 me = s.self.pos, back = back(s, plan, minimum);
        int retreat = walk(s, back);
        Action shoot = new Shoot(draw, flight, gap, retreat, back);
        Action place = new Place();
        var best = Lookahead.best(new State(0, -1, -1, me, 0), List.of(shoot, place), p -> {
            if (p.placed < 0 || p.arrival < p.placed) return 0;
            double power = Blast.minecartPower(Ballistics.bowSpeed(p.draw), Blast.U_MEAN);
            var trade = BlastTrade.estimate(s, plan.cover(), centre, power, p.stand, Math.min(horizon, p.arrival), notice, null);
            if (trade.self() >= s.self.hp + s.self.absorption) return 0;
            return trade.net() * Math.exp(-p.arrival / AttackUtility.HORIZON);
        }, 2);
        if (best.first() == null) return null;
        return best.first() == shoot ? TntCart.Stage.PRESHOT : TntCart.Stage.CART;
    }
}
