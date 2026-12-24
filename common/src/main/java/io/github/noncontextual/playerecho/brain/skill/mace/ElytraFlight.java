package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.skill.MaceKit;
import io.github.noncontextual.playerecho.brain.skill.flight.FireworkRequest;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Aim;
import io.github.noncontextual.playerecho.brain.core.Angles;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.Button;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.AtomResult;
import io.github.noncontextual.playerecho.brain.core.InvOp;
import io.github.noncontextual.playerecho.brain.core.InvTxn;
import io.github.noncontextual.playerecho.brain.core.MaceView;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.control.route.Primitives;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.data.ProfParams;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.TierTable;

import java.util.Locale;

import static io.github.noncontextual.playerecho.brain.skill.mace.ElytraTiming.*;

/**
 * 鞘翅这一路（docs/MACE.md §4.2 L3、§4.3 D2）：拉升段的鞘翅起飞与烟花爬升，瞄准段的滑翔 / 俯冲，以及砸后切回鞘翅再起飞。
 * 由 {@link MaceAir} 驱动；换上胸甲（交给锤击段）或需要落地保护时把控制权交回。
 * <ul>
 * <li>起飞：习惯 dive.takeoff——ground：地面选鞘翅右键穿上，T 跳 / T+1 松 / T+2 再按空格展开；wind：正下方风弹跳，离地后穿鞘翅、
 *     glide.openDelay 后空格展开。鞘翅只在背包里时先在地面整理一次（开背包 → 点鞘翅 → 点空格 → 关）。</li>
 * <li>离地以后没有阶段：每 tick 按敌人在下 / 差不多高 / 在上和身上穿着什么查 {@link FlightTable}——抬头放烟花、换胸甲停住、朝他俯冲、
 *     换胸甲砸、换回鞘翅。各等级同一套，只在参数和会不会上有差别。</li>
 * <li>找人（{@link #beginRecon}）：看不见目标时直上，到顶换胸甲向下环视，看见了就照表打。</li>
 * </ul>
 * 只用真物品与按键：鞘翅穿脱是右键换装，展开是空格边沿，烟花只在滑翔中右键才生效。
 */
final class ElytraFlight {
    enum Phase { WALK, PREP, EQUIP, JUMP, WIND, REDIVE, FLY }

    enum Out { RUNNING, SWAPPED, RECOVER, LANDED, FAILED }

    private final TierTable tiers;
    private final WindLift wind;
    private ElytraListener listener = ElytraListener.SILENT;
    private Phase phase = Phase.FLY;
    /** PREP 的背包事务（invTxn，S2-6）；结果出来前每 tick 重交 */
    private InvTxn prepTxn;
    private int glideTier, g, invFrom, invTo;
    private long seenAt = Long.MIN_VALUE, phaseAt, nextFirework = Long.MIN_VALUE, swapAt, rocketAt = Long.MIN_VALUE, rediveAt;
    private double swapDist, aimAbove, lastPitch;
    private GlideChoice opening = GlideChoice.KEEP;
    private long openingUntil = Long.MIN_VALUE;

    void steer(GlideChoice choice, long until) {
        opening = choice;
        openingUntil = until;
    }

    static double climbPitch(Snapshot s, Vec3 goal) {
        double hg = Vec3.horizontalDistance(s.self.pos, goal), vh = Math.max(0, hg - 5) / 7.2;
        return Math.max(-88, Math.min(T3_CLIMB_FLAT, -Math.toDegrees(Math.acos(Math.min(1, vh / 1.2)))));
    }
    private boolean holdChest, jumpHeld, wasBoosting, firedFirework, stalls, boosts;
    /** 放出的那发烟花的平均推进寿命（按物品飞行时长）、这一趟要的顶点高度（高出预判目标脚下）、上一 tick 的 vy */
    private double rocketLife = Ballistics.fireworkLifeMean(1), needApex, lastVy;
    private FireworkRequest fireworkRequest=new FireworkRequest();
    private String takeoff = "ground";
    /** 这一趟亲眼看见过的人：只记得位置的别人要先看见才打 */
    private int seen = -1;

    interface ElytraListener {
        void event(String what, Snapshot s);

        ElytraListener SILENT = (w, s) -> {};
    }

    ElytraFlight(TierTable tiers) {
        this.tiers = tiers;
        this.wind = new WindLift(tiers);
    }

    void listener(ElytraListener l) {
        listener = l == null ? ElytraListener.SILENT : l;
    }

    String phase() {
        return (phase == Phase.FLY && lastMove != null ? lastMove : phase).name().toLowerCase(Locale.ROOT);
    }

    boolean firedFirework() {
        return firedFirework;
    }

    long swapAt() {
        return swapAt;
    }

    int g() {
        return g;
    }

    boolean striking() {
        return phase == Phase.FLY;
    }

    boolean preparing() {
        return phase == Phase.EQUIP || phase == Phase.WIND && wind.aiming();
    }

    boolean lifting() {
        return phase != Phase.FLY;
    }

