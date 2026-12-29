package io.github.noncontextual.playerecho.brain.skill.reflex;

import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.Contact;
import io.github.noncontextual.playerecho.brain.core.DiveForecast;
import io.github.noncontextual.playerecho.brain.core.Thrown;
import io.github.noncontextual.playerecho.brain.skill.MaceKit;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.function.IntUnaryOperator;

/**
 * COUNTER1218：朝砸下来的人扔风弹。打中把他往上推 KNOCK；自由落体的要推到往上走才清下落距离，滑翔的推到 −0.5 以上就压回 1 格。
 * 风弹只在自己移动的那一步查碰撞：他在自己那一步撞进风弹里就直接穿过去，所以要挑出手的 tick
 */
final class MaceWind {
    /** 正中时推多少（格 / tick，GameTest ac_windstop1218 量的） */
    static final double KNOCK = 1.2;
    /** CONTACT1227 */
    record Shot(int hold, Vec3 aim, double odds, DiveForecast.Body pushed, int at) {
        /** 被吹开以后他还会拐回来：再砸到我的可能，和那时的下落距离 */
        DiveForecast.Strike again(DiveForecast.Path me, DiveForecast.Incoming incoming, boolean gliding, double yaw, double pitch) {
            double fall = incoming.fall() + Math.max(0, incoming.body().y() - pushed.y());
            return DiveForecast.again(pushed, DiveForecast.fallAfterImpulse(fall, pushed.vy(), gliding), gliding, yaw, pitch,
                    me, incoming.floor(), at);
        }
    }

    private MaceWind() {}

    static boolean stocked(Snapshot s) {
        return s.mace.wind >= 0 && !s.self.itemCooldowns.containsKey(ItemIds.WIND) && !s.self.usingItem && !s.self.vehicle && !s.self.inWater;
    }

    static List<Shot> options(Snapshot s, MaceDefence.Eval e, DiveForecast.Incoming incoming, IntUnaryOperator turnTicks) {
        var v = e.v();
        DiveForecast.Body[] him = path(incoming.body(), v.gliding, v.yaw, v.pitch);
        var me = DiveForecast.defender(s);
        Vec3 eye = s.self.eye;
        double height = eye.y() - me.y();
        double chest = (v.gliding ? DiveForecast.GLIDE_HEIGHT : DiveForecast.HEIGHT) / 2;
        List<Shot> options = new ArrayList<>();
        for (int go = 0; go + 1 < Math.min(e.eta(), him.length); go++) {
            double[] feet = DiveForecast.selfAt(me, s.self.onGround, go);
            Vec3 from = new Vec3(feet[0], feet[1] + height, feet[2]);
            Vec3 own = s.self.projectileMotion;
            if (go > 0) {
                double[] prev = DiveForecast.selfAt(me, s.self.onGround, go - 1);
                own = new Vec3(feet[0] - prev[0], feet[1] - prev[1], feet[2] - prev[2]);
            }
            if (s.self.onGround) own = new Vec3(own.x(), 0, own.z());
            Shot trial = at(go, him, from, own, chest, incoming.floor(), e.eta());
            if (trial == null || trial.odds <= 0) continue;
            Shot shot = new Shot(go, eye.add(trial.aim.sub(from)), trial.odds, trial.pushed, trial.at);
            double yaw = Ballistics.yawTo(shot.aim.x() - eye.x(), shot.aim.z() - eye.z());
            double pitch = Ballistics.pitchTo(shot.aim.x() - eye.x(), shot.aim.y() - eye.y(), shot.aim.z() - eye.z());
            double off = Math.toDegrees(Math.atan2(DiveForecast.HALF, shot.aim.sub(eye).length()));
            double turned = MaceKit.aimError(s, yaw, pitch);
            if (turned > off && Ballistics.turnTicks(turnTicks, turned - off) > go) continue;
            options.add(shot);
        }
        return options;
    }

    // CONTACT1228
    static DiveForecast.Body[] path(DiveForecast.Body b, boolean gliding, double yaw, double pitch) {
        DiveForecast.Body[] at = new DiveForecast.Body[DiveForecast.HORIZON + 1];
        for (int k = 0; k < at.length; k++) {
            at[k] = b;
            b = gliding ? DiveForecast.glideStep(b, yaw, pitch) : DiveForecast.ballisticStep(b);
        }
        return at;
    }

    static Shot at(int go, DiveForecast.Body[] him, Vec3 eye, Vec3 own, double chest, double floor, int eta) {
        for (int n = 1; go + 1 + n < Math.min(him.length, eta); n++) {
            int at = go + 1 + n;
            DiveForecast.Body b = him[at];
            if (b.y() <= floor) break;
            Vec3 to = new Vec3(b.x() - eye.x() - own.x() * n, b.y() + chest - eye.y() - own.y() * n, b.z() - eye.z() - own.z() * n);
            double far = to.length(), margin = Thrown.margin(n);
            if (far == 0 || Ballistics.WIND_SPEED * n < far - Math.hypot(chest + margin, Math.sqrt(2) * (DiveForecast.HALF + margin))) continue;
            Vec3 dir = to.scale(1 / far);
            Vec3 step = dir.scale(Ballistics.WIND_SPEED).add(own);
            Vec3 d = eye.add(step.scale(n - 1)).sub(new Vec3(b.x(), b.y(), b.z()));
            double t = Contact.enter(d.x(), d.y(), d.z(), step.x(), step.y(), step.z(), 2 * chest, margin);
            if (!(t > 0 && t <= 1)) continue;
            double odds = Thrown.hitChance(d, step, 2 * chest, n, t, Thrown.SPREAD * Ballistics.WIND_SPEED * n, 0);
            var pushed = b.withVel(b.vx() + KNOCK * dir.x(), b.vy() + KNOCK * dir.y(), b.vz() + KNOCK * dir.z());
            return new Shot(go, eye.add(to), odds, pushed, at);
        }
        return null;
    }
}
