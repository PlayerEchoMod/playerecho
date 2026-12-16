package io.github.noncontextual.playerecho.ui;

import com.google.gson.JsonObject;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.SoloBots;
import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.world.WorldState;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.scores.PlayerTeam;

public final class DevFixtures {
    private DevFixtures() {}

    public static String label(DeployShortcut.Scope scope) {
        return DeployShortcut.label(LeaderArmy.ROOT_KEYED, scope);
    }

    public static DeployShortcut.Scope parse(JsonObject saved) {
        return DeployShortcut.parse(saved, DeployShortcut.KEY + "." + DeployShortcut.MODE);
    }

    public static List<ServerPlayer> botsNear(ServerPlayer viewer) {
        List<ServerPlayer> out = new ArrayList<>();
        for (ServerPlayer p : viewer.level().getServer().getPlayerList().getPlayers()) {
            if (p == viewer || !WorldScope.same(p, viewer) || p.distanceToSqr(viewer) > 64) continue;
            var tags = p.getTags();
            if (tags.contains(NullArmy.TAG) || tags.contains(NullArmy.FIGHTER_TAG)) out.add(p);
        }
        return out;
    }

    public static Entity crosshairEntity(ServerPlayer viewer) {
        Vec3 eye = viewer.getEyePosition(), end = eye.add(viewer.getLookAngle().scale(8));
        var hit = net.minecraft.world.entity.projectile.ProjectileUtil.getEntityHitResult(viewer, eye, end, viewer.getBoundingBox().expandTowards(viewer.getLookAngle().scale(8)).inflate(1),
                e -> !e.isSpectator() && e != viewer, 64);
        return hit == null ? null : hit.getEntity();
    }

    public static String join(ServerPlayer viewer, List<? extends Entity> who) {
        MinecraftServer server = viewer.level().getServer();
        String team = settings(viewer).pickTeam;
        PlayerTeam t = team == null ? null : server.getScoreboard().getPlayerTeam(team);
        if (t == null) return "先选一个队伍（或新建）";
        int n = 0;
        for (Entity e : who) {
            server.getScoreboard().addPlayerToTeam(e.getScoreboardName(), t);
            n++;
        }
        return n == 0 ? "没有可编入的对象" : "已把 " + n + " 名编入 " + team;
    }

    public static List<Integer> kitChoices(MinecraftServer server, UUID owner) {
        return java.util.stream.IntStream.range(0, Kits.list(server, owner).size()).boxed().toList();
    }

    public static String newTeam(ServerPlayer viewer) {
        MinecraftServer server = viewer.level().getServer();
        String name = nextTeamName(server);
        PlayerTeam t = server.getScoreboard().addPlayerTeam(name);
        int n = Integer.parseInt(name.substring(3));
        t.setColor(DevTools.COLORS[(n - 1) % DevTools.COLORS.length]);
        settings(viewer).pickTeam = name;
        return "已新建队伍 " + name;
    }

    public static String spawn(ServerPlayer viewer) {
        DevTools.Settings s = settings(viewer);
        var kits = Kits.list(viewer.level().getServer(), viewer.getUUID());
        if (s.kit >= kits.size()) return "没有这个 Kit";
        var options = new SoloBots.Options(viewer.position(), null, s.kit < 0 ? null : Kits.spawnRef(kits.get(s.kit)),
                null, null, null, 0, null, s.spawnTeam);
        return DevTools.spawn(viewer, DevTools.ARCHETYPES.get(Math.floorMod(s.kind, DevTools.ARCHETYPES.size())), s.count, s.tier, s.crosshair, options);
    }

    public static String spawnCommand(MinecraftServer server, DevTools.Settings s) {
        DevTools.Archetype a = DevTools.ARCHETYPES.get(Math.floorMod(s.kind, DevTools.ARCHETYPES.size()));
        return "dev spawn " + a.id() + " " + s.count + " " + DevTools.TIER_IDS[s.tier] + " " + (s.crosshair ? "crosshair" : "self") + " "
                + "player default" + (s.kit < 0 ? "" : " kit " + (s.kit + 1)) + (s.spawnTeam == null ? "" : " team " + s.spawnTeam);
    }

    public static List<String> teams(MinecraftServer server) {
        List<String> out = new ArrayList<>();
        for (PlayerTeam t : server.getScoreboard().getPlayerTeams()) out.add(t.getName());
        out.sort(null);
        return out;
    }

    public static JsonObject uxJson() {
        JsonObject r = new JsonObject();
        JsonObject current = UxSettings.obj(WorldState.root(), UxSettings.KEY);
        if (current != null) r.add(UxSettings.KEY, current.deepCopy());
        UxSettings.store(r);
        return r.getAsJsonObject(UxSettings.KEY);
    }

    private static String nextTeamName(MinecraftServer server) {
        int n = 1;
        while (server.getScoreboard().getPlayerTeam("pe_" + n) != null) n++;
        return "pe_" + n;
    }

    public static DevTools.Settings settings(ServerPlayer p) {
        return DevTools.SETTINGS.computeIfAbsent(p.getUUID(), k -> new DevTools.Settings());
    }
}
