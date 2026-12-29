package io.github.noncontextual.playerecho.migrate;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.JsonReq;
import io.github.noncontextual.playerecho.deploy.StrikeSettings;
import io.github.noncontextual.playerecho.deploy.StrikeStore;
import io.github.noncontextual.playerecho.kits.FactionDefs;
import io.github.noncontextual.playerecho.kits.KitIds;
import io.github.noncontextual.playerecho.kits.PresetDefs;
import io.github.noncontextual.playerecho.unit.Position;
import io.github.noncontextual.playerecho.weapons.WitherCannonPattern;
import io.github.noncontextual.playerecho.world.SettingKey;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 0.9.x 按兵种数量 / 人物列表存的编制（soldiers、generals、commanders、wraith、counts、slicee、underscore、persons）→ positions / botTemplates。
 * 自动迁移（rc.4 存档里这些没人迁过，WorldMigration）和开发者面板的手动旧配置迁移（LegacyConfigMigration）共用
 */
public final class LegacyGeneration {
    private static final List<String> KEYS = List.of(SettingKey.SOLDIERS.save, SettingKey.GENERALS.save,
            SettingKey.COMMANDERS.save, SettingKey.WRAITH.save, SettingKey.SLICEE.save, SettingKey.UNDERSCORE.save, "persons");

    /** 旧版 law.json 的 rankAliases */
    private static final Map<String, String> LAW_RANKS = Map.of("high_lawman", "lawman", "commander", "elite");

    private LegacyGeneration() {}

    /** 只有 counts 时，键是凋零炮图案 id 的是炮的数量，不是编制 */
    private static boolean counts(JsonObject o) {
        if (!(o.get("counts") instanceof JsonObject counts) || counts.isEmpty()) return false;
        for (WitherCannonPattern.Pattern p : WitherCannonPattern.Pattern.values()) if (counts.has(p.id)) return false;
        return true;
    }

    static boolean legacy(JsonObject o) {
        return o != null && !o.has("positions") && (KEYS.stream().anyMatch(o::has) || counts(o));
    }

    /** 手动迁移入口：原地升级，返回跳过的项数；不是旧形状返回 -1。兵种按 NULL 优先（不知道军队） */
    public static int upgrade(JsonObject o) {
        Report report = new Report("legacy generation");
        if (!legacy(o)) return -1;
        upgrade(o, null, null, report, "generation");
        return report.unresolved().size();
    }

    /** 0.9.8 及更早的编队模板 {name, soldier, general, commander, wraith, counts, persons} → {name, positions}；不是旧模板不动 */
    static void template(JsonObject o, String faction, String era, Report report, String where) {
        if (o.has("positions") || !o.has("name") || !o.has("soldier") || !o.has("persons")) return;
        for (String rank : List.of("soldier", "general", "commander")) if (o.has(rank)) o.add(rank + "s", o.remove(rank));
        upgrade(o, faction, era, report, where);
        o.remove("botTemplates");
    }

