package io.github.noncontextual.playerecho.brain.skill.style;

import io.github.noncontextual.playerecho.brain.control.Fetch;
import io.github.noncontextual.playerecho.brain.control.route.Primitives;
import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.skill.*;

import io.github.noncontextual.playerecho.brain.data.HabitView;
import java.util.Arrays;
import java.util.LinkedHashSet;

import static io.github.noncontextual.playerecho.brain.skill.style.NeedValue.*;

/** ROOM1226 */
public final class Opening {
    public static final int PLACE = Primitives.PLACE_TICKS;
    private static final double EDGE = 0.5 + Ballistics.BODY_HALF_WIDTH;
    private final Snapshot s;
    private final Snapshot.EnemyView foe;
    private final double eta, rate, other, limit, smash, swing;
    private final int meal;
    private final boolean eat;
    private final Output out;
    private final double baseline;
    private final Window now;
    private Window standing;
    private Timeline timeline;

    public record Window(double until, double eatAt, double hitAt, double loss, double beforeMeal) {
        public boolean canEat() { return eatAt <= until; }
        public boolean canHit() { return hitAt <= until; }
    }

    public record Step(Vec3 direction, Vec3 to, int end, double leave, double back, double reach, double loss, double before) {
        public String report() { return " to=" + to + " arrive=" + end + " leave=" + (leave >= H ? "none" : leave) + " back=" + back; }
    }

    // COMPOSE1227
    public static final class Timeline {
        private double[] trial = new double[(int) H + 2], loss = new double[trial.length];
        private Step selected;
        private long tick;

        void begin() { Arrays.fill(trial, 0); }

        void add(double from, double until, double rate) {
            if (until <= from || rate <= 0) return;
            change(from, rate);
            change(until, -rate);
        }

        private void change(double time, double rate) {
            int i = (int) time;
            double part = (time - i) * rate;
            trial[i] += rate - part;
            trial[i + 1] += part;
        }

        private void select(Step step, long now) {
            selected = step;
            tick = now;
            var swap = loss;
            loss = trial;
            trial = swap;
        }

        private void finish() {
            double total = 0, rate = 0;
            for (int i = 0; i < H; i++) {
                rate += loss[i];
                loss[i] = total;
                total += Math.max(0, rate);
            }
            loss[(int) H] = selected.loss;
        }

        private double at(double time) {
            int i = (int) time;
            return loss[i] + (loss[i + 1] - loss[i]) * (time - i);
        }
    }

    public record Bid(String item, Vec3 cell, Window before, Window after, double gain, FluidTrial fluid, Step step, Timeline timeline) {
        public Bid(String item, Vec3 cell, Window before, Window after, double gain, FluidTrial fluid, Step step) {
            this(item, cell, before, after, gain, fluid, step, null);
        }

        Bid(String item, Vec3 cell, Window before, Window after, double gain, FluidTrial fluid) {
            this(item, cell, before, after, gain, fluid, null);
        }

        public double lossAt(Snapshot s, double at) {
            if (timeline == null || step == null || s == null || timeline.selected != step || timeline.tick != s.tick
                    || !Double.isFinite(at) || at >= H) return after.loss;
            if (at <= 0) return 0;
            double damage = Math.max(timeline.at(at), smashDuring(s, at));
            return Double.isFinite(damage) ? Math.min(after.loss, damage) : after.loss;
        }

        public String report() {
            return item + (cell == null ? "" : " at=" + cell) + " clear=" + before.until + "->" + after.until
                    + " eat=" + after.eatAt + "/" + after.canEat() + " hit=" + after.hitAt + "/" + after.canHit()
                    + " loss=" + before.loss + "->" + after.loss + " gain=" + gain + (step == null ? "" : step.report());
        }

        public boolean bucket() { return fluid != null; }
    }

    public Opening(Snapshot s, Snapshot.EnemyView t) {
        this(s, t, s.need);
    }

    public Opening(Snapshot s, Snapshot.EnemyView t, Need need) {
        this(s, t, need, smashDuring(s, H) > 0 ? s.smashDue - s.tick : H,
                s.target() == t ? SwitchCost.meleeEta(s, AttackUtility.closingSpeed(s)) : Double.POSITIVE_INFINITY);
    }

    public Opening(Snapshot s, Snapshot.EnemyView t, Need need, Timeline timeline) {
        this(s, t, need);
        if (eat) this.timeline = timeline;
    }

