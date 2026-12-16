package io.github.noncontextual.playerecho.brain.core;

/** 真人输入通道（docs/SKILLS.md §5.1）；移动拆成四个，侧移和起跳、W-tap 和疾跑不会互相顶掉 */
public enum Channel {
    MOVE_PLANAR, JUMP, SPRINT, SNEAK, LOOK, HOTBAR, MOUSE_L, MOUSE_R
}
