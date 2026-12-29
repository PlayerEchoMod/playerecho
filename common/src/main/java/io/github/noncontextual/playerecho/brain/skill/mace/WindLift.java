package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.core.ShotReceipt;
import io.github.noncontextual.playerecho.brain.skill.MaceKit;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.MaceView;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.data.ProfParams;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.TierTable;

/**
 * 拉升方法「风弹跳」（docs/MACE.md §4.2 L1）：地图 MinuteTech / FlameFrags 的节奏——T 选风弹、低头、右键；T + Δ 起跳（Δ 按 windThrow 档，
 * 中心 2）；之后交给下降段。HEIGHT 一路看着目标前进 + 疾跑（每兵 windJump.runUp），低头只改俯仰不改朝向，起跳时带着向前的速度；
 * APPROACH 朝身后斜下方扔、爆炸把人推向对手；ELYTRA 是鞘翅起飞用的正下方扔（不助跑）；ESCAPE 朝对手那侧斜下方扔、背向飞出。
 * 视角经 AimModel（{@link MaceKit#flick} 带视觉修正）；扔早扔晚、跳不够高、落点偏都由原版结算。
 */
final class WindLift {
    enum Use { HEIGHT, APPROACH, ELYTRA, ESCAPE, MOVING }

    enum Out { RUNNING, AIRBORNE, FAILED }

    /**
     * 风弹跳里跑着扔的份额（作者真人局起跳的风弹，扔前一 tick 已是疾跑速度的：同 tick 起跳组 0.45、晚 1 tick 组 0.57，owner_struct；
     * 合起来约一半，AI 助手代定 0.5）
     */
    static final double MOVING_SHARE = 0.5;

    /**
     * 跑着扔的起跳 Δ（服务端口径，相对扔的 tick）：作者客户端 Δ = 0 / +1 / +2 = 0.36 / 0.43 / 0.13（不跳 0.08 不算，跑着扔的这一招一定跳），
     * 归一后 0.39 / 0.47 / 0.14；服务端晚一 tick（AC-P2-4 标定），所以 1 / 2 / 3
     */
    static int movingDelta(io.github.noncontextual.playerecho.brain.core.Rng rng) {
        double u = rng.nextDouble() * 0.92;
        return u < 0.36 ? 1 : u < 0.79 ? 2 : 3;
    }

    private final TierTable tiers;
    private Use use;
    private int settle, count, delta, tier;
    private long placedAt;
    private double pitchErr, yawAt, tol, lastErr, lastPitch;
    private final ShotReceipt.Release wind = ShotReceipt.WIND.track();
    private long started, throwAt, jumpAt, readyAt;
    private boolean thrown, noJump, runUp, launching, holdSmallHop;
    /** MOVING：绕着目标跑的方向（+1 / −1）与这一趟跑的朝向（度） */
    private int side;
    private double heading;
    /** 最近一次 FAILED 的原因（只给 [lift] 诊断读，DebugCat.LIFT；BILI1207 B1 取证） */
    private String why = "";

    WindLift(TierTable tiers) {
        this.tiers = tiers;
    }

    // DIRECTROUTE1228
    static boolean missingOnGround(Snapshot s) {
        return !s.lift.airEntry && s.self.onGround && !stocked(s);
    }

    static boolean travelReady(Snapshot s) {
        double gap = s.mace.height(s.self.pos.y());
        return !s.lift.airEntry && available(s) && gap >= -.1 && gap <= .6;
    }

    static boolean available(Snapshot s) {
        return stocked(s) && s.self.onGround && !s.self.usingItem;
    }

    /**
     * BILI1207 B1′：脚还在地上但已被击飞（快照 vy > KNOCK_UP_VY），下一 tick 必离地。扔前要求着地的拉升（风弹锤、珍珠风弹、风弹突进入场）
     * 此刻做不到（WindLift.java 离地即 FAILED，4y / W5R）；逃生突进 holdSmallHop 容忍小弹起，不用这条
     */
    static boolean knockedUp(Snapshot s) {
        return s.self.onGround && s.self.vel.y() > io.github.noncontextual.playerecho.brain.control.route.Primitives.KNOCK_UP_VY;
    }

