package io.github.noncontextual.playerecho.ui;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import io.github.noncontextual.playerecho.army.EntryStore;
import io.github.noncontextual.playerecho.army.Players;
import io.github.noncontextual.playerecho.army.Proficiencies;
import io.github.noncontextual.playerecho.army.SoloBots;
import io.github.noncontextual.playerecho.army.Styles;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.TreeMap;
import net.minecraft.commands.CommandSourceStack;

import static io.github.noncontextual.playerecho.platform.CommandBuilders.argument;
import static io.github.noncontextual.playerecho.platform.CommandBuilders.literal;

/** /playerecho style、/playerecho proficiency：对应自建打法、熟练度的编辑页 */
final class StyleCommands {
    private StyleCommands() {}

    private static final String DEFAULT = "default";

    /** 复制打法 = 以它为底的空改动，底变了跟着变 */
    static final EntryCommands.Type<Styles.Style> STYLE = new EntryCommands.Type<>(EntryStore.STYLES, "打法", SoloBots.NEUTRAL_STYLE, Players::style,
            (owner, ref, name) -> new Styles.Style(name, null, ref, Map.of(), Map.of(), List.of()),
            (s, name) -> new Styles.Style(name, s.icon(), s.base(), s.habits(), s.prefs(), s.actions()),
            (s, icon) -> new Styles.Style(s.name(), icon, s.base(), s.habits(), s.prefs(), s.actions()));

    static final EntryCommands.Type<Proficiencies.Proficiency> PROFICIENCY = new EntryCommands.Type<>(EntryStore.PROFICIENCIES, "熟练度", SoloBots.NEUTRAL_PROFICIENCY,
            Players::proficiency, EntryCommands.Type.plain(Players::proficiency, StyleCommands::named), StyleCommands::named,
            (v, icon) -> new Proficiencies.Proficiency(v.name(), icon, v.base(), v.all(), v.skills()));

    private static Proficiencies.Proficiency named(Proficiencies.Proficiency v, String name) {
        return new Proficiencies.Proficiency(name, v.icon(), v.base(), v.all(), v.skills());
    }

    // ---------------- 打法 ----------------

    static LiteralArgumentBuilder<CommandSourceStack> style() {
        var node = literal("style");
        EntryCommands.attach(node, STYLE);
        var habit = argument("value", StringArgumentType.greedyString()).suggests(KitCommands.suggest(p -> List.of(DEFAULT, "on", "off")))
                .executes(EntryCommands.act(EntryCommands.edit(STYLE, (ctx, p, s) -> {
                    String key = StringArgumentType.getString(ctx, "habit"), text = StringArgumentType.getString(ctx, "value").strip();
                    Map<String, JsonElement> habits = new TreeMap<>(s.habits());
                    JsonElement value = habit(key, text);
                    if (value == null) habits.remove(key);
                    else habits.put(key, value);
                    return new EntryCommands.Edit<>(new Styles.Style(s.name(), s.icon(), s.base(), habits, s.prefs(), s.actions()),
                            "习惯 " + key + "：" + (value == null ? "沿用底打法" : StyleEditor.show(value)));
                })));
        var pref = argument("value", StringArgumentType.word()).suggests(KitCommands.suggest(p -> List.of(DEFAULT, "0", "0.5", "2")))
                .executes(EntryCommands.act(EntryCommands.edit(STYLE, (ctx, p, s) -> {
                    String key = StringArgumentType.getString(ctx, "pref"), text = StringArgumentType.getString(ctx, "value");
                    if (!prefs(p.getUUID(), s).contains(key)) throw new IllegalArgumentException("没有偏好 " + key + "，按 Tab 看可选的");
                    double x = text.equals(DEFAULT) ? 1 : KitCommands.number(text, 0, Double.MAX_VALUE);
                    Map<String, Double> prefs = new TreeMap<>(s.prefs());
                    if (x == 1) prefs.remove(key);
                    else prefs.put(key, x);
                    return new EntryCommands.Edit<>(new Styles.Style(s.name(), s.icon(), s.base(), s.habits(), prefs, s.actions()), "偏好 " + key + "：×" + StyleEditor.num(x));
                })));
        return node.then(literal("set").then(EntryCommands.entry(STYLE, true)
                .then(literal("habit").then(argument("habit", StringArgumentType.word())
                        .suggests(KitCommands.suggest(p -> StyleHabitPage.QUICK.stream().map(StyleHabitPage.Quick::key).toList())).then(habit)))
                .then(literal("pref").then(argument("pref", StringArgumentType.string()).suggests((ctx, b) -> {
                    var p = ctx.getSource().getPlayerOrException();
                    try {
                        String ref = EntryCommands.find(p.getUUID(), STYLE, StringArgumentType.getString(ctx, "entry"), true);
                        for (String key : prefs(p.getUUID(), EntryCommands.value(p, STYLE, ref)))
                            if (key.toLowerCase(java.util.Locale.ROOT).startsWith(b.getRemainingLowerCase().replace("\"", ""))) b.suggest(StringArgumentType.escapeIfRequired(key));
                    } catch (IllegalArgumentException unknown) {
                        return b.buildFuture();
                    }
                    return b.buildFuture();
                }).then(pref)))));
    }

