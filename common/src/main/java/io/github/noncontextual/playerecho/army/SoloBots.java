package io.github.noncontextual.playerecho.army;


import io.github.noncontextual.playerecho.kits.PresetDefs;
import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import io.github.noncontextual.playerecho.unit.UnitOrders;
import io.github.noncontextual.playerecho.kits.FactionDefs;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.platform.CommandResult;
import io.github.noncontextual.playerecho.platform.Hooks;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.world.SkinBundle;
import io.github.noncontextual.playerecho.world.SkinCards;
import io.github.noncontextual.playerecho.world.SkinLibrary;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 独立 Bot（BOT1213，design/bot_command_1213.md）：点名生成、点名下令。每名 Bot 自己一支军队（FactionDefs.soloArmy），
 * 在第 1 队；下令发与领袖面板同一个 LeaderDispatcher.Action，不另写行为。只在本次开服，不落盘
 */
public final class SoloBots {
    private SoloBots() {}

    public static final int MAX_BATCH = 64, MIN_NAME = 3, PRUNE_EVERY = 20, TEST_TIER = 0, MAX_WINS = 10, MIN_TIER = Proficiencies.MIN_LEVEL, MAX_TIER = Proficiencies.MAX_LEVEL;
    public static final String DEFAULT_KIT = "troop:null_soldier.spoke", DEFAULT = "default", VANILLA = "vanilla", ACCOUNT = "account";
    /** 不写 player 时打法、熟练度的缺省（ontology §8 第 1 步）：只叠 defaults.json 的中性打法、等级 1 无修正；装备仍取 Players.DEFAULT_BOT 的 */
    public static final String NEUTRAL_STYLE = "preset:neutral", NEUTRAL_PROFICIENCY = "preset:neutral";
    /** 与 bot 下的固定词撞名的名字不收（Brigadier 先走字面节点） */
    public static final List<String> RESERVED = List.of("list", "batch", "squad", "all", "copy", "new", "rename", "delete", "set");
    private static final String SQUAD = "1";

    public record Options(Vec3 at, String skin, String kit, String style, String player, String proficiency, int tier, String tag, String team, boolean ffa) {
        public Options(Vec3 at, String skin, String kit, String style, String player, String proficiency, int tier, String tag, String team) {
            this(at, skin, kit, style, player, proficiency, tier, tag, team, false);
        }
        public int pin() {
            return tier;
        }
    }

    /** 已发出生成、还没上线：上线后打标签、进队伍；只认这一支军队的这一条命（同名的别人不算） */
    private record Waiting(String tag, net.minecraft.world.scores.PlayerTeam team, LeaderArmy army) {}

    private static final Map<String, Waiting> WAITING = new HashMap<>();
    private static boolean hooked;

    private static void hook() {
        if (hooked) return;
        hooked = true;
        Hooks.TICK_END.register(SoloBots::tick);
    }

    public static void clear() {
        WAITING.clear();
    }

    // ---------------- 查 ----------------

    /** 这名玩家是不是独立 Bot */
    public static boolean is(ServerPlayer p) {
        return is(p == null ? null : NullArmy.unitOf(p));
    }

    /** 独立 Bot = 生成在自己的单人军队里（spawnSolo，Placement.single 不是 standalone） */
    public static boolean is(BotUnit u) {
        return u != null && !u.standalone() && FactionDefs.soloArmy(LeaderArmy.ofUnit(u).faction);
    }

    public static List<ServerPlayer> all(MinecraftServer server) {
        List<ServerPlayer> out = new ArrayList<>();
        for (ServerPlayer p : server.getPlayerList().getPlayers()) if (is(p)) out.add(p);
        return out;
    }

    /** 名字能不能拿来生成：null = 能 */
    public static String nameProblem(MinecraftServer server, String name) {
        if (name.length() < MIN_NAME || !io.github.noncontextual.playerecho.kits.PlayerNames.encodable(name)) return "名字要 3–16 个字母、数字或下划线：" + name;
        if (RESERVED.contains(name.toLowerCase(Locale.ROOT))) return "这个词是命令保留字：" + name;
        if (server.getPlayerList().getPlayerByName(name) != null || BotSpawning.nameTaken(server, name)) return name + " 已在场或待上线";
        return null;
    }

