package io.github.noncontextual.playerecho.deploy;

import io.github.noncontextual.playerecho.world.TargetKind;

import io.github.noncontextual.playerecho.world.SettingKey;
import io.github.noncontextual.playerecho.world.WorldState;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.List;
import java.util.UUID;

public final class GatePresets {
    public static final String KEY = "gatePresets";
    public static final int SLOTS = 9;
    private static final List<String> FIELDS = List.of(SettingKey.SHAPE.save,SettingKey.GATES.save,SettingKey.LAYERS.save,SettingKey.DENSITY.save,
            SettingKey.PLACEMENT.save,SettingKey.HOVER_HEIGHT.save,"kind","targetPlayer","targetName",SettingKey.INTERVAL.save,SettingKey.CLOSE_ORDER.save,
            SettingKey.CLOSE_INTERVAL.save);

    private GatePresets() {}

    /** 本存档里这名玩家这支军队的第 slot 号预设；没有为 null（别的类经这里读，AG1128 R9 S-T6） */
    public static JsonObject get(UUID player, String army, int slot) {
        return get(WorldState.root(), player, army, slot);
    }

    public static JsonObject get(JsonObject root, UUID player, String army, int slot) {
        if (slot < 1 || slot > SLOTS) return null;
        JsonElement value = root.get(KEY);
        for (String key : List.of(player.toString(),army,Integer.toString(slot))) {
            if (!(value instanceof JsonObject group)) return null;
            value = group.get(key);
        }
        return value instanceof JsonObject preset ? preset : null;
    }

    public static boolean validCentre(StrikeSettings draft) {
        return switch (draft.kind) {
            case PLAYER -> draft.targetPlayer != null;
            case SELF, CROSSHAIR -> true;
            case ENTITY -> false;
        };
    }

    public static JsonObject capture(StrikeSettings draft) {
        JsonObject values = StrikeStore.toJson(draft);
        JsonObject preset = new JsonObject();
        for (String field : FIELDS) if (values.has(field)) preset.add(field,values.get(field));
        if (draft.kind != TargetKind.PLAYER) {
            preset.remove("targetPlayer");
            preset.remove("targetName");
        }
        return preset;
    }

    public static boolean save(UUID player, String army, int slot, StrikeSettings draft) {
        if (slot < 1 || slot > SLOTS || !validCentre(draft)) return false;
        JsonObject root = WorldState.root();
        JsonElement before = root.get(KEY);
        JsonObject presets = before instanceof JsonObject old ? old.deepCopy() : new JsonObject();
        child(child(presets,player.toString()),army).add(Integer.toString(slot),capture(draft));
        root.add(KEY,presets);
        if (WorldState.save()) return true;
        if (before == null) root.remove(KEY);
        else root.add(KEY,before);
        return false;
    }

    private static JsonObject child(JsonObject parent,String key) {
        if (parent.get(key) instanceof JsonObject group) return group;
        var group = new JsonObject();
        parent.add(key,group);
        return group;
    }

    public static void load(JsonObject preset, StrikeSettings draft) {
        var s = StrikeStore.fromJson(preset);
        draft.shape=s.shape;
        draft.gates=s.gates;
        draft.layers=s.layers;
        draft.density=s.density;
        draft.placement=s.placement;
        draft.hoverHeight=s.hoverHeight;
        draft.kind=s.kind;
        draft.targetPlayer=s.targetPlayer;
        draft.targetName=s.targetName;
        draft.targetEntity=null;
        draft.interval=s.interval;
        draft.closeOrder=s.closeOrder;
        draft.closeInterval=s.closeInterval;
    }
}
