package io.github.noncontextual.playerecho.brain.skill.sustain;

import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.control.StepAtom;
import io.github.noncontextual.playerecho.brain.control.nav.BlockGrid;
import io.github.noncontextual.playerecho.brain.control.route.Primitives;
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
 * 经验修补（pvp_skills_0806 §3，参考 VexBot MendingController 的阈值与节奏）：已穿的 4 件带经验修补的护甲低耐久时，低头往脚下连扔经验瓶，
 * 耐久由原版经验球修，不直接改。挂成常驻技能（同 SplashInvisibility）：active() 为真的 tick 近战段与命令段不跑。
 * <ul>
 * <li>触发（滞回）：任一件 ≤ startBelow 开修，全部 &gt; stopAbove 停。看得见的敌人在 noRepairRange 内不修（交战优先，正在修的也停、滞回清零）；
 *   有一件 ≤ critical 时只要 noRepairRange 内没有看得见的敌人就修；否则敌人在 retreatRange 内先背离敌人移动 retreatTicks（StepAtom）再修。</li>
 * <li>执行：瓶在快捷栏直接选；只在主背包时 invTxn 换到快捷栏（数字键交换，同 ShulkerRestock）。看得见的敌人在 kiteRange 内时一直背离敌人跑着扔
 *   （pvp_092b E2：方向经 StepAtom，能疾跑就疾跑，着地按每兵 mend.kiteJump 跑跳，空中照扔；视线顺着跑的方向、俯仰 pitchKite，瓶落在前方跑过去吸）；
 *   没有就站住、俯仰 ≥ pitchStill 才扔。首瓶预备 windup tick，之后每 interval tick 一瓶（use 原子 THROW，USED 统计确认扔出）。</li>
 * <li>效果：扔出后 effectWindow tick 内任一件修补护甲耐久上升 → DONE（未确认计数清零）；连续 failBottles 瓶没等到上升 → FAILED，
 *   按前提（修补护甲最低耐久的十分档、脚格）写 AtomFailMemory(USE, 经验瓶)，半衰期 failTicks（backoff_audit_1207 §6.7 a15）。未确认的瓶攒满 failBottles 就不再扔，等结果。</li>
 * <li>身体前提（不满足 = 等，不计失败）：手空、在地上（跑着修时不要求）、不滑翔、不在用物品、没在换副手、没开着别人的界面。</li>
 * <li>v3_contracts §6 M5-A：修甲是回血需要的一个做法（armorLow 让回血成立），被需要层 + 候选集选中才开修，修到一半由维持类修完；
 *   不再自己按残血 / 逃生情境让开。作者规则：近处有敌人时先由拉开做法（珍珠 / 鞘翅 / 疾跑击退 / 后撤，回血下高一层）拉开，
 *   拉开后（noRepairRange 外）才可行，边跑边连扔（kiteRange 内）。</li>
 * </ul>
 * 不抽随机数（不动士兵的随机流）。实例状态每兵一份。
 */
public final class MendRepair implements Skill {
    /** 想修却被前提挡住时的诊断：why = 第一个为假的子条件；同一原因连续只报一次 */
    public interface Listener {
        void blocked(long tick, String why);

        Listener NONE = (tick, why) -> {};
    }

    /** skills/mendRepair.json 的参数；缺键抛（AG1128 R6 S-T9：数值只在 JSON） */
    public record Params(double startBelow, double stopAbove, double critical, double noRepairRange, double retreatRange, int retreatTicks,
                         double kiteRange, double pitchStill, double pitchKite, int windup, int interval, int effectWindow, int failBottles, int failTicks,
                         int tossPatience, int retryTicks) {
        public static Params of(JsonObject o) {
            return new Params(num(o, "startBelow"), num(o, "stopAbove"), num(o, "critical"), num(o, "noRepairRange"), num(o, "retreatRange"),
                    integer(o, "retreatTicks"), num(o, "kiteRange"), num(o, "pitchStill"), num(o, "pitchKite"), integer(o, "windup"), integer(o, "interval"),
                    integer(o, "effectWindow"), integer(o, "failBottles"), integer(o, "failTicks"), integer(o, "tossPatience"), integer(o, "retryTicks"));
        }
    }

