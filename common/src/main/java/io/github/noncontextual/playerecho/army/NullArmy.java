package io.github.noncontextual.playerecho.army;

import net.minecraft.core.UUIDUtil;
import io.github.noncontextual.playerecho.boss.BossSummons;
import io.github.noncontextual.playerecho.brain.data.Difficulty;
import io.github.noncontextual.playerecho.unit.Position;
import io.github.noncontextual.playerecho.unit.Placement;
import io.github.noncontextual.playerecho.unit.SoldierEquipment;
import io.github.noncontextual.playerecho.brain.core.SwitchRegistry;
import io.github.noncontextual.playerecho.deploy.EntryActions;
import io.github.noncontextual.playerecho.deploy.DeploymentReservations;
import io.github.noncontextual.playerecho.deploy.EntryConcealment;
import io.github.noncontextual.playerecho.deploy.GenerationCommit;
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
import io.github.noncontextual.playerecho.unit.UnitRank;
import io.github.noncontextual.playerecho.unit.UnitSpec;
import io.github.noncontextual.playerecho.unit.Origin;
import io.github.noncontextual.playerecho.world.SkinCards;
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
import io.github.noncontextual.playerecho.world.ManagedProfile;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.input.InputSession;
import io.github.noncontextual.playerecho.world.TeamCache;
import io.github.noncontextual.playerecho.weapons.TntBombard;
import io.github.noncontextual.playerecho.platform.CommandResult;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.world.WorldState;
import io.github.noncontextual.playerecho.platform.Hooks;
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
import net.minecraft.server.players.UserNameToIdResolver;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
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
    private static java.util.function.Function<String, SpawnPreparation> prepareSpawn = name -> DEFAULT_SPAWN;
    private static SpawnObserver spawnObserver;

    public static void wireSpawnPreparation(java.util.function.Function<String, SpawnPreparation> preparation) {
        prepareSpawn = preparation;
    }

    public static void wireSpawnObserver(SpawnObserver observer) {
        spawnObserver = observer;
    }

    public static Staging.RosterPresence stagingRoster() {
        return new Staging.RosterPresence() {
            @Override public int stagedCount() { return NullArmy.stagedCount(); }

            @Override public boolean registered(ServerPlayer player) {
                var pending = PENDING.get(player.getName().getString().toLowerCase(Locale.ROOT));
                return unitOf(player) != null || pending != null && pending.matches(player);
            }

            @Override public boolean stagedPending(String name) { return NullArmy.stagedPending(name); }

            @Override public boolean canRelease(ServerPlayer player) {
                var unit = unitOf(player);
                return unit == null || !unit.command.held() || NullArmy.unitRefusal(unit) == null;
            }
        };
    }

    public static UnitDirectory unitDirectory() {
        return new UnitDirectory() {
            @Override public BotUnit player(ServerPlayer player) { return unitOf(player); }

            @Override public BotUnit id(UUID id) { return soldier(id); }

            @Override public UUID leader(BotUnit unit) { return obeyed(unit); }

            @Override public Formation formation() { return formation; }

            @Override public int crowd(UUID owner, String world, long now) { return NullArmy.crowd(owner, world, now); }

            @Override public int shout(BotUnit unit, ServerPlayer player, LivingEntity attack, long now) {
                return NullArmy.shout(unit, player, attack, now);
            }

            @Override public boolean leaderImmune() { return LEADER_IMMUNE; }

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
                return LeaderArmy.ceremonyFor(name);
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
    public static final int MAX_UNITS = UnitCap.MAX;
    static final int SPAWN_TIMEOUT = 600;

    /**
     * 通用兵种 = 阵营文件 roster 里的一行（design/army_model.md S5.1，作者 11-14 纲领「先模块化」；原来是写死 NULL 四个兵种的枚举）。
     * 身份 =（阵营, 兵种键）：每个阵营每个键只有一个实例，可以用 == 比。key = 阵营文件 ranks.&lt;key&gt; 与命令写法；
     * 座位不带打法（player_layer_1213 §5 第 1 条：快捷栏格位照 kit，补什么看这名兵的偏好与熟练度，出生手持格问大脑的近战选法，站位不分组）；naming / vanguard / pathBlock 见 FactionDefs.RankDef。
     * 时期限制查兵所属军队的时期（inEra(era)；不带参数的问 NULL 军）。ordinal = roster 下标：未编队池的编号（Squad.pool）与编成计数的下标，
     * 所以 roster 只能在末尾加兵种、至多 MAX 个。四个常量是 NULL 的四行，序号 0–3 不变；不带阵营的 values / byKey / valueOf = NULL 的
     */
    public static final class Rank {
        private Rank() {}

        public static boolean validSupplyIdentity(String faction, String rank, int squad) {
            if (squad >= Squad.COUNT) return false;
            valueOf(faction.isEmpty() ? LeaderArmy.ROOT_KEYED : faction, rank);
            return true;
        }
        /** 一个阵营的兵种池上限，后面的槽留给人物和外援。 */
        public static final int MAX = 8;
        private static final Map<String, UnitRank[]> ROSTERS = new HashMap<>();
        // 参数是文件里没写时的默认；实际值读阵营文件 ranks.<key>（FactionDefs.rank，design/army_relations.md §2.6）
        public static final UnitRank SOLDIER = registered("null", 0, "soldier", new FactionDefs.RankDef("士兵", false, "alnum", false, null)),
                GENERAL = registered("null", 1, "general", new FactionDefs.RankDef("将军", false, "underscored", false, null)),
                COMMANDER = registered("null", 2, "commander", new FactionDefs.RankDef("指挥官", false, "letters", true, null)),
                WRAITH = registered("null", 3, "wraith", new FactionDefs.RankDef("Wraith", false, "pool", false, null));
        static {
            ROSTERS.put("null", build("null", new UnitRank[]{SOLDIER, GENERAL, COMMANDER, WRAITH}));
        }

        private static UnitRank described(String faction, int index, String key, FactionDefs.RankDef d) {
            return new UnitRank(faction, index, key, d.label(), d.survivesToken(), d.naming(),
                    d.vanguard(), d.pathBlock(), LeaderArmy.ROOT_KEYED.equals(faction) && "pool".equals(d.naming()));
        }

        private static UnitRank registered(String faction, int index, String key, FactionDefs.RankDef fallback) {
            return described(faction, index, key, FactionDefs.rank(faction, key, fallback));
        }

        public static UnitRank execution(String faction, Placement seat) {
            UnitRank rank = byKey(seat.faction(faction), seat.rank());
            return rank != null ? rank : COMMANDER;
        }

        /** 阵营文件 roster 的各行，head = 已有的开头几行（NULL 的四个常量）；roster 里没写到的 head 行照样在，多写的接在后面，超出 MAX 的丢掉 */
        private static UnitRank[] build(String faction, UnitRank[] head) {
            List<UnitRank> out = new ArrayList<>(List.of(head));
            for (String key : FactionDefs.roster(faction)) {
                if (out.stream().anyMatch(r -> r.key.equals(key))) continue;
                if (out.size() >= MAX) {
                    ModLog.LOG.error("factions/{}.json: roster 至多 {} 个兵种，{} 起丢掉", faction, MAX, key);
                    break;
                }
                out.add(registered(faction, out.size(), key, new FactionDefs.RankDef(key, false)));
            }
            return out.toArray(UnitRank[]::new);
        }

        /** 这个阵营的兵种，roster 顺序。阵营文件没有 roster 的军队 id（只有测试会建）用 NULL 的那几行（同 FactionDefs.era 的规则） */
        public static synchronized UnitRank[] roster(String faction) {
            faction = io.github.noncontextual.playerecho.brain.data.ContentRegistry.configurationKey(faction);
            UnitRank[] r = ROSTERS.get(faction);
            if (r == null) ROSTERS.put(faction, r = FactionDefs.roster(faction).isEmpty() ? ROSTERS.get("null") : build(faction, new UnitRank[0]));
            return r;
        }

        /** 补兵与建队的生成顺序（squad_templates §4 ③）、出兵的先后：vanguard 的兵种在前，其余按 roster 倒序（NULL：指挥官 → Wraith → 将军 → 士兵） */
        public static UnitRank[] spawnOrder(String faction) {
            UnitRank[] all = roster(faction);
            List<UnitRank> out = new ArrayList<>();
            for (UnitRank r : all) if (r.vanguard) out.add(r);
            for (int i = all.length - 1; i >= 0; i--) if (!all[i].vanguard) out.add(all[i]);
            return out.toArray(UnitRank[]::new);
        }

        public static UnitRank[] values() {
            return roster("null").clone();
        }

        public static UnitRank valueOf(String name) {
            return valueOf("null", name);
        }

        public static UnitRank valueOf(String faction, String name) {
            for (UnitRank r : roster(faction)) if (r.name().equals(name)) return r;
            throw new IllegalArgumentException("No rank " + faction + "/" + name);
        }

        public static boolean inEra(UnitRank rank, FactionDefs.Era era) {
            return era.hasRank(rank.key);
        }

        public static String eraNote(UnitRank rank, FactionDefs.Era era) {
            return era.missing(rank.label);
        }

        /** 这个阵营里键为 key 的兵种；没有为 null */
        public static UnitRank byKey(String faction, String key) {
            for (UnitRank r : roster(faction)) if (r.key.equals(key)) return r;
            return null;
        }
    }

    public record Birth(UUID actor, Players.Born born, long epoch,
                        io.github.noncontextual.playerecho.brain.assign.HabitDraw.Result habits,
                        SoldierEquipment.Loadout loadout) {
        public String name() { return born.name(); }
        public Placement placement() { return born.spec().placement(); }
    }

    static boolean admit(boolean ours, UUID actual, UUID actor) {
        return ours && actor.equals(actual);
    }

    record Pending(UUID owner, UUID hunt, boolean staged, int[] waited, int[] squad, String life, LeaderArmy army, Birth birth) {
        UnitRank rank() { return birth.born().as(); }
        boolean matches(ServerPlayer body) { return admit(Bots.ours(body), body.getUUID(), birth.actor()); }
        boolean tag(ServerPlayer body) {
            if (!matches(body)) return false;
            body.addTag(spec().placement().standalone() ? FIGHTER_TAG : TAG);
            return true;
        }
        UnitSpec spec() { return birth.born().spec(); }
        Origin origin() { return birth.born().origin(); }
        SkinCards.Look skin() { return birth.born().look(); }
    }

    private record Reservation(LeaderArmy army, Birth birth) {}
    private static final Map<String, Reservation> QUEUED_BIRTHS = new LinkedHashMap<>();

    private static UnitSpec resolve(MinecraftServer server, Players.Entries entries, Players.Player player, Difficulty.Preset difficulty) {
        return Players.resolve(player, entries, n -> nameTaken(server, n), skin -> Players.inUse(server, skin),
                difficulty == null ? Difficulty.current() : difficulty);
    }

    public static Birth soloBirth(MinecraftServer server, UUID owner, Players.Player player) {
        var spec = resolve(server, Players.entries(owner), player, null);
        if (spec == null || personalRoom(LeaderArmy.nul()) == 0) return null;
        var b = Players.born(LeaderArmy.nul(), Rank.SOLDIER, spec.at(spec.placement().solo().owned(owner)), null);
        return freeze(server, NullIds.fresh(b.name()), b);
    }

    public static Birth freeze(MinecraftServer server, UUID actor, Players.Born born) {
        var seat = born.spec().placement();
        if (seat.address() == null) {
            var address = new Placement.Address(null, null, 0, seat.account() == null ? "single" : seat.account(), 0);
            var spec = born.spec().at(new Placement(address, seat.reserve(), seat.bot(), seat.partition(), seat.treatment(), seat.standalone()));
            born = new Players.Born(born.name(), spec, born.as(), born.origin(), born.look());
        }
        var gear = SoldierEquipment.freeze(server, born.spec());
        if (gear == null) return null;
        long epoch = BotUnit.testSeed == null ? server.getTickCount() : BotUnit.testSeed;
        return freeze(server.services().nameToIdCache(), actor, born, epoch, gear);
    }

    static Birth freeze(UserNameToIdResolver cache, UUID fallback, Players.Born born, long epoch, SoldierEquipment.Loadout gear) {
        // 同名新生命沿用本模组缓存的身体。抽取、排队和上线核验必须使用同一个 UUID。
        UUID actor = BotProfiles.cachedId(cache, born.name(), fallback);
        return new Birth(actor, born, epoch, UnitSpec.resolveHabits(born.spec(), actor, epoch, null), gear);
    }

    public static boolean reserve(MinecraftServer server, LeaderArmy army, Birth birth) {
        return !nameTaken(server, birth.name()) && QUEUED_BIRTHS.putIfAbsent(birth.name().toLowerCase(Locale.ROOT), new Reservation(army, birth)) == null;
    }

    public static void release(Birth birth) {
        QUEUED_BIRTHS.computeIfPresent(birth.name().toLowerCase(Locale.ROOT), (key, r) -> r.birth() == birth ? null : r);
    }

    private record Doomed(String name, int[] ticks) {}

    static final Map<String, BotUnit> UNITS = new LinkedHashMap<>();
    /** 同一批兵按 UUID（喊话按实体分区取到玩家后查兵） */
    private static final Map<UUID, BotUnit> BY_ID = new HashMap<>();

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
     * 一名归属人的队伍（design/army_model.md §5.2；原版一名玩家只能在一个队伍里，所以队伍跟着人走）：他已经在不是本模组建的队伍里
     *（地图队伍）→ 用那个；否则 → 他名下的军队里顺序最靠前那支的队伍；名下没有军队 → null。name = 他在记分板上的名字（他可以不在线）
     */
    static net.minecraft.world.scores.PlayerTeam holderTeam(MinecraftServer server, UUID person, String name) {
        var now = server.getScoreboard().getPlayersTeam(name);
        if (now != null && !ArmyTeams.armyTeam(now)) return now;
        for (LeaderArmy a : LeaderArmy.all()) if (person.equals(a.holder())) return ArmyTeams.armyTeam(server, a.faction);
        return null;
    }

    /**
     * 归属人换人时重算一个人的队伍（只在这时算，不是每 tick；信物只是离身不动队伍）：他进 holderTeam，名下各支军队在线的兵跟进同一个队伍；
     * 名下不再有军队的人移出本模组的队伍（地图队伍不动）。O(在线玩家数)，只在换人事件里
     */
    private static void reteam(MinecraftServer server, UUID person, String name) {
        var scoreboard = server.getScoreboard();
        var now = scoreboard.getPlayersTeam(name);
        var team = holderTeam(server, person, name);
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
    private static void forgetFriend(LeaderArmy army, UUID id) {
        army.counter.forget(id);
        army.leaderTargets.forget(id);
        if (ArmyBossFacts.current().leads().test(army) && ArmyBossFacts.current().player().test(id)) return;
        boolean changed = army.primaryNames.remove(id) != null;
        for (var it = army.primary.values().iterator(); it.hasNext(); ) {
            var targets = it.next();
            changed |= targets.remove(id);
            if (targets.isEmpty()) it.remove();
        }
        if (changed) WorldState.markDirty();
    }

    /** 兵进哪个队伍：所属军队归属人的队伍；军队从没有过归属人（命令或测试直接生成的兵）照旧进召唤者的队伍，召唤者没有队伍进这支军队的 */
    private static void joinTeam(MinecraftServer server, String member, LeaderArmy army, UUID owner) {
        if (FactionDefs.soloArmy(army.faction)) return;
        UUID holder = army.holder();
        var team = holder == null ? null : holderTeam(server, holder, Tokens.holderName(army.faction));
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

    static final Map<String, Pending> PENDING = new HashMap<>();
    private static final List<Doomed> DOOMED = new ArrayList<>();
    private static final Map<String, Integer> CANCELLED_JOINS = new HashMap<>();
    /** 被触发的信物：触发者的名字、军队 id；等下一次 trackTotem 让那支军队坠虚空 */
    private record Popped(String holder, String army) {}

    private static final List<Popped> POPPED = new ArrayList<>();

    /**
     * 原版触发不死图腾的那一处（mixin/LivingEntityMixin；只在玩家身上触发）：被触发的那一枚是有效信物 → 那支军队的信物编号当场清空，
     * 坠虚空排到下一次 trackTotem（时机同改前；这里在伤害结算里，不动兵表）。带兵标记的假人触发的不算（它当不了首领）。
     * 按被触发的那一枚判，不按「信物不见了 + 用过不死图腾的次数涨了」（design/army_model.md S2.2）：那种判法一名玩家只记得住一支军队，
     * 背包里的信物同一 tick 被挪走而副手的普通图腾弹掉也会算成信物触发
     */
    public static void tokenPopped(ServerPlayer player, ItemStack used) {
        if ((player.getTags().contains(TAG) || player.getTags().contains(FIGHTER_TAG)) && !ArmyBossFacts.current().player().test(player.getUUID())) return;
        String army = Tokens.validArmy(used);
        if (army == null) return;
        Tokens.consumed(army);
        // 坠不坠虚空是阵营文件里信物的一个字段（voidOnPop，只有 NULL 是 true）；别的阵营的信物被用掉只是没了，军队留下
        if (Tokens.def(army).voidOnPop()) POPPED.add(new Popped(player.getName().getString(), army));
    }

    /** LivingEntityMixin：原版判不死图腾之前、图腾刚弹掉之后。boss 秒换图腾（BossSummons.refill），别人什么都不做 */
    public static void bossTotem(ServerPlayer player) {
        ArmyBossFacts.current().refillTotem().accept(player);
    }

    /** LivingEntityMixin：图腾刚弹掉（boss 的普通图腾 → 图腾弹出波，JamatoBoss.popped） */
    public static void bossTotemPopped(ServerPlayer player, ItemStack used) {
        ArmyBossFacts.current().poppedTotem().accept(player, used);
    }

    /** 这名兵所在军队的现任首领（记在军队上，LeaderArmy.leader；每支军队同一套，design/army_model.md S2.1） */
    static UUID leaderOf(BotUnit u) {
        return LeaderArmy.ofUnit(u).leader;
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

    private NullArmy() {}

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
        QUEUED_BIRTHS.clear();
        SupplyJobs.clearRuntime();
        SLOTS.clear();
        UNITS.clear();
        BY_ID.clear();
        LEADER_CALLS.clear();
        PENDING.clear();
        JOINS.clear();
        QUEUED.clear();
        DOOMED.clear();
        CANCELLED_JOINS.clear();
        POPPED.clear();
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

    public static void register() {
        // 刚连上就挂兵标记（早于它的第一个世界 tick）：地图数据包按 tag 区分真人与兵时，不会在待命队列补标记前把兵当新玩家处理
        //（babel 11-05：图书馆数据包把未带标记的待命兵传进地图）；正式入军照旧在 PENDING 处理里
        Hooks.JOIN.register(p -> {
            Pending pd = PENDING.get(p.getName().getString().toLowerCase(Locale.ROOT));
            if (pd != null) pd.tag(p);
        });
        Hooks.TICK_END.register(NullArmy::tick);
    }

    // ---------------- 物品 ----------------

    /**
     * 分批上线（docs/design/staggered_spawn.md，作者 11-14）：登记（上限、名字、编队、PENDING）照旧当场做完，假玩家加入服务器这一步排队，
     * 每 tick 放行 JOINS_PER_TICK 名——72 名兵在同一 tick 加入是一次约 2 秒的卡顿（单 tick 最长 642 ms）。0 = 不排队（GameTest 默认）
     */
    // 默认 1：实图 72 兵（视距 16）量到一名兵加入约占世界侧 25–30 ms（新玩家周围的区块追踪），每 tick 4 名时每 tick 仍有 120–150 ms，和不排队没有差别
    public static int JOINS_PER_TICK = Integer.getInteger("playerecho.joinsPerTick", 1);

    static final boolean SPAWN_PROF = io.github.noncontextual.playerecho.brain.core.DebugCat.PROF.on;
    private static int profRegistered, profEnlisted;
    private static long profRegisterNanos, profEnlistNanos;

    private record Join(String name, UUID id, net.minecraft.world.phys.Vec3 pos, float yaw, net.minecraft.resources.Identifier dim) {}

    private static final java.util.ArrayDeque<Join> JOINS = new java.util.ArrayDeque<>();
    private static final Set<String> QUEUED = new HashSet<>();

    private static void join(MinecraftServer server, String name, UUID id, net.minecraft.world.phys.Vec3 pos, float yaw, net.minecraft.resources.Identifier dim) {
        if (JOINS_PER_TICK <= 0) {
            BotProfiles.spawn(server, name, id, pos, yaw, dim);
            return;
        }
        JOINS.add(new Join(name, id, pos, yaw, dim));
        QUEUED.add(name.toLowerCase(Locale.ROOT));
    }

    /** 正在上线的这名 Bot 的卡给的皮肤（BotProfiles.dress 组档案时问）；不是本模组登记的生成为 null */
    public static SkinCards.Look pendingSkin(String name) {
        Pending pd = name == null ? null : PENDING.get(name.toLowerCase(Locale.ROOT));
        return pd == null ? null : pd.skin();
    }

    /** 还排在上线队列里的兵数（出兵前等它排空） */
    public static int joining() {
        return JOINS.size();
    }

    /** -Dplayerecho.followPlayerAsLeader=false：跟随指定玩家回到「围着固定点站」 */
    static final boolean FOLLOW_PLAYER_AS_LEADER = !"false".equalsIgnoreCase(SwitchRegistry.property("playerecho.followPlayerAsLeader"));

    /** NULL 军的当前首领（带着它有效信物的玩家），没有则为 null；别的军队问 LeaderArmy.leader */
    public static UUID leader() {
        return LeaderArmy.nul().leader;
    }

    // ---------------- 召唤 ----------------

    /** 最近一次 spawn 排上的兵名（小写；DevTools 按它挂上线时的附加项） */
    public static String lastSpawned;

    public static boolean spawn(CommandSourceStack feedback, ServerLevel w, net.minecraft.world.phys.Vec3 pos, float yaw, UnitRank rank, UUID owner, UUID hunt) {
        return spawn(feedback, w, pos, yaw, rank, owner, hunt, false);
    }

    /** staged：生成后在原地静止无敌待命，等 release 派出（末地待命平台用）；落队按 §5.1 填充顺序在这一刻预定 */
    public static boolean spawn(CommandSourceStack feedback, ServerLevel w, net.minecraft.world.phys.Vec3 pos, float yaw, UnitRank rank, UUID owner, UUID hunt, boolean staged) {
        return spawn(feedback, w, pos, yaw, rank, owner, hunt, staged, -1);
    }

    /** squad ≥ 0：直接预定进这一队（从模板建队、补充兵力）；−1 = 按填充顺序算。没给军队的入口（命令、测试）按召唤者算一次（LeaderArmy.forOwner） */
    public static boolean spawn(CommandSourceStack feedback, ServerLevel w, net.minecraft.world.phys.Vec3 pos, float yaw, UnitRank rank, UUID owner, UUID hunt, boolean staged, int squad) {
        return spawn(feedback, w, pos, yaw, rank, owner, hunt, staged, squad, LeaderArmy.forOwner(owner));
    }

    /** army = 这名兵进哪支军队（design/army_model.md S2.8：首领带着几件信物时，由发起生成的那一处给出，不从召唤者猜） */
    public static boolean spawn(CommandSourceStack feedback, ServerLevel w, net.minecraft.world.phys.Vec3 pos, float yaw, UnitRank rank, UUID owner, UUID hunt, boolean staged, int squad, LeaderArmy army) {
        MinecraftServer server = w.getServer();
        long tReg = System.nanoTime();
        try {
            return register(feedback, w, pos, yaw, rank, owner, hunt, staged, squad, server, army);
        } finally {
            profRegistered++;
            profRegisterNanos += System.nanoTime() - tReg;
        }
    }

    private static boolean register(CommandSourceStack feedback, ServerLevel w, net.minecraft.world.phys.Vec3 pos, float yaw, UnitRank rank, UUID owner, UUID hunt, boolean staged, int squad, MinecraftServer server,
                                    LeaderArmy army) {
        if (regularRoom() == 0) {
            feedback.sendFailure(Component.literal("[PlayerEcho] 已达上限 " + UnitCap.get() + " 名"));
            return false;
        }
        // 兵种的身份是（阵营, 键）：调用方手上是别的阵营的同键兵种（命令、测试按 NULL 的常量写）时换成这支军队 roster 里的那一行；
        // 这支军队没有这个键、或它现在的时期不出这个兵种就拒绝
        UnitRank own = Rank.byKey(army.faction, rank.key);
        if (own == null || !Rank.inEra(own, army.era())) {
            feedback.sendFailure(Component.literal("[PlayerEcho] " + Rank.eraNote(own == null ? rank : own, army.era())));
            return false;
        }
        rank = own;
        var row = Position.troop(rank.key, 1);
        if (squad > 0 && squad <= Squad.NUMBERED && army.squads[squad].template != null) {
            var target = army.squads[squad];
            owner = target.template.owner();
            row = SquadTemplates.effective(target, army.era()).stream()
                    .filter(p -> own.key.equals(p.troop())).findFirst().orElse(null);
            if (row == null) return false;
        } else {
            row = Positions.effectiveRow(owner, army.era(), row);
            if (row.count() == 0) return false;
        }
        Players.Born b = resolvePosition(server, army, owner, row, army.era());
        if (b == null) {
            feedback.sendFailure(Component.literal("[PlayerEcho] " + (Positions.letters(owner, row, army.era()) ? CommanderLetters.FULL : "已在场或待上线")));
            return false;
        }
        UUID id = actor(army, b);
        if (squad < 0) squad = SquadOps.joinSquad(army, b.spec().placement(), rank);
        else if (squad == Squad.SPECIAL) squad = Squad.pool(rank);
        return enlist(w, pos, yaw, id, b, new Enlist(army, squad, owner, staged, hunt));
    }

    public static boolean spawnNamed(CommandSourceStack feedback, ServerLevel world, net.minecraft.world.phys.Vec3 pos, float yaw,
                                     Position row, UUID owner, boolean staged, int squad, LeaderArmy army) {
        var born = resolvePosition(world.getServer(), army, owner, row, army.era());
        return born != null && spawnPerson(feedback, world, pos, yaw, born.spec(), owner, staged, squad,
                actor(army, born), army, born.origin());
    }

    /** 人物现在不能生成的原因（这支军队的时期没有他、全服唯一、刚取消的上线、人物上限），能生成为 null；spawnPerson 与补齐回执共用这一份判断 */
    public static String personRefusal(MinecraftServer server, UnitSpec spec, LeaderArmy army) {
        var failure = checkPerson(server, spec, army);
        return failure == null ? null : failure.message();
    }

    private static StageResult checkPerson(MinecraftServer server, UnitSpec spec, LeaderArmy army) {
        String name = spec.name();
        var seat = spec.placement();
        if (seat.auxiliary() && Squad.accountPool(seat) < 0) return StageResult.refused("没有对应的外援编队");
        if (server.getPlayerList().getPlayerByName(KitFamilies.playerName(name)) != null || present(name)) return StageResult.refused("已在场或待上线");
        if (CANCELLED_JOINS.containsKey(name.toLowerCase(Locale.ROOT))) return StageResult.refused("上一名刚取消上线，稍后再试");
        return seat.personalSlot() ? StageResult.personal(seat.account(), personalRoom(army))
                : regularFailure();
    }

    /** 未指定出生来源时，登记为所属军队。打法和熟练度已由 Bot 指定。 */
    public static boolean spawnPerson(CommandSourceStack feedback, ServerLevel w, net.minecraft.world.phys.Vec3 pos, float yaw, UnitSpec spec, UUID owner, boolean staged, int squad, UUID id, LeaderArmy army, Origin born) {
        MinecraftServer server = w.getServer();
        if (spec.placement().auxiliary() && squad <= 0) squad = Squad.accountPool(spec.placement());
        else if (squad < 0) squad = SquadOps.joinSquad(army, spec.placement().owned(owner), Rank.execution(army.faction, spec.placement()));
        else if (squad == Squad.SPECIAL) squad = Squad.personPool(spec.placement().account());
        String no = personRefusal(server, spec, army);
        if (no != null) {
            feedback.sendFailure(Component.literal("[PlayerEcho] " + spec.name() + "：" + no));
            return false;
        }
        Players.Born b = Players.born(army, Rank.execution(army.faction, spec.placement()), spec, born);
        return enlist(w, pos, yaw, id, b, new Enlist(army, squad, owner, staged, null));
    }

    public static String spawnAt(ServerPlayer viewer, ServerLevel world, net.minecraft.world.phys.Vec3 pos, Position row,
                                 Players.Player player, Difficulty.Preset difficulty) {
        var owner = viewer.getUUID();
        var server = world.getServer();
        var army = LeaderArmy.nul();
        boolean solo = row.troop() == null;
        if (solo) {
            if (personalRoom(army) == 0) return null;
        } else if (regularRoom() == 0) return null;
        var spec = resolve(server, Players.entries(owner), player, difficulty);
        if (spec == null) return null;
        var seat = Placement.of(row, player.bot(), owner, new Placement.Address(null, null, 0, row.id(), 0), solo);
        UnitRank rank = Rank.execution(army.faction, seat);
        var b = Players.born(army, rank, spec.at(seat), null);
        UUID id = solo ? UUIDUtil.createOfflinePlayerUUID(b.name()) : NullIds.fresh(b.name());
        return enlist(world, pos, 0f, id, b,
                new Enlist(army, solo ? -1 : SquadOps.joinSquad(army, b.spec().placement(), rank), owner, false, null)) ? b.name() : null;
    }

    private static Players.Born resolvePosition(MinecraftServer server, LeaderArmy army, UUID owner, Position row, FactionDefs.Era era) {
        return resolvePosition(server, army, owner, row, era, new Placement.Address(null, null, 0, row.id(), 0), false);
    }

    public static Players.Born resolvePosition(MinecraftServer server, LeaderArmy army, UUID owner, Position row,
                                                FactionDefs.Era era, Placement.Address address, boolean solo) {
        String ref = Positions.ref(row, era);
        var entries = Players.entries(owner);
        var spec = resolve(server, entries, entries.player(ref), null);
        if (spec == null) return null;
        var source = Positions.period(row, era);
        spec = spec.at(Placement.of(row, ref, owner, address, solo));
        UnitRank rank = Rank.execution(source.faction(), spec.placement());
        return Players.born(army, rank, spec, new Origin(source.faction(), source.id()));
    }

    public static StageResult stagePosition(ServerLevel world, net.minecraft.world.phys.Vec3 pos, LeaderArmy army, UUID owner,
                                             Position row, FactionDefs.Era era, int squad, Placement.Address address) {
        if (row.aux() == null) {
            var full = regularFailure();
            if (full != null) return full;
        }
        var b = resolvePosition(world.getServer(), army, owner, row, era, address, false);
        if (b == null) {
            if (Positions.letters(owner, row, era))
                return StageResult.lettersFull();
            return StageResult.refused("已在场或待上线");
        }
        if (row.aux() != null) {
            var failure = checkPerson(world.getServer(), b.spec(), army);
            if (failure != null) return failure;
        }
        var birth = freeze(world.getServer(), actor(army, b), b);
        if (birth == null) return StageResult.refused(Component.translatableWithFallback(
                "playerecho.generation.gear", "无法准备装备").getString());
        var name = stageBirth(world, pos, army, owner, birth, squad);
        return name == null ? StageResult.refused("已在场或待上线") : StageResult.success(name);
    }

    public static int reservedCount() {
        return (int) QUEUED_BIRTHS.values().stream().filter(r -> !r.birth().placement().personalSlot()).count();
    }

    private static StageResult regularFailure() {
        return StageResult.regular(regularOccupied(), UnitCap.get());
    }

    private static int regularOccupied() { return count() + reservedCount(); }

    public static int regularRoom() {
        return Math.max(0, UnitCap.get() - regularOccupied());
    }

    public static int personalRoom(LeaderArmy army) {
        int queued = (int) QUEUED_BIRTHS.values().stream().filter(r -> r.army() == army && r.birth().placement().personalSlot()).count();
        return Math.max(0, MAX_FIGHTERS - personCount(army) - queued);
    }

    public static UUID actor(LeaderArmy army, Players.Born b) {
        return !b.spec().placement().troop() ? UUIDUtil.createOfflinePlayerUUID(b.name()) : b.as().wraith() ? NullIds.freshWraith(b.name())
                : LeaderArmy.ROOT_KEYED.equals(army.faction) ? NullIds.fresh(b.name()) : NullIds.freshArmy(b.name());
    }

    public static String stageBirth(ServerLevel world, net.minecraft.world.phys.Vec3 pos, LeaderArmy army, UUID owner, Birth birth, int squad) {
        var seat = birth.placement();
        if (squad < 0) squad = seat.account() != null ? Squad.accountPool(seat) : Squad.pool(birth.born().as());
        return enlist(world, pos, 0f, birth, new Enlist(army, squad, owner, true, null)) ? birth.name() : null;
    }

    /** 独立 Bot 进入所属军队的第 1 队（与谁都不是自己人，不把召唤者绑定为 owner）。 */
    public static boolean spawnSolo(CommandSourceStack feedback, ServerLevel w, net.minecraft.world.phys.Vec3 pos, float yaw, Players.Player player, LeaderArmy army) {
        UnitSpec spec = resolve(w.getServer(), EntryStore.entries(feedback), player, null);
        if (spec == null) return false;
        Players.Born b = Players.born(army, Rank.COMMANDER, spec.at(spec.placement().owned(null)), null);
        String no = personRefusal(w.getServer(), b.spec(), army);
        if (no != null) {
            feedback.sendFailure(Component.literal("[PlayerEcho] " + b.name() + "：" + no));
            return false;
        }
        return enlist(w, pos, yaw, UUIDUtil.createOfflinePlayerUUID(b.name()), b,
                new Enlist(army, 1, null, false, null));
    }

    /** 归属（design/bot_atom_1213.md §2）：进哪支军队的哪一队、召唤者、先待命还是直接放开、追猎目标 */
    public record Enlist(LeaderArmy army, int squad, UUID owner, boolean staged, UUID hunt) {}

    /** 仅将已解析的单人记录排入上线队列。 */
    private static boolean enlist(ServerLevel w, net.minecraft.world.phys.Vec3 pos, float yaw, UUID id, Players.Born b, Enlist e) {
        var spec = b.spec().at(b.spec().placement().owned(e.owner()));
        var born = new Players.Born(b.name(), spec, b.as(), b.origin(), b.look());
        var birth = freeze(w.getServer(), id, born);
        return birth != null && enlist(w, pos, yaw, birth, e);
    }

    public static boolean enlist(ServerLevel w, net.minecraft.world.phys.Vec3 pos, float yaw, Birth birth, Enlist e) {
        String name = birth.name();
        String key = name.toLowerCase(Locale.ROOT);
        UUID id = birth.actor();
        release(birth);
        if (nameTaken(w.getServer(), name)) return false;
        PENDING.put(key, new Pending(e.owner(), e.hunt(), e.staged(), new int[]{0}, new int[]{e.squad()},
                UUID.randomUUID().toString(), e.army(), birth));
        try {
            join(w.getServer(), name, id, pos, yaw, w.dimension().identifier());
        } catch (RuntimeException failure) {
            PENDING.remove(key);
            throw failure;
        }
        lastSpawned = key;
        return true;
    }

    /** 在场（玩家名不分大小写）、在册、正在上线或刚取消上线的名字 */
    public static boolean nameTaken(MinecraftServer server, String name) {
        String key = name.toLowerCase(Locale.ROOT);
        return QUEUED_BIRTHS.containsKey(key) || BotProfiles.online(server, name) != null || UNITS.containsKey(key) || PENDING.containsKey(key) || CANCELLED_JOINS.containsKey(key);
    }

    /** 26 个指挥官字母都被占：spawn(COMMANDER) 返回 false 后调用方用它区分「字母满」与其他原因 */
    public static boolean commandersFull(MinecraftServer server) {
        return freeCommanderLetters(server) == 0;
    }

    public static int freeCommanderLetters(MinecraftServer server) {
        return CommanderLetters.free(n -> nameTaken(server, n) || SquadPersons.fixedName(n)).size();
    }

    // ---------------- 每 tick ----------------

    private static void enlistOnline(MinecraftServer server, ServerPlayer fake, Map.Entry<String, Pending> e,
                                     Iterator<Map.Entry<String, Pending>> it) {
        Pending pd = e.getValue();
        long tEnlist = System.nanoTime();
        profEnlisted++;
        boolean standalone = pd.spec().placement().standalone();
        // 独立重锤手进自己 owner 的队伍、挂重锤手标记（不是 NULL 军）；无 owner 的独立召唤角色（Wemmbu / FlameFrags）不进任何阵营队伍，避免和 NULL 首领同队互不攻击
        LeaderArmy joins = pd.army();
        if (standalone) {
            if (pd.owner() != null) {
                ArmyTeams.joinOwnerTeam(server, fake.getScoreboardName(), pd.owner(), joins.faction);
            } else {
                var sb = server.getScoreboard();
                var cur = sb.getPlayersTeam(fake.getScoreboardName());
                if (cur != null) sb.removePlayerFromTeam(fake.getScoreboardName(), cur);
            }
        } else joinTeam(server, fake.getScoreboardName(), joins, pd.owner());
        if (!fake.getGameProfile().properties().containsKey("textures")) {
            ModLog.LOG.warn("NULL {} 档案里没有签名皮肤（服务端离线模式时属正常），只有装了本 mod 的客户端能看到黑皮肤", e.getKey());
        } else if (InputSession.debug) {
            ModLog.LOG.info("[dbg] NULL {} 已挂签名皮肤", e.getKey());
        }
        // 同名档案 UUID 不变：不继承上一次生成留下的动作和审计基线
        BotInput.remove(fake.getUUID());
        // playerdata 里存着上一条命的风爆免摔（冲击点以下才算摔伤）和还在飞的珍珠：新兵不继承（AC-P2-47）
        // 同理，上一条命留在 playerdata 里的隐身不继承（11-14：Wraith 的名字从池里取、会重名，新生成的 Wraith 一出生就带着上一个的隐身，
        // 剩 9,164 tick——入场隐身「待命时不花」的测试在全集里因此变红）。只清隐身：试过整个清掉药水效果，
        // 全集里另两项（跨世界开翼、出发前补烟花）跟着变红，没查为什么，收窄到隐身
        if (fake.hasEffect(net.minecraft.world.effect.MobEffects.INVISIBILITY))
            fake.removeEffect(net.minecraft.world.effect.MobEffects.INVISIBILITY);
        int stalePearls = fake.getEnderPearls().size();
        boolean staleBlast = fake.isIgnoringFallDamageFromCurrentImpulse() || fake.currentImpulseImpactPos != null;
        if (stalePearls > 0 || staleBlast) {
            for (var pe : new java.util.ArrayList<>(fake.getEnderPearls())) pe.discard();
            fake.getEnderPearls().clear();
            fake.resetCurrentImpulseContext();
            ModLog.LOG.info("[spawn] {} stale playerdata cleared: explosionImpact={} pearls={}", e.getKey(), staleBlast, stalePearls);
        }
        SpawnPreparation preparation = prepareSpawn.apply(e.getKey());
        BotUnit[] made = {null};
        preparation.construct().accept(() -> made[0] = new BotUnit(fake.getUUID(), pd.rank(), pd.owner(), pd.hunt(),
                0, server.getTickCount(), pd.spec(), pd.birth().epoch(), pd.army(), pd.origin(), pd.birth().habits()));
        BotUnit unit = made[0];
        long tMade = System.nanoTime();
        unit.incarnation = pd.life();
        // PENDING is a fresh life/Kit request; recall and original-body reattachment never enter here.
        if (pd.spec().nullSkin()) fake.removeEffect(net.minecraft.world.effect.MobEffects.INVISIBILITY);
        EquipmentEscrow.archiveBeforeRekit(fake, pd.life());
        if (!EquipmentEscrow.recovery(fake).isEmpty()) fake.removeEffect(net.minecraft.world.effect.MobEffects.INVISIBILITY);
        if (!pd.staged() || !Staging.localSpectator()) Staging.free(fake);
        fake.removeTag(StrikeJob.DEPLOY_TAG);
        unit.equipment.equip(fake, pd.birth().loadout());
        long tKit = System.nanoTime();
        preparation.afterJoin().accept(server, fake);
        String ov = !pd.spec().habits().isEmpty() ? " overrides=" + pd.spec().habits() : "";
        ModLog.LOG.info("[habits] {} t{} {} {}{}", e.getKey(), server.getTickCount(), unit.habits.drawn(), unit.habits.labels(), ov);
        spawnObserver.registered(fake.getUUID(), e.getKey(), unit.profile(), unit.habits.drawn(), unit.habits.labels(),
                unit.habits.profile(), unit.triggers);
        if (pd.staged()) Staging.hold(fake);
        unit.command.hold(pd.staged());
        // 进生成时预定的编队（squad_templates §5.1）；编队状态不因军队从空到有兵而重置，新兵直接读所在编队的当前状态
        if (pd.squad()[0] >= 0) LeaderArmy.ofUnit(unit).join(e.getKey(), pd.squad()[0] == Squad.SPECIAL
                ? Squad.homePool(e.getKey(), null) : pd.squad()[0]);
        UNITS.put(e.getKey(), unit);
        BY_ID.put(unit.id, unit);
        long tBrain = System.nanoTime();
        BrainSystem.add(unit.id, unit.brain(new UnitLife(server, e.getKey(), unit)), unit.phase);
        unit.shadow.prime(fake);
        it.remove();
        long tEnd = System.nanoTime();
        profEnlistNanos += tEnd - tEnlist;
        if (SPAWN_PROF && tEnd - tEnlist > 30_000_000L) ModLog.LOG.info(String.format(Locale.ROOT,
                "[spawn-prof] slow enlist %s: construct %.1f ms | kit %.1f ms | log + stats + squad %.1f ms | brain + prime %.1f ms",
                e.getKey(), (tMade - tEnlist) / 1e6, (tKit - tMade) / 1e6, (tBrain - tKit) / 1e6, (tEnd - tBrain) / 1e6));
    }

    private static void tick(MinecraftServer server) {
        long tJoin = System.nanoTime();
        int joined = 0;
        for (int k = 0; k < JOINS_PER_TICK && !JOINS.isEmpty(); k++) {
            Join j = JOINS.poll();
            QUEUED.remove(j.name().toLowerCase(Locale.ROOT));
            // 排队期间被取消 / 清场的（PENDING 里已经没有）不再上线
            String key = j.name().toLowerCase(Locale.ROOT);
            Pending pending = PENDING.get(key);
            if (pending == null || !pending.birth().actor().equals(j.id())) continue;
            if (pending.spec().placement().auxiliary() && server.getPlayerList().getPlayerByName(KitFamilies.playerName(j.name())) != null) {
                PENDING.remove(key);
                continue;
            }
            try {
                BotProfiles.spawn(server, j.name(), j.id(), j.pos(), j.yaw(), j.dim());
                joined++;
            } catch (RuntimeException failure) {
                PENDING.remove(key);
                ModLog.LOG.error("Cannot spawn reserved player " + j.name(), failure);
            }
        }
        // debug 类别 prof：每 tick 一行，登记 / 上线 / 入军各花了多少（查生成第一 tick 的卡顿，11-14）
        if (SPAWN_PROF && (joined > 0 || profRegistered > 0 || profEnlisted > 0))
            ModLog.LOG.info(String.format(Locale.ROOT, "[spawn-prof] t=%d registered %d in %.1f ms | joined %d in %.1f ms | enlisted %d in %.1f ms (last tick)",
                    server.getTickCount(), profRegistered, profRegisterNanos / 1e6, joined, (System.nanoTime() - tJoin) / 1e6, profEnlisted, profEnlistNanos / 1e6));
        profRegistered = profEnlisted = 0;
        profRegisterNanos = profEnlistNanos = 0;
        SupplyJobs.resumeOnline(server, name -> pendingLife(name) != null, NullArmy::resumeSupply);
        for (var it = CANCELLED_JOINS.entrySet().iterator(); it.hasNext();) {
            var cancelled = it.next();
            ServerPlayer late = BotProfiles.online(server, cancelled.getKey());
            if (Bots.ours(late)) {
                Bots.despawn(late);
                it.remove();
            } else if (server.getTickCount() >= cancelled.getValue()) it.remove();
        }
        for (Iterator<Map.Entry<String, Pending>> it = PENDING.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<String, Pending> e = it.next();
            ServerPlayer fake = BotProfiles.online(server, e.getKey());
            Pending pd = e.getValue();
            // 同名的真人或其他身体抢先上线时撤掉预订。
            if (fake != null && !pd.tag(fake)) {
                it.remove();
                continue;
            }
            if (fake != null) {
                enlistOnline(server, fake, e, it);
            } else if (QUEUED.contains(e.getKey())) {
                // 还排在上线队列里（docs/design/staggered_spawn.md §3）：上线命令还没执行，不算等待
            } else if (++pd.waited()[0] > SPAWN_TIMEOUT) {
                ModLog.LOG.warn("NULL {} 没有上线", e.getKey());
                it.remove();
            }
        }

        for (Iterator<Doomed> it = DOOMED.iterator(); it.hasNext(); ) {
            Doomed d = it.next();
            if (--d.ticks()[0] <= 0) {
                Bots.despawn(BotProfiles.online(server, d.name()));
                it.remove();
            }
        }

        trackTotem(server);
        Tokens.retrySave(server);
        // 每支军队同一套（design/army_model.md S2.1）：记首领、卸任、恢复、清理、命令推进。O(军队数)，至多 3 支；各自的全表遍历按军队过滤
        List<LeaderArmy> armies = LeaderArmy.all();
        boolean sweep = server.getTickCount() % 20 == 0;
        if (sweep && LEADER_IMMUNE) syncTeams(server);
        for (LeaderArmy army : armies) {
            // 没有在线首领满 600 tick 的那一 tick：发射中的珍珠批次取消（隐身批次、召来在各自的 tick 里问 leaderGone）。编队的命令不动
            if (army.tickLeader(army.leader, server.getTickCount())) PearlDeployment.standDown(server, army.faction);
            army.resume(server, server.getTickCount());
            // 存档里有、已不在场的兵与人物丢掉（§2.2）；人物（_slicee）在场或正在上线时保留（squad_templates §9.1；NullArmy.presentSpec 含本路径的人物）。
            // 从没有过归属人的别的军队不清：那是测试直接建的名册（成员是普通假人，不在兵表里），只用来查编队的地形权限
            if (sweep && (army == LeaderArmy.nul() || !Tokens.unowned(army.faction))) {
                army.sweep(n -> UNITS.containsKey(n) || PENDING.containsKey(n));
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
                LIVING.put(u.id, army.groupKey(u, following));
                var k = u.standalone() ? null : LeaderArmy.ceremonyFor(p.getName().getString());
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
            String rankFaction = SupplyJobs.text(raw, "rankFaction");
            UnitRank rank = Rank.valueOf(rankFaction, SupplyJobs.text(raw, "rank"));
            UnitSpec spec = task.spec();
            if (spec.name() != null && !name.equalsIgnoreCase(KitFamilies.playerName(spec.name()))) return;
            var born = raw.getAsJsonObject("origin");
            Origin origin = new Origin(SupplyJobs.text(born, "faction"), SupplyJobs.text(born, "era"));
            long seed = raw.get("seed").getAsLong();
            var resolved = UnitSpec.resolveHabits(spec, player.getUUID(), seed, raw.getAsJsonObject("resolved"));
            BotUnit unit = new BotUnit(player.getUUID(), rank, owner.isEmpty() ? null : UUID.fromString(owner), null, 0,
                    raw.get("born").getAsLong(), spec, seed, army, origin, resolved);
            unit.incarnation=task.life();
            unit.equipment.restoreLoadout(player, raw.getAsJsonObject("loadout"));
            unit.equipment.resume(player);
            var brain=unit.brain(new UnitLife(player.level().getServer(),name,unit));
            UNITS.put(name,unit);BY_ID.put(unit.id,unit);
            if(!unit.standalone()&&!LeaderArmy.ofUnit(unit).members.containsKey(name)) {
                int squad=task.raw().get("squad").getAsInt();
                LeaderArmy.ofUnit(unit).join(name,squad==Squad.SPECIAL ? Squad.homePool(name,null) : squad);
            }
            if (FactionDefs.customArmy(army.faction) && army.squadOf(name) == Squad.BOSS_SQUAD) army.leader = unit.id;
            BotInput.remove(unit.id);BrainSystem.add(unit.id,brain,unit.phase);unit.shadow.prime(player);
        } catch(RuntimeException invalid) {ModLog.dataFailure("supplyEscrow." + name, invalid);}
    }

    /** 每名 NULL 的决策前生命周期；决策本身由 BrainSystem 在本监听器之后统一驱动 */
    private record UnitLife(MinecraftServer server, String name, BotUnit u) implements SoldierHost.Life {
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
            if (!u.standalone() && u.command.hunt() != null && u.command.hunt().equals(leaderOf(u))) u.command.hunt(null);
            // 刚从自己开的门里走出来时不被送回下界；之后和真人一样要自己避开门框
            if (u.portalGuard > 0) {
                u.portalGuard--;
                p.setPortalCooldown(20);
            }
            u.nav().offPath.sample(p);
            BotInput.of(p).release(p);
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
            UUID lead = u.standalone() ? null : leaderOf(u);
            Player leaderPlayer = lead == null ? null : server.getPlayerList().getPlayer(lead);
            // 军队有归属人时不退回去跟召唤者：信物在别人身上跟那个人，没人带着时原地等（兵认信物不认人，S2.6）
            Player master = leaderPlayer != null ? leaderPlayer : !u.standalone() && !Tokens.unowned(u.faction()) ? null
                    : server.getPlayerList().getPlayer(u.owner == null ? NO_ONE : u.owner);
            Player sleepLeader = master != null && master.isSleeping() && master.isAlive()
                    && !u.standalone() && WorldScope.same(master, p) ? master : null;
            // 命令不推送，兵每 tick 读自己已听到的编队状态（leader_commands §4.5、§10.3）；独立重锤手不读编队
            // 成对出门（作者 11-15）：前方安全时先走到门前两格的点，走完才读编队命令；别的兵每 tick 只多这一次判空
            var step = u.gateStep == null ? null : LeaderArmy.ofUnit(u).stepOut(u, name, p, server.getTickCount());
            u.view = u.standalone() ? standaloneView(u, p, server.getTickCount()) : step != null ? step : LeaderArmy.ofUnit(u).view(u, name, p, master, server.getTickCount());
            var stealthTarget = approach != null ? approach : StealthDeployment.following(p, u);
            if (stealthTarget != null) {
                u.attackTick(p, LeaderArmy.ofUnit(u), -1, null, server.getTickCount());
                u.command.roaming(false); u.holdCell = false; u.squadLead = null;
                master = stealthTarget;
                u.view = new io.github.noncontextual.playerecho.brain.core.OrderView(io.github.noncontextual.playerecho.brain.core.OrderView.Anchor.LEADER, null,
                        io.github.noncontextual.playerecho.brain.core.OrderView.Station.FORMATION, io.github.noncontextual.playerecho.brain.core.OrderView.Gate.HOSTILE,
                        io.github.noncontextual.playerecho.brain.core.OrderView.Scan.DYNAMIC, null, null, 0, u.view.seq(), null, server.getTickCount());
            }
            // 跟随指定玩家 = 把那名玩家当首领跟（作者 11-14「跟随指定玩家就像跟随首领」；群友 11-13：对方鞘翅飞开 2–4 个区块就不跟了，
            // 跟随首领却能跟几千格）。原来是「围着一个每 tick 更新的固定点站」，没有跟随首领的那套（远了起飞 / 赶路、跨维度过门、搭上高处）。
            // 那名玩家不在线 / 死了时照旧就地驻扎（LeaderArmy.view0）
            UUID followed = stealthTarget != null || u.standalone() || !FOLLOW_PLAYER_AS_LEADER ? null : LeaderArmy.ofUnit(u).followedPlayer(u);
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
                u.holdCell = false;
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
            BotInput.of(p).standLock = u.standing() && !u.standAway(p);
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
    private static void left(String name, BotUnit u, boolean forget) {
        u.beds.release(null);
        // M7：离场放掉全部预约（桥头、窄地一趟、搭上去名额、落点、站位）
        io.github.noncontextual.playerecho.brain.control.route.Reservations.get().release(u.id);
        if (u.standalone()) return;
        if (u.spec.placement().personalSlot()) LeaderArmy.ofUnit(u).personGone(name);
        else if (forget) LeaderArmy.ofUnit(u).forget(name);
    }
    /** 出兵后传送门不收兵的 tick 数：够走出门框；之后站在门里的时间按原版累计 */
    public static final int PORTAL_GUARD = 60;

    private static final List<String> SWEPT = new ArrayList<>();

    /**
     * 一支军队的首领 = 带着它有效信物（Tokens.carries：背包、鼠标上、自带合成格）、且不带本模组兵标记的在线玩家（含外部假人）；
     * 一名玩家带几件就是几支军队的首领（design/army_model.md S2.3）。信物被触发（tokenPopped 记下的）：那支军队坠入虚空
     *（NullArmy.survivesToken 的除外：Wraith、_slicee、独立重锤手）。
     * 分两步（§2.5，一个编号只认一枚）：先收集每名在线真人带着哪几支军队的信物，再按军队裁定谁的那一枚算数。
     * 分两步是为了不误删：甲把信物放进箱子、乙同一 tick 取走时，不能因为先扫到乙就把乙手里的当成复制品。
     * 成本：每名真人扫一遍身上 48 格；之后每支军队一次，O(带着这支军队信物的人数)
     */
    private static void trackTotem(MinecraftServer server) {
        for (Popped pop : POPPED) voidAll(server, pop.holder(), pop.army());
        POPPED.clear();
        Tokens.giveBack(server);
        List<LeaderArmy> armies = LeaderArmy.all();
        for (LeaderArmy a : armies) a.carriers.clear();
        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
            // boss 是带兵标记的假人、又是他那支军队的首领（JamatoBoss）
            if ((p.getTags().contains(TAG) || p.getTags().contains(FIGHTER_TAG)) && !ArmyBossFacts.current().player().test(p.getUUID())) continue;
            if (Tokens.sweep(p, SWEPT) > 0) LeaderNotify.actionBar(p, "已清理失效的信物");
            for (int i = 0; i < SWEPT.size(); i++) {
                LeaderArmy a = LeaderArmy.byId(SWEPT.get(i));
                if (a != null) a.carriers.add(p);
            }
        }
        for (LeaderArmy a : armies) {
            if (FactionDefs.customArmy(a.faction)) {
                ServerPlayer boss = a.leader == null ? null : server.getPlayerList().getPlayer(a.leader);
                BotUnit unit = boss == null ? null : unitOf(boss);
                if (unit == null || !boss.isAlive() || LeaderArmy.ofUnit(unit) != a) a.leader = null;
                continue;
            }
            // 归属人在这一遍里带着 → 他那一枚算数；他下线时带着（下线那一刻确认过）→ 算数的那一枚在他存档的背包里。
            // 这两种情况下别人身上的同编号物品是复制品，清掉。否则（他在线而信物已不在他身上、或从没有过归属人）→ 在线列表里第一个带着的人
            UUID holder = a.holder();
            boolean away = holder != null && Tokens.carriedAway(a.faction) && server.getPlayerList().getPlayer(holder) == null;
            ServerPlayer keep = null;
            if (holder != null) for (int i = 0; i < a.carriers.size() && keep == null; i++) if (a.carriers.get(i).getUUID().equals(holder)) keep = a.carriers.get(i);
            if (keep == null && !away && !a.carriers.isEmpty()) keep = a.carriers.get(0);
            for (int i = 0; i < a.carriers.size(); i++) {
                ServerPlayer copy = a.carriers.get(i);
                if (copy == keep || Tokens.strip(copy, a.faction) == 0) continue;
                String with = keep != null ? keep.getName().getString() : Tokens.holderName(a.faction);
                LeaderNotify.actionBar(copy, "已清除复制的" + a.label() + "信物：有效的那一枚在 " + with + " 身上");
            }
            // leader 先写再做换人的事：换人时要按新的归属人重算队伍，同一 tick 里另一支军队也可能换到同一个人
            UUID was = a.leader;
            a.leader = keep == null ? null : keep.getUUID();
            if (keep != null && !keep.getUUID().equals(was)) holderChanged(server, a, keep);
            // 档案里的「在归属人身上」：有人带着 = 在（换人的那一刻 holderChanged 已写）；归属人在线而没人带着 = 不在。
            // 归属人不在线时不动，那是他下线那一刻判的
            else if (keep != null) Tokens.carried(server, a.faction, true);
            else if (!away && holder != null && server.getPlayerList().getPlayer(holder) != null) Tokens.carried(server, a.faction, false);
        }
    }

    /**
     * 一支军队有了新首领（上一 tick 的首领不是他）。归属人换了人（design/army_model.md §2.4）：档案落盘；新旧两人各自重算队伍，名下军队的兵跟着走。
     * 没人带着之后同一个人再带上也经过这里：归属人没变，档案和队伍都不动，只有通知。每支军队同一套
     */
    private static void holderChanged(MinecraftServer server, LeaderArmy army, ServerPlayer p) {
        UUID former = army.holder();
        String formerName = Tokens.holderName(army.faction);
        Tokens.holderConfirmed(server, p, army);
        NullCrew.leaderChanged(server, p.getUUID());
        p.removeTag("sr.enemy");
        boolean changed = !p.getUUID().equals(former);
        if (changed) {
            if (former != null) reteam(server, former, formerName);
            reteam(server, p.getUUID(), p.getScoreboardName());
            // 换人最常见的是敌人夺走信物，夺的人此前多半在这支军队的反击记录、首领正在打的、首要目标里：把他拿掉；
            // 他名下别的军队和这支军队从此是自己人，两边互相记着的兵也拿掉。别的敌人照旧记着（只清成了自己人的，不整表清空）。
            // 攻击令不用在这里丢：目标成了自己人，LeaderArmy.attackTick 下一 tick 就取消它。O(在场兵数 × 他名下军队数)，只在换人事件里
            forgetFriend(army, p.getUUID());
            for (LeaderArmy other : LeaderArmy.all()) {
                if (other == army || !p.getUUID().equals(other.holder())) continue;
                for (BotUnit u : UNITS.values()) {
                    if (u.standalone()) continue;
                    if (LeaderArmy.ofUnit(u) == army) forgetFriend(other, u.id);
                    else if (LeaderArmy.ofUnit(u) == other) forgetFriend(army, u.id);
                }
            }
        }
        String notice = army.label() + " 首领：" + p.getName().getString();
        for (ServerPlayer recipient : server.getPlayerList().getPlayers()) LeaderNotify.actionBar(recipient,
                changed && recipient.getUUID().equals(former) ? army.label() + " 队伍：已退出" : notice);
    }

    /**
     * 别人在信物没人带着时领了首领 kit（army_model_addendum_1115 §7）：接管，不解散。兵全部留下；各编队的命令回到出兵默认（跟随首领 = 跟随他），
     * 姿态、编队划分、模板、方块与地形开关、敌人表都不动。归属人换人的其余几件事（队伍、反击记录、原归属人成外人）在他下一 tick 带上新信物时
     * 由 holderChanged 做，同捡起信物。事件：O(编队数)
     */
    static void takeover(MinecraftServer server, LeaderArmy army, ServerPlayer by) {
        UUID former = army.holder();
        // 归属人自己（信物丢了、被 /clear）再领：不是换人，命令不动
        if (!by.getUUID().equals(former)) army.resetOrders();
        ServerPlayer told = former == null || former.equals(by.getUUID()) ? null : server.getPlayerList().getPlayer(former);
        if (told != null) LeaderNotify.actionBar(told, army.label() + " 军被 " + by.getName().getString() + " 接管");
        ModLog.LOG.info("[leader] {} 军队被 {} 接管：兵留下 {} 名，命令回到默认", army.faction, by.getName().getString(), strength(army));
    }

    /**
     * 兵捡起了自己军队的有效信物（TokenItems.pickedUp，拾取事件）：这支军队没有了归属人，原归属人成了外人——摘出盟友表、重算他的队伍
     *（名下没有别的军队就离开本模组的队伍），所以他再打兵会被还手、主不主动打他看交战姿态。命令不变，没人能下令。O(在线玩家数)，只在事件里
     */
    static void tokenBorne(MinecraftServer server, ServerPlayer soldier, String armyId) {
        BotUnit u = BY_ID.get(soldier.getUUID());
        LeaderArmy army = LeaderArmy.byId(armyId);
        if (u == null || u.standalone() || army == null || LeaderArmy.ofUnit(u) != army) return;
        String[] former = Tokens.borne(server, army, soldier.getName().getString().toLowerCase(Locale.ROOT));
        army.leader = null;
        if (former != null) {
            UUID id = UUID.fromString(former[0]);
            reteam(server, id, former[1]);
            ServerPlayer was = server.getPlayerList().getPlayer(id);
            if (was != null) LeaderNotify.actionBar(was, army.label() + " 的信物被 " + soldier.getName().getString() + " 拿走：你现在是外人");
        }
        ModLog.LOG.info("[leader] {} 的信物在兵 {} 身上：军队没有归属人", army.faction, soldier.getName().getString());
    }

    /**
     * 拿着信物的兵死亡或离场（mixin：ServerPlayerEntity.onDeath 开头、PlayerManager.remove 开头）：它身上的信物一律掉在原地（B3、B4），
     * 不看 keepInventory，也不随消失诅咒消失。作废的旧信物一样丢下（地上的作废信物被真人捡起时清掉）。只看兵：带兵标记的假人
     */
    static void dropTokens(ServerPlayer soldier) {
        if (!soldier.getTags().contains(TAG) || !(soldier.level() instanceof ServerLevel w)) return;
        var inv = soldier.getInventory();
        // boss 的信物随消失诅咒消失（boss_jamatop_1116「boss 死了图腾随诅咒消失」）：不掉，别人捡不到他的军队
        if (ArmyBossFacts.current().player().test(soldier.getUUID())) {
            for (int i = 0; i < inv.getContainerSize(); i++) if (Tokens.isToken(inv.getItem(i))) inv.setItem(i, ItemStack.EMPTY);
            return;
        }
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack s = inv.getItem(i);
            if (s.isEmpty() || !Tokens.isToken(s)) continue;
            String army = Tokens.validArmy(s);
            inv.setItem(i, ItemStack.EMPTY);
            net.minecraft.world.entity.item.ItemEntity drop = new net.minecraft.world.entity.item.ItemEntity(w, soldier.getX(), soldier.getY() + 0.5, soldier.getZ(), s);
            drop.setDefaultPickUpDelay();
            w.addFreshEntity(drop);
            if (army != null) Tokens.unborne(w.getServer(), army, soldier.getName().getString().toLowerCase(Locale.ROOT));
        }
    }

    private static void voidAll(MinecraftServer server, String holder, String army) {
        int n = 0;
        // 独立重锤手、具名 _slicee 与 Wraith 保留（NullArmy.survivesToken，按这支军队的阵营文件）；图腾退场策略不改变保留者的编队 / 命令身份；n 只数坠虚空的
        for (var it = UNITS.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<String, BotUnit> e = it.next();
            if (e.getValue().survivesToken() || !e.getValue().standalone() && !army.equals(LeaderArmy.ofUnit(e.getValue()).faction)) continue;
            // NULL_STRIKE §信物触发首领留场
            if (e.getKey().equalsIgnoreCase(holder)) continue;
            ServerPlayer p = BotProfiles.online(server, e.getKey());
            if (p != null) {
                ServerLevel w = p.level();
                SupplyJobs.retire(p);
                p.teleportTo(p.getX(), w.getMinY() - 48, p.getZ());
                DOOMED.add(new Doomed(e.getKey(), new int[]{40}));
                n++;
            }
            BotInput.remove(e.getValue().id);
            BrainSystem.remove(e.getValue().id);
            BY_ID.remove(e.getValue().id);
            left(e.getKey(), e.getValue(), false);
            it.remove();
        }
        PENDING.values().removeIf(pd -> army.equals(pd.army().faction) && !pd.spec().placement().survivesToken(army));
        int count = n;
        LeaderArmy fallen = LeaderArmy.byId(army);
        String label = fallen == null ? army : fallen.label();
        ModLog.LOG.info("[{}] {} 的 {} 被触发：{} 名坠入虚空", label, holder, Tokens.def(army).name(), count); // QUIETCAST1213
    }

    // ---------------- 指令 ----------------

    /** /playerecho army list（命令树在 PlayerEchoCommands.armyNode） */
    public static int listCommand(CommandSourceStack src) {
        MinecraftServer server = src.getServer();
        List<String> lines = new ArrayList<>();
        for (Map.Entry<String, BotUnit> e : UNITS.entrySet()) {
            ServerPlayer p = BotProfiles.online(server, e.getKey());
            // 独立重锤手借 ranks.slicee 习惯层，profile 是 slicee，列表按身份写「重锤手」
            String label = isFighter(e.getKey()) ? "重锤手" : e.getValue().profile();
            lines.add((p == null ? e.getKey() : p.getName().getString()) + "(" + label + ")");
        }
        Player lp = leader() == null ? null : server.getPlayerList().getPlayer(leader());
        String head = "[PlayerEcho] 首领：" + (lp == null ? "无" : lp.getName().getString()) + "；" + lines.size() + " 名：";
        src.sendSuccess(() -> Component.literal(head + String.join(", ", lines)), false);
        return lines.size();
    }

    /** 在 src 的位置附近按 1.5 格间距排成方阵生成 n 名；owner = 执行者（是玩家时） */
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
            var person = SquadPersons.byId(rank);
            for (LeaderArmy mine : LeaderArmy.all()) {
                if (owner == null || !owner.equals(mine.leader) && !owner.equals(mine.holder())) continue;
                if (person != null ? person.faction().equals(mine.era().faction()) : Rank.byKey(mine.faction, rank) != null) {
                    into = mine;
                    break;
                }
            }
            UnitRank r = person != null ? null : Rank.byKey(into.faction, rank);
            boolean done = r != null ? spawn(src, w, pos, 0f, r, owner, null, false, -1, into)
                    : person != null && spawnNamed(src, w, pos, 0f, Positions.named(person.id()), owner, false, -1, into);
            if (done) ok++;
            else if (r != null && commandersFull(src.getServer()) && Positions.letters(owner,
                    Positions.effectiveRow(owner, into.era(), Position.troop(r.key, 1)), into.era())) {
                refused = n - i;
                break;
            }
        }
        int spawned = ok;
        String tail = refused > 0 ? "；拒绝 " + refused + " 名：" + CommanderLetters.FULL : "";
        src.sendSuccess(() -> Component.literal("[PlayerEcho] 生成 " + spawned + " 名 " + rank + tail), false);
        return spawned;
    }

    /** 自己的首领和自己人不进反击记录、不当目标（`-Dplayerecho.leaderImmune=false` 回到只看记分板队伍） */
    public static boolean LEADER_IMMUNE = !"false".equals(SwitchRegistry.property("playerecho.leaderImmune"));

    public static void memberHurt(ServerPlayer p, net.minecraft.world.damagesource.DamageSource src) {
        BotUnit u = BY_ID.get(p.getUUID());
        if (u == null || u.standalone() || !(src.getEntity() instanceof LivingEntity a) || a == p
                || (LEADER_IMMUNE ? Relations.friendly(p, u, a) : TeamCache.teammate(p, a)) && !Relations.ownPet(p, a)) return;
        if (a instanceof Player pl && (!Relations.targetablePlayer(pl))) return;
        // 自己的首领（现在持有效信物的人）和自己人永远不进反击记录，不管记分板队伍对不对得上（群 11-14：「有 totem 的情况下 null 会攻击我」
        // 「给自己首领的图腾打没了」「重新领一下图腾就好了」）。首领拿着信物但还没领首领 Kit 时不在军队队伍里（Tokens.NEEDS_KIT），
        // 别的模组 / 命令也会把他移出队伍；这时他的横扫、溅射伤到自己的兵，原来会被当成敌人记下来，全军还手
        LeaderArmy.ofUnit(u).counter.hit(a.getUUID(), p.level().getServer().getTickCount());
    }

    /** 这支军队现在有几名兵：在场的加等上线的（待命的也在其中）。重领信物前算「会解散几名」用 */
    public static int strength(LeaderArmy army) {
        int n = 0;
        for (BotUnit u : UNITS.values()) if (!u.standalone() && LeaderArmy.ofUnit(u) == army) n++;
        for (Pending pd : PENDING.values()) if (pd.army() == army && !(pd.spec().placement().standalone())) n++;
        return n;
    }

    public record SummonMember(String life, Placement placement, boolean staged, int squad) {}

    public static Map<String, SummonMember> summonMembers(LeaderArmy army, String leader) {
        Map<String, SummonMember> members = new LinkedHashMap<>();
        UNITS.forEach((name, unit) -> {
            if (!name.equalsIgnoreCase(leader) && !unit.standalone() && LeaderArmy.ofUnit(unit) == army)
                members.put(name, new SummonMember(unit.incarnation, unit.spec.placement(), unit.command.held(), army.squadOf(name)));
        });
        PENDING.forEach((name, pending) -> {
            if (!name.equalsIgnoreCase(leader) && pending.army() == army && !pending.spec().placement().standalone())
                members.put(name, new SummonMember(pending.life(), pending.spec().placement(), pending.staged(), pending.squad()[0]));
        });
        return members;
    }

    /**
     * 送走这一名（JamatoBoss.remove 送 boss 本人）：在兵表里的、等上线的、坠了虚空只等 DOOMED 倒计时的都算。信物坠虚空以后他已不在兵表里，
     * disband 不认得他，要等倒计时满 40 tick 才离线，这期间「已在场或待上线」挡住下一次召唤；倒计时留着还会把这 40 tick 里新召唤的他 kill 掉。
     * 返回有没有送走什么
     */
    public static boolean sendOff(MinecraftServer server, String name) {
        String key = name.toLowerCase(Locale.ROOT);
        boolean doomed = DOOMED.removeIf(d -> d.name().equals(key));
        Pending pending = PENDING.remove(key);
        BotUnit unit = UNITS.remove(key);
        if (unit != null) {
            BotInput.remove(unit.id);
            BrainSystem.remove(unit.id);
            BY_ID.remove(unit.id);
            io.github.noncontextual.playerecho.brain.control.route.Reservations.get().release(unit.id);
            if (!unit.standalone()) LeaderArmy.ofUnit(unit).forget(key);
        }
        ServerPlayer p = BotProfiles.online(server, key);
        if (p == null) {
            if (pending != null) CANCELLED_JOINS.put(key, server.getTickCount() + SPAWN_TIMEOUT);
            return doomed || pending != null || unit != null;
        }
        if (!Bots.ours(p)) return doomed || pending != null || unit != null;
        EquipmentEscrow.restore(p);
        SupplyJobs.retire(p);
        Bots.despawn(p);
        return true;
    }

    /**
     * 解散一支军队（design/army_model.md §1、§2.3；作者 11-15「重新领信物，旧军解散」）：重领信物、管理员强制重发时调。
     * 这支军队的兵全部送走——在场的、待命的、等上线的，信物被触发后留下的那几种也带走（「留下」只针对图腾弹掉）；
     * 它的隐身批次、珍珠批次、地狱门行动、TNT 轰炸按各自现有的取消流程结束（召来随 _________ 离场自己中断）；
     * 军队自己的命令与记录清空（LeaderArmy.clearForReissue）。军队对象不换，设置留下。不发新信物，那是调用方的下一步。
     * 返回送走了几名。事件：O(兵数 + 批次数)
     */
    public static int disband(MinecraftServer server, LeaderArmy army) {
        return disband(server, army, false);
    }

    public static int disband(MinecraftServer server, LeaderArmy army, boolean keepTargets) {
        ArmyBossFacts.current().cancelStaging().accept(army);
        // 先结束隐身批次：成员的装备从托管里还回身上、人回到待命位置，再走下面的遣散
        StealthDeployment.disbanded(server, army.faction);
        NullStrike.closeArmy(army);
        TntBombard.disbanded(server, gates -> gates instanceof StrikeJob job && job.army == army);
        Set<String> names = new HashSet<>();
        for (var e : UNITS.entrySet()) if (!e.getValue().standalone() && LeaderArmy.ofUnit(e.getValue()) == army) names.add(e.getKey());
        for (var e : PENDING.entrySet()) if (e.getValue().army() == army && !(e.getValue().spec().placement().standalone())) names.add(e.getKey());
        PearlDeployment.disbanded(server, army.faction, names);
        for (String name : names) {
            Pending pending = PENDING.remove(name);
            if (pending != null) {
                ServerPlayer joining = BotProfiles.online(server, name);
                if (joining == null) CANCELLED_JOINS.put(name, server.getTickCount() + SPAWN_TIMEOUT);
                else if (Bots.ours(joining)) retireDisbanded(joining);
            }
            BotUnit unit = UNITS.remove(name);
            if (unit == null) continue;
            BotInput.remove(unit.id);
            BrainSystem.remove(unit.id);
            BY_ID.remove(unit.id);
            ServerPlayer player = server.getPlayerList().getPlayer(unit.id);
            if (player == null) continue;
            // 托管里还不回去的装备（原格被别的东西占了）随这名兵一起离场：解散不因为一件装备停下
            retireDisbanded(player);
        }
        army.clearForReissue(keepTargets);
        LeaderArmy.orphan(army);
        WorldState.save();
        ModLog.LOG.info("[leader] {} 军队解散：送走 {} 名，批次与命令清空", army.faction, names.size());
        return names.size();
    }

    private static void retireDisbanded(ServerPlayer player) {
        EquipmentEscrow.restore(player);
        SupplyJobs.retire(player);
        Bots.despawn(player);
    }

    /** design/mafia.md */
    public static boolean fishingHooked(ServerPlayer holder, ItemStack rod, ServerPlayer player) {
        String faction = Tokens.validArmy(rod);
        if (!Tokens.voidsOnHook(rod, faction)) return false;
        BotUnit unit = unitOf(player);
        if (unit == null || unit.standalone() || !player.isAlive()) return false;
        LeaderArmy army = LeaderArmy.ofUnit(unit);
        if (!faction.equals(army.faction) || !holder.getUUID().equals(army.holder())
                || ArmyBossFacts.current().leads().test(army) || !Tokens.carries(holder, faction)) return false;

        String name = player.getName().getString().toLowerCase(Locale.ROOT);
        UNITS.remove(name);
        BY_ID.remove(unit.id);
        BotInput.remove(unit.id);
        BrainSystem.remove(unit.id);
        left(name, unit, true);
        EquipmentEscrow.restore(player);
        SupplyJobs.retire(player);
        Staging.clearProtection(player);
        player.stopRiding();
        player.stopUsingItem();
        player.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
        player.teleportTo(player.getX(), player.level().getMinY() - 65, player.getZ());
        DOOMED.add(new Doomed(name, new int[]{80}));
        return true;
    }

    /** 遣散每一支军队的兵（独立重锤手不在内，归 dismissFighters）：管理员命令、测试收尾 */
    public static int dismissAll(MinecraftServer server) {
        return dismiss(server, false, null);
    }

    /** 遣散这一支军队的兵（首领的「遣散」只动他下令的那支，design/army_model.md S2.8） */
    public static int dismissAll(MinecraftServer server, LeaderArmy army) {
        return dismiss(server, false, army);
    }

    /** 遣散独立重锤手（在场与正在上线的） */
    public static int dismissFighters(MinecraftServer server) {
        return dismiss(server, true, null);
    }

    /** army = null：不按军队筛 */
    private static int dismiss(MinecraftServer server, boolean fighters, LeaderArmy army) {
        int n = 0;
        for (var it = UNITS.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<String, BotUnit> e = it.next();
            if (e.getValue().standalone() != fighters || army != null && LeaderArmy.ofUnit(e.getValue()) != army) continue;
            ServerPlayer escrowOwner = server.getPlayerList().getPlayer(e.getValue().id);
            if (escrowOwner != null && !EquipmentEscrow.restore(escrowOwner)) continue;
            if (escrowOwner != null) SupplyJobs.retire(escrowOwner);
            Bots.despawn(BotProfiles.online(server, e.getKey()));
            BotInput.remove(e.getValue().id);
            BrainSystem.remove(e.getValue().id);
            BY_ID.remove(e.getValue().id);
            left(e.getKey(), e.getValue(), false);
            it.remove();
            n++;
        }
        PENDING.values().removeIf(pd -> (pd.spec().placement().standalone()) == fighters && (army == null || pd.army() == army));
        return n;
    }

    /** 在场独立重锤手的名字（小写） */
    public static List<String> fighterNames() {
        List<String> out = new ArrayList<>();
        for (Map.Entry<String, BotUnit> e : UNITS.entrySet()) if (e.getValue().standalone()) out.add(e.getKey());
        return out;
    }

    /** 这个名字是在场的独立重锤手（不分大小写） */
    public static boolean isFighter(String name) {
        BotUnit u = UNITS.get(name.toLowerCase(Locale.ROOT));
        return u != null && u.standalone();
    }

    /** 只遣散在线且位置满足 inside 的 NULL */
    public static int dismissWhere(MinecraftServer server, java.util.function.Predicate<ServerPlayer> inside) {
        int n = 0;
        for (var it = UNITS.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<String, BotUnit> e = it.next();
            ServerPlayer p = BotProfiles.online(server, e.getKey());
            if (p == null || !inside.test(p)) continue;
            if (!EquipmentEscrow.restore(p)) continue;
            SupplyJobs.retire(p);
            Bots.despawn(BotProfiles.online(server, e.getKey()));
            BotInput.remove(e.getValue().id);
            BrainSystem.remove(e.getValue().id);
            BY_ID.remove(e.getValue().id);
            left(e.getKey(), e.getValue(), false);
            it.remove();
            n++;
        }
        return n;
    }

    /** 这支军队这些编队里的兵（在场的、等上线的）。编队号是各军共用的整数，所以两边都按军队筛 */
    public static java.util.Set<String> selectedForWithdrawal(LeaderArmy army, java.util.Set<Integer> squads) {
        java.util.Set<String> names = new java.util.HashSet<>();
        for (var e : UNITS.entrySet())
            if (!e.getValue().standalone() && LeaderArmy.ofUnit(e.getValue()) == army && army.members.containsKey(e.getKey()) && squads.contains(army.squadOf(e.getKey()))) names.add(e.getKey());
        for (var e : PENDING.entrySet()) if (e.getValue().army() == army && e.getValue().squad()[0] >= 0 && squads.contains(e.getValue().squad()[0])) names.add(e.getKey());
        return names;
    }

    public static java.util.Set<String> selectedForStageReturn(MinecraftServer server, LeaderArmy army, java.util.Set<Integer> squads) {
        var selected = new java.util.TreeSet<String>();
        for (var member : army.members.entrySet()) {
            if (!squads.contains(member.getValue())) continue;
            BotUnit unit = UNITS.get(member.getKey());
            if (unit == null || LeaderArmy.ofUnit(unit) != army || unit.standalone() || unit.command.held() && !StealthDeployment.awaitingReveal(member.getKey()) && !DeploymentReservations.reserved(member.getKey())) continue;
            var player = server.getPlayerList().getPlayer(unit.id);
            if (player != null && player.isAlive() && !player.isRemoved()) selected.add(member.getKey());
        }
        return selected;
    }

    static CommandResult returnToStage(MinecraftServer server, ServerPlayer leader, LeaderArmy army, java.util.Set<Integer> squads) {
        var selected = selectedForStageReturn(server, army, squads);
        if (selected.isEmpty()) return CommandResult.no("所选编队没有已出兵且在线的 Bot");
        var skipped = new java.util.LinkedHashMap<String, Integer>();
        int returned = 0;
        // RETREAT1212
        var glide = ArmyStealth.cancelGlideOnOrder(squads.stream().map(n -> army.squads[n]).toList());
        WorldState.markDirty();
        glide.commit();
        PearlDeployment.detach(server, selected);
        for (String name : selected) {
            BotUnit unit = UNITS.get(name);
            var player = server.getPlayerList().getPlayer(unit.id);
            StealthDeployment.release(server, name);
            EquipmentEscrow.restore(player);
            SupplyJobs.dropTrips(player, unit.incarnation);
            if (player.containerMenu != player.inventoryMenu) player.closeContainer();
            ItemStack carried = player.containerMenu.getCarried();
            if (!carried.isEmpty()) { player.getInventory().placeItemBackInInventory(carried); player.containerMenu.setCarried(ItemStack.EMPTY); }
            BotInput.of(player).release(player);
            String reason;
            if (!Staging.returnToPlatform(player, leader == null ? player : leader)) reason = "待命位置不可达";
            else {
                TotemRecall.restore(player, unit);
                returned++;
                continue;
            }
            skipped.merge(reason, 1, Integer::sum);
        }
        String text = "已送回待命区 " + returned + " 名";
        for (var e : skipped.entrySet()) text += "；" + e.getKey() + " " + e.getValue() + " 名";
        if (returned == 0) return CommandResult.no(text);
        WorldState.markDirty();
        return CommandResult.ok(text);
    }

    public static CommandResult withdraw(MinecraftServer server, LeaderArmy army, java.util.Set<Integer> squads) {
        java.util.Set<String> names = selectedForWithdrawal(army, squads);
        for (String name : names) {
            ServerPlayer player = BotProfiles.online(server, name);
            if (player != null && !EquipmentEscrow.restore(player)) return CommandResult.no("装备槽位有冲突，请先清空后再遣散");
        }
        PearlDeployment.detach(server, names);
        int n = 0;
        for (String name : names) {
            Pending pending = PENDING.remove(name);
            if (pending != null) {
                ServerPlayer joining = BotProfiles.online(server, name);
                if (joining == null) CANCELLED_JOINS.put(name, server.getTickCount() + SPAWN_TIMEOUT);
                else Bots.despawn(joining);
            }
            BotUnit unit = UNITS.remove(name);
            if (unit != null) {
                BotInput.remove(unit.id);
                BrainSystem.remove(unit.id);
                BY_ID.remove(unit.id);
                ServerPlayer player = server.getPlayerList().getPlayer(unit.id);
                if (player != null) {SupplyJobs.retire(player);Bots.despawn(player);}
            }
            army.forget(name);
            if (unit != null || pending != null) n++;
        }
        WorldState.save();
        return CommandResult.ok("已遣散 " + n + " 名 Bot");
    }

    /** 这支军队这些编队里的待命兵（在场的、等上线的）。下面几个按编队号数等上线的兵的函数同理：编队号是各军共用的整数，都要按军队筛 */
    public static java.util.Set<String> stagedIn(LeaderArmy army, java.util.Set<Integer> squads) {
        java.util.Set<String> names = new java.util.LinkedHashSet<>();
        for (var e : UNITS.entrySet()) if (!e.getValue().standalone() && LeaderArmy.ofUnit(e.getValue()) == army && e.getValue().command.held()
                && army.members.containsKey(e.getKey()) && squads.contains(army.squadOf(e.getKey()))) names.add(e.getKey());
        for (var e : PENDING.entrySet()) if (e.getValue().army() == army && e.getValue().staged() && squads.contains(e.getValue().squad()[0])) names.add(e.getKey());
        return names;
    }

    public static List<String> pendingIdle(LeaderArmy army, UnitRank rank) {
        return PENDING.entrySet().stream().filter(e -> e.getValue().army() == army && e.getValue().staged() && e.getValue().spec().placement().troop() && e.getValue().rank() == rank
                && e.getValue().squad()[0] == Squad.pool(rank) && !DeploymentReservations.reserved(e.getKey())).map(Map.Entry::getKey).sorted().toList();
    }

    static int movePending(LeaderArmy army, int source, int target) {
        int moved = 0;
        for (var entry : PENDING.entrySet()) {
            Pending pending = entry.getValue();
            if (pending.army() != army || pending.squad()[0] != source) continue;
            int to = target < 0 ? Squad.homePool(entry.getKey(), pending.rank()) : target;
            pending.squad()[0] = to;
            if (army.members.containsKey(entry.getKey())) army.join(entry.getKey(), to);
            moved++;
        }
        return moved;
    }

    public static Map<String, GenerationCommit.Member> generationMembers() {
        Map<String, GenerationCommit.Member> members = new LinkedHashMap<>();
        UNITS.forEach((name, unit) -> {
            if (!unit.standalone()) members.put(name, new GenerationCommit.Member(unit.incarnation, LeaderArmy.ofUnit(unit).squadOf(name)));
        });
        PENDING.forEach((name, pending) -> {
            if (!pending.spec().placement().standalone()) members.put(name, new GenerationCommit.Member(pending.life(), pending.squad()[0]));
        });
        return members;
    }

    public static String life(String name) {
        String key = name.toLowerCase(Locale.ROOT);
        BotUnit unit = UNITS.get(key);
        Pending pending = PENDING.get(key);
        return unit != null ? unit.incarnation : pending != null ? pending.life() : null;
    }

    /** 这个名字正以待命身份等待上线（Staging.noChunkTickets：上线那一刻还没挂待命标签） */
    public static boolean stagedPending(String name) {
        if (PENDING.isEmpty()) return false;
        Pending pending = PENDING.get(name.toLowerCase(Locale.ROOT));
        return pending != null && pending.staged();
    }

    // QUIETJOIN1213
    static UUID joinRecipient(String name) {
        Pending p = PENDING.get(name.toLowerCase(Locale.ROOT));
        return p == null ? null : recipient(p);
    }

    private static UUID recipient(Pending p) {
        return p.owner() != null ? p.owner() : p.army() == null ? null : p.army().leader;
    }

    /** QUIETJOIN1213：报给 recipient 的、除 except 外还没上线的 Bot 数 */
    static int joinsLeft(MinecraftServer server, UUID recipient, String except) {
        int n = 0;
        for (var e : PENDING.entrySet())
            if (!e.getKey().equalsIgnoreCase(except) && recipient.equals(recipient(e.getValue())) && BotProfiles.online(server, e.getKey()) == null) n++;
        return n;
    }

    public static String pendingLife(String name) {
        Pending pending = PENDING.get(name.toLowerCase(Locale.ROOT));
        return pending == null ? null : pending.life();
    }

    static int pendingPool(String name) {
        Pending p = PENDING.get(name.toLowerCase(Locale.ROOT));
        return Squad.homePool(name, p == null ? null : p.rank());
    }

    /** 这支军队等待上线、会从门里出的待命兵；squads 不为 null 时只算这些编队的（地狱门出兵按编队，design/panel_rules.md 守则 5）。army = null 不按军队筛 */
    public static int gatePending(LeaderArmy army, java.util.Set<Integer> squads) {
        return (int) PENDING.entrySet().stream().filter(e -> e.getValue().staged() && (army == null || e.getValue().army() == army)
                && (!e.getValue().spec().placement().standalone()) && !DeploymentReservations.reserved(e.getKey())
                && (squads == null || squads.contains(e.getValue().squad()[0]))).count();
    }

    /** 这个名字（在场兵或等待上线的待命兵）在不在这支军队的这些编队里；squads 为 null = 不筛 */
    static boolean inSquads(LeaderArmy army, String name, java.util.Set<Integer> squads) {
        if (squads == null) return true;
        Boolean member = army.memberIn(name, squads);
        if (member != null) return member;
        Pending p = PENDING.get(name.toLowerCase(Locale.ROOT));
        return p != null && p.army() == army && squads.contains(p.squad()[0]);
    }

    static UnitRank pendingRank(LeaderArmy army, String name) {
        Pending p = PENDING.get(name.toLowerCase(Locale.ROOT));
        return p == null || p.army() != army || p.squad()[0] < 0 ? null : p.rank();
    }

    public static int stagedCount() {
        int n = stagedPending();
        for (BotUnit u : UNITS.values()) if (!u.standalone() && u.command.held()) n++;
        return n;
    }

    /** 已预定、还没上线的兵：编队号 → 按兵种的数，人物写进人物位（编成快照 Roster 用，squad_templates §5.1 的"已预定进这一队"） */
    static void pendingInto(LeaderArmy army, SquadTemplates.Roster r) {
        for (Pending p : PENDING.values()) {
            int sq = p.squad()[0];
            if (p.army() != army || sq < 0 || sq >= Squad.COUNT) continue;
            r.add(sq, p.rank(), p.life(), p.spec().placement());
            if (p.spec().placement().account() != null) r.pendingPerson.add(p.spec().placement().account());
        }
    }

    /** 改一名正在上线的人物的预定编队（补兵分配未编队里的人物，§5.3）；没有这名返回 false */
    static boolean retarget(String name, int squad) {
        Pending p = PENDING.get(name.toLowerCase(Locale.ROOT));
        if (p == null || p.squad()[0] < 0) return false;
        p.squad()[0] = squad;
        return true;
    }

    /** BotProfiles.profile admission only; skin, UUID prefixes and a person's name alone confer no managed status. */
    public static boolean managesProfile(com.mojang.authlib.GameProfile profile) {
        String name=ManagedProfile.familyName(profile).toLowerCase(Locale.ROOT);
        BotUnit unit=UNITS.get(name);
        return unit!=null&&unit.id.equals(profile.id()) || PENDING.containsKey(name) && PENDING.get(name).birth().actor().equals(profile.id());
    }

    public static Placement placement(String name) {
        String key=name.toLowerCase(Locale.ROOT);
        var unit=UNITS.get(key);
        var pending=PENDING.get(key);
        UnitSpec spec=unit!=null ? unit.spec : pending==null ? null : pending.spec();
        return spec == null ? null : spec.placement();
    }

    /** 这个名字现在（在场或排队上线）属于哪支军队；都不是为 null */
    public static LeaderArmy armyOf(String name) {
        String k = name.toLowerCase(Locale.ROOT);
        BotUnit u = UNITS.get(k);
        if (u != null) return LeaderArmy.ofUnit(u);
        Pending p = PENDING.get(k);
        return p == null ? null : p.army();
    }

    public static boolean present(String name) {
        String k = name.toLowerCase(Locale.ROOT);
        return UNITS.containsKey(k) || PENDING.containsKey(k);
    }

    static int assignedSquad(LeaderArmy army, String name) {
        String key = name.toLowerCase(Locale.ROOT);
        var pending = PENDING.get(key);
        return pending != null && pending.army() == army ? pending.squad()[0] : army.squadOf(key);
    }

    /** 遣散这支军队所有待机中的待命兵（含末地观察者假人与未上线的待命请求）；不碰已出场的在场兵 */
    public static int dismissStaged(MinecraftServer server, LeaderArmy army) {
        if (server == null || army == null) return 0;
        List<String> names = new ArrayList<>();
        for (var e : UNITS.entrySet()) {
            BotUnit u = e.getValue();
            if (u.standalone() || LeaderArmy.ofUnit(u) != army || !u.command.held()) continue;
            ServerPlayer p = server.getPlayerList().getPlayer(u.id);
            if (p != null && EquipmentEscrow.held(p)) continue;
            names.add(e.getKey());
        }
        for (var e : PENDING.entrySet()) {
            Pending pd = e.getValue();
            if (pd.staged() && pd.army() == army && !pd.spec().placement().standalone()) {
                names.add(e.getKey());
            }
        }
        int sent = 0;
        for (String name : names) {
            PENDING.remove(name);
            if (sendOff(server, name)) sent++;
        }
        return sent;
    }

    /** 已发出生成命令、还没上线的待命兵 */
    public static int stagedPending() {
        return stagedPending(null, null);
    }

    /** army = null 不按军队筛 */
    public static int stagedPending(LeaderArmy army, java.util.Set<Integer> squads) {
        int n = 0;
        for (Pending p : PENDING.values()) if (p.staged() && (army == null || p.army() == army) && (!p.spec().placement().standalone())
                && (squads == null || squads.contains(p.squad()[0]))) n++;
        return n;
    }

    /** 这支军队待命的兵数（在场的、等上线的） */
    public static int stagedCount(LeaderArmy army) {
        int n = stagedPending(army, null);
        for (BotUnit u : UNITS.values()) if (!u.standalone() && LeaderArmy.ofUnit(u) == army && u.command.held()) n++;
        return n;
    }

    public static boolean isUnit(String name) {
        return UNITS.containsKey(name.toLowerCase(Locale.ROOT));
    }

    /** 出兵时排在前面的兵种（阵营文件 ranks.&lt;key&gt;.vanguard；NULL = 指挥官） */
    static boolean isVanguard(String name) {
        BotUnit u = UNITS.get(name.toLowerCase(Locale.ROOT));
        return u != null && u.rank.vanguard;
    }

    /** 把 NULL 派到 pos（传送门内框），解除待命、恢复行动；返回是否成功 */
    public static boolean release(MinecraftServer server, String name, ServerLevel w, net.minecraft.world.phys.Vec3 pos, float yaw, UUID hunt) {
        BotUnit u = UNITS.get(name.toLowerCase(Locale.ROOT));
        ServerPlayer p = BotProfiles.online(server, name);
        if (u == null || p == null) return false;
        if (u.command.held() && NullArmy.unitRefusal(u) != null) return false;
        var concealment = EntryConcealment.begin(p, u);
        if (!Staging.release(p, w, pos, yaw)) { concealment.rollback(); return false; }
        EntryActions.leaveStaging(p, u);
        return true;
    }

    /** 喊话接收者表，每次喊话复用 */
    private static final List<CallOut.Listener> LISTENERS = new ArrayList<>();
    /** 首领呼救的冷却（每名首领一份，同 CallOut 的每攻击者冷却；首领不是 NULL 兵，没有自己的 CallOut） */
    private static final Map<UUID, CallOut> LEADER_CALLS = new HashMap<>();

    /**
     * 小队喊话（docs/SKILLS.md §6.10；first_principles_1104 C9 呼救）：from 被敌人 attacker 打中，喊给同队（队友）里收得到呼救的兵（HelpCall.recipient：
     * 没有目标、不待命 / 托管、不是停火的编队、能打它、同维度、玩家视距 80% 内）；传的是喊话这一刻攻击者的位置。返回投给了几名。
     * 一套大脑 S2 起指挥官也听、也喊，S3 起指挥官喊的也投给士兵 / 将军
     */
    static int shout(BotUnit from, ServerPlayer p, LivingEntity attacker, long tick) {
        CallOut.Params cp = from.calloutParams();
        return helpCall(from.callOut, p, from.callViewer(p), attacker, tick, cp.cooldown(), cp.delay(), (u, q) -> TeamCache.teammate(p, q));
    }

    /**
     * 首领挨打自动呼救（C9，作者 11-07）：leader 被敌人 attacker 打中（投射物记射手，LeaderSwing.hurt 已排除自己人），喊给跟这名首领的、收得到呼救的兵
     * （同 shout 的规则，任何小队命令）。同一名攻击者每 HelpCall.LEADER_COOLDOWN tick 最多一声；延迟按每名接收者自己的 callout.delay
     */
    static int leaderCall(ServerPlayer leader, LivingEntity attacker, long tick) {
        UUID id = leader.getUUID();
        CallOut box = LEADER_CALLS.computeIfAbsent(id, k -> new CallOut());
        return helpCall(box, leader, leader, attacker, tick, io.github.noncontextual.playerecho.brain.core.HelpCall.LEADER_COOLDOWN, null, (u, q) -> id.equals(u.masterId()));
    }

    /**
     * 呼救的投递（一条规则，两个喊的人）：冷却先查；半径 = viewer（玩家）视距的 80%（FollowCombatScope.radius，跟随视距圈同一个数）；
     * army 选出喊的人这一方的兵，再按 HelpCall.recipient 筛；每名接收者按自己的 callout.delay 与呼救随机流抽延迟
     */
    private static int helpCall(CallOut caller, ServerPlayer from, ServerPlayer viewer, LivingEntity attacker, long tick, int cooldown,
                                io.github.noncontextual.playerecho.brain.core.Dist delay, java.util.function.BiPredicate<BotUnit, ServerPlayer> army) {
        io.github.noncontextual.playerecho.brain.core.MtGuard.check("NullArmy.helpCall");
        if (!caller.mayShout(attacker.getId(), tick, cooldown)) return 0;
        long start = io.github.noncontextual.playerecho.brain.core.Prof.t0();
        net.minecraft.server.level.ServerLevel w = from.level();
        int chunks = io.github.noncontextual.playerecho.brain.perception.Visibility.viewChunks(viewer, w);
        MinecraftServer server = w.getServer();
        LISTENERS.clear();
        for (BotUnit u : UNITS.values()) {
            ServerPlayer q = server.getPlayerList().getPlayer(u.id);
            if (q == null || q == from || !q.isAlive() || !army.test(u, q)) continue;
            double dx = q.getX() - from.getX(), dz = q.getZ() - from.getZ();
            // 停火的编队不应呼救（作者 11-07）
            if (!io.github.noncontextual.playerecho.brain.core.HelpCall.recipient(u.acceptsCall(attacker.getId()), u.command.held() || EquipmentEscrow.held(q),
                    u.ceasefire(), BotUnit.enemyOf(q, attacker), WorldScope.same(q, from), Math.sqrt(dx * dx + dz * dz), u.scopeRadius(chunks))) continue;
            LISTENERS.add(new CallOut.Listener(vec(q.position()), u.callOut, u.callRng(), u.calloutParams().delay()));
        }
        // 半径已按每名接收者筛过，投递不再按半径挡
        var params = new CallOut.Params(Double.POSITIVE_INFINITY, delay, cooldown);
        var at = vec(from.position());
        var attackerAt = vec(attacker.position());
        var draft = caller.draft(tick, at, attacker.getId(), attackerAt, LISTENERS, params);
        io.github.noncontextual.playerecho.brain.core.Prof.lap("sys:helpCallPrepare", start);
        start = io.github.noncontextual.playerecho.brain.core.Prof.t0();
        int sent = draft == null ? 0 : draft.commit();
        if (sent < 0) sent = caller.shout(tick, at, attacker.getId(), attackerAt, LISTENERS, params);
        io.github.noncontextual.playerecho.brain.core.Prof.lap("sys:helpCallCommit", start);
        return sent;
    }

    /**
     * 首领 leader 出手打了 other（attacker = false）或被 other 打了（attacker = true）：跟这名首领的每个兵（同维度、离 other 在 assistRange
     * + 滞回内）在这一刻做一次视线检查，看得见首领或 other 才记下（§6.10 首领目标先验只用兵亲眼见到的交手）。每次事件每兵至多 2 条射线
     */
    static void leaderEvent(ServerPlayer leader, LivingEntity other, boolean attacker) {
        MinecraftServer server = leader.level().getServer();
        int now = server.getTickCount();
        // 对方打了领袖：反击记录（§3）；领袖打了对方：只记「首领正在打的」100 tick，不进反击记录（stance_v3 §2「首领先打不算」）
        if (!(other instanceof Player pl && (!Relations.targetablePlayer(pl)))) for (LeaderArmy a : LeaderArmy.all())
            if (leader.getUUID().equals(a.leader)) (attacker ? a.counter : a.leaderTargets).hit(other.getUUID(), now);
        // 护主（first_principles_1104 C1 / 群聊 #17 #18）：首领挨打同样逐兵做视线检查、亲眼看见才记下攻击者；是否转火由兵的目标选择决定
        // （保留中的目标优先，空着的兵才来护主——不让全军扎堆同一个人，TODO 4z5a）
        for (BotUnit u : UNITS.values()) {
            if (u.command.held() || !leader.getUUID().equals(u.masterId()) || u.sawRecently(attacker, other.getId(), now)) continue;
            ServerPlayer q = server.getPlayerList().getPlayer(u.id);
            if (q == null || !WorldScope.same(q, leader) || q == other || q.distanceTo(other) > u.assistDrop()) continue;
            // 首领打人：看见首领在挥刀就知道他打谁；首领挨打：只看见首领受伤不知道是谁打的，必须亲眼看见攻击者（I3；C1 合入时漏了这一分支，
            // SimpleLeaderTarget「incoming leader damage must not fan out a remote attacker」接手时绿、C1 后红，11-05）
            if (attacker ? io.github.noncontextual.playerecho.brain.perception.LosCache.sees(q, other) : io.github.noncontextual.playerecho.brain.perception.LosCache.sees(q, leader) || io.github.noncontextual.playerecho.brain.perception.LosCache.sees(q, other)) u.sawLeaderFight(attacker, other.getId(), other.position(), now);
        }
        // C9 首领挨打自动呼救：看没看见都喊（语音呼救），收到的兵跑过来、亲眼看见攻击者才采纳（CALLOUT）；上面看见的照旧走 LEADER
        if (attacker) leaderCall(leader, other, now);
    }

    private static Vec3 vec(net.minecraft.world.phys.Vec3 v) {
        return new Vec3(v.x, v.y, v.z);
    }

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
        return UNITS.size() + PENDING.size() - personCount();
    }

    public static int personCount(LeaderArmy army) {
        int n = 0;
        for (BotUnit u : UNITS.values()) if (u.spec.placement().personalSlot() && (army == null || LeaderArmy.ofUnit(u) == army)) n++;
        for (Pending p : PENDING.values()) if (p.spec().placement().personalSlot() && (army == null || p.army() == army)) n++;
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
