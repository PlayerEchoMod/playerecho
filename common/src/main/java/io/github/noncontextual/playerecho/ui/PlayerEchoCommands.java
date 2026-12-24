package io.github.noncontextual.playerecho.ui;

import io.github.noncontextual.playerecho.boss.BossBlockRule;
import io.github.noncontextual.playerecho.boss.JamatoBoss;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderCommands;
import io.github.noncontextual.playerecho.army.LeaderDispatcher;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.Dismissal;
import io.github.noncontextual.playerecho.army.BotProfiles;
import io.github.noncontextual.playerecho.army.NullCrew;
import io.github.noncontextual.playerecho.army.SquadPersons;
import io.github.noncontextual.playerecho.army.Tokens;
import io.github.noncontextual.playerecho.unit.MacePack;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.unit.UnitCap;
import static io.github.noncontextual.playerecho.platform.CommandBuilders.ROOT;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.input.InputGuard;
import io.github.noncontextual.playerecho.weapons.ExplosionRules;
import io.github.noncontextual.playerecho.weapons.OrbitalCannon;
import io.github.noncontextual.playerecho.weapons.WolfCannon;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.world.CarpetFall;
import io.github.noncontextual.playerecho.world.MsptGuard;
import io.github.noncontextual.playerecho.access.Perm;
import io.github.noncontextual.playerecho.platform.Platform;
import io.github.noncontextual.playerecho.platform.CommandBuilders;
import io.github.noncontextual.playerecho.brain.Brain;
import io.github.noncontextual.playerecho.brain.BrainSystem;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.ArgumentBuilder;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.tree.LiteralCommandNode;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandBuildContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import static io.github.noncontextual.playerecho.platform.CommandBuilders.argument;
import static io.github.noncontextual.playerecho.platform.CommandBuilders.literal;
import static io.github.noncontextual.playerecho.platform.CommandBuilders.say;

/**
 * 唯一命令根 /playerecho 与别名 /pecho（docs/COMMANDS.md，AC-NAME-*）。
 */
public final class PlayerEchoCommands {
    public static final String ALIAS = "pecho";

    /** help 条目：组、完整用法（占位 <…>，可选部分单列一条）、说明；单元测试按命令树逐条走（AC-NAME-4） */
    public record HelpEntry(String group, String usage, String text) {
        /** 点击填进聊天栏的部分：到第一个占位为止 */
        public String suggest() {
            int i = usage.indexOf('<');
            return i < 0 ? usage : usage.substring(0, i);
        }
    }

    /** 帮助：领袖类名词的条目由 LeaderCommands.VERBS 生成（同一张表建树），其余名词写在这里（CMDV2-1213） */
    public static final List<HelpEntry> HELP = help();

