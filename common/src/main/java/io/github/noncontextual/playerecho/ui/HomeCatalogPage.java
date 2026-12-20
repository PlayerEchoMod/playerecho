package io.github.noncontextual.playerecho.ui;

import io.github.noncontextual.playerecho.army.Players;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * pecho_ui_1214 §3 主面板的只读目录（行由 HomeCatalogs 给）：0–44 条目，底行 L0（46 筛选、48–50 翻页、51 回主面板、52 说明）。
 * 编制页左键按编制批量生成独立 Bot（同 /pecho bot squad）；其余条目只看
 */
public final class HomeCatalogPage extends PanelList<HomeCatalogs.Row> {
    private final HomeModel.Dest dest;

    private HomeCatalogPage(int id, Inventory inv, ServerPlayer viewer, State state, Runnable back, HomeModel.Dest dest) {
        super(id, inv, viewer, state, null, back);
        this.dest = dest;
    }

    public static void open(ServerPlayer p, HomeModel.Dest dest, Runnable back) {
        open(p, dest, State.FIRST, back);
    }

    private static void open(ServerPlayer p, HomeModel.Dest dest, State state, Runnable back) {
        show(p, PanelTitle.page("home." + dest.key + ".name"), (id, inv) -> new HomeCatalogPage(id, inv, p, state, back, dest));
    }

    @Override protected List<HomeCatalogs.Row> rows() { return HomeCatalogs.rows(dest.catalog, viewer.getUUID(), state.filter()); }

    @Override protected String ref(HomeCatalogs.Row r) { return r.key().id(); }

    @Override protected String fold(HomeCatalogs.Row r) { return r.fold(); }

    @Override protected PanelCell card(HomeCatalogs.Row r) {
        var cell = PanelCell.of(icon(r)).display().hideTooltipParts().name(r.name(), ChatFormatting.AQUA);
        for (String line : r.lines()) cell.about(Component.literal(line));
        switch (dest.catalog) {
            case SKINS -> cell.about(BotFields.skinKind(r.key().id()));
            case NAMES -> {
                var rule = Players.entries(viewer.getUUID()).rule(r.key().id());
                if (rule != null) cell.about(BotFields.ruleKind(rule));
                cell.kv(PanelLore.tr("bot.rule_source"), BotFields.ruleSource(Players.entries(viewer.getUUID()), r.key().id()), PanelCell.Tone.VALUE);
            }
            default -> { }
        }
        return cell;
    }

    private ItemStack icon(HomeCatalogs.Row r) {
        return switch (dest.catalog) {
            case SKINS -> PanelHeads.skin(viewer.getUUID(), r.key().id());
            case TRAITS -> r.icon() != null ? new ItemStack(PanelCatalog.icon(r.icon(), Items.PLAYER_HEAD))
                    : PanelHeads.bot(viewer, Players.entries(viewer.getUUID()).bot(r.key().id()));
            default -> new ItemStack(PanelCatalog.icon(r.icon(), dest.icon));
        };
    }

    @Override protected Component noun() { return PanelLore.tr("home." + dest.key + ".name"); }

    @Override protected void reopen(State state) { open(viewer, dest, state, back); }

    @Override protected PanelClick.Kind manageKind(HomeCatalogs.Row r) {
        return dest.catalog == HomeCatalogs.Kind.SQUADS ? PanelClick.Kind.ACTION : PanelClick.Kind.INFO;
    }

    @Override protected Component manageLeft(HomeCatalogs.Row r) {
        return dest.catalog == HomeCatalogs.Kind.SQUADS ? PanelLore.tr("homecat.squads.spawn") : null;
    }

    @Override protected boolean manage(HomeCatalogs.Row r, PanelClick.Click c) {
        if (dest.catalog != HomeCatalogs.Kind.SQUADS) return false;
        BotCommands.spawnSquad(viewer.createCommandSourceStack(), r.key().id());
        return false;
    }

    @Override protected void view(HomeCatalogs.Row r, Runnable back) { }

    @Override protected List<Component> filters() {
        return HomeCatalogs.filters(dest.catalog).stream().map(k -> (Component) PanelLore.tr("filter." + k)).toList();
    }

    @Override protected Component backTo() { return PanelLore.tr("home.title"); }

    @Override protected List<Component> help() {
        return List.of(PanelLore.tr("home." + dest.key + ".about"), PanelLore.tr("home." + dest.key + ".source"));
    }
}
