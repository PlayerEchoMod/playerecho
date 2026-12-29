package io.github.noncontextual.playerecho.ui;

import io.github.noncontextual.playerecho.kits.Ref;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import io.github.noncontextual.playerecho.army.BotEntries;
import io.github.noncontextual.playerecho.army.EntryStore;
import io.github.noncontextual.playerecho.army.PackArmies;
import io.github.noncontextual.playerecho.army.PackDefs;
import io.github.noncontextual.playerecho.army.Players;
import io.github.noncontextual.playerecho.army.PresetCatalog;
import io.github.noncontextual.playerecho.boss.GateSkillRunner;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.deploy.GateSkills;
import io.github.noncontextual.playerecho.kits.Abilities;
import io.github.noncontextual.playerecho.kits.FactionDefs;
import io.github.noncontextual.playerecho.kits.KitIds;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * pecho_ui_1214 §3 主面板只读目录的行（皮肤、ID、其他属性、特殊技能、编制）：只读注册表与本人分区，不碰菜单，单测直接调。
 * 皮肤、ID、其他属性是 PresetCatalog 的条目，筛选同 PanelCatalog.FILTER_KEYS（含在用中），按 XXX 折叠；
 * 信物、编制只分预设 / 数据包，编制按军队（数据包按命名空间）折叠；特殊技能不分组
 */
public final class HomeCatalogs {
    private HomeCatalogs() {}

    public enum Kind {
        SKINS(EntryStore.SKINS), NAMES(EntryStore.RULES), TRAITS(EntryStore.BOTS), ABILITIES(null), SQUADS(null);

        /** 条目来自 PresetCatalog 的那一类表；null = 不是 */
        public final EntryStore.Table<?> table;

        Kind(EntryStore.Table<?> table) { this.table = table; }
    }

    public static final String PRESET = "preset", PACK = PresetCatalog.Entry.PACK;
    /** 编制的 46 筛选（lang filter.*） */
    static final List<String> SOURCE_FILTERS = List.of("all", PRESET, PACK);

    /** group = 筛选组；fold = 折叠键（null 不折叠）；icon = 物品注册 id（null 用页面默认）；lines = 说明行 */
    public record Row(Ref key, String name, String group, String fold, String icon, List<String> lines) {
        Row(String ref, String name, String group, String fold, String icon, List<String> lines) {
            this(new Ref(ref), name, group, fold, icon, lines);
        }
    }

    /** 46 的类别键 */
    public static List<String> filters(Kind k) {
        if (k.table != null) return PanelCatalog.FILTER_KEYS;
        return k == Kind.ABILITIES ? List.of() : SOURCE_FILTERS;
    }

    public static List<Row> rows(Kind k, UUID owner, int filter) {
        return switch (k) {
            case SKINS, NAMES -> entries(k, owner, filter, e -> BotFields.origin(e.key().id()) == null ? List.of() : List.of(BotFields.origin(e.key().id())));
            case TRAITS -> traits(owner, filter);
            case ABILITIES -> abilities();
            case SQUADS -> keep(squads(owner), filter);
        };
    }

    private static List<Row> entries(Kind k, UUID owner, int filter, java.util.function.Function<PresetCatalog.Entry, List<String>> lines) {
        List<Row> out = new ArrayList<>();
        for (var e : PanelCatalog.rows(owner, k.table, filter, false)) out.add(new Row(e.key().id(), e.name(), e.group(), e.family(), e.header().icon(), lines.apply(e)));
        return out;
    }

    private static List<Row> keep(List<Row> rows, int filter) {
        if (filter <= 0 || filter >= SOURCE_FILTERS.size()) return rows;
        String g = SOURCE_FILTERS.get(filter);
        return rows.stream().filter(r -> g.equals(r.group())).toList();
    }

    // ---------------- 其他属性（Bot 上的非战斗字段，ontology §1.1） ----------------

    private static List<Row> traits(UUID owner, int filter) {
        var entries = Players.entries(owner);
        List<Row> out = new ArrayList<>();
        for (var e : PanelCatalog.rows(owner, EntryStore.BOTS, filter, false)) {
            BotEntries.Bot b = entries.bot(e.key().id());
            if (b == null) continue;
            var t = b.traits();
            out.add(new Row(e.key().id(), e.name(), e.group(), e.family(), t.icon(), List.of(
                    "称呼：" + b.name(),
                    "图标：" + (t.icon() == null ? "皮肤头像" : t.icon()),
                    "首领信物触发时，是否坠入虚空：" + yes(t.tokenBound()),
                    "图腾救活后，是否撤回待命：" + yes(t.totemRecall()))));
        }
        return out;
    }

    // ---------------- 特殊技能（ontology §5） ----------------

    private static List<Row> abilities() {
        List<String> armies = armies();
        List<Row> out = new ArrayList<>();
        for (var a : Abilities.all()) {
            List<String> lines = new ArrayList<>();
            lines.add(a.effect());
            lines.add("设置需要：" + source(a.configure()) + "；使用需要：" + source(a.use()));
            if (a.member()) lines.add("军队成员也能使用：冷却 " + a.cooldown() + " tick，射程 " + fmt(a.minRange()) + "–" + fmt(a.maxRange()) + " 格");
            List<String> on = new ArrayList<>();
            for (String army : armies) if (Abilities.offered(army, a.id())) on.add(FactionDefs.name(army));
            lines.add("已启用这项能力的军队：" + (on.isEmpty() ? "无" : String.join("、", on)));
            if (Abilities.NETHER_GATE.equals(a.id())) for (var s : GateSkills.Skill.values()) {
                List<String> use = new ArrayList<>();
                for (String army : armies) if (GateSkillRunner.config(army).uses(s)) use.add(FactionDefs.name(army));
                lines.add("门技能 " + gateSkill(s) + "：" + (use.isEmpty() ? "无" : String.join("、", use)));
            }
            out.add(new Row("ability:" + a.id(), a.label(), null, null, null, List.copyOf(lines)));
        }
        return out;
    }

