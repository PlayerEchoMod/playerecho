package io.github.noncontextual.playerecho.deploy;

import io.github.noncontextual.playerecho.kits.FactionDefs;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.unit.StealthArrival;
import io.github.noncontextual.playerecho.kits.EquipmentEscrow;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.brain.mech.StandingSite;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import net.minecraft.world.item.ItemStack;
import io.github.noncontextual.playerecho.world.WorldState;
import io.github.noncontextual.playerecho.platform.Hooks;
import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import io.github.noncontextual.playerecho.brain.mech.ItemCaps;

public final class StealthDeployment {
    private record Target(ServerLevel world, Vec3 point) {}
    private static final Map<String, Integer> STARTED = new HashMap<>();
    private static final Map<String, Integer> REVEAL_REQUESTED = new HashMap<>();
    public static final int WARMUP_TICKS = 100;
    private static final int LONG_INVISIBILITY_TICKS = 9600;
    /** DEP1206 裁决 5：等首领左键现身的批次落地满这么久自动现身 */
    public static final int REVEAL_FALLBACK_TICKS = 6000;
    private static final Set<String> TRANSPORT = Set.of("active", "concealed", "warming", "landing");
    private static final Set<UUID> ARRIVAL = new java.util.HashSet<>();
    private static final Map<UUID, Follow> FOLLOW = new HashMap<>();
    private static int followEpoch = -1;
    // Cache contains journal references only; member.follow is the sole durable authority.
    private record Follow(String task, JsonObject batch, JsonObject member) {}
    // active/landing are durable write-ahead states, never replayed after a process restart.
    static final Set<String> LIVE = Set.of("active", "concealed", "warming", "landing", "landed", "revealing");

    public interface StealthRoster {
        boolean ledBy(String faction, UUID player);
        UUID leader(String faction);
        boolean leaderGone(String faction, int tick);
        boolean allowsHorn(String faction);
        String refusal(String faction);
        boolean carries(ServerPlayer player, String faction);
        Set<String> staged(String faction, Set<Integer> squads);
        BotUnit named(String name);
        BotUnit actor(ServerPlayer player);
        String unitRefusal(BotUnit unit);
        boolean commands(ServerPlayer player, BotUnit unit);
        boolean listed(BotUnit unit, String name);
        IssuedOrder issuedOrder(String faction, String name);
        boolean sameOrder(BotUnit unit, String name, int squad, int sequence);
        DropRules dropRules(String faction);
    }

    public interface Horn {
        JsonObject preferences(ServerPlayer player);
        void refresh(ServerPlayer player);
        boolean marked(ItemStack stack);
        void notify(ServerPlayer player, String message);
    }

    public record IssuedOrder(int squad, int sequence) {}
    public record DropRules(StealthSites.Spacing sites, boolean auto, int dropHeight, int slowFallTicks, int invisibilityTicks,
                            io.github.noncontextual.playerecho.kits.FactionDefs.EntryRide ride) {
        boolean airdrop() { return dropHeight > 0; }
    }

    private static StealthRoster roster;
    private static Horn horns;

    private StealthDeployment() {}

    /** 成员行上的「首领下了新仪态，当场显装」（落盘；落地前记下的等落地后再显装） */
    public static final String REVEAL_NOW = "revealNow";
    /** 批次记录上的键：这一批到位后自己穿甲，不等首领左键（阵营文件 deploy.horn.reveal = auto） */
    public static final String AUTO_GEAR = "autoGear";

    /**
     * 首领给范围里的编队下了新仪态（作者 11-08：隐身投送的 脱甲 + 空手 就是仪态，新下的仪态当场替换它）：这些编队里还托管着装备的投送成员记上当场显装，
     * 由 tick 走号角左键同一段显装（东西回背包、盔甲走穿甲那一段）。返回记上的成员行（调用方存档失败时撤回）；不存档
     */
    public static List<JsonObject> revealForPosture(java.util.function.Predicate<String> inScope) {
        var marked = new ArrayList<JsonObject>();
        for (var row : batches().entrySet()) {
            if (!(row.getValue() instanceof JsonObject record) || !PearlRecord.text(record, "kind").equals("stealth") || record.has("interrupted")
                    || !Set.of("warming", "landing", "landed", "revealing").contains(PearlRecord.text(record, "state"))) continue;
            for (var member : PearlRecord.members(record)) {
                String name = PearlRecord.text(member, "name").toLowerCase(java.util.Locale.ROOT);
                if (PearlRecord.done(member) || member.has(REVEAL_NOW) || !inScope.test(name)) continue;
                member.addProperty(REVEAL_NOW, true);
                marked.add(member);
            }
        }
        return marked;
    }

    public static void register(StealthRoster membership, Horn control) {
        roster = membership;
        horns = control;
        Hooks.TICK_END.register(StealthDeployment::tick);
    }

    static JsonObject batches() {
        return DeploymentClaims.batches();
    }

    /** army 分配好、还没送出的那一批（每支军队一批；号角带军队标记，只送自己那支的，S4.5）。谁拿着号角都一样（generation_1206 G3.3） */
    private static String prepared(ServerPlayer player, String faction) {
        for (var row : batches().entrySet()) if (row.getValue() instanceof JsonObject record && PearlRecord.text(record, "kind").equals("stealth")
                && faction.equals(army(record)) && PearlRecord.text(record, "state").equals("prepared")) return row.getKey();
        return "";
    }

    /**
     * 这一批是他的：他是批次所属军队的首领或归属人。记录里的 owner 只留作记录（谁分配的），信物换了人，批次跟着信物走（S2.6）。
     * 这里只管「是谁的」（号角显示哪种模式、找哪一批）；能不能执行，各入口另查他此刻带没带着信物
     */
    private static boolean own(ServerPlayer player, JsonObject record) {
        if (!PearlRecord.text(record, "kind").equals("stealth")) return false;
        return roster.ledBy(army(record), player.getUUID());
    }

    /** 批次属于哪支军队；这一版之前的记录没有这个键 = NULL 军 */
    public static String army(JsonObject record) {
        String id = PearlRecord.text(record, "army");
        return id.isEmpty() ? ContentRegistry.NULL : id;
    }

    /**
     * 批次归军队的现任首领（army_model S2.6），日志里的 owner 不再决定权限；但它写着却不是 UUID 就是日志坏了：照原来的规矩拒绝接近、整批中断归还
     *（坏日志只拒绝、不抛出、不删命；ac_stealth_approach_bad_journal）
     */
    private static boolean badOwner(JsonObject record) {
        if (!record.has("owner")) return false;
        try { java.util.UUID.fromString(PearlRecord.text(record, "owner")); return false; } catch (RuntimeException bad) {
            ModLog.dataFailure(DeploymentClaims.BATCH_KEY + ".owner", bad);
            return true;
        }
    }

