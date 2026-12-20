package io.github.noncontextual.playerecho.ui;

import com.google.gson.JsonElement;
import com.google.gson.JsonPrimitive;
import io.github.noncontextual.playerecho.access.Perm;
import io.github.noncontextual.playerecho.army.EntryStore;
import io.github.noncontextual.playerecho.army.LeaderNotify;
import io.github.noncontextual.playerecho.army.Players;
import io.github.noncontextual.playerecho.army.PresetCatalog;
import io.github.noncontextual.playerecho.army.Proficiencies;
import io.github.noncontextual.playerecho.brain.data.Difficulty;
import io.github.noncontextual.playerecho.world.WorldState;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * pecho_ui_1214 §6 熟练度详情与三块子页（基础、修正、预览），对外一律是等级 1–5（1 最强；固定等级还可选 T0），内部档只在调 Proficiencies.pinsAt 时出现。
 * 预设只读（53 复制为自建），自建在同一草稿上编辑：基础、修正子页拿 child，53 回填详情，详情 53 才写盘；预览始终只读。
 * 修正按等级，+ = 弱；显示一律写「强 / 弱 N 级」，不靠颜色。预览复用出生公式：基础等级经全局难度平移（Proficiencies.levelOdds），
 * 每个基础等级调同一 soldier 档案的上下限与修正（pinsAt），同结果合并概率；不另跑模拟。
 */
final class ProficiencyView extends PanelEditor<Proficiencies.Proficiency> {
    enum Mode { DETAIL, BASE, BONUS, PREVIEW }

    static final int BASE = 11, BONUS = 13, PREVIEW = 15, DRAW = 22, DIFFICULTY = 31, ALL = PanelClick.cell(0), SKILLS_PER_PAGE = PanelClick.GRID - 1, PREVIEW_PER_PAGE = PanelClick.GRID;

    private final String ref;
    private final Mode mode;
    /** 基础页：切到固定等级前的分布，切回分布时沿用（只在本次基础页内有效） */
    private final JsonElement[] lastDist;

    private ProficiencyView(int id, Inventory inv, ServerPlayer viewer, PanelDraft<Proficiencies.Proficiency> draft, String ref, Mode mode, int page,
                            JsonElement[] lastDist) {
        super(id, inv, viewer, draft, page);
        this.ref = ref;
        this.mode = mode;
        this.lastDist = lastDist;
    }

    /** 只读详情（Bot 选择器的 R） */
    static void open(ServerPlayer p, String ref, Runnable back) {
        open(p, ref, false, back);
    }

    /** 只读详情；copy = 53 可「复制为自建」（管理目录的 L） */
    static void open(ServerPlayer p, String ref, boolean copy, Runnable back) {
        Proficiencies.Proficiency value = Players.entries(p.getUUID()).proficiency(ref);
        if (value == null) {
            back.run();
            return;
        }
        open(p, PanelDraft.view(value, copy ? (v, name) -> copy(p, v, name, back) : null, back), ref, Mode.DETAIL, 0, null);
    }

    /** 编辑已有自建（目录 R、复制成功后） */
    static void edit(ServerPlayer p, String ref, Runnable back) {
        UUID owner = p.getUUID();
        int no = PresetCatalog.customNo(ref);
        Proficiencies.Proficiency saved = no > 0 ? Players.entries(owner).proficiency(ref) : null;
        if (saved == null) {
            back.run();
            return;
        }
        open(p, PanelDraft.edit(saved, () -> Players.entries(owner).proficiency(ref),
                v -> EntryStore.save(owner, EntryStore.PROFICIENCIES, no, v) ? null : failure(owner, no, v),
                v -> EntryStore.delete(owner, EntryStore.PROFICIENCIES, no), back), ref, Mode.DETAIL, 0, null);
    }

    /** 目录 R（预设）与 47：铁砧命名后复制 */
    static void copyNamed(ServerPlayer p, String ref, String name, Runnable back) {
        Proficiencies.Proficiency from = Players.entries(p.getUUID()).proficiency(ref);
        if (from == null) {
            back.run();
            return;
        }
        NameInputPanel.open(p, PanelLore.tr("nav.copy"), name, NameInputPanel.CATALOG_NAME, x -> x == p && Perm.op(p), next -> {
            String no = copy(p, from, next, back);
            if (no != null) LeaderNotify.actionBar(p, Component.literal(no));
        }, back);
    }

