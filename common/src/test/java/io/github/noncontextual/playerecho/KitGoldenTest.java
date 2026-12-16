package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.KitFillTest.Ops;
import io.github.noncontextual.playerecho.KitFillTest.Tok;
import io.github.noncontextual.playerecho.kits.FactionDefs;
import io.github.noncontextual.playerecho.kits.KitEras;
import io.github.noncontextual.playerecho.kits.KitFill;
import io.github.noncontextual.playerecho.kits.Kits;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 内置 kit 金样（kit 层统一 12-10，design/kit_unify_1210.md）：Kits.allBuiltinIds 的每一套照 Kits.builtinContents 的分支跑字符串物品的同一条路
 * （boss_kits 定格原样、导入时期 KitFill.imported、tier:* 只换喷溅、其余底稿 + 号角 + KitFill.pipeline + FlameFrags 狼炮），41 格与备用盒逐格写成文本，
 * 和 kit_golden.txt 逐行比。这份文本也是「某兵最终拿到什么」的一处可查清单：KIT_SHOW=&lt;id&gt; 只打印那一套；KIT_GOLDEN=&lt;文件&gt; 重写金样（内容有意改动时）。
 * 与生产的差别：物品按字符串比较（无注册表），导入时期的符号项记成 special:&lt;种类&gt;，号角 / 狼炮竿是占位 Tok
 */
class KitGoldenTest {
    static final String GOLDEN = "/fakesoldiers/kit_golden.txt";

    @Test
    void everyBuiltinKitMatchesTheGolden() throws Exception {
        String now = dumpAll();
        String show = System.getenv("KIT_SHOW");
        if (show != null) System.out.print(section(now, show));
        String out = System.getenv("KIT_GOLDEN");
        if (out != null) {
            Files.writeString(Path.of(out), now, StandardCharsets.UTF_8);
            return;
        }
        String want;
        try (var in = KitGoldenTest.class.getResourceAsStream(GOLDEN)) {
            assertNotNull(in, "no golden " + GOLDEN + " (write it with KIT_GOLDEN=<path>)");
            want = new String(in.readAllBytes(), StandardCharsets.UTF_8).replace("\r\n", "\n");
        }
        if (want.equals(now)) return;
        String[] a = want.split("\n", -1), b = now.split("\n", -1);
        List<String> diff = new ArrayList<>();
        String kit = "";
        for (int i = 0; i < Math.max(a.length, b.length) && diff.size() < 40; i++) {
            String x = i < a.length ? a[i] : "<eof>", y = i < b.length ? b[i] : "<eof>";
            if (x.startsWith("== ")) kit = x;
            if (!x.equals(y)) diff.add(kit + " | line " + (i + 1) + "\n  golden: " + x + "\n  now:    " + y);
        }
        fail("kit golden differs (" + a.length + " vs " + b.length + " lines):\n" + String.join("\n", diff));
    }

    static String section(String all, String id) {
        int at = all.indexOf("== " + id + "\n");
        if (at < 0) return "no kit " + id + "\n";
        int end = all.indexOf("\n== ", at + 1);
        return all.substring(at, end < 0 ? all.length() : end + 1);
    }

    static String dumpAll() throws Exception {
        StringBuilder b = new StringBuilder();
        for (String id : new TreeSet<>(Kits.allBuiltinIds())) {
            Ops o = new Ops();
            String path;
            List<Tok> items;
            try {
                path = route(id);
                items = kit(o, id, path);
            } catch (Exception | AssertionError e) {
                b.append("== ").append(id).append("\n  ERROR ").append(e).append('\n');
                continue;
            }
            b.append("== ").append(id).append("\n  path=").append(path).append(" used=").append(items == null ? "-" : KitFill.used(o, items)).append('\n');
            if (items != null) for (int i = 0; i < items.size(); i++) {
                Tok t = items.get(i);
                if (o.isEmpty(t)) continue;
                b.append(String.format("  %2d %s%n", i, tok(t)));
                List<Tok> box = o.boxes.get(t.comps());
                if (box != null) for (int j = 0; j < box.size(); j++) if (!o.isEmpty(box.get(j))) b.append(String.format("     box %2d %s%n", j, tok(box.get(j))));
            }
            for (String l : o.logs) b.append("  log ").append(l).append('\n');
        }
        return b.toString().replace("\r\n", "\n");
    }

    private static String tok(Tok t) {
        return t.item() + " x" + t.count() + (t.potion() == null ? "" : " potion=" + t.potion()) + (t.comps().isEmpty() || t.comps().startsWith("minecraft:") && t.comps().contains("shulker_box#") ? "" : " {" + t.comps() + "}");
    }

