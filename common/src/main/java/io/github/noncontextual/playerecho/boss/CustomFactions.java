package io.github.noncontextual.playerecho.boss;

import io.github.noncontextual.playerecho.army.Positions;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.kits.FactionDefs;
import io.github.noncontextual.playerecho.unit.Position;
import io.github.noncontextual.playerecho.world.WorldState;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;

public final class CustomFactions {
    private static final String KEY = "factionTemplates", OVERRIDES = "factionOverrides", TEMPLATES = "templates", FACTIONS = "factions",
            SQUADS = "squads", POSITIONS = "positions";

    private CustomFactions() {}

    public static String validName(String value) {
        if (value == null) return null;
        String name = value.strip();
        return name.isEmpty() || name.length() > 50 || name.indexOf('§') >= 0
                || name.chars().anyMatch(Character::isISOControl) ? null : name;
    }

    public static List<FactionTemplate> list(UUID owner) {
        return readRows(WorldState.players().read(owner).getAsJsonObject(KEY), owner.toString());
    }

    /** 预设在前（文件顺序），后接本人自建；阵营目录、召唤目录、生成页「阵营预设」共用 */
    public static List<FactionTemplate> templates(UUID owner) {
        var all = new ArrayList<>(FactionTemplateLoader.builtins());
        all.addAll(list(owner));
        return List.copyOf(all);
    }

    /** 预设或本人自建模板；没有为 null */
    public static FactionTemplate find(UUID owner, String id) {
        for (var template : templates(owner)) if (template.id().equals(id)) return template;
        return null;
    }

    public static boolean save(UUID owner, FactionTemplate expected, FactionTemplate replacement) {
        if (expected == null && replacement == null || expected != null && replacement != null
                && !expected.id().equals(replacement.id())) return false;
        if (replacement != null && invalid(owner, replacement) != null) return false;
        return WorldState.players().edit(owner, root -> put(root, owner, expected, replacement));
    }

    /** 在 edit 的副本里换模板行（expected 不在了 = 过期） */
    private static boolean put(JsonObject root, UUID owner, FactionTemplate expected, FactionTemplate replacement) {
        if (!root.has(KEY)) root.add(KEY, new JsonObject());
        var rows = root.getAsJsonObject(KEY);
        String id = expected == null ? replacement.id() : expected.id();
        if (expected == null ? rows.has(id) : !readRows(rows, owner.toString()).contains(expected)) return false;
        if (replacement == null) rows.remove(id);
        else rows.add(id, FactionTemplateLoader.encode(replacement));
        return true;
    }

    private static String invalid(UUID owner, FactionTemplate template) {
        try {
            FactionTemplateLoader.parse(FactionTemplateLoader.encode(template));
            return null;
        } catch (RuntimeException invalid) {
            ModLog.dataFailure(KEY + "." + owner + "." + template.id(), invalid);
            return invalid.getMessage();
        }
    }

    /**
     * pecho_ui_1214 §8 阵营页的一次编辑：模板（预设结构只读）、本模板的个人覆盖 factionOverrides.templates[id]（squads[队序].positions 按 id 的
     * {bot, count} 补丁）、阵营级 factionOverrides.factions（[阵营].replace[兵种] / remove）。三者在 {@link #write} 同一次写入
     */
    public record Edit(FactionTemplate template, boolean custom, JsonObject patch, JsonObject factions) {
        public Edit {
            patch = patch.deepCopy();
            factions = factions.deepCopy();
        }

        /** 按草稿里的覆盖算出的模板（不读存档） */
        public FactionTemplate effective() {
            var templates = new JsonObject();
            templates.add(template.id(), patch);
            var overrides = new JsonObject();
            overrides.add(TEMPLATES, templates);
            overrides.add(FACTIONS, factions);
            var root = new JsonObject();
            root.add(OVERRIDES, overrides);
            return template.effective(root);
        }

        public Edit with(FactionTemplate updated) {
            return new Edit(updated, custom, patch, factions);
        }

        public Edit withFactions(JsonObject updated) {
            return new Edit(template, custom, patch, updated);
        }

        public Edit withSquad(int squad, FactionTemplate.Squad updated) {
            return with(template.withSquad(squad, updated));
        }

        /** 第 squad 队 id 行的补丁 {bot?, count?}；没有为 null */
        public JsonObject row(int squad, String id) {
            if (!(patch.get(SQUADS) instanceof JsonArray squads) || squad >= squads.size()
                    || !(squads.get(squad) instanceof JsonObject group) || !(group.get(POSITIONS) instanceof JsonArray rows)) return null;
            for (var raw : rows)
                if (raw instanceof JsonObject row && id.equals(row.get("id").getAsString())) return row.getAsJsonObject("value").deepCopy();
            return null;
        }

