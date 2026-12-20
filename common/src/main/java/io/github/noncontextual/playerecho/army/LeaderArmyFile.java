package io.github.noncontextual.playerecho.army;

import io.github.noncontextual.playerecho.kits.Abilities;
import io.github.noncontextual.playerecho.unit.UnitOrders.Pt;
import io.github.noncontextual.playerecho.unit.UnitOrders.Pts;
import io.github.noncontextual.playerecho.world.BlockPreference;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.world.SettingKey;
import io.github.noncontextual.playerecho.brain.core.Ceremony;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/** 军队存档的读写 */
public final class LeaderArmyFile {
    private final LeaderArmy army;

    LeaderArmyFile(LeaderArmy army) {
        this.army = army;
    }

    public JsonObject json() {
        JsonObject o = new JsonObject();
        JsonArray sq = new JsonArray();
        for (Squad s : army.squads) sq.add(s.json());
        o.add("squads", sq);
        JsonObject mem = new JsonObject();
        for (Map.Entry<String, Integer> e : army.members.entrySet()) mem.addProperty(e.getKey(), e.getValue());
        o.add("members", mem);
        if (!army.allies.isEmpty()) {
            JsonArray al = new JsonArray();
            for (UUID id : army.allies) al.add(id.toString());
            o.add("allies", al);
        }
        if (!army.hostile.isEmpty()) {
            JsonArray h = new JsonArray();
            for (String id : army.hostile) h.add(id);
            o.add("hostile", h);
        }
        if (army.preset != null) o.addProperty("preset", army.preset);
        if (army.represented != null) o.add("representedArmy", LeaderArmy.saveGrant(army.represented));
        JsonObject et = new JsonObject();
        army.enemyTeams.forEach((t, l) -> et.addProperty(t, l.key()));
        o.add("enemyTeams", et);
        if (!army.enemyPlayers.isEmpty()) {
            JsonObject ep = new JsonObject();
            army.enemyPlayers.forEach((id, l) -> {
                JsonObject row = new JsonObject();
                row.addProperty("level", l.key());
                if (army.enemyPlayerNames.containsKey(id)) row.addProperty("name", army.enemyPlayerNames.get(id));
                ep.add(id.toString(), row);
            });
            o.add("enemyPlayers", ep);
        }
        JsonObject pts = new JsonObject();
        for (Map.Entry<String, Pts> e : army.points.entrySet()) {
            JsonObject q = new JsonObject();
            Pts p = e.getValue();
            putMap(q, "hold", p.hold);
            putMap(q, "free", p.free);
            putMap(q, "local", p.local);
            if (p.slot != null) q.add("slot", p.slot.json());
            if (p.freeAt != null) q.add("freeAt", p.freeAt.json());
            if (p.travel) q.addProperty("travel", true);
            pts.add(e.getKey(), q);
        }
        o.add("points", pts);
        o.addProperty("nextId", army.nextId);
        if (army.parent != null) o.addProperty("parent", army.parent);
        o.addProperty(SettingKey.IDLEFILL.save, army.idlefill);
        if (army.automation) o.addProperty(SettingKey.AUTOMATION.save, true);
        if (army.gateDest != null) o.add("gateDest", army.gateDest.json());
        if (!army.grants.isEmpty()) {
            JsonArray rs = new JsonArray();
            for (String k : army.grants) rs.add(k);
            o.add(SettingKey.ROLE_SKILL.save, rs);
        }
        if (!army.maintain.isEmpty()) {
            JsonObject m = new JsonObject();
            army.maintain.forEach(m::addProperty);
            o.add(LeaderArmy.MAINTAIN, m);
        }
        if (army.maintainPlan != null) o.addProperty(LeaderArmy.MAINTAIN_PLAN, army.maintainPlan);
        o.addProperty(SettingKey.TERRAIN.save, army.terrain);
        if (!army.squadTerrain.isEmpty()) {
            JsonObject st = new JsonObject();
            for (var e : army.squadTerrain.entrySet()) st.addProperty(String.valueOf(e.getKey()), e.getValue());
            o.add(LeaderArmy.SQUAD_TERRAIN, st);
        }
        for (String key : List.of(LeaderArmy.SQUAD_DIG, LeaderArmy.SQUAD_PLACE)) {
            Map<Integer, Boolean> table = key.equals(LeaderArmy.SQUAD_DIG) ? army.squadDig : army.squadPlace;
            if (!table.isEmpty()) {
                JsonObject values = new JsonObject();
                table.forEach((n, allowed) -> values.addProperty(String.valueOf(n), allowed));
                o.add(key, values);
            }
        }
        JsonObject cer = new JsonObject();
        for (int n = 0; n < army.ceremonies.length; n++) if (!army.ceremonies[n].equals(Ceremony.DEFAULT)) cer.add(String.valueOf(n), army.ceremonies[n].json());
        o.add("ceremonies", cer);
        JsonObject eq = new JsonObject();
        for (int n = 0; n < army.equips.length; n++) if (!army.equips[n].equals(Ceremony.Equip.DEFAULT)) eq.add(String.valueOf(n), army.equips[n].json());
        o.add("equips", eq);
        o.add(SettingKey.BLOCK.save, army.blockPreference.json());
        if (!army.squadBlocks.isEmpty()) o.add(LeaderArmy.SQUAD_BLOCKS, BlockPreference.tableJson(army.squadBlocks));
        if (!army.activeTargets.isEmpty()) {
            JsonArray targets = new JsonArray();
            for (String id : army.activeTargets) targets.add(id);
            o.add("activeTargets", targets);
        }
        if (!army.primaryPick.primary.isEmpty()) {
            JsonObject pr = new JsonObject(), names = new JsonObject();
            for (var e : army.primaryPick.primary.entrySet()) {
                JsonArray ids = new JsonArray();
                for (UUID id : e.getValue()) {
                    ids.add(id.toString());
                    if (army.primaryNames.containsKey(id)) names.addProperty(id.toString(), army.primaryNames.get(id));
                }
                pr.add(String.valueOf(e.getKey()), ids);
            }
            o.add("primary", pr);
            o.add("primaryNames", names);
        }
        if (!army.placed.isEmpty()) {
            JsonArray pl = new JsonArray();
            for (String n : army.placed) pl.add(n);
            o.add("placed", pl);
        }
        return o;
    }

