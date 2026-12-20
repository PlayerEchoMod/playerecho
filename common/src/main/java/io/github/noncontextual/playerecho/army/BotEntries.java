package io.github.noncontextual.playerecho.army;

import io.github.noncontextual.playerecho.kits.Ref;
import com.google.gson.JsonArray;
import io.github.noncontextual.playerecho.kits.PresetDefs.Candidate;
import static io.github.noncontextual.playerecho.kits.PresetDefs.candidates;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import io.github.noncontextual.playerecho.brain.core.Dist;
import io.github.noncontextual.playerecho.brain.data.Choice;
import io.github.noncontextual.playerecho.kits.PlayerNames;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BiFunction;
import java.util.function.UnaryOperator;

public final class BotEntries {
    private BotEntries() {}

    /**
     * 跟着 Bot 走的事件规则与面板图标（ontology §6）：tokenBound = 信物 voidOnPop 时一起坠虚空；totemRecall = 最后一个图腾被打掉时
     * 可被召回（还要信物开着 totemRecall、编队开关开着）；icon = 面板上这名 Bot 的物品图标（物品串，null = 盾）
     */
    public record Traits(boolean tokenBound, boolean totemRecall, String icon) {
        public static final Traits NONE = new Traits(false, false, null);
    }

    public record Bot(String name, String nick, Ref namingRef, JsonElement kit, JsonElement skin, Ref styleRef, Ref proficiencyRef, Traits traits) {
        public Bot(String name, String nick, String naming, JsonElement kit, JsonElement skin, String style, String proficiency) {
            this(name, nick, Ref.of(naming), kit, skin, Ref.of(style), Ref.of(proficiency), Traits.NONE);
        }

        public Bot {
            if (traits == null) traits = Traits.NONE;
            EntryStore.checkName(name);
            if ((nick == null) == (namingRef == null)) throw new IllegalArgumentException("identity: nick xor naming");
            if (nick != null && !PlayerNames.encodable(nick)
                    && !io.github.noncontextual.playerecho.kits.KitFamilies.savedMemberName(nick.toLowerCase(java.util.Locale.ROOT))) throw new IllegalArgumentException("nick");
            if (namingRef != null) check("naming", namingRef.id());
            kit = map("kit", kit, (path, ref) -> check(path, ref));
            skin = map("skin", skin, (path, ref) -> ref.startsWith(io.github.noncontextual.playerecho.world.SkinLibrary.REF) ? library(path, ref) : check(path, ref));
            styleRef = new Ref(check("style", Ref.id(styleRef)));
            proficiencyRef = new Ref(check("proficiency", Ref.id(proficiencyRef)));
        }

        @Override public JsonElement kit() { return kit.deepCopy(); }
        @Override public JsonElement skin() { return skin.deepCopy(); }

        public String previewSkin() {
            return candidates("skin", skin).stream().max(java.util.Comparator.comparingDouble(Candidate::weight)).orElseThrow().key().id();
        }

        public String previewKit() {
            return candidates("kit", kit).stream().max(java.util.Comparator.comparingDouble(Candidate::weight)).orElseThrow().key().id();
        }
    }

    /** 皮肤里 library: 开头的一律按皮肤库名字校验，不再当数据包引用放行（kit 数据包仍可用 library 这个命名空间） */
    private static String library(String path, String ref) {
        if (io.github.noncontextual.playerecho.world.SkinLibrary.name(ref) == null) throw new IllegalArgumentException(path + ": " + ref);
        return ref;
    }

    private static String check(String path, String ref) {
        if (!PresetCatalog.isRef(ref)) throw new IllegalArgumentException(path + ": " + ref);
        return ref;
    }

    static JsonElement map(String key, JsonElement value, BiFunction<String, String, String> translate) {
        List<Candidate> choices = candidates(key, value);
        if (value.isJsonPrimitive()) return new JsonPrimitive(translate.apply(key, choices.getFirst().key().id()));
        if (io.github.noncontextual.playerecho.kits.PresetDefs.pool(key, value)) {
            JsonArray pool = new JsonArray();
            for (Candidate c : choices) pool.add(translate.apply(key + "[" + pool.size() + "]", c.key().id()));
            return pool;
        }
        List<Candidate> out = new ArrayList<>();
        for (Candidate c : choices) out.add(new Candidate(translate.apply(key + "[" + out.size() + "]", c.key().id()), c.weight()));
        return combo(key, out);
    }

    /** 《协议》§2.1 组合：一个 main 符号，每行一个候选，按给的顺序（重复行照留） */
    public static JsonObject combo(String key, List<Candidate> choices) {
        JsonArray rows = new JsonArray();
        for (Candidate c : choices) {
            JsonObject node = new JsonObject();
            node.addProperty(key, c.key().id());
            JsonArray seq = new JsonArray();
            seq.add(node);
            JsonObject row = new JsonObject();
            row.addProperty("w", c.weight());
            row.add("seq", seq);
            rows.add(row);
        }
        JsonObject symbols = new JsonObject(), group = new JsonObject();
        symbols.add("main", rows);
        group.addProperty("start", "main");
        group.add("symbols", symbols);
        return group;
    }

    /**
     * 兵种皮肤池（protocols_1217 §8.1）：按身体 UUID 定一项，同一个 UUID 永远同一项；不看同场谁穿着什么。
     * 返回写在池里的原引用，不是池 = null
     */
    public static String poolPick(JsonElement skin, java.util.UUID id) {
        if (!(skin instanceof JsonArray pool) || pool.isEmpty()) return null;
        long h = id.getMostSignificantBits() * 0x9E3779B97F4A7C15L ^ id.getLeastSignificantBits();
        h = (h ^ h >>> 33) * 0xFF51AFD7ED558CCDL;
        h = (h ^ h >>> 33) * 0xC4CEB9FE1A85EC53L;
        return pool.get((int) Math.floorMod(h ^ h >>> 33, (long) pool.size())).getAsString();
    }

    private static Choice choice(String key, JsonElement raw, UnaryOperator<String> resolve) {
        var rows = candidates(key, raw).stream().filter(c -> c.weight() > 0).toList();
        var labels = rows.stream().map(c -> resolve.apply(c.key().id())).toList();
        if (labels.size() == 1) return Choice.of(labels.getFirst());
        return new Choice(labels, new Dist.Empirical(java.util.stream.IntStream.range(0, rows.size()).asDoubleStream().toArray(),
                rows.stream().mapToDouble(Candidate::weight).toArray()));
    }

    public static Players.Player toPlayer(Bot b) {
        UnaryOperator<String> id = ref -> ref.startsWith(PresetCatalog.PRESET) ? PresetCatalog.id(ref) : ref;
        return new Players.Player(b.nick(), Ref.id(b.namingRef()), choice("kit", b.kit(), io.github.noncontextual.playerecho.kits.KitPacks::kitId),
                choice("skin", b.skin(), id), null, b.styleRef().id(), b.proficiencyRef().id(), 0, b.skin() instanceof JsonArray);
    }
}
