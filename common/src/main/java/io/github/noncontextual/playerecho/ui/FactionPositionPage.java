package io.github.noncontextual.playerecho.ui;

import com.google.gson.JsonPrimitive;
import io.github.noncontextual.playerecho.army.LeaderNotify;
import io.github.noncontextual.playerecho.boss.CustomFactions.Edit;
import io.github.noncontextual.playerecho.boss.FactionTemplate;
import io.github.noncontextual.playerecho.boss.FactionTemplate.Mode;
import io.github.noncontextual.playerecho.boss.FactionTemplateLoader;
import io.github.noncontextual.playerecho.unit.Position;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Items;

/**
 * pecho_ui_1214 §8 位置详情（一行）：10 待遇、12 Bot、14 人数、16 主队/预备、20 本行入场、22 待遇详情、24 跟随队入场、26 恢复人数、
 * 51 移除位置（连点两次），底行嵌套 E0。预设只开放 12、14、26，写个人覆盖；自建改行本身，12 R 只对兵种行清显式人选。
 */
final class FactionPositionPage extends PanelEditor<Edit> {
    static final int TREATMENT = 10, BOT = 12, COUNT = 14, RESERVE = 16, ARRIVAL = 20, DETAIL = 22, INHERIT = 24, RESET = 26, REMOVE = 51;
    private static final List<Mode> LEADER_MODES = List.of(Mode.INSTANT, Mode.PORTAL, Mode.STEALTH, Mode.AIRDROP, Mode.HORN),
            MEMBER_MODES = List.of(Mode.INSTANT, Mode.PORTAL, Mode.STEALTH, Mode.AIRDROP, Mode.WITH_LEADER);

    private final int squad;
    private final String row;
    private boolean armed;

    private FactionPositionPage(int id, Inventory inv, ServerPlayer viewer, PanelDraft<Edit> draft, int squad, String row) {
        super(id, inv, viewer, draft, 0);
        this.squad = squad;
        this.row = row;
    }

    static void open(ServerPlayer p, PanelDraft<Edit> draft, int squad, String row) {
        if (FactionEditor.row(draft.value(), squad, row) == null) {
            draft.back.run();
            return;
        }
        show(p, PanelTitle.page("position.page"), (id, inv) -> new FactionPositionPage(id, inv, p, draft, squad, row));
    }

    @Override protected void reopen(int page) { open(viewer, draft, squad, row); }

    private void reopen() { reopen(0); }

    private Edit e() { return draft.value(); }

    private FactionTemplate.Squad s() { return FactionEditor.squad(e(), squad); }

    private Position raw() { return FactionEditor.row(e(), squad, row); }

    private boolean structural() { return !draft.readOnly() && e().custom(); }

    private boolean patched(String key) {
        var patch = e().row(squad, row);
        return patch != null && patch.has(key);
    }

    /** 12 R：预设清人选补丁；自建的行都写明 Bot，没有可清的 */
    private boolean clearable() {
        return !draft.readOnly() && !e().custom() && patched("bot");
    }

    private int max() { return max(e(), squad, raw()); }

    static int max(Edit e, int squad, Position raw) {
        if (raw.leads()) return 1;
        return e.custom() ? FactionTemplateLoader.MAX_MEMBERS - e.template().size() + raw.count()
                : FactionTemplateLoader.MAX_MEMBERS - e.effective().size() + FactionEditor.count(e.effective(), squad, raw.id());
    }

    /** 这一行能选的入场方式 */
    static List<Mode> modes(FactionTemplate.Squad s, Position raw) {
        return raw.leads() ? LEADER_MODES : s.commander() == null ? MEMBER_MODES.subList(0, MEMBER_MODES.size() - 1) : MEMBER_MODES;
    }

    /** 改人数：自建改行，预设写补丁 */
    static Edit count(Edit e, int squad, Position raw, int n) {
        return e.custom() ? e.withSquad(squad, FactionEditor.squad(e, squad).update(raw.count(n))) : e.patch(squad, raw.id(), "count", new JsonPrimitive(n));
    }

