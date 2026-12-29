package io.github.noncontextual.playerecho.brain.skill.idle;

import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.Angles;

import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.ItemUse;
import io.github.noncontextual.playerecho.brain.core.UseAtom;
import io.github.noncontextual.playerecho.brain.core.Aim;
import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.AttackAtom;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.HotbarSlot;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Move;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Steer;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.core.Dist;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.DistJson;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.skill.Skill;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;
import io.github.noncontextual.playerecho.brain.skill.melee.Arms;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.Map;
import java.util.ArrayList;
import java.util.List;

/**
 * 空闲（docs/SKILLS.md §4.7 Idle）：命令层给出"在阵位附近闲着"（快照 idle.on）时常驻运行，COMMAND band。
 * 活动是一条半马尔可夫链（参数 skills/idle.json）：站着、环顾（偶尔看队友 / 首领）、慢走一小段、原地跳（一串）、蹲（一下或连蹲，
 * 对着队友 / 首领时多）、滚快捷栏再切回武器、饿了吃东西、对空挥手、低头看地 / 抬头看天。每兵按 idle.style 取平均转移概率，
 * 每行抽 Dirichlet，所以人群里各不相同；连发系数让小动作成串（计数超离散，不是均匀的泊松）。
 * 情境：刚进空闲（settle）先不走、多看；归队前的停顿（idle.lookOnly）只站 / 看。
 * 社交层（idle.json social）：按每兵习惯偶尔空手捶一下身边闲着的队友；被自己人空手捶了，隔一个反应延迟按习惯回捶 1–2 下 /
 * 对着他连蹲 / 看他 / 不理，之后长冷却。只用空手、不疾跑不跳（不会暴击、疾跑击退），有敌人、血少、有目标时都不做，不主动捶首领。
 * 走路：先原地转向目标点，朝向偏差 &lt; WALK_CONE 才按前进；锁住起步航向，偏差超过 REAIM 才重新对准；离目标点不足滑行距离或已在身后就松键。
 */
public final class Idle implements Skill {
    /** 活动种类（skills/idle.json states 的顺序） */
    enum Activity { STAND, LOOK, WALK, JUMP, CROUCH, HOTBAR, EAT, SWING, UPDOWN }

    /** 社交层的子状态：去捶（发起或回捶）、等反应延迟、对着他连蹲、看着他 */
    enum Banter { NONE, PUNCH, WAIT, CROUCH, LOOK }

    /** 被捶后的反应 */
    enum React { PUNCH_BACK, CROUCH, LOOK, IGNORE }

    private static final int N = Activity.values().length;

    /** 走：朝向偏差在这个角内才按前进（八方向量化后只按 W 的扇区是 ±22.5°） */
    static final double WALK_CONE = 20;
    /** 走：锁定航向与目标点方位差超过这个角才重新对准 */
    static final double REAIM = 25;
    /** 走：离目标点不足这个距离就松键（原版行走 0.216 格 / tick、地面摩擦 0.546，松键后约滑 0.26 格） */
    static final double COAST = 0.35;
    /** 走：目标点离阵位的最小半径，与离跟随半径（regroup.followRadius，默认 2.5）留的余量（格） */
    static final double WALK_MIN = 0.5, WALK_MARGIN = 0.7;
    /** 走：超过这么多 tick 还没到就放弃（被挡住） */
    static final int WALK_TIMEOUT = 80;
    /** 两次运行相隔不超过这么多 tick 算连续空闲（LOD 每 4 tick 决策一次） */
    static final int CONTINUOUS_GAP = 8;
    /** 环顾：yaw 偏移的标准差与上限、pitch 的标准差与上限（度） */
    static final double GLANCE_YAW_SD = 55, GLANCE_YAW_MAX = 150, GLANCE_PITCH_SD = 10, GLANCE_PITCH_MAX = 35;
    /** 捶人时离对方的最远距离（触及 3.0 留一点余量） */
    static final double PUNCH_REACH = 2.8;

    /** skills/idle.json 解析结果 */
    record Params(Map<String, double[]> styleA, Map<String, Double> styleScale, double[] repeat, double kappa, Dist[] dwell,
                  Dist glance, Dist crouchHold, Dist hotbarGap, Dist swingGap, Dist settleTicks, double[] settle, boolean[] lookOnly,
                  double greet, double lookAtMate, double swingClear, int eatMaxTicks,
                  Dist punchRate, double punchRateScale, double[] react, double reactKappa, Dist reactDelay, Dist punchBack, Dist punchGap,
                  Dist lookAfter, Dist crouchToggles, int cooldown, double minHp, double mateRange, int approachTicks, IdleCompose.Params compose, IdleShield.Params shield) {
        static Params of(JsonObject o) {
            Map<String, double[]> a = new java.util.HashMap<>();
            Map<String, Double> sc = new java.util.HashMap<>();
            JsonObject st = o.getAsJsonObject("styles");
            for (String k : st.keySet()) {
                a.put(k, row(st.getAsJsonObject(k).getAsJsonObject("a"), 0));
                sc.put(k, st.getAsJsonObject(k).get("dwellScale").getAsDouble());
            }
            JsonObject d = o.getAsJsonObject("dwell"), cx = o.getAsJsonObject("context"), so = o.getAsJsonObject("social");
            Dist[] dwell = new Dist[N];
            for (Activity s : Activity.values()) if (d.has(s.name())) dwell[s.ordinal()] = DistJson.parse(d.get(s.name()));
            boolean[] lookOnly = new boolean[N];
            for (JsonElement e : cx.getAsJsonArray("lookOnly")) lookOnly[Activity.valueOf(e.getAsString()).ordinal()] = true;
            JsonObject r = so.getAsJsonObject("react");
            double[] react = {r.get("punchBack").getAsDouble(), r.get("crouch").getAsDouble(), r.get("look").getAsDouble(), r.get("ignore").getAsDouble()};
            return new Params(a, sc, row(o.getAsJsonObject("repeat"), 0), o.get("kappa").getAsDouble(), dwell,
                    DistJson.parse(d.get("glance")), DistJson.parse(d.get("crouchHold")), DistJson.parse(d.get("hotbarGap")), DistJson.parse(d.get("swingGap")),
                    DistJson.parse(cx.get("settleTicks")), row(cx.getAsJsonObject("settle"), 1), lookOnly, cx.get("greet").getAsDouble(),
                    cx.get("lookAtMate").getAsDouble(), cx.get("swingClear").getAsDouble(), cx.get("eatMaxTicks").getAsInt(),
                    DistJson.parse(so.get("punchRate")), so.get("punchRateScale").getAsDouble(), react, so.get("reactKappa").getAsDouble(),
                    DistJson.parse(so.get("reactDelay")), DistJson.parse(so.get("punchBack")), DistJson.parse(so.get("punchGap")),
                    DistJson.parse(so.get("lookAfter")), DistJson.parse(so.get("crouchToggles")), so.get("cooldown").getAsInt(),
                    so.get("minHp").getAsDouble(), so.get("mateRange").getAsDouble(), so.get("approachTicks").getAsInt(),
                    o.has("compose") ? IdleCompose.Params.of(o.getAsJsonObject("compose")) : null,
                    o.has("shield") ? IdleShield.Params.of(o.getAsJsonObject("shield")) : null);
        }

        private static double[] row(JsonObject o, double missing) {
            double[] v = new double[N];
            for (Activity s : Activity.values()) v[s.ordinal()] = o.has(s.name()) ? o.get(s.name()).getAsDouble() : missing;
            return v;
        }

        static Params load() {
            return of(ContentRegistry.get().skill("idle").json);
        }
    }

