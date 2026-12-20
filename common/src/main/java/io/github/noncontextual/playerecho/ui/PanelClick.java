package io.github.noncontextual.playerecho.ui;

import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderNotify;
import io.github.noncontextual.playerecho.army.Tokens;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.Items;

/**
 * 箱子面板的一套点法（design/panel_rules.md 守则 2，作者 11-07）：所有箱子界面（首领面板、编队、选择箱、kit、特殊物品）按格的类别把原版点击归成一下点击。
 * 左键 = 做格子名字写的那件事；右键用于状态格（上一个值）、数量格（−1）和明确可编辑的动作；Shift（或潜行）在数量格 ±10；
 * 数字键 1–7 只用在人数格（100–700）。导航格位见 {@link #BACK} 等（守则 7、10：6 行大箱子；编队属性页按内容定行数，见 {@link #rowsFor}）。
 */
public final class PanelClick {
    /**
     * 格的类别（守则 1）；COUNT = ±1 的数量格，HEADCOUNT = 认数字键的人数格，INFO = 只读；
     * EDITABLE = 左键按所示参数进入行动、右键编辑同一动作；kit 列表仍用 Shift + 右键编辑末影箱
     */
    public enum Kind { STATE, COUNT, HEADCOUNT, ACTION, ENTRY, OPTION, INFO, EDITABLE }

    /** 归好的一下点击：right = 右键（状态格上一个 / 数量格 −1），shift = Shift 或潜行，key = 数字键 1–7 设的人数（−1 = 不是数字键） */
    public record Click(boolean right, boolean shift, int key) {
        /** 数量格这一下的步长：±1，Shift ±10 */
        public int step() {
            return (shift ? 10 : 1) * (right ? -1 : 1);
        }

        /** 状态格这一下的方向：右键上一个 */
        public int dir() {
            return right ? -1 : 1;
        }
    }

    /** 6 行箱子的固定导航格（守则 7、10）：返回 = 最后一行第一格，翻页 = 最后一行中间两格（第 4、6 格，第 5 格放页码），确认 = 最后一行最后一格 */
    public static final int ROWS = 6, SIZE = 54, LIST = 45, BACK = 45, PREV = 48, PAGE = 49, NEXT = 50, CONFIRM = 53;

    /** 6 行列表页的内容区：第 1–4 行的第 1–7 列，最外一圈是黑玻璃 */
    public static final int COLS = 7, GRID = 28;

    /** 内容区第 i 项的格号（从 0 起） */
    public static int cell(int i) {
        return (i / COLS + 1) * 9 + i % COLS + 1;
    }

    /** 格号是内容区第几项；外圈和底行为 −1 */
    public static int index(int slot) {
        int row = slot / 9, col = slot % 9;
        return slot < 0 || row < 1 || row > 4 || col < 1 || col > COLS ? -1 : (row - 1) * COLS + col - 1;
    }

    /** rows 行箱子的返回格（最后一行第一格） */
    public static int back(int rows) {
        return (rows - 1) * 9;
    }

    /** rows 行箱子的确认格（最后一行最后一格） */
    public static int confirm(int rows) {
        return rows * 9 - 1;
    }

    /** 自适应箱子和六行箱子的箭头在同一列。 */
    static int turnPage(int page, int pages, int slot) {
        return pages <= 1 ? 0 : Math.floorMod(page + (slot % 9 == PREV % 9 ? -1 : 1), pages);
    }

    /** 翻页三格（L0 / E0 的 48–50）：一页时两箭头灰显、不画点法 */
    static void renderPages(SimpleContainer inventory, int rows, int page, int pages) {
        int base = back(rows);
        boolean multiple = pages > 1;
        inventory.setItem(base + 3, pager(multiple ? Items.ARROW : Items.GRAY_DYE, prevLabel(), multiple, PanelLore.tr("nav.prev"), pageLabel(page, pages)));
        inventory.setItem(base + 4, PanelCell.of(Items.PAPER).name(pageLabel(page, pages), ChatFormatting.WHITE).build());
        inventory.setItem(base + 5, pager(multiple ? Items.SPECTRAL_ARROW : Items.GRAY_DYE, nextLabel(), multiple, PanelLore.tr("nav.next"), pageLabel(page, pages)));
    }

    /** 页码格的名字（page 从 0 起）；测试按它找格，不写死译文 */
    public static Component pageLabel(int page, int pages) {
        return PanelLore.tr("nav.page", page + 1, pages);
    }

    public static Component prevLabel() {
        return Component.literal("◀ ").append(PanelLore.tr("nav.prev"));
    }

    public static Component nextLabel() {
        return PanelLore.tr("nav.next").append(" ▶");
    }

    private static net.minecraft.world.item.ItemStack pager(net.minecraft.world.item.Item icon, Component name, boolean multiple, Component left, Component label) {
        PanelCell cell = PanelCell.of(icon).name(name, multiple ? ChatFormatting.YELLOW : ChatFormatting.GRAY).about(label);
        return (multiple ? cell.left(left) : cell).build();
    }

    /** 统一返回格（守则 7）：橡木门 + 黄色「返回」/「取消」标题，不带冒号 */
    static PanelCell backButton(Component title) {
        return PanelCell.of(Items.OAK_DOOR).name(title, ChatFormatting.YELLOW);
    }

    static PanelCell backCell(Component title, Component to) {
        return backButton(title).left(to);
    }

    static PanelCell backCell(Component to) {
        return backCell(PanelLore.tr("nav.back"), to);
    }

    static PanelCell backCell(String to) {
        return backCell(PanelLore.tr("nav.back"), Component.literal(to));
    }

    /** 统一只读信息格：书 + 青色标题 */
    static PanelCell infoCell(Component title) {
        return PanelCell.of(Items.BOOK).name(title, ChatFormatting.AQUA);
    }

