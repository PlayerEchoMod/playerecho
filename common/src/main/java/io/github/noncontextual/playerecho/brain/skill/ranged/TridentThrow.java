package io.github.noncontextual.playerecho.brain.skill.ranged;

import io.github.noncontextual.playerecho.brain.skill.style.AttackUtility;
import io.github.noncontextual.playerecho.brain.skill.style.WeaponTrace.Projectile;
import io.github.noncontextual.playerecho.brain.skill.style.Footing;

import io.github.noncontextual.playerecho.brain.control.Fetch;
import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.data.ProfParams;
import io.github.noncontextual.playerecho.brain.skill.*;

import java.util.Set;

/** pvp_riptide_mace_cart.md */
public final class TridentThrow extends DrawShot {
    public static final String ID = "tridentThrow";
    private final TierTable tiers;
    private long began = Long.MIN_VALUE, next;
    private int targetId, charge, cooldown;
    private Fetch fetch;
    private ShotReceipt receipt;

    public TridentThrow(TierTable tiers) {
        this.tiers = tiers;
    }

    @Override int slots(Snapshot s) {
        int slot = s.mace.throwTridentSlot;
        return slot >= 0 && slot < s.inv.hotbarItems.length && s.self.cooldownTicks(ItemIds.TRIDENT) == 0
                && (!s.self.usingItem || ItemUse.active(s, slot, ItemIds.TRIDENT)) ? 1 << slot : 0;
    }

    @Override boolean available(SkillContext c) {
        return c.snap.tick >= next && receipt == null && fetch == null && c.target().dist <= maxRange(c)
                && (began == Long.MIN_VALUE || c.target().id == targetId);
    }

    @Override AttackUtility.Shot estimate(SkillContext c, int slot) {
        var p = data(c);
        var s = c.snap;
        double draw = began == Long.MIN_VALUE ? Ballistics.TRIDENT_MIN_USE + p.dist("chargeExtra").sample(Rng.Centre.RNG) : charge;
        double release = ItemUse.remaining(s, slot, ItemIds.TRIDENT, draw) + p.need("inputLag");
        // 扔出去回不来、手里又只有这一把：没有下一发
        double period = s.mace.tridentReturns || s.inv.count(ItemIds.TRIDENT) > 1
                ? draw + p.need("inputLag") + p.dist("cooldown").sample(Rng.Centre.RNG) : Double.POSITIVE_INFINITY;
        return AttackUtility.trident(release, period, openKeep(c, release));
    }

    @Override double cost(Snapshot s, int slot) {
        return s.mace.tridentReturns ? 0 : ItemValue.consumeCost(ItemIds.TRIDENT, Math.max(1, s.inv.count(ItemIds.TRIDENT)));
    }

    @Override public boolean controlsUse() { return true; }
    @Override public double followUp(SkillContext c, Footing.Scene scene) {
        if (began != Long.MIN_VALUE || !ready(c)) return 0;
        return estimate(c, c.snap.mace.throwTridentSlot).follow(c.snap, scene);
    }

    @Override public String id() { return ID; }
    @Override public Set<Purpose> purposes() { return Set.of(Purpose.ATTACK); }
    @Override public int tier(HabitView habit) { return Proficiency.tier(habit, "aim"); }
    @Override public double preference(HabitView habit) {
        return habit.num("style.trident", tiers.at(Math.max(1, tier(habit))).need("weight"));
    }
    private double maxRange(SkillContext c) {
        return data(c).need("maxRange");
    }
    @Override public boolean holdsSelection(SkillContext c) { return began != Long.MIN_VALUE && receipt == null; }
    @Override public boolean maintains(SkillContext c) { return receipt != null; }
    @Override public boolean ready(SkillContext c) {
        if (c.snap.steeringOnly) return false;
        if (began != Long.MIN_VALUE) return receipt == null;
        Snapshot s = c.snap;
        return s.tick >= next && s.mace.throwTridentSlot >= 0 && s.self.onGround && !s.self.vehicle
                && !s.combatDefendOnly && s.self.cooldownTicks(ItemIds.TRIDENT) == 0
                && inSight(c);
    }
    @Override public double value(SkillContext c) {
        int slot = c.snap.mace.throwTridentSlot;
        if (c.target() == null || slot < 0) return Double.NaN;
        return estimate(c, slot).worth(c.snap, io.github.noncontextual.playerecho.brain.skill.Skill.tierFactor(tier(c.habit)), cost(c.snap, slot));
    }

