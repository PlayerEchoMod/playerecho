package io.github.noncontextual.playerecho.ui;

import io.github.noncontextual.playerecho.army.LeaderNotify;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.Items;

/**
 * pecho_ui_1214 §1.1 目录页：0–44 是筛选后第 45 × page + slot 条，底行 L0（45 角格、46 筛选、48–50 翻页、51 返回、52 说明，47 / 53 及 Kit 的 45 由子类画）。
 * 管理模式（pick == null）只给管理员；选择模式见 {@link PanelPick}。点条目先按身份（ref）和打开时内容（{@link #same}）复验，过期只刷新，
 * 不把旧槽号当新记录。切页带走 {@link State}，返回时 {@link #reopen} 重读并把页码夹到可用范围。
 */
public abstract class PanelList<E> extends PanelMenu {
    public static final int PER_PAGE = 45, CORNER = 45, FILTER = 46, CREATE = 47, BACK = 51, HELP = 52, TAIL = 53, EMPTY = 22;

    /** 45 格：阵营筛选（白旗，打法 / 熟练度 / Bot）、返回（门，51 留空：阵营、召唤、选项表）、子类自画（Kit 的特殊物品，仅管理模式） */
    public enum Corner { NONE, FACTION, BACK, OWN }

    /** 切页带走、返回时还原的列表状态；filter / faction 是 {@link #filters} / {@link #factions} 的下标，page 从 0 起 */
    public record State(int filter, int faction, int page) {
        public static final State FIRST = new State(0, 0, 0);
    }

    protected final SimpleContainer inv;
    protected final PanelPick pick;
    protected final Runnable back;
    protected State state;
    private final List<E> shown = new ArrayList<>();
    private final boolean[] owned = new boolean[PanelClick.SIZE];
    private int pages = 1, total;

    protected PanelList(int id, Inventory playerInv, ServerPlayer viewer, State state, PanelPick pick, Runnable back) {
        this(id, playerInv, viewer, new SimpleContainer(PanelClick.SIZE), state, pick, back);
    }

    private PanelList(int id, Inventory playerInv, ServerPlayer viewer, SimpleContainer inv, State state, PanelPick pick, Runnable back) {
        super(MenuType.GENERIC_9x6, id, playerInv, inv, PanelClick.ROWS, viewer);
        this.inv = inv;
        this.state = state;
        this.pick = pick;
        this.back = back;
    }

    // ---------------- 子类给 ----------------

    /** 本页条目：按 state 的两个筛选取交集（选择模式 presetsOnly 时只留预设），按类别、阵营、名称、ref 稳定排序 */
    protected abstract List<E> rows();

    // 夹具核对屏幕上的快照，不能重新读档替换已经显示的行。
    final E shownAt(int slot) {
        return slot >= 0 && slot < shown.size() ? shown.get(slot) : null;
    }

    /** 条目身份：完整引用 */
    protected abstract String ref(E e);

    /** 0–44 的格：图标、名字、说明；点法行和「✓ 已选」由这里按模式补。每次调用给新格 */
    protected abstract PanelCell card(E e);

    /** 条目叫什么（hint.select / view、nav.create 的参数） */
    protected abstract Component noun();

    /** 带着 state 重开本页（子页返回、铁砧取消） */
    protected abstract void reopen(State state);

    /** 管理模式点条目；true = 已换页 */
    protected abstract boolean manage(E e, PanelClick.Click c);

    /** 只读详情（选择模式 R）；back 回本页原状态 */
    protected abstract void view(E e, Runnable back);

    // ---------------- 可选 ----------------

    /** 打开时内容与现在的同一条是否仍一致；不一致 = 过期 */
    protected boolean same(E shown, E now) {
        return Objects.equals(shown, now);
    }

    /** 管理模式条目的格类与点法行 */
    protected PanelClick.Kind manageKind(E e) {
        return PanelClick.Kind.EDITABLE;
    }

    protected Component manageLeft(E e) {
        return null;
    }

    protected Component manageRight(E e) {
        return null;
    }

    /** 选择模式 L 的动作：默认回传 ref */
    protected void choose(E e) {
        pick.chosen().accept(ref(e));
    }

    /** 选择模式能否 R 看详情（简单选项表不能） */
    protected boolean viewable() {
        return true;
    }

    /** 46 的类别名；少于两项不画 */
    protected List<Component> filters() {
        return List.of();
    }

    protected Corner corner() {
        return Corner.NONE;
    }

    /** Corner.FACTION 的阵营名，0 = 全部 */
    protected List<Component> factions() {
        return List.of();
    }

    /** 上级页名（返回格的说明） */
    protected Component backTo() {
        return PanelLore.tr("nav.back");
    }

    /** 52 说明：本页读写对象、点法、限制 */
    protected List<Component> help() {
        return List.of();
    }

    /** 子类画的底格（45 = Corner.OWN、47、53，45 已是返回时还有 51，只在管理模式）；null = 不画 */
    protected PanelCell own(int slot) {
        return null;
    }

    protected PanelClick.Kind ownKind(int slot) {
        return PanelClick.Kind.ACTION;
    }

    protected boolean onOwn(int slot, PanelClick.Click c) {
        return false;
    }

    /** 47 的常用样子：铁砧「新建%s」 */
    protected PanelCell createCell() {
        return PanelCell.of(Items.ANVIL).name(PanelLore.tr("nav.create", noun()), ChatFormatting.AQUA);
    }

    // ---------------- 状态 ----------------

    public int page() {
        return state.page();
    }

    public int pages() {
        return pages;
    }

    /** 回本页原状态的去处（给子页当 back） */
    protected Runnable here() {
        State at = state;
        return () -> reopen(at);
    }

    // ---------------- 渲染与分发 ----------------

