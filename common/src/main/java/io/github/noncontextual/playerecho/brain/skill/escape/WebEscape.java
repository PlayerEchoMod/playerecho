package io.github.noncontextual.playerecho.brain.skill.escape;

import io.github.noncontextual.playerecho.brain.core.Angles;
import io.github.noncontextual.playerecho.brain.core.BurstThreat;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.ItemValue;
import io.github.noncontextual.playerecho.brain.control.nav.Moves;
import io.github.noncontextual.playerecho.brain.control.route.Primitives;
import io.github.noncontextual.playerecho.brain.core.Aim;
import io.github.noncontextual.playerecho.brain.core.AtomFailMemory;
import io.github.noncontextual.playerecho.brain.core.AtomResult;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.Button;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentOwner;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Move;
import io.github.noncontextual.playerecho.brain.core.PlaceAtom;
import io.github.noncontextual.playerecho.brain.core.Range;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.UseAtom;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.core.WebView;
import io.github.noncontextual.playerecho.brain.core.WeightedChoice;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.skill.Interruptibility;
import io.github.noncontextual.playerecho.brain.skill.Proficiency;
import io.github.noncontextual.playerecho.brain.core.Purpose;
import io.github.noncontextual.playerecho.brain.skill.Skill;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;
import com.google.gson.JsonObject;

import static io.github.noncontextual.playerecho.brain.data.JsonReq.centre;
import static io.github.noncontextual.playerecho.brain.data.JsonReq.integer;
import static io.github.noncontextual.playerecho.brain.data.JsonReq.num;

import java.util.EnumSet;
import java.util.Locale;
import java.util.Set;
import java.util.function.BooleanSupplier;

/**
 * 被网困住三选一（vexbot_reference §2.4 规格草案，作者 11-04「水桶浇蜘蛛网以及珍珠逃逸也是策略」）：替换原 WebCut 挂载（ESCAPE band、POSTURE 角色）。
 * <ul>
 * <li>选择：每次被困评估一次，某个做法失败后在剩下的里重评。候选 = CUT（快捷栏有剑 / 剪刀，这一格没在砍网失败记忆里）、WATER（快捷栏有水桶、
 *   水不会蒸发、本列最上面那张网上一格是空气——头格是网而上一格不空时改用头格旁边的一格空气（WebProbe）——、那一格不在倒水失败记忆里）、PEARL（快捷栏有珍珠、不在冷却、不在珍珠失败记忆里、PearlPlan 给得出网外的可站落点）。
 *   权重 = 每兵习惯 webEscape.cut / water / pearl × 情境乘子（追击中 PEARL 升；挨打中 CUT、WATER 降，PEARL 升）× 关键原子档系数；能快拆时剪刀优先。
 *   珍珠在冷却就不是候选，直接落到别的做法（不像 VexBot 空转）。空集不交任何意图，交回寻路的脱困。</li>
 * <li>CUT：沿用 Navigator.cutWeb（宿主经 legacy 段跑，头格先、单张网超时休息）；它不砍了而人还在网里 = 失败，写 (DIG, 这一格)。</li>
 * <li>WATER：选水桶 + 转头到倒水点（同一捆）→ 准星会把水放进倒水格时右键（PlaceAtom，倒水格出现水 = 放下）→ 等网消失（效果 1，耐心 = 习惯
 *   webEscape.patience）→ 换空桶对准水源右键收水（UseAtom，水桶数恢复 = 效果 2）。网没冲掉写 (PLACE, 倒水格)；收水没收到只记一次丢桶，不挡后面的事。
 *   倒水、收水期间不走不跳。</li>
 * <li>PEARL：PearlPlan.webEscape 的落点（半径 5、高差 ±2、可站、不是网 / 岩浆、背离墙加分），选珍珠 + 转头 → 视角到位右键（UseAtom THROW，
 *   珍珠数减少 = 扔出）→ 位置跳出原地且不在网里 = 成功；落点还是网、flight tick 没到、没扔出去都写 (USE, 珍珠)。逃命珍珠不等顶点。</li>
 * <li>目标在触及内照打（网里出手只受准星射线限制）：这时不开始、不推进任何做法；已倒下的水照收、已扔出的珍珠照等。头格是网时不照打
 *   （眼睛在网的轮廓里，准星永远是这张网，design/web_play.md §1），先脱网。</li>
 * </ul>
 */
public final class WebEscape implements Skill {
    public enum Branch { CUT, WATER, PEARL }

    /** 砍网：宿主跑 Navigator.webCut（按键经 legacy 段交成 owner 的意图），返回 true = 这一 tick 在砍 */
    @FunctionalInterface
    public interface Cutter {
        boolean cut(IntentOwner owner);
    }

    /** 选择 / 结果的诊断事件（GameTest 与 debug 日志） */
    @FunctionalInterface
    public interface Listener {
        void event(long tick, String what);

        Listener NONE = (tick, what) -> {};
    }