    // ---------------- 生成 ----------------


    /** 指定的皮肤：vanilla = 原版默认皮肤（客户端按 UUID 从原版几种里挑），account = 这名兵名字对应的正版账号皮（Players.born 按名字取），null / wraith = 兵种皮肤，人物名 = 那人的皮肤，library:<名> = 皮肤库里的 PNG；认不得返回 null */
    public static SkinCards.Look skin(String skin) {
        String library = SkinLibrary.name(skin);
        if (library != null) return SkinLibrary.png(SkinLibrary.dir(), library) == null ? null : new SkinCards.Look(skin, null, null);
        if (skin.equalsIgnoreCase(VANILLA) || skin.equalsIgnoreCase(ACCOUNT)) return SkinCards.Look.NONE;
        SkinCards.Skin table = SkinCards.get().skin(skin.toLowerCase(Locale.ROOT));
        if (table != null) return new SkinCards.Look(table.id(), null, null);
        SkinBundle.Entry e = SkinBundle.get().byName(skin);
        return e == null ? null : new SkinCards.Look(null, e.name(), null);
    }

    /** /pecho skin export 的结果：json = 可直接存成数据包 skins/&lt;名&gt;.json 的整份文件；拿不到签名时 json 为 null、problem 说原因 */
    public record Export(String json, String problem) {}

    public static Export export(java.util.UUID owner, String ref) {
        SkinCards.Look look = ref == null ? null : Players.skin(owner, ref);
        if (look == null) return new Export(null, "没有这个皮肤：" + ref);
        var textures = SkinCards.get().textures(look);
        if (textures != null) {
            String name = ref.replaceFirst("^(" + PresetCatalog.PRESET + "|" + SkinLibrary.REF + ")", "");
            return new Export(io.github.noncontextual.playerecho.world.SignedSkins.entry(name.substring(0, Math.min(50, name.length())), textures).toString(), null);
        }
        if (SkinLibrary.name(look.skin()) == null && io.github.noncontextual.playerecho.world.SignedSkins.ref(look.skin()) == null)
            return new Export(null, "这个皮肤没有签名（原版默认皮，或只在装了本模组的客户端可见）");
        return new Export(null, io.github.noncontextual.playerecho.world.SignedSkins.get().autoSign()
                ? "这张 PNG 还没签好：已排队上传 mineskin.org（每张间隔约 7 秒），稍后再导出"
                : "这张 PNG 没有签名：config/playerecho/signed_skins.json 的 autoSign 是 false");
    }

    /** 补全用：可写的皮肤 */
    public static List<String> skins() {
        List<String> out = new ArrayList<>(List.of(DEFAULT, VANILLA));
        for (SkinCards.Skin s : SkinCards.get().skins()) out.add(s.id());
        for (SkinBundle.Entry e : SkinBundle.get().entries()) out.add(PresetDefs.accountName(e.name()));
        for (SkinLibrary.Png p : SkinLibrary.listed(SkinLibrary.dir())) if (p.problem() == null) out.add(p.ref());
        return out;
    }

