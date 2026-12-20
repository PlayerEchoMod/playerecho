package io.github.noncontextual.playerecho.ui;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderDispatcher;
import io.github.noncontextual.playerecho.army.Squad;
import io.github.noncontextual.playerecho.boss.CustomFactions;
import io.github.noncontextual.playerecho.boss.CustomFactions.Edit;
import io.github.noncontextual.playerecho.boss.FactionTemplate;
import io.github.noncontextual.playerecho.boss.FactionTemplateLoader;
import io.github.noncontextual.playerecho.boss.HumanMaintain;
import io.github.noncontextual.playerecho.kits.FactionDefs;
import io.github.noncontextual.playerecho.platform.CommandBuilders;
import io.github.noncontextual.playerecho.unit.Position;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerPlayer;

import static io.github.noncontextual.playerecho.platform.CommandBuilders.argument;
import static io.github.noncontextual.playerecho.platform.CommandBuilders.literal;

/** /playerecho faction：对应军队目录与编队、位置、兵种替换、军队技能各页。改法和面板同一份，写盘走 {@link CustomFactions#write} */
final class FactionCommands {
    private FactionCommands() {}

    private static final String DEFAULT = "default", NONE = "none", REMOVE = "remove";

    /** 改完的编辑与回执里「… 的」后面的话 */
    private record Next(Edit edit, String text) {}

    private interface Change {
        Next of(CommandContext<CommandSourceStack> ctx, ServerPlayer p, Edit e);
    }

    private interface SquadChange {
        Next of(CommandContext<CommandSourceStack> ctx, ServerPlayer p, Edit e, int squad);
    }

    private interface RowChange {
        Next of(CommandContext<CommandSourceStack> ctx, ServerPlayer p, Edit e, int squad, Position row);
    }

    static LiteralArgumentBuilder<CommandSourceStack> node() {
        return literal("faction")
                .then(literal("copy").then(entry(false).then(EntryCommands.last("name", p -> List.of(), (ctx, p) -> {
                    FactionTemplate from = find(p.getUUID(), word(ctx, "entry"), false);
                    String name = freeName(p.getUUID(), word(ctx, "name"), null);
                    return create(p.getUUID(), CustomFactions.copy(p.getUUID(), from, name).edit(), name + "，编队和 " + from.name() + " 一样");
                }))))
                .then(literal("new").then(EntryCommands.last("name", p -> List.of(), (ctx, p) -> {
                    String name = freeName(p.getUUID(), word(ctx, "name"), null);
                    return create(p.getUUID(), CustomFactions.blank(p.getUUID(), name), name + "，有一支空编队");
                })))
                .then(literal("rename").then(entry(true).then(EntryCommands.last("name", p -> List.of(), edit(true, (ctx, p, e) -> {
                    String name = freeName(p.getUUID(), word(ctx, "name"), e.template().id());
                    return new Next(e.with(e.template().withName(name)), "名字已保存");
                })))))
                .then(literal("delete").then(EntryCommands.last("entry", p -> names(p, true), (ctx, p) -> {
                    Edit saved = saved(p, word(ctx, "entry"), true);
                    write(p.getUUID(), saved, null);
                    return "已删除军队 " + saved.template().name();
                })))
                .then(literal("icon").then(EntryCommands.last("entry", p -> names(p, true), edit(true, (ctx, p, e) -> {
                    var held = p.getMainHandItem();
                    String id = held.isEmpty() ? null : BuiltInRegistries.ITEM.getKey(held.getItem()).toString();
                    return new Next(e.with(e.template().withIcon(id)), id == null ? "图标已恢复默认" : "图标已换成 " + held.getItem().getName(held).getString());
                }))))
                .then(literal("apply").then(EntryCommands.last("entry", p -> names(p, false), (ctx, p) -> {
                    FactionTemplate t = find(p.getUUID(), word(ctx, "entry"), false);
                    if (FactionTemplateLoader.builtin(t.id()) == null || t.army() == null) throw new IllegalArgumentException("只能套用内置军队的编制");
                    return PanelLore.tr("faction.applied", HumanMaintain.apply(LeaderArmy.of(t.army()), t)).getString();
                })))
                .then(literal("maintain").then(maintain()))
                .then(literal("replace").then(entry(false).then(argument("troop", StringArgumentType.string()).suggests(FactionCommands::troops)
                        .then(EntryCommands.last("value", p -> bots(p, DEFAULT, REMOVE), edit(false, FactionCommands::replace))))))
                .then(literal("leaderkit").then(entry(true).then(EntryCommands.last("value", p -> List.of(NONE), edit(true, (ctx, p, e) -> {
                    String text = word(ctx, "value");
                    if (text.equals(NONE)) return new Next(e.with(e.template().withLeaderKit(null)), "首领装备已清除");
                    return new Next(e.with(e.template().withLeaderKit(BotEntryCommands.kit(p, text))), "首领装备：" + text);
                })))))
                .then(literal("skill").then(entry(true).then(argument("skill", StringArgumentType.word()).suggests(KitCommands.suggest(p -> FactionTemplate.FACTION_SKILLS))
                        .then(CommandBuilders.boolArg("on").executes(EntryCommands.act(edit(true, (ctx, p, e) -> {
                            String key = word(ctx, "skill");
                            if (!FactionTemplate.FACTION_SKILLS.contains(key)) throw new IllegalArgumentException("只能写 " + String.join("、", FactionTemplate.FACTION_SKILLS));
                            var next = new ArrayList<>(e.template().factionSkills());
                            boolean on = bool(ctx, next.remove(key));
                            if (on) next.add(key);
                            return new Next(e.with(e.template().withFactionSkills(next)), FactionSkillsPage.label(key) + "：" + (on ? "开" : "关"));
                        })))))))
                .then(literal("squad").then(entry(false)
                        .then(literal("add").executes(EntryCommands.act(edit(true, (ctx, p, e) -> {
                            var squads = new ArrayList<>(e.template().squads());
                            if (squads.size() >= Squad.NUMBERED) throw new IllegalArgumentException(PanelLore.tr("faction.full").getString());
                            squads.add(FactionTemplateLoader.emptySquad());
                            return new Next(e.with(e.template().withSquads(squads)), "第 " + squads.size() + " 队已添加");
                        }))))
                        .then(squad())));
    }

