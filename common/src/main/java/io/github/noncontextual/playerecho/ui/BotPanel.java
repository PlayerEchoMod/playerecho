package io.github.noncontextual.playerecho.ui;

import io.github.noncontextual.playerecho.access.Perm;
import io.github.noncontextual.playerecho.army.BotEntries;
import io.github.noncontextual.playerecho.army.EntryStore;
import io.github.noncontextual.playerecho.army.Players;
import io.github.noncontextual.playerecho.army.PresetCatalog;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;

/**
 * pecho_ui_1214 §7 唯一的 Bot 目录：管理模式（主面板 31）L 只读详情、R 预设复制 / 自建编辑、Shift + L 生成一名独立 Bot、47 先选预设再命名、
 * 53 按编制生成（§3 第 4 行分层生成，同 /pecho bot）；
 * 选择模式（阵营、信物面板）L 回传完整引用、R 只读详情，可带一个 47 附加格（恢复默认人选、切到阵营预设）。
 * 筛选同打法、熟练度目录（PanelCatalog.FILTER_KEYS）；同一个 XXX 的多套 Bot 折叠成一格。
 */
public final class BotPanel extends PanelList<PresetCatalog.Entry> {
    /** 选择模式的 47：书「阵营预设」「恢复默认人选」一类的附加动作；about 可为 null */
    public record Extra(Item icon, Component name, Component about, Runnable run) {}

    private final Component title;
    private Players.Entries entries = Players.Entries.NONE;

    private BotPanel(int id, Inventory inv, ServerPlayer viewer, State state, PanelPick pick, Runnable back, Component title, Extra extra) {
        super(id, inv, viewer, state, pick, back);
        this.title = title;
        this.extra = extra;
    }

    /** 高级页 Bot 目录 */
    public static void open(ServerPlayer p) {
        open(p, () -> EntryPanel.openAdvanced(p));
    }

    public static void open(ServerPlayer p, Runnable back) {
        open(p, State.FIRST, null, back, PanelTitle.page("home.bot.name"), null);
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
        for (int i = 0; i < all.size(); i++) if (all.get(i).key().id().equals(ref)) at = i;
        open(p, new State(0, at / PER_PAGE, 0), null, () -> EntryPanel.openAdvanced(p), PanelTitle.page("home.bot.name"), null);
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
        return PanelCatalog.rows(viewer, EntryStore.BOTS, state.filter(), pick != null && pick.presetsOnly());
    }

    @Override protected boolean same(PresetCatalog.Entry shown, PresetCatalog.Entry now) {
        return shown.equals(now) && entries.bot(now.key().id()) != null;
    }

    @Override protected String ref(PresetCatalog.Entry e) { return e.key().id(); }

    @Override protected PanelCell card(PresetCatalog.Entry e) {
        BotEntries.Bot b = entries.bot(e.key().id());
        if (b == null) return PanelCell.of(Items.BARRIER).name(e.name(), ChatFormatting.GRAY).unavailable(PanelLore.tr("edit.missing", e.name(), BotFields.plain(e.key().id())));
        var cell = PanelCell.of(PanelHeads.bot(viewer, b)).display().hideTooltipParts().name(e.name(), ChatFormatting.AQUA);
        BotFields.summary(viewer, entries, cell, e.key().id(), b);
        if (pick != null && pick.presetsOnly()) cell.about(PanelLore.tr("bot.copy"));
        if (pick == null) cell.shiftLeft(PanelLore.tr("bot.spawn_one"));
        if (e.custom()) {
            int rows = EntryStore.usage(viewer.getUUID(), EntryStore.BOTS, PresetCatalog.customNo(e.key().id())).positions();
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
        if (c.shift() && !c.right()) {
            BotCommands.spawnBot(viewer.createCommandSourceStack(), e.key().id(), 1);
            return false;
        }
        Runnable at = here();
        if (!c.right()) BotEditor.view(viewer, e.key().id(), true, false, at);
        else if (e.custom()) BotEditor.edit(viewer, PresetCatalog.customNo(e.key().id()), at);
        else named(viewer, e.key().id(), at, at);
        return true;
    }

    @Override protected void view(PresetCatalog.Entry e, Runnable back) {
        BotEditor.view(viewer, e.key().id(), false, pick.army(), back);
    }

    @Override protected List<Component> filters() { return PanelCatalog.filterNames(pick != null && pick.presetsOnly()); }

    @Override protected Component backTo() {
        return PanelLore.tr(pick == null ? "home.advanced.name" : "nav.back");
    }

    @Override protected List<Component> help() {
        return List.of(PanelLore.tr(pick != null && pick.presetsOnly() ? "bot.help.from" : "bot.help.list"));
    }

    @Override protected PanelCell own(int slot) {
        if (slot == TAIL) return PanelCell.of(HomeModel.Dest.SQUADS.icon).name(PanelLore.tr("home.squads.name"), ChatFormatting.AQUA)
                .about(PanelLore.tr("home.squads.about")).left(PanelLore.tr("home.squads.open"));
        if (slot != CREATE) return null;
        return PanelCell.of(Items.ANVIL).name(PanelLore.tr("bot.new"), ChatFormatting.AQUA).about(PanelLore.tr("bot.from")).left(PanelLore.tr("bot.from"));
    }

    @Override protected PanelClick.Kind ownKind(int slot) { return PanelClick.Kind.ENTRY; }

    @Override protected boolean onOwn(int slot, PanelClick.Click c) {
        if (slot == TAIL) HomeCatalogPage.open(viewer, HomeModel.Dest.SQUADS, here());
        else chooseBase(here());
        return true;
    }
}
