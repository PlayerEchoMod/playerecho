package io.github.noncontextual.playerecho.kits;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.noncontextual.playerecho.world.WorldState;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import net.minecraft.SharedConstants;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.packs.PackType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.LevelResource;

/** Kit 的进出：VexBot 文件夹转数据包、导出成数据包里的一份 JSON、同一个服内的分享码 */
public final class KitFiles {
    private KitFiles() {}

    private static final String VEX_PACK = "vexbot_kits", SHARES = "kitShares", CODE_CHARS = "23456789ABCDEFGHJKMNPQRSTUVWXYZ";
    private static final int CODE_LENGTH = 6;

    private static void write(Path at, JsonObject json) throws IOException {
        Files.createDirectories(at.getParent());
        Files.writeString(at, new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(json));
    }

    /** 文件名里只留数据包认的字符 */
    static String fileId(String name) {
        String id = name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_.-]", "_");
        return id.isEmpty() ? "kit" : id;
    }

    // ---------------- VexBot 文件夹 ----------------

    /** saved = 转好的套数，dropped = 认不出或不许带的物品件数，failed = 整个没转的文件名 */
    public record Imported(int saved, int dropped, List<String> failed) {}

    /**
     * dir 下每个 JSON 转成世界数据包 vexbot_kits 里的一套 Kit，重新加载数据包后出现。不写进玩家存档：几百套会让存档每次保存都变慢。
     * 再导一次会覆盖同名文件
     */
    public static Imported importVex(MinecraftServer server, Path dir) throws IOException {
        Path pack = server.getWorldPath(LevelResource.DATAPACK_DIR).resolve(VEX_PACK);
        List<Path> files;
        try (var all = Files.list(dir)) {
            files = all.filter(f -> f.getFileName().toString().endsWith(".json")).sorted().toList();
        }
        int saved = 0;
        int[] dropped = {0};
        List<String> failed = new ArrayList<>();
        Set<String> used = new HashSet<>();
        for (Path f : files) {
            String name = f.getFileName().toString();
            name = name.substring(0, name.length() - ".json".length());
            try {
                JsonObject kit = vexKit(server, name, JsonParser.parseString(Files.readString(f)).getAsJsonObject(), dropped);
                if (kit.getAsJsonObject("items").isEmpty() && !kit.has("ender")) throw new IllegalArgumentException("空的");
                String id = fileId(name);
                for (int n = 2; !used.add(id); n++) id = fileId(name) + "_" + n;
                write(pack.resolve("data/vexbot/playerecho/kits/" + id + ".json"), kit);
                saved++;
            } catch (RuntimeException | IOException bad) {
                failed.add(name);
            }
        }
        if (saved > 0) {
            var version = SharedConstants.getCurrentVersion().packVersion(PackType.SERVER_DATA);
            JsonArray format = new JsonArray();
            format.add(version.major());
            format.add(version.minor());
            JsonObject meta = new JsonObject(), body = new JsonObject();
            body.addProperty("description", "VexBot Kit");
            body.add("min_format", format);
            body.add("max_format", format.deepCopy());
            meta.add("pack", body);
            write(pack.resolve("pack.mcmeta"), meta);
        }
        return new Imported(saved, dropped[0], failed);
    }

    private static JsonObject vexKit(MinecraftServer server, String name, JsonObject raw, int[] dropped) {
        JsonObject out = new JsonObject();
        out.addProperty("format", KitProtocol.FORMAT);
        out.addProperty("name", name);
        out.addProperty("group", "VexBot");
        out.add("items", vexSlots(server, raw, Kits.SIZE, dropped));
        if (raw.get("ender") instanceof JsonObject chest) {
            JsonObject ender = vexSlots(server, chest, Kits.ENDER_SIZE, dropped);
            if (!ender.isEmpty()) out.add("ender", ender);
        }
        KitProtocol.decodeKit(out, true);
        return out;
    }

    /** 坏的那一格去掉，其余照转；首领信物、Dev 图腾由 decodeItem / stack 拒收 */
    private static JsonObject vexSlots(MinecraftServer server, JsonObject raw, int size, int[] dropped) {
        JsonObject out = new JsonObject();
        for (int i = 0; i < size; i++) {
            if (!(raw.get(Integer.toString(i)) instanceof JsonObject from)) continue;
            JsonObject item = new JsonObject();
            for (String key : List.of("id", "count", "components")) if (from.has(key)) item.add(key, from.get(key));
            try {
                PackKits.stack(server, KitProtocol.decodeItem(item, "$", false), "$");
                out.add(Integer.toString(i), item);
            } catch (RuntimeException bad) {
                dropped[0]++;
            }
        }
        return out;
    }

    // ---------------- 导出 ----------------

    /** 写出 dir/名字.json（数据包 playerecho/kits 的格式），单格设置写成 modifiers；绑定的随机方案不在里面 */
    public static Path export(MinecraftServer server, UUID owner, Kits.Kit kit, Path dir) throws IOException {
        JsonObject out = new JsonObject();
        out.addProperty("format", KitProtocol.FORMAT);
        out.addProperty("name", kit.name());
        out.add("items", slots(server, kit.items()));
        if (kit.ender() != null) out.add("ender", slots(server, kit.ender()));
        JsonArray modifiers = new JsonArray();
        for (var e : KitRandom.cells(WorldState.players().read(owner), Kits.spawnRef(kit)).entrySet()) {
            JsonObject m = modifier(e.getValue().getAsJsonObject());
            if (m.isEmpty()) continue;
            m.addProperty("slots", Integer.parseInt(e.getKey()));
            modifiers.add(m);
        }
        if (!modifiers.isEmpty()) out.add("modifiers", modifiers);
        KitProtocol.decodeKit(out, true);
        Path at = dir.resolve(fileId(kit.name()) + ".json");
        write(at, out);
        return at;
    }

    private static JsonObject slots(MinecraftServer server, List<ItemStack> items) {
        JsonObject out = new JsonObject();
        for (int i = 0; i < items.size(); i++) {
            ItemStack item = KitIssue.keep(items.get(i));
            if (!item.isEmpty()) out.add(Integer.toString(i), ItemStack.CODEC.encodeStart(Kits.ops(server), item).getOrThrow());
        }
        return out;
    }

    /** 单格设置 → 数据包的修正规则：两边写法不同的是出现概率（分布 / 数字）、替换表（p / values）和耐久的键名 */
    static JsonObject modifier(JsonObject cell) {
        JsonObject m = new JsonObject();
        if (cell.has(KitRandom.CHANCE)) m.add("chance", cell.get(KitRandom.CHANCE) instanceof JsonObject o ? o.get("p") : cell.get(KitRandom.CHANCE));
        if (cell.has(KitRandom.AMOUNT)) m.add("count", cell.get(KitRandom.AMOUNT));
        if (cell.has(KitRandom.WEAR)) m.add("durability", cell.get(KitRandom.WEAR));
        if (cell.has(KitRandom.LOOT_TABLE)) m.add("lootTable", cell.get(KitRandom.LOOT_TABLE));
        if (cell.get(KitRandom.SWAP) instanceof JsonObject swap) {
            JsonObject replace = new JsonObject();
            replace.addProperty("dist", "categorical");
            replace.add("values", swap.get("p"));
            m.add("replace", replace);
        }
        return m;
    }

    // ---------------- 分享码 ----------------

    /** 这套自建 Kit 的分享码：已经有就给原来那个；存不下为 null。码指着原件，所有者改了它，领到的就是新的 */
    public static String share(UUID owner, int no) {
        JsonObject all = shares();
        for (var e : all.entrySet())
            if (e.getValue() instanceof JsonObject s && owner.toString().equals(s.get("owner").getAsString()) && s.get("no").getAsInt() == no) return e.getKey();
        var random = new java.security.SecureRandom();
        StringBuilder code = new StringBuilder();
        do {
            code.setLength(0);
            for (int i = 0; i < CODE_LENGTH; i++) code.append(CODE_CHARS.charAt(random.nextInt(CODE_CHARS.length())));
        } while (all.has(code.toString()));
        JsonObject row = new JsonObject();
        row.addProperty("owner", owner.toString());
        row.addProperty("no", no);
        all.add(code.toString(), row);
        return Kits.persist(() -> WorldState.root().add(SHARES, all), SHARES) ? code.toString() : null;
    }

    private static JsonObject shares() {
        return WorldState.root().get(SHARES) instanceof JsonObject all ? all.deepCopy() : new JsonObject();
    }

    /** 分享码指着的那套；没有这个码、原件已删为 null */
    public static KitDrafts.Draft shared(MinecraftServer server, String code) {
        if (!(shares().get(code.toUpperCase(Locale.ROOT)) instanceof JsonObject row)) return null;
        JsonObject root = WorldState.players().read(UUID.fromString(row.get("owner").getAsString()));
        String ref = Kits.CUSTOM_REF + row.get("no").getAsInt();
        Kits.Kit kit = Kits.custom(server, root, ref);
        return kit == null ? null : new KitDrafts.Draft(kit.name(), kit.items(), kit.ender(), kit.iconId(), null, null, KitRandom.cells(root, ref));
    }
}
