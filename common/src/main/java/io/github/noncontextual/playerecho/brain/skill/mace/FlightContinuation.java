package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.skill.flight.FireworkRequest;
import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.skill.*;
import io.github.noncontextual.playerecho.brain.skill.escape.AirEscape;
import io.github.noncontextual.playerecho.brain.skill.escape.DirectFlightEscape;
import java.util.List;
import io.github.noncontextual.playerecho.brain.skill.mobility.Descend;
import java.util.function.Function;

/** Dispatches the host's existing body controllers under the original run; never mounts or transfers ownership. */
public final class FlightContinuation implements DirectFlightEscape.Continuation {
    public enum Source { AIR, FOLLOW, DIRECT }
    public enum Mode { SELECT, AIR_COMBAT, AIR_ROUTE, LOITER, GROUND_APPROACH, SAFETY_SEARCH }
    public record Plan(List<Vec3> route, Vec3 ground) {
        public Plan { route = List.copyOf(route); }
    }
    public static final double ORBIT_NEAR=32, ORBIT_MAX_RADIUS=24;
    private static final int ORBIT_SEGMENTS=12;
    private static final double ORBIT_ANCHOR_DRIFT=4;
    public record OrbitSpec(Vec3 anchor,double cruiseY,double allowedRadius,int direction,double preference) {}
    private Function<Snapshot,OrbitSpec> orbitPlanner=s->null;
    public FlightContinuation orbit(Function<Snapshot,OrbitSpec> value){orbitPlanner=value;return this;}
    private OrbitSpec orbit;
    private double orbitRadius;
    private FlightEnvelope.Clearance envelopeClear=body->false;
    public FlightContinuation flightEnvelope(FlightEnvelope.Clearance value){envelopeClear=value;return this;}
    private long observedAt=Long.MIN_VALUE,lastOrbitTry=Long.MIN_VALUE/2;
    private int cadence=4;
    public static final String LOITER_BODY="flightLoiter",LOITER_ROCKET="flightLoiterRocket";
    private record MotorProof(SkillRun owner,long tick,Vec3 position,Vec3 velocity,double yaw,double pitch,
                              FlightEnvelope.Boost boost,FlightEnvelope.Budget budget,boolean newRocket,long submission) {}
    public record MotorDecision(long tick,SkillRun owner,boolean accepted,boolean holdCurrent,boolean currentCertified,
                                double yaw,double pitch,boolean dropRocket,boolean rocketGranted,int queries,long cells,long paddedCells,int postSteps) {}
    private MotorProof motorProof;
    private MotorDecision lastMotor;
    public boolean orbitMotorPending(){return motorProof!=null;}
    public MotorDecision lastOrbitMotor(){return lastMotor;}
    /** Actual InputWriter motor output, checked once before any native LOOK or USE consumes it. */
    public MotorDecision guardOrbitMotor(SkillRun bodyOwner,long now,boolean sameWorld,boolean foreignRocketUse,Vec3 position,Vec3 velocity,
                                         double currentYaw,double currentPitch,double motorYaw,double motorPitch,boolean rocketGranted){
        var proof=motorProof;if(proof==null)return null;motorProof=null;
        boolean pose=bodyOwner==proof.owner()&&owner==proof.owner()&&mode==Mode.LOITER;
        boolean origin=sameWorld&&now==proof.tick()&&proof.position().equals(position)&&proof.velocity().equals(velocity)
                &&currentYaw==proof.yaw()&&currentPitch==proof.pitch();
        if(proof.newRocket()&&!rocketGranted&&now==proof.tick())request.rejectUnexecuted(now,proof.submission());
        var boost=proof.newRocket()&&rocketGranted?FlightEnvelope.Boost.STARTING:proof.boost();
        FlightEnvelope.Prediction prediction=null;
        boolean accepted=false;
        if(pose&&origin&&!foreignRocketUse){
            prediction=FlightEnvelope.predict(position,velocity,boost,new FlightEnvelope.Heading(motorYaw,motorPitch));
            accepted=proof.budget().clear(prediction,envelopeClear);
        }
        if(!accepted){
            orbit=null;mode=Mode.SELECT;
            if(proof.newRocket()&&now==proof.tick())request.rejectUnexecuted(now,proof.submission());
        }
        // A competing legitimate pose is not overwritten. Origin mismatch rejects the new command,
        // but cannot turn an old certificate into a proof of an external impulse/world transfer.
        return lastMotor=new MotorDecision(proof.tick(),proof.owner(),accepted,pose&&!accepted,pose&&origin&&!foreignRocketUse&&!accepted,
                accepted?motorYaw:currentYaw,accepted?motorPitch:currentPitch,proof.newRocket()&&(!accepted||!rocketGranted),rocketGranted,
                proof.budget().queries(),proof.budget().cells(),proof.budget().paddedCells(),prediction==null?0:prediction.steps());
    }
    private static FlightEnvelope.Boost orbitBoost(Snapshot s,FireworkRequest request){
        return s.self.fireworkBoostLeft>0?FlightEnvelope.Boost.ATTACHED:request.pending()?FlightEnvelope.Boost.STARTING:FlightEnvelope.Boost.NONE;
    }
    public Vec3 orbitAnchor(){return orbit==null?null:orbit.anchor();}
    public double orbitRadius(){return orbitRadius;}
    public double orbitCruiseY(){return orbit==null?Double.NaN:orbit.cruiseY();}
    private final MaceAir air;
    private final FollowLift lift;
    private final Function<Snapshot, Plan> planner;
    private java.util.function.BiPredicate<Vec3,Vec3> clear = (a,b) -> false;
    public FlightContinuation flightClear(java.util.function.BiPredicate<Vec3,Vec3> value) { clear = value; return this; }
    private SkillRun owner;
    private Source source;
    private Mode mode = Mode.SELECT;
    private Object task, context, life;
    private long started, deadline, lastProbe = Long.MIN_VALUE / 2, groundedAt = -1;
    private FireworkRequest request;
    private Vec3 ground;
    private boolean revoked, recoveryStarted;
    private boolean takeoverPending;
    private Descend successor;
    public boolean takeoverPending() { return takeoverPending; }
    public boolean ledgerPending() { return request != null && request.pending(); }
    public void observeLedger(Snapshot s) {
        if (request == null) return;
        request.observe(s);
        if (request.expired(s.tick)) request.reset();
    }
    /** Reserving is reversible; only fresh receiver body grants permit abandoning this source run. */
    public void prepareTakeover(Descend receiver, Snapshot s) {
        observeLedger(s);
        if (!active()) return;
        boolean needed = receiver.voidActive() || s.descend.voidFall || s.descend.glideVoid;
        if (!needed) { takeoverPending = false; successor = null; return; }
        if (receiver.inheritFireworkRequest(request)) { successor = receiver; takeoverPending = true; }
    }
    public SkillRun takeoverOwner() { return takeoverPending ? owner : null; }
    public boolean receiverGranted(List<Intent> granted) {
        if (!active() || !takeoverPending || successor == null || !successor.voidActive()) return false;
        IntentOwner look = null, move = null;
        for (Intent intent : granted) {
            if (!(intent.owner() instanceof SkillRun receiver) || !receiver.skill.id().equals(successor.id())) continue;
            if (intent.has(Channel.LOOK)) look = receiver;
            if (intent.has(Channel.MOVE_PLANAR)) move = receiver;
        }
        return look != null && look == move;
    }
    /** The host calls this only inside the next native HEAD after menu and Net ownership checks. */
    public Source confirmTakeover(List<Intent> granted, Snapshot s) {
        if (!receiverGranted(granted)) return null;
        Source released = source;
        lift.handedOff(s); air.handedOff();
        owner = null; takeoverPending = false; successor = null;
        return released;
    }

