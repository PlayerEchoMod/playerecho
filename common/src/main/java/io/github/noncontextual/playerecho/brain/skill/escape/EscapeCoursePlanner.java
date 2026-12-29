package io.github.noncontextual.playerecho.brain.skill.escape;

import io.github.noncontextual.playerecho.brain.core.Angles;

import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.skill.flight.FlightActions;
import io.github.noncontextual.playerecho.brain.skill.style.Displacement;
import io.github.noncontextual.playerecho.brain.skill.style.FlightCourse;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.BiPredicate;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;

/** Per soldier. The three possible flight owners share the preview and the world's planning allowance. */
public final class EscapeCoursePlanner {
    /** weight = 分数接近时按习惯抽的份额 */
    public record Course(double yaw, double pitch, double score, double weight, Displacement move) {
        Course(double yaw, double pitch) { this(yaw, pitch, 0, 1, null); }
    }
    private static final double[] PITCHES = {AirEscape.CRUISE, -35, -55};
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

    /** 这一 tick 已经查过走廊的最好那条；没查过为 null */
    Course checked(Snapshot s) {
        return episode == s && observed == s.tick && !cached.isEmpty() ? cached.getFirst() : null;
    }

    /** Ready and begin can both ask on the same frame, including through different carrier mounts. 按分数从高到低，只留和最好的差不到一档平手的 */
    List<Course> options(Snapshot s, HabitView habits, boolean ground) {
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
        double away = AirEscape.escapeYaw(s);
        List<Course> candidates = new ArrayList<>();
        double side = Math.clamp(habits.required("escapeCourse.side"), -1, 1);
        double climb = Math.clamp(habits.required("escapeCourse.climb"), 0, 2) - 1;
        var courses = new FlightCourse(s);
        var launch = FlightActions.estimate(s, habits, true, false);
        if (launch == null) launch = FlightCourse.COAST;
        for (int i = 0; i < PITCHES.length; i++) {
            for (double offset : FlightCourse.TURNS) {
                var line = courses.line(launch, away + offset, PITCHES[i]);
                double weight = (1 + side * Math.signum(offset)) * (1 + climb * (i - 1)) * (1 + Math.cos(Math.toRadians(offset)));
                candidates.add(new Course(line.yaw(), line.pitch(), line.value(), weight, line.move()));
            }
        }
        candidates.sort(Comparator.comparingDouble(Course::score).reversed());
        double band = NeedLayer.Table.get().tieBand();
        var budget = new FlightEnvelope.Budget();
        var choices = new ArrayList<Course>();
        var floors = new java.util.HashMap<Double,Boolean>();
        for (var c : candidates) {
            if (budget.queries() >= FlightEnvelope.Budget.MAX_QUERIES) break;
            if (!choices.isEmpty() && choices.getFirst().score() - c.score() > band) break;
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
        cached = List.copyOf(choices);
        return cached;
    }

    /** A queued grounded Bot can still take the single ordinary straight route on a verified urgent escape. */
    List<Course> urgentStraight(Snapshot s) {
        if (lastDemand == s.tick || !AirEscape.pressured(s)) return List.of();
        if (emergencyAt != s.tick && (emergencyOrigin == null || s.tick-emergencyAt >= 4 || emergencyOrigin.sub(s.self.pos).length()>1)) {
            emergencyAt = s.tick;
            emergencyOrigin = s.self.pos;
            double away = AirEscape.escapeYaw(s);
            var course = new Course(away,AirEscape.CRUISE);
            boolean safe = launch(s,course,new FlightEnvelope.Budget())
                    && supported.test(s.self.pos.add(Ballistics.direction(away,0).scale(AirEscape.TAKEOFF_REACH)));
            emergency = safe ? List.of(course) : List.of();
        }
        return emergency;
    }


    /** Jump is held until physically facing the checked launch heading; sweep the native jump and glide. */
    private boolean launch(Snapshot s, Course c, FlightEnvelope.Budget budget) {
        Vec3 foot = s.self.onGround ? s.self.pos : new Vec3(s.self.pos.x(), s.mace.groundY, s.self.pos.z());
        Vec3 at = foot.add(new Vec3(0,AirEscape.TAKEOFF_APEX,0));
        if (!segment(foot, at, budget)) return false;
        double[] v = {0,0,0};
        Vec3 min = at, max = at;
        Vec3 look = Ballistics.direction(c.yaw(), c.pitch());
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
            Ballistics.carryFirework(v, look, t + 1 - AirEscape.TAKEOFF_COAST, Ballistics.FIREWORK_LIFE_MIN);
        }
        return false;
    }

    private boolean segment(Vec3 min, Vec3 max, FlightEnvelope.Budget budget) {
        return budget.clear(new FlightEnvelope.Bounds(min.add(new Vec3(-.6,0,-.6)),max.add(new Vec3(.6,1.9,.6))), clearance);
    }

    boolean arc(Snapshot s, Course c, boolean ignite, FlightEnvelope.Budget budget) {
        double dy = Angles.wrap(c.yaw()-s.self.yaw), dp = c.pitch()-s.self.pitch;
        double angle = Math.hypot(dy,dp);
        double duration = Ballistics.turnTicks(s.lift.flightTurnTicks, angle) * (double) cadence;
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
        return path.known() && budget.clear(path,clearance);
    }

    private static FlightEnvelope.Heading heading(Snapshot s,double dy,double dp,double progress) {
        double f = Math.min(1, progress);
        return new FlightEnvelope.Heading(s.self.yaw + dy*f, s.self.pitch + dp*f);
    }
}