    /** 生成一名；失败返回原因（spawnSolo 自己回执过的返回 ""） */
    public static String spawn(CommandSourceStack src, String name, Options o) {
        hook();
        MinecraftServer server = src.getServer();
        String bad = nameProblem(server, name);
        if (bad != null) return bad;
        java.util.UUID owner = src.getPlayer() == null ? null : src.getPlayer().getUUID();
        String ref = o.player() == null ? Players.DEFAULT_BOT : o.player();
        if (Players.bot(owner, ref) == null) return "没有这个 Bot：" + ref;
        String face = DEFAULT.equalsIgnoreCase(o.skin()) ? VANILLA : o.skin();
        String onlineLookup = null;
        if (face == null && o.player() == null) {
            if (SkinBundle.get().byName(name) != null) face = name;
            else {
                face = VANILLA;
                onlineLookup = name;
            }
        } else if (face != null && Players.skin(owner, face) == null) {
            if (io.github.noncontextual.playerecho.kits.PlayerNames.encodable(face)) {
                onlineLookup = face;
                face = VANILLA;
            } else {
                return "没有这个皮肤：" + face;
            }
        }
        Options effective = java.util.Objects.equals(face, o.skin()) ? o
                : new Options(o.at(), face, o.kit(), o.style(), o.player(), o.proficiency(), o.tier(), o.tag(), o.team(), o.ffa());
        net.minecraft.world.scores.PlayerTeam team = effective.team() == null ? null : server.getScoreboard().getPlayerTeam(effective.team());
        if (effective.team() != null && team == null) return "没有这个队伍：" + effective.team() + "（先用原版 /team add 建）";
        if (!src.getLevel().isInWorldBounds(net.minecraft.core.BlockPos.containing(effective.at()))) return "位置超出世界范围";
        if (BotSpawning.regularRoom() == 0)
            return "已达在场上限 " + io.github.noncontextual.playerecho.unit.UnitCap.get() + "（config unitcap）";
        Players.Player chosen = BotSelection.select(owner, effective, name, ref);
        Players.Player player = o.player() != null ? chosen : chosen.select(ref, null, null, null, effective.style() == null ? NEUTRAL_STYLE : null,
                effective.proficiency() == null ? NEUTRAL_PROFICIENCY : null, chosen.tier());
        String unknown = EntryStore.entries(src).problem(player);
        if (unknown != null) return unknown;
        if (onlineLookup != null) {
            var cached = io.github.noncontextual.playerecho.world.OnlineSkins.cached(onlineLookup);
            if (cached == null) {
                final String targetSkin = onlineLookup;
                io.github.noncontextual.playerecho.world.OnlineSkins.fetchAsync(server, targetSkin).whenComplete((tex, err) -> server.execute(() -> {
                    if (nameProblem(server, name) != null || BotSpawning.regularRoom() == 0) return;
                    if (tex != null && tex.isPresent()) io.github.noncontextual.playerecho.world.OnlineSkins.attachPending(name, tex.get());
                    finishSpawn(src, name, effective, player, team);
                }));
                return null;
            }
            if (cached.isPresent()) io.github.noncontextual.playerecho.world.OnlineSkins.attachPending(name, cached.get());
        }
        return finishSpawn(src, name, effective, player, team);
    }

    private static String finishSpawn(CommandSourceStack src, String name, Options o, Players.Player player, net.minecraft.world.scores.PlayerTeam team) {
        LeaderArmy army = LeaderArmy.solo(name);
        army.ffa = o.ffa();
        if (!BotSpawning.spawnSolo(src, src.getLevel(), o.at(), src.getRotation().y, player, army)) {
            io.github.noncontextual.playerecho.world.OnlineSkins.takePending(name);
            LeaderArmy.dropSolo(name);
            return "";
        }
        Vec3 at = o.at();
        MinecraftServer server = src.getServer();
        army.order(server, List.of(army.squads[1]), new UnitOrders.Order("free",
                new UnitOrders.Pt(WorldScope.id(src.getLevel()), at.x, at.y, at.z, src.getRotation().y), null, 0), server.getTickCount());
        WAITING.put(name.toLowerCase(Locale.ROOT), new Waiting(o.tag(), team, army));
        return null;
    }

    /** 批量：prefix1 … prefixN 围成一圈；先查完全部名字与上限，一个不行就一个都不生成 */
    public static List<String> batchNames(MinecraftServer server, String prefix, int n, List<String> problems) {
        List<String> names = new ArrayList<>();
        for (int i = 1; i <= n; i++) {
            String name = prefix + i;
            String bad = nameProblem(server, name);
            if (bad != null) problems.add(bad);
            names.add(name);
        }
        if (n > BotSpawning.regularRoom())
            problems.add("超过在场上限 " + io.github.noncontextual.playerecho.unit.UnitCap.get() + "（config unitcap）");
        return names;
    }

