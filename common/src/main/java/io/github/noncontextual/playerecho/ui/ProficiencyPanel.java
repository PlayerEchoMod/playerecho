package io.github.noncontextual.playerecho.ui;

import io.github.noncontextual.playerecho.army.EntryStore;
import io.github.noncontextual.playerecho.army.Players;
import io.github.noncontextual.playerecho.army.PresetCatalog;
import io.github.noncontextual.playerecho.army.Proficiencies;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Items;

/**
 * pecho_ui_1214 §6 熟练度目录：预设（PresetCatalog.proficiencies）与本人自建；lore 为 ref、固定等级或分布、非零修正数。等级 1–5，1 最强。
 * 管理模式 L 只读详情（53 可复制）、R 自建编辑 / 预设铁砧命名后复制，47 选预设 → 铁砧 → 复制；选择模式见 {@link PanelPick}。
 */
public final class ProficiencyPanel extends PanelCatalog {
    /** 修正页「整体」格（GameTest 按名取格位） */
    public static final int MODIFIER_ALL = ProficiencyView.ALL;

    private ProficiencyPanel(int id, Inventory inv, ServerPlayer viewer, State state, PanelPick pick, Runnable back) {
        super(id, inv, viewer, state, pick, back, EntryStore.PROFICIENCIES);
    }

    /** 主面板 15 */
    public static void open(ServerPlayer p) {
        open(p, State.FIRST, null, () -> EntryPanel.open(p));
    }

    /** 选择模式（Bot 详情的熟练度格）：L 回传完整引用，R 只读详情 */
    public static void pick(ServerPlayer p, PanelPick pick, Runnable back) {
        open(p, State.FIRST, pick, back);
    }

    private static void open(ServerPlayer p, State state, PanelPick pick, Runnable back) {
        show(p, PanelTitle.page("home.proficiency.name"), (id, inv) -> new ProficiencyPanel(id, inv, p, state, pick, back));
    }

    @Override
    protected void reopen(State state) {
        open(viewer, state, pick, back);
    }

    @Override
    protected PanelCell card(PresetCatalog.Entry e) {
        Proficiencies.Proficiency p = e.custom() ? Players.entries(viewer.getUUID()).proficiency(e.ref()) : PresetCatalog.proficiencies().get(e.ref());
        PanelCell cell = PanelCell.of(PanelCatalog.icon(p == null ? null : p.icon(), Items.EXPERIENCE_BOTTLE))
                .name(Component.literal(e.name()), ChatFormatting.AQUA).about(Component.literal(e.ref()));
        if (p == null) return cell;
        ProficiencyView.base(cell, p);
        return cell.kv(PanelLore.tr("level.bonus"), Component.literal(String.valueOf((p.all() != 0 ? 1 : 0) + p.skills().size())), PanelCell.Tone.VALUE);
    }

    @Override
    protected Component noun() {
        return PanelLore.tr("home.proficiency.name");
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
    protected boolean manage(PresetCatalog.Entry e, PanelClick.Click c) {
        if (!c.right()) ProficiencyView.open(viewer, e.ref(), true, here());
        else if (e.custom()) ProficiencyView.edit(viewer, e.ref(), here());
        else ProficiencyView.copyNamed(viewer, e.ref(), e.name(), here());
        return true;
    }

    @Override
    protected void view(PresetCatalog.Entry e, Runnable back) {
        ProficiencyView.open(viewer, e.ref(), back);
    }

    @Override
    protected PanelCell own(int slot) {
        return slot == CREATE ? createCell().about(PanelLore.tr("nav.copy")) : null;
    }

    @Override
    protected boolean onOwn(int slot, PanelClick.Click c) {
        Runnable here = here();
        pick(viewer, PanelPick.copySource(ref -> {
            String name = ref;
            for (PresetCatalog.Entry e : PresetCatalog.presets(EntryStore.PROFICIENCIES)) if (e.ref().equals(ref)) name = e.name();
            ProficiencyView.copyNamed(viewer, ref, name, here);
        }), here);
        return true;
    }

    @Override
    protected List<Component> help() {
        return List.of(PanelLore.tr("home.proficiency.about"), PanelLore.tr("level.scale"), PanelLore.tr("hint.left", PanelLore.tr("hint.view", noun())),
                PanelLore.tr("hint.right", PanelLore.tr("hint.edit", noun())), PanelLore.tr("profb.create"));
    }
}
