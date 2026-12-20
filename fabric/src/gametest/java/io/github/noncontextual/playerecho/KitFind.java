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
        ItemStack horn = first(Kits.builtinDefault(server, "person:SpokeIsHere.null_leader"), SpokeSupplies::markedHorn);
        if (horn.isEmpty()) throw new IllegalStateException("Spoke builtin kit has no marked horn");
        return horn.copy();
    }

    /** 兵的那把镐：精准采集、效率 V、耐久 III */
    static ItemStack pickaxe(net.minecraft.server.MinecraftServer server) {
        return first(io.github.noncontextual.playerecho.kits.Kits.builtinDefault(server, "troop:null_commander.spoke"), s -> s.is(net.minecraft.world.item.Items.NETHERITE_PICKAXE)).copy();
    }

    /** 主包 36 格里内置 kit 最多占几格（留 5 格空位） */
    static final int MAX_USED = 36 - io.github.noncontextual.playerecho.brain.core.Snapshot.InventoryView.RESERVE;
}
