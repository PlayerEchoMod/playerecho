package io.github.noncontextual.playerecho.ui;

import io.github.noncontextual.playerecho.army.LeaderNotify;
import io.github.noncontextual.playerecho.boss.BossSummons;
import io.github.noncontextual.playerecho.boss.SummonRequests;
import io.github.noncontextual.playerecho.boss.SummonOutlook;
import io.github.noncontextual.playerecho.boss.CustomFactions;
import io.github.noncontextual.playerecho.boss.FactionTemplate;
import io.github.noncontextual.playerecho.boss.FactionTemplateLoader;
import io.github.noncontextual.playerecho.boss.JamatoBoss;
import io.github.noncontextual.playerecho.world.WorldState;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Items;

/**
 * pecho_ui_1214 §9 召唤目录：阵营在前，人物在后，46 筛来源。
 * L 开操作页（效忠初值新开敌军，切条目重置），R 逐行预览；47 去阵营管理，53 全部撤下先进范围确认。点条目只做预览，不写 Bot 或模板。
 */
public final class SummonPanel extends PanelList<SummonPanel.Target> {
    private static final String[] FILTERS = {"all", "preset", "custom", "pack", "person", "leader"};

    /** kind 只有预设有：沿用它的占场、信物、首领、残部校验和 summon / remove */
    public record Target(FactionTemplate raw, JamatoBoss.Summonable kind) {
        boolean privateArmy() {
            return io.github.noncontextual.playerecho.kits.FactionDefs.customArmy(raw.army());
        }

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
        String filter = FILTERS[state.filter()];
        if (!filter.equals("custom")) for (var kind : SummonRequests.presetKinds()) {
            var raw = FactionTemplateLoader.builtin(kind.id());
            if (raw == null) continue;
            if (filter.equals("preset") && FactionTemplateLoader.pack(raw)) continue;
            if (filter.equals("pack") && !FactionTemplateLoader.pack(raw)) continue;
            out.add(new Target(raw, kind));
        }
        if (!filter.equals("preset") && !filter.equals("pack"))
            CustomFactions.list(viewer.getUUID()).forEach(t -> out.add(new Target(t, null)));
        if (filter.equals("leader")) out.removeIf(t -> t.raw().squads().stream().noneMatch(s -> s.commander() != null));
        out.sort(Comparator.comparing(Target::raw, FactionPanel.BY_ARMY));
        var players = WorldState.players();
        var root = players == null ? null : players.read(viewer.getUUID());
        var armies = new ArrayList<Target>(out.size());
        var people = new ArrayList<Target>();
        for (var target : out) {
            var template = root == null ? target.raw() : target.raw().effective(root);
            if (person(template)) people.add(target);
            else armies.add(target);
        }
        if (filter.equals("person")) return people;
        armies.addAll(people);
        return armies;
    }

    private boolean person(FactionTemplate template) {
        if (template.size() != 1) return false;
        var row = FactionTemplateCards.representative(template);
        if (row == null || row.bot() == null) return false;
        var bot = io.github.noncontextual.playerecho.army.Players.bot(viewer.getUUID(), row.bot());
        return bot != null && bot.nick() != null;
    }

    @Override protected String ref(Target t) {
        return (t.custom() ? "custom:" : "preset:") + t.raw().id();
    }

    @Override protected PanelCell card(Target t) {
        var look = SummonOutlook.outlook(t.raw(), viewer, false);
        var role = t.privateArmy() ? null : SummonActions.Role.of(viewer, t.kind());
        String no = role == null ? SummonRequests.customProblem(viewer, t.raw()) : role.summonProblem();
        int fielded = BossSummons.fielded(t.raw().id());
        String key = t.custom() ? t.raw().id() : t.kind().id();
        BossSummons.Alliance grp = BossSummons.allianceOfKey(key);
        String source = t.custom() ? "filter.custom" : FactionTemplateLoader.pack(t.raw()) ? "filter.pack" : "filter.preset";
        var cell = PanelCell.of(FactionTemplateCards.icon(viewer, look.template())).display().hideTooltipParts()
                .name(Component.literal(cardTitle(t.raw())), no == null ? ChatFormatting.AQUA : ChatFormatting.GRAY).glint(fielded > 0).unavailable(no)
                .kv(PanelLore.tr("summon.source"), PanelLore.tr(source), PanelCell.Tone.VALUE)
                .kv(Component.literal("阵营分组"), Component.literal(grp.label), grp == BossSummons.Alliance.FFA ? PanelCell.Tone.MUTED : PanelCell.Tone.VALUE);
        FactionTemplateCards.counts(cell, look.template());
        cell.kv(PanelLore.tr("summon.fielded"), PanelLore.tr("summon.people", fielded), PanelCell.Tone.count(fielded));
        if (role != null) cell.kv(PanelLore.tr("summon.remnant"), PanelLore.tr("summon.people", role.remnants()), PanelCell.Tone.count(role.remnants()));
        return cell.kv(PanelLore.tr("summon.added"), PanelLore.tr("summon.people", look.added()), PanelCell.Tone.count(look.added()))
                .shiftLeft(Component.literal("切换阵营分组"));
    }

    /** 统一命名「阵营 - 领袖」（不用 ·），同阵营多领袖或同人物跨阵营时一眼区分；自建阵营直接写模板名 */
    public static String cardTitle(FactionTemplate t) {
        if (t.army() == null || io.github.noncontextual.playerecho.kits.FactionDefs.customArmy(t.army())) return t.name();
        String army = io.github.noncontextual.playerecho.kits.FactionDefs.name(t.army());
        if (army == null || army.isBlank() || army.equalsIgnoreCase(t.name())) return t.name();
        return army + " - " + t.name();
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
        if (c.shift()) {
            String key = t.custom() ? t.raw().id() : t.kind().id();
            BossSummons.Alliance next = BossSummons.allianceOfKey(key).step(c.right() ? -1 : 1);
            BossSummons.setAlliance(key, next);
            LeaderNotify.actionBar(viewer, cardTitle(t.raw()) + "：" + next.label);
            return false;
        }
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
        if (slot == CREATE) {
            FactionPanel.open(viewer, at);
            return true;
        }
        int n = BossSummons.removeAll(viewer.level().getServer());
        LeaderNotify.actionBar(viewer, PanelLore.tr("summon.removed", PanelLore.tr("summon.count"), n));
        return false;
    }
}
