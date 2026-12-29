package io.github.noncontextual.playerecho.brain.skill.melee;

import io.github.noncontextual.playerecho.brain.control.route.Primitives;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.core.Angles;
import io.github.noncontextual.playerecho.brain.core.ItemAttack;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.DebugCat;
import io.github.noncontextual.playerecho.brain.core.DiveForecast;
import io.github.noncontextual.playerecho.brain.core.Mechanics;
import io.github.noncontextual.playerecho.brain.core.MoveGuard;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.brain.core.Knockback;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.WebWindow;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.skill.ActionPool;
import io.github.noncontextual.playerecho.brain.skill.MaceKit;
import io.github.noncontextual.playerecho.brain.skill.Skill;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;

/** REACH1226 */
public final class ChaseUtility {
    public enum Option { SPRINT, GROUND, CRIT }

    public interface Action extends Skill {
        default double bid(Prepared projection) { return Double.NaN; }
        default double bid(Prepared projection, SkillContext c) { return bid(projection); }
        /** 估计里算的出手 tick */
        default int at(Prepared projection) { return projection.ready(); }
    }

    /** 原版：基础击退、疾跑附加击退、攻击者疾跑一击后的水平速度倍数、实体触及 */
    static final double BASE_KB = 0.4, SPRINT_KB = 0.5, ATTACKER_SLOW = 0.6, REACH = 3.0;
    /** 击退前后对比的模拟长度（tick）：落地后 ~10 tick 内速度差已衰减到 1e-3 以下 */
    static final int SIM = 40;
    static final int CRIT_FROM = Footwork.OPEN.critFrom();

    /**
     * @param reachDist 眼到对手碰撞箱的距离；flee 对手沿 兵→对手 的速度（格 / tick，后退为正）；self 兵自己沿同一方向的速度；
     * due 离出手点的 tick；fall 离能暴击的下落段的 tick；cooldown 满冷却 tick；pushEdge 对手沿该方向到会摔那一列的距离（没有 = +∞）；pushDrop 那一列的落差（虚空 / 岩浆 = +∞）；
     * remaining / dropHits 他剩的血、摔下那一列掉的血，都按一下普通命中为 1
     */
    public record Situation(double reachDist, double flee, double self, int due, int fall, int cooldown, boolean targetOnGround, double targetVy,
                            double pushEdge, double pushDrop, int webTicks, double wall, int answerAt, double counter,
                            double spread, double sprint, double critical, int swapTicks, double remaining, double dropHits) {
        int next(Option o) {
            return Math.max(1, cooldown) + (o == Option.GROUND ? 0 : swapTicks);
        }
    }

    /** 本兵习惯 crit.chase.*（defaults.json）：λ、视野 H（tick） */
    public record Params(double weight, double horizon) {
        public static Params of(HabitView h) {
            return new Params(h.need("crit.chase.weight"), h.need("crit.chase.horizon"));
        }
    }

    private ChaseUtility() {}

    /** REACH1226 */
    record Outcome(double extra, int landTick, double landX, double landY, double counter) {}

    static void strike(Knockback path, Option o) {
        strike(path, o, 0);
    }

    private static void strike(Knockback path, Option o, double angle) {
        path.hit(BASE_KB);
        if (o == Option.SPRINT) path.hit(SPRINT_KB * Math.cos(angle));
    }

    static Outcome project(Situation s, Option o, int tau, double gap) {
        return project(s, o, tau, gap, null, 0);
    }