    /** 珍珠在通用失败记忆 (USE, 键) 里的键：物品 id 的散列 */
    public static final long PEARL_KEY = ItemIds.PEARL.hashCode();

    private static final int NONE = 0, CUTTING = 1, AIM = 2, WAIT = 3, PICKUP = 4, PEARL_AIM = 5, FLIGHT = 6, CHORUS = 7;
    /** 三个做法都不可用时多久再看一次（珍珠落点枚举不每 tick 算） */
    private static final int RECHECK = 10;
    /** 自己那颗珍珠没了之后等几 tick 看人有没有被传送 */
    static final int GONE_GRACE = 2;

    /**
     * skills/webEscape.json：habit 中心（习惯没抽到时用）、情境乘子、档系数、各档反应 / 漏收、倒水 / 珍珠的时限、失败记忆到期
     */
    public record Params(double cut, double water, double pearl, double patience,
                         double chasePearl, double chaseSpeed, double nearEnemy, double hitCut, double hitPearl, double hitWater, int hitWindow,
                         double[] prof, int[] react, double[] pickupMiss,
                         int clickGap, int waterAimPatience, int pickupPatience,
                         PearlPlan.WebParams web, double aimTol, int pearlAimPatience, int flight, int failTicks) {
        /** skills/webEscape.json；缺键抛（AG1128 R6 S-T9：数值只在 JSON） */
        public static Params of(JsonObject o) {
            double[] prof = new double[4], miss = new double[4];
            int[] react = new int[4];
            for (int i = 0; i < 4; i++) {
                prof[i] = num(o, "proficiency." + i);
                react[i] = integer(o, "tiers." + i + ".react");
                miss[i] = num(o, "tiers." + i + ".pickupMiss");
            }
            PearlPlan.WebParams web = new PearlPlan.WebParams(num(o, "pearl.radius"), integer(o, "pearl.dy"), num(o, "pearl.prefer"),
                    num(o, "pearl.dyPenalty"), num(o, "pearl.wallBonus"), num(o, "pearl.enemyPenalty"), integer(o, "pearl.candidates"));
            return new Params(centre(o, "habits.cut"), centre(o, "habits.water"), centre(o, "habits.pearl"), centre(o, "habits.patience"),
                    num(o, "situation.chasePearl"), num(o, "situation.chaseSpeed"), num(o, "situation.nearEnemy"),
                    num(o, "situation.hitCut"), num(o, "situation.hitPearl"), num(o, "situation.hitWater"), integer(o, "situation.hitWindow"),
                    prof, react, miss, integer(o, "water.clickGap"), integer(o, "water.aimPatience"), integer(o, "water.pickupPatience"),
                    web, num(o, "pearl.aimTol"), integer(o, "pearl.aimPatience"), integer(o, "pearl.flight"), integer(o, "failTicks"));
        }
    }

    private final Cutter cutter;
    private final BooleanSupplier fighting;
    private final PearlPlan.Terrain terrain;
    private final Params p;
    private final Listener listener;

    /** 诊断 / GameTest 计数（下标 = Branch.ordinal）：选中、见效（网没了）、失败；倒下的桶数、收回的、丢的 */
    public final int[] chosen = new int[3], done = new int[3], failed = new int[3];
    public int poured, collected, lost;
    private java.util.function.BooleanSupplier selfNet = () -> false;

    public void selfNet(java.util.function.BooleanSupplier active) { selfNet = active; }

    /** 这次（或上一次）被困第一个选中的做法；被困开始时清空（GameTest 统计三选一的分布） */
    public Branch firstChoice;

    private Branch branch;
    private long chorusStart;
    private final EnumSet<Branch> excluded = EnumSet.noneOf(Branch.class);
    private int phase = NONE;
    private boolean episode;
    private long lastTick = Long.MIN_VALUE / 2, trapAt, reactUntil, branchAt, nextChoose = Long.MIN_VALUE / 2, lastHurt = Long.MIN_VALUE / 2;
    // WATER
    private Vec3 pourCell, pourAim;
    private PlaceAtom place;
    private UseAtom drain;
    private int bucketsBefore;
    private boolean clicked;
    private long lastClick = Long.MIN_VALUE / 2, pouredAt, pickupAt;
    // PEARL
    private PearlPlan.Pick plan, pick;
    private UseAtom toss;
    private long thrownAt, goneAt = Long.MIN_VALUE;
    private Vec3 thrownFrom;
    /** 扔出去的那颗珍珠看见过在飞（ownPearls ≥ 1） */
    private boolean pearlSeen;
    private int pearlsBefore;

    public WebEscape(Cutter cutter, BooleanSupplier fighting, PearlPlan.Terrain terrain, Params params, Listener listener) {
        this.cutter = cutter;
        this.fighting = fighting;
        this.terrain = terrain;
        this.p = java.util.Objects.requireNonNull(params, "params");
        this.listener = listener == null ? Listener.NONE : listener;
    }

    public String id() { return "webEscape"; }
    public Set<Purpose> purposes() { return Set.of(); }

