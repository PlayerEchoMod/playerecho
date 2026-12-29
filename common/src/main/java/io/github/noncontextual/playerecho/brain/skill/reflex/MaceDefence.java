package io.github.noncontextual.playerecho.brain.skill.reflex;

import io.github.noncontextual.playerecho.brain.skill.style.NeedValue;
import io.github.noncontextual.playerecho.brain.core.MotionPath;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.skill.MainHandShield;
import io.github.noncontextual.playerecho.brain.core.Arbiter;
import io.github.noncontextual.playerecho.brain.core.AtomResult;
import io.github.noncontextual.playerecho.brain.core.ShieldFront;
import io.github.noncontextual.playerecho.brain.core.Angles;

import io.github.noncontextual.playerecho.brain.core.GroundSpot;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.ItemUse;
import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.Button;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.DiveForecast;
import io.github.noncontextual.playerecho.brain.core.HotbarSlot;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.MaceWatch;
import io.github.noncontextual.playerecho.brain.core.NeedLayer;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.WeightedChoice;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.core.Dist;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.data.PerRegistry;
import io.github.noncontextual.playerecho.brain.data.ProfParams;
import io.github.noncontextual.playerecho.brain.data.ResolvedProfile;
import io.github.noncontextual.playerecho.brain.skill.Skill;
import io.github.noncontextual.playerecho.brain.skill.MaceCounter;
import io.github.noncontextual.playerecho.brain.skill.escape.PearlPlan;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;
import io.github.noncontextual.playerecho.brain.skill.TierLerp;
import io.github.noncontextual.playerecho.brain.skill.TierTable;

import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntUnaryOperator;

/**
 * 防锤（design/mace_defence_drift_design.md Part A，替换 SKILLS §1.2 的 MaceThreatReact 挂点）：每个看得见的潜在砸锤者一份 MaceWatch，
 * 威胁首次成立的 tick + 本兵抽到的 r_judge 才决策。所有档同一条路：每一招折成这一下挨完净亏多少血，亏得最少的先做，动手之前每 tick 重想。
 * 不爱用的招多扣一点使用代价（maceDef.response）。档只管看到得多晚、预报多准、往哪边躲偏多少（skills/maceDefence.json）。
 * 一套大脑 S5 起所有单位挂同一个实例（士兵宿主）；背包里有锤时只在不在空战段、空中回正、下高处里时动手，注意来锤（{@link #observe}）一直在做。
 */
public final class MaceDefence implements Skill {
    public enum Choice { NONE, IGNORE, SHIELD, SIDESTEP, WEB, LANDING_WEB, LUNGE, PEARL, CLIMB, INTERCEPT, WIND }

    private MaceCounter air = MaceCounter.NONE;

    public void air(MaceCounter a) {
        air = a;
    }

    private long evadeUntil;
    MaceWind.Shot windShot;
    boolean stabbed;
    PearlPlan.Destination pearlLanding;

    void reconsiderEvade() { decided = going = false; }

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
    // CONTACT1228
    static final int MISS_TICKS = (int) Snapshot.EnemyView.CLIENT_LAG + 1;

    final Dist judge;
    private io.github.noncontextual.playerecho.brain.core.AttentionQueue attention;
    final IntUnaryOperator turnTicks;
    private final TierTable tiers;
    private final ResolvedProfile profile;
    final Map<Integer, MaceWatch> watches = new HashMap<>();
    final Listener listener;

    // 当前这一段的响应
    int activeId = -1, activeSeg;
    long latchAt, decideAt, axeAt = Long.MAX_VALUE, totemOffAt = Long.MAX_VALUE, totemUntil;
    private int r, missTicks, totemHome = -1, totemSlot = -1;
    boolean decided, going, totem, axeSeenInDive, firstAction, shieldUp;
    /** 这一段里预计时间估偏的比例、躲的方向偏的角度（弧度） */
    double etaNoise, dirErr, dirX, dirZ;
    Choice choice = Choice.NONE;
    // 0.9.4 F7 主手举盾（design/shield_axe_093.md F7）：这一段的盾在主手；举过、还没切回；举盾前选着的格；这一段结束（或放盾）的 tick
    boolean mainShield;
    final MainHandShield handShield = new MainHandShield();
    static final int SHIELD_AFTER = MainHandShield.AFTER;

    private static int shieldAfter(Snapshot s) {
        return s.mace.carries ? 0 : SHIELD_AFTER;
    }

    /** 测试 / 统计用：每次决策与首个动作 */
    public interface Listener {
        default void latched(long tick, int r, long frame) {}

        default void decided(long tick, Choice choice, boolean totem, double damage, int eta) {}

        default void acted(long tick, Choice choice) {}

