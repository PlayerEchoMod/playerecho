package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.Relations;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.unit.CalloutAnswer;
import io.github.noncontextual.playerecho.input.InputSession;
import io.github.noncontextual.playerecho.brain.BrainSystem;
import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import io.github.noncontextual.playerecho.platform.Hooks;
import com.google.gson.JsonObject;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stats;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.*;

/** ANOMALY1128（docs/ENGINEERING.md「逐兵异常筛查」） */
public final class UnitTracker {
    static final int NEAR_EVERY = 5;
    private static final DateTimeFormatter HMS = DateTimeFormatter.ofPattern("HH:mm:ss");
    private static final List<Item> TRACKED_ITEMS = List.of(Items.ENDER_PEARL, Items.WIND_CHARGE, Items.FIREWORK_ROCKET,
            Items.TRIDENT, Items.TNT_MINECART, Items.MACE);
    private static UnitTracker active;
    private static boolean hooked;

    private final MinecraftServer server;
    private final ServerLevel arena;
    private final Path dir;
    private final int every;
    private final Set<String> bosses;
    private final long t0;
    private final Map<UUID, Unit> units = new LinkedHashMap<>();
    private final List<String> samples = new ArrayList<>(), changes = new ArrayList<>(), near = new ArrayList<>(),
            deaths = new ArrayList<>(), damage = new ArrayList<>();
    private boolean stopped;

    private static final class Unit {
        final String name;
        final JsonObject meta = new JsonObject();
        String need = "", winner = "", primary = "";
        Item held, offhand;
        double dealt, taken;
        double nearest = -1;
        final Set<Item> carried = new LinkedHashSet<>();
        final Map<Item, Integer> baseline = new LinkedHashMap<>(), used = new LinkedHashMap<>();
        int cartPlacements;
        long released = -1;

        Unit(ServerPlayer player) {
            name = player.getScoreboardName();
            for (Item item : TRACKED_ITEMS) baseline.put(item, player.getStats().getValue(Stats.ITEM_USED.get(item)));
            inventory(player);
        }

        void inventory(ServerPlayer player) {
            for (var stack : player.getInventory().getNonEquipmentItems()) {
                if (TRACKED_ITEMS.contains(stack.getItem())) carried.add(stack.getItem());
            }
            Item offHandItem = player.getOffhandItem().getItem();
            if (TRACKED_ITEMS.contains(offHandItem)) carried.add(offHandItem);
            for (Item item : TRACKED_ITEMS) {
                used.put(item, player.getStats().getValue(Stats.ITEM_USED.get(item)) - baseline.get(item));
            }
        }
    }

    private UnitTracker(GameTestHelper ctx, Path dir, int every, Set<String> bosses) {
        this.server = ctx.getLevel().getServer();
        this.arena = ctx.getLevel();
        this.dir = dir;
        this.every = every;
        this.bosses = bosses;
        this.t0 = server.getTickCount();
    }

    /** 开始记：所有本模组兵（任意维度）+ bosses 里点名的；dir 为 null 时读 -Dplayerecho.trackOut */
    static UnitTracker start(GameTestHelper ctx, Path dir, int every, Set<String> bosses) {
        if (dir == null) dir = Path.of(System.getProperty("playerecho.trackOut", "build/tracker/run_s" + SoldierGameTests.SEED_SALT));
        hook();
        return active = new UnitTracker(ctx, dir, every, bosses);
    }

    static boolean wanted() {
        return Boolean.getBoolean("playerecho.track");
    }