    /** 复制为自建：已展开的 base、all、skills 原样写进新行（无引用链），成功后打开新条目；null = 成功 */
    private static String copy(ServerPlayer p, Proficiencies.Proficiency from, String name, Runnable back) {
        UUID owner = p.getUUID();
        Proficiencies.Proficiency v = new Proficiencies.Proficiency(name, from.icon(), from.base(), from.all(), from.skills());
        int no = EntryStore.create(owner, EntryStore.PROFICIENCIES, v);
        if (no == 0) return failure(owner, 0, v);
        edit(p, PresetCatalog.CUSTOM + no, back);
        return null;
    }

    private static String failure(UUID owner, int no, Proficiencies.Proficiency v) {
        String why = EntryStore.problem(WorldState.players().read(owner), EntryStore.PROFICIENCIES, no, v);
        return why != null ? why : PanelLore.tr("edit.failed").getString();
    }

    private static void open(ServerPlayer p, PanelDraft<Proficiencies.Proficiency> draft, String ref, Mode mode, int page, JsonElement[] lastDist) {
        Component title = mode == Mode.DETAIL ? PanelTitle.page(draft.readOnly() ? "hint.view" : "hint.edit", PanelLore.tr("home.proficiency.name"))
                : PanelTitle.page(switch (mode) {
                    case BASE -> "level.base";
                    case BONUS -> "level.bonus";
                    default -> "level.preview";
                });
        show(p, title, (id, inv) -> new ProficiencyView(id, inv, p, draft, ref, mode, page, lastDist));
    }

    private Proficiencies.Proficiency value() {
        return draft.value();
    }

    private static Proficiencies.Proficiency with(Proficiencies.Proficiency v, JsonElement base, int all, Map<String, Integer> skills) {
        return new Proficiencies.Proficiency(v.name(), v.icon(), base, all, skills);
    }

    // ---------------- 预览算式 ----------------

    /** 一次预览：基础等级的概率（经全局难度平移）与每个可能的基础等级下各项的内部档 */
    record Preview(double[] base, Map<Integer, Map<String, Double>> pins) {
        static Preview of(Proficiencies.Proficiency p) {
            double[] base = Proficiencies.levelOdds(p.base(), Difficulty.current());
            Map<Integer, Map<String, Double>> pins = new HashMap<>();
            for (int level = 0; level <= Proficiencies.MAX_LEVEL; level++)
                if (base[level] > 0) pins.put(level, Proficiencies.pinsAt(level, p));
            return new Preview(base, pins);
        }

        /** 某项（"base" 或技能键）最终各等级的概率，同结果合并：下标 = 等级（被限到档 1 以下时会大于 5） */
        double[] odds(String key) {
            double[] out = new double[8];
            pins.forEach((level, tiers) -> out[(int) Math.round(Proficiencies.levelOf(tiers.get("tier." + key)))] += base[level]);
            return out;
        }
    }

    /** 各技能允许的等级范围 {最强, 最弱}：不带修正把基础等级推到两头再限（同出生时的上下限） */
    static Map<String, int[]> ranges() {
        Proficiencies.Proficiency bare = new Proficiencies.Proficiency("-", null, Proficiencies.defaultBase(), 0, Map.of());
        Map<String, Double> strong = Proficiencies.pinsAt(-99, bare), weak = Proficiencies.pinsAt(99, bare);
        Map<String, int[]> out = new HashMap<>();
        for (String k : Proficiencies.tierKeys())
            out.put(k, new int[]{(int) Math.round(Proficiencies.levelOf(strong.get("tier." + k))), (int) Math.round(Proficiencies.levelOf(weak.get("tier." + k)))});
        return out;
    }

    private static String pct(double p) {
        return StyleEditor.num(Math.round(p * 1000) / 10.0);
    }

    private static void probabilities(PanelCell cell, double[] odds) {
        for (int level = 0; level < odds.length; level++)
            if (odds[level] > 0) cell.kv(PanelLore.tr("level.probability", Proficiencies.label(level), pct(odds[level])));
    }

    /** 目录与详情共用：固定等级，或分布的原始份额 */
    static void base(PanelCell cell, Proficiencies.Proficiency p) {
        if (p.base().isJsonPrimitive()) {
            cell.kv(PanelLore.tr("level.fixed", Proficiencies.label(p.base().getAsInt())));
            return;
        }
        cell.kv(PanelLore.tr("level.draw"));
        probabilities(cell, Proficiencies.levelOdds(p.base(), null));
    }

