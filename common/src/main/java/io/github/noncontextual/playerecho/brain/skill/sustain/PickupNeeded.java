package io.github.noncontextual.playerecho.brain.skill.sustain;

import io.github.noncontextual.playerecho.brain.control.DropAtom;
import io.github.noncontextual.playerecho.brain.control.PickupAtom;
import io.github.noncontextual.playerecho.brain.core.Aim;
import io.github.noncontextual.playerecho.brain.core.AtomResult;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Move;
import io.github.noncontextual.playerecho.brain.core.Need;
import io.github.noncontextual.playerecho.brain.core.Range;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.AtomFailMemory;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.data.PickupRequests.Params;
import io.github.noncontextual.playerecho.brain.skill.Interruptibility;
import io.github.noncontextual.playerecho.brain.core.Purpose;
import io.github.noncontextual.playerecho.brain.skill.Skill;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;

import java.util.Set;
import java.util.function.BooleanSupplier;

/**
 * 捡需要的东西（first_principles_1104 S3-2 D6，服务 SUPPLY）：看得见的掉落物是自己缺的资源（skills/pickupNeeded.json want：
 * 烟花 / 珍珠 / 食物 / 方块）就走过去捡（pickup 原子）；背包装不下先丢价值最低、且比要捡的东西便宜的一组（drop 原子，价值表同一份 JSON）。
 * 原子失败（丢不出去 / 走不到）记进兵的失败记忆：同一个物品在同一格按 retryAfter 半衰期再试，挪了格立刻可试（backoff_audit_1207 §6.9 a29）。远处交给宿主寻路（{@link #walking()}），近处直接按 W 走过去。
 * M5-S：挂补给需要（改前姿态，随时并行）。「地上有缺的东西」是情境 wantedItemNearby（作者裁定①：道具作想要的东西可以是情境），要不要去捡归需要层；
 * 这里只看手段（{@link #feasible}：安全、有挑得出的、塞得下或有能丢的），新的一件只在被选为主技能时开始。
 * 只剩预留空间（Snapshot.InventoryView.RESERVE）时只把能并进已有那一组的算塞得下（{@link #room}），要占新格的照背包满处理
 * （先丢一组更便宜的再捡，空格数不变），不占预留格；想捡的只有消耗品（want），没有要穿 / 换的装备，所以没有例外。原版走过去自动捡起不归这里（同真人玩家）
 */
public final class PickupNeeded implements Skill {
    private static final Range NONE = new Range(0, 0);
    /** 同 band 里压过挂在前面的命令段 / 空闲（本技能挂在最后，不改已有注册顺序） */
    static final int SUB = 1;

    private final BooleanSupplier handsFree;
    private final Params prm;
    private DropAtom drop;
    private PickupAtom pickup;
    private boolean active;
    private Vec3 walking;
    /** 远处的掉落物由技能发起寻路，单测可省略移动端口。 */
    private io.github.noncontextual.playerecho.brain.skill.command.NavPort nav;
    private long quietUntil;

    public PickupNeeded nav(io.github.noncontextual.playerecho.brain.skill.command.NavPort n) {
        nav = n;
        return this;
    }
    /**
     * 兵的统一失败记忆（backoff_audit_1207 §6.9 a29）：捡不到按掉落物 id 记 PICKUP、前提 = 它所在的格；丢不出去记 INV DROP_KEY、前提 = 要丢的那一格与物品类。
     * retryAfter 作半衰期；没有（单测）时用自带的一份
     */
    private AtomFailMemory fails = new AtomFailMemory();
    static final long DROP_KEY = AtomFailMemory.key("pickup:drop");
    private int drops, pickups;

    public PickupNeeded(BooleanSupplier handsFree, Params prm) {
        this.handsFree = handsFree == null ? () -> true : handsFree;
        this.prm = java.util.Objects.requireNonNull(prm, "params");
    }

    @Override
    public String id() {
        return "pickupNeeded";
    }

    @Override
    public Need serves() {
        return Need.SUPPLY;
    }

    @Override
    public Set<Purpose> purposes() {
        return Set.of();
    }

    @Override
    public boolean ready(SkillContext c) {
        return true;
    }

    @Override
    public double suitability(SkillContext c) {
        return 1;
    }

    @Override
    public Range effectiveRange(SkillContext c) {
        return NONE;
    }

