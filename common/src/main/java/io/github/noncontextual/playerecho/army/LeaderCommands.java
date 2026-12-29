package io.github.noncontextual.playerecho.army;

import io.github.noncontextual.playerecho.unit.UnitOrders;
import io.github.noncontextual.playerecho.deploy.NullStrike;
import io.github.noncontextual.playerecho.kits.EquipmentEscrow;
import io.github.noncontextual.playerecho.platform.CommandBuilders;
import io.github.noncontextual.playerecho.platform.CommandResult;
import io.github.noncontextual.playerecho.world.SettingKey;
import io.github.noncontextual.playerecho.access.Perm;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.ArgumentBuilder;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.function.BiConsumer;
import java.util.function.Supplier;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

import static io.github.noncontextual.playerecho.platform.CommandBuilders.argument;
import static io.github.noncontextual.playerecho.platform.CommandBuilders.literal;

/**
 * 领袖类名词 /pecho army|squad|gate|cannon|tnt [&lt;阵营&gt;] &lt;动词&gt; … 与 config 的阵营设置键、dev as &lt;阵营&gt; …（design/command_grammar_1213.md，CMDV2-1213）。
 * VERBS 一张表建命令树、生成帮助与分发函数的用法；叶子只把阵营、路径、参数、编队装进 Action 交给 LeaderDispatcher，权限在分发函数里判
 */
public final class LeaderCommands {
    private LeaderCommands() {}

    /** 候选：一个参数槽或尾参数在这条命令下的候选（阵营 = 命令里写的，可空） */
    public interface Cands {
        List<String> of(CommandContext<CommandSourceStack> c, String faction, boolean dev);
    }

    /** 逐词参数槽；bool = 共享布尔参数 */
    public record Slot(String name, Cands cands, boolean bool) {
        static Slot of(String name, Cands cands) {
            return new Slot(name, cands, false);
        }

        static Slot bool(String name) {
            return new Slot(name, (c, f, d) -> CommandBuilders.BOOLS, true);
        }
    }

    /**
     * 一个动词：Action 的路径与参数前缀、逐词参数槽、贪婪尾参数（null = 没有；含 @编队、坐标、逗号列表、中文名）、
     * 用法（动词之后，[] = 可省）、说明
     */
    public record Verb(String noun, String verb, String path, List<String> lead, List<Slot> slots, Cands rest, Supplier<String> usage, String text) {
        /** 帮助里可点、可走树的写法：动词 + 每个槽一个占位 */
        public String path(String root) {
            StringBuilder b = new StringBuilder("/" + root + " " + noun + " " + verb);
            for (Slot s : slots) b.append(" <").append(s.name).append('>');
            return b.toString();
        }

        public String full() {
            String u = usage.get();
            return "/pecho " + noun + " [<阵营>] " + verb + (u.isEmpty() ? "" : " " + u);
        }
    }

    public static final List<String> NOUNS = List.of("army", "squad", "gate", "cannon", "tnt");

    private static Verb v(String noun, String verb, String path, List<String> lead, List<Slot> slots, Cands rest, String usage, String text) {
        return new Verb(noun, verb, path, lead, slots, rest, () -> usage, text);
    }

    private static final Cands NONE = (c, f, d) -> List.of();
    private static final Cands SELECTOR = LeaderCommands::selectors;