    /** 脱网是避险的做法（v3.1 §3「网 + 残血」、§6 (e)，v3_contracts §6 M5-A）：网 + 残血 + 敌人贴身时先脱网，不选「拉开再吃」 */
    @Override
    public io.github.noncontextual.playerecho.brain.core.Need serves() { return io.github.noncontextual.playerecho.brain.core.Need.AVOID; }

    /**
     * 招式物品（hotbar_v2 §2）：已选的做法在动手的那一段（砍、瞄准倒水、瞄准扔珍珠）要用的工具只在背包主区 → 它的选择器。砍：剪刀在背包主区就先取剪刀
     * （剪刀砍网极快，真人一定先剪），否则快捷栏没剪刀也没剑时取剑；倒水：水桶；扔珍珠：珍珠。还没选做法、或在等 / 收水 / 珍珠在飞为 null
     */
    @Override
    public String moveItem(SkillContext c) {
        if (branch == null) return null;
        Snapshot s = c.snap;
        return switch (branch) {
            case CUT -> phase != CUTTING ? null : s.inv.where(ItemIds.SHEARS).pack() ? ItemIds.SHEARS : io.github.noncontextual.playerecho.brain.control.Fetch.need(s, ItemIds.SHEARS, ItemIds.SWORD);
            case WATER -> phase == AIM ? io.github.noncontextual.playerecho.brain.control.Fetch.need(s, ItemIds.WATER_BUCKET) : null;
            case PEARL -> !watchingPearl() ? io.github.noncontextual.playerecho.brain.control.Fetch.need(s, ItemIds.PEARL) : null;
        };
    }

    /** 等待投珠结果时只走维持路径，不占用避险主技能。 */
    @Override
    public boolean feasible(SkillContext c) { return !watchingPearl() && maintains(c); }

    public boolean ready(SkillContext c) { return true; }

    /** 被网困住时在别的需要下照跑（维持类，同改前姿态）：没被选中时照旧「目标在触及内照打不脱困」（D2） */
    @Override
    public boolean maintains(SkillContext c) { return c.snap.web.trapped || phase != NONE; }
    public double suitability(SkillContext c) { return 1; }
    public Range effectiveRange(SkillContext c) { return new Range(0, 0); }
    public boolean countsForNear() { return false; }
    public SkillRun start(SkillContext c) { throw new UnsupportedOperationException("mounted"); }
    public Interruptibility interruptibility(SkillRun r) { return Interruptibility.ANY; }

    /** 推进契约判卡死：这一轮脱网结束，下一 tick 起按当时的候选重选 */
    @Override
    public void forceEnd(io.github.noncontextual.playerecho.brain.core.Snapshot s) {
        endEpisode();
    }

    /** 宿主据此申报 WEB 对手、腿和视角的占用。 */
    public boolean busy() {
        return phase != NONE && !watchingPearl();
    }

    private boolean watchingPearl() {
        return phase == FLIGHT || phase == PEARL_AIM && toss.phase() == UseAtom.Phase.WAIT;
    }

    /** 正在倒 / 收的那一格（最小角）；没在倒水为 null（宿主的准星判定按它算） */
    public Vec3 pouring() {
        return phase == AIM || phase == WAIT || phase == PICKUP ? pourCell : null;
    }

    /** 当前做法（诊断）；没在做为 null */
    public Branch branch() {
        return branch;
    }

