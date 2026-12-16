package io.github.noncontextual.playerecho.brain.skill.escape;

import io.github.noncontextual.playerecho.brain.core.Angles;

import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.data.HabitView;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.BiPredicate;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;

/** Per soldier. The three possible flight owners share the preview and the world's planning allowance. */
public final class EscapeCoursePlanner {
    public record Course(double yaw, double pitch, double score) {}
    private final FlightEnvelope.Clearance clearance;
    private final Predicate<Vec3> supported;
    private final BooleanSupplier admission;
    private long observed = Long.MIN_VALUE, lastDemand = Long.MIN_VALUE;
    private Snapshot episode;
    private List<Course> cached = List.of();
    private static final int MAX_SUPPORT_CHECKS = 8;
    private int cadence = 1;
    private long lastInput = Long.MIN_VALUE;
    private Object world, life;
    private double basis;
    private long emergencyAt = Long.MIN_VALUE;
    private Vec3 emergencyOrigin;
    private List<Course> emergency = List.of();

    public EscapeCoursePlanner(FlightEnvelope.Clearance clearance, Predicate<Vec3> supported, BooleanSupplier admission) {
        this.clearance = clearance;
        this.supported = supported;
        this.admission = admission;
    }

    static EscapeCoursePlanner withoutWorld(BiPredicate<Vec3,Vec3> clear) {
        return new EscapeCoursePlanner(b -> {
            Vec3 mid = b.min().add(b.max()).scale(.5);
            return clear.test(mid, new Vec3(mid.x(), b.min().y(), mid.z()));
        }, at -> true, () -> true);
    }

    void invalidate() {
        episode=null; observed=lastDemand=emergencyAt=lastInput=Long.MIN_VALUE; emergencyOrigin=null; cadence=1;
        cached=emergency=List.of();
    }

    void observeInput(long tick) {
        if (lastInput != Long.MIN_VALUE && tick>lastInput) cadence=(int)Math.clamp(tick-lastInput,1,8);
        lastInput=tick;
    }

    double basis() { return basis; }

    /** Ready and begin can both ask on the same frame, including through different carrier mounts. */
    List<Course> options(Snapshot s, HabitView habits, boolean ground, double sidePenalty) {
        if (world != s.lift.contextKey || life != s.lift.lifeKey || s.tick < observed) {
            invalidate();
            world=s.lift.contextKey; life=s.lift.lifeKey;
        }
        if (episode == s && observed == s.tick) return cached;
        observed = s.tick;
        episode = s;
        cached = List.of();
        if (!admission.getAsBoolean()) return cached;
        lastDemand = s.tick;
        double away = basis = AirEscape.escapeYaw(s);
        var enemies = PearlPlan.visibleEnemies(s);
        List<Course> candidates = new ArrayList<>();
        boolean scarce = s.mace.rocketStock <= 1;
        double sideBias = Math.clamp(habits.required("escapeCourse.side"), -1, 1) - sidePenalty;
        double climbBias = Math.clamp(habits.required("escapeCourse.climb"), 0, 2);
        boolean closeGround = ground && closeEnemy(s, enemies);
        for (double pitch : new double[]{-10, -35, -55}) {
            for (double offset : new double[]{0, -85, 85, -38, 38, -135, 135, 180}) {
                double y = away + offset;
                if (scarce && pitch < -10) continue;
                double threat = gain(s, y, enemies);
                if (crossesThreat(s,y,enemies)) continue;
                double pitchScore = pitch == -10 ? 0
                        : pitch <= -50 ? -0.60 + 0.35 * climbBias + (closeGround ? 0.30 : 0.0)
                        : -0.45 + 0.30 * climbBias + (closeGround ? 0.25 : 0.0);
                double score = 1.2 * Math.cos(Math.toRadians(offset)) + threat
                        + .28 * sideBias * Math.signum(offset) + pitchScore;
                candidates.add(new Course(y, pitch, score));
            }
        }
        // On foot, try both distinct side exits before spending the budget on nearby variants.
        if (!ground) candidates.sort(Comparator.comparingDouble(Course::score).reversed());
        var budget = new FlightEnvelope.Budget();
        var choices = new ArrayList<Course>();
        var floors = new java.util.HashMap<Double,Boolean>();
        for (var c : candidates) {
            if (budget.queries() >= FlightEnvelope.Budget.MAX_QUERIES) break;
            if (!ground && !choices.isEmpty() && choices.getFirst().score() - c.score() > .65) break;
            Vec3 endpoint = s.self.pos.add(Ballistics.direction(c.yaw(), 0).scale(ground ? 16 : 8));
            boolean safe = ground ? launch(s, c, budget) : arc(s, c, false, budget);
            if (!safe) continue;
            Boolean support = floors.get(c.yaw());
            if (support == null) {
                if (floors.size() >= MAX_SUPPORT_CHECKS) break;
                support = supported.test(endpoint);
                floors.put(c.yaw(),support);
            }
            if (support) choices.add(c);
        }
        choices.sort(Comparator.comparingDouble(Course::score).reversed());
        if (!choices.isEmpty()) {
            double cutoff = choices.getFirst().score() - .65;
            choices.removeIf(option -> option.score() < cutoff);
        }
        cached = List.copyOf(choices);
        return cached;
    }