    /** 等级修正的字面写法：+ = 弱 */
    static Component shift(int v) {
        return v == 0 ? PanelLore.tr("profb.same") : PanelLore.tr(v > 0 ? "profb.weaker" : "profb.stronger", Math.abs(v));
    }

    private static int step(int v, PanelClick.Click c) {
        return Math.clamp(v + (c.right() ? -1 : 1), Proficiencies.MIN_ADD, Proficiencies.MAX_ADD);
    }

    // ---------------- 内容 ----------------

    /** 修正页列出的技能：编辑时全列，只读只列非零；都按 tierKeys 顺序 */
    private List<String> skillKeys() {
        List<String> keys = Proficiencies.tierKeys();
        return draft.readOnly() ? keys.stream().filter(value().skills()::containsKey).toList() : keys;
    }

    @Override
    protected int pages() {
        return switch (mode) {
            case BONUS -> Math.max(1, (skillKeys().size() + SKILLS_PER_PAGE - 1) / SKILLS_PER_PAGE);
            case PREVIEW -> Math.max(1, (Proficiencies.tierKeys().size() + PREVIEW_PER_PAGE - 1) / PREVIEW_PER_PAGE);
            default -> 1;
        };
    }

    @Override
    protected void content() {
        switch (mode) {
            case DETAIL -> detail();
            case BASE -> basePage();
            case BONUS -> bonusPage();
            case PREVIEW -> previewPage();
        }
    }

    private void detail() {
        Proficiencies.Proficiency p = value();
        PanelCell base = PanelCell.of(Items.EXPERIENCE_BOTTLE).name(PanelLore.tr("level.base"), ChatFormatting.AQUA).about(PanelLore.tr("level.scale"));
        base(base, p);
        inv.setItem(BASE, base.left(PanelLore.tr(draft.readOnly() ? "hint.view" : "hint.edit", PanelLore.tr("level.base"))).build());

        PanelCell bonus = PanelCell.of(Items.ANVIL).name(PanelLore.tr("level.bonus"), ChatFormatting.AQUA)
                .kv(PanelLore.tr("level.all"), shift(p.all()), PanelCell.Tone.VALUE);
        p.skills().forEach((k, v) -> bonus.kv(PanelLore.tr("skill." + k), shift(v), PanelCell.Tone.VALUE));
        inv.setItem(BONUS, bonus.left(PanelLore.tr(draft.readOnly() ? "hint.view" : "hint.edit", PanelLore.tr("level.bonus"))).build());

        PanelCell preview = PanelCell.of(Items.SPYGLASS).name(PanelLore.tr("level.preview"), ChatFormatting.AQUA)
                .about(PanelLore.tr("level.difficulty", Difficulty.current().label)).kv(PanelLore.tr("level.base"));
        probabilities(preview, Preview.of(p).odds("base"));
        inv.setItem(PREVIEW, preview.left(PanelLore.tr("hint.view", PanelLore.tr("level.preview"))).build());
    }

    private void basePage() {
        Proficiencies.Proficiency p = value();
        boolean fixed = p.base().isJsonPrimitive();
        for (int level = 0; level <= Proficiencies.MAX_LEVEL; level++) {
            String label = Proficiencies.label(level);
            PanelCell cell = PanelCell.of(Items.EXPERIENCE_BOTTLE).count(Math.max(1, level)).name(PanelLore.tr("level.fixed", label), ChatFormatting.AQUA)
                    .about(PanelLore.tr("level.pinned"));
            if (fixed && p.base().getAsInt() == level) cell.mark(PanelLore.tr("edit.selected")).glint(true);
            else if (!draft.readOnly()) cell.left(PanelLore.tr("hint.select", PanelLore.tr("level.fixed", label)));
            inv.setItem(BASE + level - 1, cell.build());
        }
        PanelCell draw = PanelCell.of(Items.COMPARATOR).name(PanelLore.tr("level.draw"), ChatFormatting.AQUA);
        JsonElement shown = fixed ? lastDist[0] : p.base();
        if (!fixed) draw.mark(PanelLore.tr("edit.selected")).glint(true);
        if (shown != null) {
            draw.kv(PanelLore.tr("level.raw"));
            probabilities(draw, Proficiencies.levelOdds(shown, null));
            draw.kv(PanelLore.tr("level.shifted"));
            probabilities(draw, Proficiencies.levelOdds(shown, Difficulty.current()));
        }
        if (!draft.readOnly()) {
            if (fixed) draw.left(PanelLore.tr("hint.select", PanelLore.tr("level.draw")));
            draw.right(PanelLore.tr("hint.edit", PanelLore.tr("fn.levels")));
        }
        inv.setItem(DRAW, draw.build());
        inv.setItem(DIFFICULTY, PanelCell.of(Items.BOOK).name(PanelLore.tr("level.difficulty", Difficulty.current().label), ChatFormatting.AQUA)
                .about(PanelLore.tr("level.scale")).build());
    }

