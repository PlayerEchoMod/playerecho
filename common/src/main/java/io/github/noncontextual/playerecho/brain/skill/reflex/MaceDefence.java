package io.github.noncontextual.playerecho.brain.skill.reflex;

import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.data.JsonReq;
import io.github.noncontextual.playerecho.brain.core.Angles;

import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Aim;
import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.Button;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.DiveForecast;
import io.github.noncontextual.playerecho.brain.core.HotbarSlot;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.MaceWatch;
import io.github.noncontextual.playerecho.brain.core.Move;
import io.github.noncontextual.playerecho.brain.core.Range;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.StyleDrift;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.core.Dist;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.data.ProfParams;
import io.github.noncontextual.playerecho.brain.data.ResolvedProfile;
import io.github.noncontextual.playerecho.brain.skill.Interruptibility;
import io.github.noncontextual.playerecho.brain.core.Purpose;
import io.github.noncontextual.playerecho.brain.skill.Skill;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;
import io.github.noncontextual.playerecho.brain.skill.TierLerp;
import io.github.noncontextual.playerecho.brain.skill.TierTable;

import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.IntUnaryOperator;

/**
 * 防锤（design/mace_defence_drift_design.md Part A，替换 SKILLS §1.2 的 MaceThreatReact 挂点）：每个看得见的潜在砸锤者一份 MaceWatch，
 * 威胁首次成立的 tick + 本兵抽到的 r_judge 才决策一次（同一段下落只决策一次；看到他切出斧再反应一次）。
 * 档 3：按 DiveForecast 去掉不可行项，在预计受伤最小（+1 HP 内）的几项里按 maceDef 基础权重 × 每兵倍数 × 漂移抽一个；
 * 挨这一下（Ê + 致死风险）不多于应对那几 tick 少打出的伤害时不理、照常出手（不申请任何通道；UTIL1211，取代 ignoreFrac）。主手图腾是独立的一层，只在估计致死时开。
 * 低档同一套代码，只换 skills/maceDefence.json 的档参数。顶棚分支 v1 未做（恒不可行，权重随之归一掉）。
 * 一套大脑 S5 起所有单位挂同一个实例（士兵宿主）；背包里有锤时只在不在空战段、空中回正、下高处里时跑。
 * first_principles_1104 S3-2 D5：另有地面锤手一层（{@link #ground}）——水平 ground.near 格内看得见有人持锤（站地上，或风弹小跳：上冲 / 高差 ≥ hopDy 的下落）
 * 时按习惯举盾或后撤保持距离；档 &lt; 1 也有最基础的后撤。参数在 skills/maceDefence.json 的 ground 段
 */
public final class MaceDefence implements Skill {
    public enum Choice { NONE, IGNORE, SHIELD, SIDESTEP, COVER, WEB, LANDING_WEB }

    private MaceWeb web;

    public void web(MaceWeb web) { this.web = web; }
    public MaceWeb web() { return web; }

    @Override
    public String moveItem(SkillContext c) {
        return web != null && web.busy() ? web.moveItem(c.snap) : null;
    }

    /** 对照组开关（GameTest 用）：false = 不防 */
    public static boolean enabled = true;
    /** 盾生效延迟（原版 blockDelay） */
    static final int BLOCK_DELAY = io.github.noncontextual.playerecho.brain.core.Mechanics.SHIELD_DELAY;
    /** 侧闪要在接触时让他眼睛离我碰撞箱多远（触及 3.0 + 余量 0.3） */
    static final double CLEAR = DiveForecast.REACH + 0.3;
    /** 主手图腾最长拿多久、威胁结束后多久切回 */
    static final int TOTEM_MAX = 60, TOTEM_AFTER = 4;
    /** 推演连续几 tick 无接触算"明显错过" */
    static final int MISS_TICKS = 4;
    /** 看到他手持锤后多久内，他滑翔时仍按"有锤"算 */
    static final int MACE_MEMORY = 200;
    private static final Range NONE_RANGE = new Range(0, 0);

    private final Dist judge;
    private io.github.noncontextual.playerecho.brain.core.AttentionQueue attention;
    private final IntUnaryOperator turnTicks;
    private final TierTable tiers;
    private final ResolvedProfile profile;
    private final Map<Integer, MaceWatch> watches = new HashMap<>();
    private final Listener listener;

    // 当前这一段的响应
    private int activeId = -1, activeSeg;
    private long latchAt, decideAt, goAt = Long.MAX_VALUE, axeAt = Long.MAX_VALUE, totemOffAt = Long.MAX_VALUE, totemOnAt;
    private int r, missTicks, totemHome = -1, totemSlot = -1;
    private boolean decided, going, totem, axeSeenInDive, firstAction, shieldUp;
    private double etaNoise, dirX, dirZ;
    private Choice choice = Choice.NONE;
    // 0.9.4 F7 主手举盾（design/shield_axe_093.md F7）：这一段的盾在主手；举过、还没切回；举盾前选着的格；这一段结束（或放盾）的 tick
    private boolean mainShield, mainUp;
    private int shieldHome = -1;
    private long shieldOffAt = Long.MAX_VALUE;
    /** 主手盾在这一段结束后再多举几 tick（同主手图腾的收尾 TOTEM_AFTER），之后切回原格 */
    static final int SHIELD_AFTER = TOTEM_AFTER;

    /** 测试 / 统计用：每次决策与首个动作 */
    public interface Listener {
        default void latched(long tick, int r, long frame) {}

        default void decided(long tick, Choice choice, boolean totem, double damage, int eta) {}

        default void acted(long tick, Choice choice) {}

        /** 地面锤手一层（S3-2 D5）：一段里第一次动手（SHIELD = 举盾，SIDESTEP = 后撤）；hop = 当时他在小跳 */
        default void groundActed(long tick, Choice choice, boolean hop) {}

        Listener NONE = new Listener() {};
    }

    /**
     * @param judge     本兵的判断性反应 r_judge（tick）
     * @param turnTicks 本兵 AimModel 转过 a 度要几 tick
     * @param profile   本兵档案（保留给以后的 prefs 表；应对权重读习惯 maceDef.response）
     */
    /** 地面锤手一层的参数（skills/maceDefence.json 的 ground 段；缺键抛，AG1128 R6 S-T9：数值只在 JSON） */
    public record Ground(double near, double hopDy, double popVy, double keep, int backTicks, int cooldown, int forget) {
        public static Ground of(com.google.gson.JsonObject o) {
            return new Ground(JsonReq.num(o, "near"), JsonReq.num(o, "hopDy"), JsonReq.num(o, "popVy"), JsonReq.num(o, "keep"),
                    JsonReq.integer(o, "backTicks"), JsonReq.integer(o, "cooldown"), JsonReq.integer(o, "forget"));
        }

