package io.github.noncontextual.playerecho.brain.skill.escape;

import io.github.noncontextual.playerecho.brain.control.BucketReturn;
import io.github.noncontextual.playerecho.brain.control.BucketUse;
import io.github.noncontextual.playerecho.brain.core.Angles;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.control.nav.Moves;
import io.github.noncontextual.playerecho.brain.core.Aim;
import io.github.noncontextual.playerecho.brain.control.route.Primitives;
import io.github.noncontextual.playerecho.brain.core.AtomFailMemory;
import io.github.noncontextual.playerecho.brain.core.AtomResult;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.Button;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.Fluid;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentOwner;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Move;
import io.github.noncontextual.playerecho.brain.core.PlaceAtom;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.ItemUse;
import io.github.noncontextual.playerecho.brain.core.ShotReceipt;
import io.github.noncontextual.playerecho.brain.core.UseAtom;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.core.WebView;
import io.github.noncontextual.playerecho.brain.core.WaterFlow;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.skill.Proficiency;
import io.github.noncontextual.playerecho.brain.skill.Skill;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;
import com.google.gson.JsonObject;

import static io.github.noncontextual.playerecho.brain.data.JsonReq.centre;
import static io.github.noncontextual.playerecho.brain.data.JsonReq.integer;
import static io.github.noncontextual.playerecho.brain.data.JsonReq.num;

import java.util.Locale;
import java.util.function.BooleanSupplier;

/**
 * 被网困住时的脱网做法（vexbot_reference §2.4 规格草案，作者 11-04「水桶浇蜘蛛网以及珍珠逃逸也是策略」）：替换原 WebCut 挂载（ESCAPE band、POSTURE 角色）。
 * <ul>
 * <li>选择（design/web_play.md §1.7）：候选只看物理前提——CUT（剑 / 剪刀，砍一张不超过 maxBreakTicks）、WATER（水桶、水不蒸发、有倒水格）、
 *   PEARL（有珍珠、传送不致死、PearlPlan 给得出网外落点；冷却记进耗时）、CHORUS（紫颂果不在冷却）。每个算效用 U = p ×（V + D ×（H − T）+ L_stay − L）− C，
 *   在 U &gt; walkOut 的里取最高的，近似平手按习惯抽；都不够不交意图，交回寻路的脱困。砍网、倒水的过程中每 reconsider tick 按剩余时间重算，别的做法高出
 *   switchMargin 就换。失败过的做法、回到上一颗珍珠出网的那片网，只降成功率，不排除。</li>
 * <li>CUT：沿用 Navigator.cutWeb（宿主经 legacy 段跑，头格先、单张网超时休息）；它不砍了而人还在网里 = 失败，写 (DIG, 这一格)。</li>
 * <li>WATER：选水桶 + 转头到倒水点（同一捆）→ 准星会把水放进倒水格时右键（PlaceAtom，倒水格出现水 = 放下）→ 等网消失（效果 1，耐心 = 习惯
 *   webEscape.patience）→ 换空桶对准水源右键收水（ItemUse，水桶数恢复 = 效果 2）。网没冲掉写 (PLACE, 倒水格)；没收到的记进 BucketReturn，不挡后面的事。
 *   倒水、收水期间不走不跳。</li>
 * <li>PEARL：PearlPlan.webOuts 里效用最高的扔法（WebEscapeValue）的落点（半径 5、高差 ±2、可站、不是网 / 岩浆、背离墙加分），选珍珠 + 转头 → 视角到位右键（ItemUse THROW，
 *   ShotReceipt.PEARL）→ 位置跳出原地且不在网里 = 成功；落点还是网、flight tick 没到、没扔出去都写 (USE, 珍珠)。逃命珍珠不等顶点。</li>
 * <li>目标在触及内照打（网里出手只受准星射线限制）：这时不开始、不推进任何做法；已倒下的水照收、已扔出的珍珠照等。头格是网时不照打
 *   （眼睛在网的轮廓里，准星永远是这张网，design/web_play.md §1），先脱网。</li>
 * </ul>
 */
