package io.github.noncontextual.playerecho.brain.skill.web;

import io.github.noncontextual.playerecho.brain.control.BucketUse;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.HotbarSlot;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Need;
import io.github.noncontextual.playerecho.brain.core.PlaceProbe;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;

// roster_sustain_1223
public final class WaterPickup {
    private final PlaceProbe probe;
    private final int patience;
    private Vec3 source;
    private BucketUse.Scoop scoop;
    private long since, last;
    private int home = -1;

    public WaterPickup(PlaceProbe probe, int patience) {
        this.patience = patience;
        this.probe = probe;
    }

    enum Result { ACTIVE, FILLED, STOPPED }

    boolean active() { return source != null; }

    void cancel() {
        source = null;
        scoop = null;
    }

    boolean available(Snapshot s) {
        return s.inv.slotOf(ItemIds.BUCKET) >= 0 && probe.placeAllowed();
    }

    void begin(SkillRun run, Snapshot s, IntentSink out, Vec3 water) {
        source = water;
        since = s.tick;
        scoop = new BucketUse.Scoop(patience);
        out.submit(scoop.aim(s, run, source, false));
    }

    Result advance(SkillRun run, Snapshot s, IntentSink out, boolean wanted) {
        boolean filled = scoop.received(s, run);
        if (filled || !wanted || s.tick - since >= patience || !available(s)) {
            cancel();
            return filled ? Result.FILLED : Result.STOPPED;
        }
        out.submit(scoop.aim(s, run, source, probe));
        return Result.ACTIVE;
    }

    public boolean tick(SkillRun run, Snapshot s, IntentSink out) {
        if (s.tick != last + 1) {
            cancel();
            home = -1;
        }
        if (s.need != Need.IDLE || s.idle.lookOnly || s.idle.greetingSelected || s.ceremony.stealth
                || s.targetFacts.id() >= 0 || s.self.vehicle || s.self.usingItem
                || s.web.trapped || !(s.self.onGround || s.self.inWater) || s.inv.slotLock != 0) return false;
        last = s.tick;
        boolean wanted = !s.inv.has(ItemIds.WATER_BUCKET);
        if (active() && advance(run, s, out, wanted) == Result.ACTIVE) return true;
        if (home >= 0) {
            int slot = home;
            home = -1;
            if (slot == s.inv.selected) return false;
            out.submit(Intent.of(run).put(Channel.HOTBAR, new HotbarSlot(slot)));
            return true;
        }
        if (!wanted || !available(s)) return false;
        Vec3 nearby = probe.nearbyWater();
        if (nearby == null) return false;
        home = s.inv.selected;
        begin(run, s, out, nearby);
        return true;
    }
}