    private final Params p;
    private final IdleShield shield;
    private final IdleGreeting greeting = new IdleGreeting();
    private final List<Intent> greetingBuffer = new ArrayList<>();
    private final IntentSink greetingSink = greetingBuffer::add;
    // ---------------- 每兵习惯（第一次空闲时抽） ----------------
    private String styleName;
    /** 第二套引擎（AC-IDLE-13..16）：每兵 idle.engine = compose 时非 null */
    private IdleCompose compose;
    /** 抽到 / 钉的引擎（日志、测试） */
    private boolean composeDrawn;
    private double[][] matrix;
    private double dwellScale = 1, punchRate, fidgetScale = 1;
    private double[] reactW;
    // ---------------- 活动状态 ----------------
    private io.github.noncontextual.playerecho.brain.skill.web.WaterPickup water;

    public void water(io.github.noncontextual.playerecho.brain.skill.web.WaterPickup pickup) {
        water = pickup;
    }

    private Activity act = Activity.STAND;
    /** 当前活动到期的 tick；计数型活动剩的次数；子步骤到期的 tick */
    private long until = Long.MIN_VALUE, stepAt;
    private int left;
    private long lastTick = Long.MIN_VALUE, settleUntil;
    private double glanceYaw, glancePitch;
    /** 环顾时看着的队友（实体 id，−1 = 看方向） */
    private int lookMate = -1;
    private Vec3 goal;
    /** 上一次查"站的地方安全吗"的位置与结果（AC-IDLE-12） */
    private Vec3 checkedAt;
    private boolean checkedUnsafe;
    /** 闲逛落点不安全时重抽方向的次数 */
    static final int SPOT_TRIES = 6;
    private double heading;
    private boolean walking, crouchDown;
    private int hotbarAt = -1, hotbarDir = 1;
    private long jumpPressed = Long.MIN_VALUE;
    /** 收尾时切回武器的期限 */
    private long restoreUntil = Long.MIN_VALUE;
    private int observedSlot = -1;
    private long selectedAt = Long.MIN_VALUE / 2;
    private String observedItem, previousItem;
    private boolean itemKnown, previousItemKnown;
    private long itemChangedAt = Long.MIN_VALUE / 2;
    // ---------------- 社交层 ----------------
    private Banter banter = Banter.NONE;
    private int partner = -1, punchesLeft;
    private boolean partnerLeader;
    private React pending;
    private long banterUntil, cooldownUntil = Long.MIN_VALUE, nextPunch;
    // ---------------- 拟人统计 ----------------
    int jumps, crouches, hotbarSwitches, eats, swings, punches, homeWalks;
    /** compose 4w2 组合（AC-IDLE-19）：疾跑中连跳的起跳、走着蹲的段、来回跑跳的次数与段数 */
    int sprintHops, sneakWalks, shuttles, shuttleLegs;
    private final int[] visits = new int[N];

    public Idle() {
        this(Params.load());
    }

    Idle(Params p) {
        this.p = p;
        this.shield = new IdleShield(p.shield);
    }

    @Override
    public String id() {
        return "idle";
    }

    @Override
    public boolean ready(SkillContext c) {
        return true;
    }

    @Override
    public SkillRun start(SkillContext c) {
        return new SkillRun(this, null, Band.COMMAND, c.regOrder, c.snap.tick, null);
    }

    /** 当前活动（测试用） */
    Activity activity() {
        return act;
    }

    double punchRate() {
        return punchRate;
    }

    /** 空闲组合此刻的投入度是挂机（自由活动的漫步据此不再取下一处，FreeRoam） */
    public boolean afk() {
        return compose != null && compose.engagement() == IdleCompose.Engage.AFK;
    }

    /** 调试：当前活动、社交子状态、对象、本兵主动捶人频率、风格 */
    public String debugState() {
        return (compose != null ? "COMPOSE/" + compose.engagement() : act.toString()) + " banter=" + banter + " partner=" + partner + " punchRate=" + punchRate + " style=" + styleName + " cooldownUntil=" + cooldownUntil + " shield=" + shield.raises;
    }

    /** 拟人统计：起跳、蹲、切格、开吃、挥空、捶队友次数（宿主读） */
    public int[] counts() {
        return new int[]{jumps, crouches, hotbarSwitches, eats, swings, punches};
    }

    /** 上一次跑时在仪式中（GameTest 探针读） */
    /** 仪式中站着环顾的帧数（与随机闲置的统计分开） */
    public int shieldRaises() { return shield.raises; }
    public int greetingResponses() { return greeting.responses; }
    public String greetingDiagnostic(Snapshot s) { return greeting.diagnostic(s); }

    /** compose 4w2 组合计数：疾跑中连跳的起跳、走着蹲的段、来回跑跳的次数、段数（GameTest 照报） */
    public int[] composeCounts() {
        return new int[]{sprintHops, sneakWalks, shuttles, shuttleLegs};
    }