    /** 正在指挥的那支军队各行的维持在场数：不带行名时列出来 */
    private static RequiredArgumentBuilder<CommandSourceStack, String> maintain() {
        return argument("army", StringArgumentType.word()).suggests(KitCommands.suggest(p -> LeaderDispatcher.factions())).executes(EntryCommands.act((ctx, p) -> {
            List<String> rows = new ArrayList<>();
            for (var row : HumanMaintain.rows(army(ctx))) rows.add(row.id() + "：" + botName(p, row.bot()) + " " + (row.field() == null ? "不参与" : row.field() + " 名"));
            return "维持在场：" + (rows.isEmpty() ? "这支军队没有可以设置的 Bot" : String.join("、", rows));
        }))
                .then(literal("reset").executes(EntryCommands.act((ctx, p) -> "已把 " + HumanMaintain.apply(army(ctx)) + " 行恢复为编制里的数量")))
                .then(literal("set").then(argument("row", StringArgumentType.word()).suggests((ctx, b) -> KitCommands.suggest(p -> LeaderDispatcher.factions().contains(word(ctx, "army"))
                                ? HumanMaintain.rows(army(ctx)).stream().map(HumanMaintain.Row::id).toList() : List.<String>of()).getSuggestions(ctx, b))
                        .then(argument("n", IntegerArgumentType.integer(0, HumanMaintain.MAX)).executes(EntryCommands.act((ctx, p) -> {
                            String row = word(ctx, "row");
                            int n = IntegerArgumentType.getInteger(ctx, "n");
                            if (HumanMaintain.rows(army(ctx)).stream().noneMatch(r -> r.id().equals(row))) throw new IllegalArgumentException("没有 " + row + " 这一行");
                            HumanMaintain.set(army(ctx), row, n);
                            return row + " 维持在场 " + n + " 名";
                        })))));
    }

    private static LeaderArmy army(CommandContext<CommandSourceStack> ctx) {
        String id = word(ctx, "army");
        if (!LeaderDispatcher.factions().contains(id)) throw new IllegalArgumentException("没有军队「" + id + "」，只能写 " + String.join("、", LeaderDispatcher.factions()));
        return LeaderArmy.of(id);
    }

    // ---------------- 编队 ----------------

