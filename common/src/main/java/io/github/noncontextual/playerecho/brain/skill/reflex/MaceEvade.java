package io.github.noncontextual.playerecho.brain.skill.reflex;

import io.github.noncontextual.playerecho.brain.core.ShieldFront;
import io.github.noncontextual.playerecho.brain.core.Angles;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.GroundSpot;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.Move;
import io.github.noncontextual.playerecho.brain.core.Steer;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.MotionPath;
import io.github.noncontextual.playerecho.brain.core.MoveGuard;
import io.github.noncontextual.playerecho.brain.core.DiveForecast;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.MaceView;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;

import io.github.noncontextual.playerecho.brain.control.route.Primitives;
import io.github.noncontextual.playerecho.brain.skill.style.NeedValue;
import io.github.noncontextual.playerecho.brain.skill.MaceCounter;
import io.github.noncontextual.playerecho.brain.skill.escape.PearlPlan;

import java.util.List;
import java.util.function.IntUnaryOperator;

/**
 * 头顶有人砸下来时自己能怎么动（COUNTER1218，docs/design/tier0_reach_1218.md §八）：疾跑、跳起来长矛突进、扔珍珠、拉升、不改走法。
 * 每种都推出自己每 tick 在哪，再让对手一路朝我拐着落，离他的触及还差多少换成挨砸的概率；选哪种由 MaceDefence 按血量比
 */
final class MaceEvade {
    enum Way { RUN, LUNGE, PEARL }

    /** 去哪边、珍珠落多远、再等几 tick 动手最好、那样还会挨砸的概率 */
    record Plan(Way way, double dx, double dz, double far, int slack, int busy, double risk) {}

    private static final int N = DiveForecast.HORIZON;
    private final MotionPath motion, still;
    private final Snapshot s;
    private final MaceDefence.Eval e;
    private final Vec3[] dirs;

    MaceEvade(Snapshot s, MaceDefence.Eval e, double dx, double dz) {
        this.s = s;
        this.e = e;
        motion = new MotionPath(s, e.f().horizon());
        still = new MotionPath(s, e.f().horizon()).finish();
        double ax = s.self.pos.x() - e.f().first().x(), az = s.self.pos.z() - e.f().first().z(), al = Math.hypot(ax, az);
        if (al < DiveForecast.HALF) { ax = -dz; az = dx; }
        else { ax /= al; az /= al; }
        // 前四个跑着躲也试：左右、远离落点、从他底下穿过去
        dirs = new Vec3[]{new Vec3(dx, 0, dz), new Vec3(-dx, 0, -dz), new Vec3(ax, 0, az), new Vec3(-ax, 0, -az),
                new Vec3(-az, 0, ax), new Vec3(az, 0, -ax)};
    }

    // LATEGUARD1228
    DiveForecast.Strike strike(ShieldFront.Cover guard) {
        return e.f().strike(still, still, guard);
    }

    static double blocked(DiveForecast.Forecast forecast, MotionPath still, ShieldFront.Cover guard, double broken) {
        double uncovered = forecast.strike(still, still, guard).chance();
        return uncovered + (1 - uncovered) * broken;
    }

    /** 这样上天还会被他砸中的可能，和折成的血 */
    record Struck(double risk, double loss) {}

    Struck struck(MaceCounter.Rise rise, int eta, double hit, double exposed) {
        double risk = e.f().risk(rise.first().apply(motion.reset(), 0).finish(), still);
        if (rise.other() != null) risk = (risk + e.f().risk(rise.other().apply(motion.reset(), 0).finish(), still)) / 2;
        return new Struck(risk, risk * (eta >= rise.equipAt() ? exposed : hit));
    }

    static boolean stocked(Way w, Snapshot s) {
        MaceView m = s.mace;
        return switch (w) {
            case RUN -> s.self.onGround;
            case LUNGE -> m.spear >= 0 && m.lunge > 0 && m.fed && m.attackCharge >= 1 && !s.self.usingItem && !s.self.inWater && !s.self.gliding && !s.self.vehicle;
            case PEARL -> m.pearl >= 0 && !s.self.itemCooldowns.containsKey(ItemIds.PEARL) && !s.self.usingItem
                    && !s.self.vehicle && s.self.onGround && s.handsFree() && !s.mainHeld() && PearlPlan.survivable(s);
        };
    }

    Plan best(Way w, IntUnaryOperator turnTicks) {
        if (!e.f().threat() || !stocked(w, s)) return null;
        int horizon = e.f().horizon();
        Plan best = null;
        int flights = w == Way.PEARL ? Math.min(horizon, e.eta()) - 1 : 1;
        for (int i = 0; i < (w == Way.PEARL ? dirs.length : 4); i++) for (int k = 1; k <= flights; k++) {
            Vec3 dir = dirs[i];
            double far = 0;
            double turned;
            Vec3 arrival = null;
            int fly = 0;
            if (w == Way.PEARL) {
                far = PearlPlan.distance(s, dir, s.self.pos.y(), k);
                if (!(far > 0)) continue;
                arrival = s.self.pos.add(dir.scale(far));
                var aim = PearlPlan.aimAt(s, arrival, e.eta() - 1);
                if (aim == null) continue;
                fly = (int) Math.ceil(aim[2]);
                turned = Math.max(Math.abs(Angles.wrap(aim[0] - s.self.yaw)), Math.abs(aim[1] - s.self.pitch));
            } else turned = Math.abs(Angles.wrap(Ballistics.yawTo(dir.x(), dir.z()) - s.self.yaw));
            int turn = Math.clamp(turnTicks.applyAsInt((int) Math.ceil(turned)), 0, horizon);
            int busy = switch (w) {
                case LUNGE -> turn + (s.self.onGround ? 1 : 0) + 1;
                case PEARL -> turn + 1;
                default -> 0;
            };
            if (busy + fly > e.eta()) continue;
            if (best != null && best.risk == 0 && busy >= best.busy) continue;
            boolean checked = false;
            int last = Math.min(horizon, e.eta()) - (busy == 0 ? 0 : busy - turn + fly);
            for (int go = turn; go <= last; go++) {
                double r = e.f().risk(path(motion, w, s, dir, arrival, fly, go), still);
                if (best == null || r < best.risk || r == best.risk && busy < best.busy) {
                    if (!checked && !safe(w, s, dir.x(), dir.z(), far)) break;
                    checked = true;
                    best = new Plan(w, dir.x(), dir.z(), far, go - turn, busy, r);
                }
                if (r == 0) {
                    if (busy == 0) return best;
                    break;
                }
            }
        }
        return best;
    }