    public FlightContinuation(MaceAir air, FollowLift lift, Function<Snapshot, Plan> planner) {
        this.air = air; this.lift = lift; this.planner = planner;
    }
    public boolean owns(SkillRun run) { return owner != null && owner == run; }
    public boolean active() { return owner != null; }
    public boolean from(Source from) { return active() && source == from; }
    public boolean combat() { return active() && mode == Mode.AIR_COMBAT; }

    @Override
    public boolean steering(Snapshot s) {
        if (!active() || takeoverPending || revoked || s.tick > deadline || !s.self.gliding || !s.mace.elytraUsable
                || s.self.onGround || s.self.inWater || ledgerPending() || s.lift.taskKey != task
                || s.lift.contextKey != context || s.lift.lifeKey != life
                || source == Source.AIR && air.cancelled() || source == Source.FOLLOW && lift.revoked()) return false;
        return switch (mode) {
            case AIR_COMBAT -> air.steeringBody(s);
            case AIR_ROUTE -> lift.steeringBody(s);
            case LOITER -> orbit != null && s.hpLow && !orbitNeedsBoost(s) && !AirEscape.pressured(s);
            default -> false;
        };
    }
    /** Reflexes run before the dispatcher: invalidate old combat phase callbacks from this same fresh snapshot. */
    public boolean combatPermitted(Snapshot s) {
        return combat() && !s.combatDefendOnly && !revoked && !takeoverPending && s.tick<=deadline && s.lift.taskKey==task
                && s.lift.contextKey==context && s.lift.lifeKey==life && s.self.gliding && s.mace.elytraUsable
                && s.target()!=null && s.target().visible;
    }
    public boolean protectsBody(Snapshot s) { return active() && !combatPermitted(s); }
    public int glideSwap(Snapshot s,int ordinary) { return protectsBody(s)?AirSmash.GLIDE_NO:ordinary; }
    public Mode mode() { return mode; }
    long deadline() { return deadline; }
    /**
     * Further phase exits only reselect: neither the original owner nor its operation budget is renewed.
     * 载体（CARRIER）一次只有一个飞行持有（x1 §4 第 4 步、§7.7 T3）：已被别的 run 持有时拒绝（返回 false），申请方走自己的收尾；不抛
     * （11-05 实机实例 A：抛出后兵被移出名单、空中失控掉虚空）。同一 run 再调 = 同一次飞行的阶段重选，不算冲突
     */
    public boolean begin(SkillRun run, SkillContext c, Source from, long originalStart, long until, FireworkRequest firework) {
        if (owner == null) {
            owner = run; source = from; started = originalStart; deadline = until; request = firework;
            task = c.snap.lift.taskKey; context = c.snap.lift.contextKey; life = c.snap.lift.lifeKey;
            revoked = recoveryStarted = takeoverPending = false; orbit=null;orbitRadius=0;observedAt=Long.MIN_VALUE;cadence=4;lastOrbitTry=Long.MIN_VALUE/2; ground = null; groundedAt = -1; lastProbe = Long.MIN_VALUE / 2;
        } else if (owner != run) { refusals++; return false; }
        mode = Mode.SELECT;
        return true;
    }

