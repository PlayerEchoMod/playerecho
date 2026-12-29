package io.github.noncontextual.playerecho.brain;

import io.github.noncontextual.playerecho.brain.core.AtomResult;
import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.Ceremony;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.InvOp;
import io.github.noncontextual.playerecho.brain.core.InvTxn;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.SituationLayer;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.skill.Skill;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;

/** design/item_categories.md §10：手空着就把高分的换上来，站住亏的多时不换 */
class HotbarTidyTest {
    /** 说自己要用某样东西、值多少血，别的不做 */
    private static final class Wants implements Skill {
        String item;
        double hp;

        public String id() { return "wants"; }
        public boolean ready(SkillContext c) { return true; }
        public SkillRun start(SkillContext c) { throw new UnsupportedOperationException(); }
        public Status tick(SkillRun r, SkillContext c, IntentSink out) { return Status.RUNNING; }
        public String moveItem(SkillContext c) { return item; }
        public double value(SkillContext c) { return hp; }
    }

    private static final class Host implements BrainHost {
        final List<Mount> mounts = new ArrayList<>();
        final List<Intent> granted = new ArrayList<>();
        final String[] kinds = new String[36];
        Consumer<Snapshot> scene = s -> {};

        public String name() { return "tidy"; }
        public Prep prepare() { return Prep.DECIDE; }
        public void fail(RuntimeException ex) { throw ex; }
        public List<Mount> skills() { return mounts; }

        public void snapshot(Snapshot s, long tick) {
            s.tick = tick;
            s.self.hp = 20;
            s.self.onGround = true;
            System.arraycopy(kinds, 0, s.inv.mainKinds, 0, 36);
            s.inv.slots.clear();
            s.inv.packSlots.clear();
            for (int i = 0; i < 36; i++) if (kinds[i] != null) (i < 9 ? s.inv.slots : s.inv.packSlots).putIfAbsent(kinds[i], i);
            s.mace.emptySlot = -1;
            for (int h = 8; h >= 0; h--) if (kinds[h] == null) s.mace.emptySlot = h;
            scene.accept(s);
        }

        public SituationLayer.Thresholds thresholds() {
            return new SituationLayer.Thresholds(6, 14, 8, 14, 4, 3.0, new SituationLayer.Geometry(20, 22, 0.5, 1.5, 1.5));
        }

        public void flush(IntentSink out) {}
        public void write(List<Intent> g) { granted.clear(); granted.addAll(g); }
        public boolean far() { return false; }
        public void backfill() {}
    }

    private final Wants skill = new Wants();
    private final Host host = new Host();
    private final Brain brain;
    private long tick;

    HotbarTidyTest() {
        host.mounts.add(new BrainHost.Mount(skill, Band.MAIN, null, null, Rng.seeded(1)));
        brain = new Brain(host);
        String[] hot = {"SWORD", "MACE", "APPLE", "TOTEM", "BLOCKS", "PEARL", "POTION", "AXE", "FOOD"};
        System.arraycopy(hot, 0, host.kinds, 0, 9);
    }

    /** 跑 n tick，做成授予的每一笔；返回换了哪些 */
    private List<InvOp> run(int n) {
        List<InvOp> ops = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            brain.tick(++tick, new long[5], false);
            for (Intent it : host.granted) if (it.get(Channel.HOTBAR) instanceof InvTxn t && !t.finished()) {
                InvOp op = t.clicks().getFirst();
                ops.add(op);
                String old = host.kinds[op.argument()];
                host.kinds[op.argument()] = host.kinds[op.slot()];
                host.kinds[op.slot()] = old;
                t.finish(AtomResult.DONE);
            }
        }
        return ops;
    }

    @Test void emptySlotsFillThemselves() {
        host.kinds[3] = host.kinds[7] = null;
        host.kinds[20] = "TOTEM";
        host.kinds[21] = "COBWEB";
        assertEquals(List.of(InvOp.swapPlayer(20, 3), InvOp.swapPlayer(21, 7)), run(5));
        assertTrue(run(200).isEmpty(), "and then nothing moves");
    }

    @Test void theItemAMoveWantsReplacesTheLowestOne() {
        host.kinds[20] = "SHIELD";
        assertTrue(run(30).isEmpty(), "nobody wants the shield");
        skill.item = "SHIELD";
        skill.hp = 12;
        assertEquals(List.of(InvOp.swapPlayer(20, 8)), run(12), "the food goes");
        skill.item = null;
        assertTrue(run(100).isEmpty(), "it does not go straight back");
    }

    @Test void standingStillNextToAnEnemyCostsMoreThanTheSwapGives() {
        host.kinds[3] = null;
        host.kinds[20] = "TOTEM";
        var foe = new Snapshot.EnemyView();
        foe.visible = true;
        foe.mainHandClass = "sword";
        host.scene = s -> {
            foe.pos = s.self.pos.add(new io.github.noncontextual.playerecho.brain.core.Vec3(2, 0, 0));
            foe.dist = 2;
            foe.inReach = true;
            foe.feltHit = 12;
            s.targets.clear();
            s.targets.add(foe);
        };
        assertTrue(run(30).isEmpty());
        host.scene = s -> s.targets.clear();
        assertEquals(1, run(12).size());
    }

    @Test void anotherInventoryTransactionGoesFirst() {
        host.kinds[3] = null;
        host.kinds[20] = "TOTEM";
        host.scene = s -> s.mace.inventoryBusy = true;
        assertTrue(run(30).isEmpty());
        host.scene = s -> s.mace.inventoryBusy = false;
        assertEquals(1, run(12).size());
    }

    @Test void aHandThePostureKeepsEmptyIsNotFilled() {
        host.kinds[0] = null;
        host.kinds[20] = "SWORD";
        host.scene = s -> {
            s.inv.selected = 0;
            s.ceremony.main = Ceremony.Hold.EMPTY;
            s.ceremony.mainEmpty = true;
            s.ceremony.emptyPack = 14;
        };
        for (InvOp op : run(100)) assertNotEquals(0, op.argument());
        assertNull(host.kinds[0]);
    }
}