    /** compose 引擎此刻在附近来回跑跳（GameTest 照报） */
    public boolean shuttling() {
        return compose != null && compose.shuttling();
    }

    @Override
    public Status tick(SkillRun r, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        Snapshot.EnemyView target = c.snap.target();
        // 归队等待仍可环顾；触及内自卫时让出 COMMAND 视角，否则 MAIN 的真实瞄准永远被拒。
        if (c.snap.combatDefendOnly && target != null && target.visible && target.inReach) {
            shield.cancelIdle();
            return Status.RUNNING;
        }
        if (water != null && !greeting.active() && banter == Banter.NONE && (act == Activity.STAND || act == Activity.LOOK)
                && water.tick(r, s, out)) {
            shield.cancelIdle();
            return Status.RUNNING;
        }
        if (greeting.active() && greeting.tick(r, c, out, true)) {
            lastTick = c.snap.tick;
            shield.cancelIdle();
            return Status.RUNNING;
        }
        if (greeting.wants(c.snap)) {
            greetingBuffer.clear();
            Status status = tickIdle(r, c, greetingSink);
            if (greeting.tick(r, c, out, greetingQuiet())) {
                shield.cancelIdle();
                return status;
            }
            IntentSink sink = shield.begin(out);
            for (Intent intent : greetingBuffer) sink.submit(intent);
            shield.finish(r, c);
            return status;
        }
        Status status = tickIdle(r, c, shield.begin(out));
        shield.finish(r, c);
        return status;
    }

    /** 骑乘时空闲不按潜行（原版潜行即下坐骑）也不按跳：两套引擎与打闹共用这一出口 */
    private static IntentSink mounted(IntentSink out) {
        return it -> {
            if (!Boolean.TRUE.equals(it.get(Channel.SNEAK)) && !Boolean.TRUE.equals(it.get(Channel.JUMP))) out.submit(it);
        };
    }

    private boolean greetingQuiet() {
        for (Intent intent : greetingBuffer) for (Channel channel : intent.channels()) {
            if (channel == Channel.LOOK) continue;
            Object value = intent.get(channel);
            if ((channel == Channel.SNEAK || channel == Channel.SPRINT || channel == Channel.JUMP) && Boolean.FALSE.equals(value)) continue;
            if (channel == Channel.MOVE_PLANAR && Move.NONE.equals(value)) continue;
            return false;
        }
        return true;
    }

    private Status tickIdle(SkillRun r, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        if (s.self.vehicle) out = mounted(out);
        if (s.inv.selected != observedSlot) {
            if (observedSlot >= 0) selectedAt = s.tick;
            observedSlot = s.inv.selected;
        }
        String item = s.inv.hotbarItems[s.inv.selected];
        if (!itemKnown) { observedItem = item; itemKnown = true; }
        else if (!java.util.Objects.equals(observedItem, item)) {
            previousItem = observedItem; previousItemKnown = true;
            observedItem = item; itemChangedAt = s.tick;
        }
        if (!s.idle.on || s.idle.spot == null) {
            lastTick = Long.MIN_VALUE;
            banter = Banter.NONE;
            return Status.RUNNING;
        }
        if (matrix == null) drawHabits(c.habit, c.rng);
        else fixedHabits(c.habit);
        boolean lookOnly = s.idle.lookOnly;
        // LOD 降频时每 4 tick 才决策一次（§2.5）：隔几 tick 不算离开过空闲
        boolean fresh = lastTick < s.tick - CONTINUOUS_GAP;
        if (fresh) {
            // 刚进入空闲：先不溜达，按本兵风格在站 / 看里选第一个活动。原来一律先僵站 10–40 tick：首领一直在走时空闲段大多短于这个时间
            settleUntil = s.tick + Math.round(p.settleTicks.sample(c.rng));
            banter = Banter.NONE;
            begin(arrive(c.rng), s, c);
        }
        long gap = Math.max(1, Math.min(CONTINUOUS_GAP, s.tick - lastTick));
        lastTick = s.tick;
        if (social(r, c, out, lookOnly, gap)) return Status.RUNNING;
        if (compose != null) {
            if (fresh) compose.enter(s, c.rng);
            boolean home = !lookOnly && s.self.onGround && unsafeHere(s);
            if (home) homeWalks++;
            compose.tick(r, c, out, this, s.tick < settleUntil, lookOnly, home);
            return Status.RUNNING;
        }
        if (lookOnly && !p.lookOnly[act.ordinal()]) begin(arrive(c.rng), s, c);
        // 站的地方不安全（被挤到 / 刹在危险格旁）：不等这个活动做完，直接走回站位（AC-IDLE-12）
        if (!lookOnly && act != Activity.WALK && s.self.onGround && unsafeHere(s) && !s.idle.perched(s.self.pos)) walkHome(s);
        // 吃、走在 run 里自己按期限收尾；计数型活动正常由次数结束，until 只是兜底（在水里跳不起来之类）
        if (s.tick >= until && act != Activity.EAT && act != Activity.WALK) begin(next(s, c, lookOnly), s, c);
        run(r, c, out);
        restore(r, c, out);
        return Status.RUNNING;
    }

    // ---------------- 习惯 ----------------

    /** 每兵习惯：风格的平均转移矩阵每行抽 Dirichlet；捶人频率、被捶后的反应权重（习惯树里写了固定值就用固定值） */
    void drawHabits(HabitView h, Rng rng) {
        fidgetScale = h.required("idle.fidgetScale");
        styleName = h.str("idle.style", "lookAround");
        double[] a = p.styleA.getOrDefault(styleName, p.styleA.get("lookAround"));
        dwellScale = p.styleScale.getOrDefault(styleName, 1.0);
        matrix = new double[N][];
        for (int i = 0; i < N; i++) {
            double[] mean = a.clone();
            mean[i] *= p.repeat[i];
            double sum = 0;
            for (double v : mean) sum += v;
            double[] alpha = new double[N];
            for (int j = 0; j < N; j++) alpha[j] = p.kappa * mean[j] / sum;
            matrix[i] = dirichlet(alpha, rng);
        }
        punchRate = p.punchRate.sample(rng) * p.punchRateScale * fidgetScale;
        double[] alpha = new double[React.values().length];
        for (int k = 0; k < alpha.length; k++) alpha[k] = p.reactKappa * p.react[k];
        reactW = dirichlet(alpha, rng);
        // 引擎（AC-IDLE-13）：接在这条流的最后抽，上面的习惯不变；没写 idle.engine 的（单元测试的习惯表）= 旧链
        String engine = h.str("idle.engine", "chain");
        boolean pick = engine.equals("compose") || engine.equals("draw") && p.compose != null && rng.nextDouble() < p.compose.share();
        composeDrawn = pick && p.compose != null;
        if (composeDrawn) {
            compose = new IdleCompose(p.compose.scaled(fidgetScale), p);
            compose.drawHabits(styleName, rng);
        }
        fixedHabits(h);
    }

