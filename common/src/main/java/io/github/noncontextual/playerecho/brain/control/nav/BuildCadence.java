package io.github.noncontextual.playerecho.brain.control.nav;

/** 每隔一次落地略停；只推迟下一跳，不在空中松掉放块动作。 */
public final class BuildCadence {
    private final int rest;
    private boolean wasGround = true, alternate;
    private int until = Integer.MIN_VALUE, last = Integer.MIN_VALUE;

    public BuildCadence(int rest) {
        this.rest = Math.max(0, Math.min(24, rest));
    }

    public boolean pause(boolean grounded, int now) {
        if ((long) now - last > 5) { wasGround = grounded; until = Integer.MIN_VALUE; }
        if (grounded && !wasGround) {
            alternate = !alternate;
            if (alternate) until = now + rest;
        }
        wasGround = grounded;
        last = now;
        return grounded && now < until;
    }
}
