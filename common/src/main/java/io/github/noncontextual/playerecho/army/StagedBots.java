package io.github.noncontextual.playerecho.army;

import io.github.noncontextual.playerecho.unit.Placement;
import io.github.noncontextual.playerecho.deploy.DeploymentReservations;
import io.github.noncontextual.playerecho.deploy.GenerationCommit;
import io.github.noncontextual.playerecho.deploy.Staging;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.unit.UnitSpec;
import io.github.noncontextual.playerecho.kits.FactionDefs;
import io.github.noncontextual.playerecho.world.ManagedProfile;
import net.minecraft.server.MinecraftServer;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** 待命区里的 Bot：数量、归属、改派 */
public final class StagedBots {
    private StagedBots() {}

    /** 这支军队这些编队里的待命兵（在场的、等上线的）。下面几个按编队号数等上线的兵的函数同理：编队号是各军共用的整数，都要按军队筛 */
    public static java.util.Set<String> stagedIn(LeaderArmy army, java.util.Set<Integer> squads) {
        java.util.Set<String> names = new java.util.LinkedHashSet<>();
        for (var e : NullArmy.UNITS.entrySet()) if (!e.getValue().standalone() && LeaderArmy.ofUnit(e.getValue()) == army && e.getValue().command.held()
                && army.members.containsKey(e.getKey()) && squads.contains(army.squadOf(e.getKey()))) names.add(e.getKey());
        for (var e : BotSpawning.PENDING.entrySet()) if (e.getValue().army() == army && e.getValue().staged() && squads.contains(e.getValue().squad()[0])) names.add(e.getKey());
        return names;
    }

    /** 这支军队等在家族 family 的兵种池里的待命兵 */
    public static List<String> pendingIdle(LeaderArmy army, String family) {
        String f = Squad.family(family);
        return BotSpawning.PENDING.entrySet().stream().filter(e -> e.getValue().army() == army && e.getValue().staged() && e.getValue().spec().placement().troop()
                && f.equals(Squad.family(e.getValue().bot()))
                && e.getValue().squad()[0] == Squad.troopPool(army.faction, e.getValue().bot()) && !DeploymentReservations.reserved(e.getKey())).map(Map.Entry::getKey).sorted().toList();
    }

    /**
     * 命令里的兵种写法 → 这支军队的兵种 Bot：Bot 引用原样；兵种键（soldier、wraith_spear……）按军队池表的家族
     * troop:&lt;军队&gt;_&lt;键&gt; 找代表 Bot；找不到为 null
     */
    public static String troopBot(String faction, String token) {
        if (token == null) return null;
        if (token.contains(":")) return Players.entries(null).bot(token) != null ? token : null;
        var preset = LeaderArmy.byId(faction) == null ? FactionDefs.leader(faction, null) : LeaderArmy.byId(faction).preset();
        for (String family : Squad.families(faction))
            if (family.endsWith("_" + token) || family.equals(io.github.noncontextual.playerecho.kits.KitIds.TROOP + token)) {
                for (String bot : preset.troops()) if (family.equals(Squad.family(bot))) return bot;
                return Squad.familyBot(family);
            }
        return null;
    }

    static int movePending(LeaderArmy army, int source, int target) {
        int moved = 0;
        for (var entry : BotSpawning.PENDING.entrySet()) {
            BotSpawning.Pending pending = entry.getValue();
            if (pending.army() != army || pending.squad()[0] != source) continue;
            int to = target < 0 ? Squad.homePool(entry.getKey(), army.faction, pending.bot()) : target;
            pending.squad()[0] = to;
            if (army.members.containsKey(entry.getKey())) army.join(entry.getKey(), to);
            moved++;
        }
        return moved;
    }

    public static Map<String, GenerationCommit.Member> generationMembers() {
        Map<String, GenerationCommit.Member> members = new LinkedHashMap<>();
        NullArmy.UNITS.forEach((name, unit) -> {
            if (!unit.standalone()) members.put(name, new GenerationCommit.Member(unit.incarnation, LeaderArmy.ofUnit(unit).squadOf(name)));
        });
        BotSpawning.PENDING.forEach((name, pending) -> {
            if (!pending.spec().placement().standalone()) members.put(name, new GenerationCommit.Member(pending.life(), pending.squad()[0]));
        });
        return members;
    }

    public static String life(String name) {
        String key = name.toLowerCase(Locale.ROOT);
        BotUnit unit = NullArmy.UNITS.get(key);
        BotSpawning.Pending pending = BotSpawning.PENDING.get(key);
        return unit != null ? unit.incarnation : pending != null ? pending.life() : null;
    }

    /** 这个名字正以待命身份等待上线（Staging.noChunkTickets：上线那一刻还没挂待命标签） */
    public static boolean stagedPending(String name) {
        if (BotSpawning.PENDING.isEmpty()) return false;
        BotSpawning.Pending pending = BotSpawning.PENDING.get(name.toLowerCase(Locale.ROOT));
        return pending != null && pending.staged();
    }

    // QUIETJOIN1213
    static UUID joinRecipient(String name) {
        BotSpawning.Pending p = BotSpawning.PENDING.get(name.toLowerCase(Locale.ROOT));
        return p == null ? null : recipient(p);
    }

    static UUID recipient(BotSpawning.Pending p) {
        return p.owner() != null ? p.owner() : p.army() == null ? null : p.army().leader;
    }

    /** QUIETJOIN1213：报给 recipient 的、除 except 外还没上线的 Bot 数 */
    static int joinsLeft(MinecraftServer server, UUID recipient, String except) {
        int n = 0;
        for (var e : BotSpawning.PENDING.entrySet())
            if (!e.getKey().equalsIgnoreCase(except) && recipient.equals(recipient(e.getValue())) && BotProfiles.online(server, e.getKey()) == null) n++;
        return n;
    }

