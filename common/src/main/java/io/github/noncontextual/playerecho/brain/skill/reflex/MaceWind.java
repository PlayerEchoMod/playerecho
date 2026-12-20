package io.github.noncontextual.playerecho.brain.skill.reflex;

import io.github.noncontextual.playerecho.brain.core.Angles;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.DiveForecast;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;

import java.util.function.IntUnaryOperator;

/**
 * COUNTER1218：朝砸下来的人扔风弹。打中把他往上推 KNOCK；自由落体的要推到往上走才清下落距离，滑翔的推到 −0.5 以上就压回 1 格。
 * 风弹只在自己移动的那一步查碰撞：他在自己那一步撞进风弹里就直接穿过去，所以要挑出手的 tick
 */
final class MaceWind {
    /** 正中时推多少（格 / tick，GameTest ac_windstop1218 量的） */
    static final double KNOCK = 1.2;
    /** 胸口高度；碰撞箱外再放宽多少算碰到 */
    private static final double CHEST = 0.9, GLIDE_CHEST = 0.3, GROW = 0.3;
    /** 散布：每格偏多少；看到的位置和真实位置差几分之几 tick */
    private static final double SPREAD = 0.0172;
    private static final double[] JITTER = {-0.5, -0.25, 0, 0.25, 0.5};
    /** 贴脸才炸来不及拦 */
    private static final int LEAST = 2;

    /** 再等几 tick 出手、瞄哪、打断的概率、打断以后他还剩多高可落、打中在第几 tick */
    record Shot(int hold, Vec3 aim, double odds, double left, int at) {}

    private MaceWind() {}

    static boolean stocked(Snapshot s) {
        return s.mace.wind >= 0 && !s.self.itemCooldowns.containsKey(ItemIds.WIND) && !s.self.usingItem && !s.self.vehicle && !s.self.inWater;
    }

    static Shot best(Snapshot s, MaceDefence.Eval e, IntUnaryOperator turnTicks) {
        if (!e.f().threat() || e.setup() || !stocked(s)) return null;
        var v = e.v();
        int lag = Math.max(0, e.f().etaMin() - e.eta());
        DiveForecast.Body[] him = path(v, lag);
        Vec3 eye = s.self.eye, own = s.self.onGround ? new Vec3(s.self.vel.x(), 0, s.self.vel.z()) : s.self.vel;
        double chest = v.gliding ? GLIDE_CHEST : CHEST;
        Shot best = null;
        for (int go = 0; go + LEAST < e.eta(); go++) {
            Shot shot = at(go, him, eye, own, chest, v.gliding, s.self.pos.y(), e.eta());
            if (shot == null) continue;
            double yaw = Ballistics.yawTo(shot.aim.x() - eye.x(), shot.aim.z() - eye.z());
            double pitch = Ballistics.pitchTo(shot.aim.x() - eye.x(), shot.aim.y() - eye.y(), shot.aim.z() - eye.z());
            double turned = Math.max(Math.abs(Angles.wrap(yaw - s.self.yaw)), Math.abs(pitch - s.self.pitch));
            if (turned > 3 && turnTicks.applyAsInt((int) Math.ceil(turned)) > go) continue;
            if (best == null || shot.odds > best.odds + 0.05) best = shot;
        }
        return best == null || best.odds <= 0 ? null : best;
    }

    /** 他此刻起每 tick 的脚下位置：滑翔照此刻速度直飞，不滑翔按弹道 */
    static DiveForecast.Body[] path(Snapshot.ThreatView v, int lag) {
        DiveForecast.Body b = DiveForecast.observed(v.pos.x(), v.pos.y(), v.pos.z(), v.vel.x(), v.vel.y(), v.vel.z(), v.gliding);
        DiveForecast.Body[] at = new DiveForecast.Body[DiveForecast.HORIZON + 1];
        for (int k = -lag; k < at.length; k++) {
            if (k >= 0) at[k] = b;
            b = v.gliding ? new DiveForecast.Body(b.x() + b.vx(), b.y() + b.vy(), b.z() + b.vz(), b.vx(), b.vy(), b.vz()) : DiveForecast.ballisticStep(b);
        }
        return at;
    }

    static Shot at(int go, DiveForecast.Body[] him, Vec3 eye, Vec3 own, double chest, boolean gliding, double floor, int eta) {
        for (int n = 1; go + n < Math.min(him.length, eta); n++) {
            DiveForecast.Body b = him[go + n];
            // 扔的人的速度会加进风弹，瞄准时减掉
            Vec3 to = new Vec3(b.x() - eye.x() - own.x() * n, b.y() + chest - eye.y() - own.y() * n, b.z() - eye.z() - own.z() * n);
            double far = to.length();
            if (Ballistics.WIND_SPEED * n < far - chest) continue;
            Vec3 dir = to.scale(1 / far);
            double up = b.vy() + KNOCK * dir.y();
            if (up <= (gliding ? -0.5 : 0)) return null;
            int hits = 0;
            for (double j : JITTER) if (meets(go, him, eye, dir, own, gliding ? 2 * GLIDE_CHEST : DiveForecast.HEIGHT, j, n)) hits++;
            double miss = SPREAD * far, odds = (double) hits / JITTER.length * Math.min(1, (DiveForecast.HALF + GROW) / (DiveForecast.HALF + miss));
            double rise = up > 0 ? up * up / (2 * DiveForecast.G) : 0;
            return new Shot(go, eye.add(dir.scale(far)), odds, Math.max(0, b.y() + rise - floor), go + n);
        }
        return null;
    }

    /** 他先动、风弹后动；风弹这一步从箱外进箱内才算打中。j = 他比推演早 / 晚多少 tick */
    private static boolean meets(int go, DiveForecast.Body[] him, Vec3 eye, Vec3 dir, Vec3 own, double height, double j, int about) {
        Vec3 step = dir.scale(Ballistics.WIND_SPEED).add(own);
        for (int n = 1; n <= about + 3 && go + n < him.length; n++) {
            DiveForecast.Body b = him[go + n];
            double x = b.x() + b.vx() * j, y = b.y() + b.vy() * j, z = b.z() + b.vz() * j;
            Vec3 from = eye.add(step.scale(n - 1));
            if (inside(from, x, y, z, height)) return false;
            for (double f = 0.1; f <= 1.001; f += 0.1) if (inside(from.add(step.scale(f)), x, y, z, height)) return true;
        }
        return false;
    }

    private static boolean inside(Vec3 p, double x, double y, double z, double height) {
        double r = DiveForecast.HALF + GROW;
        return Math.abs(p.x() - x) <= r && Math.abs(p.z() - z) <= r && p.y() >= y - GROW && p.y() <= y + height + GROW;
    }
}
