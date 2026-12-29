package io.github.noncontextual.playerecho.brain.skill.sustain;

import io.github.noncontextual.playerecho.brain.skill.style.ActionEffect;
import io.github.noncontextual.playerecho.brain.skill.style.Composition;
import io.github.noncontextual.playerecho.brain.skill.style.CombatPriority;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.control.StepAtom;
import io.github.noncontextual.playerecho.brain.control.nav.BlockGrid;
import io.github.noncontextual.playerecho.brain.control.nav.RetreatDir;
import io.github.noncontextual.playerecho.brain.skill.style.NeedValue;
import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.skill.*;
import com.google.gson.JsonObject;

import static io.github.noncontextual.playerecho.brain.data.JsonReq.integer;
import static io.github.noncontextual.playerecho.brain.data.JsonReq.num;

import java.util.ArrayDeque;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/**
 * 经验修补（pvp_skills_0806 §3，参考 VexBot MendingController 的阈值与节奏）：已穿或拿在副手的修补护甲耐久不足时，投掷经验瓶，
 * 耐久由原版经验球修，不直接改。挂成常驻技能（同 SplashInvisibility）：active() 为真的 tick 近战段与命令段不跑。
 * <ul>
 * <li>触发（滞回）：任一件 ≤ startBelow 开修，全部 &gt; stopAbove 停。EFFECT1227</li>
 * <li>执行：瓶在快捷栏直接选；只在主背包时 invTxn 换到快捷栏（数字键交换，同 ShulkerRestock）。没修完就会有人打到身上时一直背离他跑着扔
 *   （pvp_092b E2：方向经 StepAtom，能疾跑就疾跑，着地按每兵 mend.kiteJump 跑跳，空中照扔）；没有就站住朝开阔的一边扔。
 *   两种都只低头到地平线还在屏幕上沿，球自己飞回来。首瓶预备 windup tick，之后每 interval tick 一瓶（use 原子 THROW，USED 统计确认扔出）。</li>
 * <li>效果：扔出后 effectWindow tick 内任一件修补护甲耐久上升 → DONE（未确认计数清零）；连续 failBottles 瓶没等到上升 → FAILED，
 *   按前提（修补护甲最低耐久的十分档、脚格）写 AtomFailMemory(USE, 经验瓶)，半衰期 failTicks（backoff_audit_1207 §6.7 a15）。未确认的瓶攒满 failBottles 就不再扔，等结果。</li>
 * <li>身体前提（不满足 = 等，不计失败）：手空、着地或跑跳（滑翔时只用航向空出的手，按捡回的经验估价）、不在用物品、没在换副手、没开着别人的界面。</li>
 * <li>v3_contracts §6 M5-A：修甲是回血需要的一个做法（armorLow 让回血成立），被需要层 + 候选集选中才开修，修到一半由维持类修完；
 *   EFFECT1227</li>
 * </ul>
 * 不抽随机数（不动士兵的随机流）。实例状态每兵一份。
 */
public final class MendRepair implements Skill.HandOffer {
    /** 想修却被前提挡住时的诊断：why = 第一个为假的子条件；同一原因连续只报一次 */
    public interface Listener {
        void blocked(long tick, String why);

        Listener NONE = (tick, why) -> {};
    }

    /** skills/mendRepair.json 的参数；缺键抛（AG1128 R6 S-T9：数值只在 JSON） */
    public record Params(double startBelow, double stopAbove, double critical,
                         int windup, int interval, int effectWindow, int failBottles, int failTicks,
                         int tossPatience, int retryTicks) {
        public static Params of(JsonObject o) {
            return new Params(num(o, "startBelow"), num(o, "stopAbove"), num(o, "critical"), integer(o, "windup"), integer(o, "interval"),
                    integer(o, "effectWindow"), integer(o, "failBottles"), integer(o, "failTicks"), integer(o, "tossPatience"), integer(o, "retryTicks"));
        }
    }

