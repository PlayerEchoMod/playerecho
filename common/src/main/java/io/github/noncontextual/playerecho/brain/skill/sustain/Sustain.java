package io.github.noncontextual.playerecho.brain.skill.sustain;

import io.github.noncontextual.playerecho.brain.skill.style.Composition;
import io.github.noncontextual.playerecho.brain.core.HealingFood;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Selector;
import io.github.noncontextual.playerecho.brain.core.Situation;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Purpose;
import io.github.noncontextual.playerecho.brain.skill.Skill;
import io.github.noncontextual.playerecho.brain.skill.web.MealCover;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;


/**
 * 情境层的 LOW 分支与进食槽（docs/SKILLS.md §6.1、§6.3、§4.7 Eat），挂成常驻技能。
 * （同旧 heal() / feed() 返回 true）。每 tick：
 * 1. 在按住的 Eat 先 tick：还在吃就到此为止；结束了（吃完 / 放下 / 外部中止 / 卡死）就清掉。
 * 2. 重新决定（决策点 E1；还没按住的 Eat 每 tick 重新确认，同旧代码每 tick 从头判断）：被需要层 + 候选集选为回血的主技能（v3_contracts §6 M5-A，
 *    Snapshot.primary；不再自己按情境 HEAL / ESCAPE 判）→ eat:heal（不再要空档，UTIL1211：贴脸吃的代价在候选集的期望血量差）；否则习惯 topUp 的兵满血、吸收 0、有目标 → eat:buff
 *    （附魔金苹果补吸收，AC-PA-2②）；否则 eat:feed。后两样按 Eat.worth 打分，不划算就不吃；都不成立 = lowFallback，本 tick 交给近战段（ENGAGE）。
 * 3. 放下（EatInterrupt）的那一 tick 不再开吃：松右键先生效。进食卡死记失败记忆，半衰期 select.failCooldown（legacy 0），前提 = 食物在快捷栏的格号（backoff_audit_1207 §6.7 a9）。
 */
public final class Sustain implements Skill {
    /** 拟人统计（HumanStats）：开吃、结束、按住的每 tick、HEAL 段进出 */
    public interface Listener {
        void started(Purpose p, float health, double dist);

        void ended(Purpose p, Eat.Outcome o, float health, int left, int k, double dist);

        void held(boolean moved);

        /** 每 tick：本 tick 是否 HEAL，及 health、吸收、快捷栏金苹果数（两种合计；统计按它自己记的进出与期间血量审计） */
        void heal(boolean inHeal, float health, float absorption, int apples);

        /** 每个跑过的 tick 结束时在吃（拟人统计 healTicks，A3：原在旧近战段里数） */
        default void activeTick() {}
    }

    public static final Listener SILENT = new Listener() {
        @Override
        public void started(Purpose p, float health, double dist) {}

        @Override
        public void ended(Purpose p, Eat.Outcome o, float health, int left, int k, double dist) {}

        @Override
        public void held(boolean moved) {}

        @Override
        public void heal(boolean inHeal, float health, float absorption, int apples) {}
    };

    private static final String HEAL_KEY = "eat:heal", FEED_KEY = "eat:feed", BUFF_KEY = "eat:buff";

    private MealCover cover;

    private java.util.function.BooleanSupplier webDefence = () -> false;

    public void cover(MealCover cover, java.util.function.BooleanSupplier webDefence) {
        this.cover = cover;
        this.webDefence = webDefence;
    }

    public boolean selfNet(Snapshot s) {
        return cover != null && active(s.tick) && cover.protects(s);
    }

    private final Eat eat;
    private final Selector cooldowns = new Selector();
    private final Listener listener;
    private SkillRun run;
    private Purpose quoted;
    private long quotedAt = Long.MIN_VALUE;
    /** 连续几口回血没按上（卡死），吃上一口（按住 / 吃完 / 被打断）清零；到 HEAL_STUCK_STREAK 起卡死冷却有下限（11-07 B3） */
    private int healStuck;
    private SkillContext ctx;
    private boolean active;
    private long lastTick = Long.MIN_VALUE / 2;

