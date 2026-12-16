package io.github.noncontextual.playerecho.ui;

import io.github.noncontextual.playerecho.access.Perm;
import io.github.noncontextual.playerecho.army.BotEntries;
import io.github.noncontextual.playerecho.army.EntryStore;
import io.github.noncontextual.playerecho.army.Players;
import io.github.noncontextual.playerecho.army.PresetCatalog;
import io.github.noncontextual.playerecho.kits.FactionDefs;
import io.github.noncontextual.playerecho.kits.Kits;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;

/**
 * pecho_ui_1214 §7 唯一的 Bot 目录：管理模式（主面板 29）L 只读详情、R 预设复制 / 自建编辑、47 先选预设再命名；
 * 选择模式（阵营、信物面板）L 回传完整引用、R 只读详情，可带一个 47 附加格（恢复默认人选、切到阵营预设）。
 * 筛选：全部、六类、「在用中」（只看自建 Bot 的位置与配置引用）；45 按阵营筛。
 */
public final class BotPanel extends PanelList<PresetCatalog.Entry> {
    private static final int USED = Kits.Category.values().length + 1;

    /** 选择模式的 47：书「阵营预设」「恢复默认人选」一类的附加动作；about 可为 null */
    public record Extra(Item icon, Component name, Component about, Runnable run) {}

    private final Component title;
    private final Extra extra;
    private Players.Entries entries = Players.Entries.NONE;

    private BotPanel(int id, Inventory inv, ServerPlayer viewer, State state, PanelPick pick, Runnable back, Component title, Extra extra) {
        super(id, inv, viewer, state, pick, back);
        this.title = title;
        this.extra = extra;
    }

    /** 主面板 29 */
    public static void open(ServerPlayer p) {
        open(p, State.FIRST, null, () -> EntryPanel.open(p), PanelTitle.page("home.bot.name"), null);
    }

    /** 选择一名 Bot（阵营位置、生成格）；pick.chosen 自己回发起格 */
    public static void pick(ServerPlayer p, PanelPick pick, Runnable back) {
        pick(p, pick, back, null);
    }

    public static void pick(ServerPlayer p, PanelPick pick, Runnable back, Extra extra) {
        open(p, State.FIRST, pick, back, PanelTitle.page("hint.select", PanelLore.tr("home.bot.name")), extra);
    }

    /** 新建或保存后回到含 ref 那一条的页（全部、全阵营） */
    static void openAt(ServerPlayer p, String ref) {
        var all = PresetCatalog.catalog(p.getUUID(), EntryStore.BOTS);
        int at = 0;
        for (int i = 0; i < all.size(); i++) if (all.get(i).ref().equals(ref)) at = i;
        open(p, new State(0, 0, at / PER_PAGE), null, () -> EntryPanel.open(p), PanelTitle.page("home.bot.name"), null);
    }

    private static void open(ServerPlayer p, State state, PanelPick pick, Runnable back, Component title, Extra extra) {
        show(p, title, (id, inv) -> new BotPanel(id, inv, p, state, pick, back, title, extra));
    }

    /** 47 的选底页：只列预设，L 铁砧输入目录名 → 六字段草稿（取消回本页），51 回 Bot 列表 */
    private void chooseBase(Runnable list) {
        open(viewer, State.FIRST, PanelPick.copySource(ref -> named(viewer, ref, list, () -> chooseBase(list))), list, PanelTitle.page("bot.from"), null);
    }

    /** 以 ref 为底，铁砧输入目录名后开新建草稿；取消回 cancel，草稿 45 回 list */
    static void named(ServerPlayer p, String ref, Runnable list, Runnable cancel) {
        BotEntries.Bot base = Players.entries(p.getUUID()).bot(ref);
        if (base == null) {
            cancel.run();
            return;
        }
        NameInputPanel.open(p, PanelLore.tr("bot.new"), "", NameInputPanel.CATALOG_NAME, q -> q == p && Perm.op(p),
                name -> BotEditor.create(p, BotEditor.named(base, name), list), cancel);
    }

    // ---------------- 目录 ----------------

    @Override protected List<PresetCatalog.Entry> rows() {
        entries = Players.entries(viewer.getUUID());
        String faction = state.faction() == 0 ? null : factionIds().get(state.faction() - 1);
        int f = state.filter();
        List<PresetCatalog.Entry> out = new ArrayList<>();
        for (var e : PresetCatalog.catalog(viewer.getUUID(), EntryStore.BOTS)) {
            if (pick != null && pick.presetsOnly() && e.custom()) continue;
            if (f == USED ? !e.custom() || !EntryStore.usage(viewer.getUUID(), EntryStore.BOTS, PresetCatalog.customNo(e.ref())).placed()
                    : !e.matches(f == 0 ? null : Kits.Category.values()[f - 1], faction)) continue;
            if (f == USED && faction != null && !e.factions().contains(faction)) continue;
            out.add(e);
        }
        return out;
    }

