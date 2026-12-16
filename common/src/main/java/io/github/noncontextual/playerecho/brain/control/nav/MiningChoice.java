package io.github.noncontextual.playerecho.brain.control.nav;

import java.util.function.IntToDoubleFunction;

/** 比较挖完一格的总耗时；同耗时不换工具，背包候选包含取物开销。 */
public final class MiningChoice {
    public record Choice(int slot, int ticks) {}

    private MiningChoice() {}

    public static Choice best(int selected, int slots, int fetchTicks, IntToDoubleFunction progress) {
        int best = selected >= 0 && selected < slots ? selected : -1;
        int ticks = best < 0 ? Integer.MAX_VALUE : cost(progress.applyAsDouble(best), best >= 9 ? fetchTicks : 0);
        for (int i = 0; i < slots; i++) {
            int candidate = cost(progress.applyAsDouble(i), i >= 9 ? fetchTicks : 0);
            if (candidate < ticks) { best = i; ticks = candidate; }
        }
        return new Choice(ticks == Integer.MAX_VALUE ? -1 : best, ticks);
    }

    /**
     * 挖之前先把对的工具拿到手（E1，作者 11-08「挖之前先把对的工具拿到手」「潜影盒我看也经常不拿镐子挖掉」）：所有挖方块的路（寻路挖开、卡住挖出 / 兜底、砍网、
     * 敲补给盒）共用这一条。背包主区那件算上取物时长仍更快（packFaster）、等的时间还没到 {@link #waitLimit} 时不按左键；到了就照快捷栏最快的挖（取不上来时不卡死）
     */
    public static boolean waitForTool(boolean packFaster, int waited, int fetchTicks) {
        return packFaster && waited <= waitLimit(fetchTicks);
    }

    /** 等取工具最多几 tick：3 次取物时长 + 20（取物原子一笔是开背包 + 换 + 关，被别的背包事务挤一次也够） */
    public static int waitLimit(int fetchTicks) {
        return 3 * fetchTicks + 20;
    }

    private static int cost(double progress, int fetch) {
        if (!Double.isFinite(progress) || progress <= 0) return Integer.MAX_VALUE;
        double ticks = Math.ceil(1 / progress) + fetch;
        return ticks >= Integer.MAX_VALUE ? Integer.MAX_VALUE : Math.max(1, (int) ticks);
    }
}
