package io.github.noncontextual.playerecho.ui;

import io.github.noncontextual.playerecho.unit.Position;
import io.github.noncontextual.playerecho.boss.SummonOutlook;
import io.github.noncontextual.playerecho.army.Players;
import io.github.noncontextual.playerecho.army.Positions;
import io.github.noncontextual.playerecho.army.Auxiliaries;
import io.github.noncontextual.playerecho.army.GenerationDraft;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderDispatcher;
import io.github.noncontextual.playerecho.army.LeaderNotify;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.army.Roster;
import io.github.noncontextual.playerecho.army.Squad;
import io.github.noncontextual.playerecho.army.SquadOps;
import io.github.noncontextual.playerecho.army.SquadPersons;
import io.github.noncontextual.playerecho.army.SquadTemplates;
import io.github.noncontextual.playerecho.army.Tokens;
import io.github.noncontextual.playerecho.deploy.PearlDeployment;
import io.github.noncontextual.playerecho.deploy.Staging;
import io.github.noncontextual.playerecho.deploy.StrikeSettings;
import io.github.noncontextual.playerecho.deploy.StrikeStore;
import io.github.noncontextual.playerecho.unit.UnitSpec;
import io.github.noncontextual.playerecho.kits.FactionDefs;
import io.github.noncontextual.playerecho.ui.PanelCell.Tone;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Items;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

public final class StrikeGenerationPage extends StrikePanel {
    StrikeGenerationPage(int id, Inventory inv, ServerPlayer viewer, int page) {
        super(id, inv, viewer, View.ARMY, page);
    }

    @Override
    boolean clickPage(int slot, Control c, PanelClick.Click click) {
        switch (c) {
            case AUXILIARIES -> { openAuxiliaries(sectionAt(slot)); return true; }
            case SOLDIERS, GENERALS, COMMANDERS, WRAITHS, RANK, POSITION -> {
                if (!click.right()) return false;
                var sec = sectionAt(slot);
                var settings = draft(sec);
                var rank = rankOf(c, slot);
                Position base = rank == null ? Positions.named(SquadPersons.of(sec.army().faction).get(groupIndex(c, slot)))
                        : Position.bot(rank.bot(), 1);
                var row = draftRow(settings, base);
                if (settings.fillScope >= 0 && !settings.positions.contains(row)) return false;
                Runnable back = () -> openView(viewer, View.ARMY);
                BotPanel.pick(viewer, PanelPick.army(row.value().bot(), ref -> {
                    var bot = Players.bot(viewer.getUUID(), ref);
                    Position.set(settings.positions, row.choose(ref).count(bot != null && bot.nick() != null ? 1 : Math.max(1, row.count())));
                    back.run();
                }), back, new BotPanel.Extra(Items.BOOK, PanelLore.tr("bot.reset"), null, () -> {
                    Position.set(settings.positions, row.choose(base.value().bot()));
                    back.run();
                }));
                return true;
            }
            case ADD_CARD -> {
                StrikeSettings d = draft(sectionAt(slot));
                if (d.cards().size() >= DevCards.MAX) {
                    LeaderNotify.actionBar(viewer, unavailable("本页最多 " + DevCards.MAX + " 张卡"));
                    return false;
                }
                StrikeCards.addCard(viewer, d, () -> openView(viewer, View.ARMY));
                return true;
            }
            case GEN_PRESET -> { generationPreset(sections.getFirst(), slot - GEN_PRESET_ROW + 1, click.right()); return false; }
            case GEN_PRESETS -> { openGenerationPresets(); return true; }
            case STAGE_RUN -> { return runGeneration(); }
            case REINFORCE -> {
                List<String> said = new ArrayList<>();
                for (Section sec : sections) {
                    String m = GenerationDraft.prepare(viewer, sec.army(), draft(sec), 0);
                    said.add(sections.size() == 1 ? m : sec.army().label() + "：" + m);
                }
                LeaderNotify.actionBar(viewer, String.join("；", said));
                return false;
            }
            case CLEAR_GENERATION -> {
                for (Section sec : sections) draft(sec).clearGeneration();
                LeaderNotify.actionBar(viewer, "已清空本次" + PanelClick.UNCONFIRMED);
                return false;
            }
            default -> { return false; }
        }
    }