    /** 失败记忆的目标键：经验瓶物品 id 的散列（同 BuffSplash 按药物品 id） */
    public static final long KEY = ItemIds.EXP_BOTTLE.hashCode();
    /** 同 band 里压过挂在前面的命令段 / 空闲（同 PickupNeeded） */
    static final int SUB = 1;
    private static final Range NONE = new Range(0, 0);
    private static final int IDLE = 0, RETREAT = 1, FETCH = 2, THROW = 3;
    /** 耐久比例是 float：0.15f 换成 double 比 0.15 略大，阈值比较留这点余量 */
    private static final double EPS = 1e-6;
    /** 跑着扔：俯仰离 pitchKite、朝向离跑的方向在这么多度内才扔（瓶要落在前方，朝后扔的瓶吸不到） */
    private static final double KITE_PITCH_TOL = 8, KITE_YAW_COS = Math.cos(Math.toRadians(30));

    private final BooleanSupplier handsFree;
    private final Supplier<BlockGrid> grid;
    private final Params prm;
    private final Listener listener;
    private final StepAtom step = new StepAtom();
    /** 已扔出、还在等耐久上升的瓶（扔出的 tick） */
    private final ArrayDeque<Long> unconfirmed = new ArrayDeque<>();
    private final float[] prev = {1, 1, 1, 1};
    private int phase, previousSlot = -1, misses;
    /** repairing = 滞回（开修后修到全部 &gt; stopAbove）；retreated = 本轮已先背离过 */
    private boolean repairing, retreated, active;
    private final FetchClose inventory = new FetchClose(SUB);
    private long lastTick = Long.MIN_VALUE / 2, retreatUntil, nextThrow, next = Long.MIN_VALUE / 2;
    private io.github.noncontextual.playerecho.brain.control.Fetch fetch;
    /** 这一 tick 的习惯（取物时长 inv.fetchTicks） */
    private io.github.noncontextual.playerecho.brain.data.HabitView habit;
    private UseAtom toss;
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
    public Set<Purpose> purposes() { return Set.of(); }
    @Override
    public Need serves() {
        return Need.HEAL;
    }

    /**
     * 回血需要的可行性（N3 §2.5；物品前提 XP_MENDING 由挂载另声明、与这里取与）：在修，或有经验瓶、有一件带修补的护甲 ≤ startBelow、不在失败记忆里、
     * noRepairRange 内没有看得见的敌人（作者规则：敌人近时先拉开，拉开做法在回血下高一层兜底）。手空、在地上等身体前提不算：那是"等"，不是此路不通
     */
    @Override
    public boolean feasible(SkillContext c) {
        Snapshot s = c.snap;
        if (repairing) return true;
        Snapshot.EnemyView enemy = nearest(s);
        return s.mend.bottles > 0 && wants(s.mend, false, prm) && (enemy == null || enemy.dist > prm.noRepairRange)
                && !failed(c);
    }

    public boolean ready(SkillContext c) {
        return feasible(c);
    }

    /** 修到一半（滞回：开修后修到全部 &gt; stopAbove）是维持类：护甲回到开修线以上、armorLow 消失回血需要结束后照样修完这一轮 */
    @Override
    public boolean maintains(SkillContext c) {
        return repairing && c.snap.mend.bottles > 0 && wants(c.snap.mend, true, prm);
    }
    public double suitability(SkillContext c) {
        if (c == null || c.snap == null || repairing || critical(c.snap.mend, prm)) return 1;
        double risk = BurstThreat.openRisk(c.snap, 20, 0, Primitives.HURT_TICKS);
        double burst = BurstThreat.level(c.snap);
        return Math.max(0.15, (1.0 - 0.5 * risk) * (1.0 - 0.6 * burst));
    }
    public Range effectiveRange(SkillContext c) { return NONE; }
    public boolean countsForNear() { return false; }
    public SkillRun start(SkillContext c) { throw new UnsupportedOperationException("MendRepair is mounted, not started"); }
    public Interruptibility interruptibility(SkillRun r) { return Interruptibility.ANY; }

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

