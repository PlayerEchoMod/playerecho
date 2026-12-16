package io.github.noncontextual.playerecho.brain.control;

/**
 * 背包界面（1.21.11）：
 * - 打开：handleInputEvents 里 inventoryKey 在数字键之后、F / 左键 / 右键之前处理，setScreen → KeyBinding.unpressAll()
 *   清掉所有键的按下状态和未处理的按下次数，所以打开那一 tick 的 F、左键、右键全部作废；
 *   同一 handleInputEvents 稍后"在用物品且右键没按着"→ stopUsingItem，所以打开时正在吃 / 举盾会停下。
 * - 开着：MinecraftClient.tick 不调 handleInputEvents（没有数字键选格、F、左右键，也没有松右键的 stopUsingItem），
 *   Keyboard.onKey 只在没有界面时登记按下（松开照常登记），所以移动、跳、潜行、疾跑键都按不下；鼠标不锁定，视角不转。
 *   只有界面里的点格子（ClickSlot）能发出去。点格子来自渲染帧里的 Screen.mouseClicked：打开那一 tick 的帧在打开之后，
 *   所以最早落在下一 tick（OPEN）。
 * - 关闭：发生在两 tick 之间的按键事件里，Mouse.lockCursor 把 attackCooldown 设成 10000：下一 tick 的左键作废，
 *   handleInputEvents 末尾左键没按着才清零（按着就一直作废）。关闭前同一段帧里的点格子属于这一 tick（CLOSED_JUST），
 *   先于关闭（CloseHandledScreen：光标上的物品、合成格退回或掉落）和这一 tick 的按键处理。
 */
public final class InventoryScreen {
    public enum Phase {
        /** 没开 */
        CLOSED,
        /** 本 tick 输入阶段打开：数字键已处理，之后的动作和按键作废 */
        OPENING,
        /** 整 tick 开着 */
        OPEN,
        /** 上一 tick 之后关上：关之前的点格子先生效；输入照常，但左键被关闭时的 attackCooldown 锁住 */
        CLOSED_JUST,
        /**
         * 背包事务（first_principles_1104 S2-6）在本 tick 输入阶段开、点、关全部做完（inv.stepGap = 0）：数字键照常，
         * 之后的动作和移动键像 OPENING 一样作废（原版开着界面那一 tick 也不发移动），tick 末界面已关
         */
        FLASH
    }

    private boolean open, openRequest, closeRequest;
    private int container = -1;

    /** World menus arrive through interaction, not the E key. A replaced menu cancels the old close request. */
    public void observeContainer(int syncId) {
        if (syncId == container) return;
        if (syncId >= 0 || container >= 0) {
            open = syncId >= 0;
            openRequest = closeRequest = false;
        }
        container = syncId;
    }

    public boolean isOpen() {
        return open;
    }

    public boolean busy() {
        return open || openRequest || closeRequest;
    }

    /** 按 E 打开（下一 tick 输入阶段生效）；已开着则无效 */
    public void requestOpen() {
        if (!open) openRequest = true;
        closeRequest = false;
    }

    /** 关掉（两 tick 之间生效） */
    public void requestClose() {
        if (open) closeRequest = true;
        openRequest = false;
    }

    /** 背包事务（InvTxnRunner）在输入阶段直接打开：不经下一 tick 的 OPENING */
    public void txnOpened() {
        open = true;
        openRequest = closeRequest = false;
    }

    /** 背包事务关上了界面（关闭包已发） */
    public void txnClosed() {
        open = false;
        openRequest = closeRequest = false;
        container = -1;
    }

    /** 撤回这一 tick 之前写下、还没生效的开 / 关请求（end_campaign §2.9 反射接管时：大脑写的界面请求作废，由反射自己写） */
    public void cancelRequests() {
        openRequest = false;
        closeRequest = false;
    }

    /** 每 tick 输入层开头调用一次，推进状态并给出这一 tick 的阶段 */
    public Phase advance() {
        if (open && closeRequest) {
            open = false;
            closeRequest = false;
            return Phase.CLOSED_JUST;
        }
        if (open) return Phase.OPEN;
        if (openRequest) {
            openRequest = false;
            open = true;
            return Phase.OPENING;
        }
        return Phase.CLOSED;
    }

    /** 数字键选格是否还处理：数字键在 inventoryKey 之前处理，打开那一 tick 仍生效（F 在之后，归 acts） */
    public static boolean selects(Phase ph) {
        return ph != Phase.OPEN;
    }

    /** F、左键、右键、挖方块是否处理 */
    public static boolean acts(Phase ph) {
        return ph == Phase.CLOSED || ph == Phase.CLOSED_JUST;
    }

    /** 移动、跳、潜行、疾跑键是否按得下 */
    public static boolean moves(Phase ph) {
        return ph == Phase.CLOSED || ph == Phase.CLOSED_JUST;
    }

    /** 鼠标是否转视角：打开那一 tick 的转动发生在打开之前的帧里 */
    public static boolean looks(Phase ph) {
        return ph != Phase.OPEN;
    }

    /** 点格子（旧的逐 tick INVENTORY 动作）是否发得出去；FLASH 那一 tick 的点击由事务自己发 */
    public static boolean clicksSlots(Phase ph) {
        return ph == Phase.OPEN || ph == Phase.CLOSED_JUST;
    }
}
