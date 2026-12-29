package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.BurstThreat;
import io.github.noncontextual.playerecho.brain.core.MotionPath;
import io.github.noncontextual.playerecho.brain.core.DiveForecast;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.ItemUse;
import io.github.noncontextual.playerecho.brain.core.ShieldFront;
import io.github.noncontextual.playerecho.brain.core.MaceView;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.skill.flight.FlightActions;
import io.github.noncontextual.playerecho.brain.skill.flight.TravelGlide;
import io.github.noncontextual.playerecho.brain.skill.MaceKit;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.escape.PearlPlan;
import io.github.noncontextual.playerecho.brain.skill.style.ActionEffect;
import io.github.noncontextual.playerecho.brain.skill.style.NeedValue;

import java.util.Locale;

/**
 * 自己在半空、头顶有锤手砸下来（COUNTER1218，只有完全体）：照旧、滑着转开、放烟花闪开再爬到他上面、珍珠风弹重新抢高、
 * 切矛横着突出去、珍珠平移走。每种推出自己每 tick 在哪、会不会被够着，折成血量取最小的
 */
final class AirCounter {
    enum Act { STAY, DIVE, CLIMB, BLOCK, TURN, ROCKET, RELIFT, LUNGE, PEARL }

    /** 往哪个偏航 / 俯仰做、珍珠落多远、值多少血 */
    record Plan(Act act, double yaw, double pitch, double far, double cost, PearlPlan.Destination landing, Vec3 face, AirPearl arc) {
        Plan(Act act, double yaw, double pitch, double far, double cost) {
            this(act, yaw, pitch, far, cost, null, null, null);
        }
    }

    // LATEGUARD1228
    record Threat(Snapshot.ThreatView view, DiveForecast.Forecast contact, MotionPath still,
                  DiveForecast.Strike peak, double pain) {
        private DiveForecast.Strike strike(MotionPath path, ShieldFront.Cover guard) {
            int landing = path.finish().touchdown();
            if (guard != null && landing < still.touchdown() && landing < guard.through())
                guard = new ShieldFront.Cover(guard.x(), guard.z(), guard.ready(), landing);
            return contact.strike(path, still, guard, Math.max(landing, still.touchdown()));
        }

        double danger(MotionPath motion, Snapshot s) {
            return loss(s, view, strike(motion, null), Snapshot.Armor.ZERO);
        }

        double climbDanger(MotionPath motion, Snapshot s) {
            var hit = strike(motion, null);
            var change = hit.tick() < FlightActions.ticks(s, FlightActions.Goal.EQUIP) ? Snapshot.Armor.ZERO : s.mace.glideChange;
            return loss(s, view, hit, change);
        }

        double guarded(Snapshot s, MotionPath path, ShieldFront.Cover guard) {
            return loss(s, view, strike(path, guard), Snapshot.Armor.ZERO);
        }
    }

    // AIRSHIELDPACK1228 同次推演中的假设。只有实跑空战确认当前动作后才能把差值交给整理。
    static final class Packed {
        private final int slot;
        private final long since;
        private double cost = Double.POSITIVE_INFINITY;

        Packed(int slot, long since) {
            this.slot = slot;
            this.since = since;
        }

        void offer(Snapshot s, Plan plan) {
            if (!(plan.cost > cost)) return;
            switch (plan.act) {
                case STAY, DIVE, TURN -> s.demand.offer(s.inv.mainKinds[slot], plan.cost - cost, s.tick, since, true);
                default -> {} // 已决定举盾、换装、发射、突刺或投掷，手留给实际动作
            }
        }
    }

    private AirCounter() {}

    // SHIELDFLIGHT1228
    static boolean guardBeforeFlight(Snapshot s, HabitView habit) {
        if (!ItemUse.raising(s.self) || !s.handsFree() || s.mainHeld() || s.self.onGround || s.self.gliding
                || s.mace.wearingElytra || s.mace.elytraHotbar < 0 || ItemUse.shieldSlot(s) == Integer.MIN_VALUE) return false;
        var threat = diver(s);
        if (threat == null || threat.view.breaksShield()) return false;
        var launch = FlightActions.estimate(s, habit, false, false);
        if (launch == null || threat.contact.etaMin() >= launch.openAt()) return false;
        var face = ShieldFront.face(s, threat.view, threat.contact);
        var guard = ShieldFront.cover(s, face, ShieldFront.turn(s, face, s.lift.flightTurnTicks));
        if (guard.ready() > threat.peak.tick()) return false;
        int delay = threat.peak.tick() + 1;
        var still = threat.still;
        int open = delay + launch.openAt();
        if (open >= still.length()) still = new MotionPath(s, open).finish();
        if (still.y(open) <= DiveForecast.support(s)) return false;
        var early = threat.contact.strike(still, still, null, launch.openAt() - 1);
        var armor = early.tick() < launch.equipAt() ? Snapshot.Armor.ZERO : s.mace.glideChange;
        double flying = loss(s, threat.view, early, armor);
        double staying = threat.guarded(s, still, guard);
        return flying > staying + delay * NeedValue.rate(s);
    }

