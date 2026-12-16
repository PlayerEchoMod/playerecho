package io.github.noncontextual.playerecho.army;

import io.github.noncontextual.playerecho.world.TargetMode;
import io.github.noncontextual.playerecho.deploy.GateArmy;
import io.github.noncontextual.playerecho.deploy.GateRules;
import io.github.noncontextual.playerecho.deploy.GateWave;
import io.github.noncontextual.playerecho.deploy.GlideCall;
import io.github.noncontextual.playerecho.deploy.PearlDeployment;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.unit.PortalFollow;
import io.github.noncontextual.playerecho.unit.UnitMembership;
import io.github.noncontextual.playerecho.unit.UnitOrders;
import io.github.noncontextual.playerecho.move.NavGeometry;
import io.github.noncontextual.playerecho.kits.FactionDefs;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.unit.UnitOrders.Pt;
import io.github.noncontextual.playerecho.unit.UnitOrders.Pts;
import io.github.noncontextual.playerecho.unit.UnitOrders.GateStep;
import io.github.noncontextual.playerecho.unit.UnitOrders.ForcedOrder;
import io.github.noncontextual.playerecho.world.TeamCache;
import io.github.noncontextual.playerecho.world.EntityLookup;
import io.github.noncontextual.playerecho.world.BlockPreference;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.world.SettingKey;
import io.github.noncontextual.playerecho.world.WorldState;
import io.github.noncontextual.playerecho.bot.Bots;
import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import io.github.noncontextual.playerecho.brain.core.CommandLayer;
import io.github.noncontextual.playerecho.brain.core.CounterTable;
import io.github.noncontextual.playerecho.brain.core.Ceremony;
import io.github.noncontextual.playerecho.brain.core.LeashZoneBand;
import io.github.noncontextual.playerecho.brain.core.OrderView;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * 一支军队的编队与命令状态（leader_commands §2、§4、§8）：28 个编队（第 1–27 队与未编队 0），兵 → 编队号，每兵采点（每维度的驻扎点、
 * 无点自由活动中心、跨维度就地点、目的地阵位），反击记录（不落盘），领袖宽限与卸任。兵这一侧只读 view() 合成的 OrderView。
 * 落盘在 playerecho.json 的 leaderOrders.&lt;阵营&gt;
 */
public final class LeaderArmy implements UnitMembership, GateWave.WaveRoster {
    public static final int GRACE = 600;
    public static final String KEY = "leaderOrders";
    /** attack.lostAfter、travel.timeout、patrol.stuckAfter、交战暂停结束要安静的 tick 数 */
    public static final int LOST_AFTER = 400, TRAVEL_TIMEOUT = 600, STUCK_AFTER = 600, PAUSE_QUIET = 40;
    /** patrol.reachRadius；驻扎到点、自由活动到点的判定半径 */
    public static final double PATROL_REACH = CommandLayer.PATROL_REACH, HOLD_ARRIVE = 3, FREE_ARRIVE = 6;
    public static final int GLOW = 60;

    public final String faction;

    public static LeaderArmy ofUnit(BotUnit unit) {
        return (LeaderArmy) unit.membership();
    }

    public static LeaderArmy forGate(GateArmy army) {
        return (LeaderArmy) army;
    }

    @Override public UUID leader() { return leader; }

    @Override public GateRules gateRules() { return GateRules.forFaction(faction); }

    @Override public String tntRefusal() { return FactionDefs.Feature.TNT_MINECART.refusal(era()); }

    @Override public int stagedPending(java.util.Set<Integer> squads) {
        return NullArmy.stagedPending(this, squads);
    }

    @Override public int temporarySquadLimit() { return Squad.BOSS_SQUAD; }

    @Override public boolean freeSquad(int squad) {
        return !hasMembers(squad) && squads[squad].template == null;
    }

    @Override public void resetTemporarySquad(int squad) { dissolve(squads[squad]); }

    @Override public void calmTemporarySquad(int squad) {
        Squad entry = squads[squad];
        entry.set(new UnitOrders.State("passive", entry.state.order(), null));
    }

    private boolean standby(String name, BotUnit unit) {
        return !unit.standalone() && ofUnit(unit) == this && unit.command.held() && unit.spec.placement().troop() && Squad.isPool(squadOf(name));
    }

    @Override public int pullNamed(int squad, List<String> names, java.util.function.IntPredicate reserved) {
        int count = 0;
        for (String name : names) {
            var bot = NullArmy.units().get(name);
            if (bot == null || ofUnit(bot) != this || !bot.command.held()
                    || squadOf(name) == Squad.BOSS_SQUAD || reserved.test(squadOf(name))) continue;
            move(name, squad);
            count++;
        }
        return count;
    }

    @Override public int standby() {
        int count = 0;
        for (var entry : NullArmy.units().entrySet()) if (standby(entry.getKey(), entry.getValue())) count++;
        return count;
    }

    @Override public String life(String name) {
        var unit = NullArmy.units().get(name);
        return unit != null && ofUnit(unit) == this ? unit.incarnation : null;
    }

    public List<String> standbyNames(List<io.github.noncontextual.playerecho.unit.Position> rows,
                                     Map<String, Integer> wanted, UUID owner) {
        var requests = new LinkedHashMap<String, Integer>();
        for (var row : rows) if (row.value().reserve() && wanted.containsKey(row.id()))
            requests.put(row.id(), wanted.get(row.id()));
        return claimHeld(requests, NullArmy.units().keySet(), (id, name) -> {
            var unit = NullArmy.units().get(name);
            if (!standby(name, unit)) return false;
            var row = rows.stream().filter(p -> id.equals(p.id())).findFirst().orElseThrow();
            var seat = unit.spec.placement();
            return (seat.address() == null || seat.address().row().equals(id))
                    && seat.matches(row, Positions.ref(row, era()), owner);
        });
    }

    public static List<String> claimHeld(Map<String, Integer> wanted, Iterable<String> candidates,
                                          java.util.function.BiPredicate<String, String> matches) {
        var out = new ArrayList<String>();
        var used = new java.util.HashSet<String>();
        for (var request : wanted.entrySet()) {
            int left = request.getValue();
            for (String name : candidates) {
                if (left <= 0) break;
                var unit = NullArmy.units().get(name);
                if (unit == null || !unit.command.held() || GateWave.selected(name)
                        || io.github.noncontextual.playerecho.deploy.DeploymentReservations.reserved(name)
                        || !matches.test(request.getKey(), name) || !used.add(unit.incarnation)) continue;
                out.add(name);
                left--;
            }
        }
        return out;
    }

    @Override public int stillHeld(int squad) {
        int n = 0;
        for (var entry : members.entrySet()) {
            if (entry.getValue() != squad) continue;
            BotUnit unit = NullArmy.units().get(entry.getKey().toLowerCase(Locale.ROOT));
            if (unit != null && unit.command.held()) n++;
        }
        return n;
    }

    @Override public void releaseTemporarySquad(int squad) {
        for (var entry : List.copyOf(members.entrySet())) {
            if (entry.getValue() != squad) continue;
            String name = entry.getKey();
            BotUnit unit = NullArmy.units().get(name.toLowerCase(Locale.ROOT));
            move(name, unit == null ? NullArmy.pendingPool(name) : Squad.homePool(name, unit.rank));
        }
    }

    @Override public String faction() {
        return faction;
    }

    @Override public boolean hasCounter(UUID target, long now) {
        return counter.has(target, now);
    }
    public final Squad[] squads = new Squad[Squad.COUNT];
    /** 兵名（小写）→ 编队号 */
    public final Map<String, Integer> members = new LinkedHashMap<>();
    public final Map<String, Pts> points = new LinkedHashMap<>();
    public final CounterTable counter = new CounterTable();
    /**
     * 盟友：不是兵也不是首领、但在这支军队成员表里的玩家（design/army_relations.md §2.4；现在的来源 = 领过首领 Kit 的人，交出图腾的前任移出）。落盘。
     * 与首领同一个地图队伍的人不用登记，Relations 里按记分板同队算
     */
    public final java.util.Set<UUID> allies = new java.util.LinkedHashSet<>();

    /**
     * 这支军队的自己人（design/army_model.md §5.1，作者 11-15「同一个人带的几支军队互为自己人」）：现任首领、归属人（没人带着信物时 =
     * 上一个带着的人，信物只是暂时离身不变成外人）、盟友、本军的兵、与本军同一个归属人的军队的兵。不靠记分板——没有队伍、被移到别的普通队伍都还是。
     * 唯一的例外：被放进本军敌人表里列着的地图队伍（Hostility.listedTeam）的兵不算。这是明确的敌对声明，对打评测（镜像对局、
     * ac_engage_tiers_close）就是把同一支军队的两名兵各放进一个敌对队伍让它们互打。补稿 §6.3 写的是删掉这一条；留着（AI 助手代定，记在补稿 §10）：
     * 敌人表只收地图队伍、不收本模组的 sr_army*，别人也改不了你的表，§6.2 第 3 条说的「别人把你的军队队伍设成敌对」已经不会发生，删掉只会让对打评测全部失效。
     * 成本：至多两次集合 / UUID 比较 + 一次按 UUID 的查表 + 归属人的两次查表（军队 id → 信物档案，至多 3 项的有序表）
     */
    public boolean enrolled(Entity e) {
        return enrolled(e, true);
    }

    boolean possiblyEnrolled(Entity e) {
        return enrolled(e, false);
    }

    private boolean enrolled(Entity e, boolean excludeHostileTeams) {
        UUID id = e.getUUID();
        if (id.equals(leader) || allies.contains(id)) return true;
        UUID holder = holder();
        if (id.equals(holder)) return true;
        if (!(e instanceof ServerPlayer sp)) return false;
        BotUnit u = NullArmy.unitOf(sp);
        if (u == null) {
            LeaderArmy top = root();
            return top != this && top.ledBy(id);
        }
        return !u.standalone() && sameHolder(LeaderArmy.ofUnit(u)) && (!excludeHostileTeams || !Hostility.listedTeam(this, sp));
    }

    /** 与本军同一个归属人（含本军自己）：两边沿 parent 追到的最终军队相同，或两支最终军队都有归属人、是同一个人（generation_1206 G2.4） */
    public boolean sameHolder(LeaderArmy other) {
        if (other == this) return true;
        LeaderArmy mine = root(), theirs = other.root();
        if (mine == theirs) return true;
        UUID holder = mine.holder();
        return holder != null && holder.equals(theirs.holder());
    }

    /** generation_1206 G2.4：上级军 id，只有从属军有；落盘 */
    String parent;
    private LeaderArmy root;
    private int rootEpoch = -1;
    private static int epoch;
    public static final int MAX_PARENT_DEPTH = 8;

    public void parent(String id) {
        parent = id;
        epoch++;
        WorldState.markDirty();
    }

    /** 沿 parent 追到的最终军队（没有 parent 为自己）；循环 / 断链 / 超过 MAX_PARENT_DEPTH 按 C20 记一次、当作没有 parent。军队表或 parent 变了才重算 */
    public LeaderArmy root() {
        if (rootEpoch == epoch) return root;
        LeaderArmy at = this;
        for (int depth = 0; at.parent != null; depth++) {
            LeaderArmy up = ARMIES.get(at.parent);
            if (up == null || up == this || depth >= MAX_PARENT_DEPTH) {
                ModLog.dataFailure("leaderOrders." + faction + ".parent",
                        new IllegalStateException((up == null ? "missing " : "cycle at ") + at.parent));
                at = this;
                break;
            }
            at = up;
        }
        root = at;
        rootEpoch = epoch;
        return at;
    }

    /** Dev 召进来的首领带的从属军（generation_1206 G2.4）：id = sub:&lt;总指挥 UUID&gt;/&lt;模板/编队号&gt;，parent = 总指挥军；同一模板同一队再召用同一支 */
    public static LeaderArmy subordinate(LeaderArmy commander, UUID owner, String squad) {
        LeaderArmy a = of(FactionDefs.subordinateArmy(owner, squad));
        if (!commander.faction.equals(a.parent)) a.parent(commander.faction);
        return a;
    }

    /** 总指挥军解散：它下面的从属军断开 parent，成为独立军（generation_1206 G2.4） */
    public static void orphan(LeaderArmy commander) {
        for (LeaderArmy a : all()) {
            if (a == commander || !commander.faction.equals(a.parent)) continue;
            ModLog.LOG.info("[leader] {} 的总指挥军 {} 解散，断开成为独立军", a.faction, commander.faction);
            a.parent(null);
        }
    }

    /** 这名玩家是不是本军的首领或归属人 */
    public boolean ledBy(UUID player) {
        return player != null && (player.equals(leader) || player.equals(holder()));
    }
    /** 首领正在打的（stance_v3 §2「首领先打不算」）：首领最后一次打中它后 LEADER_TTL tick 内；与反击记录分开，不落盘，卸任时清空 */
    public static final int LEADER_TTL = 100;
    public final CounterTable leaderTargets = new CounterTable(LEADER_TTL);
    /** 首要目标（stance_v3 §2）：编队号 → 玩家 UUID（只存非空的）；名字只作显示，随 primary 落盘 */
    public final Map<Integer, java.util.Set<UUID>> primary = new java.util.TreeMap<>();
    public final Map<UUID, String> primaryNames = new LinkedHashMap<>();
    /** 领袖：当前带着有效信物的在线玩家（可空）；本次开服以来有过领袖、最后一次有领袖的 tick */
    public UUID leader;
    public boolean hadLeader;
    /** 读档后第一次有了领袖，还没做 resume */
    boolean resumePending;
    public long lastHeld = Long.MIN_VALUE / 2;
    /** 分发编号（攻击 id、共用锚点 id） */
    public long nextId = 1;
    /** C10：这支军队最近一次下达的攻击与开门中心设置的先后（内存） */
    public UUID lastAttack;
    public boolean lastAttackPlayer;
    public long lastAttackTick = Long.MIN_VALUE, centreTick = Long.MIN_VALUE;
    /** 闲散兵补缺开关（squad_templates §5.6，每支军队一个，默认开）；领袖亲手放进未编队的兵（不参与补缺，直到离开未编队） */
    public boolean idlefill = true;
    /** 自动化模式（boss_jamatop_1116「自动化模式」，作者 11-15）：开着时 AutoSkills 替首领生成、出兵、放技能；落盘，默认关。boss 的军队一直算开着 */
    public boolean automation;

    /** gate_network_1210 §12.1 #2①：首领个人的进门目的地（null = 没设，进网络门随机出）；落盘 */
    public io.github.noncontextual.playerecho.deploy.GateRoute gateDest;
    /** special_role_autoskills_1210：特殊角色在场时自动放的技能（RoleSkills 的 key），只存开着的；落盘，缺省全关 */
    public final java.util.Set<String> roleSkills = new java.util.TreeSet<>();