    @Override
    boolean editDraft(Control c, PanelClick.Click click, int slot) {
        StrikeSettings d = draft(sectionAt(slot));
        int step = click.step();
        switch (c) {
            case SOLDIERS, GENERALS, COMMANDERS, WRAITHS, RANK -> {
                var r = rankOf(c, slot);
                if (r == null || click.right() && d.count(r.bot()) == 0) return false;
                var row = draftRow(d, Position.bot(r.bot(), 0));
                if (d.fillScope >= 0 && !d.positions.contains(row)) return false;
                if (click.right() && row.count() == 0) return false;
                d.adjust(row, count(row, sectionAt(slot).army(), false, step));
            }
            case CARD -> {
                List<String> cards = d.cards();
                int i = groupIndex(c, slot);
                if (i < 0 || i >= cards.size()) return false;
                String key = cards.get(i);
                if (!key.startsWith(StrikeSettings.TEMPLATE_PREFIX)) d.setBot(key, count(Position.bot(key, d.quantity(key)), sectionAt(slot).army(), false, step));
                else if (step < 0) d.selectTemplate(key.substring(StrikeSettings.TEMPLATE_PREFIX.length()), false);
                else {
                    LeaderNotify.actionBar(viewer, "每次召出一份阵营预设；右键移出本页");
                    return false;
                }
            }
            case POSITION -> {
                List<SquadPersons.Person> persons = SquadPersons.of(sectionAt(slot).army().faction);
                int i = groupIndex(c, slot);
                if (i < 0 || i >= persons.size()) return false;
                var base = Positions.named(persons.get(i));
                var row = draftRow(d, base.count(0));
                if (d.fillScope >= 0 && !d.positions.contains(row)) {
                    LeaderNotify.actionBar(viewer, GenerationDraft.unavailable(viewer, sectionAt(slot).army(), row));
                    return false;
                }
                var bot = Players.bot(viewer.getUUID(), row.value().bot());
                if (click.right() && (row.count() == 0 || bot == null || bot.nick() != null)) return false;
                int n = count(row, sectionAt(slot).army(), false, step);
                if (d.fillScope < 0 && n == 0 && row.value().bot().equals(base.value().bot())) d.toggle(row, false);
                else d.adjust(row, n);
            }
            default -> {
                return false;
            }
        }
        d.clamp();
        return true;
    }

    /** 每一段用自己的草稿执行，成功的自由新增设置写回该军的快捷生成。 */
    private boolean runGeneration() {
        var authorized = LeaderDispatcher.armies(LeaderDispatcher.Issuer.of(viewer));
        if (sections.stream().anyMatch(sec -> !authorized.contains(sec.army().faction))) {
            LeaderNotify.result(viewer, false, "需要所选军队的领袖信物");
            return false;
        }
        boolean changed = false;
        boolean attempted = false;
        for (Section sec : sections) {
            StrikeSettings input = draft(sec);
            if (sections.size() > 1 && input.fillScope < 0 && StrikeCards.requested(viewer, sec.army(), input) == 0) continue;
            attempted = true;
            var result = GenerationDraft.stage(viewer, sec.army(), input);
            LeaderNotify.result(viewer, result.changed() && result.saved(),
                    (sections.size() == 1 ? "" : sec.army().label() + "：") + result.text());
            changed |= result.changed();
            if (result.changed() && !result.saved()) break;
        }
        if (!attempted) LeaderNotify.result(viewer, false, "先设置本次生成数量");
        if (changed) openView(viewer, View.MAIN);
        return changed;
    }

    private void openGenerationPresets() {
        List<LeaderChoices.Choice> choices = new ArrayList<>();
        for (Section sec : sections)
            choices.add(new LeaderChoices.Choice(cell(Items.BOOK, armyName(sec.army()), ChatFormatting.AQUA).build(),
                    () -> openGenerationPresets(sec)));
        LeaderChoices.single(viewer, PanelTitle.GENERATION_ARMY, choices, () -> openView(viewer, View.ARMY), true);
    }