    /** W4 R2 L6：available 去掉身体此刻的门（着地、没在用物品） */
    static boolean stocked(Snapshot s, io.github.noncontextual.playerecho.brain.data.HabitView h, Use use) {
        return stocked(s) && s.mace.headroom >= 12 && (use == Use.HEIGHT || MaceKit.tier(h, "windThrow") >= 2);
    }

    static boolean stocked(Snapshot s) {
        MaceView m = s.mace;
        return m.probed && m.wind >= 0 && !s.self.itemCooldowns.containsKey(ItemIds.WIND);
    }

    void start(SkillContext c, Use use) {
        start(c, use, false);
    }

    void start(SkillContext c, Use use, boolean holdSmallHop) {
        this.use = use;
        this.holdSmallHop = holdSmallHop;
        var rng = c.rng;
        ProfParams p = MaceKit.params(tiers, c.habit, "windThrow");
        tier = MaceKit.tier(c.habit, "windThrow");
        noJump = tier == 0;
        Snapshot.EnemyView target = c.target();
        if (use == Use.HEIGHT && target != null && target.raising && MaceKit.tier(c.habit, "axeBreak") >= 2
                && MaceKit.tier(c.habit, "quickSwap") >= 2 && rng.nextDouble() < c.habit.required("windJump.shieldLow")) noJump = true;
        delta = Ballistics.WIND_JUMP_DELAY + (int) Math.round(p.need("windThrow.deltaSd") * rng.nextGaussian());
        if (tier >= 2 && use == Use.HEIGHT && !noJump) {
            // 作者真人局（owner_struct，46.5k 次转移）：相对客户端扔的 tick 起跳 Δ = 0 / +1 / +2 / 不跳 = 0.36 / 0.43 / 0.13 / 0.08，
            // 峰 9.1 / 12.1 / — / 6.1 格。服务端口径晚一 tick（atoms.md 的"同 tick 11.25"是服务端生成 tick），AC-P2-4 实测服务端 Δ = 1 峰 9.09、2 峰 12.09
            double u = rng.nextDouble();
            if (u < 0.36) delta = 1;
            else if (u < 0.79) delta = 2;
            else if (u < 0.92) delta = 3;
            else noJump = true;
        }
        if (use == Use.MOVING) {
            noJump = false;
            delta = movingDelta(rng);
        }
        double sd = p.need("windThrow.pitchSd");
        pitchErr = sd * rng.nextGaussian();
        tol = Math.max(3, 1.5 * sd);
        // 档 ≥ 2 低头到位就扔，不再"稳一稳"（作者看着目标跑、低头、扔、跳一气呵成，replay_2026-10-27_mace P3：0.6.1 转 14→45→75→79 才扔）
        settle = tier >= 2 ? 0 : Math.max(0, MaceKit.drawInt(p, "windThrow.settle", rng, 4));
        runUp = use == Use.HEIGHT && rng.nextDouble() < c.habit.required("windJump.runUp");
        // 对举盾的人低跳破盾（shieldLow）：不助跑。助跑起跳带着冲过去，落在盾背后，斧破盾的"在盾那一侧"永远不成立
        // （mace063 回退：低头到位当 tick 就扔后不再有站定减速的几 tick，AC-P2-7 斧破盾 2/6 → 0/6）
        if (noJump && target != null && target.raising) runUp = false;
        started = c.snap.tick;
        count = 0;
        thrown = launching = false;
        wind.reset();
        yawAt = Double.NaN;
        side = rng.nextDouble() < 0.5 ? 1 : -1;
        heading = Double.NaN;
        throwAt = jumpAt = readyAt = placedAt = Long.MAX_VALUE;
        lastErr = lastPitch = Double.NaN;
        why = "";
    }

    String why() {
        return why;
    }

    private Out fail(String w) {
        why = w;
        return Out.FAILED;
    }