    /** 大型目标（龙）俯冲前至少高出 LARGE_ABOVE 格（MACE §4.4.9，作者 11-01「烟花最好拉到敌人更高的地方」，锤伤随下落高度涨；值 AI 助手代定）；玩家照每兵 dive.cruiseAbove */
    static final double LARGE_ABOVE = 20;

    /**
     * 俯冲线的终点在可站地面上（end_campaign §2.0 鞘翅）：锤砸的终点是目标，砸完从那里落下——看到的目标位置往下（MaceProbe 64 格）要有可站面；
     * 目标悬在虚空上（末影龙、虚空上空的玩家）就不选鞘翅俯冲（滑翔顺路锤砸、砸后再俯冲；起飞 11-01 起不看这一条，§4.4.9）
     */
    static boolean diveLands(Snapshot s) {
        return s.target() != null && !Double.isNaN(s.mace.targetGroundY);
    }

    /** wemmbu_1207 §6：脚下这一格起飞爬得到 rise（撞顶但到得了算代价不算门，C1；唯一判据，C4） */
    static boolean takeoffClear(Snapshot s, io.github.noncontextual.playerecho.brain.data.HabitView h) {
        double room = Primitives.feetRoom(s.mace.headroom);
        return room == Double.POSITIVE_INFINITY || Primitives.takeoffCost(rise(s, h), flight(s, h), room).reaches();
    }

    /** W4 R2 L6：起飞要的东西齐不齐，不看身体此刻着没着地、在不在用物品 */
    static boolean takeoffStocked(Snapshot s, io.github.noncontextual.playerecho.brain.data.HabitView h) {
        MaceView m = s.mace;
        if (!m.probed || m.mace < 0 || !m.elytraReachable()) return false;
        if (MaceKit.tier(h, "glide") < 1 || MaceKit.tier(h, "armorSwap") < 1) return false;
        if (m.chestHotbar < 0 && m.wearingElytra) return false;
        boolean w = WindLift.stocked(s);
        // 目标悬在虚空上（龙）也起飞（MACE §4.4.9，作者 11-01「烟花适用任何空战」）；diveLands 只留给砸后再俯冲与滑翔顺路锤砸
        return (w || groundOk(s, h)) && site(s, h).ok();
    }

    // 只对锤战隐藏烟花槽，赶路和逃生仍读实际库存，已在推进的烟花照常观测。
    private static int rocketSlot(Snapshot s, HabitView h) {
        return h.required("firework.mace") > 0 ? s.mace.firework : -1;
    }

    static boolean canBoost(Snapshot s, HabitView h) {
        return rocketSlot(s, h) >= 0 && (h.required("firework.afterLift") > 0
                || s.self.pos.y() - s.target().pos.y() < FlightTable.HIGH);
    }

    private static boolean groundOk(Snapshot s, HabitView h) {
        return rocketSlot(s, h) >= 0 && MaceKit.tier(h, "firework") >= 2 && MaceKit.tier(h, "glide") >= 2;
    }

    /** wemmbu_1207 §6：起飞爬升用的烟花级；只能风弹起飞为 −1 */
    static int flight(Snapshot s, io.github.noncontextual.playerecho.brain.data.HabitView h) {
        return groundOk(s, h) ? s.mace.fireworkFlight : -1;
    }

    /** wemmbu_1207 §6：起飞要爬到脚上方多高：目标脚下 + 巡航高（每兵 dive.cruiseAbove，大型目标至少 LARGE_ABOVE），至少够出锤 */
    static double rise(Snapshot s, io.github.noncontextual.playerecho.brain.data.HabitView h) {
        Snapshot.EnemyView t = s.target();
        double above = h.required("dive.cruiseAbove");
        if (t == null) return above;
        if (t.large) above = Math.max(above, LARGE_ABOVE);
        return Math.max(Ballistics.SMASH_MIN_FALL, t.pos.y() - s.self.pos.y() + above);
    }

    /** wemmbu_1207 §6：起飞格搜索半径（算力上限，C2；远处的格靠 walkKeep 自然出局，不是规则） */
    static final int SITE_REACH = 8;

    /** wemmbu_1207 §6：在哪起飞。walk = 先走过去的格（null = 就地）；ticks = 比露天多花的 tick（走路或撞顶） */
    record Site(boolean ok, Vec3 walk, double ticks) {
        static final Site HERE = new Site(true, null, 0), NONE = new Site(false, null, Double.POSITIVE_INFINITY);
    }

    /** wemmbu_1207 §6：就地（撞顶的代价）与附近起飞格（走路的代价）取便宜的；都不行 = 物理上起不来 */
    static Site site(Snapshot s, io.github.noncontextual.playerecho.brain.data.HabitView h) {
        MaceView m = s.mace;
        double room = Primitives.feetRoom(m.headroom);
        if (room == Double.POSITIVE_INFINITY) return Site.HERE;
        double rise = rise(s, h);
        int flight = flight(s, h);
        double need = Primitives.takeoffNeed(rise, flight);
        if (room >= need) return Site.HERE;
        var here = Primitives.takeoffCost(rise, flight, room);
        double stay = here.reaches() ? here.extraTicks() : Double.POSITIVE_INFINITY;
        MaceView.Spot spot = m.sites == null ? null : m.sites.near(need, SITE_REACH);
        double walk = spot == null ? Double.POSITIVE_INFINITY : walkTicks(s, spot.feet());
        if (walk < stay) return new Site(true, spot.feet(), walk);
        return stay < Double.POSITIVE_INFINITY ? new Site(true, null, stay) : Site.NONE;
    }