    /** gate_network_1210 §12.1 #3：进网络门的是谁（GateNetwork.entrant） */
    public static io.github.noncontextual.playerecho.brain.control.route.GateAccess.Entrant gateEntrant(net.minecraft.world.entity.Entity e) {
        if (!(e instanceof ServerPlayer p)) return io.github.noncontextual.playerecho.brain.control.route.GateAccess.Entrant.OTHER;
        BotUnit u = BotUnit.directory.player(p);
        if (u != null) {
            LeaderArmy a = u.standalone() ? null : ofUnit(u);
            return a != null && a.era().has(FactionDefs.Feature.NETHER_GATE) ? io.github.noncontextual.playerecho.brain.control.route.GateAccess.Entrant.GATE_BOT
                    : io.github.noncontextual.playerecho.brain.control.route.GateAccess.Entrant.BOT;
        }
        for (LeaderArmy a : all()) if (p.getUUID().equals(a.leader)) return io.github.noncontextual.playerecho.brain.control.route.GateAccess.Entrant.LEADER;
        return io.github.noncontextual.playerecho.brain.control.route.GateAccess.Entrant.OTHER;
    }

    /** 真人首领设过的个人目的地（身上几件信物时取第一支设过的）；没设 = null */
    public static io.github.noncontextual.playerecho.deploy.GateRoute gateDestOf(ServerPlayer p) {
        for (LeaderArmy a : all()) if (p.getUUID().equals(a.leader) && a.gateDest != null) return a.gateDest;
        return null;
    }
    /**
     * 没单独设的编队的地形破坏。
     * 命令 `army set terrain` 改它，面板「全选」也一并改
     */
    public boolean terrain = true;
    /** 按编队的地形破坏：编队号 → 允许 / 不允许，只存单独设过的（leaderOrders.<阵营>.squadTerrain）；编队解散 / 重组不清 */
    public final Map<Integer, Boolean> squadTerrain = new java.util.TreeMap<>();
    public static final String SQUAD_TERRAIN = SettingKey.SQUAD_TERRAIN.save;
    /** 单项覆盖优先，未设项沿用编队或全军权限。 */
    public final Map<Integer, Boolean> squadDig = new java.util.TreeMap<>(), squadPlace = new java.util.TreeMap<>();
    public static final String SQUAD_DIG = SettingKey.SQUAD_DIG.save, SQUAD_PLACE = SettingKey.SQUAD_PLACE.save;
    /**
     * 按键与朝向（stance_v3 §1、§4、§5）：每个编队一份（下标 = 编队号），设了一直生效
     */
    public final Ceremony[] ceremonies = fresh();
    /** 仪态的盔甲与主 / 副手物品（stance_v3 §4）：每个编队一份，与交战姿态无关 */
    static final java.util.Set<String> EQUIP_ITEM_KEYS = java.util.Set.of("armor", "main", "off");
    public final Ceremony.Equip[] equips = freshEquips();

    static Ceremony.Equip[] freshEquips() {
        Ceremony.Equip[] a = new Ceremony.Equip[Squad.COUNT];
        java.util.Arrays.fill(a, Ceremony.Equip.DEFAULT);
        return a;
    }

    /** 编队 n 的装备（越界为默认） */
    public Ceremony.Equip equip(int squad) {
        return squad >= 0 && squad < equips.length ? equips[squad] : Ceremony.Equip.DEFAULT;
    }

    /** 这名兵编队的装备（同 ceremonyFor 的认法；不在军队里为默认） */
    static Ceremony.Equip equipFor(String name) {
        String key = name.toLowerCase(Locale.ROOT);
        LeaderArmy owner = owner(key);
        return owner == null ? Ceremony.Equip.DEFAULT : owner.equip(owner.members.get(key));
    }

    /**
     * 首领给编队下仪态的先后（作者 11-08「隐身期间脱甲空手不也是仪态层吗？」）：每下一次（面板 / 命令，经 LeaderDispatcher.ceremony）全局序号 +1、记到那些编队上；
     * 隐身投送那一层（BotUnit.stealthStance）出发后它的编队记上更新的号 = 首领下了新仪态，那一层让位。不落盘（那一层本身也不落盘）
     */
    private static long postureSeq;
    private final long[] postureSet = new long[Squad.COUNT];

    static long postureSeq() {
        return postureSeq;
    }

    void postureApplied(SquadScope scope) {
        long seq = ++postureSeq;
        for (int n : LeaderDispatcher.squadSet(faction, scope)) postureSet[n] = seq;
    }

    /** 这名兵编队最近一次被下仪态的序号（同 equipFor 的认法；不在军队里为 0） */
    static long postureSetFor(String name) {
        String key = name.toLowerCase(Locale.ROOT);
        LeaderArmy owner = owner(key);
        Integer n = owner == null ? null : owner.members.get(key);
        return n == null || n < 0 || n >= Squad.COUNT ? 0 : owner.postureSet[n];
    }
    /** 强制动作（作者 11-07「动作」面板）：兵名（小写）→ 待做的那一单；兵做完 / 没事可做就删。不落盘（一次性） */
    public final java.util.Map<String, ForcedOrder> forced = new java.util.HashMap<>();

    private static long forcedSeq;

    /**
     * 给所选编队里此刻在场的兵（here：小写名 → 名字、位置与有没有药）各派一单；站得近的分团合用一瓶（SplashClusters.assign：每团离团心最近的有药兵扔脚下，
     * 其余这一单算完成）；返回派了几名
     */
    public int force(Ceremony.Forced kind, SquadScope scope, Map<String, io.github.noncontextual.playerecho.brain.core.SplashClusters.Member> here) {
        List<io.github.noncontextual.playerecho.brain.core.SplashClusters.Member> picked = new ArrayList<>();
        Map<String, String> keyOf = new java.util.HashMap<>();
        for (var m : members.entrySet())
            if (scope.contains(m.getValue()) && Squad.exists(faction, m.getValue()) && here.containsKey(m.getKey())) {
                picked.add(here.get(m.getKey()));
                keyOf.put(here.get(m.getKey()).name(), m.getKey());
            }
        var roles = io.github.noncontextual.playerecho.brain.core.SplashClusters.assign(picked, io.github.noncontextual.playerecho.brain.core.SplashClusters.RADIUS);
        long id = ++forcedSeq;
        for (var m : picked) forced.put(keyOf.get(m.name()), new ForcedOrder(kind, id, roles.get(m.name())));
        return picked.size();
    }

    /** 这名兵待做的强制动作；没有为 null */
    public static ForcedOrder forcedFor(String name) {
        LeaderArmy owner = owner(name.toLowerCase(Locale.ROOT));
        return owner == null ? null : owner.forced.get(name.toLowerCase(Locale.ROOT));
    }

    /** 兵做完了这一单（id 对得上才删，期间又派了新的一单不删） */
    public static void forcedDone(String name, long id) {
        String key = name.toLowerCase(Locale.ROOT);
        LeaderArmy owner = owner(key);
        if (owner != null && owner.forced.get(key) != null && owner.forced.get(key).id() == id) owner.forced.remove(key);
    }

    static Ceremony[] fresh() {
        Ceremony[] a = new Ceremony[Squad.COUNT];
        java.util.Arrays.fill(a, Ceremony.DEFAULT);
        return a;
    }

    /** 编队 n 仪态里的按键与朝向（越界为默认） */
    public Ceremony ceremony(int squad) {
        return squad >= 0 && squad < ceremonies.length ? ceremonies[squad] : Ceremony.DEFAULT;
    }

    /** 测试与回滚用：当前各编队按键与朝向的副本 / 整份换回 */
    public Ceremony[] ceremoniesCopy() {
        return ceremonies.clone();
    }

    public void ceremonies(Ceremony[] all) {
        System.arraycopy(all, 0, ceremonies, 0, ceremonies.length);
    }
    /**
     * 没单独设的编队的搭路方块；
     * 将军照旧按军衔默认黑曜石（BlockPreference.resolve：编队设置 → 军衔默认 → 这里）。面板不再单独改它，命令 `army set block` 改它，面板「全选」也一并改
     */
    public BlockPreference blockPreference = BlockPreference.END_STONE;
    /** 按编队的优先方块（design/block_preference.md §2）：编队号 → 材料，只存设过的；编队解散 / 重组不清 */
    public final Map<Integer, BlockPreference> squadBlocks = new java.util.TreeMap<>();
    public static final String SQUAD_BLOCKS = SettingKey.SQUAD_BLOCK.save;
    public final java.util.Set<String> activeTargets = new java.util.LinkedHashSet<>();
    public final Map<String, Hostility.Level> enemyTeams = new java.util.TreeMap<>();
    public final Map<UUID, Hostility.Level> enemyPlayers = new LinkedHashMap<>();
    public final Map<UUID, String> enemyPlayerNames = new LinkedHashMap<>();
    public final java.util.Set<String> placed = new java.util.LinkedHashSet<>();

    private static final Map<String, LeaderArmy> ARMIES = new LinkedHashMap<>();

    private LeaderArmy(String faction) {
        this.faction = faction;
        for (int i = 0; i < Squad.COUNT; i++) squads[i] = new Squad(i, faction);
    }

    /** 第一次建立编队状态（存档里还没有）时 28 个编队都是出兵默认；之后不再重置（§2.1） */
    public static LeaderArmy of(String faction) {
        LeaderArmy a = ARMIES.get(faction);
        if (a != null) return a;
        ORDERED = null;
        epoch++;
        return ARMIES.computeIfAbsent(faction, LeaderArmy::new);
    }

    public static LeaderArmy personal(UUID owner) {
        String id = FactionDefs.personalArmy(owner);
        LeaderArmy existing = byId(id);
        if (existing != null) return existing;
        LeaderArmy army = of(id);
        for (LeaderArmy other : all()) {
            if (other != army && FactionDefs.personalArmy(other.faction)) army.declareHostile(other.faction);
        }
        WorldState.markDirty();
        return army;
    }

    /** NULL 军的时期在盘上的键（playerecho.json 根键，存档格式不改）；读写只经 LeaderArmy.era / setEra */
    public static final String ERA_KEY = "nullEra";

    /** design/army_model.md §1、S1.3 */
    public static FactionDefs.Era nullEra() {
        return LeaderArmy.nul().era();
    }

    public static final String ROOT_KEYED = io.github.noncontextual.playerecho.brain.data.ContentRegistry.NULL;

    public static LeaderArmy nul() {
        return of(ROOT_KEYED);
    }

    /** 存下来的时期 id（ROOT_KEYED 以外的军队；落盘 leaderOrders.&lt;id&gt;.era）；null = 还没定过，取阵营文件里的第一个时期 */
    private String era;
    private ArmySkills represented;

    public void represent(ArmySkills skills) {
        if (java.util.Objects.equals(represented, skills)) return;
        represented = skills;
        WorldState.markDirty();
    }

    FactionDefs.Era skillEra() {
        return represented == null ? era() : FactionDefs.era(represented.source(), represented.period());
    }

    public boolean allowsSkill(String key) {
        if (represented != null) return represented.allows(key);
        return switch (key) {
            case "tntMinecart" -> era().has(FactionDefs.Feature.TNT_MINECART);
            case "mobOrbital" -> era().has(FactionDefs.Feature.MOB_ORBITAL);
            default -> FactionDefs.ability(faction, key);
        };
    }

    public static boolean declaresSkill(String faction, String key) {
        var army = byId(faction);
        if (army != null && army.represented != null) return army.allowsSkill(key);
        return switch (key) {
            case "tntMinecart" -> FactionDefs.declares(faction, FactionDefs.Feature.TNT_MINECART);
            case "mobOrbital" -> FactionDefs.declares(faction, FactionDefs.Feature.MOB_ORBITAL);
            default -> FactionDefs.ability(faction, key);
        };
    }

    /** faction_templates §统一自动化 5：技能冷却记在军队上，手动与自动共用（本次开服有效，不落盘） */
    private final java.util.Map<String, Integer> skillReadyAt = new java.util.HashMap<>();

    public boolean skillReady(String skill, int now) {
        if (ArmySkills.OPTIONS.contains(skill) && !allowsSkill(skill)) return false;
        return now >= skillReadyAt.getOrDefault(skill, Integer.MIN_VALUE);
    }

    public void skillUsed(String skill, int readyAt) {
        skillReadyAt.merge(skill, readyAt, Math::max);
    }

    /** 新一场召唤开场时清零（上一场的冷却不带进来） */
    public void resetSkillCooldowns() {
        skillReadyAt.clear();
    }

    private String savedEra() {
        if (!ROOT_KEYED.equals(faction)) return era;
        return WorldState.root().get(LeaderArmy.ERA_KEY) instanceof com.google.gson.JsonPrimitive p && p.isString() ? p.getAsString() : null;
    }

    /**
     * 这支军队现在的时期（作者 11-15：时期是军队的属性，不是世界的开关；design/army_model.md §1、S1.3）：
     * 决定能出哪些兵种 / 人物 / 手段、领哪套 kit、哪一层偏好。每次现读存下来的 id，不缓存
     */
    public FactionDefs.Era era() {
        var base = FactionDefs.era(faction, savedEra());
        return represented == null ? base : represented.apply(base);
    }

    /** 改时期并落盘；本来就是这个时期（且存过）返回 false，什么都不做 */
    public boolean setEra(String id) {
        if (savedEra() != null && id.equals(era().id())) return false;
        if (ROOT_KEYED.equals(faction)) WorldState.root().addProperty(LeaderArmy.ERA_KEY, id);
        else era = id;
        WorldState.save();
        return true;
    }

    /**
     * 领信物时这支军队换时期（带着信物领本阵营另一个时期的首领 kit；重领时按所领 kit 的时期）：落盘；新时期没有的投送手段，
     * 没送出的批次取消（作者 11-14 夜「号角可以先取消」，design/eras.md）；在场的兵留下，新生成、新出兵按新时期。
     * 信物说明第一行由下一次背包扫描改。只在切时期这一刻刷新打开的面板，不做 tick 扫描
     */
    public boolean changeEra(MinecraftServer server, String id) {
        if (!setEra(id)) return false;
        if (this == nul()) {
            String pearlRefusal = FactionDefs.Feature.PEARL_ORBITAL.refusal(era());
            if (pearlRefusal != null) PearlDeployment.cancelUnsent(server, pearlRefusal);
        }
        LeaderDispatcher.presentation.eraChanged(server);
        return true;
    }

    /**
     * 解散军队时清军队自己的状态（NullArmy.disband 送走兵、结束批次之后调）：成员表、反击记录、首领正在打的、首要目标清空，
     * 各编队的姿态与命令回出兵默认。留下：编队名与模板绑定、搭路方块与地形开关、敌对声明、闲散兵补缺开关——那些是设置，不随一批兵走
     */
    void clearForReissue() {
        clearForReissue(false);
    }

