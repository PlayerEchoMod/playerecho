package io.github.noncontextual.playerecho.world;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import java.util.List;

/** Portable preferences only. World identities and live transactions stay in the world document. */
public final class ConfigProjection {
    /** 整键共享的顶层键：SaveSchema 里 share = PORTABLE 的那些（AG1128 R9 S-T5） */
    private static final List<String> ROOT = SaveSchema.portable();
    private static final List<String> STRIKE = keys(List.of("kind","targetPlayer","targetName"), List.of(SettingKey.SHAPE,SettingKey.GATES,SettingKey.LAYERS,
            SettingKey.INTERVAL,SettingKey.PLACEMENT,SettingKey.DENSITY,SettingKey.HOVER_HEIGHT,SettingKey.CLOSE_ORDER,SettingKey.CLOSE_INTERVAL,
            SettingKey.DEPLOY,SettingKey.DEPLOY_WAVE,SettingKey.DEPLOY_GAP),
            List.of(SettingKey.TRANSPORT.save,"gateDelivery","pearlDelivery","fillScope","ceremonySquads","actionSquads"));
    private static final List<String> HORN=List.of("targetKind","targetPlayer");
    private static final List<String> ARMY=keys(List.of(),List.of(SettingKey.TERRAIN,SettingKey.SQUAD_TERRAIN,SettingKey.SQUAD_DIG,SettingKey.SQUAD_PLACE,
            SettingKey.BLOCK,SettingKey.SQUAD_BLOCK,SettingKey.IDLEFILL),List.of("ceremonies","equips","activeTargets","enemyTeams"));
    private ConfigProjection() {}

    private static List<String> keys(List<String> before, List<SettingKey> settings, List<String> after) {
        List<String> out = new java.util.ArrayList<>(before);
        for (SettingKey k : settings) out.add(k.save);
        out.addAll(after);
        return List.copyOf(out);
    }

    public static JsonObject extract(JsonObject world) {
        JsonObject out = new JsonObject();
        for (String key : ROOT) out.add(key,copy(world,key));
        JsonObject atmosphere=new JsonObject();
        boolean night=world.has("configurationAtmosphere") ? world.get("configurationAtmosphere").getAsBoolean()
                : world.get("atmosphere") instanceof JsonObject a && a.has("active") && a.get("active").getAsBoolean();
        atmosphere.addProperty("active",night);out.add("atmosphere",atmosphere);
        JsonObject strikes = new JsonObject();
        if (world.get("strikeSettings") instanceof JsonObject all)
            all.entrySet().forEach(e->{if(e.getValue() instanceof JsonObject s)strikes.add(e.getKey(),pick(s,STRIKE));});
        out.add("strikeSettings",strikes);
        JsonObject horns=new JsonObject();
        if(world.get("hornSettings") instanceof JsonObject all)
            all.entrySet().forEach(e->{if(e.getValue() instanceof JsonObject s)horns.add(e.getKey(),pick(s,HORN));});
        out.add("hornSettings",horns);
        JsonObject slots = new JsonObject();
        if (world.get("strikeSlots") instanceof JsonObject all) for (var player : all.entrySet()) {
            if (!(player.getValue() instanceof JsonObject mine)) continue;
            JsonObject clean = new JsonObject();
            for (var slot : mine.entrySet()) if (slot.getValue() instanceof JsonObject saved) {
                JsonObject s = pick(saved,List.of("name","savedAt","formation","difficulty","terrain"));
                s.entrySet().removeIf(e->e.getValue().isJsonNull());
                if(saved.get("settings") instanceof JsonObject settings) {
                    JsonObject portable=pick(settings,STRIKE);
                    portable.entrySet().removeIf(e->e.getValue().isJsonNull());
                    s.add("settings",portable);
                }
                clean.add(slot.getKey(),s);
            }
            slots.add(player.getKey(),clean);
        }
        out.add("strikeSlots",slots);
        JsonObject armies = new JsonObject();
        if (world.get("leaderOrders") instanceof JsonObject all) for (var entry : all.entrySet()) {
            if (!(entry.getValue() instanceof JsonObject army)) continue;
            JsonObject a = pick(army,ARMY);
            JsonArray squads = new JsonArray();
            if (army.get("squads") instanceof JsonArray list) for(JsonElement value:list)
                squads.add(value instanceof JsonObject s ? pick(s,List.of("stance","template")) : new JsonObject());
            a.add("squads",squads);
            armies.add(entry.getKey(),a);
        }
        out.add("leaderOrders",armies);
        return out;
    }

