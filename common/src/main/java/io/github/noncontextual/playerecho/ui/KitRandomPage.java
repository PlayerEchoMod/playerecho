package io.github.noncontextual.playerecho.ui;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import io.github.noncontextual.playerecho.access.Perm;
import io.github.noncontextual.playerecho.army.EntryStore;
import io.github.noncontextual.playerecho.army.LeaderNotify;
import io.github.noncontextual.playerecho.army.PresetCatalog;
import io.github.noncontextual.playerecho.kits.KitRandom;
import io.github.noncontextual.playerecho.world.WorldState;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;

/**
 * pecho_ui_1214 §4.3 随机方案目录：0–44 每条一个方案（预设与本人自建），L 绑定到发起的那套 Kit 并回编辑页 44，R 看详情（{@link Detail}）；
 * 46 全部 / 预设 / 自建，47 从这套当前方案派生（命名后开详情）。Kit 只存方案引用（kitRandom[Kits.spawnRef]），方案行 {no,name,base,changes}。
 * 预设按 kit_random.json 的顺序排在最前（§4.4 第 1 层：无 / 轻度 / 重度），自建随后。
 */
final class KitRandomPage extends PanelList<PresetCatalog.Entry> {
    private static final String[] FILTERS = {"filter.all", "filter.preset", "filter.custom"};

    /** 发起的那套 Kit（Kits.spawnRef） */
    private final String kit;

    private KitRandomPage(int id, Inventory inv, ServerPlayer viewer, State state, String kit, Runnable back) {
        super(id, inv, viewer, state, null, back);
        this.kit = kit;
    }

    /** kit = Kits.spawnRef；back = 回 Kit 编辑页 */
    static void open(ServerPlayer p, String kit, Runnable back) {
        open(p, kit, back, State.FIRST);
    }

    private static void open(ServerPlayer p, String kit, Runnable back, State state) {
        show(p, PanelTitle.page("plan.title"), (id, inv) -> new KitRandomPage(id, inv, p, state, kit, back));
    }

    /** 方案的显示名：预设取 kit_random.json，自建取行名，找不到给原引用 */
    static String planName(JsonObject root, String ref) {
        var preset = KitRandom.presets().get(ref);
        if (preset != null) return preset.name();
        int no = PresetCatalog.customNo(ref);
        for (var row : EntryStore.list(root, EntryStore.PLANS)) if (row.no() == no) return row.value().get("name").getAsString();
        return ref;
    }

    static Component summary(JsonObject root, String ref) {
        return PanelLore.tr("plan.summary", planName(root, ref), KitRandom.enabled(KitRandom.effective(root, ref)).size());
    }

    @Override
    protected List<PresetCatalog.Entry> rows() {
        int f = state.filter();
        List<String> presets = List.copyOf(KitRandom.presets().keySet());
        return PresetCatalog.catalog(viewer.getUUID(), EntryStore.PLANS).stream().filter(e -> f == 0 || e.custom() == (f == 2))
                .sorted(java.util.Comparator.comparingInt(e -> e.custom() ? presets.size() : presets.indexOf(e.key().id()))).toList();
    }

    @Override
    protected String ref(PresetCatalog.Entry e) {
        return e.key().id();
    }

    @Override
    protected PanelCell card(PresetCatalog.Entry e) {
        JsonObject root = WorldState.players().read(viewer.getUUID());
        PanelCell cell = PanelCell.of(Items.ENCHANTED_BOOK).name(e.name(), ChatFormatting.AQUA).about(summary(root, e.key().id()));
        if (e.key().id().equals(KitRandom.binding(root, kit))) cell.mark(PanelLore.tr("edit.selected")).glint(true);
        if (e.custom()) {
            var layers = KitRandom.layers(root, e.key().id());
            if (layers == null) cell.unavailable(PanelLore.tr("plan.cycle"));
            else cell.kv(PanelLore.tr("plan.base"), Component.literal(planName(root, layers.getFirst().base())), PanelCell.Tone.VALUE);
            cell.kv(PanelLore.tr("used.kit", EntryStore.usage(viewer.getUUID(), root, EntryStore.PLANS, PresetCatalog.customNo(e.key().id())).kits()));
        }
        return cell.left(PanelLore.tr("hint.select", noun())).right(PanelLore.tr("hint.view", noun()));
    }

    @Override
    protected Component noun() {
        return PanelLore.tr("plan.title");
    }