    private static Outcome project(Situation s, Option o, int tau, double gap, Approach start, double angle) {
        double forward = start == null ? s.flee * tau : start.forward;
        double wall = Math.max(0, s.wall - forward);
        double edge = Math.max(0, s.pushEdge - forward);
        boolean grounded = start == null ? s.targetOnGround : start.grounded;
        var path = new Knockback(start == null ? s.flee : start.flee, grounded ? 0 : s.targetVy, s.flee, wall, grounded);
        strike(path, o, angle);
        double side = 0, lateral = SPRINT_KB * Math.sin(angle);
        int land = 0;
        double x = 0, y = 0, over = Double.NaN;
        double speed = start == null ? s.self : start.inward;
        if (o == Option.SPRINT) speed *= ATTACKER_SLOW;
        var race = new Exchange(Math.min(SIM, s.next(o)), (start == null ? s.answerAt : start.reply) - tau, s.counter,
                speed, REACH, REACH + KeepRange.DEADBAND, Primitives.RUN,
                o == Option.CRIT ? Footwork.OPEN.critTicks() : start == null ? 0 : start.airborne, s.spread);
        for (int i = 1; i <= SIM; i++) {
            if (lateral != 0) {
                side += lateral;
                if (Math.abs(side) > Ballistics.BODY_HALF_WIDTH) edge = Double.POSITIVE_INFINITY;
            }
            if (lateral != 0) lateral *= path.grounded ? Knockback.GROUND_DRAG : Ballistics.AIR_DRAG;
            path.advance(path.floor(edge, s.pushDrop));
            if (path.y < 0 && Double.isNaN(over)) over = path.x - s.flee * i;
            if (land == 0 && path.grounded) {
                land = i;
                x = path.x;
                y = path.y;
            }
            if (i <= s.next(o)) race.advance(i, side == 0 ? gap + path.x : Math.hypot(gap + path.x, side), path.y, path.drift(Exchange.COAST), path.drift(s.next(o) - i));
        }
        double extra = Double.isNaN(over) ? path.x - Math.min(wall, s.flee * SIM) : over;
        if (side != 0 && Double.isNaN(over)) extra += Math.hypot(gap + extra, side) - (gap + extra);
        return new Outcome(extra, land, x, y, race.counter());
    }

    static int strikeTick(Option o, Situation s) {
        return o == Option.CRIT ? Math.max(s.due, s.fall) : Math.max(0, s.due);
    }

    /** 一个候选的各项（chase_utility §3）：伤害倍数 m、追击代价 L（乘 λ 前）、地形收益 B、出手 tick τ、合计 U */
    public record Terms(double m, double l, double b, int tau, double counter, double u) {}

    /** 出手时够不着（g &gt; 3.0）= 这一下打不出：m = 0、没有击退，只剩等的 τ 与按 g 追回的代价 */
    public static Terms terms(Option o, Situation s, Params p) {
        return terms(o, s, p, null);
    }

    private static Terms terms(Option o, Situation s, Params p, Approach start) {
        return terms(o, s, p, start, Math.max(strikeTick(o, s), start == null ? 0 : start.tick));
    }

    private static Terms terms(Option o, Situation s, Params p, Approach start, int tau) {
        return terms(o, s, p, start, tau, 0);
    }

    private static Terms terms(Option o, Situation s, Params p, Approach start, int tau, double angle) {
        int c = Math.max(1, s.cooldown);
        double wait = (double) tau / c;
        double g = Math.max(0, (Double.isNaN(s.reachDist) ? REACH : s.reachDist) + (s.flee - s.self) * tau);
        if (start != null) g = Math.max(0, start.gap + (tau - start.tick) * (s.flee - start.inward));
        boolean lands = g <= REACH;
        int open = start == null ? 0 : start.open;
        for (int i = Math.max(s.answerAt, start == null ? 0 : start.tick); i < Math.min(SIM, tau); i++) {
            double distance = start == null ? s.reachDist + (s.flee - s.self) * i : start.gap + (s.flee - start.inward) * (i - start.tick);
            if (distance <= REACH) open++;
        }
        double before = Exchange.risk(open, s.spread);
        double airRisk = start == null ? 0 : start.airRisk;
        double damage = o == Option.CRIT ? s.critical - airRisk * (s.critical - 1) : o == Option.SPRINT ? s.sprint : 1;
        double m = lands ? Math.min(s.remaining, damage) : 0;
        double k = 0, counter = 0, bonus = 0;
        if (lands && tau < s.webTicks) {
            var path = new Knockback(0, 0, 0, s.wall, false);
            strike(path, o, angle);
            k = path.nextX() * WebWindow.SLOW;
        } else if (lands) {
            Outcome result = project(s, o, tau, g, start, angle);
            k = result.extra;
            counter = result.counter;
            if (k > 0 && (result.landY < 0 || result.landTick == 0 && Double.isFinite(s.pushEdge)))
                bonus = Math.min(s.remaining - m, (s.pushEdge <= 0 ? 1 : Math.min(1, k / s.pushEdge)) * s.dropHits);
        }
        boolean finish = m + bonus >= s.remaining;
        counter = before * s.counter + (finish ? 0 : (1 - before) * counter);
        double speed = start == null ? s.self : start.inward, kept = lands && o == Option.SPRINT ? ATTACKER_SLOW : 1;
        // 往前冲的被这一下减掉的，往后飘的要先停住的
        double own = (speed > 0 ? speed * (1 - kept) : -speed * kept)
                * (start != null && start.airborne > 0 ? Ballistics.airDrift(start.airborne) : 1 / (1 - Knockback.GROUND_DRAG));
        double close = Primitives.RUN - s.flee;
        double need = Math.max(0, g + k + own - REACH);
        double t = need <= 0 ? 0 : close <= 0 ? p.horizon : Math.min(p.horizon, need / close);
        double l = finish ? 0 : Math.max(0, t - s.next(o)) / c;
        if (lands && !finish) wait += (double) (s.next(o) - c) / c;
        return new Terms(m, l, bonus, tau, counter, m + bonus - p.weight * l - wait - counter);
    }