    /** 面板偏好页的全部键：整组的 组.做法，和只在一种情境里生效的 组.情境.做法 */
    private static Set<String> prefs(UUID owner, Styles.Style style) {
        var archive = StyleEditor.Chain.of(owner, new StyleEditor.Shown(null, style)).archive();
        if (archive == null) throw new IllegalArgumentException("底打法读不出来");
        Set<String> out = new LinkedHashSet<>();
        for (String g : StylePrefPage.GROUPS) {
            for (String c : archive.prefCandidates(g)) out.add(g + "." + c);
            for (var t : archive.prefTables(g)) for (String c : t.base().keySet()) out.add(g + "." + t.hit() + "." + c);
        }
        return out;
    }

    /** 习惯的值：on / off、数字、范围 lo-hi、按权重 值=权重,…、类别名，或分布 JSON；null = 沿用底打法 */
    static JsonElement habit(String key, String text) {
        if (text.equals(DEFAULT)) return null;
        var quick = StyleHabitPage.QUICK.stream().filter(q -> q.key().equals(key)).findFirst().orElse(null);
        JsonElement value;
        try {
            value = read(quick, text);
        } catch (com.google.gson.JsonParseException bad) {
            throw new IllegalArgumentException("JSON 写错了：" + bad.getMessage());
        }
        String no = Styles.habitProblem(key, value);
        if (no != null) throw new IllegalArgumentException("习惯 " + key + " 不能写「" + text + "」：" + no);
        return value;
    }

    private static JsonElement read(StyleHabitPage.Quick quick, String text) {
        if (text.startsWith("{")) return JsonParser.parseString(text);
        if (quick != null && quick.toggle()) {
            if (text.equals("on") || text.equals("off")) return new JsonPrimitive(text.equals("on") ? 1 : 0);
            JsonElement chance = EntryCommands.numeric(quick.field(), text);
            if (chance == null) throw new IllegalArgumentException("写 on、off 或 0 到 1 的概率");
            return StyleHabitPage.toStored(quick, chance);
        }
        if (quick == null || quick.labels() == null) {
            JsonElement value = EntryCommands.numeric(quick == null ? DistForm.Field.number(-Double.MAX_VALUE, Double.MAX_VALUE, false) : quick.field(), text);
            if (value != null) return value;
            if (quick != null) throw new IllegalArgumentException("写数字、范围 2-5，或按权重 2=1,5=3");
        }
        var rows = text.indexOf('=') > 0 ? EntryCommands.weights(text) : List.of(Map.entry(text, 1.0));
        for (var e : rows) if (quick != null && !quick.labels().contains(e.getKey())) throw new IllegalArgumentException("只能写 " + String.join("、", quick.labels()));
        return text.indexOf('=') > 0 ? EntryCommands.categorical(rows) : new JsonPrimitive(text);
    }

    // ---------------- 熟练度 ----------------