    public Sustain(Listener listener) {
        this(listener, null);
    }

    /** grid：给 Eat 的后退方向用的只读网格（first_principles_1104 D1）；null = 直线远离 */
    public Sustain(Listener listener, java.util.function.Supplier<io.github.noncontextual.playerecho.brain.control.nav.BlockGrid> grid) {
        this(listener, grid, () -> false);
    }

    /** walking：宿主按 {@link #walkEat} 判的边走边吃（这一 tick 吃的时候不跑 EatMove） */
    public Sustain(Listener listener, java.util.function.Supplier<io.github.noncontextual.playerecho.brain.control.nav.BlockGrid> grid, java.util.function.BooleanSupplier walking) {
        this.listener = listener;
        this.eat = new Eat(grid, walking);
    }

    private static final java.util.Set<Resource> HANDS = java.util.Set.of(Resource.HANDS);

    @Override public java.util.Set<Resource> requested(java.util.Set<Resource> declared, Snapshot s) {
        return s != null && s.steeringOnly ? HANDS : declared;
    }

    @Override
    public java.util.Set<Resource> held(java.util.Set<Resource> declared, Snapshot s) {
        return eat.walking() || s != null && s.steeringOnly ? HANDS : declared;
    }

    public static boolean walkEat(boolean travelling, Snapshot s) {
        return travelling && s.targetFacts.id() < 0;
    }

    @Override
    public String id() {
        return "sustain";
    }

    /** 回血需要的候选（v3_contracts §6 M5-A）：吃金苹果是直接回血的做法；与喷治疗、拉开再吃同一层，按期望血量差比（UTIL1211 第 3 步之四） */
    @Override
    public io.github.noncontextual.playerecho.brain.core.Need serves() {
        return io.github.noncontextual.playerecho.brain.core.Need.HEAL;
    }

    /**
     * 可行性（只看手段，不看要不要上）：在为回血吃，或此刻能为回血开吃（有回血物不在冷却、没在换副手）。有没有空档不再是门：
     * 贴脸吃的代价（吃的 32 tick 里挨的）在 value 里，与拉开再吃 / 喷治疗比（UTIL1211 第 3 步之四）
     */
    @Override
    public boolean feasible(SkillContext c) {
        // 在为回血吃：真在吃，或身上还有此刻能吃上的回血物（11-07 B3：改前进行中即可行，什么都吃不上也压着打 / 避险，兵站在 HEAL 里不动）
        if (run != null && run.purpose == Purpose.HEAL) return c.snap.self.usingItem || HealingFood.healPays(c.snap) && healMeans(c);
        // 做法能产生效果才可行：血满着吃不出回血（同喷治疗 hp < maxHp）；否则「护甲快坏、满血」的回血里吃苹果会挤掉修甲（11-05 夜 AC-N3-4：需要是回血，修甲从没被选中）
        return HealingFood.healPays(c.snap) && ready(c, Purpose.HEAL);
    }

    @Override public boolean handsFeasible(SkillContext c) {
        return run != null || feasible(c) || maintenance(c, Purpose.BUFF) || maintenance(c, Purpose.FEED);
    }

    @Override public boolean holdsSelection(SkillContext c) {
        return run != null && run.step >= Eat.CONFIRM && active(c.snap.tick);
    }

    @Override public void registerActions(SkillContext c) {
        Composition.add(c, this, Composition.SEPARATION | Composition.HANDS | Composition.HEALTH, null, (ctx, w) -> {
            double wait = delay(ctx, Purpose.HEAL, w.time());
            if (wait >= 0 && (wait == 0 || !w.live())) Composition.meal(ctx, w, wait);
        }, ignored -> quote(c, Purpose.HEAL));
        registerFood(c, Purpose.FEED, HealingFood.Kind.FOOD);
        registerFood(c, Purpose.BUFF, HealingFood.Kind.ENCHANTED_APPLE);
    }

