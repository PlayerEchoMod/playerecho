package io.github.noncontextual.playerecho.ui;

import io.github.noncontextual.playerecho.access.Perm;
import io.github.noncontextual.playerecho.army.LeaderNotify;
import io.github.noncontextual.playerecho.boss.CustomFactions;
import io.github.noncontextual.playerecho.boss.FactionTemplate;
import io.github.noncontextual.playerecho.boss.FactionTemplateLoader;
import java.util.Comparator;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * pecho_ui_1214 §8 阵营目录：预设（FactionTemplateLoader.builtins）在前、本人自建在后，46 筛全部 / 预设 / 自建，45 返回。
 * 管理模式 L 进编队列表（预设写个人覆盖，自建改结构），R 预设复制、自建编辑；47 L 复制预设、R 空白阵营，都先铁砧命名。
 * 选择模式（生成页「阵营预设」）L 回传模板 id、R 只读编队列表，可带一个 47 附加格（切回单个 Bot）。
 */
public final class FactionPanel extends PanelList<FactionTemplate> {
    private static final List<String> FILTERS = List.of("filter.all", "filter.preset", "filter.custom");

    private final BotPanel.Extra extra;

    private FactionPanel(int id, Inventory inv, ServerPlayer viewer, State state, PanelPick pick, Runnable back, BotPanel.Extra extra) {
        super(id, inv, viewer, state, pick, back);
        this.extra = extra;
    }

    /** 主面板 31 */
    public static void open(ServerPlayer p) {
        open(p, () -> EntryPanel.open(p));
    }

    /** 召唤目录 47「管理阵营」：返回回到召唤目录 */
    public static void open(ServerPlayer p, Runnable back) {
        open(p, State.FIRST, null, back, null);
    }

    /** 选一份阵营模板（L 回传模板 id）；extra 画在 47 */
    public static void pick(ServerPlayer p, PanelPick pick, Runnable back, BotPanel.Extra extra) {
        open(p, State.FIRST, pick, back, extra);
    }

    private static void open(ServerPlayer p, State state, PanelPick pick, Runnable back, BotPanel.Extra extra) {
        show(p, PanelTitle.page(pick == null ? "home.faction.name" : "bot.template"), (id, inv) -> new FactionPanel(id, inv, p, state, pick, back, extra));
    }

    @Override protected List<FactionTemplate> rows() {
        int f = state.filter();
        boolean presetsOnly = pick != null && pick.presetsOnly();
        var presets = f == 2 ? List.<FactionTemplate>of() : FactionTemplateLoader.builtins().stream()
                .sorted(Comparator.comparing(FactionTemplate::name).thenComparing(FactionTemplate::id)).toList();
        var own = f == 1 || presetsOnly ? List.<FactionTemplate>of() : CustomFactions.list(viewer.getUUID()).stream()
                .sorted(Comparator.comparing(FactionTemplate::name).thenComparing(FactionTemplate::id)).toList();
        return java.util.stream.Stream.concat(presets.stream(), own.stream()).toList();
    }

    @Override protected String ref(FactionTemplate t) { return t.id(); }

    private boolean custom(FactionTemplate t) {
        return FactionTemplateLoader.builtin(t.id()) == null;
    }

    @Override protected PanelCell card(FactionTemplate t) {
        var shown = t.effective(viewer.getUUID());
        int main = 0, reserve = 0;
        for (var squad : shown.squads()) for (var row : squad.positions()) {
            if (row.value().reserve()) reserve += row.count();
            else main += row.count();
        }
        return PanelCell.of(icon(viewer, t)).display().hideTooltipParts().name(t.name(), ChatFormatting.AQUA)
                .about(PanelLore.tr(custom(t) ? "filter.custom" : "filter.preset")).about(Component.literal(t.id()))
                .kv(PanelLore.tr("faction.count"), Component.literal(Integer.toString(t.squads().size())), PanelCell.Tone.VALUE)
                .kv(PanelLore.tr("position.main"), Component.literal(Integer.toString(main)), PanelCell.Tone.count(main))
                .kv(PanelLore.tr("position.reserve"), Component.literal(Integer.toString(reserve)), PanelCell.Tone.count(reserve));
    }

