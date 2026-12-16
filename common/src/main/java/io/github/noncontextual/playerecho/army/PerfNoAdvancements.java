package io.github.noncontextual.playerecho.army;

import io.github.noncontextual.playerecho.brain.core.SwitchRegistry;
import net.minecraft.server.level.ServerPlayer;

/**
 * perf_1106 P3c：兵不记成就、不发成就消息（-Dplayerecho.perfNoAdvancements，默认开；作者 11-06 夜）。判据 PerfNoTrack.ourSoldier（与 P3b 定位栏同一个）。
 * 兵的 PlayerAdvancementTracker 不读存档、不登记任何条件（PlayerAdvancementTrackerMixin.load），于是原版每次 Criterion.trigger 查到空集合就返回；
 * 不存盘（world/advancements 里没有兵的 json）、不发进度包、grant / revoke 一律不生效（含 /advancement 命令，聊天栏不会有兵的「取得进度」）。
 * 开关在兵的 tracker 建立（进服）与 /reload 时读；运行中改开关只影响之后进服的兵。
 */
public final class PerfNoAdvancements {
    public static boolean on = PerfNoTrack.enabled(SwitchRegistry.property("playerecho.perfNoAdvancements"));

    private PerfNoAdvancements() {}

    public static boolean skip(ServerPlayer p) {
        return on && p != null && PerfNoTrack.ourSoldier(p);
    }
}
