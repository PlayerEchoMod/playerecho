package io.github.noncontextual.playerecho.brain.skill.melee;

import io.github.noncontextual.playerecho.brain.control.route.Primitives;
import io.github.noncontextual.playerecho.brain.core.DiveForecast;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.Knockback;
import io.github.noncontextual.playerecho.brain.core.Mechanics;
import io.github.noncontextual.playerecho.brain.core.Range;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.ShieldFront;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.core.WeaponProfile;
import io.github.noncontextual.playerecho.brain.core.WebWindow;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;

/** PAIR1226 */
public final class Exchange {
    private static final double REACH = Range.MELEE_REACH;
    private static final double WALK = 1 / Primitives.WALK;
    /** 松开按键后几 tick 滑停 */
    static final int COAST = (int) Math.ceil(1 / (1 - Knockback.GROUND_DRAG));
    private final int ready, reply, airborne;
    private final double danger, edge, circle, forward, spread;
    private final double minReach, maxReach, counterMin, counterMax;
    private final Line back, stay, chase;

    Exchange(int ready, int reply, double danger, double inward, double edge, double circle, double forward, int airborne, double spread) {
        this(ready, reply, danger, inward, edge, circle, forward, airborne, spread, null, null);
    }

    private Exchange(int ready, int reply, double danger, double inward, double edge, double circle, double forward,
                     int airborne, double spread, WeaponProfile weapon, Snapshot.EnemyView t) {
        minReach = weapon == null ? 0 : Math.max(0, weapon.minReach() - weapon.margin() - 2 * Ballistics.BODY_HALF_WIDTH);
        maxReach = weapon == null ? REACH : weapon.maxReach() + weapon.margin();
        counterMin = t == null ? 0 : nearest(t);
        counterMax = t == null ? REACH : t.maxReach();
        this.spread = spread;
        this.ready = ready;
        this.airborne = airborne;
        this.reply = reply;
        this.danger = danger;
        this.edge = edge;
        this.circle = circle;
        this.forward = forward;
        back = new Line(-1, inward);
        stay = new Line(0, inward);
        chase = new Line(1, inward);
    }

    public static int answer(Snapshot.EnemyView t) {
        return answer(t, 0);
    }

    // MELEEBID1228
    static int answer(Snapshot.EnemyView t, int from) {
        double period = t.swingPeriod();
        double first = Math.max(0, period - t.swingAgo - t.viewDelay);
        if (Math.ceil(first) < from) first += (Math.floor((from - 1 - first) / period) + 1) * period;
        return (int) Math.ceil(first);
    }

    /** 他还会照自己的节奏挥下一刀的把握：停手越久越小 */
    static double swinging(Snapshot.EnemyView t) {
        double period = t.swingPeriod();
        return period / Math.max(period, t.swingAgo);
    }

    private static double nearest(Snapshot.EnemyView t) {
        return Math.max(0, t.minReach() - 2 * Ballistics.BODY_HALF_WIDTH);
    }

    static boolean reaches(Snapshot.EnemyView t, double gap) {
        return gap >= nearest(t) && gap <= t.maxReach();
    }

    static double hit(Snapshot s, Snapshot.EnemyView t, double multiplier) {
        double raw = s.inv.bestMeleeDmg > 0 ? s.inv.bestMeleeDmg : Mechanics.baseDamage(s.self.mainHandClass);
        return t.meleeTaken(raw * multiplier, 0);
    }

    /** 他这一刀朝着我的把握 */
    static double facing(Snapshot.EnemyView t) {
        return Mechanics.ranged(t.mainHandClass) ? 0 : Math.max(0, t.facingDot);
    }

    /** 挨他一刀抵我打中几下（一下打掉 hit）：两边都按血量计价，快死的那边一刀更贵 */
    static double danger(Snapshot s, Snapshot.EnemyView t, double hit) {
        double facing = facing(t);
        if (facing == 0) return 0;
        return facing * s.blowWorth.applyAsDouble(s.self.hp + s.self.absorption, t.blowAgainst(s.self))
                / s.blowWorth.applyAsDouble(t == s.target() ? s.foeEhp : t.foeEhp, hit);
    }

