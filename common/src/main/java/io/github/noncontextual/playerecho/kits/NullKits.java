package io.github.noncontextual.playerecho.kits;

import io.github.noncontextual.playerecho.brain.core.ModLog;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.DynamicOps;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.Enchantments;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * 被动行为（Survival）优先在下面的固定格子取用，不在就按类型找快捷栏。
 */
public final class NullKits {
    public static final int APPLE_SLOT = 2;
    public static final int TOTEM_SLOT = 3;
    public static final int BLOCK_SLOT = io.github.noncontextual.playerecho.brain.control.HotbarLayout.DEFAULT_BLOCK_SLOT;
    public static final int FOOD_SLOT = 8;

    private NullKits() {}

    private static Registry<Enchantment> ench(MinecraftServer s) {
        return s.registryAccess().lookupOrThrow(Registries.ENCHANTMENT);
    }

    private static ItemStack enchanted(MinecraftServer s, Item item, Object... pairs) {
        ItemStack stack = new ItemStack(item);
        Registry<Enchantment> reg = ench(s);
        for (int i = 0; i < pairs.length; i += 2) {
            @SuppressWarnings("unchecked")
            ResourceKey<Enchantment> key = (ResourceKey<Enchantment>) pairs[i];
            stack.enchant(reg.getOrThrow(key), (Integer) pairs[i + 1]);
        }
        return stack;
    }
    // ---------------- NULL 兵种 kit 数据（kit_null.json，design/kit_eras.md §3.5） ----------------

    private static JsonObject defaults;

    private static synchronized JsonObject defaults() {
        if (defaults == null) {
            try (InputStream in = NullKits.class.getResourceAsStream("/fakesoldiers/kit_null.json");
                 Reader r = new InputStreamReader(in, StandardCharsets.UTF_8)) {
                defaults = JsonParser.parseReader(r).getAsJsonObject().getAsJsonObject("kits");
            } catch (IOException | RuntimeException ex) {
                ModLog.LOG.error("读取 kit_null.json 失败，NULL 兵种 kit 不可用", ex);
                defaults = new JsonObject();
            }
        }
        return defaults;
    }

    /** 默认 kit 里的镐：精准采集 1 + 效率 5 + 耐久 3（作者 10-27：所有 null 兵都要带） */
    public static ItemStack pickaxe(MinecraftServer s) {
        return enchanted(s, Items.NETHERITE_PICKAXE, Enchantments.SILK_TOUCH, 1, Enchantments.EFFICIENCY, 5, Enchantments.UNBREAKING, 3);
    }

    /** kit_null.json 里这个 id 的整套物品（存档覆盖 kitOverrides 在更上层 Kits.override）；没有返回 null */
    public static List<ItemStack> data(MinecraftServer s, String id) {
        JsonElement e = defaults().get(id);
        if (e == null || !e.isJsonArray()) return null;
        JsonArray arr = e.getAsJsonArray();
        List<ItemStack> items = Kits.empty();
        DynamicOps<com.google.gson.JsonElement> ops = Kits.ops(s);
        for (int i = 0; i < Math.min(arr.size(), Kits.SIZE); i++) {
            JsonElement it = arr.get(i);
            if (it == null || it.isJsonNull()) continue;
            ItemStack st = ItemStack.CODEC.parse(ops, it).resultOrPartial(ModLog.LOG::warn).orElse(ItemStack.EMPTY);
            if (!st.isEmpty()) items.set(i, st);
        }
        return items.stream().allMatch(ItemStack::isEmpty) ? null : items;
    }
}
