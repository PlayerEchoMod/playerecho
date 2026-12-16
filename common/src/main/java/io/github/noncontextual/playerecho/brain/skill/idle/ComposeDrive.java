package io.github.noncontextual.playerecho.brain.skill.idle;

import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.Angles;

import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Aim;
import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.HotbarSlot;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentOwner;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Range;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.skill.Interruptibility;
import io.github.noncontextual.playerecho.brain.skill.Proficiency;
import io.github.noncontextual.playerecho.brain.core.Purpose;
import io.github.noncontextual.playerecho.brain.skill.Skill;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;

import java.util.Set;

/**
 * compose 搬到行军与战斗间隙（TODO 4w，design/compose_4w_design.md §3 F1 / F3、§7；AC-COMP-1 / 2 / 4）。每兵一个，常驻：
 * <ul>
 * <li>行军（命令层赶路去阵位、寻路器这一 tick 看路不需要精确朝向）：隔一阵换一次视线，相对看路朝向偏 N(0, yawSd) 截到档位的 maxOffset，
 *     或看队友的眼睛；LOOK 在 BASELINE 0，压过降到 BASELINE −1 的看路申请，停留结束不再申请、看路自动接回。</li>
 * <li>对峙间隙（有目标、在触及外 6 格内、出手计划 &gt; 8 tick、没挨打、着地、没用物品、没有 ESCAPE 以上在跑）：点 Shift（PARALLEL −1，
 *     单次 ≤ 6 tick）、成串滚快捷栏（BASELINE +1，压过主武器不变量；滚完、间隙结束切回主武器）。间隙不加跳（作者间隙原地跳 ≈ 空闲）。</li>
 * </ul>
 * 速率是每兵习惯（compose.march.* / compose.lull.*，GaitDraw 末尾追加）；档位只管行军的 maxOffset 与间隙的"对手将出手时不新开"。
 * 每个通道一捆，在已知会被拒的 tick 不申请。
 */
public final class ComposeDrive implements Skill {
    /** 对照开关（GameTest 开 / 关比较用） */
    public static volatile boolean ENABLED = true;
    /**
     * GameTest 探针（AC-COMP-1 ③）：行军看路自由的 tick 报 {|yaw − 看路朝向|, 本兵 maxOffset, 疾跑 1 / 0, 在环顾 1 / 0, x, z}（x / z 让测试只数自己场地里的兵）；
     * 下标 14 / 15 = 上一 tick 微转向可做（R6-4：没环顾、没倒走、过 TravelDrift 安全门）1 / 0、微转向偏角（度），照报
     */
    public static volatile java.util.function.Consumer<double[]> marchProbe;
    /** 探针用：上一 tick（看路自由时）的看路朝向、是否在环顾 */
    private long probeTick = Long.MIN_VALUE, probePrev = Long.MIN_VALUE;
    private double probeNav, probeTurn;
    private boolean probeGlance, probeMicro;

    private static final Range NONE = new Range(0, 0);
    /** 触及（近战 3 格）+ 0.3 以内不算间隙；6 格以外不算对峙 */
    static final double REACH = 3.0, PAD = 0.3, FAR = 6;
    /** 出手计划在这么多 tick 内：不新开、正在滚的切回 */
    static final int PLAN_GUARD = 8;
    static final int SNEAK_MAX = 6;
    static final double CLOSING = 0.05;
    /** 档 0..3 疾跑中环顾的最大偏角：疾跑要有前进分量（偏 ≤ 67.5° 时量化后仍含 W），档 2 / 3 取 60° */
    static final double[] MAX_OFFSET = {30, 45, 60, 60};
    /** 本兵按 aim 终点误差收过的环顾上限（glanceFit），draw 时算 */
    private final double[] glanceMax = MAX_OFFSET.clone();
    /** 环顾开始时的看路朝向；路拐过 TURN_CANCEL 度就收回环顾 */
    private double glanceNav;
    static final double TURN_CANCEL = 20;
    static final double PITCH_SD = 8;

