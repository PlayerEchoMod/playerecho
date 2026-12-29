package io.github.noncontextual.playerecho.deploy;

import io.github.noncontextual.playerecho.unit.ElytraNet;
import io.github.noncontextual.playerecho.unit.MacePack;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.unit.UnitGlide;
import io.github.noncontextual.playerecho.move.FlightRoutes;
import io.github.noncontextual.playerecho.kits.EquipmentEscrow;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.input.InventoryInput;
import io.github.noncontextual.playerecho.input.InputSession;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.brain.mech.ItemCaps;
import io.github.noncontextual.playerecho.world.WorldState;
import io.github.noncontextual.playerecho.platform.Hooks;
import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import io.github.noncontextual.playerecho.brain.core.MaceView;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Existing-life recall. Only the initial cross-world transfer is magical; travel uses Navigator. */
public final class GlideCall {
    public record Order(String squad, int sequence) {}
    private record Call(String id, UUID actor, String name, String army, UUID owner, String life, String world,
                        int started, int entered, boolean waiting, boolean airEntry, Order order) {}
    private record Entry(Vec3 start, List<Vec3> route) {}
    private static final Map<UUID, Call> LIVE = new HashMap<>();
    private static final Map<UUID, Opening> OPENING = new HashMap<>();
    public record Opening(String call,String life,String world,int entered,Object route) {
        public boolean accepts(String id,String currentLife,String currentWorld,int currentEntered,long now,Object currentRoute,boolean authorized) {
            return authorized && call.equals(id) && life.equals(currentLife) && world.equals(currentWorld) && entered==currentEntered
                    && entryWindow(now-entered) && route!=null && route==currentRoute;
        }
    }
    /** 打法动作：领袖吹号召来时由这名成员飞过来（ontology §5.1；资格是身上的鞘翅与烟花） */
    public static final String ACTION = "glideRecall";
    private static final String NEEDS_FLIGHT = " 需要可用鞘翅、快捷栏烟花和飞行能力";

    public interface RecallRoster {
        java.util.List<String> candidates(String army);
        Order order(String army, String name);
        BotUnit actor(String name);
        boolean listed(String army, String name);
        UUID leader(String army);
        boolean leaderGone(String army, int tick);
        String startRefusal(ServerPlayer player, String army);
        void prepareOrder(String army, BotUnit unit, ServerPlayer player, int tick);
        void notify(ServerPlayer player, String message);
    }

    private static RecallRoster roster;

    public static UnitGlide unitTasks() {
        return new UnitGlide() {
            @Override public boolean active() { return any(); }

            @Override public Object taskOverride(BotUnit unit, ServerPlayer actor) {
                var call = LIVE.get(unit.id);
                return call != null && caller(unit, actor) != null ? call : null;
            }

            @Override public ServerPlayer caller(BotUnit unit, ServerPlayer actor) {
                return GlideCall.caller(unit, actor);
            }

            @Override public boolean airEntry(BotUnit unit, long tick) {
                return GlideCall.airEntry(unit, tick);
            }

            @Override public boolean pendingOpening(BotUnit unit, ServerPlayer actor, long tick) {
                return GlideCall.pendingOpening(unit, actor, tick);
            }

            @Override public void openingObserved(BotUnit unit, ServerPlayer actor, long tick) {
                GlideCall.openingObserved(unit, actor, tick);
            }
        };
    }

    private GlideCall() {}

    public static void register(RecallRoster army) {
        roster = army;
        Hooks.TICK_END.register(GlideCall::tick);
        Hooks.STARTED.register(server -> {
            boolean changed = false;
            for (var value : batches().asMap().values()) if (value instanceof JsonObject record
                    && PearlRecord.text(record, "kind").equals("glide") && Set.of("waiting", "enroute").contains(PearlRecord.text(record, "state"))) {
                record.addProperty("state", "interrupted"); changed = true;
            }
            if (changed) WorldState.save();
            LIVE.clear(); OPENING.clear(); DeploymentReservations.invalidate();
        });
    }

    private static JsonObject batches() {
        return DeploymentClaims.batches();
    }

    public static boolean any() { return !LIVE.isEmpty(); }

    static boolean any(String army) { return LIVE.values().stream().anyMatch(call -> call.army().equals(army)); }