    /** 疾跑直走过去的 tick */
    static double walkTicks(Snapshot s, Vec3 to) {
        return Vec3.horizontalDistance(s.self.pos, to) * Primitives.SPRINT;
    }

    /** wemmbu_1207 §6：比露天多花的时间折进选择权重：T / (T + 多花的 tick)；走路时的挨打风险另由 OpenRisk 按走路 tick 算 */
    static double siteKeep(Snapshot s, io.github.noncontextual.playerecho.brain.data.HabitView h) {
        Site site = site(s, h);
        return site.ok() ? Primitives.ELYTRA_DIVE_TICKS / (Primitives.ELYTRA_DIVE_TICKS + site.ticks()) : 0;
    }

    /** wemmbu_1207 §6：走去起飞格要站着挨打的 tick（OpenRisk 的窗口）；就地起飞为 0 */
    static int siteExposure(Snapshot s, io.github.noncontextual.playerecho.brain.data.HabitView h) {
        Site site = site(s, h);
        return site.walk() == null ? 0 : (int) Math.ceil(site.ticks());
    }

    private void draw(SkillContext c) {
        var h = c.habit;
        var rng = c.rng;
        glideTier = MaceKit.tier(h, "glide");
        ProfParams sp = MaceKit.params(tiers, h, "armorSwap");
        g = critLead(Math.max(1, MaceKit.drawInt(sp, "armorSwap.g", rng, 2)), MaceKit.tier(h, "maceSmash"), MaceKit.tier(h, "quickSwap"));
        swapDist = h.required("dive.swapDist");
        aimAbove = h.required("dive.aimAbove");
        holdChest = rng.nextDouble() < h.required("elytra.holdChest");
        needApex = drawNeedApex(glideTier, rng);
        stalls = h.required("elytra.steepScale") > 0;
        boosts = rng.nextDouble() < h.required("dive.boost.use");
        seenAt = nextFirework = rocketAt = dodgeUntil = gearAt = Long.MIN_VALUE;
        fireworkRequest.reset();
        lastMove = null;
        opening = GlideChoice.KEEP;
        lastVy = 0;
        seen = c.snap.target() == null ? -1 : c.snap.target().id;
        jumpHeld = wasBoosting = firedFirework = false;
    }

    /** 看不见目标时升空找人 */
    void beginRecon(SkillContext c) {
        begin(c);
        seen = -1;
    }

    void begin(SkillContext c) {
        Snapshot s = c.snap;
        draw(c);
        // wemmbu_1207 §6：选招时算过的起飞格（同一 tick、同一缓存）
        walkTo = site(s, c.habit).walk();
        if (walkTo != null) {
            walkLimit = (long) Math.ceil(walkTicks(s, walkTo) * WALK_SLACK) + WALK_EXTRA;
            enter(Phase.WALK, s);
            listener.event(String.format(Locale.ROOT, "walk to takeoff d=%.1f", Vec3.horizontalDistance(s.self.pos, walkTo)), s);
            return;
        }
        takeoffStart(c);
    }

    /** wemmbu_1207 §6：走去起飞格的时限 = 直走用时 × WALK_SLACK + WALK_EXTRA（绕一点、起步；AI 助手代定） */
    static final double WALK_SLACK = 2;
    static final int WALK_EXTRA = 20;
    /** 走到起飞格这么近（水平）就起飞：起飞格验过 LiftProbe.TAKEOFF_SLACK 0.3 的余量 */
    static final double WALK_REACHED = 0.25;
    private Vec3 walkTo;
    private long walkLimit;

    private void takeoffStart(SkillContext c) {
        Snapshot s = c.snap;
        MaceView m = s.mace;
        boolean w = WindLift.available(s);
        boolean groundOk = groundOk(s, c.habit);
        takeoff = c.habit.str("dive.takeoff", "ground");
        if (takeoff.equals("ground") && !groundOk) takeoff = "wind";
        if (takeoff.equals("wind") && !w) takeoff = "ground";
        if (!m.wearingElytra && m.elytraHotbar < 0) enter(Phase.PREP, s);
        else if (takeoff.equals("ground")) enter(m.wearingElytra ? Phase.JUMP : Phase.EQUIP, s);
        else startWind(c);
        listener.event("start takeoff=" + takeoff, s);
    }

    /** 滑翔顺路锤砸（§4.6）：Descend 让出、鞘翅在身上，从俯冲接手 */
    void beginFromGlide(SkillContext c) {
        beginFromGlide(c, GlideChoice.KEEP);
    }