    public static double utility(Option o, Situation s, Params p) {
        return terms(o, s, p).u();
    }

    // LOOP1226
    static int fallIn(Snapshot.SelfView s, int due) {
        int fall = s.onGround ? CRIT_FROM : Mechanics.ticksToFall(s.vel.y(), s.fallDistance);
        return due - fall < Footwork.OPEN.airTicks() - CRIT_FROM ? fall : CRIT_FROM;
    }

    /** 看得见他时的局面（flee 为负 = 对手迎面来）；看不见为 null */
    public static Situation situation(SkillContext c) {
        Snapshot.EnemyView t = c.target();
        if (t == null || !t.visible || !t.inReach && !Double.isFinite(t.reachDist)) return null;
        Snapshot.SelfView s = c.self();
        Vec3 away = t.pos.sub(s.pos);
        double h = Math.hypot(away.x(), away.z());
        if (h < 1e-6) return null;
        SprintHit.EdgeView view = SprintHit.edgeView(c);
        int due = MeleeSkill.ticksToReady(c);
        int webTicks = t.webFeet || t.webHead ? WebWindow.observed(t).ticks() : 0;
        int answerAt = Exchange.answer(t);
        double hit = Exchange.hit(c.snap, t, 1);
        double critical = Exchange.hit(c.snap, t, Footwork.CRIT_MULT);
        double sprint = hit;
        var inv = c.snap.inv;
        double swap = inv.heldBase > 0 && c.snap.mace.breach > 0 ? BreachSwap.chance(c, MeleeSkill.weapon(c), due) : 0;
        if (swap > 0) {
            double base = inv.heldBase;
            double sharp = inv.heldDamage - base;
            int breach = c.snap.mace.breach;
            hit = t.meleeTaken(inv.heldDamage, 0);
            sprint = hit + swap * (t.meleeTaken(base, breach) - hit);
            double raw = base * Footwork.CRIT_MULT;
            critical = t.meleeTaken(raw + sharp, 0);
            critical += swap * (t.meleeTaken(raw, breach) - critical);
        }
        double counter = Exchange.danger(c.snap, t, hit);
        return new Situation(view.ahead(), Exchange.pace(c.snap, t), view.inward(), due, fallIn(s, due),
                Mechanics.ticksToReady(0f, s.attackPerTick, 1.0f), t.onGround, t.lead().y(), t.pushEdge, t.pushDrop, webTicks, t.pushWall, answerAt, counter,
                Exchange.spread(t), sprint / hit, critical / hit, (int) Math.round(BreachSwap.LATE * swap), c.snap.foeEhp / hit,
                (Double.isInfinite(t.pushDrop) ? c.snap.foeEhp : Ballistics.protectedFallDamage(t.pushDrop, t.estimatedProtection())) / hit);
    }

    // MELEEBID1228
    private static double direct(Terms t, Params p, double cover, int blockAt) {
        return t.m <= 0 || cover == 0 || t.tau < blockAt ? t.u : t.u - cover * (t.m + t.b - p.weight * t.l);
    }

    static int turn(SkillContext c, double delta) {
        double angle = Math.abs(Angles.wrap(delta));
        return angle == 0 ? 0 : Ballistics.turnTicks(c.snap.lift.flightTurnTicks, angle);
    }

