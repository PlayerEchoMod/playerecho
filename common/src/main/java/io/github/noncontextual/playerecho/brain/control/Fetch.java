package io.github.noncontextual.playerecho.brain.control;

import io.github.noncontextual.playerecho.brain.core.AtomResult;
import io.github.noncontextual.playerecho.brain.core.Button;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentOwner;
import io.github.noncontextual.playerecho.brain.core.InvOp;
import io.github.noncontextual.playerecho.brain.core.InvTxn;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.data.HabitView;

import java.util.List;

/**
 * 取物原子（hotbar_v2 §2，作者 11-06「打开背包移东西动作暂定 1tick」）：开玩家背包 → 把背包主区那一件换到目标格（快捷栏格、副手或胸甲槽）→ 关，
 * 整套 inv.fetchTicks tick（默认 1）。唯一的开背包换物入口：技能、大脑的统一前奏（Brain 对被选中招式的 {@code Skill.moveItem}）、宿主的方块 / 挖掘工具请求都从这里建事务。
 * <ul>
 * <li>快捷栏 / 副手：界面里鼠标停在那一格按数字键 / F（原版 SWAP，button = 快捷栏格号或 40），被换下的东西回到来源格。</li>
 * <li>胸甲槽：拿起 → 点胸甲槽 → 点回来源（原版不能用数字键换进盔甲槽；换下的胸甲回来源格，胸甲槽空着时最后一下不点）。</li>
 * </ul>
 * 快捷栏目标格只问 {@link LoadoutPlan#target}。同一时刻只有一笔背包事务（InvTxnRunner 互斥：忙着别的就 PREMISE_LOST busy）。
 * 提交方每 tick 重交 {@link #intent}（同一个事务对象），结果出来后读 {@link #result()}。
 */
public final class Fetch {
    /** 原版 SWAP 的副手按钮 */
    public static final int OFFHAND = 40;
    /**
     * 胸甲槽这个目标（不是界面格号）：界面里点的是 InvOp.CHEST_SLOT（6）。改前这个常量就等于 6，和快捷栏 6 同值——取物换到快捷栏 6 一律被当成穿胸甲
     * （拿起 → 点胸甲槽 → 放回），食物 / 方块点不进胸甲槽，noEffect 6（TODO 4zal：Wraith 背包食物 / 方块从没上过快捷栏 6 的三叉戟格）
     */
    public static final int CHEST = -2;
    static final String TICKS = "inv.fetchTicks";
    /**
     * 取物没做成之后（hotbar_lru_1207 §2 #3，AI 助手定）：下一 tick 就换一格重试；连续 RETRY_FAILS 次没做成才歇 RETRY_TICKS tick。
     * 统一前奏（Brain）与技能自己的取物（BowShot）都按这一条
     */
    public static final int RETRY_TICKS = 10, RETRY_FAILS = 2;

    private final int from, to;
    private final String why;
    private final InvTxn txn;

    private Fetch(int from, int to, int ticks, String why, AtomResult.Listener listener, List<InvOp> ops) {
        this.from = from;
        this.to = to;
        this.why = why;
        this.txn = InvTxn.timed(ticks, listener, ops);
    }

    /** 每兵取物时长（tick，≥ 1）：习惯 inv.fetchTicks（defaults.json，作者暂定 1；以后真实化按档拉开）；没有习惯时 1 */
    public static int ticks(HabitView h) {
        return h == null ? 1 : (int) Math.max(1, Math.round(h.num(TICKS, 1)));
    }

    /**
     * 一笔取物：from = 来源格（PlayerScreenHandler 格号：背包主区 9–35，快捷栏 36–44，副手 45），to = 快捷栏 0–8、{@link #OFFHAND} 或 {@link #CHEST}。
     * 格号不合法抛 IllegalArgumentException
     */
    public static Fetch of(int from, int to, int ticks, String why, AtomResult.Listener listener) {
        if (from < 9 || from > InvOp.OFFHAND_SLOT) throw new IllegalArgumentException("fetch from " + from);
        if (!(to >= 0 && to < 9 || to == OFFHAND || to == CHEST)) throw new IllegalArgumentException("fetch to " + to);
        return new Fetch(from, to, ticks, why, listener, ops(from, to));
    }

