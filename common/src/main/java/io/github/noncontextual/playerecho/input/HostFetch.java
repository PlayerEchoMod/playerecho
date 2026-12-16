package io.github.noncontextual.playerecho.input;

import io.github.noncontextual.playerecho.brain.core.ModLog;

import io.github.noncontextual.playerecho.brain.control.Fetch;
import io.github.noncontextual.playerecho.brain.control.WorkSlots;
import io.github.noncontextual.playerecho.brain.core.InvTxn;
import io.github.noncontextual.playerecho.brain.core.Snapshot.Outcome;
import io.github.noncontextual.playerecho.brain.core.Snapshot.InventoryView;
import io.github.noncontextual.playerecho.brain.control.LoadoutPlan;
import io.github.noncontextual.playerecho.brain.perception.SnapshotBuilder;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import io.github.noncontextual.playerecho.brain.mech.ItemCaps;

/** design/hotbar_v2.md §2、design/item_categories.md §9a.3 */
public final class HostFetch {
    private static final Map<UUID, HostFetch> ALL = new ConcurrentHashMap<>();
    private ServerPlayer p;
    private Fetch fetch;
    private final WorkSlots work = new WorkSlots();

    private ItemStack stack(int slot) {
        ItemStack s = p.getInventory().getItem(slot);
        return s.isEmpty() ? null : s;
    }

    void swapped(InvTxn.Work action, int source, int hot) {
        boolean borrow = action == InvTxn.Work.BORROW || action == InvTxn.Work.PREFETCH;
        ItemStack fetched = borrow ? stack(hot) : null;
        work.swapped(action, source, hot, borrow ? stack(source) : null, fetched,
                hot == flexSlot && fetched != null && ItemCaps.block(fetched), p.tickCount);
    }

    /** design/item_categories.md §9d.2 */
    void observeTransaction(Runnable click) {
        int mask = work.mask();
        if (mask == 0) {
            click.run();
            return;
        }
        var inv = p.getInventory();
        ItemStack[] before = new ItemStack[9];
        for (int h = 0; h < 9; h++) if ((mask & (1 << h)) != 0) before[h] = inv.getItem(h).copy();
        click.run();
        for (int h = 0; h < 9; h++)
            if (before[h] != null && !ItemStack.matches(before[h], inv.getItem(h))) work.returned(h);
    }

    public void snapshot(InventoryView inv) {
        work.release(p.tickCount, false);
        var move = work.next(this::stack);
        inv.returnFrom = move == null ? -1 : move.from();
        inv.returnTo = move == null ? -1 : move.to();
        inv.borrowed = work.mask();
        inv.forgetLoan = -1;
        inv.releasePrefetch = false;
    }

    public void settle(InventoryView inv) {
        if (inv.forgetLoan >= 0) work.returned(inv.forgetLoan);
        if (inv.releasePrefetch) work.release(p.tickCount, true);
    }

    boolean canReturn(int source, int hot) {
        return work.source(hot, this::stack) == source;
    }

    private int flexSlot = -1;
    /** 上一笔没做成时换到的快捷栏格：下一笔先避开它（同 Brain 统一前奏的重试，TODO 4zal）；−1 = 没有 */
    private int failedTo = -1;
    /** 最近一次交取物的 tick 与做完的 tick（GameTest 读：开 + 换的总时长） */
    public long openedAt = -1, swappedAt = -1;

    public static HostFetch of(ServerPlayer p) {
        HostFetch b = ALL.get(p.getUUID());
        // 同名重生（新的实体对象）从头来：上一个身体的 flex 格、取物进度不带过来
        if (b == null || b.p != null && b.p != p) ALL.put(p.getUUID(), b = new HostFetch());
        b.p = p;
        return b;
    }

    public static void forget(UUID id) {
        ALL.remove(id);
    }

    /** 每兵取物时长（Fetch.ticks 读 inv.fetchTicks；不是本 mod 的兵为 1）：取物开销（MiningChoice）也读它，不再写死 */
    public static int fetchTicks(ServerPlayer p) {
        var unit = BotInput.host.unit(p);
        return Fetch.ticks(unit == null ? null : unit.inputHabits());
    }

    /** 宿主每 tick：认 flex 格（开局一次） */
    public void observe(ServerPlayer p) {
        this.p = p;
        if (flexSlot < 0) flexSlot = detectFlex(p);
        var report = BotInput.report(p);
        if (report.attack == Outcome.EXECUTED || report.use == Outcome.EXECUTED)
            work.used(p.getInventory().getSelectedSlot());
    }

    /** 每 tick：在做的取物重交 */
    public void tick(long now) {
        if (p == null) return;
        if (fetch != null) {
            if (!fetch.finished()) {
                InventoryInput.submitTxn(p, fetch.txn());
                return;
            }
            // 11-07 实机 TODO 4zal：Wraith 背包里的方块 / 食物一个小时没取上来过，没做成的原因只在这里看得到
            if (InputSession.debug)
                ModLog.LOG.info("[fetch] {} host {} {}->{} {}", p.getName().getString(), fetch.why(), fetch.from(), fetch.to(), fetch.result());
            failedTo = fetch.done() ? -1 : fetch.to();
            if (fetch.done()) swappedAt = now;
            fetch = null;
        }
    }