    /** 失败记忆的目标键：经验瓶物品 id 的散列（同 BuffSplash 按药物品 id） */
    public static final long KEY = ItemIds.EXP_BOTTLE.hashCode();
    /** 同 band 里压过挂在前面的命令段 / 空闲（同 PickupNeeded） */
    static final int SUB = 1;
    private static final Range NONE = new Range(0, 0);
    private static final int IDLE = 0, FETCH = 1, THROW = 2;
    /** 耐久比例是 float：0.15f 换成 double 比 0.15 略大，阈值比较留这点余量 */
    private static final double EPS = 1e-6;
    /** 朝向离要扔的地方这么多度内就能扔（朝后、朝崖外扔的瓶吸不到） */
    private static final double PITCH_TOL = 8, YAW_TOL = 30;
    /** 一瓶平均修几点耐久：原版 3 加两个 0–4 点经验，每点经验修 2 */
    private static final double BOTTLE_REPAIR = 14;

    private final BooleanSupplier handsFree;
    private final Supplier<BlockGrid> grid;
    private final Params prm;
    private final Listener listener;
    private final StepAtom step = new StepAtom();
    /** 已扔出、还在等耐久上升的瓶（扔出的 tick） */
    private final ArrayDeque<Long> unconfirmed = new ArrayDeque<>();
    private final float[] prev = new float[Snapshot.MendView.OFFHAND + 1];
    private final int[] previousStack = new int[prev.length];
    private int phase, previousSlot = -1, bottleSlot = -1, misses;
    /** repairing = 滞回（开修后修到全部 &gt; stopAbove） */
    private boolean repairing, active;
    private final FetchClose inventory = new FetchClose(SUB);
    private long lastTick = Long.MIN_VALUE / 2, nextThrow, fetchUntil, next = Long.MIN_VALUE / 2;
    private io.github.noncontextual.playerecho.brain.control.Fetch fetch;
    private ItemUse toss;
    private String blockedBy;
    private AtomResult last;
    private int thrown, repairs, failures;

    public MendRepair(BooleanSupplier handsFree, Supplier<BlockGrid> grid, Params prm, Listener listener) {
        this.handsFree = handsFree == null ? () -> true : handsFree;
        this.grid = grid;
        this.prm = java.util.Objects.requireNonNull(prm, "params");
        this.listener = listener == null ? Listener.NONE : listener;
    }

    public String id() { return "mendRepair"; }
    @Override
    public Need serves() {
        return Need.HEAL;
    }

    // MEND1228 飞控只空出手。主选不占着 HEAL 等飞行结束，出手和其他手部动作同场比价。
    private static final Set<Resource> HANDS = Set.of(Resource.HANDS);

    @Override public Set<Resource> requested(Set<Resource> declared, Snapshot s) {
        return s != null && s.self.gliding && s.steeringOnly && phase != FETCH ? HANDS : declared;
    }

    @Override public Set<Resource> held(Set<Resource> declared, Snapshot s) {
        return requested(declared, s);
    }

    @Override public boolean feasible(SkillContext c) {
        var s = c.snap;
        return !s.self.gliding && !s.steeringOnly && eligible(c) && (s.self.onGround || kiting(s, nearest(s)));
    }

    @Override public boolean handsFeasible(SkillContext c) {
        var s = c.snap;
        return s.steeringOnly && s.self.gliding && phase != FETCH && !waiting() && s.handsFree() && !s.mainHeld()
                && !s.self.usingItem && !s.descend.voidFall && !s.descend.glideVoid
                && s.inv.slotOf(ItemIds.EXP_BOTTLE) >= 0 && eligible(c) && unconfirmed.size() + misses < prm.failBottles
                && pickup(c) != null;
    }

    private SplashPath.Pickup pickup(SkillContext c) {
        return SplashPath.experience(c.snap, delay(c) - 1, prm.effectWindow);
    }

    private boolean eligible(SkillContext c) {
        var s = c.snap;
        return available(s) && wants(s.mend, repairing, prm) && !inventory.pending()
                && (phase != IDLE || !waiting() && s.tick >= next && !fetchBlocked(c)) && (repairing || !failed(c));
    }

    private boolean available(Snapshot s) {
        return phase == FETCH || s.mend.bottles > 0 && (s.inv.slotOf(ItemIds.EXP_BOTTLE) >= 0 || s.mend.bottleInv >= 0)
                && !s.self.itemCooldowns.containsKey(ItemIds.EXP_BOTTLE);
    }

