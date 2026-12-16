package io.github.noncontextual.playerecho.boot.fabric;

import io.github.noncontextual.playerecho.dev.TickProf;
import io.github.noncontextual.playerecho.dev.TickProfEvents;
import io.github.noncontextual.playerecho.platform.fabric.FabricHooks;
import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;

/**
 * 整 tick 画像给别的 mod 的 tick 回调计时（tick_profile.md §2.4，开发诊断）：把 Fabric 四个服务端 tick 事件里已登记的监听器原地换成计时包装
 * （顺序、调用次数、异常都不变）。本 mod 的监听器在 Hooks 里计时，这里跳过 FabricHooks 的桥
 */
final class FabricTickProfEvents {
    private FabricTickProfEvents() {}

    static void wrap() throws ReflectiveOperationException {
        wrap(ServerTickEvents.START_SERVER_TICK, "start", (l, id) -> l instanceof SS ? null : new SS(l, id));
        wrap(ServerTickEvents.END_SERVER_TICK, "end", (l, id) -> l instanceof ES ? null : new ES(l, id));
        wrap(ServerTickEvents.START_WORLD_TICK, "wstart", (l, id) -> l instanceof SW ? null : new SW(l, id));
        wrap(ServerTickEvents.END_WORLD_TICK, "wend", (l, id) -> l instanceof EW ? null : new EW(l, id));
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static <T> void wrap(Event<T> event, String kind, BiFunction<T, Integer, T> make) throws ReflectiveOperationException {
        Class<?> c = event.getClass();
        Field sorted = c.getDeclaredField("sortedPhases");
        sorted.setAccessible(true);
        Method rebuild = c.getDeclaredMethod("rebuildInvoker", int.class);
        rebuild.setAccessible(true);
        Field handlers = c.getDeclaredField("handlers");
        handlers.setAccessible(true);
        Object lock = field(c, "lock").get(event);
        synchronized (lock) {
            Map<String, Integer> seen = new HashMap<>();
            for (Object phase : (List<Object>) sorted.get(event)) {
                Field lf = phase.getClass().getDeclaredField("listeners");
                lf.setAccessible(true);
                T[] ls = (T[]) lf.get(phase);
                for (int i = 0; i < ls.length; i++) {
                    String owner = TickProfEvents.owner(ls[i]);
                    if (owner.equals(FabricHooks.class.getSimpleName())) continue;
                    T w = make.apply(ls[i], -1);
                    if (w == null) continue;
                    ls[i] = make.apply(ls[i], TickProfEvents.label(kind, owner, seen));
                }
            }
            rebuild.invoke(event, ((Object[]) handlers.get(event)).length);
        }
    }

    private static Field field(Class<?> c, String n) throws NoSuchFieldException {
        Field f = c.getDeclaredField(n);
        f.setAccessible(true);
        return f;
    }

    private record SS(ServerTickEvents.StartTick d, int id) implements ServerTickEvents.StartTick {
        @Override
        public void onStartTick(MinecraftServer s) {
            if (!TickProfEvents.on()) {
                d.onStartTick(s);
                return;
            }
            long t = System.nanoTime();
            try {
                d.onStartTick(s);
            } finally {
                TickProfEvents.done(id, TickProf.START_CB, t);
            }
        }
    }

    private record ES(ServerTickEvents.EndTick d, int id) implements ServerTickEvents.EndTick {
        @Override
        public void onEndTick(MinecraftServer s) {
            if (!TickProfEvents.on()) {
                d.onEndTick(s);
                return;
            }
            long t = System.nanoTime();
            try {
                d.onEndTick(s);
            } finally {
                TickProfEvents.done(id, TickProf.END_CB, t);
            }
        }
    }

    private record SW(ServerTickEvents.StartWorldTick d, int id) implements ServerTickEvents.StartWorldTick {
        @Override
        public void onStartTick(ServerLevel w) {
            if (!TickProfEvents.on()) {
                d.onStartTick(w);
                return;
            }
            long t = System.nanoTime();
            try {
                d.onStartTick(w);
            } finally {
                TickProfEvents.done(id, TickProf.WORLD_CB, t);
            }
        }
    }

    private record EW(ServerTickEvents.EndWorldTick d, int id) implements ServerTickEvents.EndWorldTick {
        @Override
        public void onEndTick(ServerLevel w) {
            if (!TickProfEvents.on()) {
                d.onEndTick(w);
                return;
            }
            long t = System.nanoTime();
            try {
                d.onEndTick(w);
            } finally {
                TickProfEvents.done(id, TickProf.WORLD_CB, t);
            }
        }
    }
}