    private static RequiredArgumentBuilder<CommandSourceStack, Integer> squad() {
        var node = argument("squad", IntegerArgumentType.integer(1, Squad.NUMBERED)).executes(EntryCommands.act((ctx, p) -> {
            Edit e = saved(p, word(ctx, "entry"), false);
            int at = squadAt(ctx, e);
            var shown = e.effective();
            List<String> rows = new ArrayList<>();
            for (var row : FactionEditor.squad(e, at).positions())
                rows.add(row.id() + "：" + botName(p, FactionEditor.ref(e, shown, at, row)) + " ×" + FactionEditor.count(shown, at, row.id()) + (row.leads() ? "（首领）" : ""));
            return e.template().name() + " 第 " + (at + 1) + " 队：" + (rows.isEmpty() ? "没有 Bot" : String.join("、", rows));
        }));
        node.then(literal(REMOVE).executes(EntryCommands.act(inSquad(true, (ctx, p, e, at) -> {
            if (e.template().squads().size() <= 1) throw new IllegalArgumentException(PanelLore.tr("faction.last").getString());
            return new Next(e.removeSquad(at), "已删除，后面的编队往前移一位");
        }))));
        node.then(literal("era").then(EntryCommands.last("value", p -> List.of(NONE), inSquad(true, (ctx, p, e, at) -> {
            String id = word(ctx, "value"), army = e.template().army();
            var ids = FactionDefs.leaderIds(army);
            if (!id.equals(NONE) && !ids.contains(id)) throw new IllegalArgumentException("时期只能写 none、" + String.join("、", ids));
            return new Next(e.withSquad(at, FactionEditor.squad(e, at).withPreset(id.equals(NONE) ? null : id)), "时期：" + (id.equals(NONE) ? "无" : FactionDefs.leader(army, id).label()));
        }))));
        node.then(literal("entrance").then(EntryCommands.last("value", p -> modes(List.of(FactionTemplate.Mode.values())), inSquad(true, (ctx, p, e, at) -> {
            var s = FactionEditor.squad(e, at);
            var mode = mode(word(ctx, "value"), FactionSquadPage.modes(s));
            return new Next(e.withSquad(at, s.withEntrance(FactionTemplateLoader.entrance(mode))), "入场方式：" + FactionEditor.mode(mode).getString());
        }))));
        node.then(literal("after").then(EntryCommands.last("value", p -> List.of("attack", "follow"), inSquad(true, (ctx, p, e, at) -> {
            var after = Arrays.stream(FactionTemplate.After.values()).filter(a -> a.name().equalsIgnoreCase(word(ctx, "value"))).findFirst()
                    .orElseThrow(() -> new IllegalArgumentException("只能写 attack 或 follow"));
            return new Next(e.withSquad(at, FactionEditor.squad(e, at).withAfter(after)), "入场后：" + FactionEditor.after(after).getString());
        }))));
        node.then(literal("add").then(EntryCommands.last("value", p -> bots(p), inSquad(true, (ctx, p, e, at) -> addRow(p, e, at, word(ctx, "value"), false)))));
        node.then(literal("leader").then(EntryCommands.last("value", p -> bots(p), inSquad(true, (ctx, p, e, at) -> addRow(p, e, at, word(ctx, "value"), true)))));
        return node.then(literal("row").then(row()));
    }

    private static Next addRow(ServerPlayer p, Edit e, int at, String text, boolean leads) {
        var s = FactionEditor.squad(e, at);
        if (leads && s.commander() != null) throw new IllegalArgumentException(PanelLore.tr("position.leader_taken").getString());
        if (e.template().size() >= FactionTemplateLoader.MAX_MEMBERS) throw new IllegalArgumentException(PanelLore.tr("position.limit").getString());
        String bot = bot(p, text), id = FactionEditor.freeId(s);
        return new Next(e.withSquad(at, s.update(leads ? Position.leader(id, bot, null, null) : Position.bot(bot, 1).rename(id))),
                (leads ? "首领 " : "新的一行 ") + id + "：" + botName(p, bot));
    }

