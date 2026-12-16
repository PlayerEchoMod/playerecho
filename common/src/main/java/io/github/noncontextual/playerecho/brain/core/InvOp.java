package io.github.noncontextual.playerecho.brain.core;

/**
 * HOTBAR 通道的取值之一：背包界面操作（docs/DESCEND.md §4.4）。OPEN = 按 E（下一 tick 输入阶段打开）；PICKUP = 界面里左键点一下格子
 * （PlayerScreenHandler 格号：5–8 盔甲、9–35 背包、36–44 快捷栏）；CLOSE = 关界面。
 * PLAYER_SWAP只作用于玩家菜单；SHULKER_QUICK_MOVE携带已观察菜单的syncId；THROW = 界面里 Ctrl-Q 丢整组（只在 InvTxn 里）。界面开着时移动、转头、数字键都不生效（InventoryScreen）。
 */
public record InvOp(Kind kind, int slot, int argument) {
    public InvOp(Kind kind, int slot) { this(kind, slot, -1); }
    public enum Kind { OPEN, PICKUP, PICKUP_HALF, QUICK_MOVE, CLOSE, PLAYER_SWAP, SHULKER_QUICK_MOVE, SHULKER_TAKE, CONTAINER_DEPOSIT, THROW }

    public static final InvOp OPEN = new InvOp(Kind.OPEN, -1);
    public static final InvOp CLOSE = new InvOp(Kind.CLOSE, -1);
    /** 玩家 2×2 合成格：0 = 产出格，1 = 左上原料格 */
    public static final int CRAFT_OUT = 0;
    public static final int CRAFT_IN_0 = 1;
    /** 胸甲槽的格号 */
    public static final int CHEST_SLOT = 6;
    public static final int OFFHAND_SLOT = 45;

    public static InvOp swapPlayer(int slot, int hotbar) { return new InvOp(Kind.PLAYER_SWAP, slot, hotbar); }
    /** 容器事务里 shift 点盒内第一格 resource 类物品（格号开盒那一刻才看得到，执行时按 ShulkerProbe.matches 查；没有就不点） */
    public static InvOp takeShulkerResource(int resource) { return new InvOp(Kind.SHULKER_TAKE, -1, resource); }
    /** 容器事务里 shift 点自己背包第 slot 格（0–35）存进开着的容器（SA1210 §1）；菜单格号与容器放不放得下执行时才定，放不下就不点 */
    public static InvOp depositToContainer(int slot) { return new InvOp(Kind.CONTAINER_DEPOSIT, -1, slot); }

    /** 背包界面里鼠标停在格上按 Ctrl-Q：整组丢出（原版 SlotActionType.THROW、button 1；S3-2 D6 drop 原子的背包格那一半，只在 InvTxn 里用） */
    public static InvOp throwStack(int slot) {
        return new InvOp(Kind.THROW, slot);
    }

    public static InvOp pickup(int slot) {
        return new InvOp(Kind.PICKUP, slot);
    }

    /** 背包界面里右键点格子（拿起一半或放下一颗，原版 ClickType.PICKUP、button 1，只在 InvTxn 里用） */
    public static InvOp pickupHalf(int slot) {
        return new InvOp(Kind.PICKUP_HALF, slot);
    }

    /** 背包界面里 Shift + 左键点格子（如 2×2 合成产出格快速合成，原版 ClickType.QUICK_MOVE、button 0，只在 InvTxn 里用） */
    public static InvOp quickMove(int slot) {
        return new InvOp(Kind.QUICK_MOVE, slot);
    }
}
