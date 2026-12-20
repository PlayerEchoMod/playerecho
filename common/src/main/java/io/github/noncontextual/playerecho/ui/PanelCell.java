package io.github.noncontextual.playerecho.ui;

import io.github.noncontextual.playerecho.kits.KitIcons;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemLore;

/**
 * 面板格（AG1128 R7 第 1 项，U-G1）：名字、悬停说明、光效、数量只在这里写进物品——全模组唯一 new ItemLore 的地方（守卫 U.lore）。
 * 说明按守则 16 四段分段放：（kit 时期行，faction_kits §6.1）→ 守则 15「不可用：」行（灰标签 + 黄原因）→ 简介 → 空行 → 键值 → （附加段）→ 空行 → ▶ 操作；
 * 颜色只从 {@link Tone} 取（守则 10）。每段由调用方显式写（R7b 起没有按字符串猜段的入口，守卫 ArchitectureGuardTest.loreIsWrittenBySectionsOnly）。
 */
public final class PanelCell {
    /** 守则 10 的值颜色：VALUE 普通值浅蓝；ON / OFF 开关的开（白）/ 关（金）；WARN 黄（不可用原因、当前状态）；MUTED 灰（批量编辑的「保持」）；PLAIN 白 */
    public enum Tone {
        VALUE(ChatFormatting.AQUA), ON(ChatFormatting.WHITE), OFF(ChatFormatting.GOLD), WARN(ChatFormatting.YELLOW), MUTED(ChatFormatting.GRAY), PLAIN(ChatFormatting.WHITE);

        final ChatFormatting color;

        Tone(ChatFormatting color) {
            this.color = color;
        }

        public static Tone of(boolean on) {
            return on ? ON : OFF;
        }

        /** 守则 10 现状：数是 0 时白（弱值），否则浅蓝 */
        static Tone count(long n) {
            return n == 0 ? PLAIN : VALUE;
        }

        /** 守则 10 现状：没设 / 空（「无」「空」「未编队」…）白，否则浅蓝 */
        static Tone unset(boolean unset) {
            return unset ? PLAIN : VALUE;
        }

        /**
         * 只给值由别处算成字符串、格不知道值的种类时用（PanelSpec 的「原值 → 新值」「默认值为」）：开关值白 / 金（守则 10），
         * 弱值（空、无、0…）白，其余浅蓝
         */
        static Tone ofValue(String v) {
            String t = v == null ? "" : v.trim();
            if ("开".equals(t)) return ON;
            if ("关".equals(t) || "关闭".equals(t)) return OFF;
            boolean weak = t.isEmpty() || "空".equals(t) || "无".equals(t) || "未编队".equals(t) || "未在场".equals(t) || "0".equals(t)
                    || t.startsWith("0 ") || t.startsWith("0名") || t.startsWith("0只") || t.startsWith("0座");
            return weak ? PLAIN : VALUE;
        }
    }

    /**
     * 别处算好、交给格的一行说明（R7c）：label 为 null 是简介，否则是键值「label：value」。上游交这个，不交拼好的「标签：值」串（守卫
     * ArchitectureGuardTest.loreIsWrittenBySectionsOnly）；聊天 / 日志要整句时用 {@link #text()}
     */
    public record Line(String label, String value, Tone tone) {
        public static Line kv(String label, String value, Tone tone) {
            return new Line(label, value, tone);
        }

        /** 值是别处算好的字符串、不知道种类时（同 {@link Tone#ofValue}） */
        public static Line kv(String label, String value) {
            return new Line(label, value, Tone.ofValue(value));
        }

        public static Line intro(String text) {
            return new Line(null, text, null);
        }

    }

    private final ItemStack stack;
    private Component name;
    private ChatFormatting nameColor = ChatFormatting.WHITE;
    private int count = 1;
    private boolean glint, display, hideTooltipParts;
    private Boolean glintForced;
    private final List<Component> marks = new ArrayList<>(), period = new ArrayList<>(), unavail = new ArrayList<>(), intro = new ArrayList<>(), stats = new ArrayList<>(),
            block = new ArrayList<>(), actions = new ArrayList<>();

    private PanelCell(ItemStack stack) {
        this.stack = stack;
    }

    public static PanelCell of(Item item) {
        return new PanelCell(new ItemStack(item));
    }

