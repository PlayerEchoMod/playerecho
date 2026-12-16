package io.github.noncontextual.playerecho.brain.control;

import io.github.noncontextual.playerecho.brain.core.AtomResult;
import io.github.noncontextual.playerecho.brain.core.DropKey;
import io.github.noncontextual.playerecho.brain.core.InvOp;
import io.github.noncontextual.playerecho.brain.core.InvTxn;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** drop / pickup 原子（first_principles_1104 S3-2 D6，atoms_framework §2）：前提 / 效果确认 / 失败 */
class DropPickupAtomTest {
    static Snapshot s(long tick) {
        Snapshot s = new Snapshot();
        s.tick = tick;
        s.self.pos = Vec3.ZERO;
        s.self.eye = new Vec3(0, 1.62, 0);
        s.self.onGround = true;
        return s;
    }

    static Snapshot.ItemView item(int id, String kind, Vec3 at, int count, int room) {
        Snapshot.ItemView v = new Snapshot.ItemView();
        v.id = id;
        v.kind = kind;
        v.pos = at;
        v.count = count;
        v.room = room;
        return v;
    }

    static void put(Snapshot s, int slot, String kind, int count) {
        s.inv.mainKinds[slot] = kind;
        s.inv.mainCounts[slot] = count;
    }

    // ---------------- drop ----------------

    @Test
    void hotbarDropPressesOnceAndConfirmsByTheNewItem() {
        AtomResult[] got = {null};
        DropAtom a = new DropAtom(4, "OTHER", 20, r -> got[0] = r);
        Snapshot s0 = s(100);
        put(s0, 4, "OTHER", 64);
        s0.items.add(item(7, "OTHER", new Vec3(3, 0, 0), 64, 0));
        assertEquals(new DropKey(4), a.tick(s0), "快捷栏格：数字键 + Ctrl-Q");
        Snapshot s1 = s(101);
        put(s1, 4, "OTHER", 64);
        s1.items.add(item(7, "OTHER", new Vec3(3, 0, 0), 64, 0));
        assertNull(a.tick(s1), "按过一次就不再按");
        assertNull(a.result(), "格没少、没有新掉落物：还没完成");
        Snapshot s2 = s(102);
        s2.items.add(item(7, "OTHER", new Vec3(3, 0, 0), 64, 0));
        s2.items.add(item(9, "OTHER", new Vec3(0.8, 1.2, 0), 64, 0));
        a.tick(s2);
        assertEquals(AtomResult.DONE, a.result());
        assertEquals(AtomResult.DONE, got[0]);
    }

    @Test
    void oldItemNearbyIsNotTheEffect() {
        DropAtom a = new DropAtom(4, "OTHER", 5, null);
        Snapshot s0 = s(0);
        put(s0, 4, "OTHER", 64);
        s0.items.add(item(7, "OTHER", new Vec3(1, 0, 0), 64, 0));
        a.tick(s0);
        for (int t = 1; t <= 6; t++) {
            Snapshot st = s(t);
            st.items.add(item(7, "OTHER", new Vec3(1, 0, 0), 64, 0));
            a.tick(st);
        }
        assertEquals(AtomResult.Kind.FAILED, a.result().kind(), "格少了但只看到原来就在的掉落物：不算丢出");
        assertEquals("noItemSeen", a.result().reason());
    }

    @Test
    void inventorySlotDropsThroughAPlayerTransaction() {
        DropAtom a = new DropAtom(20, "BLOCKS", 20, null);
        Snapshot s0 = s(0);
        put(s0, 20, "BLOCKS", 64);
        Object v = a.tick(s0);
        assertInstanceOf(InvTxn.class, v);
        InvTxn t = (InvTxn) v;
        assertEquals(InvTxn.Menu.PLAYER, t.menu());
        assertEquals(java.util.List.of(InvOp.throwStack(20)), t.clicks());
        Snapshot s1 = s(1);
        put(s1, 20, "BLOCKS", 64);
        assertSame(t, a.tick(s1), "事务没结束前每 tick 重交");
        t.finish(AtomResult.failed("noEffect 20"));
        Snapshot s2 = s(2);
        put(s2, 20, "BLOCKS", 64);
        a.tick(s2);
        assertEquals(AtomResult.Kind.FAILED, a.result().kind(), "背包事务失败照转");
    }

