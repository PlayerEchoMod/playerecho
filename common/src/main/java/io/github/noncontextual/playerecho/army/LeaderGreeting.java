package io.github.noncontextual.playerecho.army;

import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import io.github.noncontextual.playerecho.brain.core.GreetingTarget;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import java.util.ArrayList;
import java.util.Locale;

/** NULL currently has one valid leader; its single observation is shared by every bot this tick. */
public final class LeaderGreeting {
    static Cache cache;
    private LeaderGreeting() {}

    public static void clear() { cache = null; }

    public static void observe(ServerPlayer bot, Snapshot.IdleView view) {
        BotUnit unit = NullArmy.unitOf(bot);
        if (unit == null || unit.standalone()) return;
        MinecraftServer server = bot.level().getServer();
        var id = NullArmy.leader();
        ServerPlayer leader = id == null ? null : server.getPlayerList().getPlayer(id);
        if (leader == null) { clear(); return; }
        if (cache == null || cache.server != server || cache.leader != leader || !WorldScope.same(leader, cache.world)) cache = new Cache(server, leader);
        if (!WorldScope.same(bot, cache.world)) return;
        cache.update(server.getTickCount());
        if (!cache.valid || !cache.army.members.containsKey(bot.getName().getString().toLowerCase(Locale.ROOT))) return;
        view.greetingLeader = leader.getId();
        view.greetingSelected = cache.selected == bot.getId();
        if (view.greetingSelected && cache.event.target() == bot.getId()) {
            view.greetingSequence = cache.event.sequence();
            view.greetingAt = cache.event.at();
        }
    }

    static final class Cache {
        final MinecraftServer server;
        final ServerPlayer leader;
        final ServerLevel world;
        LeaderArmy army;
        GreetingTarget.Observer observer = new GreetingTarget.Observer();
        GreetingTarget.Event event = observer.event();
        int tick = Integer.MIN_VALUE, selected = -1;
        boolean valid, down;
        Cache(MinecraftServer server, ServerPlayer leader) { this.server = server; this.leader = leader; world = leader.level(); }

        void update(int now) {
            if (tick == now) return;
            tick = now;
            army = null;
            for (LeaderArmy candidate : LeaderArmy.all()) if (candidate.faction.equals("null")) { army = candidate; break; }
            valid = army != null && leader.isAlive() && !leader.isRemoved() && !leader.isSpectator() && NullArmy.unitOf(leader) == null && Tokens.carries(leader, LeaderArmy.ROOT_KEYED);
            if (!valid) { selected = -1; down = false; observer = new GreetingTarget.Observer(); event = observer.event(); return; }
            boolean crouching = leader.isShiftKeyDown();
            boolean needed = GreetingTarget.needsObservation(now, crouching, down, event);
            down = crouching;
            if (!needed) { selected = -1; event = observer.observe(now, -1, false); return; }
            var candidates = new ArrayList<GreetingTarget.Candidate>();
            for (ServerPlayer candidate : world.getEntitiesOfClass(ServerPlayer.class, leader.getBoundingBox().inflate(3), p -> p != leader && p.isAlive() && !p.isSpectator())) {
                BotUnit unit = NullArmy.unitOf(candidate);
                boolean member = unit != null && !unit.standalone() && army.members.containsKey(candidate.getName().getString().toLowerCase(Locale.ROOT));
                if (!member) continue;
                var point = candidate.getBoundingBox().getCenter();
                candidates.add(new GreetingTarget.Candidate(candidate.getId(), WorldScope.id(candidate), army.faction,
                        new Vec3(point.x, point.y, point.z), true, !candidate.isInvisibleTo(leader) && !leader.isInvisibleTo(candidate)
                                && io.github.noncontextual.playerecho.brain.perception.LosCache.clearRay(leader, candidate) && io.github.noncontextual.playerecho.brain.perception.LosCache.clearRay(candidate, leader)));
            }
            var center = leader.getBoundingBox().getCenter(); double yaw = Math.toRadians(leader.getYRot());
            selected = GreetingTarget.nearest(WorldScope.id(leader), army.faction, new Vec3(center.x, center.y, center.z),
                    new Vec3(-Math.sin(yaw), 0, Math.cos(yaw)), candidates);
            event = observer.observe(now, selected, crouching);
        }
    }
}
