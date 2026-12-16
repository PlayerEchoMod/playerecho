package io.github.noncontextual.playerecho.ui;

import io.github.noncontextual.playerecho.army.LeaderNotify;
import io.github.noncontextual.playerecho.boss.CustomFactions.Edit;
import io.github.noncontextual.playerecho.boss.FactionTemplate;
import io.github.noncontextual.playerecho.boss.FactionTemplate.Mode;
import io.github.noncontextual.playerecho.boss.FactionTemplateLoader;
import io.github.noncontextual.playerecho.kits.FactionDefs;
import io.github.noncontextual.playerecho.unit.Position;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Items;

/**
 * pecho_ui_1214 §8 位置列表（一队）：0–35 每行一格（每页 36，L 位置详情、R 选 Bot），36 时期、37 默认入场、38 入场后、39 首领、40 原有设置，
 * 47 添加位置、51 移除编队（连点两次，回编队列表），底行嵌套 E0（53 回填编队列表）。预设只开放行的人选和人数。
 */
final class FactionSquadPage extends PanelEditor<Edit> {
    static final int PER_PAGE = 36, ERA = 36, ENTRANCE = 37, AFTER = 38, LEADER = 39, SETTINGS = 40, ADD = 47, REMOVE = 51;
    private static final List<Mode> MODES = List.of(Mode.INSTANT, Mode.PORTAL, Mode.STEALTH, Mode.AIRDROP, Mode.WITH_LEADER);

    private final int squad;
    private boolean armed;

    private FactionSquadPage(int id, Inventory inv, ServerPlayer viewer, PanelDraft<Edit> draft, int squad, int page) {
        super(id, inv, viewer, draft, page);
        this.squad = squad;
    }

    static void open(ServerPlayer p, PanelDraft<Edit> draft, int squad) {
        open(p, draft, squad, 0);
    }

    private static void open(ServerPlayer p, PanelDraft<Edit> draft, int squad, int page) {
        if (FactionEditor.squad(draft.value(), squad) == null) {
            draft.back.run();
            return;
        }
        show(p, PanelTitle.page("position.list"), (id, inv) -> new FactionSquadPage(id, inv, p, draft, squad, page));
    }

    @Override protected void reopen(int page) { open(viewer, draft, squad, page); }

    private Edit e() { return draft.value(); }

    private FactionTemplate.Squad s() { return FactionEditor.squad(e(), squad); }

    private boolean structural() { return !draft.readOnly() && e().custom(); }

    @Override protected int pages() { return Math.max(1, (s().positions().size() + PER_PAGE - 1) / PER_PAGE); }

    private PanelDraft<Edit> child() {
        int at = page;
        return draft.child(Function.identity(), (parent, c) -> c, () -> open(viewer, draft, squad, at));
    }

    private List<Mode> modes() {
        return s().commander() == null ? MODES.subList(0, MODES.size() - 1) : MODES;
    }

    @Override protected void content() {
        var shown = e().effective();
        var rows = s().positions();
        for (int i = 0; i < PER_PAGE && page * PER_PAGE + i < rows.size(); i++) {
            var cell = FactionEditor.rowCard(viewer, e(), shown, squad, rows.get(page * PER_PAGE + i)).left(PanelLore.tr("position.detail"));
            inv.setItem(i, (draft.readOnly() ? cell : cell.right(PanelLore.tr("hint.select", PanelLore.tr("home.bot.name")))).build());
        }
        var s = s();
        String era = s.era() == null ? null : FactionEditor.era(e(), squad).label();
        var eraCell = PanelCell.of(Items.CLOCK).name(PanelLore.tr("position.era"), ChatFormatting.AQUA)
                .kv(PanelLore.tr("position.era"), era == null ? PanelLore.tr("position.none") : Component.literal(era), PanelCell.Tone.VALUE);
        inv.setItem(ERA, settable(eraCell, PanelLore.tr("hint.select", PanelLore.tr("position.era")), PanelLore.tr("hint.clear", PanelLore.tr("position.era"))));
        inv.setItem(ENTRANCE, settable(PanelCell.of(Items.ENDER_PEARL).name(PanelLore.tr("position.entrance"), ChatFormatting.AQUA)
                .kv(PanelLore.tr("position.entrance"), FactionEditor.mode(s.entrance().mode()), PanelCell.Tone.VALUE), PanelLore.tr("hint.next"), PanelLore.tr("hint.prev")));
        inv.setItem(AFTER, settable(PanelCell.of(Items.IRON_SWORD).name(PanelLore.tr("position.after"), ChatFormatting.AQUA)
                .kv(PanelLore.tr("position.after"), FactionEditor.after(s.after()), PanelCell.Tone.VALUE), PanelLore.tr("hint.next"), PanelLore.tr("hint.next")));
        var leader = s.commander();
        var lead = PanelCell.of(Items.GOLDEN_HELMET).name(PanelLore.tr("faction.leader"), ChatFormatting.AQUA)
                .kv(PanelLore.tr("faction.leader"), leader == null ? PanelLore.tr("position.none")
                        : Component.literal(FactionTemplateCards.botName(viewer, FactionEditor.ref(e(), shown, squad, leader))), PanelCell.Tone.VALUE);
        if (leader != null) lead.left(PanelLore.tr("position.detail"));
        else if (structural()) lead.left(PanelLore.tr("hint.select", PanelLore.tr("faction.leader")));
        inv.setItem(LEADER, lead.build());
        var settings = PanelCell.of(Items.BOOK).name(PanelLore.tr("faction.settings"), ChatFormatting.AQUA);
        if (leader != null) for (var skill : s.skills()) settings.kv(PanelLore.tr("position.skills"), Component.literal(skill.id()), PanelCell.Tone.VALUE);
        for (var entry : s.entrance().settings().entrySet())
            settings.kv(entry.getKey(), entry.getValue().isJsonPrimitive() ? entry.getValue().getAsString() : entry.getValue().toString(), PanelCell.Tone.VALUE);
        inv.setItem(SETTINGS, settings.build());
        if (!structural()) return;
        int room = FactionTemplateLoader.MAX_MEMBERS - e().template().size();
        var add = PanelCell.of(Items.ARMOR_STAND).name(PanelLore.tr("position.add"), ChatFormatting.AQUA)
                .kv(PanelLore.tr("position.room"), Component.literal(Integer.toString(room)), PanelCell.Tone.count(room));
        inv.setItem(ADD, (room <= 0 ? add.unavailable(PanelLore.tr("position.limit")) : add.left(PanelLore.tr("position.add"))).build());
        var remove = PanelCell.of(Items.LAVA_BUCKET).name(PanelLore.tr("faction.remove"), ChatFormatting.GOLD);
        if (e().template().squads().size() <= 1) remove.unavailable(PanelLore.tr("faction.last"));
        else remove.left(PanelLore.tr(armed ? "edit.again" : "faction.remove"));
        if (armed) remove.mark(PanelLore.tr("edit.again"));
        inv.setItem(REMOVE, remove.build());
    }

