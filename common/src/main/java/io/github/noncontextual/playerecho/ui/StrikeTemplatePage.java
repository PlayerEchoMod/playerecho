package io.github.noncontextual.playerecho.ui;

import io.github.noncontextual.playerecho.army.LeaderDispatcher;
import io.github.noncontextual.playerecho.army.TemplateCommands;
import io.github.noncontextual.playerecho.army.Positions;
import io.github.noncontextual.playerecho.army.Players;
import io.github.noncontextual.playerecho.unit.Position;
import io.github.noncontextual.playerecho.army.LeaderNotify;
import io.github.noncontextual.playerecho.army.Roster;
import io.github.noncontextual.playerecho.army.SquadPersons;
import io.github.noncontextual.playerecho.army.SquadTemplates;

import io.github.noncontextual.playerecho.platform.CommandResult;

import io.github.noncontextual.playerecho.ui.PanelCell.Tone;
import net.minecraft.ChatFormatting;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class StrikeTemplatePage extends StrikePanel {
    StrikeTemplatePage(int id, Inventory inv, ServerPlayer viewer, int page) {
        super(id, inv, viewer, View.TEMPLATES, page);
        var templates = SquadTemplates.of(viewer.getUUID(), army.faction);
        templateDraft = ui()[0] < 0 || ui()[0] >= templates.size();
        editingTemplate = templateDraft ? SquadTemplates.freshName(viewer.getUUID(), army.faction) : templates.get(ui()[0]).name();
    }

    private final String editingTemplate;
    private boolean templateDraft;

    static void clearPageState() { TPL_UI.clear(); }

    @Override
    boolean goBack() {
        openTemplateList(viewer);
        return true;
    }

    @Override
    boolean clickPage(int slot, Control c, PanelClick.Click click) {
        if (c == Control.TPL_EDIT) {
            SquadTemplates.Template t = selected();
            if (templateDraft || t == null) { LeaderNotify.actionBar(viewer, "这个模板还没保存，不用删除"); return false; }
            if (!deleteArmed()) {
                ui()[2] = viewer.level().getServer().getTickCount();
                LeaderNotify.actionBar(viewer, "再点一次删除「" + t.name() + "」（" + DELETE_WINDOW / 20 + " 秒内）");
                return false;
            }
        }
        if (c != Control.IDLEFILL && c != Control.TPL_PICK) {
            var existing = SquadTemplates.find(viewer.getUUID(), army.faction, editingTemplate);
            if (templateDraft ? existing != null : existing == null) {
                LeaderNotify.actionBar(viewer, "模板已变化，请返回列表重新选择");
                return false;
            }
        }
        if (c == Control.TPL_POSITION && click.right()) {
            var person = person(groupIndex(c, slot));
            var row = person == null || selected() == null ? null : selected().account(person.id());
            var bot = row == null ? null : Players.bot(viewer.getUUID(), row.value().bot());
            if (bot == null || bot.nick() != null) return choosePositionBot(person);
        }
        LeaderDispatcher.Action a = action(c, slot, click);
        if (a == null) {
            if (preset < 0 && (c == Control.TPL_SOLDIERS || c == Control.TPL_GENERALS || c == Control.TPL_COMMANDERS || c == Control.TPL_WRAITHS || c == Control.TPL_RANK || c == Control.TPL_POSITION))
                LeaderNotify.actionBar(viewer, "请增加人数，模板合计至少 1 名");
            return false;
        }
        CommandResult r = LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(viewer), a);
        notifyResult(c, r);
        if (r.ok()) {
            if (c == Control.TPL_EDIT) {
                openTemplateList(viewer);
                return true;
            }
            if (c == Control.TPL_SOLDIERS || c == Control.TPL_GENERALS || c == Control.TPL_COMMANDERS || c == Control.TPL_WRAITHS || c == Control.TPL_RANK || c == Control.TPL_POSITION) {
                selectEditedTemplate();
            }
        }
        return false;
    }

    /** 这一格这一下要发的动作（立即生效的格：主面板小开关、编辑模板）；不发动作的格为 null */
    @Override
    LeaderDispatcher.Action action(Control c, int slot, PanelClick.Click click) {
        int step = click.step();
        String f = army.faction;
        return switch (c) {
            case TPL_SOLDIERS, TPL_GENERALS, TPL_COMMANDERS, TPL_WRAITHS, TPL_RANK -> {
                SquadTemplates.Template t = selected();
                var k = rankOf(c, slot);
                if (t == null || k == null) yield null;
                var row = familyRow(t, k);
                int n = count(row, army, true, step);
                yield n == row.count() ? null : tplSet(t.update(row.count(n)));
            }
            case TPL_POSITION -> {
                SquadTemplates.Template t = selected();
                SquadPersons.Person pp = person(groupIndex(c, slot));
                if (t == null || pp == null) yield null;
                var row = Position.editRow(t.positions(), Positions.named(pp.id()).count(0));
                yield tplSet(t.update(row.count(count(row, army, true, step))));
            }
            case TPL_EDIT -> {
                SquadTemplates.Template t = selected();
                yield templateDraft || t == null ? null : LeaderDispatcher.Action.of(f, "template", "delete", t.name());
            }
            default -> super.action(c, slot, click);
        };
    }

    @Override
    void renderPage() {
        boolean idle = army.idlefill;
        put(slot(TPL_L, Control.IDLEFILL), cell(Items.HOPPER, "闲散 Bot 补缺", idle ? ChatFormatting.GREEN : ChatFormatting.DARK_GRAY).glint(idle)
                .intro("闲着的通用 Bot 自动补进缺员的模板队"));
        SquadTemplates.Template t = selected();
        put(slot(TPL_L, Control.TPL_PICK), t == null ? cell(Items.MAP, "模板", ChatFormatting.GRAY) : cell(Items.FILLED_MAP, "模板", ChatFormatting.AQUA));
        Roster roster = Roster.of(army, viewer);
        for (var rank : roster.kinds()) {
            int n = t == null ? 0 : t.count(rank.family());
            put(TPL_RANK_ROW + rank.index(), cell(io.github.noncontextual.playerecho.army.PresetCatalog.unitIcon(viewer.level().getServer(), rank.bot()),
                    rank.label(), t == null ? ChatFormatting.DARK_GRAY : ChatFormatting.AQUA)
                    .count(Math.max(1, n)).glint(n > 0).kv("当前", String.valueOf(n), Tone.count(n)));
        }
        List<SquadPersons.Person> persons = SquadPersons.of(army.faction);
        for (int i = 0; i < 9; i++) {
            if (i >= persons.size()) break;
            SquadPersons.Person pp = persons.get(i);
            var row = t == null ? null : t.account(pp.id());
            String ref = row == null ? pp.spec().bot() : row.value().bot();
            var bot = Players.bot(viewer.getUUID(), ref);
            boolean fixed = bot != null && bot.nick() != null;
            put(TPL_POSITION_ROW + i, PanelHeads.cell(FactionTemplateCards.botIcon(viewer, ref),
                    FactionTemplateCards.botName(viewer, ref), row != null, ChatFormatting.GRAY)
                    .kv("模板", row == null ? "未加入" : row.count() + " 名", Tone.VALUE)
                    .kv("人物", fixed ? "全服唯一" : "按人数生成", Tone.VALUE));
        }
        int edit = slot(TPL_L, Control.TPL_EDIT);
        if (templateDraft || t == null) block(edit, "删除模板", "这个模板还没保存，不用删除");
        else if (!TemplateCommands.bound(army, viewer.getUUID(), t.name()).isEmpty()) block(edit, "删除模板", "模板仍绑定队伍");
        else put(edit, deleteArmed() ? cell(Items.TNT, "再点一次删除", ChatFormatting.YELLOW).kv("当前", t.name(), Tone.VALUE).kv("有效", DELETE_WINDOW / 20 + " 秒", Tone.VALUE)
                : cell(Items.BARRIER, "删除模板", ChatFormatting.GOLD));
    }
    /** 模板编制写进格的键值段（兵种名与顺序按这个阵营）：all = 每个兵种一行（roster 顺序）加序号，否则只写不为 0 的（生成顺序）；人物一人一行 */
    static PanelCell templateKv(PanelCell c, String faction, SquadTemplates.Template t, int index, int of, boolean all) {
        for (String k : all ? io.github.noncontextual.playerecho.army.Squad.families(faction) : SquadTemplates.spawnOrder(faction))
            if (all || t.count(k) > 0) c.kv(io.github.noncontextual.playerecho.army.Squad.familyLabel(k), String.valueOf(t.count(k)), Tone.count(t.count(k)));
        for (var row : t.positions()) if (row.aux() != null && row.field() > 0) c.kv("人物", SquadTemplates.personName(row.aux()) + " × " + row.count(), Tone.VALUE);
        if (all) c.kv("序号", index + "/" + of, Tone.VALUE);
        return c;
    }

    /** 模板里这个兵种家族的那一行（换过领袖时旧 Bot 的行照样认）；没有则按此刻的 Bot 新开一行 */
    private static Position familyRow(SquadTemplates.Template t, Roster.Kind k) {
        for (var row : t.positions())
            if (!row.leads() && row.aux() == null && k.family().equals(io.github.noncontextual.playerecho.army.Squad.family(row.bot()))) return row;
        return Position.editRow(t.positions(), Position.bot(k.bot(), 0));
    }

    public static void openTemplateList(ServerPlayer p) {
        List<LeaderChoices.Choice> choices = new ArrayList<>();
        var templates = SquadTemplates.of(p.getUUID(), faction(p));
        for (int i = 0; i < SquadTemplates.MAX_PER; i++) {
            var t = i < templates.size() ? templates.get(i) : null;
            ItemStack icon = t == null ? cell(Items.PAPER, "空模板", ChatFormatting.GRAY).left("新建模板").build()
                    : templateKv(cell(Items.FILLED_MAP, t.name(), ChatFormatting.AQUA).left("编辑这个模板").kv("合计", t.total() + " 名", Tone.count(t.total())),
                    faction(p), t, i + 1, templates.size(), false).build();
            choices.add(new LeaderChoices.Choice(icon, () -> {
                var current = SquadTemplates.of(p.getUUID(), faction(p));
                int index = t == null ? -1 : current.indexOf(SquadTemplates.find(p.getUUID(), faction(p), t.name()));
                if ((t != null && index < 0) || (t == null && current.size() >= SquadTemplates.MAX_PER)) {
                    LeaderNotify.actionBar(p, "模板列表已变化，请重新选择");
                    openTemplateList(p);
                    return;
                }
                ui(p.getUUID())[0] = index;
                ui(p.getUUID())[2] = Integer.MIN_VALUE / 2;
                open(p, View.TEMPLATES, 0);
            }));
        }
        LeaderChoices.paged(p, PanelTitle.TEMPLATES, choices, () -> SquadPanel.openAssign(p), null, List.of(), 0, PanelClick.ROWS);
    }

    static final int DELETE_WINDOW = 40;
    /** 每名玩家的模板面板显示状态（内存）：{选中的模板序号, 未用, 删除第一次点的 tick} */
    private static final java.util.Map<UUID, int[]> TPL_UI = new java.util.HashMap<>();

    private int[] ui() {
        return ui(viewer.getUUID());
    }

    private static int[] ui(UUID id) {
        return TPL_UI.computeIfAbsent(id, k -> new int[]{0, 0, Integer.MIN_VALUE / 2});
    }

    public SquadTemplates.Template selected() {
        return templateDraft ? new SquadTemplates.Template(editingTemplate, List.of())
                : SquadTemplates.find(viewer.getUUID(), army.faction, editingTemplate);
    }

    /** 人物格第 i 格的人物（编辑模板第 3 行一个人物一格）；没有为 null */
    SquadPersons.Person person(int i) {
        List<SquadPersons.Person> l = SquadPersons.of(army.faction);
        return i >= 0 && i < l.size() ? l.get(i) : null;
    }

    public boolean deleteArmed() {
        return viewer.level().getServer().getTickCount() - ui()[2] <= DELETE_WINDOW;
    }

    private LeaderDispatcher.Action tplSet(SquadTemplates.Template t) {
        var a = List.of("set", t.name(), io.github.noncontextual.playerecho.unit.Position.json(t.positions()).toString());
        return new LeaderDispatcher.Action(army.faction, "template", List.copyOf(a), null);
    }

    private void selectEditedTemplate() {
        templateDraft = false;
        ui()[0] = SquadTemplates.of(viewer.getUUID(), army.faction).indexOf(SquadTemplates.find(viewer.getUUID(), army.faction, editingTemplate));
    }

    private boolean choosePositionBot(SquadPersons.Person person) {
        SquadTemplates.Template template = selected();
        if (person == null || template == null) return false;
        Runnable back = () -> {
            select(viewer, army);
            open(viewer, View.TEMPLATES, 0);
        };
        BotPanel.pick(viewer, PanelPick.army(null, key -> {
                    var current = SquadTemplates.find(viewer.getUUID(), army.faction, editingTemplate);
                    if (templateDraft ? current != null : !template.equals(current)) {
                        LeaderNotify.actionBar(viewer, "模板已变化，请重新选择");
                        openTemplateList(viewer);
                        return;
                    }
            var row = Position.editRow(template.positions(), Positions.named(person.id())).choose(key);
            if (Players.bot(viewer.getUUID(), key).nick() != null) row = row.count(1);
            var result = LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(viewer), tplSet(template.update(row)));
                    notifyResult(Control.TPL_POSITION, result);
                    if (result.ok()) selectEditedTemplate();
                    back.run();
        }), back);
        return true;
    }
}
