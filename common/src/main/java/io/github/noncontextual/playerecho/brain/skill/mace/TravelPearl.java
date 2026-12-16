package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.skill.MaceKit;
import io.github.noncontextual.playerecho.brain.core.Angles;

import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.control.route.Primitives;
import io.github.noncontextual.playerecho.brain.core.Aim;
import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.PearlLanding;
import io.github.noncontextual.playerecho.brain.core.PearlLanding.Method;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;
import io.github.noncontextual.playerecho.brain.skill.TierTable;
import io.github.noncontextual.playerecho.brain.skill.escape.PearlPlan;

import java.util.List;

/** One crossing to a known support. The caller supplies the current command revision and dimension on every tick. */
public final class TravelPearl {
    private enum Phase { IDLE, STAGE, WIND, AIM, SENT, LAND }

    record Shot(double yaw, double pitch) {}

    private final WindLift wind;
    private final PearlPlan.Terrain terrain;
    private final java.util.function.BiPredicate<Vec3,Double> supported;
    private Phase phase = Phase.IDLE;
    private PearlLanding goal;
    private Vec3 staging;
    private Shot aim, preview;
    private double pitchRate, yawRate;
    private boolean boosted, consumed;
    private long started, clicked, solved, expectedLanding, landBy;
    private int teleports, stock;

    public TravelPearl(TierTable tiers, PearlPlan.Terrain terrain) {
        this(tiers, terrain, (p, extra) -> terrain.standable(p) && !terrain.lava(p) && !terrain.web(p));
    }

    public TravelPearl(TierTable tiers, PearlPlan.Terrain terrain, java.util.function.BiPredicate<Vec3,Double> supported) {
        this.supported = supported;
        this.wind = new WindLift(tiers);
        this.terrain = java.util.Objects.requireNonNull(terrain);
    }

    private static boolean safe(Vec3 p, PearlLanding goal, PearlPlan.Terrain terrain) {
        return goal.contains(p) && terrain.standable(p) && !terrain.lava(p) && !terrain.web(p);
    }

    private boolean safeArrival(Vec3 p) {
        return goal.coversFootprint(p) && supported.test(p,0.0);
    }

    /** 测试与没有宿主落脚判断时的默认：能站、不是岩浆、没有网 */
    static java.util.function.BiPredicate<Vec3,Double> standing(PearlPlan.Terrain terrain) {
        return (p, extra) -> terrain.standable(p) && !terrain.lava(p) && !terrain.web(p);
    }

    static boolean reaches(Vec3 eye, Vec3 velocity, boolean grounded, double yaw, double pitch,
                           PearlLanding goal, List<Snapshot.EnemyView> others, PearlPlan.Terrain terrain) {
        return unsafe(PearlPlan.travelImpact(eye, velocity, grounded, yaw, pitch, others, terrain), eye, goal, terrain, standing(terrain)) == null;
    }

    private static Vec3 feetBelow(Vec3 p, PearlLanding goal) { return new Vec3(p.x(), goal.feet().y(), p.z()); }

    /**
     * 这一发能不能放手（null = 能，否则不能的原因）：落在岸的顶面、站得住，且原版出手散布的余量内整个身位都在岸上、有落脚。
     * 解弹道（solve）、起手（plan / begin）、选路的精确可行性（feasible → TravelIntent 的 verify）与出手那一 tick 只用这一个判断
     *（11-21：解弹道原先只看落点中心，出手前才加散布余量，窄岸上解得出的弹道永远放不了手）
     */
    static String unsafe(PearlPlan.Impact hit, Vec3 eye, PearlLanding goal, PearlPlan.Terrain terrain, java.util.function.BiPredicate<Vec3,Double> supported) {
        if (hit == null) return "none";
        if (hit.entity()) return "entity";
        if (!hit.top()) return "side";
        if (!terrain.standable(hit.support()) || terrain.lava(hit.support())) return "unstandable";
        if (Math.abs(hit.support().y() - goal.feet().y()) > goal.heightTolerance()) return "height";
        if (!terrain.test(eye, goal.feet().add(new Vec3(0,.15,0)))) return "unseen";
        // Vanilla triangular launch spread is per axis. Reserve it at the bank boundary,
        // including the possible adjacent pre-impact position if spread changes the collision tick.
        double margin = hit.spread();
        Vec3 center = feetBelow(hit.teleport(), goal);
        if (goal.bank().isEmpty())
            return safe(center, goal, terrain) && goal.coversFootprint(center, Math.min(goal.radius() * .4,margin)) && supported.test(center,0.0) ? null : "cover";
        double above = hit.teleport().y() - goal.feet().y();
        double down = Math.max(.03, -hit.step().y());
        int earlier = above > margin ? 0 : 1 + (int)Math.floor((margin - above) / down);
        int later = above - down < -margin ? 0 : 1 + (int)Math.floor((margin + above - down) / down);
        for (int t = -earlier; t <= later; t++) {
            Vec3 at = center.add(new Vec3(hit.step().x() * t,0,hit.step().z() * t));
            if (!goal.coversFootprint(at,margin)) return "cover";
            if (!supported.test(at,margin)) return "support";
        }
        return null;
    }