    public static PanelCell of(ItemStack stack) {
        return new PanelCell(stack);
    }

    /** 只要说明行、不落到物品上（单元测试按段核对） */
    public static PanelCell text() {
        return new PanelCell(null);
    }

    public PanelCell name(String name, ChatFormatting color) {
        return name(name == null ? null : Component.literal(name), color);
    }

    public PanelCell name(Component name, ChatFormatting color) {
        this.name = name;
        this.nameColor = color;
        return this;
    }

    /** §1 状态标记（edit.selected / changed / inherit…）：金色、排第一行，选中再加光效；不只靠颜色 */
    public PanelCell mark(Component mark) {
        marks.add(PanelLore.desc(mark, ChatFormatting.GOLD));
        return this;
    }

    PanelCell count(int n) {
        this.count = n;
        return this;
    }

    public PanelCell glint(boolean on) {
        this.glint = on;
        return this;
    }

    /** 光效只表示开着：自带光效的图标（成书）关着时也压掉（panel_tidy_1115 第 1 条） */
    PanelCell glintForced(boolean on) {
        this.glintForced = on;
        return this;
    }

    /** 图标是真物品（kit、召唤头像、特殊物品）：不去属性、不改堆叠与数量 */
    public PanelCell display() {
        this.display = true;
        return this;
    }

    /** 头像 / 旗帜一类图标：藏掉原版的附加提示（KitIcons.panelIcon） */
    PanelCell hideTooltipParts() {
        this.hideTooltipParts = true;
        return this;
    }

    /** kit 的时期行：浅蓝、第一行（faction_kits §6.1，守则 16 的 kit 时期行条） */
    PanelCell period(String line) {
        if (line != null) period.add(PanelLore.desc(line, ChatFormatting.AQUA));
        return this;
    }

    /** 守则 15：null = 能点；否则第一行「不可用：原因」 */
    public PanelCell unavailable(String reason) {
        if (reason != null) {
            String r = reason.startsWith(StrikePanel.UNAVAILABLE) ? reason.substring(StrikePanel.UNAVAILABLE.length()) : reason;
            unavail.add(PanelLore.stat("不可用", r, Tone.WARN.color));
        }
        return this;
    }

    public PanelCell intro(String text) {
        if (text != null && !text.isEmpty()) intro.add(PanelLore.desc(text));
        return this;
    }

    public PanelCell hint(String text, Tone tone) {
        block.add(PanelLore.desc(text, tone.color));
        return this;
    }

    public PanelCell intro(Component line) {
        intro.add(line);
        return this;
    }

    /** 灰色简介行（翻译件） */
    public PanelCell about(Component text) {
        intro.add(PanelLore.desc(text, ChatFormatting.GRAY));
        return this;
    }

    public PanelCell unavailable(Component reason) {
        unavail.add(PanelLore.stat(PanelLore.tr("edit.unavailable"), reason, Tone.WARN.color));
        return this;
    }

    public PanelCell kv(Component label, Component value, Tone tone) {
        stats.add(PanelLore.stat(label, value, tone.color));
        return this;
    }

    /** 翻译的点法行（hint.left / right / shift_left / shift_right） */
    public PanelCell left(Component what) {
        actions.add(PanelLore.action("left", what));
        return this;
    }

    public PanelCell right(Component what) {
        actions.add(PanelLore.action("right", what));
        return this;
    }

    public PanelCell shiftLeft(Component what) {
        actions.add(PanelLore.action("shift_left", what));
        return this;
    }

    public PanelCell shiftRight(Component what) {
        actions.add(PanelLore.action("shift_right", what));
        return this;
    }

    public PanelCell kv(String label, String value, Tone tone) {
        stats.add(PanelLore.stat(label, value, tone.color));
        return this;
    }

    /** 已拼好的键值行（一行多组「｜」等） */
    public PanelCell kv(Component line) {
        stats.add(line);
        return this;
    }

    /** 上游交来的行：简介进简介段，键值进键值段（顺序照给的） */
    public PanelCell rows(List<Line> lines) {
        for (Line l : lines) {
            if (l.label() == null) intro(l.value());
            else kv(l.label(), l.value(), l.tone());
        }
        return this;
    }

    /** 键值段之后、操作段之前另起一段（kit 的装备提示） */
    PanelCell block(List<Component> lines) {
        block.addAll(lines);
        return this;
    }

