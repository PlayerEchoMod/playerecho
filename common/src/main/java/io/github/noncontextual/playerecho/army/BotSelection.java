package io.github.noncontextual.playerecho.army;

import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import io.github.noncontextual.playerecho.world.PlayerStore;
import io.github.noncontextual.playerecho.kits.KitRefs;
import io.github.noncontextual.playerecho.world.WorldState;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;

public final class BotSelection {
    private BotSelection() {}

    public static Players.Player select(UUID owner, SoloBots.Options options, String name, String fallback) {
        String ref = options.player() == null ? fallback : options.player();
        String face = SoloBots.DEFAULT.equalsIgnoreCase(options.skin()) ? SoloBots.VANILLA : options.skin();
        return Players.player(owner, ref).select(ref, name, options.kit(), face, options.style(), options.proficiency(), options.pin());
    }

    public static final String AT = "at", SKIN = "skin", KIT = "kit", STYLE = "style", PLAYER = "player", PROFICIENCY = "proficiency", TIER = "tier", TAG = "tag", TEAM = "team", FFA = "ffa";
    /** 生成选项（顺序随意，各至多一次） */
    public static final List<String> OPTIONS = List.of(AT, PLAYER, KIT, STYLE, PROFICIENCY, SKIN, TIER, TAG, TEAM, FFA);

    /** tier 的写法提示（熟练度等级，1 最强），范围取 Proficiencies */
    public static final String TIER_HINT = "tier " + Proficiencies.MIN_LEVEL + "–" + Proficiencies.MAX_LEVEL + "（" + Proficiencies.label(Proficiencies.MIN_LEVEL) + " 最强，0 = " + Proficiencies.label(0) + "）";

    public static final String WINS = "wins";

    /** Kit 保留命令解析后的内部 ID。没指定时继续跟随 Bot 的默认装备。 */
    public record Spar(String bot, String kit, int tier, int wins) {
        public boolean save(UUID owner) {
            var store = WorldState.players();
            return store != null && store.edit(owner, root -> {
                var row = new JsonObject();
                row.addProperty("bot", bot);
                if (kit != null) row.addProperty("kit", kit);
                row.addProperty("tier", tier);
                row.addProperty("wins", wins);
                root.add(PlayerStore.LAST_SPAR, row);
                return true;
            });
        }

        public static Spar last(UUID owner) {
            var store = WorldState.players();
            return store == null ? null : read(store.read(owner));
        }

        static Spar read(JsonObject root) {
            if (!(root.get(PlayerStore.LAST_SPAR) instanceof JsonObject row)) return null;
            String bot = ref(row, "bot"), kit = ref(row, "kit");
            return new Spar(bot != null && PresetCatalog.isRef(bot) ? bot : Players.DEFAULT_BOT, kit,
                    number(row, "tier", SoloBots.TEST_TIER, SoloBots.MAX_TIER, 3),
                    number(row, "wins", 1, SoloBots.MAX_WINS, 1));
        }

        private static String ref(JsonObject row, String key) {
            return row.get(key) instanceof JsonPrimitive p && p.isString() && !p.getAsString().isBlank() ? p.getAsString() : null;
        }

        private static int number(JsonObject row, String key, int min, int max, int fallback) {
            Integer n = row.get(key) instanceof JsonPrimitive p && p.isNumber() ? intOf(p.getAsString()) : null;
            return n != null && n >= min && n <= max ? n : fallback;
        }
    }

    public record Parsed(SoloBots.Options options, String error, int wins) {
        public Parsed(SoloBots.Options options, String error) { this(options, error, 1); }
    }

    public static Parsed parse(CommandSourceStack src, String text) {
        return parse(src, text, OPTIONS);
    }