    private void bonusPage() {
        Proficiencies.Proficiency p = value();
        boolean edits = !draft.readOnly();
        PanelCell all = PanelCell.of(Items.NETHER_STAR).name(PanelLore.tr("level.all"), ChatFormatting.AQUA)
                .kv(PanelLore.tr("level.all"), shift(p.all()), PanelCell.Tone.VALUE)
                .kv(PanelLore.tr("profb.range", -Proficiencies.MIN_ADD, Proficiencies.MAX_ADD));
        if (p.all() != 0) all.mark(PanelLore.tr("edit.changed"));
        if (edits) all.left(PanelLore.tr("profb.weaker", 1)).right(PanelLore.tr("profb.stronger", 1));
        inv.setItem(ALL, all.build());
        List<String> keys = skillKeys();
        Preview preview = Preview.of(p);
        Map<String, int[]> ranges = ranges();
        for (int i = 0; i < SKILLS_PER_PAGE && page * SKILLS_PER_PAGE + i < keys.size(); i++) {
            String k = keys.get(page * SKILLS_PER_PAGE + i);
            int v = p.skills().getOrDefault(k, 0);
            int[] range = ranges.get(k);
            PanelCell cell = PanelCell.of(Items.ENCHANTED_BOOK).name(PanelLore.tr("skill." + k), ChatFormatting.AQUA)
                    .kv(PanelLore.tr("level.skill"), shift(v), PanelCell.Tone.VALUE)
                    .kv(PanelLore.tr("level.total"), shift(v + p.all()), PanelCell.Tone.VALUE)
                    .kv(PanelLore.tr("level.range", range[0], range[1]));
            if (v != 0) cell.mark(PanelLore.tr("edit.changed"));
            probabilities(cell, preview.odds(k));
            if (edits) cell.left(PanelLore.tr("profb.weaker", 1)).right(PanelLore.tr("profb.stronger", 1));
            inv.setItem(PanelClick.cell(1 + i), cell.build());
        }
    }

    private void previewPage() {
        Proficiencies.Proficiency p = value();
        List<String> keys = Proficiencies.tierKeys();
        Preview preview = Preview.of(p);
        Map<String, int[]> ranges = ranges();
        for (int i = 0; i < PREVIEW_PER_PAGE && page * PREVIEW_PER_PAGE + i < keys.size(); i++) {
            String k = keys.get(page * PREVIEW_PER_PAGE + i);
            int[] range = ranges.get(k);
            int add = p.skills().getOrDefault(k, 0);
            PanelCell cell = PanelCell.of(Items.EXPERIENCE_BOTTLE).name(PanelLore.tr("skill." + k), ChatFormatting.AQUA)
                    .kv(PanelLore.tr("level.all"), shift(p.all()), PanelCell.Tone.VALUE)
                    .kv(PanelLore.tr("level.skill"), shift(add), PanelCell.Tone.VALUE)
                    .kv(PanelLore.tr("level.range", range[0], range[1]));
            if (add != 0) cell.mark(PanelLore.tr("edit.changed"));
            probabilities(cell, preview.odds(k));
            inv.setItem(PanelClick.cell(i), cell.build());
        }
    }

    /** 修正页 slot 对应的技能键；不是技能格为 null */
    private String skillAt(int slot) {
        int at = PanelClick.index(slot), i = page * SKILLS_PER_PAGE + at - 1;
        List<String> keys = skillKeys();
        return at >= 1 && at <= SKILLS_PER_PAGE && i < keys.size() ? keys.get(i) : null;
    }

    @Override
    protected PanelClick.Kind contentKind(int slot) {
        boolean edits = !draft.readOnly();
        return switch (mode) {
            case DETAIL -> slot == BASE || slot == BONUS || slot == PREVIEW ? PanelClick.Kind.ENTRY : null;
            case BASE -> !edits ? null : slot >= BASE - 1 && slot < BASE + Proficiencies.MAX_LEVEL ? PanelClick.Kind.ACTION : slot == DRAW ? PanelClick.Kind.EDITABLE : null;
            case BONUS -> edits && (slot == ALL || skillAt(slot) != null) ? PanelClick.Kind.EDITABLE : null;
            case PREVIEW -> null;
        };
    }

