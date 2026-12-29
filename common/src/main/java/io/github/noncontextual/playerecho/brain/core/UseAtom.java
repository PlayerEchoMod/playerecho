package io.github.noncontextual.playerecho.brain.core;

/** COMPOSE1227 */
public final class UseAtom {
    private UseAtom() {}

    public static Intent click(IntentOwner owner) {
        return click(Intent.of(owner));
    }

    public static Intent click(Intent request) {
        return request.put(Channel.MOUSE_R, Button.CLICK);
    }

    public static Intent hold(IntentOwner owner) {
        return Intent.of(owner).put(Channel.MOUSE_R, Button.HOLD);
    }

    public static Intent release(IntentOwner owner) {
        return Intent.of(owner).put(Channel.MOUSE_R, Button.RELEASE);
    }
}