    static double spread(Snapshot.EnemyView t) {
        return Float.isFinite(t.swingInterval) ? t.swingSpread : Snapshot.EnemyView.CLIENT_LAG;
    }

    static double risk(int exposed, double spread) {
        return exposed <= 0 ? 0 : exposed / (exposed + spread);
    }

    /** 第 tick 步要使几分力，往后一路跑，才正好在出手那一刻到 edge；负 = 太早了 */
    private double arrive(int tick, double gap, double v) {
        int left = ready - tick;
        return (gap - v - edge - run(left, v * Knockback.GROUND_DRAG)) / (forward * (1 - Math.pow(Knockback.GROUND_DRAG, left + 1)));
    }

    /** 来得及的时候在 circle 上等，起跑以后不越过 edge；1 = 往里，−1 = 往外。soon / end = 他在我刹住之前、出手之前还会挪多远 */
    private double plan(int tick, double gap, double v, double soon, double end) {
        double coast = gap + soon - v / (1 - Knockback.GROUND_DRAG);
        double hold = run(ready - tick, v * Knockback.GROUND_DRAG) >= circle - edge ? coast - circle : Math.min(0, coast - edge);
        return Math.clamp(Math.max(arrive(tick, gap + end, v), hold / forward), -1, 1);
    }

    /** 从速度 v 起往里跑 ticks tick 走几格 */
    private double run(int ticks, double v) {
        double drag = Knockback.GROUND_DRAG;
        return ticks <= 0 ? 0 : ticks * forward - (forward * drag - v) * (1 - Math.pow(drag, ticks)) / (1 - drag);
    }

    private final class Line {
        final int first;
        int held = 1;
        double pos, v, gap;
        int exposed, early;

        Line(int first, double inward) {
            this.first = first;
            v = inward;
        }

        void advance(int tick, double dist, double height, double soon, double end) {
            double want = tick <= held ? first : plan(tick, dist - pos, v, soon, end);
            boolean air = tick <= airborne;
            v += want * (air ? Ballistics.AIR_ACCEL : (want > 0 ? forward : WALK) * (1 - Knockback.GROUND_DRAG));
            pos += v;
            v *= air ? Ballistics.AIR_DRAG : Knockback.GROUND_DRAG;
            gap = dist - pos;
            double dy = Math.max(0, height + DiveForecast.EYE - DiveForecast.HEIGHT);
            double distanceSq = gap * gap + dy * dy;
            if (tick >= reply && tick < ready && distanceSq >= counterMin * counterMin && distanceSq <= counterMax * counterMax) exposed++;
            if (tick <= held) early = exposed;
        }

        double late() {
            return Math.ceil(Math.max(0, Math.max(gap - maxReach, minReach - gap)) / forward);
        }

        double loss() {
            return risk(exposed, spread) * danger + late() / ready;
        }
    }

    void advance(int tick, double dist, double height, double soon, double end) {
        back.advance(tick, dist, height, soon, end);
        stay.advance(tick, dist, height, soon, end);
        chase.advance(tick, dist, height, soon, end);
    }

    private Line best(int usual) {
        Line best = usual < 0 ? back : usual > 0 ? chase : stay;
        if (back.loss() < best.loss()) best = back;
        if (stay.loss() < best.loss()) best = stay;
        return chase.loss() < best.loss() ? chase : best;
    }

    int first(int usual) { return best(usual).first; }

    /** CHOICE1226 */
    private static Exchange approach(Snapshot s, Snapshot.EnemyView t, int ready, double dist, double inward,
                                     double edge, double circle, double speed) {
        return race(s, t, ready, inward, edge, circle, speed).simulate(t, motion(s, t), dist, 0);
    }