    @Override protected boolean same(PresetCatalog.Entry shown, PresetCatalog.Entry now) {
        return shown.equals(now) && entries.bot(now.ref()) != null;
    }

    @Override protected String ref(PresetCatalog.Entry e) { return e.ref(); }

    @Override protected PanelCell card(PresetCatalog.Entry e) {
        BotEntries.Bot b = entries.bot(e.ref());
        if (b == null) return PanelCell.of(Items.BARRIER).name(e.name(), ChatFormatting.GRAY).unavailable(PanelLore.tr("edit.missing", e.name(), e.ref()));
        var cell = PanelCell.of(PanelHeads.bot(viewer, b)).display().hideTooltipParts().name(e.name(), ChatFormatting.AQUA);
        BotFields.summary(viewer, entries, cell, e.ref(), b);
        if (pick != null && pick.presetsOnly()) cell.about(PanelLore.tr("bot.copy"));
        if (e.custom()) {
            int rows = EntryStore.usage(viewer.getUUID(), EntryStore.BOTS, PresetCatalog.customNo(e.ref())).positions();
            if (rows > 0) cell.about(PanelLore.tr("used.row", rows));
        }
        return cell;
    }

    @Override protected Component noun() { return PanelLore.tr("home.bot.name"); }

    @Override protected void reopen(State state) { open(viewer, state, pick, back, title, extra); }

    @Override protected Component manageLeft(PresetCatalog.Entry e) { return PanelLore.tr("hint.view", noun()); }

    @Override protected Component manageRight(PresetCatalog.Entry e) {
        return e.custom() ? PanelLore.tr("hint.edit", noun()) : PanelLore.tr("nav.copy");
    }

    @Override protected boolean manage(PresetCatalog.Entry e, PanelClick.Click c) {
        Runnable at = here();
        if (!c.right()) BotEditor.view(viewer, e.ref(), true, false, at);
        else if (e.custom()) BotEditor.edit(viewer, PresetCatalog.customNo(e.ref()), at);
        else named(viewer, e.ref(), at, at);
        return true;
    }

    @Override protected void view(PresetCatalog.Entry e, Runnable back) {
        BotEditor.view(viewer, e.ref(), false, pick.army(), back);
    }

    @Override protected List<Component> filters() {
        List<Component> out = new ArrayList<>(List.of(PanelLore.tr("filter.all"), PanelLore.tr("filter.leader"), PanelLore.tr("filter.troop"),
                PanelLore.tr("filter.freak"), PanelLore.tr("filter.person"), PanelLore.tr("filter.tier"), PanelLore.tr("filter.custom")));
        if (pick != null && pick.presetsOnly()) return out.subList(0, out.size() - 1);
        out.add(PanelLore.tr("filter.used"));
        return out;
    }

    @Override protected Corner corner() { return Corner.FACTION; }

    @Override protected List<Component> factions() {
        List<Component> out = new ArrayList<>(List.of(PanelLore.tr("filter.all")));
        for (String id : factionIds()) out.add(Component.literal(FactionDefs.name(id)));
        return out;
    }

    private static List<String> factionIds() {
        return PresetCatalog.presets(EntryStore.BOTS).stream().flatMap(e -> e.factions().stream()).distinct().sorted().toList();
    }

    @Override protected Component backTo() {
        return PanelLore.tr(pick == null ? "home.bot.name" : "nav.back");
    }

    @Override protected List<Component> help() {
        return List.of(PanelLore.tr(pick != null && pick.presetsOnly() ? "bot.help.from" : "bot.help.list"));
    }

    @Override protected PanelCell own(int slot) {
        if (slot != CREATE) return null;
        return PanelCell.of(Items.ANVIL).name(PanelLore.tr("bot.new"), ChatFormatting.AQUA).about(PanelLore.tr("bot.from")).left(PanelLore.tr("bot.from"));
    }

    @Override protected PanelClick.Kind ownKind(int slot) { return PanelClick.Kind.ENTRY; }

    @Override protected boolean onOwn(int slot, PanelClick.Click c) {
        chooseBase(here());
        return true;
    }

    // ---------------- 选择模式的 47 ----------------

    private boolean extraShown() {
        return pick != null && extra != null;
    }

    @Override protected void draw() {
        super.draw();
        if (!extraShown()) return;
        var cell = PanelCell.of(extra.icon()).name(extra.name(), ChatFormatting.AQUA);
        if (extra.about() != null) cell.about(extra.about());
        inv.setItem(CREATE, cell.left(extra.name()).build());
    }

    @Override protected PanelClick.Kind kindAt(int slot) {
        return slot == CREATE && extraShown() ? PanelClick.Kind.ACTION : super.kindAt(slot);
    }

    @Override protected boolean onClick(int slot, PanelClick.Click c) {
        if (slot != CREATE || !extraShown()) return super.onClick(slot, c);
        extra.run().run();
        return true;
    }
}
