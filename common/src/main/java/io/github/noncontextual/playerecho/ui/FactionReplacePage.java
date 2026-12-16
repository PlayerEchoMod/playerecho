package io.github.noncontextual.playerecho.ui;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.boss.CustomFactions.Edit;
import io.github.noncontextual.playerecho.kits.FactionDefs;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.unit.Position;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;

/**
 * pecho_ui_1214 §8 兵种替换（factionOverrides.factions，按阵营共享，只改默认人选）：0–44 本模板兵种行涉及的阵营的各兵种，
 * L 选 Bot 写 replace，R / Shift 右切换移除（清 replace），Shift 左两项都清；底行嵌套 E0，53 回填编队列表。
 */
final class FactionReplacePage extends PanelEditor<Edit> {
    private static final int PER_PAGE = 45;
    private static final String REPLACE = "replace", REMOVE = "remove";

    private FactionReplacePage(int id, Inventory inv, ServerPlayer viewer, PanelDraft<Edit> draft, int page) {
        super(id, inv, viewer, draft, page);
    }

    static void open(ServerPlayer p, PanelDraft<Edit> draft) {
        open(p, draft, 0);
    }

    private static void open(ServerPlayer p, PanelDraft<Edit> draft, int page) {
        show(p, PanelTitle.page("faction.replace"), (id, inv) -> new FactionReplacePage(id, inv, p, draft, page));
    }

    @Override protected void reopen(int page) { open(viewer, draft, page); }

    private Edit e() { return draft.value(); }

    /** 本模板兵种行解析到的阵营，各取整张名册 */
    private List<Position.Troop> troops() {
        var factions = new LinkedHashSet<String>();
        for (int i = 0; i < e().template().squads().size(); i++)
            for (var row : e().template().squads().get(i).positions())
                if (row.troop() != null) factions.add(Position.Troop.parse(FactionEditor.era(e(), i).faction(), row.troop()).faction());
        var out = new ArrayList<Position.Troop>();
        for (String f : factions) for (var rank : NullArmy.Rank.roster(f)) out.add(new Position.Troop(f, rank.key));
        return out;
    }

    private int affected(Position.Troop t) {
        int n = 0;
        for (int i = 0; i < e().template().squads().size(); i++)
            for (var row : e().template().squads().get(i).positions())
                if (row.troop() != null && Position.Troop.parse(FactionEditor.era(e(), i).faction(), row.troop()).equals(t)) n++;
        return n;
    }

    private JsonObject faction(String id) {
        return e().factions().get(id) instanceof JsonObject f ? f : new JsonObject();
    }

    private String replaced(Position.Troop t) {
        return faction(t.faction()).get(REPLACE) instanceof JsonObject r && r.get(t.rank()) instanceof JsonPrimitive p ? p.getAsString() : null;
    }

    private boolean removed(Position.Troop t) {
        return faction(t.faction()).get(REMOVE) instanceof JsonArray a && a.contains(new JsonPrimitive(t.rank()));
    }

    @Override protected int pages() { return Math.max(1, (troops().size() + PER_PAGE - 1) / PER_PAGE); }

    @Override protected void content() {
        var all = troops();
        var server = viewer.level().getServer();
        for (int i = 0; i < PER_PAGE && page * PER_PAGE + i < all.size(); i++) {
            var t = all.get(page * PER_PAGE + i);
            var era = FactionDefs.era(t.faction(), null);
            String to = replaced(t), base = era.defaultBot(t.rank());
            var cell = PanelCell.of(Kits.unitIcon(server, t.rank(), era)).display().hideTooltipParts()
                    .name(FactionEditor.troop(t), ChatFormatting.AQUA)
                    .kv(PanelLore.tr("position.default"), Component.literal(base == null ? "-" : FactionTemplateCards.botName(viewer, base)), PanelCell.Tone.VALUE)
                    .kv(PanelLore.tr("position.replaced"), to == null ? PanelLore.tr("position.none") : Component.literal(FactionTemplateCards.botName(viewer, to)), PanelCell.Tone.VALUE)
                    .about(PanelLore.tr("position.affects", affected(t)));
            if (to != null) cell.mark(PanelLore.tr("edit.changed"));
            if (removed(t)) cell.mark(PanelLore.tr("position.removed"));
            if (!draft.readOnly()) cell.left(PanelLore.tr("hint.select", PanelLore.tr("home.bot.name"))).right(PanelLore.tr("position.removed"))
                    .shiftLeft(PanelLore.tr("hint.clear", PanelLore.tr("faction.replace")));
            inv.setItem(i, cell.build());
        }
    }

    @Override protected PanelClick.Kind contentKind(int slot) {
        return !draft.readOnly() && slot < PER_PAGE && page * PER_PAGE + slot < troops().size() ? PanelClick.Kind.EDITABLE : null;
    }

    @Override protected boolean onContent(int slot, PanelClick.Click c) {
        var t = troops().get(page * PER_PAGE + slot);
        if (c.shift() && !c.right()) draft.set(e().withFactions(write(t, null, false)));
        else if (c.right()) draft.set(e().withFactions(write(t, null, !removed(t))));
        else {
            BotPanel.pick(viewer, PanelPick.admin(replaced(t), ref -> {
                draft.set(e().withFactions(write(t, ref, false)));
                reopen(page);
            }), () -> reopen(page));
            return true;
        }
        return false;
    }

    /** 一个兵种的 replace / remove；空了逐层去掉 */
    private JsonObject write(Position.Troop t, String to, boolean remove) {
        var all = e().factions().deepCopy();
        var f = all.get(t.faction()) instanceof JsonObject o ? o : new JsonObject();
        var replace = f.get(REPLACE) instanceof JsonObject r ? r : new JsonObject();
        var removed = f.get(REMOVE) instanceof JsonArray a ? a : new JsonArray();
        if (to == null) replace.remove(t.rank());
        else replace.addProperty(t.rank(), to);
        removed.remove(new JsonPrimitive(t.rank()));
        if (remove) removed.add(t.rank());
        if (replace.isEmpty()) f.remove(REPLACE);
        else f.add(REPLACE, replace);
        if (removed.isEmpty()) f.remove(REMOVE);
        else f.add(REMOVE, removed);
        if (f.isEmpty()) all.remove(t.faction());
        else all.add(t.faction(), f);
        return all;
    }

    @Override protected List<Component> help() {
        return List.of(PanelLore.tr("faction.help.replace"));
    }
}