    void clearForReissue(boolean keepTargets) {
        members.clear();
        points.clear();
        placed.clear();
        counter.reset();
        leaderTargets.reset();
        if (!keepTargets) {
            primary.clear();
            primaryNames.clear();
            activeTargets.clear();
        }
        lastAttack = null;
        LeaderOrderSpec spec = LeaderOrderSpec.get();
        for (Squad sq : squads) {
            sq.set(new UnitOrders.State(spec.defStance(), new UnitOrders.Order(spec.defOrder(), null, null, 0), null));
            sq.fallen.clear();
        }
        WorldState.markDirty();
    }

    /** 接管（army_model_addendum_1115 §7）：各编队的命令回出兵默认（跟随首领），姿态与别的设置留下 */
    public void resetOrders() {
        LeaderOrderSpec spec = LeaderOrderSpec.get();
        for (Squad sq : squads) sq.set(new UnitOrders.State(sq.state == null ? spec.defStance() : sq.state.stance(), new UnitOrders.Order(spec.defOrder(), null, null, 0), null));
        lastAttack = null;
        WorldState.markDirty();
    }

    /**
     * 按这支军队的阵营和时期给一名兵抽习惯（兵种档案 profile）。ContentRegistry 不认识的阵营 id（只有测试的军队会遇到）按 NULL 的参数取；
     * 时期层只在时期数据和参数来自同一个阵营文件时才叠
     */

    @Override public io.github.noncontextual.playerecho.unit.Origin birth() {
        FactionDefs.Era now = era();
        return new io.github.noncontextual.playerecho.unit.Origin(now.faction(), now.id());
    }

    public static LeaderArmy byId(String id) {
        return ARMIES.get(id);
    }

    public boolean ffa;

    /** BOT1213：独立 Bot 的军队（design/bot_command_1213.md §2）：没有首领也照编队命令走（hadLeader），与谁都不是自己人 */
    public static LeaderArmy solo(String botName) {
        String id = FactionDefs.soloArmyId(botName);
        LeaderArmy existing = byId(id);
        if (existing != null) return existing;
        LeaderArmy a = of(id);
        a.hadLeader = true;
        return a;
    }

    /** BOT1213：Bot 走了，它的军队一起去掉（只删 bot: 军队） */
    public static void dropSolo(String botName) {
        removeArmy(FactionDefs.soloArmyId(botName));
    }

    static void removeArmy(String id) {
        if (ARMIES.remove(id) == null) return;
        ORDERED = null;
        epoch++;
        hostileChanged();
    }

    /** 召唤者 owner 的兵进哪支军队：owner 是哪支军队的现任首领 / 归属人就进哪支（他名下不止一支时取表里靠前的），都不是进 NULL 军 */
    public static LeaderArmy forOwner(UUID owner) {
        if (owner != null && ARMIES.size() > 1) for (LeaderArmy a : ARMIES.values()) if (owner.equals(a.leader) || owner.equals(a.holder())) return a;
        return nul();
    }

    /** 归属人：带着信物的人，没人带着时是上一个带着的人（Tokens 的信物档案，落盘）；从没有过为 null */
    public UUID holder() {
        return Tokens.holder(faction);
    }

    /** 给人看的军队名（通知、拒绝提示）：阵营文件的 label；没有文件的军队 id（只有测试会建）用 id 的大写 */
    @Override public String label() {
        return labelOf(faction);
    }

    /** 同 label，手上只有军队 id 的地方用（作废信物、工具上的标记：那支军队可能已经不在档案里） */
    public static String labelOf(String faction) {
        if (FactionDefs.personalArmy(faction)) return Tokens.devName(Tokens.holderName(faction));
        if (FactionDefs.subordinateArmy(faction)) {
            String leader = Tokens.holderName(faction);
            return leader == null ? "从属军" : leader + " 的从属军";
        }
        String label = FactionDefs.label(faction);
        return label != null ? label : faction.toUpperCase(Locale.ROOT);
    }

    /** NullArmy.trackTotem 每 tick 用：这一遍扫描里带着本军有效信物的在线真人（每 tick 清空重填；多于一人时只有一人的算数，其余是复制品） */
    public final List<ServerPlayer> carriers = new ArrayList<>(2);
    /** NullArmy.assignSlots 每 tick 算一次：首领此刻在不在服务器里、归属人是谁 */
    boolean leaderOnline;
    UUID heldBy;
    /** 与本军敌对的军队 id（落盘）。敌对是相互的：任一方把对方列进来就算（hostileTo）。只经 declareHostile / clearHostile / 读档改 */
    public final java.util.Set<String> hostile = new java.util.TreeSet<>();
    /** 有没有任何一支军队声明过敌对：每兵每次敌我判断先看它（design/army_model.md §5.3），没有声明时 hostileTo 一步返回 */
    private static boolean anyHostile;

    public static boolean anyHostile() {
        return anyHostile || ArmyBossFacts.current().anyHostileArmies().getAsBoolean();
    }

    static void hostileChanged() {
        boolean any = false;
        for (LeaderArmy a : ARMIES.values()) any |= !a.hostile.isEmpty();
        anyHostile = any;
    }

    public void declareHostile(String other) {
        hostile.add(other);
        hostileChanged();
    }

    /** 不再与 other 敌对（只撤本军这一侧的声明；对方自己声明的照旧算，敌对是相互的） */
    public void clearHostile(String other) {
        hostile.remove(other);
        hostileChanged();
    }

    private boolean declared(LeaderArmy other) {
        if (other == this || sameHolder(other)) return false;
        if (declaredPair(this, other)) return true;
        LeaderArmy mine = root(), theirs = other.root();
        return (mine != this || theirs != other) && declaredPair(mine, theirs);
    }

    private static boolean declaredPair(LeaderArmy a, LeaderArmy b) {
        return a.hostile.contains(b.faction) || b.hostile.contains(a.faction)
                || ArmyBossFacts.current().hostileArmy().test(a, b.faction) || ArmyBossFacts.current().hostileArmy().test(b, a.faction);
    }

    /** e 是与本军敌对的那支军队的兵、首领或归属人。同一个归属人的两支军队之间声明了敌对也不生效 */
    public boolean hostileTo(Entity e) {
        if (!anyHostile()) return false;
        if (e instanceof ServerPlayer sp) {
            BotUnit u = NullArmy.unitOf(sp);
            if (u != null) return !u.standalone() && declared(LeaderArmy.ofUnit(u));
        }
        for (LeaderArmy a : all()) if (a.ledBy(e.getUUID()) && declared(a)) return true;
        return false;
    }

    public static boolean digAllowed(ServerPlayer player) {
        return !Bots.serverSide(player) || digAllowed(player.getName().getString());
    }

    public static boolean placeAllowed(ServerPlayer player) {
        return !Bots.serverSide(player) || placeAllowed(player.getName().getString());
    }

    public static boolean digAllowed(String name) { return editAllowed(name, true); }
    public static boolean placeAllowed(String name) { return editAllowed(name, false); }

    /** 不在军队内不受限；多军队成员须在每支军队中都获准该操作。 */
    private static boolean editAllowed(String name, boolean dig) {
        String key = name.toLowerCase(Locale.ROOT);
        for (LeaderArmy army : ARMIES.values()) {
            Integer n = army.members.get(key);
            if (n == null) continue;
            // 敌对首领带的军队只看开发者面板「Boss 战 Bot 放置 / 挖掘」；玩家给自己那支同阵营军下的地形指令存在同一个对象上，不套到 Boss 的兵身上
            boolean ok = ArmyBossFacts.current().leads().test(army)
                    ? ArmyBossFacts.current().blockEditAllowed().test(army, dig)
                    : dig ? army.digAllowed(n) : army.placeAllowed(n);
            if (!ok) return false;
        }
        return true;
    }

    public boolean digAllowed(int n) { return squadDig.getOrDefault(n, terrainBase(n)); }
    public boolean placeAllowed(int n) { return squadPlace.getOrDefault(n, terrainBase(n)); }

    private boolean terrainBase(int n) {
        Boolean own = squadTerrain.get(n);
        return own != null ? own : terrain;
    }

    /** 读档：编队号 → 布尔，坏项（不是编队号 / 不是布尔）丢掉不连累别的项 */
    public static Map<Integer, Boolean> readTerrainTable(JsonElement e, String key) {
        Map<Integer, Boolean> out = new java.util.TreeMap<>();
        if (!(e instanceof JsonObject o)) return out;
        for (var entry : o.entrySet()) try {
            int n = Integer.parseInt(entry.getKey());
            if (n >= 0 && n < Squad.COUNT && entry.getValue() instanceof com.google.gson.JsonPrimitive p && p.isBoolean()) out.put(n, p.getAsBoolean());
        } catch (NumberFormatException bad) {
            ModLog.dataFailure(key, bad);
        }
        return out;
    }

    /** 全部军队的快照（建 / 删军队时重建）：每 tick 的循环遍历它，循环体里新建军队不会改到正在遍历的表 */
    private static List<LeaderArmy> ORDERED;

    public static List<LeaderArmy> all() {
        List<LeaderArmy> all = ORDERED;
        if (all == null) ORDERED = all = List.copyOf(ARMIES.values());
        return all;
    }

    /**
     * 这名兵搭路优先的方块（design/block_preference.md §3）：NULL 兵（非独立）才有；在唯一一支军队里 = 编队设置 → 军衔默认 → 全军偏好，
     * 不在军队里只有军衔默认（座位的 pathBlock），同时在两支军队里为 null
     */
    public static BlockPreference blockPreference(ServerPlayer player) {
        BotUnit unit = NullArmy.unitOf(player);
        if (unit == null || unit.standalone()) return null;
        String key = player.getName().getString().toLowerCase(Locale.ROOT);
        LeaderArmy owner = null;
        for (LeaderArmy army : ARMIES.values()) if (army.members.containsKey(key)) {
            if (owner != null) return null;
            owner = army;
        }
        BlockPreference rank = BlockPreference.byId(unit.rank.pathBlock);
        return owner == null ? BlockPreference.resolve(false, null, rank, null)
                : BlockPreference.resolve(true, owner.squadBlock(owner.members.get(key)), rank, owner.blockPreference);
    }

    /** 编队 n 单独设的优先方块，没设（或 n 为 null）为 null */
    BlockPreference squadBlock(Integer n) {
        return n == null ? null : squadBlocks.get(n);
    }

    /**
     * 停服（NullArmy.clear 调，停服顺序只在这里定：S-T1 / S-T4）：先松开各军对玩家的引用、再丢军队表；预约整张清——落点 / 补缝 / 锤兵落点不随兵逐个放掉，
     * 留着的话下一局 tick 从 0 起，Hold.live 的 now − tick ≤ ttl 恒真
     */
    public static void serverStopped() {
        for (LeaderArmy a : all()) {
            a.leader = null;
            a.carriers.clear();
        }
        clearAll();
        io.github.noncontextual.playerecho.brain.control.route.Reservations.get().clearAll();
    }

    public static void clearAll() {
        ARMIES.clear();
        ORDERED = null;
        epoch++;
        anyHostile = false;
    }

    // ---------------- 编队成员 ----------------

    public void join(String name, int squad) {
        members.put(name, squad);
        if (!Squad.isPool(squad)) placed.remove(name);
        // 人物补回这一队：阵亡记录删掉（§5.5）
        squads[squad].fallen.removeIf(n -> n.equalsIgnoreCase(name));
    }

    /**
     * 换编队（leader assign、补兵分配人物、闲散兵补缺共用，§4.4）：离开原编队、进第 n 队，每兵的点清掉，下一 tick 读新编队当前状态并按此刻位置补采
     * （view：编队号变了就直接读，不经听到延迟）；原编队若是手动队且空了就撤销。返回原编队号
     */
    public int move(String name, int squad) {
        int old = squadOf(name);
        join(name, squad);
        points.remove(name);
        if (old != squad) emptied(old);
        return old;
    }

    /** 这名成员在不在这些编队里（地狱门出兵按编队）；不是这支军的成员为 null */
    public Boolean memberIn(String name, java.util.Set<Integer> squads) {
        Integer n = members.get(name.toLowerCase(java.util.Locale.ROOT));
        return n == null ? null : squads.contains(n);
    }

    public int squadOf(String name) {
        Integer n = members.get(name);
        return n == null ? 0 : n;
    }

    public void forget(String name) {
        Integer old = members.remove(name);
        boolean b = points.remove(name) != null;
        placed.remove(name);
        if (old != null) emptied(old);
        if (old != null || b) WorldState.markDirty();
    }

    /** 人物阵亡、被解散、坠入虚空（squad_templates §9.1 ②）：所在编队记下名字（§5.5），再离开编队 */
    public void personGone(String name) {
        Integer at = members.get(name);
        if (at != null && !Squad.isPool(at)) squads[at].fell(name);
        forget(name);
    }

    /** 存档里有、已不在场的成员丢掉（§2.2）；被丢掉的成员所在的手动队若空了同样撤销 */
    public void sweep(java.util.function.Predicate<String> present) {
        java.util.Set<Integer> touched = new java.util.HashSet<>();
        boolean any = false;
        for (var it = members.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<String, Integer> e = it.next();
            if (present.test(e.getKey())) continue;
            touched.add(e.getValue());
            it.remove();
            any = true;
        }
        if (!any) return;
        points.keySet().retainAll(members.keySet());
        placed.retainAll(members.keySet());
        for (int n : touched) emptied(n);
    }

    /** 编队 n 里还有没有成员（人物也算） */
    @Override public boolean hasMembers(int n) {
        return members.containsValue(n);
    }

    /** 手动队（无绑定、第 1–27 队）有成员离开后空了 → 撤销：状态重置为默认（同解散，leader_commands C14；作者 Q2 未答按建议，挪空也撤销）。池不撤销 */
    void emptied(int n) {
        if (n >= 0 && n < Squad.COUNT && !hasMembers(n)) followCheck();
        if (n < 0 || n >= Squad.COUNT || Squad.isPool(n) || squads[n].template != null || hasMembers(n)) return;
        dissolve(squads[n]);
        MinecraftServer server = WorldState.server();
        if (server != null) tell(server, "第 " + n + " 队（手动）已空，编队撤销");
        ModLog.LOG.info("[leader] {} 第 {} 队（手动）已空，编队撤销", faction, n);
    }

    /**
     * C15：跟随的目标编队空了（无成员：阵亡、被移走、被解散、被并走）→ 跟随它的编队改为跟随我（攻击中改回退指令），动作栏通知领袖
     * 「第 B 队已空，第 A 队改为跟随你」（leader_commands §4.1）
     */
    public void followCheck() {
        for (Squad sq : squads) {
            int t = sq.following();
            if (t <= 0 || hasMembers(t)) continue;
            UnitOrders.State st = sq.state;
            UnitOrders.Order me = new UnitOrders.Order(st.standing().type(), null, null, 0);
            UnitOrders.Temp tp = st.temp();
            sq.set(new UnitOrders.State(st.stance(), me, tp == null ? null : new UnitOrders.Temp(tp.type(), tp.id(), tp.target(), tp.name(), tp.known(), me)));
            MinecraftServer server = WorldState.server();
            if (server != null) tell(server, "第 " + t + " 队已空，" + sq.spaced() + "改为跟随你");
            ModLog.LOG.info("[leader] {} 第 {} 队已空，{} 改为跟随我", faction, t, sq.label());
        }
    }