    public static final List<Verb> VERBS = List.of(
            new Verb("army", "stance", "stance", List.of(), List.of(Slot.of("stance", (c, f, d) -> ids(LeaderOrderSpec.get().stances))), SELECTOR,
                    () -> "<" + String.join("|", ids(LeaderOrderSpec.get().stances)) + "> [@编队]", "交战姿态：主动 / 被动 / 停火，设了一直生效"),
            v("army", "order", "order", List.of(), List.of(Slot.of("kind", LeaderCommands::orderKinds)), LeaderCommands::orderTail,
                    "<area|follow|patrol|attack> [参数…] [@编队]",
                    "移动命令：area [x y z] [半径]（不写坐标 = 你脚下，半径 0 = 站住不动）；follow [<编队号>|player <玩家>] [radius <半径>]；patrol loop|line x1 y1 z1 … [radius <半径>]（2–" + OrderCommands.MAX_WAYPOINTS + " 个路点）；attack <玩家|UUID|end>"),
            v("army", "target", "target", List.of(), List.of(Slot.of("op", (c, f, d) -> List.of("set", "clear"))), LeaderCommands::targetTail,
                    "<set <玩家…>|clear> [@编队]", "首要目标：其他队伍的玩家（多选），设了一直有效；clear 清空"),
            v("army", "status", "status", List.of(), List.of(), SELECTOR, "[@编队]", "状态（写编队时显示它的巡逻路线）"),
            v("army", "stage", "faction", List.of("stage"), List.of(), (c, f, d) -> List.of("fill"), "[fill [<编队>]]", "按编制生成到待命区；fill = 只补模板队缺额"),
            v("army", "deploy", "faction", List.of(LeaderDispatcher.DEPLOY_COMMAND), List.of(), SELECTOR, "[<编队>]", "出兵（写编队 = 只送这些编队待命的 Bot，如 1,3）"),
            v("army", "dismiss", "faction", List.of("dismiss"), List.of(), null, "", "解散这支军队在场的 Bot"),
            v("army", "pause", "faction", List.of("pause"), List.of(Slot.bool("paused")), null, "<on|off|toggle>", "出兵暂停 / 继续"),
            v("army", "reinforce", "reinforce", List.of(), List.of(), SELECTOR, "[@编队]", "模板队按缺额从未编队池补兵（不生成）"),
            v("army", "autofill", "autofill", List.of(), List.of(Slot.bool("on")), SELECTOR, "<on|off|toggle> @<编队>", "模板队自动补兵：每 2 分钟按缺额生成，从地狱门出来，直接进这一队"),
            v("army", "returnstage", "returnstage", List.of(), List.of(), SELECTOR, "@<编队>", "把已出兵的编队撤回待命区"),
            v("army", "unassign", "unassign", List.of(), List.of(), null, "", "解除分配给号角的隐身投送"),
            v("army", "reclaim", "reclaim", List.of(), List.of(Slot.of("player", (c, f, d) -> EquipmentEscrow.reclaimable(c.getSource().getPlayer()))), null,
                    "<玩家>", "把隐身投送时收起的旧装备放回这名角色的背包"),
            v("army", "targets", "faction", List.of("targets"), List.of(Slot.of("kind", (c, f, d) -> withAll(Hostility.listedIds())), Slot.bool("on")), null,
                    "<生物种类|all> <on|off|toggle>", "主动目标：哪些被动 / 中立生物当敌人打"),
            v("army", "enemy", "faction", List.of("enemy"), List.of(Slot.of("op", (c, f, d) -> List.of("list", "add", "remove"))),
                    (c, f, d) -> new ArrayList<>(c.getSource().getServer().getScoreboard().getTeamNames()), "<list|add <队伍>|remove <队伍>>", "敌对队伍"),
            v("squad", "new", "squad", List.of("new"), List.of(), LeaderCommands::templateNames, "<模板名> [<1–27>]", "从模板建队（不生成，缺的留作缺额）"),
            v("squad", "assign", "assign", List.of(), List.of(), LeaderCommands::assignTail, "<Bot 名或人物名> <0–27>", "把 Bot 放进第 n 队（0 = 它的未编队池）"),
            v("squad", "disband", "disband", List.of(), List.of(), NONE, "<1–27>[,<n>…]", "解散编队，成员回未编队池"),
            v("squad", "merge", "merge", List.of(), List.of(), NONE, "<n>,<n>[,…]", "合并到编号最小的第 1–27 队"),
            v("squad", "template", "template", List.of(), List.of(Slot.of("op", (c, f, d) -> List.of("list", "set", "rename", "delete"))), NONE,
                    "<list|set <名> <positions JSON>|rename <旧名> <新名>|delete <名>>", "编队模板"),
            v("squad", "ceremony", "ceremony", List.of(), List.of(Slot.of("op", (c, f, d) -> List.of("show", "posture", "equip", "look", "cancel", "action"))),
                    LeaderCommands::ceremonyTail, "<show|posture|equip|look|cancel|action> [<编队> <项> <值>…]", "仪态 / 即时指令（项见 COMMANDS.md）"),
            v("gate", "open", "faction", List.of("gate", "open"), List.of(), NONE, "[<批次 1–9>] [+<阵营>…]", "开门"),
            v("gate", "close", "faction", List.of("gate", "close"), List.of(), (c, f, d) -> List.of("all"), "[<批次>|all]", "关门"),
            v("gate", "net", "faction", List.of("gate", "net"), List.of(), NONE, "<批次> <on|off|toggle>", "这一批门接入 / 退出全服门网"),
            v("gate", "dest", "faction", List.of("gate", "dest"), List.of(), LeaderCommands::destTail, "<random|track <玩家> [attack <编队>]|<批次…>>", "我的进门目的地"),
            v("gate", "centre", "faction", List.of("gate", "centre"), List.of(), (c, f, d) -> List.of("self", "crosshair"), "<self|crosshair|player <UUID>>", "开门中心"),
            v("cannon", "fire", "faction", List.of("cannon", "fire"), List.of(), null, "", "凋零轨道炮开火"),
            v("cannon", "stop", "faction", List.of("cannon", "stop"), List.of(), null, "", "停止我的凋零轨道炮打击"),
            v("cannon", "template", "faction", List.of("cannon", "template"), List.of(), NONE, "<模板名>", "套用内置凋零炮模板"),
            v("cannon", "centre", "faction", List.of("cannon", "centre"), List.of(), (c, f, d) -> List.of("self", "crosshair"),
                    "<self|crosshair|player <UUID>|entity <UUID>>", "凋零炮中心"),
            v("tnt", "fire", "faction", List.of("tnt", "fire"), List.of(), null, "", "TNT 矿车轰炸开始"),
            v("tnt", "stop", "faction", List.of("tnt", "stop"), List.of(), null, "", "TNT 矿车轰炸停止"));

