package io.github.noncontextual.playerecho.move;

/**
 * 按兵名错峰的周期节拍（每兵一份）：过了节拍的第一次调用就算到点，用掉后排到下一个节拍。宿主不是每 tick 都调（LOD / 分档按 Brain.phase
 * 每 2–4 tick 决策一次），只认「恰好落在节拍上」时名字哈希与相位对不上的兵永远轮不到（11-21：TravelIntent 决策六项走路不飞、route-shadow 只采到约 1/4 的兵）
 */
final class NameBeat {
    private final int period;
    private long next = Long.MIN_VALUE;

    NameBeat(int period) {
        this.period = period;
    }

    /** 到点了（不消耗；第一次调用时排到 tick 起的第一个节拍） */
    boolean due(String name, long tick) {
        if (next == Long.MIN_VALUE) next = tick + Math.floorMod(-(tick + name.hashCode()), (long) period);
        return tick >= next;
    }

    /** 这次用掉，排到 tick 之后的下一个节拍 */
    void used(String name, long tick) {
        next = tick + period - Math.floorMod(tick + name.hashCode(), (long) period);
    }
}
