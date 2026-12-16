package io.github.noncontextual.playerecho.brain.core;

import java.util.Set;

/** 已选的跨沟落点区（o11_decision_registry #43）。 */
public record PearlLanding(long revision, String dimension, Vec3 feet, double radius, double heightTolerance,
                           Set<Cell> bank) {
    public record Cell(int x, int z) {}

    public enum Method { DIRECT, WIND_THEN_PEARL }

    public PearlLanding {
        bank = Set.copyOf(bank);
    }

    public PearlLanding(long revision, String dimension, Vec3 feet, double radius, double heightTolerance) {
        this(revision, dimension, feet, radius, heightTolerance, Set.of());
    }

    public boolean coversFootprint(Vec3 p) {
        return coversFootprint(p, 0);
    }

    public boolean coversFootprint(Vec3 p, double extra) {
        if (bank.isEmpty()) return contains(p) && p.sub(feet).horizontalLength() + extra <= radius;
        if (p == null || Math.abs(p.y() - feet.y()) > heightTolerance) return false;
        for (int x = (int) Math.floor(p.x() - .3 - extra); x <= (int) Math.floor(p.x() + .3 + extra); x++)
            for (int z = (int) Math.floor(p.z() - .3 - extra); z <= (int) Math.floor(p.z() + .3 + extra); z++)
                if (!bank.contains(new Cell(x, z))) return false;
        return true;
    }

    public boolean contains(Vec3 p) {
        return p != null && Math.abs(p.y() - feet.y()) <= heightTolerance
                && Math.hypot(p.x() - feet.x(), p.z() - feet.z()) <= radius;
    }
}