    private void openGenerationPresets(Section sec) {
        List<LeaderChoices.Choice> choices = new ArrayList<>();
        for (int slot = 1; slot <= PanelPresets.SLOTS; slot++) {
            int n = slot;
            choices.add(LeaderChoices.Choice.state(generationPresetButton(sec, n).kv("军队", sec.army().label(), Tone.VALUE).build(), (right, shift) -> {
                generationPreset(sec, n, right);
                openGenerationPresets(sec);
            }));
        }
        LeaderChoices.single(viewer, PanelTitle.GENERATION_PRESETS, choices, this::openGenerationPresets, true);
    }

    private void generationPreset(Section sec, int slot, boolean save) {
        String faction = sec.army().faction;
        if (!Tokens.carries(viewer, faction)) {
            LeaderNotify.result(viewer, false, "需要这支军队的领袖信物");
            return;
        }
        StrikeSettings input = draft(sec);
        if (save) {
            if (input.positions.stream().mapToInt(p -> p.count()).sum() == 0 && input.botTemplates.isEmpty()) {
                LeaderNotify.result(viewer, false, sec.army().label() + " 的生成页现在是 0 名，没有保存（先在这支军队的生成页加人再右键）");
                return;
            }
            boolean saved = PanelPresets.save(viewer.getUUID(), faction, GENERATION_PRESETS, slot, StrikeStore.generationJson(input));
            LeaderNotify.result(viewer, saved, saved ? "已保存生成预设 " + slot : "生成预设保存失败");
            return;
        }
        var preset = PanelPresets.read(viewer.getUUID(), faction, GENERATION_PRESETS, slot);
        if (preset == null) {
            LeaderNotify.result(viewer, false, "生成预设 " + slot + " 为空，右键保存本页数量和人物");
            return;
        }
        boolean wasFilling = input.fillScope >= 0;
        StrikeSettings loaded = StrikeStore.fromJson(preset);
        loaded.fillScope = -1;
        loaded.fillTargets.clear();
        input.copyGenerationFrom(loaded);
        input.selectedGenerationPreset = slot;
        LeaderNotify.result(viewer, true, "已载入生成预设 " + slot + (wasFilling ? "，已切回自由新增" : "") + PanelClick.UNCONFIRMED);
    }

    private PanelCell generationPresetButton(Section sec, int slot) {
        String title = "预设 " + slot;
        var preset = PanelPresets.read(viewer.getUUID(), sec.army().faction, GENERATION_PRESETS, slot);
        if (preset == null) return cell(Items.GRAY_DYE, title, ChatFormatting.GRAY).count(slot).unavailable("未保存").right("保存本页数量和人物");
        StrikeSettings input = draft(sec);
        boolean active = input.selectedGenerationPreset == slot && input.fillScope < 0 && preset.equals(StrikeStore.generationJson(input));
        StrikeSettings saved = StrikeStore.fromJson(preset);
        LeaderArmy army = sec.army();
        List<Component> members = new ArrayList<>();
        int total = StrikeCards.requested(viewer, army, saved);
        for (var row : saved.positions) {
            String label = FactionTemplateCards.botName(viewer, row.bot());
            members.add(PanelLore.stat(label, row.count() + " 名", Tone.VALUE.color));
        }
        PanelCell c = cell(Items.FILLED_MAP, (active ? "✔ " : "") + title, active ? ChatFormatting.GREEN : ChatFormatting.AQUA).count(slot).glint(active)
                .left("载入，自由新增").right("保存本页数量和人物").kv("已保存数量", total + " 名", Tone.count(total));
        for (Component m : members) c.kv(m);
        if (FactionDefs.personalArmy(army.faction)) StrikeCards.describeCards(viewer, c, saved);
        return c;
    }

