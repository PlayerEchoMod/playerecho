package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.control.route.Primitives;
import io.github.noncontextual.playerecho.brain.control.route.RouteContext;
import io.github.noncontextual.playerecho.brain.core.Aim;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.HealingFood;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.ItemValue;
import io.github.noncontextual.playerecho.brain.core.Mechanics;
import io.github.noncontextual.playerecho.brain.core.MoveGuard;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Snapshot.LiftView.Dash;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.skill.MaceKit;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;
import io.github.noncontextual.playerecho.brain.skill.TierTable;

/** ROUTELUNGE1228 */
public final class TravelLunge {
    private static boolean equipped(Snapshot s) {
        var m = s.mace;
        return m.spear >= 0 && m.lunge > 0 && m.fed && !s.self.usingItem && !s.mainHeld() && s.handsFree()
                && !s.nav.handBusy && Ballistics.lungeImpulse(s, m.lunge) > 0
                && s.self.cooldownTicks(s.inv.hotbarItems[m.spear]) == 0;
    }

    public static void offer(Snapshot s, HabitView h, RouteContext c) {
        c.stride = c.leap = null;
        c.quickStride = c.quickLeap = null;
        if (c.goal == null || !s.self.onGround || !equipped(s) || MaceKit.tier(h, "spearStab") < 1) return;
        Vec3 gap = c.goal.sub(c.from);
        if (gap.horizontalLength() == 0) return;
        var m = s.mace;
        double yaw = Ballistics.yawTo(gap.x(), gap.z());
        var dir = Ballistics.direction(yaw, 0);
        double error = MaceKit.aimError(s, yaw, 0);
        int look = error == 0 ? 0 : Ballistics.turnTicks(s.lift.flightTurnTicks, error);
        boolean held = MaceKit.holding(s, m.spear);
        var weapon = m.weapon(m.spear);
        float period = weapon != null && weapon.cooldown() > 0 ? (float) weapon.cooldown() : Mechanics.attackCooldownTicks("spear");
        int current = Mechanics.ticksToReady(m.attackCharge, s.self.attackPerTick, 1);
        int draw = Mechanics.ticksToReady(0, period, 1);
        int setup = Math.max(held ? current : draw, look), quick = Math.max(current, look);
        boolean swap = !held && quick <= setup && MaceKit.tier(h, "spearStab") >= 2 && MaceKit.tier(h, "quickSwap") >= 2;
        double early = swap ? LungeInput.earlyChance(t -> ContentRegistry.get().skill("mace").tier(Integer.toString(t)), h) : 0;
        double cost = HealingFood.rationCost(s, m.lunge)
                + ItemValue.consumeCost("SPEAR", s.inv.count(ItemIds.SPEAR)) / Math.max(1, m.spearUses);
        double[] leap = s.self.canSprint ? Primitives.leap(0, 0) : null;
        boolean certain = swap && early == 0;
        project(s, c, dir, yaw, certain ? quick : setup, certain, 0, cost, leap);
        if (swap && quick < setup && early > 0 && early < 1)
            project(s, c, dir, yaw, quick, true, early, cost, leap);
    }