    /** 跟随本队的入场方式 */
    static Edit inherit(Edit e, int squad, String row) {
        var s = FactionEditor.squad(e, squad);
        var modes = new LinkedHashMap<>(s.entrances());
        modes.remove(row);
        return e.withSquad(squad, new FactionTemplate.Squad(s.preset(), s.positions(), s.entrance(), modes, s.after()));
    }

    /** 删一行；领袖技能还在用这一行预备时抛 IllegalArgumentException */
    static Edit remove(Edit e, int squad, Position raw) {
        if (raw.reserve() > 0) for (var skill : FactionEditor.squad(e, squad).skills())
            if (skill.settings().get("positions") instanceof com.google.gson.JsonObject counts && counts.has(raw.id()))
                throw new IllegalArgumentException(PanelLore.tr("position.skill_ref", skill.id()).getString());
        var removed = e.removeRow(squad, raw);
        return removed.withSquad(squad, FactionEditor.settle(FactionEditor.squad(removed, squad)));
    }

    /** 改成首领或成员 */
    static Edit lead(Edit e, int squad, Position now, boolean lead) {
        if (lead == now.leads()) return e;
        var updated = lead ? Position.leader(now.id(), now.bot(), null, null) : Position.bot(now.bot(), now.leads() ? 1 : now.count()).rename(now.id());
        return e.withSquad(squad, FactionEditor.settle(FactionEditor.squad(e, squad).update(updated)));
    }

    private int min() { return e().custom() ? 1 : 0; }

    /** 人数格当前值：预设取补丁（没有取原值），自建取原值 */
    private int value() {
        var patch = e().row(squad, row);
        return !e().custom() && patch != null && patch.has("count") ? patch.get("count").getAsInt() : raw().count();
    }