    @Override
    public Status tick(SkillRun run, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        WebView w = s.web;
        long now = s.tick;
        lastTick = now;
        if (s.self.hurtTime > 0) lastHurt = now;
        // 已倒下的水照收、已扔出的珍珠照等（不看是否还被困、不看目标在不在触及内）
        if (phase == PICKUP) {
            pickup(run, c, out);
            return Status.RUNNING;
        }
        // 仲裁后再看世界事实。即使已经脱网、进入近战或用完最后一颗，也要先结算这次点击。
        if (phase == PEARL_AIM && toss.phase() == UseAtom.Phase.WAIT) {
            toss.tick(s, run, null, false);
            if (toss.finished() && toss.result().done() || s.self.ownPearls > pearlsBefore
                    || s.self.itemCooldowns.containsKey(ItemIds.PEARL) || ItemIds.PEARL.equals(s.report.consumed)) {
                phase = FLIGHT;
                pearlSeen = false;
                goneAt = Long.MIN_VALUE;
                listener.event(now, "pearl thrown to " + pick.landing());
            } else {
                if (toss.finished() || now - thrownAt >= p.clickGap) failPearl(c, "noThrow");
                return Status.RUNNING;
            }
        }
        if (phase == FLIGHT) {
            flight(c);
            return Status.RUNNING;
        }
        if (!w.trapped) {
            // 右键已点、还没看到水就没网了：水多半已经下去，照样收
            if (phase == AIM && clicked) poured(now, "unconfirmed");
            if (branch != null && phase != AIM && phase != PEARL_AIM) {
                succeed(branch, now);
                if (phase == WAIT) {
                    enterPickup(c);
                    if (phase == PICKUP) pickup(run, c, out);
                    return Status.RUNNING;
                }
            }
            endEpisode();
            return Status.RUNNING;
        }
        if (selfNet.getAsBoolean()) return Status.RUNNING;
        if (!episode) {
            episode = true;
            trapAt = now;
            excluded.clear();
            firstChoice = null;
            int tier = c.habit == null ? 3 : Proficiency.tier(c.habit, "reaction");
            reactUntil = now + p.react[Math.max(0, Math.min(3, tier))];
            listener.event(now, "trapped cut=" + cellText(w.cutCell));
        }
        // 被选为避险的主技能时先脱网（需要层已决定不打）；否则目标在触及内照打不脱困（D2）。眼睛在网里时打不到人（准星永远落在头格那张网上，
        // design/web_play.md §1），照打 = 原地空挥：先脱网
        // 泡在岩浆里同眼睛在网里：先出去，不站在岩浆里照打
        boolean fight = !chosen(c) && fighting.getAsBoolean() && !w.headWeb && !w.lava;
        if (phase == WAIT) {
            // 水已经下去了：只看网冲没冲掉，交战中也不用站住
            waterWait(run, c, out, fight);
            return Status.RUNNING;
        }
        if (fight || now < reactUntil) return Status.RUNNING;
        if (phase == CHORUS) {
            if (!w.trapped || s.tick - chorusStart > 42 || s.inv.slotOf(ItemIds.CHORUS_FRUIT) < 0) {
                endEpisode();
                return Status.RUNNING;
            }
            int slot = s.inv.slotOf(ItemIds.CHORUS_FRUIT);
            boolean eating = s.self.usingItem && ItemIds.CHORUS_FRUIT.equals(s.self.activeItem);
            if (s.self.usingItem && !eating) {
                out.submit(UseAtom.release(run));
            } else {
                out.submit(Intent.of(run).put(Channel.HOTBAR, new io.github.noncontextual.playerecho.brain.core.HotbarSlot(slot))
                        .put(Channel.MOUSE_R, Button.HOLD).put(Channel.MOVE_PLANAR, Move.NONE));
            }
            return Status.RUNNING;
        }
        if (branch == null) {
            if (now < nextChoose || !choose(c)) return Status.RUNNING;
        }
        if (phase == CHORUS) return Status.RUNNING;
        // 选中的做法的工具只在背包主区：等统一前奏取上来（下一 tick 起 Brain 先取物、不跑本技能），这一 tick 不动手
        if (moveItem(c) != null) return Status.RUNNING;
        switch (branch) {
            case CUT -> cut(run, c);
            case WATER -> water(run, c, out);
            case PEARL -> pearlAim(run, c, out);
        }
        return Status.RUNNING;
    }

    // ---------------- 选择 ----------------

    private boolean choose(SkillContext c) {
        Snapshot s = c.snap;
        WebView w = s.web;
        int now = (int) s.tick;
        // 三个做法的工具看整个背包（hotbar_v2 §1）：只在背包主区的，选中做法后由统一前奏（moveItem）取上快捷栏再动手
        boolean shears = s.inv.has(ItemIds.SHEARS);
        boolean[] ok = new boolean[3];
        ok[0] = !excluded.contains(Branch.CUT) && (shears || s.inv.has(ItemIds.SWORD)) && !failed(c, AtomFailMemory.Kind.DIG, w.cutCell, now);
        ok[1] = !excluded.contains(Branch.WATER) && s.inv.has(ItemIds.WATER_BUCKET) && w.waterAllowed && w.waterCell != null && w.waterAim != null
                && !failed(c, AtomFailMemory.Kind.PLACE, w.waterCell, now);
        // 泡在岩浆里、身上没有网：没有可砍的、不倒水，只剩扔珍珠（作者 11-13）；落点往远处找（岩浆池比两格网大）
        boolean lavaOnly = w.lava && w.cutCell == null;
        if (lavaOnly) ok[0] = ok[1] = false;
        plan = null;
        if (!excluded.contains(Branch.PEARL) && PearlPlan.survivable(s) && s.inv.has(ItemIds.PEARL) && !s.self.itemCooldowns.containsKey(ItemIds.PEARL)
                && (c.fails == null || c.fails.worth(AtomFailMemory.Kind.USE, PEARL_KEY, pearlPremise(s), now, Primitives.RETRY_HALF_PEARL, pearlCost(s))))
            plan = PearlPlan.webEscape(s, terrain, lavaOnly ? lavaParams(p.web) : p.web);
        ok[2] = plan != null;
        double[] wt = weights(c);
        if (c.fails != null) wt[2] *= c.fails.odds(AtomFailMemory.Kind.USE, PEARL_KEY, pearlPremise(s), now, Primitives.RETRY_HALF_PEARL);
        // 替代手段不可用或权重为零时，慢拆仍是出路。
        if (w.slowCut && (ok[1] && wt[1] > 0 || ok[2] && wt[2] > 0)) ok[0] = false;
        // 快剪优先，不抽签。
        int k = shears && ok[0] ? 0 : WeightedChoice.pick(wt, ok, c.rng);
        // 常规三法均不可用（或头格被网且无水无珍珠）且快捷栏有未冷却的紫颂果 → 原版完整吃满 32 tick 紫颂果瞬移脱困（VexBot ChorusEscape 的 I5 正版化）
        if ((k < 0 || (w.headWeb && !ok[1] && !ok[2] && !shears))
                && s.inv.slotOf(ItemIds.CHORUS_FRUIT) >= 0 && !s.self.itemCooldowns.containsKey(ItemIds.CHORUS_FRUIT)) {
            phase = CHORUS;
            chorusStart = s.tick;
            listener.event(s.tick, "start CHORUS");
            return true;
        }
        // 岩浆里没有可用的做法（没珍珠 / 冷却 / 刚扔失败 / 找不到落点）：这一阵不算被困，让腿照常往岸上游（Navigator.lavaEscape）
        if (k < 0 && lavaOnly) lavaGiveUpUntil = s.tick + LAVA_RETRY;
        if (k < 0) {
            listener.event(s.tick, String.format(Locale.ROOT, "no choice w=[%.2f %.2f %.2f] ok=[%b %b %b] pearl=%b cooling=%b pearlFailed=%b",
                    wt[0], wt[1], wt[2], ok[0], ok[1], ok[2], s.inv.has(ItemIds.PEARL), s.self.itemCooldowns.containsKey(ItemIds.PEARL),
                    c.fails != null && c.fails.strikes(AtomFailMemory.Kind.USE, PEARL_KEY) > 0));
            nextChoose = s.tick + RECHECK;
            return false;
        }
        start(Branch.values()[k], c, wt, ok);
        return true;
    }