    public static void apply(JsonObject preferences, JsonObject world) {
        for (String key : ROOT) put(preferences,world,key);
        if(preferences.get("atmosphere") instanceof JsonObject a && a.has("active"))
            world.addProperty("configurationAtmosphere",a.get("active").getAsBoolean());
        mergeStrikes(preferences,world);
        mergePreferences(preferences,world,"hornSettings",HORN);
        put(preferences,world,"strikeSlots");
        if (!(preferences.get("leaderOrders") instanceof JsonObject all)) return;
        JsonObject armies=world.get("leaderOrders") instanceof JsonObject a ? a : new JsonObject();
        world.add("leaderOrders",armies);
        for(var entry:armies.entrySet()) if(entry.getValue() instanceof JsonObject army) {
            for(String key:ARMY)army.remove(key);
            if(army.get("squads") instanceof JsonArray squads)for(JsonElement value:squads)
                if(value instanceof JsonObject squad)for(String key:List.of("stance","template"))squad.remove(key);
        }
        for(var entry:all.entrySet()) {
            if(!(entry.getValue() instanceof JsonObject settings))continue;
            JsonObject army=armies.get(entry.getKey()) instanceof JsonObject a ? a : new JsonObject();
            armies.add(entry.getKey(),army);
            for(String key:ARMY)put(settings,army,key);
            if(!(settings.get("squads") instanceof JsonArray configs))continue;
            JsonArray squads=army.get("squads") instanceof JsonArray a ? a : new JsonArray();
            army.add("squads",squads);
            for(int i=0;i<configs.size();i++) {
                while(squads.size()<=i)squads.add(new JsonObject());
                if(!(configs.get(i) instanceof JsonObject config))continue;
                JsonObject squad=squads.get(i) instanceof JsonObject s ? s : new JsonObject();
                squads.set(i,squad);
                for(String key:List.of("stance","template"))put(config,squad,key);
            }
        }
    }

    public static void restore(JsonObject original,JsonObject world) {
        apply(extract(original),world);
        if(original.has("strikeSlots"))world.add("strikeSlots",original.get("strikeSlots").deepCopy());
        else world.remove("strikeSlots");
    }

    private static void mergeStrikes(JsonObject preferences,JsonObject world) {
        mergePreferences(preferences,world,"strikeSettings",STRIKE);
    }

    private static void mergePreferences(JsonObject preferences,JsonObject world,String key,List<String> fields) {
        if(!(preferences.get(key) instanceof JsonObject all))return;
        JsonObject strikes=world.get(key) instanceof JsonObject s ? s : new JsonObject();
        world.add(key,strikes);
        for(var entry:strikes.entrySet())if(entry.getValue() instanceof JsonObject settings)
            for(String field:fields)settings.remove(field);
        for(var entry:all.entrySet()) {
            if(!(entry.getValue() instanceof JsonObject config))continue;
            JsonObject settings=strikes.get(entry.getKey()) instanceof JsonObject s ? s : new JsonObject();
            for(String field:fields)put(config,settings,field);
            strikes.add(entry.getKey(),settings);
        }
    }

    private static JsonObject pick(JsonObject src,List<String> keys) {
        JsonObject out=new JsonObject();
        for(String key:keys)out.add(key,copy(src,key));
        return out;
    }

    private static JsonElement copy(JsonObject src,String key) {
        return src.has(key) ? src.get(key).deepCopy() : JsonNull.INSTANCE;
    }

    private static void put(JsonObject src,JsonObject dst,String key) {
        if(!src.has(key))return;
        if(src.get(key).isJsonNull())dst.remove(key);else dst.add(key,src.get(key).deepCopy());
    }
}