    // SPAR11
    static Plan best(SkillContext c, Threat threat, boolean mayRocket, GlideChoice.Scores scores, PearlWindAim.Plan up, boolean evading) {
        return best(c, threat, mayRocket, scores, up, evading, java.util.List.of(), null);
    }

    static Plan best(SkillContext c, Threat threat, boolean mayRocket, GlideChoice.Scores scores,
                     PearlWindAim.Plan up, boolean evading, java.util.List<AirPearl> arcs, Packed pack) {
        Snapshot s = c.snap;
        var v = threat == null ? null : threat.view();
        var motion = threat == null && arcs.isEmpty() ? null : new MotionPath(s, DiveForecast.HORIZON);
        double stay = v == null ? 0 : threat.pain;
        Plan best = new Plan(Act.STAY, 0, 0, 0, stay);
        best = less(best, new Plan(Act.DIVE, 0, 0, 0, scores.dive().cost(stay)));
        var climb = scores.climb();
        if (climb != null) {
            double danger = v == null ? 0 : threat.climbDanger(climb.project(s, motion), s);
            best = less(best, new Plan(Act.CLIMB, climb.yaw(), climb.pitch(), 0, climb.offer().cost(danger)));
        }
        double gain = Math.max(scores.dive().net(), scores.climbValue());
        if (up != null) {
            int at = PearlWindAim.liftTicks(s, up);
            double danger = v == null ? 0 : threat.danger(motion.reset().arrive(at, up.meet().beforeImpact(), false), s);
            var offer = GlideChoice.pearl(s, up);
            gain = Math.max(gain, offer.net());
            best = less(best, new Plan(Act.RELIFT, 0, 0, 0, offer.cost(danger)));
        }
        for (var arc : arcs) {
            int at = arc.arrives();
            double support = s.target().onGround ? s.target().pos.y() : s.mace.targetGroundY;
            var via = motion.reset().arrive(at, arc.hit().teleport(), support).finish();
            double danger = v == null ? 0 : threat.danger(via, s);
            double value = PearlPlan.survivable(s) ? NeedValue.smashOpportunity(s, s.target(), via,
                    arc.turn(), at + 1, arc.yaw(), arc.pitch(), true, arc.turn() + 2) : 0;
            double cost = pearlCost(s) + arc.odds() * (danger - value) + (1 - arc.odds()) * stay;
            best = less(best, new Plan(Act.PEARL, arc.yaw(), arc.pitch(), Vec3.horizontalDistance(s.self.pos, arc.hit().teleport()),
                    cost, null, null, arc));
        }
        if (v == null || !evading) return best;
        // 躲开以后人还在天上，该砸的照样能砸，只是晚了这几 tick
        double later = Math.max(0, gain) * NeedValue.H / (NeedValue.H + threat.contact.etaMin());
        Vec3 apart = s.self.pos.sub(v.pos);
        double away = Ballistics.yawTo(apart.x(), apart.z());
        double slope = Ballistics.pitchTo(apart.x(), apart.y(), apart.z());
        double[] pitches = s.self.gliding ? new double[]{s.self.pitch, 0, slope, -slope} : null;
        // 只剩几 tick 时转不过去，顺着现在的方向冲最快
        double[] headings = {s.self.yaw, away, away + 90, away - 90};
        if (s.self.gliding) for (double yaw : headings) for (double pitch : pitches) {
            int turn = turn(s, yaw, pitch);
            if (turn >= motion.length() - 1) continue;
            double danger = threat.danger(motion.reset().until(turn).turn(Ballistics.direction(yaw, pitch)), s);
            best = less(best, new Plan(Act.TURN, yaw, pitch, 0, danger - later));
        }
        if (!s.handsFree() || s.mainHeld()) return best;
        int shield = ItemUse.shieldSlot(s);
        boolean packed = pack != null && shield == Integer.MIN_VALUE;
        if ((!s.self.usingItem || ItemUse.raising(s.self)) && !v.breaksShield() && (shield != Integer.MIN_VALUE || packed)) {
            Vec3 face = ShieldFront.face(s, v, threat.contact);
            int turn = ShieldFront.turn(s, face, s.lift.flightTurnTicks);
            int fetch = packed ? s.inv.fetchTicks : 0;
            var guard = ShieldFront.cover(s, face, turn);
            if (guard.ready() <= threat.peak.tick() - fetch) {
                if (packed) guard = new ShieldFront.Cover(guard.x(), guard.z(), guard.ready() + fetch);
                motion.reset();
                if (s.self.gliding) {
                    Vec3 d = face.sub(s.self.eye);
                    motion.until(fetch + turn).turn(d.scale(1 / d.length()));
                }
                motion.finish();
                double exposed = threat.guarded(s, motion, guard);
                double remaining = exposed > 0 || motion.touchdown() < threat.peak.tick() ? 0
                        : NeedValue.afterGuard(s, motion, threat.peak.tick(), face, packed || shield >= 0);
                if (packed) pack.cost = exposed - remaining;
                else best = less(best, new Plan(Act.BLOCK, 0, 0, 0, exposed - remaining, null, face, null));
            }
        }
        if (s.self.usingItem) return best;
        MaceView m = s.mace;
        double rocketCost = mayRocket ? NeedValue.cost(s, ItemIds.ROCKET) : 0;
        var lunge = AirLunge.prepare(c);
        double drop = m.groundY - s.self.eye.y() + Ballistics.PEARL_EYE_DROP;
        boolean pearl = AirPearl.ready(s) && Double.isFinite(drop) && drop < 0;
        double pearlCost = pearl ? pearlCost(s) : 0;
        for (double yaw : headings) {
            if (mayRocket && pitches != null) for (double pitch : pitches) {
                int turn = turn(s, yaw, pitch);
                if (turn >= motion.length() - 1) continue;
                double danger = threat.danger(motion.reset().until(turn).boost(Ballistics.direction(yaw, pitch)), s);
                best = less(best, new Plan(Act.ROCKET, yaw, pitch, 0, danger + rocketCost - later));
            }
            if (lunge == null && !pearl) continue;
            Vec3 d = Ballistics.direction(yaw, 0);
            // LATEGUARD1228
            int press = lunge == null ? Integer.MAX_VALUE : lunge.pressAt(s, yaw);
            if (press < threat.peak.tick()) {
                double speed = Ballistics.lungeImpulse(s, m.lunge);
                double danger = threat.danger(motion.reset().until(press).push(d, speed), s);
                int back = press + LungeInput.RTT;
                double remaining = NeedValue.smashOpportunity(s, s.target(), motion, back, back + 1, yaw, 0, true, back + 1);
                best = less(best, new Plan(Act.LUNGE, yaw, 0, 0, danger - remaining));
            }
            if (!pearl) continue;
            for (int k = 1; k < threat.contact.etaMin() && pearlCost < best.cost; k++) {
                double far = PearlPlan.distance(s, d, m.groundY, k);
                if (!(far > 0)) continue;
                var arrival = new Vec3(s.self.pos.x() + d.x() * far, m.groundY, s.self.pos.z() + d.z() * far);
                var aim = PearlPlan.aimAt(s, arrival, threat.contact.etaMin() - 1);
                if (aim == null) continue;
                int arrive = turn(s, aim[0], aim[1]) + 1 + (int) Math.ceil(aim[2]);
                if (arrive > threat.contact.etaMin()) continue;
                double danger = threat.danger(motion.reset().arrive(arrive, arrival, true), s);
                if (danger + pearlCost < best.cost && s.idle.safe(arrival)) best = new Plan(Act.PEARL, aim[0], aim[1], far, danger + pearlCost,
                        new PearlPlan.Destination(arrival, s.tick + threat.contact.etaMin()), null, null);
            }
        }
        return best;
    }