    /** 跟随第 n 队的编队现在各跟着谁：follows[i] = 第 i 队（池按内部编号）跟随的编队号，0 = 不跟随编队 */
    int[] follows() {
        int[] f = new int[Squad.COUNT];
        for (Squad sq : squads) f[sq.no] = sq.following();
        return f;
    }

    /** 重置为默认（C14）：姿态、指令、攻击、绑定、阵亡记录；序号升一 */
    void dissolve(Squad sq) {
        int seq = sq.seq;
        sq.reset();
        sq.seq = seq + 1;
        sq.unreachSeq = -1;
    }

    public Pts pts(String name) {
        return points.computeIfAbsent(name, k -> new Pts());
    }

    public long id() {
        return nextId++;
    }

    UUID shared(long anchor) {
        return UUID.nameUUIDFromBytes(("playerecho:" + faction + ":" + anchor).getBytes(StandardCharsets.UTF_8));
    }

    /** 一名在场的成员：兵名、兵（指挥官也是 BotUnit）、玩家实体（不在线为 null） */
    public record Member(String name, BotUnit u, ServerPlayer p) {
        boolean active() {
            return p != null && p.isAlive() && !p.isRemoved() && !u.command.held();
        }
    }

    /** 每 tick 一次把全军按编队分好（审计 #12：原来每个有攻击 / 巡逻的编队各扫一遍全军，attack @all 时 28 遍） */
    public @SuppressWarnings("unchecked")
    List<Member>[] bySquad(MinecraftServer server) {
        List<Member>[] out = new List[Squad.COUNT];
        for (int i = 0; i < Squad.COUNT; i++) out[i] = new ArrayList<>(0);
        if (server == null) return out;
        // 只收本军的兵：squadOf 对不是本军成员的名字返回 0，不过滤的话每支军队的第 0 队都装着别的军队的全部兵
        for (Map.Entry<String, BotUnit> e : NullArmy.units().entrySet())
            if (!e.getValue().standalone() && LeaderArmy.ofUnit(e.getValue()) == this)
                out[squadOf(e.getKey())].add(new Member(e.getKey(), e.getValue(), server.getPlayerList().getPlayer(e.getValue().id)));
        return out;
    }

    public List<Member> membersOf(MinecraftServer server, int squad) {
        List<Member> out = new ArrayList<>();
        if (server == null) return out;
        for (Map.Entry<String, BotUnit> e : NullArmy.units().entrySet()) {
            if (e.getValue().standalone() || LeaderArmy.ofUnit(e.getValue()) != this || squadOf(e.getKey()) != squad) continue;
            out.add(new Member(e.getKey(), e.getValue(), server.getPlayerList().getPlayer(e.getValue().id)));
        }
        return out;
    }

    // ---------------- 兵这一侧的视图（§4.5、§10.3） ----------------

    /**
     * 本 tick 这名兵的 OrderView。听到（§4.5）：编队序号变了，兵抽一次延迟，到期那一 tick 把编队当前状态复制成自己的；第一次读、换了编队、
     * 冻结后出门（heard 被清空）直接读当前状态。缺的点按此刻位置补采（出门、到场、换维度那一 tick），攻击中同时补采回退指令缺的点。
     * master = 本 tick 跟随的人（领袖或代理首领）。master = null 时：有 owner 或这支军队有过领袖的兵照旧读编队状态（领袖 / owner 下线时常驻指令照常，
     * 宽限期满卸任后的自由活动也照常，C7，审计 #7）；无 owner、军队从没有过领袖的兵（设计 §7）没有命令
     */
    OrderView view(BotUnit u, String name, ServerPlayer p, Player master, long now) {
        OrderView v = view0(u, name, p, master, now);
        if (v.none()) return v;
        // 首领正在打的、本编队的首要目标（stance_v3 §2）：不随听到延迟，换编队即换（新进编队的兵继承编队的整套交战姿态）
        return new OrderView(v.anchor(), v.fixed(), v.station(), v.gate(), v.scan(), v.attack(), v.leashAt(), v.leash(), v.seq(), v.counter(), v.tick(),
                leaderTargets, primary.get(squadOf(name)));
    }

    /**
     * 这名兵还在走成对出门的头几格时，本 tick 的视图 = 走到那个点上站住（站格，不加阵位偏移），打不打按编队现在的姿态、反击记录照常；
     * 这时它还没「到场」——orderHeard 不动，走完后的第一次 view 才读编队命令（design/army_model.md S6.3）。走完返回 null 并清掉
     */
    OrderView stepOut(BotUnit u, String name, ServerPlayer p, long now) {
        GateStep s = u.gateStep;
        double dx = p.getX() - s.at().x(), dz = p.getZ() - s.at().z();
        double d2 = dx * dx + dz * dz;
        boolean stood = d2 < BotUnit.HOLD_FOLLOW_RADIUS * BotUnit.HOLD_FOLLOW_RADIUS && p.onGround() && p.getDeltaMovement().horizontalDistanceSqr() < GateStep.STILL_V2;
        if (now >= s.until() || !s.at().world().equals(WorldScope.id(p)) || d2 < GateStep.ARRIVE * GateStep.ARRIVE || stood) {
            u.gateStep = null;
            return null;
        }
        u.command.roaming(false);
        u.squadLead = null;
        u.holdCell = true;
        u.holdGap = Double.NaN;
        u.attackTick(p, this, -1, null, now);
        int no = squadOf(name);
        LeaderOrderSpec spec = LeaderOrderSpec.get();
        LeaderOrderSpec.Option so = spec.stance(squads[no].state.stance());
        return new OrderView(OrderView.Anchor.SELF, leader(u.anchorId(0), s.at()), OrderView.Station.FORMATION, LeaderOrderSpec.gate(so == null ? spec.stances.get(0) : so),
                OrderView.Scan.DYNAMIC, null, null, 0, u.heardSeq, counter, now, leaderTargets, primary.get(no));
    }

    private OrderView view0(BotUnit u, String name, ServerPlayer p, Player master, long now) {
        // 漫步标志只在本 tick 是自由活动漫步时开（下面设）；攻击、别的指令、没有命令时关掉
        u.command.roaming(false);
        u.holdCell = false;
        u.squadLead = null;
        if (master == null && u.owner == null && !hadLeader) {
            u.attackTick(p, this, -1, null, now);
            return OrderView.NONE;
        }
        int no = squadOf(name);
        Squad sq = squads[no];
        if (u.orderHeard == null && !u.command.held()) entryFollow(u, name, p, master, sq, now);
        if (u.orderHeard == null || u.heardSquad != no) {
            u.orderHeard = sq.state;
            u.heardSeq = sq.seq;
            u.heardSquad = no;
            u.hearAt = -1;
        } else if (u.heardSeq != sq.seq) {
            if (u.hearAt < 0) u.hearAt = now + u.hearDelay();
            if (now >= u.hearAt) {
                u.orderHeard = sq.state;
                u.heardSeq = sq.seq;
                u.hearAt = -1;
            }
        }
        UnitOrders.State st = u.orderHeard;
        if (u.heardSeq == sq.seq) u.heardPts = null;
        LeaderOrderSpec spec = LeaderOrderSpec.get();
        LeaderOrderSpec.Option so = spec.stance(st.stance());
        OrderView.Gate gate = LeaderOrderSpec.gate(so == null ? spec.stances.get(0) : so);
        String world = WorldScope.id(p);
        Pts pts = u.heardPts != null ? u.heardPts : pts(name);
        if (st.temp() != null) {
            UnitOrders.Temp t = st.temp();
            point(name, p, sq, t.fallback(), world, pts);
            u.attackTick(p, this, no, GlideCall.caller(u, p) == null ? t : null, now);
            boolean here = t.known().world().equals(world);
            CommandLayer.Leader fixed = here ? leader(u.anchorId(5), u.searchPt(world)) : leader(u.anchorId(3), local(pts, p, world));
            OrderView v = new OrderView(here ? OrderView.Anchor.SEARCH : OrderView.Anchor.LOCAL, null, OrderView.Station.FORMATION, gate,
                    OrderView.Scan.DYNAMIC, t.target(), null, 0, u.heardSeq, counter, now);
            return withFixed(v, cancel(u, fixed));
        }
        u.attackTick(p, this, no, null, now);
        UnitOrders.Order o = st.order();
        LeaderOrderSpec.Option oo = spec.order(o.type());
        if (oo == null) oo = spec.order(spec.defOrder());
        // 跟随第 N 队（§4.1）：锚点 = 那一队的编队中心（同维度、在场、未冻结、在地面），按阵型围着它站；过门只看那一队成员的出门记录
        if (o.squad() > 0 && "leader".equals(oo.effect("anchor"))) {
            MinecraftServer server = p.level().getServer();
            Pt c = centre(server, o.squad(), world, now);
            if (c == null) c = local(pts, p, world);
            u.squadLead = portalLead(server, o.squad(), world);
            OrderView v = new OrderView(OrderView.Anchor.POINT, null, LeaderOrderSpec.station(oo), gate, LeaderOrderSpec.scan(oo), null, null, 0, u.heardSeq, counter, now);
            return withFixed(v, leader(followId(o.squad()), c));
        }
        // 跟随某玩家（stance_v3 §3）：锚点 = 那名玩家（同维度、在线、活着），按阵型围着他站；不在时就地驻扎，回来接着跟
        if (o.player() != null && "leader".equals(oo.effect("anchor"))) {
            ServerPlayer tp = p.level().getServer().getPlayerList().getPlayer(o.player());
            if (tp == null || !tp.isAlive() || !WorldScope.id(tp).equals(world)) {
                OrderView v = new OrderView(OrderView.Anchor.LOCAL, null, OrderView.Station.FORMATION, gate, LeaderOrderSpec.scan(oo), null, null, 0, u.heardSeq, counter, now);
                return withFixed(v, cancel(u, leader(u.anchorId(3), local(pts, p, world))));
            }
            pts.local.remove(world);
            OrderView v = new OrderView(OrderView.Anchor.POINT, null, LeaderOrderSpec.station(oo), gate, LeaderOrderSpec.scan(oo), null, null, 0, u.heardSeq, counter, now);
            return withFixed(v, leader(followPlayerId(o.player()), Pt.at(tp, tp.getYRot())));
        }
        boolean dest = o.dest() != null || o.route() != null;
        String dw = o.dest() != null ? o.dest().world() : o.route() != null ? o.route().world() : world;
        OrderView.Anchor k = LeaderOrderSpec.anchor(oo, dest, dw.equals(world));
        if (k == OrderView.Anchor.POINT && pts.freeAt != null) k = OrderView.Anchor.SELF;
        Pt at = switch (k) {
            case SELF -> point(name, p, sq, o, world, pts);
            case LOCAL -> local(pts, p, world);
            case POINT -> o.dest();
            case ROUTE -> o.route().pts().get(Math.floorMod(sq.wp, o.route().pts().size()));
            default -> null;
        };
        CommandLayer.Leader fixed = at == null ? null : leader(k == OrderView.Anchor.POINT || k == OrderView.Anchor.ROUTE ? shared(o.anchor())
                : u.anchorId(k == OrderView.Anchor.LOCAL ? 3 : LeaderOrderSpec.slots(oo) ? 1 : 2), at);
        // 牵引区（v3_contracts §7 作者裁定续）：驻扎 / 巡逻 / 自由活动到了以后都有（去目的地的路上没有）；区心按命令取（驻扎点、巡逻路线上离兵最近的点、
        // 活动点），半径 = 每兵牵引半径
        boolean solo = FactionDefs.soloArmy(faction);
        Vec3 leash = at == null || pts.travel || solo ? null : LeashZoneBand.centre(k, at.vec(), k == OrderView.Anchor.ROUTE ? route(o.route()) : null,
                o.route() != null && o.route().loop(), new Vec3(p.getX(), p.getY(), p.getZ()));
        // 自由活动：牵引半径至少比本兵闲逛范围大 3 格（作者 11-05 夜），闲逛范围内遇敌照常打，追太远才放掉回去
        double leashR = LeaderOrderSpec.station(oo) == OrderView.Station.WANDER ? LeashZoneBand.freeLeash(u.holdLeash, u.roamRadius()) : u.holdLeash;
        OrderView v = new OrderView(k, null, LeaderOrderSpec.station(oo), gate, LeaderOrderSpec.scan(oo), null,
                leash, leashR, u.heardSeq, counter, now);
        // 自由活动（到了中心以后）：锚点换成本兵在活动半径内取的漫步目的地，站位正好落在目的地上（作者 10-31 Q13）
        boolean roam = LeaderOrderSpec.station(oo) == OrderView.Station.WANDER && at != null && !pts.travel && at.world().equals(world);
        u.command.roaming(roam);
        if (roam) {
            Vec3 seen = solo ? u.roam.contact(world) : null;
            Pt centre = seen == null ? at : new Pt(world, seen.x(), seen.y(), seen.z(), 0f);
            Pt to = u.roam.next(p, u.roamRadius(), centre, now, u.idleAfk(), () -> roamMates(p, no), u.roamRng);
            return withFixed(v, cancel(u, leader(u.anchorId(4), to)));
        }
        // leaderless_roam_1210：跟随首领而军队此刻没有在线首领 → 在首领本维度最后出现处附近自由活动；本维度没见过首领照旧原地。
        // 首领去了别的维度而本兵没有门可走（没分到跟门腿、没选中自家门）同样自由活动，本维度没见过首领时以自己脚下为中心；首领回到本维度即恢复跟随
        boolean away = k == OrderView.Anchor.LEADER && master != null && leaderLost(true, WorldScope.same(master, p),
                PortalFollow.gateAhead(p, master.getUUID(), u.habits.profile()));
        Vec3 lost = k == OrderView.Anchor.LEADER && master == null ? u.followCombat.lastSeen(world) : null;
        if (away) lost = Objects.requireNonNullElseGet(u.followCombat.lastSeen(world), () -> new Vec3(p.getX(), p.getY(), p.getZ()));
        if (lost != null) {
            u.command.roaming(true);
            Pt to = u.roam.next(p, u.roamRadius(), new Pt(world, lost.x(), lost.y(), lost.z(), 0f), now, u.idleAfk(), () -> roamMates(p, no), u.roamRng);
            OrderView w = new OrderView(OrderView.Anchor.SELF, null, OrderView.Station.WANDER, gate, LeaderOrderSpec.scan(oo), null, null, 0, u.heardSeq, counter, now);
            return withFixed(w, cancel(u, leader(u.anchorId(4), to)));
        }
        // 驻扎带目的地的每兵站格（§4.12）：锚点就是站格，命令层按 exactSpot 直接用，不减站位偏移
        // 坚守原地（stance_v3 §3）同样按自己的点站：点就是下令那一刻脚下
        u.holdCell = k == OrderView.Anchor.SELF && LeaderOrderSpec.slots(oo) && (o.dest() != null || LeaderOrderSpec.station(oo) == OrderView.Station.STAND) && fixed != null;
        u.holdGap = u.holdCell && pts.gapFor != null && pts.gapFor == pts.slot ? pts.gap : Double.NaN;
        return withFixed(v, u.holdCell ? fixed : v.ownPoint() ? cancel(u, fixed) : fixed);
    }

