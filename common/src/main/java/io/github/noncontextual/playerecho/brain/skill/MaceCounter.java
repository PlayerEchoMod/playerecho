package io.github.noncontextual.playerecho.brain.skill;

import io.github.noncontextual.playerecho.brain.core.MotionPath;
import io.github.noncontextual.playerecho.brain.core.DiveForecast;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;

/** COMPOSE1227 */
public interface MaceCounter {
    /** 自己的空战招已经离地：不抢它的手 */
    boolean flying();

    default boolean committedThrow() { return false; }

    @FunctionalInterface
    interface Path {
        MotionPath apply(MotionPath motion, int late);
    }

    record Rise(int equipAt, Path first, Path other) {
        // CONTACT1228
        public static double exposure(Snapshot s, Rise rise, double ticks) {
            if (s.threats.isEmpty()) return 0;
            int horizon = Math.clamp((int) Math.ceil(ticks), 0, DiveForecast.HORIZON);
            MotionPath still = null, a = null, b = null;
            double worst = 0;
            for (var v : s.threats) {
                if (!DiveForecast.armed(v)) continue;
                if (still == null) {
                    still = new MotionPath(s, horizon).finish();
                    a = rise == null ? still : rise.first.apply(new MotionPath(s, horizon), 0).finish();
                    if (rise != null && rise.other != null) b = rise.other.apply(new MotionPath(s, horizon), 0).finish();
                }
                var incoming = DiveForecast.incoming(s, v, v.observedFall);
                double risk = incoming.exposure(v, a, still);
                if (b != null) risk = (risk + incoming.exposure(v, b, still)) / 2;
                worst = Math.max(worst, v.maceChance * risk);
            }
            return worst;
        }

        public static Rise impulse(int delay, Vec3 at, Vec3 velocity, Vec3 other) {
            return new Rise(Integer.MAX_VALUE, (m, lag) -> m.impulse(delay + lag, at, velocity),
                    other == null ? null : (m, lag) -> m.impulse(delay + lag, at, other));
        }
    }

    interface Offers {
        void offer(Skill skill, double worth, Rise rise);
    }

    double climbs(SkillContext c, Offers offers);

    ActionPool.Winner intercept(SkillContext c, int id);

    void request(long now, int id, Skill skill);

    /** 躲完了，立刻重新选招 */
    void over();

    MaceCounter NONE = new MaceCounter() {
        public boolean flying() { return false; }
        public double climbs(SkillContext c, Offers offers) { return 0; }
        public ActionPool.Winner intercept(SkillContext c, int id) { return null; }
        public void request(long now, int id, Skill skill) {}
        public void over() {}
    };
}