        Listener NONE = new Listener() {};
    }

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
    public boolean ready(SkillContext c) {
        return true;
    }

    @Override
    public SkillRun start(SkillContext c) {
        return new SkillRun(this, null, Band.REFLEX, c.regOrder, c.snap.tick, null);
    }

    public Choice choice() {
        return choice;
    }

    public boolean active() {
        return activeId >= 0;
    }

    /** WIND1218：正在躲 / 举盾，还没扔出去的风弹、珍珠让路 */
    public boolean responding() {
        return activeId >= 0 && decided && (choice == Choice.SIDESTEP && going || choice == Choice.SHIELD && shieldUp
                || (choice == Choice.LUNGE || choice == Choice.PEARL || choice == Choice.WIND) && going);
    }

    /** 磁带 X 行（docs/design/mace_mirror.md §2）：这一段的应对，主手盾举着加 +M；只读 */
    public String traceState() {
        return activeId < 0 && !handShield.up() ? "-" : choice.name() + (handShield.up() ? "+M" : "");
    }

    /** 本兵档参数；档 0 / 关掉为 null */
    ProfParams params(HabitView h) {
        double x = TierLerp.x(h, "maceDefence", 2, 3);
        return x < 1 ? null : TierLerp.at(tiers, x);
    }

    /** 一个威胁的评估；setup = 起手预报（part 9，档 3），lx / lz = 起手预报里最坏那条俯冲的水平速度 */
    record Eval(MaceWatch w, Snapshot.ThreatView v, DiveForecast.Forecast f, int eta, boolean setup, double lx, double lz, DiveForecast.Body b0) {
        Eval(MaceWatch w, Snapshot.ThreatView v, DiveForecast.Forecast f, int eta) {
            this(w, v, f, eta, false, 0, 0, null);
        }

        // LATEGUARD1228
        int totemTicks(int through) {
            return Math.max(through, f.etaMax()) + AtomResult.REPORT_TICKS;
        }
    }

    // CHAIN1223
    private long observedAt = Long.MIN_VALUE;
    private Eval current;
    private ProfParams observedParams;
    private boolean reselect;

    /** 自己的空战招占着手时不会 {@link #tick}，这里照样发现来锤、把它的时刻和伤害写进快照 */
    public void observe(Snapshot s, HabitView h, Rng rng) {
        long now = s.tick;
        if (observedAt == now) return;
        observedAt = now;
        if (web != null && web.expired(now)) forceEnd(s);
        current = null;
        s.smashDue = Long.MIN_VALUE;
        s.smashDamage = s.smashGlideDamage = s.smashCovered = 0;
        s.smashChance = 1;
        ProfParams p = observedParams = !enabled || h.num("maceDef.off", 0) >= 0.5 ? null : params(h);
        boolean glideReset = p != null && p.need("glideReset") > 0;
        watch(s.threats, now, glideReset);
        watch(s.groundThreats, now, glideReset);
        for (Iterator<MaceWatch> it = watches.values().iterator(); it.hasNext(); ) {
            MaceWatch w = it.next();
            if (w.lastSeen() != now) w.update(unseen(w.id), now, glideReset);
            if (w.lastSeen() != MaceWatch.NEVER && now - w.lastSeen() > 400) it.remove();
        }
        if (p == null || web != null && web.busy()) return;
        attention = s.attention;
        if (activeId >= 0) follow(s, p, now);
        else notice(s, p, rng, now);
        if (now >= decideAt && current != null && current.f.threat() && !current.setup) {
            s.smashDue = now + eta(current.eta);
            s.smashDamage = damage(current, s, p);
            s.smashChance = current.v.maceChance;
            if (ItemUse.raising(s.self) && ItemIds.SHIELD.equals(s.inv.offhand)) {
                var hit = current.f.first();
                double yaw = Math.toRadians(s.self.yaw);
                var front = new ShieldFront.Cover(-Math.sin(yaw), Math.cos(yaw), ShieldFront.lead(s, 0));
                if (front.blocks(hit.x() - hit.mx(), hit.z() - hit.mz(), eta(current.eta))) {
                    var still = new MotionPath(s, current.f.horizon()).finish();
                    s.smashCovered = 1 - MaceEvade.blocked(current.f, still, front, current.w.breakRisk());
                }
            }
            s.smashGlideDamage = s.mace.glideChange == Snapshot.Armor.ZERO ? s.smashDamage : glideDamage(current, s, p);
        }
    }

    private void watch(List<Snapshot.ThreatView> seen, long now, boolean glideReset) {
        for (Snapshot.ThreatView v : seen) if (v.visible) watches.computeIfAbsent(v.id, MaceWatch::new).update(v, now, glideReset);
    }