    @Override
    public boolean countsForNear() {
        return false;
    }

    @Override
    public SkillRun start(SkillContext c) {
        throw new UnsupportedOperationException("PickupNeeded is mounted, not started");
    }

    @Override
    public Interruptibility interruptibility(SkillRun r) {
        return Interruptibility.ANY;
    }

    /** 被门控挂起：清占用与回程；丢 / 捡到一半的原子也放下（同不安全时），回来按背包与地上的实况重挑 */
    @Override
    public void suspend(SkillRun r, SkillContext c) {
        active = false;
        walking = null;
        drop = null;
        pickup = null;
    }

    /**
     * 可行性（只看手段，v3.1 §2.5）：此刻安全（同补给盒：看得见的敌人 / 当前目标在 ShulkerRestock.SAFE_RANGE 内、刚挨打后 quiet tick 内不行）、
     * 手脚空着（不滑翔、不在水里、没在读条、快捷栏没锁）；在丢 / 捡的照算可行，否则站在地上且挑得出一件（缺的、没失败过、塞得下或有能丢的）
     */
    /** SA1210 §4：存放拾取的效用权重（习惯 supply.stashWeight，每兵抽） */
    private double stashWeight = io.github.noncontextual.playerecho.brain.core.HabitNumbers.builtInDefault("supply.stashWeight");

    private void habits(SkillContext c) {
        if (c.habit != null) stashWeight = c.habit.required("supply.stashWeight");
    }

    @Override
    public boolean feasible(SkillContext c) {
        Snapshot s = c.snap;
        if (c.fails != null) fails = c.fails;
        habits(c);
        if (ShulkerRestock.threatened(s) || s.tick < quietUntil) return false;
        if (s.self.gliding || s.self.inWater || s.self.usingItem || s.inv.slotLock != 0) return false;
        if (drop != null || pickup != null) return true;
        return s.self.onGround && choose(s) != null;
    }

    /** 安静期由自己报，需要层按它重问（M1-c） */
    @Override
    public long feasibleAgainAt(SkillContext c) {
        Snapshot s = c.snap;
        return !ShulkerRestock.threatened(s) && s.tick < quietUntil ? quietUntil : -1;
    }

    /** 被挂起期间照记威胁：回到补给时安静期从最后一次威胁算起 */
    @Override
    public void skipped(SkillContext c) {
        if (ShulkerRestock.threatened(c.snap)) quietUntil = c.snap.tick + prm.quiet();
    }

    /** 推进契约判卡死：同门控挂起，清掉占用与回程 */
    @Override
    public void forceEnd(io.github.noncontextual.playerecho.brain.core.Snapshot s) {
        suspend(null, null);
    }

    private String why = "-";
    private long ticks;

    /** 诊断：tick 被调用的次数 */
    public long ticks() {
        return ticks;
    }

    /** 诊断：最近一次没动作的原因 */
    public String why() {
        return why;
    }

    /** 本 tick 在丢 / 捡（宿主的近战段、命令段不走路） */
    public boolean active() {
        return active;
    }

    /** 远处的掉落物：宿主寻路走过去的位置；null = 不用宿主走 */
    public Vec3 walking() {
        return walking;
    }

    /** 成功丢出 / 捡到的次数（GameTest） */
    public int drops() {
        return drops;
    }

    public int pickups() {
        return pickups;
    }

    /** 为这一件（物品 id）刚丢过一组：腾出来的那格给它（换一组，空格数不变）；没有为 −1 */
    private int swapFor = -1;

    /** 这一组算塞得下多少：空格多于 RESERVE、或刚为它丢过一组照 room，否则只算并进已有未满格的 stackRoom */
    int room(Snapshot s, Snapshot.ItemView v) {
        return s.inv.freeMain() > Snapshot.InventoryView.RESERVE || v.id == swapFor ? v.room : Math.min(v.room, v.stackRoom);
    }

    /** 距离折现斜率：视野内优先选单位路程边际价值最高的物品，同时不把远处唯一缺物压成负值 */
    private static final double DIST_DECAY = 0.08;

