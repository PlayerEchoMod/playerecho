package io.github.noncontextual.playerecho.kits;

/** 被动行为（Survival）优先在下面的固定格子取用，不在就按类型找快捷栏。 */
public final class NullKits {
    public static final int APPLE_SLOT = 2;
    public static final int TOTEM_SLOT = 3;
    public static final int BLOCK_SLOT = io.github.noncontextual.playerecho.brain.control.HotbarLayout.DEFAULT_BLOCK_SLOT;
    public static final int FOOD_SLOT = 8;

    private NullKits() {}
}