    /** 修补护甲里最低的耐久比例；没有带修补的已穿护甲为 1 */
    static double worst(Snapshot.MendView m) {
        double w = 1;
        for (int i = 0; i < 4; i++) if (m.mending[i]) w = Math.min(w, m.armor[i]);
        return w;
    }

    /** 要不要修（滞回）：没在修时任一件 ≤ startBelow，在修时任一件 ≤ stopAbove（全部 &gt; stopAbove 才停） */
    static boolean wants(Snapshot.MendView m, boolean repairing, Params p) {
        return worst(m) <= (repairing ? p.stopAbove : p.startBelow) + EPS;
    }

    /** 有一件 ≤ critical（危急件：不先背离） */
    static boolean critical(Snapshot.MendView m, Params p) {
        return worst(m) <= p.critical + EPS;
    }

    /** 最近的看得见的敌人；没有为 null */
    static Snapshot.EnemyView nearest(Snapshot s) {
        Snapshot.EnemyView best = null;
        for (Snapshot.EnemyView e : s.targets) if (e.located() && (best == null || e.dist < best.dist)) best = e;
        return best;
    }

    /** 身体前提：第一个为假的子条件，全满足为 null；跑着修时腾空（跑跳）不挡 */
    private String blocker(Snapshot s, boolean kiting) {
        if (!handsFree.getAsBoolean()) return "handsBusy";
        if (!s.self.onGround && !kiting) return "air";
        if (s.self.gliding) return "gliding";
        if (s.self.usingItem) return "usingItem";
        // SHORT1211 §3
        if (phase == IDLE && s.inv.slotLock != 0) return "slotLock";
        // 开着别人的界面 / 光标上有东西时不开始（取瓶事务自己开关的界面不算）
        if (phase == IDLE && (s.descend.screenOpen || !s.inv.cursorEmpty)) return "screen";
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
        habit = c.habit;
        lastTick = s.tick;
        active = false;
        Snapshot.MendView m = s.mend;
        Status close = inventory.tick(s, run, out);
        if (close == Status.FAILURE) {
            end(run, s, out);
            next = s.tick + prm.retryTicks;
        }
        if (close != Status.SUCCESS) return close;
        if (repairing) observe(m, s.tick);
        copy(m);
        if (repairing && misses >= prm.failBottles) {
            fail(c, s.tick);
            end(run, s, out);
            return Status.RUNNING;
        }
        // 开修要被选为回血的主技能（v3_contracts §6 M5-A）；修到一半的照修完（维持类）
        boolean want = m.bottles > 0 && wants(m, repairing, prm) && (repairing || chosen(c));
        if (want && !repairing && failed(c)) {
            blocked(s.tick, "failMemory");
            want = false;
        }
        if (!want) {
            end(run, s, out);
            return Status.RUNNING;
        }
        Snapshot.EnemyView enemy = nearest(s);
        boolean kiting = enemy != null && enemy.dist <= prm.kiteRange;
        String why = blocker(s, kiting);
        if (why == null && enemy != null && enemy.dist <= prm.noRepairRange) why = "enemyNear";
        if (why != null) {
            blocked(s.tick, why);
            // 交战优先：被近处的敌人打断就整轮作废（滞回回到 startBelow，同 VexBot abortMending）；其余前提只是暂停
            boolean keep = repairing && !"enemyNear".equals(why);
            pause(run, s, out);
            repairing = keep;
            next = s.tick + prm.retryTicks;
            return Status.RUNNING;
        }
        if (phase == IDLE && (s.tick < next || c.fails != null && !c.fails.worth(AtomFailMemory.Kind.INV, KEY, fetchPremise(s), (int) s.tick, cost(s))))
            return Status.RUNNING;
        blockedBy = null;
        boolean critical = critical(m, prm);
        boolean threatened = enemy != null && enemy.dist <= prm.retreatRange;
        if (phase == IDLE) {
            repairing = true;
            previousSlot = s.inv.selected;
            if (!critical && threatened && !retreated) {
                phase = RETREAT;
                retreatUntil = s.tick + prm.retreatTicks;
            } else if (!begin(s)) {
                end(run, s, out);
                return Status.RUNNING;
            }
        }
        if (phase == RETREAT) {
            if (s.tick < retreatUntil && threatened) {
                retreat(run, s, enemy, out);
                active = true;
                return Status.RUNNING;
            }
            retreated = true;
            if (!begin(s)) {
                end(run, s, out);
                return Status.RUNNING;
            }
        }
        if (phase == FETCH) {
            // 事务没结束就每 tick 重交（占着通道）；成功去扔，失败 retryTicks 后再来
            AtomResult r = fetch.result();
            if (r == null) {
                inventory.submit(run, out, fetch.txn());
                out.submit(still(run, s));
                active = true;
                return Status.RUNNING;
            }
            fetch = null;
            if (!r.done()) {
                phase = IDLE;
                if (c.fails != null) c.fails.record(AtomFailMemory.Kind.INV, KEY, fetchPremise(s), (int) s.tick, prm.retryTicks);
                return Status.RUNNING;
            }
            phase = THROW;
            nextThrow = s.tick + prm.windup;
        }
        throwing(run, s, enemy, kiting, out);
        return Status.RUNNING;
    }