    private static RequiredArgumentBuilder<CommandSourceStack, String> row() {
        return argument("row", StringArgumentType.word()).suggests(FactionCommands::rows)
                .then(literal("bot").then(EntryCommands.last("value", p -> bots(p, DEFAULT), inRow(false, (ctx, p, e, at, row) -> {
                    String text = word(ctx, "value");
                    if (text.equals(DEFAULT) && e.custom()) throw new IllegalArgumentException("自建军队的行没有原来的 Bot 可以恢复");
                    String ref = text.equals(DEFAULT) ? null : bot(p, text);
                    return new Next(FactionEditor.bot(e, at, row.id(), ref), "Bot：" + botName(p, ref == null ? row.bot() : ref));
                }))))
                .then(literal("count").then(EntryCommands.last("value", p -> List.of(DEFAULT), inRow(false, (ctx, p, e, at, row) -> {
                    String text = word(ctx, "value");
                    if (text.equals(DEFAULT)) return new Next(e.patch(at, row.id(), "count", null), "人数已恢复");
                    if (e.custom() && row.leads()) throw new IllegalArgumentException("首领只有 1 名，不能改人数");
                    double n = KitCommands.number(text, e.custom() ? 1 : 0, FactionPositionPage.max(e, at, row));
                    if (n != Math.rint(n)) throw new IllegalArgumentException("要写整数：" + text);
                    return new Next(FactionPositionPage.count(e, at, row, (int) n), "人数：" + (int) n);
                }))))
                .then(literal("reserve").then(CommandBuilders.boolArg("on").executes(EntryCommands.act(inRow(true, (ctx, p, e, at, row) -> {
                    if (row.leads()) throw new IllegalArgumentException("首领不能当预备");
                    boolean on = bool(ctx, row.field() == 0);
                    return new Next(e.withSquad(at, FactionEditor.squad(e, at).update(row.field(on ? 0 : row.count()))), on ? "全部改为预备" : "全部改为直接上场");
                })))))
                .then(literal("entrance").then(EntryCommands.last("value", p -> {
                    var out = new ArrayList<>(modes(List.of(FactionTemplate.Mode.values())));
                    out.add(DEFAULT);
                    return out;
                }, inRow(true, (ctx, p, e, at, row) -> {
                    String text = word(ctx, "value");
                    if (text.equals(DEFAULT)) return new Next(FactionPositionPage.inherit(e, at, row.id()), "入场方式：跟随本队");
                    var s = FactionEditor.squad(e, at);
                    var mode = mode(text, FactionPositionPage.modes(s, row));
                    return new Next(e.withSquad(at, s.withArrival(row, FactionTemplateLoader.entrance(mode))), "入场方式：" + FactionEditor.mode(mode).getString());
                }))))
                .then(literal("leader").then(CommandBuilders.boolArg("on").executes(EntryCommands.act(inRow(true, (ctx, p, e, at, row) -> {
                    boolean on = bool(ctx, row.leads());
                    var other = FactionEditor.squad(e, at).commander();
                    if (on && other != null && !other.id().equals(row.id())) throw new IllegalArgumentException(PanelLore.tr("position.leader_taken").getString());
                    return new Next(FactionPositionPage.lead(e, at, row, on), on ? "改为首领" : "改为成员");
                })))))
                .then(literal(REMOVE).executes(EntryCommands.act(inRow(true, (ctx, p, e, at, row) -> new Next(FactionPositionPage.remove(e, at, row), "已删除")))));
    }

    private static Next replace(CommandContext<CommandSourceStack> ctx, ServerPlayer p, Edit e) {
        String wanted = word(ctx, "troop"), text = word(ctx, "value");
        var troop = FactionReplacePage.troops(e).stream().filter(t -> t.bot().equals(wanted) || botName(p, t.bot()).equalsIgnoreCase(wanted)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("这支军队没有兵种「" + wanted + "」"));
        String ref = text.equals(DEFAULT) || text.equals(REMOVE) ? null : bot(p, text);
        return new Next(FactionReplacePage.write(e, troop, ref, text.equals(REMOVE)), botName(p, troop.bot()) + "："
                + (text.equals(REMOVE) ? "不再出场" : ref == null ? "恢复原来的" : "换成 " + botName(p, ref)));
    }

    // ---------------- 找、改、写 ----------------

    private static EntryCommands.Act edit(boolean customOnly, Change change) {
        return (ctx, p) -> {
            Edit saved = saved(p, word(ctx, "entry"), customOnly);
            Next next = change.of(ctx, p, saved);
            write(p.getUUID(), saved, next.edit());
            return next.edit().template().name() + " 的" + next.text();
        };
    }

