package io.github.noncontextual.playerecho.ui;

import io.github.noncontextual.playerecho.kits.Ref;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import io.github.noncontextual.playerecho.access.Perm;
import io.github.noncontextual.playerecho.army.BotEntries;
import io.github.noncontextual.playerecho.army.EntryStore;
import io.github.noncontextual.playerecho.army.LeaderNotify;
import io.github.noncontextual.playerecho.army.NameRules;
import io.github.noncontextual.playerecho.army.Players;
import io.github.noncontextual.playerecho.army.PresetCatalog;
import io.github.noncontextual.playerecho.army.SharePack;
import io.github.noncontextual.playerecho.army.SoloBots;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.kits.KitPacks;
import io.github.noncontextual.playerecho.kits.PresetDefs;
import io.github.noncontextual.playerecho.world.SkinCards;
import io.github.noncontextual.playerecho.world.SkinLibrary;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * pecho_ui_1214 §7、§7.1 Bot 各字段的摘要与选择页：昵称规则表（含自建名字池的权重）、皮肤表（含服务器本地签名皮肤）、现成组合。
 * 组合与名字池的权重都在 {@link WeightPage}（只读看表用 {@link WeightPage#view}）。Kit、打法、熟练度的选择与只读详情只经 {@link #choose} / {@link #show} 两处进入各自目录。
 */
final class BotFields {
    private BotFields() {}

    private static final int CANDIDATE_LINES = 8;

    // ---------------- 摘要 ----------------

    /** 列表卡：ref、昵称或规则、Kit、皮肤、打法、熟练度 */
    static void summary(ServerPlayer viewer, Players.Entries entries, PanelCell cell, String ref, BotEntries.Bot b) {
        var server = viewer.level().getServer();
        UUID owner = viewer.getUUID();
        number(cell, ref);
        if (b.nick() != null) cell.kv(PanelLore.tr("bot.nick"), Component.literal(b.nick()), PanelCell.Tone.VALUE).about(PanelLore.tr("bot.unique"));
        else cell.kv(PanelLore.tr("bot.identity"), ruleName(owner, Ref.id(b.namingRef())), PanelCell.Tone.VALUE).kv(PanelLore.tr("bot.rule_source"), ruleSource(entries, Ref.id(b.namingRef())), PanelCell.Tone.VALUE);
        if (accountSkin(b.skin())) cell.about(PanelLore.tr("bot.account_skin"));
        cell.kv(PanelLore.tr("home.kit.name"), value(server, owner, "kit", b.kit()), PanelCell.Tone.VALUE);
        cell.kv(PanelLore.tr("bot.skin"), value(server, owner, "skin", b.skin()), PanelCell.Tone.VALUE);
        cell.kv(PanelLore.tr("home.style.name"), name(owner, EntryStore.STYLES, b.styleRef().id()), PanelCell.Tone.VALUE);
        cell.kv(PanelLore.tr("home.proficiency.name"), name(owner, EntryStore.PROFICIENCIES, b.proficiencyRef().id()), PanelCell.Tone.VALUE);
    }

    /** 13 / 15 的详情：固定 = 名字和 ref；组合 = 候选数、最高权项与前几行候选 */
    static void describe(MinecraftServer server, UUID owner, PanelCell cell, String field, JsonElement value) {
        var rows = PresetDefs.candidates(field, value);
        if (value.isJsonPrimitive()) {
            cell.kv(PanelLore.tr(field.equals("kit") ? "home.kit.name" : "bot.skin"), label(server, owner, field, value.getAsString()), PanelCell.Tone.VALUE);
        } else if (PresetDefs.pool(field, value)) {
            cell.kv(PanelLore.tr("bot.skin_pool.title"), value(server, owner, field, value), PanelCell.Tone.VALUE);
            for (int i = 0; i < Math.min(rows.size(), CANDIDATE_LINES); i++) cell.about(label(server, owner, field, rows.get(i).key().id()));
        } else {
            cell.kv(PanelLore.tr("choice.title"), value(server, owner, field, value), PanelCell.Tone.VALUE);
            for (int i = 0; i < Math.min(rows.size(), CANDIDATE_LINES); i++)
                cell.about(PanelLore.tr("bot.weighted", label(server, owner, field, rows.get(i).key().id()), weight(rows.get(i).weight())));
        }
        if (field.equals("skin") && rows.stream().anyMatch(c -> local(c.key().id()))) cell.about(PanelLore.tr("bot.local_only"));
    }

    private static Component value(MinecraftServer server, UUID owner, String field, JsonElement value) {
        if (value.isJsonPrimitive()) return label(server, owner, field, value.getAsString());
        var rows = PresetDefs.candidates(field, value);
        if (PresetDefs.pool(field, value)) return PanelLore.tr("bot.skin_pool", rows.size());
        var top = rows.stream().max(Comparator.comparingDouble(PresetDefs.Candidate::weight)).orElseThrow();
        return PanelLore.tr("bot.candidates", rows.size(), label(server, owner, field, top.key().id()));
    }

    private static Component label(MinecraftServer server, UUID owner, String field, String ref) {
        return field.equals("kit") ? Component.literal(kitName(server, owner, ref)) : skinName(owner, ref);
    }

    static String weight(double w) {
        return w == Math.rint(w) ? Long.toString((long) w) : Double.toString(w);
    }

    static void style(Players.Entries entries, UUID owner, PanelCell cell, String ref) {
        cell.kv(PanelLore.tr("home.style.name"), name(owner, EntryStore.STYLES, ref), PanelCell.Tone.VALUE);
        var custom = entries.style(ref);
        if (custom != null) cell.kv(PanelLore.tr("style.base"), name(owner, EntryStore.STYLES, custom.base()), PanelCell.Tone.VALUE);
    }

    /** 熟练度对玩家写 1–5 档，1 最强 */
    static void proficiency(Players.Entries entries, UUID owner, PanelCell cell, String ref) {
        cell.kv(PanelLore.tr("home.proficiency.name"), name(owner, EntryStore.PROFICIENCIES, ref), PanelCell.Tone.VALUE);
        var p = entries.proficiency(ref);
        if (p == null) return;
        JsonElement base = p.base();
        cell.kv(PanelLore.tr("level.base"), base.isJsonPrimitive() ? PanelLore.tr("level.fixed", io.github.noncontextual.playerecho.army.Proficiencies.label(base.getAsDouble())) : PanelLore.tr("level.draw"), PanelCell.Tone.VALUE);
        if (p.all() != 0) cell.kv(PanelLore.tr("level.all"), Component.literal((p.all() > 0 ? "+" : "") + p.all()), PanelCell.Tone.VALUE);
    }

    /** 打法、熟练度、起名规则、皮肤的目录名（预设与本人自建）；认不出写去掉前缀的编号 */
    static Component name(UUID owner, EntryStore.Table<?> t, String ref) {
        for (var e : PresetCatalog.catalog(owner, t)) if (e.key().id().equals(ref)) return Component.literal(e.name());
        return Component.literal(plain(ref));
    }

    static String plain(String ref) {
        int no = PresetCatalog.customNo(ref);
        return no > 0 ? "自建 " + no : ref.startsWith(PresetCatalog.PRESET) ? ref.substring(ref.lastIndexOf(':') + 1) : ref;
    }

    /** 出处：自建的写编号（命令里写 custom:编号 要用），数据包的写包里的引用（名字是包里写的，可能和别的重名）；内置的为 null */
    static String origin(String ref) {
        if (ref == null || ref.startsWith(PresetCatalog.PRESET)) return null;
        return PresetCatalog.customNo(ref) > 0 ? plain(ref) : ref.indexOf(':') > 0 ? "数据包 " + ref : null;
    }

    static void number(PanelCell cell, String ref) {
        String origin = origin(ref);
        if (origin != null) cell.about(Component.literal(origin));
    }

    static Component ruleName(UUID owner, String ref) {
        return name(owner, EntryStore.RULES, ref);
    }

    static Component skinName(UUID owner, String ref) {
        return (PresetCatalog.PRESET + SoloBots.VANILLA).equals(ref) ? PanelLore.tr("bot.vanilla") : name(owner, EntryStore.SKINS, ref);
    }

    static String kitName(MinecraftServer server, UUID owner, String ref) {
        var kit = kit(server, owner, ref);
        return kit == null ? plain(ref) : kit.name();
    }

    static ItemStack kitIcon(MinecraftServer server, UUID owner, String ref) {
        var kit = kit(server, owner, ref);
        return kit == null ? new ItemStack(Items.CHEST) : kit.icon(server);
    }

    static Kits.Kit kit(MinecraftServer server, UUID owner, String ref) {
        return Kits.spawnKit(server, KitPacks.kitId(ref), owner);
    }

    /** 皮肤表里的本地贴图（只有装了模组的客户端看得到） */
    private static boolean local(String ref) {
        if (SkinLibrary.name(ref) != null) return true;
        if (!ref.startsWith(PresetCatalog.PRESET)) return false;
        var s = SkinCards.get().skin(ref.substring(PresetCatalog.PRESET.length()));
        return s != null && s.local() != null;
    }

    static Component skinKind(String ref) {
        if (ref.equals(PresetCatalog.PRESET + SoloBots.VANILLA)) return PanelLore.tr("bot.vanilla");
        if (PresetCatalog.customNo(ref) > 0) return PanelLore.tr("bot.skin_kind.signed");
        return PanelLore.tr(local(ref) ? "bot.skin_kind.local" : "bot.skin_kind.builtin");
    }

    /** 名字来源标签：原剧 / 自制（key_map_1217.md §7） */
    static Component ruleSource(Players.Entries entries, String naming) {
        return PanelLore.tr("bot.rule_source." + entries.ruleSource(naming));
    }

    /** 皮肤写 preset:account：穿同名正版账号的皮（说明由皮肤得出，不由起名规则得出） */
    static boolean accountSkin(JsonElement skin) {
        return skin != null && skin.isJsonPrimitive() && (PresetCatalog.PRESET + SoloBots.ACCOUNT).equals(skin.getAsString());
    }

    static Component ruleKind(NameRules.Rule rule) {
        return PanelLore.tr("bot.rule_kind." + switch (rule) {
            case NameRules.Chars c -> "chars";
            case NameRules.Letters l -> "letters";
            case NameRules.Pool p -> "pool";
            case NameRules.Smp s -> "smp";
        });
    }

    // ---------------- Kit、打法、熟练度目录的入口 ----------------

    /** 13 L、29 L、33 L：对应目录的选择模式 */
    static void choose(ServerPlayer p, EntryStore.Table<?> t, PanelPick pick, Runnable back) {
        if (t == EntryStore.STYLES) StylePanel.pick(p, pick, back);
        else if (t == EntryStore.PROFICIENCIES) ProficiencyPanel.pick(p, pick, back);
        else KitPanel.pick(p, pick, back);
    }

    /** 29 R、33 R、只读详情 L：当前款的只读详情 */
    static void show(ServerPlayer p, EntryStore.Table<?> t, String ref, boolean army, Runnable back) {
        if (t == EntryStore.STYLES) StyleEditor.view(p, ref, false, back);
        else ProficiencyView.open(p, ref, back);
    }

    // ---------------- 规则表 ----------------

    /** §7.1 规则 0–44 L 设 naming（清 nick），自建名字池 R 调权重（改完即写，影响所有用它的 Bot）；47 铁砧填固定昵称，51 新建名字池（命名后设权重） */
    static final class Rules extends PanelList<PresetCatalog.Entry> {
        private final PanelDraft<BotEditor.Draft> draft;

        private Rules(int id, Inventory inv, ServerPlayer viewer, State state, PanelDraft<BotEditor.Draft> draft, Runnable back) {
            super(id, inv, viewer, state, null, back);
            this.draft = draft;
        }

        @Override protected List<PresetCatalog.Entry> rows() { return PresetCatalog.catalog(viewer.getUUID(), EntryStore.RULES); }

        @Override protected String ref(PresetCatalog.Entry e) { return e.key().id(); }

        @Override protected PanelCell card(PresetCatalog.Entry e) {
            var cell = PanelCell.of(Items.NAME_TAG).name(e.name(), ChatFormatting.AQUA);
            number(cell, e.key().id());
            var rule = Players.entries(viewer.getUUID()).rule(e.key().id());
            if (rule != null) cell.about(ruleKind(rule));
            String source = Players.entries(viewer.getUUID()).ruleSource(e.key().id());
            cell.kv(PanelLore.tr("bot.rule_source"), PanelLore.tr("bot.rule_source." + source), PanelCell.Tone.VALUE);
            if (NameRules.MADE.equals(source) && rule instanceof NameRules.Pool) cell.about(PanelLore.tr("bot.rule_source.made_pool"));
            if (pool(e) != null) cell.kv(PanelLore.tr("used.bot", EntryStore.usage(viewer.getUUID(), EntryStore.RULES, PresetCatalog.customNo(e.key().id())).bots()));
            if (e.key().id().equals(Ref.id(draft.value().bot().namingRef()))) cell.mark(PanelLore.tr("edit.selected")).glint(true);
            return cell;
        }

        /** 能调权重的自建名字池（names 是 categorical）的存档行；其余为 null */
        private JsonObject pool(PresetCatalog.Entry e) {
            int no = PresetCatalog.customNo(e.key().id());
            JsonObject row = no == 0 ? null : rule(viewer.getUUID(), no);
            return row != null && row.getAsJsonObject("rule").get("names") instanceof JsonObject names && names.has("dist") ? row : null;
        }

        @Override protected Component noun() { return PanelLore.tr("bot.identity"); }

        @Override protected void reopen(State state) { rules(viewer, draft, back, state); }

        @Override protected PanelClick.Kind manageKind(PresetCatalog.Entry e) { return pool(e) != null ? PanelClick.Kind.EDITABLE : PanelClick.Kind.OPTION; }

        @Override protected Component manageLeft(PresetCatalog.Entry e) { return PanelLore.tr("hint.select", noun()); }

        @Override protected Component manageRight(PresetCatalog.Entry e) { return pool(e) != null ? PanelLore.tr("botb.pool.edit") : null; }

        @Override protected boolean manage(PresetCatalog.Entry e, PanelClick.Click c) {
            if (c.right()) {
                JsonObject row = pool(e);
                if (row == null) return false;
                int no = PresetCatalog.customNo(e.key().id());
                UUID owner = viewer.getUUID();
                Runnable list = here();
                names(viewer, PanelDraft.edit(row, () -> rule(owner, no), v -> EntryStore.save(owner, EntryStore.RULES, no, v) ? null : PanelLore.tr("edit.failed").getString(),
                        null, list), list);
                return true;
            }
            draft.set(draft.value().with(BotEditor.naming(draft.value().bot(), e.key().id())));
            back.run();
            return true;
        }

        @Override protected void view(PresetCatalog.Entry e, Runnable back) { }

        @Override protected List<Component> help() { return List.of(PanelLore.tr("bot.help.rule")); }

        @Override protected PanelCell own(int slot) {
            if (slot == EXTRA) return PanelCell.of(Items.WRITABLE_BOOK).name(PanelLore.tr("bot.pool"), ChatFormatting.AQUA).about(PanelLore.tr("botb.pool.about"))
                    .left(PanelLore.tr("bot.pool"));
            if (slot != CREATE) return null;
            String nick = draft.value().bot().nick();
            var cell = PanelCell.of(Items.ANVIL).name(PanelLore.tr("bot.nick"), ChatFormatting.AQUA);
            if (nick != null) cell.mark(PanelLore.tr("edit.selected")).glint(true).kv(PanelLore.tr("bot.nick"), Component.literal(nick), PanelCell.Tone.VALUE);
            return cell.left(PanelLore.tr("bot.nick"));
        }

        @Override protected boolean onOwn(int slot, PanelClick.Click c) {
            if (slot == EXTRA) {
                Runnable list = here();
                UUID owner = viewer.getUUID();
                NameInputPanel.open(viewer, PanelLore.tr("bot.pool"), "", NameInputPanel.CATALOG_NAME, p -> p == viewer && Perm.op(viewer), name -> {
                    JsonObject names = new JsonObject(), rule = new JsonObject(), row = new JsonObject();
                    names.addProperty("dist", "categorical");
                    names.add("p", new JsonObject());
                    rule.addProperty("gen", "pool");
                    rule.add("names", names);
                    row.addProperty("name", name);
                    row.add("rule", rule);
                    names(viewer, PanelDraft.create(row, v -> EntryStore.create(owner, EntryStore.RULES, v) > 0 ? null : PanelLore.tr("edit.failed").getString(), list), list);
                }, list);
                return true;
            }
            BotEditor.nickInput(viewer, draft, back);
            return true;
        }
    }

    /** 自建起名规则行（{no,name,rule}）；没有为 null */
    private static JsonObject rule(UUID owner, int no) {
        for (var row : EntryStore.list(owner, EntryStore.RULES)) if (row.no() == no) return row.value();
        return null;
    }

    /** 名字池的权重页：确定后立即写这条规则（新建则此时才分配编号），取消或没改直接回 list */
    private static void names(ServerPlayer p, PanelDraft<JsonObject> rule, Runnable list) {
        WeightPage.open(p, WeightPage.names(), rule, r -> r.getAsJsonObject("rule").get("names"), (r, v) -> {
            JsonObject next = r.deepCopy();
            if (v != null) next.getAsJsonObject("rule").add("names", v);
            return next;
        }, null, () -> {
            if (!rule.dirty()) {
                list.run();
                return;
            }
            Component no = rule.save();
            if (no == null) return;
            LeaderNotify.actionBar(p, no);
            list.run();
        });
    }

    static void rules(ServerPlayer p, PanelDraft<BotEditor.Draft> draft, Runnable back) {
        rules(p, draft, back, PanelList.State.FIRST);
    }

    private static void rules(ServerPlayer p, PanelDraft<BotEditor.Draft> draft, Runnable back, PanelList.State state) {
        PanelMenu.show(p, PanelTitle.page("hint.select", PanelLore.tr("bot.identity")), (id, inv) -> new Rules(id, inv, p, state, draft, back));
    }

    // ---------------- 皮肤表 ----------------

    /** §7.1 皮肤 0–44 L 回填固定 ref（换掉整组与待入表的签名皮），47 服务器本地签名皮肤 */
    static final class Skins extends PanelList<PresetCatalog.Entry> {
        private final PanelDraft<BotEditor.Draft> draft;

        private Skins(int id, Inventory inv, ServerPlayer viewer, State state, PanelDraft<BotEditor.Draft> draft, Runnable back) {
            super(id, inv, viewer, state, null, back);
            this.draft = draft;
        }

        @Override protected List<PresetCatalog.Entry> rows() { return PresetCatalog.catalog(viewer.getUUID(), EntryStore.SKINS); }

        @Override protected String ref(PresetCatalog.Entry e) { return e.key().id(); }

        @Override protected PanelCell card(PresetCatalog.Entry e) {
            var cell = PanelCell.of(PanelHeads.skin(viewer.getUUID(), e.key().id())).display().hideTooltipParts().name(skinName(viewer.getUUID(), e.key().id()), ChatFormatting.AQUA)
                    .about(skinKind(e.key().id()));
            number(cell, e.key().id());
            if (local(e.key().id())) cell.about(PanelLore.tr("bot.local_only"));
            JsonElement skin = draft.value().bot().skin();
            if (draft.value().signed() == null && skin.isJsonPrimitive() && skin.getAsString().equals(e.key().id())) cell.mark(PanelLore.tr("edit.selected")).glint(true);
            return cell;
        }

        @Override protected Component noun() { return PanelLore.tr("bot.skin"); }

        @Override protected void reopen(State state) { skins(viewer, draft, back, state); }

        @Override protected PanelClick.Kind manageKind(PresetCatalog.Entry e) { return PanelClick.Kind.OPTION; }

        @Override protected Component manageLeft(PresetCatalog.Entry e) { return PanelLore.tr("hint.select", noun()); }

        @Override protected boolean manage(PresetCatalog.Entry e, PanelClick.Click c) {
            draft.set(new BotEditor.Draft(BotEditor.skin(draft.value().bot(), new com.google.gson.JsonPrimitive(e.key().id()))));
            back.run();
            return true;
        }

        @Override protected void view(PresetCatalog.Entry e, Runnable back) { }

        @Override protected List<Component> help() { return List.of(PanelLore.tr("bot.help.skin")); }

        @Override protected PanelCell own(int slot) {
            if (slot != CREATE) return null;
            var cell = PanelCell.of(Items.FILLED_MAP).name(PanelLore.tr("bot.local"), ChatFormatting.AQUA);
            if (draft.value().signed() != null) cell.mark(PanelLore.tr("edit.selected")).glint(true).kv(PanelLore.tr("bot.local"), Component.literal(draft.value().file()), PanelCell.Tone.VALUE);
            return cell.left(PanelLore.tr("bot.local"));
        }

        @Override protected boolean onOwn(int slot, PanelClick.Click c) {
            localSkins(viewer, draft, back, here());
            return true;
        }
    }

    static void skins(ServerPlayer p, PanelDraft<BotEditor.Draft> draft, Runnable back) {
        skins(p, draft, back, PanelList.State.FIRST);
    }

    private static void skins(ServerPlayer p, PanelDraft<BotEditor.Draft> draft, Runnable back, PanelList.State state) {
        PanelMenu.show(p, PanelTitle.page("hint.select", PanelLore.tr("bot.skin")), (id, inv) -> new Skins(id, inv, p, state, draft, back));
    }

    /** 服务器皮肤库：*.json 验签不过的灰显，选中只进草稿、保存 Bot 时才入 skins 表；*.png 选中即写 library: 引用 */
    private static void localSkins(ServerPlayer p, PanelDraft<BotEditor.Draft> draft, Runnable editor, Runnable back) {
        PanelOptions.open(p, PanelLore.tr("bot.local"), () -> {
            List<PanelOptions.Option> out = new ArrayList<>();
            for (var s : SharePack.serverSkins(p.level().getServer())) {
                String file = s.file().lastIndexOf('.') > 0 ? s.file().substring(0, s.file().lastIndexOf('.')) : s.file();
                PanelCell cell;
                Runnable pick;
                boolean selected = s.signed() != null && s.signed().equals(draft.value().signed());
                if (s.ref() != null && s.problem() == null) {
                    cell = PanelCell.of(PanelHeads.skin(p.getUUID(), s.ref())).display().hideTooltipParts().name(file, ChatFormatting.AQUA)
                            .about(PanelLore.tr("bot.local_only"));
                    JsonElement skin = draft.value().bot().skin();
                    selected = draft.value().signed() == null && skin.isJsonPrimitive() && skin.getAsString().equals(s.ref());
                    pick = () -> {
                        draft.set(new BotEditor.Draft(BotEditor.skin(draft.value().bot(), new com.google.gson.JsonPrimitive(s.ref()))));
                        editor.run();
                    };
                } else if (s.problem() == null) {
                    cell = PanelCell.of(PanelHeads.signed(s.signed())).display().hideTooltipParts().name(file, ChatFormatting.AQUA);
                    pick = () -> {
                        draft.set(new BotEditor.Draft(draft.value().bot(), s.signed().deepCopy(), file));
                        editor.run();
                    };
                } else {
                    String invalid = s.ref() != null || s.file().endsWith(SkinLibrary.PNG) ? "bot.invalid_png" : "bot.invalid_skin";
                    cell = PanelCell.of(Items.GRAY_STAINED_GLASS_PANE).name(file, ChatFormatting.GRAY).unavailable(PanelLore.tr(invalid))
                            .about(Component.literal(s.problem()));
                    pick = () -> {
                        LeaderNotify.actionBar(p, PanelLore.tr(invalid));
                        localSkins(p, draft, editor, back);
                    };
                }
                out.add(new PanelOptions.Option(s.file(), cell, selected, pick));
            }
            return out;
        }, List.of(PanelLore.tr("bot.help.skin")), false, back);
    }

    // ---------------- 现成组合 ----------------

    /** 同类型 Bot 定义里的一份组合：来源 ref、来源名与组合本身 */
    record Group(Ref key, String name, JsonObject value) {}

    private static List<Group> groups(UUID owner, String field) {
        var entries = Players.entries(owner);
        List<Group> out = new ArrayList<>();
        for (var e : PresetCatalog.catalog(owner, EntryStore.BOTS)) {
            var b = entries.bot(e.key().id());
            JsonElement v = b == null ? null : field.equals("kit") ? b.kit() : b.skin();
            if (v instanceof JsonObject group && out.stream().noneMatch(g -> g.value().equals(group))) out.add(new Group(e.key(), e.name(), group));
        }
        return out;
    }

    /** §7.1 组合 0–44 L 采用该组合（复制候选顺序与权重），R 只读权重表；47 从当前值开始编辑组合（确定回 Bot 详情，取消回本页） */
    static final class Groups extends PanelList<Group> {
        private final String field;
        private final PanelDraft<BotEditor.Draft> draft;

        private Groups(int id, Inventory inv, ServerPlayer viewer, State state, String field, PanelDraft<BotEditor.Draft> draft, Runnable back) {
            super(id, inv, viewer, state, null, back);
            this.field = field;
            this.draft = draft;
        }

        private JsonElement current() {
            var b = draft.value().bot();
            return field.equals("kit") ? b.kit() : b.skin();
        }

        /** 换整组：Kit 组合保留待入表的签名皮，皮肤组合把它丢掉 */
        private BotEditor.Draft put(BotEditor.Draft d, JsonElement value) {
            return field.equals("kit") ? d.with(BotEditor.kit(d.bot(), value)) : new BotEditor.Draft(BotEditor.skin(d.bot(), value));
        }

        @Override protected List<Group> rows() { return groups(viewer.getUUID(), field); }

        @Override protected String ref(Group g) { return g.key().id(); }

        @Override protected PanelCell card(Group g) {
            var server = viewer.level().getServer();
            var cell = PanelCell.of(icon(viewer, field, g.value())).display().hideTooltipParts().name(g.name(), ChatFormatting.AQUA);
            describe(server, viewer.getUUID(), cell, field, g.value());
            if (g.value().equals(current())) cell.mark(PanelLore.tr("edit.selected")).glint(true);
            return cell;
        }

        @Override protected Component noun() { return PanelLore.tr("bot.combos"); }

        @Override protected void reopen(State state) { groups(viewer, field, draft, back, state); }

        @Override protected Component manageLeft(Group g) { return PanelLore.tr("hint.select", noun()); }

        @Override protected Component manageRight(Group g) { return PanelLore.tr("choice.title"); }

        @Override protected boolean manage(Group g, PanelClick.Click c) {
            if (c.right()) {
                WeightPage.view(viewer, WeightPage.bot(field), g.value(), false, here());
                return true;
            }
            draft.set(put(draft.value(), g.value().deepCopy()));
            back.run();
            return true;
        }

        @Override protected void view(Group g, Runnable back) { }

        @Override protected List<Component> help() { return List.of(PanelLore.tr("bot.help.group")); }

        @Override protected PanelCell own(int slot) {
            if (slot != CREATE) return null;
            var cell = PanelCell.of(Items.WRITABLE_BOOK).name(PanelLore.tr("bot.group"), ChatFormatting.AQUA).about(PanelLore.tr("botb.group"));
            return weighted(field, current()) ? cell.left(PanelLore.tr("bot.group")) : cell.unavailable(PanelLore.tr("bot.skin_pool.fixed"));
        }

        @Override protected boolean onOwn(int slot, PanelClick.Click c) {
            if (!weighted(field, current())) return true;
            boolean[] done = {false};
            Runnable list = here();
            WeightPage.open(viewer, WeightPage.bot(field), draft, d -> field.equals("kit") ? d.bot().kit() : d.bot().skin(), (d, v) -> {
                done[0] = true;
                return v == null ? d : put(d, v);
            }, null, () -> (done[0] ? back : list).run());
            return true;
        }
    }

    /** 兵种皮肤池按身体 UUID 定一张、没有权重；权重页写回一律是组合（生成时随机），池不进权重页，免得存成组合 */
    static boolean weighted(String field, JsonElement value) {
        return !PresetDefs.pool(field, value);
    }

    static void groups(ServerPlayer p, String field, PanelDraft<BotEditor.Draft> draft, Runnable back) {
        groups(p, field, draft, back, PanelList.State.FIRST);
    }

    private static void groups(ServerPlayer p, String field, PanelDraft<BotEditor.Draft> draft, Runnable back, PanelList.State state) {
        PanelMenu.show(p, PanelTitle.page("bot.combos"), (id, inv) -> new Groups(id, inv, p, state, field, draft, back));
    }

    /** 组合或固定值的图标：kit 组用箱子，皮肤取最大权重第一项的头 */
    private static ItemStack icon(ServerPlayer viewer, String field, JsonElement value) {
        if (field.equals("kit")) return value.isJsonPrimitive() ? kitIcon(viewer.level().getServer(), viewer.getUUID(), value.getAsString()) : new ItemStack(Items.CHEST);
        var top = PresetDefs.candidates(field, value).stream().max(Comparator.comparingDouble(PresetDefs.Candidate::weight)).orElseThrow();
        return PanelHeads.skin(viewer.getUUID(), top.key().id());
    }
}