    @Override
    void renderPage() {
        StrikeSettings s = StrikeDrafts.draftSettings(viewer);
        MinecraftServer server = viewer.level().getServer();
        // 各兵种人数在本页格上看得见；确认格写看不见的：合计、用途、先调入多少、现在的兵（R12、R17）
        var expected = new HashMap<LeaderArmy, Integer>();
        int regularRoom = BotSpawning.regularRoom();
        var named = new java.util.HashSet<String>();
        int requested = 0;
        for (Section sec : sections) {
            int namedRoom = BotSpawning.personalRoom(sec.army());
            var forecast = GenerationDraft.preview(viewer, sec.army(), draft(sec), regularRoom, namedRoom, named);
            regularRoom -= forecast.regular();
            namedRoom -= forecast.named();
            int squads = 0;
            for (String id : draft(sec).templates()) {
                var template = StrikeCards.devTemplate(viewer, id);
                if (template == null) continue;
                var preview = SummonOutlook.devPreview(viewer, sec.army(), template, regularRoom, namedRoom);
                regularRoom -= preview.regular();
                namedRoom -= preview.sharedNamed();
                squads += preview.total();
            }
            requested += forecast.total() + squads;
            expected.put(sec.army(), forecast.total() + squads);
        }
        PanelCell confirm = cell(Items.LIME_DYE, PanelFlow.generate(requested), ChatFormatting.GREEN);
        if (sections.size() == 1) {
            confirm.kv("去向", Staging.areaLabel(), Tone.VALUE)
                    .kv("模式", s.fillScope < 0 ? "自由新增" : s.fillScope == 0 ? "补齐全部模板队" : "补齐第 " + s.fillScope + " 队", Tone.VALUE);
            int transfers = GenerationDraft.availableTransfers(viewer, army, s);
            if (s.fillScope >= 0) confirm.kv("从未编队调入", transfers + " 名", Tone.count(transfers));
            long out = NullArmy.units().values().stream().filter(u -> !u.standalone() && LeaderArmy.ofUnit(u) == army && !u.command.held()).count();
            confirm.kv(PanelLore.row(countStat("现在待命", stagedCount(army), " 名"), countStat("投送中", PearlDeployment.inFlight(), " 名"), countStat("已出兵", out, " 名")));
        } else for (Section sec : sections) {
            // 几支军队：每支一行，各生成进自己的军队
            confirm.kv(PanelLore.row(PanelLore.stat(sec.army().label(), "生成 " + expected.get(sec.army()) + " 名", Tone.VALUE.color),
                    countStat("待命", stagedCount(sec.army()), " 名")));
        }
        for (Section sec : sections) {
            if (DevCards.of(sec)) {
                renderCards(sec, draft(sec), server);
                continue;
            }
            renderUnits(sec, draft(sec), server);
            int n = Auxiliaries.selected(draft(sec)).size();
            put(sec.base() + 8, cell(Items.PLAYER_HEAD, "外援", ChatFormatting.AQUA)
                    .kv("军队", armyName(sec.army()), Tone.VALUE).kv("已选", n + " 名", Tone.count(n)));
        }
        if (sections.size() == 1) {
            for (int i = 0; i < PanelPresets.SLOTS; i++) put(GEN_PRESET_ROW + i, generationPresetButton(sections.getFirst(), i + 1));
        } else put(GEN_PRESETS_CELL, cell(Items.BOOK, "生成预设", ChatFormatting.AQUA));
        put(slot(ARMY, Control.REINFORCE), reinforceButton(army, SquadOps.roster(army), 0));
        put(slot(ARMY, Control.CLEAR_GENERATION), cell(Items.BUCKET, "清空本次", ChatFormatting.YELLOW).intro("不改模板或已有 Bot"));
        put(PanelClick.CONFIRM, confirm);
    }

    private void openAuxiliaries(Section sec) {
        StrikeSettings settings = draft(sec);
        var selected = new java.util.LinkedHashSet<String>();
        for (UnitSpec spec : Auxiliaries.selected(settings)) selected.add(spec.placement().account());
        openAuxiliaries(sec, settings, selected, 0);
    }