    private TravelDrift drift;
    /** 行军微转向与倒走（R6-4） */
    private MarchTurn turn;
    private boolean drawn;
    private double glanceGap, yawSd, mateShare, sneakRate, hotbarRate;
    // 行军环顾
    private boolean wasMarch;
    private long glanceAt = Long.MAX_VALUE, glanceUntil = Long.MIN_VALUE;
    private double glanceOff, glancePitch;
    private int glanceMate = -1;
    // 间隙
    private boolean wasLull, sneakDown, dirty;
    private long sneakAt = Long.MAX_VALUE, sneakUp, hotbarAt = Long.MAX_VALUE, stepAt, restoreAt = Long.MAX_VALUE;
    private int hotLeft, hotSlot, hotDir;
    /** EM1128-T1（BF1128.md「EM1128-T1」）：上次申请的格与 tick、上 tick 看到的选格、本段间隙已让过 */
    private long askAt = Long.MIN_VALUE;
    private int askSlot = -1, lastSel = -1;
    private boolean yielded;
    /** 照报计数（单元 / GameTest） */
    int glances, sneaks, strings, hotbarSteps, blocked;

    @Override
    public String id() {
        return "composeDrive";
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
        return NONE;
    }

    @Override
    public boolean countsForNear() {
        return false;
    }

    @Override
    public SkillRun start(SkillContext c) {
        return new SkillRun(this, null, Band.BASELINE, c.regOrder, c.snap.tick, null);
    }

    @Override
    public Interruptibility interruptibility(SkillRun r) {
        return Interruptibility.ANY;
    }

    /** 全局开关且本兵没被 compose.off 关掉（GameTest 对照按兵关，不碰同时在跑的别的测试；0.8.0 part 11） */
    public static boolean on(HabitView h) {
        return ENABLED && (h == null || h.num("compose.off", 0) < 0.5);
    }

    void draw(HabitView h) {
        glanceGap = Math.max(10, h.required("compose.march.glanceGap"));
        yawSd = Math.max(1, h.required("compose.march.yawSd"));
        mateShare = Math.max(0, Math.min(1, h.required("compose.march.mateShare")));
        sneakRate = Math.max(0, h.required("compose.lull.sneak"));
        hotbarRate = Math.max(0, h.required("compose.lull.hotbar"));
        var aim = io.github.noncontextual.playerecho.brain.data.ContentRegistry.get().skill("aim");
        var t = io.github.noncontextual.playerecho.brain.skill.TierLerp.at(q -> aim.tier(String.valueOf(q)), h.required("tier.aim"));
        double over = aim.json.getAsJsonObject("base").get("over").getAsDouble(), sdAlong = t.need("sdAlong"), floor = t.need("floor");
        for (int i = 0; i < MAX_OFFSET.length; i++) glanceMax[i] = glanceFit(MAX_OFFSET[i], over, sdAlong, floor);
        drift = new TravelDrift(TravelDrift.Params.of(io.github.noncontextual.playerecho.brain.data.ContentRegistry.get()
                .skill("gait").json.getAsJsonObject("travelDrift")), (long)h.num("idle.shieldSeed",0));
        turn = new MarchTurn((long) h.num("idle.shieldSeed", 0));
        drawn = true;
    }

    /**
     * 环顾目标偏角的上限：本兵 aim 的终点误差（过冲 over、沿向 sdAlong × 幅度、底噪 floor，AimModel.plan）让实际朝向在 99.9% 时仍 ≤ max + 5
     * （AC-COMP-1 ③ 的线）：T(1 + over) + GLANCE_Z √((sdAlong T)² + floor²) ≤ max + 5 的最大 T。原来目标直接截到 max，档 1 aim
     * （sdAlong 0.18、floor 4）在 45° 处终点标准差约 9°，截到上限的环顾常落到 50–64°（0.8.0 part 12 单跑 ③ 328 / 333）。
     * GLANCE_Z 0.8.1 由 2.33（每次环顾 99%）改 3.09：③ 是逐 tick 的 ≥ 0.99，一次甩过头的环顾占 2–4 个 tick，按每次 99% 收时超线 tick 份额的期望就在 1% 上
     */
    static final double GLANCE_Z = 3.09;

    static double glanceFit(double max, double over, double sdAlong, double floor) {
        double lo = 0, hi = max;
        for (int i = 0; i < 40; i++) {
            double m = (lo + hi) / 2;
            if (m * (1 + over) + GLANCE_Z * Math.hypot(sdAlong * m, floor) <= max + 5) lo = m;
            else hi = m;
        }
        return lo;
    }

    @Override
    public Status tick(SkillRun r, SkillContext c, IntentSink out) {
        if (!on(c.habit)) return Status.RUNNING;
        Snapshot s = c.snap;
        if (!drawn) draw(c.habit);
        march(r, c, out, s);
        lull(r, c, out, s);
        return Status.RUNNING;
    }