    /** backoff_audit_1207 §6.3 H5；SUITE1207 回归修复 B1（不含背包） */
    static long pearlPremise(Snapshot s) {
        return AtomFailMemory.sig((long) Math.floor(s.self.pos.x()), (long) Math.floor(s.self.pos.y()), (long) Math.floor(s.self.pos.z()),
                s.web.lava ? 1 : 0);
    }

    static double pearlCost(Snapshot s) {
        return AtomFailMemory.cost(s.self.hp / Math.max(1, s.self.maxHp));
    }

    static final int LAVA_RETRY = 100, LAVA_AIM_PATIENCE = 4;
    static final double LAVA_AIM_TOL = 2;
    private long lavaGiveUpUntil = Long.MIN_VALUE;

    /** 岩浆里这一阵扔不了珍珠（宿主据此不把岩浆记成被困，兵照常游） */
    public boolean lavaGaveUp(long tick) {
        return tick < lavaGiveUpUntil;
    }

    /** 岩浆里扔珍珠的落点范围：半径、高差放大到 LAVA_RADIUS / LAVA_DY，偏好距离取半径的一半；其余同脱网 */
    static final double LAVA_RADIUS = 12;
    /** 岩浆湖沿常比液面高 3–5 格（炸坑、下界岩浆海边），高差 3 以内找不到落点时珍珠白白不扔 */
    static final int LAVA_DY = 5;

    static PearlPlan.WebParams lavaParams(PearlPlan.WebParams w) {
        double r = Math.max(w.radius(), LAVA_RADIUS);
        return new PearlPlan.WebParams(r, Math.max(w.dy(), LAVA_DY), Math.max(w.prefer(), r / 2), w.dyPenalty(), w.wallBonus(), w.enemyPenalty(), w.candidates());
    }