        /** 当前注册表的 ground 段 */
        public static Ground current() {
            return of(io.github.noncontextual.playerecho.brain.data.ContentRegistry.get().skill("maceDefence").json.getAsJsonObject("ground"));
        }
    }

    private Ground ground = Ground.current();
    // 地面锤手这一段：他是谁、最后看到的 tick、判断完成的 tick、后撤窗口与冷却、选了举盾还是后撤、第一次动手报过没有
    private int groundId = -1;
    private long groundSeen, groundDecideAt, groundBackUntil = Long.MIN_VALUE / 2, groundCoolUntil = Long.MIN_VALUE / 2;
    private boolean groundDecided, groundShield, groundReported;
    /** 斜走的横移方向（每段掷一次） */
    private int groundSide = 1;

    public MaceDefence(Dist judge, IntUnaryOperator turnTicks, TierTable tiers, ResolvedProfile profile, Listener listener) {
        this.judge = judge;
        this.turnTicks = turnTicks;
        this.tiers = tiers;
        this.profile = profile;
        this.listener = listener == null ? Listener.NONE : listener;
    }

    @Override
    public String id() {
        return "maceDefence";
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
        return NONE_RANGE;
    }

    @Override
    public boolean countsForNear() {
        return false;
    }

    @Override
    public SkillRun start(SkillContext c) {
        return new SkillRun(this, null, Band.REFLEX, c.regOrder, c.snap.tick, null);
    }

    @Override
    public Interruptibility interruptibility(SkillRun r) {
        return Interruptibility.ANY;
    }

    public Choice choice() {
        return choice;
    }

    public boolean active() {
        return activeId >= 0;
    }

    /**
     * 磁带 X 行（docs/design/mace_mirror.md §2）：俯冲那一层的应对（choice，主手盾举着加 +M）/ 地面锤手一层（g = 有一段，S = 举盾 / B = 后撤，
     * * = 在后撤窗口里）；只读
     */
    public String traceState(long now) {
        String air = activeId < 0 && !mainUp ? "-" : choice.name() + (mainUp ? "+M" : "");
        String gnd = groundId < 0 ? "-" : "g" + (groundShield ? "S" : "B") + (now < groundBackUntil ? "*" : "");
        return air + "/" + gnd;
    }

    /** 本兵档参数；档 0 / 关掉为 null */
    ProfParams params(HabitView h) {
        double x = TierLerp.x(h, "maceDefence", 2, 3);
        return x < 1 ? null : TierLerp.at(tiers, x);
    }

    /** 一个威胁的评估；setup = 起手预报（part 9，档 3），lx / lz = 起手预报里最坏那条俯冲的水平速度 */
    record Eval(MaceWatch w, Snapshot.ThreatView v, DiveForecast.Forecast f, int eta, boolean setup, double lx, double lz,
                DiveForecast.Body b0, double fall0, int start) {
        Eval(MaceWatch w, Snapshot.ThreatView v, DiveForecast.Forecast f, int eta) {
            this(w, v, f, eta, false, 0, 0, null, 0, 0);
        }
    }

    /** 档 3 举盾的余量（tick）：ETA ≤ 转头 + BLOCK_DELAY + 1 + SHIELD_SLACK 时才按右键 */
    static final int SHIELD_SLACK = 3;
    /** 档 3 按原版水平 ±90° 格挡判转头时留的余量（度） */
    static final double ARC_MARGIN = 15;

    @Override
    public Status tick(SkillRun run, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        long now = s.tick;
        attention = s.attention;
        // 全局开关之外再看每兵的 maceDef.off（GameTest 对照组按兵关，不碰别的测试同时在跑的兵；0.8.0 part 11）
        boolean off = !enabled || c.habit.num("maceDef.off", 0) >= 0.5;
        ProfParams p = off ? null : params(c.habit);
        boolean glideReset = p != null && p.need("glideReset") > 0;
        for (Snapshot.ThreatView v : s.threats) if (v.visible) watches.computeIfAbsent(v.id, MaceWatch::new).update(v, now, glideReset);
        for (Iterator<MaceWatch> it = watches.values().iterator(); it.hasNext(); ) {
            MaceWatch w = it.next();
            if (w.lastSeen() != now) w.update(unseen(w.id), now, glideReset);
            if (w.lastSeen() != MaceWatch.NEVER && now - w.lastSeen() > 400) it.remove();
        }
        if (p == null) {
            if (mainUp && shieldOffAt == Long.MAX_VALUE) shieldOffAt = now;
            shieldTail(s, run, out, now);
            clear();
            // 档 < 1（没关掉）：只有最基础的地面后撤（S3-2 D5）
            if (off) groundEnd();
            else ground(s, c, null, run, out, now);
            return Status.RUNNING;
        }
        // 自网后视线会丢，锤手也会先落地。已启动的反打只依赖自己的物品、位置和现场方块。
        if (web != null && web.busy()) return continueWeb(run, c, out);
        Eval best = null;
        for (MaceWatch w : watches.values()) {
            Eval e = evaluate(w, s, p, c.habit, now);
            if (e != null && (best == null || e.eta < best.eta)) best = e;
        }
        if (activeId < 0) {
            if (best == null) {
                totemTail(s, run, out, now);
                shieldTail(s, run, out, now);
                ground(s, c, p, run, out, now);
                return Status.RUNNING;
            }
            latch(best, s, c.rng, p, now);
        }
        MaceWatch w = watches.get(activeId);
        Eval cur = w == null ? null : evaluate(w, s, p, c.habit, now);
        // 结束：他落地 / 丢了 / 推演连续 MISS_TICKS tick 无接触（明显错过）
        missTicks = cur == null ? missTicks + 1 : 0;
        if (w == null || w.segment() != activeSeg || now - w.lastSeen() > MaceWatch.LOST_TICKS || decided && missTicks >= MISS_TICKS
                || !decided && cur == null) {
            end(now);
            totemTail(s, run, out, now);
            shieldTail(s, run, out, now);
            return Status.RUNNING;
        }
        if (now < decideAt) {
            shieldTail(s, run, out, now);
            return Status.RUNNING;
        }
        if (!decided) decide(cur, s, p, c, now);
        // 看到他切出斧：再反应一次（r_judge），到时盾转侧闪（时间够）或松盾
        if (choice == Choice.SHIELD && w.last() != null && "axe".equals(w.last().mainHandClass) && !axeSeenInDive) {
            axeSeenInDive = true;
            axeAt = now + Math.max(1, (int) judge.sample(c.rng));
        }
        if (choice == Choice.SHIELD && now >= axeAt) {
            Eval e = cur;
            int eta = e == null ? 0 : eta(e.eta);
            if (e != null && sidestepFeasible(e, s, eta, p, false) >= 0) {
                choice = Choice.SIDESTEP;
                direction(e, s, c, p);
                goAt = now;
            } else {
                choice = Choice.NONE;
                out.submit(Intent.of(run).band(Band.REFLEX).subPriority(1).put(Channel.MOUSE_R, Button.RELEASE));
            }
            // 主手盾：不多举，直接切回
            if (mainUp) shieldOffAt = now - SHIELD_AFTER;
            axeAt = Long.MAX_VALUE;
        }
        if (web != null && web.busy()) return continueWeb(run, c, out);
        act(cur, s, p, run, out, now);
        if (!(choice == Choice.SHIELD && mainShield)) shieldTail(s, run, out, now);
        return Status.RUNNING;
    }

