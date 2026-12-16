package io.github.noncontextual.playerecho.kits;

import com.google.gson.JsonObject;
import io.github.noncontextual.playerecho.brain.mech.ItemCaps;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.kits.KitProtocol.Diagnostic;
import io.github.noncontextual.playerecho.kits.KitProtocol.KitDef;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.BiConsumer;

/** 服务端资源重载时编译。运行中的 Bot 只持有入队时复制的 Loadout。 */
final class PackKits {
    private PackKits() {}

    record Entry(KitDef def, List<ItemStack> contents, List<ItemStack> chest) {
        List<ItemStack> items() { return copy(contents); }
        List<ItemStack> ender() { return copy(chest); }

        ItemStack icon(MinecraftServer server) {
            if (def.icon() != null) return stack(server, def.icon(), "$.icon");
            for (var item : contents) if (item.has(net.minecraft.core.component.DataComponents.BANNER_PATTERNS)
                    && ItemCaps.shield(item)) return item.copy();
            for (var item : contents) if (item.is(net.minecraft.tags.ItemTags.CHEST_ARMOR)
                    && item.has(net.minecraft.core.component.DataComponents.TRIM)) return item.copy();
            for (var item : contents) if (item.is(net.minecraft.tags.ItemTags.CHEST_ARMOR)) return item.copy();
            return new ItemStack(net.minecraft.world.item.Items.CHEST);
        }

        private static List<ItemStack> copy(List<ItemStack> stacks) {
            if (stacks == null) return null;
            var out = new ArrayList<ItemStack>(stacks.size());
            for (ItemStack stack : stacks) out.add(stack.copy());
            return out;
        }

        List<ItemStack> preview(MinecraftServer server, String key) {
            var items = items();
            KitRoll.apply(server, def.modifiers(), items, Rng.seeded(key.hashCode()));
            return items;
        }
    }

    static Map<String, Entry> load(MinecraftServer server) {
        var rules = new TreeMap<String, KitProtocol.Rules>();
        var kits = new TreeMap<String, KitDef>();
        read(server, "kit_rules", (key, raw) -> rules.put(key, KitProtocol.decodeRules(raw)));
        read(server, "kits", (key, raw) -> {
            if (Kits.allBuiltinIds().contains(key)) throw new Diagnostic("CONFLICT", key, "与内置套装重名");
            kits.put(key, KitProtocol.decodeKit(raw, true));
        });
        var result = new TreeMap<String, Entry>();
        for (String id : kits.keySet()) {
            try {
                KitDef def = KitProtocol.resolve(id, key -> key.startsWith("preset:") ? preset(server, key.substring(7)) : kits.get(key), rules::get);
                var items = decode(server, def.items(), KitProtocol.INV_SLOTS, "$.items");
                var ender = decode(server, def.ender(), KitProtocol.ENDER_SLOTS, "$.ender");
                if (def.icon() != null) stack(server, def.icon(), "$.icon");
                for (int i = 0; i < def.modifiers().size(); i++) {
                    var m = def.modifiers().get(i);
                    if (m.has("set")) stack(server, m.getAsJsonObject("set"), "$.modifiers[" + i + "].set");
                }
                result.put(id, new Entry(def, items, ender));
            } catch (RuntimeException e) {
                ModLog.dataFailure(id, e);
            }
        }
        return Collections.unmodifiableMap(result);
    }

    private static void read(MinecraftServer server, String kind, BiConsumer<String, JsonObject> accept) {
        String prefix = "playerecho/" + kind;
        var resources = server.getResourceManager().listResources(prefix, id -> id.getPath().endsWith(".json"));
        resources.forEach((id, resource) -> {
            String path = id.getPath();
            String key = id.getNamespace() + ":" + path.substring(prefix.length() + 1, path.length() - 5);
            try (var reader = resource.openAsReader()) {
                if (key.startsWith("preset:")) throw new Diagnostic("SCOPE", key, "保留命名空间");
                KitProtocol.checkKitRef(key, true, true);
                accept.accept(key, KitProtocol.read(reader));
            } catch (IOException | RuntimeException e) {
                ModLog.dataFailure(id.toString(), new IllegalArgumentException(e.getMessage(), e));
            }
        });
    }

    private static KitDef preset(MinecraftServer server, String id) {
        if (!Kits.allBuiltinIds().contains(id) || Kits.isTokenOnlyKit(id)) return null;
        var items = Kits.builtinDefault(server, id);
        if (items == null) return null;
        return new KitDef(Kits.builtinName(id), null, sparse(server, items), sparse(server, Kits.builtinEnder(server, id)),
                List.of(), List.of(), null, null, null, List.of());
    }

    private static Map<Integer, JsonObject> sparse(MinecraftServer server, List<ItemStack> stacks) {
        var encoded = Kits.encode(server, stacks);
        if (encoded == null) return null;
        var out = new TreeMap<Integer, JsonObject>();
        for (int i = 0; i < encoded.size(); i++) if (encoded.get(i) instanceof JsonObject obj) out.put(i, obj);
        return out;
    }

    private static List<ItemStack> decode(MinecraftServer server, Map<Integer, JsonObject> slots, int size, String path) {
        if (slots == null) return null;
        var result = new ArrayList<>(Collections.nCopies(size, ItemStack.EMPTY));
        slots.forEach((slot, obj) -> result.set(slot, stack(server, obj, path + "." + slot)));
        return result;
    }

    static ItemStack stack(MinecraftServer server, JsonObject raw, String path) {
        var result = ItemStack.CODEC.parse(Kits.ops(server), raw);
        var stack = result.getOrThrow(why -> new Diagnostic(raw.has("components") ? "COMPONENT" : "ITEM", path, why));
        if (stack.isEmpty() || stack.getCount() > stack.getMaxStackSize()) throw new Diagnostic("ITEM", path, "物品为空或超过堆叠上限");
        if (ItemCaps.token.test(stack)) throw new Diagnostic("TOKEN", path, "普通套装不能包含信物");
        return stack;
    }
}