    @Override
    protected void reopen(State state) {
        open(viewer, kit, back, state);
    }

    @Override
    protected boolean manage(PresetCatalog.Entry e, PanelClick.Click c) {
        if (c.right()) {
            Detail.open(viewer, e.key().id(), kit, here());
            return true;
        }
        if (!EntryStore.bindPlan(viewer.getUUID(), kit, e.key().id())) {
            LeaderNotify.actionBar(viewer, PanelLore.tr("edit.failed"));
            return false;
        }
        back.run();
        return true;
    }

    @Override
    protected void view(PresetCatalog.Entry e, Runnable back) {
    }

    @Override
    protected List<Component> filters() {
        List<Component> out = new ArrayList<>();
        for (String key : FILTERS) out.add(PanelLore.tr(key));
        return out;
    }

    @Override
    protected List<Component> help() {
        return List.of(PanelLore.desc("左键：让这套 Kit 使用这个方案。Bot 每次出生时随机一次"), PanelLore.desc("多套 Kit 可以使用同一个方案。只想改其中一套时，请先复制一份"));
    }

    @Override
    protected PanelCell own(int slot) {
        return slot == CREATE ? createCell().about(PanelLore.desc("以这套 Kit 当前的方案为基础，新建一个方案")) : null;
    }

    @Override
    protected boolean onOwn(int slot, PanelClick.Click c) {
        if (slot != CREATE) return false;
        String base = KitRandom.binding(WorldState.players().read(viewer.getUUID()), kit);
        Runnable back = here();
        NameInputPanel.open(viewer, PanelLore.tr("nav.create", noun()), "", NameInputPanel.CATALOG_NAME, p -> p == viewer && Perm.op(viewer), name -> {
            String no = Detail.derive(viewer, name, base == null ? KitRandom.NONE : base, kit, back);
            if (no != null) {
                LeaderNotify.actionBar(viewer, Component.literal(no));
                back.run();
            }
        }, back);
        return true;
    }

    /**
     * §4.3 方案详情：随机杂物 10、附魔 19、耐久 28、数量 37、替换 15 五个步骤，细项紧跟在旁边（L 切开关、R 清本层差异）；14 个细项 L 切开关、R 进叶页（类别表 {@link WeightPage}，函数 {@link DistPage}），
     * 叶页的底是本层之下的值（底方案链，最后是默认表），回填与底相同或权重页 46 跟随底时去掉本层差异；显示开关、值和来源（未改「跟随底」，改过 ◆）。
     * 49 选底方案（最多三层自建、不成环，53 时复验），47 改名，53 保存并绑定到发起的 Kit。预设只读（叶页也只读），53 派生为自建。
     */
    static final class Detail extends PanelEditor<JsonObject> {
        private static final int BASE = 49;
        private static final int[] STEPS = {15, 10, 19, 28, 37};
        private static final Item[] STEP_ICONS = {Items.ARMOR_STAND, Items.ROTTEN_FLESH, Items.ENCHANTING_TABLE, Items.ANVIL, Items.BUNDLE};
        private static final int[] ITEM_SLOTS = {24, 33, 42, 16, 25, 34, 43, 11, 12, 13, 20, 21, 29, 38};
        private static final String[] ITEM_PATHS = {"replace.armor", "replace.sword", "replace.tools", "replace.blocks", "replace.supplies", "replace.dye.chance",
                "replace.trim.chance", "junk.pieces", "junk.kinds", "junk.count", "enchant.chance", "enchant.level", "durability.left", "count.factor"};
        private static final String[] ITEM_KEYS = {"armor", "sword", "tools", "blocks", "supplies", "dye", "trim", "pieces", "kinds", "amount", "chance", "level", "left", "factor"};
        private static final Item[] ITEM_ICONS = {Items.IRON_CHESTPLATE, Items.IRON_SWORD, Items.IRON_PICKAXE, Items.COBBLESTONE, Items.BREAD, Items.LIGHT_BLUE_DYE,
                Items.SENTRY_ARMOR_TRIM_SMITHING_TEMPLATE, Items.PAPER, Items.DIRT, Items.BUNDLE, Items.LAPIS_LAZULI, Items.BOOK, Items.ANVIL, Items.PAPER};

        private final String kit, ref;

        private Detail(int id, Inventory inv, ServerPlayer viewer, PanelDraft<JsonObject> draft, String kit, String ref) {
            super(id, inv, viewer, draft, 0);
            this.kit = kit;
            this.ref = ref;
        }

