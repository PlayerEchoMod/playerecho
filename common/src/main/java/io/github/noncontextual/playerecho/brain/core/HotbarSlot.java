package io.github.noncontextual.playerecho.brain.core;

/** HOTBAR 通道的取值：按数字键选第 slot 格（0–8），空闲时滚快捷栏、换空手用（docs/SKILLS.md §4.7 Idle）；lock = 选中后锁住选格（SHORT1211 §3） */
public record HotbarSlot(int slot, boolean lock) {
    public static final String SWAP_HANDS = "F";
    public HotbarSlot(int slot) { this(slot, false); }
    public static HotbarSlot locked(int slot) { return new HotbarSlot(slot, true); }
    @Override public String toString() { return lock ? "HotbarSlot[slot=" + slot + ", lock]" : "HotbarSlot[slot=" + slot + "]"; }
}
