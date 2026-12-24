package io.github.noncontextual.playerecho.brain.core;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiPredicate;
import java.util.function.Supplier;

/**
 * 情境表执行器（brain_v3_target v3.1 §2.3，v3_contracts §1.2）：每兵一份。表 = situations.json tags.rows（表序 = 位号），
 * 每行 = 具名谓词 + 进入 / 退出线（滞回）+ 注意延迟（每兵，按 tier.reaction，不抽签）。结果是一个标签位集，写进 Snapshot.tags；
 * 需要层经 SituationTags.eval 读同一份。
 */
public final class Situations {
    /** 具名谓词：只读快照（事实层与目标层结论）与本兵的线；布尔谓词成立取 1、不成立取 0 */
    @FunctionalInterface
    public interface Fn {
        double value(Snapshot s, SituationTags.Context c);
    }

    /** 注意延迟（tick）：按本兵 tier.reaction 在 median0（档 0）与 median3（档 3）之间几何插值（有一端为 0 时线性）；没有习惯按档 2 */
    public record Notice(double median0, double median3) {
        public static final Notice NOW = new Notice(0, 0);

        public int ticks(HabitNumbers h) {
            if (median0 <= 0 && median3 <= 0) return 0;
            double tier = Math.max(0, Math.min(3, h == null ? 2 : h.required("tier.reaction")));
            double m = median0 > 0 && median3 > 0 ? median0 * Math.pow(median3 / median0, tier / 3) : median0 + (median3 - median0) * tier / 3;
            return (int) Math.max(0, Math.round(m));
        }
    }

    /** 表的一行：hold = 保持（tick，注意到之后谓词不再成立也再算这么多 tick；0 = 当 tick 消失）；source = 目录出处（只作说明） */
    public record Row(String id, String fn, double enter, double exit, Notice notice, int hold, String source) {}

    private static volatile Inputs inputs;

    /** 谓词表（situations.json 的 fn 只能取这里的名字） */
    static final Map<String, Fn> FNS = new HashMap<>();