    /** EAVES1226 */
    private static final int CRIT_TICKS = Primitives.jump(Double.POSITIVE_INFINITY).critTicks();

    record Step(GroundSpot at, int ticks, double risk, double lost) {
        double cost(double hit) { return risk * hit + lost; }

        Intent walk(Snapshot s, Intent move) {
            Vec3 d = at.correction(s);
            return move.put(Channel.MOVE_PLANAR, Math.hypot(d.x(), d.z()) <= GroundSpot.MARGIN ? Move.NONE : new Steer(d.x(), d.z()))
                    .put(Channel.JUMP, false).put(Channel.SPRINT, false);
        }
    }

    static Step bestStep(Snapshot s, DiveForecast.Contact hit, List<GroundSpot> sites, int eta,
                         double loss, double climb, double perTick) {
        Step best = null;
        Vec3 from = s.self.pos;
        for (GroundSpot site : sites) {
            Vec3 to = site.feet();
            if (!site.adjacent(from)) continue;
            Vec3 d = site.correction(s);
            double distance = Math.max(0, Math.hypot(d.x(), d.z()) - GroundSpot.MARGIN);
            double travel = distance * (s.self.usingItem ? Primitives.USING_ITEM : Primitives.WALK);
            double straight = Math.max(0, Vec3.horizontalDistance(from, to) - GroundSpot.MARGIN);
            int ticks = (int) Math.ceil(Math.max(travel, straight * Primitives.SPRINT));
            if (ticks > eta) continue;
            double reach = GroundSpot.room(s, to, ticks);
            double above = hit.y() + DiveForecast.EYE - to.y() - DiveForecast.HEIGHT / 2;
            double side = Math.max(Math.abs(hit.x() - to.x()), Math.abs(hit.z() - to.z()));
            double edge = side * (site.height() - DiveForecast.HEIGHT / 2) / Math.max(0.01, above);
            double blocked = Math.clamp((0.5 + DiveForecast.HALF - edge) / (2 * DiveForecast.HALF), 0, 1);
            double saved = (DiveForecast.maceBonus(hit.fall()) - DiveForecast.maceBonus(Math.min(hit.fall(), site.rise())))
                    / (DiveForecast.MACE_BASE + DiveForecast.maceBonus(hit.fall()));
            double jump = Math.max(0, 1 - (double) Primitives.jump(site.height()).critTicks() / CRIT_TICKS);
            double crit = jump * 0.5 * perTick * Math.min(eta, s.inv.bestMeleeCd);
            double lost = Math.max(crit, climb * Math.min(1, eta / NeedValue.H));
            Step step = new Step(site, ticks, 1 - reach * blocked * saved, lost);
            if (step.cost(loss) < (best == null ? loss : best.cost(loss))) best = step;
        }
        return best;
    }

    private static boolean safe(Way w, Snapshot s, double dx, double dz, double pearl) {
        double far = switch (w) {
            case RUN -> 3;
            case LUNGE -> Math.max(3, Ballistics.impulseRange(Ballistics.lungeImpulse(s, s.mace.lunge), 8));
            case PEARL -> pearl;
        };
        for (double d = w == Way.PEARL ? far - 1 : 1; d <= far + 1; d++)
            if (!s.idle.safe(new Vec3(s.self.pos.x() + dx * d, s.self.pos.y(), s.self.pos.z() + dz * d))) return false;
        return true;
    }

    /** 第 go tick 动手时，我每 tick 的脚下位置 */
    static MotionPath path(Way w, Snapshot s, double dx, double dz, double far, int fly, int go) {
        var dir = new Vec3(dx, 0, dz);
        return path(new MotionPath(s, N), w, s, dir, w == Way.PEARL ? s.self.pos.add(dir.scale(far)) : null, fly, go);
    }

    private static MotionPath path(MotionPath motion, Way w, Snapshot s, Vec3 dir, Vec3 arrival, int fly, int go) {
        motion.reset();
        switch (w) {
            case RUN -> motion.until(go).drive(dir);
            case LUNGE -> {
                motion.until(go).drive(dir);
                if (s.self.onGround) motion.launch(MoveGuard.JUMP).push(dir, MoveGuard.SPRINT_JUMP).until(go + 1);
                motion.push(dir, Ballistics.lungeImpulse(s, s.mace.lunge));
            }
            case PEARL -> motion.arrive(go + 1 + fly, arrival, true);
        }
        return motion.finish();
    }
}
