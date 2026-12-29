package io.github.noncontextual.playerecho.kits;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.serialization.DynamicOps;
import io.github.noncontextual.playerecho.brain.mech.ItemCaps;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.kits.KitProtocol.Diagnostic;
import io.github.noncontextual.playerecho.kits.KitProtocol.KitDef;
import io.github.noncontextual.playerecho.weapons.MobOrbital;
import io.github.noncontextual.playerecho.weapons.OrbitalCannon;
import io.github.noncontextual.playerecho.weapons.WolfCannon;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.BiConsumer;

/** 服务端资源重载时编译，由 PackDefs 与 Bot 层一起整轮发布。运行中的 Bot 只持有入队时复制的 Loadout。 */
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

    /** 整轮：任一文件有错则 problems 非空，调用方不发布 */
    static KitPacks.PackRound load(MinecraftServer server) {
        var rules = new TreeMap<String, KitProtocol.Rules>();
        var kits = new TreeMap<String, KitDef>();
        var problems = new ArrayList<String>();
        read(server, problems, "kit_rules", (key, raw) -> rules.put(key, KitProtocol.decodeRules(raw)));
        read(server, problems, "kits", (key, raw) -> kits.put(key, KitProtocol.decodeKit(raw, true)));
        var result = new TreeMap<String, Entry>();
        for (String id : kits.keySet()) {
            try {
                KitDef def = KitProtocol.resolve(id, key -> key.startsWith("preset:") ? preset(server, key.substring(7)) : kits.get(key), rules::get);
                Entry entry = entry(server, def);
                for (int i = 0; i < def.modifiers().size(); i++) {
                    var m = def.modifiers().get(i);
                    if (m.has("set")) stack(server, m.getAsJsonObject("set"), "$.modifiers[" + i + "].set");
                }
                result.put(id, entry);
            } catch (RuntimeException e) {
                problems.add("data/" + id.replaceFirst(":", "/playerecho/kits/") + ".json " + e.getMessage());
            }
        }
        return new KitPacks.PackRound(Collections.unmodifiableMap(result), problems);
    }

    /** 解一套继承展开后的 kit，有坏物品就抛 */
    static Entry entry(MinecraftServer server, KitDef def) {
        if (def.icon() != null) stack(server, def.icon(), "$.icon");
        return new Entry(def, decode(server, def.items(), KitProtocol.INV_SLOTS, "$.items"), decode(server, def.ender(), KitProtocol.ENDER_SLOTS, "$.ender"));
    }

    private static void read(MinecraftServer server, List<String> problems, String kind, BiConsumer<String, JsonObject> accept) {
        String prefix = "playerecho/" + kind;
        var resources = server.getResourceManager().listResources(prefix, id -> id.getPath().endsWith(".json"));
        resources.forEach((id, resource) -> {
            String path = id.getPath();
            String key = id.getNamespace() + ":" + path.substring(prefix.length() + 1, path.length() - 5);
            try (var reader = resource.openAsReader()) {
                if (key.startsWith("preset:")) throw new Diagnostic("SCOPE", key, "保留命名空间");
                KitProtocol.checkKitRef(key, true, true);
                accept.accept(key, io.github.noncontextual.playerecho.world.Migration.pack(kind, "data/" + id.getNamespace() + "/" + path, KitProtocol.read(reader)));
            } catch (IOException | RuntimeException e) {
                problems.add(resource.sourcePackId() + " data/" + id.getNamespace() + "/" + path + " " + e.getMessage());
            }
        });
    }

    private static KitDef preset(MinecraftServer server, String id) {
        if (!Kits.allBuiltinIds().contains(id) || KitIssue.isTokenOnlyKit(id)) return null;
        var items = Kits.builtinDefault(server, id);
        if (items == null) return null;
        return new KitDef(BuiltinKits.row(id).def().header(), null, sparse(server, items), sparse(server, Kits.builtinEnder(server, id)),
                List.of(), List.of(), null, List.of());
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
        return stack(Kits.ops(server), raw, path);
    }

    static ItemStack stack(DynamicOps<JsonElement> ops, JsonObject raw, String path) {
        var result = ItemStack.CODEC.parse(ops, tools(ops, raw, path));
        var stack = result.getOrThrow(why -> new Diagnostic(raw.has("components") ? "COMPONENT" : "ITEM", path, why));
        if (stack.isEmpty()) throw new Diagnostic("ITEM", path, "物品为空");
        // 别的模组会改堆叠上限：放得下多少给多少，不为一格数量丢整套
        stack.limitSize(stack.getMaxStackSize());
        if (ItemCaps.token.test(stack)) throw new Diagnostic("TOKEN", path, "普通 Kit 不能包含信物");
        return stack;
    }

    /** 物品位置写 {"tool": …} 的换成本模组的道具（潜影盒里的也换） */
    private static JsonElement tools(DynamicOps<JsonElement> ops, JsonElement e, String path) {
        if (e instanceof JsonArray a) {
            var out = new JsonArray();
            a.forEach(x -> out.add(tools(ops, x, path)));
            return out;
        }
        if (!(e instanceof JsonObject o)) return e;
        if (!KitProtocol.tool(o)) {
            var out = new JsonObject();
            o.entrySet().forEach(x -> out.add(x.getKey(), tools(ops, x.getValue(), path)));
            return out;
        }
        KitProtocol.checkTool(o, path);
        String army = o.has("army") ? o.get("army").getAsString() : null;
        if (army != null && !io.github.noncontextual.playerecho.brain.data.ContentRegistry.get().factionIds().contains(army))
            throw new Diagnostic("ITEM", path + ".army", "没有这支军队：" + army);
        ItemStack made = switch (o.get("tool").getAsString()) {
            case "stab" -> OrbitalCannon.rod(OrbitalCannon.STAB);
            case "nuke" -> OrbitalCannon.rod(OrbitalCannon.NUKE);
            case "wolf_cannon" -> WolfCannon.rod(o.has("count") ? o.get("count").getAsInt() : WolfCannon.DEFAULT_COUNT);
            case "mob_orbital" -> MobOrbital.rod();
            case "pearl_rod" -> SpokeSupplies.rod();
            default -> army == null ? SpokeSupplies.horn() : SpokeSupplies.horn(army);
        };
        return ItemStack.CODEC.encodeStart(ops, made).getOrThrow();
    }
}
