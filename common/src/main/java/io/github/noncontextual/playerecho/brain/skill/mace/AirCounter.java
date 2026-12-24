package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.DiveForecast;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.MaceView;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.skill.style.NeedValue;

import java.util.Locale;

/**
 * 自己在半空、头顶有锤手砸下来（COUNTER1218，只有完全体）：照旧、放烟花闪开再爬到他上面、珍珠风弹重新抢高、切矛横着突出去、
 * 珍珠平移走。每种推出自己每 tick 在哪、会不会被够着，折成血量取最小的
 */
final class AirCounter {
    enum Act { STAY, DIVE, CLIMB, ROCKET, RELIFT, LUNGE, PEARL }

    /** 往哪个偏航 / 俯仰做、珍珠落多远、值多少血 */
    record Plan(Act act, double yaw, double pitch, double far, double cost) {}

    /** 他比我高这么多才算头顶；看得见锤手的下落时最多往后推这么多 tick */
    private static final double ABOVE = 2;
    private static final int N = DiveForecast.HORIZON;
    /** 转身到动手几 tick；推演误差（格）；至少省这么多血才换招 */
    private static final int TURN = 3;
    private static final double SPREAD = 0.5, WORTH_IT = 3;
    private static final double LUNGE = 0.458, GLIDE_TURN = 0.1, PEARL_FALL = 5;
    private static final double[] SIDES = {0, 90, -90}, PITCHES = {0, -35, -75}, FAR = {8, 14, 20};

    private AirCounter() {}

    // SPAR11
    static Plan best(Snapshot s, Snapshot.ThreatView v, boolean mayRocket, GlideChoice.Scores scores, PearlWindAim.Plan up) {
        double pain = 0;
        if (v != null) {
            double fall = Math.max(DiveForecast.MIN_FALL, v.pos.y() - s.self.pos.y());
            double hit = DiveForecast.maceDamage(fall, v.glint ? 5 : 0, 0, s.self.armor, s.self.toughness, s.self.protEpf, s.self.resistance);
            double hp = s.self.hp + s.self.absorption;
            pain = hit + NeedValue.DEATH * NeedValue.death(hit, hp);
        }
        double stay = v == null ? 0 : risk(v, s, path(s, Act.STAY, 0, 0, 0, 0)) * pain;
        Plan best = new Plan(Act.STAY, 0, 0, 0, stay);
        best = less(best, new Plan(Act.DIVE, 0, 0, 0, scores.dive().cost(stay)));
        var climb = scores.climb();
        if (climb != null) {
            double danger = v == null ? 0 : risk(v, s, path(s, Act.CLIMB, climb.yaw(), climb.pitch(), 0, climb.turn())) * pain;
            best = less(best, new Plan(Act.CLIMB, climb.yaw(), climb.pitch(), 0, climb.offer().cost(danger)));
        }
        if (up != null) {
            int at = PearlWindAim.liftTicks(s, up);
            double danger = v == null ? 0 : risk(v, s, path(s, Act.RELIFT, 0, 0, 0, at, up.meet().at())) * pain;
            best = less(best, new Plan(Act.RELIFT, 0, 0, 0, GlideChoice.pearl(s, up).cost(danger)));
        }
        if (v == null) return best;
        Plan attack = best;
        double hp = s.self.hp + s.self.absorption;
        double away = Ballistics.yawTo(s.self.pos.x() - v.pos.x(), s.self.pos.z() - v.pos.z());
        MaceView m = s.mace;
        for (double side : SIDES) {
            double yaw = away + side;
            if (mayRocket) for (double pitch : PITCHES)
                best = less(best, new Plan(Act.ROCKET, yaw, pitch, 0, risk(v, s, path(s, Act.ROCKET, yaw, pitch, 0, 0)) * pain + NeedValue.cost(s, ItemIds.ROCKET)));
            if (!s.self.gliding && AirLunge.able(s))
                best = less(best, new Plan(Act.LUNGE, yaw, 0, 0, risk(v, s, path(s, Act.LUNGE, yaw, 0, 0, 0)) * pain));
            if (!s.self.gliding && m.pearl >= 0 && !s.self.itemCooldowns.containsKey(ItemIds.PEARL)) for (double far : FAR) {
                double drop = m.groundY - s.self.eye.y() + Ballistics.PEARL_EYE_DROP;
                if (!Double.isFinite(drop) || drop >= 0) continue;
                double along = along(s, yaw), pitch = Ballistics.pearlPitch(far, drop, along, s.self.vel.y());
                if (!Double.isFinite(pitch)) continue;
                double ticks = Ballistics.pearlTicks(pitch, drop, along, s.self.vel.y());
                Vec3 d = Ballistics.direction(yaw, 0);
                if (!(ticks < N) || !s.idle.safe(new Vec3(s.self.pos.x() + d.x() * far, m.groundY, s.self.pos.z() + d.z() * far))) continue;
                best = less(best, new Plan(Act.PEARL, yaw, pitch, far, risk(v, s, path(s, Act.PEARL, yaw, pitch, far, (int) Math.ceil(ticks))) * pain
                        + NeedValue.cost(s, ItemIds.PEARL) + PEARL_FALL + NeedValue.DEATH * NeedValue.death(PEARL_FALL, hp)));
            }
        }
        return attack.cost - best.cost >= WORTH_IT ? best : attack;
    }