    private void notice(Snapshot s, ProfParams p, Rng rng, long now) {
        for (MaceWatch watch : watches.values()) {
            Eval e = evaluate(watch, s, p, now);
            if (e != null && (current == null || e.eta < current.eta)) current = e;
        }
        if (current != null) latch(current, s, rng, p, now);
    }

    /** 这一段到没到头：他落地 / 丢了 / 推演连续 MISS_TICKS tick 无接触（明显错过） */
    private void follow(Snapshot s, ProfParams p, long now) {
        MaceWatch w = watches.get(activeId);
        boolean same = w != null && w.segment() == activeSeg;
        if (same) current = evaluate(w, s, p, now);
        boolean unseen = same && w.lastSeen() < now && shortStep != null && now < etaAt;
        missTicks = current == null && !unseen ? missTicks + 1 : 0;
        if (current != null && shortStep == null) etaAt = now + current.eta;
        if (same && now - w.lastSeen() <= MaceWatch.LOST_TICKS && missTicks < MISS_TICKS
                && (shortStep == null || shortStep.at().adjacent(s.self.pos) && now - latchAt < DiveForecast.HORIZON)) return;
        current = null;
        reselect |= over(now);
    }

    @Override
    public Status tick(SkillRun run, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        long now = s.tick;
        actions.observe(s);
        observe(s, c.habit, c.rng);
        if (reselect) {
            reselect = false;
            air.over();
        }
        ProfParams p = observedParams;
        if (p == null) {
            shieldTail(s, run, out, now);
            clear();
            return Status.RUNNING;
        }
        // 自网后视线会丢，锤手也会先落地。已启动的反打只依赖自己的物品、位置和现场方块。
        if (web != null && web.busy()) return continueWeb(run, c, out);
        if (activeId < 0) {
            totemTail(s, run, out, now);
            shieldTail(s, run, out, now);
            return Status.RUNNING;
        }
        Eval cur = current;
        MaceWatch w = watches.get(activeId);
        // STEP1223
        if (now < decideAt || !decided && cur == null) {
            shieldTail(s, run, out, now);
            return Status.RUNNING;
        }
        if (decided && choice == Choice.SHIELD && !shieldAvailable(s)) {
            handShield.drop(now);
            shieldUp = mainShield = false;
            choice = Choice.NONE;
            decided = cur == null;
        }
        if (decided && cur != null && ((!going || choice == Choice.SIDESTEP) && !shieldUp && !handShield.up() && !(web != null && web.busy())
                // 珍珠出手以后还要飞十来 tick：这段时间照样跑开或举盾
                || going && choice == Choice.PEARL && stabbed
                || going && choice == Choice.WIND && !actions.pending()
                || going && (choice == Choice.LUNGE || choice == Choice.PEARL || choice == Choice.WIND) && !stabbed && now >= evadeUntil && !actions.pending())) decided = going = false;
        if (!decided) decide(cur, s, p, c, now);
        // 看到他切出斧：再反应一次（r_judge），到时盾转侧闪（时间够）或松盾
        if (choice == Choice.SHIELD && w.last() != null && w.last().breaksShield() && !axeSeenInDive) {
            axeSeenInDive = true;
            axeAt = now + Math.max(1, (int) judge.sample(c.rng));
        }
        if (choice == Choice.SHIELD && now >= axeAt) {
            if (cur != null) {
                shieldUp = mainShield = going = false;
                decide(cur, s, p, c, now);
            } else {
                choice = Choice.NONE;
                out.submit(Intent.of(run).band(Band.REFLEX).subPriority(1).put(Channel.MOUSE_R, Button.RELEASE));
            }
            // 主手盾：不多举，直接切回
            if (choice != Choice.SHIELD) handShield.drop(now);
            axeAt = Long.MAX_VALUE;
        }
        if (web != null && web.busy()) return continueWeb(run, c, out);
        actions.act(cur, s, p, run, out, now);
        if (!(choice == Choice.SHIELD && mainShield && shieldUp)) shieldTail(s, run, out, now);
        return Status.RUNNING;
    }