    private static double pearlCost(Snapshot s) {
        return NeedValue.cost(s, ItemIds.PEARL) + ActionEffect.loss(Ballistics.pearlDamage(s), s.self.hp + s.self.absorption);
    }

    private static int turn(Snapshot s, double yaw, double pitch) {
        return TravelGlide.turn(s.lift.flightTurnTicks, 1, MaceKit.aimError(s, yaw, pitch));
    }

    static String why(Plan p) {
        return String.format(Locale.ROOT, "air counter %s yaw=%.0f pitch=%.0f far=%.0f cost=%.1f", p.act.name().toLowerCase(Locale.ROOT), p.yaw, p.pitch, p.far, p.cost);
    }

    /** CONTACT1227 */
    static Threat diver(Snapshot s) {
        var d = BurstThreat.diver(s);
        if (d == null) return null;
        var still = new MotionPath(s, DiveForecast.HORIZON).finish();
        var peak = d.contact().strike(still, still, null, still.touchdown());
        if (peak.tick() < 0) return null;
        return new Threat(d.view(), d.contact(), still, peak, loss(s, d.view(), peak, Snapshot.Armor.ZERO));
    }

    private static double loss(Snapshot s, Snapshot.ThreatView v, DiveForecast.Strike hit, Snapshot.Armor change) {
        if (hit.tick() < 0) return 0;
        double hurt = DiveForecast.received(s.self, hit.fall(), v.glint, 1, change);
        return v.maceChance * hit.chance() * NeedValue.beaten(s.self.hp + s.self.absorption, hurt);
    }

    private static Plan less(Plan a, Plan b) {
        return b.cost < a.cost ? b : a;
    }
}