    /** hit = 一下普通命中打掉的血；各招的估计以它为 1，交给选招时乘回生命点 */
    public record Prepared(Situation situation, Params params, double hit, double sprint, double ground, double crit,
                           double cover, int blockAt, Approach start) implements ActionPool.Utility {
        @Override
        public double value(Skill action, SkillContext c) {
            if (!(action instanceof Action strike)) return Double.NaN;
            double bid = Double.isFinite(situation.reachDist) ? strike.bid(this, c) : strike.bid(this);
            if (action instanceof MeleeSkill melee) bid -= melee.late(c, strike.at(this)) / Math.max(1, situation.cooldown);
            return bid * hit;
        }

        int ready() {
            return Math.max(situation.due, start == null ? 0 : start.tick);
        }

        double strike(Option option, int at, Approach arrival, double angle) {
            return direct(terms(option, situation, params, arrival, at, angle), params, cover, blockAt);
        }
    }

    /** SWING1226；flee 他那时沿 兵→他 的速度，reply 他下一刀最早的 tick，airborne 兵还要在空中几 tick */
    record Approach(int tick, double gap, double forward, double inward, boolean grounded, int open, double airRisk,
                    double flee, int reply, int airborne) {
        Approach(Situation s, int tick, double gap, double forward, double inward, boolean grounded, int open, double airRisk) {
            this(tick, gap, forward, inward, grounded, open, airRisk, s.flee, s.answerAt, 0);
        }
    }

    /** 他 reply 那一刀打中我、再过 after 个 tick：我被推开，他跑着打的话自己也慢下来，武器从头冷却 */
    static Approach struck(Prepared p, Snapshot.EnemyView t, int reply, int after) {
        var s = p.situation;
        var start = p.start;
        double inward = start == null ? s.self : start.inward;
        int from = start == null ? 0 : start.tick;
        boolean running = -s.flee > 1 / Primitives.WALK;
        var me = new Knockback(-inward, 0, -Primitives.RUN, Double.POSITIVE_INFINITY, true);
        me.hit(BASE_KB);
        if (running) me.hit(SPRINT_KB);
        var he = new Knockback(running ? s.flee * ATTACKER_SLOW : s.flee, s.targetOnGround ? 0 : s.targetVy, s.flee, Double.POSITIVE_INFINITY, s.targetOnGround);
        for (int i = 1; i <= after; i++) {
            me.advance(0);
            if (reply + i > s.webTicks) he.advance(0);
        }
        double gap = (start == null ? s.reachDist : start.gap) + (s.flee - inward) * (reply - from) + he.x + me.x;
        double forward = (start == null ? 0 : start.forward) + s.flee * (reply - from) + he.x;
        double mine = -me.speed(), his = he.speed();
        int air = 0;
        for (; !me.grounded && air < SIM; air++) me.advance(0);
        return new Approach(reply + after, Math.max(0, gap), forward, mine, he.grounded, 0, 0, his, Exchange.answer(t, reply + after), air);
    }

    private static Approach approach(SkillContext c, Situation s) {
        var path = Exchange.motion(c.snap, c.target());
        double edge = c.habit.num("knock.edge", REACH);
        double advance = 0, retreat = 0, v = s.self, back = s.self, speed = pace(c);
        int land = Exchange.airborne(c.snap);
        for (int tick = 1; tick <= SIM; tick++) {
            boolean air = tick <= land;
            path.advance(path.floor(s.pushEdge, s.pushDrop));
            v += air ? Ballistics.AIR_ACCEL : speed * (1 - Knockback.GROUND_DRAG);
            back -= air ? Ballistics.AIR_ACCEL : (1 - Knockback.GROUND_DRAG) / Primitives.WALK;
            advance += v;
            retreat += back;
            v *= air ? Ballistics.AIR_DRAG : Knockback.GROUND_DRAG;
            back *= air ? Ballistics.AIR_DRAG : Knockback.GROUND_DRAG;
            double dist = s.reachDist + path.x;
            if (tick < SIM && (tick < s.due || dist - advance > REACH)) continue;
            double gap = Math.max(0, Math.clamp(edge, dist - advance, dist - retreat));
            return new Approach(tick, gap, path.x, (dist - gap) / tick * Knockback.GROUND_DRAG, path.grounded,
                    Exchange.exposure(c, s, tick, edge, speed), 0, path.speed(), s.answerAt, Math.max(0, land - tick));
        }
        return null;
    }

    private static double pace(SkillContext c) {
        return running(c) ? Primitives.RUN : 1 / Primitives.WALK;
    }

