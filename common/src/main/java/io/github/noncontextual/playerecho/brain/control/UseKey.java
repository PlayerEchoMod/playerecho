package io.github.noncontextual.playerecho.brain.control;

/**
 * 右键的按下与按住（1.21.11 MinecraftClient.handleInputEvents / doItemUse）。
 * 每次按下（wasPressed）都调一次 doItemUse，同一 tick 按几次就用几次，不看 itemUseCooldown；
 * doItemUse 把 itemUseCooldown 设成 4。按住不放时只有 itemUseCooldown 归零且没在用物品才自动再用一次。
 * itemUseCooldown 在 tick 开头、handleInputEvents 之前减 1。
 */
public final class UseKey {
    public static final int COOLDOWN = 4;

    private int cooldown;

    public int cooldown() {
        return cooldown;
    }

    /** MinecraftClient.tick 开头 */
    public void tick() {
        if (cooldown > 0) cooldown--;
    }

    /** 每次 doItemUse（按下或按住的自动重复） */
    public void used() {
        cooldown = COOLDOWN;
    }

    /** handleInputEvents 按下循环之后：按住右键是否在这一 tick 自动再用一次；usingNow 是此刻（按下处理完之后）的状态 */
    public boolean repeats(boolean held, boolean usingNow) {
        return held && cooldown == 0 && !usingNow;
    }
}
