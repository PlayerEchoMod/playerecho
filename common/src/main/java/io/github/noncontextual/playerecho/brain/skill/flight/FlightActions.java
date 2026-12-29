package io.github.noncontextual.playerecho.brain.skill.flight;

import io.github.noncontextual.playerecho.brain.control.Fetch;
import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;

import io.github.noncontextual.playerecho.brain.skill.style.Displacement;

import java.util.List;

/** COMPOSE1227 */
public final class FlightActions {
    private static final int PACK = 1, SLOT = 2, WORN = 4, AIR = 8, OPEN = 16, ROCKET = 32, THRUST = 64;
    private enum Input { FETCH, USE, JUMP }
    private record Act(Input input, String item, int timeout) {}

    private static final Act FETCH = new Act(Input.FETCH, ItemIds.GLIDER, 120);
    private static final Act WEAR = new Act(Input.USE, ItemIds.GLIDER, 20);
    private static final Act LEAP = new Act(Input.JUMP, null, 20);
    private static final Act UNFOLD = new Act(Input.JUMP, null, 20);
    private static final Act BOOST = new Act(Input.USE, ItemIds.FLIGHT_ROCKET, 0);

    private static final List<ActionGraph.Edge<Act>> ACTIONS = List.of(
            new ActionGraph.Edge<>(FETCH, PACK, SLOT, 1),
            new ActionGraph.Edge<>(WEAR, SLOT, WORN, 1),
            new ActionGraph.Edge<>(LEAP, 0, AIR, 2),
            new ActionGraph.Edge<>(UNFOLD, WORN | AIR, OPEN, 1),
            new ActionGraph.Edge<>(BOOST, OPEN | ROCKET, THRUST, 1));

    private static final ActionGraph<Act> POWER = new ActionGraph<>(THRUST, ACTIONS);

    public enum Goal {
        ACCESS(SLOT), EQUIP(WORN), GLIDE(OPEN);
        private final ActionGraph<Act> graph;
        Goal(int desired) { graph = new ActionGraph<>(desired, ACTIONS); }
    }

    private static long facts(Snapshot s, boolean wearing, int glider, int rocket) {
        var m = s.mace;
        int facts = wearing ? WORN | SLOT : glider >= 0 ? SLOT : m.elytraInv >= 0 && m.emptySlot >= 0 ? PACK : 0;
        if (!s.self.onGround && !s.self.inWater) facts |= AIR;
        if (s.self.gliding) facts |= OPEN | AIR | WORN | SLOT;
        if (rocket >= 0) facts |= ROCKET;
        if (s.self.fireworkBoostLeft > 0) facts |= THRUST;
        return facts;
    }

    public static int ticks(Snapshot s, Goal goal) {
        long now = facts(s, s.mace.wearingElytra, s.mace.elytraHotbar, s.mace.firework);
        int steps = goal.graph.ticks(now);
        return goal == Goal.ACCESS ? steps : withRelease(s, now, steps);
    }

    // SHIELDFLIGHT1228
    private static int withRelease(Snapshot s, long now, int steps) {
        return steps > 0 && steps < Integer.MAX_VALUE && (now & (SLOT | WORN)) == SLOT && s.self.usingItem
                ? steps + 1 : steps;
    }

    public static int propulsionTicks(Snapshot s) {
        long now = facts(s, s.mace.wearingElytra, s.mace.elytraHotbar, s.mace.firework);
        int ticks = withRelease(s, now, POWER.ticks(now));
        return ticks > 0 && ticks < Integer.MAX_VALUE && s.self.usingItem && (now & OPEN) != 0 ? ticks + 1 : ticks;
    }

    public static Displacement.Launch estimate(SkillContext c, boolean power, boolean pack) {
        return estimate(c.snap, c.habit, power, pack);
    }

    public static Displacement.Launch estimate(Snapshot s, io.github.noncontextual.playerecho.brain.data.HabitView habit, boolean power, boolean pack) {
        var m = s.mace;
        boolean fetchWings = !s.self.gliding && !m.wearingElytra && m.elytraHotbar < 0
                && (m.elytraInv >= 0 && m.emptySlot >= 0 || pack && s.inv.where(ItemIds.GLIDER).pack());
        boolean fetchRocket = power && m.firework < 0 && pack && s.inv.where(ItemIds.FLIGHT_ROCKET).pack();
        int fetch = (fetchWings ? 1 : 0) + (fetchRocket ? 1 : 0);
        int wait = fetch == 0 ? 0 : fetch * Fetch.ticks(habit);
        long now = facts(s, m.wearingElytra, fetchWings ? 0 : m.elytraHotbar, fetchRocket ? 0 : m.firework);
        int equip = Goal.EQUIP.graph.ticks(now);
        int open = Goal.GLIDE.graph.ticks(now);
        if (open == Integer.MAX_VALUE) return null;
        if (wait == 0) {
            equip = withRelease(s, now, equip);
            open = withRelease(s, now, open);
        }
        int delay = open + wait;
        boolean rocket = power && (now & ROCKET) != 0 && !s.self.glideStalled && (now & THRUST) == 0;
        if (rocket) {
            if (s.self.usingItem) delay = Math.max(delay, 1);
            delay = Math.max(delay, s.self.cooldownTicks(ItemIds.ROCKET)) + POWER.ticks(now | OPEN);
        }
        return new Displacement.Launch(equip == 0 ? 0 : wait + equip, open + wait, delay, rocket);
    }