    private static Exchange race(Snapshot s, Snapshot.EnemyView t, int ready, double inward, double edge, double circle, double speed) {
        return new Exchange(ready, answer(t), danger(s, t, hit(s, t, 1)), inward, edge, circle, speed, airborne(s), spread(t), null, t);
    }

    /** COMPOSE1227 */
    static double edge(WeaponProfile weapon) {
        return Math.max(weapon.minReach(), weapon.maxReach() - KeepRange.DEADBAND);
    }

    static double circle(SkillContext c, WeaponProfile weapon) {
        return Math.max(edge(weapon), c.target().maxReach() + (c.habit == null ? KeepRange.DEADBAND : c.habit.num("knock.waitMargin", KeepRange.DEADBAND)));
    }

    private static Exchange forecast(SkillContext c, WeaponProfile weapon, double inward, int due, int elapsed,
                             double dist, Knockback path) {
        var s = c.snap;
        var t = c.target();
        int ready = Math.clamp(due, 1, ChaseUtility.SIM);
        double hit = Math.max(1e-6, t.meleeTaken(weapon.damage(), 0));
        var race = new Exchange(ready, answer(t) - elapsed, danger(s, t, hit), inward, edge(weapon),
                circle(c, weapon), s.self.canSprint ? Primitives.RUN : WALK, airborne(s), spread(t), weapon, t);
        return race.simulate(t, path, dist, elapsed);
    }

    static int step(SkillContext c, WeaponProfile weapon, int due, int usual) {
        var e = SprintHit.edgeView(c);
        var path = motion(c.snap, c.target());
        return forecast(c, weapon, e.inward(), due, 0, e.ahead(), path).first(usual);
    }

    /** 剑斧等冷却的这一 tick 往里、停还是往外；edge / circle 是到他身体中心的距离，分不出高下时照 usual */
    static int step(Snapshot s, int due, double edge, double circle, int usual) {
        var t = s.target();
        var e = SprintHit.edgeView(s);
        double body = t.dist - t.reachDist;
        return approach(s, t, Math.clamp(due, 1, ChaseUtility.SIM), e.ahead(), e.inward(), edge - body, circle - body,
                WALK).first(usual);
    }

    /** 原地站 ticks tick 里他打不到我，之后走进去出手也不比现在就走晚；edge / circle 同 {@link #step} */
    static boolean idles(Snapshot s, int due, double edge, double circle, int ticks) {
        var t = s.target();
        var e = SprintHit.edgeView(s);
        double body = t.dist - t.reachDist;
        var race = race(s, t, Math.clamp(due, 1, ChaseUtility.SIM), e.inward(), edge - body, circle - body, s.self.canSprint ? Primitives.RUN : WALK);
        race.stay.held = ticks;
        race.simulate(t, motion(s, t), e.ahead(), 0);
        return race.stay.early == 0 && race.stay.late() <= race.chase.late();
    }

    public static int due(SkillContext c, WeaponProfile w) {
        return due(c, c.target(), w);
    }

    static int due(SkillContext c, Snapshot.EnemyView t, WeaponProfile w) {
        var s = c.snap;
        float charge = w.piercing() ? s.mace.attackCharge : s.self.attackProgress;
        double wanted = w.piercing() ? c.habit == null ? 1 : c.habit.required("cooldownTarget") : OpeningHit.READY;
        float threshold = (float) Math.max(w.minimumCharge(), wanted);
        int ticks = Mechanics.ticksToReady(s.inv.selected == w.slot() ? charge : 0, (float) w.cooldown(), threshold);
        return Math.max(t.hurtTime, ticks);
    }

    public record Impact(int at, double incoming, double damage, double control) {}