    // ---------------- 军队 ----------------

    /** 一支军队的能力、事件规则、门技能、出兵方式、敌对（军队页用） */
    static List<String> armyLines(String army) {
        List<String> out = new ArrayList<>();
        List<String> on = new ArrayList<>();
        for (var a : Abilities.all()) if (Abilities.offered(army, a.id())) on.add(a.label());
        out.add("能力：" + (on.isEmpty() ? "无" : String.join("、", on)));
        JsonObject file = ContentRegistry.get().configuredFaction(army);
        List<String> events = file == null ? List.of() : FactionDefs.strings(file, "events");
        out.add("事件规则：" + (events.isEmpty() ? "无" : String.join("、", events)));
        var gate = GateSkillRunner.config(army);
        List<String> use = new ArrayList<>();
        for (var s : GateSkills.Skill.values()) if (gate.uses(s)) use.add(gateSkill(s));
        out.add("门技能：" + (use.isEmpty() ? "无" : String.join("、", use) + "；出兵节奏：" + (gate.deploy() == io.github.noncontextual.playerecho.deploy.GateSkills.Deploy.PAIRS ? "成对" : "单波") + "，每批最多 " + gate.gates() + " 座门"));
        List<String> enemies = new ArrayList<>();
        if (file != null && file.get("enemies") instanceof JsonObject e)
            for (String key : List.of("factions", "teams", "mobs")) enemies.addAll(FactionDefs.strings(e, key));
        out.add("敌对：" + (enemies.isEmpty() ? "无" : String.join("、", enemies)));
        return out;
    }

    // ---------------- 编制（protocols_1217 §4） ----------------

    private static List<Row> squads(UUID owner) {
        List<Row> out = new ArrayList<>();
        for (String ref : PackArmies.squadRefs()) {
            JsonObject squad = FactionDefs.squadFile(ref);
            if (squad == null || !(squad.get("positions") instanceof com.google.gson.JsonArray positions)) continue;
            List<String> lines = new ArrayList<>();
            int total = 0;
            for (JsonElement raw : positions) {
                JsonObject row = raw.getAsJsonObject();
                int count = row.get("count").getAsInt();
                int field = row.has("field") ? row.get("field").getAsInt() : count;
                total += count;
                lines.add(row.get("id").getAsString() + "：" + FactionTemplateCards.botName(owner, row.get("bot").getAsString()) + "，总数 " + count + "，同时在场 " + field);
            }
            lines.addFirst("共 " + total + " 名");
            String name = squad.get("name") instanceof com.google.gson.JsonPrimitive n ? n.getAsString() : ref;
            var header = PackDefs.header(PackArmies.SQUADS, ref);
            out.add(new Row(ref, FactionTemplateCards.packName(owner, PackArmies.SQUADS, ref, name), group(ref),
                    header != null && header.group() != null ? "pack-group:" + header.group() : squadFold(ref), header == null ? null : header.icon(), List.copyOf(lines)));
        }
        return out;
    }

    /** 编制按军队折叠：preset:&lt;军队&gt;/&lt;名字&gt; → preset:&lt;军队&gt;，数据包按命名空间 */
    static String squadFold(String ref) {
        if (ref.startsWith(KitIds.PRESET)) {
            int slash = ref.indexOf('/');
            return slash < 0 ? ref : ref.substring(0, slash);
        }
        int colon = ref.indexOf(':');
        return colon < 0 ? ref : ref.substring(0, colon);
    }

    // ---------------- 共用 ----------------

    /** 内置军队（注册表顺序）加已发布的数据包军队；个人军、从属军不列 */
    static List<String> armies() {
        Set<String> out = new LinkedHashSet<>(ContentRegistry.get().factionIds());
        out.addAll(ContentRegistry.packArmyIds());
        return List.copyOf(out);
    }

    private static String group(String ref) {
        return ref.startsWith(KitIds.PRESET) || ContentRegistry.get().factionIds().contains(ref) ? PRESET : PACK;
    }

    private static final Map<GateSkills.Skill, String> GATE_SKILLS = Map.of(GateSkills.Skill.REFILL, "维持补兵", GateSkills.Skill.POP_WAVE, "图腾弹出波",
            GateSkills.Skill.RAID, "突袭", GateSkills.Skill.ANTI_AIR, "防空门");

    private static String gateSkill(GateSkills.Skill s) {
        return GATE_SKILLS.get(s);
    }

    private static String source(Abilities.Source s) {
        return switch (s) {
            case NONE -> "无";
            case TOKEN -> "信物";
            case ITEM -> "物品";
            case MEMBER -> "成员授权";
        };
    }

    private static String yes(boolean b) {
        return b ? "是" : "否";
    }

    private static String fmt(double d) {
        return d == Math.rint(d) ? Integer.toString((int) d) : Double.toString(d);
    }
}