    static boolean boostReady(Snapshot s, int slot, boolean stack) {
        long now = facts(s, s.mace.wearingElytra, s.mace.elytraHotbar, slot);
        if (stack) now &= ~THRUST;
        return POWER.next(now) == BOOST && !s.self.glideStalled
                && s.handsFree() && s.self.cooldownTicks(ItemIds.ROCKET) == 0;
    }

    public enum Result { DONE, WAIT, JUMP, FAILED }
    private InvTxn fetch;
    private Act pending;
    private long since, clicked, jumped;

    public FlightActions() { reset(); }

    public void reset() {
        pending = null;
        since = Long.MIN_VALUE;
        fetch = null;
        clicked = jumped = Long.MIN_VALUE / 2;
    }

    public boolean observed() { return since != Long.MIN_VALUE; }
    public boolean preparing() { return !observed() || pending == FETCH || pending == WEAR; }
    public long lastJump() { return jumped; }

    public Result advance(IntentOwner owner, SkillContext c, IntentSink out, Goal goal) {
        var m = c.snap.mace;
        return advance(owner, c, out, goal, m.wearingElytra, m.elytraHotbar, true);
    }

    public Result advance(IntentOwner owner, SkillContext c, IntentSink out, Goal goal, boolean wearing, int slot, boolean aligned) {
        return advance(owner, c, out, goal, wearing, slot, aligned, Long.MAX_VALUE);
    }

    Result advance(IntentOwner owner, SkillContext c, IntentSink out, Goal goal, boolean wearing, int slot, boolean aligned, long deadline) {
        Snapshot s = c.snap;
        if (s.tick > deadline) return Result.FAILED;
        if (fetch != null) {
            if (fetch.result() == null) {
                if (s.tick - since > FETCH.timeout) return Result.FAILED;
                out.submit(UseAtom.release(owner).hotbar(fetch));
                return Result.WAIT;
            }
            fetch = null;
        }
        long now = facts(s, wearing, slot, s.mace.firework);
        var step = goal.graph.next(now);
        if (!observed() || step != pending) {
            pending = step;
            since = s.tick;
        }
        if (goal.graph.met(now)) return Result.DONE;
        if (step == null || deadline == Long.MAX_VALUE && s.tick - since > step.timeout) return Result.FAILED;
        switch (step.input) {
            case FETCH -> {
                if (s.descend.screenOpen) out.submit(UseAtom.release(owner).hotbar(InvOp.CLOSE));
                else if (!s.mace.inventoryBusy && s.inv.cursorEmpty) {
                    fetch = Fetch.of(s.mace.elytraInv, s.mace.emptySlot, Fetch.ticks(c.habit), step.item, null).txn();
                    out.submit(UseAtom.release(owner).hotbar(fetch));
                }
            }
            case USE -> equipWings(owner, s, out, slot);
            case JUMP -> {
                if (aligned && pressJump(s)) return Result.JUMP;
            }
        }
        return Result.WAIT;
    }

    public boolean pressJump(Snapshot s) {
        if (s.self.inWater || s.self.gliding || s.tick - jumped < 2) return false;
        jumped = s.tick;
        return true;
    }

    public void equipWings(IntentOwner owner, Snapshot s, IntentSink out, int slot) {
        equip(owner, s, out, slot, ItemIds.ELYTRA);
    }

    public void restoreChest(IntentOwner owner, Snapshot s, IntentSink out) {
        int slot = s.mace.chestHotbar;
        if (slot >= 0 && slot < s.inv.hotbarItems.length) equip(owner, s, out, slot, s.inv.hotbarItems[slot]);
    }

    private void equip(IntentOwner owner, Snapshot s, IntentSink out, int slot, String item) {
        if (slot < 0 || slot >= s.inv.hotbarItems.length || !s.handsFree()) return;
        if (s.self.usingItem) out.submit(UseAtom.release(owner));
        else if (s.tick - clicked >= 3 && (item == null || s.self.cooldownTicks(item) == 0)) {
            out.submit(UseAtom.click(owner).select(slot));
            clicked = s.tick;
        }
    }
}