    static void putMap(JsonObject q, String k, Map<String, Pt> m) {
        if (m.isEmpty()) return;
        JsonObject o = new JsonObject();
        for (Map.Entry<String, Pt> e : m.entrySet()) o.add(e.getKey(), e.getValue().json());
        q.add(k, o);
    }

    static void readMap(JsonObject q, String k, Map<String, Pt> m) {
        if (q.has(k)) for (Map.Entry<String, JsonElement> e : q.getAsJsonObject(k).entrySet()) {
            Pt p = Pt.of(e.getValue(), "leaderOrders.points." + k);
            if (p != null) m.put(e.getKey(), p);
        }
    }

    public static final String CEASEFIRE = "ceasefire";
    /**
     * 这名兵编队的按键与朝向（stance_v3：设了一直生效，没有「开着」这一说）：只属于一支军队时为所在编队的那一份，否则默认。
     * 不在军队里或同名出现在几支军队里都是默认
     */
    static Ceremony ceremonyFor(String name) {
        String key = name.toLowerCase(Locale.ROOT);
        LeaderArmy owner = owner(key);
        return owner == null ? Ceremony.DEFAULT : owner.ceremony(owner.members.get(key));
    }

    static LeaderArmy owner(String key) {
        LeaderArmy owner = null;
        for (LeaderArmy army : LeaderArmy.ARMIES.values()) if (army.members.containsKey(key)) {
            if (owner != null) return null;
            owner = army;
        }
        return owner;
    }