    /** 三个做法的权重：每兵习惯 × 情境乘子 × 关键原子档系数 × 共享效用因子（高爆发 / 多敌暴露 / 珍珠稀缺） */
    double[] weights(SkillContext c) {
        HabitView h = c.habit;
        Snapshot s = c.snap;
        double[] wt = {h == null ? p.cut : h.num("webEscape.cut", p.cut), h == null ? p.water : h.num("webEscape.water", p.water),
                h == null ? p.pearl : h.num("webEscape.pearl", p.pearl)};
        if (chasing(s, p.chaseSpeed)) wt[2] *= p.chasePearl;
        if (pressed(s, p.nearEnemy, s.tick - lastHurt <= p.hitWindow)) {
            wt[0] *= p.hitCut;
            wt[1] *= p.hitWater;
            wt[2] *= p.hitPearl;
        }
        wt[0] *= prof(h, "dig");
        wt[1] *= prof(h, "place");
        wt[2] *= prof(h, "pearlThrow");

        // 高爆发（俯冲重锤 / 爆炸物 / 刚爆图腾 / ≤3 心）：大幅压低慢速砍网、抬高快速倒水与瞬移珍珠
        double burst = BurstThreat.level(s);
        if (burst > 0) {
            wt[0] *= Math.max(0.25, 1.0 - 0.65 * burst);
            wt[1] *= 1.0 + 0.35 * burst;
            wt[2] *= 1.0 + 1.40 * burst;
        }
        // 多敌围攻（≥2 名可见敌人）：按砍网暴露窗口的 OpenRisk 压低慢速砍网、抬高珍珠
        int vis = 0;
        for (Snapshot.EnemyView e : s.targets) if (e.visible) vis++;
        if (vis >= 2) {
            double risk = BurstThreat.openRisk(s, 30, 0, Primitives.HURT_TICKS);
            if (risk > 0) {
                wt[0] *= Math.max(0.4, 1.0 - 0.45 * risk);
                wt[2] *= 1.0 + 0.50 * risk;
            }
        }
        // 非高爆发下珍珠极度稀缺（仅剩 1–2 颗）：按边际消耗成本温和抑制，留着保命
        int pearls = s.inv.count(ItemIds.PEARL);
        if (pearls > 0 && pearls <= 2 && burst < 0.5) {
            double cost = ItemValue.consumeCost(ItemIds.PEARL, pearls);
            wt[2] *= Math.max(0.5, 1.0 - 0.08 * Math.max(0, cost - 1.0));
        }
        return wt;
    }

    private double prof(HabitView h, String atom) {
        return h == null ? 1 : p.prof[Math.max(0, Math.min(3, Proficiency.tier(h, atom)))];
    }

    /** 追击中：目标（看得见或记得的）的水平速度在"我 → 它"方向上的分量 &gt; speed（它在远离） */
    static boolean chasing(Snapshot s, double speed) {
        Snapshot.EnemyView t = s.target();
        if (t == null) return false;
        double dx = t.pos.x() - s.self.pos.x(), dz = t.pos.z() - s.self.pos.z(), d = Math.hypot(dx, dz);
        if (d < 1e-6) return false;
        Vec3 v = t.lead();
        return (v.x() * dx + v.z() * dz) / d > speed;
    }

    /** 挨打中：hitsInRow ≥ 1 且最近 hitWindow tick 内挨过打，或看得见的敌人在 near 格内 */
    static boolean pressed(Snapshot s, double near, boolean recentHurt) {
        if (s.self.hitsInRow >= 1 && recentHurt) return true;
        for (Snapshot.EnemyView e : PearlPlan.visibleEnemies(s))
            if (e.visible && Math.hypot(e.pos.x() - s.self.pos.x(), e.pos.z() - s.self.pos.z()) <= near) return true;
        return false;
    }

    private static boolean failed(SkillContext c, AtomFailMemory.Kind kind, Vec3 cell, int now) {
        return c.fails != null && cell != null && c.fails.blocked(kind, key(cell), now);
    }

    static long key(Vec3 cell) {
        return Moves.pack((int) Math.floor(cell.x()), (int) Math.floor(cell.y()), (int) Math.floor(cell.z()));
    }

    private void start(Branch b, SkillContext c, double[] wt, boolean[] ok) {
        Snapshot s = c.snap;
        branch = b;
        branchAt = s.tick;
        chosen[b.ordinal()]++;
        if (firstChoice == null) firstChoice = b;
        listener.event(s.tick, String.format(Locale.ROOT, "choose %s w=[%.2f %.2f %.2f] ok=[%b %b %b] after %d ticks", b, wt[0], wt[1], wt[2], ok[0], ok[1], ok[2],
                s.tick - trapAt));
        switch (b) {
            case CUT -> phase = CUTTING;
            case WATER -> {
                phase = AIM;
                pourCell = s.web.waterCell;
                pourAim = s.web.waterAim;
                bucketsBefore = s.inv.count(ItemIds.WATER_BUCKET);
                place = new PlaceAtom(key(pourCell), p.clickGap * 2 + 2, c.fails, p.failTicks, null, null);
                clicked = false;
            }
            case PEARL -> {
                phase = PEARL_AIM;
                pick = plan;
                toss = UseAtom.toss(ItemIds.PEARL, x -> -x.inv.count(ItemIds.PEARL), p.clickGap, null);
            }
        }
    }

    // ---------------- CUT ----------------

    private void cut(SkillRun run, SkillContext c) {
        if (cutter.cut(run)) return;
        // 砍不动了（单张网超时进了休息、没有砍得动的工具、改地形关着）而人还在网里：这一格写失败记忆，换做法
        Vec3 cell = c.snap.web.cutCell;
        if (c.fails != null && cell != null) c.fails.fail(AtomFailMemory.Kind.DIG, key(cell), (int) c.snap.tick + p.failTicks);
        fail(Branch.CUT, "cutStopped", c.snap.tick);
    }

    // ---------------- WATER ----------------