    /** Journal and squad order are saved together; live control is revoked only after persistence. */
    public static final class OrderCancellation {
        final Call call;
        final com.google.gson.JsonElement previous;
        public OrderCancellation(java.util.function.BiPredicate<String, String> actorSelected) {
            call = LIVE.values().stream().filter(active -> actorSelected.test(active.army(), active.name())).findFirst().orElse(null);
            previous = call == null || batches().get(call.id()) == null ? null : batches().get(call.id()).deepCopy();
            if (call != null && batches().get(call.id()) instanceof JsonObject record) record.addProperty("state", "interrupted");
        }
        public void rollback() {
            if (call != null) { if (previous == null) batches().remove(call.id()); else batches().add(call.id(), previous); }
        }
        public void commit() {
            if (call == null) return;
            LIVE.remove(call.actor(), call); OPENING.remove(call.actor());
            var unit = roster.actor(call.name());
            if (unit != null && unit.id.equals(call.actor()) && unit.incarnation.equals(call.life())) revoke(unit);
            DeploymentReservations.invalidate();
        }
    }

    private static void revoke(BotUnit unit) {
        unit.nav().flightDone();
        if (unit.shadow != null) unit.shadow.mace.lift.revoke();
    }

    private static boolean nearby(ServerPlayer leader, BotUnit unit) {
        var actor = leader.level().getServer().getPlayerList().getPlayer(unit.id);
        return actor != null && actor.isAlive() && !actor.isRemoved() && WorldScope.same(actor, leader)
                && actor.distanceToSqr(leader) <= 64;
    }

    public static boolean entryWindow(long age) { return age>=0 && age<=20; }

    public static boolean airEntry(BotUnit unit, long tick) {
        var call = LIVE.get(unit.id);
        return call != null && call.airEntry() && call.life().equals(unit.incarnation) && entryWindow(tick - call.entered());
    }

    public static boolean pendingOpening(BotUnit unit,ServerPlayer actor,long now) {
        var opening=OPENING.get(unit.id);var call=LIVE.get(unit.id);
        if(opening==null)return false;
        boolean valid=call!=null && call.airEntry() && opening.accepts(call.id(),unit.incarnation,
                WorldScope.id(actor),call.entered(),now,
                unit.nav().flightEntryToken(call.entered()),caller(unit,actor)!=null);
        if(!valid)OPENING.remove(unit.id,opening);
        return valid;
    }

    public static boolean matchesPreparedOpening(Opening opening,BotUnit unit,ServerPlayer actor,long now) {
        var call=LIVE.get(unit.id);
        return opening!=null && call!=null && call.airEntry() && opening.accepts(call.id(),unit.incarnation,
                WorldScope.id(actor),call.entered(),now,
                unit.nav().flightEntryToken(call.entered()),caller(unit,actor)!=null);
    }

    public static void openingObserved(BotUnit unit,ServerPlayer actor,long now) {
        if(pendingOpening(unit,actor,now))OPENING.remove(unit.id);
    }

    public static ServerPlayer caller(BotUnit unit, ServerPlayer actor) {
        var call = LIVE.get(unit.id);
        if (call == null || call.waiting() || !call.actor().equals(actor.getUUID()) || !call.life().equals(unit.incarnation)) return null;
        var leader = authorized(call, actor.level().getServer());
        return leader != null && WorldScope.same(leader, actor) ? leader : null;
    }

    /** 这次召来此刻飞向谁：NULL 军在线的现任首领（记录里的 owner 只是谁吹的号角，信物换了人就飞向新首领）；他死了、换了世界、或没有在线首领为 null */
    private static ServerPlayer authorized(Call call, MinecraftServer server) {
        UUID now = roster.leader(call.army());
        if (now == null || !roster.listed(call.army(), call.name())) return null;
        var leader = server.getPlayerList().getPlayer(now);
        return leader != null && leader.isAlive()
                && call.world().equals(WorldScope.id(leader)) ? leader : null;
    }