public final class WebEscape implements Skill {
    public enum Branch { CUT, WATER, PEARL, CHORUS }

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
    /** 出手前此刻弹道的传送位置离评过的那个多远以内照扔（格） */
    private static final double CLICK_SLACK = 1.0;
    /** 自己那颗珍珠没了之后等几 tick 看人有没有被传送 */
    static final int GONE_GRACE = 2;

    /**
     * skills/webEscape.json：habit 中心（习惯没抽到时用）、情境判据、效用的各项（design/web_play.md §1.7）、各档反应 / 漏收、倒水 / 珍珠的时限、失败记忆到期
     */
    public record Params(double cut, double water, double pearl, double patience,
                         double chaseSpeed, double nearEnemy, int hitWindow,
                         double value, double walkOut, int horizon, int retryHalf, int reconsider, double switchMargin, double sprint,
                         double stuck, double hit, double chase, double death,
                         int cutOverhead, int[] react, double[] pickupMiss,
                         int clickGap, int waterAimPatience, int pickupPatience, int waterEscape, int pickupTicks,
                         PearlPlan.WebParams web, double aimTol, int pearlAimPatience, int flight, double land, int pearlAim,
                         int chorusEat, double chorusP, double chorusCost, int failTicks) implements PearlPlan.ThrowTiming {
        /** skills/webEscape.json；缺键抛（AG1128 R6 S-T9：数值只在 JSON） */
        public static Params of(JsonObject o) {
            double[] miss = new double[4];
            int[] react = new int[4];
            for (int i = 0; i < 4; i++) {
                react[i] = integer(o, "tiers." + i + ".react");
                miss[i] = num(o, "tiers." + i + ".pickupMiss");
            }
            PearlPlan.WebParams web = new PearlPlan.WebParams(num(o, "pearl.radius"), integer(o, "pearl.dy"), num(o, "pearl.prefer"),
                    num(o, "pearl.dyPenalty"), num(o, "pearl.wallBonus"), num(o, "pearl.enemyPenalty"), integer(o, "pearl.candidates"));
            return new Params(centre(o, "habits.cut"), centre(o, "habits.water"), centre(o, "habits.pearl"), centre(o, "habits.patience"),
                    num(o, "situation.chaseSpeed"), num(o, "situation.nearEnemy"), integer(o, "situation.hitWindow"),
                    num(o, "utility.value"), num(o, "utility.walkOut"), integer(o, "utility.horizon"), integer(o, "utility.retryHalf"),
                    integer(o, "utility.reconsider"), num(o, "utility.switchMargin"), num(o, "utility.sprint"),
                    num(o, "danger.stuck"), num(o, "danger.hit"), num(o, "danger.chase"), num(o, "danger.death"),
                    integer(o, "cut.overheadTicks"), react, miss, integer(o, "water.clickGap"), integer(o, "water.aimPatience"), integer(o, "water.pickupPatience"),
                    integer(o, "water.escapeTicks"), integer(o, "water.pickupTicks"), web, num(o, "pearl.aimTol"), integer(o, "pearl.aimPatience"),
                    integer(o, "pearl.flight"), num(o, "pearl.land"), integer(o, "pearl.aimTicks"),
                    integer(o, "chorus.eatTicks"), num(o, "chorus.p"), num(o, "chorus.cost"), integer(o, "failTicks"));
        }
    }

    private final Cutter cutter;
    private final BooleanSupplier fighting;
    private final PearlPlan.Terrain terrain;
    private final Params p;
    /** 各做法习惯在人群里的中心 */
    private final double[] centres;
    private final Listener listener;

    /** 诊断 / GameTest 计数（下标 = Branch.ordinal）：选中、见效（网没了）、失败；倒下的桶数、收回的、丢的 */
    public final int[] chosen = new int[4], done = new int[4], failed = new int[4];
    public int poured, collected, lost;
    private java.util.function.Predicate<Snapshot> selfNet = s -> false;

    public void selfNet(java.util.function.Predicate<Snapshot> active) { selfNet = active; }

    private BucketReturn waters;

    public void water(BucketReturn open) { waters = open; }

    public boolean protectedNet(Snapshot s) {
        return s != null && s.web.feetWeb && !s.web.lava && selfNet.test(s);
    }