    private boolean releaseSafe(PearlPlan.Impact hit, Vec3 eye) {
        unsafeWhy = unsafe(hit, eye, goal, terrain, supported);
        return unsafeWhy == null;
    }

    /** 调试：最近一次不放手的原因、begin 的输入（tracing 时才填，[lift] 行） */
    private String unsafeWhy, detail = "";
    private boolean tracing, trace;

    /** 宿主开调试日志时打开（MacePack：通用 debug / debug 类别 lift） */
    public TravelPearl tracing(boolean on) {
        tracing = on;
        return this;
    }

    /** 有新的调试行要打（读一次清掉） */
    public String takeTrace() {
        if (!trace) return null;
        trace = false;
        return detail;
    }

    static String f(Vec3 v) {
        return v == null ? "-" : String.format(java.util.Locale.ROOT, "(%.2f,%.2f,%.2f)", v.x(), v.y(), v.z());
    }

    /** 调试：begin 时的输入与两条弹道各自的模拟落点、放不放得了手 */
    private String beginTrace(Snapshot s, PearlLanding dest, Method variant) {
        StringBuilder b = new StringBuilder();
        List<Snapshot.EnemyView> others = PearlPlan.visibleEnemies(s);
        b.append(variant).append(" from=").append(f(s.self.pos)).append(" v=").append(f(s.self.projectileMotion))
                .append(" g=").append(s.self.onGround).append(" pearl=").append(hasPearl(s)).append(" slot=").append(s.inv.slotOf(ItemIds.PEARL))
                .append(" head=").append(s.mace.headroom).append(" wind=").append(WindLift.available(s)).append(" others=").append(others.size());
        if (dest == null) return b.append(" dest=null").toString();
        b.append(" dest=").append(f(dest.feet())).append(" cells=").append(dest.bank().size())
                .append(String.format(java.util.Locale.ROOT, " d=%.1f dy=%.1f", dest.feet().sub(s.self.pos).horizontalLength(), dest.feet().y() - s.self.pos.y()));
        var los = terrain.raycast(s.self.eye, dest.feet().add(new Vec3(0, .15, 0)));
        b.append(" seen=").append(los == null ? "yes" : "no@" + f(los.at()));
        Vec3 v = s.self.projectileMotion;
        for (double[] a : aims(s.self.eye, v, s.self.onGround, dest)) {
            var hit = PearlPlan.travelImpact(s.self.eye, v, s.self.onGround, a[0], a[1], others, terrain);
            b.append(String.format(java.util.Locale.ROOT, " | aim %.1f/%.1f", a[0], a[1]));
            if (hit != null) b.append(" tp=").append(f(hit.teleport())).append(" n=").append(hit.ticks());
            String why = unsafe(hit, s.self.eye, dest, terrain, supported);
            b.append(" -> ").append(why == null ? "ok" : why);
        }
        return b.toString();
    }

    /** 从平到陡的两条瞄准解（还没查地形）：W3 I5 */
    private static List<double[]> aims(Vec3 eye, Vec3 v, boolean grounded, PearlLanding goal) {
        var from = new Primitives.Release(eye, grounded ? new Vec3(v.x(), 0, v.z()) : v);
        List<double[]> out = new java.util.ArrayList<>(2);
        for (Primitives.PearlArc a : Primitives.pearlArcs(from, goal.feet(), 2)) out.add(new double[]{a.yaw(), a.pitch(), a.ticks()});
        return out;
    }

