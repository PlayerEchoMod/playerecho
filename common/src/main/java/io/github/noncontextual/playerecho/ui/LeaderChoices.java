package io.github.noncontextual.playerecho.ui;

import io.github.noncontextual.playerecho.army.LeaderNotify;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * 通用选择箱：前面放选项，最后一行按守则 7 导航——第一格返回、中间三格放翻页与页码、最后一格确认（设置 + 确认页才有）。
 * 一般 6 行；编队属性页的子属性页按内容定行数（{@link PanelClick#rowsFor}，stance_v3 §7）。
 * 点击按 {@link PanelClick} 归类：选项 / 动作 / 入口格只认左键（Shift + 左 = 左），数量 / 状态格（press 非空）认左右键与 Shift。
 * 打勾格（{@link Choice#tick}）：多选页里点了只改页内暂存、当场重画「✔」，「确定（返回）」才记进上一级（stance_v3 §10 子属性确认）；
 * 单选页（{@link #single}，作者 11-08 晚）没有确认格，点一个选项就记下并往下走 / 回上一级，「✔」标现在的值。
 * 底行格（footer）：整页操作（清空 / 全选 / 全不选 …，R15）与没有确认格的页的信息格（R13）放在最后一行返回与确认之间（{@link #FOOTER}）
 */
public final class LeaderChoices extends PanelMenu {
    /** press 非空 = 数量 / 状态格（左右键、Shift 分开处理）；ticked 非空 = 打勾格（ticked 为真时画「✔」）；否则只认左键点一下 */
    public record Choice(ItemStack item, Runnable choose, Press press, PanelClick.Kind kind, BooleanSupplier ticked,
                         Supplier<String> problem) {
        public Choice(ItemStack item, Runnable choose, Press press, PanelClick.Kind kind, BooleanSupplier ticked) {
            this(item, choose, press, kind, ticked, null);
        }

        public Choice(ItemStack item, Runnable choose) { this(item, choose, null, PanelClick.Kind.OPTION, null); }
        public Choice(ItemStack item, Runnable choose, Press press) { this(item, choose, press, PanelClick.Kind.COUNT, null); }

        static Choice guarded(ItemStack item, Supplier<String> problem, Runnable choose) {
            return new Choice(item, choose, null, PanelClick.Kind.ACTION, null, problem);
        }

        /** 状态格：左键下一个、右键上一个 */
        public static Choice state(ItemStack item, Press press) { return new Choice(item, () -> {}, press, PanelClick.Kind.STATE, null); }

        /** 只读格（标签、说明、灰掉的格）：点了只在提示栏说明 */
        public static Choice info(ItemStack item) { return new Choice(item, () -> {}, null, PanelClick.Kind.INFO, null); }

        /** 打勾格：pick 改页内暂存（或进下一层），on 为真时名字前「✔ 」、绿字、发光 */
        static Choice tick(ItemStack item, BooleanSupplier on, Runnable pick) { return new Choice(item, pick, null, PanelClick.Kind.OPTION, on); }

        static Choice editableTick(ItemStack item, BooleanSupplier on, Press press) {
            return new Choice(item, () -> {}, press, PanelClick.Kind.EDITABLE, on);
        }
    }
    public interface Press { void press(boolean right, boolean shift); }
    private final SimpleContainer inventory;
    private List<Choice> choices;
    private final Runnable back;
    private Choice confirm;
    private List<Choice> footer;
    final int rows, list;
    /** 外圈黑玻璃、内容放中间 7 × 4（{@link PanelClick#cell}） */
    private final boolean framed;
    private final boolean showPages;
    private final boolean adminPage;
    private int page;

    private LeaderChoices(int id, Inventory pi, ServerPlayer viewer, SimpleContainer inventory, List<Choice> choices, Runnable back, Choice confirm,
                          List<Choice> footer, int page, int rows, boolean showPages, boolean adminPage) {
        super(PanelClick.type(rows), id, pi, inventory, rows, viewer);
        this.inventory = inventory;
        this.choices = List.copyOf(choices);
        this.back = back;
        this.confirm = confirm;
        this.footer = List.copyOf(footer);
        this.rows = rows;
        this.framed = rows == PanelClick.ROWS;
        this.list = framed ? PanelClick.GRID : PanelClick.back(rows);
        this.showPages = showPages;
        this.adminPage = adminPage;
        this.page = Math.clamp(page, 0, pages() - 1);
        render();
    }

    public int page() { return page; }

    void refresh(List<Choice> choices) { refresh(choices, confirm, footer); }

    void refresh(List<Choice> choices, Choice confirm, List<Choice> footer) {
        this.choices = List.copyOf(choices);
        this.confirm = confirm;
        this.footer = List.copyOf(footer);
        page = Math.clamp(page, 0, pages() - 1);
    }

    /** 返回格 / 确认格（最后一行两端） */
    public int backSlot() { return PanelClick.back(rows); }

    public int confirmSlot() { return PanelClick.confirm(rows); }

    /** 本页第 i 个选项的格号（从 0 起） */
    public int slot(int i) { return framed ? PanelClick.cell(i) : i; }

    /** 这一页第 i 个底行格的格号（测试用） */
    public int footerSlot(int i) { return footerSlot(rows, hasPages(), i); }

    public static void open(ServerPlayer p, String title, List<Choice> choices, Runnable back) {
        open(p, title, choices, back, 0);
    }

    public static void open(ServerPlayer p, String title, List<Choice> choices, Runnable back, int page) {
        open(p, title, choices, back, null, page);
    }

    /** 设置 + 确认页：confirm 放在最后一行最后一格（守则 7） */
    public static void open(ServerPlayer p, String title, List<Choice> choices, Runnable back, Choice confirm, int page) {
        open(p, title, choices, back, confirm, page, PanelClick.ROWS);
    }

    public static void open(ServerPlayer p, String title, List<Choice> choices, Runnable back, Choice confirm, int page, int rows) {
        open(p, title, choices, back, confirm, List.of(), page, rows);
    }

    /** footer = 最后一行的整页操作 / 信息格（R13、R15），依次放进 {@link #FOOTER} 的格 */
    public static void open(ServerPlayer p, String title, List<Choice> choices, Runnable back, Choice confirm, List<Choice> footer, int page, int rows) {
        open(p, title, choices, back, confirm, footer, page, rows, false);
    }

    static void paged(ServerPlayer p, String title, List<Choice> choices, Runnable back, Choice confirm, List<Choice> footer, int page, int rows) {
        open(p, title, choices, back, confirm, footer, page, rows, true);
    }

    private static void open(ServerPlayer p, String title, List<Choice> choices, Runnable back, Choice confirm, List<Choice> footer, int page, int rows,
                             boolean showPages) {
        open(p, title, choices, back, confirm, footer, page, rows, showPages, false);
    }

    static void admin(ServerPlayer p, String title, List<Choice> choices, Runnable back, Choice confirm,
                      List<Choice> footer, int page, boolean paging) {
        open(p, title, choices, back, confirm, footer, page, PanelClick.ROWS, paging, true);
    }

    private static void open(ServerPlayer p, String title, List<Choice> choices, Runnable back, Choice confirm, List<Choice> footer, int page, int rows,
                             boolean showPages, boolean adminPage) {
        PanelMenu.show(p, Component.literal(title),
                (id, pi) -> new LeaderChoices(id, pi, p, new SimpleContainer(rows * 9), choices, back, confirm, footer, page, rows, showPages, adminPage));
    }

    /** 最后一行放底行格的次序（离返回格的距离）：先两头（第 2、3、7、8 格），6 行要翻页时让开中间三格（翻页与页码） */
    static final int[] FOOTER = {1, 2, 6, 7, 3, 5, 4};

    /** rows 行箱子第 i 个底行格的格号；放不下为 −1 */
    public static int footerSlot(int rows, boolean paging, int i) {
        int base = PanelClick.back(rows), n = 0;
        for (int off : FOOTER) {
            int s = base + off;
            if (paging && off >= 3 && off <= 5) continue;
            if (n++ == i) return s;
        }
        return -1;
    }

    /** 多选子属性页的确认格「确定（返回）」（生物轨道炮物种 / 效果） */
    static Choice ok(Runnable store) {
        return new Choice(StrikePanel.cell(Items.EMERALD, PanelFlow.SUB_OK, ChatFormatting.GREEN).intro("还没应用").left("记下勾选的，回到上一级").build(), store, null, PanelClick.Kind.ACTION, null);
    }

    /**
     * 单选页（作者 11-08 晚）：没有确认格，选项自己记下并换页（回设置页或进下一步）；返回 = back。adaptive = 按内容定行数；否则 6 行
     */
    static void single(ServerPlayer p, String title, List<Choice> choices, Runnable back, boolean adaptive) {
        open(p, title, choices, back, null, List.of(), 0, adaptive ? PanelClick.rowsFor(choices.size()) : PanelClick.ROWS);
    }

    @Override protected boolean armyBound() { return !adminPage; }

    @Override protected boolean opOnly(int slot, PanelClick.Click click) { return adminPage && slot != backSlot(); }

    @Override protected String refusal(int slot, PanelClick.Click click) {
        Choice choice = choiceAt(slot);
        if (choice == null || choice.problem() == null) return null;
        String reason = choice.problem().get();
        return reason == null ? null : StrikePanel.unavailable(reason);
    }

    @Override protected PanelClick.Kind kindAt(int slot) {
        if (slot == backSlot()) return PanelClick.Kind.ENTRY;
        Choice choice = choiceAt(slot);
        if (choice != null) return slot == confirmSlot() ? PanelClick.Kind.ACTION : choice.kind();
        if (slot == backSlot() + 3 || slot == backSlot() + 5) return pages() > 1 ? PanelClick.Kind.ENTRY : null;
        return null;
    }

    @Override protected boolean onClick(int slot, PanelClick.Click c) {
        if (slot == backSlot()) back.run();
        else if (slot == confirmSlot() && confirm != null) confirm.choose().run();
        else {
            Choice choice = choiceAt(slot);
            if (choice == null ? turn(slot) : press(choice, c)) {
                render();
                broadcastChanges();
            }
        }
        return true;
    }

    private Choice choiceAt(int slot) {
        if (slot == confirmSlot()) return confirm;
        int at = footerIndex(slot);
        if (at >= 0) return footer.get(at);
        int i = framed ? PanelClick.index(slot) : slot, index = page * list + i;
        return i >= 0 && i < list && index < choices.size() ? choices.get(index) : null;
    }

    private boolean turn(int slot) {
        page = PanelClick.turnPage(page, pages(), slot);
        return true;
    }

    /** 点一格；false = 不用重画（只读格、或已换了界面） */
    private boolean press(Choice choice, PanelClick.Click c) {
        if (choice.kind() == PanelClick.Kind.INFO) {
            if (!choice.item().is(Items.BLACK_STAINED_GLASS_PANE)) LeaderNotify.actionBar(viewer, "只读：" + choice.item().getHoverName().getString());
            return false;
        }
        if (choice.press() != null) choice.press().press(c.right(), c.shift());
        else choice.choose().run();
        // 打勾格改的是页内暂存：还在本页就当场重画
        return viewer.containerMenu == this;
    }

    /** slot 是第几个底行格；不是为 −1 */
    private int footerIndex(int slot) {
        for (int i = 0; i < footer.size(); i++) if (footerSlot(i) == slot) return i;
        return -1;
    }

    private static ItemStack tickedCopy(Choice c) {
        ItemStack s = c.item().copy();
        if (c.ticked() != null && c.ticked().getAsBoolean()) {
            String name = s.getHoverName().getString();
            s.set(DataComponents.CUSTOM_NAME, Component.literal(name.startsWith("✔ ") ? name : "✔ " + name).withStyle(st -> st.withItalic(false).withColor(ChatFormatting.GREEN)));
            s.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
        }
        return s;
    }

    private int pages() {
        return list == 0 ? 1 : Math.max(1, (choices.size() + list - 1) / list);
    }

    private boolean hasPages() { return rows > 1 && (framed || showPages || pages() > 1); }

    private void render() {
        for (int i = 0; i < rows * 9; i++) inventory.setItem(i, StrikePanel.filler());
        for (int i = 0; i < list && page * list + i < choices.size(); i++) inventory.setItem(slot(i), tickedCopy(choices.get(page * list + i)));
        for (int i = 0; i < footer.size(); i++) {
            int s = footerSlot(i);
            if (s >= 0) inventory.setItem(s, tickedCopy(footer.get(i)));
        }
        if (hasPages()) PanelClick.renderPages(inventory, rows, page, pages());
        inventory.setItem(backSlot(), PanelClick.backCell("回到上一层").intro(confirm == null || adminPage ? null : "本页改动不记").build());
        if (confirm != null) inventory.setItem(confirmSlot(), confirm.item().copy());
    }
}