    /** A queued grounded Bot can still take the single ordinary straight route on a verified urgent escape. */
    List<Course> urgentStraight(Snapshot s) {
        if (lastDemand == s.tick || !AirEscape.pressured(s)) return List.of();
        if (emergencyAt != s.tick && (emergencyOrigin == null || s.tick-emergencyAt >= 4 || emergencyOrigin.sub(s.self.pos).length()>1)) {
            emergencyAt = s.tick;
            emergencyOrigin = s.self.pos;
            double away = basis = AirEscape.escapeYaw(s);
            var course = new Course(away,AirEscape.CRUISE,0);
            boolean safe = launch(s,course,new FlightEnvelope.Budget())
                    && supported.test(s.self.pos.add(Ballistics.direction(away,0).scale(AirEscape.TAKEOFF_REACH)));
            emergency = safe ? List.of(course) : List.of();
        }
        return emergency;
    }


    private static boolean closeEnemy(Snapshot s, List<Snapshot.EnemyView> enemies) {
        for (var e : enemies) {
            if (e.located() && e.pos != null && e.pos.sub(s.self.pos).horizontalLength() < 8.0) return true;
        }
        return false;
    }

    private static boolean crossesThreat(Snapshot s,double yaw,List<Snapshot.EnemyView> enemies) {
        Vec3 d = Ballistics.direction(yaw,0);
        for (var e : enemies) {
            if (!e.located() || e.pos == null || Math.abs(e.pos.y()-s.self.pos.y())>4) continue;
            Vec3 rel = e.pos.sub(s.self.pos);
            double along = rel.x()*d.x()+rel.z()*d.z();
            if (along>0 && along<16 && Math.abs(rel.x()*d.z()-rel.z()*d.x())<1.5) return true;
        }
        return false;
    }

    /** Signed gain per horizontal block along the heading, using only visible host observations. */
    static double gain(Snapshot s, double yaw) { return gain(s,yaw,PearlPlan.visibleEnemies(s)); }

    private static double gain(Snapshot s, double yaw,List<Snapshot.EnemyView> enemies) {
        Vec3 d = Ballistics.direction(yaw, 0);
        double worst = 1;
        boolean seen = false;
        for (var enemy : enemies) {
            if (!enemy.located() || enemy.pos == null) continue;
            Vec3 velocity = enemy.estVel == null ? Vec3.ZERO : enemy.estVel;
            // Perception already filters estVel. Limit extrapolation so stale side contacts cannot dominate.
            double speed = velocity.length();
            Vec3 toward = enemy.pos.add(velocity.scale(speed > 1 ? 2/speed : 2)).sub(s.self.pos);
            double dist = toward.horizontalLength();
            if (dist < .01 || dist > 24) continue;
            worst = Math.min(worst, -(toward.x()*d.x() + toward.z()*d.z()) / dist);
            seen = true;
        }
        return seen ? worst : 0;
    }