    private boolean inSight(SkillContext c) {
        var t = c.target();
        return t != null && t.visible && t.dist <= maxRange(c);
    }

    @Override public SkillRun start(SkillContext c) {
        return new SkillRun(this, Purpose.ATTACK, Band.MAIN, c.regOrder, c.snap.tick, c.snap.situation);
    }

    @Override public Status tick(SkillRun r, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        if (receipt != null) {
            var result = receipt.observe(s);
            if (result == ShotReceipt.State.PENDING) return Status.RUNNING;
            return finish(s, result == ShotReceipt.State.FIRED);
        }
        var target = c.target();
        int slot = s.mace.throwTridentSlot;
        boolean sharing = s.steeringOnly && id().equals(s.parallel);
        if (!chosen(c) || slot < 0 || s.combatDefendOnly || s.self.vehicle || !inSight(c)
                || (sharing ? !handsFeasible(c) : !s.self.onGround || s.steeringOnly)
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

        int remaining = ItemUse.remaining(s, slot, ItemIds.TRIDENT, charge);
        Vec3 muzzle = s.self.eye.sub(new Vec3(0, Ballistics.ARROW_EYE_DROP, 0));
        double speed = Ballistics.TRIDENT_THROW_SPEED;
        if (sharing) {
            boolean release = remaining == 0;
            if (!aligned(s, release ? 0 : remaining + (int) Math.ceil(p.need("inputLag")), Projectile.TRIDENT)
                    || release && !clear(s, muzzle, maxRange(c), speed)) return finish(s, false);
            submit(r, s, out, slot, release, null);
            return Status.RUNNING;
        }
        var delta = target.pos.add(new Vec3(0, (target.eye.y() - target.pos.y()) * p.need("bodyAim"), 0)).sub(muzzle);
        var velocity = target.estVel;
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
        boolean release = remaining == 0 && Angles.absDiffWithOffset(s.self.yaw, aim[0]) <= tolerance
                && Math.abs(s.self.pitch - aim[1]) <= tolerance && !ShieldFront.raisedAt(target, s.self.pos);
        if (release && !clear(s, muzzle, maxRange(c), speed)) return finish(s, false);
        var look = s.self.eye.add(Ballistics.direction(aim[0], aim[1]).scale(Ballistics.REACH));
        // 蓄力投掷不硬锁腿：水中允许上浮，陆地允许与走位并行
        submit(r, s, out, slot, release, new Aim(look, tolerance, true));
        return Status.RUNNING;
    }

    private void submit(SkillRun r, Snapshot s, IntentSink out, int slot, boolean release, Aim aim) {
        var input = ItemUse.releaseWhen(Intent.of(r).select(slot), ItemIds.TRIDENT, release);
        if (aim != null) {
            input.put(Channel.LOOK, aim).put(Channel.MOUSE_L, Button.RELEASE);
            if (MovementPolicy.waterFloat(s.self.inWater, s.self.pos.y(), s.target().pos.y())) input.put(Channel.JUMP, true);
        }
        if (release) receipt = ShotReceipt.TRIDENT.request(s, input);
        out.submit(input);
    }

    private ProfParams data(SkillContext c) {
        return tiers.at(Math.max(1, tier(c.habit)));
    }

    private Status finish(Snapshot s, boolean released) {
        if (began != Long.MIN_VALUE) next = (receipt == null ? s.tick : receipt.sentAt()) + cooldown;
        receipt = null;
        began = Long.MIN_VALUE;
        fetch = null;
        return released ? Status.SUCCESS : Status.FAILURE;
    }

    @Override public void suspend(SkillRun r, SkillContext c) {
        finish(c.snap, false);
    }
}
