package io.github.noncontextual.playerecho.kits;

import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.world.ManagedProfile;
import com.mojang.authlib.GameProfile;

import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** 家族身份、默认时期与当前时期，供装备列表、时期页和命令共用。 */
public final class KitFamilies {
    private KitFamilies() {}

    private static final class Names {
        static final Set<String> KNOWN = known();
        static final Map<String, String> ALIASES = PlayerNames.aliases(KNOWN);
        static final Set<String> USED_NAMES = usedNames();

        private static Set<String> known() {
            var names = new HashSet<>(KitIds.poolNames());
            for (String kit : Kits.allBuiltinIds()) {
                String name = KitIcons.person(kit);
                if (name != null) names.add(name);
            }
            for (String faction : ContentRegistry.get().factionIds())
                for (var person : FactionDefs.persons(faction)) names.add(person.name());
            return Set.copyOf(names);
        }

        private static Set<String> usedNames() {
            var names = new HashSet<String>();
            KNOWN.stream().filter(PlayerNames::encodable).map(PlayerNames::key).forEach(names::add);
            ALIASES.values().stream().map(PlayerNames::key).forEach(names::add);
            return Set.copyOf(names);
        }
    }

    public static String playerName(String name) {
        if (PlayerNames.encodable(name)) return name;
        String alias = Names.ALIASES.get(PlayerNames.key(name));
        return alias != null ? alias : PlayerNames.available(name, Names.USED_NAMES);
    }

    public static GameProfile playerProfile(GameProfile profile) {
        return ManagedProfile.withPlayerName(profile, playerName(profile.name()));
    }

    public static boolean savedMemberName(String key) {
        return key.equals(PlayerNames.key(key)) && (PlayerNames.encodable(key) || Names.ALIASES.containsKey(key));
    }

    /** 折叠用的 XXX（连同第二段，ontology §2.1）：person:SpokeIsHere.null_leader → person:SpokeIsHere */
    public static String family(String kit) {
        // 数据包路径里的点是 id 的一部分，不是内置时期分隔符。
        if (kit == null || KitPacks.packId(kit) != null) return kit;
        return KitIds.family(kit);
    }

    public static Map<String, List<String>> catalog() {
        Map<String, Set<String>> groups = new LinkedHashMap<>();
        for (String id : Kits.allBuiltinIds())
            groups.computeIfAbsent(family(id), k -> new java.util.LinkedHashSet<>()).add(id);
        Map<String, List<String>> out = new LinkedHashMap<>();
        groups.forEach((key, ids) -> out.put(key, List.copyOf(ids)));
        return out;
    }

    /** 家族的默认套装：导入时期的 base（同一人的默认 kit）；没有导入时期时取第一套不是首领 kit 的，都是首领 kit 取第一套 */
    public static String defaultKit(String family) {
        List<String> ids = catalog().get(family);
        if (ids == null || ids.isEmpty()) return family;
        for (String id : ids) {
            var row = BuiltinKits.row(id);
            if (row != null && row.base() != null) return row.base();
        }
        return ids.stream().filter(id -> FactionDefs.leaderKitOwner(id) == null).findFirst().orElse(ids.getFirst());
    }

    public static String find(Map<String, List<String>> catalog, String text) {
        String key = family(text.contains(":") ? text : KitIds.PERSON + text);
        for (String id : catalog.keySet()) if (id.equalsIgnoreCase(key)) return id;
        for (String id : catalog.keySet()) if (familyName(id).equalsIgnoreCase(key)) return id;
        return null;
    }

    /** 对外显示账号，查询仍接受原家族键。 */
    private static String familyName(String id) {
        return personFamily(id) ? KitIds.PERSON + PresetDefs.accountName(id.substring(KitIds.PERSON.length())) : id;
    }

    public static List<String> familyNames(Map<String, List<String>> catalog) {
        return catalog.keySet().stream().map(KitFamilies::familyName).toList();
    }

    public static String findEra(String family, List<String> ids, String text) {
        String key = "default".equalsIgnoreCase(text) ? defaultKit(family)
                : text.contains(":") ? text : family + "." + text;
        String display = familyName(family);
        if (key.regionMatches(true, 0, display + ".", 0, display.length() + 1)) key = family + key.substring(display.length());
        for (String id : ids) if (id.equalsIgnoreCase(key)) return id;
        return null;
    }

    public static String current(String family, List<String> ids, FactionDefs.Leader preset) {
        for (String bot : preset.troops()) {
            String kit = bot.substring(KitIds.PRESET.length());
            if (ids.contains(kit) && Kits.troopId(kit)) return kit;
        }
        String fallback = defaultKit(family);
        return ids.contains(fallback) ? fallback : ids.getFirst();
    }

    public static boolean personFamily(String family) {
        return family != null && family.startsWith(KitIds.PERSON);
    }

    public static String claimCurrent(String family, List<String> ids, FactionDefs.Leader era, UUID player) {
        if (personFamily(family)) {
            String preferred = Kits.preferredEra(player, family);
            if (preferred != null && ids.contains(preferred)) return preferred;
        }
        return current(family, ids, era);
    }

    public static List<String> ordered(List<String> ids, String current) {
        return ids.stream().sorted(Comparator.<String, Boolean>comparing(id -> !id.equals(current))
                .thenComparing(KitFamilies::period, String.CASE_INSENSITIVE_ORDER)
                .thenComparing(Comparator.naturalOrder())).toList();
    }

    public static String period(String key) {
        String period = Kits.periodText(key);
        if (period != null) return period;
        return key.equals(defaultKit(family(key))) ? "默认" : key.substring(key.indexOf('.') + 1);
    }

    public static String source(String key) {
        if (KitPacks.packId(key) != null) return KitPacks.packRef(key);
        var row = BuiltinKits.row(key);
        return row == null || row.source() == null ? "内置" : row.source();
    }
}