    /** config 的阵营键里不在 SettingKey 的两项（阵营能力开关，路径 faction &lt;id&gt; &lt;布尔&gt;） */
    public static final List<String> ABILITY_KEYS = List.of("spokeNight", "deathSound");

    /** 阵营 id 不许与这些词重名（LeaderDispatcher.validate）：各名词的动词与 dev as */
    public static List<String> reserved() {
        List<String> out = new ArrayList<>();
        for (Verb v : VERBS) out.add(v.verb);
        out.add("as");
        return out;
    }

    // ---------------- 建树 ----------------

    /** /pecho &lt;名词&gt; [&lt;阵营&gt;] …；army 不带动词 = 开首领面板 */
    /** openPanel(玩家, 阵营)：阵营 null = 按手上 / 背包里的信物选 */
    public static LiteralArgumentBuilder<CommandSourceStack> noun(String noun, BiConsumer<ServerPlayer, String> openPanel) {
        LiteralArgumentBuilder<CommandSourceStack> b = literal(noun);
        if (noun.equals("army")) b.executes(ctx -> openPanel(ctx, openPanel, null));
        verbs(b, noun, null, false);
        for (String f : LeaderDispatcher.armyFiles()) {
            LiteralArgumentBuilder<CommandSourceStack> fb = literal(f);
            if (noun.equals("army")) fb.executes(ctx -> openPanel(ctx, openPanel, f));
            verbs(fb, noun, f, false);
            b.then(fb);
        }
        return b;
    }

    /** config 的阵营键部分：[&lt;阵营&gt;] &lt;键&gt; [&lt;值…&gt;]；服务器级的键由调用方另挂 */
    public static void config(LiteralArgumentBuilder<CommandSourceStack> b) {
        b.then(configKey(null, false));
        for (String f : LeaderDispatcher.armyFiles()) b.then(literal(f).then(configKey(f, false)));
    }

