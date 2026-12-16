package io.github.noncontextual.playerecho.ui;

import io.github.noncontextual.playerecho.army.LeaderNotify;
import io.github.noncontextual.playerecho.access.Perm;
import java.util.function.BiFunction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.ItemStack;

/**
 * 箱子面板的基类（AG1128 R7 第 2 项）：点击前置只写在这里——只认打开它的人、格类 → {@link PanelClick#of}（守则 2 一套点法）、
 * 首领界面先过 {@link PanelClick#stale}、非管理员按 {@link #opOnly} 拒（权限只这一处，AG1128 R8.5）、再按面板的 {@link #refusal}；面板只说每格是什么类、点了做什么。
 * 不继承的：KitEditor（自由拖放的编辑箱）、SquadRenamePanel（铁砧）。
 */
abstract class PanelMenu extends ChestMenu {
    protected final ServerPlayer viewer;
    private final int cells;

    PanelMenu(MenuType<?> type, int syncId, Inventory playerInv, Container container, int rows, ServerPlayer viewer) {
        super(type, syncId, playerInv, container, rows);
        this.viewer = viewer;
        this.cells = rows * 9;
    }

    /** 打开一页：先构造完（子类字段就位）再 {@link #draw} 第一遍，再交给原版发给客户端 */
    static void show(ServerPlayer p, Component title, BiFunction<Integer, Inventory, ? extends PanelMenu> make) {
        p.openMenu(new SimpleMenuProvider((id, inv, pl) -> {
            PanelMenu menu = make.apply(id, inv);
            menu.draw();
            return menu;
        }, title));
    }

    /** 重画全部格（{@link #show} 打开时、{@link PanelList} / {@link PanelEditor} 每下点击后） */
    protected void draw() {
    }

    /** 这一格的格类；null = 空格 / 什么都不做 */
    protected abstract PanelClick.Kind kindAt(int slot);

    /** 归好的一下点击；true = 已换界面或关了（不再 {@link #settle}） */
    protected abstract boolean onClick(int slot, PanelClick.Click click);

    /** 对着一支军队的首领界面：每一下点击先问信物还在不在（army_model §6 第 6 条） */
    protected boolean armyBound() {
        return false;
    }

    /** 只给管理员的格（{@link Perm#op(ServerPlayer)}）；非管理员点了按 {@link #opRefusal} 拒，不再问 {@link #refusal} */
    protected boolean opOnly(int slot, PanelClick.Click click) {
        return false;
    }

    /** 非管理员点了只给管理员的格：动作栏的原因；"" = 静默 */
    protected String opRefusal(int slot) {
        return Perm.OPS_ONLY;
    }

    /** 管理员以外的拒绝（灰格的原因）：null = 能点；"" = 静默不执行；其余 = 动作栏的原因 */
    protected String refusal(int slot, PanelClick.Click click) {
        return null;
    }

    /** 被 {@link #refusal} 拒绝时（在动作栏提示之前） */
    protected void refused() {
    }

    /** 下半的玩家背包照原版拿放（守则 13；E0 的 42 拿物品取样）。双击收集、拖拽会碰到面板格，不放行 */
    protected boolean pocket() {
        return false;
    }

    /** 进 PanelClick 之前的原版点击（kit 列表的垃圾桶）；true = 已处理，接着 {@link #settle} */
    protected boolean raw(int slot, int button, ClickType action) {
        return false;
    }

    /** 连续点击确认用。click 为 null 表示这下未触发面板格。 */
    protected void beforeClick(int slot, PanelClick.Click click) {
    }

    /** 这一下不算或做完后（没换界面）：要重画的面板在这里重画，撤回客户端的假移动 */
    protected void settle() {
    }

    /** 放行下方背包时，点箱子外面、按 Q 是否照原版丢进世界；光标或背包里可能有本页条目的页面关掉 */
    protected boolean throwsToWorld() {
        return true;
    }

    /** 原版的点击处理（只给 {@link #raw} 放行背包用） */
    protected final void vanillaClick(int slot, int button, ClickType action) {
        super.clicked(slot, button, action, viewer);
    }

    @Override
    public final void clicked(int slot, int button, ClickType action, Player player) {
        if (player != viewer) return;
        boolean below = PanelClick.pocketMove(slot, cells, action) && (throwsToWorld() || slot != SLOT_CLICKED_OUTSIDE && !PanelClick.throwKey(action));
        if (pocket() && below) vanillaClick(slot, button, action);
        if (pocket() && below || raw(slot, button, action)) {
            beforeClick(slot, null);
            settle();
            return;
        }
        PanelClick.Click click = slot >= 0 && slot < cells ? PanelClick.of(kindAt(slot), button, action, viewer.isShiftKeyDown()) : null;
        beforeClick(slot, click);
        if (click != null) {
            if (armyBound() && PanelClick.stale(viewer)) return;
            String no = opOnly(slot, click) && !Perm.op(viewer) ? opRefusal(slot) : refusal(slot, click);
            if (no != null) {
                refused();
                if (!no.isEmpty()) LeaderNotify.actionBar(viewer, no);
                return;
            }
            if (onClick(slot, click)) return;
        }
        settle();
    }

    @Override
    public final ItemStack quickMoveStack(Player player, int slot) {
        return ItemStack.EMPTY;
    }

    @Override
    public final boolean stillValid(Player player) {
        return player == viewer;
    }
}