    private Status continueWeb(SkillRun run, SkillContext c, IntentSink out) {
        first(c.snap.tick);
        web.tick(run, c, out);
        if (!web.busy()) end(c.snap.tick);
        return Status.RUNNING;
    }

    private static Snapshot.ThreatView unseen(int id) {
        Snapshot.ThreatView v = new Snapshot.ThreatView();
        v.id = id;
        v.visible = false;
        return v;
    }

    /** A1 / A2：这个人此刻是不是威胁；档 ≥ 2 带推演，档 1 只看高度差 + 水平距离 + 在下落 */
    Eval evaluate(MaceWatch w, Snapshot s, ProfParams p, HabitView h, long now) {
        Snapshot.ThreatView v = w.last();
        if (v == null || w.lastSeen() != now || !v.visible || v.onGround || !w.airborne()) return null;
        // 正在应对的人在空中切出斧（斧停盾 → 再切锤）照样算威胁，盾转侧闪 / 松盾由 r_judge 后的再反应处理
        // 刚用过锤、从头顶掉下来的人也算（手里此刻是矛 / 鞘翅 / 风弹，最后一刻才切锤，作者 11-16 录像 21 次里 21 次）
        boolean mace = "mace".equals(v.mainHandClass) || v.gliding && w.maceSeenAgo(now) <= MACE_MEMORY || v.maceRecent
                || w.id == activeId && "axe".equals(v.mainHandClass);
        if (!mace) return null;
        double dy = v.pos.y() - s.self.pos.y();
        if (dy < h.num("maceDef.height", 4.5)) return null;
        Vec3 vel = MaceWatch.velocity(v);
        if (p.need("forecast") <= 0) {
            double hd = Math.hypot(v.pos.x() - s.self.pos.x(), v.pos.z() - s.self.pos.z());
            if (hd > h.num("maceDef.near", 4.5) || vel.y() >= 0) return null;
            return new Eval(w, v, DiveForecast.Forecast.NONE, 0);
        }
        DiveForecast.Body diver = DiveForecast.observed(v.pos.x(), v.pos.y(), v.pos.z(), vel.x(), vel.y(), vel.z(), v.gliding);
        DiveForecast.Body me = new DiveForecast.Body(s.self.pos.x(), s.self.pos.y(), s.self.pos.z(), s.self.vel.x(), 0, s.self.vel.z());
        DiveForecast.Forecast f = DiveForecast.forecast(diver, v.gliding, v.yaw, v.pitch, w.fallEst(), me, s.self.onGround, s.self.pos.y(),
                p.need("glideBranch") > 0);
        // 推演从看到的那一帧（t − d）起算：接触离现在还剩 etaMin − d tick（真人会把自己看到的滞后算进去，档间差别在 ETA 噪声里）
        int lag = (int) (now - v.frame);
        // 弹道段（不在滑翔，或档 2 把滑翔者当弹道）留下起点，侧闪可行性按逐 tick 推演判
        if (f.threat()) return new Eval(w, v, f, Math.max(0, f.etaMin() - lag), false, 0, 0,
                v.gliding && p.need("glideBranch") > 0 ? null : diver, v.gliding ? 1 : w.fallEst(), 0);
        if (p.need("setup") <= 0) return null;
        // part 9：档 3 读起手——真实推演没有接触时，按"到顶点后朝我最坏的俯冲"算
        DiveForecast.Setup su = DiveForecast.setup(diver, w.fallEst(), me, s.self.onGround, s.self.pos.y());
        if (su == null) return null;
        return new Eval(w, v, su.forecast(), Math.max(0, su.forecast().etaMin() - lag), true, su.ux(), su.uz(), su.start(), su.fall0(), su.startTick());
    }

    /** ATTN1211 视觉搜索：屏幕上每多一个看得见的别的敌人，认出这名锤手多花的 tick（约 25 ms / 项，真人约束，不调） */
    static final double SEARCH_PER_ITEM = 0.5;

    /** 认出锤手前要在别的看得见的敌人里找的额外 tick */
    static int search(Snapshot s, int id) {
        int n = 0;
        for (Snapshot.EnemyView e : s.targets) if (e.visible && e.id != id) n++;
        return (int) Math.round(n * SEARCH_PER_ITEM);
    }

    private void latch(Eval e, Snapshot s, Rng rng, ProfParams p, long now) {
        activeId = e.w.id;
        activeSeg = e.w.segment();
        latchAt = now;
        r = Math.max(1, (int) judge.sample(rng)) + search(s, e.w.id);
        decideAt = now + r;
        // 与 TNT / 破盾等别的事件共用一个注意槽，后来的依次排
        decideAt += io.github.noncontextual.playerecho.brain.core.AttentionQueue.extra(attention, "mace", decideAt);
        r = (int) (decideAt - now);
        double sd = p.need("etaNoise");
        etaNoise = sd > 0 ? rng.nextGaussian() * sd : 0;
        decided = going = totem = axeSeenInDive = firstAction = shieldUp = mainShield = false;
        goAt = axeAt = Long.MAX_VALUE;
        missTicks = 0;
        choice = Choice.NONE;
        listener.latched(now, r, e.v.frame);
    }

    /** 本兵看到的 ETA（档 2 每段下落一份相对噪声） */
    private int eta(int eta) {
        return etaNoise == 0 ? eta : Math.max(0, (int) Math.round(eta * (1 + etaNoise)));
    }

