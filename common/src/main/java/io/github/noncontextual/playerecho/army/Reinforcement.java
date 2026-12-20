package io.github.noncontextual.playerecho.army;

import io.github.noncontextual.playerecho.deploy.DeploymentReservations;
import io.github.noncontextual.playerecho.deploy.GateWave;
import io.github.noncontextual.playerecho.deploy.Staging;
import io.github.noncontextual.playerecho.deploy.StrikeSettings;
import io.github.noncontextual.playerecho.unit.Placement;
import io.github.noncontextual.playerecho.unit.Position;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** The plan contains only vacancies. A null source needs a new life. */
public final class Reinforcement {
    private Reinforcement() {}

    public record Step(int squad, Position row, int index, String source, String life) {
        UUID owner(LeaderArmy army) { return army.squads[squad].template.owner(); }
        public String key() { return squad + "/" + row.id(); }
        public Position draft(int count) { return new Position(key(), row.value()).count(count); }

        String label(UUID owner) {
            var bot = Players.bot(owner, row.bot());
            return bot == null ? row.id() : bot.nick() == null ? bot.name() : bot.nick();
        }
    }

    static List<Step> plan(MinecraftServer server, LeaderArmy army, List<Squad> targets, boolean idleOnly) {
        var members = NullArmy.summonMembers(army, null);
        var used = new HashSet<String>();
        var result = new ArrayList<Step>();
        for (var squad : targets) {
            var owner = squad.template.owner();
            var rows = SquadTemplates.effective(squad);
            for (var row : rows) {
                String ref = row.bot();
                if (ref == null) continue;
                var seat = Positions.placement(owner, row, ref, null, false);
                if (idleOnly && !seat.troop()) continue;
                int pool = seat.troop() ? Squad.troopPool(army.faction, ref) : Squad.accountPool(seat);
                var eligible = new ArrayList<String>();
                if (seat.troop()) {
                    String family = Squad.family(ref);
                    if (!idleOnly) eligible.addAll(StagedBots.pendingIdle(army, family));
                    var idle = SquadOps.idle(server, army, family, !idleOnly);
                    idle.removeIf(e -> !members.containsKey(e.getKey()) || !members.get(e.getKey()).placement().matches(row, ref, owner, false)
                            || used.contains(members.get(e.getKey()).life()) || GateWave.selected(e.getKey()));
                    eligible.removeIf(name -> !members.containsKey(name) || !members.get(name).placement().matches(row, ref, owner, false) || used.contains(members.get(name).life()));
                    while (!idle.isEmpty() && eligible.size() < row.count()) {
                        var next = SquadOps.nearest(server, army, squad.no, idle);
                        idle.remove(next);
                        eligible.add(next.getKey());
                    }
                } else if (!idleOnly) eligible.addAll(members.keySet());
                eligible.removeIf(name -> GateWave.selected(name) || DeploymentReservations.reserved(name));
                result.addAll(vacancies(squad.no, row, ref, owner, pool, members, eligible, used));
            }
        }
        return List.copyOf(result);
    }

    /** Credit each life once, preserving occupied ledger indices. Returns the first free index. */
    public static int credit(Position row, String ref, UUID owner, Map<String, NullArmy.SummonMember> members,
                             Set<String> used, java.util.BitSet occupied, java.util.function.Predicate<NullArmy.SummonMember> eligible,
                             java.util.function.BiConsumer<Integer, String> accept) {
        int index = occupied.nextClearBit(0);
        for (var entry : members.entrySet()) {
            if (index >= row.count()) break;
            var m = entry.getValue();
            if (m.life() == null || !eligible.test(m) || !m.placement().matches(row, ref, owner, row.reserveOnly()) || !used.add(m.life())) continue;
            accept.accept(index, entry.getKey());
            index = occupied.nextClearBit(index + 1);
        }
        return index;
    }

    public static List<Step> vacancies(int squad, Position row, String ref, UUID owner, int pool,
                                       Map<String, NullArmy.SummonMember> members, List<String> eligible, Set<String> used) {
        var out = new ArrayList<Step>();
        int index = credit(row, ref, owner, members, used, new java.util.BitSet(), m -> m.squad() == squad, (i, name) -> {});
        for (String name : eligible) {
            if (index == row.count()) break;
            var m = members.get(name);
            if (m == null || m.life() == null || m.squad() != pool || !Squad.isPool(pool) || !m.placement().matches(row, ref, owner, false)
                    || used.contains(m.life())) continue;
            used.add(m.life());
            out.add(new Step(squad, row, index++, name, m.life()));
        }
        while (index < row.count()) out.add(new Step(squad, row, index++, null, null));
        return out;
    }

    static boolean pull(LeaderArmy army, Step step) {
        String name = step.source();
        if (name == null || StagedBots.armyOf(name) != army || !step.life().equals(StagedBots.life(name))
                || GateWave.selected(name) || DeploymentReservations.reserved(name)) return false;
        boolean pending = StagedBots.retarget(name, step.squad());
        if (!pending || army.members.containsKey(name)) army.move(name, step.squad());
        return true;
    }

    static StageResult spawn(ServerPlayer player, LeaderArmy army, Step step) {
        var address = new Placement.Address(step.squad() < 0 ? null : army.squads[step.squad()].template.tpl().name(), null,
                step.squad(), step.row().id(), step.index());
        return BotSpawning.stagePosition(Staging.world(player.level()), Staging.nextCell(player), army, step.owner(army),
                step.row(), step.squad(), address, false, Positions.vanguard(SquadTemplates.effective(army.squads[step.squad()]), step.row()));
    }

    static List<Step> selected(ServerPlayer player, LeaderArmy army, List<Squad> targets, StrikeSettings draft) {
        return selected(plan(player.level().getServer(), army, targets, false), draft);
    }

    public static List<Step> selected(List<Step> vacancies, StrikeSettings draft) {
        var result = new ArrayList<Step>();
        var budget = new java.util.HashMap<String, Integer>();
        for (var row : draft.positions) budget.put(row.id(), row.count());
        for (var step : vacancies) {
            if (step.source() != null) { result.add(step); continue; }
            var row = step.row();
            String key = budget.containsKey(step.key()) ? step.key() : row.id();
            if (budget.getOrDefault(key, 0) < 1) continue;
            var selected = draft.positions.stream().filter(p -> p.id().equals(key)).findFirst().orElseThrow();
            if (selected.value().bot() != null) row = row.choose(selected.value().bot());
            result.add(new Step(step.squad(), row, step.index(), null, null));
            budget.put(key, budget.get(key) - 1);
        }
        return result;
    }
}
