package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.skill.MaceKit;
import io.github.noncontextual.playerecho.brain.skill.Proficiency;
import io.github.noncontextual.playerecho.brain.skill.style.NeedValue;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.Foresight;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.MotionPath;
import io.github.noncontextual.playerecho.brain.core.MeleeArm;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.ShieldFront;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.data.ProfParams;
import com.google.gson.JsonObject;

/**
 * 空中斧破盾接锤的快慢：斧之后第几 tick 出锤（nextTick = 下一 tick 就出的概率，skills/stunSlam.json，档 = keyAtoms 最低值）。
 * 盾前的出手比较见 docs/MACE.md STUNCHOICE1228。执行在 AirStrike.stun。
 */
public final class StunSlam {
    private StunSlam() {}

    // STUN1228
    static boolean guarded(Snapshot s, Snapshot.EnemyView t) {
        return ShieldFront.raisedAt(t, s.self.pos) && ShieldFront.ready(s, t, 0);
    }

    // STUNCHOICE1228
    private static MotionPath descent(Snapshot s, int ticks) {
        var path = new MotionPath(s, ticks);
        var arrival = MaceKit.arrival(s, ticks);
        if (arrival != null) path.arrive(arrival.tick(), arrival.feet(), arrival.floor());
        return path.finish();
    }

    private static double uncovered(Snapshot s, Snapshot.EnemyView t, MotionPath path, int k) {
        if (t == null || !t.visible || !t.raising || !ShieldFront.ready(s, t, k)) return 1;
        var body = MaceKit.TargetPath.of(s, t);
        int lead = t.displayDelay() + k;
        body.advance(lead);
        var front = Ballistics.direction(t.headYaw, 0);
        double behind = (body.x() - path.x(k)) * front.x() + (body.z() - path.z(k)) * front.z();
        if (behind <= 0) return 0;
        // Foresight.odds 同一位置误差投到盾法线，取背侧半平面的概率。
        return 0.5 * (1 + behind / Math.hypot(behind, Foresight.drift(t) * lead));
    }

    static double nextGain(Snapshot s, Snapshot.EnemyView t, boolean stopSprint) {
        return nextGain(s, t, descent(s, 1), stopSprint);
    }

    private static double nextGain(Snapshot s, Snapshot.EnemyView t, MotionPath path, boolean stopSprint) {
        double open = uncovered(s, t, path, 1);
        return open == 0 ? 0 : open * NeedValue.smashOpportunity(s, t, path, 0, 1, s.self.yaw, s.self.pitch, stopSprint, 0);
    }

    static boolean keepCharge(Snapshot s, Snapshot.EnemyView t, int hit, int disable) {
        var path = descent(s, 1);
        double wait = nextGain(s, t, path, false);
        if (!(wait > 0)) return false;
        if (hit > 1) path = descent(s, hit);
        double opened = NeedValue.smashOpportunity(s, t, path, 0, hit, s.self.yaw, s.self.pitch, false, 1);
        if (hit >= disable) opened *= uncovered(s, t, path, hit);
        if (hit == 1) return wait > opened;
        double rate = NeedValue.rate(s);
        return wait - NeedValue.exposureCost(s, 1, rate) > opened - NeedValue.exposureCost(s, hit, rate * hit);
    }

    enum Feedback { PENDING, UNKNOWN, FAILED, BROKEN }

    static final class Attempt {
        final long at;
        final int target;
        private final MeleeArm weapon;
        private final Intent input;
        private boolean landed;
        private Feedback feedback = Feedback.PENDING;

        Attempt(long at, int target, MeleeArm weapon, Intent input) {
            this.at = at;
            this.target = target;
            this.weapon = weapon;
            this.input = input;
        }

        boolean hit(Snapshot s) {
            var r = s.report;
            return landed || s.tick == at + 1 && input.denyReason == null && weapon.disable() > 0
                    && r.attack == Snapshot.Outcome.EXECUTED && r.hitEntity && r.hitId == target
                    && r.selectedSlot == weapon.slot() && weapon.id().equals(r.selectedItem);
        }

        Feedback observe(Snapshot s) {
            if (feedback != Feedback.PENDING || s.tick <= at) return feedback;
            if (!hit(s)) return feedback = Feedback.FAILED;
            // 命中回报只保留一拍。丢失画面后仍知道斧打中了谁，却不能靠后来放下的盾补认。
            landed = true;
            var t = s.target();
            if (t == null || t.id != target || !t.visible || t.shieldFrame == Long.MIN_VALUE)
                return feedback = Feedback.UNKNOWN;
            if (t.shieldFrame <= at) {
                if (!t.raising) feedback = Feedback.FAILED;
                return feedback;
            }
            if (t.raising || s.tick - t.viewDelay > at && t.blocking) return feedback = Feedback.FAILED;
            return feedback = Feedback.BROKEN;
        }
    }

    /** 本兵这一档的参数；档表是 null 的档没有下一 tick 出锤 */
    private static ProfParams params(HabitView h) {
        var def = ContentRegistry.get().skill("stunSlam");
        if (io.github.noncontextual.playerecho.brain.data.Perfect.on(h)) return new Perfect(def.json.getAsJsonObject("perfect"));
        return def.tier(String.valueOf(Proficiency.optionTier(h, "stunSlam")));
    }

    /** 斧击之后第几 tick 出锤：按 nextTick 掷中 = 1（原版下限：斧击当 tick 盾进冷却，下一 tick 锤照全额结算），否则抽 axeBreak.g、至少 2 */
    public static int gap(HabitView h, ProfParams maceTier, Rng rng) {
        ProfParams p = params(h);
        double next = p == null ? 0 : p.need("nextTick");
        if (next >= 1 || next > 0 && rng.nextDouble() < next) return 1;
        return Math.max(2, MaceKit.drawInt(maceTier, "axeBreak.g", rng, 3));
    }

    /** 完全体那一段（stunSlam.json 的 perfect，只有数值键） */
    private record Perfect(JsonObject o) implements ProfParams {
        @Override
        public int tier() {
            return 3;
        }

        @Override
        public String method() {
            return null;
        }

        @Override
        public io.github.noncontextual.playerecho.brain.core.Dist dist(String key) {
            return o.has(key) ? new io.github.noncontextual.playerecho.brain.core.Dist.Fixed(o.get(key).getAsDouble()) : null;
        }

        @Override
        public double num(String key, double fallback) {
            return o.has(key) ? o.get(key).getAsDouble() : fallback;
        }
    }
}