    private void registerFood(SkillContext c, Purpose p, HealingFood.Kind kind) {
        Composition.add(c, this, Composition.HANDS, s -> s.steeringOnly, (ctx, w) -> {
            if (wanted(ctx, p)) Composition.consume(ctx, w, Eat.selector(ctx, p), kind);
        }, ignored -> quote(c, p));
    }

    private void quote(SkillContext c, Purpose p) {
        quotedAt = c.snap.tick;
        quoted = p;
    }

    @Override
    public double value(SkillContext c) {
        double direct = io.github.noncontextual.playerecho.brain.skill.style.NeedValue.eatHere(c.snap);
        return run == null && cover != null && !c.snap.steeringOnly ? direct + cover.benefit(c) : direct;
    }

    @Override
    public boolean ready(SkillContext c) {
        return feasible(c);
    }

    @Override
    public SkillRun start(SkillContext c) {
        throw new UnsupportedOperationException("Sustain is mounted, not started");
    }

    /** 本 tick 进食接管（近战段不跑） */
    public boolean active() {
        return active;
    }

    /**
     * 同上，但只认上一 / 这一 tick 真跑过的结果：宿主的门把 Sustain 关掉的 tick（锤兵在空中）不调 tick，active 停在关门前的值；
     * 拿旧值挡主技能会让锤兵被打飞期间谁都不出手（0.8.3 第 5 步 ac_p2_escape_combo：拿着苹果、近战和逃生都不跑一整段残血）
     */
    public boolean active(long now) {
        return active && now - lastTick <= 1;
    }

    public boolean healing(long now) {
        return active(now) && run != null && run.purpose == Purpose.HEAL;
    }

    /**
     * 进食是承诺锁（brain_model §2）：开吃后吃完为止，需要从"回血"切走（血回上来）也不让 N2 门控半途跳过——跳过会松右键、白吃半口
     * （门控默认开后 fix_eat_enchanted / fix_eat_weapon 红，11-05 bisect 020342ad）
     */
    @Override
    public boolean ownsCarrier(io.github.noncontextual.playerecho.brain.skill.SkillContext c) {
        return run != null;
    }

    /**
     * 饿了吃（eat:feed 门控成立）是维持类：跟随 / 待机也吃，不等"回血"需要（门控开后 fix_eat_weapon 永远不开吃，11-05）。
     * 满血补吸收（习惯 topUp 的附魔金苹果，AC-PA-2②）同是维持类：N3 §2.1 起进食只服务回血，交战中补吸收靠这里放行
     */
    @Override
    public boolean maintains(io.github.noncontextual.playerecho.brain.skill.SkillContext c) {
        Snapshot s = c.snap;
        if (run == null && !chosen(c) && (s.handAssigned() || s.steeringOnly)) return false;
        return maintenance(c, Purpose.FEED) || maintenance(c, Purpose.BUFF);
    }

    /**
     * 承诺锁（N3 §2.2）：在吃时 = 习惯 commit.eat（进食没有档键，熟练度系数 1）× 进度系数，开吃时一半、吃过一半起满。没在吃为 0
     */
    /** 剩余进入打断线以内的承诺：大于任何需要权重之差 */
    static final double FINISH_LOCK = io.github.noncontextual.playerecho.brain.core.Commitment.EAT_FINISH;

    @Override
    public double commitment(io.github.noncontextual.playerecho.brain.skill.SkillContext c) {
        if (run == null || run.purpose == Purpose.HEAL
                && !io.github.noncontextual.playerecho.brain.skill.style.NeedValue.finishHeal(c.snap, false)) return 0;
        return io.github.noncontextual.playerecho.brain.core.Commitment.eat(c.snap.self, c.habit);
    }