    /** 这一下打到我身上的估计（A2）：附魔光效按档取最坏 / 当密度 V / 忽略 */
    double damage(Eval e, Snapshot s, ProfParams p) {
        double d = e.f.fallAtMin();
        Snapshot.SelfView me = s.self;
        int mode = (int) p.need("glint");
        double plain = DiveForecast.maceDamage(d, 0, 0, me.armor, me.toughness, me.protEpf, me.resistance);
        if (!e.v.glint || mode <= 0) return plain;
        double density = DiveForecast.maceDamage(d, 5, 0, me.armor, me.toughness, me.protEpf, me.resistance);
        if (mode == 1) return density;
        return Math.max(density, DiveForecast.maceDamage(d, 0, 4, me.armor, me.toughness, me.protEpf, me.resistance));
    }

    private void decide(Eval e, Snapshot s, ProfParams p, SkillContext c, long now) {
        decided = true;
        HabitView h = c.habit;
        double hp = s.self.hp + s.self.absorption;
        boolean forecast = p.need("forecast") > 0;
        double dmg = forecast ? damage(e, s, p) : Double.NaN;
        double margin = p.need("margin");
        boolean lethal = forecast && margin > 0 ? dmg * margin >= hp : hp <= h.required("offhand.totemAt");
        int eta = eta(e.eta);
        // UTIL1211：不管 = 挨这一下（含致死风险）；应对 = 举着 / 躲着的这几 tick 少打出的伤害（同需要层的期望血量差口径）
        double keep = io.github.noncontextual.playerecho.brain.skill.style.NeedValue.dealt(s) / io.github.noncontextual.playerecho.brain.skill.style.NeedValue.H
                * (Math.max(0, eta) + SHIELD_AFTER);
        double ignore = forecast ? dmg + io.github.noncontextual.playerecho.brain.skill.style.NeedValue.DEATH
                * io.github.noncontextual.playerecho.brain.skill.style.NeedValue.death(dmg * Math.max(1, margin), hp) : Double.POSITIVE_INFINITY;
        int select = (int) p.need("select");
        Map<String, Double> feasible = new LinkedHashMap<>();
        Map<String, Double> hurt = new HashMap<>();
        boolean webKit = forecast && web != null && s.inv.has(ItemIds.COBWEB);
        if (webKit) {
            direction(e, s, c, p);
            web.offer(e, c, eta, dmg, dirX, dirZ, turnTicks, feasible, hurt);
        }
        double bestCost = Math.min(0, hurt.values().stream().mapToDouble(Double::doubleValue).min().orElse(0));
        if (forecast && ignore <= keep + bestCost) {
            choice = Choice.IGNORE;
            listener.decided(now, choice, false, dmg, eta);
            return;
        }
        boolean main = mainShield(s, e, h, p, now) >= 0 && (select == 2 || eta >= mainLead(e.setup ? 0 : shieldTurn(s, e, p)));
        // 没有可行网路线时保留原主手盾优先规则。
        if (main && feasible.isEmpty()) {
            mainShield = true;
            choice = Choice.SHIELD;
            listener.decided(now, choice, false, dmg, eta);
            return;
        }
        if (main || shieldUsable(s, e, h, p, now) && (select == 2 || eta >= (e.setup ? 0 : shieldTurn(s, e, p)) + BLOCK_DELAY + 1)) {
            feasible.put("shield", 1.0);
            hurt.put("shield", 0.0);
        }
        if (!webKit) direction(e, s, c, p);
        int spare = sidestepFeasible(e, s, eta, p, e.setup);
        if (spare >= 0 || select == 2 && safeAhead(s, dirX, dirZ)) {
            feasible.put("sidestep", 1.0);
            hurt.put("sidestep", spare >= 2 || !forecast ? 0.0 : dmg);
        }
        if (select == 0 && !hurt.isEmpty()) {
            // 基础权重为 0 的做法不在本兵的手法里（part 9）：先去掉，免得"最优"只剩它、抽签落空成 NONE
            Map<String, Double> base = response(h);
            hurt.keySet().removeIf(k -> base.getOrDefault(k, 0.0) <= 0);
            feasible.keySet().removeIf(k -> base.getOrDefault(k, 0.0) <= 0);
            double min = hurt.values().stream().mapToDouble(Double::doubleValue).min().orElse(0);
            hurt.forEach((k, v) -> {
                if (v > min + 1) feasible.remove(k);
            });
        }
        String pick = draw(feasible, s, h, c.rng);
        choice = pick == null ? Choice.NONE : switch (pick) {
            case "web" -> Choice.WEB;
            case "landingWeb" -> Choice.LANDING_WEB;
            case "shield" -> Choice.SHIELD;
            case "sidestep" -> Choice.SIDESTEP;
            default -> Choice.COVER;
        };
        mainShield = main && choice == Choice.SHIELD;
        if (choice == Choice.WEB || choice == Choice.LANDING_WEB) {
            web.start(c, choice == Choice.WEB, eta);
            listener.decided(now, choice, false, dmg, eta);
            return;
        }
        if (choice == Choice.SIDESTEP) {
            boolean late = p.need("late") > 0;
            goAt = late ? Long.MAX_VALUE : now + (int) (p.tier() == 2 ? h.num("maceDef.lateness", 0) : 0);
        }
        // 主手图腾：估计致死 ∧ 副手不是图腾 ∧ 快捷栏有图腾 ∧ 每兵 mainTotemUse 掷中（每段下落一次）
        totemSlot = s.inv.slotOf(ItemIds.TOTEM);
        if (lethal && !ItemIds.TOTEM.equals(s.inv.offhand) && totemSlot >= 0 && c.rng.nextDouble() < h.num("maceDef.mainTotemUse", 0)) {
            totem = true;
            totemHome = s.inv.selected;
            totemOnAt = now;
            totemOffAt = Long.MAX_VALUE;
        }
        listener.decided(now, choice, totem, dmg, eta);
    }

    /** 基础权重（习惯 maceDef.response，已乘每兵倍数）× 漂移，只在可行项里归一抽 */
    private String draw(Map<String, Double> feasible, Snapshot s, HabitView h, Rng rng) {
        if (feasible.isEmpty()) return null;
        return pick(feasible.keySet(), response(h), s.driftK * s.driftS, h, rng);
    }

    /** 本兵的应对基础权重 maceDef.response.*（已乘 ChoiceDraw 每兵倍数） */
    public static Map<String, Double> response(HabitView h) {
        Map<String, Double> w = new LinkedHashMap<>();
        for (String k : RESPONSES) w.put(k, h.num("maceDef.response." + k, 0));
        return w;
    }

