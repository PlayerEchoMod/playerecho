package io.github.noncontextual.playerecho.brain;

import io.github.noncontextual.playerecho.brain.core.AtomResult;
import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.InvOp;
import io.github.noncontextual.playerecho.brain.core.InvTxn;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.skill.Skill;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * hotbar_v2 §1 §2 统一前奏：技能报的招式物品（Skill.moveItem）只在背包主区时，Brain 先以这个技能的名义交一笔取物（Fetch），这一 tick 不跑技能；
 * 取完（物品在快捷栏）技能照常跑；没做成下一 tick 换格重试，连续没做成才退避 FETCH_RETRY tick
 */
class BrainPreludeTest {
    static final String PEARL = "minecraft:ender_pearl";

    /** 要扔珍珠的技能：珍珠只在背包主区时报它 */
    static final class Thrower implements Skill {
        int ticks, suspends;
        boolean open = true;
        public boolean executionOpen() { return open; }
        public void suspend(SkillRun r, SkillContext c) { suspends++; }

        public String id() { return "thrower"; }
        public boolean ready(SkillContext c) { return c.snap.inv.has(PEARL); }
        public SkillRun start(SkillContext c) { throw new UnsupportedOperationException(); }
        public Status tick(SkillRun r, SkillContext c, IntentSink out) { ticks++; return Status.RUNNING; }
        public String moveItem(SkillContext c) { return io.github.noncontextual.playerecho.brain.control.Fetch.need(c.snap, PEARL); }
    }

    static final class Host implements BrainHost {
        final List<Mount> mounts = new ArrayList<>();
        final List<Intent> granted = new ArrayList<>();
        /** 珍珠在哪：≥ 9 背包主区，0–8 快捷栏 */
        int pearlAt = 20;
        Intent reflex;


        public String name() { return "prelude"; }
        public Prep prepare() { return Prep.DECIDE; }
        public void fail(RuntimeException ex) { throw ex; }
        public List<Mount> skills() { return mounts; }

        public void snapshot(Snapshot s, long tick) {
            s.tick = tick;
            s.self.hp = 20;
            s.self.onGround = true;
            String[] hot = {"SWORD", "AXE", "APPLE", "TOTEM", "BLOCKS", null, "TOOL", null, "FOOD"};
            java.util.Arrays.fill(s.inv.mainKinds, null);
            System.arraycopy(hot, 0, s.inv.mainKinds, 0, 9);
            s.mace.emptySlot = 5;
            s.inv.selected = 0;
            if (reflex != null) {
                s.ceremony.main = io.github.noncontextual.playerecho.brain.core.Ceremony.Hold.SWORD;
                s.ceremony.pinMask = 1;
            }
            s.inv.slots.clear();
            s.inv.packSlots.clear();
            s.inv.mainKinds[pearlAt] = "PEARL";
            if (pearlAt >= 9) s.inv.packSlots.put(PEARL, pearlAt);
            else s.inv.slots.put(PEARL, pearlAt);
        }

        public io.github.noncontextual.playerecho.brain.core.SituationLayer.Thresholds thresholds() {
            return new io.github.noncontextual.playerecho.brain.core.SituationLayer.Thresholds(6, 14, 8, 14, 4, 3.0,
                    new io.github.noncontextual.playerecho.brain.core.SituationLayer.Geometry(20, 22, 0.5, 1.5, 1.5));
        }

        public void flush(IntentSink out) { if (reflex != null) out.submit(reflex); }
        public void write(List<Intent> g) { granted.clear(); granted.addAll(g); }
        public boolean far() { return false; }
        public void backfill() {}
    }

    final Thrower skill = new Thrower();
    final Host host = new Host();
    final Brain brain;

    BrainPreludeTest() {
        host.mounts.add(new BrainHost.Mount(skill, Band.MAIN, null, null, Rng.seeded(1)));
        brain = new Brain(host);
    }

    private InvTxn fetchGranted() {
        for (Intent it : host.granted) if (it.owner() instanceof SkillRun && it.get(Channel.HOTBAR) instanceof InvTxn t) return t;
        return null;
    }

    @Test void aMoveItemInThePackIsFetchedInTheSkillsNameAndTheSkillWaits() {
        brain.tick(1, new long[5], false);
        assertEquals(0, skill.ticks, "the skill does not run while its item is being fetched");
        InvTxn t = fetchGranted();
        assertNotNull(t, "a fetch transaction is granted");
        assertEquals(List.of(InvOp.swapPlayer(20, 5)), t.clicks(), "pack slot 20 to the first empty hotbar slot (LoadoutPlan.target)");
        assertEquals(1, t.ticks(), "inv.fetchTicks default");
        for (Intent it : host.granted) if (it.get(Channel.HOTBAR) == t)
            assertTrue(it.owner() instanceof SkillRun r && r.skill == skill, "the fetch is the skill's own intent (its continuation, not another skill)");
        brain.tick(2, new long[5], false);
        assertSame(t, fetchGranted(), "the same transaction object is resubmitted until it ends");
        assertEquals(0, skill.ticks);
    }