    /** 兵种按这支军队与时期查（faction 不是有兵种表的阵营时按 NULL 优先） */
    static void upgrade(JsonObject o, String faction, String era, Report report, String where) {
        StrikeSettings s = new StrikeSettings();
        var counts = new LinkedHashMap<String, Integer>();
        counts.put("soldier", JsonReq.clampedIntOr(o, SettingKey.SOLDIERS.save, 0));
        counts.put("general", JsonReq.clampedIntOr(o, SettingKey.GENERALS.save, 0));
        counts.put("commander", JsonReq.clampedIntOr(o, SettingKey.COMMANDERS.save, 0));
        counts.put(SettingKey.WRAITH.save, JsonReq.clampedIntOr(o, SettingKey.WRAITH.save, 0));
        if (o.get("counts") instanceof JsonObject extra) for (var entry : extra.entrySet())
            if (entry.getValue() instanceof JsonPrimitive n && n.isNumber())
                counts.merge(LAW_RANKS.getOrDefault(entry.getKey(), entry.getKey()), n.getAsInt(), Integer::sum);
        String home = Legacy.hasTroops(faction) ? faction : "null";
        counts.forEach((key, n) -> {
            if (n <= 0) return;
            if (!key.contains(":")) step(report, where + ".counts." + key, () -> {
                String bot = Legacy.troop(home, era, key, true);
                if (bot == null) throw new IllegalArgumentException("unknown troop: " + key);
                s.adjust(Position.bot(bot, 0), n);
            });
            else step(report, where + ".counts." + key, () -> s.setBot(bot(key), n));
        });
        for (String flag : new String[]{SettingKey.SLICEE.save, SettingKey.UNDERSCORE.save})
            if (JsonReq.boolOr(o, flag, false)) step(report, where + "." + flag, () -> s.toggle(person(flag, null), true));
        if (o.get("persons") instanceof JsonArray persons) for (var person : persons) {
            if (!(person instanceof JsonPrimitive id) || !id.isString()) continue;
            String key = id.getAsString();
            step(report, where + ".persons." + key, () -> {
                if (key.startsWith(StrikeSettings.TEMPLATE_PREFIX)) s.selectTemplate(key.substring(StrikeSettings.TEMPLATE_PREFIX.length()), true);
                else if (key.startsWith(Legacy.AUX)) {
                    String ref = bot(key.substring(Legacy.AUX.length()));
                    s.toggle(person(nick(ref), ref), true);
                } else s.toggle(person(key, null), true);
            });
        }
        for (String key : KEYS) o.remove(key);
        o.remove("counts");
        StrikeStore.generationJson(s).entrySet().forEach(e -> o.add(e.getKey(), e.getValue()));
        report.count("0.9.x 编制");
    }

    private static void step(Report report, String path, Runnable step) {
        try {
            step.run();
        } catch (IllegalArgumentException invalid) {
            report.unresolved(path, String.valueOf(invalid.getMessage()));
        }
    }

    private static Position person(String key, String ref) {
        for (String faction : ContentRegistry.get().factionIds())
            for (var person : FactionDefs.persons(faction))
                if (person.id().equals(key) || person.name().equalsIgnoreCase(key))
                    return Position.bot(ref == null ? person.bot() : ref, 1).rename(person.id());
        if (ref == null) throw new IllegalArgumentException("unknown person: " + key);
        return Position.bot(ref, 1).rename(Legacy.AUX + ref);
    }

    /** 旧版按 kit 记的外援 → 唯一领这套 kit 的预设 Bot（没写 kit 的行领同名 kit，ontology §2.1）；不认识或不唯一时抛 IllegalArgumentException */
    private static String bot(String kit) {
        String key = Legacy.kitId(kit);
        String match = null;
        for (var entry : PresetDefs.definitions().getAsJsonObject("bots").entrySet()) {
            var value = entry.getValue().getAsJsonObject().get("kit");
            if (value == null ? !entry.getKey().equals(key)
                    : PresetDefs.candidates("kit", value).stream().noneMatch(c -> c.weight() > 0 && c.key().id().equals(KitIds.PRESET + key))) continue;
            if (match != null) throw new IllegalArgumentException("ambiguous kit: " + kit);
            match = KitIds.PRESET + entry.getKey();
        }
        if (match == null) throw new IllegalArgumentException("unknown kit: " + kit);
        return match;
    }

    /** 预设 Bot 的固定昵称（没写起名规则时缺省为 XXX，ontology §2.1）；起名规则的 Bot 为 null */
    private static String nick(String ref) {
        String id = Legacy.ref(KitIds.Type.BOT, ref).substring(KitIds.PRESET.length());
        var row = PresetDefs.definitions().getAsJsonObject("bots").getAsJsonObject(id);
        if (row.has("nick")) return row.get("nick").getAsString();
        if (row.has("naming")) return null;
        String family = KitIds.family(id);
        return family.substring(family.indexOf(':') + 1);
    }
}