    /**
     * 门控挂起：没在吃时什么都没有。承诺锁被超过（N3 §2.2，Brain 对报了承诺的需要类技能调）时放下在吃的这一口：
     * 没人再申请右键，仲裁默认松开；回到回血需要时重新开吃
     */
    @Override
    public void suspend(SkillRun mount, io.github.noncontextual.playerecho.brain.skill.SkillContext c) {
        if (run != null) listener.ended(run.purpose, Eat.Outcome.INTERRUPTED, c.snap.self.hp, -1, -1, dist(c.snap));
        forceEnd(c.snap);
    }

    @Override
    public void forceEnd(Snapshot s) {
        run = null;
        if (cover != null) cover.reset();
        active = false;
    }

    /** 运行中的 Eat（没有为 null） */
    public SkillRun current() {
        return run;
    }

    public Eat eat() {
        return eat;
    }

    @Override
    public Status tick(SkillRun mount, SkillContext c, IntentSink out) {
        Status st = step(mount, c, out);
        if (active) listener.activeTick();
        return st;
    }

    private Status step(SkillRun mount, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        bind(c);
        if (cover != null) cover.observe(s);
        lastTick = s.tick;
        listener.heal(s.situation == Situation.HEAL, s.self.hp, s.self.absorption, s.inv.count(ItemIds.GOLDEN_APPLE) + s.inv.count(ItemIds.ENCHANTED_APPLE));
        active = false;
        if (webDefence.getAsBoolean() || !chosen(c) && io.github.noncontextual.playerecho.brain.skill.style.CombatPriority.retreating(s)) {
            suspend(mount, c);
            return Status.RUNNING;
        }
        boolean dropped = false;
        if (run != null && run.step >= Eat.CONFIRM) {
            Status st = eat.tick(run, ctx, out);
            if (st == Status.RUNNING) {
                active = true;
                if (run.step == Eat.HOLD) listener.held(eat.moved());
                return Status.RUNNING;
            }
            Eat.Outcome o = eat.outcome();
            listener.ended(run.purpose, o, s.self.hp, eat.endLeft(), eat.endK(), dist(s));
            int fail = (int) c.habit.required("select.failCooldown");
            if (o == Eat.Outcome.STUCK) cooldowns.failed(key(run.purpose), s.tick, stuckCooldown(run.purpose, fail, stuck(run.purpose)));
            else if (run.purpose == Purpose.HEAL) healStuck = 0;
            // 解饿被外部打断（没吃完就停）记失败 40 tick；回血照 AC-C6-9 同 tick 重开（11-05 作者实机：解饿 BROKEN 后同 tick 重开，与补给每 tick 抢快捷栏，循环 4 分钟）
            else if (o == Eat.Outcome.BROKEN && run.purpose == Purpose.FEED) cooldowns.failed(key(run.purpose), s.tick, Math.max(fail, 40));
            dropped = o == Eat.Outcome.INTERRUPTED;
            run = null;
            if (cover != null) cover.reset();
        }
        Purpose want = dropped ? null : decide(c);
        if (run != null && run.purpose != want) run = null;
        if (want != Purpose.HEAL && cover != null) cover.reset();
        if (want == null) return Status.RUNNING;
        // 这一口要的东西只在背包主区：由 Brain 的统一前奏先取（moveItem）；前奏取物没做成在退避的 tick 不按一口必然按空的（按下前提 noItem = 进食卡死），
        // 11-07 实机 TODO 4zal：Wraith 食物只在背包，NULL 阵营 failCooldown 0，每 tick 开吃、卡死、打一行 [eat] STUCK，单人 16 分钟 6165 行
        if (run == null && Eat.item(c, want) != null) return Status.RUNNING;
        if (run == null && !s.steeringOnly && want == Purpose.HEAL && cover != null && cover.tick(mount, c, out)) {
            active = true;
            return Status.RUNNING;
        }
        if (run == null) {
            ctx = c.child(c.prof, want, mount.regOrder());
            run = eat.start(ctx);
            listener.started(want, s.self.hp, dist(s));
        }
        if (eat.tick(run, ctx, out) == Status.RUNNING) {
            active = true;
        } else {
            // 按下步连续被拒：同进食卡死
            listener.ended(run.purpose, eat.outcome(), s.self.hp, -1, -1, dist(s));
            cooldowns.failed(key(run.purpose), s.tick, stuckCooldown(run.purpose, (int) c.habit.required("select.failCooldown"), stuck(run.purpose)));
            forceEnd(s);
        }
        return Status.RUNNING;
    }

