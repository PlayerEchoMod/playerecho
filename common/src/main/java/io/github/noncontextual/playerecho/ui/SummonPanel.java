package io.github.noncontextual.playerecho.ui;

import io.github.noncontextual.playerecho.army.LeaderNotify;
import io.github.noncontextual.playerecho.boss.BossSummons;
import io.github.noncontextual.playerecho.boss.SummonRequests;
import io.github.noncontextual.playerecho.boss.SummonOutlook;
import io.github.noncontextual.playerecho.boss.CustomFactions;
import io.github.noncontextual.playerecho.boss.FactionTemplate;
import io.github.noncontextual.playerecho.boss.FactionTemplateLoader;
import io.github.noncontextual.playerecho.boss.JamatoBoss;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Items;

/**
 * pecho_ui_1214 §9 召唤目录：预设模板（按模板 id 关联 {@link BossSummons#presetKinds} 的动作）在前，本人自建模板在后，46 筛来源。
 * L 开操作页（效忠初值新开敌军，切条目重置），R 逐行预览；47 去阵营管理，53 全部撤下先进范围确认。点条目只做预览，不写 Bot 或模板。
 */
public final class SummonPanel extends PanelList<SummonPanel.Target> {
    private static final String[] FILTERS = {"all", "preset", "custom"};

    /** kind 只有预设有：沿用它的占场、信物、首领、残部校验和 summon / remove */
    public record Target(FactionTemplate raw, JamatoBoss.Summonable kind) {
        public boolean custom() {
            return kind == null;
        }
    }

    private SummonPanel(int id, Inventory inv, ServerPlayer viewer, State state) {
        super(id, inv, viewer, state, null, () -> EntryPanel.open(viewer));
    }

    /** 主面板 33、/pecho summon */
    public static void open(ServerPlayer p) {
        open(p, State.FIRST);
    }

    private static void open(ServerPlayer p, State state) {
        show(p, PanelTitle.page("home.summon.name"), (id, inv) -> new SummonPanel(id, inv, p, state));
    }

    static String presetsProblem() {
        return JamatoBoss.enabled() ? null : "Boss 召唤已在服务器关闭";
    }

    @Override protected List<Target> rows() {
        var out = new ArrayList<Target>();
        if (state.filter() != 2) for (var kind : SummonRequests.presetKinds()) {
            var raw = FactionTemplateLoader.builtin(kind.id());
            if (raw != null) out.add(new Target(raw, kind));
        }
        if (state.filter() != 1) CustomFactions.list(viewer.getUUID()).forEach(t -> out.add(new Target(t, null)));
        out.sort(Comparator.comparing(Target::raw, FactionPanel.BY_ARMY));
        return out;
    }

    @Override protected String ref(Target t) {
        return (t.custom() ? "custom:" : "preset:") + t.raw().id();
    }

    @Override protected PanelCell card(Target t) {
        var look = SummonOutlook.outlook(t.raw(), viewer, false);
        var role = t.custom() ? null : SummonActions.Role.of(viewer, t.kind());
        String no = role == null ? SummonRequests.customProblem(viewer, t.raw()) : role.summonProblem();
        int fielded = BossSummons.fielded(t.raw().id());
        var cell = PanelCell.of(FactionTemplateCards.icon(viewer, look.template())).display().hideTooltipParts()
                .name(Component.literal(t.raw().name()), no == null ? ChatFormatting.AQUA : ChatFormatting.GRAY).glint(fielded > 0).unavailable(no)
                .kv(PanelLore.tr("summon.source"), PanelLore.tr(t.custom() ? "filter.custom" : "filter.preset"), PanelCell.Tone.VALUE);
        FactionTemplateCards.counts(cell, look.template());
        cell.kv(PanelLore.tr("summon.fielded"), PanelLore.tr("summon.people", fielded), PanelCell.Tone.count(fielded));
        if (role != null) cell.kv(PanelLore.tr("summon.remnant"), PanelLore.tr("summon.people", role.remnants()), PanelCell.Tone.count(role.remnants()));
        return cell.kv(PanelLore.tr("summon.added"), PanelLore.tr("summon.people", look.added()), PanelCell.Tone.count(look.added()));
    }

    @Override protected Component noun() {
        return PanelLore.tr("home.faction.name");
    }

    @Override protected void reopen(State state) {
        open(viewer, state);
    }

    @Override protected Component manageLeft(Target t) {
        return PanelLore.tr("summon.actions");
    }

    @Override protected Component manageRight(Target t) {
        return PanelLore.tr("summon.preview");
    }

    @Override protected boolean manage(Target t, PanelClick.Click c) {
        if (c.right()) SummonRows.open(viewer, t.raw(), false, here());
        else SummonActions.open(viewer, t, here());
        return true;
    }

    @Override protected void view(Target t, Runnable back) {
        SummonRows.open(viewer, t.raw(), false, back);
    }

    @Override protected List<Component> filters() {
        List<Component> out = new ArrayList<>();
        for (String key : FILTERS) out.add(PanelLore.tr("filter." + key));
        return out;
    }

    @Override protected Component backTo() {
        return Component.literal(PanelTitle.ENTRY);
    }

    @Override protected List<Component> help() {
        return List.of(PanelLore.tr("summon.help.list"));
    }

    @Override protected PanelCell own(int slot) {
        if (slot == CREATE) return PanelCell.of(Items.WHITE_BANNER).name(PanelLore.tr("summon.manage"), ChatFormatting.AQUA)
                .about(PanelLore.tr("home.faction.about")).left(PanelLore.tr("home.faction.open"));
        if (slot == TAIL) return PanelCell.of(Items.BARRIER).name(PanelLore.tr("summon.all"), ChatFormatting.GOLD)
                .about(PanelLore.tr("summon.help.all"))
                .kv(PanelLore.tr("summon.count"), Component.literal(Integer.toString(BossSummons.hostileSummons())), PanelCell.Tone.count(BossSummons.hostileSummons()))
                .left(PanelLore.tr("summon.confirm"));
        return null;
    }

    @Override protected PanelClick.Kind ownKind(int slot) {
        return PanelClick.Kind.ENTRY;
    }

    @Override protected boolean onOwn(int slot, PanelClick.Click c) {
        Runnable at = here();
        if (slot == CREATE) FactionPanel.open(viewer, at);
        else SummonActions.confirm(viewer, PanelLore.tr("summon.all"), PanelCell.of(Items.PAPER).name(PanelLore.tr("summon.all"), ChatFormatting.GOLD)
                .about(PanelLore.tr("summon.help.all"))
                .kv(PanelLore.tr("summon.count"), Component.literal(Integer.toString(BossSummons.hostileSummons())), PanelCell.Tone.VALUE), () -> null, () -> {
            int n = BossSummons.removeAll(viewer.level().getServer());
            LeaderNotify.actionBar(viewer, PanelLore.tr("summon.removed", PanelLore.tr("summon.count"), n));
            at.run();
        }, at);
        return true;
    }
}