    /** 开始取瓶 / 扔瓶：快捷栏有瓶直接扔，主背包有瓶走 invTxn；都没有返回 false */
    private boolean begin(Snapshot s) {
        if (s.inv.slotOf(ItemIds.EXP_BOTTLE) >= 0) {
            phase = THROW;
            nextThrow = s.tick + prm.windup;
            return true;
        }
        if (s.mend.bottleInv < 0) return false;
        // 取物原子（hotbar_v2 §2）：目标格只问 LoadoutPlan.target
        fetch = io.github.noncontextual.playerecho.brain.control.Fetch.toHotbar(s, s.mend.bottleInv, ItemIds.EXP_BOTTLE, habit, null);
        if (fetch == null) return false;
        phase = FETCH;
        return true;
    }

    private void throwing(SkillRun run, Snapshot s, Snapshot.EnemyView enemy, boolean kiting, IntentSink out) {
        int slot = s.inv.slotOf(ItemIds.EXP_BOTTLE);
        if (slot < 0) {
            toss = null;
            if (!begin(s)) end(run, s, out);
            return;
        }
        active = true;
        // 敌人在 kiteRange 内：背离敌人跑着扔，视线顺着跑的方向、俯仰 pitchKite；否则站住看脚下
        Steer dir = kiting ? step.away(grid == null ? null : grid.get(), s.self.pos, s.self.pos.x() - enemy.pos.x(), s.self.pos.z() - enemy.pos.z(), s.tick) : null;
        Vec3 at;
        if (dir != null) {
            double len = Math.max(1e-6, Math.hypot(dir.dx(), dir.dz())), p = Math.toRadians(prm.pitchKite);
            at = s.self.eye.add(new Vec3(dir.dx() / len * Math.cos(p), -Math.sin(p), dir.dz() / len * Math.cos(p)));
            boolean jump = s.self.onGround && habit != null && "true".equals(habit.str("mend.kiteJump", "false"));
            out.submit(Intent.of(run).subPriority(SUB).put(Channel.MOVE_PLANAR, dir).put(Channel.JUMP, jump).put(Channel.SPRINT, s.self.canSprint).put(Channel.SNEAK, false));
        } else {
            at = s.self.pos.add(new Vec3(0, 0.05, 0));
            out.submit(still(run, s));
        }
        if (toss != null && toss.phase() == UseAtom.Phase.WAIT) {
            toss.tick(s, run, null, false);
            AtomResult r = toss.result();
            if (r == null) {
                out.submit(Intent.of(run).subPriority(SUB).put(Channel.LOOK, Aim.steady(at)).put(Channel.HOTBAR, new HotbarSlot(slot)));
                return;
            }
            if (r.done()) {
                thrown++;
                unconfirmed.add(s.tick);
            } else misses++;
            toss = null;
        }
        // 未确认的瓶攒满 failBottles：不再扔，等耐久上升或判失败
        boolean hold = unconfirmed.size() + misses >= prm.failBottles;
        if (toss == null) toss = UseAtom.toss(ItemIds.EXP_BOTTLE, x -> x.mend.uses, prm.tossPatience, null);
        boolean aligned = !hold && s.tick >= nextThrow && s.inv.selected == slot && (dir != null ? kiteAimed(s.self, dir) : s.self.pitch >= prm.pitchStill);
        Intent it = toss.tick(s, run, () -> new HotbarSlot(slot), aligned);
        if (it == null) {
            // 前提没了（瓶不在快捷栏）：下一 tick 重新取
            toss = null;
            return;
        }
        out.submit(it.subPriority(SUB).put(Channel.LOOK, Aim.steady(at)).put(Channel.MOUSE_L, Button.RELEASE));
        if (aligned) nextThrow = s.tick + prm.interval;
    }