    // ---------------- F1 行军边跑边看 ----------------

    private void march(SkillRun r, SkillContext c, IntentSink out, Snapshot s) {
        long now = s.tick;
        Rng rng = c.rng;
        boolean march = s.host.marching && s.target() == null;
        if (!march) {
            wasMarch = false;
            glanceUntil = Long.MIN_VALUE;
            drift.tick(now,false);
            return;
        }
        if (!wasMarch) {
            wasMarch = true;
            glanceAt = now + gap(rng);
        }
        if (!s.host.navLookFree) { drift.tick(now,false); return; }
        int tier = Proficiency.tier(c.habit, "compose");
        // 快照里的朝向与疾跑是上一 tick 的结果，要和上一 tick 的看路朝向比：寻路掉头那一 tick 看路朝向已翻 180°、兵还没机会转（0.8.0 part 12，
        // 单跑 ③ 435 / 444 里 117° / 118° 的"nav"超线都是这一 tick）；上一 tick 不是看路自由的不报
        // 0.8.1：前两个 tick 都看路自由才报——只有前一 tick 看路自由时，它的起始朝向还是上一段（寻路器管视线）留下的，路线在这一刻转了 50–60° 时读成超线
        if (marchProbe != null && probeTick == now - 1 && probePrev == now - 2)
            marchProbe.accept(new double[]{Math.abs(Angles.wrap(s.self.yaw - probeNav)), MAX_OFFSET[tier], s.self.sprinting ? 1 : 0, probeGlance ? 1 : 0, s.self.pos.x(), s.self.pos.z(),
                    s.self.yaw, probeNav, s.host.navYaw, glanceOff, glanceUntil - now, glanceMate, System.identityHashCode(this), now, probeMicro ? 1 : 0, probeTurn});
        probePrev = probeTick;
        probeTick = now;
        probeNav = s.host.navYaw;
        // 倒走中不开环顾（R6-4）：到期的环顾等倒走结束
        if (now >= glanceUntil && now >= glanceAt && !turn.backwalking(now)) {
            double max = glanceMax[tier];
            glanceMate = -1;
            if (rng.nextDouble() < mateShare) glanceMate = pickMate(s, max, rng);
            glanceOff = Math.max(-max, Math.min(max, rng.nextGaussian() * yawSd));
            glancePitch = Math.max(-30, Math.min(30, rng.nextGaussian() * PITCH_SD));
            glanceUntil = now + Math.max(3, Math.round(lognormal(12, 0.5, rng)));
            glanceAt = glanceUntil + gap(rng);
            glanceNav = s.host.navYaw;
            glances++;
        }
        // 环顾中路拐了（看路朝向偏开 > TURN_CANCEL）：收回来看路，免得朝向落在拐弯后的看路朝向 ± max 外还在疾跑（0.8.0 part 12）
        if (now < glanceUntil && Math.abs(Angles.wrap(s.host.navYaw - glanceNav)) > TURN_CANCEL) glanceUntil = now;
        // R6-4 微转向 / 倒走（MarchTurn）：没在环顾，且同 TravelDrift 的安全门（着地、脚下 3 × 3 整块、头顶空、无目标无近敌、没挨打）——
        // 偏角 < 22.5° 时世界方向移动量化后仍是纯 W，身体顺着朝向走，微转向也会让走向偏开几度，台边不做
        boolean free = now >= glanceUntil, safe = free && TravelDrift.safe(s);
        double turnYaw = turn.tick(now, s.host.navYaw, safe, safe, c.habit);
        boolean back = turn.backwalking(now);
        probeGlance = now < glanceUntil || back;
        probeMicro = safe && !back;
        probeTurn = back ? 0 : turnYaw;
        TravelDrift.Offset offset=drift.tick(now,safe && !back);
        if (now >= glanceUntil) {
            if(turnYaw!=0 || offset.yaw()!=0 || offset.pitch()!=0) {
                double y=Math.toRadians(s.host.navYaw+turnYaw+offset.yaw()), pr=Math.toRadians(offset.pitch()), cp=Math.cos(pr);
                Vec3 at=new Vec3(s.self.eye.x()-Math.sin(y)*cp*8,s.self.eye.y()-Math.sin(pr)*8,s.self.eye.z()+Math.cos(y)*cp*8);
                out.submit(Intent.of(r).band(Band.BASELINE).subPriority(0).put(Channel.LOOK,Aim.steady(at)));
            }
            return;
        }
        Snapshot.IdleView.Mate mate = glanceMate < 0 ? null : s.idle.mate(glanceMate);
        Vec3 at;
        if (mate != null && Math.abs(Angles.wrap(Ballistics.yawTo(s.self.eye, mate.eye) - s.host.navYaw)) <= glanceMax[tier]) {
            at = mate.eye;
        } else {
            double y = Math.toRadians(s.host.navYaw + glanceOff), pr = Math.toRadians(glancePitch), cp = Math.cos(pr);
            at = new Vec3(s.self.eye.x() - Math.sin(y) * cp * 8, s.self.eye.y() - Math.sin(pr) * 8, s.self.eye.z() + Math.cos(y) * cp * 8);
        }
        out.submit(Intent.of(r).band(Band.BASELINE).subPriority(0).put(Channel.LOOK, Aim.steady(at)));
    }

