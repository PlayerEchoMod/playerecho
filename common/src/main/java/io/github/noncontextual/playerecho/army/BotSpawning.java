package io.github.noncontextual.playerecho.army;

import net.minecraft.core.UUIDUtil;
import io.github.noncontextual.playerecho.brain.data.Difficulty;
import io.github.noncontextual.playerecho.unit.Position;
import io.github.noncontextual.playerecho.unit.Placement;
import io.github.noncontextual.playerecho.unit.SoldierEquipment;
import io.github.noncontextual.playerecho.deploy.EntryActions;
import io.github.noncontextual.playerecho.deploy.EntryConcealment;
import io.github.noncontextual.playerecho.deploy.Staging;
import io.github.noncontextual.playerecho.deploy.StrikeJob;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.unit.UnitCap;
import io.github.noncontextual.playerecho.unit.UnitSpec;
import io.github.noncontextual.playerecho.unit.Origin;
import io.github.noncontextual.playerecho.world.SkinCards;
import io.github.noncontextual.playerecho.kits.EquipmentEscrow;
import io.github.noncontextual.playerecho.kits.KitFamilies;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.input.InputSession;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.platform.Hooks;
import io.github.noncontextual.playerecho.brain.BrainSystem;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.bot.Bots;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.UserNameToIdResolver;
import net.minecraft.world.entity.player.Player;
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

/** 生成 Bot：排队、查重名、占名额、找位置、入服 */
public final class BotSpawning {
    private BotSpawning() {}

