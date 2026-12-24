package io.github.noncontextual.playerecho.army;

import io.github.noncontextual.playerecho.deploy.StrikeSettings;
import io.github.noncontextual.playerecho.unit.UnitSpec;
import io.github.noncontextual.playerecho.kits.FactionDefs;
import io.github.noncontextual.playerecho.kits.KitPacks;
import io.github.noncontextual.playerecho.kits.Kits;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public final class Auxiliaries {
    private static final class Catalog {
        static final Map<String, UnitSpec> BOTS = build();
        static final List<UnitSpec> CHOICES = List.copyOf(BOTS.values());
    }

    // Squad 初始化池表时要查退役账号，候选名不能依赖需要查队号的 Catalog。
    private static final class Candidates {
        static final Set<String> NAMES = PresetCatalog.bots().values().stream()
                .filter(bot -> bot.nick() != null && (SquadPersons.byName(bot.nick()) == null
                        || "无".equals(Kits.builtinLabel(KitPacks.kitId(bot.previewKit())).faction())))
                .map(BotEntries.Bot::nick)
                .map(name -> name.toLowerCase(Locale.ROOT))
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
    }

    private static Map<String, UnitSpec> build() {
        var choices = new LinkedHashMap<String, UnitSpec>();
        PresetCatalog.bots().forEach((ref, bot) -> {
            if (bot.nick() == null || retired(bot.nick()) || Squad.accountSlot(bot.nick()) < 0) return;
            var spec = Players.preview(ref).at(io.github.noncontextual.playerecho.unit.Placement.of(ref, null, null, false, false,
                    new io.github.noncontextual.playerecho.unit.Placement.Seat(false, false, UnitSpec.AUXILIARY_PREFIX + ref, null), false));
            // 同一人的另一套属于某个阵营（洞穴王国的 Wemmbu）时不再列：他走那个阵营的人物位
            if (!"无".equals(Kits.builtinLabel(spec.kit()).faction())
                    && choices.values().stream().anyMatch(s -> s.name().equalsIgnoreCase(bot.nick()))) return;
            choices.put(ref, spec);
        });
        return java.util.Collections.unmodifiableMap(choices);
    }

    static boolean retired(String account) {
        return !Candidates.NAMES.contains(account.toLowerCase(Locale.ROOT));
    }

    /** 外援里不出现这位领袖编制里已有的人物（他们走人物位） */
    public static boolean visible(UnitSpec spec, FactionDefs.Leader preset) {
        var person = SquadPersons.byName(spec.name());
        return person == null || !preset.hasPerson(person.id());
    }

    public static List<UnitSpec> choices() { return Catalog.CHOICES; }

    public static UnitSpec byBot(String ref) { return Catalog.BOTS.get(ref); }

    public static List<UnitSpec> selected(StrikeSettings settings) {
        return settings.positions.stream().filter(p -> p.count() > 0 && p.aux() != null && p.aux().startsWith(UnitSpec.AUXILIARY_PREFIX) && p.field() > 0)
                .map(p -> byBot(p.aux().substring(UnitSpec.AUXILIARY_PREFIX.length()))).filter(java.util.Objects::nonNull).toList();
    }

    public static void toggle(Set<String> selected, UnitSpec spec) {
        boolean enable = !selected.contains(spec.placement().account());
        set(selected, spec, enable);
    }

    public static void set(Set<String> selected, UnitSpec spec, boolean enable) {
        for (UnitSpec other : choices()) if (other.name().equalsIgnoreCase(spec.name())) selected.remove(other.placement().account());
        if (enable) selected.add(spec.placement().account());
    }

    private Auxiliaries() {}
}