    void beginFromGlide(SkillContext c, GlideChoice choice) {
        draw(c);
        steer(choice, c.snap.tick + 1);
        enter(Phase.FLY, c.snap);
        listener.event("glideSmash", c.snap);
    }

    /** 别的拉升（珍珠风弹）之后在空中换鞘翅：穿上 → 展开 → 视距离直接俯冲或补烟花 */
    void beginAirborne(SkillContext c) {
        draw(c);
        takeoff = "air";
        enter(Phase.FLY, c.snap);
    }

    /** 砸中被风爆弹起：rediveDelay 后切回鞘翅、空格展开（作者砸 → 切回鞘翅 3/6/18 tick，96% 会切回） */
    void beginRedive(SkillContext c, long hitAt) {
        draw(c);
        rediveAt = hitAt + Math.max(3, Math.round(c.habit.required("dive.rediveDelay")));
        enter(Phase.REDIVE, c.snap);
    }

    private double dodgeYaw, dodgePitch;
    private long dodgeUntil = Long.MIN_VALUE, gearAt = Long.MIN_VALUE;
    /** 闪开的方向保持几 tick；换装交出去几 tick 没到账就重交；一直够不着几 tick 放弃 */
    private static final int DODGE_HOLD = 8, GEAR_WAIT = 3, FLY_LIMIT = 400, BLIND = 25;

    boolean rocketReady(SkillContext c) {
        return c.snap.self.gliding && rocketSlot(c.snap, c.habit) >= 0 && c.snap.self.fireworkBoostLeft <= 0 && !fireworkRequest.pending();
    }

    /** 头顶有人砸下来（COUNTER1218）：先朝给定方向放一发闪开，之后照表重新抢高 */
    void beginDodge(SkillContext c, double yaw, double pitch) {
        draw(c);
        dodgeYaw = yaw;
        dodgePitch = pitch;
        dodgeUntil = c.snap.tick + DODGE_HOLD;
        nextFirework = c.snap.tick;
        enter(Phase.FLY, c.snap);
    }