    private static List<HelpEntry> help() {
        List<HelpEntry> l = new ArrayList<>(List.of(
                new HelpEntry("help", "/playerecho help", "本帮助；help <名词> 只看一组（如 help army）"),
                new HelpEntry("language", "/playerecho language auto", "选择自己看到的界面语言：zh 中文，en 英文，auto 跟随游戏语言（默认）"),
                new HelpEntry("army", "/playerecho army", "打开首领面板（持信物）。领袖命令都是 <名词> [<阵营>] <动词> …：阵营不写 = 手上那件信物的军队；尾部 @<编队> 或 @all")));
        for (LeaderCommands.Verb v : LeaderCommands.VERBS)
            l.add(new HelpEntry(v.noun(), v.path(ROOT), v.text() + (v.usage().get().isEmpty() ? "" : "：" + v.verb() + " " + v.usage().get())));
        l.addAll(List.of(
                new HelpEntry("config", "/playerecho config list", "列出全部设置键与值的写法"),
                new HelpEntry("config", "/playerecho config <键>", "看一个键的写法；config [<阵营>] <键> <值…> 设置（布尔收 on / off / true / false / toggle）"),
                new HelpEntry("config", "/playerecho config carpetfall", "Carpet 假人摔落（后加布尔设置）"),
                new HelpEntry("config", "/playerecho config unitcap", "NULL 上限（1–" + UnitCap.MAX + "）"),
                new HelpEntry("config", "/playerecho config difficulty", "难度预设表；后加 recruit / veteran / elite / ace / perfect / hacker（新兵 … 完全体、黑客，由弱到强）设置。只影响按分布抽等级的熟练度，固定等级的不受影响；黑客 = 全员 T0（测试中），固定等级的也算"),
                new HelpEntry("config", "/playerecho config mspt", "MSPT 保护状态（后加布尔开关，或 <高线> <低线> <秒>）"),
                new HelpEntry("config", "/playerecho config repertoire", "Bot 打法范围"),
                new HelpEntry("config", "/playerecho config slot save <1-3>", "当前打击设置存进槽（可接名字；load <n> / list 同组）"),
                new HelpEntry("give", "/playerecho give totem", "领信物（可接 <阵营>；confirm = 确认解散重发，force = 信物在别人身上也强制重发）"),
                new HelpEntry("give", "/playerecho give orbital stab", "领 Stab Shot（穿刺轨道炮，一次性）"),
                new HelpEntry("give", "/playerecho give orbital nuke", "领 Nuke Shot（核爆轨道炮，一次性）"),
                new HelpEntry("give", "/playerecho give orbital wolf", "领 Wolf Cannon（狼炮，一次性；可接狼数 1–" + WolfCannon.MAX_COUNT + "，默认 " + WolfCannon.DEFAULT_COUNT + "）"),
                new HelpEntry("give", "/playerecho give devtool", "领开发者工具（主手右键打开）"),
                new HelpEntry("summon", "/playerecho summon <名字>", "召唤（现在：boss JamatoP，占 NULL 军，有人带着 NULL 信物时拒绝；名字不分大小写）；后面可接 at <x y z>、target <玩家>"),
                new HelpEntry("summon", "/playerecho summon <名字> remove", "撤下（JamatoP：撤下他与 NULL 军的 Bot，NULL 军空出来、时期还原）"),
                new HelpEntry("crew", "/playerecho crew leave", "退出珍珠投送队员登记（登记由首领在面板邀请、聊天栏点 [加入]）"),
                new HelpEntry("kit", "/playerecho kit", "kit 列表"),
                new HelpEntry("kit", "/playerecho kit give <kit>", "领 kit，后面再写一个在线玩家的名字就发给对方；<kit> 写 类别 编号（兵种 4、自建 3）、自建的名字或内置 id（troop:law_lawman.lettuce）"),
                new HelpEntry("kit", "/playerecho kit eras list", "列出 Kit 家族（可接家族名查看各时期）"),
                new HelpEntry("kit", "/playerecho kit eras give <家族与时期>", "领取指定时期的 Kit（家族与时期用空格分开）"),
                new HelpEntry("kit", "/playerecho kit new <名字>", "把身上的装备存成自建 kit；后面加 ender 连末影箱一起存"),
                new HelpEntry("kit", "/playerecho kit update <kit>", "用身上的装备覆盖一套自建 kit（末影箱不动）"),
                new HelpEntry("kit", "/playerecho kit share <kit>", "拿到一套自建 kit 的分享码，同一个服里可以用它导入"),
                new HelpEntry("kit", "/playerecho kit import <分享码>", "先预览，再点聊天栏的「存成我的 Kit」"),
                new HelpEntry("kit", "/playerecho kit import vexbot", "把服务器目录 vexbot_kits 里的 kit 全部转成世界数据包"),
                new HelpEntry("kit", "/playerecho kit export <kit>", "写成数据包用的 JSON，放在服务器目录 playerecho_export"),
                new HelpEntry("kit", "/playerecho kit delete <kit>", "删除一套自建 kit；还有 Bot 或编制在用时不删"),
                new HelpEntry("kit", "/playerecho kit icon <kit>", "图标换成主手拿的物品，空手恢复默认"),
                new HelpEntry("kit", "/playerecho kit archive faction <faction> <kit>", "归到一个阵营，再输一次取消；归类别写 archive troop <kit>"),
                new HelpEntry("kit", "/playerecho kit plan <plan> <kit>", "选随机方案：none、light、heavy、grunt 或自建方案"),
                new HelpEntry("kit", "/playerecho kit cell <slot> chance <value> <kit>", "单独设置一格：出现概率、数量、替换、耐久"),
                new HelpEntry("kit", "/playerecho kit edit <kit>", "编辑 kit（new / ender / rename 同组）"),
                new HelpEntry("unit", "/playerecho unit <Bot> why", "单个 Bot 诊断：在做什么、打谁、为什么"),
                new HelpEntry("unit", "/playerecho unit <Bot> tier <技能> <内部档值>", "直接改一项技能的内部档值 0–3（3 最强，等于熟练度等级 1；同 habit tier.<技能>；Bot 名可写 all）"),
                new HelpEntry("unit", "/playerecho unit <Bot> habit <路径> <值>", "改习惯"),
                new HelpEntry("unit", "/playerecho unit <Bot> pref <表> <候选> <权重>", "改偏好权重"),
                new HelpEntry("unit", "/playerecho unit list", "列出 NULL"),
                new HelpEntry("unit", "/playerecho unit dismiss", "解散全服所有阵营的 Bot"),
                new HelpEntry("unit", "/playerecho unit spawn <军衔>", "开发测试：在这里直接生成（可加数量）"),
                new HelpEntry("skin", "/playerecho skin export <皮肤>", "打印这个皮肤的签名，整段存成数据包 skins/<名>.json 即可（PNG 皮肤要先等服务器签好；点击复制）"),
                new HelpEntry("demo", "/playerecho demo", "一键演示：以你为中心开 1 座门、出 7 名新兵（restore 恢复原设置）"),
                new HelpEntry("reload", "/playerecho reload", "重载技能 / 风格数据（config/playerecho/ 覆盖 jar）"),
                new HelpEntry("dev", "/playerecho dev", "开发者工具面板（同 dev panel）"),
                new HelpEntry("dev", "/playerecho dev as null army status", "不持信物代某阵营领袖下命令：dev as <阵营> 后接 army / squad / gate / cannon / tnt / config …（编队不写 = @all）"),
                new HelpEntry("dev", "/playerecho dev stab <玩家>", "让玩家用长矛真刺击一次"),
                new HelpEntry("dev", "/playerecho dev spawn <原型>", "快速生成 Bot；全写：<原型> <数量 1–" + DevTools.MAX_COUNT + "> <" + String.join("|", DevTools.TIER_IDS) + "（难度，只对这一批；只影响按分布抽等级的熟练度）> <self|crosshair> [player <Bot>] [kit <套装>] [style <打法>] [skin <皮肤>] [proficiency <熟练度>] [" + BotCommands.TIER_USAGE + "] [team <队伍>]"),
                new HelpEntry("dev", "/playerecho dev spar <选项>", "陪练 1v1（仅限生存 / 冒险；开打会换掉你的背包和装备，kit 带末影箱的连末影箱一起换，结束不恢复）：player <Bot> [kit <套装>] [" + io.github.noncontextual.playerecho.army.BotSelection.TIER_HINT + "]，例 player " + io.github.noncontextual.playerecho.army.Players.DEFAULT_BOT + " kit sword tier 1；dev spar stop 结束"),
                new HelpEntry("dev", "/playerecho dev brain", "brain 汇总（reset / lod）"),
                new HelpEntry("dev", "/playerecho dev human", "拟人统计写日志"),
                new HelpEntry("dev", "/playerecho dev profile dump", "大脑分项剖析：on 清零开始 / off / dump [标签] 排序写日志与 run 目录 CSV"),
                new HelpEntry("dev", "/playerecho dev ticktimes start", "每 tick 耗时：start / mark <阶段> / stop 写 CSV 与 p50/p95/p99/max/>50ms"),
                new HelpEntry("dev", "/playerecho dev debug", "开关：物理审计（stats / seenbox / diag 同类；后加布尔 = 设成那样，不加 = 切换）"),
                new HelpEntry("dev", "/playerecho dev tape <文件名>", "录磁带（off 停）"),
                new HelpEntry("dev", "/playerecho dev mace list", "独立重锤手（dismiss 解散）"),
                new HelpEntry("dev", "/playerecho dev lag <毫秒>", "人为让服务器每 tick 卡这么久（测 MSPT 保护；0 关）"),
                new HelpEntry("dev", "/playerecho dev endtrial <种子>", "末地测量（可加分钟数，默认 15）：本服末地布置首领 + 16 名 Bot，逐 tick 记录写 <存档>/endtrial_<种子>.csv"),
                // 帮助末尾指向进入世界提示（join_notice_1117）
                new HelpEntry("welcome", "/playerecho welcome", "再看一遍进入世界提示")));
        for (var e : BotCommands.help()) l.add(new HelpEntry("bot", e.getKey(), e.getValue()));
        for (var group : List.of(StyleCommands.help(), PoolCommands.help(), FactionCommands.help()))
            for (var e : group) l.add(new HelpEntry(e.getKey().split(" ")[1], e.getKey(), e.getValue()));
        l.add(new HelpEntry("map", "/playerecho map ally <玩家> <类型> <引用>", "地图作者：把一名 Bot、一份编制或一份生成并入这名玩家的个人军队（类型 " + String.join(" / ", MapCommands.KINDS) + "，可加 at <x> <y> <z>）"));
        // 同一名词的条目排在一起（帮助按组打印）
        List<String> order = new ArrayList<>();
        for (HelpEntry e : l) if (!order.contains(e.group())) order.add(e.group());
        l.sort(java.util.Comparator.comparingInt(e -> order.indexOf(e.group())));
        return List.copyOf(l);
    }