    static Shot solve(Vec3 eye, Vec3 v, boolean grounded, PearlLanding goal, List<Snapshot.EnemyView> others, PearlPlan.Terrain terrain) {
        return solve(eye, v, grounded, goal, others, terrain, standing(terrain));
    }

    /** 从平到陡第一条放得了手的弹道（unsafe 同一个判断）；都不行为 null */
    static Shot solve(Vec3 eye, Vec3 v, boolean grounded, PearlLanding goal, List<Snapshot.EnemyView> others, PearlPlan.Terrain terrain,
                      java.util.function.BiPredicate<Vec3,Double> supported) {
        if (!terrain.test(eye, goal.feet().add(new Vec3(0, .15, 0)))) return null;
        for (double[] a : aims(eye, v, grounded, goal))
            if (unsafe(PearlPlan.travelImpact(eye, v, grounded, a[0], a[1], others, terrain), eye, goal, terrain, supported) == null) return new Shot(a[0], a[1]);
        return null;
    }

    /** 这名兵的珍珠落地伤害（HP，按护甲）：选路打分的 RouteContext.pearlDamage 与这里的可行性同一个数 */
    public static double damage(Snapshot s) {
        return Ballistics.protect(Ballistics.PEARL_DAMAGE, s.mace.column ? s.mace.protection : 0);
    }

    /** 能出手：快捷栏有、不在冷却、没有在飞的珍珠、手上空闲；血量只问「扔了会不会死」（RouteParams.pearlSurvives，唯一一处，作者 11-20），留多少血归选路的风险项 */
    static boolean hasPearl(Snapshot s) {
        var n = io.github.noncontextual.playerecho.brain.control.route.ItemCounts.of(s);
        return n.inHotbar(io.github.noncontextual.playerecho.brain.control.route.ItemCounts.Item.PEARL) && !n.cooling(io.github.noncontextual.playerecho.brain.control.route.ItemCounts.Item.PEARL)
                && s.self.ownPearls == 0 && io.github.noncontextual.playerecho.brain.control.route.RouteParams.pearlSurvives(s.self.hp + s.self.absorption, damage(s))
                && !s.self.usingItem && s.inv.cursorEmpty && !s.mace.inventoryBusy && s.inv.slotLock <= 0 && !s.descend.screenOpen;
    }

    public static boolean canStart(Snapshot s) {
        return !s.self.vehicle && !s.self.inWater && hasPearl(s);
    }

    // A grounded body can overhang the edge while the downward projectile misses every
    // block under its centre. Certify a footprint before paying for the wind charge.
    private boolean launchPad(Vec3 feet) {
        return launchPad(feet, terrain);
    }

    private static boolean launchPad(Vec3 feet, PearlPlan.Terrain terrain) {
        for (double dx : new double[]{-.25, .25}) for (double dz : new double[]{-.25, .25}) {
            Vec3 at = feet.add(new Vec3(dx, .05, dz));
            if (!terrain.standable(at) || terrain.lava(at) || terrain.web(at)) return false;
        }
        return true;
    }

    /** 起手的计划：refused = 0 能起手（aim = 直扔的解；风弹做法的 staging / stage / preview），否则 begin 的拒绝码 */
    record Start(int refused, Shot aim, Shot preview, Vec3 staging, boolean stage) {
        static Start no(int why) { return new Start(why, null, null, null, false); }
    }