    private long gap(Rng rng) {
        return Math.max(1, Math.round(lognormal(glanceGap, 0.6, rng)));
    }

    /** 看得见的队友里按 exp(−距离 / 4 + 首领 0.7) 抽一个，且在看路朝向 ± max 内；没有返回 −1 */
    private static int pickMate(Snapshot s, double max, Rng rng) {
        double sum = 0;
        for (Snapshot.IdleView.Mate m : s.idle.mates) sum += weight(s, m, max);
        if (sum <= 0) return -1;
        double u = rng.nextDouble() * sum;
        for (Snapshot.IdleView.Mate m : s.idle.mates) {
            u -= weight(s, m, max);
            if (u < 0) return m.id;
        }
        return -1;
    }

    private static double weight(Snapshot s, Snapshot.IdleView.Mate m, double max) {
        if (Math.abs(Angles.wrap(Ballistics.yawTo(s.self.eye, m.eye) - s.host.navYaw)) > max) return 0;
        return Math.exp(-m.dist / 4 + (m.leader ? 0.7 : 0));
    }

    // ---------------- F3 对峙间隙：点 Shift + 滚快捷栏 ----------------

    /** 间隙判定（design §2.2，§7 第 3 条） */
    static boolean inLull(Snapshot s) {
        Snapshot.EnemyView t = s.target();
        if (t == null || s.host.marching) return false;
        if (t.dist <= REACH + PAD || t.dist > FAR) return false;
        long plan = s.compose.plannedAttack;
        if (plan != IntentOwner.NO_PLAN && plan - s.tick <= PLAN_GUARD) return false;
        // 正在朝对手靠近（径向速度 > 0.05 格 / tick）不算间隙：潜行把移速压到 0.3 倍，会拖慢进触及（ac_comp_5 首跑：开着时命中间隔中位 30 → 38.5）；横移照算
        double dx = t.pos.x() - s.self.pos.x(), dz = t.pos.z() - s.self.pos.z(), h = Math.max(1e-6, Math.hypot(dx, dz));
        if ((s.self.vel.x() * dx + s.self.vel.z() * dz) / h > CLOSING) return false;
        return s.self.hurtTime == 0 && s.self.onGround && !s.self.usingItem && !s.compose.escape && !s.compose.moveHigh;
    }

    /** 档 ≥ 2：对手 4 格内、推算冷却 ≥ 0.8（下一剑快来了）时不新开潜行 / 滚格 */
    static boolean unsafe(Snapshot s, int tier) {
        Snapshot.EnemyView t = s.target();
        return tier >= 2 && t != null && t.dist < 4 && t.estCooldown >= 0.8f;
    }