    private boolean waiting() {
        return toss != null && toss.phase() == ItemUse.Phase.WAIT;
    }

    private int delay(SkillContext c) {
        if (phase == THROW) {
            int select = c.snap.self.gliding && c.snap.inv.selected != c.snap.inv.slotOf(ItemIds.EXP_BOTTLE) ? 1 : 0;
            return (int) Math.max(select, nextThrow - c.snap.tick) + 1;
        }
        return prm.windup + 1 + (c.snap.inv.slotOf(ItemIds.EXP_BOTTLE) >= 0 ? 0
                : io.github.noncontextual.playerecho.brain.control.Fetch.ticks(c.habit));
    }

    @Override public void registerActions(SkillContext c) {
        Composition.add(c, this, Composition.SEPARATION | Composition.HANDS | Composition.EQUIPMENT, (ctx, w) -> {
            if (ctx.snap.self.gliding) {
                if (!w.live() || !handsFeasible(ctx)) return;
                var hit = pickup(ctx);
                var fx = new ActionEffect(delay(ctx), hit.ticks(), 0, 0, 0, price(ctx.snap));
                w.apply(ItemIds.EXP_BOTTLE, fx, airborneRepair(ctx.snap, hit), 0);
            } else if (feasible(ctx)) {
                double ticks = delay(ctx) + prm.interval;
                var fx = new ActionEffect(ticks, ticks, 0, 0, 0, price(ctx.snap));
                w.apply(ItemIds.EXP_BOTTLE, fx, repair(ctx.snap), Composition.EQUIPMENT | Composition.HANDS);
            }
        });
    }

    private double price(Snapshot s) { return ItemValue.consumeCost(ItemIds.EXP_BOTTLE, s.mend.bottles); }

    private double gap(double left) {
        double urgency = prm.critical / Math.max(EPS, prm.critical + left);
        return Math.max(0, prm.stopAbove - left) * urgency;
    }

    private double repair(Snapshot s) {
        double low = s.mend.worst();
        return gap(low) * (s.mend.mending[Snapshot.MendView.OFFHAND] && low == s.mend.armor[Snapshot.MendView.OFFHAND]
                ? ItemValue.marginal("ARMOR", 0, s.inv) : s.self.armor);
    }

    // 原版每次从受损修补物里抽一件。按一瓶分到的期望修复量估价，溢出给下一件的部分不计。
    private double airborneRepair(Snapshot s, SplashPath.Pickup hit) {
        var m = s.mend;
        int receivers = m.otherReceiver ? 1 : 0;
        double gain = 0;
        for (int i = 0; i < m.armor.length; i++) if (m.mending[i] && m.armor[i] < 1) {
            receivers++;
            if (m.maximum[i] <= 0) continue;
            double after = m.armor[i] + 2 * hit.experience() / m.maximum[i];
            boolean wings = i == 1 && s.mace.wearingElytra || i == Snapshot.MendView.OFFHAND && "GLIDER".equals(s.inv.offhandKind);
            gain += (gap(m.armor[i]) - gap(after)) * ItemValue.marginal(wings ? "GLIDER" : "ARMOR", 0, s.inv);
        }
        return receivers == 0 ? 0 : gain / receivers;
    }

    @Override public double value(SkillContext c) {
        if (c.snap.self.gliding) return handsFeasible(c)
                ? NeedValue.worth(c.snap, airborneRepair(c.snap, pickup(c)) - price(c.snap), delay(c)) : Double.NEGATIVE_INFINITY;
        return NeedValue.worth(c.snap, repair(c.snap) - price(c.snap), delay(c) + prm.interval);
    }

    public boolean ready(SkillContext c) {
        return feasible(c);
    }