    @Test void frozenThenDeniedFetchYieldsAndResumes() {
        boolean[] gate = {true};
        host.mounts.set(0, host.mounts.getFirst().gated(() -> gate[0]));
        brain.replace(host);
        skill.open = false;
        brain.tick(1, new long[5], false);
        assertNull(fetchGranted());
        assertEquals(0, skill.ticks);
        skill.open = true;
        var reflexRun = new SkillRun(skill, null, Band.REFLEX, 10, 2, null);
        host.reflex = Intent.of(reflexRun).put(Channel.MOUSE_R, io.github.noncontextual.playerecho.brain.core.Button.HOLD);
        for (int tick = 2; tick < 2 + BrainFetch.FETCH_FAILS; tick++) {
            brain.tick(tick, new long[5], false);
            assertNull(fetchGranted());
        }
        host.reflex = null;
        brain.tick(2 + BrainFetch.FETCH_FAILS, new long[5], false);
        assertEquals(1, skill.ticks);
        gate[0] = false;
        brain.tick(6, new long[5], false);
        brain.tick(7, new long[5], false);
        assertEquals(1, skill.suspends);
        gate[0] = true;
        brain.tick(7 + BrainFetch.FETCH_RETRY, new long[5], false);
        assertNotNull(fetchGranted());
    }

    @Test void aCompletelyStrippedReflexAllowsANewFetchOnTheNextTick() {
        host.pearlAt = 5;
        var reflexRun = new SkillRun(skill, null, Band.REFLEX, 10, 1, null);
        host.reflex = Intent.of(reflexRun).put(Channel.HOTBAR, new io.github.noncontextual.playerecho.brain.core.HotbarSlot(3));
        brain.tick(1, new long[5], false);
        boolean emptyGrant = host.granted.contains(host.reflex);
        host.reflex = null;
        host.pearlAt = 20;
        brain.tick(2, new long[5], false);
        assertAll(() -> assertFalse(emptyGrant, "pin removed the reflex's only channel"),
                () -> assertNotNull(fetchGranted(), "a stripped reflex must not delay a new pack-to-hotbar Fetch"));
    }

    @Test void onceTheItemIsOnTheHotbarTheSkillRuns() {
        brain.tick(1, new long[5], false);
        fetchGranted().finish(AtomResult.DONE);
        host.pearlAt = 5;
        brain.tick(2, new long[5], false);
        assertEquals(1, skill.ticks);
        assertNull(fetchGranted());
    }

    /** hotbar_lru_1207 §2 #3：没做成下一 tick 就换格重试；连续 FETCH_FAILS 次没做成才退避 FETCH_RETRY tick，期间技能照常跑 */
    @Test void aFailedFetchRetriesAtOnceAndBacksOffOnlyAfterRepeatedFailures() {
        brain.tick(1, new long[5], false);
        fetchGranted().finish(AtomResult.premiseLost("busy"));
        brain.tick(2, new long[5], false);
        InvTxn second = fetchGranted();
        assertNotNull(second, "one failure: the prelude retries on the next tick");
        assertEquals(0, skill.ticks);
        second.finish(AtomResult.premiseLost("busy"));
        brain.tick(3, new long[5], false);
        assertNull(fetchGranted(), "two failures in a row: back off");
        assertTrue(host.granted.stream().noneMatch(it -> it.get(Channel.HOTBAR) instanceof InvTxn), "tidying waits too");
        assertEquals(1, skill.ticks, "and the skill runs on its own meanwhile");
        brain.tick(3 + BrainFetch.FETCH_RETRY, new long[5], false);
        assertNotNull(fetchGranted(), "then the prelude tries again");
    }

    /**
     * TODO 4zal（11-07 实机 Wraith）：重试先避开上一笔没换成的那一格，别的格都不能放时才再用它；没做成的那一笔交给 [fetch] 调试钩子（技能、选择器、格、原因）
     */
    @Test void aRetryAfterAFailedFetchTriesAnotherSlotAndTheFailureIsReported() {
        List<String> seen = new ArrayList<>();
        BrainFetch.fetchLog = (h, line) -> seen.add(line);
        try {
            brain.tick(1, new long[5], false);
            InvTxn first = fetchGranted();
            assertEquals(List.of(InvOp.swapPlayer(20, 5)), first.clicks());
            first.finish(AtomResult.premiseLost("busy"));
            assertTrue(seen.contains("thrower " + PEARL + " 20->5 issued selected=0 avoid=-1"), seen.toString());
            assertTrue(seen.contains("thrower " + PEARL + " 20->5 granted"), seen.toString());
            seen.clear();
            brain.tick(2, new long[5], false);
            assertTrue(seen.get(0).startsWith("thrower " + PEARL + " 20->5 "), seen.get(0));
            assertTrue(seen.get(0).contains("busy"), seen.get(0));
            assertEquals(List.of(InvOp.swapPlayer(20, 7)), fetchGranted().clicks(), "slot 5 failed last time: the next empty slot 7, on the next tick");
            fetchGranted().finish(AtomResult.DONE);
            host.pearlAt = 7;
            brain.tick(3, new long[5], false);
            assertEquals(1, skill.ticks, "landed: the skill runs");
        } finally {
            BrainFetch.fetchLog = null;
        }
    }
}