    private int refusals;
    /** 被拒的第二申请者次数（GameTest、单测） */
    public int refusals() { return refusals; }

    /** 过了期限还没落地时再给的 tick：之后结束（FAILURE），不再无限搜索（x1 §4 第 4 步） */
    public static final int OVERRUN = 40;

    /** 硬放下这次飞行（推进契约判卡死、期限用完）：不跑任何收尾动作，返回原来源（没在飞为 null） */
    public Source release() {
        if (!active()) return null;
        Source from = source;
        owner = null; takeoverPending = false; successor = null; orbit = null; motorProof = null; mode = Mode.SELECT;
        return from;
    }

    /** 只在这次飞行出自 from 时放下（来源技能的强制结束用） */
    public boolean release(Source from) {
        return from(from) && release() != null;
    }

    @Override
    public boolean beginDirect(SkillRun run, SkillContext c, long started, long deadline, FireworkRequest firework) {
        return begin(run, c, Source.DIRECT, started, deadline, firework);
    }

    @Override
    public void releaseDirect() {
        release(Source.DIRECT);
    }

    public Status tick(SkillRun run, SkillContext c, IntentSink out) {
        motorProof=null;
        if (!owns(run)) throw new IllegalStateException("foreign flight owner");
        Snapshot s = c.snap;
        if(observedAt!=Long.MIN_VALUE&&s.tick>observedAt)cadence=(int)Math.clamp(s.tick-observedAt,1,8);
        observedAt=s.tick;
        if (takeoverPending) {
            observeLedger(s);
            hold(run,s,out,ground,-1);
            if (s.self.usingItem) out.submit(UseAtom.release(run).subPriority(-1));
            return Status.RUNNING;
        }
        if (s.lift.taskKey != task || s.lift.contextKey != context || s.lift.lifeKey != life || source == Source.AIR && air.cancelled()
                || source == Source.FOLLOW && lift.revoked()) revoked = true;
        boolean down = s.self.onGround || s.self.inWater;
        if (!down) groundedAt = -1;
        else if (groundedAt < 0) groundedAt = s.tick;
        if (down && s.tick - groundedAt >= 2 && !s.self.usingItem) {
            lift.stopContinuation(s); owner = null;
            return revoked ? Status.FAILURE : Status.SUCCESS;
        }
        // 过期限 OVERRUN tick 还在空中：结束（FAILURE），交回来源技能自己的收尾（11-05 实机实例 B：期限后只切 SAFETY_SEARCH，空中恢复支恒 RUNNING，身体被占 8 分钟）
        if (s.tick > deadline + OVERRUN) {
            Source from = release();
            // 跟随起飞是挂载、它的返回值没人读：撤销后走它自己的收尾（换回胸甲）；Engage / 逃生的 run 读到 FAILURE 自己结束
            if (from == Source.FOLLOW) lift.revokeAfterContinuation();
            return Status.FAILURE;
        }
        if (down) {
            hold(run, s, out, ground);
            if (s.self.usingItem) out.submit(UseAtom.release(run));
            return Status.RUNNING;
        }
        request.observe(s);
        if (request.expired(s.tick)) request.reset();
        if (ground != null && !clear.test(s.self.pos, ground)) ground = null;
        if (revoked || s.tick > deadline || !s.self.gliding || !s.mace.elytraUsable) {
            mode = ground == null ? Mode.SAFETY_SEARCH : Mode.GROUND_APPROACH;
        }
        if ((mode == Mode.SELECT || mode == Mode.GROUND_APPROACH || mode == Mode.SAFETY_SEARCH)
                && (request.pending() || s.self.usingItem)) {
            hold(run, s, out, ground);
            out.submit(UseAtom.release(run));
            return Status.RUNNING;
        }
        if (mode == Mode.SELECT) {
            GlideChoice choice = GlideChoice.choose(s, c.habit);
            if (choice != GlideChoice.KEEP) {
                // Only the settled request may be reset by ElytraFlight's ordinary entry draw.
                air.resumeFlight(c, started, request, choice); mode = Mode.AIR_COMBAT;
            } else {
                Plan fresh = planner.apply(s); ground = fresh.ground(); lastProbe = s.tick;
                if (!revoked && s.tick <= deadline && s.self.gliding && fresh.route().size() >= 2
                        && s.mace.firework >= 0 && s.mace.rocketStock > 0 && MaceKit.tier(c.habit, "glide") >= 1 && MaceKit.tier(c.habit, "firework") >= 1) {
                    lift.resumeRoute(s, fresh.route(), started, request); mode = Mode.AIR_ROUTE;
                } else if(enterOrbit(s,c)) mode=Mode.LOITER;
                else mode = ground == null ? Mode.SAFETY_SEARCH : Mode.GROUND_APPROACH;
            }
        }
        if(mode==Mode.LOITER)return loiter(run,c,out);
        if (mode == Mode.AIR_COMBAT) {
            boolean escaping=air.phase().startsWith("escape.");
            if (!escaping && (s.combatDefendOnly || s.target()==null || !s.target().visible)) {
                mode=Mode.SELECT;hold(run,s,out,null);return Status.RUNNING;
            }
            Status result = air.tickBody(run, c, out);
            if (result != Status.RUNNING) mode = Mode.SELECT;
            return Status.RUNNING;
        }
        if (mode == Mode.AIR_ROUTE) {
            if (!lift.bodyActive()) { mode = Mode.SELECT; hold(run,s,out,ground); return Status.RUNNING; }
            if (combatReady(s, c)) { mode = Mode.SELECT; hold(run, s, out, null); return Status.RUNNING; }
            lift.tickDelegated(run, c, out);
            if (!lift.bodyActive()) { mode = Mode.SELECT; hold(run,s,out,ground); }
            return Status.RUNNING;
        }
        // Search and approach never grant new propulsion. A missing surface is not completion.
        if (s.tick - lastProbe >= 10) {
            Plan fresh = planner.apply(s); ground = fresh.ground(); lastProbe = s.tick;
            mode = ground == null ? Mode.SAFETY_SEARCH : Mode.GROUND_APPROACH;
            if(enterOrbit(s,c)){mode=Mode.LOITER;return loiter(run,c,out);}
        }
        if (!s.self.gliding && !down || recoveryStarted) {
            if (!recoveryStarted) { recoveryStarted = true; air.beginRecovery(c); }
            air.tickBody(run, c, out); return Status.RUNNING;
        }
        hold(run, s, out, ground);
        if (s.self.usingItem) out.submit(UseAtom.release(run));
        return Status.RUNNING;
    }