    /** dev as &lt;阵营&gt; &lt;名词&gt; …：管理员不持信物代某阵营领袖（编队不写 = @all） */
    public static LiteralArgumentBuilder<CommandSourceStack> devAs() {
        LiteralArgumentBuilder<CommandSourceStack> b = literal("as");
        for (String f : LeaderDispatcher.armyFiles()) {
            LiteralArgumentBuilder<CommandSourceStack> fb = literal(f);
            for (String noun : NOUNS) {
                LiteralArgumentBuilder<CommandSourceStack> nb = literal(noun);
                verbs(nb, noun, f, true);
                fb.then(nb);
            }
            fb.then(literal("config").then(configKey(f, true)));
            b.then(fb);
        }
        return b;
    }

    public static LiteralArgumentBuilder<CommandSourceStack> stabNode() {
        return literal("stab").then(argument("player", EntityArgument.player()).executes(ctx -> {
            String m = NullStrike.stab(EntityArgument.getPlayer(ctx, "player"));
            if (m != null) ctx.getSource().sendSuccess(() -> Component.literal("[PlayerEcho] " + m), false);
            return 1;
        }));
    }

    private static void verbs(LiteralArgumentBuilder<CommandSourceStack> b, String noun, String faction, boolean dev) {
        for (Verb v : VERBS) {
            if (!v.noun.equals(noun) || dev && v.path.equals("squad")) continue;
            ArgumentBuilder<CommandSourceStack, ?> last = literal(v.verb);
            List<ArgumentBuilder<CommandSourceStack, ?>> chain = new ArrayList<>(List.of(last));
            for (Slot s : v.slots) {
                var a = s.bool ? CommandBuilders.boolArg(s.name) : argument(s.name, StringArgumentType.word()).suggests(words(s.cands, faction, dev));
                chain.add(a);
            }
            ArgumentBuilder<CommandSourceStack, ?> tip = chain.getLast();
            tip.executes(ctx -> run(ctx, v, faction, dev, false));
            if (v.rest != null) tip.then(argument("args", StringArgumentType.greedyString()).suggests(tail(v.rest, faction, dev))
                    .executes(ctx -> run(ctx, v, faction, dev, true)));
            for (int i = chain.size() - 1; i > 0; i--) chain.get(i - 1).then(chain.get(i));
            b.then(chain.getFirst());
        }
    }

    private static ArgumentBuilder<CommandSourceStack, ?> configKey(String faction, boolean dev) {
        return argument("key", StringArgumentType.word()).suggests(words(LeaderCommands::configKeys, faction, dev))
                .executes(ctx -> configShow(ctx, StringArgumentType.getString(ctx, "key")))
                .then(argument("value", StringArgumentType.greedyString()).suggests(tail(LeaderCommands::configValues, faction, dev))
                        .executes(ctx -> {
                            String key = StringArgumentType.getString(ctx, "key");
                            List<String> vals = tokens(StringArgumentType.getString(ctx, "value"));
                            return send(ctx, configAction(faction, key, vals), dev);
                        }));
    }

    /** config &lt;键&gt; &lt;值…&gt; → Action：表里的键走 SettingKey.args，阵营能力开关走 faction &lt;id&gt;，别的（兵种键、人物 id）照旧当 army set 交给分发函数判 */
    static LeaderDispatcher.Action configAction(String faction, String key, List<String> vals) {
        SettingKey k = SettingKey.byConfig(key);
        String[] v = vals.toArray(String[]::new);
        if (k != null) return LeaderDispatcher.Action.set(faction, k, v);
        for (String a : ABILITY_KEYS) if (a.equalsIgnoreCase(key)) return LeaderDispatcher.Action.of(faction, "faction", concat(List.of(a), vals).toArray(String[]::new));
        return LeaderDispatcher.Action.of(faction, "faction", concat(List.of("army", "set", key), vals).toArray(String[]::new));
    }