    /** 修到一半（滞回：开修后修到全部 &gt; stopAbove）是维持类：护甲回到开修线以上、armorLow 消失回血需要结束后照样修完这一轮 */
    @Override
    public boolean maintains(SkillContext c) {
        return repairing || inventory.pending() || waiting() || !unconfirmed.isEmpty();
    }
    public SkillRun start(SkillContext c) { throw new UnsupportedOperationException("MendRepair is mounted, not started"); }
    /** 本 tick 在修（含先背离、取瓶）：近战段不跑；只认上一 / 这一 tick 真跑过的结果，同 Sustain.active(now) */
    public boolean active(long now) { return active && now - lastTick <= 1; }
    /** 上一次挡住修补的子条件（null = 没被挡）；GameTest 与诊断读 */
    public String blockedBy() { return blockedBy; }
    /** 最近一次效果结果（DONE = 耐久上升，FAILED = 连续 failBottles 瓶没修上），没有为 null */
    public AtomResult lastResult() { return last; }
    /** 扔出的瓶数、确认修上的次数、失败次数（GameTest、日志） */
    public int thrown() { return thrown; }
    public int repairs() { return repairs; }
    public int failures() { return failures; }

    /** 要不要修（滞回）：没在修时任一件 ≤ startBelow，在修时任一件 ≤ stopAbove（全部 &gt; stopAbove 才停） */
    static boolean wants(Snapshot.MendView m, boolean repairing, Params p) {
        return m.worst() <= (repairing ? p.stopAbove : p.startBelow) + EPS;
    }

    /** 最近的看得见的敌人；没有为 null */
    static Snapshot.EnemyView nearest(Snapshot s) {
        Snapshot.EnemyView best = null;
        for (Snapshot.EnemyView e : s.targets) if (e.located() && (best == null || e.dist < best.dist)) best = e;
        return best;
    }

    /** 照这个节奏修完、再过一个窗口之前，会不会有人打到身上 */
    private boolean kiting(Snapshot s, Snapshot.EnemyView enemy) {
        return enemy != null && NeedValue.during(s, left(s) + NeedValue.H) > 0;
    }

    /** 还要扔几 tick 才修完（或把瓶扔完） */
    private double left(Snapshot s) {
        var m = s.mend;
        double worn = 0;
        for (int i = 0; i < m.armor.length; i++)
            if (m.mending[i]) worn += Math.max(0, prm.stopAbove - m.armor[i]) * m.maximum[i];
        return Math.min(m.bottles, Math.ceil(worn / BOTTLE_REPAIR)) * prm.interval;
    }

    /** 身体前提：第一个为假的子条件，全满足为 null。 */
    private String blocker(Snapshot s, boolean kiting) {
        if (!handsFree.getAsBoolean()) return "handsBusy";
        if (phase != FETCH && s.handAssigned() && !id().equals(s.parallel)) return "handsBusy";
        if (!s.self.onGround && !kiting && !s.self.gliding) return "air";
        if (s.self.usingItem) return "usingItem";
        // SHORT1211 §3
        if (phase == IDLE && s.inv.slotLock != 0) return "slotLock";
        // 开着别人的界面 / 光标上有东西时不开始（取瓶事务自己开关的界面不算）
        if (phase != FETCH && (s.mace.inventoryBusy || s.descend.screenOpen || !s.inv.cursorEmpty)) return "screen";
        if (phase == FETCH && !fetch.finished() && s.tick > fetchUntil
                || phase == THROW && !waiting() && s.tick > nextThrow + prm.retryTicks) return "timeout";
        return null;
    }

    private void blocked(long tick, String why) {
        if (!why.equals(blockedBy)) listener.blocked(tick, why);
        blockedBy = why;
    }