    private static ServerPlayer leader(MinecraftServer server, JsonObject record) {
        UUID leader = roster.leader(army(record));
        return leader == null ? null : server.getPlayerList().getPlayer(leader);
    }

    /** 推进这一批的人：首领在线用首领，否则仍带着本军号角 / 信物的吹号人（DEP1206 第 3 轮，G3、C21） */
    private static ServerPlayer actor(MinecraftServer server, JsonObject record) {
        var lead = leader(server, record);
        if (lead != null) return lead;
        try {
            var blower = record.has("blower") ? server.getPlayerList().getPlayer(UUID.fromString(PearlRecord.text(record, "blower"))) : null;
            return blower != null && roster.carries(blower, army(record)) ? blower : null;
        } catch (IllegalArgumentException invalid) {
            ModLog.dataFailure(DeploymentClaims.BATCH_KEY + ".blower", invalid);
            return null;
        }
    }

    /** 成员核对用的指挥人：不是本军首领的（吹号的人）不查指挥权，只认批次名单 */
    private static ServerPlayer commander(JsonObject record, ServerPlayer actor) {
        return actor != null && roster.ledBy(army(record), actor.getUUID()) ? actor : null;
    }

    /** DeployBusy：这支军队有一批隐身投送正在送（落地之前） */
    public static boolean transporting(String army) {
        for (var row : batches().entrySet()) if (row.getValue() instanceof JsonObject record
                && PearlRecord.text(record, "kind").equals("stealth") && !record.has("interrupted")
                && TRANSPORT.contains(PearlRecord.text(record, "state")) && army.equals(army(record))) return true;
        return false;
    }

    public static boolean active(ServerPlayer player) {
        for (var row : batches().entrySet()) if (row.getValue() instanceof JsonObject record && own(player, record) && !record.has("interrupted")
                && LIVE.contains(PearlRecord.text(record, "state"))) return true;
        return false;
    }

    /** 分配好的编队此刻在待命区可出的人数（DEP1206 裁决 5：分配不锁兵，吹响时有多少出多少） */
    public static int ready(ServerPlayer player, String faction) {
        String id = prepared(player, faction);
        return id.isEmpty() ? 0 : available(player, faction, batches().getAsJsonObject(id)).size();
    }

    /** 这次分配此刻能出的兵：分配的编队里在待命区、没被别的出兵占着、身上没有托管装备的 */
    private static List<String> available(ServerPlayer leader, String faction, JsonObject record) {
        var names = roster.staged(faction, new java.util.HashSet<>(PearlRecord.squads(record)));
        var server = leader.level().getServer();
        var out = new ArrayList<String>();
        for (String name : names) {
            var unit = roster.named(name);
            var actor = unit == null ? null : server.getPlayerList().getPlayer(unit.id);
            if (unit == null || actor == null || !actor.isAlive() || actor.isRemoved() || !unit.command.held() || roster.unitRefusal(unit) != null
                    || !roster.listed(unit, name) || EquipmentEscrow.held(actor) || DeploymentReservations.reserved(name)) continue;
            out.add(name);
        }
        out.sort(null);
        return out;
    }

    public static String binding(ServerPlayer player, String faction) {
        String id = prepared(player, faction);
        return id.isEmpty() ? "" : id + ":" + PearlRecord.text(batches().getAsJsonObject(id), "revision");
    }

    public static String prepareBatch(ServerPlayer player, String faction, Set<Integer> squads) {
        String eraNo = roster.refusal(faction);
        if (eraNo != null) return eraNo;
        if (!roster.carries(player, faction)) return "没有首领权限";
        Set<String> names = roster.staged(faction, squads);
        if (names.isEmpty()) return "所选编队没有待命 Bot";
        String oldId = prepared(player, faction);
        JsonObject record = new JsonObject();
        record.addProperty("kind", "stealth"); record.addProperty("state", "prepared"); record.addProperty("owner", player.getStringUUID());
        if (!ContentRegistry.NULL.equals(faction)) record.addProperty("army", faction);
        record.addProperty("revision", UUID.randomUUID().toString());
        JsonArray members = new JsonArray();
        for (String name : names.stream().sorted().toList()) {
            var unit = roster.named(name);
            if (unit == null) return "Bot 还没上线，请稍后重新分配";
            String unitNo = roster.unitRefusal(unit);
            if (unitNo != null) return unitNo;
            if (!roster.commands(player, unit) || !unit.command.held()) return "所选 Bot 不是你的待命 Bot";
            JsonObject member = new JsonObject(); member.addProperty("name", name); member.addProperty("life", unit.incarnation);
            members.add(member);
        }
        record.add("members", members);
        var chosen = new JsonArray();
        squads.stream().sorted().forEach(chosen::add);
        record.add("squads", chosen);
        String id = oldId.isEmpty() ? UUID.randomUUID().toString() : oldId;
        var before = batches().get(id);
        batches().add(id, record);
        if (!WorldState.save()) {
            if (before == null) batches().remove(id); else batches().add(id, before);
            DeploymentReservations.invalidate(); return "保存失败，未分配待命 Bot";
        }
        horns.refresh(player);
        return "已分配隐身投送 " + names.size() + " 名";
    }

    /** 这支军队解散（Dismissal.disband）：它的隐身批次都结束——没开始的取消，进行中的走中断（装备还回身上、人回待命位置） */
    public static void disbanded(MinecraftServer server, String faction) {
        cancelUnfinished(server, faction, null);
    }

    private static void cancelUnfinished(MinecraftServer server, String faction, String notice) {
        boolean changed = false;
        for (var row : batches().entrySet()) {
            if (!(row.getValue() instanceof JsonObject record) || !PearlRecord.text(record, "kind").equals("stealth") || !faction.equals(army(record))) continue;
            String state = PearlRecord.text(record, "state");
            if (state.equals("prepared")) { record.addProperty("state", "cancelled"); changed = true; }
            else if (Set.of("active", "concealed", "warming").contains(state)) { interrupt(server, record); changed = true; }
            else continue;
            ServerPlayer owner = null;
            try { owner = server.getPlayerList().getPlayer(UUID.fromString(PearlRecord.text(record, "owner"))); }
            catch (IllegalArgumentException malformed) {
                ModLog.dataFailure(DeploymentClaims.BATCH_KEY + ".owner", malformed);
            }
            if (owner != null) { if (notice != null) horns.notify(owner, notice); horns.refresh(owner); }
        }
        if (changed) { DeploymentReservations.invalidate(); WorldState.save(); }
    }