    @Test
    void premiseLostWhenTheSlotChangedOrHandsBusy() {
        Snapshot s0 = s(0);
        put(s0, 4, "FOOD", 10);
        DropAtom a = new DropAtom(4, "OTHER", 20, null);
        assertNull(a.tick(s0));
        assertEquals(AtomResult.Kind.PREMISE_LOST, a.result().kind());
        Snapshot s1 = s(0);
        put(s1, 4, "OTHER", 10);
        s1.inv.cursorEmpty = false;
        DropAtom b = new DropAtom(4, "OTHER", 20, null);
        assertNull(b.tick(s1));
        assertEquals(AtomResult.premiseLost("cursor"), b.result());
    }

    @Test
    void noEffectWithinPatienceFails() {
        DropAtom a = new DropAtom(2, "OTHER", 3, null);
        for (int t = 0; t <= 4; t++) {
            Snapshot st = s(t);
            put(st, 2, "OTHER", 64);
            a.tick(st);
        }
        assertEquals(AtomResult.failed("noEffect"), a.result());
    }

    // ---------------- pickup ----------------

    @Test
    void walksToTheActualItemAndConfirmsByTheCount() {
        PickupAtom a = new PickupAtom(5, "FLIGHT_FIREWORK", 100, 10, null);
        Snapshot s0 = s(0);
        s0.items.add(item(5, "FLIGHT_FIREWORK", new Vec3(5, 0, 1), 16, 64));
        assertEquals(new Vec3(5, 0, 1), a.tick(s0), "走向物品此刻的实际位置");
        Snapshot s1 = s(1);
        s1.items.add(item(5, "FLIGHT_FIREWORK", new Vec3(5.4, 0, 1.2), 16, 64));
        assertEquals(new Vec3(5.4, 0, 1.2), a.tick(s1), "物品动了跟着改");
        Snapshot s2 = s(2);
        put(s2, 9, "FLIGHT_FIREWORK", 16);
        assertNull(a.tick(s2));
        assertEquals(AtomResult.DONE, a.result(), "背包里这一种类变多 = 捡到");
    }

    @Test
    void fullInventoryIsAPremiseNotAFailure() {
        PickupAtom a = new PickupAtom(5, "PEARL", 100, 10, null);
        Snapshot s0 = s(0);
        s0.items.add(item(5, "PEARL", new Vec3(3, 0, 0), 4, 0));
        assertNull(a.tick(s0));
        assertEquals(AtomResult.premiseLost("full"), a.result());
    }

    @Test
    void briefLossOfSightKeepsTheLastPositionThenGivesUp() {
        PickupAtom a = new PickupAtom(5, "PEARL", 100, 3, null);
        Snapshot s0 = s(0);
        s0.items.add(item(5, "PEARL", new Vec3(3, 0, 0), 4, 16));
        a.tick(s0);
        for (int t = 1; t <= 3; t++) assertEquals(new Vec3(3, 0, 0), a.tick(s(t)), "看不见的 3 tick 内按最后看到的位置走");
        assertNull(a.tick(s(4)));
        assertEquals(AtomResult.premiseLost("gone"), a.result());
    }

    @Test
    void notPickedUpWithinPatienceFails() {
        PickupAtom a = new PickupAtom(5, "PEARL", 10, 3, null);
        for (int t = 0; t <= 11; t++) {
            Snapshot st = s(t);
            st.items.add(item(5, "PEARL", new Vec3(3, 0, 0), 4, 16));
            a.tick(st);
        }
        assertEquals(AtomResult.failed("timeout"), a.result());
    }
}