    private void lull(SkillRun r, SkillContext c, IntentSink out, Snapshot s) {
        long now = s.tick;
        Rng rng = c.rng;
        boolean lull = inLull(s);
        // EM1128-T1：选格在上 tick 被别的申请方改掉 → 这一串结束、不切回，本段间隙不再滚
        if (askAt == now - 1 && s.inv.selected != lastSel && s.inv.selected != askSlot && !s.self.usingItem && s.inv.slotLock == 0) {
            hotLeft = 0;
            dirty = false;
            restoreAt = Long.MAX_VALUE;
            yielded = true;
        }
        lastSel = s.inv.selected;
        if (lull && !wasLull) {
            yielded = false;
            // 每段间隙开头重读速率：习惯在出兵后改过（/playerecho set habit、GameTest 钉值）时从下一段间隙起生效
            sneakRate = Math.max(0, c.habit.required("compose.lull.sneak"));
            hotbarRate = Math.max(0, c.habit.required("compose.lull.hotbar"));
            sneakAt = now + wait(sneakRate, rng);
            hotbarAt = now + wait(hotbarRate, rng);
        }
        wasLull = lull;
        int tier = Proficiency.tier(c.habit, "compose");
        // 潜行
        if (sneakDown && (now >= sneakUp || !lull)) {
            sneakDown = false;
            sneakUp = now;
        }
        // 松开至少 1 tick 才再按（否则两次按住连成一段 > 6 tick）
        if (lull && !sneakDown && now >= sneakAt && now > sneakUp) {
            if (unsafe(s, tier)) blocked++;
            else {
                sneakDown = true;
                sneakUp = now + Math.max(1, Math.min(SNEAK_MAX, Math.round(lognormal(3, 0.4, rng))));
                sneaks++;
            }
            sneakAt = now + wait(sneakRate, rng);
        }
        if (sneakDown) out.submit(Intent.of(r).band(Band.PARALLEL).subPriority(-1).put(Channel.SNEAK, true));
        // 快捷栏：成串滚，滚完停一阵切回主武器；间隙一结束立刻切回
        boolean canSelect = !s.self.usingItem && s.inv.slotLock == 0;
        if (!lull || !canSelect) {
            hotLeft = 0;
            if (dirty) restoreAt = Math.min(restoreAt, now);
        }
        // EM1128-T1：让过 / 上 tick 打法在近战段 不开新串
        if (lull && canSelect && !yielded && !s.compose.melee && hotLeft == 0 && restoreAt == Long.MAX_VALUE && now >= hotbarAt) {
            if (unsafe(s, tier) || s.inv.slots.isEmpty()) blocked++;
            else {
                hotLeft = 1 + (int) Math.round(lognormal(1.5, 0.6, rng));
                hotSlot = s.inv.selected;
                hotDir = rng.nextBoolean() ? 1 : -1;
                stepAt = now;
                strings++;
            }
            hotbarAt = now + wait(hotbarRate, rng);
        }
        if (hotLeft > 0 && now >= stepAt) {
            // 七成滚轮一格一格滚，三成数字键直接按到一格有东西的（同 Idle compose）
            hotSlot = rng.nextDouble() < 0.7 ? Math.floorMod(hotSlot + hotDir, 9) : usedSlot(s, rng);
            hotLeft--;
            hotbarSteps++;
            dirty = true;
            stepAt = now + 3 + rng.nextInt(6);
            if (hotLeft == 0) restoreAt = stepAt;
        }
        if (!dirty || !canSelect) return;
        if (now < restoreAt) {
            out.submit(Intent.of(r).band(Band.BASELINE).subPriority(1).put(Channel.HOTBAR, new HotbarSlot(hotSlot)));
            askAt = now;
            askSlot = hotSlot;
            return;
        }
        String weapon = s.inv.slotOf(ItemIds.SWORD) >= 0 ? ItemIds.SWORD : s.inv.slotOf(ItemIds.AXE) >= 0 ? ItemIds.AXE : null;
        if (weapon == null || s.inv.selected == s.inv.slotOf(weapon)) {
            dirty = false;
            restoreAt = Long.MAX_VALUE;
            return;
        }
        out.submit(Intent.of(r).band(Band.BASELINE).subPriority(1).put(Channel.HOTBAR, weapon));
        askAt = now;
        askSlot = s.inv.slotOf(weapon);
    }

    private static int usedSlot(Snapshot s, Rng rng) {
        int n = s.inv.slots.size();
        if (n == 0) return s.inv.selected;
        int k = rng.nextInt(n);
        for (int slot : s.inv.slots.values()) if (k-- == 0) return slot >= 0 && slot < 9 ? slot : s.inv.selected;
        return s.inv.selected;
    }

    // ---------------- 小工具 ----------------

    /** 每分钟 rate 次的指数等待（tick）；rate ≤ 0 = 永不 */
    static long wait(double perMin, Rng rng) {
        if (perMin <= 0) return Long.MAX_VALUE / 4;
        return 1 + Math.round(-Math.log(Math.max(1e-12, 1 - rng.nextDouble())) * 1200.0 / perMin);
    }

    static double lognormal(double median, double sigma, Rng rng) {
        return median * Math.exp(sigma * rng.nextGaussian());
    }
}
