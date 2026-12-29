package io.github.noncontextual.playerecho.brain.skill.sustain;

import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.PickupRequests;
import io.github.noncontextual.playerecho.brain.skill.*;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** SA1210（docs/design/supply_awareness_1210.md）：开箱腾格先存进容器、一趟最多丢一次、隐身药刚需、末影箱留不留、现成箱子按代价、缺货先捡地上的、存放一趟 */
class SupplyAwarenessTest {
    final Snapshot snap = new Snapshot();
    final ShulkerRestock skill = new ShulkerRestock(() -> true, 24, 400);
    final SkillRun run = new SkillRun(skill, null, Band.COMMAND, 0, 0, Situation.IDLE);
    final PickupRequests.Params prm = PickupRequests.Params.of(ContentRegistry.get().skill("pickupNeeded").json);

    SupplyAwarenessTest() {
        snap.self.onGround = true; snap.restock.allowed = snap.restock.near = true;
        snap.restock.sources = List.of(new Snapshot.RestockView.Source(9, 2, ShulkerRestock.ENDER_POTION));
        snap.restock.candidate = new Vec3(1, 0, 0); snap.restock.supportAim = new Vec3(1.5, 0, .5); snap.restock.boxAim = new Vec3(1.5, .5, .5);
        snap.restock.sourceValid = true;
        snap.self.eye = new Vec3(0, 1.62, 0);
        snap.primary = "shulkerRestock";
    }

    List<Intent> tick() {
        var out = new ArrayList<Intent>();
        skill.tick(run, new SkillContext(snap, null, null, null, null, null), out::add);
        snap.tick += 4;
        return out;
    }

    static InvTxn txn(List<Intent> intents) {
        return intents.stream().map(i -> i.get(Channel.HOTBAR)).filter(v -> v instanceof InvTxn).map(v -> (InvTxn) v).findFirst().orElse(null);
    }

    /** 背包 36 格全是图腾，slot 20 一件不值钱的杂物（ItemValue 边际损失最低） */
    void fullPack() {
        for (int i = 0; i < 36; i++) { snap.inv.mainKinds[i] = "TOTEM"; snap.inv.mainCounts[i] = 1; }
        snap.inv.mainKinds[20] = "OTHER"; snap.inv.mainCounts[20] = 1;
    }

    /** 放下自己的末影箱，停在开箱前 */
    void placed() {
        var fetch = txn(tick()); fetch.finish(AtomResult.DONE); snap.restock.boxReady = true;
        tick(); snap.restock.ownedBox = true; snap.restock.boxReady = false; snap.restock.canTouch = true; snap.restock.ender = true;
    }

    @Test void fullPackStoresTheCheapestStackInTheOpenedContainerInsteadOfDropping() {
        placed(); fullPack(); snap.restock.containerRoom = 4;
        var open = tick(); var t = txn(open);
        assertNotNull(t, "opens at once: nothing is thrown on the ground");
        assertEquals(List.of(InvOp.depositToContainer(20), InvOp.takeShulkerResource(ShulkerRestock.ENDER_POTION)), t.clicks());
        assertTrue(open.stream().noneMatch(i -> i.get(Channel.HOTBAR) instanceof DropKey));
    }

    @Test void fullContainerThrowsOnceAwayFromTheChestAndARepickedPackSkipsTakingInsteadOfLooping() {
        placed(); fullPack(); snap.restock.containerRoom = 0;
        var turn = tick();
        Vec3 aim = turn.stream().map(i -> i.get(Channel.LOOK)).filter(v -> v instanceof Aim).map(v -> ((Aim) v).at()).findFirst().orElse(null);
        assertNotNull(aim, "turns before throwing");
        assertTrue(aim.x() < 0, "faces away from the chest at +x, got " + aim);
        assertTrue(aim.y() >= snap.self.eye.y(), "level or slightly up so the stack lands out of pickup reach");
        List<Intent> press = null;
        for (int k = 0; k < 6 && press == null; k++) { var out = tick(); if (out.stream().anyMatch(i -> i.get(Channel.HOTBAR) instanceof InvTxn)) press = out; }
        assertNotNull(press, "the main-pack stack goes out with one inventory throw");
        txn(press).finish(AtomResult.DONE);
        snap.inv.mainKinds[20] = null; snap.inv.mainCounts[20] = 0;
        var it = new Snapshot.ItemView(); it.id = 77; it.kind = "OTHER"; it.pos = new Vec3(-3, 0, 0); snap.items.add(it);
        var open = txn(tick()); if (open == null) open = txn(tick());
        assertNotNull(open, "room made: opens");
        open.finish(AtomResult.failed("noMenu"));
        fullPack(); snap.items.clear();
        tick();
        assertEquals(8, skill.phase(), "picked back up and still full: no second throw, the chest is mined back (BREAK)");
    }

