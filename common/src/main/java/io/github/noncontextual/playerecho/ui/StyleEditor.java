package io.github.noncontextual.playerecho.ui;

import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import io.github.noncontextual.playerecho.army.EntryStore;
import io.github.noncontextual.playerecho.army.Players;
import io.github.noncontextual.playerecho.army.PresetCatalog;
import io.github.noncontextual.playerecho.army.Styles;
import io.github.noncontextual.playerecho.brain.data.DistJson;
import io.github.noncontextual.playerecho.brain.data.ResolvedProfile;
import io.github.noncontextual.playerecho.world.WorldState;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * pecho_ui_1214 §5 打法详情：11 习惯、13 底打法、15 偏好、22 专属能力，底行 E0。自建写 {name,icon?,base,habits,prefs,actions}；
 * 预设只读，53 复制 = 以它为 base 的空差异。预览只沿 Styles.chain 展示同一条链，不抽样。actions 只读。
 */
final class StyleEditor extends PanelEditor<StyleEditor.Shown> {
    static final int HABITS = 11, BASE = 13, PREFS = 15, ACTIONS = 22;

    /** 打开的这条：ref 为完整引用（新建为 null）；own = 自建定义，预设为 null */
    record Shown(String ref, Styles.Style own) {
        Shown with(Styles.Style next) {
            return new Shown(ref, next);
        }
    }

    /**
     * 子页共用的链：top = 最上层的名字；preset = 打开的是预设时它自己（值从它取），否则最上层取草稿；below = 最上层之下各层（预设为空）；
     * archive = 根档案（解析一次）。断链时 below、archive 为 null
     */
    record Chain(String top, Styles.Resolved preset, List<Styles.Layer> below, ResolvedProfile archive) {
        static Chain of(UUID owner, Shown s) {
            if (s.own() == null) {
                Styles.Resolved preset = PresetCatalog.styles().get(s.ref());
                return new Chain(s.ref(), preset, List.of(), PresetCatalog.profile(preset.root()));
            }
            var entries = Players.entries(owner);
            var below = Styles.chain(s.own().base(), entries::style);
            return new Chain(s.ref() == null ? s.own().name() : s.ref(), null, below, below == null ? null : PresetCatalog.profile(below.getLast().preset().root()));
        }

        boolean broken() {
            return archive == null;
        }

        String root() {
            return preset != null ? preset.root() : below.getLast().preset().root();
        }

        /** 最上层之下这个习惯的值与来源（层 ref，都没写为档案） */
        Found inherited(String key) {
            for (Styles.Layer l : below) {
                Object v = l.custom() != null ? l.custom().habits().get(key) : l.preset().habits().get(key);
                if (v != null) return new Found(v, l.ref());
            }
            return new Found(archive().habit(key), root());
        }

        /** 各层偏好倍率，最上层在前（top 为最上层自己的表） */
        List<Map.Entry<String, Map<String, Double>>> prefLayers(Map<String, Double> top) {
            List<Map.Entry<String, Map<String, Double>>> out = new ArrayList<>(List.of(Map.entry(top(), preset != null ? preset.prefs() : top)));
            for (Styles.Layer l : below) out.add(Map.entry(l.ref(), l.custom() != null ? l.custom().prefs() : l.preset().prefs()));
            return out;
        }
    }

    record Found(Object value, String source) {}

    private final Chain chain;

    private StyleEditor(int id, Inventory inv, ServerPlayer viewer, PanelDraft<Shown> draft) {
        super(id, inv, viewer, draft, 0);
        this.chain = Chain.of(viewer.getUUID(), draft.value());
    }

    private static void open(ServerPlayer p, PanelDraft<Shown> draft) {
        show(p, PanelTitle.page(draft.readOnly() ? "hint.view" : "hint.edit", PanelLore.tr("home.style.name")), (id, inv) -> new StyleEditor(id, inv, p, draft));
    }

    /** 只读详情；copy = 53 可「复制为自建」（管理目录的 L），选择器的 R 不给 */
    static void view(ServerPlayer p, String ref, boolean copy, Runnable back) {
        Shown s = new Shown(ref, PresetCatalog.styles().containsKey(ref) ? null : Players.style(p.getUUID(), ref));
        if (s.own() == null && !PresetCatalog.styles().containsKey(ref)) {
            back.run();
            return;
        }
        open(p, PanelDraft.view(s, copy ? (v, name) -> {
            create(p, ref, name, back);
            return null;
        } : null, back));
    }

    /** 编辑已有自建（目录 R） */
    static void edit(ServerPlayer p, String ref, Runnable back) {
        UUID owner = p.getUUID();
        int no = PresetCatalog.customNo(ref);
        Styles.Style saved = no > 0 ? Players.entries(owner).style(ref) : null;
        if (saved == null) {
            back.run();
            return;
        }
        open(p, PanelDraft.edit(new Shown(ref, saved), () -> {
            Styles.Style now = Players.entries(owner).style(ref);
            return now == null ? null : new Shown(ref, now);
        }, v -> EntryStore.save(owner, EntryStore.STYLES, no, v.own()) ? null : failure(owner, no, v.own()),
                v -> EntryStore.delete(owner, EntryStore.STYLES, no), back));
    }