    private void water(SkillRun run, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        WebView w = s.web;
        long now = s.tick;
        int bucket = s.inv.count(ItemIds.WATER_BUCKET);
        // 桶空了而倒水格没水（准星规则与推断不符，水落在了别处）：水照样可能冲掉网，按已倒处理
        if (clicked && bucket < bucketsBefore && !w.waterPlaced) {
            poured(now, "elsewhere");
            return;
        }
        String sel = selected(s);
        boolean aligned = ItemIds.WATER_BUCKET.equals(sel) && w.waterAimed;
        boolean[] press = {false};
        place.tick(new PlaceAtom.View(w.waterPlaced, bucket > 0, false), (int) now, () -> {
            if (!aligned || now - lastClick < p.clickGap) return false;
            lastClick = now;
            clicked = press[0] = true;
            return true;
        });
        AtomResult r = place.result();
        if (r != null) {
            if (r.done()) {
                poured(now, "placed");
                return;
            }
            // 点了右键水却没出现（PlaceAtom 已写 (PLACE, 倒水格)）/ 没水桶了 / 倒水格本来就有东西
            fail(Branch.WATER, "place " + r, now);
            return;
        }
        if (!clicked && now - branchAt > p.waterAimPatience) {
            // 准星一直对不上倒水格：同一格不再原样重试
            place.fail("notAimed", (int) now);
            fail(Branch.WATER, "notAimed", now);
            return;
        }
        out.submit(Intent.of(run).put(Channel.HOTBAR, ItemIds.WATER_BUCKET).put(Channel.LOOK, Aim.steady(pourAim)).put(Channel.MOUSE_L, Button.RELEASE)
                .put(Channel.MOUSE_R, press[0] ? Button.CLICK : Button.RELEASE));
        still(run, out);
    }

    private void poured(long now, String how) {
        phase = WAIT;
        pouredAt = now;
        poured++;
        listener.event(now, "poured " + how + " at " + cellText(pourCell));
    }

    private void waterWait(SkillRun run, SkillContext c, IntentSink out, boolean fight) {
        long now = c.snap.tick;
        double patience = c.habit == null ? p.patience : c.habit.num("webEscape.patience", p.patience);
        if (now - pouredAt > patience) {
            // 网没冲掉：倒水格写失败记忆，收回水再换做法
            if (c.fails != null) c.fails.fail(AtomFailMemory.Kind.PLACE, key(pourCell), (int) now + p.failTicks);
            fail(Branch.WATER, "webStays", now);
            enterPickup(c);
            return;
        }
        if (fight) return;
        out.submit(Intent.of(run).put(Channel.LOOK, Aim.steady(pourAim)).put(Channel.MOUSE_L, Button.RELEASE).put(Channel.MOUSE_R, Button.RELEASE));
        still(run, out);
    }

    private void enterPickup(SkillContext c) {
        long now = c.snap.tick;
        phase = PICKUP;
        pickupAt = now;
        drain = null;
        if (c.snap.inv.count(ItemIds.WATER_BUCKET) >= bucketsBefore) {
            // 桶没空（右键没倒出水）：没有要收的
            endPickup(c.snap);
            return;
        }
        int tier = c.habit == null ? 3 : Math.max(0, Math.min(3, Proficiency.tier(c.habit, "place")));
        if (p.pickupMiss[tier] > 0 && c.rng.nextDouble() < p.pickupMiss[tier]) {
            lost++;
            listener.event(now, "pickup skipped (tier " + tier + ")");
            endPickup(c.snap);
        }
    }

    private void pickup(SkillRun run, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        WebView w = s.web;
        long now = s.tick;
        if (s.inv.count(ItemIds.WATER_BUCKET) >= bucketsBefore) {
            collected++;
            listener.event(now, "collected after " + (now - pickupAt) + " ticks");
            endPickup(s);
            return;
        }
        if (s.inv.slotOf(ItemIds.BUCKET) < 0 || w.source == null || now - pickupAt > p.pickupPatience) {
            lost++;
            listener.event(now, "bucket lost (bucket " + s.inv.slotOf(ItemIds.BUCKET) + " source " + cellText(w.source) + " after " + (now - pickupAt) + ")");
            endPickup(s);
            return;
        }
        if (drain != null && drain.finished() && !drain.result().done()) drain = null;
        if (drain == null) drain = UseAtom.toss(ItemIds.BUCKET, x -> x.inv.count(ItemIds.WATER_BUCKET), p.clickGap, null);
        boolean aligned = ItemIds.BUCKET.equals(selected(s)) && w.drainAimed;
        Intent it = drain.tick(s, run, () -> ItemIds.BUCKET, aligned);
        if (it == null) it = Intent.of(run).put(Channel.HOTBAR, ItemIds.BUCKET).put(Channel.MOUSE_R, Button.RELEASE);
        out.submit(it.put(Channel.LOOK, Aim.steady(w.source.add(new Vec3(0.5, 0.5, 0.5)))).put(Channel.MOUSE_L, Button.RELEASE));
        still(run, out);
    }

