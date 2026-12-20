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
 * pecho_ui_1214 §8 阵营目录：预设（FactionTemplateLoader.builtins，含数据包军队的领袖）在前、本人自建在后，46 筛全部 / 预设 / 自建 / 数据包，45 返回。
 * 管理模式 L 进编队列表（预设写个人覆盖，自建改结构），R 预设复制、自建编辑，Shift + 右键套用（预设的维持在场数写进这支军队的自动化，ontology §9.5）；
 * 预设格另列军队的能力、门技能、出兵方式、敌对（§3 军队）；47 L 复制预设、R 空白阵营，都先铁砧命名。
 * 选择模式（生成页「阵营预设」）L 回传模板 id、R 只读编队列表，可带一个 47 附加格（切回单个 Bot）。
 */
public final class FactionPanel extends PanelList<FactionTemplate> {
    /** 0 全部、1 预设（jar 内置）、2 自建、3 数据包（protocols_1217 §6） */
    private static final List<String> FILTERS = List.of("filter.all", "filter.preset", "filter.custom", "filter.pack");


    private FactionPanel(int id, Inventory inv, ServerPlayer viewer, State state, PanelPick pick, Runnable back, BotPanel.Extra extra) {
        super(id, inv, viewer, state, pick, back);
        this.extra = extra;
    }

    /** 主面板 40 军队 */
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
        return rows(viewer.getUUID(), state.filter(), pick != null && pick.presetsOnly(), pick == null);
    }

    static List<FactionTemplate> rows(java.util.UUID owner, int f, boolean presetsOnly) {
        return rows(owner, f, presetsOnly, false);
    }

    /** 按军队排；f 同 FILTERS；armies = 也列没有 Bot 领袖的军队（主面板目录，选择模式不列） */
    static List<FactionTemplate> rows(java.util.UUID owner, int f, boolean presetsOnly, boolean armies) {
        var catalog = new java.util.ArrayList<>(FactionTemplateLoader.builtins());
        if (armies) catalog.addAll(FactionTemplateLoader.leaderlessArmies());
        var presets = f == 2 ? List.<FactionTemplate>of() : catalog.stream()
                .filter(t -> f == 0 || (f == 3) == FactionTemplateLoader.pack(t))
                .toList();
        var own = f == 1 || f == 3 || presetsOnly ? List.<FactionTemplate>of() : CustomFactions.list(owner);
        return java.util.stream.Stream.concat(presets.stream(), own.stream()).sorted(BY_ARMY).toList();
    }

    /** 同一支军队的挨着放，里面预设在前、自建在后；没有军队的排最后 */
    static final Comparator<FactionTemplate> BY_ARMY = Comparator.comparing((FactionTemplate t) -> t.army() == null).thenComparing(FactionTemplateLoader::pack)
            .thenComparing(t -> t.army() == null ? "" : t.army()).thenComparing(t -> FactionTemplateLoader.builtin(t.id()) == null && !FactionTemplateLoader.armyCard(t))
            .thenComparing(FactionTemplate::name).thenComparing(FactionTemplate::id);

    @Override protected String ref(FactionTemplate t) { return t.id(); }

    private boolean custom(FactionTemplate t) {
        return FactionTemplateLoader.builtin(t.id()) == null && !FactionTemplateLoader.armyCard(t);
    }

    private String armyName(FactionTemplate t, String otherwise) {
        return FactionTemplateCards.packName(viewer.getUUID(), io.github.noncontextual.playerecho.army.PackArmies.FACTIONS, t.army(), otherwise);
    }

    @Override protected PanelCell card(FactionTemplate t) {
        var shown = t.effective(viewer.getUUID());
        int main = 0, reserve = 0;
        for (var squad : shown.squads()) for (var row : squad.positions()) {
            reserve += row.reserve();
            main += row.field();
        }
        var cell = PanelCell.of(icon(viewer, t));
        if (!custom(t) && t.army() != null) {
            cell.about(Component.literal("军队：" + armyName(t, io.github.noncontextual.playerecho.kits.FactionDefs.name(t.army()))));
            for (String line : HomeCatalogs.armyLines(t.army())) cell.about(Component.literal(line));
            if (pick == null && !FactionTemplateLoader.armyCard(t)) cell.shiftRight(PanelLore.tr("faction.apply"));
        }
        if (!custom(t)) BotFields.number(cell, t.id());
        return cell.display().hideTooltipParts().name(armyName(t, t.name()), ChatFormatting.AQUA)
                .about(PanelLore.tr(custom(t) ? "filter.custom" : "filter.preset"))
                .kv(PanelLore.tr("faction.count"), Component.literal(Integer.toString(t.squads().size())), PanelCell.Tone.VALUE)
                .kv(PanelLore.tr("position.main"), Component.literal(Integer.toString(main)), PanelCell.Tone.count(main))
                .kv(PanelLore.tr("position.reserve"), Component.literal(Integer.toString(reserve)), PanelCell.Tone.count(reserve));
    }

    /** 自选图标，否则首队首领头像，再否则白旗 */
    static ItemStack icon(ServerPlayer viewer, FactionTemplate t) {
        if (t.icon() != null) return new ItemStack(PanelCatalog.icon(t.icon(), Items.WHITE_BANNER));
        if (t.squads().isEmpty()) return new ItemStack(Items.WHITE_BANNER);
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
        if (FactionTemplateLoader.armyCard(t)) return false;
        if (c.shift() && c.right() && !custom(t) && t.army() != null) {
            int n = io.github.noncontextual.playerecho.boss.HumanMaintain.apply(io.github.noncontextual.playerecho.army.LeaderArmy.of(t.army()), t);
            LeaderNotify.actionBar(viewer, PanelLore.tr("faction.applied", n));
            return false;
        }
        if (c.shift() && !c.right()) {
            var kind = custom(t) ? null : io.github.noncontextual.playerecho.boss.SummonRequests.presetKinds().stream()
                    .filter(k -> k.id().equals(t.id())).findFirst().orElse(null);
            SummonActions.open(viewer, new SummonPanel.Target(t, kind), here());
            return true;
        }
        if (c.right() && !custom(t)) copy(t, here());
        else FactionEditor.edit(viewer, t.id(), here());
        return true;
    }

    @Override protected void view(FactionTemplate t, Runnable back) {
        if (FactionTemplateLoader.armyCard(t)) return;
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
}
