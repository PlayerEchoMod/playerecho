package io.github.noncontextual.playerecho.brain.skill.web;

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
    private long since, last;
    private int home = -1;

    public WaterPickup(PlaceProbe probe, int patience) {
        this.patience = patience;
        this.probe = probe;
    }

    public boolean tick(SkillRun run, Snapshot s, IntentSink out) {
        if (s.tick != last + 1) {
            source = null;
            home = -1;
        }
        if (s.need != Need.IDLE || s.idle.lookOnly || s.idle.greetingSelected || s.ceremony.stealth
                || s.targetFacts.id() >= 0 || s.self.vehicle || s.self.usingItem
                || s.web.trapped || !(s.self.onGround || s.self.inWater) || s.inv.slotLock != 0) return false;
        last = s.tick;
        if (source != null && (s.tick - since >= patience || !probe.placeAllowed())) source = null;
        if ((source == null && home >= 0) || !WebPlacer.canDrain(s) || s.inv.has(ItemIds.WATER_BUCKET)) {
            source = null;
            int slot = home;
            home = -1;
            if (slot < 0 || slot == s.inv.selected) return false;
            out.submit(Intent.of(run).put(Channel.HOTBAR, new HotbarSlot(slot)));
            return true;
        }
        if (source == null) {
            source = probe.nearbyWater();
            if (source == null) return false;
            home = s.inv.selected;
            since = s.tick;
        }
        boolean click = s.inv.selected == s.inv.slotOf(ItemIds.BUCKET) && !s.self.crosshairInteractive && probe.drainsNow(source);
        if (WebPlacer.drain(s, run, source, click, out)) source = null;
        return true;
    }
}