    @Override protected void content() {
        var shown = e().effective();
        var raw = raw();
        var s = s();
        var treatment = PanelCell.of(raw.leads() ? Items.GOLDEN_HELMET : FactionEditor.troopRow(raw) ? Items.IRON_CHESTPLATE : Items.SHIELD)
                .name(PanelLore.tr("position.treatment"), ChatFormatting.AQUA)
                .kv(PanelLore.tr("position.treatment"), FactionEditor.treatment(e(), squad, raw), PanelCell.Tone.VALUE);
        inv.setItem(TREATMENT, (structural() ? treatment.left(PanelLore.tr("hint.select", PanelLore.tr("position.treatment"))) : treatment).build());

        var bot = FactionEditor.rowCard(viewer, e(), shown, squad, raw);
        if (!draft.readOnly()) bot.left(PanelLore.tr("hint.select", PanelLore.tr("home.bot.name")));
        if (clearable()) bot.right(PanelLore.tr(e().custom() ? "position.default" : "bot.reset"));
        inv.setItem(BOT, bot.build());

        int n = value(), room = max();
        var count = PanelCell.of(Items.PAPER).name(PanelLore.tr("position.count"), ChatFormatting.AQUA)
                .kv(PanelLore.tr("position.base"), Component.literal(Integer.toString(raw.count())), PanelCell.Tone.VALUE)
                .kv(PanelLore.tr("position.override"), patched("count") ? Component.literal(Integer.toString(e().row(squad, row).get("count").getAsInt()))
                        : PanelLore.tr("position.none"), PanelCell.Tone.VALUE)
                .kv(PanelLore.tr("position.room"), Component.literal(Integer.toString(room)), PanelCell.Tone.count(room));
        if (countable()) count.left(Component.literal("+1")).right(Component.literal("-1")).shiftLeft(Component.literal("+10")).shiftRight(Component.literal("-10"));
        if (n == 0) count.about(PanelLore.tr("position.hidden"));
        inv.setItem(COUNT, count.build());

        var reserve = PanelCell.of(Items.CHEST).name(PanelLore.tr("position.reserve"), ChatFormatting.AQUA)
                .kv(PanelLore.tr("position.main"), Component.literal(Integer.toString(raw.field())), PanelCell.Tone.count(raw.field()))
                .kv(PanelLore.tr("position.waiting"), Component.literal(Integer.toString(raw.reserve())), PanelCell.Tone.count(raw.reserve()));
        inv.setItem(RESERVE, (structural() && !raw.leads() ? reserve.left(PanelLore.tr("hint.next")) : reserve).build());

        boolean own = s.entrances().containsKey(row);
        var arrival = PanelCell.of(Items.ENDER_PEARL).name(PanelLore.tr("position.arrival"), ChatFormatting.AQUA)
                .kv(PanelLore.tr("position.arrival"), own ? FactionEditor.mode(s.arrival(raw).mode()) : PanelLore.tr("position.inherit"), PanelCell.Tone.VALUE);
        if (own) for (var entry : s.arrival(raw).settings().entrySet())
            arrival.kv(entry.getKey(), entry.getValue().isJsonPrimitive() ? entry.getValue().getAsString() : entry.getValue().toString(), PanelCell.Tone.VALUE);
        inv.setItem(ARRIVAL, (structural() ? arrival.left(PanelLore.tr("hint.next")).right(PanelLore.tr("hint.prev")) : arrival).build());

        var detail = PanelCell.of(Items.BOOK).name(PanelLore.tr("position.detail"), ChatFormatting.AQUA);
        if (raw.leads()) {
            var lead = raw.value().lead();
            for (var skill : s.skills()) detail.kv(PanelLore.tr("position.skills"), Component.literal(skill.id()), PanelCell.Tone.VALUE);
            if (lead.addItems() != null) detail.kv(PanelLore.tr("position.items"), Component.literal(Integer.toString(lead.addItems().size())), PanelCell.Tone.VALUE);
        } else if (raw.aux() != null) detail.kv(PanelLore.tr("position.account"), Component.literal(raw.aux()), PanelCell.Tone.VALUE);
        else if (FactionEditor.troopRow(raw)) detail.kv(PanelLore.tr("position.troop"), FactionEditor.treatment(e(), squad, raw), PanelCell.Tone.VALUE);
        inv.setItem(DETAIL, detail.build());

        if (structural()) {
            var inherit = PanelCell.of(Items.WATER_BUCKET).name(PanelLore.tr("position.inherit"), ChatFormatting.AQUA);
            inv.setItem(INHERIT, (own && !raw.leads() ? inherit.left(PanelLore.tr("position.inherit")) : inherit.unavailable(PanelLore.tr("position.no_own"))).build());
        }
        if (!draft.readOnly()) {
            var reset = PanelCell.of(Items.WATER_BUCKET).name(PanelLore.tr("position.reset"), ChatFormatting.AQUA);
            inv.setItem(RESET, (patched("count") ? reset.left(PanelLore.tr("position.reset")) : reset.unavailable(PanelLore.tr("position.no_patch"))).build());
        }
        if (structural()) {
            var remove = PanelCell.of(Items.LAVA_BUCKET).name(PanelLore.tr("position.remove"), ChatFormatting.GOLD)
                    .left(PanelLore.tr(armed ? "edit.again" : "position.remove"));
            if (armed) remove.mark(PanelLore.tr("edit.again"));
            inv.setItem(REMOVE, remove.build());
        }
    }

    private boolean countable() {
        return !draft.readOnly() && !(e().custom() && raw().leads());
    }

    @Override protected PanelClick.Kind contentKind(int slot) {
        if (draft.readOnly()) return null;
        return switch (slot) {
            case TREATMENT -> structural() ? PanelClick.Kind.ENTRY : null;
            case BOT -> PanelClick.Kind.EDITABLE;
            case COUNT -> countable() ? PanelClick.Kind.COUNT : null;
            case RESERVE -> structural() && !raw().leads() ? PanelClick.Kind.STATE : null;
            case ARRIVAL -> structural() ? PanelClick.Kind.STATE : null;
            case INHERIT -> structural() && !raw().leads() && s().entrances().containsKey(row) ? PanelClick.Kind.ACTION : null;
            case RESET -> patched("count") ? PanelClick.Kind.ACTION : null;
            case REMOVE -> structural() ? PanelClick.Kind.ACTION : null;
            default -> null;
        };
    }

    @Override protected void beforeClick(int slot, PanelClick.Click click) {
        super.beforeClick(slot, click);
        if (slot != REMOVE || click == null) armed = false;
    }

