package io.github.noncontextual.playerecho.brain.control;

import io.github.noncontextual.playerecho.brain.core.*;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** 自己倒出去、还没收回来的水和岩浆都记在这里，不分是哪个动作倒的；被打断了，够得着的时候接着收。RETURN1226 */
public final class BucketReturn {
    private static final class Poured {
        final Fluid fluid;
        final Vec3 cell;
        final Object dimension;
        final int full, empty;
        final long click;
        Supplier<String> receipt;
        BucketUse.Scoop scoop;
        long due, resume, until, attempt, last = Long.MIN_VALUE, wait;

        Poured(Snapshot s, Fluid fluid, Vec3 cell, Object dimension, long wait) {
            this.fluid = fluid;
            this.cell = cell;
            this.dimension = dimension;
            this.wait = wait;
            full = s.inv.count(fluid.bucket);
            empty = s.inv.count(ItemIds.BUCKET);
            click = s.tick;
        }
    }

    private final PlaceProbe probe;
    private final int gap, patience, retry;
    private final Consumer<String> trace;
    private final List<Poured> open = new ArrayList<>(2);

    public BucketReturn(PlaceProbe probe, int gap, int patience, int retry, Consumer<String> trace) {
        this.probe = probe;
        this.gap = gap;
        this.patience = patience;
        this.retry = retry;
        this.trace = trace;
    }

    /** 这一 tick 点了倒桶，打算过 keep tick 收；库存见到桶空了才算真倒出去 */
    public void watch(Snapshot s, Fluid kind, Vec3 at, int keep, Supplier<String> receipt) {
        var e = add(s, kind, at);
        e.receipt = receipt;
        e.due = s.tick + Math.max(gap, keep);
        e.resume = s.tick + Math.max(1, keep - gap);
        e.until = e.due + patience;
    }

    /** 倒的那个动作自己没收成，记在这里过一会儿再收 */
    public void owe(Snapshot s, Fluid kind, Vec3 at) {
        var e = add(s, kind, at);
        e.scoop = new BucketUse.Scoop(gap, kind);
        e.until = s.tick;
        e.resume = e.due = s.tick + retry;
    }

    private Poured add(Snapshot s, Fluid kind, Vec3 at) {
        open.removeIf(x -> x.cell.equals(at));
        while (open.size() > s.inv.count(ItemIds.BUCKET)) end(open.getFirst(), "no bucket");
        var e = new Poured(s, kind, at, probe.dimension(), retry);
        open.add(e);
        return e;
    }

    private void end(Poured e, String reason) {
        trace.accept("return=" + e.click + " " + e.fluid + " " + reason);
        open.remove(e);
    }

    /** 倒的时候打算好的那一次收取还没做完 */
    public boolean outstanding(Snapshot s) {
        boolean planned = false;
        for (int i = open.size() - 1; i >= 0; i--) {
            var e = open.get(i);
            if (s.tick < e.click || !java.util.Objects.equals(e.dimension, probe.dimension())) end(e, "left");
            else if (e.scoop != null) planned |= s.tick < e.until;
            else if (s.inv.count(e.fluid.bucket) < e.full && s.inv.count(ItemIds.BUCKET) > e.empty) {
                e.scoop = new BucketUse.Scoop(gap, e.fluid);
                trace.accept("used=" + e.click + " " + e.receipt.get());
                planned = true;
            } else if (s.tick - e.click >= gap) end(e, "no receipt");
            else planned = true;
        }
        return planned;
    }

    /** 这一 tick 就能动手收的是什么；没有为 null */
    public Fluid ready(Snapshot s) {
        if (open.isEmpty()) return null;
        outstanding(s);
        var e = next(s);
        return e == null ? null : e.fluid;
    }

    private Poured next(Snapshot s) {
        for (var e : open) if (e.scoop != null && e.scoop.pending()) return e;
        if (open.isEmpty() || s.inv.slotOf(ItemIds.BUCKET) < 0 || s.self.usingItem || s.descend.screenOpen) return null;
        for (var e : open)
            if (e.scoop != null && s.tick >= e.resume && Snapshot.EnemyView.boxDistance(s.self.eye, e.cell.x(), e.cell.y(), e.cell.z(),
                    e.cell.x() + 1, e.cell.y() + 1, e.cell.z() + 1) <= Ballistics.REACH && probe.placeAllowed()) return e;
        return null;
    }

    public boolean tick(Snapshot s, IntentOwner run, IntentSink out) {
        outstanding(s);
        var e = next(s);
        if (e == null) return false;
        if (e.scoop.received(s, run)) {
            end(e, "filled");
            return false;
        }
        if (s.tick < e.resume) return false;
        if (e.last != s.tick - 1) e.attempt = s.tick;
        e.last = s.tick;
        if (s.tick - e.attempt >= patience) {
            e.until = s.tick;
            e.resume = s.tick + e.wait;
            e.wait *= 2;
            return false;
        }
        var hit = s.tick >= e.due && !e.scoop.pending() && BucketUse.held(s, ItemIds.BUCKET) && !s.self.crosshairInteractive
                ? probe.drain(e.cell, e.fluid) : PlaceProbe.Drain.WAIT;
        if (hit == PlaceProbe.Drain.GONE) {
            end(e, "gone");
            return false;
        }
        out.submit(e.scoop.aim(s, run, WaterFlow.centre(e.cell), hit == PlaceProbe.Drain.AIMED)
                .put(Channel.MOVE_PLANAR, Move.NONE).put(Channel.SPRINT, false));
        return true;
    }
}