    /**
     * 竖直扔（HEIGHT / ELYTRA）放行的俯仰：AC-P2-4 实测 Δ = 2 时俯仰 70° 峰 8.6、80° 峰 10.8、90° 峰 12.1 格，档 ≥ 2 到 82° 就扔（峰约 11），
     * 档 1 到 72°，档 0 到 62°（低档扔得浅、跳得矮）。档 3 完美体等到 87°（峰约 12 格，AC-T3-2）：82° 是按档 2 定的，旧 aim 一 tick 转 20–30°
     * 常直接顶到 90°，档 3 aim 平滑到位会停在 82–86° 就扔；87° 留出档 3 视角抖动（同场景逐 tick 86.7–88.9°）
     */
    static double pitchGate(int tier) {
        return tier >= 3 ? 87 : tier == 2 ? 82 : tier == 1 ? 72 : 62;
    }

    /** 到位后最多等几 tick 还没扔出去就放弃（切回武器，交回 EngageSlot 打地面） */
    static final int HOLD_LIMIT = 8;

    /** 扔法的朝向 {yaw, pitch}；HEIGHT 的 yaw 每 tick 跟着目标（看着目标前进，只把俯仰压到底） */
    private double[] dir(Snapshot s) {
        Snapshot.EnemyView t = s.target();
        double toT = t == null ? s.self.yaw : Ballistics.yawTo(t.pos.x() - s.self.pos.x(), t.pos.z() - s.self.pos.z());
        if (use == Use.HEIGHT && runUp && t != null && io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(s.self.pos, t.pos) > 1) yawAt = toT;

        if (use == Use.MOVING) yawAt = heading(s);
        if (use == Use.ELYTRA && tier >= 3 && t != null && io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(s.self.pos, t.pos) > 1) yawAt = toT;
        if (Double.isNaN(yawAt)) yawAt = switch (use) {
            case HEIGHT, ELYTRA -> s.self.yaw;
            case APPROACH -> toT + 180;
            case ESCAPE -> toT;
            case MOVING -> heading(s);
        };
        boolean down = use == Use.HEIGHT || use == Use.ELYTRA || use == Use.MOVING;
        double base = down ? 89.5 : use == Use.APPROACH ? 75 : 70;
        return new double[]{yawAt, Math.min(89.5, base - Math.abs(pitchErr) * (down ? 1 : -Math.signum(pitchErr)))};
    }

    /**
     * 助跑：看着目标前进 + 疾跑（MinuteTech 平时就是这样追）。起跳点留在目标前 RUN_TO 格左右：疾跑起跳的水平速度约 0.3 格/tick，
     * 30 tick 的空中段按 0.91 阻力还能再飘 2–3 格，正好落到目标头上；贴着目标起跳会冲过头
     */
    static final double RUN_TO = 3.2;

    private boolean running(Snapshot s) {
        Snapshot.EnemyView t = s.target();
        return runUp && t != null && io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(s.self.pos, t.pos) > RUN_TO && s.self.onGround;
    }

    /**
     * MOVING 跑的朝向：绕着目标跑、控住距离（作者"一边控距跑一边弹起"）——离得比 CIRCLE_R 远就斜着往里切，近了往外切，
     * 切线方向按这一趟抽的 side；起跳那一刻的朝向就是这时的跑向，低头只改俯仰
     */
    private double heading(Snapshot s) {
        if (launching && !Double.isNaN(heading)) return heading;
        Snapshot.EnemyView t = s.target();
        if (t == null) return heading = s.self.yaw;
        double toT = Ballistics.yawTo(t.pos.x() - s.self.pos.x(), t.pos.z() - s.self.pos.z());
        double d = io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(s.self.pos, t.pos);
        return heading = toT + side * movingAngle(d);
    }

    static double movingAngle(double d) {
        return 90 - Math.max(-35, Math.min(35, (d - CIRCLE_R) * 15));
    }

    /** 控距跑的半径（格）：风弹跳到顶 5–7 格、空中再修 2–3 格，正好落到 4 格外的人头上（AI 助手代定） */
    static final double CIRCLE_R = 4;