    private static int configShow(CommandContext<CommandSourceStack> ctx, String key) {
        SettingKey k = SettingKey.byConfig(key);
        boolean ability = ABILITY_KEYS.stream().anyMatch(a -> a.equalsIgnoreCase(key));
        if (k == null && !ability) return LeaderDispatcher.reply(ctx.getSource(), CommandResult.no("没有这个设置键：" + key + "；/pecho config list 列出全部"), false);
        return LeaderDispatcher.reply(ctx.getSource(), new CommandResult(true, configUse(k == null ? key.toLowerCase(Locale.ROOT) : k.config(), k == null ? "<on|off|toggle>" : k.value), true), false);
    }

    public static String configUse(String key, String value) {
        return "用法：/pecho config [<阵营>] " + key + " " + value;
    }

    public static String configUse(SettingKey k) {
        return configUse(k.config(), k.value);
    }

    /** config list 的行：阵营键（SettingKey 全表 + 能力开关） */
    public static List<String> configLines() {
        List<String> out = new ArrayList<>();
        for (SettingKey k : SettingKey.values()) out.add(k.config() + " " + k.value);
        for (String a : ABILITY_KEYS) out.add(a.toLowerCase(Locale.ROOT) + " <on|off|toggle>");
        return out;
    }

    // ---------------- 执行 ----------------

    private static int run(CommandContext<CommandSourceStack> ctx, Verb v, String faction, boolean dev, boolean rest) {
        List<String> toks = new ArrayList<>(v.lead);
        for (Slot s : v.slots) toks.add(StringArgumentType.getString(ctx, s.name));
        if (rest) toks.addAll(tokens(StringArgumentType.getString(ctx, "args")));
        return send(ctx, parse(faction, v.path, String.join(" ", toks)), dev);
    }

    private static int send(CommandContext<CommandSourceStack> ctx, LeaderDispatcher.Action a, boolean dev) {
        CommandSourceStack src = ctx.getSource();
        ServerPlayer p = src.getPlayer();
        if (!dev && p == null) return LeaderDispatcher.reply(src, CommandResult.no("要由持信物的玩家执行；控制台用 /pecho dev as <阵营> …"), false);
        return LeaderDispatcher.reply(src, LeaderDispatcher.dispatch(new LeaderDispatcher.Issuer(src, p, dev), a), dev);
    }

    private static int openPanel(CommandContext<CommandSourceStack> ctx, BiConsumer<ServerPlayer, String> openPanel, String faction) {
        ServerPlayer p = ctx.getSource().getPlayer();
        if (p == null) return LeaderDispatcher.reply(ctx.getSource(), CommandResult.no("要由持信物的玩家执行"), false);
        List<String> mine = LeaderDispatcher.armies(LeaderDispatcher.Issuer.of(p));
        if (mine.isEmpty())
            return LeaderDispatcher.reply(ctx.getSource(), CommandResult.no(Perm.op(p)
                    ? "你没有有效的阵营信物；" + DEV_HINT : "你没有有效的阵营信物（不是领袖）"), false);
        if (faction != null && !mine.contains(faction))
            return LeaderDispatcher.reply(ctx.getSource(), CommandResult.no("你不是 " + faction + " 的领袖"), false);
        openPanel.accept(p, faction);
        return 1;
    }

    public static final String DEV_HINT = "管理员不持信物请用 /pecho dev as <阵营> …";

    /** 参数串 → Action：末尾的 @&lt;编队&gt; 单独取出 */
    public static LeaderDispatcher.Action parse(String faction, String id, String args) {
        List<String> toks = new ArrayList<>(tokens(args));
        String sel = null;
        if (!toks.isEmpty() && toks.getLast().startsWith("@")) sel = toks.removeLast().substring(1);
        return new LeaderDispatcher.Action(faction, id, List.copyOf(toks), sel);
    }

    private static List<String> tokens(String s) {
        return s.isBlank() ? List.of() : Arrays.asList(s.trim().split("\\s+"));
    }

    private static List<String> concat(List<String> a, List<String> b) {
        List<String> out = new ArrayList<>(a);
        out.addAll(b);
        return out;
    }