    private static boolean running(SkillContext c) {
        return c.self().canSprint && !c.self().usingItem;
    }

    /** 跳劈：from tick 后起跳，之前往里跑几分（0 = 一直往外，1 = 一直往里），arrival = 下落时砍到他的那一刻 */
    record Leap(int from, double push, Approach arrival) {}

    /** 从此刻起最早能在下落时砍到他的一跳；够不着为 null */
    static Leap leap(SkillContext c) {
        Situation s = situation(c);
        return s == null || !Double.isFinite(s.reachDist) || s.webTicks > 0 ? null : leap(c, s);
    }

    /** 站在地上、现在就起跳正好最早砍到他 */
    static boolean springs(SkillContext c) {
        if (!c.self().onGround || c.self().usingItem) return false;
        Leap leap = leap(c);
        return leap != null && leap.from == 0;
    }

    /** 跳劈第 k tick 按键给的速度：疾跑着起跳，离地就松疾跑（那一 tick 连 W 一起松），之后只按 W */
    private static double thrust(int k, double speed, boolean run) {
        if (k == 1) return speed * (1 - Knockback.GROUND_DRAG) + (run ? MoveGuard.SPRINT_JUMP : 0);
        return k == 2 && run ? 0 : Ballistics.AIR_ACCEL;
    }

    private static Leap leap(SkillContext c, Situation s) {
        var path = Exchange.motion(c.snap, c.target());
        double edge = c.habit.num("knock.edge", REACH), speed = pace(c);
        boolean run = running(c);
        int land = Exchange.airborne(c.snap);
        double[] his = new double[SIM + 1], rise = new double[SIM + 1], walk = new double[SIM + 1];
        double[] in = new double[SIM + 1], out = new double[SIM + 1], vin = new double[SIM + 1], vout = new double[SIM + 1];
        boolean[] grounded = new boolean[SIM + 1];
        vin[0] = vout[0] = s.self;
        for (int i = 1; i <= SIM; i++) {
            path.advance(path.floor(s.pushEdge, s.pushDrop));
            his[i] = path.x;
            rise[i] = path.height();
            walk[i] = path.speed();
            grounded[i] = path.grounded;
            boolean air = i <= land;
            double drag = air ? Ballistics.AIR_DRAG : Knockback.GROUND_DRAG;
            double a = vin[i - 1] + (air ? Ballistics.AIR_ACCEL : speed * (1 - drag)), b = vout[i - 1] - (air ? Ballistics.AIR_ACCEL : (1 - drag) / Primitives.WALK);
            in[i] = in[i - 1] + a;
            out[i] = out[i - 1] + b;
            vin[i] = a * drag;
            vout[i] = b * drag;
        }
        Leap best = null;
        for (int from = land; from < SIM && (best == null || from + CRIT_FROM < best.arrival.tick); from++) {
            double fast = 0, slow = 0, v = vin[from], w = vout[from], y = 0, vy = MoveGuard.JUMP;
            for (int k = 1; k < Footwork.OPEN.airTicks() && from + k <= SIM; k++) {
                double push = thrust(k, speed, run);
                double drag = k == 1 ? Knockback.GROUND_DRAG : Ballistics.AIR_DRAG;
                fast += v += push;
                slow += w += push;
                v *= drag;
                w *= drag;
                y += vy;
                vy = Ballistics.nextFallVy(vy);
                int at = from + k;
                if (k < CRIT_FROM || at < s.due || best != null && at >= best.arrival.tick) continue;
                double dy = Math.max(0, Math.max(y + DiveForecast.EYE - rise[at] - DiveForecast.HEIGHT, rise[at] - y - DiveForecast.EYE));
                double reach = Math.sqrt(Math.max(0, REACH * REACH - dy * dy)), dist = s.reachDist + his[at];
                double near = dist - in[from] - fast, far = dist - out[from] - slow;
                if (near > reach) continue;
                double share = far <= near ? 1 : Math.clamp((far - Math.min(edge, reach)) / (far - near), 0, 1);
                double gap = Math.max(0, far + (near - far) * share);
                best = new Leap(from, share, new Approach(at, gap, his[at], w + (v - w) * share, grounded[at], 0, 0, walk[at], s.answerAt,
                        Footwork.OPEN.airTicks() - k));
                break;
            }
        }
        return best == null ? null : exposed(c, s, best, his, in, out, vin, vout, speed, run);
    }