    public PanelCell left(String what) {
        if (what != null) actions.add(PanelLore.left(what));
        return this;
    }

    public PanelCell right(String what) {
        actions.add(PanelLore.right(what));
        return this;
    }

    PanelCell action(Component line) {
        actions.add(line);
        return this;
    }

    PanelCell shiftRight(String what) {
        actions.add(PanelLore.shiftRight(what));
        return this;
    }

    PanelCell leftOrRight(String what) {
        return action(PanelLore.action(ChatFormatting.YELLOW, "左/右键", what));
    }

    PanelCell shiftLeft(String what) {
        return action(PanelLore.action(ChatFormatting.LIGHT_PURPLE, "Shift+左键", what));
    }

    PanelCell shift(String what) {
        return action(PanelLore.action(ChatFormatting.LIGHT_PURPLE, "Shift", what));
    }

    PanelCell shiftClick(String what) {
        return action(PanelLore.action(ChatFormatting.LIGHT_PURPLE, "Shift 点击", what));
    }

    /** 「数字键 1–7」一类：键名浅蓝箭头 */
    PanelCell digit(String keys, String what) {
        return action(PanelLore.action(ChatFormatting.AQUA, keys, what));
    }

    /** 把 head 的各段排在本格各段之前（首领面板的后处理：PanelSpec 的当前值与点法在格自己的说明前面） */
    PanelCell prepend(PanelCell head) {
        marks.addAll(0, head.marks);
        period.addAll(0, head.period);
        unavail.addAll(0, head.unavail);
        intro.addAll(0, head.intro);
        stats.addAll(0, head.stats);
        block.addAll(0, head.block);
        actions.addAll(0, head.actions);
        return this;
    }

    /** 分好段的说明行（同一句只出现一次；段间一个空行） */
    public List<Component> lines() {
        List<Component> out = new ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (Component t : marks) if (seen.add(t.getString())) out.add(t);
        for (Component t : period) if (seen.add(t.getString())) out.add(t);
        for (Component t : unavail) if (seen.add(t.getString())) out.add(t);
        for (Component t : intro) if (seen.add(t.getString())) out.add(t);
        List<Component> uniqStats = new ArrayList<>();
        for (Component t : stats) if (seen.add(t.getString())) uniqStats.add(t);
        if (!uniqStats.isEmpty()) {
            if (!out.isEmpty() && !intro.isEmpty()) out.add(PanelLore.blank());
            out.addAll(uniqStats);
        }
        if (!block.isEmpty()) {
            if (!out.isEmpty()) out.add(PanelLore.blank());
            out.addAll(block);
        }
        List<Component> uniqAct = new ArrayList<>();
        for (Component t : actions) if (seen.add(t.getString())) uniqAct.add(t);
        if (!uniqAct.isEmpty()) {
            if (!out.isEmpty()) out.add(PanelLore.blank());
            out.addAll(uniqAct);
        }
        return out;
    }

    public ItemStack build() {
        if (!display) {
            stack.remove(DataComponents.ATTRIBUTE_MODIFIERS);
            stack.set(DataComponents.MAX_STACK_SIZE, 99);
            stack.setCount(Math.clamp(count, 1, 99));
        } else if (count > 1) {
            stack.remove(DataComponents.MAX_DAMAGE);
            stack.remove(DataComponents.DAMAGE);
            stack.set(DataComponents.MAX_STACK_SIZE, 99);
            stack.setCount(Math.clamp(count, 1, 99));
        }
        if (name != null) {
            ChatFormatting c = nameColor;
            stack.set(DataComponents.CUSTOM_NAME, name.copy().withStyle(st -> st.withItalic(false).withBold(true).withColor(c)));
        }
        stack.set(DataComponents.LORE, lore());
        if (glintForced != null) stack.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, glintForced);
        else if (!display) stack.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, glint);
        else if (glint) stack.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
        if (hideTooltipParts) KitIcons.panelIcon(stack);
        return stack;
    }

    private ItemLore lore() {
        return new ItemLore(lines().stream().flatMap(l -> PanelLore.wrap(l).stream()).toList());
    }

    /** 格的物品（build / relore 之后放进箱子的就是它） */
    ItemStack stack() {
        return stack;
    }

    ItemStack relore() {
        stack.set(DataComponents.LORE, lore());
        return stack;
    }
}