    private static void hook() {
        if (hooked) return;
        hooked = true;
        TickClock.end(s -> { if (active != null && active.server == s) active.tick(); });
        Hooks.AFTER_DAMAGE.register((victim, source, base, taken, blocked) -> {
            UnitTracker t = active;
            if (t == null) return;
            Unit v = t.units.get(victim.getUUID());
            if (v != null) v.taken += taken;
            Entity a = source.getEntity();
            Unit u = a == null || a == victim ? null : t.units.get(a.getUUID());
            if (u != null) {
                u.dealt += taken;
                if (v != null && victim instanceof ServerPlayer target && (taken > 0 || blocked)) {
                    JsonObject event = new JsonObject();
                    event.addProperty("t", t.age());
                    event.addProperty("attacker", u.name);
                    event.addProperty("victim", v.name);
                    event.addProperty("cause", source.getMsgId());
                    event.addProperty("amount", taken);
                    event.addProperty("blocked", blocked);
                    event.addProperty("friendly", Relations.friendly(target, a));
                    event.addProperty("enemy", CalloutAnswer.enemyOf(target, a));
                    t.damage.add(event.toString());
                }
            }
        });
        Hooks.AFTER_DEATH.register((victim, source) -> {
            UnitTracker t = active;
            if (t == null || !(victim instanceof ServerPlayer p)) return;
            Unit v = t.units.get(p.getUUID());
            if (v == null) return;
            Entity a = source.getEntity(), d = source.getDirectEntity();
            JsonObject o = new JsonObject();
            o.addProperty("t", t.age());
            o.addProperty("wall", LocalTime.now().format(HMS));
            o.addProperty("name", v.name);
            o.addProperty("cause", source.getMsgId());
            o.addProperty("attacker", a == null ? "" : a.getName().getString());
            o.addProperty("attacker_type", a == null ? "" : BuiltInRegistries.ENTITY_TYPE.getKey(a.getType()).toString());
            o.addProperty("direct_type", d == null ? "" : BuiltInRegistries.ENTITY_TYPE.getKey(d.getType()).toString());
            o.addProperty("self", a == p);
            o.addProperty("friendly", a != null && a != p && Relations.friendly(p, a));
            Entity c = p.getKillCredit();
            o.addProperty("credit", c == null ? "" : c.getName().getString());
            o.addProperty("credit_friendly", c != null && c != p && Relations.friendly(p, c));
            o.addProperty("dim", WorldScope.id(p));
            o.addProperty("x", p.getX());
            o.addProperty("y", p.getY());
            o.addProperty("z", p.getZ());
            o.addProperty("need", v.need);
            o.addProperty("winner", v.winner);
            t.deaths.add(o.toString());
        });
    }

    private long age() {
        return server.getTickCount() - t0;
    }

    public static void cartPlaced(ServerPlayer player) {
        Unit unit = active == null ? null : active.units.get(player.getUUID());
        if (unit != null) unit.cartPlacements++;
    }

    private void tick() {
        if (stopped) return;
        long t = age();
        List<ServerPlayer> all = server.getPlayerList().getPlayers();
        for (ServerPlayer p : all) {
            BotUnit u = NullArmy.unitOf(p);
            if (u == null && !bosses.contains(p.getScoreboardName())) continue;
            Unit k = units.get(p.getUUID());
            if (k == null) {
                units.put(p.getUUID(), k = new Unit(p));
                k.meta.addProperty("name", k.name);
                k.meta.addProperty("uuid", p.getStringUUID());
                k.meta.addProperty("faction", u == null ? "-" : u.standalone() ? "solo" : u.faction());
                k.meta.addProperty("rank", u == null ? "-" : String.valueOf(TroopFixture.of(u)));
                k.meta.addProperty("kit", u == null ? "-" : u.equipment.kitClass());
                k.meta.addProperty("profile", u == null ? "-" : u.profile());
                k.meta.addProperty("boss", bosses.contains(k.name));
                k.meta.addProperty("first", t);
            }
            if (!p.isAlive()) continue;
            if (k.released < 0 && p.level() == arena && (u == null || !u.command.held())) k.released = t;
            var why = BrainSystem.why(p.getUUID());
            String need = why == null ? "-" : why.need().replaceFirst("\\[.*$", ""), winner = why == null || why.winner() == null ? "-" : why.winner();
            String primary = u == null ? "-" : Objects.toString(BrainProbe.of(u).primarySkill(), "-");
            if (!need.equals(k.need)) changes.add(t + "," + k.name + ",need," + need);
            if (!winner.equals(k.winner)) changes.add(t + "," + k.name + ",skill," + winner);
            if (!primary.equals(k.primary)) changes.add(t + "," + k.name + ",primary," + primary);
            Item held = p.getMainHandItem().getItem();
            if (held != k.held) changes.add(t + "," + k.name + ",held," + BuiltInRegistries.ITEM.getKey(held).getPath());
            Item offhand = p.getOffhandItem().getItem();
            if (offhand != k.offhand) changes.add(t + "," + k.name + ",offhand," + BuiltInRegistries.ITEM.getKey(offhand).getPath());
            k.need = need;
            k.winner = winner;
            k.primary = primary;
            k.held = held;
            k.offhand = offhand;
            if (t % NEAR_EVERY == 0) {
                double best = -1;
                for (ServerPlayer q : all) {
                    if (q == p || q.level() != p.level() || !CalloutAnswer.enemyOf(p, q)) continue;
                    double d = q.distanceTo(p);
                    if (best < 0 || d < best) best = d;
                }
                k.nearest = best;
                near.add(t + "," + k.name + "," + (best < 0 ? "-1" : String.format(Locale.ROOT, "%.1f", best)));
            }
        }
        if (t % every == 0) sample(t);
    }

