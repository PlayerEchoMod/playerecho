package io.github.noncontextual.playerecho.ui;

import io.github.noncontextual.playerecho.kits.KitFamilies;
import io.github.noncontextual.playerecho.kits.Kits;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.minecraft.server.MinecraftServer;

/** Kit 目录的条目（pecho_ui_1214 §4.1）：管理模式按家族折叠，选择模式按具体套装列出。 */
final class KitPanelCatalog {
    record Entry(Kits.Kit card, String family, List<String> eras, Kits.Category category) {
        String name() {
            return category == Kits.Category.LEADER ? card.name() + " · 首领" : card.name();
        }
    }
    record Listing(List<Entry> entries, List<Kits.CorruptCustom> corrupt) {}

    private static final Comparator<Entry> ORDER = Comparator.comparing(Entry::category)
            .thenComparing(e -> Kits.label(e.card()).faction(), String.CASE_INSENSITIVE_ORDER)
            .thenComparing(e -> e.card().name(), String.CASE_INSENSITIVE_ORDER);

    private KitPanelCatalog() {}

    static Listing list(MinecraftServer server, java.util.UUID owner) {
        var custom = Kits.listing(server, owner, id -> false);
        return new Listing(ordered(custom.kits()), custom.corrupt());
    }

    static List<Entry> ordered(List<Kits.Kit> custom) {
        var families = KitFamilies.catalog();
        for (String id : Kits.packIds()) families.put(id, List.of(id));
        var cards = new ArrayList<>(custom);
        for (String family : families.keySet()) {
            String id = KitFamilies.defaultKit(family);
            cards.add(new Kits.Kit(Kits.builtinName(id), List.of(), null, id, null, false));
        }
        var leaderNames = new java.util.TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        for (var card : cards) {
            if (Kits.label(card).category() != Kits.Category.LEADER) continue;
            String person = Kits.person(card.builtin());
            if (person != null) leaderNames.add(person);
        }
        var result = new ArrayList<Entry>();
        for (int index : Kits.order(cards, null)) {
            var card = cards.get(index);
            String family = card.isBuiltin() ? KitFamilies.family(card.builtin()) : null;
            List<String> eras = family == null ? List.of() : families.get(family);
            var category = Kits.label(card).category();
            String person = KitFamilies.personFamily(family) ? Kits.person(card.builtin()) : null;
            if (person != null && leaderNames.contains(person)) category = Kits.Category.PERSON;
            result.add(new Entry(card, family, eras, category));
        }
        result.sort(ORDER);
        return List.copyOf(result);
    }

    /** 选择器：每个时期一行，排除 Dev（不在内置表里）、仅发信物与导入解析失败的；presetsOnly 只列内置 */
    static List<Entry> concrete(MinecraftServer server, java.util.UUID owner, boolean presetsOnly) {
        var result = new ArrayList<Entry>();
        for (var kit : Kits.listing(server, owner, id -> !Kits.isTokenOnlyKit(id) && Kits.eraProblem(server, id) == null).kits())
            if (!presetsOnly || kit.isBuiltin()) result.add(new Entry(kit, null, List.of(), Kits.label(kit).category()));
        result.sort(ORDER);
        return List.copyOf(result);
    }
}