    // ---------------- 用法（分发函数的回执从这里取） ----------------

    public static Verb verb(String noun, String verb) {
        for (Verb v : VERBS) if (v.noun.equals(noun) && v.verb.equals(verb)) return v;
        throw new IllegalArgumentException(noun + " " + verb);
    }

    /** 「用法：/pecho army [&lt;阵营&gt;] stance &lt;…&gt;」 */
    public static String use(String noun, String verb) {
        return "用法：" + verb(noun, verb).full();
    }

    /** 「用法：/pecho army [&lt;阵营&gt;] order」：分发函数按参数细分的用法接在后面 */
    public static String head(String noun, String verb) {
        return "用法：/pecho " + verb(noun, verb).noun + " [<阵营>] " + verb;
    }

    /** 一个名词全部动词的用法 */
    public static String use(String noun) {
        List<String> l = new ArrayList<>();
        for (Verb v : VERBS) if (v.noun.equals(noun)) l.add(v.verb + (v.usage.get().isEmpty() ? "" : " " + v.usage.get()));
        return "用法：/pecho " + noun + " [<阵营>] <" + String.join(" | ", l) + ">";
    }

    // ---------------- 候选 ----------------

    private static SuggestionProvider<CommandSourceStack> words(Cands cands, String faction, boolean dev) {
        return (ctx, b) -> {
            String rem = b.getRemainingLowerCase();
            for (String s : cands.of(ctx, faction, dev)) if (s.toLowerCase(Locale.ROOT).startsWith(rem)) b.suggest(s);
            return b.buildFuture();
        };
    }

    private static SuggestionProvider<CommandSourceStack> tail(Cands cands, String faction, boolean dev) {
        return (ctx, b) -> {
            String rem = b.getRemaining();
            for (String s : cands.of(ctx, faction, dev)) if (s.startsWith(rem)) b.suggest(s);
            return b.buildFuture();
        };
    }

    private static List<String> ids(List<LeaderOrderSpec.Option> options) {
        return options.stream().map(LeaderOrderSpec.Option::id).toList();
    }

    private static List<String> withAll(List<String> l) {
        List<String> out = new ArrayList<>(l);
        out.add("all");
        return out;
    }

    private static String selected(CommandContext<CommandSourceStack> c, String faction, boolean dev) {
        if (faction != null) return faction;
        var src = c.getSource();
        var issuer = new LeaderDispatcher.Issuer(src, src.getPlayer(), dev);
        return LeaderDispatcher.handArmy(issuer, LeaderDispatcher.armies(issuer));
    }

    private static List<String> selectors(CommandContext<CommandSourceStack> c, String faction, boolean dev) {
        List<String> out = new ArrayList<>(List.of("@all", "@0", "@0p", "@0aux"));
        String f = selected(c, faction, dev);
        for (var pool : Squad.pools(f == null ? LeaderArmy.ROOT_KEYED : f)) out.add("@" + pool.aliases().getFirst());
        for (int n = 1; n <= Squad.NUMBERED; n++) out.add("@" + n);
        return out;
    }

    private static List<String> orderKinds(CommandContext<CommandSourceStack> c, String faction, boolean dev) {
        return List.of("area", UnitOrders.FOLLOW, "patrol", "attack");
    }

    private static List<String> orderTail(CommandContext<CommandSourceStack> c, String faction, boolean dev) {
        List<String> l = new ArrayList<>(List.of("~ ~ ~", "radius", "loop", "line", "end", "player"));
        for (String n : c.getSource().getServer().getPlayerNames()) {
            l.add(n);
            l.add("player " + n);
        }
        l.addAll(selectors(c, faction, dev));
        return l;
    }