    public static Impact impact(SkillContext c, WeaponProfile w, int horizon) {
        var s = c.snap;
        var t = c.target();
        if (!Double.isFinite(t.reachDist)) return null;
        var e = SprintHit.edgeView(c);
        int wait = due(c, w);
        double gap = e.ahead(), incoming = 0;
        if (wait > 0 || !s.mace.spearCrosshair) {
            double close = Math.max(Primitives.RUN, e.inward()) + e.approach();
            double shortfall = gap - w.maxReach() - w.margin();
            if (shortfall > Math.max(0, close) * horizon) return null;
            if (shortfall > 0) wait = Math.max(wait, (int) Math.ceil(shortfall / close));
            if (wait >= horizon) return null;
            var approach = forecast(c, w, e.inward(), wait, 0, gap, motion(s, t));
            var step = approach.best(0);
            wait = Math.max(1, wait) + (int) step.late();
            if (wait >= horizon) return null;
            incoming = risk(step.exposed, approach.spread) * facing(t) * t.blowAgainst(s.self);
            gap = Math.clamp(step.gap, w.minReach(), w.maxReach());
        }
        boolean guarded = (t.blocking || t.raising) && ShieldFront.inFront(t, s.self.pos);
        return new Impact(wait + 1, incoming, guarded ? 0 : t.meleeTaken(w.damage(), 0), control(c, w, e, wait, gap, guarded));
    }

    static void push(Knockback path, WeaponProfile w, boolean guarded, boolean sprint) {
        if (!guarded) path.hit(ChaseUtility.BASE_KB);
        double extra = w.piercing() ? w.extraKnockback() : (sprint ? ChaseUtility.SPRINT_KB : 0) + w.knockback() * 0.5;
        if (extra > 0) path.hit(extra);
    }

    private static double control(SkillContext c, WeaponProfile w, SprintHit.EdgeView e, int at, double gap, boolean guarded) {
        var t = c.target();
        int next = (int) Math.ceil(w.cooldown());
        var plain = motion(c.snap, t);
        var pushed = motion(c.snap, t);
        push(pushed, w, guarded, false);
        double impulse = Ballistics.lungeImpulse(c.snap, w.lunge());
        double speed = e.inward() * (w.pushes() ? ChaseUtility.ATTACKER_SLOW : 1);
        if (impulse > 0) speed += impulse * Math.cos(Math.toRadians(c.self().pitch));
        double baseline = forecast(c, w, e.inward(), next, at, gap, plain).best(0).loss();
        double actual = forecast(c, w, speed, next, at, gap, pushed).best(0).loss();
        double fall = Ballistics.protectedFallDamage(-pushed.y, t.estimatedProtection())
                - Ballistics.protectedFallDamage(-plain.y, t.estimatedProtection());
        return fall + (baseline - actual) * t.meleeTaken(w.damage(), 0);
    }

    private Exchange simulate(Snapshot.EnemyView t, Knockback path, double dist, int elapsed) {
        int held = t.webFeet || t.webHead ? WebWindow.observed(t).ticks() - elapsed : 0;
        for (int i = 1; i <= ready; i++) {
            if (i > held) path.advance(path.floor(t.pushEdge, t.pushDrop));
            advance(i, dist + path.x, path.height(), path.drift(COAST), path.drift(ready - i));
        }
        return this;
    }

    static int exposure(SkillContext c, ChaseUtility.Situation scene, int ready, double edge, double speed) {
        return approach(c.snap, c.target(), ready, scene.reachDist(), scene.self(), edge,
                edge + c.habit.num("knock.waitMargin", KeepRange.DEADBAND), speed).best(0).exposed;
    }

    double counter() {
        return risk(best(0).exposed, spread) * danger;
    }

    /** 我还要在空中几 tick（被打飞、跳起来）：这几 tick 刹不住也跑不起来 */
    static int airborne(Snapshot s) {
        if (s.self.onGround) return 0;
        if (s.self.gliding) return ChaseUtility.SIM;
        double height = s.mace.height(s.self.pos.y());
        if (!Double.isFinite(height)) height = Knockback.risen(s.self.vel.y());
        return Math.clamp(Ballistics.ticksToLand(Math.max(height, 1e-6), s.self.vel.y()), 1, ChaseUtility.SIM);
    }