    /** 跑着扔的准星：俯仰贴着 pitchKite、水平朝着跑的方向（原版 yaw：前方 = (−sin, cos)） */
    private boolean kiteAimed(Snapshot.SelfView self, Steer dir) {
        double yaw = Math.toRadians(self.yaw), len = Math.max(1e-6, Math.hypot(dir.dx(), dir.dz()));
        return Math.abs(self.pitch - prm.pitchKite) <= KITE_PITCH_TOL && (-Math.sin(yaw) * dir.dx() + Math.cos(yaw) * dir.dz()) / len >= KITE_YAW_COS;
    }

    /** 每 tick 看耐久：任一件修补护甲比上一 tick 高 = 修上了；扔出超过 effectWindow 还没修上的瓶记一次未修上 */
    private void observe(Snapshot.MendView m, long now) {
        boolean gain = false;
        for (int i = 0; i < 4; i++) if (m.mending[i] && m.armor[i] > prev[i] + 1e-6f) gain = true;
        if (gain) {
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
        System.arraycopy(m.armor, 0, prev, 0, 4);
    }

    private void fail(SkillContext c, long now) {
        last = AtomResult.failed("noRepair");
        failures++;
        if (c.fails != null) c.fails.record(AtomFailMemory.Kind.USE, KEY, premise(c.snap), (int) now, prm.failTicks);
    }

    /** 瓶子无效的前提（backoff_audit_1207 §6.7 a15）：修补护甲最低耐久的十分档、脚格（不着地只取列） */
    static long premise(Snapshot s) {
        float low = 1;
        for (int i = 0; i < 4; i++) if (s.mend.mending[i]) low = Math.min(low, s.mend.armor[i]);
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

    private void retreat(SkillRun run, Snapshot s, Snapshot.EnemyView t, IntentSink out) {
        out.submit(retreat(run, s, t, step, grid == null ? null : grid.get()).subPriority(SUB));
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
        } else if (phase == THROW && previousSlot >= 0 && previousSlot != s.inv.selected) {
            out.submit(UseAtom.release(run, new HotbarSlot(previousSlot)));
        }
        phase = IDLE;
        fetch = null;
        toss = null;
        unconfirmed.clear();
        misses = 0;
        retreated = false;
    }

    /** 结束本轮（修好 / 没瓶 / 失败）：同暂停，并清滞回 */
    private void end(SkillRun run, Snapshot s, IntentSink out) {
        if (phase != IDLE) pause(run, s, out);
        repairing = false;
        retreated = false;
        unconfirmed.clear();
        misses = 0;
    }
}