    /** 按统一边际价值效用挑净收益最高的掉落物（ItemValue.pickupGain / (1 + 0.08·d)，满格扣除腾格代价） */
    Snapshot.ItemView choose(Snapshot s) {
        Snapshot.ItemView best = null;
        double bestU = 0;
        for (Snapshot.ItemView v : s.items) {
            if (!fails.worth(AtomFailMemory.Kind.PICKUP, v.id, AtomFailMemory.cell(v.pos), (int) s.tick, AtomFailMemory.RETRY_COST)) continue;
            double d = Math.hypot(v.pos.x() - s.self.pos.x(), v.pos.z() - s.self.pos.z());
            if (d > prm.sight()) continue;
            boolean need = prm.neededItem(s, v);
            // SA1210 §4：不缺、能存进末影箱的，只在不忙（没有命令赶路、没有目标）时捡，不为它腾格
            if (!need && (s.commandMove || s.target() != null || !prm.stashable(s, v))) continue;
            // 已有同类中近战主武器时不再去捡地上的重复/下位剑斧（如持下界合金剑不捡钻石剑）
            if (("SWORD".equals(v.kind) || "AXE".equals(v.kind)) && s.inv.kindCount(v.kind) > 0) continue;
            double dropPenalty = 0;
            if (!need && room(s, v) <= 0) continue;
            if (room(s, v) <= 0) {
                int slot = prm.dropFor(s, v.kind, Math.max(1, v.count));
                if (slot < 0 || !fails.worth(AtomFailMemory.Kind.INV, DROP_KEY, dropPremise(s, slot), (int) s.tick,
                        AtomFailMemory.RETRY_COST)) continue;
                String dk = slot < s.inv.mainKinds.length ? s.inv.mainKinds[slot] : null;
                int dc = slot < s.inv.mainCounts.length ? Math.max(1, s.inv.mainCounts[slot]) : 1;
                dropPenalty = dk == null ? io.github.noncontextual.playerecho.brain.core.ItemValue.marginal("other", 0)
                        : io.github.noncontextual.playerecho.brain.core.ItemValue.dropLoss(dk, s.inv.kindCount(dk), dc, s.inv);
            }
            int have = s.inv.kindCount(v.kind);
            double gain = io.github.noncontextual.playerecho.brain.core.ItemValue.pickupGain(v.kind, have, Math.max(1, v.count), s.inv) * (need ? 1 : stashWeight);
            double u = Math.max(0, gain - dropPenalty) / (1.0 + DIST_DECAY * d);
            if (u > bestU) {
                bestU = u;
                best = v;
            }
        }
        return best;
    }