    /**
     * 穿脱胸甲槽（下高处穿鞘翅 / 换回胸甲）：from 拿起 → 点胸甲槽 → 换下来的那件放到 back（通常 = from；锤视图把胸甲先放进快捷栏空格时是 36–44）。
     * 胸甲槽原来空着时最后一下光标空、格也空，执行器不点
     */
    public static Fetch toChest(int from, int back, int ticks, String why, AtomResult.Listener listener) {
        if (from < 9 || from > 44) throw new IllegalArgumentException("fetch from " + from);
        if (back < 9 || back > 44) throw new IllegalArgumentException("fetch back " + back);
        return new Fetch(from, CHEST, ticks, why, listener, List.of(InvOp.pickup(from), InvOp.pickup(InvOp.CHEST_SLOT), InvOp.pickup(back)));
    }

    /** 背包里两格互换（拿起 a → 点 b → 放回 a）：a、b = 界面格号 9–44，两格的东西不能叠在一起 */
    public static Fetch swap(int a, int b, int ticks, String why, AtomResult.Listener listener) {
        if (a < 9 || a > 44 || b < 9 || b > 44 || a == b) throw new IllegalArgumentException("swap " + a + " " + b);
        return new Fetch(a, b, ticks, why, listener, List.of(InvOp.pickup(a), InvOp.pickup(b), InvOp.pickup(a)));
    }

    /**
     * 把选择器 selector 的那件从背包主区取上快捷栏：目标格 = LoadoutPlan.target（本 tick 在用的 = 选中格）。不在背包主区（已在手边或没有）、
     * 或没有能放的格为 null
     */
    public static Fetch toHotbar(Snapshot s, String selector, HabitView h, AtomResult.Listener listener) {
        return toHotbar(s, selector, h, listener, -1);
    }

    /**
     * 同上，avoid = 上一笔没做成时换到的快捷栏格（统一前奏的重试）：先按它在用（不挤）算目标格，别的格都不能放时才还用它；−1 = 不避
     */
    public static Fetch toHotbar(Snapshot s, String selector, HabitView h, AtomResult.Listener listener, int avoid) {
        Snapshot.Where w = s.inv.where(selector);
        if (!w.pack()) return null;
        if (avoid >= 0 && avoid < 9) {
            LoadoutPlan.Inv inv = LoadoutPlan.Inv.of(s);
            inv.hold(avoid);
            int to = LoadoutPlan.target(inv, inv.kinds[w.slot()], s.inv.selected);
            if (to >= 0) {
                Fetch f = of(w.slot(), to, ticks(h), selector, listener);
                if (w.slot() <= 35 && s.inv.mainKinds[w.slot()] != null) f.txn.expect(w.slot(), s.inv.mainKinds[w.slot()]);
                return f.borrow();
            }
        }
        return toHotbar(s, w.slot(), selector, h, listener);
    }

    /**
     * 把已知的背包主区格（9–35）或副手（40）取进快捷栏。
     */
    public static Fetch toHotbar(Snapshot s, int from, String why, HabitView h, AtomResult.Listener listener) {
        if ((from < 9 || from > 35) && from != OFFHAND) return null;
        LoadoutPlan.Inv inv = LoadoutPlan.Inv.of(s);
        String kind = from == OFFHAND ? inv.offhand : inv.kinds[from];
        int to = LoadoutPlan.target(inv, kind, s.inv.selected);
        if (to < 0) return null;
        Fetch f = of(from == OFFHAND ? InvOp.OFFHAND_SLOT : from, to, ticks(h), why, listener);
        // SUITE1207 回归修复 L1（同 Loadout R6-9）
        if (from != OFFHAND && s.inv.mainKinds[from] != null) f.txn.expect(from, s.inv.mainKinds[from]);
        return f.borrow();
    }

