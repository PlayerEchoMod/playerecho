package io.github.noncontextual.playerecho.brain.skill.style;

import io.github.noncontextual.playerecho.brain.control.Fetch;
import io.github.noncontextual.playerecho.brain.control.route.Primitives;
import io.github.noncontextual.playerecho.brain.control.route.Tuning;
import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.skill.*;

import java.util.List;
import java.util.Set;
import java.util.function.BooleanSupplier;

/** LOOK1226 */
public final class HeightPlay implements FightStyle.Impact {
    private final BooleanSupplier placeAllowed;
    private long evaluated = Long.MIN_VALUE, retry;
    private Lookahead.Choice<Step> offer;
    private Attempt active;

    public HeightPlay(BooleanSupplier placeAllowed) {
        this.placeAllowed = placeAllowed;
    }

    @Override public String id() { return "heightPlay"; }
    @Override public Set<Purpose> purposes() { return Set.of(Purpose.ATTACK); }
    @Override public double preference(HabitView h) { return StyleDecl.MACE.preference(h); }
    @Override public int tier(HabitView h) { return StyleDecl.MACE.tier(h); }
    @Override public boolean controlsUse() { return true; }
    @Override public List<String> reservedItems() { return List.of(ItemIds.MACE, ItemIds.BLOCK); }
    @Override public boolean holdsSelection(SkillContext c) { return active != null; }
    @Override public SkillRun start(SkillContext c) {
        return new SkillRun(this, Purpose.ATTACK, Band.MAIN, c.regOrder, c.snap.tick, c.snap.situation);
    }

    record Position(double height, double room, int blocks, double ticks, double spent, double fall, double travel, Vec3 top, TrialGround ground, double waitTicks) {
        boolean supported() { return fall == 0; }
    }

    interface Step extends Lookahead.Action<Position> {
        default String item() { return null; }
        default boolean allowed() { return true; }
        default void failed(Attempt a, SkillContext c) {}
        Status drive(Attempt a, SkillContext c, SkillRun r, IntentSink out);
    }

    /** REACH1226 */
    record Shift(MaceView.Stance site, int stock) implements Step {
        public Position predict(Position p) {
            if (p.ticks != 0) return null;
            double walk = Vec3.horizontalDistance(p.top, site.feet()) * Primitives.WALK;
            return new Position(p.height, site.clearance() - Primitives.HEIGHT, stock, walk, 0, 0, 0,
                    site.feet(), p.ground, Math.max(0, site.waitTicks() - walk));
        }

        public void failed(Attempt a, SkillContext c) {
            if (c.fails != null) c.fails.fail(AtomFailMemory.Kind.LEGS, cell(site.feet()), (int) c.snap.tick + Primitives.JUMP);
        }

        public Status drive(Attempt a, SkillContext c, SkillRun r, IntentSink out) {
            var me = c.self();
            if (!me.onGround || me.pos.y() != site.feet().y() || !c.target().visible) return Status.FAILURE;
            Vec3 delta = site.feet().sub(me.pos);
            boolean there = delta.horizontalLength() <= Ballistics.BODY_HALF_WIDTH;
            if (!there && cell(me.pos) != cell(site.feet()) && cell(me.pos) != cell(a.origin)) return Status.FAILURE;
            out.submit(Intent.of(r).put(Channel.MOVE_PLANAR, there ? Move.NONE : MaceKit.toward(c.snap, delta.x(), delta.z()))
                    .put(Channel.SPRINT, false).put(Channel.JUMP, false));
            a.face(c, r, out);
            return there ? Status.SUCCESS : Status.RUNNING;
        }
    }

    record Build(double time, double saving, BooleanSupplier permitted) implements Step {
        public String item() { return ItemIds.BLOCK; }
        public boolean allowed() { return permitted.getAsBoolean(); }

        public void failed(Attempt a, SkillContext c) {
            if (c.fails != null) c.fails.fail(AtomFailMemory.Kind.PLACE, cell(a.origin), (int) c.snap.tick + Primitives.JUMP);
        }

        public Position predict(Position p) {
            if (!p.supported() || p.blocks == 0 || p.room < 1) return null;
            int x = (int) Math.floor(p.top.x()), y = (int) Math.floor(p.top.y()), z = (int) Math.floor(p.top.z());
            if (p.ground.occupied(x, y, z)) return null;
            TrialGround built = p.ground.block(x, y, z);
            double floor = built.floor(p.top.x(), y + 1, p.top.z());
            double rise = floor - p.top.y();
            return new Position(p.height + rise, p.room - rise, p.blocks - 1, p.ticks + p.waitTicks + time,
                    p.spent + saving * ItemValue.consumeCost("BLOCKS", p.blocks), 0, 0,
                    new Vec3(p.top.x(), floor, p.top.z()), built, 0);
        }

