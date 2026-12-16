package io.github.noncontextual.playerecho.input;

import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.brain.mech.ClientInventory;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.ClickType;

/** 背包、界面与事务的静态入口（自 BotInput 原样搬出）；每兵状态（screen、txns）仍在 BotInput 上；误开界面的方块记在兵的统一失败记忆（MENU） */
public final class InventoryInput {
    private InventoryInput() {}

    /** 按 E 打开背包界面：下一 tick 输入阶段生效（数字键之后），之后的 F、左右键、移动键作废，正在用的物品停下 */
    public static void openInventory(ServerPlayer p) {
        BotInput.of(p).screen.observeContainer(p.containerMenu == p.inventoryMenu ? -1 : p.containerMenu.containerId);
        BotInput.of(p).screen.requestOpen();
    }

    /** 关掉背包界面：下一 tick 起输入照常，但那一 tick 的左键被关闭时的 attackCooldown = 10000 吃掉 */
    public static void closeInventory(ServerPlayer p) {
        BotInput.of(p).screen.observeContainer(p.containerMenu == p.inventoryMenu ? -1 : p.containerMenu.containerId);
        BotInput.of(p).screen.requestClose();
    }

    public static boolean inventoryOpen(ServerPlayer p) {
        return BotInput.of(p).screen.isOpen() || p.containerMenu != p.inventoryMenu;
    }

    public static boolean inventoryBusy(ServerPlayer p) {
        var unit = BotInput.host.unit(p);
        return BotInput.of(p).screen.busy() || BotInput.of(p).txns.busy() || HostFetch.of(p).busy()
                || p.containerMenu != p.inventoryMenu || !p.containerMenu.getCarried().isEmpty()
                || unit != null && unit.loadoutActive();
    }

    /** Net只用现有热栏物品；未开始的计划继续暂停，真实菜单 / 游标 / 半笔点击仍拥有双手。 */
    public static boolean rescueItemBusy(ServerPlayer p) {
        BotInput in = BotInput.of(p);
        return io.github.noncontextual.playerecho.brain.control.FlightInventoryGate.blocked(in.screen.busy(),
                p.containerMenu == p.inventoryMenu, p.containerMenu.getCarried().isEmpty(),
                in.txns.open(), in.inventoryActionQueued());
    }

    /** 只能在HEAD读上次已完成的关闭，或原生close返回之后调用；不处理游标或重放点击。 */
    public static void reconcileRescueMenu(ServerPlayer p) {
        BotInput in = BotInput.of(p);
        in.txns.observeClosed(!in.screen.busy(), p.containerMenu == p.inventoryMenu,
                p.containerMenu.getCarried().isEmpty());
    }

    /**
     * 已打开的背包或世界容器里点一下格子（ClickSlot），照 ServerPlayNetworkHandler.onClickSlot 走 ScreenHandler.onSlotClick；
     * 界面没开着时客户端发不出这个包，动作作废；切换到其它handler后旧点击作废。slot 是当前handler的格号。
     */
    public static void clickSlot(ServerPlayer p, int slot, int button, ClickType type) {
        var expected = p.containerMenu;
        BotInput.of(p).act(BotInput.Kind.INVENTORY, q -> { if (q.containerMenu == expected) HostFetch.of(q).observeTransaction(() -> ClientInventory.click(q, slot, button, type)); });
    }


    /** 决策侧把背包 / 容器事务交给（或重交给）输入层（invTxn，S2-6）；下一 tick HEAD 执行 */
    public static void submitTxn(ServerPlayer p, io.github.noncontextual.playerecho.brain.core.InvTxn t) {
        BotInput in = BotInput.of(p);
        var running = in.txns.current();
        boolean wasFinished = t != null && t.finished();
        in.txns.grant(t, p.level().getServer().getTickCount());
        // 调试（TODO 4zal 取物落不了地）：第一次交给执行器、或忙着别的被拒，各打一行；同一事务每 tick 重交不再打
        if (InputSession.debug && t != null && running != t && !wasFinished) {
            if (t.finished()) ModLog.LOG.info("[txn] {} rejected {} result={} running={}", p.getName().getString(), t, t.result(), running);
            else ModLog.LOG.info("[txn] {} granted {} menu={} cursor={}", p.getName().getString(), t, InventoryTxnHands.menuName(p), p.containerMenu.getCarried());
        }
    }

    /** 提交方放弃进行中的事务（关背包 / 敌人近了）：开着就当场关 */
    static void abortTxn(ServerPlayer p, io.github.noncontextual.playerecho.brain.core.AtomResult why) {
        BotInput in = BotInput.of(p);
        if (in.txns.busy()) in.txns.abort(new InventoryTxnHands(p, in, BotInput.host, in.menuAtHead), why);
    }

    /**
     * 误开的界面当 tick 关掉（S2-6）：刚被右键接受的方块记入 menu.blockBan（S2-3，之后对它右键加潜行）；
     * 挡下的那次右键 blocked 留到下一 tick 重发，由容器守卫按住潜行，不丢意图
     */
    static void closeStray(ServerPlayer p, BotInput in, int now, BotInput.Action blocked) {
        var unit = BotInput.host.unit(p);
        if (unit != null && now - in.lastBlockUseAt <= 3) {
            int ban = (int) unit.inputHabits().need("menu.blockBan");
            MenuGuard.ban(unit, p, BlockPos.of(in.lastBlockUse), now, ban);
            if (InputSession.debug) ModLog.LOG.info("[menu] {} unexpected menu from {} banned {} ticks", p.getName().getString(), BlockPos.of(in.lastBlockUse), ban);
            in.lastBlockUseAt = Long.MIN_VALUE / 2;
        }
        in.closeInventoryMenu(p);
        in.strayCloses++;
        if (blocked != null) {
            in.reissue.clear();
            in.reissue.add(blocked);
            // 现在就按潜行：移动包本 tick 末发出，下一 tick 重发的右键已在潜行里
            in.require(io.github.noncontextual.playerecho.brain.control.KeyArbiter.Key.SNEAK, io.github.noncontextual.playerecho.brain.control.KeyArbiter.Need.MUST, "strayUse");
        }
    }
}
