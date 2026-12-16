package io.github.noncontextual.playerecho.input;

import io.github.noncontextual.playerecho.brain.core.Band;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.ProjectileWeaponItem;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** F25 一类：等副手空出弹药的申请方这一 tick 自己的选格让路，别的申请方与过了这一 tick 不让 */
class HandsTest {
    @BeforeAll
    static void boot() {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
    }

    @Test
    void requesterYieldsTheHotbarOnlyWhileItWaits() {
        var clear = new Hands.Clear("soldier", ProjectileWeaponItem.ARROW_OR_FIREWORK, Band.MAIN, 100, 5);
        ItemStack totem = new ItemStack(Items.TOTEM_OF_UNDYING), rocket = new ItemStack(Items.FIREWORK_ROCKET);
        assertTrue(Hands.waiting(clear, "soldier", rocket, 100), "own hold while the rocket is still in the offhand");
        assertFalse(Hands.waiting(clear, "survival", rocket, 100), "another requester (block clutch) keeps its hold");
        assertFalse(Hands.waiting(clear, "soldier", totem, 100), "totem in the offhand: hold again");
        assertFalse(Hands.waiting(clear, "soldier", rocket, 101), "not re-requested this tick: the requester left the branch");
        assertFalse(Hands.waiting(null, "soldier", rocket, 100));
    }
}
