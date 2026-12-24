package io.github.noncontextual.playerecho.input;

import io.github.noncontextual.playerecho.brain.control.InvTxnRunner;
import io.github.noncontextual.playerecho.brain.core.InvOp;
import io.github.noncontextual.playerecho.brain.core.InvTxn;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.mech.ClientInventory;
import io.github.noncontextual.playerecho.brain.perception.ItemFacts;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.ShulkerBoxMenu;
import net.minecraft.world.item.ItemStack;

/** S2-6: vanilla inventory operations for the input transaction runner. */
final class InventoryTxnHands implements InvTxnRunner.Hands {
    private final ServerPlayer p;
    private final BotInput in;

    private final InputHost host;
    private final int menuAtHead;

    InventoryTxnHands(ServerPlayer p, BotInput in, InputHost host, int menuAtHead) {
        this.p = p;
        this.in = in;
        this.host = host;
        this.menuAtHead = menuAtHead;
    }

    /** 潜影盒、末影箱的手速：本兵的 inv.container，每一步上下浮动 jitter；不是本 mod 的兵同 stepGap */
    InvTxnRunner.Pace containerPace(long now) {
        var unit = host.unit(p);
        if (in.stepGapForTests >= 0 || unit == null) return InvTxnRunner.Pace.even(BotInput.stepGap(p));
        var h = unit.inputHabits();
        var rng = Rng.seeded(p.getUUID().getLeastSignificantBits() ^ now * 0x9E3779B97F4A7C15L);
        double jitter = h.required("inv.container.jitter");
        return new InvTxnRunner.Pace(wobble(rng, h.required("inv.container.look"), jitter),
                wobble(rng, h.required("inv.container.click"), jitter), wobble(rng, h.required("inv.container.leave"), jitter));
    }

    private static int wobble(Rng rng, double ticks, double jitter) {
        return (int) Math.max(1, Math.round(ticks * (1 + jitter * (2 * rng.nextDouble() - 1))));
    }

    @Override public boolean playerMenu() {
        return p.containerMenu == p.inventoryMenu;
    }

    @Override public int menuId() {
        return p.containerMenu.containerId;
    }

    @Override public boolean freshOwnedContainer() {
        var unit = host.unit(p);
        // 补给盒的盒子菜单，或末影箱补给开着的 9×3 末影箱菜单（ownsSupplyMenu 认准是本趟放下的那一个）
        return (p.containerMenu instanceof ShulkerBoxMenu || p.containerMenu instanceof ChestMenu)
                && p.containerMenu.containerId != menuAtHead
                && unit != null && unit.ownsSupplyMenu(p);
    }

    @Override public boolean cursorEmpty() {
        return p.containerMenu.getCarried().isEmpty();
    }

    @Override public boolean validSlot(int slot) {
        return slot >= 0 && slot < p.containerMenu.slots.size();
    }

    @Override public boolean slotEmpty(int slot) {
        return p.containerMenu.getSlot(slot).getItem().isEmpty();
    }

    @Override public Object slot(int slot) {
        return new SlotSeen(p.containerMenu.getSlot(slot).getItem().copy());
    }

    @Override public boolean holds(int slot, String kind) {
        return validSlot(slot) && java.util.Objects.equals(kind, ItemFacts.kind(p.containerMenu.getSlot(slot).getItem()));
    }

    @Override public int resolve(InvOp op) {
        var menu = p.containerMenu;
        boolean ender = menu instanceof ChestMenu chest && chest.getContainer() == p.getEnderChestInventory();
        if (!(menu instanceof ShulkerBoxMenu) && !ender) return -1;
        if (op.kind() == InvOp.Kind.CONTAINER_DEPOSIT) return depositSlot(menu, op.argument());
        for (int i = 0; i < 27; i++) if (host.matchesSupply(op.argument(), menu.getSlot(i).getItem())) return i;
        return -1;
    }