        /** 改 id 行补丁的一项；value = null 清这一项，key = null 或行空了整行去掉 */
        public Edit patch(int squad, String id, String key, JsonElement value) {
            var copy = patch.deepCopy();
            var squads = copy.get(SQUADS) instanceof JsonArray a ? a : new JsonArray();
            while (squads.size() <= squad) squads.add(new JsonObject());
            var group = squads.get(squad).getAsJsonObject();
            var rows = group.get(POSITIONS) instanceof JsonArray r ? r : new JsonArray();
            int at = -1;
            for (int i = 0; i < rows.size(); i++) if (id.equals(rows.get(i).getAsJsonObject().get("id").getAsString())) at = i;
            if (at < 0) {
                var row = new JsonObject();
                row.addProperty("id", id);
                row.add("value", new JsonObject());
                rows.add(row);
                at = rows.size() - 1;
            }
            var data = rows.get(at).getAsJsonObject().getAsJsonObject("value");
            if (key != null && value == null) data.remove(key);
            else if (key != null) data.add(key, value);
            if (key == null || data.isEmpty()) rows.remove(at);
            if (rows.isEmpty()) group.remove(POSITIONS);
            else group.add(POSITIONS, rows);
            while (!squads.isEmpty() && squads.get(squads.size() - 1).getAsJsonObject().isEmpty()) squads.remove(squads.size() - 1);
            if (squads.isEmpty()) copy.remove(SQUADS);
            else copy.add(SQUADS, squads);
            return new Edit(template, custom, copy, factions);
        }

        /** 删第 squad 队：结构与按队序的补丁一起前移 */
        public Edit removeSquad(int squad) {
            var squads = new ArrayList<>(template.squads());
            squads.remove(squad);
            var copy = patch.deepCopy();
            if (copy.get(SQUADS) instanceof JsonArray a && squad < a.size()) a.remove(squad);
            return new Edit(template.withSquads(squads), custom, copy, factions);
        }

        /** 删一行：清本行入场和按 id 的补丁 */
        public Edit removeRow(int squad, Position row) {
            return withSquad(squad, template.squads().get(squad).update(row.count(0))).patch(squad, row.id(), null, null);
        }
    }

    /** 预设或本人自建的编辑起点；没有为 null */
    public static Edit edit(UUID owner, String id) {
        return edit(WorldState.players().read(owner), owner, id);
    }

    private static Edit edit(JsonObject root, UUID owner, String id) {
        FactionTemplate template = FactionTemplateLoader.builtin(id);
        boolean custom = template == null;
        if (custom) template = readRows(root.getAsJsonObject(KEY), owner.toString()).stream()
                .filter(row -> row.id().equals(id)).findFirst().orElse(null);
        if (template == null) return null;
        var overrides = root.get(OVERRIDES) instanceof JsonObject o ? o : new JsonObject();
        var patch = overrides.get(TEMPLATES) instanceof JsonObject t && t.get(id) instanceof JsonObject p ? p : new JsonObject();
        return new Edit(template, custom, patch, factions(root));
    }

    private static JsonObject factions(JsonObject root) {
        return root.get(OVERRIDES) instanceof JsonObject o && o.get(FACTIONS) instanceof JsonObject f ? f : new JsonObject();
    }

    /** 新空白自建模板：一支空队；阵营级替换取存档当前值 */
    public static Edit blank(UUID owner, String name) {
        UUID id = UUID.randomUUID();
        return new Edit(new FactionTemplate(id.toString(), name, FactionDefs.customArmy(id), List.of(),
                List.of(FactionTemplateLoader.emptySquad()), new JsonObject(), null), true, new JsonObject(),
                factions(WorldState.players().read(owner)));
    }

    /** 复制结果：pinned = 换军后默认会变而钉住原默认 Bot 的行数（各行都写明 Bot 后恒为 0），eras = 领袖 id 在新军里没有而清空的队数 */
    public record Copy(Edit edit, int pinned, int eras) {}

    /**
     * §8 复制预设定义（不烘入个人覆盖）：新 id、新 army、清别名，保留队序、行 id、命令、入场、配发与参数；领袖 id 在新军里没有就清空
     */
    public static Copy copy(UUID owner, FactionTemplate source, String name) {
        UUID id = UUID.randomUUID();
        String army = FactionDefs.customArmy(id);
        var presets = FactionDefs.leaderIds(army);
        var squads = new ArrayList<FactionTemplate.Squad>();
        int pinned = 0, cleared = 0;
        for (var squad : source.squads()) {
            String preset = squad.preset() != null && presets.contains(squad.preset()) ? squad.preset() : null;
            if (squad.preset() != null && preset == null) cleared++;
            squads.add(squad.withPreset(preset));
        }
        var template = new FactionTemplate(id.toString(), name, army, List.of(), squads, source.settings().deepCopy(), source.icon());
        return new Copy(new Edit(template, true, new JsonObject(), factions(WorldState.players().read(owner))), pinned, cleared);
    }