    public static String pendingLife(String name) {
        BotSpawning.Pending pending = BotSpawning.PENDING.get(name.toLowerCase(Locale.ROOT));
        return pending == null ? null : pending.life();
    }

    static int pendingPool(String name) {
        BotSpawning.Pending p = BotSpawning.PENDING.get(name.toLowerCase(Locale.ROOT));
        return p == null ? Squad.SPECIAL : Squad.homePool(name, p.army().faction, p.bot());
    }

    /** 这支军队等待上线、会从门里出的待命兵；squads 不为 null 时只算这些编队的（地狱门出兵按编队，design/panel_rules.md 守则 5）。army = null 不按军队筛 */
    public static int gatePending(LeaderArmy army, java.util.Set<Integer> squads) {
        return (int) BotSpawning.PENDING.entrySet().stream().filter(e -> e.getValue().staged() && (army == null || e.getValue().army() == army)
                && (!e.getValue().spec().placement().standalone()) && !DeploymentReservations.reserved(e.getKey())
                && (squads == null || squads.contains(e.getValue().squad()[0]))).count();
    }

    /** 这个名字（在场兵或等待上线的待命兵）在不在这支军队的这些编队里；squads 为 null = 不筛 */
    static boolean inSquads(LeaderArmy army, String name, java.util.Set<Integer> squads) {
        if (squads == null) return true;
        Boolean member = army.memberIn(name, squads);
        if (member != null) return member;
        BotSpawning.Pending p = BotSpawning.PENDING.get(name.toLowerCase(Locale.ROOT));
        return p != null && p.army() == army && squads.contains(p.squad()[0]);
    }

    /** 等待上线的兵生成时的 Bot；不是这支军队的、或还没落队为 null */
    static String pendingBot(LeaderArmy army, String name) {
        BotSpawning.Pending p = BotSpawning.PENDING.get(name.toLowerCase(Locale.ROOT));
        return p == null || p.army() != army || p.squad()[0] < 0 ? null : p.bot();
    }

    public static int stagedCount() {
        int n = stagedPending();
        for (BotUnit u : NullArmy.UNITS.values()) if (!u.standalone() && u.command.held()) n++;
        return n;
    }

    /** 已预定、还没上线的兵：编队号 → 按兵种的数，人物写进人物位（编成快照 Roster 用，squad_templates §5.1 的"已预定进这一队"） */
    static void pendingInto(LeaderArmy army, SquadTemplates.Roster r) {
        for (BotSpawning.Pending p : BotSpawning.PENDING.values()) {
            int sq = p.squad()[0];
            if (p.army() != army || sq < 0 || sq >= Squad.COUNT) continue;
            r.add(sq, p.bot(), p.life(), p.spec().placement());
            if (p.spec().placement().account() != null) r.pendingPerson.add(p.spec().placement().account());
        }
    }

    /** 改一名正在上线的人物的预定编队（补兵分配未编队里的人物，§5.3）；没有这名返回 false */
    static boolean retarget(String name, int squad) {
        BotSpawning.Pending p = BotSpawning.PENDING.get(name.toLowerCase(Locale.ROOT));
        if (p == null || p.squad()[0] < 0) return false;
        p.squad()[0] = squad;
        return true;
    }

    /** BotProfiles.profile admission only; skin, UUID prefixes and a person's name alone confer no managed status. */
    public static boolean managesProfile(com.mojang.authlib.GameProfile profile) {
        String name=ManagedProfile.familyName(profile).toLowerCase(Locale.ROOT);
        BotUnit unit=NullArmy.UNITS.get(name);
        return unit!=null&&unit.id.equals(profile.id()) || BotSpawning.PENDING.containsKey(name) && BotSpawning.PENDING.get(name).birth().actor().equals(profile.id());
    }

    public static Placement placement(String name) {
        String key=name.toLowerCase(Locale.ROOT);
        var unit=NullArmy.UNITS.get(key);
        var pending=BotSpawning.PENDING.get(key);
        UnitSpec spec=unit!=null ? unit.spec : pending==null ? null : pending.spec();
        return spec == null ? null : spec.placement();
    }

    /** 这个名字现在（在场或排队上线）属于哪支军队；都不是为 null */
    public static LeaderArmy armyOf(String name) {
        String k = name.toLowerCase(Locale.ROOT);
        BotUnit u = NullArmy.UNITS.get(k);
        if (u != null) return LeaderArmy.ofUnit(u);
        BotSpawning.Pending p = BotSpawning.PENDING.get(k);
        return p == null ? null : p.army();
    }

    /** 已发出生成命令、还没上线的待命兵 */
    public static int stagedPending() {
        return stagedPending(null, null);
    }

    /** army = null 不按军队筛 */
    public static int stagedPending(LeaderArmy army, java.util.Set<Integer> squads) {
        int n = 0;
        for (BotSpawning.Pending p : BotSpawning.PENDING.values()) if (p.staged() && (army == null || p.army() == army) && (!p.spec().placement().standalone())
                && (squads == null || squads.contains(p.squad()[0]))) n++;
        return n;
    }

    /** 这支军队待命的兵数（在场的、等上线的） */
    public static int stagedCount(LeaderArmy army) {
        int n = stagedPending(army, null);
        for (BotUnit u : NullArmy.UNITS.values()) if (!u.standalone() && LeaderArmy.ofUnit(u) == army && u.command.held()) n++;
        return n;
    }
}
