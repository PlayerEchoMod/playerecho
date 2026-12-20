package io.github.noncontextual.playerecho.army;

import io.github.noncontextual.playerecho.kits.FactionDefs;
import io.github.noncontextual.playerecho.kits.KitIds;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.unit.Placement;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 测试用的兵种句柄：一支军队池表里的一个兵种家族，bot = 第一位领袖编制里那位（rc.4 的第一个时期）。
 * 兵种表已删（ontology §1.3），测试按家族比较；同一家族只有一个实例，可用 ==
 */
public final class TroopFixture {
    private static final Map<String, TroopFixture> CACHE = new ConcurrentHashMap<>();

    public final String faction, key, family, bot, label;
    /** Bot 的起名方式与打法的搭路方块（rc.4 兵种表的 naming / pathBlock，ontology §1.3 移到 Bot 与打法） */
    public final String naming, pathBlock;
    private final int index;

    public static final TroopFixture SOLDIER = of("null", "soldier"), GENERAL = of("null", "general"),
            COMMANDER = of("null", "commander"), WRAITH = of("null", "wraith");

    private TroopFixture(String faction, String key, String family, String bot, int index) {
        this.faction = faction;
        this.key = key;
        this.family = family;
        this.bot = bot;
        this.index = index;
        this.label = Squad.familyLabel(family);
        var def = PresetCatalog.bots().get(bot);
        this.naming = def == null || def.namingRef() == null ? null : def.namingRef().id().replace(KitIds.PRESET, "");
        this.pathBlock = def == null ? null : PresetCatalog.pathBlock(def.styleRef().id());
    }

    public int ordinal() { return index; }

    public boolean wraith() { return Squad.wraithPool(faction, Squad.POOL_BASE + index); }

    @Override public String toString() { return key; }

    /** 军队 faction 池表里键为 key（家族去掉 troop:&lt;军队&gt;_）的兵种；没有为 null */
    public static TroopFixture of(String faction, String key) {
        String f = io.github.noncontextual.playerecho.brain.data.ContentRegistry.configurationKey(faction == null ? "null" : faction);
        for (String family : Squad.families(f)) {
            if (!family.substring(family.indexOf('_') + 1).equals(key)) continue;
            // 同一家族同一实例：没有阵营文件的军队与 NULL 共用（RankRosterTest、PlayerWireTest 按实例比）
            return CACHE.computeIfAbsent(family, k -> {
                String owner = family.substring(family.indexOf(':') + 1, family.indexOf('_'));
                String bot = io.github.noncontextual.playerecho.migrate.Legacy.troop(owner, null, key);
                return new TroopFixture(owner, key, family, bot != null ? bot : Squad.familyBot(family), Squad.families(owner).indexOf(family));
            });
        }
        return null;
    }

    public static TroopFixture byKey(String faction, String key) { return of(faction, key); }

    public static TroopFixture[] roster(String faction) {
        var families = Squad.families(faction);
        return ROSTERS.computeIfAbsent(families, k -> families.stream().map(f -> of(faction, f.substring(f.indexOf('_') + 1))).toArray(TroopFixture[]::new));
    }

    private static final java.util.Map<List<String>, TroopFixture[]> ROSTERS = new java.util.concurrent.ConcurrentHashMap<>();

    public static TroopFixture[] values() { return roster("null"); }

    /** 兵的兵种（按 Bot 家族）；不是兵种 Bot 为 null */
    public static TroopFixture of(BotUnit u) {
        if (u == null || u.spec.bot() == null) return null;
        String family = Squad.family(u.spec.bot());
        return ofFamily(family);
    }

    /** 兵种属于 Bot 家族（troop:<阵营>_<兵种>），不随所在军队变：Dev 召来的兵在持有人的个人军队里 */
    private static TroopFixture ofFamily(String family) {
        if (family == null || !family.startsWith(KitIds.TROOP)) return null;
        int cut = family.indexOf('_');
        return of(family.substring(KitIds.TROOP.length(), cut), family.substring(cut + 1));
    }