    /** 这次（或上一次）被困第一个选中的做法；被困开始时清空（GameTest 统计各做法的分布） */
    public Branch firstChoice;

    private Branch branch;
    private long chorusStart;
    /** 这次被困里各做法失败的次数与最近一次失败的 tick（成功率按 WebEscapeValue.retry 打折、随时间回升） */
    private final int[] strikes = new int[4];
    private final long[] failAt = new long[4];
    private int phase = NONE;
    private boolean deferredPickup;
    private boolean episode;
    /** 这次被困粘住的网离上一颗珍珠出网的那格不超过 1 格（路又穿回同一片网） */
    private boolean loopBack;
    /** 上一次靠珍珠出网时粘住的那格；没有为 null */
    private Vec3 pearlFrom, pearlCell;
    /** 这次被困里开始过几次做法（越多越难再开始、再换，design/web_play.md §1.7）；推进契约读的进度计数 */
    private int starts;
    private long step;
    /** 珍珠候选扔法：同一格、同血量、同珍珠数、reconsider tick 以内不重枚举 */
    private java.util.List<PearlPlan.WebOut> outs = java.util.List.of();
    private long outsKey = Long.MIN_VALUE, outsAt;
    /** 上次评分时的血量与爆炸物数：等珍珠冷却时这两样变了才每 tick 重算 */
    private double scoredHp;
    private int scoredBlasts;
    /** 这一口紫颂果从哪个 tick 开始吃（没在吃为 MIN） */
    private long eatFrom = Long.MIN_VALUE;
    private long lastTick = Long.MIN_VALUE / 2, trapAt, reactUntil, branchAt, nextChoose = Long.MIN_VALUE / 2, lastHurt = Long.MIN_VALUE / 2,
            reconsidered = Long.MIN_VALUE / 2;
    // WATER
    private Vec3 pourCell, pourAim;
    private PlaceAtom place;
    private BucketUse.Scoop drain;
    private int bucketsBefore, flowTicks;
    private boolean clicked;
    private long lastClick = Long.MIN_VALUE / 2, pouredAt, pickupAt;
    // PEARL
    private PearlPlan.Pick plan, pick;
    private PearlPlan.WebOut planOut, pickOut;
    private ItemUse toss;
    private long pearlReadyAt, thrownAt, goneAt = Long.MIN_VALUE;
    private Vec3 thrownFrom;
    /** 扔出去的那颗珍珠看见过在飞（ownPearls ≥ 1） */
    private boolean pearlSeen;
    private int pearlsBefore;

    public WebEscape(Cutter cutter, BooleanSupplier fighting, PearlPlan.Terrain terrain, Params params, Listener listener) {
        this.cutter = cutter;
        this.fighting = fighting;
        this.terrain = terrain;
        this.p = java.util.Objects.requireNonNull(params, "params");
        centres = new double[]{p.cut, p.water, p.pearl, 1};
        this.listener = listener == null ? Listener.NONE : listener;
    }

    public String id() { return "webEscape"; }
    /** 脱网是避险的做法（v3.1 §3「网 + 残血」、§6 (e)，v3_contracts §6 M5-A）：网 + 残血 + 敌人贴身时先脱网，不选「拉开再吃」 */
    @Override
    public io.github.noncontextual.playerecho.brain.core.Need serves() { return io.github.noncontextual.playerecho.brain.core.Need.AVOID; }

    /**
     * 招式物品（hotbar_v2 §2）：已选的做法在动手的那一段（砍、瞄准倒水、瞄准扔珍珠）要用的工具只在背包主区 → 它的选择器。砍：剪刀在背包主区就先取剪刀
     * （剪刀砍网极快，真人一定先剪），否则快捷栏没剪刀也没剑时取剑；倒水：水桶；扔珍珠：珍珠。还没选做法、或在等 / 收水 / 珍珠在飞为 null
     */
    @Override
    public String moveItem(SkillContext c) {
        if (branch == null || protectedNet(c.snap)) return null;
        Snapshot s = c.snap;
        return switch (branch) {
            case CUT -> phase != CUTTING ? null : s.inv.where(ItemIds.SHEARS).pack() ? ItemIds.SHEARS : io.github.noncontextual.playerecho.brain.control.Fetch.need(s, ItemIds.SHEARS, ItemIds.SWORD);
            case WATER -> phase == AIM ? io.github.noncontextual.playerecho.brain.control.Fetch.need(s, ItemIds.WATER_BUCKET) : null;
            case PEARL -> !watchingPearl() ? io.github.noncontextual.playerecho.brain.control.Fetch.need(s, ItemIds.PEARL) : null;
            case CHORUS -> phase == CHORUS ? io.github.noncontextual.playerecho.brain.control.Fetch.need(s, ItemIds.CHORUS_FRUIT) : null;
        };
    }

