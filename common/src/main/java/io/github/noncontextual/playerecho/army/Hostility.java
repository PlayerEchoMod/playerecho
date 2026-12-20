package io.github.noncontextual.playerecho.army;

import io.github.noncontextual.playerecho.world.TeamCache;
import io.github.noncontextual.playerecho.platform.CommandResult;
import io.github.noncontextual.playerecho.world.WorldState;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.ChatFormatting;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.scores.PlayerTeam;

/**
 * 每支军队一张敌人表：中立 / 敌对；未列入的玩家中立，敌对怪物的规则另算。
 * 一个人改的是他名下所有军队（armiesOf），别人的军队不受影响。军队队伍跟着归属人走，不进表。
 */
public final class Hostility {
    public enum Level {
        NEUTRAL("中立", ChatFormatting.GRAY), ENEMY("敌对", ChatFormatting.RED);

        public final String label;
        public final ChatFormatting color;

        Level(String label, ChatFormatting color) {
            this.label = label;
            this.color = color;
        }

        public Level next(boolean back) {
            return this == NEUTRAL ? ENEMY : NEUTRAL;
        }

        public static Level parse(String s) {
            return switch (s) {
                case "enemy", "add", "on" -> ENEMY;
                case "neutral", "remove", "off" -> NEUTRAL;
                default -> null;
            };
        }

        public String key() {
            return name().toLowerCase(java.util.Locale.ROOT);
        }
    }

    public enum Kind { ARMY, TEAM, PLAYER, MOB }

    private Hostility() {}

    // ---------------- 查表 ----------------

    /** 本模组建的军队队伍不当表项（跟着归属人走） */
    public static boolean listable(PlayerTeam t) {
        return t != null && !ArmyTeams.armyTeam(t);
    }

    private static Level team(LeaderArmy a, Entity e) {
        if (a.enemyTeams.isEmpty()) return Level.NEUTRAL;
        PlayerTeam t = TeamCache.team(e);
        return listable(t) ? a.enemyTeams.getOrDefault(t.getName(), Level.NEUTRAL) : Level.NEUTRAL;
    }

    /**
     * a 的表里 e 是什么（队伍、指定玩家、军队、生物种类取最高的一项）。自己人由调用方先排除（Relations：自己人压过表）。
     * 成本：表空时几次判空；否则一次队伍缓存 + 至多两次哈希查找，每兵每次敌我判断
     */
    public static Level of(LeaderArmy a, Entity e) {
        return of(a, e, true);
    }

    /** army = false：独立单位借住的军队，只看队伍与指定玩家两栏（relations_1207 §2 第 3 层） */
    static Level of(LeaderArmy a, Entity e, boolean army) {
        Level own = own(a, e, army);
        LeaderArmy top = army ? a.root() : a;
        return top == a ? own : max(own, own(top, e, true));
    }