        /** ref = 方案引用；kit = 发起的那套（53 绑定到它） */
        static void open(ServerPlayer p, String ref, String kit, Runnable back) {
            UUID owner = p.getUUID();
            int no = PresetCatalog.customNo(ref);
            PanelDraft<JsonObject> draft;
            if (no == 0) {
                KitRandom.Plan preset = KitRandom.presets().get(ref);
                if (preset == null) {
                    back.run();
                    return;
                }
                JsonObject row = new JsonObject();
                row.addProperty("name", preset.name());
                row.add("changes", preset.changes());
                draft = PanelDraft.view(row, (v, name) -> derive(p, name, ref, kit, back), back);
            } else {
                JsonObject saved = row(owner, no);
                if (saved == null) {
                    back.run();
                    return;
                }
                draft = PanelDraft.edit(saved, () -> row(owner, no),
                        v -> EntryStore.save(owner, EntryStore.PLANS, no, v) && EntryStore.bindPlan(owner, kit, ref) ? null : "没有保存：基础方案互相引用、超过三层，或者无法写入存档",
                        v -> EntryStore.delete(owner, EntryStore.PLANS, no), back);
            }
            display(p, draft, kit, ref);
        }

        /** 新建一层自建方案（base 之上暂无差异）并打开它；失败返回原因 */
        static String derive(ServerPlayer p, String name, String base, String kit, Runnable back) {
            JsonObject row = new JsonObject();
            row.addProperty("name", name);
            row.addProperty("base", base);
            row.add("changes", new JsonObject());
            int no = EntryStore.create(p.getUUID(), EntryStore.PLANS, row);
            if (no == 0) return PanelLore.tr("plan.cycle").getString();
            open(p, PresetCatalog.CUSTOM + no, kit, back);
            return null;
        }

        private static JsonObject row(UUID owner, int no) {
            for (var row : EntryStore.list(owner, EntryStore.PLANS)) if (row.no() == no) return row.value();
            return null;
        }

        private static void display(ServerPlayer p, PanelDraft<JsonObject> draft, String kit, String ref) {
            show(p, PanelTitle.page("plan.title"), (id, inv) -> new Detail(id, inv, p, draft, kit, ref));
        }

        @Override
        protected void reopen(int page) {
            display(viewer, draft, kit, ref);
        }

        private JsonObject own() {
            return draft.value().getAsJsonObject("changes");
        }

        /** 底方案沿 base 合并后的差异（本层之下） */
        private JsonObject inherited(JsonObject root) {
            JsonElement base = draft.value().get("base");
            return base == null ? new JsonObject() : KitRandom.effective(root, base.getAsString());
        }

        private static JsonElement pick(JsonObject own, JsonObject inherited, String key) {
            return own.has(key) ? own.get(key) : inherited.get(key);
        }