    public static final int MAX_UNITS = UnitCap.MAX;
    static final int SPAWN_TIMEOUT = 600;
    /** 一支军队的兵种池上限，后面的槽留给人物和外援（Squad.MAX_POOLS） */
    public static final int MAX_POOLS = Squad.MAX_POOLS;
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
        String bot() { return birth.born().spec().bot(); }
        boolean matches(ServerPlayer body) { return admit(Bots.ours(body), body.getUUID(), birth.actor()); }
        boolean tag(ServerPlayer body) {
            if (!matches(body)) return false;
            body.addTag(spec().placement().standalone() ? NullArmy.FIGHTER_TAG : NullArmy.TAG);
            return true;
        }
        UnitSpec spec() { return birth.born().spec(); }
        Origin origin() { return birth.born().origin(); }
        SkinCards.Look skin() { return birth.born().look(); }
    }

    record Reservation(LeaderArmy army, Birth birth) {}

    static final Map<String, Reservation> QUEUED_BIRTHS = new LinkedHashMap<>();
    static UnitSpec resolve(MinecraftServer server, Players.Entries entries, Players.Player player, Difficulty.Preset difficulty) {
        return Players.resolve(player, entries, n -> nameTaken(server, n), skin -> Players.inUse(server, skin),
                difficulty == null ? Difficulty.current() : difficulty);
    }

    public static Birth soloBirth(MinecraftServer server, UUID owner, Players.Player player) {
        var spec = resolve(server, Players.entries(owner), player, null);
        if (spec == null || personalRoom(LeaderArmy.nul()) == 0) return null;
        var b = Players.born(LeaderArmy.nul(), spec.at(spec.placement().solo().owned(owner)), null);
        return freeze(server, NullIds.fresh(b.name()), b);
    }

    public static Birth freeze(MinecraftServer server, UUID actor, Players.Born born) {
        var seat = born.spec().placement();
        if (seat.address() == null) {
            var address = new Placement.Address(null, null, 0, seat.account() == null ? "single" : seat.account(), 0);
            var spec = born.spec().at(seat.at(address));
            born = new Players.Born(born.name(), spec, born.origin(), born.look());
        }
        var gear = SoldierEquipment.freeze(server, born.spec());
        if (gear == null) return null;
        long epoch = BotUnit.testSeed == null ? server.getTickCount() : BotUnit.testSeed;
        return freeze(server.services().nameToIdCache(), actor, born, epoch, gear);
    }

    static Birth freeze(UserNameToIdResolver cache, UUID fallback, Players.Born born, long epoch, SoldierEquipment.Loadout gear) {
        // 同名新生命沿用本模组缓存的身体。抽取、排队和上线核验必须使用同一个 UUID。
        UUID actor = BotProfiles.cachedId(cache, born.name(), fallback);
        born = Players.poolSkin(born, actor);
        return new Birth(actor, born, epoch, Players.resolveHabits(born.spec(), actor, epoch, null), gear);
    }

    public static boolean reserve(MinecraftServer server, LeaderArmy army, Birth birth) {
        return !nameTaken(server, birth.name()) && QUEUED_BIRTHS.putIfAbsent(birth.name().toLowerCase(Locale.ROOT), new Reservation(army, birth)) == null;
    }

    public static void release(Birth birth) {
        QUEUED_BIRTHS.computeIfPresent(birth.name().toLowerCase(Locale.ROOT), (key, r) -> r.birth() == birth ? null : r);
    }

    record Doomed(String name, int[] ticks) {}

    static final Map<String, Pending> PENDING = new HashMap<>();
    static final List<Doomed> DOOMED = new ArrayList<>();
    static final Map<String, Integer> CANCELLED_JOINS = new HashMap<>();
    /** 被触发的信物：触发者的名字、军队 id；等下一次 trackTotem 让那支军队坠虚空 */
    record Popped(String holder, String army) {}

    static final List<Popped> POPPED = new ArrayList<>();
    public static void register() {
        // 刚连上就挂兵标记（早于它的第一个世界 tick）：地图数据包按 tag 区分真人与兵时，不会在待命队列补标记前把兵当新玩家处理
        //（babel 11-05：图书馆数据包把未带标记的待命兵传进地图）；正式入军照旧在 PENDING 处理里
        Hooks.JOIN.register(p -> {
            Pending pd = PENDING.get(p.getName().getString().toLowerCase(Locale.ROOT));
            if (pd != null) pd.tag(p);
        });
        Hooks.TICK_END.register(NullArmy::tick);
    }

    /**
     * 分批上线（docs/design/staggered_spawn.md，作者 11-14）：登记（上限、名字、编队、PENDING）照旧当场做完，假玩家加入服务器这一步排队，
     * 每 tick 放行 JOINS_PER_TICK 名——72 名兵在同一 tick 加入是一次约 2 秒的卡顿（单 tick 最长 642 ms）。0 = 不排队（GameTest 默认）
     */
    // 默认 1：实图 72 兵（视距 16）量到一名兵加入约占世界侧 25–30 ms（新玩家周围的区块追踪），每 tick 4 名时每 tick 仍有 120–150 ms，和不排队没有差别
    public static int JOINS_PER_TICK = Integer.getInteger("playerecho.joinsPerTick", 1);
    static final boolean SPAWN_PROF = io.github.noncontextual.playerecho.brain.core.DebugCat.PROF.on;
    static int profRegistered, profEnlisted;
    static long profRegisterNanos, profEnlistNanos;
    record Join(String name, UUID id, net.minecraft.world.phys.Vec3 pos, float yaw, net.minecraft.resources.Identifier dim) {}

    static final java.util.ArrayDeque<Join> JOINS = new java.util.ArrayDeque<>();
    static final Set<String> QUEUED = new HashSet<>();
    static void join(MinecraftServer server, String name, UUID id, net.minecraft.world.phys.Vec3 pos, float yaw, net.minecraft.resources.Identifier dim) {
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

    /** 最近一次 spawn 排上的兵名（小写；DevTools 按它挂上线时的附加项） */
    public static String lastSpawned;
    public static boolean spawn(CommandSourceStack feedback, ServerLevel w, net.minecraft.world.phys.Vec3 pos, float yaw, String bot, UUID owner, UUID hunt) {
        return spawn(feedback, w, pos, yaw, bot, owner, hunt, false);
    }

    /** staged：生成后在原地静止无敌待命，等 release 派出（末地待命平台用）；落队按 §5.1 填充顺序在这一刻预定 */
    public static boolean spawn(CommandSourceStack feedback, ServerLevel w, net.minecraft.world.phys.Vec3 pos, float yaw, String bot, UUID owner, UUID hunt, boolean staged) {
        return spawn(feedback, w, pos, yaw, bot, owner, hunt, staged, -1);
    }

    /** squad ≥ 0：直接预定进这一队（从模板建队、补充兵力）；−1 = 按填充顺序算。没给军队的入口（命令、测试）按召唤者算一次（LeaderArmy.forOwner） */
    public static boolean spawn(CommandSourceStack feedback, ServerLevel w, net.minecraft.world.phys.Vec3 pos, float yaw, String bot, UUID owner, UUID hunt, boolean staged, int squad) {
        return spawn(feedback, w, pos, yaw, bot, owner, hunt, staged, squad, LeaderArmy.forOwner(owner));
    }

    /** army = 这名兵进哪支军队（design/army_model.md S2.8：首领带着几件信物时，由发起生成的那一处给出，不从召唤者猜）；bot = 兵种 Bot 引用 */
    public static boolean spawn(CommandSourceStack feedback, ServerLevel w, net.minecraft.world.phys.Vec3 pos, float yaw, String bot, UUID owner, UUID hunt, boolean staged, int squad, LeaderArmy army) {
        MinecraftServer server = w.getServer();
        long tReg = System.nanoTime();
        try {
            return register(feedback, w, pos, yaw, bot, owner, hunt, staged, squad, server, army);
        } finally {
            profRegistered++;
            profRegisterNanos += System.nanoTime() - tReg;
        }
    }

    static boolean register(CommandSourceStack feedback, ServerLevel w, net.minecraft.world.phys.Vec3 pos, float yaw, String bot, UUID owner, UUID hunt, boolean staged, int squad, MinecraftServer server,
                                    LeaderArmy army) {
        if (regularRoom() == 0) {
            feedback.sendFailure(Component.literal("[PlayerEcho] 已达上限 " + UnitCap.get() + " 名"));
            return false;
        }
        var row = Position.bot(bot, 1);
        if (squad > 0 && squad <= Squad.NUMBERED && army.squads[squad].template != null) {
            var target = army.squads[squad];
            owner = target.template.owner();
            row = SquadTemplates.effective(target).stream().filter(p -> Squad.family(bot).equals(Squad.family(p.bot()))).findFirst().orElse(null);
            if (row == null) return false;
        } else {
            row = Positions.effectiveRow(owner, row);
            if (row.count() == 0) return false;
        }
        Players.Born b = resolvePosition(server, army, owner, row);
        if (b == null) {
            feedback.sendFailure(Component.literal("[PlayerEcho] " + (Positions.letters(owner, row) ? CommanderLetters.FULL : "已在场或待上线")));
            return false;
        }
        UUID id = actor(army, b);
        if (squad < 0) squad = SquadOps.joinSquad(army, b.spec().placement());
        else if (squad == Squad.SPECIAL) squad = Squad.troopPool(army.faction, b.spec().bot());
        return enlist(w, pos, yaw, id, b, new Enlist(army, squad, owner, staged, hunt));
    }

    public static boolean spawnNamed(CommandSourceStack feedback, ServerLevel world, net.minecraft.world.phys.Vec3 pos, float yaw,
                                     Position row, UUID owner, boolean staged, int squad, LeaderArmy army) {
        var born = resolvePosition(world.getServer(), army, owner, row);
        return born != null && spawnPerson(feedback, world, pos, yaw, born.spec(), owner, staged, squad,
                actor(army, born), army, born.origin());
    }

    /** 人物现在不能生成的原因（这支军队的时期没有他、全服唯一、刚取消的上线、人物上限），能生成为 null；spawnPerson 与补齐回执共用这一份判断 */
    public static String personRefusal(MinecraftServer server, UnitSpec spec, LeaderArmy army) {
        var failure = checkPerson(server, spec, army);
        return failure == null ? null : failure.message();
    }

    static StageResult checkPerson(MinecraftServer server, UnitSpec spec, LeaderArmy army) {
        String name = spec.name();
        var seat = spec.placement();
        if (seat.auxiliary() && Squad.accountPool(seat) < 0) return StageResult.refused("没有对应的外援编队");
        if (server.getPlayerList().getPlayerByName(KitFamilies.playerName(name)) != null || NullArmy.present(name)) return StageResult.refused("已在场或待上线");
        if (CANCELLED_JOINS.containsKey(name.toLowerCase(Locale.ROOT))) return StageResult.refused("上一名刚取消上线，稍后再试");
        return seat.personalSlot() ? StageResult.personal(seat.account(), personalRoom(army))
                : regularFailure();
    }

    /** 未指定出生来源时，登记为所属军队。打法和熟练度已由 Bot 指定。 */
    public static boolean spawnPerson(CommandSourceStack feedback, ServerLevel w, net.minecraft.world.phys.Vec3 pos, float yaw, UnitSpec spec, UUID owner, boolean staged, int squad, UUID id, LeaderArmy army, Origin born) {
        MinecraftServer server = w.getServer();
        if (spec.placement().auxiliary() && squad <= 0) squad = Squad.accountPool(spec.placement());
        else if (squad < 0) squad = SquadOps.joinSquad(army, spec.placement().owned(owner));
        else if (squad == Squad.SPECIAL) squad = Squad.personPool(spec.placement().account());
        String no = personRefusal(server, spec, army);
        if (no != null) {
            feedback.sendFailure(Component.literal("[PlayerEcho] " + spec.name() + "：" + no));
            return false;
        }
        Players.Born b = Players.born(army, spec, born);
        return enlist(w, pos, yaw, id, b, new Enlist(army, squad, owner, staged, null));
    }

    public static String spawnAt(ServerPlayer viewer, ServerLevel world, net.minecraft.world.phys.Vec3 pos, Position row,
                                 Players.Player player, Difficulty.Preset difficulty) {
        var owner = viewer.getUUID();
        var server = world.getServer();
        var army = LeaderArmy.nul();
        boolean solo = row.aux() != null || row.leads();
        if (solo) {
            if (personalRoom(army) == 0) return null;
        } else if (regularRoom() == 0) return null;
        var spec = resolve(server, Players.entries(owner), player, difficulty);
        if (spec == null) return null;
        var seat = Positions.placement(owner, row, player.bot(), new Placement.Address(null, null, 0, row.id(), 0), solo);
        var b = Players.born(army, spec.at(seat), null);
        UUID id = solo ? UUIDUtil.createOfflinePlayerUUID(b.name()) : NullIds.fresh(b.name());
        return enlist(world, pos, 0f, id, b,
                new Enlist(army, solo ? -1 : SquadOps.joinSquad(army, b.spec().placement()), owner, false, null)) ? b.name() : null;
    }

    static Players.Born resolvePosition(MinecraftServer server, LeaderArmy army, UUID owner, Position row) {
        return resolvePosition(server, army, owner, row, new Placement.Address(null, null, 0, row.id(), 0), false, false, false);
    }

    /** reserve = 生在这一行的预备部分；vanguard = 生在编制的第一行（出兵在前） */
    public static Players.Born resolvePosition(MinecraftServer server, LeaderArmy army, UUID owner, Position row,
                                                Placement.Address address, boolean solo, boolean reserve, boolean vanguard) {
        String ref = row.bot();
        var entries = Players.entries(owner);
        var spec = resolve(server, entries, entries.player(ref), null);
        if (spec == null) return null;
        spec = spec.at(Positions.placement(owner, row, ref, address, solo, reserve, vanguard));
        return Players.born(army, spec, army.birth());
    }

    public static StageResult stagePosition(ServerLevel world, net.minecraft.world.phys.Vec3 pos, LeaderArmy army, UUID owner,
                                             Position row, int squad, Placement.Address address, boolean reserve, boolean vanguard) {
        if (row.aux() == null) {
            var full = regularFailure();
            if (full != null) return full;
        }
        var b = resolvePosition(world.getServer(), army, owner, row, address, false, reserve, vanguard);
        if (b == null) {
            if (Positions.letters(owner, row))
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

    static StageResult regularFailure() {
        return StageResult.regular(regularOccupied(), UnitCap.get());
    }

    static int regularOccupied() { return NullArmy.count() + reservedCount(); }

    public static int regularRoom() {
        return Math.max(0, UnitCap.get() - regularOccupied());
    }

    public static int personalRoom(LeaderArmy army) {
        int queued = (int) QUEUED_BIRTHS.values().stream().filter(r -> r.army() == army && r.birth().placement().personalSlot()).count();
        return Math.max(0, NullArmy.MAX_FIGHTERS - NullArmy.personCount(army) - queued);
    }

    public static UUID actor(LeaderArmy army, Players.Born b) {
        return !b.spec().placement().troop() ? UUIDUtil.createOfflinePlayerUUID(b.name()) : b.poolNamed() ? NullIds.freshWraith(b.name())
                : LeaderArmy.ROOT_KEYED.equals(army.faction) ? NullIds.fresh(b.name()) : NullIds.freshArmy(b.name());
    }

    public static String stageBirth(ServerLevel world, net.minecraft.world.phys.Vec3 pos, LeaderArmy army, UUID owner, Birth birth, int squad) {
        var seat = birth.placement();
        if (squad < 0) squad = seat.account() != null ? Squad.accountPool(seat) : Squad.troopPool(army.faction, seat.bot());
        return enlist(world, pos, 0f, birth, new Enlist(army, squad, owner, true, null)) ? birth.name() : null;
    }

    /** 独立 Bot 进入所属军队的第 1 队（与谁都不是自己人，不把召唤者绑定为 owner）。 */
    public static boolean spawnSolo(CommandSourceStack feedback, ServerLevel w, net.minecraft.world.phys.Vec3 pos, float yaw, Players.Player player, LeaderArmy army) {
        UnitSpec spec = resolve(w.getServer(), EntryStore.entries(feedback), player, null);
        if (spec == null) return false;
        Players.Born b = Players.born(army, spec.at(spec.placement().owned(null)), null);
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
    static boolean enlist(ServerLevel w, net.minecraft.world.phys.Vec3 pos, float yaw, UUID id, Players.Born b, Enlist e) {
        var spec = b.spec().at(b.spec().placement().owned(e.owner()));
        var born = new Players.Born(b.name(), spec, b.origin(), b.look());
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
        return QUEUED_BIRTHS.containsKey(key) || BotProfiles.online(server, name) != null || NullArmy.UNITS.containsKey(key) || PENDING.containsKey(key) || CANCELLED_JOINS.containsKey(key);
    }

    /** 26 个指挥官字母都被占：spawn(COMMANDER) 返回 false 后调用方用它区分「字母满」与其他原因 */
    public static boolean commandersFull(MinecraftServer server) {
        return freeCommanderLetters(server) == 0;
    }

    public static int freeCommanderLetters(MinecraftServer server) {
        return CommanderLetters.free(n -> nameTaken(server, n) || SquadPersons.fixedName(n)).size();
    }

    static void enlistOnline(MinecraftServer server, ServerPlayer fake, Map.Entry<String, Pending> e,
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
        } else NullArmy.joinTeam(server, fake.getScoreboardName(), joins, pd.owner());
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
        NullArmy.SpawnPreparation preparation = NullArmy.prepareSpawn.apply(e.getKey());
        BotUnit[] made = {null};
        preparation.construct().accept(() -> made[0] = new BotUnit(fake.getUUID(), pd.owner(), pd.hunt(),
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
        NullArmy.spawnObserver.registered(fake.getUUID(), e.getKey(), unit.profile(), unit.habits.drawn(), unit.habits.labels(),
                unit.habits.profile(), unit.triggers);
        if (pd.staged()) Staging.hold(fake);
        unit.command.hold(pd.staged());
        // 进生成时预定的编队（squad_templates §5.1）；编队状态不因军队从空到有兵而重置，新兵直接读所在编队的当前状态
        if (pd.squad()[0] >= 0) LeaderArmy.ofUnit(unit).join(e.getKey(), pd.squad()[0] == Squad.SPECIAL
                ? Squad.homePool(e.getKey(), unit.faction(), unit.spec.bot()) : pd.squad()[0]);
        NullArmy.UNITS.put(e.getKey(), unit);
        NullArmy.BY_ID.put(unit.id, unit);
        long tBrain = System.nanoTime();
        BrainSystem.add(unit.id, unit.brain(new NullArmy.UnitLife(server, e.getKey(), unit)), unit.phase);
        unit.shadow.prime(fake);
        it.remove();
        long tEnd = System.nanoTime();
        profEnlistNanos += tEnd - tEnlist;
        if (SPAWN_PROF && tEnd - tEnlist > 30_000_000L) ModLog.LOG.info(String.format(Locale.ROOT,
                "[spawn-prof] slow enlist %s: construct %.1f ms | kit %.1f ms | log + stats + squad %.1f ms | brain + prime %.1f ms",
                e.getKey(), (tMade - tEnlist) / 1e6, (tKit - tMade) / 1e6, (tBrain - tKit) / 1e6, (tEnd - tBrain) / 1e6));
    }

    /** 把 NULL 派到 pos（传送门内框），解除待命、恢复行动；返回是否成功 */
    public static boolean release(MinecraftServer server, String name, ServerLevel w, net.minecraft.world.phys.Vec3 pos, float yaw, UUID hunt) {
        BotUnit u = NullArmy.UNITS.get(name.toLowerCase(Locale.ROOT));
        ServerPlayer p = BotProfiles.online(server, name);
        if (u == null || p == null) return false;
        if (u.command.held() && NullArmy.unitRefusal(u) != null) return false;
        var concealment = EntryConcealment.begin(p, u);
        if (!Staging.release(p, w, pos, yaw)) { concealment.rollback(); return false; }
        EntryActions.leaveStaging(p, u);
        return true;
    }
}