    public static String start(ServerPlayer leader, String army) {
        String refusal = roster.startRefusal(leader, army);
        if (refusal != null) return refusal;
        // 同军再次吹号只查询已受理的那一笔，包括仍在等待换物的任务。
        for (var call : LIVE.values()) if (call.army().equals(army))
            return call.owner().equals(leader.getUUID()) ? call.name() + " 正在赶来" : call.name() + " 正在响应另一名领袖";
        String busy = DeployBusy.problem(army);
        if (busy != null) return busy;
        String reason = "本军在场的 Bot 里，没有谁的打法会响应召来，先在生成或模板中招募";
        for (var name : roster.candidates(army)) {
            var unit = roster.actor(name);
            var actor = leader.level().getServer().getPlayerList().getPlayer(unit.id);
            if (actor == null || !actor.isAlive() || actor.isRemoved()) continue;
            if (DeploymentReservations.reserved(name) || EquipmentEscrow.held(actor)) { reason = name + " 已被其他投送占用"; continue; }
            if (nearby(leader, unit) && actor.onGround()) { reason = name + " 已在附近"; continue; }
            if (!ready(unit, actor, InventoryInput.inventoryBusy(actor))) { reason = name + NEEDS_FLIGHT; continue; }
            return submit(leader, army, name, unit, actor);
        }
        return reason;
    }

    private static String submit(ServerPlayer leader, String army, String name, BotUnit unit, ServerPlayer actor) {
        var server = leader.level().getServer();
        String id = UUID.randomUUID().toString();
        int now = server.getTickCount();
        var call = new Call(id, unit.id, name, army, leader.getUUID(), unit.incarnation,
                WorldScope.id(leader), now, now, true, false, roster.order(army, name));
        if (!InventoryInput.inventoryBusy(actor)) return launch(call, leader, unit, actor);
        batches().add(id, record(call, "waiting")); DeploymentReservations.invalidate();
        if (!WorldState.save()) { batches().remove(id); DeploymentReservations.invalidate(); return "保存失败，未开始召来"; }
        LIVE.put(unit.id, call);
        return "已召来 " + name + "，等待换物完成后出发";
    }

    private static JsonObject record(Call call, String state) {
        var record = new JsonObject(); record.addProperty("kind", "glide"); record.addProperty("state", state);
        record.addProperty("owner", call.owner().toString()); record.addProperty("world", call.world());
        var member = new JsonObject(); member.addProperty("name", call.name()); member.addProperty("life", call.life());
        var members = new JsonArray(); members.add(member); record.add("members", members);
        return record;
    }

    private static void traceOpening(String stage,Call call,BotUnit unit,ServerPlayer actor) {
        if(!InputSession.debug&&!MacePack.LIFT_LOG)return;
        var live=LIVE.get(unit.id);var opening=OPENING.get(unit.id);
        Object route=unit.nav().flightEntryToken(actor.level().getServer().getTickCount());
        ModLog.LOG.info("[call-entry] stage={} now={} world={} pos={} ground={} glide={} life={} call={} live={} entered={} token={} pending={} pendingToken={} net={}",
                stage,actor.level().getServer().getTickCount(),actor.level().dimension().identifier(),actor.position(),actor.onGround(),actor.isFallFlying(),
                unit.incarnation,call.id(),live==null?"-":live.id(),live==null?-1:live.entered(),route==null?"-":System.identityHashCode(route),
                opening==null?"-":opening.call(),opening==null||opening.route()==null?"-":System.identityHashCode(opening.route()),ElytraNet.describe(actor));
    }

