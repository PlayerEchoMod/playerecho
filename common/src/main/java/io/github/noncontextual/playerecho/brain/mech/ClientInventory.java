package io.github.noncontextual.playerecho.brain.mech;

import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import net.minecraft.network.HashedStack;
import net.minecraft.network.protocol.game.ServerboundContainerClickPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.HashOps;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.inventory.ShulkerBoxMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;

/** ClientPlayerInteractionManager.clickSlot 40–256, using a detached prediction inventory (docs/INPUT.md). */
public final class ClientInventory {
    private ClientInventory() {}

    public static void click(ServerPlayer player, int slot, int button, ClickType type) {
        AbstractContainerMenu actual = player.containerMenu;
        if (!actual.isValidSlotIndex(slot)) return;
        Player prediction = new Player(player.level(), player.getGameProfile()) {
            @Override public GameType gameMode() { return player.gameMode(); }
            // ArmorSlot calls this even on the mirror. A client produces no server equip event/sound.
            @Override public void onEquipItem(net.minecraft.world.entity.EquipmentSlot slot, ItemStack oldStack, ItemStack newStack) {}
            // Client drop prediction creates no server entity; onClickSlot performs the actual drop once.
            @Override public ItemEntity drop(ItemStack stack, boolean retainOwnership) { return null; }
        };
        AbstractContainerMenu copy;
        if (actual == player.inventoryMenu) {
            copy = new InventoryMenu(prediction.getInventory(), false, prediction) {
                // A client's crafting output is synchronized, not recomputed against a server World.
                @Override public void slotsChanged(net.minecraft.world.Container inventory) {}
            };
        } else if (actual instanceof ChestMenu container) {
            // Includes KitEditor: its buttons are server behavior; the client sees an ordinary chest menu.
            copy = new ChestMenu(container.getType(), actual.containerId, prediction.getInventory(),
                    new SimpleContainer(container.getRowCount() * 9), container.getRowCount());
        } else if (actual instanceof ShulkerBoxMenu) {
            copy = new ShulkerBoxMenu(actual.containerId, prediction.getInventory(), new SimpleContainer(27));
        } else {
            return; // Unsupported menu: never predict by mutating the live handler.
        }
        prediction.containerMenu = copy;
        prediction.getInventory().setSelectedSlot(player.getInventory().getSelectedSlot());
        for (int i = 0; i < actual.slots.size(); i++) copy.getSlot(i).setByPlayer(actual.getSlot(i).getItem().copy());
        copy.setCarried(actual.getCarried().copy());
        copy.clicked(slot, button, type, prediction);
        var ops = player.registryAccess().createSerializationContext(HashOps.CRC32C_INSTANCE);
        net.minecraft.network.HashedPatchMap.HashGenerator hasher = component ->
                component.encodeValue(ops).getOrThrow(message -> new IllegalArgumentException(message)).asInt();
        var changes = new Int2ObjectOpenHashMap<HashedStack>();
        for (int i = 0; i < actual.slots.size(); i++) {
            ItemStack stack = copy.getSlot(i).getItem();
            if (!ItemStack.matches(actual.getSlot(i).getItem(), stack)) changes.put(i, HashedStack.create(stack, hasher));
        }
        player.connection.handleContainerClick(new ServerboundContainerClickPacket(actual.containerId, actual.getStateId(), (short) slot,
                (byte) button, type, changes, HashedStack.create(copy.getCarried(), hasher)));
    }
}