    /** 习惯树里写了固定值（调试命令、GameTest）就盖过抽到的：idle.social.punchRate ≥ 0、idle.social.react = 反应名、idle.engine = chain / compose、
     * idle.compose.engagement；每次决策都看，改了马上生效 */
    private void fixedHabits(HabitView h) {
        String engine = h.str("idle.engine", "chain");
        if (engine.equals("chain") && compose != null) {
            compose = null;
            lastTick = Long.MIN_VALUE;
        } else if (engine.equals("compose") && compose == null && p.compose != null) {
            compose = new IdleCompose(p.compose.scaled(fidgetScale), p);
            compose.drawHabits(styleName == null ? "lookAround" : styleName, Rng.seeded(styleName == null ? 0 : styleName.hashCode()));
            lastTick = Long.MIN_VALUE;
        }
        if (compose != null) compose.pin(h.str("idle.compose.engagement", "draw"));
        double fixed = h.required("idle.social.punchRate");
        if (fixed >= 0) punchRate = fixed * fidgetScale;
        String react = h.str("idle.social.react", "draw");
        int k = switch (react) {
            case "punchBack" -> React.PUNCH_BACK.ordinal();
            case "crouch" -> React.CROUCH.ordinal();
            case "look" -> React.LOOK.ordinal();
            case "ignore" -> React.IGNORE.ordinal();
            default -> -1;
        };
        if (k >= 0) {
            reactW = new double[React.values().length];
            reactW[k] = 1;
        }
    }

    /** Dirichlet：各分量独立 Gamma(α, 1) 再归一；α = 0 的分量恒为 0 */
    static double[] dirichlet(double[] alpha, Rng rng) {
        double[] x = new double[alpha.length];
        double sum = 0;
        for (int i = 0; i < x.length; i++) sum += x[i] = alpha[i] > 0 ? gamma(alpha[i], rng) : 0;
        for (int i = 0; i < x.length; i++) x[i] = sum > 0 ? x[i] / sum : 1.0 / x.length;
        return x;
    }

    /** Marsaglia–Tsang；α &lt; 1 用 Gamma(α + 1) × U^(1/α) */
    static double gamma(double a, Rng rng) {
        if (a < 1) return gamma(a + 1, rng) * Math.pow(Math.max(1e-300, rng.nextDouble()), 1 / a);
        return io.github.noncontextual.playerecho.brain.core.Dist.gamma(a, rng);
    }

    // ---------------- 活动链 ----------------

    /** 刚进空闲、或只许看时：在站 / 看里按风格的平均吸引力抽 */
    private Activity arrive(Rng rng) {
        double[] a = p.styleA.getOrDefault(styleName, p.styleA.get("lookAround"));
        double st = a[Activity.STAND.ordinal()], lk = a[Activity.LOOK.ordinal()] * p.settle[Activity.LOOK.ordinal()];
        return rng.nextDouble() * (st + lk) < st ? Activity.STAND : Activity.LOOK;
    }

    /** 下一个活动：本兵矩阵当前行 × 情境倍率 × 可用性 */
    private Activity next(Snapshot s, SkillContext c, boolean lookOnly) {
        double[] w = matrix[act.ordinal()].clone();
        boolean settle = s.tick < settleUntil;
        boolean company = !s.idle.mates.isEmpty();
        for (Activity a : Activity.values()) {
            int i = a.ordinal();
            if (settle) w[i] *= p.settle[i];
            if (lookOnly && !p.lookOnly[i]) w[i] = 0;
            if (!available(a, s)) w[i] = 0;
            if (a == Activity.CROUCH && company) w[i] *= p.greet;
            // 旧互斥链没有每分钟速率；只缩放小动作吸引力，站立与饥饿进食照旧。
            if (a != Activity.STAND && a != Activity.EAT) w[i] *= fidgetScale;
        }
        double sum = 0;
        for (double v : w) sum += v;
        if (sum <= 0) return Activity.STAND;
        double r = c.rng.nextDouble() * sum;
        for (Activity a : Activity.values()) {
            r -= w[a.ordinal()];
            if (r < 0) return a;
        }
        return Activity.STAND;
    }

    private boolean available(Activity a, Snapshot s) {
        return switch (a) {
            case EAT -> idleFood(s) && !s.self.usingItem;
            case HOTBAR -> !s.mainHeld() && Integer.bitCount(s.idle.hotbarUsed) >= 2;
            case SWING -> nearestMate(s) > p.swingClear;
            default -> true;
        };
    }

    static double nearestMate(Snapshot s) {
        double d = Double.POSITIVE_INFINITY;
        for (Snapshot.IdleView.Mate m : s.idle.mates) d = Math.min(d, m.dist);
        return d;
    }