    /** Called only between inventory transactions; persist the entry before moving the original body. */
    private static String launch(Call call, ServerPlayer leader, BotUnit unit, ServerPlayer actor) {
        if (!call.life().equals(unit.incarnation) || !call.actor().equals(actor.getUUID())
                || !call.owner().equals(leader.getUUID()) || !call.order().equals(roster.order(call.army(), call.name()))
                || !roster.candidates(call.army()).contains(call.name())) return "召回对象或命令已改变";
        traceOpening("begin",call,unit,actor);
        if (!ready(unit, actor, false)) return call.name() + NEEDS_FLIGHT;
        Vec3 leaderAt = new Vec3(leader.getX(), leader.getY(), leader.getZ());
        boolean crossWorld = !WorldScope.same(actor, leader);
        boolean staged = actor.getTags().contains(StrikeJob.DEPLOY_TAG);
        Entry entry = crossWorld ? entry(leader, actor, leaderAt) : null;
        if (crossWorld && entry == null) return "首领周围没有能落脚的地方";
        var record = record(call, "enroute");
        if (entry != null) { record.addProperty("x", entry.start().x()); record.addProperty("y", entry.start().y()); record.addProperty("z", entry.start().z()); }
        var previous = batches().get(call.id());
        batches().add(call.id(), record); DeploymentReservations.invalidate();
        if (!WorldState.save()) {
            if (previous == null) batches().remove(call.id()); else batches().add(call.id(), previous);
            DeploymentReservations.invalidate(); return "保存失败，未开始召来";
        }
        traceOpening("saved-before-teleport",call,unit,actor);
        if (entry != null && !actor.teleportTo(leader.level(), entry.start().x(), entry.start().y(), entry.start().z(), Set.of(),
                (float) io.github.noncontextual.playerecho.brain.core.Ballistics.yawTo(leaderAt.x() - entry.start().x(), leaderAt.z() - entry.start().z()), 0, false)) {
            record.addProperty("state", "failed"); WorldState.save(); DeploymentReservations.invalidate(); return "跨维度传送失败，未解除待命";
        }
        traceOpening("teleport-returned",call,unit,actor);
        // The native player can move before the next END tick replaces its old-world controller.
        if (entry != null) BotInput.of(actor).relocated(actor);
        traceOpening("input-relocated",call,unit,actor);
        EntryActions.leaveStaging(actor, unit, () -> {
            roster.prepareOrder(call.army(), unit, actor, leader.level().getServer().getTickCount());
            unit.command.travelArrived();
        }, staged);
        boolean flown = entry != null && !entry.route().isEmpty();
        if (flown) unit.nav().prepareFlight(leaderAt, entry.route(), leader.level().getServer().getTickCount());
        else unit.nav().flightDone();
        traceOpening("route-prepared",call,unit,actor);
        var launched=new Call(call.id(), unit.id, call.name(), call.army(), call.owner(), unit.incarnation, call.world(), call.started(),
                leader.level().getServer().getTickCount(), false, flown, call.order());
        LIVE.put(unit.id,launched);
        traceOpening("live-registered",launched,unit,actor);
        if(flown)OPENING.put(unit.id,new Opening(launched.id(),launched.life(),launched.world(),launched.entered(),
                unit.nav().flightEntryToken(launched.entered())));
        if (flown) {
            Opening opening = OPENING.get(unit.id);
            ElytraNet.rebindPrepared(actor, (current, player, tick) -> matchesPreparedOpening(opening, current, player, tick));
        }
        traceOpening("opening-registered",launched,unit,actor);
        ModLog.LOG.info("[call] {} 出发：{} 离首领 {} 格{}", call.name(), actor.blockPosition().toShortString(), Math.round(actor.distanceTo(leader)), crossWorld ? " (cross-world)" : "");
        return "已召来 " + call.name() + "，正在赶来";
    }

    private static boolean ready(BotUnit unit, ServerPlayer actor, boolean swapping) {
        if (!trained(unit)) return false;
        var items = new MaceView();
        new io.github.noncontextual.playerecho.brain.mech.MaceProbe().fill(items, actor, actor.getMainHandItem(), false);
        // A native swap can leave either stack on the cursor. Launch still needs a usable hotbar.
        if (swapping) {
            var cursor = actor.containerMenu.getCarried();
            return (items.elytraUsable || ItemCaps.glider(cursor) && LivingEntity.canGlideUsing(cursor, EquipmentSlot.CHEST))
                    && (items.rocketStock > 0 || ItemCaps.flightFirework(cursor));
        }
        return (items.wearingElytra || items.elytraHotbar >= 0) && items.elytraUsable && items.fireworks > 0;
    }

    private static boolean trained(BotUnit unit) {
        return unit.habits.profile().num("tier.glide", 0) >= 1 && unit.habits.profile().required("tier.firework") >= 1;
    }