    private Opening(Snapshot s, Snapshot.EnemyView t, Need need, double smash, double swing) {
        this.s = s;
        eat = need == Need.HEAL;
        foe = t;
        eta = arrival(t);
        rate = contactRate(s, t);
        double next = H, pressure = 0;
        for (var e : s.locatedEnemies()) if (e.id != t.id) {
            next = Math.min(next, arrival(e));
            pressure += from(s, e, H) / H;
        }
        other = pressure;
        limit = next;
        this.smash = smash;
        this.swing = swing;
        meal = HealingFood.remaining(s);
        out = output(s);
        now = window(0, eta, smash);
        baseline = cost(now);
    }

    private Window window(int delay, double arrival, double drop) {
        double eating = delay + meal;
        double hitting = delay == 0 ? swing : Math.max(swing, delay + SwitchCost.SWAP + s.inv.bestMeleeCd);
        double until = Math.min(limit, Math.min(drop, arrival));
        return new Window(until, eating, hitting, damage(H, arrival, drop),
                damage(Math.min(H, eating), arrival, drop));
    }

    private double damage(double time, double arrival, double drop) {
        double taken = other * time + rate * Math.max(0, time - arrival);
        return drop < time ? Math.max(taken, s.smashDamage) : taken;
    }

    private double cost(Window w) {
        double hp = s.self.hp + s.self.absorption;
        double wait = Math.max(0, w.eatAt - meal);
        double received = eat ? HealingFood.mealValue(s, H - wait) : 0;
        double dies = Math.max(death(w.loss, hp + received), death(w.beforeMeal, hp));
        double ready = eat ? Math.max(w.hitAt, w.eatAt + SwitchCost.SWAP + s.inv.bestMeleeCd) : w.hitAt;
        return w.loss + DEATH * dies - received - out.value(ready);
    }

    public static int delay(SkillContext c, String item) {
        return PLACE + (c.snap.inv.where(item).pack() ? Fetch.ticks(c.habit) : 0);
    }

    public LinkedHashSet<Vec3> cells(int delay, double nx, double nz) {
        Vec3 me = s.self.pos, p = foe.pos, v = foe.lead();
        var cells = new LinkedHashSet<Vec3>();
        double lead = foe.viewDelay + delay;
        var error = new Vec3(nx, 0.01, nz);
        cells.add(WaterFlow.cell(p.add(error).add(new Vec3(v.x() * lead, 0, v.z() * lead))));
        cells.add(WaterFlow.cell(p.add(error)));
        Vec3 line = p.sub(me);
        double distance = line.horizontalLength();
        if (distance > 0) {
            double along = Math.min(REACH - 0.5, distance - EDGE);
            if (along > 0) cells.add(WaterFlow.cell(me.add(line.scale(along / distance))));
        }
        cells.add(WaterFlow.cell(me));
        return cells;
    }

    private Bid slow(String item, Vec3 cell, int delay, double at, double duration, double speed, double extra, FluidTrial fluid) {
        double first = eta;
        if (!ranged(foe) && duration > 0 && at < H) {
            double hold = Math.min(duration, H - at);
            if (at < eta) {
                double distance = (eta - at) * CLOSE_SPEED;
                double slowed = speed > 0 ? Math.min(hold, distance / speed) : hold;
                first += slowed * (1 - speed / CLOSE_SPEED);
            }
        }
        var after = window(delay, first, smash);
        return new Bid(item, cell, now, after, baseline - cost(after) + extra, fluid);
    }

    public Bid strike(HabitView habit, io.github.noncontextual.playerecho.brain.skill.melee.OpeningHit hit) {
        if (hit.at() >= H) return null;
        return compare(new Pursuit(s, foe, s.self.pos, habit, hit), null, hit.at(), H, 0, 0, hit.recovery());
    }

    public Bid walk(HabitView habit) {
        return compare(new Pursuit(s, foe, s.self.pos, habit), null, 0, H, 0, 0, 0);
    }

    /** NETLAND1226 */
    public static double afterLanding(Snapshot s, Snapshot.EnemyView foe, Vec3 feet, Vec3 me, double at, int layers, HabitView habit) {
        if (at >= H) return 0;
        var down = foe.landed(feet, me);
        var world = new Opening(s, down, s.need, H, arrival(down));
        Vec3 cell = WaterFlow.cell(feet);
        double held = WebWindow.estimate(down, feet, (int) cell.x(), (int) cell.z(), layers, 0).ticks();
        var race = new Pursuit(s, down, me, habit);
        double gain = world.compare(race, cell, 0, 0, held, 0, Math.max(0, recover(s) - at)).gain
                - Math.max(0, world.compare(race, null, 0, H, 0, 0, 0).gain);
        return gain * WebWindow.remaining(s, cell.x(), cell.y(), cell.z()) * (1 - at / H);
    }

    private static double recover(Snapshot s) {
        return SwitchCost.SWAP + s.inv.bestMeleeCd;
    }