    private Status continueWeb(SkillRun run, SkillContext c, IntentSink out) {
        actions.first(c.snap.tick);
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

    /** A1 / A2：这个人此刻是不是威胁：推演他打不打得到我。档 1 要看见他在往下掉才推 */
    Eval evaluate(MaceWatch w, Snapshot s, ProfParams p, long now) {
        Snapshot.ThreatView v = w.last();
        if (v == null || w.lastSeen() != now || !v.visible || v.onGround || !w.airborne()) return null;
        // 正在应对的人在空中切出斧（斧停盾 → 再切锤）照样算威胁，盾转侧闪 / 松盾由 r_judge 后的再反应处理
        if (!DiveForecast.armed(v) && !(w.id == activeId && v.breaksShield())) return null;
        if (p.need("rising") <= 0 && MaceWatch.velocity(v).y() >= 0) return null;
        var incoming = DiveForecast.incoming(s, v, Math.max(w.fallEst(), v.observedFall));
        var me = DiveForecast.defender(s);
        boolean glide = p.need("glideBranch") > 0;
        var f = incoming.against(v, me, s.self.onGround, glide);
        if (f.threat()) return new Eval(w, v, f, f.etaMin(), false, 0, 0, v.gliding && glide ? null : incoming.body());
        if (p.need("setup") <= 0 || incoming.body().y() <= incoming.floor()) return null;
        var su = DiveForecast.setup(incoming.body(), incoming.fall(), me, s.self.onGround, incoming.floor());
        if (su == null) return null;
        return new Eval(w, v, su.forecast(), su.forecast().etaMin(), true, su.ux(), su.uz(), su.start());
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
        r = Math.max(1, (int) judge.sample(rng)) + (int) p.dist("notice").sample(rng) + search(s, e.w.id);
        decideAt = now + r;
        // 与 TNT / 破盾等别的事件共用一个注意槽，后来的依次排
        decideAt += io.github.noncontextual.playerecho.brain.core.AttentionQueue.extra(attention, "mace", decideAt);
        r = (int) (decideAt - now);
        double sd = p.need("etaNoise");
        etaNoise = sd > 0 ? rng.nextGaussian() * sd : 0;
        double turn = p.need("dirSd");
        dirErr = turn > 0 ? Math.toRadians(rng.nextGaussian() * turn) : 0;
        etaAt = now + e.eta;
        actions.resetInput();
        decided = going = totem = axeSeenInDive = firstAction = shieldUp = mainShield = false;
        axeAt = Long.MAX_VALUE;
        missTicks = 0;
        choice = Choice.NONE;
        listener.latched(now, r, e.v.frame);
    }

    /** 本兵看到的 ETA（档 2 每段下落一份相对噪声） */
    int eta(int eta) {
        return etaNoise == 0 ? eta : Math.max(0, (int) Math.round(eta * (1 + etaNoise)));
    }

    /** 这一下打到我身上的估计（A2）：附魔光效按档取最坏 / 当密度 V / 忽略 */
    double damage(Eval e, Snapshot s, ProfParams p) {
        return DiveForecast.received(s.self, e.f.fallAtMin(), e.v.glint, (int) p.need("glint"));
    }

    private double glideDamage(Eval e, Snapshot s, ProfParams p) {
        return DiveForecast.received(s.self, e.f.fallAtMin(), e.v.glint, (int) p.need("glint"), s.mace.glideChange);
    }

    /** EAVES1226 */
    private List<GroundSpot> sites;
    MaceEvade.Step shortStep;

    private MaceEvade.Step step(SkillContext c, Eval e, int eta, double hit, double climb, double perTick) {
        Snapshot s = c.snap;
        if (s.tick - latchAt >= DiveForecast.HORIZON) return null;
        if (!e.f.threat() || !s.self.onGround || s.idle.spots == null) return null;
        if (sites == null) sites = s.idle.spots.nearby(s.self.pos);
        if (sites.isEmpty()) return null;
        return MaceEvade.bestStep(s, e.f.first(), sites, eta, hit, climb, perTick);
    }

    /** CONTACT1227 */
    record WindOption(MaceWind.Shot shot, double loss) {}

    private WindOption windOption(Snapshot s, Eval e, ProfParams p, int eta, double none, double rate) {
        if (!e.f.threat() || e.setup || !MaceWind.stocked(s)) return null;
        var incoming = DiveForecast.incoming(s, e.v, Math.max(e.w.fallEst(), e.v.observedFall));
        var me = new MotionPath(s, DiveForecast.HORIZON).finish();
        WindOption best = null;
        for (var shot : MaceWind.options(s, e, incoming, turnTicks)) {
            if (shot.at() >= eta) continue;
            var next = shot.again(me, incoming, e.v.gliding, e.v.yaw, e.v.pitch);
            double hurt = next.chance() > 0 ? DiveForecast.received(s.self, next.fall(), e.v.glint, (int) p.need("glint")) : 0;
            double again = e.v.maceChance * next.chance() * DefenceHands.hit(s, hurt, 1);
            double loss = shot.odds() * again + (1 - shot.odds()) * none + rate * (shot.hold() + 1);
            if (loss < none && (best == null || loss < best.loss)) best = new WindOption(shot, loss);
        }
        return best;
    }

    private void decide(Eval e, Snapshot s, ProfParams p, SkillContext c, long now) {
        decided = true;
        shortStep = null;
        HabitView h = c.habit;
        double first = damage(e, s, p);
        int eta = eta(e.eta);
        double perTick = NeedValue.dealt(s) / NeedValue.H;
        double waiting = waiting(e, s, eta, perTick);
        Map<String, Double> cost = new LinkedHashMap<>();
        Map<String, MaceEvade.Plan> plans = new HashMap<>();
        direction(e, s);
        double dx = dirX, dz = dirZ;
        var evade = new MaceEvade(s, e, dx, dz);
        // LATEGUARD1228
        var peak = evade.strike(null);
        int mode = (int) p.need("glint");
        double margin = p.need("margin");
        boolean measured = !e.setup && peak.tick() >= 0;
        double dmg = measured ? DiveForecast.received(s.self, peak.fall(), e.v.glint, mode) : first;
        double ignore = e.v.maceChance * DefenceHands.hit(s, dmg, margin);
        double stayRisk = e.setup || !e.f.threat() ? 1 : peak.chance();
        cost.put("none", stayRisk * ignore);
        if (web != null && s.inv.has(ItemIds.COBWEB)) web.offer(e, c, eta, dx, dz, turnTicks, cost);
        int turn = e.setup ? 0 : shieldTurn(s, e, p);
        boolean available = shieldAvailable(s);
        int protect = measured ? eta(peak.tick()) : eta;
        boolean free = available && protect >= ShieldFront.lead(s, turn);
        double broken = e.w.breakRisk(), leak = 0, shieldLost = 0;
        int slot = free ? DefenceHands.shield(s, e, !actions.pending()) : -1;
        boolean packed = slot >= s.inv.hotbarItems.length, main = slot >= 0 && !packed;
        int fetch = packed ? s.inv.fetchTicks : 0;
        if (packed && e.setup) turn = shieldTurn(s, e, p);
        double shieldCost = Double.POSITIVE_INFINITY;
        if (main || packed && protect - fetch >= ShieldFront.lead(s, turn) || free && ItemUse.blockPremise(s) == null && !e.v.breaksShield()) {
            Vec3 face = ShieldFront.face(s, e.v, e.f);
            var guard = ShieldFront.cover(s, face, turn);
            if (packed) guard = new ShieldFront.Cover(guard.x(), guard.z(), guard.ready() + fetch);
            if (measured) {
                var hit = evade.strike(guard);
                if (hit.tick() >= 0) leak = DiveForecast.received(s.self, hit.fall(), e.v.glint, mode);
            }
            double loss = broken * ignore;
            if (leak > 0) loss += (1 - broken) * e.v.maceChance * DefenceHands.hit(s, leak, margin);
            shieldLost = protect > eta ? waiting(e, s, protect, perTick) : waiting;
            if (leak == 0 && shieldLost > 0 && s.target() != null && s.target().id == e.v.id) {
                var path = new MotionPath(s, DiveForecast.HORIZON).finish();
                int used = ItemUse.raising(s.self) ? s.self.useTicks : 0;
                int release = slot >= 0 ? protect + shieldAfter(s) : Math.max(protect, Arbiter.SHIELD_HOLD - used - 1);
                shieldLost = Math.max(0, shieldLost - NeedValue.afterGuard(s, path, release, face, slot >= 0));
            }
            shieldCost = loss + shieldLost + perTick * (slot >= 0 ? shieldAfter(s) : 0)
                    + (slot >= 0 ? DefenceHands.handFee(h) : fee(h, "shield"));
            if (!packed) cost.put("shield", shieldCost);
        }
        MaceEvade.Plan walk = evade.best(MaceEvade.Way.RUN, turnTicks);
        // 落点网拦的是他落地以后，这一锤还得靠走开，放网那几拍站着
        if (cost.containsKey("landingWeb")) {
            MaceEvade.Plan run = evade.best(MaceEvade.Way.RUN, a -> turnTicks.applyAsInt(a) + web.pause());
            cost.merge("landingWeb", (run == null ? 1 : run.risk()) * ignore + waiting, Double::sum);
        }
        if (cost.containsKey("web")) cost.merge("web", web.late() * ignore + waiting, Double::sum);
        offer(cost, plans, "sidestep", walk, ignore, waiting, perTick);
        if (!air.flying()) {
            offer(cost, plans, "lunge", evade.best(MaceEvade.Way.LUNGE, turnTicks), ignore, 0, perTick);
            double fall = Ballistics.pearlDamage(s);
            offer(cost, plans, "pearl", evade.best(MaceEvade.Way.PEARL, turnTicks), ignore,
                    NeedValue.cost(s, ItemIds.PEARL)
                    + NeedValue.loss(s, fall) - NeedValue.loss(s, 0), perTick);
        }
        class Climbs implements MaceCounter.Offers {
            Skill best;
            double least = Double.POSITIVE_INFINITY;
            double wings = Double.NaN;

            public void offer(Skill skill, double worth, MaceCounter.Rise rise) {
                if (rise.equipAt() <= eta && Double.isNaN(wings) && s.mace.glideChange != Snapshot.Armor.ZERO)
                    wings = e.v.maceChance * DefenceHands.hit(s, measured
                            ? DiveForecast.received(s.self, peak.fall(), e.v.glint, mode, s.mace.glideChange)
                            : glideDamage(e, s, p), margin);
                var struck = evade.struck(rise, eta, ignore, Double.isNaN(wings) ? ignore : wings);
                // 赚的那份躲完了再上天也拿得到，只算早上去的这几 tick；亏的整份算
                double gain = worth > 0 ? worth * Math.min(1, eta / NeedValue.H) : worth;
                double net = struck.loss() - (1 - struck.risk()) * gain;
                if (net < least) { best = skill; least = net; }
            }
        }
        var climbs = new Climbs();
        double climb = e.f.threat() ? air.climbs(c, climbs) : 0;
        if (climbs.best != null) cost.put("climb", climbs.least);
        MaceEvade.Step step = step(c, e, eta, ignore, climb, perTick);
        double run = cost.getOrDefault("sidestep", Double.POSITIVE_INFINITY);
        boolean local = step != null && step.risk() * ignore + waiting + step.lost() < run;
        if (local) offer(cost, plans, "sidestep", new MaceEvade.Plan(MaceEvade.Way.RUN, dx, dz, 0, 0, 0, step.risk()),
                ignore, waiting + step.lost(), perTick);
        WindOption wind = windOption(s, e, p, eta, cost.get("none"), perTick);
        if (wind != null) cost.put("wind", wind.loss
                + NeedValue.cost(s, ItemIds.WIND));
        var intercept = air.intercept(c, e.v.id);
        if (intercept != null) cost.put("intercept", cost.get("none") - intercept.value());
        cost.replaceAll((k, v) -> k.equals("shield") ? v : v + fee(h, k));
        // defence_hands_1228
        int held = e.totemTicks(protect);
        var hand = available ? DefenceHands.main(s, h, e, dmg, margin, held, perTick) : DefenceHands.NONE;
        boolean stayTotem = hand.offer(cost, "none", stayRisk, 0);
        boolean guardTotem = false;
        if (!main && cost.containsKey("shield") && hand.saved() > 0) {
            double partial = leak > 0 ? DefenceHands.saved(s, leak, margin, e.v.maceChance) : 0;
            var guarded = new DefenceHands(broken * hand.saved() + (1 - broken) * partial, hand.occupied());
            guardTotem = guarded.offer(cost, "shield", 1, shieldLost);
        }
        var stepPlan = plans.get("sidestep");
        boolean runTotem = stepPlan != null && hand.offer(cost, "sidestep", stepPlan.risk(), waiting);
        String pick = DefenceHands.choose(cost, s, latchAt, slot, shieldCost);
        if (switch (pick) {
            case "none" -> stayTotem;
            case "shield" -> guardTotem;
            case "sidestep" -> runTotem;
            default -> false;
        }) takeTotem(s, now, held);
        else if (totem) release(now);
        choice = switch (pick) {
            case "shield" -> Choice.SHIELD;
            case "sidestep" -> Choice.SIDESTEP;
            case "lunge" -> Choice.LUNGE;
            case "pearl" -> Choice.PEARL;
            case "climb" -> Choice.CLIMB;
            case "intercept" -> Choice.INTERCEPT;
            case "wind" -> Choice.WIND;
            case "web" -> Choice.WEB;
            case "landingWeb" -> Choice.LANDING_WEB;
            default -> Choice.IGNORE;
        };
        StringBuilder b = new StringBuilder();
        cost.forEach((k, v) -> b.append(String.format(java.util.Locale.ROOT, "%s%s=%.1f", b.isEmpty() ? "" : ",", k, v)));
        why = "eta" + eta + "{" + b + "}" + (totem ? " +totem" : "");
        mainShield = main && choice == Choice.SHIELD;
        if (local && choice == Choice.SIDESTEP) {
            shortStep = step;
            why += String.format(java.util.Locale.ROOT, " to=%.1f,%.1f h=%d t=%d lost=%.2f run=%.1f",
                    shortStep.at().feet().x(), shortStep.at().feet().z(), shortStep.at().height(), step.ticks(), step.lost(), run);
        }
        windShot = choice == Choice.WIND ? wind.shot() : null;
        MaceEvade.Plan plan = plans.get(pick);
        if (plan != null) {
            dirX = plan.dx();
            dirZ = plan.dz();
            if (plan.way() == MaceEvade.Way.PEARL) {
                Vec3 at = s.self.pos.add(new Vec3(dirX * plan.far(), 0, dirZ * plan.far()));
                pearlLanding = new PearlPlan.Destination(at, now + Math.min(eta, e.eta()));
            } else if (plan.way() == MaceEvade.Way.RUN) stray(s);
        }
        switch (choice) {
            case SIDESTEP, LUNGE, PEARL -> {
                actions.resetInput();
                // 等着比现在动手好就先转身等着
                if (plan.slack() == 0) {
                    going = true;
                    evadeUntil = now + eta;
                }
            }
            case WIND -> {
                actions.resetInput();
                going = true;
                evadeUntil = now + eta;
            }
            case CLIMB -> {
                why += " " + climbs.best.id();
                air.request(now, s.target().id, climbs.best);
            }
            case INTERCEPT -> air.request(now, e.v.id, intercept.skill());
            case WEB, LANDING_WEB -> web.start(c, choice == Choice.WEB, eta);
            default -> {}
        }
        listener.decided(now, choice, totem, dmg, eta);
    }

    private long etaAt;
    private String why = "";

    /** 最近一次各种应对各值多少血（日志） */
    public String why() {
        return why;
    }

    private void offer(Map<String, Double> cost, Map<String, MaceEvade.Plan> plans, String k, MaceEvade.Plan plan, double hit, double extra, double rate) {
        if (plan == null) return;
        plans.put(k, plan);
        cost.put(k, plan.risk() * hit + extra + rate * plan.busy());
    }

    // CONTACT1228
    static double waiting(Eval e, Snapshot s, int eta, double rate) {
        var t = s.target();
        if (t == null || !t.visible) return 0;
        if (t.id != e.v.id) return Math.max(rate * Math.max(0, eta), NeedValue.readyHit(s));
        if (s.self.onGround || s.self.gliding || s.mace.mace < 0 || s.self.slowFalling || s.combatDefendOnly) return 0;
        if (t.inReach && t.crosshair && s.self.vel.y() < 0 && s.self.fallDistance > DiveForecast.MIN_FALL)
            return NeedValue.smashGain(s, t, s.self.fallDistance, 0, false, 0);
        if (eta <= 1) return 0;
        var path = new MotionPath(s, eta - 1).finish();
        return NeedValue.smashOpportunity(s, t, path, 0, 1, s.self.yaw, s.self.pitch, true, 0);
    }

    private void takeTotem(Snapshot s, long now, int held) {
        if (!totem && (totemHome < 0 || s.inv.selected != totemSlot)) totemHome = s.inv.selected;
        totem = true;
        totemSlot = DefenceHands.slot(s);
        totemUntil = now + held;
        totemOffAt = Long.MAX_VALUE;
    }

    /** 出兵时 maceDef.response 每招的基础权重：各兵按它上下浮动，低于它的多扣一点 */
    private static final PerRegistry<Map<String, Double>> USUAL = new PerRegistry<>(r -> {
        Map<String, Double> base = new HashMap<>();
        for (var e : r.defaultsBlock("habits").getAsJsonObject("maceDef").getAsJsonObject("response").entrySet()) base.put(e.getKey(), e.getValue().getAsDouble());
        return base;
    });

    /** 不爱用这一招要多花的血；没有这条习惯的招不扣 */
    static double fee(HabitView h, String move) {
        Double usual = USUAL.get().get(move);
        return usual == null ? 0 : WeightedChoice.prefCost(h.num("maceDef.response." + move, 0), usual, NeedLayer.Table.get().prefCost());
    }

    // SPAR9
    boolean shieldAvailable(Snapshot s) {
        if (air.committedThrow()) return false;
        return !releaseFirst(s) || s.self.activeConsumable && s.smashDue >= s.tick
                && !NeedValue.finishHeal(s, false);
    }

    static boolean releaseFirst(Snapshot s) {
        return s.self.usingItem && !ItemIds.SHIELD.equals(s.self.activeItem);
    }

    /**
     * 盾至少要提前几 tick 按下：原版只看命中那一 tick 的头偏航与已举的 tick 数，转头与举盾同时做
     */
    static int lead(int turn) {
        return Math.max(turn, BLOCK_DELAY) + 1;
    }

    // MC1223
    boolean shieldWindow(Snapshot s, Eval e, ProfParams p) {
        if (e == null) return shieldUp;
        int window = ShieldFront.lead(s, shieldTurn(s, e, p));
        shieldUp = shieldUp || ItemUse.raising(s.self) || p.need("late") <= 0 || eta(e.eta) <= window;
        return shieldUp || !s.mace.carries;
    }

    int shieldTurn(Snapshot s, Eval e, ProfParams p) {
        if (p.need("shieldArc") > 0) return ShieldFront.turn(s, ShieldFront.face(s, e.v, e.f), turnTicks);
        Vec3 to = e.v.pos.add(new Vec3(0, e.v.eyeHeight, 0)).sub(s.self.eye);
        double yaw = Ballistics.yawTo(to.x(), to.z());
        double pitch = Ballistics.pitchTo(to.x(), to.y(), to.z());
        double a = Math.hypot(Angles.wrap(yaw - s.self.yaw), pitch - s.self.pitch);
        return turnTicks.applyAsInt((int) Math.ceil(a));
    }

    /** 侧闪方向：垂直于他的水平速度、朝离接触点远的一侧且安全；他几乎竖直落时径向远离 */
    private void direction(Eval e, Snapshot s) {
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
        dirX = dx;
        dirZ = dz;
    }

    /** 低档跑偏：偏过去不安全就照原方向 */
    private void stray(Snapshot s) {
        double x = dirX * Math.cos(dirErr) - dirZ * Math.sin(dirErr), z = dirX * Math.sin(dirErr) + dirZ * Math.cos(dirErr);
        if (!safeAhead(s, x, z)) return;
        dirX = x;
        dirZ = z;
    }

    /** 往 (dx, dz) 走 1、2、3 格的落点都安全（宿主的落点检查：危险格、会摔、边缘） */
    static boolean safeAhead(Snapshot s, double dx, double dz) {
        for (int k = 1; k <= 3; k++)
            if (!s.idle.safe(new Vec3(s.self.pos.x() + dx * k, s.self.pos.y(), s.self.pos.z() + dz * k))) return false;
        return true;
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

    /** 选定应对后的动作：突刺、珍珠、风弹、走开 */
    final DefenceActions actions = new DefenceActions(this);

    // CONTACT1228
    void totemHold(Snapshot s, SkillRun run, IntentSink out, long now) {
        int slot = DefenceHands.slot(s);
        if (mainShield || slot < 0 || ItemIds.TOTEM.equals(s.inv.offhand) || now >= totemUntil) {
            release(now);
            return;
        }
        totemSlot = slot;
        // sub −1：低于 TotemSwap（副手换图腾优先，换上后本层自动关）
        Intent hold = Intent.of(run).band(Band.REFLEX).subPriority(-1).put(Channel.HOTBAR, new HotbarSlot(slot));
        hold.urgentHand = true;
        out.submit(hold);
        if (choice != Choice.SHIELD && choice != Choice.SIDESTEP) actions.first(now);
    }

    private void release(long now) {
        totem = false;
        if (totemHome >= 0) totemOffAt = now;
    }

    private void totemTail(Snapshot s, SkillRun run, IntentSink out, long now) {
        if (totem) {
            if (now >= totemUntil || now - totemOffAt >= AtomResult.REPORT_TICKS || ItemIds.TOTEM.equals(s.inv.offhand)) {
                totem = false;
                totemOffAt = now;
            } else {
                int slot = DefenceHands.slot(s);
                if (slot >= 0) out.submit(Intent.of(run).band(Band.REFLEX).subPriority(-1).put(Channel.HOTBAR, new HotbarSlot(slot)));
                return;
            }
        }
        if (totemHome < 0) return;
        if (s.inv.selected != totemSlot || s.inv.selected == totemHome || now - totemOffAt > AtomResult.REPORT_TICKS) {
            totemHome = -1;
            return;
        }
        out.submit(Intent.of(run).band(Band.REFLEX).subPriority(-1).put(Channel.HOTBAR, new HotbarSlot(totemHome)));
    }

    private void shieldTail(Snapshot s, SkillRun run, IntentSink out, long now) {
        handShield.release(now, shieldAfter(s));
        handShield.tail(s, run, out, now);
    }

    private void end(long now) {
        if (over(now)) air.over();
    }

    /** 收掉这一段；躲过 / 挡过的要叫空战那边立刻重新选招 */
    private boolean over(long now) {
        io.github.noncontextual.playerecho.brain.core.AttentionQueue.clear(attention, "mace");
        boolean answered = choice != Choice.NONE && choice != Choice.IGNORE;
        windShot = null;
        activeId = -1;
        sites = null;
        shortStep = null;
        choice = Choice.NONE;
        going = false;
        mainShield = false;
        if (totem) totemOffAt = now;
        return answered;
    }

    @Override
    public void forceEnd(Snapshot s) {
        if (web != null && web.busy()) {
            web.reset();
            end(s.tick);
        }
    }

    private void clear() {
        if (web != null) web.reset();
        activeId = -1;
        sites = null;
        shortStep = null;
        choice = Choice.NONE;
        mainShield = false;
        totem = false;
        totemHome = -1;
    }
}