    /** 等着起跳和跳在空中时，他能砍到我的各有几 tick */
    private static Leap exposed(SkillContext c, Situation s, Leap l, double[] his, double[] in, double[] out, double[] vin, double[] vout, double speed, boolean run) {
        double x = 0, v = 0;
        int open = 0, air = 0;
        for (int i = 0; i < l.arrival.tick; i++) {
            if (i <= l.from) {
                x = out[i] + (in[i] - out[i]) * l.push;
                v = vout[i] + (vin[i] - vout[i]) * l.push;
            } else {
                boolean first = i == l.from + 1;
                v += thrust(i - l.from, speed, run);
                x += v;
                v *= first ? Knockback.GROUND_DRAG : Ballistics.AIR_DRAG;
            }
            if (i < s.answerAt || s.reachDist + his[i] - x > REACH) continue;
            open++;
            if (i > l.from) air++;
        }
        var a = l.arrival;
        return new Leap(l.from, l.push, new Approach(a.tick, a.gap, a.forward, a.inward, a.grounded, open,
                Exchange.risk(air, s.spread) * Exchange.facing(c.target()), a.flee, a.reply, a.airborne));
    }

    /** WINDOW1226 */
    enum Timing { NORMAL, STRIKE, RELEASE }

    static Timing timing(SkillContext c, int counterWait) {
        return timing(c, counterWait, 0, Double.NaN);
    }

    // TRADE1228
    static int tradeWait(SkillContext c, double left, double floor) {
        var me = c.self();
        var t = c.target();
        if (me.onGround || me.gliding || me.slowFalling || !MeleeSkill.critCapable(me) || !Double.isFinite(floor)
                || !t.crosshair || t.blocking || !Double.isFinite(t.reachDist) || !Arms.main(c.snap, c.habit).equals(Arms.held(c.snap))) return 0;
        int wait = Math.max(Mechanics.ticksToFall(me.vel.y(), me.fallDistance), me.sprinting ? 1 : 0);
        if (wait <= 0 || wait >= left) return 0;
        double height = me.pos.y() - floor, after = Ballistics.heightAfter(height, me.vel.y(), wait);
        if (after <= 0) return 0;
        var path = MaceKit.TargetPath.of(c.snap, t);
        path.advance(t.displayDelay() + wait);
        double drift = Ballistics.airDrift(wait);
        if (DiveForecast.distanceSquared(me.eye.x() + me.vel.x() * drift, me.eye.y() + after - height, me.eye.z() + me.vel.z() * drift,
                path.x(), path.y(), path.z(), t.height(), 0) > REACH * REACH) return 0;
        return timing(c, 0, wait, height) == Timing.RELEASE ? wait : 0;
    }

    static Option atContact(Snapshot.SelfView me, double height, int wait, boolean release) {
        if (me.sprinting && (!release || wait == 0)) return Option.SPRINT;
        if (me.onGround || !MeleeSkill.critCapable(me)) return Option.GROUND;
        boolean falling = wait == 0 ? me.fallDistance > 0 : Mechanics.ticksToFall(me.vel.y(), me.fallDistance) <= wait
                && Ballistics.heightAfter(height, me.vel.y(), wait) > 0;
        return falling ? Option.CRIT : Option.GROUND;
    }

