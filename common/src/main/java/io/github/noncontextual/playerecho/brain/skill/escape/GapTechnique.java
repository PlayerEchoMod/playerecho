package io.github.noncontextual.playerecho.brain.skill.escape;

import io.github.noncontextual.playerecho.brain.core.HealingFood;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.AtomFailMemory;
import io.github.noncontextual.playerecho.brain.core.Need;
import io.github.noncontextual.playerecho.brain.core.SituationTags;
import io.github.noncontextual.playerecho.brain.control.route.Primitives;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.skill.Skill;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.Status;
import io.github.noncontextual.playerecho.brain.skill.melee.OpeningHit;
import io.github.noncontextual.playerecho.brain.skill.style.NeedValue;
import io.github.noncontextual.playerecho.brain.skill.style.Opening;

/**
 * 拉开的做法（v3_contracts §6 M5-A，brain_v3_target §9）：服务避险，也是回血的「拉开再吃」（brain_model §5）。被选中才做（Skill.chosen），
 * 做完回报：成功歇 DONE_REST tick 再进候选（交回需要层，回血仍在时下一次选择自然选到吃），失败按前提签名记进失败记忆（AtomFailMemory LEGS，backoff_audit_1207 §6.3 H2）。
 * 可行性只看手段；被网困住时都不可行（只剩脱网，v3.1 §6 (e)）；服务回血时另要有直接回血手段（金苹果 / 喷溅治疗药，C5），服务避险时另要直接回血手段或近处有自己人（D1）。
 * 回血下比直接回血（吃 / 喷 / 修）高一层兜底：有空档时只吃
 */
public abstract class GapTechnique implements Skill {
    interface Launch {
        boolean launching();
        boolean launched();
    }

    Launch launch() { return null; }
    /** 拉开手段开始后到脱离触及的预计 tick 数。 */
    public static final double WIND_EXPOSURE = 4, FLIGHT_EXPOSURE = io.github.noncontextual.playerecho.brain.skill.style.Displacement.FLIGHT_EXPOSURE, WEB_EXPOSURE = 6, PEARL_EXPOSURE = 20, KNOCK_EXPOSURE = 12, WALK_EXPOSURE = io.github.noncontextual.playerecho.brain.skill.style.Displacement.WALK_EXPOSURE;
    /** 做完一次后多久再进候选（tick）：这段里需要层按新局面重选 */
    static final int DONE_REST = 10;

    /** 从开始到拉出对手触及的 tick（这段里照挨打）与耗的道具（UTIL1211 第 3 步之三，避险按期望血量差） */
    private final double exposure;
    private final String item;
    private long againAt = Long.MIN_VALUE / 2;
    private int successes, failures;
    private boolean active;
    private Opening.Timeline timeline;

    protected GapTechnique(double exposure, String item) {
        this.exposure = exposure;
        this.item = item;
    }

    @Override
    public Need serves() {
        return Need.AVOID;
    }

    @Override
    public boolean servesNeed(Need n) {
        return n == Need.AVOID || n == Need.HEAL;
    }

    /** 避险与回血下各做法与直接回血同一层，按期望血量差比（value；UTIL1211 第 3 步之三 / 之四） */
    @Override
    public int fallback(Need n) {
        return 0;
    }

    /** 本位移手段在当前局面下的物理参数（暴露 tick、预计净拉开距离、耗材）；子类可按地形覆写 */
    protected io.github.noncontextual.playerecho.brain.skill.style.Displacement displacement(Snapshot s) {
        return new io.github.noncontextual.playerecho.brain.skill.style.Displacement(exposure, io.github.noncontextual.playerecho.brain.skill.style.Displacement.SAFE_GAP, item);
    }

    /** 回血下 = 拉开再吃，其余（避险、防连击时的打）= 拉开；补给不在这一口径 */
    protected io.github.noncontextual.playerecho.brain.skill.style.Displacement movement(SkillContext c) {
        return displacement(c.snap);
    }

    @Override
    public double value(SkillContext c) {
        return c.snap.need == Need.SUPPLY ? Double.NaN : assess(c, c.snap.need);
    }

    protected double assess(SkillContext c, Need need) {
        return movement(c).value(c, need);
    }

    /** 拉开之后的净值；不比留着挨打剩的血多为 NaN */
    final double relief(SkillContext c) {
        double act = assess(c, Need.AVOID);
        return act > NeedValue.retreat(c, null, Need.AVOID) ? act : Double.NaN;
    }

    protected final Opening opening(Snapshot s, Snapshot.EnemyView t, Need need) {
        if (need != Need.HEAL || !healMeans(s)) return new Opening(s, t, need);
        if (timeline == null) timeline = new Opening.Timeline();
        return new Opening(s, t, need, timeline);
    }

    protected final double strike(SkillContext c, Need need, OpeningHit hit, Snapshot.EnemyView t, boolean sprint, int patience) {
        if (t == null || !t.visible) return movement(c).value(c, need);
        var plan = opening(c.snap, t, need);
        var bid = hit != null && hit.choose(c, t, sprint, patience) ? plan.strike(c.habit, hit) : plan.walk(c.habit);
        return NeedValue.retreat(c, bid, need);
    }

