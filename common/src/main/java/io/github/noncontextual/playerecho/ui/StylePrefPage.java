package io.github.noncontextual.playerecho.ui;

import com.google.gson.JsonElement;
import com.google.gson.JsonPrimitive;
import io.github.noncontextual.playerecho.brain.data.ResolvedProfile;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;

/**
 * pecho_ui_1214 §5 偏好页（嵌套草稿 = 本打法自己的 prefs 倍率）：内容区前 8 项是组（切到该组首张表），第 9 项情境按 pick 的命中顺序轮换各表，末项「全组」；
 * 随后 12 项候选，37–39 三列汇总。每张表 = 首个含它的层的基础权重 × 档案各层 mul / mulAt × 打法各层倍率（全组键与该表键），除以总和；
 * 零总量为「无可选项」，不补做法。自建时候选 L 循环 ×0、×0.5、×1、×2，R 进函数页（只开固定），写本页范围的键（全组 组.做法，
 * 单表 组.表.做法，见 ResolvedProfile.PrefKey），×1 即去掉该键；46 清最后点中候选在本范围的倍率。预览不抽样；share、个体倍数和运行条件可能改变实选。
 */
final class StylePrefPage extends PanelEditor<Map<String, Double>> {
    static final int CONTEXT = PanelClick.cell(8), FIRST = 9, PER_PAGE = 12, WEIGHT = 37, MUL = 38, RESULT = 39, INHERIT = 46;
    static final List<String> GROUPS = List.of("engage", "escape", "heal", "approach", "chase", "maceOpener", "idle", "idleFidget");
    private static final List<Item> ICONS = List.of(Items.IRON_SWORD, Items.FEATHER, Items.GOLDEN_APPLE, Items.LEATHER_BOOTS, Items.RABBIT_FOOT,
            Items.MACE, Items.CLOCK, Items.NOTE_BLOCK);
    private static final double[] CYCLE = {0, 0.5, 1, 2};

    /** 一个候选在当前表里的一行：layers = 打法各层（最上层在前）的倍率，只列 ≠ 1 的；全组时 base、result 为 NaN */
    private record Row(String candidate, double base, double archive, List<Map.Entry<String, Double>> layers, double result) {}

    private final StyleEditor.Chain chain;
    private int group, table;
    private String last;

    private StylePrefPage(int id, Inventory inv, ServerPlayer viewer, PanelDraft<Map<String, Double>> draft, StyleEditor.Chain chain,
                          int group, int table, int page, String last) {
        super(id, inv, viewer, draft, page);
        this.chain = chain;
        this.group = group;
        this.table = table;
        this.last = last;
    }

    /** table = 情境序号，等于表数时为全组 */
    static void open(ServerPlayer p, PanelDraft<Map<String, Double>> draft, StyleEditor.Chain chain, int group, int table, int page) {
        open(p, draft, chain, group, table, page, null);
    }

    private static void open(ServerPlayer p, PanelDraft<Map<String, Double>> draft, StyleEditor.Chain chain, int group, int table, int page, String last) {
        show(p, PanelTitle.page("style.prefs"), (id, inv) -> new StylePrefPage(id, inv, p, draft, chain, group, table, page, last));
    }

    private String g() {
        return GROUPS.get(group);
    }

    private List<ResolvedProfile.PrefTable> tables() {
        return chain.archive().prefTables(g());
    }

    private boolean whole() {
        return table == tables().size();
    }

    private ResolvedProfile.PrefTable current() {
        List<ResolvedProfile.PrefTable> all = tables();
        return whole() || all.isEmpty() ? null : all.get(Math.clamp(table, 0, all.size() - 1));
    }

    /** 本页范围里这个候选的偏好键 */
    private String key(String candidate) {
        ResolvedProfile.PrefTable t = current();
        return t == null ? g() + "." + candidate : g() + "." + t.hit() + "." + candidate;
    }

    private List<Row> rows() {
        String g = g();
        var layers = chain.prefLayers(draft.value());
        List<Row> out = new ArrayList<>();
        if (whole()) {
            for (String cand : chain.archive().prefCandidates(g)) {
                List<Map.Entry<String, Double>> by = new ArrayList<>();
                for (var l : layers) {
                    double m = l.getValue().getOrDefault(g + "." + cand, 1.0);
                    if (m != 1) by.add(Map.entry(l.getKey(), m));
                }
                out.add(new Row(cand, Double.NaN, 1, by, Double.NaN));
            }
            return out;
        }
        ResolvedProfile.PrefTable t = current();
        if (t == null) return out;
        t.base().forEach((cand, w) -> {
            double archive = t.mul().getOrDefault(cand, 1.0), r = w * archive;
            List<Map.Entry<String, Double>> by = new ArrayList<>();
            for (var l : layers) {
                double m = l.getValue().getOrDefault(g + "." + cand, 1.0) * l.getValue().getOrDefault(g + "." + t.hit() + "." + cand, 1.0);
                r *= m;
                if (m != 1) by.add(Map.entry(l.getKey(), m));
            }
            out.add(new Row(cand, w, archive, by, r));
        });
        return out;
    }