    public void read(JsonObject o) {
        for (Squad s : army.squads) {
            s.reset();
            s.seq = 0;
        }
        army.members.clear();
        army.allies.clear();
        if (o.get("allies") instanceof JsonArray al) for (JsonElement id : al) try {
            army.allies.add(UUID.fromString(id.getAsString()));
        } catch (RuntimeException bad) {
            ModLog.dataFailure("leaderArmies." + army.faction + ".allies", bad);
        }
        army.hostile.clear();
        if (o.get("hostile") instanceof JsonArray h) for (JsonElement id : h) if (id.isJsonPrimitive()) army.hostile.add(id.getAsString());
        army.readEnemies(o);
        ArmyHostility.hostileChanged();
        army.preset = LeaderArmy.ROOT_KEYED.equals(army.faction) ? null : o.get("preset") instanceof com.google.gson.JsonPrimitive saved && saved.isString() ? saved.getAsString() : null;
        army.represented = o.get("representedArmy") instanceof JsonObject role ? LeaderArmy.readGrant(role) : null;
        army.points.clear();
        army.placed.clear();
        army.idlefill = true;
        army.automation = false;
        var dest = o.has("gateDest") ? io.github.noncontextual.playerecho.deploy.GateRoute.read(o.get("gateDest")) : null;
        army.gateDest = dest == null || dest.kind() == io.github.noncontextual.playerecho.deploy.GateRoute.Kind.RANDOM ? null : dest;
        army.maintain.clear();
        army.maintainPlan = o.get(LeaderArmy.MAINTAIN_PLAN) instanceof com.google.gson.JsonPrimitive plan && plan.isString() ? plan.getAsString() : null;
        if (o.get(LeaderArmy.MAINTAIN) instanceof JsonObject m) for (var e : m.entrySet())
            if (e.getValue() instanceof com.google.gson.JsonPrimitive n && n.isNumber() && n.getAsInt() >= 0) army.maintain.put(e.getKey(), n.getAsInt());
        army.grants.clear();
        if (o.get(SettingKey.ROLE_SKILL.save) instanceof JsonArray rs) for (JsonElement k : rs)
            if (k instanceof com.google.gson.JsonPrimitive kp && kp.isString() && Abilities.grantAbility(kp.getAsString()) != null) army.grants.add(kp.getAsString());
        army.terrain = !o.has(SettingKey.TERRAIN.save) || o.get(SettingKey.TERRAIN.save).getAsBoolean();
        army.squadTerrain.clear();
        army.squadTerrain.putAll(LeaderArmy.readTerrainTable(o.get(LeaderArmy.SQUAD_TERRAIN), LeaderArmy.SQUAD_TERRAIN));
        army.squadDig.clear(); army.squadDig.putAll(LeaderArmy.readTerrainTable(o.get(LeaderArmy.SQUAD_DIG), LeaderArmy.SQUAD_DIG));
        army.squadPlace.clear(); army.squadPlace.putAll(LeaderArmy.readTerrainTable(o.get(LeaderArmy.SQUAD_PLACE), LeaderArmy.SQUAD_PLACE));
        java.util.Arrays.fill(army.ceremonies, Ceremony.DEFAULT);
        if (o.get("ceremonies") instanceof JsonObject all) for (var e : all.entrySet()) try {
            int n = Integer.parseInt(e.getKey());
            if (n >= 0 && n < army.ceremonies.length) army.ceremonies[n] = Ceremony.read(e.getValue());
        } catch (RuntimeException bad) {
            ModLog.dataFailure("leaderArmies." + army.faction + ".ceremonies", bad);
        }
        java.util.Arrays.fill(army.equips, Ceremony.Equip.DEFAULT);
        if (o.get("equips") instanceof JsonObject eqs) for (var e : eqs.entrySet()) try {
            int n = Integer.parseInt(e.getKey());
            if (n >= 0 && n < army.equips.length && e.getValue() instanceof JsonObject row && LeaderArmy.EQUIP_ITEM_KEYS.containsAll(row.keySet()))
                army.equips[n] = Ceremony.Equip.read(row);
        } catch (NumberFormatException bad) {
            ModLog.dataFailure("leaderArmies." + army.faction + ".equips", bad);
        }
        army.blockPreference = BlockPreference.read(o.get(SettingKey.BLOCK.save));
        army.squadBlocks.clear();
        army.squadBlocks.putAll(BlockPreference.readTable(o.get(LeaderArmy.SQUAD_BLOCKS), Squad.COUNT));
        army.activeTargets.clear();
        army.counter.reset();
        army.leaderTargets.reset();
        readPrimary(o, army.primaryPick.primary, army.primaryNames);
        JsonArray sq = o.get("squads") instanceof JsonArray rows ? rows : new JsonArray();
        for (int i = 0; i < Math.min(sq.size(), Squad.COUNT); i++) if (sq.get(i).isJsonObject()) army.squads[i].read(sq.get(i).getAsJsonObject());
        if (o.has("members")) for (Map.Entry<String, JsonElement> e : o.getAsJsonObject("members").entrySet()) {
            int n = e.getValue().getAsInt();
            if (n >= 0 && n < Squad.COUNT) army.members.put(e.getKey(), n);
        }
        if (o.has("points")) for (Map.Entry<String, JsonElement> e : o.getAsJsonObject("points").entrySet()) {
            JsonObject q = e.getValue().getAsJsonObject();
            Pts p = new Pts();
            readMap(q, "hold", p.hold);
            readMap(q, "free", p.free);
            readMap(q, "local", p.local);
            p.slot = Pt.of(q.get("slot"), "leaderOrders.points.slot");
            p.freeAt = Pt.of(q.get("freeAt"), "leaderOrders.points.freeAt");
            p.travel = q.has("travel") && q.get("travel").getAsBoolean();
            army.points.put(e.getKey(), p);
        }
        army.nextId = o.has("nextId") ? o.get("nextId").getAsLong() : 1;
        army.parent = o.get("parent") instanceof com.google.gson.JsonPrimitive up && up.isString() ? up.getAsString() : null;
        LeaderArmy.epoch++;
        army.idlefill = !o.has(SettingKey.IDLEFILL.save) || o.get(SettingKey.IDLEFILL.save).getAsBoolean();
        army.automation = o.get(SettingKey.AUTOMATION.save) instanceof com.google.gson.JsonPrimitive auto && auto.isBoolean() && auto.getAsBoolean();
        if (o.get("activeTargets") instanceof JsonArray targets) for (var target : targets)
            if (target instanceof com.google.gson.JsonPrimitive p && p.isString() && p.getAsString().matches("[a-z0-9_.-]+:[a-z0-9_./-]+"))
                army.activeTargets.add(p.getAsString());
        army.placed.clear();
        if (o.get("placed") instanceof JsonArray pl) for (JsonElement e : pl) if (army.members.get(e.getAsString()) instanceof Integer n && Squad.isPool(n)) army.placed.add(e.getAsString());
    }

