package io.github.noncontextual.playerecho.army;

import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.platform.Hooks;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 领袖命令的提示去处（leader_commands §9.1）：全部进动作栏（物品栏上方那一行，overlay）。同一 tick 的几条按玩家合并成一条（「；」连接，
 * 超长只留最后一条），一 tick 最多发一次；同一条内容 20 tick 内不重复发。所有领袖命令路径都经 actionBar 发提示
 */
public final class LeaderNotify {
    private LeaderNotify() {}

    public static final int MAX_CHARS = 40, REPEAT_GAP = 20;
    private static final Map<UUID, List<Component>> QUEUE = new LinkedHashMap<>();
    private static final Map<UUID, Object[]> LAST = new HashMap<>();

    public static void register() {
        Hooks.TICK_END.register(LeaderNotify::flush);
    }

    public static void actionBar(ServerPlayer p, String text) {
        if (text != null) actionBar(p, Component.literal(text));
    }

    public static void result(ServerPlayer p, boolean ok, String text) {
        if (text != null) actionBar(p, resultText(ok, text));
    }

    public static Component resultText(boolean ok, String text) {
        return Component.literal(text).withStyle(ok ? ChatFormatting.AQUA : ChatFormatting.GOLD);
    }

    public static void actionBar(ServerPlayer p, Component message) {
        if (p == null || message == null || message.getString().isEmpty()) return;
        QUEUE.computeIfAbsent(p.getUUID(), k -> new ArrayList<>()).add(message.copy());
    }

    public static List<String> pending(ServerPlayer p) {
        return QUEUE.getOrDefault(p.getUUID(), List.of()).stream().map(Component::getString).toList();
    }

    public static Component mergeMessages(List<Component> parts) {
        var merged = Component.empty();
        for (int i = 0; i < parts.size(); i++) {
            if (i > 0) merged.append("；");
            merged.append(parts.get(i));
        }
        return merged.getString().length() > MAX_CHARS && parts.size() > 1 ? parts.getLast() : merged;
    }

    private static void flush(MinecraftServer server) {
        BotUnit.flushCantReturnNotices(server, leader -> !pending(leader).isEmpty(), (unit, name) -> {
            var army = LeaderArmy.ofUnit(unit);
            return army.squads[army.squadOf(name.toLowerCase(java.util.Locale.ROOT))].label();
        }, LeaderNotify::actionBar);
        if (QUEUE.isEmpty()) return;
        long now = server.getTickCount();
        for (Map.Entry<UUID, List<Component>> e : QUEUE.entrySet()) {
            ServerPlayer p = server.getPlayerList().getPlayer(e.getKey());
            if (p == null) continue;
            Component message = mergeMessages(e.getValue());
            String t = message.getString();
            Object[] last = LAST.get(e.getKey());
            if (last != null && last[0].equals(t) && now - (Long) last[1] < REPEAT_GAP) continue;
            LAST.put(e.getKey(), new Object[]{t, now});
            p.displayClientMessage(message, true);
        }
        QUEUE.clear();
    }

    public static void clear() {
        QUEUE.clear();
        LAST.clear();
        BotUnit.clearCantReturnNotices();
    }
}