    private void endPickup(Snapshot s) {
        phase = NONE;
        drain = null;
        // 网还在（倒水失败）：下一 tick 在剩下的做法里重选；网没了：这次被困结束
        if (s.web.trapped && branch == null) return;
        endEpisode();
    }

    // ---------------- PEARL ----------------

    private void pearlAim(SkillRun run, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        long now = s.tick;
        // 岩浆里人在上下浮、落点又远：瞄准多给时间、容差放宽（实测 20 tick、3° 时瞄不上，notAimed）
        boolean lavaAim = s.web.lava && s.web.cutCell == null;
        double tol = lavaAim ? p.aimTol * LAVA_AIM_TOL : p.aimTol;
        if (now - branchAt > (lavaAim ? p.pearlAimPatience * LAVA_AIM_PATIENCE : p.pearlAimPatience)) {
            failPearl(c, "notAimed");
            return;
        }
        double yawErr = Math.abs(Angles.wrapWithOffset(s.self.yaw - pick.yaw())), pitchErr = Math.abs(s.self.pitch - pick.pitch());
        boolean exact = yawErr <= tol && pitchErr <= tol;
        boolean aligned = ItemIds.PEARL.equals(selected(s)) && (exact || !lavaAim && yawErr <= 3 * p.aimTol && pitchErr <= 3 * p.aimTol && PearlPlan.webLandingNow(s, terrain));
        if (!PearlPlan.survivable(s)) {
            fail(Branch.PEARL, "lethal", now);
            return;
        }
        Intent it = toss.tick(s, run, () -> ItemIds.PEARL, aligned);
        if (it == null) {
            // 前提没了（冷却、没珍珠）：落到别的做法，不记失败
            fail(Branch.PEARL, "premise " + toss.result(), now);
            return;
        }
        Vec3 look = s.self.eye.add(Ballistics.direction(pick.yaw(), pick.pitch()).scale(8));
        out.submit(it.put(Channel.LOOK, Aim.steady(look)).put(Channel.MOUSE_L, Button.RELEASE));
        still(run, out);
        if (aligned) {
            thrownAt = now;
            thrownFrom = s.self.pos;
            pearlsBefore = s.self.ownPearls;
        }
    }

    private void flight(SkillContext c) {
        Snapshot s = c.snap;
        long now = s.tick;
        if (s.self.pos.sub(thrownFrom).horizontalLength() >= PearlPlan.WEB_MIN_MOVE) {
            if (!s.web.trapped) {
                succeed(Branch.PEARL, now);
                endEpisode();
            } else failPearl(c, "landedInWeb");
            return;
        }
        // 自己那颗珍珠看得见：在飞过、现在没了而人没动（落进了虚空、被别的东西清掉、撞到了不传送的地方）→ 不等 flight，当场换做法（design/web_play.md §2）。
        // 传送与珍珠消失同一 tick 发生，宽限 GONE_GRACE tick 再判
        if (s.self.ownPearls > pearlsBefore) {
            pearlSeen = true;
            goneAt = Long.MIN_VALUE;
        } else if (pearlSeen) {
            if (goneAt == Long.MIN_VALUE) goneAt = now;
            if (now - goneAt >= GONE_GRACE) {
                failPearl(c, "pearlGone");
                return;
            }
        }
        if (now - thrownAt > p.flight) failPearl(c, "noArrival");
    }

    private void failPearl(SkillContext c, String why) {
        if (c.fails != null) c.fails.record(AtomFailMemory.Kind.USE, PEARL_KEY, pearlPremise(c.snap), (int) c.snap.tick);
        fail(Branch.PEARL, why, c.snap.tick);
        if (!c.snap.web.trapped) endEpisode();
    }

    // ---------------- 共用 ----------------

    private void succeed(Branch b, long now) {
        done[b.ordinal()]++;
        listener.event(now, "done " + b + " after " + (now - trapAt) + " ticks");
    }

    private void fail(Branch b, String why, long now) {
        failed[b.ordinal()]++;
        excluded.add(b);
        listener.event(now, "failed " + b + " " + why);
        branch = null;
        phase = NONE;
        nextChoose = Long.MIN_VALUE / 2;
    }

    private void endEpisode() {
        episode = false;
        branch = null;
        phase = NONE;
        excluded.clear();
        place = null;
        drain = null;
        toss = null;
        pick = plan = null;
        nextChoose = Long.MIN_VALUE / 2;
    }

    private static String selected(Snapshot s) {
        int k = s.inv.selected;
        return k >= 0 && k < 9 ? s.inv.hotbarItems[k] : null;
    }

    /** 倒水、收水、扔珍珠时站住（真人倒水时不走） */
    private static void still(SkillRun run, IntentSink out) {
        out.submit(Intent.of(run).put(Channel.MOVE_PLANAR, Move.NONE).put(Channel.JUMP, false).put(Channel.SPRINT, false).put(Channel.SNEAK, false));
    }

    private static String cellText(Vec3 c) {
        return c == null ? "-" : (int) c.x() + "," + (int) c.y() + "," + (int) c.z();
    }
}
