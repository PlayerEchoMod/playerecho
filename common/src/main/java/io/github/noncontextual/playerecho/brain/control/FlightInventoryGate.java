package io.github.noncontextual.playerecho.brain.control;

/** Net已接管的热栏物品：计划可以暂停，实际菜单 / 游标 / 点击仍拥有双手。 */
public final class FlightInventoryGate {
    private FlightInventoryGate() {}

    public static boolean blocked(boolean screenBusy, boolean playerMenu, boolean cursorEmpty, boolean transactionStarted, boolean inventoryAction) {
        return screenBusy || !playerMenu || !cursorEmpty || transactionStarted || inventoryAction;
    }
}