    /** 等待投珠结果时只走维持路径，不占用避险主技能。 */
    @Override
    public boolean feasible(SkillContext c) { return !watchingPearl() && !protectedNet(c.snap) && (phase != NONE || c.snap.web.trapped); }

    public boolean ready(SkillContext c) { return true; }

    /** 被网困住时在别的需要下照跑（维持类，同改前姿态）：没被选中时照旧「目标在触及内照打不脱困」（D2） */
    @Override
    public boolean maintains(SkillContext c) { return phase != NONE || c.snap.web.trapped && !protectedNet(c.snap); }
    public SkillRun start(SkillContext c) { throw new UnsupportedOperationException("mounted"); }
    /** 推进契约判卡死：这一轮脱网结束，下一 tick 起按当时的候选重选 */
    @Override
    public void forceEnd(io.github.noncontextual.playerecho.brain.core.Snapshot s) {
        if (phase == WAIT || phase == PICKUP) leaveWater(s);
        endEpisode();
    }

    /** 这桶水自己不收了：记进 BucketReturn，手空下来、还够得着时再收 */
    private void leaveWater(Snapshot s) {
        lost++;
        if (waters != null) waters.owe(s, Fluid.WATER, s.web.source != null ? s.web.source : pourCell);
    }

    /** 宿主据此申报 WEB 对手、腿和视角的占用。 */
    public boolean busy() {
        return phase != NONE && !watchingPearl() && !(phase == PICKUP && deferredPickup);
    }