    private boolean enterOrbit(Snapshot s,SkillContext c){
        if(cadence>NetFlightSafety.TICKS||revoked||s.tick>deadline||!s.self.gliding||!s.mace.elytraUsable||!s.hpLow||AirEscape.pressured(s)
                ||MaceKit.tier(c.habit,"glide")<1||MaceKit.tier(c.habit,"firework")<1||request.pending()||s.self.usingItem||s.mace.firework<0||s.mace.rocketStock<1||s.tick-lastOrbitTry<30)return false;
        lastOrbitTry=s.tick;OrbitSpec fresh=orbitPlanner.apply(s);
        if(fresh==null||fresh.anchor()==null||!Double.isFinite(fresh.cruiseY())||fresh.allowedRadius()<=0||fresh.allowedRadius()>ORBIT_MAX_RADIUS
                ||s.self.pos.sub(fresh.anchor()).horizontalLength()>ORBIT_NEAR)return false;
        var course=orbitCourse(s,fresh,fresh.allowedRadius(),fresh.preference());
        if(!course.feasible())return false;
        // One bounded entry check, not a world scan every control tick. The actual forward body is rechecked below.
        for(int i=0;i<ORBIT_SEGMENTS;i++)for(double dy:new double[]{-2,0,2}){
            double a=2*Math.PI*i/ORBIT_SEGMENTS,b=2*Math.PI*(i+1)/ORBIT_SEGMENTS;
            Vec3 from=new Vec3(fresh.anchor().x()+Math.cos(a)*course.radius(),fresh.cruiseY()+dy,fresh.anchor().z()+Math.sin(a)*course.radius());
            Vec3 to=new Vec3(fresh.anchor().x()+Math.cos(b)*course.radius(),fresh.cruiseY()+dy,fresh.anchor().z()+Math.sin(b)*course.radius());
            if(!clear.test(from,to))return false;
        }
        orbit=fresh;orbitRadius=course.radius();return true;
    }
    private OrbitCourse.Course orbitCourse(Snapshot s,OrbitSpec spec,double radius,double preference){
        var estimate=s.lift.flightTurnTicks;
        if(estimate==null)return OrbitCourse.course(s.self.pos,s.self.vel,spec.anchor(),spec.cruiseY(),spec.direction(),0,cadence,0,radius,preference);
        double turn=Math.PI/2/(Math.max(1,estimate.applyAsInt(90))*cadence);
        double lag=Math.max(0,estimate.applyAsInt(30)*cadence*.5);
        return OrbitCourse.course(s.self.pos,s.self.vel,spec.anchor(),spec.cruiseY(),spec.direction(),turn,cadence,lag,radius,preference);
    }
    private boolean orbitNeedsBoost(Snapshot s) {
        return s.self.fireworkBoostLeft <= 0 && (s.self.pos.y() < orbit.cruiseY() - 1
                || s.self.vel.horizontalLength() < .65 && s.self.pos.y() < orbit.cruiseY() + 2);
    }