    private static Entry entry(ServerPlayer leader, ServerPlayer actor, Vec3 leaderAt) {
        var world = leader.level();
        double top = Math.min(world.getMaxY() - 3, world.getMinY() + world.dimensionType().logicalHeight() - 3);
        for (double radius : new double[]{128, 144, 160}) for (int side = 0; side < 16; side++) for (double height : new double[]{16, 24, 32, 48}) {
            double angle = side * Math.PI / 8;
            Vec3 start = new Vec3(leaderAt.x() + Math.cos(angle) * radius, Math.min(top - 38, leaderAt.y() + height),
                    leaderAt.z() + Math.sin(angle) * radius);
            if (start.y() < leaderAt.y() + 8 || !FlightRoutes.clear(world, actor, start, start.add(new Vec3(0, 3, 0)))) continue;
            var route = FlightRoutes.plan(world, actor, start, leaderAt, 192);
            if (!route.isEmpty() && route.stream().allMatch(point -> point.y() + 34 <= top)) return new Entry(start, route);
        }
        // CALL1226
        var sites = StealthSites.find(world, net.minecraft.core.BlockPos.containing(StealthDeployment.groundAnchor(leader)), 1, actor, StealthSites.DEFAULT_SPACING);
        return sites.isEmpty() ? null : new Entry(new Vec3(sites.getFirst().x, sites.getFirst().y, sites.getFirst().z), List.of());
    }

    private static void tick(MinecraftServer server) {
        for (var call : List.copyOf(LIVE.values())) {
            if(!entryWindow((long)server.getTickCount()-call.entered()))OPENING.remove(call.actor());
            var unit = roster.actor(call.name());
            var actor = server.getPlayerList().getPlayer(call.actor());
            // 没有在线首领不满 600 tick：这次召来暂停（caller 返回 null，_________ 回到编队任务），有人把信物带上身就接着飞向他；满了才中断
            //（design/army_model.md §2.1 总则 3）。首领在线而不合条件（死了、换了世界）照旧当场中断
            if (roster.leader(call.army()) == null && !roster.leaderGone(call.army(), server.getTickCount()) && unit != null && unit.id.equals(call.actor())
                    && unit.incarnation.equals(call.life()) && actor != null && actor.isAlive() && !actor.isRemoved()) continue;
            var leader = authorized(call, server);
            var told = leader != null ? leader : server.getPlayerList().getPlayer(call.owner());
            String state = null;
            if (unit == null || !unit.id.equals(call.actor()) || !unit.incarnation.equals(call.life()) || actor == null || !actor.isAlive()
                    || actor.isRemoved() || leader == null
                    || !call.waiting() && (unit.command.held() || !WorldScope.same(actor, leader))
                    || !(batches().get(call.id()) instanceof JsonObject journal)
                    || !PearlRecord.text(journal, "state").equals(call.waiting() ? "waiting" : "enroute")) state = "interrupted";
            else if (server.getTickCount() - call.started() > 1200) state = "timedout";
            else if (call.waiting()) {
                if (InventoryInput.inventoryBusy(actor)) continue;
                if (nearby(leader, unit) && actor.onGround()) state = "complete";
                else {
                    String result = launch(call, leader, unit, actor);
                    if (LIVE.get(call.actor()) != call) { roster.notify(leader, result); continue; }
                    roster.notify(leader, result); state = "failed";
                }
            }
            else if (actor.onGround() && !actor.isFallFlying() && !unit.shadow.mace.lift.active() && actor.distanceToSqr(leader) <= 64) state = "complete";
            if (state != null) {
                LIVE.remove(call.actor(), call);
                OPENING.remove(call.actor());
                ModLog.LOG.info("[call] {} {}：用时 {} tick，Bot {}，首领 {}", call.name(), state, server.getTickCount() - call.started(),
                        actor == null ? "-" : WorldScope.id(actor) + " " + actor.blockPosition().toShortString() + (actor.isFallFlying() ? " gliding" : ""),
                        leader == null ? "-" : WorldScope.id(leader) + " " + leader.blockPosition().toShortString());
                if (batches().get(call.id()) instanceof JsonObject record) { record.addProperty("state", state); WorldState.save(); }
                DeploymentReservations.invalidate();
                if (!call.waiting() && unit != null && unit.incarnation.equals(call.life())) {
                    if (state.equals("complete")) unit.command.travelArrived();
                    else revoke(unit);
                }
                if (told != null && !"failed".equals(state)) roster.notify(told, state.equals("complete") ? call.name() + " 已到达" : call.name() + " 的召来已中止，保留原编队任务");
            }
        }
    }

    /** 停服后（STOPPED），RuntimeState 按登记顺序调（AG1128 R6 S-T1） */
    public static void runtimeStopped(net.minecraft.server.MinecraftServer server) {
        LIVE.clear(); OPENING.clear();
    }
}