    private Out fly(SkillRun r, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        MaceView m = s.mace;
        Snapshot.EnemyView t = s.target();
        long now = s.tick;
        if (s.self.onGround) return landed(s);
        if (t != null && t.visible) seen = t.id;
        // 抬头爬升时他会离开视野
        if (t == null ? lastMove == FlightTable.Move.CLIMB && now - seenAt < BLIND : t.id != seen) return scout(r, c, out);
        if (t == null || lostSight(t, now, 45) || now - phaseAt > FLY_LIMIT || m.chestHotbar < 0 && m.wearingElytra) return giveUp("fly");
        double need = t.large ? Math.max(needApex, LARGE_ABOVE) : needApex;
        boolean boosting = s.self.fireworkBoostLeft > 0, pushed = boostedDiveAllowed(c.habit, s.self.fireworkBoostLeft);
        Vec3 goal = predicted(s, CLIMB_AHEAD);
        double vy = s.self.vel.y(), above = s.self.pos.y() - t.pos.y();
        boolean rocket = boosting || fireworkRequest.pending() || canBoost(s, c.habit);
        double apex = apexNearest(s.self.pos.y(), vy, lastVy, boosting, s.self.pitch) - goal.y();
        lastVy = vy;
        var body = s.self.gliding ? FlightTable.Body.GLIDING : m.wearingElytra ? FlightTable.Body.WINGS : FlightTable.Body.CHEST;
        double[] st = {s.self.pos.x(), s.self.pos.y(), s.self.pos.z(), s.self.vel.x(), vy, s.self.vel.z(), s.self.fallDistance, s.self.yaw};
        boolean up = lastMove == FlightTable.Move.CLIMB;
        var where = FlightTable.where(above, apex, vy, up ? need : need - SLACK, rocket);
        if (now >= openingUntil || !t.visible || body != FlightTable.Body.GLIDING) opening = GlideChoice.KEEP;
        if (body == FlightTable.Body.GLIDING && t.visible) {
            if (opening == GlideChoice.KEEP && t.eating && where == FlightTable.Where.LEVEL)
                opening = GlideChoice.choose(s, c.habit);
            if (opening == GlideChoice.DIVE) where = FlightTable.Where.BELOW;
            if (opening == GlideChoice.CLIMB && rocket) where = FlightTable.Where.LEVEL;
        }
        // 快到他头顶了就不再挑换甲到接触的间隔；胸甲已经往下掉时，推演差一点也接着砸
        double[] hit = DivePlan.contact(s, st, 0, body == FlightTable.Body.CHEST ? 1 : above < FlightTable.HIGH + 2 ? Math.min(g, 2) : g, s.self.pitch);
        boolean falling = body == FlightTable.Body.CHEST && vy < 0 && s.self.fallDistance > Ballistics.SMASH_MIN_FALL;
        // 滑翔里：现在换，还是照推演再滑几 tick 换更准
        DivePlan.Result plan = body == FlightTable.Body.GLIDING && where == FlightTable.Where.BELOW && vy < RISE_OK ? DivePlan.plan(s, g, 0, boostLeft(s), lastPitch) : null;
        boolean lands = t.visible && vy < RISE_OK && (pushed || body != FlightTable.Body.GLIDING) && (plan == null || plan.swapNow() || above < FlightTable.HIGH + 2) && (hit[0] > Double.NEGATIVE_INFINITY || falling && hit[1] < NEAR_MISS);
        var move = now < dodgeUntil && s.self.gliding ? FlightTable.Move.DODGE : FlightTable.move(where, body, vy, lands, rocket);
        if (move == FlightTable.Move.STALL && !stalls || move == FlightTable.Move.DIVE && !pushed) move = FlightTable.Move.COAST;
        if (move != lastMove) listener.event("fly " + where.name().toLowerCase(Locale.ROOT) + " " + body.name().toLowerCase(Locale.ROOT) + " > " + move.name().toLowerCase(Locale.ROOT), s);
        lastMove = move;
        boolean press = move == FlightTable.Move.OPEN && !jumpHeld;
        jumpHeld = press;
        MaceKit.keys(r, out, 0, 0, press, false);
        switch (move) {
            case DODGE -> {
                MaceKit.look(r, out, Aim.steady(MaceKit.along(s, dodgeYaw, dodgePitch)));
                boolean aimed = Math.abs(Angles.wrap(dodgeYaw - s.self.yaw)) < 25 && Math.abs(dodgePitch - s.self.pitch) < 25;
                if (aimed && !boosting && rocketDue(c, now)) fire(r, out, c, "firework dodge");
            }
            case CLIMB -> {
                double pitch = climbPitch(s, goal);
                lookToward(r, out, s, goal, pitch);
                if (s.self.pitch < pitch + 20 && !boosting && rocketDue(c, now)) fire(r, out, c, "firework");
            }
            case COAST -> lookToward(r, out, s, goal, vy < -0.3 ? -10 : 2);
            case DIVE -> {
                if (WallRisk.choose(s, c.habit, rocket) == WallRisk.Choice.ABORT) return giveUp("fly wall");
                // 俯冲时再放一发加速：一趟一次，带着推进也砸得到才放
                if (boosts && s.self.pitch > 5 && vy < 0 && Vec3.horizontalDistance(s.self.pos, t.pos) > 6 && (boosting || rocketDue(c, now))
                        && rocketSlot(s, c.habit) >= 0 && DivePlan.plan(s, g, 1, Ballistics.fireworkLifeMin(m.fireworkFlight), lastPitch).ok() && fire(r, out, c, "boost")) {
                    boosts = false;
                    return Out.RUNNING;
                }
                var p = plan != null ? plan : DivePlan.plan(s, g, 0, boostLeft(s), lastPitch);
                lastPitch = p.pitch();
                // 推演说够得着就照它的俯仰；够不着先对着人飞
                if (p.ok()) MaceKit.look(r, out, Aim.steady(MaceKit.along(s, p.yaw(), p.pitch())));
                else MaceKit.look(r, out, MaceKit.trackPoint(s, aimPoint(s), 0.5));
            }
            case STALL, SWAP -> gear(r, out, s, m.chestHotbar);
            case WINGS -> {
                if (m.elytraHotbar < 0 || !m.elytraUsable) return giveUp("fly wings");
                MaceKit.look(r, out, MaceKit.trackPoint(s, aimPoint(s), 0.5));
                gear(r, out, s, m.elytraHotbar);
            }
            case OPEN -> MaceKit.look(r, out, MaceKit.trackPoint(s, aimPoint(s), 0.5));
            case WAIT -> {
                MaceKit.look(r, out, MaceKit.trackPoint(s, aimPoint(s), 0.5));
                stallSteer(r, out, s, ticksToApex(vy) + OPEN_TICKS);
            }
            case STRIKE -> {
                swapAt = now - 1;
                listener.event("swap", s);
                listener.event("chest on", s);
                return Out.SWAPPED;
            }
        }
        return Out.RUNNING;
    }

    /** 还没看见人：抬头直上，升够了换胸甲，往下掉着环视；看见人就回到 {@link #fly} */
    private Out scout(SkillRun r, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        MaceView m = s.mace;
        long now = s.tick;
        double vy = s.self.vel.y(), top = m.height(apex(s.self.pos.y(), vy));
        boolean boosting = s.self.fireworkBoostLeft > 0 || fireworkRequest.pending();
        if (now - phaseAt > FLY_LIMIT || m.chestHotbar < 0 && m.wearingElytra) return giveUp("scout");
        MaceKit.keys(r, out, 0, 0, false, false);
        if (s.self.gliding) {
            lastMove = FlightTable.Move.CLIMB;
            MaceKit.look(r, out, MaceKit.flick(s, s.self.yaw, SCOUT_PITCH, 2));
            if (!(top < needApex) && vy > FlightTable.RISING) gear(r, out, s, m.chestHotbar);
            else if (!boosting && rocketSlot(s, c.habit) < 0) return giveUp("scout rockets");
            else if (!boosting && s.self.pitch < SCOUT_PITCH + 20 && rocketDue(c, now)) fire(r, out, c, "firework");
            return Out.RUNNING;
        }
        if (m.wearingElytra) {
            jumpHeld = !jumpHeld;
            MaceKit.keys(r, out, 0, 0, jumpHeld, false);
            return Out.RUNNING;
        }
        lastMove = FlightTable.Move.WAIT;
        if (vy < -0.55 || top < 8) return giveUp("scout unseen");
        MaceKit.look(r, out, MaceKit.flick(s, s.self.yaw + 42, 46, 8));
        return Out.RUNNING;
    }