    /** 手段：道具在、冷却好、落点 / 几何成立（不看要不要上） */
    protected abstract boolean means(SkillContext c);

    boolean immediate(SkillContext c) {
        return servesNeed(Need.AVOID) && feasible(c) && moveItem(c) == null;
    }

    public static double windShare(io.github.noncontextual.playerecho.brain.data.HabitView h, boolean lunge) {
        double portion = Math.clamp(h.num("escape.windLunge", 0), 0, 1);
        return Math.max(0, h.required("windJump.escapeUse")) * (lunge ? portion : 1 - portion)
                * (1 - io.github.noncontextual.playerecho.brain.skill.MaceKit.flightShare(h));
    }

    /** 这一次正在做（在做的照样算可行：候选集据此留着它）；宿主开始时 started、结束时 done / dropped */
    protected boolean running() {
        return active;
    }

    /** 宿主开始了这一次 */
    protected void started() {
        active = true;
    }

    /** 被放下（换了主技能、门控挂起、卡死）：不算成功也不记失败 */
    protected void dropped() {
        active = false;
    }

    @Override
    public boolean feasible(SkillContext c) {
        if (running()) return true;
        return rested(c) && means(c);
    }

    /** 没被网困住、成功后的歇息已过、失败记忆（前提签名）允许再试 */
    protected boolean rested(SkillContext c) {
        if (c.snap.web.trapped || c.snap.tick < againAt) return false;
        return c.fails == null || c.fails.worth(AtomFailMemory.Kind.LEGS, key(), premise(c.snap), (int) c.snap.tick, Primitives.RETRY_HALF_LEGS,
                AtomFailMemory.cost(c.snap.self.hp / Math.max(1, c.snap.self.maxHp)));
    }

    /**
     * 为需要 n 可行（C5）：服务回血时还要有直接回血手段（healMeans）——拉开再吃，拉开了也得有东西吃 / 喷，否则回血此路不通，需要层落到别的需要。
     * 服务避险时拉开之后要有事可做（sword_092 D1）：有直接回血手段，或 8 格内有看得见、活着的自己人接手（host.mateNear）；都没有时避险此路不通，
     * 需要层落到交战。在做的照样算可行（续做）
     */
    @Override
    public boolean feasible(SkillContext c, Need n) {
        if (!feasible(c)) return false;
        if (running()) return true;
        if (n == Need.HEAL) return HealingFood.healPays(c.snap) || !c.snap.buff.healInFlight && c.snap.buff.hasHealing(c.snap.inv);
        return n != Need.AVOID || healMeans(c.snap) || c.snap.host.mateNear;
    }

    /** 补给安全距离（MovementPolicy.supplySafeRange）内最近的威胁：看得见的敌人或当前目标；没有为 null。为补给拉开的做法共用 */
    public static Snapshot.EnemyView supplyThreat(Snapshot s) {
        Snapshot.EnemyView t = s.target(), near = null;
        double safe = io.github.noncontextual.playerecho.brain.core.MovementPolicy.supplySafeRange();
        for (Snapshot.EnemyView e : s.targets)
            if (e.located() && e.dist <= safe && (near == null || e.dist < near.dist)) near = e;
        return near;
    }

    /** 直接回血手段（C5、sword_092 D1）：身上有金苹果或喷溅治疗药 */
    public static boolean healMeans(Snapshot s) {
        return s.inv.has(ItemIds.HEAL) || s.inv.has(ItemIds.HEAL_ENCHANTED) || s.buff.hasHealing(s.inv);
    }

    @Override
    public boolean ready(SkillContext c) {
        return feasible(c);
    }

    @Override
    public long feasibleAgainAt(SkillContext c) {
        return againAt > c.snap.tick ? againAt : -1;
    }

    /** backoff_audit_1207 §6.3 H2 */
    static long premise(Snapshot s) {
        Snapshot.EnemyView t = s.target();
        return AtomFailMemory.sig(t == null ? -1 : t.id, t == null ? -1 : (long) Math.floor(t.dist / 2), (long) Math.floor(s.self.pos.x()),
                (long) Math.floor(s.self.pos.y()), (long) Math.floor(s.self.pos.z()), (long) Math.floor(s.self.hp / 4));
    }

    protected int rest(SkillContext c) {
        return DONE_REST;
    }

    /** 这一次做完了：成功歇一会儿，失败记失败记忆 */
    protected void done(Status st, SkillContext c) {
        active = false;
        long now = c.snap.tick;
        if (st == Status.FAILURE) {
            failures++;
            if (c.fails != null) c.fails.record(AtomFailMemory.Kind.LEGS, key(), premise(c.snap), (int) now);
        } else {
            successes++;
            againAt = now + rest(c);
        }
    }

    /** 成功 / 失败次数（GameTest、日志） */
    public int successes() {
        return successes;
    }

    public int failures() {
        return failures;
    }

    long key() {
        return ("gap:" + id()).hashCode();
    }

    /** 标签位（situations.json 的 id；表里没有为 0） */
    static long bit(String tag) {
        int i = SituationTags.index(tag);
        return i < 0 ? 0 : 1L << i;
    }
}