    private boolean watchingPearl() {
        return phase == FLIGHT || phase == PEARL_AIM && toss.phase() == ItemUse.Phase.WAIT;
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
            deferredPickup = protectedNet(s);
            pickup(run, c, out);
            return Status.RUNNING;
        }
        // 仲裁后再看世界事实。即使已经脱网、进入近战或用完最后一颗，也要先结算这次点击。
        if (phase == PEARL_AIM && toss.phase() == ItemUse.Phase.WAIT) {
            toss.tick(s, run, null, false);
            if (!toss.finished()) return Status.RUNNING;
            if (toss.result().done()) {
                phase = FLIGHT;
                step++;
                pearlSeen = false;
                goneAt = Long.MIN_VALUE;
                listener.event(now, "pearl thrown to " + pick.landing());
            } else {
                if ("denied".equals(toss.result().reason())) {
                    branch = null;
                    phase = NONE;
                    nextChoose = now;
                } else failPearl(c, toss.result().reason());
                return Status.RUNNING;
            }
        }
        if (phase == FLIGHT) {
            flight(c);
            return Status.RUNNING;
        }
        if (!w.trapped) {
            // 右键已点、还没看到水就没网了：水多半已经下去，照样收
            if (phase == AIM && clicked && s.inv.count(ItemIds.WATER_BUCKET) < bucketsBefore) poured(now, "consumed");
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
        if (protectedNet(s)) {
            if (phase == AIM && clicked && s.inv.count(ItemIds.WATER_BUCKET) < bucketsBefore)
                poured(now, "covered");
            if (phase == WAIT) enterPickup(c);
            else if (episode) endEpisode();
            return Status.RUNNING;
        }
        if (!episode) {
            episode = true;
            trapAt = now;
            java.util.Arrays.fill(strikes, 0);
            loopBack = pearlFrom != null && w.cutCell != null && near(w.cutCell, pearlFrom);
            if (!loopBack) pearlFrom = null;
            firstChoice = null;
            int tier = c.habit == null ? 3 : Proficiency.tier(c.habit, "reaction");
            reactUntil = now + p.react[Math.max(0, Math.min(3, tier))];
            listener.event(now, "trapped cut=" + cellText(w.cutCell));
        }
        // 被选为避险的主技能时先脱网（需要层已决定不打）；否则目标在触及内照打不脱困（D2）。眼睛在网里时打不到人（准星永远落在头格那张网上，
        // design/web_play.md §1），照打 = 原地空挥：先脱网
        // 泡在岩浆里同眼睛在网里：先出去，不站在岩浆里照打
        boolean eating = s.self.usingItem && ItemIds.CHORUS_FRUIT.equals(s.self.activeItem);
        eatFrom = phase == CHORUS && eating ? (eatFrom == Long.MIN_VALUE ? now : eatFrom) : Long.MIN_VALUE;
        if (phase == CHORUS && (now - chorusStart > p.chorusEat + 10 || !s.inv.has(ItemIds.CHORUS_FRUIT))) fail(Branch.CHORUS, "timeout", now);
        boolean fight = !chosen(c) && fighting.getAsBoolean() && !w.headWeb && !w.lava;
        if (fight || now < reactUntil) {
            // 水已经下去了：只看网冲没冲掉，交战中也不用站住；换做法只在这一 tick 就能动手时换
            if (phase == WAIT) waterWait(run, c, out, true);
            return Status.RUNNING;
        }
        boolean cooling = phase == PEARL_AIM && s.self.itemCooldowns.containsKey(ItemIds.PEARL)
                && (s.self.hp + s.self.absorption != scoredHp || s.blast.list.size() != scoredBlasts);
        // 右键已点、水还没看见：这一下的结果没出来之前不换
        if (branch != null && !(phase == AIM && clicked) && (cooling || now - reconsidered >= p.reconsider)) reconsider(c);
        if (phase == WAIT) {
            waterWait(run, c, out, false);
            return Status.RUNNING;
        }
        if (phase == CHORUS) {
            int slot = s.inv.slotOf(ItemIds.CHORUS_FRUIT);
            if (slot < 0) return Status.RUNNING;
            if (s.self.usingItem && !eating) {
                out.submit(UseAtom.release(run));
            } else {
                out.submit(UseAtom.hold(run).select(slot).put(Channel.MOVE_PLANAR, Move.NONE));
            }
            return Status.RUNNING;
        }
        if (branch == null) {
            if (now < nextChoose || !choose(c)) return Status.RUNNING;
        }
        if (branch == null || phase == CHORUS) return Status.RUNNING;
        // 选中的做法的工具只在背包主区：等统一前奏取上来（下一 tick 起 Brain 先取物、不跑本技能），这一 tick 不动手
        if (moveItem(c) != null) return Status.RUNNING;
        switch (branch) {
            case CUT -> cut(run, c);
            case WATER -> water(run, c, out);
            case PEARL -> pearlAim(run, c, out);
            case CHORUS -> {}
        }
        return Status.RUNNING;
    }

    // ---------------- 选择 ----------------

    private boolean choose(SkillContext c) {
        Snapshot s = c.snap;
        boolean lavaOnly = s.web.lava && s.web.cutCell == null;
        var quote = score(c, lavaOnly);
        double[] u = quote.u();
        int k = WebEscapeValue.decide(c, p, quote, habits(c), centres, -1, starts);
        if (k < 0) {
            // 岩浆里没有值得做的（没珍珠 / 冷却 / 找不到落点 / 不划算）：这一阵不算被困，让腿照常往岸上游（Navigator.lavaEscape）
            if (lavaOnly) lavaGiveUpUntil = s.tick + LAVA_RETRY;
            listener.event(s.tick, "no choice U=" + text(u) + " alternative=" + quote.alternative() + " tick=" + s.tick);
            nextChoose = s.tick + (quote.alternative() > p.walkOut ? 1 : RECHECK);
            return false;
        }
        start(Branch.values()[k], c, u);
        return true;
    }

