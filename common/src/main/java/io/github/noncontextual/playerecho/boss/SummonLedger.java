package io.github.noncontextual.playerecho.boss;

import io.github.noncontextual.playerecho.unit.Position;

import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.StagedBots;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

final class SummonLedger {
    static final String TIMEOUT = "超时";

    private static final class Bot {
        final String kind, life;
        final int index;
        final boolean remnant;
        boolean staged, arrived;

        Bot(String kind, int index, String life, boolean remnant) {
            this.index = index;
            this.kind = kind;
            this.life = life;
            this.remnant = remnant;
        }
    }

    private static final Map<String, BossSummons.Instance> BY_LIFE = new java.util.HashMap<>();
    private static final Map<UUID, BossSummons.Instance> BY_LEADER = new java.util.HashMap<>();
    private BossSummons.Instance deployment;

    static BossSummons.Instance commander(UUID id) {
        return BY_LEADER.get(id);
    }

    static BossSummons.Instance deployment(String life) {
        return BY_LIFE.get(life);
    }

    void bind(BossSummons.Instance instance) {
        deployment = instance;
        if (instance.spec.spawnLeader()) BY_LEADER.put(instance.id, instance);
        for (Bot bot : bots.values()) if (bot.life != null) BY_LIFE.put(bot.life, instance);
    }

    void unbind() {
        if (deployment == null) return;
        for (Bot bot : bots.values()) if (bot.life != null) BY_LIFE.remove(bot.life, deployment);
        BY_LEADER.remove(deployment.id, deployment);
        deployment = null;
    }

    private void register(String name, Bot bot) {
        var previous = bots.put(name.toLowerCase(Locale.ROOT), bot);
        if (deployment == null) return;
        if (previous != null && previous.life != null) BY_LIFE.remove(previous.life, deployment);
        if (bot.life != null) BY_LIFE.put(bot.life, deployment);
    }

    private final String squad;
    private final UUID requester;
    private final int squadNumber;
    private final int planned;
    private final Map<String, Bot> bots = new LinkedHashMap<>();
    private final Map<String, Integer> reasons = new LinkedHashMap<>();
    private boolean reported;
    private final java.util.function.Function<String, String> life;

    SummonLedger(String squad, UUID requester, int planned) {
        this(squad, requester, 1, planned);
    }

    SummonLedger(String squad, UUID requester, int squadNumber, int planned) {
        this(squad, requester, squadNumber, planned, StagedBots::life);
    }

    SummonLedger(String squad, UUID requester, int squadNumber, int planned, java.util.function.Function<String, String> life) {
        this.life = life;
        this.squad = squad;
        this.squadNumber = squadNumber;
        this.requester = requester;
        this.planned = planned;
    }

    int group() { return squadNumber; }

    record Slot(Position row, int index, String remnant) {}

    /** rows = 拆开后的行（Position.split）：在场部分与预备部分各自记账，同 rc.4 的主行与预备行 */
    static List<Slot> allocate(List<Position> rows, UUID owner,
                               Map<String, NullArmy.SummonMember> members, int capacity, int personal) {
        return allocate(rows, owner, members, capacity, personal, Map.of());
    }

    List<Slot> vacancies(List<Position> rows, UUID owner, int capacity, int personal) {
        var occupied = new LinkedHashMap<String, java.util.BitSet>();
        bots.forEach((name, bot) -> {
            if (owns(name)) occupied.computeIfAbsent(bot.kind, id -> new java.util.BitSet()).set(bot.index);
        });
        return allocate(rows, owner, Map.of(), capacity, personal, occupied);
    }

    private static List<Slot> allocate(List<Position> rows, UUID owner,
                                       Map<String, NullArmy.SummonMember> members, int capacity, int personal,
                                       Map<String, java.util.BitSet> occupied) {
        var slots = new ArrayList<Slot>();
        var used = new java.util.HashSet<String>();
        for (boolean reserve : List.of(false, true)) {
            for (var row : rows) {
                if (row.leads() || row.reserveOnly() != reserve || row.count() == 0) continue;
                String ref = row.bot();
                var filled = occupied.getOrDefault(row.id(), new java.util.BitSet());
                int index = io.github.noncontextual.playerecho.army.Reinforcement.credit(row, ref, owner, members,
                        used, filled, m -> !BY_LIFE.containsKey(m.life()), (i, name) -> slots.add(new Slot(row, i, name)));
                // 外援也占本次召唤名额，另受账号槽余量限制。接管残部不再扣名额。
                while (index < row.count() && capacity > 0 && (row.aux() == null || personal > 0)) {
                    slots.add(new Slot(row, index, null));
                    index = filled.nextClearBit(index + 1);
                    capacity--;
                    if (row.aux() != null) personal--;
                }
            }
        }
        return List.copyOf(slots);
    }