    private static final double SCOUT_PITCH = -85;
    private FlightTable.Move lastMove;
    private static final double RISE_OK = 0.1, NEAR_MISS = 1.5, SLACK = 3;

    private void gear(SkillRun r, IntentSink out, Snapshot s, int slot) {
        if (gearAt != Long.MIN_VALUE && s.tick - gearAt < GEAR_WAIT) return;
        gearAt = s.tick;
        MaceKit.use(r, out, slot);
    }

    private void enter(Phase p, Snapshot s) {
        phase = p;
        phaseAt = s.tick;
        prepTxn = null;
        lastPitch = s.self.pitch;
        listener.event(p.name().toLowerCase(Locale.ROOT), s);
    }

    private void startWind(SkillContext c) {
        wind.start(c, WindLift.Use.ELYTRA);
        enter(Phase.WIND, c.snap);
    }

    Out tick(SkillRun r, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        boolean pending=fireworkRequest.pending();
        boolean confirmed=fireworkRequest.observe(s.tick,s.mace.rocketStock,ItemIds.ROCKET.equals(s.report.consumed),s.self.fireworkBoostLeft>0);
        if(ItemIds.ROCKET.equals(s.report.consumed)||confirmed){
            if(!firedFirework){firedFirework=true;listener.event("rocket confirmed",s);}
            rocketAt=s.tick;
        }
        if(pending&&!fireworkRequest.pending()&&s.self.fireworkBoostLeft>0)wasBoosting=true;
        if(fireworkRequest.expired(s.tick)){
            fireworkRequest.reset();nextFirework=s.tick;
            listener.event("firework request expired; reevaluate current demand",s);
        }
        if (MaceAir.DEBUG && s.target() != null && !s.self.onGround) {
            Snapshot.EnemyView t = s.target();
            listener.event(String.format(Locale.ROOT, "el %s hd=%.1f above=%.1f vy=%.2f vh=%.2f yaw=%.0f pitch=%.1f dist=%.1f fd=%.1f boost=%d", phase(),
                    io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(s.self.pos, t.pos), s.self.pos.y() - t.pos.y(), s.self.vel.y(), s.self.vel.horizontalLength(), s.self.yaw, s.self.pitch, t.dist, s.self.fallDistance, s.self.fireworkBoostLeft), s);
        }
        if (s.self.onGround && (phase == Phase.PREP || phase == Phase.EQUIP || phase == Phase.JUMP || phase == Phase.WIND) && !takeoffClear(s, c.habit)) {
            cancelFirework();
            return Out.FAILED;
        }
        Out result=switch (phase) {
            case WALK -> walk(r, c, out);
            case PREP -> prep(r, c, out);
            case EQUIP -> equip(r, c, out);
            case JUMP -> jump(r, c, out);
            case WIND -> windTakeoff(r, c, out);
            case REDIVE -> redive(r, c, out);
            case FLY -> fly(r, c, out);
        };
        if(result!=Out.RUNNING)cancelFirework();
        return result;
    }

    /** wemmbu_1207 §6：疾跑直走到起飞格，到了照常起飞；超时 = 这一趟失败（EngageSlot 的失败冷却） */
    private Out walk(SkillRun r, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        if (s.self.onGround && Vec3.horizontalDistance(s.self.pos, walkTo) <= WALK_REACHED) {
            listener.event("takeoff site reached ticks=" + (s.tick - phaseAt), s);
            takeoffStart(c);
            return Out.RUNNING;
        }
        if (s.tick - phaseAt > walkLimit) {
            listener.event("takeoff walk timeout ticks=" + (s.tick - phaseAt), s);
            return Out.FAILED;
        }
        lookToward(r, out, s, walkTo, 0);
        MaceKit.keys(r, out, 1, 0, false, Vec3.horizontalDistance(s.self.pos, walkTo) > 1.5);
        return Out.RUNNING;
    }

    FireworkRequest fireworkRequest() { return fireworkRequest; }
    void fireworkRequest(FireworkRequest request) { fireworkRequest = request; }

    /** Stop the old phase's native reservation without erasing the unresolved consumption ledger lent to Recovery. */
    void stopFireworkRequests(){nextFirework=Long.MIN_VALUE;}

    void cancelFirework(){
        fireworkRequest.reset();nextFirework=Long.MIN_VALUE;
    }