    private void begin(Activity a, Snapshot s, SkillContext c) {
        Rng rng = c.rng;
        act = a;
        visits[a.ordinal()]++;
        stepAt = s.tick;
        lookMate = -1;
        switch (a) {
            case STAND -> until = s.tick + ticks(Activity.STAND, rng);
            case LOOK -> {
                until = s.tick + ticks(Activity.LOOK, rng);
                glance(s, rng);
            }
            case UPDOWN -> {
                until = s.tick + ticks(Activity.UPDOWN, rng);
                glanceYaw = s.self.yaw + rng.nextGaussian() * 15;
                glancePitch = (rng.nextDouble() < 0.6 ? 1 : -1) * (45 + rng.nextDouble() * 35);
            }
            case WALK -> {
                double[] lim = walkRange(s, c);
                double min = lim[0], max = lim[1];
                double ang = rng.nextDouble() * Math.PI * 2, d = min + rng.nextDouble() * (max - min);
                Vec3 spot = s.idle.spot;
                goal = new Vec3(spot.x() + Math.cos(ang) * d, s.self.pos.y(), spot.z() + Math.sin(ang) * d);
                // 落点在危险格上 / 旁边、边缘、会摔：重抽几次方向，都不行就站着（4o②，作者 10-27「idle 时注意脚下危险」）
                for (int k = 0; k < SPOT_TRIES && !clearWalk(s, goal); k++) {
                    ang = rng.nextDouble() * Math.PI * 2;
                    d = min + rng.nextDouble() * (max - min);
                    goal = new Vec3(spot.x() + Math.cos(ang) * d, s.self.pos.y(), spot.z() + Math.sin(ang) * d);
                }
                if (!clearWalk(s, goal)) {
                    begin(Activity.STAND, s, c);
                    return;
                }
                heading = Ballistics.yawTo(s.self.pos, goal);
                walking = false;
                until = s.tick + WALK_TIMEOUT;
                // 目标点离自己太近不值得走：改成站着
                if (io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(s.self.pos, goal) < 0.6) begin(Activity.STAND, s, c);
            }
            case JUMP, HOTBAR, SWING -> {
                left = (int) Math.max(1, Math.round(p.dwell[a.ordinal()].sample(rng)));
                hotbarAt = s.inv.selected;
                hotbarDir = rng.nextBoolean() ? 1 : -1;
                until = s.tick + 200;
            }
            case CROUCH -> {
                left = (int) Math.max(1, Math.round(p.dwell[a.ordinal()].sample(rng)));
                crouchDown = false;
                // 对着队友 / 首领蹲（打招呼）
                Snapshot.IdleView.Mate m = greetTarget(s);
                lookMate = m == null ? -1 : m.id;
                until = s.tick + 200;
            }
            case EAT -> {
                eats++;
                until = s.tick + p.eatMaxTicks;
            }
        }
    }

    private long ticks(Activity a, Rng rng) {
        return Math.max(1, Math.round(p.dwell[a.ordinal()].sample(rng) * dwellScale));
    }

    private Snapshot.IdleView.Mate greetTarget(Snapshot s) {
        Snapshot.IdleView.Mate best = null;
        for (Snapshot.IdleView.Mate m : s.idle.mates) if (best == null || m.leader && !best.leader || m.leader == best.leader && m.dist < best.dist) best = m;
        return best;
    }

    /** 按距离和是不是首领加权抽一名看得见的同伴；这一眼不看人为 -1 */
    static int glanceMate(Snapshot s, double look, Rng rng) {
        double sum = 0;
        for (Snapshot.IdleView.Mate m : s.idle.mates) sum += Math.exp(-m.dist / 4 + (m.leader ? 0.7 : 0));
        if (sum <= 0 || rng.nextDouble() >= 1 - Math.exp(-look * sum)) return -1;
        double u = rng.nextDouble() * sum;
        int id = -1;
        for (Snapshot.IdleView.Mate m : s.idle.mates) {
            id = m.id;
            u -= Math.exp(-m.dist / 4 + (m.leader ? 0.7 : 0));
            if (u < 0) break;
        }
        return id;
    }

    /**
     * 环顾的下一眼（2026-10-26 第 2 轮改成按情境的概率）：每个看得见的自己人权重 exp(−距离 / 4 + 首领 0.7)，看人的概率 = 1 − exp(−lookAtMate × 权重和)，
     * 看谁按权重抽（softmax）；否则看一个随机方向。身边人越多、越近越常看人，首领更常被看
     */
    private void glance(Snapshot s, Rng rng) {
        stepAt = s.tick + Math.round(p.glance.sample(rng) / Math.max(1e-12, fidgetScale));
        lookMate = glanceMate(s, p.lookAtMate, rng);
        if (lookMate >= 0) return;
        glanceYaw = s.self.yaw + clamp(rng.nextGaussian() * GLANCE_YAW_SD, GLANCE_YAW_MAX);
        glancePitch = clamp(rng.nextGaussian() * GLANCE_PITCH_SD, GLANCE_PITCH_MAX);
    }

    private void run(SkillRun r, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        Snapshot.SelfView self = s.self;
        if (s.parallel != null && (act == Activity.HOTBAR || act == Activity.SWING)) return;
        switch (act) {
            case STAND -> {
            }
            case LOOK -> {
                if (s.tick >= stepAt) glance(s, c.rng);
                Snapshot.IdleView.Mate m = lookMate < 0 ? null : s.idle.mate(lookMate);
                if (m != null) out.submit(Intent.of(r).put(Channel.LOOK, Aim.steady(m.eye)));
                else look(r, out, self, glanceYaw, glancePitch);
            }
            case UPDOWN -> look(r, out, self, glanceYaw, glancePitch);
            case WALK -> walk(r, c, out, self);
            case JUMP -> {
                if (left <= 0 && self.onGround && s.tick > jumpPressed + 2) {
                    end(s, c);
                    return;
                }
                if (left > 0 && self.onGround && s.tick > jumpPressed + 2) {
                    out.submit(Intent.of(r).put(Channel.JUMP, true).put(Channel.SPRINT, false));
                    jumpPressed = s.tick;
                    left--;
                    jumps++;
                }
            }
            case CROUCH -> {
                Snapshot.IdleView.Mate m = lookMate < 0 ? null : s.idle.mate(lookMate);
                if (m != null) out.submit(Intent.of(r).put(Channel.LOOK, Aim.steady(m.eye)));
                if (s.tick >= stepAt) {
                    if (!crouchDown && left <= 0) {
                        end(s, c);
                        return;
                    }
                    crouchDown = !crouchDown;
                    if (crouchDown) {
                        left--;
                        crouches++;
                    }
                    stepAt = s.tick + Math.round(p.crouchHold.sample(c.rng));
                }
                out.submit(Intent.of(r).put(Channel.SNEAK, crouchDown));
            }
            case HOTBAR -> {
                if (s.tick >= stepAt) {
                    if (left <= 0) {
                        restoreUntil = s.tick + 10;
                        end(s, c);
                        return;
                    }
                    // 滚轮一格一格滚（空格也会经过）
                    int next = Math.floorMod(hotbarAt + hotbarDir, 9);
                    if (!maySelect(s, next)) { stepAt = s.tick + 1; return; }
                    hotbarAt = next;
                    left--;
                    hotbarSwitches++;
                    stepAt = s.tick + Math.round(p.hotbarGap.sample(c.rng));
                }
                out.submit(Intent.of(r).put(Channel.HOTBAR, new HotbarSlot(hotbarAt)));
            }
            case EAT -> {
                if (s.tick >= until || !idleFood(s)) {
                    restoreUntil = s.tick + 10;
                    releaseMeal(s, r, out);
                    end(s, c);
                    return;
                }
                out.submit(holdMeal(r).put(Channel.SPRINT, false));
            }
            case SWING -> {
                if (s.tick >= stepAt) {
                    if (left <= 0 || nearestMate(s) <= p.swingClear) {
                        end(s, c);
                        return;
                    }
                    out.submit(AttackAtom.click(r));
                    left--;
                    swings++;
                    stepAt = s.tick + Math.round(p.swingGap.sample(c.rng));
                }
            }
        }
    }