    @Override
    public Status tick(SkillRun run, SkillContext c, IntentSink out) {
        step.fails(c.fails);
        Snapshot s = c.snap;
        lastTick = s.tick;
        active = false;
        Snapshot.MendView m = s.mend;
        AtomResult receipt = observeThrow(s, run);
        if (!unconfirmed.isEmpty()) observe(m, s.tick);
        copy(m);
        if (misses >= prm.failBottles) {
            fail(c, s.tick);
            end(run, s, out);
            return Status.RUNNING;
        }
        if (receipt != null && !receipt.done()) {
            blocked(s.tick, receipt.reason());
            bottleSlot = -1;
            pause(run, s, out);
            next = s.tick + prm.retryTicks;
            return Status.RUNNING;
        }
        Status close = inventory.tick(s, run, out);
        if (close == Status.FAILURE) {
            end(run, s, out);
            next = s.tick + prm.retryTicks;
        }
        if (close != Status.SUCCESS) return close;
        if (phase == FETCH && fetch.finished()) {
            boolean done = fetch.done();
            fetch = null;
            if (!done || s.inv.slotOf(ItemIds.EXP_BOTTLE) < 0) {
                phase = IDLE;
                fetchFailed(c);
                return Status.RUNNING;
            }
            aim(s.tick);
        }
        // 开修要被选为回血的主技能（v3_contracts §6 M5-A）；修到一半的照修完（维持类）
        boolean flight = s.self.gliding;
        boolean want = flight ? id().equals(s.parallel) && handsFeasible(c)
                : !s.steeringOnly && available(s) && wants(m, repairing, prm) && (repairing || chosen(c));
        if (want && phase == IDLE && (waiting() || s.tick < next || fetchBlocked(c))) return Status.RUNNING;
        if (want && !repairing && failed(c)) {
            blocked(s.tick, "failMemory");
            want = false;
        }
        if (want && repairing && !chosen(c) && phase != FETCH && !waiting()
                && NeedValue.during(s, delay(c) + prm.interval) > 0 && value(c) <= 0) want = false;
        if (!want) {
            end(run, s, out);
            return Status.RUNNING;
        }
        Snapshot.EnemyView enemy = flight ? null : nearest(s);
        boolean kiting = kiting(s, enemy);
        String why = blocker(s, kiting);
        if (why != null) {
            blocked(s.tick, why);
            pause(run, s, out);
            next = s.tick + prm.retryTicks;
            return Status.RUNNING;
        }
        blockedBy = null;
        if (phase == IDLE || phase == THROW && s.inv.slotOf(ItemIds.EXP_BOTTLE) < 0) {
            if (waiting()) return Status.RUNNING;
            if (phase == IDLE) {
                repairing = true;
                previousSlot = s.inv.selected;
            }
            toss = null;
            if (!begin(c)) {
                end(run, s, out);
                return Status.RUNNING;
            }
        }
        if (phase == FETCH) {
            inventory.submit(run, out, fetch.txn());
            out.submit(still(run, s));
            active = true;
            return Status.RUNNING;
        }
        throwing(run, c, enemy, kiting, out);
        return Status.RUNNING;
    }

    private void aim(long tick) {
        phase = THROW;
        nextThrow = tick + prm.windup;
    }

    /** 开始取瓶 / 扔瓶：快捷栏有瓶直接扔，主背包有瓶走 invTxn；都没有返回 false */
    private boolean begin(SkillContext c) {
        Snapshot s = c.snap;
        if (s.inv.slotOf(ItemIds.EXP_BOTTLE) >= 0) {
            aim(s.tick);
            return true;
        }
        if (s.mend.bottleInv < 0) return false;
        // 取物原子（hotbar_v2 §2）：目标格只问 LoadoutPlan.target
        fetch = io.github.noncontextual.playerecho.brain.control.Fetch.toHotbar(s, s.mend.bottleInv, ItemIds.EXP_BOTTLE, c.habit, null);
        if (fetch == null) {
            fetchFailed(c);
            return false;
        }
        fetchUntil = s.tick + fetch.txn().ticks() + prm.retryTicks;
        phase = FETCH;
        return true;
    }