        @Override
        protected void content() {
            JsonObject root = WorldState.players().read(viewer.getUUID()), own = own(), inherited = inherited(root);
            boolean edit = !draft.readOnly();
            KitRandom.Step[] steps = KitRandom.Step.values();
            for (int i = 0; i < steps.length; i++) {
                String key = steps[i].key + ".enabled";
                JsonElement v = pick(own, inherited, key);
                boolean on = v != null && v.getAsBoolean();
                Component name = PanelLore.tr("plan." + steps[i].key);
                PanelCell cell = PanelCell.of(STEP_ICONS[i]).name(name, ChatFormatting.AQUA).glint(on)
                        .mark(PanelLore.tr(own.has(key) ? "edit.changed" : "edit.inherit")).kv("状态", on ? "已开" : "未开", PanelCell.Tone.of(on));
                if (edit) cell.left(PanelLore.tr("hint.change", name)).right(PanelLore.tr("hint.clear", PanelLore.tr("edit.changed")));
                inv.setItem(STEPS[i], cell.build());
            }
            for (int i = 0; i < ITEM_SLOTS.length; i++) {
                String path = ITEM_PATHS[i];
                JsonElement enabled = pick(own, inherited, path + ".enabled");
                boolean on = enabled == null || enabled.getAsBoolean();
                Component name = PanelLore.tr("plan." + ITEM_KEYS[i]);
                PanelCell cell = PanelCell.of(ITEM_ICONS[i]).name(name, ChatFormatting.AQUA)
                        .mark(PanelLore.tr(own.has(path) || own.has(path + ".enabled") ? "edit.changed" : "edit.inherit"))
                        .kv("开关", on ? "开" : "关", PanelCell.Tone.of(on))
                        .kv("值", StyleEditor.show(own.has(path) ? own.get(path) : under(inherited, path)), PanelCell.Tone.VALUE);
                if (!own.has(path)) cell.kv(PanelLore.tr("weight.source"), source(root, path), PanelCell.Tone.PLAIN);
                if (edit) cell.left(PanelLore.tr("hint.change", name));
                inv.setItem(ITEM_SLOTS[i], cell.right(PanelLore.tr(KitRandom.CHOICES.contains(path) ? "choice.title" : "dist.title")).build());
            }
            JsonElement base = draft.value().get("base");
            PanelCell cell = PanelCell.of(Items.BOOK).name(PanelLore.tr("plan.base"), ChatFormatting.AQUA)
                    .about(Component.literal(base == null ? "—" : planName(root, base.getAsString())));
            var layers = base == null ? null : KitRandom.layers(root, base.getAsString());
            if (base != null && layers == null) cell.unavailable(PanelLore.tr("plan.cycle"));
            if (layers != null) cell.kv("层数", layers.size() + 1 + "", PanelCell.Tone.PLAIN);
            if (edit) cell.left(PanelLore.tr("hint.select", PanelLore.tr("plan.base")));
            inv.setItem(BASE, cell.build());
        }

        /** 本层之下的值：底方案链合并后的差异，没写过取默认表 */
        private static JsonElement under(JsonObject inherited, String path) {
            return inherited.has(path) ? inherited.get(path) : KitRandom.defaults(path);
        }

        /** 本层之下的值来自哪一层：底方案链上的方案名，或默认表 */
        private Component source(JsonObject root, String path) {
            JsonElement base = draft.value().get("base");
            if (base == null) return PanelLore.tr("kitb.plan.default");
            int at = KitRandom.source(root, base.getAsString(), path);
            var layers = KitRandom.layers(root, base.getAsString());
            return at < 0 || layers == null ? PanelLore.tr("kitb.plan.default") : Component.literal(layers.get(at).name());
        }

        private int item(int slot) {
            for (int i = 0; i < ITEM_SLOTS.length; i++) if (ITEM_SLOTS[i] == slot) return i;
            return -1;
        }

        @Override
        protected PanelClick.Kind contentKind(int slot) {
            if (item(slot) >= 0) return draft.readOnly() ? PanelClick.Kind.ACTION : PanelClick.Kind.EDITABLE;
            if (draft.readOnly()) return null;
            if (slot == BASE) return PanelClick.Kind.ACTION;
            for (int s : STEPS) if (s == slot) return PanelClick.Kind.EDITABLE;
            return null;
        }

        /** 本层差异写一项细项的值；null = 去掉（dropSwitch 时连开关差异一起去掉） */
        private static JsonObject with(JsonObject row, String path, JsonElement v, boolean dropSwitch) {
            JsonObject next = row.deepCopy(), own = next.getAsJsonObject("changes");
            if (v != null) own.add(path, v.deepCopy());
            else {
                own.remove(path);
                if (dropSwitch) own.remove(path + ".enabled");
            }
            return next;
        }

        /** 数值细项的范围 */
        static DistForm.Field field(String path) {
            return switch (path) {
                case "junk.pieces" -> DistForm.Field.number(0, 27, true);
                case "junk.count" -> DistForm.Field.number(1, 64, true);
                case "enchant.level" -> DistForm.Field.number(1, 30, true);
                case "durability.left" -> DistForm.Field.ratio();
                case "count.factor" -> DistForm.Field.number(0, 4, false);
                default -> DistForm.Field.probability();
            };
        }

        /** 细项 R：类别表进权重页，函数进函数页；底 = 本层之下的值 */
        private boolean leaf(int i) {
            String path = ITEM_PATHS[i];
            JsonObject root = WorldState.players().read(viewer.getUUID());
            JsonElement under = under(inherited(root), path);
            Component name = PanelLore.tr("plan." + ITEM_KEYS[i]);
            Runnable back = () -> reopen(page);
            if (KitRandom.CHOICES.contains(path)) {
                WeightPage.open(viewer, WeightPage.categorical(WeightPage.plan(path)), draft, d -> d.getAsJsonObject("changes").get(path),
                        (d, v) -> with(d, path, v, true), new WeightPage.Base<>(under, source(root, path)), back);
                return true;
            }
            DistPage.open(viewer, name, field(path), draft.child(d -> d.getAsJsonObject("changes").has(path) ? d.getAsJsonObject("changes").get(path) : under,
                    (d, v) -> with(d, path, v == null || v.equals(under) ? null : v, false), back));
            return true;
        }