    public static final java.util.List<String> RESPONSES = java.util.List.of("sidestep", "shield", "cover", "web", "landingWeb");

    /** AC-MDEF-10 ③ / AC-DRIFT-3：可行项 × 基础权重 × exp(k·s·tag) 归一后抽一个；全为 0 返回 null */
    public static String pick(Set<String> feasible, Map<String, Double> base, double ks, HabitView h, Rng rng) {
        Map<String, Double> w = new LinkedHashMap<>();
        for (String k : feasible) w.put(k, base.getOrDefault(k, 0.0));
        w = StyleDrift.weigh(w, ks, h, "maceDef");
        double sum = 0;
        for (double v : w.values()) sum += v;
        if (!(sum > 0)) return null;
        double x = rng.nextDouble() * sum;
        String last = null;
        for (Map.Entry<String, Double> en : w.entrySet()) {
            if (en.getValue() <= 0) continue;
            last = en.getKey();
            x -= en.getValue();
            if (x < 0) return last;
        }
        return last;
    }

    /** 盾可用：副手是盾、不在冷却、没在吃 / 用别的；斧的记忆按档（档 1 只看当前手持） */
    private static boolean shieldUsable(Snapshot s, Eval e, HabitView h, ProfParams p, long now) {
        if (!ItemIds.SHIELD.equals(s.inv.offhand) || s.self.itemCooldowns.containsKey(ItemIds.SHIELD)) return false;
        if (s.self.usingItem && !ItemIds.SHIELD.equals(s.self.activeItem)) return false;
        if ("axe".equals(e.v.mainHandClass)) return false;
        double mem = p.need("axeMemory");
        return mem <= 0 || e.w.axeSeenAgo(now) > mem;
    }

    /**
     * F7 主手盾至少要提前几 tick 按下：原版只看命中那一 tick 的头偏航与已举的 tick 数（F7.1），转头与举盾同时做，
     * 取 max(转头, BLOCK_DELAY) + 1（副手盾那一路照旧按先转后举相加，未改）
     */
    static int mainLead(int turn) {
        return Math.max(turn, BLOCK_DELAY) + 1;
    }

    /**
     * F7 主手举盾的物品前提（时间由 decide 另判）：副手不是盾、快捷栏有盾且不在冷却、没在用别的物品、他此刻没拿斧且过了本档的斧记忆、
     * 每兵习惯 maceShield.use。成立返回盾格，否则 −1
     */
    static int mainShield(Snapshot s, Eval e, HabitView h, ProfParams p, long now) {
        // F7 / S2c §2.5
        boolean host = ItemIds.TOTEM.equals(OffhandHome.of(s, h).item()) || ItemIds.TOTEM.equals(s.inv.offhand) || h.required("maceShield.use") >= 1.5;
        if (!host || ItemIds.SHIELD.equals(s.inv.offhand) || h.required("maceShield.use") < 0.5) return -1;
        int slot = s.inv.slotOf(ItemIds.SHIELD);
        if (slot < 0 || slot > 8 || s.self.itemCooldowns.containsKey(ItemIds.SHIELD)) return -1;
        if (s.self.usingItem && !ItemIds.SHIELD.equals(s.self.activeItem)) return -1;
        if ("axe".equals(e.v.mainHandClass)) return -1;
        double mem = p.need("axeMemory");
        return mem <= 0 || e.w.axeSeenAgo(now) > mem ? slot : -1;
    }

    /**
     * 举盾前要转几 tick。档 3（shieldArc）按原版：格挡只看头偏航与"来源 − 我"的水平夹角 ≤ 90°（LivingEntity.getDamageBlockedAmount，
     * part 9 javap），只转超出 90° − ARC_MARGIN 的偏航；低档按"转到看着他（含仰角）"
     */
    private int shieldTurn(Snapshot s, Eval e, ProfParams p) {
        Vec3 to = e.v.pos.add(new Vec3(0, e.v.eyeHeight, 0)).sub(s.self.eye);
        double yaw = Ballistics.yawTo(to.x(), to.z());
        double a;
        if (p.need("shieldArc") > 0) {
            double[] d = blockDir(e, s);
            a = Math.max(0, Math.abs(Angles.wrap(Ballistics.yawTo(d[0], d[1]) - s.self.yaw)) - (90 - ARC_MARGIN));
            if (a <= 0) return 0;
        } else {
            double pitch = Ballistics.pitchTo(to.x(), to.y(), to.z());
            a = Math.hypot(Angles.wrap(yaw - s.self.yaw), pitch - s.self.pitch);
        }
        return turnTicks.applyAsInt((int) Math.ceil(a));
    }

    /**
     * 格挡要朝的水平方向（单位向量）：原版拿伤害来源（他）在接触那一 tick 的位置判 ±90°，所以朝预测接触时他的位置；
     * 接触点几乎在头顶（水平 &lt; 0.001 格）时朝他此刻的方向
     */
    static double[] blockDir(Eval e, Snapshot s) {
        double hx, hz;
        if (e.f.threat()) {
            DiveForecast.Contact k = e.f.first();
            hx = k.x() - k.mx();
            hz = k.z() - k.mz();
        } else {
            hx = hz = 0;
        }
        if (Math.hypot(hx, hz) < 1e-3) {
            hx = e.v.pos.x() - s.self.pos.x();
            hz = e.v.pos.z() - s.self.pos.z();
        }
        double l = Math.hypot(hx, hz);
        return l < 1e-9 ? new double[]{0, 1} : new double[]{hx / l, hz / l};
    }

    /** 侧闪方向：垂直于他的水平速度、朝离接触点远的一侧且安全；他几乎竖直落时径向远离；档 ≤ 2 加方向误差 */
    private void direction(Eval e, Snapshot s, SkillContext c, ProfParams p) {
        double ax = s.self.pos.x() - (e.f.threat() ? e.f.first().x() : e.v.pos.x());
        double az = s.self.pos.z() - (e.f.threat() ? e.f.first().z() : e.v.pos.z());
        // 起手预报：他此刻的速度（悬停时为 0）不代表俯冲方向，用最坏那条俯冲的水平速度
        Vec3 v = e.setup ? new Vec3(e.lx, 0, e.lz) : MaceWatch.velocity(e.v);
        double hs = Math.hypot(v.x(), v.z());
        double dx, dz;
        if (hs > 0.05) {
            dx = -v.z() / hs;
            dz = v.x() / hs;
            if (dx * ax + dz * az < 0 || !safeAhead(s, dx, dz)) {
                dx = -dx;
                dz = -dz;
            }
        } else {
            double al = Math.hypot(ax, az);
            if (al < 0.3) {
                double yaw = Math.toRadians(s.self.yaw);
                dx = -Math.cos(yaw);
                dz = -Math.sin(yaw);
            } else {
                dx = ax / al;
                dz = az / al;
            }
        }
        double sd = p.need("dirSd");
        if (sd > 0 && c != null) {
            double t = Math.toRadians(c.rng.nextGaussian() * sd);
            double nx = dx * Math.cos(t) - dz * Math.sin(t), nz = dx * Math.sin(t) + dz * Math.cos(t);
            dx = nx;
            dz = nz;
        }
        dirX = dx;
        dirZ = dz;
    }

