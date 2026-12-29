package io.github.noncontextual.playerecho.brain.core;

import java.util.ArrayList;
import java.util.List;

/**
 * 原子 invTxn（first_principles_1104 S2-6，atoms_framework §2 / §3）：一次背包 / 容器事务 = 开 → 有序点击 → 关，走 HOTBAR 通道（一个值）。
 * 开头的 OPEN、结尾的 CLOSE 可省略，由事务补全；输入层（brain/control/InvTxnRunner）按每兵 inv.stepGap 在同一 tick 或逐 tick 执行。
 * PLAYER = 按 E 开玩家背包；CONTAINER = 本 tick 方块右键刚同步打开、属于提交方的容器菜单（按 syncId 校验）。
 * 提交方每个决策 tick 重交同一个对象（按对象身份认）表示仍占着通道；结果出来后读 {@link #result()}，或收 Listener 回调。
 */
public final class InvTxn {
    public enum Menu { PLAYER, CONTAINER }

    private final Menu menu;
    private final List<InvOp> clicks;
    private final AtomResult.Listener listener;
    /** 整笔事务（开 → 点击 → 关）占几 tick（≥ 1，各步均摊）；0 = 按执行器的每兵 inv.stepGap 节奏 */
    private final int ticks;
    private AtomResult result;
    /** 执行时复核的来源格（界面格号，−1 = 不复核）与那一格提交时的种类（{@link #expect}） */
    private int expectSlot = -1;
    private String expectKind;

    private InvTxn(Menu menu, List<InvOp> ops, AtomResult.Listener listener) {
        this(menu, ops, listener, 0);
    }

    private InvTxn(Menu menu, List<InvOp> ops, AtomResult.Listener listener, int ticks) {
        this.ticks = Math.max(0, ticks);
        List<InvOp> c = new ArrayList<>(ops);
        if (!c.isEmpty() && c.getFirst().kind() == InvOp.Kind.OPEN) c.removeFirst();
        if (!c.isEmpty() && c.getLast().kind() == InvOp.Kind.CLOSE) c.removeLast();
        for (InvOp op : c)
            if (op.kind() == InvOp.Kind.OPEN || op.kind() == InvOp.Kind.CLOSE) throw new IllegalArgumentException("OPEN / CLOSE only at the ends: " + ops);
        this.menu = menu;
        this.clicks = List.copyOf(c);
        this.listener = listener == null ? AtomResult.Listener.NONE : listener;
    }

    public static InvTxn player(AtomResult.Listener listener, List<InvOp> ops) {
        return new InvTxn(Menu.PLAYER, ops, listener);
    }

    public static InvTxn player(InvOp... ops) {
        return player(null, List.of(ops));
    }

    /** 定长的玩家背包事务：开、各点击、关在 ticks tick 内做完（取物原子 Fetch 用，hotbar_v2 §2 inv.fetchTicks） */
    public static InvTxn timed(int ticks, AtomResult.Listener listener, List<InvOp> ops) {
        return new InvTxn(Menu.PLAYER, ops, listener, Math.max(1, ticks));
    }

    public static InvTxn container(AtomResult.Listener listener, List<InvOp> ops) {
        return new InvTxn(Menu.CONTAINER, ops, listener);
    }

    public static InvTxn container(InvOp... ops) {
        return container(null, List.of(ops));
    }

    public Menu menu() {
        return menu;
    }

    /** 定长事务以开窗为第 0 步，关窗为 clicks + 1 步。 */
    public static int offset(int ticks, int clicks, int step) {
        return (int) ((long) step * (ticks - 1) / (clicks + 1));
    }

    /** 整笔占几 tick；0 = 按每兵 inv.stepGap */
    public int ticks() {
        return ticks;
    }

    // EFFECT1227
    public int duration(HabitNumbers h) {
        if (ticks > 0) return ticks;
        if (menu == Menu.PLAYER) return 1 + (clicks.size() + 1) * gap(h, "inv.stepGap", 0);
        return 1 + gap(h, "inv.container.look", 1) + Math.max(0, clicks.size() - 1) * gap(h, "inv.container.click", 1)
                + gap(h, "inv.container.leave", 1);
    }

    private static int gap(HabitNumbers h, String key, int min) {
        return h == null ? min : Math.max(min, (int) Math.round(h.required(key)));
    }

    /**
     * 执行时复核来源格（R6-9）：第一下点击之前界面格 slot 里还得是 kind 这种东西（mainKinds 口径，ItemFacts.kind），不是就关、PREMISE_LOST("source …")。
     * 计划按某一 tick 的快照算、执行在之后，中间背包被换了（夹具换 kit、捡到东西）时不按旧计划挪新东西。第一次交出去之前设
     */
    public InvTxn expect(int slot, String kind) {
        expectSlot = slot;
        expectKind = kind;
        return this;
    }

    /** 复核的来源格（界面格号）；−1 = 不复核 */
    public int expectSlot() {
        return expectSlot;
    }

    public String expectKind() {
        return expectKind;
    }

    /** 开与关之间的点击（不含 OPEN / CLOSE） */
    public List<InvOp> clicks() {
        return clicks;
    }

    /** null = 还没结束 */
    public AtomResult result() {
        return result;
    }

    public boolean finished() {
        return result != null;
    }

    /** 由执行器（或测试）给出结果；只生效一次 */
    public void finish(AtomResult r) {
        if (result != null) return;
        result = r;
        listener.finished(r);
    }

    @Override
    public String toString() {
        return "InvTxn[" + menu + " " + clicks + (result == null ? "" : " -> " + result) + "]";
    }
}