    private Status loiter(SkillRun run,SkillContext c,IntentSink out){
        Snapshot s=c.snap;
        if(!s.hpLow||combatReady(s,c)||!orbitStillCurrent(s)){
            orbit=null;mode=Mode.SELECT;hold(run,s,out,ground);return Status.RUNNING;
        }
        var course=orbitCourse(s,orbit,orbitRadius,1);
        var forecastBudget=new FlightEnvelope.Budget();
        boolean needsPower = orbitNeedsBoost(s);
        double yaw=Math.abs(Angles.wrapWithOffset(s.self.yaw-course.yaw())),pitch=Math.abs(s.self.pitch-course.pitch());
        boolean newRocket=needsPower&&request.canUse(s,s.mace.firework,false)
                &&MaceKit.tier(c.habit,"firework")>=1&&yaw<=12&&pitch<=8;
        if(cadence>NetFlightSafety.TICKS||AirEscape.pressured(s)||!course.feasible()||s.self.pos.sub(orbit.anchor()).horizontalLength()>orbit.allowedRadius()+2
                ||s.mace.firework<0||s.mace.rocketStock<1||!forecastBody(s,course,forecastBudget,newRocket)){
            orbit=null;mode=ground==null?Mode.SAFETY_SEARCH:Mode.GROUND_APPROACH;hold(run,s,out,ground);return Status.RUNNING;
        }
        // LOOK still uses the native motor. OrbitCourse does not set the actor's yaw or position.
        motorProof=new MotorProof(run,s.tick,s.self.pos,s.self.vel,s.self.yaw,s.self.pitch,orbitBoost(s,request),forecastBudget,false,0);
        out.submit(Intent.of(run).put(Channel.LOOK,Aim.steady(course.look().add(new Vec3(0,s.self.eye.y()-s.self.pos.y(),0))))
                .put(Channel.MOVE_PLANAR,new Move(0,0)).put(Channel.JUMP,false).put(Channel.SPRINT,false)
                .put(Channel.SNEAK,false).plan(MoveGuard.Plan.flight(LOITER_BODY)).motor(Intent.Motor.ORBIT_COURSE));
        if (s.self.usingItem && (needsPower || request.pending())) { out.submit(UseAtom.release(run)); return Status.RUNNING; }
        if(newRocket){
            var action = request.use(run, s, s.mace.firework, s.mace.fireworkFlight, false);
            if (action == null) return Status.RUNNING;
            out.submit(action.plan(MoveGuard.Plan.flight(LOITER_ROCKET)).motor(Intent.Motor.ORBIT_BOOST));
            motorProof=new MotorProof(run,s.tick,s.self.pos,s.self.vel,s.self.yaw,s.self.pitch,motorProof.boost(),forecastBudget,true,request.submission());
        }
        return Status.RUNNING;
    }
    private boolean orbitStillCurrent(Snapshot s){
        OrbitSpec current=orbitPlanner.apply(s);
        if(current==null||current.anchor()==null||!Double.isFinite(current.allowedRadius())||current.allowedRadius()>ORBIT_MAX_RADIUS||current.allowedRadius()<orbitRadius)return false;
        Vec3 drift=current.anchor().sub(orbit.anchor());
        double horizontal=drift.horizontalLength();
        return Double.isFinite(horizontal)&&horizontal<=ORBIT_ANCHOR_DRIFT&&Math.abs(drift.y())<=ORBIT_ANCHOR_DRIFT;
    }
    private boolean forecastBody(Snapshot s,OrbitCourse.Course course,FlightEnvelope.Budget budget,boolean newRocket){
        // STARTING includes the no-launch path: merge the old body and startup certificates,
        // preserving every branch while reserving six queries for the actual post-motor course.
        var boost=newRocket?FlightEnvelope.Boost.STARTING:orbitBoost(s,request);
        return budget.clear(FlightEnvelope.predict(s.self.pos,s.self.vel,boost,
                new FlightEnvelope.Heading(s.self.yaw,s.self.pitch),new FlightEnvelope.Heading(course.yaw(),course.pitch())),envelopeClear);
    }