    private void openAuxiliaries(Section sec, StrikeSettings settings, java.util.Set<String> selected, int page) {
        var people = new java.util.LinkedHashMap<String, List<UnitSpec>>();
        for (var spec : Auxiliaries.choices())
            if (Auxiliaries.visible(spec, sec.army().preset())) people.computeIfAbsent(spec.name().toLowerCase(java.util.Locale.ROOT), k -> new ArrayList<>()).add(spec);
        // 每个人当前显示的那一套；已选的先显示选中的
        var shown = new java.util.HashMap<String, Integer>();
        people.forEach((name, sets) -> {
            for (int i = 0; i < sets.size(); i++) if (selected.contains(sets.get(i).placement().account())) shown.put(name, i);
        });
        var choices = auxiliaryCells(sec, people, shown, selected);
        Runnable back = () -> openView(viewer, View.ARMY);
        LeaderChoices.paged(viewer, PanelTitle.AUXILIARIES, choices, back, LeaderChoices.ok(() -> {
            var before = Auxiliaries.selected(settings);
            for (var spec : before) {
                String id = spec.placement().account();
                if (!selected.contains(id)) settings.positions.removeIf(p -> id.equals(p.aux()));
            }
            for (String id : selected) {
                if (before.stream().noneMatch(spec -> id.equals(spec.placement().account())))
                    settings.toggle(Position.editRow(settings.positions, Positions.auxiliary(id.substring(UnitSpec.AUXILIARY_PREFIX.length()))), true);
            }
            back.run();
        }), List.of(), page, PanelClick.ROWS);
    }

    /** 一人一格：左键选或取消，右键换同一人的下一套 */
    private List<LeaderChoices.Choice> auxiliaryCells(Section sec, java.util.Map<String, List<UnitSpec>> people, java.util.Map<String, Integer> shown,
                                                      java.util.Set<String> selected) {
        List<LeaderChoices.Choice> out = new ArrayList<>();
        people.forEach((name, sets) -> {
            int at = shown.getOrDefault(name, 0);
            var spec = sets.get(at);
            var icon = PanelHeads.cell(FactionTemplateCards.botIcon(viewer, spec.bot()), spec.name(), false, ChatFormatting.AQUA)
                    .kv("军队", sec.army().label(), Tone.VALUE).left("切换招募选择");
            if (sets.size() > 1) icon.kv("套装", FactionTemplateCards.botName(viewer, spec.bot()) + "（" + (at + 1) + "/" + sets.size() + "）", Tone.VALUE).right("换下一套");
            out.add(LeaderChoices.Choice.editableTick(icon.build(), () -> selected.contains(spec.placement().account()), (right, shift) -> {
                if (!right || sets.size() == 1) {
                    Auxiliaries.toggle(selected, spec);
                    return;
                }
                var next = sets.get((at + 1) % sets.size());
                shown.put(name, (at + 1) % sets.size());
                if (selected.contains(spec.placement().account())) Auxiliaries.set(selected, next, true);
                if (viewer.containerMenu instanceof LeaderChoices menu) menu.refresh(auxiliaryCells(sec, people, shown, selected));
            }));
        });
        return out;
    }

    private static Position draftRow(StrikeSettings draft, Position base) {
        return Position.editRow(draft.positions, base);
    }

    private void renderUnits(Section sec, StrikeSettings s, MinecraftServer server) {
        LeaderArmy a = sec.army();
        Roster roster = Roster.of(a, viewer);
        for (var rank : roster.kinds()) {
            Position row = draftRow(s, Position.bot(rank.bot(), 0));
            boolean same = io.github.noncontextual.playerecho.kits.KitIds.botFamily(row.bot()).equals(io.github.noncontextual.playerecho.kits.KitIds.botFamily(rank.bot()));
            int n = same ? s.count(rank.bot()) : row.field();
            ChatFormatting color = rank.wraith() ? ChatFormatting.AQUA : rank.key().equals("general") ? ChatFormatting.GOLD : ChatFormatting.GRAY;
            put(generationRankCell(sec, rank), cell(io.github.noncontextual.playerecho.army.PresetCatalog.unitIcon(server, rank.bot()),
                    rank.label(), color).count(Math.max(1, n)).glint(n > 0)
                    .kv("人选", FactionTemplateCards.botName(viewer, Positions.effectiveRow(viewer.getUUID(), row).bot()), Tone.VALUE)
                    .intro("数量为零时右键更换 Bot"));
        }
        int base = positionBase(sec, roster.kinds().size());
        List<SquadPersons.Person> persons = SquadPersons.of(a.faction);
        for (int i = 0; i < Math.min(9, persons.size()); i++) {
            SquadPersons.Person pp = persons.get(i);
            var row = draftRow(s, Positions.named(pp).count(0));
            put(base + i, generationCard(row.value().bot(), row.count()));
        }
    }