    /** 助跑的兵到了起跳距离（或本来就近）才扔 */
    private boolean inPlace(Snapshot s) {
        Snapshot.EnemyView t = s.target();
        // 跑着扔：先跑起来（水平速度到疾跑的大半）再扔
        if (use == Use.MOVING) return s.self.vel.horizontalLength() >= MOVING_SPEED;
        return !runUp || t == null || io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(s.self.pos, t.pos) <= RUN_TO + 0.6;
    }

    /** 跑着扔前要先跑到的速度（服务端 velocity 是乘过地面摩擦 0.546 的值：疾跑稳态位移 0.28 格 / tick 读出来约 0.15） */
    static final double MOVING_SPEED = 0.12;

    Out tick(SkillRun r, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        MaceView m = s.mace;
        long now = s.tick;
        double[] d = dir(s);
        MaceKit.look(r, out, MaceKit.flick(s, d[0], d[1], tol));
        // 起跳那几 tick 一直按住 W + 疾跑（疾跑起跳），离地后交给空中段；MOVING 从头到尾一直跑
        boolean run = use == Use.MOVING ? s.self.onGround : running(s) || launching && runUp && s.self.onGround;
        if (!launching) {
            if (now - started > 60) return fail("aimTimeout60");
            // 转头准备时被打离地面（4y / W5R ac_wl_4）：离地 ≥ 1.5 格或脚下无地交回落地保护；平地受击小弹起留在瞄准等落地再扔（同 WindPearlEscape AC-T3-2）
            boolean grounded = s.self.onGround || s.self.inWater;
            if (!grounded && !(holdSmallHop && s.mace.height(s.self.pos.y()) < 1.5)) return fail("offGroundAim");
            if (walking(s)) walk(r, out, s);
            else move(r, out, s, run, false);
            double err = MaceKit.aimError(s, d[0], d[1]);
            boolean vertical = use == Use.HEIGHT || use == Use.ELYTRA;
            // 竖直扔：低头过 pitchGate 就算到位（朝向不用对准）；斜扔按偏角
            boolean arriving = tier >= 3 && vertical && s.self.pitch >= ARRIVING_PITCH && s.self.pitch * 2 - lastPitch >= pitchGate(tier);
            lastPitch = s.self.pitch;
            if (arriving) count = settle + 1;
            else if (vertical ? s.self.pitch >= Math.min(d[1], pitchGate(tier)) - 0.5 : err < tol || err < 12 && now - started > 20) count++;
            // 扔之前手上拿武器（10-27 录像 09:26：拿着风弹站 33–55 tick、空手扔风弹）；扔那一 tick 由 use 同捆选风弹
            MaceKit.select(r, out, MaceKit.airWeapon(m));
            if (inPlace(s) && placedAt == Long.MAX_VALUE) placedAt = now;
            // 还在往到位转（竖直扔按离放行俯仰还差多少，斜扔按偏角）：转头本身要时间，不算"到位后干等"。不助跑的竖直扔一开始就"到位"，
            // 原来 8 tick 内低头不到 82° 就判失败（aim.speed ~1 的兵从平视低头要 9–10 tick，ac_m3_ground_fight 偶发的根因，AC-P2-49）
            double gap = vertical ? Math.max(0, Math.min(d[1], pitchGate(tier)) - 0.5 - s.self.pitch) : err;
            if (placedAt != Long.MAX_VALUE && !Double.isNaN(lastErr) && gap < lastErr - 1) placedAt = now;
            lastErr = gap;
            if (placedAt != Long.MAX_VALUE && now - placedAt > HOLD_LIMIT) return fail("holdLimit");
            if (!grounded || count <= settle || !inPlace(s)) return Out.RUNNING;
            readyAt = now;
            // 低头到位的这一 tick 就扔（不再隔一 tick）；起跳隔 Δ（服务端 Δ = 2 峰 12.1 格，对应作者录像里"同 tick"的 11.25 格，AC-P2-4）
            if (noJump) {
                throwAt = now;
            } else if (delta >= 0) {
                throwAt = now;
                jumpAt = now + delta;
            } else {
                jumpAt = now;
                throwAt = now - delta;
            }
            launching = true;
        }
        thrown = wind.observe(s);
        // 扔之前离地了、又不是自己按的跳（被击飞）：不扔（4y）
        if (!thrown && !wind.pending() && !s.self.onGround && !s.self.inWater && (jumpAt == Long.MAX_VALUE || now <= jumpAt)) return fail("offGroundLaunch");
        if (!thrown && !wind.pending() && now >= throwAt) wind.submit(s, MaceKit.use(r, out, m.wind));
        move(r, out, s, run, now == jumpAt);
        if (thrown && !s.self.onGround && s.self.vel.y() > 0.1) return Out.AIRBORNE;
        if (now - readyAt > 12) return fail("launchTimeout");
        return Out.RUNNING;
    }