    private void throwing(SkillRun run, SkillContext c, Snapshot.EnemyView enemy, boolean kiting, IntentSink out) {
        Snapshot s = c.snap;
        int slot = s.inv.slotOf(ItemIds.EXP_BOTTLE);
        active = true;
        if (s.self.gliding) {
            // 准星归飞控。失选、转向或交点丢失在 tick 的 handsFeasible 处停手。
            toss(run, s, slot, null, pickup(c) != null, out);
            return;
        }
        Steer dir = kiting ? step.away(grid == null ? null : grid.get(), s.self.pos, s.self.pos.x() - enemy.pos.x(), s.self.pos.z() - enemy.pos.z(), s.tick) : null;
        double yaw = s.self.yaw, pitch = Notice.verticalHalf(c.habit.need("view.fov"));
        if (dir != null) {
            yaw = Ballistics.yawTo(dir.dx(), dir.dz());
            boolean jump = s.self.onGround && "true".equals(c.habit.str("mend.kiteJump", "false"));
            out.submit(Intent.of(run).subPriority(SUB).put(Channel.MOVE_PLANAR, dir).put(Channel.JUMP, jump).put(Channel.SPRINT, s.self.canSprint).put(Channel.SNEAK, false));
        } else {
            var g = grid == null ? null : grid.get();
            var look = Ballistics.direction(yaw, 0);
            var open = g == null ? null : RetreatDir.pick(g, s.self.pos.x(), s.self.pos.y(), s.self.pos.z(), look.x(), look.z(), 1, 1);
            if (open != null) yaw = Ballistics.yawTo(open.x(), open.z());
            else if (g != null) pitch = 90;
            out.submit(still(run, s));
        }
        Vec3 at = s.self.eye.add(Ballistics.direction(yaw, pitch));
        if (waiting()) {
            out.submit(Intent.of(run).subPriority(SUB).put(Channel.LOOK, Aim.steady(at)).put(Channel.HOTBAR, new HotbarSlot(slot)));
            return;
        }
        toss(run, s, slot, at, s.self.pitch >= pitch - PITCH_TOL && (pitch == 90 || Math.abs(Angles.wrap(s.self.yaw - yaw)) <= YAW_TOL), out);
    }

    private void toss(SkillRun run, Snapshot s, int slot, Vec3 at, boolean aimed, IntentSink out) {
        // 未确认的瓶攒满 failBottles：不再扔，等耐久上升或判失败
        boolean hold = unconfirmed.size() + misses >= prm.failBottles;
        boolean aligned = !hold && s.tick >= nextThrow && s.inv.selected == slot && aimed;
        if (s.self.gliding && !aligned) {
            // 预备时不能用 ItemUse 的锁格，否则下一拍飞控看到手忙，永远等不到投瓶。
            out.submit(Intent.of(run).subPriority(SUB).select(slot));
            return;
        }
        if (toss == null) toss = ItemUse.toss(ItemIds.EXP_BOTTLE, x -> x.mend.uses, prm.tossPatience, null);
        Intent it = toss.tick(s, run, () -> new HotbarSlot(slot), aligned);
        if (it == null) {
            // 前提没了（瓶不在快捷栏）：下一 tick 重新取
            toss = null;
            return;
        }
        bottleSlot = slot;
        if (at != null) it.put(Channel.LOOK, Aim.steady(at)).put(Channel.MOUSE_L, Button.RELEASE);
        out.submit(it.subPriority(SUB));
        if (aligned) nextThrow = toss.sentAt() + prm.interval;
    }

    private AtomResult observeThrow(Snapshot s, SkillRun run) {
        if (!waiting()) return null;
        toss.tick(s, run, null, false);
        AtomResult receipt = toss.result();
        if (receipt == null) return null;
        if (receipt.done()) {
            thrown++;
            unconfirmed.addLast(toss.sentAt());
        }
        toss = null;
        return receipt;
    }

    /** 每 tick 看耐久：任一件修补护甲比上一 tick 高 = 修上了；扔出超过 effectWindow 还没修上的瓶记一次未修上 */
    private void observe(Snapshot.MendView m, long now) {
        boolean gain = false;
        for (int i = 0; i < prev.length; i++)
            if (m.mending[i] && m.stack[i] == previousStack[i] && m.armor[i] > prev[i] + 1e-6f) gain = true;
        if (gain && now - unconfirmed.peekLast() <= prm.effectWindow) {
            unconfirmed.clear();
            misses = 0;
            repairs++;
            last = AtomResult.DONE;
            return;
        }
        while (!unconfirmed.isEmpty() && now - unconfirmed.peekFirst() >= prm.effectWindow) {
            unconfirmed.removeFirst();
            misses++;
        }
    }