        public Status drive(Attempt a, SkillContext c, SkillRun r, IntentSink out) {
            var s = c.snap;
            var me = s.self;
            if (a.x != Math.floor(me.pos.x()) || a.z != Math.floor(me.pos.z())) return Status.FAILURE;
            double rise = me.pos.y() - a.origin.y();
            boolean spent = s.inv.kindCount("BLOCKS") < a.stock;
            if (me.onGround && a.leftGround)
                return spent && rise >= 1 ? Status.SUCCESS : Status.FAILURE;
            if (spent) {
                a.face(c, r, out);
                return Status.RUNNING;
            }
            int slot = s.inv.slotOf(item());
            if (slot < 0) return Status.FAILURE;
            Vec3 at = new Vec3(a.x + 0.5, a.origin.y(), a.z + 0.5);
            Intent keys = Intent.of(r).put(Channel.LOOK, Aim.steady(at)).put(Channel.HOTBAR, new HotbarSlot(slot))
                    .put(Channel.MOVE_PLANAR, Move.NONE).put(Channel.SPRINT, false).put(Channel.JUMP, me.onGround);
            if (rise >= 1 && MaceKit.holding(s, slot) && aimed(me, a))
                io.github.noncontextual.playerecho.brain.core.UseAtom.click(keys);
            out.submit(keys);
            return Status.RUNNING;
        }

        private static boolean aimed(Snapshot.SelfView me, Attempt a) {
            if (me.pitch <= 0) return false;
            double yaw = Math.toRadians(me.yaw);
            double d = (me.eye.y() - a.origin.y()) / Math.tan(Math.toRadians(me.pitch));
            return Math.floor(me.eye.x() - Math.sin(yaw) * d) == a.x && Math.floor(me.eye.z() + Math.cos(yaw) * d) == a.z;
        }
    }

    record Depart(boolean jump) implements Step {
        public Position predict(Position p) {
            if (!p.supported() || p.height <= 0 || jump && p.room <= 0) return null;
            boolean bonk = jump && p.room < Primitives.JUMP_PEAK;
            double peak = jump ? Math.min(p.room, Primitives.JUMP_PEAK) : 0;
            double vy = jump && !bonk ? MoveGuard.JUMP : 0;
            double height = p.height + (bonk ? peak : 0);
            int air = Ballistics.ticksToLand(height, vy);
            if (air == Integer.MAX_VALUE) return null;
            double above = Ballistics.heightAfter(height, vy, air - 1);
            if (bonk) air += Primitives.jump(p.room + Primitives.HEIGHT).critFrom() - 1;
            double fall = p.height + peak - above;
            if (fall <= 0) return null;
            return new Position(above, p.room, p.blocks, p.ticks + air, p.spent, fall, air / Primitives.SPRINT, p.top, p.ground, 0);
        }

        public Status drive(Attempt a, SkillContext c, SkillRun r, IntentSink out) {
            if (c.self().onGround && a.leftGround) return Status.SUCCESS;
            var delta = a.aim.sub(c.self().pos);
            var move = MaceKit.toward(c.snap, delta.x(), delta.z());
            out.submit(Intent.of(r).put(Channel.MOVE_PLANAR, move).put(Channel.JUMP, jump && c.self().onGround)
                    .put(Channel.SPRINT, c.self().canSprint));
            a.face(c, r, out);
            return Status.RUNNING;
        }
    }

    private static final Step WALK = new Depart(false), JUMP = new Depart(true);

    private static double value(Snapshot s, Position p, double surface, Footing.Scene scene, boolean preview) {
        if (p.fall <= Ballistics.SMASH_MIN_FALL) return 0;
        double hurt = Ballistics.protectedFallDamage(p.fall + p.height, s.mace.protection);
        if (hurt >= s.self.hp + s.self.absorption) return 0;
        var target = s.target();
        double impact = scene.busy() + p.ticks;
        if (impact < scene.at() || preview && impact >= AttackUtility.HORIZON) return 0;
        double lead = Math.min(impact, scene.at() + s.predictTier * Primitives.SPRINT);
        var prediction = Footing.forecast(s.self.pos, target, lead, scene.terrain(p.ground));
        if (!prediction.exposed() || s.web.trapped) return 0;
        Vec3 feet = prediction.feet();
        double gap = Math.max(0, Vec3.horizontalDistance(p.top, feet) - p.travel - Ballistics.BODY_HALF_WIDTH);
        if (Math.hypot(gap, surface - feet.y()) > Range.MELEE_REACH) return 0;
        double damage = s.mace.smash(target, p.fall);
        double remaining = Math.max(0, 1 - impact / AttackUtility.HORIZON);
        if (preview) return Math.max(0, damage * remaining - hurt - p.spent);
        double dealt = damage * Math.exp(-p.ticks / AttackUtility.HORIZON) + NeedValue.dealt(s) * remaining;
        return Math.max(0, NeedValue.beaten(s, dealt) - hurt - p.spent);
    }

    @Override public double followUp(SkillContext c, Footing.Scene scene) {
        var s = c.snap;
        if (active != null || !canSearch(c)) return 0;
        return search(c, stock(s), scene, true).value();
    }

    Lookahead.Choice<Step> search(SkillContext c, int stock) {
        return search(c, stock, Footing.Scene.NOW, false);
    }