    /**
     * 此刻能不能起手扔到 dest：begin 与选路的精确可行性（TravelIntent 的 verify，o11_decision_registry #43）同一个判断——选中了就扔得出去，扔不出去的在打分时就标不可行。
     * 码：1 前提（有珍珠、不在岸上、岸能站）/ 2 直扔解不出 / 3 风弹跳不可用 / 4–5 起跳垫 / 6 头顶 / 7 风弹后解不出
     */
    static Start plan(Snapshot s, PearlLanding dest, Method variant, PearlPlan.Terrain terrain, java.util.function.BiPredicate<Vec3,Double> supported) {
        if (dest == null || variant == null || !canStart(s) || dest.contains(s.self.pos) || !safe(dest.feet(), dest, terrain)) return Start.no(1);
        List<Snapshot.EnemyView> others = PearlPlan.visibleEnemies(s);
        if (variant == Method.DIRECT) {
            Shot aim = solve(s.self.eye, s.self.projectileMotion, s.self.onGround, dest, others, terrain, supported);
            return aim == null ? Start.no(2) : new Start(0, aim, null, null, false);
        }
        if (!WindLift.available(s)) return Start.no(3);
        Vec3 staging = s.self.pos;
        boolean stage = false;
        if (!launchPad(staging, terrain)) {
            Vec3 away = s.self.pos.sub(dest.feet());
            double length = away.horizontalLength();
            if (length < 1) return Start.no(4);
            staging = staging.add(new Vec3(away.x() / length, 0, away.z() / length));
            if (!launchPad(staging, terrain) || !terrain.test(s.self.eye, staging.add(s.self.eye.sub(s.self.pos)))) return Start.no(5);
            stage = true;
        }
        if (s.mace.headroom < Ballistics.WIND_PEAK_D2 + 2) return Start.no(6);
        Shot preview = solve(staging.add(s.self.eye.sub(s.self.pos)).add(new Vec3(0, Ballistics.WIND_PEAK_THROW_ONLY, 0)), Vec3.ZERO, false, dest, others, terrain, supported);
        return preview == null ? Start.no(7) : new Start(0, null, preview, staging, stage);
    }

    /** 选路 verify 用：0 = 此刻能起手，否则拒绝码（plan 同一个判断） */
    public static int feasible(Snapshot s, PearlLanding dest, Method variant, PearlPlan.Terrain terrain, java.util.function.BiPredicate<Vec3,Double> supported) {
        return plan(s, dest, variant, terrain, supported).refused();
    }

    /**
     * Call at a route decision, not once per soldier per tick. The variant (straight throw / wind jump then airborne throw) is the route scorer's choice
     * (MoveIntent, registry #43): a straight throw without a safe solution fails, it does not turn into a wind jump. The wind preview is only permission to attempt the jump.
     */
    public Method begin(SkillContext c, PearlLanding dest, Method variant) {
        Snapshot s = c.snap;
        if (tracing) {
            detail = beginTrace(s, dest, variant);
            trace = true;
        }
        if (phase != Phase.IDLE) return refuse(1);
        Start plan = plan(s, dest, variant, terrain, supported);
        if (plan.refused() != 0) return refuse(plan.refused());
        boosted = variant == Method.WIND_THEN_PEARL;
        aim = plan.aim();
        preview = plan.preview();
        staging = plan.staging();
        if (boosted && !plan.stage()) wind.start(c, WindLift.Use.ELYTRA);
        goal = dest;
        started = solved = s.tick;
        consumed = false;
        pitchRate = yawRate = 0;
        phase = !boosted ? Phase.AIM : plan.stage() ? Phase.STAGE : Phase.WIND;
        return boosted ? Method.WIND_THEN_PEARL : Method.DIRECT;
    }

    /** 调试（-Dplayerecho.debug 的 [lift] 行）：阶段、有没有瞄准解 */
    public String state() {
        return phase + (aim == null ? " noAim" : " aim") + (boosted ? " boosted" : "");
    }

    /** 最近一次 begin 不起手的原因（调试，-Dplayerecho.debug 的 [lift] 行）：1 前提 / 2 直扔解不出 / 3 没风弹 / 4–5 起跳垫 / 6 头顶 / 7 风弹后解不出 */
    private int refused;

    public int refused() { return refused; }

    private Method refuse(int why) {
        refused = why;
        trace = tracing;
        return null;
    }

    /** 珍珠已出手、在等传送或落地（W3 I6：不占通道） */
    public boolean inFlight() {
        return phase == Phase.SENT || phase == Phase.LAND;
    }

    public void cancel() {
        phase = Phase.IDLE;
        goal = null;
        aim = null;
    }

    /** 最近一次失败收尾在 tick() 的第几处（调试） */
    private int why;