    @Override protected boolean onContent(int slot, PanelClick.Click c) {
        var raw = raw();
        var s = s();
        switch (slot) {
            case TREATMENT -> {
                PanelOptions.open(viewer, PanelLore.tr("position.treatment"), this::treatments, List.of(), false, this::reopen);
                return true;
            }
            case BOT -> {
                if (!c.right()) {
                    FactionEditor.chooseBot(viewer, draft, squad, row, this::reopen);
                    return true;
                }
                if (clearable()) draft.set(FactionEditor.bot(e(), squad, row, null));
            }
            case COUNT -> {
                int next = Math.clamp(value() + c.step(), min(), Math.max(min(), max()));
                draft.set(count(e(), squad, raw, next));
            }
            case RESERVE -> set(s.update(raw.field(raw.field() == raw.count() ? 0 : raw.count())));
            case ARRIVAL -> {
                var modes = modes(s, raw);
                Mode next = modes.get(Math.floorMod(modes.indexOf(s.arrival(raw).mode()) + c.dir(), modes.size()));
                set(s.withArrival(raw, FactionTemplateLoader.entrance(next)));
            }
            case INHERIT -> draft.set(inherit(e(), squad, row));
            case RESET -> draft.set(e().patch(squad, row, "count", null));
            case REMOVE -> {
                if (!armed) {
                    armed = true;
                    return false;
                }
                armed = false;
                try {
                    draft.set(remove(e(), squad, raw));
                } catch (IllegalArgumentException used) {
                    LeaderNotify.actionBar(viewer, used.getMessage());
                    return false;
                }
                return draft.saveOrTell(viewer);
            }
            default -> { }
        }
        return false;
    }

    private void set(FactionTemplate.Squad updated) {
        draft.set(e().withSquad(squad, updated));
    }

    // ---------------- 待遇：首领行 / 成员行（兵种、人物、外援由 Bot 定，ontology §1.3） ----------------

    private List<PanelOptions.Option> treatments() {
        var raw = raw();
        var out = new ArrayList<PanelOptions.Option>();
        out.add(new PanelOptions.Option("member", PanelCell.of(Items.IRON_CHESTPLATE).name(PanelLore.tr("position.member"), ChatFormatting.AQUA),
                !raw.leads(), () -> change(false)));
        var other = s().commander();
        var leader = PanelCell.of(Items.GOLDEN_HELMET).name(PanelLore.tr("faction.leader"), ChatFormatting.AQUA);
        boolean taken = other != null && !other.id().equals(row);
        out.add(new PanelOptions.Option("leader", taken ? leader.unavailable(PanelLore.tr("position.leader_taken")) : leader, raw.leads(), () -> {
            if (taken) {
                LeaderNotify.actionBar(viewer, PanelLore.tr("position.leader_taken"));
                reopen();
            } else change(true);
        }));
        return out;
    }

    /** 39 无首领时：先选 Bot，插入一行首领 */
    static void addLeader(ServerPlayer p, PanelDraft<Edit> draft, int squad, Runnable back) {
        if (draft.value().template().size() >= FactionTemplateLoader.MAX_MEMBERS) {
            LeaderNotify.actionBar(p, PanelLore.tr("position.limit"));
            back.run();
            return;
        }
        BotPanel.pick(p, PanelPick.admin(null, ref -> {
            var s = FactionEditor.squad(draft.value(), squad);
            draft.set(draft.value().withSquad(squad, s.update(Position.leader(FactionEditor.freeId(s), ref, null, null))));
            back.run();
        }), back);
    }

    /** 改首领 / 成员：首领带技能或配发、改成成员时先过一次确认 */
    private void change(boolean lead) {
        var raw = raw();
        boolean strip = raw.leads() && !lead && (!raw.value().lead().skills().isEmpty() || raw.value().lead().addItems() != null);
        Runnable apply = () -> {
            draft.set(lead(e(), squad, raw(), lead));
            reopen();
        };
        if (!strip) apply.run();
        else PanelOptions.open(viewer, PanelLore.tr("position.strip"), () -> List.of(new PanelOptions.Option("strip",
                PanelCell.of(Items.LAVA_BUCKET).name(PanelLore.tr("position.strip"), ChatFormatting.GOLD), false, apply)), List.of(), false, this::reopen);
    }

    @Override protected List<Component> help() {
        return List.of(PanelLore.tr("faction.help.position"), PanelLore.tr("position.limit"));
    }
}
