package io.github.noncontextual.playerecho.brain.core;

/**
 * HOTBAR 通道的取值之一：drop 原子的快捷栏那一半（first_principles_1104 S3-2 D6，atoms_framework §3）——数字键选 slot 格、同一 tick 按 Ctrl-Q 丢整组。
 * 背包格（9–35）的丢走 InvTxn + InvOp.throwStack。交一次按一次（不是"按住"）；效果由 DropAtom 看掉落物确认
 */
public record DropKey(int slot) {}