    public static String cancelPrepared(ServerPlayer player, String faction) {
        String id = prepared(player, faction);
        if (id.isEmpty()) return "没有待命的隐身批次";
        var record = batches().getAsJsonObject(id);
        record.addProperty("state", "cancelled");
        if (!WorldState.save()) { record.addProperty("state", "prepared"); DeploymentReservations.invalidate(); return "保存失败，保留原分配"; }
        horns.refresh(player);
        return "已解除隐身投送分配";
    }

    /** army = 吹响的那支号角标记的军队：只送它分配好的那一批 */
    public static String start(ServerPlayer leader, String faction) {
        String problem = startProblem(leader, faction);
        if (problem != null) return problem;
        String id = prepared(leader, faction);
        Target target = target(leader);
        if (target == null) return "投送目标不可用，请检查目标玩家或准星方块";
        var record = batches().getAsJsonObject(id);
        var names = available(leader, faction, record);
        if (names.isEmpty()) return "分配的编队此刻没有可出的待命 Bot";
        JsonObject before = record.deepCopy();
        record.addProperty("blower", leader.getStringUUID());
        var rows = new JsonArray();
        var players = new ArrayList<ServerPlayer>();
        for (String name : names) {
            var unit = roster.named(name);
            JsonObject member = new JsonObject(); member.addProperty("name", name); member.addProperty("life", unit.incarnation);
            rows.add(member);
            players.add(leader.level().getServer().getPlayerList().getPlayer(unit.id));
        }
        record.add("members", rows);
        var members = PearlRecord.members(record);
        boolean approach = approaching(horns.preferences(leader));
        var targetPlayer = approach ? selectedPlayer(leader.level().getServer(), horns.preferences(leader)) : null;
        if (approach && targetPlayer == null) { batches().add(id, before); return "投送目标玩家不可用"; }
        // 落点多稀、到位后怎么整备是这支军队号角的两个参数（阵营文件 deploy.horn，design/army_model.md S5.2）
        DropRules horn = roster.dropRules(faction);
        var sites = approach ? StealthSites.front(target.world(), front(targetPlayer), players.size(), players.getFirst(), horn.sites())
                : StealthSites.find(target.world(), net.minecraft.core.BlockPos.containing(target.point()), players.size(), players.getFirst(), horn.sites());
        if (sites.size() != players.size()) { batches().add(id, before); return "目标周围安全站位不足，整批保留待命"; }
        record.addProperty("world", WorldScope.id(target.world()));
        point(record, "center", target.point());
        record.addProperty("targetKind", PearlRecord.text(horns.preferences(leader), "targetKind"));
        record.addProperty("targetPlayer", PearlRecord.text(horns.preferences(leader), "targetPlayer"));
        record.addProperty("warmupTicks", WARMUP_TICKS);
        // 到位后自己穿甲的号角（LAW 沉思号角）：记在批次上，重启后照这一批出发时的规则走；没有这个键 = 等首领左键
        if (horn.auto()) record.addProperty(AUTO_GEAR, true);
        for (int i = 0; i < members.size(); i++) {
            var member = members.get(i); var player = players.get(i);
            point(member, "landing", sites.get(i)); point(member, "source", player.position());
            member.addProperty("sourceWorld", WorldScope.id(player));
            member.addProperty("actor", player.getStringUUID());
            if (approach) {
                IssuedOrder order = roster.issuedOrder(faction, PearlRecord.text(member, "name"));
                member.addProperty("orderSquad", order.squad());
                member.addProperty("orderSeq", order.sequence());
            }
            var audit = EquipmentEscrow.Data.CODEC.encodeStart(Kits.ops(leader.level().getServer()),
                    new EquipmentEscrow.Data(id, PearlRecord.text(member, "life"), EquipmentEscrow.snapshot(player))).result();
            if (audit.isEmpty()) { batches().add(id, before); return "装备数据无法保存，未开始投送"; }
            member.add("equipmentAudit", audit.get());
        }
        record.addProperty("state", "active");
        if (!WorldState.save()) { batches().add(id, before); DeploymentReservations.invalidate(); return "保存失败，未开始投送"; }
        try {
            for (int i = 0; i < players.size(); i++) {
                var player = players.get(i);
                player.addEffect(new MobEffectInstance(MobEffects.INVISIBILITY, LONG_INVISIBILITY_TICKS));
                EquipmentEscrow.hide(player, id, PearlRecord.text(members.get(i), "life"));
                // 隐身期间维持 脱甲 + 空手 的装备层（作者 11-07「隐身的时间里需要维持那种姿态」「这个姿态在落地前就开始」）
                var unit = roster.actor(player);
                if (unit != null) unit.stealthStance();
                BotInput.of(player).release(player);
                player.setDeltaMovement(Vec3.ZERO);
            }
            record.addProperty("state", "warming");
            if (!WorldState.save()) { interrupt(leader.level().getServer(), record); return "保存失败，已中止并恢复装备"; }
            STARTED.put(id, leader.level().getServer().getTickCount());
            EntryScene.begin(record, target.world(), target.point(), horn.ride());
            return "已开始隐身投送 " + players.size() + " 名";
        } catch (RuntimeException failure) {
            interrupt(leader.level().getServer(), record);
            ModLog.LOG.error("隐身投送 {} 中断，保留装备恢复记录", id, failure);
            return "投送中断，正在恢复装备";
        }
    }

    public static String startProblem(ServerPlayer leader, String faction) {
        String eraNo = roster.refusal(faction);
        if (eraNo != null) return eraNo;
        String busy = DeployBusy.problem(faction);
        if (busy != null) return busy;
        return prepared(leader, faction).isEmpty() ? "先在出兵设置分配隐身投送的待命编队" : null;
    }

    private static void point(JsonObject record, String key, Vec3 point) {
        var value = new JsonObject(); value.addProperty("x", point.x); value.addProperty("y", point.y); value.addProperty("z", point.z); record.add(key, value);
    }

    private static Vec3 point(JsonObject record, String key) {
        var p = record.getAsJsonObject(key);
        return new Vec3(p.get("x").getAsDouble(), p.get("y").getAsDouble(), p.get("z").getAsDouble());
    }

    private static ServerLevel world(MinecraftServer server, String id) {
        var identifier = Identifier.tryParse(id);
        return identifier == null ? null : server.getLevel(ResourceKey.create(Registries.DIMENSION, identifier));
    }