    /** 成套取物只开一次背包，保留已经就位的格子。缺件或放不下时不交半笔。 */
    public static InvTxn bundle(Snapshot s, String... selectors) {
        LoadoutPlan.Inv inv = LoadoutPlan.Inv.of(s);
        for (String sel : selectors) inv.hold(s.inv.slotOf(sel));
        var ops = new java.util.ArrayList<InvOp>();
        for (String sel : selectors) {
            if (s.inv.slotOf(sel) >= 0) continue;
            int from = s.inv.packSlots.getOrDefault(sel, -1);
            if (from < 9 || from > 35) return null;
            int to = LoadoutPlan.target(inv, inv.kinds[from], s.inv.selected);
            if (to < 0) return null;
            inv.hold(to);
            ops.add(InvOp.swapPlayer(from, to));
        }
        return ops.isEmpty() ? null : InvTxn.player(null, ops).work(InvTxn.Work.BORROW);
    }

    /** 把选择器 selector 的那件从背包主区直接换进副手（图腾，hotbar_v2 §2）；不在背包主区为 null */
    public static Fetch toOffhand(Snapshot s, String selector, HabitView h, AtomResult.Listener listener) {
        Snapshot.Where w = s.inv.where(selector);
        return w.pack() ? of(w.slot(), OFFHAND, ticks(h), selector, listener) : null;
    }

    /**
     * 招式要的物品里该取哪一件（统一前奏用）：selectors 按先后，任一件已在快捷栏 / 副手 → null（不用取）；否则第一件在背包主区的；都没有 null
     */
    public static String need(Snapshot s, String... selectors) {
        String pack = null;
        for (String sel : selectors) {
            if (sel == null) continue;
            Snapshot.Where w = s.inv.where(sel);
            if (w.ready()) return null;
            if (pack == null && w.pack()) pack = sel;
        }
        return pack;
    }

    /**
     * 取物的代价（hotbar_lru_1207 §3 c，AI 助手定）：开背包那 1 tick 站住、不出手，按威胁折算。6 格内有看得见的敌人 0.3，16 格内 0.1，否则 0。
     * 和招式权重（偏好 × 档）比：权重大于它才为这个招式开背包（统一前奏在逃命中、预取、背包弓近身都问这里）
     */
    /** 排法里空着的格填上计划那一件的值（预取，hotbar_lru_1207 §3 c，AI 助手定）：低于 6 格内的站住代价，16 格外与 6–16 格都取 */
    public static final double PLAN_FILL = 0.2;

    public static double standCost(Snapshot s) {
        double near = Double.POSITIVE_INFINITY;
        for (Snapshot.EnemyView e : s.targets) if (e.visible) near = Math.min(near, e.dist);
        return near <= 6 ? 0.3 : near <= 16 ? 0.1 : 0;
    }

    static List<InvOp> ops(int from, int to) {
        if (to == CHEST) return List.of(InvOp.pickup(from), InvOp.pickup(InvOp.CHEST_SLOT), InvOp.pickup(from));
        return List.of(InvOp.swapPlayer(from, to));
    }

    public Fetch borrow() {
        if (from >= 9 && from < 36 && to >= 0 && to < 9) txn.work(InvTxn.Work.BORROW);
        return this;
    }

    public InvTxn txn() {
        return txn;
    }

    public int from() {
        return from;
    }

    public int to() {
        return to;
    }

    public String why() {
        return why;
    }

    /** null = 还没结束 */
    public AtomResult result() {
        return txn.result();
    }

    public boolean finished() {
        return txn.finished();
    }

    public boolean done() {
        return txn.finished() && txn.result().done();
    }

    /** 本 tick 的申请：HOTBAR = 这笔事务，松左右键（开着背包按不了） */
    public Intent intent(IntentOwner owner) {
        return Intent.of(owner).put(Channel.HOTBAR, txn).put(Channel.MOUSE_L, Button.RELEASE).put(Channel.MOUSE_R, Button.RELEASE);
    }

    @Override
    public String toString() {
        return "Fetch[" + why + " " + from + "->" + to + " " + txn + "]";
    }
}
