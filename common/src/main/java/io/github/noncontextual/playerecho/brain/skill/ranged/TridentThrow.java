package io.github.noncontextual.playerecho.brain.skill.ranged;

import io.github.noncontextual.playerecho.brain.control.ArrowRisk;
import io.github.noncontextual.playerecho.brain.control.Fetch;
import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.data.ProfParams;
import io.github.noncontextual.playerecho.brain.skill.*;
import io.github.noncontextual.playerecho.brain.skill.style.FightStyle;

import java.util.Set;

/** pvp_riptide_mace_cart.md */
public final class TridentThrow implements FightStyle {
    public static final String ID = "tridentThrow";
    private final TierTable tiers;
    private long began = Long.MIN_VALUE, next;
    private int targetId, charge, cooldown;
    private Fetch fetch;

    public TridentThrow(TierTable tiers) {
        this.tiers = tiers;
    }

    @Override public String id() { return ID; }
    @Override public Set<Purpose> purposes() { return Set.of(Purpose.ATTACK); }
    @Override public int tier(HabitView habit) { return Proficiency.tier(habit, "aim"); }
    @Override public double preference(HabitView habit) {
        return habit.num("style.trident", tiers.at(Math.max(1, tier(habit))).need("weight"));
    }
    @Override public Range effectiveRange(SkillContext c) {
        ProfParams p = data(c);
        return new Range(p.need("minRange"), p.need("maxRange"));
    }
    @Override public boolean countsForNear() { return false; }
    @Override public Interruptibility interruptibility(SkillRun r) { return Interruptibility.ANY; }
    @Override public boolean holdsSelection(SkillContext c) { return began != Long.MIN_VALUE; }
    @Override public boolean ready(SkillContext c) {
        if (began != Long.MIN_VALUE) return true;
        Snapshot s = c.snap;
        var t = c.target();
        return s.tick >= next && s.mace.throwTridentSlot >= 0 && s.self.onGround && !s.self.vehicle
                && !s.combatDefendOnly && s.self.cooldownTicks(ItemIds.TRIDENT) == 0
                && t != null && t.visible && effectiveRange(c).contains(t.dist);
    }
    @Override public double selectionFactor(SkillContext c) {
        if (!ready(c)) return 0;
        if (began != Long.MIN_VALUE) return 1;
        Snapshot s = c.snap;
        return io.github.noncontextual.playerecho.brain.skill.style.AttackUtility.tridentFactor(s, suitability(c));
    }

    @Override public double suitability(SkillContext c) {
        var t = c.target();
        if (t == null || !t.visible) return 0;
        Range range = effectiveRange(c);
        if (!range.contains(t.dist)) return 0;
        ProfParams p = data(c);
        double distanceFit = Math.min(1, (t.dist - range.lo()) / p.need("rangeRamp"));
        double shieldFit = ShieldFront.raisedAt(t, c.self().pos) ? p.need("shieldFactor") : 1;
        double stockFit = c.snap.mace.tridentReturns ? 1 : p.need("oneWayFactor");
        double risk = io.github.noncontextual.playerecho.brain.core.BurstThreat.openRisk(c.snap, 14, 0,
                io.github.noncontextual.playerecho.brain.control.route.Primitives.HURT_TICKS);
        return distanceFit * shieldFit * stockFit * Math.max(0.25, 1.0 - 0.55 * risk);
    }

    @Override public SkillRun start(SkillContext c) {
        return new SkillRun(this, Purpose.ATTACK, Band.MAIN, c.regOrder, c.snap.tick, c.snap.situation);
    }

