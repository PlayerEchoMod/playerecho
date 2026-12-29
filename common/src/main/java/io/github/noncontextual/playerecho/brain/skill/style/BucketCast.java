package io.github.noncontextual.playerecho.brain.skill.style;

import io.github.noncontextual.playerecho.brain.control.BucketReturn;
import io.github.noncontextual.playerecho.brain.control.BucketUse;
import io.github.noncontextual.playerecho.brain.control.Fetch;
import io.github.noncontextual.playerecho.brain.control.route.Primitives;
import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.skill.*;

/** ROOM1226 */
public final class BucketCast {
    private final BucketReturn pickup;
    private final PlaceProbe probe;
    private final double[] miss;
    final int gap;
    private final int patience;
    private long retry;

    public BucketCast(PlaceProbe probe, BucketReturn pickup, double[] miss, int patience, int gap) {
        this.probe = probe;
        this.pickup = pickup;
        this.miss = miss;
        this.patience = patience;
        this.gap = gap;
    }

    public boolean available(Snapshot s) {
        return s.tick >= retry && !pickup.outstanding(s);
    }

    FluidTrial quote(SkillContext c, Snapshot.EnemyView t, Fluid f, Vec3 cell, int busy) {
        return quote(c, t, Contact.Body.self(c.snap), Contact.Body.seen(t), f, cell, busy);
    }

    FluidTrial quote(SkillContext c, Snapshot.EnemyView t, Contact.Body mine, Contact.Body his, Fluid f, Vec3 cell, int busy) {
        var s = c.snap;
        var me = s.self;
        var slot = s.inv.where(f.bucket);
        if (slot.loc() != Snapshot.Where.Loc.HOTBAR && !slot.pack() || f.evaporates && s.buff.nether
                || me.eye.sub(aim(cell)).length() > Ballistics.REACH
                || (t.webFeet || t.fluid != null) && cell.equals(WaterFlow.cell(his.pos()))
                || (s.web.feetWeb || me.inWater || s.buff.inLava) && cell.equals(WaterFlow.cell(me.pos))) return null;
        boolean aligned = BucketUse.held(s, f.bucket) && BucketUse.aligned(s, cell);
        int delay = aligned ? 1 : gap + (slot.pack() ? Fetch.ticks(c.habit) : 0);
        double margin = Ballistics.REACH - WaterFlow.centre(cell).sub(me.eye).length();
        double reachLoss = (me.vel.horizontalLength() + Primitives.RUN) * gap + busy / Primitives.USING_ITEM;
        double risk = 1 - (1 - Proficiency.pickupMiss(c.habit, miss)) * Math.min(1, Math.max(0, margin / reachLoss));
        double cost = NeedValue.price(s, delay + gap)
                + (ItemValue.consumeCost(f.bucket, s.inv.count(f.bucket)) + mine.contact().spill(f)) * risk;
        var trial = FluidTrial.tryAt(s, t, mine, his, f, cell, delay, cost, gap + busy);
        return trial.self().after() >= me.hp + me.absorption ? null : trial;
    }

    private static Vec3 aim(Vec3 cell) {
        return cell.add(new Vec3(0.5, 0, 0.5));
    }

    public final class Action {
        private final long since;
        private final int target, stock;
        private final String item;
        private long click = -1;

        Action(Snapshot s, String item) {
            since = s.tick;
            target = s.target().id;
            this.item = item;
            stock = s.inv.count(item);
        }

        public Status tick(SkillRun r, Snapshot s, IntentSink out, java.util.function.Supplier<Opening.Bid> refresh) {
            return step(r, s, out, () -> {
                var next = refresh.get();
                return next == null ? null : next.fluid();
            });
        }

        Status step(SkillRun r, Snapshot s, IntentSink out, java.util.function.Supplier<FluidTrial> refresh) {
            if (click >= 0) {
                pickup.outstanding(s);
                if (s.inv.count(item) < stock) return end(s, Status.SUCCESS);
                if (s.tick - click >= gap) return end(s, Status.FAILURE);
                out.submit(Intent.of(r).put(Channel.MOUSE_R, Button.RELEASE));
                return Status.RUNNING;
            }
            if (s.tick - since >= patience || s.target() == null || s.target().id != target) return end(s, Status.FAILURE);
            var trial = refresh.get();
            if (trial == null || !item.equals(trial.material().bucket)) return end(s, Status.FAILURE);
            if (press(r, s, target, trial, out)) click = s.tick;
            return Status.RUNNING;
        }
    }

    public Action start(Snapshot s, String item) { return new Action(s, item); }

    private boolean press(SkillRun r, Snapshot s, int target, FluidTrial trial, IntentSink out) {
        String item = trial.material().bucket;
        boolean use = BucketUse.held(s, item) && !s.self.crosshairInteractive && BucketUse.aligned(s, trial.cell())
                && probe.poursNow(trial.cell());
        if (use) pickup.watch(s, trial.material(), trial.cell(), trial.keep(),
                () -> "target=" + target + " " + trial + " gain=" + trial.gain());
        out.submit(BucketUse.pour(r, item, aim(trial.cell()), use));
        return use;
    }

    private Status end(Snapshot s, Status result) {
        retry = s.tick + (result == Status.SUCCESS ? gap : Primitives.JUMP);
        return result;
    }
}