    @Override
    protected void draw() {
        for (int i = 0; i < PanelClick.SIZE; i++) inv.setItem(i, StrikePanel.filler());
        java.util.Arrays.fill(owned, false);
        List<E> all = rows();
        total = all.size();
        pages = Math.max(1, (total + PER_PAGE - 1) / PER_PAGE);
        state = new State(state.filter(), state.faction(), Math.clamp(state.page(), 0, pages - 1));
        shown.clear();
        for (int i = 0; i < PER_PAGE && state.page() * PER_PAGE + i < total; i++) {
            E e = all.get(state.page() * PER_PAGE + i);
            shown.add(e);
            inv.setItem(i, decorate(e).build());
        }
        if (total == 0) inv.setItem(EMPTY, PanelCell.of(Items.PAPER).name(PanelLore.tr("edit.empty"), ChatFormatting.GRAY).build());
        switch (corner()) {
            case FACTION -> {
                List<Component> f = factions();
                if (!f.isEmpty()) inv.setItem(CORNER, PanelCell.of(Items.WHITE_BANNER).name(PanelLore.tr("nav.faction"), ChatFormatting.AQUA)
                        .about(f.get(state.faction())).about(PanelLore.tr("nav.count", total))
                        .left(PanelLore.tr("hint.next")).right(PanelLore.tr("hint.prev")).build());
            }
            case BACK -> inv.setItem(CORNER, backCell());
            case OWN -> drawOwn(CORNER);
            case NONE -> { }
        }
        List<Component> f = filters();
        if (f.size() > 1) inv.setItem(FILTER, PanelCell.of(Items.HOPPER).name(PanelLore.tr("nav.filter"), ChatFormatting.AQUA)
                .about(f.get(state.filter())).about(PanelLore.tr("nav.count", total))
                .left(PanelLore.tr("hint.next")).right(PanelLore.tr("hint.prev")).build());
        drawOwn(CREATE);
        PanelClick.renderPages(inv, PanelClick.ROWS, state.page(), pages);
        if (corner() != Corner.BACK && back != null) inv.setItem(BACK, backCell());
        else if (corner() == Corner.BACK) drawOwn(BACK);
        PanelCell help = PanelCell.of(Items.KNOWLEDGE_BOOK).name(PanelLore.tr("nav.help"), ChatFormatting.AQUA);
        for (Component line : help()) help.about(line);
        inv.setItem(HELP, help.build());
        drawOwn(TAIL);
    }

    private PanelCell decorate(E e) {
        PanelCell cell = card(e);
        if (pick == null) {
            Component left = manageLeft(e), right = manageRight(e);
            if (left != null) cell.left(left);
            if (right != null) cell.right(right);
            return cell;
        }
        if (ref(e).equals(pick.current())) cell.mark(PanelLore.tr("edit.selected")).glint(true);
        cell.left(PanelLore.tr("hint.select", noun()));
        return viewable() ? cell.right(PanelLore.tr("hint.view", noun())) : cell;
    }

    private net.minecraft.world.item.ItemStack backCell() {
        return PanelClick.backCell(backTo()).build();
    }

    private void drawOwn(int slot) {
        PanelCell cell = pick == null ? own(slot) : null;
        owned[slot] = cell != null;
        if (cell != null) inv.setItem(slot, cell.build());
    }

    @Override
    protected void settle() {
        draw();
        sendAllDataToRemote();
    }

    @Override
    protected boolean armyBound() {
        return pick != null && pick.army();
    }

    @Override
    protected boolean opOnly(int slot, PanelClick.Click click) {
        return pick == null || !pick.army();
    }

    @Override
    protected PanelClick.Kind kindAt(int slot) {
        if (slot < PER_PAGE) {
            if (slot >= shown.size()) return null;
            if (pick == null) return manageKind(shown.get(slot));
            return viewable() ? PanelClick.Kind.EDITABLE : PanelClick.Kind.OPTION;
        }
        if (owned[slot]) return ownKind(slot);
        return switch (slot) {
            case CORNER -> switch (corner()) {
                case FACTION -> factions().size() > 1 ? PanelClick.Kind.STATE : null;
                case BACK -> PanelClick.Kind.ENTRY;
                default -> null;
            };
            case FILTER -> filters().size() > 1 ? PanelClick.Kind.STATE : null;
            case PanelClick.PREV, PanelClick.NEXT -> pages > 1 ? PanelClick.Kind.ENTRY : null;
            case BACK -> corner() != Corner.BACK && back != null ? PanelClick.Kind.ENTRY : null;
            default -> null;
        };
    }

    @Override
    protected boolean onClick(int slot, PanelClick.Click c) {
        if (slot < PER_PAGE) {
            E old = shown.get(slot), now = null;
            for (E e : rows()) if (ref(e).equals(ref(old))) now = e;
            if (now == null || !same(old, now)) {
                LeaderNotify.actionBar(viewer, PanelLore.tr("edit.stale"));
                return false;
            }
            if (pick == null) return manage(now, c);
            if (c.right()) view(now, here());
            else choose(now);
            return true;
        }
        if (owned[slot]) return onOwn(slot, c);
        switch (slot) {
            case CORNER -> {
                if (corner() == Corner.BACK) {
                    back.run();
                    return true;
                }
                state = new State(state.filter(), Math.floorMod(state.faction() + c.dir(), factions().size()), 0);
            }
            case FILTER -> state = new State(Math.floorMod(state.filter() + c.dir(), filters().size()), state.faction(), 0);
            case PanelClick.PREV, PanelClick.NEXT ->
                    state = new State(state.filter(), state.faction(), PanelClick.turnPage(state.page(), pages, slot));
            case BACK -> {
                back.run();
                return true;
            }
            default -> { }
        }
        return false;
    }
}
