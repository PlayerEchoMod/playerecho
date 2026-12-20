package io.github.noncontextual.playerecho.ui;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import io.github.noncontextual.playerecho.army.LeaderNotify;
import io.github.noncontextual.playerecho.army.Styles;
import io.github.noncontextual.playerecho.brain.data.DistJson;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;

/**
 * pecho_ui_1214 §5 习惯页（嵌套草稿 = 本打法自己的 habits 覆盖）：内容区前 11 项是短表按 style_habits.json 顺序，L 下一值（Shift 数值步长 ×10），
 * R 进函数页（§10 按字段收窄：开关为伯努利，枚举为类别，其余为协议 §3.1 的固定、均匀、经验）；第 3、4 行是其余已存覆盖，只读，每页 14 条，短表不翻走；46 水桶去掉最后点中键的覆盖（还原整条分布）。
 * 点分布先以底层同键的固定值或快捷值首项为起点；数值到界停，开关与枚举同侧一次。原数据超出快捷范围的保留到显式修改。
 */
final class StyleHabitPage extends PanelEditor<Map<String, JsonElement>> {
    static final int OTHER = 14, PER_PAGE = 14, INHERIT = 46;

    /** 短表一格：max 为上界（无界 = POSITIVE_INFINITY），step 为 UI 步长，labels 非空为枚举，unit 为 habit.&lt;单位&gt; 键 */
    record Quick(String key, String name, ItemStack icon, double max, double step, List<String> labels, String unit) {
        boolean toggle() {
            return labels == null && max == 1 && step == 1;
        }

        /** 函数页的字段 */
        DistForm.Field field() {
            if (toggle()) return DistForm.Field.probability();
            if (labels != null) return DistForm.Field.habit(labels);
            return new DistForm.Field(List.of(DistForm.Shape.FIXED, DistForm.Shape.UNIFORM, DistForm.Shape.EMPIRICAL), 0, max,
                    "tick".equals(unit) || "count".equals(unit), 0, null, null);
        }
    }

    static final List<Quick> QUICK = List.of(
            new Quick("arrival.buffs", "arrival", new ItemStack(Items.POTION), 1, 1, null, null),
            new Quick("firework.mace", "firework", new ItemStack(Items.FIREWORK_ROCKET), 1, 1, null, null),
            new Quick("invisibility.renew", "renew", PotionContents.createItemStack(Items.POTION, Potions.INVISIBILITY), 1, 1, null, null),
            new Quick("invisibility.refreshBelow", "refresh", new ItemStack(Items.CLOCK), Double.POSITIVE_INFINITY, 20, null, "tick"),
            new Quick("offhand.default", "offhand", new ItemStack(Items.SHIELD), 0, 0, List.of("shield", "totem", "mixed"), null),
            new Quick("offhand.totemAt", "totem", new ItemStack(Items.TOTEM_OF_UNDYING), Double.POSITIVE_INFINITY, 1, null, "hp"),
            new Quick("knockShare", "share", new ItemStack(Items.WOODEN_SWORD), 1, 0.05, null, null),
            new Quick("style.crit", "crit", new ItemStack(Items.IRON_SWORD), Double.POSITIVE_INFINITY, 0.1, null, null),
            new Quick("style.knock", "knock", new ItemStack(Items.STICK), Double.POSITIVE_INFINITY, 0.1, null, null),
            new Quick("supply.invisKeep", "keep", new ItemStack(Items.GLASS_BOTTLE), Double.POSITIVE_INFINITY, 1, null, "count"),
            new Quick("supply.stashBelow", "stash", new ItemStack(Items.CHEST), Double.POSITIVE_INFINITY, 1, null, "count"));

    private final StyleEditor.Chain chain;
    private String last;

    private StyleHabitPage(int id, Inventory inv, ServerPlayer viewer, PanelDraft<Map<String, JsonElement>> draft, StyleEditor.Chain chain, int page, String last) {
        super(id, inv, viewer, draft, page);
        this.chain = chain;
        this.last = last;
    }

    static void open(ServerPlayer p, PanelDraft<Map<String, JsonElement>> draft, StyleEditor.Chain chain, int page, String last) {
        show(p, PanelTitle.page("style.habits"), (id, inv) -> new StyleHabitPage(id, inv, p, draft, chain, page, last));
    }

    /** 当前生效值与来源：预设取它自己，自建先看本层覆盖（own），再沿链往下 */
    static StyleEditor.Found current(StyleEditor.Chain chain, Map<String, JsonElement> own, String key) {
        if (chain.preset() != null) {
            Object v = chain.preset().habits().get(key);
            return v != null ? new StyleEditor.Found(v, chain.top()) : new StyleEditor.Found(chain.archive().habit(key), chain.root());
        }
        if (own != null && own.containsKey(key)) return new StyleEditor.Found(own.get(key), chain.top());
        return chain.inherited(key);
    }