    /** generation_1206 G5d：Dev 段的卡格（Bot × 数量、编成 × 1）与「添加卡」 */
    private void renderCards(Section sec, StrikeSettings s, MinecraftServer server) {
        List<String> cards = s.cards();
        for (int i = 0; i < Math.min(cards.size(), DevCards.MAX); i++) {
            String key = cards.get(i);
            PanelCell c;
            if (key.startsWith(StrikeSettings.TEMPLATE_PREFIX)) {
                var template = StrikeCards.devTemplate(viewer, key.substring(StrikeSettings.TEMPLATE_PREFIX.length()));
                if (template != null) template = template.effective(viewer.getUUID());
                c = template == null ? cell(Items.BARRIER, "已删除的阵营预设", ChatFormatting.GRAY)
                        : PanelCell.of(StrikeCards.squadIcon(viewer, template.squads().getFirst())).display().name(template.name(), ChatFormatting.LIGHT_PURPLE)
                                .kv("类别", "编成", Tone.VALUE)
                                .kv("人数", template.size() + " 名", Tone.VALUE);
            } else {
                int n = s.quantity(key);
                c = PanelCell.of(FactionTemplateCards.botIcon(viewer, key)).display()
                        .name(FactionTemplateCards.botName(viewer, key), ChatFormatting.AQUA).count(Math.max(1, n));
            }
            put(DevCards.cell(sec, i), c);
        }
        put(sec.base() + DevCards.ADD, cell(Items.WRITABLE_BOOK, "添加卡", ChatFormatting.AQUA).intro("从 Bot 目录或阵营预设加进本页")
                .kv("本页", cards.size() + " 张卡", Tone.count(cards.size())));
    }

    private PanelCell generationCard(String ref, int count) {
        var bot = Players.bot(viewer.getUUID(), ref);
        var card = PanelHeads.cell(FactionTemplateCards.botIcon(viewer, ref), FactionTemplateCards.botName(viewer, ref), count > 0, ChatFormatting.DARK_GRAY)
                .kv("生成数量", count + " 名", Tone.count(count));
        if (bot != null && bot.nick() == null)
            return card.left("+1").right(count == 0 ? "更换 Bot" : "-1，减至零后可换人");
        return card.right("更换 Bot");
    }

    /** 填入缺额格：说明按队一行「第 7 队 缺 4」，人物在别队一行 */
    static PanelCell reinforceButton(LeaderArmy army, SquadTemplates.Roster r, int scope) {
        PanelCell cell = cell(Items.BELL, "填入缺额", ChatFormatting.AQUA).intro("先调未编队，仍缺才生成")
                .kv("范围", scope > 0 ? SquadOps.label(scope) : "全部模板队", Tone.VALUE);
        List<PanelCell.Line> details = new ArrayList<>();
        int total = 0;
        for (Squad sq : army.squads) {
            if (!SquadOps.custom(sq) || (scope > 0 && sq.no != scope)) continue;
            int miss = SquadTemplates.vacancies(sq, r).size();
            for (var row : r.rows(sq)) {
                String id = row.aux();
                if (id == null) continue;
                Integer at = r.person.get(id);
                if (at != null && !Squad.isPool(at) && at != sq.no) details.add(PanelCell.Line.kv(SquadTemplates.personName(id), "在第 " + at + " 队", Tone.VALUE));
            }
            if (miss > 0) cell.kv(SquadOps.label(sq.no), "缺 " + miss + " 名", Tone.count(miss));
            total += miss;
        }
        return cell.count(Math.max(1, total)).rows(details);
    }

}
