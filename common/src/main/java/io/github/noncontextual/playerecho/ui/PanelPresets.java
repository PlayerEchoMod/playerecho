package io.github.noncontextual.playerecho.ui;

import io.github.noncontextual.playerecho.world.WorldState;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.List;
import java.util.UUID;

public final class PanelPresets {
    static final String KEY = "panelPresets";
    static final int SLOTS = 9;

    private PanelPresets() {}

    public static JsonObject read(UUID player, String faction, String family, int slot) {
        if (slot < 1 || slot > SLOTS) return null;
        JsonElement value = WorldState.root().get(KEY);
        for (String key : List.of(player.toString(), faction, family, Integer.toString(slot))) {
            if (!(value instanceof JsonObject group)) return null;
            value = group.get(key);
        }
        return value instanceof JsonObject preset ? preset.deepCopy() : null;
    }

    static boolean save(UUID player, String faction, String family, int slot, JsonObject values) {
        if (slot < 1 || slot > SLOTS || values == null) return false;
        return WorldState.edit(KEY, root -> {
            var presets = root.get(KEY) instanceof JsonObject group ? group : new JsonObject();
            var owner = presets;
            for (String key : List.of(player.toString(), faction, family)) {
                if (!(owner.get(key) instanceof JsonObject)) owner.add(key, new JsonObject());
                owner = owner.getAsJsonObject(key);
            }
            owner.add(Integer.toString(slot), values.deepCopy());
            root.add(KEY, presets);
        });
    }
}