    /** Kits.builtinContents（ender = false）的分支 */
    static String route(String id) throws Exception {
        if (bossItems(id) != null) return "boss";
        if (KitEras.has(id)) return "era";
        if (Kits.isTokenOnlyKit(id)) return "token";
        if (Kits.isTier(id)) return "tier";
        return "pipeline";
    }

    static List<Tok> kit(Ops o, String id, String path) throws Exception {
        switch (path) {
            case "boss":
                return KitFillTest.codec(bossItems(id));
            case "token":
                return null;
            case "era": {
                KitEras.Era e = KitEras.era(id);
                List<Tok> items = KitFillTest.codec(e.items()), ender = KitFillTest.codec(e.ender(), 27), extra = new ArrayList<>(KitFillTest.codec(e.extra(), e.extra().size()));
                if (id.equals(KitFill.UNDERSCORE + "._________")) {
                    importTool(items, extra, t -> t.item().equals("minecraft:firework_rocket"), o.withCount(o.make(KitFill.K_ROCKET), 64), 0, 9);
                    importTool(items, extra, t -> t.item().equals("minecraft:elytra"), new Tok("minecraft:elytra", 1, null, ""), 0, 9);
                } else if (id.equals(Kits.FLAMEFRAGS + ".flamefrags")) importTool(items, extra, t -> t.comps().startsWith("wolf_cannon"), WOLF_ROD, 9, 36);
                KitFill.imported(o, id, items, ender, extra);
                List<Tok> out = new ArrayList<>(items);
                // 末影箱（导入时期的备用盒在这里）接在 41 格后面：41 + n
                out.addAll(ender);
                return out;
            }
            case "tier": {
                List<Tok> items = base(id);
                KitFill.splash(o, items);
                return items;
            }
            default: {
                List<Tok> items = base(id);
                FactionDefs.Era leaderOf = FactionDefs.leaderKitOwner(id);
                if (leaderOf != null && leaderOf.has(FactionDefs.Feature.HORN)) placeHorn(items, leaderOf.faction());
                KitFill.pipeline(o, id, items, () -> {
                    if (!Kits.FLAMEFRAGS.equals(id)) return;
                    int at = KitFill.fits(o, items, null) ? KitFill.empty(o, items) : -1;
                    for (int i = 35; at < 0 && i >= 9; i--) if (items.get(i).item().equals("minecraft:tnt_minecart")) at = i;
                    if (at >= 0) items.set(at, WOLF_ROD);
                });
                return items;
            }
        }
    }

    static final Tok WOLF_ROD = new Tok("minecraft:fishing_rod", 1, null, "wolf_cannon:40");

    /** SpokeSupplies.placeHorn：已有号角就换那一格，否则背包 9–35 第一个空格 */
    private static void placeHorn(List<Tok> items, String faction) {
        int at = -1;
        for (int i = 0; i < items.size() && at < 0; i++) if (items.get(i).item().equals("minecraft:goat_horn")) at = i;
        for (int i = 9; i < 36 && at < 0; i++) if (items.get(i).count() <= 0) at = i;
        if (at >= 0) items.set(at, new Tok("minecraft:goat_horn", 1, null, "horn:" + faction));
    }

    /** Kits.importTool */
    private static void importTool(List<Tok> items, List<Tok> extra, java.util.function.Predicate<Tok> type, Tok tool, int start, int end) {
        if (items.subList(start, end).stream().anyMatch(type)) return;
        int slot = start;
        while (slot < end && items.get(slot).count() > 0) slot++;
        if (slot == end) {
            slot = end - 1;
            while (slot > start && (items.get(slot).item().equals("minecraft:elytra") || items.get(slot).item().equals("minecraft:firework_rocket"))) slot--;
        }
        Tok displaced = items.set(slot, tool);
        if (displaced.count() > 0) extra.add(displaced);
    }

    private static JsonArray bossItems(String id) throws Exception {
        JsonObject boss = resource("boss_kits.json");
        return boss.has(id) && boss.getAsJsonObject(id).has("items") ? boss.getAsJsonObject(id).getAsJsonArray("items") : null;
    }

    /** 底稿：faction_kits rows / kit_null.json（KitFillTest.base），再加人物表 lawfight_characters.json 的 rows（Kits.character） */
    static List<Tok> base(String id) throws Exception {
        String name = Kits.characterName(id);
        JsonObject chars = resource("lawfight_characters.json");
        if (!Kits.factionKits().containsKey(id) && name != null && chars.has(name)) {
            JsonObject data = new JsonObject();
            data.add("rows", chars.getAsJsonArray(name));
            return KitFillTest.rows(data);
        }
        return KitFillTest.base(new Ops(), id);
    }

    private static JsonObject resource(String name) throws Exception {
        try (var in = KitGoldenTest.class.getResourceAsStream("/fakesoldiers/" + name)) {
            return JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }
}