    /** 我打中他的那一下，看到他的那一帧还没照出来：那时他的无敌已经过了、也没被盾挡下，他就会被推开 */
    static boolean pending(Snapshot s, Snapshot.EnemyView t) {
        int since = s.report.sinceHit(t.id);
        return since <= t.viewDelay && (since == t.viewDelay || t.hurtTime <= t.viewDelay - since)
                && !t.blocking && !t.webFeet && !t.webHead;
    }

    private static double outward(Snapshot s, Snapshot.EnemyView t) {
        Vec3 to = t.pos.sub(s.self.pos), v = t.lead();
        double h = Math.hypot(to.x(), to.z());
        return h < 1e-6 ? 0 : (v.x() * to.x() + v.z() * to.z()) / h;
    }

    /** 他自己走的速度（沿 兵→他）：被打飞着的不算那一推，按他朝哪边走 */
    static double pace(Snapshot s, Snapshot.EnemyView t) {
        return !t.onGround && t.hurtTime > 0 ? -t.facingDot * WALK : Math.clamp(outward(s, t), -Primitives.RUN, Primitives.RUN);
    }

    /** 从看到他的那一帧推到此刻；x = 他这期间沿 兵→他 走了多远 */
    static Knockback present(Snapshot s, Snapshot.EnemyView t) {
        return present(s, t, pace(s, t));
    }

    public static Knockback approachPath(Snapshot s, Snapshot.EnemyView t) {
        return present(s, t, t.hurtTime > 0 ? -t.facingDot * WALK : pace(s, t));
    }

    private static Knockback present(Snapshot s, Snapshot.EnemyView t, double pace) {
        double drag = t.onGround ? Knockback.GROUND_DRAG : Ballistics.AIR_DRAG;
        var path = new Knockback(pace + (outward(s, t) - pace) * drag, t.onGround ? 0 : Ballistics.nextFallVy(t.lead().y()), pace, t.pushWall,
                t.onGround || !Double.isFinite(t.lastFloor) ? 0 : t.pos.y() - t.lastFloor);
        int since = pending(s, t) ? s.report.sinceHit(t.id) : 0;
        for (int i = since; i < t.displayDelay(); i++) path.advance(path.floor(t.pushEdge, t.pushDrop));
        if (pending(s, t)) ChaseUtility.strike(path, s.report.sprinted() ? ChaseUtility.Option.SPRINT : ChaseUtility.Option.GROUND);
        for (int i = 0; i < since; i++) path.advance(path.floor(t.pushEdge, t.pushDrop));
        return path;
    }

    /** 他从此刻起怎么动 */
    static Knockback motion(Snapshot s, Snapshot.EnemyView t) {
        return present(s, t).here();
    }

    /** 估价假定怎么走，脚下就怎么走；这一步往别处走明显更好才改 */
    static SprintHit.Step move(SkillContext c, SprintHit.EdgeView e, int due, double edge, double circle, boolean sprint) {
        var t = c.target();
        int ready = Math.min(due, ChaseUtility.SIM);
        var race = approach(c.snap, t, ready, e.ahead(), e.inward(), edge, circle, sprint ? Primitives.RUN : WALK);
        var path = motion(c.snap, t);
        double end = path.drift(ready);
        double want = race.plan(1, e.ahead(), e.inward(), path.drift(COAST), end);
        int plan = race.arrive(1, e.ahead() + end, e.inward()) > 0 || want * race.forward > KeepRange.DEADBAND ? 1
                : want * race.forward < -KeepRange.DEADBAND ? -1 : 0;
        int radial = race.best(plan).first;
        return new SprintHit.Step(radial, radial > 0 && sprint, radial != plan);
    }
}