    /**
     * 守则 10 的例外（stance_v3 §7，作者 11-07「自适应箱子行数，不然会比较难看」）：编队属性页与它们的子属性 / 选择页按内容定行数 = 内容行 + 1 行导航；
     * 放不下 5 行内容时用 6 行并翻页
     */
    public static int rowsFor(int cells) {
        int content = Math.max(1, (cells + 8) / 9);
        return content <= ROWS - 1 ? content + 1 : ROWS;
    }

    /** 原版 9×N 箱子 */
    static net.minecraft.world.inventory.MenuType<net.minecraft.world.inventory.ChestMenu> type(int rows) {
        return switch (rows) {
            case 1 -> net.minecraft.world.inventory.MenuType.GENERIC_9x1;
            case 2 -> net.minecraft.world.inventory.MenuType.GENERIC_9x2;
            case 3 -> net.minecraft.world.inventory.MenuType.GENERIC_9x3;
            case 4 -> net.minecraft.world.inventory.MenuType.GENERIC_9x4;
            case 5 -> net.minecraft.world.inventory.MenuType.GENERIC_9x5;
            default -> net.minecraft.world.inventory.MenuType.GENERIC_9x6;
        };
    }
    /** 提示栏里草稿改动的后缀（守则 9）；标题不再带它（R16，标题见 {@link PanelTitle}） */
    public static final String UNCONFIRMED = "（未确认）";

    private PanelClick() {}

    /**
     * 过期拒绝（design/army_model.md §6 第 6 条、状态表第 19 行，作者 11-15「信物失效时开着的面板要拒绝」）：首领界面上的每一次点击先问
     * 「点的人此刻是不是这个界面对着的那支军队的首领」。不是（那支军队的信物被拿走、被重领作废、弹掉；他身上别的信物还在也一样）→ 提示一行、
     * 关界面、这一下不执行。首领面板、编队页、选择箱、编队命名这四种界面的点击入口都先调它，别处不另判
     */
    static boolean stale(net.minecraft.server.level.ServerPlayer viewer) {
        LeaderArmy army = StrikePanel.army(viewer);
        if (Tokens.carries(viewer, army.faction)) return false;
        LeaderNotify.actionBar(viewer, army.label() + " 的信物已失效或不在你身上，没有执行");
        viewer.closeContainer();
        return true;
    }

    /**
     * 原版点击 → 这一格的一下点击；null = 这一下什么都不做（动作 / 入口 / 选项格的右键、非人数格的数字键、拖拽、双击收集、丢弃等）
     *
     * @param button  原版 button（PICKUP / QUICK_MOVE：0 左、1 右；SWAP：数字键 0–8）
     * @param sneaking 玩家正在潜行（同 Shift，原版潜行点击不发 QUICK_MOVE 时也认）
     */
    public static Click of(Kind kind, int button, ClickType action, boolean sneaking) {
        if (kind == null) return null;
        if (action == ClickType.SWAP)
            return kind == Kind.HEADCOUNT && CountKeys.key(button) ? new Click(false, false, CountKeys.wanted(button)) : null;
        if (action != ClickType.PICKUP && action != ClickType.QUICK_MOVE) return null;
        if (button != 0 && button != 1) return null;
        boolean right = button == 1, shift = action == ClickType.QUICK_MOVE || sneaking;
        return switch (kind) {
            case STATE -> new Click(right, false, -1);
            case COUNT, HEADCOUNT, EDITABLE -> new Click(right, shift, -1);
            case ACTION, ENTRY, OPTION, INFO -> right ? null : new Click(false, shift, -1);
        };
    }

    /** 点击说明写进操作段；左键「只读…」是简介「仅查看…」 */
    public static PanelCell hints(PanelCell cell, Kind kind, String left, String right) {
        if (left != null && left.startsWith("只读")) cell.intro("仅查看" + left.substring(2));
        else if (left != null) cell.left(left);
        if (hasRight(kind) && right != null) cell.right(right);
        if (kind == Kind.COUNT || kind == Kind.HEADCOUNT) cell.shift(SHIFT_HINT);
        if (kind == Kind.HEADCOUNT) cell.digit(DIGIT_KEYS, DIGIT_HINT);
        return cell;
    }

    private static final String SHIFT_HINT = "×10", DIGIT_KEYS = "数字键 1–7", DIGIT_HINT = "设为 100–700";

    private static boolean hasRight(Kind kind) {
        return kind == Kind.STATE || kind == Kind.COUNT || kind == Kind.HEADCOUNT || kind == Kind.EDITABLE;
    }

    /** 放行下方背包的原版点击：背包区的拿放、数字键、丢弃，以及箱子外的左右键 */
    static boolean pocketMove(int slot, int cells, ClickType action) {
        return slot >= cells && (action == ClickType.PICKUP || action == ClickType.SWAP || action == ClickType.THROW)
                || slot == net.minecraft.world.inventory.AbstractContainerMenu.SLOT_CLICKED_OUTSIDE && action == ClickType.PICKUP;
    }

    static boolean clone(ClickType action) {
        return action == ClickType.CLONE;
    }

    static boolean quickMove(ClickType action) {
        return action == ClickType.QUICK_MOVE;
    }

    static boolean throwKey(ClickType action) {
        return action == ClickType.THROW;
    }

    static boolean drag(ClickType action) {
        return action == ClickType.QUICK_CRAFT;
    }

    /** 拿着光标物品的普通或 Shift 左右键（垃圾桶销毁） */
    static boolean cursorDrop(ClickType action, int button) {
        return (action == ClickType.PICKUP || action == ClickType.QUICK_MOVE) && (button == 0 || button == 1);
    }
}