    /** 解饿卡死后至少隔这么久再试（同解饿外部中止的 40 tick）：习惯 select.failCooldown 为 0（NULL 阵营）时不再每 tick 重按 */
    static final int FEED_FAIL_FLOOR = 40;

    /** 回血连续卡死这么多口起，卡死冷却至少 FEED_FAIL_FLOOR（11-07 B3，AI 助手代定）：前两口照 AC-C6-9 马上再开（快捷栏一时被占），再按不上就让需要层落到打 / 避险 */
    static final int HEAL_STUCK_STREAK = 3;

    /** 进食卡死的冷却：解饿 = max(习惯, FEED_FAIL_FLOOR)；回血 / 补吸收照习惯（AC-C6-9：回血要能马上再开） */
    static int stuckCooldown(Purpose p, int fail) {
        return stuckCooldown(p, fail, 0);
    }

    /** streak = 回血连续卡死的口数（含这一口）：≥ HEAL_STUCK_STREAK 时回血也至少 FEED_FAIL_FLOOR */
    static int stuckCooldown(Purpose p, int fail, int streak) {
        if (p == Purpose.FEED || p == Purpose.HEAL && streak >= HEAL_STUCK_STREAK) return Math.max(fail, FEED_FAIL_FLOOR);
        return fail;
    }

    /** 这一口卡死：回血记连续口数并返回（含这一口），其余用途 0 */
    private int stuck(Purpose p) {
        return p == Purpose.HEAL ? ++healStuck : 0;
    }

    /** 招式物品（hotbar_v2 §2）：没在吃、这一 tick 要开吃（decide 同一判断）而那件只在背包主区 → 它的选择器，交给 Brain 的统一前奏先取上来 */
    @Override
    public String moveItem(SkillContext c) {
        if (run != null || webDefence.getAsBoolean()) return null;
        Purpose p = decide(c);
        String food = p == null ? null : Eat.item(c, p);
        return food == null && !c.snap.steeringOnly && p == Purpose.HEAL && cover != null ? cover.item(c) : food;
    }

    /** 被选为回血的主技能 → HEAL；否则 topUp（补吸收）与 feed（解饿）里成立的，两个都成立时按食物统一效用比（HealingFood.foodUtility，UTIL1211）；否则 null */
    Purpose decide(SkillContext c) {
        Snapshot s = c.snap;
        if (run == null && !chosen(c) && (s.handAssigned() || s.steeringOnly)) return null;
        if (s.steeringOnly && id().equals(s.parallel) && quotedAt == s.tick) return quoted;
        if (chosen(c) && HealingFood.healPays(s) && ready(c, Purpose.HEAL)) return Purpose.HEAL;
        boolean buff = maintenance(c, Purpose.BUFF), feed = maintenance(c, Purpose.FEED);
        if (buff && feed) return HealingFood.foodUtility(s, HealingFood.Kind.ENCHANTED_APPLE, 0) >= HealingFood.foodUtility(s, HealingFood.Kind.FOOD, 0)
                ? Purpose.BUFF : Purpose.FEED;
        return buff ? Purpose.BUFF : feed ? Purpose.FEED : null;
    }

    private boolean maintenance(SkillContext c, Purpose p) {
        return wanted(c, p) && Eat.worth(c.snap, p, HealingFood.remaining(c.snap, Eat.selector(c, p)));
    }

    private boolean wanted(SkillContext c, Purpose p) {
        Snapshot s = c.snap;
        return (p == Purpose.FEED ? hungry(s) : topUpGate(s) && Eat.topUp(c)) && ready(c, p);
    }

    public static boolean feedPending(Snapshot s) {
        return hungry(s) && s.inv.has(ItemIds.FOOD) && Eat.worth(s, Purpose.FEED, HealingFood.remaining(s, ItemIds.FOOD));
    }