    /** SA1210 §9：长效隐身喷溅是单独的种类，边际值按兵走（续隐身 = invisValue / invisKeep）；腾格按 ItemValue 边际损失挑，不是单点护格 */
    @Test void longInvisibilityValueFollowsTheUnitNotAHardcodedGuard() {
        Snapshot s = new Snapshot();
        for (int i = 0; i < 36; i++) { s.inv.mainKinds[i] = "TOTEM"; s.inv.mainCounts[i] = 1; }
        for (int i = 9; i < 21; i++) { s.inv.mainKinds[i] = "INVIS_POTION"; s.inv.mainCounts[i] = 1; }
        int plain = prm.dropFor(s, "BOX");
        assertTrue(plain >= 9 && plain < 21, "a unit that never renews invisibility drops a 12th potion (worth less than its 24th totem)");
        s.inv.invisValue = 15; s.inv.invisKeep = 6;
        assertTrue(ItemValue.marginal("INVIS_POTION", 11, s.inv) > ItemValue.marginal("TOTEM", 23, s.inv));
        int renew = prm.dropFor(s, "BOX");
        assertTrue(renew >= 0 && !"INVIS_POTION".equals(s.inv.mainKinds[renew]), "a renewing unit drops a totem instead, got slot " + renew);
        assertFalse(prm.essentialSlot(s, 9, "INVIS_POTION"), "12 held, keep 6: one more may be stored");
        for (int i = 9; i < 15; i++) { s.inv.mainKinds[i] = "TOTEM"; }
        assertTrue(prm.essentialSlot(s, 15, "INVIS_POTION"), "6 held: each one is kept");
        assertFalse(prm.needed(new Snapshot(), "INVIS_POTION"), "a unit that does not renew never counts as short of them");
        Snapshot wraith = new Snapshot(); wraith.inv.invisValue = 15; wraith.inv.invisKeep = 6;
        assertTrue(prm.needed(wraith, "INVIS_POTION"));
        assertEquals(ItemValue.marginal("potion", 3), ItemValue.marginal("INVIS_POTION", 3), 1e-9, "the two-argument call keeps the old POTION curve");
    }

    @Test void ownEnderChestIsLeftForNearbyAlliesAndMinedBackWhenAlone() {
        snap.mace.allies().clear();
        snap.inv.mainKinds[4] = "ENDER_CHEST"; snap.inv.mainCounts[4] = 15;
        assertTrue(skill.leaveWorth(snap, null) < 0, "alone, no fight: mined back");
        snap.mace.allies().add(new Vec3(3, 0, 3)); snap.mace.allies().add(new Vec3(-5, 0, 2));
        assertTrue(skill.leaveWorth(snap, null) > 0, "two allies around and 15 chests left: left for them");
        snap.inv.mainCounts[4] = 0;
        assertTrue(skill.leaveWorth(snap, null) < 0, "the last chest is worth more than two allies' use");

        placed(); snap.inv.mainCounts[4] = 15;
        var t = txn(tick()); assertNotNull(t);
        t.finish(AtomResult.DONE);
        assertEquals(Status.SUCCESS, skill.tick(run, new SkillContext(snap, null, null, null, null, null), i -> {}));
        assertFalse(skill.working(), "no BREAK: the trip ends with the chest in place");
        var gave = skill.takeAbandon();
        assertNotNull(gave); assertEquals(ShulkerRestock.LEFT, gave.reason());
    }

    @Test void existingChestVersusOwnTripIsACostComparisonWhoseDefaultsKeepTheOwnersSixteenAndSix() {
        snap.restock.mapSite = new Vec3(16, 0, 0); snap.restock.mapResource = 4; snap.restock.mapDistance = 16;
        assertTrue(skill.mapReady(snap, null));
        snap.restock.mapDistance = 16.5; assertFalse(skill.mapReady(snap, null));
        var far = new Snapshot.EnemyView(); far.dist = 30; snap.targets.add(far);
        snap.restock.mapDistance = 6; assertTrue(skill.mapReady(snap, null), "in combat up to about 6 blocks");
        snap.restock.mapDistance = 7; assertFalse(skill.mapReady(snap, null));
        assertTrue(ShulkerRestock.walkCost(10, false, null) < ShulkerRestock.walkCost(10, true, null));
    }

