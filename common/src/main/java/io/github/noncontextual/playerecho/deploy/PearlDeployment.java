package io.github.noncontextual.playerecho.deploy;

import io.github.noncontextual.playerecho.brain.core.SwitchRegistry;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.kits.SpokeSupplies;
import io.github.noncontextual.playerecho.world.DeploymentRod;
import io.github.noncontextual.playerecho.world.SkyDrop;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.world.WorldState;
import io.github.noncontextual.playerecho.platform.Hooks;
import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import io.github.noncontextual.playerecho.kits.EquipmentEscrow;
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownEnderpearl;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Explicit deployment resource: one rod, a frozen roster, real owner-bound pearls. */
public final class PearlDeployment {
    private static final String PEARL_TAG = "playerecho.pearl_deploy";
    private record Flight(String binding, String name, String life, UUID pearl) {}
    private record Launch(JsonObject member, ServerPlayer owner, UUID id) {}
    private static final Map<UUID, Flight> FLIGHTS = new HashMap<>();
    private static final Map<String, Integer> NEXT = new HashMap<>();
    /**
     * tick_profile.md F3（-Dplayerecho.pearlSettle，默认开）：已收尾的绑定——consumed、成员全部 done、扫描那一刻世界里没有它们的珍珠——之后每 tick 的
     * recover 不再重扫（原来每 tick 对每个成员 UUID.fromString + 每个维度 getEntity；作者 LawFight 存档 51 个绑定 4474 名成员，专用服务端实测约 10 ms / tick）。
     * 跳过的那部分本来也不会再做事：done 只会由假变真；之后从区块里读出来的旧珍珠走 ENTITY_LOAD 的 loaded()（done 的当场 discard），同原来。
     * 按对象身份记，绑定被替换（换存档、改绑）就是新对象，会重扫一次
     */
    static boolean pearlSettle = !"false".equalsIgnoreCase(SwitchRegistry.property("playerecho.pearlSettle"));
    private static final Set<JsonObject> SETTLED = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());

    public interface PearlRoster {
        UUID leader(String army);
        boolean carriesToken(ServerPlayer player, String army);
        boolean refusesUse(ServerPlayer player, String army);
        boolean canLaunch(String army);
        Set<String> staged(String army, Set<Integer> squads);
        BotUnit named(String name);
        String life(String name);
        boolean crew(UUID player);
        String crewName(UUID player);
        void notify(ServerPlayer player, String message);
    }

    private static PearlRoster roster;
    private static int squadSlots;

    private PearlDeployment() {}

    public static void register(PearlRoster membership, int slots) {
        roster = membership;
        squadSlots = slots;
        Hooks.TICK_END.register(PearlDeployment::tick);
        Hooks.ENTITY_UNLOAD.register((entity, world) -> {
            if (!(entity instanceof ThrownEnderpearl) || (entity.getRemovalReason() == null || !entity.getRemovalReason().shouldDestroy())) return;
            Flight flight = FLIGHTS.remove(entity.getUUID());
            if (flight == null) return;
            JsonObject binding = bindings().get(flight.binding()) instanceof JsonObject b ? b : null;
            if (binding != null) {
                for (JsonObject member : PearlRecord.members(binding))
                    if (PearlRecord.text(member, "name").equals(flight.name())) member.addProperty("done", true);
            }
            WorldState.save();
            // 珍珠没落地就没了（掉进虚空 / 被移除）：成员留在待命不动（安全），但要让首领知道（babel 11-05：____S____ 静默卡在待命）
            ModLog.LOG.info("[pearl] {} pearl removed before landing ({}) at {}; member stays on standby", flight.name(), entity.getRemovalReason(), entity.position());
            if (binding != null && notified(world.getServer(), binding) instanceof ServerPlayer lead)
                roster.notify(lead, flight.name() + " 投送失败（珍珠丢失），留在待命");
        });
        Hooks.ENTITY_LOAD.register((entity, world) -> {
            if (entity instanceof ThrownEnderpearl pearl && WorldState.server() == world.getServer()) loaded(pearl);
        });
        Hooks.STARTED.register(Hooks.Phase.LAST, PearlDeployment::startup);
    }

    static JsonObject bindings() {
        return DeploymentClaims.pearls();
    }

    public static int inFlight() { return FLIGHTS.size(); }

    static boolean sending(String army) {
        return bindings().entrySet().stream().anyMatch(e -> e.getValue() instanceof JsonObject b
                && PearlRecord.text(b, "state").equals("sending") && army.equals(army(b)));
    }

    /** 当前首领（pearl_crew §3：权限跟着图腾走，绑定人只作记录）：在线、持有效图腾 */
    private static ServerPlayer commander(MinecraftServer server, String army) {
        UUID id = roster.leader(army);
        ServerPlayer p = id == null ? null : server.getPlayerList().getPlayer(id);
        return p != null && roster.carriesToken(p, army) ? p : null;
    }

    public static String army(JsonObject binding) {
        String id = PearlRecord.text(binding, io.github.noncontextual.playerecho.kits.ArmyToolItem.KEY);
        return id.isEmpty() ? io.github.noncontextual.playerecho.brain.data.ContentRegistry.NULL : id;
    }

    /** 通知谁：当前首领，没有就绑定人 */
    private static ServerPlayer notified(MinecraftServer server, JsonObject binding) {
        ServerPlayer lead = commander(server, army(binding));
        String owner = PearlRecord.text(binding, "owner");
        if (lead != null || owner.isEmpty()) return lead;
        try { return server.getPlayerList().getPlayer(UUID.fromString(owner)); }
        catch (IllegalArgumentException malformed) {
            ModLog.dataFailure(DeploymentClaims.PEARL_KEY + ".owner", malformed);
            return null;
        }
    }

    /**
     * 右键投送竿。有效投送谁拿着都能扔，竿永远投它标记的那支军队（generation_1206 G3.3、G3.4）；没有有效投送时，不带这支军队信物的人
     * 当普通钓竿用：返回 false，调用方不拦这一下右键
     */
    public static boolean use(ServerPlayer player, ItemStack rod) {
        String army = io.github.noncontextual.playerecho.kits.ArmyToolItem.army(rod);
        String id = DeploymentRod.binding(rod);
        if (!(bindings().get(id) instanceof JsonObject bound && PearlRecord.text(bound, "state").equals("bound") && army.equals(army(bound)))
                && !roster.carriesToken(player, army)) return false;
        if (roster.refusesUse(player, army)) return true;
        if (DeploymentRod.marked(rod)) SpokeSupplies.orbitalAppearance(rod);
        if (player.getMainHandItem() != rod) { roster.notify(player, "请先把钓竿取出并拿在主手"); return true; }
        if (id.isEmpty()) { roster.notify(player, "先左键选编队绑定这根钓竿"); return true; }
        if (!(bindings().get(id) instanceof JsonObject binding)) { roster.notify(player, "投送记录不存在，请重新绑定"); return true; }
        if (!army.equals(army(binding))) { roster.notify(player, "钓竿与投送记录不属于同一支军队"); return true; }
        if (!PearlRecord.valid(binding, squadSlots)) { binding.addProperty("state", "invalid"); WorldState.save(); roster.notify(player, "投送记录已失效，请重新核对绑定"); return true; }
        if (!PearlRecord.text(binding, "state").equals("bound")) { roster.notify(player, "这批投送已提交，不能重复使用"); return true; }
        String busy = DeployBusy.problem(army);
        if (busy != null) { roster.notify(player, busy); return true; }
        if (!(player.pick(128, 1, false) instanceof BlockHitResult hit) || hit.getType() != HitResult.Type.BLOCK) {
            roster.notify(player, "请对准128 格内的方块"); return true;
        }
        ServerLevel world = player.level();
        Vec3 origin = Vec3.atBottomCenterOf(hit.getBlockPos().above()).add(0, SkyDrop.HEIGHT, 0);
        if (!world.getWorldBorder().isWithinBounds(BlockPos.containing(origin)) || origin.y >= world.getMaxY() || !world.isEmptyBlock(BlockPos.containing(origin))) {
            roster.notify(player, "目标上方" + SkyDrop.HEIGHT + "格不是合法发射空间"); return true;
        }
        JsonObject before = binding.deepCopy();
        JsonArray members = resolve(binding, world, player);
        if (members.isEmpty()) {
            roster.notify(player, PearlRecord.crew(binding).isEmpty() ? "所选编队暂无待命 Bot" : "所选编队暂无待命 Bot，所选队员也不在场"); return true;
        }
        binding.add("members", members);
        var active = members.asList().stream().map(com.google.gson.JsonElement::getAsJsonObject).toList();
        for (JsonObject member : active) {
            if (PearlRecord.player(member)) continue;
            BotUnit unit = roster.named(PearlRecord.text(member, "name"));
            if (unit == null || !unit.command.held() || !PearlRecord.text(member, "life").equals(unit.incarnation) || DeploymentReservations.reserved(PearlRecord.text(member, "name"))) {
                restore(binding, before);
                roster.notify(player, "绑定成员尚未上线或已改变，请重新核对编队"); return true;
            }
        }
        StrikeSettings settings = NullStrike.settings(player);
        // 散布按施放者、成员名与 tick 定种子（determinism.md §4）：原来取 world.getRandom()，它被原版各处消耗、按 nanoTime 起种，同一局两次运行落点不同
        long scatterSeed = world.getServer().getTickCount() * 31L + player.getGameProfile().name().hashCode();
        for (JsonObject member : active) scatterSeed = scatterSeed * 31 + PearlRecord.text(member, "name").hashCode();
        java.util.Random scatter = new java.util.Random(scatterSeed);
        for (int i = 0; i < active.size(); i++) {
            Vec3 velocity = velocity(i, active.size(), scatter::nextInt);
            JsonObject m = active.get(i);
            m.addProperty("vx", velocity.x); m.addProperty("vy", velocity.y); m.addProperty("vz", velocity.z);
        }
        binding.addProperty("world", WorldScope.id(world));
        binding.addProperty("x", origin.x); binding.addProperty("y", origin.y); binding.addProperty("z", origin.z);
        binding.addProperty("batch", members.size());
        binding.addProperty("gap", settings.deployGap);
        binding.addProperty("cursor", 0);
        binding.addProperty("state", "sending");
        NEXT.put(id, 0);
        int emitted = launchBatch(player.level().getServer(), id, binding);
        if (emitted == 0) {
            restore(binding, before);
            WorldState.save();
            roster.notify(player, "珍珠未能发射，钓竿未消耗"); return true;
        }
        // This item is explicitly single-use, including creative and Unbreaking cases.
        rod.shrink(1);
        // 同 Elenisil 数据包：竿换成空气、在施放者处对全服放 item.shield.break（master）
        rodBreak(player);
        long players = active.stream().filter(PearlRecord::player).count();
        roster.notify(player, "已提交珍珠投送 " + active.size() + " 名" + (players == 0 ? "" : "（含队员 " + players + " 人）"));
        return true;
    }

    /** 一次性竿用完（珍珠炮 / 生物炮共用） */
    static void rodBreak(ServerPlayer player) {
        player.level().playSound(null, player.getX(), player.getY(), player.getZ(), net.minecraft.sounds.SoundEvents.SHIELD_BREAK,
                net.minecraft.sounds.SoundSource.MASTER, 1, 1);
    }

    /** 他的 0 引信 TNT 在原点爆开的声音与粒子：只有效果，不伤人、不破坏，推力已算进初速（PearlScatter） */
    static void burstEffect(ServerLevel world, Vec3 at) {
        world.playSound(null, at.x, at.y, at.z, net.minecraft.sounds.SoundEvents.GENERIC_EXPLODE, net.minecraft.sounds.SoundSource.BLOCKS,
                4, (1 + (world.getRandom().nextFloat() - world.getRandom().nextFloat()) * 0.2f) * 0.7f);
        world.sendParticles(net.minecraft.core.particles.ParticleTypes.EXPLOSION_EMITTER, true, true, at.x, at.y, at.z, 1, 0, 0, 0, 0);
    }

    private static JsonArray resolve(JsonObject binding, ServerLevel world, ServerPlayer leader) {
        MinecraftServer server = world.getServer();
        List<UUID> crew = new ArrayList<>();
        for (UUID id : PearlRecord.crew(binding)) {
            ServerPlayer p = server.getPlayerList().getPlayer(id);
            if (p != null && p != leader && roster.crew(id) && WorldScope.same(p, world)) crew.add(id);
        }
        return PearlRecord.resolve(roster.staged(army(binding), new HashSet<>(PearlRecord.squads(binding))), DeploymentReservations::reserved, name -> {
            BotUnit unit = roster.named(name);
            ServerPlayer body = unit == null ? null : server.getPlayerList().getPlayer(unit.id);
            return unit != null && unit.command.held() && (body == null || !EquipmentEscrow.held(body)) ? unit.incarnation : null;
        }, crew);
    }

    public static Vec3 velocity(int index, int count, java.util.function.IntUnaryOperator rng) {
        var velocity = PearlScatter.velocity(index, count, rng);
        return new Vec3(velocity.x(), velocity.y(), velocity.z());
    }

    private static void restore(JsonObject destination, JsonObject source) {
        for (String key : new ArrayList<>(destination.keySet())) destination.remove(key);
        source.entrySet().forEach(entry -> destination.add(entry.getKey(), entry.getValue().deepCopy()));
    }

    private static void startup(MinecraftServer server) {
        recover(server);
        // Entity-load events can precede WorldState.load during startup; catch marked orphans already loaded.
        for (ServerLevel world : server.getAllLevels()) {
            List<ThrownEnderpearl> marked = new ArrayList<>();
            for (var entity : world.getAllEntities()) if (entity instanceof ThrownEnderpearl pearl && pearl.getTags().contains(PEARL_TAG)) marked.add(pearl);
            marked.forEach(PearlDeployment::loaded);
        }
    }

    private static void loaded(ThrownEnderpearl pearl) {
        for (var entry : bindings().entrySet()) if (entry.getValue() instanceof JsonObject binding)
            for (JsonObject member : PearlRecord.members(binding)) if (PearlRecord.text(member, "pearl").equals(pearl.getStringUUID())) {
                String name = PearlRecord.text(member, "name"), life = PearlRecord.text(member, "life");
                if (PearlRecord.done(member) || !life.equals(roster.life(name)) || !Set.of("sending", "consumed").contains(PearlRecord.text(binding, "state"))) {
                    member.addProperty("done", true); FLIGHTS.remove(pearl.getUUID()); pearl.discard(); WorldState.save();
                } else FLIGHTS.put(pearl.getUUID(), new Flight(entry.getKey(), name, life, pearl.getUUID()));
                return;
            }
        if (pearl.getTags().contains(PEARL_TAG)) pearl.discard();
    }

    private static void recover(MinecraftServer server) {
        boolean changed = false;
        for (var entry : new ArrayList<>(bindings().entrySet())) {
            if (!(entry.getValue() instanceof JsonObject binding)) {
                JsonObject invalid = new JsonObject(); invalid.addProperty("state", "invalid"); invalid.add("raw", entry.getValue().deepCopy());
                bindings().add(entry.getKey(), invalid); changed = true; continue;
            }
            if (pearlSettle && SETTLED.contains(binding)) continue;
            String state = PearlRecord.text(binding, "state");
            if (state.equals("invalid")) continue;
            if (!PearlRecord.valid(binding, squadSlots)) { binding.addProperty("state", "invalid"); changed = true; continue; }
            if (!Set.of("bound", "sending", "consumed").contains(state)) continue;
            var members = PearlRecord.members(binding);
            boolean live = false;
            for (JsonObject member : members) {
                if (PearlRecord.player(member)) continue;
                String name = PearlRecord.text(member, "name"), life = PearlRecord.text(member, "life");
                if (!life.equals(roster.life(name)) && !PearlRecord.done(member)) { member.addProperty("done", true); changed = true; }
                if (!member.has("pearl")) continue;
                UUID id = UUID.fromString(PearlRecord.text(member, "pearl"));
                if (PearlRecord.done(member)) FLIGHTS.remove(id);
                for (ServerLevel world : server.getAllLevels()) if (world.getEntity(id) instanceof ThrownEnderpearl pearl) {
                    live = true;
                    if (PearlRecord.done(member)) pearl.discard();
                    else FLIGHTS.putIfAbsent(id, new Flight(entry.getKey(), name, life, id));
                }
            }
            // v2 未发射前没有 members，不算「全部移除」
            boolean allDone = !members.isEmpty() && members.stream().allMatch(PearlRecord::done);
            if (allDone && !state.equals("consumed")) {
                binding.addProperty("state", state.equals("bound") ? "invalid" : "consumed"); changed = true;
            }
            if (pearlSettle && allDone && !live && PearlRecord.text(binding, "state").equals("consumed")) SETTLED.add(binding);
        }
        if (changed) WorldState.save();
    }

    private static void tick(MinecraftServer server) {
        recover(server);
        for (var entry : new ArrayList<>(bindings().entrySet())) if (entry.getValue() instanceof JsonObject binding
                && PearlRecord.text(binding, "state").equals("sending")) launchBatch(server, entry.getKey(), binding);
    }

    private static int launchBatch(MinecraftServer server, String id, JsonObject binding) {
        String army = army(binding);
        if (!roster.canLaunch(army)) return 0;
        if (!PearlRecord.valid(binding, squadSlots)) { binding.addProperty("state", "invalid"); WorldState.save(); return 0; }
        // 发射人 = 当前首领（pearl_crew §3）；首领换人后新首领在线就接着放完，没人持图腾就停住，卸任时由 standDown 取消
        ServerPlayer leader = commander(server, army);
        if (leader == null || server.getTickCount() < NEXT.getOrDefault(id, 0)) return 0;
        Identifier dimension = Identifier.tryParse(PearlRecord.text(binding, "world"));
        if (dimension == null) { binding.addProperty("state", "invalid"); WorldState.save(); return 0; }
        ServerLevel world = server.getLevel(ResourceKey.create(Registries.DIMENSION, dimension));
        if (world == null) return 0;
        JsonObject before = binding.deepCopy();
        JsonArray members = binding.getAsJsonArray("members");
        int cursor = binding.get("cursor").getAsInt(), end = Math.min(members.size(), cursor + binding.get("batch").getAsInt());
        List<Launch> launches = new ArrayList<>();
        List<Runnable> skips = new ArrayList<>();
        for (; cursor < end; cursor++) {
            JsonObject member = members.get(cursor).getAsJsonObject();
            if (PearlRecord.done(member) || member.has("pearl")) continue;
            if (PearlRecord.player(member)) {
                // 玩家一发出即记 done（没有待命态），珍珠是普通的玩家珍珠、不进 FLIGHTS
                member.addProperty("done", true);
                UUID crewId = UUID.fromString(PearlRecord.text(member, "player"));
                ServerPlayer crew = server.getPlayerList().getPlayer(crewId);
                String why = crewProblem(crew, crewId, world, army);
                if (why == null) launches.add(new Launch(member, crew, UUID.randomUUID()));
                else skips.add(() -> skipped(server, leader, crew, crewId, why));
                continue;
            }
            String name = PearlRecord.text(member, "name"), life = PearlRecord.text(member, "life");
            BotUnit unit = roster.named(name);
            ServerPlayer owner = unit == null ? null : server.getPlayerList().getPlayer(unit.id);
            if (unit == null && life.equals(roster.life(name))) break;
            if (owner == null || !unit.command.held() || !unit.incarnation.equals(life)) { member.addProperty("done", true); continue; }
            UUID pearl = UUID.randomUUID();
            member.addProperty("pearl", pearl.toString());
            launches.add(new Launch(member, owner, pearl));
        }
        binding.addProperty("cursor", cursor);
        if (cursor == members.size()) binding.addProperty("state", "consumed");
        // The cursor and exact entity IDs must reach disk before any entity enters the world.
        if (!WorldState.save()) { restore(binding, before); return 0; }
        skips.forEach(Runnable::run);
        int emitted = 0;
        for (Launch launch : launches) {
            JsonObject member = launch.member();
            if (PearlRecord.player(member)) { if (launchPlayer(world, binding, launch)) emitted++; continue; }
            ThrownEnderpearl pearl = new ThrownEnderpearl(world, launch.owner(), new ItemStack(Items.ENDER_PEARL));
            pearl.setUUID(launch.id());
            pearl.addTag(PEARL_TAG);
            pearl.setPos(binding.get("x").getAsDouble(), binding.get("y").getAsDouble(), binding.get("z").getAsDouble());
            pearl.setDeltaMovement(new Vec3(member.get("vx").getAsDouble(), PearlRecord.vertical(member), member.get("vz").getAsDouble()));
            var concealment = EntryConcealment.begin(launch.owner(), roster.named(PearlRecord.text(member, "name")));
            if (!world.addFreshEntity(pearl)) { concealment.rollback(); pearl.discard(); member.addProperty("done", true); continue; }
            member.addProperty("launched", true); emitted++;
            FLIGHTS.put(pearl.getUUID(), new Flight(id, PearlRecord.text(member, "name"), PearlRecord.text(member, "life"), pearl.getUUID()));
        }
        if (emitted > 0) burstEffect(world, new Vec3(binding.get("x").getAsDouble(), binding.get("y").getAsDouble(), binding.get("z").getAsDouble()));
        NEXT.put(id, server.getTickCount() + binding.get("gap").getAsInt());
        WorldState.save();
        return emitted;
    }

    /** Called immediately before vanilla's actual teleport/landing, not an animation. */
    public static void landing(ThrownEnderpearl pearl) {
        Flight flight = FLIGHTS.remove(pearl.getUUID());
        if (flight == null) return;
        BotUnit unit = roster.named(flight.name());
        if (unit != null && unit.incarnation.equals(flight.life()) && pearl.getOwner() instanceof ServerPlayer owner && owner.getUUID().equals(unit.id)) {
            EntryActions.leaveStaging(owner, unit);
        }
        if (bindings().get(flight.binding()) instanceof JsonObject b) for (JsonObject member : PearlRecord.members(b))
            if (PearlRecord.text(member, "name").equals(flight.name())) member.addProperty("done", true);
        WorldState.markDirty();
    }

    /** 发射那一刻对队员的再校验（pearl_crew §6）；null = 可以投送 */
    private static String crewProblem(ServerPlayer crew, UUID id, ServerLevel world, String army) {
        if (crew == null || crew.isRemoved() || !crew.isAlive()) return "不在线";
        if (!roster.crew(id)) return "已退出队员登记";
        if (!WorldScope.same(crew, world)) return "不在同一维度";
        if (crew.isSleeping()) return "正在睡觉";
        if (crew.isPassenger()) return "正在骑乘";
        if (crew.getUUID().equals(roster.leader(army))) return "现在是首领";
        return null;
    }

    private static void skipped(MinecraftServer server, ServerPlayer leader, ServerPlayer crew, UUID id, String why) {
        String name = crew != null ? crew.getName().getString() : roster.crewName(id);
        roster.notify(leader, "队员 " + name + " " + why + "，本次未投送");
        if (crew != null) roster.notify(crew, "你" + why + "，本次珍珠投送跳过了你");
        ModLog.LOG.info("[pearl] crew {} skipped: {}", name, why);
    }

    /** 玩家照兵的发射：先传到发射点，再发一颗归他所有的普通珍珠，同一散布 */
    private static boolean launchPlayer(ServerLevel world, JsonObject binding, Launch launch) {
        ServerPlayer crew = launch.owner();
        JsonObject member = launch.member();
        double x = binding.get("x").getAsDouble(), y = binding.get("y").getAsDouble(), z = binding.get("z").getAsDouble();
        if (!crew.teleportTo(world, x, y, z, Set.of(), crew.getYRot(), crew.getXRot(), false)) {
            skipped(world.getServer(), commander(world.getServer(), army(binding)), crew, crew.getUUID(), "无法传到发射点");
            return false;
        }
        ThrownEnderpearl pearl = new ThrownEnderpearl(world, crew, new ItemStack(Items.ENDER_PEARL));
        pearl.setUUID(launch.id());
        pearl.setPos(x, y, z);
        pearl.setDeltaMovement(new Vec3(member.get("vx").getAsDouble(), PearlRecord.vertical(member), member.get("vz").getAsDouble()));
        if (!world.addFreshEntity(pearl)) {
            pearl.discard();
            skipped(world.getServer(), commander(world.getServer(), army(binding)), crew, crew.getUUID(), "珍珠未能发射");
            return false;
        }
        member.addProperty("launched", true);
        roster.notify(crew, "珍珠投送：已把你送出");
        return true;
    }

    /** 没有在线首领满 600 tick（T5，pearl_crew §3，作者 11-06）：发射中的批次里没发出的成员取消（兵留待命），记录置 consumed，不再挡住全服出兵 */
    public static void standDown(MinecraftServer server, String army) {
        cancelUnsent(server, army, "没有首领");
    }

    /** 军队解散（Dismissal.disband）：names = 要送走的兵。它们在各绑定里的名额作废、还在飞的珍珠丢弃；NULL 军发射中的批次取消 */
    public static void disbanded(MinecraftServer server, String army, Set<String> names) {
        detach(server, names);
        cancelUnsent(server, army, "军队已解散");
    }

    public static void cancelUnsent(MinecraftServer server, String reason) {
        cancelUnsent(server, io.github.noncontextual.playerecho.brain.data.ContentRegistry.NULL, reason);
    }

    private static void cancelUnsent(MinecraftServer server, String army, String reason) {
        boolean changed = false;
        for (var entry : bindings().entrySet()) {
            if (!(entry.getValue() instanceof JsonObject binding) || !army.equals(army(binding)) || !PearlRecord.text(binding, "state").equals("sending")) continue;
            int cancelled = 0;
            for (JsonObject member : PearlRecord.members(binding)) {
                if (PearlRecord.done(member) || member.has("pearl")) continue;
                member.addProperty("done", true);
                cancelled++;
                if (PearlRecord.player(member) && server.getPlayerList().getPlayer(UUID.fromString(PearlRecord.text(member, "player"))) instanceof ServerPlayer crew)
                    roster.notify(crew, reason + "，珍珠投送已取消");
            }
            binding.addProperty("state", "consumed");
            NEXT.remove(entry.getKey());
            changed = true;
            ModLog.LOG.info("[pearl] {}: batch {} cancelled, {} unsent members stay on standby", reason, entry.getKey(), cancelled);
            if (notified(server, binding) instanceof ServerPlayer owner)
                roster.notify(owner, reason + "，珍珠投送已取消，未发出的 " + cancelled + " 名留在待命");
        }
        if (changed) WorldState.save();
    }

    public static void detach(MinecraftServer server, Set<String> names) {
        for (var entry : bindings().entrySet()) if (entry.getValue() instanceof JsonObject b && b.get("members") instanceof JsonArray) {
            boolean touched = false;
            for (JsonObject member : PearlRecord.members(b)) {
                if (!names.contains(PearlRecord.text(member, "name"))) continue;
                member.addProperty("done", true); touched = true;
                UUID pearl;
                try { pearl = UUID.fromString(PearlRecord.text(member, "pearl")); }
                catch (IllegalArgumentException malformed) {
                    ModLog.dataFailure(DeploymentClaims.PEARL_KEY + ".members.pearl", malformed);
                    continue;
                }
                for (ServerLevel world : server.getAllLevels()) {
                    var entity = world.getEntity(pearl);
                    if (entity != null) { FLIGHTS.remove(entity.getUUID()); entity.discard(); }
                }
            }
            if (touched && PearlRecord.text(b, "state").equals("bound") && PearlRecord.members(b).stream().allMatch(PearlRecord::done)) b.addProperty("state", "invalid");
        }
    }

    /** 停服后（STOPPED），RuntimeState 按登记顺序调（AG1128 R6 S-T1） */
    public static void runtimeStopped(net.minecraft.server.MinecraftServer server) {
        FLIGHTS.clear(); NEXT.clear(); SETTLED.clear();
    }
}