    @Override public Status tick(SkillRun r, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        var target = c.target();
        int slot = s.mace.throwTridentSlot;
        if (!chosen(c) || slot < 0 || s.combatDefendOnly || !s.self.onGround || s.self.vehicle || suitability(c) <= 0
                || began != Long.MIN_VALUE && target.id != targetId) return finish(s, false);
        ProfParams p = data(c);
        if (began == Long.MIN_VALUE) {
            began = s.tick;
            targetId = target.id;
            charge = Ballistics.TRIDENT_MIN_USE + (int) Math.round(p.dist("chargeExtra").sample(c.rng));
            cooldown = (int) Math.round(p.dist("cooldown").sample(c.rng));
        }
        if (s.tick - began > p.need("timeout")) return finish(s, false);
        if (slot >= 9) {
            if (fetch == null) fetch = Fetch.toHotbar(s, slot, ID, c.habit, null);
            if (fetch == null || fetch.finished()) return finish(s, false);
            out.submit(fetch.intent(r));
            return Status.RUNNING;
        }

        boolean armed = s.inv.selected == slot && ItemIds.TRIDENT.equals(s.self.activeItem);
        double remaining = armed ? Math.max(0, charge - s.self.useTicks) : charge;
        Vec3 muzzle = s.self.eye.sub(new Vec3(0, Ballistics.ARROW_EYE_DROP, 0));
        var delta = target.pos.add(new Vec3(0, (target.eye.y() - target.pos.y()) * p.need("bodyAim"), 0)).sub(muzzle);
        var velocity = target.estVel;
        double speed = Ballistics.TRIDENT_THROW_SPEED;
        double age = target.viewDelay + remaining + p.need("inputLag");
        double[] aim = Ballistics.arrowAim(delta.x(), delta.y(), delta.z(), velocity.x(), 0, velocity.z(), age, speed);
        if (aim == null) return finish(s, false);
        if (s.bowLaunchMovement.length() > 0.001) {
            double travel = (1 - Math.pow(Ballistics.ARROW_DRAG, aim[2])) / (1 - Ballistics.ARROW_DRAG);
            delta = delta.sub(s.bowLaunchMovement.scale(travel));
            aim = Ballistics.arrowAim(delta.x(), delta.y(), delta.z(), velocity.x(), 0, velocity.z(), age, speed);
            if (aim == null) return finish(s, false);
        }
        double tolerance = p.need("aimTolerance");
        boolean release = armed && remaining == 0 && Angles.absDiffWithOffset(s.self.yaw, aim[0]) <= tolerance
                && Math.abs(s.self.pitch - aim[1]) <= tolerance && !ShieldFront.raisedAt(target, s.self.pos);
        if (release && !clear(s, muzzle, effectiveRange(c).hi())) return finish(s, false);
        var look = s.self.eye.add(Ballistics.direction(aim[0], aim[1]).scale(Ballistics.REACH));
        // 蓄力投掷不硬锁腿：水中允许上浮，陆地允许与走位并行
        var input = Intent.of(r)
                .put(Channel.HOTBAR, new HotbarSlot(slot)).put(Channel.LOOK, new Aim(look, tolerance, true))
                .put(Channel.MOUSE_L, Button.RELEASE).put(Channel.MOUSE_R, release ? Button.RELEASE : Button.HOLD);
        if (MovementPolicy.waterFloat(s.self.inWater, s.self.pos.y(), target.pos.y())) input.put(Channel.JUMP, true);
        input.chargedItem = ItemIds.TRIDENT;
        out.submit(input);
        return release ? finish(s, true) : Status.RUNNING;
    }

    private static boolean clear(Snapshot s, Vec3 muzzle, double range) {
        Snapshot.BowView sight = s.bowSight.apply(range);
        if (!sight.known()) return false;
        Vec3 velocity = Ballistics.direction(s.self.yaw, s.self.pitch).scale(Ballistics.TRIDENT_THROW_SPEED)
                .add(s.bowLaunchMovement);
        return !ArrowRisk.blocked(muzzle, velocity, range, sight.target(), sight.allies());
    }

    private ProfParams data(SkillContext c) {
        return tiers.at(Math.max(1, tier(c.habit)));
    }

    private Status finish(Snapshot s, boolean released) {
        if (began != Long.MIN_VALUE) next = s.tick + cooldown;
        began = Long.MIN_VALUE;
        fetch = null;
        return released ? Status.SUCCESS : Status.FAILURE;
    }

    @Override public void suspend(SkillRun r, SkillContext c) {
        finish(c.snap, false);
    }
}
