package io.github.noncontextual.playerecho.brain.skill.web;

import io.github.noncontextual.playerecho.brain.control.Fetch;
import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.skill.*;
import io.github.noncontextual.playerecho.brain.skill.style.BucketCast;
import io.github.noncontextual.playerecho.brain.skill.style.NeedValue;
import io.github.noncontextual.playerecho.brain.skill.style.Opening;

/** ROOM1226 */
public final class MealCover {
    private final WebGap gap;
    private final PlaceProbe probe;
    private final BucketCast cast;
    private final WebPlacer placer = new WebPlacer();
    private long last = Long.MIN_VALUE / 2, nextAt = Long.MIN_VALUE, evaluated = Long.MIN_VALUE;
    private BucketCast.Action action;
    private Opening.Bid offer, active;
    private boolean covered;
    private int stock, target;

    public MealCover(WebGap gap, PlaceProbe probe, BucketCast cast) {
        this.gap = gap;
        this.probe = probe;
        this.cast = cast;
    }

    private Opening.Bid best(SkillContext c) {
        Snapshot s = c.snap;
        var t = s.target();
        if (c.habit == null || s.tick < nextAt || gap.busy() || s.web.trapped || !s.self.onGround || s.self.inWater
                || s.self.usingItem || s.self.vehicle || s.descend.screenOpen || t == null || !t.visible || !probe.placeAllowed()) return null;
        boolean web = s.inv.has(ItemIds.COBWEB) && gap.canCover(c.habit);
        boolean blocks = s.inv.has(ItemIds.BLOCK) && s.inv.where(ItemIds.BLOCK).loc() != Snapshot.Where.Loc.OFFHAND;
        boolean fluid = cast != null && Fluid.carried(s.inv) && cast.available(s);
        if (!web && !blocks && !fluid) return null;
        var plan = new Opening(s, t, Need.HEAL);
        Opening.Bid best = web ? plan.breakFall(Opening.delay(c, ItemIds.COBWEB) + (int) c.habit.required("inv.stepGap"), gap.preference(c.habit)) : null;
        if ((blocks || fluid) && t.onGround && !t.webFeet && !t.webHead) {
            for (Vec3 cell : plan.cells(Opening.PLACE, 0, 0)) {
                if (WaterFlow.centre(cell).sub(s.self.eye).length() > Ballistics.REACH) continue;
                if (blocks && !cell.equals(WaterFlow.cell(s.self.pos))) best = better(best, plan.block(cell, Opening.delay(c, ItemIds.BLOCK)));
                if (fluid) for (var f : Fluid.ALL)
                    if (s.inv.has(f.bucket)) best = better(best, plan.liquid(c, cast, f, cell));
            }
        }
        return best != null && best.gain() > 0 ? best : null;
    }

    private static Opening.Bid better(Opening.Bid a, Opening.Bid b) {
        return b != null && (a == null || b.gain() > a.gain()) ? b : a;
    }

    public double benefit(SkillContext c) {
        if (active != null) return active.gain();
        if (evaluated != c.snap.tick) {
            evaluated = c.snap.tick;
            offer = best(c);
        }
        return offer == null ? 0 : offer.gain();
    }

    public String item(SkillContext c) {
        return active == null && benefit(c) > 0 ? Fetch.need(c.snap, offer.item()) : null;
    }

    public boolean tick(SkillRun mount, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        if (last + 1 < s.tick) reset();
        last = s.tick;
        if (active == null) {
            if (benefit(c) <= 0 || s.inv.slotOf(offer.item()) < 0) return false;
            active = offer;
            target = s.target().id;
            stock = s.inv.count(active.item());
            gap.report(active);
            if (active.bucket()) action = cast.start(s, active.item());
            else {
                var p = gap.row(c.habit);
                var at = active.cell();
                placer.item(active.item()).stepGap((int) c.habit.required("inv.stepGap"));
                placer.start(s, (int) at.x(), (int) at.y(), (int) at.z(), false, 0,
                        (int) p.need("aimPatience"), c.fails, (int) p.need("failTicks"));
            }
        }
        if (confirmed(s)) {
            covered = true;
            nextAt = WebGap.reuseAt(s, c.habit);
            placer.reset();
            active = null;
            return false;
        }
        if (action != null) {
            if (action.tick(mount, s, out, () -> best(c)) == Status.RUNNING) return true;
            reset();
            return false;
        }
        if (s.web.trapped || !s.self.onGround || !probe.placeAllowed()
                || s.target() == null || !s.target().visible || s.target().id != target) {
            reset();
            return false;
        }
        if (ItemIds.COBWEB.equals(active.item()) && !here(s) || placer.aiming() && !probe.coverBudget()) {
            reset();
            return false;
        }
        if (placer.tick(s, mount, out, probe)) return true;
        reset();
        return false;
    }

    private boolean here(Snapshot s) {
        var at = s.self.pos;
        return Math.floor(at.x()) == placer.x() && Math.floor(at.z()) == placer.z() && Math.floor(at.y() + 0.01) == placer.y();
    }

    private boolean confirmed(Snapshot s) {
        return active != null && ItemIds.COBWEB.equals(active.item()) && here(s) && placer.aiming() && placer.clicked()
                && s.web.feetWeb && !s.web.headWeb && !s.web.lava && s.inv.count(ItemIds.COBWEB) < stock;
    }

    public void observe(Snapshot s) {
        if (covered && !protects(s)) reset();
    }

    public boolean protects(Snapshot s) {
        return s.web.feetWeb && !s.web.headWeb && !s.web.lava && here(s)
                && (covered || last + 1 >= s.tick && confirmed(s));
    }

    public void reset() {
        placer.reset();
        action = null;
        covered = false;
        active = null;
    }
}