    public static Parsed parse(CommandSourceStack src, String text, List<String> allowed) {
        List<String> w = words(text.strip());
        int wins = 1;
        Vec3 at = src.getPosition();
        String skin = null, kit = null, style = null, preset = null, proficiency = null, tag = null, team = null;
        int tier = 0;
        boolean ffa = false;
        Players.Entries entries = EntryStore.entries(src);
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (int i = 0; i < w.size(); ) {
            String key = w.get(i).toLowerCase(Locale.ROOT);
            if (!allowed.contains(key)) return new Parsed(null, "不认得的选项 " + w.get(i) + "；可写 " + String.join(" / ", allowed));
            if (!seen.add(key)) return new Parsed(null, key + " 写了两次");
            int j = Math.min(w.size(), end(w, i));
            if (FFA.equals(key)) {
                ffa = true;
                i = j;
                continue;
            }
            List<String> v = w.subList(i + 1, j);
            if (v.isEmpty()) return new Parsed(null, key + " 后面要写值");
            switch (key) {
                case AT -> {
                    Vec3 p = coords(src.getPosition(), v);
                    if (p == null) return new Parsed(null, "at 写法：at <x> <y> <z>（可用 ~）");
                    at = p;
                }
                case SKIN -> {
                    skin = one(v);
                    if (!SoloBots.DEFAULT.equalsIgnoreCase(skin) && entries.skin(skin) == null
                            && !io.github.noncontextual.playerecho.kits.PlayerNames.encodable(skin))
                        return new Parsed(null, "没有这个皮肤：" + skin);
                }
                case TAG -> tag = one(v);
                case TEAM -> team = one(v);
                case WINS -> {
                    Integer n = intOf(v.getFirst());
                    if (n == null || n < 1 || n > SoloBots.MAX_WINS)
                        return new Parsed(null, "写法：wins 1–" + SoloBots.MAX_WINS + "（先赢几回合结束）");
                    wins = n;
                }
                case TIER -> {
                    Integer t = v.size() == 1 ? intOf(v.get(0).replaceFirst("^[tT](?=\\d)", "")) : null;
                    if (t == null || t < 0 || t > SoloBots.MAX_TIER) return new Parsed(null, "写法：" + TIER_HINT);
                    tier = Proficiencies.pinOf(t);
                }
                default -> {
                    if (v.size() == 1 && v.get(0).equalsIgnoreCase(SoloBots.DEFAULT)) break;
                    boolean entry = !key.equals(KIT);
                    String id;
                    if (entry && v.size() == 1 && PresetCatalog.isRef(v.getFirst())) id = v.getFirst();
                    else {
                        if (entry) return new Parsed(null, key + " 需要 preset:<id>、custom:<编号> 或数据包 <命名空间>:<路径>");
                        var ref = KitRefs.resolve(src, v);
                        if (ref.error() != null) return new Parsed(null, ref.error());
                        id = ref.id();
                    }
                    switch (key) {
                        case PLAYER -> preset = id;
                        case STYLE -> style = id;
                        case PROFICIENCY -> proficiency = id;
                        default -> kit = id;
                    }
                    if (key.equals(PLAYER) && entries.bot(id) == null)
                        return new Parsed(null, "没有这个 Bot：" + id);
                    String unknown = key.equals(STYLE) ? entries.styleProblem(id) : key.equals(PROFICIENCY) ? entries.proficiencyProblem(id) : null;
                    if (unknown != null) return new Parsed(null, unknown);
                }
            }
            if ((key.equals(SKIN) || key.equals(TAG) || key.equals(TEAM)) && v.size() != 1) return new Parsed(null, key + " 只写一个词");
            i = j;
        }
        return new Parsed(new SoloBots.Options(at, skin, kit, style, preset, proficiency, tier, tag, team, ffa), null, wins);
    }

    // Option names are also legal values, including the kit category "tier".
    private static int end(List<String> words, int start) {
        String key = words.get(start);
        if (FFA.equalsIgnoreCase(key)) return start + 1;
        if (AT.equalsIgnoreCase(key)) return start + 4;
        if (KIT.equalsIgnoreCase(key) && start + 1 < words.size())
            return start + 1 + KitRefs.wordCount(words.get(start + 1));
        return start + 2;
    }

    /** 生成选项的补全：只补 keys 里的选项（bot spawn / batch、dev spar、dev spawn 共用） */
    public static SuggestionProvider<CommandSourceStack> suggester(List<String> keys) {
        return (ctx, b) -> {
            CommandSourceStack src = ctx.getSource();
            return suggestWords(b, suggest(words(b.getRemaining()), keys, t -> src.getPlayer() == null ? List.of()
                    : EntryStore.list(src.getPlayer().getUUID(), t).stream().map(EntryStore.Row::ref).toList()));
        };
    }