    /** 第 i 名（从 0 起）在 n 名一圈里的位置：半径随人数涨，至少 2 格 */
    public static Vec3 ring(Vec3 centre, int i, int n) {
        if (n == 1) return centre;
        double r = Math.max(2, n / 3.0), a = 2 * Math.PI * i / n;
        return centre.add(r * Math.cos(a), 0, r * Math.sin(a));
    }

    private static void tick(MinecraftServer server) {
        int now = server.getTickCount();
        WAITING.entrySet().removeIf(e -> {
            Waiting w = e.getValue();
            if (StagedBots.armyOf(e.getKey()) != w.army()) return true;
            ServerPlayer p = BotProfiles.online(server, e.getKey());
            BotUnit u = p == null ? null : NullArmy.unitOf(p);
            if (u == null || LeaderArmy.ofUnit(u) != w.army()) return false;
            if (w.tag() != null) p.addTag(w.tag());
            if (w.team() != null) server.getScoreboard().addPlayerToTeam(p.getScoreboardName(), w.team());
            return true;
        });
        if (now % PRUNE_EVERY != 0) return;
        // 阵亡、被送走、上线超时的 Bot：它的军队一起去掉（在 tick 尾统一做，不在兵表遍历里删军队）
        for (LeaderArmy a : List.copyOf(LeaderArmy.all())) {
            if (!FactionDefs.soloArmy(a.faction)) continue;
            String bot = a.faction.substring(FactionDefs.soloArmyId("").length());
            if (!WAITING.containsKey(bot) && StagedBots.armyOf(bot) != a) LeaderArmy.dropSolo(bot);
        }
    }

    // ---------------- 下令与改 ----------------

    /** 发给这名 Bot 的第 1 队（dev 代理身份，同 dev as；C21：与面板按钮同一个 Action） */
    public static CommandResult order(CommandSourceStack src, String bot, String path, String... args) {
        return LeaderDispatcher.dispatch(new LeaderDispatcher.Issuer(src, src.getPlayer(), true),
                new LeaderDispatcher.Action(FactionDefs.soloArmyId(bot), path, List.of(args), SQUAD));
    }

    /** ffa 开关：和不同队伍的玩家、Bot 互为敌人（Relations.solo） */
    public static CommandResult ffa(ServerPlayer bot, boolean on) {
        LeaderArmy.ofUnit(NullArmy.unitOf(bot)).ffa = on;
        return CommandResult.ok(on ? "自由混战开" : "自由混战关");
    }

    /** 送走一名，连同它的军队 */
    public static void kill(MinecraftServer server, String bot) {
        WAITING.remove(bot.toLowerCase(Locale.ROOT));
        Dismissal.sendOff(server, bot);
        LeaderArmy.dropSolo(bot);
    }

    /** 重钉只读出生记录里的修正。 */
    public static String tier(CommandSourceStack src, ServerPlayer bot, int tier) {
        BotUnit u = NullArmy.unitOf(bot);
        var pins = Players.repin(u.spec, tier);
        if (pins == null) return "该记录没有熟练度修正";
        String name = bot.getGameProfile().name();
        for (Map.Entry<String, Double> e : pins.entrySet()) NullArmy.setHabit(name, e.getKey(), String.valueOf(e.getValue()));
        return null;
    }

    /** 换装：只换背包与末影箱（不发信物、不动军队）。kit = KitRefs.resolve 解析好的 id，不再套旧键别名（数据包 law:grunt 不能被当成内置旧键） */
    public static String kit(CommandSourceStack src, ServerPlayer bot, String kit) {
        MinecraftServer server = bot.level().getServer();
        var selected = Kits.spawnKit(server, kit, src.getPlayer() == null ? null : src.getPlayer().getUUID());
        if (selected == null) return "这套 kit 不可用：" + kit;
        return ArmyKits.claim(bot, selected);
    }

}
