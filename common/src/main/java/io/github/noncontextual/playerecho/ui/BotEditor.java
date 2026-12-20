package io.github.noncontextual.playerecho.ui;

import io.github.noncontextual.playerecho.kits.Ref;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import io.github.noncontextual.playerecho.access.Perm;
import io.github.noncontextual.playerecho.army.BotEntries;
import io.github.noncontextual.playerecho.army.EntryStore;
import io.github.noncontextual.playerecho.army.LeaderNotify;
import io.github.noncontextual.playerecho.army.Players;
import io.github.noncontextual.playerecho.army.PresetCatalog;
import io.github.noncontextual.playerecho.kits.KitFamilies;
import io.github.noncontextual.playerecho.kits.PlayerNames;
import io.github.noncontextual.playerecho.world.WorldState;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;
import java.util.function.Supplier;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * pecho_ui_1214 §7 Bot 详情：11 昵称规则、13 Kit、15 皮肤、29 打法、31 名字、33 熟练度，43 改名字，底行 E0（42 留空）。
 * 切任一项只动该项；选固定值替换整组；固定昵称与规则互斥。本地签名皮肤在草稿里暂存，保存时与 Bot 同一次写入（{@link EntryStore#saveBot}）。
 * 只读详情 L 看当前字段（组合的权重表、打法 / 熟练度的只读详情），R 与写入口不画。缺依赖的格用屏障写出路径，仍可更换。
 */
final class BotEditor extends PanelEditor<BotEditor.Draft> {
    static final int NAMING = 11, KIT = 13, SKIN = 15, STYLE = 29, LABEL = 31, PROFICIENCY = 33;

    /** signed 非 null = 待入表的本地签名皮肤（file 作皮肤行名），保存前 bot.skin 保持原值 */
    record Draft(BotEntries.Bot bot, JsonObject signed, String file) {
        Draft(BotEntries.Bot bot) { this(bot, null, null); }

        Draft with(BotEntries.Bot next) { return new Draft(next, signed, file); }
    }

    /** §7 固定昵称：与 BotEntries.Bot 的校验一致，已认可的人物名放行 */
    static final Function<String, String> NICK = text -> {
        String nick = text == null ? null : text.strip();
        return nick != null && (PlayerNames.encodable(nick) || KitFamilies.savedMemberName(nick.toLowerCase(Locale.ROOT))) ? nick : null;
    };

    private final boolean army;
    private final int no;
    private final Component title;
    private String missing;

    private BotEditor(int id, Inventory inv, ServerPlayer viewer, PanelDraft<Draft> draft, int page, boolean army, int no, Component title) {
        super(id, inv, viewer, draft, page);
        this.army = army;
        this.no = no;
        this.title = title;
    }

    private static void open(ServerPlayer p, PanelDraft<Draft> draft, int page, boolean army, int no, Component title) {
        show(p, title, (id, inv) -> new BotEditor(id, inv, p, draft, page, army, no, title));
    }

    /** 自建 Bot 的编辑页；45 / 保存 / 删除后回 back */
    static void edit(ServerPlayer p, int no, Runnable back) {
        String ref = PresetCatalog.CUSTOM + no;
        Supplier<Draft> reread = () -> {
            var b = Players.entries(p.getUUID()).bot(ref);
            return b == null ? null : new Draft(b);
        };
        Draft saved = reread.get();
        if (saved == null) {
            LeaderNotify.actionBar(p, PanelLore.tr("edit.stale"));
            back.run();
            return;
        }
        var draft = PanelDraft.edit(saved, reread, d -> write(p, no, d) > 0 ? null : PanelLore.tr("edit.failed").getString(),
                d -> EntryStore.delete(p.getUUID(), EntryStore.BOTS, no), back);
        open(p, draft, 0, false, no, PanelTitle.page("hint.edit", PanelLore.tr("home.bot.name")));
    }

    /** 新建草稿（从预设或复制来的六项开始）；取消不留条目、不耗编号，保存后回新条目所在页 */
    static void create(ServerPlayer p, BotEntries.Bot start, Runnable back) {
        int[] made = {0};
        var draft = PanelDraft.create(new Draft(start), d -> (made[0] = write(p, 0, d)) > 0 ? null : PanelLore.tr("edit.failed").getString(), back);
        draft.after(() -> BotPanel.openAt(p, PresetCatalog.CUSTOM + made[0]));
        open(p, draft, 0, false, 0, PanelTitle.page("bot.new"));
    }

    /** 只读详情；copy = 53 铁砧「复制为自建」（管理目录），army = 从信物面板的选择器进来 */
    static void view(ServerPlayer p, String ref, boolean copy, boolean army, Runnable back) {
        var b = Players.entries(p.getUUID()).bot(ref);
        if (b == null) {
            LeaderNotify.actionBar(p, PanelLore.tr("edit.stale"));
            back.run();
            return;
        }
        var draft = PanelDraft.<Draft>view(new Draft(b), copy ? (d, name) -> {
            create(p, named(d.bot(), name), back);
            return null;
        } : null, back);
        open(p, draft, 0, army, PresetCatalog.customNo(ref), PanelTitle.page("hint.view", PanelLore.tr("home.bot.name")));
    }

    /** 本地签名皮肤在本地列表里已验签，这里只和 Bot 一起写入 */
    private static int write(ServerPlayer p, int no, Draft d) {
        return EntryStore.saveBot(p.getUUID(), no, d.bot(), d.file(), d.signed());
    }

    // ---------------- 单项替换 ----------------

    static BotEntries.Bot named(BotEntries.Bot b, String name) {
        return new BotEntries.Bot(name, b.nick(), b.namingRef(), b.kit(), b.skin(), b.styleRef(), b.proficiencyRef(), b.traits());
    }

    static BotEntries.Bot nick(BotEntries.Bot b, String nick) {
        return new BotEntries.Bot(b.name(), nick, null, b.kit(), b.skin(), b.styleRef(), b.proficiencyRef(), b.traits());
    }

    static BotEntries.Bot naming(BotEntries.Bot b, String rule) {
        return new BotEntries.Bot(b.name(), null, new Ref(rule), b.kit(), b.skin(), b.styleRef(), b.proficiencyRef(), b.traits());
    }

    static BotEntries.Bot kit(BotEntries.Bot b, JsonElement kit) {
        return new BotEntries.Bot(b.name(), b.nick(), b.namingRef(), kit, b.skin(), b.styleRef(), b.proficiencyRef(), b.traits());
    }

    static BotEntries.Bot skin(BotEntries.Bot b, JsonElement skin) {
        return new BotEntries.Bot(b.name(), b.nick(), b.namingRef(), b.kit(), skin, b.styleRef(), b.proficiencyRef(), b.traits());
    }

    static BotEntries.Bot style(BotEntries.Bot b, String style) {
        return new BotEntries.Bot(b.name(), b.nick(), b.namingRef(), b.kit(), b.skin(), new Ref(style), b.proficiencyRef(), b.traits());
    }

    static BotEntries.Bot proficiency(BotEntries.Bot b, String proficiency) {
        return new BotEntries.Bot(b.name(), b.nick(), b.namingRef(), b.kit(), b.skin(), b.styleRef(), new Ref(proficiency), b.traits());
    }

    /** 11 R、规则页 47：铁砧填固定昵称（清掉规则） */
    static void nickInput(ServerPlayer p, PanelDraft<Draft> draft, Runnable back) {
        BotEntries.Bot b = draft.value().bot();
        NameInputPanel.open(p, PanelLore.tr("bot.nick"), b.nick() == null ? "" : b.nick(), NICK, q -> q == p && Perm.op(p), nick -> {
            draft.set(draft.value().with(nick(draft.value().bot(), nick)));
            back.run();
        }, back);
    }

    // ---------------- 渲染 ----------------

    private BotEntries.Bot bot() {
        return draft.value().bot();
    }

    private Runnable here() {
        int at = page;
        return () -> reopen(at);
    }

    private boolean lacks(String field) {
        return missing != null && missing.startsWith(field);
    }

    /** 缺依赖时屏障 + 路径，否则 icon */
    private PanelCell cell(String field, ItemStack icon, Component label) {
        if (!lacks(field)) return PanelCell.of(icon).display().hideTooltipParts().name(label, ChatFormatting.AQUA);
        return PanelCell.of(Items.BARRIER).name(label, ChatFormatting.GRAY).unavailable(PanelLore.tr("edit.missing", label, missing));
    }

    @Override protected void content() {
        var server = viewer.level().getServer();
        var owner = viewer.getUUID();
        var entries = Players.entries(owner);
        BotEntries.Bot b = bot();
        String prefix = EntryStore.BOTS.key() + "." + no + ".";
        String problem = EntryStore.problem(WorldState.players().read(owner), EntryStore.BOTS, no, b);
        missing = problem != null && problem.startsWith(prefix) ? problem.substring(prefix.length()) : problem;
        boolean edit = !draft.readOnly();

        Component identity = PanelLore.tr("bot.identity");
        var naming = cell("naming", new ItemStack(Items.NAME_TAG), identity);
        if (b.nick() != null) naming.kv(PanelLore.tr("bot.nick"), Component.literal(b.nick()), PanelCell.Tone.VALUE).about(PanelLore.tr("bot.unique"));
        else naming.kv(identity, BotFields.ruleName(owner, Ref.id(b.namingRef())), PanelCell.Tone.VALUE)
                .kv(PanelLore.tr("bot.rule_source"), BotFields.ruleSource(Players.entries(owner), Ref.id(b.namingRef())), PanelCell.Tone.VALUE);
        if (BotFields.accountSkin(b.skin())) naming.about(PanelLore.tr("bot.account_skin"));
        if (edit) naming.left(PanelLore.tr("hint.select", identity)).right(PanelLore.tr("bot.nick"));
        inv.setItem(NAMING, naming.build());

        Component kitLabel = PanelLore.tr("home.kit.name");
        var kit = cell("kit", b.kit().isJsonPrimitive() ? BotFields.kitIcon(server, owner, b.kit().getAsString()) : new ItemStack(Items.CHEST), kitLabel);
        BotFields.describe(server, owner, kit, "kit", b.kit());
        fieldHints(kit, kitLabel, b.kit());
        inv.setItem(KIT, kit.build());

        Component skinLabel = PanelLore.tr("bot.skin");
        JsonObject signed = draft.value().signed();
        var skin = cell("skin", signed != null ? PanelHeads.signed(signed) : PanelHeads.skin(owner, b.previewSkin()), skinLabel);
        if (signed != null) skin.mark(PanelLore.tr("edit.changed")).kv(PanelLore.tr("bot.local"), Component.literal(draft.value().file()), PanelCell.Tone.VALUE);
        else BotFields.describe(server, owner, skin, "skin", b.skin());
        fieldHints(skin, skinLabel, signed != null ? null : b.skin());
        inv.setItem(SKIN, skin.build());

        Component styleLabel = PanelLore.tr("home.style.name");
        var style = cell("style", new ItemStack(Items.IRON_SWORD), styleLabel);
        BotFields.style(entries, owner, style, b.styleRef().id());
        refHints(style, styleLabel);
        inv.setItem(STYLE, style.build());

        Component nameLabel = PanelLore.tr("bot.name");
        inv.setItem(LABEL, PanelCell.of(Items.BOOK).name(nameLabel, ChatFormatting.AQUA).kv(nameLabel, Component.literal(b.name()), PanelCell.Tone.VALUE)
                .about(PanelLore.tr("bot.name_about")).build());

        Component levelLabel = PanelLore.tr("home.proficiency.name");
        var level = cell("proficiency", new ItemStack(Items.EXPERIENCE_BOTTLE), levelLabel);
        BotFields.proficiency(entries, owner, level, b.proficiencyRef().id());
        refHints(level, levelLabel);
        inv.setItem(PROFICIENCY, level.build());
    }

    /** 13 / 15：编辑时 L 选固定值、R 现成组合；只读时组合可 L 看权重表 */
    private void fieldHints(PanelCell cell, Component label, JsonElement value) {
        if (!draft.readOnly()) cell.left(PanelLore.tr("hint.select", label)).right(PanelLore.tr("bot.combos"));
        else if (value != null && value.isJsonObject()) cell.left(PanelLore.tr("choice.title"));
    }

    private void refHints(PanelCell cell, Component label) {
        if (draft.readOnly()) cell.left(PanelLore.tr("hint.view", label));
        else cell.left(PanelLore.tr("hint.select", label)).right(PanelLore.tr("hint.view", label));
    }

    @Override protected PanelClick.Kind contentKind(int slot) {
        boolean edit = !draft.readOnly();
        return switch (slot) {
            case NAMING -> edit ? PanelClick.Kind.EDITABLE : PanelClick.Kind.INFO;
            case KIT -> edit ? PanelClick.Kind.EDITABLE : bot().kit().isJsonObject() ? PanelClick.Kind.ACTION : PanelClick.Kind.INFO;
            case SKIN -> edit ? PanelClick.Kind.EDITABLE : !bot().skin().isJsonPrimitive() ? PanelClick.Kind.ACTION : PanelClick.Kind.INFO;
            case STYLE, PROFICIENCY -> edit ? PanelClick.Kind.EDITABLE : PanelClick.Kind.ACTION;
            case LABEL -> PanelClick.Kind.INFO;
            default -> null;
        };
    }

    @Override protected boolean onContent(int slot, PanelClick.Click c) {
        Runnable back = here();
        BotEntries.Bot b = bot();
        if (slot == LABEL || slot == NAMING && draft.readOnly()) return false;
        if (draft.readOnly()) {
            switch (slot) {
                case KIT -> WeightPage.view(viewer, WeightPage.bot("kit"), b.kit(), army, back);
                case SKIN -> WeightPage.view(viewer, WeightPage.bot("skin"), b.skin(), army, back);
                case STYLE -> BotFields.show(viewer, EntryStore.STYLES, b.styleRef().id(), army, back);
                case PROFICIENCY -> BotFields.show(viewer, EntryStore.PROFICIENCIES, b.proficiencyRef().id(), army, back);
                default -> { return false; }
            }
            return true;
        }
        switch (slot) {
            case NAMING -> {
                if (c.right()) nickInput(viewer, draft, back);
                else BotFields.rules(viewer, draft, back);
            }
            case KIT -> {
                if (c.right()) BotFields.groups(viewer, "kit", draft, back);
                else BotFields.choose(viewer, EntryStore.KITS, PanelPick.admin(fixed(b.kit()), ref -> {
                    draft.set(draft.value().with(kit(bot(), new JsonPrimitive(ref))));
                    back.run();
                }), back);
            }
            case SKIN -> {
                if (c.right()) BotFields.groups(viewer, "skin", draft, back);
                else BotFields.skins(viewer, draft, back);
            }
            case STYLE -> {
                if (c.right()) BotFields.show(viewer, EntryStore.STYLES, b.styleRef().id(), false, back);
                else BotFields.choose(viewer, EntryStore.STYLES, PanelPick.admin(b.styleRef().id(), ref -> {
                    draft.set(draft.value().with(style(bot(), ref)));
                    back.run();
                }), back);
            }
            case PROFICIENCY -> {
                if (c.right()) BotFields.show(viewer, EntryStore.PROFICIENCIES, b.proficiencyRef().id(), false, back);
                else BotFields.choose(viewer, EntryStore.PROFICIENCIES, PanelPick.admin(b.proficiencyRef().id(), ref -> {
                    draft.set(draft.value().with(proficiency(bot(), ref)));
                    back.run();
                }), back);
            }
            default -> { return false; }
        }
        return true;
    }

    private static String fixed(JsonElement value) {
        return value.isJsonPrimitive() ? value.getAsString() : null;
    }

    @Override protected void reopen(int page) {
        open(viewer, draft, page, army, no, title);
    }

    @Override protected boolean armyBound() {
        return army;
    }

    @Override protected List<Component> help() {
        List<Component> out = new ArrayList<>(List.of(PanelLore.tr("bot.help.detail")));
        if (draft.kind == PanelDraft.Kind.EDIT) out.add(PanelLore.tr("used.row", EntryStore.usage(viewer.getUUID(), EntryStore.BOTS, no).positions()));
        if (missing != null) out.add(PanelLore.tr("edit.invalid", PanelLore.tr("home.bot.name")));
        return out;
    }

    @Override protected Component problem() {
        return missing == null ? null : PanelLore.tr("edit.missing", PanelLore.tr("home.bot.name"), missing);
    }

    @Override protected boolean hasName() { return true; }

    @Override protected String name() { return bot().name(); }

    @Override protected void name(String next) { draft.set(draft.value().with(named(bot(), next))); }

    @Override protected List<Component> deleteLore() {
        var usage = EntryStore.usage(viewer.getUUID(), EntryStore.BOTS, no);
        List<Component> out = new ArrayList<>(List.of(Component.literal(bot().name()), Component.literal(PresetCatalog.CUSTOM + no)));
        if (usage.bots() > 0) out.add(PanelLore.tr("used.bot", usage.bots()));
        if (usage.kits() > 0) out.add(PanelLore.tr("used.kit", usage.kits()));
        if (usage.positions() > 0) out.add(PanelLore.tr("used.row", usage.positions()));
        if (usage.derived() > 0) out.add(PanelLore.tr("used.derived", usage.derived()));
        if (usage.configs() > 0) out.add(PanelLore.tr("used.config", usage.configs()));
        if (usage.any()) out.add(PanelLore.tr("used.first", usage.first()));
        return out;
    }
}