    /** 做的过程中重算（design/web_play.md §1.7）：同初选一个比较，当前做法按剩余时间算；换了就在这一 tick 开始新做法，跌到不如交给寻路就停 */
    private void reconsider(SkillContext c) {
        Snapshot s = c.snap;
        long now = s.tick;
        reconsidered = now;
        Branch cur = branch;
        boolean lavaOnly = s.web.lava && s.web.cutCell == null;
        var quote = score(c, lavaOnly);
        double[] u = quote.u();
        int k = WebEscapeValue.decide(c, p, quote, habits(c), centres, cur.ordinal(), starts);
        // 水已倒下：停手省不下什么（水照样冲网），只有换成别的做法才走
        if (k == cur.ordinal() || k < 0 && phase == WAIT) {
            if (cur == Branch.PEARL && planOut != null) {
                pickOut = planOut;
                pick = plan;
            }
            return;
        }
        listener.event(now, "reconsider " + cur + " -> " + (k < 0 ? "none" : Branch.values()[k]) + " U=" + text(u));
        if (phase == WAIT) leaveWater(s);
        branch = null;
        phase = NONE;
        if (k < 0) {
            if (lavaOnly) lavaGiveUpUntil = now + LAVA_RETRY;
            nextChoose = now + (quote.alternative() > p.walkOut ? 1 : RECHECK);
            return;
        }
        start(Branch.values()[k], c, u);
    }

    /** 各做法此刻的效用（WebEscapeValue）；顺带定下珍珠用哪个扔法 */
    WebEscapeValue.Out score(SkillContext c, boolean lavaOnly) {
        Snapshot s = c.snap;
        long now = s.tick;
        long key = pearlPremise(s) * 31 + (lavaOnly ? 1 : 0);
        key = key * 131 + (long) Math.floor(s.self.hp + s.self.absorption);
        key = key * 131 + s.inv.count(ItemIds.PEARL);
        if (key != outsKey || now - outsAt >= p.reconsider) {
            outsKey = key;
            outsAt = now;
            outs = !PearlPlan.survivable(s) || !s.inv.has(ItemIds.PEARL) ? java.util.List.of()
                    : PearlPlan.webOuts(s, terrain, lavaOnly ? lavaParams(p.web) : p.web);
        }
        scoredHp = s.self.hp + s.self.absorption;
        scoredBlasts = s.blast.list.size();
        int cur = branch == null ? -1 : branch.ordinal();
        long elapsed = branch == null ? 0 : now - branchAt;
        double waterLeft = phase == WAIT ? Math.max(1, flowTicks - (now - pouredAt)) + p.pickupTicks : flowTicks;
        double chorusLeft = p.chorusEat - (eatFrom == Long.MIN_VALUE ? 0 : now - eatFrom);
        double[] odds = new double[4];
        for (int i = 0; i < 4; i++) odds[i] = WebEscapeValue.retry(strikes[i], now - failAt[i], p.retryHalf);
        odds[2] = c.fails == null ? 1 : c.fails.odds(AtomFailMemory.Kind.USE, PEARL_KEY, pearlPremise(s), (int) now, Primitives.RETRY_HALF_PEARL);
        WebEscapeValue.Out o = WebEscapeValue.score(c, p, terrain, new WebEscapeValue.In(odds, loopBack, cur, elapsed, waterLeft, chorusLeft, phase == WAIT,
                pressed(s, p.nearEnemy, now - lastHurt <= p.hitWindow), chasing(s, p.chaseSpeed), outs), lavaOnly);
        planOut = o.pearl();
        plan = planOut == null ? null : planOut.pick();
        return o;
    }

    /** 每兵习惯；紫颂果没有习惯键，按 1 */
    double[] habits(SkillContext c) {
        HabitView h = c.habit;
        return h == null ? centres : new double[]{h.num("webEscape.cut", p.cut), h.num("webEscape.water", p.water), h.num("webEscape.pearl", p.pearl), 1};
    }

    private static boolean near(Vec3 a, Vec3 b) {
        return Math.abs(Math.floor(a.x()) - Math.floor(b.x())) <= 1 && Math.abs(Math.floor(a.y()) - Math.floor(b.y())) <= 1
                && Math.abs(Math.floor(a.z()) - Math.floor(b.z())) <= 1;
    }