    /** 本层自己的覆盖：预设为它的卡片习惯，自建为草稿 */
    private Map<String, ?> top() {
        return chain.preset() != null ? chain.preset().habits() : draft.value();
    }

    private List<String> others() {
        List<String> out = new ArrayList<>(new TreeMap<>(top()).keySet());
        for (Quick q : QUICK) out.remove(q.key());
        return out;
    }

    @Override
    protected int pages() {
        return Math.max(1, (others().size() + PER_PAGE - 1) / PER_PAGE);
    }

    @Override
    protected void content() {
        for (int i = 0; i < QUICK.size(); i++) inv.setItem(PanelClick.cell(i), quick(QUICK.get(i)).build());
        List<String> others = others();
        for (int i = 0; i < PER_PAGE && page * PER_PAGE + i < others.size(); i++) {
            String key = others.get(page * PER_PAGE + i);
            Object v = top().get(key);
            inv.setItem(PanelClick.cell(OTHER + i), PanelCell.of(Items.PAPER).name(Component.literal(key), ChatFormatting.WHITE)
                    .kv(PanelLore.tr(StyleEditor.fixed(v) ? "style.fixed" : "style.dist"), Component.literal(StyleEditor.show(v)), PanelCell.Tone.VALUE)
                    .about(PanelLore.tr("edit.readonly")).build());
        }
        if (!draft.readOnly()) {
            PanelCell bucket = PanelCell.of(Items.WATER_BUCKET).name(PanelLore.tr("edit.inherit"), ChatFormatting.AQUA);
            if (last != null) bucket.about(PanelLore.tr("style.last", PanelLore.tr("habit." + quickOf(last).name()))).left(PanelLore.tr("hint.clear", PanelLore.tr("habit." + quickOf(last).name())));
            inv.setItem(INHERIT, bucket.build());
        }
    }

    private PanelCell quick(Quick q) {
        StyleEditor.Found now = current(chain, draft.value(), q.key());
        boolean own = chain.preset() == null && draft.value().containsKey(q.key());
        PanelCell cell = PanelCell.of(q.icon().copy()).name(PanelLore.tr("habit." + q.name()), ChatFormatting.AQUA)
                .mark(PanelLore.tr(own ? "edit.changed" : "edit.inherit")).glint(own)
                .kv(PanelLore.tr("edit.source", BotFields.name(viewer.getUUID(), io.github.noncontextual.playerecho.army.EntryStore.STYLES, now.source())))
                .kv(PanelLore.tr(StyleEditor.fixed(now.value()) ? "style.fixed" : "style.dist"), withUnit(q, now.value()), PanelCell.Tone.VALUE);
        if (chain.preset() == null) cell.kv(PanelLore.tr("edit.inherit"), withUnit(q, chain.inherited(q.key()).value()), PanelCell.Tone.VALUE);
        if (draft.readOnly()) return cell;
        cell.left(PanelLore.tr("hint.next")).right(PanelLore.tr("hint.edit", PanelLore.tr("dist.title")));
        if (q.labels() == null && !q.toggle()) cell.shiftLeft(Component.literal("×10"));
        return cell;
    }

    private static Component withUnit(Quick q, Object v) {
        String text = StyleEditor.show(v);
        return q.unit() != null && StyleEditor.fixed(v) ? PanelLore.tr("habit." + q.unit(), text) : Component.literal(text);
    }

    private static Quick quickOf(String key) {
        for (Quick q : QUICK) if (q.key().equals(key)) return q;
        throw new IllegalArgumentException(key);
    }

    @Override
    protected PanelClick.Kind contentKind(int slot) {
        if (draft.readOnly()) return null;
        int at = PanelClick.index(slot);
        if (at >= 0 && at < QUICK.size()) return PanelClick.Kind.EDITABLE;
        return slot == INHERIT && last != null ? PanelClick.Kind.ACTION : null;
    }

    @Override
    protected boolean onContent(int slot, PanelClick.Click c) {
        int at = PanelClick.index(slot);
        if (at >= 0 && c.right()) {
            function(QUICK.get(at));
            return true;
        }
        Map<String, JsonElement> next = new TreeMap<>(draft.value());
        if (slot == INHERIT) next.remove(last);
        else {
            Quick q = QUICK.get(at);
            next.put(q.key(), step(q, draft.value().get(q.key()), chain.inherited(q.key()).value(), c));
            last = q.key();
        }
        draft.set(next);
        return false;
    }

