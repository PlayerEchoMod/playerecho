package io.github.noncontextual.playerecho.ui;

import io.github.noncontextual.playerecho.access.Perm;
import io.github.noncontextual.playerecho.army.EntryStore;
import io.github.noncontextual.playerecho.army.Players;
import io.github.noncontextual.playerecho.army.PresetCatalog;
import io.github.noncontextual.playerecho.army.Styles;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Items;

/**
 * pecho_ui_1214 §5 打法目录：0–44 每格一条（预设取 PresetCatalog.styles，自建取本人分区），lore 为 ref、底、改动数、专属能力。
 * 管理模式 L 只读详情、R 自建编辑 / 预设复制（铁砧命名后为空差异的派生），47 选预设 → 铁砧 → 空差异；选择模式见 {@link PanelPick}。
 */
public final class StylePanel extends PanelCatalog {
    private StylePanel(int id, Inventory inv, ServerPlayer viewer, State state, PanelPick pick, Runnable back) {
        super(id, inv, viewer, state, pick, back, EntryStore.STYLES);
    }

    /** 高级页偏好目录 */
    public static void open(ServerPlayer p) {
        open(p, () -> EntryPanel.openAdvanced(p));
    }

    public static void open(ServerPlayer p, Runnable back) {
        open(p, State.FIRST, null, back);
    }

    /** 选择模式（Bot 详情的打法格）：L 回传完整引用，R 只读详情 */
    public static void pick(ServerPlayer p, PanelPick pick, Runnable back) {
        open(p, State.FIRST, pick, back);
    }

    private static void open(ServerPlayer p, State state, PanelPick pick, Runnable back) {
        show(p, PanelTitle.page("home.style.name"), (id, inv) -> new StylePanel(id, inv, p, state, pick, back));
    }

    @Override
    protected void reopen(State state) {
        open(viewer, state, pick, back);
    }

    @Override
    protected PanelCell card(PresetCatalog.Entry e) {
        Styles.Style own = PresetCatalog.styles().containsKey(e.key().id()) ? null : Players.style(viewer.getUUID(), e.key().id());
        Styles.Resolved preset = own == null ? PresetCatalog.styles().get(e.key().id()) : null;
        PanelCell cell = PanelCell.of(PanelCatalog.icon(own == null ? null : own.icon(), Items.IRON_SWORD))
                .name(Component.literal(e.name()), ChatFormatting.AQUA);
        BotFields.number(cell, e.key().id());
        if (own != null) {
            cell.kv(PanelLore.tr("style.base"), BotFields.name(viewer.getUUID(), EntryStore.STYLES, own.base()), PanelCell.Tone.VALUE)
                    .kv(PanelLore.tr("style.changes", own.habits().size() + own.prefs().size()));
        }
        List<String> actions = own != null ? own.actions() : preset != null ? preset.actions() : List.of();
        if (!actions.isEmpty()) cell.kv(PanelLore.tr("style.actions"), Component.literal(String.join(", ", actions)), PanelCell.Tone.VALUE);
        return cell;
    }

    @Override
    protected Component noun() {
        return PanelLore.tr("home.style.name");
    }

    @Override
    protected boolean manage(PresetCatalog.Entry e, PanelClick.Click c) {
        if (!c.right()) StyleEditor.view(viewer, e.key().id(), true, here());
        else if (e.custom()) StyleEditor.edit(viewer, e.key().id(), here());
        else derive(e.key().id(), e.name());
        return true;
    }

    @Override
    protected void view(PresetCatalog.Entry e, Runnable back) {
        StyleEditor.view(viewer, e.key().id(), false, back);
    }

    /** 铁砧命名后打开以 base 为底的空差异草稿；取消回本页 */
    private void derive(String base, String name) {
        Runnable here = here();
        NameInputPanel.open(viewer, PanelLore.tr("nav.copy"), name, NameInputPanel.CATALOG_NAME, p -> p == viewer && Perm.op(viewer),
                next -> StyleEditor.create(viewer, base, next, here), here);
    }

    @Override
    protected boolean onOwn(int slot, PanelClick.Click c) {
        Runnable here = here();
        pick(viewer, copySource(this::derive), here);
        return true;
    }

    @Override
    protected List<Component> help() {
        return List.of(PanelLore.tr("home.style.about"), PanelLore.tr("hint.left", PanelLore.tr("hint.view", noun())),
                PanelLore.tr("hint.right", PanelLore.tr("hint.edit", noun())));
    }
}