    /** 已打了 w（最后一个可能没打完）时下一个词的候选；custom = 本人自建条目的引用 */
    public static List<String> suggest(List<String> w, List<String> keys, Function<EntryStore.Table<?>, List<String>> custom) {
        int last = -1;
        var used = new java.util.HashSet<String>();
        for (int i = 0; i < w.size(); ) {
            String key = w.get(i).toLowerCase(Locale.ROOT);
            if (!keys.contains(key)) break;
            used.add(key);
            last = i;
            i = end(w, i);
        }
        List<String> next = new ArrayList<>();
        // 刚打到选项的第一个值（at 是前三个）时只给值，不混入选项名
        boolean valueOnly = false;
        if (last >= 0) {
            String key = w.get(last).toLowerCase(Locale.ROOT);
            List<String> vals = w.subList(last + 1, w.size());
            valueOnly = w.size() <= end(w, last);
            switch (key) {
                case SKIN -> { if (vals.size() <= 1) next.addAll(SoloBots.skins()); }
                case WINS -> { if (vals.size() <= 1) for (int n = 1; n <= SoloBots.MAX_WINS; n++) next.add(String.valueOf(n)); }
                case TIER -> { if (vals.size() <= 1) for (int t = SoloBots.TEST_TIER; t <= SoloBots.MAX_TIER; t++) next.add(String.valueOf(t)); }
                case AT -> { if (vals.size() <= 3) next.add("~"); }
                case KIT -> next.addAll(KitRefs.suggest(vals.isEmpty() ? List.of("") : vals));
                case PLAYER -> { if (vals.size() <= 1) { next.addAll(PresetCatalog.bots().keySet()); next.addAll(PackDefs.names(EntryStore.BOTS).keySet()); next.addAll(custom.apply(EntryStore.BOTS)); } }
                case STYLE -> { if (vals.size() <= 1) { next.addAll(PresetCatalog.styles().keySet()); next.addAll(PackDefs.names(EntryStore.STYLES).keySet()); next.addAll(custom.apply(EntryStore.STYLES)); } }
                case PROFICIENCY -> { if (vals.size() <= 1) { next.addAll(PresetCatalog.proficiencies().keySet()); next.addAll(PackDefs.names(EntryStore.PROFICIENCIES).keySet()); next.addAll(custom.apply(EntryStore.PROFICIENCIES)); } }
                default -> {}
            }
        }
        if (!valueOnly) {
            for (String o : keys) if (!used.contains(o)) next.add(o);
        }
        return next;
    }

    /** 只补最后一个词 */
    public static CompletableFuture<Suggestions> suggestWords(SuggestionsBuilder b, List<String> candidates) {
        String in = b.getRemaining();
        int cut = in.lastIndexOf(' ') + 1;
        SuggestionsBuilder tail = b.createOffset(b.getStart() + cut);
        String typed = in.substring(cut).toLowerCase(Locale.ROOT);
        for (String c : candidates) if (c.toLowerCase(Locale.ROOT).startsWith(typed)) tail.suggest(c);
        return tail.buildFuture();
    }

    private static final java.util.regex.Pattern NUMBER = java.util.regex.Pattern.compile("-?(\\d+(\\.\\d*)?|\\.\\d+)");

    public static Vec3 coords(Vec3 here, List<String> v) {
        if (v.size() != 3) return null;
        double[] base = {here.x, here.y, here.z}, out = new double[3];
        for (int k = 0; k < 3; k++) {
            String s = v.get(k);
            boolean rel = s.startsWith("~");
            String n = rel ? s.substring(1) : s;
            if (rel && n.isEmpty()) {
                out[k] = base[k];
                continue;
            }
            if (!NUMBER.matcher(n).matches()) return null;
            out[k] = (rel ? base[k] : 0) + Double.parseDouble(n);
        }
        return new Vec3(out[0], out[1], out[2]);
    }

    public static List<String> words(String text) {
        String t = text.strip();
        if (t.isEmpty()) return new ArrayList<>();
        List<String> out = new ArrayList<>(Arrays.asList(t.split("\\s+")));
        if (text.endsWith(" ")) out.add("");
        return out;
    }

    private static String one(List<String> v) {
        return v.get(0);
    }

    private static Integer intOf(String s) {
        return s.matches("\\d{1,2}") ? Integer.parseInt(s) : null;
    }

}