    /** 新建：以 base 为底的空差异，首次保存才分配编号 */
    static void create(ServerPlayer p, String base, String name, Runnable back) {
        UUID owner = p.getUUID();
        Styles.Style start = new Styles.Style(name, null, base, Map.of(), Map.of(), List.of());
        open(p, PanelDraft.create(new Shown(null, start), v -> EntryStore.create(owner, EntryStore.STYLES, v.own()) > 0 ? null : failure(owner, 0, v.own()), back));
    }

    private static String failure(UUID owner, int no, Styles.Style s) {
        String why = EntryStore.problem(WorldState.players().read(owner), EntryStore.STYLES, no, s);
        return why != null ? why : PanelLore.tr("edit.failed").getString();
    }

    private static String name(Shown s) {
        if (s.own() != null) return s.own().name();
        for (PresetCatalog.Entry e : PresetCatalog.presets(EntryStore.STYLES)) if (e.key().id().equals(s.ref())) return e.name();
        return s.ref();
    }

    private Styles.Style own() {
        return draft.value().own();
    }

    // ---------------- 内容 ----------------

    @Override
    protected void content() {
        if (chain.broken()) {
            inv.setItem(HABITS, PanelCell.of(Items.BARRIER).name(PanelLore.tr("style.base"), ChatFormatting.GOLD).unavailable(PanelLore.tr("style.broken")).build());
            return;
        }
        int fixed = 0, dist = 0;
        for (StyleHabitPage.Quick q : StyleHabitPage.QUICK) {
            if (StyleEditor.fixed(StyleHabitPage.current(chain, own() == null ? null : own().habits(), q.key()).value())) fixed++;
            else dist++;
        }
        int habitChanges = own() == null ? chain.preset().habits().size() : own().habits().size();
        inv.setItem(HABITS, PanelCell.of(Items.FEATHER).name(PanelLore.tr("style.habits"), ChatFormatting.AQUA)
                .kv(PanelLore.tr("style.fixed"), Component.literal(String.valueOf(fixed)), PanelCell.Tone.VALUE)
                .kv(PanelLore.tr("style.dist"), Component.literal(String.valueOf(dist)), PanelCell.Tone.VALUE)
                .about(PanelLore.tr("style.changes", habitChanges)).left(PanelLore.tr("hint.view", PanelLore.tr("style.habits"))).build());

        PanelCell base = PanelCell.of(Items.BOOK).name(PanelLore.tr("style.base"), ChatFormatting.AQUA);
        if (own() != null) {
            base.about(BotFields.name(viewer.getUUID(), EntryStore.STYLES, own().base()));
            for (Styles.Layer l : chain.below()) base.kv(PanelLore.tr("edit.source", BotFields.name(viewer.getUUID(), EntryStore.STYLES, l.ref())));
            base.left(PanelLore.tr("hint.view", PanelLore.tr("style.base")));
        }
        base.kv(PanelLore.tr("style.root", BotFields.name(viewer.getUUID(), EntryStore.STYLES, chain.root())));
        inv.setItem(BASE, base.build());

        Map<String, Double> prefs = own() == null ? chain.preset().prefs() : own().prefs();
        PanelCell pref = PanelCell.of(Items.COMPARATOR).name(PanelLore.tr("style.prefs"), ChatFormatting.AQUA)
                .about(PanelLore.tr("pref.weight")).about(PanelLore.tr("pref.mul")).about(PanelLore.tr("pref.result"))
                .kv(PanelLore.tr("style.changes", prefs.size()));
        prefs.forEach((k, x) -> pref.kv(Component.literal(k + " ×" + num(x))));
        inv.setItem(PREFS, pref.left(PanelLore.tr("hint.view", PanelLore.tr("style.prefs"))).build());

        List<String> actions = own() != null && !own().actions().isEmpty() ? own().actions() : resolvedActions();
        PanelCell act = PanelCell.of(Items.NETHER_STAR).name(PanelLore.tr("style.actions"), ChatFormatting.AQUA);
        if (actions.isEmpty()) act.about(PanelLore.tr("style.none"));
        for (String a : actions) act.kv(Component.literal(a));
        inv.setItem(ACTIONS, act.build());
    }

    /** 未自写 actions 时沿链继承的（空 = 继承，非空整体替换） */
    private List<String> resolvedActions() {
        if (chain.preset() != null) return chain.preset().actions();
        for (Styles.Layer l : chain.below()) {
            List<String> a = l.custom() != null ? l.custom().actions() : l.preset().actions();
            if (!a.isEmpty()) return a;
        }
        return List.of();
    }