    private Bid compare(Pursuit race, Vec3 cell, int start, double at, double held, double price, double ready) {
        if (standing == null) standing = movingWindow(race.stay(0, meal, H, 0), 0);
        double base = cost(standing) - price;
        boolean placed = cell != null;
        String item = placed ? ItemIds.COBWEB : "step";
        Bid best = null;
        if (placed) {
            var after = movingWindow(race.stay(start, meal, at, held), ready);
            best = new Bid(item, cell, standing, after, base - cost(after), null);
            if (held <= 0) return best;
        }
        Timeline track = placed ? null : timeline;
        for (int side : SIDES) {
            Step move = race.move(side, start, meal, at, held, track);
            if (move == null) continue;
            var after = movingWindow(move, ready);
            double gain = base - cost(after);
            if (best == null || gain > best.gain) {
                best = new Bid(item, cell, standing, after, gain, null, move, track);
                if (track != null) track.select(move, s.tick);
            }
        }
        if (track != null && best != null) track.finish();
        return best;
    }

    private static final int[] SIDES = {0, 1, -1};

    private Window movingWindow(Step move, double ready) {
        double hit = Math.max(swing, move.end + ready);
        double eatAt = move.end + meal;
        double loss = smash < H ? Math.max(move.loss, s.smashDamage) : move.loss;
        double before = smash < Math.min(H, eatAt) ? Math.max(move.before, s.smashDamage) : move.before;
        return new Window(Math.min(move.back, smash), eatAt, Math.max(hit, move.reach), loss, before);
    }

    public Bid web(Vec3 cell, int delay) {
        return web(cell, delay, null);
    }

    public Bid web(Vec3 cell, int delay, HabitView habit) {
        Vec3 v = foe.lead();
        int at = FluidTrial.enter(cell, foe.pos, v, delay);
        int end = FluidTrial.leave(cell, foe.pos, v);
        double held = 0;
        if (at < end && Math.abs(foe.pos.y() - cell.y()) < 1) {
            Vec3 pos = foe.pos.add(v.scale(at));
            held = WebWindow.estimate(foe, pos, (int) cell.x(), (int) cell.z(), 1, 0).ticks();
        }
        double price = NeedValue.cost(s, ItemIds.COBWEB);
        Bid bid = compare(new Pursuit(s, foe, s.self.pos, habit), cell, delay, at, held, price, recover(s));
        double remaining = WebWindow.remaining(s, cell.x(), cell.y(), cell.z());
        if (remaining >= 1) return bid;
        double gain = (bid.gain + price) * remaining - price;
        return new Bid(bid.item, cell, bid.before, bid.after, gain, bid.fluid, bid.step);
    }

    public Bid breakFall(int delay, double preference) {
        if (smash <= delay || smash >= H || !foe.knownMace && !"mace".equals(foe.mainHandClass)) return null;
        Window after = window(delay, eta, H);
        double gain = (baseline - cost(after)) * preference - NeedValue.cost(s, ItemIds.COBWEB);
        return new Bid(ItemIds.COBWEB, WaterFlow.cell(s.self.pos), now, after, gain, null);
    }

    public Bid block(Vec3 cell, int delay) {
        Vec3 line = foe.pos.sub(s.self.pos), centre = WaterFlow.centre(cell).sub(s.self.pos);
        double distance = line.horizontalLength();
        if (distance <= 0 || cell.y() != Math.floor(s.self.pos.y())) return null;
        double along = (line.x() * centre.x() + line.z() * centre.z()) / distance;
        double cross = Math.abs(line.x() * centre.z() - line.z() * centre.x()) / distance;
        double run = distance - along - EDGE;
        if (cross >= EDGE || along <= EDGE || run < delay * CLOSE_SPEED) return null;
        double detour = Math.hypot(run, EDGE - cross) - run + Math.hypot(along, EDGE - cross) - along;
        double time = Math.min(Primitives.JUMP_UP, detour / CLOSE_SPEED);
        return slow(ItemIds.BLOCK, cell, delay, run / CLOSE_SPEED, time, 0,
                -ItemValue.consumeCost("BLOCKS", s.inv.kindCount("BLOCKS")), null);
    }

    public Bid liquid(SkillContext c, BucketCast cast, Fluid f, Vec3 cell) {
        var trial = cast.quote(c, foe, f, cell, meal);
        if (trial == null || trial.solid()) return null;
        var effect = trial.foe();
        int held = effect.until() - effect.from();
        if (held <= 0 || effect.from() >= eta) return null;
        double net = trial.gain() - Math.max(0, effect.extra()) + Math.min(0, trial.self().extra());
        return slow(f.bucket, cell, trial.delay(), effect.from(), held, f.stride(), net, trial);
    }
}
