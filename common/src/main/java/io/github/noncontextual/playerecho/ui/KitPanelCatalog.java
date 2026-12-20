package io.github.noncontextual.playerecho.ui;

import io.github.noncontextual.playerecho.army.PresetCatalog;
import io.github.noncontextual.playerecho.kits.KitFamilies;
import io.github.noncontextual.playerecho.kits.KitIds;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.kits.KitIssue;
import io.github.noncontextual.playerecho.kits.KitPacks;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.minecraft.server.MinecraftServer;

/**
 * Kit 目录的条目（pecho_ui_1214 §4.1）：管理模式按家族（内置键的 XXX，ontology §2.1）折叠，选择模式列具体套装、同家族的折成一格。
 * group 同 PresetCatalog.Entry：内置键第二段 person / troop / mctiers，数据包 pack，自建 custom，Dev 为 null
 */
final class KitPanelCatalog {
    record Entry(Kits.Kit card, String family, List<String> eras, String group) {
        String name() {
            return card.name();
        }

        /** 归成一格的键；自建不归 */
        String fold() {
            return card.builtin() == null ? null : KitPacks.foldKey(card.builtin());
        }
    }
    record Listing(List<Entry> entries, List<Kits.CorruptCustom> corrupt) {}

    private static final Comparator<Entry> ORDER = Comparator.<Entry>comparingInt(e -> rank(e.group()))
            .thenComparing(e -> e.fold() == null ? "" : e.fold(), String.CASE_INSENSITIVE_ORDER)
            .thenComparing(e -> e.card().name(), String.CASE_INSENSITIVE_ORDER);

    private static int rank(String group) {
        int i = PresetCatalog.Entry.GROUPS.indexOf(group);
        return i < 0 ? -1 : i;
    }

    static String group(Kits.Kit card) {
        if (card.isPack()) return PresetCatalog.Entry.PACK;
        if (!card.isBuiltin()) return PresetCatalog.Entry.CUSTOM_GROUP;
        return KitIds.group(card.builtin());
    }

    private KitPanelCatalog() {}

    static Listing list(MinecraftServer server, java.util.UUID owner) {
        var custom = Kits.listing(server, owner, id -> false);
        return new Listing(ordered(custom.kits(), io.github.noncontextual.playerecho.kits.Header.language(owner)), custom.corrupt());
    }

    static List<Entry> ordered(List<Kits.Kit> custom) {
        return ordered(custom, null);
    }

    private static List<Entry> ordered(List<Kits.Kit> custom, String language) {
        var families = KitFamilies.catalog();
        for (String id : KitPacks.packIds()) families.put(id, List.of(id));
        var cards = new ArrayList<>(custom);
        for (String family : families.keySet()) {
            String id = KitFamilies.defaultKit(family);
            cards.add(new Kits.Kit(Kits.builtinName(id, language), List.of(), null, id, null, false));
        }
        var result = new ArrayList<Entry>();
        for (int index : Kits.order(cards, null)) {
            var card = cards.get(index);
            String family = card.isBuiltin() ? KitFamilies.family(card.builtin()) : null;
            result.add(new Entry(card, family, family == null ? List.of() : families.get(family), group(card)));
        }
        result.sort(ORDER);
        return List.copyOf(result);
    }

    /** 选择器：每个时期一行，排除 Dev（不在内置表里）、仅发信物与导入解析失败的；presetsOnly 只列内置 */
    static List<Entry> concrete(MinecraftServer server, java.util.UUID owner, boolean presetsOnly) {
        var result = new ArrayList<Entry>();
        for (var kit : Kits.listing(server, owner, id -> !KitIssue.isTokenOnlyKit(id) && Kits.eraProblem(server, id) == null).kits())
            if (!presetsOnly || kit.isBuiltin()) result.add(new Entry(kit, null, List.of(), group(kit)));
        result.sort(ORDER);
        return List.copyOf(result);
    }
}