    static LiteralArgumentBuilder<CommandSourceStack> proficiency() {
        var node = literal("proficiency");
        EntryCommands.attach(node, PROFICIENCY);
        var base = argument("value", StringArgumentType.greedyString())
                .suggests((ctx, b) -> {
                    for (int level = SoloBots.TEST_TIER; level <= SoloBots.MAX_TIER; level++) b.suggest(level);
                    return b.buildFuture();
                })
                .executes(EntryCommands.act(EntryCommands.edit(PROFICIENCY, (ctx, p, v) -> {
                    String text = StringArgumentType.getString(ctx, "value").strip();
                    return new EntryCommands.Edit<>(new Proficiencies.Proficiency(v.name(), v.icon(), level(text), v.all(), v.skills()), "基础等级：" + text);
                })));
        return node.then(literal("set").then(EntryCommands.entry(PROFICIENCY, true)
                .then(literal("base").then(base))
                .then(literal("all").then(argument("value", IntegerArgumentType.integer(Proficiencies.MIN_ADD, Proficiencies.MAX_ADD))
                        .executes(EntryCommands.act(EntryCommands.edit(PROFICIENCY, (ctx, p, v) -> {
                            int add = IntegerArgumentType.getInteger(ctx, "value");
                            return new EntryCommands.Edit<>(new Proficiencies.Proficiency(v.name(), v.icon(), v.base(), add, v.skills()), "全部技能：" + shift(add));
                        })))))
                .then(literal("skill").then(argument("skill", StringArgumentType.word()).suggests(KitCommands.suggest(p -> Proficiencies.tierKeys()))
                        .then(argument("value", IntegerArgumentType.integer(Proficiencies.MIN_ADD, Proficiencies.MAX_ADD))
                                .executes(EntryCommands.act(EntryCommands.edit(PROFICIENCY, (ctx, p, v) -> {
                                    String skill = StringArgumentType.getString(ctx, "skill");
                                    int add = IntegerArgumentType.getInteger(ctx, "value");
                                    if (!Proficiencies.tierKeys().contains(skill)) throw new IllegalArgumentException("没有技能 " + skill + "，按 Tab 看可选的");
                                    Map<String, Integer> skills = new TreeMap<>(v.skills());
                                    skills.put(skill, add);
                                    return new EntryCommands.Edit<>(new Proficiencies.Proficiency(v.name(), v.icon(), v.base(), v.all(), skills), "技能 " + skill + "：" + shift(add));
                                }))))))));
    }

    /** 固定等级 0–5（可写 T1），或按权重抽 1–5 级 */
    static JsonElement level(String text) {
        if (text.indexOf('=') < 0) return new JsonPrimitive(level(text, SoloBots.TEST_TIER));
        JsonObject values = new JsonObject(), dist = new JsonObject();
        for (var e : EntryCommands.weights(text)) values.addProperty(String.valueOf(level(e.getKey(), Proficiencies.MIN_LEVEL)), e.getValue());
        dist.addProperty("dist", "empirical");
        dist.add("values", values);
        return dist;
    }

    private static int level(String text, int min) {
        String digits = text.strip().replaceFirst("^[tT]", "");
        if (!digits.matches("[0-9]") || digits.charAt(0) - '0' < min || digits.charAt(0) - '0' > Proficiencies.MAX_LEVEL)
            throw new IllegalArgumentException("等级要写 " + min + " 到 " + Proficiencies.MAX_LEVEL + "：" + text);
        return digits.charAt(0) - '0';
    }

    private static String shift(int add) {
        return add == 0 ? "不调整" : (add > 0 ? "弱 " : "强 ") + Math.abs(add) + " 级";
    }

    // ---------------- 帮助 ----------------

    static List<Map.Entry<String, String>> help() {
        List<Map.Entry<String, String>> out = new ArrayList<>();
        for (var t : List.of(Map.entry("style", "打法"), Map.entry("proficiency", "熟练度"))) {
            String root = "/playerecho " + t.getKey(), noun = t.getValue();
            out.add(Map.entry(root + " new <名字>", "新建一种自建" + noun + "，再用 set 改"));
            out.add(Map.entry(root + " copy <" + noun + "> <名字>", "把内置或自建的" + noun + "复制成一种新的"));
            out.add(Map.entry(root + " rename <" + noun + "> <名字>", "给自建" + noun + "改名"));
            out.add(Map.entry(root + " icon <" + noun + ">", "图标换成主手拿的物品，空手恢复默认"));
            out.add(Map.entry(root + " delete <" + noun + ">", "删除自建" + noun + "；还有 Bot 在用时不删"));
        }
        out.add(2, Map.entry("/playerecho style set <打法> habit <习惯> <值>", "改一项习惯：数字、范围 2-5、按权重 a=2,b=1，default 沿用底打法"));
        out.add(3, Map.entry("/playerecho style set <打法> pref <偏好> <倍率>", "改一种做法的偏好倍率：0 不用，1 或 default 不变，2 加倍"));
        out.add(Map.entry("/playerecho proficiency set <熟练度> base <等级>", "改基础等级：0–5，数字越小越强，0 超过 T1；按权重抽写 1=2,3=1"));
        out.add(Map.entry("/playerecho proficiency set <熟练度> all <级数>", "全部技能一起调：-4 到 4，正数变弱"));
        out.add(Map.entry("/playerecho proficiency set <熟练度> skill <技能> <级数>", "只调一项技能：-4 到 4，正数变弱"));
        return out;
    }
}
