package io.github.noncontextual.playerecho.brain.skill.sustain;

import io.github.noncontextual.playerecho.brain.core.ItemValue;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.PickupRequests;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** 拾取与补给价值表一致性单测：确保旋风棒、矿车套件、末影箱、经验瓶、箭、蜘蛛网等不会落入 OTHER=0 被当垃圾丢弃 */
class PickupRestockConsistencyTest {
    @Test
    void preciousSuppliesNeverDropToPickUpBlocks() {
        var prm = PickupRequests.Params.of(ContentRegistry.get().skill("pickupNeeded").json);
        Snapshot s = new Snapshot();
        String[] precious = {"ENDER_CHEST", "BREEZE_ROD", "TNT_CART", "RAIL", "FLINT", "COBWEB", "XP_BOTTLE", "ARROW", "WATER_BUCKET", "BOW", "TRIDENT"};
        for (int i = 0; i < precious.length; i++) {
            s.inv.mainKinds[i] = precious[i];
            s.inv.mainCounts[i] = 16;
        }
        assertEquals(-1, prm.dropFor(s, "BLOCKS"), "none of the precious supplies may be dropped for BLOCKS");
        for (String kind : precious) {
            assertTrue(ItemValue.marginal(kind, 0) > ItemValue.marginal("other", 0), kind + " must have dedicated ItemValue curve");
        }
    }

    @Test
    void pipeRequiresMatchesBowOrCrossbowForArrowsAndPairsCartWithRail() {
        var prm = PickupRequests.Params.of(ContentRegistry.get().skill("pickupNeeded").json);
        Snapshot bare = new Snapshot();
        assertFalse(prm.needed(bare, "ARROW"), "no bow/crossbow -> arrows not needed");
        assertFalse(prm.needed(bare, "TNT_CART"), "no rail -> tnt cart not needed");
        assertTrue(prm.needed(bare, "BREEZE_ROD"), "breeze rods are always wanted for wind craft");

        Snapshot archer = new Snapshot();
        archer.inv.mainKinds[0] = "BOW";
        archer.inv.mainCounts[0] = 1;
        assertTrue(prm.needed(archer, "ARROW"), "bow holder wants arrows");

        Snapshot xbow = new Snapshot();
        xbow.inv.mainKinds[0] = "CROSSBOW";
        xbow.inv.mainCounts[0] = 1;
        assertTrue(prm.needed(xbow, "ARROW"), "crossbow holder wants arrows");

        Snapshot cart = new Snapshot();
        cart.inv.mainKinds[0] = "RAIL";
        cart.inv.mainCounts[0] = 16;
        assertTrue(prm.needed(cart, "TNT_CART"), "rail holder wants tnt carts");
    }

    @Test
    void dropAtomTurnsAwayFromFrontAllyBeforeDropping() {
        Snapshot s = new Snapshot();
        s.self.pos = io.github.noncontextual.playerecho.brain.core.Vec3.ZERO;
        s.self.eye = new io.github.noncontextual.playerecho.brain.core.Vec3(0, 1.62, 0);
        s.self.yaw = 0f; // facing +Z
        // 无队友时不转向
        assertNull(io.github.noncontextual.playerecho.brain.control.DropAtom.safeAim(s));
        // 正前方 2 格有队友：要求背离队友转向（目标 z < 0）
        s.mace.allies().add(new io.github.noncontextual.playerecho.brain.core.Vec3(0, 0, 2.0));
        var aim = io.github.noncontextual.playerecho.brain.control.DropAtom.safeAim(s);
        assertNotNull(aim, "ally directly ahead triggers safe turn");
        assertTrue(aim.at().z() < 0, "turns away from +Z ally toward -Z, got " + aim.at());
    }
}