    private static Timing timing(SkillContext c, int counterWait, int tradeWait, double height) {
        var me = c.self();
        var t = c.target();
        if (me.attackProgress < 1 || me.usingItem || !MeleeSkill.weaponClass(c).equals(me.mainHandClass)
                || !t.visible || !t.inReach || t.allyInCrosshair || !ItemAttack.aimed(t) || t.raising
                || t.hurtTime > t.viewDelay || Exchange.pending(c.snap, t)) return Timing.NORMAL;
        Situation s = situation(c);
        if (s == null || s.due > 0 || !Double.isFinite(s.reachDist)) return Timing.NORMAL;
        int fall = Math.max(s.fall, me.sprinting ? 1 : 0);
        int wait = tradeWait > 0 ? tradeWait : counterWait > 0 ? counterWait : fall;
        if (wait <= 0) return Timing.NORMAL;
        Params p = Params.of(c.habit);
        if (tradeWait == 0) height = c.snap.mace.height(me.pos.y());
        if (!Double.isFinite(height)) height = Footwork.OPEN.peak() - me.fallDistance;
        height = me.onGround ? 0 : Math.max(0, height);
        Option now = atContact(me, height, 0, false);
        boolean release = me.sprinting && counterWait == 0;
        Option later = atContact(me, height, wait, release);
        double gap = Math.clamp(s.reachDist, 0, REACH);
        Approach contact = new Approach(s, 0, gap, 0, s.self, s.targetOnGround, 0, 0);
        double immediate = terms(now, s, p, contact, 0).u;
        int reply = Math.min(s.answerAt, Math.max(0,
                (int) Math.ceil(t.cooldown() - t.swingAgo - t.viewDelay)));
        int open = 0;
        var path = Exchange.motion(c.snap, t);
        for (int i = 0; i < wait; i++) {
            if (i >= reply && gap + path.x - s.self * i <= REACH) open++;
            if (i >= s.webTicks) path.advance(path.floor(s.pushEdge, s.pushDrop));
        }
        var then = new Approach(s, wait, Math.max(0, gap + path.x - s.self * wait), path.x, s.self, path.grounded, open, 0);
        Terms delayed = terms(later, s, p, then, wait);
        double chance = Exchange.risk(open, s.spread) * Math.max(0, t.facingDot);
        double lost = 0;
        if (chance > 0 && s.counter > 0 && delayed.m > 0 && !c.snap.web.trapped) {
            int late = recover(s, me, gap, reply, wait, height);
            boolean missed = late > 0 && Ballistics.heightAfter(height, me.vel.y(), wait + late) <= 0;
            lost = chance * ((double) late / s.cooldown + (missed ? Math.max(0, delayed.m - 1) : 0));
        }
        if (tradeWait > 0) return later == Option.CRIT && delayed.m > 0 && delayed.u - lost > Math.max(0, immediate)
                ? Timing.RELEASE : Timing.STRIKE;
        if (immediate > delayed.u - lost) return Timing.STRIKE;
        return release && later == Option.CRIT ? Timing.RELEASE : Timing.NORMAL;
    }

    private static int recover(Situation s, Snapshot.SelfView me, double gap, int reply, int wait, double height) {
        double speed = me.canSprint ? Primitives.RUN : 1 / Primitives.WALK;
        double y = me.onGround ? 0 : Ballistics.heightAfter(height, me.vel.y(), reply);
        double vy = me.vel.y();
        for (int i = 0; i < reply; i++) vy = Ballistics.nextFallVy(vy);
        var push = new Knockback(-s.self, y > 0 ? vy : 0, -speed, Double.POSITIVE_INFINITY, y <= 0);
        push.hit(BASE_KB);
        for (int i = reply + 1; i <= SIM; i++) {
            push.advance(-y);
            if (i >= wait && gap + s.flee * i - s.self * reply + push.x <= REACH) return i - wait;
        }
        return SIM - wait;
    }

    public static Prepared prepare(SkillContext c) {
        Situation s = situation(c);
        if (s == null) return null;
        Params p = Params.of(c.habit);
        boolean moving = s.webTicks == 0 && Double.isFinite(s.reachDist);
        Approach start = moving && (s.due > 0 || s.reachDist > REACH) ? approach(c, s) : null, jump = start;
        if (moving && s.fall == CRIT_FROM) {
            var leap = leap(c, s);
            if (leap != null) jump = leap.arrival;
        }
        double cover = Double.isFinite(s.reachDist) ? Arms.cover(c.snap) : 0;
        int blockAt = c.target().blocking ? 0 : Math.max(0, Mechanics.SHIELD_DELAY - c.target().raiseTicks);
        double ground = direct(terms(Option.GROUND, s, p, start), p, cover, blockAt);
        // 跑不起来的疾跑一击打出来就是地面一击
        double sprint = c.self().canSprint && !c.self().usingItem ? direct(terms(Option.SPRINT, s, p, start), p, cover, blockAt) : ground;
        double crit = direct(terms(Option.CRIT, s, p, jump), p, cover, blockAt);
        Prepared r = new Prepared(s, p, c.snap.foeEhp / s.remaining, sprint, ground, crit, cover, blockAt, start);
        if (DebugCat.CHASE.on) ModLog.LOG.info("[chase] t{} {} jump={} {}", c.snap.tick, start, jump, r);
        return r;
    }
}