    private static void inv(SkillRun r, IntentSink out, Object op) {
        out.submit(Intent.of(r).put(Channel.HOTBAR, op).put(Channel.MOUSE_R, Button.RELEASE));
    }

    /** 背包整理：取物原子（hotbar_v2 §2）把背包主区的鞘翅换进快捷栏空格（开 → 换 → 关，inv.fetchTicks tick） */
    private Out prep(SkillRun r, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        MaceView m = s.mace;
        long now = s.tick;
        if (now - phaseAt > 120) return Out.FAILED;
        MaceKit.keys(r, out, 0, 0, false, false);
        if (prepTxn != null) {
            AtomResult res = prepTxn.result();
            if (res == null) {
                inv(r, out, prepTxn);
                return Out.RUNNING;
            }
            prepTxn = null;
            if (!res.done()) return Out.RUNNING;
            listener.event("prep done", s);
        }
        if (m.elytraHotbar >= 0) {
            afterPrep(c);
            return Out.RUNNING;
        }
        if (s.descend.screenOpen) {
            inv(r, out, InvOp.CLOSE);
            return Out.RUNNING;
        }
        if (m.elytraInv < 0 || m.emptySlot < 0) return Out.FAILED;
        invTo = m.emptySlot;
        invFrom = m.elytraInv;
        prepTxn = io.github.noncontextual.playerecho.brain.control.Fetch.of(invFrom, invTo, io.github.noncontextual.playerecho.brain.control.Fetch.ticks(c.habit), "elytra", null).borrow().txn();
        inv(r, out, prepTxn);
        return Out.RUNNING;
    }

    private void afterPrep(SkillContext c) {
        if (takeoff.equals("ground")) enter(Phase.EQUIP, c.snap);
        else startWind(c);
    }

    /** 地面穿鞘翅：选鞘翅格右键（胸甲换到这一格） */
    private Out equip(SkillRun r, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        MaceView m = s.mace;
        long now = s.tick;
        MaceKit.keys(r, out, 0, 0, false, false);
        lookAtTarget(r, out, s, 0);
        if (m.wearingElytra) {
            enter(Phase.JUMP, s);
            return Out.RUNNING;
        }
        if (now - phaseAt > 20 || m.elytraHotbar < 0 || overheadDiver(s)) return Out.FAILED;
        if ((now - phaseAt) % 3 == 0) MaceKit.use(r, out, m.elytraHotbar);
        return Out.RUNNING;
    }

    /** 仅在头顶临近致死俯冲（<6t 砸脸窗口）时暂缓脱胸甲穿鞘翅（F26） */
    private static boolean overheadDiver(Snapshot s) {
        for (Snapshot.EnemyView e : s.targets) {
            if (!e.visible || !"mace".equals(e.mainHandClass)) continue;
            double dy = e.pos.y() - s.self.pos.y();
            if (dy > 4.0 && e.estVel.y() < -0.55 && Vec3.horizontalDistance(s.self.pos, e.pos) < 6.0) return true;
        }
        return false;
    }

    /** 地面烟花起飞：T 按空格起跳、T+1 松、T+2 再按（空中边沿 → 展开） */
    private Out jump(SkillRun r, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        long k = s.tick - phaseAt;
        lookAtTarget(r, out, s, -20);
        if (s.self.gliding) {
            listener.event("takeoff ground", s);
            enter(Phase.FLY, s);
            return fly(r, c, out);
        }
        if (k > 20) return Out.FAILED;
        boolean press = k <= 1 || k >= 3 && !s.self.onGround && !jumpHeld && (k == 3 || k % 3 == 0);
        jumpHeld = press;
        MaceKit.keys(r, out, 0, 0, press, false);
        if (holdChest && s.mace.chestHotbar >= 0) MaceKit.select(r, out, s.mace.chestHotbar);
        else MaceKit.select(r, out, rocketSlot(s, c.habit));
        return Out.RUNNING;
    }

    /** 风弹起飞：正下方风弹跳（WindLift.ELYTRA），离地后穿鞘翅 → open */
    private Out windTakeoff(SkillRun r, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        WindLift.Out w = wind.tick(r, c, out);
        if (w == WindLift.Out.FAILED) return Out.FAILED;
        if (w == WindLift.Out.AIRBORNE) {
            listener.event("takeoff wind", s);
            enter(Phase.FLY, s);
        }
        return Out.RUNNING;
    }

    /** 烟花：上一发推进结束（或还没放过）再等 firework.gap tick */
    private boolean rocketDue(SkillContext c, long now) {
        int boost = c.snap.self.fireworkBoostLeft;
        if(fireworkRequest.pending())return false;
        if (boost > 0) {
            wasBoosting = true;
            return false;
        }
        if (wasBoosting || nextFirework == Long.MIN_VALUE) {
            wasBoosting = false;
            nextFirework = now + Math.max(0, MaceKit.drawInt(MaceKit.params(tiers, c.habit, "firework"), "firework.gap", c.rng, 2));
        }
        return now >= nextFirework && rocketSlot(c.snap, c.habit) >= 0;
    }

