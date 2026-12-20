package io.github.noncontextual.playerecho.army;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.kits.Header;
import io.github.noncontextual.playerecho.kits.KitProtocol;
import io.github.noncontextual.playerecho.kits.KitProtocol.Diagnostic;
import io.github.noncontextual.playerecho.kits.KitPacks;
import net.minecraft.server.MinecraftServer;

import java.io.IOException;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Predicate;

import static io.github.noncontextual.playerecho.army.EntryStore.*;

/**
 * 数据包定义（protocols_1214 §2–§4、§9，protocols_1217）：bots / styles / proficiencies / name_rules / skins 走 SharePack.unpack 与存档行同一解码，
 * factions / squads / generations 走 PackArmies；rc.4 形状的 factions/、bosses/ 先经迁移层在内存里转成新形状再读。
 * 整轮全部通过才发布（军队与编制同时交给 ContentRegistry），有错保留上一版；停服清空，换世界不串档
 */
public final class PackDefs {
    private PackDefs() {}

    /** Bot 层三类 */
    public static final List<Table<?>> TABLES = List.of(BOTS, STYLES, PROFICIENCIES);
    /** Bot 的 naming / skin 可引用的两类 */
    public static final List<Table<?>> NAMED = List.of(RULES, SKINS);
    static final List<Table<?>> ALL = java.util.stream.Stream.of(TABLES, NAMED, PackArmies.TABLES).flatMap(List::stream).toList();
    private static final String BRAIN_PATH = "$[\"" + SharePack.BRAIN + "\"]";

    /** 数据包目录名：起名规则的存档表键是 nameRules，数据包目录是 name_rules（protocols_1217 §1） */
    static String dir(Table<?> t) {
        return t == RULES ? "name_rules" : t.key();
    }

    /**
     * 一个胜出的资源文件：ref = namespace:path，text = null 为读不出；migrated = 迁移层转出的新形状（text 不用），
     * origin = 报错时指向的原文件（转换来源），null 按 ref 推
     */
    public record Source(String pack, Table<?> table, String ref, String text, JsonObject migrated, String origin) {
        public Source(String pack, Table<?> table, String ref, String text) {
            this(pack, table, ref, text, null, null);
        }

        String where() {
            if (origin != null) return origin;
            int colon = ref.indexOf(':');
            return "data/" + ref.substring(0, colon) + "/playerecho/" + dir(table) + "/" + ref.substring(colon + 1) + ".json";
        }
    }

    record Data(Map<String, BotEntries.Bot> bots, Map<String, Styles.Style> styles, Map<String, Proficiencies.Proficiency> proficiencies,
                Map<String, JsonObject> rules, Map<String, JsonObject> skins, Map<String, JsonObject> armies, Map<String, JsonObject> squads,
                Map<String, JsonObject> generations, Map<Table<?>, Map<String, Header>> headers) {
        static final Data EMPTY = new Data(Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), Map.of());

        Map<String, ?> of(Table<?> t) {
            return t == BOTS ? bots : t == STYLES ? styles : t == PROFICIENCIES ? proficiencies : t == RULES ? rules : t == SKINS ? skins
                    : t == PackArmies.FACTIONS ? armies : t == PackArmies.SQUADS ? squads : t == PackArmies.GENERATIONS ? generations : Map.of();
        }