    /** 习惯 topUp 的满血补吸收（AC-PA-2②）：满血、吸收 0、有目标；空档与快捷栏另判 */
    static boolean topUpGate(Snapshot s) {
        return s.target() != null && s.self.hp >= s.self.maxHp && s.self.absorption <= 0 && !s.self.usingItem;
    }

    /** 身上还有此刻能吃上的回血物（Eat.ready 的 HEAL：快捷栏不在冷却，或在背包主区），不看失败冷却与换副手锁（进行中的这一口不因此被判不可行） */
    private boolean healMeans(SkillContext c) {
        return Eat.delay(c, Purpose.HEAL, 0) == 0;
    }

    /**
     * 换副手序列进行中（选格之后、F 之前）不开吃：按下捆是 MAIN，会一直抢掉 EquipmentNormalizer 的 F（开发服实测的活锁），同旧 startEating 的 slotLock 判断。
     * 只管开吃：已经开了的这一口不因别人留下的锁放下（锁要 2 tick 才过期；丢药被本技能挂起时留下的锁曾让「开吃 → 放下 → 丢药切格 → 再开吃」每 tick 循环，
     * Wraith 攥着药水站住不动，GameTest ac_ground_sword_wraith）
     */
    private boolean ready(SkillContext c, Purpose p) {
        return delay(c, p, 0) == 0;
    }

    /** 从现在起第 at tick 想开吃，还要等几 tick；吃不上为负。锁和冷却会自己过去，算等待；没东西吃、还在失败冷却里才算吃不上 */
    private double delay(SkillContext c, Purpose p, double at) {
        bind(c);
        Snapshot s = c.snap;
        if (cooldowns.cooling(key(p), s.tick + (long) at)
                || run == null && c.actions != null && !c.actions.available(this, Eat.selector(c, p))) return -1;
        double food = Eat.delay(c, p, at);
        return food < 0 || run != null && run.purpose == p ? food : Math.max(food, s.inv.slotLock - at);
    }

    /** 进食失败的前提（backoff_audit_1207 §6.7 a9）：食物、回血物在快捷栏的格号；回血的重试代价按血量降，其余不降 */
    private void bind(SkillContext c) {
        Snapshot s = c.snap;
        long premise = io.github.noncontextual.playerecho.brain.core.AtomFailMemory.sig(s.inv.slotOf(ItemIds.FOOD), s.inv.slotOf(ItemIds.HEAL));
        double heal = io.github.noncontextual.playerecho.brain.core.AtomFailMemory.cost(s.self.hp / Math.max(1, s.self.maxHp));
        String healKey = key(Purpose.HEAL);
        cooldowns.bind(new Selector.Retry(c.fails, k -> premise, k -> k.equals(healKey) ? heal : io.github.noncontextual.playerecho.brain.core.AtomFailMemory.RETRY_COST));
    }

    private static String key(Purpose p) {
        return p == Purpose.FEED ? FEED_KEY : p == Purpose.BUFF ? BUFF_KEY : HEAL_KEY;
    }

    /** 肚子没满，手里没在用别的（举盾可以先松） */
    static boolean hungry(Snapshot s) {
        if (s.self.food >= 20) return false;
        // 解饿是维持类：补给这一趟在做（放盒 / 开盒 / 敲盒 / 捡盒）时不开吃，免得两边每 tick 抢快捷栏（换手会清掉挖掘进度、打断进食）
        // 补给是当前主技能（真在执行）时才挡；补给被挂起时阶段还在，但不该挡解饿（M5-S 交接：挂起时 working 仍真，最长挡 400–600 tick）
        if ("restock".equals(s.primary)) return false;
        return !s.self.usingItem || ItemIds.SHIELD.equals(s.self.activeItem);
    }

    private static double dist(Snapshot s) {
        Snapshot.EnemyView t = s.target();
        return t == null ? Double.NaN : t.dist;
    }
}