    private static String text(double[] u) {
        StringBuilder b = new StringBuilder("[");
        for (double x : u) b.append(b.length() > 1 ? " " : "").append(x == Double.NEGATIVE_INFINITY ? "-" : String.format(Locale.ROOT, "%.2f", x));
        return b.append(']').toString();
    }

    /** backoff_audit_1207 §6.3 H5；SUITE1207 回归修复 B1（不含背包） */
    static long pearlPremise(Snapshot s) {
        return AtomFailMemory.sig((long) Math.floor(s.self.pos.x()), (long) Math.floor(s.self.pos.y()), (long) Math.floor(s.self.pos.z()),
                s.web.lava ? 1 : 0);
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
        for (Snapshot.EnemyView e : PearlPlan.knownEnemies(s))
            if (e.visible && Math.hypot(e.pos.x() - s.self.pos.x(), e.pos.z() - s.self.pos.z()) <= near) return true;
        return false;
    }

    static long key(Vec3 cell) {
        return Moves.pack((int) Math.floor(cell.x()), (int) Math.floor(cell.y()), (int) Math.floor(cell.z()));
    }

    private void start(Branch b, SkillContext c, double[] u) {
        Snapshot s = c.snap;
        branch = b;
        branchAt = s.tick;
        reconsidered = s.tick;
        starts++;
        chosen[b.ordinal()]++;
        if (firstChoice == null) firstChoice = b;
        listener.event(s.tick, "choose " + b + " U=" + text(u) + " after " + (s.tick - trapAt) + " ticks");
        switch (b) {
            case CUT -> phase = CUTTING;
            case WATER -> {
                phase = AIM;
                flowTicks = WebEscapeValue.flow(s.web);
                pourCell = s.web.waterCell;
                pourAim = s.web.waterAim;
                bucketsBefore = s.inv.count(ItemIds.WATER_BUCKET);
                place = new PlaceAtom(key(pourCell), p.clickGap * 2 + 2, c.fails, p.failTicks, null, null);
                clicked = false;
            }
            case PEARL -> {
                phase = PEARL_AIM;
                pick = plan;
                pickOut = planOut;
                pearlReadyAt = s.tick + s.self.cooldownTicks(ItemIds.PEARL);
                toss = ItemUse.toss(ShotReceipt.PEARL, p.clickGap);
                pearlCell = s.web.cutCell;
            }
            case CHORUS -> {
                phase = CHORUS;
                chorusStart = s.tick;
                eatFrom = Long.MIN_VALUE;
            }
        }
    }

    // ---------------- CUT ----------------

