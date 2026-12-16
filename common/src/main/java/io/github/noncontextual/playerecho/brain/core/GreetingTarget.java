package io.github.noncontextual.playerecho.brain.core;

/** Selects one visible army bot in the leader's forward cone; no world access or random draws. */
public final class GreetingTarget {
    public static final int RECENT = 8;
    public static final int REACTION_MIN = 4, REACTION_MAX = 10, HOLD_MIN = 4, HOLD_MAX = 8, COOLDOWN = 40;
    private static final double CONE = Math.cos(Math.PI / 6);
    public record Candidate(int id, String world, String faction, Vec3 center, boolean ordinaryBot, boolean visible) {}
    public record Event(long sequence, long at, int target) {}
    private GreetingTarget() {}

    /** Selection must outlive late LOD delivery, the longest reaction, and the final native release. */
    public static boolean needsObservation(long tick, boolean down, boolean wasDown, Event event) {
        long age = tick - event.at();
        return down || wasDown || event.target() >= 0 && event.at() != Long.MIN_VALUE && tick >= event.at() && age >= 0
                && age <= RECENT + REACTION_MAX + HOLD_MAX + 1;
    }

    public static int nearest(String world, String faction, Vec3 center, Vec3 forward, Iterable<Candidate> candidates) {
        if (world == null || faction == null) return -1;
        double heading = forward.horizontalLength();
        if (heading < 1.0e-8) return -1;
        int best = -1; double distance = Double.POSITIVE_INFINITY;
        for (Candidate candidate : candidates) {
            if (!candidate.ordinaryBot() || !candidate.visible() || !world.equals(candidate.world()) || !faction.equals(candidate.faction())) continue;
            Vec3 delta = candidate.center().sub(center);
            double d = delta.x() * delta.x() + delta.y() * delta.y() + delta.z() * delta.z(), horizontal = delta.horizontalLength();
            if (!Double.isFinite(d) || d < 1 || d > 9 || horizontal < 1.0e-8
                    || (delta.x() * forward.x() + delta.z() * forward.z()) / (horizontal * heading) < CONE) continue;
            if (d < distance || d == distance && candidate.id() < best) { distance = d; best = candidate.id(); }
        }
        return best;
    }

    /** A gesture must start and finish while continuously addressed to the same bot. */
    public static final class Observer {
        private long last = Long.MIN_VALUE, sequence, at = Long.MIN_VALUE;
        private boolean down;
        private int armed = -1, target = -1;

        public Event observe(long tick, int selected, boolean crouching) {
            if (tick == last) return event();
            boolean continuous = last != Long.MIN_VALUE && tick > last && tick - last <= RECENT;
            if (!continuous) { armed = target = -1; at = Long.MIN_VALUE; }
            else if (!down && crouching) armed = selected;
            else if (crouching && selected != armed) armed = -1;
            else if (down && !crouching) {
                if (armed >= 0 && selected == armed) { target = armed; at = tick; sequence++; }
                armed = -1;
            }
            last = tick; down = crouching;
            return event();
        }

        public Event event() { return new Event(sequence, at, target); }
    }
}