    /** 自建可改的格：画点法；预设与只读只显示值 */
    private net.minecraft.world.item.ItemStack settable(PanelCell cell, Component left, Component right) {
        return (structural() ? cell.left(left).right(right) : cell).build();
    }

    @Override protected PanelClick.Kind contentKind(int slot) {
        if (slot < PER_PAGE) {
            if (page * PER_PAGE + slot >= s().positions().size()) return null;
            return draft.readOnly() ? PanelClick.Kind.ENTRY : PanelClick.Kind.EDITABLE;
        }
        return switch (slot) {
            case ERA, ENTRANCE, AFTER -> structural() ? PanelClick.Kind.STATE : null;
            case LEADER -> s().commander() != null || structural() ? PanelClick.Kind.ENTRY : null;
            case ADD -> structural() ? PanelClick.Kind.ACTION : null;
            case REMOVE -> structural() && e().template().squads().size() > 1 ? PanelClick.Kind.ACTION : null;
            default -> null;
        };
    }

    @Override protected void beforeClick(int slot, PanelClick.Click click) {
        super.beforeClick(slot, click);
        if (slot != REMOVE || click == null) armed = false;
    }

    @Override protected boolean onContent(int slot, PanelClick.Click c) {
        var s = s();
        if (slot < PER_PAGE) {
            var row = s.positions().get(page * PER_PAGE + slot);
            if (c.right()) FactionEditor.chooseBot(viewer, draft, squad, row.id(), () -> reopen(page));
            else FactionPositionPage.open(viewer, child(), squad, row.id());
            return true;
        }
        switch (slot) {
            case ERA -> {
                if (c.right()) set(new FactionTemplate.Squad(null, s.positions(), s.entrance(), s.entrances(), s.after()));
                else {
                    PanelOptions.open(viewer, PanelLore.tr("position.era"), this::eras, List.of(), false, () -> reopen(page));
                    return true;
                }
            }
            case ENTRANCE -> {
                var modes = modes();
                set(s.withEntrance(FactionTemplateLoader.entrance(modes.get(Math.floorMod(modes.indexOf(s.entrance().mode()) + c.dir(), modes.size())))));
            }
            case AFTER -> set(s.withAfter(s.after() == FactionTemplate.After.ATTACK ? FactionTemplate.After.FOLLOW : FactionTemplate.After.ATTACK));
            case LEADER -> {
                if (s.commander() != null) FactionPositionPage.open(viewer, child(), squad, s.commander().id());
                else FactionPositionPage.addLeader(viewer, draft, squad, () -> reopen(page));
                return true;
            }
            case ADD -> {
                if (e().template().size() >= FactionTemplateLoader.MAX_MEMBERS) {
                    LeaderNotify.actionBar(viewer, PanelLore.tr("position.limit"));
                    return false;
                }
                BotPanel.pick(viewer, PanelPick.admin(null, ref -> {
                    String id = FactionEditor.freeId(s());
                    set(s().update(new Position(id, new Position.Value(null, ref, 1, false))));
                    FactionPositionPage.open(viewer, child(), squad, id);
                }), () -> reopen(page));
                return true;
            }
            case REMOVE -> {
                if (!armed) {
                    armed = true;
                    return false;
                }
                armed = false;
                draft.set(e().removeSquad(squad));
                Component no = draft.save();
                if (no != null) LeaderNotify.actionBar(viewer, no);
                return no == null;
            }
            default -> { }
        }
        return false;
    }

    private void set(FactionTemplate.Squad updated) {
        draft.set(e().withSquad(squad, updated));
    }

    private List<PanelOptions.Option> eras() {
        var s = s();
        var out = new ArrayList<PanelOptions.Option>();
        for (String id : FactionDefs.eraIds(e().template().army())) {
            var era = FactionDefs.era(e().template().army(), id);
            out.add(new PanelOptions.Option(id, PanelCell.of(Items.CLOCK).name(era.label(), ChatFormatting.AQUA).about(Component.literal(id)),
                    id.equals(s.era()), () -> {
                var now = s();
                set(new FactionTemplate.Squad(id, now.positions(), now.entrance(), now.entrances(), now.after()));
                reopen(page);
            }));
        }
        return out;
    }

    @Override protected List<Component> help() {
        return List.of(PanelLore.tr("faction.help.positions"), PanelLore.tr("position.limit"));
    }
}