    /** 保存前校验原模板和覆盖后的结果：编码往返、含首领与预备合计 ≤700、人选悬空、固定名重复；null = 可存（空模板可存不可召） */
    public static String problem(UUID owner, Edit edit) {
        if (edit.custom()) {
            String bad = invalid(owner, edit.template());
            if (bad != null) return bad;
        }
        var effective = edit.effective();
        if (effective.size() > FactionTemplateLoader.MAX_MEMBERS) return "覆盖后人数超过 " + FactionTemplateLoader.MAX_MEMBERS;
        var names = new HashSet<String>();
        for (var squad : effective.squads()) {
            String no = Positions.check(squad.positions(), owner, names);
            if (no != null) return no;
        }
        return null;
    }

    /** 生成草稿与面板预设里选着这份模板的配置路径（删除前查）；没有为 null */
    private static String used(UUID owner, String id) {
        for (String key : List.of("strikeSettings", "panelPresets")) {
            var data = WorldState.playerData(key, owner);
            if (data != null && data.toString().contains("\"" + id + "\"")) return key;
        }
        return null;
    }

    /**
     * 同一次写入模板与覆盖：expected = null 新建自建，revised = null 删除自建（连同本模板补丁；有配置在用则拒绝）。
     * 写入副本里先复验存档当前值仍等于 expected。null = 成功，否则原因
     */
    public static String write(UUID owner, Edit expected, Edit revised) {
        return write(owner, expected, revised, expected == null ? null : expected.factions());
    }

    /** 新建（expected == null）时 opened = 打开草稿那刻的兵种替换表：存档里的表变了才算过期，草稿自己改了表不算 */
    public static String write(UUID owner, Edit expected, Edit revised, JsonObject opened) {
        Edit any = revised == null ? expected : revised;
        if (any == null || expected != null && revised != null && !expected.template().id().equals(revised.template().id())
                || revised == null && !expected.custom()) return "阵营已更新";
        String no = revised != null ? problem(owner, revised) : used(owner, expected.template().id());
        if (no != null) return no;
        String id = any.template().id();
        String[] why = {"存档写入失败"};
        boolean ok = WorldState.players().edit(owner, root -> {
            Edit now = edit(root, owner, id);
            if (expected == null ? now != null || !factions(root).equals(opened) : !expected.equals(now)) {
                why[0] = "阵营已更新";
                return false;
            }
            if (any.custom() && !put(root, owner, expected == null ? null : expected.template(), revised == null ? null : revised.template()))
                return false;
            var overrides = root.get(OVERRIDES) instanceof JsonObject o ? o : new JsonObject();
            var templates = overrides.get(TEMPLATES) instanceof JsonObject t ? t : new JsonObject();
            if (revised == null || revised.patch().isEmpty()) templates.remove(id);
            else templates.add(id, revised.patch());
            if (templates.isEmpty()) overrides.remove(TEMPLATES);
            else overrides.add(TEMPLATES, templates);
            if (revised != null && revised.factions().isEmpty()) overrides.remove(FACTIONS);
            else if (revised != null) overrides.add(FACTIONS, revised.factions());
            if (overrides.isEmpty()) root.remove(OVERRIDES);
            else root.add(OVERRIDES, overrides);
            return true;
        });
        return ok ? null : why[0];
    }

    /** 有个人覆盖的模板 id（内置、数据包、自建都在内） */
    static List<String> patched(JsonObject root) {
        return keys(root, TEMPLATES);
    }

    /** 有兵种替换的军队 id */
    static List<String> replaced(JsonObject root) {
        return keys(root, FACTIONS);
    }

    private static List<String> keys(JsonObject root, String part) {
        return root.get(OVERRIDES) instanceof JsonObject all && all.get(part) instanceof JsonObject rows ? List.copyOf(rows.keySet()) : List.of();
    }

    /** 去掉一份模板的补丁 */
    static void unpatch(JsonObject root, String template) {
        remove(root, TEMPLATES, template);
    }

    /** 去掉一支军队的兵种替换 */
    static void unreplace(JsonObject root, String army) {
        remove(root, FACTIONS, army);
    }

    private static void remove(JsonObject root, String part, String id) {
        if (!(root.get(OVERRIDES) instanceof JsonObject all) || !(all.get(part) instanceof JsonObject rows)) return;
        rows.remove(id);
        if (rows.isEmpty()) all.remove(part);
        if (all.isEmpty()) root.remove(OVERRIDES);
    }

    private static List<FactionTemplate> readRows(JsonObject rows, String ownerId) {
        if (rows == null) return List.of();
        var result = new ArrayList<FactionTemplate>();
        for (var row : rows.entrySet()) {
            try {
                var template = FactionTemplateLoader.parse(row.getValue().getAsJsonObject());
                var id = UUID.fromString(row.getKey());
                if (!template.id().equals(id.toString()) || !template.army().equals(FactionDefs.customArmy(id)))
                    throw new IllegalArgumentException("Saved faction template identity mismatch");
                result.add(template);
            } catch (RuntimeException invalid) {
                ModLog.dataFailure(KEY + "." + ownerId + "." + row.getKey(), invalid);
            }
        }
        return List.copyOf(result);
    }
}