    public int why() { return why; }

    private Status fail(int at) {
        why = at;
        return finish(false);
    }

    private Status finish(boolean arrived) {
        cancel();
        return arrived ? Status.SUCCESS : Status.FAILURE;
    }

    /** Vanilla wind-charge protection also covers returning to the original, still-supported launch level. */
    boolean protectedWindReturn(Snapshot s) {
        Vec3 forecast = s.descend.predictedLanding;
        if (phase != Phase.AIM || !boosted || !goal.equals(s.lift.crossing) || !s.descend.explosionLift
                || s.descend.voidFall || forecast == null || forecast.y() < staging.y() - .1) return false;
        return launchPad(forecast);
    }

    /** Another landing manoeuvre can wait only while our actual pearl is due before the body's impact. */
    boolean pearlBeatsFall(Snapshot s) {
        return phase == Phase.SENT && goal.equals(s.lift.crossing) && s.self.ownPearls > 0
                && s.descend.landTicks > 0 && s.tick <= expectedLanding
                && expectedLanding < s.tick + s.descend.landTicks && safe(goal.feet(), goal, terrain);
    }

    public boolean needsAirPlan(long tick) {
        return phase == Phase.AIM && boosted && tick - solved >= 3;
    }

    public Status tick(SkillRun owner, SkillContext c, IntentSink out, PearlLanding current) {
        return tick(owner, c, out, current, true);
    }