    /** 首要目标（stance_v3 §6 primary）：编队号 → [UUID…]，坏项跳过 */
    static void readPrimary(JsonObject o, Map<Integer, java.util.Set<UUID>> out, Map<UUID, String> names) {
        out.clear();
        names.clear();
        if (!(o.get("primary") instanceof JsonObject pr)) return;
        for (var e : pr.entrySet()) {
            int n;
            try {
                n = Integer.parseInt(e.getKey());
            } catch (NumberFormatException bad) {
                ModLog.dataFailure("primary", bad);
                continue;
            }
            if (n < 0 || n >= Squad.COUNT || !(e.getValue() instanceof JsonArray ids)) continue;
            java.util.Set<UUID> set = new java.util.LinkedHashSet<>();
            for (JsonElement id : ids) if (id instanceof com.google.gson.JsonPrimitive p && p.isString()) try {
                set.add(UUID.fromString(p.getAsString()));
            } catch (IllegalArgumentException bad) {
                ModLog.dataFailure("primary." + n, bad);
            }
            if (!set.isEmpty()) out.put(n, set);
        }
        if (o.get("primaryNames") instanceof JsonObject nm) for (var e : nm.entrySet()) try {
            UUID id = UUID.fromString(e.getKey());
            if (e.getValue() instanceof com.google.gson.JsonPrimitive p && p.isString()) names.put(id, p.getAsString());
        } catch (IllegalArgumentException bad) {
            ModLog.dataFailure("primaryNames", bad);
        }
    }

    public static void load(JsonObject root) {
        LeaderArmy.ARMIES.clear();
        LeaderArmy.ORDERED = null;
        LeaderArmy.epoch++;
        ArmyHostility.anyHostile = false;
        if (root.has(LeaderArmy.KEY) && root.get(LeaderArmy.KEY).isJsonObject())
            for (Map.Entry<String, JsonElement> e : root.getAsJsonObject(LeaderArmy.KEY).entrySet())
                if (e.getValue().isJsonObject()) {
                    try {
                        LeaderArmy.of(e.getKey()).file.read(e.getValue().getAsJsonObject());
                    } catch (RuntimeException ex) {
                        // 存档里这支军队的数据坏了：丢掉它（编队回默认指令），不让整个存档读取失败
                        ModLog.dataFailure("leaderArmies." + e.getKey(), ex);
                        LeaderArmy.ARMIES.remove(e.getKey());
                        LeaderArmy.ORDERED = null;
        LeaderArmy.epoch++;
                    }
                }
    }
}
