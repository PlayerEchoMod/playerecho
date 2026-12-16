package io.github.noncontextual.playerecho.deploy;

import io.github.noncontextual.playerecho.kits.SpokeSupplies;
import io.github.noncontextual.playerecho.world.DeploymentRod;
import io.github.noncontextual.playerecho.brain.mech.ItemCaps;

import java.util.ArrayList;
import java.util.List;
import io.github.noncontextual.playerecho.world.WorldState;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemContainerContents;
import io.github.noncontextual.playerecho.world.SupplyMarks;

/** A selection is a compare-and-replace operation against the complete source stack. */
public final class PearlRodStorage {
    private PearlRodStorage() {}
    public record Selection(boolean ender, int slot, int inside, ItemStack parent, ItemStack original, int page, int boxPage) {
        public String location() {
            return (ender ? "末影箱" : "物品栏") + "第" + (slot + 1) + "格"
                    + (inside < 0 ? "" : " / " + parent.getHoverName().getString() + "第" + (inside + 1) + "格");
        }
    }

    public static boolean refreshItems(ServerPlayer player, ItemStack stack) {
        if (ItemCaps.hasManagedLore.test(stack)) {
            boolean changed = DeploymentRod.marked(stack) && SpokeSupplies.orbitalAppearance(stack);
            return (player != null && ItemCaps.refreshManagedLore.test(player, stack)) | changed;
        }
        if (!SupplyMarks.box(stack)) return false;
        var original = stack.getOrDefault(DataComponents.CONTAINER, ItemContainerContents.EMPTY).stream().toList();
        List<ItemStack> changed = null;
        for (int i = 0; i < original.size(); i++) {
            var item = original.get(i);
            if (!ItemCaps.hasManagedLore.test(item)) continue;
            var copy = item.copy();
            if (!refreshItems(player, copy)) continue;
            if (changed == null) changed = new ArrayList<>(original);
            changed.set(i, copy);
        }
        if (changed == null) return false;
        stack.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(changed));
        return true;
    }

    public static int count(ServerPlayer player, java.util.function.Predicate<ItemStack> matches) {
        int n = 0;
        for (boolean ender : new boolean[]{false, true}) {
            Container inventory = inventory(player, ender);
            for (int slot = 0; slot < inventory.getContainerSize(); slot++) if (matches.test(inventory.getItem(slot))) n++;
        }
        return n;
    }

    public static Container inventory(ServerPlayer player, boolean ender) {
        return ender ? player.getEnderChestInventory() : player.getInventory();
    }

    public static ItemStack read(ServerPlayer player, Selection selected) {
        ItemStack parent = inventory(player, selected.ender()).getItem(selected.slot());
        if (!ItemStack.matches(parent, selected.parent())) return null;
        if (selected.inside() < 0) return parent.copy();
        if (!SupplyMarks.box(parent) || parent.getCount() != 1) return null;
        var items = SupplyMarks.boxContentsCopy(parent);
        return selected.inside() < items.size() ? items.get(selected.inside()).copy() : null;
    }

    public enum Commit { SAVED, ITEM_CHANGED, SAVE_FAILED }

    public static Commit replaceAndSave(ServerPlayer player, Selection selected, ItemStack replacement, Runnable restoreRecord) {
        ItemStack written = replace(player, selected, replacement);
        if (written != null && WorldState.save()) return Commit.SAVED;
        restoreRecord.run();
        if (written == null) return Commit.ITEM_CHANGED;
        rollback(player, selected, written);
        return Commit.SAVE_FAILED;
    }

    /** Returns the exact written root stack so a failed save can be rolled back without clobbering another edit. */
    private static ItemStack replace(ServerPlayer player, Selection selected, ItemStack replacement) {
        if (read(player, selected) == null) return null;
        ItemStack root = replacement.copy();
        if (selected.inside() >= 0) {
            root = selected.parent().copy();
            var items = SupplyMarks.boxContentsCopy(root);
            items.set(selected.inside(), replacement.copy());
            root.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(items));
        }
        var inventory = inventory(player, selected.ender());
        inventory.setItem(selected.slot(), root);
        inventory.setChanged();
        return root.copy();
    }

    private static void rollback(ServerPlayer player, Selection selected, ItemStack written) {
        var inventory = inventory(player, selected.ender());
        if (ItemStack.matches(inventory.getItem(selected.slot()), written)) {
            inventory.setItem(selected.slot(), selected.parent().copy());
            inventory.setChanged();
        }
    }
}