    static {
        // 带滞回（v3.1 §2.3）：进了残血要回到离开线才退出，与旧六类 HEAL 同一条滞回（s.hpLow）；11-05 晚 AC-C6-16 [need-u]：进食被打断后开吃线被战中漂移压低，无滞回标签掉了再没回来
        fn("lowHealth", (s, c) -> s.hpLow || s.self.hp < c.healEnter());
        // 带滞回（fix-designs D2，同 lowHealth 的写法）：进了逃逸线要回到 retreatHp.exit 才退出（旧六类 ESCAPE 的 lowE，s.escapeLow）；
        // 改前无滞回，生命在逃逸线上下抖时避险 / 回血的前提一 tick 一翻
        fn("lowHp", (s, c) -> s.escapeLow || s.self.hp + s.self.absorption < c.escapeHp());
        // SPAR10
        FNS.put("maceHealthGap", (s, c) -> {
            if (s.target() == null || !s.target().knownMace || !Double.isFinite(c.healEnter())
                    || FNS.get("lowHealth").value(s, c) > 0 || FNS.get("lowHp").value(s, c) > 0) return 0;
            double missing = Math.max(0, s.self.maxHp - s.self.hp) / Math.max(1, s.self.maxHp);
            return missing * c.healEnter() / Math.max(1, c.healEnter() + s.self.absorption);
        });
        fn("comboed", (s, c) -> s.self.hitsInRow >= c.comboHits());
        fn("hasTarget", (s, c) -> hasTarget(s));
        fn("targetVisible", (s, c) -> s.target() != null && s.target().visible);
        fn("targetInReach", (s, c) -> s.target() != null && s.target().inReach);
        // 对手在进攻（作者 11-06 傍晚暴击流偏向的一半）：当前目标最近 TARGET_ATTACKING tick 内打中过我；受击来源是兵自己感到的（宿主 struckBy），别的攻击者不算
        fn("targetAttacking", (s, c) -> s.target() != null && s.targetHitAgo <= SituationTags.TARGET_ATTACKING);
        fn("lethalFall", (s, c) -> lethalFall(s));
        fn("lethalFallSolvable", (s, c) -> lethalFall(s) && carrierSolvable(s));
        fn("commandMove", (s, c) -> s.commandMove);
        // 补给：本次扫描找到盒子与落点（ShulkerProbe 每 20 tick 扫一次，扫描之间为空）或在办的盒已在手 / 已放下 / 界面开着（prepared 缺省为真，不用）；续药：隐身余量低于线且身上有药
        fn("supplyDue", (s, c) -> s.restock.working || s.restock.clearing || !s.restock.sources.isEmpty() || s.restock.boxReady || s.restock.ownedBox || s.restock.menuOwned || s.restock.mapSite != null
                || s.self.invisibilityTicks < c.invisRefresh() && s.inv.hasInvisibility());
        FNS.put("buffLow", (s, c) -> buffRemaining(s));
        // v3.1 §2.3（M1-b）：原 usingItem 拆开——eating 只算主手进食 / 喝药在读条（举盾、拉弓、拉弩不算），blocking = 举着盾
        fn("eating", (s, c) -> s.self.usingItem && s.self.activeConsumable);
        fn("blocking", (s, c) -> s.self.usingItem && ItemIds.SHIELD.equals(s.self.activeItem));
        fn("airborne", (s, c) -> !s.self.onGround && !s.self.inWater && !s.self.climbing && !s.self.vehicle);
        fn("gliding", (s, c) -> s.self.gliding);
        // N3 §2.5：只看局面，有没有珍珠 / 鞘翅 / 风弹由避险的可行性管；护甲只看身上的，有没有经验瓶由修甲的可行性管
        fn("enemyNear", (s, c) -> SituationTags.enemyNear(s));
        fn("armorLow", (s, c) -> SituationTags.armorLow(s));
        FNS.put("trapped", (s, c) -> s.web.trapped ? 4 : s.walledSides);
        fn("leaderLeftWorld", (s, c) -> s.leaderElsewhere);
        // v3_contracts §7：跟随视距圈 / 牵引区本 tick 挡掉过外线外的敌人或自己在圈 / 区外；只在换需要那一 tick 由 need_transitions 读（归队原因 outOfScope），无权重
        fn("outOfScope", (s, c) -> s.outOfScope);
        // fix-designs B3：只自卫回程中（出界 / 首领去了别的维度开的那一段归队，ReturnCommitment.defending；自身状态可作情境）。need_transitions 的 deny 行读它：回程中补给不许插队
        fn("returnDefending", (s, c) -> s.ret.defending());
        // M5-S, AC-PICKUP-COMMANDED-1
        fn("wantedItemNearby", (s, c) -> FNS.get("supplyDue").value(s, c) <= 0.5
                && inputs.pickupWanted().test(s, s.commandMove || hasTarget(s)));
        for (Situation x : Situation.values()) if (x != Situation.IDLE) fn("situation:" + x.name(), (s, c) -> s.situation == x);
        fn("hpBand", (s, c) -> s.hpLow);
        // fix-designs C3：敌压 = 残血（lowHp，同一谓词含滞回）或被连击，且看得见的敌人在近处（enemyNear）。敌压逃生（门表事实 ESCAPE_SIT、
        // 空中逃生 AirEscape.needed）读它：避险被致死下落等别的前提撑起时不算（致死下落归载体车道 Descend）
        fn("pressed", (s, c) -> (FNS.get("lowHp").value(s, c) > 0.5 || FNS.get("comboed").value(s, c) > 0.5) && SituationTags.enemyNear(s));
    }

    private static void fn(String id, BiPredicate<Snapshot, SituationTags.Context> p) {
        FNS.put(id, (s, c) -> p.test(s, c) ? 1 : 0);
    }

    private static double buffRemaining(Snapshot s) {
        double remaining = s.inv.hasInvisibility() ? s.self.invisibilityTicks : Double.POSITIVE_INFINITY;
        var buff = s.buff;
        if (buff.has(s.inv, Snapshot.BuffView.FIRE_RES)) remaining = Math.min(remaining, buff.fireResTicks);
        if (buff.has(s.inv, Snapshot.BuffView.STRENGTH)) remaining = Math.min(remaining, buff.strengthTicks);
        if (buff.has(s.inv, Snapshot.BuffView.SWIFTNESS)) remaining = Math.min(remaining, buff.speedTicks);
        if (buff.has(s.inv, Snapshot.BuffView.TURTLE)) remaining = Math.min(remaining, buff.resistanceTicks);
        return Double.isFinite(remaining) ? remaining : -1;
    }

    private record Inputs(Supplier<List<Row>> source, BiPredicate<Snapshot, Boolean> pickupWanted) {}

    public static void wire(Supplier<List<Row>> source, BiPredicate<Snapshot, Boolean> pickupWanted) {
        inputs = new Inputs(source, pickupWanted);
    }

    private static final class Table {
        static final List<Row> ROWS = inputs.source().get();
        static final Fn[] ROW_FN = new Fn[ROWS.size()];
        static final Map<String, Integer> INDEX = new HashMap<>();

        static {
            for (int i = 0; i < ROWS.size(); i++) {
                ROW_FN[i] = FNS.get(ROWS.get(i).fn());
                INDEX.put(ROWS.get(i).id(), i);
            }
        }
    }

    public static List<Row> rows() {
        return Table.ROWS;
    }

