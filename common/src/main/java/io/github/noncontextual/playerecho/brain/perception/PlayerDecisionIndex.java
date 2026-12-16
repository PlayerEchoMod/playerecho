package io.github.noncontextual.playerecho.brain.perception;

import io.github.noncontextual.playerecho.brain.core.Prof;
import io.github.noncontextual.playerecho.brain.core.SpatialGrid;
import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import io.github.noncontextual.playerecho.brain.mt.BrainWorker;
import io.github.noncontextual.playerecho.brain.mt.DecisionBatch;
import io.github.noncontextual.playerecho.brain.mt.DecisionFrame;
import io.github.noncontextual.playerecho.brain.mt.DecisionPool;
import io.github.noncontextual.playerecho.brain.mt.Mt;
import io.github.noncontextual.playerecho.brain.mt.PlayerProximity;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;

/** docs/design/perf_parallel_decide.md S01, T01 */
final class PlayerDecisionIndex {
    private long generation;
    private int teamEpoch;
    private long tick;
    private MinecraftServer server;
    private List<UUID> roster = List.of();
    private boolean attempted;
    private Function<LivingEntity, Object> teamOf;
    private DecisionPool pool;
    private Published view;

    Published view() {
        return view;
    }

    DecisionPool pool() {
        return server == null ? null : pool;
    }

    void begin(MinecraftServer server, List<UUID> roster, int teamEpoch, int threads, Function<LivingEntity, Object> teamOf,
               Consumer<BrainWorker> drain) {
        if (roster.isEmpty()) return;
        this.server = server;
        this.roster = roster;
        this.teamEpoch = teamEpoch;
        this.teamOf = teamOf;
        tick = server.getTickCount();
        if (pool != null && pool.threads() != threads) {
            pool.close();
            pool = null;
        }
        if (pool == null) pool = new DecisionPool(threads, drain);
    }

    void publish(MinecraftServer server, long tick, Map<ServerLevel, List<SpatialGrid.Entry<LivingEntity>>> order) {
        if (this.server != server || this.tick != tick || attempted) return;
        attempted = true;
        long start = Prof.t0();
        var stamp = new DecisionFrame.Stamp(generation, tick, teamEpoch, Mt.blocks);
        var players = new ArrayList<DecisionFrame.Player>();
        var entities = new Int2ObjectOpenHashMap<LivingEntity>();
        var dimensions = new IdentityHashMap<ServerLevel, String>();
        var teams = new IdentityHashMap<Object, Integer>();
        order.forEach((world, entries) -> {
            String dimension = WorldScope.id(world);
            dimensions.put(world, dimension);
            for (var entry : entries) {
                Object team = teamOf.apply(entry.ref());
                int teamId = team == null ? 0 : teams.computeIfAbsent(team, ignored -> teams.size() + 1);
                players.add(new DecisionFrame.Player(entry.ref().getUUID(), entry.id(), dimension, entry.x(), entry.y(), entry.z(), teamId));
                entities.put(entry.id(), entry.ref());
            }
        });
        var batch = new DecisionBatch(new DecisionFrame(stamp, players), roster);
        Prof.lap("sys:decisionPublish", start);
        if (this.server != server || generation != stamp.server()) return;
        var candidates = pool.compute(batch);
        if (!candidates.isEmpty() && this.server == server && generation == stamp.server())
            view = new Published(stamp, dimensions, entities, teamOf, teams, candidates);
    }

    void end() {
        server = null;
        roster = List.of();
        teamOf = null;
        view = null;
        attempted = false;
    }

    void clear() {
        end();
        generation++;
        if (pool != null) {
            pool.close();
            pool = null;
        }
    }

    record Published(DecisionFrame.Stamp stamp,
                     Map<ServerLevel, String> dimensions,
                     Int2ObjectOpenHashMap<LivingEntity> entities,
                     Function<LivingEntity, Object> teamOf,
                     Map<Object, Integer> teams,
                     Map<PlayerProximity.Center, PlayerProximity.Candidates> byCenter) {
        boolean query(ServerLevel world, double x, double y, double z, double radius, Object excludedTeam,
                      Consumer<LivingEntity> out) {
            if (radius != PlayerProximity.MATES && radius != PlayerProximity.THREATS) return false;
            if (stamp.terrain() != Mt.blocks) return false;
            var candidates = byCenter.get(new PlayerProximity.Center(dimensions.get(world), x, y, z));
            if (candidates == null) return false;
            var entries = candidates.atRadius(radius, excludedTeam == null ? 0 : teams.getOrDefault(excludedTeam, -1));
            if (entries == null) return false;
            for (var candidate : entries) out.accept(entities.get(candidate.incarnation()));
            return true;
        }
    }
}
