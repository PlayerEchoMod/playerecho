package io.github.noncontextual.playerecho.ui;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import io.github.noncontextual.playerecho.access.Perm;
import io.github.noncontextual.playerecho.army.BotEntries;
import io.github.noncontextual.playerecho.army.EntryStore;
import io.github.noncontextual.playerecho.army.LeaderNotify;
import io.github.noncontextual.playerecho.army.Players;
import io.github.noncontextual.playerecho.army.PresetCatalog;
import io.github.noncontextual.playerecho.kits.KitRandom;
import io.github.noncontextual.playerecho.kits.PlayerNames;
import io.github.noncontextual.playerecho.kits.PresetDefs;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
import net.minecraft.ChatFormatting;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * pecho_ui_1214 §10 权重页：编辑一张带权候选表，53 只回填父草稿（{@link PanelDraft#child}），父页保存才写盘；父草稿只读则本页只读。
 * 0–44 候选按原序，堆数显示权重（正整数照数、小数向上取整、封顶 99），lore 列真值、占比、引用；L +1、R −1 到 0 为止、Shift ±10，点中记为最近项，0 不等于删除。
 * 46 有底时清差异跟随底、无底时恢复进入时的值；47 添加候选；51 空手移除最近项。收样本的种类在空格或 47 拿着物品点、或拖入，只抄注册 id，物品留在光标。
 * 数据形态各一个适配器：{@link #bot}（Bot 引用组合，保留重复行）、{@link #categorical}（DistJson categorical，同键合并加权）、{@link #names}（名字池）。
 */
final class WeightPage extends PanelEditor<List<WeightPage.Row>> {
    static final int PER_PAGE = 45, INHERIT = 46, ADD = 47, REMOVE = 51, LIMIT = 256;

    /** 一个候选：键是完整引用、类别名或名字 */
    record Row(String key, double weight) {}

    /** 候选种类：how 是 47 的添加方式；dict = 同键合并加权；sampler 非空 = 收背包样本（物品 → 键，null 不收），否则 47 走 adder 的列表或铁砧 */
    record Kind(Component noun, Component how, boolean dict, BiFunction<ServerPlayer, String, ItemStack> icon,
                BiFunction<ServerPlayer, String, Component> name, BiFunction<ServerPlayer, String, Component> problem,
                Function<Item, String> sampler, Adder adder) {}

    /** 选中一个键交给 add（add 自己回权重页），取消走 back */
    interface Adder {
        void open(ServerPlayer p, Consumer<String> add, Runnable back);
    }

    /** 一种数据形态：读成行、行写回原形态 */
    record Shape<V>(Function<V, List<Row>> rows, Function<List<Row>, V> value, Kind kind) {}

    /** 底层的值与 46 上写的原表来源；没有底传 null */
    record Base<V>(V value, Component source) {}

    private final Kind kind;
    private final List<Row> base;
    private final Component source;
    /** 从信物面板进来的只读表：每下点击复验信物 */
    private final boolean army;
    private int last;
    private boolean dragged;

    private WeightPage(int id, Inventory inv, ServerPlayer viewer, PanelDraft<List<Row>> draft, Kind kind, List<Row> base, Component source, boolean army, int page, int last) {
        super(id, inv, viewer, draft, page);
        this.kind = kind;
        this.base = base;
        this.source = source;
        this.army = army;
        this.last = last;
    }

    /**
     * 编辑父草稿里的一块：get 取原形态值（null = 跟随底），put 把回填值写进父草稿（null = 去掉覆盖、跟随底）；back 回父页，取消和确定都回这里。
     * 例：Bot 的 Kit 组合 open(p, bot("kit"), draft, d -> d.bot().kit(), (d, v) -> d.with(BotEditor.kit(d.bot(), v)), null, back)
     */
    static <P, V> void open(ServerPlayer p, Shape<V> shape, PanelDraft<P> parent, Function<P, V> get, BiFunction<P, V, P> put, Base<V> base, Runnable back) {
        List<Row> under = base == null || base.value() == null ? null : shape.rows().apply(base.value());
        PanelDraft<List<Row>> draft = parent.child(d -> {
            V v = get.apply(d);
            return v != null ? shape.rows().apply(v) : under == null ? List.of() : null;
        }, (d, rows) -> put.apply(d, rows == null ? null : shape.value().apply(rows)), back);
        open(p, draft, shape.kind(), under, base == null ? null : base.source(), false, 0, -1);
    }

    /** 只读看一张表（组合页 R、只读 Bot 详情 13 / 15 L）；army = 从信物面板的选择器进来 */
    static <V> void view(ServerPlayer p, Shape<V> shape, V value, boolean army, Runnable back) {
        open(p, PanelDraft.view(shape.rows().apply(value), null, back), shape.kind(), null, null, army, 0, -1);
    }

    private static void open(ServerPlayer p, PanelDraft<List<Row>> draft, Kind kind, List<Row> base, Component source, boolean army, int page, int last) {
        show(p, PanelTitle.page("choice.title"), (id, inv) -> new WeightPage(id, inv, p, draft, kind, base, source, army, page, last));
    }

    // ---------------- 适配器 ----------------

    /** Bot 的 kit / skin 字段（《协议》§2.1）：固定引用读成一行，写回一律是组合，重复行照留 */
    static Shape<JsonElement> bot(String field) {
        return new Shape<>(v -> PresetDefs.candidates(field, v).stream().map(c -> new Row(c.ref(), c.weight())).toList(),
                rows -> BotEntries.combo(field, rows.stream().map(r -> new PresetDefs.Candidate(r.key(), r.weight())).toList()),
                field.equals("kit") ? kits() : skins());
    }

    /** DistJson categorical {"dist":"categorical","p":{…}}；字符串读成只有一项 */
    static Shape<JsonElement> categorical(Kind kind) {
        return new Shape<>(v -> {
            if (v.isJsonPrimitive()) return List.of(new Row(v.getAsString(), 1));
            JsonObject p = v.getAsJsonObject().getAsJsonObject("p");
            return p.keySet().stream().map(k -> new Row(k, p.get(k).getAsDouble())).toList();
        }, rows -> {
            JsonObject p = new JsonObject(), o = new JsonObject();
            for (Row r : rows) p.addProperty(r.key(), r.weight() == Math.rint(r.weight()) ? (Number) (long) r.weight() : r.weight());
            o.addProperty("dist", "categorical");
            o.add("p", p);
            return o;
        }, kind);
    }

    /** 昵称规则 pool 的 names（{"gen":"pool","names":…} 里的 categorical） */
    static Shape<JsonElement> names() {
        return categorical(new Kind(PanelLore.tr("weight.names"), PanelLore.tr("weight.anvil"), true, (p, k) -> new ItemStack(Items.NAME_TAG),
                (p, k) -> Component.literal(k), (p, k) -> PlayerNames.encodable(k) ? null : PanelLore.tr("edit.invalid", k), null,
                (p, add, back) -> NameInputPanel.open(p, PanelLore.tr("choice.add"), "", s -> {
                    String n = s == null ? "" : s.strip();
                    return PlayerNames.encodable(n) ? n : null;
                }, q -> q == p && Perm.op(p), add, back)));
    }

    static Kind kits() {
        Component noun = PanelLore.tr("home.kit.name");
        return new Kind(noun, PanelLore.tr("weight.pick"), false, (p, ref) -> BotFields.kitIcon(p.level().getServer(), p.getUUID(), ref),
                (p, ref) -> Component.literal(BotFields.kitName(p.level().getServer(), p.getUUID(), ref)),
                (p, ref) -> BotFields.kit(p.level().getServer(), p.getUUID(), ref) == null ? PanelLore.tr("edit.missing", noun, ref) : null,
                null, (p, add, back) -> KitPanel.pick(p, PanelPick.admin(null, add), back));
    }

    static Kind skins() {
        Component noun = PanelLore.tr("bot.skin");
        return new Kind(noun, PanelLore.tr("weight.pick"), false, (p, ref) -> PanelHeads.skin(p.getUUID(), ref), (p, ref) -> BotFields.skinName(p.getUUID(), ref),
                (p, ref) -> Players.skin(p.getUUID(), ref) == null ? PanelLore.tr("edit.missing", noun, ref) : null, null,
                (p, add, back) -> PanelOptions.open(p, PanelLore.tr("hint.select", noun), () -> PresetCatalog.catalog(p.getUUID(), EntryStore.SKINS).stream()
                        .map(e -> new PanelOptions.Option(e.ref(), PanelCell.of(PanelHeads.skin(p.getUUID(), e.ref())).display().hideTooltipParts()
                                .name(BotFields.skinName(p.getUUID(), e.ref()), ChatFormatting.AQUA)
                                .kv(PanelLore.tr("bot.ref"), Component.literal(e.ref()), PanelCell.Tone.PLAIN), false, () -> add.accept(e.ref()))).toList(),
                        List.of(PanelLore.tr("weight.pick")), false, back));
    }

    /** 收背包样本的类别表：sampler 物品 → 键（null 不收），icon 键 → 展示物品 id */
    static Kind items(Component noun, Function<Item, String> sampler, Function<String, String> icon) {
        return new Kind(noun, PanelLore.tr("weight.sample"), true, (p, k) -> item(icon.apply(k)), (p, k) -> item(icon.apply(k)).getHoverName(),
                (p, k) -> item(icon.apply(k)).isEmpty() ? PanelLore.tr("edit.invalid", k) : null, sampler, null);
    }

    /** Kit 随机方案的类别表（KitRandom.CHOICES 的一个键） */
    static Kind plan(String key) {
        return items(PanelLore.tr("plan." + key.substring(key.lastIndexOf('.') + 1)), item -> KitRandom.label(key, item), label -> KitRandom.iconId(key, label));
    }

    private static ItemStack item(String id) {
        Identifier at = Identifier.tryParse(id);
        return at == null || !BuiltInRegistries.ITEM.containsKey(at) ? ItemStack.EMPTY : new ItemStack(BuiltInRegistries.ITEM.getValue(at));
    }

    // ---------------- 本页 ----------------

    /** 当前表：跟随底时是底 */
    private List<Row> rows() {
        return draft.value() != null ? draft.value() : base;
    }

    private static double total(List<Row> rows) {
        return rows.stream().mapToDouble(Row::weight).sum();
    }

    @Override
    protected int pages() {
        return Math.max(1, (rows().size() + PER_PAGE - 1) / PER_PAGE);
    }

    @Override
    protected void content() {
        List<Row> rows = rows();
        double total = total(rows);
        for (int i = 0; i < PER_PAGE && page * PER_PAGE + i < rows.size(); i++) inv.setItem(i, card(rows.get(page * PER_PAGE + i), page * PER_PAGE + i, total).build());
        if (draft.readOnly()) return;
        PanelCell bucket = PanelCell.of(Items.WATER_BUCKET).name(PanelLore.tr(base != null ? "edit.inherit" : "choice.inherit"), ChatFormatting.AQUA);
        if (draft.value() == null) bucket.mark(PanelLore.tr("edit.inherit"));
        if (source != null) bucket.kv(PanelLore.tr("weight.source"), source, PanelCell.Tone.VALUE);
        inv.setItem(INHERIT, bucket.left(PanelLore.tr(base != null ? "weight.clear" : "choice.inherit")).build());
        inv.setItem(ADD, PanelCell.of(Items.ANVIL).name(PanelLore.tr("choice.add"), ChatFormatting.AQUA)
                .kv(PanelLore.tr("weight.kind"), kind.noun(), PanelCell.Tone.VALUE).left(kind.how()).build());
        PanelCell shears = PanelCell.of(Items.SHEARS).name(PanelLore.tr("choice.remove"), ChatFormatting.AQUA);
        if (last >= 0 && last < rows.size()) shears.kv(PanelLore.tr("weight.recent"), kind.name().apply(viewer, rows.get(last).key()), PanelCell.Tone.VALUE).left(PanelLore.tr("weight.remove"));
        else shears.about(PanelLore.tr("weight.none"));
        inv.setItem(REMOVE, shears.build());
    }

    private PanelCell card(Row r, int at, double total) {
        boolean zero = r.weight() == 0;
        PanelCell cell = PanelCell.of(kind.icon().apply(viewer, r.key())).display().hideTooltipParts()
                .name(kind.name().apply(viewer, r.key()), zero ? ChatFormatting.GRAY : ChatFormatting.AQUA)
                .count(zero ? 1 : (int) Math.min(99, Math.ceil(r.weight())))
                .kv(PanelLore.tr("weight.order"), Component.literal("#" + (at + 1)), PanelCell.Tone.PLAIN)
                .kv(PanelLore.desc(PanelLore.tr("choice.weight", BotFields.weight(r.weight())), ChatFormatting.WHITE))
                .kv(PanelLore.tr("weight.share"), Component.literal(total > 0 ? String.format(Locale.ROOT, "%.1f%%", 100 * r.weight() / total) : "—"), PanelCell.Tone.VALUE)
                .kv(PanelLore.tr("bot.ref"), Component.literal(r.key()), PanelCell.Tone.PLAIN);
        if (zero) cell.about(PanelLore.tr("bot.zero"));
        if (at == last) cell.mark(PanelLore.tr("edit.selected")).glint(true);
        if (draft.readOnly()) return cell;
        return cell.left(Component.literal("+1")).right(PanelLore.tr("weight.minus")).shiftLeft(Component.literal("±10"));
    }

    @Override
    protected void draw() {
        super.draw();
        if (draft.readOnly()) return;
        PanelCell ok = PanelCell.of(Items.EMERALD).name(PanelLore.tr("nav.ok"), ChatFormatting.AQUA).about(PanelLore.tr("weight.target"));
        if (draft.dirty()) ok.mark(PanelLore.tr("edit.changed"));
        inv.setItem(SAVE, ok.left(PanelLore.tr("nav.ok")).build());
    }

    private boolean empty(int slot) {
        return slot < PER_PAGE && page * PER_PAGE + slot >= rows().size();
    }

    @Override
    protected PanelClick.Kind contentKind(int slot) {
        if (slot < PER_PAGE && !empty(slot)) return draft.readOnly() ? PanelClick.Kind.INFO : PanelClick.Kind.COUNT;
        if (draft.readOnly()) return null;
        if (slot < PER_PAGE) return kind.sampler() != null ? PanelClick.Kind.ACTION : null;
        return slot == INHERIT || slot == ADD || slot == REMOVE ? PanelClick.Kind.ACTION : null;
    }

    @Override
    protected boolean onContent(int slot, PanelClick.Click c) {
        if (draft.readOnly()) return false;
        if (slot < PER_PAGE) {
            if (empty(slot)) {
                sample(getCarried());
                return false;
            }
            int at = page * PER_PAGE + slot;
            Row r = rows().get(at);
            List<Row> next = new ArrayList<>(rows());
            next.set(at, new Row(r.key(), Math.max(0, Math.round((r.weight() + c.step()) * 1e9) / 1e9)));
            last = at;
            draft.set(List.copyOf(next));
            return false;
        }
        switch (slot) {
            case INHERIT -> {
                draft.set(base != null ? null : draft.origin());
                last = -1;
            }
            case ADD -> {
                if (kind.sampler() != null) {
                    sample(getCarried());
                    return false;
                }
                kind.adder().open(viewer, key -> {
                    add(key);
                    reopen(page);
                }, () -> reopen(page));
                return true;
            }
            case REMOVE -> {
                List<Row> rows = rows();
                if (!getCarried().isEmpty()) LeaderNotify.actionBar(viewer, PanelLore.tr("weight.empty_hand"));
                else if (last < 0 || last >= rows.size()) LeaderNotify.actionBar(viewer, PanelLore.tr("weight.none"));
                else {
                    List<Row> next = new ArrayList<>(rows);
                    next.remove(last);
                    last = -1;
                    draft.set(List.copyOf(next));
                }
            }
            default -> { }
        }
        return false;
    }

    /** 拿着的物品记成一个候选（只抄 id，不动光标上的物品） */
    private void sample(ItemStack held) {
        if (held.isEmpty()) {
            LeaderNotify.actionBar(viewer, PanelLore.tr("weight.hold"));
            return;
        }
        String key = kind.sampler().apply(held.getItem());
        if (key == null) LeaderNotify.actionBar(viewer, PanelLore.tr("weight.reject", held.getHoverName()));
        else add(key);
    }

    /** 追加一个候选；字典同键加 1，翻到它所在的页 */
    private void add(String key) {
        List<Row> next = new ArrayList<>(rows());
        int at = -1;
        if (kind.dict()) for (int i = 0; i < next.size() && at < 0; i++) if (next.get(i).key().equals(key)) at = i;
        if (at >= 0) {
            next.set(at, new Row(key, next.get(at).weight() + 1));
            LeaderNotify.actionBar(viewer, PanelLore.tr("weight.merged"));
        } else if (next.size() >= LIMIT) {
            LeaderNotify.actionBar(viewer, PanelLore.tr("weight.limit", LIMIT));
            return;
        } else {
            next.add(new Row(key, 1));
            at = next.size() - 1;
        }
        last = at;
        page = at / PER_PAGE;
        draft.set(List.copyOf(next));
    }

    @Override
    protected boolean pocket() {
        return kind.sampler() != null && !draft.readOnly();
    }

    /** 拖入空格也算取样；一次拖拽只取一次 */
    @Override
    protected boolean raw(int slot, int button, ClickType action) {
        if (!PanelClick.drag(action) || !pocket()) return false;
        int stage = AbstractContainerMenu.getQuickcraftHeader(button);
        if (stage == 0) dragged = false;
        else if (stage == 1 && !dragged && slot >= 0 && empty(slot) && Perm.op(viewer)) {
            dragged = true;
            sample(getCarried());
        }
        return true;
    }

    @Override
    protected Component problem() {
        List<Row> rows = draft.value();
        if (rows == null) return null;
        if (rows.isEmpty()) return PanelLore.tr("weight.empty");
        if (rows.size() > LIMIT) return PanelLore.tr("weight.limit", LIMIT);
        for (Row r : rows) {
            Component no = kind.problem().apply(viewer, r.key());
            if (no != null) return no;
        }
        return total(rows) > 0 ? null : PanelLore.tr("choice.zero");
    }

    @Override
    protected List<Component> help() {
        List<Component> out = new ArrayList<>();
        out.add(PanelLore.tr("choice.total", BotFields.weight(total(rows()))));
        if (draft.value() == null) out.add(PanelLore.tr("edit.inherit"));
        if (!draft.readOnly()) {
            Component no = problem();
            if (no != null) out.add(no);
            out.add(PanelLore.tr("weight.zero_kept"));
            out.add(PanelLore.tr("weight.target"));
        }
        return out;
    }

    @Override
    protected void reopen(int page) {
        open(viewer, draft, kind, base, source, army, page, last);
    }

    @Override
    protected boolean armyBound() {
        return army;
    }
}