    private static List<String> targetTail(CommandContext<CommandSourceStack> c, String faction, boolean dev) {
        List<String> l = new ArrayList<>();
        var src = c.getSource();
        var player = src.getPlayer();
        var issuer = new LeaderDispatcher.Issuer(src, player, dev);
        String f = selected(c, faction, dev);
        if (f != null && LeaderDispatcher.armies(issuer).contains(f)) {
            var army = LeaderArmy.of(f);
            for (var target : src.getServer().getPlayerList().getPlayers())
                if (army.primaryPick.canNamePrimary(src.getServer(), player, target)) l.add(target.getName().getString());
        }
        l.addAll(selectors(c, faction, dev));
        return l;
    }

    private static List<String> templateNames(CommandContext<CommandSourceStack> c, String faction, boolean dev) {
        return List.of();
    }

    private static List<String> assignTail(CommandContext<CommandSourceStack> c, String faction, boolean dev) {
        List<String> l = new ArrayList<>(NullArmy.unitNames());
        for (SquadPersons.Person p : SquadPersons.ALL) l.add(p.name());
        return l;
    }

    private static List<String> destTail(CommandContext<CommandSourceStack> c, String faction, boolean dev) {
        List<String> l = new ArrayList<>(List.of("random", "track"));
        for (String n : c.getSource().getServer().getPlayerNames()) l.add("track " + n);
        return l;
    }

    private static List<String> ceremonyTail(CommandContext<CommandSourceStack> c, String faction, boolean dev) {
        List<String> l = new ArrayList<>(List.of("all", "all armor off", "all armor on", "all jump hold", "all crouch tap", "all crouch hold",
                "all main sword off shield right hold", "all main empty off empty", "all pitch 0", "all pitch default"));
        for (var a : io.github.noncontextual.playerecho.brain.core.Ceremony.Forced.values()) l.add(io.github.noncontextual.playerecho.brain.core.Ceremony.token(a) + " all");
        for (var fc : io.github.noncontextual.playerecho.brain.core.Ceremony.Facing.values()) l.add("all facing " + io.github.noncontextual.playerecho.brain.core.Ceremony.token(fc));
        return l;
    }

    private static List<String> configKeys(CommandContext<CommandSourceStack> c, String faction, boolean dev) {
        List<String> l = new ArrayList<>();
        for (SettingKey k : SettingKey.values()) l.add(k.config());
        for (String a : ABILITY_KEYS) l.add(a.toLowerCase(Locale.ROOT));
        String f = selected(c, faction, dev);
        for (String family : Squad.families(f == null ? LeaderArmy.ROOT_KEYED : f)) {
            String key = family.substring(family.indexOf('_') + 1);
            if (!l.contains(key)) l.add(key);
        }
        return l;
    }

    private static List<String> configValues(CommandContext<CommandSourceStack> c, String faction, boolean dev) {
        String key = StringArgumentType.getString(c, "key");
        SettingKey k = SettingKey.byConfig(key);
        if (k == null) return ABILITY_KEYS.stream().anyMatch(a -> a.equalsIgnoreCase(key)) ? CommandBuilders.BOOLS : List.of();
        List<String> l = new ArrayList<>();
        String v = k.value;
        if (v.contains("on|off") || v.contains("true|false")) l.addAll(CommandBuilders.BOOLS);
        if (k.group == SettingKey.Group.SQUAD)
            for (int n = 1; n <= Squad.NUMBERED; n++) for (String b : CommandBuilders.BOOLS) l.add(n + " " + b);
        if (k == SettingKey.ROLE_SKILL) for (String g : MemberGrants.allKeys()) for (String b : CommandBuilders.BOOLS) l.add(g + " " + b);
        if (k == SettingKey.TNT_GATES) l.add("half");
        if (k == SettingKey.TNT_SPEED || k == SettingKey.TNT_BATCH) l.add("auto");
        if (k == SettingKey.CANNON_PATTERN || k == SettingKey.CANNON_COUNT || k == SettingKey.CANNON_HEIGHT || k == SettingKey.CANNON_DIAMETER)
            for (var pt : io.github.noncontextual.playerecho.weapons.WitherCannonPattern.Pattern.values()) l.add(pt.id);
        if (k == SettingKey.CANNON_TRACKING) l.addAll(List.of("lock_first", "retrack"));
        return l;
    }
}
