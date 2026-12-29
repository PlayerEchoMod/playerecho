package io.github.noncontextual.playerecho.brain.skill.style;

import io.github.noncontextual.playerecho.brain.core.*;

/** FLUID1226 */
record FluidTrial(Fluid material, Vec3 cell, int delay, Change foe, Change self, double cost, boolean solid,
                  double friends, double response, double freed, int keep) {
    private static final int H = (int) AttackUtility.HORIZON;
    private static final double HALF = Ballistics.BODY_HALF_WIDTH;

    record Change(int from, int until, double before, double after) {
        double extra() { return after - before; }
    }

    ActionEffect effect() {
        return new ActionEffect(delay + keep, foe.from, -self.extra() - response, -foe.extra(), friends, cost);
    }

    double gain() { return effect().net() + freed; }

    private static double edge(double x, double v, double origin, boolean last) {
        if (v == 0) return x > origin - HALF && x < origin + 1 + HALF
                ? (last ? H : 0) : (last ? 0 : H);
        return (origin + ((v > 0) == last ? 1 + HALF : -HALF) - x) / v;
    }

    static int enter(Vec3 cell, Vec3 pos, Vec3 v, int start) {
        return (int) Math.ceil(Math.max(start, Math.max(edge(pos.x(), v.x(), cell.x(), false),
                edge(pos.z(), v.z(), cell.z(), false))));
    }

    static int leave(Vec3 cell, Vec3 pos, Vec3 v) {
        return (int) Math.ceil(Math.min(H, Math.min(edge(pos.x(), v.x(), cell.x(), true),
                edge(pos.z(), v.z(), cell.z(), true))));
    }

    private static Change change(Contact body, Fluid existing, Vec3 pos, Vec3 v, Vec3 cell,
                                 Fluid liquid, int start, int spread, boolean solid, int removed) {
        Vec3 here = WaterFlow.cell(pos);
        int exit = existing == null ? Math.max(1, leave(here, pos, v)) : existing.remaining(pos, v, H);
        double base = body.loss(H, existing, 0, exit, H);
        if (solid && liquid.solidifies(existing) && existing.damage > 0 && WaterFlow.updates(cell, here, false) == 1)
            return new Change(start, start, base, body.loss(H, existing, 0, Math.min(start, exit), H));
        if (solid && liquid.damage > 0 || existing == liquid || Math.abs(pos.y() - cell.y()) >= 1)
            return new Change(H, H, base, base);
        int from = enter(cell, pos, v, start), until = leave(cell, pos, v);
        int steps = WaterFlow.updates(cell, here, false);
        if (steps == 1 && start + spread < removed && start + spread < exit && (from >= until || start + spread < from)) {
            from = start + spread;
            until = exit;
            cell = here;
        }
        if (from >= until || from >= removed) return new Change(H, H, base, base);
        until = Math.min(removed, from + liquid.crossing(cell, pos.add(v.scale(from)), v));
        double after = liquid.clears ? body.loss(H, existing, 0, exit, from)
                : body.loss(H, liquid, from, until, H);
        return new Change(from, until, base, after);
    }

    private static boolean beside(Vec3 cell, Vec3 pos) {
        return cell.y() == Math.floor(pos.y()) && WaterFlow.updates(cell, pos, false) == 1;
    }

    static FluidTrial tryAt(Snapshot s, Snapshot.EnemyView t, Fluid liquid, Vec3 cell, int delay, double cost, int gap) {
        return tryAt(s, t, Contact.Body.self(s), Contact.Body.seen(t), liquid, cell, delay, cost, gap);
    }

    static FluidTrial tryAt(Snapshot s, Snapshot.EnemyView t, Contact.Body mine, Contact.Body his, Fluid liquid, Vec3 cell, int delay, double cost, int gap) {
        var me = s.self;
        Vec3 here = mine.pos(), there = his.pos();
        Fluid current = me.inWater ? Fluid.WATER : s.buff.inLava ? Fluid.LAVA : null;
        boolean solid = liquid.solidifies(current) && beside(cell, here)
                || liquid.solidifies(t.fluid) && beside(cell, there)
                || liquid.solidifies(Fluid.WATER) && s.web.source != null && WaterFlow.updates(s.web.source, cell, false) == 1;
        int spread = s.buff.nether ? liquid.fastDelay : liquid.delay;
        int keep = gap;
        double freed = 0;
        if (spread + delay < H) {
            double rate = NeedValue.dealt(s) / H;
            if (t.webFeet && !t.webHead && beside(cell, there)) {
                int saved = WebWindow.observed(t).ticks() - delay - spread;
                freed -= rate * Math.max(0, saved);
                keep = Math.max(keep, spread + 1);
            }
            if (s.web.feetWeb && !s.web.headWeb && beside(cell, here)) {
                int saved = Math.min(H, s.web.cutTicks > 0 ? s.web.cutTicks : H) - delay - spread;
                freed += rate * Math.max(0, saved);
                keep = Math.max(keep, spread + 1);
            }
        }
        var self = change(mine.contact(), current, here, mine.velocity(), cell, liquid, delay, spread, solid, H);
        double friends = 0;
        for (var mate : s.host.friends) {
            var effect = change(mate.contact(), null, mate.pos(), mate.velocity(), cell, liquid, delay, spread, solid, H);
            friends += effect.extra();
            if (effect.extra() < 0) keep = Math.max(keep, effect.from - delay + 1);
        }
        if (self.extra() < 0) keep = Math.max(keep, self.from - delay + 1);
        int removed = Math.min(H, delay + keep + 1);
        var foe = change(his.contact(), t.fluid, there, his.velocity(), cell, liquid, delay, spread, solid, removed);
        double response = 0;
        if (t.heldFluid != null && there.add(t.eye.sub(t.pos)).sub(here).length() <= Ballistics.REACH && current == null) {
            var counter = change(mine.contact(), null, here, mine.velocity(), WaterFlow.cell(here),
                    t.heldFluid, delay, H, false, removed);
            response = Math.max(0, counter.extra() - Math.max(0, self.extra()));
        }
        return new FluidTrial(liquid, cell, delay, foe, self, cost, solid, friends, response, freed, keep);
    }
}