    /** 跟随首领的兵按自由活动打（leaderless_roam_1210）：首领不在线，或在别的维度而本兵没有门可走 */
    public static boolean leaderLost(boolean online, boolean sameWorld, boolean gateAhead) {
        return !online || !sameWorld && !gateAhead;
    }

    /** 漫步取点时的队友：同编队、同维度、在线（FreeRoam 只在取新目的地那一 tick 求） */
    private List<ServerPlayer> roamMates(ServerPlayer p, int squad) {
        List<ServerPlayer> mates = new ArrayList<>();
        for (Member m : membersOf(p.level().getServer(), squad)) if (m.p() != null && WorldScope.same(m.p(), p)) mates.add(m.p());
        return mates;
    }

    /**
     * 到场跟随（§4.13，作者 11-07）：兵到场（orderHeard = null、未冻结）这一 tick，编队的常驻指令是系统退回、领袖在同维度且兵在它的视距圈内 →
     * 编队改回跟随我，经 order 正常分发
     */
    private void entryFollow(BotUnit u, String name, ServerPlayer p, Player master, Squad sq, long now) {
        if (sq.state.temp() != null || !fallback(sq.state.order())) return;
        if (!(master instanceof ServerPlayer lead) || !lead.getUUID().equals(leader) || !WorldScope.same(lead, p)) return;
        double r = io.github.noncontextual.playerecho.brain.core.FollowCombatScope.radius(
                io.github.noncontextual.playerecho.brain.perception.Visibility.viewChunks(lead, lead.level()));
        if (!entryFollows(sq.state, lead.getX() - p.getX(), lead.getZ() - p.getZ(), r)) return;
        String was = sq.state.order().type();
        order(p.level().getServer(), List.of(sq), new UnitOrders.Order(followOrder(), null, null, 0), now);
        WorldState.markDirty();
        ModLog.LOG.info("[leader] {} {} 到场时首领在视距圈内（{} 格）：{} 的无点 {}（系统退回）改为跟随我", faction, name, Math.round(r), sq.label(), was);
    }

    /** 到场跟随的判定（§4.13）：编队是系统退回（leftover），离领袖水平距离（dx, dz）在视距圈 radius 内 */
    public static boolean entryFollows(UnitOrders.State st, double dx, double dz, double radius) {
        return leftover(st) && radius > 0 && dx * dx + dz * dz <= radius * radius;
    }

    /** 编队状态是系统退回留下的（§4.13 唯一判定，到场跟随与新领袖上任共用）：没有攻击、常驻指令是 fallback */
    public static boolean leftover(UnitOrders.State st) {
        return st.temp() == null && fallback(st.order());
    }

    /**
     * 读档后第一次有领袖（作者 11-07 裁定）：常驻指令是系统退回的编队（卸任留下的）整军改回跟随我，经 order 正常分发
     *（兵按听到延迟听到）；领袖下过的指令与攻击不动。动作栏告诉新领袖。返回改了的编队数。
     * 现在不再有卸任（tickLeader），所以开服以后信物离身再捡回、换人都不经过这里
     */
    public int resume(MinecraftServer server, long now) {
        if (!resumePending) return 0;
        resumePending = false;
        List<Squad> stale = new ArrayList<>();
        for (Squad sq : squads) if (leftover(sq.state)) stale.add(sq);
        if (stale.isEmpty()) return 0;
        order(server, stale, new UnitOrders.Order(followOrder(), null, null, 0), now);
        WorldState.markDirty();
        ModLog.LOG.info("[leader] {} 新领袖上任：{} 个编队的系统退回（卸任）改为跟随我", faction, stale.size());
        if (server != null && hasAnyMember()) tell(server, "卸任时改的自由活动已恢复为跟随你（" + stale.size() + " 个编队）");
        return stale.size();
    }

    private boolean hasAnyMember() {
        return !members.isEmpty();
    }

    /** 系统退回的常驻指令（卸任 C7）：不是跟随类，也没有目的地和路线（领袖下的驻扎 / 自由活动必带点、巡逻必带路线，§4.1 Q12） */
    public static boolean fallback(UnitOrders.Order o) {
        LeaderOrderSpec.Option oo = LeaderOrderSpec.get().order(o.type());
        return oo != null && !"leader".equals(oo.effect("anchor")) && LeaderOrderSpec.station(oo) != OrderView.Station.STAND && o.dest() == null && o.route() == null;
    }

    /** 跟随我的指令 id（锚点为领袖的第一项） */
    public static String followOrder() {
        for (LeaderOrderSpec.Option o : LeaderOrderSpec.get().orders) if ("leader".equals(o.effect("anchor"))) return o.id();
        return LeaderOrderSpec.get().defOrder();
    }

    /** 巡逻路线的点（牵引区区心用） */
    static List<Vec3> route(UnitOrders.Route r) {
        List<Vec3> out = new ArrayList<>(r.pts().size());
        for (Pt pt : r.pts()) out.add(pt.vec());
        return out;
    }

    /** 这名兵听到的常驻指令是「跟随某玩家」（没有攻击在身）时那名玩家的 id；否则 null */
    UUID followedPlayer(BotUnit u) {
        UnitOrders.State st = u.orderHeard;
        if (st == null || st.temp() != null) return null;
        UnitOrders.Order o = st.order();
        LeaderOrderSpec.Option oo = LeaderOrderSpec.get().order(o.type());
        return oo != null && o.player() != null && "leader".equals(oo.effect("anchor")) ? o.player() : null;
    }

    UUID followPlayerId(UUID player) {
        return UUID.nameUUIDFromBytes(("playerecho:" + faction + ":followPlayer:" + player).getBytes(StandardCharsets.UTF_8));
    }

    /** 跟随第 n 队的兵共用的锚点身份（同一组阵位编号，C13） */
    UUID followId(int n) {
        return UUID.nameUUIDFromBytes(("playerecho:" + faction + ":follow:" + n).getBytes(StandardCharsets.UTF_8));
    }

    /**
     * 第 n 队在 world 的编队中心（cohesion_style §2.1）：同维度、在场、未冻结、在地面的成员位置的平均，每 tick 算一次（全编队共用）；没有在地面的成员时用
     * 该维度最近一次有效的中心，从来没有过为 null。朝向取领袖（在同维度时）的朝向，否则沿用上一次的，免得阵位跟着某名成员转头打转
     */
    Pt centre(MinecraftServer server, int no, String world, long now) {
        Squad sq = squads[no];
        if (sq.centreTick != now && server != null) {
            sq.centreTick = now;
            sq.centreNow.clear();
            Map<String, double[]> acc = new LinkedHashMap<>();
            for (Member m : membersOf(server, no)) {
                if (!m.active() || !grounded(m.p())) continue;
                double[] a = acc.computeIfAbsent(WorldScope.id(m.p()), k -> new double[4]);
                a[0] += m.p().getX();
                a[1] += m.p().getY();
                a[2] += m.p().getZ();
                a[3]++;
            }
            ServerPlayer l = leader == null ? null : server.getPlayerList().getPlayer(leader);
            for (Map.Entry<String, double[]> e : acc.entrySet()) {
                double[] a = e.getValue();
                Pt last = sq.lastCentre.get(e.getKey());
                float yaw = l != null && WorldScope.id(l).equals(e.getKey()) ? l.getYRot() : last != null ? last.yaw() : 0;
                Pt c = new Pt(e.getKey(), a[0] / a[3], a[1] / a[3], a[2] / a[3], yaw);
                sq.centreNow.put(e.getKey(), c);
                sq.lastCentre.put(e.getKey(), c);
            }
        }
        Pt c = sq.centreNow.get(world);
        return c != null ? c : sq.lastCentre.get(world);
    }

    /** 在地面（cohesion_style §2.1）：isOnGround ∨ 在水里 ∨（没在滑翔 ∧ 脚下 2 格内有实心方块） */
    static boolean grounded(ServerPlayer p) {
        if (p.onGround() || p.isInWater()) return true;
        if (p.isFallFlying()) return false;
        var w = p.level();
        net.minecraft.core.BlockPos b = p.blockPosition();
        for (int k = 1; k <= 2; k++) {
            net.minecraft.core.BlockPos q = b.below(k);
            if (!w.getBlockState(q).getCollisionShape(w, q).isEmpty()) return true;
        }
        return false;
    }

    /** 跟随第 n 队的兵过门看谁（§4.1）：第 n 队里从 world 出门、出门记录最新的那名成员；没有为 null */
    static UUID portalLead(String world, List<Member> members) {
        UUID best = null;
        long bt = Long.MIN_VALUE;
        for (Member m : members) {
            if (m.p() == null) continue;
            PortalFollow.Exit e = PortalFollow.exit(m.p().getUUID());
            if (e == null || !e.from().identifier().toString().equals(world) || e.tick() <= bt) continue;
            best = m.p().getUUID();
            bt = e.tick();
        }
        return best;
    }

    private UUID portalLead(MinecraftServer server, int n, String world) {
        return server == null ? null : portalLead(world, membersOf(server, n));
    }

    private static OrderView withFixed(OrderView v, CommandLayer.Leader fixed) {
        return new OrderView(v.anchor(), fixed, v.station(), v.gate(), v.scan(), v.attack(), v.leashAt(), v.leash(), v.seq(), v.counter(), v.tick(), v.leading(), v.primary());
    }

    public static CommandLayer.Leader leader(UUID id, Pt pt) {
        return pt == null ? null : new CommandLayer.Leader(id, pt.world(), pt.vec(), pt.yaw());
    }

    /**
     * 每兵自己的点作锚点时，站位就是这个点（再加空闲站位），不再加阵位偏移：把给命令层的固定锚点反向挪一个偏移，命令层算出的站位正好落在点上
     */
    static CommandLayer.Leader cancel(BotUnit u, CommandLayer.Leader a) {
        if (a == null) return null;
        Vec3 off = CommandLayer.followPoint(NullArmy.formation.kind, Vec3.ZERO, a.yaw(), u.command.slot(), u.command.homeAngle(), u.command.homeRadius());
        return new CommandLayer.Leader(a.id(), a.world(), a.pos().sub(off), a.yaw());
    }

    /** 常驻指令 o 下这名兵自己的点（SELF 锚点）；缺就按此刻位置补采。跟随我、巡逻、有点自由活动没有每兵的点，返回 null */
    private Pt point(String name, ServerPlayer p, Squad sq, UnitOrders.Order o, String world, Pts pts) {
        LeaderOrderSpec.Option oo = LeaderOrderSpec.get().order(o.type());
        if (oo == null) return null;
        boolean slots = LeaderOrderSpec.slots(oo);
        if (o.dest() != null) {
            if (!o.dest().world().equals(world)) return local(pts, p, world);
            if (slots) {
                if (pts.slot == null || !pts.slot.world().equals(world)) {
                    pts.slot = Pt.at(p, o.dest().yaw());
                    WorldState.markDirty();
                }
                return pts.slot;
            }
            return pts.freeAt;
        }
        if (o.route() != null || "leader".equals(oo.effect("anchor"))) return null;
        Map<String, Pt> m = slots ? pts.hold : pts.free;
        Pt cur = m.get(world);
        if (cur != null) return cur;
        cur = Pt.at(p, p.getYRot());
        m.put(world, cur);
        WorldState.markDirty();
        return cur;
    }

    private static Pt local(Pts pts, ServerPlayer p, String world) {
        Pt cur = pts.local.get(world);
        if (cur != null) return cur;
        cur = Pt.at(p, p.getYRot());
        pts.local.put(world, cur);
        return cur;
    }

    /** FormationSlots 的分组（同一组的兵分一套阵位编号，C13）：跟随我按跟的人分组；共用点 / 路线按那次分发的锚点；每兵自己的点各自一组 */
    UUID groupKey(BotUnit u, UUID following) {
        OrderView v = u.view;
        if (v.anchor() == OrderView.Anchor.LEADER || v.none() || v.fixed() == null) return following;
        if (v.anchor() == OrderView.Anchor.POINT || v.anchor() == OrderView.Anchor.ROUTE) return v.fixed().id();
        return u.id;
    }

    // ---------------- 分发函数调用的状态变化（§4.4 采点、§4.8 幂等、C3 回退） ----------------

    public static final class CommandSnapshot {
        private final List<Runnable> undo = new ArrayList<>();
        public CommandSnapshot(LeaderArmy army, List<Squad> selected, MinecraftServer server) {
            long next = army.nextId, attackTick = army.lastAttackTick;
            UUID attack = army.lastAttack; boolean player = army.lastAttackPlayer;
            undo.add(() -> { army.nextId = next; army.lastAttack = attack; army.lastAttackPlayer = player; army.lastAttackTick = attackTick; });
            Map<String, Pts> points = new LinkedHashMap<>();
            army.points.forEach((name, pts) -> points.put(name, pts.copy()));
            undo.add(() -> { army.points.clear(); army.points.putAll(points); });
            Map<Integer, java.util.Set<UUID>> primary = new java.util.TreeMap<>();
            army.primary.forEach((n, ids) -> primary.put(n, new java.util.LinkedHashSet<>(ids)));
            Map<UUID, String> names = new LinkedHashMap<>(army.primaryNames);
            undo.add(() -> {
                army.primary.clear(); army.primary.putAll(primary);
                army.primaryNames.clear(); army.primaryNames.putAll(names);
            });
            for (Squad sq : selected) {
                UnitOrders.State state = sq.state;
                int seq = sq.seq, wp = sq.wp, dir = sq.dir, stuck = sq.stuck, unseen = sq.unseen;
                boolean paused = sq.paused;
                undo.add(() -> { sq.state = state; sq.seq = seq; sq.wp = wp; sq.dir = dir; sq.stuck = stuck; sq.unseen = unseen; sq.paused = paused; });
                for (Member m : army.membersOf(server, sq.no)) {
                    Pts heard = m.u().heardPts;
                    undo.add(() -> m.u().heardPts = heard);
                }
            }
        }
        public void rollback() { for (Runnable action : undo) action.run(); }
    }