    private static void interrupt(MinecraftServer server, JsonObject record) {
        EntryScene.end(record);
        String oldState = PearlRecord.text(record, "state");
        boolean pending = false, changed = !record.has("interrupted");
        for (var member : PearlRecord.members(record)) {
            if (PearlRecord.done(member)) continue;
            String actor = PearlRecord.text(member, "actor");
            if (!actor.isEmpty()) { ARRIVAL.remove(UUID.fromString(actor)); FOLLOW.remove(UUID.fromString(actor)); }
            var unit = roster.named(PearlRecord.text(member, "name"));
            var player = unit == null ? null : server.getPlayerList().getPlayer(unit.id);
            if (player == null && !PearlRecord.text(member, "actor").isEmpty())
                player = server.getPlayerList().getPlayer(UUID.fromString(PearlRecord.text(member, "actor")));
            // Offline ownership stays pending; a different incarnation must never be teleported or re-equipped.
            if (player == null || !player.isAlive()) { pending = true; continue; }
            if (unit == null || !unit.incarnation.equals(PearlRecord.text(member, "life"))) {
                if (unit == null) EquipmentEscrow.recover(player);
                else EquipmentEscrow.archiveBeforeRekit(player, unit.incarnation);
                member.addProperty("done", true); changed = true; continue;
            }
            ARRIVAL.remove(player.getUUID()); FOLLOW.remove(player.getUUID());
            unit.nav().disengage("stealth");
            BotInput.of(player).release(player); player.setDeltaMovement(Vec3.ZERO);
            if (!EquipmentEscrow.restore(player)) { pending = true; continue; }
            if (Staging.localSpectator()) {
                var leader = leader(server, record);
                if (!player.isSpectator() && !Staging.returnToPlatform(player, leader == null ? player : leader)) { pending = true; continue; }
            } else {
                ServerLevel source = world(server, PearlRecord.text(member, "sourceWorld"));
                if (source == null || !member.has("source")) { pending = true; continue; }
                Vec3 point = point(member, "source");
                if (!player.teleportTo(source, point.x, point.y, point.z, Set.of(), player.getYRot(), 0, false)) { pending = true; continue; }
            }
            // 中止 = 没投送成：装备照原格回身上，那一层一并去掉（不然回到出发点还按 脱甲 + 空手 再脱一遍）
            unit.endStealthStance();
            Staging.hold(player); unit.command.hold(true); member.addProperty("done", true); changed = true;
        }
        record.addProperty("state", pending ? "revealing" : "interrupted");
        record.addProperty("interrupted", true);
        if (!pending) STARTED.entrySet().removeIf(entry -> {
            if (batches().get(entry.getKey()) != record) return false;
            REVEAL_REQUESTED.remove(entry.getKey()); return true;
        });
        if (changed || !oldState.equals(PearlRecord.text(record, "state"))) WorldState.save();
    }

    private static boolean sameMember(ServerPlayer owner, JsonObject member, BotUnit unit, ServerPlayer player) {
        return unit != null && player != null && player.isAlive() && !player.isRemoved()
                && unit.incarnation.equals(PearlRecord.text(member, "life")) && (owner == null || roster.commands(owner, unit))
                && unit.command.held() && roster.listed(unit, PearlRecord.text(member, "name"));
    }

    private static boolean landingValid(ServerLevel world, Vec3 site, ServerPlayer player) {
        var cell = net.minecraft.core.BlockPos.containing(site);
        // Integer and partial-block tops have different support cells; inspect only the committed site.
        for (var floor : List.of(cell.below(), cell)) {
            Vec3 actual = StandingSite.stand(world, floor, player);
            if (actual != null && actual.distanceToSqr(site) < 1e-8) return true;
        }
        return false;
    }

    private static boolean land(MinecraftServer server, String id, JsonObject record) {
        // 按这一批所属军队的时期（NULL 军在没有号角的时期时，别的军队的批次照常落地）
        String faction = army(record);
        if (!roster.allowsHorn(faction)) return false;
        var destination = world(server, PearlRecord.text(record, "world"));
        if (destination == null) return false;
        var members = PearlRecord.members(record);
        for (var member : members) {
            var unit = roster.named(PearlRecord.text(member, "name"));
            if (unit != null && roster.unitRefusal(unit) != null) return false;
        }
        if (approaching(record)) {
            var target = selectedPlayer(server, record);
            if (target == null || !WorldScope.same(target, destination)) return false;
            var first = roster.named(PearlRecord.text(members.getFirst(), "name"));
            var body = first == null ? null : server.getPlayerList().getPlayer(first.id);
            if (body == null) return false;
            var sites = StealthSites.front(destination, front(target), members.size(), body, roster.dropRules(faction).sites());
            if (sites.size() != members.size()) return false;
            point(record, "center", target.position());
            for (int i = 0; i < members.size(); i++) point(members.get(i), "landing", sites.get(i));
        }
        DropRules horn = roster.dropRules(faction);
        if (!(horn.ride() instanceof FactionDefs.BurstRide)) {
            for (var member : members) {
                var unit = roster.named(PearlRecord.text(member, "name"));
                var player = unit == null ? null : server.getPlayerList().getPlayer(unit.id);
                if (player == null || !landingValid(destination, point(member, "landing"), player)) return false;
            }
        }
        // Persist transport intent before the first member can change dimensions.
        record.addProperty("state", "landing");
        if (!WorldState.save()) return false;
        Vec3 center = point(record, "center");
        for (var member : members) roster.named(PearlRecord.text(member, "name")).nav().disengage("stealth");
        if (horn.ride() != null) return landByRide(server, id, record, destination, center, horn);
        boolean airdrop = horn.airdrop();
        for (var member : members) {
            var unit = roster.named(PearlRecord.text(member, "name"));
            var player = server.getPlayerList().getPlayer(unit.id);
            Vec3 site = point(member, "landing");
            float yaw = (float) Ballistics.yawTo(center.x - site.x, center.z - site.z, Ballistics.YawFormat.TELEPORT);
            boolean elytra = airdrop && hasElytra(player);
            Vec3 landing = landingSite(destination, site, airdrop ? horn.dropHeight() : 0);
            if (!EntryActions.relocate(player, destination, landing, yaw)) return false;
            if (airdrop) {
                if (elytra) {
                    EquipmentEscrow.restore(player);
                } else {
                    // 无鞘翅步兵：盔甲放进背包，在空中缓降期间由 Bot 自己逐件武装（作者 11-24 硬规则）
                    EquipmentEscrow.restoreArmorToPack(player, new boolean[]{false}, false);
                    if (horn.slowFallTicks() > 0)
                        player.addEffect(new MobEffectInstance(MobEffects.SLOW_FALLING, horn.slowFallTicks(), 0));
                }
                unit.endStealthStance();
            }
            EntryActions.conceal(player, unit, horn.invisibilityTicks());
            if (airdrop) {
                if (approaching(record)) {
                    member.addProperty("follow", true);
                    FOLLOW.put(player.getUUID(), new Follow(id, record, member));
                }
                EntryActions.leaveStaging(player, unit);
                member.addProperty("done", true);
            } else if (approaching(record)) {
                ARRIVAL.add(player.getUUID());
            }
        }
        record.addProperty("state", airdrop ? "complete" : "landed");
        if (!WorldState.save()) return false;
        if (airdrop) {
            STARTED.remove(id);
            REVEAL_REQUESTED.remove(id);
        } else {
            STARTED.put(id, server.getTickCount());
        }
        return true;
    }