    private static void project(Snapshot s, RouteContext c, Vec3 dir, double yaw, int setup, boolean swap, double early, double cost, double[] leap) {
        var m = s.mace;
        double decay = Math.pow(Primitives.RUN_FRICTION, setup);
        var v = new Vec3(s.self.vel.x(), 0, s.self.vel.z());
        Vec3 at = c.from.add(v.scale((1 - decay) / (1 - Primitives.RUN_FRICTION)));
        v = v.scale(decay);
        double push = Ballistics.lungeImpulse(s, m.lunge);
        Vec3 run = v.add(dir.scale(Primitives.RUN_GROUND / (s.self.canSprint ? 1 : MoveGuard.SPRINT_MUL)));
        Vec3 stride = run.add(dir.scale(push));
        Vec3 stop = at.add(stride.scale(1 / (1 - Primitives.RUN_FRICTION)));
        Dash flat = new Dash(at, at, at.add(stride), stop, yaw, m.spear, m.lunge, setup, LungeInput.RTT, swap, false, cost);
        if (early == 0) c.stride = flat;
        else c.quickStride = new RouteContext.QuickDash(flat, at.add(run.scale(1 + Primitives.RUN_FRICTION)), LungeInput.EARLY_RETURN, early);
        if (leap == null) return;
        int ticks = (int) leap[3];
        Vec3 air = v.scale(Primitives.RUN_FRICTION).add(dir.scale(push));
        Vec3 touch = at.add(v).add(dir.scale(leap[0])).add(air.scale(Ballistics.airDrift(ticks - 2)));
        Vec3 end = at.add(v).add(dir.scale(leap[1])).add(air.scale(Ballistics.airDrift(ticks - 1)));
        Vec3 exit = dir.scale(leap[2]).add(air.scale(Math.pow(MoveGuard.DRAG_XZ, ticks - 1)));
        stop = end.add(exit.scale(1 / (1 - Primitives.RUN_FRICTION)));
        Dash jump = new Dash(at, touch, end, stop, yaw, m.spear, m.lunge, setup, ticks, swap, true, cost);
        if (early == 0) c.leap = jump;
        else {
            Vec3 missed = end.sub(dir.scale(push * Ballistics.airDrift(ticks - 1)));
            c.quickLeap = new RouteContext.QuickDash(jump, missed, Math.max(ticks, 1 + LungeInput.EARLY_RETURN), early);
        }
    }

    private final TierTable tiers;
    private final LungeInput input = new LungeInput();
    private Dash step;
    private int restore;
    private boolean jumped;
    private long deadline;

    TravelLunge(TierTable tiers) { this.tiers = tiers; }

    boolean available(Snapshot s) {
        return s.lift.dash != null && s.lift.dash != step && s.lift.retryAllowed && s.self.onGround
                && (s.lift.chase ? !s.combatDefendOnly : s.target() == null || !s.target().visible);
    }

    void begin(Snapshot s) {
        step = s.lift.dash;
        restore = s.inv.selected;
        jumped = false;
        input.reset();
        deadline = s.tick + step.setup() + (step.jump() ? 1 : 0) + LungeInput.RTT;
    }

    Status abort(SkillRun r, Snapshot s, IntentSink out) {
        if (restore != step.slot() && MaceKit.holding(s, step.slot()) && s.handsFree() && !s.self.usingItem && !s.mainHeld())
            MaceKit.select(r, out, restore);
        return Status.FAILURE;
    }

    Status tick(SkillRun r, SkillContext c, IntentSink out) {
        var s = c.snap;
        if (input.active()) return input.finish(r, s, out, 0, restore, restore);
        if (s.lift.dash != step || s.tick >= deadline || !equipped(s) || !step.equipped(s.mace)
                || jumped == s.self.onGround || step.jump() && !s.self.canSprint) return abort(r, s, out);
        MaceKit.look(r, out, Aim.steady(MaceKit.along(s, step.yaw(), 0)));
        double tolerance = Math.toDegrees(Math.atan2(Ballistics.BODY_HALF_WIDTH, Vec3.horizontalDistance(step.start(), step.stop())));
        boolean select = !step.swap() && !MaceKit.holding(s, step.slot());
        if (select) MaceKit.select(r, out, step.slot());
        if (select || s.mace.attackCharge < 1 || MaceKit.aimError(s, step.yaw(), 0) > tolerance) {
            MaceKit.keys(r, out, 0, 0, false, false);
            return Status.RUNNING;
        }
        if (s.mace.spearAllyAhead || !jumped && Vec3.horizontalDistance(s.self.pos, step.start()) > Ballistics.BODY_HALF_WIDTH)
            return abort(r, s, out);
        boolean launch = step.jump() && !jumped;
        MaceKit.keys(r, out, 1, 0, launch, s.self.canSprint);
        if (launch) jumped = true;
        else input.press(r, c, out, tiers, step.swap(), true);
        return Status.RUNNING;
    }
}
