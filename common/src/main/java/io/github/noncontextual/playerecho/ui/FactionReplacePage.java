package io.github.noncontextual.playerecho.ui;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import io.github.noncontextual.playerecho.boss.CustomFactions.Edit;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;

/**
 * pecho_ui_1214 §8 兵种替换（factionOverrides.factions，按兵种 Bot 记，各模板共享，只改默认人选）：0–44 本模板兵种行涉及的阵营的各兵种，
 * L 选 Bot 写 replace，R / Shift 右切换移除（清 replace），Shift 左两项都清；底行嵌套 E0，53 回填编队列表。
 */
final class FactionReplacePage extends PanelEditor<Edit> {
    private static final int PER_PAGE = PanelClick.GRID;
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

    /** 一种兵种 Bot 在覆盖表里的位置：faction = 已记着它的那组（没有 = 本模板的军队），bot = 模板里写的那位 */
    record Troop(String faction, String bot) {}

    /** 本模板兵种行里的兵种 Bot */
    static List<Troop> troops(Edit e) {
        var out = new LinkedHashSet<Troop>();
        for (var squad : e.template().squads())
            for (var row : squad.positions())
                if (FactionEditor.troopRow(row)) out.add(new Troop(group(e, row.bot()), row.bot()));
        return new ArrayList<>(out);
    }

    private static String group(Edit e, String bot) {
        for (var f : e.factions().entrySet())
            if (f.getValue() instanceof JsonObject o && (o.get(REPLACE) instanceof JsonObject r && r.has(bot)
                    || o.get(REMOVE) instanceof JsonArray a && a.contains(new JsonPrimitive(bot)))) return f.getKey();
        return e.template().army();
    }

    private int affected(Troop t) {
        int n = 0;
        for (var squad : e().template().squads())
            for (var row : squad.positions()) if (row.bot().equals(t.bot())) n++;
        return n;
    }

    private JsonObject faction(String id) {
        return e().factions().get(id) instanceof JsonObject f ? f : new JsonObject();
    }

    private String replaced(Troop t) {
        return faction(t.faction()).get(REPLACE) instanceof JsonObject r && r.get(t.bot()) instanceof JsonPrimitive p ? p.getAsString() : null;
    }

    private boolean removed(Troop t) {
        return faction(t.faction()).get(REMOVE) instanceof JsonArray a && a.contains(new JsonPrimitive(t.bot()));
    }

    @Override protected int pages() { return Math.max(1, (troops(e()).size() + PER_PAGE - 1) / PER_PAGE); }

    @Override protected void content() {
        var all = troops(e());
        var server = viewer.level().getServer();
        for (int i = 0; i < PER_PAGE && page * PER_PAGE + i < all.size(); i++) {
            var t = all.get(page * PER_PAGE + i);
            String to = replaced(t), base = t.bot();
            var cell = PanelCell.of(io.github.noncontextual.playerecho.army.PresetCatalog.unitIcon(server, t.bot())).display().hideTooltipParts()
                    .name(Component.literal(FactionTemplateCards.botName(viewer, t.bot())), ChatFormatting.AQUA)
                    .kv(PanelLore.tr("position.default"), Component.literal(base == null ? "-" : FactionTemplateCards.botName(viewer, base)), PanelCell.Tone.VALUE)
                    .kv(PanelLore.tr("position.replaced"), to == null ? PanelLore.tr("position.none") : Component.literal(FactionTemplateCards.botName(viewer, to)), PanelCell.Tone.VALUE)
                    .about(PanelLore.tr("position.affects", affected(t)));
            if (to != null) cell.mark(PanelLore.tr("edit.changed"));
            if (removed(t)) cell.mark(PanelLore.tr("position.removed"));
            if (!draft.readOnly()) cell.left(PanelLore.tr("hint.select", PanelLore.tr("home.bot.name"))).right(PanelLore.tr("position.remove_troop"))
                    .shiftLeft(PanelLore.tr("hint.clear", PanelLore.tr("faction.replace")));
            inv.setItem(PanelClick.cell(i), cell.build());
        }
    }

    @Override protected PanelClick.Kind contentKind(int slot) {
        int i = PanelClick.index(slot);
        return !draft.readOnly() && i >= 0 && page * PER_PAGE + i < troops(e()).size() ? PanelClick.Kind.EDITABLE : null;
    }

    @Override protected boolean onContent(int slot, PanelClick.Click c) {
        var t = troops(e()).get(page * PER_PAGE + PanelClick.index(slot));
        if (c.shift() && !c.right()) draft.set(write(e(), t, null, false));
        else if (c.right()) draft.set(write(e(), t, null, !removed(t)));
        else {
            BotPanel.pick(viewer, PanelPick.admin(replaced(t), ref -> {
                draft.set(write(e(), t, ref, false));
                reopen(page);
            }), () -> reopen(page));
            return true;
        }
        return false;
    }

    /** 一个兵种的 replace / remove；空了逐层去掉 */
    static Edit write(Edit e, Troop t, String to, boolean remove) {
        var all = e.factions().deepCopy();
        var f = all.get(t.faction()) instanceof JsonObject o ? o : new JsonObject();
        var replace = f.get(REPLACE) instanceof JsonObject r ? r : new JsonObject();
        var removed = f.get(REMOVE) instanceof JsonArray a ? a : new JsonArray();
        if (to == null) replace.remove(t.bot());
        else replace.addProperty(t.bot(), to);
        removed.remove(new JsonPrimitive(t.bot()));
        if (remove) removed.add(t.bot());
        if (replace.isEmpty()) f.remove(REPLACE);
        else f.add(REPLACE, replace);
        if (removed.isEmpty()) f.remove(REMOVE);
        else f.add(REMOVE, removed);
        if (f.isEmpty()) all.remove(t.faction());
        else all.add(t.faction(), f);
        return e.withFactions(all);
    }

    @Override protected List<Component> help() {
        return List.of(PanelLore.tr("faction.help.replace"));
    }
}