    public static boolean knowsPredicate(String name) {
        return FNS.containsKey(name);
    }

    /** situations.json 的 id → 位号；没有这一行为 -1 */
    public static int id(String tag) {
        Integer i = Table.INDEX.get(tag);
        return i == null ? -1 : i;
    }

    /** 不带滞回与注意延迟的原始谓词（SituationTags.TABLE 的 test） */
    static boolean raw(int i, Snapshot s, SituationTags.Context c) {
        return Table.ROW_FN[i].value(s, c) > rows().get(i).enter();
    }

    /**
     * hasTarget 只读目标层（v3.1 §2.2）；宿主没填目标层（单测手搭的快照：targetFacts 仍是缺省的 NONE 实例）时退回快照里的目标。
     * 只自卫放行的贴身攻击者不算（v3_contracts §7 第 4 条）：还手由执行命令的指令技能做，需要不切到打
     */
    static boolean hasTarget(Snapshot s) {
        // 只自卫 = 正在往某处赶（出界回去 / 首领去别的维度往门走 / 被甩在圈外追首领 / 首领下线或死了回最后见到的地方），
        // 贴身攻击者只还手、不算交战目标，需要仍是执行命令（作者 11-05 夜逐条裁定，v3_contracts §7）
        return s.targetFacts != TargetFacts.NONE ? s.targetFacts.id() >= 0 && !s.targetFacts.defendOnly() : s.target() != null;
    }

    static boolean lethalFall(Snapshot s) {
        return s.descend.voidFall || s.descend.glideVoid || s.descend.falling && s.descend.fallDamage >= s.self.hp + s.self.absorption;
    }

    /**
     * 载体车道有一种自救用得上（v3.1 §2.3 lethalFallPredicted 区分可救 / 无解）：各做法的物品与时间窗口同 Descend.rescueUsable 一份（FallRescue，R1126 A3），
     * 不看档位、熟练度与做法参数；滑翔中按鞘翅还能用算
     */
    public static boolean carrierSolvable(Snapshot s) {
        if (s.self.gliding) return s.descend.elytraUsable;
        return FallRescue.any(s);
    }

    // ---------------- 每兵状态 ----------------

    /** 本实例的表（发布的行；单测可给自己的行）与同序的谓词 */
    private final List<Row> rows;
    private final Fn[] fns;
    /** 滞回后成立的行；注意到的行（= 输出） */
    private long latched, noticed;
    private final long[] since;
    /** 最近一次注意到（输出里有）的 tick：保持（Row.hold）从这里算 */
    private final long[] seen;
    private final int[] delay;
    private final double[] values;
    private HabitNumbers habits, delayFor;
    private boolean delays;

    public Situations() {
        this(rows());
    }

    public Situations(List<Row> rows) {
        this.rows = rows;
        fns = new Fn[rows.size()];
        for (int i = 0; i < fns.length; i++) fns[i] = FNS.get(rows.get(i).fn());
        since = new long[fns.length];
        seen = new long[fns.length];
        java.util.Arrays.fill(seen, Long.MIN_VALUE / 2);
        delay = new int[fns.length];
        values = new double[fns.length];
    }

    /** 宿主每 tick 绑本兵习惯（注意延迟按它算）；没绑时注意延迟按档 2 */
    public void bind(HabitNumbers h) {
        habits = h;
    }

    public HabitNumbers habits() {
        return habits;
    }

    /** 本 tick 的标签（写进 s.tags 并返回）；同一 tick 重求只按新事实更新滞回，注意延迟按 tick 差算 */
    public long eval(Snapshot s, SituationTags.Context c, HabitNumbers h, long tick) {
        if (!delays || h != delayFor) {
            for (int i = 0; i < delay.length; i++) delay[i] = rows.get(i).notice().ticks(h);
            delayFor = h;
            delays = true;
        }
        long out = 0;
        for (int i = 0; i < fns.length; i++) {
            Row r = rows.get(i);
            long bit = 1L << i;
            double v = fns[i].value(s, c);
            boolean was = (latched & bit) != 0, on = was ? v > r.exit() : v > r.enter();
            if (on && !was) since[i] = tick;
            latched = on ? latched | bit : latched & ~bit;
            if (on && tick - since[i] >= delay[i]) {
                out |= bit;
                seen[i] = tick;
                values[i] = v;
            } else if (r.hold() > 0 && tick - seen[i] <= r.hold()) out |= bit;   // 没设保持的情境谓词一不成立就消失（同 tick 重求也一样）
        }
        noticed = out;
        s.tags = out;
        return out;
    }

    double[] values() {
        return values;
    }

    public boolean has(String tag) {
        for (int i = 0; i < fns.length; i++) if (rows.get(i).id().equals(tag)) return (noticed & 1L << i) != 0;
        return false;
    }
}