    @Override
    protected PanelClick.Kind contentKind(int slot) {
        if (chain.broken()) return null;
        return switch (slot) {
            case HABITS, PREFS -> PanelClick.Kind.ENTRY;
            case BASE -> own() != null ? PanelClick.Kind.ENTRY : null;
            default -> null;
        };
    }

    @Override
    protected boolean onContent(int slot, PanelClick.Click c) {
        Runnable here = () -> reopen(page);
        switch (slot) {
            case HABITS -> StyleHabitPage.open(viewer, draft.child(s -> s.own() == null ? Map.of() : s.own().habits(),
                    (s, h) -> s.with(new Styles.Style(s.own().name(), s.own().icon(), s.own().base(), h, s.own().prefs(), s.own().actions())), here), chain, 0, null);
            case PREFS -> StylePrefPage.open(viewer, draft.child(s -> s.own() == null ? Map.of() : s.own().prefs(),
                    (s, x) -> s.with(new Styles.Style(s.own().name(), s.own().icon(), s.own().base(), s.own().habits(), x, s.own().actions())), here), chain, 0, 0, 0);
            case BASE -> view(viewer, own().base(), false, here);
            default -> {
                return false;
            }
        }
        return true;
    }

    @Override
    protected void reopen(int page) {
        open(viewer, draft);
    }

    // ---------------- E0 ----------------

    @Override
    protected boolean hasIcon() {
        return own() != null;
    }

    @Override
    protected ItemStack shownIcon() {
        return new ItemStack(PanelCatalog.icon(own() == null ? null : own().icon(), Items.IRON_SWORD));
    }

    @Override
    protected void icon(String iconId) {
        Styles.Style s = own();
        draft.set(draft.value().with(new Styles.Style(s.name(), iconId, s.base(), s.habits(), s.prefs(), s.actions())));
    }

    @Override
    protected boolean hasName() {
        return true;
    }

    @Override
    protected String name() {
        return name(draft.value());
    }

    @Override
    protected void name(String next) {
        Styles.Style s = own();
        draft.set(draft.value().with(new Styles.Style(next, s.icon(), s.base(), s.habits(), s.prefs(), s.actions())));
    }

    @Override
    protected List<Component> deleteLore() {
        return usage();
    }

    @Override
    protected List<Component> help() {
        List<Component> out = new ArrayList<>(List.of(Component.literal(name())));
        out.addAll(usage());
        return out;
    }

    /** §2.3 分桶的在用计数（只有已存自建有） */
    private List<Component> usage() {
        int no = PresetCatalog.customNo(draft.value().ref());
        if (no == 0) return List.of();
        EntryStore.Usage u = EntryStore.usage(viewer.getUUID(), EntryStore.STYLES, no);
        List<Component> out = new ArrayList<>(List.of(PanelLore.tr("used.bot", u.bots())));
        if (u.derived() > 0) out.add(PanelLore.tr("used.derived", u.derived()));
        if (u.configs() > 0) out.add(PanelLore.tr("used.config", u.configs()));
        if (u.first() != null) out.add(PanelLore.tr("used.first", u.first()));
        return out;
    }

    // ---------------- 显示值（子页共用） ----------------

    /** 固定值：数、类别名或 {value}；其余是分布 */
    static boolean fixed(Object v) {
        return v instanceof Double || v instanceof String || v instanceof JsonPrimitive
                || v instanceof JsonObject o && o.has("value") && o.get("value").isJsonPrimitive();
    }

    static Double number(Object v) {
        if (v instanceof Double d) return d;
        if (v instanceof JsonPrimitive p && p.isNumber()) return p.getAsDouble();
        if (v instanceof JsonObject o && o.get("value") instanceof JsonPrimitive p && p.isNumber()) return p.getAsDouble();
        return null;
    }

    static String label(Object v) {
        if (v instanceof String s) return s;
        if (v instanceof JsonPrimitive p && p.isString()) return p.getAsString();
        return null;
    }

    static String show(Object v) {
        if (v == null) return "—";
        if (v instanceof Double d) return num(d);
        if (v instanceof String s) return s;
        if (v instanceof JsonPrimitive p) return p.isNumber() ? num(p.getAsDouble()) : p.getAsString();
        if (v instanceof JsonObject o) {
            if (o.has("value")) return show(o.get("value"));
            if (o.has(DistJson.PER_UNIT)) return show(o.get(DistJson.PER_UNIT));
            JsonObject rest = o.deepCopy();
            String kind = rest.has("dist") ? rest.remove("dist").getAsString() + " " : "";
            String text = kind + rest;
            return text.length() > 60 ? text.substring(0, 57) + "..." : text;
        }
        return String.valueOf(v);
    }

    static String num(double d) {
        if (d == Math.rint(d) && Math.abs(d) < 1e15) return String.valueOf((long) d);
        return BigDecimal.valueOf(Math.round(d * 1e4) / 1e4).stripTrailingZeros().toPlainString();
    }
}
