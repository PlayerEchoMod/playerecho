package io.github.noncontextual.playerecho.army;

import net.minecraft.core.UUIDUtil;
import io.github.noncontextual.playerecho.unit.Position;
import io.github.noncontextual.playerecho.unit.Placement;
import io.github.noncontextual.playerecho.brain.core.SwitchRegistry;
import io.github.noncontextual.playerecho.deploy.EntryRides;
import io.github.noncontextual.playerecho.deploy.GlideCall;
import io.github.noncontextual.playerecho.deploy.NullStrike;
import io.github.noncontextual.playerecho.deploy.PearlDeployment;
import io.github.noncontextual.playerecho.deploy.Staging;
import io.github.noncontextual.playerecho.deploy.StealthDeployment;
import io.github.noncontextual.playerecho.deploy.StrikeJob;
import io.github.noncontextual.playerecho.unit.ElytraNet;
import io.github.noncontextual.playerecho.unit.EndRing;
import io.github.noncontextual.playerecho.unit.Formation;
import io.github.noncontextual.playerecho.unit.MacePack;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.unit.RelayFollow;
import io.github.noncontextual.playerecho.unit.SoldierHost;
import io.github.noncontextual.playerecho.unit.SupplyJobs;
import io.github.noncontextual.playerecho.unit.UnitCap;
import io.github.noncontextual.playerecho.unit.UnitDirectory;
import io.github.noncontextual.playerecho.unit.UnitHost;
import io.github.noncontextual.playerecho.unit.UnitOrders;
import io.github.noncontextual.playerecho.unit.UnitSpec;
import io.github.noncontextual.playerecho.unit.Origin;
import io.github.noncontextual.playerecho.move.AllyBlocks;
import io.github.noncontextual.playerecho.move.BridgeQueue;
import io.github.noncontextual.playerecho.move.ClimbSlots;
import io.github.noncontextual.playerecho.move.ExitClaims;
import io.github.noncontextual.playerecho.move.LeaderBeds;
import io.github.noncontextual.playerecho.move.LeaderStands;
import io.github.noncontextual.playerecho.move.Navigator;
import io.github.noncontextual.playerecho.move.PillarClaims;
import io.github.noncontextual.playerecho.move.RouteInputs;
import io.github.noncontextual.playerecho.kits.EquipmentEscrow;
import io.github.noncontextual.playerecho.kits.FactionDefs;
import io.github.noncontextual.playerecho.kits.KitFamilies;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.input.InputSession;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.world.WorldState;
import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import io.github.noncontextual.playerecho.brain.BrainSystem;
import io.github.noncontextual.playerecho.brain.core.CallOut;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.bot.Bots;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.scores.ScoreHolder;
import net.minecraft.world.scores.ReadOnlyScoreInfo;
import net.minecraft.world.scores.Objective;
import net.minecraft.server.ServerScoreboard;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * NULL 军团：召唤、首领（Totem of NULL）。设计见 docs/NULL_ARMY.md；传送门围城在 NullStrike。
 */
public final class NullArmy {
    public interface SpawnObserver {
        void registered(UUID id, String name, String profile, Map<String, Double> drawn, Map<String, String> labels,
                        io.github.noncontextual.playerecho.brain.data.HabitView habits, io.github.noncontextual.playerecho.brain.skill.Triggers triggers);
        public void redrawn(UUID id, String path, double value);
        public void relabeled(UUID id, String path, String label);
    }

    public record SpawnPreparation(java.util.function.Consumer<Runnable> construct,
                                   java.util.function.BiConsumer<MinecraftServer, ServerPlayer> afterJoin) {}

    private static final SpawnPreparation DEFAULT_SPAWN = new SpawnPreparation(Runnable::run, (server, player) -> {});
    static java.util.function.Function<String, SpawnPreparation> prepareSpawn = name -> DEFAULT_SPAWN;
    static SpawnObserver spawnObserver;

    public static void wireSpawnPreparation(java.util.function.Function<String, SpawnPreparation> preparation) {
        prepareSpawn = preparation;
    }

    public static void wireSpawnObserver(SpawnObserver observer) {
        spawnObserver = observer;
    }

    public static Staging.RosterPresence stagingRoster() {
        return new Staging.RosterPresence() {
            @Override public int stagedCount() { return StagedBots.stagedCount(); }

            @Override public boolean registered(ServerPlayer player) {
                var pending = BotSpawning.PENDING.get(player.getName().getString().toLowerCase(Locale.ROOT));
                return unitOf(player) != null || pending != null && pending.matches(player);
            }

            @Override public boolean stagedPending(String name) { return StagedBots.stagedPending(name); }

            @Override public boolean canRelease(ServerPlayer player) {
                var unit = unitOf(player);
                return unit == null || !unit.command.held() || NullArmy.unitRefusal(unit) == null;
            }
        };
    }

    public static UnitDirectory unitDirectory() {
        return new UnitDirectory() {
            @Override public BotUnit player(ServerPlayer player) { return unitOf(player); }

            @Override public boolean tokenBound(io.github.noncontextual.playerecho.unit.UnitSpec spec) { return Players.traits(spec).tokenBound(); }

            @Override public boolean totemRecall(io.github.noncontextual.playerecho.unit.UnitSpec spec) { return Players.traits(spec).totemRecall(); }

            @Override public BotUnit id(UUID id) { return soldier(id); }

            @Override public UUID leader(BotUnit unit) { return obeyed(unit); }

            @Override public Formation formation() { return formation; }

            @Override public int crowd(UUID owner, String world, long now) { return NullArmy.crowd(owner, world, now); }

            @Override public int shout(BotUnit unit, ServerPlayer player, LivingEntity attack, long now) {
                return LeaderCalls.shout(unit, player, attack, now);
            }

            @Override public int report(BotUnit unit, ServerPlayer player, LivingEntity enemy, long now) {
                return LeaderCalls.report(unit, player, enemy, now);
            }

            @Override public boolean leaderImmune() { return LeaderTokens.LEADER_IMMUNE; }

            @Override public int squad(BotUnit unit, String name) {
                return LeaderArmy.ofUnit(unit).squadOf(name);
            }

            @Override public String sharedRouteFaction(String name) {
                String faction = null;
                for (LeaderArmy army : LeaderArmy.all()) if (army.members.containsKey(name)) {
                    if (faction != null) return null;
                    faction = army.faction;
                }
                return faction;
            }

            @Override public boolean followsLeaderAnchor(String orderType) {
                var option = LeaderOrderSpec.get().order(orderType);
                return option != null && "leader".equals(option.effect("anchor"));
            }

            @Override public boolean nullSquadOrder(String name, int heardSquad, int viewSequence) {
                return currentOrder(LeaderArmy.nul(), name, heardSquad, viewSequence);
            }

            @Override public boolean currentSquadOrder(BotUnit unit, String name, int heardSquad, int viewSequence) {
                return currentOrder(LeaderArmy.ofUnit(unit), name, heardSquad, viewSequence);
            }

            private boolean currentOrder(LeaderArmy army, String name, int heardSquad, int viewSequence) {
                Integer no = army.members.get(name);
                return no != null && heardSquad == no && viewSequence == army.squads[no].seq;
            }

            @Override public long postureSequence() { return LeaderArmy.postureSeq(); }

            @Override public long postureSetFor(String name) { return LeaderArmy.postureSetFor(name); }

            @Override public io.github.noncontextual.playerecho.brain.core.Ceremony ceremonyFor(String name) {
                return LeaderArmyFile.ceremonyFor(name);
            }

            @Override public io.github.noncontextual.playerecho.brain.core.Ceremony.Equip equipFor(String name) {
                return LeaderArmy.equipFor(name);
            }

            @Override public UnitOrders.ForcedOrder forcedFor(String name) { return LeaderArmy.forcedFor(name); }

            @Override public void forcedDone(String name, long id) { LeaderArmy.forcedDone(name, id); }

            @Override public void observeGreeting(ServerPlayer player, io.github.noncontextual.playerecho.brain.core.Snapshot.IdleView view) {
                LeaderGreeting.observe(player, view);
            }
        };
    }