    /**
     * R：起点为本层覆盖，没有则取底层值（去掉 value / perUnit 外壳）；53 回填时与起点相同且本层原本没写 = 不新增覆盖。
     * 存档层不收的值留页提示、不写
     */
    private void function(Quick q) {
        JsonElement own = draft.value().get(q.key()), start = toForm(q, own != null ? own : bare(chain.inherited(q.key()).value()));
        String key = q.key();
        DistPage.open(viewer, PanelLore.tr("habit." + q.name()), q.field(), draft.child(m -> start, (m, v) -> {
            if (own == null && v.equals(start)) return m;
            JsonElement stored = toStored(q, v);
            String no = Styles.habitProblem(key, stored);
            if (no != null) {
                LeaderNotify.actionBar(viewer, Component.literal(no));
                return m;
            }
            Map<String, JsonElement> next = new TreeMap<>(m);
            next.put(key, stored);
            return next;
        }, () -> open(viewer, draft, chain, page, key)));
    }

    /** 底层值：数与类别名转成 JSON，档案习惯去掉 {"value"} / {"perUnit"} 外壳 */
    private static JsonElement bare(Object v) {
        if (v instanceof Double d) return DistForm.num(d);
        if (v instanceof String s) return new JsonPrimitive(s);
        if (v instanceof JsonObject o && o.has("value")) return o.get("value").deepCopy();
        if (v instanceof JsonObject o && o.has(DistJson.PER_UNIT)) return o.get(DistJson.PER_UNIT).deepCopy();
        return v instanceof JsonElement e ? e.deepCopy() : null;
    }

    /** 开关在存档里是 0/1 的固定值或 empirical（协议 §3.1 不收 bernoulli），函数页按伯努利看 */
    private static JsonElement toForm(Quick q, JsonElement v) {
        if (!q.toggle() || !(v instanceof JsonObject o) || !(o.get("dist") instanceof JsonPrimitive d) || !d.getAsString().equals("empirical")
                || !(o.get("values") instanceof JsonObject values) || !Set.of("0", "1").containsAll(values.keySet())) return v;
        double zero = values.get("0") instanceof com.google.gson.JsonPrimitive w0 ? w0.getAsDouble() : 0, one = values.get("1") instanceof com.google.gson.JsonPrimitive w1 ? w1.getAsDouble() : 0;
        if (!(zero + one > 0)) return v;
        JsonObject out = new JsonObject();
        out.addProperty("dist", "bernoulli");
        out.add("p", DistForm.num(one / (zero + one)));
        return out;
    }

    static JsonElement toStored(Quick q, JsonElement v) {
        if (!q.toggle() || !(v instanceof JsonObject o) || !(o.get("p") instanceof JsonPrimitive p)) return v;
        double one = p.getAsDouble();
        if (one == 0 || one == 1) return DistForm.num(one);
        JsonObject values = new JsonObject(), out = new JsonObject();
        values.add("0", DistForm.num(1 - one));
        values.add("1", DistForm.num(one));
        out.addProperty("dist", "empirical");
        out.add("values", values);
        return out;
    }

    /** 下一值：本层已有固定值就按它走；否则以底层同键固定值为起点走一步，底层是分布则取快捷值首项 */
    static JsonElement step(Quick q, JsonElement own, Object base, PanelClick.Click c) {
        if (q.labels() != null) {
            String at = StyleEditor.label(own);
            if (at == null || !q.labels().contains(at)) at = StyleEditor.label(base);
            int i = at == null ? -1 : q.labels().indexOf(at);
            return new JsonPrimitive(i < 0 ? q.labels().getFirst() : q.labels().get(Math.floorMod(i + c.dir(), q.labels().size())));
        }
        Double at = StyleEditor.number(own);
        if (at == null) at = StyleEditor.number(base);
        if (at == null) return number(q, 0);
        if (q.toggle()) return number(q, at >= 0.5 ? 0 : 1);
        double v = at + q.step() * (c.shift() ? 10 : 1) * c.dir();
        return number(q, Math.clamp(v, 0, q.max()));
    }

    private static JsonPrimitive number(Quick q, double v) {
        double r = Math.round(v * 1e6) / 1e6;
        return q.step() >= 1 && r == Math.rint(r) ? new JsonPrimitive((long) r) : new JsonPrimitive(r);
    }

    @Override
    protected void reopen(int page) {
        open(viewer, draft, chain, page, last);
    }

    @Override
    protected List<Component> help() {
        return List.of(PanelLore.tr("style.habits"), PanelLore.tr("style.other"));
    }
}