    private void sample(long t) {
        String wall = LocalTime.now().format(HMS);
        for (var e : units.entrySet()) {
            Unit k = e.getValue();
            ServerPlayer p = server.getPlayerList().getPlayer(e.getKey());
            BotUnit u = p == null ? null : NullArmy.unitOf(p);
            var why = p == null ? null : BrainSystem.why(p.getUUID());
            boolean alive = p != null && p.isAlive();
            if (p != null) k.inventory(p);
            samples.add(String.format(Locale.ROOT, "%d,%s,%s,%d,%s,%d,%.2f,%.2f,%.2f,%.1f,%.1f,%s,%s,%s,%d,%s,%s,%.1f,%.1f,%s",
                    t, wall, k.name, alive ? 1 : 0, p == null ? "-" : p.level() == arena ? "arena" : WorldScope.id(p), u != null && u.command.held() ? 1 : 0,
                    p == null ? 0 : p.getX(), p == null ? 0 : p.getY(), p == null ? 0 : p.getZ(), p == null ? 0 : p.getHealth(), p == null ? 0 : p.getAbsorptionAmount(),
                    k.need, k.winner, why == null ? "-" : why.situation(), why == null ? -1 : why.targetId(),
                    why == null || Double.isNaN(why.targetDist()) ? "-1" : String.format(Locale.ROOT, "%.1f", why.targetDist()),
                    k.held == null ? "-" : BuiltInRegistries.ITEM.getKey(k.held).getPath(), k.dealt, k.taken,
                    k.nearest < 0 ? "-1" : String.format(Locale.ROOT, "%.1f", k.nearest)));
            k.dealt = k.taken = 0;
        }
    }

    /** 停止并写 dir：meta.json、units.jsonl、samples.csv、changes.csv、near.csv、deaths.jsonl；返回 dir */
    Path stop(String test) {
        if (stopped) return dir;
        stopped = true;
        if (active == this) active = null;
        try {
            Files.createDirectories(dir);
            JsonObject m = new JsonObject();
            m.addProperty("test", test);
            m.addProperty("salt", SoldierGameTests.SEED_SALT);
            m.addProperty("ticks", age());
            m.addProperty("every", every);
            m.addProperty("near_every", NEAR_EVERY);
            m.addProperty("debug", InputSession.debug);
            m.addProperty("bosses", String.join(",", bosses));
            Files.writeString(dir.resolve("meta.json"), m.toString(), StandardCharsets.UTF_8);
            List<String> u = new ArrayList<>();
            for (Unit k : units.values()) {
                k.meta.addProperty("released", k.released);
                JsonObject items = new JsonObject();
                for (Item item : k.carried) {
                    int count = item == Items.TNT_MINECART ? k.cartPlacements : k.used.getOrDefault(item, 0);
                    items.addProperty(BuiltInRegistries.ITEM.getKey(item).getPath(), count);
                }
                k.meta.add("item_uses", items);
                u.add(k.meta.toString());
            }
            Files.write(dir.resolve("units.jsonl"), u, StandardCharsets.UTF_8);
            List<String> s = new ArrayList<>(List.of("t,wall,name,alive,dim,staged,x,y,z,hp,absorb,need,skill,situation,target_id,target_dist,held,dealt,taken,nearest_enemy"));
            s.addAll(samples);
            Files.write(dir.resolve("samples.csv"), s, StandardCharsets.UTF_8);
            List<String> c = new ArrayList<>(List.of("t,name,kind,value"));
            c.addAll(changes);
            Files.write(dir.resolve("changes.csv"), c, StandardCharsets.UTF_8);
            List<String> n = new ArrayList<>(List.of("t,name,nearest_enemy"));
            n.addAll(near);
            Files.write(dir.resolve("near.csv"), n, StandardCharsets.UTF_8);
            Files.write(dir.resolve("deaths.jsonl"), deaths, StandardCharsets.UTF_8);
            Files.write(dir.resolve("damage.jsonl"), damage, StandardCharsets.UTF_8);
            SoldierGameTests.log("UNIT-TRACKER wrote %d units, %d samples to %s", units.size(), samples.size(), dir);
        } catch (java.io.IOException e) {
            SoldierGameTests.log("UNIT-TRACKER write failed: %s", e);
        }
        return dir;
    }
}