    Status tick(SkillRun owner, SkillContext c, IntentSink out, PearlLanding current, boolean planningAllowed) {
        Snapshot s = c.snap;
        if (phase == Phase.IDLE || !goal.equals(current)) return fail(1);
        if (phase == Phase.LAND) {
            if (!safeArrival(feetBelow(s.self.pos, goal)) || s.self.pos.y() < goal.feet().y() - goal.heightTolerance()
                    || s.tick > landBy) return fail(2);
            return s.self.onGround && safeArrival(s.self.pos) ? finish(true) : Status.RUNNING;
        }
        if (phase == Phase.SENT) {
            consumed |= ItemIds.PEARL.equals(s.report.consumed) || s.inv.count(ItemIds.PEARL) < stock
                    || s.self.itemCooldowns.containsKey(ItemIds.PEARL);
            if (s.self.pearlTeleports > teleports) {
                if (!consumed || !safeArrival(feetBelow(s.self.pos, goal))) return fail(3);
                int fallTicks = Ballistics.ticksToLand(Math.max(.01, s.self.pos.y() - goal.feet().y()), s.self.vel.y());
                landBy = s.tick + (fallTicks == Integer.MAX_VALUE ? 20 : Math.max(20, fallTicks + 2));
                phase = Phase.LAND;
                // Projectile collision may run after the player's physics tick. onGround can
                // still describe the *old* bank for this first pre-impact teleport position.
                return s.self.onGround && safeArrival(s.self.pos) ? finish(true) : Status.RUNNING;
            }
            if (s.tick - clicked > 100 || !consumed && s.tick - clicked > 4) return fail(4);
            // W3-7/9
            out.submit(Intent.of(owner).put(Channel.LOOK, Aim.steady(goal.feet())).band(Band.BASELINE));
            return Status.RUNNING;
        }
        if (!hasPearl(s) || s.tick - started > 75 || !safe(goal.feet(), goal, terrain)) return fail(5);
        if (phase == Phase.STAGE) {
            if (!s.self.onGround || s.tick - started > 30) return fail(6);
            Vec3 step = staging.sub(s.self.pos);
            if (step.horizontalLength() < .45 && launchPad(s.self.pos)) {
                MaceKit.keys(owner, out, 0, 0, false, false);
                if (s.self.vel.horizontalLength() < .07) {
                    wind.start(c, WindLift.Use.ELYTRA);
                    phase = Phase.WIND;
                }
            } else {
                double yaw = Ballistics.yawTo(-step.x(), -step.z());
                MaceKit.look(owner, out, Aim.steady(MaceKit.along(s, yaw, 5)));
                MaceKit.keys(owner, out, MaceKit.aimError(s, yaw, 5) < 25 ? -1 : 0, 0, false, false);
            }
            return Status.RUNNING;
        }
        if (phase == Phase.WIND) {
            WindLift.Out feedback = wind.tick(owner, c, out);
            if (feedback == WindLift.Out.FAILED) return fail(7);
            if (feedback == WindLift.Out.AIRBORNE) {
                phase = Phase.AIM;
                aim = null;
                solved = s.tick - 3;
            }
            return Status.RUNNING;
        }
        if (boosted && s.self.onGround) return fail(8);
        List<Snapshot.EnemyView> others = PearlPlan.visibleEnemies(s);
        if (!boosted && aim != null && s.tick - solved >= 3) {
            // 直投：每 3 tick 按此刻的眼睛与移动重查瞄的这条弹道（起手时验过；兵还在减速、挪了位置可能变）。不行就从平到陡重解，没有放得了手的就算失败。
            // 准星还没到位时的落点不算数（11-21 ko：按「准星差 6° 内的落点」换弹道，没瞄到就把两条都换掉了，why=9）
            solved = s.tick;
            if (unsafe(PearlPlan.travelImpact(s.self.eye, s.self.projectileMotion, s.self.onGround, aim.yaw(), aim.pitch(), others, terrain), s.self.eye, goal, terrain, supported) != null) {
                aim = solve(s.self.eye, s.self.projectileMotion, s.self.onGround, goal, others, terrain, supported);
                if (tracing) { detail = "re-solve " + (aim == null ? "none" : String.format(java.util.Locale.ROOT, "%.1f/%.1f", aim.yaw(), aim.pitch())); trace = true; }
                if (aim == null) return fail(9);
            }
        } else if (planningAllowed && s.tick - solved >= 3 && (boosted || aim == null)) {
            Shot next = solve(s.self.eye, s.self.projectileMotion, s.self.onGround, goal, others, terrain, supported);
            long elapsed = s.tick - solved;
            if (next != null && aim != null && elapsed > 0) {
                pitchRate = (next.pitch() - aim.pitch()) / elapsed;
                yawRate = Angles.signedDiff(next.yaw(), aim.yaw()) / elapsed;
            } else {
                pitchRate = yawRate = 0;
            }
            solved = s.tick;
            aim = next;
        }
        MaceKit.keys(owner, out, 0, 0, false, false);
        int slot = s.inv.slotOf(ItemIds.PEARL);
        if (aim == null) {
            if (boosted && preview != null) MaceKit.look(owner, out, Aim.steady(MaceKit.along(s, preview.yaw(), preview.pitch())));
            MaceKit.select(owner, out, slot);
            return Status.RUNNING;
        }
        // A stationary bank moves across the reticle as the thrower rises and falls. Track the
        // angular change of consecutive terrain-verified solutions over the input delay.
        double age = Math.min(3, s.tick - solved);
        double currentYaw = aim.yaw() + age * yawRate, currentPitch = aim.pitch() + age * pitchRate;
        var hit = MaceKit.aimError(s, currentYaw, currentPitch) < 6
                ? PearlPlan.travelImpact(s.self.eye, s.self.projectileMotion, s.self.onGround, s.self.yaw, s.self.pitch, others, terrain) : null;
        boolean release = releaseSafe(hit, s.self.eye);
        if (tracing && hit != null) {
            detail = String.format(java.util.Locale.ROOT, "aim err=%.2f -> %s", MaceKit.aimError(s, currentYaw, currentPitch), release ? "release" : unsafeWhy);
            trace = true;
        }
        if (release) {
            MaceKit.look(owner, out, Aim.steady(MaceKit.along(s, s.self.yaw, s.self.pitch)));
            MaceKit.use(owner, out, slot);
            clicked = s.tick;
            expectedLanding = clicked + hit.ticks() + 1;
            teleports = s.self.pearlTeleports;
            stock = s.inv.count(ItemIds.PEARL);
            phase = Phase.SENT;
        } else {
            MaceKit.look(owner, out, Aim.steady(MaceKit.along(s, currentYaw + 3 * yawRate, Math.clamp(currentPitch + 3 * pitchRate, -89.9, 89.9))));
            MaceKit.select(owner, out, slot);
        }
        return Status.RUNNING;
    }
}