        /** 加载回执：各类条数 */
        String counts() {
            StringBuilder out = new StringBuilder();
            for (Table<?> t : ALL) out.append(out.isEmpty() ? "" : " ").append(dir(t)).append(' ').append(of(t).size());
            return out.toString();
        }
    }

    /** data = null 表示本轮未发布；problems 按资源与路径排序，格式「包名 资源路径 键路径 [错误码] 原因」 */
    public record Result(Data data, List<String> problems) {}

    /**
     * 一轮编译要的外部事实：packKit = 本轮数据包 kit；aliases = 内置召唤名与独立 Bot 召唤名（数据包领袖别名不能撞）；
     * skin = 签名皮肤验签（有服务器时按档案公钥，单元测试不验）；png = 读数据包里的文件（命名空间:路径 → 字节，没有为 null）
     */
    public record Context(Predicate<String> packKit, Set<String> aliases, java.util.function.Consumer<JsonObject> skin,
                          java.util.function.Function<String, byte[]> png) {
        public Context(Predicate<String> packKit, Set<String> aliases, java.util.function.Consumer<JsonObject> skin) {
            this(packKit, aliases, skin, id -> null);
        }

        static Context of(Predicate<String> packKit) {
            return new Context(packKit, Set.of(), signed -> {});
        }
    }

    /** 数据包 PNG 皮肤行（skins/ 写 png 不写 signed）解码后的字段：name、png（命名空间:路径）、sha256 */
    public static final String PNG_SHA = "sha256";

    private static volatile Data current = Data.EMPTY;

    public static BotEntries.Bot bot(String ref) { return ref == null ? null : current.bots().get(ref); }
    public static Styles.Style style(String ref) { return ref == null ? null : current.styles().get(ref); }
    public static Proficiencies.Proficiency proficiency(String ref) { return ref == null ? null : current.proficiencies().get(ref); }
    /** 数据包起名规则一行（name、rule）；没有为 null */
    public static JsonObject rule(String ref) { return ref == null ? null : current.rules().get(ref); }
    /** 数据包皮肤一行（name 与 signed，或 name、png、sha256）；没有为 null */
    public static JsonObject skin(String ref) { return ref == null ? null : current.skins().get(ref); }
    /** 数据包生成（protocols_1217 §5）：内部形状 name / positions / squads / difficulty；没有为 null */
    public static JsonObject generation(String ref) { return ref == null ? null : current.generations().get(ref); }

    static Object get(String type, String ref) {
        for (Table<?> t : ALL) if (t.type().equals(type)) return current.of(t).get(ref);
        return null;
    }

    /** 一条数据包定义的抬头；没有这条为 null */
    public static Header header(Table<?> t, String ref) {
        return ref == null ? null : current.headers().getOrDefault(t, Map.of()).get(ref);
    }

    /** 目录行：ref → 抬头，按 ref 排序 */
    public static Map<String, Header> headers(Table<?> t) {
        return current.headers().getOrDefault(t, Map.of());
    }

    /** 目录行：ref → 显示名，按 ref 排序 */
    public static Map<String, String> names(Table<?> t) {
        Map<String, String> out = new LinkedHashMap<>();
        headers(t).forEach((ref, h) -> out.put(ref, h.name(null)));
        return out;
    }

    public static void clear() {
        publish(Data.EMPTY, id -> null);
    }

    /** png = 读数据包文件（Context.png）：本轮发布后皮肤行的 PNG 交给签名器，换掉上一轮的（没发布的轮次一张也不留） */
    private static void publish(Data data, java.util.function.Function<String, byte[]> png) {
        current = data;
        io.github.noncontextual.playerecho.brain.data.ContentRegistry.publishPacks(data.armies(), data.squads());
        Map<String, byte[]> pngs = new LinkedHashMap<>();
        for (JsonObject row : data.skins().values()) {
            if (!row.has(PNG_SHA)) continue;
            String sha = row.get(PNG_SHA).getAsString();
            byte[] bytes = png.apply(row.get("png").getAsString());
            if (bytes != null && sha.equals(io.github.noncontextual.playerecho.world.SignedSkins.sha256(bytes))) pngs.put(sha, bytes);
        }
        io.github.noncontextual.playerecho.world.SignedSkins.get().packs(pngs);
    }

    /**
     * 服务端启动与资源重载（原版重载成功后）：先编译数据包 kit 与其余各类，全部无错才同时切换；
     * 任一有错都保留上一版（protocols_1214 §9）。回执写服务端日志，另发给在线管理员（protocols_1217 §6）。
     * reservedAliases = 数据包领袖别名不能撞的名字（FactionTemplateLoader.reservedAliases，启动层传入）
     */
    public static void reload(MinecraftServer server, Set<String> reservedAliases) {
        KitPacks.PackRound kits = KitPacks.compilePacks(server);
        Result defs = compile(sources(server), new Context(kits.ids()::contains, reservedAliases, signed -> SharePack.verify(server, signed), id -> resource(server, id)));
        List<String> problems = new ArrayList<>(kits.problems);
        problems.addAll(defs.problems());
        if (problems.isEmpty()) {
            KitPacks.publishPacks(kits);
            publish(defs.data(), id -> resource(server, id));
            String receipt = "数据包已加载：kits " + kits.ids().size() + " " + current.counts();
            ModLog.LOG.info("[pack] {}", receipt);
            tellOps(server, receipt, List.of());
            return;
        }
        for (String line : problems) ModLog.dataFailure(line, new IllegalArgumentException("数据包定义本轮未发布，沿用上一版"));
        tellOps(server, "数据包定义有 " + problems.size() + " 处错误，本轮未发布，沿用上一版：", problems);
    }

    private static void tellOps(MinecraftServer server, String head, List<String> lines) {
        if (server == null) return;
        for (var p : server.getPlayerList().getPlayers()) {
            if (!io.github.noncontextual.playerecho.access.Perm.op(p)) continue;
            p.sendSystemMessage(net.minecraft.network.chat.Component.literal("[PlayerEcho] " + head)
                    .withStyle(lines.isEmpty() ? net.minecraft.ChatFormatting.GRAY : net.minecraft.ChatFormatting.RED));
            for (String line : lines.subList(0, Math.min(lines.size(), 20)))
                p.sendSystemMessage(net.minecraft.network.chat.Component.literal("  " + line).withStyle(net.minecraft.ChatFormatting.RED));
            if (lines.size() > 20) p.sendSystemMessage(net.minecraft.network.chat.Component.literal("  …其余 " + (lines.size() - 20) + " 条见服务端日志"));
        }
    }

    /** 校验并在全部通过时整份替换目录；返回问题清单 */
    static List<String> apply(List<Source> sources, Predicate<String> packKit) {
        return apply(sources, Context.of(packKit));
    }

    static List<String> apply(List<Source> sources, Context ctx) {
        Result r = compile(sources, ctx);
        if (r.data() != null) publish(r.data(), ctx.png());
        return r.problems();
    }

    /** 数据包里的一个文件（data/<命名空间>/<路径>），最多读 SkinLibrary.MAX_BYTES + 1 字节；没有或读不出为 null */
    private static byte[] resource(MinecraftServer server, String id) {
        var key = net.minecraft.resources.Identifier.tryParse(id);
        var found = key == null ? java.util.Optional.<net.minecraft.server.packs.resources.Resource>empty() : server.getResourceManager().getResource(key);
        if (found.isEmpty()) return null;
        try (var in = found.get().open()) {
            return in.readNBytes(io.github.noncontextual.playerecho.world.SkinLibrary.MAX_BYTES + 1);
        } catch (IOException unreadable) {
            ModLog.dataFailure(id, unreadable);
            return null;
        }
    }

    private static List<Source> sources(MinecraftServer server) {
        List<Source> out = new ArrayList<>();
        List<Table<?>> tables = new ArrayList<>(ALL);
        tables.add(PackArmies.BOSSES);
        for (Table<?> t : tables) {
            String prefix = "playerecho/" + dir(t);
            server.getResourceManager().listResources(prefix, id -> id.getPath().endsWith(".json")).forEach((id, resource) -> {
                String path = id.getPath();
                String ref = id.getNamespace() + ":" + path.substring(prefix.length() + 1, path.length() - ".json".length());
                String text;
                try (var reader = resource.openAsReader()) {
                    text = reader.lines().collect(java.util.stream.Collectors.joining("\n"));
                } catch (IOException | RuntimeException unreadable) {
                    text = null;
                }
                out.add(new Source(resource.sourcePackId(), t, ref, text));
            });
        }
        return out;
    }

    static Result compile(List<Source> sources, Predicate<String> packKit) {
        return compile(sources, Context.of(packKit));
    }

    static Result compile(List<Source> input, Context ctx) {
        Map<String, String> problems = new TreeMap<>();
        List<Source> sources = legacy(input, problems);
        Map<Table<?>, Map<String, Object>> decoded = new LinkedHashMap<>();
        Map<Table<?>, Map<String, Source>> origin = new LinkedHashMap<>();
        for (Table<?> t : ALL) {
            decoded.put(t, new TreeMap<>());
            origin.put(t, new TreeMap<>());
        }
        Map<Table<?>, Map<String, Header>> headers = new LinkedHashMap<>();
        for (Source s : sources) {
            try {
                if (origin.get(s.table()).put(s.ref(), s) != null) throw new Diagnostic("DUPLICATE", "$", "同一类型同一 ID 出现两次");
                decoded.get(s.table()).put(s.ref(), decode(s, ctx, h -> headers.computeIfAbsent(s.table(), t -> new TreeMap<>()).put(s.ref(), h)));
            } catch (RuntimeException bad) {
                report(problems, s, bad);
            }
        }
        PackArmies.Lookup lookup = lookup(decoded, origin, ctx.packKit());
        for (Table<?> t : ALL) for (String ref : new ArrayList<>(decoded.get(t).keySet())) {
            Source s = origin.get(t).get(ref);
            Object value = decoded.get(t).get(ref);
            try {
                if (PackArmies.TABLES.contains(t)) decoded.get(t).put(ref, PackArmies.link(t, ref, (JsonObject) value, s.migrated() != null, lookup));
                else link(t, ref, value, decoded, origin, ctx.packKit());
            } catch (RuntimeException bad) {
                report(problems, s, bad);
            }
        }
        @SuppressWarnings("unchecked") Map<String, JsonObject> armies = (Map<String, JsonObject>) (Map<String, ?>) decoded.get(PackArmies.FACTIONS);
        PackArmies.aliases(armies, ctx.aliases()).forEach((ref, d) -> report(problems, origin.get(PackArmies.FACTIONS).get(ref), d));
        if (!problems.isEmpty()) return new Result(null, List.copyOf(problems.values()));
        return new Result(new Data(frozen(decoded.get(BOTS)), frozen(decoded.get(STYLES)), frozen(decoded.get(PROFICIENCIES)),
                frozen(decoded.get(RULES)), frozen(decoded.get(SKINS)), frozen(decoded.get(PackArmies.FACTIONS)), frozen(decoded.get(PackArmies.SQUADS)),
                frozen(decoded.get(PackArmies.GENERATIONS)), headers), List.of());
    }

    private static void report(Map<String, String> problems, Source s, RuntimeException bad) {
        Diagnostic d = diagnostic(bad);
        problems.put(s.where() + "\u0000" + d.path, line(s, d));
    }

    /**
     * rc.4 形状的 factions/ 与全部 bosses/（protocols_1217 §7）：按 namespace 交给迁移层，转出的军队顶替原文件，转出的编制作为新的 squads/ 资源，
     * 报错指回原文件；不是 rc.4 形状的 bosses/ 文件、或没装迁移层时，bosses/ 报错
     */
    private static List<Source> legacy(List<Source> input, Map<String, String> problems) {
        Map<String, Map<String, JsonObject>> factions = new TreeMap<>(), bosses = new TreeMap<>();
        Map<String, Source> files = new LinkedHashMap<>();
        for (Source s : input) {
            if (s.table() != PackArmies.FACTIONS && s.table() != PackArmies.BOSSES || s.text() == null) continue;
            int colon = s.ref().indexOf(':');
            try {
                JsonObject root = KitProtocol.read(new StringReader(s.text()));
                (s.table() == PackArmies.FACTIONS ? factions : bosses).computeIfAbsent(s.ref().substring(0, colon), k -> new TreeMap<>()).put(s.ref().substring(colon + 1), root);
                files.put(s.table().key() + "\u0000" + s.ref(), s);
            } catch (RuntimeException unreadable) {
                if (s.table() == PackArmies.BOSSES) report(problems, s, unreadable);
            }
        }
        Map<String, JsonObject> replaced = new LinkedHashMap<>();
        List<Source> extra = new ArrayList<>();
        Set<String> converted = new java.util.HashSet<>();
        var namespaces = new java.util.TreeSet<>(factions.keySet());
        namespaces.addAll(bosses.keySet());
        for (String ns : namespaces) {
            var f = factions.getOrDefault(ns, Map.of());
            var b = bosses.getOrDefault(ns, Map.of());
            io.github.noncontextual.playerecho.world.Migration.Armies out;
            try {
                out = io.github.noncontextual.playerecho.world.Migration.armies(ns, f, b);
            } catch (RuntimeException bad) {
                // 迁移层整批出错：这个 namespace 的旧文件各自报错，不打断这一轮的逐文件校验（C20）
                for (String k : f.keySet()) if (files.get("factions\u0000" + ns + ":" + k) instanceof Source s) report(problems, s, bad);
                for (String k : b.keySet()) if (files.get("bosses\u0000" + ns + ":" + k) instanceof Source s) report(problems, s, bad);
                continue;
            }
            if (out == null) continue;
            for (String k : out.factions()) converted.add("factions\u0000" + ns + ":" + k);
            for (String k : out.bosses()) converted.add("bosses\u0000" + ns + ":" + k);
            for (var e : out.files().entrySet()) {
                String path = e.getKey().substring(0, e.getKey().length() - ".json".length());
                String ref = ns + ":" + path.substring(path.indexOf('/') + 1);
                if (path.startsWith("factions/")) replaced.put(ref, e.getValue());
                else if (path.startsWith("squads/")) {
                    String boss = out.origin().getOrDefault(e.getKey(), ref.substring(ref.lastIndexOf('/') + 1));
                    Source from = files.get("bosses\u0000" + ns + ":" + boss);
                    extra.add(new Source(from == null ? "?" : from.pack(), PackArmies.SQUADS, ref, null, e.getValue(),
                            from == null ? "data/" + ns + "/playerecho/" + path + ".json" : from.where()));
                }
            }
        }
        List<Source> out = new ArrayList<>();
        for (Source s : input) {
            if (s.table() == PackArmies.BOSSES) {
                if (s.text() != null && !converted.contains("bosses\u0000" + s.ref()) && files.containsKey("bosses\u0000" + s.ref()))
                    report(problems, s, new Diagnostic("UNKNOWN", "$", "bosses/ 已取消（protocols_1217 §1）：领袖与编制写进 factions/ 的 leaders 与 squads/"));
                continue;
            }
            if (s.table() == PackArmies.FACTIONS && converted.contains("factions\u0000" + s.ref()) && replaced.containsKey(s.ref()))
                out.add(new Source(s.pack(), s.table(), s.ref(), null, replaced.get(s.ref()), s.where()));
            else out.add(s);
        }
        out.addAll(extra);
        return out;
    }

    /** 链接军队、编制、生成时看的目录：内置走 PresetCatalog / FactionDefs，数据包走本轮解码结果 */
    private static PackArmies.Lookup lookup(Map<Table<?>, Map<String, Object>> decoded, Map<Table<?>, Map<String, Source>> origin, Predicate<String> packKit) {
        return new PackArmies.Lookup() {
            @Override public BotEntries.Bot bot(String ref) {
                return PresetCatalog.id(ref) != null ? PresetCatalog.bots().get(ref) : decoded.get(BOTS).get(ref) instanceof BotEntries.Bot b ? b : null;
            }

            @Override public boolean listed(Table<?> t, String ref) {
                return origin.containsKey(t) && origin.get(t).containsKey(ref);
            }

            @Override public JsonObject squad(String ref) {
                if (PresetCatalog.id(ref) != null) return io.github.noncontextual.playerecho.kits.FactionDefs.squadFile(ref);
                return decoded.get(PackArmies.SQUADS).get(ref) instanceof JsonObject s ? s : null;
            }

            @Override public boolean kit(String ref) {
                return PresetCatalog.id(ref) != null ? PresetCatalog.known("kit", ref) : packKit.test(ref);
            }

            @Override public boolean army(String ref) {
                String id = PresetCatalog.id(ref);
                return id != null ? io.github.noncontextual.playerecho.brain.data.ContentRegistry.get().factionIds().contains(id)
                        : decoded.get(PackArmies.FACTIONS).containsKey(ref);
            }

            @Override public NameRules.Rule rule(String ref) {
                if (ref != null && decoded.get(RULES).get(ref) instanceof JsonObject row) return NameRules.rule(ref, row.getAsJsonObject("rule"));
                return Players.Entries.NONE.rule(ref);
            }
        };
    }

    @SuppressWarnings("unchecked")
    private static <T> Map<String, T> frozen(Map<String, Object> rows) {
        return Collections.unmodifiableMap(new TreeMap<>((Map<String, T>) rows));
    }

    private static Diagnostic diagnostic(RuntimeException bad) {
        return bad instanceof Diagnostic d ? d : new Diagnostic("FIELD", "$", String.valueOf(bad.getMessage()));
    }

    private static String line(Source s, Diagnostic d) {
        return s.pack() + " " + s.where() + " " + d.getMessage();
    }

    private static Object decode(Source s, Context ctx, java.util.function.Consumer<Header> header) {
        if (s.migrated() != null) header.accept(new Header(Map.of("", s.migrated().get("name") instanceof JsonPrimitive n ? n.getAsString() : s.ref()), null, null, null));
        if (s.migrated() != null) return PackArmies.decode(s.table(), s.ref(), s.migrated(), true);
        if (s.text() == null) throw new Diagnostic("FORMAT", "$", "读不出文件");
        if (!KitProtocol.packRef(s.ref())) throw new Diagnostic("SCOPE", "$", "资源 ID 用了保留命名空间或非法路径：" + s.ref());
        Table<?> t = s.table();
        JsonObject parsed = KitProtocol.read(new StringReader(s.text()));
        boolean army = PackArmies.TABLES.contains(t);
        JsonObject root = army ? parsed : io.github.noncontextual.playerecho.world.Migration.pack(t.key(), s.where(), parsed);
        KitProtocol.checkHeader(root);
        Header own = Header.take(root);
        if (own.icon() != null) checkIcon(own.icon());
        header.accept(own);
        if (army || t == BOTS) root.remove("icon");
        if (army) return PackArmies.decode(t, s.ref(), root, false);
        JsonObject body = root.deepCopy();
        body.remove("format");
        JsonElement png = t == SKINS ? body.remove("png") : null;
        JsonObject row = SharePack.unpack(t, body);
        if (t == BOTS && own.icon() != null) row.addProperty("icon", own.icon());
        if (row.get("nick") instanceof JsonPrimitive nick && !io.github.noncontextual.playerecho.kits.PlayerNames.encodable(nick.getAsString()))
            throw new Diagnostic("FIELD", "$.nick", "新文件的 nick 只收可编码游戏名（不含历史别名）");
        if (png != null) return pngSkin(s, row, png, ctx);
        if (t == BOTS) checkSkinPool(row.get("skin"));
        Object value;
        try {
            value = t.decode().apply(row);
        } catch (Diagnostic d) {
            throw d;
        } catch (RuntimeException bad) {
            if (t == RULES) throw new Diagnostic("FIELD", "$.rule", "起名规则不可用：" + bad.getMessage());
            if (t == SKINS) throw new Diagnostic("FIELD", "$.signed", "signed 须且只须有 value、signature 两个字符串");
            throw bad;
        }
        if (t == SKINS) {
            try {
                ctx.skin().accept(row.getAsJsonObject("signed"));
            } catch (IllegalArgumentException bad) {
                throw new Diagnostic("SKIN", "$.signed", "签名皮肤校验失败（贴图须在 textures.minecraft.net，签名按服务器档案公钥验）");
            }
        }
        scope(t, value);
        return value;
    }

    private static void checkIcon(String id) {
        try {
            SharePack.checkIcon(id);
        } catch (IllegalArgumentException bad) {
            throw new Diagnostic("ICON", "$.icon", "不是可用的物品 ID");
        }
    }

    /** 兵种皮肤池（§8.1）：skin 写数组时逐项查形状，错在哪一项报哪一项；引用是否存在由 link 按 $.skin[i] 报 REF */
    private static void checkSkinPool(JsonElement skin) {
        if (!(skin instanceof com.google.gson.JsonArray pool)) return;
        if (pool.isEmpty() || pool.size() > io.github.noncontextual.playerecho.kits.PresetDefs.POOL_MAX)
            throw new Diagnostic("FIELD", "$.skin", "兵种皮肤池须有 1–" + io.github.noncontextual.playerecho.kits.PresetDefs.POOL_MAX + " 项，收到 " + pool.size());
        for (int i = 0; i < pool.size(); i++) {
            String ref = pool.get(i) instanceof JsonPrimitive p && p.isString() ? p.getAsString() : null;
            boolean ok = ref != null && (ref.startsWith(io.github.noncontextual.playerecho.world.SkinLibrary.REF)
                    ? io.github.noncontextual.playerecho.world.SkinLibrary.name(ref) != null : PresetCatalog.isRef(ref));
            if (!ok) throw new Diagnostic("FIELD", "$.skin[" + i + "]", "兵种皮肤池的每一项须是一个皮肤引用，收到 " + pool.get(i));
        }
    }

    /** skins/ 行写 png = 本数据包里的皮肤图（同命名空间下的路径）；服务器后台送 MineSkin 签名（SignedSkins），签好前原版客户端看到默认皮肤 */
    private static JsonObject pngSkin(Source s, JsonObject row, JsonElement png, Context ctx) {
        if (row.has("signed")) throw new Diagnostic("FIELD", "$.png", "png 与 signed 只写一个");
        String path = png instanceof JsonPrimitive p && p.isString() ? p.getAsString() : null;
        if (path == null || !path.matches("[a-z0-9_.-]+(/[a-z0-9_.-]+)*[.]png") || path.contains(".."))
            throw new Diagnostic("FIELD", "$.png", "png 须是本数据包命名空间下的路径，如 playerecho/skins/<名>.png");
        String ns = s.ref().substring(0, s.ref().indexOf(':'));
        byte[] data = ctx.png().apply(ns + ":" + path);
        if (data == null) throw new Diagnostic("SKIN", "$.png", "数据包里没有 data/" + ns + "/" + path);
        String bad = io.github.noncontextual.playerecho.world.SkinLibrary.problem(data);
        if (bad != null) throw new Diagnostic("SKIN", "$.png", "不是可用的皮肤图（PNG，64×64 或 64×32，≤ 64 KB）：" + bad);
        JsonObject out = new JsonObject();
        out.add("name", row.get("name"));
        if (row.has("icon")) out.add("icon", row.get("icon"));
        out.addProperty("png", ns + ":" + path);
        out.addProperty(PNG_SHA, io.github.noncontextual.playerecho.world.SignedSkins.sha256(data));
        return out;
    }

    @SuppressWarnings("unchecked")
    private static <T> void scope(Table<T> t, Object value) {
        references(t, t.encode().apply((T) value), (target, field, ref) -> {
            String path = path(t, field);
            // 皮肤库引用（library:<文件名>，可有大写）已由 checkSkinPool / SkinLibrary.name 查过形状，不是资源名
            if (target == SKINS && io.github.noncontextual.playerecho.world.SkinLibrary.name(ref) != null) return ref;
            KitProtocol.decodeRef(new JsonPrimitive(ref), path, true);
            if (target == KITS) KitProtocol.checkKitRef(ref, true, true);
            return ref;
        });
    }

    private static String path(Table<?> t, String field) {
        String root = field.replaceAll("\\[.*", "");
        return (SharePack.brainKeys(t).contains(root) ? BRAIN_PATH + "." : "$.") + field;
    }

    /** 引用了本轮有文件但自身已报错的对象时不再重复报（同一根因只报一次） */
    private static void link(Table<?> t, String ref, Object value, Map<Table<?>, Map<String, Object>> decoded,
                             Map<Table<?>, Map<String, Source>> origin, Predicate<String> packKit) {
        if (value instanceof Styles.Style style) {
            var problem = Styles.chainProblem(ref, style, r -> decoded.get(STYLES).get(r) instanceof Styles.Style s ? s : null);
            if (problem == null || problem.missing() != null && origin.get(STYLES).containsKey(problem.missing())) return;
            throw new Diagnostic(problem.code(), BRAIN_PATH + (problem.code().equals("KEY") || problem.code().equals("RANGE") ? ".prefs" : ".base"), problem.message());
        }
        if (!(value instanceof BotEntries.Bot bot)) return;
        references(BOTS, BOTS.encode().apply(bot), (target, field, r) -> {
            boolean found = PresetCatalog.id(r) != null || target == SKINS && io.github.noncontextual.playerecho.world.SkinLibrary.name(r) != null ? PresetCatalog.known(target.type(), r)
                    : target == KITS ? packKit.test(r) : decoded.containsKey(target) && decoded.get(target).containsKey(r);
            if (!found && !(origin.containsKey(target) && origin.get(target).containsKey(r))) throw new Diagnostic("REF", path(BOTS, field), "找不到 " + target.type() + " " + r);
            return r;
        });
    }
}