        @Override
        protected boolean onContent(int slot, PanelClick.Click c) {
            int item = item(slot);
            if (item >= 0) {
                if (c.right() || draft.readOnly()) return leaf(item);
                String key = ITEM_PATHS[item] + ".enabled";
                JsonElement v = pick(own(), inherited(WorldState.players().read(viewer.getUUID())), key);
                JsonObject next = draft.value().deepCopy();
                next.getAsJsonObject("changes").addProperty(key, v != null && !v.getAsBoolean());
                draft.set(next);
                return false;
            }
            if (slot == BASE) {
                PanelOptions.open(viewer, PanelLore.tr("plan.base"), this::bases, List.of(), false, () -> reopen(page));
                return true;
            }
            for (int i = 0; i < STEPS.length; i++) {
                if (STEPS[i] != slot) continue;
                String key = KitRandom.Step.values()[i].key + ".enabled";
                JsonObject next = draft.value().deepCopy(), own = next.getAsJsonObject("changes");
                JsonElement v = pick(own, inherited(WorldState.players().read(viewer.getUUID())), key);
                if (c.right()) own.remove(key);
                else own.addProperty(key, v == null || !v.getAsBoolean());
                draft.set(next);
            }
            return false;
        }

        private List<PanelOptions.Option> bases() {
            JsonElement base = draft.value().get("base");
            List<PanelOptions.Option> out = new ArrayList<>();
            for (var e : PresetCatalog.catalog(viewer.getUUID(), EntryStore.PLANS)) {
                if (e.key().id().equals(ref)) continue;
                out.add(new PanelOptions.Option(e.key().id(), PanelCell.of(Items.ENCHANTED_BOOK).name(e.name(), ChatFormatting.AQUA),
                        base != null && e.key().id().equals(base.getAsString()), () -> {
                    JsonObject next = draft.value().deepCopy();
                    next.addProperty("base", e.key().id());
                    draft.set(next);
                    reopen(page);
                }));
            }
            return out;
        }

        @Override
        protected Component problem() {
            JsonObject root = WorldState.players().read(viewer.getUUID());
            return EntryStore.problem(root, EntryStore.PLANS, PresetCatalog.customNo(ref), draft.value()) == null ? null : PanelLore.tr("plan.cycle");
        }

        @Override
        protected boolean hasName() {
            return true;
        }

        @Override
        protected int renameSlot() {
            return 47;
        }

        @Override
        protected String name() {
            return draft.value().get("name").getAsString();
        }

        @Override
        protected void name(String next) {
            JsonObject row = draft.value().deepCopy();
            row.addProperty("name", next);
            draft.set(row);
        }

        @Override
        protected List<Component> deleteLore() {
            EntryStore.Usage u = EntryStore.usage(viewer.getUUID(), EntryStore.PLANS, PresetCatalog.customNo(ref));
            List<Component> out = new ArrayList<>();
            if (u.kits() > 0) out.add(PanelLore.tr("used.kit", u.kits()));
            if (u.derived() > 0) out.add(PanelLore.tr("used.derived", u.derived()));
            if (u.any()) out.add(PanelLore.tr("used.first", u.first()));
            return out;
        }

        @Override
        protected List<Component> help() {
            List<Component> out = new ArrayList<>(List.of(PanelLore.desc("Bot 出生时依次执行：替换、杂物、附魔、耐久、数量。只影响背包，不影响末影箱")));
            int no = PresetCatalog.customNo(ref);
            if (no > 0) out.add(PanelLore.tr("used.kit", EntryStore.usage(viewer.getUUID(), EntryStore.PLANS, no).kits()));
            out.add(PanelLore.desc(draft.readOnly() ? "自带的方案不能修改，请点右下角复制一份" : "使用这个方案的所有 Kit 都会改变。只想改其中一套时，请先复制一份"));
            out.add(PanelLore.tr("kitb.plan.help"));
            return out;
        }
    }
}