    private static EntryCommands.Act inSquad(boolean customOnly, SquadChange change) {
        return edit(customOnly, (ctx, p, e) -> {
            int at = squadAt(ctx, e);
            Next next = change.of(ctx, p, e, at);
            return new Next(next.edit(), "第 " + (at + 1) + " 队，" + next.text());
        });
    }

    private static EntryCommands.Act inRow(boolean customOnly, RowChange change) {
        return inSquad(customOnly, (ctx, p, e, at) -> {
            String id = word(ctx, "row");
            Position row = FactionEditor.row(e, at, id);
            if (row == null) throw new IllegalArgumentException("没有 " + id + " 这一行");
            Next next = change.of(ctx, p, e, at, row);
            return new Next(next.edit(), id + " " + next.text());
        });
    }

    private static void write(UUID owner, Edit saved, Edit next) {
        String no = CustomFactions.write(owner, saved, next);
        if (no != null) throw new IllegalArgumentException("没有保存：" + no);
    }

    private static String create(UUID owner, Edit made, String text) {
        String no = CustomFactions.write(owner, null, made, made.factions());
        if (no != null) throw new IllegalArgumentException("没有保存：" + no);
        return "已新建军队 " + text;
    }

    private static Edit saved(ServerPlayer p, String text, boolean customOnly) {
        Edit saved = CustomFactions.edit(p.getUUID(), find(p.getUUID(), text, customOnly).id());
        if (saved == null) throw new IllegalArgumentException("没有军队「" + text + "」");
        return saved;
    }

    /** id 或名字（不分大小写）；自建的和内置的同名时取自建的 */
    private static FactionTemplate find(UUID owner, String text, boolean customOnly) {
        FactionTemplate found = CustomFactions.find(owner, text);
        if (found == null) for (var group : List.of(CustomFactions.list(owner), FactionTemplateLoader.builtins())) {
            var named = group.stream().filter(t -> t.name().equalsIgnoreCase(text)).toList();
            if (named.size() > 1) throw new IllegalArgumentException("有 " + named.size() + " 支军队叫「" + text + "」，请改写编号：" + String.join("、", named.stream().map(FactionTemplate::id).toList()));
            if (named.isEmpty()) continue;
            found = named.getFirst();
            break;
        }
        if (found == null) throw new IllegalArgumentException("没有军队「" + text + "」");
        if (customOnly && FactionTemplateLoader.builtin(found.id()) != null) throw new IllegalArgumentException("自带的军队只能换 Bot、改人数和替换兵种；要改别的，请先用 copy 复制");
        return found;
    }

    private static String freeName(UUID owner, String text, String self) {
        String name = NameInputPanel.CATALOG_NAME.apply(text);
        if (name == null) throw new IllegalArgumentException("名字要有 1–50 个字，不能带 § 符号");
        for (var t : CustomFactions.list(owner))
            if (t.name().equalsIgnoreCase(name) && !t.id().equals(self)) throw new IllegalArgumentException("已经有自建的军队叫「" + name + "」");
        return name;
    }

    private static int squadAt(CommandContext<CommandSourceStack> ctx, Edit e) {
        int no = IntegerArgumentType.getInteger(ctx, "squad");
        if (no > e.template().squads().size()) throw new IllegalArgumentException(e.template().name() + " 只有 " + e.template().squads().size() + " 支编队");
        return no - 1;
    }

    private static String bot(ServerPlayer p, String text) {
        return EntryCommands.find(p.getUUID(), BotEntryCommands.BOT, text, false);
    }

    private static String botName(ServerPlayer p, String ref) {
        return FactionTemplateCards.botName(p, ref);
    }

    private static FactionTemplate.Mode mode(String text, List<FactionTemplate.Mode> allowed) {
        return allowed.stream().filter(m -> m.name().equalsIgnoreCase(text)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("入场方式只能写 " + String.join("、", modes(allowed))));
    }

    private static boolean bool(CommandContext<CommandSourceStack> ctx, boolean now) {
        Boolean on = CommandBuilders.bool(word(ctx, "on"), now);
        if (on == null) throw new IllegalArgumentException("要写 " + CommandBuilders.BOOL_USE);
        return on;
    }