    void inherit(Slot slot) {
        String name = slot.remnant();
        register(name, new Bot(slot.row().id(), slot.index(), life.apply(name), true));
    }

    List<ServerPlayer> staged(MinecraftServer server, Map<String, Integer> wanted) {
        var names = LeaderArmy.claimHeld(wanted, bots.keySet(), (row, name) -> {
            if (!bots.get(name).kind.equals(row) || !owns(name)) return false;
            var player = server.getPlayerList().getPlayer(NullArmy.units().get(name).id);
            return player != null && player.isAlive();
        });
        return names.stream().map(name -> server.getPlayerList().getPlayer(NullArmy.units().get(name).id)).toList();
    }

    String row(String name) { return owns(name) ? bots.get(name.toLowerCase(Locale.ROOT)).kind : null; }

    boolean owns(String name) {
        Bot bot = bots.get(name.toLowerCase(Locale.ROOT));
        return bot != null && bot.life != null && bot.life.equals(life.apply(name));
    }

    List<String> names() {
        return bots.keySet().stream().filter(this::owns).toList();
    }

    /** 本实例这一行仍归它的人数（补齐时算抵扣） */
    int held(String row) {
        return (int) bots.entrySet().stream().filter(e -> e.getValue().kind.equals(row) && owns(e.getKey())).count();
    }

    Map<String, Integer> entrance(Map<String, Integer> wanted) {
        var left = new LinkedHashMap<>(wanted);
        bots.forEach((name, bot) -> {
            if (owns(name) && bot.remnant && bot.arrived) left.computeIfPresent(bot.kind, (key, n) -> Math.max(0, n - 1));
        });
        return left;
    }


    void accepted(String kind, int index, String name) {
        register(name, new Bot(kind, index, life.apply(name), false));
    }

    void missing(String member, String reason) {
        reasons.merge(reason, 1, Integer::sum);
        ModLog.LOG.warn("[summon] {} 编队 {} / {} 缺额：{}", squad, squadNumber, member, reason);
    }

    void disbanded(BotSpawning.Birth member) {
        BotSpawning.release(member);
        missing(member.name(), "已取消");
    }

    void observe() {
        if (reported) return;
        bots.forEach((name, bot) -> {
            var unit = NullArmy.units().get(name);
            if (unit == null || !unit.incarnation.equals(bot.life)) return;
            bot.staged |= !bot.remnant;
            bot.arrived |= !unit.command.held();
        });
    }

    void report(MinecraftServer server, ArrayDeque<BotSpawning.Birth> queue, Map<String, Integer> entrance, boolean allArrive) {
        if (reported) return;
        observe();
        while (!queue.isEmpty()) disbanded(queue.remove());
        var stillDue = new LinkedHashMap<>(entrance);
        bots.values().stream().filter(bot -> bot.arrived)
                .forEach(bot -> stillDue.computeIfPresent(bot.kind, (kind, n) -> Math.max(0, n - 1)));
        bots.forEach((name, bot) -> {
            if (!bot.remnant && !bot.staged) {
                if (stillDue.getOrDefault(bot.kind, 0) > 0) stillDue.computeIfPresent(bot.kind, (kind, n) -> n - 1);
                missing(bot.kind + " " + name, "待命" + TIMEOUT);
            }
        });
        bots.forEach((name, bot) -> {
            if (bot.arrived || !bot.remnant && !bot.staged) return;
            if (allArrive || stillDue.getOrDefault(bot.kind, 0) > 0) {
                stillDue.computeIfPresent(bot.kind, (kind, n) -> n - 1);
                missing(bot.kind + " " + name, "入场" + TIMEOUT);
            }
        });
        long staged = bots.values().stream().filter(bot -> bot.staged).count();
        long arrived = bots.values().stream().filter(bot -> bot.arrived).count();
        long remnants = bots.values().stream().filter(bot -> bot.remnant).count();
        int missing = reasons.values().stream().mapToInt(Integer::intValue).sum();
        String message = squad + " · 编队 " + squadNumber + "：计划 " + planned + "，待命成功 " + staged + "，到场 " + arrived
                + "，接管 " + remnants + "，缺额 " + missing + (reasons.isEmpty() ? "" : "（" + reasons + "）");
        ModLog.LOG.info("[summon] {}", message);
        var player = requester == null ? null : server.getPlayerList().getPlayer(requester);
        if (player != null) io.github.noncontextual.playerecho.army.LeaderNotify.actionBar(player, message);
        reported = true;
    }
}