    /** 姿态：返回改了几个编队 */
    public int stance(List<Squad> sqs, String id) {
        int n = 0;
        for (Squad sq : sqs) {
            if (sq.state.stance().equals(id)) continue;
            sq.set(new UnitOrders.State(id, sq.state.order(), sq.state.temp()));
            n++;
        }
        return n;
    }

    /**
     * 常驻指令：没在攻击、指令相同（目的地、路线也相同）的编队不改、不重采；其余换成新指令（攻击中下常驻指令 = 攻击结束、不回退，C3），
     * 按 §4.4 在下令那一刻采点。同一条命令发给几队的目的地阵位共用一套编号（C13）。返回改了的编队
     */
    public List<Squad> order(MinecraftServer server, List<Squad> sqs, UnitOrders.Order given, long now) {
        List<Squad> changed = new ArrayList<>();
        for (Squad sq : sqs) if (sq.state.temp() != null || !sq.state.order().same(given)) changed.add(sq);
        if (changed.isEmpty()) return changed;
        // 锚点编号只在真的换了指令时才分配（同一条命令再发一次不改任何持久状态，§4.8）
        UnitOrders.Order o = given.anchor() > 0 ? given : given.withAnchor(id());
        for (Squad sq : changed) {
            sq.set(new UnitOrders.State(sq.state.stance(), o, null));
            sq.wp = 0;
            sq.dir = 1;
            sq.stuck = 0;
            sq.paused = false;
        }
        LeaderOrderSpec.Option oo = LeaderOrderSpec.get().order(o.type());
        boolean slots = LeaderOrderSpec.slots(oo);
        int index = 0;
        Map<String, Vec3> cells = slots && o.dest() != null ? holdCells(server, changed, o.dest()) : Map.of();
        for (Squad sq : changed) {
            for (Member m : membersOf(server, sq.no)) {
                Pts pts = pts(m.name());
                // 已在执行旧指令、还没听到这一条的兵：先留一份旧点，听到之前照旧用它（§4.5，审计 #6）
                if (m.u().orderHeard != null && m.u().heardSquad == sq.no && m.u().heardPts == null) m.u().heardPts = pts.copy();
                boolean act = m.active();
                // 上一条带目的地的指令留下的"在路上"不带进新指令（travel 现在落盘，不清会在下一次 travelTick 才变，改了持久状态）
                pts.travel = false;
                if (o.dest() != null || o.route() != null) {
                    pts.local.clear();
                    String dw = o.dest() != null ? o.dest().world() : o.route().world();
                    pts.slot = null;
                    pts.freeAt = null;
                    pts.travel = false;
                    if (!act) {
                        // 不在场 / 冻结的兵：点等出门那一 tick 补采，"到不了"计时从出门起算（审计 #5）
                        if (o.dest() != null) {
                            pts.travel = true;
                            pts.travelStart = -1;
                        }
                        continue;
                    }
                    if (!WorldScope.id(m.p()).equals(dw)) {
                        pts.local.put(WorldScope.id(m.p()), Pt.at(m.p(), m.p().getYRot()));
                        continue;
                    }
                    if (o.dest() != null) {
                        if (slots && cells.containsKey(m.name())) {
                            Vec3 at = cells.get(m.name());
                            pts.slot = new Pt(dw, at.x(), at.y(), at.z(), o.dest().yaw());
                            double gap = Double.POSITIVE_INFINITY;
                            for (Vec3 c : cells.values()) if (c != at) gap = Math.min(gap, Math.hypot(c.x() - at.x(), c.z() - at.z()));
                            pts.gapFor = pts.slot;
                            pts.gap = gap;
                        } else if (slots) {
                            Vec3 at = CommandLayer.followPoint(NullArmy.formation.kind, o.dest().vec(), o.dest().yaw(), index++, m.u().command.homeAngle(), 0);
                            pts.slot = new Pt(dw, at.x(), at.y(), at.z(), o.dest().yaw());
                        }
                        pts.travel = true;
                        pts.travelStart = now;
                    }
                } else if (!"leader".equals(oo.effect("anchor"))) {
                    Map<String, Pt> mp = slots ? pts.hold : pts.free;
                    mp.clear();
                    if (act) mp.put(WorldScope.id(m.p()), Pt.at(m.p(), m.p().getYRot()));
                }
            }
        }
        return changed;
    }

    /**
     * 驻扎带目的地的每兵站格（§4 驻扎，作者 10-31「多人队伍驻扎的话会拥挤」）：这条命令发给的几队里、在场且与目的地同维度的兵，各分目的地周围一个
     * 不同的可站安全格（NavGeometry.holdCells：漫水、落点检查、两两间距 ≥ 2.2）；按离目的地由近到远逐格给离它最近、还没分到的兵（少交叉）。
     * 目的地周围一格都站不了（悬空、全是危险格）返回空，照旧用阵位
     */
    private Map<String, Vec3> holdCells(MinecraftServer server, List<Squad> changed, Pt dest) {
        List<Member> ms = new ArrayList<>();
        for (Squad sq : changed) for (Member m : membersOf(server, sq.no)) if (m.active() && WorldScope.id(m.p()).equals(dest.world())) ms.add(m);
        Map<String, Vec3> out = new LinkedHashMap<>();
        // 没有在场成员时不碰 NullArmy（单元测试里没有服务器，NullArmy 的静态初始化要 Minecraft 类）
        if (ms.isEmpty() || !CommandLayer.homeFormation(NullArmy.formation.kind)) return out;
        List<Vec3> got = NavGeometry.holdCells(ms.get(0).p(), dest.x(), dest.y(), dest.z(), ms.size());
        if (got.isEmpty()) return out;
        List<Member> left = new ArrayList<>(ms);
        for (Vec3 c : got) {
            Member best = null;
            double bd = Double.POSITIVE_INFINITY;
            for (Member m : left) {
                double d = Math.hypot(m.p().getX() - c.x(), m.p().getZ() - c.z());
                if (d < bd) {
                    bd = d;
                    best = m;
                }
            }
            if (best == null) break;
            left.remove(best);
            out.put(best.name(), c);
        }
        return out;
    }

    public void attack(List<Squad> sqs, Entity t, long now, boolean highlight) {
        attack(sqs, t, now, highlight, "attack", Pt.at(t, t.getYRot()));
    }

    private void attack(List<Squad> sqs, Entity t, long now, boolean highlight, String source, Pt known) {
        long id = id();
        for (Squad sq : sqs) {
            UnitOrders.Temp cur = sq.state.temp();
            UnitOrders.Temp nt;
            if (cur != null && cur.type().equals(source) && cur.target().equals(t.getUUID())) nt = new UnitOrders.Temp(cur.type(), cur.id(), cur.target(), cur.name(), known, cur.fallback());
            else nt = new UnitOrders.Temp(source, id, t.getUUID(), t.getName().getString(), known, cur != null ? cur.fallback() : sq.state.order());
            sq.set(new UnitOrders.State(sq.state.stance(), sq.state.order(), nt));
            sq.unseen = 0;
        }
        lastAttack = t.getUUID();
        lastAttackPlayer = t instanceof Player;
        lastAttackTick = now;
        if (highlight) highlightAttack(t);
    }