    /** 计数型活动做完：马上接下一个 */
    private void end(Snapshot s, SkillContext c) {
        until = s.tick;
        begin(next(s, c, s.idle.lookOnly), s, c);
    }

    /** 滚完快捷栏 / 吃完 / 捶完人：切回武器（主武器不变量只管手上是吃的 / 盾 / 图腾的情况） */
    private void restore(SkillRun r, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        if (s.tick > restoreUntil || s.tick - selectedAt < 5 || s.parallel != null || s.self.usingItem
                || act == Activity.HOTBAR || act == Activity.EAT || banter == Banter.PUNCH) return;
        var weapon = Arms.main(s, c.habit);
        if (weapon != null && s.inv.selected != weapon.slot()) out.submit(Intent.of(r).put(Channel.HOTBAR, Arms.key(s, weapon)));
    }

    /** Cosmetic scrolling may continue quickly, but does not immediately bounce back to the same visible item. */
    boolean maySelect(Snapshot s, int slot) {
        String item = s.inv.hotbarItems[slot];
        return !previousItemKnown || s.tick - itemChangedAt >= 5 || java.util.Objects.equals(item, observedItem)
                || !java.util.Objects.equals(item, previousItem);
    }

    // ---------------- 社交层 ----------------

    /** 返回 true = 这一 tick 由社交层出按键 */
    private boolean social(SkillRun r, SkillContext c, IntentSink out, boolean lookOnly, long gap) {
        Snapshot s = c.snap;
        Snapshot.IdleView v = s.idle;
        boolean safe = !v.enemyNear && s.self.hp >= p.minHp && s.targets.isEmpty();
        if (!safe) {
            if (banter != Banter.NONE) stopBanter(s);
            return false;
        }
        // 被自己人空手捶了（只在空闲时才算；交战中的误伤不理会，那时也走不到这里）
        if (v.hitBy >= 0 && banter == Banter.NONE && s.tick >= cooldownUntil) {
            partner = v.hitBy;
            partnerLeader = v.hitByLeader;
            pending = pickReact(c.rng);
            banter = Banter.WAIT;
            banterUntil = s.tick + Math.round(p.reactDelay.sample(c.rng));
            cooldownUntil = s.tick + p.cooldown;
        }
        if (banter == Banter.NONE && !lookOnly && punchRate > 0 && s.tick >= cooldownUntil && s.tick >= settleUntil
                && c.rng.nextDouble() < 1 - Math.pow(Math.max(0, 1 - punchRate / 1200.0), gap)) {
            Snapshot.IdleView.Mate m = punchable(s);
            if (m != null) {
                partner = m.id;
                partnerLeader = false;
                punchesLeft = 1;
                banter = Banter.PUNCH;
                banterUntil = s.tick + p.approachTicks;
                nextPunch = s.tick;
                cooldownUntil = s.tick + p.cooldown;
            }
        }
        if (banter == Banter.NONE) return false;
        Snapshot.IdleView.Mate m = v.mate(partner);
        if (m == null && banter != Banter.WAIT) {
            stopBanter(s);
            return false;
        }
        switch (banter) {
            case WAIT -> {
                if (s.tick < banterUntil) return false;
                startReaction(s, c);
                return banter != Banter.NONE;
            }
            case PUNCH -> punch(r, c, out, m);
            case CROUCH -> {
                out.submit(Intent.of(r).put(Channel.LOOK, Aim.steady(m.eye)));
                if (s.tick >= stepAt) {
                    if (!crouchDown && punchesLeft <= 0) {
                        stopBanter(s);
                        return false;
                    }
                    crouchDown = !crouchDown;
                    if (crouchDown) {
                        punchesLeft--;
                        crouches++;
                    }
                    stepAt = s.tick + Math.round(p.crouchHold.sample(c.rng));
                }
                out.submit(Intent.of(r).put(Channel.SNEAK, crouchDown));
            }
            case LOOK -> {
                if (s.tick >= banterUntil) {
                    stopBanter(s);
                    return false;
                }
                // R1126 fix1：捶完看着对方时手上那格归打闹（空手），收尾由 restore 切回
                out.submit(Intent.of(r).put(Channel.LOOK, Aim.steady(m.eye)));
                out.submit(Intent.of(r).put(Channel.HOTBAR, new HotbarSlot(s.inv.selected)));
            }
            default -> {
            }
        }
        return true;
    }

    private React pickReact(Rng rng) {
        double u = rng.nextDouble(), acc = 0;
        for (React k : React.values()) {
            acc += reactW[k.ordinal()];
            if (u < acc) return k;
        }
        return React.IGNORE;
    }

    private void startReaction(Snapshot s, SkillContext c) {
        Rng rng = c.rng;
        switch (pending) {
            case PUNCH_BACK -> {
                banter = Banter.PUNCH;
                punchesLeft = (int) Math.max(1, Math.round(p.punchBack.sample(rng)));
                banterUntil = s.tick + p.approachTicks;
                nextPunch = s.tick;
            }
            case CROUCH -> {
                banter = Banter.CROUCH;
                punchesLeft = (int) Math.max(1, Math.round(p.crouchToggles.sample(rng)));
                crouchDown = false;
                stepAt = s.tick;
            }
            case LOOK -> {
                banter = Banter.LOOK;
                banterUntil = s.tick + Math.round(p.lookAfter.sample(rng));
            }
            case IGNORE -> banter = Banter.NONE;
        }
    }

