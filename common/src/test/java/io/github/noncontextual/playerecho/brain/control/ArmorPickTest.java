package io.github.noncontextual.playerecho.brain.control;

import io.github.noncontextual.playerecho.brain.core.InvOp;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** 护甲补位挑哪件（SKILLS.md §5.6 护甲一条，11-07）：只补空格、一次一件、材质档 → 保护 → 耐久 */
class ArmorPickTest {
    private final Snapshot.WearView v = new Snapshot.WearView();

    private void piece(int slot, int equip, double points, double toughness, int protection, int durability) {
        v.fits[slot] = equip;
        v.points[slot] = points;
        v.toughness[slot] = toughness;
        v.protection[slot] = protection;
        v.durability[slot] = durability;
    }

    @Test
    void nothingOpenOrNothingThatFitsPicksNothing() {
        piece(20, 0, 3, 2, 0, 363);
        assertNull(ArmorPick.next(v), "the helmet slot is worn: never swap a worn piece for loot");
        v.open[3] = true;
        assertNull(ArmorPick.next(v), "boots slot empty, but the pack only has a helmet");
    }

    @Test
    void onlyTheOpenSlotIsFilledWithAPieceForThatSlot() {
        piece(20, 0, 3, 2, 0, 363);
        piece(21, 3, 3, 2, 0, 429);
        v.open[3] = true;
        assertEquals(new ArmorPick.Pick(21, 3), ArmorPick.next(v));
    }

    @Test
    void materialTierFirstThenProtectionThenDurability() {
        v.open[1] = true;
        piece(10, 1, 6, 0, 4, 240);   // iron chestplate, Protection IV
        piece(11, 1, 8, 2, 0, 528);   // diamond
        piece(12, 1, 8, 3, 0, 100);   // netherite, worn down
        assertEquals(12, ArmorPick.next(v).from(), "netherite beats diamond on toughness even when worn down");
        v.fits[12] = -1;
        assertEquals(11, ArmorPick.next(v).from(), "diamond beats Protection IV iron: tier before enchantment");
        piece(13, 1, 8, 2, 3, 50);
        assertEquals(13, ArmorPick.next(v).from(), "same tier: higher protection wins");
        piece(14, 1, 8, 2, 3, 400);
        assertEquals(14, ArmorPick.next(v).from(), "same tier and protection: more durability left wins");
        piece(15, 1, 8, 2, 3, 400);
        assertEquals(14, ArmorPick.next(v).from(), "a full tie keeps the lower slot");
    }

    @Test
    void oneAtATimeChestLegsHeadFeet() {
        v.open[0] = v.open[1] = v.open[2] = v.open[3] = true;
        piece(30, 0, 3, 2, 0, 1);
        piece(31, 3, 3, 2, 0, 1);
        piece(32, 2, 6, 2, 0, 1);
        piece(33, 1, 8, 2, 0, 1);
        assertEquals(new ArmorPick.Pick(33, 1), ArmorPick.next(v));
        v.open[1] = false;
        assertEquals(new ArmorPick.Pick(32, 2), ArmorPick.next(v));
        v.open[2] = false;
        assertEquals(new ArmorPick.Pick(30, 0), ArmorPick.next(v));
        v.open[0] = false;
        assertEquals(new ArmorPick.Pick(31, 3), ArmorPick.next(v));
    }

    @Test
    void hotbarPiecesCountToo() {
        v.open[0] = true;
        piece(2, 0, 2, 0, 0, 165);
        assertEquals(new ArmorPick.Pick(2, 0), ArmorPick.next(v));
    }

    @Test
    void wearIsTheCeremonyTransaction() {
        assertEquals(List.of(InvOp.pickup(20), InvOp.pickup(5), InvOp.pickup(20)), ArmorPick.wear(20, 0).clicks());
        assertEquals(List.of(InvOp.pickup(38), InvOp.pickup(8), InvOp.pickup(38)), ArmorPick.wear(38, 3).clicks());
    }

    @Test
    void resetClearsCandidates() {
        v.open[0] = true;
        piece(20, 0, 3, 2, 0, 1);
        v.reset();
        assertNull(ArmorPick.next(v));
    }
}