    static void highlightAttack(Entity t) {
        if (t instanceof LivingEntity le)
            le.addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.GLOWING, GLOW, 0, false, false));
    }

    /** 攻击结束（§4.2 ①–④）：回到回退指令与它原来的点，不重采；回到巡逻时做一次战后重定位（C3） */
    public void revert(MinecraftServer server, Squad sq) {
        UnitOrders.Temp t = sq.state.temp();
        if (t == null) return;
        sq.set(new UnitOrders.State(sq.state.stance(), t.fallback(), null));
        if (t.fallback().route() != null) relocate(server, sq, t.fallback().route());
    }

    /** 兵看见了本编队的攻击目标（丢失计时用） */
    @Override public void sawAttack(int squad, long now) {
        if (squad >= 0 && squad < Squad.COUNT) squads[squad].sawTick = now;
    }

    /** 当前攻击是否还"活着"（C10 开门中心用）：有编队在攻击 id 这个目标 */
    public boolean attacking(UUID target) {
        for (Squad sq : squads) if (sq.state.temp() != null && sq.state.temp().target().equals(target)) return true;
        return false;
    }

    // ---------------- 每 tick：领袖、攻击、巡逻、到不了（§4.1–§4.3、C7、C9） ----------------

    /**
     * 每 tick（NullArmy.trackTotem 之后、兵决策之前）记下首领。没有在线首领时命令原样不动（作者 11-15「首领死了兵留下」「所有兵留下，
     * 保持最后的常驻命令」；design/army_model.md §2.1 总则 3）：原来「信物离手 600 tick 全军改自由活动、攻击丢弃、反击记录清空」的卸任取消，
     * 首领带着信物下线、信物掉在地上、放进箱子都是同一条规则。
     * 返回本 tick 是否刚好满 GRACE 没有在线首领：等首领再给一次输入才能结束的批次（隐身、珍珠、召来）在这一刻走各自的中断流程
     */
    public boolean tickLeader(UUID current, long now) {
        leader = current;
        if (current != null) {
            // 读档后第一次有领袖：卸任留下的系统退回整军回到跟随我（§4.13，作者 11-07），由 resume 在有 server 的地方做
            if (!hadLeader) resumePending = true;
            hadLeader = true;
            lastHeld = now;
            return false;
        }
        return hadLeader && now - lastHeld == GRACE;
    }

    /** 已经连续多少 tick 没有在线首领；有首领为 0。本次开服以来从没有过首领 = 一直没有（没有可等的人） */
    long leaderlessFor(long now) {
        return leader != null ? 0 : hadLeader ? now - lastHeld : Long.MAX_VALUE;
    }

    /** 没有在线首领已满 GRACE：等首领输入的批次不再等，中断归还装备（不满时只是暂停，有人捡起信物可以接着给那次输入） */
    public boolean leaderGone(long now) {
        return leaderlessFor(now) >= GRACE;
    }

    void tick(MinecraftServer server, long now) {
        List<Member>[] by = null;
        for (Squad sq : squads) {
            boolean atk = sq.state.temp() != null, patrol = !atk && sq.state.order().route() != null;
            if (!atk && !patrol) continue;
            if (by == null) by = bySquad(server);
            // 空编队：攻击只做"目标成了友军"那一查（丢失计时在没有在场成员时本来就暂停，C5），巡逻跳过
            if (atk) attackTick(server, sq, by[sq.no], now);
            else if (!by[sq.no].isEmpty()) patrolTick(server, sq, by[sq.no], sq.state.order().route(), now);
        }
        travelTick(server, now);
        followCheck();
        primaryTick(server, now);
    }

    // ---------------- 首要目标（stance_v3 §2；作者 11-07：真阵亡 / 下线即从集合里移除） ----------------

    /** 第 squad 队的首要目标（面板读；没有为空集） */
    public java.util.Set<UUID> primary(int squad) {
        java.util.Set<UUID> s = primary.get(squad);
        return s == null ? java.util.Set.of() : java.util.Collections.unmodifiableSet(s);
    }

    /** 首要目标的显示名：在线按现名，否则按设下时记的名字 */
    public String primaryName(MinecraftServer server, UUID id) {
        ServerPlayer q = server == null ? null : server.getPlayerList().getPlayer(id);
        return q != null ? q.getName().getString() : primaryNames.getOrDefault(id, id.toString());
    }

    /** 这几队的首要目标换成 ids（UUID → 名字，按给的顺序；空 = 清空）。不再在集合里的目标的进行中攻击结束（回移动命令）；返回改了几队 */
    public int primary(MinecraftServer server, List<Squad> sqs, Map<UUID, String> ids) {
        int n = 0;
        for (Squad sq : sqs) {
            java.util.Set<UUID> cur = primary.get(sq.no);
            if (ids.isEmpty() ? cur == null : cur != null && cur.equals(ids.keySet())) continue;
            if (ids.isEmpty()) primary.remove(sq.no);
            else primary.put(sq.no, new java.util.LinkedHashSet<>(ids.keySet()));
            UnitOrders.Temp t = sq.state.temp();
            if (t != null && t.primary() && !ids.containsKey(t.target())) revert(server, sq);
            n++;
        }
        primaryNames.putAll(ids);
        primaryNames.keySet().removeIf(id -> primary.values().stream().noneMatch(set -> set.contains(id)));
        return n;
    }

    /**
     * 玩家 id 真阵亡（不死图腾挡下的不算）或下线（作者 11-07）：从每支军队每个编队的首要目标里移除，正因它打着的攻击结束、回移动命令。返回是否有改动
     */
    public static boolean primaryGone(MinecraftServer server, UUID id, String why) {
        boolean any = false;
        for (LeaderArmy a : ARMIES.values()) {
            String name = a.primaryName(server, id);
            for (var it = a.primary.entrySet().iterator(); it.hasNext(); ) {
                var e = it.next();
                if (!e.getValue().remove(id)) continue;
                any = true;
                Squad sq = a.squads[e.getKey()];
                UnitOrders.Temp t = sq.state.temp();
                if (t != null && t.primary() && t.target().equals(id)) {
                    a.revert(server, sq);
                }
                if (server != null) a.tell(server, sq.label() + "：" + name + " " + why + "，已从首要目标里移除");
                if (e.getValue().isEmpty()) it.remove();
            }
            a.primaryNames.keySet().removeIf(k -> a.primary.values().stream().noneMatch(set -> set.contains(k)));
        }
        return any;
    }

    /** 能当首要目标去打的：在线、活着、不是创造 / 旁观、不是自己人 */
    public boolean legalPlayerTarget(MinecraftServer server, ServerPlayer q) {
        return canNamePrimary(server, null, q);
    }

    /** 信物刚换手时，归属扫描可能还没运行。提交和列头像都检查发令者此刻持有的信物。 */
    public boolean canNameEnemy(MinecraftServer server, ServerPlayer issuer, ServerPlayer q) {
        if (friend(server, q)) return false;
        if (issuer == null) return true;
        if (q == issuer || TeamCache.teammate(issuer, q)) return false;
        BotUnit unit = NullArmy.unitOf(q);
        return unit == null || unit.standalone() || !Tokens.carries(issuer, unit.faction());
    }

    public boolean canNamePrimary(MinecraftServer server, ServerPlayer issuer, ServerPlayer q) {
        return q != null && q.isAlive() && !q.isRemoved() && Relations.targetablePlayer(q) && canNameEnemy(server, issuer, q);
    }

    /**
     * 首要目标要不要发攻击指令去猎杀：只有跟随（锚点 = 首领 / 某队 / 某玩家，有跟随视距圈管着）；坚守原地、驻扎、巡逻、自由活动不发——攻击指令换掉移动命令、
     * 没有牵引区，等于把兵带出区（作者 11-08）。没认出的命令按出兵默认（跟随）
     */
    public static boolean huntsPrimary(LeaderOrderSpec.Option order) {
        return order == null || "leader".equals(order.effect("anchor"));
    }

    private void primaryTick(MinecraftServer server, long now) {
        if (primary.isEmpty()) return;
        List<Member>[] by = bySquad(server);
        for (var e : primary.entrySet()) {
            Squad sq = squads[e.getKey()];
            UnitOrders.Temp t = sq.state.temp();
            // 只有跟随的编队去猎杀（作者 11-08：首要目标只在牵引区里打）：坚守原地（脚不动，11-07）、驻扎 / 巡逻 / 自由活动（牵引区）不发攻击指令，
            // 首要目标照姿态门槛可打，够不够得着、出没出区由各自的移动命令管
            LeaderOrderSpec.Option so = LeaderOrderSpec.get().order(sq.state.standing().type());
            if (!huntsPrimary(so)) {
                if (t != null && t.primary()) revert(server, sq);
                continue;
            }
            if (t != null && !t.primary()) continue;
            ServerPlayer best = null;
            Pt bestKnown = null;
            double bd = Double.POSITIVE_INFINITY;
            boolean curOk = false;
            for (UUID id : e.getValue()) {
                ServerPlayer q = server.getPlayerList().getPlayer(id);
                if (!legalPlayerTarget(server, q)) continue;
                for (Member m : by[sq.no]) {
                    if (!m.active() || !WorldScope.same(m.p(), q)) continue;
                    boolean current = t != null && id.equals(t.target());
                    Vec3 observed = m.u().primaryObservation(m.p(), q);
                    Vec3 at = observed != null ? observed : current ? t.known().vec() : null;
                    if (!m.u().followCombat.withinFollowCircle(at)) continue;
                    if (current) curOk = true;
                    if (observed == null) continue;
                    double d = m.p().position().distanceToSqr(at.x(), at.y(), at.z());
                    if (d < bd) {
                        bd = d;
                        best = q;
                        bestKnown = new Pt(WorldScope.id(q), at.x(), at.y(), at.z(), 0);
                    }
                }
            }
            if (t != null) {
                if (curOk) continue;
                revert(server, sq);
            }
            if (best == null) continue;
            attack(List.of(sq), best, now, false, "primary", bestKnown);
        }
    }

    private void attackTick(MinecraftServer server, Squad sq, List<Member> members, long now) {
        UnitOrders.Temp t = sq.state.temp();
        Entity e = server.getPlayerList().getPlayer(t.target());
        if (e == null) e = EntityLookup.find(server, t.target());
        // ④ 目标成了友军（C9）
        if (e != null && (!TargetMode.permitsCombat(e) || friend(server, e))) {
            revert(server, sq);
            tell(server, t.name() + (TargetMode.permitsCombat(e) ? " 已是友军，攻击已取消" : " 已不能交战，攻击已取消"));
            return;
        }
        int active = 0;
        for (Member m : members) if (m.active()) active++;
        // ② 丢失：在场、未冻结的成员连续 lostAfter tick 没有任何一名看见；没有这样的成员时计时暂停（C5）
        if (active == 0) return;
        sq.unseen = sq.sawTick >= now - 1 ? 0 : sq.unseen + 1;
        if (sq.unseen >= LOST_AFTER && !ArmyBossFacts.current().locks().test(this, t.target())) {
            revert(server, sq);
            tell(server, sq.label() + "：" + LOST_AFTER / 20 + " 秒没人看见 " + t.name() + "，攻击结束（回到 " + LeaderOrderSpec.get().label(t.fallback().type()) + "）");
        }
    }

    /** 非玩家目标死亡或被丢弃（①）：攻击它的编队当 tick 结束 */
    public void targetGone(MinecraftServer server, UUID target, String name) {
        for (Squad sq : squads) {
            UnitOrders.Temp t = sq.state.temp();
            if (t == null || !t.target().equals(target)) continue;
            revert(server, sq);
            tell(server, sq.label() + "：" + name + " 已倒下，回到 " + LeaderOrderSpec.get().label(t.fallback().type()));
        }
    }

    /**
     * 攻击令不能指的自己人：本军和同归属人军队的兵、领袖本人、归属人、盟友，或与领袖同队。别的首领的兵不在内——原来这里把任何本模组的兵
     * 都算自己人，对另一名首领的兵下攻击令只会得到「不能攻击（自己人）」，首领开不了战（design/army_model.md §5.1）
     */
    public boolean friend(MinecraftServer server, Entity e) {
        if (e instanceof ServerPlayer sp) {
            BotUnit u = NullArmy.unitOf(sp);
            if (u != null && !u.standalone() && sameHolder(LeaderArmy.ofUnit(u))) return true;
        }
        if (enrolled(e)) return true;
        ServerPlayer l = leader == null ? null : server.getPlayerList().getPlayer(leader);
        return l != null && TeamCache.teammate(l, e);
    }

    /** 巡逻的有效成员：与路线同维度、在场、未冻结、已听到巡逻（锚点为路线）的成员 */
    private static List<Member> patrolMembers(List<Member> members, UnitOrders.Route r) {
        List<Member> out = new ArrayList<>();
        for (Member m : members)
            if (m.active() && WorldScope.id(m.p()).equals(r.world()) && m.u().view.anchor() == OrderView.Anchor.ROUTE) out.add(m);
        return out;
    }

    /** 测试：巡逻事件（编队号 + 事件 + 路点序号） */
    public static boolean logging;
    public static final List<String> EVENTS = new ArrayList<>();

    private static void event(Squad sq, String what) {
        if (logging) EVENTS.add(sq.no + " " + what + " " + sq.wp);
    }

    /**
     * 巡逻（§4.3）：每 tick 只发生一种事件，按先后判：①交战暂停（有效成员一半以上在交战）；②到点前进（不在交战的有效成员一半以上离自己的阵位
     * ≤ reachRadius）；③卡住跳点（不在暂停中累计 stuckAfter tick 没前进）。暂停结束（40 tick 内没有有效成员有目标）做一次战后重定位
     */
    private void patrolTick(MinecraftServer server, Squad sq, List<Member> members, UnitOrders.Route r, long now) {
        List<Member> eff = patrolMembers(members, r);
        if (eff.isEmpty()) return;
        int engaged = 0;
        for (Member m : eff) if (m.u().engagedTarget() != null) engaged++;
        if (engaged * 2 > eff.size()) {
            sq.paused = true;
            sq.lastEngaged = now;
            return;
        }
        if (sq.paused) {
            if (engaged > 0) sq.lastEngaged = now;
            if (now - sq.lastEngaged < PAUSE_QUIET) return;
            sq.paused = false;
            relocate(server, sq, r);
            event(sq, "relocate");
            return;
        }
        Vec3 waypoint = r.pts().get(Math.floorMod(sq.wp, r.pts().size())).vec();
        int calm = 0, near = 0;
        for (Member m : eff) {
            if (m.u().engagedTarget() != null) continue;
            calm++;
            var anchor = m.u().view.fixed();
            if (anchor == null || !waypoint.equals(anchor.pos())) continue;
            CommandLayer.Order o = m.u().order();
            if (o != null && o.mode() == CommandLayer.Mode.FOLLOW && o.dest() != null
                    && CommandLayer.patrolReached(new Vec3(m.p().getX(), m.p().getY(), m.p().getZ()), o.dest())) near++;
        }
        if (calm > 0 && near * 2 > calm) {
            advance(sq, r);
            event(sq, "reach");
            return;
        }
        if (++sq.stuck >= STUCK_AFTER) {
            advance(sq, r);
            event(sq, "skip");
        }
    }

    private static void advance(Squad sq, UnitOrders.Route r) {
        int[] n = r.next(sq.wp, sq.dir);
        sq.wp = n[0];
        sq.dir = n[1];
        sq.stuck = 0;
    }

    /** 战后重定位：当前路点改为离编队中心最近的路点，方向不变，卡住计时清零 */
    void relocate(MinecraftServer server, Squad sq, UnitOrders.Route r) {
        double x = 0, y = 0, z = 0;
        int n = 0;
        for (Member m : membersOf(server, sq.no))
            if (m.active() && WorldScope.id(m.p()).equals(r.world())) {
                x += m.p().getX();
                y += m.p().getY();
                z += m.p().getZ();
                n++;
            }
        sq.stuck = 0;
        if (n == 0) return;
        x /= n;
        y /= n;
        z /= n;
        int best = sq.wp;
        double bd = Double.MAX_VALUE;
        for (int i = 0; i < r.pts().size(); i++) {
            Pt p = r.pts().get(i);
            double d = (p.x() - x) * (p.x() - x) + (p.y() - y) * (p.y() - y) + (p.z() - z) * (p.z() - z);
            if (d < bd) {
                bd = d;
                best = i;
            }
        }
        sq.wp = best;
    }

    /** 驻扎 / 自由活动带目的地：travel.timeout 内没走到自己的点，就在原地驻扎（中心改为此刻位置）；一个编队一次命令只通知一次（§4.1） */
    private void travelTick(MinecraftServer server, long now) {
        int[] stuck = new int[Squad.COUNT];
        for (Map.Entry<String, BotUnit> e : NullArmy.units().entrySet()) {
            Pts pts = points.get(e.getKey());
            if (pts == null || !pts.travel || LeaderArmy.ofUnit(e.getValue()) != this) continue;
            BotUnit u = e.getValue();
            ServerPlayer p = server.getPlayerList().getPlayer(u.id);
            int no = squadOf(e.getKey());
            Squad sq = squads[no];
            UnitOrders.Order o = sq.state.standing();
            // 计时从下令那一刻起（同一条命令的兵同时到期）；不在场、冻结的兵不计时；读档后 / 冻结时收到的从第一次在场起算
            if (p == null || u.command.held() || sq.state.temp() != null) {
                pts.travelStart = now;
                continue;
            }
            if (pts.travelStart < 0) pts.travelStart = now;
            if (o.dest() == null) {
                pts.travel = false;
                continue;
            }
            boolean slots = LeaderOrderSpec.slots(LeaderOrderSpec.get().order(o.type()));
            Pt goal = slots ? pts.slot : o.dest();
            if (goal == null || !goal.world().equals(WorldScope.id(p))) {
                pts.travel = false;
                continue;
            }
            if (goal.dist(p) <= (slots ? HOLD_ARRIVE : FREE_ARRIVE)) {
                pts.travel = false;
                continue;
            }
            if (now - pts.travelStart < TRAVEL_TIMEOUT) continue;
            Pt here = Pt.at(p, goal.yaw());
            if (slots) {
                // 原地驻扎也站在过得了落点检查的格上（§4.12）：此刻位置在台边 / 半截台阶上时换成连着的最近安全格
                List<Vec3> safe = NavGeometry.holdCells(p, p.getX(), p.getY(), p.getZ(), 1);
                // 脚心那列底下是空的（踩在台阶 / 台边的半格上）就从身体压着的四角列再找，免得退回半空的原始位置（11-01 R3 台阶边站 500 tick）
                double w = p.getBbWidth() / 2 - 0.01;
                for (int k = 0; k < 4 && safe.isEmpty(); k++)
                    safe = NavGeometry.holdCells(p, p.getX() + (k % 2 == 0 ? -w : w), p.getY(), p.getZ() + (k < 2 ? -w : w), 1);
                if (!safe.isEmpty()) here = new Pt(here.world(), safe.get(0).x(), safe.get(0).y(), safe.get(0).z(), here.yaw());
            }
            if (slots) pts.slot = here;
            else pts.freeAt = here;
            pts.travel = false;
            stuck[no]++;
        }
        for (int i = 0; i < Squad.COUNT; i++) {
            if (stuck[i] == 0 || squads[i].unreachSeq == squads[i].seq) continue;
            squads[i].unreachSeq = squads[i].seq;
            tell(server, squads[i].spaced() + "到不了（" + stuck[i] + " 人在原地驻扎）");
            WorldState.markDirty();
        }
    }

    /** 给这支军队的领袖发动作栏提示（不在线就不发） */
    public void tell(MinecraftServer server, String text) {
        ServerPlayer l = leader == null ? null : server.getPlayerList().getPlayer(leader);
        LeaderNotify.actionBar(l, text);
    }

    // ---------------- 落盘（§8） ----------------

    public JsonObject json() {
        JsonObject o = new JsonObject();
        JsonArray sq = new JsonArray();
        for (Squad s : squads) sq.add(s.json());
        o.add("squads", sq);
        JsonObject mem = new JsonObject();
        for (Map.Entry<String, Integer> e : members.entrySet()) mem.addProperty(e.getKey(), e.getValue());
        o.add("members", mem);
        if (!allies.isEmpty()) {
            JsonArray al = new JsonArray();
            for (UUID id : allies) al.add(id.toString());
            o.add("allies", al);
        }
        if (!hostile.isEmpty()) {
            JsonArray h = new JsonArray();
            for (String id : hostile) h.add(id);
            o.add("hostile", h);
        }
        if (era != null) o.addProperty("era", era);
        if (represented != null) o.add("representedArmy", represented.save());
        JsonObject et = new JsonObject();
        enemyTeams.forEach((t, l) -> et.addProperty(t, l.key()));
        o.add("enemyTeams", et);
        if (!enemyPlayers.isEmpty()) {
            JsonObject ep = new JsonObject();
            enemyPlayers.forEach((id, l) -> {
                JsonObject row = new JsonObject();
                row.addProperty("level", l.key());
                if (enemyPlayerNames.containsKey(id)) row.addProperty("name", enemyPlayerNames.get(id));
                ep.add(id.toString(), row);
            });
            o.add("enemyPlayers", ep);
        }
        JsonObject pts = new JsonObject();
        for (Map.Entry<String, Pts> e : points.entrySet()) {
            JsonObject q = new JsonObject();
            Pts p = e.getValue();
            putMap(q, "hold", p.hold);
            putMap(q, "free", p.free);
            putMap(q, "local", p.local);
            if (p.slot != null) q.add("slot", p.slot.json());
            if (p.freeAt != null) q.add("freeAt", p.freeAt.json());
            if (p.travel) q.addProperty("travel", true);
            pts.add(e.getKey(), q);
        }
        o.add("points", pts);
        o.addProperty("nextId", nextId);
        if (parent != null) o.addProperty("parent", parent);
        o.addProperty(SettingKey.IDLEFILL.save, idlefill);
        if (automation) o.addProperty(SettingKey.AUTOMATION.save, true);
        if (gateDest != null) o.add("gateDest", gateDest.json());
        if (!roleSkills.isEmpty()) {
            JsonArray rs = new JsonArray();
            for (String k : roleSkills) rs.add(k);
            o.add(SettingKey.ROLE_SKILL.save, rs);
        }
        o.addProperty(SettingKey.TERRAIN.save, terrain);
        if (!squadTerrain.isEmpty()) {
            JsonObject st = new JsonObject();
            for (var e : squadTerrain.entrySet()) st.addProperty(String.valueOf(e.getKey()), e.getValue());
            o.add(SQUAD_TERRAIN, st);
        }
        for (String key : List.of(SQUAD_DIG, SQUAD_PLACE)) {
            Map<Integer, Boolean> table = key.equals(SQUAD_DIG) ? squadDig : squadPlace;
            if (!table.isEmpty()) {
                JsonObject values = new JsonObject();
                table.forEach((n, allowed) -> values.addProperty(String.valueOf(n), allowed));
                o.add(key, values);
            }
        }
        JsonObject cer = new JsonObject();
        for (int n = 0; n < ceremonies.length; n++) if (!ceremonies[n].equals(Ceremony.DEFAULT)) cer.add(String.valueOf(n), ceremonies[n].json());
        o.add("ceremonies", cer);
        JsonObject eq = new JsonObject();
        for (int n = 0; n < equips.length; n++) if (!equips[n].equals(Ceremony.Equip.DEFAULT)) eq.add(String.valueOf(n), equips[n].json());
        o.add("equips", eq);
        o.add(SettingKey.BLOCK.save, blockPreference.json());
        if (!squadBlocks.isEmpty()) o.add(SQUAD_BLOCKS, BlockPreference.tableJson(squadBlocks));
        if (!activeTargets.isEmpty()) {
            JsonArray targets = new JsonArray();
            for (String id : activeTargets) targets.add(id);
            o.add("activeTargets", targets);
        }
        if (!primary.isEmpty()) {
            JsonObject pr = new JsonObject(), names = new JsonObject();
            for (var e : primary.entrySet()) {
                JsonArray ids = new JsonArray();
                for (UUID id : e.getValue()) {
                    ids.add(id.toString());
                    if (primaryNames.containsKey(id)) names.addProperty(id.toString(), primaryNames.get(id));
                }
                pr.add(String.valueOf(e.getKey()), ids);
            }
            o.add("primary", pr);
            o.add("primaryNames", names);
        }
        if (!placed.isEmpty()) {
            JsonArray pl = new JsonArray();
            for (String n : placed) pl.add(n);
            o.add("placed", pl);
        }
        return o;
    }

    private static void putMap(JsonObject q, String k, Map<String, Pt> m) {
        if (m.isEmpty()) return;
        JsonObject o = new JsonObject();
        for (Map.Entry<String, Pt> e : m.entrySet()) o.add(e.getKey(), e.getValue().json());
        q.add(k, o);
    }

    private static void readMap(JsonObject q, String k, Map<String, Pt> m) {
        if (q.has(k)) for (Map.Entry<String, JsonElement> e : q.getAsJsonObject(k).entrySet()) {
            Pt p = Pt.of(e.getValue(), "leaderOrders.points." + k);
            if (p != null) m.put(e.getKey(), p);
        }
    }

    public static final String CEASEFIRE = "ceasefire";

    /**
     * 这名兵编队的按键与朝向（stance_v3：设了一直生效，没有「开着」这一说）：只属于一支军队时为所在编队的那一份，否则默认。
     * 不在军队里或同名出现在几支军队里都是默认
     */
    static Ceremony ceremonyFor(String name) {
        String key = name.toLowerCase(Locale.ROOT);
        LeaderArmy owner = owner(key);
        return owner == null ? Ceremony.DEFAULT : owner.ceremony(owner.members.get(key));
    }

    private static LeaderArmy owner(String key) {
        LeaderArmy owner = null;
        for (LeaderArmy army : ARMIES.values()) if (army.members.containsKey(key)) {
            if (owner != null) return null;
            owner = army;
        }
        return owner;
    }

    public void read(JsonObject o) {
        for (Squad s : squads) {
            s.reset();
            s.seq = 0;
        }
        members.clear();
        allies.clear();
        if (o.get("allies") instanceof JsonArray al) for (JsonElement id : al) try {
            allies.add(UUID.fromString(id.getAsString()));
        } catch (RuntimeException bad) {
            ModLog.dataFailure("leaderArmies." + faction + ".allies", bad);
        }
        hostile.clear();
        if (o.get("hostile") instanceof JsonArray h) for (JsonElement id : h) if (id.isJsonPrimitive()) hostile.add(id.getAsString());
        readEnemies(o);
        hostileChanged();
        era = !ROOT_KEYED.equals(faction) && o.get("era") instanceof com.google.gson.JsonPrimitive saved && saved.isString() ? saved.getAsString() : null;
        represented = o.get("representedArmy") instanceof JsonObject role ? ArmySkills.read(role) : null;
        points.clear();
        placed.clear();
        idlefill = true;
        automation = false;
        var dest = o.has("gateDest") ? io.github.noncontextual.playerecho.deploy.GateRoute.read(o.get("gateDest")) : null;
        gateDest = dest == null || dest.kind() == io.github.noncontextual.playerecho.deploy.GateRoute.Kind.RANDOM ? null : dest;
        roleSkills.clear();
        if (o.get(SettingKey.ROLE_SKILL.save) instanceof JsonArray rs) for (JsonElement k : rs)
            if (k instanceof com.google.gson.JsonPrimitive kp && kp.isString() && RoleSkills.known(kp.getAsString())) roleSkills.add(kp.getAsString());
        terrain = !o.has(SettingKey.TERRAIN.save) || o.get(SettingKey.TERRAIN.save).getAsBoolean();
        squadTerrain.clear();
        squadTerrain.putAll(readTerrainTable(o.get(SQUAD_TERRAIN), SQUAD_TERRAIN));
        squadDig.clear(); squadDig.putAll(readTerrainTable(o.get(SQUAD_DIG), SQUAD_DIG));
        squadPlace.clear(); squadPlace.putAll(readTerrainTable(o.get(SQUAD_PLACE), SQUAD_PLACE));
        java.util.Arrays.fill(ceremonies, Ceremony.DEFAULT);
        if (o.get("ceremonies") instanceof JsonObject all) for (var e : all.entrySet()) try {
            int n = Integer.parseInt(e.getKey());
            if (n >= 0 && n < ceremonies.length) ceremonies[n] = Ceremony.read(e.getValue());
        } catch (RuntimeException bad) {
            ModLog.dataFailure("leaderArmies." + faction + ".ceremonies", bad);
        }
        java.util.Arrays.fill(equips, Ceremony.Equip.DEFAULT);
        if (o.get("equips") instanceof JsonObject eqs) for (var e : eqs.entrySet()) try {
            int n = Integer.parseInt(e.getKey());
            if (n >= 0 && n < equips.length && e.getValue() instanceof JsonObject row && EQUIP_ITEM_KEYS.containsAll(row.keySet()))
                equips[n] = Ceremony.Equip.read(row);
        } catch (NumberFormatException bad) {
            ModLog.dataFailure("leaderArmies." + faction + ".equips", bad);
        }
        blockPreference = BlockPreference.read(o.get(SettingKey.BLOCK.save));
        squadBlocks.clear();
        squadBlocks.putAll(BlockPreference.readTable(o.get(SQUAD_BLOCKS), Squad.COUNT));
        activeTargets.clear();
        counter.reset();
        leaderTargets.reset();
        readPrimary(o, primary, primaryNames);
        JsonArray sq = o.get("squads") instanceof JsonArray rows ? rows : new JsonArray();
        for (int i = 0; i < Math.min(sq.size(), Squad.COUNT); i++) if (sq.get(i).isJsonObject()) squads[i].read(sq.get(i).getAsJsonObject());
        if (o.has("members")) for (Map.Entry<String, JsonElement> e : o.getAsJsonObject("members").entrySet()) {
            int n = e.getValue().getAsInt();
            if (n >= 0 && n < Squad.COUNT) members.put(e.getKey(), n);
        }
        if (o.has("points")) for (Map.Entry<String, JsonElement> e : o.getAsJsonObject("points").entrySet()) {
            JsonObject q = e.getValue().getAsJsonObject();
            Pts p = new Pts();
            readMap(q, "hold", p.hold);
            readMap(q, "free", p.free);
            readMap(q, "local", p.local);
            p.slot = Pt.of(q.get("slot"), "leaderOrders.points.slot");
            p.freeAt = Pt.of(q.get("freeAt"), "leaderOrders.points.freeAt");
            p.travel = q.has("travel") && q.get("travel").getAsBoolean();
            points.put(e.getKey(), p);
        }
        nextId = o.has("nextId") ? o.get("nextId").getAsLong() : 1;
        parent = o.get("parent") instanceof com.google.gson.JsonPrimitive up && up.isString() ? up.getAsString() : null;
        epoch++;
        idlefill = !o.has(SettingKey.IDLEFILL.save) || o.get(SettingKey.IDLEFILL.save).getAsBoolean();
        automation = o.get(SettingKey.AUTOMATION.save) instanceof com.google.gson.JsonPrimitive auto && auto.isBoolean() && auto.getAsBoolean();
        if (o.get("activeTargets") instanceof JsonArray targets) for (var target : targets)
            if (target instanceof com.google.gson.JsonPrimitive p && p.isString() && p.getAsString().matches("[a-z0-9_.-]+:[a-z0-9_./-]+"))
                activeTargets.add(p.getAsString());
        placed.clear();
        if (o.get("placed") instanceof JsonArray pl) for (JsonElement e : pl) if (members.get(e.getAsString()) instanceof Integer n && Squad.isPool(n)) placed.add(e.getAsString());
    }

    /** 首要目标（stance_v3 §6 primary）：编队号 → [UUID…]，坏项跳过 */
    static void readPrimary(JsonObject o, Map<Integer, java.util.Set<UUID>> out, Map<UUID, String> names) {
        out.clear();
        names.clear();
        if (!(o.get("primary") instanceof JsonObject pr)) return;
        for (var e : pr.entrySet()) {
            int n;
            try {
                n = Integer.parseInt(e.getKey());
            } catch (NumberFormatException bad) {
                ModLog.dataFailure("primary", bad);
                continue;
            }
            if (n < 0 || n >= Squad.COUNT || !(e.getValue() instanceof JsonArray ids)) continue;
            java.util.Set<UUID> set = new java.util.LinkedHashSet<>();
            for (JsonElement id : ids) if (id instanceof com.google.gson.JsonPrimitive p && p.isString()) try {
                set.add(UUID.fromString(p.getAsString()));
            } catch (IllegalArgumentException bad) {
                ModLog.dataFailure("primary." + n, bad);
            }
            if (!set.isEmpty()) out.put(n, set);
        }
        if (o.get("primaryNames") instanceof JsonObject nm) for (var e : nm.entrySet()) try {
            UUID id = UUID.fromString(e.getKey());
            if (e.getValue() instanceof com.google.gson.JsonPrimitive p && p.isString()) names.put(id, p.getAsString());
        } catch (IllegalArgumentException bad) {
            ModLog.dataFailure("primaryNames", bad);
        }
    }

    public static void load(JsonObject root) {
        ARMIES.clear();
        ORDERED = null;
        epoch++;
        anyHostile = false;
        if (root.has(KEY) && root.get(KEY).isJsonObject())
            for (Map.Entry<String, JsonElement> e : root.getAsJsonObject(KEY).entrySet())
                if (e.getValue().isJsonObject()) {
                    try {
                        of(e.getKey()).read(e.getValue().getAsJsonObject());
                    } catch (RuntimeException ex) {
                        // 存档里这支军队的数据坏了：丢掉它（编队回默认指令），不让整个存档读取失败
                        ModLog.dataFailure("leaderArmies." + e.getKey(), ex);
                        ARMIES.remove(e.getKey());
                        ORDERED = null;
        epoch++;
                    }
                }
    }

    public static void store(JsonObject root) {
        JsonObject o = new JsonObject();
        for (LeaderArmy a : ARMIES.values()) if (!FactionDefs.soloArmy(a.faction)) o.add(a.faction, a.json());
        root.add(KEY, o);
    }

    /** 存盘失败、内存改回之后把 leaderOrders 按内存重写一遍（别的类不直接碰 WorldState.root()，AG1128 R9 S-T6） */
    public static void resync() {
        store(WorldState.root());
    }

    private void readEnemies(JsonObject o) {
        enemyTeams.clear();
        enemyPlayers.clear();
        enemyPlayerNames.clear();
        if (o.get("enemyTeams") instanceof JsonObject et) {
            for (var e : et.entrySet()) if (e.getValue().isJsonPrimitive() && Hostility.Level.parse(e.getValue().getAsString()) instanceof Hostility.Level l && l != Hostility.Level.NEUTRAL)
                enemyTeams.put(e.getKey(), l);
        }
        if (o.get("enemyPlayers") instanceof JsonObject ep) for (var e : ep.entrySet()) try {
            if (!(e.getValue() instanceof JsonObject row) || !(Hostility.Level.parse(row.get("level").getAsString()) instanceof Hostility.Level l) || l == Hostility.Level.NEUTRAL) continue;
            UUID id = UUID.fromString(e.getKey());
            enemyPlayers.put(id, l);
            if (row.get("name") instanceof com.google.gson.JsonPrimitive n) enemyPlayerNames.put(id, n.getAsString());
        } catch (RuntimeException bad) {
            ModLog.dataFailure("leaderArmies." + faction + ".enemyPlayers", bad);
        }
    }

    public static void reconfigure(JsonObject root) {
        if(!(root.get(KEY) instanceof JsonObject all))return;
        for(var entry:all.entrySet()) {
            if(!(entry.getValue() instanceof JsonObject data))continue;
            LeaderArmy parsed=new LeaderArmy(entry.getKey());
            parsed.read(data);
            LeaderArmy current=of(entry.getKey());
            current.terrain=parsed.terrain;current.idlefill=parsed.idlefill;current.automation=parsed.automation;
            current.squadTerrain.clear();current.squadTerrain.putAll(parsed.squadTerrain);
            current.squadDig.clear();current.squadDig.putAll(parsed.squadDig);
            current.squadPlace.clear();current.squadPlace.putAll(parsed.squadPlace);
            current.blockPreference=parsed.blockPreference;
            current.squadBlocks.clear();current.squadBlocks.putAll(parsed.squadBlocks);
            current.ceremonies(parsed.ceremonies);
            System.arraycopy(parsed.equips, 0, current.equips, 0, current.equips.length);
            current.activeTargets.clear();current.activeTargets.addAll(parsed.activeTargets);
            current.enemyTeams.clear();current.enemyTeams.putAll(parsed.enemyTeams);
            current.primary.clear();current.primary.putAll(parsed.primary);
            current.primaryNames.clear();current.primaryNames.putAll(parsed.primaryNames);
            for(int i=0;i<current.squads.length;i++) {
                Squad squad=current.squads[i];
                squad.state=new UnitOrders.State(parsed.squads[i].state.stance(),squad.state.order(),squad.state.temp());
                squad.template=parsed.squads[i].template;
            }
        }
    }

}
