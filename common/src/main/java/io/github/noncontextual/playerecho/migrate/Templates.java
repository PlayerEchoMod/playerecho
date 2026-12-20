package io.github.noncontextual.playerecho.migrate;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

/**
 * 自建召唤模板 schema 4（rc.4：编队 era、treatment / reserve 行）→ 5（编队 preset、现行位置行）：
 * era 按 key_aliases.json eras 换领袖 id；行按模板军队与时期换；预备行并进主行后，领袖配方 positions 与 entrances 跟着改行号
 */
final class Templates {
    static final int LEGACY = 4, CURRENT = 5;

    private Templates() {}

    static void migrate(JsonObject template, Report report, String where) {
        String army = Legacy.text(template, "army");
        if (template.get("squads") instanceof JsonArray squads)
            for (int i = 0; i < squads.size(); i++) if (squads.get(i) instanceof JsonObject squad) squad(squad, army, report, where + ".squads[" + i + "]");
        if (template.get("settings") instanceof JsonObject settings && settings.remove("roleSkills") instanceof JsonArray old) {
            JsonArray grants = settings.get(WorldMigration.MEMBER_GRANTS) instanceof JsonArray a ? a : new JsonArray();
            for (JsonElement k : old) {
                String grant = k instanceof JsonPrimitive p && p.isString() ? Legacy.grant(p.getAsString()) : null;
                if (grant == null) report.unresolved(where + ".settings.roleSkills", String.valueOf(k));
                else if (!grants.contains(new JsonPrimitive(grant))) grants.add(grant);
            }
            settings.add(WorldMigration.MEMBER_GRANTS, grants);
        }
        template.addProperty("schema", CURRENT);
        report.count("自建召唤模板");
    }

    private static void squad(JsonObject squad, String army, Report report, String where) {
        String era = squad.remove("era") instanceof JsonPrimitive p && p.isString() ? p.getAsString() : null;
        if (era != null && !squad.has("preset")) {
            String leader = Legacy.era(army, era);
            if (leader != null) squad.addProperty("preset", leader);
            else report.unresolved(where + ".era", "时期 " + era + " 没有对应的领袖");
        }
        if (squad.get("positions") instanceof JsonArray rows) WorldMigration.positions(squad, rows, army, era, report, where);
    }
}