    @Override
    protected boolean onContent(int slot, PanelClick.Click c) {
        Proficiencies.Proficiency p = value();
        switch (mode) {
            case DETAIL -> {
                Runnable here = () -> reopen(0);
                if (slot == PREVIEW) open(viewer, PanelDraft.view(p, null, here), ref, Mode.PREVIEW, 0, null);
                else open(viewer, draft.child(x -> x, (x, y) -> y, here), ref, slot == BASE ? Mode.BASE : Mode.BONUS, 0, new JsonElement[1]);
                return true;
            }
            case BASE -> {
                boolean fixed = p.base().isJsonPrimitive();
                if (slot != DRAW) {
                    if (!fixed) lastDist[0] = p.base();
                    draft.set(with(p, new JsonPrimitive(slot - BASE + 1), p.all(), p.skills()));
                    return false;
                }
                JsonElement start = fixed ? (lastDist[0] != null ? lastDist[0] : Proficiencies.defaultDistribution()) : p.base();
                if (!c.right()) {
                    draft.set(with(p, start, p.all(), p.skills()));
                    return false;
                }
                DistPage.open(viewer, PanelLore.tr("level.draw"), DistForm.Field.proficiency(),
                        draft.child(x -> start, (x, d) -> with(x, d, x.all(), x.skills()), () -> reopen(0)));
                return true;
            }
            case BONUS -> {
                if (slot == ALL) draft.set(with(p, p.base(), step(p.all(), c), p.skills()));
                else {
                    String k = skillAt(slot);
                    Map<String, Integer> skills = new TreeMap<>(p.skills());
                    skills.put(k, step(skills.getOrDefault(k, 0), c));
                    draft.set(with(p, p.base(), p.all(), skills));
                }
                return false;
            }
            default -> {
                return false;
            }
        }
    }

    @Override
    protected void reopen(int page) {
        open(viewer, draft, ref, mode, page, lastDist);
    }

    // ---------------- E0 ----------------

    @Override
    protected boolean hasIcon() {
        return mode == Mode.DETAIL;
    }

    @Override
    protected ItemStack shownIcon() {
        return new ItemStack(PanelCatalog.icon(value().icon(), Items.EXPERIENCE_BOTTLE));
    }

    @Override
    protected void icon(String iconId) {
        Proficiencies.Proficiency p = value();
        draft.set(new Proficiencies.Proficiency(p.name(), iconId, p.base(), p.all(), p.skills()));
    }

    @Override
    protected boolean hasName() {
        return mode == Mode.DETAIL;
    }

    @Override
    protected String name() {
        return value().name();
    }

    @Override
    protected void name(String next) {
        Proficiencies.Proficiency p = value();
        draft.set(new Proficiencies.Proficiency(next, p.icon(), p.base(), p.all(), p.skills()));
    }

    @Override
    protected List<Component> deleteLore() {
        return usage();
    }

    /** §2.3 在用计数（只有已存自建有） */
    private List<Component> usage() {
        int no = PresetCatalog.customNo(ref);
        if (no == 0) return List.of();
        EntryStore.Usage u = EntryStore.usage(viewer.getUUID(), EntryStore.PROFICIENCIES, no);
        List<Component> out = new ArrayList<>(List.of(PanelLore.tr("used.bot", u.bots())));
        if (u.first() != null) out.add(PanelLore.tr("used.first", u.first()));
        return out;
    }

    @Override
    protected List<Component> help() {
        List<Component> out = new ArrayList<>(List.of(BotFields.name(viewer.getUUID(), EntryStore.PROFICIENCIES, ref), PanelLore.tr("level.scale")));
        if (mode == Mode.DETAIL) {
            out.addAll(usage());
            if (!draft.readOnly()) out.add(PanelLore.tr("profb.scope"));
        }
        if (mode == Mode.BASE || mode == Mode.PREVIEW) out.add(PanelLore.tr("level.difficulty", Difficulty.current().label));
        if (mode == Mode.BASE && !draft.readOnly()) out.add(PanelLore.tr("profb.memo"));
        if (mode == Mode.BONUS) out.add(PanelLore.tr("profb.sign"));
        return out;
    }
}