    /** 主动捶的对象：mateRange 内看起来闲着的队友（不是首领），最近的那个；友伤开着的队伍也捶（作者 10-29 裁定，AC-IDLE-18） */
    private Snapshot.IdleView.Mate punchable(Snapshot s) {
        Snapshot.IdleView.Mate best = null;
        for (Snapshot.IdleView.Mate m : s.idle.mates) {
            if (m.leader || !m.idle || m.dist > p.mateRange) continue;
            if (best == null || m.dist < best.dist) best = m;
        }
        return best;
    }

    /**
     * 去捶：先换空手（第一格空格；没有空格又不是空手就放弃），转向对方，远了慢走过去（不疾跑），在触及内、准星在他身上就左键一下；
     * 捶够 punchesLeft 下后看他一会儿。超时放弃
     */
    private void punch(SkillRun r, SkillContext c, IntentSink out, Snapshot.IdleView.Mate m) {
        Snapshot s = c.snap;
        int empty = s.idle.emptySlot;
        boolean handEmpty = (s.idle.hotbarUsed & (1 << s.inv.selected)) == 0;
        if (empty < 0 && !handEmpty || s.tick >= banterUntil) {
            stopBanter(s);
            return;
        }
        // 对方忙起来了（在走、在挥手、在用东西、在挨打）就不捶了（审计 #4）
        if (!m.idle) {
            stopBanter(s);
            return;
        }
        // 捶人有击退（友伤关着也有）：对方被往外推约 2 格（ac_d1_idle_edge t=184：站在离虚空沿 1.1 格处被捶，飞出 2.2 格掉下去）。
        // 对方沿被推的方向 KNOCK 格内过不了落点检查就不捶（作者 11-20：小动作不去边上；捶人也是小动作）
        if (!knockSafe(s, m)) {
            stopBanter(s);
            return;
        }
        Intent it = Intent.of(r).put(Channel.LOOK, Aim.track(m.eye, 3)).put(Channel.SPRINT, false).put(Channel.JUMP, false);
        // 每个捶人的捆都带着选空格：别的技能这一 tick 抢走快捷栏时整捆被拒，左键也不会按下去（审计 #5）
        it.put(Channel.HOTBAR, new HotbarSlot(handEmpty ? s.inv.selected : empty));
        if (m.dist > PUNCH_REACH) {
            // 走过去捶的路线也过落点检查（直线走、不寻路，4o②）：不安全就不捶了
            if (!clearWalk(s, new Vec3(m.eye.x(), s.self.pos.y(), m.eye.z()))) {
                stopBanter(s);
                return;
            }
            double yaw = Ballistics.yawTo(s.self.pos, m.eye);
            if (Math.abs(Angles.wrap(yaw - s.self.yaw)) <= WALK_CONE) {
                double rad = Math.toRadians(yaw);
                it.put(Channel.MOVE_PLANAR, new Steer(-Math.sin(rad), Math.cos(rad)));
            }
        } else if (handEmpty && m.inReach && m.crosshair && s.tick >= nextPunch && s.self.onGround) {
            AttackAtom.click(it);
            punches++;
            punchesLeft--;
            nextPunch = s.tick + Math.round(p.punchGap.sample(c.rng));
            if (punchesLeft <= 0) {
                banter = Banter.LOOK;
                banterUntil = s.tick + Math.round(p.lookAfter.sample(c.rng));
                restoreUntil = banterUntil + 10;
            }
        }
        out.submit(it);
    }

    private void stopBanter(Snapshot s) {
        banter = Banter.NONE;
        partner = -1;
        restoreUntil = s.tick + 10;
        until = Math.min(until, s.tick);
        if (act == Activity.WALK) act = Activity.STAND;
    }

    /** 脚下这一点过不了落点检查、站位本身过得了（结果按位置缓存，站着不动不重算） */
    private boolean unsafeHere(Snapshot s) {
        Vec3 at = s.self.pos;
        if (checkedAt == null || io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(checkedAt, at) > 0.05 || Math.abs(checkedAt.y() - at.y()) > 0.05) {
            checkedAt = at;
            Vec3 spot = s.idle.spot;
            checkedUnsafe = !s.idle.safe(at) && s.idle.safe(new Vec3(spot.x(), at.y(), spot.z()));
        }
        return checkedUnsafe;
    }

    /** 走回站位（直线；路上防擦靠输入层的身体扫掠） */
    private void walkHome(Snapshot s) {
        Vec3 spot = s.idle.spot;
        Vec3 g = new Vec3(spot.x(), s.self.pos.y(), spot.z());
        if (io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(s.self.pos, g) < 0.6) return;
        homeWalks++;
        act = Activity.WALK;
        visits[Activity.WALK.ordinal()]++;
        goal = g;
        heading = Ballistics.yawTo(s.self.pos, goal);
        walking = false;
        lookMate = -1;
        stepAt = s.tick;
        until = s.tick + WALK_TIMEOUT;
    }

    /** 闲逛的半径：跟随半径习惯；驻扎在自己的站格上时取宿主给的更小半径（idleRadius，leader_commands §4.12） */
    static double walkRadius(Snapshot s, SkillContext c) {
        double r = c.habit.required("regroup.followRadius");
        return Double.isNaN(s.idle.radius) ? r : Math.min(r, s.idle.radius);
    }

    /**
     * 闲逛落点离中心的距离范围 {min, max}：平常 [WALK_MIN, 半径 − WALK_MARGIN]，下限 WALK_MIN + 0.3。宿主给的半径小到压不出这个下限时
     * （驻扎站格挤：台面上格距只有 2.0，BotUnit.idleRadius）按半径缩到 [0.4 × max, max]、max ≥ 0.2，不再固定走出 0.5 格以外
     */
    static double[] walkRange(Snapshot s, SkillContext c) {
        double r = walkRadius(s, c) - WALK_MARGIN;
        if (Double.isNaN(s.idle.radius) || r >= WALK_MIN + 0.3) return new double[]{WALK_MIN, Math.max(WALK_MIN + 0.3, r)};
        double max = Math.max(0.2, r);
        return new double[]{0.4 * max, max};
    }

