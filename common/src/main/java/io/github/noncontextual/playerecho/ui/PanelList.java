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
 * pecho_ui_1214 §1.1 目录页：外圈黑玻璃，中间 7 × 4 格是筛选后的条目（{@link PanelClick#cell}），底行 45 返回、46 筛选、48–50 翻页、53 说明，47 / 51 / 52 由子类画。
 * 管理模式（pick == null）只给管理员；选择模式见 {@link PanelPick}。点条目先按身份（ref）和打开时内容（{@link #same}）复验，过期只刷新，
 * 不把旧槽号当新记录。切页带走 {@link State}，返回时 {@link #reopen} 重读并把页码夹到可用范围。
 */
public abstract class PanelList<E> extends PanelMenu {
    public static final int PER_PAGE = PanelClick.GRID, BACK = PanelClick.BACK, FILTER = 46, CREATE = 47, EXTRA = 51, TAIL = 52, HELP = 53, EMPTY = 22;

    /**
     * 切页带走、返回时还原的列表状态；filter 是 {@link #filters} 的下标，page 从 0 起；
     * fold = 展开的那一组（{@link #fold}，总览里折叠组的序号从 1 起），0 = 总览
     */
    public record State(int filter, int page, int fold) {
        public static final State FIRST = new State(0, 0, 0);
    }

    protected final SimpleContainer inv;
    protected final PanelPick pick;
    protected final Runnable back;
    /** 选择模式的 47：「阵营预设」「恢复默认人选」一类的附加动作 */
    protected BotPanel.Extra extra;
    protected State state;
    private final List<E> shown = new ArrayList<>();
    /** 本页总览里折叠格的组序号、套数、现用的在不在里面（按 ref） */
    final java.util.Map<String, int[]> folded = new java.util.HashMap<>();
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
        int i = PanelClick.index(slot);
        return i >= 0 && i < shown.size() ? shown.get(i) : null;
    }

    /** 条目身份：完整引用 */
    protected abstract String ref(E e);

    /** 条目格：图标、名字、说明；点法行和「✓ 已选」由这里按模式补。每次调用给新格 */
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

    /**
     * 折叠键（ontology §2.1：内置键的 XXX）：同键多于一条时总览只列第一条并标套数，点开后只列这一组，返回格回总览；null = 这一条不折叠
     */
    protected String fold(E e) {
        return e instanceof io.github.noncontextual.playerecho.army.PresetCatalog.Entry p ? p.family() : null;
    }

    /** 选择模式能否 R 看详情（简单选项表不能） */
    protected boolean viewable() {
        return true;
    }

    /** 46 的类别名；少于两项不画 */
    protected List<Component> filters() {
        return List.of();
    }

    /** 上级页名（返回格的说明） */
    protected Component backTo() {
        return PanelLore.tr("nav.back");
    }

    /** 说明格：本页读写对象、点法、限制 */
    protected List<Component> help() {
        return List.of();
    }

    /** 子类画的底格（{@link #CREATE}、{@link #EXTRA}、{@link #TAIL}，只在管理模式）；null = 不画 */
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

    /** rows() 按折叠取总览或展开的一组；folded 记下总览里的折叠格 */
    private List<E> listed() {
        List<E> all = rows();
        folded.clear();
        java.util.Map<String, List<E>> groups = new java.util.LinkedHashMap<>();
        for (E e : all) {
            String k = fold(e);
            if (k != null) groups.computeIfAbsent(k, x -> new ArrayList<>()).add(e);
        }
        List<String> multi = groups.entrySet().stream().filter(g -> g.getValue().size() > 1).map(java.util.Map.Entry::getKey).toList();
        if (state.fold() > multi.size()) state = new State(state.filter(), 0, 0);
        if (state.fold() > 0) return groups.get(multi.get(state.fold() - 1));
        List<E> out = new ArrayList<>();
        for (E e : all) {
            String k = fold(e);
            List<E> g = k == null ? null : groups.get(k);
            if (g != null && g.size() > 1) {
                if (g.getFirst() != e) continue;
                folded.put(ref(e), new int[]{multi.indexOf(k) + 1, g.size(), pick != null && g.stream().anyMatch(x -> ref(x).equals(pick.current())) ? 1 : 0});
            }
            out.add(e);
        }
        return out;
    }

    private boolean expanded() {
        return state.fold() > 0;
    }

    @Override
    protected void draw() {
        for (int i = 0; i < PanelClick.SIZE; i++) inv.setItem(i, StrikePanel.filler());
        java.util.Arrays.fill(owned, false);
        List<E> all = listed();
        total = all.size();
        pages = Math.max(1, (total + PER_PAGE - 1) / PER_PAGE);
        state = new State(state.filter(), Math.clamp(state.page(), 0, pages - 1), state.fold());
        shown.clear();
        for (int i = 0; i < PER_PAGE && state.page() * PER_PAGE + i < total; i++) {
            E e = all.get(state.page() * PER_PAGE + i);
            shown.add(e);
            inv.setItem(PanelClick.cell(i), decorate(e).build());
        }
        if (total == 0) inv.setItem(EMPTY, PanelCell.of(Items.PAPER).name(PanelLore.tr("edit.empty"), ChatFormatting.GRAY).build());
        if (expanded()) inv.setItem(BACK, PanelClick.backCell(PanelLore.tr("fold.back")).about(PanelLore.tr("nav.count", total)).build());
        else if (back != null) inv.setItem(BACK, PanelClick.backCell(backTo()).build());
        List<Component> f = filters();
        if (f.size() > 1) inv.setItem(FILTER, PanelCell.of(Items.HOPPER).name(PanelLore.tr("nav.filter"), ChatFormatting.AQUA)
                .about(f.get(state.filter())).about(PanelLore.tr("nav.count", total))
                .left(PanelLore.tr("hint.next")).right(PanelLore.tr("hint.prev")).build());
        drawOwn(CREATE);
        PanelClick.renderPages(inv, PanelClick.ROWS, state.page(), pages);
        drawOwn(EXTRA);
        drawOwn(TAIL);
        PanelCell help = PanelCell.of(Items.KNOWLEDGE_BOOK).name(PanelLore.tr("nav.help"), ChatFormatting.AQUA);
        for (Component line : help()) help.about(line);
        inv.setItem(HELP, help.build());
        if (!extraShown()) return;
        PanelCell cell = PanelCell.of(extra.icon()).name(extra.name(), ChatFormatting.AQUA);
        if (extra.about() != null) cell.about(extra.about());
        inv.setItem(CREATE, cell.left(extra.name()).build());
    }

    private boolean extraShown() {
        return pick != null && extra != null;
    }

    private PanelCell decorate(E e) {
        PanelCell cell = card(e);
        int[] fold = folded.get(ref(e));
        if (fold != null) {
            if (fold[2] == 1) cell.mark(PanelLore.tr("edit.selected")).glint(true);
            return cell.mark(PanelLore.tr("fold.count", fold[1])).left(PanelLore.tr("fold.open"));
        }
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
        if (slot == CREATE && extraShown()) return PanelClick.Kind.ACTION;
        E e = shownAt(slot);
        if (e != null) {
            if (folded.containsKey(ref(e))) return PanelClick.Kind.ENTRY;
            if (pick == null) return manageKind(e);
            return viewable() ? PanelClick.Kind.EDITABLE : PanelClick.Kind.OPTION;
        }
        if (owned[slot]) return ownKind(slot);
        return switch (slot) {
            case FILTER -> filters().size() > 1 ? PanelClick.Kind.STATE : null;
            case PanelClick.PREV, PanelClick.NEXT -> pages > 1 ? PanelClick.Kind.ENTRY : null;
            case BACK -> expanded() || back != null ? PanelClick.Kind.ENTRY : null;
            default -> null;
        };
    }

    @Override
    protected boolean onClick(int slot, PanelClick.Click c) {
        if (slot == CREATE && extraShown()) {
            extra.run().run();
            return true;
        }
        E old = shownAt(slot);
        if (old != null) {
            E now = null;
            int[] fold = folded.get(ref(old));
            if (fold != null) {
                state = new State(state.filter(), 0, fold[0]);
                return false;
            }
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
            case FILTER -> state = new State(Math.floorMod(state.filter() + c.dir(), filters().size()), 0, 0);
            case PanelClick.PREV, PanelClick.NEXT ->
                    state = new State(state.filter(), PanelClick.turnPage(state.page(), pages, slot), state.fold());
            case BACK -> {
                if (expanded()) {
                    state = new State(state.filter(), 0, 0);
                    return false;
                }
                back.run();
                return true;
            }
            default -> { }
        }
        return false;
    }
}