    /** generation_1206 G2.4：从属军另看总指挥军的表 */
    private static Level own(LeaderArmy a, Entity e, boolean army) {
        Level best = team(a, e);
        if (e instanceof Player) {
            if (ArmyBossFacts.current().hostilePlayer().test(a, e)) return Level.ENEMY;
            if (!a.enemyPlayers.isEmpty()) best = max(best, a.enemyPlayers.getOrDefault(e.getUUID(), Level.NEUTRAL));
            if (army && ArmyHostility.anyHostile() && a.hostileTo(e))
                return Level.ENEMY;
        } else if (army && !a.activeTargets.isEmpty()) {
            String type = BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).toString();
            if (a.activeTargets.contains(type)) return Level.ENEMY;
        }
        return best;
    }

    private static Level max(Level x, Level y) {
        return x.ordinal() >= y.ordinal() ? x : y;
    }

    /** a 的表把 e 所在的地图队伍列成了敌人（LeaderArmy.enrolled：同军兵被放进列出的地图队伍里互打的对打评测） */
    static boolean listedTeam(LeaderArmy a, Entity e) {
        return team(a, e) != Level.NEUTRAL;
    }

    // ---------------- 改表 ----------------

    /** 这名玩家点一下改的是哪几支军队：他名下的全部（首领或归属人）；名下一支都没有（管理员不带信物）→ 他面板上选中的那支 */
    public static List<LeaderArmy> armiesOf(ServerPlayer p) {
        List<LeaderArmy> out = new ArrayList<>();
        for (LeaderArmy a : LeaderArmy.all()) if (a.ledBy(p.getUUID())) out.add(a);
        if (out.isEmpty()) out.add(LeaderArmy.of(LeaderDispatcher.presentation.selectedFaction(p)));
        return out;
    }

    public static Level level(LeaderArmy a, Kind kind, String key) {
        return (switch (kind) {
            case TEAM -> a.enemyTeams.getOrDefault(key, Level.NEUTRAL);
            case PLAYER -> {
                UUID id = uuid(key).orElse(null);
                yield id == null ? Level.NEUTRAL : a.enemyPlayers.getOrDefault(id, Level.NEUTRAL);
            }
            case ARMY -> a.hostile.contains(key) ? Level.ENEMY : Level.NEUTRAL;
            case MOB -> !a.activeTargets.contains(key) ? Level.NEUTRAL : Level.ENEMY;
        });
    }

    /** name = 指定玩家的显示名（只 PLAYER 用，可空） */
    public static void set(LeaderArmy a, Kind kind, String key, Level to, String name) {
        switch (kind) {
            case TEAM -> { if (to == Level.NEUTRAL) a.enemyTeams.remove(key); else a.enemyTeams.put(key, to); }
            case PLAYER -> {
                UUID id = uuid(key).orElse(null);
                if (id == null) return;
                if (to == Level.NEUTRAL) { a.enemyPlayers.remove(id); a.enemyPlayerNames.remove(id); }
                else { a.enemyPlayers.put(id, to); if (name != null) a.enemyPlayerNames.put(id, name); }
            }
            case ARMY -> {
                if (key.equals(a.faction)) return;
                if (to == Level.NEUTRAL) a.hostility.clearHostile(key); else a.hostility.declareHostile(key);
            }
            case MOB -> {
                if (to == Level.NEUTRAL) a.activeTargets.remove(key); else a.activeTargets.add(key);
            }
        }
        WorldState.markDirty();
    }

    private static java.util.Optional<UUID> uuid(String s) {
        try {
            return java.util.Optional.of(UUID.fromString(s));
        } catch (IllegalArgumentException bad) {
            return java.util.Optional.empty();
        }
    }

    /** 他名下军队的表里一项的状态（几支不一致时取第一支：点一下就会改成一致） */
    public static Level levelFor(ServerPlayer p, Kind kind, String key) {
        var mine = armiesOf(p);
        if (kind == Kind.PLAYER && mine.stream().anyMatch(army -> level(army, kind, key) == Level.ENEMY)) return Level.ENEMY;
        return level(mine.get(0), kind, key);
    }

    // Army records can load before the entity registry is bootstrapped.
    private static final class TargetTypes {
        static final Set<EntityType<?>> NEUTRAL_MONSTERS = Set.of(EntityType.ENDERMAN, EntityType.PIGLIN,
                EntityType.ZOMBIFIED_PIGLIN, EntityType.SPIDER, EntityType.CAVE_SPIDER);
    }

    static boolean listed(EntityType<?> type) {
        return type.getCategory() != MobCategory.MISC && (type.getCategory() != MobCategory.MONSTER || TargetTypes.NEUTRAL_MONSTERS.contains(type));
    }

    static boolean validType(String id) {
        Identifier key = Identifier.tryParse(id);
        return key != null && BuiltInRegistries.ENTITY_TYPE.containsKey(key) && listed(BuiltInRegistries.ENTITY_TYPE.getValue(key));
    }

    /** 交战设置列出的种类（按 ID 排序）；全选 / 全不选恰好作用于这些（active_targets.md 全选节） */
    public static List<EntityType<?>> listedTypes() {
        var types = new ArrayList<EntityType<?>>();
        for (var type : BuiltInRegistries.ENTITY_TYPE) if (listed(type)) types.add(type);
        types.sort(Comparator.comparing(type -> BuiltInRegistries.ENTITY_TYPE.getKey(type).toString()));
        return types;
    }

    public static List<String> listedIds() {
        var ids = new ArrayList<String>();
        for (var type : listedTypes()) ids.add(BuiltInRegistries.ENTITY_TYPE.getKey(type).toString());
        return ids;
    }

    /** 命令（LeaderDispatcher faction enemy）：list | add/remove &lt;队伍&gt;| set &lt;army|team|player|mob&gt; &lt;键&gt; &lt;neutral|enemy&gt; */
    static CommandResult command(LeaderDispatcher.Issuer is, List<String> args, List<String> armies) {
        List<LeaderArmy> targets = new ArrayList<>();
        for (String f : armies) targets.add(LeaderArmy.of(f));
        if (args.isEmpty() || args.get(0).equals("list")) {
            List<String> rows = new ArrayList<>();
            LeaderArmy a = targets.get(0);
            a.enemyTeams.forEach((t, l) -> rows.add("队伍 " + t + "：" + l.label));
            a.enemyPlayers.forEach((id, l) -> rows.add("玩家 " + a.enemyPlayerNames.getOrDefault(id, id.toString()) + "：" + l.label));
            for (String o : a.hostile) rows.add(LeaderArmy.labelOf(o) + " 军：" + level(a, Kind.ARMY, o).label);
            return new CommandResult(true, "敌人表：" + (rows.isEmpty() ? "无" : String.join("、", rows)), true);
        }
        Kind kind;
        String key;
        Level to;
        if (args.size() == 2 && (args.get(0).equals("add") || args.get(0).equals("remove"))) {
            kind = Kind.TEAM;
            key = args.get(1);
            to = Level.parse(args.get(0));
        } else if (args.size() == 4 && args.get(0).equals("set")) {
            try { kind = Kind.valueOf(args.get(1).toUpperCase(java.util.Locale.ROOT)); } catch (IllegalArgumentException bad) { kind = null; }
            key = args.get(2);
            to = Level.parse(args.get(3));
        } else {
            kind = null;
            key = null;
            to = null;
        }
        if (kind == null || to == null) return CommandResult.no(LeaderCommands.use("army", "enemy") + " | set <army|team|player|mob> <键> <neutral|enemy>");
        if (kind == Kind.MOB && !validType(key)) return CommandResult.no("选择一种被动或中立生物");
        if (kind == Kind.TEAM) {
            PlayerTeam t = is.server().getScoreboard().getPlayerTeam(key);
            if (t != null && !listable(t)) return CommandResult.no(key + " 是军队自己的队伍，不进敌人表（跟着首领走）");
        }
        String name = null;
        if (kind == Kind.PLAYER) {
            UUID id = uuid(key).orElse(null);
            ServerPlayer q = id != null ? is.server().getPlayerList().getPlayer(id) : BotProfiles.online(is.server(), key);
            if (id == null && q == null) return CommandResult.no("没有这名在线玩家：" + key);
            if (q != null) {
                if (to != Level.NEUTRAL && targets.stream().anyMatch(army -> !army.primaryPick.canNameEnemy(is.server(), is.player(), q)))
                    return CommandResult.no("不能将友方 " + q.getName().getString() + " 登记为敌人");
                key = q.getStringUUID();
                name = q.getName().getString();
            }
        }
        boolean same = true;
        for (LeaderArmy a : targets) same &= level(a, kind, key) == to;
        if (same) return CommandResult.ok("已经是 " + (name != null ? name : key) + "：" + to.label);
        for (LeaderArmy a : targets) set(a, kind, key, to, name);
        return CommandResult.ok((name != null ? name : key) + "：" + to.label + (targets.size() > 1 ? "（" + targets.size() + " 支军队）" : ""));
    }

    /** 首页（交战设置）上的格子数说明 */
    public static String summary(ServerPlayer p) {
        LeaderArmy a = armiesOf(p).get(0);
        return "军队 " + a.hostile.size() + " · 队伍 " + a.enemyTeams.size() + " · 玩家 " + a.enemyPlayers.size();
    }
}