    /** 闲逛落点（同 WALK 的抽法与落点检查，compose 用）；都不安全返回 null */
    static Vec3 walkGoal(Snapshot s, SkillContext c, Rng rng) {
        double[] lim = walkRange(s, c);
        Vec3 spot = s.idle.spot;
        for (int k = 0; k <= SPOT_TRIES; k++) {
            double ang = rng.nextDouble() * Math.PI * 2, d = lim[0] + rng.nextDouble() * (lim[1] - lim[0]);
            Vec3 g = new Vec3(spot.x() + Math.cos(ang) * d, s.self.pos.y(), spot.z() + Math.sin(ang) * d);
            if (clearWalk(s, g)) return g;
        }
        return null;
    }

    /** 引擎是 compose（测试用；GameTest 查默认 draw 时全部是 compose） */
    public boolean composing() {
        return compose != null;
    }

    /** 空手捶人的击退把对方推出去的水平距离上限（格；实测 ac_d1_idle_edge 2.2 格，取 2.5）。AI 助手 11-20 初值，待 O11 拟合 */
    static final double KNOCK = 2.5;

    /** 被捶的人沿「我 → 他」方向每半格到 KNOCK 都过落点检查 */
    static boolean knockSafe(Snapshot s, Snapshot.IdleView.Mate m) {
        double dx = m.eye.x() - s.self.pos.x(), dz = m.eye.z() - s.self.pos.z(), len = Math.hypot(dx, dz);
        if (len < 1e-6) return true;
        for (double d = 0.5; d <= KNOCK + 1e-9; d += 0.5)
            if (!s.idle.safe(new Vec3(m.eye.x() + dx / len * d, s.self.pos.y(), m.eye.z() + dz / len * d))) return false;
        return true;
    }

    /**
     * 闲逛是直线走过去（不寻路）：落点和路上每半格都要过落点检查，不然路线会贴着危险格擦过去（4o②）；落点再往前半格也要过
     * （作者 11-20「边上要潜行是因为士兵有小动作和人挤人，如果小动作不寻到那边的路那就行了」：小动作停下的那一步之后不能就是边）
     */
    static boolean clearWalk(Snapshot s, Vec3 goal) {
        double len = io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(s.self.pos, goal);
        int n = Math.max(1, (int) Math.ceil(len / 0.5));
        for (int i = 1; i <= n; i++) {
            double t = (double) i / n;
            Vec3 at = new Vec3(s.self.pos.x() + (goal.x() - s.self.pos.x()) * t, goal.y(), s.self.pos.z() + (goal.z() - s.self.pos.z()) * t);
            if (!s.idle.safe(at)) return false;
        }
        if (len < 1e-6) return true;
        double k = 1 + 0.5 / len;
        return s.idle.safe(new Vec3(s.self.pos.x() + (goal.x() - s.self.pos.x()) * k, goal.y(), s.self.pos.z() + (goal.z() - s.self.pos.z()) * k));
    }

    // ---------------- 走路与视角 ----------------

    private void walk(SkillRun r, SkillContext c, IntentSink out, Snapshot.SelfView self) {
        double dist = io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(self.pos, goal);
        double toGoal = Ballistics.yawTo(self.pos, goal);
        double behind = Math.abs(Angles.wrap(toGoal - heading));
        // 站在 1 × 1 柱顶（四邻都是悬崖）：不走（AC-EDGE-1，录像里柱顶的兵被空闲走下去）
        if (dist <= COAST || walking && behind > 90 || c.snap.tick >= until || c.snap.idle.perched(self.pos)) {
            // 到了（或已走过头、走不到）：松键，下一个活动
            end(c.snap, c);
            return;
        }
        // 航向锁定：只有偏得多了才重新对准（真人走直线，不每 tick 追着目标点微调）
        if (behind > REAIM) heading = toGoal;
        look(r, out, self, heading, 0);
        double err = Math.abs(Angles.wrap(heading - self.yaw));
        if (err > WALK_CONE) return;
        walking = true;
        double rad = Math.toRadians(heading);
        out.submit(Intent.of(r).put(Channel.MOVE_PLANAR, new Steer(-Math.sin(rad), Math.cos(rad))).put(Channel.SPRINT, false));
    }

    /** 看向 (yaw, pitch)：眼睛前方 8 格的点，steady（无跟踪漂移） */
    static void look(SkillRun r, IntentSink out, Snapshot.SelfView self, double yaw, double pitch) {
        lookAt(r, out, self, yaw, pitch, r.subPriority());
    }

    /** 看向 (yaw, pitch) 方向 8 格处（原版约定，pitch 正 = 低头），指定 subPriority */
    static void lookAt(SkillRun r, IntentSink out, Snapshot.SelfView self, double yaw, double pitch, int sub) {
        double y = Math.toRadians(yaw), pr = Math.toRadians(pitch);
        Vec3 dir = new Vec3(-Math.sin(y) * Math.cos(pr), -Math.sin(pr), Math.cos(y) * Math.cos(pr));
        out.submit(Intent.of(r).subPriority(sub).put(Channel.LOOK, Aim.steady(self.eye.add(dir.scale(8)))));
    }

    /** 原版 yaw 约定的方位（度）：从 a 看向 b */
    private static double clamp(double v, double max) {
        return Math.max(-max, Math.min(max, v));
    }

    /** 空闲吃一口的前提：没吃饱且快捷栏有食物（Idle / IdleCompose 同一判据，C4 constraints_audit_1212.md） */
    static boolean idleFood(Snapshot s) {
        return s.parallel == null && s.self.food < 20 && ItemUse.consumePremise(s, ItemIds.FOOD) == null
                && (!s.self.usingItem || ItemUse.consuming(s, ItemIds.FOOD));
    }

    static Intent holdMeal(SkillRun r) {
        return UseAtom.hold(r).hotbar(ItemIds.FOOD);
    }

    static void releaseMeal(Snapshot s, SkillRun r, IntentSink out) {
        if (s.parallel == null && ItemUse.consuming(s, ItemIds.FOOD)) out.submit(UseAtom.release(r));
    }
}
