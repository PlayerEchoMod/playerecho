package io.github.noncontextual.playerecho.kits;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import io.github.noncontextual.playerecho.brain.mech.ItemCaps;
import io.github.noncontextual.playerecho.kits.KitModifier.Flag;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.data.DistJson;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.tags.ItemTags;
import net.minecraft.tags.TagKey;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.EnchantmentHelper;

import java.util.BitSet;
import java.util.List;
import java.util.Optional;

/** 已解析的背包修正。只遍历外层格，绝不打开容器。 */
final class KitRoll {
    private KitRoll() {}

    static void apply(MinecraftServer server, List<JsonObject> steps, List<ItemStack> items, Rng rng) {
        if (steps.isEmpty()) return;
        var locked = new BitSet();
        RandomSource random = RandomSource.create(rng.nextLong());
        for (JsonObject step : steps) {
            BitSet free = new BitSet();
            int empty = 0;
            for (int i = 9; i < 36; i++) if (items.get(i).isEmpty() && !locked.get(i)) {
                if (++empty > Snapshot.InventoryView.RESERVE) free.set(i);
            }
            BitSet slots = KitModifier.slots(step.get("slots"), free, "slots");
            slots.andNot(locked);
            if (step.has("rolls")) {
                int n = (int) draw(step, "rolls", rng);
                while (slots.cardinality() > n) {
                    int skip = rng.nextInt(slots.cardinality());
                    int index = slots.nextSetBit(0);
                    while (skip-- > 0) index = slots.nextSetBit(index + 1);
                    slots.clear(index);
                }
            }
            boolean coherent = Flag.coherent.on(step);
            String replacement = null;
            ItemStack loot = null;
            for (int i = slots.nextSetBit(0); i >= 0; i = slots.nextSetBit(i + 1)) {
                ItemStack stack = items.get(i);
                if (step.has("match") && !matches(stack, step.get("match"))) continue;
                if (Flag.lock.on(step)) locked.set(i);
                if (Flag.clear.on(step)) stack = ItemStack.EMPTY;
                if (step.has("set")) stack = PackKits.stack(server, step.getAsJsonObject("set"), "set");
                if (step.has("chance") && rng.nextDouble() >= step.get("chance").getAsDouble()) {
                    items.set(i, ItemStack.EMPTY);
                    continue;
                }
                if (step.has("replace") && !stack.isEmpty()) {
                    if (!coherent || replacement == null) replacement = choose(step.getAsJsonObject("replace"), rng);
                    stack = replace(stack, replacement, Flag.keepLook.on(step));
                } else if (step.has("lootTable")) {
                    if (!coherent || loot == null) loot = KitRandom.rollLootTable(server, step.get("lootTable").getAsString(), random);
                    stack = ItemCaps.token.test(loot) ? ItemStack.EMPTY : loot.copy();
                }
                if (!stack.isEmpty()) stack = finish(server, step, stack, random, rng);
                items.set(i, stack);
            }
        }
    }

    private static ItemStack finish(MinecraftServer server, JsonObject step, ItemStack stack, RandomSource random, Rng rng) {
        if (step.get("enchant") instanceof JsonObject enc && !stack.isEnchanted() && stack.isEnchantable()
                && rng.nextDouble() < draw(enc, "chance", rng)) {
            stack = EnchantmentHelper.enchantItem(random, stack, (int) draw(enc, "level", rng), server.registryAccess(), Optional.empty());
        }
        if (step.has("durability") && stack.isDamageableItem()) {
            int max = stack.getMaxDamage();
            stack.setDamageValue(max - Math.max(1, (int) Math.round(max * draw(step, "durability", rng))));
        }
        double count = step.has("count") ? draw(step, "count", rng) : stack.getCount();
        if (step.has("countFactor")) count *= draw(step, "countFactor", rng);
        stack.setCount((int) Math.clamp(Math.round(count), 1, stack.getMaxStackSize()));
        return stack;
    }

    private static boolean matches(ItemStack stack, JsonElement match) {
        if (match instanceof JsonArray alternatives) {
            for (JsonElement e : alternatives) if (matches(stack, e)) return true;
            return false;
        }
        String id = match.getAsString();
        if (id.startsWith("#")) return stack.is(TagKey.create(Registries.ITEM, Identifier.parse(id.substring(1))));
        return id.equals(BuiltInRegistries.ITEM.getKey(stack.getItem()).toString());
    }

    private static double draw(JsonObject step, String key, Rng rng) {
        return DistJson.parse(step.get(key)).sample(rng);
    }

    private static String choose(JsonObject spec, Rng rng) {
        JsonObject categorical = new JsonObject();
        categorical.add("dist", spec.get("dist"));
        categorical.add("p", spec.get("values"));
        return DistJson.labels(categorical).get((int) DistJson.parse(categorical).sample(rng));
    }

    private static ItemStack replace(ItemStack old, String choice, boolean keepLook) {
        String id = BuiltInRegistries.ITEM.getKey(old.getItem()).toString();
        String target = choice;
        if (!choice.contains(":")) {
            for (var type : KitRandom.Category.values()) {
                target = KitRandom.replacementId(type, id, choice);
                if (!target.equals(choice)) break;
            }
            if (target.equals(choice)) return old;
        }
        var item = KitRandom.item(target);
        if (item == null) return old;
        var result = new ItemStack(item, Math.min(old.getCount(), item.getDefaultMaxStackSize()));
        if (keepLook) {
            if (old.has(DataComponents.TRIM)) result.set(DataComponents.TRIM, old.get(DataComponents.TRIM));
            if (old.has(DataComponents.DYED_COLOR) && result.is(ItemTags.DYEABLE))
                result.set(DataComponents.DYED_COLOR, old.get(DataComponents.DYED_COLOR));
        }
        return result;
    }
}