    static Component tableName(String hit) {
        if (hit.equals("w")) return PanelLore.tr("pref.default");
        return Component.literal(hit);
    }

    private Component scopeName() {
        ResolvedProfile.PrefTable t = current();
        return t == null ? PanelLore.tr("pref.group") : tableName(t.hit());
    }

    private boolean editable() {
        return !draft.readOnly();
    }

    @Override
    protected int pages() {
        return Math.max(1, (rows().size() + PER_PAGE - 1) / PER_PAGE);
    }

    @Override
    protected void content() {
        for (int i = 0; i < GROUPS.size(); i++) {
            PanelCell cell = PanelCell.of(ICONS.get(i)).name(PanelLore.tr("pref." + GROUPS.get(i)), ChatFormatting.AQUA);
            if (i == group) cell.mark(PanelLore.tr("edit.selected")).glint(true).kv(PanelLore.tr("pref.context"), scopeName(), PanelCell.Tone.VALUE);
            else cell.left(PanelLore.tr("hint.view", PanelLore.tr("pref." + GROUPS.get(i))));
            inv.setItem(PanelClick.cell(i), cell.build());
        }
        PanelCell context = PanelCell.of(Items.BOOK).name(PanelLore.tr("pref.context"), ChatFormatting.AQUA);
        List<ResolvedProfile.PrefTable> all = tables();
        for (int i = 0; i <= all.size(); i++)
            context.kv(Component.literal(i == table ? "▶ " : "  ").append(i == all.size() ? PanelLore.tr("pref.group") : tableName(all.get(i).hit())));
        if (!all.isEmpty()) context.left(PanelLore.tr("hint.next")).right(PanelLore.tr("hint.prev"));
        inv.setItem(CONTEXT, context.build());

        List<Row> rows = rows();
        boolean whole = whole();
        double sum = rows.stream().mapToDouble(Row::result).sum();
        PanelCell weight = PanelCell.of(Items.BOOK).name(PanelLore.tr("pref.weight"), ChatFormatting.AQUA),
                mul = PanelCell.of(Items.COMPARATOR).name(PanelLore.tr("pref.mul"), ChatFormatting.AQUA),
                result = PanelCell.of(Items.PUMPKIN_PIE).name(PanelLore.tr("pref.result"), ChatFormatting.AQUA).about(PanelLore.tr("pref.conditional"));
        if (whole) {
            weight.about(PanelLore.tr("styleb.whole"));
            result.about(PanelLore.tr("styleb.whole"));
        }
        boolean empty = rows.isEmpty() || !whole && !(sum > 0);
        if (empty) {
            inv.setItem(PanelClick.cell(FIRST), PanelCell.of(Items.PAPER).name(PanelLore.tr("pref.empty"), ChatFormatting.GRAY).build());
            result.about(PanelLore.tr("pref.empty"));
        }
        for (int i = 0; i < PER_PAGE && page * PER_PAGE + i < rows.size() && !empty; i++) {
            Row r = rows.get(page * PER_PAGE + i);
            Component layers = layers(r);
            PanelCell cell = PanelCell.of(Items.PAPER).name(Component.literal(r.candidate()), ChatFormatting.WHITE);
            if (!whole) cell.kv(PanelLore.tr("pref.weight"), Component.literal(StyleEditor.num(r.base())), PanelCell.Tone.VALUE);
            cell.kv(PanelLore.tr("pref.mul"), layers, PanelCell.Tone.VALUE);
            Component share = whole ? null : Component.literal(StyleEditor.num(100 * r.result() / sum) + "%");
            if (share != null) cell.kv(PanelLore.tr("pref.result"), share, PanelCell.Tone.VALUE);
            Double own = draft.value().get(key(r.candidate()));
            if (chain.preset() == null) cell.kv(PanelLore.tr("styleb.own"), Component.literal("×" + StyleEditor.num(own == null ? 1 : own)), PanelCell.Tone.VALUE);
            if (changed(r.candidate())) cell.mark(PanelLore.tr("edit.changed"));
            if (r.candidate().equals(last)) cell.glint(true);
            if (editable()) cell.left(Component.literal("×0 → ×0.5 → ×1 → ×2")).right(PanelLore.tr("hint.edit", PanelLore.tr("dist.title")));
            inv.setItem(PanelClick.cell(FIRST + i), cell.build());
            if (!whole) weight.kv(Component.literal(r.candidate()), Component.literal(StyleEditor.num(r.base())), PanelCell.Tone.VALUE);
            mul.kv(Component.literal(r.candidate()), layers, PanelCell.Tone.VALUE);
            if (share != null) result.kv(Component.literal(r.candidate()), share, PanelCell.Tone.VALUE);
        }
        inv.setItem(WEIGHT, weight.build());
        inv.setItem(MUL, mul.build());
        inv.setItem(RESULT, result.build());
        if (editable()) {
            PanelCell bucket = PanelCell.of(Items.WATER_BUCKET).name(PanelLore.tr("edit.inherit"), ChatFormatting.AQUA)
                    .kv(PanelLore.tr("pref.context"), scopeName(), PanelCell.Tone.VALUE);
            if (last != null) bucket.about(PanelLore.tr("style.last", last)).left(PanelLore.tr("hint.clear", last));
            inv.setItem(INHERIT, bucket.build());
        }
    }