    /**
     * 起跳前后的移动键：助跑时看着目标 W + 疾跑（RUN_TO 标定过的起跳点）；否则松键。没有照作者"一边控距跑一边弹起"保留横向速度：
     * ac_m3_windjump_timing 实测（n = 6）带着 0.3–0.5 格/tick 的横向速度低头扔，风弹落在身后，峰只有 4–7 格，停下扔是 10–12 格
     */
    private static void move(SkillRun r, IntentSink out, Snapshot s, boolean run, boolean jump) {
        if (run) MaceKit.keys(r, out, 1, 0, jump, s.self.canSprint);
        else MaceKit.keys(r, out, 0, 0, jump, false);
    }

    /** WIND1218：低头低过这个俯仰才松键，剩下的几 tick 滑停着扔 */
    static final double WALK_PITCH = 45;
    /** WIND1218：头还在往下甩、照这个速度下一 tick 就到位，从这个俯仰起就扔，不等停稳 */
    static final double ARRIVING_PITCH = 72;

    private boolean walking(Snapshot s) {
        return tier >= 3 && !noJump && !runUp && (use == Use.ELYTRA || use == Use.HEIGHT)
                && s.self.onGround && s.self.pitch < WALK_PITCH && s.target() != null;
    }

    /** 远了朝对手走，近了绕着他横移 */
    private void walk(SkillRun r, IntentSink out, Snapshot s) {
        boolean far = io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(s.self.pos, s.target().pos) > RUN_TO;
        MaceKit.keys(r, out, far ? 1 : 0, far ? 0 : side, false, far && s.self.canSprint);
    }

    boolean aiming() {
        return !launching;
    }

    /**
     * BILI1207 B1 取证（只给 [lift] 诊断，DebugCat.LIFT）：开场那一刻 B1 打断估计的全部输入，离线按两轮公式重算 r。
     * turn = 转到扔向的 tick（至少 1）；run = HEIGHT 全程助跑到 RUN_TO 的 tick（未乘 runUp 份额）
     */
    static String probe(Snapshot s, Use use) {
        Snapshot.EnemyView t = s.target();
        if (t == null) return "tgt=none";
        double hd = io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(s.self.pos, t.pos);
        double run = use == Use.HEIGHT ? Math.max(0, hd - RUN_TO - 0.6) * io.github.noncontextual.playerecho.brain.control.route.Primitives.SPRINT : 0;
        io.github.noncontextual.playerecho.brain.core.Vec3 to = new io.github.noncontextual.playerecho.brain.core.Vec3(s.self.pos.x() - t.pos.x(), 0, s.self.pos.z() - t.pos.z());
        double len = to.horizontalLength(), closing = len < 1e-6 ? 0 : (t.estVel.x() * to.x() + t.estVel.z() * to.z()) / len;
        return String.format(java.util.Locale.ROOT, "tgt=%d vis=%b dist=%.2f reach=%.2f closing=%.3f estCd=%.3f swAgo=%d swInt=%.2f swSpr=%.2f swN=%d face=%.3f turn=1 run=%.1f",
                t.id, t.visible, t.dist, t.reachDist, closing, t.estCooldown, t.swingAgo, t.swingInterval, t.swingSpread, t.swingIntervals, t.facingDot, run);
    }
}