    static String why(Plan p) {
        return String.format(Locale.ROOT, "air counter %s yaw=%.0f pitch=%.0f far=%.0f cost=%.1f", p.act.name().toLowerCase(Locale.ROOT), p.yaw, p.pitch, p.far, p.cost);
    }

    /** 头顶最快够到我的锤手 */
    static Snapshot.ThreatView diver(Snapshot s) {
        Snapshot.ThreatView best = null;
        for (Snapshot.ThreatView v : s.threats) {
            if (!v.visible || v.onGround || v.vel.y() >= 0 || !(v.maceRecent || "mace".equals(v.mainHandClass)) || v.pos.y() - s.self.pos.y() < ABOVE) continue;
            if (best == null || v.pos.sub(s.self.pos).length() < best.pos.sub(s.self.pos).length()) best = v;
        }
        return best;
    }

    private static Plan less(Plan a, Plan b) {
        return b.cost < a.cost ? b : a;
    }

    private static double along(Snapshot s, double yaw) {
        Vec3 d = Ballistics.direction(yaw, 0);
        return s.self.vel.x() * d.x() + s.self.vel.z() * d.z();
    }

    private static double risk(Snapshot.ThreatView v, Snapshot s, double[][] me) {
        DiveForecast.Body b = DiveForecast.observed(v.pos.x(), v.pos.y(), v.pos.z(), v.vel.x(), v.vel.y(), v.vel.z(), v.gliding);
        double floor = Double.isFinite(s.mace.groundY) ? s.mace.groundY : s.self.pos.y() - 64;
        double gap = v.gliding ? DiveForecast.glideClearance(b, me, floor, GLIDE_TURN * v.vel.length())
                : DiveForecast.clearance(b, 1, 0, me, floor, Ballistics.AIR_ACCEL_SPRINT);
        return 1 / (1 + Math.exp(gap / SPREAD * 2));
    }

    /** 每 tick 的脚下位置；at = 珍珠落地 / 重新弹起的 tick */
    static double[][] path(Snapshot s, Act act, double yaw, double pitch, double far, int at) {
        return path(s, act, yaw, pitch, far, at, null);
    }

    private static double[][] path(Snapshot s, Act act, double yaw, double pitch, double far, int at, Vec3 arrival) {
        double[][] out = new double[N + 1][];
        DiveForecast.Body b = new DiveForecast.Body(s.self.pos.x(), s.self.pos.y(), s.self.pos.z(), s.self.vel.x(), s.self.vel.y(), s.self.vel.z());
        double floor = Double.isFinite(s.mace.groundY) ? s.mace.groundY : b.y() - 64;
        Vec3 d = Ballistics.direction(yaw, pitch);
        boolean landed = false;
        for (int k = 0; k <= N; k++) {
            if (act == Act.PEARL && k == at) {
                b = new DiveForecast.Body(s.self.pos.x() + d.x() / Math.max(0.1, Math.hypot(d.x(), d.z())) * far, floor, s.self.pos.z() + d.z() / Math.max(0.1, Math.hypot(d.x(), d.z())) * far, 0, 0, 0);
                landed = true;
            }
            if (arrival != null && k == at) {
                b = new DiveForecast.Body(arrival.x(), arrival.y(), arrival.z(), b.vx(), b.vy(), b.vz());
                landed = false;
            }
            if (act == Act.LUNGE && k == TURN) b = b.withVel(b.vx() + d.x() * LUNGE * s.mace.lunge, b.vy(), b.vz() + d.z() * LUNGE * s.mace.lunge);
            out[k] = new double[]{b.x(), b.y(), b.z()};
            if (landed) continue;
            if (act == Act.ROCKET && k >= TURN || act == Act.CLIMB && k >= at) {
                // 烟花每 tick 把速度往视线方向的 1.5 格拉一半，再推 0.1
                double vx = b.vx() + d.x() * 0.1 + (d.x() * 1.5 - b.vx()) * 0.5, vy = b.vy() + d.y() * 0.1 + (d.y() * 1.5 - b.vy()) * 0.5, vz = b.vz() + d.z() * 0.1 + (d.z() * 1.5 - b.vz()) * 0.5;
                b = new DiveForecast.Body(b.x() + vx, b.y() + vy, b.z() + vz, vx, vy, vz);
            } else if (s.self.gliding) b = new DiveForecast.Body(b.x() + b.vx(), b.y() + b.vy(), b.z() + b.vz(), b.vx(), b.vy(), b.vz());
            else b = DiveForecast.ballisticStep(b);
            if (b.y() <= floor) {
                b = new DiveForecast.Body(b.x(), floor, b.z(), 0, 0, 0);
                landed = true;
            }
        }
        return out;
    }
}
