package io.github.noncontextual.playerecho.dev;

import io.github.noncontextual.playerecho.input.InputSession;

import io.github.noncontextual.playerecho.brain.core.ModLog;

import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.skill.mobility.Descend;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Supplier;
import net.minecraft.server.level.ServerPlayer;

/** Descend 的记录（docs/DESCEND.md）：debug 时逐条打 [descend] 日志；每次下完记一条，GameTest 读 */
public final class DescendLog implements Descend.Listener {
    public record Entry(String bot, Descend.Method method, int tier, Descend.Outcome outcome, double hpLoss, long ticks, long tick) {}

    public static final List<Entry> ENTRIES = new ArrayList<>();
    /** 事件（选做法、放水点击、自救选择…），GameTest 读（AC-FALL-4..6）：兵名 + 事件文字 */
    public record Event(String bot, String what, long tick) {}

    public static final List<Event> EVENTS = new ArrayList<>();
    private final Supplier<ServerPlayer> player;
    private int tier;

    DescendLog(Supplier<ServerPlayer> player) {
        this.player = player;
    }

    private String name() {
        ServerPlayer p = player.get();
        return p == null ? "?" : p.getName().getString();
    }

    @Override
    public void started(Descend.Method m, int tier, Snapshot s) {
        this.tier = tier;
        if (InputSession.debug) {
            ModLog.LOG.info("[descend] {} start {} tier {} y={} hp={} exit={} pearl={}", name(), m.key(), tier, fmt(s.self.pos.y()),
                    fmt(s.self.hp + s.self.absorption), s.descend.hasExit, s.descend.hasPearl);
        }
    }

    @Override
    public void finished(Descend.Method m, Descend.Outcome o, double hpLoss, long ticks, Snapshot s) {
        ENTRIES.add(new Entry(name(), m, tier, o, hpLoss, ticks, s.tick));
        if (ENTRIES.size() > 10_000) ENTRIES.remove(0);
        if (InputSession.debug) {
            ModLog.LOG.info("[descend] {} end {} tier {} {} hpLoss={} ticks={} y={}", name(), m.key(), tier, o, fmt(hpLoss), ticks,
                    fmt(s.self.pos.y()));
        }
    }

    @Override
    public void event(String what, Snapshot s) {
        EVENTS.add(new Event(name(), what, s.tick));
        if (EVENTS.size() > 10_000) EVENTS.remove(0);
        if (InputSession.debug) {
            ModLog.LOG.info("[descend] {} {} y={} vy={} ground={}", name(), what, fmt(s.self.pos.y()), fmt(s.self.vel.y()), fmt(s.descend.groundY));
        }
    }

    private static String fmt(double v) {
        return String.format(Locale.ROOT, "%.2f", v);
    }

    /** 停服与 GameTest 之间清（RuntimeState，AG1128 R6 S-T1） */
    public static void clear() {
        ENTRIES.clear();
    }
}