    /** 烟花还推几 tick：快照只知道推进有没有在（看得见尾焰），剩余按放出的那发的平均寿命估（飞行时长写在物品上，时长 1 = 25.5、3 = 45.5） */
    int boostLeft(Snapshot s) {
        return s.self.fireworkBoostLeft == 0 ? 0 : (int) Math.max(1, Math.min(rocketLife + 5.5, rocketAt + rocketLife - s.tick));
    }

    private boolean fire(SkillRun r, IntentSink out, SkillContext c, String what) {
        Snapshot s = c.snap;
        int slot = rocketSlot(s, c.habit);
        if (fireworkRequest.pending() || slot < 0 || s.self.glideStalled) return false;
        MaceKit.use(r, out, slot);
        fireworkRequest.submit(s.tick,s.mace.rocketStock,s.mace.fireworkFlight,s.self.fireworkBoostLeft>0);
        rocketLife = Ballistics.fireworkLifeMean(s.mace.fireworkFlight);
        nextFirework = Long.MAX_VALUE;
        listener.event(what, s);
        return true;
    }

    /**
     * I1/I3 (first_principles_1104 A5): a dive only makes sense against someone whose place we know, seen or remembered (F5-1218).
     * Once the target has been lost longer than the limit the premise is gone and the flight hands back to recovery.
     */
    private boolean lostSight(Snapshot.EnemyView t, long now, int limit) {
        if (t != null && t.located() || seenAt == Long.MIN_VALUE) seenAt = now;
        return now - seenAt > limit;
    }

    /** 爬升时到终切的估计 tick 数：烟花 → 停滑 2、停 9、切回展开 3、第二段 9（作者 20:29 中位） */
    static final double CLIMB_AHEAD = 24;

    /** 俯冲瞄点：目标外推位置上方 aimAbove 格（Wemmbu / LettuceK 的 ~3.5 格）；glide ≥ 2 按距离 / 速度外推 */
    private Vec3 aimPoint(Snapshot s) {
        Snapshot.EnemyView t = s.target();
        if (t == null) return s.self.eye;
        double speed = Math.max(0.8, s.self.vel.length());
        double lead = glideTier >= 2 ? Math.min(15, t.dist / speed) : 0;
        lead += Math.max(0, t.viewDelay - Snapshot.EnemyView.CLIENT_LAG);
        // 远处瞄目标上方 aimAbove 格（滑行线落在头顶），进到换甲距离附近渐渐改瞄上半身：换甲那一刻准星已经压在人身上
        // （作者换甲前 5 tick 平均俯仰中位 44°，比瞄头顶 3.5 格陡、比瞄身体缓）
        double blend = Math.max(0, Math.min(1, (t.dist - swapDist) / 6));
        double eyeH = Math.max(0.5, t.eye.y() - t.pos.y());
        return MaceKit.ahead(s, t, lead).add(new Vec3(0, eyeH * 0.8 + (aimAbove - eyeH * 0.8) * blend, 0));
    }

    /** 作者 11-14：接近可以用烟花，零俯冲推进权重时须先等尾焰结束再推杆，不把赶路变成烟花锤。 */
    static boolean boostedDiveAllowed(io.github.noncontextual.playerecho.brain.data.HabitView habit, int boostLeft) {
        return boostLeft <= 0 || habit.required("dive.boost.use") > 0;
    }

    /** 砸中弹起：等 rediveDelay 再照表飞 */
    private Out redive(SkillRun r, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        if (s.self.onGround) return landed(s);
        if (s.self.gliding || s.tick >= rediveAt) {
            enter(Phase.FLY, s);
            return fly(r, c, out);
        }
        lookAtTarget(r, out, s, 20);
        MaceKit.keys(r, out, 0, 0, false, false);
        return Out.RUNNING;
    }

    /** 转收尾的出口（方法#序号），日志用 */
    private String gaveUp = "-";

    private Out giveUp(String at) {
        gaveUp = at;
        return Out.RECOVER;
    }

    String gaveUp() {
        return gaveUp;
    }

    private Out landed(Snapshot s) {
        if (s.mace.wearingElytra) return giveUp("landed#1");
        listener.event("landed", s);
        return Out.LANDED;
    }

    private static void lookToward(SkillRun r, IntentSink out, Snapshot s, Vec3 at, double pitch) {
        MaceKit.look(r, out, Aim.steady(MaceKit.along(s, Ballistics.yawTo(at.x() - s.self.pos.x(), at.z() - s.self.pos.z()), pitch)));
    }

    private static void lookAtTarget(SkillRun r, IntentSink out, Snapshot s, double pitch) {
        Snapshot.EnemyView t = s.target();
        double yaw = t == null ? s.self.yaw : Ballistics.yawTo(t.pos.x() - s.self.pos.x(), t.pos.z() - s.self.pos.z());
        MaceKit.look(r, out, Aim.steady(MaceKit.along(s, yaw, pitch)));
    }
}
