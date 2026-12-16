package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.kits.SpokeSupplies;
import java.util.List;
import java.util.function.Predicate;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;

/** OR1126 H4 */
final class KitFind {
    private KitFind() {}

    static int slot(List<ItemStack> items, Predicate<ItemStack> what) {
        for (int i = 0; i < items.size(); i++) if (!items.get(i).isEmpty() && what.test(items.get(i))) return i;
        return -1;
    }

    static int slot(Container inventory, Predicate<ItemStack> what) {
        for (int i = 0; i < inventory.getContainerSize(); i++) if (!inventory.getItem(i).isEmpty() && what.test(inventory.getItem(i))) return i;
        return -1;
    }

    static ItemStack first(List<ItemStack> items, Predicate<ItemStack> what) {
        int at = slot(items, what);
        return at < 0 ? ItemStack.EMPTY : items.get(at);
    }

    static ItemStack leaderHorn(MinecraftServer server) {
        ItemStack horn = first(Kits.builtinDefault(server, Kits.LEADER), SpokeSupplies::markedHorn);
        if (horn.isEmpty()) throw new IllegalStateException("Spoke builtin kit has no marked horn");
        return horn.copy();
    }

    private static java.util.Map<String, Integer> baked;

    /** OR1126 H4；不是定格 kit = -1 */
    static synchronized int bakedCount(String id) {
        if (baked == null) {
            try (var in = KitFind.class.getResourceAsStream("/fakesoldiers/boss_kits.json")) {
                java.util.Map<String, Integer> out = new java.util.HashMap<>();
                if (in != null) for (var e : com.google.gson.JsonParser.parseReader(new java.io.InputStreamReader(in, java.nio.charset.StandardCharsets.UTF_8)).getAsJsonObject().entrySet()) {
                    int n = 0;
                    for (var item : e.getValue().getAsJsonObject().getAsJsonArray("items")) if (item.isJsonObject()) n++;
                    out.put(e.getKey(), n);
                }
                baked = java.util.Map.copyOf(out);
            } catch (java.io.IOException e) {
                throw new IllegalStateException(e);
            }
        }
        return baked.getOrDefault(id, -1);
    }
}