    public static final String TAG = "null.unit";

    static final Map<String, BotUnit> UNITS = new LinkedHashMap<>();
    /** 同一批兵按 UUID（喊话按实体分区取到玩家后查兵） */
    static final Map<UUID, BotUnit> BY_ID = new HashMap<>();

    /** 在场 NULL 的名字（/playerecho unit 的补全） */
    public static List<String> unitNames() {
        return new ArrayList<>(UNITS.keySet());
    }

    /** 在场的兵（名字小写 → 兵，只读视图） */
    public static Map<String, BotUnit> units() {
        return java.util.Collections.unmodifiableMap(UNITS);
    }

    public static double windTier(ServerPlayer player) {
        BotUnit u = units().get(player.getName().getString().toLowerCase(java.util.Locale.ROOT));
        return u == null ? 0 : RouteInputs.windThrowTier(u.habits.profile());
    }

    /** 这名玩家对应的兵，不是兵为 null */
    public static BotUnit unitOf(ServerPlayer p) {
        return BY_ID.get(p.getUUID());
    }

    /**
     * 记分板是输出（design/army_relations.md §2.3），每 20 tick 一次：没有队伍的兵放回归属人的队伍，没有队伍的在线归属人放回他的队伍。
     * 只补「没有队伍」的（被 /team leave、清记分板、别的模组移走），不动特意放进别的队伍的。遍历在线玩家一遍，每人一次按 UUID 的查表
     */
    private static void syncTeams(MinecraftServer server) {
        var scoreboard = server.getScoreboard();
        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
            BotUnit u = BY_ID.get(p.getUUID());
            if (u == null || u.standalone()) continue;
            var team = p.getTeam();
            if (team == null) joinTeam(server, p.getScoreboardName(), LeaderArmy.ofUnit(u), u.owner);
            else if (ArmyTeams.armyTeam(team)) {
                // 归属人被原版 /team 放进了地图队伍（两名首领想站一边就这么做，design/army_model.md §0）：还在本模组队伍里的兵跟过去。
                // 特意放进别的队伍的兵（敌对队伍的对打评测）不动。每兵每 20 tick 两次按名字的查表
                String holder = Tokens.holderName(u.faction());
                var follows = holder == null ? null : scoreboard.getPlayersTeam(holder);
                if (follows != null && follows != team && !ArmyTeams.armyTeam(follows)) scoreboard.addPlayerToTeam(p.getScoreboardName(), follows);
            }
        }
        for (LeaderArmy a : LeaderArmy.all()) {
            UUID holder = a.holder();
            ServerPlayer l = holder == null ? null : server.getPlayerList().getPlayer(holder);
            if (l != null) Tokens.ensureLeaderTeam(server, l, a);
        }
    }

    /**
     * 归属人换人时重算一个人的队伍（只在这时算，不是每 tick；信物只是离身不动队伍）：他进 holderTeam，名下各支军队在线的兵跟进同一个队伍；
     * 名下不再有军队的人移出本模组的队伍（地图队伍不动）。O(在线玩家数)，只在换人事件里
     */
    static void reteam(MinecraftServer server, UUID person, String name) {
        var scoreboard = server.getScoreboard();
        var now = scoreboard.getPlayersTeam(name);
        var team = LeaderTokens.holderTeam(server, person, name);
        if (team == null) {
            if (now != null && ArmyTeams.armyTeam(now)) scoreboard.removePlayerFromTeam(name, now);
            return;
        }
        if (team != now) scoreboard.addPlayerToTeam(name, team);
        for (ServerPlayer q : server.getPlayerList().getPlayers()) {
            BotUnit u = BY_ID.get(q.getUUID());
            // 只挪没有队伍、或还在本模组军队队伍里的兵；特意放进别的队伍的（开发者工具「生成进队伍」、对打评测）不动，同 syncTeams 的规则（AC-DEV-3 合并后红：被挪回 sr_army）
            var qt = q.getTeam();
            if (u != null && !u.standalone() && person.equals(LeaderArmy.ofUnit(u).holder()) && qt != team && (qt == null || ArmyTeams.armyTeam(qt)))
                scoreboard.addPlayerToTeam(q.getScoreboardName(), team);
        }
    }

    /** id 成了这支军队的自己人：从它的反击记录、首领正在打的、各编队的首要目标里拿掉 */
    static void forgetFriend(LeaderArmy army, UUID id) {
        army.counter.forget(id);
        army.leaderTargets.forget(id);
        if (ArmyBossFacts.current().leads().test(army) && ArmyBossFacts.current().player().test(id)) return;
        boolean changed = army.primaryNames.remove(id) != null;
        for (var it = army.primaryPick.primary.values().iterator(); it.hasNext(); ) {
            var targets = it.next();
            changed |= targets.remove(id);
            if (targets.isEmpty()) it.remove();
        }
        if (changed) WorldState.markDirty();
    }

    /** 兵进哪个队伍：所属军队归属人的队伍；军队从没有过归属人（命令或测试直接生成的兵）照旧进召唤者的队伍，召唤者没有队伍进这支军队的 */
    static void joinTeam(MinecraftServer server, String member, LeaderArmy army, UUID owner) {
        if (FactionDefs.soloArmy(army.faction)) return;
        UUID holder = army.holder();
        var team = holder == null ? null : LeaderTokens.holderTeam(server, holder, Tokens.holderName(army.faction));
        if (team != null) server.getScoreboard().addPlayerToTeam(member, team);
        else ArmyTeams.joinOwnerTeam(server, member, ArmyBossFacts.current().leads().test(army) ? null : owner, army.faction);
    }

    /** 调试：把名为 name（不分大小写，同原版玩家名）的兵（"all" = 全部）的习惯 path 改成 v（ResolvedProfile.override：能读成数就改数值习惯，否则改字符串习惯），返回改了几名 */
    public static int setHabit(String name, String path, String v) {
        Double num;
        try {
            num = Double.parseDouble(v);
        } catch (NumberFormatException ex) {
            num = null;
        }
        int n = 0;
        for (Map.Entry<String, BotUnit> e : UNITS.entrySet()) {
            if (!name.equals("all") && !e.getKey().equalsIgnoreCase(name)) continue;
            if (MacePack.LIVE.containsKey(e.getValue().id)) continue;
            if (num != null) {
                e.getValue().habits.profile().override(path, num);
                spawnObserver.redrawn(e.getValue().id, path, num);
            } else {
                e.getValue().habits.profile().override(path, v);
                spawnObserver.relabeled(e.getValue().id, path, v);
            }
            n++;
        }
        for (MacePack host : MacePack.LIVE.values()) {
            if (!name.equals("all") && !host.name().equalsIgnoreCase(name)) continue;
            if (num != null) host.habits.profile().override(path, num);
            else host.habits.profile().override(path, v);
            n++;
        }
        return n;
    }

    /** 调试：把名为 name 的兵（"all" = 全部）偏好表 table 里 candidate 的权重改成 w（ResolvedProfile.overridePref），返回改了几名 */
    public static int setPref(String name, String table, String candidate, double w) {
        int n = 0;
        for (Map.Entry<String, BotUnit> e : UNITS.entrySet()) {
            if (!name.equals("all") && !e.getKey().equalsIgnoreCase(name)) continue;
            if (MacePack.LIVE.containsKey(e.getValue().id)) continue;
            e.getValue().habits.profile().overridePref(table, candidate, w);
            n++;
        }
        for (MacePack host : MacePack.LIVE.values()) {
            if (!name.equals("all") && !host.name().equalsIgnoreCase(name)) continue;
            host.habits.profile().overridePref(table, candidate, w);
            n++;
        }
        return n;
    }

    /**
     * 这名兵认的人（作者 11-15「兵认信物不认人」；design/army_model.md §5.1、S2.6）：军队有归属人 → 首领，没人带着信物时是归属人；
     * 军队从没有过归属人（命令或测试直接生成的兵）、独立单位 → 召唤它的人
     */
    public static UUID obeyed(BotUnit u) {
        if (u.standalone()) return u.owner;
        LeaderArmy a = LeaderArmy.ofUnit(u);
        if (a.leader != null) return a.leader;
        UUID holder = a.holder();
        // 信物在兵身上（归属人为空、但有过）：没有人可认，原地等（army_model_addendum_1115 §1）
        return holder != null ? holder : Tokens.unowned(a.faction) ? u.owner : NO_ONE;
    }

    public static String unitRefusal(BotUnit unit) {
        return BY_ID.get(unit.id) == unit ? null : "成员已离场";
    }

    public static boolean mayReclaimEquipment(ServerPlayer leader, ServerPlayer player, String owner) {
        BotUnit unit = unitOf(player);
        if (unit != null) return commands(leader, unit);
        return owner.equals(leader.getStringUUID()) && !Tokens.heldArmies(leader).isEmpty();
    }

    public static boolean commands(ServerPlayer leader, BotUnit u) {
        return u.standalone() ? leader.getUUID().equals(u.owner) : Tokens.carries(leader, u.faction());
    }
    /** 全体 NULL 当前阵型，面板切换 */
    public static Formation formation = Formation.FREE;
    /**
     * 阵位编号：按首领分组、只数活着的兵、紧凑（TODO 4f）；所有兵一列，按入组先后编号（player_layer_1213 §5 第 1 条：不按 kit 或座位另编一列）
     */
    private static final io.github.noncontextual.playerecho.brain.core.FormationSlots<UUID, UUID> SLOTS = new io.github.noncontextual.playerecho.brain.core.FormationSlots<>();
    private static final Map<UUID, UUID> LIVING = new LinkedHashMap<>();
    /** 仪式阵型的编号（ceremony_v2 11-07 第 6 条）：同一首领下、此刻在仪式中且阵型不是保持当前的兵，按入组顺序紧凑编号 */
    private static final io.github.noncontextual.playerecho.brain.core.FormationSlots<UUID, UUID> CEREMONY_SLOTS = new io.github.noncontextual.playerecho.brain.core.FormationSlots<>();
    private static final Map<UUID, UUID> LIVING_CEREMONY = new LinkedHashMap<>();

    NullArmy() {}

    /** 在场的全部 NULL 兵（快照） */
    public static List<BotUnit> soldiers() {
        return new ArrayList<>(UNITS.values());
    }

    public static BotUnit soldier(UUID id) {
        for (BotUnit s : UNITS.values()) if (s.id.equals(id)) return s;
        return null;
    }

    /**
     * 关服时清空名册（PlayerEcho 的 SERVER_STOPPED 调）：单人游戏换存档 / 退出时 JVM 不重启，假人随服务器断开却不走逐兵清理，
     * 不清的话它们一直占着 MAX_UNITS 名额（2026-10-26：退出重进后 12 个幽灵占位，下一轮只生成了 38 名）
     */
    public static void clear() {
        LeaderBeds.clear();
        BotSpawning.QUEUED_BIRTHS.clear();
        SupplyJobs.clearRuntime();
        SLOTS.clear();
        UNITS.clear();
        BY_ID.clear();
        LeaderCalls.LEADER_CALLS.clear();
        BotSpawning.PENDING.clear();
        BotSpawning.JOINS.clear();
        BotSpawning.QUEUED.clear();
        BotSpawning.DOOMED.clear();
        BotSpawning.CANCELLED_JOINS.clear();
        BotSpawning.POPPED.clear();
        BridgeQueue.clear();
        clearNavTables();
        Navigator.clearSharedRoutes();
        LeaderGreeting.clear();
        EndRing.clear();
        ElytraNet.clear();
        LeaderArmy.serverStopped();
    }

    /**
     * 寻路的军队级共享表（垫柱认领、搭上去名额与道、队友放的块）：停服时（clear）和 GameTest 的 reset（不和同批还在跑的测试共用时）都清，
     * 测试之间不残留（nav_batch3 §4：原来只在停服时清，同名兵的冷却 / 认领可能带进下一个测试）
     */
    public static void clearNavTables() {
        PillarClaims.clear();
        ClimbSlots.clear();
        io.github.noncontextual.playerecho.brain.control.route.Reservations.get().clear(io.github.noncontextual.playerecho.brain.control.route.Reservations.Kind.STAND,
                io.github.noncontextual.playerecho.brain.control.route.Reservations.Kind.SWIM_ENTRY, io.github.noncontextual.playerecho.brain.control.route.Reservations.Kind.DIG_FACE);
        ExitClaims.clear();
        AllyBlocks.clear();
        LeaderStands.clear();
    }

    // ---------------- 物品 ----------------

    /** -Dplayerecho.followPlayerAsLeader=false：跟随指定玩家回到「围着固定点站」 */
    static final boolean FOLLOW_PLAYER_AS_LEADER = !"false".equalsIgnoreCase(SwitchRegistry.property("playerecho.followPlayerAsLeader"));

    /** NULL 军的当前首领（带着它有效信物的玩家），没有则为 null；别的军队问 LeaderArmy.leader */
    public static UUID leader() {
        return LeaderArmy.nul().leader;
    }

    // ---------------- 召唤 ----------------

    // ---------------- 每 tick ----------------

    static void tick(MinecraftServer server) {
        long tJoin = System.nanoTime();
        int joined = 0;
        for (int k = 0; k < BotSpawning.JOINS_PER_TICK && !BotSpawning.JOINS.isEmpty(); k++) {
            BotSpawning.Join j = BotSpawning.JOINS.poll();
            // preset:account 的名字还在向 Mojang 查皮（至多 AccountSkins.MAX_WAIT_MS）：排回队尾
            if (io.github.noncontextual.playerecho.world.AccountSkins.waiting(j.name())) {
                BotSpawning.JOINS.add(j);
                continue;
            }
            BotSpawning.QUEUED.remove(j.name().toLowerCase(Locale.ROOT));
            // 排队期间被取消 / 清场的（PENDING 里已经没有）不再上线
            String key = j.name().toLowerCase(Locale.ROOT);
            BotSpawning.Pending pending = BotSpawning.PENDING.get(key);
            if (pending == null || !pending.birth().actor().equals(j.id())) continue;
            if (pending.spec().placement().auxiliary() && server.getPlayerList().getPlayerByName(KitFamilies.playerName(j.name())) != null) {
                BotSpawning.PENDING.remove(key);
                continue;
            }
            try {
                BotProfiles.spawn(server, j.name(), j.id(), j.pos(), j.yaw(), j.dim());
                joined++;
            } catch (RuntimeException failure) {
                BotSpawning.PENDING.remove(key);
                ModLog.LOG.error("Cannot spawn reserved player " + j.name(), failure);
            }
        }
        // debug 类别 prof：每 tick 一行，登记 / 上线 / 入军各花了多少（查生成第一 tick 的卡顿，11-14）
        if (BotSpawning.SPAWN_PROF && (joined > 0 || BotSpawning.profRegistered > 0 || BotSpawning.profEnlisted > 0))
            ModLog.LOG.info(String.format(Locale.ROOT, "[spawn-prof] t=%d registered %d in %.1f ms | joined %d in %.1f ms | enlisted %d in %.1f ms (last tick)",
                    server.getTickCount(), BotSpawning.profRegistered, BotSpawning.profRegisterNanos / 1e6, joined, (System.nanoTime() - tJoin) / 1e6, BotSpawning.profEnlisted, BotSpawning.profEnlistNanos / 1e6));
        BotSpawning.profRegistered = BotSpawning.profEnlisted = 0;
        BotSpawning.profRegisterNanos = BotSpawning.profEnlistNanos = 0;
        SupplyJobs.resumeOnline(server, name -> StagedBots.pendingLife(name) != null, NullArmy::resumeSupply);
        for (var it = BotSpawning.CANCELLED_JOINS.entrySet().iterator(); it.hasNext();) {
            var cancelled = it.next();
            ServerPlayer late = BotProfiles.online(server, cancelled.getKey());
            if (Bots.ours(late)) {
                Bots.despawn(late);
                it.remove();
            } else if (server.getTickCount() >= cancelled.getValue()) it.remove();
        }
        for (Iterator<Map.Entry<String, BotSpawning.Pending>> it = BotSpawning.PENDING.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<String, BotSpawning.Pending> e = it.next();
            ServerPlayer fake = BotProfiles.online(server, e.getKey());
            BotSpawning.Pending pd = e.getValue();
            // 同名的真人或其他身体抢先上线时撤掉预订。
            if (fake != null && !pd.tag(fake)) {
                it.remove();
                continue;
            }
            if (fake != null) {
                BotSpawning.enlistOnline(server, fake, e, it);
            } else if (BotSpawning.QUEUED.contains(e.getKey())) {
                // 还排在上线队列里（docs/design/staggered_spawn.md §3）：上线命令还没执行，不算等待
            } else if (++pd.waited()[0] > BotSpawning.SPAWN_TIMEOUT) {
                ModLog.LOG.warn("NULL {} 没有上线", e.getKey());
                it.remove();
            }
        }

        for (Iterator<BotSpawning.Doomed> it = BotSpawning.DOOMED.iterator(); it.hasNext(); ) {
            BotSpawning.Doomed d = it.next();
            if (--d.ticks()[0] <= 0) {
                ServerPlayer q = BotProfiles.online(server, d.name());
                if (q instanceof io.github.noncontextual.playerecho.bot.BotPlayer b) b.fell = true;
                Bots.despawn(q);
                it.remove();
            }
        }

        LeaderTokens.trackTotem(server);
        Tokens.retrySave(server);
        // 每支军队同一套（design/army_model.md S2.1）：记首领、卸任、恢复、清理、命令推进。O(军队数)，至多 3 支；各自的全表遍历按军队过滤
        List<LeaderArmy> armies = LeaderArmy.all();
        boolean sweep = server.getTickCount() % 20 == 0;
        if (sweep && LeaderTokens.LEADER_IMMUNE) syncTeams(server);
        for (LeaderArmy army : armies) {
            // 没有在线首领满 600 tick 的那一 tick：发射中的珍珠批次取消（隐身批次、召来在各自的 tick 里问 leaderGone）。编队的命令不动
            if (army.tickLeader(army.leader, server.getTickCount())) PearlDeployment.standDown(server, army.faction);
            army.resume(server, server.getTickCount());
            // 存档里有、已不在场的兵与人物丢掉（§2.2）；人物（_slicee）在场或正在上线时保留（squad_templates §9.1；NullArmy.presentSpec 含本路径的人物）。
            // 从没有过归属人的别的军队不清：那是测试直接建的名册（成员是普通假人，不在兵表里），只用来查编队的地形权限
            if (sweep && (army == LeaderArmy.nul() || !Tokens.unowned(army.faction))) {
                army.sweep(n -> UNITS.containsKey(n) || BotSpawning.PENDING.containsKey(n));
                SquadOps.idleFill(server, army);
            }
            army.tick(server, server.getTickCount());
        }
        assignSlots(server);
        if (io.github.noncontextual.playerecho.brain.control.nav.RelayTiers.ENABLED && server.getTickCount() % io.github.noncontextual.playerecho.brain.control.nav.RelayTiers.RELAY_RANK == 0)
            RelayFollow.rank(server, units().values());
    }

    /** 每 tick（决策之前）按活着的兵重排阵位编号；名册没变时 FormationSlots 直接返回 */
    private static void assignSlots(MinecraftServer server) {
        LIVING.clear();
        LIVING_CEREMONY.clear();
        // 分组按各兵实际跟的人（同 UnitLife.prepare）：自己军队的首领在线跟首领；不在线时军队有归属人的按归属人分一组（原地等他），
        // 没有过归属人的和独立单位按自己的 owner。每支军队先查一次首领在不在线、归属人是谁，每兵只读结果
        for (LeaderArmy a : LeaderArmy.all()) {
            a.leaderOnline = a.leader != null && server.getPlayerList().getPlayer(a.leader) != null;
            a.heldBy = a.holder();
        }
        for (BotUnit u : UNITS.values()) {
            ServerPlayer p = server.getPlayerList().getPlayer(u.id);
            if (p != null && p.isAlive() && !p.isRemoved()) {
                LeaderArmy army = LeaderArmy.ofUnit(u);
                UUID following = army.leaderOnline ? army.leader : u.standalone() || army.heldBy == null ? u.owner : army.heldBy;
                u.summonMarch = u.standalone() ? null : ArmyBossFacts.current().march().apply(u, following);
                if (u.summonMarch != null && u.orderHeard != null) {
                    var order = u.orderHeard.order();
                    if (!"follow".equals(order.type()) || order.player() != null || order.squad() > 0) u.summonMarch = null;
                }
                if (u.summonMarch != null) following = u.summonMarch.commander();
                LIVING.put(u.id, army.groupKey(u, following));
                var k = u.summonMarch != null ? u.summonMarch.layout() : u.standalone() ? null : LeaderArmyFile.ceremonyFor(p.getName().getString());
                if (k != null && k.formation() != io.github.noncontextual.playerecho.brain.core.Ceremony.Formation.KEEP) LIVING_CEREMONY.put(u.id, following);
            }
        }
        CEREMONY_SLOTS.update(LIVING_CEREMONY);
        for (BotUnit u : UNITS.values()) {
            u.ceremonySlot = CEREMONY_SLOTS.slot(u.id);
            u.ceremonyCount = CEREMONY_SLOTS.size(u.id);
        }
        SLOTS.update(LIVING);
        for (BotUnit u : UNITS.values()) {
            int slot = SLOTS.slot(u.id);
            if (slot >= 0 && slot != u.command.slot()) u.command.slot(slot);
        }
    }

    /** design/army_model.md §4.4 */
    public static LeaderArmy supplyArmy(com.google.gson.JsonObject raw) {
        String id = SupplyJobs.text(raw, "army");
        LeaderArmy army = LeaderArmy.byId(id);
        if (army == null) throw new IllegalArgumentException("supply record names unknown army " + id);
        return army;
    }

    /** Reattach a naturally rejoining original body; no spawn request or Kit issuance occurs here. */
    static void resumeSupply(ServerPlayer player, SupplyJobs.Task task) {
        String name=player.getName().getString().toLowerCase(Locale.ROOT);
        if(present(name)||!player.isAlive()||!task.active()||!task.actor().equals(player.getStringUUID())||!task.life().equals(SupplyJobs.bodyLife(player))) return;
        try {
            String owner=SupplyJobs.text(task.raw(),"owner");
            LeaderArmy army = supplyArmy(task.raw());
            var raw = task.raw();
            UnitSpec spec = task.spec();
            if (spec.name() != null && !name.equalsIgnoreCase(KitFamilies.playerName(spec.name()))) return;
            var born = raw.getAsJsonObject("origin");
            Origin origin = new Origin(SupplyJobs.text(born, "faction"));
            long seed = raw.get("seed").getAsLong();
            var resolved = Players.resolveHabits(spec, player.getUUID(), seed, SupplyJobs.tree(raw, "resolved"));
            BotUnit unit = new BotUnit(player.getUUID(), owner.isEmpty() ? null : UUID.fromString(owner), null, 0,
                    raw.get("born").getAsLong(), spec, seed, army, origin, resolved);
            unit.incarnation=task.life();
            unit.equipment.restoreLoadout(player, SupplyJobs.tree(raw, "loadout"));
            unit.equipment.resume(player);
            var brain=unit.brain(new UnitLife(player.level().getServer(),name,unit));
            UNITS.put(name,unit);BY_ID.put(unit.id,unit);
            if(!unit.standalone()&&!LeaderArmy.ofUnit(unit).members.containsKey(name)) {
                int squad=task.raw().get("squad").getAsInt();
                LeaderArmy.ofUnit(unit).join(name,squad==Squad.SPECIAL ? Squad.homePool(name, unit.faction(), unit.spec.bot()) : squad);
            }
            if (FactionDefs.customArmy(army.faction) && army.squadOf(name) == Squad.BOSS_SQUAD) army.leader = unit.id;
            BotInput.remove(unit.id);BrainSystem.add(unit.id,brain,unit.phase);unit.shadow.prime(player);
        } catch(RuntimeException invalid) {ModLog.dataFailure("supplyEscrow." + name, invalid);}
    }

    /** 每名 NULL 的决策前生命周期；决策本身由 BrainSystem 在本监听器之后统一驱动 */
    record UnitLife(MinecraftServer server, String name, BotUnit u) implements SoldierHost.Life {
        @Override public void warn(ServerPlayer leader, String message) {
            LeaderNotify.actionBar(leader, message);
        }

        @Override
        public UnitHost.Prep prepare(UnitHost s) {
            ServerPlayer p = server.getPlayerList().getPlayer(u.id);
            // 从末地返回门出来：原版先把玩家移出世界、等客户端看完片尾点「重生」才放回主世界；假人没有客户端，会永远卡在这一步
            // （11-05 群友报告：一动不动、遣散不掉）。替它发真人客户端会发的重生请求，这一 tick 待命，下一 tick 接管重生出来的新实体
            if (p != null && p.wonGame && p.getHealth() > 0) {  // isAlive() 在移出世界时为假，这里只看血量
                p.connection.handleClientCommand(new net.minecraft.network.protocol.game.ServerboundClientCommandPacket(
                        net.minecraft.network.protocol.game.ServerboundClientCommandPacket.Action.PERFORM_RESPAWN));
                if (InputSession.debug) ModLog.LOG.info("[dbg] {} left the End: requested the vanilla respawn", name);
                return UnitHost.Prep.HOLD;
            }
            if (p == null || p.isRemoved() || !p.isAlive()) {
                BotInput.remove(u.id);
                UNITS.remove(name, u);
                BY_ID.remove(u.id, u);
                left(name, u, true);
                return UnitHost.Prep.GONE;
            }
            if (!u.standalone() && u.command.hunt() != null && u.command.hunt().equals(LeaderTokens.leaderOf(u))) u.command.hunt(null);
            // 刚从自己开的门里走出来时不被送回下界；之后和真人一样要自己避开门框
            if (u.portalGuard > 0) {
                u.portalGuard--;
                p.setPortalCooldown(20);
            }
            u.nav().offPath.sample(p);
            BotInput input = BotInput.of(p);
            input.release(p);
            u.mountedFire = EntryRides.mountedFire(p);
            input.firingSeat = u.mountedFire ? p.getVehicle() : null;
            if (EntryRides.riding(p)) {
                u.nav().cancelRoadWork();
                if (!u.mountedFire) {
                    EntryRides.drive(p);
                    return UnitHost.Prep.HOLD;
                }
            }
            // Escrowed approach permits native navigation, but never equipment/combat decisions.
            var approach = StealthDeployment.approach(p, u);
            // 旁观模式对账（Staging.spectate）：只有干等的待命兵留在旁观；其余一律生存。已经在旁观的每 tick 只多一次判断，
            // 还没进旁观的每 20 tick 查一次（按实体号错开），不在每兵每 tick 的路径上查投送预定
            boolean idleHold = approach == null && u.command.held() && !EquipmentEscrow.held(p);
            if (p.isSpectator()) {
                if (!idleHold && !(Staging.localSpectator() && approach == null && u.command.held()
                        && p.getTags().contains(StrikeJob.DEPLOY_TAG))) Staging.survival(p);
            } else if (idleHold && (server.getTickCount() + p.getId()) % 20 == 0) Staging.spectate(p, name);
            // 待命（命令 Hold，§6.7）：本 tick 不决策
            if (approach == null && (u.command.held() || EquipmentEscrow.held(p))) {
                u.beds.leader = null;
                u.beds.release(p);
                u.nav().cancelRoadWork();
                return UnitHost.Prep.HOLD;
            }
            UUID lead = u.standalone() ? null : LeaderTokens.leaderOf(u);
            if (u.summonMarch != null && u.orderHeard != null && u.orderHeard.temp() == null)
                lead = u.summonMarch.commander();
            Player leaderPlayer = lead == null ? null : server.getPlayerList().getPlayer(lead);
            // 军队有归属人时不退回去跟召唤者：信物在别人身上跟那个人，没人带着时原地等（兵认信物不认人，S2.6）
            Player master = leaderPlayer != null ? leaderPlayer : !u.standalone() && !Tokens.unowned(u.faction()) ? null
                    : server.getPlayerList().getPlayer(u.owner == null ? NO_ONE : u.owner);
            Player sleepLeader = master != null && master.isSleeping() && master.isAlive()
                    && !u.standalone() && WorldScope.same(master, p) ? master : null;
            // 命令不推送，兵每 tick 读自己已听到的编队状态（leader_commands §4.5、§10.3）；独立重锤手不读编队
            // 成对出门（作者 11-15）：前方安全时先走到门前两格的点，走完才读编队命令；别的兵每 tick 只多这一次判空
            var step = u.gateStep == null ? null : LeaderArmy.ofUnit(u).stepOut(u, name, p, server.getTickCount());
            boolean arriving = step != null && u.gateStep.approach();
            u.view = u.standalone() && !arriving ? standaloneView(u, p, server.getTickCount()) : step != null ? step : LeaderArmy.ofUnit(u).view(u, name, p, master, server.getTickCount());
            var stealthTarget = approach != null ? approach : arriving ? null : StealthDeployment.following(p, u);
            if (stealthTarget != null) {
                u.attackTick(p, LeaderArmy.ofUnit(u), -1, null, server.getTickCount());
                u.command.roaming(false); u.holdSpot.holdCell = false; u.squadLead = null;
                master = stealthTarget;
                // GROUP1226
                var v = u.view;
                u.view = approach != null
                        ? new io.github.noncontextual.playerecho.brain.core.OrderView(io.github.noncontextual.playerecho.brain.core.OrderView.Anchor.LEADER, null, io.github.noncontextual.playerecho.brain.core.OrderView.Station.FORMATION,
                                io.github.noncontextual.playerecho.brain.core.OrderView.Gate.HOSTILE, io.github.noncontextual.playerecho.brain.core.OrderView.Scan.DYNAMIC, null, null, 0, v.seq(), null, server.getTickCount())
                        : new io.github.noncontextual.playerecho.brain.core.OrderView(io.github.noncontextual.playerecho.brain.core.OrderView.Anchor.LEADER, null, io.github.noncontextual.playerecho.brain.core.OrderView.Station.FORMATION,
                                v.gate(), v.scan(), null, null, 0, v.seq(), v.counter(), v.tick(), v.leading(), v.primary());
            }
            // 跟随指定玩家 = 把那名玩家当首领跟（作者 11-14「跟随指定玩家就像跟随首领」；群友 11-13：对方鞘翅飞开 2–4 个区块就不跟了，
            // 跟随首领却能跟几千格）。原来是「围着一个每 tick 更新的固定点站」，没有跟随首领的那套（远了起飞 / 赶路、跨维度过门、搭上高处）。
            // 那名玩家不在线 / 死了时照旧就地驻扎（LeaderArmy.view0）
            UUID followed = arriving || stealthTarget != null || u.standalone() || !FOLLOW_PLAYER_AS_LEADER ? null : LeaderArmy.ofUnit(u).followedPlayer(u);
            Player followedPlayer = followed == null ? null : server.getPlayerList().getPlayer(followed);
            if (followedPlayer != null && followedPlayer.isAlive()) {
                master = followedPlayer;
                var v = u.view;
                u.view = new io.github.noncontextual.playerecho.brain.core.OrderView(io.github.noncontextual.playerecho.brain.core.OrderView.Anchor.LEADER, null, v.station(), v.gate(), v.scan(),
                        v.attack(), null, 0, v.seq(), v.counter(), v.tick(), v.leading(), v.primary());
            }
            var caller = GlideCall.caller(u, p);
            if (caller != null) {
                // Recall overrides execution, while ordinary hearing and stored orders keep progressing.
                u.attackTick(p, LeaderArmy.ofUnit(u), -1, null, server.getTickCount());
                u.command.roaming(false);
                u.holdSpot.holdCell = false;
                u.squadLead = null;
                master = caller;
                // 召来途中不接怪（RECALL 只还手贴身打我的，N20）：手里的怪随之不可打，空中技能按丢目标收尾、交还命令层
                u.view = new io.github.noncontextual.playerecho.brain.core.OrderView(io.github.noncontextual.playerecho.brain.core.OrderView.Anchor.LEADER, null,
                        io.github.noncontextual.playerecho.brain.core.OrderView.Station.FORMATION, io.github.noncontextual.playerecho.brain.core.OrderView.Gate.RECALL,
                        io.github.noncontextual.playerecho.brain.core.OrderView.Scan.DYNAMIC, null, null, 0, 0, null, server.getTickCount());
            }
            u.anchor = u.view.fixed();
            u.beds.leader = step == null && stealthTarget == null && caller == null ? sleepLeader : null;
            if (u.beds.leader == null) u.beds.release(p);
            if (u.beds.sleeping() && p.isSleeping() && p.hurtTime == 0 && !p.isOnFire() && !p.isUnderWater()
                    && p.getHealth() > p.getMaxHealth() / 2 && u.view.attack() == null && u.command.hunt() == null)
                return UnitHost.Prep.HOLD;
            // 坚守原地（stance_v3 §3）：在站点上脚不动；被推离时放开，命令层走回去
            BotInput.of(p).standLock = u.holdSpot.standing() && !u.holdSpot.standAway(p);
            s.bind(p, master);
            return UnitHost.Prep.DECIDE;
        }

        @Override
        public void fail(UnitHost s, RuntimeException ex) {
            u.beds.release(server.getPlayerList().getPlayer(u.id));
            ModLog.LOG.error("NULL {} 行动出错", s.name(), ex);
            BotInput.remove(u.id);
            UNITS.remove(name, u);
            BY_ID.remove(u.id, u);
        }
    }

    private static final UUID NO_ONE = new UUID(0, 0);

    /**
     * 独立重锤手的命令视图（leader_commands §7）：有 owner = 默认姿态、跟随我（跟 owner），没有攻击、反击记录、拴绳；没有 owner = 无命令（NONE）。
     * 不读任何编队状态，领袖的命令到不了它
     */
    private static io.github.noncontextual.playerecho.brain.core.OrderView standaloneView(BotUnit u, ServerPlayer p, long now) {
        u.attackTick(p, LeaderArmy.ofUnit(u), -1, null, now);
        if (u.owner == null) return io.github.noncontextual.playerecho.brain.core.OrderView.NONE;
        LeaderOrderSpec spec = LeaderOrderSpec.get();
        LeaderOrderSpec.Option so = spec.stance(spec.defStance()), oo = spec.order(spec.defOrder());
        return new io.github.noncontextual.playerecho.brain.core.OrderView(io.github.noncontextual.playerecho.brain.core.OrderView.Anchor.LEADER, null, LeaderOrderSpec.station(oo),
                LeaderOrderSpec.gate(so), LeaderOrderSpec.scan(oo), null, null, 0, 0, null, now);
    }

    /**
     * 兵离场：人物（阵亡、解散、坠入虚空）离开编队并记进编队的阵亡记录（squad_templates §9.1 ②，同原来的独立重锤手）；通用兵 forget = true 时离开编队，
     * 否则留给每 20 tick 的 sweep
     */
    static void left(String name, BotUnit u, boolean forget) {
        u.beds.release(null);
        // M7：离场放掉全部预约（桥头、窄地一趟、搭上去名额、落点、站位）
        io.github.noncontextual.playerecho.brain.control.route.Reservations.get().release(u.id);
        if (u.standalone()) return;
        if (u.spec.placement().personalSlot()) LeaderArmy.ofUnit(u).personGone(name);
        else if (forget) LeaderArmy.ofUnit(u).forget(name);
    }

    // ---------------- 指令 ----------------

    /** /playerecho army list（命令树在 PlayerEchoCommands.armyNode） */
    public static int listCommand(CommandSourceStack src) {
        MinecraftServer server = src.getServer();
        List<String> lines = new ArrayList<>();
        for (Map.Entry<String, BotUnit> e : UNITS.entrySet()) {
            ServerPlayer p = BotProfiles.online(server, e.getKey());
            // 独立重锤手借 ranks.slicee 习惯层，profile 是 slicee，列表按身份写「重锤手」
            String label = Dismissal.isFighter(e.getKey()) ? "重锤手" : e.getValue().profile();
            lines.add((p == null ? e.getKey() : p.getName().getString()) + "(" + label + ")");
        }
        Player lp = leader() == null ? null : server.getPlayerList().getPlayer(leader());
        String head = "[PlayerEcho] 首领：" + (lp == null ? "无" : lp.getName().getString()) + "；" + lines.size() + " 名：";
        src.sendSuccess(() -> Component.literal(head + String.join(", ", lines)), false);
        return lines.size();
    }

    /** 在 src 的位置附近按 1.5 格间距排成方阵生成 n 名；owner = 执行者（是玩家时） */
    /** rank = 兵种 Bot 引用（preset:troop:…，或兵种键 soldier 等，按召唤者军队的兵种池家族找）或人物 id */
    public static int spawnHere(CommandSourceStack src, String rank, int n) {
        ServerLevel w = src.getLevel();
        net.minecraft.world.phys.Vec3 c = src.getPosition();
        UUID owner = src.getEntity() instanceof Player pl ? pl.getUUID() : null;
        int side = (int) Math.ceil(Math.sqrt(n)), ok = 0, refused = 0;
        for (int i = 0; i < n; i++) {
            net.minecraft.world.phys.Vec3 pos = c.add((i % side - (side - 1) / 2.0) * 1.5, 0, (i / side - (side - 1) / 2.0) * 1.5);
            // 命令入口：兵进召唤者的军队（LeaderArmy.forOwner）。他名下有几支时，进 roster 里有这个兵种键（或人物表里有这名人物）的那一支，
            // 按军队表的顺序取第一支；都没有就照旧按 forOwner 那一支拒绝
            LeaderArmy into = LeaderArmy.forOwner(owner);
            boolean named = SquadPersons.byId(rank) != null;
            for (LeaderArmy mine : LeaderArmy.all()) {
                if (owner == null || !owner.equals(mine.leader) && !owner.equals(mine.holder())) continue;
                if (named ? SquadPersons.byId(mine.preset().faction(), rank) != null : StagedBots.troopBot(mine.faction, rank) != null) {
                    into = mine;
                    break;
                }
            }
            var person = named ? SquadPersons.byId(into.preset().faction(), rank) : null;
            String r = named ? null : StagedBots.troopBot(into.faction, rank);
            boolean done = r != null ? BotSpawning.spawn(src, w, pos, 0f, r, owner, null, false, -1, into)
                    : person != null && BotSpawning.spawnNamed(src, w, pos, 0f, Positions.named(person), owner, false, -1, into);
            if (done) ok++;
            else if (r != null && BotSpawning.commandersFull(src.getServer()) && Positions.letters(owner, Positions.effectiveRow(owner, Position.bot(r, 1)))) {
                refused = n - i;
                break;
            }
        }
        int spawned = ok;
        String tail = refused > 0 ? "；拒绝 " + refused + " 名：" + CommanderLetters.FULL : "";
        src.sendSuccess(() -> Component.literal("[PlayerEcho] 生成 " + spawned + " 名 " + rank + tail), false);
        return spawned;
    }

    /** 这支军队现在有几名兵：在场的加等上线的（待命的也在其中）。重领信物前算「会解散几名」用 */
    public static int strength(LeaderArmy army) {
        int n = 0;
        for (BotUnit u : UNITS.values()) if (!u.standalone() && LeaderArmy.ofUnit(u) == army) n++;
        for (BotSpawning.Pending pd : BotSpawning.PENDING.values()) if (pd.army() == army && !(pd.spec().placement().standalone())) n++;
        return n;
    }

    public record SummonMember(String life, Placement placement, boolean staged, int squad) {}

    public static Map<String, SummonMember> summonMembers(LeaderArmy army, String leader) {
        Map<String, SummonMember> members = new LinkedHashMap<>();
        UNITS.forEach((name, unit) -> {
            if (!name.equalsIgnoreCase(leader) && !unit.standalone() && LeaderArmy.ofUnit(unit) == army)
                members.put(name, new SummonMember(unit.incarnation, unit.spec.placement(), unit.command.held(), army.squadOf(name)));
        });
        BotSpawning.PENDING.forEach((name, pending) -> {
            if (!name.equalsIgnoreCase(leader) && pending.army() == army && !pending.spec().placement().standalone())
                members.put(name, new SummonMember(pending.life(), pending.spec().placement(), pending.staged(), pending.squad()[0]));
        });
        return members;
    }

    public static boolean present(String name) {
        String k = name.toLowerCase(Locale.ROOT);
        return UNITS.containsKey(k) || BotSpawning.PENDING.containsKey(k);
    }

    static int assignedSquad(LeaderArmy army, String name) {
        String key = name.toLowerCase(Locale.ROOT);
        var pending = BotSpawning.PENDING.get(key);
        return pending != null && pending.army() == army ? pending.squad()[0] : army.squadOf(key);
    }

    public static boolean isUnit(String name) {
        return UNITS.containsKey(name.toLowerCase(Locale.ROOT));
    }

    /** 出兵时排在前面：生在编制第一行的兵（行序即出兵顺序，ontology §1.3） */
    static boolean isVanguard(String name) {
        BotUnit u = UNITS.get(name.toLowerCase(Locale.ROOT));
        return u != null && u.spec.placement().vanguard();
    }

    /** 喊话接收者表，每次喊话复用 */
    static final List<CallOut.Listener> LISTENERS = new ArrayList<>();

    /** 同一首领、同一世界里在场的兵数（brain.core.Crowd 的 n）；每 tick 数一遍，各兵共用 */
    private static long crowdTick = Long.MIN_VALUE;
    private static final Map<String, Integer> CROWD = new HashMap<>();

    static int crowd(UUID owner, String world, long now) {
        if (now != crowdTick) {
            crowdTick = now;
            CROWD.clear();
            for (BotUnit u : UNITS.values()) {
                ServerPlayer q = u.lastSeenPlayer();
                if (q == null || u.owner == null) continue;
                CROWD.merge(u.owner + "|" + WorldScope.id(q), 1, Integer::sum);
            }
        }
        return CROWD.getOrDefault(owner + "|" + world, 0);
    }

    /** 在场与等待上线的 NULL 通用兵数（NULL 上限 UnitCap 数的就是它）；人物（_slicee）不算，归 personCount / NullArmy.personCount */
    public static int count() {
        return UNITS.size() + BotSpawning.PENDING.size() - personCount();
    }

    public static int personCount(LeaderArmy army) {
        int n = 0;
        for (BotUnit u : UNITS.values()) if (u.spec.placement().personalSlot() && (army == null || LeaderArmy.ofUnit(u) == army)) n++;
        for (BotSpawning.Pending p : BotSpawning.PENDING.values()) if (p.spec().placement().personalSlot() && (army == null || p.army() == army)) n++;
        return n;
    }

    public static int personCount() { return personCount(null); }

    public static final String FIGHTER_TAG = "sr.mace";

    public static final int MAX_FIGHTERS = 12;

    /**
     * 数据包士兵按计分 #next sr 递增命名 Soldier_<n>，数据包写不了名字缓存，这里提前替它缓存接下来几个名字（BotProfiles 的同一条理由）。
     */
    public static void precacheDatapackSoldiers(MinecraftServer server) {
        ServerScoreboard sb = server.getScoreboard();
        Objective obj = sb.getObjective("sr");
        if (obj == null) return;
        ReadOnlyScoreInfo score = sb.getPlayerScoreInfo(ScoreHolder.forNameOnly("#next"), obj);
        int next = score == null ? 0 : score.value();
        for (int n = Math.max(next + 1, soldiersCachedUpTo + 1); n <= next + 5; n++) {
            BotProfiles.precache(server.services().nameToIdCache(), "Soldier_" + n, UUIDUtil.createOfflinePlayerUUID("Soldier_" + n));
            soldiersCachedUpTo = n;
        }
    }

    private static int soldiersCachedUpTo;

    public static void resetDatapackSoldiers() {
        soldiersCachedUpTo = 0;
    }
}
