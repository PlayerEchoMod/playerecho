package io.github.noncontextual.playerecho.ui;

import io.github.noncontextual.playerecho.army.EntryStore;
import io.github.noncontextual.playerecho.army.PresetCatalog;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;

/**
 * pecho_ui_1214 §1.1 打法、熟练度这类目录：预设加本人自建（PresetCatalog.catalog，已按分组、XXX、名称、ref 排好）。
 * 46 筛选按内置键的第二段（ontology §2.1）：person / troop / mctiers / 数据包 / 自建 / 在用中；同一个 XXX 多于一条时折叠成一格。
 * 选择模式用作复制源时只列预设
 */
abstract class PanelCatalog extends PanelList<PresetCatalog.Entry> {
    /** 四个目录页（Kit、Bot、打法、熟练度）共用的筛选：0 全部，1..5 = PresetCatalog.Entry.GROUPS，6 在用中 */
    static final List<String> FILTER_KEYS = List.of("all", "person", "troop", "mctiers", "pack", "custom", "used");
    static final int USED = FILTER_KEYS.size() - 1;

    protected final EntryStore.Table<?> table;

    PanelCatalog(int id, Inventory inv, ServerPlayer viewer, State state, PanelPick pick, Runnable back, EntryStore.Table<?> table) {
        super(id, inv, viewer, state, pick, back);
        this.table = table;
    }

    @Override
    protected List<PresetCatalog.Entry> rows() {
        return rows(viewer, table, state.filter(), pick != null && pick.presetsOnly());
    }

    static List<PresetCatalog.Entry> rows(ServerPlayer viewer, EntryStore.Table<?> table, int filter, boolean presetsOnly) {
        return rows(viewer.getUUID(), table, filter, presetsOnly);
    }

    static List<PresetCatalog.Entry> rows(java.util.UUID owner, EntryStore.Table<?> table, int filter, boolean presetsOnly) {
        return PresetCatalog.catalog(owner, table).stream()
                .filter(e -> !(presetsOnly && e.custom()) && keeps(owner, table, e, filter)).toList();
    }

    /** 「在用中」只看自建条目的位置与配置引用 */
    static boolean keeps(java.util.UUID owner, EntryStore.Table<?> table, PresetCatalog.Entry e, int filter) {
        if (filter == USED) return owner != null && e.custom() && EntryStore.usage(owner, table, PresetCatalog.customNo(e.key().id())).placed();
        return e.matches(filter <= 0 || filter > PresetCatalog.Entry.GROUPS.size() ? null : PresetCatalog.Entry.GROUPS.get(filter - 1));
    }

    /** 复制源（只列预设）不给自建与在用中两档 */
    static List<Component> filterNames(boolean presetsOnly) {
        List<Component> out = new ArrayList<>();
        for (String key : presetsOnly ? FILTER_KEYS.subList(0, FILTER_KEYS.indexOf("custom")) : FILTER_KEYS) out.add(PanelLore.tr("filter." + key));
        return out;
    }

    @Override
    protected String ref(PresetCatalog.Entry e) {
        return e.key().id();
    }

    @Override
    protected List<Component> filters() {
        return filterNames(pick != null && pick.presetsOnly());
    }

    /** 行内 icon（物品注册 id）认得出就用，否则 fallback */
    static Item icon(String id, Item fallback) {
        Identifier key = id == null ? null : Identifier.tryParse(id);
        return key != null && BuiltInRegistries.ITEM.containsKey(key) ? BuiltInRegistries.ITEM.getValue(key) : fallback;
    }

    @Override
    protected Component manageLeft(PresetCatalog.Entry e) {
        return PanelLore.tr("hint.view", noun());
    }

    @Override
    protected Component manageRight(PresetCatalog.Entry e) {
        return e.custom() ? PanelLore.tr("hint.edit", noun()) : PanelLore.tr("nav.copy");
    }

    @Override
    protected PanelCell own(int slot) {
        return slot == CREATE ? createCell().about(PanelLore.tr("nav.copy")) : null;
    }

    /** 选一条预设当复制源：回传引用与名称 */
    final PanelPick copySource(java.util.function.BiConsumer<String, String> chosen) {
        return PanelPick.copySource(ref -> chosen.accept(ref, PresetCatalog.presets(table).stream()
                .filter(e -> e.key().id().equals(ref)).map(PresetCatalog.Entry::name).findFirst().orElse(ref)));
    }
}
