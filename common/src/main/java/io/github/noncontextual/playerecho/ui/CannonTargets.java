package io.github.noncontextual.playerecho.ui;

import io.github.noncontextual.playerecho.unit.UnitSpec;

import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.unit.BotUnit;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** WCTARGET1213：凋零轨道炮可选的 Boss、具名 Bot 与独立 Bot（design/wither_cannon.md §1） */
public final class CannonTargets {
    private CannonTargets() {}

    public enum Group {
        BOSS("Boss"), NAMED("具名 Bot"), STANDALONE("独立 Bot");

        public final String label;

        Group(String label) {
            this.label = label;
        }
    }

    public record Target(ServerPlayer body, Group group) {}

    public static Group groupOf(BotUnit u) {
        if (u.standalone()) return Group.STANDALONE;
        if (!u.spec.placement().troop() && (u.spec.placement().account() != null || u.spec.name() != null)) return Group.NAMED;
        LeaderArmy army = LeaderArmy.ofUnit(u);
        return army != null && u.id.equals(army.leader) ? Group.NAMED : null;
    }

    public static List<Target> list(MinecraftServer server, Collection<UUID> bosses, Collection<BotUnit> units) {
        Map<UUID, Target> out = new LinkedHashMap<>();
        for (UUID id : bosses) add(out, server, id, Group.BOSS);
        for (BotUnit u : units) {
            Group g = groupOf(u);
            if (g != null) add(out, server, u.id, g);
        }
        List<Target> sorted = new ArrayList<>(out.values());
        sorted.sort(Comparator.comparing((Target t) -> t.group()).thenComparing(t -> t.body().getName().getString(), String.CASE_INSENSITIVE_ORDER));
        return sorted;
    }

    private static void add(Map<UUID, Target> out, MinecraftServer server, UUID id, Group g) {
        if (out.containsKey(id)) return;
        ServerPlayer body = server.getPlayerList().getPlayer(id);
        if (body != null && body.isAlive()) out.put(id, new Target(body, g));
    }

    static List<Target> live(MinecraftServer server) {
        return list(server, io.github.noncontextual.playerecho.boss.BossSummons.leaderIds(), NullArmy.soldiers());
    }
}