    /** 往 (dx, dz) 走 1、2、3 格的落点都安全（宿主的落点检查：危险格、会摔、边缘） */
    static boolean safeAhead(Snapshot s, double dx, double dz) {
        for (int k = 1; k <= 3; k++)
            if (!s.idle.safe(new Vec3(s.self.pos.x() + dx * k, s.self.pos.y(), s.self.pos.z() + dz * k))) return false;
        return true;
    }

    /**
     * 侧闪的余量（tick，&lt; 0 = 来不及或路线不安全）：要走的水平位移 Δ、转身 + 疾跑起步走完 Δ 的 tick 与 ETA − 1 比。
     * prepared = 起手威胁：转身在他下落前做完，不计（part 9 §2，AI 助手代定）
     */
    private int sidestepFeasible(Eval e, Snapshot s, int eta, ProfParams p, boolean prepared) {
        if (!e.f.threat() || !safeAhead(s, dirX, dirZ)) return -1;
        int turn = prepared ? 0 : turnTicks.applyAsInt((int) Math.ceil(Math.abs(Angles.wrap(Ballistics.yawTo(dirX, dirZ) - s.self.yaw))));
        if (e.b0 == null || p.need("etaNoise") > 0) return eta - 1 - turn - moveTicks(need(e, s), s);
        // 档 3（无 ETA 噪声）：逐 tick 推演他的弹道与我的疾跑，余量 = 最晚还能等几 tick 起步仍全程无接触
        int lag = Math.max(0, e.f.etaMin() - e.eta);
        DiveForecast.Body me = new DiveForecast.Body(s.self.pos.x(), s.self.pos.y(), s.self.pos.z(), s.self.vel.x(), 0, s.self.vel.z());
        int latest = -1;
        for (int x = 0; x <= Math.max(eta, 0); x++) {
            if (!DiveForecast.escapes(e.b0, e.fall0, e.start, me, dirX, dirZ, lag + turn + x, s.self.pos.y())) break;
            latest = x;
        }
        return latest;
    }

    /**
     * 要多走的水平距离（part 9 §4 落地口径）：人让开后接触会推迟、他更低，平地上他的眼睛最终穿过我碰撞箱的高度，
     * 所以竖直差按 0：中心水平净距要 CLEAR + 半宽，减去预测接触时的水平距离
     */
    static double need(Eval e, Snapshot s) {
        DiveForecast.Contact k = e.f.first();
        double sep = Math.hypot(k.x() - k.mx(), k.z() - k.mz());
        return Math.max(0, CLEAR + DiveForecast.HALF - sep);
    }

    /** 疾跑从当前速度起走 dist 格要几 tick（地面：位移 = v + 0.13，v ← (v + 0.13)·0.546） */
    static int moveTicks(double dist, Snapshot s) {
        double v = Math.hypot(s.self.vel.x(), s.self.vel.z()), d = 0;
        int n = 0;
        while (d < dist && n < 60) {
            d += v + 0.13;
            v = (v + 0.13) * DiveForecast.GROUND_DECAY;
            n++;
        }
        return n;
    }

    private void act(Eval cur, Snapshot s, ProfParams p, SkillRun run, IntentSink out, long now) {
        Snapshot.ThreatView v = watches.get(activeId).last();
        switch (choice) {
            case SHIELD -> {
                int slot = mainShield ? s.inv.slotOf(ItemIds.SHIELD) : -1;
                boolean usable = !s.self.itemCooldowns.containsKey(ItemIds.SHIELD) && (mainShield ? slot >= 0 && slot <= 8 : ItemIds.SHIELD.equals(s.inv.offhand));
                if (!usable && mainShield) {
                    // 主手盾没了（被换走 / 进冷却）：这一段不再举，收尾切回
                    choice = Choice.NONE;
                    if (mainUp) shieldOffAt = now - SHIELD_AFTER;
                }
                if (usable) {
                    Vec3 eye = v.pos.add(new Vec3(0, v.eyeHeight, 0));
                    // 档 3（late）：先盯住他，ETA 到"转头 + 5 + 1 + 余量"才举，举起后一直举到这段结束
                    if (!shieldUp && (p.need("late") <= 0 || cur == null || s.self.usingItem && ItemIds.SHIELD.equals(s.self.activeItem)
                            || eta(cur.eta) <= (mainShield ? mainLead(shieldTurn(s, cur, p)) : shieldTurn(s, cur, p) + BLOCK_DELAY + 1) + SHIELD_SLACK)) shieldUp = true;
                    // 档 3（shieldArc）：偏航朝预测接触时他的水平位置（原版按来源位置判 ±90°，他落到头顶略过时在身后），俯仰微抬；低档盯他的眼睛
                    Aim look;
                    if (p.need("shieldArc") > 0 && cur != null) {
                        double[] d = blockDir(cur, s);
                        look = Aim.steady(s.self.eye.add(new Vec3(d[0] * 4, 2, d[1] * 4)));
                    } else {
                        look = Aim.track(eye, Aim.angularRadius(0.3, Math.max(0.5, eye.sub(s.self.eye).length())));
                    }
                    Intent it = Intent.of(run).band(Band.REFLEX).subPriority(1).put(Channel.LOOK, look);
                    if (shieldUp) {
                        if (mainShield) {
                            // 同一 tick 选盾格 + 按右键（输入层先选格后右键）
                            if (!mainUp) {
                                mainUp = true;
                                shieldHome = s.inv.selected == slot ? -1 : s.inv.selected;
                            }
                            shieldOffAt = Long.MAX_VALUE;
                            it.put(Channel.HOTBAR, new HotbarSlot(slot));
                        }
                        it.put(Channel.MOUSE_R, Button.HOLD);
                        it.minHold = true;
                    }
                    out.submit(it);
                    first(now);
                }
            }
            case SIDESTEP -> {
                if (!going && goAt == Long.MAX_VALUE && cur != null) {
                    // 档 3 最晚还来得及才起步；他换了甲（不再滑翔）弹道定死后，过了 t_go 立即走
                    int spare = sidestepFeasible(cur, s, eta(cur.eta), p, false);
                    if (spare <= 0 || !cur.v.gliding && spare <= 1) goAt = now;
                }
                if (now >= goAt && !going) {
                    going = true;
                    // 档 3：起步时按当前（真实推演优先）重算方向
                    if (p.need("late") > 0 && cur != null && !cur.setup) direction(cur, s, null, p);
                }
                if (!going && p.need("late") > 0 && safeAhead(s, dirX, dirZ)) {
                    // 等起步时先转向逃跑方向（准备，不算首个动作）
                    Vec3 at = s.self.eye.add(new Vec3(dirX * 8, 0, dirZ * 8));
                    out.submit(Intent.of(run).band(Band.ESCAPE).subPriority(3).put(Channel.LOOK, Aim.steady(at)));
                }
                if (going && safeAhead(s, dirX, dirZ)) {
                    Vec3 at = s.self.eye.add(new Vec3(dirX * 8, 0, dirZ * 8));
                    out.submit(Intent.of(run).band(Band.ESCAPE).subPriority(3).put(Channel.LOOK, Aim.steady(at))
                            .put(Channel.MOVE_PLANAR, new Move(1, 0)).put(Channel.SPRINT, Boolean.TRUE));
                    first(now);
                }
            }
            default -> {}
        }
        if (totem) totemHold(s, run, out, now);
    }

