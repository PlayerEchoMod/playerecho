package io.github.noncontextual.playerecho.brain.skill.web;

import io.github.noncontextual.playerecho.brain.control.Fetch;
import io.github.noncontextual.playerecho.brain.core.HealingFood;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.PlaceProbe;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.style.NeedValue;

// roster_sustain_1223
public final class MealCover {
    private final WebGap gap;
    private final PlaceProbe probe;
    private final WebPlacer placer = new WebPlacer();
    private long last = Long.MIN_VALUE / 2;
    private boolean covered;
    private long nextAt = Long.MIN_VALUE;
    private int stock;

    public MealCover(WebGap gap, PlaceProbe probe) {
        this.gap = gap;
        this.probe = probe;
    }

    public double benefit(SkillContext c) {
        Snapshot s = c.snap;
        if (c.habit == null || s.tick < nextAt || gap.busy() || s.web.trapped || !s.self.onGround || s.self.inWater || s.self.usingItem
                || !s.inv.has(ItemIds.COBWEB) || !gap.canCover(c.habit)) return 0;
        var t = s.target();
        if (t == null || !t.visible) return 0;
        double deficit = Math.max(0, s.self.maxHp - s.self.hp - s.self.absorption);
        double delay = WebGap.PLACE_TICKS + c.habit.required("inv.stepGap");
        if (s.inv.where(ItemIds.COBWEB).pack()) delay += 1;
        double rate = NeedValue.rate(s);
        if (deficit <= 0 || rate * delay >= s.self.hp + s.self.absorption) return 0;
        double proximity = Math.max(0, 1 - WebGap.flat(s, t) / WebGap.RANGE);
        boolean mace = t.knownMace || "mace".equals(t.mainHandClass);
        double risk = Math.max(NeedValue.smashDuring(s, HealingFood.EAT_TICKS),
                proximity * (rate * HealingFood.EAT_TICKS + (mace ? deficit : 0)));
        double saved = Math.min(risk, deficit) * deficit / Math.max(1, s.self.maxHp);
        double net = saved * gap.preference(c.habit) - NeedValue.cost(s, ItemIds.COBWEB)
                - NeedValue.exposureCost(s, delay, rate * delay);
        return net > 0 && probe.placeAllowed() ? net : 0;
    }

    public String item(SkillContext c) {
        return !placer.busy() && benefit(c) > 0 ? Fetch.need(c.snap, ItemIds.COBWEB) : null;
    }

    public boolean tick(SkillRun mount, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        if (last + 1 < s.tick) reset();
        last = s.tick;
        if (!placer.busy()) {
            if (benefit(c) <= 0 || s.inv.slotOf(ItemIds.COBWEB) < 0) return false;
            stock = s.inv.count(ItemIds.COBWEB);
            var p = gap.row(c.habit);
            var at = s.self.pos;
            placer.stepGap((int) c.habit.required("inv.stepGap"));
            placer.start(s, (int) Math.floor(at.x()), (int) Math.floor(at.y() + 0.01), (int) Math.floor(at.z()),
                    false, 0, (int) p.need("aimPatience"), c.fails, (int) p.need("failTicks"));
        }
        if (!here(s) || !s.self.onGround || !probe.placeAllowed() || NeedValue.lethalBefore(s, WebGap.PLACE_TICKS)) {
            reset();
            return false;
        }
        if (confirmed(s)) {
            covered = true;
            nextAt = WebGap.reuseAt(s, c.habit);
            placer.reset();
            return false;
        }
        if (s.web.trapped || placer.aiming() && !probe.coverBudget()) {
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
        return placer.aiming() && placer.clicked() && s.web.feetWeb && !s.web.headWeb && !s.web.lava && s.inv.count(ItemIds.COBWEB) < stock;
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
        covered = false;
    }
}
