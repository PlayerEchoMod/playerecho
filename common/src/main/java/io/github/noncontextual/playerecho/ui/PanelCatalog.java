package io.github.noncontextual.playerecho.ui;

import io.github.noncontextual.playerecho.army.EntryStore;
import io.github.noncontextual.playerecho.army.PresetCatalog;
import io.github.noncontextual.playerecho.kits.FactionDefs;
import io.github.noncontextual.playerecho.kits.Kits;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;

/**
 * pecho_ui_1214 §1.1 打法、熟练度这类目录：预设加本人自建（PresetCatalog.catalog，已按类别、阵营、名称、ref 排好），
 * 46 类别、45 阵营两个筛选取交集；选择模式用作复制源时只列预设
 */
abstract class PanelCatalog extends PanelList<PresetCatalog.Entry> {
    private static final Kits.Category[] FILTERS = {null, Kits.Category.LEADER, Kits.Category.TROOP, Kits.Category.FREAK, Kits.Category.PERSON,
            Kits.Category.TIER, Kits.Category.CUSTOM};
    private static final String[] FILTER_KEYS = {"all", "leader", "troop", "freak", "person", "tier", "custom"};

    protected final EntryStore.Table<?> table;

    PanelCatalog(int id, Inventory inv, ServerPlayer viewer, State state, PanelPick pick, Runnable back, EntryStore.Table<?> table) {
        super(id, inv, viewer, state, pick, back);
        this.table = table;
    }

    private List<String> factionIds() {
        TreeSet<String> ids = new TreeSet<>();
        for (PresetCatalog.Entry e : PresetCatalog.presets(table)) ids.addAll(e.factions());
        return List.copyOf(ids);
    }

    @Override
    protected List<PresetCatalog.Entry> rows() {
        List<String> ids = factionIds();
        String faction = state.faction() > 0 && state.faction() <= ids.size() ? ids.get(state.faction() - 1) : null;
        Kits.Category kind = FILTERS[Math.clamp(state.filter(), 0, FILTERS.length - 1)];
        boolean presetsOnly = pick != null && pick.presetsOnly();
        return PresetCatalog.catalog(viewer.getUUID(), table).stream()
                .filter(e -> e.matches(kind, faction) && !(presetsOnly && e.custom())).toList();
    }

    @Override
    protected String ref(PresetCatalog.Entry e) {
        return e.ref();
    }

    @Override
    protected List<Component> filters() {
        List<Component> out = new ArrayList<>();
        for (String key : FILTER_KEYS) out.add(PanelLore.tr("filter." + key));
        return out;
    }

    @Override
    protected Corner corner() {
        return Corner.FACTION;
    }

    @Override
    protected List<Component> factions() {
        List<Component> out = new ArrayList<>(List.of(PanelLore.tr("filter.all")));
        for (String id : factionIds()) out.add(Component.literal(FactionDefs.name(id)));
        return out;
    }

    /** 行内 icon（物品注册 id）认得出就用，否则 fallback */
    static Item icon(String id, Item fallback) {
        Identifier key = id == null ? null : Identifier.tryParse(id);
        return key != null && BuiltInRegistries.ITEM.containsKey(key) ? BuiltInRegistries.ITEM.getValue(key) : fallback;
    }
}