    @Override
    public Status tick(SkillRun r, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        ticks++;
        active = false;
        walking = null;
        if (c.fails != null) fails = c.fails;
        habits(c);
        // 只看手段（M5-S）：有目标去打、逃生、残血先回血都归需要层（改前 target / ESCAPE / hpLow 自判）；这里只剩安不安全、手脚空不空
        boolean threat = ShulkerRestock.threatened(s);
        if (threat) quietUntil = s.tick + prm.quiet();
        boolean calm = handsFree.getAsBoolean() && !threat && s.tick >= quietUntil
                && !s.self.gliding && !s.self.inWater && !s.self.usingItem && s.inv.slotLock == 0;
        if (!calm) {
            why = "notCalm hands=" + handsFree.getAsBoolean() + " threat=" + threat + " quiet=" + (s.tick < quietUntil)
                    + " lock=" + s.inv.slotLock + " using=" + s.self.usingItem;
            drop = null;
            pickup = null;
            return Status.RUNNING;
        }
        if (drop != null) {
            Object v = drop.tick(s);
            if (drop.result() == null) {
                active = true;
                Intent hold = Intent.of(r).subPriority(SUB).put(Channel.MOVE_PLANAR, Move.NONE).put(Channel.JUMP, false).put(Channel.SPRINT, false).put(Channel.SNEAK, false);
                if (drop.aim() != null) hold.put(Channel.LOOK, drop.aim());
                if (v != null) hold.put(Channel.HOTBAR, v);
                out.submit(hold);
                return Status.RUNNING;
            }
            if (drop.result().done()) drops++;
            else fails.record(AtomFailMemory.Kind.INV, DROP_KEY, dropPremise(s, dropSlot), (int) s.tick, prm.retryAfter());
            drop = null;
        }
        if (pickup == null) {
            if (!s.self.onGround) return Status.RUNNING;
            // 新的一件只在被选为补给的主技能时开始（M5-A，Snapshot.primary）
            if (!chosen(c)) {
                why = "notChosen primary=" + s.primary;
                return Status.RUNNING;
            }
            Snapshot.ItemView v = choose(s);
            if (v == null) {
                why = "noChoice items=" + s.items.size();
                return Status.RUNNING;
            }
            if (room(s, v) <= 0) {
                int slot = prm.dropFor(s, v.kind, Math.max(1, v.count));
                dropSlot = slot;
                swapFor = v.id;
                drop = new DropAtom(slot, s.inv.mainKinds[slot], prm.dropPatience(), null);
                Object key = drop.tick(s);
                active = true;
                Intent hold = Intent.of(r).subPriority(SUB).put(Channel.MOVE_PLANAR, Move.NONE).put(Channel.JUMP, false).put(Channel.SPRINT, false).put(Channel.SNEAK, false);
                if (drop.aim() != null) hold.put(Channel.LOOK, drop.aim());
                if (key != null) hold.put(Channel.HOTBAR, key);
                out.submit(hold);
                return Status.RUNNING;
            }
            double d = v.pos.sub(s.self.pos).length();
            pickup = new PickupAtom(v.id, v.kind, (int) Math.round(prm.pickupBase() + prm.pickupPerBlock() * d), prm.lostGrace(), null);
            swapFor = -1;
        }
        Vec3 to = pickup.tick(s);
        if (pickup.result() != null) {
            AtomResult res = pickup.result();
            if (res.done()) pickups++;
            else if (res.kind() == AtomResult.Kind.FAILED) {
                Snapshot.ItemView v = item(s, pickup.itemId());
                fails.record(AtomFailMemory.Kind.PICKUP, pickup.itemId(), v == null ? 0 : AtomFailMemory.cell(v.pos), (int) s.tick, prm.retryAfter());
            }
            pickup = null;
            return Status.RUNNING;
        }
        active = true;
        double dx = to.x() - s.self.pos.x(), dz = to.z() - s.self.pos.z(), h = Math.hypot(dx, dz);
        if (h > prm.direct()) {
            // 远：寻路服务走过去（同补给回程）
            walking = to;
            if (nav != null) nav.walk(r, to);
            return Status.RUNNING;
        }
        out.submit(Intent.of(r).subPriority(SUB).put(Channel.LOOK, Aim.steady(new Vec3(to.x(), s.self.eye.y(), to.z())))
                .put(Channel.MOVE_PLANAR, new Move(h > 0.4 ? 1 : 0, 0)).put(Channel.JUMP, to.y() - s.self.pos.y() > 0.6 && s.self.onGround && reaches(s, to.y() - s.self.pos.y()))
                .put(Channel.SPRINT, false).put(Channel.SNEAK, false));
        return Status.RUNNING;
    }

    private int dropSlot = -1;

    long dropPremise(Snapshot s, int slot) {
        return AtomFailMemory.sig(slot, slot < 0 ? 0 : java.util.Objects.hashCode(s.inv.mainKinds[slot]));
    }

    private static Snapshot.ItemView item(Snapshot s, int id) {
        for (Snapshot.ItemView v : s.items) if (v.id == id) return v;
        return null;
    }

    /** W3 R3 L3：宿主的头顶缓存（同 Footwork）；只在要跳着够东西时问 */
    private io.github.noncontextual.playerecho.brain.core.Ceiling ceiling = io.github.noncontextual.playerecho.brain.core.Ceiling.OPEN;

    public PickupNeeded ceiling(io.github.noncontextual.playerecho.brain.core.Ceiling c) {
        ceiling = c == null ? io.github.noncontextual.playerecho.brain.core.Ceiling.OPEN : c;
        return this;
    }

    /** W3 R3 L3：这里起跳的真实一跳（Primitives.jump，头顶截断）把脚抬得到 rise：两格高的洞里跳只碰头，够不着就不跳 */
    private boolean reaches(Snapshot s, double rise) {
        var p = s.self.pos;
        double top = ceiling.at((int) Math.floor(p.x()), (int) Math.floor(p.y() + 1e-6), (int) Math.floor(p.z()));
        return Double.isInfinite(top) || io.github.noncontextual.playerecho.brain.control.route.Primitives.jump(top - p.y()).peak() >= Math.min(rise, 1.0);
    }
}