    private void cut(SkillRun run, SkillContext c) {
        if (cutter.cut(run)) {
            step++;
            return;
        }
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
        boolean aligned = BucketUse.held(s, ItemIds.WATER_BUCKET) && w.waterAimed;
        boolean[] press = {false};
        place.tick(new PlaceAtom.View(clicked && bucket < bucketsBefore && w.waterPlaced, bucket > 0, false), (int) now, () -> {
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
        out.submit(BucketUse.pour(run, pourAim, press[0]));
        still(run, out);
    }

    private void poured(long now, String how) {
        step++;
        phase = WAIT;
        pouredAt = now;
        poured++;
        listener.event(now, "poured " + how + " at " + cellText(pourCell) + " flow=" + flowTicks + " tick=" + now);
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
        deferredPickup = protectedNet(c.snap);
        pickupAt = now;
        drain = null;
        if (c.snap.inv.count(ItemIds.WATER_BUCKET) >= bucketsBefore) {
            // 桶没空（右键没倒出水）：没有要收的
            endPickup(c.snap);
            return;
        }
        int tier = c.habit == null ? 3 : Math.max(0, Math.min(3, Proficiency.tier(c.habit, "place")));
        if (p.pickupMiss[tier] > 0 && c.rng.nextDouble() < p.pickupMiss[tier]) {
            leaveWater(c.snap);
            listener.event(now, "pickup skipped (tier " + tier + ")");
            endPickup(c.snap);
        }
    }

    private void pickup(SkillRun run, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        WebView w = s.web;
        long now = s.tick;
        if (drain != null && drain.received(s, run)) {
            step++;
            collected++;
            listener.event(now, "collected after " + (now - pickupAt) + " ticks");
            endPickup(s);
            return;
        }
        if (s.inv.slotOf(ItemIds.BUCKET) < 0 || w.source == null || now - pickupAt > p.pickupPatience) {
            leaveWater(s);
            listener.event(now, "bucket lost (bucket " + s.inv.slotOf(ItemIds.BUCKET) + " source " + cellText(w.source) + " after " + (now - pickupAt) + ")");
            endPickup(s);
            return;
        }
        if (deferredPickup) return;
        if (drain == null) drain = new BucketUse.Scoop(p.clickGap);
        out.submit(drain.aim(s, run, WaterFlow.centre(w.source), w.drainAimed));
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
        if (now - pearlReadyAt > (lavaAim ? p.pearlAimPatience * LAVA_AIM_PATIENCE : p.pearlAimPatience)) {
            failPearl(c, "notAimed");
            return;
        }
        if (s.self.itemCooldowns.containsKey(ItemIds.PEARL)) {
            out.submit(Intent.of(run).put(Channel.HOTBAR, ItemIds.PEARL).put(Channel.LOOK, Aim.steady(s.self.eye.add(Ballistics.direction(pick.yaw(), pick.pitch()).scale(8))))
                    .put(Channel.MOUSE_L, Button.RELEASE).put(Channel.MOUSE_R, Button.RELEASE));
            still(run, out);
            return;
        }
        double yawErr = Math.abs(Angles.wrapWithOffset(s.self.yaw - pick.yaw())), pitchErr = Math.abs(s.self.pitch - pick.pitch());
        boolean exact = yawErr <= tol && pitchErr <= tol;
        // 出手前按此刻的朝向再推一次弹道：落点与效用评过的那个传送位置差太远（转头没到位、路上多了墙）就不扔，下一 tick 重算
        PearlPlan.Impact now1 = ItemIds.PEARL.equals(selected(s)) && (exact || !lavaAim && yawErr <= 3 * p.aimTol && pitchErr <= 3 * p.aimTol)
                ? PearlPlan.webLandingNow(s, terrain) : null;
        boolean aligned = now1 != null && (pickOut == null || now1.teleport().sub(pickOut.teleport()).horizontalLength() <= CLICK_SLACK);
        if (now1 == null && exact && ItemIds.PEARL.equals(selected(s))) reconsidered = Long.MIN_VALUE / 2;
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
                pearlFrom = pearlCell;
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
        step++;
        done[b.ordinal()]++;
        listener.event(now, "done " + b + " after " + (now - trapAt) + " ticks at " + now);
    }

    private void fail(Branch b, String why, long now) {
        failed[b.ordinal()]++;
        strikes[b.ordinal()]++;
        failAt[b.ordinal()] = now;
        listener.event(now, "failed " + b + " " + why);
        branch = null;
        phase = NONE;
        nextChoose = Long.MIN_VALUE / 2;
    }

    /** 正在瞄的那个扔法（测试核对传送位置） */
    PearlPlan.WebOut aimed() {
        return pickOut;
    }

    /** 推进契约的 STEP（SkillClaims）：砍网的每一 tick、倒下水、扔出珍珠、收回水、脱网；开始 / 换 / 放弃做法、切快捷栏不算 */
    @Override
    public long progress() {
        return step;
    }

    /** 没被选中、也不在维持时 Brain 不调 tick：离网的清理在这里做，否则下次被困还带着这次的失败次数 */
    @Override
    public void skipped(SkillContext c) {
        if (episode && phase == NONE && !c.snap.web.trapped) endEpisode();
    }

    private void endEpisode() {
        episode = loopBack = false;
        starts = 0;
        outsKey = Long.MIN_VALUE;
        eatFrom = Long.MIN_VALUE;
        branch = null;
        phase = NONE;
        java.util.Arrays.fill(strikes, 0);
        place = null;
        drain = null;
        toss = null;
        pick = plan = null;
        planOut = pickOut = null;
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
