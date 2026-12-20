package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.core.Angles;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.MaceView;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.skill.MaceKit;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;

/**
 * 空中切矛突刺（WIND1218）：落不到人时切矛戳一下，突进附魔给一段水平速度，下一 tick 手上换回要砸的那件；还差就再来一次。
 * 突进只给水平方向、大小随 cos(俯仰)，所以低头的角度就是油门：差多少补多少。
 */
final class AirLunge {
    private static final double PUSH = 0.458;
    /** 转过去、戳、再转回来低头砸要用的 tick */
    private static final int TURN = 6;

    private long last = Long.MIN_VALUE / 2;
    private int count;

    /** 每 tick 差多少 / 平视够多少、视角和该朝的方向、蓄力（日志） */
    private String trace = "";

    String takeTrace() {
        String t = trace;
        trace = "";
        return t;
    }

    void reset() {
        trace = "";
        count = 0;
    }

    int count() {
        return count;
    }

    /** 刚戳完的那一 tick：上一下左键是矛的 */
    boolean justStabbed(long now) {
        return last == now - 1;
    }

    static boolean able(Snapshot s) {
        MaceView m = s.mace;
        return s.predictTier >= 3 && m.spear >= 0 && m.lunge > 0 && m.fed && !s.self.inWater && !s.self.vehicle;
    }

    /** 等蓄力时拿着的东西：风弹、珍珠的攻速是 4，5 tick 就满；拿着锤一次下落都满不了 */
    static int light(Snapshot s) {
        MaceView m = s.mace;
        return m.wind >= 0 ? m.wind : m.pearl >= 0 ? m.pearl : MaceKit.airWeapon(m);
    }

    /** 还有 k tick 落到对手身高时，平视戳一下能多走多远 */
    static double reach(Snapshot s, int k) {
        return able(s) && k > TURN ? PUSH * s.mace.lunge * Ballistics.airDrift(k - TURN / 2) : 0;
    }

    /** 落点还差 (dx, dz)、k tick 后到对手身高；这一 tick 由突刺接管视角和左键时返回 true */
    boolean tick(SkillRun r, SkillContext c, IntentSink out, double dx, double dz, int k) {
        Snapshot s = c.snap;
        if (!able(s) || s.self.gliding || MaceKit.tier(c.habit, "spearStab") < 3 || MaceKit.tier(c.habit, "quickSwap") < 3) return false;
        double need = Math.hypot(dx, dz);
        double full = PUSH * s.mace.lunge * Ballistics.airDrift(k);
        if (k <= TURN || need - Ballistics.airSteer(k, true) < 1 || s.tick - last < 3) return false;
        double yaw = Ballistics.yawTo(dx, dz), pitch = Math.toDegrees(Math.acos(Math.min(1, need / full)));
        MaceKit.look(r, out, MaceKit.flick(s, yaw, pitch, 2));
        MaceKit.keys(r, out, 1, 0, false, s.self.canSprint);
        double got = full * Math.cos(Math.toRadians(s.self.pitch));
        boolean aimed = Math.abs(Angles.signedDiff(s.self.yaw, yaw)) < 8 && got > 0.6 * Math.min(need, full) && got < need + 1.5;
        trace += String.format(java.util.Locale.ROOT, " k%d:%.1f/%.1f@%.0f/%.0f>%.0f/%.0f c%.1f", k, need, full, s.self.yaw, s.self.pitch, yaw, pitch, s.mace.attackCharge);
        if (aimed && s.mace.attackCharge >= 1) {
            MaceKit.attack(r, out, s.mace.spear);
            last = s.tick;
            count++;
        } else {
            MaceKit.select(r, out, light(s));
        }
        return true;
    }
}