    /** 自选图标，否则首队首领头像，再否则白旗 */
    static ItemStack icon(ServerPlayer viewer, FactionTemplate t) {
        if (t.icon() != null) return new ItemStack(PanelCatalog.icon(t.icon(), Items.WHITE_BANNER));
        var commander = t.squads().getFirst().commander();
        return commander == null ? new ItemStack(Items.WHITE_BANNER) : FactionTemplateCards.botIcon(viewer, commander.value().bot());
    }

    @Override protected Component noun() { return PanelLore.tr("home.faction.name"); }

    @Override protected void reopen(State state) { open(viewer, state, pick, back, extra); }

    @Override protected Component manageLeft(FactionTemplate t) { return PanelLore.tr("faction.squads"); }

    @Override protected Component manageRight(FactionTemplate t) {
        return custom(t) ? PanelLore.tr("hint.edit", noun()) : PanelLore.tr("nav.copy");
    }

    @Override protected boolean manage(FactionTemplate t, PanelClick.Click c) {
        if (c.shift() && !c.right()) {
            var kind = custom(t) ? null : io.github.noncontextual.playerecho.boss.BossSummons.presetKinds().stream()
                    .filter(k -> k.id().equals(t.id())).findFirst().orElse(null);
            SummonActions.open(viewer, new SummonPanel.Target(t, kind), here());
            return true;
        }
        if (c.right() && !custom(t)) copy(t, here());
        else FactionEditor.edit(viewer, t.id(), here());
        return true;
    }

    @Override protected void view(FactionTemplate t, Runnable back) {
        FactionEditor.view(viewer, t.id(), back);
    }

    /** 铁砧命名后开复制草稿（不烘入个人覆盖）；取消回 back */
    private void copy(FactionTemplate source, Runnable back) {
        NameInputPanel.open(viewer, PanelLore.tr("nav.copy"), source.name(), NameInputPanel.CATALOG_NAME, p -> p == viewer && Perm.op(viewer), name -> {
            var copied = CustomFactions.copy(viewer.getUUID(), source, name);
            if (copied.pinned() + copied.eras() > 0) LeaderNotify.actionBar(viewer, PanelLore.tr("faction.copied", copied.pinned(), copied.eras()));
            FactionEditor.create(viewer, copied.edit(), back);
        }, back);
    }

    @Override protected List<Component> filters() {
        return FILTERS.stream().map(k -> (Component) PanelLore.tr(k)).toList();
    }

    @Override protected Corner corner() { return Corner.BACK; }

    @Override protected Component backTo() {
        return PanelLore.tr(pick == null ? "home.faction.name" : "nav.back");
    }

    @Override protected List<Component> help() {
        return List.of(PanelLore.tr("home.faction.about"), PanelLore.tr("faction.help.list"));
    }

    @Override protected PanelCell own(int slot) {
        if (slot == CREATE) return PanelCell.of(Items.ANVIL).name(PanelLore.tr("faction.new"), ChatFormatting.AQUA)
                .left(PanelLore.tr("faction.copy_from")).right(PanelLore.tr("faction.blank"));
        if (slot == TAIL) return PanelCell.of(Items.BEACON).name(PanelLore.tr("home.summon.name"), ChatFormatting.AQUA)
                .about(PanelLore.tr("home.summon.about")).left(PanelLore.tr("home.summon.open"));
        return null;
    }

    @Override protected PanelClick.Kind ownKind(int slot) {
        return slot == TAIL ? PanelClick.Kind.ENTRY : PanelClick.Kind.EDITABLE;
    }

    @Override protected boolean onOwn(int slot, PanelClick.Click c) {
        Runnable here = here();
        if (slot == TAIL) {
            SummonPanel.open(viewer);
            return true;
        }
        if (c.right()) NameInputPanel.open(viewer, PanelLore.tr("faction.new"), "", NameInputPanel.CATALOG_NAME, p -> p == viewer && Perm.op(viewer),
                name -> FactionEditor.create(viewer, CustomFactions.blank(viewer.getUUID(), name), here), here);
        else open(viewer, State.FIRST, PanelPick.copySource(id -> {
            var source = FactionTemplateLoader.builtin(id);
            if (source == null) here.run();
            else copy(source, here);
        }), here, null);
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
