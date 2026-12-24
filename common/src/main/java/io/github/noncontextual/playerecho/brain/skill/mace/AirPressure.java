package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.Proficiency;

// MC1223
final class AirPressure {
    private long observed = Long.MIN_VALUE, airborneSince, contestSince, eatingSince, retryAt = Long.MIN_VALUE;
    private int target = -1;
    private boolean contest, punish, ready, fresh, solved;
    private Snapshot.EnemyView goal;
    private PearlWindAim.Plan plan;

    private final int reaction;
    private long flightSeen = Long.MIN_VALUE;

    AirPressure(int reaction) {
        this.reaction = Math.max(0, reaction);
    }

    AirPressure observe(SkillContext c) {
        Snapshot s = c.snap;
        var t = s.target();
        int id = t == null ? -1 : t.id;
        if (observed == s.tick && target == id) return this;
        boolean reset = target != id || observed != s.tick - 1;
        boolean wasContest = contest, wasPunish = punish;
        long last = flightSeen;
        observed = s.tick;
        target = id;
        solved = false;
        plan = null;
        boolean attack = attackable(s);
        goal = attack ? t.afterPearl(s.tick, reaction) : null;
        flightSeen = goal == null ? Long.MIN_VALUE : goal.pearlFlight.seen();
        boolean airborne = attack && !s.self.onGround && !s.self.inWater;
        boolean losing = attack && projectedLead(s) > 0;
        boolean eating = attack && t.eating;
        if (reset || !airborne || airborneSince == Long.MIN_VALUE) airborneSince = airborne ? s.tick : Long.MIN_VALUE;
        if (reset || !losing || contestSince == Long.MIN_VALUE) contestSince = losing ? s.tick : Long.MIN_VALUE;
        if (reset || !eating || eatingSince == Long.MIN_VALUE) eatingSince = eating ? s.tick : Long.MIN_VALUE;
        int wait = reaction;
        ready = airborne && s.tick >= retryAt && (goal != null || s.tick - airborneSince >= wait);
        // SPAR10
        contest = losing && s.tick - contestSince >= wait && s.tick >= retryAt
                && (airborne ? ready && PearlLift.stocked(s, true) : MaceAir.liftMeans(s, c.habit));
        punish = eating && s.tick - eatingSince >= wait;
        fresh = contest && (reset || !wasContest) || punish && (reset || !wasPunish)
                || goal != null && (reset || last != flightSeen);
        return this;
    }

    boolean reconsider() { return fresh; }
    boolean contest() { return contest; }
    boolean retakeWindow() {
        return intercept() || overhead();
    }

    private boolean overhead() {
        return contestSince != Long.MIN_VALUE && observed - contestSince >= reaction
                && airborneSince != Long.MIN_VALUE && observed - airborneSince >= reaction;
    }
    boolean intercept() { return goal != null; }
    Snapshot.EnemyView aimPoint() { return goal; }
    PearlWindAim.Plan opening() { return plan; }
    boolean ready() { return ready; }
    int gap(int normal) { return punish || contest ? Math.min(normal, interval()) : normal; }
    int interval() { return Math.max(1, reaction); }

    void retryLater(SkillContext c) {
        var self = c.snap.self;
        retryAt = c.snap.tick + Math.max(interval(), Math.max(self.cooldownTicks(ItemIds.PEARL), self.cooldownTicks(ItemIds.WIND)));
        ready = contest = false;
    }

    PearlWindAim.Plan plan(SkillContext c) {
        if (solved) return plan;
        solved = true;
        Snapshot s = c.snap;
        double control = PearlWindAim.control(c.habit);
        plan = reachable(s, s.target(), control);
        if (goal != null) {
            var intercept = reachable(s, goal, control);
            double direct = plan == null ? 0 : plan.score();
            if (plan != null && s.tick + plan.ticks() >= goal.pearlFlight.arrival()) {
                double miss = Vec3.horizontalDistance(s.target().pos, goal.pos);
                direct *= Ballistics.REACH / (Ballistics.REACH + miss);
            }
            if (intercept != null && intercept.score() > direct) plan = intercept;
            else goal = null;
        }
        return plan;
    }

    private static PearlWindAim.Plan reachable(Snapshot s, Snapshot.EnemyView t, double control) {
        var p = PearlWindAim.best(s, t, control);
        if (p != null && !s.self.onGround && !s.self.gliding && s.self.vel.y() < 0
                && Ballistics.ticksToLand(s.mace.height(s.self.pos.y()), s.self.vel.y()) <= PearlWindAim.liftTicks(s, p)) return null;
        return p;
    }

    static boolean solvedOpener(HabitView h) {
        return Proficiency.optionTier(h, MaceAir.Lift.PEARL_ANGLED.key) >= 3;
    }

    private static boolean attackable(Snapshot s) {
        return !s.combatDefendOnly && !s.self.slowFalling && !s.self.usingItem
                && s.target() != null && s.target().visible && s.mace.mace >= 0;
    }

    private double projectedLead(Snapshot s) {
        var t = s.target();
        double gap = t.pos.y() - s.self.pos.y();
        double gain = t.estVel.y() - s.self.vel.y();
        return t.onGround ? 0 : Math.max(0, gap + gain * reaction);
    }

    double groundScale(Snapshot s) {
        double reach = io.github.noncontextual.playerecho.brain.core.DiveForecast.REACH;
        double lead = Math.max(s.target().pos.y() - s.self.pos.y(), projectedLead(s));
        double contact = reach / (reach + Math.max(0, lead));
        return contact * contact;
    }

}
