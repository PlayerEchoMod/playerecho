package io.github.noncontextual.playerecho.brain.core;

/** COMPOSE1227 */
public final class AttackAtom {
    private AttackAtom() {}

    public static Intent click(IntentOwner owner) {
        return click(owner, Button.CLICK);
    }

    public static Intent click(Intent request) {
        return request.put(Channel.MOUSE_L, Button.CLICK);
    }

    public static Intent click(IntentOwner owner, Object button) {
        return Intent.of(owner).put(Channel.MOUSE_L, button);
    }

    public static Intent hold(IntentOwner owner) {
        return Intent.of(owner).put(Channel.MOUSE_L, Button.HOLD);
    }

    public static Intent release(IntentOwner owner) {
        return Intent.of(owner).put(Channel.MOUSE_L, Button.RELEASE);
    }
}