    private void first(long now) {
        if (firstAction) return;
        firstAction = true;
        listener.acted(now, choice);
    }

    /** 主手图腾层：拿着直到威胁结束后 TOTEM_AFTER tick 或拿满 TOTEM_MAX；副手已是图腾（TotemSwap 换上了）就关 */
    private void totemHold(Snapshot s, SkillRun run, IntentSink out, long now) {
        if (ItemIds.TOTEM.equals(s.inv.offhand) || now - totemOnAt > TOTEM_MAX) {
            release(now);
            return;
        }
        int slot = s.inv.slotOf(ItemIds.TOTEM);
        if (slot < 0) return;
        totemSlot = slot;
        // sub −1：低于 TotemSwap（副手换图腾优先，换上后本层自动关）
        out.submit(Intent.of(run).band(Band.REFLEX).subPriority(-1).put(Channel.HOTBAR, new HotbarSlot(slot)));
        if (choice != Choice.SHIELD && choice != Choice.SIDESTEP) first(now);
    }

    private void release(long now) {
        totem = false;
        if (totemHome >= 0) totemOffAt = now;
    }

    /** 威胁结束后：图腾再拿 TOTEM_AFTER tick，然后切回原格（切到为止，最多 3 tick） */
    private void totemTail(Snapshot s, SkillRun run, IntentSink out, long now) {
        if (totem) {
            if (now - totemOnAt > TOTEM_MAX || now >= totemOffAt + TOTEM_AFTER || ItemIds.TOTEM.equals(s.inv.offhand)) {
                totem = false;
                totemOffAt = now;
            } else {
                int slot = s.inv.slotOf(ItemIds.TOTEM);
                if (slot >= 0) out.submit(Intent.of(run).band(Band.REFLEX).subPriority(-1).put(Channel.HOTBAR, new HotbarSlot(slot)));
                return;
            }
        }
        if (totemHome < 0) return;
        if (s.inv.selected == totemHome || now - totemOffAt > 3) {
            totemHome = -1;
            return;
        }
        out.submit(Intent.of(run).band(Band.REFLEX).subPriority(-1).put(Channel.HOTBAR, new HotbarSlot(totemHome)));
    }

    /**
     * F7 主手盾的收尾：这一段结束（或放盾）后再按 SHIELD_AFTER tick，然后切回举盾前选着的格（切到为止，最多 3 tick）；
     * 举盾时选着的就是盾格的，只松右键
     */
    private void shieldTail(Snapshot s, SkillRun run, IntentSink out, long now) {
        if (!mainUp) return;
        if (shieldOffAt == Long.MAX_VALUE) shieldOffAt = now;
        int slot = s.inv.slotOf(ItemIds.SHIELD);
        if (now < shieldOffAt + SHIELD_AFTER && slot >= 0 && slot <= 8 && !s.self.itemCooldowns.containsKey(ItemIds.SHIELD)) {
            Intent it = Intent.of(run).band(Band.REFLEX).subPriority(1).put(Channel.HOTBAR, new HotbarSlot(slot)).put(Channel.MOUSE_R, Button.HOLD);
            it.minHold = true;
            out.submit(it);
            return;
        }
        long since = now - (shieldOffAt + SHIELD_AFTER);
        if (shieldHome < 0 || s.inv.selected == shieldHome || since > 3) {
            if (shieldHome < 0) out.submit(Intent.of(run).band(Band.REFLEX).subPriority(-1).put(Channel.MOUSE_R, Button.RELEASE));
            mainUp = false;
            shieldHome = -1;
            shieldOffAt = Long.MAX_VALUE;
            return;
        }
        out.submit(Intent.of(run).band(Band.REFLEX).subPriority(-1).put(Channel.HOTBAR, new HotbarSlot(shieldHome)).put(Channel.MOUSE_R, Button.RELEASE));
    }

    /** 水平 ground.near 格内、看得见、主手锤的最近一名（地面的或在小跳里的） */
    Snapshot.ThreatView groundThreat(Snapshot s) {
        Snapshot.ThreatView best = null;
        double bestD = Double.POSITIVE_INFINITY;
        for (java.util.List<Snapshot.ThreatView> l : java.util.List.of(s.groundThreats, s.threats))
            for (Snapshot.ThreatView v : l) {
                if (!v.visible || !"mace".equals(v.mainHandClass)) continue;
                double d = Math.hypot(v.pos.x() - s.self.pos.x(), v.pos.z() - s.self.pos.z());
                if (d <= ground.near && d < bestD) {
                    bestD = d;
                    best = v;
                }
            }
        return best;
    }