    private static String word(CommandContext<CommandSourceStack> ctx, String name) {
        return StringArgumentType.getString(ctx, name).strip();
    }

    // ---------------- 候选 ----------------

    private static RequiredArgumentBuilder<CommandSourceStack, String> entry(boolean customOnly) {
        return argument("entry", StringArgumentType.string()).suggests(KitCommands.suggest(p -> names(p, customOnly)));
    }

    /** 名字；重名的写编号 */
    private static List<String> names(ServerPlayer p, boolean customOnly) {
        var all = customOnly ? CustomFactions.list(p.getUUID()) : CustomFactions.templates(p.getUUID());
        return all.stream().map(t -> all.stream().filter(o -> o.name().equalsIgnoreCase(t.name())).count() > 1 ? t.id() : t.name()).toList();
    }

    private static List<String> bots(ServerPlayer p, String... first) {
        List<String> out = new ArrayList<>(List.of(first));
        out.addAll(EntryCommands.names(p, BotEntryCommands.BOT, false));
        return out;
    }

    private static List<String> modes(List<FactionTemplate.Mode> modes) {
        return modes.stream().map(m -> m.name().toLowerCase(Locale.ROOT)).toList();
    }

    private static CompletableFuture<Suggestions> troops(CommandContext<CommandSourceStack> ctx, SuggestionsBuilder b) throws CommandSyntaxException {
        return KitCommands.suggest(p -> named(p, word(ctx, "entry")).stream().flatMap(e -> FactionReplacePage.troops(e).stream()).map(t -> botName(p, t.bot())).toList()).getSuggestions(ctx, b);
    }

    private static CompletableFuture<Suggestions> rows(CommandContext<CommandSourceStack> ctx, SuggestionsBuilder b) throws CommandSyntaxException {
        int at = IntegerArgumentType.getInteger(ctx, "squad") - 1;
        return KitCommands.suggest(p -> named(p, word(ctx, "entry")).stream().filter(e -> at < e.template().squads().size())
                .flatMap(e -> FactionEditor.squad(e, at).positions().stream()).map(Position::id).distinct().toList()).getSuggestions(ctx, b);
    }

    private static List<Edit> named(ServerPlayer p, String text) {
        return CustomFactions.templates(p.getUUID()).stream().filter(t -> t.id().equals(text) || t.name().equalsIgnoreCase(text))
                .map(t -> CustomFactions.edit(p.getUUID(), t.id())).filter(java.util.Objects::nonNull).toList();
    }

    // ---------------- 帮助 ----------------

    static List<Map.Entry<String, String>> help() {
        return List.of(
                Map.entry("/playerecho faction copy <军队> <名字>", "把内置或自建的军队复制成一支新的自建军队"),
                Map.entry("/playerecho faction new <名字>", "新建一支空军队"),
                Map.entry("/playerecho faction apply <军队>", "把内置军队的编制套用为维持在场的人数"),
                Map.entry("/playerecho faction maintain <阵营> set <行> <人数>", "自动化开启时，这一行维持几名在场；不写后面的词列出各行，reset 恢复"),
                Map.entry("/playerecho faction replace <军队> <兵种> <值>", "把一个兵种换成别的 Bot；remove 不出场，default 恢复"),
                Map.entry("/playerecho faction squad <军队> <队号>", "看一支编队有哪几行"),
                Map.entry("/playerecho faction squad <军队> <队号> add <值>", "往编队加一行 Bot；leader 加首领"),
                Map.entry("/playerecho faction squad <军队> <队号> row <行> count <值>", "改一行的人数；另有 " + BotCommands.NOUN + "、reserve（预备）、entrance（入场方式）、leader、remove"),
                Map.entry("/playerecho faction squad <军队> <队号> entrance <值>", "改编队的入场方式；另有 era（时期）、after（入场后）、remove"),
                Map.entry("/playerecho faction skill <军队> <技能> <开关>", "开关自建军队的军队技能"),
                Map.entry("/playerecho faction leaderkit <军队> <值>", "换自建军队的首领装备，none 清除"),
                Map.entry("/playerecho faction rename <军队> <名字>", "给自建军队改名"),
                Map.entry("/playerecho faction delete <军队>", "删除自建军队；还有配置在用时不删"));
    }
}
