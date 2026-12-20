package io.github.noncontextual.playerecho.kits;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.mojang.serialization.JsonOps;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;

import java.util.List;

import static io.github.noncontextual.playerecho.kits.Kits.*;

public final class KitFixtures {
    private KitFixtures() {}

    /** 发布一轮数据包 kit（公开引用 → 41 格内容，名字 = 引用），不经资源管理器；传空表清掉 */
    public static void publishPacks(java.util.Map<String, List<ItemStack>> kits) {
        var entries = new java.util.TreeMap<String, PackKits.Entry>();
        kits.forEach((ref, items) -> entries.put(ref, new PackKits.Entry(new KitProtocol.KitDef(new Header(java.util.Map.of("", ref), null, null, null), null, java.util.Map.of(), null,
                List.of(), List.of(), null, List.of()), items, null)));
        KitPacks.publishPacks(new KitPacks.PackRound(entries, List.of()));
    }

    public static JsonObject copyBuiltin(MinecraftServer server, JsonObject root, String id) {
        JsonObject row = new JsonObject();
        row.addProperty("name", builtinName(id));
        List<JsonElement> items = KitStore.override(root, id, SIZE), ender = KitStore.ender(root, id, ENDER_SIZE);
        if (items == null) items = encode(server, builtinDefault(server, id));
        if (ender == null) ender = encode(server, builtinEnder(server, id));
        KitStore.putSection(row, KitStore.ITEMS, items);
        KitStore.putSection(row, KitStore.ENDER, ender);
        return row;
    }

    public static void checkShared(MinecraftServer server, JsonObject row) {
        for (String key : List.of(KitStore.ITEMS, KitStore.ENDER)) {
            boolean ender = key.equals(KitStore.ENDER);
            if (ender && !row.has(key)) continue;
            int size = ender ? ENDER_SIZE : SIZE;
            if (row.get(key) instanceof JsonObject slots) {
                JsonArray array = new JsonArray();
                for (int i = 0; i < size; i++) array.add(JsonNull.INSTANCE);
                for (var e : slots.entrySet()) {
                    int index = ender ? enderSlot(e.getKey()) : slotIndex(e.getKey());
                    if (index < 0 || index >= size || !array.get(index).isJsonNull() || !e.getValue().isJsonObject())
                        throw new IllegalArgumentException(key + "." + e.getKey());
                    array.set(index, e.getValue());
                }
                row.add(key, array);
            }
            if (!(row.get(key) instanceof JsonArray array) || array.size() > size) throw new IllegalArgumentException(key);
            for (int i = 0; i < array.size(); i++) if (!array.get(i).isJsonNull())
                checkStack(server, array.get(i).getAsJsonObject(), key + "[" + i + "]");
        }
    }

    private static void checkStack(MinecraftServer server, JsonObject raw, String path) {
        io.github.noncontextual.playerecho.army.SharePack.checkIcon(raw.get("id").getAsString());
        for (String key : raw.keySet()) if (!List.of("id", "count", "components").contains(key)) throw new IllegalArgumentException(path + "." + key);
        if (raw.has("components")) for (var e : raw.getAsJsonObject("components").entrySet()) {
            String key = Identifier.parse(e.getKey()).getPath();
            switch (key) {
                case "custom_data", "block_entity_data", "entity_data", "bucket_entity_data", "profile", "max_stack_size",
                        "written_book_content", "use_remainder", "bees" -> throw new IllegalArgumentException(path + "." + key);
                case "container", "bundle_contents", "charged_projectiles" -> {
                    for (var item : e.getValue().getAsJsonArray())
                        checkStack(server, key.equals("container") ? item.getAsJsonObject().getAsJsonObject("item") : item.getAsJsonObject(), path + "." + key);
                }
            }
        }
        ItemStack item = ItemStack.STRICT_CODEC.parse(server == null ? JsonOps.INSTANCE : ops(server), raw)
                .getOrThrow(error -> new IllegalArgumentException(path + ".components"));
        if (stackError(item) != null || server != null && KitIssue.isLeaderToken(item)) throw new IllegalArgumentException(path);
    }
}
