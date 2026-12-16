package io.github.noncontextual.playerecho.brain.core;

/** MOVE_PLANAR 的取值：forward −1/0/1 = S/不按/W，strafe −1/0/1 = D/不按/A（与 BotInput 同号） */
public record Move(int forward, int strafe) {
    public static final Move NONE = new Move(0, 0);

    public Move {
        if (forward < -1 || forward > 1 || strafe < -1 || strafe > 1)
            throw new IllegalArgumentException("move " + forward + " " + strafe);
    }
}