    /** 档案 ×m、各层 ×m；全是 1 时为 ×1 */
    private Component layers(Row r) {
        MutableComponent out = Component.empty();
        boolean any = false;
        if (r.archive() != 1) {
            out.append(PanelLore.tr("style.root", "×" + StyleEditor.num(r.archive())));
            any = true;
        }
        for (var l : r.layers()) {
            if (any) out.append(" ");
            out.append(l.getKey() + " ×" + StyleEditor.num(l.getValue()));
            any = true;
        }
        return any ? out : Component.literal("×1");
    }

    /** 本层（自建草稿）对这个候选在本页范围写了倍率 */
    private boolean changed(String candidate) {
        return chain.preset() == null && draft.value().containsKey(key(candidate));
    }

    private Row rowAt(int slot) {
        List<Row> rows = rows();
        int at = PanelClick.index(slot), i = page * PER_PAGE + at - FIRST;
        return at >= FIRST && at < FIRST + PER_PAGE && i < rows.size() ? rows.get(i) : null;
    }

    @Override
    protected PanelClick.Kind contentKind(int slot) {
        int at = PanelClick.index(slot);
        if (at >= 0 && at < GROUPS.size()) return at == group ? null : PanelClick.Kind.OPTION;
        if (slot == CONTEXT) return tables().isEmpty() ? null : PanelClick.Kind.STATE;
        if (!editable()) return null;
        if (slot == INHERIT) return last != null && draft.value().containsKey(key(last)) ? PanelClick.Kind.ACTION : null;
        return rowAt(slot) != null ? PanelClick.Kind.EDITABLE : null;
    }

    @Override
    protected boolean onContent(int slot, PanelClick.Click c) {
        int i = PanelClick.index(slot);
        if (i >= 0 && i < GROUPS.size()) {
            group = i;
            table = 0;
            last = null;
        } else if (slot == CONTEXT) {
            table = Math.floorMod(table + c.dir(), tables().size() + 1);
            last = null;
        } else if (slot == INHERIT) {
            put(key(last), 1);
            return false;
        } else {
            String cand = rowAt(slot).candidate();
            last = cand;
            if (c.right()) {
                function(cand);
                return true;
            }
            Double now = draft.value().get(key(cand));
            double at = now == null ? 1 : now, next = CYCLE[0];
            for (double x : CYCLE)
                if (x > at) {
                    next = x;
                    break;
                }
            put(key(cand), next);
            return false;
        }
        page = 0;
        return false;
    }

    /** ×1 即去掉该键 */
    private void put(String key, double x) {
        Map<String, Double> next = new TreeMap<>(draft.value());
        if (x == 1) next.remove(key);
        else next.put(key, x);
        draft.set(next);
    }

    /** R：只开固定值的函数页；53 回填时与起点相同且本层原本没写 = 不新增键 */
    private void function(String cand) {
        String key = key(cand);
        JsonElement start = DistForm.num(draft.value().getOrDefault(key, 1.0));
        Component label = PanelLore.tr("pref." + g()).append(" · ").append(scopeName()).append(" · " + cand);
        int g = group, t = table, at = page;
        DistPage.open(viewer, label, DistForm.Field.preference(), draft.child(m -> start, (m, v) -> {
            if (!m.containsKey(key) && v.equals(start) || !(v instanceof JsonPrimitive n && n.isNumber())) return m;
            Map<String, Double> next = new TreeMap<>(m);
            if (n.getAsDouble() == 1) next.remove(key);
            else next.put(key, n.getAsDouble());
            return next;
        }, () -> open(viewer, draft, chain, g, t, at, cand)));
    }

    @Override
    protected void reopen(int page) {
        open(viewer, draft, chain, group, table, page, last);
    }

    @Override
    protected List<Component> help() {
        return List.of(PanelLore.tr("pref." + g()), PanelLore.tr("hint.field", PanelLore.tr("pref.context"), scopeName()),
                PanelLore.tr("nav.page", page + 1, pages()), PanelLore.tr("pref.conditional"));
    }
}