    /**
     * SA1210 §1：27 格容器菜单里玩家背包 9–35 在 27–53、快捷栏 0–8 在 54–62（ShulkerBoxMenu / 3 行 ChestMenu 同一布局）。
     * 这一格空、或容器里没有空格也没有能并进去的同物品未满格（潜影盒不收潜影盒）→ −1，不点
     */
    static int depositSlot(net.minecraft.world.inventory.AbstractContainerMenu menu, int playerSlot) {
        if (playerSlot < 0 || playerSlot > 35 || menu.slots.size() < 63) return -1;
        int at = playerSlot < 9 ? 54 + playerSlot : 27 + playerSlot - 9;
        ItemStack st = menu.getSlot(at).getItem();
        if (st.isEmpty() || !menu.getSlot(0).mayPlace(st)) return -1;
        for (int i = 0; i < 27; i++) {
            ItemStack c = menu.getSlot(i).getItem();
            if (c.isEmpty() || c.isStackable() && c.getCount() < c.getMaxStackSize() && ItemStack.isSameItemSameComponents(c, st)) return at;
        }
        return -1;
    }

    @Override public void openPlayer() {
        in.screen().txnOpened();
        if (InputSession.debug) ModLog.LOG.info("[txn] {} open menu={} selected={}", p.getName().getString(), menuName(p), p.getInventory().getSelectedSlot());
    }

    @Override public void click(InvOp op, int slot) {
        ItemStack before = InputSession.debug ? p.containerMenu.getSlot(slot).getItem().copy() : null;
        clickNow(op, slot);
        if (InputSession.debug) {
            // 数字键换（SWAP）另记被换的快捷栏格换完是什么
            String hot = op.kind() == InvOp.Kind.PLAYER_SWAP && op.argument() >= 0 && op.argument() < 9
                    ? " hotbar" + op.argument() + "=" + p.getInventory().getItem(op.argument()) : "";
            ModLog.LOG.info("[txn] {} click {} slot={} before={} after={} cursor={}{}", p.getName().getString(), op, slot, before,
                    p.containerMenu.getSlot(slot).getItem(), p.containerMenu.getCarried(), hot);
        }
    }

    @Override public boolean canReturn(int source, int hot) {
        return HostFetch.of(p).canReturn(source, hot);
    }

    @Override public void swapped(InvTxn.Work work, int source, int hot) {
        HostFetch.of(p).swapped(work, source, hot);
    }

    private void clickNow(InvOp op, int slot) {
        switch (op.kind()) {
            case PICKUP -> ClientInventory.click(p, slot, 0, ClickType.PICKUP);
            case PICKUP_HALF -> ClientInventory.click(p, slot, 1, ClickType.PICKUP);
            case PLAYER_SWAP -> ClientInventory.click(p, slot, op.argument(), ClickType.SWAP);
            case QUICK_MOVE, SHULKER_QUICK_MOVE, SHULKER_TAKE, CONTAINER_DEPOSIT ->
                    HostFetch.of(p).observeTransaction(() -> ClientInventory.click(p, slot, 0, ClickType.QUICK_MOVE));
            case THROW -> ClientInventory.click(p, slot, 1, ClickType.THROW);
            default -> throw new IllegalArgumentException("not a click: " + op);
        }
    }

    @Override public void close() {
        if (InputSession.debug) ModLog.LOG.info("[txn] {} close menu={} cursor={}", p.getName().getString(), menuName(p), p.containerMenu.getCarried());
        in.closeInventoryMenu(p);
    }

    /** 调试：当前菜单（玩家背包 = player，其余写类名与 syncId） */
    static String menuName(ServerPlayer p) {
        return p.containerMenu == p.inventoryMenu ? "player#" + p.containerMenu.containerId
                : p.containerMenu.getClass().getSimpleName() + "#" + p.containerMenu.containerId;
    }

    /** 格子内容快照：同物品同组件同数量才算没变 */
    private record SlotSeen(ItemStack stack) {
        @Override public boolean equals(Object o) {
            return o instanceof SlotSeen other && ItemStack.matches(stack, other.stack);
        }

        @Override public int hashCode() {
            return stack.getCount();
        }
    }
}