    @Test void identicalPayloadPrefersTheSlotWithoutAnInventoryTransfer() {
        var pack = new Snapshot.RestockView.Source(9, 2, 4);
        var bar = new Snapshot.RestockView.Source(3, 3, 4);
        snap.restock.sources = List.of(pack, bar);
        assertSame(bar, SupplyPlan.carried(snap));
        snap.restock.sources = List.of(bar, pack);
        assertSame(bar, SupplyPlan.carried(snap));
    }

    @Test void aNeededItemLyingCloseIsPickedUpBeforeAChestTripIsStarted() {
        snap.restock.sources = List.of(new Snapshot.RestockView.Source(9, 2, 4));
        var pearl = new Snapshot.ItemView(); pearl.id = 5; pearl.kind = "PEARL"; pearl.count = 4; pearl.room = 16; pearl.pos = new Vec3(3, 0, 0);
        snap.items.add(pearl);
        var c = new SkillContext(snap, null, null, null, null, null);
        assertFalse(skill.feasible(c), "pearls 3 blocks away: cheaper than a chest trip");
        pearl.pos = new Vec3(30, 0, 0);
        assertTrue(skill.feasible(c), "30 blocks away: the chest is cheaper");
        pearl.pos = new Vec3(3, 0, 0);
        for (int i = 0; i < 2; i++) { snap.inv.mainKinds[i] = "PEARL"; snap.inv.mainCounts[i] = 16; }
        assertTrue(skill.feasible(c), "pearls on the ground that PickupNeeded would not take do not block the trip");
    }

    @Test void stashTripOnlyStoresTheHostsDeposits() {
        snap.restock.sources = List.of(new Snapshot.RestockView.Source(9, 2, ShulkerRestock.STASH));
        placed(); snap.restock.deposits = List.of(12, 14); snap.restock.takes = List.of(InvOp.takeShulkerResource(4));
        fullPack();
        var t = txn(tick());
        assertNotNull(t, "a stash trip never throws anything to make room");
        assertEquals(List.of(InvOp.depositToContainer(12), InvOp.depositToContainer(14)), t.clicks());
    }

    @Test void boxesHoldingWhatIsMissingAreWantedAndStashPickupsWaitForQuiet() {
        Snapshot s = new Snapshot();
        var box = new Snapshot.ItemView(); box.kind = "BOX"; box.contents = Set.of("POTION"); box.pos = new Vec3(2, 0, 0);
        var invis = new Snapshot.ItemView(); invis.kind = "BOX"; invis.contents = Set.of("INVIS_POTION"); invis.pos = box.pos;
        assertFalse(prm.neededItem(s, invis), "a box of invisibility is not wanted by a unit that does not renew it");
        s.inv.invisValue = 15; s.inv.invisKeep = 6;
        assertTrue(prm.neededItem(s, invis), "and is wanted by one that does (12-10 replay: 28 such boxes left on the ground)");
        s.inv.invisValue = 0; s.inv.invisKeep = 0;
        assertTrue(prm.neededItem(s, box), "a box with potions in it is wanted by a unit without potions");
        box.contents = Set.of("OTHER");
        assertFalse(prm.neededItem(s, box));
        for (int i = 0; i < 2; i++) { s.inv.mainKinds[i] = "PEARL"; s.inv.mainCounts[i] = 16; }
        var pearl = new Snapshot.ItemView(); pearl.kind = "PEARL"; pearl.count = 16; pearl.pos = new Vec3(2, 0, 0);
        assertFalse(prm.needed(s, "PEARL"), "32 pearls: not short");
        assertFalse(prm.stashable(s, pearl), "cannot store anywhere");
        s.restock.stashable = true;
        assertTrue(prm.stashable(s, pearl));
        s.items.add(pearl);
        assertTrue(prm.wantedNearby(s, false), "quiet: worth picking up to store");
        assertFalse(prm.wantedNearby(s, true), "busy (moving on orders or fighting): not now");
    }
}
