package io.github.noncontextual.playerecho.unit;

/** COVERED1226 */
final class Glance {
    private static final int AFTER = 15, TICKS = 8, LABEL_RECENT = 60;
    private int since, until = Integer.MIN_VALUE, labelAt = Integer.MIN_VALUE / 2;

    void reset(int now) {
        since = now;
        until = Integer.MIN_VALUE;
        labelAt = Integer.MIN_VALUE / 2;
    }

    void label(int now) {
        labelAt = now;
    }

    void screen(boolean on, int now) {
        if (on) since = now;
    }

    boolean lost(int now) {
        return now - since >= AFTER;
    }

    /** 边走边看：刚才还靠名牌跟着的目标离开屏幕久了，停下转头看几 tick */
    boolean back(boolean on, int now, boolean digging) {
        boolean follow = !on && now - labelAt <= LABEL_RECENT;
        if (now < until && follow && !digging) return true; // W3 R3 L5 A
        until = Integer.MIN_VALUE;
        if (follow && lost(now)) {
            until = now + TICKS;
            since = now;
        }
        return false;
    }
}