    private Lookahead.Choice<Step> search(SkillContext c, int stock, Footing.Scene scene, boolean preview) {
        var s = c.snap;
        var target = c.target();
        double surface = Footing.forecast(s.self.pos, target, scene.at() + s.predictTier * Primitives.SPRINT, scene).feet().y();
        double height = s.self.pos.y() - surface;
        double room = s.mace.headroom + s.self.eye.y() - s.self.pos.y() - Primitives.HEIGHT;
        int usable = blocked(c, s.self.pos, AtomFailMemory.Kind.PLACE) ? 0 : stock;
        Position now = new Position(height, room, usable, 0, 0, 0, 0, s.self.pos, scene.ground(), Math.max(0, s.mace.pillarWait - scene.busy()));
        List<Step> actions = List.of(WALK, JUMP);
        if (stock > 0) {
            double time = Primitives.time(Primitives.Prim.PLACE_PILLAR, 1, null)
                    * Tuning.get().timeFactor(TierLerp.x(c.habit, "place", 3, 3));
            double cost = c.habit.required("build.blockSaving") * c.habit.required("build.climbBias");
            var build = new Build(time, cost, placeAllowed);
            var other = s.mace.adjacent;
            actions = other == null || blocked(c, other.feet(), AtomFailMemory.Kind.LEGS)
                    || blocked(c, other.feet(), AtomFailMemory.Kind.PLACE) ? List.of(WALK, JUMP, build)
                    : List.of(WALK, JUMP, build, new Shift(other, stock));
        }
        return Lookahead.best(now, actions, p -> value(s, p, surface, scene, preview), 3);
    }

    private static boolean blocked(SkillContext c, Vec3 at, AtomFailMemory.Kind kind) {
        return c.fails != null && c.fails.blocked(kind, cell(at), (int) c.snap.tick);
    }

    private static long cell(Vec3 pos) {
        return CellKey.pack((int) Math.floor(pos.x()), (int) Math.floor(pos.y()), (int) Math.floor(pos.z()));
    }

    private boolean available(SkillContext c) {
        var s = c.snap;
        var me = s.self;
        return !s.combatDefendOnly && !me.slowFalling && !me.inWater && !me.gliding && !me.vehicle
                && !me.usingItem && s.mace.mace >= 0 && !s.mace.airSkillActive;
    }

    private boolean canSearch(SkillContext c) {
        var s = c.snap;
        return s.tick >= retry && available(c) && s.self.onGround && s.mace.column
                && c.target() != null && c.target().visible;
    }

    private int stock(Snapshot s) {
        return s.inv.has(ItemIds.BLOCK) && placeAllowed.getAsBoolean() ? s.inv.kindCount("BLOCKS") : 0;
    }

    @Override public boolean ready(SkillContext c) {
        if (active != null) return true;
        var s = c.snap;
        if (!canSearch(c)) return false;
        if (evaluated != s.tick) {
            evaluated = s.tick;
            offer = search(c, stock(s));
        }
        return offer != null && offer.first() != null;
    }

    @Override public double value(SkillContext c) {
        return c.target() == null || !ready(c) || offer == null ? Double.NaN : offer.value();
    }

    @Override public double itemWorth(SkillContext c, double fight) {
        double v = value(c);
        return Double.isNaN(v) ? 0 : Math.max(0, v - AttackUtility.ground(c.snap));
    }

    @Override public String moveItem(SkillContext c) {
        return active == null && ready(c) ? Fetch.need(c.snap, offer.first().item()) : null;
    }

    static final class Attempt {
        final Step step;
        final long until;
        final Vec3 origin;
        final int x, z, target, stock;
        boolean leftGround;
        Vec3 aim;

        Attempt(Step step, SkillContext c) {
            this.step = step;
            origin = c.self().pos;
            x = (int) Math.floor(origin.x());
            z = (int) Math.floor(origin.z());
            target = c.target().id;
            aim = c.target().pos;
            stock = c.snap.inv.kindCount("BLOCKS");
            until = c.snap.tick + (long) AttackUtility.HORIZON;
        }

        void face(SkillContext c, SkillRun r, IntentSink out) {
            out.submit(Intent.of(r).put(Channel.LOOK, c.target().visible ? MaceKit.track(c.snap, 0) : Aim.steady(aim)));
        }
    }

    @Override public Status tick(SkillRun r, SkillContext c, IntentSink out) {
        if (!ready(c)) return Status.FAILURE;
        if (active == null) active = new Attempt(offer.first(), c);
        if (!available(c) || c.target() == null || c.target().id != active.target || !active.step.allowed()) {
            suspend(r, c);
            return Status.FAILURE;
        }
        if (c.target().visible) active.aim = c.target().pos;
        active.leftGround |= !c.self().onGround;
        Status status = c.snap.tick >= active.until ? Status.FAILURE : active.step.drive(active, c, r, out);
        if (status == Status.FAILURE) active.step.failed(active, c);
        if (status != Status.RUNNING) {
            retry = c.snap.tick + (status == Status.SUCCESS ? 1 : Primitives.JUMP);
            active = null;
        }
        return status;
    }

    @Override public void suspend(SkillRun r, SkillContext c) { active = null; }
    @Override public void forceEnd(Snapshot s) { active = null; }
}