    /** 等取挖掘工具起的 tick（E1，MiningInput.selectTool）；没在等为 Integer.MIN_VALUE */
    private int toolWaitFrom = Integer.MIN_VALUE, toolWaitLast = Integer.MIN_VALUE;

    /** now = Integer.MIN_VALUE 清掉；否则返回已经等了几 tick（隔了一 tick 以上没在等的算新的一次） */
    public int toolWait(int now) {
        if (now == Integer.MIN_VALUE) {
            toolWaitFrom = toolWaitLast = Integer.MIN_VALUE;
            return 0;
        }
        if (toolWaitFrom == Integer.MIN_VALUE || now - toolWaitLast > 1) toolWaitFrom = now;
        toolWaitLast = now;
        return now - toolWaitFrom;
    }

    public boolean busy() {
        return fetch != null && !fetch.finished();
    }

    public int flexSlot() {
        return flexSlot;
    }

    /**
     * 要一件 match 的东西：快捷栏有就返回那一格（不开背包）；只在背包主区就交一笔取物（返回 −1，下一 tick 起就在快捷栏）；都没有、或正取着别的返回 −1。
     */
    public int want(Predicate<ItemStack> match, String why, long now) {
        if (p == null) return -1;
        var inv = p.getInventory();
        int hot = BotInput.hotbar(p, match);
        if (hot >= 0) return hot;
        if (busy() || p.containerMenu != p.inventoryMenu) return -1;
        int src = -1;
        for (int i = 9; i < 36 && src < 0; i++) if (match.test(inv.getItem(i))) src = i;
        if (src < 0) return -1;
        LoadoutPlan.Inv kinds = new LoadoutPlan.Inv();
        var unit = BotInput.host.unit(p);
        if (unit != null) kinds.hold(unit.heldSlot());
        for (int i = 0; i < 36; i++) kinds.kinds[i] = SnapshotBuilder.kind(inv.getItem(i));
        // 穿着鞘翅时快捷栏里的胸甲是落地换回用的，取物不挤（R7-1，同 Inv.of 的锤视图 chestHotbar）
        if (ItemCaps.glider(p.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.CHEST)))
            for (int h = 0; h < 9; h++)
                if (io.github.noncontextual.playerecho.brain.mech.MaceProbe.chestplate(inv.getItem(h))) {
                    kinds.hold(h);
                    break;
                }
        int dst = -1;
        if (failedTo >= 0 && failedTo < 9) {
            boolean was = kinds.held[failedTo];
            kinds.hold(failedTo);
            dst = LoadoutPlan.target(kinds, kinds.kinds[src], inv.getSelectedSlot());
            kinds.held[failedTo] = was;
        }
        if (dst < 0) dst = LoadoutPlan.target(kinds, kinds.kinds[src], inv.getSelectedSlot());
        if (dst < 0) return -1;
        start(Fetch.of(src, dst, fetchTicks(p), why, null).borrow(), now);
        return -1;
    }

    /** 开背包把第 a、b 格（PlayerInventory 下标 0–35）互换；在取别的或开着别的界面时不交，返回 false */
    public boolean swap(int a, int b, String why, long now) {
        if (p == null || busy() || p.containerMenu != p.inventoryMenu) return false;
        start(Fetch.swap(a < 9 ? 36 + a : a, b < 9 ? 36 + b : b, fetchTicks(p), why, null), now);
        return true;
    }

    /** design/item_categories.md §9a.3 */
    public void mined(int slot, long now) {}

    private void start(Fetch f, long now) {
        fetch = f;
        openedAt = now;
        if (InputSession.debug)
            ModLog.LOG.info("[fetch] {} host {} {}->{} issued selected={} avoid={}", p.getName().getString(), f.why(), f.from(), f.to(), p.getInventory().getSelectedSlot(), failedTo);
        InventoryInput.submitTxn(p, f.txn());
    }

    /** 诊断（GameTest）：flex 格、是否在取、取来的工具的换回记录 */
    public String debug() {
        return "flex " + flexSlot + " busy " + busy() + " fetch " + fetch;
    }

    /** 开局 kit 里放方块的那一格就是 flex 格；kit 快捷栏没方块就用默认格 */
    private static int detectFlex(ServerPlayer p) {
        int b = BotInput.hotbar(p, ItemCaps::block);
        return b >= 0 ? b : io.github.noncontextual.playerecho.brain.control.HotbarLayout.DEFAULT_BLOCK_SLOT;
    }

    /** 停服清（RuntimeState，AG1128 R6 S-T1） */
    public static void clear() {
        ALL.clear();
    }
}
