package io.github.noncontextual.playerecho.dev;

import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.Relations;
import io.github.noncontextual.playerecho.brain.BrainSystem;
import io.github.noncontextual.playerecho.brain.core.SwitchRegistry;
import io.github.noncontextual.playerecho.brain.skill.reflex.JumpReset;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.input.Sight;
import io.github.noncontextual.playerecho.input.InputObserver;
import io.github.noncontextual.playerecho.platform.Hooks;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.unit.CalloutAnswer;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.item.Item;
import net.minecraft.world.phys.EntityHitResult;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Self-play brawl telemetry (tools/selfplay): off unless -Dplayerecho.selfplayTrace=&lt;dir&gt;. Writes, from server start,
 * ticks.csv (one row per tick per online player) and events.csv (U unit, S swing, A attack, D damage, K death, P projectile,
 * M tick nanos). Read only; it changes no game state. The input observer is wrapped to see swings and attacks.
 */
public final class SelfPlayTrace {
    private static BufferedWriter ticks, events;
    private static final Set<UUID> seen = new HashSet<>();
    private static final Map<UUID, Integer> swings = new HashMap<>();
    private static boolean wrapped;
    private static long tickStart;

    private SelfPlayTrace() {}

    public static void install() {
        String dir = SwitchRegistry.property("playerecho.selfplayTrace");
        if (dir == null || dir.isBlank()) return;
        try {
            Path d = Path.of(dir);
            Files.createDirectories(d);
            ticks = Files.newBufferedWriter(d.resolve("ticks.csv"), StandardCharsets.UTF_8);
            events = Files.newBufferedWriter(d.resolve("events.csv"), StandardCharsets.UTF_8);
            ticks.write("t,id,name,x,y,z,yaw,pitch,hp,abs,ground,water,lava,air,fall,main,off,using,use_item,use_ticks,blocking,need,skill,situation,why_tid,why_dist,tgt,held,swings,sel\n");
            events.write("kind,t,a,b,c,d,e,f,g,h\n");
        } catch (IOException e) {
            throw new IllegalStateException("selfplayTrace: cannot open " + dir, e);
        }
        Hooks.TICK_START.register(s -> tickStart = System.nanoTime());
        Hooks.TICK_END.register(SelfPlayTrace::tick);
        Hooks.AFTER_DAMAGE.register((victim, source, base, taken, blocked) -> {
            Entity a = source.getEntity(), direct = source.getDirectEntity();
            if (!(victim instanceof ServerPlayer v) && !(a instanceof ServerPlayer)) return;
            boolean friendly = victim instanceof ServerPlayer vp && a != null && a != victim && Relations.friendly(vp, a);
            boolean enemy = victim instanceof ServerPlayer vp2 && a != null && a != victim && CalloutAnswer.enemyOf(vp2, a);
            ev("D", srv(victim), victim.getId(), a == null ? -1 : a.getId(), source.typeHolder().unwrapKey().map(k -> k.identifier().getPath()).orElse(source.getMsgId()), fmt(taken), blocked ? 1 : 0, friendly ? 1 : 0, enemy ? 1 : 0,
                    direct == null ? "-" : BuiltInRegistries.ENTITY_TYPE.getKey(direct.getType()).getPath());
        });
        Hooks.AFTER_DEATH.register((victim, source) -> {
            if (!(victim instanceof ServerPlayer p)) return;
            Entity a = source.getEntity();
            ev("K", srv(p), p.getId(), a == null ? -1 : a.getId(), source.typeHolder().unwrapKey().map(k -> k.identifier().getPath()).orElse(source.getMsgId()), fmt(p.getX()), fmt(p.getY()), fmt(p.getZ()),
                    a != null && a != p && Relations.friendly(p, a) ? 1 : 0, p.getScoreboardName());
        });
        Hooks.ENTITY_LOAD.register((e, level) -> {
            if (e instanceof Projectile pr && pr.getOwner() instanceof ServerPlayer o && NullArmy.unitOf(o) != null)
                ev("P", level.getServer(), o.getId(), e.getId(), BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).getPath(), "-", "-", "-", "-", "-");
        });
    }

    private static MinecraftServer srv(Entity e) {
        return e.level() instanceof net.minecraft.server.level.ServerLevel l ? l.getServer() : null;
    }

    private static String fmt(double v) {
        return String.format(Locale.ROOT, "%.2f", v);
    }

    private static String item(Item i) {
        return BuiltInRegistries.ITEM.getKey(i).getPath();
    }

    private static void ev(String kind, MinecraftServer server, Object... f) {
        if (events == null) return;
        StringBuilder b = new StringBuilder(kind).append(',').append(server == null ? -1 : server.getTickCount());
        for (Object o : f) b.append(',').append(o);
        try {
            events.write(b.append('\n').toString());
        } catch (IOException ignored) {
        }
    }

    private static void wrap() {
        wrapped = true;
        try {
            var f = BotInput.class.getDeclaredField("observer");
            f.setAccessible(true);
            InputObserver in = (InputObserver) f.get(null);
            if (in != null) BotInput.wireObserver(new Tee(in));
        } catch (ReflectiveOperationException e) {
            ev("W", null, "observer wrap failed " + e, "-", "-", "-", "-", "-", "-", "-", "-");
        }
    }

    private static void tick(MinecraftServer server) {
        if (ticks == null) return;
        if (!wrapped) wrap();
        long t = server.getTickCount();
        int n = 0;
        StringBuilder b = new StringBuilder(8192);
        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
            if (!p.isAlive()) continue;
            n++;
            BotUnit u = NullArmy.unitOf(p);
            if (seen.add(p.getUUID())) {
                LeaderArmy army = u == null || u.standalone() ? null : LeaderArmy.ofUnit(u);
                ev("U", server, p.getId(), p.getScoreboardName(), p.getStringUUID(), u == null ? "-" : u.standalone() ? "solo" : army == null ? "?" : army.faction,
                        u == null ? "-" : u.spec.bot(), u == null ? "-" : u.equipment.kitClass(), u == null ? "-" : u.profile(), "-", "-");
            }
            var why = BrainSystem.why(p.getUUID());
            Integer sw = swings.remove(p.getUUID());
            b.append(t).append(',').append(p.getId()).append(',').append(p.getScoreboardName()).append(',')
                    .append(fmt(p.getX())).append(',').append(fmt(p.getY())).append(',').append(fmt(p.getZ())).append(',')
                    .append(Math.round(p.getYRot())).append(',').append(Math.round(p.getXRot())).append(',')
                    .append(fmt(p.getHealth())).append(',').append(fmt(p.getAbsorptionAmount())).append(',')
                    .append(p.onGround() ? 1 : 0).append(',').append(p.isInWater() ? 1 : 0).append(',').append(p.isInLava() ? 1 : 0).append(',')
                    .append(p.getAirSupply()).append(',').append(fmt(p.fallDistance)).append(',')
                    .append(item(p.getMainHandItem().getItem())).append(',').append(item(p.getOffhandItem().getItem())).append(',')
                    .append(p.isUsingItem() ? 1 : 0).append(',').append(p.isUsingItem() ? item(p.getUseItem().getItem()) : "-").append(',')
                    .append(p.isUsingItem() ? p.getTicksUsingItem() : 0).append(',').append(p.isBlocking() ? 1 : 0).append(',')
                    .append(why == null ? "-" : why.need().replaceFirst("\\[.*$", "").replace(',', ';')).append(',')
                    .append(why == null || why.winner() == null ? "-" : why.winner().replace(',', ';')).append(',')
                    .append(why == null || why.situation() == null ? "-" : why.situation().replace(',', ';')).append(',')
                    .append(why == null ? -1 : why.targetId()).append(',')
                    .append(why == null || Double.isNaN(why.targetDist()) ? "-1" : fmt(why.targetDist())).append(',')
                    .append(u == null ? -1 : u.targeting.current()).append(',')
                    .append(u != null && u.command.held() ? 1 : 0).append(',')
                    .append(sw == null ? 0 : sw).append(',').append(p.getInventory().getSelectedSlot()).append('\n');
        }
        try {
            ticks.write(b.toString());
        } catch (IOException ignored) {
        }
        ev("M", server, System.nanoTime() - tickStart, n, "-", "-", "-", "-", "-", "-");
        if (t % 200 == 0) flush();
    }

    private static void flush() {
        try {
            ticks.flush();
            events.flush();
        } catch (IOException ignored) {
        }
    }

    public static void close() {
        if (ticks == null) return;
        try {
            ticks.close();
            events.close();
        } catch (IOException ignored) {
        }
        ticks = events = null;
    }

    /** Passes every call to the wired observer; records swings (with the entity under the crosshair) and attacks */
    private record Tee(InputObserver in) implements InputObserver {
        public String itemSource() { return in.itemSource(); }
        public void criticalAttack(ServerPlayer player, Entity target, String source) { in.criticalAttack(player, target, source); }
        public void flick(ServerPlayer player, Entity target) { in.flick(player, target); }
        public boolean beforeAttack(ServerPlayer player, Entity target) {
            ev("A", srv(player), player.getId(), target.getId(), item(player.getMainHandItem().getItem()), fmt(player.getAttackStrengthScale(0.5f)),
                    fmt(player.distanceTo(target)), "-", "-", "-");
            return in.beforeAttack(player, target);
        }
        public void afterAttack(ServerPlayer player, boolean sprintHit) { in.afterAttack(player, sprintHit); }
        public void swing(ServerPlayer player) {
            swings.merge(player.getUUID(), 1, Integer::sum);
            var hit = Sight.crosshair(player);
            int under = hit instanceof EntityHitResult eh ? eh.getEntity().getId() : -1;
            ev("S", srv(player), player.getId(), under, item(player.getMainHandItem().getItem()), hit == null ? "-" : hit.getType().name(), "-", "-", "-", "-");
            in.swing(player);
        }
        public void headBeforeActions(ServerPlayer player, boolean jump, boolean bySkill, JumpReset.Outcome outcome) { in.headBeforeActions(player, jump, bySkill, outcome); }
        public void headAfterActions(ServerPlayer player, String mainItem) { in.headAfterActions(player, mainItem); }
        public void afterMove(ServerPlayer player) { in.afterMove(player); }
        public void physicsHead(ServerPlayer player, BotInput input) { in.physicsHead(player, input); }
        public void physicsItems(ServerPlayer player, BotInput input, String when) { in.physicsItems(player, input, when); }
        public void physicsArm(BotInput input) { in.physicsArm(input); }
        public void physicsSprint(ServerPlayer player, BotInput input) { in.physicsSprint(player, input); }
        public void physicsTail(ServerPlayer player, BotInput input) { in.physicsTail(player, input); }
        public void physicsSprintSent(ServerPlayer player, BotInput input) { in.physicsSprintSent(player, input); }
        public long startTiming() { return in.startTiming(); }
        public void timed(Phase phase, long start, boolean count) { in.timed(phase, start, count); }
    }
}
