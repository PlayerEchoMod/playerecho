package io.github.noncontextual.playerecho.brain.control;

/**
 * 快捷栏 9 格各自最近一次「使用」的 tick（hotbar_lru_1207 §3 a）：取物换下哪一格按它排（{@link LoadoutPlan#target}，最久没用的先换）。
 * 每兵一份，Brain 持有、只在 {@link #update} 写（C4）。使用 = 选中格本 tick 授予了按键（攻击 / 右键 / 蓄力 / 进食）；或这一格换进了别的东西
 * （取物、整理、捡到，刚放进来的不马上被换掉）。只被选中、没有动作不算。不进 Snapshot：是大脑自己的记忆，不是感知。
 */
public final class HotbarRecency {
    private final long[] last = new long[9];
    private final String[] prev = new String[9];
    /** 正在跑技能的那名兵的记录（Brain 跑技能时设、finally 清）：技能里建的取物（Fetch.toHotbar → LoadoutPlan.Inv.of）读它；宿主线程外为 null */
    private static HotbarRecency active;

    /** 每个决策 tick 仲裁之后：kinds = 快照 mainKinds；pressed = 本 tick 授予了按键的快捷栏格（−1 = 没有） */
    public void update(long tick, String[] kinds, int pressed) {
        for (int h = 0; h < 9; h++) {
            String k = kinds[h];
            if (k != null && !k.equals(prev[h])) last[h] = tick;
            prev[h] = k;
        }
        if (pressed >= 0 && pressed < 9) last[pressed] = tick;
    }

    public long last(int slot) {
        return last[slot];
    }

    public static void activate(HotbarRecency r) {
        active = r;
    }

    public static HotbarRecency active() {
        return active;
    }
}
