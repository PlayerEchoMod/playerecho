package io.github.noncontextual.playerecho.brain;

import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Need;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.SituationLayer;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.skill.escape.WebEscape;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * design/web_play.md §1.7：离网后 Brain 不再调 WebEscape.tick（打的需要下它不维持），这次被困的排除要在 skipped 里清掉，
 * 下一次被困从头选。走 Brain 调度，不直接调 tick
 */
class WebEscapeBrainTest {
    private static final SituationLayer.Thresholds TH = new SituationLayer.Thresholds(6, 14, 8, 14, 4, 3.0,
            new SituationLayer.Geometry(20, 22, 0.5, 1.5, 1.5));

    private static final class Host implements BrainHost {
        final List<Mount> mounts = new ArrayList<>();
        Vec3 web;

        public String name() { return "web-escape"; }
        public Prep prepare() { return Prep.DECIDE; }
        public void fail(RuntimeException ex) { throw ex; }
        public List<Mount> skills() { return mounts; }

        public void snapshot(Snapshot s, long tick) {
            s.tick = tick;
            s.self.pos = new Vec3(0.5, 0, 0.5);
            s.self.eye = new Vec3(0.5, 1.62, 0.5);
            s.self.hp = s.self.maxHp = 20;
            s.self.onGround = true;
            s.inv.selected = 0;
            s.inv.hotbarItems[0] = "minecraft:diamond_sword";
            s.inv.slots.put("minecraft:diamond_sword", 0);
            s.inv.slots.put("#sword", 0);
            s.inv.counts.put("minecraft:diamond_sword", 1);
            s.inv.heldDamage = s.inv.bestMeleeDmg = 7;
            s.inv.bestMeleeCd = 12.5f;
            s.web.trapped = web != null;
            s.web.cutCell = web;
            s.web.cutTicks = web != null ? 9 : 0;
            s.web.waterCell = s.web.waterAim = null;
            s.targets.clear();
            Snapshot.EnemyView t = new Snapshot.EnemyView();
            t.id = 1;
            t.visible = true;
            t.pos = new Vec3(6.5, 0, 0.5);
            t.eye = new Vec3(6.5, 1.62, 0.5);
            t.dist = 6;
            t.mainHandClass = "sword";
            s.targets.add(t);
        }

        public SituationLayer.Thresholds thresholds() { return TH; }
        public void flush(IntentSink out) {}
        public void write(List<Intent> g) {}
        public boolean far() { return false; }
        public void backfill() {}
    }

    @Test
    void leavingTheWebUnderFightClearsTheExclusions() {
        Host host = new Host();
        boolean[] cutting = {false};
        WebEscape skill = new WebEscape(o -> cutting[0], () -> false, null,
                WebEscape.Params.of(ContentRegistry.get().skill("webEscape").json), null);
        host.mounts.add(new BrainHost.Mount(skill, Band.ESCAPE, null, null, Rng.seeded(1)).as(SkillLayout.R_UNTRAP));
        host.mounts.add(new BrainHost.Mount(new BrainSelectTest.F("melee", Need.FIGHT), Band.MAIN, null, null, Rng.seeded(1)).as(SkillLayout.R_FIGHT));
        Brain b = new Brain(host);
        long t = 1;
        host.web = new Vec3(0, 1, 0);
        for (; t <= 10; t++) b.tick(t, new long[6], false);
        assertEquals(1, skill.chosen[0]);
        assertEquals(1, skill.failed[0], "the cut stopped: CUT excluded for this trap");
        host.web = null;
        boolean fought = false;
        for (; t <= 40; t++) {
            b.tick(t, new long[6], false);
            fought |= b.snap.need == Need.FIGHT;
        }
        assertTrue(fought, "out of the web the need is FIGHT, so WebEscape is skipped");
        host.web = new Vec3(3, 1, 0);
        cutting[0] = true;
        for (; t <= 50; t++) b.tick(t, new long[6], false);
        assertEquals(2, skill.chosen[0], "a new trap chooses again instead of carrying the old exclusion");
    }
}