    /** 这一位所在的兵种（只看 Bot 家族；人物、外援为 null） */
    public static TroopFixture execution(String faction, Placement seat) {
        if (seat == null || !seat.troop()) return null;
        return ofFamily(Squad.family(seat.bot()));
    }

    /** 这位领袖的编制里有没有这个兵种 */
    public static boolean inEra(TroopFixture t, FactionDefs.Leader preset) {
        return preset.troops().stream().anyMatch(bot -> t.family.equals(Squad.family(bot)));
    }

    public static int pool(TroopFixture t) { return Squad.troopPool(t.faction, t.bot); }

    public static List<TroopFixture> all(String faction) { return List.of(roster(faction)); }

    /** rc.4 枚举名（SOLDIER） */
    public String name() { return key.toUpperCase(java.util.Locale.ROOT); }

    /** 这位领袖编制里这个兵种的 Bot；编制里没有为 null（rc.4 的 era.defaultBot） */
    public static String bot(FactionDefs.Leader preset, String key) {
        var t = of(preset.faction(), key);
        if (t == null) return null;
        for (String bot : preset.troops()) if (t.family.equals(Squad.family(bot))) return bot;
        return null;
    }

    /** 同 bot(preset, key)，不带 preset:（rc.4 的 era.roster().get(key) = kit 键） */
    public static String kit(FactionDefs.Leader preset, String key) {
        String bot = bot(preset, key);
        return bot == null ? null : bot.substring(KitIds.PRESET.length());
    }

    /** rc.4 的 era.roster()：这位领袖编制里的兵种键 → kit 键，按编制顺序 */
    public static Map<String, String> rosterOf(FactionDefs.Leader preset) {
        var out = new java.util.LinkedHashMap<String, String>();
        for (String bot : preset.troops()) {
            String family = Squad.family(bot);
            out.put(family.substring(family.indexOf('_') + 1), bot.substring(KitIds.PRESET.length()));
        }
        return out;
    }

    /** rc.4 的 era.personKits()：这位领袖编制里人物的 kit 键 */
    public static List<String> personKits(FactionDefs.Leader preset) {
        return FactionDefs.persons(preset.faction()).stream().filter(d -> preset.hasPerson(d.id()))
                .map(d -> d.bot().substring(KitIds.PRESET.length())).toList();
    }

    /** rc.4 的时期 id（spoke / jamato……）或领袖 id → 那位领袖 */
    public static FactionDefs.Leader era(String faction, String era) {
        String id = era == null ? null : io.github.noncontextual.playerecho.migrate.Legacy.era(faction, era);
        return FactionDefs.leader(faction, id != null ? id : era);
    }

    /** 领袖 → rc.4 的时期 id（ContentRegistry 行为参数层 eras 仍按它分节，B 部分迁移）；没有为 null */
    public static String eraId(FactionDefs.Leader preset) {
        var layer = io.github.noncontextual.playerecho.brain.data.ContentRegistry.get().layerFile(preset.faction());
        if (layer != null && layer.get("eras") instanceof com.google.gson.JsonObject eras)
            for (String e : eras.keySet()) if (preset.id().equals(io.github.noncontextual.playerecho.migrate.Legacy.era(preset.faction(), e))) return e;
        return null;
    }

    /** rc.4 的 army.setEra(era)：换成那个时期对应的领袖（已经是领袖 id 的原样用）；本来就是返回 false */
    public static boolean setEra(LeaderArmy army, String era) {
        String leader = io.github.noncontextual.playerecho.migrate.Legacy.era(army.faction, era);
        return army.setPreset(leader != null ? leader : era);
    }

    /** 兵种行的兵种键（rc.4 的 row.troop()）；不是兵种 Bot 为 null */
    public static String key(io.github.noncontextual.playerecho.unit.Position row) {
        String family = row == null ? null : Squad.family(row.bot());
        return family == null || !family.startsWith(KitIds.TROOP) ? null : family.substring(family.indexOf('_') + 1);
    }
}