    /** 坐着载具入场：先把甲穿回身上再上载具，途中不隐身；送走就算这一批完成 */
    private static boolean landByRide(MinecraftServer server, String id, JsonObject record, ServerLevel destination, Vec3 center, DropRules horn) {
        var riders = new ArrayList<EntryRides.Rider>();
        var batch = new ArrayList<JsonObject>();
        int limit = horn.ride() instanceof FactionDefs.BurstRide burst ? burst.perTick() : Integer.MAX_VALUE;
        boolean more = false;
        var owner = commander(record, actor(server, record));
        for (var member : PearlRecord.members(record)) {
            if (PearlRecord.done(member)) continue;
            if (batch.size() == limit) { more = true; break; }
            var unit = roster.named(PearlRecord.text(member, "name"));
            var player = unit == null ? null : server.getPlayerList().getPlayer(unit.id);
            var site = point(member, "landing");
            if (player == null || unit == null) return false;
            if (horn.ride() instanceof FactionDefs.BurstRide
                    && (!sameMember(owner, member, unit, player)
                    || !validEscrow(player, id, member) || roster.unitRefusal(unit) != null
                    || approaching(record) && !sameOrder(member) || !landingValid(destination, site, player))) return false;
            if (!EquipmentEscrow.restore(player)) return false;
            batch.add(member);
            riders.add(new EntryRides.Rider(player, unit, site));
        }
        for (var rider : riders) {
            rider.unit().endStealthStance();
            rider.player().removeEffect(MobEffects.INVISIBILITY);
        }
        int sent = EntryRides.send(destination, center, riders, horn.ride());
        for (int i = 0; i < batch.size(); i++) {
            var member = batch.get(i);
            var unit = riders.get(i).unit();
            if (horn.ride() instanceof FactionDefs.BurstRide && unit.command.held()) continue;
            if (approaching(record)) {
                member.addProperty("follow", true);
                FOLLOW.put(unit.id, new Follow(id, record, member));
            }
            member.addProperty("done", true);
        }
        if (horn.ride() instanceof FactionDefs.BurstRide && sent != batch.size()) return false;
        if (more) return true;
        EntryScene.end(record);
        record.addProperty("state", "complete");
        STARTED.remove(id);
        REVEAL_REQUESTED.remove(id);
        return WorldState.save();
    }

