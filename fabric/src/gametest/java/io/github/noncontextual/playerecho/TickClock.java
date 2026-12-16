package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.dev.PerfTicks;

import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.resources.Identifier;

/**
 * 负载测试的 tick 计时钩子：START 排在默认阶段之前、END 排在默认阶段之后（本模组兵的决策 PlayerEcho → BrainSystem.tick 在 END 默认阶段），同 PerfTicks.register。
 * 测试类在静态块里直接 register 时，Fabric 开发环境打乱模组初始化次序，计时的 END 可能早于大脑，量出的 ms/tick 不含兵决策（11-20，CityRouteGameTests 驱动同一个坑）
 */
final class TickClock {
    private TickClock() {}

    static final Identifier FIRST = Identifier.fromNamespaceAndPath("fakesoldiers-gametest", "tick_clock_first"), LAST = Identifier.fromNamespaceAndPath("fakesoldiers-gametest", "tick_clock_last");
    /** 经本类注册的 END 钩子跑时本 tick 大脑还没跑过的次数 / 跑过的次数（city_route_timer_order 读） */
    static int endBeforeBrain, endCalls;
    private static long brainAtStart;

    static {
        ServerTickEvents.START_SERVER_TICK.addPhaseOrdering(FIRST, Event.DEFAULT_PHASE);
        ServerTickEvents.END_SERVER_TICK.addPhaseOrdering(Event.DEFAULT_PHASE, LAST);
        ServerTickEvents.START_SERVER_TICK.register(FIRST, s -> brainAtStart = PerfTicks.brainNanos);
    }

    static void start(ServerTickEvents.StartTick l) {
        ServerTickEvents.START_SERVER_TICK.register(FIRST, l);
    }

    static void end(ServerTickEvents.EndTick l) {
        ServerTickEvents.END_SERVER_TICK.register(LAST, s -> {
            endCalls++;
            if (PerfTicks.brainNanos == brainAtStart) endBeforeBrain++;
            l.onEndTick(s);
        });
    }
}