    private void copy(Snapshot.MendView m) {
        for (int i = 0; i < prev.length; i++) {
            prev[i] = m.mending[i] ? m.armor[i] : 1;
            previousStack[i] = m.stack[i];
        }
    }

    private void fail(SkillContext c, long now) {
        last = AtomResult.failed("noRepair");
        failures++;
        if (c.fails != null) c.fails.record(AtomFailMemory.Kind.USE, KEY, premise(c.snap), (int) now, prm.failTicks);
    }

    /** 瓶子无效的前提（backoff_audit_1207 §6.7 a15）：修补护甲最低耐久的十分档、脚格（不着地只取列） */
    static long premise(Snapshot s) {
        float low = s.mend.worst();
        return AtomFailMemory.sig((long) Math.floor(low * 10), (long) Math.floor(s.self.pos.x()),
                s.self.onGround ? (long) Math.floor(s.self.pos.y()) : Long.MIN_VALUE, (long) Math.floor(s.self.pos.z()));
    }

    /** 取瓶失败的前提（§6.7 a15）：经验瓶在快捷栏的格号、在背包主区的格号 */
    static long fetchPremise(Snapshot s) {
        return AtomFailMemory.sig(s.inv.slotOf(ItemIds.EXP_BOTTLE), s.mend.bottleInv);
    }

    static double cost(Snapshot s) {
        return AtomFailMemory.RETRY_COST;
    }

    private static boolean failed(SkillContext c) {
        return c.fails != null && !c.fails.worth(AtomFailMemory.Kind.USE, KEY, premise(c.snap), (int) c.snap.tick, cost(c.snap));
    }

    private static boolean fetchBlocked(SkillContext c) {
        return c.fails != null && !c.fails.worth(AtomFailMemory.Kind.INV, KEY, fetchPremise(c.snap), (int) c.snap.tick, cost(c.snap));
    }

    private void fetchFailed(SkillContext c) {
        if (c.fails == null) next = c.snap.tick + prm.retryTicks;
        else c.fails.record(AtomFailMemory.Kind.INV, KEY, fetchPremise(c.snap), (int) c.snap.tick, prm.retryTicks);
    }

    static Intent retreat(SkillRun run, Snapshot s, Snapshot.EnemyView t, StepAtom step, BlockGrid grid) {
        Vec3 e = s.self.eye;
        Steer dir = step.away(grid, s.self.pos, s.self.pos.x() - t.pos.x(), s.self.pos.z() - t.pos.z(), s.tick);
        return Intent.of(run).put(Channel.LOOK, Aim.steady(new Vec3(2 * e.x() - t.eye.x(), e.y(), 2 * e.z() - t.eye.z())))
                .put(Channel.MOVE_PLANAR, dir).put(Channel.JUMP, s.self.inWater).put(Channel.SPRINT, s.self.canSprint).put(Channel.SNEAK, false);
    }

    private static Intent still(SkillRun run, Snapshot s) {
        return Intent.of(run).subPriority(SUB).put(Channel.MOVE_PLANAR, Move.NONE).put(Channel.JUMP, s.self.inWater).put(Channel.SPRINT, false).put(Channel.SNEAK, false);
    }

    /** 暂停本轮：开着的取瓶界面关掉，切回原来的格；滞回由调用方决定 */
    private void pause(SkillRun run, Snapshot s, IntentSink out) {
        if (phase == FETCH && (s.descend.screenOpen || fetch != null && !fetch.finished())) {
            inventory.begin(s, run, out);
        } else if (phase == THROW && !s.self.gliding && !CombatPriority.retreating(s) && ItemUse.canRestore(s, bottleSlot, previousSlot)) {
            out.submit(UseAtom.release(run).select(previousSlot));
        }
        phase = IDLE;
        bottleSlot = -1;
        fetch = null;
        if (!waiting()) toss = null;
    }

    /** 结束本轮（修好 / 没瓶 / 失败）：同暂停，并清滞回 */
    private void end(SkillRun run, Snapshot s, IntentSink out) {
        if (phase != IDLE) pause(run, s, out);
        repairing = false;
        if (!waiting() && unconfirmed.isEmpty()) misses = 0;
    }
}