    /** 玩家是否持有鞘翅（含胸甲位、主背包、以及隐身托管中的装备）：有鞘翅者（如 ShoeBilly_、队长）高空空降时不给缓降 */
    public static boolean hasElytra(ServerPlayer player) {
        if (player == null) return false;
        if (ItemCaps.glider(player.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.CHEST))) return true;
        var inv = player.getInventory();
        for (int i = 0; i < 36; i++) if (ItemCaps.glider(inv.getItem(i))) return true;
        var escrow = EquipmentEscrow.data(player);
        if (escrow != null) for (var e : escrow.items()) if (ItemCaps.glider(e.stack())) return true;
        return false;
    }

    /** summon_v2 §SV2.4 */
    public static boolean arriveFromStaging(ServerPlayer player, BotUnit unit, ServerLevel world, Vec3 site,
                                            float yaw, int slowFallTicks, int invisibilityTicks) {
        if (EquipmentEscrow.held(player)) return false;
        boolean dressed = hasElytra(player); // HORNELY1212
        if (!dressed) EquipmentEscrow.hide(player, "bossHorn", unit.incarnation);
        if (!EntryActions.relocate(player, world, site, yaw)) {
            if (!dressed) EquipmentEscrow.restore(player);
            return false;
        }
        EntryActions.conceal(player, unit, invisibilityTicks);
        if (slowFallTicks > 0) player.addEffect(new MobEffectInstance(MobEffects.SLOW_FALLING, slowFallTicks));
        if (!dressed) {
            unit.stealthStance();
            EquipmentEscrow.unpackHornGear(player);
            unit.endStealthStance();
        }
        EntryActions.leaveStaging(player, unit);
        return true;
    }

    public static boolean arriveAtGround(ServerPlayer player, BotUnit unit, ServerLevel world, Vec3 ground, float yaw,
                                         int height, int slowFallTicks, int invisibilityTicks) {
        int slow = height > 0 && !hasElytra(player) ? slowFallTicks : 0;
        return arriveFromStaging(player, unit, world, landingSite(world, ground, height), yaw, slow, invisibilityTicks);
    }

    private static Vec3 landingSite(ServerLevel world, Vec3 ground, int height) {
        return height <= 0 ? ground : new Vec3(ground.x, safeDropY(world, ground, height), ground.z);
    }

    /** 在落点正上方寻找不卡顶的安全空降高度（至多 site.y + dropHeight，受世界高度与上方实心顶限制） */
    public static double safeDropY(ServerLevel world, Vec3 site, int dropHeight) {
        if (dropHeight <= 0) return site.y;
        int bx = net.minecraft.core.BlockPos.containing(site).getX();
        int bz = net.minecraft.core.BlockPos.containing(site).getZ();
        int baseY = (int) Math.floor(site.y);
        int maxY = Math.min(world.getMaxY() - 2, baseY + dropHeight);
        int bestY = baseY;
        for (int y = baseY + 1; y <= maxY; y++) {
            var feet = new net.minecraft.core.BlockPos(bx, y, bz);
            if (!world.getBlockState(feet).getCollisionShape(world, feet).isEmpty()
                    || !world.getBlockState(feet.above()).getCollisionShape(world, feet.above()).isEmpty()) break;
            bestY = y;
        }
        return bestY;
    }

    private static void tick(MinecraftServer server) {
        for (var row : new ArrayList<>(batches().entrySet())) {
            if (!(row.getValue() instanceof JsonObject record) || !PearlRecord.text(record, "kind").equals("stealth")
                    || !LIVE.contains(PearlRecord.text(record, "state"))) continue;
            try {
                // 没有在线首领（信物掉在地上、在箱子里、首领带着下线）：不满 600 tick 这一批只是暂停——兵没穿甲，不能无限等，
                // 也不该信物一离身就整批作废；有人把信物带上身就接着走，可以接着给那次左键。满 600 tick 中断，装备归还，兵回待命
                //（design/army_model.md §2.1 总则 3、S3.6）。暂停期间各成员的计时照走，恢复后到点的当场显装
                if (!STARTED.containsKey(row.getKey()) || record.has("interrupted")
                        || roster.leaderGone(army(record), server.getTickCount()) || badOwner(record)) { interrupt(server, record); continue; }
                var owner = actor(server, record);
                if (owner == null) {
                    // 暂停着的批次里已经没有一名成员还在（都被遣散 / 换了一条命）：没有可等的，照旧走中断收尾
                    boolean left = false;
                    for (var member : PearlRecord.members(record)) {
                        var unit = PearlRecord.done(member) ? null : roster.named(PearlRecord.text(member, "name"));
                        left |= unit != null && unit.incarnation.equals(PearlRecord.text(member, "life"));
                    }
                    if (!left) interrupt(server, record);
                    continue;
                }
                String oldState = PearlRecord.text(record, "state");
                if (oldState.equals("landing")) {
                    String faction = army(record);
                    var rules = roster.dropRules(faction);
                    var destination = world(server, PearlRecord.text(record, "world"));
                    var target = approaching(record) ? selectedPlayer(server, record) : null;
                    if (!(rules.ride() instanceof FactionDefs.BurstRide) || destination == null || !roster.allowsHorn(faction)
                            || approaching(record) && (target == null || !WorldScope.same(target, destination))
                            || !landByRide(server, row.getKey(), record, destination, point(record, "center"), rules))
                        interrupt(server, record);
                    continue;
                }
                if (oldState.equals("warming")) {
                    boolean valid = true;
                    for (var member : PearlRecord.members(record)) {
                        var unit = roster.named(PearlRecord.text(member, "name"));
                        var player = unit == null ? null : server.getPlayerList().getPlayer(unit.id);
                        var escrow = player == null ? null : EquipmentEscrow.data(player);
                        if (!sameMember(commander(record, owner), member, unit, player) || approaching(record) && !sameOrder(member) || escrow == null || !escrow.task().equals(row.getKey())
                                || !escrow.life().equals(PearlRecord.text(member, "life")) || !player.hasEffect(MobEffects.INVISIBILITY)
                                || !WorldScope.same(player, world(server, PearlRecord.text(member, "sourceWorld")))
                                || player.position().distanceToSqr(point(member, "source")) > .25) { valid = false; break; }
                        BotInput.of(player).release(player); player.setDeltaMovement(Vec3.ZERO);
                    }
                    if (!valid) { interrupt(server, record); continue; }
                    if (server.getTickCount()-STARTED.get(row.getKey()) < WARMUP_TICKS) continue;
                    if (!land(server, row.getKey(), record)) interrupt(server, record);
                    continue;
                }
                if (!Set.of("landed", "revealing").contains(oldState)) { interrupt(server, record); continue; }
                if (approaching(record)) {
                    var target = selectedPlayer(server, record);
                    if (target == null || !WorldScope.same(target, world(server, PearlRecord.text(record, "world")))) {
                        interrupt(server, record); continue;
                    }
                }
                // 到位后自己穿甲的批次（作者 11-14 夜：沉思号角「到位后还是隐身，但会自动穿甲而不用像之前那样左键」）：落地后第一个 tick 就按同一套随机错峰，
                // 之后走的是首领左键之后的同一条路（先穿甲、再拿盾和武器、然后接编队命令），隐身效果不动。「打起来自动显装」作者 11-15 已决定不做并撤回
                if (!record.has("revealRequested") && (record.has(AUTO_GEAR)
                        || server.getTickCount() - STARTED.get(row.getKey()) >= REVEAL_FALLBACK_TICKS)) startReveal(owner, row.getKey(), record);
                boolean pending = false, changed = false, interrupted = false;
                for (var member : PearlRecord.members(record)) {
                    if (PearlRecord.done(member)) continue;
                    var unit = roster.named(PearlRecord.text(member, "name"));
                    var player = unit == null ? null : server.getPlayerList().getPlayer(unit.id);
                    if (!sameMember(commander(record, owner), member, unit, player)
                            || !WorldScope.same(player, world(server, PearlRecord.text(record, "world")))
                            || !approaching(record) && player.position().distanceToSqr(point(member, "landing")) > .25
                            || approaching(record) && (!validEscrow(player, row.getKey(), member) || !sameOrder(member))) {
                        interrupt(server, record); interrupted = true; break;
                    }
                    if (!approaching(record)) { BotInput.of(player).release(player); player.setDeltaMovement(Vec3.ZERO); }
                    boolean ready = false;
                    if (record.has("revealRequested")) {
                        Integer requested = REVEAL_REQUESTED.get(row.getKey());
                        if (requested == null) { interrupt(server, record); interrupted = true; break; }
                        int delay = member.get("manualDelay").getAsInt();
                        if (delay < RevealReaction.MIN_TICKS || delay > RevealReaction.MAX_TICKS) throw new IllegalStateException("invalid manual reveal reaction");
                        ready = server.getTickCount() - requested >= delay;
                    }
                    ready |= member.has(REVEAL_NOW);
                    // 显装：东西都回兵自己的背包（手照原格、盔甲进背包空格），不当场穿上；出发时那一层 脱甲 + 空手 到此为止，回到编队的仪态
                    // （作者 11-08：号角左键 = 回出发前的编队仪态，照常 → 穿甲那一段每兵随机等待、一次一件穿回，武器回手）
                    boolean[] armour = {false};
                    // 没有交战目标时手上的两件也先进背包：先穿盔甲、穿完再拿盾和武器（群友 11-13、作者点头）；有目标时武器当场回手
                    // （11-14 加过「打起来自动显装、一律先穿甲」，作者 11-15「决定不修那个隐身了，并回退」）
                    if (!ready || !EquipmentEscrow.restoreArmorToPack(player, armour, !unit.hasFightTarget())) { pending = true; continue; }
                    unit.endStealthStance();
                    ARRIVAL.remove(player.getUUID());
                    unit.nav().disengage("stealth");
                    if (approaching(record)) {
                        member.addProperty("follow", true);
                        FOLLOW.put(player.getUUID(), new Follow(row.getKey(), record, member));
                    }
                    EntryActions.leaveStaging(player, unit);
                    member.addProperty("done", true); changed = true;
                }
                if (interrupted) continue;
                record.addProperty("state", pending ? "revealing" : "complete");
                if (!pending) { STARTED.remove(row.getKey()); REVEAL_REQUESTED.remove(row.getKey()); }
                if (changed || !oldState.equals(PearlRecord.text(record, "state"))) WorldState.save();
            } catch (RuntimeException malformed) {
                ModLog.dataFailure(DeploymentClaims.BATCH_KEY + "." + row.getKey(), malformed);
                STARTED.remove(row.getKey());
                try { interrupt(server, record); }
                catch (RuntimeException invalidSource) {
                    ModLog.dataFailure(DeploymentClaims.BATCH_KEY + "." + row.getKey() + ".source", invalidSource);
                    record.addProperty("state", "invalid"); WorldState.save();
                }
            }
        }
        // Native ownership survives a missing/malformed journal; never materialize its audit copy.
        for (var player : server.getPlayerList().getPlayers()) {
            var escrow = EquipmentEscrow.data(player);
            if (escrow != null && !STARTED.containsKey(escrow.task())) EquipmentEscrow.recover(player);
        }
    }

    private static JsonObject landedMember(String name) {
        for (var row : batches().entrySet()) {
            if (!(row.getValue() instanceof JsonObject record) || !PearlRecord.text(record, "kind").equals("stealth") || record.has("interrupted")
                    || !Set.of("landed", "revealing").contains(PearlRecord.text(record, "state"))) continue;
            for (var member : PearlRecord.members(record)) if (!PearlRecord.done(member) && PearlRecord.text(member, "name").equals(name)) return member;
        }
        return null;
    }

    /** 落地后还没现身（等首领左键）的成员：送回待命区可以收他（DEP1206 B1） */
    public static boolean awaitingReveal(String name) {
        return landedMember(name) != null;
    }

    /** 送回待命区收隐身批次里的成员（DEP1206 B1；RETREAT1212 起不分阶段）：托管装备还回身上、出发时的姿态层去掉、从批次里勾掉；之后照普通送回的路走 */
    public static boolean release(MinecraftServer server, String name) {
        for (var row : batches().entrySet()) {
            if (!(row.getValue() instanceof JsonObject record) || !PearlRecord.text(record, "kind").equals("stealth") || record.has("interrupted")
                    || !LIVE.contains(PearlRecord.text(record, "state")) && !PearlRecord.text(record, "state").equals("prepared")) continue;
            for (var member : PearlRecord.members(record)) {
                if (PearlRecord.done(member) || !PearlRecord.text(member, "name").equals(name)) continue;
                var unit = roster.named(name);
                var player = unit == null ? null : server.getPlayerList().getPlayer(unit.id);
                if (player == null || !unit.incarnation.equals(PearlRecord.text(member, "life"))) return false;
                EquipmentEscrow.restore(player);
                ARRIVAL.remove(player.getUUID()); FOLLOW.remove(player.getUUID());
                unit.endStealthStance();
                unit.nav().disengage("stealth");
                BotInput.of(player).release(player);
                member.addProperty("done", true);
                if (PearlRecord.members(record).stream().allMatch(PearlRecord::done)) {
                    record.addProperty("state", "complete");
                    STARTED.remove(row.getKey()); REVEAL_REQUESTED.remove(row.getKey());
                }
                DeploymentReservations.invalidate();
                WorldState.markDirty();
                return true;
            }
        }
        return false;
    }

    /** army = 主手那支号角标记的军队：只对它的批次下令穿甲 */
    public static String requestReveal(ServerPlayer owner, String faction) {
        String eraNo = roster.refusal(faction);
        if (eraNo != null) return eraNo;
        if (!horns.marked(owner.getMainHandItem())) return ContentRegistry.NULL.equals(faction) ? "需要主手想象号角" : "需要主手号角";
        for (var row : batches().entrySet()) {
            if (!(row.getValue() instanceof JsonObject record) || !PearlRecord.text(record, "kind").equals("stealth") || !faction.equals(army(record)) || record.has("interrupted")
                    || !Set.of("landed", "revealing").contains(PearlRecord.text(record, "state"))
                    || !STARTED.containsKey(row.getKey())) continue;
            if (record.has("revealRequested")) return "已下令穿甲";
            String said = startReveal(owner, row.getKey(), record);
            if (said != null) { horns.refresh(owner); return said; }
        }
        return "没有已投送的隐身 Bot";
    }

    /** 给这一批还没显装的成员排错峰、记下「已下令穿甲」；没有待显装的成员返回 null */
    private static String startReveal(ServerPlayer owner, String key, JsonObject record) {
        {
            var row = java.util.Map.entry(key, record);
            var pending = PearlRecord.members(record).stream().filter(m -> !PearlRecord.done(m)).toList();
            if (pending.isEmpty()) return null;
            for (var member : pending) {
                var unit = roster.named(PearlRecord.text(member, "name"));
                var body = unit == null ? null : owner.level().getServer().getPlayerList().getPlayer(unit.id);
                if (!sameMember(commander(record, owner), member, unit, body) || !validEscrow(body, row.getKey(), member)
                        || approaching(record) && !sameOrder(member)) return "有 Bot 的状态变了，正在恢复，请稍后再试";
            }
            // 错峰按成员名与 tick 定种子（determinism.md §4）：原来无种子，同一局两次运行穿甲先后不同
            long revealSeed = owner.level().getServer().getTickCount();
            for (var member : pending) revealSeed = revealSeed * 31 + PearlRecord.text(member, "name").hashCode();
            var delays = RevealReaction.roll(pending.size(), new java.util.Random(revealSeed));
            record.addProperty("revealRequested", true);
            for (int i = 0; i < pending.size(); i++) pending.get(i).addProperty("manualDelay", delays.get(i));
            if (!WorldState.save()) {
                record.remove("revealRequested"); pending.forEach(m -> m.remove("manualDelay"));
                return "保存失败，未下令穿甲";
            }
            REVEAL_REQUESTED.put(row.getKey(), owner.level().getServer().getTickCount());
            horns.refresh(owner);
            return "已下令穿甲 " + pending.size() + " 名（随机错峰）";
        }
    }

    private static boolean approaching(JsonObject record) {
        return PearlRecord.text(record, "targetKind").equals("player");
    }

    private static ServerPlayer selectedPlayer(MinecraftServer server, JsonObject record) {
        try {
            var player = server.getPlayerList().getPlayer(UUID.fromString(PearlRecord.text(record, "targetPlayer")));
            return player != null && player.isAlive() && !player.isRemoved() && roster.actor(player) == null ? player : null;
        } catch (IllegalArgumentException invalid) {
            ModLog.dataFailure(DeploymentClaims.BATCH_KEY + ".targetPlayer", invalid);
            return null;
        }
    }

    private static Vec3 front(ServerPlayer target) {
        double yaw = Math.toRadians(target.getYRot());
        return target.position().add(-Math.sin(yaw) * StealthArrival.FRONT_DISTANCE, 0, Math.cos(yaw) * StealthArrival.FRONT_DISTANCE);
    }

    private static boolean validEscrow(ServerPlayer player, String id, JsonObject member) {
        var escrow = EquipmentEscrow.data(player);
        return escrow != null && escrow.task().equals(id) && escrow.life().equals(PearlRecord.text(member, "life"))
                && player.hasEffect(MobEffects.INVISIBILITY);
    }

    private static boolean sameOrder(JsonObject member) {
        try {
            int squad = member.get("orderSquad").getAsInt();
            // 成员自己那支军队的编队（记录里只有名字；一次哈希查表，只在有「靠近」批次时每名成员每 tick 一次，原来就有这一遍）
            String name = PearlRecord.text(member, "name");
            BotUnit unit = roster.named(name);
            if (unit == null) return false;
            return roster.sameOrder(unit, name, squad, member.get("orderSeq").getAsInt());
        } catch (RuntimeException invalid) {
            ModLog.dataFailure(DeploymentClaims.BATCH_KEY + ".members.order", invalid);
            return false;
        }
    }

    /** No malformed journal may throw out through lifecycle prepare and unregister the real unit. */
    public static ServerPlayer approach(ServerPlayer player, BotUnit unit) {
        try {
            var escrow = EquipmentEscrow.data(player);
            if (escrow == null || !ARRIVAL.contains(player.getUUID()) || !STARTED.containsKey(escrow.task())) return null;
            if (!(batches().get(escrow.task()) instanceof JsonObject record) || record.has("interrupted") || !approaching(record)
                    || !Set.of("landed", "revealing").contains(PearlRecord.text(record, "state"))) return null;
            if (badOwner(record)) return null;
            var server = player.level().getServer();
            var owner = leader(server, record);
            var member = PearlRecord.members(record).stream().filter(m -> PearlRecord.text(m, "life").equals(unit.incarnation)
                    && PearlRecord.text(m, "actor").equals(player.getStringUUID())).findFirst().orElse(null);
            var target = selectedPlayer(server, record);
            if (owner == null || !roster.carries(owner, army(record)) || member == null || !sameMember(owner, member, unit, player)
                    || !sameOrder(member) || !validEscrow(player, escrow.task(), member)
                    || target == null || !WorldScope.same(target, player)) return null;
            return target;
        } catch (RuntimeException invalid) {
            ModLog.dataFailure(DeploymentClaims.BATCH_KEY + ".members.travel", invalid);
            return null;
        }
    }

    private static void indexFollow() {
        if (followEpoch == WorldState.epoch()) return;
        FOLLOW.clear(); followEpoch = WorldState.epoch();
        if (!(DeploymentClaims.batchesOrNull() instanceof JsonObject records)) return;
        for (var row : records.entrySet()) {
            try {
                if (!(row.getValue() instanceof JsonObject record) || !approaching(record)) continue;
                for (var member : PearlRecord.members(record)) if (PearlRecord.done(member)
                        && member.has("follow") && member.get("follow").getAsBoolean())
                    FOLLOW.put(UUID.fromString(PearlRecord.text(member, "actor")), new Follow(row.getKey(), record, member));
            } catch (RuntimeException invalid) {
                ModLog.dataFailure(DeploymentClaims.BATCH_KEY + "." + row.getKey() + ".follow", invalid);
            }
        }
    }

    /** Same journal/life/owner/squad and issued command revision; complete records reserve no deployment slot. */
    public static ServerPlayer following(ServerPlayer player, BotUnit unit) {
        try {
            indexFollow();
            var follow = FOLLOW.get(player.getUUID());
            if (follow == null) return null;
            var record = follow.batch(); var member = follow.member();
            // Interrupt rolls back only unfinished members; a completed peer retains its issued FOLLOW.
            boolean valid = batches().get(follow.task()) == record
                    && PearlRecord.done(member) && member.get("follow").getAsBoolean()
                    && unit.incarnation.equals(PearlRecord.text(member, "life")) && !unit.standalone()
                    && unit.faction().equals(army(record)) && sameOrder(member);
            if (!valid) {
                member.addProperty("follow", false); FOLLOW.remove(player.getUUID()); WorldState.save(); return null;
            }
            var server = player.level().getServer();
            var owner = leader(server, record);
            var target = selectedPlayer(server, record);
            // Temporary absence suspends execution without deleting the persisted command.
            return owner != null && roster.carries(owner, army(record)) && !unit.command.held() && target != null
                    && WorldScope.same(target, player) ? target : null;
        } catch (RuntimeException invalid) {
            ModLog.dataFailure(DeploymentClaims.BATCH_KEY + ".follow", invalid);
            return null;
        }
    }

    private static Target target(ServerPlayer leader) {
        var preferences = horns.preferences(leader);
        return switch (PearlRecord.text(preferences, "targetKind")) {
            case "player" -> {
                ServerPlayer player;
                try { player = leader.level().getServer().getPlayerList().getPlayer(UUID.fromString(PearlRecord.text(preferences, "targetPlayer"))); }
                catch (IllegalArgumentException invalid) {
                    ModLog.dataFailure(DeploymentClaims.BATCH_KEY + ".preferences.targetPlayer", invalid);
                    player = null;
                }
                yield player == null || !player.isAlive() ? null : new Target(player.level(), groundAnchor(player));
            }
            case "crosshair" -> {
                var hit = leader.pick(128, 1, false);
                yield hit.getType() != HitResult.Type.BLOCK ? null : new Target(leader.level(), hit.getLocation());
            }
            default -> new Target(leader.level(), groundAnchor(leader));
        };
    }

    /** 玩家飞在空中（脚下 4 格内没有实心面）时往下投影到正下方地面，避免 StealthSites 的 dy±4 搜不到站位；在地面或室内按原高度 */
    private static Vec3 groundAnchor(ServerPlayer player) {
        if (player.onGround()) return player.position();
        ServerLevel world = player.level();
        net.minecraft.core.BlockPos feet = player.blockPosition();
        int bottom = world.getMinY();
        for (int dy = 1; dy <= 4; dy++) {
            net.minecraft.core.BlockPos p = feet.below(dy);
            if (p.getY() < bottom) return player.position();
            if (!world.getBlockState(p).getCollisionShape(world, p).isEmpty()) return player.position();
        }
        for (int y = feet.getY() - 5; y >= bottom; y--) {
            net.minecraft.core.BlockPos p = new net.minecraft.core.BlockPos(feet.getX(), y, feet.getZ());
            if (!world.getBlockState(p).getCollisionShape(world, p).isEmpty()) return new Vec3(player.getX(), y + 1, player.getZ());
        }
        return player.position();
    }

    /** 停服后（STOPPED），RuntimeState 按登记顺序调（AG1128 R6 S-T1） */
    public static void runtimeStopped(net.minecraft.server.MinecraftServer server) {
        STARTED.clear(); REVEAL_REQUESTED.clear(); ARRIVAL.clear(); FOLLOW.clear(); followEpoch = -1;
    }
}