    /**
     * 风弹小跳：离地、高差在俯冲那一层的门（maceDef.height）以下，且在上冲（竖直速度 ≥ popVy、按原版弹道推的顶点也到不了那道门——到得了的
     * 归俯冲那一层管，它的推演判"明显错过 / 伤害轻"时不理，这里不另起反应）或比我高 ≥ hopDy 在下落
     */
    boolean hop(Snapshot.ThreatView v, Snapshot s, double height) {
        double vy = v.vel.y(), dy = v.pos.y() - s.self.pos.y();
        if (v.onGround || dy >= height) return false;
        if (vy < 0) return dy >= ground.hopDy;
        return vy >= ground.popVy && apex(dy, vy) < height;
    }

    /** 从高差 dy、竖直速度 vy 按原版弹道（DiveForecast）推到顶点的高差 */
    static double apex(double dy, double vy) {
        DiveForecast.Body b = new DiveForecast.Body(0, dy, 0, 0, vy, 0);
        for (int k = 0; k < 60 && b.vy() > 0; k++) b = DiveForecast.ballisticStep(b);
        return b.y();
    }

    /**
     * 地面锤手一层（S3-2 D5）：看到之后过 r_judge 判断一次——副手盾可用且档 ≥ 1 时按习惯 maceDef.response.shield 对 sidestep（后撤）的权重抽，
     * 否则后撤。他在小跳时一直应对；站地上时只在后撤窗口（backTicks）里应对，之后冷却 cooldown tick，免得整场只退不打。
     * 后撤 = 看着他倒退到水平 keep 格外，身后 1–3 格不安全就不退（举得起盾时改举盾）。p 为 null = 档 &lt; 1，只后撤
     */
    void ground(Snapshot s, SkillContext c, ProfParams p, SkillRun run, IntentSink out, long now) {
        Snapshot.ThreatView v = groundThreat(s);
        if (v == null) {
            if (groundId >= 0 && now - groundSeen > ground.forget) groundEnd();
            return;
        }
        if (v.id != groundId) {
            // 一段从看到他站在地上（4 格内持锤）开始；一直在空中的人（从高处俯冲下来）归俯冲那一层
            if (!v.onGround) return;
            groundEnd();
            groundId = v.id;
            groundDecideAt = now + Math.max(1, (int) judge.sample(c.rng));
        }
        groundSeen = now;
        // 档 < 1 没有俯冲那一层，小跳多高都归这里
        double height = p == null ? Double.POSITIVE_INFINITY : c.habit.num("maceDef.height", 4.5);
        if (now < groundDecideAt) return;
        boolean shieldOk = p != null && ItemIds.SHIELD.equals(s.inv.offhand) && !s.self.itemCooldowns.containsKey(ItemIds.SHIELD)
                && !(s.self.usingItem && !ItemIds.SHIELD.equals(s.self.activeItem));
        if (!groundDecided) {
            groundDecided = true;
            double ws = shieldOk ? Math.max(0, c.habit.required("maceDef.response.shield")) : 0;
            double wb = p == null ? 1 : Math.max(0, c.habit.required("maceDef.response.sidestep"));
            groundShield = ws > 0 && (wb <= 0 || c.rng.nextDouble() * (ws + wb) < ws);
            groundSide = c.rng.nextDouble() < 0.5 ? -1 : 1;
        }
        boolean hop = hop(v, s, height);
        if (!hop) {
            // 不在小跳：只有他站在地上时按后撤窗口应对（起跳后高到俯冲那一层的门、或下落还没到 hopDy 的，不另起反应）
            if (!v.onGround) return;
            if (now >= groundCoolUntil && now >= groundBackUntil) {
                groundBackUntil = now + ground.backTicks;
                groundCoolUntil = groundBackUntil + ground.cooldown;
            }
            if (now >= groundBackUntil) return;
        }
        double dx = s.self.pos.x() - v.pos.x(), dz = s.self.pos.z() - v.pos.z(), d = Math.hypot(dx, dz);
        Vec3 eye = v.pos.add(new Vec3(0, v.eyeHeight, 0));
        // 作者 11-04「走位的话跑跳跳到背后，横向斜走也行」：他已起跳 → 朝他身后疾跑跳、从弹道底下穿过去（对穿，相对速度相加）；
        // 他还站在地上 → 后退加横移斜着走开（正后方退一路在他弹道线上，跳砸水平比后退快）
        if (!groundShield && hop && d > 1e-3) {
            Vec3 behind = new Vec3(v.pos.x() - dx / d * ground.keep, s.self.eye.y(), v.pos.z() - dz / d * ground.keep);
            out.submit(Intent.of(run).band(Band.ESCAPE).subPriority(3).put(Channel.LOOK, Aim.steady(behind))
                    .put(Channel.MOVE_PLANAR, new Move(1, 0)).put(Channel.SPRINT, Boolean.TRUE).put(Channel.JUMP, s.self.onGround));
            groundFirst(now, Choice.SIDESTEP, hop);
            return;
        }
        boolean back = !groundShield && d < ground.keep && (d < 1e-3 || safeAhead(s, dx / d, dz / d));
        if (back) {
            out.submit(Intent.of(run).band(Band.ESCAPE).subPriority(3).put(Channel.LOOK, Aim.steady(eye))
                    .put(Channel.MOVE_PLANAR, new Move(-1, groundSide)).put(Channel.SPRINT, Boolean.FALSE));
            groundFirst(now, Choice.SIDESTEP, hop);
        } else if (shieldOk && (groundShield || d < ground.keep)) {
            Intent it = Intent.of(run).band(Band.REFLEX).subPriority(1)
                    .put(Channel.LOOK, Aim.track(eye, Aim.angularRadius(0.3, Math.max(0.5, eye.sub(s.self.eye).length()))))
                    .put(Channel.MOUSE_R, Button.HOLD);
            it.minHold = true;
            out.submit(it);
            groundFirst(now, Choice.SHIELD, hop);
        }
    }

    private void groundFirst(long now, Choice c, boolean hop) {
        if (groundReported) return;
        groundReported = true;
        listener.groundActed(now, c, hop);
    }

    private void groundEnd() {
        groundId = -1;
        groundDecided = groundShield = groundReported = false;
        groundBackUntil = groundCoolUntil = Long.MIN_VALUE / 2;
    }

    private void end(long now) {
        io.github.noncontextual.playerecho.brain.core.AttentionQueue.clear(attention, "mace");
        activeId = -1;
        choice = Choice.NONE;
        going = false;
        mainShield = false;
        if (mainUp && shieldOffAt == Long.MAX_VALUE) shieldOffAt = now;
        if (totem) totemOffAt = now;
    }

    private void clear() {
        if (web != null) web.reset();
        activeId = -1;
        choice = Choice.NONE;
        mainShield = false;
        totem = false;
        totemHome = -1;
    }
}