    private PlayerEchoCommands() {}

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher, CommandBuildContext access, Commands.CommandSelection env,
                                java.util.function.Supplier<LiteralArgumentBuilder<CommandSourceStack>> development,
                                java.util.function.Consumer<MinecraftServer> afterReload) {
        LiteralCommandNode<CommandSourceStack> root = dispatcher.register(root(development.get(), afterReload));
        dispatcher.register(literal(ALIAS).requires(Perm.op()).executes(root.getCommand()).redirect(root));
    }

    static LiteralArgumentBuilder<CommandSourceStack> root(LiteralArgumentBuilder<CommandSourceStack> development, java.util.function.Consumer<MinecraftServer> afterReload) {
        // 作者 11-06 夜：/playerecho、/pecho 只给管理员（持信物的领袖走右键信物开面板）
        LiteralArgumentBuilder<CommandSourceStack> r = literal(ROOT).requires(Perm.op()).executes(ctx -> {
                    if (!(ctx.getSource().getEntity() instanceof ServerPlayer player)) return help(ctx);
                    EntryPanel.open(player);
                    return 1;
                })
                .then(literal("help").executes(PlayerEchoCommands::help)
                        .then(argument("group", StringArgumentType.word())
                                .suggests((c, b) -> net.minecraft.commands.SharedSuggestionProvider.suggest(HELP.stream().map(HelpEntry::group).distinct(), b))
                                .executes(ctx -> help(ctx.getSource(), StringArgumentType.getString(ctx, "group")))))
                .then(literal("welcome").executes(ctx -> {
                    var p = ctx.getSource().getPlayerOrException();
                    for (Component t : JoinNotice.welcome(p)) p.displayClientMessage(t, false);
                    return 1;
                }))
                .then(literal("language").then(language("zh", "界面固定显示中文")).then(language("en", "界面固定显示英文"))
                        .then(language("auto", "界面语言跟随游戏语言：游戏设为中文时显示中文，其他语言显示英文")));
        for (String noun : LeaderCommands.NOUNS) r.then(LeaderCommands.noun(noun, (p, f) -> { if (f == null) StrikePanel.open(p); else StrikePanel.open(p, LeaderArmy.of(f)); }));
        return r.then(configNode())
                .then(giveNode())
                .then(JamatoBoss.summonNode(SummonPanel::open))
                .then(NullCrew.node())
                .then(StrikeInteractions.kitNode("kit"))
                .then(unitNode())
                .then(BotCommands.node())
                .then(StyleCommands.style())
                .then(StyleCommands.proficiency())
                .then(PoolCommands.names())
                .then(PoolCommands.plan())
                .then(FactionCommands.node())
                .then(MapCommands.node())
                .then(literal("skin").then(literal("export").then(argument("ref", StringArgumentType.greedyString())
                        .suggests((c, b) -> net.minecraft.commands.SharedSuggestionProvider.suggest(io.github.noncontextual.playerecho.army.SoloBots.skins(), b))
                        .executes(PlayerEchoCommands::skinExport))))
                .then(literal("demo").executes(ctx -> say(ctx, "[PlayerEcho] " + UxOps.demo(ctx.getSource().getPlayerOrException())))
                        .then(literal("restore").executes(ctx -> say(ctx, "[PlayerEcho] " + UxOps.demoRestore(ctx.getSource().getPlayerOrException())))))
                .then(literal("reload").executes(ctx -> reload(ctx, afterReload)))
                .then(development);
    }

    private static LiteralArgumentBuilder<CommandSourceStack> language(String id, String done) {
        return literal(id).executes(ctx -> {
            var p = ctx.getSource().getPlayerOrException();
            p.removeTag(English.ZH);
            p.removeTag(English.EN);
            if (id.equals("zh")) p.addTag(English.ZH);
            if (id.equals("en")) p.addTag(English.EN);
            p.containerMenu.sendAllDataToRemote();
            return say(ctx, done);
        });
    }

    /** config：服务器级的键在这里，阵营设置键由 LeaderCommands 按 SettingKey 挂（CMDV2-1213） */
    private static LiteralArgumentBuilder<CommandSourceStack> configNode() {
        LiteralArgumentBuilder<CommandSourceStack> b = literal("config").executes(PlayerEchoCommands::configList)
                .then(literal("list").executes(PlayerEchoCommands::configList))
                .then(carpetfall(literal("carpetfall")))
                .then(literal("unitcap").executes(ctx -> say(ctx, "[PlayerEcho] unitcap = " + UnitCap.get()))
                        .then(argument("n", IntegerArgumentType.integer(1, UnitCap.MAX)).executes(ctx ->
                                say(ctx, "[PlayerEcho] unitcap = " + UnitCap.set(IntegerArgumentType.getInteger(ctx, "n")), true))))
                .then(difficulty(literal("difficulty")))
                .then(repertoire(literal("repertoire")))
                .then(mspt(literal("mspt")))
                .then(slot(literal("slot")))
                .then(literal("explosion")
                        .then(toggle("drops", () -> ExplosionRules.drops, () -> ExplosionRules.toggleDrops(DevTools::resync)))
                        .then(toggle("tnt", () -> ExplosionRules.tntTerrain, () -> ExplosionRules.toggleTnt(DevTools::resync)))
                        .then(toggle("orbital", () -> ExplosionRules.orbitalTerrain, () -> ExplosionRules.toggleOrbital(DevTools::resync)))
                        .then(toggle("cannon", () -> ExplosionRules.cannonTerrain, () -> ExplosionRules.toggleCannon(DevTools::resync))))
                .then(literal("bossblocks")
                        .then(toggle("place", () -> BossBlockRule.PLACE.enabled, () -> BossBlockRule.PLACE.toggle(DevTools::resync)))
                        .then(toggle("dig", () -> BossBlockRule.DIG.enabled, () -> BossBlockRule.DIG.toggle(DevTools::resync))));
        LeaderCommands.config(b);
        return b;
    }

    private static int configList(CommandContext<CommandSourceStack> ctx) {
        StringBuilder t = new StringBuilder("[PlayerEcho] /pecho config [<阵营>] <键> <值>（布尔收 on / off / true / false / toggle）：");
        for (String l : LeaderCommands.configLines()) t.append("\n  ").append(l);
        t.append("\n服务器：carpetfall <布尔>、unitcap <1–").append(UnitCap.MAX).append(">、difficulty <预设>、mspt <布尔>|<高线> <低线> <秒>、repertoire <打法>、explosion drops|tnt|orbital|cannon <布尔>、bossblocks place|dig <布尔>、slot save|load|list");
        return say(ctx, t.toString());
    }

    /** give：领物品（信物、轨道炮 / 狼炮钓竿、开发者工具） */
    private static LiteralArgumentBuilder<CommandSourceStack> giveNode() {
        return literal("give")
                // 领信物（design/army_model.md §2.3）：不写阵营 = NULL。confirm = 第二次点击（会解散一支有兵的军队时要）；
                // force = 信物在别人身上（在线）也接管（TOKOFF1213：下线的不用 force）
                .then(literal("totem").executes(ctx -> totem(ctx, LeaderArmy.ROOT_KEYED, ""))
                        .then(literal("confirm").executes(ctx -> totem(ctx, LeaderArmy.ROOT_KEYED, "confirm")))
                        .then(literal("force").executes(ctx -> totem(ctx, LeaderArmy.ROOT_KEYED, "force")))
                        .then(argument("faction", StringArgumentType.word())
                                .suggests((c, b) -> { for (String f : LeaderDispatcher.factions()) b.suggest(f); return b.buildFuture(); })
                                .executes(ctx -> totem(ctx, StringArgumentType.getString(ctx, "faction"), ""))
                                .then(literal("confirm").executes(ctx -> totem(ctx, StringArgumentType.getString(ctx, "faction"), "confirm")))
                                .then(literal("force").executes(ctx -> totem(ctx, StringArgumentType.getString(ctx, "faction"), "force")))))
                .then(orbitalNode())
                .then(literal("devtool").executes(DevToolCommands.TOOL));
    }

    /** unit：单兵诊断与改习惯；list / dismiss / spawn 是全服（所有阵营）的开发命令 */
    private static LiteralArgumentBuilder<CommandSourceStack> unitNode() {
        return literal("unit")
                .then(literal("list").executes(ctx -> NullArmy.listCommand(ctx.getSource())))
                .then(literal("dismiss").executes(ctx -> {
                    int n = Dismissal.dismissAll(ctx.getSource().getServer());
                    ctx.getSource().sendSuccess(() -> Component.literal("[PlayerEcho] 已解散 " + n + " 名"), true);
                    return n;
                }))
                // 开发服测试用：在命令执行位置生成，不经待命区
                .then(literal("spawn").then(argument("rank", StringArgumentType.word())
                        .suggests((c, b) -> {
                            // 兵种键来自各阵营的 roster（NULL 的四个在前）；兵进执行者那支军队，那支军队没有的键会被拒绝
                            java.util.Set<String> keys = new java.util.LinkedHashSet<>();
                            for (String f : io.github.noncontextual.playerecho.brain.data.ContentRegistry.get().factionIds())
                                for (var k : io.github.noncontextual.playerecho.army.Roster.all(f)) keys.add(k.key());
                            for (String k : keys) b.suggest(k);
                            for (var person : SquadPersons.ALL) b.suggest(person.id());
                            return b.buildFuture();
                        })
                        .executes(ctx -> NullArmy.spawnHere(ctx.getSource(), StringArgumentType.getString(ctx, "rank"), 1))
                        .then(argument("n", IntegerArgumentType.integer(1, UnitCap.MAX))
                                .executes(ctx -> NullArmy.spawnHere(ctx.getSource(), StringArgumentType.getString(ctx, "rank"),
                                        IntegerArgumentType.getInteger(ctx, "n"))))))
                .then(unitArg()
                        .then(literal("habit").then(argument("path", StringArgumentType.word()).then(argument("value", StringArgumentType.word())
                                .executes(ctx -> habit(ctx, unit(ctx), StringArgumentType.getString(ctx, "path"), StringArgumentType.getString(ctx, "value"))))))
                        .then(literal("tier").then(argument("skill", StringArgumentType.word()).then(argument("tier", DoubleArgumentType.doubleArg(0, 3))
                                .executes(ctx -> habit(ctx, unit(ctx), "tier." + StringArgumentType.getString(ctx, "skill"),
                                        num(DoubleArgumentType.getDouble(ctx, "tier")))))))
                        .then(prefTail(ctx -> unit(ctx)))
                        .then(literal("why").executes(ctx -> why(ctx.getSource(), unit(ctx)))));
    }

    // ---------------- 易用性包（0.8.0 part 9，design/ux_package_design.md） ----------------

    private static LiteralArgumentBuilder<CommandSourceStack> repertoire(LiteralArgumentBuilder<CommandSourceStack> b) {
        b.executes(ctx -> say(ctx, "[PlayerEcho] 打法：" + io.github.noncontextual.playerecho.brain.assign.Repertoire.current().label()));
        for (var option : io.github.noncontextual.playerecho.brain.assign.Repertoire.OPTIONS)
            b.then(literal(option.id()).executes(ctx -> say(ctx, "[PlayerEcho] " + UxSettings.setRepertoire(option), true)));
        return b;
    }

    private static LiteralArgumentBuilder<CommandSourceStack> difficulty(LiteralArgumentBuilder<CommandSourceStack> b) {
        b.executes(ctx -> {
            var cur = io.github.noncontextual.playerecho.brain.data.Difficulty.current();
            StringBuilder t = new StringBuilder("[PlayerEcho] " + cur.label + "（" + cur.id + "）");
            for (var p : io.github.noncontextual.playerecho.brain.data.Difficulty.Preset.values())
                t.append("\n  ").append(p == cur ? "▶ " : "  ").append(p.id).append(" ").append(p.label).append("：").append(StrikeDifficultyPage.levels(p));
            return say(ctx, t.toString());
        });
        for (var p : io.github.noncontextual.playerecho.brain.data.Difficulty.Preset.values())
            b.then(literal(p.id).executes(ctx -> say(ctx, "[PlayerEcho] " + UxSettings.setDifficulty(p), true)));
        return b;
    }

    private static LiteralArgumentBuilder<CommandSourceStack> mspt(LiteralArgumentBuilder<CommandSourceStack> b) {
        return b.executes(ctx -> say(ctx, "[PlayerEcho] MSPT 保护：" + MsptGuard.describe()))
                .then(CommandBuilders.boolArg("on").executes(ctx -> {
                    Boolean on = CommandBuilders.bool(StringArgumentType.getString(ctx, "on"), MsptGuard.STATE.enabled);
                    return on == null ? say(ctx, "[PlayerEcho] 用法：/pecho config mspt " + CommandBuilders.BOOL_USE + " | <高线> <低线> <秒>") : msptSet(ctx, on);
                }))
                .then(argument("high", DoubleArgumentType.doubleArg(1, 1000)).then(argument("low", DoubleArgumentType.doubleArg(1, 1000))
                        .then(argument("seconds", IntegerArgumentType.integer(1, 60)).executes(ctx -> {
                            double hi = DoubleArgumentType.getDouble(ctx, "high"), lo = DoubleArgumentType.getDouble(ctx, "low");
                            if (lo >= hi) return say(ctx, "[PlayerEcho] 低线要小于高线");
                            return say(ctx, "[PlayerEcho] " + UxSettings.configureMspt(true, hi, lo, IntegerArgumentType.getInteger(ctx, "seconds")), true);
                        }))));
    }

    private static int msptSet(CommandContext<CommandSourceStack> ctx, boolean on) {
        return say(ctx, "[PlayerEcho] " + UxSettings.setMsptEnabled(on), true);
    }

    private static LiteralArgumentBuilder<CommandSourceStack> slot(LiteralArgumentBuilder<CommandSourceStack> b) {
        var n = argument("n", IntegerArgumentType.integer(1, UxSettings.SLOT_COUNT));
        return b.then(literal("list").executes(ctx -> say(ctx, "[PlayerEcho] " + UxOps.listSlots(ctx.getSource().getPlayerOrException()))))
                .then(literal("save").then(argument("n", IntegerArgumentType.integer(1, UxSettings.SLOT_COUNT))
                        .executes(ctx -> say(ctx, "[PlayerEcho] " + UxOps.saveSlot(ctx.getSource().getPlayerOrException(), IntegerArgumentType.getInteger(ctx, "n"), null)))
                        .then(argument("name", StringArgumentType.greedyString()).executes(ctx -> say(ctx, "[PlayerEcho] "
                                + UxOps.saveSlot(ctx.getSource().getPlayerOrException(), IntegerArgumentType.getInteger(ctx, "n"), StringArgumentType.getString(ctx, "name")))))))
                .then(literal("load").then(n.executes(ctx -> say(ctx, "[PlayerEcho] " + UxOps.loadSlot(ctx.getSource().getPlayerOrException(),
                        IntegerArgumentType.getInteger(ctx, "n"))))));
    }

    // ---------------- 组 ----------------

    /** army totem：领一支军队的信物（Tokens.claim 的命令入口）。mode = "" / "confirm" / "force" */
    private static int totem(CommandContext<CommandSourceStack> ctx, String faction, String mode) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerPlayer p = ctx.getSource().getPlayerOrException();
        if (!LeaderDispatcher.factions().contains(faction)) {
            ctx.getSource().sendFailure(Component.literal("没有这个阵营：" + faction));
            return 0;
        }
        Tokens.Claim claim = Tokens.claim(p, LeaderArmy.of(faction), !mode.isEmpty(), mode.equals("force"));
        if (!claim.done()) {
            ctx.getSource().sendFailure(Component.literal(claim.line().replace("再点一次：", "命令末尾加 confirm 再执行：")
                    + (claim.branch() == Tokens.Branch.REFUSED ? "（管理员可在命令末尾加 force 强制重发）" : "")));
            return 0;
        }
        String name = claim.token().getHoverName().getString();
        Tokens.toHand(p, claim.token());
        ctx.getSource().sendSuccess(() -> Component.literal("已领取 " + name), false);
        return 1;
    }

    /** orbital 组（design/orbital_wolf_cannon_1124.md §4），管理员：领轨道炮 / 狼炮钓竿 */
    private static LiteralArgumentBuilder<CommandSourceStack> orbitalNode() {
        return literal("orbital")
                .then(literal(OrbitalCannon.STAB).executes(ctx -> giveRod(ctx, OrbitalCannon.rod(OrbitalCannon.STAB))))
                .then(literal(OrbitalCannon.NUKE).executes(ctx -> giveRod(ctx, OrbitalCannon.rod(OrbitalCannon.NUKE))))
                .then(literal("wolf").executes(ctx -> giveRod(ctx, WolfCannon.rod(WolfCannon.DEFAULT_COUNT)))
                        .then(argument("count", IntegerArgumentType.integer(1, WolfCannon.MAX_COUNT))
                                .executes(ctx -> giveRod(ctx, WolfCannon.rod(IntegerArgumentType.getInteger(ctx, "count"))))));
    }

    private static int giveRod(CommandContext<CommandSourceStack> ctx, net.minecraft.world.item.ItemStack rod) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        var p = ctx.getSource().getPlayerOrException();
        String name = rod.getHoverName().getString();
        p.addItem(rod);
        return say(ctx, "已领取 " + name);
    }

    private static LiteralArgumentBuilder<CommandSourceStack> carpetfall(LiteralArgumentBuilder<CommandSourceStack> b) {
        return b.executes(ctx -> say(ctx, "[PlayerEcho] " + CarpetFall.describe()))
                .then(CommandBuilders.boolArg("on").executes(ctx -> {
                    Boolean on = CommandBuilders.bool(StringArgumentType.getString(ctx, "on"), CarpetFall.fakeFall());
                    if (on == null) return say(ctx, "[PlayerEcho] 用法：/pecho config carpetfall " + CommandBuilders.BOOL_USE);
                    return say(ctx, "[PlayerEcho] " + CarpetFall.set(ctx.getSource().getServer(), on), true);
                }));
    }

    /** 面板上的一个全服开关：不带值报当前状态，值和现在一样时不动 */
    private static LiteralArgumentBuilder<CommandSourceStack> toggle(String key, java.util.function.BooleanSupplier now, java.util.function.Supplier<String> flip) {
        return literal(key).executes(ctx -> say(ctx, "[PlayerEcho] " + key + "：" + (now.getAsBoolean() ? "开" : "关")))
                .then(CommandBuilders.boolArg("on").executes(ctx -> {
                    Boolean on = CommandBuilders.bool(StringArgumentType.getString(ctx, "on"), now.getAsBoolean());
                    if (on == null) return say(ctx, "[PlayerEcho] 要写 " + CommandBuilders.BOOL_USE);
                    if (on == now.getAsBoolean()) return say(ctx, "[PlayerEcho] " + key + " 已经是" + (on ? "开" : "关"));
                    String reply = flip.get();
                    ArmyPanels.refreshAfterCommand(ctx.getSource().getServer());
                    return say(ctx, "[PlayerEcho] " + reply, true);
                }));
    }

    private interface UnitName {
        String get(CommandContext<CommandSourceStack> ctx);
    }

    private static ArgumentBuilder<CommandSourceStack, ?> prefTail(UnitName unit) {
        var weight = argument("weight", DoubleArgumentType.doubleArg(0)).executes(ctx -> {
            String u = unit.get(ctx), table = StringArgumentType.getString(ctx, "table"), cand = StringArgumentType.getString(ctx, "candidate");
            double w = DoubleArgumentType.getDouble(ctx, "weight");
            int n = NullArmy.setPref(u, table, cand, w);
            String msg = "[pref] " + u + " " + table + "." + cand + " = " + w + "（" + n + " 名）";
            ctx.getSource().sendSuccess(() -> Component.literal(msg), false);
            ModLog.LOG.info(msg);
            return n;
        });
        return literal("pref").then(argument("table", StringArgumentType.word()).then(argument("candidate", StringArgumentType.string()).then(weight)));
    }

    private static com.mojang.brigadier.builder.RequiredArgumentBuilder<CommandSourceStack, String> unitArg() {
        return argument("unit", StringArgumentType.word()).suggests((c, b) -> {
            b.suggest("all");
            for (String n : NullArmy.unitNames()) b.suggest(n);
            for (String n : Dismissal.fighterNames()) b.suggest(n);
            return b.buildFuture();
        });
    }

    private static String unit(CommandContext<CommandSourceStack> ctx) {
        return StringArgumentType.getString(ctx, "unit");
    }

    private static String num(double v) {
        return v == Math.rint(v) ? String.valueOf((long) v) : String.valueOf(v);
    }

    // ---------------- 执行 ----------------

    static int help(CommandContext<CommandSourceStack> ctx) {
        return help(ctx.getSource(), null);
    }

    /** only = 只列这一组（help <组>）；null = 全部 */
    static int help(CommandSourceStack src, String only) {
        List<HelpEntry> shown = HELP.stream().filter(e -> only == null || e.group().equalsIgnoreCase(only)).toList();
        if (shown.isEmpty()) {
            src.sendFailure(Component.literal("没有这一组：" + only + "；可用：" + String.join(" / ", HELP.stream().map(HelpEntry::group).distinct().toList())));
            return 0;
        }
        src.sendSuccess(() -> Component.literal("PlayerEcho 命令（/pecho 同 /playerecho；点一条填进聊天栏）").withStyle(ChatFormatting.GOLD), false);
        String group = null;
        for (HelpEntry e : shown) {
            if (!e.group().equals(group)) {
                group = e.group();
                String g = group;
                src.sendSuccess(() -> Component.literal("[" + g + "]").withStyle(ChatFormatting.YELLOW), false);
            }
            MutableComponent line = Component.literal("  " + e.usage()).withStyle(s -> s.withColor(ChatFormatting.AQUA)
                    .withClickEvent(new ClickEvent.SuggestCommand(e.suggest()))
                    .withHoverEvent(new HoverEvent.ShowText(Component.literal(e.text()))));
            Component full = line.append(Component.literal("  " + e.text()).withStyle(ChatFormatting.GRAY));
            src.sendSuccess(() -> full, false);
        }
        return shown.size();
    }

    private static int skinExport(CommandContext<CommandSourceStack> ctx) {
        var owner = ctx.getSource().getPlayer() == null ? null : ctx.getSource().getPlayer().getUUID();
        var out = io.github.noncontextual.playerecho.army.SoloBots.export(owner, StringArgumentType.getString(ctx, "ref"));
        if (out.json() == null) {
            ctx.getSource().sendFailure(Component.literal("[PlayerEcho] " + out.problem()));
            return 0;
        }
        ctx.getSource().sendSuccess(() -> Component.literal(out.json()).withStyle(s -> s.withClickEvent(new ClickEvent.CopyToClipboard(out.json()))
                .withHoverEvent(new HoverEvent.ShowText(Component.literal("点击复制")))), false);
        return 1;
    }

    private static int habit(CommandContext<CommandSourceStack> ctx, String unit, String path, String v) {
        int n;
        try {
            n = NullArmy.setHabit(unit, path, v);
        } catch (IllegalArgumentException ex) {
            ctx.getSource().sendFailure(Component.literal("[PlayerEcho] " + ex.getMessage()));
            return 0;
        }
        String msg = "[habit] " + unit + " " + path + " = " + v + "（" + n + " 名）";
        ctx.getSource().sendSuccess(() -> Component.literal(msg), false);
        ModLog.LOG.info(msg);
        return n;
    }

    private static int reload(CommandContext<CommandSourceStack> ctx, java.util.function.Consumer<MinecraftServer> afterReload) {
        java.nio.file.Path dir = Platform.I.configDir().resolve(ROOT);
        List<String> errors;
        try {
            errors = DataReload.reload(ContentRegistry.overlay(dir, ContentRegistry.classpath()));
        } catch (IOException ex) {
            ctx.getSource().sendFailure(Component.literal("[reload] " + ex.getMessage()));
            return 0;
        }
        if (!errors.isEmpty()) {
            ctx.getSource().sendFailure(Component.literal("[reload] " + errors.size() + " 个错误，保留旧数据："));
            for (String e : errors) ctx.getSource().sendFailure(Component.literal("  " + e));
            return 0;
        }
        ContentRegistry r = ContentRegistry.get();
        afterReload.accept(ctx.getSource().getServer());
        return say(ctx, "[reload] " + r.skills.size() + " 个技能、" + r.factionIds().size() + " 个阵营；覆盖目录 " + dir
                + (java.nio.file.Files.isDirectory(dir) ? "" : "（不存在，全部用 jar 内版本）") + "；" + DataReload.APPLIED);
    }

    /** 单兵诊断（docs/COMMANDS.md §3，AC-NAME-8）：5 行，依次 宿主 / 赢家 / 授予 / 目标 / 原因 */
    static int why(CommandSourceStack src, String name) {
        if (name.equals("all")) {
            src.sendFailure(Component.literal("[why] 只接受一个 Bot 名"));
            return 0;
        }
        MinecraftServer server = src.getServer();
        ServerPlayer p = BotProfiles.online(server, name);
        UUID id = p == null ? null : p.getUUID();
        Brain.Why w = id == null ? null : BrainSystem.why(id);
        if (w == null) {
            src.sendFailure(Component.literal("[why] " + name + (id == null ? " 不在线" : !BrainSystem.registered(id) ? " 没有大脑（未注册或出错后已注销）"
                    : " 还没决策过（待命 / 刚换宿主）") + "；在军中 " + (id != null && NullArmy.soldier(id) != null)));
            return 0;
        }
        BotUnit s = NullArmy.soldier(id);
        MacePack mace = MacePack.LIVE.get(id);
        String kind = s == null ? "未知" : s.standalone() ? "独立重锤手（指挥官大脑）" : "档案 " + s.profile() + (!s.spec.placement().troop() ? "（人物，指挥官大脑）" : "");
        List<String> out = new ArrayList<>();
        out.add("宿主 " + name + "：" + kind + "（" + BrainSystem.hostName(id) + (mace != null ? "，锤战组（背包里有锤）" : "") + "）；情境 " + w.situation());
        out.add("赢家（上一 tick 优先级最高的授予）：" + (w.winner() == null ? "无" : w.winner()));
        out.add("授予 " + w.grants().size() + " 捆：" + (w.grants().isEmpty() ? "无" : String.join("、", w.grants())) + "；被拒 " + w.denied() + " 捆");
        Entity t = w.targetId() < 0 ? null : p.level().getEntity(w.targetId());
        out.add("目标：" + (w.targetId() < 0 ? "无" : (t == null ? "#" + w.targetId() : t.getName().getString())
                + String.format(Locale.ROOT, "，%.1f 格，%s%s", w.targetDist(), w.targetVisible() ? "看得见" : "看不见", w.targetBlocking() ? "，举盾" : "")));
        out.add("原因：" + targetWhy(s, mace, server.getTickCount()));
        if (mace != null && s != null) out.addAll(followWhy(p, s, mace));
        out.add(InputGuard.why(BotInput.of(p)));
        out.add("快捷栏：" + BotInput.of(p).hotbar.summary());
        for (String l : out) src.sendSuccess(() -> Component.literal(l), false);
        return 1;
    }

    /** 锤兵宿主（指挥官 / 独立重锤手）的跟随诊断（作者 10-31「指挥官跟随我很迟钝」）：跟随本 tick 走哪一支、首领、站位、站定门槛、空闲风格、命令 */
    private static List<String> followWhy(ServerPlayer p, BotUnit s, MacePack mace) {
        List<String> out = new ArrayList<>();
        var snap = mace.snap;
        if (snap == null) return out;
        var h = mace.habits.profile();
        String branch = switch (mace.followWhy()) {
            case "target", "busy" -> "有目标或空中技能占着，不跟";
            case "unprobed" -> "本 tick 没探测，不跟";
            case "noLeader" -> "不知道首领在哪，不跟";
            case "air" -> "在空中，落地再跟";
            case "move" -> "走向站位";
            case "listen" -> "听到喊话，转头看";
            case "portal" -> "跟首领过门";
            case "wander" -> "已到站位，在站位闲着";
            case "pause" -> "归队前停顿";
            case "none" -> "命令层没给站位";
            default -> mace.followWhy();
        };
        out.add("跟随：" + branch + (mace.followWhyTick() == snap.tick ? "" : "（跟随本 tick 没被调度：" + gates(mace) + "）"));
        out.add("首领：" + (mace.master == null ? "无" : mace.master.getName().getString()));
        var c = s.command;
        var st = c.settled();
        var o = s.order();
        out.add("站位：" + (o == null || o.dest() == null ? "无" : String.format(Locale.ROOT, "%.1f 格外，%s", o.dest().sub(new io.github.noncontextual.playerecho.brain.core.Vec3(p.getX(), p.getY(), p.getZ())).length(),
                o.move() ? "要走" : "不走")) + "；" + (c.homing() ? "跟过去中" : "已到站位")
                + (st == null || mace.master == null ? "" : String.format(Locale.ROOT, "，首领离站位点 %.1f / 门槛 %.1f（半径 %.1f × %.2f）",
                Math.hypot(mace.master.getX() - st.x(), mace.master.getZ() - st.z()), c.homeRadius() * c.settleK(), c.homeRadius(), c.settleK())));
        var army = LeaderArmy.nul();
        int sq = army.squadOf(p.getName().getString());
        var state = army.squads[sq] == null ? null : army.squads[sq].state;
        out.add("命令：编队 " + sq + (state == null ? "" : "，交战 " + state.stance() + "，移动 " + state.order().type() + "，首要目标 " + army.primaryPick.primary(sq).size() + " 名")
                + "；仪态 " + String.join("、", SquadCards.postureLines(army.equip(sq), army.ceremony(sq))).replace("仪态 ", "") + "；锚点 " + s.view.anchor()
                + (c.held() ? "；待命（hold）" : ""));
        out.add("空闲：风格 " + h.str("idle.style", "lookAround") + (mace.idle != null && mace.idle.afk() ? "，挂机中" : ""));
        return out;
    }

    private static String gates(MacePack mace) {
        long t = mace.snap.tick;
        List<String> g = new ArrayList<>();
        if (mace.loadout.active()) g.add("换装");
        if (mace.busy()) g.add("技能占用");
        if (mace.sustain.active(t)) g.add("吃东西");
        if (mace.descend.active()) g.add("下高处");
        if (mace.recovery.active()) g.add("落地恢复");
        return g.isEmpty() ? "别的技能赢了" : String.join("、", g);
    }

    private static String targetWhy(BotUnit s, MacePack mace, long now) {
        if (s == null) return "没有 NULL 目标策略";
        var policy = s.targeting;
        String current = policy.current() < 0 ? s.command.hunt() != null ? "显式命令搜索中，尚未获取" : "当前无目标"
                : "当前 #" + policy.current() + "，来源 " + policy.source();
        return policy.lastAcquiredTick() == Long.MIN_VALUE ? current + "；尚未获取过目标"
                : current + "；最近获取 " + policy.lastAcquiredSource() + "（" + (now - policy.lastAcquiredTick()) + " tick 前）";
    }
}