    /** Jump is held until physically facing the checked launch heading; sweep the native jump and glide. */
    private boolean launch(Snapshot s, Course c, FlightEnvelope.Budget budget) {
        Vec3 foot = s.self.onGround ? s.self.pos : new Vec3(s.self.pos.x(), s.mace.groundY, s.self.pos.z());
        Vec3 at = foot.add(new Vec3(0,AirEscape.TAKEOFF_APEX,0));
        if (!segment(foot, at, budget)) return false;
        double[] v = {0,0,0};
        Vec3 min = at, max = at;
        for (int t=0; t<AirEscape.TAKEOFF_TICKS; t++) {
            Ballistics.glideStep(v, c.yaw(), t < AirEscape.TAKEOFF_DEPLOY ? 10 : c.pitch());
            at = at.add(new Vec3(v[0],v[1],v[2]));
            min = new Vec3(Math.min(min.x(),at.x()),Math.min(min.y(),at.y()),Math.min(min.z(),at.z()));
            max = new Vec3(Math.max(max.x(),at.x()),Math.max(max.y(),at.y()),Math.max(max.z(),at.z()));
            boolean reach = at.sub(foot).horizontalLength() >= AirEscape.TAKEOFF_REACH;
            if ((t+1)%4 == 0 || reach) {
                if (!segment(min,max,budget)) return false;
                if (reach) return true;
                min = max = at;
            }
            if (t>=AirEscape.TAKEOFF_DEPLOY && t<AirEscape.TAKEOFF_DEPLOY+Ballistics.FIREWORK_LIFE_MIN)
                Ballistics.fireworkStep(v,Ballistics.direction(c.yaw(),c.pitch()));
        }
        return false;
    }

    private boolean segment(Vec3 min, Vec3 max, FlightEnvelope.Budget budget) {
        return budget.clear(new FlightEnvelope.Bounds(min.add(new Vec3(-.6,0,-.6)),max.add(new Vec3(.6,1.9,.6))), clearance);
    }

    boolean arc(Snapshot s, Course c, boolean ignite, FlightEnvelope.Budget budget) {
        double dy = Angles.wrap(c.yaw()-s.self.yaw), dp = c.pitch()-s.self.pitch;
        double angle = Math.hypot(dy,dp);
        var estimate = s.lift.flightTurnTicks;
        int turns = estimate == null ? (int)Math.ceil(angle / Ballistics.PITCH_RATE) : estimate.applyAsInt((int)Math.ceil(angle));
        double duration = Math.max(1, turns) * (double)cadence;
        var nominal = new FlightEnvelope.Heading[NetFlightSafety.TICKS];
        var delayed = new FlightEnvelope.Heading[nominal.length];
        var fast = new FlightEnvelope.Heading[nominal.length];
        for (int i=0;i<nominal.length;i++) {
            nominal[i] = heading(s,dy,dp,(i+1)/duration);
            delayed[i] = heading(s,dy,dp,i/(duration*1.5));
            fast[i] = heading(s,dy,dp,(i+1)/(duration*.5));
        }
        var boost = s.self.fireworkBoostLeft > 0 ? FlightEnvelope.Boost.ATTACHED
                : ignite ? FlightEnvelope.Boost.STARTING : FlightEnvelope.Boost.NONE;
        var path = FlightEnvelope.predictPaths(s.self.pos,s.self.vel,boost,nominal,delayed,fast);
        if (!path.known()) return false;
        for (var enemy : PearlPlan.visibleEnemies(s)) {
            if (!enemy.located() || enemy.pos == null || enemy.pos.sub(s.self.pos).horizontalLength()<1.5) continue;
            for (var slice : path.slices()) if (slice.contains(enemy.pos.add(new Vec3(0,.75,0)))) return false;
        }
        return budget.clear(path,clearance);
    }

    private static FlightEnvelope.Heading heading(Snapshot s,double dy,double dp,double progress) {
        double f = Math.min(1, progress);
        return new FlightEnvelope.Heading(s.self.yaw + dy*f, s.self.pitch + dp*f);
    }
}