    public static boolean combatReady(Snapshot s, SkillContext c) {
        return GlideChoice.choose(s, c.habit) != GlideChoice.KEEP;
    }

    private static void hold(SkillRun r, Snapshot s, IntentSink out, Vec3 ground) { hold(r,s,out,ground,0); }
    private static void hold(SkillRun r, Snapshot s, IntentSink out, Vec3 ground, int priority) {
        double yaw = s.self.yaw, pitch = s.self.fireworkBoostLeft > 0 ? 0 : 15;
        if (ground != null) {
            Vec3 delta = ground.sub(s.self.pos); yaw = Ballistics.yawTo(delta.x(), delta.z());
            pitch = Math.clamp(Ballistics.pitchTo(delta.x(), ground.y() + .8 - s.self.eye.y(), delta.z()), 10, 60);
        }
        out.submit(Intent.of(r).subPriority(priority).put(Channel.LOOK, Aim.steady(s.self.eye.add(Ballistics.direction(yaw, pitch).scale(8)))));
        out.submit(Intent.of(r).subPriority(priority).put(Channel.MOVE_PLANAR, new Move(0, 0)).put(Channel.JUMP, false).put(Channel.SPRINT, false)
                .put(Channel.SNEAK, s.self.onGround).plan(MoveGuard.Plan.flight("flightContinuation")));
    }
}
