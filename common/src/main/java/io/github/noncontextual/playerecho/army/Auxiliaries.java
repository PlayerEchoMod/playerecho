package io.github.noncontextual.playerecho.army;

import io.github.noncontextual.playerecho.deploy.StrikeSettings;
import io.github.noncontextual.playerecho.unit.UnitSpec;
import io.github.noncontextual.playerecho.kits.FactionDefs;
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
        static final Set<String> NAMES = PresetCatalog.bots().values().stream().map(BotEntries.Bot::nick)
                .filter(name -> name != null && SquadPersons.byName(name) == null)
                .map(name -> name.toLowerCase(Locale.ROOT))
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
    }

    private static Map<String, UnitSpec> build() {
        var choices = new LinkedHashMap<String, UnitSpec>();
        PresetCatalog.bots().forEach((ref, bot) -> {
            if (bot.nick() == null || retired(bot.nick()) || Squad.accountSlot(bot.nick()) < 0) return;
            var spec = Players.preview(ref)
                    .at(new io.github.noncontextual.playerecho.unit.Placement(null, false, ref, null,
                            io.github.noncontextual.playerecho.unit.Position.Treatment.aux(UnitSpec.AUXILIARY_PREFIX + ref), false));
            choices.put(ref, spec);
        });
        return java.util.Collections.unmodifiableMap(choices);
    }

    static boolean retired(String account) {
        return !Candidates.NAMES.contains(account.toLowerCase(Locale.ROOT));
    }

    public static boolean visible(UnitSpec spec, FactionDefs.Era era) {
        var person = SquadPersons.byName(spec.name());
        return person == null || !era.hasPerson(person.id());
    }

    public static List<UnitSpec> choices() { return Catalog.CHOICES; }

    public static UnitSpec byBot(String ref) { return Catalog.BOTS.get(ref); }

    public static List<UnitSpec> selected(StrikeSettings settings) {
        return settings.positions.stream().filter(p -> p.count() > 0 && p.aux() != null && p.aux().startsWith(UnitSpec.AUXILIARY_PREFIX) && !p.value().reserve())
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
